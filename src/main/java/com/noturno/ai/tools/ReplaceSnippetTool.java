package com.noturno.ai.tools;

import com.noturno.model.FileRequest;
import com.noturno.service.WorkspaceService;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Component
public class ReplaceSnippetTool implements AgentTool {

    private static final int MAX_WRITE_CHARS = 300000;

    private final WorkspaceService workspaceService;
    private final ToolApprovalService approval;

    public ReplaceSnippetTool(WorkspaceService workspaceService, ToolApprovalService approval) {
        this.workspaceService = workspaceService;
        this.approval = approval;
    }

    @Override public String getName() { return "substituir_trecho"; }

    @Override public String getDescription() {
        return "Substitui um trecho especifico de codigo dentro de um arquivo, sem precisar reescrever o arquivo todo.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("path", ToolSupport.stringProp("Caminho do arquivo relativo ao workspace"));
        props.put("antigo", ToolSupport.stringProp("Trecho exato a ser substituido (inclua espacos e quebras de linha)"));
        props.put("novo", ToolSupport.stringProp("Novo trecho que substituira o antigo"));
        return ToolSupport.schema(props, "path", "antigo", "novo");
    }

    @Override public boolean requiresApproval() { return true; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String path = ToolSupport.arg(arguments, "path");
        String oldText = ToolSupport.firstArg(arguments, "antigo", "busca", "oldText");
        String newText = ToolSupport.firstArg(arguments, "novo", "novoTexto", "newText");
        if (path == null || oldText == null || newText == null) {
            return "Erro: 'path', 'antigo' e 'novo' sao obrigatorios.";
        }
        String current = workspaceService.readFile(path);
        if (!current.contains(oldText)) {
            return "Trecho nao encontrado em '" + path + "'. Use ler_arquivo para ver o conteudo atual.";
        }
        String updated = current.replace(oldText, newText);
        if (updated.length() > MAX_WRITE_CHARS) {
            return "Erro: arquivo resultante muito grande. Limite: " + MAX_WRITE_CHARS + " chars.";
        }
        if (approval != null && approval.isApprovalRequired(this)) {
            return approval.propose(path, updated, getName(), context);
        }
        FileRequest request = new FileRequest();
        request.setPath(path);
        request.setContent(updated);
        workspaceService.writeFile(request);
        context.notifyPath(path);
        return "Trecho substituido em '" + path + "' (" + current.length() + " -> " + updated.length() + " chars).";
    }
}
