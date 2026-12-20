package com.noturno.ai.tools;

import com.noturno.model.ExecRequest;
import com.noturno.service.CommandService;
import com.noturno.service.WorkspaceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Testes das ferramentas Git, build e resultado de testes (Fase 4). */
class GitAndBuildToolsTest {

    private final CommandService commandService = mock(CommandService.class);
    private final ToolApprovalService approval = new ToolApprovalService(null);

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new HashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    // ---------------- Git commit ----------------

    @Test
    void gitCommitDeveCommitarTodosPorPadrao() {
        when(commandService.execute(any(ExecRequest.class)))
                .thenReturn(new CommandService.ExecResult("[main abc] msg", 0));
        GitCommitTool tool = new GitCommitTool(commandService, approval);

        String out = tool.execute(args("mensagem", "ajusta bug"), new ToolContext(null));

        ArgumentCaptor<ExecRequest> captor = ArgumentCaptor.forClass(ExecRequest.class);
        verify(commandService).execute(captor.capture());
        assertEquals("git commit -a -m \"ajusta bug\"", captor.getValue().getCommand());
        assertTrue(out.contains("exit code: 0"));
    }

    @Test
    void gitCommitSemTodosDeveCommitarSomenteStaging() {
        when(commandService.execute(any(ExecRequest.class)))
                .thenReturn(new CommandService.ExecResult("", 0));
        GitCommitTool tool = new GitCommitTool(commandService, approval);

        tool.execute(args("mensagem", "wip", "todos", "false"), new ToolContext(null));

        ArgumentCaptor<ExecRequest> captor = ArgumentCaptor.forClass(ExecRequest.class);
        verify(commandService).execute(captor.capture());
        assertEquals("git commit -m \"wip\"", captor.getValue().getCommand());
    }

    @Test
    void gitCommitSemMensagemDeveFalhar() {
        GitCommitTool tool = new GitCommitTool(commandService, approval);
        assertTrue(tool.execute(args(), new ToolContext(null)).startsWith("Erro"));
        verifyNoInteractions(commandService);
    }

    @Test
    void gitCommitDeveRejeitarMensagemComAspas() {
        GitCommitTool tool = new GitCommitTool(commandService, approval);
        String out = tool.execute(args("mensagem", "msg com \"aspas\""), new ToolContext(null));
        assertTrue(out.startsWith("Erro"));
        verifyNoInteractions(commandService);
    }

    // ---------------- Git branch ----------------

    @Test
    void gitBranchDeveCriarComCheckoutPorPadrao() {
        when(commandService.execute(any(ExecRequest.class)))
                .thenReturn(new CommandService.ExecResult("Switched to a new branch", 0));
        GitCreateBranchTool tool = new GitCreateBranchTool(commandService, approval);

        tool.execute(args("nome", "feature/login"), new ToolContext(null));

        ArgumentCaptor<ExecRequest> captor = ArgumentCaptor.forClass(ExecRequest.class);
        verify(commandService).execute(captor.capture());
        assertEquals("git checkout -b feature/login", captor.getValue().getCommand());
    }

    @Test
    void gitBranchSemCheckoutDeveSoCriar() {
        when(commandService.execute(any(ExecRequest.class)))
                .thenReturn(new CommandService.ExecResult("", 0));
        GitCreateBranchTool tool = new GitCreateBranchTool(commandService, approval);

        tool.execute(args("nome", "hotfix", "checkout", "false"), new ToolContext(null));

        ArgumentCaptor<ExecRequest> captor = ArgumentCaptor.forClass(ExecRequest.class);
        verify(commandService).execute(captor.capture());
        assertEquals("git branch hotfix", captor.getValue().getCommand());
    }

    @Test
    void gitBranchDeveRejeitarNomeInvalido() {
        GitCreateBranchTool tool = new GitCreateBranchTool(commandService, approval);
        String out = tool.execute(args("nome", "branch; rm -rf x"), new ToolContext(null));
        assertTrue(out.startsWith("Erro"));
        verifyNoInteractions(commandService);
    }

    // ---------------- Git restore ----------------

