package com.noturno.nci.docs;

import com.noturno.config.OllamaConfig;
import com.noturno.intelligence.JavaAnalyzer;
import com.noturno.intelligence.ProjectIndexStore;
import com.noturno.intelligence.TextAnalyzer;
import com.noturno.nci.NciGraphBuilder;
import com.noturno.nci.NciIndexStore;
import com.noturno.nci.NciScanner;
import com.noturno.nci.NciService;
import com.noturno.nci.NciTechnologyDetector;
import com.noturno.nci.model.NciManifest;
import com.noturno.service.WorkspaceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NciDocServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldGenerateInterlinkedDocsManifestAndReuseUnchangedOnIncremental() throws Exception {
        Path source = tempDir.resolve("App.java");
        Files.write(source,
                ("public class App {\n"
                        + "  public int add(int a, int b) { return a + b; }\n"
                        + "  public void run() { add(1, 2); }\n"
                        + "}\n").getBytes(StandardCharsets.UTF_8));
        Files.write(tempDir.resolve("application.properties"),
                "spring.datasource.password=secret123\n".getBytes(StandardCharsets.UTF_8));

        NciIndexStore store = new NciIndexStore(new ProjectIndexStore());
        NciService service = new NciService(
                new WorkspaceService(config()),
                new NciScanner(new WorkspaceService(config()), new NciTechnologyDetector()),
                store, new JavaAnalyzer(), new TextAnalyzer(), new NciGraphBuilder(), config());
        service.analyze(true);

        NciDocService docs = docService(store);
        Map<String, Object> first = docs.generate(false, false);

        assertEquals(Boolean.TRUE, first.get("generated"));
        assertTrue(((Number) first.get("docCount")).intValue() >= 23);
        assertTrue((Boolean) first.get("validationValid"), String.valueOf(first.get("validationIssues")));
        assertEquals(0, ((Number) first.get("written")).intValue() + ((Number) first.get("unchanged")).intValue()
                - ((Number) first.get("docCount")).intValue());

        Path noturno = tempDir.resolve(".noturno");
        assertTrue(Files.isRegularFile(noturno.resolve("analysis/INDEX.md")));
        assertTrue(Files.isRegularFile(noturno.resolve("files/java/App.java.md")));
        assertTrue(Files.isRegularFile(noturno.resolve("diagrams/CALL_GRAPH.md")));
        assertTrue(Files.isRegularFile(noturno.resolve("database/TABLES.md")));
        assertTrue(Files.isRegularFile(noturno.resolve("manifest.json")));

        String fileDoc = read(noturno.resolve("files/java/App.java.md"));
        assertTrue(fileDoc.contains("nci-id: file:App.java"));
        assertTrue(fileDoc.contains("## Símbolos"));
        assertTrue(fileDoc.contains("nci://symbol/"));
        assertTrue(fileDoc.contains("#L"));
        assertTrue(fileDoc.contains("Não identificado"));
        assertTrue(fileDoc.contains("](../"));
        assertFalse(fileDoc.contains("secret123"));

        String index = read(noturno.resolve("analysis/INDEX.md"));
        assertTrue(index.contains("[PROJECT_OVERVIEW](PROJECT_OVERVIEW.md)"));
        assertTrue(index.contains("## Cobertura"));

        NciManifest manifest = store.loadManifest(tempDir);
        assertNotNull(manifest);
        assertEquals(manifest.docCount, manifest.documents.size());
        assertEquals(0, manifest.staleCount);
        assertTrue(manifest.validationValid);

        Map<String, Object> second = docs.generate(false, false);
        assertEquals(0, ((Number) second.get("written")).intValue());
        assertEquals(((Number) first.get("docCount")).intValue(),
                ((Number) second.get("unchanged")).intValue());

        // alteracao do fonte: regenera apenas o documento daquele arquivo
        Files.write(source,
                ("public class App {\n"
                        + "  public int add(int a, int b) { return a + b; }\n"
                        + "  public void run() { add(1, 2); sub(); }\n"
                        + "  private void sub() {}\n"
                        + "}\n").getBytes(StandardCharsets.UTF_8));
        service.analyze(false);
        Map<String, Object> third = docs.generate(false, false);
        assertTrue(((Number) third.get("written")).intValue() >= 1);
        assertTrue((Boolean) third.get("validationValid"), String.valueOf(third.get("validationIssues")));

        // protecao contra path traversal
        assertNull(docs.content("../src/main/Application.java"));
        assertNotNull(docs.content("files/java/App.java.md"));
    }

    private NciDocService docService(NciIndexStore store) {
        NciSecretRedactor redactor = new NciSecretRedactor();
        NciAiExplainer explainer = new NciAiExplainer(null, config(), store, redactor, false);
        return new NciDocService(new WorkspaceService(config()), store,
                new NciMarkdownGenerator(redactor), explainer, new NciValidator(redactor));
    }

    private OllamaConfig config() {
        return new OllamaConfig() {
            @Override public String getWorkspaceRoot() { return tempDir.toString(); }
            @Override public String getTrashRoot() { return tempDir.resolveSibling(tempDir.getFileName() + "-trash").toString(); }
            @Override public String getUrl() { return "http://localhost:11434"; }
            @Override public String getModel() { return "qwen2.5-coder:7b"; }
            @Override public int getTimeout() { return 120; }
            @Override public String getApiKey() { return "test"; }
        };
    }

    private static String read(Path path) throws Exception {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }
}
