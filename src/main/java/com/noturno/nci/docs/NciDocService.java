package com.noturno.nci.docs;

import com.noturno.nci.NciIndexStore;
import com.noturno.nci.model.NciAnalysisBundle;
import com.noturno.nci.model.NciAnalysisMetadata;
import com.noturno.nci.model.NciDoc;
import com.noturno.nci.model.NciManifest;
import com.noturno.nci.model.NciSymbolIndex;
import com.noturno.service.WorkspaceService;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Orquestra a geração de documentação, incremental por hash e manifesto. */
@Service
public class NciDocService {

    private static final int MAX_DOC_BYTES = 2 * 1024 * 1024;

    private final WorkspaceService workspaceService;
    private final NciIndexStore store;
    private final NciMarkdownGenerator generator;
    private final NciAiExplainer explainer;
    private final NciValidator validator;

    private volatile boolean generating = false;

    public NciDocService(WorkspaceService workspaceService,
                         NciIndexStore store,
                         NciMarkdownGenerator generator,
                         NciAiExplainer explainer,
                         NciValidator validator) {
        this.workspaceService = workspaceService;
        this.store = store;
        this.generator = generator;
        this.explainer = explainer;
        this.validator = validator;
    }

    public synchronized Map<String, Object> generate(boolean full, boolean ai) {
        generating = true;
        try {
            Path root = workspaceService.getWorkspaceRoot();
            NciAnalysisBundle bundle = loadBundle(root);
            if (bundle.symbols == null || bundle.fileIndex == null) {
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("generated", Boolean.FALSE);
                out.put("message", "Execute a analise NCI antes de gerar a documentacao.");
                return out;
            }

            NciManifest previous = store.loadManifest(root);
            Map<String, String> reuse = new HashMap<String, String>();
            if (!full && previous != null && previous.documents != null) {
                for (NciManifest.Entry e : previous.documents) {
                    if (e == null || !"file".equals(e.kind) || e.stale || e.path == null) continue;
                    Path existing = store.noturnoDir(root).resolve(e.path).normalize();
                    if (!existing.startsWith(store.noturnoDir(root)) || !Files.isRegularFile(existing)) continue;
                    try {
                        byte[] bytes = Files.readAllBytes(existing);
                        if (bytes.length > MAX_DOC_BYTES) continue;
                        reuse.put(e.path, new String(bytes, StandardCharsets.UTF_8));
                    } catch (IOException ignored) {
                        // documento ilegivel sera regenerado
                    }
                }
            }

            boolean useAi = ai && explainer != null && explainer.isEnabled();
            List<NciDoc> docs = generator.generate(root, bundle, useAi ? explainer : null, reuse, useAi);

            int written = 0;
            int unchanged = 0;
            for (NciDoc d : docs) {
                if (writeIfChanged(root, d)) written++;
                else unchanged++;
            }

            int removed = cleanupOrphanFileDocs(root, docs);

            List<String> issues = validator.validate(root, docs, bundle);
            NciManifest manifest = buildManifest(bundle, docs, previous, issues, useAi);
            store.saveManifest(root, manifest);

            NciAnalysisMetadata metadata = bundle.metadata;
            if (metadata != null) {
                metadata.coverage.documentsGenerated = docs.size();
                store.saveMetadata(root, metadata);
            }

            Map<String, Object> out = new LinkedHashMap<String, Object>();
            out.put("generated", Boolean.TRUE);
            out.put("docCount", Integer.valueOf(docs.size()));
            out.put("written", Integer.valueOf(written));
            out.put("unchanged", Integer.valueOf(unchanged));
            out.put("removedOrphans", Integer.valueOf(removed));
            out.put("staleCount", Integer.valueOf(manifest.staleCount));
            out.put("aiEnabled", Boolean.valueOf(useAi));
            out.put("validationValid", Boolean.valueOf(manifest.validationValid));
            out.put("validationIssues", issues);
            out.put("message", "Documentacao gerada em .noturno");
            appendHistory(root, "generate", docs.size(), written, unchanged, removed, issues);
            return out;
        } finally {
            generating = false;
        }
    }

