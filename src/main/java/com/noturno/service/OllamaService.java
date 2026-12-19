package com.noturno.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.noturno.ai.client.OllamaClient;
import com.noturno.ai.context.ContextWindowManager;
import com.noturno.ai.tools.AgentTool;
import com.noturno.ai.tools.ToolExecutor;
import com.noturno.config.OllamaConfig;
import com.noturno.model.ChatMessage;
import com.noturno.model.ChatRequest;
import com.noturno.model.ChatResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class OllamaService {

    private static final int MAX_TOOL_ROUNDS = 8;

    /** Limite de arquivos-chave lidos no fallback automatico de workspace. */
    private static final int MAX_FALLBACK_FILES = 6;

    private static final Set<String> COMMON_CODE_WORDS = new HashSet<String>(Arrays.asList(
            "public", "private", "protected", "class", "void", "return", "import", "package",
            "this", "new", "true", "false", "null", "string", "integer", "boolean", "double",
            "long", "object", "list", "map", "set", "hashmap", "arraylist", "exception",
            "system", "value", "action", "rendered", "style", "width", "height", "name",
            "type", "method", "result", "index", "form", "button", "input", "output",
            "click", "event", "function", "window", "document", "return"));

    private static final Pattern EL_REF =
            Pattern.compile("#\\{\\s*([A-Za-z_][A-Za-z0-9_]*)\\.([A-Za-z_][A-Za-z0-9_]*)");
    private static final Pattern JAVA_METHOD_DECL =
            Pattern.compile("\\b(?:public|private|protected)\\s+[\\w<>,\\[\\]\\s]+\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*\\(");

    private final OllamaConfig config;
    private final WorkspaceInvestigationService investigation;
    private final OllamaClient ollamaClient;
    private final ToolExecutor toolExecutor;
    private final ContextWindowManager contextWindowManager;
    private final ProjectMemoryService projectMemoryService;
    private final ObjectMapper mapper = new ObjectMapper();

    /** Construtor usado por testes (sem investigacao automatica nem Spring). */
    public OllamaService(OllamaConfig config) {
        this(config, null, new OllamaClient(config), null, new ContextWindowManager(), null);
    }

    @Autowired
    public OllamaService(OllamaConfig config, WorkspaceInvestigationService investigation,
                         OllamaClient ollamaClient, ToolExecutor toolExecutor,
                         ContextWindowManager contextWindowManager,
                         ProjectMemoryService projectMemoryService) {
        this.config = config;
        this.investigation = investigation;
        this.ollamaClient = ollamaClient;
        this.toolExecutor = toolExecutor;
        this.contextWindowManager = contextWindowManager;
        this.projectMemoryService = projectMemoryService;
    }

    public boolean isAvailable() {
        return ollamaClient != null && ollamaClient.isAvailable();
    }

    public String getStatus() {
        return ollamaClient == null ? "Ollama indisponivel" : ollamaClient.getStatus();
    }

    public List<String> listModels() {
        return ollamaClient == null ? new ArrayList<String>() : ollamaClient.listModels();
    }

    /**
     * Streaming SSE. Executa o loop de ferramentas internamente e entrega a resposta final
     * em pedacos, para manter a animacao de digitacao do chat.
     */
    public void streamChat(ChatRequest request, Consumer<String> onToken,
                           Consumer<String> onError, Runnable onDone) {
        streamChat(request, onToken, onError, s -> onDone.run(), null, null);
    }

    /** Versao com aviso de arquivos alterados (para a IDE recarregar abas). */
    public void streamChat(ChatRequest request, Consumer<String> onToken,
                           Consumer<String> onError, Runnable onDone,
                           Consumer<String> onToolPath) {
        streamChat(request, onToken, onError, s -> onDone.run(), onToolPath, null);
    }

    /**
     * Streaming com a resposta final autoritativa (onFinal) e suporte a cancelamento.
     * Os tokens sao entregues ao vivo conforme chegam do Ollama; a resposta final
     * corresponde ao texto definitivo (ja sem JSON de ferramenta vazado, etc.).
     */
    public void streamChat(ChatRequest request, Consumer<String> onToken,
                           Consumer<String> onError, Consumer<String> onFinal,
                           Consumer<String> onToolPath, BooleanSupplier cancelled) {
        try {
            String answer = runAgent(request, onToken, onToolPath, cancelled);
            onFinal.accept(answer);
        } catch (Exception e) {
            onError.accept("Erro ao comunicar com Ollama: " + e.getMessage());
        }
    }

    /** Chamada nao-stream (usada pelo endpoint /chat e por testes). */
    public ChatResponse chat(ChatRequest request) {
        try {
            String answer = runAgent(request, null, null, null);
            return new ChatResponse(answer, extractCommands(answer));
        } catch (Exception e) {
            return new ChatResponse("Erro ao comunicar com Ollama: " + e.getMessage()
                    + "\n\nVerifique se o Ollama esta rodando (ollama serve) e se o modelo '"
                    + resolveModel(request) + "' esta instalado (ollama pull " + resolveModel(request) + ").",
                    new ArrayList<String>());
        }
    }

    /** Entrada publica do loop agentico, usada pelo modo Agent. */
    public String runAgentTask(ChatRequest request, Consumer<String> onToken,
                               Consumer<String> onToolPath, BooleanSupplier cancelled) throws Exception {
        return runAgent(request, onToken, onToolPath, cancelled);
    }

    private String resolveModel(ChatRequest request) {
        return (request.getModel() != null && !request.getModel().trim().isEmpty())
                ? request.getModel() : config.getModel();
    }

    /**
     * Loop agêntico: pergunta ao modelo; se ele pedir ferramentas, executa no workspace,
     * devolve os resultados como mensagens "tool" e pergunta novamente. Para quando o
     * modelo responde sem tool_calls (ou no ultimo round, sem ferramentas).
     */
    private String runAgent(ChatRequest request, Consumer<String> onToken,
                            Consumer<String> onToolPath, BooleanSupplier cancelled) throws Exception {
        String model = resolveModel(request);
        List<Map<String, Object>> messages = buildOllamaMessages(request);
        List<Map<String, Object>> tools = toolExecutor == null
                ? new ArrayList<Map<String, Object>>()
                : toolExecutor.getRegistry().definitions();
        boolean forcedFinal = false;
        boolean workspaceFallbackTried = false;
        boolean writeRetryTried = false;
        boolean writeExecuted = false;
        String lastToolSignature = null;

        for (int round = 0; round < MAX_TOOL_ROUNDS; round++) {
            if (cancelled != null && cancelled.getAsBoolean()) return "";

            // No ultimo round retira as ferramentas e pede a resposta final em texto.
            if (round == MAX_TOOL_ROUNDS - 1 && !forcedFinal) {
                forcedFinal = true;
                tools = new ArrayList<Map<String, Object>>();
                messages.add(message("user",
                        "Agora responda a pergunta original em portugues, usando apenas texto e markdown. "
                        + "Nao use ferramentas e NAO escreva JSON de chamada de ferramenta."));
            }

            // IMPORTANTE: as rodadas intermediarias NAO sao transmitidas ao vivo. Antes, cada rodada
            // (inclusive as que so chamavam ferramentas) enviava tokens ao chat, e o cliente acumulava
            // o texto de TODAS as rodadas na mesma bolha - parecia um "loop", com a resposta
            // duplicada/repetida. Agora bufferizamos a rodada e so emitimos a resposta final, uma vez.
            OllamaClient.OllamaReply reply = ollamaClient.chatStream(
                    model, messages, tools, 0.2, null, cancelled);
            String content = reply.content;
            List<Map<String, Object>> toolCalls = reply.toolCalls;
            if (toolCalls == null) toolCalls = new ArrayList<Map<String, Object>>();

            // Alguns modelos escrevem a chamada como TEXTO (ex.: {"name":"listar_arquivos","arguments":{}}).
            // Nunca vaze esse JSON para o chat: detecta, executa e remove da resposta.
            if (content != null && !content.trim().isEmpty()) {
                List<Map<String, Object>> textual = new ArrayList<Map<String, Object>>();
                String cleaned = extractTextualToolCalls(content, textual);
                if (!textual.isEmpty()) {
                    toolCalls.addAll(textual);
                    content = cleaned;
                }
            }

            if (toolCalls.isEmpty()) {
                // Fallback: se o modelo recusou afirmando "nao ter acesso a arquivos" numa
                // pergunta sobre o projeto, le o workspace e reenvia o conteudo real ao modelo.
                if (!workspaceFallbackTried && !forcedFinal && shouldInjectWorkspaceFallback(request, content)) {
                    workspaceFallbackTried = true;
                    String bundle = buildWorkspaceFallback(request);
                    if (bundle != null && !bundle.trim().isEmpty()) {
                        messages.add(message("user",
                                bundle + "\n\nCom base no conteudo REAL do projeto acima, atenda a solicitacao do usuario. "
                                + "Se precisar de mais arquivos ou precisar alterar algo, use as ferramentas "
                                + "(listar_arquivos, ler_arquivo, buscar_no_workspace, criar_arquivo, editar_arquivo, "
                                + "substituir_trecho, criar_pasta, renomear_item). "
                                + "O acesso ao workspace JA foi concedido pelo sistema: "
                                + "NUNCA responda que nao tem acesso a arquivos ou que precisa que o usuario os forneca. "
                                + "Responda em Portugues do Brasil."));
                        continue;
                    }
                }

                // Se o usuario pediu alteracao de arquivo mas o modelo nao usou nenhuma
                // ferramenta de escrita, insiste UMA vez com instrucao explicita.
                if (!writeRetryTried && !writeExecuted && !forcedFinal
                        && asksFileChange(request.getPrompt())) {
                    writeRetryTried = true;
                    messages.add(message("assistant", content == null ? "" : content));
                    messages.add(message("user",
                            "Voce ainda NAO alterou nenhum arquivo. Use AGORA uma ferramenta de escrita "
                            + "(criar_arquivo, editar_arquivo ou substituir_trecho) com o conteudo COMPLETO do arquivo. "
                            + "Nao responda apenas com o conteudo no chat. "
                            + "Se realmente nao for possivel, explique o motivo tecnico. "
                            + "Responda em Portugues do Brasil."));
                    continue;
                }

                // Resposta final: aplica as guardas e entrega uma unica vez (evita texto duplicado).
                String answer = finalizeAnswer(content, request, model, messages);
                emit(answer, onToken);
                return answer;
            }

            if (forcedFinal) {
                // Ultima rodada: ignora chamadas pendentes e entrega so o texto limpo.
                String clean = stripToolJson(content);
                clean = finalizeAnswer(clean, request, model, messages);
                if (clean.trim().isEmpty()) {
                    clean = "Conclui a investigacao, mas nao consegui gerar a resposta final. Tente novamente.";
                }
                emit(clean, onToken);
                return clean;
            }

            // Sem progresso: se o modelo pedir exatamente as MESMAS ferramentas (nome + argumentos)
            // que na rodada anterior, nao executa de novo (isso gerava repeticao/loop de ferramentas)
            // e pede a resposta final em texto.
            String signature = toolSignature(toolCalls);
            if (signature != null && signature.equals(lastToolSignature)) {
                forcedFinal = true;
                tools = new ArrayList<Map<String, Object>>();
                if (content != null && !content.trim().isEmpty()) {
                    messages.add(message("assistant", content));
                }
                messages.add(message("user",
                        "Voce repetiu as mesmas ferramentas sem progresso. "
                        + "Agora responda a pergunta original em portugues, usando apenas texto/markdown, "
                        + "e informe o que ja foi feito. Nao use ferramentas."));
                continue;
            }
            lastToolSignature = signature;

            // Mantem a mensagem do assistant com os tool_calls (obrigatorio pela API).
            Map<String, Object> assistant = new HashMap<String, Object>();
            assistant.put("role", "assistant");
            assistant.put("content", content == null ? "" : content);
            assistant.put("tool_calls", toolCalls);
            messages.add(assistant);

            for (Map<String, Object> call : toolCalls) {
                String id = asText(call.get("id"));
                @SuppressWarnings("unchecked")
                Map<String, Object> fn = (Map<String, Object>) call.get("function");
                String name = fn == null ? "" : asText(fn.get("name"));
                Object rawArgs = fn == null ? null : fn.get("arguments");
                String result = executeTool(name, rawArgs, onToolPath);
                if (toolExecutor != null) {
                    AgentTool executed = toolExecutor.getRegistry().get(name);
                    if (executed != null && executed.requiresApproval()) writeExecuted = true;
                }

                Map<String, Object> toolMsg = new HashMap<String, Object>();
                toolMsg.put("role", "tool");
                toolMsg.put("tool_call_id", id == null ? "" : id);
                toolMsg.put("content", result);
                messages.add(toolMsg);
            }
        }
        return "Nao foi possivel concluir a investigacao automatica do workspace.";
    }

    /** Remove do texto chamadas de ferramenta escritas como JSON pelo modelo. */
    private String stripToolJson(String text) {
        return extractTextualToolCalls(text, new ArrayList<Map<String, Object>>());
    }

    /**
     * Encontra objetos JSON no texto que parecam chamadas de ferramenta, converte em tool_calls
     * e devolve o texto sem esses trechos (para nada de JSON bruto chegar ao usuario).
     */
    String extractTextualToolCalls(String text, List<Map<String, Object>> out) {
        if (text == null) return "";
        List<JsonNode> nodes = new ArrayList<JsonNode>();
        List<int[]> ranges = new ArrayList<int[]>();

        int i = 0;
        while (i < text.length()) {
            if (text.charAt(i) != '{') { i++; continue; }
            int depth = 0;
            boolean inString = false;
            boolean escaped = false;
            int start = i;
            int end = -1;
            for (int j = i; j < text.length(); j++) {
                char ch = text.charAt(j);
                if (inString) {
                    if (escaped) escaped = false;
                    else if (ch == '\\') escaped = true;
                    else if (ch == '"') inString = false;
                    continue;
                }
                if (ch == '"') { inString = true; continue; }
                if (ch == '{') depth++;
                else if (ch == '}') {
                    depth--;
                    if (depth == 0) { end = j; break; }
                }
            }
            if (end < 0) { i++; continue; }
            try {
                JsonNode node = mapper.readTree(text.substring(start, end + 1));
                if (isToolCallNode(node)) {
                    nodes.add(node);
                    ranges.add(new int[] { start, end + 1 });
                }
            } catch (Exception ignored) {
                // nao e JSON valido: mantem no texto
            }
            i = end + 1;
        }

        int idx = 0;
        for (JsonNode node : nodes) {
            if (node.has("tool_calls") && node.path("tool_calls").isArray()) {
                for (JsonNode tc : node.path("tool_calls")) addTextualCall(tc, out, idx++);
            } else {
                addTextualCall(node, out, idx++);
            }
        }

        StringBuilder sb = new StringBuilder(text);
        for (int k = ranges.size() - 1; k >= 0; k--) {
            int[] r = ranges.get(k);
            sb.delete(r[0], r[1]);
        }
        String cleaned = sb.toString();
        cleaned = cleaned.replaceAll("(?s)```(?:json)?\\s*```", "");
        cleaned = cleaned.replaceAll("[ \\t]+\\n", "\n").trim();
        return cleaned;
    }

    private boolean isToolCallNode(JsonNode node) {
        if (node == null || !node.isObject()) return false;
        if (node.has("tool_calls") && node.path("tool_calls").isArray()) {
            for (JsonNode tc : node.path("tool_calls")) {
                if (isToolCallNode(tc)) return true;
            }
            return false;
        }
        JsonNode fn = node.has("function") ? node.get("function") : node;
        if (!fn.isObject() || !fn.has("name") || !fn.path("name").isTextual()) return false;
        // Exige tambem "arguments"/"parameters": sem isso, JSON comum de documentacao/README
        // (ex.: {"name":"meu-app"}) era confundido com chamada de ferramenta e removido da resposta,
        // deixando a resposta final incompleta.
        return fn.has("arguments") || fn.has("parameters");
    }

    private void addTextualCall(JsonNode node, List<Map<String, Object>> out, int idx) {
        JsonNode fn = node.has("function") ? node.get("function") : node;
        if (!fn.isObject() || !fn.has("name")) return;
        String name = fn.path("name").asText();
        if (name == null || name.trim().isEmpty()) return;

        Object args = new HashMap<String, Object>();
        JsonNode argsNode = fn.has("arguments") ? fn.get("arguments") : null;
        if (argsNode != null) {
            try {
                if (argsNode.isTextual()) {
                    args = mapper.readTree(argsNode.asText());
                } else if (argsNode.isObject()) {
                    args = mapper.convertValue(argsNode, Map.class);
                }
            } catch (Exception ignored) {
                args = new HashMap<String, Object>();
            }
        }

        Map<String, Object> fnMap = new HashMap<String, Object>();
        fnMap.put("name", name);
        fnMap.put("arguments", args);
        Map<String, Object> call = new HashMap<String, Object>();
        call.put("id", node.has("id") ? node.get("id").asText() : ("textual-" + idx));
        call.put("function", fnMap);
        out.add(call);
    }

    private void emit(String content, Consumer<String> onToken) {
        if (onToken == null || content == null || content.isEmpty()) return;
        int size = 160;
        for (int i = 0; i < content.length(); i += size) {
            onToken.accept(content.substring(i, Math.min(i + size, content.length())));
        }
    }

    /** Aplica as guardas finais (idioma + ancoragem) a uma resposta antes de entrega-la. */
    private String finalizeAnswer(String content, ChatRequest request, String model,
                                  List<Map<String, Object>> messages) throws Exception {
        String answer = enforcePortuguese(content, model, messages);
        answer = enforceGroundedAnswer(answer, request, model, messages);
        return answer == null ? "" : answer;
    }

    /** Assinatura estavel (nome + argumentos) das ferramentas pedidas em uma rodada. */
    private String toolSignature(List<Map<String, Object>> toolCalls) {
        List<String> parts = new ArrayList<String>();
        for (Map<String, Object> call : toolCalls) {
            Object fnObj = call.get("function");
            if (!(fnObj instanceof Map)) continue;
            Map<?, ?> fn = (Map<?, ?>) fnObj;
            String name = fn.get("name") == null ? "" : String.valueOf(fn.get("name"));
            Object args = fn.get("arguments");
            parts.add(name + ":" + (args == null ? "" : String.valueOf(args)));
        }
        Collections.sort(parts);
        return parts.isEmpty() ? null : parts.toString();
    }

    /**
     * Rede de seguranca: se o modelo ainda responder em ingles, faz uma segunda chamada
     * pedindo a reescrita integral em pt-BR. Identificadores e codigo permanecem intactos.
     */
    private String enforcePortuguese(String content, String model,
                                     List<Map<String, Object>> messages) throws Exception {
        if (content == null || content.trim().isEmpty() || !looksEnglish(content)) return content;

        List<Map<String, Object>> retry = new ArrayList<Map<String, Object>>(messages);
        retry.add(message("user",
                "Sua resposta anterior foi escrita em ingles. REESCREVA-A INTEIRAMENTE em Portugues do Brasil (pt-BR). "
                + "Mantenha o mesmo conteudo, a mesma formatacao markdown e os blocos de codigo. "
                + "Nao responda em ingles."));

        Map<String, Object> response;
        try {
            response = ollamaClient.chatOnce(model, retry, 0.1);
        } catch (Exception e) {
            // A reescrita e uma rede de seguranca: se a segunda chamada falhar,
            // devolve a resposta original em vez de derrubar o chat inteiro.
            return content;
        }
        if (response == null || !response.containsKey("message")) return content;

        @SuppressWarnings("unchecked")
        Map<String, Object> msg = (Map<String, Object>) response.get("message");
        String translated = stripToolJson(asText(msg.get("content")));
        return translated == null || translated.trim().isEmpty() ? content : translated;
    }

    static class MethodInventory {
        final Set<String> allowed;
        final String promptBlock;

        MethodInventory(Set<String> allowed, String promptBlock) {
            this.allowed = allowed;
            this.promptBlock = promptBlock;
        }
    }

    /** Extrai de forma deterministica as referencias #{bean.metodo} do arquivo aberto. */
    MethodInventory buildMethodInventory(ChatRequest request) {
        if (request == null || !asksMethodsUsed(request.getPrompt())) return null;
        String content = request.getCurrentContent();
        if (content == null || content.trim().isEmpty()) return null;

        List<String> lines = new ArrayList<String>();
        Set<String> allowed = new LinkedHashSet<String>();
        String[] allLines = content.split("\\r?\\n");
        for (int i = 0; i < allLines.length; i++) {
            Matcher m = EL_REF.matcher(allLines[i]);
            while (m.find()) {
                String bean = m.group(1);
                String member = m.group(2);
                if (!looksLikeBean(bean)) continue; // variaveis de linha (var="funcionario") nao sao metodos
                lines.add("- " + bean + "." + member + " (linha " + (i + 1) + ")");
                allowed.add(member.toLowerCase(Locale.ROOT));
            }
        }
        if (lines.isEmpty()) return null;

        StringBuilder sb = new StringBuilder();
        sb.append("=== METODOS REFERENCIADOS NO ARQUIVO ABERTO (extração exata do codigo) ===\n");
        for (String line : lines) sb.append(line).append('\n');
        sb.append("REGRA ABSOLUTA: ao responder 'metodos utilizados', liste SOMENTE os metodos desta lista. ");
        sb.append("Nao cite metodos do Managed Bean que nao aparecam no arquivo aberto, mesmo que existam no bean. ");
        sb.append("Botoes com apenas outcome/f:param fazem navegacao e NAO chamam metodo: diga isso explicitamente. ");
        sb.append("Nao invente nomes como 'carregarFuncionarios' se o arquivo nao os contem.");
        return new MethodInventory(allowed, sb.toString().trim());
    }

    boolean asksMethodsUsed(String prompt) {
        if (prompt == null) return false;
        String p = prompt.toLowerCase(Locale.ROOT).replace("é", "e").replace("á", "a");
        boolean method = p.contains("metodo") || p.contains("metodos");
        boolean use = p.contains("utilizado") || p.contains("usado") || p.contains("chamado")
                || p.contains("referenciado") || p.contains("executado");
        return method && use;
    }

    /** Detecta pedidos imperativos de criar/alterar arquivos (ex.: "atualize o README.md"). */
    boolean asksFileChange(String prompt) {
        if (prompt == null) return false;
        String p = prompt.toLowerCase(Locale.ROOT)
                .replace("á", "a").replace("é", "e").replace("í", "i")
                .replace("ó", "o").replace("ú", "u");
        boolean verb = p.contains("atualize") || p.contains("atualizar")
                || p.contains("crie") || p.contains("criar")
                || p.contains("edite") || p.contains("editar")
                || p.contains("adicione") || p.contains("adicionar")
                || p.contains("corrija") || p.contains("corrigir")
                || p.contains("refatore") || p.contains("refatorar")
                || p.contains("renomeie") || p.contains("renomear")
                || p.contains("mova") || p.contains("mover")
                || p.contains("exclua") || p.contains("excluir")
                || p.contains("escreva") || p.contains("escrever")
                || p.contains("gere") || p.contains("gerar");
        boolean target = p.contains("readme") || p.contains("arquivo")
                || p.contains(".md") || p.contains(".java") || p.contains(".xhtml")
                || p.contains(".xml") || p.contains(".properties") || p.contains(".css")
                || p.contains(".sql") || p.contains(".json") || p.contains(".yml")
                || p.contains("pasta") || p.contains("diretorio");
        return verb && target;
    }

    private boolean looksLikeBean(String token) {
        if (token == null || token.isEmpty()) return false;
        if (Character.isUpperCase(token.charAt(0))) return true;
        return token.length() > 4 && token.matches(".*[A-Z].*");
    }

    /** Verdadeiro quando a resposta cita um metodo que nao esta no inventario do arquivo aberto. */
    boolean citesUnknownMethod(String answer, MethodInventory inventory,
                               List<Map<String, Object>> messages) {
        if (answer == null || inventory == null) return false;

        StringBuilder context = new StringBuilder();
        for (Map<String, Object> msg : messages) {
            if ("system".equals(msg.get("role"))) context.append(asText(msg.get("content"))).append('\n');
        }
        Set<String> declared = new HashSet<String>();
        Matcher decl = JAVA_METHOD_DECL.matcher(context.toString());
        while (decl.find()) declared.add(decl.group(1).toLowerCase(Locale.ROOT));

        Matcher qualified = Pattern.compile("\\b([A-Za-z_][A-Za-z0-9_]*)\\.([A-Za-z_][A-Za-z0-9_]*)\\b")
                .matcher(answer);
        while (qualified.find()) {
            String bean = qualified.group(1);
            String member = qualified.group(2).toLowerCase(Locale.ROOT);
            if (looksLikeBean(bean) && !inventory.allowed.contains(member)) return true;
        }

        Matcher backticks = Pattern.compile("`([^`]+)`").matcher(answer);
        while (backticks.find()) {
            String token = backticks.group(1).trim();
            if (token.contains("/") || token.contains("\\") || token.contains(".")) continue;
            Matcher word = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$").matcher(token);
            if (!word.find()) continue;
            String member = token.toLowerCase(Locale.ROOT);
            if (declared.contains(member) && !inventory.allowed.contains(member)) return true;
        }
        return false;
    }

    /**
     * Segunda rede de seguranca: se ha contexto de arquivo mas a resposta generica nao cita
     * nenhum caminho/identificador real do workspace, pede uma reescrita ancorada nos arquivos.
     */
    private String enforceGroundedAnswer(String content, ChatRequest request, String model,
                                         List<Map<String, Object>> messages) throws Exception {
        if (content == null || content.trim().isEmpty() || !hasFileContext(request)) return content;

        // Guarda especifica: a resposta nao pode inventar metodos que nao estao no arquivo aberto.
        MethodInventory methodInventory = buildMethodInventory(request);
        if (methodInventory != null && citesUnknownMethod(content, methodInventory, messages)) {
            String rewritten = rewriteWithInstruction(model, messages,
                    "Sua resposta anterior citou metodos que NAO estao no arquivo aberto. "
                    + methodInventory.promptBlock + "\n"
                    + "REESCREVA a resposta listando EXCLUSIVAMENTE os metodos acima, com o numero da linha. "
                    + "Nao mencione metodos do bean que nao aparecem no arquivo aberto, mesmo que existam. "
                    + "Se um botao nao tiver action/actionListener, diga explicitamente que ele nao chama metodo "
                    + "(pode ser apenas navegacao por outcome). Responda em Portugues do Brasil.");
            if (rewritten != null) return enforcePortuguese(rewritten, model, messages);
        }

        Set<String> files = new HashSet<String>();
        Set<String> identifiers = new HashSet<String>();
        collectContextTokens(messages, files, identifiers);

        String prose = proseOnly(content);
        if (!citesContext(prose, files, identifiers) && looksGenericAnswer(prose)) {
            String rewritten = rewriteWithInstruction(model, messages,
                    "Sua resposta anterior foi generica e nao citou nenhum arquivo real do workspace. "
                    + "REESCREVA-A usando OBRIGATORIAMENTE os arquivos lidos no contexto: cite caminhos reais "
                    + "e, quando souber a linha, use links markdown [nome](caminho/arquivo.ext#Llinha). "
                    + "Se a informacao nao estiver nos arquivos, diga explicitamente isso em relacao ao arquivo aberto. "
                    + "Nao use explicacoes genericas de manual. Responda em Portugues do Brasil.");
            if (rewritten != null) return enforcePortuguese(rewritten, model, messages);
        }
        return content;
    }

    /** Faz uma chamada extra pedindo a reescrita da resposta conforme uma instrucao especifica. */
    private String rewriteWithInstruction(String model, List<Map<String, Object>> messages,
                                          String instruction) throws Exception {
        List<Map<String, Object>> retry = new ArrayList<Map<String, Object>>(messages);
        retry.add(message("user", instruction));

        Map<String, Object> response;
        try {
            response = ollamaClient.chatOnce(model, retry, 0.1);
        } catch (Exception e) {
            // Reescrita opcional: falha aqui nao deve derrubar a resposta principal.
            return null;
        }
        if (response == null || !response.containsKey("message")) return null;

        @SuppressWarnings("unchecked")
        Map<String, Object> msg = (Map<String, Object>) response.get("message");
        String rewritten = stripToolJson(asText(msg.get("content")));
        return rewritten == null || rewritten.trim().isEmpty() ? null : rewritten;
    }

    private boolean hasFileContext(ChatRequest request) {
        if (request == null) return false;
        if (request.getCurrentPath() != null && !request.getCurrentPath().trim().isEmpty()) return true;
        String system = request.getSystem() == null ? "" : request.getSystem();
        String prompt = request.getPrompt() == null ? "" : request.getPrompt();
        return system.contains("ARQUIVO ABERTO NO EDITOR") || system.contains("ARQUIVOS RELACIONADOS")
                || prompt.contains("ARQUIVO ABERTO NO EDITOR");
    }

    /** Texto da resposta sem blocos de codigo, codigo inline e links (so a prosa). */
    private String proseOnly(String content) {
        if (content == null) return "";
        String prose = content.replaceAll("(?s)```.*?```", " ");
        prose = prose.replaceAll("`[^`]*`", " ");
        prose = prose.replaceAll("(?s)\\[[^\\]]*\\]\\([^\\)]*\\)", " ");
        return " " + prose.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ") + " ";
    }

    /** Coleta caminhos e identificadores realmente presentes no contexto enviado ao modelo. */
    void collectContextTokens(List<Map<String, Object>> messages, Set<String> files,
                              Set<String> identifiers) {
        StringBuilder all = new StringBuilder();
        for (Map<String, Object> msg : messages) {
            String role = asText(msg.get("role"));
            if ("system".equals(role) || "user".equals(role)) {
                all.append(asText(msg.get("content"))).append('\n');
            }
        }
        String text = all.toString();

        Matcher fileLine = Pattern.compile("--- arquivo:\\s*([^\\n]+?)\\s*---").matcher(text);
        while (fileLine.find()) addFile(files, fileLine.group(1));

        Matcher openFile = Pattern.compile("=== ARQUIVO ABERTO NO EDITOR ===\\s*\\n\\s*([^\\n]+)").matcher(text);
        while (openFile.find()) addFile(files, openFile.group(1));

        Matcher paths = Pattern.compile("([A-Za-z0-9_.-]+/)+[A-Za-z0-9_.-]+\\.[A-Za-z0-9]+").matcher(text);
        while (paths.find()) addFile(files, paths.group());

        Matcher codeBlocks = Pattern.compile("(?s)```[^\\n]*\\n(.*?)```").matcher(text);
        while (codeBlocks.find() && identifiers.size() < 500) {
            String block = codeBlocks.group(1);
            Matcher ids = Pattern.compile("\\b([A-Z][A-Za-z0-9_]{3,}|[a-z][A-Za-z0-9_]*[A-Z][A-Za-z0-9_]*)\\b").matcher(block);
            while (ids.find()) {
                String id = ids.group(1).toLowerCase(Locale.ROOT);
                if (!COMMON_CODE_WORDS.contains(id)) identifiers.add(id);
            }
        }
    }

    private void addFile(Set<String> files, String raw) {
        if (raw == null) return;
        String p = raw.trim().replace('\\', '/');
        if (p.isEmpty()) return;
        files.add(p.toLowerCase(Locale.ROOT));
        int i = p.lastIndexOf('/');
        if (i >= 0) files.add(p.substring(i + 1).toLowerCase(Locale.ROOT));
    }

    /** Verdadeiro quando a prosa cita algum caminho ou identificador que existe no contexto. */
    boolean citesContext(String prose, Set<String> files, Set<String> identifiers) {
        if (prose == null) return false;
        String lower = prose.toLowerCase(Locale.ROOT);
        for (String file : files) {
            if (file.length() >= 4 && lower.contains(file)) return true;
        }
        for (String id : identifiers) {
            if (id.length() >= 4 && (" " + lower + " ").contains(" " + id + " ")) return true;
        }
        return false;
    }

    /** Detecta respostas de "manual" que nao surgiram da leitura dos arquivos. */
    boolean looksGenericAnswer(String prose) {
        if (prose == null) return false;
        String lower = prose.toLowerCase(Locale.ROOT);
        String[] markers = { "it appears", "this structure is typical", "typical for a",
                "likely a", "here's a breakdown", "key components", "provided a list",
                "without more information", "parece que", "estrutura tipica", "provavelmente",
                "sem mais informacoes", "nao e possivel determinar" };
        int count = 0;
        for (String m : markers) if (lower.contains(m)) count++;
        return count >= 1 || lower.trim().length() > 1200;
    }

    /** Heuristica conservadora: so considera ingles quando ha muitos marcadores tipicos na prosa. */
    boolean looksEnglish(String text) {
        if (text == null) return false;
        // Remove blocos de codigo, codigo inline e links antes de analisar a prosa.
        String prose = text.replaceAll("(?s)```.*?```", " ");
        prose = prose.replaceAll("`[^`]*`", " ");
        prose = prose.replaceAll("(?s)\\[[^\\]]*\\]\\([^\\)]*\\)", " ");
        String lower = " " + prose.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ") + " ";

        String[] english = { " the ", " and ", " this ", " that ", " with ", " you ", " your ",
                " is ", " are ", " was ", " were ", " contains ", " includes ", " likely ",
                " directory ", " root ", " here ", " breakdown ", " components ", " typical ",
                " source ", " code ", " project ", " paths ", " files ", " response ", " provides " };
        String[] portuguese = { " o ", " a ", " os ", " as ", " e ", " este ", " esta ", " que ",
                " com ", " voc", " nao ", " para ", " do ", " da ", " em ", " arquivo ", " pasta ",
                " codigo ", " codigo", " projeto ", " resposta ", " diretorio ", " inclui ", " aqui " };

        int en = 0;
        for (String w : english) if (lower.contains(w)) en++;
        int pt = 0;
        for (String w : portuguese) if (lower.contains(w)) pt++;
        return en >= 4 && en > pt;
    }

    private String executeTool(String name, Object rawArgs, Consumer<String> onToolPath) {
        if (toolExecutor == null) return "Ferramentas indisponiveis.";
        return toolExecutor.execute(name, rawArgs, onToolPath);
    }

    /**
     * Decide se deve injetar o fallback de workspace: so quando ha ferramentas disponiveis,
     * a pergunta trata do projeto e o modelo PARECEU recusar por "falta de acesso a arquivos"
     * (ou respondeu vazio) em vez de usar as ferramentas.
     */
    boolean shouldInjectWorkspaceFallback(ChatRequest request, String content) {
        if (toolExecutor == null) return false;
        if (!looksLikeWorkspaceRequest(request)) return false;
        return looksLikeNoAccessRefusal(content) || content == null || content.trim().isEmpty();
    }

    /** Verdadeiro quando a solicitacao trata do projeto/workspace/codigo. */
    boolean looksLikeWorkspaceRequest(ChatRequest request) {
        if (request == null) return false;
        if (request.getCurrentPath() != null && !request.getCurrentPath().trim().isEmpty()) return true;
        String p = normalizeForMatch(request.getPrompt());
        if (p.isEmpty()) return false;
        String[] keywords = {
                "projeto", "workspace", "readme", "repositorio", "codigo-fonte", "codigo fonte",
                "estude", "estudar", "analise", "analisar", "documente", "documentar",
                "atualize", "atualizar", "estrutura", "modulo", "modulos", "pasta", "pastas",
                ".java", ".md", ".xml", ".xhtml", ".properties", ".json", ".yml", ".yaml",
                ".js", ".ts", ".py", ".html", ".css"};
        for (String k : keywords) {
            if (p.contains(k)) return true;
        }
        return false;
    }

    /** Detecta recusa do tipo "nao consigo acessar/ler arquivos" (pt-BR e en). */
    boolean looksLikeNoAccessRefusal(String content) {
        String c = normalizeForMatch(content);
        if (c.isEmpty()) return false;
        String[] patterns = {
                "nao consigo acessar", "nao consigo ler", "nao consigo interagir",
                "nao tenho acesso", "nao possuo acesso", "nao posso acessar",
                "nao tenho a capacidade", "nao tenho capacidade",
                "sou uma inteligencia artificial", "como uma inteligencia artificial",
                "fornecer o conteudo", "forneca o conteudo", "cole o conteudo",
                "compartilhe o conteudo", "envie o conteudo", "acesso ao sistema de arquivos",
                "acessar os arquivos", "acessar ou ler os arquivos",
                "can't access", "cannot access", "don't have access", "do not have access",
                "i'm an ai", "i am an ai", "no access to the file"};
        for (String s : patterns) {
            if (c.contains(s)) return true;
        }
        return false;
    }

    /** Le a arvore do workspace e alguns arquivos-chave para reancorar o modelo. */
    private String buildWorkspaceFallback(ChatRequest request) {
        if (toolExecutor == null) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("=== CONTEUDO REAL DO PROJETO (lido automaticamente pelo sistema) ===\n");
        sb.append("O sistema LEU o workspace abaixo. Use-o como fonte principal da resposta. ");
        sb.append("Se precisar de mais arquivos, use as ferramentas. ");
        sb.append("NAO diga que nao tem acesso a arquivos: o acesso ja foi concedido.\n\n");

        String tree = toolExecutor.execute("listar_arquivos", new HashMap<String, Object>(), null);
        if (tree != null) sb.append(tree).append('\n');

        List<String> candidates = new ArrayList<String>();
        if (request != null && request.getCurrentPath() != null && !request.getCurrentPath().trim().isEmpty()) {
            candidates.add(request.getCurrentPath());
        }
        for (String path : extractFilePaths(tree)) {
            if (isKeyFile(path) && !candidates.contains(path)) candidates.add(path);
        }

        int read = 0;
        for (String path : candidates) {
            if (read >= MAX_FALLBACK_FILES) break;
            String content;
            try {
                Map<String, Object> args = new HashMap<String, Object>();
                args.put("path", path);
                content = toolExecutor.execute("ler_arquivo", args, null);
            } catch (Exception e) {
                continue;
            }
            if (content == null || content.startsWith("Erro ao executar") || content.startsWith("Erro:")) continue;
            sb.append('\n').append(content).append('\n');
            read++;
        }
        return sb.toString();
    }

    /** Extrai os caminhos de arquivo da saida da ferramenta listar_arquivos ("file: <path>"). */
    private List<String> extractFilePaths(String tree) {
        List<String> paths = new ArrayList<String>();
        if (tree == null) return paths;
        for (String line : tree.split("\\r?\\n")) {
            String t = line.trim();
            if (t.startsWith("file:")) {
                String p = t.substring("file:".length()).trim();
                if (!p.isEmpty()) paths.add(p);
            }
        }
        return paths;
    }

    /** Arquivos-chave para o fallback (README, manifests e configs do projeto). */
    private boolean isKeyFile(String path) {
        if (path == null) return false;
        String lower = path.replace('\\', '/').toLowerCase(Locale.ROOT);
        String name = lower.substring(lower.lastIndexOf('/') + 1);
        if (lower.contains("/.") || name.startsWith(".")) return false;
        if (name.startsWith("readme") || name.endsWith(".md")) return true;
        String[] keys = {"pom.xml", "build.gradle", "build.gradle.kts", "settings.gradle", "package.json",
                "application.properties", "application.yml", "application.yaml", "go.mod", "cargo.toml",
                "requirements.txt", "dockerfile", "makefile", "composer.json", "gemfile"};
        for (String k : keys) {
            if (name.equals(k)) return true;
        }
        return false;
    }

    /** Minusculas e sem acentos, para comparacoes robustas de intencao/recusa. */
    static String normalizeForMatch(String s) {
        if (s == null) return "";
        String t = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
        return t.toLowerCase(Locale.ROOT);
    }

    private List<Map<String, Object>> buildOllamaMessages(ChatRequest request) {
        List<Map<String, Object>> result = new ArrayList<Map<String, Object>>();

        String system = request.getSystem() == null ? "" : request.getSystem();
        // Remove qualquer instrucao antiga de outro idioma enviada pelo cliente.
        system = system.replaceAll("(?i)LANGUAGE INSTRUCTION: Reply in English by default\\.?\\s*", "");
        // Diretiva de idioma no INICIO, para nao se perder em meio ao contexto de arquivos.
        String languageRule = "IDIOMA OBRIGATORIO: responda SEMPRE em Portugues do Brasil (pt-BR), "
                + "mesmo que a pergunta, o codigo, logs ou trechos estejam em ingles. "
                + "NUNCA responda em ingles. "
                + "Mantenha em ingles apenas identificadores, nomes de arquivos, comandos e literais de codigo.\n\n";
        system = languageRule + system;

        // Investigacao autonoma: le arquivos relacionados ao aberto ANTES de chamar o modelo.
        if (investigation != null) {
            String related = investigation.investigate(
                    request.getCurrentPath(), request.getCurrentContent(), request.getPrompt());
            if (related != null && !related.trim().isEmpty()) {
                system = system.trim().isEmpty() ? related : system + "\n\n" + related;
            }
        }

        // Memoria persistente do projeto (convencoes/decisoes) entra no contexto.
        if (projectMemoryService != null) {
            String memory = projectMemoryService.buildMemoryContext();
            if (memory != null && !memory.trim().isEmpty()) {
                system = system + "\n\n" + memory;
            }
        }

        // Quando o usuario pergunta "metodos utilizados", o inventario e extraido do proprio
        // arquivo aberto (EL #{bean.metodo}) para impedir invencoes a partir do bean.
        MethodInventory methodInventory = buildMethodInventory(request);
        if (methodInventory != null) {
            system = system.trim() + "\n\n" + methodInventory.promptBlock;
        }

        system = system.trim() + "\n\n"
                + "REGRA DE FERRAMENTAS: use APENAS as ferramentas disponiveis para listar/ler/criar/editar/renomear/excluir arquivos. "
                + "Se o usuario pedir para criar/atualizar/editar um arquivo, use a ferramenta de escrita apropriada e informe o caminho. "
                + "NUNCA escreva chamadas de ferramenta ou JSON bruto na resposta ao usuario. "
                + "A resposta final deve ser sempre texto/markdown em portugues do Brasil.";
        result.add(message("system", system));

        String mandatoryLanguage = "\n\n[INSTRUCAO OBRIGATORIA: escreva TODA a resposta em Portugues do Brasil (pt-BR). "
                + "Mesmo que esta mensagem esteja em ingles, a resposta deve ser em pt-BR.]";

        List<ChatMessage> messages = request.getMessages();
        if (messages == null || messages.isEmpty()) {
            String prompt = contextWindowManager.truncateSingle(request.getPrompt());
            Map<String, Object> userMsg = message("user", prompt);
            userMsg.put("content", asText(userMsg.get("content")) + mandatoryLanguage);
            result.add(userMsg);
            return result;
        }
        result.addAll(sanitizeClientMessages(messages));
        // Reforco final: a ultima mensagem do usuario recebe a ordem de idioma.
        for (int i = result.size() - 1; i >= 0; i--) {
            Map<String, Object> msg = result.get(i);
            if ("user".equals(msg.get("role"))) {
                msg.put("content", asText(msg.get("content")) + mandatoryLanguage);
                break;
            }
        }
        return result;
    }

    /** Mantido como fachada para testes: a regra vive em {@link ContextWindowManager}. */
    List<Map<String, Object>> sanitizeClientMessages(List<ChatMessage> messages) {
        return contextWindowManager.sanitize(messages);
    }

    private Map<String, Object> message(String role, String content) {
        Map<String, Object> msg = new HashMap<String, Object>();
        msg.put("role", role == null ? "user" : role);
        msg.put("content", content == null ? "" : content);
        return msg;
    }

    private String asText(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private List<String> extractCommands(String content) {
        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile(
                "```(?:cmd|shell|bash|sh|terminal)\\s*\\n(.*?)```",
                java.util.regex.Pattern.DOTALL);
        java.util.regex.Matcher matcher = pattern.matcher(content == null ? "" : content);

        java.util.List<String> commands = new java.util.ArrayList<String>();
        while (matcher.find()) {
            String block = matcher.group(1).trim();
            for (String line : block.split("\\n")) {
                line = line.trim();
                if (!line.isEmpty() && !line.startsWith("#")) {
                    commands.add(line);
                }
            }
        }
        return commands;
    }
}
