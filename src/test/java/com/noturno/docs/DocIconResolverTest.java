package com.noturno.docs;

import com.noturno.docs.model.DocRepo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Resolucao automatica do icone da fonte de documentacao na importacao. */
class DocIconResolverTest {

    private static DocRepo repo(String id, String title, String url, String language,
                                String category, String topics) {
        DocRepo r = new DocRepo();
        r.id = id;
        r.title = title;
        r.name = title;
        r.url = url;
        r.language = language;
        r.category = category;
        r.topics = DocRepo.parseTopics(topics);
        return r;
    }

    @Test
    void detectsFromTopicsLanguageAndRepoName() {
        assertEquals("java", DocIconResolver.detect("",
                repo("user/documentacao-java-8", "Documentacao Java 8",
                        "https://github.com/user/documentacao-java-8", "documentacaojava8", "linguagem", "java")));
        assertEquals("springboot", DocIconResolver.detect("",
                repo("spring-projects/spring-boot-docs", "Spring Boot Docs",
                        "https://github.com/spring-projects/spring-boot-docs", "springbootdocs", "framework", "spring boot")));
        assertEquals("postgresql", DocIconResolver.detect("",
                repo("org/postgres-docs", "PostgreSQL",
                        "https://github.com/org/postgres-docs", "postgresdocs", "servidor", "postgresql")));
        assertEquals("angular", DocIconResolver.detect("",
                repo("angular/angular", "Angular", "https://github.com/angular/angular",
                        "angular", "framework", "angular")));
        assertEquals("docker", DocIconResolver.detect("",
                repo("org/docker-guides", "Docker Guides", "https://github.com/org/docker-guides",
                        "dockerguides", "ferramenta", "docker")));
        assertEquals("postgresql", DocIconResolver.detect("",
                repo("org/sistema-vendas", "Sistema de Vendas", "https://github.com/org/sistema-vendas",
                        "sistemavendas", "ferramenta", "sql")));
    }

    @Test
    void fallsBackToCategoryAndHonorsExplicitIcon() {
        assertEquals("tool", DocIconResolver.detect("",
                repo("org/ferramentas-internas", "Ferramentas Internas",
                        "https://github.com/org/ferramentas-internas", "ferramentasinternas", "ferramenta", "")));
        assertEquals("docs", DocIconResolver.detect("",
                repo("org/misc", "Misc", "https://github.com/org/misc", "misc", "geral", "")));
        assertEquals("python", DocIconResolver.detect(" Python ",
                repo("org/docs-java", "Java Docs", "https://github.com/org/docs-java", "java", "linguagem", "java")));
        assertEquals("java", DocIconResolver.canonical("JDK"));
        assertEquals("", DocIconResolver.canonical("nao-existe"));
    }
}
