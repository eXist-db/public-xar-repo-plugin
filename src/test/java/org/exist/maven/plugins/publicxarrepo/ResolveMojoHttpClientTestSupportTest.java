package org.exist.maven.plugins.publicxarrepo;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ResolveMojoHttpClientTestSupportTest {

    @Test
    void sha256ReturnsExpectedChecksum() throws Exception {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                ResolveMojoHttpClientTestSupport.sha256(""));
    }

    @Test
    void newPackageSetsAbbreviation() throws Exception {
        final Package pkg = ResolveMojoHttpClientTestSupport.newPackage("test-package");
        final Field field = Package.class.getDeclaredField("abbrev");
        field.setAccessible(true);

        assertEquals("test-package", field.get(pkg));
    }

    @Test
    void setFieldFindsInheritedField() throws Exception {
        final ChildWithInheritedField object = new ChildWithInheritedField();

        ResolveMojoHttpClientTestSupport.setField(object, "value", "updated");

        final Field field = ParentWithField.class.getDeclaredField("value");
        field.setAccessible(true);
        assertEquals("updated", field.get(object));
    }

    @Test
    void setFieldThrowsWhenFieldDoesNotExist() {
        assertThrows(NoSuchFieldException.class,
                () -> ResolveMojoHttpClientTestSupport.setField(new ChildWithInheritedField(), "missing", "value"));
    }

    private static class ParentWithField {
        @SuppressWarnings("unused")
        private String value;
    }

    private static class ChildWithInheritedField extends ParentWithField {
    }
}
