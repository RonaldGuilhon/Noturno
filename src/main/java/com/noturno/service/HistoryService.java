package com.noturno.service;

import com.noturno.model.Conversation;
import com.noturno.model.Message;
import com.noturno.repository.ConversationRepository;
import com.noturno.repository.MessageRepository;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;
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
        return conversationRepository.findByOrderByUpdatedAtDesc().stream()
                .map(this::toSummary)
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
            Message message = new Message(conv, msg.getRole(), msg.getContent());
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

    private ConversationSummary toSummary(Conversation c) {
        int msgCount = messageRepository.findByConversationOrderByTimestampAsc(c).size();
        return new ConversationSummary(c.getConversationId(), c.getTitle(),
                c.getCreatedAt(), c.getUpdatedAt(), msgCount);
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