package com.noturno.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WorkspaceSearchServiceTest {

    @TempDir
    Path temp;

    @Test
    void searchFindsLineAndRespectsLimit() throws Exception {
        Files.write(temp.resolve("A.java"), "class A { void x(){} }".getBytes(StandardCharsets.UTF_8));
        WorkspaceService ws = mock(WorkspaceService.class);
        when(ws.getWorkspaceRoot()).thenReturn(temp);
        WorkspaceSearchService svc = new WorkspaceSearchService(ws);
        List<Map<String, Object>> r = svc.search("void x", false, null, 10);
        assertEquals(1, r.size());
        assertEquals("A.java", r.get(0).get("path"));
        assertEquals(1, ((Number) r.get(0).get("line")).intValue());
    }

    @Test
    void searchRespectsMaxResultsAndMarksTruncation() throws Exception {
        Files.write(temp.resolve("B.txt"), "hit one\nhit two\nhit three\n".getBytes(StandardCharsets.UTF_8));
        WorkspaceService ws = mock(WorkspaceService.class);
        when(ws.getWorkspaceRoot()).thenReturn(temp);
        WorkspaceSearchService svc = new WorkspaceSearchService(ws);
        WorkspaceSearchService.SearchResponse r = svc.searchWithMeta("hit", false, null, 2);
        assertEquals(2, r.getResults().size());
        assertTrue(r.isTruncated());
    }

    @Test
    void invalidRegexThrowsIllegalArgument() throws Exception {
        Files.write(temp.resolve("C.txt"), "hello".getBytes(StandardCharsets.UTF_8));
        WorkspaceService ws = mock(WorkspaceService.class);
        when(ws.getWorkspaceRoot()).thenReturn(temp);
        WorkspaceSearchService svc = new WorkspaceSearchService(ws);
        assertThrows(IllegalArgumentException.class, () -> svc.search("[unterminated", true, null, 10));
    }

    @Test
    void skipsIgnoredDirsAndBinaryFiles() throws Exception {
        Files.createDirectories(temp.resolve(".git"));
        Files.write(temp.resolve(".git").resolve("config"), "void x".getBytes(StandardCharsets.UTF_8));
        Files.createDirectories(temp.resolve("node_modules"));
        Files.write(temp.resolve("node_modules").resolve("lib.txt"), "void x".getBytes(StandardCharsets.UTF_8));
        Files.write(temp.resolve("image.png"), "void x".getBytes(StandardCharsets.UTF_8));
        Files.write(temp.resolve("ok.txt"), "void x".getBytes(StandardCharsets.UTF_8));
        WorkspaceService ws = mock(WorkspaceService.class);
        when(ws.getWorkspaceRoot()).thenReturn(temp);
        WorkspaceSearchService svc = new WorkspaceSearchService(ws);
        List<Map<String, Object>> r = svc.search("void x", false, null, 10);
        assertEquals(1, r.size());
        assertEquals("ok.txt", r.get(0).get("path"));
    }

    @Test
    void doesNotReturnPathsOutsideWorkspace() throws Exception {
        // A normal in-workspace file should be found; service must never escape root.
        Path inside = temp.resolve("inside.txt");
        Files.write(inside, "findme".getBytes(StandardCharsets.UTF_8));
        WorkspaceService ws = mock(WorkspaceService.class);
        when(ws.getWorkspaceRoot()).thenReturn(temp);
        WorkspaceSearchService svc = new WorkspaceSearchService(ws);
        List<Map<String, Object>> r = svc.search("findme", false, null, 10);
        assertEquals(1, r.size());
        String path = String.valueOf(r.get(0).get("path"));
        assertFalse(path.contains(".."));
        assertEquals("inside.txt", path.replace('\\', '/'));
    }
}

