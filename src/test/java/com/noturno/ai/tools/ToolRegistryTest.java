package com.noturno.ai.tools;

import com.noturno.service.WorkspaceService;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class ToolRegistryTest {

    private ToolRegistry registry() {
        WorkspaceService ws = mock(WorkspaceService.class);
        ToolApprovalService approval = new ToolApprovalService(null);
        return new ToolRegistry(Arrays.asList(
                new ListFilesTool(ws), new ReadFileTool(ws), new SearchWorkspaceTool(ws),
                new OpenEditorTool(ws), new WriteFileTool(ws, approval), new ReplaceSnippetTool(ws, approval),
                new CreateFolderTool(ws, approval), new RenameItemTool(ws, approval), new TrashItemTool(ws, approval)));
    }

    @Test
    void shouldRegisterToolsAndAliasesWithoutDuplicates() {
        ToolRegistry registry = registry();

        assertNotNull(registry.get("ler_arquivo"));
        assertSame(registry.get("criar_arquivo"), registry.get("escrever_arquivo"));
        assertSame(registry.get("renomear_item"), registry.get("renomear_arquivo"));
        assertSame(registry.get("mover_para_lixeira"), registry.get("excluir_arquivo"));
        assertNull(registry.get("ferramenta_inexistente"));

        List<Map<String, Object>> defs = registry.definitions();
        assertEquals(9, defs.size(), "aliases nao devem duplicar definicoes");
        for (Map<String, Object> def : defs) {
            assertEquals("function", def.get("type"));
            assertNotNull(((Map<?, ?>) def.get("function")).get("name"));
        }
    }

    @Test
    void shouldMarkWriteToolsAsRequiringApproval() {
        ToolRegistry registry = registry();
        assertTrue(registry.get("criar_arquivo").requiresApproval());
        assertTrue(registry.get("substituir_trecho").requiresApproval());
        assertTrue(registry.get("mover_para_lixeira").requiresApproval());
        assertEquals(false, registry.get("ler_arquivo").requiresApproval());
    }

    @Test
    void executorShouldRejectUnknownTool() {
        ToolExecutor executor = new ToolExecutor(registry());
        String result = executor.execute("nao_existe", null, null);
        assertTrue(result.startsWith("Ferramenta desconhecida"));
    }
}
