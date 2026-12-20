package com.noturno.ai.tools;

import com.noturno.intelligence.ProjectIntelligenceService;
import com.noturno.intelligence.model.CodeSymbol;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Mostra a estrutura (campos, construtores e métodos) de uma classe do projeto,
 * a partir do índice JavaParser.
 */
@Component
public class GetClassStructureTool implements AgentTool {

    private final ProjectIntelligenceService intelligence;

    public GetClassStructureTool(ProjectIntelligenceService intelligence) {
        this.intelligence = intelligence;
    }

    @Override public String getName() { return "get_class_structure"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("estrutura_classe", "membros_classe");
    }

    @Override public String getDescription() {
        return "Lista a estrutura de uma classe do projeto (campos, construtores e metodos) com arquivo e "
                + "linha. Informe a classe pelo nome ou pelo caminho do arquivo. Use para entender a "
                + "composicao de um tipo.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("classe", ToolSupport.stringProp("Nome da classe, ex.: CommandService"));
        props.put("arquivo", ToolSupport.stringProp("Caminho do arquivo (alternativa ao nome da classe)"));
        return ToolSupport.schema(props, new String[0]);
    }

    @Override public boolean requiresApproval() { return false; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        if (intelligence == null) return "Erro: indice do projeto indisponivel.";
        String arquivo = ToolSupport.firstArg(arguments, "arquivo", "file", "path");
        String classe = ToolSupport.firstArg(arguments, "classe", "class", "symbol");
        if ((arquivo == null || arquivo.trim().isEmpty()) && (classe == null || classe.trim().isEmpty())) {
            return "Erro: informe 'classe' ou 'arquivo'.";
        }
        try {
            if (intelligence.loadIndex() == null) intelligence.scan(false);
            String file = arquivo;
            if (file == null || file.trim().isEmpty()) {
                CodeSymbol type = findType(classe.trim());
                if (type == null) return "Classe nao encontrada no indice: " + classe.trim();
                file = type.file;
            }
            List<CodeSymbol> symbols = new ArrayList<CodeSymbol>(intelligence.symbolsForFile(file.trim()));
            if (symbols.isEmpty()) return "Nenhum simbolo indexado para o arquivo '" + file.trim() + "'.";
            Collections.sort(symbols, new Comparator<CodeSymbol>() {
                @Override public int compare(CodeSymbol a, CodeSymbol b) { return a.startLine - b.startLine; }
            });
            StringBuilder sb = new StringBuilder("ESTRUTURA DE ").append(file.trim()).append(":\n");
            for (CodeSymbol s : symbols) sb.append(ToolSupport.formatSymbol(s)).append('\n');
            return sb.toString();
        } catch (Exception e) {
            return "Erro ao obter a estrutura da classe: " + e.getMessage();
        }
    }

    private CodeSymbol findType(String className) {
        for (CodeSymbol s : intelligence.findSymbols(className, 50)) {
            if ("type".equals(s.kind) && s.name != null && s.name.equalsIgnoreCase(className)) return s;
        }
        for (CodeSymbol s : intelligence.findSymbols(className, 50)) {
            if ("type".equals(s.kind)) return s;
        }
        return null;
    }
}
