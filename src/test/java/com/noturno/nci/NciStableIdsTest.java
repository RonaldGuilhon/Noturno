package com.noturno.nci;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NciStableIdsTest {

    @Test
    void shouldGenerateStableSymbolId() {
        String a = NciStableIds.symbolId("src\\Main.java", "method", "Main.run", "void run()");
        String b = NciStableIds.symbolId("src/Main.java", "method", "Main.run", "void run()");
        assertEquals(a, b);
        assertEquals(64, a.length());
        assertTrue(a.matches("[0-9a-f]{64}"));
    }

    @Test
    void shouldChangeIdWhenSignatureChanges() {
        String a = NciStableIds.symbolId("src/Main.java", "method", "Main.run", "void run()");
        String b = NciStableIds.symbolId("src/Main.java", "method", "Main.run", "int run()");
        assertNotEquals(a, b);
    }

    @Test
    void shouldGenerateProjectIdFromRoot() {
        String a = NciStableIds.projectId("C:\\proj");
        String b = NciStableIds.projectId("C:/proj");
        assertEquals(a, b);
    }
}
