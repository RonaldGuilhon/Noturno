package com.noturno.ai.tools;

import com.noturno.service.WorkspaceService;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReadFileToolTest {

    private WorkspaceService workspace(String path, String content) throws Exception {
        WorkspaceService ws = mock(WorkspaceService.class);
        when(ws.readFile(path)).thenReturn(content);
        return ws;
    }

    @Test
    void shouldReturnMetadataAndPreserveContent() throws Exception {
        String content = "linha 1\n  linha2 com espacos\nlinha3\n";
        String out = new ReadFileTool(workspace("src/Foo.java", content))
                .execute(args("path", "src/Foo.java"), null);

        assertTrue(out.contains("ARQUIVO: src/Foo.java"), out);
        assertTrue(out.contains("CARACTERES ORIGINAIS: " + content.length()), out);
        assertTrue(out.contains("LINHAS TOTAIS: 3"), out);
        assertTrue(out.contains("CARACTERES DISPONIBILIZADOS: " + content.length()), out);
        assertTrue(out.contains("CONTEUDO COMPLETO: SIM"), out);
        assertTrue(out.contains("TRUNCADO POR LIMITE: NAO"), out);
        assertTrue(out.contains("````\n" + content + "````"), out);
        assertTrue(out.contains("dado do arquivo"), out);
    }

    @Test
    void shouldReportEmptyFile() throws Exception {
        String out = new ReadFileTool(workspace("vazio.txt", ""))
                .execute(args("path", "vazio.txt"), null);

        assertTrue(out.contains("CARACTERES ORIGINAIS: 0"), out);
        assertTrue(out.contains("STATUS: Arquivo vazio."), out);
    }

    @Test
    void shouldTruncateAndReportOmittedChars() throws Exception {
        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < 20001; i++) huge.append('x');
        String out = new ReadFileTool(workspace("Grande.java", huge.toString()))
                .execute(args("path", "Grande.java"), null);

        assertTrue(out.contains("CARACTERES ORIGINAIS: 20001"), out);
        assertTrue(out.contains("CARACTERES DISPONIBILIZADOS: 20000"), out);
        assertTrue(out.contains("CARACTERES OMITIDOS: 1"), out);
        assertTrue(out.contains("CONTEUDO COMPLETO: NAO"), out);
        assertTrue(out.contains("TRUNCADO POR LIMITE: SIM"), out);
        assertTrue(out.contains("[CONTEUDO TRUNCADO]"), out);
    }

    @Test
    void shouldReadLineRangePreservingCrLf() throws Exception {
        String content = "a\r\nb\r\nc";
        Map<String, Object> args = args("path", "src/CrLf.java");
        args.put("start_line", "2");
        args.put("end_line", "2");

        String out = new ReadFileTool(workspace("src/CrLf.java", content)).execute(args, null);

        assertTrue(out.contains("INTERVALO RETORNADO: 2-2 de 3"), out);
        assertTrue(out.contains("LINHAS TOTAIS: 3"), out);
        assertTrue(out.contains("````\nb\r\n````"), out);
        assertFalse(out.contains("````\na\r\n"), out);
        assertTrue(out.contains("[LEITURA PARCIAL]"), out);
    }

    @Test
    void shouldRejectTraversalBeforeAnyWorkspaceAccess() throws Exception {
        WorkspaceService ws = workspace("segredo.txt", "nao ler");
        String out = new ReadFileTool(ws).execute(args("path", "../../segredo.txt"), null);

        assertTrue(out.startsWith("ERRO:"), out);
        assertTrue(out.contains("traversal"), out);
        verify(ws, never()).readFile(anyString());
    }

    @Test
    void shouldHandleNullContent() throws Exception {
        WorkspaceService ws = mock(WorkspaceService.class);
        when(ws.readFile("X.java")).thenReturn(null);

        String out = new ReadFileTool(ws).execute(args("path", "X.java"), null);

        assertTrue(out.contains("nao pode ser lido"), out);
    }

    @Test
    void shouldRejectInvalidRange() throws Exception {
        Map<String, Object> args = args("path", "src/Foo.java");
        args.put("start_line", "10");
        args.put("end_line", "5");

        String out = new ReadFileTool(workspace("src/Foo.java", "abc"))
                .execute(args, null);

        assertTrue(out.contains("'end_line' deve ser maior ou igual"), out);
    }

    private static Map<String, Object> args(String key, String value) {
        Map<String, Object> args = new HashMap<String, Object>();
        args.put(key, value);
        return args;
    }
}
