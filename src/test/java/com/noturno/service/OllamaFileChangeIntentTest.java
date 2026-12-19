package com.noturno.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OllamaFileChangeIntentTest {

    private final OllamaService service = new OllamaService(null);

    @Test
    void shouldDetectRequestsToCreateOrUpdateFiles() {
        assertTrue(service.asksFileChange("estude o projeto e atualize o README.md"));
        assertTrue(service.asksFileChange("atualize o readme"));
        assertTrue(service.asksFileChange("crie um arquivo Novo.java com a classe X"));
        assertTrue(service.asksFileChange("adicione um endpoint no ChatController.java"));
        assertTrue(service.asksFileChange("corrija o bug no NoturnoDesktop.java"));
        assertTrue(service.asksFileChange("crie a pasta docs"));
    }

    @Test
    void shouldNotDetectQuestionsOrUnrelatedRequests() {
        assertFalse(service.asksFileChange("explique o arquivo aberto"));
        assertFalse(service.asksFileChange("liste todos os metodos utilizados"));
        assertFalse(service.asksFileChange("crie um metodo salvar no bean"));
        assertFalse(service.asksFileChange("como funciona o streaming?"));
        assertFalse(service.asksFileChange(null));
    }
}
