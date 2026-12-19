package com.noturno.util;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

public class PathValidator {

    public static Path safeResolve(Path base, String userPath) {
        if (userPath == null || userPath.trim().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "path is required");
        }
        Path baseNormalized = base.toAbsolutePath().normalize();
        Path resolved = baseNormalized.resolve(userPath).normalize();

        if (!resolved.startsWith(baseNormalized)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid path: path traversal detected");
        }

        Path realBase;
        try {
            realBase = Files.exists(baseNormalized) ? baseNormalized.toRealPath() : baseNormalized;
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid path: " + e.getMessage());
        }

        // Valida o destino E cada diretorio-pai existente: quando o arquivo final ainda
        // nao existe, um pai pode ser symlink apontando para fora do workspace e
        // Files.createDirectories() o seguiria.
        Path current = resolved;
        while (current != null && current.startsWith(baseNormalized)) {
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                try {
                    Path real = current.toRealPath();
                    if (!real.startsWith(realBase)) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                "Invalid path: symlink escape detected");
                    }
                } catch (IOException e) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid path: " + e.getMessage());
                }
            }
            if (current.equals(baseNormalized)) break;
            current = current.getParent();
        }

        if (Files.exists(resolved)) {
            try {
                return resolved.toRealPath();
            } catch (IOException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid path: " + e.getMessage());
            }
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
