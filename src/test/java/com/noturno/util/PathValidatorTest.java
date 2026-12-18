package com.noturno.util;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.*;

class PathValidatorTest {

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