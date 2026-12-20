package com.noturno.service;

import com.noturno.intelligence.ProjectContextSearchService;
import com.noturno.model.WorkspaceItem;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Investigacao autonoma do workspace: a partir do arquivo aberto no editor, localiza
 * arquivos relacionados (Managed Beans, DAOs, entidades, paginas, etc.), le o conteudo
 * deles e devolve um bloco de contexto para ser anexado ao prompt da IA.
 *
 * <p>Isso resolve o caso classico: usuario abre produtoCadastro.xhtml e pergunta
 * "liste todos os metodos utilizados". O XHTML nao contem metodos Java, mas referencia
 * um bean; este servico encontra e le esse bean antes de chamar o modelo.</p>
 */
@Service
public class WorkspaceInvestigationService {

    private static final int MAX_FILES = 8;
    private static final int MAX_FILE_CHARS = 12000;
    private static final int MAX_TOTAL_CHARS = 60000;
    private static final int MAX_SCAN_CHARS = 300000;

    private static final Set<String> SKIP_EXT = new HashSet<String>(Arrays.asList(
            "png", "jpg", "jpeg", "gif", "bmp", "ico", "webp", "pdf", "zip", "jar",
            "war", "class", "exe", "dll", "so", "bin", "woff", "woff2", "ttf", "eot",
            "mp3", "mp4", "avi", "sqlite", "db"));

    private static final Set<String> COMMON_WORDS = new HashSet<String>(Arrays.asList(
            "String", "Integer", "Boolean", "Double", "Long", "Object", "List", "Map",
            "Set", "HashMap", "ArrayList", "Exception", "System", "public", "private",
            "protected", "class", "void", "return", "import", "package", "this", "new",
            "true", "false", "null", "rendered", "value", "action", "style", "width",
            "height", "id", "name", "type", "class", "method", "result", "index"));

    private final WorkspaceService workspaceService;
    private final ProjectContextSearchService contextSearch;

    /** Construtor usado por testes (sem busca contextual). */
    public WorkspaceInvestigationService(WorkspaceService workspaceService) {
        this(workspaceService, null);
    }

    @Autowired
    public WorkspaceInvestigationService(WorkspaceService workspaceService,
                                         ProjectContextSearchService contextSearch) {
        this.workspaceService = workspaceService;
        this.contextSearch = contextSearch;
    }

