package com.noturno.nci;

import com.noturno.intelligence.JavaAnalyzer;
import com.noturno.intelligence.ProjectIndexStore;
import com.noturno.intelligence.TextAnalyzer;
import com.noturno.nci.model.NciAnalysisMetadata;
import com.noturno.nci.model.NciFileIndex;
import com.noturno.nci.model.NciSymbolIndex;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NciServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldBuildIndexesAndMetadata() throws Exception {
        Files.createDirectories(tempDir.resolve("src/main/java"));
        Files.write(tempDir.resolve("src/main/java/Calculator.java"),
                ("public class Calculator {\n"
                        + "  public int add(int a, int b) { return a + b; }\n"
                        + "}\n").getBytes("UTF-8"));
        Files.write(tempDir.resolve("pom.xml"),
                "<project><properties><java.version>1.8</java.version></properties></project>".getBytes("UTF-8"));

        NciService service = service();
        Map<String, Object> status = service.analyze(true);

        assertEquals(Boolean.TRUE, status.get("analyzed"));
        NciFileIndex files = service.files();
        assertEquals(2, files.fileCount);
        assertTrue(files.symbolCount >= 2);

        NciSymbolIndex symbols = service.store.loadSymbols(tempDir);
        assertNotNull(symbols);
        assertTrue(symbols.symbols.size() >= 2);
        NciAnalysisMetadata metadata = service.store.loadMetadata(tempDir);
        assertNotNull(metadata);
        assertEquals(2, metadata.coverage.filesEligible);
        assertTrue(metadata.coverage.symbolsFound >= 2);

        List<?> technologies = (List<?>) status.get("technologies");
        assertTrue(technologies.size() >= 2);
    }

    @Test
    void shouldIncrementalReuseUnchangedFiles() throws Exception {
        Path javaFile = tempDir.resolve("App.java");
        Files.write(javaFile, "public class App { public void run() {} }".getBytes("UTF-8"));

        NciService service = service();
        service.analyze(true);
        NciFileIndex first = service.files();
        long firstGenerated = first.generatedAt;

        Thread.sleep(5);
        Map<String, Object> status = service.analyze(false);
        assertEquals(Boolean.TRUE, status.get("analyzed"));
        NciFileIndex second = service.files();
        assertTrue(second.generatedAt >= firstGenerated);
        assertEquals(first.fileCount, second.fileCount);
        assertEquals(first.symbolCount, second.symbolCount);
    }

    private NciService service() {
        NciTestSupport.WorkspaceSupport support = NciTestSupport.support(tempDir);
        return new NciService(support.workspace, new NciScanner(support.workspace, new NciTechnologyDetector()),
                new NciIndexStore(new ProjectIndexStore()),
                new JavaAnalyzer(), new TextAnalyzer(), new NciGraphBuilder(), support.config);
    }
}
