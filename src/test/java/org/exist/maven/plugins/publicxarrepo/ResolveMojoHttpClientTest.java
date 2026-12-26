package org.exist.maven.plugins.publicxarrepo;

import com.evolvedbinary.j8fu.lazy.LazyVal;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugin.testing.AbstractMojoTestCase;
import org.apache.maven.settings.Proxy;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

public class ResolveMojoHttpClientTest extends AbstractMojoTestCase {

    private static final String PACKAGE_CONTENT = "fake-xar-content";
    private static final String PACKAGE_PATH = "dashboard-1.0.0.xar";

    @Override
    protected void setUp() throws Exception {
        getContainer().getContext().put("project.groupId", "blah");
        super.setUp();
    }

    public void testResolvesMetadataAndPackageThroughRedirects() throws Exception {
        final AtomicInteger metadataRequests = new AtomicInteger();
        final AtomicInteger packageRequests = new AtomicInteger();
        final AtomicInteger redirects = new AtomicInteger();
        final String infoXml = packageInfoXml();
        final HttpServer server = startServer(exchange -> {
            final String path = exchange.getRequestURI().getPath();
            switch (path) {
                case "/repo/find":
                    redirects.incrementAndGet();
                    redirect(exchange, "/find?" + exchange.getRequestURI().getRawQuery());
                    break;
                case "/find":
                    metadataRequests.incrementAndGet();
                    respond(exchange, 200, infoXml);
                    break;
                case "/repo/public/" + PACKAGE_PATH:
                    redirects.incrementAndGet();
                    redirect(exchange, "/public/" + PACKAGE_PATH);
                    break;
                case "/public/" + PACKAGE_PATH:
                    packageRequests.incrementAndGet();
                    respond(exchange, 200, PACKAGE_CONTENT);
                    break;
                default:
                    respond(exchange, 404, "not found");
                    break;
            }
        });

        try {
            final Path outputDirectory = Files.createTempDirectory("resolve-http-redirect-test");
            final ResolveMojo mojo = lookupConfiguredMojo(serverRepoUri(server), outputDirectory);
            mojo.execute();

            assertEquals(1, metadataRequests.get());
            assertEquals(1, packageRequests.get());
            assertEquals(2, redirects.get());
            assertEquals(PACKAGE_CONTENT,
                    Files.readString(outputDirectory.resolve(PACKAGE_PATH)));
        } finally {
            server.stop(0);
        }
    }

    public void testRetriesServerErrors() throws Exception {
        final AtomicInteger metadataRequests = new AtomicInteger();
        final String infoXml = packageInfoXml();
        final HttpServer server = startServer(exchange -> {
            final String path = exchange.getRequestURI().getPath();
            if ("/repo/find".equals(path)) {
                if (metadataRequests.incrementAndGet() == 1) {
                    respond(exchange, 503, "temporarily unavailable");
                } else {
                    respond(exchange, 200, infoXml);
                }
            } else if (path.equals("/repo/public/" + PACKAGE_PATH)) {
                respond(exchange, 200, PACKAGE_CONTENT);
            } else {
                respond(exchange, 404, "not found");
            }
        });

        try {
            final Path outputDirectory = Files.createTempDirectory("resolve-http-retry-test");
            final ResolveMojo mojo = lookupConfiguredMojo(serverRepoUri(server), outputDirectory);
            mojo.execute();

            assertEquals(2, metadataRequests.get());
            assertTrue(Files.exists(outputDirectory.resolve(PACKAGE_PATH)));
        } finally {
            server.stop(0);
        }
    }

    public void testDoesNotRetryClientErrors() throws Exception {
        final AtomicInteger metadataRequests = new AtomicInteger();
        final HttpServer server = startServer(exchange -> {
            metadataRequests.incrementAndGet();
            respond(exchange, 404, "not found");
        });

        try {
            final Path outputDirectory = Files.createTempDirectory("resolve-http-client-error-test");
            final ResolveMojo mojo = lookupConfiguredMojo(serverRepoUri(server), outputDirectory);
            try {
                mojo.execute();
                fail("expected failure when metadata endpoint returns HTTP 404");
            } catch (final MojoFailureException e) {
                assertTrue(e.getMessage().contains("remote repo is unreachable"));
            }
            assertEquals(1, metadataRequests.get());
        } finally {
            server.stop(0);
        }
    }

    public void testDoesNotUseAmbientProxyWhenMavenHasNoProxy() throws Exception {
        final ProxySelector originalProxySelector = ProxySelector.getDefault();
        ProxySelector.setDefault(new ProxySelector() {
            @Override
            public List<java.net.Proxy> select(final java.net.URI uri) {
                return Collections.singletonList(new java.net.Proxy(java.net.Proxy.Type.HTTP,
                        new InetSocketAddress("127.0.0.1", 1)));
            }

            @Override
            public void connectFailed(final java.net.URI uri, final java.net.SocketAddress address,
                                      final IOException exception) {
            }
        });
        final HttpServer server = startRepositoryServer(packageInfoXml());

        try {
            final Path outputDirectory = Files.createTempDirectory("resolve-http-no-proxy-test");
            final ResolveMojo mojo = lookupConfiguredMojo(serverRepoUri(server), outputDirectory);
            mojo.execute();

            assertTrue(Files.exists(outputDirectory.resolve(PACKAGE_PATH)));
        } finally {
            server.stop(0);
            ProxySelector.setDefault(originalProxySelector);
        }
    }

