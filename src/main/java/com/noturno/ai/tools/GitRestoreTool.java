package com.noturno.ai.tools;

import com.noturno.service.CommandService;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Restaura um arquivo do workspace para o estado do ultimo commit
 * ({@code git checkout -- <caminho>}) mediante autorizacao. Descarta alteracoes
 * locais nao commitadas do arquivo informado.
 */
@Component
public class GitRestoreTool implements AgentTool {

    private static final int TIMEOUT_SECONDS = 60;

    private final CommandService commandService;
    private final ToolApprovalService approval;

    public GitRestoreTool(CommandService commandService, ToolApprovalService approval) {
        this.commandService = commandService;
        this.approval = approval;
    }

    @Override public String getName() { return "git_restore_file"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("restaurar_arquivo", "git_checkout_arquivo");
    }

    @Override public String getDescription() {
        return "Restaura um arquivo do workspace para o estado do ultimo commit, descartando as alteracoes locais "
                + "nao commitadas (git checkout -- <caminho>). Acao destrutiva: exige autorizacao do usuario.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("caminho", ToolSupport.stringProp("Caminho do arquivo relativo ao workspace"));
        return ToolSupport.schema(props, "caminho");
    }

    @Override public boolean requiresApproval() { return true; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String path = ToolSupport.firstArg(arguments, "caminho", "path", "arquivo");
        if (path == null || path.trim().isEmpty()) return "Erro: 'caminho' e obrigatorio.";
        String file = path.trim().replace('\\', '/');
        if (file.startsWith("/") || file.matches("^[A-Za-z]:.*") || file.contains("..")) {
            return "Erro: caminho invalido (deve ser relativo ao workspace): " + file;
        }
        String command = "git checkout -- " + file;
        return CommandToolSupport.run(commandService, approval, this, command, null, TIMEOUT_SECONDS);
    }
}
