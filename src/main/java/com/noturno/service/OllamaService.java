package com.noturno.service;

import com.noturno.config.OllamaConfig;
import com.noturno.model.ChatMessage;
import com.noturno.model.ChatRequest;
import com.noturno.model.ChatResponse;
import javax.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class OllamaService {

    private final OllamaConfig config;
    private RestTemplate restTemplate;

    @Value("${ollama.url:http://localhost:11434}")
    private String ollamaUrl;

    public OllamaService(OllamaConfig config) {
        this.config = config;
    }

    @PostConstruct
    public void init() {
        this.restTemplate = new RestTemplate();
    }

    public boolean isAvailable() {
        try {
            Map<String, Object> response = restTemplate.getForObject(ollamaUrl + "/api/tags", Map.class);
            return response != null;
        } catch (Exception e) {
            return false;
        }
    }

    public String getStatus() {
        if (isAvailable()) {
            return "Ollama is running at " + ollamaUrl;
        }
        return "Ollama is not available at " + ollamaUrl;
    }

    public List<String> listModels() {
        try {
            Map<String, Object> response = restTemplate.getForObject(ollamaUrl + "/api/tags", Map.class);

            if (response != null && response.containsKey("models")) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> models = (List<Map<String, Object>>) response.get("models");
                return models.stream()
                        .map(m -> (String) m.get("name"))
                        .collect(Collectors.toList());
            }
        } catch (Exception e) {
            return new ArrayList<>();
        }
        return new ArrayList<>();
    }

    public void streamChat(ChatRequest request, java.util.function.Consumer<String> onToken,
                            java.util.function.Consumer<String> onError, Runnable onDone) {
        String model = (request.getModel() != null && !request.getModel().trim().isEmpty())
                ? request.getModel() : config.getModel();

        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("model", model);
        requestBody.put("messages", buildOllamaMessages(request));
        requestBody.put("stream", true);
        Map<String, Object> options = new HashMap<>();
        options.put("temperature", 0.2);
        requestBody.put("options", options);

        java.net.HttpURLConnection conn = null;
        try {
            byte[] payload = toJson(requestBody).getBytes("UTF-8");
            java.net.URL url = new java.net.URL(ollamaUrl + "/api/chat");
            conn = (java.net.HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(0);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Accept", "application/json");
            java.io.OutputStream os = conn.getOutputStream();
            try { os.write(payload); } finally { os.close(); }

            int code = conn.getResponseCode();
            java.io.InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            if (is == null) {
                onError.accept("Erro ao comunicar com Ollama: HTTP " + code);
                return;
            }
            java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(is, "UTF-8"));
            try {
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.trim().isEmpty()) continue;
                    String token = extractJsonString(line, "content");
                    if (token != null && !token.isEmpty()) onToken.accept(token);
                    if (line.contains("\"done\":true") || line.contains("\"done\": true")) break;
                }
            } finally {
                br.close();
            }
            onDone.run();
        } catch (Exception e) {
            onError.accept("Erro ao comunicar com Ollama: " + e.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // Minimal JSON helpers for streaming (no extra dependency).
    private String toJson(Object obj) {
        if (obj == null) return "null";
        if (obj instanceof String) return quoteJson((String) obj);
        if (obj instanceof Number || obj instanceof Boolean) return String.valueOf(obj);
        if (obj instanceof Map) {
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (Object eObj : ((Map<?, ?>) obj).entrySet()) {
                Map.Entry<?, ?> e = (Map.Entry<?, ?>) eObj;
                if (!first) sb.append(',');
                first = false;
                sb.append(quoteJson(String.valueOf(e.getKey()))).append(':').append(toJson(e.getValue()));
            }
            return sb.append('}').toString();
        }
        if (obj instanceof java.util.Collection) {
            StringBuilder sb = new StringBuilder("[");
            boolean first = true;
            for (Object v : (java.util.Collection<?>) obj) {
                if (!first) sb.append(',');
                first = false;
                sb.append(toJson(v));
            }
            return sb.append(']').toString();
        }
        return quoteJson(String.valueOf(obj));
    }

    private String quoteJson(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': sb.append("\\\\"); break;
                case '"': sb.append("\\\""); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 32) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        sb.append('"');
        return sb.toString();
    }

    // Extracts a string value for a key from a flat/simple JSON object (best-effort).
    private String extractJsonString(String json, String key) {
        if (json == null || key == null) return null;
        String needle = "\"" + key + "\"";
        int i = json.indexOf(needle);
        if (i < 0) return null;
        int colon = json.indexOf(':', i + needle.length());
        if (colon < 0) return null;
        int p = colon + 1;
        while (p < json.length() && Character.isWhitespace(json.charAt(p))) p++;
        if (p >= json.length()) return null;
        if (json.charAt(p) != '"') {
            // non-string (e.g. boolean)
            int end = p;
            while (end < json.length() && ",} \n\r\t".indexOf(json.charAt(end)) == -1) end++;
            return json.substring(p, end);
        }
        p++; // skip quote
        StringBuilder out = new StringBuilder();
        while (p < json.length()) {
            char c = json.charAt(p++);
            if (c == '"') break;
            if (c == '\\') {
                if (p >= json.length()) break;
                char e = json.charAt(p++);
                switch (e) {
                    case '"': out.append('"'); break;
                    case '\\': out.append('\\'); break;
                    case 'n': out.append('\n'); break;
                    case 'r': out.append('\r'); break;
                    case 't': out.append('\t'); break;
                    case 'u':
                        if (p + 4 <= json.length()) {
                            try { out.append((char) Integer.parseInt(json.substring(p, p + 4), 16)); } catch (Exception ignored) {}
                            p += 4;
                        }
                        break;
                    default: out.append(e); break;
                }
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    public ChatResponse chat(ChatRequest request) {
        String model = (request.getModel() != null && !request.getModel().trim().isEmpty())
                ? request.getModel() : config.getModel();

        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("model", model);
        requestBody.put("messages", buildOllamaMessages(request));
        requestBody.put("stream", false);
        Map<String, Object> options = new HashMap<>();
        options.put("temperature", 0.2);
        requestBody.put("options", options);

        try {
            Map<String, Object> response = restTemplate.postForObject(
                    ollamaUrl + "/api/chat", requestBody, Map.class);

            if (response != null && response.containsKey("message")) {
                @SuppressWarnings("unchecked")
                Map<String, Object> message = (Map<String, Object>) response.get("message");
                String content = (String) message.get("content");
                return new ChatResponse(content, extractCommands(content));
            }
        } catch (Exception e) {
            return new ChatResponse("Erro ao comunicar com Ollama: " + e.getMessage()
                    + "\n\nVerifique se o Ollama esta rodando (ollama serve) e se o modelo '" + model + "' esta instalado (ollama pull " + model + ").",
                    new ArrayList<String>());
        }

        return new ChatResponse("Sem resposta do Ollama.", new ArrayList<String>());
    }

    private List<Map<String, Object>> buildOllamaMessages(ChatRequest request) {
        List<ChatMessage> messages = request.getMessages();
        if (messages == null || messages.isEmpty()) {
            Map<String, Object> msg = new HashMap<>();
            msg.put("role", "user");
            msg.put("content", request.getPrompt());
            List<Map<String, Object>> result = new ArrayList<>();
            result.add(msg);
            return result;
        }
        return messages.stream()
                .map(m -> {
                    Map<String, Object> mMsg = new HashMap<>();
                    mMsg.put("role", m.getRole());
                    mMsg.put("content", m.getContent());
                    return mMsg;
                })
                .collect(Collectors.toList());
    }

    private List<String> extractCommands(String content) {
        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile(
                "```(?:cmd|shell|bash|sh|terminal)\\s*\\n(.*?)```",
                java.util.regex.Pattern.DOTALL);
        java.util.regex.Matcher matcher = pattern.matcher(content);

        java.util.List<String> commands = new java.util.ArrayList<>();
        while (matcher.find()) {
            String block = matcher.group(1).trim();
            for (String line : block.split("\\n")) {
                line = line.trim();
                if (!line.isEmpty() && !line.startsWith("#")) {
                    commands.add(line);
                }
            }
        }
        return commands;
    }
}