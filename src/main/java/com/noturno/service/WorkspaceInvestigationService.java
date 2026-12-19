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

    /** Monta o bloco de contexto com arquivos relacionados. Retorna "" se nada util for encontrado. */
    public String investigate(String currentPath, String currentContent, String prompt) {
        if (currentPath == null || currentPath.trim().isEmpty()) return "";

        String rel = normalize(currentPath);
        String content = currentContent;
        if (content == null) {
            try {
                content = workspaceService.readFile(rel);
            } catch (Exception ignored) {
                return "";
            }
        }
        if (content == null) content = "";

        List<WorkspaceItem> all = workspaceService.listWorkspace();
        Set<String> hints = extractHints(rel, content, prompt);

        // 1º nivel: arquivos cujo nome/conteudo combina com o arquivo aberto
        Map<String, Integer> scores = scoreAll(all, rel, hints, new HashSet<String>());

        List<String> picked = topFiles(scores, MAX_FILES);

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
        if (picked.isEmpty()) return "";

        StringBuilder sb = new StringBuilder();
        sb.append("=== ARQUIVOS RELACIONADOS (investigacao automatica do workspace) ===\n");
        sb.append("O sistema localizou e LEU os seguintes arquivos relacionados ao arquivo aberto. ");
        sb.append("Use-os como fonte principal da resposta, junto com o arquivo aberto.\n");
        sb.append("Se precisar de mais arquivos, use as ferramentas disponiveis ");
        sb.append("(ler_arquivo, buscar_no_workspace, listar_arquivos). ");
        sb.append("NUNCA peca ao usuario o caminho de um arquivo que esteja no workspace.\n\n");

        int used = 0;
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
}