    private void appendHistory(Path root, String action, int docs, int written, int unchanged, int removed, List<String> issues) {
        try {
            Path dir = store.noturnoDir(root).resolve("index");
            Files.createDirectories(dir);
            Path f = dir.resolve("analysis-history.log");
            String ts = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new java.util.Date());
            String line = ts + " | action=" + action + " | docs=" + docs + " | written=" + written + " | unchanged=" + unchanged + " | removedOrphans=" + removed + " | issues=" + (issues == null ? 0 : issues.size()) + System.lineSeparator();
            Files.write(f, line.getBytes(StandardCharsets.UTF_8), java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (Exception ignored) { }
    }

    private int cleanupOrphanFileDocs(Path root, List<NciDoc> docs) {
        int removed = 0;
        try {
            Path filesDir = store.noturnoDir(root).resolve("files").normalize();
            if (!Files.isDirectory(filesDir)) return 0;
            java.util.Set<String> expected = new java.util.HashSet<String>();
            for (NciDoc d : docs) {
                if (d == null || d.path == null) continue;
                if (d.path.startsWith("files/")) expected.add(d.path.replace('\\', '/'));
            }
            final Path base = store.noturnoDir(root).normalize();
            final java.util.List<Path> toDelete = new java.util.ArrayList<Path>();
            Files.walkFileTree(filesDir, new java.nio.file.SimpleFileVisitor<Path>() {
                @Override public java.nio.file.FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes attrs) {
                    Path rel = base.relativize(file.normalize());
                    String rp = rel.toString().replace('\\', '/');
                    if (rp.endsWith(".md") && !expected.contains(rp)) toDelete.add(file);
                    return java.nio.file.FileVisitResult.CONTINUE;
                }
            });
            for (Path p : toDelete) {
                try { Files.deleteIfExists(p); removed++; } catch (Exception ignored) {}
            }
        } catch (Exception ignored) { }
        return removed;
    }

