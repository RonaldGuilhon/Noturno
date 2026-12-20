package com.noturno.ai.tools;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Component
public class TodoWriteTool implements AgentTool {

    private static volatile String lastTodos = "";

    @Override public String getName() { return "todo_write"; }

    @Override public java.util.List<String> getAliases() {
        return java.util.Arrays.asList("escrever_todos", "atualizar_tarefas", "write_todos");
    }

    @Override public String getDescription() {
        return "Registra/atualiza a lista de tarefas do agente em memoria e devolve a lista formatada.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("todos", ToolSupport.stringProp("Lista de tarefas em texto/markdown"));
        return ToolSupport.schema(props, "todos");
    }

    @Override public boolean requiresApproval() { return false; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String todos = ToolSupport.arg(arguments, "todos");
        if (todos == null) {
            return "Erro: 'todos' e obrigatorio.";
        }
        lastTodos = todos;

        int count = 0;
        for (String line : todos.split("\n", -1)) {
            if (!line.trim().isEmpty()) count++;
        }
        return "Lista de tarefas atualizada (" + count + " itens):\n" + todos;
    }

    /** Retorna a ultima lista de tarefas salva (ou "" se nenhuma). */
    public static String currentTodos() {
        return lastTodos == null ? "" : lastTodos;
    }
}
