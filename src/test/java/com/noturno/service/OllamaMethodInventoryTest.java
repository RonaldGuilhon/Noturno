package com.noturno.service;

import com.noturno.model.ChatRequest;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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

    private List<Map<String, Object>> messagesWithBean() {
        List<Map<String, Object>> messages = new ArrayList<Map<String, Object>>();
        Map<String, Object> system = new HashMap<String, Object>();
        system.put("role", "system");
        system.put("content", "--- arquivo: src/br/com/vendas/bean/FuncionarioBean.java ---\n```java\n"
                + "public class FuncionarioBean {\n"
                + "  public void prepararPesquisa() {}\n"
                + "  public void carregarCadastro() {}\n"
                + "  public void novo() {}\n"
                + "  public void salvar() {}\n"
                + "  public void excluir() {}\n"
                + "  public void editar() {}\n"
                + "}\n```");
        messages.add(system);
        return messages;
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

    @Test
    void shouldRejectAnswerWithInventedOrUnusedMethods() {
        OllamaService.MethodInventory inventory = service.buildMethodInventory(request());
        String badAnswer = "Os metodos utilizados sao:\n"
                + "1. `MBFuncionarios.prepararPesquisa`\n"
                + "2. `MBFuncionarios.carregarFuncionarios`\n"
                + "3. `novo`\n"
                + "4. `editar`\n"
                + "5. `excluir`";

        assertTrue(service.citesUnknownMethod(badAnswer, inventory, messagesWithBean()));
    }

    @Test
    void shouldAcceptAnswerLimitedToReferencedMethods() {
        OllamaService.MethodInventory inventory = service.buildMethodInventory(request());
        String goodAnswer = "No arquivo aberto sao utilizados:\n"
                + "- `MBFuncionarios.prepararPesquisa` (linha 3)\n"
                + "- `MBFuncionarios.itens` (linha 6)\n"
                + "- `MBFuncionarios.itensFiltrados` (linha 7)\n"
                + "Os botoes Buscar e Novo usam apenas navegacao por outcome, sem chamar metodo.";

        assertFalse(service.citesUnknownMethod(goodAnswer, inventory, messagesWithBean()));
    }
}