    public Map<String, Object> status() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("generating", Boolean.valueOf(generating));
        out.put("aiEnabled", Boolean.valueOf(explainer != null && explainer.isEnabled()));
        NciManifest manifest = store.loadManifest(workspaceService.getWorkspaceRoot());
        if (manifest == null) {
            out.put("generated", Boolean.FALSE);
            out.put("message", "Documentacao ainda nao gerada");
            return out;
        }
        out.put("generated", Boolean.TRUE);
        out.put("generatedAt", Long.valueOf(manifest.generatedAt));
        out.put("docCount", Integer.valueOf(manifest.docCount));
        out.put("staleCount", Integer.valueOf(manifest.staleCount));
        out.put("validationValid", Boolean.valueOf(manifest.validationValid));
        out.put("validationIssues", manifest.validationIssues);
        out.put("model", manifest.model);
        return out;
    }

    public List<Map<String, Object>> tree() {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        NciManifest manifest = store.loadManifest(workspaceService.getWorkspaceRoot());
        if (manifest == null || manifest.documents == null) return out;
        for (NciManifest.Entry e : manifest.documents) {
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("id", e.id);
            item.put("path", e.path);
            item.put("kind", e.kind);
            item.put("source", e.source);
            item.put("confidence", e.confidence);
            item.put("aiEnhanced", Boolean.valueOf(e.aiEnhanced));
            item.put("stale", Boolean.valueOf(e.stale));
            out.add(item);
        }
        return out;
    }

    /** Le um documento dentro de .noturno, com protecao contra path traversal. */
    public String content(String relativePath) {
        if (relativePath == null || relativePath.trim().isEmpty()) return null;
        Path root = workspaceService.getWorkspaceRoot();
        Path noturno = store.noturnoDir(root).normalize();
        Path file = noturno.resolve(relativePath.replace('\\', '/')).normalize();
        if (!file.startsWith(noturno) || !Files.isRegularFile(file)) return null;
        try {
            byte[] bytes = Files.readAllBytes(file);
            if (bytes.length > MAX_DOC_BYTES) {
                bytes = Arrays.copyOf(bytes, MAX_DOC_BYTES);
            }
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- helpers

    private NciAnalysisBundle loadBundle(Path root) {
        NciAnalysisBundle bundle = new NciAnalysisBundle();
        NciAnalysisMetadata metadata = store.loadMetadata(root);
        bundle.metadata = metadata;
        if (metadata != null) {
            bundle.projectId = metadata.projectId;
            bundle.generatedAt = metadata.generatedAt;
            bundle.model = metadata.model;
        }
        bundle.fileIndex = store.loadFileIndex(root);
        bundle.symbols = store.loadSymbols(root);
        bundle.references = store.loadReferences(root);
        bundle.callGraph = store.loadCallGraph(root);
        bundle.dependencies = store.loadDependencies(root);
        bundle.databaseMap = store.loadDatabaseMap(root);
        if (bundle.symbols == null) bundle.symbols = new NciSymbolIndex();
        return bundle;
    }

    private boolean writeIfChanged(Path root, NciDoc doc) {
        Path file = store.noturnoDir(root).resolve(doc.path).normalize();
        if (!file.startsWith(store.noturnoDir(root))) return false;
        try {
            Path parent = file.getParent();
            if (parent != null) Files.createDirectories(parent);
            String existing = null;
            if (Files.isRegularFile(file)) {
                byte[] bytes = Files.readAllBytes(file);
                if (bytes.length <= MAX_DOC_BYTES) existing = new String(bytes, StandardCharsets.UTF_8);
            }
            if (existing != null && existing.equals(doc.content)) return false;
            Path tmp = file.resolveSibling(file.getFileName().toString() + ".tmp");
            Files.write(tmp, doc.content.getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private NciManifest buildManifest(NciAnalysisBundle bundle, List<NciDoc> docs,
                                      NciManifest previous, List<String> issues, boolean useAi) {
        NciManifest manifest = new NciManifest();
        manifest.projectId = bundle.projectId;
        manifest.generatedAt = bundle.generatedAt == 0 ? System.currentTimeMillis() : bundle.generatedAt;
        manifest.model = bundle.model;
        manifest.docCount = docs.size();
        manifest.validationValid = issues == null || issues.isEmpty();
        if (issues != null) manifest.validationIssues.addAll(issues);

        for (NciDoc d : docs) {
            NciManifest.Entry e = new NciManifest.Entry();
            e.id = d.id;
            e.path = d.path;
            e.kind = d.kind;
            e.source = d.source == null ? "" : d.source;
            e.sourceHash = d.sourceHash == null ? "" : d.sourceHash;
            e.generatedAt = manifest.generatedAt;
            e.confidence = d.confidence;
            e.aiEnhanced = d.aiEnhanced;
            e.stale = false;
            manifest.documents.add(e);
        }

        if (previous != null && previous.documents != null) {
            for (NciManifest.Entry old : previous.documents) {
                if (old == null || old.path == null || containsDoc(manifest, old.path)) continue;
                NciManifest.Entry stale = new NciManifest.Entry();
                stale.id = old.id;
                stale.path = old.path;
                stale.kind = old.kind;
                stale.source = old.source;
                stale.sourceHash = old.sourceHash;
                stale.generatedAt = old.generatedAt;
                stale.confidence = old.confidence;
                stale.aiEnhanced = old.aiEnhanced;
                stale.stale = true;
                manifest.documents.add(stale);
            }
        }
        for (NciManifest.Entry e : manifest.documents) if (e.stale) manifest.staleCount++;
        return manifest;
    }

    private static boolean containsDoc(NciManifest manifest, String path) {
        for (NciManifest.Entry e : manifest.documents) if (path.equals(e.path)) return true;
        return false;
    }
}
