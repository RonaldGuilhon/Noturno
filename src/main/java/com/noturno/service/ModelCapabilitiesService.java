package com.noturno.service;

import com.noturno.ai.client.OllamaClient;
import com.noturno.config.OllamaConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Capacidades dos modelos Ollama: suporte estimado a ferramentas, janela de
 * contexto e modelo recomendado por tipo de tarefa.
 *
 * <p>As estimativas sao heuristicas por nome de modelo - o Ollama nao expoe
 * capacidades de forma uniforme. O campo {@code estimated} indica isso.</p>
 */
@Service
public class ModelCapabilitiesService {

    private final OllamaClient ollamaClient;
    private final OllamaConfig config;

    @Value("${ide.llm.model.chat:}")
    private String chatModel = "";

    @Value("${ide.llm.model.code:}")
    private String codeModel = "";

    @Value("${ide.llm.model.plan:}")
    private String planModel = "";

    public ModelCapabilitiesService(OllamaClient ollamaClient, OllamaConfig config) {
        this.ollamaClient = ollamaClient;
        this.config = config;
    }

    public List<Map<String, Object>> describeInstalledModels() {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        if (ollamaClient == null) return out;
        for (String name : ollamaClient.listModels()) {
            out.add(describe(name));
        }
        return out;
    }

    public Map<String, Object> describe(String model) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("name", model);
        m.put("toolsSupported", supportsTools(model));
        m.put("contextEstimate", estimateContext(model));
        m.put("estimated", true);
        m.put("recommendedFor", recommendedFor(model));
        return m;
    }

    /** Heuristica: modelos de codigo/chat modernos costumam suportar function calling. */
    public boolean supportsTools(String model) {
        String m = lower(model);
        if (m.isEmpty()) return false;
        if (m.contains("embed") || m.contains("llava") || m.contains("gemma")
                || m.contains("phi3") || m.contains("codegemma")) {
            return false;
        }
        return m.contains("qwen") || m.contains("llama3.1") || m.contains("llama3.2")
                || m.contains("llama3.3") || m.contains("mistral") || m.contains("command-r")
                || m.contains("firefunction") || m.contains("deepseek") || m.contains("granite")
                || m.contains("smollm");
    }

    /** Janela de contexto estimada em tokens. */
    public int estimateContext(String model) {
        String m = lower(model);
        if (m.contains("qwen2.5")) return 32768;
        if (m.contains("llama3.1") || m.contains("llama3.2") || m.contains("llama3.3")) return 131072;
        if (m.contains("mistral")) return 32768;
        if (m.contains("gemma")) return 8192;
        return 8192;
    }

    public String recommendedFor(String model) {
        List<String> uses = new ArrayList<String>();
        if (supportsTools(model)) uses.add("chat com ferramentas");
        if (lower(model).contains("coder") || lower(model).contains("code")) uses.add("codigo");
        if (uses.isEmpty()) uses.add("chat simples");
        return String.join(", ", uses);
    }

    /**
     * Modelo recomendado por tarefa ("chat", "code", "plan"). Usa as configuracoes
     * ide.llm.model.* quando definidas; senao, o modelo padrao do Ollama.
     */
    public String recommendedModel(String task) {
        String t = task == null ? "chat" : task.toLowerCase(Locale.ROOT);
        String configured;
        if (t.contains("plan") || t.contains("agent")) configured = planModel;
        else if (t.contains("code") || t.contains("program") || t.contains("codigo")) configured = codeModel;
        else configured = chatModel;
        if (configured != null && !configured.trim().isEmpty()) return configured.trim();
        return config == null ? "qwen2.5-coder:7b" : config.getModel();
    }

    private String lower(String model) {
        return model == null ? "" : model.toLowerCase(Locale.ROOT);
    }
}