    /**
     * Leitura automatica e compacta do projeto: nome, raiz, estrutura de topo e tecnologia
     * detectada. Entra sempre no contexto, como o TRAE faz ao abrir um workspace. Retorna ""
     * quando o workspace estiver vazio.
     */
    public String projectOverview() {
        List<WorkspaceItem> all;
        try {
            all = workspaceService.listWorkspace();
        } catch (Exception e) {
            return "";
        }
        if (all == null || all.isEmpty()) return "";

        String root = String.valueOf(workspaceService.getWorkspaceRoot()).replace('\\', '/');
        String name = root;
        int slash = name.lastIndexOf('/');
        if (slash >= 0) name = name.substring(slash + 1);

        TreeSet<String> top = new TreeSet<String>();
        int total = 0;
        boolean maven = false, gradle = false, node = false, python = false, dotnet = false, go = false;
        for (WorkspaceItem it : all) {
            if (it == null || it.getPath() == null) continue;
            String p = it.getPath().replace('\\', '/');
            if (p.isEmpty()) continue;
            total++;
            int s = p.indexOf('/');
            if (top.size() < 40) top.add(s < 0 ? p : p.substring(0, s) + "/");

            String base = p.substring(p.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
            if (base.equals("pom.xml")) maven = true;
            else if (base.equals("build.gradle") || base.equals("build.gradle.kts")) gradle = true;
            else if (base.equals("package.json")) node = true;
            else if (base.equals("requirements.txt") || base.equals("pyproject.toml")) python = true;
            else if (base.endsWith(".csproj") || base.endsWith(".sln")) dotnet = true;
            else if (base.equals("go.mod")) go = true;
        }

        List<String> tech = new ArrayList<String>();
        if (maven) tech.add("Maven (Java)");
        if (gradle) tech.add("Gradle (Java)");
        if (node) tech.add("Node.js");
        if (python) tech.add("Python");
        if (dotnet) tech.add(".NET");
        if (go) tech.add("Go");

        StringBuilder sb = new StringBuilder();
        sb.append("=== VISAO GERAL DO PROJETO (leitura automatica do workspace) ===\n");
        sb.append("Nome do projeto: ").append(name).append("\n");
        sb.append("Pasta raiz: ").append(root).append("\n");
        sb.append("Itens no topo: ").append(String.join(", ", top)).append("\n");
        sb.append("Total de arquivos/pastas: ").append(total).append("\n");
        if (!tech.isEmpty()) sb.append("Tecnologia detectada: ").append(String.join(", ", tech)).append("\n");
        sb.append("Baseie respostas sobre o projeto/workspace nestes dados reais; nao invente estrutura ou nomes.\n");
        return sb.toString();
    }

    /** Monta o bloco de contexto com arquivos relacionados. Retorna "" se nada util for encontrado. */
    public String investigate(String currentPath, String currentContent, String prompt) {
        boolean configQuestion = isConfigQuestion(prompt);
        if ((currentPath == null || currentPath.trim().isEmpty()) && !configQuestion) return "";

        String rel = (currentPath == null) ? "" : normalize(currentPath);
        String content = currentContent;
        if (content == null && !rel.isEmpty()) {
            try {
                content = workspaceService.readFile(rel);
            } catch (Exception ignored) {
                if (!configQuestion) return "";
                content = "";
            }
        }
        if (content == null) content = "";

        List<WorkspaceItem> all = workspaceService.listWorkspace();
        List<String> picked = new ArrayList<String>();

        if (!rel.isEmpty()) {
            Set<String> hints = extractHints(rel, content, prompt);

            // 1º nivel: arquivos cujo nome/conteudo combina com o arquivo aberto
            Map<String, Integer> scores = scoreAll(all, rel, hints, new HashSet<String>());

            picked = topFiles(scores, MAX_FILES);

            // 2º nivel: a partir dos arquivos encontrados, extrai novas pistas (ex.:
            // MBFornecedores -> Fornecedor, FornecedorDAO) e busca mais arquivos.
            Set<String> hints2 = new LinkedHashSet<String>(hints);
            for (String p : picked) {
                String c = readSafe(p);
                if (c != null) collectClassHints(c, hints2);
            }
            Set<String> already = new HashSet<String>(picked);
            already.add(rel);
            Map<String, Integer> scores2 = scoreAll(all, rel, hints2, already);
            List<String> extra = topFiles(scores2, 3);
            for (String p : extra) {
                if (!picked.contains(p)) picked.add(p);
            }

            // 3o nivel: arquivos do indice do projeto relevantes para a PERGUNTA
            // (ex.: usuario cita uma classe/metodo de outro arquivo).
            if (contextSearch != null && prompt != null && !prompt.trim().isEmpty()) {
                try {
                    for (ProjectContextSearchService.ContextMatch match :
                            contextSearch.findRelevantFiles(prompt, rel, 4)) {
                        if (match.file != null && !picked.contains(match.file)) picked.add(match.file);
                    }
                } catch (Exception ignored) {
                    // indice ausente/desatualizado nao deve impedir a investigacao basica
                }
            }
        }
        // Perguntas sobre banco/credenciais/config: inclui arquivos de configuracao reais.
        List<String> configFiles = Collections.emptyList();
        if (isConfigQuestion(prompt)) {
            configFiles = findConfigFiles(all, prompt);
            // Prioriza configs (evidencia real) antes de outros arquivos para nao truncar.
            List<String> merged = new ArrayList<String>();
            for (String cfg : configFiles) {
                if (!merged.contains(cfg) && !cfg.equals(rel)) merged.add(cfg);
            }
            for (String p : picked) {
                if (!merged.contains(p)) merged.add(p);
            }
            picked = merged;
        }

        if (picked.isEmpty()) return "";

        StringBuilder sb = new StringBuilder();
        sb.append("=== ARQUIVOS RELACIONADOS (investigacao automatica do workspace) ===\n");
        sb.append("O sistema localizou e LEU os seguintes arquivos relacionados ao arquivo aberto/pedido. ");
        sb.append("Use-os como fonte principal da resposta.\n");
        sb.append("Se precisar de mais arquivos, use as ferramentas disponiveis ");
        sb.append("(view_file, grep_search, list_dir). ");
        sb.append("NUNCA peca ao usuario o caminho de um arquivo que esteja no workspace. ");
        sb.append("NUNCA invente caminhos, arquivos ou credenciais: cite apenas o que estiver nos arquivos lidos.\n\n");

        // Evidencia deterministica para perguntas de config/credenciais.
        if (isConfigQuestion(prompt)) {
            String evidence = buildConfigEvidence(picked, configFiles);
            if (evidence != null && !evidence.trim().isEmpty()) {
                sb.append("=== EVIDENCIAS DE CONFIGURACAO (extraidas dos arquivos reais) ===\n");
                sb.append("Use SOMENTE estas evidencias/arquivos abaixo para responder sobre credenciais, banco, URL, usuario ou senha.\n");
                sb.append("Se um valor nao aparecer aqui, diga que nao encontrou no workspace (nao invente).\n\n");
                sb.append(evidence).append("\n");
            }
        }

        int used = sb.length();
        for (String p : picked) {
            String c = readSafe(p);
            if (c == null) c = "";
            if (c.length() > MAX_FILE_CHARS) {
                c = c.substring(0, MAX_FILE_CHARS) + "\n... [conteudo truncado, total " + c.length() + " chars]";
            }
            if (used + c.length() > MAX_TOTAL_CHARS) break;
            sb.append("--- arquivo: ").append(p).append(" ---\n```\n").append(c).append("\n```\n\n");
            used += c.length();
        }
        return sb.toString();
    }

    private Map<String, Integer> scoreAll(List<WorkspaceItem> all, String currentRel,
                                          Set<String> hints, Set<String> excluded) {
        Map<String, Integer> scores = new HashMap<String, Integer>();
        String currentDir = dirOf(currentRel);
        for (WorkspaceItem item : all) {
            if (item == null || !"file".equals(item.getType())) continue;
            String p = normalize(item.getPath());
            if (p.equals(currentRel) || excluded.contains(p) || skip(p)) continue;

            String lower = p.toLowerCase(Locale.ROOT);
            int score = 0;
            for (String h : hints) {
                if (h.length() < 3) continue;
                if (lower.contains(h)) score += 6;
            }
            if (!currentDir.isEmpty() && dirOf(p).equals(currentDir)) score += 2;
            if (score <= 0) continue;

            String c = readSafe(p);
            if (c != null) {
                String cl = c.toLowerCase(Locale.ROOT);
                for (String h : hints) {
                    if (h.length() < 3) continue;
                    if (cl.contains(h)) score += 2;
                }
            }
            scores.put(p, score);
        }
        return scores;
    }

    private List<String> topFiles(Map<String, Integer> scores, int limit) {
        List<Map.Entry<String, Integer>> list = new ArrayList<Map.Entry<String, Integer>>(scores.entrySet());
        Collections.sort(list, new Comparator<Map.Entry<String, Integer>>() {
            @Override
            public int compare(Map.Entry<String, Integer> a, Map.Entry<String, Integer> b) {
                int c = b.getValue().compareTo(a.getValue());
                if (c != 0) return c;
                return a.getKey().compareToIgnoreCase(b.getKey());
            }
        });
        List<String> out = new ArrayList<String>();
        for (Map.Entry<String, Integer> e : list) {
            if (out.size() >= limit) break;
            out.add(e.getKey());
        }
        return out;
    }

    private Set<String> extractHints(String path, String content, String prompt) {
        Set<String> hints = new LinkedHashSet<String>();
        String name = path.substring(path.lastIndexOf('/') + 1);
        String base = name.contains(".") ? name.substring(0, name.lastIndexOf('.')) : name;
        addNameHints(base, hints);

        // Expressoes JSF/EL: #{bean.metodo}, #{bean['prop']}
        addMatches(content, "#\\{([A-Za-z_][A-Za-z0-9_]*)", hints);
        // Atributos comuns de paginas: managedBean, beanName, bean, var
        addMatches(content, "(?:managedBean|beanName|bean|var)\\s*=\\s*[\"']([^\"']+)[\"']", hints);
        // Extensoes/view-id de navegacao
        addMatches(content, "([A-Za-z_][A-Za-z0-9_]*)\\.xhtml", hints);

        // Classes/identificadores do proprio arquivo (Java, XHTML, XML...)
        collectClassHints(content, hints);

        // Termos relevantes da pergunta (palavras com 5+ letras, sem stopwords basicas)
        if (prompt != null) {
            Matcher m = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{4,}").matcher(prompt);
            while (m.find()) {
                String t = m.group().toLowerCase(Locale.ROOT);
                if (!isStopWord(t)) hints.add(t);
            }
        }
        hints.remove("");
        return hints;
    }

    private void addNameHints(String base, Set<String> hints) {
        hints.add(base.toLowerCase(Locale.ROOT));
        String compact = base.replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
        if (compact.length() >= 3) hints.add(compact);
        Matcher m = Pattern.compile("[A-Z]?[a-z]+|[A-Z]+(?=[A-Z][a-z]|$)").matcher(base);
        while (m.find()) {
            String t = m.group().toLowerCase(Locale.ROOT);
            if (t.length() >= 3 && !isStopWord(t)) hints.add(t);
        }
    }

    private void collectClassHints(String text, Set<String> hints) {
        Matcher m = Pattern.compile("\\b([A-Z][A-Za-z0-9_]{2,})\\b").matcher(text);
        while (m.find()) {
            String t = m.group(1);
            if (COMMON_WORDS.contains(t)) continue;
            hints.add(t.toLowerCase(Locale.ROOT));
        }
    }

    private void addMatches(String text, String regex, Set<String> hints) {
        if (text == null) return;
        Matcher m = Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(text);
        while (m.find()) {
            String t = m.group(1).trim();
            if (!t.isEmpty()) hints.add(t.toLowerCase(Locale.ROOT));
        }
    }

    private boolean isStopWord(String t) {
        return "arquivo".equals(t) || "metodo".equals(t) || "métodos".equals(t) || "metodos".equals(t)
                || "liste".equals(t) || "explain".equals(t) || "codigo".equals(t) || "código".equals(t)
                || "Projeto".equals(t) || "workspace".equals(t);
    }

    private String readSafe(String path) {
        try {
            String c = workspaceService.readFile(path);
            return c == null || c.length() > MAX_SCAN_CHARS ? null : c;
        } catch (Exception ignored) {
            return null;
        }
    }

    private boolean skip(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.contains("/.") || lower.startsWith(".")) return true;
        int dot = lower.lastIndexOf('.');
        if (dot < 0) return false;
        return SKIP_EXT.contains(lower.substring(dot + 1));
    }

