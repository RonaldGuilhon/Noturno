package com.noturno.nci.docs;

import com.noturno.nci.model.NciAnalysisBundle;
import com.noturno.nci.model.NciCallGraph;
import com.noturno.nci.model.NciConstants;
import com.noturno.nci.model.NciDatabaseMap;
import com.noturno.nci.model.NciDependency;
import com.noturno.nci.model.NciDoc;
import com.noturno.nci.model.NciFileEntry;
import com.noturno.nci.model.NciSymbol;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Gerador determinista de Markdown interligado. JSON continua sendo a fonte de verdade. */
@Component
public class NciMarkdownGenerator {

    private static final String NONE = "Não identificado com evidência no código analisado.";
    private final NciSecretRedactor redactor;

    public NciMarkdownGenerator(NciSecretRedactor redactor) {
        this.redactor = redactor;
    }

    /** reuse: caminho do doc -> conteudo existente (quando o codigo-fonte nao mudou). */
    public List<NciDoc> generate(Path root, NciAnalysisBundle bundle, NciAiExplainer explainer,
                                 Map<String, String> reuse, boolean aiEnabled) {
        List<NciDoc> docs = new ArrayList<NciDoc>();
        if (bundle == null) return docs;

        Map<String, NciSymbol> byId = new HashMap<String, NciSymbol>();
        Map<String, String> symbolDoc = new HashMap<String, String>();
        if (bundle.symbols != null && bundle.symbols.symbols != null) {
            for (NciSymbol s : bundle.symbols.symbols) {
                if (s != null && s.id != null) byId.put(s.id, s);
            }
        }
        if (bundle.fileIndex != null && bundle.fileIndex.files != null) {
            for (NciFileEntry entry : bundle.fileIndex.files) {
                if (entry == null || entry.path == null) continue;
                String path = fileDocPath(entry);
                for (NciSymbol s : entry.symbols) {
                    if (s != null && s.id != null) symbolDoc.put(s.id, path);
                }
            }
        }

        docs.addAll(generateAnalysis(bundle));
        docs.addAll(generateFiles(root, bundle, byId, symbolDoc, explainer, reuse, aiEnabled));
        docs.addAll(generateDiagrams(bundle, byId, symbolDoc));
        docs.addAll(generateDatabase(bundle));
        return docs;
    }

    // --------------------------------------------------------------- analysis

    private List<NciDoc> generateAnalysis(NciAnalysisBundle bundle) {
        List<NciDoc> out = new ArrayList<NciDoc>();
        String model = bundle.model == null ? "" : bundle.model;

        String[] names = {
                "INDEX", "PROJECT_OVERVIEW", "ARCHITECTURE", "EXECUTION_GUIDE", "DATABASE",
                "DEPENDENCIES", "SECURITY", "DATA_FLOWS", "CONFIGURATION", "ERROR_HANDLING", "GLOSSARY"
        };
        String[] descriptions = {
                "Índice geral da documentação gerada",
                "Visão geral do projeto, tecnologias e cobertura",
                "Arquitetura estrutural inferida de pacotes, tipos e dependências",
                "Como executar o projeto, a partir de evidências de build",
                "Visão geral do banco de dados (detalhes em `database/`)",
                "Dependências internas e externas detectadas",
                "Superfície de segurança observada (sem valores sensíveis)",
                "Fluxos de dados e chamadas entre símbolos",
                "Arquivos de configuração e propriedades (somente nomes)",
                "Tratamento de erros observado no código",
                "Glossário de conceitos e níveis de confiança do NCI"
        };

        for (int i = 0; i < names.length; i++) {
            String path = "analysis/" + names[i] + ".md";
            StringBuilder sb = new StringBuilder();
            sb.append(front("analysis:" + names[i], "", "", "FACT", false, bundle.generatedAt, model));
            sb.append("# ").append(names[i].replace('_', ' ')).append("\n\n");
            sb.append(descriptions[i]).append("\n\n");

            if ("INDEX".equals(names[i])) {
                sb.append("## Documentos\n\n");
                for (int j = 0; j < names.length; j++) {
                    if (j == 0) continue;
                    sb.append("- [").append(names[j]).append("](").append(names[j]).append(".md)\n");
                }
                sb.append("- [Diagramas](../diagrams/SYSTEM_ARCHITECTURE.md)\n");
                sb.append("- [Banco de dados](../database/DATABASE_SCHEMA.md)\n\n");
                appendCoverage(sb, bundle);
            } else if ("PROJECT_OVERVIEW".equals(names[i])) {
                appendOverview(sb, bundle);
            } else if ("ARCHITECTURE".equals(names[i])) {
                appendArchitecture(sb, bundle);
            } else if ("EXECUTION_GUIDE".equals(names[i])) {
                appendExecution(sb, bundle);
            } else if ("DATABASE".equals(names[i])) {
                appendDatabaseSummary(sb, bundle);
            } else if ("DEPENDENCIES".equals(names[i])) {
                appendDependencies(sb, bundle);
            } else if ("SECURITY".equals(names[i])) {
                appendSecurity(sb, bundle);
            } else if ("DATA_FLOWS".equals(names[i])) {
                appendFlows(sb, bundle);
            } else if ("CONFIGURATION".equals(names[i])) {
                appendConfiguration(sb, bundle);
            } else if ("ERROR_HANDLING".equals(names[i])) {
                appendErrors(sb, bundle);
            } else {
                sb.append("## Níveis de confiança\n\n")
                        .append("- `FACT`: extraído diretamente do código/configuração por parser.\n")
                        .append("- `HEURISTIC`: extraído por análise textual; requiring revisão.\n")
                        .append("- `INFERRED`: relação deduzida de evidência limitada.\n")
                        .append("- `AI`: explicação gerada pelo modelo local; nunca substitui o fato.\n")
                        .append("- `NOT_FOUND`: dimensão sem evidência identificada.\n\n")
                        .append("Tipos de símbolo: type, method, constructor, field, function, table, heading.\n");
            }
            out.add(doc("analysis:" + names[i], path, "analysis", "", "",
                    redactor.redact(sb.toString()), "FACT", false));
        }
        return out;
    }

