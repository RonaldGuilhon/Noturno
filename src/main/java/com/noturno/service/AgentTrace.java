package com.noturno.service;

/**
 * Eventos reais da execucao do agente, repassados a IDE para alimentar o painel
 * de atividades e o chat. Toda notificacao corresponde a uma operacao executada
 * de fato pelo backend - nada e simulado.
 */
public interface AgentTrace {

    /** Estado narrativo da execucao (ex.: "Executando testes..."). */
    void status(String message);

    /** Raciocinio retornado pelo modelo (campo "thinking"), quando disponivel. */
    void thinking(String text);

    /** O modelo solicitou uma ferramenta. */
    void toolCall(String name, String arguments);

    /** Resultado devolvido pela ferramenta executada. */
    void toolResult(String name, String result);

    /** Um arquivo do workspace foi alterado (criado/escrito/renomeado). */
    void fileChanged(String path);

    /** Uma alteracao/operacao ficou pendente de aprovacao do usuario. */
    void approvalRequired(String proposalId, String path);

    /** Um comando de teste/build foi executado; resume contagens e status. */
    void testResult(String summary);

    /**
     * Plano/lista de tarefas atualizada pelo agente (ferramenta todo_write). Permite a IDE
     * exibir o plano vivo da tarefa, no estilo do TRAE. Implementacao vazia por padrao.
     */
    default void todo(String text) {}

    /** Implementacao vazia (usada quando nao ha IDE ouvindo). */
    AgentTrace NOOP = new AgentTrace() {
        @Override public void status(String message) {}
        @Override public void thinking(String text) {}
        @Override public void toolCall(String name, String arguments) {}
        @Override public void toolResult(String name, String result) {}
        @Override public void fileChanged(String path) {}
        @Override public void approvalRequired(String proposalId, String path) {}
        @Override public void testResult(String summary) {}
    };
}
