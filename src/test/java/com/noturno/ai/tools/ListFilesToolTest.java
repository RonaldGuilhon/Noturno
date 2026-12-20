package com.noturno.ai.tools;

import com.noturno.model.WorkspaceItem;
import com.noturno.service.WorkspaceService;
import org.junit.jupiter.api.Test;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ListFilesToolTest {

    private WorkspaceService workspace(String... paths) {
        WorkspaceService ws = mock(WorkspaceService.class);
        List<WorkspaceItem> items = new ArrayList<WorkspaceItem>();
        for (String p : paths) {
            String type = p.contains(".") ? "file" : "folder";
            items.add(new WorkspaceItem(p, type));
        }
        when(ws.listWorkspace()).thenReturn(items);
        when(ws.getWorkspaceRoot()).thenReturn(Paths.get("projeto-vendas"));
        return ws;
    }

    @Test
    void shouldReturnOrganizedStructureAndSummary() {
        WorkspaceService ws = workspace(
                "src/main/java/com/vendas/dao/FornecedorDAO.java",
                "README.md",
                "src/main/java/com/vendas/model/Fornecedor.java",
                "pom.xml");

        String out = new ListFilesTool(ws).execute(new HashMap<String, Object>(), null);

        assertTrue(out.contains("WORKSPACE: projeto-vendas"), out);
        assertTrue(out.contains("RESUMO:"), out);
        assertTrue(out.contains("- Arquivos: 4"), out);
        assertTrue(out.contains("- Diretorios: 0"), out);
        assertTrue(out.contains("- Listagem completa: Sim"), out);
        assertTrue(out.contains("ESTRUTURA:"), out);
        assertTrue(out.indexOf("[FILE] pom.xml") < out.indexOf("[FILE] README.md"), out);
    }

    @Test
    void shouldFilterByExtensionAndName() {
        WorkspaceService ws = workspace("src/Main.java", "src/App.java", "pom.xml", "README.md");
        Map<String, Object> args = new HashMap<String, Object>();
        args.put("extensao", "java");
        args.put("nome", "Main");

        String out = new ListFilesTool(ws).execute(args, null);

        assertTrue(out.contains("[FILE] Main.java"), out);
        assertFalse(out.contains("App.java"), out);
        assertFalse(out.contains("pom.xml"), out);
        assertTrue(out.contains("- Filtro extensao: .java"), out);
        assertTrue(out.contains("- Filtro nome: main"), out);
    }

    @Test
    void shouldRespectMaxItemsAndReportTruncation() {
        WorkspaceService ws = workspace("a.txt", "b.txt", "c.txt", "d.txt");
        Map<String, Object> args = new HashMap<String, Object>();
        args.put("max_itens", "2");

        String out = new ListFilesTool(ws).execute(args, null);

        assertTrue(out.contains("- Retornados: 2"), out);
        assertTrue(out.contains("- Listagem completa: Nao"), out);
        assertTrue(out.contains("[LISTA TRUNCADA]"), out);
        assertTrue(out.contains("Existem 2 itens nao exibidos"), out);
    }

    @Test
    void shouldReturnFriendlyMessageForEmptyWorkspace() {
        String out = new ListFilesTool(workspace()).execute(new HashMap<String, Object>(), null);
        assertTrue(out.contains("Nenhum arquivo ou diretorio encontrado"), out);
    }
}
