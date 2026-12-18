package com.noturno.nci.docs;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NciSecretRedactorTest {

    private final NciSecretRedactor redactor = new NciSecretRedactor();

    @Test
    void shouldRedactCommonSecrets() {
        String text = "spring.datasource.password=secret123\n"
                + "apiKey: \"abc123XYZ\"\n"
                + "url=jdbc:h2:file:./data/test;USER=sa\n"
                + "aws=AKIAIOSFODNN7EXAMPLE\n";

        String redacted = redactor.redact(text);

        assertFalse(redacted.contains("secret123"));
        assertFalse(redacted.contains("abc123XYZ"));
        assertFalse(redacted.contains("jdbc:h2:file:./data/test"));
        assertFalse(redacted.contains("AKIAIOSFODNN7EXAMPLE"));
        assertTrue(redacted.contains("[REDACTED]"));
        assertTrue(redacted.contains("spring.datasource.password="));
    }

    @Test
    void shouldDetectUnredactedSecrets() {
        assertTrue(redactor.containsSecret("password=secret123"));
        assertFalse(redactor.containsSecret(redactor.redact("password=secret123")));
        assertFalse(redactor.containsSecret("Nenhuma credencial identificada."));
    }

    @Test
    void shouldPreserveRedactedText() {
        String once = redactor.redact("token=abc123");
        String twice = redactor.redact(once);
        assertEquals(once, twice);
    }
}
