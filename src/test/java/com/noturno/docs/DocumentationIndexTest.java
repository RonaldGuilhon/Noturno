package com.noturno.docs;

import com.noturno.docs.model.DocChunk;
import com.noturno.docs.model.DocRepo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Testes de indexacao, busca e autocomplete por prefixo sobre os arquivos Markdown. */
class DocumentationIndexTest {

    @TempDir
    Path tempDir;

    private DocumentationStore newStore() {
        return new DocumentationStore(tempDir.resolve("documentation").toString());
    }

    private void writeMd(Path dir, String name, String content) throws Exception {
        Files.createDirectories(dir);
        Files.write(dir.resolve(name), content.getBytes(StandardCharsets.UTF_8));
    }

    private DocRepo javaRepo() {
        return new DocRepo("user/docs-java", "java", "https://github.com/user/docs-java", "java");
    }

    @Test
    void shouldIndexChunksByHeadingsAndSearch() throws Exception {
        DocumentationStore store = newStore();
        Path javaDir = store.languageDir("java");
        writeMd(javaDir, "collections.md",
                "# Colecoes\n\n"
                        + "VisaO geral das colecoes da linguagem.\n\n"
                        + "## HashMap\n\n"
                        + "HashMap e uma implementacao de Map que permite chaves nulas.\n\n"
                        + "## ArrayList\n\n"
                        + "ArrayList e uma lista redimensionavel baseada em array.\n");

        DocumentationIndex index = new DocumentationIndex(store);
        index.rebuild(Arrays.asList(javaRepo()));

        List<DocChunk> found = index.search("HashMap", "java", 5);
        assertFalse(found.isEmpty(), "deve encontrar o trecho sobre HashMap");
        assertEquals("HashMap", found.get(0).heading);
        assertTrue(found.get(0).file.contains("collections.md"));

        // Busca sem linguagem usa todas as linguagens indexadas.
        assertFalse(index.search("ArrayList", null, 5).isEmpty());
    }

    @Test
    void shouldReturnSuggestionByPrefix() throws Exception {
        DocumentationStore store = newStore();
        Path javaDir = store.languageDir("java");
        writeMd(javaDir, "collections.md",
                "# Colecoes\n\n## HashMap\n\nUse `HashMap` para mapear chaves.\n\n"
                        + "## HashSet\n\nUse `HashSet` para conjuntos.\n");

        DocumentationIndex index = new DocumentationIndex(store);
        index.rebuild(Arrays.asList(javaRepo()));

        List<String> items = index.complete("Hash", "java", 10);
        assertTrue(items.contains("HashMap"), "deve sugerir HashMap");
        assertTrue(items.contains("HashSet"), "deve sugerir HashSet");

        // Prefixo curto demais nao retorna sugestoes.
        assertTrue(index.complete("H", "java", 10).isEmpty());
    }

    @Test
    void shouldIsolateLanguagesAndRespectUnknownLanguage() throws Exception {
        DocumentationStore store = newStore();
        writeMd(store.languageDir("java"), "java.md", "# Java\n\nClasse HashMap do Java.\n");
        writeMd(store.languageDir("python"), "python.md", "# Python\n\nDicionarios em Python.\n");

        DocumentationIndex index = new DocumentationIndex(store);
        List<DocRepo> repos = new ArrayList<DocRepo>();
        repos.add(javaRepo());
        repos.add(new DocRepo("user/docs-py", "python", "https://github.com/user/docs-py", "python"));
        index.rebuild(repos);

        assertFalse(index.search("HashMap", "java", 3).isEmpty());
        assertTrue(index.search("HashMap", "python", 3).isEmpty(), "nao deve misturar linguagens");
        assertTrue(index.search("HashMap", "kotlin", 3).isEmpty(), "linguagem sem indice retorna vazio");
    }

    @Test
    void shouldRemoveLanguageFromIndex() throws Exception {
        DocumentationStore store = newStore();
        writeMd(store.languageDir("java"), "java.md", "# Java\n\nHashMap.\n");

        DocumentationIndex index = new DocumentationIndex(store);
        index.rebuild(Arrays.asList(javaRepo()));
        assertTrue(index.hasLanguage("java"));

        index.removeLanguage("java");
        assertFalse(index.hasLanguage("java"));
        assertTrue(index.search("HashMap", "java", 3).isEmpty());
    }
}
