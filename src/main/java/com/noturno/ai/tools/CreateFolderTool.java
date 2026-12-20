package com.noturno.ai.tools;

import com.noturno.service.ChangeProposalService;
import com.noturno.service.WorkspaceService;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class CreateFolderTool implements AgentTool {

    private final WorkspaceService workspaceService;
    private final ToolApprovalService approval;

    public CreateFolderTool(WorkspaceService workspaceService, ToolApprovalService approval) {
        this.workspaceService = workspaceService;
        this.approval = approval;
    }

    @Override public String getName() { return "create_dir"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("criar_pasta", "create_folder", "mkdir");
    }

    @Override public String getDescription() {
        return "Cria uma pasta (e todas as pastas-pai necessarias) dentro do workspace. "
                + "Use quando precisar de um novo diretorio antes de gravar arquivos nele. "
                + "Informe em 'path' o caminho da pasta relativo ao workspace.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("path", ToolSupport.stringProp("Caminho da pasta relativo ao workspace"));
        return ToolSupport.schema(props, "path");
    }

    @Override public boolean requiresApproval() { return true; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String path = ToolSupport.arg(arguments, "path");
        if (path == null || path.trim().isEmpty()) return "Erro: 'path' e obrigatorio.";
        if (approval != null && approval.isApprovalRequired(this)) {
            return approval.proposeOperation(ChangeProposalService.OP_MKDIR, path, null, getName(), context);
        }
        workspaceService.createDirectory(path);
        context.notifyPath(path);
        return "Pasta '" + path + "' criada.";
    }
}
