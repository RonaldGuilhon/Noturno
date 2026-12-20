package com.noturno.ai.tools;

import com.noturno.intelligence.ProjectIntelligenceService;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Analisa/indexa o projeto (JavaParser) para que as demais consultas de símbolos
 * funcionem. Reindexação incremental por hash por padrao.
 */
@Component
public class IndexProjectTool implements AgentTool {

    private final ProjectIntelligenceService intelligence;

    public IndexProjectTool(ProjectIntelligenceService intelligence) {
        this.intelligence = intelligence;
    }

    @Override public String getName() { return "index_project"; }

    @Override public List<String> getAliases() {
        return Arrays.asList("indexar_projeto", "analisar_projeto");
    }

    @Override public String getDescription() {
        return "Analisa e indexa o projeto (classes, metodos, imports e dependencias) para habilitar as "
                + "consultas de simbolos. Use quando o indice estiver desatualizado ou ao iniciar uma "
                + "investigacao. Defina completo=true para reanalisar todos os arquivos.";
    }

    @Override public Map<String, Object> getSchema() {
        Map<String, Object> props = new HashMap<String, Object>();
        props.put("completo", ToolSupport.stringProp("'true' para reanalisar todos os arquivos (padrao: incremental)"));
        return ToolSupport.schema(props, new String[0]);
    }

    @Override public boolean requiresApproval() { return false; }

    @Override public String execute(Map<String, Object> arguments, ToolContext context) {
        if (intelligence == null) return "Erro: indice do projeto indisponivel.";
        String fullRaw = ToolSupport.firstArg(arguments, "completo", "full");
        boolean full = fullRaw != null && "true".equalsIgnoreCase(fullRaw.trim());
        try {
            intelligence.scan(full);
            Map<String, Object> status = intelligence.status();
            return "INDEXACAO CONCLUIDA:\n"
                    + "arquivos: " + status.get("fileCount") + "\n"
                    + "analisados: " + status.get("analyzedFiles") + "\n"
                    + "simbolos: " + status.get("symbolCount") + "\n"
                    + "linguagens: " + status.get("languages");
        } catch (Exception e) {
            return "Erro ao indexar o projeto: " + e.getMessage();
        }
    }
}
