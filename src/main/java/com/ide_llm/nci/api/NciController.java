package com.ide_llm.nci.api;

import com.ide_llm.nci.NciService;
import com.ide_llm.nci.docs.NciDocService;
import com.ide_llm.nci.model.NciCallGraph;
import com.ide_llm.nci.model.NciDatabaseMap;
import com.ide_llm.nci.model.NciDependencyIndex;
import com.ide_llm.nci.model.NciFileIndex;
import com.ide_llm.nci.model.NciReferenceIndex;
import com.ide_llm.nci.model.NciSymbol;
import com.ide_llm.nci.model.NciTechnology;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** API do NCI. Protegida por X-API-KEY (nao esta nas rotas publicas). */
@RestController
@RequestMapping("/nci")
public class NciController {

    private final NciService nciService;
    private final NciDocService docService;

    public NciController(NciService nciService, NciDocService docService) {
        this.nciService = nciService;
        this.docService = docService;
    }

    @PostMapping("/scan")
    public ResponseEntity<Map<String, Object>> scan(@RequestBody(required = false) Map<String, Object> body) {
        boolean full = body != null && Boolean.TRUE.equals(body.get("full"));
        return ResponseEntity.ok(nciService.analyze(full));
    }

    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> status() {
        return ResponseEntity.ok(nciService.status());
    }

    @PostMapping("/scan/cancel")
    public ResponseEntity<Map<String, Object>> cancel() {
        nciService.requestCancel();
        return ResponseEntity.ok(nciService.scanStatus());
    }

    @GetMapping("/files")
    public ResponseEntity<NciFileIndex> files() {
        return ResponseEntity.ok(nciService.files());
    }

    @GetMapping("/symbols")
    public ResponseEntity<List<NciSymbol>> symbols(
            @RequestParam(value = "q", required = false, defaultValue = "") String q,
            @RequestParam(value = "limit", required = false, defaultValue = "100") int limit) {
        return ResponseEntity.ok(nciService.symbols(q, limit));
    }

    @GetMapping("/technologies")
    public ResponseEntity<List<NciTechnology>> technologies() {
        return ResponseEntity.ok(nciService.technologies());
    }

    @GetMapping("/references")
    public ResponseEntity<NciReferenceIndex> references() {
        return ResponseEntity.ok(nciService.references());
    }

    @GetMapping("/call-graph")
    public ResponseEntity<NciCallGraph> callGraph() {
        return ResponseEntity.ok(nciService.callGraph());
    }

    @GetMapping("/dependencies")
    public ResponseEntity<NciDependencyIndex> dependencies() {
        return ResponseEntity.ok(nciService.dependencies());
    }

    @GetMapping("/database-map")
    public ResponseEntity<NciDatabaseMap> databaseMap() {
        return ResponseEntity.ok(nciService.databaseMap());
    }

    @PostMapping("/docs/generate")
    public ResponseEntity<Map<String, Object>> generateDocs(@RequestBody(required = false) Map<String, Object> body) {
        boolean full = body != null && Boolean.TRUE.equals(body.get("full"));
        boolean ai = body != null && Boolean.TRUE.equals(body.get("ai"));
        return ResponseEntity.ok(docService.generate(full, ai));
    }

    @GetMapping("/docs/status")
    public ResponseEntity<Map<String, Object>> docsStatus() {
        return ResponseEntity.ok(docService.status());
    }

    @GetMapping("/docs/tree")
    public ResponseEntity<List<Map<String, Object>>> docsTree() {
        return ResponseEntity.ok(docService.tree());
    }

    @GetMapping("/docs/content")
    public ResponseEntity<Map<String, Object>> docsContent(@RequestParam("path") String path) {
        String content = docService.content(path);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("path", path);
        out.put("content", content == null ? "" : content);
        out.put("found", content != null);
        return ResponseEntity.ok(out);
    }

    @GetMapping("/coverage")
    public ResponseEntity<Map<String, Object>> coverage() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        Map<String, Object> status = nciService.status();
        Object coverage = status.get("coverage");
        if (coverage != null) out.putAll(castMap(coverage));
        return ResponseEntity.ok(out);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object value) {
        return (Map<String, Object>) value;
    }
}
