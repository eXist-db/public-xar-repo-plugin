package org.exist.maven.plugins.publicxarrepo;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.List;

final class ResolveMojoHttpClientTestSupport {

    static final String PACKAGE_CONTENT = "fake-xar-content";
    static final String PACKAGE_PATH = "dashboard-1.0.0.xar";

    private ResolveMojoHttpClientTestSupport() {
    }

    static void lookupConfiguredMojo(final ResolveMojo mojo, final String repoUri, final Path outputDirectory)
            throws Exception {
        setField(mojo, "repoUri", repoUri);
        setField(mojo, "existDbVersion", "6.0.0");
        setField(mojo, "cache", Boolean.FALSE);
        setField(mojo, "outputDirectory", outputDirectory.toFile());
        setField(mojo, "packages", Collections.singletonList(newPackage("dashboard")));
    }

    static Package newPackage(final String abbrev) throws Exception {
        final Package pkg = new Package();
        setField(pkg, "abbrev", abbrev);
        return pkg;
    }

    static void setField(final Object object, final String name, final Object value) throws Exception {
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

    static HttpServer startRepositoryServer(final String infoXml) throws IOException {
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

    static HttpServer startServer(final HttpHandler handler) throws IOException {
        final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", handler);
        server.start();
        return server;
    }

    static String serverRepoUri(final HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/repo";
    }

    static String packageInfoXml() throws Exception {
        return "<found sha256=\"" + sha256(PACKAGE_CONTENT) + "\" version=\"1.0.0\" path=\""
                + PACKAGE_PATH + "\"/>";
    }

    static String sha256(final String content) throws Exception {
        final byte[] digest = MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
        final StringBuilder checksum = new StringBuilder();
        for (final byte value : digest) {
            checksum.append(String.format("%02x", value & 0xff));
        }
        return checksum.toString();
    }

    static void redirect(final HttpExchange exchange, final String location) throws IOException {
        exchange.getResponseHeaders().add("Location", location);
        exchange.sendResponseHeaders(302, -1);
        exchange.close();
    }

    static void respond(final HttpExchange exchange, final int status, final String body) throws IOException {
        final byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        try (final OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    static ProxySelector unavailableProxySelector() {
        return new ProxySelector() {
            @Override
            public List<java.net.Proxy> select(final java.net.URI uri) {
                return Collections.singletonList(new java.net.Proxy(java.net.Proxy.Type.HTTP,
                        new InetSocketAddress("127.0.0.1", 1)));
            }

            @Override
            public void connectFailed(final java.net.URI uri, final java.net.SocketAddress address,
                                      final IOException exception) {
            }
        };
    }
}
