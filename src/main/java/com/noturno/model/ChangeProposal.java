package com.noturno.model;

import javax.persistence.*;
import java.time.LocalDateTime;

/**
 * Proposta de alteracao de arquivo feita pela IA. Permite ao usuario revisar
 * o diff e aprovar/rejeitar antes de qualquer escrita, e possibilita rollback.
 *
 * <p>Estados: PENDING, APPLIED, REJECTED, FAILED, ROLLED_BACK.</p>
 */
@Entity
@Table(name = "change_proposals")
public class ChangeProposal {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String proposalId;

    @Column(nullable = false)
    private String path;

    /** WRITE (conteudo), RENAME, DELETE ou MKDIR. */
    private String operation;

    /** Caminho de destino (usado por RENAME). */
    private String newPath;

    private String source;

    @Lob
    private String oldContent;

    @Lob
    private String newContent;

    @Column(nullable = false)
    private String oldHash;

    @Column(nullable = false)
    private String newHash;

    @Column(nullable = false)
    private String status;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    private LocalDateTime appliedAt;

    public ChangeProposal() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getProposalId() { return proposalId; }
    public void setProposalId(String proposalId) { this.proposalId = proposalId; }
    public String getPath() { return path; }
    public void setPath(String path) { this.path = path; }
    public String getOperation() { return operation; }
    public void setOperation(String operation) { this.operation = operation; }
    public String getNewPath() { return newPath; }
    public void setNewPath(String newPath) { this.newPath = newPath; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public String getOldContent() { return oldContent; }
    public void setOldContent(String oldContent) { this.oldContent = oldContent; }
    public String getNewContent() { return newContent; }
    public void setNewContent(String newContent) { this.newContent = newContent; }
    public String getOldHash() { return oldHash; }
    public void setOldHash(String oldHash) { this.oldHash = oldHash; }
    public String getNewHash() { return newHash; }
    public void setNewHash(String newHash) { this.newHash = newHash; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getAppliedAt() { return appliedAt; }
    public void setAppliedAt(LocalDateTime appliedAt) { this.appliedAt = appliedAt; }
}
