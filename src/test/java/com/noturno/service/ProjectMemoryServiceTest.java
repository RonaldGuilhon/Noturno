package com.noturno.service;

import com.noturno.model.ProjectMemory;
import com.noturno.repository.ProjectMemoryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProjectMemoryServiceTest {

    private ProjectMemoryRepository repository;
    private WorkspaceService workspaceService;
    private ProjectMemoryService service;
    private final List<ProjectMemory> stored = new ArrayList<ProjectMemory>();

    @BeforeEach
    void setUp() {
        repository = mock(ProjectMemoryRepository.class);
        workspaceService = mock(WorkspaceService.class);
        when(workspaceService.getWorkspaceRoot()).thenReturn(Paths.get("C:/projetos/vendas"));
        when(repository.findByWorkspaceKeyOrderByUpdatedAtDesc(anyString()))
                .thenAnswer(inv -> new ArrayList<ProjectMemory>(stored));
        when(repository.save(any(ProjectMemory.class))).thenAnswer(inv -> {
            ProjectMemory m = inv.getArgument(0);
            if (!stored.contains(m)) stored.add(m); // simula upsert por identidade
            return m;
        });
        stored.clear();
        service = new ProjectMemoryService(repository, workspaceService);
    }

    @Test
    void shouldNormalizeInvalidKindAndStoreContent() {
        ProjectMemory m = service.add("invalido", "  O projeto usa JSF + PrimeFaces  ", "user");
        assertEquals("NOTE", m.getKind());
        assertEquals("O projeto usa JSF + PrimeFaces", m.getContent());
    }

    @Test
    void shouldNotDuplicateExactContent() {
        ProjectMemory first = service.add("TECH", "Usa Java 8", "user");
        ProjectMemory second = service.add("TECH", "Usa Java 8", "agent");
        assertSame(first, second, "conteudo identico deve reaproveitar o registro existente");
        assertEquals(1, service.list().stream()
                .filter(m -> "Usa Java 8".equals(m.getContent())).count());
    }

    @Test
    void shouldBuildCompactContextBlock() {
        service.add("CONVENTION", "Nomes de bean comecam com MB", "user");
        service.add("DECISION", "Persistencia em H2", "agent");

        String context = service.buildMemoryContext();

        assertTrue(context.contains("MEMORIA DO PROJETO"));
        assertTrue(context.contains("[CONVENTION] Nomes de bean comecam com MB"));
        assertTrue(context.contains("[DECISION] Persistencia em H2"));
    }

    @Test
    void shouldReturnEmptyContextWhenNoMemory() {
        when(repository.findByWorkspaceKeyOrderByUpdatedAtDesc(anyString()))
                .thenReturn(Collections.<ProjectMemory>emptyList());
        assertEquals("", service.buildMemoryContext());
    }

    @Test
    void shouldIsolateWorkspaceKeyByRootPath() {
        String key1 = service.workspaceKey();
        when(workspaceService.getWorkspaceRoot()).thenReturn(Paths.get("C:/outro/projeto"));
        String key2 = service.workspaceKey();
        assertTrue(!key1.equals(key2), "workspaces diferentes devem ter chaves diferentes");
    }

    @Test
    void shouldListMemoriesFromRepository() {
        when(repository.findByWorkspaceKeyOrderByUpdatedAtDesc(anyString()))
                .thenReturn(Arrays.asList(new ProjectMemory("k", "NOTE", "a", "user")));
        assertEquals(1, service.list().size());
    }
}
