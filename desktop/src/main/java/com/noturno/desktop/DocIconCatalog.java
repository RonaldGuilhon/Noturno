package com.noturno.desktop;

import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.layout.StackPane;
import javafx.scene.shape.SVGPath;
import javafx.scene.text.Text;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Catalogo local de icones SVG das tecnologias documentadas.
 * Carrega /icons/doc-icons.txt (Simple Icons CC0 + genericos Material Apache 2.0),
 * sem dependencia de rede nem de bibliotecas extras em Java 8.
 */
final class DocIconCatalog {

    private static final class Spec {
        final String color;
        final String path;
        Spec(String color, String path) { this.color = color; this.path = path; }
    }

    private static final Map<String, Spec> ICONS = load();

    private DocIconCatalog() { }

    private static Map<String, Spec> load() {
        Map<String, Spec> out = new LinkedHashMap<String, Spec>();
        InputStream in = DocIconCatalog.class.getResourceAsStream("/icons/doc-icons.txt");
        if (in == null) return Collections.unmodifiableMap(out);
        BufferedReader br = null;
        try {
            br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                int p1 = line.indexOf('|');
                int p2 = p1 >= 0 ? line.indexOf('|', p1 + 1) : -1;
                if (p2 < 0) continue;
                String key = line.substring(0, p1).trim().toLowerCase(Locale.ROOT);
                String color = readableColor(line.substring(p1 + 1, p2).trim());
                String path = line.substring(p2 + 1).trim();
                if (!key.isEmpty() && !path.isEmpty()) out.put(key, new Spec(color, path));
            }
        } catch (Exception ignored) {
            // Catalogo ausente: a UI usa o fallback de letra inicial.
        } finally {
            if (br != null) try { br.close(); } catch (Exception ignored) { }
            try { in.close(); } catch (Exception ignored) { }
        }
        return Collections.unmodifiableMap(out);
    }

    /** Evita marcas pretas ilegiveis no tema escuro. */
    private static String readableColor(String hex) {
        try {
            String h = hex.startsWith("#") ? hex.substring(1) : hex;
            if (h.length() == 3) h = "" + h.charAt(0) + h.charAt(0) + h.charAt(1) + h.charAt(1) + h.charAt(2) + h.charAt(2);
            if (h.length() < 6) return "#d7dbe3";
            int r = Integer.parseInt(h.substring(0, 2), 16);
            int g = Integer.parseInt(h.substring(2, 4), 16);
            int b = Integer.parseInt(h.substring(4, 6), 16);
            double lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0;
            return lum < 0.22 ? "#d7dbe3" : hex;
        } catch (Exception e) {
            return "#d7dbe3";
        }
    }

    static java.util.Set<String> keys() {
        return ICONS.keySet();
    }

    static boolean has(String key) {
        return key != null && ICONS.containsKey(key.toLowerCase(Locale.ROOT));
    }

    static String color(String key) {
        Spec s = key == null ? null : ICONS.get(key.toLowerCase(Locale.ROOT));
        return s == null ? "#f5c84c" : s.color;
    }

    /** Normaliza um slug/alias para a chave do catalogo, com sinonimos comuns da UI. */
    static String normalize(String key) {
        String s = key == null ? "" : key.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        if (s.isEmpty()) return "";
        if (ICONS.containsKey(s)) return s;
        Map<String, String> alias = new LinkedHashMap<String, String>();
        alias.put("jdk", "java");
        alias.put("jvm", "java");
        alias.put("springframework", "spring");
        alias.put("springboot", "springboot");
        alias.put("vuejs", "vue");
        alias.put("nodedotjs", "nodejs");
        alias.put("node", "nodejs");
        alias.put("cplusplus", "cpp");
        alias.put("dotnet", "dotnet");
        alias.put("csharp", "dotnet");
        alias.put("postgres", "postgresql");
        alias.put("mongo", "mongodb");
        alias.put("sql", "postgresql");
        alias.put("minio", "docs");
        alias.put("glassfish", "redhat");
        alias.put("payara", "redhat");
        alias.put("wildfly", "redhat");
        alias.put("jboss", "redhat");
        String a = alias.get(s);
        if (a != null && ICONS.containsKey(a)) return a;
        // Substring mais longa primeiro (ex.: "springbootdocs" -> "springboot").
        java.util.List<String> sorted = new java.util.ArrayList<String>(ICONS.keySet());
        Collections.sort(sorted, new java.util.Comparator<String>() {
            @Override public int compare(String x, String y) {
                int c = y.length() - x.length();
                return c != 0 ? c : x.compareTo(y);
            }
        });
        for (String k : sorted) {
            if (k.length() >= 4 && s.contains(k)) return k;
        }
        return "";
    }

    /** Constroi o badge quadrado com o SVG da tecnologia (ou letra inicial como fallback). */
    static Node badge(String key, String fallbackLabel, double size) {
        String k = normalize(key);
        Spec spec = ICONS.get(k);
        String color = spec == null ? "#f5c84c" : spec.color;
        StackPane box = new StackPane();
        box.getStyleClass().add("doc-icon-badge");
        box.setPrefSize(size, size);
        box.setMinSize(size, size);
        box.setStyle("-fx-background-color: " + hexRgba(color, 0.12) + ";"
                + " -fx-border-color: " + hexRgba(color, 0.35) + ";");
        if (spec == null) {
            String txt = fallbackLabel == null ? "" : fallbackLabel.trim();
            char ch = txt.isEmpty() ? 'D' : Character.toUpperCase(txt.charAt(0));
            Text t = new Text(String.valueOf(ch));
            t.setStyle("-fx-fill: " + color + "; -fx-font-size: " + (size * 0.56) + "px; -fx-font-weight: bold;");
            box.getChildren().add(t);
            return box;
        }
        SVGPath p = new SVGPath();
        p.setContent(spec.path);
        p.setStyle("-fx-fill: " + color + ";");
        // Todos os SVGs do catalogo tem viewBox 0 0 24 24.
        double s = Math.max(1, (size - 4) / 24.0);
        p.setScaleX(s);
        p.setScaleY(s);
        p.setTranslateX(-12);
        p.setTranslateY(-12);
        Group g = new Group(p);
        box.getChildren().add(g);
        return box;
    }

    private static String hexRgba(String hex, double alpha) {
        String h = hex.startsWith("#") ? hex.substring(1) : hex;
        if (h.length() == 3) h = "" + h.charAt(0) + h.charAt(0) + h.charAt(1) + h.charAt(1) + h.charAt(2) + h.charAt(2);
        if (h.length() < 6) return "rgba(245,200,76," + alpha + ")";
        try {
            int r = Integer.parseInt(h.substring(0, 2), 16);
            int g = Integer.parseInt(h.substring(2, 4), 16);
            int b = Integer.parseInt(h.substring(4, 6), 16);
            return "rgba(" + r + "," + g + "," + b + "," + alpha + ")";
        } catch (Exception e) {
            return "rgba(245,200,76," + alpha + ")";
        }
    }
}
