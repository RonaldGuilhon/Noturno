package com.noturno.ai.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.noturno.config.OllamaConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import javax.annotation.PostConstruct;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Comunicacao HTTP exclusiva com o Ollama: disponibilidade, modelos, chamada unica
 * e streaming NDJSON. Nao conhece ferramentas, guardas nem regras de negocio.
 */
@Service
public class OllamaClient {

    private static final long AVAILABILITY_CACHE_MS = 5000L;
    private static final String DEFAULT_URL = "http://localhost:11434";

    private final OllamaConfig config;
    private final ObjectMapper mapper = new ObjectMapper();

    private RestTemplate restTemplate;
    private volatile boolean cachedAvailable = false;
    private volatile long cachedAvailableAt = 0L;

    @Value("${ollama.url:http://localhost:11434}")
    private String ollamaUrl;

    public OllamaClient(OllamaConfig config) {
        this.config = config;
    }

    @PostConstruct
    public void init() {
        int timeoutSeconds = config != null ? config.getTimeout() : 120;
        int readTimeoutMs = Math.max(1000, timeoutSeconds * 1000);
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        // Conecta rapido (Ollama e local); leitura usa o timeout configurado (ollama.timeout).
        factory.setConnectTimeout(Math.min(10000, readTimeoutMs));
        factory.setReadTimeout(readTimeoutMs);
        this.restTemplate = new RestTemplate(factory);
    }

    /** Cria o RestTemplate sob demanda (permite uso em testes sem Spring). */
    private RestTemplate restTemplate() {
        if (restTemplate == null) init();
        return restTemplate;
    }

    private String url() {
        if (ollamaUrl != null && !ollamaUrl.trim().isEmpty()) return ollamaUrl;
        if (config != null && config.getUrl() != null && !config.getUrl().trim().isEmpty()) return config.getUrl();
        return DEFAULT_URL;
    }

    public String getUrl() {
        return url();
    }

    public boolean isAvailable() {
        long now = System.currentTimeMillis();
        if (now - cachedAvailableAt < AVAILABILITY_CACHE_MS) {
            return cachedAvailable;
        }
        boolean available;
        try {
            Map<String, Object> response = restTemplate().getForObject(url() + "/api/tags", Map.class);
            available = response != null;
        } catch (Exception e) {
            available = false;
        }
        cachedAvailable = available;
        cachedAvailableAt = now;
        return available;
    }

    public String getStatus() {
        if (isAvailable()) {
            return "Ollama is running at " + url();
        }
        return "Ollama is not available at " + url();
    }

    public List<String> listModels() {
        try {
            Map<String, Object> response = restTemplate().getForObject(url() + "/api/tags", Map.class);
            if (response != null && response.containsKey("models")) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> models = (List<Map<String, Object>>) response.get("models");
                return models.stream()
                        .map(m -> (String) m.get("name"))
                        .collect(Collectors.toList());
            }
        } catch (Exception e) {
            return new ArrayList<String>();
        }
        return new ArrayList<String>();
    }

    /**
     * Chamada unica (stream=false) ao /api/chat. Usada por reescritas de validacao.
     * Retorna a resposta crua do Ollama ou null em caso de falha.
     */
    public Map<String, Object> chatOnce(String model, List<Map<String, Object>> messages,
                                       double temperature) throws IOException {
        Map<String, Object> body = new HashMap<String, Object>();
        body.put("model", model);
        body.put("messages", messages);
        body.put("stream", false);
        Map<String, Object> options = new HashMap<String, Object>();
        options.put("temperature", temperature);
        body.put("options", options);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<String> entity = new HttpEntity<String>(mapper.writeValueAsString(body), headers);
        return restTemplate().postForObject(url() + "/api/chat", entity, Map.class);
    }

    /**
     * Chamada com stream=true. Entrega os tokens ao vivo (quando onToken != null),
     * acumula o conteudo e os tool_calls da resposta.
     */
    public OllamaReply chatStream(String model, List<Map<String, Object>> messages,
                                  List<Map<String, Object>> tools, double temperature,
                                  Consumer<String> onToken, BooleanSupplier cancelled) throws IOException {
        return chatStream(model, messages, tools, temperature, onToken, null, cancelled);
    }

    /**
     * Chamada com stream=true. Entrega os tokens ao vivo (quando onToken != null),
     * encaminha o raciocinio do modelo (campo "thinking", quando o modelo suporta)
     * e acumula o conteudo e os tool_calls da resposta.
     */
    public OllamaReply chatStream(String model, List<Map<String, Object>> messages,
                                  List<Map<String, Object>> tools, double temperature,
                                  Consumer<String> onToken, Consumer<String> onThinking,
                                  BooleanSupplier cancelled) throws IOException {
        Map<String, Object> body = new HashMap<String, Object>();
        body.put("model", model);
        body.put("messages", messages);
        body.put("stream", true);
        Map<String, Object> options = new HashMap<String, Object>();
        options.put("temperature", temperature);
        body.put("options", options);
        if (tools != null && !tools.isEmpty()) body.put("tools", tools);

        final byte[] payload = mapper.writeValueAsBytes(body);

        OllamaReply reply = restTemplate().execute(
                url() + "/api/chat",
                HttpMethod.POST,
                request -> {
                    request.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                    request.getHeaders().setAccept(Collections.<MediaType>singletonList(MediaType.APPLICATION_JSON));
                    request.getBody().write(payload);
                },
                response -> readStream(response, onToken, onThinking, cancelled));

        return reply == null ? new OllamaReply() : reply;
    }

    /** Le o NDJSON do Ollama, encaminha tokens e acumula conteudo + tool_calls. */
    private OllamaReply readStream(ClientHttpResponse response, Consumer<String> onToken,
                                   Consumer<String> onThinking,
                                   BooleanSupplier cancelled) throws IOException {
        OllamaReply reply = new OllamaReply();
        StringBuilder content = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(response.getBody(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (cancelled != null && cancelled.getAsBoolean()) break;
                if (line.trim().isEmpty()) continue;
                JsonNode node;
                try {
                    node = mapper.readTree(line);
                } catch (Exception ignore) {
                    continue;
                }
                JsonNode message = node.get("message");
                if (message != null && !message.isNull()) {
                    JsonNode c = message.get("content");
                    if (c != null && !c.isNull()) {
                        String token = c.asText();
                        if (token != null && !token.isEmpty()) {
                            content.append(token);
                            if (onToken != null) onToken.accept(token);
                        }
                    }
                    // Modelos com raciocinio (ex.: variantes "thinking") enviam este campo.
                    JsonNode th = message.get("thinking");
                    if (th != null && !th.isNull()) {
                        String thought = th.asText();
                        if (thought != null && !thought.isEmpty()) {
                            reply.thinking.append(thought);
                            if (onThinking != null) onThinking.accept(thought);
                        }
                    }
                    JsonNode tc = message.get("tool_calls");
                    if (tc != null && tc.isArray()) {
                        for (JsonNode x : tc) {
                            @SuppressWarnings("unchecked")
                            Map<String, Object> call = mapper.convertValue(x, Map.class);
                            reply.toolCalls.add(call);
                        }
                    }
                }
                if (node.path("done").asBoolean(false)) break;
            }
        }
        reply.content = content.toString();
        return reply;
    }

    /** Resposta bruta de uma chamada de chat ao Ollama. */
    public static class OllamaReply {
        public String content = "";
        public StringBuilder thinking = new StringBuilder();
        public List<Map<String, Object>> toolCalls = new ArrayList<Map<String, Object>>();
    }
}
