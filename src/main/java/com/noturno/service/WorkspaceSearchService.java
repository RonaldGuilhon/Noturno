package com.noturno.service;

import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

@Service
public class WorkspaceSearchService {

    public static final int MAX_FILE_BYTES = 1024 * 1024; // 1 MB
    public static final int DEFAULT_MAX_RESULTS = 200;
    public static final int MAX_RESULTS_LIMIT = 1000;
    public static final int MAX_FILES_SCANNED = 8000;

    private static final Set<String> EXCLUDED_DIRS = new HashSet<String>(Arrays.asList(
            "target", "build", "bin", "dist", "out", "classes", "node_modules",
            "vendor", "__pycache__", "venv", ".venv", ".idea", ".gradle", ".mvn",
            "data", "logs", "tmp", "temp", "cache", ".noturno", "coverage"
    ));

    private static final Set<String> BINARY_EXT = new HashSet<String>(Arrays.asList(
            "png", "jpg", "jpeg", "gif", "webp", "ico", "bmp", "pdf", "zip", "jar",
            "war", "ear", "class", "exe", "dll", "so", "dylib", "mp3", "mp4", "avi",
            "mov", "woff", "woff2", "ttf", "otf", "eot", "db", "bin", "dat", "7z",
            "gz", "tar", "rar", "h2", "lock"
    ));

    public static class SearchResponse {
        private final List<Map<String, Object>> results;
        private final boolean truncated;

        public SearchResponse(List<Map<String, Object>> results, boolean truncated) {
            this.results = results;
            this.truncated = truncated;
        }

        public List<Map<String, Object>> getResults() {
            return results;
        }

        public boolean isTruncated() {
            return truncated;
        }
    }

    private final WorkspaceService workspaceService;

