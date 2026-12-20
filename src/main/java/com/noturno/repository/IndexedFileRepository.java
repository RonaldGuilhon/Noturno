package com.noturno.repository;

import com.noturno.model.IndexedFile;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Acesso ao indice de Project Intelligence persistido no H2. */
public interface IndexedFileRepository extends JpaRepository<IndexedFile, Long> {

    List<IndexedFile> findByWorkspaceKey(String workspaceKey);

    void deleteByWorkspaceKey(String workspaceKey);
}