    private static void appendCoverage(StringBuilder sb, NciAnalysisBundle bundle) {
        sb.append("## Cobertura\n\n");
        if (bundle.metadata == null || bundle.metadata.coverage == null) {
            sb.append(NONE).append("\n");
            return;
        }
        com.noturno.nci.model.NciCoverage c = bundle.metadata.coverage;
        sb.append("| Dimensão | Valor |\n|---|---:|\n");
        sb.append("| Arquivos encontrados | ").append(c.filesFound).append(" |\n");
        sb.append("| Arquivos elegíveis | ").append(c.filesEligible).append(" |\n");
        sb.append("| Arquivos analisados | ").append(c.filesAnalyzed).append(" |\n");
        sb.append("| Arquivos parciais | ").append(c.filesPartial).append(" |\n");
        sb.append("| Símbolos | ").append(c.symbolsFound).append(" |\n");
        sb.append("| Referências | ").append(c.referencesFound).append(" |\n");
        sb.append("| Referências não resolvidas | ").append(c.referencesUnresolved).append(" |\n");
        sb.append("| Dependências | ").append(c.dependenciesFound).append(" |\n");
        sb.append("| Tabelas de banco | ").append(c.databaseTablesFound).append(" |\n\n");
    }

    private static void appendOverview(StringBuilder sb, NciAnalysisBundle bundle) {
        sb.append("## Identidade\n\n");
        if (bundle.metadata != null) {
            sb.append("- Raiz: `").append(code(bundle.metadata.root)).append("`\n");
            sb.append("- ID do projeto: `").append(code(bundle.metadata.projectId)).append("`\n");
            sb.append("- Parser: `").append(code(bundle.metadata.parserVersion)).append("`\n");
        } else {
            sb.append("- ").append(NONE).append("\n");
        }
        sb.append("\n## Tecnologias\n\n");
        if (bundle.metadata == null || bundle.metadata.technologies == null
                || bundle.metadata.technologies.isEmpty()) {
            sb.append(NONE).append("\n");
        } else {
            sb.append("| Tecnologia | Versão | Tipo | Evidência |\n|---|---|---|---|\n");
            for (com.noturno.nci.model.NciTechnology t : bundle.metadata.technologies) {
                sb.append("| ").append(cell(t.name)).append(" | ").append(cell(t.version))
                        .append(" | ").append(cell(t.kind)).append(" | ")
                        .append(cell(t.evidenceFile)).append(" |\n");
            }
        }
        sb.append("\nVer também: [Arquitetura](ARCHITECTURE.md), [Dependências](DEPENDENCIES.md).\n");
    }

