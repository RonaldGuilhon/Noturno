package com.noturno.service;

import com.noturno.model.ChangeProposal;
import com.noturno.model.FileRequest;
import com.noturno.model.RenameRequest;
import com.noturno.repository.ChangeProposalRepository;
import com.noturno.util.HashUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Ciclo de vida das alteracoes propostas pela IA: propor, revisar (diff),
 * aprovar (com verificacao de hash), rejeitar e reverter.
 */
@Service
public class ChangeProposalService {

    public static final String PENDING = "PENDING";
    public static final String APPLIED = "APPLIED";
    public static final String REJECTED = "REJECTED";
    public static final String FAILED = "FAILED";
    public static final String ROLLED_BACK = "ROLLED_BACK";

    public static final String OP_WRITE = "WRITE";
    public static final String OP_RENAME = "RENAME";
    public static final String OP_DELETE = "DELETE";
    public static final String OP_MKDIR = "MKDIR";

    private final ChangeProposalRepository repository;
    private final WorkspaceService workspaceService;
    private final FileDiffService diffService;

    public ChangeProposalService(ChangeProposalRepository repository,
                                 WorkspaceService workspaceService,
                                 FileDiffService diffService) {
        this.repository = repository;
        this.workspaceService = workspaceService;
        this.diffService = diffService;
    }

    /** Registra uma proposta sem tocar no disco. */
    public ChangeProposal propose(String path, String newContent, String source) {
        if (path == null || path.trim().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "path is required");
        }
        String oldContent = readCurrent(path);
        String safeNew = newContent == null ? "" : newContent;

