package com.noturno.ai.tools;

import com.noturno.service.CommandService;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Cria um commit Git no workspace mediante autorizacao. Por padrao commita os
 * arquivos ja rastreados e modificados ({@code git commit -a}); com 'todos=false'
 * commita apenas o que ja estiver na staging area.
 */
@Component
public class GitCommitTool implements AgentTool {

    private static final int TIMEOUT_SECONDS = 60;

    private final CommandService commandService;
    private final ToolApprovalService approval;

    public GitCommitTool(CommandService commandService, ToolApprovalService approval) {
        this.commandService = commandService;
        this.approval = approval;
    }

    @Override public String getName() { return "git_commit"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("commitar", "git_commitar");
    }

    @Override public String getDescription() {
        return "Cria um commit Git no repositorio do workspace com a mensagem informada em 'mensagem'. "
                + "Por padrao commita os arquivos rastreados e modificados; use 'todos=false' para commitar apenas o que estiver na staging area. "
                + "Exige autorizacao do usuario.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("mensagem", ToolSupport.stringProp("Mensagem do commit"));
        props.put("todos", ToolSupport.stringProp("'true' (padrao) para commitar todos os arquivos modificados rastreados"));
        return ToolSupport.schema(props, "mensagem");
    }

    @Override public boolean requiresApproval() { return true; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String message = ToolSupport.firstArg(arguments, "mensagem", "message", "msg");
        if (message == null || message.trim().isEmpty()) return "Erro: 'mensagem' e obrigatoria.";
        String msg = message.trim();
        if (msg.indexOf('"') >= 0 || msg.indexOf('\\') >= 0) {
            return "Erro: a mensagem nao pode conter aspas ou barras invertidas.";
        }
        String todosRaw = ToolSupport.firstArg(arguments, "todos", "all");
        boolean all = todosRaw == null || "true".equalsIgnoreCase(todosRaw.trim());
        String command = all ? "git commit -a -m \"" + msg + "\"" : "git commit -m \"" + msg + "\"";
        return CommandToolSupport.run(commandService, approval, this, command, null, TIMEOUT_SECONDS);
    }
}
