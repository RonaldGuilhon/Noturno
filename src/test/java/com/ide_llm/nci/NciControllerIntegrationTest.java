package com.ide_llm.nci;

import com.ide_llm.service.OllamaService;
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

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class NciControllerIntegrationTest {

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
                ("public class Hello { public String hi(){ return \"hi\"; } }").getBytes("UTF-8"));
    }

    @Test
    void endpointsRequireApiKey() throws Exception {
        mockMvc.perform(get("/nci/status"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void scanStatusFilesSymbolsAndTechnologies() throws Exception {
        mockMvc.perform(post("/nci/scan")
                        .header("X-API-KEY", "test-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"full\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analyzed").value(true));

        mockMvc.perform(get("/nci/status").header("X-API-KEY", "test-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.projectId").exists())
                .andExpect(jsonPath("$.symbolCount").exists());

        mockMvc.perform(get("/nci/files").header("X-API-KEY", "test-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileCount").value(1));

        mockMvc.perform(get("/nci/symbols").param("q", "hi").header("X-API-KEY", "test-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").exists());

        mockMvc.perform(get("/nci/technologies").header("X-API-KEY", "test-key"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/nci/references").header("X-API-KEY", "test-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.edgeCount").exists());

        mockMvc.perform(get("/nci/call-graph").header("X-API-KEY", "test-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nodeCount").exists());

        mockMvc.perform(get("/nci/dependencies").header("X-API-KEY", "test-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dependencyCount").exists());

        mockMvc.perform(get("/nci/database-map").header("X-API-KEY", "test-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").exists());

        mockMvc.perform(get("/nci/coverage").header("X-API-KEY", "test-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.filesAnalyzed").value(1))
                .andExpect(jsonPath("$.referencesFound").exists())
                .andExpect(jsonPath("$.dependenciesFound").exists());
    }

    @Test
    void docsEndpointsRequireApiKey() throws Exception {
        mockMvc.perform(post("/nci/docs/generate"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/nci/docs/tree"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/nci/docs/content").param("path", "analysis/INDEX.md"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void generateDocsTreeAndContent() throws Exception {
        mockMvc.perform(post("/nci/scan")
                        .header("X-API-KEY", "test-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"full\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analyzed").value(true));

        mockMvc.perform(post("/nci/docs/generate")
                        .header("X-API-KEY", "test-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"full\":true,\"ai\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.generated").value(true))
                .andExpect(jsonPath("$.docCount").exists())
                .andExpect(jsonPath("$.validationValid").value(true));

        mockMvc.perform(get("/nci/docs/status").header("X-API-KEY", "test-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.generated").value(true))
                .andExpect(jsonPath("$.docCount").exists());

        mockMvc.perform(get("/nci/docs/tree").header("X-API-KEY", "test-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].path").exists());

        mockMvc.perform(get("/nci/docs/content")
                        .param("path", "analysis/INDEX.md")
                        .header("X-API-KEY", "test-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.found").value(true))
                .andExpect(jsonPath("$.content").exists());

        mockMvc.perform(get("/nci/docs/content")
                        .param("path", "../workspace/secret.txt")
                        .header("X-API-KEY", "test-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.found").value(false));
    }
}
