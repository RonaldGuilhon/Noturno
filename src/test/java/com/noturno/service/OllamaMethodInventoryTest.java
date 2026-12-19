package com.noturno.service;

import com.noturno.model.ChatRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OllamaMethodInventoryTest {

    private final OllamaService service = new OllamaService(null);

    private static final String XHTML =
            "<?xml version='1.0' encoding='UTF-8' ?>\n"
            + "<ui:composition>\n"
            + "  <f:event listener=\"#{MBFuncionarios.prepararPesquisa}\" type=\"preRenderView\" />\n"
            + "  <p:button value=\"Buscar\" icon=\"ui-icon-search\" />\n"
            + "  <p:button value=\"Novo\" outcome=\"/pages/funcionarioCadastro.xhtml\">\n"
            + "    <f:param name=\"funacao\" value=\"Novo\" />\n"
            + "  </p:button>\n"
            + "  <p:dataTable value=\"#{MBFuncionarios.itens}\"\n"
            + "    filteredValue=\"#{MBFuncionarios.itensFiltrados}\" var=\"funcionario\">\n"
            + "    <h:outputText value=\"#{funcionario.codigo}\" />\n"
            + "  </p:dataTable>\n"
            + "</ui:composition>";

    private ChatRequest request() {
        ChatRequest request = new ChatRequest();
        request.setPrompt("liste todos os metodos utilizados");
        request.setCurrentPath("WebContent/pages/funcionarioPesquisa.xhtml");
        request.setCurrentContent(XHTML);
        return request;
    }

    @Test
    void shouldOnlyActivateInventoryForMethodQuestions() {
        assertTrue(service.asksMethodsUsed("Liste todos os métodos utilizados"));
        assertTrue(service.asksMethodsUsed("quais metodos sao chamados nessa tela?"));
        assertFalse(service.asksMethodsUsed("explique o arquivo aberto"));
        assertFalse(service.asksMethodsUsed("crie um metodo salvar no bean"));
    }

    @Test
    void shouldExtractOnlyMethodsActuallyReferencedInOpenFile() {
        assertTrue(service.asksMethodsUsed("Liste todos os métodos utilizados"));

        OllamaService.MethodInventory inventory = service.buildMethodInventory(request());
        assertTrue(inventory.allowed.contains("prepararpesquisa"));
        assertTrue(inventory.allowed.contains("itens"));
        assertTrue(inventory.allowed.contains("itensfiltrados"));
        assertFalse(inventory.allowed.contains("codigo"), "variavel do var nao e metodo");
        assertFalse(inventory.allowed.contains("novo"));
        assertTrue(inventory.promptBlock.contains("linha 3"));
    }
}
