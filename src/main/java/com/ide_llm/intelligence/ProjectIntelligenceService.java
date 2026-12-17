package com.ide_llm.intelligence;

import com.ide_llm.intelligence.ProjectScanner.ScannedFile;
import com.ide_llm.intelligence.model.CodeSymbol;
import com.ide_llm.intelligence.model.FileAnalysis;
import com.ide_llm.intelligence.model.ProjectIndex;
import com.ide_llm.service.WorkspaceService;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Orquestra a análise do projeto: varredura, análise por linguagem,
 * indexação incremental por hash e consultas ao índice.
 */
@Service
public class ProjectIntelligenceService {

    private final WorkspaceService workspaceService;
    private final ProjectScanner scanner;
    private final ProjectIndexStore store;
    private final JavaAnalyzer javaAnalyzer;
    private final TextAnalyzer textAnalyzer;

    private volatile boolean scanRunning = false;
    private volatile boolean scanCancelRequested = false;
    private volatile int scanFilesTotal = 0;
    private volatile int scanFilesProcessed = 0;
    private volatile String scanMessage = "";

    public ProjectIntelligenceService(WorkspaceService workspaceService,
                                      ProjectScanner scanner,
                                      ProjectIndexStore store,
                                      JavaAnalyzer javaAnalyzer,
                                      TextAnalyzer textAnalyzer) {
        this.workspaceService = workspaceService;
        this.scanner = scanner;
        this.store = store;
        this.javaAnalyzer = javaAnalyzer;
        this.textAnalyzer = textAnalyzer;
    }

    /** Analisa o workspace. Se full=false, reaproveita arquivos cujo hash não mudou. */
    public synchronized ProjectIndex scan(boolean full) {
        scanRunning = true;
        scanCancelRequested = false;
        scanFilesProcessed = 0;
        scanMessage = "Iniciando scan...";
        try {
        Path root = workspaceService.getWorkspaceRoot();
        String rootStr = root.toString();
        List<ScannedFile> scanned = scanner.scan();
        scanFilesTotal = scanned.size();

        ProjectIndex previous = store.load(root);
        Map<String, FileAnalysis> cache = new HashMap<String, FileAnalysis>();
        if (!full && previous != null && rootStr.equals(previous.root) && previous.files != null) {
            for (FileAnalysis fa : previous.files) {
                if (fa != null && fa.file != null) cache.put(fa.file, fa);
            }
        }

        ProjectIndex index = new ProjectIndex(rootStr);
        Map<String, Integer> languages = new LinkedHashMap<String, Integer>();
        int symbolCount = 0;
        int analyzed = 0;

        for (ScannedFile sf : scanned) {
            if (scanCancelRequested) {
                scanMessage = "Scan cancelado.";
                break;
            }
            scanFilesProcessed++;
            String hash;
            String content;
            long size;
            try {
                Path file = root.resolve(sf.path).normalize();
                if (!file.startsWith(root)) continue;
                byte[] bytes = Files.readAllBytes(file);
                size = bytes.length;
                hash = sha256(bytes);
                content = new String(bytes, StandardCharsets.UTF_8);
            } catch (Exception e) {
                continue;
            }

            FileAnalysis cached = cache.get(sf.path);
            FileAnalysis fa;
            if (cached != null && hash.equals(cached.hash) && cached.error == null) {
                fa = cached;
            } else if ("java".equals(sf.language)) {
                fa = javaAnalyzer.analyze(sf.path, content, hash);
            } else {
                fa = textAnalyzer.analyze(sf.path, sf.language, content, hash);
            }
            fa.sizeBytes = size;
            index.files.add(fa);

            Integer count = languages.get(sf.language);
            languages.put(sf.language, count == null ? 1 : count + 1);
            if (fa.symbols != null) symbolCount += fa.symbols.size();
            if (fa.error == null) analyzed++;
        }

        index.generatedAt = System.currentTimeMillis();
        index.fileCount = index.files.size();
        index.analyzedFiles = analyzed;
        index.symbolCount = symbolCount;
        index.languages = languages;
        store.save(root, index);
        scanMessage = scanCancelRequested ? "Scan cancelado (indice parcial salvo)." : "Scan concluido.";
        return index;
        } finally {
            scanRunning = false;
            scanCancelRequested = false;
        }
    }

    public void requestScanCancel() { this.scanCancelRequested = true; }

