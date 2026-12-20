package com.noturno.ai.tools;

import com.noturno.intelligence.ProjectIntelligenceService;
import com.noturno.intelligence.model.CodeSymbol;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Detalha um método (assinatura, tipo de retorno, parâmetros e localização)
 * consultando o índice do projeto.
 */
@Component
public class GetMethodDetailsTool implements AgentTool {

    private final ProjectIntelligenceService intelligence;

    public GetMethodDetailsTool(ProjectIntelligenceService intelligence) {
        this.intelligence = intelligence;
    }

    @Override public String getName() { return "get_method_details"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("detalhes_metodo", "detalhes_metodos");
    }

    @Override public String getDescription() {
        return "Detalha metodos pelo nome, exibindo assinatura, retorno, parametros, arquivo e linha. "
                + "Combine classe com nome para restringir a busca. Use para inspecionar um metodo antes "
                + "de altera-lo.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("nome", ToolSupport.stringProp("Nome do método"));
        props.put("classe", ToolSupport.stringProp("Classe que contém o método (opcional)"));
        return ToolSupport.schema(props, "nome");
    }

    @Override public boolean requiresApproval() { return false; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String nome = ToolSupport.firstArg(arguments, "nome", "metodo", "method", "name");
        if (nome == null || nome.trim().isEmpty()) return "Erro: 'nome' e obrigatorio.";
        if (intelligence == null) return "Erro: indice do projeto indisponivel.";
        String classe = ToolSupport.firstArg(arguments, "classe", "class");
        String query = (classe == null || classe.trim().isEmpty())
                ? nome.trim()
                : classe.trim() + "." + nome.trim();
        try {
            if (intelligence.loadIndex() == null) intelligence.scan(false);
            StringBuilder sb = new StringBuilder();
            int count = 0;
            for (CodeSymbol s : intelligence.findSymbols(query, 50)) {
                if (!isCallable(s.kind)) continue;
                sb.append(ToolSupport.formatSymbol(s)).append('\n');
                if (s.returnType != null && !s.returnType.isEmpty()) sb.append("    retorno: ").append(s.returnType).append('\n');
                if (s.params != null && !s.params.isEmpty()) sb.append("    parametros: ").append(s.params).append('\n');
                count++;
                if (count >= 30) break;
            }
            if (count == 0) return "Nenhum método encontrado para '" + query + "'.";
            return "METODOS ENCONTRADOS:\n" + sb;
        } catch (Exception e) {
            return "Erro ao obter detalhes do método: " + e.getMessage();
        }
    }

    private static boolean isCallable(String kind) {
        return "method".equals(kind) || "constructor".equals(kind) || "function".equals(kind);
    }
}
