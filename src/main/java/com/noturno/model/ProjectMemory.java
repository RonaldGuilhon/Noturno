package com.noturno.model;

import javax.persistence.*;
import java.time.LocalDateTime;

/**
 * Memoria persistente por workspace: convencoes, decisoes, tecnologias e notas
 * que devem acompanhar a IA em todas as conversas daquele projeto.
 */
@Entity
@Table(name = "project_memory")
public class ProjectMemory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String workspaceKey;

    /** CONVENTION | DECISION | TECH | NOTE */
    @Column(nullable = false)
    private String kind;

    @Lob
    @Column(nullable = false)
    private String content;

    /** user | agent */
    private String source;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    public ProjectMemory() {}

    public ProjectMemory(String workspaceKey, String kind, String content, String source) {
        this.workspaceKey = workspaceKey;
        this.kind = kind;
        this.content = content;
        this.source = source;
        this.updatedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getWorkspaceKey() { return workspaceKey; }
    public void setWorkspaceKey(String workspaceKey) { this.workspaceKey = workspaceKey; }
    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
