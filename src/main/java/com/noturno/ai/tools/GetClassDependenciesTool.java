package com.noturno.ai.tools;

import com.noturno.intelligence.ProjectIntelligenceService;
import com.noturno.intelligence.model.CodeSymbol;
import com.noturno.intelligence.model.FileAnalysis;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Mostra as dependências de uma classe: imports, superclasse, interfaces
 * implementadas e as chamadas de método originadas no arquivo.
 */
@Component
public class GetClassDependenciesTool implements AgentTool {

    private static final int MAX_CALLS = 40;

    private final ProjectIntelligenceService intelligence;

    public GetClassDependenciesTool(ProjectIntelligenceService intelligence) {
        this.intelligence = intelligence;
    }

    @Override public String getName() { return "get_class_dependencies"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("dependencias_classe", "dependencias");
    }

    @Override public String getDescription() {
        return "Lista as dependencias de uma classe (imports, extends, implements e chamadas de metodo). "
                + "Use para avaliar o impacto de alteracoes em um tipo. Baseia-se no indice do projeto.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("classe", ToolSupport.stringProp("Nome da classe"));
        return ToolSupport.schema(props, "classe");
    }

    @Override public boolean requiresApproval() { return false; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String classe = ToolSupport.firstArg(arguments, "classe", "class", "nome");
        if (classe == null || classe.trim().isEmpty()) return "Erro: 'classe' e obrigatoria.";
        if (intelligence == null) return "Erro: indice do projeto indisponivel.";
        try {
            if (intelligence.loadIndex() == null) intelligence.scan(false);
            String file = null;
            for (CodeSymbol s : intelligence.findSymbols(classe.trim(), 20)) {
                if ("type".equals(s.kind)) { file = s.file; break; }
            }
            if (file == null) return "Classe nao encontrada no indice: " + classe.trim();
            FileAnalysis fa = intelligence.analysisForFile(file);
            if (fa == null) return "Analise nao disponivel para o arquivo: " + file;

            StringBuilder sb = new StringBuilder("DEPENDENCIAS DE ").append(classe.trim())
                    .append(" (").append(file).append("):\n");
            appendSet(sb, "imports", fa.imports);
            appendSet(sb, "extends", fa.extendsTypes);
            appendSet(sb, "implements", fa.implementsTypes);
            sb.append("chamadas:\n");
            int count = 0;
            if (fa.calls != null) {
                Set<String> seen = new LinkedHashSet<String>();
                for (FileAnalysis.CallRef c : fa.calls) {
                    if (c == null || c.to == null) continue;
                    String line = "  " + c.from + " -> " + c.to + " (linha " + c.line + ")";
                    if (!seen.add(line)) continue;
                    sb.append(line).append('\n');
                    if (++count >= MAX_CALLS) break;
                }
            }
            if (count == 0) sb.append("  (nenhuma chamada registrada)\n");
            return sb.toString();
        } catch (Exception e) {
            return "Erro ao obter dependências da classe: " + e.getMessage();
        }
    }

    private static void appendSet(StringBuilder sb, String label, Set<String> values) {
        sb.append(label).append(": ");
        if (values == null || values.isEmpty()) {
            sb.append("(nenhum)\n");
        } else {
            sb.append(values).append('\n');
        }
    }
}
