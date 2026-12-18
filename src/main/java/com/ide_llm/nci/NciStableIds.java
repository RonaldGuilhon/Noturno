package com.ide_llm.nci;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

public final class NciStableIds {

    private NciStableIds() {
    }

    public static String projectId(String root) {
        return sha256("project|" + norm(root));
    }

    public static String fileId(String path) {
        return sha256("file|" + norm(path));
    }

    /**
     * ID estavel: nao inclui o hash do arquivo, pois o conteudo muda.
     * Inclui assinatura para que uma mudanca de comportamento tambem troque o ID.
     */
    public static String symbolId(String file, String kind, String qualifiedName, String signature) {
        return sha256("symbol|" + norm(file) + "|" + safe(kind) + "|" + safe(qualifiedName) + "|" + safe(signature));
    }

    public static String referenceId(String from, String to, String type, String file, int line) {
        return sha256("ref|" + safe(from) + "|" + safe(to) + "|" + safe(type) + "|" + norm(file) + "|" + line);
    }

    public static String dependencyId(String kind, String name, String version, String evidenceFile) {
        return sha256("dep|" + safe(kind) + "|" + safe(name) + "|" + safe(version) + "|" + norm(evidenceFile));
    }

    public static String unresolvedNode(String file, String label) {
        return "unresolved:" + sha256("caller|" + norm(file) + "|" + safe(label));
    }

    private static String norm(String s) {
        if (s == null) return "";
        return s.replace('\\', '/').trim();
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }

    private static String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", Integer.valueOf(b & 0xff)));
            }
            return sb.toString();
        } catch (Exception e) {
            return "hash-" + s.hashCode();
        }
    }
}
