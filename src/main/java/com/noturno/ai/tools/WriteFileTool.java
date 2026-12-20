package com.noturno.ai.tools;

import com.noturno.model.FileRequest;
import com.noturno.service.WorkspaceService;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class WriteFileTool implements AgentTool {

    private static final int MAX_WRITE_CHARS = 300000;

    private final WorkspaceService workspaceService;
    private final ToolApprovalService approval;

    public WriteFileTool(WorkspaceService workspaceService, ToolApprovalService approval) {
        this.workspaceService = workspaceService;
        this.approval = approval;
    }

    @Override public String getName() { return "write_to_file"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("criar_arquivo", "editar_arquivo", "escrever_arquivo", "create_file");
    }

    @Override public String getDescription() {
        return "Cria ou substitui um arquivo no workspace com o conteudo informado, criando pastas-pai automaticamente. "
                + "Use para gravar arquivos novos ou reescrever o conteudo completo de um existente. "
                + "Para edicoes pontuais, prefira substituir apenas o trecho com a ferramenta de replace.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("path", ToolSupport.stringProp("Caminho do arquivo relativo ao workspace"));
        props.put("content", ToolSupport.stringProp("Conteudo completo do arquivo"));
        return ToolSupport.schema(props, "path", "content");
    }

    @Override public boolean requiresApproval() { return true; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String path = ToolSupport.arg(arguments, "path");
        String content = ToolSupport.arg(arguments, "content");
        if (path == null || path.trim().isEmpty()) return "Erro: 'path' e obrigatorio.";
        if (content == null) content = "";
        if (content.length() > MAX_WRITE_CHARS) {
            return "Erro: conteudo muito grande (" + content.length() + " chars). Limite: " + MAX_WRITE_CHARS + ".";
        }
        if (approval != null && approval.isApprovalRequired(this)) {
            return approval.propose(path, content, getName(), context);
        }
        FileRequest request = new FileRequest();
        request.setPath(path);
        request.setContent(content);
        workspaceService.writeFile(request);
        context.notifyPath(path);
        return "Arquivo '" + path + "' criado/atualizado com " + content.length() + " chars.";
    }
}