        ChangeProposal proposal = new ChangeProposal();
        proposal.setProposalId(UUID.randomUUID().toString());
        proposal.setPath(path);
        proposal.setOperation(OP_WRITE);
        proposal.setSource(source);
        proposal.setOldContent(oldContent);
        proposal.setNewContent(safeNew);
        proposal.setOldHash(HashUtils.sha256(oldContent));
        proposal.setNewHash(HashUtils.sha256(safeNew));
        proposal.setStatus(PENDING);
        proposal.setCreatedAt(LocalDateTime.now());
        return repository.save(proposal);
    }

    /** Registra uma proposta de operacao estrutural (renomear/excluir/criar pasta). */
    public ChangeProposal proposeOperation(String operation, String path, String newPath, String source) {
        if (path == null || path.trim().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "path is required");
        }
        String op = operation == null ? OP_WRITE : operation.trim().toUpperCase(java.util.Locale.ROOT);
        if (OP_RENAME.equals(op) && (newPath == null || newPath.trim().isEmpty())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "newPath is required for RENAME");
        }
        ChangeProposal proposal = new ChangeProposal();
        proposal.setProposalId(UUID.randomUUID().toString());
        proposal.setOperation(op);
        proposal.setPath(path);
        proposal.setNewPath(newPath);
        proposal.setSource(source);
        proposal.setOldContent("");
        proposal.setNewContent("");
        proposal.setOldHash(HashUtils.sha256(""));
        proposal.setNewHash(HashUtils.sha256(""));
        proposal.setStatus(PENDING);
        proposal.setCreatedAt(LocalDateTime.now());
        return repository.save(proposal);
    }

    public List<ChangeProposal> pending() {
        return repository.findByStatusOrderByCreatedAtDesc(PENDING);
    }

    public List<ChangeProposal> listRecent() {
        return repository.findTop50ByOrderByCreatedAtDesc();
    }

    public List<Map<String, Object>> listRecentSummaries() {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        for (ChangeProposal p : listRecent()) out.add(summary(p));
        return out;
    }

    public ChangeProposal get(String proposalId) {
        ChangeProposal p = repository.findByProposalId(proposalId);
        if (p == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Proposta nao encontrada: " + proposalId);
        }
        return p;
    }

    public FileDiffService.DiffResult diff(String proposalId) {
        ChangeProposal p = get(proposalId);
        return diffService.unifiedDiff(p.getOldContent(), p.getNewContent(), p.getPath());
    }

    /** Aplica a proposta. Para WRITE, so se o arquivo no disco ainda for o mesmo do momento da proposta. */
    // noRollbackFor: em conflito de hash o status FAILED deve ser persistido.
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public ChangeProposal approve(String proposalId) {
        ChangeProposal p = get(proposalId);
        if (!PENDING.equals(p.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Proposta nao esta pendente (status: " + p.getStatus() + ")");
        }
        String op = operationOf(p);
        if (OP_WRITE.equals(op)) {
            String current = readCurrent(p.getPath());
            if (!HashUtils.sha256(current).equals(p.getOldHash())) {
                p.setStatus(FAILED);
                repository.save(p);
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "O arquivo mudou desde a proposta. Rejeite e peca uma nova analise a IA.");
            }
            FileRequest request = new FileRequest();
            request.setPath(p.getPath());
            request.setContent(p.getNewContent());
            workspaceService.writeFile(request);
        } else if (OP_RENAME.equals(op)) {
            RenameRequest request = new RenameRequest();
            request.setOldPath(p.getPath());
            request.setNewPath(p.getNewPath());
            workspaceService.renameFile(request);
        } else if (OP_DELETE.equals(op)) {
            workspaceService.removeFromWorkspace(p.getPath());
        } else if (OP_MKDIR.equals(op)) {
            workspaceService.createDirectory(p.getPath());
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Operacao desconhecida: " + op);
        }
        p.setStatus(APPLIED);
        p.setAppliedAt(LocalDateTime.now());
        return repository.save(p);
    }

    public ChangeProposal reject(String proposalId) {
        ChangeProposal p = get(proposalId);
        if (!PENDING.equals(p.getStatus()) && !FAILED.equals(p.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Proposta nao pode ser rejeitada (status: " + p.getStatus() + ")");
        }
        p.setStatus(REJECTED);
        return repository.save(p);
    }

    /** Reverte uma proposta aplicada. Para WRITE, somente se o arquivo ainda estiver com o conteudo aplicado. */
    @Transactional
    public ChangeProposal rollback(String proposalId) {
        ChangeProposal p = get(proposalId);
        if (!APPLIED.equals(p.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Somente propostas aplicadas podem ser revertidas (status: " + p.getStatus() + ")");
        }
        String op = operationOf(p);
        if (OP_WRITE.equals(op)) {
            String current = readCurrent(p.getPath());
            if (!HashUtils.sha256(current).equals(p.getNewHash())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "O arquivo foi alterado depois da aplicacao; rollback bloqueado.");
            }
            FileRequest request = new FileRequest();
            request.setPath(p.getPath());
            request.setContent(p.getOldContent());
            workspaceService.writeFile(request);
        } else if (OP_RENAME.equals(op)) {
            RenameRequest request = new RenameRequest();
            request.setOldPath(p.getNewPath());
            request.setNewPath(p.getPath());
            workspaceService.renameFile(request);
        } else if (OP_MKDIR.equals(op)) {
            workspaceService.deleteFile(p.getPath());
        } else {
            // DELETE move para a lixeira com nome carimbado; nao ha rollback automatico seguro.
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Rollback nao suportado para a operacao " + op + "; restaure manualmente pela lixeira.");
        }
        p.setStatus(ROLLED_BACK);
        return repository.save(p);
    }

    /** Resumo para a UI/JSON (sem devolver o conteudo inteiro dos arquivos). */
    public Map<String, Object> summary(ChangeProposal p) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("proposalId", p.getProposalId());
        m.put("path", p.getPath());
        m.put("operation", operationOf(p));
        m.put("newPath", p.getNewPath());
        m.put("source", p.getSource());
        m.put("status", p.getStatus());
        m.put("createdAt", p.getCreatedAt() == null ? null : p.getCreatedAt().toString());
        m.put("appliedAt", p.getAppliedAt() == null ? null : p.getAppliedAt().toString());
        FileDiffService.DiffResult d = diffService.unifiedDiff(
                p.getOldContent(), p.getNewContent(), p.getPath());
        m.put("additions", d.additions);
        m.put("deletions", d.deletions);
        return m;
    }

    private String readCurrent(String path) {
        try {
            return workspaceService.readFile(path);
        } catch (Exception e) {
            // Arquivo novo (ou ilegivel): trata como conteudo vazio.
            return "";
        }
    }

    /** Normaliza a operacao; propostas antigas (sem o campo) sao tratadas como WRITE. */
    private String operationOf(ChangeProposal p) {
        String op = p.getOperation();
        if (op == null || op.trim().isEmpty()) {
            return OP_WRITE;
        }
        return op.trim().toUpperCase(java.util.Locale.ROOT);
    }
}
