package com.ide_llm.controller;

import com.ide_llm.intelligence.AskProjectService;
import com.ide_llm.intelligence.InsightService;
import com.ide_llm.intelligence.KnowledgeBaseService;
import com.ide_llm.intelligence.ProjectIntelligenceService;
import com.ide_llm.intelligence.model.CodeSymbol;
import com.ide_llm.intelligence.model.ProjectIndex;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * API do Project Intelligence: análise do workspace, símbolos e dependências.
 * Protegida pela API key (não está na lista de rotas públicas).
 */
@RestController
@RequestMapping("/intelligence")
public class IntelligenceController {

    private final ProjectIntelligenceService intelligenceService;
    private final KnowledgeBaseService knowledgeBaseService;
    private final InsightService insightService;
    private final AskProjectService askProjectService;

    public IntelligenceController(ProjectIntelligenceService intelligenceService,
                                  KnowledgeBaseService knowledgeBaseService,
                                  InsightService insightService,
                                  AskProjectService askProjectService) {
        this.intelligenceService = intelligenceService;
        this.knowledgeBaseService = knowledgeBaseService;
        this.insightService = insightService;
        this.askProjectService = askProjectService;
    }

    @PostMapping("/scan")
    public ResponseEntity<Map<String, Object>> scan(@RequestBody(required = false) Map<String, Object> body) {
        boolean full = body != null && Boolean.TRUE.equals(body.get("full"));
        ProjectIndex index = intelligenceService.scan(full);
        return ResponseEntity.ok(intelligenceService.status());
    }

    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> status() {
        Map<String, Object> out = intelligenceService.status();
        out.put("scan", intelligenceService.scanStatus());
        return ResponseEntity.ok(out);
    }

    @PostMapping("/scan/cancel")
    public ResponseEntity<Map<String, Object>> cancelScan() {
        intelligenceService.requestScanCancel();
        return ResponseEntity.ok(intelligenceService.scanStatus());
    }

    @GetMapping("/overview")
    public ResponseEntity<Map<String, Object>> overview() {
        return ResponseEntity.ok(intelligenceService.status());
    }

    @GetMapping("/search")
    public ResponseEntity<List<String>> search(
            @RequestParam(value = "q", required = false, defaultValue = "") String q,
            @RequestParam(value = "limit", required = false, defaultValue = "100") int limit) {
        return ResponseEntity.ok(intelligenceService.searchToStrings(q, limit));
    }

    @GetMapping("/symbols")
    public ResponseEntity<List<CodeSymbol>> symbols(@RequestParam("file") String file) {
        return ResponseEntity.ok(intelligenceService.symbolsForFile(file));
    }

    @GetMapping("/dependencies")
    public ResponseEntity<Map<String, Object>> dependencies() {
        return ResponseEntity.ok(intelligenceService.dependencies());
    }

    @PostMapping("/docs/generate")
    public ResponseEntity<Map<String, Object>> generateDocs() throws Exception {
        java.nio.file.Path dir = knowledgeBaseService.generate();
        Map<String, Object> out = new HashMap<String, Object>();
        out.put("generated", true);
        out.put("docsDir", dir.toString());
        out.put("overview", dir.resolve("overview.md").toString());
        return ResponseEntity.ok(out);
    }

    @GetMapping("/docs/status")
    public ResponseEntity<Map<String, Object>> docsStatus() {
        java.nio.file.Path dir = knowledgeBaseService.docsDir();
        Map<String, Object> out = new HashMap<String, Object>();
        out.put("exists", java.nio.file.Files.exists(dir.resolve("overview.md")));
        out.put("docsDir", dir.toString());
        out.put("overview", dir.resolve("overview.md").toString());
        return ResponseEntity.ok(out);
    }

    @PostMapping("/insight")
    public ResponseEntity<Map<String, Object>> insight(@RequestBody Map<String, String> body) throws Exception {
        String path = body == null ? null : body.get("path");
        String selection = body == null ? null : body.get("selection");
        String question = body == null ? null : body.get("question");
        return ResponseEntity.ok(insightService.explain(path, selection, question));
    }

    @PostMapping("/ask")
    public ResponseEntity<Map<String, Object>> ask(@RequestBody Map<String, String> body) {
        String question = body == null ? null : body.get("question");
        return ResponseEntity.ok(askProjectService.ask(question));
    }
}
