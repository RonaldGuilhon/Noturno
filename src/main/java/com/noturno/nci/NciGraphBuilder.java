package com.noturno.nci;

import com.noturno.nci.model.NciCallGraph;
import com.noturno.nci.model.NciConstants;
import com.noturno.nci.model.NciDatabaseMap;
import com.noturno.nci.model.NciDependency;
import com.noturno.nci.model.NciDependencyIndex;
import com.noturno.nci.model.NciFileEntry;
import com.noturno.nci.model.NciFileIndex;
import com.noturno.nci.model.NciReference;
import com.noturno.nci.model.NciReferenceIndex;
import com.noturno.nci.model.NciSymbol;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Construtor do grafo NCI (Fase 2).
 * So cria arestas quando ha evidencia: mesmo arquivo/classe, import explicito
 * ou import wildcard. Sem evidencia, registra NOT_FOUND em vez de inventar alvo.
 */
@Component
public class NciGraphBuilder {

    /** Resultado agregado da Fase 2. */
    public static class GraphResult {
        public final NciReferenceIndex references = new NciReferenceIndex();
        public final NciCallGraph callGraph = new NciCallGraph();
        public final NciDependencyIndex dependencies = new NciDependencyIndex();
        public final NciDatabaseMap databaseMap = new NciDatabaseMap();
    }

