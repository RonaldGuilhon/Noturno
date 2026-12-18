package com.ide_llm.nci;

import com.ide_llm.intelligence.LanguageDetector;
import com.ide_llm.nci.model.NciConstants;
import com.ide_llm.nci.model.NciScanSnapshot;
import com.ide_llm.nci.model.NciTechnology;
import com.ide_llm.service.WorkspaceService;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Scanner Fase 1: descobre arquivos elegiveis e tecnologias sem tocar nos fontes. */
@Component
public class NciScanner {

    private static final Set<String> EXCLUDED_DIRS = new HashSet<String>(Arrays.asList(
            "target", "build", "bin", "dist", "out", "classes", "node_modules",
            "vendor", "__pycache__", "venv", ".venv", ".idea", ".gradle", ".mvn",
            "data", "logs", "tmp", "temp", "cache", "coverage", ".git", ".nocturne"
    ));

    private static final Set<String> BINARY_EXT = new HashSet<String>(Arrays.asList(
            "png", "jpg", "jpeg", "gif", "webp", "ico", "bmp", "pdf", "zip", "jar",
            "war", "ear", "class", "exe", "dll", "so", "dylib", "mp3", "mp4", "avi",
            "mov", "woff", "woff2", "ttf", "otf", "eot", "db", "bin", "dat", "7z",
            "gz", "tar", "rar", "h2", "lock"
    ));

    private static final Set<String> IMPORTANT_NAMES = new HashSet<String>(Arrays.asList(
            "pom.xml", "build.gradle", "settings.gradle", "package.json", "package-lock.json",
            "requirements.txt", "pyproject.toml", "Dockerfile", "docker-compose.yml",
            "docker-compose.yaml", "application.properties", "application.yml", "application.yaml",
            "Makefile", "makefile", ".env", ".env.example", "Jenkinsfile"
    ));

    private final WorkspaceService workspaceService;
    private final NciTechnologyDetector technologyDetector;

    public NciScanner(WorkspaceService workspaceService, NciTechnologyDetector technologyDetector) {
        this.workspaceService = workspaceService;
        this.technologyDetector = technologyDetector;
    }

    public NciScanSnapshot scan() {
        final NciScanSnapshot snapshot = new NciScanSnapshot();
        final Path root = workspaceService.getWorkspaceRoot();
        if (root == null || !Files.isDirectory(root)) return snapshot;

        final int[] ignored = new int[1];
        final int[] unsupported = new int[1];

        try {
            Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (dir.equals(root)) return FileVisitResult.CONTINUE;
                    if (snapshot.files.size() >= NciConstants.MAX_FILES) return FileVisitResult.TERMINATE;
                    String name = dir.getFileName() == null ? "" : dir.getFileName().toString();
                    if (name.startsWith(".") || EXCLUDED_DIRS.contains(name.toLowerCase(Locale.ROOT))) {
                        ignored[0]++;
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (snapshot.files.size() >= NciConstants.MAX_FILES) return FileVisitResult.TERMINATE;
                    if (!attrs.isRegularFile()) return FileVisitResult.CONTINUE;

                    snapshot.filesFound++;
                    String name = file.getFileName() == null ? "" : file.getFileName().toString();
                    boolean important = IMPORTANT_NAMES.contains(name);
                    if (name.startsWith(".") && !important) {
                        ignored[0]++;
                        return FileVisitResult.CONTINUE;
                    }
                    if (attrs.size() <= 0) {
                        unsupported[0]++;
                        return FileVisitResult.CONTINUE;
                    }

                    String ext = extensionOf(name);
                    if (!important && BINARY_EXT.contains(ext)) {
                        unsupported[0]++;
                        return FileVisitResult.CONTINUE;
                    }

                    String language = LanguageDetector.detect(name);
                    if ("unknown".equals(language)) {
                        if (!important) {
                            unsupported[0]++;
                            return FileVisitResult.CONTINUE;
                        }
                        language = "configuration";
                    }

                    boolean tooLarge = attrs.size() > NciConstants.MAX_FILE_BYTES;
                    String rel = root.relativize(file).toString().replace('\\', '/');
                    snapshot.files.add(new NciScanSnapshot.ScannedFile(rel, language, attrs.size(), true, tooLarge));
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    unsupported[0]++;
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            // mantem o que ja foi coletado
        }

        List<NciScanSnapshot.ScannedFile> files = snapshot.files;
        files.sort(new Comparator<NciScanSnapshot.ScannedFile>() {
            @Override
            public int compare(NciScanSnapshot.ScannedFile a, NciScanSnapshot.ScannedFile b) {
                return a.path.compareToIgnoreCase(b.path);
            }
        });
        snapshot.filesIgnored = ignored[0];
        snapshot.filesUnsupported = unsupported[0];
        return snapshot;
    }

    public List<NciTechnology> detectTechnologies(NciScanSnapshot snapshot) {
        return technologyDetector.detect(workspaceService.getWorkspaceRoot(), snapshot);
    }

    public List<String> exclusions() {
        String[] out = EXCLUDED_DIRS.toArray(new String[EXCLUDED_DIRS.size()]);
        Arrays.sort(out);
        return Arrays.asList(out);
    }

    private static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
    }
}