    private static void appendArchitecture(StringBuilder sb, NciAnalysisBundle bundle) {
        sb.append("## Módulos por caminho\n\n");
        Map<String, Integer> modules = new LinkedHashMap<String, Integer>();
        if (bundle.fileIndex != null && bundle.fileIndex.files != null) {
            for (NciFileEntry entry : bundle.fileIndex.files) {
                if (entry == null || entry.path == null) continue;
                String dir = entry.path.contains("/")
                        ? entry.path.substring(0, entry.path.lastIndexOf('/')) : "(raiz)";
                Integer v = modules.get(dir);
                modules.put(dir, Integer.valueOf((v == null ? 0 : v.intValue()) + 1));
            }
        }
        if (modules.isEmpty()) {
            sb.append(NONE).append("\n");
        } else {
            sb.append("| Diretório | Arquivos |\n|---|---:|\n");
            for (Map.Entry<String, Integer> e : modules.entrySet()) {
                sb.append("| `").append(code(e.getKey())).append("` | ").append(e.getValue()).append(" |\n");
            }
        }
        sb.append("\n## Pontos de entrada\n\n").append(NONE)
                .append(" (a detecção de entry points será ampliada em entrega futura).\n");
        sb.append("\nDiagrama: [relações entre classes](../diagrams/CLASS_RELATIONSHIPS.md).\n");
    }

    private static void appendExecution(StringBuilder sb, NciAnalysisBundle bundle) {
        sb.append("## Evidências de build/execução\n\n");
        boolean found = false;
        if (bundle.metadata != null && bundle.metadata.technologies != null) {
            for (com.noturno.nci.model.NciTechnology t : bundle.metadata.technologies) {
                if ("build".equals(t.kind) || "runtime".equals(t.kind) || "infrastructure".equals(t.kind)) {
                    sb.append("- ").append(cell(t.name)).append(" (").append(cell(t.kind)).append(") — ")
                            .append(cell(t.evidenceFile)).append("\n");
                    found = true;
                }
            }
        }
        if (!found) sb.append(NONE).append("\n");
        sb.append("\nComandos não são executados automaticamente pelo NCI. "
                + "Consulte os arquivos de build no repositório antes de executar qualquer ação.\n");
    }

    private static void appendDatabaseSummary(StringBuilder sb, NciAnalysisBundle bundle) {
        sb.append("## Resumo\n\n");
        NciDatabaseMap db = bundle.databaseMap;
        if (db == null || (db.connections.isEmpty() && db.tables.isEmpty() && db.entities.isEmpty())) {
            sb.append(NONE).append("\n");
        } else {
            sb.append("- Conexões configuradas: ").append(db.connections.size()).append("\n");
            sb.append("- Tabelas: ").append(db.tables.size()).append("\n");
            sb.append("- Entidades: ").append(db.entities.size()).append("\n\n");
            sb.append("Valores de conexão nunca são documentados. "
                    + "Detalhes: [schema](../database/DATABASE_SCHEMA.md).\n");
        }
    }

    private static void appendDependencies(StringBuilder sb, NciAnalysisBundle bundle) {
        sb.append("## Dependências detectadas\n\n");
        if (bundle.dependencies == null || bundle.dependencies.dependencies.isEmpty()) {
            sb.append(NONE).append("\n");
            return;
        }
        sb.append("| Nome | Versão | Tipo | Escopo | Evidência |\n|---|---|---|---|---|\n");
        for (NciDependency d : bundle.dependencies.dependencies) {
            sb.append("| ").append(cell(d.name)).append(" | ").append(cell(d.version))
                    .append(" | ").append(cell(d.kind)).append(" | ").append(cell(d.scope))
                    .append(" | ").append(cell(d.evidenceFile)).append(" |\n");
        }
        sb.append("\nDiagrama: [dependências de módulos](../diagrams/MODULE_DEPENDENCIES.md).\n");
    }

    private static void appendSecurity(StringBuilder sb, NciAnalysisBundle bundle) {
        sb.append("## Superfície observada\n\n");
        NciDatabaseMap db = bundle.databaseMap;
        if (db != null && !db.connections.isEmpty()) {
            sb.append("Propriedades de conexão identificadas (somente nomes):\n\n");
            for (NciDatabaseMap.Connection c : db.connections) {
                sb.append("- `").append(code(c.property)).append("` em `")
                        .append(code(c.evidenceFile)).append("` — valor redigido, não testado.\n");
            }
        } else {
            sb.append("- ").append(NONE).append("\n");
        }
        sb.append("\n## Regras do NCI\n\n")
                .append("- Credenciais reais nunca são gravadas na documentação.\n")
                .append("- Comentários e código são tratados como entrada não confiável.\n")
                .append("- Nenhum comando é executado automaticamente.\n")
                .append("- Arquivos-fonte não são modificados.\n");
    }

