package com.ide_llm.intelligence;

import com.ide_llm.model.ChatRequest;
import com.ide_llm.model.ChatResponse;
import com.ide_llm.service.OllamaService;
import com.ide_llm.service.WorkspaceService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class InsightService {

    private final WorkspaceService workspaceService;
    private final OllamaService ollamaService;
    private final ObjectMapper mapper = new ObjectMapper();

    public InsightService(WorkspaceService workspaceService, OllamaService ollamaService) {
        this.workspaceService = workspaceService;
        this.ollamaService = ollamaService;
    }

    public synchronized Map<String, Object> explain(String path, String selection, String question) throws Exception {
        String safePath = path == null ? "" : path.trim();
        String sel = selection == null ? "" : selection.trim();
        String q = question == null || question.trim().isEmpty()
                ? "Explique este codigo de forma objetiva: responsabilidade, fluxo principal, pontos de atencao e possiveis melhorias."
                : question.trim();

        String content = sel;
        if (content.isEmpty() && !safePath.isEmpty()) {
            content = workspaceService.readFile(safePath);
            if (content.length() > 8000) content = content.substring(0, 8000) + "\n... [truncado]";
        }
        if (content.isEmpty()) {
            throw new IllegalArgumentException("Forneca um arquivo ou selecao para explicar.");
        }

        String key = sha256(safePath + "\n" + q + "\n" + content);
        Path cacheFile = cacheDir().resolve(key + ".json");
        if (Files.exists(cacheFile)) {
            @SuppressWarnings("unchecked")
            Map<String, Object> cached = mapper.readValue(cacheFile.toFile(), Map.class);
            cached.put("cached", Boolean.TRUE);
            cached.put("key", key);
            return cached;
        }

        StringBuilder prompt = new StringBuilder();
        prompt.append("Voce e um assistente tecnico da IDE. Explique codigo com precisao e sem inventar comportamento inexistente.\n\n");
        prompt.append(q).append("\n\n");
        if (!safePath.isEmpty()) prompt.append("Arquivo: ").append(safePath).append("\n\n");
        prompt.append("Codigo/contexto:\n```\n").append(content).append("\n```\n");
        prompt.append("\nResponda em Markdown, com secoes curtas.");

        ChatRequest req = new ChatRequest();
        req.setPrompt(prompt.toString());
        ChatResponse resp = ollamaService.chat(req);

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("cached", Boolean.FALSE);
        out.put("key", key);
        out.put("path", safePath);
        out.put("question", q);
        out.put("answer", resp == null ? "" : resp.getResponse());
        Files.createDirectories(cacheDir());
        mapper.writeValue(cacheFile.toFile(), out);
        return out;
    }

    private Path cacheDir() {
        return workspaceService.getWorkspaceRoot().resolve(".nocturne").resolve("cache").resolve("insights");
    }

    private static String sha256(String s) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] digest = md.digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < digest.length; i++) sb.append(String.format("%02x", digest[i]));
        return sb.toString();
    }
}
