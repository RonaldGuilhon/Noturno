package com.noturno.ai.tools;

import com.noturno.service.WorkspaceService;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Component
public class OpenEditorTool implements AgentTool {

    private final WorkspaceService workspaceService;

    public OpenEditorTool(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    @Override public String getName() { return "abrir_no_editor"; }

    @Override public String getDescription() {
        return "Abre um arquivo do workspace no editor da IDE para o usuario ver.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("path", ToolSupport.stringProp("Caminho do arquivo relativo ao workspace"));
        return ToolSupport.schema(props, "path");
    }

    @Override public boolean requiresApproval() { return false; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String path = ToolSupport.arg(arguments, "path");
        if (path == null || path.trim().isEmpty()) return "Erro: 'path' e obrigatorio.";
        workspaceService.readFile(path); // valida existencia dentro do workspace
        context.notifyPath("open:" + path);
        return "Arquivo '" + path + "' aberto no editor.";
    }
}