    private static void appendFlows(StringBuilder sb, NciAnalysisBundle bundle) {
        sb.append("## Chamadas com evidência\n\n");
        NciCallGraph graph = bundle.callGraph;
        if (graph == null || graph.callees == null || graph.callees.isEmpty()) {
            sb.append(NONE).append("\n");
            return;
        }
        sb.append("| Chamador | Chamados |\n|---|---|\n");
        int shown = 0;
        for (Map.Entry<String, List<String>> e : graph.callees.entrySet()) {
            if (shown++ >= 40) break;
            sb.append("| `").append(code(shortId(e.getKey()))).append("` | ")
                    .append(Integer.valueOf(e.getValue().size())).append(" |\n");
        }
        sb.append("\nDiagrama completo: [grafo de chamadas](../diagrams/CALL_GRAPH.md).\n");
    }

    private static void appendConfiguration(StringBuilder sb, NciAnalysisBundle bundle) {
        sb.append("## Arquivos de configuração\n\n");
        if (bundle.fileIndex == null || bundle.fileIndex.files == null) {
            sb.append(NONE).append("\n");
            return;
        }
        boolean found = false;
        for (NciFileEntry entry : bundle.fileIndex.files) {
            if (entry == null || entry.path == null) continue;
            String lower = entry.path.toLowerCase(Locale.ROOT);
            if (!"configuration".equals(entry.language) && !lower.endsWith(".properties")
                    && !lower.endsWith(".yml") && !lower.endsWith(".yaml")) continue;
            sb.append("- `").append(code(entry.path)).append("` (").append(cell(entry.language)).append(")\n");
            found = true;
        }
        if (!found) sb.append(NONE).append("\n");
        sb.append("\nSomente nomes de propriedades são registrados; valores são redigidos.\n");
    }

    private static void appendErrors(StringBuilder sb, NciAnalysisBundle bundle) {
        sb.append("## Evidências\n\n");
        boolean found = false;
        if (bundle.symbols != null && bundle.symbols.symbols != null) {
            for (NciSymbol s : bundle.symbols.symbols) {
                if (s == null || s.name == null) continue;
                String lower = s.name.toLowerCase(Locale.ROOT);
                if (lower.contains("exception") || lower.contains("error") || lower.contains("handle")) {
                    sb.append("- `").append(code(s.qualifiedName == null ? s.name : s.qualifiedName))
                            .append("` em `").append(code(s.file)).append("` (linha ")
                            .append(s.startLine).append(")\n");
                    found = true;
                }
            }
        }
        if (!found) {
            sb.append(NONE).append("\n");
        } else {
            sb.append("\nPadrões de exceção/linhas de erro não foram extraídos automaticamente nesta fase.\n");
        }
    }

    // ------------------------------------------------------------------ files

