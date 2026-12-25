package com.noturno.docs;

import com.noturno.docs.model.DocRepo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Testes da fachada: catalogo, metadados explicitos, contexto do projeto e remocao isolada. */
class DocumentationServiceTest {

    @TempDir
    Path tempDir;

    private static class Fixture {
        final DocumentationStore store;
        final DocumentationIndex index;
        final DocumentationService service;
        Fixture(DocumentationStore store) {
            this.store = store;
            this.index = new DocumentationIndex(store);
            this.service = new DocumentationService(store, new GitHubSyncService(store), index);
        }
    }

    private Fixture fixture() {
        return new Fixture(new DocumentationStore(tempDir.resolve("documentation").toString()));
    }

    private void writeMd(Path dir, String name, String content) throws Exception {
        Files.createDirectories(dir);
        Files.write(dir.resolve(name), content.getBytes(StandardCharsets.UTF_8));
    }

    private DocRepo in(String name, String url) {
        DocRepo r = new DocRepo();
        r.name = name;
        r.url = url;
        return r;
    }

    private DocRepo source(String title, String url, String language, String category,
                           String topics, String version) {
        DocRepo r = new DocRepo();
        r.title = title;
        r.name = title;
        r.url = url;
        r.language = language;
        r.category = category;
        r.topics = DocRepo.parseTopics(topics);
        r.version = version;
        return r;
    }

    @Test
    void listReposBackfillsIconForLegacyCatalog() {
        Fixture f = fixture();
        DocRepo legacy = new DocRepo();
        legacy.id = "user/documentacao-java-8";
        legacy.title = "Documentacao Java 8";
        legacy.name = legacy.title;
        legacy.url = "https://github.com/user/documentacao-java-8";
        legacy.language = "java-8";
        legacy.category = "linguagem";
        f.store.saveCatalog(new ArrayList<DocRepo>(Arrays.asList(legacy)));
        List<DocRepo> repos = f.service.listRepos();
        assertEquals("java", find(repos, "user/documentacao-java-8").icon);
    }

    @Test
    void shouldAssignIconAutomaticallyOnImportAndAllowExplicitOverride() {
        Fixture f = fixture();
        DocRepo first = source("Documentacao Java 8", "https://github.com/user/documentacao-java-8",
                "java-8", "linguagem", "java", "8");
        DocRepo second = source("Spring Boot Docs", "https://github.com/spring-projects/spring-boot-docs",
                "springboot", "framework", "spring boot", "3");
        f.service.saveRepos(Arrays.asList(first, second));

        List<DocRepo> repos = f.service.listRepos();
        assertEquals("java", find(repos, "user/documentacao-java-8").icon);
        assertEquals("springboot", find(repos, "spring-projects/spring-boot-docs").icon);

        // Edicao com icone explicito prevalece; edicao sem icone re-resolve pelos metadados.
        DocRepo override = new DocRepo();
        override.url = first.url;
        override.icon = "python";
        DocRepo editedTopics = new DocRepo();
        editedTopics.url = second.url;
        editedTopics.language = "postgresql";
        editedTopics.category = "servidor";
        editedTopics.topics = DocRepo.parseTopics("postgresql");
        f.service.saveRepos(Arrays.asList(override, editedTopics));

        repos = f.service.listRepos();
        assertEquals("python", find(repos, "user/documentacao-java-8").icon);
        assertEquals("postgresql", find(repos, "spring-projects/spring-boot-docs").icon);
    }

    private static DocRepo find(List<DocRepo> repos, String id) {
        for (DocRepo r : repos) if (id.equals(r.id)) return r;
        throw new AssertionError("Nao encontrado: " + id);
    }

    @Test
    void shouldPersistExplicitMetadataWithoutDerivingScopeFromTitle() {
        Fixture f = fixture();
        List<DocRepo> incoming = new ArrayList<DocRepo>();
        incoming.add(source("Documentacao Java 8", "https://github.com/user/java-8",
                "java-8", "linguagem", "java", "8"));
        incoming.add(in("python", "https://github.com/user/docs-py"));

        f.service.saveRepos(incoming);

        List<DocRepo> repos = f.service.listRepos();
        assertEquals(2, repos.size());
        DocRepo java = null;
        for (DocRepo r : repos) if ("user/java-8".equals(r.id)) java = r;
        assertNotNull(java);
        assertEquals("Documentacao Java 8", java.displayTitle());
        assertEquals("java-8", java.language);
        assertEquals("linguagem", java.category);
        assertEquals(Arrays.asList("java"), java.topics);
        assertEquals("8", java.version);
        assertEquals("user__java-8", java.scopeKey(), "pasta/indice e isolada por id");

        DocRepo python = null;
        for (DocRepo r : repos) if ("user/docs-py".equals(r.id)) python = r;
        assertNotNull(python);
        assertEquals("python", python.language, "titulo nao deve definir o escopo tecnico");

        Fixture again = new Fixture(new DocumentationStore(tempDir.resolve("documentation").toString()));
        assertEquals(2, again.service.listRepos().size());
    }

    @Test
    void shouldIgnoreInvalidAndBlankUrlsOnSave() {
        Fixture f = fixture();
        List<DocRepo> incoming = new ArrayList<DocRepo>();
        incoming.add(in("", ""));
        incoming.add(in("java", "https://gitlab.com/user/docs-java"));
        incoming.add(in("python", "https://github.com/user/docs-py"));

        f.service.saveRepos(incoming);

        assertEquals(1, f.service.listRepos().size(), "urls invalidas/vazias devem ser descartadas");
    }

