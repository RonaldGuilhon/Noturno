package com.noturno.ai.tools;

import com.noturno.service.ChangeProposalService;
import com.noturno.service.WorkspaceService;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class TrashItemTool implements AgentTool {

    private final WorkspaceService workspaceService;
    private final ToolApprovalService approval;

    public TrashItemTool(WorkspaceService workspaceService, ToolApprovalService approval) {
        this.workspaceService = workspaceService;
        this.approval = approval;
    }

    @Override public String getName() { return "delete_file"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("mover_para_lixeira", "excluir_arquivo", "remove_file");
    }

    @Override public String getDescription() {
        return "Move um arquivo ou pasta do workspace para a lixeira do Noturno, de forma recuperavel. "
                + "Use para remover itens quando nao forem mais necessarios. "
                + "Informe em 'path' o caminho relativo ao workspace do item a remover.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("path", ToolSupport.stringProp("Caminho do arquivo/pasta relativo ao workspace"));
        return ToolSupport.schema(props, "path");
    }

    @Override public boolean requiresApproval() { return true; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String path = ToolSupport.arg(arguments, "path");
        if (path == null || path.trim().isEmpty()) return "Erro: 'path' e obrigatorio.";
        if (approval != null && approval.isApprovalRequired(this)) {
            return approval.proposeOperation(ChangeProposalService.OP_DELETE, path, null, getName(), context);
        }
        workspaceService.removeFromWorkspace(path);
        context.notifyPath(path);
        return "Item '" + path + "' movido para a lixeira.";
    }
}
