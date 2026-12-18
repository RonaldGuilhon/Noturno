package com.noturno.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OllamaConfig {

    @Value("${ollama.url:http://localhost:11434}")
    private String url;

    @Value("${ollama.model:qwen2.5-coder:7b}")
    private String model;

    @Value("${ollama.timeout:120}")
    private int timeout;

    @Value("${ide.llm.api.key:change-me-in-production}")
    private String apiKey;

    @Value("${workspace.root:${user.home}/noturno_workspace}")
    private String workspaceRoot;

    @Value("${workspace.trash:${user.home}/.noturno_trash}")
    private String trashRoot;

    public String getUrl() { return url; }
    public String getModel() { return model; }
    public int getTimeout() { return timeout; }
    public String getApiKey() { return apiKey; }
    public String getWorkspaceRoot() { return workspaceRoot; }
    public String getTrashRoot() { return trashRoot; }
}
