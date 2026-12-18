package com.ide_llm.nci;

import com.ide_llm.nci.model.NciConstants;
import com.ide_llm.nci.model.NciScanSnapshot;
import com.ide_llm.nci.model.NciTechnology;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Detecta tecnologias a partir de evidencias reais encontradas no projeto. */
@Component
public class NciTechnologyDetector {

    private static final int MAX_CONFIG_BYTES = 512 * 1024;

    public List<NciTechnology> detect(Path root, NciScanSnapshot snapshot) {
        Map<String, String> technologies = new LinkedHashMap<String, String>();
        Map<String, String> paths = new LinkedHashMap<String, String>();
        if (snapshot != null) {
            for (NciScanSnapshot.ScannedFile sf : snapshot.files) {
                paths.put(sf.path, sf.path);
            }
        }

        String pom = readIfPresent(root, "pom.xml");
        if (pom != null || paths.containsKey("pom.xml")) {
            add(technologies, "Maven", "1.8".equals(extractTag(pom, "java.version")) ? "1.8" : extractTag(pom, "maven.compiler.source"), "build", "pom.xml");
            if (pom != null && pom.contains("spring-boot")) {
                add(technologies, "Spring Boot", extractTag(pom, "spring-boot.version"), "framework", "pom.xml");
            }
            if (pom != null && pom.contains("spring-boot-starter-security")) {
                add(technologies, "Spring Security", "", "security", "pom.xml");
            }
            if (pom != null && pom.contains("javaparser")) {
                String v = extractAfter(pom, "<artifactId>javaparser-core</artifactId>");
                add(technologies, "JavaParser", v, "library", "pom.xml");
            }
            String java = extractTag(pom, "java.version");
            if (java != null && !java.isEmpty()) {
                add(technologies, "Java", java, "runtime", "pom.xml");
            }
        }

        String packageJson = findRead(root, paths, "package.json");
        if (packageJson != null) {
            add(technologies, "Node.js", "", "runtime", firstPath(paths, "package.json"));
            if (packageJson.contains("\"react\"")) add(technologies, "React", findVersion(packageJson, "react"), "framework", firstPath(paths, "package.json"));
            if (packageJson.contains("\"vue\"")) add(technologies, "Vue", findVersion(packageJson, "vue"), "framework", firstPath(paths, "package.json"));
            if (packageJson.contains("\"@angular/core\"")) add(technologies, "Angular", findVersion(packageJson, "@angular/core"), "framework", firstPath(paths, "package.json"));
            if (packageJson.contains("\"typescript\"")) add(technologies, "TypeScript", findVersion(packageJson, "typescript"), "language", firstPath(paths, "package.json"));
            if (packageJson.contains("\"vite\"")) add(technologies, "Vite", findVersion(packageJson, "vite"), "build", firstPath(paths, "package.json"));
        }

        String requirements = findRead(root, paths, "requirements.txt");
        String pyproject = findRead(root, paths, "pyproject.toml");
        String python = requirements != null ? requirements : pyproject;
        if (python != null) {
            String evidence = requirements != null ? firstPath(paths, "requirements.txt") : firstPath(paths, "pyproject.toml");
            add(technologies, "Python", "", "runtime", evidence);
            String lower = python.toLowerCase(Locale.ROOT);
            if (lower.contains("django")) add(technologies, "Django", "", "framework", evidence);
            if (lower.contains("flask")) add(technologies, "Flask", "", "framework", evidence);
            if (lower.contains("fastapi")) add(technologies, "FastAPI", "", "framework", evidence);
        }

        String dockerfile = findRead(root, paths, "Dockerfile");
        if (dockerfile != null) add(technologies, "Docker", "", "infrastructure", firstPath(paths, "Dockerfile"));

        String compose = findRead(root, paths, "docker-compose.yml");
        if (compose == null) compose = findRead(root, paths, "docker-compose.yaml");
        if (compose != null) add(technologies, "Docker Compose", "", "infrastructure", firstPath(paths, "docker-compose.yml"));

        String appProps = findReadEndsWith(root, paths, "application.properties");
        String appYml = findReadEndsWith(root, paths, "application.yml");
        String appConfig = appProps != null ? appProps : appYml;
        if (appConfig != null) {
            String evidence = appProps != null ? firstPathEndsWith(paths, "application.properties") : firstPathEndsWith(paths, "application.yml");
            add(technologies, "Spring Boot", "", "framework", evidence);
            if (appConfig.contains("jdbc:h2")) add(technologies, "H2", "", "database", evidence);
        }

        if (Files.isDirectory(root.resolve(".git"))) {
            add(technologies, "Git", "", "vcs", ".git");
        }

        List<NciTechnology> out = new ArrayList<NciTechnology>();
        for (Map.Entry<String, String> e : technologies.entrySet()) {
            String[] keyParts = e.getKey().split("\\|", -1);
            String name = keyParts.length > 0 ? keyParts[0] : e.getKey();
            String[] parts = e.getValue().split("\\|", -1);
            String version = parts.length > 0 ? parts[0] : "";
            String kind = parts.length > 1 ? parts[1] : "";
            String evidence = parts.length > 2 ? parts[2] : "";
            out.add(new NciTechnology(name, version, kind, evidence, NciConstants.CONFIDENCE_FACT));
        }
        return out;
    }

