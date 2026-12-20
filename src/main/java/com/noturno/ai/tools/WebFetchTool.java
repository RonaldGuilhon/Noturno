package com.noturno.ai.tools;

import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class WebFetchTool implements AgentTool {

    private static final int DEFAULT_MAX_CHARS = 20000;
    private static final int MAX_MAX_CHARS = 60000;
    private static final int TIMEOUT_MS = 10000;

    @Override public String getName() { return "web_fetch"; }

    @Override public List<String> getAliases() {
        return java.util.Arrays.asList("buscar_url", "fetch_url", "abrir_url");
    }

    @Override public String getDescription() {
        return "Baixa o conteudo de uma URL http/https, remove as tags HTML grosseiramente "
                + "e retorna o texto (truncado em max_chars).";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("url", ToolSupport.stringProp("URL http:// ou https:// a ser baixada"));
        props.put("max_chars", ToolSupport.stringProp("Opcional. Maximo de caracteres retornados (padrao 20000, maximo 60000)"));
        return ToolSupport.schema(props, "url");
    }

    @Override public boolean requiresApproval() { return false; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        try {
            String url = ToolSupport.firstArg(arguments, "url", "endereco");
            if (url == null || url.trim().isEmpty()) {
                return "Erro: 'url' e obrigatorio.";
            }
            url = url.trim();
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                return "Erro: a URL deve comecar com http:// ou https://.";
            }
            int maxChars = CommandToolSupport.parseInt(ToolSupport.arg(arguments, "max_chars"), DEFAULT_MAX_CHARS);
            if (maxChars <= 0) maxChars = DEFAULT_MAX_CHARS;
            maxChars = Math.min(maxChars, MAX_MAX_CHARS);

            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (NoturnoAgent)");

            int status = conn.getResponseCode();
            InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();

            StringBuilder raw = new StringBuilder();
            if (stream != null) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(stream, "UTF-8"));
                try {
                    char[] buffer = new char[4096];
                    int read;
                    while ((read = reader.read(buffer)) != -1) {
                        raw.append(buffer, 0, read);
                    }
                } finally {
                    try { reader.close(); } catch (Exception ignored) { }
                }
            }

            String text = stripHtml(raw.toString());
            if (text.length() > maxChars) {
                text = text.substring(0, maxChars);
            }

            return "URL: " + url + "\nSTATUS: " + status + "\n\n" + text;
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return "Erro: " + msg;
        }
    }

    /** Remove scripts, estilos e demais tags HTML, colapsando espacos em branco. */
    private static String stripHtml(String html) {
        if (html == null) return "";
        String out = html;
        out = out.replaceAll("(?is)<script.*?</script>", " ");
        out = out.replaceAll("(?is)<style.*?</style>", " ");
        out = out.replaceAll("(?s)<[^>]+>", " ");
        out = out.replaceAll("&nbsp;", " ");
        out = out.replaceAll("\\s+", " ");
        return out.trim();
    }
}