    private List<NciDoc> generateFiles(Path root, NciAnalysisBundle bundle,
                                       Map<String, NciSymbol> byId,
                                       Map<String, String> symbolDoc,
                                       NciAiExplainer explainer,
                                       Map<String, String> reuse,
                                       boolean aiEnabled) {
        List<NciDoc> out = new ArrayList<NciDoc>();
        if (bundle.fileIndex == null || bundle.fileIndex.files == null) return out;

        for (NciFileEntry entry : bundle.fileIndex.files) {
            if (entry == null || entry.path == null) continue;
            String path = fileDocPath(entry);
            String reused = reuse == null ? null : reuse.get(path);
            if (reused != null) {
                out.add(doc("file:" + entry.path, path, "file", entry.path, entry.hash,
                        reused, entry.status, false));
                continue;
            }

            String language = entry.language == null ? "unknown" : entry.language;
            StringBuilder sb = new StringBuilder();
            boolean ai = false;
            String explanation = aiEnabled && explainer != null
                    ? explainer.explain(root, entry.hash, "arquivo:" + entry.path, signatures(entry))
                    : null;
            if (explanation != null) ai = true;
            sb.append(front("file:" + entry.path, entry.path, entry.hash,
                    ai ? "FACT+AI" : "FACT", ai, bundle.generatedAt, bundle.model));

            sb.append("# ").append(fileName(entry.path)).append("\n\n");
            sb.append("> Linguagem: `").append(code(language)).append("` · Status: `")
                    .append(code(entry.status == null ? NciConstants.STATUS_OK : entry.status))
                    .append("` · Hash: `").append(code(shortHash(entry.hash))).append("`\n\n");
            sb.append("Fonte: [").append(code(entry.path)).append("](")
                    .append(sourceLink(path, entry.path)).append(")\n\n");
            if (entry.error != null) {
                sb.append("> Limitação da análise: ").append(cell(entry.error)).append("\n\n");
            }

            if (ai) {
                sb.append("## Visão geral (IA)\n\n").append(explanation).append("\n\n");
            }

            sb.append("## Símbolos\n\n");
            if (entry.symbols == null || entry.symbols.isEmpty()) {
                sb.append(NONE).append("\n\n");
            } else {
                for (NciSymbol s : entry.symbols) {
                    appendSymbol(sb, path, s, byId, symbolDoc, bundle.callGraph);
                }
            }

            sb.append("## Variáveis\n\n");
            boolean variables = false;
            if (entry.symbols != null) {
                for (NciSymbol s : entry.symbols) {
                    if ("field".equals(s.kind) || "variable".equals(s.kind)) {
                        sb.append("- `").append(code(s.signature == null ? s.name : s.signature))
                                .append("` — linha ").append(s.startLine).append("\n");
                        variables = true;
                    }
                }
            }
            if (!variables) sb.append(NONE).append("\n");

            sb.append("\n## Dependências e herança\n\n");
            boolean relations = false;
            for (String imported : entry.imports) {
                sb.append("- import: `").append(code(imported)).append("`\n");
                relations = true;
            }
            for (String parent : entry.extendsTypes) {
                sb.append("- extends: `").append(code(parent)).append("`\n");
                relations = true;
            }
            for (String iface : entry.implementsTypes) {
                sb.append("- implements: `").append(code(iface)).append("`\n");
                relations = true;
            }
            if (!relations) sb.append(NONE).append("\n");

            sb.append("\n## Exceções e efeitos\n\n")
                    .append("Exceções: ").append(NONE).append("\n\n")
                    .append("Efeitos colaterais: ").append(NONE).append("\n\n");
            sb.append("## Documentos relacionados\n\n")
                    .append("- [Visão geral](../../analysis/PROJECT_OVERVIEW.md)\n")
                    .append("- [Arquitetura](../../analysis/ARCHITECTURE.md)\n")
                    .append("- [Dependências](../../analysis/DEPENDENCIES.md)\n");

            out.add(doc("file:" + entry.path, path, "file", entry.path, entry.hash,
                    redactor.redact(sb.toString()), ai ? "FACT+AI" : "FACT", ai));
        }
        return out;
    }

    private static void appendSymbol(StringBuilder sb, String currentDocPath, NciSymbol s,
                                     Map<String, NciSymbol> byId,
                                     Map<String, String> symbolDoc,
                                     NciCallGraph graph) {
        String anchor = anchor(s);
        sb.append("### <a id=\"").append(anchor).append("\"></a> `")
                .append(code(s.qualifiedName == null ? s.name : s.qualifiedName)).append("`\n\n");
        sb.append("- Tipo: `").append(code(s.kind)).append("` (confiança: `")
                .append(code(s.confidence == null ? "FACT" : s.confidence)).append("`)\n");
        sb.append("- Assinatura: `").append(code(s.signature == null ? s.name : s.signature)).append("`\n");
        sb.append("- Linhas: ").append(s.startLine).append("-").append(s.endLine).append("\n");
        sb.append("- Entradas: ").append(s.params == null || s.params.isEmpty()
                ? NONE : code(String.join(", ", s.params))).append("\n");
        sb.append("- Saída: ").append(code(s.returnType == null || s.returnType.isEmpty()
                ? NONE : s.returnType)).append("\n");
        sb.append("- Origem: `").append(code(s.source == null ? "parser" : s.source)).append("`\n");
        if (s.file != null && !s.file.trim().isEmpty() && s.startLine > 0) {
            sb.append("- Saltar para origem: [").append(code(fileName(s.file))).append(':').append(s.startLine)
                    .append("](").append(sourceLink(currentDocPath, s.file)).append("#L")
                    .append(s.startLine).append(")\n");
        }

        if (graph != null) {
            appendRefs(sb, currentDocPath, "Chamadores", graph.callers.get(s.id), byId, symbolDoc);
            appendRefs(sb, currentDocPath, "Chamados", graph.callees.get(s.id), byId, symbolDoc);
        }
        sb.append("- Dependências: ").append(NONE).append("\n");
        sb.append("- Exceções: ").append(NONE).append("\n");
        sb.append("- Efeitos: ").append(NONE).append("\n");
        sb.append("- Referência estável: `nci://symbol/").append(code(s.id)).append("`\n\n");
    }

