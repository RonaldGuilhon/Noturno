package com.noturno.controller;

import com.noturno.model.ChatRequest;
import com.noturno.model.ChatResponse;
import com.noturno.service.OllamaService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class IntelligenceControllerIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private OllamaService ollamaService;

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("workspace.root", () -> tempDir.toString());
        registry.add("workspace.trash", () -> tempDir.resolve(".trash").toString());
        registry.add("ide.llm.api.key", () -> "test-key");
    }

    @BeforeEach
    void setup() throws Exception {
        Files.createDirectories(tempDir);
        Files.write(tempDir.resolve("Hello.java"),
                ("public class Hello { public String hi(){ return \"hi\"; } }").getBytes());
        when(ollamaService.chat(any(ChatRequest.class)))
                .thenReturn(new ChatResponse("ok", Collections.<String>emptyList()));
    }

    @Test
    void scanStatusSearchAndAsk() throws Exception {
        mockMvc.perform(post("/intelligence/scan")
                        .header("X-API-KEY", "test-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"full\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analyzed").value(true));

        mockMvc.perform(get("/intelligence/status").header("X-API-KEY", "test-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileCount").value(1));

        mockMvc.perform(get("/intelligence/search").param("q","hi").header("X-API-KEY", "test-key"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/intelligence/ask")
                        .header("X-API-KEY", "test-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"onde esta hi?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer").value("ok"))
                .andExpect(jsonPath("$.referencesText").exists());
    }
}
