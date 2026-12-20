package com.noturno.ai.tools;

import com.noturno.intelligence.ProjectIntelligenceService;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Consulta o indice do projeto (JavaParser) para localizar simbolos por nome.
 * Se o projeto ainda nao foi analisado, dispara a indexacao na primeira consulta.
 */
@Component
public class FindSymbolTool implements AgentTool {

    private static final int LIMIT = 40;

    private final ProjectIntelligenceService intelligence;

    public FindSymbolTool(ProjectIntelligenceService intelligence) {
        this.intelligence = intelligence;
    }

    @Override public String getName() { return "find_symbol"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("encontrar_simbolo", "buscar_simbolo", "localizar_simbolo");
    }

    @Override public String getDescription() {
        return "Localiza classes, metodos, interfaces e atributos por nome usando o indice do projeto. "
                + "Retorna arquivo e linha, sendo util antes de editar para saber onde o simbolo esta definido. "
                + "Informe em 'symbol' o nome ou parte do nome do simbolo procurado.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("symbol", ToolSupport.stringProp("Nome (ou parte do nome) da classe, metodo ou atributo"));
        return ToolSupport.schema(props, "symbol");
    }

    @Override public boolean requiresApproval() { return false; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String query = ToolSupport.firstArg(arguments, "symbol", "simbolo", "nome", "query");
        if (query == null || query.trim().isEmpty()) return "Erro: 'symbol' e obrigatorio.";
        if (intelligence == null) return "Erro: indice do projeto indisponivel.";
        String q = query.trim();
        try {
            if (intelligence.loadIndex() == null) {
                intelligence.scan(false);
            }
            List<String> found = intelligence.searchToStrings(q, LIMIT);
            if (found.isEmpty()) return "Nenhum simbolo encontrado para '" + q + "'.";
            StringBuilder sb = new StringBuilder("SIMBOLOS ENCONTRADOS:\n");
            for (String s : found) sb.append(s).append('\n');
            return sb.toString();
        } catch (Exception e) {
            return "Erro ao consultar o indice do projeto: " + e.getMessage();
        }
    }
}
