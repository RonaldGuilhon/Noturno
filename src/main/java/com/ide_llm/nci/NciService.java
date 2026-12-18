package com.ide_llm.nci;

import com.ide_llm.config.OllamaConfig;
import com.ide_llm.intelligence.JavaAnalyzer;
import com.ide_llm.intelligence.TextAnalyzer;
import com.ide_llm.intelligence.model.CodeSymbol;
import com.ide_llm.intelligence.model.FileAnalysis;
import com.ide_llm.intelligence.model.ProjectIndex;
import com.ide_llm.nci.model.NciAnalysisMetadata;
import com.ide_llm.nci.model.NciCall;
import com.ide_llm.nci.model.NciCallGraph;
import com.ide_llm.nci.model.NciConstants;
import com.ide_llm.nci.model.NciCoverage;
import com.ide_llm.nci.model.NciDatabaseMap;
import com.ide_llm.nci.model.NciDependencyIndex;
import com.ide_llm.nci.model.NciFileEntry;
import com.ide_llm.nci.model.NciFileIndex;
import com.ide_llm.nci.model.NciReferenceIndex;
import com.ide_llm.nci.model.NciScanSnapshot;
import com.ide_llm.nci.model.NciSymbol;
import com.ide_llm.nci.model.NciSymbolIndex;
import com.ide_llm.nci.model.NciTechnology;
import com.ide_llm.service.WorkspaceService;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * NCI: scanner, indexador estrutural e grafo de relacionamentos.
 * Reutiliza JavaAnalyzer/TextAnalyzer e o indice legado sem duplicar funcionalidade.
 */
@Service
public class NciService {

    private final WorkspaceService workspaceService;
    private final NciScanner scanner;
    final NciIndexStore store;
    private final JavaAnalyzer javaAnalyzer;
    private final TextAnalyzer textAnalyzer;
    private final NciGraphBuilder graphBuilder;
    private final OllamaConfig ollamaConfig;

    private volatile boolean scanRunning = false;
    private volatile boolean cancelRequested = false;
    private volatile int filesTotal = 0;
    private volatile int filesProcessed = 0;
    private volatile String message = "";

    public NciService(WorkspaceService workspaceService,
                      NciScanner scanner,
                      NciIndexStore store,
                      JavaAnalyzer javaAnalyzer,
                      TextAnalyzer textAnalyzer,
                      NciGraphBuilder graphBuilder,
                      OllamaConfig ollamaConfig) {
        this.workspaceService = workspaceService;
        this.scanner = scanner;
        this.store = store;
        this.javaAnalyzer = javaAnalyzer;
        this.textAnalyzer = textAnalyzer;
        this.graphBuilder = graphBuilder;
        this.ollamaConfig = ollamaConfig;
    }