    public void testUsesMavenProxyAndScopesCredentialsToIt() throws Exception {
        final String expectedAuthorization = "Basic " + Base64.getEncoder().encodeToString(
                "proxy-user:proxy-pass".getBytes(StandardCharsets.UTF_8));
        final AtomicInteger proxyChallenges = new AtomicInteger();
        final List<String> authorizedPaths = new CopyOnWriteArrayList<>();
        final String infoXml = packageInfoXml();
        final HttpServer proxyServer = startServer(exchange -> {
            final String authorization = exchange.getRequestHeaders().getFirst("Proxy-Authorization");
            if (!expectedAuthorization.equals(authorization)) {
                proxyChallenges.incrementAndGet();
                exchange.getResponseHeaders().add("Proxy-Authenticate", "Basic realm=\"test-proxy\"");
                exchange.sendResponseHeaders(407, -1);
                exchange.close();
                return;
            }

            final String path = exchange.getRequestURI().getPath();
            authorizedPaths.add(path);
            if (path.endsWith("/find")) {
                respond(exchange, 200, infoXml);
            } else if (path.endsWith("/public/" + PACKAGE_PATH)) {
                respond(exchange, 200, PACKAGE_CONTENT);
            } else {
                respond(exchange, 404, "not found");
            }
        });

        try {
            final Path outputDirectory = Files.createTempDirectory("resolve-http-proxy-test");
            final ResolveMojo mojo = lookupConfiguredMojo("http://proxy-target.invalid/repo", outputDirectory);
            final Proxy proxy = new Proxy();
            proxy.setActive(true);
            proxy.setProtocol("http");
            proxy.setHost("127.0.0.1");
            proxy.setPort(proxyServer.getAddress().getPort());
            proxy.setUsername("proxy-user");
            proxy.setPassword("proxy-pass");
            setVariableValueToObject(mojo, "proxies", new LazyVal<>(() -> Collections.singletonList(proxy)));

            mojo.execute();

            assertTrue("proxy should challenge unauthenticated requests", proxyChallenges.get() > 0);
            assertTrue(authorizedPaths.contains("/repo/find"));
            assertTrue(authorizedPaths.contains("/repo/public/" + PACKAGE_PATH));
            assertTrue(Files.exists(outputDirectory.resolve(PACKAGE_PATH)));
        } finally {
            proxyServer.stop(0);
        }
    }

    private ResolveMojo lookupConfiguredMojo(final String repoUri, final Path outputDirectory) throws Exception {
        final File testPom = new File(getBasedir(), "src/test/resources/unit/resolve-basic-test/pom.xml");
        final ResolveMojo mojo = (ResolveMojo) lookupMojo("resolve", testPom);
        setVariableValueToObject(mojo, "repoUri", repoUri);
        setVariableValueToObject(mojo, "existDbVersion", "6.0.0");
        setVariableValueToObject(mojo, "cache", Boolean.FALSE);
        setVariableValueToObject(mojo, "outputDirectory", outputDirectory.toFile());
        setVariableValueToObject(mojo, "packages", Collections.singletonList(newPackage("dashboard")));
        return mojo;
    }

    private Package newPackage(final String abbrev) throws Exception {
        final Package pkg = new Package();
        setVariableValueToObject(pkg, "abbrev", abbrev);
        return pkg;
    }

    private HttpServer startRepositoryServer(final String infoXml) throws IOException {
        return startServer(exchange -> {
            final String path = exchange.getRequestURI().getPath();
            if (path.endsWith("/find")) {
                respond(exchange, 200, infoXml);
            } else if (path.endsWith("/public/" + PACKAGE_PATH)) {
                respond(exchange, 200, PACKAGE_CONTENT);
            } else {
                respond(exchange, 404, "not found");
            }
        });
    }

    private HttpServer startServer(final HttpHandler handler) throws IOException {
        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", handler);
        server.start();
        return server;
    }

    private String serverRepoUri(final HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/repo";
    }

    private String packageInfoXml() throws Exception {
        return "<found sha256=\"" + sha256(PACKAGE_CONTENT) + "\" version=\"1.0.0\" path=\""
                + PACKAGE_PATH + "\"/>";
    }

    private String sha256(final String content) throws Exception {
        final byte[] digest = MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
        final StringBuilder checksum = new StringBuilder();
        for (final byte value : digest) {
            checksum.append(String.format("%02x", value & 0xff));
        }
        return checksum.toString();
    }

    private void redirect(final HttpExchange exchange, final String location) throws IOException {
        exchange.getResponseHeaders().add("Location", location);
        exchange.sendResponseHeaders(302, -1);
        exchange.close();
    }

    private void respond(final HttpExchange exchange, final int status, final String body) throws IOException {
        final byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (final OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }
}
