package com.noturno.service;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OllamaToolCallParsingTest {

    @Test
    void shouldConvertTextualToolCallIntoExecutableCallAndHideJson() {
        OllamaService service = new OllamaService(null);
        String leaked = "```json\n{\n  \"name\": \"listar_arquivos\",\n  \"arguments\": {}\n}\n```";

        List<Map<String, Object>> calls = new ArrayList<Map<String, Object>>();
        String cleaned = service.extractTextualToolCalls(leaked, calls);

        assertEquals(1, calls.size(), "deve reconhecer a chamada escrita como texto");
        @SuppressWarnings("unchecked")
        Map<String, Object> fn = (Map<String, Object>) calls.get(0).get("function");
        assertEquals("listar_arquivos", fn.get("name"));
        assertTrue(cleaned.trim().isEmpty(), "JSON bruto nao deve chegar ao chat");
    }

    @Test
    void shouldKeepNormalTextAndExtractToolCallEmbeddedInAnswer() {
        OllamaService service = new OllamaService(null);
        String text = "Vou verificar os arquivos.\n{\"name\":\"ler_arquivo\",\"arguments\":{\"path\":\"A.java\"}}\nAguarde.";

        List<Map<String, Object>> calls = new ArrayList<Map<String, Object>>();
        String cleaned = service.extractTextualToolCalls(text, calls);

        assertEquals(1, calls.size());
        assertTrue(cleaned.contains("Vou verificar os arquivos."));
        assertTrue(cleaned.contains("Aguarde."));
        assertTrue(!cleaned.contains("\"name\""), "trecho de ferramenta deve ser removido");
    }

    @Test
    void shouldKeepPlainJsonWithoutArgumentsInAnswer() {
        // Regressao: JSON comum de documentacao/README (ex.: {"name":"meu-app"}), sem "arguments",
        // era confundido com chamada de ferramenta e REMOVIDO da resposta, deixando-a incompleta.
        OllamaService service = new OllamaService(null);
        String text = "O nome do app e {\"name\":\"meu-app\"}, conforme o README do projeto.";

        List<Map<String, Object>> calls = new ArrayList<Map<String, Object>>();
        String cleaned = service.extractTextualToolCalls(text, calls);

        assertEquals(0, calls.size(), "JSON comum sem arguments nao e chamada de ferramenta");
        assertTrue(cleaned.contains("\"name\":\"meu-app\""), "JSON comum deve permanecer na resposta");
    }

    @Test
    void shouldConvertShellStyleToolCallIntoExecutableCallAndHideBlock() {
        // Comportamento observado no qwen2.5-coder:7b - a ferramenta vem como comando em bloco bash.
        OllamaService service = new OllamaService(null);
        String leaked = "```bash\nopen_file README.md\n```";

        List<Map<String, Object>> calls = new ArrayList<Map<String, Object>>();
        String cleaned = service.extractTextualToolCalls(leaked, calls);

        assertEquals(1, calls.size(), "comando de ferramenta app-especifico deve virar chamada");
        @SuppressWarnings("unchecked")
        Map<String, Object> fn = (Map<String, Object>) calls.get(0).get("function");
        assertEquals("open_file", fn.get("name"));
        @SuppressWarnings("unchecked")
        Map<String, Object> args = (Map<String, Object>) fn.get("arguments");
        assertEquals("README.md", args.get("path"));
        assertTrue(cleaned.trim().isEmpty(), "o bloco bash nao deve permanecer no chat");
    }

    @Test
    void shouldNotTreatRealShellCommandsAsTools() {
        // Sugestoes de terminal legitimas (ls, cat) NAO podem ser executadas como ferramentas.
        OllamaService service = new OllamaService(null);
        String text = "Rode no terminal:\n```bash\nls -la\ncat README.md\n```";

        List<Map<String, Object>> calls = new ArrayList<Map<String, Object>>();
        String cleaned = service.extractTextualToolCalls(text, calls);

        assertEquals(0, calls.size(), "comandos reais de shell nao sao ferramentas do app");
        assertTrue(cleaned.contains("ls -la"), "a sugestao de terminal deve permanecer na resposta");
    }
}
