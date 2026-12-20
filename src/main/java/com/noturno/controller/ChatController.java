package com.noturno.controller;

import com.noturno.config.OllamaConfig;
import com.noturno.model.ChatRequest;
import com.noturno.model.ChatResponse;
import com.noturno.service.AgentTrace;
import com.noturno.service.MetricsService;
import com.noturno.service.OllamaService;
import com.noturno.service.WorkspaceService;
import com.noturno.service.WorkspaceService.FileChangeRequest;
import javax.annotation.PreDestroy;
import javax.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

@RestController
@RequestMapping("/chat")
public class ChatController {

    /** Requisicoes SSE que podem aguardar na fila antes de o servidor recusar. */
    private static final int STREAM_QUEUE_CAPACITY = 8;

    private final OllamaService ollamaService;
    private final WorkspaceService workspaceService;
    private final OllamaConfig ollamaConfig;
    private final MetricsService metrics;
    private final ExecutorService chatExecutor;

    public ChatController(OllamaService ollamaService, WorkspaceService workspaceService,
                          OllamaConfig ollamaConfig, MetricsService metrics) {
        this.ollamaService = ollamaService;
        this.workspaceService = workspaceService;
        this.ollamaConfig = ollamaConfig;
        this.metrics = metrics;
        // Pool limitado: evita criar uma thread por conexao SSE (protege contra esgotamento).
        int threads = Math.max(4, Runtime.getRuntime().availableProcessors() * 2);
        final AtomicInteger counter = new AtomicInteger();
        ThreadFactory factory = r -> {
            Thread t = new Thread(r, "chat-stream-" + counter.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
        // Fila LIMITADA: newFixedThreadPool usa fila ilimitada e poderia acumular
        // requisicoes sem limite enquanto o Ollama estiver ocupado.
        this.chatExecutor = new ThreadPoolExecutor(
                threads, threads, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<Runnable>(STREAM_QUEUE_CAPACITY),
                factory,
                new ThreadPoolExecutor.AbortPolicy());
    }

    @PreDestroy
    public void shutdown() {
        chatExecutor.shutdownNow();
    }

    @PostMapping
    public ResponseEntity<ChatResponse> chat(@Valid @RequestBody ChatRequest request) {
        if (metrics != null) metrics.inc("chat.request");
        ChatResponse response = ollamaService.chat(request);
        return ResponseEntity.ok(response);
    }

    @PostMapping(value = "/stream", produces = org.springframework.http.MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@Valid @RequestBody ChatRequest request) {
        if (metrics != null) metrics.inc("chat.stream");
        final SseEmitter emitter = new SseEmitter(0L);
        final AtomicBoolean cancelled = new AtomicBoolean(false);

        emitter.onCompletion(() -> cancelled.set(true));
        emitter.onTimeout(() -> {
            cancelled.set(true);
            try { emitter.complete(); } catch (Exception ignored) {}
        });
        emitter.onError(e -> cancelled.set(true));

        try {
            chatExecutor.execute(() -> {
                try {
                    ollamaService.streamChat(request,
                            token -> {
                                // Se o envio falhar (cliente desconectou), cancela a geracao no servidor.
                                if (!send(emitter, "token", token)) cancelled.set(true);
                            },
                            err -> {
                                send(emitter, "error", err == null ? "erro" : err);
                                try { emitter.complete(); } catch (Exception ignored) {}
                            },
                            finalAnswer -> {
                                send(emitter, "done", finalAnswer);
                                try { emitter.complete(); } catch (Exception ignored) {}
                            },
                            path -> send(emitter, "tool", path),
                            new AgentTrace() {
                                @Override public void status(String message) { send(emitter, "status", message); }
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
                            },
                            cancelled::get);
                } catch (Exception e) {
                    try { emitter.completeWithError(e); } catch (Exception ignored) {}
                }
            });
        } catch (RejectedExecutionException rejected) {
            // Fila cheia: recusa de forma explicita em vez de acumular requisicoes.
            if (metrics != null) metrics.inc("chat.stream.rejected");
            send(emitter, "error", "Servidor ocupado: muitas requisicoes de chat simultaneas. Tente novamente.");
            try { emitter.complete(); } catch (Exception ignored) {}
        }
        return emitter;
    }

    /** Envia um evento SSE; devolve false quando o cliente ja desconectou. */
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
        Map<String, Object> m = new HashMap<String, Object>();
        m.put("tool", name == null ? "" : name);
        m.put("detail", detail == null ? "" : detail);
        return m;
    }

    @PostMapping("/apply")
    public ResponseEntity<Map<String, Object>> applyChanges(@RequestBody List<FileChangeRequest> changes) {
        workspaceService.applyChanges(changes);
        return ResponseEntity.ok(Collections.<String, Object>singletonMap("applied", changes.size()));
    }

    @GetMapping("/status")
    public ResponseEntity<Map<String, String>> ollamaStatus() {
        Map<String, String> statusMap = new HashMap<>();
        statusMap.put("available", String.valueOf(ollamaService.isAvailable()));
        statusMap.put("message", ollamaService.getStatus());
        return ResponseEntity.ok(statusMap);
    }

    @GetMapping("/models")
    public ResponseEntity<Map<String, Object>> listModels() {
        Map<String, Object> modelsMap = new HashMap<>();
        modelsMap.put("models", ollamaService.listModels());
        modelsMap.put("default", ollamaConfig.getModel());
        return ResponseEntity.ok(modelsMap);
    }

    // Codifica como string JSON (com aspas) para transporte SSE seguro (preserva quebras/espacos).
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
