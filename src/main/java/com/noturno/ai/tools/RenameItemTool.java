package com.noturno.ai.tools;

import com.noturno.model.RenameRequest;
import com.noturno.service.ChangeProposalService;
import com.noturno.service.WorkspaceService;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class RenameItemTool implements AgentTool {

    private final WorkspaceService workspaceService;
    private final ToolApprovalService approval;

    public RenameItemTool(WorkspaceService workspaceService, ToolApprovalService approval) {
        this.workspaceService = workspaceService;
        this.approval = approval;
    }

    @Override public String getName() { return "rename_file"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("renomear_item", "renomear_arquivo", "rename");
    }

    @Override public String getDescription() {
        return "Renomeia ou move um arquivo ou pasta dentro do workspace. "
                + "Use quando precisar mudar o nome ou o caminho de um item existente. "
                + "Informe o caminho atual em 'oldPath' e o novo nome/caminho em 'newPath'.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("oldPath", ToolSupport.stringProp("Caminho atual"));
        props.put("newPath", ToolSupport.stringProp("Novo caminho/nome dentro do workspace"));
        return ToolSupport.schema(props, "oldPath", "newPath");
    }

    @Override public boolean requiresApproval() { return true; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String oldPath = ToolSupport.firstArg(arguments, "oldPath", "path");
        String newPath = ToolSupport.firstArg(arguments, "newPath", "novoPath");
        if (oldPath == null || newPath == null) {
            return "Erro: 'oldPath' e 'newPath' sao obrigatorios.";
        }
        if (approval != null && approval.isApprovalRequired(this)) {
            return approval.proposeOperation(ChangeProposalService.OP_RENAME, oldPath, newPath, getName(), context);
        }
        RenameRequest rename = new RenameRequest();
        rename.setOldPath(oldPath);
        rename.setNewPath(newPath);
        workspaceService.renameFile(rename);
        context.notifyPath(oldPath);
        context.notifyPath(newPath);
        return "Renomeado: '" + oldPath + "' -> '" + newPath + "'.";
    }
}
