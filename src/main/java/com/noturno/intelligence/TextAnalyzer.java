package com.noturno.intelligence;

import com.noturno.intelligence.model.CodeSymbol;
import com.noturno.intelligence.model.FileAnalysis;
import org.springframework.stereotype.Component;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Análise leve para linguagens sem parser dedicado: extrai declarações
 * reconhecíveis por linha (funções, classes, headings, tabelas SQL...).
 * É heurística e deve ser tratada como tal na documentação.
 */
@Component
public class TextAnalyzer {

    private static final int MAX_SYMBOLS_PER_FILE = 800;

    private static final Pattern PY_FUNC = Pattern.compile("^(\\s*)(?:async\\s+)?def\\s+([A-Za-z_]\\w*)\\s*\\(", Pattern.MULTILINE);
    private static final Pattern PY_CLASS = Pattern.compile("^(\\s*)class\\s+([A-Za-z_]\\w*)", Pattern.MULTILINE);
    private static final Pattern JS_FUNC = Pattern.compile("(?:^|[\\s;])(?:export\\s+)?(?:default\\s+)?(?:async\\s+)?function\\s+([A-Za-z_$][\\w$]*)\\s*\\(");
    private static final Pattern JS_CLASS = Pattern.compile("(?:^|[\\s;])class\\s+([A-Za-z_$][\\w$]*)");
    private static final Pattern JS_ARROW = Pattern.compile("(?:^|[\\s;])(?:export\\s+)?(?:const|let|var)\\s+([A-Za-z_$][\\w$]*)\\s*=\\s*(?:async\\s*)?(?:\\([^)]*\\)|[A-Za-z_$][\\w$]*)\\s*=>");
    private static final Pattern KT_FUN = Pattern.compile("^\\s*(?:\\w+\\s+)*fun\\s+([A-Za-z_]\\w*)\\s*\\(", Pattern.MULTILINE);
    private static final Pattern GO_FUNC = Pattern.compile("^\\s*func\\s+(?:\\([^)]*\\)\\s*)?([A-Za-z_]\\w*)\\s*\\(", Pattern.MULTILINE);
    private static final Pattern GO_TYPE = Pattern.compile("^\\s*type\\s+([A-Za-z_]\\w*)\\s+(struct|interface)", Pattern.MULTILINE);
    private static final Pattern RS_FN = Pattern.compile("^\\s*(?:pub\\s+)?(?:async\\s+)?fn\\s+([A-Za-z_]\\w*)", Pattern.MULTILINE);
    private static final Pattern RS_STRUCT = Pattern.compile("^\\s*(?:pub\\s+)?(struct|enum|trait)\\s+([A-Za-z_]\\w*)", Pattern.MULTILINE);
    private static final Pattern RB_DEF = Pattern.compile("^\\s*def\\s+([A-Za-z_]\\w*[!?=]?)", Pattern.MULTILINE);
    private static final Pattern RB_CLASS = Pattern.compile("^\\s*(?:class|module)\\s+([A-Z]\\w*)", Pattern.MULTILINE);
    private static final Pattern PHP_FUNC = Pattern.compile("function\\s+([A-Za-z_]\\w*)\\s*\\(");
    private static final Pattern PHP_CLASS = Pattern.compile("(?:class|interface|trait)\\s+([A-Za-z_]\\w*)");
    private static final Pattern MD_HEADING = Pattern.compile("^(#{1,6})\\s+(.+?)\\s*$", Pattern.MULTILINE);
    private static final Pattern SQL_OBJECT = Pattern.compile("(?i)^\\s*create\\s+(?:or\\s+replace\\s+)?(table|view|procedure|function|index|trigger)\\s+(?:if\\s+not\\s+exists\\s+)?([\\w.\"`\\[\\]]+)");
    private static final Pattern SH_FUNC = Pattern.compile("^\\s*(?:function\\s+)?([A-Za-z_][\\w-]*)\\s*\\(\\)\\s*\\{", Pattern.MULTILINE);
    private static final Pattern C_TYPE = Pattern.compile("^\\s*(?:public\\s+|private\\s+|protected\\s+|internal\\s+|static\\s+|final\\s+|abstract\\s+)*(?:class|interface|enum|struct)\\s+([A-Za-z_]\\w*)", Pattern.MULTILINE);

    public FileAnalysis analyze(String relativePath, String language, String content, String hash) {
        FileAnalysis fa = new FileAnalysis(relativePath, language);
        fa.hash = hash;
        if (content == null) content = "";
        try {
            String lang = language == null ? "" : language;
            if ("python".equals(lang)) {
                add(fa, content, PY_CLASS, "class", 2, "class");
                add(fa, content, PY_FUNC, "function", 2, null);
            } else if ("javascript".equals(lang) || "typescript".equals(lang)) {
                add(fa, content, JS_CLASS, "class", 1, "class");
                add(fa, content, JS_FUNC, "function", 1, null);
                add(fa, content, JS_ARROW, "function", 1, null);
            } else if ("kotlin".equals(lang)) {
                add(fa, content, KT_FUN, "function", 1, null);
                add(fa, content, C_TYPE, "class", 1, "class");
            } else if ("go".equals(lang)) {
                add(fa, content, GO_FUNC, "function", 1, null);
                add(fa, content, GO_TYPE, "type", 1, "type");
            } else if ("rust".equals(lang)) {
                add(fa, content, RS_FN, "function", 1, null);
                add(fa, content, RS_STRUCT, "type", 2, "type");
            } else if ("ruby".equals(lang)) {
                add(fa, content, RB_DEF, "method", 1, null);
                add(fa, content, RB_CLASS, "class", 1, "class");
            } else if ("php".equals(lang)) {
                add(fa, content, PHP_CLASS, "class", 1, "class");
                add(fa, content, PHP_FUNC, "function", 1, null);
            } else if ("markdown".equals(lang)) {
                add(fa, content, MD_HEADING, "heading", 2, null);
            } else if ("sql".equals(lang)) {
                add(fa, content, SQL_OBJECT, "table", 2, "table");
            } else if ("shell".equals(lang)) {
                add(fa, content, SH_FUNC, "function", 1, null);
            } else if ("c".equals(lang) || "cpp".equals(lang) || "csharp".equals(lang)) {
                add(fa, content, C_TYPE, "class", 1, "class");
            }
        } catch (Throwable t) {
            fa.error = t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
        }
        return fa;
    }

    private void add(FileAnalysis fa, String content, Pattern p, String kind, int nameGroup, String typeKind) {
        if (fa.symbols.size() >= MAX_SYMBOLS_PER_FILE) return;
        Matcher m = p.matcher(content);
        int consumed = 0;
        int line = 1;
        while (m.find() && fa.symbols.size() < MAX_SYMBOLS_PER_FILE) {
            // conta linhas apenas no trecho ainda não percorrido (matches são crescentes)
            line += countNewlines(content, consumed, m.start());
            consumed = m.start();
            String name = m.group(nameGroup);
            if (name == null) continue;
            name = name.trim();
            if (name.isEmpty()) continue;
            CodeSymbol s = new CodeSymbol(fa.file, kind, name, line, line);
            s.typeKind = typeKind;
            s.signature = kind + " " + name;
            if ("heading".equals(kind)) {
                s.signature = content.substring(m.start(), m.end()).trim();
            }
            fa.symbols.add(s);
        }
    }

    private static int countNewlines(String s, int from, int to) {
        int n = 0;
        int limit = Math.min(to, s.length());
        for (int i = Math.max(0, from); i < limit; i++) {
            if (s.charAt(i) == '\n') n++;
        }
        return n;
    }
}
