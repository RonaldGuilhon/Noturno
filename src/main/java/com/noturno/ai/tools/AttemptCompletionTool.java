package com.noturno.ai.tools;

import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class AttemptCompletionTool implements AgentTool {

    @Override public String getName() { return "attempt_completion"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("concluir_tarefa", "finalizar_tarefa", "task_done");
    }

    @Override public String getDescription() {
        return "Sinaliza que a tarefa foi concluida, apresentando a mensagem final ao usuario.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("result", ToolSupport.stringProp("Mensagem final para o usuario"));
        props.put("command", ToolSupport.stringProp("Opcional. Comando de demonstracao (pode ser ignorado)"));
        return ToolSupport.schema(props, "result");
    }

    @Override public boolean requiresApproval() { return false; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String result = ToolSupport.firstArg(arguments, "result", "resultado", "mensagem");
        if (result == null) {
            return "Erro: 'result' e obrigatorio.";
        }
        return "TAREFA CONCLUIDA:\n" + result;
    }
}
