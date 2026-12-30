package com.noturno.intelligence;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.noturno.intelligence.ProjectScanner.ScannedFile;
import com.noturno.intelligence.model.CodeSymbol;
import com.noturno.intelligence.model.FileAnalysis;
import com.noturno.service.OllamaService;
import com.noturno.service.WorkspaceService;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * ETAPAS 3-6: dicionario de simbolos, relacionamentos e overview arquitetural.
 * Identificacao deterministica por parser; explicacoes via Ollama (backend, sob demanda).
 * Persistencia em Markdown dentro de .noturno/documentation.
 */
@Service
public class SymbolDictionaryService {

    private final WorkspaceService workspaceService;
    private final ProjectScanner scanner;
    private final JavaAnalyzer javaAnalyzer;
    private final TextAnalyzer textAnalyzer;
    private final OllamaService ollamaService;
    private final ObjectMapper mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    private volatile Map<String, Object> lastStatus = newStatus("Nenhuma analise de dicionario executada.");
    private volatile boolean running = false;
    private volatile boolean cancelRequested = false;
    private final java.util.concurrent.ExecutorService explainExecutor = java.util.concurrent.Executors.newSingleThreadExecutor();
    private final Map<String, Map<String, Object>> explainJobs = java.util.Collections.synchronizedMap(new LinkedHashMap<String, Map<String, Object>>());

    public SymbolDictionaryService(WorkspaceService workspaceService,
                                   ProjectScanner scanner,
                                   JavaAnalyzer javaAnalyzer,
                                   TextAnalyzer textAnalyzer,
                                   OllamaService ollamaService) {
        this.workspaceService = workspaceService;
        this.scanner = scanner;
        this.javaAnalyzer = javaAnalyzer;
        this.textAnalyzer = textAnalyzer;
        this.ollamaService = ollamaService;
    }

    public Map<String, Object> status() {
        Map<String, Object> out = new LinkedHashMap<String, Object>(lastStatus);
        try { Path idx = symbolIndexFile(); if (idx != null && Files.exists(idx)) out.put("indexPath", idx.toString()); } catch (Exception ignored) {}
        return out;
    }

    public void requestCancel() { cancelRequested = true; }

    public synchronized Map<String, Object> buildDictionary(boolean explainWithOllama) throws Exception {
        if (running) { Map<String, Object> out = status(); out.put("message", "Ja existe uma analise em execucao."); return out; }
        running = true; cancelRequested = false;
        try { return doBuild(explainWithOllama); } finally { running = false; }
    }

    private Map<String, Object> doBuild(boolean explainWithOllama) throws Exception {
        Path root = workspaceService.getWorkspaceRoot();
        if (root == null || !Files.isDirectory(root)) throw new IllegalStateException("Nenhum workspace aberto.");
        List<MirrorSource> scanned = scanMirroredSources(root);
        if (scanned.isEmpty()) {
            throw new IllegalStateException("Nenhum arquivo espelhado (.md) encontrado em .noturno/files. Gere o espelho primeiro (Analisar tudo / Gerar espelho).");
        }
        Map<String, SymbolEntry> existing = loadIndexEntries();
        List<SymbolEntry> entries = new ArrayList<SymbolEntry>();
        List<FileAnalysis> analyses = new ArrayList<FileAnalysis>();
        int processed = 0;
        for (MirrorSource sf : scanned) {
            if (cancelRequested) break;
            try {
                FileAnalysis fa = analyzeMirrorSource(root, sf);
                analyses.add(fa);
                for (CodeSymbol s : fa.symbols) {
                    SymbolEntry e = toEntry(fa, s);
                    SymbolEntry prev = existing.get(e.id);
                    if (prev != null && safe(prev.sourceHash).equals(safe(e.sourceHash))) {
                        e.explanation = prev.explanation; e.docPath = prev.docPath; e.explainedAt = prev.explainedAt; e.model = prev.model;
                        e.sourceDocPath = prev.sourceDocPath; e.sourceStatus = prev.sourceStatus; e.explainStatus = prev.explainStatus; e.explainError = prev.explainError; e.explainMdPath = prev.explainMdPath;
                    }
                    entries.add(e);
                }
                if (fa.imports != null) {
                    for (String imp : fa.imports) {
                        SymbolEntry e = new SymbolEntry();
                        e.id = stableId(fa.file, "import", imp, imp, 0, imp);
                        e.kind = "import"; e.name = imp; e.file = fa.file; e.language = fa.language;
                        e.signature = "import " + imp; e.sourceHash = fa.hash; e.startLine = 0; e.endLine = 0;
                        SymbolEntry prev = existing.get(e.id);
                        if (prev != null && safe(prev.sourceHash).equals(safe(e.sourceHash))) {
                            e.explanation = prev.explanation; e.docPath = prev.docPath; e.explainedAt = prev.explainedAt; e.model = prev.model;
                            e.sourceDocPath = prev.sourceDocPath; e.sourceStatus = prev.sourceStatus; e.explainStatus = prev.explainStatus; e.explainError = prev.explainError; e.explainMdPath = prev.explainMdPath;
                        }
                        entries.add(e);
                    }
                }
            } catch (Throwable ignoredFile) {
                // arquivo problematico nao derruba o build inteiro
            }
            processed++;
            if (processed % 10 == 0) updateStatus("Analisando estrutura (dos .md espelhados)... (" + processed + "/" + scanned.size() + ")", processed, scanned.size(), entries.size());
        }
        // salva indice cedo (mesmo se docs falharem, a tabela lista os itens)
        writeSymbolIndex(root, entries);
        try { writeDictionaryDocs(root, entries); writeSymbolIndex(root, entries); } catch (Exception ex) { /* segue: indice ja salvo */ }
        try { writeRelationships(root, analyses); } catch (Exception ex) { /* segue */ }
        if (explainWithOllama) { try { explainEntries(root, entries); writeSymbolIndex(root, entries); } catch (Exception ex) { /* segue */ } }
        try { writeOverview(root, analyses, entries, explainWithOllama); } catch (Exception ex) { /* segue */ }
        Map<String, Object> st = newStatus(cancelRequested ? "Analise cancelada." : "Dicionario/overview gerados.");
        st.put("running", Boolean.FALSE); st.put("cancelled", Boolean.valueOf(cancelRequested));
        st.put("filesScanned", Integer.valueOf(scanned.size()));
        st.put("files", Integer.valueOf(analyses.size())); st.put("symbols", Integer.valueOf(entries.size()));
        st.put("source", ".noturno/files (espelho fiel)");
        st.put("workspaceRoot", root.toString());
        st.put("indexPath", symbolIndexFile().toString()); st.put("dictionaryDir", dictionaryDir().toString()); st.put("overviewDir", overviewDir().toString());
        lastStatus = st;
        return new LinkedHashMap<String, Object>(st);
    }

    public List<Map<String, Object>> listEntries(int limit) {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        List<SymbolEntry> entries = loadIndexEntriesList();
        int max = limit <= 0 ? entries.size() : Math.min(limit, entries.size());
        for (int i = 0; i < entries.size() && i < max; i++) {
            SymbolEntry e = entries.get(i);
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("id", e.id);
            m.put("name", e.name); m.put("kind", e.kind); m.put("typeKind", e.typeKind);
            m.put("category", categoryFor(e.kind, e.typeKind));
            m.put("file", e.file); m.put("startLine", Integer.valueOf(e.startLine)); m.put("endLine", Integer.valueOf(e.endLine));
            m.put("signature", e.signature); m.put("visibility", e.visibility); m.put("parent", e.parent);
            m.put("docPath", e.docPath); m.put("sourceDocPath", e.sourceDocPath); m.put("explainMdPath", e.explainMdPath);
            m.put("sourceStatus", e.sourceStatus == null || e.sourceStatus.isEmpty() ? "PENDENTE" : e.sourceStatus);
            m.put("explainStatus", e.explainStatus == null || e.explainStatus.isEmpty() ? (notBlank(e.explanation)?"CONCLUIDO":"PENDENTE") : e.explainStatus);
            m.put("sourceHash", e.sourceHash);
            m.put("hasExplanation", Boolean.valueOf(notBlank(e.explanation)));
            out.add(m);
        }
        return out;
    }

