package com.noturno.ai.tools;

import com.noturno.intelligence.ProjectIntelligenceService;
import com.noturno.intelligence.model.CodeSymbol;
import com.noturno.intelligence.model.FileAnalysis;
import com.noturno.intelligence.model.ProjectIndex;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Testes das ferramentas de inteligencia do projeto (Fase 5). */
class IntelligenceToolsTest {

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new HashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private static CodeSymbol symbol(String file, String kind, String name, int line) {
        CodeSymbol s = new CodeSymbol(file, kind, name, line, line + 1);
        return s;
    }

    // ---------------- index_project ----------------

    @Test
    void indexarProjetoDeveReportarResumo() {
        ProjectIntelligenceService intelligence = mock(ProjectIntelligenceService.class);
        Map<String, Object> status = new LinkedHashMap<String, Object>();
        status.put("fileCount", 12);
        status.put("analyzedFiles", 12);
        status.put("symbolCount", 40);
        status.put("languages", Collections.singletonMap("java", 12));
        when(intelligence.status()).thenReturn(status);
        IndexProjectTool tool = new IndexProjectTool(intelligence);

        String out = tool.execute(args("completo", "true"), new ToolContext(null));

        verify(intelligence).scan(true);
        assertTrue(out.contains("INDEXACAO CONCLUIDA"));
        assertTrue(out.contains("arquivos: 12"));
        assertTrue(out.contains("simbolos: 40"));
    }

    // ---------------- search_project_symbols ----------------

    @Test
    void buscarSimbolosDeveRetornarLista() {
        ProjectIntelligenceService intelligence = mock(ProjectIntelligenceService.class);
        when(intelligence.loadIndex()).thenReturn(mock(ProjectIndex.class));
        when(intelligence.searchToStrings(eq("Calculadora"), anyInt()))
                .thenReturn(Arrays.asList("src/Calculadora.java:1 [type/class] Calculadora"));
        SearchProjectSymbolsTool tool = new SearchProjectSymbolsTool(intelligence);

        String out = tool.execute(args("consulta", "Calculadora"), new ToolContext(null));

        assertTrue(out.startsWith("SIMBOLOS ENCONTRADOS"));
        assertTrue(out.contains("src/Calculadora.java:1"));
    }

    @Test
    void buscarSimbolosSemConsultaDeveFalhar() {
        ProjectIntelligenceService intelligence = mock(ProjectIntelligenceService.class);
        SearchProjectSymbolsTool tool = new SearchProjectSymbolsTool(intelligence);

        assertTrue(tool.execute(args(), new ToolContext(null)).startsWith("Erro"));
        verifyNoInteractions(intelligence);
    }

    // ---------------- get_class_structure ----------------

    @Test
    void estruturaClasseDeveListarSimbolosDoArquivo() {
        ProjectIntelligenceService intelligence = mock(ProjectIntelligenceService.class);
        when(intelligence.loadIndex()).thenReturn(mock(ProjectIndex.class));
        List<CodeSymbol> symbols = new ArrayList<CodeSymbol>();
        symbols.add(symbol("src/Calculadora.java", "type", "Calculadora", 3));
        symbols.add(symbol("src/Calculadora.java", "method", "somar", 8));
        when(intelligence.symbolsForFile("src/Calculadora.java")).thenReturn(symbols);
        GetClassStructureTool tool = new GetClassStructureTool(intelligence);

        String out = tool.execute(args("arquivo", "src/Calculadora.java"), new ToolContext(null));

        assertTrue(out.startsWith("ESTRUTURA DE src/Calculadora.java"));
        assertTrue(out.contains("Calculadora"));
        assertTrue(out.contains("somar"));
    }

    @Test
    void estruturaClasseDeveResolverNomeParaArquivo() {
        ProjectIntelligenceService intelligence = mock(ProjectIntelligenceService.class);
        when(intelligence.loadIndex()).thenReturn(mock(ProjectIndex.class));
        CodeSymbol type = symbol("src/Calculadora.java", "type", "Calculadora", 3);
        type.typeKind = "class";
        when(intelligence.findSymbols(eq("Calculadora"), anyInt()))
                .thenReturn(Collections.singletonList(type));
        when(intelligence.symbolsForFile("src/Calculadora.java"))
                .thenReturn(Collections.singletonList(type));
        GetClassStructureTool tool = new GetClassStructureTool(intelligence);

        String out = tool.execute(args("classe", "Calculadora"), new ToolContext(null));

        assertTrue(out.contains("src/Calculadora.java"));
    }

    @Test
    void estruturaClasseSemArgumentosDeveFalhar() {
        ProjectIntelligenceService intelligence = mock(ProjectIntelligenceService.class);
        GetClassStructureTool tool = new GetClassStructureTool(intelligence);

        assertTrue(tool.execute(args(), new ToolContext(null)).startsWith("Erro"));
        verifyNoInteractions(intelligence);
    }