    @Test
    void gitRestoreDeveMontarCheckoutDoArquivo() {
        when(commandService.execute(any(ExecRequest.class)))
                .thenReturn(new CommandService.ExecResult("", 0));
        GitRestoreTool tool = new GitRestoreTool(commandService, approval);

        tool.execute(args("caminho", "src\\main\\A.java"), new ToolContext(null));

        ArgumentCaptor<ExecRequest> captor = ArgumentCaptor.forClass(ExecRequest.class);
        verify(commandService).execute(captor.capture());
        assertEquals("git checkout -- src/main/A.java", captor.getValue().getCommand());
    }

    @Test
    void gitRestoreDeveRejeitarCaminhoAbsoluto() {
        GitRestoreTool tool = new GitRestoreTool(commandService, approval);
        assertTrue(tool.execute(args("caminho", "/etc/passwd"), new ToolContext(null)).startsWith("Erro"));
        assertTrue(tool.execute(args("caminho", "../segredo.txt"), new ToolContext(null)).startsWith("Erro"));
        verifyNoInteractions(commandService);
    }

    // ---------------- Read build errors ----------------

    @Test
    void lerErrosBuildDeveExtrairSomenteErros() {
        String output = "[INFO] Building...\n"
                + "[ERROR] /proj/src/App.java:[10,5] cannot find symbol\n"
                + "[ERROR] COMPILATION ERROR :\n"
                + "[INFO] BUILD FAILURE\n";
        when(commandService.execute(any(ExecRequest.class)))
                .thenReturn(new CommandService.ExecResult(output, 1));
        ReadBuildErrorsTool tool = new ReadBuildErrorsTool(commandService, approval);

        String out = tool.execute(args(), new ToolContext(null));

        assertTrue(out.contains("ERROS DE COMPILACAO"));
        assertTrue(out.contains("/proj/src/App.java:[10,5] cannot find symbol"));
        assertTrue(out.contains("exit code: 1"));
        ArgumentCaptor<ExecRequest> captor = ArgumentCaptor.forClass(ExecRequest.class);
        verify(commandService).execute(captor.capture());
        assertTrue(captor.getValue().getCommand().contains("test-compile"));
    }

    @Test
    void lerErrosBuildSemErrosDeveInformarOk() {
        when(commandService.execute(any(ExecRequest.class)))
                .thenReturn(new CommandService.ExecResult("[INFO] BUILD SUCCESS", 0));
        ReadBuildErrorsTool tool = new ReadBuildErrorsTool(commandService, approval);

        String out = tool.execute(args(), new ToolContext(null));

        assertTrue(out.contains("Compilacao OK"));
    }

    // ---------------- Surefire test results ----------------

    @Test
    void resultadoTestesDeveResumirFalhasDoSurefire(@TempDir Path root) throws Exception {
        Path reports = root.resolve("target").resolve("surefire-reports");
        Files.createDirectories(reports);
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<testsuite name=\"com.x.FooTest\" tests=\"3\" failures=\"1\" errors=\"0\" skipped=\"1\">\n"
                + "  <testcase classname=\"com.x.FooTest\" name=\"ok\"/>\n"
                + "  <testcase classname=\"com.x.FooTest\" name=\"bad\">\n"
                + "    <failure message=\"expected 1 got 2\">stack</failure>\n"
                + "  </testcase>\n"
                + "  <testcase classname=\"com.x.FooTest\" name=\"skip\"/>\n"
                + "</testsuite>\n";
        Files.write(reports.resolve("TEST-com.x.FooTest.xml"), xml.getBytes(StandardCharsets.UTF_8));

        WorkspaceService ws = mock(WorkspaceService.class);
        when(ws.getWorkspaceRoot()).thenReturn(root);
        GetTestResultsTool tool = new GetTestResultsTool(ws);

        String out = tool.execute(args(), new ToolContext(null));

        assertTrue(out.contains("testes: 3"));
        assertTrue(out.contains("falhas: 1"));
        assertTrue(out.contains("ignorados: 1"));
        assertTrue(out.contains("resultado: FALHOU"));
        assertTrue(out.contains("com.x.FooTest.bad -> expected 1 got 2"));
    }

    @Test
    void resultadoTestesSemRelatoriosDeveAvisar(@TempDir Path root) {
        WorkspaceService ws = mock(WorkspaceService.class);
        when(ws.getWorkspaceRoot()).thenReturn(root);
        GetTestResultsTool tool = new GetTestResultsTool(ws);

        String out = tool.execute(args(), new ToolContext(null));

        assertTrue(out.contains("Nenhum relatorio"));
    }
}
