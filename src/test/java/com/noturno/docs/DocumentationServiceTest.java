package com.noturno.docs;

import com.noturno.docs.model.DocRepo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Testes da fachada: persistencia do catalogo, contexto para a IA e remocao isolada. */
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

    @Test
    void shouldPersistReposAndDeriveLanguage() {
        Fixture f = fixture();
        List<DocRepo> incoming = new ArrayList<DocRepo>();
        incoming.add(in("java", "https://github.com/user/docs-java"));
        incoming.add(in("python", "https://github.com/user/docs-py"));

        f.service.saveRepos(incoming);

        List<DocRepo> repos = f.service.listRepos();
        assertEquals(2, repos.size());
        DocRepo java = null;
        for (DocRepo r : repos) if ("java".equals(r.language)) java = r;
        assertNotNull(java, "linguagem java deve ser derivada do nome informado");
        assertEquals("user/docs-java", java.id);
        assertEquals("https://github.com/user/docs-java", java.url);

        // O catalogo persiste entre instancias (mesmo diretorio).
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
    void shouldBuildContextBlockForMatchingLanguage() throws Exception {
        Fixture f = fixture();
        List<DocRepo> incoming = new ArrayList<DocRepo>();
        incoming.add(in("java", "https://github.com/user/docs-java"));
        f.service.saveRepos(incoming);
        writeMd(f.store.languageDir("java"), "hashmap.md",
                "# HashMap\n\nHashMap permite chaves nulas e uma de Map.\n");
        f.service.rebuildIndex();

        String ctx = f.service.buildContextBlock("/proj/src/Foo.java", "HashMap");
        assertTrue(ctx.contains("DOCUMENTACAO DE REFERENCIA"));
        assertTrue(ctx.contains("HashMap"));

        // Linguagem sem documentacao: sem fallback indevido.
        assertEquals("", f.service.buildContextBlock("/proj/src/Foo.kt", "HashMap").trim());
    }

    @Test
    void shouldRemoveOneRepoWithoutAffectingOthers() throws Exception {
        Fixture f = fixture();
        List<DocRepo> incoming = new ArrayList<DocRepo>();
        incoming.add(in("java", "https://github.com/user/docs-java"));
        incoming.add(in("python", "https://github.com/user/docs-py"));
        f.service.saveRepos(incoming);
        writeMd(f.store.languageDir("java"), "java.md", "# Java\n\nHashMap.\n");
        writeMd(f.store.languageDir("python"), "python.md", "# Python\n\nDict.\n");
        f.service.rebuildIndex();

        boolean ok = f.service.remove("user/docs-java", true);
        assertTrue(ok);

        List<DocRepo> repos = f.service.listRepos();
        assertEquals(1, repos.size());
        assertEquals("user/docs-py", repos.get(0).id);
        assertFalse(Files.exists(f.store.languageDir("java")), "arquivos da doc removida devem sair");
        assertTrue(Files.exists(f.store.languageDir("python")), "demais docs devem permanecer");
        assertFalse(f.index.hasLanguage("java"));
        assertTrue(f.index.hasLanguage("python"));
    }

    @Test
    void shouldMapLanguageFromPath() {
        assertEquals("java", DocumentationService.languageForPath("/proj/Foo.java"));
        assertEquals("python", DocumentationService.languageForPath("/proj/foo.py"));
        assertEquals("javascript", DocumentationService.languageForPath("/proj/app.js"));
        assertEquals("", DocumentationService.languageForPath("/proj/README"));
    }

    @Test
    void shouldReportStatusCounts() {
        Fixture f = fixture();
        List<DocRepo> incoming = new ArrayList<DocRepo>();
        incoming.add(in("java", "https://github.com/user/docs-java"));
        f.service.saveRepos(incoming);

        Map<String, Object> status = f.service.status();
        assertEquals(1, status.get("total"));
        assertEquals(1, status.get("never"));
        assertNotNull(status.get("root"));
    }
}
