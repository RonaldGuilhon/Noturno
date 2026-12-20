package com.noturno.service;

import com.noturno.ai.client.OllamaClient;
import com.noturno.ai.context.ContextWindowManager;
import com.noturno.ai.tools.AgentTool;
import com.noturno.ai.tools.ToolContext;
import com.noturno.ai.tools.ToolExecutor;
import com.noturno.ai.tools.ToolRegistry;
import com.noturno.config.OllamaConfig;
import com.noturno.model.ChatRequest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Regressao do loop agentico (bug relatado: texto duplicado, ferramenta em loop
 * e resposta final incompleta).
 */
class OllamaAgentLoopTest {

    private static Map<String, Object> toolCall(String id, String name, Object arguments) {
        Map<String, Object> fn = new HashMap<String, Object>();
        fn.put("name", name);
        fn.put("arguments", arguments);
        Map<String, Object> call = new HashMap<String, Object>();
        call.put("id", id);
        call.put("function", fn);
        return call;
    }

    private static OllamaClient.OllamaReply reply(String content, List<Map<String, Object>> calls) {
        OllamaClient.OllamaReply r = new OllamaClient.OllamaReply();
        r.content = content;
        r.toolCalls = calls;
        return r;
    }

    @Test
    void shouldEmitFinalAnswerOnceAndNotRepeatSameToolCalls() throws Exception {
        OllamaClient client = mock(OllamaClient.class);
        final AtomicInteger executed = new AtomicInteger();
        AgentTool tool = new AgentTool() {
            @Override public String getName() { return "listar_arquivos"; }
            @Override public String getDescription() { return "lista arquivos"; }
            @Override public Map<String, Object> getSchema() { return new HashMap<String, Object>(); }
            @Override public boolean requiresApproval() { return false; }
            @Override public String execute(Map<String, Object> arguments, ToolContext context) {
                executed.incrementAndGet();
                return "ok";
            }
        };
        ToolExecutor executor = new ToolExecutor(new ToolRegistry(Arrays.asList(tool)));
        OllamaService service = new OllamaService(new OllamaConfig(), null, client, executor,
                new ContextWindowManager(), null, null);

        List<Map<String, Object>> repeating =
                Arrays.asList(toolCall("1", "listar_arquivos", new HashMap<String, Object>()));

        // Rodadas 1 e 2: o modelo pede a MESMA ferramenta -> deve parar a repeticao e pedir texto.
        // Rodada 3: modelo responde em texto, encerrando o loop.
        when(client.chatStream(anyString(), anyList(), anyList(), anyDouble(), any(), any(), any()))
                .thenReturn(reply("", repeating))
                .thenReturn(reply("", repeating))
                .thenReturn(reply("Pronto, verifiquei os arquivos.", new ArrayList<Map<String, Object>>()));

        ChatRequest request = new ChatRequest();
        request.setPrompt("liste os arquivos do projeto");
        request.setModel("qwen2.5-coder:7b");

        final List<String> tokens = new ArrayList<String>();
        String answer = service.runAgentTask(request, tokens::add, null, null);

        assertEquals("Pronto, verifiquei os arquivos.", answer);
        assertEquals(1, executed.get(), "ferramenta repetida nao deve ser executada de novo");
        assertEquals(answer, String.join("", tokens),
                "a resposta final deve ser emitida exatamente uma vez (sem texto duplicado)");
    }

