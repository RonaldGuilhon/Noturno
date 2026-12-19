package com.noturno.util;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.*;

class PathValidatorTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldBlockEmptyPath() {
        Path base = Paths.get("workspace-test-root").toAbsolutePath().normalize();
        assertThrows(ResponseStatusException.class, () -> PathValidator.safeResolve(base, "  "));
        assertThrows(ResponseStatusException.class, () -> PathValidator.safeResolve(base, null));
    }

    @Test
    void shouldBlockSymlinkParentEscapeEvenWhenTargetDoesNotExist() throws IOException {
        Path base = tempDir.resolve("workspace");
        Files.createDirectories(base);
        Path outside = tempDir.resolve("outside");
        Files.createDirectories(outside);
        try {
            Files.createSymbolicLink(base.resolve("link"), outside);
        } catch (IOException | UnsupportedOperationException e) {
            Assumptions.assumeTrue(false, "symlink nao suportado neste ambiente: " + e.getMessage());
            return;
        }

        // O arquivo final nao existe, mas o diretorio-pai 'link' aponta para fora.
        assertThrows(ResponseStatusException.class,
                () -> PathValidator.safeResolve(base, "link/novo/arquivo.txt"));
    }

    @Test
    void shouldAllowValidRelativePath() {
        Path base = Paths.get("workspace-test-root").toAbsolutePath().normalize();
        Path result = PathValidator.safeResolve(base, "src/main/java/File.java");
        assertEquals(base.resolve("src/main/java/File.java").normalize(), result);
    }

    @Test
    void shouldBlockPathTraversal() {
        Path base = Paths.get("workspace-test-root").toAbsolutePath().normalize();
        assertThrows(ResponseStatusException.class, () -> {
            PathValidator.safeResolve(base, "../../etc/passwd");
        });
    }

    @Test
    void shouldBlockAbsolutePathOutsideWorkspace() {
        Path base = Paths.get("workspace-test-root").toAbsolutePath().normalize();
        assertThrows(ResponseStatusException.class, () -> {
            PathValidator.safeResolve(base, "/etc/passwd");
        });
    }

    @Test
    void shouldValidateFileName() {
        assertTrue(PathValidator.isValidFileName("file.java"));
        assertFalse(PathValidator.isValidFileName("folder/file.java"));
        assertFalse(PathValidator.isValidFileName(null));
        assertFalse(PathValidator.isValidFileName(""));
        assertFalse(PathValidator.isValidFileName(".."));
        assertFalse(PathValidator.isValidFileName("../etc/passwd"));
        assertFalse(PathValidator.isValidFileName("file<name>.java"));
    }
}