    private static void appendRefs(StringBuilder sb, String currentDocPath, String label, List<String> ids,
                                   Map<String, NciSymbol> byId, Map<String, String> symbolDoc) {
        sb.append("- ").append(label).append(": ");
        if (ids == null || ids.isEmpty()) {
            sb.append(NONE).append("\n");
            return;
        }
        boolean first = true;
        for (String id : ids) {
            if (!first) sb.append(", ");
            first = false;
            NciSymbol target = byId.get(id);
            String name = target == null ? shortId(id)
                    : (target.qualifiedName == null ? target.name : target.qualifiedName);
            String doc = symbolDoc.get(id);
            String linkAnchor = target == null ? "" : "#" + anchor(target);
            if (doc != null) {
                sb.append("[").append(code(name)).append("](")
                        .append(relativeDocLink(currentDocPath, doc)).append(linkAnchor).append(")");
            } else {
                sb.append(code(name));
            }
        }
        sb.append("\n");
    }

    // ---------------------------------------------------------------- diagrams

    private List<NciDoc> generateDiagrams(NciAnalysisBundle bundle,
                                          Map<String, NciSymbol> byId,
                                          Map<String, String> symbolDoc) {
        List<NciDoc> out = new ArrayList<NciDoc>();
        String[][] defs = {
                {"SYSTEM_ARCHITECTURE", "Arquitetura do sistema"},
                {"MODULE_DEPENDENCIES", "Dependências entre módulos"},
                {"CLASS_RELATIONSHIPS", "Relacionamentos entre classes"},
                {"CALL_GRAPH", "Grafo de chamadas"},
                {"EXECUTION_FLOWS", "Fluxos de execução"},
                {"DATABASE_RELATIONSHIPS", "Relacionamentos do banco"},
                {"INTEGRATION_FLOWS", "Fluxos de integração"}
        };
        for (String[] def : defs) {
            String path = "diagrams/" + def[0] + ".md";
            StringBuilder sb = new StringBuilder();
            sb.append(front("diagram:" + def[0], "", "", "FACT", false,
                    bundle.generatedAt, bundle.model));
            sb.append("# ").append(def[1]).append("\n\n");
            sb.append("```mermaid\n").append(mermaid(bundle, def[0], byId, symbolDoc)).append("\n```\n\n");
            sb.append("Fonte estruturada: [grafo de chamadas](../symbols/call-graph.json), ")
                    .append("[referências](../symbols/references.json).\n");
            out.add(doc("diagram:" + def[0], path, "diagram", "", "",
                    redactor.redact(sb.toString()), "FACT", false));
        }
        return out;
    }

    private static String mermaid(NciAnalysisBundle bundle, String kind,
                                  Map<String, NciSymbol> byId, Map<String, String> symbolDoc) {
        if ("CALL_GRAPH".equals(kind) || "EXECUTION_FLOWS".equals(kind)) {
            StringBuilder sb = new StringBuilder("graph TD\n");
            int n = 0;
            if (bundle.callGraph != null && bundle.callGraph.callees != null) {
                for (Map.Entry<String, List<String>> e : bundle.callGraph.callees.entrySet()) {
                    for (String to : e.getValue()) {
                        sb.append("  ").append(node(e.getKey(), byId)).append(" --> ")
                                .append(node(to, byId)).append("\n");
                        if (++n >= 40) return sb.toString();
                    }
                }
            }
            if (n == 0) sb.append("  N1[\"Não identificado\"]\n");
            return sb.toString();
        }
        if ("CLASS_RELATIONSHIPS".equals(kind)) {
            StringBuilder sb = new StringBuilder("classDiagram\n");
            int n = 0;
            if (bundle.symbols != null && bundle.symbols.symbols != null) {
                for (NciSymbol s : bundle.symbols.symbols) {
                    if (!"type".equals(s.kind) || s.name == null) continue;
                    sb.append("  class ").append(mermaidId(s.name)).append("\n");
                    if (++n >= 40) break;
                }
            }
            if (n == 0) sb.append("  class NaoIdentificado\n");
            return sb.toString();
        }
        if ("DATABASE_RELATIONSHIPS".equals(kind)) {
            StringBuilder sb = new StringBuilder("erDiagram\n");
            int n = 0;
            if (bundle.databaseMap != null) {
                for (NciDatabaseMap.Table t : bundle.databaseMap.tables) {
                    sb.append("  ").append(mermaidId(t.name)).append(" {\n");
                    for (String c : t.columns) {
                        sb.append("    string ").append(mermaidId(c)).append("\n");
                    }
                    sb.append("  }\n");
                    if (++n >= 30) break;
                }
            }
            if (n == 0) sb.append("  NaoIdentificado {\n    string motivo\n  }\n");
            return sb.toString();
        }
        StringBuilder sb = new StringBuilder("graph LR\n");
        int n = 0;
        if (bundle.metadata != null && bundle.metadata.technologies != null) {
            for (com.noturno.nci.model.NciTechnology t : bundle.metadata.technologies) {
                sb.append("  ").append(mermaidId(t.name)).append("[\"")
                        .append(cell(t.name)).append("\"]\n");
                if (++n >= 30) break;
            }
        }
        if (n == 0) sb.append("  N1[\"Não identificado\"]\n");
        return sb.toString();
    }

