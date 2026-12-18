package com.noturno.service;

import com.noturno.config.OllamaConfig;
import com.noturno.model.FileRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class WorkspaceServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldListEmptyWorkspace() {
        OllamaConfig config = new OllamaConfig() {
            @Override public String getWorkspaceRoot() { return tempDir.toString(); }
            @Override public String getTrashRoot() { return tempDir.resolveSibling(tempDir.getFileName() + "-trash").toString(); }
            @Override public String getUrl() { return "http://localhost:11434"; }
            @Override public String getModel() { return "qwen2.5-coder:7b"; }
            @Override public int getTimeout() { return 120; }
            @Override public String getApiKey() { return "test"; }
        };
        WorkspaceService service = new WorkspaceService(config);
        assertTrue(service.listWorkspace().isEmpty());
    }

    @Test
    void shouldWriteAndReadFile() throws Exception {
        OllamaConfig config = new OllamaConfig() {
            @Override public String getWorkspaceRoot() { return tempDir.toString(); }
            @Override public String getTrashRoot() { return tempDir.resolveSibling(tempDir.getFileName() + "-trash").toString(); }
            @Override public String getUrl() { return "http://localhost:11434"; }
            @Override public String getModel() { return "qwen2.5-coder:7b"; }
            @Override public int getTimeout() { return 120; }
            @Override public String getApiKey() { return "test"; }
        };
        WorkspaceService service = new WorkspaceService(config);

        FileRequest request = new FileRequest();
        request.setPath("test/hello.txt");
        request.setContent("Hello World");
        service.writeFile(request);

        String content = service.readFile("test/hello.txt");
        assertEquals("Hello World", content);
    }
}