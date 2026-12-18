package com.ide_llm.nci.docs;

import org.springframework.stereotype.Component;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Remove valores sensiveis antes de montar prompts e antes de gravar Markdown. */
@Component
public class NciSecretRedactor {

    private static final String REDACTED = "[REDACTED]";

    private static final Pattern ASSIGNMENT = Pattern.compile(
            "(?i)\\b(password|passwd|pwd|secret|client[_-]?secret|api[_-]?key|apikey|access[_-]?token"
                    + "|auth[_-]?token|refresh[_-]?token|token|bearer|authorization|private[_-]?key)\\b"
                    + "\\s*[:=]\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s,;}\\[\\]]+))");
    private static final Pattern JDBC = Pattern.compile("(?i)\\bjdbc:[^\\s\"'<>)]+");
    private static final Pattern AWS_KEY = Pattern.compile("\\b(?:AKIA|ASIA)[0-9A-Z]{16}\\b");
    private static final Pattern PEM_KEY = Pattern.compile(
            "-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----");

    public String redact(String text) {
        if (text == null) return "";
        String out = PEM_KEY.matcher(text).replaceAll(REDACTED);
        out = AWS_KEY.matcher(out).replaceAll(REDACTED);

        Matcher m = ASSIGNMENT.matcher(out);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + "=" + REDACTED));
        }
        m.appendTail(sb);
        out = sb.toString();
        return JDBC.matcher(out).replaceAll("[REDACTED_JDBC_URL]");
    }

    /** True quando o texto ainda contem um valor sensivel nao redigido. */
    public boolean containsSecret(String text) {
        if (text == null) return false;
        if (JDBC.matcher(text).find() || AWS_KEY.matcher(text).find() || PEM_KEY.matcher(text).find()) {
            return true;
        }
        Matcher m = ASSIGNMENT.matcher(text);
        while (m.find()) {
            String value = m.group(2) != null ? m.group(2) : (m.group(3) != null ? m.group(3) : m.group(4));
            if (value != null && !value.isEmpty() && !value.startsWith("[REDACTED")) return true;
        }
        return false;
    }
}