    private String normalize(String path) {
        String p = path.replace('\\', '/').trim();
        try {
            java.nio.file.Path root = workspaceService.getWorkspaceRoot().toAbsolutePath().normalize();
            java.nio.file.Path candidate = java.nio.file.Paths.get(p).toAbsolutePath().normalize();
            if (candidate.startsWith(root)) {
                p = root.relativize(candidate).toString().replace('\\', '/');
            }
        } catch (Exception ignored) {
            // caminho pode ser relativo ou invalido: continua com o tratamento simples abaixo
        }
        while (p.startsWith("./")) p = p.substring(2);
        while (p.startsWith("/")) p = p.substring(1);
        if (p.length() > 1 && p.charAt(1) == ':') p = p.substring(2);
        return p;
    }

    private String dirOf(String path) {
        int i = path.lastIndexOf('/');
        return i < 0 ? "" : path.substring(0, i);
    }

    private boolean isConfigQuestion(String prompt) {
        String n = normalizeForMatch(prompt);
        if (n.isEmpty()) return false;
        return n.contains("credencial") || n.contains("senha") || n.contains("password")
                || n.contains("usuario do banco") || n.contains("user do banco")
                || n.contains("datasource") || n.contains("data source")
                || n.contains("banco de dados") || n.contains("conexao com o banco")
                || n.contains("conexao do banco") || n.contains("conectar no banco")
                || n.contains("hibernate") || n.contains("persistence")
                || n.contains("application.properties") || n.contains("application.yml")
                || n.contains("jdbc") || n.contains("url do banco");
    }

