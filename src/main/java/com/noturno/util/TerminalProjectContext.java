package com.noturno.util;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Detecta o contexto do projeto (stack/linguagem) a partir de caminhos do workspace
 * e fornece ações rápidas curadas para o terminal integrado.
 */
public class TerminalProjectContext {

    private final List<String> labels = new ArrayList<String>();
    private final LinkedHashSet<String> tags = new LinkedHashSet<String>();
    private final List<String> quickActions = new ArrayList<String>();
    private final String lang;

    private TerminalProjectContext(List<String> labels, LinkedHashSet<String> tags, List<String> quickActions, String lang) {
        this.labels.addAll(labels);
        this.tags.addAll(tags);
        this.quickActions.addAll(quickActions);
        this.lang = lang == null ? "" : lang;
    }

    public List<String> getLabels() { return Collections.unmodifiableList(labels); }
    public Set<String> getTags() { return Collections.unmodifiableSet(tags); }
    public List<String> getQuickActions() { return Collections.unmodifiableList(quickActions); }
    public String getLang() { return lang; }

    public String getLabelText() {
        if (labels.isEmpty()) return "Projeto: (não detectado)";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < labels.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(labels.get(i));
        }
        return "Projeto: " + sb.toString();
    }

    public String getTagsCsv() {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (String t : tags) {
            if (t == null || t.trim().isEmpty()) continue;
            if (!first) sb.append(',');
            sb.append(t);
            first = false;
        }
        return sb.toString();
    }

    public static TerminalProjectContext detect(Collection<String> paths) {
        LinkedHashSet<String> labels = new LinkedHashSet<String>();
        LinkedHashSet<String> tags = new LinkedHashSet<String>();
        LinkedHashSet<String> actions = new LinkedHashSet<String>();
        String lang = "";

        boolean hasPom = false;
        boolean hasGradle = false;
        boolean hasNode = false;
        boolean hasPython = false;
        boolean hasGo = false;
        boolean hasRust = false;
        boolean hasPhp = false;
        boolean hasDotnet = false;

        if (paths != null) {
            for (String p : paths) {
                if (p == null) continue;
                String n = baseName(p).toLowerCase(Locale.ROOT);
                if ("pom.xml".equals(n)) hasPom = true;
                else if ("build.gradle".equals(n) || "build.gradle.kts".equals(n)) hasGradle = true;
                else if ("package.json".equals(n)) hasNode = true;
                else if ("pyproject.toml".equals(n) || "requirements.txt".equals(n) || "setup.py".equals(n)) hasPython = true;
                else if ("go.mod".equals(n)) hasGo = true;
                else if ("cargo.toml".equals(n)) hasRust = true;
                else if ("composer.json".equals(n)) hasPhp = true;
                else if (n.endsWith(".csproj") || n.endsWith(".sln")) hasDotnet = true;
            }
        }

        if (hasPom) {
            labels.add("Maven"); labels.add("Java");
            tags.add("maven"); tags.add("java");
            if (lang.isEmpty()) lang = "java";
            actions.add("mvn -DskipTests clean install");
            actions.add("mvn test");
            actions.add("mvn clean package");
            actions.add("mvn dependency:tree");
            actions.add("mvn spring-boot:run");
        }
        if (hasGradle) {
            labels.add("Gradle");
            if (!tags.contains("java")) { labels.add("Java"); tags.add("java"); }
            tags.add("gradle");
            if (lang.isEmpty()) lang = "java";
            actions.add("gradlew test");
            actions.add("gradlew build");
            actions.add("gradlew clean build");
        }
        if (hasNode) {
            labels.add("Node.js");
            tags.add("node"); tags.add("javascript");
            if (lang.isEmpty()) lang = "javascript";
            actions.add("npm install");
            actions.add("npm test");
            actions.add("npm run build");
            actions.add("npm run dev");
        }
        if (hasPython) {
            labels.add("Python");
            tags.add("python");
            if (lang.isEmpty()) lang = "python";
            actions.add("python --version");
            actions.add("pip install -r requirements.txt");
            actions.add("pytest");
        }
        if (hasGo) {
            labels.add("Go");
            tags.add("go");
            if (lang.isEmpty()) lang = "go";
            actions.add("go test ./...");
            actions.add("go build ./...");
        }
        if (hasRust) {
            labels.add("Rust");
            tags.add("rust");
            if (lang.isEmpty()) lang = "rust";
            actions.add("cargo test");
            actions.add("cargo build");
        }
        if (hasPhp) {
            labels.add("PHP");
            tags.add("php");
            if (lang.isEmpty()) lang = "php";
            actions.add("composer install");
            actions.add("phpunit");
        }
        if (hasDotnet) {
            labels.add(".NET");
            tags.add("dotnet"); tags.add("csharp");
            if (lang.isEmpty()) lang = "csharp";
            actions.add("dotnet test");
            actions.add("dotnet build");
        }

        // base actions sempre
        actions.add("git status");
        actions.add("git pull");
        actions.add("git log --oneline -10");
        actions.add("dir");
        actions.add("cls");

        return new TerminalProjectContext(new ArrayList<String>(labels), tags, new ArrayList<String>(actions), lang);
    }

    private static String baseName(String path) {
        String p = path.replace('\\', '/');
        int i = p.lastIndexOf('/');
        return i >= 0 ? p.substring(i + 1) : p;
    }
}
