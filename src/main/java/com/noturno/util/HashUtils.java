package com.noturno.util;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Hashes usados para controle de versao de conteudo. */
public final class HashUtils {

    private HashUtils() {}

    public static String sha256(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
