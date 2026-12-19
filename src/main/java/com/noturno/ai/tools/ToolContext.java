package com.noturno.ai.tools;

import java.util.function.Consumer;

/**
 * Contexto de execucao de uma ferramenta. O callback avisa a IDE sobre caminhos
 * alterados/abertos ("open:caminho" para abrir no editor).
 */
public class ToolContext {

    private final Consumer<String> onToolPath;

    public ToolContext(Consumer<String> onToolPath) {
        this.onToolPath = onToolPath;
    }

    public void notifyPath(String path) {
        if (onToolPath != null && path != null && !path.trim().isEmpty()) {
            try {
                onToolPath.accept(path);
            } catch (Exception ignored) {
                // aviso de UI nunca deve falhar a acao
            }
        }
    }
}
