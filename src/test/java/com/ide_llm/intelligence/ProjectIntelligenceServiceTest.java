package com.ide_llm.intelligence;

import com.ide_llm.config.OllamaConfig;
import com.ide_llm.intelligence.model.ProjectIndex;
import com.ide_llm.service.WorkspaceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ProjectIntelligenceServiceTest {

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
    void shouldScanJavaFileAndFindSymbols() throws Exception {
        Files.write(tempDir.resolve("Calculator.java"), (
                "public class Calculator {\n"
                + "    public int add(int a, int b) { return a + b; }\n"
                + "}\n").getBytes());

        WorkspaceService ws = workspaceService();
        ProjectScanner scanner = new ProjectScanner(ws);
        ProjectIndexStore store = new ProjectIndexStore();
        ProjectIntelligenceService service = new ProjectIntelligenceService(ws, scanner, store,
                new JavaAnalyzer(), new TextAnalyzer());

        ProjectIndex index = service.scan(false);

        assertNotNull(index);
        assertEquals(1, index.fileCount);
        assertEquals(1, index.analyzedFiles);
        assertTrue(index.symbolCount >= 2);

        Map<String, Object> status = service.status();
        assertEquals(Boolean.TRUE, status.get("analyzed"));
        assertEquals(Integer.valueOf(1), status.get("fileCount"));

        List<String> found = service.searchToStrings("add", 10);
        assertFalse(found.isEmpty());
        assertTrue(found.get(0).contains("add"));
    }

    @Test
    void shouldReindexIncrementallyByHash() throws Exception {
        Files.write(tempDir.resolve("A.java"), (
                "public class A {\n"
                + "    public void alpha() {}\n"
                + "}\n").getBytes());

        WorkspaceService ws = workspaceService();
        ProjectScanner scanner = new ProjectScanner(ws);
        ProjectIndexStore store = new ProjectIndexStore();
        ProjectIntelligenceService service = new ProjectIntelligenceService(ws, scanner, store,
                new JavaAnalyzer(), new TextAnalyzer());

        ProjectIndex first = service.scan(false);
        assertEquals(1, first.fileCount);
        assertTrue(service.searchToStrings("alpha", 10).stream().anyMatch(x -> x.contains("alpha")));
        assertFalse(service.searchToStrings("beta", 10).stream().anyMatch(x -> x.contains("beta")));

        // Change file: should detect new symbol on incremental scan.
        Files.write(tempDir.resolve("A.java"), (
                "public class A {\n"
                + "    public void alpha() {}\n"
                + "    public void beta() {}\n"
                + "}\n").getBytes());

        ProjectIndex second = service.scan(false);
        assertEquals(1, second.fileCount);
        assertTrue(service.searchToStrings("beta", 10).stream().anyMatch(x -> x.contains("beta")));

        // Add new file: incremental scan should include it without full reset.
        Files.write(tempDir.resolve("B.java"), (
                "public class B {\n"
                + "    public void gamma() {}\n"
                + "}\n").getBytes());
        ProjectIndex third = service.scan(false);
        assertEquals(2, third.fileCount);
        assertTrue(service.searchToStrings("alpha", 10).stream().anyMatch(x -> x.contains("alpha")));
        assertTrue(service.searchToStrings("gamma", 10).stream().anyMatch(x -> x.contains("gamma")));

        // Remove file: index should reflect removal.
        Files.deleteIfExists(tempDir.resolve("B.java"));
        ProjectIndex fourth = service.scan(false);
        assertEquals(1, fourth.fileCount);
        assertFalse(service.searchToStrings("gamma", 10).stream().anyMatch(x -> x.contains("gamma")));
    }

    @Test
    void shouldHandleEmptyWorkspace() {
        WorkspaceService ws = workspaceService();
        ProjectScanner scanner = new ProjectScanner(ws);
        ProjectIndexStore store = new ProjectIndexStore();
        ProjectIntelligenceService service = new ProjectIntelligenceService(ws, scanner, store,
                new JavaAnalyzer(), new TextAnalyzer());

        ProjectIndex index = service.scan(false);
        assertNotNull(index);
        assertEquals(0, index.fileCount);
        assertEquals(0, index.symbolCount);
        assertEquals(Boolean.TRUE, service.status().get("analyzed"));
        assertTrue(service.searchToStrings("anything", 10).isEmpty());
    }

    @Test
    void shouldHandleManyFilesAndBinaryFiles() throws Exception {
        for (int i = 0; i < 30; i++) {
            Files.write(tempDir.resolve("C" + i + ".java"),
                    ("public class C" + i + " { public void m" + i + "(){} }").getBytes());
        }
        // binary/invalid utf-8 content should not crash scan
        byte[] bad = new byte[]{(byte)0xff, (byte)0xfe, 0x00, 0x01, 0x02};
        Files.write(tempDir.resolve("bad.java"), bad);

        WorkspaceService ws = workspaceService();
        ProjectScanner scanner = new ProjectScanner(ws);
        ProjectIndexStore store = new ProjectIndexStore();
        ProjectIntelligenceService service = new ProjectIntelligenceService(ws, scanner, store,
                new JavaAnalyzer(), new TextAnalyzer());

        ProjectIndex index = service.scan(false);
        assertNotNull(index);
        assertEquals(31, index.fileCount);
        assertTrue(index.symbolCount >= 30);
        Map<String, Object> status = service.status();
        assertEquals(Boolean.TRUE, status.get("analyzed"));
        assertFalse(service.searchToStrings("m10", 10).isEmpty());
    }
}
