package com.noturno.service;

import com.noturno.config.OllamaConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

class WorkspaceInvestigationServiceTest {

    @TempDir
    Path tempDir;

    private WorkspaceService workspaceService() {
        OllamaConfig config = new OllamaConfig() {
            @Override public String getWorkspaceRoot() { return tempDir.toString(); }
            @Override public String getTrashRoot() { return tempDir.resolveSibling(tempDir.getFileName() + "-trash").toString(); }
            @Override public String getUrl() { return "http://localhost:11434"; }
            @Override public String getModel() { return "qwen2.5-coder:7b"; }
            @Override public int getTimeout() { return 120; }
            @Override public String getApiKey() { return "test"; }
        };
        return new WorkspaceService(config);
    }

    @Test
    void shouldReadRelatedManagedBeanWhenXhtmlIsOpen() throws Exception {
        String xhtml = "<?xml version='1.0' encoding='UTF-8'?>\n"
                + "<h:form id='frmProduto'>\n"
                + "  <p:commandButton value='Salvar' action='#{mbProduto.salvar}' />\n"
                + "  <p:commandButton value='Excluir' action='#{mbProduto.excluir}' />\n"
                + "</h:form>\n";

        Path page = tempDir.resolve("WebContent/pages/produtoCadastro.xhtml");
        Files.createDirectories(page.getParent());
        Files.write(page, xhtml.getBytes(StandardCharsets.UTF_8));

        Path bean = tempDir.resolve("src/java/com/empresa/beans/MBProduto.java");
        Files.createDirectories(bean.getParent());
        Files.write(bean, ("package com.empresa.beans;\n"
                + "public class MBProduto {\n"
                + "  public void salvar() { }\n"
                + "  public void excluir() { }\n"
                + "}").getBytes(StandardCharsets.UTF_8));

        WorkspaceInvestigationService service = new WorkspaceInvestigationService(workspaceService());
        String context = service.investigate("WebContent/pages/produtoCadastro.xhtml", xhtml,
                "liste todos os metodos utilizados");

        assertTrue(context.contains("ARQUIVOS RELACIONADOS"), "deve gerar bloco de investigacao");
        assertTrue(context.contains("MBProduto.java"), "deve localizar o Managed Bean");
        assertTrue(context.contains("public void salvar"), "deve ler o conteudo do bean");
    }
}
