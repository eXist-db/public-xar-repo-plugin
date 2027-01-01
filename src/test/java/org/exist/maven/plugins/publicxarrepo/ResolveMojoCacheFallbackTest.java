package org.exist.maven.plugins.publicxarrepo;

import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.api.plugin.testing.InjectMojo;
import org.apache.maven.api.plugin.testing.MojoTest;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests that {@link ResolveMojo} falls back to the local cache when the
 * remote repo is unreachable, and only fails the build when the cache
 * cannot satisfy the request either.
 */
@MojoTest
public class ResolveMojoCacheFallbackTest {

    /**
     * A URI that reliably refuses connections (port 1 is never listening),
     * simulating a remote repo outage.
     */
    private static final String UNREACHABLE_REPO_URI = "http://127.0.0.1:1";

    @Test
    @InjectMojo(goal = "resolve", pom = "src/test/resources/unit/resolve-basic-test/pom.xml")
    public void testFallsBackToCacheWhenRepoUnreachable(final ResolveMojo mojo) throws Exception {
        final Path tempDir = Files.createTempDirectory("public-xar-repo-plugin-test");
        final Path cacheDir = Files.createDirectories(tempDir.resolve("cache"));
        final Path outputDir = tempDir.resolve("output");

        lookupConfiguredMojo(mojo, cacheDir, outputDir);
        final Package pkg = newPackage("dashboard");
        setField(mojo, "packages", Collections.singletonList(pkg));

        // seed the cache with a previously downloaded package
        final Path xar = tempDir.resolve("dashboard-1.0.0.xar");
        Files.write(xar, "fake-xar-content".getBytes(StandardCharsets.UTF_8));
        final PackageInfo pkgInfo = new PackageInfo(FileUtils.sha256(xar), "1.0.0", "dashboard-1.0.0.xar");
        new CacheManager(cacheDir, mojo.getLog()).put(pkg, pkgInfo, xar);

        // must resolve from the cache instead of failing the build
        mojo.execute();

        assertTrue(Files.exists(outputDir.resolve("dashboard-1.0.0.xar")),
                "cached package should have been copied to the output directory");
    }

    @Test
    @InjectMojo(goal = "resolve", pom = "src/test/resources/unit/resolve-basic-test/pom.xml")
    public void testFailsWhenRepoUnreachableAndCacheEmpty(final ResolveMojo mojo) throws Exception {
        final Path tempDir = Files.createTempDirectory("public-xar-repo-plugin-test");
        final Path cacheDir = Files.createDirectories(tempDir.resolve("cache"));
        final Path outputDir = tempDir.resolve("output");

        lookupConfiguredMojo(mojo, cacheDir, outputDir);
        setField(mojo, "packages", Collections.singletonList(newPackage("dashboard")));

        final MojoFailureException exception = assertThrows(MojoFailureException.class, mojo::execute);
        assertTrue(exception.getMessage().contains("unreachable"),
                "failure message should explain the repo is unreachable: " + exception.getMessage());
    }

    private void lookupConfiguredMojo(final ResolveMojo mojo, final Path cacheDir, final Path outputDir)
            throws Exception {
        setField(mojo, "repoUri", UNREACHABLE_REPO_URI);
        setField(mojo, "existDbVersion", "6.0.0");
        setField(mojo, "cache", Boolean.TRUE);
        setField(mojo, "cacheDirectory", cacheDir.toFile());
        setField(mojo, "outputDirectory", outputDir.toFile());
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
}
