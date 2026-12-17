package com.ide_llm.intelligence;

import com.ide_llm.config.OllamaConfig;
import com.ide_llm.model.ChatRequest;
import com.ide_llm.model.ChatResponse;
import com.ide_llm.service.OllamaService;
import com.ide_llm.service.WorkspaceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class InsightServiceTest {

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
    void shouldCacheInsightByHash() throws Exception {
        Files.write(tempDir.resolve("Hello.java"), "public class Hello { void hi(){} }".getBytes());
        final AtomicInteger calls = new AtomicInteger(0);

        OllamaService ollama = new OllamaService(new OllamaConfig() {
            @Override public String getWorkspaceRoot() { return tempDir.toString(); }
            @Override public String getTrashRoot() { return tempDir.toString(); }
            @Override public String getUrl() { return "http://localhost:11434"; }
            @Override public String getModel() { return "qwen2.5-coder:7b"; }
            @Override public int getTimeout() { return 120; }
            @Override public String getApiKey() { return "test"; }
        }) {
            @Override
            public ChatResponse chat(ChatRequest request) {
                calls.incrementAndGet();
                return new ChatResponse("explicacao", Collections.<String>emptyList());
            }
        };

        InsightService service = new InsightService(workspaceService(), ollama);
        Map<String, Object> a = service.explain("Hello.java", "public class Hello {}", "Explique");
        Map<String, Object> b = service.explain("Hello.java", "public class Hello {}", "Explique");

        assertEquals(Boolean.FALSE, a.get("cached"));
        assertEquals(Boolean.TRUE, b.get("cached"));
        assertEquals("explicacao", b.get("answer"));
        assertEquals(1, calls.get());
        assertTrue(Files.exists(tempDir.resolve(".nocturne").resolve("cache").resolve("insights")));
    }
}