    private void add(Map<String, String> map, String name, String version, String kind, String evidence) {
        String key = name + "|" + kind;
        if (!map.containsKey(key)) {
            map.put(key, safe(version) + "|" + safe(kind) + "|" + safe(evidence));
        }
    }

    private String readIfPresent(Path root, String relative) {
        Path p = root.resolve(relative).normalize();
        if (!p.startsWith(root) || !Files.isRegularFile(p)) return null;
        return read(p);
    }

    private String findRead(Path root, Map<String, String> paths, String relative) {
        if (paths.containsKey(relative)) return readIfPresent(root, relative);
        return readIfPresent(root, relative);
    }

    private String findReadEndsWith(Path root, Map<String, String> paths, String suffix) {
        String path = firstPathEndsWith(paths, suffix);
        if (path == null) return null;
        Path p = root.resolve(path).normalize();
        if (!p.startsWith(root)) return null;
        return read(p);
    }

    private String firstPath(Map<String, String> paths, String relative) {
        return paths.containsKey(relative) ? relative : relative;
    }

    private String firstPathEndsWith(Map<String, String> paths, String suffix) {
        for (String p : paths.keySet()) {
            if (p.endsWith(suffix)) return p;
        }
        return suffix;
    }

    private String read(Path p) {
        try {
            byte[] bytes = Files.readAllBytes(p);
            if (bytes.length > MAX_CONFIG_BYTES) {
                bytes = java.util.Arrays.copyOf(bytes, MAX_CONFIG_BYTES);
            }
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    private static String extractTag(String text, String tag) {
        if (text == null) return "";
        String open = "<" + tag + ">";
        String close = "</" + tag + ">";
        int i = text.indexOf(open);
        if (i < 0) return "";
        i += open.length();
        int j = text.indexOf(close, i);
        if (j < 0) return "";
        return text.substring(i, j).trim();
    }

    private static String extractAfter(String text, String marker) {
        if (text == null) return "";
        int i = text.indexOf(marker);
        if (i < 0) return "";
        i += marker.length();
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) i++;
        if (i < text.length() && text.charAt(i) == '<') {
            i++;
            while (i < text.length() && Character.isWhitespace(text.charAt(i))) i++;
            int j = text.indexOf('>', i);
            if (j > i) return text.substring(i, j).trim();
        }
        return "";
    }

    private static String findVersion(String json, String dependency) {
        if (json == null) return "";
        int i = json.indexOf("\"" + dependency + "\"");
        if (i < 0) return "";
        int j = json.indexOf(':', i + dependency.length() + 2);
        if (j < 0) return "";
        j++;
        while (j < json.length() && Character.isWhitespace(json.charAt(j))) j++;
        if (j < json.length() && json.charAt(j) == '"') {
            j++;
            int end = json.indexOf('"', j);
            if (end > j) return json.substring(j, end).replace("^", "").replace("~", "");
        }
        return "";
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
