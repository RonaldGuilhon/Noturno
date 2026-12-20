package com.noturno.ai.tools;

import com.noturno.service.CommandService;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Permite ao agente executar comandos de terminal permitidos (mvn, git, java,
 * node, python, ls, cat...) dentro do workspace, reaproveitando a politica de
 * seguranca do {@link CommandService} (allowlist + bloqueio de encadeamento).
 */
@Component
public class ExecuteCommandTool implements AgentTool {

    private static final int DEFAULT_TIMEOUT_SECONDS = 60;
    private static final int MAX_TIMEOUT_SECONDS = 600;

    private final CommandService commandService;
    private final ToolApprovalService approval;

    public ExecuteCommandTool(CommandService commandService, ToolApprovalService approval) {
        this.commandService = commandService;
        this.approval = approval;
    }

    @Override public String getName() { return "run_command"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("executar_comando", "rodar_comando", "terminal");
    }

    @Override public String getDescription() {
        return "Executa um unico comando de terminal permitido (mvn, git, java, node, python, ls, cat...) "
                + "dentro do workspace e retorna a saida e o codigo de saida (0 = sucesso). "
                + "Comandos destrutivos e encadeamento com operadores de shell sao bloqueados pela politica de seguranca; "
                + "use 'command' para o comando, 'cwd' para o diretorio e 'timeout' (padrao 60s, maximo 600s).";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("command", ToolSupport.stringProp("Comando unico a executar (sem operadores de shell como ; | & > )"));
        props.put("cwd", ToolSupport.stringProp("Diretorio de trabalho relativo ao workspace (opcional)"));
        props.put("timeout", ToolSupport.stringProp("Tempo maximo em segundos (padrao 60, maximo 600)"));
        return ToolSupport.schema(props, "command");
    }

    @Override public boolean requiresApproval() { return true; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String command = ToolSupport.firstArg(arguments, "command", "comando");
        if (command == null || command.trim().isEmpty()) return "Erro: 'command' e obrigatorio.";
        int timeout = CommandToolSupport.parseInt(
                ToolSupport.firstArg(arguments, "timeout", "timeoutSeconds"), DEFAULT_TIMEOUT_SECONDS);
        timeout = Math.max(1, Math.min(timeout, MAX_TIMEOUT_SECONDS));
        String cwd = ToolSupport.firstArg(arguments, "cwd", "diretorio");
        return CommandToolSupport.run(commandService, approval, this, command.trim(), cwd, timeout);
    }
}
