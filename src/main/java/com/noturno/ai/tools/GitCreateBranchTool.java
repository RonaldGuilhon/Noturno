package com.noturno.ai.tools;

import com.noturno.service.CommandService;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Cria uma branch Git no workspace mediante autorizacao. Por padrao tambem faz
 * checkout da nova branch ({@code git checkout -b}); com 'checkout=false' apenas
 * cria a branch ({@code git branch}).
 */
@Component
public class GitCreateBranchTool implements AgentTool {

    private static final int TIMEOUT_SECONDS = 60;

    private final CommandService commandService;
    private final ToolApprovalService approval;

    public GitCreateBranchTool(CommandService commandService, ToolApprovalService approval) {
        this.commandService = commandService;
        this.approval = approval;
    }

    @Override public String getName() { return "git_create_branch"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("criar_branch", "git_branch");
    }

    @Override public String getDescription() {
        return "Cria uma branch Git no repositorio do workspace com o nome informado em 'nome'. "
                + "Por padrao tambem faz checkout (entra na nova branch); use 'checkout=false' para apenas cria-la. "
                + "Exige autorizacao do usuario.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("nome", ToolSupport.stringProp("Nome da branch, ex.: feature/login"));
        props.put("checkout", ToolSupport.stringProp("'true' (padrao) para tambem entrar na nova branch"));
        return ToolSupport.schema(props, "nome");
    }

    @Override public boolean requiresApproval() { return true; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String name = ToolSupport.firstArg(arguments, "nome", "name", "branch");
        if (name == null || name.trim().isEmpty()) return "Erro: 'nome' e obrigatorio.";
        String branch = name.trim();
        if (!branch.matches("[A-Za-z0-9_.\\-/]+")) {
            return "Erro: nome de branch invalido: " + branch;
        }
        String checkoutRaw = ToolSupport.firstArg(arguments, "checkout");
        boolean checkout = checkoutRaw == null || "true".equalsIgnoreCase(checkoutRaw.trim());
        String command = checkout ? "git checkout -b " + branch : "git branch " + branch;
        return CommandToolSupport.run(commandService, approval, this, command, null, TIMEOUT_SECONDS);
    }
}
