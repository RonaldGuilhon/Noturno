package com.noturno.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.*;

class WorkspaceSearchServiceTest {

    @TempDir
    Path temp;

    @TempDir
    Path outside;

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
        // Controle positivo: arquivo dentro do workspace é encontrado.
        Files.write(temp.resolve("inside.txt"), "findme-inside".getBytes(StandardCharsets.UTF_8));

        // Arquivo fora do workspace com token único.
        Files.write(outside.resolve("secret.txt"), "findme-outside".getBytes(StandardCharsets.UTF_8));

        // Tenta criar um escape dentro do workspace apontando para fora (junction/symlink).
        Path leakLink = temp.resolve("leak");
        boolean linkCreated = tryCreateLink(leakLink, outside);
        assumeTrue(linkCreated, "Não foi possível criar junction/symlink no ambiente; teste de escape fora do workspace não aplicável");

        WorkspaceService ws = mock(WorkspaceService.class);
        when(ws.getWorkspaceRoot()).thenReturn(temp);
        WorkspaceSearchService svc = new WorkspaceSearchService(ws);

        List<Map<String, Object>> outsideHits = svc.search("findme-outside", false, null, 20);
        assertTrue(outsideHits.isEmpty(), "não deve retornar match de arquivo fora do workspace via escape: " + outsideHits);

        List<Map<String, Object>> insideHits = svc.search("findme-inside", false, null, 20);
        assertEquals(1, insideHits.size());
        assertEquals("inside.txt", String.valueOf(insideHits.get(0).get("path")).replace('\\', '/'));
    }

    @Test
    void listFilesFiltersByQuery() throws Exception {
        Files.write(temp.resolve("Main.java"), "x".getBytes(StandardCharsets.UTF_8));
        Files.write(temp.resolve("Readme.md"), "x".getBytes(StandardCharsets.UTF_8));
        WorkspaceService ws = mock(WorkspaceService.class);
        when(ws.getWorkspaceRoot()).thenReturn(temp);
        WorkspaceSearchService svc = new WorkspaceSearchService(ws);
        List<Map<String, Object>> files = svc.listFiles("main", 50);
        assertEquals(1, files.size());
        assertEquals("Main.java", files.get(0).get("path"));
    }

    private static boolean tryCreateLink(Path link, Path target) {
        // Primeiro tenta junction no Windows (não exige admin).
        try {
            Process p = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString())
                    .redirectErrorStream(true)
                    .start();
            int code = p.waitFor();
            if (code == 0 && Files.exists(link)) {
                return true;
            }
        } catch (Exception ignored) {
            // tenta symlink abaixo
        }
        try {
            Files.createSymbolicLink(link, target);
            return Files.exists(link);
        } catch (Exception ignored) {
            return false;
        }
    }
}

