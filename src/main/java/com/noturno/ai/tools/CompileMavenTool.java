package com.noturno.ai.tools;

import com.noturno.service.CommandService;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Compila o projeto via Maven (compile/package), reportando erros com saida curta. */
@Component
public class CompileMavenTool implements AgentTool {

    private static final int TIMEOUT_SECONDS = 600;
    private static final List<String> ALLOWED_GOALS =
            Arrays.asList("compile", "package", "test-compile");

    private final CommandService commandService;
    private final ToolApprovalService approval;

    public CompileMavenTool(CommandService commandService, ToolApprovalService approval) {
        this.commandService = commandService;
        this.approval = approval;
    }

    @Override public String getName() { return "compile_maven"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("compilar_maven", "compilar", "build_maven");
    }

    @Override public String getDescription() {
        return "Compila o projeto com Maven. O parametro 'goal' aceita compile (padrao), package ou test-compile. "
                + "Retorna a saida curta e o codigo de saida (0 = sucesso); em caso de erro de compilacao, a saida mostra o problema.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("goal", ToolSupport.stringProp("Objetivo Maven: compile (padrao), package ou test-compile"));
        return ToolSupport.schema(props, new String[0]);
    }

    @Override public boolean requiresApproval() { return true; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String goal = ToolSupport.firstArg(arguments, "goal", "objetivo");
        String normalized = (goal == null || goal.trim().isEmpty()) ? "compile" : goal.trim().toLowerCase();
        if (!ALLOWED_GOALS.contains(normalized)) {
            return "Erro: goal invalido '" + normalized + "'. Use um de: " + ALLOWED_GOALS;
        }
        String command = "mvn -B -q -DskipTests " + normalized;
        return CommandToolSupport.run(commandService, approval, this, command, null, TIMEOUT_SECONDS);
    }
}