    public synchronized Map<String, Object> analyze(boolean full) {
        scanRunning = true;
        cancelRequested = false;
        filesProcessed = 0;
        filesTotal = 0;
        message = "Iniciando analise NCI...";
        try {
            Path root = workspaceService.getWorkspaceRoot();
            String rootStr = root.toString();
            String projectId = NciStableIds.projectId(rootStr);
            long generatedAt = System.currentTimeMillis();

            NciScanSnapshot snapshot = scanner.scan();
            filesTotal = snapshot.files.size();

            ProjectIndex previousLegacy = store.loadProjectIndex(root);
            NciFileIndex previousFiles = store.loadFileIndex(root);
            Map<String, FileAnalysis> legacyCache = new HashMap<String, FileAnalysis>();
            Map<String, NciFileEntry> entryCache = new HashMap<String, NciFileEntry>();
            if (!full && previousLegacy != null && rootStr.equals(previousLegacy.root) && previousLegacy.files != null) {
                for (FileAnalysis fa : previousLegacy.files) {
                    if (fa != null && fa.file != null) legacyCache.put(fa.file, fa);
                }
            }
            if (!full && previousFiles != null && rootStr.equals(previousFiles.root) && previousFiles.files != null) {
                for (NciFileEntry e : previousFiles.files) {
                    if (e != null && e.path != null) entryCache.put(e.path, e);
                }
            }

            ProjectIndex compatible = new ProjectIndex(rootStr);
            compatible.generatedAt = generatedAt;
            NciFileIndex fileIndex = new NciFileIndex();
            fileIndex.projectId = projectId;
            fileIndex.root = rootStr;
            fileIndex.generatedAt = generatedAt;

            NciSymbolIndex symbolIndex = new NciSymbolIndex();
            symbolIndex.projectId = projectId;
            symbolIndex.generatedAt = generatedAt;

            NciCoverage coverage = new NciCoverage();
            coverage.filesFound = snapshot.filesFound;
            coverage.filesIgnored = snapshot.filesIgnored;
            coverage.filesUnsupported = snapshot.filesUnsupported;
            coverage.filesEligible = snapshot.files.size();

            int symbolCount = 0;
            int analyzed = 0;
            int partial = 0;
            int errors = 0;
            int references = 0;

            for (NciScanSnapshot.ScannedFile sf : snapshot.files) {
                if (cancelRequested) {
                    message = "Analise cancelada (indice parcial salvo).";
                    break;
                }
                filesProcessed++;

                Path file = root.resolve(sf.path).normalize();
                if (!file.startsWith(root) || !Files.isRegularFile(file)) {
                    coverage.filesUnsupported++;
                    continue;
                }

                String hash;
                byte[] bytes;
                try {
                    bytes = Files.readAllBytes(file);
                    hash = sha256(bytes);
                } catch (Exception e) {
                    partial++;
                    errors++;
                    continue;
                }

                FileAnalysis fa = null;
                NciFileEntry entry = null;
                NciFileEntry cachedEntry = entryCache.get(sf.path);
                FileAnalysis cachedLegacy = legacyCache.get(sf.path);
                if (cachedEntry != null && cachedLegacy != null
                        && hash.equals(cachedEntry.hash)
                        && NciConstants.STATUS_OK.equals(cachedEntry.status)) {
                    fa = cachedLegacy;
                    entry = cachedEntry;
                    entry.hash = hash;
                    entry.sizeBytes = bytes.length;
                }

                if (fa == null) {
                    fa = new FileAnalysis(sf.path, sf.language);
                    fa.hash = hash;
                    fa.sizeBytes = bytes.length;

                    if (sf.tooLarge) {
                        fa.error = "Arquivo maior que " + NciConstants.MAX_FILE_BYTES + " bytes; conteudo nao parseado nesta fase";
                    } else {
                        String content = new String(bytes, StandardCharsets.UTF_8);
                        if ("java".equals(sf.language)) {
                            fa = javaAnalyzer.analyze(sf.path, content, hash);
                        } else {
                            fa = textAnalyzer.analyze(sf.path, sf.language, content, hash);
                        }
                        fa.sizeBytes = bytes.length;
                        fa.hash = hash;
                    }
                    entry = toEntry(fa, sf.language, sf.tooLarge);
                }

                compatible.files.add(fa);
                compatible.languages.put(sf.language, Integer.valueOf(valueOrZero(compatible.languages, sf.language) + 1));
                if (fa.symbols != null) symbolCount += fa.symbols.size();
                if (fa.calls != null) references += fa.calls.size();
                if (fa.error == null) analyzed++;
                else {
                    partial++;
                    errors++;
                }

                fileIndex.files.add(entry);
                symbolIndex.symbols.addAll(entry.symbols);
            }

            compatible.generatedAt = generatedAt;
            compatible.fileCount = fileIndex.files.size();
            compatible.analyzedFiles = analyzed;
            compatible.symbolCount = symbolCount;
            compatible.languages = compatible.languages.isEmpty() ? new LinkedHashMap<String, Integer>() : compatible.languages;

            fileIndex.fileCount = fileIndex.files.size();
            fileIndex.symbolCount = symbolCount;
            symbolIndex.symbolCount = symbolIndex.symbols.size();

            NciGraphBuilder.GraphResult graph = graphBuilder.build(root, projectId, generatedAt, fileIndex);
            coverage.referencesFound = graph.references.edgeCount;
            coverage.referencesUnresolved = NciGraphBuilder.unresolvedCount(graph.references);
            coverage.dependenciesFound = graph.dependencies.dependencyCount;
            coverage.databaseTablesFound = graph.databaseMap.tables.size();

            coverage.filesAnalyzed = analyzed;
            coverage.filesPartial = partial;
            coverage.analysisErrors = errors;
            coverage.symbolsFound = symbolCount;
            coverage.referencesFound = references;
            coverage.documentsGenerated = 0;

            if (!message.startsWith("Analise cancelada")) {
                message = "Analise concluida.";
            }

            NciAnalysisMetadata metadata = new NciAnalysisMetadata();
            metadata.projectId = projectId;
            metadata.root = rootStr;
            metadata.generatedAt = generatedAt;
            metadata.model = safeModel();
            metadata.exclusions.addAll(scanner.exclusions());
            metadata.technologies.addAll(scanner.detectTechnologies(snapshot));
            metadata.coverage = coverage;
            metadata.message = message;

            store.saveProjectIndex(root, compatible);
            store.saveFileIndex(root, fileIndex);
            store.saveSymbols(root, symbolIndex);
            store.saveReferences(root, graph.references);
            store.saveCallGraph(root, graph.callGraph);
            store.saveDependencies(root, graph.dependencies);
            store.saveDatabaseMap(root, graph.databaseMap);
            store.saveMetadata(root, metadata);

            return status();
        } finally {
            scanRunning = false;
            cancelRequested = false;
        }
    }

