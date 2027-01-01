package org.exist.maven.plugins.publicxarrepo;

import org.apache.maven.api.plugin.testing.InjectMojo;
import org.apache.maven.api.plugin.testing.MojoTest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@MojoTest
public class ResolveMojoTest {

    @Test
    @InjectMojo(goal = "resolve", pom = "src/test/resources/unit/resolve-basic-test/pom.xml")
    public void testMojoGoal(final ResolveMojo mojo) {
        assertNotNull(mojo);

        assertEquals("http://some-other-repo.com", mojo.getRepoUri());
        final PackageInfo packageInfo = new PackageInfo("no-sha256", "1.0.0", "some-package.xar");
        assertEquals("http://some-other-repo.com/public/some-package.xar", mojo.getPackageUri(packageInfo));
    }
}
