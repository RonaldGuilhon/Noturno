package com.noturno.ai.tools;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Ferramenta que o agente de IA pode executar no workspace.
 * Cada implementacao declara nome, descricao, schema JSON e nivel de autorizacao.
 */
public interface AgentTool {

    /** Nome principal exposto ao modelo (ex.: "ler_arquivo"). */
    String getName();

    /** Nomes alternativos aceitos pelo executor (ex.: "escrever_arquivo"). */
    default List<String> getAliases() {
        return Collections.emptyList();
    }

    String getDescription();

    /** Schema JSON dos parametros: {type:object, properties:{...}, required:[...]}. */
    Map<String, Object> getSchema();

    /** true para ferramentas que alteram o workspace (escrita/remocao). */
    boolean requiresApproval();

    String execute(Map<String, Object> arguments, ToolContext context);
}
