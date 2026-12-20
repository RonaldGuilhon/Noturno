package com.noturno.ai.tools;

import com.noturno.service.WorkspaceService;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class ReadFileTool implements AgentTool {

    private static final int MAX_FILE_CHARS = 20000;

    private final WorkspaceService workspaceService;

    public ReadFileTool(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    @Override public String getName() { return "ler_arquivo"; }

    @Override public String getDescription() {
        return "Le o conteudo de um arquivo do workspace. Use para inspecionar Managed Beans, classes Java, XHTML, XML e configuracoes.";
    }

    @Override public Map<String, Object> getSchema() {
        java.util.Map<String, Object> props = new java.util.HashMap<String, Object>();
        props.put("path", ToolSupport.stringProp(
                "Caminho do arquivo relativo ao workspace (ex.: src/java/com/empresa/beans/MBFornecedores.java)"));
        return ToolSupport.schema(props, "path");
    }

    @Override public boolean requiresApproval() { return false; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String requested = ToolSupport.arg(arguments, "path");
        if (requested == null || requested.trim().isEmpty()) return "Erro: 'path' e obrigatorio.";
        // Tolera nome sem pasta: 'login.xhtml' -> 'WebContent/login.xhtml' quando unico.
        ToolSupport.FileResolution resolved =
                ToolSupport.resolveExistingFile(workspaceService, requested);
        if (resolved.path == null) return resolved.error;
        String c = workspaceService.readFile(resolved.path);
        if (c.length() > MAX_FILE_CHARS) {
            c = c.substring(0, MAX_FILE_CHARS) + "\n... [conteudo truncado, total " + c.length() + " chars]";
        }
        return "CONTEUDO DO ARQUIVO " + resolved.path + ":\n```\n" + c + "\n```";
    }
}
