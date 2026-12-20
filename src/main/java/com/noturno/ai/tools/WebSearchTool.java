package com.noturno.ai.tools;

import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class WebSearchTool implements AgentTool {

    private static final int DEFAULT_MAX_RESULTS = 5;
    private static final int MAX_MAX_RESULTS = 10;
    private static final int TIMEOUT_MS = 10000;

    private static final Pattern RESULT =
            Pattern.compile("(?is)class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>");

    @Override public String getName() { return "web_search"; }

    @Override public List<String> getAliases() {
        return java.util.Arrays.asList("pesquisar_web", "buscar_web");
    }

    @Override public String getDescription() {
        return "Faz uma busca best-effort na web (DuckDuckGo) e retorna uma lista de "
                + "titulos e URLs. Nunca lanca excecao.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("query", ToolSupport.stringProp("Termo de busca"));
        props.put("max_results", ToolSupport.stringProp("Opcional. Numero maximo de resultados (padrao 5, maximo 10)"));
        return ToolSupport.schema(props, "query");
    }

    @Override public boolean requiresApproval() { return false; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        try {
            String query = ToolSupport.firstArg(arguments, "query", "consulta", "q");
            if (query == null || query.trim().isEmpty()) {
                return "Erro: 'query' e obrigatorio.";
            }
            query = query.trim();

            int maxResults = CommandToolSupport.parseInt(ToolSupport.arg(arguments, "max_results"), DEFAULT_MAX_RESULTS);
            if (maxResults <= 0) maxResults = DEFAULT_MAX_RESULTS;
            maxResults = Math.min(maxResults, MAX_MAX_RESULTS);

            String endpoint = "https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, "UTF-8");

            HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (NoturnoAgent)");

            int status = conn.getResponseCode();
            InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();

            StringBuilder html = new StringBuilder();
            if (stream != null) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(stream, "UTF-8"));
                try {
                    char[] buffer = new char[4096];
                    int read;
                    while ((read = reader.read(buffer)) != -1) {
                        html.append(buffer, 0, read);
                    }
                } finally {
                    try { reader.close(); } catch (Exception ignored) { }
                }
            }

            List<String[]> results = new ArrayList<String[]>();
            Matcher matcher = RESULT.matcher(html.toString());
            while (matcher.find() && results.size() < maxResults) {
                String link = decodeRedirect(matcher.group(1));
                String title = matcher.group(2).replaceAll("(?s)<[^>]+>", " ")
                        .replaceAll("\\s+", " ").trim();
                if (link == null || link.isEmpty()) continue;
                results.add(new String[]{title, link});
            }

            if (results.isEmpty()) {
                return "Nenhum resultado encontrado (ou busca indisponivel).";
            }

            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < results.size(); i++) {
                if (i > 0) sb.append('\n');
                sb.append(i + 1).append(". ").append(results.get(i)[0]).append('\n');
                sb.append("   ").append(results.get(i)[1]).append('\n');
            }
            return sb.toString().trim();
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return "Erro: " + msg;
        }
    }

    /** Converte links de redirecionamento do DuckDuckGo (uddg=...) para a URL real. */
    private static String decodeRedirect(String href) {
        if (href == null) return null;
        String link = href;
        int idx = link.indexOf("uddg=");
        if (idx >= 0) {
            String encoded = link.substring(idx + "uddg=".length());
            int amp = encoded.indexOf('&');
            if (amp >= 0) encoded = encoded.substring(0, amp);
            try {
                link = URLDecoder.decode(encoded, "UTF-8");
            } catch (Exception ignored) {
                // mantem o link original
            }
        }
        if (link.startsWith("//")) link = "https:" + link;
        return link;
    }
}
