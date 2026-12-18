package com.noturno.intelligence;

import com.noturno.config.OllamaConfig;
import com.noturno.model.ChatRequest;
import com.noturno.model.ChatResponse;
import com.noturno.service.OllamaService;
import com.noturno.service.WorkspaceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AskProjectServiceTest {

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
    void shouldReturnReferencesFromIndex() throws Exception {
        Files.write(tempDir.resolve("Calc.java"),
                ("public class Calc { public int add(int a,int b){ return a+b; } }").getBytes());

        WorkspaceService ws = workspaceService();
        ProjectScanner scanner = new ProjectScanner(ws);
        ProjectIndexStore store = new ProjectIndexStore();
        ProjectIntelligenceService intel = new ProjectIntelligenceService(ws, scanner, store, new JavaAnalyzer(), new TextAnalyzer());
        intel.scan(false);

        OllamaService ollama = new OllamaService(new OllamaConfig() {
            @Override public String getWorkspaceRoot() { return tempDir.toString(); }
            @Override public String getTrashRoot() { return tempDir.toString(); }
            @Override public String getUrl() { return "http://localhost:11434"; }
            @Override public String getModel() { return "qwen2.5-coder:7b"; }
            @Override public int getTimeout() { return 120; }
            @Override public String getApiKey() { return "test"; }
        }) {
            @Override public ChatResponse chat(ChatRequest request) {
                return new ChatResponse("Resposta com referencia Calc.java:1", Collections.<String>emptyList());
            }
        };

        AskProjectService ask = new AskProjectService(ws, intel, ollama);
        Map<String, Object> out = ask.ask("onde esta o metodo add?");

        assertEquals("Resposta com referencia Calc.java:1", out.get("answer"));
        assertNotNull(out.get("references"));
        String refs = String.valueOf(out.get("referencesText"));
        assertTrue(refs.contains("Calc.java"));
        assertTrue(refs.contains("add"));
    }
}
