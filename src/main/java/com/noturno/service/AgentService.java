package com.noturno.service;

import com.noturno.ai.client.OllamaClient;
import com.noturno.config.OllamaConfig;
import com.noturno.model.AgentTask;
import com.noturno.model.ChatRequest;
import com.noturno.repository.AgentTaskRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Modo Agent: recebe um objetivo, gera um plano curto, executa o loop de
 * ferramentas do {@link OllamaService} e registra o resultado na tarefa.
 */
@Service
public class AgentService {

    public interface AgentEvents {
        void taskStarted(String taskId);
        void status(String message);
        void token(String token);
        void tool(String path);
        void done(String finalAnswer);
        void error(String message);

        // Eventos ricos de execucao (Fase 7). Defaults vazios preservam implementadores existentes.
        default void thinking(String text) {}
        default void toolCall(String name, String arguments) {}
        default void toolResult(String name, String result) {}
        default void fileChanged(String path) {}
        default void approvalRequired(String proposalId, String path) {}
        default void testResult(String summary) {}
        default void todo(String text) {}
    }

    private final OllamaService ollamaService;
    private final OllamaClient ollamaClient;
    private final AgentTaskRepository repository;
    private final OllamaConfig config;
    private final Map<String, AtomicBoolean> running = new ConcurrentHashMap<String, AtomicBoolean>();

    public AgentService(OllamaService ollamaService, OllamaClient ollamaClient,
                        AgentTaskRepository repository, OllamaConfig config) {
        this.ollamaService = ollamaService;
        this.ollamaClient = ollamaClient;
        this.repository = repository;
        this.config = config;
    }

    /** Executa a tarefa de forma sincrona; o controller cuida da thread e do SSE. */
    public AgentTask run(ChatRequest request, AgentEvents events) {
        AgentEvents sink = events == null ? noopEvents() : events;
        String model = resolveModel(request);
        AgentTask task = null;
        try {
            String prompt = request.getPrompt() == null ? "" : request.getPrompt();
            task = repository.save(new AgentTask(UUID.randomUUID().toString(), prompt, model));
            AtomicBoolean cancelled = new AtomicBoolean(false);
            running.put(task.getTaskId(), cancelled);
            sink.taskStarted(task.getTaskId());

            sink.status("Planejando a tarefa...");
            String plan = buildPlan(request, model);
            task.setPlan(plan);
            task.setUpdatedAt(LocalDateTime.now());
            repository.save(task);
            sink.status("Plano:\n" + plan);

            ChatRequest exec = new ChatRequest();
            exec.setModel(model);
            exec.setPrompt(request.getPrompt());
            exec.setMessages(request.getMessages());
            exec.setCurrentPath(request.getCurrentPath());
            exec.setCurrentContent(request.getCurrentContent());
            exec.setSelection(request.getSelection());
            exec.setMode(request.getMode());
            exec.setWorkspaceRoot(request.getWorkspaceRoot());
            exec.setSystem(buildAgentSystem(request.getSystem(), plan));

            final List<String> proposals = new ArrayList<String>();
            AgentTrace trace = new AgentTrace() {
                @Override public void status(String message) { sink.status(message); }
                @Override public void thinking(String text) { sink.thinking(text); }
                @Override public void toolCall(String name, String arguments) { sink.toolCall(name, arguments); }
                @Override public void toolResult(String name, String result) { sink.toolResult(name, result); }
                @Override public void fileChanged(String path) { sink.fileChanged(path); }
                @Override public void approvalRequired(String proposalId, String path) {
                    sink.approvalRequired(proposalId, path);
                }
                @Override public void testResult(String summary) { sink.testResult(summary); }
                @Override public void todo(String text) { sink.todo(text); }
            };
            String answer = ollamaService.runAgentTask(exec,
                    sink::token,
                    path -> {
                        if (path != null && path.startsWith("proposal:")) {
                            proposals.add(path.substring("proposal:".length()));
                        }
                        sink.tool(path);
                    },
                    trace,
                    cancelled::get);

            task.setResult(answer);
            if (!proposals.isEmpty()) {
                task.setStatus(AgentTask.WAITING_APPROVAL);
                sink.status("Alteracoes propostas aguardando aprovacao: " + proposals);
            } else if (cancelled.get()) {
                task.setStatus(AgentTask.CANCELLED);
            } else {
                task.setStatus(AgentTask.DONE);
            }
            task.setUpdatedAt(LocalDateTime.now());
            repository.save(task);
            sink.done(answer == null ? "" : answer);
        } catch (Exception e) {
            if (task != null) {
                task.setStatus(AgentTask.FAILED);
                task.setResult("Erro: " + e.getMessage());
                task.setUpdatedAt(LocalDateTime.now());
                repository.save(task);
            }
            sink.error("Erro no modo Agent: " + e.getMessage());
        } finally {
            if (task != null) running.remove(task.getTaskId());
        }
        return task;
    }