    private static String node(String id, Map<String, NciSymbol> byId) {
        NciSymbol s = byId.get(id);
        String name = s == null ? shortId(id) : (s.qualifiedName == null ? s.name : s.qualifiedName);
        return mermaidId(name == null ? shortId(id) : name);
    }

    private static String mermaidId(String value) {
        if (value == null) return "N";
        String out = value.replaceAll("[^A-Za-z0-9_]", "_");
        if (out.isEmpty() || Character.isDigit(out.charAt(0))) out = "N" + out;
        return out;
    }

    // ---------------------------------------------------------------- database

    private List<NciDoc> generateDatabase(NciAnalysisBundle bundle) {
        List<NciDoc> out = new ArrayList<NciDoc>();
        NciDatabaseMap db = bundle.databaseMap == null ? new NciDatabaseMap() : bundle.databaseMap;

        StringBuilder schema = new StringBuilder();
        schema.append(front("database:DATABASE_SCHEMA", "", "", "FACT", false,
                bundle.generatedAt, bundle.model));
        schema.append("# Database schema\n\n");
        if (db.tables.isEmpty() && db.entities.isEmpty()) {
            schema.append(NONE).append("\n");
        } else {
            schema.append("| Tabela/entidade | Origem | Colunas |\n|---|---|---:|\n");
            for (NciDatabaseMap.Table t : db.tables) {
                schema.append("| ").append(cell(t.name)).append(" | ").append(cell(t.evidenceFile))
                        .append(" | ").append(t.columns.size()).append(" |\n");
            }
            for (NciDatabaseMap.Entity e : db.entities) {
                schema.append("| ").append(cell(e.tableName == null || e.tableName.isEmpty()
                        ? e.name : e.tableName)).append(" | ").append(cell(e.evidenceFile))
                        .append(" | 0 |\n");
            }
        }
        out.add(doc("database:DATABASE_SCHEMA", "database/DATABASE_SCHEMA.md", "database", "", "",
                redactor.redact(schema.toString()), "FACT", false));

        StringBuilder tables = new StringBuilder();
        tables.append(front("database:TABLES", "", "", "FACT", false, bundle.generatedAt, bundle.model));
        tables.append("# Tabelas\n\n");
        if (db.tables.isEmpty()) {
            tables.append(NONE).append("\n");
        } else {
            for (NciDatabaseMap.Table t : db.tables) {
                tables.append("## ").append(cell(t.name)).append("\n\n");
                tables.append("Arquivo: `").append(code(t.evidenceFile)).append("` · linha ")
                        .append(t.line).append("\n\n");
                tables.append("Colunas: ").append(t.columns.isEmpty()
                        ? NONE : code(String.join(", ", t.columns))).append("\n\n");
                tables.append("Chave primária: ").append(t.primaryKeys.isEmpty()
                        ? NONE : code(String.join(", ", t.primaryKeys))).append("\n\n");
                tables.append("Chaves estrangeiras: ").append(t.foreignKeys.isEmpty()
                        ? NONE : code(String.join(", ", t.foreignKeys))).append("\n\n");
            }
        }
        out.add(doc("database:TABLES", "database/TABLES.md", "database", "", "",
                redactor.redact(tables.toString()), "FACT", false));

        StringBuilder rel = new StringBuilder();
        rel.append(front("database:RELATIONSHIPS", "", "", "FACT", false, bundle.generatedAt, bundle.model));
        rel.append("# Relacionamentos\n\n");
        boolean any = false;
        for (NciDatabaseMap.Table t : db.tables) {
            for (String fk : t.foreignKeys) {
                rel.append("- `").append(code(t.name)).append("`: ").append(code(fk)).append("\n");
                any = true;
            }
        }
        if (!any) rel.append(NONE).append("\n");
        out.add(doc("database:RELATIONSHIPS", "database/RELATIONSHIPS.md", "database", "", "",
                redactor.redact(rel.toString()), "FACT", false));

        StringBuilder queries = new StringBuilder();
        queries.append(front("database:QUERIES", "", "", "FACT", false, bundle.generatedAt, bundle.model));
        queries.append("# Consultas\n\n").append(NONE)
                .append(" (a extração de queries parametrizadas será ampliada em entrega futura).\n");
        out.add(doc("database:QUERIES", "database/QUERIES.md", "database", "", "",
                redactor.redact(queries.toString()), "FACT", false));
        return out;
    }

