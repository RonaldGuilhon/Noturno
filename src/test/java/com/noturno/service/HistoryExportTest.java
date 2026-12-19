package com.noturno.service;

import com.noturno.model.Conversation;
import com.noturno.model.Message;
import com.noturno.repository.ConversationRepository;
import com.noturno.repository.MessageRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HistoryExportTest {

    private ConversationRepository conversationRepository;
    private MessageRepository messageRepository;
    private HistoryService service;

    @BeforeEach
    void setUp() {
        conversationRepository = mock(ConversationRepository.class);
        messageRepository = mock(MessageRepository.class);
        service = new HistoryService(conversationRepository, messageRepository);

        Conversation conversation = new Conversation("c1", "Cadastro de produto");
        when(conversationRepository.findByConversationId("c1")).thenReturn(conversation);

        Message user = new Message(conversation, "user", "liste os metodos");
        Message assistant = new Message(conversation, "assistant", "1. `salvar`");
        when(messageRepository.findByConversationOrderByTimestampAsc(conversation))
                .thenReturn(Arrays.asList(user, assistant));
    }

    @Test
    void shouldExportConversationAsMarkdown() {
        String md = service.exportConversation("c1", "md");
        assertTrue(md.startsWith("# Cadastro de produto"));
        assertTrue(md.contains("## Voce"));
        assertTrue(md.contains("## IA"));
        assertTrue(md.contains("1. `salvar`"));
    }

    @Test
    void shouldExportConversationAsJsonEscaped() {
        String json = service.exportConversation("c1", "json");
        assertTrue(json.startsWith("{\"id\":\"c1\""));
        assertTrue(json.contains("\"role\":\"assistant\""));
        assertTrue(json.contains("\"messages\":["));
        assertTrue(json.endsWith("]}"));
    }

    @Test
    void shouldSearchConversationsByTitle() {
        when(conversationRepository.findByOrderByUpdatedAtDesc())
                .thenReturn(Arrays.asList(new Conversation("c1", "Cadastro de produto"),
                        new Conversation("c2", "Relatorio de vendas")));

        assertTrue(service.searchConversations("produto").size() == 1);
        assertTrue(service.searchConversations("").size() == 2);
        assertTrue(service.searchConversations("inexistente").isEmpty());
    }
}
