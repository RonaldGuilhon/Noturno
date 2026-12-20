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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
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
}
