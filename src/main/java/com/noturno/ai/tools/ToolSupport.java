package com.noturno.ai.tools;

import com.noturno.intelligence.model.CodeSymbol;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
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
}
