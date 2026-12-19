package com.noturno.service;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OllamaGroundingGuardTest {

    private final OllamaService service = new OllamaService(null);

    private List<Map<String, Object>> contextMessages() {
        List<Map<String, Object>> messages = new ArrayList<Map<String, Object>>();
        Map<String, Object> system = new HashMap<String, Object>();
        system.put("role", "system");
        system.put("content", "ARQUIVO ABERTO NO EDITOR\nWebContent/pages/produtoCadastro.xhtml\n\n"
                + "--- arquivo: src/java/com/empresa/beans/MBProduto.java ---\n```java\n"
                + "public class MBProduto { public void salvar() {} }\n```\n");
        messages.add(system);
        return messages;
    }

    @Test
    void shouldFlagGenericAnswerThatCitesNoRealFile() {
        Set<String> files = new HashSet<String>();
        Set<String> ids = new HashSet<String>();
        service.collectContextTokens(contextMessages(), files, ids);

        String generic = " it appears that you've provided a list of file and folder paths "
                + "within a project. this structure is typical for a maven-based java web application. ";

        assertTrue(service.looksGenericAnswer(generic));
        assertFalse(service.citesContext(generic, files, ids), "nao deve considerar texto generico como ancorado");
    }

    @Test
    void shouldAcceptAnswerThatCitesRealFilesAndIdentifiers() {
        Set<String> files = new HashSet<String>();
        Set<String> ids = new HashSet<String>();
        service.collectContextTokens(contextMessages(), files, ids);

        String grounded = " Conforme [MBProduto.java](src/java/com/empresa/beans/MBProduto.java), "
                + "os metodos utilizados em produtoCadastro.xhtml sao implementados na classe MBProduto. ";

        assertTrue(service.citesContext(grounded, files, ids));
        assertFalse(service.looksGenericAnswer(grounded));
    }
}
