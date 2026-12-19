package com.noturno.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OllamaLanguageGuardTest {

    private final OllamaService service = new OllamaService(null);

    @Test
    void shouldDetectEnglishProseFromRealComplaint() {
        String english = "It appears that you've provided a list of file and folder paths within a project. "
                + "This structure is typical for a Maven-based Java web application. "
                + "The target directory is where Maven places the output of the build process.";
        assertTrue(service.looksEnglish(english));
    }

    @Test
    void shouldNotFlagPortugueseProseOrCode() {
        String portuguese = "Analisei o projeto e encontrei os arquivos do workspace. "
                + "A pasta target contem os arquivos compilados e os relatorios de teste.";
        assertFalse(service.looksEnglish(portuguese));

        String codeOnly = "```java\npublic class Test { public void run() { System.out.println(\"the and with\"); } }\n```";
        assertFalse(service.looksEnglish(codeOnly));
    }
}
