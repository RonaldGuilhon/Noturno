package com.noturno.service;

import com.noturno.model.Conversation;
import com.noturno.model.Message;
import com.noturno.repository.ConversationRepository;
import com.noturno.repository.MessageRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class HistoryService {

    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;

    public HistoryService(ConversationRepository conversationRepository,
                          MessageRepository messageRepository) {
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
    }

    public List<ConversationSummary> listConversations() {
        List<Conversation> conversations = conversationRepository.findByOrderByUpdatedAtDesc();
        Map<String, Integer> counts = messageCounts();
        return conversations.stream()
                .map(c -> toSummary(c, counts.getOrDefault(c.getConversationId(), 0)))
                .collect(Collectors.toList());
    }

    public ConversationDetail getConversation(String conversationId) {
        Conversation conv = conversationRepository.findByConversationId(conversationId);
        if (conv == null) {
            throw new ResponseStatusException(
                    org.springframework.http.HttpStatus.NOT_FOUND, "Conversation not found");
        }
        List<MessageDetail> messages = messageRepository.findByConversationOrderByTimestampAsc(conv).stream()
                .map(this::toMessageDetail)
                .collect(Collectors.toList());
        return new ConversationDetail(conv.getConversationId(), conv.getTitle(),
                conv.getCreatedAt(), conv.getUpdatedAt(), messages);
    }

    @Transactional
    public String saveConversation(String conversationId, List<MessageRequest> messages) {
        Conversation conv;
        if (conversationId == null || !conversationRepository.existsByConversationId(conversationId)) {
            String newId = conversationId != null ? conversationId : UUID.randomUUID().toString();
            String title = generateTitle(messages);
            conv = new Conversation(newId, title);
            conv = conversationRepository.save(conv);
        } else {
            conv = conversationRepository.findByConversationId(conversationId);
            conv.setUpdatedAt(LocalDateTime.now());
            conv = conversationRepository.save(conv);
            messageRepository.deleteByConversation(conv);
        }

        for (MessageRequest msg : messages) {
            if (msg == null || msg.getContent() == null) continue;
            String role = msg.getRole() == null ? "user" : msg.getRole().trim().toLowerCase();
            if (!"user".equals(role) && !"assistant".equals(role) && !"system".equals(role)) {
                role = "user";
            }
            Message message = new Message(conv, role, msg.getContent());
            messageRepository.save(message);
        }

        return conv.getConversationId();
    }

    public void deleteConversation(String conversationId) {
        Conversation conv = conversationRepository.findByConversationId(conversationId);
        if (conv == null) {
            throw new ResponseStatusException(
                    org.springframework.http.HttpStatus.NOT_FOUND, "Conversation not found");
        }
        conversationRepository.delete(conv);
    }

    @Transactional
    public ConversationSummary renameConversation(String conversationId, String title) {
        Conversation conv = conversationRepository.findByConversationId(conversationId);
        if (conv == null) {
            throw new ResponseStatusException(
                    org.springframework.http.HttpStatus.NOT_FOUND, "Conversation not found");
        }
        if (title != null && !title.trim().isEmpty()) conv.setTitle(title.trim());
        conv.setUpdatedAt(LocalDateTime.now());
        return toSummary(conversationRepository.save(conv));
    }

    public List<ConversationSummary> searchConversations(String query) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<Conversation> conversations = conversationRepository.findByOrderByUpdatedAtDesc();
        List<Conversation> matched = new ArrayList<Conversation>();
        for (Conversation c : conversations) {
            if (q.isEmpty() || (c.getTitle() != null && c.getTitle().toLowerCase(Locale.ROOT).contains(q))) {
                matched.add(c);
            }
        }
        Map<String, Integer> counts = messageCounts();
        List<ConversationSummary> out = new ArrayList<ConversationSummary>();
        for (Conversation c : matched) {
            out.add(toSummary(c, counts.getOrDefault(c.getConversationId(), 0)));
        }
        return out;
    }

    /** Exporta a conversa como Markdown (padrao) ou JSON. */
    public String exportConversation(String conversationId, String format) {
        ConversationDetail detail = getConversation(conversationId);
        if ("json".equalsIgnoreCase(format)) return toJson(detail);
        return toMarkdown(detail);
    }

    private String toMarkdown(ConversationDetail d) {
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(d.getTitle() == null ? "Conversa" : d.getTitle()).append("\n\n");
        sb.append("_Atualizada em ").append(d.getUpdatedAt()).append("_\n\n");
        if (d.getMessages() != null) {
            for (MessageDetail m : d.getMessages()) {
                String role = "assistant".equals(m.getRole()) ? "IA"
                        : ("user".equals(m.getRole()) ? "Voce" : m.getRole());
                sb.append("## ").append(role).append("\n\n")
                        .append(m.getContent() == null ? "" : m.getContent()).append("\n\n");
            }
        }
        return sb.toString();
    }

    private String toJson(ConversationDetail d) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"id\":").append(quote(d.getId()))
                .append(",\"title\":").append(quote(d.getTitle()))
                .append(",\"updatedAt\":").append(quote(String.valueOf(d.getUpdatedAt())))
                .append(",\"messages\":[");
        boolean first = true;
        if (d.getMessages() != null) {
            for (MessageDetail m : d.getMessages()) {
                if (!first) sb.append(',');
                first = false;
                sb.append("{\"role\":").append(quote(m.getRole()))
                        .append(",\"content\":").append(quote(m.getContent()))
                        .append(",\"timestamp\":").append(quote(String.valueOf(m.getTimestamp()))).append('}');
            }
        }
        sb.append("]}");
        return sb.toString();
    }

    private String quote(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 32) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.append('"').toString();
    }

    private ConversationSummary toSummary(Conversation c) {
        return toSummary(c, (int) messageRepository.countByConversation(c));
    }

    private ConversationSummary toSummary(Conversation c, int messageCount) {
        return new ConversationSummary(c.getConversationId(), c.getTitle(),
                c.getCreatedAt(), c.getUpdatedAt(), messageCount);
    }

    private Map<String, Integer> messageCounts() {
        Map<String, Integer> counts = new HashMap<String, Integer>();
        List<Object[]> rows = messageRepository.countGroupedByConversation();
        if (rows == null) return counts;
        for (Object[] row : rows) {
            if (row == null || row.length < 2 || row[0] == null) continue;
            counts.put(String.valueOf(row[0]), ((Number) row[1]).intValue());
        }
        return counts;
    }

    private MessageDetail toMessageDetail(Message m) {
        return new MessageDetail(m.getRole(), m.getContent(), m.getTimestamp());
    }

    private String generateTitle(List<MessageRequest> messages) {
        if (messages == null || messages.isEmpty()) return "Conversation";
        for (MessageRequest m : messages) {
            if ("user".equals(m.getRole()) && m.getContent() != null) {
                String content = m.getContent();
                return content.length() > 50 ? content.substring(0, 50) + "..." : content;
            }
        }
        return "Conversation";
    }

    public static class ConversationSummary {
        private String id;
        private String title;
        private LocalDateTime createdAt;
        private LocalDateTime updatedAt;
        private int messageCount;

        public ConversationSummary() {}
        public ConversationSummary(String id, String title, LocalDateTime createdAt,
                                   LocalDateTime updatedAt, int messageCount) {
            this.id = id; this.title = title; this.createdAt = createdAt;
            this.updatedAt = updatedAt; this.messageCount = messageCount;
        }
        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }
        public LocalDateTime getCreatedAt() { return createdAt; }
        public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
        public LocalDateTime getUpdatedAt() { return updatedAt; }
        public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
        public int getMessageCount() { return messageCount; }
        public void setMessageCount(int messageCount) { this.messageCount = messageCount; }
    }

    public static class ConversationDetail {
        private String id;
        private String title;
        private LocalDateTime createdAt;
        private LocalDateTime updatedAt;
        private List<MessageDetail> messages;

        public ConversationDetail() {}
        public ConversationDetail(String id, String title, LocalDateTime createdAt,
                                  LocalDateTime updatedAt, List<MessageDetail> messages) {
            this.id = id; this.title = title; this.createdAt = createdAt;
            this.updatedAt = updatedAt; this.messages = messages;
        }
        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }
        public LocalDateTime getCreatedAt() { return createdAt; }
        public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
        public LocalDateTime getUpdatedAt() { return updatedAt; }
        public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
        public List<MessageDetail> getMessages() { return messages; }
        public void setMessages(List<MessageDetail> messages) { this.messages = messages; }
    }

    public static class MessageDetail {
        private String role;
        private String content;
        private LocalDateTime timestamp;

        public MessageDetail() {}
        public MessageDetail(String role, String content, LocalDateTime timestamp) {
            this.role = role; this.content = content; this.timestamp = timestamp;
        }
        public String getRole() { return role; }
        public void setRole(String role) { this.role = role; }
        public String getContent() { return content; }
        public void setContent(String content) { this.content = content; }
        public LocalDateTime getTimestamp() { return timestamp; }
        public void setTimestamp(LocalDateTime timestamp) { this.timestamp = timestamp; }
    }

    public static class MessageRequest {
        private String role;
        private String content;
        public String getRole() { return role; }
        public void setRole(String role) { this.role = role; }
        public String getContent() { return content; }
        public void setContent(String content) { this.content = content; }
    }
}