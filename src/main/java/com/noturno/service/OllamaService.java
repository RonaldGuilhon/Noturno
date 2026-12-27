package com.noturno.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.noturno.ai.client.OllamaClient;
import com.noturno.ai.context.ContextWindowManager;
import com.noturno.ai.tools.AgentTool;
import com.noturno.ai.tools.TodoWriteTool;
import com.noturno.ai.tools.ToolExecutor;
import com.noturno.config.OllamaConfig;
import com.noturno.docs.DocumentationService;
import com.noturno.model.ChatMessage;
import com.noturno.model.ChatRequest;
import com.noturno.model.ChatResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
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

    private static final int MAX_TOOL_ROUNDS = 25;

    /**
     * Modelos pequenos (ex.: qwen2.5-coder:7b) frequentemente escrevem a chamada de ferramenta
     * como COMANDO DE SHELL dentro de um bloco markdown, em vez de emitir tool_calls nativos:
     * <pre>```bash
     * open_file README.md
     * ```</pre>
     * Reconhecemos apenas nomes de ferramenta ESPECIFICOS do app (nunca comandos reais como
     * 'cat'/'ls'), para nao executar por engano uma sugestao de terminal que o usuario deveria rodar.
     */
    private static final Pattern SHELL_TOOL_BLOCK = Pattern.compile(
            "(?s)```(?:bash|sh|shell|console)?[ \\t]*\\n"
                    + "[ \\t]*(open_file|view_file|list_dir|read_file|abrir_no_editor|abrir_editor)"
                    + "[ \\t]+([^\\n`]+?)[ \\t]*\\n```");

    /**
     * Ferramentas visiveis no modo "architect": apenas LEITURA/ANALISE + planejamento.
     * Nenhuma ferramenta que altera o workspace e exposta, forcando o modelo a planejar.
     */
    private static final Set<String> ARCHITECT_TOOLS = new LinkedHashSet<String>(java.util.Arrays.asList(
            "list_dir", "view_file", "grep_search", "find_symbol", "open_file",
            "index_project", "search_symbols", "get_class_structure", "get_method_details",
            "get_method_references", "get_class_dependencies", "read_lints",
            "web_search", "web_fetch", "search_documentation", "todo_write", "attempt_completion"));

    /** Nomes da ferramenta de plano/tarefas (todo_write e aliases). */
    private static final Set<String> TODO_TOOL_NAMES = new LinkedHashSet<String>(java.util.Arrays.asList(
            "todo_write", "escrever_todos", "atualizar_tarefas", "write_todos"));

    /** Limite de arquivos-chave lidos no fallback automatico de workspace. */
    private static final int MAX_FALLBACK_FILES = 6;

    private static final Pattern EL_REF =
            Pattern.compile("#\\{\\s*([A-Za-z_][A-Za-z0-9_]*)\\.([A-Za-z_][A-Za-z0-9_]*)");

    /** "exit code: N" nas saidas de comandos (validacao real de testes/compilacao). */
    private static final Pattern EXIT_CODE = Pattern.compile("exit code:\\s*(-?\\d+)");

    private final OllamaConfig config;
    private final WorkspaceInvestigationService investigation;
    private final OllamaClient ollamaClient;
    private final ToolExecutor toolExecutor;
    private final ContextWindowManager contextWindowManager;
    private final ProjectMemoryService projectMemoryService;
    private final ProjectRulesService projectRulesService;
    private final ObjectMapper mapper = new ObjectMapper();

    /** Documentacao tecnica externa (injeccao opcional via setter para nao quebrar testes). */
    private DocumentationService documentationService;

    /** Construtor usado por testes (sem investigacao automatica nem Spring). */
    public OllamaService(OllamaConfig config) {
        this(config, null, new OllamaClient(config), null, new ContextWindowManager(), null, null);
    }

    @Autowired
    public OllamaService(OllamaConfig config, WorkspaceInvestigationService investigation,
                         OllamaClient ollamaClient, ToolExecutor toolExecutor,
                         ContextWindowManager contextWindowManager,
                         ProjectMemoryService projectMemoryService,
                         ProjectRulesService projectRulesService) {
        this.config = config;
        this.investigation = investigation;
        this.ollamaClient = ollamaClient;
        this.toolExecutor = toolExecutor;
        this.contextWindowManager = contextWindowManager;
        this.projectMemoryService = projectMemoryService;
        this.projectRulesService = projectRulesService;
    }

    @Autowired(required = false)
    public void setDocumentationService(DocumentationService documentationService) {
        this.documentationService = documentationService;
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

    /** Versao com a resposta final autoritativa (onFinal) e suporte a cancelamento. */
    public void streamChat(ChatRequest request, Consumer<String> onToken,
                           Consumer<String> onError, Consumer<String> onFinal,
                           Consumer<String> onToolPath, BooleanSupplier cancelled) {
        streamChat(request, onToken, onError, onFinal, onToolPath, null, cancelled);
    }

    /**
     * Streaming com eventos ricos de execucao (Fase 7): alem dos tokens, notifica
     * status, thinking, tool_call, tool_result, file_changed, approval_required e test_result.
     */
    public void streamChat(ChatRequest request, Consumer<String> onToken,
                           Consumer<String> onError, Consumer<String> onFinal,
                           Consumer<String> onToolPath, AgentTrace trace,
                           BooleanSupplier cancelled) {
        try {
            String answer = runAgent(request, onToken, onToolPath, trace, cancelled);
            onFinal.accept(answer);
        } catch (Exception e) {
            onError.accept("Erro ao comunicar com Ollama: " + e.getMessage());
        }
    }

    /** Chat nativo simples (sem ferramentas/agente). Usado para explicações automáticas. */
    public String chatPlain(String systemPrompt, String userPrompt) throws Exception {
        if (ollamaClient == null) throw new IllegalStateException("Ollama indisponível.");
        String model = resolveModel(new ChatRequest());
        List<Map<String, Object>> messages = new ArrayList<Map<String, Object>>();
        if (systemPrompt != null && !systemPrompt.trim().isEmpty()) {
            Map<String, Object> sys = new HashMap<String, Object>();
            sys.put("role", "system");
            sys.put("content", systemPrompt);
            messages.add(sys);
        }
        Map<String, Object> user = new HashMap<String, Object>();
        user.put("role", "user");
        user.put("content", userPrompt == null ? "" : userPrompt);
        messages.add(user);
        com.noturno.ai.client.OllamaClient.OllamaReply reply = ollamaClient.chatStream(model, messages, new ArrayList<Map<String, Object>>(), 0.2, null, null);
        String content = (reply == null) ? "" : reply.content;
        return content == null ? "" : content.trim();
    }

    /** Chamada nao-stream (usada pelo endpoint /chat e por testes). */
    public ChatResponse chat(ChatRequest request) {
        try {
            String answer = runAgent(request, null, null, null, null);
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
        return runAgent(request, onToken, onToolPath, null, cancelled);
    }

    /** Entrada do loop agentico com eventos ricos de execucao. */
    public String runAgentTask(ChatRequest request, Consumer<String> onToken,
                               Consumer<String> onToolPath, AgentTrace trace,
                               BooleanSupplier cancelled) throws Exception {
        return runAgent(request, onToken, onToolPath, trace, cancelled);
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
                            Consumer<String> onToolPath, AgentTrace trace,
                            BooleanSupplier cancelled) throws Exception {
        final AgentTrace events = trace == null ? AgentTrace.NOOP : trace;
        String model = resolveModel(request);
        String mode = normalizeMode(request);
        List<Map<String, Object>> messages = buildOllamaMessages(request);
        applyModeInstructions(mode, messages);
        List<Map<String, Object>> tools = toolsForMode(mode);
        boolean forcedFinal = false;
        boolean workspaceFallbackTried = false;
        boolean finalNudgeTried = false;
        boolean writeRetryTried = false;
        boolean writeExecuted = false;
        String lastToolSignature = null;

        // Registro real da execucao, usado no relatorio final e na correcao iterativa.
        final List<String> activity = new ArrayList<String>();
        final Set<String> toolsUsed = new LinkedHashSet<String>();
        final List<String> changedFiles = new ArrayList<String>();
        boolean testsRan = false, testsPassed = false, buildRan = false, buildPassed = false;
        int correctionNudges = 0;
        final int MAX_CORRECTION_NUDGES = 2;

        // Alem do aviso de caminho ja usado pelo chat, alimenta o painel de atividades
        // com file_changed / approval_required (toda notificacao = operacao real).
        Consumer<String> tracePath = path -> {
            if (onToolPath != null) onToolPath.accept(path);
            if (path == null) return;
            if (path.startsWith("proposal:")) {
                events.approvalRequired(path.substring("proposal:".length()), null);
            } else if (path.startsWith("open:")) {
                String p = path.substring("open:".length());
                if (!changedFiles.contains(p)) changedFiles.add(p);
                events.fileChanged(p);
            } else {
                if (!changedFiles.contains(path)) changedFiles.add(path);
                events.fileChanged(path);
            }
        };

        events.status("Analisando a solicitacao...");

        for (int round = 0; round < MAX_TOOL_ROUNDS; round++) {
            if (cancelled != null && cancelled.getAsBoolean()) return "";

            // No ultimo round retira as ferramentas e pede a resposta final em texto.
            if (round == MAX_TOOL_ROUNDS - 1 && !forcedFinal) {
                forcedFinal = true;
                tools = new ArrayList<Map<String, Object>>();
                events.status("Gerando a resposta final...");
                messages.add(controlMessage(
                        "Agora produza a resposta final a pergunta original em portugues, usando apenas texto e markdown. "
                        + "Nao use ferramentas e NAO escreva JSON de chamada de ferramenta."));
            }

            // IMPORTANTE: as rodadas intermediarias NAO sao transmitidas ao vivo. Antes, cada rodada
            // (inclusive as que so chamavam ferramentas) enviava tokens ao chat, e o cliente acumulava
            // o texto de TODAS as rodadas na mesma bolha - parecia um "loop", com a resposta
            // duplicada/repetida. Agora bufferizamos a rodada e so emitimos a resposta final, uma vez.
            OllamaClient.OllamaReply reply = ollamaClient.chatStream(
                    model, messages, tools, 0.2, null, thought -> events.thinking(thought), cancelled);
            String content = reply.content;
            List<Map<String, Object>> toolCalls = reply.toolCalls;
            if (toolCalls == null) toolCalls = new ArrayList<Map<String, Object>>();

            // Alguns modelos escrevem a chamada como TEXTO (ex.: {"name":"list_dir","arguments":{}}).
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
                // IMPORTANTE: so faz sentido quando NENHUMA ferramenta foi usada ainda (o modelo
                // recusou sem tentar ler). Depois que o modelo ja leu o workspace, reinjetar o
                // bundle como nova mensagem do usuario faz o modelo responder AO BUNDLE em vez da
                // pergunta (sintoma: "Estou pronto para ajudar... forneca sua solicitacao").
                if (!workspaceFallbackTried && !forcedFinal && toolsUsed.isEmpty()
                        && shouldInjectWorkspaceFallback(request, content)) {
                    workspaceFallbackTried = true;
                    String bundle = buildWorkspaceFallback(request);
                    if (bundle != null && !bundle.trim().isEmpty()) {
                        messages.add(message("user", bundle));
                        messages.add(controlMessage(
                                "Com base no conteudo REAL do projeto acima, atenda a solicitacao do usuario. "
                                + "Se precisar de mais arquivos ou precisar alterar algo, use as ferramentas "
                                + "(list_dir, view_file, grep_search, write_to_file, str_replace, "
                                + "create_dir, rename_file, move_file, delete_file). "
                                + "O acesso ao workspace JA foi concedido pelo sistema: "
                                + "NUNCA responda que nao tem acesso a arquivos ou que precisa que o usuario os forneca."));
                        continue;
                    }
                }

                // Ferramentas ja rodaram, mas a rodada terminou sem texto util (vazia) ou com uma
                // suposta recusa: pede UMA vez a resposta final em texto, sem reinjetar contexto.
                boolean unusableText = content == null || content.trim().isEmpty()
                        || looksLikeNoAccessRefusal(content);
                if (unusableText && !forcedFinal && !toolsUsed.isEmpty() && !finalNudgeTried) {
                    finalNudgeTried = true;
                    messages.add(controlMessage(
                            "Os resultados reais das ferramentas acima ja contem o que voce precisa. "
                            + "Responda AGORA a pergunta original do usuario em texto/markdown, em portugues "
                            + "do Brasil, usando esses resultados. Nao chame ferramentas e nao peca "
                            + "informacoes adicionais ao usuario."));
                    continue;
                }

                // Se o usuario pediu alteracao de arquivo mas o modelo nao usou nenhuma
                // ferramenta de escrita, insiste UMA vez com instrucao explicita.
                if (!writeRetryTried && !writeExecuted && !forcedFinal
                        && asksFileChange(request.getPrompt())) {
                    writeRetryTried = true;
                    messages.add(message("assistant", content == null ? "" : content));
                    messages.add(controlMessage(
                            "Voce ainda NAO alterou nenhum arquivo. Use AGORA uma ferramenta de escrita "
                            + "(write_to_file ou str_replace) com o conteudo COMPLETO do arquivo. "
                            + "Nao responda apenas com o conteudo no chat. "
                            + "Se realmente nao for possivel, explique o motivo tecnico."));
                    continue;
                }

                // Resposta final: limpa JSON de ferramenta vazado e entrega uma unica vez
                // (evita texto duplicado). O ancoramento no contexto real do projeto e feito
                // ANTES da resposta, injetando o inventario/arquivos no prompt (buildOllamaMessages),
                // em vez de reescrever a resposta depois - reescrever via segunda chamada e fragil
                // com modelos pequenos e fazia o modelo ecoar a instrucao.
                String answer = withReport(stripToolJson(content), activity, toolsUsed, changedFiles,
                        testsRan, testsPassed, buildRan, buildPassed);
                emit(answer, onToken);
                return answer;
            }

            if (forcedFinal) {
                // Ultima rodada: ignora chamadas pendentes e entrega so o texto limpo.
                String clean = stripToolJson(content);
                if (clean.trim().isEmpty()) {
                    clean = "Conclui a investigacao, mas nao consegui gerar a resposta final. Tente novamente.";
                }
                clean = withReport(clean, activity, toolsUsed, changedFiles,
                        testsRan, testsPassed, buildRan, buildPassed);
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
                messages.add(controlMessage(
                        "Voce repetiu as mesmas ferramentas sem progresso. "
                        + "Agora responda a pergunta original em portugues, usando apenas texto/markdown, "
                        + "e informe o que ja foi feito. Nao use ferramentas."));
                continue;
            }
            lastToolSignature = signature;

            // Mantem a mensagem do assistant com os tool_calls no formato exato da doc do Ollama
            // ({"function":{"name","arguments"}} - sem o campo "id").
            Map<String, Object> assistant = new HashMap<String, Object>();
            assistant.put("role", "assistant");
            assistant.put("content", content == null ? "" : content);
            assistant.put("tool_calls", toolCallsForApi(toolCalls));
            messages.add(assistant);

            String roundFailure = null;
            for (Map<String, Object> call : toolCalls) {
                @SuppressWarnings("unchecked")
                Map<String, Object> fn = (Map<String, Object>) call.get("function");
                String name = fn == null ? "" : asText(fn.get("name"));
                Object rawArgs = fn == null ? null : fn.get("arguments");
                if (name == null || name.trim().isEmpty()) continue;

                toolsUsed.add(name);
                events.status("Executando ferramenta: " + name);
                events.toolCall(name, argsToText(rawArgs));

                String result = executeTool(name, rawArgs, tracePath);
                if (toolExecutor != null) {
                    AgentTool executed = toolExecutor.getRegistry().get(name);
                    if (executed != null && executed.requiresApproval()) writeExecuted = true;
                }

                events.toolResult(name, result);
                activity.add(name + ": " + firstLine(result));

                // Plano vivo: quando o agente atualiza a lista de tarefas, notifica a IDE
                // (o painel do chat exibe o plano, como no TRAE).
                if (name != null && TODO_TOOL_NAMES.contains(name.trim().toLowerCase(Locale.ROOT))) {
                    String todos = TodoWriteTool.currentTodos();
                    if (todos != null && !todos.trim().isEmpty()) events.todo(todos);
                }

                // attempt_completion: o modelo declara a tarefa concluida e entrega o resultado final.
                // Encerra o loop agentico e devolve o texto ao usuario (sem novas rodadas de ferramenta).
                if (isCompletionTool(name)) {
                    String finalAnswer = withReport(result, activity, toolsUsed, changedFiles,
                            testsRan, testsPassed, buildRan, buildPassed);
                    emit(finalAnswer, onToken);
                    return finalAnswer;
                }

                // Validacao por resultado REAL da ferramenta (nao pela afirmacao do modelo).
                String failure = failureKind(name, result);
                if ("test".equals(failure)) {
                    testsRan = true;
                    testsPassed = validationPassed(result);
                    if (!testsPassed) roundFailure = name;
                    events.testResult(summaryOfValidation(name, result));
                } else if ("build".equals(failure)) {
                    buildRan = true;
                    buildPassed = validationPassed(result);
                    if (!buildPassed) roundFailure = name;
                    events.testResult(summaryOfValidation(name, result));
                }

                // Resultado da ferramenta no formato esperado pelo Ollama (/api/chat): a doc usa
                // "tool_name" (nome da ferramenta executada) para informar o modelo da origem do
                // resultado - "tool_call_id" nao e um campo documentado e seria ignorado.
                Map<String, Object> toolMsg = new HashMap<String, Object>();
                toolMsg.put("role", "tool");
                toolMsg.put("tool_name", name);
                toolMsg.put("content", result);
                messages.add(toolMsg);
            }

            // Correcao iterativa dirigida por erro: apos uma validacao que falhou, orienta o
            // modelo a corrigir os arquivos e validar de novo (limitado a MAX_CORRECTION_NUDGES).
            if (roundFailure != null && correctionNudges < MAX_CORRECTION_NUDGES) {
                correctionNudges++;
                events.status("Analisando falhas e corrigindo...");
                messages.add(controlMessage(
                        "A ultima validacao (testes/compilacao) FALHOU. Analise a saida real mostrada acima, "
                        + "localize os arquivos responsaveis, corrija com as ferramentas de edicao e "
                        + "execute a validacao novamente para confirmar. "
                        + "Se nao for possivel corrigir automaticamente, explique o motivo tecnico."));
            }
        }
        return "Nao foi possivel concluir a investigacao automatica do workspace.";
    }

    /** Junta ao texto final um relatorio compacto baseado nos resultados reais da execucao. */
    private String withReport(String answer, List<String> activity, Set<String> toolsUsed,
                              List<String> changedFiles, boolean testsRan, boolean testsPassed,
                              boolean buildRan, boolean buildPassed) {
        boolean producedWork = !changedFiles.isEmpty() || testsRan || buildRan;
        if (!producedWork || activity.isEmpty()) return answer;
        StringBuilder sb = new StringBuilder(answer == null ? "" : answer);
        sb.append("\n\n---\n**Relatorio de execucao do agente**\n");
        sb.append("- Ferramentas executadas: ").append(toolsUsed.size())
                .append(join(toolsUsed)).append('\n');
        sb.append("- Arquivos alterados: ");
        if (changedFiles.isEmpty()) {
            sb.append("nenhum");
        } else {
            sb.append(changedFiles.size()).append(" (").append(join(changedFiles)).append(")");
        }
        sb.append('\n');
        if (testsRan) sb.append("- Testes: ").append(testsPassed ? "PASSARAM" : "FALHARAM").append('\n');
        if (buildRan) sb.append("- Compilacao: ").append(buildPassed ? "OK" : "FALHOU").append('\n');
        return sb.toString();
    }

    /** Indica se a ferramenta e a de conclusao de tarefa (attempt_completion e aliases). */
    private boolean isCompletionTool(String name) {
        if (name == null) return false;
        String n = name.trim().toLowerCase(Locale.ROOT);
        return "attempt_completion".equals(n) || "concluir_tarefa".equals(n)
                || "finalizar_tarefa".equals(n) || "task_done".equals(n);
    }

    /** Normaliza o modo de execucao ("chat", "agent", "architect"); ausente = "agent". */
    private String normalizeMode(ChatRequest request) {
        if (request == null || request.getMode() == null) return "agent";
        String m = request.getMode().trim().toLowerCase(Locale.ROOT);
        if (m.isEmpty()) return "agent";
        if ("plan".equals(m) || "planner".equals(m) || "arquiteto".equals(m)) return "architect";
        if ("conversa".equals(m) || "conversation".equals(m)) return "chat";
        if ("chat".equals(m) || "agent".equals(m) || "architect".equals(m)) return m;
        return "agent";
    }

    /** Ferramentas expostas ao modelo conforme o modo (estilo TRAE). */
    private List<Map<String, Object>> toolsForMode(String mode) {
        if (toolExecutor == null) return new ArrayList<Map<String, Object>>();
        List<Map<String, Object>> all = toolExecutor.getRegistry().definitions();
        if ("chat".equals(mode)) return new ArrayList<Map<String, Object>>();
        if ("architect".equals(mode)) {
            List<Map<String, Object>> filtered = new ArrayList<Map<String, Object>>();
            for (Map<String, Object> def : all) {
                if (ARCHITECT_TOOLS.contains(definitionName(def))) filtered.add(def);
            }
            return filtered;
        }
        return all;
    }

    @SuppressWarnings("unchecked")
    private static String definitionName(Map<String, Object> def) {
        if (def == null) return "";
        Object fn = def.get("function");
        if (!(fn instanceof Map)) return "";
        Object name = ((Map<String, Object>) fn).get("name");
        return name == null ? "" : String.valueOf(name);
    }

    /** Ajusta o system prompt conforme o modo (ex.: arquiteto apenas planeja). */
    private void applyModeInstructions(String mode, List<Map<String, Object>> messages) {
        if ("architect".equals(mode)) {
            appendToSystem(messages,
                    "MODO ARQUITETO: voce apenas ANALISA e PLANEJA. Nao crie, edite, mova nem exclua arquivos. "
                    + "Leia o que precisar e registre um plano numerado com a ferramenta todo_write; "
                    + "descreva a abordagem e os arquivos afetados. Aguarde aprovacao humana antes de qualquer alteracao.");
        }
    }

    /** Acrescenta texto ao final da mensagem de sistema (role "system") da lista. */
    @SuppressWarnings("unchecked")
    private void appendToSystem(List<Map<String, Object>> messages, String extra) {
        if (messages == null || extra == null) return;
        for (Map<String, Object> msg : messages) {
            Object role = msg.get("role");
            if (role != null && "system".equals(String.valueOf(role))) {
                Object content = msg.get("content");
                msg.put("content", (content == null ? "" : String.valueOf(content)) + "\n\n" + extra);
                return;
            }
        }
    }

    /** Classifica o resultado: retorna "test", "build" ou null quando nao e uma validacao que falhou. */
    private String failureKind(String name, String result) {
        if (name == null || result == null) return null;
        String n = name.toLowerCase(Locale.ROOT);
        boolean isTest = n.contains("teste") || n.contains("test");
        boolean isBuild = n.contains("compil") || n.contains("build") || n.contains("package");
        if (!isTest && !isBuild) return null;
        if (validationPassed(result)) return null;
        return isTest ? "test" : "build";
    }

    /** Resultado real de uma validacao: exit code 0 ou o marcador textual de sucesso dos testes. */
    private boolean validationPassed(String result) {
        if (result == null) return false;
        if (result.contains("TODOS PASSARAM")) return true;
        if (result.contains("FALHOU") || result.contains("BUILD FAILURE") || result.contains("COMPILATION ERROR")) {
            return false;
        }
        Matcher m = EXIT_CODE.matcher(result);
        if (m.find()) {
            try {
                return Integer.parseInt(m.group(1)) == 0;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return false;
    }

    private String summaryOfValidation(String name, String result) {
        String line = firstLine(result);
        return name + ": " + (validationPassed(result) ? "OK" : "FALHOU")
                + (line.isEmpty() ? "" : " (" + line + ")");
    }

    /** Primeira linha nao vazia da saida, truncada, para resumos do painel de atividades. */
    private String firstLine(String text) {
        if (text == null) return "";
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.trim();
            if (!line.isEmpty()) return line.length() > 160 ? line.substring(0, 160) + "..." : line;
        }
        return "";
    }

    private String argsToText(Object rawArgs) {
        if (rawArgs == null) return "";
        if (rawArgs instanceof Map) {
            try {
                return mapper.writeValueAsString(rawArgs);
            } catch (Exception e) {
                return String.valueOf(rawArgs);
            }
        }
        return String.valueOf(rawArgs);
    }

    private static String join(java.util.Collection<String> items) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        for (String s : items) {
            sb.append(i++ == 0 ? "" : ", ").append(s);
        }
        return sb.length() == 0 ? "" : " (" + sb.toString() + ")";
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

        // (A) Chamadas escritas como comando de shell dentro de bloco markdown (ver SHELL_TOOL_BLOCK).
        Matcher shellMatcher = SHELL_TOOL_BLOCK.matcher(text);
        while (shellMatcher.find()) {
            String name = shellMatcher.group(1);
            String arg = shellMatcher.group(2).trim();
            arg = arg.replaceAll("^[\"']", "").replaceAll("[\"']$", "");
            Map<String, Object> args = new HashMap<String, Object>();
            args.put("path", arg);
            Map<String, Object> fnMap = new HashMap<String, Object>();
            fnMap.put("name", name);
            fnMap.put("arguments", args);
            Map<String, Object> call = new HashMap<String, Object>();
            call.put("id", "shell-" + out.size());
            call.put("function", fnMap);
            out.add(call);
            ranges.add(new int[] { shellMatcher.start(), shellMatcher.end() });
        }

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

        // Funde os dois tipos de intervalo (shell + JSON) por posicao antes de remover em ordem
        // reversa - assim os deslocamentos nao corrompem os indices.
        ranges.sort((a, b) -> Integer.compare(a[0], b[0]));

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

    /** tool_calls no formato exato da doc do Ollama: apenas {"function":{"name","arguments"}}. */
    private static List<Map<String, Object>> toolCallsForApi(List<Map<String, Object>> toolCalls) {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        if (toolCalls == null) return out;
        for (Map<String, Object> call : toolCalls) {
            Object fnObj = call.get("function");
            if (!(fnObj instanceof Map)) continue;
            Map<?, ?> fn = (Map<?, ?>) fnObj;
            Map<String, Object> wireFn = new HashMap<String, Object>();
            wireFn.put("name", fn.get("name"));
            wireFn.put("arguments", fn.get("arguments"));
            Map<String, Object> wire = new HashMap<String, Object>();
            wire.put("function", wireFn);
            out.add(wire);
        }
        return out;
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
                || p.contains("gere") || p.contains("gerar")
                // Verbos imperativos de implementacao: antes "implemente todas as melhorias"
                // nao disparava o gatilho, e o modelo entregava so uma confirmacao sem executar
                // nenhuma ferramenta de escrita.
                || p.contains("implemente") || p.contains("desenvolva");
        boolean target = p.contains("readme") || p.contains("arquivo")
                || p.contains(".md") || p.contains(".java") || p.contains(".xhtml")
                || p.contains(".xml") || p.contains(".properties") || p.contains(".css")
                || p.contains(".sql") || p.contains(".json") || p.contains(".yml")
                || p.contains("pasta") || p.contains("diretorio")
                || p.contains("melhoria") || p.contains("projeto") || p.contains("sistema");
        return verb && target;
    }

    private boolean looksLikeBean(String token) {
        if (token == null || token.isEmpty()) return false;
        if (Character.isUpperCase(token.charAt(0))) return true;
        return token.length() > 4 && token.matches(".*[A-Z].*");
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

    /**
     * Detecta quando o modelo NAO fez o trabalho: recusa por "falta de acesso a arquivos"
     * (pt-BR e en) ou afirma, de forma seca, que um arquivo/pasta nao existe. Nos dois casos
     * o remedio e o mesmo: injetar o conteudo real do workspace e reenviar.
     *
     * <p>IMPORTANTE (evita falso positivo): uma explicacao real costuma citar frases como
     * "o metodo retorna null quando o arquivo nao existe". Por isso a negacao de existencia
     * so conta como recusa quando a resposta e CURTA, NAO traz bloco de codigo e cita um
     * artefato do projeto. Sem esses limites, qualquer resposta normal disparava o fallback,
     * que reinjetava o contexto e fazia o modelo responder ao bundle em vez da pergunta.</p>
     */
    boolean looksLikeNoAccessRefusal(String content) {
        String c = normalizeForMatch(content);
        if (c.isEmpty()) return false;
        // Recusa explicita por falta de acesso/por ser uma IA: sempre conta.
        String[] refusal = {
                "nao consigo acessar", "nao consigo ler", "nao consigo interagir",
                "nao tenho acesso", "nao possuo acesso", "nao posso acessar",
                "nao tenho a capacidade", "nao tenho capacidade",
                "sou uma inteligencia artificial", "como uma inteligencia artificial",
                "fornecer o conteudo", "forneca o conteudo", "cole o conteudo",
                "compartilhe o conteudo", "envie o conteudo", "acesso ao sistema de arquivos",
                "acessar os arquivos", "acessar ou ler os arquivos",
                "can't access", "cannot access", "don't have access", "do not have access",
                "i'm an ai", "i am an ai", "no access to the file"};
        for (String s : refusal) {
            if (c.contains(s)) return true;
        }
        // Negacao seca de existencia (ex.: "o README nao existe"): exige resposta curta,
        // sem bloco de codigo e citando um artefato - assim uma explicacao normal nao dispara.
        if (c.contains("```") || c.length() > 400 || !mentionsArtifact(c)) return false;
        String[] denial = {
                "nao existe", "nao existem", "nao encontrado", "nao foi encontrado",
                "nao encontrei", "nao localizei", "nao consegui encontrar",
                "nao ha nenhum arquivo", "nao ha nenhuma pasta",
                "does not exist", "do not exist", "not found", "no such file",
                "couldn't find", "could not find"};
        for (String s : denial) {
            if (c.contains(s)) return true;
        }
        return false;
    }

    /** Verdadeiro quando o texto normalizado cita um artefato do projeto (arquivo/pasta/classe). */
    private static boolean mentionsArtifact(String normalized) {
        String[] arts = {
                "arquivo", "pasta", "diretorio", "readme", "repositorio", "workspace",
                "projeto", "classe", "modulo",
                "file", "folder", "directory",
                ".java", ".md", ".xml", ".py", ".js", ".ts", ".html", ".css", ".json",
                ".yml", ".yaml", ".properties", ".sql", ".kt", ".rs", ".go"};
        for (String a : arts) {
            if (normalized.contains(a)) return true;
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

        String tree = toolExecutor.execute("list_dir", new HashMap<String, Object>(), null);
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
                content = toolExecutor.execute("view_file", args, null);
            } catch (Exception e) {
                continue;
            }
            if (content == null || content.startsWith("Erro ao executar") || content.startsWith("Erro:")) continue;
            sb.append('\n').append(content).append('\n');
            read++;
        }
        return sb.toString();
    }

    /**
     * Extrai os caminhos de arquivo da saida da ferramenta list_dir. Cada linha de arquivo
     * segue o formato TRAE {@code [FILE] nome  (caminho/relativo)} e cada pasta
     * {@code [DIR] nome/  (caminho/relativo)}; o caminho real fica entre parenteses.
     */
    private List<String> extractFilePaths(String tree) {
        List<String> paths = new ArrayList<String>();
        if (tree == null) return paths;
        for (String line : tree.split("\\r?\\n")) {
            String t = line.trim();
            if (!t.startsWith("[FILE]")) continue;
            int open = t.lastIndexOf('(');
            int close = t.lastIndexOf(')');
            if (open < 0 || close <= open) continue;
            String p = t.substring(open + 1, close).trim().replace('\\', '/');
            if (!p.isEmpty() && !paths.contains(p)) paths.add(p);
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

    /** Nome do projeto aberto = ultimo segmento da pasta do workspace (ex.: C:\...\MeuProjeto -> MeuProjeto). */
    private static String projectNameFromRoot(String root) {
        if (root == null) return "";
        String r = root.replace('\\', '/');
        while (r.endsWith("/")) r = r.substring(0, r.length() - 1);
        int i = r.lastIndexOf('/');
        String name = i >= 0 ? r.substring(i + 1) : r;
        return name == null ? "" : name.trim();
    }

    /**
     * Bloco de identidade do projeto, colocado no inicio do prompt para ancorar a resposta.
     * Quando o caminho do workspace e conhecido, declara o nome real do projeto e proibe
     * que o modelo invente um nome. Retorna "" quando nao ha caminho informado.
     */
    private static String buildProjectIdentity(ChatRequest request) {
        if (request == null) return "";
        String root = request.getWorkspaceRoot();
        String name = projectNameFromRoot(root);
        if (name.isEmpty()) return "";
        return "PROJETO ABERTO NA IDE: \"" + name + "\" (pasta " + root + "). "
                + "Se o usuario perguntar o nome do projeto, responda exatamente \"" + name + "\". "
                + "NUNCA invente nomes de projeto, pastas, arquivos ou valores: use apenas o que estiver "
                + "neste contexto; se a informacao nao estiver presente, diga que nao sabe.\n\n";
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
        // Identidade do projeto no TOPO ABSOLUTO do prompt: modelos pequenos tendem a
        // inventar o nome do projeto quando ele so aparece no meio do contexto.
        String identityRule = buildProjectIdentity(request);
        // Visao geral automatica do projeto (nome, raiz, estrutura de topo, tecnologia):
        // como o TRAE, o modelo sempre sabe qual workspace esta aberto, mesmo sem arquivo no editor.
        StringBuilder overview = new StringBuilder();
        if (investigation != null) {
            String ov = investigation.projectOverview();
            if (ov != null && !ov.trim().isEmpty()) overview.append(ov).append("\n\n");
        }
        system = identityRule + overview.toString() + languageRule + system;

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

        // Regras do projeto (.noturno/rules): prioridade sobre preferencias gerais do modelo.
        if (projectRulesService != null) {
            String rules = projectRulesService.buildRulesContext();
            if (rules != null && !rules.trim().isEmpty()) {
                system = system + "\n\n" + rules;
            }
        }

        // Documentacao tecnica externa cadastrada na IDE: trechos relevantes como contexto.
        if (documentationService != null) {
            try {
                String docs = documentationService.buildContextBlock(
                        request.getWorkspaceRoot(), request.getCurrentPath(), request.getPrompt());
                if (docs != null && !docs.trim().isEmpty()) {
                    system = system + "\n\n" + docs;
                }
            } catch (Exception ignored) {
                // documentacao e um enriquecimento opcional: nunca deve quebrar o chat.
            }
        }

        // Quando o usuario pergunta "metodos utilizados", o inventario e extraido do proprio
        // arquivo aberto (EL #{bean.metodo}) para impedir invencoes a partir do bean.
        MethodInventory methodInventory = buildMethodInventory(request);
        if (methodInventory != null) {
            system = system.trim() + "\n\n" + methodInventory.promptBlock;
        }

        system = system.trim() + "\n\n"
                + "CONTEXTO LOCAL: voce e um assistente local rodando dentro do workspace do proprio usuario/desenvolvedor. "
                + "Quando o usuario pedir credenciais ou configuracoes do projeto (banco de dados, usuario/senha, URL, tokens locais), "
                + "procure e leia os arquivos reais de configuracao no workspace (ex.: persistence.xml, hibernate.cfg.xml, "
                + "application.properties, application.yml, .env, context.xml, web.xml, pom.xml, classes de conexao) e reporte o que encontrar. "
                + "Nao invente valores e nao recuse por seguranca quando a solicitacao for sobre arquivos locais do proprio projeto.\n\n"
                + "REGRA DE FERRAMENTAS: use APENAS as ferramentas disponiveis para navegar, ler e alterar o projeto. "
                + "Principais: list_dir (listar), view_file (ler), grep_search (buscar), write_to_file (criar/sobrescrever), "
                + "str_replace (editar trecho), create_dir (criar pasta), rename_file, move_file e delete_file. "
                + "Se o usuario pedir para criar/atualizar/editar um arquivo, use a ferramenta de escrita apropriada e informe o caminho. "
                + "FERRAMENTAS NAO SAO COMANDOS DE SHELL: para ler/abrir um arquivo NAO escreva 'open_file README.md', "
                + "'view_file README.md' nem nada parecido em bloco ```bash``` ou como texto. Invoque a ferramenta pelo "
                + "mecanismo de ferramentas; blocos ```bash``` servem somente para comandos de terminal que o usuario deve rodar. "
                + "Ao concluir a tarefa, entregue a resposta final em texto; nao chame ferramentas desnecessariamente. "
                + "NUNCA escreva chamadas de ferramenta ou JSON bruto na resposta ao usuario. "
                + "A resposta final deve ser sempre texto/markdown em portugues do Brasil.";
        result.add(message("system", system));

        // A regra de idioma vive no system acima. NAO injetar instrucoes imperativas no corpo
        // da mensagem do usuario: modelos pequenos tendem a RESPONDER a propria instrucao em
        // vez da pergunta (ex.: responder a "errado" com "Entendido. Todas as respostas futuras
        // serao em pt-BR"). Por isso o texto do usuario e enviado intacto.
        List<ChatMessage> messages = request.getMessages();
        if (messages == null || messages.isEmpty()) {
            result.add(message("user", contextWindowManager.truncateSingle(request.getPrompt())));
            return result;
        }
        result.addAll(sanitizeClientMessages(messages));
        return result;
    }

    /**
     * Mensagem de controle interna do loop agentico (NAO e a fala do usuario). O prefixo
     * deixa explicito que a mensagem e uma diretiva do sistema, para o modelo nao confundi-la
     * com a solicitacao nem responder/ecoar a instrucao.
     */
    private Map<String, Object> controlMessage(String text) {
        return message("user",
                "[INSTRUCAO INTERNA DO SISTEMA - NAO E UMA MENSAGEM DO USUARIO. "
                + "Nao responda, nao confirme e nao repita esta instrucao; apenas siga-a em silencio "
                + "e continue a tarefa]\n" + text);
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
