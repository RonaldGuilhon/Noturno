package com.noturno.intelligence;

import com.noturno.intelligence.model.CodeSymbol;
import com.noturno.intelligence.model.FileAnalysis;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class JavaAnalyzerTest {

    private final JavaAnalyzer analyzer = new JavaAnalyzer();

    @Test
    void shouldExtractClassMethodAndCalls() {
        String code = "public class Calculator {\n"
                + "    public int add(int a, int b) { return a + b; }\n"
                + "    public void run() {\n"
                + "        System.out.println(add(1, 2));\n"
                + "    }\n"
                + "}\n";
        FileAnalysis fa = analyzer.analyze("Calculator.java", code, "hash1");

        assertNull(fa.error);

        // classe + dois m?todos (add, run)
        assertEquals(3, fa.symbols.size());

        boolean hasClass = false;
        boolean hasAdd = false;
        boolean hasRun = false;
        for (CodeSymbol s : fa.symbols) {
            if ("type".equals(s.kind) && "Calculator".equals(s.name)) hasClass = true;
            if ("method".equals(s.kind) && "add".equals(s.name)) hasAdd = true;
            if ("method".equals(s.kind) && "run".equals(s.name)) hasRun = true;
        }
        assertTrue(hasClass);
        assertTrue(hasAdd);
        assertTrue(hasRun);
    }

    @Test
    void shouldExtractImports() {
        String code = "import java.util.List;\npublic class A {}\n";
        FileAnalysis fa = analyzer.analyze("A.java", code, "h");
        assertEquals(1, fa.imports.size());
        assertEquals("java.util.List", fa.imports.iterator().next());
    }

    @Test
    void shouldHandleInvalidJavaGracefully() {
        String code = "this is not java !!!";
        FileAnalysis fa = analyzer.analyze("bad.java", code, "h");
        assertNotNull(fa);
        // não deve lançar exceção; pode ou não detectar erro de parse
        assertTrue(fa.error == null || fa.error.contains("1"));
    }
}