    public Map<String, Object> scanStatus() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("running", Boolean.valueOf(scanRunning));
        out.put("cancelRequested", Boolean.valueOf(scanCancelRequested));
        out.put("filesTotal", Integer.valueOf(scanFilesTotal));
        out.put("filesProcessed", Integer.valueOf(scanFilesProcessed));
        out.put("message", scanMessage);
        return out;
    }

    public ProjectIndex loadIndex() {
        return store.load(workspaceService.getWorkspaceRoot());
    }

    public Map<String, Object> status() {
        ProjectIndex index = loadIndex();
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        if (index == null) {
            out.put("analyzed", false);
            out.put("message", "Projeto ainda não analisado");
            return out;
        }
        out.put("analyzed", true);
        out.put("root", index.root);
        out.put("generatedAt", index.generatedAt);
        out.put("fileCount", index.fileCount);
        out.put("analyzedFiles", index.analyzedFiles);
        out.put("symbolCount", index.symbolCount);
        out.put("languages", index.languages);
        return out;
    }

    public List<Map<String, Object>> search(String query, int limit) {
        ProjectIndex index = loadIndex();
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        if (index == null || index.files == null) return out;
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        int max = limit <= 0 ? 100 : Math.min(limit, 2000);
        for (FileAnalysis fa : index.files) {
            if (fa == null || fa.symbols == null) continue;
            for (CodeSymbol s : fa.symbols) {
                if (out.size() >= max) return out;
                if (!q.isEmpty()) {
                    String hay = (s.name + " " + s.parent + " " + s.kind + " " + s.signature + " " + fa.file).toLowerCase(Locale.ROOT);
                    if (!hay.contains(q)) continue;
                }
                out.add(symbolToMap(fa.file, s));
            }
        }
        return out;
    }

    public List<String> searchToStrings(String query, int limit) {
        List<Map<String, Object>> symbols = search(query, limit);
        List<String> out = new ArrayList<String>();
        for (Map<String, Object> s : symbols) {
            String file = String.valueOf(s.get("file"));
            String name = String.valueOf(s.get("name"));
            String kind = String.valueOf(s.get("kind"));
            Object lineObj = s.get("startLine");
            String line = lineObj == null ? "0" : String.valueOf(lineObj);
            out.add(file + ":" + line + " [" + kind + "] " + name);
        }
        return out;
    }

    public List<CodeSymbol> symbolsForFile(String file) {
        ProjectIndex index = loadIndex();
        List<CodeSymbol> out = new ArrayList<CodeSymbol>();
        if (index == null || file == null) return out;
        String normalized = file.replace('\\', '/');
        for (FileAnalysis fa : index.files) {
            if (fa != null && normalized.equals(fa.file) && fa.symbols != null) {
                out.addAll(fa.symbols);
            }
        }
        return out;
    }

    public Map<String, Object> dependencies() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        ProjectIndex index = loadIndex();
        if (index == null) return out;
        Set<String> imports = new LinkedHashSet<String>();
        Set<String> extendsTypes = new LinkedHashSet<String>();
        Set<String> implementsTypes = new LinkedHashSet<String>();
        Map<String, Set<String>> calls = new LinkedHashMap<String, Set<String>>();
        for (FileAnalysis fa : index.files) {
            if (fa == null) continue;
            if (fa.imports != null) imports.addAll(fa.imports);
            if (fa.extendsTypes != null) extendsTypes.addAll(fa.extendsTypes);
            if (fa.implementsTypes != null) implementsTypes.addAll(fa.implementsTypes);
            if (fa.calls != null) {
                for (FileAnalysis.CallRef c : fa.calls) {
                    if (c == null || c.to == null) continue;
                    Set<String> targets = calls.get(c.from);
                    if (targets == null) {
                        targets = new LinkedHashSet<String>();
                        calls.put(c.from, targets);
                    }
                    targets.add(c.to);
                }
            }
        }
        out.put("imports", imports);
        out.put("extends", extendsTypes);
        out.put("implements", implementsTypes);
        out.put("calls", calls);
        return out;
    }

    private Map<String, Object> symbolToMap(String file, CodeSymbol s) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("file", file);
        m.put("name", s.getQualifiedName());
        m.put("simpleName", s.name);
        m.put("kind", s.kind);
        m.put("typeKind", s.typeKind);
        m.put("signature", s.signature);
        m.put("returnType", s.returnType);
        m.put("startLine", s.startLine);
        m.put("endLine", s.endLine);
        return m;
    }

    private static String sha256(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(bytes);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(bytes.length);
        }
    }
}
