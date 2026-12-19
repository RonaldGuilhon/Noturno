package com.noturno.repository;

import com.noturno.model.ProjectMemory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ProjectMemoryRepository extends JpaRepository<ProjectMemory, Long> {

    List<ProjectMemory> findByWorkspaceKeyOrderByUpdatedAtDesc(String workspaceKey);

    List<ProjectMemory> findByWorkspaceKeyAndKindOrderByUpdatedAtDesc(String workspaceKey, String kind);

    void deleteByWorkspaceKey(String workspaceKey);
}
