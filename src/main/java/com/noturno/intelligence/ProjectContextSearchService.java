package com.noturno.intelligence;

import com.noturno.intelligence.model.CodeSymbol;
import com.noturno.intelligence.model.FileAnalysis;
import com.noturno.intelligence.model.ProjectIndex;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Busca contextual sobre o índice persistente do projeto: dado o texto da pergunta
 * e o arquivo aberto, ranqueia os arquivos mais relevantes (símbolos citados,
 * imports, caminhos e chamadas a partir do arquivo aberto).
 *
 * <p>É a evolução do índice existente ({@link ProjectIndexStore}) para responder
 * perguntas que cruzam vários arquivos, sem varrer o workspace a cada mensagem.</p>
 */
@Service
public class ProjectContextSearchService {

    private static final Pattern WORD = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{2,}");
    private static final Set<String> STOPWORDS = new HashSet<String>(java.util.Arrays.asList(
            "que", "qual", "quais", "onde", "como", "para", "por", "dos", "das", "uma", "este",
            "esta", "isso", "arquivo", "codigo", "metodo", "metodos", "classe", "lista", "todos",
            "todas", "utilizado", "utilizados", "usado", "usados", "the", "and", "file", "code",
            "method", "methods", "class", "list", "all", "used", "with", "from", "this"));

    public static class ContextMatch {
        public final String file;
        public final int score;
        public final List<String> reasons;

        public ContextMatch(String file, int score, List<String> reasons) {
            this.file = file;
            this.score = score;
            this.reasons = reasons;
        }
    }

    private final ProjectIntelligenceService intelligence;

    public ProjectContextSearchService(ProjectIntelligenceService intelligence) {
        this.intelligence = intelligence;
    }

    /** Arquivos relevantes para a pergunta, usando o índice persistido do workspace. */
    public List<ContextMatch> findRelevantFiles(String question, String currentFile, int limit) {
        if (intelligence == null) return new ArrayList<ContextMatch>();
        return rank(intelligence.loadIndex(), question, currentFile, limit);
    }

    /** Rankeamento puro (testável sem workspace). */
    List<ContextMatch> rank(ProjectIndex index, String question, String currentFile, int limit) {
        List<ContextMatch> out = new ArrayList<ContextMatch>();
        if (index == null || index.files == null) return out;
        Set<String> query = tokens(question);
        if (query.isEmpty()) return out;

        String current = normalize(currentFile);
        Set<String> currentCalls = new HashSet<String>();
        for (FileAnalysis fa : index.files) {
            if (fa == null || fa.file == null || !normalize(fa.file).equals(current)) continue;
            if (fa.calls == null) continue;
            for (FileAnalysis.CallRef c : fa.calls) {
                if (c != null && c.to != null) currentCalls.add(c.to.toLowerCase(Locale.ROOT));
            }
        }

        for (FileAnalysis fa : index.files) {
            if (fa == null || fa.file == null) continue;
            String file = normalize(fa.file);
            if (file.equals(current)) continue;

            int score = 0;
            Set<String> reasons = new LinkedHashSet<String>();
            String lowerFile = file.toLowerCase(Locale.ROOT);

            for (String t : query) {
                if (lowerFile.contains(t)) {
                    score += 6;
                    reasons.add("caminho contém '" + t + "'");
                }
            }

            if (fa.imports != null) {
                for (String imp : fa.imports) {
                    if (imp == null) continue;
                    String lowerImp = imp.toLowerCase(Locale.ROOT);
                    for (String t : query) {
                        if (lowerImp.contains(t)) {
                            score += 4;
                            reasons.add("importa " + imp);
                            break;
                        }
                    }
                }
            }

            if (fa.symbols != null) {
                for (CodeSymbol s : fa.symbols) {
                    if (s == null) continue;
                    String qualified = s.getQualifiedName() == null ? "" : s.getQualifiedName();
                    String lower = qualified.toLowerCase(Locale.ROOT);
                    for (String t : query) {
                        if (lower.contains(t)) {
                            score += 10;
                            reasons.add("símbolo " + qualified);
                            break;
                        }
                    }
                    if (s.name != null && currentCalls.contains(s.name.toLowerCase(Locale.ROOT))) {
                        score += 12;
                        reasons.add("chamado pelo arquivo aberto: " + s.name);
                    }
                }
            }

            if (score > 0) {
                out.add(new ContextMatch(file, score, new ArrayList<String>(reasons)));
            }
        }

        Collections.sort(out, new Comparator<ContextMatch>() {
            @Override public int compare(ContextMatch a, ContextMatch b) {
                if (a.score != b.score) return b.score - a.score;
                return a.file.compareToIgnoreCase(b.file);
            }
        });
        int max = limit <= 0 ? 8 : limit;
        if (out.size() > max) return new ArrayList<ContextMatch>(out.subList(0, max));
        return out;
    }

    Set<String> tokens(String question) {
        Set<String> out = new LinkedHashSet<String>();
        if (question == null) return out;
        Matcher m = WORD.matcher(question);
        while (m.find()) {
            String raw = m.group();
            addToken(out, raw);
            // partes de camelCase/PascalCase: MBProduto -> MB, Produto; cadastro_funcionario -> cadastro, funcionario
            for (String part : raw.split("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])|_")) {
                addToken(out, part);
            }
        }
        return out;
    }

    private void addToken(Set<String> out, String raw) {
        if (raw == null) return;
        String t = raw.toLowerCase(Locale.ROOT);
        if (t.length() < 3 || STOPWORDS.contains(t)) return;
        out.add(t);
    }

    private String normalize(String path) {
        return path == null ? "" : path.replace('\\', '/');
    }
}
