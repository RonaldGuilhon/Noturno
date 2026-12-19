package com.noturno.controller;

import com.noturno.service.HistoryService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/history")
public class HistoryController {

    private final HistoryService historyService;

    public HistoryController(HistoryService historyService) {
        this.historyService = historyService;
    }

    @GetMapping
    public ResponseEntity<List<HistoryService.ConversationSummary>> list() {
        return ResponseEntity.ok(historyService.listConversations());
    }

    @GetMapping("/search")
    public ResponseEntity<List<HistoryService.ConversationSummary>> search(
            @RequestParam(defaultValue = "") String q) {
        return ResponseEntity.ok(historyService.searchConversations(q));
    }

    @GetMapping("/{conversationId}")
    public ResponseEntity<HistoryService.ConversationDetail> get(
            @PathVariable String conversationId) {
        return ResponseEntity.ok(historyService.getConversation(conversationId));
    }

    @PostMapping("/{conversationId}")
    public ResponseEntity<Map<String, String>> save(
            @PathVariable String conversationId,
            @RequestBody List<HistoryService.MessageRequest> messages) {
        String id = historyService.saveConversation(conversationId, messages);
        Map<String, String> result = new HashMap<>();
        result.put("status", "ok");
        result.put("id", id);
        return ResponseEntity.ok(result);
    }

    @DeleteMapping("/{conversationId}")
    public ResponseEntity<Map<String, String>> delete(
            @PathVariable String conversationId) {
        historyService.deleteConversation(conversationId);
        Map<String, String> result = new HashMap<>();
        result.put("status", "ok");
        return ResponseEntity.ok(result);
    }

    @PostMapping("/{conversationId}/rename")
    public ResponseEntity<HistoryService.ConversationSummary> rename(
            @PathVariable String conversationId,
            @RequestBody Map<String, String> body) {
        return ResponseEntity.ok(historyService.renameConversation(conversationId, body.get("title")));
    }

    @GetMapping("/{conversationId}/export")
    public ResponseEntity<String> export(
            @PathVariable String conversationId,
            @RequestParam(defaultValue = "md") String format) {
        String body = historyService.exportConversation(conversationId, format);
        if ("json".equalsIgnoreCase(format)) {
            return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(body);
        }
        return ResponseEntity.ok().contentType(MediaType.TEXT_MARKDOWN).body(body);
    }
}