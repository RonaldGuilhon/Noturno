package com.noturno.controller;

import com.noturno.intelligence.AskProjectService;
import com.noturno.intelligence.InsightService;
import com.noturno.intelligence.KnowledgeBaseService;
import com.noturno.intelligence.ProjectIntelligenceService;
import com.noturno.intelligence.ProjectMirrorService;
import com.noturno.intelligence.SymbolDictionaryService;
import com.noturno.intelligence.model.CodeSymbol;
import com.noturno.intelligence.model.ProjectIndex;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.file.Files;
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
    private final ProjectMirrorService mirrorService;
    private final SymbolDictionaryService dictionaryService;

    public IntelligenceController(ProjectIntelligenceService intelligenceService,
                                  KnowledgeBaseService knowledgeBaseService,
                                  InsightService insightService,
                                  AskProjectService askProjectService,
                                  ProjectMirrorService mirrorService,
                                  SymbolDictionaryService dictionaryService) {
        this.intelligenceService = intelligenceService;
        this.knowledgeBaseService = knowledgeBaseService;
        this.insightService = insightService;
        this.askProjectService = askProjectService;
        this.mirrorService = mirrorService;
        this.dictionaryService = dictionaryService;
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

    // ---------------------- ETAPA 1: Inventario + Espelhamento .netuno ----------------------

    @PostMapping("/mirror/run")
    public ResponseEntity<Map<String, Object>> mirrorRun() throws Exception {
        return ResponseEntity.ok(mirrorService.run());
    }

    @GetMapping("/mirror/status")
    public ResponseEntity<Map<String, Object>> mirrorStatus() {
        return ResponseEntity.ok(mirrorService.status());
    }

    @PostMapping("/mirror/cancel")
    public ResponseEntity<Map<String, Object>> mirrorCancel() {
        mirrorService.requestCancel();
        return ResponseEntity.ok(mirrorService.status());
    }

    @GetMapping("/mirror/index")
    public ResponseEntity<Map<String, Object>> mirrorIndex() throws Exception {
        Map<String, Object> out = new HashMap<String, Object>();
        java.nio.file.Path root = java.nio.file.Paths.get(".").toAbsolutePath().normalize();
        // resolve from workspace via status/indexPath if present
        Map<String, Object> st = mirrorService.status();
        Object p = st.get("indexPath");
        if (p != null) {
            java.nio.file.Path idx = java.nio.file.Paths.get(String.valueOf(p));
            if (Files.exists(idx)) {
                out.put("exists", Boolean.TRUE);
                out.put("path", idx.toString());
                out.put("content", new String(Files.readAllBytes(idx), java.nio.charset.StandardCharsets.UTF_8));
                return ResponseEntity.ok(out);
            }
        }
        out.put("exists", Boolean.FALSE);
        out.put("message", "Indice nao encontrado. Execute o espelhamento.");
        return ResponseEntity.ok(out);
    }

    @GetMapping("/mirror/files")
    public ResponseEntity<Map<String, Object>> mirrorFiles() throws Exception {
        Map<String, Object> out = new HashMap<String, Object>();
        out.put("files", mirrorService.listMirrorFiles());
        return ResponseEntity.ok(out);
    }

    @PostMapping("/mirror/explain")
    public ResponseEntity<Map<String, Object>> mirrorExplain(@RequestBody Map<String, String> body) throws Exception {
        String path = body == null ? null : body.get("path");
        if (path == null || path.trim().isEmpty()) {
            Map<String, Object> err = new HashMap<String, Object>();
            err.put("error", "path é obrigatório");
            return ResponseEntity.badRequest().body(err);
        }
        return ResponseEntity.ok(mirrorService.explainFileAsync(path));
    }

    @GetMapping("/mirror/explain/status")
    public ResponseEntity<Map<String, Object>> mirrorExplainStatus(@RequestParam("path") String path) {
        return ResponseEntity.ok(mirrorService.getExplainStatus(path));
    }

    // ---------------------- ETAPAS 3-6: Dicionario / Overview ----------------------

    @PostMapping("/dictionary/build")
    public ResponseEntity<Map<String, Object>> dictionaryBuild(@RequestBody(required = false) Map<String, Object> body) throws Exception {
        boolean explain = body != null && Boolean.TRUE.equals(body.get("explain"));
        return ResponseEntity.ok(dictionaryService.buildDictionary(explain));
    }

    @GetMapping("/dictionary/status")
    public ResponseEntity<Map<String, Object>> dictionaryStatus() {
        return ResponseEntity.ok(dictionaryService.status());
    }

    @PostMapping("/dictionary/cancel")
    public ResponseEntity<Map<String, Object>> dictionaryCancel() {
        dictionaryService.requestCancel();
        return ResponseEntity.ok(dictionaryService.status());
    }

    @GetMapping("/dictionary/lookup")
    public ResponseEntity<Map<String, Object>> dictionaryLookup(
            @RequestParam(value = "name", required = false, defaultValue = "") String name,
            @RequestParam(value = "file", required = false, defaultValue = "") String file,
            @RequestParam(value = "line", required = false, defaultValue = "0") int line) {
        return ResponseEntity.ok(dictionaryService.lookup(file, name, line));
    }

    @GetMapping("/dictionary/entries")
    public ResponseEntity<List<Map<String, Object>>> dictionaryEntries(
            @RequestParam(value = "limit", required = false, defaultValue = "0") int limit) {
        return ResponseEntity.ok(dictionaryService.listEntries(limit));
    }

    @PostMapping("/dictionary/explain")
    public ResponseEntity<Map<String, Object>> dictionaryExplain(@RequestBody Map<String, String> body) throws Exception {
        String id = body == null ? null : body.get("id");
        if (id == null || id.trim().isEmpty()) {
            Map<String, Object> err = new HashMap<String, Object>();
            err.put("error", "id e obrigatorio");
            return ResponseEntity.badRequest().body(err);
        }
        return ResponseEntity.ok(dictionaryService.explainSymbolAsync(id));
    }

    @GetMapping("/dictionary/explain/status")
    public ResponseEntity<Map<String, Object>> dictionaryExplainStatus(@RequestParam("id") String id) {
        return ResponseEntity.ok(dictionaryService.getExplainStatus(id));
    }
}