    public WorkspaceSearchService(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    public List<Map<String, Object>> search(String query, boolean regex, String includeGlob, int maxResults) {
        return searchWithMeta(query, regex, includeGlob, maxResults).getResults();
    }

    public SearchResponse searchWithMeta(String query, boolean regex, String includeGlob, int maxResults) {
        final List<Map<String, Object>> results = new ArrayList<Map<String, Object>>();
        if (query == null || query.isEmpty()) {
            return new SearchResponse(results, false);
        }

        final int limit = normalizeMaxResults(maxResults);
        final Pattern pattern = buildPattern(query, regex);
        final PathMatcher globMatcher = buildGlobMatcher(includeGlob);

        final Path root = workspaceService.getWorkspaceRoot();
        if (root == null || !Files.isDirectory(root)) {
            return new SearchResponse(results, false);
        }
        final Path normalizedRoot = root.toAbsolutePath().normalize();
        final Path realRoot = realPathOrNull(normalizedRoot);
        if (realRoot == null) {
            return new SearchResponse(results, false);
        }

        final boolean[] truncated = new boolean[] { false };
        final int[] scannedFiles = new int[] { 0 };

        try {
            Files.walkFileTree(normalizedRoot, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (truncated[0]) return FileVisitResult.TERMINATE;
                    if (dir.equals(normalizedRoot)) return FileVisitResult.CONTINUE;
                    String name = dir.getFileName() == null ? "" : dir.getFileName().toString();
                    if (name.startsWith(".") || EXCLUDED_DIRS.contains(name.toLowerCase(Locale.ROOT))) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    if (Files.isSymbolicLink(dir)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    if (!isUnderRoot(dir, normalizedRoot, realRoot)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (truncated[0]) return FileVisitResult.TERMINATE;
                    if (scannedFiles[0] >= MAX_FILES_SCANNED) {
                        truncated[0] = true;
                        return FileVisitResult.TERMINATE;
                    }
                    if (!attrs.isRegularFile()) return FileVisitResult.CONTINUE;
                    if (Files.isSymbolicLink(file)) return FileVisitResult.CONTINUE;
                    String name = file.getFileName() == null ? "" : file.getFileName().toString();
                    if (name.startsWith(".")) return FileVisitResult.CONTINUE;
                    if (attrs.size() <= 0 || attrs.size() > MAX_FILE_BYTES) return FileVisitResult.CONTINUE;
                    String ext = extensionOf(name);
                    if (BINARY_EXT.contains(ext)) return FileVisitResult.CONTINUE;
                    if (!isUnderRoot(file, normalizedRoot, realRoot)) return FileVisitResult.CONTINUE;

                    Path rel;
                    try {
                        rel = normalizedRoot.relativize(file.toAbsolutePath().normalize());
                    } catch (Exception e) {
                        return FileVisitResult.CONTINUE;
                    }
                    if (rel.isAbsolute() || rel.toString().startsWith("..")) return FileVisitResult.CONTINUE;

                    String relPath = rel.toString().replace('\\', '/');
                    if (globMatcher != null && !matchesGlob(globMatcher, rel, name)) {
                        return FileVisitResult.CONTINUE;
                    }

                    scannedFiles[0]++;
                    scanFile(file, relPath, pattern, limit, results, truncated);
                    if (truncated[0]) return FileVisitResult.TERMINATE;
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            // retorna o que já foi coletado
        }

        return new SearchResponse(results, truncated[0]);
    }

    public List<Map<String, Object>> listFiles(String query, int maxResults) {
        final List<Map<String, Object>> results = new ArrayList<Map<String, Object>>();
        final int limit = normalizeMaxResults(maxResults);
        final String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);

        final Path root = workspaceService.getWorkspaceRoot();
        if (root == null || !Files.isDirectory(root)) {
            return results;
        }
        final Path normalizedRoot = root.toAbsolutePath().normalize();
        final Path realRoot = realPathOrNull(normalizedRoot);
        if (realRoot == null) {
            return results;
        }

        try {
            Files.walkFileTree(normalizedRoot, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (results.size() >= limit) return FileVisitResult.TERMINATE;
                    if (dir.equals(normalizedRoot)) return FileVisitResult.CONTINUE;
                    if (Files.isSymbolicLink(dir)) return FileVisitResult.SKIP_SUBTREE;
                    if (!isUnderRoot(dir, normalizedRoot, realRoot)) return FileVisitResult.SKIP_SUBTREE;
                    Path relDir;
                    try {
                        relDir = normalizedRoot.relativize(dir.toAbsolutePath().normalize());
                    } catch (Exception e) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    if (relDir.isAbsolute() || relDir.toString().startsWith("..")) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    if (WorkspaceService.isIgnoredRelativePath(relDir)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    String dirName = dir.getFileName() == null ? "" : dir.getFileName().toString();
                    if (".noturno".equals(dirName)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (results.size() >= limit) return FileVisitResult.TERMINATE;
                    if (!attrs.isRegularFile()) return FileVisitResult.CONTINUE;
                    if (Files.isSymbolicLink(file)) return FileVisitResult.CONTINUE;
                    if (!isUnderRoot(file, normalizedRoot, realRoot)) return FileVisitResult.CONTINUE;

                    Path rel;
                    try {
                        rel = normalizedRoot.relativize(file.toAbsolutePath().normalize());
                    } catch (Exception e) {
                        return FileVisitResult.CONTINUE;
                    }
                    if (rel.isAbsolute() || rel.toString().startsWith("..")) return FileVisitResult.CONTINUE;
                    if (WorkspaceService.isIgnoredRelativePath(rel)) return FileVisitResult.CONTINUE;

                    String relPath = rel.toString().replace('\\', '/');
                    if (relPath.startsWith(".noturno/") || ".noturno".equals(relPath)) return FileVisitResult.CONTINUE;
                    String name = file.getFileName() == null ? "" : file.getFileName().toString();
                    String haystack = relPath.toLowerCase(Locale.ROOT);
                    String nameLower = name.toLowerCase(Locale.ROOT);
                    if (!needle.isEmpty() && haystack.indexOf(needle) < 0 && nameLower.indexOf(needle) < 0) {
                        return FileVisitResult.CONTINUE;
                    }

                    Map<String, Object> item = new LinkedHashMap<String, Object>();
                    item.put("path", relPath);
                    item.put("name", name);
                    results.add(item);
                    if (results.size() >= limit) return FileVisitResult.TERMINATE;
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            // retorna o que ja foi coletado
        }

        Collections.sort(results, new java.util.Comparator<Map<String, Object>>() {
            @Override
            public int compare(Map<String, Object> a, Map<String, Object> b) {
                String pa = a == null ? "" : String.valueOf(a.get("path"));
                String pb = b == null ? "" : String.valueOf(b.get("path"));
                int c = pa.compareToIgnoreCase(pb);
                if (c != 0) return c;
                return pa.compareTo(pb);
            }
        });
        return results;
    }

    private static void scanFile(Path file, String relPath, Pattern pattern, int limit,
                                 List<Map<String, Object>> results, boolean[] truncated) {
        BufferedReader reader = null;
        try {
            reader = Files.newBufferedReader(file, StandardCharsets.UTF_8);
            String lineText;
            int lineNumber = 0;
            while ((lineText = reader.readLine()) != null) {
                lineNumber++;
                if (lineText.indexOf('\u0000') >= 0) {
                    return; // arquivo binario/texto invalido
                }
                Matcher matcher = pattern.matcher(lineText);
                if (matcher.find()) {
                    Map<String, Object> item = new LinkedHashMap<String, Object>();
                    item.put("path", relPath);
                    item.put("line", Integer.valueOf(lineNumber));
                    item.put("column", Integer.valueOf(matcher.start() + 1));
                    item.put("preview", preview(lineText));
                    results.add(item);
                    if (results.size() >= limit) {
                        truncated[0] = true;
                        return;
                    }
                }
            }
        } catch (Exception e) {
            // ignora arquivo ilegível/binário
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (IOException ignored) {
                    // ignore
                }
            }
        }
    }

    private static Pattern buildPattern(String query, boolean regex) {
        try {
            if (regex) {
                return Pattern.compile(query);
            }
            return Pattern.compile(Pattern.quote(query));
        } catch (PatternSyntaxException e) {
            throw new IllegalArgumentException("Invalid regex pattern: " + e.getDescription());
        }
    }

    private static PathMatcher buildGlobMatcher(String includeGlob) {
        if (includeGlob == null) return null;
        String trimmed = includeGlob.trim();
        if (trimmed.isEmpty()) return null;
        String glob = trimmed.replace('\\', '/');
        try {
            // Se não tiver separador, aplica ao nome do arquivo.
            if (glob.indexOf('/') < 0) {
                return FileSystems.getDefault().getPathMatcher("glob:" + glob);
            }
            return FileSystems.getDefault().getPathMatcher("glob:" + glob);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid glob pattern: " + includeGlob);
        }
    }

    private static boolean matchesGlob(PathMatcher matcher, Path rel, String fileName) {
        if (matcher.matches(rel)) return true;
        Path namePath = rel.getFileName();
        return namePath != null && matcher.matches(namePath);
    }

    private static int normalizeMaxResults(int maxResults) {
        if (maxResults <= 0) return DEFAULT_MAX_RESULTS;
        return Math.min(maxResults, MAX_RESULTS_LIMIT);
    }

    private static boolean isUnderRoot(Path path, Path normalizedRoot, Path realRoot) {
        Path normalized = path.toAbsolutePath().normalize();
        if (!normalized.startsWith(normalizedRoot)) return false;
        Path real = realPathOrNull(normalized);
        if (real == null) return false;
        return real.startsWith(realRoot);
    }

    private static Path realPathOrNull(Path path) {
        try {
            return path.toRealPath();
        } catch (Exception e) {
            return null;
        }
    }

    private static String preview(String lineText) {
        if (lineText == null) return "";
        String trimmed = lineText.trim();
        if (trimmed.length() > 240) {
            return trimmed.substring(0, 240) + "...";
        }
        return trimmed;
    }

    private static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
    }
}
