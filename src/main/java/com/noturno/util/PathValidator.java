package com.noturno.util;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.nio.file.Paths;

public class PathValidator {

    public static Path safeResolve(Path base, String userPath) {
        Path baseNormalized = base.toAbsolutePath().normalize();
        Path resolved = baseNormalized.resolve(userPath).normalize();

        if (!resolved.startsWith(baseNormalized)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid path: path traversal detected");
        }
        return resolved;
    }

    public static boolean isValidFileName(String name) {
        if (name == null || name.trim().isEmpty()) return false;
        if (name.contains("..")) return false;
        if (name.contains("/") || name.contains("\\")) return false;
        return !name.matches(".*[<>:\"|?*].*");
    }
}
