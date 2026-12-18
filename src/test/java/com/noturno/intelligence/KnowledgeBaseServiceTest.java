package com.noturno.intelligence;

import com.noturno.config.OllamaConfig;
import com.noturno.service.WorkspaceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class KnowledgeBaseServiceTest {

    @TempDir
    Path tempDir;

    private WorkspaceService workspaceService() {
        OllamaConfig config = new OllamaConfig() {
            @Override public String getWorkspaceRoot() { return tempDir.toString(); }
            @Override public String getTrashRoot() { return tempDir.resolveSibling(tempDir.getFileName() + "-trash").toString(); }
            @Override public String getUrl() { return "http://localhost:11434"; }
            @Override public String getModel() { return "qwen2.5-coder:7b"; }
            @Override public int getTimeout() { return 120; }
            @Override public String getApiKey() { return "test"; }
        };
        return new WorkspaceService(config);
    }

    @Test
    void shouldGenerateKnowledgeBaseDocs() throws Exception {
        Files.write(tempDir.resolve("Hello.java"),
                ("public class Hello { public void hi() {} }").getBytes());

        WorkspaceService ws = workspaceService();
        ProjectScanner scanner = new ProjectScanner(ws);
        ProjectIndexStore store = new ProjectIndexStore();
        ProjectIntelligenceService intel = new ProjectIntelligenceService(ws, scanner, store,
                new JavaAnalyzer(), new TextAnalyzer());
        KnowledgeBaseService kb = new KnowledgeBaseService(ws, intel);

        Path dir = kb.generate();

        assertTrue(Files.exists(dir.resolve("overview.md")));
        assertTrue(Files.exists(dir.resolve("symbols.md")));
        assertTrue(Files.exists(dir.resolve("dependencies.md")));

        String overview = new String(Files.readAllBytes(dir.resolve("overview.md")), "UTF-8");
        assertTrue(overview.contains("Visao Geral do Projeto"));
        assertTrue(overview.contains("Hello.java"));

        String symbols = new String(Files.readAllBytes(dir.resolve("symbols.md")), "UTF-8");
        assertTrue(symbols.contains("Hello"));
        assertTrue(symbols.contains("hi"));
    }
}
