package com.noturno.ai.tools;

import com.noturno.service.CommandService;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Executa os testes do projeto via Maven. Usa {@code -q} para manter a saida
 * curta (o resultado autoritativo e o codigo de saida: 0 = todos passaram).
 */
@Component
public class RunTestsTool implements AgentTool {

    private static final int TIMEOUT_SECONDS = 600;

    private final CommandService commandService;
    private final ToolApprovalService approval;

    public RunTestsTool(CommandService commandService, ToolApprovalService approval) {
        this.commandService = commandService;
        this.approval = approval;
    }

    @Override public String getName() { return "rodar_testes"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("executar_testes", "rodar_testes_maven", "run_single_test", "rodar_teste_unico");
    }

    @Override public String getDescription() {
        return "Executa os testes do projeto com Maven (mvn test). Informe 'test_class' para rodar "
                + "uma unica classe e 'test_method' para rodar um metodo especifico. "
                + "Sucesso = exit code 0; na falha, a saida mostra o erro.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("test_class", ToolSupport.stringProp(
                "Classe de teste especifica (opcional), ex.: OllamaServiceTest"));
        props.put("test_method", ToolSupport.stringProp(
                "Metodo de teste especifico dentro da classe (opcional), ex.: deveCriarArquivo"));
        return ToolSupport.schema(props, new String[0]);
    }

    @Override public boolean requiresApproval() { return true; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String testClass = ToolSupport.firstArg(arguments, "test_class", "classe", "classeTeste");
        String testMethod = ToolSupport.firstArg(arguments, "test_method", "metodo", "method");
        String command = "mvn -B -q test";
        if (testClass != null && !testClass.trim().isEmpty()) {
            String cls = testClass.trim();
            if (!cls.matches("[A-Za-z0-9_.$]+")) {
                return "Erro: nome de classe de teste invalido: " + cls;
            }
            String selector = cls;
            if (testMethod != null && !testMethod.trim().isEmpty()) {
                String method = testMethod.trim();
                if (!method.matches("[A-Za-z0-9_]+")) {
                    return "Erro: nome de metodo de teste invalido: " + method;
                }
                selector = cls + "#" + method;
            }
            command = "mvn -B -q -Dtest=" + selector + " test";
        } else if (testMethod != null && !testMethod.trim().isEmpty()) {
            return "Erro: informe 'test_class' para usar 'test_method'.";
        }
        return CommandToolSupport.run(commandService, approval, this, command, null, TIMEOUT_SECONDS);
    }
}