    @Test
    void shouldIsolateTwoSourcesSharingTheSameScope() throws Exception {
        Fixture f = fixture();
        List<DocRepo> incoming = Arrays.asList(
                source("Documentacao Java 8", "https://github.com/user/java-8", "java-8", "linguagem", "java", "8"),
                source("Guia Hibernate", "https://github.com/user/hibernate-guide", "java-8", "framework", "java,hibernate", "5"));
        List<DocRepo> saved = f.service.saveRepos(incoming);
        assertNotEquals(saved.get(0).scopeKey(), saved.get(1).scopeKey(),
                "fontes com o mesmo escopo nao podem compartilhar pasta/indice");

        writeMd(f.store.repoDir(saved.get(0)), "java.md", "# Java\n\nHashMap permite chaves nulas.\n");
        writeMd(f.store.repoDir(saved.get(1)), "hibernate.md", "# Hibernate\n\nSession faz persistencia.\n");
        f.service.rebuildIndex();

        assertTrue(f.service.search("HashMap", "java", 5).size() >= 1);
        assertTrue(f.service.search("Session", "java", 5).size() >= 1);

        assertTrue(f.service.remove("user/java-8", true));
        assertEquals(1, f.service.listRepos().size());
        assertFalse(Files.exists(f.store.repoDir(saved.get(0))), "apaga somente a pasta da fonte removida");
        assertTrue(Files.exists(f.store.repoDir(saved.get(1))));
        assertTrue(f.service.search("Session", "java", 5).size() >= 1);
    }

    @Test
    void shouldBuildContextBlockForMatchingLanguage() throws Exception {
        Fixture f = fixture();
        List<DocRepo> saved = f.service.saveRepos(Arrays.asList(
                in("java", "https://github.com/user/docs-java")));
        writeMd(f.store.repoDir(saved.get(0)), "hashmap.md",
                "# HashMap\n\nHashMap permite chaves nulas e uma de Map.\n");
        f.service.rebuildIndex();

        String ctx = f.service.buildContextBlock("/proj/src/Foo.java", "HashMap");
        assertTrue(ctx.contains("DOCUMENTACAO DE REFERENCIA"));
        assertTrue(ctx.contains("HashMap"));

        assertEquals("", f.service.buildContextBlock("/proj/src/Foo.kt", "HashMap").trim());
    }

    @Test
    void shouldActivateFrameworkDocsFromProjectMarkers() throws Exception {
        Fixture f = fixture();
        Path project = tempDir.resolve("meu-projeto");
        Files.createDirectories(project);
        Files.write(project.resolve("pom.xml"),
                ("<project><dependencies><dependency><artifactId>hibernate-core</artifactId></dependency></dependencies></project>")
                        .getBytes(StandardCharsets.UTF_8));

        List<String> tags = f.service.projectContextTags(project.toString());
        assertTrue(tags.contains("maven"));
        assertTrue(tags.contains("java"));
        assertTrue(tags.contains("hibernate"));

        List<DocRepo> saved = f.service.saveRepos(Arrays.asList(
                source("Guia Hibernate", "https://github.com/user/hibernate-guide",
                        "hibernate", "framework", "hibernate,jpa", "5")));
        writeMd(f.store.repoDir(saved.get(0)), "session.md",
                "# Session\n\nSession representa uma unidade de trabalho do Hibernate.\n");
        f.service.rebuildIndex();

        String ctx = f.service.buildContextBlock(project.toString(), "/proj/src/Foo.java", "Session");
        assertTrue(ctx.contains("Session"), "doc de framework detectado no projeto deve entrar no contexto");
    }

    @Test
    void shouldRemoveOneRepoWithoutAffectingOthers() throws Exception {
        Fixture f = fixture();
        List<DocRepo> saved = f.service.saveRepos(Arrays.asList(
                in("java", "https://github.com/user/docs-java"),
                in("python", "https://github.com/user/docs-py")));
        writeMd(f.store.repoDir(saved.get(0)), "java.md", "# Java\n\nHashMap.\n");
        writeMd(f.store.repoDir(saved.get(1)), "python.md", "# Python\n\nDict.\n");
        f.service.rebuildIndex();

        boolean ok = f.service.remove("user/docs-java", true);
        assertTrue(ok);

        List<DocRepo> repos = f.service.listRepos();
        assertEquals(1, repos.size());
        assertEquals("user/docs-py", repos.get(0).id);
        assertFalse(Files.exists(f.store.repoDir(saved.get(0))), "arquivos da doc removida devem sair");
        assertTrue(Files.exists(f.store.repoDir(saved.get(1))), "demais docs devem permanecer");
        assertFalse(f.index.hasLanguage(saved.get(0).scopeKey()));
        assertTrue(f.index.hasLanguage(saved.get(1).scopeKey()));
    }

    @Test
    void shouldMapLanguageFromPath() {
        assertEquals("java", DocumentationService.languageForPath("/proj/Foo.java"));
        assertEquals("python", DocumentationService.languageForPath("/proj/foo.py"));
        assertEquals("javascript", DocumentationService.languageForPath("/proj/app.js"));
        assertEquals("maven", DocumentationService.languageForPath("/proj/pom.xml"));
        assertEquals("gradle", DocumentationService.languageForPath("/proj/build.gradle"));
        assertEquals("docker", DocumentationService.languageForPath("/proj/Dockerfile"));
        assertEquals("", DocumentationService.languageForPath("/proj/README"));
    }

    @Test
    void shouldReportStatusCounts() {
        Fixture f = fixture();
        f.service.saveRepos(Arrays.asList(in("java", "https://github.com/user/docs-java")));

        Map<String, Object> status = f.service.status();
        assertEquals(1, status.get("total"));
        assertEquals(1, status.get("never"));
        assertNotNull(status.get("root"));
    }
}
