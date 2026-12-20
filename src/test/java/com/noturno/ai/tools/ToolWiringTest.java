package com.noturno.ai.tools;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/** Garante que as ferramentas da Fase 2 sao registradas pelo Spring e expostas ao modelo. */
@SpringBootTest
class ToolWiringTest {

    @Autowired
    private ToolRegistry registry;

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("workspace.root", () -> tempDir.toString());
        registry.add("workspace.trash", () -> tempDir.resolve(".trash").toString());
        registry.add("ide.llm.api.key", () -> "test-key");
    }

    @Test
    void deveRegistrarAsFerramentasDaFaseDois() {
        assertNotNull(registry.get("executar_comando"));
        assertNotNull(registry.get("rodar_testes"));
        assertNotNull(registry.get("compilar_maven"));
        assertNotNull(registry.get("encontrar_simbolo"));
        assertNotNull(registry.get("git"));
        // Aliases de git apontam para a mesma ferramenta.
        assertSame(registry.get("git"), registry.get("git_status"));
        assertSame(registry.get("git"), registry.get("git_diff"));
    }
}
