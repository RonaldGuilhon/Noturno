package com.noturno.config;

import javax.annotation.PostConstruct;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;
import java.nio.file.Paths;

@Configuration
public class AppConfig {

    private final OllamaConfig ollamaConfig;

    public AppConfig(OllamaConfig ollamaConfig) {
        this.ollamaConfig = ollamaConfig;
    }

    @PostConstruct
    public void init() {
        Path workspace = Paths.get(ollamaConfig.getWorkspaceRoot());
        Path trash = Paths.get(ollamaConfig.getTrashRoot());
        workspace.toFile().mkdirs();
        trash.toFile().mkdirs();
    }
}
