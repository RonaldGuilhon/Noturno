package com.noturno.repository;

import com.noturno.model.Message;
import com.noturno.model.Conversation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Repository
public interface MessageRepository extends JpaRepository<Message, Long> {
    List<Message> findByConversationOrderByTimestampAsc(Conversation conversation);

    long countByConversation(Conversation conversation);

    /** Contagem de mensagens por conversa em uma unica query (evita N+1 ao listar). */
    @Query("select m.conversation.conversationId, count(m) from Message m group by m.conversation.conversationId")
    List<Object[]> countGroupedByConversation();

    @Transactional
    void deleteByConversation(Conversation conversation);
}