    public boolean cancel(String taskId) {
        AtomicBoolean flag = running.get(taskId);
        if (flag == null) return false;
        flag.set(true);
        return true;
    }

    /** Gera um plano curto (3-6 passos) para a tarefa. Nunca falha: usa plano padrao como fallback. */
    String buildPlan(ChatRequest request, String model) {
        String fallback = "1. Investigar os arquivos relevantes do projeto\n"
                + "2. Executar a tarefa solicitada\n"
                + "3. Validar o resultado e relatar";
        try {
            List<Map<String, Object>> messages = new ArrayList<Map<String, Object>>();
            messages.add(message("system",
                    "Voce planeja tarefas de engenharia de software em um projeto local. "
                    + "Gere um plano curto (3 a 6 passos numerados), em portugues do Brasil, "
                    + "sem escrever codigo completo e sem pedir caminhos ao usuario."));
            StringBuilder user = new StringBuilder(request.getPrompt() == null ? "" : request.getPrompt());
            if (request.getCurrentPath() != null) {
                user.append("\n\nArquivo aberto: ").append(request.getCurrentPath());
            }
            String content = request.getCurrentContent();
            if (content != null && !content.isEmpty()) {
                String excerpt = content.length() > 3000
                        ? content.substring(0, 3000) + "\n... [trecho truncado]"
                        : content;
                user.append("\n\nTrecho do arquivo aberto:\n```\n").append(excerpt).append("\n```");
            }
            messages.add(message("user", user.toString()));

            Map<String, Object> response = ollamaClient.chatOnce(model, messages, 0.2);
            String plan = extractMessageContent(response);
            return plan == null || plan.trim().isEmpty() ? fallback : plan.trim();
        } catch (Exception e) {
            return fallback;
        }
    }

    static String buildAgentSystem(String originalSystem, String plan) {
        StringBuilder sb = new StringBuilder();
        sb.append("MODO AGENT ATIVO: voce deve EXECUTAR a tarefa, nao apenas responder.\n");
        sb.append("Siga o PLANO abaixo usando as ferramentas disponiveis (ler, buscar, criar, editar, renomear...).\n");
        sb.append("Se precisar de um arquivo, descubra e leia sozinho; NUNCA peca caminhos ao usuario.\n");
        sb.append("Nao invente resultados: relate apenas o que fez de fato.\n");
        sb.append("Nunca invente o conteudo de arquivos: para ler ou citar um arquivo use view_file "
                + "(ou open_file) e reproduza o texto real retornado. Nao afirme que um arquivo ou pasta "
                + "nao existe sem antes verificar com list_dir ou grep_search.\n");
        sb.append("Se alguma escrita exigir aprovacao do usuario, ela sera proposta e voce deve informar isso.\n\n");
        sb.append("PLANO:\n").append(plan == null ? "" : plan).append("\n\n");
        if (originalSystem != null && !originalSystem.trim().isEmpty()) {
            sb.append("INSTRUCOES ORIGINAIS DO CHAT:\n").append(originalSystem).append("\n\n");
        }
        return sb.toString();
    }

    private String resolveModel(ChatRequest request) {
        if (request.getModel() != null && !request.getModel().trim().isEmpty()) return request.getModel();
        return config == null ? "qwen2.5-coder:7b" : config.getModel();
    }

    private static String extractMessageContent(Map<String, Object> response) {
        if (response == null) return null;
        Object msg = response.get("message");
        if (!(msg instanceof Map)) return null;
        Object content = ((Map<?, ?>) msg).get("content");
        return content == null ? null : String.valueOf(content);
    }

    private static Map<String, Object> message(String role, String content) {
        Map<String, Object> msg = new HashMap<String, Object>();
        msg.put("role", role);
        msg.put("content", content == null ? "" : content);
        return msg;
    }

    private static AgentEvents noopEvents() {
        return new AgentEvents() {
            @Override public void taskStarted(String taskId) {}
            @Override public void status(String message) {}
            @Override public void token(String token) {}
            @Override public void tool(String path) {}
            @Override public void done(String finalAnswer) {}
            @Override public void error(String message) {}
        };
    }
}
