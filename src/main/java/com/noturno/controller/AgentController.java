package com.noturno.controller;

import com.noturno.model.AgentTask;
import com.noturno.model.ChatRequest;
import com.noturno.repository.AgentTaskRepository;
import com.noturno.service.AgentService;
import com.noturno.service.MetricsService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import javax.annotation.PreDestroy;
import javax.validation.Valid;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Modo Agent: executa uma tarefa com plano + ferramentas e acompanha por SSE
 * (eventos status, token, tool, done, error).
 */
@RestController
@RequestMapping("/agent")
public class AgentController {

    private static final int QUEUE_CAPACITY = 4;

    private final AgentService agentService;
    private final AgentTaskRepository repository;
    private final MetricsService metrics;
    private final ExecutorService executor;

    public AgentController(AgentService agentService, AgentTaskRepository repository,
                           MetricsService metrics) {
        this.agentService = agentService;
        this.repository = repository;
        this.metrics = metrics;
        int threads = Math.max(2, Runtime.getRuntime().availableProcessors());
        final AtomicInteger counter = new AtomicInteger();
        this.executor = new ThreadPoolExecutor(
                threads, threads, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<Runnable>(QUEUE_CAPACITY),
                r -> {
                    Thread t = new Thread(r, "agent-" + counter.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }

    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@Valid @RequestBody ChatRequest request) {
        if (metrics != null) metrics.inc("agent.stream");
        final SseEmitter emitter = new SseEmitter(0L);
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        emitter.onCompletion(() -> cancelled.set(true));
        emitter.onTimeout(() -> {
            cancelled.set(true);
            try { emitter.complete(); } catch (Exception ignored) {}
        });
        emitter.onError(e -> cancelled.set(true));

        try {
            executor.execute(() -> agentService.run(request, new AgentService.AgentEvents() {
                @Override public void taskStarted(String taskId) { send(emitter, "taskId", taskId); }
                @Override public void status(String message) { send(emitter, "status", message); }
                @Override public void token(String token) { send(emitter, "token", token); }
                @Override public void tool(String path) { send(emitter, "tool", path); }
                @Override public void thinking(String text) { send(emitter, "thinking", text); }
                @Override public void toolCall(String name, String arguments) {
                    sendObject(emitter, "tool_call", toolPayload(name, arguments));
                }
                @Override public void toolResult(String name, String result) {
                    sendObject(emitter, "tool_result", toolPayload(name, result));
                }
                @Override public void fileChanged(String path) { send(emitter, "file_changed", path); }
                @Override public void approvalRequired(String proposalId, String path) {
                    send(emitter, "approval_required", proposalId);
                }
                @Override public void testResult(String summary) { send(emitter, "test_result", summary); }
                @Override public void todo(String text) { send(emitter, "todo", text); }
                @Override public void done(String finalAnswer) {
                    send(emitter, "done", finalAnswer);
                    try { emitter.complete(); } catch (Exception ignored) {}
                }
                @Override public void error(String message) {
                    send(emitter, "error", message);
                    try { emitter.complete(); } catch (Exception ignored) {}
                }
            }));
        } catch (RejectedExecutionException rejected) {
            if (metrics != null) metrics.inc("agent.stream.rejected");
            send(emitter, "error", "Servidor ocupado: muitas tarefas Agent simultaneas. Tente novamente.");
            try { emitter.complete(); } catch (Exception ignored) {}
        }
        return emitter;
    }

    @GetMapping("/tasks")
    public ResponseEntity<List<Map<String, Object>>> tasks() {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        for (AgentTask task : repository.findByOrderByCreatedAtDesc()) out.add(summary(task));
        return ResponseEntity.ok(out);
    }

    @GetMapping("/tasks/{taskId}")
    public ResponseEntity<Map<String, Object>> task(@PathVariable String taskId) {
        AgentTask task = repository.findByTaskId(taskId);
        if (task == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(summary(task));
    }

    @PostMapping("/tasks/{taskId}/cancel")
    public ResponseEntity<Map<String, Object>> cancel(@PathVariable String taskId) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("taskId", taskId);
        out.put("cancelled", agentService.cancel(taskId));
        return ResponseEntity.ok(out);
    }

    private Map<String, Object> summary(AgentTask task) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("taskId", task.getTaskId());
        m.put("status", task.getStatus());
        m.put("prompt", truncate(task.getPrompt(), 300));
        m.put("plan", truncate(task.getPlan(), 2000));
        m.put("result", truncate(task.getResult(), 2000));
        m.put("model", task.getModel());
        m.put("createdAt", task.getCreatedAt() == null ? null : task.getCreatedAt().toString());
        m.put("updatedAt", task.getUpdatedAt() == null ? null : task.getUpdatedAt().toString());
        return m;
    }

    private String truncate(String text, int max) {
        if (text == null) return null;
        return text.length() <= max ? text : text.substring(0, max) + "...";
    }

    private boolean send(SseEmitter emitter, String eventName, String data) {
        try {
            emitter.send(SseEmitter.event().name(eventName).data(jsonString(data)));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Envia um evento SSE com payload estruturado (Jackson serializa o objeto). */
    private boolean sendObject(SseEmitter emitter, String eventName, Object data) {
        try {
            emitter.send(SseEmitter.event().name(eventName).data(data));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Payload de tool_call/tool_result: nome da ferramenta + detalhe (argumentos ou resultado). */
    private static Map<String, Object> toolPayload(String name, String detail) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("tool", name == null ? "" : name);
        m.put("detail", detail == null ? "" : detail);
        return m;
    }

    private static String jsonString(String s) {
        if (s == null) return "\"\"";
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': sb.append("\\\\"); break;
                case '"': sb.append("\\\""); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 32) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
