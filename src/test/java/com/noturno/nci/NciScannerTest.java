package com.noturno.nci;

import com.noturno.nci.model.NciConstants;
import com.noturno.nci.model.NciScanSnapshot;
import com.noturno.nci.model.NciTechnology;
import com.noturno.service.WorkspaceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NciScannerTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldScanEligibleFilesAndSkipBuildArtifacts() throws Exception {
        Files.write(tempDir.resolve("Calculator.java"),
                "public class Calculator {}".getBytes());
        Files.write(tempDir.resolve("pom.xml"),
                ("<project><properties><java.version>1.8</java.version></properties>"
                        + "<dependency>spring-boot-starter-web</dependency></project>").getBytes());
        Files.write(tempDir.resolve("application.properties"),
                "spring.datasource.url=jdbc:h2:file:./data/test".getBytes());
        Files.createDirectories(tempDir.resolve("target"));
        Files.write(tempDir.resolve("target/Ignored.java"), "class Ignored {}".getBytes());
        Files.write(tempDir.resolve("logo.png"), new byte[]{1, 2, 3});

        WorkspaceService ws = NciTestSupport.workspace(tempDir);
        NciScanner scanner = new NciScanner(ws, new NciTechnologyDetector());
        NciScanSnapshot snapshot = scanner.scan();

        assertNotNull(snapshot);
        assertTrue(containsPath(snapshot, "Calculator.java"));
        assertTrue(containsPath(snapshot, "pom.xml"));
        assertTrue(containsPath(snapshot, "application.properties"));
        assertFalse(containsPath(snapshot, "target/Ignored.java"));
        assertFalse(containsPath(snapshot, "logo.png"));
        assertTrue(snapshot.filesIgnored >= 1);
        assertTrue(snapshot.filesUnsupported >= 1);

        List<NciTechnology> tech = scanner.detectTechnologies(snapshot);
        assertTrue(hasName(tech, "Maven"));
        assertTrue(hasName(tech, "Spring Boot"));
        assertTrue(hasName(tech, "H2"));
    }

    @Test
    void shouldMarkLargeTextFileAsPartialInsteadOfDroppingIt() throws Exception {
        byte[] big = new byte[NciConstants.MAX_FILE_BYTES + 10];
        java.util.Arrays.fill(big, (byte) 'a');
        Files.write(tempDir.resolve("big.txt"), big);

        WorkspaceService ws = NciTestSupport.workspace(tempDir);
        NciScanner scanner = new NciScanner(ws, new NciTechnologyDetector());
        NciScanSnapshot snapshot = scanner.scan();

        assertEquals(1, snapshot.files.size());
        assertTrue(snapshot.files.get(0).tooLarge);
        assertTrue(snapshot.files.get(0).eligible);
    }

    private static boolean containsPath(NciScanSnapshot snapshot, String path) {
        for (NciScanSnapshot.ScannedFile sf : snapshot.files) {
            if (sf.path.equals(path)) return true;
        }
        return false;
    }

    private static boolean hasName(List<NciTechnology> technologies, String name) {
        for (NciTechnology t : technologies) {
            if (name.equals(t.name)) return true;
        }
        return false;
    }
}