    private List<String> findConfigFiles(List<WorkspaceItem> all, String prompt) {
        List<ScoredPath> scored = new ArrayList<ScoredPath>();
        if (all == null) return Collections.emptyList();
        String pn = normalizeForMatch(prompt);
        boolean wantsDb = pn.contains("banco") || pn.contains("credencial") || pn.contains("senha")
                || pn.contains("password") || pn.contains("datasource") || pn.contains("jdbc")
                || pn.contains("hibernate") || pn.contains("persistence") || pn.contains("conexao");
        for (WorkspaceItem item : all) {
            if (item == null || !"file".equals(item.getType())) continue;
            String p = normalize(item.getPath());
            if (p.isEmpty() || skip(p)) continue;
            String lower = p.toLowerCase(Locale.ROOT);
            String base = lower.substring(lower.lastIndexOf('/') + 1);
            int score = configScore(lower, base);
            if (score <= 0) continue;
            if (wantsDb && (lower.contains("hibernate") || lower.contains("persistence")
                    || lower.contains("datasource") || lower.contains("jdbc")
                    || lower.contains("database") || lower.contains("db.")
                    || base.equals(".env") || base.endsWith(".properties") || base.endsWith(".yml") || base.endsWith(".yaml") || base.endsWith(".xml"))) {
                score += 3;
            }
            // bonus por conteúdo real de credencial/conexao
            String c = readSafe(p);
            if (c != null) score += credentialEvidenceScore(c);
            scored.add(new ScoredPath(p, score));
        }
        Collections.sort(scored, new Comparator<ScoredPath>() {
            @Override public int compare(ScoredPath a, ScoredPath b) {
                int c = Integer.compare(b.score, a.score);
                if (c != 0) return c;
                return a.path.compareToIgnoreCase(b.path);
            }
        });
        List<String> out = new ArrayList<String>();
        for (ScoredPath s : scored) {
            if (s.score <= 0) continue;
            if (!out.contains(s.path)) out.add(s.path);
            if (out.size() >= 8) break;
        }
        return out;
    }

