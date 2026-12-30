package com.noturno.intelligence;

import com.noturno.service.OllamaService;
import com.noturno.service.WorkspaceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class ProjectMirrorServiceTest {

    @TempDir
    Path temp;

    @Test
    void runCreatesNoturnoMirrorAndIndex() throws Exception {
        Files.createDirectories(temp.resolve("src"));
        Files.write(temp.resolve("src").resolve("Main.java"), "public class Main {}".getBytes("UTF-8"));
        Files.write(temp.resolve("README.md"), "# hi".getBytes("UTF-8"));

        WorkspaceService ws = mock(WorkspaceService.class);
        when(ws.getWorkspaceRoot()).thenReturn(temp);
        OllamaService ollama = mock(OllamaService.class);

        ProjectMirrorService svc = new ProjectMirrorService(ws, ollama);
        Map<String, Object> out = svc.run();

        assertEquals(Boolean.FALSE, out.get("running"));
        assertTrue(Files.exists(temp.resolve(".noturno").resolve("project-index.md")));
        assertTrue(Files.exists(temp.resolve(".noturno").resolve("files").resolve("src").resolve("Main.java.md")));
        assertTrue(Files.exists(temp.resolve(".noturno").resolve("files").resolve("README.md.md")));
    }

    @Test
    void explainRejectsPathTraversal() throws Exception {
        WorkspaceService ws = mock(WorkspaceService.class);
        when(ws.getWorkspaceRoot()).thenReturn(temp);
        OllamaService ollama = mock(OllamaService.class);
        ProjectMirrorService svc = new ProjectMirrorService(ws, ollama);

        assertThrows(Exception.class, () -> svc.explainFileAsync("../outside.java"));
        assertThrows(Exception.class, () -> svc.explainFileAsync("..\\..\\Windows\\win.ini"));
    }
}
