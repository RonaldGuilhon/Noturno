package com.noturno.intelligence;

import com.noturno.intelligence.model.CodeSymbol;
import com.noturno.intelligence.model.FileAnalysis;
import com.noturno.intelligence.model.ProjectIndex;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectContextSearchServiceTest {

    private CodeSymbol method(String parent, String name) {
        CodeSymbol s = new CodeSymbol();
        s.kind = "method";
        s.parent = parent;
        s.name = name;
        return s;
    }

    private ProjectIndex index() {
        ProjectIndex index = new ProjectIndex("C:/proj");

        FileAnalysis bean = new FileAnalysis("src/br/com/vendas/bean/ProdutoBean.java", "java");
        bean.symbols.add(method("ProdutoBean", "salvar"));
        bean.symbols.add(method("ProdutoBean", "excluir"));

        FileAnalysis service = new FileAnalysis("src/br/com/vendas/service/ProdutoService.java", "java");
        service.symbols.add(method("ProdutoService", "salvarProduto"));

        FileAnalysis dao = new FileAnalysis("src/br/com/vendas/dao/ProdutoDAO.java", "java");
        dao.imports.add("br.com.vendas.bean.ProdutoBean");

        FileAnalysis page = new FileAnalysis("WebContent/pages/produtoCadastro.xhtml", "xhtml");

        index.files.add(page);
        index.files.add(bean);
        index.files.add(service);
        index.files.add(dao);
        return index;
    }

    @Test
    void shouldRankFilesBySymbolsMentionedInQuestion() {
        ProjectContextSearchService service = new ProjectContextSearchService(null);

        List<ProjectContextSearchService.ContextMatch> matches =
                service.rank(index(), "onde fica o metodo salvar do ProdutoBean?", "WebContent/pages/produtoCadastro.xhtml", 5);

        assertFalse(matches.isEmpty());
        assertEquals("src/br/com/vendas/bean/ProdutoBean.java", matches.get(0).file);
        for (ProjectContextSearchService.ContextMatch m : matches) {
            assertTrue(m.score > 0);
            assertFalse(m.reasons.isEmpty());
        }
    }

    @Test
    void shouldIgnoreCurrentFileAndStopwords() {
        ProjectContextSearchService service = new ProjectContextSearchService(null);

        List<ProjectContextSearchService.ContextMatch> matches =
                service.rank(index(), "liste todos os metodos utilizados", "WebContent/pages/produtoCadastro.xhtml", 5);

        assertTrue(matches.isEmpty(), "pergunta generica sem termos do projeto nao deve inventar contexto");
    }

    @Test
    void shouldTokenizeCamelCaseAndSnakeCase() {
        ProjectContextSearchService service = new ProjectContextSearchService(null);
        assertTrue(service.tokens("MBProduto cadastro_funcionario").contains("produto"));
        assertTrue(service.tokens("MBProduto cadastro_funcionario").contains("funcionario"));
    }
}
