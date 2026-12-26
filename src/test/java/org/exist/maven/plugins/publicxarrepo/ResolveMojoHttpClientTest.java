package org.exist.maven.plugins.publicxarrepo;

import com.evolvedbinary.j8fu.lazy.LazyVal;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.apache.maven.api.plugin.testing.InjectMojo;
import org.apache.maven.api.plugin.testing.MojoTest;
import org.apache.maven.plugin.MojoFailureException;
import org.junit.jupiter.api.Test;
import org.apache.maven.settings.Proxy;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@MojoTest
public class ResolveMojoHttpClientTest {

    private static final String PACKAGE_CONTENT = "fake-xar-content";
    private static final String PACKAGE_PATH = "dashboard-1.0.0.xar";

    @Test
    @InjectMojo(goal = "resolve", pom = "src/test/resources/unit/resolve-basic-test/pom.xml")
    public void testResolvesMetadataAndPackageThroughRedirects(final ResolveMojo mojo) throws Exception {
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
            lookupConfiguredMojo(mojo, serverRepoUri(server), outputDirectory);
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

    @Test
    @InjectMojo(goal = "resolve", pom = "src/test/resources/unit/resolve-basic-test/pom.xml")
    public void testRetriesServerErrors(final ResolveMojo mojo) throws Exception {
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
            lookupConfiguredMojo(mojo, serverRepoUri(server), outputDirectory);
            mojo.execute();

            assertEquals(2, metadataRequests.get());
            assertTrue(Files.exists(outputDirectory.resolve(PACKAGE_PATH)));
        } finally {
            server.stop(0);
        }
    }

    @Test
    @InjectMojo(goal = "resolve", pom = "src/test/resources/unit/resolve-basic-test/pom.xml")
    public void testDoesNotRetryClientErrors(final ResolveMojo mojo) throws Exception {
        final AtomicInteger metadataRequests = new AtomicInteger();
        final HttpServer server = startServer(exchange -> {
            metadataRequests.incrementAndGet();
            respond(exchange, 404, "not found");
        });

        try {
            final Path outputDirectory = Files.createTempDirectory("resolve-http-client-error-test");
            lookupConfiguredMojo(mojo, serverRepoUri(server), outputDirectory);
            final MojoFailureException exception = assertThrows(MojoFailureException.class, mojo::execute);
            assertTrue(exception.getMessage().contains("remote repo is unreachable"));
            assertEquals(1, metadataRequests.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    @InjectMojo(goal = "resolve", pom = "src/test/resources/unit/resolve-basic-test/pom.xml")
    public void testDoesNotUseAmbientProxyWhenMavenHasNoProxy(final ResolveMojo mojo) throws Exception {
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
            lookupConfiguredMojo(mojo, serverRepoUri(server), outputDirectory);
            mojo.execute();

            assertTrue(Files.exists(outputDirectory.resolve(PACKAGE_PATH)));
        } finally {
            server.stop(0);
            ProxySelector.setDefault(originalProxySelector);
        }
    }

    @Test
    @InjectMojo(goal = "resolve", pom = "src/test/resources/unit/resolve-basic-test/pom.xml")
    public void testUsesMavenProxyAndScopesCredentialsToIt(final ResolveMojo mojo) throws Exception {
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
            lookupConfiguredMojo(mojo, "http://proxy-target.invalid/repo", outputDirectory);
            final Proxy proxy = new Proxy();
            proxy.setActive(true);
            proxy.setProtocol("http");
            proxy.setHost("127.0.0.1");
            proxy.setPort(proxyServer.getAddress().getPort());
            proxy.setUsername("proxy-user");
            proxy.setPassword("proxy-pass");
            setField(mojo, "proxies", new LazyVal<>(() -> Collections.singletonList(proxy)));

            mojo.execute();

            assertTrue(proxyChallenges.get() > 0, "proxy should challenge unauthenticated requests");
            assertTrue(authorizedPaths.contains("/repo/find"));
            assertTrue(authorizedPaths.contains("/repo/public/" + PACKAGE_PATH));
            assertTrue(Files.exists(outputDirectory.resolve(PACKAGE_PATH)));
        } finally {
            proxyServer.stop(0);
        }
    }

    private void lookupConfiguredMojo(final ResolveMojo mojo, final String repoUri, final Path outputDirectory)
            throws Exception {
        setField(mojo, "repoUri", repoUri);
        setField(mojo, "existDbVersion", "6.0.0");
        setField(mojo, "cache", Boolean.FALSE);
        setField(mojo, "outputDirectory", outputDirectory.toFile());
        setField(mojo, "packages", Collections.singletonList(newPackage("dashboard")));
    }

    private Package newPackage(final String abbrev) throws Exception {
        final Package pkg = new Package();
        setField(pkg, "abbrev", abbrev);
        return pkg;
    }

    private static void setField(final Object object, final String name, final Object value) throws Exception {
        Class<?> type = object.getClass();
        while (type != null) {
            try {
                final Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(object, value);
                return;
            } catch (final NoSuchFieldException e) {
                type = type.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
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