    private static final Pattern POM_DEPENDENCY = Pattern.compile("<dependency>(.*?)</dependency>", Pattern.DOTALL);
    private static final Pattern POM_TAG = Pattern.compile("<(groupId|artifactId|version)>(.*?)</\\1>", Pattern.DOTALL);
    private static final Pattern JSON_DEPS = Pattern.compile("\"(dependencies|devDependencies)\"\\s*:\\s*\\{(.*?)\\}", Pattern.DOTALL);
    private static final Pattern JSON_ENTRY = Pattern.compile("\"([^\"]+)\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern ENTITY_ANNOTATION = Pattern.compile("@Entity\\b");
    private static final Pattern TABLE_ANNOTATION = Pattern.compile("@Table\\s*\\(\\s*(?:name\\s*=\\s*)?\"([^\"]+)\"");
    private static final Pattern CLASS_DECLARATION = Pattern.compile("\\b(?:class|interface|enum)\\s+([A-Za-z_$][\\w$]*)");

    private static final Set<String> CONFIG_PROPERTIES = new HashSet<String>(Arrays.asList(
            "spring.datasource.url",
            "spring.datasource.driver-class-name",
            "spring.datasource.username",
            "spring.datasource.password",
            "javax.persistence.jdbc.url",
            "javax.persistence.jdbc.driver",
            "hibernate.connection.url",
            "hibernate.connection.driver_class",
            "jdbc.url",
            "db.url"
    ));

    public GraphResult build(Path root, String projectId, long generatedAt, NciFileIndex fileIndex) {
        GraphResult result = new GraphResult();
        if (fileIndex == null) return result;

        result.references.projectId = projectId;
        result.references.generatedAt = generatedAt;
        result.callGraph.projectId = projectId;
        result.callGraph.generatedAt = generatedAt;
        result.dependencies.projectId = projectId;
        result.dependencies.generatedAt = generatedAt;
        result.databaseMap.projectId = projectId;
        result.databaseMap.generatedAt = generatedAt;

        Map<String, List<NciSymbol>> byQualified = new LinkedHashMap<String, List<NciSymbol>>();
        Map<String, List<NciSymbol>> byName = new LinkedHashMap<String, List<NciSymbol>>();
        Map<String, List<NciSymbol>> byFile = new LinkedHashMap<String, List<NciSymbol>>();
        Set<String> internalTypes = new HashSet<String>();

        for (NciFileEntry entry : fileIndex.files) {
            if (entry == null || entry.path == null) continue;
            for (NciSymbol s : entry.symbols) {
                if (s == null) continue;
                add(byQualified, key(s.qualifiedName), s);
                add(byName, key(s.name), s);
                add(byFile, key(entry.path), s);
                if ("type".equals(s.kind) && s.name != null) {
                    internalTypes.add(s.name);
                }
            }
        }

        Set<String> callNodes = new LinkedHashSet<String>();
        int unresolved = 0;

        for (NciFileEntry entry : fileIndex.files) {
            if (entry == null || entry.path == null) continue;

            // --- chamadas ---
            for (CallRefLike call : callsOf(entry)) {
                String callerLabel = normalizeScope(call.from);
                String callerId = resolveCaller(entry.path, callerLabel, byQualified, byFile);
                Resolution target = resolveTarget(entry, callerLabel, call.to, byQualified, byName, byFile);

                String toId = target.symbol == null
                        ? NciStableIds.unresolvedNode(entry.path, call.to + "@" + call.line)
                        : target.symbol.id;
                String confidence = target.symbol == null
                        ? NciConstants.CONFIDENCE_NOT_FOUND : target.confidence;
                boolean resolved = target.symbol != null;
                if (!resolved) unresolved++;

                NciReference ref = new NciReference(
                        NciStableIds.referenceId(callerId, toId, NciConstants.REF_CALL, entry.path, call.line),
                        callerId, toId, NciConstants.REF_CALL, entry.path, call.line,
                        confidence, "source-call:" + callerLabel + "->" + call.to, resolved, target.candidates);
                result.references.edges.add(ref);

                if (resolved) {
                    callNodes.add(callerId);
                    callNodes.add(toId);
                    addList(result.callGraph.callers, toId, callerId);
                    addList(result.callGraph.callees, callerId, toId);
                }
            }

            // --- imports ---
            NciSymbol owner = firstTypeSymbol(entry.path, byFile);
            String ownerId = owner == null ? null : owner.id;
            String fromId = ownerId == null ? "file:" + NciStableIds.fileId(entry.path) : ownerId;
            for (String imported : entry.imports) {
                if (imported == null || imported.trim().isEmpty()) continue;
                String simple = simpleName(imported);
                boolean internal = internalTypes.contains(simple) || isInternalByPackage(imported, byQualified);
                String toId;
                boolean resolved;
                if (internal) {
                    List<NciSymbol> candidates = byName.get(key(simple));
                    NciSymbol best = firstType(candidates);
                    toId = best == null ? "external:" + imported : best.id;
                    resolved = best != null;
                } else {
                    toId = "external:" + imported;
                    resolved = false;
                }
                result.references.edges.add(new NciReference(
                        NciStableIds.referenceId(fromId, toId, NciConstants.REF_IMPORT, entry.path, 0),
                        fromId, toId, NciConstants.REF_IMPORT, entry.path, 0,
                        NciConstants.CONFIDENCE_FACT, "import:" + imported, resolved, resolved ? 1 : 0));
            }

            // --- heranca / implementacao ---
            String typeId = ownerId;
            if (typeId != null) {
                for (String parent : entry.extendsTypes) {
                    addInheritance(result.references, entry.path, typeId, parent,
                            NciConstants.REF_EXTENDS, byQualified, byName, internalTypes);
                }
                for (String parent : entry.implementsTypes) {
                    addInheritance(result.references, entry.path, typeId, parent,
                            NciConstants.REF_IMPLEMENTS, byQualified, byName, internalTypes);
                }
            }
        }

        result.callGraph.nodes.addAll(callNodes);
        result.callGraph.nodeCount = callNodes.size();
        result.callGraph.edgeCount = sumLists(result.callGraph.callees);
        result.references.edgeCount = result.references.edges.size();

        buildDependencies(result, root, fileIndex, byQualified);
        buildDatabaseMap(result, root, fileIndex);
        return result;
    }

    /** Numero de arestas de chamada nao resolvidas (para o coverage). */
    public static int unresolvedCount(NciReferenceIndex references) {
        int count = 0;
        for (NciReference r : references.edges) {
            if (NciConstants.REF_CALL.equals(r.type) && !r.resolved) count++;
        }
        return count;
    }

    // ------------------------------------------------------------------ calls

    private static class CallRefLike {
        final String from;
        final String to;
        final int line;

        CallRefLike(String from, String to, int line) {
            this.from = from;
            this.to = to;
            this.line = line;
        }
    }

    private static class Resolution {
        final NciSymbol symbol;
        final String confidence;
        final int candidates;

        Resolution(NciSymbol symbol, String confidence, int candidates) {
            this.symbol = symbol;
            this.confidence = confidence;
            this.candidates = candidates;
        }
    }

    private static List<CallRefLike> callsOf(NciFileEntry entry) {
        List<CallRefLike> out = new ArrayList<CallRefLike>();
        if (entry.calls == null) return out;
        for (com.noturno.nci.model.NciCall c : entry.calls) {
            if (c != null && c.to != null) out.add(new CallRefLike(c.from, c.to, c.line));
        }
        return out;
    }

    private static String normalizeScope(String scope) {
        if (scope == null) return "";
        return scope.replace('#', '.').trim();
    }

    private static String resolveCaller(String file, String scope,
                                        Map<String, List<NciSymbol>> byQualified,
                                        Map<String, List<NciSymbol>> byFile) {
        List<NciSymbol> inFile = byFile.get(key(file));
        if (inFile == null) return NciStableIds.unresolvedNode(file, scope);
        List<NciSymbol> exact = byQualified.get(key(scope));
        if (exact != null) {
            NciSymbol s = findInFile(exact, file, true);
            if (s != null) return s.id;
        }
        String method = simpleName(scope);
        NciSymbol s = findByNameInFile(inFile, method);
        return s == null ? NciStableIds.unresolvedNode(file, scope) : s.id;
    }

    private static Resolution resolveTarget(NciFileEntry entry, String callerScope, String target,
                                            Map<String, List<NciSymbol>> byQualified,
                                            Map<String, List<NciSymbol>> byName,
                                            Map<String, List<NciSymbol>> byFile) {
        String targetKey = key(target);
        String callerClass = callerScope.contains(".")
                ? callerScope.substring(0, callerScope.lastIndexOf('.')) : "";
        List<NciSymbol> inFile = byFile.get(key(entry.path));

        // 1) mesmo tipo que o chamador -> evidencia forte
        if (!callerClass.isEmpty()) {
            List<NciSymbol> sameClass = byQualified.get(key(callerClass + "." + target));
            NciSymbol exact = firstMethod(sameClass);
            if (exact != null) return new Resolution(exact, NciConstants.CONFIDENCE_FACT, countMethods(sameClass));
        }

        // 2) import explicito da classe que contem o metodo
        if (entry.imports != null) {
            for (String imported : entry.imports) {
                String simple = simpleName(imported);
                if (simple.isEmpty()) continue;
                List<NciSymbol> candidates = byQualified.get(key(simple + "." + target));
                NciSymbol exact = firstMethod(candidates);
                if (exact != null) return new Resolution(exact, NciConstants.CONFIDENCE_FACT, countMethods(candidates));
            }
        }

        // 3) outro tipo no mesmo arquivo -> inferencia
        if (inFile != null) {
            List<NciSymbol> sameFile = methodsNamed(inFile, target);
            if (sameFile.size() == 1) {
                return new Resolution(sameFile.get(0), NciConstants.CONFIDENCE_INFERRED, 1);
            }
            if (!sameFile.isEmpty()) {
                return new Resolution(sameFile.get(0), NciConstants.CONFIDENCE_INFERRED, sameFile.size());
            }
        }

        // 4) import wildcard: usa o pacote como evidencia
        if (entry.imports != null) {
            for (String imported : entry.imports) {
                if (!imported.endsWith(".*")) continue;
                String pkg = imported.substring(0, imported.length() - 2);
                List<NciSymbol> candidates = byName.get(targetKey);
                List<NciSymbol> inPackage = new ArrayList<NciSymbol>();
                if (candidates != null) {
                    for (NciSymbol s : candidates) {
                        if (s.qualifiedName != null && s.qualifiedName.startsWith(pkg + ".")) inPackage.add(s);
                    }
                }
                NciSymbol best = firstMethod(inPackage);
                if (best != null) {
                    return new Resolution(best, NciConstants.CONFIDENCE_INFERRED, countMethods(inPackage));
                }
            }
        }

        return new Resolution(null, NciConstants.CONFIDENCE_NOT_FOUND, 0);
    }

    // ----------------------------------------------------------- inheritance

    private static void addInheritance(NciReferenceIndex index, String file, String fromId, String parent,
                                       String type, Map<String, List<NciSymbol>> byQualified,
                                       Map<String, List<NciSymbol>> byName, Set<String> internalTypes) {
        String simple = simpleName(parent);
        if (simple.isEmpty()) return;
        NciSymbol target = null;
        String confidence = NciConstants.CONFIDENCE_NOT_FOUND;
        int candidates = 0;

        List<NciSymbol> qualified = byQualified.get(key(simple));
        if (qualified != null) {
            target = firstType(qualified);
            candidates = countTypes(qualified);
            if (target != null) confidence = NciConstants.CONFIDENCE_FACT;
        }
        if (target == null && internalTypes.contains(simple)) {
            List<NciSymbol> named = byName.get(key(simple));
            target = firstType(named);
            candidates = countTypes(named);
            if (target != null) confidence = NciConstants.CONFIDENCE_FACT;
        }
        if (target == null) {
            List<NciSymbol> named = byName.get(key(simple));
            candidates = countTypes(named);
            if (candidates == 1) {
                target = firstType(named);
                confidence = NciConstants.CONFIDENCE_INFERRED;
            }
        }

        String toId = target == null ? "external:" + simple : target.id;
        index.edges.add(new NciReference(
                NciStableIds.referenceId(fromId, toId, type, file, 0),
                fromId, toId, type, file, 0, confidence, type + ":" + parent, target != null, candidates));
    }

    // ---------------------------------------------------------- dependencies

    private void buildDependencies(GraphResult result, Path root, NciFileIndex fileIndex,
                                   Map<String, List<NciSymbol>> byQualified) {
        Map<String, NciDependency> unique = new LinkedHashMap<String, NciDependency>();

        for (NciFileEntry entry : fileIndex.files) {
            if (entry == null || entry.imports == null) continue;
            for (String imported : entry.imports) {
                if (imported == null || imported.trim().isEmpty()) continue;
                String simple = simpleName(imported);
                boolean internal = !imported.contains(".") || byQualified.containsKey(key(simple));
                String kind = internal ? "internal-import" : "external-import";
                addDependency(unique, kind, imported, "", internal ? "internal" : scopeOf(imported),
                        entry.path, NciConstants.CONFIDENCE_FACT);
            }
        }

        String pom = readRelative(root, "pom.xml");
        if (pom != null) {
            Matcher deps = POM_DEPENDENCY.matcher(pom);
            while (deps.find()) {
                String block = deps.group(1);
                String group = tagValue(block, "groupId");
                String artifact = tagValue(block, "artifactId");
                String version = tagValue(block, "version");
                if (artifact.isEmpty()) continue;
                String name = group.isEmpty() ? artifact : group + ":" + artifact;
                addDependency(unique, "maven", name, version, "compile", "pom.xml", NciConstants.CONFIDENCE_FACT);
            }
        }

        for (NciFileEntry entry : fileIndex.files) {
            if (entry == null || entry.path == null) continue;
            String name = fileName(entry.path);
            if ("package.json".equals(name)) {
                String json = readRelative(root, entry.path);
                if (json != null) {
                    Matcher blocks = JSON_DEPS.matcher(json);
                    while (blocks.find()) {
                        String scope = blocks.group(1);
                        Matcher items = JSON_ENTRY.matcher(blocks.group(2));
                        while (items.find()) {
                            addDependency(unique, "npm", items.group(1), cleanVersion(items.group(2)),
                                    scope, entry.path, NciConstants.CONFIDENCE_FACT);
                        }
                    }
                }
            } else if ("requirements.txt".equals(name)) {
                String req = readRelative(root, entry.path);
                if (req != null) {
                    for (String line : req.split("\\r?\\n")) {
                        String trimmed = line.trim();
                        if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
                        Matcher m = Pattern.compile("^([A-Za-z0-9_.\\-]+)\\s*(.*)$").matcher(trimmed);
                        if (!m.find()) continue;
                        addDependency(unique, "pip", m.group(1), cleanVersion(m.group(2).trim()),
                                "runtime", entry.path, NciConstants.CONFIDENCE_FACT);
                    }
                }
            }
        }

        result.dependencies.dependencies.addAll(unique.values());
        result.dependencies.dependencyCount = result.dependencies.dependencies.size();
    }

    private static void addDependency(Map<String, NciDependency> unique, String kind, String name,
                                      String version, String scope, String evidence, String confidence) {
        String id = NciStableIds.dependencyId(kind, name, version, evidence);
        if (!unique.containsKey(id)) {
            unique.put(id, new NciDependency(id, name, version, kind, scope, evidence, confidence));
        }
    }

    // ----------------------------------------------------------- database map

    private void buildDatabaseMap(GraphResult result, Path root, NciFileIndex fileIndex) {
        Set<String> connectionKeys = new HashSet<String>();

        for (NciFileEntry entry : fileIndex.files) {
            if (entry == null || entry.path == null) continue;
            String lower = entry.path.toLowerCase(Locale.ROOT);
            boolean config = "configuration".equals(entry.language)
                    || lower.endsWith(".properties") || lower.endsWith(".yml") || lower.endsWith(".yaml");
            boolean sql = "sql".equals(entry.language) || lower.endsWith(".sql");
            boolean java = "java".equals(entry.language) || lower.endsWith(".java");

            if (config) {
                String content = readRelative(root, entry.path);
                if (content == null) continue;
                for (String line : content.split("\\r?\\n")) {
                    String trimmed = line.trim();
                    int idx = indexOfAssignment(trimmed);
                    if (idx <= 0) continue;
                    String property = trimmed.substring(0, idx).trim().toLowerCase(Locale.ROOT);
                    if (!CONFIG_PROPERTIES.contains(property)) continue;
                    String key = property + "@" + entry.path;
                    if (!connectionKeys.add(key)) continue;
                    NciDatabaseMap.Connection c = new NciDatabaseMap.Connection();
                    c.property = property;
                    c.driver = "";
                    c.valueRedacted = true;
                    c.tested = false;
                    c.mode = "CONFIG_IDENTIFIED";
                    c.evidenceFile = entry.path;
                    c.confidence = NciConstants.CONFIDENCE_FACT;
                    result.databaseMap.connections.add(c);
                }
            } else if (sql) {
                parseSqlTables(result.databaseMap, entry.path, readRelative(root, entry.path));
            } else if (java) {
                parseEntities(result.databaseMap, entry.path, readRelative(root, entry.path));
            }
        }

        if (result.databaseMap.connections.isEmpty()
                && result.databaseMap.tables.isEmpty()
                && result.databaseMap.entities.isEmpty()) {
            result.databaseMap.message = "Nenhuma conexao, tabela ou entidade de banco identificada.";
        } else {
            result.databaseMap.message = "Valores de credenciais nao foram lidos nem armazenados.";
        }
    }

    private static void parseSqlTables(NciDatabaseMap map, String path, String sql) {
        if (sql == null) return;
        String upper = sql.toUpperCase(Locale.ROOT);
        int from = 0;
        while (from < upper.length()) {
            int start = upper.indexOf("CREATE TABLE", from);
            if (start < 0) break;
            int nameStart = start + "CREATE TABLE".length();
            while (nameStart < sql.length() && Character.isWhitespace(sql.charAt(nameStart))) nameStart++;
            String restUpper = upper.substring(nameStart);
            if (restUpper.startsWith("IF NOT EXISTS")) {
                nameStart += "IF NOT EXISTS".length();
                while (nameStart < sql.length() && Character.isWhitespace(sql.charAt(nameStart))) nameStart++;
            }
            int nameEnd = nameStart;
            while (nameEnd < sql.length() && !Character.isWhitespace(sql.charAt(nameEnd))
                    && sql.charAt(nameEnd) != '(') nameEnd++;
            String tableName = stripQuotes(sql.substring(nameStart, nameEnd));
            int open = sql.indexOf('(', nameEnd);
            if (open < 0) break;
            int close = matchingParen(sql, open);
            if (close < 0) break;
            String body = sql.substring(open + 1, close);

            NciDatabaseMap.Table table = new NciDatabaseMap.Table();
            table.name = tableName;
            table.evidenceFile = path;
            table.line = lineOf(sql, start);
            table.confidence = NciConstants.CONFIDENCE_FACT;
            for (String part : splitTopLevel(body)) {
                String col = part.trim();
                if (col.isEmpty()) continue;
                String colUpper = col.toUpperCase(Locale.ROOT);
                if (colUpper.startsWith("PRIMARY KEY")) {
                    Matcher pk = Pattern.compile("\\(([^)]+)\\)").matcher(col);
                    if (pk.find()) table.primaryKeys.add(stripQuotes(pk.group(1).trim()));
                    continue;
                }
                if (colUpper.startsWith("FOREIGN KEY") || colUpper.startsWith("CONSTRAINT")
                        || colUpper.startsWith("UNIQUE") || colUpper.startsWith("CHECK")
                        || colUpper.startsWith("INDEX")) {
                    Matcher fk = Pattern.compile("FOREIGN KEY\\s*\\(([^)]+)\\)\\s*REFERENCES\\s+([\\w.]+)\\s*\\(([^)]+)\\)",
                            Pattern.CASE_INSENSITIVE).matcher(col);
                    if (fk.find()) {
                        table.foreignKeys.add(stripQuotes(fk.group(1).trim()) + " -> "
                                + fk.group(2).trim() + "." + stripQuotes(fk.group(3).trim()));
                    }
                    continue;
                }
                int space = 0;
                while (space < col.length() && !Character.isWhitespace(col.charAt(space))) space++;
                String columnName = stripQuotes(col.substring(0, space));
                if (columnName.isEmpty()) continue;
                table.columns.add(columnName);
                if (colUpper.contains("PRIMARY KEY")) table.primaryKeys.add(columnName);
                Matcher ref = Pattern.compile("REFERENCES\\s+([\\w.]+)\\s*\\(([^)]+)\\)", Pattern.CASE_INSENSITIVE).matcher(col);
                if (ref.find()) {
                    table.foreignKeys.add(columnName + " -> " + ref.group(1).trim() + "." + stripQuotes(ref.group(2).trim()));
                }
            }
            map.tables.add(table);
            from = close + 1;
        }
    }

    private static void parseEntities(NciDatabaseMap map, String path, String java) {
        if (java == null || !ENTITY_ANNOTATION.matcher(java).find()) return;
        Matcher table = TABLE_ANNOTATION.matcher(java);
        String tableName = table.find() ? table.group(1) : "";
        Matcher clazz = CLASS_DECLARATION.matcher(java);
        String className = clazz.find() ? clazz.group(1) : fileName(path).replace(".java", "");
        NciDatabaseMap.Entity entity = new NciDatabaseMap.Entity();
        entity.name = className;
        entity.tableName = tableName;
        entity.evidenceFile = path;
        entity.line = 0;
        entity.confidence = NciConstants.CONFIDENCE_FACT;
        map.entities.add(entity);
    }

    // ---------------------------------------------------------------- helpers

    private static int indexOfAssignment(String line) {
        int eq = line.indexOf('=');
        int colon = line.indexOf(':');
        if (eq < 0) return colon;
        if (colon < 0) return eq;
        return Math.min(eq, colon);
    }

    private static int matchingParen(String text, int open) {
        int depth = 0;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    private static List<String> splitTopLevel(String body) {
        List<String> out = new ArrayList<String>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') depth--;
            else if (c == ',' && depth == 0) {
                out.add(body.substring(start, i));
                start = i + 1;
            } else if (c == '\n' && depth == 0) {
                String piece = body.substring(start, i).trim();
                if (!piece.isEmpty() && !piece.startsWith("--")) out.add(piece);
                start = i + 1;
            }
        }
        out.add(body.substring(start));
        return out;
    }

    private static int lineOf(String text, int index) {
        int line = 1;
        for (int i = 0; i < index && i < text.length(); i++) {
            if (text.charAt(i) == '\n') line++;
        }
        return line;
    }

    private static String stripQuotes(String s) {
        if (s == null) return "";
        String out = s.trim();
        if (out.length() >= 2) {
            char first = out.charAt(0);
            char last = out.charAt(out.length() - 1);
            if ((first == '"' && last == '"') || (first == '`' && last == '`')
                    || (first == '[' && last == ']')) {
                out = out.substring(1, out.length() - 1);
            }
        }
        return out;
    }

    private static String tagValue(String block, String tag) {
        Matcher m = Pattern.compile("<" + tag + ">(.*?)</" + tag + ">", Pattern.DOTALL).matcher(block);
        return m.find() ? m.group(1).trim() : "";
    }

    private static String cleanVersion(String version) {
        if (version == null) return "";
        return version.replace("^", "").replace("~", "").trim();
    }

    private static String scopeOf(String imported) {
        int dot = imported.indexOf('.');
        return dot < 0 ? imported : imported.substring(0, dot);
    }

    private static String simpleName(String qualified) {
        if (qualified == null) return "";
        String s = qualified.replace('$', '.');
        int slash = s.lastIndexOf('/');
        if (slash >= 0) s = s.substring(slash + 1);
        int dot = s.lastIndexOf('.');
        return dot < 0 ? s : s.substring(dot + 1);
    }

    private static String fileName(String path) {
        String s = path.replace('\\', '/');
        int slash = s.lastIndexOf('/');
        return slash < 0 ? s : s.substring(slash + 1);
    }

    private static String key(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean isInternalByPackage(String imported, Map<String, List<NciSymbol>> byQualified) {
        for (String q : byQualified.keySet()) {
            if (q.length() > imported.length() && q.startsWith(imported.toLowerCase(Locale.ROOT) + ".")) return true;
        }
        return false;
    }

    private static void add(Map<String, List<NciSymbol>> map, String key, NciSymbol symbol) {
        List<NciSymbol> list = map.get(key);
        if (list == null) {
            list = new ArrayList<NciSymbol>();
            map.put(key, list);
        }
        list.add(symbol);
    }

    private static void addList(Map<String, List<String>> map, String key, String value) {
        List<String> list = map.get(key);
        if (list == null) {
            list = new ArrayList<String>();
            map.put(key, list);
        }
        if (!list.contains(value)) list.add(value);
    }

    private static int sumLists(Map<String, List<String>> map) {
        int total = 0;
        for (List<String> list : map.values()) total += list.size();
        return total;
    }

    private static NciSymbol findInFile(List<NciSymbol> symbols, String file, boolean preferMethod) {
        if (symbols == null) return null;
        for (NciSymbol s : symbols) {
            if (file.equals(s.file) && (!preferMethod || isCallable(s))) return s;
        }
        return null;
    }

    private static NciSymbol findByNameInFile(List<NciSymbol> symbols, String name) {
        if (symbols == null) return null;
        for (NciSymbol s : symbols) {
            if (isCallable(s) && name.equals(simpleName(s.qualifiedName == null ? s.name : s.qualifiedName))) return s;
        }
        return null;
    }

    private static NciSymbol firstTypeSymbol(String file, Map<String, List<NciSymbol>> byFile) {
        List<NciSymbol> symbols = byFile.get(key(file));
        return firstType(symbols);
    }

    private static NciSymbol firstType(List<NciSymbol> symbols) {
        if (symbols == null) return null;
        for (NciSymbol s : symbols) {
            if ("type".equals(s.kind)) return s;
        }
        return null;
    }

    private static NciSymbol firstMethod(List<NciSymbol> symbols) {
        if (symbols == null) return null;
        for (NciSymbol s : symbols) {
            if (isCallable(s)) return s;
        }
        return null;
    }

    private static List<NciSymbol> methodsNamed(List<NciSymbol> symbols, String name) {
        List<NciSymbol> out = new ArrayList<NciSymbol>();
        for (NciSymbol s : symbols) {
            if (isCallable(s) && name.equals(s.name)) out.add(s);
        }
        return out;
    }

    private static boolean isCallable(NciSymbol s) {
        return "method".equals(s.kind) || "constructor".equals(s.kind) || "function".equals(s.kind);
    }

    private static int countMethods(List<NciSymbol> symbols) {
        int n = 0;
        if (symbols != null) for (NciSymbol s : symbols) if (isCallable(s)) n++;
        return n;
    }

    private static int countTypes(List<NciSymbol> symbols) {
        int n = 0;
        if (symbols != null) for (NciSymbol s : symbols) if ("type".equals(s.kind)) n++;
        return n;
    }

    private static String readRelative(Path root, String relative) {
        if (root == null || relative == null) return null;
        try {
            Path file = root.resolve(relative).normalize();
            if (!file.startsWith(root) || !Files.isRegularFile(file)) return null;
            byte[] bytes = Files.readAllBytes(file);
            if (bytes.length > NciConstants.MAX_FILE_BYTES) {
                bytes = Arrays.copyOf(bytes, NciConstants.MAX_FILE_BYTES);
            }
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }
}