    private int configScore(String lowerPath, String base) {
        int score = 0;
        if (base.equals("hibernate.cfg.xml")) score += 120;
        if (base.equals("persistence.xml")) score += 120;
        if (base.equals("application.properties") || base.equals("application.yml") || base.equals("application.yaml")) score += 90;
        if (base.equals(".env") || base.startsWith(".env.")) score += 95;
        if (base.equals("context.xml") || base.equals("web.xml")) score += 60;
        if (base.equals("jdbc.properties") || base.equals("db.properties") || base.equals("database.properties")) score += 100;
        if (lowerPath.contains("hibernate") && (lowerPath.endsWith(".xml") || lowerPath.endsWith(".properties") || lowerPath.endsWith(".cfg"))) score += 80;
        if (lowerPath.contains("persistence") && lowerPath.endsWith(".xml")) score += 80;
        if (lowerPath.contains("datasource") || lowerPath.contains("database")) score += 40;
        if (base.endsWith(".properties") || base.endsWith(".yml") || base.endsWith(".yaml") || base.endsWith(".xml") || base.endsWith(".cfg") || base.endsWith(".env")) score += 5;
        // ignora configs gigantes de build irrelevantes
        if (base.equals("pom.xml") || base.equals("build.gradle") || base.equals("package.json")) score -= 30;
        return score;
    }

    private int credentialEvidenceScore(String content) {
        if (content == null || content.isEmpty()) return 0;
        String n = content.toLowerCase(Locale.ROOT);
        int score = 0;
        if (n.contains("connection.url") || n.contains("jdbc:") || n.contains("datasource.url") || n.contains("spring.datasource.url") || n.contains("db_url") || n.contains("database_url")) score += 20;
        if (n.contains("connection.username") || n.contains("datasource.username") || n.contains("spring.datasource.username") || n.contains("db_user") || n.contains("db_username") || n.contains("database_user")) score += 20;
        if (n.contains("connection.password") || n.contains("datasource.password") || n.contains("spring.datasource.password") || n.contains("db_password") || n.contains("database_password") || n.contains("password")) score += 20;
        if (n.contains("driver_class") || n.contains("driver-class-name") || n.contains("org.postgresql.driver") || n.contains("com.mysql")) score += 8;
        return score;
    }

