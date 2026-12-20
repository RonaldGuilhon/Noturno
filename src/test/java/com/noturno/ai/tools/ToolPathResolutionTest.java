package com.noturno.ai.tools;

import com.noturno.model.WorkspaceItem;
import com.noturno.service.WorkspaceService;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ToolPathResolutionTest {

    private WorkspaceService workspace(String... files) throws Exception {
        WorkspaceService ws = mock(WorkspaceService.class);
        java.util.List<WorkspaceItem> items = new java.util.ArrayList<WorkspaceItem>();
        for (String f : files) items.add(new WorkspaceItem(f, "file"));
        when(ws.listWorkspace()).thenReturn(items);
        // Nenhum caminho exato existe por padrao neste teste.
        when(ws.readFile(org.mockito.ArgumentMatchers.anyString()))
                .thenThrow(new ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND, "File not found"));
        return ws;
    }

    @Test
    void shouldResolveUniqueFileNameWithoutFolder() throws Exception {
        WorkspaceService ws = workspace("WebContent/login.xhtml", "WebContent/pages/principal.xhtml");

        ToolSupport.FileResolution r = ToolSupport.resolveExistingFile(ws, "login.xhtml");

        assertNull(r.error);
        assertEquals("WebContent/login.xhtml", r.path);
    }

    @Test
    void shouldRejectAmbiguousFileName() throws Exception {
        WorkspaceService ws = workspace("WebContent/login.xhtml", "backup/login.xhtml");

        ToolSupport.FileResolution r = ToolSupport.resolveExistingFile(ws, "login.xhtml");

        assertNull(r.path);
        assertNotNull(r.error);
        assertTrue(r.error.contains("ambiguo"));
        assertEquals(2, r.candidates.size());
    }

    @Test
    void shouldReturnClearErrorWhenNotFound() throws Exception {
        WorkspaceService ws = workspace("WebContent/outra.xhtml");

        ToolSupport.FileResolution r = ToolSupport.resolveExistingFile(ws, "naoexiste.xhtml");

        assertNull(r.path);
        assertTrue(r.error.contains("nao encontrado"));
        assertTrue(r.error.contains("listar_arquivos"));
    }

    @Test
    void shouldPreferExactExistingPath() throws Exception {
        WorkspaceService ws = workspace("WebContent/login.xhtml");
        // doReturn evita invocar o mock (que ja esta stubbado para lançar 404) durante o setup.
        org.mockito.Mockito.doReturn("<html/>").when(ws).readFile("WebContent/login.xhtml");

        ToolSupport.FileResolution r = ToolSupport.resolveExistingFile(ws, "WebContent\\login.xhtml");

        assertNull(r.error);
        assertEquals("WebContent/login.xhtml", r.path);
    }

    @Test
    void shouldRejectPathTraversalBeforeReading() throws Exception {
        WorkspaceService ws = workspace("WebContent/login.xhtml");

        ToolSupport.FileResolution r = ToolSupport.resolveExistingFile(ws, "../../segredo.txt");

        assertNull(r.path);
        assertNotNull(r.error);
        assertTrue(r.error.contains("traversal"));
        org.mockito.Mockito.verify(ws, org.mockito.Mockito.never())
                .readFile(org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void shouldRejectAbsolutePathBeforeReading() throws Exception {
        WorkspaceService ws = workspace("WebContent/login.xhtml");

        ToolSupport.FileResolution r = ToolSupport.resolveExistingFile(ws, "C:/Windows/win.ini");

        assertNull(r.path);
        assertNotNull(r.error);
        assertTrue(r.error.contains("relativo"));
        org.mockito.Mockito.verify(ws, org.mockito.Mockito.never())
                .readFile(org.mockito.ArgumentMatchers.anyString());
    }
}
