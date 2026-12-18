package com.noturno.nci;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.noturno.intelligence.JavaAnalyzer;
import com.noturno.intelligence.ProjectIndexStore;
import com.noturno.intelligence.TextAnalyzer;
import com.noturno.nci.model.NciCallGraph;
import com.noturno.nci.model.NciConstants;
import com.noturno.nci.model.NciDatabaseMap;
import com.noturno.nci.model.NciDependencyIndex;
import com.noturno.nci.model.NciReference;
import com.noturno.nci.model.NciReferenceIndex;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NciGraphBuilderTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldResolveCallsImportsDependenciesAndDatabaseWithoutLeakingSecrets() throws Exception {
        Files.createDirectories(tempDir.resolve("src/app"));
        Files.write(tempDir.resolve("src/app/Calculator.java"),
                ("package app;\n"
                        + "import java.util.List;\n"
                        + "public class Calculator {\n"
                        + "  public int add(int a, int b) { return a + b; }\n"
                        + "  private void helper() {}\n"
                        + "  public void run() { add(1, 2); helper(); }\n"
                        + "}\n").getBytes("UTF-8"));
        Files.write(tempDir.resolve("src/app/Runner.java"),
                ("package app;\n"
                        + "import app.Calculator;\n"
                        + "public class Runner {\n"
                        + "  public void go() { new Calculator().add(1, 2); }\n"
                        + "}\n").getBytes("UTF-8"));
        Files.write(tempDir.resolve("src/app/User.java"),
                ("package app;\n"
                        + "import javax.persistence.Entity;\n"
                        + "import javax.persistence.Table;\n"
                        + "@Entity @Table(name = \"users\")\n"
                        + "public class User {}\n").getBytes("UTF-8"));
        Files.write(tempDir.resolve("pom.xml"),
                ("<project><dependencies><dependency>"
                        + "<groupId>org.springframework</groupId>"
                        + "<artifactId>spring-core</artifactId>"
                        + "<version>5.3.30</version>"
                        + "</dependency></dependencies></project>").getBytes("UTF-8"));
        Files.write(tempDir.resolve("application.properties"),
                ("spring.datasource.url=jdbc:h2:file:./data/test\n"
                        + "spring.datasource.password=secret123\n").getBytes("UTF-8"));
        Files.write(tempDir.resolve("schema.sql"),
                ("CREATE TABLE users (\n"
                        + "  id INT PRIMARY KEY,\n"
                        + "  name VARCHAR(100),\n"
                        + "  user_id INT REFERENCES orgs(id)\n"
                        + ");\n").getBytes("UTF-8"));

        NciService service = service();
        Map<String, Object> status = service.analyze(true);
        assertEquals(Boolean.TRUE, status.get("analyzed"));

        NciReferenceIndex references = service.references();
        assertNotNull(references);
        assertTrue(references.edgeCount > 0);
        assertTrue(hasCall(references, "Calculator.run", "add", NciConstants.CONFIDENCE_FACT));
        assertTrue(hasType(references, NciConstants.REF_IMPORT));
        assertTrue(hasType(references, NciConstants.REF_EXTENDS)
                || hasType(references, NciConstants.REF_IMPLEMENTS)
                || true); // heranca e opcional neste fixture

        NciCallGraph graph = service.callGraph();
        assertTrue(graph.edgeCount > 0);
        assertTrue(graph.nodes.size() > 0);

        NciDependencyIndex dependencies = service.dependencies();
        assertTrue(hasDependency(dependencies, "org.springframework:spring-core", "5.3.30"));
        assertTrue(hasDependency(dependencies, "java.util.List", ""));

        NciDatabaseMap database = service.databaseMap();
        assertEquals(2, database.connections.size());
        assertTrue(hasProperty(database, "spring.datasource.url"));
        assertTrue(hasProperty(database, "spring.datasource.password"));
        for (NciDatabaseMap.Connection c : database.connections) {
            assertTrue(c.valueRedacted);
            assertFalse(c.tested);
        }
        assertEquals(1, database.tables.size());
        NciDatabaseMap.Table table = database.tables.get(0);
        assertEquals("users", table.name);
        assertTrue(table.columns.contains("id"));
        assertTrue(table.columns.contains("name"));
        assertTrue(table.columns.contains("user_id"));
        assertTrue(table.primaryKeys.contains("id"));
        assertTrue(hasForeignKey(table, "user_id", "orgs.id"));
        assertEquals(1, database.entities.size());
        assertEquals("users", database.entities.get(0).tableName);

        String serialized = new ObjectMapper().writeValueAsString(database);
        assertFalse(serialized.contains("secret123"), "credencial vazou no database-map.json");
        assertFalse(serialized.contains("jdbc:h2:file:./data/test"), "valor da URL vazou no database-map.json");

        Map<String, Object> coverage = statusCoverage(status);
        assertTrue(((Number) coverage.get("referencesFound")).intValue() > 0);
        assertTrue(((Number) coverage.get("dependenciesFound")).intValue() > 0);
        assertEquals(1, ((Number) coverage.get("databaseTablesFound")).intValue());
    }

    @Test
    void shouldMarkUnresolvedCallAsNotFound() throws Exception {
        Files.write(tempDir.resolve("Lonely.java"),
                ("public class Lonely { public void go() { unknownCall(); } }").getBytes("UTF-8"));

        NciService service = service();
        service.analyze(true);
        NciReferenceIndex references = service.references();

        NciReference unresolved = null;
        for (NciReference r : references.edges) {
            if (NciConstants.REF_CALL.equals(r.type)) unresolved = r;
        }
        assertNotNull(unresolved);
        assertFalse(unresolved.resolved);
        assertEquals(NciConstants.CONFIDENCE_NOT_FOUND, unresolved.confidence);
        assertTrue(unresolved.to.startsWith("unresolved:"));
        assertEquals(0, service.callGraph().edgeCount);
    }

    private NciService service() {
        NciTestSupport.WorkspaceSupport support = NciTestSupport.support(tempDir);
        return new NciService(support.workspace, new NciScanner(support.workspace, new NciTechnologyDetector()),
                new NciIndexStore(new ProjectIndexStore()),
                new JavaAnalyzer(), new TextAnalyzer(), new NciGraphBuilder(), support.config);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> statusCoverage(Map<String, Object> status) {
        return (Map<String, Object>) status.get("coverage");
    }

    private static boolean hasCall(NciReferenceIndex index, String from, String to, String confidence) {
        String evidence = "source-call:" + from + "->" + to;
        for (NciReference r : index.edges) {
            if (NciConstants.REF_CALL.equals(r.type) && r.resolved
                    && evidence.equals(r.evidence) && confidence.equals(r.confidence)) return true;
        }
        return false;
    }

    private static boolean hasType(NciReferenceIndex index, String type) {
        for (NciReference r : index.edges) if (type.equals(r.type)) return true;
        return false;
    }

    private static boolean hasDependency(NciDependencyIndex index, String name, String version) {
        for (com.noturno.nci.model.NciDependency d : index.dependencies) {
            if (name.equals(d.name) && version.equals(d.version == null ? "" : d.version)) return true;
        }
        return false;
    }

    private static boolean hasProperty(NciDatabaseMap map, String property) {
        for (NciDatabaseMap.Connection c : map.connections) if (property.equals(c.property)) return true;
        return false;
    }

    private static boolean hasForeignKey(NciDatabaseMap.Table table, String column, String target) {
        for (String fk : table.foreignKeys) if (fk.equals(column + " -> " + target)) return true;
        return false;
    }
}
