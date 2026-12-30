package com.noturno.service;

import com.noturno.config.OllamaConfig;
import com.noturno.model.FileRequest;
import com.noturno.model.RenameRequest;
import com.noturno.model.WorkspaceItem;
import com.noturno.util.FileSystemUtils;
import com.noturno.util.PathValidator;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

@Service
public class WorkspaceService {

    /** Pastas de build/dependencias ignoradas na varredura do workspace. */
    private static final Set<String> IGNORED_DIRS = new HashSet<>(Arrays.asList(
            "target", "node_modules", "build", "dist", "out", ".git"));

    private volatile Path workspaceRoot;
    private final Path trashRoot;
    private volatile boolean legacyMetadataMigrated = false;

    public WorkspaceService(OllamaConfig config) {
        this.workspaceRoot = Paths.get(config.getWorkspaceRoot()).toAbsolutePath().normalize();
        this.trashRoot = Paths.get(config.getTrashRoot()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(workspaceRoot);
            Files.createDirectories(trashRoot);
        } catch (IOException e) {
            throw new RuntimeException("Cannot create workspace directories", e);
        }
    }

    public Path getWorkspaceRoot() {
        if (!legacyMetadataMigrated) migrateLegacyMetadataDir(workspaceRoot);
        return workspaceRoot;
    }

    /** Migra a pasta de metadados antiga .nocturne para .noturno (uma unica vez). */
    private void migrateLegacyMetadataDir(Path root) {
        if (root == null) return;
        try {
            Path legacy = root.resolve(".nocturne");
            Path current = root.resolve(".noturno");
            if (Files.isDirectory(legacy) && !Files.exists(current)) {
                Files.move(legacy, current);
            }
            legacyMetadataMigrated = true;
        } catch (Exception ignored) {
            // pasta bloqueada: tenta novamente na proxima chamada
        }
    }

    public synchronized void setWorkspaceRoot(String newRoot) {
        if (newRoot == null || newRoot.trim().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "path is required");
        }
        Path p = Paths.get(newRoot).toAbsolutePath().normalize();
        if (!Files.exists(p) || !Files.isDirectory(p)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Directory does not exist: " + p);
        }
        this.workspaceRoot = p;
        this.legacyMetadataMigrated = false;
    }

    public List<WorkspaceItem> listWorkspace() {
        List<WorkspaceItem> items = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(workspaceRoot)) {
            stream.filter(p -> !p.equals(workspaceRoot))
                  .filter(p -> !isIgnoredRelativePath(workspaceRoot.relativize(p)))
                  .forEach(p -> {
                      String rel = workspaceRoot.relativize(p).toString();
                      items.add(new WorkspaceItem(
                              rel.replace("\\", "/"),
                              Files.isDirectory(p) ? "folder" : "file"
                      ));
                  });
        } catch (IOException e) {
            throw new RuntimeException("Cannot read workspace", e);
        }
        items.sort((a, b) -> {
            int typeCompare = b.getType().compareTo(a.getType());
            if (typeCompare != 0) return typeCompare;
            return a.getPath().compareToIgnoreCase(b.getPath());
        });
        return items;
    }

    /** Lista caminhos relativos de arquivos do workspace (ignora dirs ocultos/build), para quick-open. */
    public List<String> listFilePaths() {
        List<String> files = new ArrayList<String>();
        try (Stream<Path> stream = Files.walk(workspaceRoot)) {
            stream.filter(p -> !p.equals(workspaceRoot))
                  .filter(p -> Files.isRegularFile(p))
                  .filter(p -> !isIgnoredRelativePath(workspaceRoot.relativize(p)))
                  .forEach(p -> files.add(workspaceRoot.relativize(p).toString().replace("\\", "/")));
        } catch (IOException e) {
            throw new RuntimeException("Cannot read workspace", e);
        }
        java.util.Collections.sort(files, String.CASE_INSENSITIVE_ORDER);
        return files;
    }

    static boolean isIgnoredRelativePath(Path relativePath) {
        for (Path segment : relativePath) {
            String name = segment.toString();
            // ignora pastas ocultas e pastas de build/dependencias em qualquer nivel (exceto .noturno)
            if (".noturno".equals(name)) continue;
            if (name.startsWith(".") || IGNORED_DIRS.contains(name)) return true;
        }
        return false;
    }

    public String readFile(String path) {
        Path safePath = PathValidator.safeResolve(workspaceRoot, path);
        if (!Files.exists(safePath) || !Files.isRegularFile(safePath)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found");
        }
        try {
            return new String(Files.readAllBytes(safePath), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot read file: " + e.getMessage());
        }
    }

    public void writeFile(FileRequest request) {
        if (request.getPath() == null || request.getPath().trim().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "path is required");
        }
        Path safePath = PathValidator.safeResolve(workspaceRoot, request.getPath());
        try {
            Files.createDirectories(safePath.getParent());
            String content = request.getContent() == null ? "" : request.getContent();
            Files.write(safePath, content.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Cannot write file: " + e.getMessage());
        }
    }

    /** Cria uma pasta (e pais) dentro do workspace. */
    public void createDirectory(String path) {
        if (path == null || path.trim().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "path is required");
        }
        Path safePath = PathValidator.safeResolve(workspaceRoot, path);
        try {
            Files.createDirectories(safePath);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "Cannot create directory: " + e.getMessage());
        }
    }

    public void deleteFile(String path) {
        Path safePath = PathValidator.safeResolve(workspaceRoot, path);
        if (!Files.exists(safePath)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found");
        }
        try {
            if (Files.isDirectory(safePath)) {
                FileSystemUtils.deleteRecursively(safePath);
            } else {
                Files.delete(safePath);
            }
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Cannot delete file: " + e.getMessage());
        }
    }

    public void removeFromWorkspace(String path) {
        Path safePath = PathValidator.safeResolve(workspaceRoot, path);
        if (!Files.exists(safePath)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found");
        }
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS"));
        String trashName = timestamp + "_" + safePath.getFileName().toString();
        Path trashDest = trashRoot.resolve(trashName);
        try {
            Files.move(safePath, trashDest, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Cannot move to trash: " + e.getMessage());
        }
    }

    public void renameFile(RenameRequest request) {
        Path oldSafe = PathValidator.safeResolve(workspaceRoot, request.getOldPath());
        Path newSafe = PathValidator.safeResolve(workspaceRoot, request.getNewPath());

        if (!Files.exists(oldSafe)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "File not found");
        }
        if (Files.exists(newSafe)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Destination already exists");
        }
        try {
            Files.createDirectories(newSafe.getParent());
            Files.move(oldSafe, newSafe);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Cannot rename: " + e.getMessage());
        }
    }

    public void applyChanges(List<FileChangeRequest> changes) {
        for (FileChangeRequest change : changes) {
            if (change.getPath() == null || change.getPath().trim().isEmpty()) continue;
            Path safePath = PathValidator.safeResolve(workspaceRoot, change.getPath());
            try {
                Files.createDirectories(safePath.getParent());
                String content = change.getContent() == null ? "" : change.getContent();
                Files.write(safePath, content.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                        "Cannot apply changes to " + change.getPath() + ": " + e.getMessage());
            }
        }
    }

    public static class FileChangeRequest {
        private String path;
        private String content;
        public String getPath() { return path; }
        public void setPath(String path) { this.path = path; }
        public String getContent() { return content; }
        public void setContent(String content) { this.content = content; }
    }
}
