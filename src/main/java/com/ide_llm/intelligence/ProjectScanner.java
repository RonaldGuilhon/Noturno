package com.ide_llm.intelligence;

import com.ide_llm.service.WorkspaceService;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Varre o workspace respeitando exclusões (build, target, .git, node_modules...),
 * limites de tamanho e quantidade de arquivos.
 */
@Service
public class ProjectScanner {

    public static final int MAX_FILE_BYTES = 1024 * 1024; // 1 MB
    public static final int MAX_FILES = 8000;

    private static final Set<String> EXCLUDED_DIRS = new HashSet<String>(Arrays.asList(
            "target", "build", "bin", "dist", "out", "classes", "node_modules",
            "vendor", "__pycache__", "venv", ".venv", ".idea", ".gradle", ".mvn",
            "data", "logs", "tmp", "temp", "cache", ".nocturne", "coverage"
    ));

    private static final Set<String> BINARY_EXT = new HashSet<String>(Arrays.asList(
            "png", "jpg", "jpeg", "gif", "webp", "ico", "bmp", "pdf", "zip", "jar",
            "war", "ear", "class", "exe", "dll", "so", "dylib", "mp3", "mp4", "avi",
            "mov", "woff", "woff2", "ttf", "otf", "eot", "db", "bin", "dat", "7z",
            "gz", "tar", "rar", "h2", "lock"
    ));

    public static class ScannedFile {
        public final String path;
        public final String language;
        public final long sizeBytes;

        public ScannedFile(String path, String language, long sizeBytes) {
            this.path = path;
            this.language = language;
            this.sizeBytes = sizeBytes;
        }
    }

    private final WorkspaceService workspaceService;

    public ProjectScanner(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    public List<ScannedFile> scan() {
        final List<ScannedFile> result = new ArrayList<ScannedFile>();
        final Path root = workspaceService.getWorkspaceRoot();
        if (root == null || !Files.isDirectory(root)) return result;

        try {
            Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (dir.equals(root)) return FileVisitResult.CONTINUE;
                    if (result.size() >= MAX_FILES) return FileVisitResult.TERMINATE;
                    String name = dir.getFileName() == null ? "" : dir.getFileName().toString();
                    if (name.startsWith(".") || EXCLUDED_DIRS.contains(name.toLowerCase(Locale.ROOT))) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (result.size() >= MAX_FILES) return FileVisitResult.TERMINATE;
                    if (!attrs.isRegularFile()) return FileVisitResult.CONTINUE;
                    String name = file.getFileName() == null ? "" : file.getFileName().toString();
                    if (name.startsWith(".")) return FileVisitResult.CONTINUE;
                    if (attrs.size() <= 0 || attrs.size() > MAX_FILE_BYTES) return FileVisitResult.CONTINUE;
                    String ext = extensionOf(name);
                    if (BINARY_EXT.contains(ext)) return FileVisitResult.CONTINUE;
                    String language = LanguageDetector.detect(name);
                    if ("unknown".equals(language)) return FileVisitResult.CONTINUE;
                    String rel = root.relativize(file).toString().replace('\\', '/');
                    result.add(new ScannedFile(rel, language, attrs.size()));
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            // mantém o que já foi coletado
        }

        result.sort(new Comparator<ScannedFile>() {
            @Override
            public int compare(ScannedFile a, ScannedFile b) {
                return a.path.compareToIgnoreCase(b.path);
            }
        });
        return result;
    }

    private static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
    }
}
