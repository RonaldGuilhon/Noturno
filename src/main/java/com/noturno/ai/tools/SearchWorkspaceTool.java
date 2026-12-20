package com.noturno.ai.tools;

import com.noturno.model.WorkspaceItem;
import com.noturno.service.WorkspaceService;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Component
public class SearchWorkspaceTool implements AgentTool {

    private static final int MAX_SEARCH_RESULTS = 30;

    private final WorkspaceService workspaceService;

    public SearchWorkspaceTool(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    @Override public String getName() { return "grep_search"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("buscar_no_workspace", "search_files", "grep");
    }

    @Override public String getDescription() {
        return "Busca um termo em todos os arquivos do workspace e retorna caminho, numero da linha e trecho encontrado. "
                + "Use para localizar usos de classes, metodos, textos ou configuracoes pelo projeto. "
                + "Informe em 'term' o texto ou expressao a procurar.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("term", ToolSupport.stringProp(
                "Texto, nome de classe, metodo ou expressao a procurar em todos os arquivos do workspace"));
        return ToolSupport.schema(props, "term");
    }

    @Override public boolean requiresApproval() { return false; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String term = ToolSupport.arg(arguments, "term");
        if (term == null || term.trim().isEmpty()) return "Erro: 'term' e obrigatorio.";

        String lowerTerm = term.trim().toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        sb.append("OCORRENCIAS DE '").append(term.trim()).append("':\n");
        int found = 0;
        for (WorkspaceItem item : workspaceService.listWorkspace()) {
            if (!"file".equals(item.getType())) continue;
            String path = item.getPath();
            String lower = path.toLowerCase(Locale.ROOT);
            if (lower.contains("/.") || lower.endsWith(".class") || lower.endsWith(".jar")
                    || lower.endsWith(".png") || lower.endsWith(".jpg")) continue;
            String c;
            try {
                c = workspaceService.readFile(path);
            } catch (Exception ignored) {
                continue;
            }
            if (c == null || c.length() > 300000) continue;
            String[] lines = c.split("\\r?\\n");
            for (int i = 0; i < lines.length; i++) {
                if (lines[i].toLowerCase(Locale.ROOT).contains(lowerTerm)) {
                    String snippet = lines[i].trim();
                    if (snippet.length() > 240) snippet = snippet.substring(0, 240) + "...";
                    sb.append(path).append(':').append(i + 1).append(": ").append(snippet).append('\n');
                    if (++found >= MAX_SEARCH_RESULTS) {
                        sb.append("... [resultados limitados a ").append(MAX_SEARCH_RESULTS).append("]\n");
                        return sb.toString();
                    }
                }
            }
        }
        if (found == 0) sb.append("Nenhuma ocorrencia encontrada.\n");
        return sb.toString();
    }
}
