package com.noturno.docs;

import com.noturno.docs.model.DocRepo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Testes do armazenamento local (catalogo, slug seguro e remocao de arquivos). */
class DocumentationStoreTest {

    @TempDir
    Path tempDir;

    private DocumentationStore store() {
        return new DocumentationStore(tempDir.resolve("documentation").toString());
    }

    @Test
    void shouldSanitizeSlug() {
        assertEquals("java", DocumentationStore.sanitizeSlug("Java"));
        assertEquals("c", DocumentationStore.sanitizeSlug("C++"));
        assertEquals("my-docs-name", DocumentationStore.sanitizeSlug("My Docs.Name"));
        assertEquals("", DocumentationStore.sanitizeSlug("   "));
    }

    @Test
    void shouldKeepLanguageDirInsideRoot() {
        DocumentationStore s = store();
        Path dir = s.languageDir("../../etc").normalize();
        assertTrue(dir.startsWith(s.root()), "slug sanitizado nunca deve escapar da raiz");
    }

    @Test
    void shouldUpsertAndFindById() {
        DocumentationStore s = store();
        DocRepo r = new DocRepo("user/docs-java", "java", "https://github.com/user/docs-java", "java");
        s.upsert(r);
        assertEquals(1, s.loadCatalog().size());

        r.status = "ok";
        r.fileCount = 4;
        s.upsert(r);
        assertEquals(1, s.loadCatalog().size(), "upsert por id nao deve duplicar");
        assertEquals("ok", s.findById("user/docs-java").status);
    }

    @Test
    void shouldDeleteOnlyTargetLanguageFiles() throws Exception {
        DocumentationStore s = store();
        s.upsert(new DocRepo("user/docs-java", "java", "https://github.com/user/docs-java", "java"));
        s.upsert(new DocRepo("user/docs-py", "python", "https://github.com/user/docs-py", "python"));

        Files.createDirectories(s.languageDir("java"));
        Files.write(s.languageDir("java").resolve("a.md"), "# a".getBytes(StandardCharsets.UTF_8));
        Files.createDirectories(s.languageDir("python"));
        Files.write(s.languageDir("python").resolve("b.md"), "# b".getBytes(StandardCharsets.UTF_8));

        assertTrue(s.remove("user/docs-java", true));
        assertTrue(!Files.exists(s.languageDir("java")), "pasta java deve ser removida");
        assertTrue(Files.exists(s.languageDir("python")), "pasta python deve permanecer");
        assertEquals(1, s.loadCatalog().size());
    }
}
