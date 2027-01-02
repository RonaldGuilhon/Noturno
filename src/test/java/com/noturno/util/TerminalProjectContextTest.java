package com.noturno.util;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

class TerminalProjectContextTest {

    @Test
    void detectaMavenJava() {
        TerminalProjectContext ctx = TerminalProjectContext.detect(Arrays.asList("pom.xml", "src/main/java/App.java", "README.md"));
        assertTrue(ctx.getLabels().contains("Maven"));
        assertTrue(ctx.getLabels().contains("Java"));
        assertTrue(ctx.getTags().contains("maven"));
        assertTrue(ctx.getTags().contains("java"));
        assertEquals("java", ctx.getLang());
        assertTrue(ctx.getQuickActions().contains("mvn test"));
        assertTrue(ctx.getQuickActions().contains("mvn -DskipTests clean install"));
        assertTrue(ctx.getQuickActions().contains("git status"));
    }

    @Test
    void detectaNodeQuandoPackageJson() {
        TerminalProjectContext ctx = TerminalProjectContext.detect(Collections.singletonList("package.json"));
        assertTrue(ctx.getLabels().contains("Node.js"));
        assertTrue(ctx.getTags().contains("node"));
        assertTrue(ctx.getQuickActions().contains("npm test"));
        assertTrue(ctx.getQuickActions().contains("npm run build"));
    }

    @Test
    void misturaMavenENodeSemDuplicar() {
        TerminalProjectContext ctx = TerminalProjectContext.detect(Arrays.asList("pom.xml", "package.json"));
        assertTrue(ctx.getTags().contains("maven"));
        assertTrue(ctx.getTags().contains("node"));
        int gitStatus = 0;
        for (String a : ctx.getQuickActions()) { if ("git status".equals(a)) gitStatus++; }
        assertEquals(1, gitStatus);
        assertTrue(ctx.getQuickActions().contains("mvn test"));
        assertTrue(ctx.getQuickActions().contains("npm test"));
    }

    @Test
    void vazioRetornaAcoesBase() {
        TerminalProjectContext ctx = TerminalProjectContext.detect(Collections.<String>emptyList());
        assertTrue(ctx.getLabels().isEmpty());
        assertTrue(ctx.getTags().isEmpty());
        assertEquals("", ctx.getLang());
        assertTrue(ctx.getQuickActions().contains("git status"));
        assertTrue(ctx.getQuickActions().contains("dir"));
    }
}
