package com.noturno.ai.tools;

import com.noturno.model.ExecRequest;
import com.noturno.service.CommandService;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Compila o projeto via Maven e extrai apenas as linhas de erro relevantes
 * (linhas "[ERROR]" e "arquivo.java:[linha,coluna] mensagem"), para que o modelo
 * interprete as falhas de compilacao sem precisar ler toda a saida do Maven.
 */
@Component
public class ReadBuildErrorsTool implements AgentTool {

    private static final int TIMEOUT_SECONDS = 600;
    private static final int MAX_LINES = 120;

    private final CommandService commandService;
    private final ToolApprovalService approval;

    public ReadBuildErrorsTool(CommandService commandService, ToolApprovalService approval) {
        this.commandService = commandService;
        this.approval = approval;
    }

    @Override public String getName() { return "read_lints"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("read_build_errors", "ler_erros_build", "erros_compilacao", "diagnostics");
    }

    @Override public String getDescription() {
        return "Retorna os diagnostics do ultimo build: compila o projeto (mvn test-compile) e devolve somente "
                + "os erros de compilacao e lint em formato 'Arquivo.java:[linha,coluna] mensagem', sem a saida completa do Maven. "
                + "Exige autorizacao do usuario.";
    }

    @Override public Map<String, Object> getSchema() {
        return ToolSupport.schema(new HashMap<String, Object>(), new String[0]);
    }

    @Override public boolean requiresApproval() { return true; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        if (commandService == null) return "Erro: execucao de comandos indisponivel.";
        if (approval != null && approval.isApprovalRequired(this)) {
            return "ACAO REQUER APROVACAO DO USUARIO: nada foi executado. "
                    + "O modo de aprovacao obrigatoria esta ativo; peca ao usuario para liberar.";
        }
        String command = "mvn -B -q -DskipTests test-compile";
        ExecRequest request = new ExecRequest();
        request.setCommand(command);
        request.setTimeoutSeconds(Integer.valueOf(TIMEOUT_SECONDS));
        try {
            CommandService.ExecResult result = commandService.execute(request);
            String output = result.getOutput() == null ? "" : result.getOutput();
            List<String> errorLines = extractErrors(output);
            StringBuilder sb = new StringBuilder();
            sb.append("exit code: ").append(result.getExitCode()).append('\n');
            if (result.getExitCode() == 0 && errorLines.isEmpty()) {
                return sb.append("Compilacao OK: nenhum erro.").toString();
            }
            if (errorLines.isEmpty()) {
                sb.append("Compilacao falhou (exit ").append(result.getExitCode())
                        .append(") sem linhas de erro reconhecidas. Saida bruta:\n").append(truncate(output));
                return sb.toString();
            }
            sb.append("ERROS DE COMPILACAO:\n");
            for (String line : errorLines) sb.append(line).append('\n');
            return sb.toString();
        } catch (ResponseStatusException e) {
            return "COMANDO BLOQUEADO pela politica de seguranca: " + e.getReason();
        } catch (Exception e) {
            return "Erro ao compilar o projeto: " + e.getMessage();
        }
    }

    /** Extrai linhas de erro do Maven/compilador, removendo ruido. */
    private List<String> extractErrors(String output) {
        List<String> out = new ArrayList<String>();
        if (output == null) return out;
        String[] lines = output.split("\\r?\\n");
        for (String line : lines) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            boolean isError = t.startsWith("[ERROR]")
                    || t.matches("^.*\\.java:\\[\\d+[,:]\\d+\\].*")
                    || t.matches("^.*\\.java:\\[\\d+\\].*");
            if (!isError) continue;
            if (t.startsWith("[ERROR]") && t.length() > 8) t = t.substring(7).trim();
            out.add(t);
            if (out.size() >= MAX_LINES) {
                out.add("... (mais erros truncados)");
                break;
            }
        }
        return out;
    }

    private static String truncate(String s) {
        if (s == null) return "";
        return s.length() <= 4000 ? s : s.substring(0, 4000) + "\n... [truncado]";
    }
}
