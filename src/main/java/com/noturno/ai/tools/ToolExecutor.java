package com.noturno.ai.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Executa uma ferramenta pelo nome, convertendo argumentos e tratando erros.
 * Ferramentas desconhecidas nunca sao executadas.
 */
@Component
public class ToolExecutor {

    private final ToolRegistry registry;
    private final ObjectMapper mapper = new ObjectMapper();

    public ToolExecutor(ToolRegistry registry) {
        this.registry = registry;
    }

    public ToolRegistry getRegistry() {
        return registry;
    }

    public String execute(String name, Object rawArgs, Consumer<String> onToolPath) {
        AgentTool tool = registry.get(name);
        if (tool == null) return "Ferramenta desconhecida: " + name;

        Map<String, Object> args = toArguments(rawArgs);
        try {
            return tool.execute(args, new ToolContext(onToolPath));
        } catch (Exception e) {
            return "Erro ao executar " + name + ": " + e.getMessage();
        }
    }

    private Map<String, Object> toArguments(Object rawArgs) {
        Map<String, Object> args = new HashMap<String, Object>();
        try {
            if (rawArgs instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) rawArgs;
                args.putAll(m);
            } else if (rawArgs != null) {
                JsonNode node = mapper.readTree(String.valueOf(rawArgs));
                if (node.isObject()) {
                    Iterator<String> names = node.fieldNames();
                    while (names.hasNext()) {
                        String k = names.next();
                        args.put(k, node.get(k).asText());
                    }
                }
            }
        } catch (Exception ignored) {
            // argumentos invalidos: ferramentas com parametros opcionais seguem mesmo assim
        }
        return args;
    }
}
