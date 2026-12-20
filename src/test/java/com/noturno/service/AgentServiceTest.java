package com.noturno.service;

import com.noturno.ai.client.OllamaClient;
import com.noturno.model.AgentTask;
import com.noturno.model.ChatRequest;
import com.noturno.repository.AgentTaskRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentServiceTest {

    private OllamaService ollamaService;
    private OllamaClient ollamaClient;
    private AgentTaskRepository repository;
    private AgentService service;

    private final List<String> statuses = new ArrayList<String>();
    private final List<String> tokens = new ArrayList<String>();
    private final List<String> tools = new ArrayList<String>();
    private final List<String> finals = new ArrayList<String>();
    private final List<String> errors = new ArrayList<String>();
    private final List<String> taskIds = new ArrayList<String>();

    @BeforeEach
    void setUp() {
        ollamaService = mock(OllamaService.class);
        ollamaClient = mock(OllamaClient.class);
        repository = mock(AgentTaskRepository.class);
        when(repository.save(any(AgentTask.class))).thenAnswer(inv -> inv.getArgument(0));
        service = new AgentService(ollamaService, ollamaClient, repository, null);
        statuses.clear(); tokens.clear(); tools.clear(); finals.clear(); errors.clear(); taskIds.clear();
    }

    private AgentService.AgentEvents events() {
        return new AgentService.AgentEvents() {
            @Override public void taskStarted(String taskId) { taskIds.add(taskId); }
            @Override public void status(String message) { statuses.add(message); }
            @Override public void token(String token) { tokens.add(token); }
            @Override public void tool(String path) { tools.add(path); }
            @Override public void done(String finalAnswer) { finals.add(finalAnswer); }
            @Override public void error(String message) { errors.add(message); }
        };
    }

    private ChatRequest request() {
        ChatRequest request = new ChatRequest();
        request.setPrompt("corrija o bug do cadastro");
        request.setModel("qwen2.5-coder:7b");
        request.setCurrentPath("WebContent/pages/produtoCadastro.xhtml");
        request.setCurrentContent("<h:form/>");
        return request;
    }

    private void planResponse(String plan) {
        Map<String, Object> message = new HashMap<String, Object>();
        message.put("content", plan);
        Map<String, Object> response = new HashMap<String, Object>();
        response.put("message", message);
        try {
            when(ollamaClient.chatOnce(anyString(), anyList(), anyDouble())).thenReturn(response);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void shouldPlanExecuteAndCompleteTask() throws Exception {
        planResponse("1. Ler o XHTML\n2. Corrigir o bean\n3. Validar");
        when(ollamaService.runAgentTask(any(ChatRequest.class), any(), any(), any(), any()))
                .thenReturn("Corrigi o cadastro.");

        AgentTask task = service.run(request(), events());

        assertEquals(AgentTask.DONE, task.getStatus());
        assertEquals("Corrigi o cadastro.", task.getResult());
        assertTrue(statuses.stream().anyMatch(s -> s.contains("Plano")));
        assertTrue(finals.contains("Corrigi o cadastro."));
    }

    @Test
    void shouldWaitApprovalWhenProposalIsCreated() throws Exception {
        planResponse("1. Alterar o bean");
        when(ollamaService.runAgentTask(any(ChatRequest.class), any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    Consumer<String> onTool = (Consumer<String>) inv.getArgument(2);
                    onTool.accept("proposal:abc-123");
                    return "Por favor aprove a alteracao.";
                });

        AgentTask task = service.run(request(), events());

        assertEquals(AgentTask.WAITING_APPROVAL, task.getStatus());
        assertTrue(tools.contains("proposal:abc-123"));
        assertTrue(statuses.stream().anyMatch(s -> s.contains("abc-123")));
    }

    @Test
    void shouldMarkTaskFailedOnError() throws Exception {
        planResponse("1. Fazer algo");
        when(ollamaService.runAgentTask(any(ChatRequest.class), any(), any(), any(), any()))
                .thenThrow(new RuntimeException("falhou no modelo"));

        AgentTask task = service.run(request(), events());

        assertEquals(AgentTask.FAILED, task.getStatus());
        assertTrue(errors.get(0).contains("falhou no modelo"));
    }

    @Test
    void agentSystemPromptShouldContainPlanAndOriginalInstructions() {
        String system = AgentService.buildAgentSystem("Instrucao original", "1. Passo A\n2. Passo B");
        assertTrue(system.contains("MODO AGENT"));
        assertTrue(system.contains("1. Passo A"));
        assertTrue(system.contains("Instrucao original"));
        assertTrue(system.contains("NUNCA peca caminhos"));
    }
}
