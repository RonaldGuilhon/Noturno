package com.noturno.ai.tools;

import com.noturno.intelligence.ProjectIntelligenceService;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Busca símbolos no índice do projeto (por nome, assinatura, arquivo) e devolve
 * arquivo e linha de origem — evidência real, não suposição.
 */
@Component
public class SearchProjectSymbolsTool implements AgentTool {

    private static final int DEFAULT_LIMIT = 40;

    private final ProjectIntelligenceService intelligence;

    public SearchProjectSymbolsTool(ProjectIntelligenceService intelligence) {
        this.intelligence = intelligence;
    }

    @Override public String getName() { return "search_symbols"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("search_project_symbols", "buscar_simbolos_projeto", "consultar_simbolos");
    }

    @Override public String getDescription() {
        return "Busca classes, metodos e campos no indice do projeto e retorna arquivo e linha de origem. "
                + "Use para localizar onde um simbolo esta definido antes de editar. Aceita nome exato ou "
                + "parte do nome.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("consulta", ToolSupport.stringProp("Nome ou parte do nome do símbolo"));
        props.put("limite", ToolSupport.stringProp("Máximo de resultados (padrao 40)"));
        return ToolSupport.schema(props, "consulta");
    }

    @Override public boolean requiresApproval() { return false; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String query = ToolSupport.firstArg(arguments, "consulta", "query", "nome", "symbol");
        if (query == null || query.trim().isEmpty()) return "Erro: 'consulta' e obrigatoria.";
        if (intelligence == null) return "Erro: indice do projeto indisponivel.";
        int limit = CommandToolSupport.parseInt(ToolSupport.firstArg(arguments, "limite", "limit"), DEFAULT_LIMIT);
        try {
            ensureIndexed();
            List<String> found = intelligence.searchToStrings(query.trim(), limit);
            if (found.isEmpty()) return "Nenhum símbolo encontrado para '" + query.trim() + "'.";
            StringBuilder sb = new StringBuilder("SIMBOLOS ENCONTRADOS:\n");
            for (String s : found) sb.append(s).append('\n');
            return sb.toString();
        } catch (Exception e) {
            return "Erro ao pesquisar símbolos: " + e.getMessage();
        }
    }

    private void ensureIndexed() {
        if (intelligence.loadIndex() == null) intelligence.scan(false);
    }
}
