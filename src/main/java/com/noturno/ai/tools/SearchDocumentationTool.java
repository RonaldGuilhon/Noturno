package com.noturno.ai.tools;

import com.noturno.docs.DocumentationService;
import com.noturno.docs.model.DocChunk;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Ferramenta do agente para consultar a documentacao tecnica externa cadastrada
 * pelo usuario (repositorios GitHub de Markdown sincronizados na IDE).
 */
@Component
public class SearchDocumentationTool implements AgentTool {

    private final DocumentationService docs;

    public SearchDocumentationTool(DocumentationService docs) {
        this.docs = docs;
    }

    @Override public String getName() { return "search_documentation"; }

    @Override public List<String> getAliases() {
        return java.util.Arrays.asList("consultar_documentacao", "buscar_documentacao", "docs_search");
    }

    @Override public String getDescription() {
        return "Consulta a documentacao tecnica das linguagens cadastradas na IDE "
                + "(repositorios Markdown sincronizados). Use antes de responder duvidas de API, "
                + "sintaxe ou recursos de uma linguagem. Informe 'query' e, opcionalmente, 'language' "
                + "(ex.: java, python, javascript).";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("query", ToolSupport.stringProp("Termo/simbolo ou pergunta a pesquisar na documentacao"));
        props.put("language", ToolSupport.stringProp("Opcional. Linguagem (ex.: java, python, javascript). Vazio = todas."));
        return ToolSupport.schema(props, "query");
    }

    @Override public boolean requiresApproval() { return false; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        String query = ToolSupport.firstArg(arguments, "query", "termo", "q");
        if (query == null || query.trim().isEmpty()) {
            return "Erro: 'query' e obrigatorio.";
        }
        String language = ToolSupport.firstArg(arguments, "language", "linguagem", "lang");
        List<DocChunk> chunks = docs.search(query, language, 5);
        if (chunks.isEmpty()) {
            return "Nenhum trecho de documentacao encontrado para '" + query + "'"
                    + (language != null ? " na linguagem '" + language + "'" : "")
                    + ". Verifique se a documentacao foi cadastrada em Configuracoes > Documentacao.";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Documentacao encontrada para '").append(query).append("':\n");
        for (DocChunk c : chunks) {
            String t = c.text == null ? "" : c.text.trim();
            if (t.length() > 1200) t = t.substring(0, 1200) + "...";
            sb.append("\n--- ").append(c.file);
            if (c.heading != null && !c.heading.isEmpty()) sb.append(" :: ").append(c.heading);
            sb.append(" ---\n").append(t).append("\n");
        }
        return sb.toString();
    }
}
