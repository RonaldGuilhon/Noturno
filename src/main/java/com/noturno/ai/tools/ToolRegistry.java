package com.noturno.ai.tools;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Registro central de ferramentas. Novas ferramentas sao apenas novos beans
 * {@link AgentTool} - nao e preciso alterar um grande encadeamento de ifs.
 */
@Component
public class ToolRegistry {

    private final Map<String, AgentTool> byName = new LinkedHashMap<String, AgentTool>();

    public ToolRegistry(List<AgentTool> registeredTools) {
        if (registeredTools == null) return;
        for (AgentTool tool : registeredTools) {
            register(tool.getName(), tool);
            for (String alias : tool.getAliases()) {
                register(alias, tool);
            }
        }
    }

    private void register(String name, AgentTool tool) {
        if (name == null || name.trim().isEmpty()) return;
        if (byName.containsKey(name)) {
            throw new IllegalStateException("Ferramenta duplicada: " + name);
        }
        byName.put(name, tool);
    }

    public AgentTool get(String name) {
        return name == null ? null : byName.get(name);
    }

    /** Ferramentas sem aliases duplicados. */
    public Collection<AgentTool> getAll() {
        Set<AgentTool> unique = new LinkedHashSet<AgentTool>(byName.values());
        return Collections.unmodifiableCollection(unique);
    }

    /** Definicoes no formato esperado pelo Ollama ({type:function, function:{...}}). */
    public List<Map<String, Object>> definitions() {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        for (AgentTool tool : getAll()) {
            Map<String, Object> function = new LinkedHashMap<String, Object>();
            function.put("name", tool.getName());
            function.put("description", tool.getDescription());
            function.put("parameters", tool.getSchema());

            Map<String, Object> def = new LinkedHashMap<String, Object>();
            def.put("type", "function");
            def.put("function", function);
            out.add(def);
        }
        return out;
    }
}
