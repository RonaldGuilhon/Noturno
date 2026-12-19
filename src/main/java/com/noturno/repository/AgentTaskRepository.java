package com.noturno.repository;

import com.noturno.model.AgentTask;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AgentTaskRepository extends JpaRepository<AgentTask, Long> {

    AgentTask findByTaskId(String taskId);

    List<AgentTask> findByOrderByCreatedAtDesc();
}
