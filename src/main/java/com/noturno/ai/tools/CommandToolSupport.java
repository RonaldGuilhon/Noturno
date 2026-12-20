package com.noturno.ai.tools;

import com.noturno.model.ExecRequest;
import com.noturno.service.CommandService;
import org.springframework.web.server.ResponseStatusException;

/**
 * Executa comandos no terminal controlado ({@link CommandService}) e formata o
 * resultado para o modelo. Tambem respeita o modo de aprovacao obrigatoria.
 */
final class CommandToolSupport {

    private CommandToolSupport() {}

    static String run(CommandService commandService, ToolApprovalService approval, AgentTool tool,
                      String command, String cwd, int timeoutSeconds) {
        if (commandService == null) return "Erro: execucao de comandos indisponivel.";
        if (approval != null && approval.isApprovalRequired(tool)) {
            return "ACAO REQUER APROVACAO DO USUARIO: nada foi executado. "
                    + "O modo de aprovacao obrigatoria esta ativo; peca ao usuario para liberar a execucao.";
        }
        ExecRequest request = new ExecRequest();
        request.setCommand(command);
        if (cwd != null && !cwd.trim().isEmpty()) request.setCwd(cwd.trim());
        request.setTimeoutSeconds(Integer.valueOf(timeoutSeconds));
        try {
            CommandService.ExecResult result = commandService.execute(request);
            StringBuilder sb = new StringBuilder();
            sb.append("COMANDO: ").append(command).append('\n');
            sb.append("exit code: ").append(result.getExitCode()).append('\n');
            String output = result.getOutput();
            sb.append(output == null || output.trim().isEmpty() ? "(sem saida)" : output.trim());
            return sb.toString();
        } catch (ResponseStatusException e) {
            return "COMANDO BLOQUEADO pela politica de seguranca: " + e.getReason()
                    + "\nComando: " + command;
        } catch (Exception e) {
            return "Erro ao executar '" + command + "': " + e.getMessage();
        }
    }

    static int parseInt(String value, int fallback) {
        if (value == null || value.trim().isEmpty()) return fallback;
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
