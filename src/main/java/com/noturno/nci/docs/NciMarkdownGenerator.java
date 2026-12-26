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
        docs.addAll(generateDictionaries(bundle, symbolDoc));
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
                sb.append("- [Índice global (arquivos + dicionários)](GLOBAL_INDEX.md)\n");
                sb.append("- [Dicionário de classes](CLASSES.md)\n");
                sb.append("- [Dicionário de métodos](METHODS.md)\n");
                sb.append("- [Dicionário de variáveis](VARIABLES.md)\n");
                sb.append("- [Dicionário de imports](IMPORTS.md)\n");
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

            sb.append("## Identificação\n\n");
            sb.append("| Campo | Valor |\n|---|---|\n");
            sb.append("| Nome | `").append(code(fileName(entry.path))).append("` |\n");
            sb.append("| Caminho | `").append(code(entry.path)).append("` |\n");
            sb.append("| Linguagem | `").append(code(language)).append("` |\n");
            sb.append("| Status da análise | `").append(code(entry.status == null ? NciConstants.STATUS_OK : entry.status)).append("` |\n");
            sb.append("| Hash | `").append(code(shortHash(entry.hash))).append("` |\n\n");
            sb.append("## Finalidade\n\n");
            sb.append("Documentação estrutural gerada automaticamente para este arquivo. ");
            sb.append("A finalidade funcional detalhada deve ser confirmada no código-fonte e, quando disponível, no resumo por IA.\n\n");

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
                    .append("- [Índice global](../../analysis/GLOBAL_INDEX.md)\n")
                    .append("- [Visão geral](../../analysis/PROJECT_OVERVIEW.md)\n")
                    .append("- [Arquitetura](../../analysis/ARCHITECTURE.md)\n")
                    .append("- [Dependências](../../analysis/DEPENDENCIES.md)\n")
                    .append("- [Dicionário de classes](../../analysis/CLASSES.md)\n")
                    .append("- [Dicionário de métodos](../../analysis/METHODS.md)\n")
                    .append("- [Dicionário de variáveis](../../analysis/VARIABLES.md)\n")
                    .append("- [Dicionário de imports](../../analysis/IMPORTS.md)\n")
                    .append("- [Diagrama de arquitetura](../../diagrams/SYSTEM_ARCHITECTURE.md)\n")
                    .append("- [Diagrama de dependências](../../diagrams/MODULE_DEPENDENCIES.md)\n");

            sb.append("\n## Impactos e rastreabilidade\n\n");
            sb.append("- Arquivo-fonte: `").append(code(entry.path)).append("`\n");
            sb.append("- Hash de análise: `").append(code(shortHash(entry.hash))).append("`\n");
            sb.append("- Esta documentação é gerada por análise estrutural; valide regras de negócio no código original.\n");

            out.add(doc("file:" + entry.path, path, "file", entry.path, entry.hash,
                    redactor.redact(sb.toString()), ai ? "FACT+AI" : "FACT", ai));
        }
        return out;
    }

    private static String stableElementId(NciSymbol s) {
        if (s == null) return "UNKNOWN";
        String kind = (s.kind == null ? "SYMBOL" : s.kind).toUpperCase(Locale.ROOT);
        String qn = s.qualifiedName == null ? s.name : s.qualifiedName;
        String owner = "";
        if (qn != null && qn.contains("#")) owner = qn.substring(0, qn.indexOf('#'));
        else if (s.file != null) owner = s.file;
        if ("METHOD".equals(kind) || "FUNCTION".equals(kind) || "CONSTRUCTOR".equals(kind)) {
            String sig = s.signature == null ? s.name : s.signature;
            return kind + ":" + owner + "#" + (sig == null ? "unknown" : sig);
        }
        if ("FIELD".equals(kind) || "VARIABLE".equals(kind) || "CONSTANT".equals(kind)) {
            return "FIELD:" + owner + "#" + (s.name == null ? "unknown" : s.name);
        }
        if ("CLASS".equals(kind) || "INTERFACE".equals(kind) || "ENUM".equals(kind)) {
            return kind + ":" + (qn == null ? "unknown" : qn);
        }
        return kind + ":" + (qn == null ? shortHash(s.id) : qn);
    }

    private static void appendSymbol(StringBuilder sb, String currentDocPath, NciSymbol s,
                                     Map<String, NciSymbol> byId,
                                     Map<String, String> symbolDoc,
                                     NciCallGraph graph) {
        String anchor = anchor(s);
        String stableId = stableElementId(s);
        sb.append("### <a id=\"").append(anchor).append("\"></a> `")
                .append(code(s.qualifiedName == null ? s.name : s.qualifiedName)).append("`\n\n");
        sb.append("- ID estável: `").append(code(stableId)).append("`\n");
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
            sb.append("- Pular para origem: [").append(code(fileName(s.file))).append(":").append(s.startLine)
                    .append("](").append(sourceLink(currentDocPath, s.file)).append("#L")
                    .append(s.startLine).append(")\n");
        }
        if (graph != null) {
            appendRefs(sb, currentDocPath, "Chamadores", graph.callers.get(s.id), byId, symbolDoc);
            appendRefs(sb, currentDocPath, "Chamados", graph.callees.get(s.id), byId, symbolDoc);
            appendMethodFlowMermaid(sb, s, graph, byId);
        }
        sb.append("- Referência NCI: `nci://symbol/").append(code(s.id)).append("`\n\n");
    }

    private static void appendMethodFlowMermaid(StringBuilder sb, NciSymbol s, NciCallGraph graph, Map<String, NciSymbol> byId) {
        if (s == null || graph == null) return;
        String kind = s.kind == null ? "" : s.kind;
        if (!("method".equals(kind) || "function".equals(kind) || "constructor".equals(kind))) return;
        List<String> callees = graph.callees == null ? null : graph.callees.get(s.id);
        if (callees == null || callees.isEmpty()) return;
        sb.append("- Fluxo (Mermaid):\n\n");
        sb.append("```mermaid\nflowchart TD\n");
        String from = "  A[\"" + safeMermaid(s.name == null ? "metodo" : s.name) + "\"]";
        sb.append(from).append("\n");
        int i = 0;
        for (String id : callees) {
            if (id == null) continue;
            NciSymbol t = byId.get(id);
            String name = t == null ? shortId(id) : (t.name == null ? shortId(id) : t.name);
            String node = "N" + (i++) + "[\"" + safeMermaid(name) + "\"]";
            sb.append("  A --> ").append(node).append("\n");
            if (i >= 12) { sb.append("  A --> M[\"...mais chamadas\"]\n"); break; }
        }
        sb.append("```\n");
    }

    private static String safeMermaid(String s) {
        if (s == null) return "";
        return s.replace("\"", "'").replace("\n", " ").replace("\r", " ");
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

    // ----------------------------------------------------------- dictionaries

    private List<NciDoc> generateDictionaries(NciAnalysisBundle bundle, Map<String, String> symbolDoc) {
        List<NciDoc> out = new ArrayList<NciDoc>();
        if (bundle == null) return out;
        String model = bundle.model == null ? "" : bundle.model;
        List<NciSymbol> symbols = (bundle.symbols != null && bundle.symbols.symbols != null)
                ? bundle.symbols.symbols : new ArrayList<NciSymbol>();
        out.add(makeDictionaryDoc("CLASSES", "Dicionário de classes", bundle, model, symbols, symbolDoc, new String[]{"class"}));
        out.add(makeDictionaryDoc("INTERFACES", "Dicionário de interfaces/enums", bundle, model, symbols, symbolDoc, new String[]{"interface","enum"}));
        out.add(makeDictionaryDoc("METHODS", "Dicionário de métodos/funções", bundle, model, symbols, symbolDoc, new String[]{"method","function"}));
        out.add(makeDictionaryDoc("CONSTRUCTORS", "Dicionário de construtores", bundle, model, symbols, symbolDoc, new String[]{"constructor"}));
        out.add(makeDictionaryDoc("VARIABLES", "Dicionário de atributos/variáveis/constantes", bundle, model, symbols, symbolDoc, new String[]{"field","variable","constant"}));
        out.add(makeImportsDictionary(bundle, model));
        out.add(makeDependenciesDictionary(bundle, model));
        out.add(makeHeuristicDictionary("ENDPOINTS", "Dicionário de endpoints (heurística)", bundle, model, symbols, symbolDoc));
        out.add(makeHeuristicDictionary("EXCEPTIONS", "Dicionário de exceções/erros (heurística)", bundle, model, symbols, symbolDoc));
        out.add(makeHeuristicDictionary("ANNOTATIONS", "Dicionário de anotações (heurística)", bundle, model, symbols, symbolDoc));
        out.add(makeDatabaseDictionary(bundle, model));
        out.add(makeAnalysisHistoryDoc(bundle, model));
        out.add(makeGlobalIndex(bundle, model));
        return out;
    }

    private NciDoc makeDictionaryDoc(String name, String title, NciAnalysisBundle bundle, String model,
                                     List<NciSymbol> symbols, Map<String, String> symbolDoc, String[] kinds) {
        String path = "analysis/" + name + ".md";
        StringBuilder sb = new StringBuilder();
        sb.append(front("analysis:" + name, "", "", "FACT", false, bundle.generatedAt, model));
        sb.append("# ").append(title).append("\n\n");
        sb.append("Gerado a partir do índice NCI. Cada item aponta para a documentação do arquivo de origem.\n\n");
        sb.append("| ID estável | Nome | Tipo | Arquivo | Linha | Doc |\n");
        sb.append("|---|---|---|---|---:|---|\n");
        int count = 0;
        for (NciSymbol s : symbols) {
            if (s == null || s.kind == null) continue;
            boolean ok = false;
            for (String k : kinds) { if (k.equals(s.kind)) { ok = true; break; } }
            if (!ok) continue;
            String doc = symbolDoc.get(s.id);
            String link = (doc == null) ? "-" : "[abrir](" + relativeDocLink(path, doc) + "#" + anchor(s) + ")";
            sb.append("| `").append(code(stableElementId(s))).append("` | `")
                    .append(code(s.qualifiedName == null ? s.name : s.qualifiedName)).append("` | `")
                    .append(code(s.kind)).append("` | `").append(code(s.file)).append("` | ")
                    .append(s.startLine).append(" | ").append(link).append(" |\n");
            count++;
        }
        if (count == 0) sb.append("\n").append(NONE).append("\n");
        sb.append("\n## Referências\n\n")
                .append("- [Índice](INDEX.md)\n")
                .append("- [Índice global](GLOBAL_INDEX.md)\n")
                .append("- [Dependências](DEPENDENCIES.md)\n");
        return doc("analysis:" + name, path, "analysis", "", "", redactor.redact(sb.toString()), "FACT", false);
    }

    private NciDoc makeImportsDictionary(NciAnalysisBundle bundle, String model) {
        String name = "IMPORTS";
        String path = "analysis/" + name + ".md";
        StringBuilder sb = new StringBuilder();
        sb.append(front("analysis:" + name, "", "", "FACT", false, bundle.generatedAt, model));
        sb.append("# Dicionário de imports/dependências declaradas\n\n");
        sb.append("| Arquivo | Import/Tipo |\n|---|---|\n");
        int count = 0;
        if (bundle.fileIndex != null && bundle.fileIndex.files != null) {
            for (NciFileEntry entry : bundle.fileIndex.files) {
                if (entry == null) continue;
                for (String imp : entry.imports) {
                    sb.append("| `").append(code(entry.path)).append("` | `").append(code(imp)).append("` |\n");
                    count++;
                }
            }
        }
        if (count == 0) sb.append("\n").append(NONE).append("\n");
        sb.append("\n- [Índice global](GLOBAL_INDEX.md)\n");
        return doc("analysis:" + name, path, "analysis", "", "", redactor.redact(sb.toString()), "FACT", false);
    }

    private NciDoc makeDependenciesDictionary(NciAnalysisBundle bundle, String model) {
        String name = "DEPENDENCIES_GRAPH";
        String path = "analysis/" + name + ".md";
        StringBuilder sb = new StringBuilder();
        sb.append(front("analysis:" + name, "", "", "FACT", false, bundle.generatedAt, model));
        sb.append("# Dicionário de dependências\n\n");
        sb.append("| Nome | Versão | Tipo | Escopo | Evidência |\n|---|---|---|---|---|\n");
        int count = 0;
        if (bundle.dependencies != null && bundle.dependencies.dependencies != null) {
            for (NciDependency d : bundle.dependencies.dependencies) {
                if (d == null) continue;
                sb.append("| `").append(code(d.name)).append("` | `").append(code(d.version))
                        .append("` | `").append(code(d.kind)).append("` | `").append(code(d.scope))
                        .append("` | `").append(code(d.evidenceFile)).append("` |\n");
                count++;
                if (count >= 500) { sb.append("\n> Lista limitada a 500 itens.\n"); break; }
            }
        }
        if (count == 0) sb.append("\n").append(NONE).append("\n");
        sb.append("\n- [Dependências (resumo)](DEPENDENCIES.md)\n- [Índice global](GLOBAL_INDEX.md)\n");
        return doc("analysis:" + name, path, "analysis", "", "", redactor.redact(sb.toString()), "FACT", false);
    }

    private NciDoc makeHeuristicDictionary(String name, String title, NciAnalysisBundle bundle, String model,
                                     List<NciSymbol> symbols, Map<String, String> symbolDoc) {
        String path = "analysis/" + name + ".md";
        StringBuilder sb = new StringBuilder();
        sb.append(front("analysis:" + name, "", "", "FACT", false, bundle.generatedAt, model));
        sb.append("# ").append(title).append("\n\n");
        sb.append("Gerado por heurística a partir dos nomes/assinaturas indexados (pode conter falsos negativos).\n\n");
        sb.append("| Evidência | Tipo | Arquivo | Linha | Doc |\n|---|---|---|---:|---|\n");
        int count = 0;
        for (NciSymbol s : symbols) {
            if (s == null) continue;
            String hay = ((s.name == null ? "" : s.name) + " " + (s.signature == null ? "" : s.signature) + " " + (s.qualifiedName == null ? "" : s.qualifiedName)).toLowerCase(Locale.ROOT);
            boolean match = false;
            String kindLabel = "symbol";
            if ("ENDPOINTS".equals(name)) {
                match = hay.contains("mapping") || hay.contains("@get") || hay.contains("@post") || hay.contains("@put") || hay.contains("@delete")
                        || hay.contains("@path") || hay.contains("route") || hay.contains("endpoint") || hay.contains("/api");
                kindLabel = "endpoint-candidate";
            } else if ("EXCEPTIONS".equals(name)) {
                match = hay.contains("exception") || hay.contains("error") || hay.contains("throw") || hay.contains("fail");
                kindLabel = "exception/error-candidate";
            } else if ("ANNOTATIONS".equals(name)) {
                match = hay.contains("@") || hay.contains("annotation");
                kindLabel = "annotation-candidate";
            }
            String doc = symbolDoc.get(s.id);
            String link = (doc == null) ? "-" : "[abrir](" + relativeDocLink(path, doc) + "#" + anchor(s) + ")";
            sb.append("| `").append(code(s.qualifiedName == null ? s.name : s.qualifiedName)).append("` | `")
                    .append(code(kindLabel)).append("` | `").append(code(s.file)).append("` | ")
                    .append(s.startLine).append(" | ").append(link).append(" |\n");
            count++;
            if (count >= 500) { sb.append("\n> Lista limitada a 500 itens.\n"); break; }
        }
        if (count == 0) sb.append("\n").append(NONE).append("\n");
        sb.append("\n## Referências\n\n- [Índice global](GLOBAL_INDEX.md)\n- [Índice](INDEX.md)\n");
        return doc("analysis:" + name, path, "analysis", "", "", redactor.redact(sb.toString()), "FACT", false);
    }

    private NciDoc makeDatabaseDictionary(NciAnalysisBundle bundle, String model) {
        String name = "DATABASE";
        String path = "analysis/" + name + ".md";
        StringBuilder sb = new StringBuilder();
        sb.append(front("analysis:" + name, "", "", "FACT", false, bundle.generatedAt, model));
        sb.append("# Dicionário de banco de dados\n\n");
        sb.append("## Tabelas (evidências)\n\n");
        if (bundle.databaseMap != null && bundle.databaseMap.tables != null && !bundle.databaseMap.tables.isEmpty()) {
            sb.append("| Tabela | Colunas | Chaves PK | Chaves FK | Origem | Linha |\n|---|---|---|---|---|---:|\n");
            for (com.noturno.nci.model.NciDatabaseMap.Table t : bundle.databaseMap.tables) {
                if (t == null) continue;
                String cols = (t.columns == null || t.columns.isEmpty()) ? NONE : code(String.join(", ", t.columns));
                String pks = (t.primaryKeys == null || t.primaryKeys.isEmpty()) ? "-" : code(String.join(", ", t.primaryKeys));
                String fks = (t.foreignKeys == null || t.foreignKeys.isEmpty()) ? "-" : code(String.join(", ", t.foreignKeys));
                sb.append("| `").append(code(t.name)).append("` | ").append(cols).append(" | ").append(pks).append(" | ").append(fks)
                        .append(" | `").append(code(t.evidenceFile)).append("` | ").append(t.line).append(" |\n");
            }
        } else { sb.append(NONE).append("\n"); }
        sb.append("\n## Entidades mapeadas\n\n");
        if (bundle.databaseMap != null && bundle.databaseMap.entities != null && !bundle.databaseMap.entities.isEmpty()) {
            sb.append("| Entidade | Tabela | Origem | Linha |\n|---|---|---|---:|\n");
            for (com.noturno.nci.model.NciDatabaseMap.Entity e : bundle.databaseMap.entities) {
                if (e == null) continue;
                sb.append("| `").append(code(e.name)).append("` | `").append(code(e.tableName)).append("` | `").append(code(e.evidenceFile)).append("` | ").append(e.line).append(" |\n");
            }
        } else { sb.append(NONE).append("\n"); }
        sb.append("\n## Conexões (valores redigidos)\n\n");
        if (bundle.databaseMap != null && bundle.databaseMap.connections != null && !bundle.databaseMap.connections.isEmpty()) {
            sb.append("| Propriedade | Driver | Origem | Modo |\n|---|---|---|---|\n");
            for (com.noturno.nci.model.NciDatabaseMap.Connection c : bundle.databaseMap.connections) {
                if (c == null) continue;
                sb.append("| `").append(code(c.property)).append("` | `").append(code(c.driver)).append("` | `").append(code(c.evidenceFile)).append("` | `").append(code(c.mode)).append("` |\n");
            }
        } else { sb.append(NONE).append("\n"); }
        sb.append("\n## Referências\n\n- [Banco de dados (resumo)](../database/DATABASE_SCHEMA.md)\n- [Índice global](GLOBAL_INDEX.md)\n");
        return doc("analysis:" + name, path, "analysis", "", "", redactor.redact(sb.toString()), "FACT", false);
    }

    private NciDoc makeAnalysisHistoryDoc(NciAnalysisBundle bundle, String model) {
        String name = "ANALYSIS_HISTORY";
        String path = "analysis/" + name + ".md";
        StringBuilder sb = new StringBuilder();
        sb.append(front("analysis:" + name, "", "", "FACT", false, bundle.generatedAt, model));
        sb.append("# Histórico de análise NCI\n\n");
        sb.append("Este documento registra o estado da última geração. O histórico detalhado por execução fica em `.noturno/index/analysis-history.log`.\n\n");
        sb.append("| Campo | Valor |\n|---|---|\n");
        sb.append("| Gerado em | `").append(code(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new java.util.Date(bundle.generatedAt)))).append("` |\n");
        sb.append("| Projeto | `").append(code(bundle.projectId == null ? "" : bundle.projectId)).append("` |\n");
        int files = (bundle.fileIndex != null && bundle.fileIndex.files != null) ? bundle.fileIndex.files.size() : 0;
        int syms = (bundle.symbols != null && bundle.symbols.symbols != null) ? bundle.symbols.symbols.size() : 0;
        sb.append("| Arquivos indexados | ").append(files).append(" |\n");
        sb.append("| Símbolos indexados | ").append(syms).append(" |\n");
        sb.append("\n## Política de atualização\n\n");
        sb.append("- Docs por arquivo são regeneradas quando o hash do arquivo muda (ou na geração completa).\n");
        sb.append("- Docs órfãs de arquivos removidos são limpas durante a geração.\n");
        sb.append("- Referências cruzadas e dicionários globais são regenerados a cada geração.\n");
        sb.append("- O código-fonte original permanece como fonte da verdade.\n");
        sb.append("\n## Referências\n\n- [Índice global](GLOBAL_INDEX.md)\n- [Índice](INDEX.md)\n");
        return doc("analysis:" + name, path, "analysis", "", "", redactor.redact(sb.toString()), "FACT", false);
    }

    private NciDoc makeGlobalIndex(NciAnalysisBundle bundle, String model) {
        String name = "GLOBAL_INDEX";
        String path = "analysis/" + name + ".md";
        StringBuilder sb = new StringBuilder();
        sb.append(front("analysis:" + name, "", "", "FACT", false, bundle.generatedAt, model));
        sb.append("# Índice global da base NCI\n\n");
        sb.append("Ponto de entrada para navegação da documentação por arquivo e por dicionários.\n\n");
        sb.append("## Dicionários\n\n");
        sb.append("- [Classes](CLASSES.md)\n");
        sb.append("- [Interfaces/Enums](INTERFACES.md)\n");
        sb.append("- [Métodos/Funções](METHODS.md)\n");
        sb.append("- [Construtores](CONSTRUCTORS.md)\n");
        sb.append("- [Atributos/Variáveis/Constantes](VARIABLES.md)\n");
        sb.append("- [Imports](IMPORTS.md)\n");
        sb.append("- [Dependências (grafo)](DEPENDENCIES_GRAPH.md)\n");
        sb.append("- [Dependências (resumo)](DEPENDENCIES.md)\n");
        sb.append("- [Endpoints (heurística)](ENDPOINTS.md)\n");
        sb.append("- [Exceções/Erros (heurística)](EXCEPTIONS.md)\n");
        sb.append("- [Anotações (heurística)](ANNOTATIONS.md)\n");
        sb.append("- [Banco de dados (dicionário)](DATABASE.md)\n");
        sb.append("- [Arquitetura](ARCHITECTURE.md)\n");
        sb.append("- [Fluxos de dados](DATA_FLOWS.md)\n");
        sb.append("- [Banco de dados (resumo)](../database/DATABASE_SCHEMA.md)\n");
        sb.append("- [Diagrama de arquitetura](../diagrams/SYSTEM_ARCHITECTURE.md)\n");
        sb.append("- [Histórico de análise](ANALYSIS_HISTORY.md)\n");
        sb.append("\n## Arquivos documentados\n\n");
        if (bundle.fileIndex != null && bundle.fileIndex.files != null) {
            for (NciFileEntry entry : bundle.fileIndex.files) {
                if (entry == null || entry.path == null) continue;
                String docPath = fileDocPath(entry);
                sb.append("- `").append(code(entry.path)).append("` → [doc](")
                        .append(relativeDocLink(path, docPath)).append(")\n");
            }
        } else {
            sb.append(NONE).append("\n");
        }
        return doc("analysis:" + name, path, "analysis", "", "", redactor.redact(sb.toString()), "FACT", false);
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