    /**
     * A doc do Ollama (/api/chat) espera o resultado da ferramenta como
     * {"role":"tool","content":"...","tool_name":"<nome>"}. Garantimos que o loop agentico
     * envia tool_name (nome real da ferramenta) e NAO o campo nao documentado tool_call_id.
     */
    @Test
    @SuppressWarnings("unchecked")
    void shouldSendToolResultUsingToolNameAsOllamaExpects() throws Exception {
        OllamaClient client = mock(OllamaClient.class);
        AgentTool tool = new AgentTool() {
            @Override public String getName() { return "listar_arquivos"; }
            @Override public String getDescription() { return "lista arquivos"; }
            @Override public Map<String, Object> getSchema() { return new HashMap<String, Object>(); }
            @Override public boolean requiresApproval() { return false; }
            @Override public String execute(Map<String, Object> arguments, ToolContext context) {
                return "README.md";
            }
        };
        ToolExecutor executor = new ToolExecutor(new ToolRegistry(Arrays.asList(tool)));
        OllamaService service = new OllamaService(new OllamaConfig(), null, client, executor,
                new ContextWindowManager(), null, null);

        List<Map<String, Object>> call =
                Arrays.asList(toolCall("call-1", "listar_arquivos", new HashMap<String, Object>()));

        // Rodada 1: pede a ferramenta; Rodada 2: responde em texto e encerra.
        when(client.chatStream(anyString(), anyList(), anyList(), anyDouble(), any(), any(), any()))
                .thenReturn(reply("", call))
                .thenReturn(reply("Pronto.", new ArrayList<Map<String, Object>>()));

        ChatRequest request = new ChatRequest();
        request.setPrompt("liste os arquivos do projeto");
        request.setModel("qwen2.5-coder:7b");
        service.runAgentTask(request, t -> { }, null, null);

        ArgumentCaptor<List> captor = ArgumentCaptor.forClass(List.class);
        verify(client, times(2)).chatStream(anyString(), captor.capture(), anyList(), anyDouble(), any(), any(), any());
        List<Map<String, Object>> secondMessages = captor.getAllValues().get(1);

        Map<String, Object> toolMsg = null;
        Map<String, Object> assistantMsg = null;
        for (Map<String, Object> m : secondMessages) {
            if ("tool".equals(m.get("role"))) toolMsg = m;
            if ("assistant".equals(m.get("role")) && m.containsKey("tool_calls")) assistantMsg = m;
        }
        assertNotNull(toolMsg, "deve existir uma mensagem de resultado de ferramenta");
        assertEquals("listar_arquivos", toolMsg.get("tool_name"),
                "a doc do Ollama usa tool_name para informar a ferramenta executada");
        assertFalse(toolMsg.containsKey("tool_call_id"),
                "tool_call_id nao e um campo documentado pelo Ollama /api/chat");

        // O assistant com tool_calls tambem deve espelhar a doc: {"function":{"name","arguments"}}.
        assertNotNull(assistantMsg, "deve existir a mensagem do assistant com tool_calls");
        List<?> wireCalls = (List<?>) assistantMsg.get("tool_calls");
        assertEquals(1, wireCalls.size());
        Map<?, ?> wireCall = (Map<?, ?>) wireCalls.get(0);
        assertFalse(wireCall.containsKey("id"), "a doc do Ollama nao inclui 'id' em tool_calls");
        Map<?, ?> wireFn = (Map<?, ?>) wireCall.get("function");
        assertEquals("listar_arquivos", wireFn.get("name"));
    }

    /**
     * Regressao do sintoma relatado: apos o modelo JA ter usado ferramentas, uma rodada vazia
     * NAO deve reinjetar o bundle do workspace (isso fazia o modelo responder ao bundle com
     * "Estou pronto para ajudar... forneca sua solicitacao"). Em vez disso, pede a resposta
     * final em texto uma vez.
     */
    @Test
    @SuppressWarnings("unchecked")
    void shouldNotReinjectWorkspaceBundleAfterToolsWereUsed() throws Exception {
        OllamaClient client = mock(OllamaClient.class);
        AgentTool tool = new AgentTool() {
            @Override public String getName() { return "list_dir"; }
            @Override public String getDescription() { return "lista arquivos"; }
            @Override public Map<String, Object> getSchema() { return new HashMap<String, Object>(); }
            @Override public boolean requiresApproval() { return false; }
            @Override public String execute(Map<String, Object> arguments, ToolContext context) {
                return "WORKSPACE: gerador-hashcode";
            }
        };
        ToolExecutor executor = new ToolExecutor(new ToolRegistry(Arrays.asList(tool)));
        OllamaService service = new OllamaService(new OllamaConfig(), null, client, executor,
                new ContextWindowManager(), null, null);

        List<Map<String, Object>> call =
                Arrays.asList(toolCall("1", "list_dir", new HashMap<String, Object>()));

        when(client.chatStream(anyString(), anyList(), anyList(), anyDouble(), any(), any(), any()))
                .thenReturn(reply("", call))                                     // rodada 1: usa ferramenta
                .thenReturn(reply("", new ArrayList<Map<String, Object>>()))     // rodada 2: vazia, sem ferramenta
                .thenReturn(reply("O nome do projeto e gerador-hashcode.",
                        new ArrayList<Map<String, Object>>()));                  // rodada 3: resposta real

        ChatRequest request = new ChatRequest();
        request.setPrompt("qual o nome do projeto?");
        request.setModel("qwen2.5-coder:7b");
        String answer = service.runAgentTask(request, t -> { }, null, null);

        assertEquals("O nome do projeto e gerador-hashcode.", answer);

        ArgumentCaptor<List> captor = ArgumentCaptor.forClass(List.class);
        verify(client, atLeast(3)).chatStream(anyString(), captor.capture(), anyList(), anyDouble(), any(), any(), any());
        List<Map<String, Object>> lastMessages = captor.getAllValues().get(captor.getAllValues().size() - 1);
        StringBuilder joined = new StringBuilder();
        for (Map<String, Object> m : lastMessages) {
            Object c = m.get("content");
            if (c != null) joined.append(c);
        }
        assertFalse(joined.toString().contains("CONTEUDO REAL DO PROJETO"),
                "apos usar ferramentas NAO se deve reinjetar o bundle do workspace");
        assertTrue(joined.toString().contains("Responda AGORA a pergunta original"),
                "deve pedir a resposta final em texto usando os resultados das ferramentas");
    }
}
