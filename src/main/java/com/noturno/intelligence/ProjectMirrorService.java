package com.noturno.intelligence;

import com.noturno.model.ChatRequest;
import com.noturno.model.ChatResponse;
import com.noturno.service.OllamaService;
import com.noturno.service.WorkspaceService;
import org.springframework.stereotype.Service;

import javax.annotation.PreDestroy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * ETAPA 1: inventario completo do projeto + espelhamento fiel em Markdown (.noturno).
 * Sem analise semantica.
 */
@Service
public class ProjectMirrorService {

    private final WorkspaceService workspaceService;
    private final OllamaService ollamaService;

    private final java.util.concurrent.ExecutorService explainExecutor = new java.util.concurrent.ThreadPoolExecutor(
            1, 1, 0L, java.util.concurrent.TimeUnit.MILLISECONDS,
            new java.util.concurrent.LinkedBlockingQueue<Runnable>(50),
            new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());
    private final Map<String, Map<String, Object>> explainJobs = java.util.Collections.synchronizedMap(new LinkedHashMap<String, Map<String, Object>>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Map<String, Object>> eldest) {
            return size() > 200;
        }
    });

    private static final Set<String> DEFAULT_IGNORED_DIRS = new HashSet<String>(Arrays.asList(
            ".git", "target", "build", "dist", "node_modules", ".noturno", ".noturno", ".idea", ".gradle", ".mvn", "bin", "out"
    ));

    private static final Set<String> BINARY_EXT = new HashSet<String>(Arrays.asList(
            "png","jpg","jpeg","gif","webp","ico","bmp","pdf","zip","jar","war","ear","class","exe","dll","so","dylib",
            "mp3","mp4","avi","mov","mkv","wav","woff","woff2","ttf","otf","eot","db","sqlite","h2","bin","dat","7z","gz","tar","rar",
            "psd","ai","obj","lib","pdb","keystore","jks"
    ));

    private volatile Map<String, Object> lastStatus = new LinkedHashMap<String, Object>();
    private volatile boolean cancelRequested = false;
    private volatile boolean running = false;

    public ProjectMirrorService(WorkspaceService workspaceService, OllamaService ollamaService) {
        this.workspaceService = workspaceService;
        this.ollamaService = ollamaService;
        Map<String, Object> s = new LinkedHashMap<String, Object>();
        s.put("running", Boolean.FALSE);
        s.put("message", "Nenhum espelhamento executado.");
        lastStatus = s;
    }

    public Map<String, Object> status() {
        Map<String, Object> out = new LinkedHashMap<String, Object>(lastStatus);
        Object msg = out.get("message");
        boolean neverRun = msg != null && String.valueOf(msg).toLowerCase(Locale.ROOT).contains("nenhum espelhamento executado");
        if (!running && neverRun) {
            try {
                Path root = workspaceService.getWorkspaceRoot();
                if (root != null) {
                    Path idx = root.resolve(".noturno").resolve("project-index.md");
                    if (Files.exists(idx)) {
                        out.put("message", "Espelhamento existente encontrado em .noturno/project-index.md (execute novamente para atualizar os contadores).");
                        out.put("indexPath", idx.toAbsolutePath().normalize().toString());
                        out.put("filesDir", root.resolve(".noturno").resolve("files").toAbsolutePath().normalize().toString());
                        out.put("existing", Boolean.TRUE);
                    }
                }
            } catch (Exception ignored) {}
        }
        return out;
    }

    public void requestCancel() { cancelRequested = true; }

    @PreDestroy
    public void shutdown() {
        explainExecutor.shutdownNow();
    }

    public Map<String, Object> run() throws Exception {
        synchronized (this) {
            if (running) {
                Map<String, Object> out = status();
                out.put("message", "Já existe um espelhamento em execução.");
                return out;
            }
            running = true;
            cancelRequested = false;
        }
        try {
            return doRun();
        } finally {
            running = false;
        }
    }

    private Map<String, Object> doRun() throws Exception {
        final Path root = workspaceService.getWorkspaceRoot();
        if (root == null || !Files.isDirectory(root)) throw new IllegalStateException("Nenhum workspace aberto.");

        final Path netuno = root.resolve(".noturno");
        final Path filesDir = netuno.resolve("files");
        Files.createDirectories(filesDir);

        final List<FileRecord> records = new ArrayList<FileRecord>();
        final List<IgnoredRecord> ignored = new ArrayList<IgnoredRecord>();
        final Map<String, Integer> byExt = new LinkedHashMap<String, Integer>();
        final int[] dirCount = new int[]{0};

        Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (cancelRequested) return FileVisitResult.TERMINATE;
                if (dir.equals(root)) return FileVisitResult.CONTINUE;
                String name = dir.getFileName() == null ? "" : dir.getFileName().toString();
                String rel = root.relativize(dir).toString().replace('\\', '/');
                if (name.equals(".noturno")) {
                    ignored.add(new IgnoredRecord(rel + "/", "diretório ignorado (saída do analisador)"));
                    return FileVisitResult.SKIP_SUBTREE;
                }
                if (DEFAULT_IGNORED_DIRS.contains(name.toLowerCase(Locale.ROOT))) {
                    ignored.add(new IgnoredRecord(rel + "/", "diretório ignorado por regra padrão"));
                    return FileVisitResult.SKIP_SUBTREE;
                }
                dirCount[0]++;
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (cancelRequested) return FileVisitResult.TERMINATE;
                try {
                    FileRecord r = new FileRecord();
                    String rel = root.relativize(file).toString().replace('\\', '/');
                    String name = file.getFileName() == null ? rel : file.getFileName().toString();
                    r.path = rel;
                    r.name = name;
                    r.extension = extensionOf(name);
                    r.nameWithoutExt = nameWithoutExt(name);
                    r.directory = rel.contains("/") ? rel.substring(0, rel.lastIndexOf('/')) : "";
                    r.sizeBytes = attrs.size();
                    r.lastModified = formatInstant(attrs.lastModifiedTime().toInstant());
                    r.absolute = file.toAbsolutePath().normalize().toString();
                    r.status = "PENDENTE";
                    r.textual = isTextualCandidate(name, r.extension);
                    records.add(r);
                    String extKey = (r.extension == null || r.extension.isEmpty()) ? "(sem extensão)" : r.extension;
                    byExt.put(extKey, Integer.valueOf((byExt.containsKey(extKey) ? byExt.get(extKey).intValue() : 0) + 1));
                } catch (Exception e) {
                    ignored.add(new IgnoredRecord(String.valueOf(file), "erro ao inventariar: " + safe(e.getMessage())));
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                String rel;
                try { rel = root.relativize(file).toString().replace('\\','/'); } catch (Exception e) { rel = String.valueOf(file); }
                ignored.add(new IgnoredRecord(rel, "falha ao acessar: " + safe(exc.getMessage())));
                return FileVisitResult.CONTINUE;
            }
        });

        Collections.sort(records, new Comparator<FileRecord>() {
            public int compare(FileRecord a, FileRecord b) { return a.path.compareToIgnoreCase(b.path); }
        });
        for (int i = 0; i < records.size(); i++) records.get(i).id = String.format(Locale.ROOT, "F%04d", i + 1);

        updateStatus(records, ignored, byExt, dirCount[0], "Inventário concluído. Iniciando espelhamento...");

        int processed = 0;
        for (FileRecord r : records) {
            if (cancelRequested) break;
            try {
                mirrorOne(root, filesDir, r);
            } catch (Exception e) {
                r.status = "ERRO";
                r.error = safe(e.getMessage());
                r.validated = false;
            }
            processed++;
            if (processed % 10 == 0 || processed == records.size()) {
                updateStatus(records, ignored, byExt, dirCount[0], "Espelhando arquivos... (" + processed + "/" + records.size() + ")");
            }
        }

        writeIndex(netuno, root, records, ignored, byExt, dirCount[0], cancelRequested);

        Map<String, Object> done = buildStatus(records, ignored, byExt, dirCount[0]);
        done.put("running", Boolean.FALSE);
        done.put("cancelled", Boolean.valueOf(cancelRequested));
        done.put("message", cancelRequested ? "Processamento cancelado." : "Espelhamento concluído.");
        done.put("indexPath", netuno.resolve("project-index.md").toAbsolutePath().normalize().toString());
        done.put("filesDir", filesDir.toAbsolutePath().normalize().toString());
        lastStatus = done;
        return new LinkedHashMap<String, Object>(done);
    }

    private void mirrorOne(Path root, Path filesDir, FileRecord r) throws Exception {
        Path source = root.resolve(r.path).normalize();
        if (r.textual) {
            byte[] bytes = Files.readAllBytes(source);
            String hash = sha256(bytes);
            r.sha256 = hash;
            String nl = detectLineEnding(bytes);
            r.lineEnding = nl;
            String content = decodeText(bytes);
            r.lines = countLines(content);
            r.encoding = StandardCharsets.UTF_8.name(); // salvo como UTF-8 no .md

            String lang = languageForFence(r.extension, r.name);
            String fence = fenceFor(content);
            StringBuilder md = new StringBuilder();
            md.append("# Arquivo: ").append(r.name).append("\n\n");
            md.append("- ID: ").append(r.id).append("\n");
            md.append("- Extensão: ").append(nz(r.extension, "(sem extensão)")).append("\n");
            md.append("- Origem: ").append(r.path).append("\n");
            md.append("- Linguagem: ").append(langLabel(lang, r.extension)).append("\n");
            md.append("- Tamanho original (bytes): ").append(r.sizeBytes).append("\n");
            md.append("- Linhas originais: ").append(r.lines).append("\n");
            md.append("- Formato de quebra de linha: ").append(nl).append("\n");
            md.append("- Codificação de leitura (salvo em UTF-8)\n");
            md.append("- SHA-256: ").append(hash).append("\n");
            md.append("- Última modificação: ").append(nz(r.lastModified, "")).append("\n");
            md.append("\n---\n\n");
            md.append("## Conteúdo original\n\n");
            md.append(fence).append(lang).append("\n");
            md.append(content);
            boolean addedFinalNl = false;
            if (!content.endsWith("\n") && !content.isEmpty()) { md.append("\n"); addedFinalNl = true; }
            md.append(fence).append("\n");

            Path out = filesDir.resolve(r.path + ".md").normalize();
            Files.createDirectories(out.getParent());
            Files.write(out, md.toString().getBytes(StandardCharsets.UTF_8));

            // validation: recovered content must match original exactly (or with a single structural newline added for fence placement)
            String written = new String(Files.readAllBytes(out), StandardCharsets.UTF_8);
            String recovered = extractOriginalBlock(written, fence, lang);
            boolean ok = recovered != null && (recovered.equals(content) || (addedFinalNl && recovered.equals(content + "\n")));
            r.status = ok ? "VALIDADO" : "ERRO";
            r.validated = ok;
            r.mdPath = ".noturno/files/" + r.path + ".md";
            if (!ok) r.error = "Falha na validação de integridade (conteúdo recuperado difere do original).";
            if (ok && addedFinalNl) r.note = "newline final estrutural adicionada para fechar bloco markdown";
        } else {
            // binary: no textual mirror
            byte[] bytes = Files.readAllBytes(source);
            r.sha256 = sha256(bytes);
            r.lines = 0;
            r.lineEnding = "N/A";
            r.encoding = "BINARIO";
            r.status = "BINARIO";
            r.validated = true;
            r.mdPath = "";
            r.error = "";
        }
    }

    private static String extractOriginalBlock(String md, String fence, String lang) {
        String marker = fence + lang + "\n";
        int start = md.indexOf(marker);
        if (start < 0) {
            marker = fence + "\n";
            start = md.indexOf(marker);
        }
        if (start < 0) return null;
        start = start + marker.length();
        int end = md.lastIndexOf("\n" + fence + "\n");
        if (end < start) {
            end = md.lastIndexOf("\n" + fence);
        }
        if (end < start) return null;
        return md.substring(start, end + 1); // keep trailing newline as in block
    }

    private void writeIndex(Path netuno, Path root, List<FileRecord> records, List<IgnoredRecord> ignored,
                            Map<String, Integer> byExt, int dirCount, boolean cancelled) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("# Inventário do Projeto (.noturno)\n\n");
        sb.append("- Raiz: `").append(root.toAbsolutePath().normalize().toString()).append("`\n");
        sb.append("- Gerado em: `").append(formatInstant(Instant.now())).append("`\n");
        sb.append("- Status: `").append(cancelled ? "CANCELADO" : "CONCLUÍDO").append("`\n\n");

        int total = records.size();
        int validated = 0; int errors = 0; int binaries = 0; int pending = 0; int textual = 0;
        for (FileRecord r : records) {
            if (r.validated && "VALIDADO".equals(r.status)) validated++;
            if ("ERRO".equals(r.status)) errors++;
            if ("BINARIO".equals(r.status)) binaries++;
            if ("PENDENTE".equals(r.status)) pending++;
            if (r.textual) textual++;
        }

        sb.append("## Resumo\n\n");
        sb.append("| Métrica | Valor |\n|---|---:|\n");
        sb.append("| Total de arquivos inventariados | ").append(total).append(" |\n");
        sb.append("| Diretórios percorridos | ").append(dirCount).append(" |\n");
        sb.append("| Arquivos textuais | ").append(textual).append(" |\n");
        sb.append("| Arquivos binários (não convertidos) | ").append(binaries).append(" |\n");
        sb.append("| Arquivos processados/validados | ").append(validated).append(" |\n");
        sb.append("| Arquivos pendentes | ").append(pending).append(" |\n");
        sb.append("| Arquivos com erro | ").append(errors).append(" |\n");
        sb.append("| Itens ignorados | ").append(ignored.size()).append(" |\n\n");

        sb.append("## Quantidade por extensão\n\n");
        sb.append("| Extensão | Quantidade |\n|---|---:|\n");
        for (Map.Entry<String, Integer> e : byExt.entrySet()) {
            sb.append("| `").append(esc(e.getKey())).append("` | ").append(e.getValue()).append(" |\n");
        }
        if (byExt.isEmpty()) sb.append("| (nenhuma) | 0 |\n");
        sb.append("\n");

        sb.append("## Arquivos\n\n");

        sb.append("| ID | Arquivo | Caminho original | Linhas | SHA-256 | Markdown |\n");
        sb.append("|---|---|---|---:|---|---|\n");
        for (FileRecord r : records) {
            sb.append("| ").append(r.id)
                    .append(" | `").append(esc(r.name)).append("`")
                    .append(" | `").append(esc(r.path)).append("`")
                    .append(" | ").append(r.textual ? String.valueOf(r.lines) : "-")
                    .append(" | `").append(esc(shortHash(r.sha256))).append("`")
                    .append(" | ").append(r.mdPath == null || r.mdPath.isEmpty() ? "-" : "[abrir](" + escLink(relToIndex(r.mdPath)) + ")")
                    .append(" |\n");
        }

        sb.append("\n## Itens ignorados\n\n");
        sb.append("| Caminho | Motivo |\n|---|---|\n");
        for (IgnoredRecord ig : ignored) {
            sb.append("| `").append(esc(ig.path)).append("` | ").append(esc(ig.reason)).append(" |\n");
        }
        if (ignored.isEmpty()) sb.append("| (nenhum) | - |\n");

        sb.append("\n## Erros\n\n");
        boolean anyErr = false;
        for (FileRecord r : records) {
            if (r.error != null && !r.error.trim().isEmpty()) {
                sb.append("- `").append(esc(r.path)).append("`: ").append(esc(r.error)).append("\n");
                anyErr = true;
            }
        }
        if (!anyErr) sb.append("Nenhum erro.\n");

        sb.append("\n## Observações\n\n");
        sb.append("- Esta etapa gera apenas inventário e espelhamento fiel em Markdown.\n");
        sb.append("- Nenhum arquivo original do projeto é modificado.\n");
        sb.append("- Arquivos binarios não são convertidos em texto.\n");
        sb.append("- A pasta `.noturno` é ignorada pelo inventário para evitar recursão.\n");

        Path out = netuno.resolve("project-index.md");
        Files.write(out, sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    private void updateStatus(List<FileRecord> records, List<IgnoredRecord> ignored, Map<String, Integer> byExt, int dirCount, String message) {
        Map<String, Object> s = buildStatus(records, ignored, byExt, dirCount);
        s.put("running", Boolean.TRUE);
        s.put("cancelled", Boolean.valueOf(cancelRequested));
        s.put("message", message);
        lastStatus = s;
    }

    private Map<String, Object> buildStatus(List<FileRecord> records, List<IgnoredRecord> ignored, Map<String, Integer> byExt, int dirCount) {
        int total = records.size();
        int validated = 0; int errors = 0; int binaries = 0; int pending = 0; int processed = 0;
        for (FileRecord r : records) {
            if ("VALIDADO".equals(r.status)) { validated++; processed++; }
            else if ("ERRO".equals(r.status)) { errors++; processed++; }
            else if ("BINARIO".equals(r.status)) { binaries++; processed++; }
            else pending++;
        }
        Map<String, Object> s = new LinkedHashMap<String, Object>();
        s.put("totalFiles", Integer.valueOf(total));
        s.put("directories", Integer.valueOf(dirCount));
        s.put("processed", Integer.valueOf(processed));
        s.put("validated", Integer.valueOf(validated));
        s.put("errors", Integer.valueOf(errors));
        s.put("binaries", Integer.valueOf(binaries));
        s.put("pending", Integer.valueOf(pending));
        s.put("ignored", Integer.valueOf(ignored.size()));
        s.put("byExtension", new LinkedHashMap<String, Integer>(byExt));
        return s;
    }

    private static boolean isTextualCandidate(String name, String ext) {
        String e = ext == null ? "" : ext.toLowerCase(Locale.ROOT);
        if (e.startsWith(".")) e = e.substring(1);
        if (e.isEmpty()) {
            // no extension: try common text names
            String n = name.toLowerCase(Locale.ROOT);
            return n.equals("dockerfile") || n.equals("makefile") || n.equals("readme") || n.equals("license");
        }
        if (BINARY_EXT.contains(e)) return false;
        return true;
    }

    private static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) return "";
        return name.substring(dot).toLowerCase(Locale.ROOT);
    }

    private static String nameWithoutExt(String name) {
        int dot = name.lastIndexOf('.');
        if (dot <= 0) return name;
        return name.substring(0, dot);
    }

    private static String detectLineEnding(byte[] bytes) {
        int crlf = 0; int lf = 0; int cr = 0;
        for (int i = 0; i < bytes.length; i++) {
            if (bytes[i] == '\n') {
                if (i > 0 && bytes[i - 1] == '\r') crlf++; else lf++;
            } else if (bytes[i] == '\r') {
                if (i + 1 < bytes.length && bytes[i + 1] == '\n') { /* counted at \n */ }
                else cr++;
            }
        }
        if (crlf == 0 && lf == 0 && cr == 0) return "N/A";
        if (crlf >= lf && crlf >= cr) return "CRLF";
        if (lf >= crlf && lf >= cr) return "LF";
        return "CR";
    }

    private static int countLines(String content) {
        if (content == null || content.isEmpty()) return 0;
        int lines = 1;
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (c == '\n') lines++;
        }
        // if ends with newline, common editors show same line count; keep simple count of lines
        return lines;
    }

    private static String decodeText(byte[] bytes) {
        // UTF-8 with fallback; preserve content as much as possible
        try {
            CharsetDecoderSafe dec = new CharsetDecoderSafe();
            return dec.decode(bytes);
        } catch (Exception e) {
            return new String(bytes, StandardCharsets.ISO_8859_1);
        }
    }

    private static String shortHash(String h) { if (h == null) return ""; return h.length() <= 16 ? h : h.substring(0, 16) + "..."; }

    private static String sha256(byte[] bytes) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] dig = md.digest(bytes);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < dig.length; i++) sb.append(String.format(Locale.ROOT, "%02x", dig[i]));
        return sb.toString();
    }

    private static String formatInstant(Instant i) {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault()).format(i);
    }

    private static String fenceFor(String content) {
        int max = 3;
        for (int i = 0; i < content.length(); ) {
            int lineStart = i;
            int lineEnd = content.indexOf('\n', i);
            if (lineEnd < 0) lineEnd = content.length();
            int j = lineStart;
            while (j < lineEnd && content.charAt(j) == '`') j++;
            int count = j - lineStart;
            if (count >= max) max = count + 1;
            i = lineEnd + 1;
            if (lineEnd == content.length()) break;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < max; i++) sb.append('`');
        return sb.toString();
    }

    private static String languageForFence(String ext, String name) {
        String e = ext == null ? "" : ext.toLowerCase(Locale.ROOT);
        if (e.startsWith(".")) e = e.substring(1);
        if (e.equals("java")) return "java";
        if (e.equals("js")) return "javascript";
        if (e.equals("ts")) return "typescript";
        if (e.equals("html") || e.equals("htm")) return "html";
        if (e.equals("css")) return "css";
        if (e.equals("xml") || e.equals("xhtml") || e.equals("xsd")) return "xml";
        if (e.equals("json")) return "json";
        if (e.equals("yml") || e.equals("yaml")) return "yaml";
        if (e.equals("sql")) return "sql";
        if (e.equals("md")) return "markdown";
        if (e.equals("sh")) return "bash";
        if (e.equals("bat") || e.equals("cmd")) return "bat";
        if (e.equals("ps1")) return "powershell";
        if (e.equals("py")) return "python";
        if (e.equals("rb")) return "ruby";
        if (e.equals("go")) return "go";
        if (e.equals("rs")) return "rust";
        if (e.equals("c") || e.equals("h")) return "c";
        if (e.equals("cpp") || e.equals("hpp") || e.equals("cc")) return "cpp";
        if (e.equals("cs")) return "csharp";
        if (e.equals("kt") || e.equals("kts")) return "kotlin";
        if (e.equals("php")) return "php";
        if (e.equals("properties") || e.equals("conf") || e.equals("ini")) return "properties";
        if (e.equals("gradle")) return "gradle";
        if (e.equals("txt")) return "text";
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        if (n.equals("dockerfile")) return "dockerfile";
        if (n.equals("makefile")) return "makefile";
        return "";
    }

    private static String langLabel(String fenceLang, String ext) {
        if (fenceLang != null && !fenceLang.trim().isEmpty()) return fenceLang;
        if (ext != null && !ext.trim().isEmpty()) return ext;
        return "texto";
    }

    private static String nz(String s, String def) { return (s == null || s.trim().isEmpty()) ? def : s; }
    private static String safe(String s) { return s == null ? "" : s.replace('\n',' ').replace('\r',' '); }
    private static String esc(String s) { if (s == null) return ""; return s.replace("|", "\\|").replace("\n", " "); }
    private static String escLink(String s) { if (s == null) return ""; return s.replace(" ", "%20"); }
    private static String relToIndex(String mdPath) {
        // mdPath like .noturno/files/...
        if (mdPath == null) return "";
        String p = mdPath.replace('\\','/');
        if (p.startsWith(".noturno/")) return p.substring(".noturno/".length());
        return p;
    }

    static class FileRecord {
        String id = "";
        String path = "";
        String name = "";
        String nameWithoutExt = "";
        String extension = "";
        String directory = "";
        String absolute = "";
        long sizeBytes = 0;
        int lines = 0;
        String lastModified = "";
        String sha256 = "";
        String encoding = "";
        String lineEnding = "";
        boolean textual = true;
        boolean validated = false;
        String status = "PENDENTE";
        String error = "";
        String mdPath = "";
        String note = "";
    }

    static class IgnoredRecord {
        final String path;
        final String reason;
        IgnoredRecord(String path, String reason) { this.path = path; this.reason = reason; }
    }


    public List<Map<String, Object>> listMirrorFiles() throws Exception {
        final Path root = workspaceService.getWorkspaceRoot();
        if (root == null || !Files.isDirectory(root)) throw new IllegalStateException("Nenhum workspace aberto.");
        final Path filesDir = root.resolve(".noturno").resolve("files");
        final List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        if (!Files.isDirectory(filesDir)) return out;
        Files.walkFileTree(filesDir, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                String name = file.getFileName() == null ? "" : file.getFileName().toString();
                if (!name.toLowerCase(Locale.ROOT).endsWith(".md")) return FileVisitResult.CONTINUE;
                String relMd = filesDir.relativize(file).toString().replace('\\', '/');
                String original = relMd.endsWith(".md") ? relMd.substring(0, relMd.length() - 3) : relMd;
                Map<String, Object> item = new LinkedHashMap<String, Object>();
                item.put("path", original);
                item.put("name", original.contains("/") ? original.substring(original.lastIndexOf('/') + 1) : original);
                item.put("mdPath", ".noturno/files/" + relMd);
                item.put("sizeBytes", Long.valueOf(attrs.size()));
                Map<String, Object> job = explainJobs.get(original);
                if (job != null) {
                    item.put("explainStatus", job.get("status"));
                    item.put("explainMd", job.get("explainMd"));
                    item.put("explainError", job.get("error"));
                } else {
                    Path expl = root.resolve(".noturno").resolve("explanations").resolve(original + ".explicacao.md");
                    if (Files.exists(expl)) {
                        item.put("explainStatus", "CONCLUIDO");
                        item.put("explainMd", ".noturno/explanations/" + original + ".explicacao.md");
                    } else {
                        item.put("explainStatus", "PENDENTE");
                    }
                }
                out.add(item);
                return FileVisitResult.CONTINUE;
            }
        });
        Collections.sort(out, new Comparator<Map<String, Object>>() {
            public int compare(Map<String, Object> a, Map<String, Object> b) {
                return String.valueOf(a.get("path")).compareToIgnoreCase(String.valueOf(b.get("path")));
            }
        });
        return out;
    }

    public Map<String, Object> getExplainStatus(String relativePath) {
        String rel = relativePath == null ? "" : relativePath.replace('\\', '/').trim();
        Map<String, Object> job = explainJobs.get(rel);
        if (job != null) return new LinkedHashMap<String, Object>(job);
        try {
            Path root = workspaceService.getWorkspaceRoot();
            if (root != null) {
                Path expl = root.resolve(".noturno").resolve("explanations").resolve(rel + ".explicacao.md").normalize();
                if (!expl.startsWith(root.resolve(".noturno").normalize())) {
                    Map<String, Object> out = new LinkedHashMap<String, Object>();
                    out.put("path", rel); out.put("status", "ERRO"); out.put("error", "Caminho invalido"); return out;
                }
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("path", rel);
                if (Files.exists(expl)) {
                    out.put("status", "CONCLUIDO");
                    out.put("explainMd", ".noturno/explanations/" + rel + ".explicacao.md");
                } else {
                    out.put("status", "PENDENTE");
                }
                return out;
            }
        } catch (Exception ignored) {}
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("path", rel); out.put("status", "PENDENTE"); return out;
    }

    public Map<String, Object> explainFileAsync(final String relativePath) throws Exception {
        final Path root = workspaceService.getWorkspaceRoot();
        if (root == null || !Files.isDirectory(root)) throw new IllegalStateException("Nenhum workspace aberto.");
        final String rel = relativePath == null ? "" : relativePath.replace('\\', '/').trim();
        if (rel.isEmpty()) throw new IllegalArgumentException("path obrigatorio");
        Path sourceCheck = root.resolve(rel).normalize();
        if (!sourceCheck.startsWith(root.normalize())) {
            throw new IllegalArgumentException("Caminho invalido: " + rel);
        }
        Map<String, Object> runningJob = explainJobs.get(rel);
        if (runningJob != null && "EXECUTANDO".equals(String.valueOf(runningJob.get("status")))) {
            return new LinkedHashMap<String, Object>(runningJob);
        }
        final Map<String, Object> job = new LinkedHashMap<String, Object>();
        job.put("path", rel);
        job.put("status", "EXECUTANDO");
        job.put("message", "Gerando explicacao com Ollama...");
        job.put("error", "");
        explainJobs.put(rel, job);

        explainExecutor.submit(new Runnable() {
            public void run() {
                try {
                    Path source = root.resolve(rel).normalize();
                    if (!source.startsWith(root.normalize())) {
                        throw new IllegalStateException("Caminho invalido: " + rel);
                    }
                    if (!Files.exists(source) || !Files.isRegularFile(source)) {
                        throw new IllegalStateException("Arquivo original nao encontrado: " + rel);
                    }
                    byte[] bytes = Files.readAllBytes(source);
                    String content = decodeText(bytes);
                    if (content.length() > 120000) content = content.substring(0, 120000) + "\n\n/* ... conteudo truncado para explicacao ... */";

                    String system = "Voce e um assistente tecnico. Explique codigo com precisao, em portugues (pt-BR), em Markdown simples. "
                            + "Nao invente comportamento que nao esteja no codigo. Nao use ferramentas. "
                            + "Use crases () apenas quando realmente necessario para nomes exatos de classe/metodo/arquivo; evite crases em palavras comuns. "
                            + "Nao repita o codigo-fonte completo no final; cite apenas trechos curtos quando indispensavel.";
                    String prompt = "Explique detalhadamente este codigo do projeto.\n"
                            + "Descreva: finalidade, funcionamento, responsabilidades, principais funcoes/metodos, dependencias e pontos de atencao.\n"
                            + "Responda de forma clara e objetiva, sem repetir o codigo-fonte completo.\n\n"
                            + "Arquivo: " + rel + "\n\n"
                            + "Codigo:\n`\n" + content + "\n`";

                    String answer = ollamaService.chatPlain(system, prompt);
                    if (answer == null || answer.trim().isEmpty()) answer = "(sem resposta)";

                    StringBuilder md = new StringBuilder();
                    md.append("# Explicacao: ").append(rel).append("\n\n");
                    md.append("- Arquivo: `").append(rel).append("`\n");
                    md.append("- Gerado em: `").append(formatInstant(Instant.now())).append("`\n");
                    md.append("- Modelo: modo chat (Ollama)\n\n");
                    md.append("---\n\n");
                    md.append(answer).append("\n");

                    Path out = root.resolve(".noturno").resolve("explanations").resolve(rel + ".explicacao.md").normalize();
                    if (!out.startsWith(root.resolve(".noturno").normalize())) {
                        throw new IllegalStateException("Caminho de saida invalido: " + rel);
                    }
                    Files.createDirectories(out.getParent());
                    Files.write(out, md.toString().getBytes(StandardCharsets.UTF_8));

                    job.put("status", "CONCLUIDO");
                    job.put("message", "Explicacao gerada.");
                    job.put("explainMd", ".noturno/explanations/" + rel + ".explicacao.md");
                    job.put("error", "");
                } catch (Exception e) {
                    job.put("status", "ERRO");
                    job.put("message", "Falha ao gerar explicacao.");
                    job.put("error", safe(e.getMessage()));
                }
            }
        });

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("path", rel);
        out.put("status", "EXECUTANDO");
        out.put("message", "Explicacao iniciada em segundo plano.");
        return out;
    }
    static class CharsetDecoderSafe {
        String decode(byte[] bytes) {
            // try UTF-8 first; if it fails, fallback to ISO-8859-1
            try {
                java.nio.charset.CharsetDecoder dec = StandardCharsets.UTF_8.newDecoder();
                dec.onMalformedInput(java.nio.charset.CodingErrorAction.REPORT);
                dec.onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
                return dec.decode(java.nio.ByteBuffer.wrap(bytes)).toString();
            } catch (Exception e) {
                return new String(bytes, StandardCharsets.ISO_8859_1);
            }
        }
    }
}