    public Map<String, Object> lookup(String file, String name, int line) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        try {
            List<SymbolEntry> entries = loadIndexEntriesList();
            SymbolEntry best = null; int bestScore = -1;
            String f = norm(file); String n = safe(name).trim();
            for (SymbolEntry e : entries) {
                if (e.name == null) continue;
                if (!n.equals(e.name) && !n.equals(simpleName(e.name))) continue;
                int score = n.equals(e.name) ? 10 : 5;
                if (!f.isEmpty() && f.equals(norm(e.file))) score += 100;
                if (!f.isEmpty() && norm(e.file).endsWith("/" + f)) score += 40;
                if (line > 0 && e.startLine > 0 && line >= e.startLine && line <= Math.max(e.startLine, e.endLine)) score += 200;
                if (best == null || score > bestScore) { best = e; bestScore = score; }
            }
            if (best == null) { out.put("found", Boolean.FALSE); return out; }
            out.put("found", Boolean.TRUE); out.put("id", best.id); out.put("name", best.name);
            out.put("kind", best.kind); out.put("typeKind", best.typeKind); out.put("file", best.file);
            out.put("startLine", Integer.valueOf(best.startLine)); out.put("endLine", Integer.valueOf(best.endLine));
            out.put("signature", best.signature); out.put("visibility", best.visibility); out.put("parent", best.parent);
            out.put("annotations", best.annotations); out.put("params", best.params); out.put("returnType", best.returnType);
            out.put("explanation", best.explanation); out.put("docPath", best.docPath); out.put("category", categoryFor(best.kind, best.typeKind));
        } catch (Exception e) { out.put("found", Boolean.FALSE); out.put("error", String.valueOf(e.getMessage())); }
        return out;
    }

    private static class MirrorSource {
        final String originPath; // caminho original (relativo ao workspace)
        final String language;
        final String mirrorMdPath; // relativo ao workspace
        final String content; // conteudo original extraido do .md fiel
        final String hash;
        MirrorSource(String originPath, String language, String mirrorMdPath, String content, String hash) {
            this.originPath = originPath; this.language = language; this.mirrorMdPath = mirrorMdPath; this.content = content; this.hash = hash;
        }
    }

    private List<MirrorSource> scanMirroredSources(Path root) throws Exception {
        final List<MirrorSource> out = new ArrayList<MirrorSource>();
        Path filesDir = root.resolve(".noturno").resolve("files");
        if (!Files.isDirectory(filesDir)) return out;
        final List<Path> mdFiles = new ArrayList<Path>();
        Files.walkFileTree(filesDir, new java.nio.file.SimpleFileVisitor<Path>() {
            @Override public java.nio.file.FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes attrs) {
                if (attrs.isRegularFile()) {
                    String name = file.getFileName() == null ? "" : file.getFileName().toString().toLowerCase();
                    if (name.endsWith(".md")) mdFiles.add(file);
                }
                return java.nio.file.FileVisitResult.CONTINUE;
            }
            @Override public java.nio.file.FileVisitResult visitFileFailed(Path file, java.io.IOException exc) { return java.nio.file.FileVisitResult.CONTINUE; }
        });
        java.util.Collections.sort(mdFiles, new java.util.Comparator<Path>() { public int compare(Path a, Path b) { return a.toString().compareToIgnoreCase(b.toString()); } });
        for (Path md : mdFiles) {
            try {
                String mdText = new String(Files.readAllBytes(md), StandardCharsets.UTF_8);
                String relMd = root.relativize(md).toString().replace('\\', '/');
                // origem: remove prefixo .noturno/files/ e sufixo .md
                String origin = relMd;
                if (origin.startsWith(".noturno/files/")) origin = origin.substring(".noturno/files/".length());
                if (origin.toLowerCase().endsWith(".md")) origin = origin.substring(0, origin.length() - 3);
                String originFromMeta = extractMeta(mdText, "Origem:");
                if (notBlank(originFromMeta)) origin = originFromMeta.trim().replace('\\', '/');
                String content = extractOriginalFromMirrorMd(mdText);
                if (content == null) continue; // nao conseguiu extrair fielmente
                String language = LanguageDetector.detect(origin);
                // so analisa linguagens suportadas/uteis (igual scanner)
                if (language == null || "unknown".equals(language)) {
                    // tenta pela extensao
                    language = detectLanguageByExtension(origin);
                }
                if (language == null || "unknown".equals(language)) continue;
                String hash = sha256(content.getBytes(StandardCharsets.UTF_8));
                out.add(new MirrorSource(origin, language, relMd, content, hash));
            } catch (Throwable ignored) { /* pula arquivo espelho problematico */ }
        }
        return out;
    }

    private static String extractMeta(String md, String key) {
        if (md == null) return null;
        String marker = "- " + key;
        int i = md.indexOf(marker);
        if (i < 0) return null;
        int start = i + marker.length();
        int end = md.indexOf('\n', start);
        if (end < 0) end = md.length();
        return md.substring(start, end).trim();
    }

    private static String extractOriginalFromMirrorMd(String md) {
        if (md == null) return null;
        int section = md.indexOf("## Conte");
        int searchFrom = section >= 0 ? section : 0;
        int open = md.indexOf("```", searchFrom);
        if (open < 0) open = md.indexOf("```");
        if (open < 0) return null;
        int openLineEnd = md.indexOf('\n', open);
        if (openLineEnd < 0) return null;
        int bt = 0; while (open + bt < md.length() && md.charAt(open + bt) == '`') bt++;
        String fence = md.substring(open, open + bt);
        String closeMarker = "\n" + fence;
        int closePos = md.lastIndexOf(closeMarker);
        if (closePos < 0 || closePos <= openLineEnd) return null;
        return md.substring(openLineEnd + 1, closePos + 1);
    }

    private static String detectLanguageByExtension(String path) {
        String ext = "";
        int dot = path.lastIndexOf('.');
        if (dot >= 0) ext = path.substring(dot + 1).toLowerCase();
        if ("java".equals(ext)) return "java";
        if ("js".equals(ext) || "jsx".equals(ext)) return "javascript";
        if ("ts".equals(ext) || "tsx".equals(ext)) return "typescript";
        if ("py".equals(ext)) return "python";
        if ("html".equals(ext) || "htm".equals(ext)) return "html";
        if ("css".equals(ext)) return "css";
        if ("xml".equals(ext)) return "xml";
        if ("json".equals(ext)) return "json";
        if ("yml".equals(ext) || "yaml".equals(ext)) return "yaml";
        if ("md".equals(ext)) return "markdown";
        if ("sql".equals(ext)) return "sql";
        if ("properties".equals(ext)) return "properties";
        if ("sh".equals(ext) || "bat".equals(ext) || "ps1".equals(ext) || "cmd".equals(ext)) return "shell";
        if ("txt".equals(ext)) return "text";
        return "unknown";
    }

    private FileAnalysis analyzeMirrorSource(Path root, MirrorSource sf) throws Exception {
        String content = sf.content == null ? "" : sf.content;
        String hash = sf.hash == null ? sha256(content.getBytes(StandardCharsets.UTF_8)) : sf.hash;
        FileAnalysis fa = "java".equals(sf.language) ? javaAnalyzer.analyze(sf.originPath, content, hash) : textAnalyzer.analyze(sf.originPath, sf.language, content, hash);
        fa.sizeBytes = content.getBytes(StandardCharsets.UTF_8).length;
        return fa;
    }

    private FileAnalysis analyzeFile(Path root, ScannedFile sf) throws Exception {
        Path file = root.resolve(sf.path).normalize();
        byte[] bytes = Files.readAllBytes(file);
        String hash = sha256(bytes);
        String content = new String(bytes, StandardCharsets.UTF_8);
        FileAnalysis fa = "java".equals(sf.language) ? javaAnalyzer.analyze(sf.path, content, hash) : textAnalyzer.analyze(sf.path, sf.language, content, hash);
        fa.sizeBytes = bytes.length;
        return fa;
    }

    private SymbolEntry toEntry(FileAnalysis fa, CodeSymbol s) {
        SymbolEntry e = new SymbolEntry();
        e.kind = safe(s.kind); e.typeKind = safe(s.typeKind); e.name = safe(s.name); e.parent = safe(s.parent);
        e.file = safe(s.file); e.language = safe(fa.language); e.signature = safe(s.signature); e.returnType = safe(s.returnType);
        e.params = s.params == null ? new ArrayList<String>() : new ArrayList<String>(s.params);
        e.modifiers = s.modifiers == null ? new ArrayList<String>() : new ArrayList<String>(s.modifiers);
        e.annotations = s.annotations == null ? new ArrayList<String>() : new ArrayList<String>(s.annotations);
        e.visibility = safe(s.visibility); e.isStatic = s.isStatic; e.isAbstract = s.isAbstract;
        e.startLine = s.startLine; e.endLine = s.endLine; e.sourceHash = safe(fa.hash);
        e.id = stableId(e.file, e.kind, e.parent, e.name, e.startLine, e.signature);
        return e;
    }

    private void explainEntries(Path root, List<SymbolEntry> entries) throws Exception {
        int total = entries.size(); int done = 0;
        for (SymbolEntry e : entries) {
            if (cancelRequested) break;
            done++;
            if (notBlank(e.explanation) && "CONCLUIDO".equals(e.explainStatus) && notBlank(e.explainMdPath)) continue;
            updateStatus("Gerando explicacoes (" + done + "/" + total + ")...", done, total, entries.size());
            explainOneEntry(root, e);
        }
        saveIndexEntries(entries);
    }

    private void explainOneEntry(Path root, SymbolEntry e) {
        try {
            e.explainStatus = "EXECUTANDO"; e.explainError = "";
            String answer = ollamaService.chatPlain(
                    "Voce e um assistente tecnico do Noturno. Explique codigo com precisao em portugues (pt-BR), em Markdown simples. "
                    + "Seja objetivo e curto. Use bullets curtos; evite cercas de codigo longas, tabelas grandes e repeticao. "
                    + "Nao invente comportamento. Quando algo nao puder ser confirmado, marque como 'Nao identificado' ou 'Inferencia'. "
                    + "Nao use agentes nem ferramentas; responda apenas com o texto solicitado.",
                    buildExplanationPrompt(root, e));
            if (answer == null || answer.trim().isEmpty()) answer = "(sem resposta)";
            e.explanation = answer.trim(); e.explainedAt = now(); e.model = "ollama";
            e.explainStatus = "CONCLUIDO";
            Path dict = dictionaryDir();
            String cat = categoryFor(e.kind, e.typeKind);
            Path expDoc = dict.resolve("explanation").resolve(cat).resolve(safeFileName(e.id) + ".explicacao.md");
            Files.createDirectories(expDoc.getParent());
            Files.write(expDoc, buildExplanationMarkdown(e).getBytes(StandardCharsets.UTF_8));
            e.explainMdPath = relPath(root, expDoc);
            // atualiza doc consolidado
            Path catDoc = dict.resolve(cat).resolve(safeFileName(e.id) + ".md");
            Files.createDirectories(catDoc.getParent());
            Files.write(catDoc, buildSymbolMarkdown(e).getBytes(StandardCharsets.UTF_8));
            e.docPath = relPath(root, catDoc);
        } catch (Exception ex) {
            e.explainStatus = "ERRO";
            e.explainError = safe(ex.getMessage());
        }
    }

    public Map<String, Object> getExplainStatus(String id) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("id", id);
        Map<String, Object> job = explainJobs.get(id);
        if (job != null) return new LinkedHashMap<String, Object>(job);
        for (SymbolEntry e : loadIndexEntriesList()) {
            if (id != null && id.equals(e.id)) {
                out.put("status", e.explainStatus == null || e.explainStatus.isEmpty() ? (notBlank(e.explanation)?"CONCLUIDO":"PENDENTE") : e.explainStatus);
                out.put("explainMdPath", e.explainMdPath);
                out.put("error", e.explainError);
                out.put("name", e.name);
                return out;
            }
        }
        out.put("status", "PENDENTE");
        return out;
    }

    public Map<String, Object> explainSymbolAsync(final String id) throws Exception {
        final Path root = workspaceService.getWorkspaceRoot();
        if (root == null || !Files.isDirectory(root)) throw new IllegalStateException("Nenhum workspace aberto.");
        if (id == null || id.trim().isEmpty()) throw new IllegalArgumentException("id obrigatorio");
        Map<String, Object> runningJob = explainJobs.get(id);
        if (runningJob != null && "EXECUTANDO".equals(String.valueOf(runningJob.get("status")))) return new LinkedHashMap<String, Object>(runningJob);
        final Map<String, Object> job = new LinkedHashMap<String, Object>();
        job.put("id", id); job.put("status", "EXECUTANDO"); job.put("message", "Gerando explicacao...");
        explainJobs.put(id, job);
        explainExecutor.submit(new Runnable() { public void run() {
            try {
                List<SymbolEntry> entries = loadIndexEntriesList();
                SymbolEntry target = null;
                for (SymbolEntry e : entries) { if (id.equals(e.id)) { target = e; break; } }
                if (target == null) throw new IllegalStateException("Item nao encontrado: " + id);
                target.explainStatus = "EXECUTANDO"; target.explainError = "";
                saveIndexEntries(entries);
                explainOneEntry(root, target);
                saveIndexEntries(entries);
                job.put("status", target.explainStatus);
                job.put("name", target.name);
                job.put("explainMdPath", target.explainMdPath);
                job.put("error", target.explainError);
                job.put("message", "CONCLUIDO".equals(target.explainStatus) ? "Explicacao gerada." : "Falha ao gerar explicacao.");
            } catch (Exception e) {
                job.put("status", "ERRO"); job.put("error", safe(e.getMessage())); job.put("message", "Falha ao gerar explicacao.");
            }
        }});
        Map<String, Object> out = new LinkedHashMap<String, Object>(); out.put("id", id); out.put("status", "EXECUTANDO"); out.put("message", "Explicacao iniciada em segundo plano."); return out;
    }

    private synchronized void saveIndexEntries(List<SymbolEntry> entries) {
        try {
            Path dict = dictionaryDir(); Files.createDirectories(dict);
            Map<String, Object> payload = new LinkedHashMap<String, Object>();
            payload.put("generatedAt", now()); payload.put("count", Integer.valueOf(entries.size())); payload.put("entries", entries);
            Files.write(dict.resolve("symbol-index.json"), mapper.writeValueAsBytes(payload));
        } catch (Exception ignored) {}
    }

    private String buildExplanationPrompt(Path root, SymbolEntry e) {
        String code = extractCode(root, e.file, e.startLine, e.endLine);
        StringBuilder sb = new StringBuilder();
        sb.append("Explique o elemento de codigo abaixo de forma tecnica e objetiva.\n");
        sb.append("Responda em Markdown com as secoes: O que e; Finalidade; Como funciona; Responsabilidade no projeto; Dependencias; Relacoes; Participacao no sistema.\n");
        sb.append("Se algo nao puder ser confirmado, escreva 'Nao identificado' ou 'Inferencia'.\n\n");
        sb.append("- Nome: ").append(e.name).append("\n");
        sb.append("- Tipo: ").append(categoryFor(e.kind, e.typeKind)).append("\n");
        sb.append("- Arquivo: ").append(e.file).append("\n");
        sb.append("- Linhas: ").append(e.startLine).append("-").append(e.endLine).append("\n");
        sb.append("- Assinatura: ").append(safe(e.signature)).append("\n");
        if (notBlank(e.parent)) sb.append("- Pai/Escopo: ").append(e.parent).append("\n");
        if (notBlank(e.visibility)) sb.append("- Visibilidade: ").append(e.visibility).append("\n");
        if (e.annotations != null && !e.annotations.isEmpty()) sb.append("- Anotacoes: ").append(join(e.annotations)).append("\n");
        if (e.params != null && !e.params.isEmpty()) sb.append("- Parametros: ").append(join(e.params)).append("\n");
        if (notBlank(e.returnType)) sb.append("- Retorno: ").append(e.returnType).append("\n");
        sb.append("\nCodigo:\n```\n").append(code).append("\n```\n");
        return sb.toString();
    }

    private String extractCode(Path root, String file, int start, int end) {
        try {
            Path p = root.resolve(file).normalize();
            if (!Files.exists(p)) return "(codigo nao encontrado)";
            List<String> lines = Files.readAllLines(p, StandardCharsets.UTF_8);
            int s = Math.max(1, start <= 0 ? 1 : start);
            int e = end >= s ? end : Math.min(lines.size(), s + 120);
            int max = Math.min(lines.size(), s + 160 - 1);
            if (e > max) e = max;
            StringBuilder sb = new StringBuilder();
            for (int i = s; i <= e && i <= lines.size(); i++) { sb.append(lines.get(i - 1)); if (i < e) sb.append("\n"); }
            String out = sb.toString();
            if (out.length() > 8000) out = out.substring(0, 8000) + "\n/* ... truncado ... */";
            return out;
        } catch (Exception ex) { return "(falha ao ler codigo: " + safe(ex.getMessage()) + ")"; }
    }

    private void writeDictionaryDocs(Path root, List<SymbolEntry> entries) throws Exception {
        Path dict = dictionaryDir(); Files.createDirectories(dict);
        for (String cat : Arrays.asList("classes","interfaces","methods","variables","imports","annotations","components","dependencies","files","source","explanation")) Files.createDirectories(dict.resolve(cat));
        Map<String, List<SymbolEntry>> byFile = new LinkedHashMap<String, List<SymbolEntry>>();
        for (SymbolEntry e : entries) { List<SymbolEntry> list = byFile.get(e.file); if (list == null) { list = new ArrayList<SymbolEntry>(); byFile.put(e.file, list); } list.add(e); }
        for (Map.Entry<String, List<SymbolEntry>> g : byFile.entrySet()) {
            String rel = g.getKey();
            Path out = dict.resolve("files").resolve(rel + ".md");
            Files.createDirectories(out.getParent());
            StringBuilder sb = new StringBuilder();
            sb.append("# Dicionario: ").append(rel).append("\n\n");
            sb.append("- Arquivo: `").append(rel).append("`\n- Gerado em: `").append(now()).append("`\n- Elementos: ").append(g.getValue().size()).append("\n\n");
            for (SymbolEntry e : g.getValue()) {
                try {
                    String cat = categoryFor(e.kind, e.typeKind);
                    Path sourceDoc = dict.resolve("source").resolve(cat).resolve(safeFileName(e.id) + ".source.md");
                    Files.createDirectories(sourceDoc.getParent());
                    Files.write(sourceDoc, buildSourceMarkdown(root, e).getBytes(StandardCharsets.UTF_8));
                    e.sourceDocPath = relPath(root, sourceDoc);
                    e.sourceStatus = "VALIDADO";
                    Path catDoc = dict.resolve(cat).resolve(safeFileName(e.id) + ".md");
                    Files.createDirectories(catDoc.getParent());
                    Files.write(catDoc, buildSymbolMarkdown(e).getBytes(StandardCharsets.UTF_8));
                    e.docPath = relPath(root, catDoc);
                    if (notBlank(e.explanation)) {
                        Path expDoc = dict.resolve("explanation").resolve(cat).resolve(safeFileName(e.id) + ".explicacao.md");
                        Files.createDirectories(expDoc.getParent());
                        Files.write(expDoc, buildExplanationMarkdown(e).getBytes(StandardCharsets.UTF_8));
                        e.explainMdPath = relPath(root, expDoc);
                        e.explainStatus = "CONCLUIDO";
                    } else if (e.explainStatus == null || e.explainStatus.isEmpty()) {
                        e.explainStatus = "PENDENTE";
                    }
                    sb.append("## ").append(e.name).append("\n\n");
                    sb.append("- Tipo: ").append(cat).append("\n- Assinatura: `").append(safe(e.signature)).append("`\n- Linhas: ").append(e.startLine).append("-").append(e.endLine).append("\n");
                    sb.append("- Copia fiel: [source](").append("../source/").append(cat).append("/").append(safeFileName(e.id)).append(".source.md)\n");
                    if (notBlank(e.explainMdPath)) sb.append("- Explicacao: [explicacao](").append("../explanation/").append(cat).append("/").append(safeFileName(e.id)).append(".explicacao.md)\n");
                    sb.append("- Documentacao: [").append(cat).append("/").append(safeFileName(e.id)).append(".md](").append("../").append(cat).append("/").append(safeFileName(e.id)).append(".md)\n");
                    sb.append("- Status: copia=").append(safe(e.sourceStatus)).append(" | explicacao=").append(safe(e.explainStatus)).append("\n\n");
                    sb.append(notBlank(e.explanation) ? e.explanation : "_Nao explicado pelo Ollama (pendente)._").append("\n\n---\n\n");
                } catch (Exception ignoredEntry) {
                    e.sourceStatus = "ERRO";
                }
            }
            Files.write(out, sb.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    private String buildSourceMarkdown(Path root, SymbolEntry e) {
        String code = extractCode(root, e.file, e.startLine, e.endLine);
        StringBuilder sb = new StringBuilder();
        sb.append("# Copia fiel: ").append(e.name).append("\n\n");
        sb.append("- ID: ").append(safe(e.id)).append("\n");
        sb.append("- Categoria: ").append(categoryFor(e.kind, e.typeKind)).append("\n");
        sb.append("- Nome: ").append(safe(e.name)).append("\n");
        sb.append("- Arquivo origem: `").append(safe(e.file)).append("`\n");
        sb.append("- Linhas: ").append(e.startLine).append("-").append(e.endLine).append("\n");
        sb.append("- Assinatura: `").append(safe(e.signature)).append("`\n");
        sb.append("- Hash do arquivo origem: `").append(safe(e.sourceHash)).append("`\n");
        sb.append("- Hash do trecho: `").append(shortHash(code)).append("`\n");
        sb.append("- Gerado em: `").append(now()).append("`\n");
        sb.append("\n---\n\n## Conteudo original (trecho)\n\n```text\n");
        sb.append(code == null ? "" : code);
        if (code != null && !code.endsWith("\n")) sb.append("\n");
        sb.append("```\n");
        return sb.toString();
    }

    private String buildExplanationMarkdown(SymbolEntry e) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Explicacao: ").append(e.name).append("\n\n");
        sb.append("- ID: ").append(safe(e.id)).append("\n");
        sb.append("- Arquivo: `").append(safe(e.file)).append("`\n");
        sb.append("- Linhas: ").append(e.startLine).append("-").append(e.endLine).append("\n");
        sb.append("- Gerado em: `").append(now()).append("`\n");
        sb.append("- Modelo: Ollama (chatPlain)\n");
        sb.append("- Hash da origem: `").append(safe(e.sourceHash)).append("`\n");
        if (notBlank(e.sourceDocPath)) sb.append("- Copia fiel: `").append(safe(e.sourceDocPath)).append("`\n");
        sb.append("\n---\n\n");
        sb.append(notBlank(e.explanation) ? e.explanation : "(sem explicacao)");
        sb.append("\n");
        return sb.toString();
    }

    private String buildSymbolMarkdown(SymbolEntry e) {
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(e.name).append("\n\n");
        sb.append("- Categoria: ").append(categoryFor(e.kind, e.typeKind)).append("\n");
        sb.append("- Tipo: ").append(safe(e.kind)).append(notBlank(e.typeKind) ? " (" + e.typeKind + ")" : "").append("\n");
        sb.append("- Arquivo: `").append(safe(e.file)).append("`\n");
        sb.append("- Linhas: ").append(e.startLine).append("-").append(e.endLine).append("\n");
        sb.append("- Assinatura: `").append(safe(e.signature)).append("`\n");
        if (notBlank(e.parent)) sb.append("- Pai/Escopo: `").append(safe(e.parent)).append("`\n");
        if (notBlank(e.visibility)) sb.append("- Visibilidade: ").append(e.visibility).append("\n");
        if (e.isStatic) sb.append("- Static: sim\n");
        if (e.isAbstract) sb.append("- Abstract: sim\n");
        if (notBlank(e.returnType)) sb.append("- Retorno: `").append(safe(e.returnType)).append("`\n");
        if (e.params != null && !e.params.isEmpty()) sb.append("- Parametros: ").append(join(e.params)).append("\n");
        if (e.annotations != null && !e.annotations.isEmpty()) sb.append("- Anotacoes: ").append(join(e.annotations)).append("\n");
        if (e.modifiers != null && !e.modifiers.isEmpty()) sb.append("- Modificadores: ").append(join(e.modifiers)).append("\n");
        sb.append("- Hash da origem: `").append(safe(e.sourceHash)).append("`\n");
        sb.append("- Status copia fiel: ").append((e.sourceStatus==null||e.sourceStatus.isEmpty()?"PENDENTE":e.sourceStatus)).append("\n");
        sb.append("- Status explicacao: ").append(safe(e.explainStatus==null||e.explainStatus.isEmpty()?"PENDENTE":e.explainStatus)).append("\n");
        if (notBlank(e.explainedAt)) sb.append("- Explicado em: `").append(e.explainedAt).append("`\n");
        sb.append("\n## Explicacao\n\n").append(notBlank(e.explanation) ? e.explanation : "_Pendente. Execute a explicacao (Ollama)._").append("\n");
        sb.append("\n## Rastreabilidade\n\n");
        sb.append("- Codigo original: `").append(safe(e.file)).append("` (linhas ").append(e.startLine).append("-").append(e.endLine).append(")\n");
        if (notBlank(e.sourceDocPath)) sb.append("- Copia fiel (item): `").append(safe(e.sourceDocPath)).append("`\n");
        if (notBlank(e.explainMdPath)) sb.append("- Explicacao (item): `").append(safe(e.explainMdPath)).append("`\n");
        sb.append("- Espelho fiel do arquivo: `.noturno/files/").append(safe(e.file)).append(".md`\n");
        sb.append("- Explicacao do arquivo: `.noturno/explanations/").append(safe(e.file)).append(".explicacao.md`\n");
        return sb.toString();
    }

    private void writeSymbolIndex(Path root, List<SymbolEntry> entries) throws Exception {
        Path dict = dictionaryDir(); Files.createDirectories(dict);
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("generatedAt", now()); payload.put("count", Integer.valueOf(entries.size())); payload.put("entries", entries);
        Files.write(dict.resolve("symbol-index.json"), mapper.writeValueAsBytes(payload));
        StringBuilder sb = new StringBuilder();
        sb.append("# SYMBOL_INDEX\n\nGerado em: `").append(now()).append("`  \nTotal de elementos: ").append(entries.size()).append("\n\n");
        sb.append("| Nome | Categoria | Arquivo | Linhas | Assinatura | Doc |\n|---|---|---:|---|---|\n");
        for (SymbolEntry e : entries) {
            String cat = categoryFor(e.kind, e.typeKind);
            String doc = e.docPath == null ? "" : e.docPath.replace('\\','/');
            sb.append("| `").append(esc(e.name)).append("` | ").append(esc(cat)).append(" | `").append(esc(e.file)).append("` | ")
              .append(e.startLine).append("-").append(e.endLine).append(" | `").append(esc(trunc(e.signature, 120))).append("` | ");
            if (!doc.isEmpty()) sb.append("[abrir](").append(escLink(relToDict(doc))).append(")"); else sb.append("-");
            sb.append(" |\n");
        }
        Files.write(symbolIndexFile(), sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    private void writeRelationships(Path root, List<FileAnalysis> analyses) throws Exception {
        Path relDir = relationshipsDir(); Files.createDirectories(relDir);
        StringBuilder deps = new StringBuilder(); deps.append("# DEPENDENCIES\n\nGerado em: `").append(now()).append("`\n\n| Arquivo | Import/Dependencia | Tipo |\n|---|---|---|\n");
        StringBuilder classes = new StringBuilder(); classes.append("# CLASS_RELATIONSHIPS\n\nGerado em: `").append(now()).append("`\n\n| Arquivo | Classe | Relacao | Alvo | Evidencia |\n|---|---|---|---|---|\n");
        StringBuilder calls = new StringBuilder(); calls.append("# CALL_GRAPH\n\nGerado em: `").append(now()).append("`\n\n| Arquivo | Origem | Chama | Linha | Evidencia |\n|---|---|---|---:|---|\n");
        StringBuilder comps = new StringBuilder(); comps.append("# COMPONENT_RELATIONSHIPS\n\nGerado em: `").append(now()).append("`\n\n| Arquivo | Componente/Tipo | Relacao | Alvo | Evidencia |\n|---|---|---|---|---|\n");
        Set<String> depSeen = new HashSet<String>();
        for (FileAnalysis fa : analyses) {
            if (fa == null) continue;
            if (fa.imports != null) for (String imp : fa.imports) { String k = fa.file+"|import|"+imp; if (!depSeen.add(k)) continue; deps.append("| `").append(esc(fa.file)).append("` | `").append(esc(imp)).append("` | import (comprovado) |\n"); }
            if (fa.extendsTypes != null) for (String t : fa.extendsTypes) { classes.append("| `").append(esc(fa.file)).append("` | ").append(esc(primaryType(fa))).append(" | extends (comprovado) | `").append(esc(t)).append("` | declaracao no codigo |\n"); comps.append("| `").append(esc(fa.file)).append("` | ").append(esc(primaryType(fa))).append(" | extends | `").append(esc(t)).append("` | AST JavaParser |\n"); }
            if (fa.implementsTypes != null) for (String t : fa.implementsTypes) classes.append("| `").append(esc(fa.file)).append("` | ").append(esc(primaryType(fa))).append(" | implements (comprovado) | `").append(esc(t)).append("` | declaracao no codigo |\n");
            if (fa.calls != null) { int n=0; for (FileAnalysis.CallRef c : fa.calls) { if (c==null) continue; calls.append("| `").append(esc(fa.file)).append("` | `").append(esc(c.from)).append("` | `").append(esc(c.to)).append("` | ").append(c.line).append(" | chamada encontrada por AST |\n"); n++; if (n>500){ calls.append("| `").append(esc(fa.file)).append("` | ... | ... | 0 | truncado (limite de 500 por arquivo) |\n"); break; } } }
        }
        Files.write(relDir.resolve("DEPENDENCIES.md"), deps.toString().getBytes(StandardCharsets.UTF_8));
        Files.write(relDir.resolve("CLASS_RELATIONSHIPS.md"), classes.toString().getBytes(StandardCharsets.UTF_8));
        Files.write(relDir.resolve("CALL_GRAPH.md"), calls.toString().getBytes(StandardCharsets.UTF_8));
        Files.write(relDir.resolve("COMPONENT_RELATIONSHIPS.md"), comps.toString().getBytes(StandardCharsets.UTF_8));
        StringBuilder idx = new StringBuilder(); idx.append("# SYMBOL_INDEX (relacionamentos)\n\nGerado em: `").append(now()).append("`\n\n- [DEPENDENCIES.md](DEPENDENCIES.md)\n- [CLASS_RELATIONSHIPS.md](CLASS_RELATIONSHIPS.md)\n- [CALL_GRAPH.md](CALL_GRAPH.md)\n- [COMPONENT_RELATIONSHIPS.md](COMPONENT_RELATIONSHIPS.md)\n");
        Files.write(relDir.resolve("SYMBOL_INDEX.md"), idx.toString().getBytes(StandardCharsets.UTF_8));
    }

    private void writeOverview(Path root, List<FileAnalysis> analyses, List<SymbolEntry> entries, boolean explainWithOllama) throws Exception {
        Path ov = overviewDir(); Files.createDirectories(ov);
        Map<String,Integer> byLang = new LinkedHashMap<String,Integer>(); Map<String,Integer> byDir = new LinkedHashMap<String,Integer>(); Set<String> techs = new LinkedHashSet<String>();
        for (FileAnalysis fa : analyses) { if (fa==null) continue; byLang.put(safe(fa.language), Integer.valueOf((byLang.containsKey(safe(fa.language))?byLang.get(safe(fa.language)).intValue():0)+1)); String dir = dirOf(fa.file); byDir.put(dir, Integer.valueOf((byDir.containsKey(dir)?byDir.get(dir).intValue():0)+1)); detectTech(fa, techs); }
        write(ov.resolve("PROJECT_OVERVIEW.md"), buildProjectOverview(root, analyses, entries, byLang, techs));
        write(ov.resolve("ARCHITECTURE.md"), buildArchitecture(root, analyses, entries, byDir, techs));
        write(ov.resolve("DIRECTORY_STRUCTURE.md"), buildDirectoryStructure(byDir, analyses));
        write(ov.resolve("DEPENDENCY_MAP.md"), "# DEPENDENCY_MAP\n\nVeja [../relationships/DEPENDENCIES.md](../relationships/DEPENDENCIES.md) e [../relationships/CLASS_RELATIONSHIPS.md](../relationships/CLASS_RELATIONSHIPS.md).\n\nGerado em: `" + now() + "`\n");
        write(ov.resolve("EXECUTION_FLOWS.md"), buildExecutionFlows(analyses));
        write(ov.resolve("DATABASE_MAP.md"), buildDatabaseMap(analyses, entries));
        write(ov.resolve("COMPONENT_MAP.md"), buildComponentMap(entries));
        write(ov.resolve("TECHNOLOGIES.md"), buildTechnologies(byLang, techs));
        write(ov.resolve("ENTRY_POINTS.md"), buildEntryPoints(analyses, entries));
        write(ov.resolve("TECHNICAL_SUMMARY.md"), buildTechnicalSummary(root, analyses, entries, byLang, techs));
        if (explainWithOllama) {
            try {
                String context = compactOverviewContext(root, analyses, byLang, techs);
                String answer = ollamaService.chatPlain(
                        "Voce e um arquiteto de software. Analise o contexto factual do projeto e produza um resumo arquitetural em pt-BR Markdown. Nao invente componentes inexistentes. Marque inferencias como 'Inferencia'.",
                        "Com base no contexto abaixo, gere: visao geral, arquitetura provavel, fluxos principais, pontos de atencao.\n\n" + context);
                if (answer != null && !answer.trim().isEmpty()) write(ov.resolve("ARCHITECTURE_AI_SUMMARY.md"), "# ARCHITECTURE_AI_SUMMARY\n\nGerado em: `" + now() + "`\n\n" + answer.trim() + "\n");
            } catch (Exception ignored) {}
        }
    }

    private String buildProjectOverview(Path root, List<FileAnalysis> analyses, List<SymbolEntry> entries, Map<String,Integer> byLang, Set<String> techs) {
        StringBuilder sb = new StringBuilder();
        sb.append("# PROJECT_OVERVIEW\n\n- Raiz: `").append(root).append("`\n- Gerado em: `").append(now()).append("`\n- Arquivos analisados: ").append(analyses.size()).append("\n- Elementos identificados: ").append(entries.size()).append("\n\n");
        sb.append("## Linguagens\n\n"); for (Map.Entry<String,Integer> e: byLang.entrySet()) sb.append("- ").append(e.getKey()).append(": ").append(e.getValue()).append("\n");
        sb.append("\n## Tecnologias identificadas (evidencia)\n\n"); if (techs.isEmpty()) sb.append("- Nao identificado\n"); else for (String t: techs) sb.append("- ").append(t).append("\n");
        sb.append("\n## Artefatos\n\n- [ARCHITECTURE.md](ARCHITECTURE.md)\n- [DIRECTORY_STRUCTURE.md](DIRECTORY_STRUCTURE.md)\n- [DEPENDENCY_MAP.md](DEPENDENCY_MAP.md)\n- [EXECUTION_FLOWS.md](EXECUTION_FLOWS.md)\n- [DATABASE_MAP.md](DATABASE_MAP.md)\n- [COMPONENT_MAP.md](COMPONENT_MAP.md)\n- [TECHNOLOGIES.md](TECHNOLOGIES.md)\n- [ENTRY_POINTS.md](ENTRY_POINTS.md)\n- [TECHNICAL_SUMMARY.md](TECHNICAL_SUMMARY.md)\n");
        return sb.toString();
    }
    private String buildArchitecture(Path root, List<FileAnalysis> analyses, List<SymbolEntry> entries, Map<String,Integer> byDir, Set<String> techs) {
        StringBuilder sb = new StringBuilder();
        sb.append("# ARCHITECTURE\n\nGerado em: `").append(now()).append("`\n\n## Evidencias estruturais\n\n");
        sb.append("- Diretorios com codigo: ").append(byDir.size()).append("\n- Arquivos analisados: ").append(analyses.size()).append("\n- Simbolos/elementos: ").append(entries.size()).append("\n\n");
        sb.append("## Camadas/organizacao (inferencias baseadas em nomes e pacotes)\n\n");
        for (Map.Entry<String,Integer> e : byDir.entrySet()) { String d = e.getKey(); String dl = d.toLowerCase(Locale.ROOT); String hint = ""; if (dl.contains("controller")) hint = "possivel camada de entrada/API (inferencia por nome)"; else if (dl.contains("service")) hint = "possivel camada de servico/regra (inferencia por nome)"; else if (dl.contains("repository") || dl.contains("dao")) hint = "possivel acesso a dados (inferencia por nome)"; else if (dl.contains("model") || dl.contains("entity")) hint = "possivel modelo/dominio (inferencia por nome)"; else if (dl.contains("view") || dl.contains("ui") || dl.contains("desktop")) hint = "possivel interface/cliente (inferencia por nome)"; else if (dl.contains("config") || dl.contains("security")) hint = "configuracao/seguranca (inferencia por nome)"; sb.append("- `").append(esc(d)).append("` (").append(e.getValue()).append(" arquivo(s))").append(hint.isEmpty()?"":" - "+hint).append("\n"); }
        sb.append("\n## Diagrama (Mermaid - inferencia estrutural)\n\n```mermaid\nflowchart TD\n  UI[Interface/Desktop/API] --> SVC[Servicos/Regras]\n  SVC --> DATA[Persistencia/Dados]\n  SVC --> DOCS[Documentacao .noturno]\n```\n\n_Observacao: diagrama simplificado; confirmar por relacionamentos em `relationships/`._\n");
        return sb.toString();
    }
    private String buildDirectoryStructure(Map<String,Integer> byDir, List<FileAnalysis> analyses) { StringBuilder sb = new StringBuilder(); sb.append("# DIRECTORY_STRUCTURE\n\nGerado em: `").append(now()).append("`\n\n| Diretorio | Arquivos | Responsabilidade (evidencia/inferencia) |\n|---|---:|---|\n"); for (Map.Entry<String,Integer> e : byDir.entrySet()) sb.append("| `").append(esc(e.getKey())).append("` | ").append(e.getValue()).append(" | ").append(esc(dirResponsibility(e.getKey()))).append(" |\n"); return sb.toString(); }
    private String dirResponsibility(String d) { String dl = d.toLowerCase(Locale.ROOT); if (dl.contains("controller")) return "Controladores/endpoints (inferencia por nome)"; if (dl.contains("service")) return "Servicos/regras de negocio (inferencia por nome)"; if (dl.contains("repository")) return "Repositorios/persistencia (inferencia por nome)"; if (dl.contains("model")) return "Modelos/DTOs/entidades (inferencia por nome)"; if (dl.contains("intelligence")) return "Analise de projeto e geracao de conhecimento (evidencia no codigo)"; if (dl.contains("desktop")) return "Interface desktop JavaFX (evidencia por pacote)"; if (dl.contains("docs")) return "Documentacao tecnica e indexacao (evidencia por pacote)"; if (dl.contains("security")) return "Seguranca/autenticacao (inferencia por nome)"; if (dl.equals("") || dl.equals(".")) return "Raiz do modulo"; return "Nao identificado automaticamente; revisar arquivos do diretorio"; }
    private String buildExecutionFlows(List<FileAnalysis> analyses) { StringBuilder sb = new StringBuilder(); sb.append("# EXECUTION_FLOWS\n\nGerado em: `").append(now()).append("`\n\n## Fluxos identificados (evidencia estatica)\n\n"); for (FileAnalysis fa : analyses) { if (fa == null || fa.file == null) continue; String l = fa.file.toLowerCase(Locale.ROOT); if (l.endsWith("application.java") || l.contains("controller") || l.contains("main")) sb.append("- Entrada/fluxo potencial: `").append(esc(fa.file)).append("`\n"); } sb.append("\n## Diagrama (alto nivel)\n\n```mermaid\nsequenceDiagram\n  participant U as Usuario\n  participant UI as Desktop/UI\n  participant API as Backend\n  participant FS as .noturno/documentation\n  U->>UI: Acao\n  UI->>API: Requisicao\n  API->>FS: Le/escreve Markdown\n  API-->>UI: Resposta\n```\n\n_Confirmar fluxos detalhados com CALL_GRAPH.md e codigo-fonte._\n"); return sb.toString(); }
    private String buildDatabaseMap(List<FileAnalysis> analyses, List<SymbolEntry> entries) { StringBuilder sb = new StringBuilder(); sb.append("# DATABASE_MAP\n\nGerado em: `").append(now()).append("`\n\n## Evidencias\n\n"); boolean any=false; for (FileAnalysis fa: analyses){ if(fa==null) continue; String f=safe(fa.file).toLowerCase(Locale.ROOT); if (f.endsWith(".sql")||f.contains("persistence")||f.contains("repository")||f.contains("entity")) { sb.append("- `").append(esc(fa.file)).append("` (possivel relacao com persistencia)\n"); any=true; } if (fa.imports!=null) for (String imp: fa.imports){ String il=imp.toLowerCase(Locale.ROOT); if (il.contains("jakarta.persistence")||il.contains("javax.persistence")||il.contains("hibernate")||il.contains("jdbc")) { sb.append("- Import de persistencia em `").append(esc(fa.file)).append("`: `").append(esc(imp)).append("`\n"); any=true; } } } if(!any) sb.append("- Nao identificado por evidencia estatica.\n"); return sb.toString(); }
    private String buildComponentMap(List<SymbolEntry> entries) { StringBuilder sb=new StringBuilder(); sb.append("# COMPONENT_MAP\n\nGerado em: `").append(now()).append("`\n\n| Componente | Tipo | Arquivo | Linhas |\n|---|---|---|---:|\n"); for (SymbolEntry e: entries){ if(!"type".equals(e.kind)) continue; sb.append("| `").append(esc(e.name)).append("` | ").append(esc(categoryFor(e.kind,e.typeKind))).append(" | `").append(esc(e.file)).append("` | ").append(e.startLine).append("-").append(e.endLine).append(" |\n"); } return sb.toString(); }
    private String buildTechnologies(Map<String,Integer> byLang, Set<String> techs) { StringBuilder sb=new StringBuilder(); sb.append("# TECHNOLOGIES\n\nGerado em: `").append(now()).append("`\n\n## Linguagens\n\n"); for (Map.Entry<String,Integer> e: byLang.entrySet()) sb.append("- ").append(e.getKey()).append(": ").append(e.getValue()).append(" arquivo(s)\n"); sb.append("\n## Frameworks/Bibliotecas (evidencia por imports/arquivos)\n\n"); if (techs.isEmpty()) sb.append("- Nao identificado\n"); else for (String t: techs) sb.append("- ").append(t).append("\n"); return sb.toString(); }
    private String buildEntryPoints(List<FileAnalysis> analyses, List<SymbolEntry> entries) { StringBuilder sb=new StringBuilder(); sb.append("# ENTRY_POINTS\n\nGerado em: `").append(now()).append("`\n\n"); for (SymbolEntry e: entries){ if("method".equals(e.kind) && "main".equals(e.name)) sb.append("- Metodo main: `").append(esc(e.parent)).append(".main` em `").append(esc(e.file)).append(":").append(e.startLine).append("`\n"); } for (FileAnalysis fa: analyses){ if(fa==null||fa.file==null) continue; String l=fa.file.toLowerCase(Locale.ROOT); if (l.endsWith("application.java")) sb.append("- Classe de aplicacao: `").append(esc(fa.file)).append("`\n"); if (l.contains("controller")) sb.append("- Controller (possivel entrada HTTP): `").append(esc(fa.file)).append("`\n"); } if (sb.indexOf("- ")<0) sb.append("- Nao identificado.\n"); return sb.toString(); }
    private String buildTechnicalSummary(Path root, List<FileAnalysis> analyses, List<SymbolEntry> entries, Map<String,Integer> byLang, Set<String> techs) { StringBuilder sb=new StringBuilder(); sb.append("# TECHNICAL_SUMMARY\n\nGerado em: `").append(now()).append("`\n\n"); sb.append("- Projeto: `").append(root.getFileName()).append("`\n- Arquivos analisados: ").append(analyses.size()).append("\n- Elementos no dicionario: ").append(entries.size()).append("\n- Linguagens: ").append(byLang.keySet()).append("\n- Tecnologias (evidencia): ").append(techs).append("\n\n## Observacoes\n\n- Identificacao estrutural feita por parser/heuristica deterministica.\n- Explicacoes (quando presentes) foram geradas pelo Ollama via backend.\n- Relacoes sem evidencia estatica devem ser marcadas como inferencia.\n"); return sb.toString(); }
    private String compactOverviewContext(Path root, List<FileAnalysis> analyses, Map<String,Integer> byLang, Set<String> techs) { StringBuilder sb=new StringBuilder(); sb.append("Raiz: ").append(root.getFileName()).append("\nLinguagens: ").append(byLang).append("\nTecnologias: ").append(techs).append("\nArquivos:\n"); int n=0; for (FileAnalysis fa: analyses){ if(fa==null) continue; sb.append("- ").append(fa.file).append(" [").append(fa.language).append("] simbolos=").append(fa.symbols==null?0:fa.symbols.size()).append("\n"); n++; if(n>120){ sb.append("- ... truncado ...\n"); break; } } return sb.toString(); }
    private void detectTech(FileAnalysis fa, Set<String> techs) { if (fa==null) return; String f=safe(fa.file).toLowerCase(Locale.ROOT); if(f.endsWith(".java")) techs.add("Java"); if(f.endsWith(".xhtml")||f.endsWith(".jsf")) techs.add("JSF/XHTML"); if(f.endsWith(".html")) techs.add("HTML"); if(f.endsWith(".css")) techs.add("CSS"); if(f.endsWith(".js")) techs.add("JavaScript"); if(f.endsWith(".ts")) techs.add("TypeScript"); if(f.endsWith(".sql")) techs.add("SQL"); if(f.endsWith("pom.xml")) techs.add("Maven"); if (fa.imports!=null) for(String imp: fa.imports){ String il=imp.toLowerCase(Locale.ROOT); if(il.contains("primefaces")) techs.add("PrimeFaces"); if(il.contains("jakarta.faces")||il.contains("javax.faces")) techs.add("JSF"); if(il.contains("spring")) techs.add("Spring"); if(il.contains("hibernate")) techs.add("Hibernate"); if(il.contains("jakarta.persistence")||il.contains("javax.persistence")) techs.add("JPA"); if(il.contains("javafx")) techs.add("JavaFX"); } }
    private Map<String, SymbolEntry> loadIndexEntries() { Map<String, SymbolEntry> out=new LinkedHashMap<String, SymbolEntry>(); for (SymbolEntry e: loadIndexEntriesList()) if (e!=null && e.id!=null) out.put(e.id,e); return out; }
    private List<SymbolEntry> loadIndexEntriesList() { try { Path f = dictionaryDir().resolve("symbol-index.json"); if (!Files.exists(f)) return new ArrayList<SymbolEntry>(); SymbolIndex idx = mapper.readValue(f.toFile(), SymbolIndex.class); return idx.entries == null ? new ArrayList<SymbolEntry>() : idx.entries; } catch (Exception e) { return new ArrayList<SymbolEntry>(); } }
    private Path docRoot() { return workspaceService.getWorkspaceRoot().resolve(".noturno").resolve("documentation"); }
    private Path dictionaryDir() { return docRoot().resolve("dictionary"); }
    private Path relationshipsDir() { return docRoot().resolve("relationships"); }
    private Path overviewDir() { return docRoot().resolve("overview"); }
    private Path symbolIndexFile() { return dictionaryDir().resolve("SYMBOL_INDEX.md"); }
    private static void write(Path p, String s) throws Exception { Files.createDirectories(p.getParent()); Files.write(p, s.getBytes(StandardCharsets.UTF_8)); }
    private static String now() { return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault()).format(Instant.now()); }
    private static String safe(String s) { return s == null ? "" : s; }
    private static boolean notBlank(String s) { return s != null && !s.trim().isEmpty(); }
    private static String norm(String s) { return safe(s).replace('\\','/').trim(); }
    private static String simpleName(String s) { if (s == null) return ""; int i = s.lastIndexOf('.'); return i >= 0 ? s.substring(i+1) : s; }
    private static String esc(String s) { return safe(s).replace("|","\\|").replace("\n"," ").replace("`","'"); }
    private static String escLink(String s) { return safe(s).replace(" ", "%20"); }
    private static String trunc(String s, int n) { s = safe(s); return s.length() <= n ? s : s.substring(0, n-3) + "..."; }
    private static String join(List<String> l) { StringBuilder sb = new StringBuilder(); for (int i=0;i<l.size();i++){ if(i>0) sb.append(", "); sb.append(l.get(i)); } return sb.toString(); }
    private static String categoryFor(String kind, String typeKind) { String k = safe(kind).toLowerCase(Locale.ROOT); String tk = safe(typeKind).toLowerCase(Locale.ROOT); if ("import".equals(k)) return "imports"; if ("annotation".equals(k) || "annotation".equals(tk)) return "annotations"; if ("type".equals(k) && "interface".equals(tk)) return "interfaces"; if ("type".equals(k)) return "classes"; if ("method".equals(k) || "constructor".equals(k) || "function".equals(k)) return "methods"; if ("field".equals(k)) return "variables"; if ("component".equals(k)) return "components"; return "classes"; }
    private static String primaryType(FileAnalysis fa) { if (fa != null && fa.symbols != null) for (CodeSymbol s: fa.symbols) if (s!=null && "type".equals(s.kind)) return safe(s.name); return ""; }
    private static String dirOf(String file) { String p = norm(file); int i = p.lastIndexOf('/'); return i >= 0 ? p.substring(0, i) : "."; }
    private static String relPath(Path root, Path p) { try { return root.relativize(p).toString().replace('\\','/'); } catch (Exception e) { return p.toString().replace('\\','/'); } }
    private static String relToDict(String docPath) { String p = norm(docPath); int i = p.indexOf(".noturno/documentation/dictionary/"); if (i >= 0) return p.substring(i + ".noturno/documentation/dictionary/".length()); i = p.indexOf("documentation/dictionary/"); if (i >= 0) return p.substring(i + "documentation/dictionary/".length()); return p; }
    private static String safeFileName(String s) { String v = safe(s).replaceAll("[^a-zA-Z0-9._-]", "_"); if (v.length() > 140) v = v.substring(0, 140); return v.isEmpty() ? "item" : v; }
    private static String stableId(String file, String kind, String parent, String name, int line, String signature) { String base = safe(file)+"|"+safe(kind)+"|"+safe(parent)+"|"+safe(name)+"|"+line+"|"+safe(signature); return safe(file).replace('/','_').replace('\\','_') + "__" + safe(kind) + "__" + safe(name).replaceAll("[^a-zA-Z0-9._-]","_") + "__" + shortHash(base); }
    private static String shortHash(String s) { try { MessageDigest md = MessageDigest.getInstance("SHA-256"); byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8)); StringBuilder sb=new StringBuilder(); for(int i=0;i<6;i++) sb.append(String.format(Locale.ROOT,"%02x", d[i])); return sb.toString(); } catch(Exception e){ return Integer.toHexString(s.hashCode()); } }
    private static String sha256(byte[] bytes) throws Exception { MessageDigest md = MessageDigest.getInstance("SHA-256"); byte[] d = md.digest(bytes); StringBuilder sb=new StringBuilder(); for(byte b:d) sb.append(String.format(Locale.ROOT,"%02x", b)); return sb.toString(); }
    private void updateStatus(String message, int processed, int total, int symbols) { Map<String,Object> s = newStatus(message); s.put("running", Boolean.TRUE); s.put("cancelled", Boolean.valueOf(cancelRequested)); s.put("processed", Integer.valueOf(processed)); s.put("total", Integer.valueOf(total)); s.put("symbols", Integer.valueOf(symbols)); lastStatus = s; }
    private static Map<String,Object> newStatus(String message) { Map<String,Object> s=new LinkedHashMap<String,Object>(); s.put("running", Boolean.FALSE); s.put("cancelled", Boolean.FALSE); s.put("message", message); return s; }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class SymbolIndex { public String generatedAt; public int count; public List<SymbolEntry> entries = new ArrayList<SymbolEntry>(); }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class SymbolEntry {
        public String id; public String kind; public String typeKind; public String name; public String parent;
        public String file; public String language; public String signature; public String returnType;
        public List<String> params = new ArrayList<String>(); public List<String> modifiers = new ArrayList<String>(); public List<String> annotations = new ArrayList<String>();
        public String visibility; public boolean isStatic; public boolean isAbstract;
        public int startLine; public int endLine; public String sourceHash;
        public String explanation; public String docPath; public String explainedAt; public String model;
        public String sourceDocPath; public String sourceStatus; public String sourceHashSlice;
        public String explainStatus; public String explainError; public String explainMdPath;
        public List<String> references = new ArrayList<String>();
    }
}
