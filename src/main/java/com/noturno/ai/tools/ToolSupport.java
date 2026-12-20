package com.noturno.ai.tools;

import com.noturno.intelligence.model.CodeSymbol;
import com.noturno.model.WorkspaceItem;
import com.noturno.service.WorkspaceService;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Utilidades compartilhadas pelas ferramentas (argumentos e schemas JSON). */
final class ToolSupport {

    private ToolSupport() {}

    static String arg(Map<String, Object> args, String key) {
        if (args == null) return null;
        Object v = args.get(key);
        return v == null ? null : String.valueOf(v);
    }

    static String firstArg(Map<String, Object> args, String... keys) {
        if (args == null) return null;
        for (String key : keys) {
            Object v = args.get(key);
            if (v != null && !String.valueOf(v).trim().isEmpty()) return String.valueOf(v);
        }
        return null;
    }

    static Map<String, Object> stringProp(String description) {
        Map<String, Object> prop = new HashMap<String, Object>();
        prop.put("type", "string");
        if (description != null) prop.put("description", description);
        return prop;
    }

    static Map<String, Object> schema(Map<String, Object> properties, String... required) {
        Map<String, Object> parameters = new HashMap<String, Object>();
        parameters.put("type", "object");
        parameters.put("properties", properties == null ? new HashMap<String, Object>() : properties);
        if (required != null && required.length > 0) {
            parameters.put("required", new ArrayList<String>(Arrays.asList(required)));
        }
        return parameters;
    }

    static List<String> required(String... names) {
        return new ArrayList<String>(Arrays.asList(names));
    }

    /** Formata um simbolo do indice como "arquivo:linha [-fim] [kind/typeKind] Nome  assinatura". */
    static String formatSymbol(CodeSymbol s) {
        StringBuilder sb = new StringBuilder();
        sb.append(s.file).append(':').append(s.startLine);
        if (s.endLine > 0) sb.append('-').append(s.endLine);
        sb.append(" [").append(s.kind);
        if (s.typeKind != null && !s.typeKind.isEmpty()) sb.append('/').append(s.typeKind);
        sb.append("] ").append(s.getQualifiedName());
        if (s.signature != null && !s.signature.isEmpty()) sb.append("  ").append(s.signature);
        return sb.toString();
    }

    /**
     * Resultado da resolucao de um caminho pedido pelo modelo.
     * path != null: unico arquivo encontrado; candidates: possibilidades quando ambiguo;
     * error: mensagem quando nao encontrado/ambiguo.
     */
    static class FileResolution {
        final String path;
        final List<String> candidates;
        final String error;

        private FileResolution(String path, List<String> candidates, String error) {
            this.path = path;
            this.candidates = candidates;
            this.error = error;
        }
    }

    /**
     * Resolve um caminho de arquivo tolerando nome sem pasta: se 'login.xhtml' nao existe
     * na raiz, procura por '.../login.xhtml' no workspace. Unico match -> usa; varios ->
     * pede o caminho completo; nenhum -> erro claro.
     */
    static FileResolution resolveExistingFile(WorkspaceService ws, String requested) {
        String normalized = requested == null ? "" : requested.replace('\\', '/').trim();
        if (normalized.isEmpty()) {
            return new FileResolution(null, Collections.<String>emptyList(), "Erro: 'path' e obrigatorio.");
        }
        try {
            ws.readFile(normalized);
            return new FileResolution(normalized, Collections.singletonList(normalized), null);
        } catch (Exception ignored) {
            // nao existe exatamente nesse caminho: tenta pelo nome
        }

        String lower = normalized.toLowerCase(Locale.ROOT);
        List<String> matches = new ArrayList<String>();
        try {
            for (WorkspaceItem item : ws.listWorkspace()) {
                if (item == null || !"file".equals(item.getType()) || item.getPath() == null) continue;
                String p = item.getPath().replace('\\', '/');
                String pl = p.toLowerCase(Locale.ROOT);
                if (pl.equals(lower) || pl.endsWith("/" + lower)) matches.add(p);
            }
        } catch (Exception ignored) {
            // workspace indisponivel: cai no erro abaixo
        }

        if (matches.isEmpty()) {
            return new FileResolution(null, Collections.<String>emptyList(),
                    "Erro: arquivo '" + normalized + "' nao encontrado no workspace. "
                            + "Use listar_arquivos ou buscar_no_workspace para descobrir o caminho.");
        }
        if (matches.size() > 1) {
            Collections.sort(matches, new Comparator<String>() {
                @Override public int compare(String a, String b) { return a.compareToIgnoreCase(b); }
            });
            return new FileResolution(null, matches,
                    "Erro: '" + normalized + "' e ambiguo. Candidatos: " + matches
                            + ". Repita com o caminho completo.");
        }
        return new FileResolution(matches.get(0), matches, null);
    }
}
