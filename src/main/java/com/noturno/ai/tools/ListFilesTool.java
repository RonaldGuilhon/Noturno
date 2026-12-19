package com.noturno.ai.tools;

import com.noturno.model.WorkspaceItem;
import com.noturno.service.WorkspaceService;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Component
public class ListFilesTool implements AgentTool {

    private static final int MAX_ITEMS = 400;

    private final WorkspaceService workspaceService;

    public ListFilesTool(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    @Override public String getName() { return "listar_arquivos"; }

    @Override public String getDescription() {
        return "Lista todos os arquivos e diretorios do workspace. Use para descobrir onde estao os beans, DAOs e entidades.";
    }

    @Override public Map<String, Object> getSchema() {
        return ToolSupport.schema(new HashMap<String, Object>());
    }

    @Override public boolean requiresApproval() { return false; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        StringBuilder sb = new StringBuilder("ARQUIVOS DO WORKSPACE:\n");
        int count = 0;
        for (WorkspaceItem item : workspaceService.listWorkspace()) {
            if (count++ >= MAX_ITEMS) {
                sb.append("... [lista truncada]\n");
                break;
            }
            sb.append(item.getType()).append(": ").append(item.getPath()).append('\n');
        }
        return sb.toString();
    }
}
