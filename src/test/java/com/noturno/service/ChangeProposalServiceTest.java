package com.noturno.service;

import com.noturno.model.ChangeProposal;
import com.noturno.model.FileRequest;
import com.noturno.repository.ChangeProposalRepository;
import com.noturno.util.HashUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChangeProposalServiceTest {

    private ChangeProposalRepository repository;
    private WorkspaceService workspaceService;
    private ChangeProposalService service;

    @BeforeEach
    void setUp() {
        repository = mock(ChangeProposalRepository.class);
        workspaceService = mock(WorkspaceService.class);
        when(repository.save(any(ChangeProposal.class))).thenAnswer(inv -> inv.getArgument(0));
        service = new ChangeProposalService(repository, workspaceService, new FileDiffService());
    }

    private ChangeProposal stored(String oldContent, String newContent) {
        ChangeProposal p = new ChangeProposal();
        p.setProposalId("p1");
        p.setPath("src/X.java");
        p.setOldContent(oldContent);
        p.setNewContent(newContent);
        p.setOldHash(HashUtils.sha256(oldContent));
        p.setNewHash(HashUtils.sha256(newContent));
        p.setStatus(ChangeProposalService.PENDING);
        return p;
    }

    @Test
    void shouldCreatePendingProposalWithHashes() throws Exception {
        when(workspaceService.readFile("src/X.java")).thenReturn("antigo");

        ChangeProposal p = service.propose("src/X.java", "novo", "criar_arquivo");

        assertEquals(ChangeProposalService.PENDING, p.getStatus());
        assertEquals(HashUtils.sha256("antigo"), p.getOldHash());
        assertEquals(HashUtils.sha256("novo"), p.getNewHash());
    }

    @Test
    void shouldApplyProposalWhenFileWasNotChanged() throws Exception {
        ChangeProposal p = stored("antigo", "novo");
        when(repository.findByProposalId("p1")).thenReturn(p);
        when(workspaceService.readFile("src/X.java")).thenReturn("antigo");

        ChangeProposal applied = service.approve("p1");

        assertEquals(ChangeProposalService.APPLIED, applied.getStatus());
        ArgumentCaptor<FileRequest> captor = ArgumentCaptor.forClass(FileRequest.class);
        verify(workspaceService).writeFile(captor.capture());
        assertEquals("novo", captor.getValue().getContent());
    }

    @Test
    void shouldBlockApprovalWhenFileChangedMeanwhile() throws Exception {
        ChangeProposal p = stored("antigo", "novo");
        when(repository.findByProposalId("p1")).thenReturn(p);
        when(workspaceService.readFile("src/X.java")).thenReturn("alterado pelo usuario");

        assertThrows(ResponseStatusException.class, () -> service.approve("p1"));
        verify(workspaceService, never()).writeFile(any(FileRequest.class));
        assertEquals(ChangeProposalService.FAILED, p.getStatus());
    }

    @Test
    void shouldRollbackAppliedProposal() throws Exception {
        ChangeProposal p = stored("antigo", "novo");
        p.setStatus(ChangeProposalService.APPLIED);
        when(repository.findByProposalId("p1")).thenReturn(p);
        when(workspaceService.readFile("src/X.java")).thenReturn("novo");

        ChangeProposal rolled = service.rollback("p1");

        assertEquals(ChangeProposalService.ROLLED_BACK, rolled.getStatus());
        ArgumentCaptor<FileRequest> captor = ArgumentCaptor.forClass(FileRequest.class);
        verify(workspaceService).writeFile(captor.capture());
        assertEquals("antigo", captor.getValue().getContent());
    }

    @Test
    void shouldListPendingAndSummarize() {
        ChangeProposal p = stored("a\nb", "a\nB\nc");
        when(repository.findByStatusOrderByCreatedAtDesc(ChangeProposalService.PENDING))
                .thenReturn(Collections.singletonList(p));

        assertEquals(1, service.pending().size());
        assertEquals(2, ((Number) service.summary(p).get("additions")).intValue());
        assertEquals(1, ((Number) service.summary(p).get("deletions")).intValue());
    }

    @Test
    void shouldListRecentSummariesOrderedAndLimitedByRepo() {
        ChangeProposal p = new ChangeProposal();
        p.setProposalId("p1");
        p.setPath("src/A.java");
        p.setOperation("WRITE");
        p.setOldContent("old");
        p.setNewContent("new");
        p.setStatus("PENDING");
        p.setCreatedAt(LocalDateTime.of(2026, 12, 30, 10, 0));
        when(repository.findTop50ByOrderByCreatedAtDesc()).thenReturn(Arrays.asList(p));

        List<Map<String, Object>> out = service.listRecentSummaries();
        assertEquals(1, out.size());
        assertEquals("p1", out.get(0).get("proposalId"));
        assertEquals("PENDING", out.get(0).get("status"));
        assertEquals("WRITE", out.get(0).get("operation"));
    }
}
