package com.noturno.ai.tools;

import com.noturno.intelligence.ProjectIntelligenceService;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Localiza referências (chamadas) a um método no índice de chamadas do projeto.
 */
@Component
public class GetMethodReferencesTool implements AgentTool {

    private static final int DEFAULT_LIMIT = 50;

    private final ProjectIntelligenceService intelligence;

    public GetMethodReferencesTool(ProjectIntelligenceService intelligence) {
        this.intelligence = intelligence;
    }

    @Override public String getName() { return "get_method_references"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("referencias_metodo", "usos_metodo");
    }

    @Override public String getDescription() {
        return "Mostra onde um metodo e chamado no projeto, com base no grafo de chamadas. Use antes de "
                + "renomear ou alterar um metodo para avaliar o impacto. Retorna arquivo e linha de cada "
                + "referencia.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("metodo", ToolSupport.stringProp("Nome do método (ou parte do nome)"));
        props.put("limite", ToolSupport.stringProp("Máximo de referências (padrao 50)"));
        return ToolSupport.schema(props, "metodo");
    }

    @Override public boolean requiresApproval() { return false; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String metodo = ToolSupport.firstArg(arguments, "metodo", "method", "nome");
        if (metodo == null || metodo.trim().isEmpty()) return "Erro: 'metodo' e obrigatorio.";
        if (intelligence == null) return "Erro: indice do projeto indisponivel.";
        int limit = CommandToolSupport.parseInt(ToolSupport.firstArg(arguments, "limite", "limit"), DEFAULT_LIMIT);
        try {
            if (intelligence.loadIndex() == null) intelligence.scan(false);
            List<String> refs = intelligence.referencesTo(metodo.trim(), limit);
            if (refs.isEmpty()) return "Nenhuma referência encontrada para o método '" + metodo.trim() + "'.";
            StringBuilder sb = new StringBuilder("REFERENCIAS A ").append(metodo.trim()).append(":\n");
            for (String r : refs) sb.append(r).append('\n');
            return sb.toString();
        } catch (Exception e) {
            return "Erro ao obter referências do método: " + e.getMessage();
        }
    }
}