    // ---------------------------------------------------------------- helpers

    private static String signatures(NciFileEntry entry) {
        StringBuilder sb = new StringBuilder();
        if (entry.symbols != null) {
            for (NciSymbol s : entry.symbols) {
                if (s == null) continue;
                sb.append(s.kind).append(' ').append(s.signature == null ? s.name : s.signature)
                        .append(" [").append(s.startLine).append("-").append(s.endLine).append("]\n");
            }
        }
        if (sb.length() == 0) sb.append("(sem símbolos estruturais identificados)\n");
        return sb.toString();
    }

    private static String front(String id, String source, String hash, String confidence,
                                boolean ai, long generatedAt, String model) {
        StringBuilder sb = new StringBuilder("---\n");
        sb.append("nci-id: ").append(id).append("\n");
        sb.append("source: ").append(source.isEmpty() ? "-" : source).append("\n");
        sb.append("source-hash: ").append(hash.isEmpty() ? "-" : shortHash(hash)).append("\n");
        sb.append("generated-at: ").append(iso(generatedAt)).append("\n");
        sb.append("model: ").append(model == null || model.isEmpty() ? "-" : model).append("\n");
        sb.append("confidence: ").append(confidence).append("\n");
        sb.append("ai-enhanced: ").append(ai).append("\n");
        sb.append("---\n\n");
        return sb.toString();
    }

    private static NciDoc doc(String id, String path, String kind, String source,
                              String hash, String content, String confidence, boolean ai) {
        String safe = content == null || content.trim().isEmpty()
                ? "# Documento indisponível\n\n" + NONE + "\n" : content;
        return new NciDoc(id, path, kind, source, hash, safe, confidence, ai);
    }

    static String fileDocPath(NciFileEntry entry) {
        String language = entry.language == null || entry.language.trim().isEmpty()
                ? "unknown" : entry.language.replace('/', '_').replace('\\', '_');
        String source = entry.path.replace('\\', '/');
        return "files/" + language + "/" + source + ".md";
    }

    private static String sourceLink(String docPath, String source) {
        int up = docPath.split("/").length;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < up; i++) sb.append("../");
        sb.append(source.replace('\\', '/'));
        return sb.toString();
    }

    private static String relativeDocLink(String fromPath, String toPath) {
        if (fromPath == null || fromPath.isEmpty()) return toPath;
        java.nio.file.Path from = Paths.get(fromPath).getParent();
        if (from == null) return toPath;
        return from.relativize(Paths.get(toPath)).toString().replace('\\', '/');
    }

    private static String anchor(NciSymbol s) {
        String name = s.qualifiedName == null ? s.name : s.qualifiedName;
        String slug = name == null ? "symbol" : name.replaceAll("[^A-Za-z0-9_]", "-").toLowerCase(Locale.ROOT);
        return "sym-" + slug + "-" + shortHash(s.id);
    }

    private static String shortHash(String value) {
        if (value == null) return "unknown";
        return value.length() <= 10 ? value : value.substring(0, 10);
    }

    private static String shortId(String id) {
        if (id == null) return "unknown";
        int last = id.lastIndexOf('.');
        return last >= 0 ? id.substring(last + 1) : shortHash(id);
    }

    private static String fileName(String path) {
        String s = path.replace('\\', '/');
        int slash = s.lastIndexOf('/');
        return slash < 0 ? s : s.substring(slash + 1);
    }

    private static String iso(long millis) {
        return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss").format(new Date(millis));
    }

    private static String code(String value) {
        return value == null ? "" : value.replace("`", "'");
    }

    private static String cell(String value) {
        String s = value == null ? "" : value.replace("|", "\\|").replace("\n", " ");
        return s.isEmpty() ? NONE : s;
    }
}
