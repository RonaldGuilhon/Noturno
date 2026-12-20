package com.noturno.ai.tools;

import com.noturno.service.WorkspaceService;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class OpenEditorTool implements AgentTool {

    private static final int MAX_FILE_CHARS = 20000;

    private final WorkspaceService workspaceService;

    public OpenEditorTool(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    @Override public String getName() { return "open_file"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("abrir_no_editor", "abrir_editor");
    }

    @Override public String getDescription() {
        return "Abre um arquivo do workspace no editor da IDE para o usuario visualizar E retorna "
                + "o conteudo real do arquivo. Use quando quiser mostrar um arquivo ao usuario ou "
                + "destacar um arquivo especifico. O conteudo retornado e a fonte real: reproduza-o "
                + "exatamente e nunca invente o conteudo. Informe em 'path' o caminho relativo ao workspace.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("path", ToolSupport.stringProp("Caminho do arquivo relativo ao workspace"));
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
        context.notifyPath("open:" + resolved.path);

        // Retorna o conteudo real: sem isso o modelo tende a "achar" que leu o arquivo e inventa-lo.
        String content;
        try {
            content = workspaceService.readFile(resolved.path);
        } catch (Exception e) {
            content = null;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Arquivo '").append(resolved.path).append("' aberto no editor.");
        if (content == null) {
            sb.append("\nERRO: o arquivo foi localizado, mas seu conteudo nao pode ser lido.");
            return sb.toString();
        }
        String shown = content.length() > MAX_FILE_CHARS
                ? content.substring(0, MAX_FILE_CHARS) + "\n... [conteudo truncado]"
                : content;
        sb.append("\n\nCONTEUDO REAL DO ARQUIVO (use exatamente este texto, nao invente):\n```\n");
        sb.append(shown);
        if (!shown.endsWith("\n")) sb.append('\n');
        sb.append("```");
        return sb.toString();
    }
}
