package com.noturno.service;

import com.noturno.model.ProjectMemory;
import com.noturno.repository.ProjectMemoryRepository;
import com.noturno.util.HashUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Memoria por projeto: fatos persistentes do workspace que entram no contexto da IA.
 * O workspace e identificado por hash do caminho (isolamento entre projetos).
 */
@Service
public class ProjectMemoryService {

    private static final int MAX_ITEMS_IN_CONTEXT = 20;
    private static final int MAX_CONTEXT_CHARS = 6000;

    private static final Set<String> VALID_KINDS = new HashSet<String>(
            Arrays.asList("CONVENTION", "DECISION", "TECH", "NOTE"));

    private final ProjectMemoryRepository repository;
    private final WorkspaceService workspaceService;

    public ProjectMemoryService(ProjectMemoryRepository repository, WorkspaceService workspaceService) {
        this.repository = repository;
        this.workspaceService = workspaceService;
    }

    public String workspaceKey() {
        String root = String.valueOf(workspaceService.getWorkspaceRoot())
                .replace('\\', '/').toLowerCase(Locale.ROOT);
        return HashUtils.sha256(root);
    }

    public List<ProjectMemory> list() {
        return repository.findByWorkspaceKeyOrderByUpdatedAtDesc(workspaceKey());
    }

    public ProjectMemory add(String kind, String content, String source) {
        if (content == null || content.trim().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "content is required");
        }
        String normalizedKind = kind == null ? "NOTE" : kind.trim().toUpperCase(Locale.ROOT);
        if (!VALID_KINDS.contains(normalizedKind)) normalizedKind = "NOTE";

        // Evita duplicatas exatas no mesmo projeto.
        String trimmed = content.trim();
        for (ProjectMemory existing : list()) {
            if (trimmed.equalsIgnoreCase(existing.getContent())) {
                existing.setUpdatedAt(LocalDateTime.now());
                return repository.save(existing);
            }
        }
        return repository.save(new ProjectMemory(
                workspaceKey(), normalizedKind, trimmed, source == null ? "user" : source));
    }

    public void delete(Long id) {
        ProjectMemory memory = repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Memoria nao encontrada"));
        if (!workspaceKey().equals(memory.getWorkspaceKey())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Memoria de outro workspace");
        }
        repository.delete(memory);
    }

    /** Bloco compacto para anexar ao system prompt ("" quando nao ha memoria). */
    public String buildMemoryContext() {
        List<ProjectMemory> memories = list();
        if (memories.isEmpty()) return "";

        StringBuilder sb = new StringBuilder();
        sb.append("=== MEMORIA DO PROJETO (fatos persistidos deste workspace) ===\n");
        int used = 0;
        int count = 0;
        for (ProjectMemory m : memories) {
            if (count >= MAX_ITEMS_IN_CONTEXT) break;
            String line = "- [" + m.getKind() + "] " + m.getContent() + "\n";
            if (used + line.length() > MAX_CONTEXT_CHARS) break;
            sb.append(line);
            used += line.length();
            count++;
        }
        sb.append("Use esses fatos como verdade do projeto; nao contradiga sem motivo.\n");
        return sb.toString();
    }
}
