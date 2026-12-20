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
public class MoveFileTool implements AgentTool {

    private final WorkspaceService workspaceService;
    private final ToolApprovalService approval;

    public MoveFileTool(WorkspaceService workspaceService, ToolApprovalService approval) {
        this.workspaceService = workspaceService;
        this.approval = approval;
    }

    @Override public String getName() { return "move_file"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("mover_arquivo", "mover_item", "move");
    }

    @Override public String getDescription() {
        return "Move um arquivo/pasta para outro caminho dentro do workspace. "
                + "Exige autorizacao do usuario.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("source", ToolSupport.stringProp("Caminho atual do arquivo/pasta, relativo ao workspace"));
        props.put("destination", ToolSupport.stringProp("Novo caminho de destino, relativo ao workspace"));
        return ToolSupport.schema(props, "source", "destination");
    }

    @Override public boolean requiresApproval() { return true; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String source = ToolSupport.firstArg(arguments, "source", "origem");
        String destination = ToolSupport.firstArg(arguments, "destination", "destino");
        if (source == null || destination == null) {
            return "Erro: 'source' e 'destination' sao obrigatorios.";
        }
        if (approval != null && approval.isApprovalRequired(this)) {
            return approval.proposeOperation(ChangeProposalService.OP_RENAME, source, destination, getName(), context);
        }
        RenameRequest request = new RenameRequest();
        request.setOldPath(source);
        request.setNewPath(destination);
        workspaceService.renameFile(request);
        context.notifyPath(destination);
        return "Movido '" + source + "' -> '" + destination + "'.";
    }
}
