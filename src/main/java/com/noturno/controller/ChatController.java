package com.noturno.controller;

import com.noturno.model.ChatRequest;
import com.noturno.model.ChatResponse;
import com.noturno.service.OllamaService;
import com.noturno.service.WorkspaceService;
import com.noturno.service.WorkspaceService.FileChangeRequest;
import javax.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/chat")
public class ChatController {

    private final OllamaService ollamaService;
    private final WorkspaceService workspaceService;

    public ChatController(OllamaService ollamaService, WorkspaceService workspaceService) {
        this.ollamaService = ollamaService;
        this.workspaceService = workspaceService;
    }

    @PostMapping
    public ResponseEntity<ChatResponse> chat(@Valid @RequestBody ChatRequest request) {
        ChatResponse response = ollamaService.chat(request);
        return ResponseEntity.ok(response);
    }

    @PostMapping(value = "/stream", produces = org.springframework.http.MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@Valid @RequestBody ChatRequest request) {
        final SseEmitter emitter = new SseEmitter(0L);
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                final StringBuilder full = new StringBuilder();
                ollamaService.streamChat(request,
                        token -> {
                            full.append(token);
                            try {
                                // Envia como string JSON para preservar \n, espacos e caracteres especiais sem ambiguidade no SSE.
                                emitter.send(SseEmitter.event().name("token").data(jsonString(token)));
                            } catch (Exception ignored) {}
                        },
                        err -> {
                            try {
                                emitter.send(SseEmitter.event().name("error").data(jsonString(err == null ? "erro" : err)));
                                emitter.complete();
                            } catch (Exception ignored) { try { emitter.completeWithError(new RuntimeException(err)); } catch (Exception ignored2) {} }
                        },
                        () -> {
                            try {
                                emitter.send(SseEmitter.event().name("done").data(jsonString(full.toString())));
                                emitter.complete();
                            } catch (Exception ignored) { try { emitter.complete(); } catch (Exception ignored2) {} }
                        });
            }
        }, "chat-stream");
        t.setDaemon(true);
        t.start();
        return emitter;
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
        modelsMap.put("default", "qwen2.5-coder:7b");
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