package com.noturno.model;

import javax.validation.constraints.NotBlank;
import java.util.List;

public class ChatRequest {

    @NotBlank(message = "prompt is required")
    private String prompt;

    private List<ChatMessage> messages;

    private String system;

    /** Caminho (relativo ao workspace) do arquivo aberto no editor no momento do envio. */
    private String currentPath;

    /** Conteudo do arquivo aberto no editor, quando o desktop o envia. */
    private String currentContent;

    /** Trecho selecionado no editor, quando houver. */
    private String selection;

    private String model;

    /**
     * Modo de execucao, no estilo do TRAE:
     * "chat" (sem ferramentas), "agent" (executa com todas as ferramentas) ou
     * "architect" (apenas planeja/le, sem alterar arquivos). Ausente = "agent".
     */
    private String mode;

    /**
     * Caminho raiz da pasta do projeto aberto na IDE. Usado para derivar o nome
     * real do projeto (ultimo segmento da pasta) e ancorar a resposta.
     */
    private String workspaceRoot;

    public ChatRequest() {}

    public String getPrompt() { return prompt; }
    public void setPrompt(String prompt) { this.prompt = prompt; }

    public List<ChatMessage> getMessages() { return messages; }
    public void setMessages(List<ChatMessage> messages) { this.messages = messages; }

    public String getSystem() { return system; }
    public void setSystem(String system) { this.system = system; }

    public String getCurrentPath() { return currentPath; }
    public void setCurrentPath(String currentPath) { this.currentPath = currentPath; }

    public String getCurrentContent() { return currentContent; }
    public void setCurrentContent(String currentContent) { this.currentContent = currentContent; }

    public String getSelection() { return selection; }
    public void setSelection(String selection) { this.selection = selection; }

    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }

    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }

    public String getWorkspaceRoot() { return workspaceRoot; }
    public void setWorkspaceRoot(String workspaceRoot) { this.workspaceRoot = workspaceRoot; }
}
