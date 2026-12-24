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
    void shouldSearchTwoLetterKeywords() throws Exception {
        DocumentationStore store = newStore();
        writeMd(store.languageDir("java"), "palavras.md",
                "# Palavras-chave\n\n"
                        + "## if\n\nExecuta um bloco quando a condicao e verdadeira.\n\n"
                        + "## do\n\nExecuta o corpo ao menos uma vez.\n");

        DocumentationIndex index = new DocumentationIndex(store);
        index.rebuild(Arrays.asList(javaRepo()));

        List<DocChunk> ifChunks = index.search("if", "java", 5);
        assertFalse(ifChunks.isEmpty(), "if deve ser pesquisavel");
        assertEquals("if", ifChunks.get(0).heading);

        List<DocChunk> doChunks = index.search("do", "java", 5);
        assertFalse(doChunks.isEmpty(), "do deve ser pesquisavel");
        assertEquals("do", doChunks.get(0).heading);
    }

    @Test
    void shouldMatchLanguageVariantsWithoutMixingLanguages() throws Exception {
        DocumentationStore store = newStore();
        writeMd(store.languageDir("java-8"), "java.md",
                "# Java 8\n\n## HashMap\n\nHashMap da documentacao Java 8.\n");
        writeMd(store.languageDir("javascript"), "js.md",
                "# JavaScript\n\n## Map\n\nMap nativo do JavaScript.\n");

        DocumentationIndex index = new DocumentationIndex(store);
        index.rebuild(Arrays.asList(
                new DocRepo("user/docs-java8", "java-8", "https://github.com/user/docs-java8", "java-8"),
                new DocRepo("user/docs-js", "javascript", "https://github.com/user/docs-js", "javascript")));

        // O editor de arquivos .java consulta "java": deve achar a documentacao de "java-8".
        List<DocChunk> java = index.search("HashMap", "java", 5);
        assertFalse(java.isEmpty(), "java deve encontrar a documentacao de java-8");
        assertTrue(java.get(0).lang.startsWith("java-8"));
        assertTrue(index.vocabulary("java").contains("hashmap"));

        // "java" nao pode vazar para "javascript" (separador obrigatorio).
        assertTrue(index.search("nativo", "java", 5).isEmpty(), "java nao deve trazer javascript");
        assertFalse(index.search("nativo", "javascript", 5).isEmpty());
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

    @Test
    void shouldActivateSourcesByProjectTopics() throws Exception {
        DocumentationStore store = newStore();
        writeMd(store.languageDir("java"), "java.md",
                "# Java\n\n## HashMap\n\nHashMap da linguagem Java.\n");
        writeMd(store.languageDir("hibernate"), "hibernate.md",
                "# Hibernate\n\n## Session\n\nSession do Hibernate para persistencia.\n");
        writeMd(store.languageDir("seguranca"), "seguranca.md",
                "# Seguranca\n\n## Session\n\nSession de autenticacao segura.\n");

        DocRepo java = new DocRepo("user/java", "java", "https://github.com/user/java", "java");
        DocRepo hibernate = new DocRepo("user/hibernate", "Guia Hibernate",
                "https://github.com/user/hibernate", "hibernate");
        hibernate.title = "Guia Hibernate";
        hibernate.category = "framework";
        hibernate.topics = DocRepo.parseTopics("hibernate,jpa");
        DocRepo security = new DocRepo("user/seguranca", "Seguranca",
                "https://github.com/user/seguranca", "seguranca");
        security.category = "seguranca";
        security.topics = DocRepo.parseTopics("geral");

        DocumentationIndex index = new DocumentationIndex(store);
        index.rebuild(Arrays.asList(java, hibernate, security));

        List<DocChunk> withoutCtx = index.search("Session", "java", 5);
        assertEquals("seguranca", withoutCtx.get(0).lang,
                "sem contexto do projeto, apenas a fonte geral entra (com peso menor)");
        List<DocChunk> found = index.search("Session", "java", Arrays.asList("hibernate"), 5);
        assertFalse(found.isEmpty(), "topico do projeto ativa o Guia Hibernate em arquivos .java");
        assertEquals("hibernate", found.get(0).lang,
                "fonte do projeto deve ter prioridade sobre a fonte geral");
        assertTrue(index.vocabulary("java", Arrays.asList("hibernate")).contains("session"));
    }
}