    private String buildConfigEvidence(List<String> picked, List<String> configFiles) {
        StringBuilder sb = new StringBuilder();
        LinkedHashSet<String> seen = new LinkedHashSet<String>();
        // primeiro configs detectadas, depois demais arquivos escolhidos
        List<String> ordered = new ArrayList<String>();
        if (configFiles != null) ordered.addAll(configFiles);
        if (picked != null) {
            for (String p : picked) if (!ordered.contains(p)) ordered.add(p);
        }
        int files = 0;
        for (String p : ordered) {
            String c = readSafe(p);
            if (c == null || c.trim().isEmpty()) continue;
            List<String> lines = extractCredentialLines(p, c);
            if (lines.isEmpty()) continue;
            files++;
            sb.append("- arquivo: ").append(p).append("\n");
            for (String line : lines) {
                String key = p + "|" + line;
                if (seen.contains(key)) continue;
                seen.add(key);
                sb.append("  - ").append(line).append("\n");
            }
            if (files >= 6) break;
        }
        return sb.toString();
    }

    private List<String> extractCredentialLines(String path, String content) {
        List<String> out = new ArrayList<String>();
        if (content == null) return out;
        String[] lines = content.replace("\r", "").split("\n");
        for (int i = 0; i < lines.length; i++) {
            String raw = lines[i];
            String t = raw.trim();
            if (t.isEmpty()) continue;
            String n = normalizeForMatch(t);
            boolean interesting = n.contains("connection.url") || n.contains("connection.username") || n.contains("connection.password")
                    || n.contains("driver_class") || n.contains("driver-class") || n.contains("jdbc:")
                    || n.contains("datasource.url") || n.contains("datasource.username") || n.contains("datasource.password")
                    || n.contains("spring.datasource") || n.contains("db_url") || n.contains("db_user") || n.contains("db_password")
                    || n.contains("database_url") || n.contains("database_user") || n.contains("database_password")
                    || n.contains("password") && (n.contains("db") || n.contains("datasource") || n.contains("connection") || n.contains("jdbc"))
                    || n.contains("user") && (n.contains("db") || n.contains("datasource") || n.contains("connection") || n.contains("jdbc"));
            // captura blocos XML <property name="..." ...>...</property> em uma linha
            if (!interesting) continue;
            String clean = t;
            if (clean.length() > 260) clean = clean.substring(0, 260) + "...";
            out.add(clean);
            if (out.size() >= 20) break;
        }
        // fallback: tenta extrair properties por regex quando não ficou linha-a-linha (ex.: minificado)
        if (out.isEmpty()) {
            extractRegexEvidence(content, "<property\\s+name=\"([^\"]+)\"[^>]*>([^<]*)</property>", out);
            extractRegexEvidence(content, "(?m)^\\s*([A-Za-z0-9_.-]*(?:url|username|user|password|driver)[A-Za-z0-9_.-]*)\\s*=\\s*(.+?)\\s*$", out);
            extractRegexEvidence(content, "(?m)^\\s*([A-Za-z0-9_.-]*(?:url|username|user|password|driver)[A-Za-z0-9_.-]*)\\s*:\\s*(.+?)\\s*$", out);
        }
        return out;
    }

    private void extractRegexEvidence(String content, String regex, List<String> out) {
        if (content == null || out.size() >= 20) return;
        try {
            Matcher m = Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(content);
            while (m.find() && out.size() < 20) {
                String k = m.groupCount() >= 1 ? m.group(1).trim() : "";
                String v = m.groupCount() >= 2 ? m.group(2).trim() : m.group().trim();
                String line = k.isEmpty() ? v : (k + " = " + v);
                if (line.length() > 260) line = line.substring(0, 260) + "...";
                if (!line.isEmpty()) out.add(line);
            }
        } catch (Exception ignored) {
        }
    }

    private static final class ScoredPath {
        final String path;
        final int score;
        ScoredPath(String path, int score) { this.path = path; this.score = score; }
    }

    private static String normalizeForMatch(String s) {
        if (s == null) return "";
        String t = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
        return t.toLowerCase(Locale.ROOT).trim();
    }
}