    // ---------------- get_method_details ----------------

    @Test
    void detalhesMetodoDeveRetornarAssinatura() {
        ProjectIntelligenceService intelligence = mock(ProjectIntelligenceService.class);
        when(intelligence.loadIndex()).thenReturn(mock(ProjectIndex.class));
        CodeSymbol method = symbol("src/Service.java", "method", "executar", 20);
        method.returnType = "String";
        method.params = Arrays.asList("int id");
        when(intelligence.findSymbols(anyString(), anyInt()))
                .thenReturn(Collections.singletonList(method));
        GetMethodDetailsTool tool = new GetMethodDetailsTool(intelligence);

        String out = tool.execute(args("nome", "executar"), new ToolContext(null));

        assertTrue(out.startsWith("METODOS ENCONTRADOS"));
        assertTrue(out.contains("retorno: String"));
        assertTrue(out.contains("parametros: [int id]"));
    }

    // ---------------- get_method_references ----------------

    @Test
    void referenciasMetodoDeveListarUsos() {
        ProjectIntelligenceService intelligence = mock(ProjectIntelligenceService.class);
        when(intelligence.loadIndex()).thenReturn(mock(ProjectIndex.class));
        when(intelligence.referencesTo(eq("executar"), anyInt()))
                .thenReturn(Arrays.asList("src/Controller.java:42 executar(...)"));
        GetMethodReferencesTool tool = new GetMethodReferencesTool(intelligence);

        String out = tool.execute(args("metodo", "executar"), new ToolContext(null));

        assertTrue(out.startsWith("REFERENCIAS A executar"));
        assertTrue(out.contains("src/Controller.java:42"));
    }

    @Test
    void referenciasMetodoSemResultadosDeveAvisar() {
        ProjectIntelligenceService intelligence = mock(ProjectIntelligenceService.class);
        when(intelligence.loadIndex()).thenReturn(mock(ProjectIndex.class));
        when(intelligence.referencesTo(anyString(), anyInt()))
                .thenReturn(Collections.<String>emptyList());
        GetMethodReferencesTool tool = new GetMethodReferencesTool(intelligence);

        String out = tool.execute(args("metodo", "inexistente"), new ToolContext(null));

        assertTrue(out.contains("Nenhuma refer"));
    }

    // ---------------- get_class_dependencies ----------------

    @Test
    void dependenciasClasseDeveMostrarImportsEChamadas() {
        ProjectIntelligenceService intelligence = mock(ProjectIntelligenceService.class);
        when(intelligence.loadIndex()).thenReturn(mock(ProjectIndex.class));
        CodeSymbol type = symbol("src/Service.java", "type", "Service", 1);
        type.typeKind = "class";
        when(intelligence.findSymbols(eq("Service"), anyInt()))
                .thenReturn(Collections.singletonList(type));

        FileAnalysis fa = new FileAnalysis("src/Service.java", "java");
        fa.imports = new LinkedHashSet<String>(Arrays.asList("java.util.List"));
        fa.extendsTypes = new LinkedHashSet<String>(Arrays.asList("BaseService"));
        fa.implementsTypes = new LinkedHashSet<String>(Arrays.asList("Runnable"));
        fa.calls = new ArrayList<FileAnalysis.CallRef>();
        fa.calls.add(new FileAnalysis.CallRef("run", "repo.find", 15));
        when(intelligence.analysisForFile("src/Service.java")).thenReturn(fa);

        GetClassDependenciesTool tool = new GetClassDependenciesTool(intelligence);

        String out = tool.execute(args("classe", "Service"), new ToolContext(null));

        assertTrue(out.startsWith("DEPENDENCIAS DE Service"));
        assertTrue(out.contains("imports: [java.util.List]"));
        assertTrue(out.contains("extends: [BaseService]"));
        assertTrue(out.contains("implements: [Runnable]"));
        assertTrue(out.contains("run -> repo.find (linha 15)"));
    }

    @Test
    void dependenciasClasseInexistenteDeveAvisar() {
        ProjectIntelligenceService intelligence = mock(ProjectIntelligenceService.class);
        when(intelligence.loadIndex()).thenReturn(mock(ProjectIndex.class));
        when(intelligence.findSymbols(anyString(), anyInt()))
                .thenReturn(Collections.<CodeSymbol>emptyList());
        GetClassDependenciesTool tool = new GetClassDependenciesTool(intelligence);

        String out = tool.execute(args("classe", "Fantasma"), new ToolContext(null));

        assertTrue(out.contains("Classe nao encontrada"));
    }
}
