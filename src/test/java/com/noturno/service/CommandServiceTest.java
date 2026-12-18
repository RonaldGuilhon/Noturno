package com.noturno.service;

import com.noturno.config.OllamaConfig;
import com.noturno.model.ExecRequest;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

class CommandServiceTest {

    private final CommandService commandService = new CommandService(
        new WorkspaceService(new OllamaConfig() {
            @Override public String getWorkspaceRoot() {
                return System.getProperty("java.io.tmpdir");
            }
            @Override public String getUrl() { return "http://localhost:11434"; }
            @Override public String getModel() { return "qwen2.5-coder:7b"; }
            @Override public int getTimeout() { return 120; }
            @Override public String getApiKey() { return "test"; }
            @Override public String getTrashRoot() { return System.getProperty("java.io.tmpdir"); }
        })
    );

    @Test
    void shouldRejectBlockedCommand() {
        ExecRequest request = new ExecRequest();
        request.setCommand("rm -rf /tmp/test");

        assertThrows(ResponseStatusException.class, () -> {
            commandService.execute(request);
        });
    }

    @Test
    void shouldRejectNonAllowedCommand() {
        ExecRequest request = new ExecRequest();
        request.setCommand("format c:");

        assertThrows(ResponseStatusException.class, () -> {
            commandService.execute(request);
        });
    }

    @Test
    void shouldAllowSafeCommand() {
        ExecRequest request = new ExecRequest();
        request.setCommand("echo hello");

        CommandService.ExecResult result = commandService.execute(request);
        assertNotNull(result);
        assertTrue(result.getOutput().contains("hello"));
    }

    @Test
    void shouldRejectEmptyCommand() {
        ExecRequest request = new ExecRequest();
        request.setCommand("");

        assertThrows(ResponseStatusException.class, () -> {
            commandService.execute(request);
        });
    }
}