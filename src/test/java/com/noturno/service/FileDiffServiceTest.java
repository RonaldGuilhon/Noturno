package com.noturno.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileDiffServiceTest {

    private final FileDiffService service = new FileDiffService();

    @Test
    void shouldReturnEmptyWhenNothingChanged() {
        FileDiffService.DiffResult r = service.unifiedDiff("a\nb\nc", "a\nb\nc", "X.java");
        assertTrue(r.isEmpty());
        assertEquals("", r.text);
    }

    @Test
    void shouldProduceUnifiedDiffWithAccurateCounts() {
        FileDiffService.DiffResult r = service.unifiedDiff("a\nb\nc", "a\nB\nc\nd", "X.java");

        assertEquals(2, r.additions);
        assertEquals(1, r.deletions);
        assertTrue(r.text.startsWith("--- a/X.java"));
        assertTrue(r.text.contains("+++ b/X.java"));
        assertTrue(r.text.contains("-b"));
        assertTrue(r.text.contains("+B"));
        assertTrue(r.text.contains("+d"));
    }

    @Test
    void shouldHandleNewEmptyFile() {
        FileDiffService.DiffResult r = service.unifiedDiff("", "x\ny", "Novo.java");

        assertEquals(2, r.additions);
        assertEquals(0, r.deletions);
        assertTrue(r.text.contains("+x"));
    }

    @Test
    void shouldFallbackForHugeFilesWithoutError() {
        StringBuilder a = new StringBuilder();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 3000; i++) {
            a.append("linha ").append(i).append('\n');
            b.append("outra ").append(i).append('\n');
        }
        FileDiffService.DiffResult r = service.unifiedDiff(a.toString(), b.toString(), "Grande.java");
        // 3000 linhas diferentes + a linha vazia final em comum (sufixo preservado).
        assertEquals(3000, r.additions);
        assertEquals(3000, r.deletions);
    }
}
