package com.noturno.ai.tools;

import com.noturno.service.CommandService;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Consulta o repositorio Git do workspace. Somente subcomandos de leitura sao
 * aceitos; operacoes que alteram o repositorio (commit, push, reset, clean,
 * checkout) ficam de fora para evitar mudancas nao autorizadas.
 */
@Component
public class GitTool implements AgentTool {

    private static final Set<String> ALLOWED_SUBCOMMANDS = new LinkedHashSet<String>(Arrays.asList(
            "status", "diff", "log", "branch", "show", "rev-parse", "ls-files", "blame"));

    private static final int TIMEOUT_SECONDS = 60;

    private final CommandService commandService;

    public GitTool(CommandService commandService) {
        this.commandService = commandService;
    }

    @Override public String getName() { return "git"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("git_status", "git_diff", "git_log");
    }

    @Override public String getDescription() {
        return "Executa um subcomando Git de leitura no workspace (status, diff, log, branch, show). "
                + "Operacoes que alteram o repositorio (commit, push, reset, clean, checkout) nao sao permitidas.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("subcomando", ToolSupport.stringProp(
                "Subcomando git com argumentos, ex.: \"status --short\", \"diff --stat\", \"log --oneline -n 20\""));
        return ToolSupport.schema(props, "subcomando");
    }

    @Override public boolean requiresApproval() { return false; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String sub = ToolSupport.firstArg(arguments, "subcomando", "subcommand", "comando", "args");
        if (sub == null || sub.trim().isEmpty()) {
            return "Erro: 'subcomando' e obrigatorio (ex.: \"status --short\").";
        }
        String trimmed = sub.trim();
        String first = trimmed.split("\\s+")[0].toLowerCase(Locale.ROOT);
        if (!ALLOWED_SUBCOMMANDS.contains(first)) {
            return "Subcomando git nao permitido: '" + first + "'. Permitidos: " + ALLOWED_SUBCOMMANDS;
        }
        return CommandToolSupport.run(commandService, null, this, "git " + trimmed, null, TIMEOUT_SECONDS);
    }
}
