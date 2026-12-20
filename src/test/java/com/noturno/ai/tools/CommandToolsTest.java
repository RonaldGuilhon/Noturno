package com.noturno.ai.tools;

import com.noturno.intelligence.ProjectIntelligenceService;
import com.noturno.intelligence.model.ProjectIndex;
import com.noturno.model.ExecRequest;
import com.noturno.service.CommandService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Testes das ferramentas de terminal/testes/git/simbolos (Fase 2). */
class CommandToolsTest {

    private final CommandService commandService = mock(CommandService.class);

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new HashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    @Test
    void executarComandoDeveRetornarSaidaEExitCode() {
        when(commandService.execute(any(ExecRequest.class)))
                .thenReturn(new CommandService.ExecResult("hello", 0));
        ExecuteCommandTool tool = new ExecuteCommandTool(commandService, null);

        String out = tool.execute(args("command", "echo hello"), new ToolContext(null));

        assertTrue(out.contains("exit code: 0"));
        assertTrue(out.contains("hello"));
        ArgumentCaptor<ExecRequest> captor = ArgumentCaptor.forClass(ExecRequest.class);
        verify(commandService).execute(captor.capture());
        assertEquals("echo hello", captor.getValue().getCommand());
        assertEquals(Integer.valueOf(60), captor.getValue().getTimeoutSeconds());
    }

    @Test
    void executarComandoSemComandoDeveFalhar() {
        ExecuteCommandTool tool = new ExecuteCommandTool(commandService, null);
        assertTrue(tool.execute(args(), new ToolContext(null)).startsWith("Erro"));
        verifyNoInteractions(commandService);
    }

    @Test
    void comandoBloqueadoDeveSerReportado() {
        when(commandService.execute(any(ExecRequest.class)))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Command blocked for security: rm"));
        ExecuteCommandTool tool = new ExecuteCommandTool(commandService, null);

        String out = tool.execute(args("command", "rm -rf x"), new ToolContext(null));

        assertTrue(out.contains("BLOQUEADO"));
    }

    @Test
    void rodarTestesDeveMontarComandoMaven() {
        when(commandService.execute(any(ExecRequest.class)))
                .thenReturn(new CommandService.ExecResult("", 0));
        RunTestsTool tool = new RunTestsTool(commandService, null);

        tool.execute(args(), new ToolContext(null));
        ArgumentCaptor<ExecRequest> captor = ArgumentCaptor.forClass(ExecRequest.class);
        verify(commandService).execute(captor.capture());
        assertEquals("mvn -B -q test", captor.getValue().getCommand());

        tool.execute(args("test_class", "FooTest"), new ToolContext(null));
        verify(commandService, times(2)).execute(captor.capture());
        assertEquals("mvn -B -q -Dtest=FooTest test", captor.getValue().getCommand());
    }

    @Test
    void rodarTestesDeveRejeitarClasseInvalida() {
        RunTestsTool tool = new RunTestsTool(commandService, null);

        String out = tool.execute(args("test_class", "Foo; rm -rf x"), new ToolContext(null));

        assertTrue(out.startsWith("Erro"));
        verifyNoInteractions(commandService);
    }

    @Test
    void compilarDeveUsarGoalValido() {
        when(commandService.execute(any(ExecRequest.class)))
                .thenReturn(new CommandService.ExecResult("", 0));
        CompileMavenTool tool = new CompileMavenTool(commandService, null);

        tool.execute(args(), new ToolContext(null));
        ArgumentCaptor<ExecRequest> captor = ArgumentCaptor.forClass(ExecRequest.class);
        verify(commandService).execute(captor.capture());
        assertTrue(captor.getValue().getCommand().endsWith("compile"));

        assertTrue(tool.execute(args("goal", "deploy"), new ToolContext(null)).startsWith("Erro"));
    }

    @Test
    void gitDeveBloquearSubcomandoNaoPermitido() {
        GitTool tool = new GitTool(commandService);

        String out = tool.execute(args("subcomando", "push origin main"), new ToolContext(null));

        assertTrue(out.contains("nao permitido"));
        verifyNoInteractions(commandService);
    }

    @Test
    void gitDevePermitirStatus() {
        when(commandService.execute(any(ExecRequest.class)))
                .thenReturn(new CommandService.ExecResult("M README.md", 0));
        GitTool tool = new GitTool(commandService);

        String out = tool.execute(args("subcomando", "status --short"), new ToolContext(null));

        assertTrue(out.contains("M README.md"));
        ArgumentCaptor<ExecRequest> captor = ArgumentCaptor.forClass(ExecRequest.class);
        verify(commandService).execute(captor.capture());
        assertEquals("git status --short", captor.getValue().getCommand());
    }

    @Test
    void encontrarSimboloDeveRetornarResultados() {
        ProjectIntelligenceService intelligence = mock(ProjectIntelligenceService.class);
        when(intelligence.loadIndex()).thenReturn(mock(ProjectIndex.class));
        when(intelligence.searchToStrings(anyString(), anyInt()))
                .thenReturn(Arrays.asList("src/Calculadora.java:1 [class] Calculadora"));
        FindSymbolTool tool = new FindSymbolTool(intelligence);

        String out = tool.execute(args("symbol", "Calculadora"), new ToolContext(null));

        assertTrue(out.startsWith("SIMBOLOS"));
        assertTrue(out.contains("Calculadora"));
    }

    @Test
    void encontrarSimboloSemIndiceDeveIndexar() {
        ProjectIntelligenceService intelligence = mock(ProjectIntelligenceService.class);
        when(intelligence.loadIndex()).thenReturn(null);
        when(intelligence.searchToStrings(anyString(), anyInt()))
                .thenReturn(Collections.<String>emptyList());
        FindSymbolTool tool = new FindSymbolTool(intelligence);

        String out = tool.execute(args("symbol", "X"), new ToolContext(null));

        verify(intelligence).scan(false);
        assertTrue(out.contains("Nenhum simbolo"));
    }
}
