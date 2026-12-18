package com.noturno.intelligence;

import java.util.Locale;

/**
 * Detecção de linguagem por extensão de arquivo.
 */
public final class LanguageDetector {

    private LanguageDetector() {
    }

    public static String detect(String fileName) {
        if (fileName == null) return "unknown";
        String n = fileName.toLowerCase(Locale.ROOT);
        int dot = n.lastIndexOf('.');
        String ext = dot >= 0 ? n.substring(dot + 1) : "";
        if ("java".equals(ext)) return "java";
        if ("py".equals(ext)) return "python";
        if ("js".equals(ext) || "mjs".equals(ext) || "cjs".equals(ext)) return "javascript";
        if ("ts".equals(ext) || "tsx".equals(ext)) return "typescript";
        if ("jsx".equals(ext)) return "javascript";
        if ("html".equals(ext) || "htm".equals(ext)) return "html";
        if ("css".equals(ext) || "scss".equals(ext)) return "css";
        if ("json".equals(ext)) return "json";
        if ("xml".equals(ext)) return "xml";
        if ("yml".equals(ext) || "yaml".equals(ext)) return "yaml";
        if ("md".equals(ext) || "markdown".equals(ext)) return "markdown";
        if ("sql".equals(ext)) return "sql";
        if ("sh".equals(ext) || "bash".equals(ext)) return "shell";
        if ("bat".equals(ext) || "cmd".equals(ext) || "ps1".equals(ext)) return "shell";
        if ("properties".equals(ext) || "conf".equals(ext) || "ini".equals(ext) || "env".equals(ext)) return "properties";
        if ("txt".equals(ext) || "log".equals(ext)) return "text";
        if ("kt".equals(ext)) return "kotlin";
        if ("go".equals(ext)) return "go";
        if ("rs".equals(ext)) return "rust";
        if ("rb".equals(ext)) return "ruby";
        if ("php".equals(ext)) return "php";
        if ("c".equals(ext) || "h".equals(ext)) return "c";
        if ("cpp".equals(ext) || "cc".equals(ext) || "hpp".equals(ext)) return "cpp";
        if ("cs".equals(ext)) return "csharp";
        return "unknown";
    }

    public static String displayName(String language) {
        if ("java".equals(language)) return "Java";
        if ("python".equals(language)) return "Python";
        if ("javascript".equals(language)) return "JavaScript";
        if ("typescript".equals(language)) return "TypeScript";
        if ("html".equals(language)) return "HTML";
        if ("css".equals(language)) return "CSS";
        if ("json".equals(language)) return "JSON";
        if ("xml".equals(language)) return "XML";
        if ("yaml".equals(language)) return "YAML";
        if ("markdown".equals(language)) return "Markdown";
        if ("sql".equals(language)) return "SQL";
        if ("shell".equals(language)) return "Shell";
        if ("properties".equals(language)) return "Properties";
        if ("kotlin".equals(language)) return "Kotlin";
        if ("go".equals(language)) return "Go";
        if ("rust".equals(language)) return "Rust";
        if ("ruby".equals(language)) return "Ruby";
        if ("php".equals(language)) return "PHP";
        if ("c".equals(language)) return "C";
        if ("cpp".equals(language)) return "C++";
        if ("csharp".equals(language)) return "C#";
        if ("text".equals(language)) return "Texto";
        return language == null ? "Desconhecida" : language;
    }
}
