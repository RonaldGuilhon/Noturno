package com.noturno.ai.context;

import com.noturno.model.ChatMessage;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Controla o que entra no contexto enviado ao modelo: papeis permitidos,
 * quantidade de mensagens e orcamento de caracteres.
 *
 * <p>O papel {@code system} NUNCA vem do cliente - ele e construido pelo backend.
 * Mensagens do cliente so podem ser {@code user} ou {@code assistant}.</p>
 */
@Component
public class ContextWindowManager {

    public static final int MAX_CLIENT_MESSAGES = 50;
    public static final int MAX_MESSAGE_CHARS = 100000;
    public static final int MAX_TOTAL_CONTEXT_CHARS = 400000;

    /**
     * Sanitiza as mensagens enviadas pelo cliente:
     * - aceita SOMENTE 'user' e 'assistant';
     * - descarta mensagens nulas ou vazias;
     * - mantem no maximo as {@link #MAX_CLIENT_MESSAGES} mais recentes;
     * - limita o tamanho por mensagem e o total do contexto.
     */
    public List<Map<String, Object>> sanitize(List<ChatMessage> messages) {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        if (messages == null) return out;

        int start = Math.max(0, messages.size() - MAX_CLIENT_MESSAGES);
        int total = 0;
        for (int i = start; i < messages.size(); i++) {
            ChatMessage m = messages.get(i);
            if (m == null) continue;
            String role = m.getRole() == null ? "" : m.getRole().trim().toLowerCase(Locale.ROOT);
            // Papeis privilegiados vindos do cliente sao ignorados (nunca confiar neles).
            if (!"user".equals(role) && !"assistant".equals(role)) continue;
            String content = m.getContent();
            if (content == null || content.isEmpty()) continue;
            if (content.length() > MAX_MESSAGE_CHARS) {
                content = content.substring(0, MAX_MESSAGE_CHARS) + "\n... [mensagem truncada]";
            }
            int remaining = MAX_TOTAL_CONTEXT_CHARS - total;
            if (remaining <= 0) break;
            if (content.length() > remaining) {
                content = content.substring(0, remaining) + "\n... [contexto truncado]";
            }
            out.add(message(role, content));
            total += content.length();
        }
        return out;
    }

    /** Trunca um texto unico (prompt avulso) no limite por mensagem. */
    public String truncateSingle(String text) {
        if (text == null) return "";
        if (text.length() <= MAX_MESSAGE_CHARS) return text;
        return text.substring(0, MAX_MESSAGE_CHARS) + "\n... [mensagem truncada]";
    }

    private Map<String, Object> message(String role, String content) {
        Map<String, Object> msg = new HashMap<String, Object>();
        msg.put("role", role == null ? "user" : role);
        msg.put("content", content == null ? "" : content);
        return msg;
    }
}
