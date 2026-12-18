package com.noturno.nci;

import com.noturno.config.OllamaConfig;
import com.noturno.service.WorkspaceService;

import java.nio.file.Path;

final class NciTestSupport {

    static class WorkspaceSupport {
        final OllamaConfig config;
        final WorkspaceService workspace;

        WorkspaceSupport(OllamaConfig config, WorkspaceService workspace) {
            this.config = config;
            this.workspace = workspace;
        }
    }

    private NciTestSupport() {
    }

    static WorkspaceSupport support(Path tempDir) {
        OllamaConfig config = config(tempDir);
        return new WorkspaceSupport(config, new WorkspaceService(config));
    }

    static WorkspaceService workspace(Path tempDir) {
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

    static OllamaConfig config(Path tempDir) {
        return new OllamaConfig() {
            @Override public String getWorkspaceRoot() { return tempDir.toString(); }
            @Override public String getTrashRoot() { return tempDir.resolveSibling(tempDir.getFileName() + "-trash").toString(); }
            @Override public String getUrl() { return "http://localhost:11434"; }
            @Override public String getModel() { return "qwen2.5-coder:7b"; }
            @Override public int getTimeout() { return 120; }
            @Override public String getApiKey() { return "test"; }
        };
    }
}