    public void requestCancel() {
        this.cancelRequested = true;
        this.message = "Cancelamento solicitado.";
    }

    public Map<String, Object> status() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        NciAnalysisMetadata metadata = store.loadMetadata(workspaceService.getWorkspaceRoot());
        if (metadata == null) {
            out.put("analyzed", Boolean.FALSE);
            out.put("message", "Projeto ainda nao analisado pelo NCI");
            out.put("scan", scanStatus());
            return out;
        }
        out.put("analyzed", Boolean.TRUE);
        out.put("projectId", metadata.projectId);
        out.put("root", metadata.root);
        out.put("generatedAt", Long.valueOf(metadata.generatedAt));
        out.put("schemaVersion", Integer.valueOf(metadata.schemaVersion));
        out.put("parserVersion", metadata.parserVersion);
        out.put("model", metadata.model);
        out.put("message", metadata.message);
        out.put("coverage", coverageMap(metadata.coverage));
        out.put("technologies", technologiesMap(metadata.technologies));
        out.put("scan", scanStatus());

        NciFileIndex files = store.loadFileIndex(workspaceService.getWorkspaceRoot());
        NciReferenceIndex references = store.loadReferences(workspaceService.getWorkspaceRoot());
        NciCallGraph graph = store.loadCallGraph(workspaceService.getWorkspaceRoot());
        out.put("fileCount", Integer.valueOf(files == null ? 0 : files.fileCount));
        out.put("symbolCount", Integer.valueOf(files == null ? 0 : files.symbolCount));
        out.put("referenceCount", Integer.valueOf(references == null ? 0 : references.edgeCount));
        out.put("callGraphEdges", Integer.valueOf(graph == null ? 0 : graph.edgeCount));
        return out;
    }

    public Map<String, Object> scanStatus() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("running", Boolean.valueOf(scanRunning));
        out.put("cancelRequested", Boolean.valueOf(cancelRequested));
        out.put("filesTotal", Integer.valueOf(filesTotal));
        out.put("filesProcessed", Integer.valueOf(filesProcessed));
        out.put("message", message);
        return out;
    }

    public NciFileIndex files() {
        NciFileIndex index = store.loadFileIndex(workspaceService.getWorkspaceRoot());
        return index == null ? new NciFileIndex() : index;
    }

    public List<NciSymbol> symbols(String query, int limit) {
        NciSymbolIndex index = store.loadSymbols(workspaceService.getWorkspaceRoot());
        List<NciSymbol> out = new ArrayList<NciSymbol>();
        if (index == null || index.symbols == null) return out;
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        int max = limit <= 0 ? 100 : Math.min(limit, 2000);
        for (NciSymbol s : index.symbols) {
            if (s == null) continue;
            if (q.isEmpty() || contains(s.name, q) || contains(s.qualifiedName, q)
                    || contains(s.signature, q) || contains(s.file, q)) {
                out.add(s);
            }
            if (out.size() >= max) break;
        }
        return out;
    }

    public List<NciTechnology> technologies() {
        NciAnalysisMetadata metadata = store.loadMetadata(workspaceService.getWorkspaceRoot());
        if (metadata == null || metadata.technologies == null) return new ArrayList<NciTechnology>();
        return metadata.technologies;
    }

    public NciReferenceIndex references() {
        NciReferenceIndex index = store.loadReferences(workspaceService.getWorkspaceRoot());
        return index == null ? new NciReferenceIndex() : index;
    }

    public NciCallGraph callGraph() {
        NciCallGraph graph = store.loadCallGraph(workspaceService.getWorkspaceRoot());
        return graph == null ? new NciCallGraph() : graph;
    }

    public NciDependencyIndex dependencies() {
        NciDependencyIndex index = store.loadDependencies(workspaceService.getWorkspaceRoot());
        return index == null ? new NciDependencyIndex() : index;
    }

    public NciDatabaseMap databaseMap() {
        NciDatabaseMap map = store.loadDatabaseMap(workspaceService.getWorkspaceRoot());
        if (map == null) {
            map = new NciDatabaseMap();
            map.message = "Nenhuma analise de banco realizada.";
        }
        return map;
    }

    private NciFileEntry toEntry(FileAnalysis fa, String language, boolean tooLarge) {
        NciFileEntry entry = new NciFileEntry();
        entry.path = fa.file;
        entry.language = fa.language == null ? language : fa.language;
        entry.hash = fa.hash;
        entry.sizeBytes = fa.sizeBytes;
        entry.analyzedAt = System.currentTimeMillis();
        entry.error = fa.error;
        if (tooLarge || fa.error != null) {
            entry.status = NciConstants.STATUS_PARTIAL;
        } else {
            entry.status = NciConstants.STATUS_OK;
        }

        if (fa.imports != null) entry.imports.addAll(fa.imports);
        if (fa.extendsTypes != null) entry.extendsTypes.addAll(fa.extendsTypes);
        if (fa.implementsTypes != null) entry.implementsTypes.addAll(fa.implementsTypes);
        if (fa.calls != null) {
            for (FileAnalysis.CallRef c : fa.calls) {
                if (c == null) continue;
                entry.calls.add(new NciCall(c.from, c.to, c.line, "INFERRED"));
            }
        }

        String confidence = "java".equals(entry.language)
                ? NciConstants.CONFIDENCE_FACT : NciConstants.CONFIDENCE_HEURISTIC;
        String source = "java".equals(entry.language) ? "javaparser" : "text-analyzer";
        if (fa.symbols != null) {
            for (CodeSymbol s : fa.symbols) {
                if (s == null) continue;
                String qualified = s.getQualifiedName();
                String signature = s.signature == null ? "" : s.signature;
                NciSymbol ns = new NciSymbol();
                ns.id = NciStableIds.symbolId(fa.file, s.kind, qualified, signature);
                ns.file = fa.file;
                ns.language = entry.language;
                ns.kind = s.kind;
                ns.typeKind = s.typeKind;
                ns.name = s.name;
                ns.qualifiedName = qualified;
                ns.signature = signature;
                ns.returnType = s.returnType;
                if (s.params != null) ns.params.addAll(s.params);
                ns.startLine = s.startLine;
                ns.endLine = s.endLine;
                ns.fileHash = fa.hash;
                ns.confidence = confidence;
                ns.source = source;
                entry.symbols.add(ns);
            }
        }
        entry.symbolCount = entry.symbols.size();
        return entry;
    }

    private Map<String, Object> coverageMap(NciCoverage c) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("filesFound", Integer.valueOf(c.filesFound));
        out.put("filesEligible", Integer.valueOf(c.filesEligible));
        out.put("filesAnalyzed", Integer.valueOf(c.filesAnalyzed));
        out.put("filesPartial", Integer.valueOf(c.filesPartial));
        out.put("filesUnsupported", Integer.valueOf(c.filesUnsupported));
        out.put("filesIgnored", Integer.valueOf(c.filesIgnored));
        out.put("analysisErrors", Integer.valueOf(c.analysisErrors));
        out.put("symbolsFound", Integer.valueOf(c.symbolsFound));
        out.put("referencesFound", Integer.valueOf(c.referencesFound));
        out.put("referencesUnresolved", Integer.valueOf(c.referencesUnresolved));
        out.put("dependenciesFound", Integer.valueOf(c.dependenciesFound));
        out.put("databaseTablesFound", Integer.valueOf(c.databaseTablesFound));
        out.put("documentsGenerated", Integer.valueOf(c.documentsGenerated));
        return out;
    }

    private List<Map<String, Object>> technologiesMap(List<com.ide_llm.nci.model.NciTechnology> technologies) {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        if (technologies == null) return out;
        for (com.ide_llm.nci.model.NciTechnology t : technologies) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("name", t.name);
            m.put("version", t.version);
            m.put("kind", t.kind);
            m.put("evidenceFile", t.evidenceFile);
            m.put("confidence", t.confidence);
            out.add(m);
        }
        return out;
    }

    private int valueOrZero(Map<String, Integer> map, String key) {
        Integer v = map.get(key);
        return v == null ? 0 : v.intValue();
    }

    private boolean contains(String value, String query) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(query);
    }

    private String safeModel() {
        String model = ollamaConfig == null ? null : ollamaConfig.getModel();
        return model == null || model.trim().isEmpty() ? "" : model.trim();
    }

    private static String sha256(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(bytes);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format("%02x", Integer.valueOf(b & 0xff)));
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(bytes.length);
        }
    }
}
