package com.ide_llm.intelligence;

import com.ide_llm.intelligence.model.CodeSymbol;
import com.ide_llm.intelligence.model.FileAnalysis;
import com.ide_llm.intelligence.model.ProjectIndex;
import com.ide_llm.model.ChatRequest;
import com.ide_llm.model.ChatResponse;
import com.ide_llm.service.OllamaService;
import com.ide_llm.service.WorkspaceService;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

@Service
public class AskProjectService {

    private final WorkspaceService workspaceService;
    private final ProjectIntelligenceService intelligenceService;
    private final OllamaService ollamaService;

    public AskProjectService(WorkspaceService workspaceService,
                             ProjectIntelligenceService intelligenceService,
                             OllamaService ollamaService) {
        this.workspaceService = workspaceService;
        this.intelligenceService = intelligenceService;
        this.ollamaService = ollamaService;
    }

    public synchronized Map<String, Object> ask(String question) {
        String q = question == null ? "" : question.trim();
        if (q.isEmpty()) throw new IllegalArgumentException("Pergunta vazia.");

        ProjectIndex index = intelligenceService.loadIndex();
        if (index == null) index = intelligenceService.scan(false);

        List<Map<String, Object>> references = findReferences(index, q, 8);
        String context = buildContext(references);

        StringBuilder prompt = new StringBuilder();
        prompt.append("Responda sobre o projeto real com base APENAS no contexto abaixo. ");
        prompt.append("Se faltar evidencia, diga claramente o que falta. ");
        prompt.append("Sempre cite referencias no formato caminho:linha quando usar uma evidencia.\n\n");
        prompt.append("Pergunta: ").append(q).append("\n\n");
        prompt.append("Contexto:\n").append(context);

        ChatRequest req = new ChatRequest();
        req.setPrompt(prompt.toString());
        ChatResponse resp = ollamaService.chat(req);

        StringBuilder refsText = new StringBuilder();
        for (Map<String, Object> r : references) {
            refsText.append("- ").append(String.valueOf(r.get("file"))).append(":")
                    .append(String.valueOf(r.get("line"))).append(" [")
                    .append(String.valueOf(r.get("kind"))).append("] ")
                    .append(String.valueOf(r.get("name"))).append("\n");
        }

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("question", q);
        out.put("answer", resp == null ? "" : resp.getResponse());
        out.put("references", references);
        out.put("referencesText", refsText.toString());
        return out;
    }

    List<Map<String, Object>> findReferences(ProjectIndex index, String question, int limit) {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        if (index == null || index.files == null) return out;
        String[] terms = question.toLowerCase(Locale.ROOT).split("[^a-zA-Z0-9_./-]+");
        Set<String> wanted = new LinkedHashSet<String>();
        for (String t : terms) { if (t != null && t.trim().length() >= 3) wanted.add(t.trim()); }
        if (wanted.isEmpty()) wanted.add(question.toLowerCase(Locale.ROOT));

        // score symbols
        for (FileAnalysis fa : index.files) {
            if (fa == null) continue;
            int fileScore = score(fa.file, wanted);
            if (fa.symbols != null) {
                for (CodeSymbol s : fa.symbols) {
                    int score = fileScore + score(s.name, wanted) + score(s.signature, wanted) + score(s.parent, wanted);
                    if (score <= 0) continue;
                    Map<String, Object> ref = new LinkedHashMap<String, Object>();
                    ref.put("file", fa.file);
                    ref.put("line", s.startLine);
                    ref.put("kind", s.kind);
                    ref.put("name", s.getQualifiedName());
                    ref.put("signature", s.signature);
                    ref.put("score", Integer.valueOf(score));
                    out.add(ref);
                }
            }
            if (fileScore > 0 && (fa.symbols == null || fa.symbols.isEmpty())) {
                Map<String, Object> ref = new LinkedHashMap<String, Object>();
                ref.put("file", fa.file);
                ref.put("line", 1);
                ref.put("kind", "file");
                ref.put("name", fa.file);
                ref.put("signature", "");
                ref.put("score", Integer.valueOf(fileScore));
                out.add(ref);
            }
        }
        Collections.sort(out, new Comparator<Map<String, Object>>() {
            @Override public int compare(Map<String, Object> a, Map<String, Object> b) {
                int sa = ((Integer) a.get("score")).intValue();
                int sb = ((Integer) b.get("score")).intValue();
                return sb - sa;
            }
        });
        if (out.size() > limit) return new ArrayList<Map<String, Object>>(out.subList(0, limit));
        return out;
    }

    private int score(String text, Set<String> wanted) {
        if (text == null || text.isEmpty()) return 0;
        String hay = text.toLowerCase(Locale.ROOT);
        int score = 0;
        for (String t : wanted) {
            if (hay.equals(t)) score += 5;
            else if (hay.contains(t)) score += 2;
        }
        return score;
    }

    private String buildContext(List<Map<String, Object>> refs) {
        StringBuilder sb = new StringBuilder();
        Path root = workspaceService.getWorkspaceRoot();
        int i = 0;
        for (Map<String, Object> r : refs) {
            if (i++ >= 8) break;
            String file = String.valueOf(r.get("file"));
            int line = ((Integer) r.get("line")).intValue();
            sb.append("- ").append(file).append(":").append(line)
              .append(" [").append(String.valueOf(r.get("kind"))).append("] ")
              .append(String.valueOf(r.get("name"))).append("\n");
            String snippet = readSnippet(root, file, line);
            if (!snippet.isEmpty()) {
                sb.append("  Trecho:\n");
                sb.append(snippet).append("\n");
            }
        }
        if (sb.length() == 0) sb.append("(sem referencias encontradas no indice)\n");
        return sb.toString();
    }

    private String readSnippet(Path root, String file, int line) {
        try {
            Path p = root.resolve(file).normalize();
            if (!p.startsWith(root) || !Files.exists(p)) return "";
            List<String> lines = Files.readAllLines(p, java.nio.charset.StandardCharsets.UTF_8);
            int start = Math.max(0, line - 2);
            int end = Math.min(lines.size(), line + 3);
            StringBuilder sb = new StringBuilder();
            for (int i = start; i < end; i++) {
                sb.append("  ").append(i + 1).append(": ").append(lines.get(i));
                if (sb.length() > 1200) break;
                sb.append("\n");
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
