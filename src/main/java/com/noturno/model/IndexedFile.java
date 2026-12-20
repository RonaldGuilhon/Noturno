package com.noturno.model;

import javax.persistence.*;
import java.time.LocalDateTime;

/**
 * Linha do indice de Project Intelligence persistida no H2: um registro por arquivo
 * analisado de um workspace. A analise completa e guardada como JSON para
 * reconstrucao fiel do {@code FileAnalysis} (simbolos, imports, heranca e chamadas).
 */
@Entity
@Table(name = "project_indexed_file")
public class IndexedFile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Chave do workspace (= raiz do projeto indexado). */
    @Column(name = "workspace_key", nullable = false, length = 512)
    private String workspaceKey;

    @Column(name = "file_path", nullable = false, length = 512)
    private String filePath;

    /** Hash SHA-256 do conteudo no momento da indexacao (indexacao incremental). */
    @Column(length = 128)
    private String hash;

    @Lob
    @Column(name = "analysis_json")
    private String analysisJson;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    public IndexedFile() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getWorkspaceKey() { return workspaceKey; }
    public void setWorkspaceKey(String workspaceKey) { this.workspaceKey = workspaceKey; }
    public String getFilePath() { return filePath; }
    public void setFilePath(String filePath) { this.filePath = filePath; }
    public String getHash() { return hash; }
    public void setHash(String hash) { this.hash = hash; }
    public String getAnalysisJson() { return analysisJson; }
    public void setAnalysisJson(String analysisJson) { this.analysisJson = analysisJson; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
