package com.noturno.desktop;

import javafx.application.Application;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.util.Duration;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.ImageView;
import javafx.scene.text.Text;
import javafx.scene.text.TextAlignment;
import javafx.scene.text.TextFlow;
import javafx.scene.web.WebEngine;
import javafx.scene.web.WebView;
import javafx.concurrent.Worker;
import netscape.javascript.JSObject;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.MouseEvent;
import javafx.scene.Cursor;
import javafx.scene.layout.*;
import javafx.scene.shape.SVGPath;
import javafx.scene.shape.Rectangle;
import javafx.scene.paint.Color;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.stage.Window;
import javafx.stage.WindowEvent;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * IDE desktop (JavaFX) estilo VS Code.
 * Chat integrado ao Ollama via backend local (/api/chat).
 */
public class NoturnoDesktop extends Application {

    private static final class EditorWidget {
        final WebView webView;
        final WebEngine engine;
        final String path;
        final boolean markdown;
        final StackPane stack;
        final ScrollPane mdScroll;
        final VBox mdBox;
        final ToggleButton viewModeBtn;
        String lastText = "";
        volatile String originalText = "";
        volatile String currentText = "";
        volatile String selectedText = "";
        volatile int caretLine = 1;
        volatile int caretCol = 1;
        volatile int selStartLine = 1;
        volatile int selStartCol = 1;
        volatile int selEndLine = 1;
        volatile int selEndCol = 1;
        volatile boolean ready = false;
        volatile boolean dirty = false;
        volatile int pendingLine = 0;
        volatile boolean markdownPreviewMode = false;
        // Referencia FORTE ao bridge Java->JS. O WebKit so mantem uma referencia
        // fraca ao objeto passado em setMember; sem guardar aqui, o bridge e
        // coletado pelo GC e as chamadas javaBridge.onHover(...) param de
        // funcionar (o tooltip so abria na primeira vez).
        volatile EditorBridge bridge;

        EditorWidget(WebView webView, WebEngine engine, String path, boolean markdown,
                     StackPane stack, ScrollPane mdScroll, VBox mdBox, ToggleButton viewModeBtn) {
            this.webView = webView;
            this.engine = engine;
            this.path = path;
            this.markdown = markdown;
            this.stack = stack;
            this.mdScroll = mdScroll;
            this.mdBox = mdBox;
            this.viewModeBtn = viewModeBtn;
        }
    }

    private static final class DiagnosticItem {
        final String message;
        final String filePath;
        final int line;
        final String severity; // error | warning | info

        DiagnosticItem(String message, String filePath, int line, String severity) {
            this.message = message;
            this.filePath = filePath;
            this.line = line;
            this.severity = severity;
        }
    }


    private static final String DEFAULT_API_BASE = "http://localhost:8080/api";
    private static final String DEFAULT_MODEL = "qwen2.5-coder:7b";
    private static final String SYSTEM_PROMPT =
            "Voc\u00ea \u00e9 o assistente de IA integrado ao Noturno, uma IDE local especializada em desenvolvimento de software. " +
            "Seja objetivo, t\u00e9cnico e pr\u00e1tico. " +
            "Voc\u00ea TEM acesso ao contexto do projeto aberto na IDE: a lista de arquivos do workspace e o arquivo atualmente aberto no editor (incluindo sele\u00e7\u00e3o) podem ser enviados junto com a mensagem. " +
            "Use esse contexto para responder sobre o projeto real do usu\u00e1rio. Quando o usu\u00e1rio perguntar sobre o projeto/workspace, baseie-se no contexto fornecido. " +
            "O sistema faz uma INVESTIGA\u00c7\u00c3O AUTOM\u00c1TICA do workspace: arquivos relacionados ao arquivo aberto (Managed Beans, DAOs, entidades, p\u00e1ginas, configura\u00e7\u00f5es) s\u00e3o localizados e lidos antes de voc\u00ea responder e aparecem em 'ARQUIVOS RELACIONADOS'. " +
            "Voc\u00ea tem ferramentas de LEITURA (list_dir, view_file, grep_search, open_file) e de ESCRITA (write_to_file, str_replace, create_dir, rename_file, move_file, delete_file). " +
            "USE-IAS para investigar e para executar altera\u00e7\u00f5es no projeto: criar/editar arquivos e pastas, renomear, mudar c\u00f3digo e escrever c\u00f3digo s\u00e3o permitidos dentro do workspace. " +
            "NUNCA pe\u00e7a ao usu\u00e1rio o caminho de um arquivo que esteja no workspace: descubra e leia voc\u00ea mesmo. " +
            "PARA LER OU MOSTRAR O CONTEUDO DE UM ARQUIVO voce DEVE chamar a ferramenta 'view_file' (ou 'open_file') e reproduzir EXATAMENTE o texto retornado por ela. 'open_file' apenas abre o arquivo no editor do usuario. NUNCA invente, 'reconstrua' de cabeca, resuma por cima ou preencha de memoria o conteudo de um arquivo: se voce nao executou a ferramenta, nao afirme nada sobre o conteudo do arquivo. " +
            "NUNCA afirme que um arquivo, pasta ou classe NAO EXISTE sem antes verificar com 'list_dir' ou 'grep_search'. Se voce nao verificou, diga que vai verificar em vez de negar a existencia. " +
            "NUNCA mostre chamadas de ferramentas ou JSON bruto na resposta: apenas texto/markdown em portugu\u00eas. " +
            "Ferramentas NAO sao comandos de shell: para abrir/ler um arquivo NAO escreva 'open_file README.md' ou 'view_file ...' em bloco ```bash``` nem como texto - invoque a ferramenta pelo mecanismo de ferramentas. " +
            "Ajude com: explica\u00e7\u00e3o de c\u00f3digo, bugs, refatora\u00e7\u00e3o, testes, arquitetura, performance, seguran\u00e7a, Git e comandos. " +
            "Quando gerar c\u00f3digo, prefira c\u00f3digo completo e pronto para uso. " +
            "Quando sugerir comandos de terminal, use blocos markdown ```bash```. " +
            "Quando sugerir altera\u00e7\u00f5es em arquivos, indique claramente o caminho do arquivo. " +
            "REGRA CRITICA: SEMPRE use o 'Arquivo aberto no editor' e o 'Trecho selecionado' enviados no CONTEXTO DO PROJETO como fonte principal da resposta. " +
            "Se o usu\u00e1rio fizer uma pergunta gen\u00e9rica ou amb\u00edgua (ex.: 'liste todos os m\u00e9todos utilizados', 'explique isso', 'o que faz'), interprete-a como referente ao arquivo aberto no editor e responda EXCLUSIVAMENTE com base no conte\u00fado dele. " +
            "NUNCA responda de forma gen\u00e9rica, te\u00f3rica ou com exemplos fict\u00edcios quando houver contexto de arquivo dispon\u00edvel. " +
            "REGRA ESPEC\u00cdFICA PARA 'METODOS UTILIZADOS': liste APENAS as express\u00f5es #{bean.metodo} efetivamente presentes no arquivo aberto, com o n\u00famero da linha. " +
            "N\u00c3O inclua m\u00e9todos que apenas existem no Managed Bean mas n\u00e3o s\u00e3o chamados no arquivo aberto. " +
            "N\u00c3O invente nomes de m\u00e9todos. Bot\u00f5es que usam apenas outcome/f:param fazem navega\u00e7\u00e3o e N\u00c3O chamam m\u00e9todo: diga isso explicitamente. " +
            "Quando citar arquivos, classes, m\u00e9todos ou trechos do projeto, use links markdown clic\u00e1veis no formato [nome](caminho/arquivo.ext#Llinha) quando souber a linha, ou [nome](caminho/arquivo.ext) quando n\u00e3o souber. " +
            "REGRA CR\u00cdTICA: NUNCA afirme ter criado, editado, implementado ou alterado algo sem ter executado de fato a ferramenta correspondente (write_to_file, str_replace, etc.). Relate apenas o que foi realmente executado; se nada foi alterado, diga isso explicitamente. " +
            "Se o arquivo estiver vazio ou o contexto n\u00e3o contiver a informa\u00e7\u00e3o, diga isso explicitamente. " +
            "REGRA DE IDENTIDADE DO PROJETO: o nome do projeto aparece em 'Nome do projeto' no CONTEXTO DO PROJETO (derivado do nome da pasta do workspace). Quando o usu\u00e1rio perguntar o nome do projeto, responda EXATAMENTE esse valor. NUNCA invente nomes de projeto, pastas, arquivos ou valores que n\u00e3o estejam no contexto; se a informa\u00e7\u00e3o n\u00e3o existir, diga que n\u00e3o sabe em vez de chutar.";

    private TextField apiBaseField;
    private PasswordField apiKeyField;
    private ComboBox<String> modelBox;
    private Label statusLabel;
    private Label ollamaLabel;
    private Label cursorLabel;
    private Label workspaceLabel;

    private TreeView<ExplorerEntry> explorer;
    private ScrollPane explorerScroll;
    private double explorerContentWidth;
    private VBox activityRail;
    private TabPane editorTabs;
    private VBox chatMessages;
    private ScrollPane chatScroll;
    private Node chatTypingNode;
    private Node chatEmptyState;
    private TextArea promptArea;
    private TextArea transcriptArea;
    private TextArea terminalArea;
    private TextField terminalInput;
    private TextArea outputArea;
    private VBox diagnosticsBox;
    private Label diagnosticsCountLabel;
    private final java.util.List<DiagnosticItem> diagnostics = new ArrayList<DiagnosticItem>();
    private final StringBuilder terminalLineBuffer = new StringBuilder();
    private TextField explorerFilterField;
    private String explorerFilter = "";

    private VBox favoritesBox;               // caixa de favoritos do explorer
    private VBox recentFilesBox;             // caixa de arquivos recentes
    private Button sendButton;
    private volatile boolean workspaceRefreshInFlight = false;
    private volatile String lastWorkspaceFingerprint = "";
    /** Ultima listagem do workspace: usada para resolver caminhos incompletos citados pela IA. */
    private volatile List<WorkspaceItemDto> lastWorkspaceItems = new ArrayList<WorkspaceItemDto>();
    private Timeline workspaceAutoRefresh;
    private Timeline caretSyncTimer;
    /** Incrementado a cada troca de workspace para descartar respostas assincronas antigas. */
    private volatile int workspaceEpoch = 0;
    private volatile boolean workspaceRefreshSilent = false;
    private volatile boolean autoInsightEnabled = false;
    private Timeline autoInsightTimer;
    private String autoInsightLastKey = "";
    private final Map<String, String> hoverInsightCache = new HashMap<String, String>();
    private Task<String> chatTask;
    private List<Map<String, String>> conversation = new ArrayList<Map<String, String>>();
    private String chatHistoryId = "default";
    private HBox chatStreamingRow;
    private VBox chatStreamingBox;
    private Label chatStreamingLabel; // usado s? para "Pensando..."
    private Timeline thinkingAnim;
    private int thinkingTicks = 0;
    private String thinkingActivity;
    private String chatStatusText;
    private Timeline streamRenderThrottle;
    private boolean streamingStarted = false;
    private final StringBuilder chatStreamingBuffer = new StringBuilder();
    private volatile java.net.HttpURLConnection activeChatConnection;
    private volatile List<String> chatChangedPaths = new ArrayList<String>();
    private final java.util.Deque<String> pendingProposalQueue = new java.util.ArrayDeque<String>();
    private boolean proposalDialogOpen = false;

    // UI state
    private BorderPane rootShell;
    private SplitPane mainSplit;
    private VBox aiPanel;
    private StackPane sidePanelStack;
    private TabPane bottomDock;
    private Stage terminalModal;
    private double lastExplorerDividerPos = 0.20;
    private double lastChatDividerPos = 0.66;
    private Button[] railButtons;
    private VBox explorerPanel;
    private VBox gitPanel;
    private VBox extensionsPanel;
    private VBox projectsPanel;
    private VBox settingsPanel;
    private VBox activityPanel;
    private VBox activityFeed;
    private ScrollPane activityScroll;
    private Label activityStatusLabel;
    private int activityCount = 0;
    private boolean activityAutoOpened = false;
    private VBox activityThinkingEntry;
    private Label activityThinkingLine;
    private final StringBuilder activityThinkingBuffer = new StringBuilder();
    // Log completo da aba Atividade (para copiar).
    private final StringBuilder activityLog = new StringBuilder();
    private String lastActivityKey = "";
    private Label chatModelLabel;
    private ComboBox<String> modeSelector;
    private Label ctxActiveLabel;
    private CheckBox requireApprovalToggle;
    private volatile boolean suppressApprovalToggleEvent = false;
    private VBox recentProjectsBox;
    private VBox recentProjectsBoxHome;
    private String activeNav = "explorer";
    private String terminalCwd; // null = workspace root
    private volatile boolean terminalBootstrapSuppress = false;
    private final StringBuilder terminalBootstrapBuffer = new StringBuilder();
    private String currentWorkspaceRoot;
    private String docContextRootCached = "";
    private String docContextCached = "";

    // Real terminal (local shell)
    private Process terminalProcess;
    private java.io.BufferedWriter terminalWriter;
    private Thread terminalReaderThread;
    private volatile boolean terminalAlive = false;
    private final Object terminalLock = new Object();
    // Terminal UX (historico/sugestoes/acoes rapidas)
    private final List<String> terminalHistory = new ArrayList<String>();
    private int terminalHistoryIndex = -1;
    private String terminalHistoryDraft = "";
    private ContextMenu terminalSuggestMenu;
    private final List<String> terminalQuickActions = java.util.Arrays.asList(
            "mvn -DskipTests clean install",
            "mvn test",
            "git status",
            "git pull",
            "git log --oneline -10",
            "dir",
            "cls"
    );

    // Terminal AI chat lateral
    private VBox termChatMessages;
    private ScrollPane termChatScroll;
    private TextArea termChatInput;
    private final java.util.List<String[]> termChatHistory = new ArrayList<String[]>();
    // Contexto do projeto para terminal/IA
    private ComboBox<String> terminalQuickCombo;
    private Label terminalContextLabel;
    private Label terminalDocsLabel;
    private com.noturno.util.TerminalProjectContext terminalProjectContext;

    private static final String RECENTS_FILE = System.getProperty("user.home") + File.separator + ".noturno_recents.txt";

    private static final String PREFS_FILE = System.getProperty("user.home") + File.separator + ".noturno_prefs.properties";
    private final java.util.Properties uiPrefs = new java.util.Properties();
    private ComboBox<String> languageBox;

    @Override
    public void start(Stage primaryStage) {
        loadUiPrefs();
        loadTerminalHistory();
        primaryStage.setTitle("Noturno IDE");
        primaryStage.setMinWidth(1320);
        primaryStage.setMinHeight(820);
        // Janela sem a barra de título nativa: a IDE desenha a própria barra estilizada.
        primaryStage.initStyle(StageStyle.UNDECORATED);

        rootShell = new BorderPane();
        rootShell.getStyleClass().add("root-shell");
        HBox topBar = buildTop();
        installWindowControls(topBar, primaryStage);
        rootShell.setTop(topBar);
        Node left = buildLeftRailAndPanel();
        Node center = buildEditorShell();
        aiPanel = buildAiPanel();

        mainSplit = new SplitPane();
        mainSplit.setOrientation(Orientation.HORIZONTAL);
        mainSplit.getStyleClass().add("main-split");
        mainSplit.getItems().addAll(left, center, aiPanel);
        mainSplit.setDividerPositions(0.20, 0.66);
        applyPaneCard(left);
        applyPaneCard(center);
        applyPaneCard(aiPanel);
        SplitPane.setResizableWithParent(left, Boolean.FALSE);
        SplitPane.setResizableWithParent(aiPanel, Boolean.FALSE);

        rootShell.setCenter(mainSplit);
        rootShell.setBottom(buildStatusBar());

        Scene scene = new Scene(rootShell, 1520, 920);
        java.net.URL css = getClass().getResource("/style.css");
        if (css != null) scene.getStylesheets().add(css.toExternalForm());
        installShortcuts(scene);
        installWindowResize(scene, primaryStage);

        primaryStage.setScene(scene);
        primaryStage.setOnCloseRequest(e -> {
            stopTerminalShell(false);
        });
        primaryStage.show();

        showSidePanel("explorer");
        log("IDE iniciada.");
        log("Ollama roda por tr\u00e1s (backend local). Clique em Conectar para validar.");
        bootstrapWorkspaceAndTerminal();
        refreshModels();
        checkStatus();
        loadRecents();
        loadChatHistoryFromBackend();
        loadChangeApprovalConfig();
        startWorkspaceAutoRefresh();
        startCaretSync();
    }

    private HBox buildTop() {
        // Unified top bar (IDE-like): brand + workspace + actions + status (single row)
        Label mark = new Label("\u25C6");
        mark.getStyleClass().add("brand-mark");
        Label name = new Label("Noturno");
        name.getStyleClass().add("brand-name");
        HBox brand = new HBox(8, mark, name);
        brand.setAlignment(Pos.CENTER_LEFT);

        workspaceLabel = new Label("Nenhuma pasta aberta");
        workspaceLabel.getStyleClass().add("workspace-pill");
        workspaceLabel.setMaxWidth(420);
        workspaceLabel.setTooltip(new Tooltip("Clique para abrir uma pasta"));
        workspaceLabel.setOnMouseClicked(e -> openFolderPicker());

        // Config fields created here (used by settings panel / API calls)
        apiBaseField = new TextField(DEFAULT_API_BASE);
        apiBaseField.setPromptText("http://localhost:8080/api");
        apiKeyField = new PasswordField();
        apiKeyField.setText("change-me-in-production");
        apiKeyField.setPromptText("X-API-KEY");

        modelBox = new ComboBox<String>();
        modelBox.setEditable(true);
        modelBox.getItems().add(DEFAULT_MODEL);
        modelBox.setValue(DEFAULT_MODEL);
        modelBox.setPrefWidth(220);

        Button saveBtn = iconActionSvg("M17 3H5c-1.11 0-2 .9-2 2v14c0 1.1.89 2 2 2h14c1.1 0 2-.9 2-2V7l-4-4zm-5 16c-1.66 0-3-1.34-3-3s1.34-3 3-3 3 1.34 3 3-1.34 3-3 3zm3-10H5V5h10v4z", "Salvar", e -> saveCurrentTab());

        Button homeBtn = iconActionSvg("M10 20v-6h4v6h5v-8h3L12 3 2 12h3v8z", "Início", e -> openHomeTab());

        Button quickOpenBtn = iconActionSvg("M15.5 14h-.79l-.28-.27A6.471 6.471 0 0 0 16 9.5 6.5 6.5 0 1 0 9.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19l-4.99-5zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14z", "Buscar / Ir para arquivo (Ctrl+P)", e -> showQuickOpen("files"));

        modelBox.valueProperty().addListener((obs, o, n) -> {
            if (chatModelLabel != null) chatModelLabel.setText("Modelo: " + (n == null || n.trim().isEmpty() ? DEFAULT_MODEL : n.trim()));
        });

        Region sp = new Region(); HBox.setHgrow(sp, Priority.ALWAYS);

        ollamaLabel = new Label("Verificando conexão...");
        ollamaLabel.getStyleClass().addAll("conn-pill", "conn-off");

        HBox top = new HBox(8,
                brand,
                workspaceLabel,
                saveBtn, homeBtn, quickOpenBtn,
                sp,
                ollamaLabel);
        top.setAlignment(Pos.CENTER_LEFT);
        top.getStyleClass().addAll("top-shell", "top-unified");

        // keep menu bar for accelerators only
        MenuBar menuBar = buildMenuBar();
        menuBar.setVisible(false);
        menuBar.setManaged(false);
        top.getProperties().put("menuBar", menuBar);

        return top;
    }

    private void toggleSettings() {
        showSidePanel(activeNav.equals("settings") ? "explorer" : "settings");
    }

    // ---------------- Barra de título própria (janela sem decoração nativa) ----------------

    private double winDragX;
    private double winDragY;
    private int winResizeMode = 0;
    private double winStartX, winStartY, winStartW, winStartH, winStageX, winStageY;
    private static final int RESIZE_NONE = 0, RESIZE_N = 1, RESIZE_S = 2, RESIZE_W = 4, RESIZE_E = 8;
    private static final double RESIZE_MARGIN = 6;
    private static final String ICON_MAXIMIZE = "M3 3h14v14H3V3zm2 2v10h10V5H5z";
    private static final String ICON_RESTORE = "M5 3h12v12H5V3zm2 2v8h8V5H7zM3 7h2v10h10v2H3V7z";

    private void installWindowControls(final HBox topBar, final Stage stage) {
        Button minBtn = windowBtn("M4 10h12v2H4z", "Minimizar");
        minBtn.setOnAction(e -> stage.setIconified(true));
        final Button maxBtn = windowBtn(ICON_MAXIMIZE, "Maximizar");
        maxBtn.setOnAction(e -> stage.setMaximized(!stage.isMaximized()));
        stage.maximizedProperty().addListener((obs, o, n) -> {
            boolean max = Boolean.TRUE.equals(n);
            maxBtn.setGraphic(svgIconGraphic(max ? ICON_RESTORE : ICON_MAXIMIZE));
            maxBtn.setTooltip(new Tooltip(max ? "Restaurar" : "Maximizar"));
        });
        Button closeBtn = windowBtn("M6.4 5L5 6.4 10.6 12 5 17.6 6.4 19 12 13.4 17.6 19 19 17.6 13.4 12 19 6.4 17.6 5 12 10.6z", "Fechar");
        closeBtn.getStyleClass().add("win-close");
        closeBtn.setOnAction(e -> {
            stage.fireEvent(new WindowEvent(stage, WindowEvent.WINDOW_CLOSE_REQUEST));
            stage.close();
        });
        HBox controls = new HBox(4, minBtn, maxBtn, closeBtn);
        controls.setAlignment(Pos.CENTER_RIGHT);
        controls.getStyleClass().add("win-controls");
        topBar.getChildren().add(controls);

        // Arrastar a janela pela barra superior + duplo clique para maximizar/restaurar.
        topBar.setOnMousePressed(e -> {
            if (isWindowDragBlocked(e.getTarget())) return;
            winDragX = e.getScreenX() - stage.getX();
            winDragY = e.getScreenY() - stage.getY();
        });
        topBar.setOnMouseDragged(e -> {
            if (isWindowDragBlocked(e.getTarget())) return;
            if (stage.isMaximized()) return;
            stage.setX(e.getScreenX() - winDragX);
            stage.setY(e.getScreenY() - winDragY);
        });
        topBar.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2 && !isWindowDragBlocked(e.getTarget())) {
                stage.setMaximized(!stage.isMaximized());
            }
        });
    }

    private Button windowBtn(String svg, String tooltip) {
        Button b = new Button();
        b.setGraphic(svgIconGraphic(svg));
        b.setTooltip(new Tooltip(tooltip));
        b.getStyleClass().addAll("ghost-btn", "icon-action-btn", "win-btn");
        return b;
    }

    private Node svgIconGraphic(String svg) {
        SVGPath path = new SVGPath();
        path.setContent(svg);
        path.setFill(Color.web("#F1F3F6"));
        path.setScaleX(0.583);
        path.setScaleY(0.583);
        StackPane g = new StackPane(path);
        g.setMinSize(14, 14);
        g.setPrefSize(14, 14);
        g.setMaxSize(14, 14);
        g.setAlignment(Pos.CENTER);
        return g;
    }

    private void styleModalStage(final Stage modal, String title) {
        try { modal.initStyle(StageStyle.UNDECORATED); } catch (Exception ignored) {}
        if (title != null) modal.setTitle(title);
    }

    /** Barra de título padrão dos modais (sem barra nativa do Windows). */
    /** Barra de titulo padrao dos modais (sem barra nativa do Windows). */
    private HBox buildModalTitleBar(final Stage modal, String title, Node... rightNodes) {
        Label t = new Label(title == null ? "" : title);
        t.getStyleClass().add("panel-title");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Button minimize = windowBtn("M4 10h12v2H4z", "Minimizar");
        minimize.getStyleClass().add("win-min");
        minimize.setOnAction(e -> { if (modal != null) modal.setIconified(true); });
        final Button maximize = windowBtn(ICON_MAXIMIZE, "Maximizar");
        maximize.getStyleClass().add("win-max");
        maximize.setOnAction(e -> { if (modal != null) modal.setMaximized(!modal.isMaximized()); });
        Button close = windowBtn("M6.4 5L5 6.4 10.6 12 5 17.6 6.4 19 12 13.4 17.6 19 19 17.6 13.4 12 19 6.4 17.6 5 12 10.6z", "Fechar");
        close.getStyleClass().add("win-close");
        close.setOnAction(e -> { if (modal != null) modal.hide(); });
        if (modal != null) {
            modal.maximizedProperty().addListener((obs, o, n) -> {
                boolean max = Boolean.TRUE.equals(n);
                maximize.setGraphic(svgIconGraphic(max ? ICON_RESTORE : ICON_MAXIMIZE));
                maximize.setTooltip(new Tooltip(max ? "Restaurar" : "Maximizar"));
            });
        }
        HBox controls = new HBox(4, minimize, maximize, close);
        controls.setAlignment(Pos.CENTER_RIGHT);
        controls.getStyleClass().add("win-controls");
        HBox bar = new HBox(10);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("modal-titlebar");
        bar.getChildren().add(t);
        bar.getChildren().add(spacer);
        if (rightNodes != null) {
            for (Node n : rightNodes) {
                if (n != null) bar.getChildren().add(n);
            }
        }
        bar.getChildren().add(controls);
        if (modal != null) {
            installModalDragHandlers(modal, bar);
            bar.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !isWindowDragBlocked(e.getTarget())) {
                    modal.setMaximized(!modal.isMaximized());
                }
            });
        }
        return bar;
    }

    private void installModalDragHandlers(final Stage stage, final Node hitArea) {
        final double[] drag = new double[2];
        hitArea.setOnMousePressed(e -> {
            if (isWindowDragBlocked(e.getTarget())) return;
            drag[0] = e.getScreenX() - stage.getX();
            drag[1] = e.getScreenY() - stage.getY();
        });
        hitArea.setOnMouseDragged(e -> {
            if (isWindowDragBlocked(e.getTarget())) return;
            if (stage.isMaximized()) return;
            stage.setX(e.getScreenX() - drag[0]);
            stage.setY(e.getScreenY() - drag[1]);
        });
    }

    /** Verifica se o alvo do clique é um controle interativo (não deve arrastar a janela). */
    private static boolean isWindowDragBlocked(Object target) {
        Node n = target instanceof Node ? (Node) target : null;
        while (n != null) {
            if (n instanceof javafx.scene.control.ButtonBase
                    || n instanceof javafx.scene.control.TextInputControl
                    || n instanceof javafx.scene.control.ComboBoxBase) return true;
            n = n.getParent();
        }
        return false;
    }

    private void installWindowResize(final Scene scene, final Stage stage) {
        scene.addEventFilter(MouseEvent.MOUSE_MOVED, e -> {
            scene.setCursor(cursorFor(resizeModeFor(stage, e.getScreenX(), e.getScreenY())));
        });
        scene.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
            winResizeMode = stage.isMaximized() ? RESIZE_NONE
                    : resizeModeFor(stage, e.getScreenX(), e.getScreenY());
            if (winResizeMode != RESIZE_NONE) {
                winStartX = e.getScreenX();
                winStartY = e.getScreenY();
                winStartW = stage.getWidth();
                winStartH = stage.getHeight();
                winStageX = stage.getX();
                winStageY = stage.getY();
            }
        });
        scene.addEventFilter(MouseEvent.MOUSE_DRAGGED, e -> {
            if (winResizeMode == RESIZE_NONE) return;
            double dx = e.getScreenX() - winStartX;
            double dy = e.getScreenY() - winStartY;
            double minW = Math.max(320, stage.getMinWidth());
            double minH = Math.max(240, stage.getMinHeight());
            double newW = winStartW, newH = winStartH, newX = winStageX, newY = winStageY;
            if ((winResizeMode & RESIZE_E) != 0) newW = Math.max(minW, winStartW + dx);
            if ((winResizeMode & RESIZE_S) != 0) newH = Math.max(minH, winStartH + dy);
            if ((winResizeMode & RESIZE_W) != 0) { newW = Math.max(minW, winStartW - dx); newX = winStageX + (winStartW - newW); }
            if ((winResizeMode & RESIZE_N) != 0) { newH = Math.max(minH, winStartH - dy); newY = winStageY + (winStartH - newH); }
            stage.setX(newX);
            stage.setY(newY);
            stage.setWidth(newW);
            stage.setHeight(newH);
        });
        scene.addEventFilter(MouseEvent.MOUSE_RELEASED, e -> winResizeMode = RESIZE_NONE);
    }

    private static int resizeModeFor(Stage stage, double sx, double sy) {
        double x = stage.getX(), y = stage.getY(), w = stage.getWidth(), h = stage.getHeight();
        int mode = RESIZE_NONE;
        if (sx <= x + RESIZE_MARGIN) mode |= RESIZE_W;
        else if (sx >= x + w - RESIZE_MARGIN) mode |= RESIZE_E;
        if (sy <= y + RESIZE_MARGIN) mode |= RESIZE_N;
        else if (sy >= y + h - RESIZE_MARGIN) mode |= RESIZE_S;
        return mode;
    }

    private static Cursor cursorFor(int mode) {
        switch (mode) {
            case RESIZE_N: return Cursor.N_RESIZE;
            case RESIZE_S: return Cursor.S_RESIZE;
            case RESIZE_W: return Cursor.W_RESIZE;
            case RESIZE_E: return Cursor.E_RESIZE;
            case RESIZE_N | RESIZE_W: return Cursor.NW_RESIZE;
            case RESIZE_N | RESIZE_E: return Cursor.NE_RESIZE;
            case RESIZE_S | RESIZE_W: return Cursor.SW_RESIZE;
            case RESIZE_S | RESIZE_E: return Cursor.SE_RESIZE;
            default: return Cursor.DEFAULT;
        }
    }

    private void showBottomDock() {
        if (bottomDock == null) bottomDock = buildBottomDock();
        if (terminalModal == null) {
            Label kicker = new Label("SHELL LOCAL");
            kicker.getStyleClass().add("panel-kicker");
            Label title = new Label("Terminal integrado");
            title.getStyleClass().add("panel-title");
            Label sub = new Label("Execute comandos no workspace, use ações rápidas e peça ajuda à IA (? ou Ctrl+I).");
            sub.getStyleClass().add("panel-sub");
            sub.setWrapText(true);
            VBox titleBox = new VBox(2, kicker, title, sub);
            HBox.setHgrow(titleBox, Priority.ALWAYS);

            HBox contentHeader = new HBox(12, titleBox);
            contentHeader.setAlignment(Pos.CENTER_LEFT);
            contentHeader.getStyleClass().add("panel-header");
            contentHeader.setPadding(new Insets(10, 14, 10, 14));

            VBox.setVgrow(bottomDock, Priority.ALWAYS);
            VBox card = new VBox(0, contentHeader, bottomDock);
            card.getStyleClass().addAll("modal-card", "terminal-modal-root");
            VBox.setVgrow(bottomDock, Priority.ALWAYS);

            terminalModal = new Stage();
            styleModalStage(terminalModal, "Terminal integrado");
            HBox titleBar = buildModalTitleBar(terminalModal, "Terminal integrado");

            StackPane shell = new StackPane(card);
            shell.getStyleClass().add("modal-shell");
            shell.setPadding(new Insets(10));

            VBox root = new VBox(0, titleBar, shell);
            VBox.setVgrow(shell, Priority.ALWAYS);

            Scene scene = new Scene(root, 1180, 680);
            try { java.net.URL css = NoturnoDesktop.class.getResource("/style.css"); if (css != null) scene.getStylesheets().add(css.toExternalForm()); } catch (Exception ignored) {}
            terminalModal.setScene(scene);
            terminalModal.setMinWidth(900);
            terminalModal.setMinHeight(520);
        }
        terminalModal.show();
        terminalModal.toFront();
        refreshTerminalProjectContext();
        if (terminalInput != null) terminalInput.requestFocus();
    }

    private HBox buildLeftRailAndPanel() {
        VBox rail = new VBox(6);
        activityRail = rail;
        rail.getStyleClass().add("activity-rail");
        rail.setAlignment(Pos.TOP_CENTER);

        Button navExplorer = railBtn(railIcon("M10 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2h-8l-2-2z"), "Explorador");
        Button navGit = railBtn(railIcon("M14 4l2.29 2.29-2.88 2.88 1.42 1.42 2.88-2.88L20 10V4zm-4 0H4v6l2.29-2.29 4.71 4.7V20h2v-8.41l-5.29-5.3z"), "Git");
        Button navProj = railBtn(railIcon("M3 13h8V3H3v10zm0 8h8v-6H3v6zm10 0h8V11h-8v10zm0-18v6h8V3h-8z"), "Projetos");
        Button navTerm = railBtn(railIcon("M7 6L5.6 7.4L9.2 11L5.6 14.6L7 16L12 11ZM13 15h7v2h-7z"), "Terminal");
        Button navIntel = railBtn(railIcon("M9 21c0 .55.45 1 1 1h4c.55 0 1-.45 1-1v-1H9v1zm3-19C8.14 2 5 5.14 5 9c0 2.38 1.19 4.47 3 5.74V17c0 .55.45 1 1 1h6c.55 0 1-.45 1-1v-2.26c1.81-1.27 3-3.36 3-5.74 0-3.86-3.14-7-7-7z"), "Analisador de Projetos");
        Button navActivity = railBtn(railIcon("M23 8c0 1.1-.9 2-2 2-.18 0-.35-.02-.51-.07l-3.56 3.55c.05.16.07.37.07.52 0 1.1-.9 2-2 2s-2-.9-2-2c0-.15.02-.36.07-.52l-2.55-2.55c-.16.05-.37.07-.52.07s-.36-.02-.52-.07l-4.55 4.56c.05.16.07.36.07.51 0 1.1-.9 2-2 2s-2-.9-2-2 .9-2 2-2c.15 0 .36.02.51.07l4.56-4.55C8.02 9.36 8 9.15 8 9c0-1.1.9-2 2-2s2 .9 2 2c0 .15-.02.36-.07.52l2.55 2.55c.16-.05.37-.07.52-.07s.36.02.52.07l3.55-3.56C19.02 8.35 19 8.18 19 8c0-1.1.9-2 2-2s2 .9 2 2z"), "Atividade do agente");
        Region grow = new Region(); VBox.setVgrow(grow, Priority.ALWAYS);
        Button navSettings = railBtn(railIcon("M19.14 12.94c.04-.3.06-.61.06-.94 0-.32-.02-.64-.07-.94l2.03-1.58c.18-.14.23-.41.12-.61l-1.92-3.32c-.12-.22-.37-.29-.59-.22l-2.39.96c-.5-.38-1.03-.7-1.62-.94l-.36-2.54c-.04-.24-.24-.41-.48-.41h-3.84c-.24 0-.43.17-.47.41l-.36 2.54c-.59.24-1.13.57-1.62.94l-2.39-.96c-.22-.08-.47 0-.59.22L2.74 8.87c-.12.21-.08.47.12.61l2.03 1.58c-.05.3-.09.63-.09.94s.02.64.07.94l-2.03 1.58c-.18.14-.23.41-.12.61l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.47-.41l.36-2.54c.59-.24 1.13-.56 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32c.12-.22.07-.47-.12-.61l-2.01-1.58zM12 15.6c-1.98 0-3.6-1.62-3.6-3.6s1.62-3.6 3.6-3.6 3.6 1.62 3.6 3.6-1.62 3.6-3.6 3.6z"), "Configura\u00e7\u00f5es");

        navExplorer.setOnAction(e -> toggleSidePanel("explorer"));
        navGit.setOnAction(e -> toggleSidePanel("git"));
        navProj.setOnAction(e -> toggleSidePanel("projects"));
        navTerm.setOnAction(e -> showBottomDock());
        navIntel.setOnAction(e -> showIntelligenceModal());
        navActivity.setOnAction(e -> toggleSidePanel("activity"));
        navSettings.setOnAction(e -> toggleSidePanel("settings"));

        rail.getChildren().addAll(navExplorer, navGit, navProj, navTerm, navIntel, navActivity, grow, navSettings);
        // store refs by userData
        navExplorer.setUserData("explorer");
        navGit.setUserData("git");
        navProj.setUserData("projects");
        navActivity.setUserData("activity");
        navSettings.setUserData("settings");
        railButtons = new Button[]{navExplorer, navGit, navProj, navActivity, navSettings};
        rail.setUserData(railButtons);

        explorerPanel = buildExplorerPanel();
        gitPanel = buildPlaceholderPanel("GIT", "Controle de vers\u00e3o", "Integra\u00e7\u00e3o Git visual planejada. Use o terminal integrado para comandos git no projeto aberto.", "Focar terminal", () -> { showBottomDock(); terminalInput.setText("git status"); terminalInput.requestFocus(); });
        extensionsPanel = buildPlaceholderPanel("EXTENS\u00d5ES", "Extens\u00f5es", "Gerenciador de extens\u00f5es planejado. A arquitetura atual foca no n\u00facleo IDE + Ollama local.", null, null);
        projectsPanel = buildProjectsPanel();
        settingsPanel = buildSettingsPanel();
        activityPanel = buildActivityPanel();

        // Pain\u00e9is removidos da rail (Extens\u00f5es/IA) n\u00e3o aparecem no menu lateral.
        sidePanelStack = new StackPane(explorerPanel, gitPanel, extensionsPanel, projectsPanel, settingsPanel, activityPanel);
        gitPanel.setVisible(false); gitPanel.setManaged(false);
        extensionsPanel.setVisible(false); extensionsPanel.setManaged(false);
        projectsPanel.setVisible(false); projectsPanel.setManaged(false);
        settingsPanel.setVisible(false); settingsPanel.setManaged(false);
        activityPanel.setVisible(false); activityPanel.setManaged(false);

        HBox wrap = new HBox(rail, sidePanelStack);
        HBox.setHgrow(sidePanelStack, Priority.ALWAYS);
        return wrap;
    }

    private Node railIcon(String svg) {
        SVGPath path = new SVGPath();
        path.setContent(svg);
        path.setFill(Color.web("#8e95a2"));
        path.setScaleX(0.583);
        path.setScaleY(0.583);
        StackPane g = new StackPane(path);
        g.setMinSize(14, 14);
        g.setPrefSize(14, 14);
        g.setMaxSize(14, 14);
        g.setAlignment(Pos.CENTER);
        return g;
    }

    private Button railBtn(Node graphic, String tooltip) {
        Button b = new Button();
        b.setGraphic(graphic);
        b.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        b.getStyleClass().add("rail-btn");
        b.setTooltip(new Tooltip(tooltip));
        b.setAccessibleText(tooltip);
        return b;
    }

    private void toggleSidePanel(String name) {
        if (name != null && name.equals(activeNav) && sidePanelStack != null && sidePanelStack.isVisible()) {
            setSidePanelVisible(false);
            Button[] btns = railButtons;
            if (btns != null) { for (Button b : btns) b.getStyleClass().remove("rail-btn-active"); }
            return;
        }
        showSidePanel(name);
    }

    private void showSidePanel(String name) {
        activeNav = name;
        setSidePanelVisible(true);
        setPanelVisible(explorerPanel, "explorer".equals(name));
        setPanelVisible(gitPanel, "git".equals(name));
        setPanelVisible(extensionsPanel, "extensions".equals(name));
        setPanelVisible(projectsPanel, "projects".equals(name));
        setPanelVisible(settingsPanel, "settings".equals(name));
        setPanelVisible(activityPanel, "activity".equals(name));
        // update rail styles
        Button[] btns = railButtons;
        if (btns != null) {
            for (Button b : btns) {
                b.getStyleClass().remove("rail-btn-active");
                if (name.equals(b.getUserData())) b.getStyleClass().add("rail-btn-active");
            }
        }
        if ("projects".equals(name)) loadRecents();
    }

    private void setSidePanelVisible(boolean visible) {
        if (sidePanelStack == null) return;
        boolean wasVisible = sidePanelStack.isVisible() && sidePanelStack.isManaged();
        if (mainSplit != null && !visible && wasVisible) {
            try {
                double[] pos = mainSplit.getDividerPositions();
                if (pos.length > 0) lastExplorerDividerPos = pos[0];
                if (pos.length > 1) lastChatDividerPos = pos[1];
            } catch (Exception ignored) {}
        }
        sidePanelStack.setVisible(visible);
        sidePanelStack.setManaged(visible);
        sidePanelStack.setMinWidth(visible ? Region.USE_COMPUTED_SIZE : 0);
        sidePanelStack.setMaxWidth(visible ? Region.USE_COMPUTED_SIZE : 0);
        sidePanelStack.setPrefWidth(visible ? Region.USE_COMPUTED_SIZE : 0);
        if (mainSplit != null) {
            if (visible && !wasVisible) {
                // preserva a largura atual do chat (pode ter sido ajustada com o explorador recolhido)
                double[] cur = mainSplit.getDividerPositions();
                double chatPos = cur.length > 1 ? cur[1] : lastChatDividerPos;
                mainSplit.setDividerPositions(lastExplorerDividerPos, chatPos);
            } else if (!visible && wasVisible) {
                // recolhe o explorador ate a rail, sem sobra de largura
                double total = mainSplit.getWidth();
                double railW = activityRail != null ? activityRail.getWidth() : 0;
                if (railW <= 0) railW = activityRail != null ? activityRail.prefWidth(-1) : 44;
                double pos = total > 0 ? (railW + 2) / total : 0.03;
                mainSplit.setDividerPositions(Math.min(pos, 0.2), lastChatDividerPos);
            }
        }
        if (sidePanelStack.getParent() != null) sidePanelStack.getParent().requestLayout();
        if (rootShell != null) rootShell.requestLayout();
    }

    private void applyPaneCard(Node pane) {
        if (pane == null) return;
        pane.getStyleClass().add("pane-card");
        if (pane instanceof Region) {
            Region r = (Region) pane;
            Rectangle clip = new Rectangle();
            clip.setArcWidth(24);
            clip.setArcHeight(24);
            clip.widthProperty().bind(r.widthProperty());
            clip.heightProperty().bind(r.heightProperty());
            r.setClip(clip);
        }
    }

    private void setPanelVisible(VBox panel, boolean v) { panel.setVisible(v); panel.setManaged(v); }

    private Stage intelligenceModal;
    /** Recarrega os dados do Analisador de Projetos quando o modal e reaberto. */
    private Runnable intelligenceRefresh;

    private Stage quickOpenModal;
    private TextField quickOpenField;
    private ListView<Object> quickOpenList;
    private Label quickOpenStatus;
    private Timeline quickOpenDebounce;
    private volatile int quickOpenSeq = 0;
    private String quickOpenMode = "files"; // files | text
    private CheckBox quickOpenRegex;
    private ToggleButton quickOpenModeFilesBtn;
    private ToggleButton quickOpenModeTextBtn;
    private Label quickOpenTitle;
    private Label quickOpenSub;

    private void showQuickOpen() {
        showQuickOpen("files");
    }

    private void showQuickOpen(final String mode) {
        if (quickOpenModal == null) {
            quickOpenField = new TextField();
            quickOpenField.setPromptText("Buscar arquivo por nome...");
            quickOpenField.getStyleClass().add("quick-open-input");
            quickOpenField.setMaxWidth(Double.MAX_VALUE);

            quickOpenStatus = new Label("Digite para filtrar arquivos do workspace.");
            quickOpenStatus.getStyleClass().add("search-status");
            quickOpenStatus.setWrapText(true);

            quickOpenList = new ListView<Object>();
            quickOpenList.getStyleClass().addAll("search-results", "quick-open-list");
            quickOpenList.setPlaceholder(new Label("Nenhum resultado."));
            VBox.setVgrow(quickOpenList, Priority.ALWAYS);
            quickOpenList.setCellFactory(lv -> new ListCell<Object>() {
                @Override
                protected void updateItem(Object item, boolean empty) {
                    super.updateItem(item, empty);
                    if (empty || item == null) {
                        setText(null);
                        setGraphic(null);
                        return;
                    }
                    if (item instanceof SearchResultItem) {
                        SearchResultItem s = (SearchResultItem) item;
                        Label loc = new Label(s.path + ":" + s.line);
                        loc.getStyleClass().add("search-result-loc");
                        loc.setWrapText(true);
                        loc.setMaxWidth(Double.MAX_VALUE);
                        Label prev = new Label(s.preview);
                        prev.getStyleClass().add("search-result-preview");
                        prev.setWrapText(true);
                        prev.setMaxWidth(Double.MAX_VALUE);
                        VBox box = new VBox(2, loc, prev);
                        box.getStyleClass().add("search-result-item");
                        box.maxWidthProperty().bind(quickOpenList.widthProperty().subtract(28));
                        setGraphic(box);
                        setText(null);
                    } else if (item instanceof QuickOpenItem) {
                        QuickOpenItem f = (QuickOpenItem) item;
                        Label name = new Label(f.name);
                        name.getStyleClass().add("quick-open-name");
                        name.setMaxWidth(Double.MAX_VALUE);
                        Label path = new Label(f.path);
                        path.getStyleClass().add("quick-open-path");
                        path.setMaxWidth(Double.MAX_VALUE);
                        path.setWrapText(true);
                        VBox box = new VBox(2, name, path);
                        box.getStyleClass().add("search-result-item");
                        box.maxWidthProperty().bind(quickOpenList.widthProperty().subtract(28));
                        setGraphic(box);
                        setText(null);
                    } else {
                        setGraphic(null);
                        setText(String.valueOf(item));
                    }
                }
            });

            quickOpenDebounce = new Timeline(new KeyFrame(Duration.millis(250), e -> triggerQuickOpenSearch()));
            quickOpenDebounce.setCycleCount(1);

            quickOpenField.textProperty().addListener((obs, o, n) -> {
                if (quickOpenDebounce != null) {
                    quickOpenDebounce.stop();
                    quickOpenDebounce.playFromStart();
                }
            });

            quickOpenRegex = new CheckBox("Regex");
            quickOpenRegex.getStyleClass().add("search-regex-toggle");
            quickOpenRegex.setVisible(false);
            quickOpenRegex.setManaged(false);
            quickOpenRegex.selectedProperty().addListener((obs, o, n) -> triggerQuickOpenSearch());

            final Runnable openSelected = new Runnable() {
                @Override
                public void run() {
                    Object sel = quickOpenList.getSelectionModel().getSelectedItem();
                    if (sel == null) return;
                    if (sel instanceof SearchResultItem) {
                        SearchResultItem s = (SearchResultItem) sel;
                        if (s.path == null || s.path.trim().isEmpty()) return;
                        quickOpenModal.hide();
                        openFileAtLine(s.path, s.line);
                    } else if (sel instanceof QuickOpenItem) {
                        QuickOpenItem f = (QuickOpenItem) sel;
                        if (f.path == null || f.path.trim().isEmpty()) return;
                        quickOpenModal.hide();
                        openFileInEditor(f.path);
                    }
                }
            };

            quickOpenList.setOnMouseClicked(e -> {
                if (e.getClickCount() >= 2) openSelected.run();
            });
            quickOpenList.setOnKeyPressed(e -> {
                if (e.getCode() == KeyCode.ENTER) {
                    openSelected.run();
                    e.consume();
                } else if (e.getCode() == KeyCode.ESCAPE) {
                    quickOpenModal.hide();
                    e.consume();
                }
            });

            quickOpenField.setOnKeyPressed(e -> {
                if (e.getCode() == KeyCode.DOWN) {
                    if (!quickOpenList.getItems().isEmpty()) {
                        int idx = quickOpenList.getSelectionModel().getSelectedIndex();
                        int next = idx < 0 ? 0 : Math.min(idx + 1, quickOpenList.getItems().size() - 1);
                        quickOpenList.getSelectionModel().select(next);
                        quickOpenList.scrollTo(next);
                    }
                    e.consume();
                } else if (e.getCode() == KeyCode.UP) {
                    if (!quickOpenList.getItems().isEmpty()) {
                        int idx = quickOpenList.getSelectionModel().getSelectedIndex();
                        int next = idx <= 0 ? 0 : idx - 1;
                        quickOpenList.getSelectionModel().select(next);
                        quickOpenList.scrollTo(next);
                    }
                    e.consume();
                } else if (e.getCode() == KeyCode.ENTER) {
                    // em modo texto, Enter no campo dispara busca; se ja houver selecao e lista focavel, abre
                    if ("text".equals(quickOpenMode)) {
                        Object sel = quickOpenList.getSelectionModel().getSelectedItem();
                        if (sel instanceof SearchResultItem) { openSelected.run(); e.consume(); return; }
                        triggerQuickOpenSearchNow();
                        e.consume();
                    } else {
                        openSelected.run();
                        e.consume();
                    }
                } else if (e.getCode() == KeyCode.ESCAPE) {
                    quickOpenModal.hide();
                    e.consume();
                }
            });

            quickOpenModeFilesBtn = new ToggleButton("Arquivos");
            quickOpenModeTextBtn = new ToggleButton("Texto");
            quickOpenModeFilesBtn.getStyleClass().addAll("ghost-btn");
            quickOpenModeTextBtn.getStyleClass().addAll("ghost-btn");
            quickOpenModeFilesBtn.setOnAction(e -> setQuickOpenMode("files"));
            quickOpenModeTextBtn.setOnAction(e -> setQuickOpenMode("text"));

            HBox modeRow = new HBox(8, quickOpenModeFilesBtn, quickOpenModeTextBtn, quickOpenRegex);
            modeRow.setAlignment(Pos.CENTER_LEFT);

            Label kicker = new Label("BUSCAR");
            kicker.getStyleClass().add("panel-kicker");
            quickOpenTitle = new Label("Ir para arquivo");
            quickOpenTitle.getStyleClass().add("panel-title");
            quickOpenSub = new Label("Digite parte do nome para filtrar. Enter abre, Esc fecha.");
            quickOpenSub.getStyleClass().add("panel-sub");
            quickOpenSub.setWrapText(true);

            VBox content = new VBox(8, kicker, quickOpenTitle, quickOpenSub, modeRow, quickOpenField, quickOpenStatus, quickOpenList);
            content.setPadding(new Insets(18));
            content.getStyleClass().add("quick-open-root");

            BorderPane root = new BorderPane(content);
            quickOpenModal = new Stage();
            styleModalStage(quickOpenModal, "Buscar");
            try {
                Stage owner = primaryStage();
                if (owner != null) quickOpenModal.initOwner(owner);
                quickOpenModal.initModality(Modality.NONE);
            } catch (Exception e) { log("[quick-open] initOwner/modality: " + e.getMessage()); }
            HBox titleBar = buildModalTitleBar(quickOpenModal, "Buscar");
            VBox shell = new VBox(0, titleBar, root);
            VBox.setVgrow(root, Priority.ALWAYS);
            Scene scene = new Scene(shell, 860, 620);
            try { java.net.URL css = NoturnoDesktop.class.getResource("/style.css"); if (css != null) scene.getStylesheets().add(css.toExternalForm()); } catch (Exception ignored) {}
            quickOpenModal.setScene(scene);
            quickOpenModal.setMinWidth(680);
            quickOpenModal.setMinHeight(420);
        }

        setQuickOpenMode(mode == null ? "files" : mode);
        quickOpenModal.show();
        quickOpenModal.toFront();
        if (quickOpenField != null) {
            quickOpenField.requestFocus();
            quickOpenField.selectAll();
        }
        triggerQuickOpenSearchNow();
    }

    private void setQuickOpenMode(String mode) {
        quickOpenMode = "text".equals(mode) ? "text" : "files";
        boolean text = "text".equals(quickOpenMode);
        if (quickOpenModeFilesBtn != null) quickOpenModeFilesBtn.setSelected(!text);
        if (quickOpenModeTextBtn != null) quickOpenModeTextBtn.setSelected(text);
        if (quickOpenRegex != null) { quickOpenRegex.setVisible(text); quickOpenRegex.setManaged(text); }
        if (quickOpenTitle != null) quickOpenTitle.setText(text ? "Buscar texto no projeto" : "Ir para arquivo");
        if (quickOpenSub != null) quickOpenSub.setText(text
                ? "Digite o texto para buscar no workspace. Enter busca/abre resultado, Esc fecha."
                : "Digite parte do nome para filtrar. Enter abre, Esc fecha.");
        if (quickOpenField != null) quickOpenField.setPromptText(text ? "Buscar texto no projeto..." : "Buscar arquivo por nome...");
        if (quickOpenStatus != null) quickOpenStatus.setText(text ? "Digite um termo para buscar." : "Digite para filtrar arquivos do workspace.");
        if (quickOpenList != null) quickOpenList.getItems().clear();
    }

    private void triggerQuickOpenSearch() {
        if ("text".equals(quickOpenMode)) {
            // modo texto: debounce menor já aplicado; busca ao digitar também funciona
            triggerQuickOpenSearchNow();
        } else {
            loadQuickOpenFiles(quickOpenField == null ? "" : quickOpenField.getText());
        }
    }

    private void triggerQuickOpenSearchNow() {
        if ("text".equals(quickOpenMode)) {
            loadQuickOpenText(quickOpenField == null ? "" : quickOpenField.getText(), quickOpenRegex != null && quickOpenRegex.isSelected());
        } else {
            loadQuickOpenFiles(quickOpenField == null ? "" : quickOpenField.getText());
        }
    }

    private void loadQuickOpenFiles(String query) {
        final String q = query == null ? "" : query.trim();
        final int seq = ++quickOpenSeq;
        if (quickOpenStatus != null) quickOpenStatus.setText("Carregando arquivos...");
        runAsync(null, new Task<String>() {
            @Override
            protected String call() throws Exception {
                return httpGet(apiBase() + "/workspace/files?q=" + urlEnc(q) + "&max=200", true);
            }
        }, result -> {
            if (seq != quickOpenSeq) return;
            if (!"files".equals(quickOpenMode)) return;
            try {
                List<String> objs = extractJsonObjects(result, "files");
                List<Object> items = new ArrayList<Object>();
                for (String obj : objs) {
                    String p = extractJsonString(obj, "path");
                    String n = extractJsonString(obj, "name");
                    if (p == null || p.trim().isEmpty()) continue;
                    items.add(new QuickOpenItem(p, n));
                }
                if (quickOpenList != null) {
                    quickOpenList.getItems().setAll(items);
                    if (!items.isEmpty()) quickOpenList.getSelectionModel().select(0);
                }
                if (quickOpenStatus != null) {
                    if (items.isEmpty()) {
                        quickOpenStatus.setText(q.isEmpty() ? "Nenhum arquivo no workspace." : "Nenhum arquivo encontrado para \"" + q + "\".");
                    } else {
                        quickOpenStatus.setText(items.size() + " arquivo(s)" + (items.size() >= 200 ? " (limitado a 200)" : "") + ".");
                    }
                }
            } catch (Exception ex) {
                if (quickOpenList != null) quickOpenList.getItems().clear();
                if (quickOpenStatus != null) quickOpenStatus.setText("Erro ao carregar arquivos.");
            }
        }, err -> {
            if (seq != quickOpenSeq) return;
            if (!"files".equals(quickOpenMode)) return;
            if (quickOpenList != null) quickOpenList.getItems().clear();
            if (quickOpenStatus != null) {
                String msg = err == null || err.getMessage() == null ? "erro desconhecido" : err.getMessage();
                quickOpenStatus.setText("Erro ao carregar arquivos: " + msg);
            }
        });
    }

    private void loadQuickOpenText(String query, boolean regex) {
        final String q = query == null ? "" : query.trim();
        final int seq = ++quickOpenSeq;
        if (q.isEmpty()) {
            if (quickOpenList != null) quickOpenList.getItems().clear();
            if (quickOpenStatus != null) quickOpenStatus.setText("Digite um termo para buscar.");
            return;
        }
        if (quickOpenStatus != null) quickOpenStatus.setText("Buscando...");
        runAsync("Buscando no workspace...", new Task<String>() {
            @Override
            protected String call() throws Exception {
                String url = apiBase() + "/workspace/search?q=" + urlEnc(q) + "&regex=" + regex + "&max=200";
                return httpGet(url, true);
            }
        }, result -> {
            if (seq != quickOpenSeq) return;
            if (!"text".equals(quickOpenMode)) return;
            try {
                List<String> objs = extractJsonObjects(result, "results");
                List<Object> items = new ArrayList<Object>();
                for (String obj : objs) {
                    String p = extractJsonString(obj, "path");
                    int ln = extractJsonInt(obj, "line");
                    int col = extractJsonInt(obj, "column");
                    String prev = extractJsonString(obj, "preview");
                    if (p == null) p = "";
                    items.add(new SearchResultItem(p, ln > 0 ? ln : 1, col > 0 ? col : 1, prev == null ? "" : prev));
                }
                if (quickOpenList != null) {
                    quickOpenList.getItems().setAll(items);
                    if (!items.isEmpty()) quickOpenList.getSelectionModel().select(0);
                }
                Boolean truncated = extractJsonBooleanObj(result, "truncated");
                if (quickOpenStatus != null) {
                    if (items.isEmpty()) {
                        quickOpenStatus.setText("Sem resultados.");
                    } else {
                        String msg = items.size() + " resultado(s).";
                        if (Boolean.TRUE.equals(truncated)) msg += " Resultado limitado (mostrando os primeiros).";
                        quickOpenStatus.setText(msg);
                    }
                }
            } catch (Exception ex) {
                if (quickOpenList != null) quickOpenList.getItems().clear();
                if (quickOpenStatus != null) quickOpenStatus.setText("Erro ao ler resultados da busca.");
                showError("Busca no projeto", "Nao foi possivel interpretar o resultado: " + ex.getMessage());
            }
        }, err -> {
            if (seq != quickOpenSeq) return;
            if (!"text".equals(quickOpenMode)) return;
            if (quickOpenList != null) quickOpenList.getItems().clear();
            String msg = err == null || err.getMessage() == null ? "erro desconhecido" : err.getMessage();
            if (quickOpenStatus != null) {
                if (msg.contains("400")) {
                    quickOpenStatus.setText("Erro na busca: verifique a expressao/regex.");
                    showError("Busca no projeto", "A busca falhou (expressao invalida ou requisicao incorreta).\n\n" + msg);
                } else {
                    quickOpenStatus.setText("Erro ao buscar no projeto.");
                    showError("Busca no projeto", msg);
                }
            }
        });
    }

    private void showIntelligenceModal() {
        if (intelligenceModal == null) {
            VBox panel = buildIntelligencePanel();
            intelligenceModal = new Stage();
            styleModalStage(intelligenceModal, "Analisador de Projetos");
            try {
                Stage owner = primaryStage();
                if (owner != null) intelligenceModal.initOwner(owner);
                intelligenceModal.initModality(Modality.NONE);
            } catch (Exception e) { log("[intel] initOwner/modality: " + e.getMessage()); }
            HBox titleBar = buildModalTitleBar(intelligenceModal, "Analisador de Projetos");
            ScrollPane scroll = new ScrollPane(panel);
            scroll.setFitToWidth(true);
            scroll.setFitToHeight(true);
            scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
            scroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
            scroll.getStyleClass().add("intel-scroll");
            VBox.setVgrow(scroll, Priority.ALWAYS);
            VBox root = new VBox(0, titleBar, scroll);
            Scene scene = new Scene(root, 1345, 780);
            try { java.net.URL css = NoturnoDesktop.class.getResource("/style.css"); if (css != null) scene.getStylesheets().add(css.toExternalForm()); } catch (Exception ignored) {}
            intelligenceModal.setScene(scene);
            intelligenceModal.setMinWidth(1190);
            intelligenceModal.setMinHeight(560);
        }
        intelligenceModal.show();
        intelligenceModal.toFront();
        if (intelligenceRefresh != null) intelligenceRefresh.run();
    }



    private static String statusClassForMirror(String status) {
        String s = status == null ? "" : status.trim().toUpperCase(java.util.Locale.ROOT);
        if ("CONCLUIDO".equals(s) || "VALIDADO".equals(s)) return "mirror-status-ok";
        if ("EXECUTANDO".equals(s)) return "mirror-status-exec";
        if ("ERRO".equals(s)) return "mirror-status-erro";
        return "mirror-status-pendente";
    }

    private static void applyMirrorStatusStyle(Label lbl, String status) {
        if (lbl == null) return;
        lbl.getStyleClass().removeAll("mirror-status-ok", "mirror-status-exec", "mirror-status-erro", "mirror-status-pendente");
        lbl.getStyleClass().add(statusClassForMirror(status));
    }

    /** Verifica se um status de espelhamento corresponde ao filtro escolhido (Todos/Pendente/Executando/Concluído/Erro). */
    private static boolean statusMatchesMirrorFilter(String filter, String status) {
        if (filter == null || filter.isEmpty() || "Todos".equals(filter)) return true;
        String cls = statusClassForMirror(status);
        if ("Pendente".equals(filter)) return "mirror-status-pendente".equals(cls);
        if ("Executando".equals(filter)) return "mirror-status-exec".equals(cls);
        if ("Concluído".equals(filter)) return "mirror-status-ok".equals(cls);
        if ("Erro".equals(filter)) return "mirror-status-erro".equals(cls);
        return true;
    }

    private VBox buildIntelligencePanel() {
        Label kicker = new Label("ANALISADOR DE PROJETOS");
        kicker.getStyleClass().add("panel-kicker");
        Label title = new Label("Inventário e documentação");
        title.getStyleClass().add("panel-title");
        Label sub = new Label("Etapa 1: clique em Inventariar.");
        sub.getStyleClass().add("panel-sub");
        sub.setWrapText(true);
        VBox titles = new VBox(2, kicker, title, sub);

        // ----- Ações principais -----
        final Button runBtn = new Button("Inventariar");
        runBtn.getStyleClass().add("primary-cta");
        final Button cancelBtn = new Button("Cancelar");
        cancelBtn.getStyleClass().add("ghost-btn");
        final Button refreshBtn = new Button("Atualizar");
        refreshBtn.getStyleClass().add("ghost-btn");
        final Button openIndexBtn = new Button("Abrir índice");
        openIndexBtn.getStyleClass().add("ghost-btn");

        final ProgressBar progress = new ProgressBar(0);
        progress.setMaxWidth(Double.MAX_VALUE);
        progress.getStyleClass().add("jdk-progress");
        progress.setVisible(false); progress.setManaged(false);
        final Label statusLbl = new Label("Pronto.");
        statusLbl.getStyleClass().add("muted");
        statusLbl.setWrapText(true);

        // ----- Contadores -----
        final Label totalLbl = new Label("0"); final Label dirsLbl = new Label("0");
        final Label processedLbl = new Label("0"); final Label validatedLbl = new Label("0");
        final Label binariesLbl = new Label("0"); final Label pendingLbl = new Label("0");
        final Label errorsLbl = new Label("0"); final Label ignoredLbl = new Label("0");

        GridPane grid = new GridPane();
        grid.setHgap(14); grid.setVgap(6); grid.getStyleClass().add("jdk-summary");
        int r = 0;
        addJdkSummaryRow(grid, r++, "Arquivos inventariados:", totalLbl);
        addJdkSummaryRow(grid, r++, "Diretórios percorridos:", dirsLbl);
        addJdkSummaryRow(grid, r++, "Processados:", processedLbl);
        addJdkSummaryRow(grid, r++, "Validados (textuais):", validatedLbl);
        addJdkSummaryRow(grid, r++, "Binários (não convertidos):", binariesLbl);
        addJdkSummaryRow(grid, r++, "Pendentes:", pendingLbl);
        addJdkSummaryRow(grid, r++, "Erros:", errorsLbl);
        addJdkSummaryRow(grid, r++, "Ignorados:", ignoredLbl);

        // ----- Filtros da tabela de arquivos espelhados -----
        final TextField filesFilter = new TextField();
        filesFilter.setPromptText("Filtrar arquivo/caminho...");
        final ComboBox<String> filesStatusFilter = new ComboBox<String>();
        filesStatusFilter.getItems().addAll("Todos", "Pendente", "Executando", "Concluído", "Erro");
        filesStatusFilter.setValue("Todos");
        filesStatusFilter.setPrefWidth(150);
        HBox filesFilterRow = new HBox(8, filesFilter, filesStatusFilter);
        filesFilterRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(filesFilter, Priority.ALWAYS);
        final java.util.List<String> filesAll = new java.util.ArrayList<String>();

        final GridPane filesTable = new GridPane();
        filesTable.setHgap(10);
        filesTable.setVgap(4);
        filesTable.getStyleClass().add("mirror-table");
        final VBox filesBox = new VBox(6, filesTable);
        filesBox.setFillWidth(true);
        final ScrollPane filesScroll = new ScrollPane(filesBox);
        filesScroll.setFitToWidth(true);
        filesScroll.setPrefViewportHeight(280);
        filesScroll.getStyleClass().add("env-scroll");

        final Label filesTitle = new Label("Arquivos");
        filesTitle.getStyleClass().add("section-label");
        final Label filesHint = new Label("Clique em \"Explicar\" para gerar um .md em .noturno/explanations (em segundo plano, via Ollama chat nativo).");
        filesHint.getStyleClass().add("muted");
        filesHint.setWrapText(true);

        final TextArea details = new TextArea();
        details.setEditable(false);
        details.setWrapText(false);
        details.setPrefRowCount(12);
        details.getStyleClass().add("output-area");
        final String[] detailsSource = new String[]{""};

        final Timeline[] poll = new Timeline[1];
        final Runnable[] loadFilesRef = new Runnable[1];

        // Re-render da tabela de arquivos espelhados respeitando os filtros de texto/status.
        final Runnable applyFilesFilter = new Runnable() { @Override public void run() {
            filesTable.getChildren().clear();
            filesTable.getColumnConstraints().clear();
            Label h1 = new Label("Arquivo"); h1.getStyleClass().add("mirror-table-header"); h1.setMaxWidth(Double.MAX_VALUE);
            Label h2 = new Label("Caminho original"); h2.getStyleClass().add("mirror-table-header"); h2.setMaxWidth(Double.MAX_VALUE);
            Label h3 = new Label("Status"); h3.getStyleClass().add("mirror-table-header"); h3.setMaxWidth(Double.MAX_VALUE);
            Label h4 = new Label("Ação"); h4.getStyleClass().add("mirror-table-header"); h4.setMaxWidth(Double.MAX_VALUE);
            filesTable.add(h1, 0, 0); filesTable.add(h2, 1, 0); filesTable.add(h3, 2, 0); filesTable.add(h4, 3, 0);
            if (filesAll.isEmpty()) {
                Label empty = new Label("Nenhum arquivo espelhado ainda. Execute o espelhamento.");
                empty.getStyleClass().add("muted");
                filesTable.add(empty, 0, 1, 4, 1);
                return;
            }
            String f = filesFilter.getText() == null ? "" : filesFilter.getText().trim().toLowerCase(java.util.Locale.ROOT);
            final String sf = filesStatusFilter.getValue() == null ? "Todos" : filesStatusFilter.getValue();
            int row = 1; boolean any = false;
            for (final String item : filesAll) {
                final String path = nz(extractJsonString(item, "path"));
                final String name = nz(extractJsonString(item, "name"));
                final String st = nz(extractJsonString(item, "explainStatus"));
                final String explainMd = nz(extractJsonString(item, "explainMd"));
                if (!f.isEmpty()) {
                    boolean txt = name.toLowerCase(java.util.Locale.ROOT).contains(f) || path.toLowerCase(java.util.Locale.ROOT).contains(f);
                    if (!txt) continue;
                }
                final String stVal = st.isEmpty() ? "PENDENTE" : st;
                if (!statusMatchesMirrorFilter(sf, stVal)) continue;

                Label nameLbl = new Label(name.isEmpty() ? path : name);
                nameLbl.getStyleClass().add("mirror-table-cell");
                Label pathLbl = new Label(path); pathLbl.getStyleClass().add("mirror-table-path");
                final Label stLbl = new Label(stVal);
                stLbl.getStyleClass().addAll("mirror-table-status", statusClassForMirror(stVal));

                final Button explainBtn = new Button("EXECUTANDO".equalsIgnoreCase(st) ? "Gerando..." : "Explicar");
                explainBtn.getStyleClass().add("ghost-btn");
                explainBtn.setDisable("EXECUTANDO".equalsIgnoreCase(st));
                final Button openBtn = new Button("Abrir .md");
                openBtn.getStyleClass().add("ghost-btn");
                openBtn.setDisable(explainMd.isEmpty());

                explainBtn.setOnAction(ev -> {
                    explainBtn.setDisable(true);
                    explainBtn.setText("Gerando...");
                    stLbl.setText("EXECUTANDO"); applyMirrorStatusStyle(stLbl, "EXECUTANDO");
                    runAsync(null, new Task<String>() {
                        @Override protected String call() throws Exception {
                            String body = "{\"path\":\"" + path.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}";
                            return httpSend(apiBase() + "/intelligence/mirror/explain", "POST", body, true);
                        }
                    }, resp -> {
                        status("Explicação iniciada: " + path);
                        final Timeline[] p2 = new Timeline[1];
                        final boolean[] p2InFlight = new boolean[]{false};
                        final int[] p2Cycles = new int[]{0};
                        p2[0] = new Timeline(new KeyFrame(Duration.millis(1500), ev2 -> {
                            if (p2Cycles[0]++ >= 60) { if (p2[0] != null) { p2[0].stop(); p2[0] = null; } explainBtn.setDisable(false); explainBtn.setText("Explicar"); return; }
                            if (p2InFlight[0]) return;
                            p2InFlight[0] = true;
                            runAsync(null, new Task<String>() {
                                @Override protected String call() throws Exception {
                                    return httpGet(apiBase() + "/intelligence/mirror/explain/status?path=" + java.net.URLEncoder.encode(path, "UTF-8"), true);
                                }
                            }, sj -> {
                                p2InFlight[0] = false;
                                String sst = nz(extractJsonString(sj, "status"));
                                String smd = nz(extractJsonString(sj, "explainMd"));
                                String serr = nz(extractJsonString(sj, "error"));
                                if (!sst.isEmpty()) { stLbl.setText(sst); applyMirrorStatusStyle(stLbl, sst); }
                                if ("CONCLUIDO".equalsIgnoreCase(sst)) {
                                    explainBtn.setDisable(false);
                                    explainBtn.setText("Explicar");
                                    openBtn.setDisable(smd.isEmpty());
                                    status("Explicação gerada: " + path);
                                    if (p2[0] != null) { p2[0].stop(); p2[0] = null; }
                                    loadFilesRef[0].run();
                                } else if ("ERRO".equalsIgnoreCase(sst)) {
                                    explainBtn.setDisable(false);
                                    explainBtn.setText("Explicar");
                                    stLbl.setText("ERRO"); applyMirrorStatusStyle(stLbl, "ERRO");
                                    showError("Analisador de Projetos", serr.isEmpty() ? "Falha ao gerar explicação." : serr);
                                    if (p2[0] != null) { p2[0].stop(); p2[0] = null; }
                                    loadFilesRef[0].run();
                                }
                            }, err2 -> { p2InFlight[0] = false; log("[intel] falha ao consultar explicação: " + err2.getMessage()); });
                        }));
                        p2[0].setCycleCount(Timeline.INDEFINITE);
                        p2[0].play();
                    }, err -> {
                        explainBtn.setDisable(false);
                        explainBtn.setText("Explicar");
                        stLbl.setText("ERRO");
                        showError("Analisador de Projetos", err.getMessage());
                    });
                });

                openBtn.setOnAction(ev -> {
                    String md = explainMd;
                    if (md.isEmpty()) {
                        runAsync(null, new Task<String>() {
                            @Override protected String call() throws Exception {
                                return httpGet(apiBase() + "/intelligence/mirror/explain/status?path=" + java.net.URLEncoder.encode(path, "UTF-8"), true);
                            }
                        }, sj -> {
                            String smd = nz(extractJsonString(sj, "explainMd"));
                            if (!smd.isEmpty()) openFileInEditor(smd);
                            else showInfo("Explicação ainda não gerada para este arquivo.");
                        }, err -> showError("Analisador de Projetos", err.getMessage()));
                        return;
                    }
                    openFileInEditor(md);
                });

                HBox actionsCell = new HBox(6, explainBtn, openBtn);
                actionsCell.setAlignment(Pos.CENTER_LEFT);
                filesTable.add(nameLbl, 0, row);
                filesTable.add(pathLbl, 1, row);
                filesTable.add(stLbl, 2, row);
                filesTable.add(actionsCell, 3, row);
                row++;
                any = true;
            }
            if (!any) {
                Label empty = new Label("Nenhum arquivo corresponde ao filtro.");
                empty.getStyleClass().add("muted");
                filesTable.add(empty, 0, 1, 4, 1);
            }
        } };

        loadFilesRef[0] = new Runnable() {
            @Override public void run() {
                runAsync(null, new Task<String>() {
                    @Override protected String call() throws Exception {
                        return httpGet(apiBase() + "/intelligence/mirror/files", true);
                    }
                }, json -> {
                    filesAll.clear();
                    filesAll.addAll(extractJsonObjects(json, "files"));
                    applyFilesFilter.run();
                }, err -> {
                    filesTable.getChildren().clear();
                    Label l = new Label("Falha ao carregar arquivos: " + err.getMessage());
                    l.getStyleClass().add("muted"); l.setWrapText(true);
                    filesTable.add(l, 0, 0);
                });
            }
        };
        filesFilter.textProperty().addListener((obs, o, n) -> applyFilesFilter.run());
        filesStatusFilter.valueProperty().addListener((obs, o, n) -> applyFilesFilter.run());

        final boolean[] statusInFlight = new boolean[]{false};
        final int[] pollCycles = new int[]{0};
        final Runnable renderStatus = new Runnable() {
            @Override public void run() {
                if (statusInFlight[0]) return;
                statusInFlight[0] = true;
                runAsync(null, new Task<String>() {
                    @Override protected String call() throws Exception {
                        return httpGet(apiBase() + "/intelligence/mirror/status", true);
                    }
                }, json -> {
                    statusInFlight[0] = false;
                    totalLbl.setText(String.valueOf(extractJsonInt(json, "totalFiles")));
                    dirsLbl.setText(String.valueOf(extractJsonInt(json, "directories")));
                    processedLbl.setText(String.valueOf(extractJsonInt(json, "processed")));
                    validatedLbl.setText(String.valueOf(extractJsonInt(json, "validated")));
                    binariesLbl.setText(String.valueOf(extractJsonInt(json, "binaries")));
                    pendingLbl.setText(String.valueOf(extractJsonInt(json, "pending")));
                    errorsLbl.setText(String.valueOf(extractJsonInt(json, "errors")));
                    ignoredLbl.setText(String.valueOf(extractJsonInt(json, "ignored")));
                    String msg = nz(extractJsonString(json, "message"));
                    boolean running = json != null && json.contains("\"running\":true");
                    statusLbl.setText(msg.isEmpty() ? (running ? "Executando..." : "Pronto.") : msg);
                    int total = Math.max(0, extractJsonInt(json, "totalFiles"));
                    int proc = Math.max(0, extractJsonInt(json, "processed"));
                    progress.setVisible(running); progress.setManaged(running);
                    if (running && total > 0) progress.setProgress((double) proc / (double) total);
                    else if (!running) progress.setProgress(0);
                    if (!running && poll[0] != null) { poll[0].stop(); poll[0] = null; runBtn.setDisable(false); loadFilesRef[0].run(); }
                }, err -> { statusInFlight[0] = false; statusLbl.setText("Falha ao consultar status: " + err.getMessage()); });
            }
        };

        runBtn.setOnAction(e -> {
            runBtn.setDisable(true);
            progress.setVisible(true); progress.setManaged(true); progress.setProgress(-1);
            statusLbl.setText("Iniciando inventario e espelhamento...");
            runAsync("Executando espelhamento .noturno...", new Task<String>() {
                @Override protected String call() throws Exception {
                    return httpSend(apiBase() + "/intelligence/mirror/run", "POST", "{}", true);
                }
            }, json -> {
                renderStatus.run();
                loadFilesRef[0].run();
                runBtn.setDisable(false);
                status("Espelhamento concluído.");
            }, err -> {
                runBtn.setDisable(false);
                progress.setVisible(false); progress.setManaged(false);
                statusLbl.setText("Falha: " + err.getMessage());
                showError("Analisador de Projetos", err.getMessage());
            });
            if (poll[0] != null) { poll[0].stop(); }
            pollCycles[0] = 0;
            poll[0] = new Timeline(new KeyFrame(Duration.millis(1200), ev -> {
                if (pollCycles[0]++ >= 60) {
                    if (poll[0] != null) { poll[0].stop(); poll[0] = null; }
                    runBtn.setDisable(false);
                    progress.setVisible(false); progress.setManaged(false);
                    statusLbl.setText("Acompanhamento encerrado (tempo limite).");
                    return;
                }
                renderStatus.run();
            }));
            poll[0].setCycleCount(Timeline.INDEFINITE);
            poll[0].play();
        });

        cancelBtn.setOnAction(e -> runAsync(null, new Task<String>() {
            @Override protected String call() throws Exception { return httpSend(apiBase() + "/intelligence/mirror/cancel", "POST", "{}", true); }
        }, json -> { statusLbl.setText("Cancelamento solicitado..."); renderStatus.run(); }, err -> statusLbl.setText("Falha ao cancelar: " + err.getMessage())));

        refreshBtn.setOnAction(e -> { renderStatus.run(); loadFilesRef[0].run(); });

        openIndexBtn.setOnAction(e -> runAsync(null, new Task<String>() {
            @Override protected String call() throws Exception { return httpGet(apiBase() + "/intelligence/mirror/index", true); }
        }, json -> {
            String content = extractJsonString(json, "content");
            if (content == null || content.trim().isEmpty()) {
                showInfo("Indice ainda não gerado. Execute o espelhamento.");
                return;
            }
            details.setText(content);
            statusLbl.setText("Índice .noturno/project-index.md carregado.");
        }, err -> showError("Índice .noturno", err.getMessage())));

        HBox actions = new HBox(8, cancelBtn, refreshBtn, openIndexBtn);
        actions.setAlignment(Pos.CENTER_LEFT);

        // ---- Secao "Tarefas" ----
        final ProgressBar dictProgress = new ProgressBar(0);
        dictProgress.setMaxWidth(Double.MAX_VALUE); dictProgress.getStyleClass().add("jdk-progress");
        final Label dictLbl = new Label("Aguardando"); dictLbl.getStyleClass().add("muted");
                final Button dictBtn = new Button("Inventariar + Dicionario/Overview"); dictBtn.getStyleClass().add("primary-cta"); dictBtn.setMinWidth(230);
        final Button dictStop = new Button("Parar"); dictStop.getStyleClass().add("ghost-btn"); dictStop.setDisable(true);

        final Timeline[] dictPoll = new Timeline[1];
        final Runnable[] loadDictTableRef = new Runnable[1];
        final String[] dictActive = new String[]{""}; // dict | dictExplain
        final boolean[] dictInFlight = new boolean[]{false};
        final int[] dictPollCycles = new int[]{0};

        final Runnable stopDictPoll = new Runnable() { @Override public void run() {
            if (dictPoll[0] != null) { dictPoll[0].stop(); dictPoll[0] = null; }
            dictBtn.setDisable(false);
            dictStop.setDisable(true);
            dictActive[0] = "";
        } };

        final java.util.function.Consumer<String> refreshDictProgress = (mode) -> {
            try {
                String root = currentWorkspaceRoot == null ? "" : currentWorkspaceRoot;
                if (root.isEmpty()) return;
                java.io.File sym = new java.io.File(root, ".noturno/documentation/dictionary/SYMBOL_INDEX.md");
                if (sym.exists()) {
                    dictProgress.setProgress(1);
                    dictLbl.setText("100% (ja gerado)");
                }
            } catch (Exception ignored) {}
        };
        refreshDictProgress.accept("");

        final Runnable startDictPoll = new Runnable() { @Override public void run() {
            if (dictPoll[0] != null) { dictPoll[0].stop(); }
            dictPollCycles[0] = 0;
            dictPoll[0] = new Timeline(new KeyFrame(Duration.millis(1200), evp -> {
                if (dictPollCycles[0]++ >= 60) { if (dictPoll[0] != null) { dictPoll[0].stop(); dictPoll[0] = null; } return; }
                if (dictInFlight[0]) return;
                dictInFlight[0] = true;
                runAsync(null, new Task<String>() { @Override protected String call() throws Exception { return httpGet(apiBase() + "/intelligence/dictionary/status", true); } },
                    sj -> {
                        dictInFlight[0] = false;
                        String msg = nz(extractJsonString(sj, "message"));
                        String processed = nz(extractJsonString(sj, "processed"));
                        String total = nz(extractJsonString(sj, "total"));
                        String symbols = nz(extractJsonString(sj, "symbols"));
                        double prog = -1;
                        try { int t = Integer.parseInt(total.isEmpty()?"0":total); int pDone = Integer.parseInt(processed.isEmpty()?"0":processed); if (t > 0) prog = ((double)pDone/(double)t); } catch (Exception ignored) {}
                        String pct = prog >= 0 ? ((int)Math.round(prog*100)) + "% ("+processed+"/"+total+")" : "em andamento";
                        String txt = (msg.isEmpty()?"Executando...":msg) + " | " + pct + (symbols.isEmpty()?"":" | simbolos=" + symbols);
                        if ("dict".equals(dictActive[0])) { dictProgress.setProgress(prog < 0 ? -1 : prog); dictLbl.setText(txt); }
                    }, err -> { dictInFlight[0] = false; log("[intel] falha ao consultar progresso do dicionário: " + err.getMessage()); });
            }));
            dictPoll[0].setCycleCount(Timeline.INDEFINITE);
            dictPoll[0].play();
        } };

        final Runnable doDictCancel = new Runnable() { @Override public void run() {
            runAsync(null, new Task<String>() { @Override protected String call() throws Exception { return httpSend(apiBase() + "/intelligence/dictionary/cancel", "POST", "{}", true); } },
                r -> { if ("dict".equals(dictActive[0])) dictLbl.setText(dictLbl.getText() + " (cancelando...)"); },
                err -> log("[intel] falha ao cancelar geração do dicionário: " + err.getMessage()));
        } };
        dictStop.setOnAction(e -> { dictStop.setDisable(true); doDictCancel.run(); });

        final ProgressIndicator dictSpinner = new ProgressIndicator();
        dictSpinner.setMaxSize(22,22); dictSpinner.setPrefSize(22,22);
        dictSpinner.setVisible(false); dictSpinner.setManaged(false);
        final Task<?>[] dictFlowTask = new Task<?>[1];

        dictBtn.setOnAction(e -> {
            dictActive[0] = "dict"; dictBtn.setDisable(true); dictStop.setDisable(false);
            dictSpinner.setVisible(true); dictSpinner.setManaged(true);
            dictProgress.setProgress(-1); dictLbl.setText("0% - inventariando/espelhando arquivos (.md fieis)..."); status("Inventariando e espelhando arquivos...");
            Task<Void> flow = new Task<Void>() {
                @Override protected Void call() throws Exception {
                    // 1) inventario + espelho fiel (.md)
                    httpSend(apiBase() + "/intelligence/mirror/run", "POST", "{}", true);
                    boolean mirrorDone = false;
                    for (int i = 0; i < 3600 && !mirrorDone; i++) {
                        if (isCancelled()) break;
                        Thread.sleep(1000);
                        String sj = httpGet(apiBase() + "/intelligence/mirror/status", true);
                        String running = nz(extractJsonString(sj, "running"));
                        String proc = nz(extractJsonString(sj, "processed"));
                        String total = nz(extractJsonString(sj, "totalFiles"));
                        String phase = nz(extractJsonString(sj, "phase"));
                        int t = 0; int pDone = 0; try { t=Integer.parseInt(total.isEmpty()?"0":total);} catch(Exception ignored){} try { pDone=Integer.parseInt(proc.isEmpty()?"0":proc);} catch(Exception ignored){}
                        final int tt=t, pp=pDone; final String ph=phase;
                        Platform.runLater(() -> {
                            double prog = tt>0 ? ((double)pp/(double)tt) : -1;
                            dictProgress.setProgress(prog < 0 ? -1 : prog);
                            dictLbl.setText((prog>=0?((int)Math.round(prog*100))+"%":"...") + " - espelhando .md ("+pp+"/"+tt+")" + (ph.isEmpty()?"":" ["+ph+"]"));
                            renderStatus.run(); loadFilesRef[0].run();
                        });
                        mirrorDone = !"true".equalsIgnoreCase(running);
                    }
                    // 2) dicionario + overview (em cima dos .md espelhados)
                    Platform.runLater(() -> { dictProgress.setProgress(-1); dictLbl.setText("Espelho concluido. Gerando dicionario + overview..."); status("Gerando dicionario e overview..."); startDictPoll.run(); });
                    String json = httpSend(apiBase() + "/intelligence/dictionary/build", "POST", "{\"explain\":false}", true);
                    final String msg = nz(extractJsonString(json, "message"));
                    final String symbols = nz(extractJsonString(json, "symbols"));
                    final String files = nz(extractJsonString(json, "files"));
                    final String scanned = nz(extractJsonString(json, "filesScanned"));
                    Platform.runLater(() -> { stopDictPoll.run(); dictProgress.setProgress(1); dictLbl.setText("100% - " + msg + " | simbolos=" + symbols + " | arquivos=" + files + " | escaneados=" + scanned); status("Dicionario e overview gerados."); });
                    return null;
                }
            };
            flow.setOnSucceeded(ev -> { dictSpinner.setVisible(false); dictSpinner.setManaged(false); dictBtn.setDisable(false); dictStop.setDisable(true); dictActive[0]=""; refreshDictProgress.accept(""); if (loadDictTableRef[0]!=null) loadDictTableRef[0].run(); renderStatus.run(); loadFilesRef[0].run(); });
            flow.setOnFailed(ev -> { dictSpinner.setVisible(false); dictSpinner.setManaged(false); dictBtn.setDisable(false); dictStop.setDisable(true); dictActive[0]=""; stopDictPoll.run(); Throwable ex = flow.getException(); dictProgress.setProgress(0); dictLbl.setText("Erro: " + (ex==null?"falha":ex.getMessage())); showError("Dicionario", ex==null?"Falha":ex.getMessage()); });
            dictFlowTask[0] = flow;
            Thread th = new Thread(flow, "mirror+dict-flow"); th.setDaemon(true); th.start();
        });
        dictStop.setOnAction(e -> {
            dictStop.setDisable(true);
            if (dictFlowTask[0] != null) dictFlowTask[0].cancel(true);
            runAsync(null, new Task<String>() { @Override protected String call() throws Exception { try { httpSend(apiBase() + "/intelligence/mirror/cancel", "POST", "{}", true); } catch(Exception ignored){} return httpSend(apiBase() + "/intelligence/dictionary/cancel", "POST", "{}", true); } }, rr -> {}, err2 -> {});
            dictSpinner.setVisible(false); dictSpinner.setManaged(false);
            dictBtn.setDisable(false);
            dictLbl.setText(dictLbl.getText() + " (cancelando...)");
        });

        final Button explainAllBtn = new Button("Explicar arquivos");
        explainAllBtn.getStyleClass().add("primary-cta");
        explainAllBtn.setMinWidth(230);
        final ComboBox<String> explainAllScope = new ComboBox<String>();
        explainAllScope.getItems().addAll("Pendentes", "Somente erros", "Todos");
        explainAllScope.setValue("Pendentes");
        explainAllScope.setPrefWidth(150);
        final Button stopExplainAllBtn = new Button("Parar");
        stopExplainAllBtn.getStyleClass().add("ghost-btn");
        stopExplainAllBtn.setDisable(true);
        final ProgressBar explainAllProgress = new ProgressBar(0);
        explainAllProgress.setMaxWidth(Double.MAX_VALUE);
        explainAllProgress.getStyleClass().add("jdk-progress");
        final Label explainAllLbl = new Label("Explicação em lote: 0% (0/0)");
        explainAllLbl.getStyleClass().add("muted");
        explainAllLbl.setWrapText(true);
        // progresso inicial (considera o que ja foi explicado)
        runAsync(null, new Task<String>() { @Override protected String call() throws Exception { return httpGet(apiBase() + "/intelligence/mirror/files", true); } },
            json -> {
                java.util.List<String> items = extractJsonObjects(json, "files");
                int total=0, done=0; for (String it: items) { String pth=nz(extractJsonString(it,"path")); if (pth.isEmpty()) continue; total++; if ("CONCLUIDO".equalsIgnoreCase(nz(extractJsonString(it,"explainStatus")))) done++; }
                final int t=total, d=done; double prog = t<=0?0:((double)d/(double)t);
                explainAllProgress.setProgress(prog);
                explainAllLbl.setText("Explicação em lote: " + (int)Math.round(prog*100) + "% ("+d+"/"+t+")" + (t>0 && d>=t ? " - concluído" : ""));
            }, err -> log("[intel] falha ao carregar progresso do lote: " + err.getMessage()));
        final boolean[] explainAllStop = new boolean[]{false};
        final boolean[] explainAllRunning = new boolean[]{false};

        explainAllBtn.setOnAction(ev -> {
            if (explainAllRunning[0]) return;
            explainAllStop[0] = false;
            explainAllRunning[0] = true;
            explainAllBtn.setDisable(true);
            stopExplainAllBtn.setDisable(false);
            explainAllProgress.setProgress(0);
            explainAllLbl.setText("Explicação em lote: preparando...");
            final String scope = explainAllScope.getValue() == null ? "Pendentes" : explainAllScope.getValue();
            Task<Void> batch = new Task<Void>() {
                @Override protected Void call() throws Exception {
                    String json = httpGet(apiBase() + "/intelligence/mirror/files", true);
                    java.util.List<String> items = extractJsonObjects(json, "files");
                    java.util.List<String> paths = new java.util.ArrayList<String>();
                    int alreadyDone = 0;
                    int totalAll = 0;
                    for (String item : items) {
                        String p = nz(extractJsonString(item, "path"));
                        String st = nz(extractJsonString(item, "explainStatus"));
                        if (p.isEmpty()) continue;
                        totalAll++;
                        boolean concluido = "CONCLUIDO".equalsIgnoreCase(st);
                        boolean erro = "ERRO".equalsIgnoreCase(st);
                        if (concluido) alreadyDone++;
                        if ("Todos".equals(scope)) { if (!concluido) paths.add(p); }
                        else if ("Somente erros".equals(scope)) { if (erro) paths.add(p); }
                        else { if (!concluido && !erro) paths.add(p); }
                    }
                    final int totalAllF = totalAll;
                    final int alreadyDoneF = alreadyDone;
                    if (totalAll == 0) {
                        Platform.runLater(() -> { explainAllProgress.setProgress(1); explainAllLbl.setText("Explicação em lote: 100% (0/0)"); });
                    } else {
                        final int pct0 = (int) Math.round((alreadyDoneF * 100.0) / Math.max(1, totalAllF));
                        Platform.runLater(() -> {
                            explainAllProgress.setProgress(totalAllF <= 0 ? 1 : ((double) alreadyDoneF / (double) totalAllF));
                            explainAllLbl.setText("Explicação em lote: " + pct0 + "% (" + alreadyDoneF + "/" + totalAllF + ")" + (paths.isEmpty() ? " - nada a fazer" : " - iniciando"));
                        });
                    }
                    int done = 0;
                    for (int i = 0; i < paths.size(); i++) {
                        if (explainAllStop[0]) break;
                        final String path = paths.get(i);
                        final int doneBefore = alreadyDoneF + done;
                        Platform.runLater(() -> {
                            int pct = (int) Math.round((doneBefore * 100.0) / Math.max(1, totalAllF));
                            explainAllLbl.setText("Explicação em lote: " + pct + "% (" + doneBefore + "/" + totalAllF + ") - analisando " + path);
                            explainAllProgress.setProgress(totalAllF <= 0 ? 1 : ((double) doneBefore / (double) totalAllF));
                            loadFilesRef[0].run();
                        });
                        String body = "{\"path\":\"" + path.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}";
                        httpSend(apiBase() + "/intelligence/mirror/explain", "POST", body, true);
                        // poll ate concluir/erro/parar (sem recarregar a tabela a cada tick)
                        boolean finished = false;
                        String lastStatus = "EXECUTANDO";
                        for (int tries = 0; tries < 600 && !finished && !explainAllStop[0]; tries++) {
                            Thread.sleep(1500);
                            String sj = httpGet(apiBase() + "/intelligence/mirror/explain/status?path=" + java.net.URLEncoder.encode(path, "UTF-8"), true);
                            String sst = nz(extractJsonString(sj, "status"));
                            if (sst != null && !sst.isEmpty()) lastStatus = sst;
                            if ("CONCLUIDO".equalsIgnoreCase(sst) || "ERRO".equalsIgnoreCase(sst)) finished = true;
                        }
                        done++;
                        final int doneNow = alreadyDoneF + done;
                        final String finalStatus = lastStatus;
                        Platform.runLater(() -> {
                            double p = totalAllF <= 0 ? 1 : ((double) doneNow / (double) totalAllF);
                            explainAllProgress.setProgress(p);
                            explainAllLbl.setText("Explicação em lote: " + (int) Math.round(p * 100) + "% (" + doneNow + "/" + totalAllF + ")" + (explainAllStop[0] ? " (parado)" : "") + " - último: " + finalStatus);
                            loadFilesRef[0].run();
                        });
                    }
                    final int doneFinal = alreadyDoneF + done;
                    final boolean stopped = explainAllStop[0];
                    Platform.runLater(() -> {
                        explainAllRunning[0] = false;
                        explainAllBtn.setDisable(false);
                        stopExplainAllBtn.setDisable(true);
                        double p = totalAllF <= 0 ? 1 : ((double) doneFinal / (double) totalAllF);
                        explainAllProgress.setProgress(p);
                        explainAllLbl.setText("Explicação em lote: " + (int) Math.round(p * 100) + "% (" + doneFinal + "/" + totalAllF + ")" + (stopped ? " - interrompido" : " - concluído"));
                        loadFilesRef[0].run();
                    });
                    return null;
                }
            };
            batch.setOnFailed(e2 -> {
                explainAllRunning[0] = false;
                explainAllBtn.setDisable(false);
                stopExplainAllBtn.setDisable(true);
                Throwable ex = batch.getException();
                explainAllLbl.setText("Explicação em lote: erro - " + (ex == null ? "falha" : ex.getMessage()));
                showError("Analisador de Projetos", ex == null ? "Falha ao analisar arquivos." : ex.getMessage());
            });
            Thread th = new Thread(batch, "mirror-explain-all");
            th.setDaemon(true);
            th.start();
        });

        stopExplainAllBtn.setOnAction(ev -> {
            explainAllStop[0] = true;
            stopExplainAllBtn.setDisable(true);
            explainAllLbl.setText(explainAllLbl.getText() + " (parando...)");
        });

        // placeholder de escopo para alinhar colunas
        final ComboBox<String> dictScopeDummy = new ComboBox<String>();
        dictScopeDummy.getItems().addAll("-");
        dictScopeDummy.setValue("-");
        dictScopeDummy.setPrefWidth(150);
        dictScopeDummy.setMinWidth(150);
        dictScopeDummy.setMaxWidth(150);
        dictScopeDummy.setVisible(false); dictScopeDummy.setManaged(true);

        dictBtn.setMinWidth(230); dictBtn.setPrefWidth(230);
        explainAllBtn.setMinWidth(230); explainAllBtn.setPrefWidth(230);
        explainAllScope.setPrefWidth(150); explainAllScope.setMinWidth(150); explainAllScope.setMaxWidth(150);
        dictStop.setMinWidth(70); dictStop.setPrefWidth(70);
        stopExplainAllBtn.setMinWidth(70); stopExplainAllBtn.setPrefWidth(70);
        dictLbl.setMinWidth(260); dictLbl.setPrefWidth(260);
        explainAllLbl.setMinWidth(260); explainAllLbl.setPrefWidth(260);

        final Button dictExplainAllBtn = new Button("Explicar dicionario");
        dictExplainAllBtn.getStyleClass().add("primary-cta");
        dictExplainAllBtn.setMinWidth(230); dictExplainAllBtn.setPrefWidth(230);
        final ComboBox<String> dictExplainScope = new ComboBox<String>();
        dictExplainScope.getItems().addAll("Pendentes", "Somente erros", "Todos");
        dictExplainScope.setValue("Pendentes");
        dictExplainScope.setPrefWidth(150); dictExplainScope.setMinWidth(150); dictExplainScope.setMaxWidth(150);
        final Button dictExplainStopBtn = new Button("Parar");
        dictExplainStopBtn.getStyleClass().add("ghost-btn"); dictExplainStopBtn.setDisable(true);
        dictExplainStopBtn.setMinWidth(70); dictExplainStopBtn.setPrefWidth(70);
        final ProgressBar dictBatchProgress = new ProgressBar(0);
        dictBatchProgress.setMaxWidth(Double.MAX_VALUE); dictBatchProgress.setPrefWidth(320); dictBatchProgress.getStyleClass().add("jdk-progress");
        final Label dictBatchLbl = new Label("Dicionario: 0% (0/0)");
        dictBatchLbl.getStyleClass().add("muted"); dictBatchLbl.setWrapText(true);
        dictBatchLbl.setMinWidth(260); dictBatchLbl.setPrefWidth(260);
        final boolean[] dictBatchStop = new boolean[]{false};
        final boolean[] dictBatchRunning = new boolean[]{false};

        dictProgress.setPrefWidth(320);
        explainAllProgress.setPrefWidth(320);

        GridPane tasksGrid = new GridPane();
        tasksGrid.setHgap(8); tasksGrid.setVgap(8);
        tasksGrid.getStyleClass().add("intel-tasks");
        ColumnConstraints tc0 = new ColumnConstraints(); tc0.setMinWidth(230); tc0.setPrefWidth(230);
        ColumnConstraints tc1 = new ColumnConstraints(); tc1.setMinWidth(150); tc1.setPrefWidth(150);
        ColumnConstraints tc2 = new ColumnConstraints(); tc2.setMinWidth(220); tc2.setPrefWidth(320); tc2.setHgrow(Priority.ALWAYS);
        ColumnConstraints tc3 = new ColumnConstraints(); tc3.setMinWidth(260); tc3.setPrefWidth(260);
        ColumnConstraints tc4 = new ColumnConstraints(); tc4.setMinWidth(70); tc4.setPrefWidth(70);
        tasksGrid.getColumnConstraints().addAll(tc0, tc1, tc2, tc3, tc4);
        HBox dictLblBox = new HBox(8, dictSpinner, dictLbl);
        dictLblBox.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(dictLbl, Priority.ALWAYS);
        tasksGrid.addRow(0, dictBtn, dictScopeDummy, dictProgress, dictLblBox, dictStop);
        tasksGrid.addRow(1, explainAllBtn, explainAllScope, explainAllProgress, explainAllLbl, stopExplainAllBtn);
        tasksGrid.addRow(2, dictExplainAllBtn, dictExplainScope, dictBatchProgress, dictBatchLbl, dictExplainStopBtn);
        GridPane.setHgrow(dictProgress, Priority.ALWAYS);
        GridPane.setHgrow(explainAllProgress, Priority.ALWAYS);
        GridPane.setHgrow(dictBatchProgress, Priority.ALWAYS);

        Label tasksTitle = new Label("Tarefas");
        tasksTitle.getStyleClass().add("section-label");
        VBox tasksBox = new VBox(8, tasksTitle, tasksGrid);
        tasksBox.getStyleClass().add("intel-tasks");
        tasksBox.setMaxWidth(980);


        // ---- aba Dicionario (mesmo visual da tabela de arquivos espelhados) ----
        final GridPane dictTable = new GridPane();
        dictTable.setHgap(10); dictTable.setVgap(4);
        dictTable.getStyleClass().add("mirror-table");
        final VBox dictTableBox = new VBox(6, dictTable);
        dictTableBox.setFillWidth(true);
        final ScrollPane dictScroll = new ScrollPane(dictTableBox);
        dictScroll.setFitToWidth(true);
        dictScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        dictScroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.ALWAYS);
        dictScroll.setPrefViewportHeight(320);
        dictScroll.setMinHeight(120);
        dictScroll.getStyleClass().add("env-scroll");

        final Label dictTableStatus = new Label("Dicionario: 0 itens");
        dictTableStatus.getStyleClass().add("muted");
        final Button refreshDictTableBtn = new Button("Atualizar");
        refreshDictTableBtn.getStyleClass().add("ghost-btn");
        final TextField dictFilter = new TextField();
        dictFilter.setPromptText("Filtrar por nome/arquivo...");
        HBox dictTableTop = new HBox(8, refreshDictTableBtn, dictFilter, dictTableStatus);
        dictTableTop.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(dictFilter, Priority.ALWAYS);

        final java.util.List<java.util.Map<String,String>> dictAll = new java.util.ArrayList<java.util.Map<String,String>>();

        final Runnable applyDictFilter = new Runnable() { @Override public void run() {
            String f = dictFilter.getText() == null ? "" : dictFilter.getText().trim().toLowerCase();
            dictTable.getChildren().clear();
            dictTable.getColumnConstraints().clear();
            Label h1 = new Label("Nome"); h1.getStyleClass().add("mirror-table-header"); h1.setMaxWidth(Double.MAX_VALUE);
            Label h2 = new Label("Caminho original"); h2.getStyleClass().add("mirror-table-header"); h2.setMaxWidth(Double.MAX_VALUE);
            Label h3 = new Label("Copia fiel"); h3.getStyleClass().add("mirror-table-header"); h3.setMaxWidth(Double.MAX_VALUE);
            Label h4 = new Label("Explicacao"); h4.getStyleClass().add("mirror-table-header"); h4.setMaxWidth(Double.MAX_VALUE);
            Label h5 = new Label("Acao"); h5.getStyleClass().add("mirror-table-header"); h5.setMaxWidth(Double.MAX_VALUE);
            dictTable.add(h1,0,0); dictTable.add(h2,1,0); dictTable.add(h3,2,0); dictTable.add(h4,3,0); dictTable.add(h5,4,0);
            int done = 0; int total = 0; int row = 1;
            for (final java.util.Map<String,String> m : dictAll) {
                total++;
                if ("CONCLUIDO".equalsIgnoreCase(nz(m.get("explainStatus")))) done++;
                String hay = (nz(m.get("name"))+" "+nz(m.get("file"))+" "+nz(m.get("signature"))).toLowerCase();
                if (!f.isEmpty() && !hay.contains(f)) continue;
                Label nameLbl = new Label(nz(m.get("name"))); nameLbl.getStyleClass().add("mirror-table-cell");
                Label pathLbl = new Label(nz(m.get("file")) + (nz(m.get("line")).isEmpty() ? "" : ":" + nz(m.get("line")))); pathLbl.getStyleClass().add("mirror-table-path");
                final String srcSt = nz(m.get("sourceStatus")).isEmpty()?"PENDENTE":nz(m.get("sourceStatus"));
                final Label srcLbl = new Label(srcSt); srcLbl.getStyleClass().addAll("mirror-table-status", statusClassForMirror(srcSt));
                final String expSt = nz(m.get("explainStatus")).isEmpty()?"PENDENTE":nz(m.get("explainStatus"));
                final Label expLbl = new Label(expSt); expLbl.getStyleClass().addAll("mirror-table-status", statusClassForMirror(expSt));
                final String id = nz(m.get("id"));
                final Button explainBtn = new Button("EXECUTANDO".equalsIgnoreCase(expSt) ? "Gerando..." : "Explicar");
                explainBtn.getStyleClass().add("ghost-btn");
                explainBtn.setDisable("EXECUTANDO".equalsIgnoreCase(expSt));
                explainBtn.setOnAction(e -> {
                    if (id.isEmpty()) return;
                    explainBtn.setDisable(true); explainBtn.setText("Gerando...");
                    expLbl.setText("EXECUTANDO"); applyMirrorStatusStyle(expLbl, "EXECUTANDO");
                    runAsync(null, new Task<String>() { @Override protected String call() throws Exception {
                        String body = "{\"id\":\"" + id.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}";
                        return httpSend(apiBase() + "/intelligence/dictionary/explain", "POST", body, true);
                    } }, resp -> {
                        final Timeline[] p2 = new Timeline[1];
                        p2[0] = new Timeline(new KeyFrame(Duration.millis(1500), ev2 -> {
                            runAsync(null, new Task<String>() { @Override protected String call() throws Exception { return httpGet(apiBase() + "/intelligence/dictionary/explain/status?id=" + java.net.URLEncoder.encode(id, "UTF-8"), true); } },
                                sj -> {
                                    String sst = nz(extractJsonString(sj, "status"));
                                    if (!sst.isEmpty()) { expLbl.setText(sst); applyMirrorStatusStyle(expLbl, sst); }
                                    if ("CONCLUIDO".equalsIgnoreCase(sst)) { explainBtn.setDisable(false); explainBtn.setText("Explicar"); if (p2[0]!=null){p2[0].stop();p2[0]=null;} if (loadDictTableRef[0]!=null) loadDictTableRef[0].run(); }
                                    else if ("ERRO".equalsIgnoreCase(sst)) { explainBtn.setDisable(false); explainBtn.setText("Explicar"); if (p2[0]!=null){p2[0].stop();p2[0]=null;} if (loadDictTableRef[0]!=null) loadDictTableRef[0].run(); }
                                }, err -> {});
                        }));
                        p2[0].setCycleCount(Timeline.INDEFINITE); p2[0].play();
                    }, err -> { explainBtn.setDisable(false); explainBtn.setText("Explicar"); showError("Dicionario", err.getMessage()); });
                });
                HBox act = new HBox(6, explainBtn); act.setAlignment(Pos.CENTER_LEFT);
                dictTable.add(nameLbl,0,row); dictTable.add(pathLbl,1,row); dictTable.add(srcLbl,2,row); dictTable.add(expLbl,3,row); dictTable.add(act,4,row);
                row++;
            }
            if (row == 1) { Label empty = new Label("Nenhum item no dicionario. Gere o dicionario primeiro."); empty.getStyleClass().add("muted"); dictTable.add(empty,0,1,5,1); }
            dictTableStatus.setText("Dicionario: " + (row-1) + " itens" + (f.isEmpty() ? "" : " (filtrado)") + " | explicados " + done + "/" + total);
            double prog = total <= 0 ? 0 : ((double)done/(double)total);
            if (!dictBatchRunning[0]) { dictBatchProgress.setProgress(prog); dictBatchLbl.setText("Dicionario: " + (int)Math.round(prog*100) + "% ("+done+"/"+total+")"); }
        } };

        loadDictTableRef[0] = new Runnable() { @Override public void run() {
            runAsync(null, new Task<String>() { @Override protected String call() throws Exception { return httpGet(apiBase() + "/intelligence/dictionary/entries?limit=0", true); } },
                json -> {
                    dictAll.clear();
                    java.util.List<String> objs = extractJsonObjects("{\"items\":" + (json==null?"[]":json) + "}", "items");
                    for (String o : objs) {
                        java.util.Map<String,String> m = new java.util.LinkedHashMap<String,String>();
                        m.put("id", nz(extractJsonString(o, "id")));
                        m.put("name", nz(extractJsonString(o, "name")));
                        m.put("category", nz(extractJsonString(o, "category")));
                        m.put("kind", nz(extractJsonString(o, "kind")));
                        m.put("file", nz(extractJsonString(o, "file")));
                        String s1 = nz(extractJsonString(o, "startLine")); String s2 = nz(extractJsonString(o, "endLine"));
                        m.put("line", (s1.isEmpty()||"0".equals(s1)) ? "" : (s1 + "-" + (s2.isEmpty()?s1:s2)));
                        m.put("signature", nz(extractJsonString(o, "signature")));
                        m.put("sourceStatus", nz(extractJsonString(o, "sourceStatus")));
                        m.put("explainStatus", nz(extractJsonString(o, "explainStatus")));
                        dictAll.add(m);
                    }
                    applyDictFilter.run();
                }, err -> dictTableStatus.setText("Erro ao carregar dicionario: " + err.getMessage()));
        } };
        refreshDictTableBtn.setOnAction(e -> { if (loadDictTableRef[0]!=null) loadDictTableRef[0].run(); });
        dictFilter.textProperty().addListener((obs, o, n) -> applyDictFilter.run());

        dictExplainAllBtn.setOnAction(ev -> {
            if (dictBatchRunning[0]) return;
            dictBatchStop[0] = false; dictBatchRunning[0] = true;
            dictExplainAllBtn.setDisable(true); dictExplainStopBtn.setDisable(false);
            final String scope = dictExplainScope.getValue() == null ? "Pendentes" : dictExplainScope.getValue();
            Task<Void> batch = new Task<Void>() { @Override protected Void call() throws Exception {
                String json = httpGet(apiBase() + "/intelligence/dictionary/entries?limit=0", true);
                java.util.List<String> objs = extractJsonObjects("{\"items\":" + (json==null?"[]":json) + "}", "items");
                java.util.List<String> ids = new java.util.ArrayList<String>();
                int alreadyDone = 0; int totalAll = 0;
                for (String o : objs) {
                    String id = nz(extractJsonString(o, "id")); String st = nz(extractJsonString(o, "explainStatus")); if (id.isEmpty()) continue; totalAll++;
                    boolean concluido = "CONCLUIDO".equalsIgnoreCase(st); boolean erro = "ERRO".equalsIgnoreCase(st);
                    if (concluido) alreadyDone++;
                    if ("Todos".equals(scope)) { if (!concluido) ids.add(id); }
                    else if ("Somente erros".equals(scope)) { if (erro) ids.add(id); }
                    else { if (!concluido && !erro) ids.add(id); }
                }
                final int totalAllF = totalAll; final int alreadyDoneF = alreadyDone;
                int done = 0;
                for (int i = 0; i < ids.size(); i++) {
                    if (dictBatchStop[0]) break;
                    final String id = ids.get(i);
                    final int doneBefore = alreadyDoneF + done;
                    Platform.runLater(() -> { double p = totalAllF<=0?1:((double)doneBefore/(double)totalAllF); dictBatchProgress.setProgress(p); dictBatchLbl.setText("Dicionario: " + (int)Math.round(p*100) + "% ("+doneBefore+"/"+totalAllF+") - analisando..."); if (loadDictTableRef[0]!=null) loadDictTableRef[0].run(); });
                    String body = "{\"id\":\"" + id.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}";
                    httpSend(apiBase() + "/intelligence/dictionary/explain", "POST", body, true);
                    boolean finished = false; String last = "EXECUTANDO";
                    for (int tries=0; tries<600 && !finished && !dictBatchStop[0]; tries++) {
                        Thread.sleep(1500);
                        String sj = httpGet(apiBase() + "/intelligence/dictionary/explain/status?id=" + java.net.URLEncoder.encode(id, "UTF-8"), true);
                        String sst = nz(extractJsonString(sj, "status")); if (!sst.isEmpty()) last = sst;
                        if ("CONCLUIDO".equalsIgnoreCase(sst) || "ERRO".equalsIgnoreCase(sst)) finished = true;
                        Platform.runLater(() -> { if (loadDictTableRef[0]!=null) loadDictTableRef[0].run(); });
                    }
                    done++;
                    final int doneNow = alreadyDoneF + done; final String lastF = last;
                    Platform.runLater(() -> { double p = totalAllF<=0?1:((double)doneNow/(double)totalAllF); dictBatchProgress.setProgress(p); dictBatchLbl.setText("Dicionario: " + (int)Math.round(p*100) + "% ("+doneNow+"/"+totalAllF+") - ultimo: " + lastF); if (loadDictTableRef[0]!=null) loadDictTableRef[0].run(); });
                }
                final int doneFinal = alreadyDoneF + done; final boolean stopped = dictBatchStop[0];
                Platform.runLater(() -> { dictBatchRunning[0]=false; dictExplainAllBtn.setDisable(false); dictExplainStopBtn.setDisable(true); double p = totalAllF<=0?1:((double)doneFinal/(double)totalAllF); dictBatchProgress.setProgress(p); dictBatchLbl.setText("Dicionario: " + (int)Math.round(p*100) + "% ("+doneFinal+"/"+totalAllF+")" + (stopped?" - interrompido":" - concluido")); if (loadDictTableRef[0]!=null) loadDictTableRef[0].run(); });
                return null;
            }};
            batch.setOnFailed(e2 -> { dictBatchRunning[0]=false; dictExplainAllBtn.setDisable(false); dictExplainStopBtn.setDisable(true); dictBatchLbl.setText("Dicionario: erro - " + (batch.getException()==null?"falha":batch.getException().getMessage())); });
            Thread th = new Thread(batch, "dict-explain-all"); th.setDaemon(true); th.start();
        });
        dictExplainStopBtn.setOnAction(ev -> { dictBatchStop[0] = true; dictExplainStopBtn.setDisable(true); dictBatchLbl.setText(dictBatchLbl.getText() + " (parando...)"); });
        VBox dictTabBox = new VBox(8, dictTableTop, dictScroll);
        dictTabBox.setPadding(new Insets(0));
        VBox.setVgrow(dictScroll, Priority.ALWAYS);

        TabPane tablesTabs = new TabPane();
        Tab tabFiles = new Tab("Arquivos", new VBox(6, filesHint, filesScroll));
        tabFiles.setClosable(false);
        ((VBox) tabFiles.getContent()).setPadding(new Insets(8));
        VBox.setVgrow(filesScroll, Priority.ALWAYS);
        Tab tabDictItems = new Tab("Dicionário", dictTabBox);
        tabDictItems.setClosable(false);
        dictTabBox.setPadding(new Insets(8));

        // ---- aba Simbolos ----
        final TextField symbolSearch = new TextField();
        symbolSearch.setPromptText("Buscar símbolo (nome/classe/método)...");
        final Button symbolSearchBtn = new Button("Buscar"); symbolSearchBtn.getStyleClass().add("ghost-btn");
        final Button scanBtn = new Button("Escanear projeto"); scanBtn.getStyleClass().add("ghost-btn");
        final Label symbolStatus = new Label("Digite um termo e clique em Buscar.");
        symbolStatus.getStyleClass().add("muted"); symbolStatus.setWrapText(true);
        HBox symbolTop = new HBox(8, symbolSearch, symbolSearchBtn, scanBtn);
        symbolTop.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(symbolSearch, Priority.ALWAYS);
        final ListView<String> symbolResults = new ListView<String>();
        symbolResults.getStyleClass().add("intel-results");
        final String[] symbolQuery = new String[]{""};
        symbolResults.setCellFactory(lv -> new ListCell<String>() {
            @Override protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(null);
                setGraphic(empty || item == null ? null : buildIntelligenceResultCell(item, symbolQuery[0]));
            }
        });
        symbolResults.setOnMouseClicked(ev -> {
            String it = symbolResults.getSelectionModel().getSelectedItem();
            if (it == null) return;
            int kStart = it.indexOf(" [");
            String loc = kStart > 0 ? it.substring(0, kStart) : it;
            int c = loc.lastIndexOf(':');
            if (c > 0) {
                String file = loc.substring(0, c);
                int ln = 0;
                try { ln = Integer.parseInt(loc.substring(c + 1).trim()); } catch (Exception ignored) {}
                if (ln > 0) openFileInEditorAtLine(file, ln); else openFileInEditor(file);
            } else {
                openFileInEditor(loc);
            }
        });
        final Runnable runSymbolSearch = new Runnable() { @Override public void run() {
            final String q = symbolSearch.getText() == null ? "" : symbolSearch.getText().trim();
            symbolQuery[0] = q;
            if (q.isEmpty()) { symbolResults.getItems().clear(); symbolStatus.setText("Digite um termo e clique em Buscar."); return; }
            symbolStatus.setText("Buscando \"" + q + "\"...");
            runAsync("Buscando símbolos...", new Task<String>() {
                @Override protected String call() throws Exception { return httpGet(apiBase() + "/intelligence/search?q=" + urlEnc(q) + "&limit=100", true); }
            }, result -> {
                java.util.List<String> symbols = extractJsonStringListItems(result == null ? "" : result.trim());
                symbolResults.getItems().setAll(symbols);
                symbolStatus.setText(symbols.isEmpty() ? ("Nenhum símbolo encontrado para: " + q) : (symbols.size() + " resultado(s) para \"" + q + "\". Clique para abrir."));
            }, err -> { symbolStatus.setText("Falha na busca: " + err.getMessage()); log("[intel] falha na busca de símbolos: " + err.getMessage()); });
        } };
        symbolSearchBtn.setOnAction(e -> runSymbolSearch.run());
        symbolSearch.setOnAction(e -> runSymbolSearch.run());
        final Timeline[] scanPoll = new Timeline[1];
        final boolean[] scanInFlight = new boolean[]{false};
        final int[] scanCycles = new int[]{0};
        scanBtn.setOnAction(e -> {
            scanBtn.setDisable(true);
            symbolStatus.setText("Iniciando análise do projeto...");
            runAsync("Analisando projeto...", new Task<String>() {
                @Override protected String call() throws Exception { return httpSend(apiBase() + "/intelligence/scan", "POST", "{\"full\":false}", true); }
            }, scanRes -> {
                log("[intelligence] " + (scanRes == null ? "ok" : scanRes.trim()));
                status("Projeto analisado");
            }, err -> { scanBtn.setDisable(false); symbolStatus.setText("Falha no scan: " + err.getMessage()); log("[intel] falha no scan: " + err.getMessage()); });
            if (scanPoll[0] != null) { scanPoll[0].stop(); }
            scanCycles[0] = 0;
            scanPoll[0] = new Timeline(new KeyFrame(Duration.millis(1200), ev2 -> {
                if (scanCycles[0]++ >= 60) { if (scanPoll[0] != null) { scanPoll[0].stop(); scanPoll[0] = null; } scanBtn.setDisable(false); return; }
                if (scanInFlight[0]) return;
                scanInFlight[0] = true;
                runAsync(null, new Task<String>() { @Override protected String call() throws Exception { return httpGet(apiBase() + "/intelligence/status", true); } },
                    json -> {
                        scanInFlight[0] = false;
                        String msg = nz(extractJsonString(json, "message"));
                        String total = nz(extractJsonString(json, "filesTotal"));
                        String done = nz(extractJsonString(json, "filesProcessed"));
                        if (!msg.isEmpty()) symbolStatus.setText("Scan: " + msg + " (" + (done.isEmpty()?"?":done) + "/" + (total.isEmpty()?"?":total) + ")");
                        boolean running = json != null && json.contains("\"running\":true");
                        if (!running) { if (scanPoll[0] != null) { scanPoll[0].stop(); scanPoll[0] = null; } scanBtn.setDisable(false); if (!msg.isEmpty()) symbolStatus.setText("Scan concluído: " + msg); }
                    }, err -> { scanInFlight[0] = false; log("[intel] falha ao consultar status do scan: " + err.getMessage()); });
            }));
            scanPoll[0].setCycleCount(Timeline.INDEFINITE);
            scanPoll[0].play();
        });
        VBox symbolTabBox = new VBox(8, symbolTop, symbolStatus, symbolResults);
        symbolTabBox.setPadding(new Insets(8));
        VBox.setVgrow(symbolResults, Priority.ALWAYS);
        Tab tabSymbols = new Tab("Símbolos", symbolTabBox);
        tabSymbols.setClosable(false);

        // ---- aba Dependencias ----
        final Button loadDepsBtn = new Button("Carregar"); loadDepsBtn.getStyleClass().add("ghost-btn");
        final TextArea depsArea = new TextArea();
        depsArea.setEditable(false); depsArea.setWrapText(false);
        depsArea.getStyleClass().add("output-area");
        VBox.setVgrow(depsArea, Priority.ALWAYS);
        loadDepsBtn.setOnAction(e -> runAsync("Carregando dependências...", new Task<String>() {
            @Override protected String call() throws Exception { return httpGet(apiBase() + "/intelligence/dependencies", true); }
        }, result -> depsArea.setText(result == null ? "" : result.trim()), err -> { depsArea.setText("Falha ao carregar dependências: " + err.getMessage()); log("[intel] falha ao carregar dependências: " + err.getMessage()); }));
        VBox depsTabBox = new VBox(8, loadDepsBtn, depsArea);
        depsTabBox.setPadding(new Insets(8));
        Tab tabDeps = new Tab("Dependências", depsTabBox);
        tabDeps.setClosable(false);

        tablesTabs.getTabs().addAll(tabFiles, tabDictItems, tabSymbols, tabDeps);
        tablesTabs.getSelectionModel().selectedItemProperty().addListener((obs, o, n) -> { if (n == tabDictItems && loadDictTableRef[0] != null) loadDictTableRef[0].run(); });
        tablesTabs.setMinHeight(260);
        tablesTabs.setMaxHeight(Double.MAX_VALUE);
        VBox.setVgrow(tablesTabs, Priority.ALWAYS);

        VBox panel = new VBox(12, titles, actions,
                new Separator(), tasksBox,
                new Separator(), filesTitle, tablesTabs);
        tasksBox.maxWidthProperty().bind(panel.widthProperty().multiply(0.5));
        panel.getStyleClass().add("side-panel");
        panel.setPadding(new Insets(16));
        intelligenceRefresh = () -> { renderStatus.run(); loadFilesRef[0].run(); applyDictFilter.run(); };
        renderStatus.run();
        loadFilesRef[0].run();
        refreshDictProgress.accept("");
        if (loadDictTableRef[0] != null) loadDictTableRef[0].run();
        return panel;
    }

    private VBox buildExplorerPanel() {
        Label title = new Label("Explorador");
        title.getStyleClass().add("panel-title");
        VBox titles = new VBox(2, title);
        HBox.setHgrow(titles, Priority.ALWAYS);

        Button newFile = iconActionSvg("M9 3h2v4h4v2h-4v4H9V9H5V7h4z", "Novo arquivo", e -> createNewFile());
        Button newFolder = iconActionSvg("M2 4h4l1.2 1.5H14V13H2V4zm1.2 2.8V11.8h9.6V6.8H2.2z", "Nova pasta", e -> createNewFolder());
        Button refresh = iconActionSvg("M12.8 7.2A4.9 4.9 0 1 0 12 11l1.2 1.2A6.5 6.5 0 1 1 14.4 6.6V4h-1.6v3.2z", "Atualizar workspace", e -> refreshWorkspace());
        HBox actions = new HBox(6, newFile, newFolder, refresh);
        actions.setAlignment(Pos.TOP_RIGHT);

        HBox topRow = new HBox(8, titles, actions);
        topRow.setAlignment(Pos.TOP_LEFT);

        VBox header = new VBox(4, topRow);
        header.getStyleClass().add("panel-header");

        explorer = buildExplorer();
        explorerScroll = new ScrollPane(explorer);
        explorerScroll.setFitToHeight(true);
        explorerScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        explorerScroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        explorerScroll.getStyleClass().add("explorer-scroll");
        explorerScroll.viewportBoundsProperty().addListener((obs, o, n) -> applyExplorerWidth());
        VBox.setVgrow(explorerScroll, Priority.ALWAYS);

        explorerFilterField = new TextField();
        explorerFilterField.setPromptText("Filtrar arquivos...");
        explorerFilterField.setMaxWidth(Double.MAX_VALUE);
        explorerFilterField.textProperty().addListener((obs, o, n) -> {
            explorerFilter = n == null ? "" : n.trim();
            applyExplorerFilter();
        });

        VBox box = new VBox(header, explorerScroll);
        box.getStyleClass().add("side-panel");
        box.setPrefWidth(320);
        box.setMinWidth(260);
        return box;
    }

    /** Monta a célula de resultado no formato "arquivo:linha [kind] nome", destacando o termo buscado. */
    private Node buildIntelligenceResultCell(String item, String query) {
        TextFlow flow = new TextFlow();
        flow.getStyleClass().add("intel-result-cell");
        int kStart = item.indexOf(" [");
        int kEnd = kStart >= 0 ? item.indexOf("] ", kStart + 1) : -1;
        String loc = kStart > 0 ? item.substring(0, kStart) : item;
        String kind = (kStart >= 0 && kEnd > kStart) ? item.substring(kStart + 2, kEnd) : "";
        String name = (kEnd >= 0) ? item.substring(kEnd + 2) : "";

        Text tLoc = new Text(loc + "  ");
        tLoc.getStyleClass().add("intel-result-loc");
        flow.getChildren().add(tLoc);

        if (!kind.isEmpty()) {
            Text tKind = new Text(kind + "  ");
            tKind.getStyleClass().add("intel-result-kind");
            flow.getChildren().add(tKind);
        }
        appendHighlightedName(flow, name, query);
        return flow;
    }

    private void appendHighlightedName(TextFlow flow, String name, String query) {
        String q = query == null ? "" : query.trim();
        int idx = q.isEmpty() ? -1 : name.toLowerCase(Locale.ROOT).indexOf(q.toLowerCase(Locale.ROOT));
        if (idx < 0) {
            Text t = new Text(name);
            t.getStyleClass().add("intel-result-name");
            flow.getChildren().add(t);
            return;
        }
        Text before = new Text(name.substring(0, idx));
        before.getStyleClass().add("intel-result-name");
        Text hit = new Text(name.substring(idx, idx + q.length()));
        hit.getStyleClass().add("intel-result-hit");
        Text after = new Text(name.substring(idx + q.length()));
        after.getStyleClass().add("intel-result-name");
        flow.getChildren().addAll(before, hit, after);
    }

    private String markdownToSimpleHtml(String md, String title) {
        String body = markdownToHtmlFragment(md);
        String safeTitle = escapeHtml(title == null ? "Markdown" : title);
        return "<!doctype html><html><head><meta charset='UTF-8'><style>"
                + "body{font-family:Segoe UI,Arial,sans-serif;background:#0f1218;color:#e6e9ef;padding:24px;line-height:1.6;}"
                + "h1,h2,h3,h4{color:#f3f5f8;margin:18px 0 10px 0;} h1{font-size:28px;} h2{font-size:22px;} h3{font-size:18px;}"
                + "p{margin:8px 0;} ul,ol{margin:8px 0 12px 22px;} li{margin:4px 0;}"
                + "code{background:#1a2030;padding:2px 5px;border-radius:4px;color:#d7deea;font-family:Consolas,monospace;}"
                + "pre{background:#111722;border:1px solid #263044;padding:12px;border-radius:8px;overflow:auto;}"
                + "pre code{background:transparent;padding:0;}"
                + "a{color:#8ab4ff;} .path{color:#9aa6b2;font-size:12px;margin-bottom:16px;}"
                + "blockquote{margin:8px 0;padding:8px 12px;border-left:3px solid #3a4a66;background:#151a24;color:#cfd7e6;}"
                + "hr{border:0;border-top:1px solid #2a3446;margin:16px 0;}"
                + "table{border-collapse:collapse;margin:10px 0;width:100%;} th,td{border:1px solid #2a3446;padding:6px 8px;text-align:left;} th{background:#182131;}"
                + "</style></head><body><div class='path'>" + safeTitle + "</div>" + body + "</body></html>";
    }

    /** Converte Markdown em fragmento HTML: usado no preview e no tooltip didático. */
    /** Compacta markdown para tooltip: remove ruido (headers/fences longos) e limita tamanho. */
    private static String compactTooltipMarkdown(String md, int maxChars) {
        if (md == null) return "";
        String t = md.replace("\r\n", "\n").replace("\r", "\n").trim();
        if (t.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        String[] lines = t.split("\n");
        boolean inCode = false;
        int codeLines = 0;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                if (!inCode) { inCode = true; codeLines = 0; out.append("\n"); continue; }
                else { inCode = false; out.append("\n"); continue; }
            }
            if (inCode) {
                if (codeLines++ < 6) { out.append(trimmed).append("\n"); }
                continue;
            }
            if (trimmed.isEmpty()) { if (out.length() > 0 && out.charAt(out.length()-1) != '\n') out.append("\n"); continue; }
            if (trimmed.startsWith("#")) {
                String h = trimmed.replaceFirst("^#{1,6}\\s*", "").trim();
                if (h.isEmpty()) continue;
                String hl = h.toLowerCase();
                if (hl.equals("explicacao") || hl.equals("explicação") || hl.equals("resumo") || hl.equals("detalhes")) continue;
                out.append("**").append(h).append(":** ");
                continue;
            }
            if (trimmed.startsWith("- ID:") || trimmed.startsWith("- Hash") || trimmed.startsWith("- Gerado em:") || trimmed.startsWith("- Copia fiel:") || trimmed.startsWith("- Explicacao (item):") || trimmed.startsWith("- Arquivo origem:") || trimmed.startsWith("- Linhas:")) continue;
            // normaliza bullets
            if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) trimmed = "- " + trimmed.substring(2).trim();
            out.append(trimmed).append("\n");
            if (out.length() > maxChars) break;
        }
        String r = out.toString().trim();
        r = r.replaceAll("\n{3,}", "\n\n");
        if (r.length() > maxChars) r = r.substring(0, maxChars).trim() + "...";
        return r;
    }

    /** Converte Markdown em fragmento HTML: usado no preview e no tooltip didático. */
    private String markdownToHtmlFragment(String md) {
        if (md == null) md = "";
        StringBuilder body = new StringBuilder();
        String[] lines = md.replace("\r\n", "\n").replace("\r", "\n").split("\n", -1);
        boolean inCode = false;
        StringBuilder code = new StringBuilder();
        boolean inList = false;
        boolean inOl = false;
        boolean inPara = false;
        java.util.List<String> tableRows = new java.util.ArrayList<String>();

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();

            if (trimmed.startsWith("```")) {
                if (inPara) { body.append("</p>"); inPara = false; }
                if (inList) { body.append("</ul>"); inList = false; }
                if (inOl) { body.append("</ol>"); inOl = false; }
                flushTable(body, tableRows);
                if (!inCode) { inCode = true; code.setLength(0); }
                else { inCode = false; body.append("<pre><code>").append(escapeHtml(code.toString())).append("</code></pre>"); }
                continue;
            }
            if (inCode) { code.append(line).append("\n"); continue; }

            // table
            if (trimmed.startsWith("|") && trimmed.endsWith("|")) {
                if (inPara) { body.append("</p>"); inPara = false; }
                if (inList) { body.append("</ul>"); inList = false; }
                if (inOl) { body.append("</ol>"); inOl = false; }
                tableRows.add(trimmed);
                continue;
            } else {
                flushTable(body, tableRows);
            }

            if (trimmed.isEmpty()) {
                if (inPara) { body.append("</p>"); inPara = false; }
                if (inList) { body.append("</ul>"); inList = false; }
                if (inOl) { body.append("</ol>"); inOl = false; }
                continue;
            }

            if (trimmed.equals("---") || trimmed.equals("***") || trimmed.equals("___")) {
                if (inPara) { body.append("</p>"); inPara = false; }
                if (inList) { body.append("</ul>"); inList = false; }
                if (inOl) { body.append("</ol>"); inOl = false; }
                body.append("<hr/>");
                continue;
            }

            if (trimmed.startsWith("###### ")) { closeBlocks(body, inPara, inList, inOl); inPara=inList=inOl=false; body.append("<h4>").append(inlineMd(trimmed.substring(7))).append("</h4>"); continue; }
            if (trimmed.startsWith("##### "))  { closeBlocks(body, inPara, inList, inOl); inPara=inList=inOl=false; body.append("<h4>").append(inlineMd(trimmed.substring(6))).append("</h4>"); continue; }
            if (trimmed.startsWith("#### ")) { closeBlocks(body, inPara, inList, inOl); inPara=inList=inOl=false; body.append("<h4>").append(inlineMd(trimmed.substring(5))).append("</h4>"); continue; }
            if (trimmed.startsWith("### "))  { closeBlocks(body, inPara, inList, inOl); inPara=inList=inOl=false; body.append("<h3>").append(inlineMd(trimmed.substring(4))).append("</h3>"); continue; }
            if (trimmed.startsWith("## "))   { closeBlocks(body, inPara, inList, inOl); inPara=inList=inOl=false; body.append("<h2>").append(inlineMd(trimmed.substring(3))).append("</h2>"); continue; }
            if (trimmed.startsWith("# "))    { closeBlocks(body, inPara, inList, inOl); inPara=inList=inOl=false; body.append("<h1>").append(inlineMd(trimmed.substring(2))).append("</h1>"); continue; }

            if (trimmed.startsWith("> ")) {
                if (inPara) { body.append("</p>"); inPara = false; }
                if (inList) { body.append("</ul>"); inList = false; }
                if (inOl) { body.append("</ol>"); inOl = false; }
                body.append("<blockquote>").append(inlineMd(trimmed.substring(2))).append("</blockquote>");
                continue;
            }

            if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
                if (inPara) { body.append("</p>"); inPara = false; }
                if (inOl) { body.append("</ol>"); inOl = false; }
                if (!inList) { body.append("<ul>"); inList = true; }
                body.append("<li>").append(inlineMd(trimmed.substring(2))).append("</li>");
                continue;
            }

            // numbered list
            java.util.regex.Matcher nm = java.util.regex.Pattern.compile("^(\\d+)\\.\\s+(.*)$").matcher(trimmed);
            if (nm.matches()) {
                if (inPara) { body.append("</p>"); inPara = false; }
                if (inList) { body.append("</ul>"); inList = false; }
                if (!inOl) { body.append("<ol>"); inOl = true; }
                body.append("<li>").append(inlineMd(nm.group(2))).append("</li>");
                continue;
            }

            if (inList) { body.append("</ul>"); inList = false; }
            if (inOl) { body.append("</ol>"); inOl = false; }
            if (!inPara) { body.append("<p>"); inPara = true; body.append(inlineMd(trimmed)); }
            else { body.append("<br/>").append(inlineMd(trimmed)); }
        }

        if (inCode) body.append("<pre><code>").append(escapeHtml(code.toString())).append("</code></pre>");
        flushTable(body, tableRows);
        if (inPara) body.append("</p>");
        if (inList) body.append("</ul>");
        if (inOl) body.append("</ol>");

        return body.toString();
    }

    private void closeBlocks(StringBuilder body, boolean inPara, boolean inList, boolean inOl) {
        if (inPara) body.append("</p>");
        if (inList) body.append("</ul>");
        if (inOl) body.append("</ol>");
    }

    private void flushTable(StringBuilder body, java.util.List<String> rows) {
        if (rows == null || rows.isEmpty()) return;
        // remove separator rows like |---|
        java.util.List<String> clean = new java.util.ArrayList<String>();
        for (String r : rows) {
            String t = r.trim();
            if (t.matches("\\|[\\s\\-:|]+\\|")) continue;
            clean.add(r);
        }
        if (clean.isEmpty()) { rows.clear(); return; }
        body.append("<div class=\"table-wrap\"><table>");
        for (int idx = 0; idx < clean.size(); idx++) {
            String row = clean.get(idx).trim();
            if (row.startsWith("|")) row = row.substring(1);
            if (row.endsWith("|")) row = row.substring(0, row.length()-1);
            String[] cells = row.split("\\|");
            body.append("<tr>");
            for (int c = 0; c < cells.length; c++) {
                String cell = inlineMd(cells[c].trim());
                if (idx == 0) body.append("<th>").append(cell).append("</th>");
                else body.append("<td>").append(cell).append("</td>");
            }
            body.append("</tr>");
        }
        body.append("</table></div>");
        rows.clear();
    }

    private String inlineMd(String s) {
        if (s == null) return "";
        // protect inline code first
        java.util.List<String> codeSpans = new java.util.ArrayList<String>();
        String tmp = s;
        java.util.regex.Matcher cm = java.util.regex.Pattern.compile("`([^`]+)`").matcher(tmp);
        StringBuffer sb = new StringBuffer();
        while (cm.find()) {
            String token = "@@CODE" + codeSpans.size() + "@@";
            codeSpans.add(cm.group(1));
            cm.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(token));
        }
        cm.appendTail(sb);
        String t = escapeHtml(sb.toString());

        // imagens ![alt](url): no tooltip viram link rotulado, sem carregar imagem remota.
        t = t.replaceAll("!\\[([^\\]]*)\\]\\(([^)]+)\\)", "[Imagem: $1]($2)");
        // links [text](url) — aspas duplas ja foram escapadas por escapeHtml().
        t = t.replaceAll("\\[([^\\]]+)\\]\\(([^)]+)\\)", "<a href=\"$2\" title=\"$2\">$1</a>");
        // bold
        t = t.replaceAll("\\*\\*([^*]+)\\*\\*", "<strong>$1</strong>");
        // italic (simple)
        t = t.replaceAll("(?<!\\*)\\*([^*\\n]+)\\*(?!\\*)", "<em>$1</em>");

        // restore code spans
        for (int i = 0; i < codeSpans.size(); i++) {
            t = t.replace("@@CODE" + i + "@@", "<code>" + escapeHtml(codeSpans.get(i)) + "</code>");
        }
        // remove marcadores markdown que sobraram (evita vazamento no tooltip)
        t = t.replace("`", "");
        t = t.replace("**", "");
        t = t.replace("__", "");
        return t;
    }

    private static String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }


    private void showHoverInsight(final EditorWidget widget, final String token, final int x, final int y) {
        if (widget == null || token == null || token.trim().isEmpty()) return;
        final String key = token.trim();
        final String widgetPath = widget.path;
        final String hoverLang = docLangForPath(widgetPath);
        final String ctx = docProjectContext();
        final String cacheKey = hoverLang + "|" + ctx + "|" + key + "|" + String.valueOf(widgetPath).replace('\\','/');
        if (hoverInsightCache.containsKey(cacheKey)) {
            final String cached = hoverInsightCache.get(cacheKey);
            Platform.runLater(() -> {
                try { widget.engine.executeScript("window.__showHover(" + jsString(key) + "," + jsString(cached) + "," + x + "," + y + ");"); } catch (Exception ignored) {}
            });
            return;
        }
        Task<String> t = new Task<String>() {
            @Override protected String call() throws Exception {
                String[] proj = dictionaryHoverSection(key, widgetPath);
                String[] doc = docHoverSection(key, widgetPath);
                return buildHoverHtml(key, hoverLang, doc[0], doc[1], proj[0], proj[1], proj[2], proj[3]);
            }
        };
        t.setOnSucceeded(e -> {
            String msg = t.getValue();
            if (msg == null) msg = "";
            // N\u00e3o cachear "sem documenta\u00e7\u00e3o": depois de sincronizar um reposit\u00f3rio o pr\u00f3ximo
            // hover precisa consultar de novo, sen\u00e3o o vazio ficaria para sempre na sess\u00e3o.
            if (!msg.contains("hv-empty")) hoverInsightCache.put(cacheKey, msg);
            try { widget.engine.executeScript("window.__showHover(" + jsString(key) + "," + jsString(msg) + "," + x + "," + y + ");"); } catch (Exception ignored) {}
        });
        Thread th = new Thread(t, "hover-insight");
        th.setDaemon(true);
        th.start();
    }

    /**
     * Monta o HTML do tooltip do editor: t\u00edtulo (s\u00edmbolo) com selo da linguagem e toda a
     * documenta\u00e7\u00e3o dispon\u00edvel, renderizada em Markdown (tabelas, exemplos, listas e c\u00f3digo).
     */
    private static String buildHoverHtml(String key, String lang, String termo, String docsHtml) {
        return buildHoverHtml(key, lang, termo, docsHtml, "", "", "", "");
    }

    private static String buildHoverHtml(String key, String lang, String termo, String docsHtml,
                                         String projTitle, String projMeta, String projBody, String projDocPath) {
        boolean hasDocs = docsHtml != null && !docsHtml.isEmpty();
        boolean hasProj = projBody != null && !projBody.isEmpty();
        String titulo = (termo == null || termo.isEmpty()) ? key : termo;
        if (!hasDocs && projTitle != null && !projTitle.isEmpty()) titulo = projTitle;
        StringBuilder sb = new StringBuilder();
        sb.append("<div class='hv-top'><span class='hv-symbol'>").append(htmlEscape(titulo)).append("</span>");
        if (hasDocs && lang != null && !lang.isEmpty()) {
            sb.append("&nbsp;<span class='hv-pill'>").append(htmlEscape(lang)).append("</span>");
        }
        if (hasProj) {
            sb.append("&nbsp;<span class='hv-pill'>projeto</span>");
        }
        sb.append("</div>");
        if (hasProj) {
            sb.append("<div class='hv-sec'>Dicionario do projeto</div>");
            sb.append("<div class='hv-docs'><div class='hv-card'>");
            if (projMeta != null && !projMeta.isEmpty()) sb.append("<div class='hv-doc-meta'>").append(htmlEscape(projMeta)).append("</div>");
            sb.append("<div class='hv-doc-body'>").append(projBody).append("</div>");
            if (projDocPath != null && !projDocPath.isEmpty()) sb.append("<div class='hv-doc-meta'>Doc: ").append(htmlEscape(projDocPath)).append("</div>");
            sb.append("</div></div>");
        }
        if (hasDocs) {
            int chunks = countSubstring(docsHtml, "class='hv-card'");
            String label = "Documenta\u00e7\u00e3o" + (chunks == 0 ? "" : " \u00b7 " + chunks + (chunks == 1 ? " trecho" : " trechos"));
            sb.append("<div class='hv-sec'>").append(htmlEscape(label)).append("</div>");
            sb.append("<div class='hv-docs'>").append(docsHtml).append("</div>");
        }
        if (!hasDocs && !hasProj) {
            sb.append("<div class='hv-empty'>Sem documenta\u00e7\u00e3o dispon\u00edvel para esta palavra.</div>");
        }
        return sb.toString();
    }

    private static int countSubstring(String s, String needle) {
        if (s == null || needle == null || needle.isEmpty()) return 0;
        int count = 0, idx = 0;
        while ((idx = s.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }

    /**
     * Se\u00e7\u00e3o HTML com TODA a documenta\u00e7\u00e3o dispon\u00edvel sobre a palavra sob o cursor.
     * O Markdown \u00e9 renderizado de verdade: tabelas, exemplos, listas, c\u00f3digo e cita\u00e7\u00f5es.
     */
    /**
     * Consulta o dicionario de simbolos do projeto (.noturno/documentation/dictionary).
     * Retorna [titulo, meta, bodyHtml, docPath] ou vazios.
     */
    private String[] dictionaryHoverSection(final String key, final String path) {
        try {
            String file = path == null ? "" : path.replace('\\', '/');
            String root = currentWorkspaceRoot == null ? "" : currentWorkspaceRoot.replace('\\', '/');
            if (!root.isEmpty() && file.startsWith(root)) {
                file = file.substring(root.length());
                if (file.startsWith("/")) file = file.substring(1);
            }
            String url = apiBase() + "/intelligence/dictionary/lookup?name=" + urlEnc(key) + "&file=" + urlEnc(file) + "&line=0";
            String json = httpGet(url, true);
            if (json == null || json.trim().isEmpty()) return new String[]{"","","",""};
            if (!"true".equals(String.valueOf(extractJsonBooleanObj(json, "found")))) return new String[]{"","","",""};
            String name = extractJsonString(json, "name");
            String kind = extractJsonString(json, "kind");
            String typeKind = extractJsonString(json, "typeKind");
            String sig = extractJsonString(json, "signature");
            String f = extractJsonString(json, "file");
            String sLine = extractJsonString(json, "startLine");
            String eLine = extractJsonString(json, "endLine");
            String parent = extractJsonString(json, "parent");
            String vis = extractJsonString(json, "visibility");
            String ret = extractJsonString(json, "returnType");
            String explanation = extractJsonString(json, "explanation");
            String docPath = extractJsonString(json, "docPath");
            StringBuilder meta = new StringBuilder();
            if (kind != null && !kind.isEmpty()) meta.append(kind);
            if (typeKind != null && !typeKind.isEmpty()) meta.append(meta.length()>0?" / ":"").append(typeKind);
            if (vis != null && !vis.isEmpty()) meta.append(meta.length()>0?" . ":"").append(vis);
            if (f != null && !f.isEmpty()) meta.append(meta.length()>0?" . ":"").append(f);
            if (sLine != null && !sLine.isEmpty() && !"0".equals(sLine)) meta.append(":").append(sLine).append("-").append(eLine == null ? sLine : eLine);
            if (parent != null && !parent.isEmpty()) meta.append(meta.length()>0?" . pai: ":"pai: ").append(parent);
            if (ret != null && !ret.isEmpty()) meta.append(meta.length()>0?" . retorno: ":"retorno: ").append(ret);
            StringBuilder body = new StringBuilder();
            if (sig != null && !sig.isEmpty()) body.append("**Assinatura:** `").append(sig).append("`\n\n");
            if (explanation != null && !explanation.trim().isEmpty()) body.append(compactTooltipMarkdown(explanation, 900));
            else body.append("_Elemento identificado no codigo. Explicacao ainda nao gerada._");
            return new String[]{name == null ? key : name, meta.toString(), markdownToHtmlFragment(body.toString()), docPath == null ? "" : docPath};
        } catch (Exception ignored) {
            return new String[]{"","","",""};
        }
    }

    private static Boolean extractJsonBooleanObj(String json, String key) {
        if (json == null) return Boolean.FALSE;
        java.util.regex.Pattern p = java.util.regex.Pattern.compile("\"" + java.util.regex.Pattern.quote(key) + "\"\\s*:\\s*(true|false)");
        java.util.regex.Matcher m = p.matcher(json);
        if (m.find()) return Boolean.valueOf(m.group(1));
        return Boolean.FALSE;
    }

    private String[] docHoverSection(final String key, final String path) {
        String lang = docLangForPath(path);
        List<String> fallback = null;
        String fallbackKey = "";
        // Nome qualificado (System.out.println, java.util.List): documenta UM segmento,
        // do mais espec\u00edfico para o mais gen\u00e9rico, em vez de "puxar tudo junto".
        for (String termo : docLookupKeys(key)) {
            List<String> objs = searchDocChunks(termo, lang);
            if (objs.isEmpty()) continue;
            if (hasHeadingMatch(objs, termo)) {
                return new String[] { termo, buildDocCards(objs, termo) };
            }
            if (fallback == null) {
                fallback = objs;
                fallbackKey = termo;
            }
        }
        if (fallback == null) {
            // Nada encontrado: ainda informa qual segmento foi consultado.
            List<String> keys = docLookupKeys(key);
            return new String[] { keys.isEmpty() ? "" : keys.get(0), "" };
        }
        return new String[] { fallbackKey, buildDocCards(fallback, fallbackKey) };
    }

    /** Busca trechos da documenta\u00e7\u00e3o; lista vazia em caso de falha. */
    private List<String> searchDocChunks(String termo, String lang) {
        try {
            String url = apiBase() + "/docs/search?q=" + urlEnc(termo)
                    + (lang.isEmpty() ? "" : "&lang=" + urlEnc(lang))
                    + docContextParam() + "&limit=40";
            return extractJsonObjectArray(httpGet(url, true), "chunks");
        } catch (Exception e) {
            return new ArrayList<String>();
        }
    }

    /**
     * T\u00f3picos detectados no projeto aberto (pom.xml, build.gradle, persistence.xml etc.).
     * Permite que documenta\u00e7\u00e3o de Maven, Hibernate, GlassFish, seguran\u00e7a, CLI etc. seja
     * ativada no tooltip/autocomplete mesmo quando o arquivo aberto \u00e9 um .java.
     */
    private String docProjectContext() {
        String root = currentWorkspaceRoot;
        if (root == null || root.trim().isEmpty()) return "";
        if (root.equals(docContextRootCached)) return docContextCached;
        java.util.Set<String> tags = new java.util.LinkedHashSet<String>();
        try {
            java.nio.file.Path dir = java.nio.file.Paths.get(root).toAbsolutePath().normalize();
            if (java.nio.file.Files.isDirectory(dir)) {
                java.util.Set<String> names = new java.util.LinkedHashSet<String>();
                try (java.util.stream.Stream<java.nio.file.Path> s = java.nio.file.Files.list(dir)) {
                    s.filter(java.nio.file.Files::isRegularFile)
                            .forEach(p -> names.add(p.getFileName().toString().toLowerCase(Locale.ROOT)));
                }
                String marker = "";
                for (String n : names) {
                    if (n.equals("pom.xml")) { tags.add("maven"); tags.add("java"); marker = "pom.xml"; }
                    else if (n.equals("build.gradle") || n.equals("build.gradle.kts")) { tags.add("gradle"); tags.add("java"); marker = n; }
                    else if (n.equals("settings.gradle") || n.equals("settings.gradle.kts")) tags.add("gradle");
                    else if (n.equals("glassfish-web.xml") || n.equals("sun-web.xml") || n.equals("domain.xml")) tags.add("glassfish");
                    else if (n.equals("persistence.xml") || n.equals("hibernate.cfg.xml")) { tags.add("jpa"); tags.add("hibernate"); }
                    else if (n.equals("application.properties") || n.equals("application.yml") || n.equals("application.yaml")) tags.add("spring");
                    else if (n.equals("dockerfile") || n.equals("docker-compose.yml") || n.equals("docker-compose.yaml")) tags.add("docker");
                    else if (n.equals("package.json")) { tags.add("node"); tags.add("npm"); }
                    else if (n.equals("requirements.txt") || n.equals("pyproject.toml")) tags.add("python");
                    else if (n.equals("go.mod")) tags.add("go");
                    else if (n.equals("cargo.toml")) tags.add("rust");
                }
                if (!marker.isEmpty()) {
                    String text = docReadHead(dir.resolve(marker), 64 * 1024).toLowerCase(Locale.ROOT);
                    if (text.contains("hibernate")) tags.add("hibernate");
                    if (text.contains("spring-boot") || text.contains("springframework")) tags.add("spring");
                    if (text.contains("glassfish") || text.contains("payara")) tags.add("glassfish");
                    if (text.contains("spring-security") || text.contains("security")) tags.add("seguranca");
                    if (text.contains("junit") || text.contains("junit-jupiter")) tags.add("junit");
                    if (text.contains("jakarta.servlet") || text.contains("javax.servlet")) tags.add("servlet");
                    if (text.contains("microprofile") || text.contains("ejb")) tags.add("java-ee");
                }
            }
        } catch (Exception ignored) { }
        StringBuilder csv = new StringBuilder();
        for (String t : tags) {
            if (csv.length() > 0) csv.append(",");
            csv.append(t);
        }
        docContextRootCached = root;
        docContextCached = csv.toString();
        return docContextCached;
    }

    private static String docReadHead(java.nio.file.Path file, int maxBytes) {
        try {
            byte[] all = java.nio.file.Files.readAllBytes(file);
            int n = Math.min(all.length, maxBytes);
            return new String(all, 0, n, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) { return ""; }
    }

    private String docContextParam() {
        String ctx = docProjectContext();
        if (ctx.isEmpty()) return "";
        try { return "&ctx=" + urlEnc(ctx); } catch (Exception e) { return ""; }
    }

    /**
     * Candidatos de busca para um token separado por {@code .} ou {@code $}, do
     * segmento mais espec\u00edfico (membro/m\u00e9todo) ao mais gen\u00e9rico (tipo/palavra):
     * {@code super.getEM} -> [getEM, super]; {@code java.util.List} -> [List, java].
     * A sele\u00e7\u00e3o final fica com o primeiro que tiver se\u00e7\u00e3o documentada, portanto
     * {@code super.getEM} mostra a documenta\u00e7\u00e3o de {@code super} quando n\u00e3o h\u00e1 doc de getEM.
     * Nomes de 1 caractere e \u00edndices num\u00e9ricos s\u00e3o ignorados.
     */
    private static List<String> docLookupKeys(String token) {
        List<String> keys = new ArrayList<String>();
        String t = token == null ? "" : token.trim();
        if (t.isEmpty()) return keys;
        String[] parts = t.split("[.$]");
        for (int i = parts.length - 1; i >= 0 && keys.size() < 4; i--) {
            String p = parts[i].trim();
            if (p.length() < 2 || p.matches("\\d+")) continue;
            if (!keys.contains(p)) keys.add(p);
        }
        if (keys.isEmpty()) keys.add(t);
        return keys;
    }

    /** Verdadeiro quando algum trecho tem a palavra no pr\u00f3prio t\u00edtulo. */
    private static boolean hasHeadingMatch(List<String> objs, String termo) {
        for (String o : objs) {
            String heading = nz(extractJsonString(o, "heading"));
            if (mentionsTerm(heading, termo, false) || mentionsTerm(heading, termo, true)) return true;
        }
        return false;
    }

    /** Monta os cart\u00f5es de documenta\u00e7\u00e3o a partir dos trechos encontrados. */
    private String buildDocCards(List<String> objs, String key) {
        // Prioridade: trechos cujo T\u00cdTULO \u00e9 exatamente a palavra; depois t\u00edtulo no plural
        // (ex.: "classes" para "class"); por \u00faltimo quem s\u00f3 cita no texto. Sem isso, uma
        // documenta\u00e7\u00e3o completa faria o tooltip listar dezenas de cap\u00edtulos irrelevantes.
        List<String> same = new ArrayList<String>();
        List<String> exact = new ArrayList<String>();
        List<String> plural = new ArrayList<String>();
        List<String> textOnly = new ArrayList<String>();
        String termo = key == null ? "" : key.trim();
        for (String o : objs) {
            String heading = nz(extractJsonString(o, "heading"));
            String text = nz(extractJsonString(o, "text"));
            // Titulo identico ao termo (### super) e o alvo mais preciso:
            // evita cartoes que falam de v\u00e1rios assuntos ("this e super").
            if (heading.trim().equalsIgnoreCase(termo)) same.add(o);
            else if (mentionsTerm(heading, key, false)) exact.add(o);
            else if (mentionsTerm(heading, key, true)) plural.add(o);
            else if (mentionsTerm(text, key, true)) textOnly.add(o);
        }
        List<String> chosen = new ArrayList<String>();
        if (!same.isEmpty()) chosen.addAll(same);
        else chosen.addAll(exact.isEmpty() ? plural : exact);
        boolean byHeading = !chosen.isEmpty();
        if (!byHeading) chosen.addAll(textOnly);
        if (chosen.isEmpty()) chosen.addAll(objs);
        // Limite de seguran\u00e7a: o corpo do tooltip rola, mas n\u00e3o deve virar um cap\u00edtulo inteiro.
        int cap = byHeading ? 6 : 4;
        if (chosen.size() > cap) chosen = new ArrayList<String>(chosen.subList(0, cap));

        StringBuilder sb = new StringBuilder();
        String lastHead = "";
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (String o : chosen) {
            String heading = nz(extractJsonString(o, "heading"));
            String file = nz(extractJsonString(o, "file"));
            String rawText = nz(extractJsonString(o, "text"));
            String head = !heading.isEmpty() ? heading : file;
            // A indexa\u00e7\u00e3o pode dividir uma se\u00e7\u00e3o longa em v\u00e1rios trechos:
            // n\u00e3o repetir o mesmo cart\u00e3o/cabe\u00e7alho id\u00eanticos.
            if (!seen.add(head + "\u0000" + rawText)) continue;
            String text = stripDuplicateHeading(rawText, heading);
            if (text.trim().isEmpty()) continue;
            text = compactTooltipMarkdown(text, 1200);
            String body = markdownToHtmlFragment(text);
            if (body.trim().isEmpty()) continue;
            boolean continuation = head.equals(lastHead);
            sb.append("<div class='hv-card'>");
            sb.append("<div class='hv-card-head'>").append(htmlEscape(head));
            if (continuation) sb.append(" <span class='hv-cont'>continua\u00e7\u00e3o</span>");
            sb.append("</div>");
            if (!continuation && !file.isEmpty() && !file.equals(head)) {
                sb.append("<div class='hv-card-src'>Fonte: ").append(htmlEscape(file)).append("</div>");
            }
            sb.append("<div class='hv-doc'>").append(body).append("</div>");
            sb.append("</div>");
            lastHead = head;
        }
        return sb.toString();
    }

    /**
     * Verdadeiro quando o texto cita o termo como palavra inteira. Com {@code plural},
     * aceita o plural simples (class/classes, boolean/booleans).
     */
    private static boolean mentionsTerm(String text, String key, boolean plural) {
        String k = key == null ? "" : key.trim();
        if (k.isEmpty() || text == null || text.isEmpty()) return false;
        Pattern p = Pattern.compile("(?i)(?<![A-Za-z0-9_])" + Pattern.quote(k)
                + (plural ? "(?:s|es)?" : "") + "(?![A-Za-z0-9_])");
        return p.matcher(text).find();
    }

    /** Remove o t\u00edtulo repetido no in\u00edcio do texto quando ele j\u00e1 \u00e9 o cabe\u00e7alho do cart\u00e3o. */
    private static String stripDuplicateHeading(String text, String heading) {
        if (text == null) return "";
        String s = text.replace("\r\n", "\n").replace('\r', '\n');
        if (heading == null || heading.trim().isEmpty()) return s;
        String[] parts = s.split("\n", 2);
        String plain = parts[0].trim().replaceFirst("^#{1,6}\\s+", "").trim();
        if (plain.equals(heading.trim())) return parts.length > 1 ? parts[1] : "";
        return s;
    }

    /** Mapeia a extensao/nome do arquivo para o escopo primario das documentacoes. */
    private static String docLangForPath(String path) {
        if (path == null) return "";
        String p = path.toLowerCase(Locale.ROOT);
        String name = p.contains("/") ? p.substring(p.lastIndexOf('/') + 1) : p;
        if (name.equals("pom.xml")) return "maven";
        if (name.equals("build.gradle") || name.equals("build.gradle.kts")) return "gradle";
        if (name.equals("persistence.xml") || name.equals("hibernate.cfg.xml")) return "hibernate";
        if (name.equals("glassfish-web.xml") || name.equals("sun-web.xml") || name.equals("domain.xml")) return "glassfish";
        if (name.equals("dockerfile") || name.startsWith("dockerfile.")) return "docker";
        if (p.endsWith(".java")) return "java";
        if (p.endsWith(".py")) return "python";
        if (p.endsWith(".js") || p.endsWith(".mjs") || p.endsWith(".cjs")) return "javascript";
        if (p.endsWith(".ts") || p.endsWith(".tsx")) return "typescript";
        if (p.endsWith(".sql")) return "sql";
        if (p.endsWith(".kt") || p.endsWith(".kts")) return "kotlin";
        if (p.endsWith(".rb")) return "ruby";
        if (p.endsWith(".go")) return "go";
        if (p.endsWith(".rs")) return "rust";
        return "";
    }

    /**
     * Extrai os objetos top-level de um array JSON de objetos (string-aware), a partir de uma chave.
     * Ex.: {"chunks":[{"a":"{"},{"b":1}]} retorna os dois objetos.
     */
    private static List<String> extractJsonObjectArray(String json, String key) {
        List<String> out = new ArrayList<String>();
        if (json == null) return out;
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\\[").matcher(json);
        if (!m.find()) return out;
        int depth = 0, start = -1;
        boolean inString = false, esc = false;
        for (int i = m.end(); i < json.length(); i++) {
            char c = json.charAt(i);
            if (inString) {
                if (esc) esc = false;
                else if (c == '\\') esc = true;
                else if (c == '"') inString = false;
                continue;
            }
            if (c == '"') inString = true;
            else if (c == '{') { if (depth == 0) start = i; depth++; }
            else if (c == '}') { depth--; if (depth == 0 && start >= 0) { out.add(json.substring(start, i + 1)); start = -1; } }
            else if (c == ']' && depth == 0) break;
        }
        return out;
    }

    private static String jsArray(List<String> items) {
        StringBuilder sb = new StringBuilder("[");
        if (items != null) {
            for (int i = 0; i < items.size(); i++) {
                if (i > 0) sb.append(",");
                sb.append(jsString(items.get(i)));
            }
        }
        return sb.append("]").toString();
    }

    /** Busca quais palavras reservadas da linguagem possuem documentacao e atualiza o editor. */
    private void requestKeywordDocs(final EditorWidget widget, final String keywords) {
        if (widget == null || keywords == null || keywords.trim().isEmpty()) return;
        final String lang = docLangForPath(widget.path);
        final String ctx = docProjectContext();
        if (lang.isEmpty() && ctx.isEmpty()) return;
        final String csv = keywords.replace('|', ',');
        Task<String> t = new Task<String>() {
            @Override protected String call() throws Exception {
                return httpGet(apiBase() + "/docs/keywords?lang=" + urlEnc(lang)
                        + docContextParam() + "&words=" + urlEnc(csv), true);
            }
        };
        t.setOnSucceeded(e -> {
            List<String> documented = extractJsonStringArray(t.getValue(), "documented");
            try { widget.engine.executeScript("window.__setDocKeywords(" + jsArray(documented) + ");"); } catch (Exception ignored) { }
        });
        Thread th = new Thread(t, "docs-keywords");
        th.setDaemon(true);
        th.start();
    }

    /**
     * Consulta sugestoes de autocomplete na documentacao (prefixo) e devolve ao editor WebView.
     * Executa em segundo plano para nao bloquear a digitacao.
     */
    private void requestDocCompletion(final EditorWidget widget, final String prefix) {
        if (widget == null || prefix == null || prefix.length() < 2) return;
        final String pfx = prefix;
        final String lang = docLangForPath(widget.path);
        Task<String> t = new Task<String>() {
            @Override protected String call() throws Exception {
                String url = apiBase() + "/docs/complete?prefix=" + urlEnc(pfx)
                        + (lang.isEmpty() ? "" : "&lang=" + urlEnc(lang)) + docContextParam() + "&limit=12";
                return httpGet(url, true);
            }
        };
        t.setOnSucceeded(e -> {
            List<String> items = extractJsonStringListItems(t.getValue());
            if (items == null || items.isEmpty()) return;
            try {
                widget.engine.executeScript("window.__completeResult(" + jsString(pfx) + "," + jsArray(items) + ");");
            } catch (Exception ignored) { }
        });
        Thread th = new Thread(t, "docs-complete");
        th.setDaemon(true);
        th.start();
    }

    private void scheduleAutoInsight(final String selection) {
        if (!autoInsightEnabled) return;
        final String sel = selection == null ? "" : selection.trim();
        if (sel.length() < 10) return;
        final String key = (getCurrentPath() == null ? "" : getCurrentPath()) + "|" + Integer.toString(sel.length()) + "|" + sel.substring(0, Math.min(80, sel.length()));
        if (key.equals(autoInsightLastKey)) return;
        autoInsightLastKey = key;
        if (autoInsightTimer != null) autoInsightTimer.stop();
        autoInsightTimer = new Timeline(new KeyFrame(Duration.seconds(1.5), e -> runCodeInsight()));
        autoInsightTimer.setCycleCount(1);
        autoInsightTimer.play();
    }

    private void askProjectFromPrompt() {
        final String q = promptArea.getText() == null ? "" : promptArea.getText().trim();
        if (q.isEmpty()) {
            showInfo("Digite uma pergunta no prompt do chat e clique em Perguntar ao Projeto.");
            return;
        }
        addUserMessage("[Perguntar ao Projeto] " + q);
        promptArea.clear();
        showStreamingAssistant();
        runAsync("Perguntando ao projeto...", new Task<String>() {
            @Override protected String call() throws Exception {
                String payload = "{\"question\":" + jsonQuote(q) + "}";
                return httpSend(apiBase() + "/intelligence/ask", "POST", payload, true);
            }
        }, result -> {
            removeStreamingRowIfAny();
            String answer = extractJsonString(result, "answer");
            if (answer == null || answer.trim().isEmpty()) answer = "(sem resposta)";
            String refsText = extractJsonString(result, "referencesText");
            StringBuilder msg = new StringBuilder(answer);
            if (refsText != null && !refsText.trim().isEmpty()) {
                msg.append("\n\nReferencias (indice):\n").append(refsText);
            }
            addAssistantMessage(msg.toString(), extractCommandsFromText(msg.toString()));
            status("Pergunta ao projeto concluída");
        }, err -> {
            removeStreamingRowIfAny();
            showError("Erro ao perguntar ao projeto", err.getMessage());
        });
    }

    private void runCodeInsight() {
        final String path = getCurrentPath();
        final String selection = getSelectedEditorText();
        final String content = selection != null && !selection.trim().isEmpty() ? selection : getCurrentEditorText();
        if ((content == null || content.trim().isEmpty()) && (path == null || path.trim().isEmpty())) {
            showInfo("Abra um arquivo ou selecione um trecho para gerar insight.");
            return;
        }
        final String q = "Explique o codigo selecionado/arquivo: responsabilidade, fluxo, riscos e melhorias.";
        addUserMessage("[Insight] " + (path == null ? "(sem arquivo)" : path));
        showStreamingAssistant();
        runAsync("Gerando insight...", new Task<String>() {
            @Override protected String call() throws Exception {
                String payload = "{"
                        + "\"path\":" + jsonQuote(path == null ? "" : path) + ","
                        + "\"selection\":" + jsonQuote(selection == null ? "" : selection) + ","
                        + "\"question\":" + jsonQuote(q)
                        + "}";
                return httpSend(apiBase() + "/intelligence/insight", "POST", payload, true);
            }
        }, result -> {
            removeStreamingRowIfAny();
            String answer = extractJsonString(result, "answer");
            String cached = extractJsonString(result, "cached");
            if (answer == null || answer.trim().isEmpty()) answer = "(sem resposta)";
            String prefix = "true".equalsIgnoreCase(cached) ? "[cache] " : "";
            addAssistantMessage(prefix + answer, extractCommandsFromText(answer));
            status("Insight gerado");
        }, err -> {
            removeStreamingRowIfAny();
            showError("Erro no insight", err.getMessage());
        });
    }
    private void generateKnowledgeBaseDocs() {
        runAsync("Gerando documenta\u00e7\u00e3o...", new Task<String>() {
            @Override protected String call() throws Exception {
                return httpSend(apiBase() + "/intelligence/docs/generate", "POST", "{}", true);
            }
        }, result -> {
            status("Documenta\u00e7\u00e3o gerada em .noturno/docs");
            log("[docs] geradas: " + (result == null ? "" : result.trim()));
            refreshWorkspace(true);
            openFileInEditor(".noturno/docs/overview.md");
        }, err -> showError("Erro ao gerar docs", err.getMessage()));
    }

    private Button miniAction(String text, javafx.event.EventHandler<javafx.event.ActionEvent> handler) {
        Button b = new Button(text);
        b.setOnAction(handler);
        b.getStyleClass().addAll("ghost-btn", "small-btn");
        return b;
    }

    private Button iconAction(String icon, String tooltip, javafx.event.EventHandler<javafx.event.ActionEvent> handler) {
        Button b = new Button(icon);
        b.setOnAction(handler);
        b.setTooltip(new Tooltip(tooltip));
        b.getStyleClass().addAll("ghost-btn", "icon-action-btn");
        b.setMinSize(28, 28);
        b.setPrefSize(28, 28);
        return b;
    }

    private Button iconActionSvg(String svg, String tooltip, javafx.event.EventHandler<javafx.event.ActionEvent> handler) {
        SVGPath path = new SVGPath();
        path.setContent(svg);
        path.setFill(Color.web("#F1F3F6"));
        path.setScaleX(0.583);
        path.setScaleY(0.583);
        StackPane g = new StackPane(path);
        g.setMinSize(14, 14);
        g.setPrefSize(14, 14);
        g.setMaxSize(14, 14);
        g.setAlignment(Pos.CENTER);
        Button b = new Button();
        b.setGraphic(g);
        b.setOnAction(handler);
        b.setTooltip(new Tooltip(tooltip));
        b.getStyleClass().addAll("ghost-btn", "icon-action-btn");
        b.setMinSize(24, 24);
        b.setPrefSize(24, 24);
        b.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        b.setAccessibleText(tooltip);
        return b;
    }

    /** Botao compacto com icone SVG (usado no rodape das respostas do chat). */
    private Button chatActionIcon(String svg, String tooltip, javafx.event.EventHandler<javafx.event.ActionEvent> handler) {
        SVGPath path = new SVGPath();
        path.setContent(svg);
        path.setFill(Color.web("#9aa7bb"));
        path.setScaleX(0.50);
        path.setScaleY(0.50);
        StackPane g = new StackPane(path);
        g.setMinSize(12, 12);
        g.setPrefSize(12, 12);
        g.setMaxSize(12, 12);
        g.setAlignment(Pos.CENTER);
        Button b = new Button();
        b.setGraphic(g);
        b.setOnAction(handler);
        b.setTooltip(new Tooltip(tooltip));
        b.setAccessibleText(tooltip);
        b.getStyleClass().add("msg-icon-btn");
        return b;
    }

    /**
     * Icone do botao de enviar no estilo TRAE: seta para cima quando ocioso,
     * quadrado (parar) enquanto a resposta esta sendo gerada.
     */
    private static Node sendIcon(boolean stop) {
        SVGPath path = new SVGPath();
        path.setContent(stop
                ? "M6 6 H18 V18 H6 Z"
                : "M12 4 L4 12 L9 12 L9 20 L15 20 L15 12 L20 12 Z");
        path.getStyleClass().add("send-icon");
        path.setScaleX(0.58);
        path.setScaleY(0.58);
        StackPane g = new StackPane(path);
        g.setMinSize(16, 16);
        g.setPrefSize(16, 16);
        g.setMaxSize(16, 16);
        g.setAlignment(Pos.CENTER);
        return g;
    }

    /** Alterna o botao Enviar entre o estado ocioso (seta) e o estado em execucao (parar). */
    private void setSendButtonState(boolean running) {
        if (sendButton == null) return;
        sendButton.setGraphic(sendIcon(running));
        sendButton.setTooltip(new Tooltip(running
                ? "Cancelar"
                : "Enviar (Enter). Nova linha: Shift+Enter"));
    }

    /** Botao de icone compacto para a barra do bloco de codigo. */
    private Button codeActionIcon(String svg, String tooltip, javafx.event.EventHandler<javafx.event.ActionEvent> handler) {
        SVGPath path = new SVGPath();
        path.setContent(svg);
        path.setFill(Color.web("#cfd6e2"));
        path.setScaleX(0.58);
        path.setScaleY(0.58);
        StackPane g = new StackPane(path);
        g.setMinSize(14, 14);
        g.setPrefSize(14, 14);
        g.setMaxSize(14, 14);
        g.setAlignment(Pos.CENTER);
        Button b = new Button();
        b.setGraphic(g);
        b.setOnAction(handler);
        b.setTooltip(new Tooltip(tooltip));
        b.setAccessibleText(tooltip);
        b.getStyleClass().add("code-btn");
        b.setMinSize(26, 26);
        b.setPrefSize(26, 26);
        b.setMaxSize(26, 26);
        b.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        b.setFocusTraversable(false);
        return b;
    }

    private static final class SearchResultItem {
        final String path;
        final int line;
        final int column;
        final String preview;

        SearchResultItem(String path, int line, int column, String preview) {
            this.path = path == null ? "" : path;
            this.line = line;
            this.column = column;
            this.preview = preview == null ? "" : preview;
        }
    }

    private static final class QuickOpenItem {
        final String path;
        final String name;

        QuickOpenItem(String path, String name) {
            this.path = path == null ? "" : path;
            String n = name == null ? "" : name.trim();
            if (n.isEmpty()) {
                String p = this.path.replace('\\', '/');
                int slash = p.lastIndexOf('/');
                n = slash >= 0 ? p.substring(slash + 1) : p;
            }
            this.name = n;
        }
    }

    private VBox buildPlaceholderPanel(String kickerText, String titleText, String body, String actionText, Runnable action) {
        Label kicker = new Label(kickerText);
        kicker.getStyleClass().add("panel-kicker");
        Label title = new Label(titleText);
        title.getStyleClass().add("panel-title");
        Label sub = new Label(body);
        sub.getStyleClass().add("panel-sub");
        sub.setWrapText(true);
        VBox content = new VBox(8, kicker, title, sub);
        content.setPadding(new Insets(18));
        if (actionText != null && action != null) {
            Button b = new Button(actionText);
            b.getStyleClass().add("ghost-btn");
            b.setOnAction(e -> action.run());
            content.getChildren().add(b);
        }
        VBox box = new VBox(content);
        box.getStyleClass().add("side-panel");
        box.setPrefWidth(320);
        box.setMinWidth(260);
        return box;
    }

    private VBox buildProjectsPanel() {
        Label kicker = new Label("PROJETOS");
        kicker.getStyleClass().add("panel-kicker");
        Label title = new Label("Projetos recentes");
        title.getStyleClass().add("panel-title");
        Label sub = new Label("Abra uma pasta local. O histórico é salvo neste computador.");
        sub.getStyleClass().add("panel-sub");
        sub.setWrapText(true);
        Button open = new Button("Abrir pasta...");
        open.getStyleClass().add("primary-cta");
        open.setOnAction(e -> openFolderPicker());
        recentProjectsBox = new VBox(8);
        recentProjectsBox.setPadding(new Insets(8, 0, 0, 0));
        Label recentesLabel = new Label("RECENTES");
        recentesLabel.getStyleClass().add("section-label");
        VBox content = new VBox(8, kicker, title, sub, open, new Separator(), recentesLabel, recentProjectsBox);
        content.setPadding(new Insets(18));
        VBox box = new VBox(content);
        box.getStyleClass().add("side-panel");
        box.setPrefWidth(320);
        box.setMinWidth(260);
        return box;
    }

    /**
     * Painel da rail que acompanha, em tempo real, a execucao do agente:
     * pensamento, chamadas de ferramenta, resultados, arquivos alterados,
     * validacoes de teste/compilacao e pedidos de aprovacao.
     */
    private VBox buildActivityPanel() {
        Label kicker = new Label("ATIVIDADE");
        kicker.getStyleClass().add("panel-kicker");
        Label title = new Label("Atividade do agente");
        title.getStyleClass().add("panel-title");
        Label sub = new Label("Fluxo de execucao do agente: raciocinio, ferramentas, arquivos e validacoes.");
        sub.getStyleClass().add("panel-sub");
        sub.setWrapText(true);

        activityStatusLabel = new Label("Aguardando execucao...");
        activityStatusLabel.getStyleClass().add("muted");
        activityStatusLabel.setWrapText(true);

        Button copy = new Button("Copiar log");
        copy.getStyleClass().add("ghost-btn");
        copy.setTooltip(new Tooltip("Copiar o log completo da atividade"));
        copy.setOnAction(e -> copyActivityLog());

        Button clear = new Button("Limpar");
        clear.getStyleClass().add("ghost-btn");
        clear.setOnAction(e -> clearActivity());

        HBox toolbar = new HBox(8, activityStatusLabel, copy, clear);
        toolbar.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(activityStatusLabel, Priority.ALWAYS);

        activityFeed = new VBox(6);
        activityFeed.setPadding(new Insets(4, 2, 4, 2));
        activityScroll = new ScrollPane(activityFeed);
        activityScroll.setFitToWidth(true);
        activityScroll.getStyleClass().add("activity-scroll");
        VBox.setVgrow(activityScroll, Priority.ALWAYS);

        VBox content = new VBox(8, kicker, title, sub, new Separator(), toolbar, activityScroll);
        content.setPadding(new Insets(18));
        VBox box = new VBox(content);
        box.getStyleClass().add("side-panel");
        box.setPrefWidth(320);
        box.setMinWidth(260);
        return box;
    }

    private void clearActivity() {
        if (activityFeed != null) activityFeed.getChildren().clear();
        activityCount = 0;
        activityThinkingEntry = null;
        activityThinkingLine = null;
        activityThinkingBuffer.setLength(0);
        activityLog.setLength(0);
        lastActivityKey = "";
        if (activityStatusLabel != null) activityStatusLabel.setText("Aguardando execucao...");
    }

    /** Copia o log completo da atividade (para compartilhar/depurar). */
    private void copyActivityLog() {
        String text = activityLog == null ? "" : activityLog.toString().trim();
        if (text.isEmpty()) {
            showInfo("Nao ha atividade para copiar.");
            return;
        }
        copyToClipboard(text);
        status("Log da atividade copiado");
    }

    private void appendActivityLog(String kind, String text) {
        if (activityLog == null) return;
        String k = kind == null ? "evento" : kind.trim();
        String body = text == null ? "" : text.trim();
        if (body.isEmpty()) return;
        activityLog.append("[").append(k.toUpperCase(Locale.ROOT)).append("] ").append(body).append("\n\n");
        // evita crescer sem limite
        int max = 120000;
        if (activityLog.length() > max) {
            activityLog.delete(0, activityLog.length() - max);
        }
    }

    /** Remove marcacao Markdown simples para exibir texto limpo na atividade. */
    private static String cleanActivityMarkdown(String text) {
        if (text == null) return "";
        String s = text.replace("\r", "").trim();
        if (s.isEmpty()) return "";
        // "### Titulo" / "## Titulo" / "# Titulo"
        s = s.replaceAll("(?m)^#{1,6}\\s*", "");
        // **negrito** / __negrito__
        s = s.replaceAll("\\*\\*(.+?)\\*\\*", "$1");
        s = s.replaceAll("__(.+?)__", "$1");
        // `codigo`
        s = s.replaceAll("`([^`]+)`", "$1");
        // links [rotulo](url) -> rotulo (url)
        s = s.replaceAll("\\[([^\\]]+)\\]\\(([^)]+)\\)", "$1 ($2)");
        // marcadores de lista no inicio da linha
        s = s.replaceAll("(?m)^\\s*[-*]\\s+", "- ");
        // remove sobra de ** isolado
        s = s.replace("**", "");
        return s.trim();
    }

    /** Atualiza, no lugar, a entrada de raciocinio do modelo (evita inundar o feed). */
    private void recordThinking(String chunk) {
        if (activityFeed == null || chunk == null) return;
        final String piece = chunk;
        if (piece.isEmpty()) return;
        if (!Platform.isFxApplicationThread()) {
            Platform.runLater(() -> recordThinking(piece));
            return;
        }
        activityThinkingBuffer.append(piece);
        if (activityThinkingBuffer.length() > 4000) {
            activityThinkingBuffer.delete(0, activityThinkingBuffer.length() - 4000);
        }
        if (activityThinkingEntry == null) {
            Label chip = new Label("PENSANDO");
            chip.getStyleClass().addAll("activity-chip", "activity-chip-pensando");
            activityThinkingLine = new Label();
            activityThinkingLine.getStyleClass().add("activity-line");
            activityThinkingLine.setWrapText(true);
            activityThinkingEntry = new VBox(2, chip, activityThinkingLine);
            activityThinkingEntry.getStyleClass().addAll("activity-entry", "activity-entry-pensando");
            activityFeed.getChildren().add(activityThinkingEntry);
        }
        String txt = cleanActivityMarkdown(activityThinkingBuffer.toString());
        activityThinkingLine.setText(txt.length() > 800 ? "…" + txt.substring(txt.length() - 800) : txt);
        if (activityStatusLabel != null) activityStatusLabel.setText("Raciocinando...");
        if (activityScroll != null) Platform.runLater(() -> activityScroll.setVvalue(1.0));
    }

    /**
     * Registra uma linha no painel de atividade. Seguro para chamar de
     * qualquer thread (redireciona para a thread da UI JavaFX).
     */
    private void recordActivity(String kind, String text) {
        if (activityFeed == null) return;
        final String label = kind == null ? "" : kind;
        final String body = text == null ? "" : text.trim();
        if (body.isEmpty()) return;
        if (!Platform.isFxApplicationThread()) {
            Platform.runLater(() -> recordActivity(label, body));
            return;
        }
        // Um novo evento encerra o bloco de raciocinio corrente (salva no log antes de limpar).
        if (activityThinkingBuffer.length() > 0) {
            appendActivityLog("pensando", cleanActivityMarkdown(activityThinkingBuffer.toString()));
        }
        activityThinkingEntry = null;
        activityThinkingLine = null;
        activityThinkingBuffer.setLength(0);

        String kindKey = label.toLowerCase(Locale.ROOT);
        String chipText = label.toUpperCase(Locale.ROOT);
        String display = cleanActivityMarkdown(body);
        // Plano do Agent chega como "Plano:\n1. ...": destaca como etapa legível.
        if ("status".equals(kindKey) && body.toLowerCase(Locale.ROOT).startsWith("plano")) {
            chipText = "PLANO";
            kindKey = "plano";
            // preserva as quebras/numeração do plano, apenas limpando markdown
            display = cleanActivityMarkdown(body);
            // remove prefixo redundante "Plano:" da primeira linha
            display = display.replaceFirst("(?i)^plano\\s*:?\\s*", "").trim();
        } else if ("status".equals(kindKey)) {
            chipText = "STATUS";
        } else if ("ferramenta".equals(kindKey)) {
            chipText = "FERRAMENTA";
        } else if ("arquivo".equals(kindKey)) {
            chipText = "ARQUIVO";
        } else if ("validacao".equals(kindKey)) {
            chipText = "VALIDACAO";
        } else if ("aprovacao".equals(kindKey)) {
            chipText = "APROVACAO";
        } else if ("resultado".equals(kindKey)) {
            chipText = "RESULTADO";
        } else if ("erro".equals(kindKey)) {
            chipText = "ERRO";
        }

        String key = chipText + "\n" + display;
        if (key.equals(lastActivityKey)) {
            if (activityStatusLabel != null) activityStatusLabel.setText(activityCount + " evento(s)");
            return; // evita repetir o mesmo status/plano em sequencia
        }
        lastActivityKey = key;

        appendActivityLog(chipText, display);

        Label chip = new Label(chipText);
        chip.getStyleClass().addAll("activity-chip", "activity-chip-" + kindKey);

        Label line = new Label(display.length() > 1200 ? display.substring(0, 1200) + "…" : display);
        line.getStyleClass().add("activity-line");
        line.setWrapText(true);
        line.setMaxWidth(Double.MAX_VALUE);

        VBox entry = new VBox(4, chip, line);
        entry.getStyleClass().addAll("activity-entry", "activity-entry-" + kindKey);
        activityFeed.getChildren().add(entry);
        activityCount++;
        // Limita o crescimento do feed em execucoes muito longas.
        if (activityFeed.getChildren().size() > 300) {
            activityFeed.getChildren().remove(0, activityFeed.getChildren().size() - 300);
        }
        if (activityStatusLabel != null) {
            activityStatusLabel.setText(activityCount + " evento(s)");
        }
        if (activityScroll != null) {
            Platform.runLater(() -> activityScroll.setVvalue(1.0));
        }
    }

    /** Abre o painel de atividade automaticamente na primeira ferramenta da execucao. */
    private void maybeAutoOpenActivity() {
        if (activityAutoOpened) return;
        activityAutoOpened = true;
        if (!"activity".equals(activeNav) || sidePanelStack == null || !sidePanelStack.isVisible()) {
            showSidePanel("activity");
        }
    }

    private static String firstLineOf(String s) {
        if (s == null) return "";
        String t = s.replace("\r", "");
        int nl = t.indexOf('\n');
        return nl >= 0 ? t.substring(0, nl) : t;
    }

    private VBox buildSettingsPanel() {
        Label kicker = new Label("CONFIGURA\u00c7\u00d5ES");
        kicker.getStyleClass().add("panel-kicker");
        Label title = new Label("Ambiente");
        title.getStyleClass().add("panel-title");
        Label sub = new Label("Conex\u00e3o local do backend, modelo Ollama e prefer\u00eancias do chat.");
        sub.getStyleClass().add("panel-sub");
        sub.setWrapText(true);

        languageBox = new ComboBox<String>();
        languageBox.getItems().add("Portugu\u00eas (pt-BR)");
        languageBox.setValue("Portugu\u00eas (pt-BR)");
        languageBox.setDisable(true);
        languageBox.setMaxWidth(Double.MAX_VALUE);
        // Normaliza preferencias antigas que haviam selecionado ingles.
        if ("en".equalsIgnoreCase(uiPrefs.getProperty("chat.language", "pt-BR"))) {
            uiPrefs.setProperty("chat.language", "pt-BR");
            saveUiPrefs();
            log("[config] idioma da IA normalizado para Portugues (pt-BR)");
        }

        Label langHint = new Label("Idioma das respostas da IA: Portugu\u00eas (pt-BR), obrigat\u00f3rio.");
        langHint.getStyleClass().add("muted");
        langHint.setWrapText(true);

        GridPane grid = new GridPane();
        grid.setHgap(10); grid.setVgap(10);
        grid.add(new Label("URL da API"), 0, 0); grid.add(apiBaseField, 1, 0);
        grid.add(new Label("Chave da API"), 0, 1); grid.add(apiKeyField, 1, 1);
        grid.add(new Label("Modelo"), 0, 2); grid.add(modelBox, 1, 2);
        grid.add(new Label("Idioma da IA"), 0, 3); grid.add(languageBox, 1, 3);
        GridPane.setHgrow(apiBaseField, Priority.ALWAYS);
        GridPane.setHgrow(apiKeyField, Priority.ALWAYS);
        GridPane.setHgrow(modelBox, Priority.ALWAYS);
        GridPane.setHgrow(languageBox, Priority.ALWAYS);

        Button test = new Button("Testar conex\u00e3o");
        test.getStyleClass().add("primary-cta");
        test.setOnAction(e -> { checkStatus(); refreshModels(); refreshWorkspace(); });
        Button refreshModels = new Button("Recarregar modelos");
        refreshModels.getStyleClass().add("ghost-btn");
        refreshModels.setOnAction(e -> refreshModels());

        Label hint = new Label("Dica: para abrir pastas do Windows, execute o .jar localmente. No Docker, o workspace padr\u00e3o \u00e9 /data/workspace.");
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);

        // Sessao Documentacao: gerencia repositorios GitHub de documentacao tecnica (Markdown).
        Label docTitle = new Label("Documenta\u00e7\u00e3o");
        docTitle.getStyleClass().add("panel-title");
        Label docSub = new Label("Fontes de documenta\u00e7\u00e3o t\u00e9cnica (Markdown): linguagens, frameworks, ferramentas, servidores, arquitetura, seguran\u00e7a e CLI.");
        docSub.getStyleClass().add("panel-sub");
        docSub.setWrapText(true);
        Button docLangBtn = new Button("Documenta\u00e7\u00e3o");
        docLangBtn.getStyleClass().add("ghost-btn");
        docLangBtn.setOnAction(e -> openDocsManager());
        VBox docSection = new VBox(10, new Separator(), docTitle, docSub, new HBox(8, docLangBtn));

        // Sessao Sintaxe: cores das categorias do editor por linguagem.
        Label synTitle = new Label("Sintaxe");
        synTitle.getStyleClass().add("panel-title");
        Label synSub = new Label("Cores das categorias do editor, por linguagem.");
        synSub.getStyleClass().add("panel-sub");
        synSub.setWrapText(true);
        Button synBtn = new Button("Personalizar cores");
        synBtn.getStyleClass().add("ghost-btn");
        synBtn.setOnAction(e -> openSyntaxSettings());
        VBox synSection = new VBox(10, new Separator(), synTitle, synSub, new HBox(8, synBtn));

        // Secao Variaveis de Ambiente / Ferramentas
        Label jdkTitle = new Label("Variáveis de Ambiente");
        jdkTitle.getStyleClass().add("panel-title");
        Label jdkSub = new Label("Gerencie JDK, Maven e GlassFish: instalações, versão ativa da Noturno e variáveis do usuário/sistema.");
        jdkSub.getStyleClass().add("panel-sub");
        jdkSub.setWrapText(true);
        Button jdkBtn = new Button("Gerenciar ambiente");
        jdkBtn.getStyleClass().add("ghost-btn");
        jdkBtn.setOnAction(e -> openJdkManager());
        VBox jdkSection = new VBox(10, new Separator(), jdkTitle, jdkSub, new HBox(8, jdkBtn));

        VBox content = new VBox(12, kicker, title, sub, new Separator(), grid, langHint, new HBox(8, test, refreshModels), hint, jdkSection, docSection, synSection);
        content.setPadding(new Insets(18));
        VBox box = new VBox(content);
        box.getStyleClass().add("side-panel");
        box.setPrefWidth(360);
        box.setMinWidth(300);
        return box;
    }

    private volatile String lastJdkStatusJson;

    // ---------------- Variaveis de Ambiente / JDKs ----------------

    private void openJdkManager() {
        final Stage modal = new Stage();
        modal.initOwner(primaryStage());
        modal.initModality(Modality.NONE);
        styleModalStage(modal, "Gerenciador de Ambiente");
        modal.setMinWidth(900);
        modal.setMinHeight(620);

        final Label title = new Label("Ambiente de desenvolvimento");
        title.getStyleClass().add("jdk-title");
        final Label sub = new Label("Gerencie JDK, Maven e GlassFish: instalações detectadas, seleção da Noturno/projeto e variáveis do Windows.");
        sub.getStyleClass().add("muted");
        sub.setWrapText(true);
        VBox headText = new VBox(2, title, sub);

        final Button refreshBtn = new Button("Detectar");
        refreshBtn.getStyleClass().add("ghost-btn");
        final Button clearProjectBtn = new Button("Limpar JDK do projeto");
        clearProjectBtn.getStyleClass().add("ghost-btn");
        final Button diagBtn = new Button("Diagnóstico");
        diagBtn.getStyleClass().add("ghost-btn");
        HBox headActions = new HBox(8, diagBtn, clearProjectBtn, refreshBtn);
        headActions.setAlignment(Pos.CENTER_RIGHT);
        Region headSpacer = new Region();
        HBox.setHgrow(headSpacer, Priority.ALWAYS);
        HBox header = new HBox(12, headText, headSpacer, headActions);
        header.setAlignment(Pos.TOP_LEFT);

        final Label winValue = new Label("...");
        final Label noturnoValue = new Label("...");
        final Label projectValue = new Label("...");
        final Label details = new Label("");
        details.getStyleClass().add("jdk-details");
        details.setWrapText(true);

        GridPane summary = new GridPane();
        summary.setHgap(16);
        summary.setVgap(6);
        summary.getStyleClass().add("jdk-summary");
        addJdkSummaryRow(summary, 0, "Windows (JAVA_HOME)", winValue);
        addJdkSummaryRow(summary, 1, "JDK da Noturno", noturnoValue);
        addJdkSummaryRow(summary, 2, "JDK do projeto", projectValue);

        final VBox list = new VBox(8);
        list.getStyleClass().add("jdk-list");
        final ScrollPane scroll = new ScrollPane(list);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        scroll.getStyleClass().add("jdk-scroll");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        final ProgressIndicator jdkSpinner = new ProgressIndicator();
        jdkSpinner.setMaxSize(34, 34);
        jdkSpinner.setPrefSize(34, 34);
        final Label jdkLoadingText = new Label("Carregando JDKs...");
        jdkLoadingText.getStyleClass().add("jdk-loading-text");
        jdkLoadingText.setId("jdk-loading-text");
        jdkLoadingText.setStyle("-fx-text-fill: #f1f3f6; -fx-font-size: 12px; -fx-font-weight: 600;");
        VBox jdkLoadingCard = new VBox(10, jdkSpinner, jdkLoadingText);
        jdkLoadingCard.setAlignment(Pos.CENTER);
        jdkLoadingCard.getStyleClass().add("jdk-loading-card");
        jdkLoadingCard.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        jdkLoadingCard.setStyle("-fx-background-color: #15171a; -fx-border-color: #2a2d32; -fx-border-radius: 10; -fx-background-radius: 10; -fx-padding: 22 30 22 30;");
        final StackPane jdkLoadingOverlay = new StackPane(jdkLoadingCard);
        jdkLoadingOverlay.setAlignment(Pos.CENTER);
        jdkLoadingOverlay.getStyleClass().add("jdk-loading-overlay");
        jdkLoadingOverlay.setId("jdk-loading-overlay");
        jdkLoadingOverlay.setVisible(true);
        jdkLoadingOverlay.setManaged(true);
        jdkLoadingOverlay.setPickOnBounds(true);
        jdkLoadingOverlay.setStyle("-fx-background-color: rgba(0,0,0,0.45);");
        Label listTitle = new Label("Instalações detectadas");
        listTitle.getStyleClass().add("section-label");
        final Label listCount = new Label("");
        listCount.getStyleClass().add("doc-count");
        Region listSpacer = new Region();
        HBox.setHgrow(listSpacer, Priority.ALWAYS);
        HBox listHeader = new HBox(8, listTitle, listCount, listSpacer);
        listHeader.setAlignment(Pos.CENTER_LEFT);

        final ComboBox<String> majorBox = new ComboBox<String>();
        majorBox.getItems().addAll("8", "11", "17", "21", "25");
        majorBox.setValue("17");
        majorBox.getStyleClass().add("jdk-input");
        majorBox.setPrefWidth(140);
        majorBox.setMaxWidth(Double.MAX_VALUE);

        final String[] targetDirValue = new String[]{""};
        final Label targetDirLabel = new Label("Pasta padrão (automática)");
        targetDirLabel.getStyleClass().add("muted");
        targetDirLabel.setWrapText(true);
        targetDirLabel.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(targetDirLabel, Priority.ALWAYS);
        final Button pickDirBtn = new Button("Pasta de instalação...");
        pickDirBtn.getStyleClass().addAll("ghost-btn", "small-btn");
        pickDirBtn.setMinWidth(150);
        final Button clearDirBtn = new Button("Limpar");
        clearDirBtn.getStyleClass().addAll("ghost-btn", "small-btn");
        clearDirBtn.setVisible(false);
        clearDirBtn.setManaged(false);
        pickDirBtn.setOnAction(e -> {
            javafx.stage.DirectoryChooser dc = new javafx.stage.DirectoryChooser();
            dc.setTitle("Escolher pasta de instalação (opcional)");
            if (targetDirValue[0] != null && !targetDirValue[0].trim().isEmpty()) {
                try { java.io.File cur = new java.io.File(targetDirValue[0]); if (cur.isDirectory()) dc.setInitialDirectory(cur); } catch (Exception ignored) {}
            }
            java.io.File chosen = dc.showDialog(modal);
            if (chosen != null) {
                targetDirValue[0] = chosen.getAbsolutePath();
                targetDirLabel.setText(targetDirValue[0]);
                targetDirLabel.setStyle("-fx-text-fill: #e6e8eb;");
                clearDirBtn.setVisible(true); clearDirBtn.setManaged(true);
            }
        });
        clearDirBtn.setOnAction(e -> {
            targetDirValue[0] = "";
            targetDirLabel.setText("Pasta padrão (automática)");
            targetDirLabel.setStyle("");
            clearDirBtn.setVisible(false); clearDirBtn.setManaged(false);
        });

        final Button installBtn = new Button("Instalar");
        installBtn.getStyleClass().add("primary-cta");
        installBtn.setMinWidth(110);
        final ProgressBar progress = new ProgressBar(0);
        progress.setMaxWidth(Double.MAX_VALUE);
        progress.getStyleClass().add("jdk-progress");
        progress.setVisible(false);
        progress.setManaged(false);
        final Label log = new Label("");
        log.getStyleClass().add("jdk-log");
        log.setWrapText(true);
        log.setVisible(false);
        log.setManaged(false);

        HBox installRow = new HBox(8, majorBox, pickDirBtn, clearDirBtn, installBtn);
        installRow.setAlignment(Pos.CENTER_LEFT);
        HBox dirRow = new HBox(8, new Label("Destino:"), targetDirLabel);
        dirRow.setAlignment(Pos.CENTER_LEFT);
        ((Label) dirRow.getChildren().get(0)).getStyleClass().add("muted");
        Label installTitle = new Label("Instalar JDK (Temurin)");
        installTitle.getStyleClass().add("section-label");
        VBox installCard = new VBox(8, installTitle, installRow, dirRow, progress, log);
        installCard.getStyleClass().add("jdk-install-card");

        final String[] lastJson = new String[1];
        final Runnable load = new Runnable() {
            @Override public void run() {
                jdkLoadingText.setText("Carregando JDKs...");
                jdkLoadingOverlay.setVisible(true);
                jdkLoadingOverlay.setManaged(true);
                runAsync("Detectando JDKs...", new Task<String>() {
                    @Override protected String call() throws Exception {
                        String wr = getCurrentWorkspaceRootCached();
                        String q = (wr == null || wr.trim().isEmpty()) ? "" : ("?workspaceRoot=" + urlEnc(wr));
                        return httpGet(apiBase() + "/jdk/status" + q, true);
                    }
                }, json -> {
                    lastJson[0] = json;
                    lastJdkStatusJson = json;
                    renderJdkStatus(modal, list, listCount, winValue, noturnoValue, projectValue, details, json);
                    status("JDKs atualizados");
                    jdkLoadingOverlay.setVisible(false);
                    jdkLoadingOverlay.setManaged(false);
                }, err -> {
                    list.getChildren().clear();
                    jdkLoadingOverlay.setVisible(false);
                    jdkLoadingOverlay.setManaged(false);
                    Label errLbl = new Label("Falha ao carregar JDKs: " + err.getMessage());
                    errLbl.getStyleClass().add("muted");
                    errLbl.setWrapText(true);
                    list.getChildren().add(errLbl);
                    details.setText("Falha ao carregar JDKs: " + err.getMessage());
                    status("Falha ao carregar JDKs");
                });
            }
        };

        refreshBtn.setOnAction(e -> load.run());
        diagBtn.setOnAction(e -> {
            final String wr = getCurrentWorkspaceRootCached();
            runAsync("Diagnosticando ambiente...", new Task<String>() {
                @Override protected String call() throws Exception {
                    String q = (wr == null || wr.trim().isEmpty()) ? "" : ("?workspaceRoot=" + urlEnc(wr));
                    return httpGet(apiBase() + "/jdk/diagnostics" + q, true);
                }
            }, r -> {
                String user = nz(extractJsonString(r, "javaHomeUser"));
                String sys = nz(extractJsonString(r, "javaHomeSystem"));
                String eff = nz(extractJsonString(r, "effectiveJavaHome"));
                String whereJ = String.valueOf(extractJsonStringArray(r, "whereJava"));
                String whereC = String.valueOf(extractJsonStringArray(r, "whereJavac"));
                java.util.List<String> conflicts = extractJsonStringArray(r, "conflicts");
                StringBuilder sb = new StringBuilder();
                sb.append("JAVA_HOME (usuário): ").append(user.isEmpty() ? "(vazio)" : user).append("\n");
                sb.append("JAVA_HOME (sistema): ").append(sys.isEmpty() ? "(vazio)" : sys).append("\n");
                sb.append("JAVA_HOME efetivo (Noturno/projeto): ").append(eff.isEmpty() ? "(herdado)" : eff).append("\n\n");
                sb.append("where java: ").append(whereJ).append("\n");
                sb.append("where javac: ").append(whereC).append("\n\n");
                sb.append("Conflitos/avisos:\n");
                if (conflicts == null || conflicts.isEmpty()) sb.append("- nenhum detectado");
                else for (String c : conflicts) sb.append("- ").append(c).append("\n");
                showInfo(sb.toString());
            }, err -> showError(modal, "Diagnóstico", err.getMessage()));
        });
        clearProjectBtn.setOnAction(e -> {
            final String wr = getCurrentWorkspaceRootCached();
            if (wr == null || wr.trim().isEmpty()) { showError(modal, "JDK", "Abra uma pasta de projeto antes."); return; }
            runAsync("Removendo JDK do projeto...", new Task<String>() {
                @Override protected String call() throws Exception {
                    return httpSend(apiBase() + "/jdk/select-project", "POST", "{\"workspaceRoot\":" + jsonQuote(wr) + ",\"path\":\"\"}", true);
                }
            }, r -> { status("JDK do projeto removido"); load.run(); }, err -> showError(modal, "JDK", err.getMessage()));
        });
        installBtn.setOnAction(e -> {
            final String major = majorBox.getValue();
            final String dir = targetDirValue[0] == null ? "" : targetDirValue[0].trim();
            installBtn.setDisable(true);
            progress.setVisible(true); progress.setManaged(true); progress.setProgress(0);
            log.setVisible(true); log.setManaged(true);
            log.setText("Iniciando instalação do Java " + major + "...");
            runAsync("Instalando JDK " + major + "...", new Task<String>() {
                @Override protected String call() throws Exception {
                    String body = "{\"major\":" + major + ",\"targetDir\":" + jsonQuote(dir) + "}";
                    String start = httpSend(apiBase() + "/jdk/install", "POST", body, true);
                    String err = extractJsonString(start, "error");
                    if (err != null && !err.isEmpty() && !"null".equals(err)) throw new RuntimeException(err);
                    for (int i = 0; i < 600; i++) {
                        Thread.sleep(1000);
                        String st = httpGet(apiBase() + "/jdk/install-status", true);
                        final String msg = nz(extractJsonString(st, "message"));
                        final String phase = nz(extractJsonString(st, "phase"));
                        final int pctNum = extractJsonInt(st, "percent"); final String pct = String.valueOf(pctNum);
                        final String ilog = nz(extractJsonString(st, "log"));
                        Platform.runLater(() -> {
                            double p = 0;
                            try { p = Double.parseDouble(pct) / 100.0; } catch (Exception ignored) {}
                            progress.setProgress(Math.max(0, Math.min(1, p)));
                            log.setText(("[" + pct + "% " + phase + "] " + msg + "\n" + ilog).trim());
                        });
                        boolean running = st.contains("\"running\":true");
                        String jobErr = extractJsonString(st, "error");
                        if (!running) {
                            if (jobErr != null && !jobErr.isEmpty() && !"null".equals(jobErr)) throw new RuntimeException(jobErr);
                            return st;
                        }
                    }
                    throw new RuntimeException("Timeout aguardando instalação.");
                }
            }, json -> {
                installBtn.setDisable(false);
                progress.setProgress(1);
                status("JDK instalado");
                log.setText(("Concluído. " + nz(extractJsonString(json, "installedPath")) + "\n" + nz(extractJsonString(json, "log"))).trim());
                load.run();
            }, err -> {
                installBtn.setDisable(false);
                progress.setProgress(0);
                log.setText("Falha: " + err.getMessage());
                showError(modal, "Instalação JDK", err.getMessage());
            });
        });

        VBox content = new VBox(12,
                header,
                summary,
                details,
                new Separator(),
                listHeader,
                scroll,
                installCard);
        content.setPadding(new Insets(16));
        content.getStyleClass().add("jdk-content");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        HBox titleBar = buildModalTitleBar(modal, "Gerenciador de Ambiente");
        javafx.scene.control.TabPane tabs = new javafx.scene.control.TabPane();
        tabs.getStyleClass().add("jdk-tabs");
        tabs.setTabClosingPolicy(javafx.scene.control.TabPane.TabClosingPolicy.UNAVAILABLE);

        StackPane jdkStack = new StackPane(content, jdkLoadingOverlay);
        VBox.setVgrow(content, Priority.ALWAYS);
        javafx.scene.control.Tab jdkTab = new javafx.scene.control.Tab("Java (JDK)", jdkStack);
        jdkTab.setClosable(false);

        javafx.scene.control.Tab mavenTab = new javafx.scene.control.Tab("Maven", buildToolEnvTab(modal, "maven", "Maven", "MAVEN_HOME", "Gerencie instalações do Maven e o MAVEN_HOME do Windows / Noturno / projeto."));
        mavenTab.setClosable(false);
        javafx.scene.control.Tab gfTab = new javafx.scene.control.Tab("GlassFish", buildToolEnvTab(modal, "glassfish", "GlassFish", "GLASSFISH_HOME", "Gerencie instalações do GlassFish e o GLASSFISH_HOME do Windows / Noturno / projeto."));
        gfTab.setClosable(false);
        tabs.getTabs().addAll(jdkTab, mavenTab, gfTab);

        VBox main = new VBox(0, titleBar, tabs);
        main.getStyleClass().add("side-panel");
        VBox.setVgrow(tabs, Priority.ALWAYS);
        StackPane root = new StackPane(main);
        root.getStyleClass().add("modal-shell");

        Scene scene = new Scene(root, 980, 700);
        try { java.net.URL css = getClass().getResource("/style.css"); if (css != null) scene.getStylesheets().add(css.toExternalForm()); } catch (Exception ignored) {}
        modal.setScene(scene);
        modal.show();
        load.run();
    }

    private Node buildToolEnvTab(final Stage modal, final String tool, final String label, final String envName, final String hint) {
        final Label title = new Label(label);
        title.getStyleClass().add("jdk-title");
        final Label sub = new Label(hint);
        sub.getStyleClass().add("muted");
        sub.setWrapText(true);
        VBox headText = new VBox(2, title, sub);

        final Button refreshBtn = new Button("Detectar");
        refreshBtn.getStyleClass().add("ghost-btn");
        final Button clearProjectBtn = new Button("Limpar do projeto");
        clearProjectBtn.getStyleClass().add("ghost-btn");
        HBox headActions = new HBox(8, clearProjectBtn, refreshBtn);
        headActions.setAlignment(Pos.CENTER_RIGHT);
        Region headSpacer = new Region(); HBox.setHgrow(headSpacer, Priority.ALWAYS);
        HBox header = new HBox(12, headText, headSpacer, headActions);
        header.setAlignment(Pos.TOP_LEFT);

        final Label winValue = new Label("...");
        final Label noturnoValue = new Label("...");
        final Label projectValue = new Label("...");
        final Label verValue = new Label("...");

        GridPane summary = new GridPane();
        summary.setHgap(10); summary.setVgap(6); summary.getStyleClass().add("jdk-summary");
        addJdkSummaryRow(summary, 0, envName + " (Windows):", winValue);
        addJdkSummaryRow(summary, 1, label + " na Noturno:", noturnoValue);
        addJdkSummaryRow(summary, 2, label + " do projeto:", projectValue);
        addJdkSummaryRow(summary, 3, "Versão ativa:", verValue);

        final VBox list = new VBox(8);
        list.getStyleClass().add("jdk-list");
        final Label listCount = new Label("");
        listCount.getStyleClass().add("doc-count");
        final ProgressIndicator spinner = new ProgressIndicator(); spinner.setMaxSize(34,34); spinner.setPrefSize(34,34);
        final Label loadingText = new Label("Carregando..."); loadingText.getStyleClass().add("jdk-loading-text"); loadingText.setStyle("-fx-text-fill: #f1f3f6; -fx-font-size: 12px; -fx-font-weight: 600;");
        VBox loadingCard = new VBox(10, spinner, loadingText); loadingCard.setAlignment(Pos.CENTER); loadingCard.getStyleClass().add("jdk-loading-card"); loadingCard.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        loadingCard.setStyle("-fx-background-color: #15171a; -fx-border-color: #2a2d32; -fx-border-radius: 10; -fx-background-radius: 10; -fx-padding: 22 30 22 30;");
        final StackPane overlay = new StackPane(loadingCard); overlay.setAlignment(Pos.CENTER); overlay.getStyleClass().add("jdk-loading-overlay"); overlay.setVisible(false); overlay.setManaged(false); overlay.setPickOnBounds(true);
        overlay.setStyle("-fx-background-color: rgba(0,0,0,0.45);");

        ScrollPane scroll = new ScrollPane(list); scroll.setFitToWidth(true); scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER); scroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED); scroll.getStyleClass().add("jdk-scroll");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        Label listTitle = new Label("Instalações detectadas"); listTitle.getStyleClass().add("section-label");
        Region sp = new Region(); HBox.setHgrow(sp, Priority.ALWAYS);
        HBox listHeader = new HBox(8, listTitle, sp, listCount); listHeader.setAlignment(Pos.CENTER_LEFT);

        final Label details = new Label("Selecione uma instalação para ver detalhes."); details.getStyleClass().add("muted"); details.setWrapText(true);

        final String[] lastJson = new String[1];
        final Runnable[] loadRef = new Runnable[1];
        loadRef[0] = new Runnable() { @Override public void run() {
            loadingText.setText("Carregando...");
            overlay.setVisible(true); overlay.setManaged(true);
            runAsync(null, new Task<String>() { @Override protected String call() throws Exception {
                String wr = getCurrentWorkspaceRootCached();
                String q = (wr == null || wr.trim().isEmpty()) ? "" : ("?workspaceRoot=" + urlEnc(wr));
                return httpGet(apiBase() + "/tools/" + urlEnc(tool) + "/status" + q, true);
            }}, json -> {
                lastJson[0] = json;
                renderToolStatus(modal, tool, label, envName, list, listCount, winValue, noturnoValue, projectValue, verValue, details, json, loadRef[0]);
                overlay.setVisible(false); overlay.setManaged(false);
            }, err -> {
                overlay.setVisible(false); overlay.setManaged(false);
                list.getChildren().clear();
                Label errLbl = new Label("Falha ao carregar: " + err.getMessage()); errLbl.getStyleClass().add("muted"); errLbl.setWrapText(true); list.getChildren().add(errLbl);
                details.setText("Falha: " + err.getMessage());
            });
        }};
        final Runnable load = loadRef[0];
        refreshBtn.setOnAction(e -> load.run());
        clearProjectBtn.setOnAction(e -> {
            String wr = getCurrentWorkspaceRootCached();
            if (wr == null || wr.trim().isEmpty()) { status("Abra um projeto antes de limpar o " + label + " do projeto."); return; }
            runAsync("Limpando " + label + " do projeto...", new Task<String>() { @Override protected String call() throws Exception {
                return httpSend(apiBase() + "/tools/" + urlEnc(tool) + "/select-project", "POST", "{\"workspaceRoot\":" + jsonQuote(wr) + ",\"path\":\"\"}", true);
            }}, r -> { status(label + " do projeto limpo."); load.run(); }, err -> showError(modal, label, err.getMessage()));
        });

        // ---- install section ----
        Label installTitle = new Label("Instalar " + label);
        installTitle.getStyleClass().add("section-label");
        final ComboBox<String> versionBox = new ComboBox<String>();
        versionBox.setPrefWidth(220);
        versionBox.setMaxWidth(Double.MAX_VALUE);
        versionBox.getStyleClass().add("jdk-input");

        final String[] targetDirValue = new String[]{""};
        final Label targetDirLabel = new Label("Pasta padrão (automática)");
        targetDirLabel.getStyleClass().add("muted");
        targetDirLabel.setWrapText(true);
        targetDirLabel.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(targetDirLabel, Priority.ALWAYS);
        final Button pickDirBtn = new Button("Pasta de instalação...");
        pickDirBtn.getStyleClass().addAll("ghost-btn", "small-btn");
        pickDirBtn.setMinWidth(150);
        final Button clearDirBtn = new Button("Limpar");
        clearDirBtn.getStyleClass().addAll("ghost-btn", "small-btn");
        clearDirBtn.setVisible(false); clearDirBtn.setManaged(false);
        pickDirBtn.setOnAction(e -> {
            javafx.stage.DirectoryChooser dc = new javafx.stage.DirectoryChooser();
            dc.setTitle("Escolher pasta de instalação (opcional)");
            if (targetDirValue[0] != null && !targetDirValue[0].trim().isEmpty()) {
                try { java.io.File cur = new java.io.File(targetDirValue[0]); if (cur.isDirectory()) dc.setInitialDirectory(cur); } catch (Exception ignored) {}
            }
            java.io.File chosen = dc.showDialog(modal);
            if (chosen != null) {
                targetDirValue[0] = chosen.getAbsolutePath();
                targetDirLabel.setText(targetDirValue[0]);
                targetDirLabel.setStyle("-fx-text-fill: #e6e8eb;");
                clearDirBtn.setVisible(true); clearDirBtn.setManaged(true);
            }
        });
        clearDirBtn.setOnAction(e -> {
            targetDirValue[0] = "";
            targetDirLabel.setText("Pasta padrão (automática)");
            targetDirLabel.setStyle("");
            clearDirBtn.setVisible(false); clearDirBtn.setManaged(false);
        });

        final Button installBtn = new Button("Instalar");
        installBtn.getStyleClass().add("primary-cta");
        installBtn.setMinWidth(110);
        final ProgressBar progress = new ProgressBar(0);
        progress.setMaxWidth(Double.MAX_VALUE);
        progress.getStyleClass().add("jdk-progress");
        progress.setVisible(false); progress.setManaged(false);
        final Label installLog = new Label("");
        installLog.getStyleClass().add("jdk-log");
        installLog.setWrapText(true);
        installLog.setVisible(false); installLog.setManaged(false);

        final java.util.List<String[]> catalogItems = new java.util.ArrayList<String[]>();
        final Runnable loadCatalog = new Runnable() { @Override public void run() {
            runAsync(null, new Task<String>() { @Override protected String call() throws Exception {
                return httpGet(apiBase() + "/tools/" + urlEnc(tool) + "/catalog", true);
            }}, json -> {
                catalogItems.clear(); versionBox.getItems().clear();
                java.util.List<String> objs = extractJsonObjects(json, "root");
                if (objs.isEmpty()) {
                    String arr = json == null ? "" : json.trim();
                    if (arr.startsWith("[")) objs = extractJsonObjects("{\"root\":" + arr + "}", "root");
                }
                if (objs.isEmpty() && json != null && json.contains("\"version\"")) {
                    String s = json.trim();
                    if (s.startsWith("[")) s = s.substring(1);
                    if (s.endsWith("]")) s = s.substring(0, s.length()-1);
                    String[] parts = s.split("\\\\},\\\\s*\\\\{");
                    for (String p : parts) { String o = p; if (!o.startsWith("{")) o = "{" + o; if (!o.endsWith("}")) o = o + "}"; objs.add(o); }
                }
                for (String o : objs) {
                    String ver = nz(extractJsonString(o, "version"), "");
                    String name = nz(extractJsonString(o, "name"), ver);
                    if (!ver.isEmpty()) { catalogItems.add(new String[]{ver,name}); versionBox.getItems().add(name + "  (" + ver + ")"); }
                }
                if (!versionBox.getItems().isEmpty()) versionBox.getSelectionModel().select(0);
            }, err -> { installLog.setText("Falha ao carregar catálogo: " + err.getMessage()); installLog.setVisible(true); installLog.setManaged(true); });
        }};
        loadCatalog.run();

        installBtn.setOnAction(e -> {
            int idx = versionBox.getSelectionModel().getSelectedIndex();
            if (idx < 0 || idx >= catalogItems.size()) { status("Selecione uma versão."); return; }
            final String ver = catalogItems.get(idx)[0];
            final String dir = targetDirValue[0] == null ? "" : targetDirValue[0].trim();
            installBtn.setDisable(true); progress.setVisible(true); progress.setManaged(true); progress.setProgress(-1);
            installLog.setVisible(true); installLog.setManaged(true);
            installLog.setText("Iniciando instalação de " + label + " " + ver + "...");
            runAsync(null, new Task<String>() { @Override protected String call() throws Exception {
                String body = "{\"version\":" + jsonQuote(ver) + ",\"targetDir\":" + jsonQuote(dir) + "}";
                return httpSend(apiBase() + "/tools/" + urlEnc(tool) + "/install", "POST", body, true);
            }}, resp -> {
                final String jobId = extractJsonString(resp, "jobId");
                if (jobId == null || jobId.trim().isEmpty()) { installBtn.setDisable(false); progress.setVisible(false); progress.setManaged(false); installLog.setText("Falha ao iniciar instalação."); return; }
                installLog.setText("Instalação iniciada (" + ver + ")...");
                final Timeline[] tl = new Timeline[1];
                tl[0] = new Timeline(new KeyFrame(Duration.millis(1200), ev -> {
                    runAsync(null, new Task<String>() { @Override protected String call() throws Exception {
                        return httpGet(apiBase() + "/tools/" + urlEnc(tool) + "/install-status?jobId=" + urlEnc(jobId), true);
                    }}, st -> {
                        String stStatus = nz(extractJsonString(st, "status"), "");
                        String stMsg = nz(extractJsonString(st, "message"), "");
                        int pct = extractJsonInt(st, "percent");
                        double p = Math.max(0, Math.min(100, pct)) / 100.0;
                        progress.setProgress(p > 0 ? p : -1);
                        installLog.setText((stMsg.isEmpty() ? stStatus : stMsg) + (pct > 0 ? " (" + pct + "%)" : ""));
                        if ("DONE".equalsIgnoreCase(stStatus)) {
                            if (tl[0] != null) tl[0].stop();
                            installBtn.setDisable(false); progress.setProgress(1);
                            installLog.setText("Concluído: " + nz(extractJsonString(st, "installedPath"), ""));
                            status(label + " " + ver + " instalado.");
                            load.run();
                        } else if ("ERROR".equalsIgnoreCase(stStatus)) {
                            if (tl[0] != null) tl[0].stop();
                            installBtn.setDisable(false); progress.setVisible(false); progress.setManaged(false);
                            installLog.setText("Erro: " + stMsg);
                            showError(modal, "Instalação " + label, stMsg + "\n\n" + nz(extractJsonString(st, "log"), ""));
                        }
                    }, err2 -> { /* keep polling */ });
                }));
                tl[0].setCycleCount(Timeline.INDEFINITE);
                tl[0].play();
            }, err -> { installBtn.setDisable(false); progress.setVisible(false); progress.setManaged(false); installLog.setText("Erro: " + err.getMessage()); showError(modal, "Instalação " + label, err.getMessage()); });
        });

        HBox installRow = new HBox(8, versionBox, pickDirBtn, clearDirBtn, installBtn);
        installRow.setAlignment(Pos.CENTER_LEFT);
        HBox dirRow = new HBox(8, new Label("Destino:"), targetDirLabel);
        dirRow.setAlignment(Pos.CENTER_LEFT);
        ((Label) dirRow.getChildren().get(0)).getStyleClass().add("muted");
        VBox installCard = new VBox(8, installTitle, installRow, dirRow, progress, installLog);
        installCard.getStyleClass().add("jdk-install-card");

        VBox content = new VBox(12, header, new Separator(), summary, details, new Separator(), listHeader, scroll, new Separator(), installCard);
        content.setPadding(new Insets(16)); content.getStyleClass().add("jdk-content");
        VBox.setVgrow(scroll, Priority.ALWAYS);
        StackPane stack = new StackPane(content, overlay);
        VBox.setVgrow(stack, Priority.ALWAYS);

        // initial load when tab is first shown
        Platform.runLater(load);
        return stack;
    }
    private void renderToolStatus(final Stage owner, final String tool, final String label, final String envName,
                                  final VBox list, final Label listCount,
                                  final Label winValue, final Label noturnoValue, final Label projectValue, final Label verValue,
                                  final Label details, String json, final Runnable reload) {
        list.getChildren().clear();
        if (json == null || json.trim().isEmpty()) { listCount.setText("0"); return; }
        winValue.setText(nz(extractJsonString(json, "windowsHome"), "(não definido)"));
        noturnoValue.setText(nz(extractJsonString(json, "noturnoHome"), "(usar padrão/global)"));
        projectValue.setText(nz(extractJsonString(json, "projectHome"), "(usar Noturno/global)"));
        String v = extractJsonString(json, "versionLine"); String exe = extractJsonString(json, "activeExe");
        verValue.setText(!nz(v,"").isEmpty() ? v : (!nz(exe,"").isEmpty() ? exe : "(não encontrado)"));
        // Exibe avisos (env nao definido, exe nao encontrado) na area de detalhes.
        java.util.List<String> warns = extractJsonStringArray(json, "warnings");
        if (warns != null && !warns.isEmpty()) {
            StringBuilder wb = new StringBuilder("Avisos:");
            for (String w : warns) if (w != null && !w.trim().isEmpty()) wb.append("\n- ").append(w.trim());
            details.setText(wb.toString());
        } else {
            details.setText("Selecione uma instalação para ver detalhes.");
        }

        java.util.List<String> objs = extractJsonObjects(json, "installations");
        Collections.sort(objs, new Comparator<String>() {
            public int compare(String a, String b) {
                int sa = a.contains("\"activeWindows\":true") ? 0 : 1; int sb = b.contains("\"activeWindows\":true") ? 0 : 1;
                if (sa != sb) return sa - sb;
                sa = a.contains("\"activeNoturno\":true") ? 0 : 1; sb = b.contains("\"activeNoturno\":true") ? 0 : 1;
                if (sa != sb) return sa - sb;
                sa = a.contains("\"activeProject\":true") ? 0 : 1; sb = b.contains("\"activeProject\":true") ? 0 : 1;
                return sa - sb;
            }
        });
        listCount.setText(objs.size() + (objs.size() == 1 ? " instalação" : " instalações"));
        if (objs.isEmpty()) {
            Label empty = new Label("Nenhuma instalação detectada. Clique em Detectar ou verifique se está no PATH/" + envName + "."); empty.getStyleClass().add("muted"); empty.setWrapText(true); list.getChildren().add(empty);
        }
        for (String obj : objs) {
            final String path = extractJsonString(obj, "path");
            final String name = nz(extractJsonString(obj, "name"), path);
            final String version = nz(extractJsonString(obj, "version"), "?");
            final String exep = nz(extractJsonString(obj, "exe"), "");
            final String source = nz(extractJsonString(obj, "source"), "");
            final boolean activeWin = obj.contains("\"activeWindows\":true");
            final boolean activeNot = obj.contains("\"activeNoturno\":true");
            final boolean activeProj = obj.contains("\"activeProject\":true");

            Label nameLbl = new Label(name); nameLbl.getStyleClass().add("jdk-card-title");
            Label verLbl = new Label(version); verLbl.getStyleClass().add("jdk-version-pill");
            verLbl.setVisible(!version.isEmpty() && !"?".equals(version)); verLbl.setManaged(verLbl.isVisible());
            HBox badges = new HBox(6); badges.setAlignment(Pos.CENTER_RIGHT);
            if (activeWin) badges.getChildren().add(jdkBadge("Windows", "jdk-badge-windows"));
            if (activeNot) badges.getChildren().add(jdkBadge("Noturno", "jdk-badge-noturno"));
            if (activeProj) badges.getChildren().add(jdkBadge("Projeto", "jdk-badge-project"));
            Region topSp = new Region(); HBox.setHgrow(topSp, Priority.ALWAYS);
            HBox top = new HBox(8, nameLbl, verLbl, topSp, badges); top.setAlignment(Pos.CENTER_LEFT);
            Label pathLbl = new Label(path); pathLbl.getStyleClass().add("jdk-card-path"); pathLbl.setTooltip(new Tooltip(path));
            Label meta = new Label((!exep.isEmpty() ? exep : "") + (!source.isEmpty() ? (exep.isEmpty()?"":"  •  ") + "fonte: " + source : ""));
            meta.getStyleClass().add("jdk-card-meta"); meta.setWrapText(true);

            HBox actions = buildCommonEnvActions(owner, "/tools/" + tool, label, path, activeProj, activeNot, reload);

            VBox card = new VBox(6, top, pathLbl, meta, actions); card.getStyleClass().add("jdk-card"); if (activeProj || activeNot) card.getStyleClass().add("jdk-card-active");
            card.setOnMouseClicked(ev -> details.setText(name + "\n" + path + (!exep.isEmpty()?"\nExecutável: "+exep:"") + (!version.isEmpty()?"\nVersão: "+version:"")));
            list.getChildren().add(card);
        }
    }
    private void addJdkSummaryRow(GridPane grid, int row, String label, Label value) {
        Label l = new Label(label);
        l.getStyleClass().add("jdk-summary-label");
        value.getStyleClass().add("jdk-summary-value");
        value.setWrapText(true);
        value.setMaxWidth(Double.MAX_VALUE);
        GridPane.setHgrow(value, Priority.ALWAYS);
        grid.add(l, 0, row);
        grid.add(value, 1, row);
    }

    private void renderJdkStatus(final Stage owner, final VBox list, final Label listCount,
                                 final Label winValue, final Label noturnoValue, final Label projectValue,
                                 final Label details, String json) {
        list.getChildren().clear();
        String javaHome = nz(extractJsonString(json, "windowsJavaHome"));
        String noturnoHome = nz(extractJsonString(json, "noturnoJdkPath"));
        String projectHome = nz(extractJsonString(json, "projectJdkPath"));
        String javaVer = nz(extractJsonString(json, "javaVersionLine"));
        String javacVer = nz(extractJsonString(json, "javacVersionLine"));
        String javaExe = nz(extractJsonString(json, "activeJavaExe"));
        String javacExe = nz(extractJsonString(json, "activeJavacExe"));
        String projectJavaVersion = nz(extractJsonString(json, "projectJavaVersion"));

        winValue.setText(javaHome.isEmpty() ? "não definido" : javaHome);
        noturnoValue.setText(noturnoHome.isEmpty() ? "herda o sistema" : noturnoHome);
        projectValue.setText(projectHome.isEmpty() ? "usa o JDK da Noturno" : projectHome);
        StringBuilder d = new StringBuilder();
        if (!projectJavaVersion.isEmpty()) d.append("Projeto exige Java ").append(projectJavaVersion).append("\n");
        d.append("java: ").append(javaVer.isEmpty() ? "(não encontrado)" : javaVer)
         .append("    javac: ").append(javacVer.isEmpty() ? "(não encontrado)" : javacVer);
        if (!javaExe.isEmpty() || !javacExe.isEmpty()) {
            d.append("\n").append(javaExe.isEmpty() ? "" : ("java: " + javaExe));
            if (!javacExe.isEmpty()) d.append(javaExe.isEmpty() ? "" : "    ").append("javac: ").append(javacExe);
        }
        java.util.List<String> warns = extractJsonStringArray(json, "warnings");
        if (warns != null && !warns.isEmpty()) {
            for (String w : warns) { if (w != null && !w.trim().isEmpty()) d.append("\nAviso: ").append(w.trim()); }
        }
        details.setText(d.toString());
        List<String> objs = extractJsonObjects(json, "installations");
        List<String> visible = new ArrayList<String>();
        for (String o : objs) {
            boolean hasJavacItem = "true".equals(String.valueOf(extractJsonString(o, "hasJavac"))) || o.contains("\"hasJavac\":true");
            if (hasJavacItem) visible.add(o);
        }
        Collections.sort(visible, new Comparator<String>() {
            public int compare(String a, String b) {
                int sa = a.contains("\"activeWindows\":true") ? 0 : 1; int sb = b.contains("\"activeWindows\":true") ? 0 : 1;
                if (sa != sb) return sa - sb;
                sa = a.contains("\"activeNoturno\":true") ? 0 : 1; sb = b.contains("\"activeNoturno\":true") ? 0 : 1;
                if (sa != sb) return sa - sb;
                sa = a.contains("\"activeProject\":true") ? 0 : 1; sb = b.contains("\"activeProject\":true") ? 0 : 1;
                return sa - sb;
            }
        });
        if (listCount != null) {
            listCount.setText(visible.size() + (visible.size() == 1 ? " JDK" : " JDKs"));
        }
        if (visible.isEmpty()) {
            Label empty = new Label("Nenhum JDK (com javac) encontrado. Instale uma versao ou clique em Detectar.");
            empty.getStyleClass().add("muted");
            empty.setWrapText(true);
            VBox box = new VBox(empty);
            box.getStyleClass().add("jdk-empty");
            list.getChildren().add(box);
            return;
        }
        // Banner inteligente: se o projeto exige uma versao e o JDK ativo nao corresponde,
        // destaca o JDK recomendado e oferece acao rapida.
        if (!projectJavaVersion.isEmpty()) {
            String recPath = null; String recName = null;
            boolean activeMatches = false;
            for (String o : visible) {
                boolean rec = o.contains("\"recommended\":true");
                boolean ap = o.contains("\"activeProject\":true");
                if (rec) { recPath = nz(extractJsonString(o, "path")); recName = nz(extractJsonString(o, "name")); }
                if (ap && rec) activeMatches = true;
            }
            if (recPath != null && !activeMatches) {
                final String fp = recPath;
                Label recText = new Label("Este projeto exige Java " + projectJavaVersion + ". Recomendado: " + (recName.isEmpty() ? recPath : recName));
                recText.getStyleClass().add("jdk-recommend-text");
                recText.setWrapText(true);
                Button useRec = new Button("Usar recomendado no projeto");
                useRec.getStyleClass().add("primary-cta");
                useRec.setOnAction(e -> {
                    final String wr = getCurrentWorkspaceRootCached();
                    if (wr == null || wr.trim().isEmpty()) { showError(owner, "JDK", "Abra uma pasta de projeto antes."); return; }
                    runAsync("Aplicando JDK recomendado...", new Task<String>() {
                        @Override protected String call() throws Exception {
                            return httpSend(apiBase() + "/jdk/select-project", "POST", "{\"workspaceRoot\":" + jsonQuote(wr) + ",\"path\":" + jsonQuote(fp) + "}", true);
                        }
                    }, r -> { status("JDK do projeto atualizado"); openJdkManagerRefresh(owner, list, listCount, winValue, noturnoValue, projectValue, details); },
                       err -> showError(owner, "JDK", err.getMessage()));
                });
                HBox banner = new HBox(12, recText, useRec);
                banner.setAlignment(Pos.CENTER_LEFT);
                banner.getStyleClass().add("jdk-recommend-banner");
                list.getChildren().add(banner);
            }
        }
        for (String o : visible) {
            final String path = nz(extractJsonString(o, "path"));
            final String name = nz(extractJsonString(o, "name"));
            final String version = nz(extractJsonString(o, "version"));
            final String vendor = nz(extractJsonString(o, "vendor"));
            final String arch = nz(extractJsonString(o, "arch"));
            final boolean hasJavac = "true".equals(String.valueOf(extractJsonString(o, "hasJavac"))) || o.contains("\"hasJavac\":true");
            final boolean activeWin = o.contains("\"activeWindows\":true");
            final boolean activeNoturno = o.contains("\"activeNoturno\":true");
            final boolean activeProject = o.contains("\"activeProject\":true");
            final boolean recommended = o.contains("\"recommended\":true");

            Label t = new Label(name.isEmpty() ? "JDK" : name);
            t.getStyleClass().add("jdk-card-title");
            Label ver = new Label(version.isEmpty() ? "" : version);
            ver.getStyleClass().add("jdk-version-pill");
            ver.setVisible(!version.isEmpty()); ver.setManaged(!version.isEmpty());

            HBox badges = new HBox(6);
            badges.setAlignment(Pos.CENTER_RIGHT);
            if (recommended) badges.getChildren().add(jdkBadge("Recomendado", "jdk-badge-recommended"));
            if (activeProject) badges.getChildren().add(jdkBadge("Projeto", "jdk-badge-project"));
            if (activeNoturno) badges.getChildren().add(jdkBadge("Noturno", "jdk-badge-noturno"));
            if (activeWin) badges.getChildren().add(jdkBadge("Windows", "jdk-badge-windows"));

            Region spacer = new Region(); HBox.setHgrow(spacer, Priority.ALWAYS);
            HBox top = new HBox(8, t, ver, spacer, badges);
            top.setAlignment(Pos.CENTER_LEFT);

            Label meta = new Label((vendor.isEmpty() ? "JDK" : vendor) + "  •  " + (arch.isEmpty() ? "?" : arch) + "  •  " + (hasJavac ? "javac" : "sem javac"));
            meta.getStyleClass().add("jdk-card-meta");
            Label p = new Label(path);
            p.getStyleClass().add("jdk-card-path");
            p.setWrapText(true);

            final Runnable jdkReload = new Runnable() {
                @Override public void run() { openJdkManagerRefresh(owner, list, listCount, winValue, noturnoValue, projectValue, details); }
            };
            HBox actions = buildCommonEnvActions(owner, "/jdk", "JDK", path, activeProject, activeNoturno, jdkReload);

            Button toolchains = new Button("Toolchains");
            toolchains.getStyleClass().addAll("ghost-btn", "small-btn");
            toolchains.setOnAction(e -> {
                runAsync(null, new Task<String>() {
                    @Override protected String call() throws Exception {
                        return httpSend(apiBase() + "/jdk/toolchains-snippet", "POST", "{\"path\":" + jsonQuote(path) + ",\"version\":" + jsonQuote(version) + "}", true);
                    }
                }, r -> {
                    String sn = nz(extractJsonString(r, "snippet"));
                    copyToClipboard(sn);
                    showInfo("Snippet Maven Toolchains (copiado):\n\n" + sn);
                }, err -> showError(owner, "Toolchains", err.getMessage()));
            });

            Button remove = new Button("Remover");
            remove.getStyleClass().addAll("ghost-btn", "small-btn");
            remove.setOnAction(e -> {
                Alert a = new Alert(Alert.AlertType.CONFIRMATION,
                        "Remover este JDK do gerenciamento da Noturno?\n\n" + path + "\n\n'Excluir arquivos' só é permitido para pastas gerenciadas pela Noturno. O JAVA_HOME do Windows não será alterado automaticamente.",
                        new ButtonType("Remover cadastro", ButtonBar.ButtonData.OK_DONE),
                        new ButtonType("Excluir arquivos", ButtonBar.ButtonData.APPLY),
                        ButtonType.CANCEL);
                a.initOwner(owner);
                a.setHeaderText("Remover JDK");
                Optional<ButtonType> rr = a.showAndWait();
                if (!rr.isPresent() || rr.get() == ButtonType.CANCEL) return;
                final boolean deleteFiles = rr.get().getButtonData() == ButtonBar.ButtonData.APPLY;
                if (deleteFiles) {
                    Alert b = new Alert(Alert.AlertType.CONFIRMATION, "Confirma EXCLUIR os arquivos em disco?\n\n" + path, ButtonType.OK, ButtonType.CANCEL);
                    b.initOwner(owner);
                    b.setHeaderText("Confirmar exclusão");
                    Optional<ButtonType> r2 = b.showAndWait();
                    if (!r2.isPresent() || r2.get() != ButtonType.OK) return;
                }
                runAsync("Removendo JDK...", new Task<String>() {
                    @Override protected String call() throws Exception {
                        return httpSend(apiBase() + "/jdk/remove", "POST", "{\"path\":" + jsonQuote(path) + ",\"deleteFiles\":" + (deleteFiles ? "true" : "false") + ",\"confirm\":true}", true);
                    }
                }, res -> { status("JDK removido"); jdkReload.run(); }, err -> showError(owner, "Remover JDK", err.getMessage()));
            });

            // insere toolchains e remove apos o botao "Verificar" (penultimo) e antes de "Pasta"
            actions.getChildren().add(actions.getChildren().size() - 1, toolchains);
            actions.getChildren().add(remove);

            VBox card = new VBox(6, top, meta, p, actions);
            card.getStyleClass().add("jdk-card");
            if (activeProject || activeNoturno) card.getStyleClass().add("jdk-card-active");
            list.getChildren().add(card);
        }
    }

    private static Label jdkBadge(String text, String style) {
        Label l = new Label(text);
        l.getStyleClass().addAll("jdk-badge", style);
        return l;
    }

    /**
     * Constroi os botoes de acao comuns a um card de JDK ou ferramenta (Maven/GlassFish).
     * Elimina a duplicacao entre renderJdkStatus e renderToolStatus.
     * @param base prefixo do endpoint: "/jdk" ou "/tools/maven"
     * @param label nome amigavel ("JDK", "Maven", "GlassFish")
     * @param path caminho da instalacao
     * @param activeProject se ja e a escolha do projeto
     * @param activeNoturno se ja e a escolha da Noturno
     * @param reload acionado apos uma acao bem-sucedida
     */
    private HBox buildCommonEnvActions(final Stage owner, final String base, final String label,
                                       final String path, final boolean activeProject, final boolean activeNoturno,
                                       final Runnable reload) {
        final Button useProject = new Button(activeProject ? "Ativo no projeto" : "Usar no projeto");
        useProject.getStyleClass().addAll("ghost-btn", "small-btn");
        useProject.setDisable(activeProject);
        useProject.setOnAction(e -> {
            final String wr = getCurrentWorkspaceRootCached();
            if (wr == null || wr.trim().isEmpty()) { showError(owner, label, "Abra uma pasta de projeto antes."); return; }
            runAsync("Definindo " + label + " do projeto...", new Task<String>() {
                @Override protected String call() throws Exception {
                    return httpSend(apiBase() + base + "/select-project", "POST",
                            "{\"workspaceRoot\":" + jsonQuote(wr) + ",\"path\":" + jsonQuote(path) + "}", true);
                }
            }, r -> { status(label + " do projeto atualizado"); reload.run(); },
               err -> showError(owner, label, err.getMessage()));
        });

        final Button useNoturno = new Button(activeNoturno ? "Ativo na Noturno" : "Usar na Noturno");
        useNoturno.getStyleClass().addAll("ghost-btn", "small-btn");
        useNoturno.setDisable(activeNoturno);
        useNoturno.setOnAction(e -> runAsync("Definindo " + label + " da Noturno...", new Task<String>() {
            @Override protected String call() throws Exception {
                return httpSend(apiBase() + base + "/select", "POST", "{\"path\":" + jsonQuote(path) + "}", true);
            }
        }, r -> { status(label + " da Noturno atualizado"); reload.run(); },
           err -> showError(owner, label, err.getMessage())));

        final Button applyWin = new Button("Windows (Usuário)");
        applyWin.getStyleClass().addAll("ghost-btn", "small-btn");
        applyWin.setTooltip(new Tooltip("Define " + label + " no usuário (sem admin)"));
        applyWin.setOnAction(e -> {
            Alert a = new Alert(Alert.AlertType.CONFIRMATION,
                    "Atualizar variáveis do USUÁRIO no Windows para:\n" + path + "\n\nBackup em ~/.noturno/backups. Continuar?",
                    ButtonType.OK, ButtonType.CANCEL);
            a.initOwner(owner); a.setHeaderText("Aplicar " + label + " no Windows (Usuário)?");
            Optional<ButtonType> r = a.showAndWait();
            if (!r.isPresent() || r.get() != ButtonType.OK) return;
            runAsync("Aplicando no Windows...", new Task<String>() {
                @Override protected String call() throws Exception {
                    return httpSend(apiBase() + base + "/apply-windows", "POST",
                            "{\"path\":" + jsonQuote(path) + ",\"confirm\":true,\"scope\":\"user\"}", true);
                }
            }, res -> {
                String err = extractJsonString(res, "error");
                if (err != null && !err.isEmpty() && !"null".equals(err)) { showError(owner, label, err); return; }
                showInfo("Variáveis do USUÁRIO atualizadas.\n\nAbra um novo terminal para ver a mudança.");
                reload.run();
            }, err -> showError(owner, label, err.getMessage()));
        });

        final Button applyWinSystem = new Button("Windows (Sistema)");
        applyWinSystem.getStyleClass().addAll("ghost-btn", "small-btn");
        applyWinSystem.setTooltip(new Tooltip("Define " + label + " no Sistema (pode exigir Administrador)"));
        applyWinSystem.setOnAction(e -> {
            Alert a = new Alert(Alert.AlertType.CONFIRMATION,
                    "Atualizar variáveis do SISTEMA no Windows para:\n" + path + "\n\nPode exigir Administrador. Continuar?",
                    ButtonType.OK, ButtonType.CANCEL);
            a.initOwner(owner); a.setHeaderText("Aplicar " + label + " no Windows (Sistema)?");
            Optional<ButtonType> r = a.showAndWait();
            if (!r.isPresent() || r.get() != ButtonType.OK) return;
            runAsync("Aplicando no Sistema...", new Task<String>() {
                @Override protected String call() throws Exception {
                    return httpSend(apiBase() + base + "/apply-windows", "POST",
                            "{\"path\":" + jsonQuote(path) + ",\"confirm\":true,\"scope\":\"machine\"}", true);
                }
            }, res -> {
                String err = extractJsonString(res, "error");
                String machineErr = extractJsonString(res, "machineError");
                if (err != null && !err.isEmpty() && !"null".equals(err)) { showError(owner, label, err); return; }
                if (machineErr != null && !machineErr.isEmpty() && !"null".equals(machineErr)) {
                    showError(owner, label, "Falha ao aplicar no Sistema: " + machineErr + "\n\nDica: execute o Noturno como Administrador."); return;
                }
                showInfo("Variáveis do SISTEMA atualizadas.\n\nAbra um novo terminal para ver a mudança.");
                reload.run();
            }, err -> showError(owner, label, err.getMessage()));
        });

        final Button verify = new Button("Verificar");
        verify.getStyleClass().addAll("ghost-btn", "small-btn");
        verify.setOnAction(e -> runAsync("Verificando " + label + "...", new Task<String>() {
            @Override protected String call() throws Exception {
                return httpSend(apiBase() + base + "/verify", "POST", "{\"path\":" + jsonQuote(path) + "}", true);
            }
        }, r -> {
            String jv = nz(extractJsonString(r, "java"));
            String cv = nz(extractJsonString(r, "javac"));
            String tv = nz(extractJsonString(r, "version"));
            StringBuilder sb = new StringBuilder("Verificação\n\n").append(path).append("\n\n");
            if (!jv.isEmpty()) sb.append("java: ").append(jv).append("\n");
            if (!cv.isEmpty()) sb.append("javac: ").append(cv).append("\n");
            if (!tv.isEmpty()) sb.append("versão: ").append(tv).append("\n");
            if (jv.isEmpty() && cv.isEmpty() && tv.isEmpty()) sb.append("(sem saída)");
            showInfo(sb.toString().trim());
        }, err -> showError(owner, "Verificação " + label, err.getMessage())));

        final Button open = new Button("Pasta");
        open.getStyleClass().addAll("ghost-btn", "small-btn");
        open.setOnAction(e -> { try { if (java.awt.Desktop.isDesktopSupported()) java.awt.Desktop.getDesktop().open(new File(path)); } catch (Exception ex) { showError(owner, "Abrir pasta", ex.getMessage()); } });

        Region sp = new Region(); HBox.setHgrow(sp, Priority.ALWAYS);
        HBox box = new HBox(6, useProject, useNoturno, applyWin, applyWinSystem, sp, verify, open);
        box.setAlignment(Pos.CENTER_LEFT);
        box.getStyleClass().add("jdk-card-actions");
        return box;
    }

    private static String shortenPath(String path) {
        if (path == null) return "";
        String p = path.trim();
        if (p.length() <= 42) return p;
        return "..." + p.substring(p.length() - 41);
    }
    private void openJdkManagerRefresh(final Stage owner, final VBox list, final Label listCount,
                                       final Label winValue, final Label noturnoValue, final Label projectValue,
                                       final Label details) {
        final Node ov = owner.getScene() != null ? owner.getScene().lookup("#jdk-loading-overlay") : null;
        final Node lt = owner.getScene() != null ? owner.getScene().lookup("#jdk-loading-text") : null;
        if (lt instanceof Label) Platform.runLater(() -> ((Label) lt).setText("Atualizando..."));
        if (ov != null) { ov.setVisible(true); ov.setManaged(true); }
        runAsync(null, new Task<String>() {
            @Override protected String call() throws Exception {
                String wr = getCurrentWorkspaceRootCached();
                String q = (wr == null || wr.trim().isEmpty()) ? "" : ("?workspaceRoot=" + urlEnc(wr));
                return httpGet(apiBase() + "/jdk/status" + q, true);
            }
        }, json -> {
            lastJdkStatusJson = json;
            renderJdkStatus(owner, list, listCount, winValue, noturnoValue, projectValue, details, json);
            if (ov != null) { ov.setVisible(false); ov.setManaged(false); }
        }, err -> {
            if (ov != null) { ov.setVisible(false); ov.setManaged(false); }
            status("Falha ao atualizar JDKs: " + err.getMessage());
        });
    }

    // ---------------- Documentacao (repositorios GitHub de docs) ----------------

    private static final class DocRepoUi {
        String id = "";
        String title = "";
        String name = "";
        String url = "";
        String language = "";
        String category = "";
        String icon = "";
        String topics = "";
        String version = "";
        String storageKey = "";
        String lastSync = "";
        String status = "";
        String message = "";
        int fileCount = 0;
    }

    private static final List<String> DOC_CATEGORIES = java.util.Arrays.asList(
            "linguagem", "framework", "ferramenta", "servidor",
            "arquitetura", "seguranca", "cli", "referencia", "geral");

    private void openDocsManager() {
        final Stage modal = new Stage();
        modal.initOwner(primaryStage());
        modal.initModality(Modality.NONE);
        styleModalStage(modal, "Gerenciar documentações");
        modal.setMinWidth(680);
        modal.setMinHeight(520);

        final Label count = new Label();
        count.getStyleClass().add("doc-count");

        Label hint = new Label("Cole a URL de um repositório GitHub com arquivos .md e clique em Importar. "
                + "As fontes já importadas aparecem abaixo, com opções de editar, atualizar e excluir.");
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);

        final TextField urlField = new TextField();
        urlField.setPromptText("https://github.com/usuario/documentacao-java-8");
        urlField.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(urlField, Priority.ALWAYS);
        final Button importBtn = new Button("Importar");
        importBtn.getStyleClass().add("primary-cta");
        importBtn.setTooltip(new Tooltip("Baixar e indexar esta documentação"));
        final Button syncAllBtn = new Button("Sincronizar tudo");
        syncAllBtn.getStyleClass().add("ghost-btn");
        syncAllBtn.setTooltip(new Tooltip("Baixar novamente todas as fontes importadas"));
        HBox importBar = new HBox(8, urlField, importBtn, syncAllBtn);
        importBar.setAlignment(Pos.CENTER_LEFT);
        importBar.getStyleClass().add("doc-url-line");

        final VBox cards = new VBox(10);
        cards.getStyleClass().add("doc-cards");
        cards.setMaxWidth(Double.MAX_VALUE);
        syncAllBtn.setOnAction(e -> syncAllDocs(modal, cards, count));
        final ScrollPane scroll = new ScrollPane(cards);
        scroll.getStyleClass().add("doc-scroll");
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        scroll.setPrefHeight(380);
        scroll.setMinHeight(160);
        VBox.setVgrow(scroll, Priority.ALWAYS);

        Label importedTitle = new Label("Fontes importadas");
        importedTitle.getStyleClass().add("doc-section-title");

        final Runnable doImport = () -> {
            final String url = urlField.getText() == null ? "" : urlField.getText().trim();
            if (url.isEmpty()) {
                status("Informe a URL do repositório GitHub");
                urlField.requestFocus();
                return;
            }
            importBtn.setDisable(true);
            runAsync("Importando documentação...", new Task<String>() {
                @Override protected String call() throws Exception {
                    return httpSend(apiBase() + "/docs/repos", "POST",
                            "{\"url\":" + jsonQuote(url) + "}", true);
                }
            }, result -> {
                importBtn.setDisable(false);
                String e = extractJsonString(result, "error");
                if (e != null && !e.isEmpty() && !"null".equals(e)) {
                    showError(modal, "Importação", e);
                    return;
                }
                urlField.clear();
                status("Documentação importada: " + url);
                loadDocs(modal, cards, count);
            }, err -> {
                importBtn.setDisable(false);
                showError(modal, "Importação", err.getMessage());
            });
        };
        importBtn.setOnAction(e -> doImport.run());
        urlField.setOnAction(e -> doImport.run());

        HBox importedHeader = new HBox(10, importedTitle, count);
        importedHeader.setAlignment(Pos.CENTER_LEFT);
        VBox content = new VBox(10,
                hint,
                new Separator(),
                importBar,
                new Separator(),
                importedHeader, scroll);
        content.setPadding(new Insets(16));
        VBox.setVgrow(scroll, Priority.ALWAYS);
        HBox titleBar = buildModalTitleBar(modal, "Gerenciar documenta\u00e7\u00f5es");
        VBox card = new VBox(0, titleBar, content);
        card.getStyleClass().addAll("side-panel", "modal-card");
        VBox.setVgrow(content, Priority.ALWAYS);
        StackPane root = new StackPane(card);
        root.getStyleClass().add("modal-shell");

        loadDocs(modal, cards, count);

        Scene scene = new Scene(root, 780, 660);
        try {
            java.net.URL css = getClass().getResource("/style.css");
            if (css != null) scene.getStylesheets().add(css.toExternalForm());
        } catch (Exception ignored) { }
        modal.setScene(scene);
        modal.show();
    }

    private void renderDocCards(final Stage modal, final VBox cards, final Label count,
                                List<DocRepoUi> repos) {
        if (repos == null) repos = new ArrayList<DocRepoUi>();
        cards.setUserData(repos);
        cards.getChildren().clear();
        for (DocRepoUi repo : repos) {
            cards.getChildren().add(buildDocCard(modal, cards, count, repo));
        }
        int n = repos.size();
        count.setText(n + (n == 1 ? " fonte" : " fontes"));
    }

    private Node buildDocCard(final Stage modal, final VBox cards, final Label count, final DocRepoUi item) {
        Node icon = DocIconCatalog.badge(item.icon, docRepoName(item), 26);
        Label nome = new Label(docRepoName(item));
        nome.getStyleClass().add("doc-card-name");
        Label lang = new Label(docCategoryLabel(item));
        lang.getStyleClass().add("doc-pill");
        boolean temCat = !lang.getText().isEmpty();
        lang.setVisible(temCat);
        lang.setManaged(temCat);
        Label dot = new Label("●");
        dot.getStyleClass().add("doc-status-dot");
        dot.getStyleClass().add(docStatusDotStyle(item.status));
        Label selo = new Label(docStatusLabel(item.status));
        selo.getStyleClass().add("doc-badge");
        selo.getStyleClass().add(docStatusStyle(item.status));
        Region tituloEspaco = new Region();
        HBox.setHgrow(tituloEspaco, Priority.ALWAYS);
        HBox titulo = new HBox(8, icon, nome, lang, tituloEspaco, dot, selo);
        titulo.setAlignment(Pos.CENTER_LEFT);

        Label url = new Label(nz(item.url));
        url.getStyleClass().add("doc-card-url");
        url.setWrapText(true);

        StringBuilder metaTxt = new StringBuilder();
        String topics = nz(item.topics).trim();
        if (!topics.isEmpty()) metaTxt.append("Escopo: ").append(topics);
        if (!nz(item.version).trim().isEmpty()) {
            if (metaTxt.length() > 0) metaTxt.append("   •   ");
            metaTxt.append("Versão ").append(item.version.trim());
        }
        if (metaTxt.length() > 0) metaTxt.append("\n");
        metaTxt.append("Última sincronização: ").append(docWhen(item.lastSync))
                .append("   •   ").append(item.fileCount).append(" arquivo(s)");
        Label meta = new Label(metaTxt.toString());
        meta.getStyleClass().add("doc-card-meta");

        boolean mostrarMsg = item.message != null && !item.message.isEmpty()
                && !"ok".equalsIgnoreCase(item.status);
        Label msg = new Label(mostrarMsg ? item.message : "");
        msg.getStyleClass().add("doc-card-msg");
        msg.setWrapText(true);
        msg.setVisible(mostrarMsg);
        msg.setManaged(mostrarMsg);

        Button edit = new Button("Editar");
        edit.getStyleClass().addAll("ghost-btn", "small-btn");
        edit.setTooltip(new Tooltip("Editar nome, categoria, ícone, tópicos e versão"));
        edit.setOnAction(e -> openDocEditModal(modal, item, cards, count));
        Button upd = new Button("Atualizar");
        upd.getStyleClass().addAll("ghost-btn", "small-btn");
        upd.setTooltip(new Tooltip("Baixar novamente esta documentação"));
        upd.setOnAction(e -> {
            if (item.id != null && !item.id.isEmpty()) syncDoc(modal, cards, count, item.id);
        });
        Button del = new Button("Excluir");
        del.getStyleClass().addAll("ghost-btn", "small-btn", "doc-del-btn");
        del.setTooltip(new Tooltip("Remover esta documentação e os arquivos baixados"));
        del.setOnAction(e -> deleteDoc(modal, cards, count, item));
        Region rodapeEspaco = new Region();
        HBox.setHgrow(rodapeEspaco, Priority.ALWAYS);
        HBox rodape = new HBox(8, rodapeEspaco, edit, upd, del);
        rodape.setAlignment(Pos.CENTER_RIGHT);

        VBox info = new VBox(5, titulo, url, meta, msg, rodape);
        info.setMaxWidth(Double.MAX_VALUE);
        VBox card = new VBox(info);
        card.getStyleClass().add("doc-card");
        card.setMaxWidth(Double.MAX_VALUE);
        return card;
    }

    /** Modal de edição dos metadados de uma fonte já importada (URL permanece fixa). */
    private void openDocEditModal(final Stage parent, final DocRepoUi repo,
                                  final VBox cards, final Label count) {
        if (repo == null || repo.id == null || repo.id.isEmpty()) return;
        final Stage modal = new Stage();
        modal.initOwner(parent);
        modal.initModality(Modality.NONE);
        styleModalStage(modal, "Editar documentação");
        modal.setMinWidth(520);

        Label url = new Label(nz(repo.url));
        url.getStyleClass().add("doc-card-url");
        url.setWrapText(true);

        final TextField titleField = new TextField(nz(repo.title));
        titleField.setPromptText("Nome da fonte");
        final ComboBox<String> category = new ComboBox<String>();
        category.getItems().setAll(DOC_CATEGORIES);
        category.setEditable(true);
        category.setValue(nz(repo.category).isEmpty() ? "linguagem" : nz(repo.category));
        final TextField topicsField = new TextField(nz(repo.topics));
        topicsField.setPromptText("Tópicos/escopo (ex.: java, maven, hibernate)");
        final TextField versionField = new TextField(nz(repo.version));
        versionField.setPromptText("Versão");
        final TextField langField = new TextField(nz(repo.language));
        langField.setPromptText("Linguagem/escopo primário");
        final ComboBox<String> iconField = new ComboBox<String>();
        iconField.setEditable(true);
        iconField.getItems().add("(automático)");
        java.util.List<String> iconKeys = new java.util.ArrayList<String>(DocIconCatalog.keys());
        Collections.sort(iconKeys);
        iconField.getItems().addAll(iconKeys);
        String curIcon = DocIconCatalog.normalize(repo.icon);
        iconField.setValue(curIcon.isEmpty() ? "(automático)" : curIcon);
        final StackPane iconPreview = new StackPane();
        iconPreview.setPrefSize(26, 26);
        iconPreview.setMinSize(26, 26);
        final java.util.List<Node> previewChildren = new ArrayList<Node>();
        Runnable refreshPreview = new Runnable() {
            @Override public void run() {
                String v = null;
                if (iconField.getEditor() != null) v = iconField.getEditor().getText();
                if (v == null) v = iconField.getValue();
                if (v == null || v.trim().isEmpty() || "(automático)".equals(v.trim())) v = "";
                previewChildren.clear();
                previewChildren.add(DocIconCatalog.badge(v, docRepoName(repo), 26));
                iconPreview.getChildren().setAll(previewChildren);
            }
        };
        refreshPreview.run();
        iconField.valueProperty().addListener((obs, o, n) -> refreshPreview.run());
        if (iconField.getEditor() != null) {
            iconField.getEditor().textProperty().addListener((obs, o, n) -> refreshPreview.run());
        }
        Label iconLabel = new Label("Ícone");
        iconLabel.getStyleClass().add("muted");
        iconLabel.setPrefWidth(96);
        HBox.setHgrow(iconField, Priority.ALWAYS);
        iconField.setMaxWidth(Double.MAX_VALUE);
        HBox iconRow = new HBox(8, iconLabel, iconField, iconPreview);
        iconRow.setAlignment(Pos.CENTER_LEFT);

        VBox form = new VBox(8,
                formRow("Nome", titleField),
                formRow("Categoria", category),
                formRow("Tópicos", topicsField),
                formRow("Linguagem", langField),
                formRow("Versão", versionField),
                iconRow);
        Button cancel = new Button("Cancelar");
        cancel.getStyleClass().add("ghost-btn");
        cancel.setOnAction(e -> modal.close());
        final Button save = new Button("Salvar");
        save.getStyleClass().add("primary-cta");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox actions = new HBox(8, spacer, cancel, save);
        actions.setAlignment(Pos.CENTER_RIGHT);

        HBox titleBar = buildModalTitleBar(modal, "Editar: " + docRepoName(repo));
        VBox content = new VBox(12, url, new Separator(), form, actions);
        content.setPadding(new Insets(16));
        VBox card = new VBox(0, titleBar, content);
        card.getStyleClass().addAll("side-panel", "modal-card");
        StackPane root = new StackPane(card);
        root.getStyleClass().add("modal-shell");

        save.setOnAction(e -> {
            @SuppressWarnings("unchecked")
            List<DocRepoUi> current = cards.getUserData() instanceof List
                    ? (List<DocRepoUi>) cards.getUserData() : new ArrayList<DocRepoUi>();
            List<DocRepoUi> updated = new ArrayList<DocRepoUi>();
            for (DocRepoUi r : current) {
                DocRepoUi copy = new DocRepoUi();
                copy.id = r.id;
                copy.title = r.title;
                copy.name = r.name;
                copy.url = r.url;
                copy.language = r.language;
                copy.category = r.category;
                copy.icon = r.icon;
                copy.topics = r.topics;
                copy.version = r.version;
                copy.storageKey = r.storageKey;
                copy.lastSync = r.lastSync;
                copy.status = r.status;
                copy.message = r.message;
                copy.fileCount = r.fileCount;
                if (repo.id.equals(r.id)) {
                    copy.title = titleField.getText() == null ? "" : titleField.getText().trim();
                    copy.name = copy.title;
                    copy.category = category.getEditor() != null
                            ? category.getEditor().getText().trim()
                            : (category.getValue() == null ? "" : category.getValue().trim());
                    copy.topics = topicsField.getText() == null ? "" : topicsField.getText().trim();
                    copy.language = langField.getText() == null ? "" : langField.getText().trim();
                    copy.version = versionField.getText() == null ? "" : versionField.getText().trim();
                    String iconText = iconField.getEditor() != null
                            ? iconField.getEditor().getText()
                            : (iconField.getValue() == null ? "" : iconField.getValue());
                    iconText = iconText == null ? "" : iconText.trim();
                    copy.icon = "(automático)".equals(iconText) ? "" : DocIconCatalog.normalize(iconText);
                }
                updated.add(copy);
            }
            save.setDisable(true);
            runAsync("Salvando alterações...", new Task<String>() {
                @Override protected String call() throws Exception {
                    return httpSend(apiBase() + "/docs/repos/save", "POST",
                            docSourcesJson(updated), true);
                }
            }, result -> {
                save.setDisable(false);
                modal.close();
                status("Documentação atualizada");
                loadDocs(parent, cards, count);
            }, err -> {
                save.setDisable(false);
                showError(modal, "Edição", err.getMessage());
            });
        });

        Scene scene = new Scene(root, 540, 420);
        try {
            java.net.URL css = getClass().getResource("/style.css");
            if (css != null) scene.getStylesheets().add(css.toExternalForm());
        } catch (Exception ignored) { }
        modal.setScene(scene);
        modal.show();
    }

    private static HBox formRow(String label, Region field) {
        Label l = new Label(label);
        l.getStyleClass().add("muted");
        l.setPrefWidth(96);
        HBox.setHgrow(field, Priority.ALWAYS);
        field.setMaxWidth(Double.MAX_VALUE);
        HBox row = new HBox(8, l, field);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    private void loadDocs(final Stage owner, final VBox cards, final Label count) {
        runAsync(null, new Task<String>() {
            @Override protected String call() throws Exception {
                return httpGet(apiBase() + "/docs/repos", true);
            }
        }, result -> renderDocCards(owner, cards, count, parseDocRepos(result)),
           err -> status("Falha ao carregar documentações: " + err.getMessage()));
    }

    private void syncDoc(final Stage owner, final VBox cards, final Label count, final String id) {
        final String body = (id == null || id.isEmpty()) ? "{}" : "{\"id\":" + jsonQuote(id) + "}";
        runAsync("Sincronizando documentação...", new Task<String>() {
            @Override protected String call() throws Exception {
                return httpSend(apiBase() + "/docs/sync", "POST", body, true);
            }
        }, result -> {
            String e = extractJsonString(result, "error");
            if (e != null && !e.isEmpty() && !"null".equals(e)) status("Sincronização: " + e);
            else status("Documentação sincronizada");
            loadDocs(owner, cards, count);
        }, err -> showError(owner, "Sincronização", err.getMessage()));
    }

    /** Sincroniza todas as fontes importadas (POST /docs/sync sem id). */
    private void syncAllDocs(final Stage owner, final VBox cards, final Label count) {
        runAsync("Sincronizando tudo...", new Task<String>() {
            @Override protected String call() throws Exception {
                return httpSend(apiBase() + "/docs/sync", "POST", "{}", true);
            }
        }, result -> {
            String e = extractJsonString(result, "error");
            if (e != null && !e.isEmpty() && !"null".equals(e)) status("Sincronização: " + e);
            else status("Documentação sincronizada");
            loadDocs(owner, cards, count);
        }, err -> showError(owner, "Sincronização", err.getMessage()));
    }

    private void deleteDoc(final Stage owner, final VBox cards, final Label count, final DocRepoUi repo) {
        if (repo == null || repo.id == null || repo.id.isEmpty()) return;
        String nome = docRepoName(repo);
        ButtonType btExcluir = new ButtonType("Excluir", ButtonBar.ButtonData.OK_DONE);
        ButtonType btCancelar = new ButtonType("Cancelar", ButtonBar.ButtonData.CANCEL_CLOSE);
        Alert a = new Alert(Alert.AlertType.CONFIRMATION,
                "Remover \"" + nome + "\" e apagar os arquivos baixados localmente?\n\n"
                        + "A documentação deixará de aparecer no Tooltip, Autocomplete e nas respostas da IA.",
                btExcluir, btCancelar);
        a.initOwner(owner);
        a.setTitle("Excluir documentação");
        a.setHeaderText("Excluir " + nome + "?");
        Optional<ButtonType> r = a.showAndWait();
        if (!r.isPresent() || r.get() != btExcluir) return;
        final String id = repo.id;
        runAsync("Removendo documentação...", new Task<String>() {
            @Override protected String call() throws Exception {
                return httpSend(apiBase() + "/docs/repos?id=" + urlEnc(id) + "&files=true", "DELETE", "", true);
            }
        }, result -> {
            String e = extractJsonString(result, "error");
            if (e != null && !e.isEmpty() && !"null".equals(e)) {
                showError(owner, "Remoção", e);
                return;
            }
            status("Documentação removida: " + nome);
            loadDocs(owner, cards, count);
        }, err -> showError(owner, "Remoção", err.getMessage()));
    }
    private static String docSourcesJson(List<DocRepoUi> fontes) {
        StringBuilder json = new StringBuilder("{\"repos\":[");
        if (fontes != null) {
            for (int i = 0; i < fontes.size(); i++) {
                if (i > 0) json.append(",");
                DocRepoUi r = fontes.get(i);
                json.append("{\"url\":").append(jsonQuote(r.url))
                        .append(",\"title\":").append(jsonQuote(nz(r.title)))
                        .append(",\"name\":").append(jsonQuote(nz(r.name)))
                        .append(",\"language\":").append(jsonQuote(nz(r.language)))
                        .append(",\"category\":").append(jsonQuote(nz(r.category)))
                        .append(",\"icon\":").append(jsonQuote(nz(r.icon)))
                        .append(",\"topics\":").append(jsonQuote(nz(r.topics)))
                        .append(",\"version\":").append(jsonQuote(nz(r.version)))
                        .append(",\"storageKey\":").append(jsonQuote(nz(r.storageKey)))
                        .append("}");
            }
        }
        json.append("]}");
        return json.toString();
    }

    private static String docRepoName(DocRepoUi o) {
        if (o.title != null && !o.title.isEmpty()) return o.title;
        if (o.name != null && !o.name.isEmpty()) return o.name;
        if (o.language != null && !o.language.isEmpty()) return o.language;
        return (o.id == null || o.id.isEmpty()) ? "documenta\u00e7\u00e3o" : o.id;
    }

    private static String docCategoryLabel(DocRepoUi o) {
        String cat = o.category == null ? "" : o.category.trim();
        if (cat.isEmpty()) cat = o.language == null ? "" : o.language.trim();
        if (cat.isEmpty()) return "";
        if ("linguagem".equalsIgnoreCase(cat)) return "linguagem";
        return cat.replace('_', ' ');
    }

    private static String docStatusLabel(String status) {
        String s = status == null ? "" : status.toLowerCase(Locale.ROOT);
        if ("ok".equals(s)) return "sincronizado";
        if ("error".equals(s)) return "erro";
        if ("syncing".equals(s)) return "sincronizando";
        return "pendente";
    }

    private static String docStatusStyle(String status) {
        String s = status == null ? "" : status.toLowerCase(Locale.ROOT);
        if ("ok".equals(s)) return "doc-badge-ok";
        if ("error".equals(s)) return "doc-badge-error";
        if ("syncing".equals(s)) return "doc-badge-warn";
        return "doc-badge-idle";
    }

    private static String docStatusDotStyle(String status) {
        String s = status == null ? "" : status.toLowerCase(Locale.ROOT);
        if ("ok".equals(s)) return "doc-status-dot-ok";
        if ("error".equals(s)) return "doc-status-dot-error";
        if ("syncing".equals(s)) return "doc-status-dot-warn";
        return "doc-status-dot-idle";
    }

    /** "2026-12-21T21:26:58.155-04:00" -> "2026-12-21 21:26". */
    private static String docWhen(String iso) {
        if (iso == null || iso.isEmpty()) return "nunca";
        String t = iso.replace('T', ' ');
        return t.length() > 16 ? t.substring(0, 16) : t;
    }

    private static List<DocRepoUi> parseDocRepos(String json) {
        List<DocRepoUi> out = new ArrayList<DocRepoUi>();
        if (json == null) return out;
        Pattern obj = Pattern.compile("\\{([^{}]*)\\}", Pattern.DOTALL);
        Matcher m = obj.matcher(json);
        while (m.find()) {
            String o = "{" + m.group(1) + "}";
            String url = extractJsonString(o, "url");
            if (url == null || url.isEmpty()) continue;
            DocRepoUi r = new DocRepoUi();
            r.id = nz(extractJsonString(o, "id"));
            r.title = nz(extractJsonString(o, "title"));
            r.name = nz(extractJsonString(o, "name"));
            if (r.title.isEmpty()) r.title = r.name;
            r.url = url;
            r.language = nz(extractJsonString(o, "language"));
            r.category = nz(extractJsonString(o, "category"));
            r.icon = nz(extractJsonString(o, "icon"));
            List<String> topicList = extractJsonStringArray(o, "topics");
            StringBuilder topics = new StringBuilder();
            if (topicList != null) {
                for (String t : topicList) {
                    if (topics.length() > 0) topics.append(", ");
                    topics.append(t);
                }
            }
            r.topics = topics.toString();
            r.version = nz(extractJsonString(o, "version"));
            r.storageKey = nz(extractJsonString(o, "storageKey"));
            r.lastSync = nz(extractJsonString(o, "lastSync"));
            r.status = nz(extractJsonString(o, "status"));
            r.message = nz(extractJsonString(o, "message"));
            try { r.fileCount = Integer.parseInt(nz(extractJsonString(o, "fileCount"))); } catch (Exception ignored) { }
            out.add(r);
        }
        return out;
    }

    private static String nz(String s) { return (s == null || "null".equals(s)) ? "" : s; }
    private static String nz(String s, String fallback) { String v = nz(s); return v.isEmpty() ? (fallback == null ? "" : fallback) : v; }

    private Node buildEditorShell() {
        editorTabs = new TabPane();
        editorTabs.getStyleClass().add("editor-tabs");
        editorTabs.setTabClosingPolicy(TabPane.TabClosingPolicy.ALL_TABS);

        openHomeTab();

        VBox editorArea = new VBox(editorTabs);
        VBox.setVgrow(editorTabs, Priority.ALWAYS);
        editorArea.getStyleClass().add("editor-shell");

        bottomDock = buildBottomDock();
        return editorArea;
    }

    private void openHomeTab() {
        for (Tab t : editorTabs.getTabs()) {
            if ("Início".equals(t.getText())) { editorTabs.getSelectionModel().select(t); return; }
        }
        Tab tab = new Tab("Início", buildHomeView());
        tab.setClosable(true);
        editorTabs.getTabs().add(tab);
        editorTabs.getSelectionModel().select(tab);
    }

    private void showAiPanel() {
        if (mainSplit == null) return;
        if (aiPanel == null) aiPanel = buildAiPanel();
        if (!mainSplit.getItems().contains(aiPanel)) {
            mainSplit.getItems().add(aiPanel);
            mainSplit.setDividerPositions(lastExplorerDividerPos, lastChatDividerPos);
            SplitPane.setResizableWithParent(aiPanel, Boolean.FALSE);
        }
    }

    private VBox buildAiPanel() {
        chatModelLabel = new Label("Modelo: " + safeModelName());
        chatModelLabel.getStyleClass().add("ai-model");
        Region chatHeaderSpacer = new Region();
        HBox.setHgrow(chatHeaderSpacer, Priority.ALWAYS);
        Button copyConversation = chatActionIcon(
                "M16 1H4c-1.1 0-2 .9-2 2v14h2V3h12V1zm3 4H8c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h11c1.1 0 2-.9 2-2V7c0-1.1-.9-2-2-2zm0 16H8V7h11v14z",
                "Copiar toda a conversa",
                e -> copyFullConversation());
        Button selectConversation = chatActionIcon(
                "M4 3h9v2H6v7H4V3zm7 5h9v2h-9V8zm0 4h9v2h-9v-2zm-7 5h16v2H4v-2z",
                "Selecionar e copiar trechos da conversa",
                e -> showChatTranscriptModal());
        Button reviewChanges = chatActionIcon(
                "M9 16.2 4.8 12l-1.4 1.4L9 19 21 7l-1.4-1.4z",
                "Revisar alteracoes pendentes da IA",
                e -> loadPendingProposals());
        Button historyBtn = chatActionIcon(
                "M13 3a9 9 0 0 0-9 9H1l3.9 3.9L9 12H6a7 7 0 1 1 7 7c-1.9 0-3.6-.8-4.9-2l-1.4 1.4A9 9 0 1 0 13 3zm-1 5v5l4.3 2.5.7-1.2-3.5-2V8h-1.5z",
                "Historico de conversas",
                e -> openHistoryModal());
        Button changeHistoryBtn = chatActionIcon(
                "M3 5h18v2H3V5zm0 6h18v2H3v-2zm0 6h12v2H3v-2zm15 0 4 4-4 4v-3h-4v-2h4v-3z",
                "Histórico de alterações da IA",
                e -> openChangeHistoryModal());
        HBox headerRow = new HBox(6, chatModelLabel, chatHeaderSpacer, historyBtn,
                changeHistoryBtn, reviewChanges, copyConversation, selectConversation);
        headerRow.setAlignment(Pos.CENTER_LEFT);

        requireApprovalToggle = new CheckBox("Exigir aprovação da IA");
        requireApprovalToggle.getStyleClass().add("muted");
        requireApprovalToggle.setSelected(false);
        requireApprovalToggle.setTooltip(new Tooltip("Quando ligada, alterações de arquivos feitas pela IA viram propostas para você aprovar."));
        requireApprovalToggle.selectedProperty().addListener((obs, wasSelected, selected) -> {
            if (suppressApprovalToggleEvent) return;
            updateChangeApprovalConfig(Boolean.TRUE.equals(selected), Boolean.TRUE.equals(wasSelected));
        });
        HBox approvalRow = new HBox(requireApprovalToggle);
        approvalRow.setAlignment(Pos.CENTER_LEFT);
        approvalRow.setPadding(new Insets(4, 0, 0, 0));

        VBox header = new VBox(2, headerRow, approvalRow);
        header.getStyleClass().add("ai-header");

        chatMessages = new VBox(8);
        chatMessages.getStyleClass().add("chat-messages");
        chatMessages.setPadding(new Insets(2, 4, 4, 4));

        chatScroll = new ScrollPane(chatMessages);
        chatScroll.setFitToWidth(true);
        chatScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        chatScroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        chatScroll.getStyleClass().add("chat-scroll");
        renderConversationHistory();

        // botao flutuante "voltar ao fim"
        Button toBottom = new Button("\u2193");
        toBottom.getStyleClass().add("scroll-bottom-btn");
        toBottom.setTooltip(new Tooltip("Ir para o fim da conversa"));
        toBottom.setVisible(false);
        toBottom.setOnAction(e -> scrollChatToBottom());
        StackPane chatStack = new StackPane(chatScroll, toBottom);
        StackPane.setAlignment(toBottom, Pos.BOTTOM_CENTER);
        StackPane.setMargin(toBottom, new Insets(0, 0, 10, 0));
        chatScroll.vvalueProperty().addListener((obs, o, n) -> toBottom.setVisible(n != null && n.doubleValue() < 0.98));
        VBox.setVgrow(chatStack, Priority.ALWAYS);

        promptArea = new TextArea();
        promptArea.setPromptText("Pergunte sobre seu codigo...");
        promptArea.setPrefRowCount(4);
        promptArea.setMinHeight(96);
        promptArea.setPrefHeight(110);
        promptArea.setMaxHeight(160);
        promptArea.setWrapText(true);
        promptArea.getStyleClass().add("prompt-input");
        promptArea.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                if (e.isShiftDown()) {
                    int caret = promptArea.getCaretPosition();
                    promptArea.insertText(caret, "\n");
                } else {
                    sendChat();
                }
                e.consume();
            }
        });

        sendButton = new Button();
        sendButton.getStyleClass().add("send-btn");
        sendButton.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        sendButton.setGraphic(sendIcon(false));
        sendButton.setTooltip(new Tooltip("Enviar (Enter). Nova linha: Shift+Enter"));
        sendButton.setDefaultButton(false);
        sendButton.setOnAction(e -> sendChat());
        sendButton.setDisable(true);

        promptArea.textProperty().addListener((obs, o, n) -> {
            boolean has = n != null && !n.trim().isEmpty();
            // mant\u00e9m habilitado (cancelar) durante envio
            if (chatTask != null && chatTask.isRunning()) return;
            sendButton.setDisable(!has);
        });

        ctxActiveLabel = new Label("\u25CE Sem projeto");
        ctxActiveLabel.getStyleClass().add("ctx-active");
        Region promptSpacer = new Region();
        HBox.setHgrow(promptSpacer, Priority.ALWAYS);
        modeSelector = new ComboBox<String>();
        modeSelector.getItems().addAll("Chat", "Agent", "Arquiteto");
        modeSelector.setValue("Agent");
        modeSelector.getStyleClass().add("mode-select");
        modeSelector.setTooltip(new Tooltip("Chat: só conversa. Agent: executa a tarefa com ferramentas. "
                + "Arquiteto: apenas analisa e planeja, sem alterar arquivos."));

        HBox promptBottom = new HBox(6, ctxActiveLabel, modeSelector, promptSpacer, sendButton);
        promptBottom.setAlignment(Pos.CENTER_LEFT);

        // acoes rapidas acima do input (o cartao "arquivo em contexto" agora fica no Explorador).
        // FlowPane (e nao HBox) para que os chips quebrem linha em vez de serem achatados/espremidos.
        FlowPane quick = new FlowPane(6, 6,
                quickChip("Explicar", "Explique detalhadamente o c\u00f3digo em contexto, descrevendo finalidade, funcionamento e depend\u00eancias."),
                quickChip("Corrigir", "Analise o c\u00f3digo em contexto, identifique poss\u00edveis erros e apresente uma corre\u00e7\u00e3o justificada."),
                quickChip("Refatorar", "Analise o c\u00f3digo em contexto e proponha uma refatora\u00e7\u00e3o que melhore legibilidade, organiza\u00e7\u00e3o e manuten\u00e7\u00e3o, preservando o comportamento."),
                quickChip("Testes", "Analise o c\u00f3digo em contexto e sugira testes unit\u00e1rios para validar seus principais comportamentos."),
                quickChip("Documentar", "Crie documenta\u00e7\u00e3o t\u00e9cnica para o c\u00f3digo em contexto, explicando responsabilidades, par\u00e2metros e retornos.")
        );
        quick.setAlignment(Pos.CENTER_LEFT);
        quick.setMinWidth(0);
        quick.setPrefWrapLength(2000);
        quick.setMinHeight(Region.USE_PREF_SIZE);
        VBox.setVgrow(quick, Priority.NEVER);

        VBox promptBox = new VBox(5, quick, promptArea, promptBottom);
        promptBox.setMinHeight(Region.USE_PREF_SIZE);
        VBox.setVgrow(promptArea, Priority.NEVER);

        VBox body = new VBox(6, chatStack, promptBox);
        body.setPadding(new Insets(4, 8, 5, 8));
        VBox.setVgrow(chatStack, Priority.ALWAYS);

        VBox panel = new VBox(header, body);
        VBox.setVgrow(body, Priority.ALWAYS);
        panel.getStyleClass().add("ai-panel");
        panel.setPrefWidth(560);
        panel.setMinWidth(340);
        return panel;
    }

    private TabPane buildBottomDock() {
        TabPane bottom = new TabPane();
        bottom.getStyleClass().add("bottom-dock");
        bottom.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);

        terminalArea = new TextArea();
        terminalArea.setEditable(false);
        terminalArea.setWrapText(false);
        terminalArea.getStyleClass().add("terminal-area");
        terminalInput = new TextField();
        terminalInput.setPromptText("Comando do shell... (↑↓ histórico, Tab completa, ? pergunta à IA)");
        terminalInput.setOnAction(e -> runTerminalCommand());
        installTerminalInputHandlers();

        Button runBtn = new Button("Enviar");
        runBtn.getStyleClass().add("primary-cta");
        runBtn.setOnAction(e -> runTerminalCommand());
        Button clearTerm = new Button("Limpar");
        clearTerm.getStyleClass().add("ghost-btn");
        clearTerm.setOnAction(e -> terminalArea.clear());
        Button restartTerm = new Button("Reiniciar");
        restartTerm.getStyleClass().add("ghost-btn");
        restartTerm.setOnAction(e -> restartTerminalShell());
        Button stopTerm = new Button("Parar (Ctrl+C)");
        stopTerm.getStyleClass().add("ghost-btn");
        stopTerm.setOnAction(e -> interruptTerminal());
        ComboBox<String> quick = new ComboBox<String>();
        quick.getItems().addAll(terminalQuickActions);
        quick.setPromptText("Ações rápidas");
        quick.getStyleClass().add("terminal-quick-actions");
        quick.setOnAction(e -> {
            String v = quick.getValue();
            if (v == null || v.trim().isEmpty()) return;
            terminalInput.setText(v);
            terminalInput.requestFocus();
            terminalInput.positionCaret(terminalInput.getText().length());
        });

        Label promptMark = new Label("\u203a");
        promptMark.getStyleClass().add("prompt-mark");

        Label hint = new Label("Dica: \u2191\u2193 hist\u00f3rico \u00b7 Tab completa \u00b7 ? pergunta \u00e0 IA \u00b7 Ctrl+I assistente");
        hint.getStyleClass().add("muted");

        HBox termToolbar = new HBox(8, quick, clearTerm, restartTerm, stopTerm);
        termToolbar.setAlignment(Pos.CENTER_LEFT);
        termToolbar.getStyleClass().add("terminal-toolbar");

        HBox termRow = new HBox(8, promptMark, terminalInput, runBtn);
        HBox.setHgrow(terminalInput, Priority.ALWAYS);
        termRow.setAlignment(Pos.CENTER_LEFT);
        termRow.getStyleClass().add("terminal-input-row");

        VBox bottomBar = new VBox(6, termToolbar, termRow, hint);
        bottomBar.setPadding(new Insets(8, 10, 10, 10));
        bottomBar.getStyleClass().add("terminal-bottom-bar");

        VBox termBox = new VBox(0, terminalArea, bottomBar);
        VBox.setVgrow(terminalArea, Priority.ALWAYS);

        // Chat lateral de IA do terminal
        Label aiKicker = new Label("ASSISTENTE");
        aiKicker.getStyleClass().add("panel-kicker");
        Label aiTitle = new Label("IA do Terminal");
        aiTitle.getStyleClass().add("panel-title");
        Label aiSub = new Label("Pergunte, gere comandos ou pe\u00e7a para explicar erros. Usa o contexto do terminal.");
        aiSub.getStyleClass().add("panel-sub");
        aiSub.setWrapText(true);
        terminalDocsLabel = new Label("Contexto: detectando... \u00b7 Docs Noturno: consultadas na pergunta");
        terminalDocsLabel.getStyleClass().add("muted");
        terminalDocsLabel.setWrapText(true);
        VBox aiTitleBox = new VBox(2, aiKicker, aiTitle, aiSub, terminalDocsLabel);
        HBox aiHeader = new HBox(aiTitleBox);
        aiHeader.setAlignment(Pos.CENTER_LEFT);
        aiHeader.getStyleClass().add("panel-header");
        aiHeader.setPadding(new Insets(10, 12, 8, 12));

        termChatMessages = new VBox(8);
        termChatMessages.getStyleClass().add("chat-messages");
        termChatMessages.setPadding(new Insets(8, 8, 8, 8));
        termChatScroll = new ScrollPane(termChatMessages);
        termChatScroll.setFitToWidth(true);
        termChatScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        termChatScroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        termChatScroll.getStyleClass().add("chat-scroll");
        VBox.setVgrow(termChatScroll, Priority.ALWAYS);
        addTermChatMessage("assistant", "Posso sugerir comandos, explicar erros e ajudar com o shell do projeto. Use o bot\u00e3o \"Explicar erro\" ou pergunte aqui.");

        termChatInput = new TextArea();
        termChatInput.setPromptText("Pergunte \u00e0 IA sobre o terminal... (Enter envia, Shift+Enter nova linha)");
        termChatInput.setWrapText(true);
        termChatInput.setPrefRowCount(2);
        termChatInput.getStyleClass().add("chat-input");
        termChatInput.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ENTER && !e.isShiftDown()) {
                e.consume();
                sendTermChat();
            }
        });

        Button sendTermAi = new Button("Enviar");
        sendTermAi.getStyleClass().add("primary-cta");
        sendTermAi.setOnAction(e -> sendTermChat());
        Button explainErrBtn2 = new Button("Explicar erro");
        explainErrBtn2.getStyleClass().add("ghost-btn");
        explainErrBtn2.setOnAction(e -> explainTerminalErrorWithAi());
        Button useCmdBtn = new Button("Usar comando");
        useCmdBtn.getStyleClass().add("ghost-btn");
        useCmdBtn.setTooltip(new Tooltip("Copia o \u00faltimo comando sugerido pela IA para o input do terminal"));
        useCmdBtn.setOnAction(e -> applyLastTermAiSuggestion());

        HBox termAiActions = new HBox(8, explainErrBtn2, useCmdBtn, sendTermAi);
        termAiActions.setAlignment(Pos.CENTER_RIGHT);
        termAiActions.setPadding(new Insets(6, 0, 0, 0));

        VBox termAiComposer = new VBox(6, termChatInput, termAiActions);
        termAiComposer.setPadding(new Insets(8, 10, 10, 10));
        termAiComposer.getStyleClass().add("terminal-ai-composer");

        VBox termAiPanel = new VBox(0, aiHeader, termChatScroll, termAiComposer);
        termAiPanel.getStyleClass().add("terminal-ai-panel");
        termAiPanel.setMinWidth(280);
        termAiPanel.setPrefWidth(420);
        VBox.setVgrow(termChatScroll, Priority.ALWAYS);

        SplitPane termSplit = new SplitPane(termBox, termAiPanel);
        termSplit.setDividerPositions(0.68);
        termSplit.getStyleClass().add("terminal-split");
        VBox.setVgrow(termSplit, Priority.ALWAYS);

        Tab termTab = new Tab("Terminal", termSplit);

        if (outputArea == null) {
            outputArea = new TextArea();
            outputArea.setEditable(false);
            outputArea.setWrapText(true);
            outputArea.getStyleClass().add("output-area");
        }
        Tab outTab = new Tab("Saída", outputArea);

        Tab probTab = new Tab("Problemas", buildDiagnosticsPanel());

        TextArea debug = new TextArea("Console de debug.\n\nLogs do sistema aparecem na aba Saída.");
        debug.setEditable(false);
        debug.setWrapText(true);
        debug.getStyleClass().add("output-area");
        Tab debugTab = new Tab("Debug", debug);

        bottom.getTabs().addAll(termTab, outTab, probTab, debugTab);
        return bottom;
    }

    private ScrollPane buildHomeView() {
        Label kicker = new Label("AMBIENTE DE DESENVOLVIMENTO LOCAL");
        kicker.getStyleClass().add("home-kicker");
        Label title = new Label("Bem-vindo ao Noturno");
        title.getStyleClass().add("home-title");
        Label sub = new Label("Uma IDE Java com Ollama por trás. Abra um projeto, edite código e use IA local com contexto real do workspace.");
        sub.getStyleClass().add("home-sub");
        sub.setWrapText(true);
        sub.setMaxWidth(760);

        Button open = new Button("Abrir pasta de projeto");
        open.getStyleClass().add("primary-cta");
        open.setOnAction(e -> openFolderPicker());
        Button connect = new Button("Conectar backend/Ollama");
        connect.getStyleClass().add("ghost-btn");
        connect.setOnAction(e -> connectBackendAndOllama());
        Button newFile = new Button("Novo arquivo");
        newFile.getStyleClass().add("ghost-btn");
        newFile.setOnAction(e -> createNewFile());
        HBox ctas = new HBox(10, open, connect, newFile);
        ctas.setAlignment(Pos.CENTER_LEFT);

        VBox hero = new VBox(10, kicker, title, sub, ctas);
        hero.setPadding(new Insets(0, 0, 20, 0));

        HBox cards = new HBox(14,
                homeCard("1. Ollama", "Inicie o Ollama localmente e tenha um modelo pronto (ex.: qwen2.5-coder:7b).", "Modelo local"),
                homeCard("2. Backend", "O backend conecta a IDE ao Ollama. No .jar, ele sobe por trás automaticamente.", "Ponte local"),
                homeCard("3. Contexto real", "Abra uma pasta e o chat recebe o contexto do workspace e do arquivo ativo.", "IA com contexto")
        );

        Label recentTitle = new Label("Projetos recentes");
        recentTitle.getStyleClass().add("panel-title");
        recentProjectsBoxHome = new VBox(8);
        loadRecentsInto(recentProjectsBoxHome);

        VBox recentBlock = new VBox(10, recentTitle, recentProjectsBoxHome);
        recentBlock.setPadding(new Insets(20, 0, 0, 0));

        VBox content = new VBox(10, hero, cards, recentBlock);
        content.getStyleClass().add("home-root");

        ScrollPane sp = new ScrollPane(content);
        sp.setFitToWidth(true);
        sp.getStyleClass().add("home-scroll");
        return sp;
    }

    private VBox homeCard(String title, String body, String foot) {
        Label t = new Label(title); t.getStyleClass().add("home-card-title");
        Label b = new Label(body); b.getStyleClass().add("home-card-sub"); b.setWrapText(true);
        Label f = new Label(foot); f.getStyleClass().add("context-chip");
        VBox card = new VBox(10, t, b, f);
        card.getStyleClass().add("home-card");
        card.setPrefWidth(320);
        HBox.setHgrow(card, Priority.ALWAYS);
        return card;
    }

    // --------------------- Preferences / language ---------------------

    private void loadUiPrefs() {
        uiPrefs.clear();
        File f = new File(PREFS_FILE);
        if (!f.exists()) {
            uiPrefs.setProperty("chat.language", "pt-BR");
            return;
        }
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            uiPrefs.load(in);
        } catch (Exception ignored) {
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
        }
        if (uiPrefs.getProperty("chat.language") == null) uiPrefs.setProperty("chat.language", "pt-BR");
        // Migracao: paleta antiga (tema anterior) nao deve sobrescrever o novo padrao Nocturne.
        if (!"2".equals(uiPrefs.getProperty("syntax.themeVersion"))) {
            for (String k : uiPrefs.stringPropertyNames()) {
                if (k.startsWith("syntax.")) uiPrefs.remove(k);
            }
            uiPrefs.setProperty("syntax.themeVersion", "2");
            saveUiPrefs();
        }
    }

    private void saveUiPrefs() {
        FileOutputStream out = null;
        try {
            File f = new File(PREFS_FILE);
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            out = new FileOutputStream(f);
            uiPrefs.store(out, "Noturno UI preferences");
        } catch (Exception e) {
            log("[prefs] falha ao salvar: " + e.getMessage());
        } finally {
            try { if (out != null) out.close(); } catch (Exception ignored) {}
        }
    }

    // --------------------- Sintaxe do editor (cores por categoria) ---------------------

    /** Tema Nocturne: paleta padrao compartilhada com resources/editor/editor.js. */
    private static final String[][] SYNTAX_CATEGORIES = {
            {"kw", "Palavra reservada", "#C792EA"},
            {"prim", "Tipo primitivo", "#F78C6C"},
            {"ctrl", "Controle de fluxo", "#C792EA"},
            {"mod", "Modificador", "#FFCB6B"},
            {"lit", "Literal (true/false/null)", "#C792EA"},
            {"ann", "Anota\u00e7\u00e3o", "#FFCB6B"},
            {"str", "String", "#C3E88D"},
            {"chr", "Caractere", "#C3E88D"},
            {"num", "N\u00famero", "#F78C6C"},
            {"com", "Coment\u00e1rio", "#697098"},
            {"doc", "JavaDoc", "#697098"},
            {"type", "Classe / Tipo", "#82AAFF"},
            {"fn", "M\u00e9todo / Fun\u00e7\u00e3o", "#82AAFF"},
            {"v", "Vari\u00e1vel / Par\u00e2metro", "#A6ACCD"},
            {"cnst", "Constante", "#F07178"},
            {"op", "Operador", "#89DDFF"},
            {"sep", "Separador / Delimitador", "#A6ACCD"}
    };

    private static final String[][] SYNTAX_LANGUAGES = {
            {"java", "Java"}, {"python", "Python"}, {"javascript", "JavaScript"},
            {"typescript", "TypeScript"}, {"sql", "SQL"}, {"shell", "Shell"},
            {"json", "JSON"}, {"xml", "XML/HTML"}, {"css", "CSS"}, {"yaml", "YAML"},
            {"markdown", "Markdown"}, {"properties", "Properties"}, {"plain", "Texto"}
    };

    private static String syntaxDefault(String cat) {
        for (String[] d : SYNTAX_CATEGORIES) if (d[0].equals(cat)) return d[2];
        return "#d7dbe3";
    }

    private String syntaxColor(String lang, String cat) {
        String v = uiPrefs.getProperty("syntax." + lang + "." + cat, syntaxDefault(cat));
        return v != null && v.matches("#[0-9a-fA-F]{6}") ? v : syntaxDefault(cat);
    }

    private boolean syntaxEnabled(String lang, String cat) {
        return !"false".equalsIgnoreCase(uiPrefs.getProperty("syntax." + lang + "." + cat + ".on", "true"));
    }

    /** Tema (JSON) consumido pelo editor.js: categoria -> cor ("" quando desabilitada). */
    private String syntaxThemeJson(String lang) {
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < SYNTAX_CATEGORIES.length; i++) {
            String cat = SYNTAX_CATEGORIES[i][0];
            if (i > 0) sb.append(',');
            sb.append(jsonQuote(cat)).append(':')
                    .append(jsonQuote(syntaxEnabled(lang, cat) ? syntaxColor(lang, cat) : ""));
        }
        return sb.append('}').toString();
    }

    /** Reaplica o tema em todos os editores abertos. */
    private void pushSyntaxTheme() {
        if (editorTabs == null) return;
        for (Tab tab : editorTabs.getTabs()) {
            EditorWidget w = findEditorWidget(tab);
            if (w == null || !w.ready) continue;
            try {
                w.engine.executeScript("window.__setTheme(" + syntaxThemeJson(editorLangForPath(w.path)) + ");");
            } catch (Exception ignored) { }
        }
    }

    private static String colorToHex(Color c) {
        if (c == null) return "#d7dbe3";
        return String.format("#%02x%02x%02x",
                (int) Math.round(c.getRed() * 255),
                (int) Math.round(c.getGreen() * 255),
                (int) Math.round(c.getBlue() * 255));
    }

    private static String syntaxLangId(ComboBox<String> box) {
        if (box == null || box.getValue() == null) return SYNTAX_LANGUAGES[0][0];
        for (String[] l : SYNTAX_LANGUAGES) if (l[1].equals(box.getValue())) return l[0];
        return SYNTAX_LANGUAGES[0][0];
    }

    private void openSyntaxSettings() {
        final Stage modal = new Stage();
        modal.initOwner(primaryStage());
        modal.initModality(Modality.NONE);
        styleModalStage(modal, "Cores da sintaxe");

        HBox header = buildModalTitleBar(modal, "Cores da sintaxe");

        final ComboBox<String> langBox = new ComboBox<String>();
        for (String[] l : SYNTAX_LANGUAGES) langBox.getItems().add(l[1]);
        langBox.setValue(SYNTAX_LANGUAGES[0][1]);
        langBox.setMaxWidth(Double.MAX_VALUE);

        final VBox rows = new VBox(8);
        ScrollPane rowsScroll = new ScrollPane(rows);
        rowsScroll.setFitToWidth(true);
        rowsScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        rowsScroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        rowsScroll.setPrefViewportHeight(320);
        rowsScroll.getStyleClass().add("chat-scroll");

        final VBox preview = new VBox(2);
        preview.setPadding(new Insets(10, 12, 10, 12));
        preview.setStyle("-fx-background-color: #101114; -fx-background-radius: 8; -fx-border-color: #262b35; -fx-border-radius: 8;");

        final List<CheckBox> checks = new ArrayList<CheckBox>();
        final List<ColorPicker> pickers = new ArrayList<ColorPicker>();

        final Runnable refreshPreview = () -> {
            Map<String, String> colors = new LinkedHashMap<String, String>();
            for (int i = 0; i < pickers.size() && i < SYNTAX_CATEGORIES.length; i++) {
                ColorPicker cp = pickers.get(i);
                colors.put(SYNTAX_CATEGORIES[i][0],
                        cp.getValue() == null ? syntaxDefault(SYNTAX_CATEGORIES[i][0]) : colorToHex(cp.getValue()));
            }
            renderSyntaxPreview(preview, colors);
        };

        final Runnable reloadRows = () -> {
            String lang = syntaxLangId(langBox);
            rows.getChildren().clear();
            checks.clear();
            pickers.clear();
            for (final String[] cat : SYNTAX_CATEGORIES) {
                CheckBox on = new CheckBox();
                on.setSelected(syntaxEnabled(lang, cat[0]));
                Label name = new Label(cat[1]);
                name.setMinWidth(180);
                name.setMaxWidth(Double.MAX_VALUE);
                HBox.setHgrow(name, Priority.ALWAYS);
                final ColorPicker picker = new ColorPicker(Color.web(syntaxColor(lang, cat[0])));
                picker.setPrefWidth(110);
                Button reset = new Button("\u21ba");
                reset.getStyleClass().add("ghost-btn");
                reset.setTooltip(new Tooltip("Restaurar cor padr\u00e3o"));
                reset.setOnAction(e -> picker.setValue(Color.web(syntaxDefault(cat[0]))));
                picker.valueProperty().addListener((obs, o, n) -> refreshPreview.run());
                on.selectedProperty().addListener((obs, o, n) -> refreshPreview.run());
                HBox row = new HBox(8, on, name, picker, reset);
                row.setAlignment(Pos.CENTER_LEFT);
                rows.getChildren().add(row);
                checks.add(on);
                pickers.add(picker);
            }
            refreshPreview.run();
        };

        langBox.valueProperty().addListener((obs, o, n) -> reloadRows.run());
        reloadRows.run();

        Button resetAll = new Button("Restaurar padr\u00e3o");
        resetAll.getStyleClass().add("ghost-btn");
        resetAll.setOnAction(e -> {
            String lang = syntaxLangId(langBox);
            for (String[] cat : SYNTAX_CATEGORIES) {
                uiPrefs.remove("syntax." + lang + "." + cat[0]);
                uiPrefs.remove("syntax." + lang + "." + cat[0] + ".on");
            }
            reloadRows.run();
            status("Cores restauradas na tela (clique em Salvar)");
        });

        Button save = new Button("Salvar");
        save.getStyleClass().add("primary-cta");
        save.setOnAction(e -> {
            String lang = syntaxLangId(langBox);
            for (int i = 0; i < SYNTAX_CATEGORIES.length; i++) {
                String cat = SYNTAX_CATEGORIES[i][0];
                uiPrefs.setProperty("syntax." + lang + "." + cat, colorToHex(pickers.get(i).getValue()));
                uiPrefs.setProperty("syntax." + lang + "." + cat + ".on", String.valueOf(checks.get(i).isSelected()));
            }
            saveUiPrefs();
            pushSyntaxTheme();
            status("Cores da sintaxe salvas");
        });

        Region sp2 = new Region();
        HBox.setHgrow(sp2, Priority.ALWAYS);
        HBox footer = new HBox(8, resetAll, sp2, save);
        footer.setAlignment(Pos.CENTER_RIGHT);

        Label langLbl = new Label("Linguagem");
        langLbl.getStyleClass().add("section-label");
        Label prevLbl = new Label("Pr\u00e9via");
        prevLbl.getStyleClass().add("section-label");

        VBox body = new VBox(8, langLbl, langBox, rowsScroll, prevLbl, preview);
        VBox.setVgrow(rowsScroll, Priority.ALWAYS);

        VBox content = new VBox(10, body, footer);
        content.setPadding(new Insets(14));
        VBox root = new VBox(0, header, content);
        root.setStyle("-fx-background-color: -c-bg;");

        Scene scene = new Scene(root, 620, 660);
        java.net.URL css = NoturnoDesktop.class.getResource("/style.css");
        if (css != null) scene.getStylesheets().add(css.toExternalForm());
        modal.setScene(scene);
        modal.show();
    }

    private void renderSyntaxPreview(VBox box, Map<String, String> colors) {
        if (box == null) return;
        box.getChildren().clear();
        addPreviewLine(box, colors, new String[][]{{"public ", "mod"}, {"class ", "kw"}, {"Exemplo", "type"}, {" {", "sep"}});
        addPreviewLine(box, colors, new String[][]{{"    @Override", "ann"}});
        addPreviewLine(box, colors, new String[][]{{"    private ", "mod"}, {"static ", "mod"}, {"final ", "mod"}, {"int ", "prim"}, {"MAX", "cnst"}, {" = ", "op"}, {"42", "num"}, {";", "sep"}});
        addPreviewLine(box, colors, new String[][]{{"    if ", "ctrl"}, {"(", "sep"}, {"x ", "v"}, {"== ", "op"}, {"true", "lit"}, {") ", "sep"}, {"{", "sep"}});
        addPreviewLine(box, colors, new String[][]{{"        String ", "type"}, {"nome", "v"}, {" = ", "op"}, {"\"texto\"", "str"}, {";", "sep"}});
        addPreviewLine(box, colors, new String[][]{{"    }", "sep"}});
        addPreviewLine(box, colors, new String[][]{{"    // coment\u00e1rio", "com"}});
        addPreviewLine(box, colors, new String[][]{{"    return ", "ctrl"}, {"metodo", "fn"}, {"();", "sep"}});
        addPreviewLine(box, colors, new String[][]{{"}", "sep"}});
    }

    private void addPreviewLine(VBox box, Map<String, String> colors, String[][] tokens) {
        HBox row = new HBox(0);
        for (String[] t : tokens) {
            Text tx = new Text(t[0]);
            tx.setFont(javafx.scene.text.Font.font("Consolas", 12));
            String col = colors == null ? null : colors.get(t[1]);
            tx.setFill(Color.web(col == null || col.trim().isEmpty() ? "#d7dbe3" : col));
            row.getChildren().add(tx);
        }
        box.getChildren().add(row);
    }

    private String chatLanguage() {
        String v = uiPrefs.getProperty("chat.language", "pt-BR");
        return "en".equalsIgnoreCase(v) ? "en" : "pt-BR";
    }

    private String chatLanguageInstruction() {
        // Idioma fixo do produto: a resposta SEMPRE deve ser pt-BR, independentemente
        // da preferencia antiga 'chat.language' ou do idioma da pergunta/codigo colado.
        return "INSTRUCAO DE IDIOMA (OBRIGATORIA): Responda SEMPRE em Portugues do Brasil (pt-BR), mesmo que a pergunta, o codigo, logs, erros ou trechos colados estejam em ingles, e mesmo que o usuario apenas cole codigo sem fazer uma pergunta explicita. "
                + "Mantenha em ingles apenas identificadores de codigo, nomes de arquivos, comandos e chaves/valores literais quando necessario. "
                + "As explicacoes, titulos, listas e comentarios da resposta devem ser em pt-BR.\n";
    }

    private void loadRecents() {
        if (recentProjectsBox != null) loadRecentsInto(recentProjectsBox);
        if (recentProjectsBoxHome != null) loadRecentsInto(recentProjectsBoxHome);
    }

    private void loadRecentsInto(VBox box) {
        box.getChildren().clear();
        List<String> recents = readRecents();
        if (recents.isEmpty()) {
            Label empty = new Label("Nenhum projeto recente ainda. Abra uma pasta para começar.");
            empty.getStyleClass().add("muted");
            empty.setWrapText(true);
            box.getChildren().add(empty);
            return;
        }
        for (final String path : recents) {
            File f = new File(path);
            if (!f.isDirectory()) continue; // apenas projetos (pastas) nesta lista
            HBox row = new HBox(10);
            row.getStyleClass().add("recent-item");
            row.setAlignment(Pos.CENTER_LEFT);
            Label icon = new Label("▣"); icon.getStyleClass().add("brand-mark");
            String name = shortName(path.replace('\\', '/'));
            Label n = new Label(name.isEmpty() ? path : name); n.getStyleClass().add("recent-name");
            Label p = new Label(path); p.getStyleClass().add("recent-path");
            VBox texts = new VBox(2, n, p);
            HBox.setHgrow(texts, Priority.ALWAYS);
            Button open = new Button("Abrir");
            open.getStyleClass().addAll("ghost-btn", "small-btn");
            open.setOnAction(e -> setWorkspaceRoot(path));
            row.getChildren().addAll(icon, texts, open);
            // clique ?nico abre (mais intuitivo); bot?o tamb?m abre
            row.setOnMouseClicked(e -> {
                if (e.getTarget() instanceof Button) return;
                setWorkspaceRoot(path);
            });
            box.getChildren().add(row);
        }
    }

    private List<String> readRecents() {
        List<String> out = new ArrayList<String>();
        File f = new File(RECENTS_FILE);
        if (!f.exists()) return out;
        BufferedReader br = null;
        try {
            br = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (!line.isEmpty() && !out.contains(line)) out.add(line);
            }
        } catch (Exception ignored) {
        } finally {
            if (br != null) try { br.close(); } catch (IOException ignored) {}
        }
        return out;
    }

    private void saveRecent(String path) {
        if (path == null || path.trim().isEmpty()) return;
        List<String> recents = readRecents();
        recents.remove(path);
        recents.add(0, path);
        while (recents.size() > 8) recents.remove(recents.size() - 1);
        File f = new File(RECENTS_FILE);
        FileWriter fw = null;
        try {
            fw = new FileWriter(f);
            for (String r : recents) { fw.write(r); fw.write("\n"); }
        } catch (Exception ignored) {
        } finally {
            if (fw != null) try { fw.close(); } catch (IOException ignored) {}
        }
        loadRecents();
    }


    private MenuBar buildMenuBar() {
        Menu file = new Menu("Arquivo");
        MenuItem miOpenFolder = new MenuItem("Abrir pasta...");
        miOpenFolder.setAccelerator(new KeyCodeCombination(KeyCode.O, KeyCombination.CONTROL_DOWN, KeyCombination.SHIFT_DOWN));
        miOpenFolder.setOnAction(e -> openFolderPicker());
        MenuItem miNew = new MenuItem("Novo arquivo");
        miNew.setAccelerator(new KeyCodeCombination(KeyCode.N, KeyCombination.CONTROL_DOWN));
        miNew.setOnAction(e -> createNewFile());
        MenuItem miSave = new MenuItem("Salvar");
        miSave.setAccelerator(new KeyCodeCombination(KeyCode.S, KeyCombination.CONTROL_DOWN));
        miSave.setOnAction(e -> saveCurrentTab());
        MenuItem miClose = new MenuItem("Fechar aba");
        miClose.setAccelerator(new KeyCodeCombination(KeyCode.W, KeyCombination.CONTROL_DOWN));
        miClose.setOnAction(e -> closeCurrentTab());
        file.getItems().addAll(miOpenFolder, new SeparatorMenuItem(), miNew, miSave, miClose);

        Menu view = new Menu("Exibir");
        MenuItem miHome = new MenuItem("Início");
        miHome.setOnAction(e -> openHomeTab());
        MenuItem miExplorer = new MenuItem("Explorador");
        miExplorer.setOnAction(e -> showSidePanel("explorer"));
        MenuItem miTerminal = new MenuItem("Terminal");
        miTerminal.setOnAction(e -> { showBottomDock(); terminalInput.requestFocus(); });
        view.getItems().addAll(miHome, miExplorer, miTerminal);

        Menu ai = new Menu("IA");
        MenuItem miExplain = new MenuItem("Explicar seleção");
        miExplain.setOnAction(e -> quickAction("Explique este codigo:\n\n"));
        MenuItem miFix = new MenuItem("Corrigir");
        miFix.setOnAction(e -> quickAction("Corrija bugs e melhore este codigo:\n\n"));
        MenuItem miRefactor = new MenuItem("Refatorar");
        miRefactor.setOnAction(e -> quickAction("Refatore este codigo mantendo comportamento:\n\n"));
        ai.getItems().addAll(miExplain, miFix, miRefactor);

        MenuBar mb = new MenuBar(file, view, ai);
        mb.getStyleClass().add("menu-bar");
        return mb;
    }


    private Label sectionLabel(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("section-label");
        return l;
    }

    private String safeModelName() {
        try {
            if (modelBox != null && modelBox.getValue() != null && !modelBox.getValue().trim().isEmpty()) return modelBox.getValue().trim();
        } catch (Exception ignored) {}
        return DEFAULT_MODEL;
    }

    private void syncChatStatusStyle() {
        // status visual do chat removido (topo principal j? exibe conex?o)
    }

    /** Nome legivel da linguagem a partir da extensao do arquivo. */
    private static String langFromPath(String path) {
        if (path == null) return "";
        int dot = path.lastIndexOf('.');
        if (dot < 0 || dot >= path.length() - 1) return "";
        String ext = path.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (ext.equals("java")) return "Java";
        if (ext.equals("js") || ext.equals("mjs") || ext.equals("cjs")) return "JavaScript";
        if (ext.equals("jsx")) return "JSX";
        if (ext.equals("ts")) return "TypeScript";
        if (ext.equals("tsx")) return "TSX";
        if (ext.equals("py")) return "Python";
        if (ext.equals("sql")) return "SQL";
        if (ext.equals("html") || ext.equals("htm")) return "HTML";
        if (ext.equals("css")) return "CSS";
        if (ext.equals("json")) return "JSON";
        if (ext.equals("xml")) return "XML";
        if (ext.equals("yml") || ext.equals("yaml")) return "YAML";
        if (ext.equals("sh") || ext.equals("bash")) return "Bash";
        if (ext.equals("php")) return "PHP";
        if (ext.equals("md")) return "Markdown";
        if (ext.equals("c") || ext.equals("h")) return "C";
        if (ext.equals("cpp") || ext.equals("cc") || ext.equals("hpp")) return "C++";
        if (ext.equals("cs")) return "C#";
        if (ext.equals("rb")) return "Ruby";
        if (ext.equals("go")) return "Go";
        if (ext.equals("rs")) return "Rust";
        if (ext.equals("kt")) return "Kotlin";
        return ext.toUpperCase(Locale.ROOT);
    }

    /** Card de arquivo em contexto removido do rodape do explorador. */
    private void updateChatContextChip() {
        // intencionalmente vazio
    }

    private Button quickChip(String label, String instruction) {
        Button b = new Button(label);
        b.getStyleClass().addAll("ghost-btn", "small-btn", "quick-chip");
        b.setTooltip(new Tooltip("Preencher prompt: " + label));
        b.setOnAction(e -> quickAction(instruction));
        return b;
    }
    private void quickAction(String instruction) {
        String selected = getSelectedEditorText();
        String path = getCurrentPath();
        // normaliza selecao para evitar "bordas bugadas" (espacos/quebras soltas no inicio/fim)
        final String rawSelected = selected;
        if (selected != null) {
            selected = normalizeNewlines(selected);
            // remove linhas vazias apenas nas bordas, preservando indentacao interna
            selected = trimEmptyEdges(selected);
        }
        StringBuilder sb = new StringBuilder();
        sb.append(instruction == null ? "" : instruction.trim());
        if (selected != null && !selected.trim().isEmpty()) {
            sb.append("\n\n");
            // Respeita a numeracao real do editor (nao reinicia em 1).
            int startLine = getSelectedStartLine();
            int lineBase = startLine > 0 ? startLine + countLeadingBlankLines(rawSelected) : 1;
            String[] lines = selected.split("\n", -1);
            int endLine = lineBase + lines.length - 1;
            if (path != null && !path.trim().isEmpty()) {
                sb.append("Arquivo: `").append(path).append("`, linhas ").append(lineBase)
                  .append("-").append(endLine).append(" (numeracao do editor)\n");
            }
            String lang = guessFenceLang(path);
            sb.append("Codigo selecionado:\n```").append(lang).append("\n");
            // Codigo limpo (sem prefixos "N | "): o renderizador do chat desenha uma
            // unica coluna de numeros, iniciando na linha real do editor (lineBase).
            for (int i = 0; i < lines.length; i++) {
                sb.append(lines[i]);
                if (i < lines.length - 1) sb.append("\n");
            }
            sb.append("\n```\n");
        } else if (path != null && !path.trim().isEmpty()) {
            sb.append("\n\nArquivo em contexto: `").append(path).append("`");
            sb.append("\n(Se precisar, use o conteudo do arquivo aberto no contexto enviado pela IDE.)");
        } else {
            sb.append("\n\n(Nenhum arquivo aberto/selecionado no momento. Cole o codigo aqui se quiser.)");
        }
        promptArea.setText(sb.toString());
        promptArea.requestFocus();
        promptArea.positionCaret(promptArea.getText().length());
        updateChatContextChip();
        status("Prompt preenchido pela acao rapida");
    }

    private static int countLeadingBlankLines(String s) {
        if (s == null) return 0;
        int count = 0, start = 0, end = s.length();
        while (start < end) {
            int nl = s.indexOf('\n', start);
            String line = (nl == -1 ? s.substring(start) : s.substring(start, nl));
            if (line.trim().isEmpty()) { count++; start = (nl == -1 ? end : nl + 1); continue; }
            break;
        }
        return count;
    }

    private static String trimEmptyEdges(String s) {
        if (s == null) return "";
        int start = 0;
        int end = s.length();
        while (start < end) {
            int nl = s.indexOf('\n', start);
            String line = (nl == -1 ? s.substring(start) : s.substring(start, nl));
            if (line.trim().isEmpty()) { start = (nl == -1 ? end : nl + 1); continue; }
            break;
        }
        while (end > start) {
            int prevNl = s.lastIndexOf('\n', end - 1);
            String line = (prevNl < start ? s.substring(start, end) : s.substring(prevNl + 1, end));
            if (line.trim().isEmpty()) { end = (prevNl < start ? start : prevNl); continue; }
            break;
        }
        return s.substring(start, end);
    }

    private static String guessFenceLang(String path) {
        if (path == null) return "";
        String p = path.toLowerCase(Locale.ROOT);
        if (p.endsWith(".java")) return "java";
        if (p.endsWith(".xml") || p.endsWith(".xhtml") || p.endsWith(".xsd") || p.endsWith(".xsl")) return "xml";
        if (p.endsWith(".html") || p.endsWith(".htm")) return "html";
        if (p.endsWith(".js")) return "javascript";
        if (p.endsWith(".ts")) return "typescript";
        if (p.endsWith(".css")) return "css";
        if (p.endsWith(".sql")) return "sql";
        if (p.endsWith(".py")) return "python";
        if (p.endsWith(".json")) return "json";
        if (p.endsWith(".yml") || p.endsWith(".yaml")) return "yaml";
        if (p.endsWith(".sh")) return "bash";
        if (p.endsWith(".ps1")) return "powershell";
        if (p.endsWith(".md")) return "md";
        return "";
    }

    private Button quickBtn(String text, Runnable action) {
        Button b = new Button(text);
        b.getStyleClass().addAll("ghost-btn", "small-btn");
        b.setOnAction(e -> action.run());
        return b;
    }
    // --------------------- Explorer / files ---------------------

    private TreeView<ExplorerEntry> buildExplorer() {
        TreeItem<ExplorerEntry> rootItem = new TreeItem<ExplorerEntry>(new ExplorerEntry("workspace", "directory"));
        rootItem.setExpanded(true);
        TreeView<ExplorerEntry> tree = new TreeView<ExplorerEntry>(rootItem);
        tree.getStyleClass().add("explorer");
        tree.setShowRoot(true);
        tree.setCellFactory(tv -> new TreeCell<ExplorerEntry>() {
            @Override protected void updateItem(ExplorerEntry item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().remove("tree-dir");
                if (empty || item == null) {
                    setText(null);
                    setGraphic(null);
                    return;
                }
                setText(item.name);
                Node icon = entryIcon(item);
                icon.getStyleClass().add("tree-icon");
                if (isDirectoryEntry(item) && !getStyleClass().contains("tree-dir")) getStyleClass().add("tree-dir");
                setGraphic(icon);
            }
        });
        tree.setOnMouseClicked(e -> {
            // clique ?nico abre arquivo (mais intuitivo)
            TreeItem<ExplorerEntry> sel = tree.getSelectionModel().getSelectedItem();
            if (sel == null || sel.getParent() == null) return;
            ExplorerEntry entry = sel.getValue();
            if (entry == null || isDirectoryEntry(entry)) return;
            if ("Carregando...".equals(entry.name)) return;
            String path = treePath(sel);
            if (path != null && !path.trim().isEmpty()) openFileInEditor(path);
        });
        ContextMenu menu = new ContextMenu();
        MenuItem open = new MenuItem("Abrir"); open.setOnAction(e -> { TreeItem<ExplorerEntry> s = tree.getSelectionModel().getSelectedItem(); if (s!=null && s.getValue()!=null && !"directory".equals(s.getValue().type)){ String p=treePath(s); if(p!=null && !p.isEmpty()) openFileInEditor(p);} });
        MenuItem rename = new MenuItem("Renomear"); rename.setOnAction(e -> renameSelected());
        MenuItem del = new MenuItem("Mover para lixeira"); del.setOnAction(e -> deleteSelected());
        MenuItem copyPath = new MenuItem("Copiar caminho"); copyPath.setOnAction(e -> { TreeItem<ExplorerEntry> s = tree.getSelectionModel().getSelectedItem(); if (s!=null) copyToClipboard(treePath(s)); });
        MenuItem fav = new MenuItem("Favoritar / Remover favorito"); fav.setOnAction(e -> { TreeItem<ExplorerEntry> s = tree.getSelectionModel().getSelectedItem(); if (s!=null && s.getValue()!=null && !"directory".equals(s.getValue().type)){ String p=treePath(s); if(p!=null && !p.isEmpty()) toggleFavorite(p);} });
        MenuItem refresh = new MenuItem("Atualizar"); refresh.setOnAction(e -> refreshWorkspace());
        menu.getItems().addAll(open, rename, del, copyPath, fav, new SeparatorMenuItem(), refresh);
        tree.setContextMenu(menu);
        return tree;
    }

    /** Icone (SVG) por tipo de entrada do explorador. */
    private Node entryIcon(ExplorerEntry item) {
        String folder = "M10 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2h-8l-2-2z";
        String code = "M9.4 16.6L4.8 12l4.6-4.6L8 6l-6 6 6 6 1.4-1.4zm5.2 0l4.6-4.6-4.6-4.6L16 6l6 6-6 6-1.4-1.4z";
        String image = "M21 19V5c0-1.1-.9-2-2-2H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2zM8.5 13.5l2.5 3.01L14.5 12l4.5 6H5l3.5-4.5z";
        String terminal = "M20 4H4c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2zM9.5 16.5L4 11l5.5-5.5L11 7l-4 4 4 4-1.5 1.5zM13 15h7v2h-7v-2z";
        String database = "M12 3C7.58 3 4 4.79 4 7s3.58 4 8 4 8-1.79 8-4-3.58-4-8-4zM4 9v3c0 2.21 3.58 4 8 4s8-1.79 8-4V9c0 2.21-3.58 4-8 4s-8-1.79-8-4zm0 5v3c0 2.21 3.58 4 8 4s8-1.79 8-4v-3c0 2.21-3.58 4-8 4s-8-1.79-8-4z";
        String tune = "M3 17v2h6v-2H3zM3 5v2h10V5H3zm10 16v-2h8v-2h-8v-2h-2v6h2zM7 9v2H3v2h4v2h2V9H7zm14 4v-2H11v2h10zm-6-4h2V7h4V5h-4V3h-2v6z";
        String file = "M6 2c-1.1 0-1.99.9-1.99 2L4 20c0 1.1.89 2 1.99 2H18c1.1 0 2-.9 2-2V8l-6-6H6zm7 7V3.5L18.5 9H13z";

        String svg = file;
        String color = "#9aa7bb";
        if (item != null && isDirectoryEntry(item)) {
            svg = folder; color = "#f5c84c";
        } else if (item != null) {
            String n = item.name == null ? "" : item.name.toLowerCase(Locale.ROOT);
            if (n.endsWith(".java") || n.endsWith(".py") || n.endsWith(".js") || n.endsWith(".ts")
                    || n.endsWith(".tsx") || n.endsWith(".jsx") || n.endsWith(".go") || n.endsWith(".rs")
                    || n.endsWith(".rb") || n.endsWith(".php") || n.endsWith(".c") || n.endsWith(".cpp")
                    || n.endsWith(".h") || n.endsWith(".cs") || n.endsWith(".kt") || n.endsWith(".html")
                    || n.endsWith(".htm") || n.endsWith(".css") || n.endsWith(".scss") || n.endsWith(".vue")) {
                svg = code; color = "#7aa2f7";
            } else if (n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".gif")
                    || n.endsWith(".svg") || n.endsWith(".webp") || n.endsWith(".ico")) {
                svg = image; color = "#bb9af7";
            } else if (n.endsWith(".sh") || n.endsWith(".bat") || n.endsWith(".ps1") || n.endsWith(".cmd")) {
                svg = terminal; color = "#9ece6a";
            } else if (n.endsWith(".sql") || n.endsWith(".csv")) {
                svg = database; color = "#7dcfff";
            } else if (n.endsWith(".json") || n.endsWith(".xml") || n.endsWith(".yml") || n.endsWith(".yaml")
                    || n.endsWith(".properties") || n.endsWith(".conf") || n.endsWith(".ini") || n.endsWith(".env")) {
                svg = tune; color = "#e0af68";
            }
        }

        SVGPath path = new SVGPath();
        path.setContent(svg);
        path.setFill(Color.web(color));
        path.setScaleX(0.54);
        path.setScaleY(0.54);
        StackPane box = new StackPane(path);
        box.setMinSize(13, 13);
        box.setPrefSize(13, 13);
        box.setMaxSize(13, 13);
        box.setAlignment(Pos.CENTER);
        return box;
    }

    private boolean isDirectoryEntry(ExplorerEntry item) {
        if (item == null || item.type == null) return false;
        String t = item.type.trim().toLowerCase(Locale.ROOT);
        return "directory".equals(t) || "folder".equals(t) || "dir".equals(t);
    }

    /** Calcula a largura necessaria para o maior item do explorador (habilita a rolagem horizontal). */
    private void updateExplorerContentWidth(List<WorkspaceItemDto> items) {
        double max = 0;
        javafx.scene.text.Font f = javafx.scene.text.Font.font("Segoe UI", 12);
        if (items != null) {
            for (WorkspaceItemDto it : items) {
                if (it == null || it.path == null) continue;
                String p = it.path.replace('\\', '/');
                int depth = 1;
                for (int i = 0; i < p.length(); i++) if (p.charAt(i) == '/') depth++;
                String name = p.substring(p.lastIndexOf('/') + 1);
                Text t = new Text(name);
                t.setFont(f);
                max = Math.max(max, depth * 16 + t.getLayoutBounds().getWidth() + 60);
            }
        }
        explorerContentWidth = max;
        applyExplorerWidth();
    }

    private void applyExplorerWidth() {
        if (explorer == null || explorerScroll == null) return;
        double viewport = explorerScroll.getViewportBounds() == null ? 0 : explorerScroll.getViewportBounds().getWidth();
        if (viewport <= 0) {
            explorer.setPrefWidth(Math.max(explorerContentWidth, 200));
            return;
        }
        if (explorerContentWidth > viewport + 1) {
            // só cresce (e mostra a barra horizontal) quando o conteúdo realmente não cabe
            explorer.setPrefWidth(explorerContentWidth);
        } else {
            // 1px a menos evita a barra por arredondamento quando o conteúdo cabe
            explorer.setPrefWidth(Math.max(0, viewport - 1));
        }
    }

    private String treePath(TreeItem<ExplorerEntry> item) {
        if (item == null || item.getParent() == null) return "";
        LinkedList<String> parts = new LinkedList<String>();
        TreeItem<ExplorerEntry> cur = item;
        while (cur != null && cur.getParent() != null) {
            ExplorerEntry v = cur.getValue();
            parts.addFirst(v == null ? "" : v.name);
            cur = cur.getParent();
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) { if (i > 0) sb.append('/'); sb.append(parts.get(i)); }
        return sb.toString();
    }


    private void openFolderPicker() {
        DirectoryChooser dc = new DirectoryChooser();
        dc.setTitle("Abrir pasta do projeto");
        String base = getCurrentWorkspaceRootCached();
        if (base == null || base.trim().isEmpty()) base = workspaceLabel != null ? workspaceLabel.getText() : null;
        if (base != null) {
            File f = new File(base.trim());
            if (f.exists() && f.isDirectory()) dc.setInitialDirectory(f);
        }
        // Usa a janela principal (evita chooser "perdido" atr?s da IDE)
        java.io.File dir = dc.showDialog(primaryStage());
        if (dir == null) return;
        setWorkspaceRoot(dir.getAbsolutePath());
    }

    private Stage primaryStage() {
        try {
            if (rootShell != null && rootShell.getScene() != null) {
                return (Stage) rootShell.getScene().getWindow();
            }
        } catch (Exception ignored) {}
        return null;
    }

    private void refreshWorkspaceRootLabel() {
        final String base = apiBase();
        runAsync("Lendo workspace...", new Task<String>() {
            @Override protected String call() throws Exception {
                return httpGet(base + "/workspace/root", true);
            }
        }, result -> {
            String root = extractJsonString(result, "root");
            if (root != null && !root.isEmpty()) {
                currentWorkspaceRoot = root;
                if (workspaceLabel != null) workspaceLabel.setText(root);
                updateProjectTitle();
            }
        }, err -> log("[workspace-root] " + err.getMessage()));
    }

    private String getCurrentWorkspaceRootCached() {
        if (currentWorkspaceRoot != null && !currentWorkspaceRoot.trim().isEmpty()) return currentWorkspaceRoot;
        if (workspaceLabel != null) {
            String t = workspaceLabel.getText();
            if (t != null && !t.trim().isEmpty() && !"Nenhuma pasta aberta".equals(t)) return t.trim();
        }
        return null;
    }

    private void setWorkspaceRoot(final String path) {
        final String requested = path == null ? "" : path.trim();
        if (requested.isEmpty()) {
            showError("Abrir pasta", "Informe um caminho de pasta v\u00e1lido.");
            return;
        }
        final int epoch = ++workspaceEpoch;
        log("[workspace] solicitando abertura: " + requested);
        // Cancela geracao em andamento e descarta abas do projeto anterior
        // (WebViews antigos acumulados podem travar a UI ao trocar de pasta).
        cancelRunningChat();
        editorTabs.getTabs().clear();
        status("Abrindo pasta: " + requested);
        if (workspaceLabel != null) workspaceLabel.setText(requested);
        showSidePanel("explorer");
        if (explorer != null) {
            TreeItem<ExplorerEntry> loadingRoot = new TreeItem<ExplorerEntry>(new ExplorerEntry(shortName(requested.replace('\\', '/')), "directory"));
            loadingRoot.setExpanded(true);
            loadingRoot.getChildren().add(new TreeItem<ExplorerEntry>(new ExplorerEntry("Carregando...", "file")));
            explorer.setRoot(loadingRoot);
        }

        runAsync("Abrindo pasta...", new Task<String>() {
            @Override protected String call() throws Exception {
                String json = "{\"path\":" + jsonQuote(requested) + "}";
                return httpSend(apiBase() + "/workspace/root", "POST", json, true);
            }
        }, result -> {
            if (epoch != workspaceEpoch) return;
            String root = extractJsonString(result, "root");
            if (root == null || root.isEmpty()) root = requested;
            currentWorkspaceRoot = root;
            if (workspaceLabel != null) workspaceLabel.setText(root);
            updateProjectTitle();
            saveRecent(root);
            // reinicia o terminal na pasta do projeto (syncTerminalToWorkspace detecta a mudanca)
            syncTerminalToWorkspace();
            workspaceRefreshInFlight = false;
            lastWorkspaceFingerprint = "";
            refreshWorkspace();
            status("Pasta aberta: " + root);
            log("[workspace] aberto: " + root);
        }, err -> {
            if (epoch != workspaceEpoch) return;
            log("[erro abrir pasta] " + err.getMessage());
            status("Falha ao abrir pasta");
            showError("Erro ao abrir pasta", err.getMessage() + "\n\nVerifique se o backend est\u00e1 rodando e se a pasta existe.");
        });
    }
    private File favoritesFile() {
        return new File(System.getProperty("user.home"), ".ide-llm/favorites.txt");
    }

    private List<String> readFavorites() {
        List<String> out = new ArrayList<String>();
        File f = favoritesFile();
        if (!f.exists()) return out;
        try {
            BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            try {
                String line;
                while ((line = br.readLine()) != null) {
                    String t = line.trim();
                    if (!t.isEmpty() && !out.contains(t)) out.add(t);
                }
            } finally { br.close(); }
        } catch (Exception ignored) {}
        return out;
    }

    private void writeFavorites(List<String> favs) {
        try {
            File f = favoritesFile();
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(f, false), "UTF-8");
            try {
                for (String p : favs) { w.write(p); w.write("\n"); }
            } finally { w.close(); }
        } catch (Exception ignored) {}
    }

    private boolean isFavorite(String path) {
        if (path == null) return false;
        return readFavorites().contains(path);
    }

    private void toggleFavorite(String path) {
        if (path == null || path.trim().isEmpty()) return;
        List<String> favs = readFavorites();
        if (favs.contains(path)) {
            favs.remove(path);
            status("Removido dos favoritos");
        } else {
            favs.add(0, path);
            status("Adicionado aos favoritos");
        }
        writeFavorites(favs);
        loadFavorites();
        refreshWorkspace(); // keep UI consistent
    }

    private void loadFavorites() {
        if (favoritesBox == null) return;
        favoritesBox.getChildren().clear();
        boolean any = false;
        for (final String path : readFavorites()) {
            if (path == null || path.trim().isEmpty()) continue;
            File f = new File(path);
            if (!f.exists() || f.isDirectory()) continue;
            any = true;
            HBox row = new HBox(10);
            row.getStyleClass().add("recent-item");
            row.setAlignment(Pos.CENTER_LEFT);
            Label icon = new Label("\u2605"); icon.getStyleClass().add("brand-mark");
            String name = shortName(path.replace('\\', '/'));
            Label n = new Label(name.isEmpty() ? path : name); n.getStyleClass().add("recent-name");
            Label p = new Label(path); p.getStyleClass().add("recent-path");
            VBox texts = new VBox(2, n, p);
            HBox.setHgrow(texts, Priority.ALWAYS);
            Button open = new Button("Abrir");
            open.getStyleClass().addAll("ghost-btn", "small-btn");
            open.setOnAction(e -> openFileInEditor(path));
            Button rem = new Button("x");
            rem.getStyleClass().addAll("ghost-btn", "small-btn");
            rem.setOnAction(e -> { toggleFavorite(path); });
            row.getChildren().addAll(icon, texts, open, rem);
            row.setOnMouseClicked(e -> {
                if (e.getTarget() instanceof Button) return;
                openFileInEditor(path);
            });
            favoritesBox.getChildren().add(row);
        }
        if (!any) {
            Label empty = new Label("Nenhum favorito. Use o menu de contexto no Explorador.");
            empty.getStyleClass().add("muted");
            empty.setWrapText(true);
            favoritesBox.getChildren().add(empty);
        }
    }

    private String compactError(String msg) {
        if (msg == null) return "erro desconhecido";
        String m = msg.replaceAll("\\s+", " ").trim();
        return m.length() > 140 ? m.substring(0, 140) + "..." : m;
    }

    private void startWorkspaceAutoRefresh() {
        if (workspaceAutoRefresh != null) return;
        workspaceAutoRefresh = new Timeline(new KeyFrame(Duration.seconds(8), e -> {
            try {
                if (workspaceRefreshInFlight) return;
                // s? atualiza se j? houver workspace configurado/conectado
                String wr = currentWorkspaceRoot;
                if (wr == null || wr.trim().isEmpty()) {
                    // tenta mesmo assim (backend pode ter workspace padr?o)
                }
                refreshWorkspace(true);
            } catch (Exception ignored) {}
        }));
        workspaceAutoRefresh.setCycleCount(Timeline.INDEFINITE);
        workspaceAutoRefresh.play();
    }

    private void loadRecentFiles() {
        if (recentFilesBox == null) return;
        recentFilesBox.getChildren().clear();
        boolean any = false;
        for (final String path : readRecents()) {
            if (path == null || path.trim().isEmpty()) continue;
            File f = new File(path);
            if (f.isDirectory() || !f.exists()) continue;
            any = true;
            HBox row = new HBox(10);
            row.getStyleClass().add("recent-item");
            row.setAlignment(Pos.CENTER_LEFT);
            Label icon = new Label("?"); icon.getStyleClass().add("brand-mark");
            String name = shortName(path.replace('\\', '/'));
            Label n = new Label(name.isEmpty() ? path : name); n.getStyleClass().add("recent-name");
            Label p = new Label(path); p.getStyleClass().add("recent-path");
            VBox texts = new VBox(2, n, p);
            HBox.setHgrow(texts, Priority.ALWAYS);
            Button open = new Button("Abrir");
            open.getStyleClass().addAll("ghost-btn", "small-btn");
            open.setOnAction(e -> openFileInEditor(path));
            row.getChildren().addAll(icon, texts, open);
            row.setOnMouseClicked(e -> {
                if (e.getTarget() instanceof Button) return;
                openFileInEditor(path);
            });
            recentFilesBox.getChildren().add(row);
        }
        if (!any) {
            Label empty = new Label("Nenhum arquivo recente ainda.");
            empty.getStyleClass().add("muted");
            recentFilesBox.getChildren().add(empty);
        }
    }

    private void applyExplorerFilter() {
        // A filtragem ? aplicada na montagem da ?rvore (refreshWorkspace).
        refreshWorkspace();
    }

    private java.util.Set<String> collectExpandedExplorerPaths() {
        java.util.Set<String> out = new java.util.HashSet<String>();
        if (explorer == null || explorer.getRoot() == null) return out;
        collectExpandedExplorerPaths(explorer.getRoot(), out);
        return out;
    }

    private void collectExpandedExplorerPaths(TreeItem<ExplorerEntry> node, java.util.Set<String> out) {
        if (node == null) return;
        if (node.isExpanded()) {
            String p = treePath(node);
            if (p != null && !p.trim().isEmpty()) out.add(p);
        }
        if (node.getChildren() == null) return;
        for (TreeItem<ExplorerEntry> ch : node.getChildren()) collectExpandedExplorerPaths(ch, out);
    }

    private void restoreExpandedExplorerPaths(TreeItem<ExplorerEntry> node, java.util.Set<String> expanded) {
        if (node == null || expanded == null || expanded.isEmpty()) return;
        String p = treePath(node);
        if (p != null && expanded.contains(p)) node.setExpanded(true);
        if (node.getChildren() == null) return;
        for (TreeItem<ExplorerEntry> ch : node.getChildren()) restoreExpandedExplorerPaths(ch, expanded);
    }

    /** Impressão digital do conteúdo do workspace para detectar mudanças reais. */
    private static String workspaceFingerprint(List<WorkspaceItemDto> items) {
        StringBuilder sb = new StringBuilder();
        if (items != null) {
            for (WorkspaceItemDto it : items) {
                if (it == null) continue;
                sb.append(it.path).append('|').append(it.type).append('\n');
            }
        }
        return sb.toString();
    }

    /** Posição vertical atual do Explorador; -1 quando indisponível. */
    private double explorerScrollPos() {
        try {
            Node n = explorer.lookup(".scroll-bar:vertical");
            if (n instanceof ScrollBar) return ((ScrollBar) n).getValue();
        } catch (Exception ignored) {}
        return -1;
    }

    /** Restaura a posição vertical do Explorador após reconstruir a árvore (evita saltar ao topo). */
    private void restoreExplorerScroll(final double pos) {
        if (pos <= 0) return;
        Platform.runLater(new Runnable() {
            @Override public void run() {
                try {
                    Node n = explorer.lookup(".scroll-bar:vertical");
                    if (n instanceof ScrollBar) {
                        final ScrollBar bar = (ScrollBar) n;
                        bar.setValue(pos);
                        Platform.runLater(new Runnable() {
                            @Override public void run() { bar.setValue(pos); }
                        });
                    }
                } catch (Exception ignored) {}
            }
        });
    }


    private void bootstrapWorkspaceAndTerminal() {
        // Descobre o workspace atual do backend antes de abrir o terminal,
        // para evitar iniciar em C:\Users\... quando ja existe workspace configurado.
        runAsync(null, new Task<String>() {
            @Override protected String call() throws Exception {
                return httpGet(apiBase() + "/workspace/root", true);
            }
        }, result -> {
            String root = extractJsonString(result, "root");
            if (root != null && !root.trim().isEmpty()) {
                currentWorkspaceRoot = root.trim();
                terminalCwd = currentWorkspaceRoot;
                if (workspaceLabel != null) workspaceLabel.setText(currentWorkspaceRoot);
                updateProjectTitle();
            }
            startTerminalShell();
            refreshWorkspace();
        }, err -> {
            // fallback: abre terminal mesmo sem backend/root conhecido
            startTerminalShell();
            refreshWorkspace();
        });
    }
    private void refreshWorkspace() { refreshWorkspace(false); }

    private void refreshWorkspace(final boolean silent) {
        if (workspaceRefreshInFlight) return;
        workspaceRefreshInFlight = true;
        workspaceRefreshSilent = silent;
        final int epoch = workspaceEpoch;
        runAsync(silent ? null : "Carregando workspace...", new Task<String>() {
            @Override protected String call() throws Exception { return httpGet(apiBase() + "/workspace", true); }
        }, result -> {
            if (epoch != workspaceEpoch) return;
            List<WorkspaceItemDto> items = parseWorkspaceItems(result);
            lastWorkspaceItems = items;
            refreshTerminalProjectContext();
            String filterQ = explorerFilter == null ? "" : explorerFilter.trim().toLowerCase(Locale.ROOT);
            if (!filterQ.isEmpty()) {
                List<WorkspaceItemDto> filtered = new ArrayList<WorkspaceItemDto>();
                for (WorkspaceItemDto it : items) {
                    if (it == null || it.path == null) continue;
                    if (it.path.toLowerCase(Locale.ROOT).contains(filterQ)) filtered.add(it);
                }
                items = filtered;
            }
            // Evita reconstruir a árvore (e perder rolagem/expansão) quando o conteúdo não mudou.
            String fp = workspaceFingerprint(items);
            if (silent && fp.equals(lastWorkspaceFingerprint) && explorer != null && explorer.getRoot() != null) {
                workspaceRefreshInFlight = false;
                return;
            }
            lastWorkspaceFingerprint = fp;
            String rootName = "workspace";
            String rootPath = getCurrentWorkspaceRootCached();
            if (rootPath != null && !rootPath.isEmpty()) {
                rootName = shortName(rootPath.replace('\\', '/'));
                if (rootName.isEmpty()) rootName = rootPath;
            }
            TreeItem<ExplorerEntry> root = new TreeItem<ExplorerEntry>(new ExplorerEntry(rootName, "directory"));
            root.setExpanded(true);
            Map<String, TreeItem<ExplorerEntry>> dirs = new HashMap<String, TreeItem<ExplorerEntry>>();
            dirs.put("", root);
            Collections.sort(items, new Comparator<WorkspaceItemDto>() {
                @Override public int compare(WorkspaceItemDto a, WorkspaceItemDto b) {
                    String ta = a == null || a.type == null ? "" : a.type.toLowerCase(Locale.ROOT);
                    String tb = b == null || b.type == null ? "" : b.type.toLowerCase(Locale.ROOT);
                    boolean da = "directory".equals(ta) || "folder".equals(ta) || "dir".equals(ta);
                    boolean db = "directory".equals(tb) || "folder".equals(tb) || "dir".equals(tb);
                    if (da == db) {
                        String pa = a == null || a.path == null ? "" : a.path;
                        String pb = b == null || b.path == null ? "" : b.path;
                        return pa.compareToIgnoreCase(pb);
                    }
                    return da ? -1 : 1;
                }
            });
            for (WorkspaceItemDto item : items) {
                String path = item.path.replace('\\', '/');
                String[] parts = path.split("/");
                StringBuilder acc = new StringBuilder();
                TreeItem<ExplorerEntry> parent = root;
                for (int i = 0; i < parts.length; i++) {
                    String part = parts[i];
                    if (acc.length() > 0) acc.append("/");
                    acc.append(part);
                    String key = acc.toString();
                    boolean last = (i == parts.length - 1);
                    boolean isDir = "directory".equals(item.type) || "folder".equals(item.type);
                    boolean leafFile = last && !isDir;

                    TreeItem<ExplorerEntry> node = dirs.get(key);
                    if (node == null) {
                        if (leafFile) {
                            node = new TreeItem<ExplorerEntry>(new ExplorerEntry(part, "file"));
                            parent.getChildren().add(node);
                        } else {
                            node = new TreeItem<ExplorerEntry>(new ExplorerEntry(part, "directory"));
                            node.setExpanded(false);
                            dirs.put(key, node);
                            parent.getChildren().add(node);
                        }
                    } else {
                        // se veio como dir antes e agora sabemos que ? dir, mant?m; se arquivo, n?o substitui
                        if (!leafFile && node.getValue() != null && !"directory".equals(node.getValue().type)) {
                            node.setValue(new ExplorerEntry(part, "directory"));
                        }
                    }
                    parent = node;
                }
            }
            double scrollBefore = explorerScrollPos();
            java.util.Set<String> expanded = collectExpandedExplorerPaths();
            explorer.setRoot(root);
            restoreExpandedExplorerPaths(root, expanded);
            applyExplorerFilter();
            updateExplorerContentWidth(items);
            restoreExplorerScroll(scrollBefore);
            log("[workspace] " + items.size() + " itens carregados.");
            if (!workspaceRefreshSilent) status(items.isEmpty() ? "Workspace aberto (vazio)" : "Workspace carregado (" + items.size() + " itens)");
            String wr = getCurrentWorkspaceRootCached();
            if (wr != null && !wr.isEmpty() && workspaceLabel != null) workspaceLabel.setText(wr);
            updateProjectTitle();
            workspaceRefreshInFlight = false;
        }, err -> {
            if (epoch != workspaceEpoch) return;
            workspaceRefreshInFlight = false;
            String msg = err == null ? "Erro desconhecido" : (err.getMessage() == null ? err.toString() : err.getMessage());
            log("[erro workspace] " + msg);
            if (!workspaceRefreshSilent) status("Falha ao carregar workspace");
            if (!workspaceRefreshSilent) {
                showError("Erro ao carregar workspace", msg + "\n\nDica: confirme se o backend est\u00e1 rodando e se a pasta existe.");
            }
        });
    }

    /** Recarrega do disco apenas as abas ja abertas que a IA modificou. */
    private void reloadOpenTabsForPaths(List<String> paths) {
        if (paths == null || editorTabs == null) return;
        for (String p : paths) {
            if (p == null) continue;
            final String norm = p.replace('\\', '/');
            boolean isOpen = false;
            for (Tab tab : editorTabs.getTabs()) {
                Object ud = tab.getUserData();
                if (ud instanceof String && ((String) ud).replace('\\', '/').equals(norm)) {
                    isOpen = true;
                    break;
                }
            }
            if (isOpen) openFileInEditor(norm);
        }
    }

    private void openFileInEditor(final String path) {
        openFileInEditorAtLine(path, 0);
    }

    /** Abre um arquivo no editor e posiciona o cursor na linha informada (1-based). */
    private void openFileAtLine(final String path, final int line) {
        openFileInEditorAtLine(path, line);
    }

    /**
     * Resolve um caminho citado pela IA contra a listagem real do workspace.
     * 'login.xhtml' -> 'WebContent/login.xhtml' quando existe um unico match.
     * Retorna null quando ambiguo (os candidatos sao preenchidos em candidatesOut).
     */
    private String resolveWorkspacePath(String requested, List<String> candidatesOut) {
        if (requested == null) return null;
        String norm = requested.replace('\\', '/').trim();
        if (norm.isEmpty()) return null;
        List<WorkspaceItemDto> items = lastWorkspaceItems;
        if (items == null || items.isEmpty()) return norm; // sem listagem: tenta como veio

        String lower = norm.toLowerCase(Locale.ROOT);
        for (WorkspaceItemDto it : items) {
            if (it == null || it.path == null || !"file".equals(it.type)) continue;
            String p = it.path.replace('\\', '/');
            if (p.equalsIgnoreCase(norm)) return p; // caminho exato: preserva o case real
        }

        List<String> matches = new ArrayList<String>();
        for (WorkspaceItemDto it : items) {
            if (it == null || it.path == null || !"file".equals(it.type)) continue;
            String p = it.path.replace('\\', '/');
            if (p.toLowerCase(Locale.ROOT).endsWith("/" + lower)) matches.add(p);
        }
        if (matches.size() == 1) return matches.get(0);
        if (matches.size() > 1) {
            if (candidatesOut != null) {
                Collections.sort(matches);
                candidatesOut.addAll(matches);
            }
            return null;
        }
        return norm; // nao encontrado: mantem o comportamento anterior
    }

    private void openFileInEditorAtLine(final String path, final int line) {
        final String requested = path == null ? "" : path.replace('\\', '/').trim();
        if (requested.isEmpty()) return;
        List<String> candidates = new ArrayList<String>();
        String resolvedPath = resolveWorkspacePath(requested, candidates);
        if (resolvedPath == null) {
            showInfo("O caminho '" + requested + "' e ambiguo. Candidatos:\n" + String.join("\n", candidates)
                    + "\n\nUse o caminho completo.");
            return;
        }
        final String safePath = resolvedPath;
        // Se a aba ja esta aberta, nao recarrega do disco (preserva edicoes nao salvas).
        if (editorTabs != null) {
            for (Tab tab : editorTabs.getTabs()) {
                if (safePath.equals(tab.getUserData())) {
                    editorTabs.getSelectionModel().select(tab);
                    if (line > 0) goToEditorLine(safePath, line);
                    status("Aberto: " + safePath + (line > 0 ? " (linha " + line + ")" : ""));
                    log("[aberto] " + safePath + " (aba existente)");
                    return;
                }
            }
        }
        final int epoch = workspaceEpoch;
        log("[abrir] " + safePath);
        runAsync("Abrindo " + safePath + "...", new Task<String>() {
            @Override protected String call() throws Exception {
                // limite defensivo para evitar OOM/travamento com logs grandes
                return httpGetLimited(apiBase() + "/workspace/file?path=" + urlEnc(safePath), true, 1024 * 1024);
            }
        }, result -> {
            if (epoch != workspaceEpoch) return;
            try {
                String content = extractJsonString(result, "content");
                if (content == null) {
                    // fallback: se JSON veio truncado pelo limite, tenta extrair campo content de forma bruta
                    content = extractJsonStringLoose(result, "content");
                }
                if (content == null) content = "";
                // Protecao: arquivos muito grandes (ex.: .log) podem travar o WebView/editor.
                final int MAX_EDITOR_CHARS = 300_000;
                boolean truncated = false;
                if (content.length() > MAX_EDITOR_CHARS) {
                    content = content.substring(0, MAX_EDITOR_CHARS)
                            + "\n\n[... arquivo grande truncado para exibicao na IDE (" + MAX_EDITOR_CHARS + " chars) ...]\n";
                    truncated = true;
                }
                openTab(safePath, content);
                if (line > 0) goToEditorLine(safePath, line);
                status((truncated ? "Aberto (parcial): " : "Aberto: ") + safePath + (line > 0 ? " (linha " + line + ")" : ""));
                log("[aberto] " + safePath + (truncated ? " (truncado)" : ""));
            } catch (Throwable ex) {
                log("[erro abrir/render] " + ex.getMessage());
                showError("Erro ao abrir arquivo", safePath + "\n\nFalha ao renderizar no editor: " + ex.getMessage());
            }
        }, err -> {
            if (epoch != workspaceEpoch) return;
            String msg = err == null || err.getMessage() == null ? "erro desconhecido" : err.getMessage();
            log("[erro abrir] " + msg);
            if (msg.contains("404") || msg.toLowerCase(Locale.ROOT).contains("not found")) {
                showError("Arquivo nao encontrado",
                        "'" + safePath + "' nao existe no workspace aberto.\n\n"
                        + "Confira o caminho no explorador ou peca a IA para localizar o arquivo.");
            } else {
                showError("Erro ao abrir arquivo", safePath + "\n\n" + msg);
            }
        });
    }

    /** Posiciona o cursor e rola o editor até a linha indicada (1-based). */
    private void goToEditorLine(String path, int line) {
        if (line <= 0 || editorTabs == null) return;
        for (Tab tab : editorTabs.getTabs()) {
            if (path.equals(tab.getUserData())) {
                EditorWidget w = findEditorWidget(tab);
                if (w != null) {
                    // se estiver em preview MD, volta ao editor para posicionar no codigo
                    if (w.markdown && w.markdownPreviewMode) setMarkdownPreviewMode(w, false);
                    if (w.ready) {
                        try { w.engine.executeScript("window.__gotoLine(" + line + ");"); } catch (Exception ignored) {}
                    } else {
                        w.pendingLine = line;
                    }
                }
                return;
            }
        }
    }

    private void openTab(String path, String content) {
        if (path != null && !path.trim().isEmpty()) saveRecent(path);
        content = normalizeNewlines(content);
        if (content.length() > 400_000) {
            content = content.substring(0, 400_000) + "\n\n[... arquivo grande truncado para exibicao ...]\n";
        }
        for (Tab tab : editorTabs.getTabs()) {
            if (path.equals(tab.getUserData())) {
                editorTabs.getSelectionModel().select(tab);
                EditorWidget w = findEditorWidget(tab);
                if (w != null) {
                    setEditorText(w, content);
                    syncCaretFromEditor(w);
                }
                updateChatContextChip();
                updateCursorForWidget(w);
                return;
            }
        }
        EditorWidget widget = createEditorWidget(path, content == null ? "" : content);
        widget.webView.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.S && e.isControlDown()) { saveCurrentTab(); e.consume(); }
            if (e.getCode() == KeyCode.I && e.isControlDown()) { runCodeInsight(); e.consume(); }
        });

        HBox tabTools = new HBox(6, widget.viewModeBtn);
        tabTools.setAlignment(Pos.CENTER_RIGHT);
        tabTools.setPadding(new Insets(4, 8, 4, 8));
        tabTools.setStyle("-fx-background-color: transparent;");

        BorderPane wrap = new BorderPane(widget.stack);
        wrap.setTop(tabTools);
        wrap.setPadding(Insets.EMPTY);
        wrap.setUserData(widget);

        Tab tab = new Tab(shortName(path), wrap);
        tab.setUserData(path);
        tab.setTooltip(new Tooltip(path));
        tab.setOnSelectionChanged(e -> {
            if (tab.isSelected()) {
                updateChatContextChip();
                EditorWidget selectedWidget = findEditorWidget(tab);
                if (selectedWidget != null) {
                    syncEditorDirtyState(selectedWidget);
                    updateTabDirtyIndicator(selectedWidget);
                }
                syncCaretFromEditor(selectedWidget);
                updateCursorForWidget(selectedWidget);
            }
        });
        editorTabs.getTabs().add(tab);
        editorTabs.getSelectionModel().select(tab);
        updateChatContextChip();
        updateCursorForWidget(widget);
    }

    private EditorWidget findEditorWidget(Tab tab) {
        if (tab == null) return null;
        Node content = tab.getContent();
        if (content instanceof BorderPane) {
            Object ud = ((BorderPane) content).getUserData();
            if (ud instanceof EditorWidget) return (EditorWidget) ud;
        }
        return null;
    }

    private TextArea findTextArea(Tab tab) {
        // Mantido por compatibilidade (editor principal agora usa WebView)
        if (tab == null) return null;
        if (tab.getContent() instanceof TextArea) return (TextArea) tab.getContent();
        if (tab.getContent() instanceof BorderPane) {
            BorderPane bp = (BorderPane) tab.getContent();
            if (bp.getCenter() instanceof TextArea) return (TextArea) bp.getCenter();
        }
        return null;
    }

    private void setEditorText(EditorWidget widget, String text) {
        if (widget == null) return;
        widget.lastText = normalizeNewlines(text);
        widget.originalText = widget.lastText;
        widget.currentText = widget.lastText;
        widget.dirty = false;
        if (widget.ready) {
            try { widget.engine.executeScript("window.__setText(" + jsString(widget.lastText) + ");"); }
            catch (Exception e) { log("[editor] falha ao atualizar texto: " + e.getMessage()); }
        }
        if (widget.markdown && widget.markdownPreviewMode) refreshMarkdownPreview(widget);
        updateTabDirtyIndicator(widget);
    }

    private String getEditorText(EditorWidget widget) {
        if (widget == null) return "";
        if (widget.ready) {
            try {
                Object v = widget.engine.executeScript("window.__getText()");
                if (v != null) {
                    widget.currentText = String.valueOf(v);
                    return widget.currentText;
                }
            } catch (Exception ignored) {}
        }
        return widget.currentText == null ? "" : widget.currentText;
    }

    private void updateTabDirtyIndicator(EditorWidget widget) {
        if (widget == null || editorTabs == null) return;
        for (Tab tab : editorTabs.getTabs()) {
            if (widget.path != null && widget.path.equals(tab.getUserData())) {
                String base = shortName(widget.path);
                String title = widget.dirty ? base + " \u25CF" : base;
                if (!title.equals(tab.getText())) tab.setText(title);
                tab.getStyleClass().removeAll("editor-tab-dirty");
                if (widget.dirty && !tab.getStyleClass().contains("editor-tab-dirty")) {
                    tab.getStyleClass().add("editor-tab-dirty");
                }
                return;
            }
        }
    }

    private void syncEditorDirtyState(EditorWidget widget) {
        if (widget == null) return;
        String current = normalizeNewlines(getEditorText(widget));
        String original = normalizeNewlines(widget.originalText == null ? "" : widget.originalText);
        boolean dirty = !current.equals(original);
        if (dirty != widget.dirty) {
            widget.dirty = dirty;
        }
    }

    private String getEditorSelection(EditorWidget widget) {
        if (widget == null) return null;
        if (widget.ready) {
            try {
                Object v = widget.engine.executeScript("window.__getSelection()");
                if (v != null) {
                    String s = String.valueOf(v);
                    widget.selectedText = s;
                    return (s != null && !s.isEmpty()) ? s : null;
                }
            } catch (Exception ignored) {}
        }
        String s = widget.selectedText;
        return (s != null && !s.isEmpty()) ? s : null;
    }

    private String shortName(String path) {
        int i = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        return i >= 0 ? path.substring(i + 1) : path;
    }

    private String getCurrentPath() {
        Tab tab = editorTabs.getSelectionModel().getSelectedItem();
        if (tab != null && tab.getUserData() instanceof String) return (String) tab.getUserData();
        return null;
    }

    private String getSelectedEditorText() {
        Tab tab = editorTabs.getSelectionModel().getSelectedItem();
        EditorWidget w = findEditorWidget(tab);
        if (w != null) return getEditorSelection(w);
        TextArea area = findTextArea(tab);
        if (area == null) return null;
        String sel = area.getSelectedText();
        return (sel != null && !sel.isEmpty()) ? sel : null;
    }

    private String getCurrentEditorText() {
        Tab tab = editorTabs.getSelectionModel().getSelectedItem();
        EditorWidget w = findEditorWidget(tab);
        if (w != null) return getEditorText(w);
        TextArea area = findTextArea(tab);
        if (area == null) return null;
        return area.getText();
    }

    private void saveCurrentTab() {
        final String path = getCurrentPath();
        if (path == null) { showInfo("Nenhum arquivo de workspace aberto para salvar."); return; }
        final Tab tab = editorTabs.getSelectionModel().getSelectedItem();
        final EditorWidget widget = findEditorWidget(tab);
        final TextArea area = findTextArea(tab);
        if (widget == null && area == null) return;
        final String content = widget != null ? getEditorText(widget) : area.getText();
        runAsync("Salvando " + path + "...", new Task<String>() {
            @Override protected String call() throws Exception {
                String json = "{\"path\":" + jsonQuote(path) + ",\"content\":" + jsonQuote(content) + "}";
                return httpSend(apiBase() + "/workspace/file", "POST", json, true);
            }
        }, result -> {
            status("Salvo: " + path); log("[salvo] " + path);
            if (widget != null) { widget.originalText = content; widget.dirty = false; updateTabDirtyIndicator(widget); }
            refreshWorkspace();
        }, err -> showError("Erro ao salvar", err.getMessage()));
    }

    private void closeCurrentTab() {
        Tab tab = editorTabs.getSelectionModel().getSelectedItem();
        if (tab != null && tab.isClosable()) editorTabs.getTabs().remove(tab);
    }

    private void createNewFile() {
        TextInputDialog d = new TextInputDialog("src/Main.java");
        d.setTitle("Novo arquivo");
        d.setHeaderText("Caminho do arquivo (relativo ao workspace)");
        d.setContentText("Path:");
        Optional<String> r = d.showAndWait();
        if (!r.isPresent()) return;
        final String path = r.get().trim().replace('\\', '/');
        if (path.isEmpty()) return;
        runAsync("Criando arquivo...", new Task<String>() {
            @Override protected String call() throws Exception {
                String json = "{\"path\":" + jsonQuote(path) + ",\"content\":" + jsonQuote("") + "}";
                return httpSend(apiBase() + "/workspace/file", "POST", json, true);
            }
        }, result -> { refreshWorkspace(); openFileInEditor(path); }, err -> showError("Erro ao criar arquivo", err.getMessage()));
    }

    private void createNewFolder() {
        TextInputDialog d = new TextInputDialog("nova-pasta");
        d.setTitle("Nova pasta");
        d.setHeaderText("A pasta sera criada com um arquivo .keep");
        d.setContentText("Pasta:");
        Optional<String> r = d.showAndWait();
        if (!r.isPresent()) return;
        final String folder = r.get().trim().replace('\\', '/');
        if (folder.isEmpty()) return;
        runAsync("Criando pasta...", new Task<String>() {
            @Override protected String call() throws Exception {
                String json = "{\"path\":" + jsonQuote(folder + "/.keep") + ",\"content\":" + jsonQuote("") + "}";
                return httpSend(apiBase() + "/workspace/file", "POST", json, true);
            }
        }, result -> refreshWorkspace(), err -> showError("Erro ao criar pasta", err.getMessage()));
    }

    private void renameSelected() {
        TreeItem<ExplorerEntry> sel = explorer.getSelectionModel().getSelectedItem();
        if (sel == null || sel.getParent() == null) return;
        final String oldPath = treePath(sel);
        TextInputDialog d = new TextInputDialog(oldPath);
        d.setTitle("Renomear");
        d.setHeaderText("Novo caminho (relativo ao workspace)");
        d.setContentText("Novo path:");
        Optional<String> r = d.showAndWait();
        if (!r.isPresent()) return;
        final String newPath = r.get().trim().replace('\\', '/');
        if (newPath.isEmpty() || newPath.equals(oldPath)) return;
        runAsync("Renomeando...", new Task<String>() {
            @Override protected String call() throws Exception {
                String json = "{\"oldPath\":" + jsonQuote(oldPath) + ",\"newPath\":" + jsonQuote(newPath) + "}";
                return httpSend(apiBase() + "/workspace/rename", "POST", json, true);
            }
        }, result -> { refreshWorkspace(); log("[rename] " + oldPath + " -> " + newPath); }, err -> showError("Erro ao renomear", err.getMessage()));
    }

    private void deleteSelected() {
        TreeItem<ExplorerEntry> sel = explorer.getSelectionModel().getSelectedItem();
        if (sel == null || sel.getParent() == null) return;
        final String path = treePath(sel);
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION, "Mover para lixeira\n" + path, ButtonType.OK, ButtonType.CANCEL);
        confirm.setHeaderText("Confirmar remocao");
        Optional<ButtonType> r = confirm.showAndWait();
        if (!r.isPresent() || r.get() != ButtonType.OK) return;
        runAsync("Removendo...", new Task<String>() {
            @Override protected String call() throws Exception {
                String json = "{\"path\":" + jsonQuote(path) + "}";
                return httpSend(apiBase() + "/workspace/remove", "POST", json, true);
            }
        }, result -> { refreshWorkspace(); log("[lixeira] " + path); }, err -> showError("Erro ao remover", err.getMessage()));
    }

    // --------------------- Chat (Ollama via backend) ---------------------

    private void loadChatHistoryFromBackend() {
        runAsync("Carregando hist\u00f3rico...", new Task<String>() {
            @Override protected String call() throws Exception { return httpGet(apiBase() + "/history", true); }
        }, result -> {
            if (result == null || result.trim().isEmpty()) return;
            java.util.regex.Matcher m = Pattern.compile("\"id\"\\s*:\\s*\"([^\"]*)\"").matcher(result);
            if (m.find()) {
                final String id = m.group(1);
                chatHistoryId = id;
                loadConversationMessages(id);
            }
        }, err -> log("[history load] " + err.getMessage()));
    }

    private void loadConversationMessages(final String id) {
        runAsync("Carregando conversa...", new Task<String>() {
            @Override protected String call() throws Exception {
                return httpGet(apiBase() + "/history/" + urlEnc(id), true);
            }
        }, result -> {
            if (result == null || result.trim().isEmpty()) return;
            List<String[]> msgs = parseHistoryMessages(result);
            for (String[] msg : msgs) {
                Map<String, String> map = new HashMap<String, String>();
                map.put("role", msg[0]);
                map.put("content", msg[1]);
                conversation.add(map);
                if ("user".equals(msg[0])) addUserMessage(msg[1]);
                else if ("assistant".equals(msg[0])) addAssistantMessage(msg[1], null);
            }
        }, err -> log("[history load] " + err.getMessage()));
    }

    private List<String[]> parseHistoryMessages(String json) {
        List<String[]> out = new ArrayList<String[]>();
        if (json == null) return out;
        Pattern p = Pattern.compile("\\{\\s*\"role\"\\s*:\\s*\"(\\w+)\"\\s*,\\s*\"content\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"\\s*\\}");
        Matcher m = p.matcher(json);
        while (m.find()) {
            out.add(new String[]{m.group(1), unescapeJsonString(m.group(2))});
        }
        return out;
    }

    private void persistChatHistory() {
        if (conversation.isEmpty()) return;
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < conversation.size(); i++) {
            if (i > 0) json.append(",");
            Map<String, String> msg = conversation.get(i);
            json.append("{\"role\":").append(jsonQuote(msg.get("role")))
                .append(",\"content\":").append(jsonQuote(msg.get("content"))).append("}");
        }
        json.append("]");
        final String payload = json.toString();
        final String id = chatHistoryId;
        runAsync("Salvando hist\u00f3rico...", new Task<String>() {
            @Override protected String call() throws Exception {
                return httpSend(apiBase() + "/history/" + urlEnc(id), "POST", payload, true);
            }
        }, result -> log("[history] salvo"), err -> log("[history] erro: " + err.getMessage()));
    }

    /** Historico recente como array JSON de mensagens {role, content}, sem misturar no prompt. */
    private String buildConversationMessagesJson() {
        StringBuilder json = new StringBuilder("[");
        int start = Math.max(0, conversation.size() - 12);
        for (int i = start; i < conversation.size(); i++) {
            if (i > start) json.append(",");
            Map<String, String> msg = conversation.get(i);
            String role = "assistant".equals(msg.get("role")) ? "assistant" : "user";
            json.append("{\"role\":").append(jsonQuote(role))
                .append(",\"content\":").append(jsonQuote(msg.get("content"))).append("}");
        }
        return json.append("]").toString();
    }

    /** True quando as ferramentas de escrita da IA ja alteraram arquivos nesta requisicao. */
    private volatile boolean streamAppliedChanges = false;

    /**
     * Le o modo selecionado no combo (estilo TRAE) e traduz para o valor enviado
     * ao backend: "chat" (sem ferramentas), "agent" (executa) ou "architect" (so planeja/le).
     */
    private String selectedMode() {
        String v = modeSelector == null || modeSelector.getValue() == null ? "Agent" : modeSelector.getValue();
        if ("Chat".equals(v)) return "chat";
        if ("Arquiteto".equals(v)) return "architect";
        return "agent";
    }

    private void cancelRunningChat() {
        final Task<String> t = chatTask;
        final java.net.HttpURLConnection c = activeChatConnection;
        chatTask = null;
        activeChatConnection = null;
        if (t != null && t.isRunning()) {
            try { t.cancel(true); } catch (Exception ignored) {}
        }
        // disconnect() pode bloquear; nunca executar na thread da UI.
        if (c != null) {
            Thread d = new Thread(new Runnable() {
                @Override public void run() {
                    try { c.disconnect(); } catch (Exception ignored) {}
                }
            }, "chat-disconnect");
            d.setDaemon(true);
            d.start();
        }
        hideTyping();
        removeStreamingRowIfAny();
        setSendButtonState(false);
        if (sendButton != null) {
            sendButton.setDisable(promptArea == null || promptArea.getText() == null || promptArea.getText().trim().isEmpty());
        }
    }

    private void sendChat() {
        // Se ja ha uma requisicao em andamento, o botao funciona como "Cancelar".
        if (chatTask != null && chatTask.isRunning()) {
            cancelRunningChat();
            status("Geracao cancelada");
            return;
        }
        final String prompt = promptArea.getText() == null ? "" : promptArea.getText().trim();
        if (prompt.isEmpty()) {
            status("Digite um prompt para enviar");
            promptArea.requestFocus();
            return;
        }
        final String model = modelBox.getValue() != null ? modelBox.getValue().trim() : DEFAULT_MODEL;
        // Contexto automatico (estilo TRAE): arquivo aberto e selecao sempre entram no prompt.
        final String currentPath = getCurrentPath();
        final String currentContent = getCurrentEditorText();
        final String selected = getSelectedEditorText();
        final String rootCached = currentWorkspaceRoot;
        chatChangedPaths = new ArrayList<String>();
        streamAppliedChanges = false;
        activityAutoOpened = false;
        activityThinkingEntry = null;
        activityThinkingLine = null;
        activityThinkingBuffer.setLength(0);
        // mantem o tamanho do campo estavel (nao encolhe apos envio)
        addUserMessage(prompt);
        promptArea.clear();
        promptArea.setPrefRowCount(1);
        showStreamingAssistant();
        status("Consultando Ollama (" + model + ")...");
        log("[chat] modelo=" + model + " prompt=" + oneLine(prompt));

        Map<String, String> userMsg = new HashMap<String, String>();
        userMsg.put("role", "user");
        userMsg.put("content", prompt);
        conversation.add(userMsg);

        final Task<String> task = new Task<String>() {
            @Override protected String call() throws Exception {
                String workspaceContext = buildWorkspaceContext(apiBase(), apiKey(), rootCached, currentPath, currentContent, selected);
                StringBuilder sys = new StringBuilder(SYSTEM_PROMPT);
                sys.append("\n\n").append(chatLanguageInstruction());
                if (workspaceContext != null && !workspaceContext.trim().isEmpty()) {
                    sys.append("\n\n=== CONTEXTO DO PROJETO (IDE) ===\n").append(workspaceContext);
                }
                // Contrato limpo: 'prompt' contem APENAS a pergunta atual e o historico vai
                // em 'messages' com papéis separados. Antes, o historico era concatenado no
                // prompt e o modelo repetia a resposta anterior para qualquer pergunta.
                final String mode = selectedMode();
                String payload = "{"
                        + "\"model\":" + jsonQuote(model) + ","
                        + "\"prompt\":" + jsonQuote(prompt) + ","
                        + "\"messages\":" + buildConversationMessagesJson() + ","
                        + "\"system\":" + jsonQuote(sys.toString()) + ","
                        + "\"currentPath\":" + jsonQuote(currentPath) + ","
                        + "\"currentContent\":" + jsonQuote(currentContent) + ","
                        + "\"selection\":" + jsonQuote(selected) + ","
                        + "\"workspaceRoot\":" + jsonQuote(rootCached) + ","
                        + "\"mode\":" + jsonQuote(mode)
                        + "}";

                // Try streaming endpoint first; fallback to /chat (somente no modo conversa).
                final boolean agentMode = !"chat".equals(mode);
                try {
                    return streamChatRequest(payload, agentMode ? "/agent/stream" : "/chat/stream");
                } catch (Exception streamErr) {
                    if (agentMode) throw streamErr;
                    if (streamAppliedChanges) {
                        // Ferramentas de escrita ja alteraram arquivos: reenviar para /chat
                        // reexecutaria as acoes e causaria efeitos duplicados. Propaga o erro.
                        throw streamErr;
                    }
                    log("[chat] stream falhou, fallback /chat: " + streamErr.getMessage());
                    String json = httpSend(apiBase() + "/chat", "POST", payload, true);
                    return extractJsonString(json, "response");
                }
            }
        };
        chatTask = task;
        setSendButtonState(true);
        sendButton.setDisable(false);
        task.setOnSucceeded(e -> {
            setSendButtonState(false);
            sendButton.setDisable(promptArea.getText() == null || promptArea.getText().trim().isEmpty());
            chatTask = null;
            hideTyping();
            String response = task.getValue();
            if (response == null || response.trim().isEmpty()) response = "(resposta vazia)";
            Map<String, String> assistantMsg = new HashMap<String, String>();
            assistantMsg.put("role", "assistant");
            assistantMsg.put("content", response);
            conversation.add(assistantMsg);
            finishStreaming(response, extractCommandsFromText(response));
            persistChatHistory();
            List<String> changed = chatChangedPaths;
            if (changed != null && !changed.isEmpty()) {
                refreshWorkspace(true);
                reloadOpenTabsForPaths(changed);
                status("Workspace atualizado pela IA (" + changed.size() + " item(ns))");
                log("[chat] IA alterou: " + changed);
            } else {
                status("Resposta recebida");
            }
            log("[chat] resposta recebida (" + response.length() + " chars)");
        });
        task.setOnCancelled(e -> {
            setSendButtonState(false);
            sendButton.setDisable(promptArea.getText() == null || promptArea.getText().trim().isEmpty());
            chatTask = null;
            hideTyping();
            removeStreamingRowIfAny();
            status("Geracao cancelada");
        });
        task.setOnFailed(e -> {
            setSendButtonState(false);
            sendButton.setDisable(promptArea.getText() == null || promptArea.getText().trim().isEmpty());
            chatTask = null;
            hideTyping();
            removeStreamingRowIfAny();
            Throwable ex = task.getException();
            String msg = ex == null ? "erro desconhecido" : ex.getMessage();
            addAssistantMessage("Nao foi possivel obter resposta do assistente.\n\n" + msg + "\n\nVerifique se o backend esta rodando, se o Ollama esta ativo e se o modelo selecionado esta instalado.", Collections.<String>emptyList());
            status("Falha no chat");
            log("[erro chat] " + msg);
        });
        Thread t = new Thread(task, "chat-task");
        t.setDaemon(true);
        t.start();
    }

    private void removeStreamingRowIfAny() {
        stopThinkingAnimation();
        if (streamRenderThrottle != null) {
            try { streamRenderThrottle.stop(); } catch (Exception ignored) {}
            streamRenderThrottle = null;
        }
        chatStreamingBuffer.setLength(0);
        if (chatMessages != null && chatStreamingRow != null) {
            chatMessages.getChildren().remove(chatStreamingRow);
        }
        chatStreamingRow = null;
        chatStreamingLabel = null;
        chatStreamingBox = null;
        streamingStarted = false;
    }

    private String streamChatRequest(String payload, String endpoint) throws Exception {
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new URL(apiBase() + endpoint).openConnection();
        activeChatConnection = conn;
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(10000);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Accept", "text/event-stream");
        conn.setRequestProperty("X-API-KEY", apiKey());
        conn.setReadTimeout(500); // permite checar o cancelamento a cada ~500ms
        byte[] bytes = payload.getBytes("UTF-8");
        OutputStream os = conn.getOutputStream();
        try { os.write(bytes); } finally { os.close(); }
        int code = conn.getResponseCode();
        InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        if (is == null) throw new IOException("HTTP " + code);
        BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"));
        final StringBuilder full = new StringBuilder();
        String finalFromDone = null;
        try {
            String line;
            String eventName = null;
            StringBuilder dataBuf = new StringBuilder();
            // Timeout curto no read: permite que o loop verifique o interrupt
            // (cancelamento) em vez de travar em readLine() indefinidamente.
            while (true) {
                String ln;
                try {
                    ln = br.readLine();
                } catch (java.net.SocketTimeoutException e) {
                    if (Thread.currentThread().isInterrupted()) {
                        try { conn.disconnect(); } catch (Exception ignored) {}
                        break;
                    }
                    continue;
                } catch (java.io.IOException e) {
                    if (Thread.currentThread().isInterrupted()) {
                        break;
                    }
                    throw e;
                }
                if (ln == null) break;
                line = ln;
                if (Thread.currentThread().isInterrupted()) {
                    try { conn.disconnect(); } catch (Exception ignored) {}
                    break;
                }
                if (line.startsWith("event:")) {
                    eventName = line.substring(6).trim();
                    continue;
                }
                if (line.startsWith("data:")) {
                    // O backend (Spring SseEmitter) escreve "data:<conteudo>" SEM espaco
                    // separador. Por isso NAO removemos um espaco inicial: ele faz parte
                    // do token e remove-lo apagava os espacos entre as palavras.
                    String v = line.substring(5);
                    if (dataBuf.length() > 0) dataBuf.append("\n");
                    dataBuf.append(v);
                    continue;
                }
                if (line.trim().isEmpty()) {
                    // dispatch event
                    String data = dataBuf.toString();
                    if ("token".equals(eventName)) {
                        String token = unescapeSseData(data);
                        full.append(token);
                        final String tkn = token;
                        Platform.runLater(() -> appendStreamingToken(tkn));
                    } else if ("error".equals(eventName)) {
                        throw new IOException(unescapeSseData(data));
                    } else if ("tool".equals(eventName)) {
                        String changed = unescapeSseData(data);
                        if (changed != null && !changed.trim().isEmpty()) {
                            final String value = changed.trim();
                            if (value.startsWith("open:")) {
                                final String openPath = value.substring(5);
                                final String openName = openPath.substring(openPath.lastIndexOf('/') + 1);
                                Platform.runLater(() -> {
                                    openFileInEditor(openPath);
                                    setThinkingActivity("abrindo " + openName);
                                });
                            } else if (value.startsWith("proposal:")) {
                                final String proposalId = value.substring("proposal:".length());
                                // Houve efeito colateral (proposta criada): nao reenviar ao /chat.
                                streamAppliedChanges = true;
                                Platform.runLater(() -> {
                                    setThinkingActivity("preparando alteracao para revisao");
                                    showProposalReview(proposalId);
                                });
                            } else {
                                chatChangedPaths.add(value);
                                streamAppliedChanges = true;
                                final String fileName = value.substring(value.lastIndexOf('/') + 1);
                                Platform.runLater(() -> setThinkingActivity("alterando " + fileName));
                            }
                        }
                    } else if ("status".equals(eventName)) {
                        String s = unescapeSseData(data);
                        if (s != null && !s.isEmpty()) {
                            final String statusText = s;
                            Platform.runLater(() -> showChatStatus(statusText));
                            recordActivity("status", s);
                        }
                    } else if ("thinking".equals(eventName)) {
                        recordThinking(unescapeSseData(data));
                    } else if ("tool_call".equals(eventName)) {
                        final String toolName = extractJsonString(data, "tool");
                        final String args = extractJsonString(data, "detail");
                        maybeAutoOpenActivity();
                        recordActivity("ferramenta",
                                (toolName == null ? "?" : toolName) +
                                        (args == null || args.trim().isEmpty() ? "" : "  " + args.trim()));
                    } else if ("tool_result".equals(eventName)) {
                        final String toolName = extractJsonString(data, "tool");
                        final String result = extractJsonString(data, "detail");
                        recordActivity("resultado",
                                (toolName == null ? "?" : toolName) + " -> " + firstLineOf(result));
                    } else if ("file_changed".equals(eventName)) {
                        String path = unescapeSseData(data);
                        if (path != null && !path.trim().isEmpty()) {
                            recordActivity("arquivo", path.trim());
                        }
                    } else if ("test_result".equals(eventName)) {
                        String summary = unescapeSseData(data);
                        if (summary != null && !summary.trim().isEmpty()) {
                            recordActivity("validacao", summary.trim());
                        }
                    } else if ("approval_required".equals(eventName)) {
                        String proposalId = unescapeSseData(data);
                        recordActivity("aprovacao",
                                "Alteracao aguardando aprovacao" +
                                        (proposalId == null || proposalId.trim().isEmpty() ? "" : " (" + proposalId.trim() + ")"));
                    } else if ("todo".equals(eventName)) {
                        // Plano vivo (ferramenta todo_write), no estilo do TRAE.
                        String todos = unescapeSseData(data);
                        if (todos != null && !todos.trim().isEmpty()) {
                            maybeAutoOpenActivity();
                            recordActivity("plano", todos.trim());
                        }
                    } else if ("done".equals(eventName)) {
                        // O backend envia o texto final autoritativo: usa-o (corrige eventuais
                        // tokens parciais/JSON vazados ao longo do stream).
                        String d = unescapeSseData(data);
                        if (d != null && !d.isEmpty()) finalFromDone = d;
                        break;
                    }
                    eventName = null;
                    dataBuf.setLength(0);
                }
            }
        } finally {
            activeChatConnection = null;
            try { br.close(); } catch (Exception ignored) {}
            try { conn.disconnect(); } catch (Exception ignored) {}
        }
        return (finalFromDone != null && !finalFromDone.isEmpty()) ? finalFromDone : full.toString();
    }

    private String unescapeSseData(String s) {
        if (s == null) return "";
        String t = s;
        // Suporta os dois formatos:
        // 1) JSON string (novo): "..."  (preserva espacos/newlines sem ambiguidade)
        // 2) Texto cru (legado):  ...   (pode incluir 1 espaco separador SSE no inicio)
        // Se vier " <quote>...<quote>" por causa do separador SSE opcional, remove so esse separador.
        if (t.length() >= 2 && t.charAt(0) == '"' && t.charAt(t.length() - 1) == '"') {
            return unescapeJsonString(t.substring(1, t.length() - 1));
        }
        if (t.length() >= 3 && t.charAt(0) == ' ' && t.charAt(1) == '"' && t.charAt(t.length() - 1) == '"') {
            return unescapeJsonString(t.substring(2, t.length() - 1));
        }
        // Legado (texto cru): remove no maximo 1 espaco separador SSE opcional.
        // (Nao usar trim: isso apagava espacos/tokens e colava as palavras.)
        // OBS: o backend atual envia JSON string; este caminho fica so por compatibilidade.
        if (t.startsWith(" ") && !t.startsWith("  ")) {
            // heuristica: um unico espaco inicial pode ser separador SSE; nao temos como distinguir
            // perfeitamente sem protocolo, mas o formato JSON acima elimina a ambiguidade.
            // Mantemos como-est? para nao reintroduzir o bug de colagem.
        }
        return t;
    }

    private List<String> extractCommandsFromText(String content) {
        List<String> commands = new ArrayList<String>();
        if (content == null) return commands;
        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile("```(?:cmd|shell|bash|sh|terminal)\\s*\\n(.*?)```", java.util.regex.Pattern.DOTALL);
        java.util.regex.Matcher matcher = pattern.matcher(content);
        while (matcher.find()) {
            String block = matcher.group(1).trim();
            String[] lines = block.split("\\n");
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i].trim();
                if (!line.isEmpty() && !line.startsWith("#")) commands.add(line);
            }
        }
        return commands;
    }

    /** Nome do projeto = ultimo segmento da pasta do workspace (ex.: C:\...\MeuProjeto -> MeuProjeto). */
    private String projectName(String root) {
        if (root == null) return "";
        String r = root.replace('\\', '/');
        while (r.endsWith("/")) r = r.substring(0, r.length() - 1);
        int i = r.lastIndexOf('/');
        String name = i >= 0 ? r.substring(i + 1) : r;
        return name == null ? "" : name.trim();
    }

    /** Reflete o nome do projeto aberto no titulo da janela e no chip de contexto (estilo TRAE). */
    private void updateProjectTitle() {
        String pname = projectName(currentWorkspaceRoot);
        if (ctxActiveLabel != null) {
            ctxActiveLabel.setText(pname.isEmpty() ? "\u25CE Sem projeto" : "\u25CE " + pname);
        }
        Stage st = primaryStage();
        if (st == null) return;
        st.setTitle(pname.isEmpty() ? "Noturno IDE" : "Noturno IDE \u2014 " + pname);
    }

    private String buildWorkspaceContext(String base, String key, String rootCached, String currentPath, String currentContent, String selected) {
        StringBuilder ctx = new StringBuilder();
        ctx.append("CONTEXTO DO PROJETO (IDE Noturno)\n");
        String root = rootCached;
        try {
            String rootJson = httpGetRaw(base + "/workspace/root", true, key);
            String r = extractJsonString(rootJson, "root");
            if (r != null && !r.isEmpty()) root = r;
        } catch (Exception ignored) {}
        if (root != null && !root.isEmpty()) {
            String name = projectName(root);
            if (!name.isEmpty()) ctx.append("Nome do projeto: ").append(name).append("\n");
            ctx.append("Pasta do workspace: ").append(root).append("\n");
        } else {
            ctx.append("Pasta do workspace: (não informada)\n");
        }

        // A estrutura do projeto deixa de vir como lista crua: o agente a descobre
        // com as ferramentas (list_dir, grep_search, view_file) e com a visao geral do backend.

        if (currentPath != null && !currentPath.isEmpty()) {
            ctx.append("\nArquivo aberto no editor: ").append(currentPath).append("\n");
            if (currentContent != null) {
                String content = currentContent;
                int maxChars = 12000;
                if (content.length() > maxChars) {
                    content = content.substring(0, maxChars) + "\n... [conteudo truncado, total " + currentContent.length() + " chars]";
                }
                ctx.append("Conteudo do arquivo aberto:\n```");
                ctx.append("\n").append(content).append("\n```\n");
            }
        } else {
            ctx.append("\nNenhum arquivo aberto no editor no momento.\n");
        }

        if (selected != null && !selected.trim().isEmpty()) {
            String sel = selected;
            if (sel.length() > 4000) sel = sel.substring(0, 4000) + "\n... [sele\u00e7\u00e3o truncada]";
            ctx.append("\nTrecho selecionado pelo usu\u00e1rio no editor:\n```\n").append(sel).append("\n```\n");
        }

        ctx.append("\nUse este contexto para responder sobre o projeto real. Se precisar de outro arquivo, descubra e leia você mesmo com as ferramentas; NUNCA peça o caminho ao usuário.");
        return ctx.toString();
    }

    private void copyLastAssistantReply() {
        for (int i = conversation.size() - 1; i >= 0; i--) {
            Map<String, String> m = conversation.get(i);
            if ("assistant".equals(m.get("role"))) { copyToClipboard(m.get("content")); status("Resposta copiada"); return; }
        }
        showInfo("N\u00e3o h\u00e1 resposta da IA para copiar.");
    }

    /** Texto simples da conversa, preservando o markdown original das respostas. */
    private String buildConversationTranscript() {
        if (conversation == null || conversation.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Map<String, String> m : conversation) {
            String role = "assistant".equals(m.get("role")) ? "IA" : "Você";
            sb.append("### ").append(role).append('\n');
            String content = m.get("content");
            sb.append(content == null ? "" : content).append("\n\n");
        }
        return sb.toString().trim();
    }

    private void copyFullConversation() {
        String transcript = buildConversationTranscript();
        if (transcript.isEmpty()) { showInfo("A conversa está vazia."); return; }
        copyToClipboard(transcript);
        status("Conversa copiada");
    }

    /** Abre a conversa em um campo selecionável: arraste para selecionar trechos e copie. */
    private void showChatTranscriptModal() {
        final String transcript = buildConversationTranscript();
        if (transcript.isEmpty()) { showInfo("A conversa está vazia."); return; }

        final Stage modal = new Stage();
        Stage owner = primaryStage();
        if (owner != null) modal.initOwner(owner);
        modal.initModality(Modality.NONE);
        styleModalStage(modal, "Selecionar e copiar conversa");

        Button copySelection = chatActionIcon(
                "M16 1H4c-1.1 0-2 .9-2 2v14h2V3h12V1zm3 4H8c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h11c1.1 0 2-.9 2-2V7c0-1.1-.9-2-2-2zm0 16H8V7h11v14z",
                "Copiar selecao (ou tudo, se nada estiver selecionado)",
                e -> {
                    String selectedText = transcriptArea.getSelectedText();
                    boolean partial = selectedText != null && !selectedText.trim().isEmpty();
                    copyToClipboard(partial ? selectedText : transcript);
                    status(partial ? "Trecho copiado" : "Conversa copiada");
                });

        HBox header = buildModalTitleBar(modal, "Selecionar e copiar conversa", copySelection);
        transcriptArea.setWrapText(true);
        transcriptArea.getStyleClass().add("chat-transcript");
        VBox.setVgrow(transcriptArea, Priority.ALWAYS);

        BorderPane root = new BorderPane();
        root.setTop(header);
        root.setCenter(transcriptArea);
        BorderPane.setMargin(transcriptArea, new Insets(12));
        root.setStyle("-fx-background-color: #121418;");

        Scene scene = new Scene(root, 900, 650);
        scene.getStylesheets().add(getClass().getResource("/style.css").toExternalForm());
        scene.setOnKeyPressed(e -> { if (e.getCode() == KeyCode.ESCAPE) modal.close(); });
        modal.setScene(scene);
        modal.show();
        transcriptArea.requestFocus();
    }

    // --------------------- Revisao de alteracoes propostas pela IA ---------------------

    private static final class ChangeProposalItem {
        final String proposalId;
        final String status;
        final String operation;
        final String path;
        final String newPath;
        final String createdAt;
        final int additions;
        final int deletions;

        ChangeProposalItem(String proposalId, String status, String operation, String path,
                           String newPath, String createdAt, int additions, int deletions) {
            this.proposalId = proposalId;
            this.status = status;
            this.operation = operation;
            this.path = path;
            this.newPath = newPath;
            this.createdAt = createdAt;
            this.additions = additions;
            this.deletions = deletions;
        }

        boolean canRollback() {
            if (!"APPLIED".equalsIgnoreCase(nz(status))) return false;
            String op = nz(operation).toUpperCase(Locale.ROOT);
            return "WRITE".equals(op) || "RENAME".equals(op) || "MKDIR".equals(op);
        }

        boolean canReject() {
            String st = nz(status).toUpperCase(Locale.ROOT);
            return "PENDING".equals(st) || "FAILED".equals(st);
        }

        @Override public String toString() {
            StringBuilder sb = new StringBuilder();
            sb.append("[").append(nz(status)).append("] ");
            sb.append(nz(operation)).append(" ");
            sb.append(nz(path));
            if (newPath != null && !newPath.trim().isEmpty()) sb.append(" -> ").append(newPath.trim());
            if (createdAt != null && !createdAt.trim().isEmpty()) sb.append("  ·  ").append(createdAt.trim());
            if ("WRITE".equalsIgnoreCase(nz(operation))) {
                sb.append("  (+").append(Math.max(0, additions)).append("/-").append(Math.max(0, deletions)).append(")");
            }
            return sb.toString();
        }
    }

    private void openChangeHistoryModal() {
        final Stage modal = new Stage();
        Stage owner = primaryStage();
        if (owner != null) modal.initOwner(owner);
        modal.initModality(Modality.NONE);
        styleModalStage(modal, "Alterações da IA");

        HBox header = buildModalTitleBar(modal, "Alterações da IA");

        final ListView<ChangeProposalItem> list = new ListView<ChangeProposalItem>();
        list.setPlaceholder(new Label("Nenhuma alteração encontrada."));
        VBox.setVgrow(list, Priority.ALWAYS);

        Button refresh = new Button("Atualizar");
        refresh.getStyleClass().add("ghost-btn");
        Button viewDiff = new Button("Ver diff");
        viewDiff.getStyleClass().add("ghost-btn");
        Button rollback = new Button("Reverter");
        rollback.getStyleClass().add("ghost-btn");
        Button reject = new Button("Rejeitar");
        reject.getStyleClass().add("ghost-btn");
        Button close = new Button("Fechar");
        close.getStyleClass().add("ghost-btn");
        close.setOnAction(e -> modal.close());

        HBox actions = new HBox(8, refresh, viewDiff, rollback, reject, close);
        actions.setPadding(new Insets(10, 14, 12, 14));

        final Runnable updateActions = new Runnable() {
            @Override public void run() {
                ChangeProposalItem sel = list.getSelectionModel().getSelectedItem();
                boolean has = sel != null;
                viewDiff.setDisable(!has);
                rollback.setDisable(!has || !sel.canRollback());
                reject.setDisable(!has || !sel.canReject());
            }
        };
        list.getSelectionModel().selectedItemProperty().addListener((obs, o, n) -> updateActions.run());
        updateActions.run();

        final Runnable load = new Runnable() {
            @Override public void run() {
                runAsync("Carregando alterações da IA...", new Task<String>() {
                    @Override protected String call() throws Exception {
                        return httpGet(apiBase() + "/changes", true);
                    }
                }, result -> {
                    String selectedId = null;
                    ChangeProposalItem prev = list.getSelectionModel().getSelectedItem();
                    if (prev != null) selectedId = prev.proposalId;
                    list.getItems().setAll(parseChangeProposalItems(result));
                    if (selectedId != null) {
                        for (ChangeProposalItem it : list.getItems()) {
                            if (selectedId.equals(it.proposalId)) {
                                list.getSelectionModel().select(it);
                                break;
                            }
                        }
                    }
                    updateActions.run();
                }, err -> {
                    updateActions.run();
                    showError("Erro ao carregar alterações", err == null ? "erro" : err.getMessage());
                });
            }
        };

        refresh.setOnAction(e -> load.run());

        viewDiff.setOnAction(e -> {
            final ChangeProposalItem sel = list.getSelectionModel().getSelectedItem();
            if (sel == null || sel.proposalId == null) return;
            showProposalDiffReadOnly(sel.proposalId);
        });

        rollback.setOnAction(e -> {
            final ChangeProposalItem sel = list.getSelectionModel().getSelectedItem();
            if (sel == null || sel.proposalId == null || !sel.canRollback()) return;
            rollback.setDisable(true);
            runAsync("Revertendo alteração...", new Task<String>() {
                @Override protected String call() throws Exception {
                    return httpSend(apiBase() + "/changes/" + urlEnc(sel.proposalId) + "/rollback", "POST", "{}", true);
                }
            }, result -> {
                status("Alteração revertida");
                refreshWorkspace(true);
                java.util.List<String> affected = new java.util.ArrayList<String>();
                if (sel.path != null && !sel.path.trim().isEmpty()) affected.add(sel.path);
                if (sel.newPath != null && !sel.newPath.trim().isEmpty()) affected.add(sel.newPath);
                if (!affected.isEmpty()) reloadOpenTabsForPaths(affected);
                load.run();
            }, err -> {
                updateActions.run();
                showError("Erro ao reverter", err == null ? "erro" : err.getMessage());
            });
        });

        reject.setOnAction(e -> {
            final ChangeProposalItem sel = list.getSelectionModel().getSelectedItem();
            if (sel == null || sel.proposalId == null || !sel.canReject()) return;
            reject.setDisable(true);
            runAsync("Rejeitando alteração...", new Task<String>() {
                @Override protected String call() throws Exception {
                    return httpSend(apiBase() + "/changes/" + urlEnc(sel.proposalId) + "/reject", "POST", "{}", true);
                }
            }, result -> {
                status("Alteração rejeitada");
                load.run();
            }, err -> {
                updateActions.run();
                showError("Erro ao rejeitar", err == null ? "erro" : err.getMessage());
            });
        });

        VBox root = new VBox(header, list, actions);
        root.setStyle("-fx-background-color: #121418;");
        VBox.setVgrow(list, Priority.ALWAYS);
        VBox.setMargin(list, new Insets(12, 12, 0, 12));

        Scene scene = new Scene(root, 980, 640);
        scene.getStylesheets().add(getClass().getResource("/style.css").toExternalForm());
        scene.setOnKeyPressed(ev -> { if (ev.getCode() == KeyCode.ESCAPE) modal.close(); });
        modal.setScene(scene);
        modal.show();
        load.run();
    }

    private void showProposalDiffReadOnly(final String proposalId) {
        if (proposalId == null || proposalId.trim().isEmpty()) return;
        runAsync("Carregando diff...", new Task<String>() {
            @Override protected String call() throws Exception {
                return httpGet(apiBase() + "/changes/" + urlEnc(proposalId) + "/diff", true);
            }
        }, result -> {
            String diff = extractJsonString(result, "diff");
            String path = extractJsonString(result, "path");
            String operation = extractJsonString(result, "operation");
            String newPath = extractJsonString(result, "newPath");
            String status = extractJsonString(result, "status");
            int additions = extractJsonInt(result, "additions");
            int deletions = extractJsonInt(result, "deletions");
            openDiffViewerModal(proposalId, path, diff, operation, newPath, status, additions, deletions);
        }, err -> showError("Erro ao carregar diff", err == null ? "erro" : err.getMessage()));
    }

    private void openDiffViewerModal(String proposalId, String path, String diff, String operation,
                                     String newPath, String status, int additions, int deletions) {
        final Stage modal = new Stage();
        Stage owner = primaryStage();
        if (owner != null) modal.initOwner(owner);
        modal.initModality(Modality.NONE);
        String title = "Diff da alteração" + (path == null || path.trim().isEmpty() ? "" : " - " + path);
        styleModalStage(modal, title);

        Button close = new Button("Fechar");
        close.getStyleClass().add("ghost-btn");
        close.setOnAction(e -> modal.close());
        HBox header = buildModalTitleBar(modal, "Diff da alteração", close);

        final String op = (operation == null || operation.trim().isEmpty()) ? "WRITE" : operation.trim().toUpperCase(Locale.ROOT);
        final boolean isWrite = "WRITE".equals(op);

        Label opLabel = new Label("Operação: " + op + (status == null || status.trim().isEmpty() ? "" : "   |   Status: " + status.trim()));
        opLabel.getStyleClass().add("muted");
        Label pathLabel = new Label("Arquivo: " + (path == null || path.trim().isEmpty() ? "(desconhecido)" : path));
        pathLabel.getStyleClass().add("muted");
        pathLabel.setWrapText(true);

        VBox infoBox = new VBox(4, opLabel, pathLabel);
        if (newPath != null && !newPath.trim().isEmpty()) {
            Label destLabel = new Label("Destino: " + newPath.trim());
            destLabel.getStyleClass().add("muted");
            destLabel.setWrapText(true);
            infoBox.getChildren().add(destLabel);
        }
        if (isWrite) {
            Label statsLabel = new Label("Alterações: +" + Math.max(0, additions) + " / -" + Math.max(0, deletions));
            statsLabel.getStyleClass().add("muted");
            infoBox.getChildren().add(statsLabel);
        }
        if (proposalId != null && !proposalId.trim().isEmpty()) {
            Label idLabel = new Label("Proposta: " + proposalId.trim());
            idLabel.getStyleClass().add("muted");
            infoBox.getChildren().add(idLabel);
        }
        infoBox.setPadding(new Insets(8, 12, 0, 12));

        final String display;
        if (!isWrite) {
            StringBuilder sb = new StringBuilder();
            sb.append("Operação proposta: ").append(op).append("\n");
            sb.append("Origem: ").append(path == null ? "" : path).append("\n");
            if (newPath != null && !newPath.trim().isEmpty()) {
                sb.append("Destino: ").append(newPath.trim()).append("\n");
            }
            sb.append("\n(Vista somente leitura)");
            display = sb.toString();
        } else {
            String d = diff == null ? "" : diff;
            display = d.trim().isEmpty() ? "(sem diferenças)" : d;
        }

        TextArea diffArea = new TextArea(display);
        diffArea.setEditable(false);
        diffArea.setWrapText(false);
        diffArea.getStyleClass().add("proposal-diff");
        diffArea.setStyle("-fx-font-family: 'Consolas'; -fx-font-size: 12px;");

        BorderPane root = new BorderPane();
        root.setTop(new VBox(header, infoBox));
        root.setCenter(diffArea);
        BorderPane.setMargin(diffArea, new Insets(12));
        root.setStyle("-fx-background-color: #121418;");

        Scene scene = new Scene(root, 980, 700);
        scene.getStylesheets().add(getClass().getResource("/style.css").toExternalForm());
        scene.setOnKeyPressed(ev -> { if (ev.getCode() == KeyCode.ESCAPE) modal.close(); });
        modal.setScene(scene);
        modal.show();
    }

    private List<ChangeProposalItem> parseChangeProposalItems(String json) {
        List<ChangeProposalItem> out = new ArrayList<ChangeProposalItem>();
        if (json == null) return out;
        Matcher obj = Pattern.compile("\\{[^{}]*\\}").matcher(json);
        while (obj.find()) {
            String o = obj.group();
            String id = extractJsonString(o, "proposalId");
            if (id == null || id.trim().isEmpty()) continue;
            String status = extractJsonString(o, "status");
            String operation = extractJsonString(o, "operation");
            String path = extractJsonString(o, "path");
            String newPath = extractJsonString(o, "newPath");
            String createdAt = extractJsonString(o, "createdAt");
            int additions = extractJsonInt(o, "additions");
            int deletions = extractJsonInt(o, "deletions");
            out.add(new ChangeProposalItem(id, status, operation, path, newPath, createdAt, additions, deletions));
        }
        return out;
    }

    private void showProposalReview(final String proposalId) {
        if (proposalId == null || proposalId.trim().isEmpty()) return;
        pendingProposalQueue.addLast(proposalId.trim());
        showNextProposalReview();
    }

    private void showNextProposalReview() {
        if (proposalDialogOpen) return;
        final String proposalId = pendingProposalQueue.pollFirst();
        if (proposalId == null) return;
        proposalDialogOpen = true;
        runAsync("Carregando alteracao proposta...", new Task<String>() {
            @Override protected String call() throws Exception {
                return httpGet(apiBase() + "/changes/" + urlEnc(proposalId) + "/diff", true);
            }
        }, result -> {
            String diff = extractJsonString(result, "diff");
            String path = extractJsonString(result, "path");
            String operation = extractJsonString(result, "operation");
            String newPath = extractJsonString(result, "newPath");
            int additions = extractJsonInt(result, "additions");
            int deletions = extractJsonInt(result, "deletions");
            openProposalDialog(proposalId, path, diff, operation, newPath, additions, deletions);
        }, err -> {
            proposalDialogOpen = false;
            showError("Erro ao carregar alteracao", err == null ? "erro" : err.getMessage());
            showNextProposalReview();
        });
    }

    private void loadChangeApprovalConfig() {
        if (requireApprovalToggle == null) return;
        runAsync(null, new Task<String>() {
            @Override protected String call() throws Exception {
                return httpGet(apiBase() + "/changes/config", true);
            }
        }, result -> {
            Boolean val = extractJsonBooleanObj(result, "requireApproval");
            boolean enabled = Boolean.TRUE.equals(val);
            suppressApprovalToggleEvent = true;
            try {
                requireApprovalToggle.setSelected(enabled);
            } finally {
                suppressApprovalToggleEvent = false;
            }
        }, err -> {
            suppressApprovalToggleEvent = true;
            try {
                requireApprovalToggle.setSelected(false);
            } finally {
                suppressApprovalToggleEvent = false;
            }
        });
    }

    private void updateChangeApprovalConfig(final boolean enabled, final boolean previousValue) {
        if (requireApprovalToggle == null) return;
        requireApprovalToggle.setDisable(true);
        final String body = "{\"requireApproval\":" + (enabled ? "true" : "false") + "}";
        runAsync(null, new Task<String>() {
            @Override protected String call() throws Exception {
                return httpSend(apiBase() + "/changes/config", "POST", body, true);
            }
        }, result -> {
            Boolean val = extractJsonBooleanObj(result, "requireApproval");
            boolean confirmed = (val == null) ? enabled : Boolean.TRUE.equals(val);
            suppressApprovalToggleEvent = true;
            try {
                requireApprovalToggle.setSelected(confirmed);
            } finally {
                suppressApprovalToggleEvent = false;
            }
            requireApprovalToggle.setDisable(false);
            status("Revisão de alterações da IA: " + (confirmed ? "ligada" : "desligada"));
        }, err -> {
            suppressApprovalToggleEvent = true;
            try {
                requireApprovalToggle.setSelected(previousValue);
            } finally {
                suppressApprovalToggleEvent = false;
            }
            requireApprovalToggle.setDisable(false);
            showError("Erro ao alterar configuração", err == null ? "Não foi possível atualizar a configuração." : err.getMessage());
        });
    }

    private void loadPendingProposals() {
        runAsync("Buscando alteracoes pendentes...", new Task<String>() {
            @Override protected String call() throws Exception {
                return httpGet(apiBase() + "/changes/pending", true);
            }
        }, result -> {
            Matcher m = Pattern.compile("\"proposalId\"\\s*:\\s*\"([^\"]+)\"").matcher(result == null ? "" : result);
            int count = 0;
            while (m.find()) { pendingProposalQueue.addLast(m.group(1)); count++; }
            if (count == 0) { showInfo("Nao ha alteracoes pendentes."); return; }
            status(count + " alteracao(oes) pendente(s)");
            showNextProposalReview();
        }, err -> showError("Erro ao buscar alteracoes", err == null ? "erro" : err.getMessage()));
    }

    private void openProposalDialog(final String proposalId, final String path, final String diff,
                                    final String operation, final String newPath,
                                    final int additions, final int deletions) {
        final Stage modal = new Stage();
        Stage owner = primaryStage();
        if (owner != null) modal.initOwner(owner);
        modal.initModality(Modality.NONE);
        styleModalStage(modal, "Alteracao proposta pela IA" + (path == null ? "" : " - " + path));

        Button approve = new Button("Aprovar");
        approve.getStyleClass().add("primary-cta");
        Button reject = new Button("Rejeitar");
        reject.getStyleClass().add("ghost-btn");
        HBox header = buildModalTitleBar(modal, "Alteracao proposta pela IA", reject, approve);

        final String op = (operation == null || operation.trim().isEmpty()) ? "WRITE" : operation.trim().toUpperCase();
        final boolean isWrite = "WRITE".equals(op);

        Label opLabel = new Label("Operação: " + op);
        opLabel.getStyleClass().add("muted");
        Label pathLabel = new Label("Arquivo: " + (path == null || path.trim().isEmpty() ? "(desconhecido)" : path));
        pathLabel.getStyleClass().add("muted");
        pathLabel.setWrapText(true);

        VBox infoBox = new VBox(4, opLabel, pathLabel);
        if (newPath != null && !newPath.trim().isEmpty()) {
            Label destLabel = new Label("Destino: " + newPath.trim());
            destLabel.getStyleClass().add("muted");
            destLabel.setWrapText(true);
            infoBox.getChildren().add(destLabel);
        }
        if (isWrite) {
            Label statsLabel = new Label("Alterações: +" + Math.max(0, additions) + " / -" + Math.max(0, deletions));
            statsLabel.getStyleClass().add("muted");
            infoBox.getChildren().add(statsLabel);
        }
        infoBox.setPadding(new Insets(8, 12, 0, 12));

        final String display;
        if (!isWrite) {
            StringBuilder sb = new StringBuilder();
            sb.append("Operacao proposta: ").append(op).append("\n");
            sb.append("Origem: ").append(path == null ? "" : path).append("\n");
            if (newPath != null && !newPath.trim().isEmpty()) {
                sb.append("Destino: ").append(newPath.trim()).append("\n");
            }
            sb.append("\nNada foi gravado ainda: aprove para aplicar ou rejeite.");
            display = sb.toString();
        } else {
            String d = diff == null ? "" : diff;
            display = d.trim().isEmpty() ? "(sem diferenças)" : d;
        }

        TextArea diffArea = new TextArea(display);
        diffArea.setEditable(false);
        diffArea.setWrapText(false);
        diffArea.getStyleClass().add("proposal-diff");
        diffArea.setStyle("-fx-font-family: 'Consolas'; -fx-font-size: 12px;");

        Label hint = new Label("A IA propoe esta alteracao. Nada foi gravado ainda: aprove para aplicar ou rejeite.");
        hint.getStyleClass().add("muted");
        hint.setPadding(new Insets(4, 12, 0, 12));

        BorderPane root = new BorderPane();
        root.setTop(new VBox(header, infoBox, hint));
        root.setCenter(diffArea);
        BorderPane.setMargin(diffArea, new Insets(12));
        root.setStyle("-fx-background-color: #121418;");

        Scene scene = new Scene(root, 980, 700);
        scene.getStylesheets().add(getClass().getResource("/style.css").toExternalForm());
        modal.setScene(scene);

        // O encadeamento para a proxima proposta acontece no onHidden do modal.
        final Runnable finish = () -> modal.close();

        approve.setOnAction(e -> {
            approve.setDisable(true);
            reject.setDisable(true);
            final Task<String> task = new Task<String>() {
                @Override protected String call() throws Exception {
                    return httpSend(apiBase() + "/changes/" + urlEnc(proposalId) + "/approve", "POST", "{}", true);
                }
            };
            task.setOnSucceeded(ev -> {
                status("Alteracao aprovada e aplicada");
                refreshWorkspace(true);
                java.util.List<String> affected = new java.util.ArrayList<String>();
                if (path != null && !path.trim().isEmpty()) affected.add(path);
                if (newPath != null && !newPath.trim().isEmpty()) affected.add(newPath);
                if (!affected.isEmpty()) reloadOpenTabsForPaths(affected);
                finish.run();
            });
            task.setOnFailed(ev -> {
                approve.setDisable(false);
                reject.setDisable(false);
                Throwable ex = task.getException();
                showError("Erro ao aprovar", ex == null ? "erro" : ex.getMessage());
            });
            Thread t = new Thread(task, "proposal-approve");
            t.setDaemon(true);
            t.start();
        });

        reject.setOnAction(e -> {
            approve.setDisable(true);
            reject.setDisable(true);
            final Task<String> task = new Task<String>() {
                @Override protected String call() throws Exception {
                    return httpSend(apiBase() + "/changes/" + urlEnc(proposalId) + "/reject", "POST", "{}", true);
                }
            };
            task.setOnSucceeded(ev -> { status("Alteracao rejeitada"); finish.run(); });
            task.setOnFailed(ev -> {
                approve.setDisable(false);
                reject.setDisable(false);
                Throwable ex = task.getException();
                showError("Erro ao rejeitar", ex == null ? "erro" : ex.getMessage());
            });
            Thread t = new Thread(task, "proposal-reject");
            t.setDaemon(true);
            t.start();
        });

        modal.setOnHidden(e -> { proposalDialogOpen = false; showNextProposalReview(); });
        modal.show();
    }

    // --------------------- Historico de conversas ---------------------

    private static final class HistoryEntry {
        final String id;
        final String title;
        final int count;

        HistoryEntry(String id, String title, int count) {
            this.id = id;
            this.title = title;
            this.count = count;
        }

        @Override public String toString() {
            return title + (count > 0 ? "  ·  " + count + " msg" : "");
        }
    }

    private void openHistoryModal() {
        final Stage modal = new Stage();
        Stage owner = primaryStage();
        if (owner != null) modal.initOwner(owner);
        modal.initModality(Modality.NONE);
        styleModalStage(modal, "Historico de conversas");

        HBox header = buildModalTitleBar(modal, "Historico de conversas");

        TextField search = new TextField();
        search.setPromptText("Pesquisar conversa...");
        Button refresh = new Button("Atualizar");
        refresh.getStyleClass().add("ghost-btn");
        HBox searchRow = new HBox(8, search, refresh);
        HBox.setHgrow(search, Priority.ALWAYS);
        searchRow.setPadding(new Insets(12, 14, 0, 14));

        ListView<HistoryEntry> list = new ListView<HistoryEntry>();
        VBox.setVgrow(list, Priority.ALWAYS);
        list.setPlaceholder(new Label("Nenhuma conversa encontrada."));

        Button open = new Button("Abrir");
        open.getStyleClass().add("primary-cta");
        Button rename = new Button("Renomear");
        rename.getStyleClass().add("ghost-btn");
        Button delete = new Button("Excluir");
        delete.getStyleClass().add("ghost-btn");
        Button exportMd = new Button("Exportar MD");
        exportMd.getStyleClass().add("ghost-btn");
        Button exportJson = new Button("Exportar JSON");
        exportJson.getStyleClass().add("ghost-btn");
        HBox actions = new HBox(8, open, rename, delete, exportMd, exportJson);
        actions.setPadding(new Insets(10, 14, 12, 14));

        List<HistoryEntry> all = new ArrayList<HistoryEntry>();
        Runnable applyFilter = () -> {
            String q = search.getText() == null ? "" : search.getText().trim().toLowerCase(Locale.ROOT);
            List<HistoryEntry> filtered = new ArrayList<HistoryEntry>();
            for (HistoryEntry entry : all) {
                if (q.isEmpty() || entry.title.toLowerCase(Locale.ROOT).contains(q)) filtered.add(entry);
            }
            list.getItems().setAll(filtered);
        };
        search.textProperty().addListener((obs, o, n) -> applyFilter.run());

        Runnable load = () -> runAsync("Carregando historico...", new Task<String>() {
            @Override protected String call() throws Exception { return httpGet(apiBase() + "/history", true); }
        }, result -> {
            all.clear();
            all.addAll(parseHistoryEntries(result));
            applyFilter.run();
        }, err -> showError("Erro ao carregar historico", err == null ? "erro" : err.getMessage()));
        refresh.setOnAction(e -> load.run());

        open.setOnAction(e -> {
            HistoryEntry selected = list.getSelectionModel().getSelectedItem();
            if (selected == null) return;
            clearChat();
            conversation.clear();
            chatHistoryId = selected.id;
            loadConversationMessages(selected.id);
            modal.close();
        });

        rename.setOnAction(e -> {
            HistoryEntry selected = list.getSelectionModel().getSelectedItem();
            if (selected == null) return;
            TextInputDialog dialog = new TextInputDialog(selected.title);
            dialog.setHeaderText("Novo titulo da conversa");
            dialog.initOwner(modal);
            Optional<String> value = dialog.showAndWait();
            if (!value.isPresent() || value.get().trim().isEmpty()) return;
            final String newTitle = value.get().trim();
            runAsync("Renomeando...", new Task<String>() {
                @Override protected String call() throws Exception {
                    return httpSend(apiBase() + "/history/" + urlEnc(selected.id) + "/rename",
                            "POST", "{\"title\":" + jsonQuote(newTitle) + "}", true);
                }
            }, r -> load.run(), err -> showError("Erro ao renomear", err == null ? "erro" : err.getMessage()));
        });

        delete.setOnAction(e -> {
            HistoryEntry selected = list.getSelectionModel().getSelectedItem();
            if (selected == null) return;
            Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                    "Excluir a conversa \"" + selected.title + "\"?", ButtonType.OK, ButtonType.CANCEL);
            confirm.initOwner(modal);
            Optional<ButtonType> r = confirm.showAndWait();
            if (!r.isPresent() || r.get() != ButtonType.OK) return;
            runAsync("Excluindo...", new Task<String>() {
                @Override protected String call() throws Exception {
                    return httpSend(apiBase() + "/history/" + urlEnc(selected.id), "DELETE", "", true);
                }
            }, res -> load.run(), err -> showError("Erro ao excluir", err == null ? "erro" : err.getMessage()));
        });

        exportMd.setOnAction(e -> exportConversation(list.getSelectionModel().getSelectedItem(), "md", modal));
        exportJson.setOnAction(e -> exportConversation(list.getSelectionModel().getSelectedItem(), "json", modal));

        VBox root = new VBox(header, searchRow, list, actions);
        root.setStyle("-fx-background-color: #121418;");
        Scene scene = new Scene(root, 820, 620);
        scene.getStylesheets().add(getClass().getResource("/style.css").toExternalForm());
        modal.setScene(scene);
        modal.show();
        load.run();
    }

    private void exportConversation(HistoryEntry entry, final String format, Stage owner) {
        if (entry == null) { showInfo("Selecione uma conversa."); return; }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Exportar conversa");
        String safeTitle = entry.title.replaceAll("[\\\\/:*?\"<>|]", "_");
        chooser.setInitialFileName(safeTitle + ("json".equals(format) ? ".json" : ".md"));
        final java.io.File file = chooser.showSaveDialog(owner);
        if (file == null) return;
        runAsync("Exportando...", new Task<String>() {
            @Override protected String call() throws Exception {
                return httpGet(apiBase() + "/history/" + urlEnc(entry.id) + "/export?format=" + format, true);
            }
        }, result -> {
            try {
                java.nio.file.Files.write(file.toPath(),
                        (result == null ? "" : result).getBytes(StandardCharsets.UTF_8));
                status("Conversa exportada: " + file.getName());
            } catch (Exception ex) {
                showError("Erro ao salvar arquivo", ex.getMessage());
            }
        }, err -> showError("Erro ao exportar", err == null ? "erro" : err.getMessage()));
    }

    private List<HistoryEntry> parseHistoryEntries(String json) {
        List<HistoryEntry> out = new ArrayList<HistoryEntry>();
        if (json == null) return out;
        Matcher obj = Pattern.compile("\\{[^{}]*\\}").matcher(json);
        while (obj.find()) {
            String o = obj.group();
            String id = extractJsonString(o, "id");
            if (id == null) continue;
            String title = extractJsonString(o, "title");
            Matcher c = Pattern.compile("\"messageCount\"\\s*:\\s*(\\d+)").matcher(o);
            int count = c.find() ? Integer.parseInt(c.group(1)) : 0;
            out.add(new HistoryEntry(id, title == null ? "(sem titulo)" : title, count));
        }
        return out;
    }

    private void resendLastUserPrompt() {
        for (int i = conversation.size() - 1; i >= 0; i--) {
            Map<String, String> m = conversation.get(i);
            if ("user".equals(m.get("role"))) {
                String content = m.get("content");
                if (content == null || content.trim().isEmpty()) return;
                promptArea.setText(content);
                promptArea.requestFocus();
                promptArea.positionCaret(promptArea.getText().length());
                sendChat();
                return;
            }
        }
        showInfo("N\u00e3o h\u00e1 pergunta anterior para reenviar.");
    }

    private void copyFirstCodeBlock(String markdown) {
        if (markdown == null) return;
        String md = markdown.replace("\r\n", "\n");
        int start = md.indexOf("```");
        if (start < 0) { showInfo("Nenhum bloco de c\u00f3digo encontrado na resposta."); return; }
        int lineEnd = md.indexOf('\n', start);
        if (lineEnd < 0) { showInfo("Nenhum bloco de c\u00f3digo encontrado na resposta."); return; }
        int end = md.indexOf("```", lineEnd + 1);
        if (end < 0) end = md.length();
        String code = md.substring(lineEnd + 1, end);
        if (code.endsWith("\n")) code = code.substring(0, code.length() - 1);
        copyToClipboard(code);
        status("C\u00f3digo copiado");
    }

    // --------------------- Terminal ---------------------

    private void runTerminalCommand() {
        final String cmd = terminalInput.getText();
        if (cmd == null) return;
        String trimmed = cmd.trim();
        if (trimmed.isEmpty()) {
            ensureTerminalShell();
            sendToTerminal("");
            terminalInput.clear();
            return;
        }
        // IA no terminal: prefixo "? " ou "ai:"
        if (trimmed.startsWith("?") || trimmed.toLowerCase(Locale.ROOT).startsWith("ai:")) {
            String question = trimmed.startsWith("?") ? trimmed.substring(1).trim() : trimmed.substring(3).trim();
            terminalInput.clear();
            rememberTerminalCommand(trimmed);
            runTerminalAiQuestion(question, false);
            return;
        }

        terminalInput.clear();
        rememberTerminalCommand(trimmed);

        // local convenience
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.equals("cls") || lower.equals("clear-screen")) {
            terminalArea.clear();
            return;
        }

        ensureTerminalShell();
        sendToTerminal(cmd);
    }



    private void refreshTerminalProjectContext() {
        List<String> paths = new ArrayList<String>();
        List<WorkspaceItemDto> items = lastWorkspaceItems;
        if (items != null) {
            for (WorkspaceItemDto it : items) {
                if (it == null || it.path == null) continue;
                paths.add(it.path);
            }
        }
        String root = getCurrentWorkspaceRootCached();
        if (root != null && !root.trim().isEmpty()) {
            // garante que o marcador na raiz seja considerado mesmo se a árvore não listar "."
            File rf = new File(root);
            File[] common = new File[] {
                    new File(rf, "pom.xml"), new File(rf, "build.gradle"), new File(rf, "build.gradle.kts"),
                    new File(rf, "package.json"), new File(rf, "pyproject.toml"), new File(rf, "requirements.txt"),
                    new File(rf, "go.mod"), new File(rf, "Cargo.toml"), new File(rf, "composer.json")
            };
            for (File f : common) {
                if (f.exists()) paths.add(f.getName());
            }
        }
        com.noturno.util.TerminalProjectContext ctx = com.noturno.util.TerminalProjectContext.detect(paths);
        terminalProjectContext = ctx;
        final String label = ctx.getLabelText();
        final List<String> actions = ctx.getQuickActions();
        final String ctxLabel = "Contexto: " + (ctx.getLabels().isEmpty() ? "(não detectado)" : joinLabels(ctx.getLabels()))
                + " \u00b7 Docs Noturno: consultadas na pergunta";
        Runnable apply = () -> {
            if (terminalContextLabel != null) terminalContextLabel.setText(label + "  (" + actions.size() + " ações)");
            if (terminalDocsLabel != null) terminalDocsLabel.setText(ctxLabel);
            if (terminalQuickCombo != null) {
                String selected = terminalQuickCombo.getValue();
                terminalQuickCombo.getItems().setAll(actions);
                if (selected != null && actions.contains(selected)) {
                    terminalQuickCombo.setValue(selected);
                }
            }
        };
        if (Platform.isFxApplicationThread()) apply.run();
        else Platform.runLater(apply);
    }

    private static String joinLabels(List<String> labels) {
        if (labels == null || labels.isEmpty()) return "(não detectado)";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < labels.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(labels.get(i));
        }
        return sb.toString();
    }
    private void installTerminalInputHandlers() {
        if (terminalInput == null) return;
        terminalInput.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.UP) {
                browseTerminalHistory(-1);
                e.consume();
            } else if (e.getCode() == javafx.scene.input.KeyCode.DOWN) {
                browseTerminalHistory(1);
                e.consume();
            } else if (e.getCode() == javafx.scene.input.KeyCode.TAB) {
                terminalAutocomplete();
                e.consume();
            } else if (e.getCode() == javafx.scene.input.KeyCode.I && e.isControlDown()) {
                askTerminalAi();
                e.consume();
            }
        });
        terminalInput.textProperty().addListener((obs, o, n) -> {
            // reset history browsing when user types a new draft
            if (terminalHistoryIndex == -1) terminalHistoryDraft = n == null ? "" : n;
        });
    }

    private void rememberTerminalCommand(String cmd) {
        if (cmd == null) return;
        String t = cmd.trim();
        if (t.isEmpty()) return;
        if (!terminalHistory.isEmpty() && t.equals(terminalHistory.get(terminalHistory.size() - 1))) {
            terminalHistoryIndex = -1;
            terminalHistoryDraft = "";
            return;
        }
        terminalHistory.add(t);
        if (terminalHistory.size() > 300) {
            terminalHistory.subList(0, terminalHistory.size() - 300).clear();
        }
        terminalHistoryIndex = -1;
        terminalHistoryDraft = "";
        saveTerminalHistory();
    }

    private void browseTerminalHistory(int dir) {
        if (terminalInput == null || terminalHistory.isEmpty()) return;
        if (terminalHistoryIndex == -1) {
            terminalHistoryDraft = terminalInput.getText() == null ? "" : terminalInput.getText();
        }
        int next = terminalHistoryIndex;
        if (dir < 0) {
            next = (terminalHistoryIndex == -1) ? terminalHistory.size() - 1 : Math.max(0, terminalHistoryIndex - 1);
        } else {
            if (terminalHistoryIndex == -1) return;
            next = terminalHistoryIndex + 1;
            if (next >= terminalHistory.size()) {
                terminalHistoryIndex = -1;
                terminalInput.setText(terminalHistoryDraft);
                terminalInput.positionCaret(terminalInput.getText().length());
                return;
            }
        }
        terminalHistoryIndex = next;
        String v = terminalHistory.get(terminalHistoryIndex);
        terminalInput.setText(v);
        terminalInput.positionCaret(v.length());
    }

    private void terminalAutocomplete() {
        if (terminalInput == null) return;
        String text = terminalInput.getText() == null ? "" : terminalInput.getText();
        String prefix = text.trim();
        if (prefix.isEmpty()) {
            showTerminalSuggestions(buildTerminalSuggestions(""));
            return;
        }
        List<String> suggestions = buildTerminalSuggestions(prefix);
        if (suggestions.isEmpty()) {
            status("Sem sugestoes para: " + prefix);
            return;
        }
        if (suggestions.size() == 1) {
            applyTerminalSuggestion(suggestions.get(0));
            return;
        }
        // completa prefixo comum
        String common = commonPrefix(suggestions);
        if (common.length() > prefix.length()) {
            applyTerminalSuggestion(common);
            // se ainda ha varias, mostra menu
            if (suggestions.size() > 1) showTerminalSuggestions(suggestions);
        } else {
            showTerminalSuggestions(suggestions);
        }
    }

    private List<String> buildTerminalSuggestions(String prefix) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<String>();
        String p = prefix == null ? "" : prefix;
        String pl = p.toLowerCase(Locale.ROOT);
        // 1) historico (mais recente primeiro)
        for (int i = terminalHistory.size() - 1; i >= 0; i--) {
            String h = terminalHistory.get(i);
            if (h == null) continue;
            if (pl.isEmpty() || h.toLowerCase(Locale.ROOT).startsWith(pl)) out.add(h);
            if (out.size() >= 20) break;
        }
        // 2) acoes rapidas / comandos comuns
        String[] common = new String[] {
                "mvn -DskipTests clean install","mvn test","mvn clean package",
                "git status","git add .","git commit -m \"\"","git pull","git push","git log --oneline -10","git diff",
                "dir","cd ","cls","where ","java -version","mvn -version"
        };
        for (String c : common) {
            if (pl.isEmpty() || c.toLowerCase(Locale.ROOT).startsWith(pl)) out.add(c);
        }
        // 3) caminhos do workspace (se parece caminho)
        if (p.contains("\\") || p.contains("/") || p.toLowerCase(Locale.ROOT).startsWith("cd ") || p.toLowerCase(Locale.ROOT).startsWith("cat ") || p.toLowerCase(Locale.ROOT).startsWith("type ")) {
            String arg = p;
            int sp = p.lastIndexOf(' ');
            String cmdPrefix = sp >= 0 ? p.substring(0, sp + 1) : "";
            arg = sp >= 0 ? p.substring(sp + 1) : p;
            List<WorkspaceItemDto> items = lastWorkspaceItems;
            if (items != null) {
                for (WorkspaceItemDto it : items) {
                    if (it == null || it.path == null) continue;
                    String path = it.path.replace('\\','/');
                    String full = cmdPrefix + path;
                    if (pl.isEmpty() || full.toLowerCase(Locale.ROOT).startsWith(pl) || path.toLowerCase(Locale.ROOT).startsWith(arg.toLowerCase(Locale.ROOT))) {
                        out.add(full);
                    }
                    if (out.size() >= 30) break;
                }
            }
        }
        return new ArrayList<String>(out);
    }

    private void showTerminalSuggestions(List<String> suggestions) {
        if (terminalInput == null) return;
        if (terminalSuggestMenu != null) terminalSuggestMenu.hide();
        terminalSuggestMenu = new javafx.scene.control.ContextMenu();
        int count = 0;
        for (final String s : suggestions) {
            if (s == null) continue;
            javafx.scene.control.MenuItem mi = new javafx.scene.control.MenuItem(s);
            mi.setOnAction(e -> applyTerminalSuggestion(s));
            terminalSuggestMenu.getItems().add(mi);
            count++;
            if (count >= 20) break;
        }
        if (!terminalSuggestMenu.getItems().isEmpty()) {
            terminalSuggestMenu.show(terminalInput, javafx.geometry.Side.BOTTOM, 0, 0);
        }
    }

    private void applyTerminalSuggestion(String value) {
        if (terminalInput == null || value == null) return;
        terminalInput.setText(value);
        terminalInput.positionCaret(value.length());
        if (terminalSuggestMenu != null) terminalSuggestMenu.hide();
    }

    private static String commonPrefix(List<String> values) {
        if (values == null || values.isEmpty()) return "";
        String first = values.get(0);
        int len = first.length();
        for (int i = 1; i < values.size(); i++) {
            String v = values.get(i);
            len = Math.min(len, v.length());
            int j = 0;
            while (j < len && Character.toLowerCase(first.charAt(j)) == Character.toLowerCase(v.charAt(j))) j++;
            len = j;
            if (len == 0) break;
        }
        return first.substring(0, len);
    }

    private void askTerminalAi() {
        if (termChatInput != null) {
            termChatInput.requestFocus();
        }
    }

    private void explainTerminalErrorWithAi() {
        String tail = tailTerminalOutput(120);
        if (tail.trim().isEmpty()) {
            showInfo("Terminal vazio. Execute um comando primeiro.");
            return;
        }
        runTerminalAiQuestion("Explique o erro abaixo e sugira o comando/corre\u00e7\u00e3o (responda em PT-BR). Se sugerir comando, coloque em um bloco `bash`.\n\nSa\u00edda do terminal:\n" + tail, true);
    }

    private void runTerminalAiQuestion(final String question, boolean explainMode) {
        runTerminalAiQuestion(question, explainMode, tailTerminalOutput(80));
    }

    private void runTerminalAiQuestion(final String question, boolean explainMode, final String terminalTail) {
        final String q = question == null ? "" : question.trim();
        if (q.isEmpty()) return;
        addTermChatMessage("user", q);
        addTermChatMessage("assistant", "Pensando...");
        final VBox thinkingBox = termChatMessages == null || termChatMessages.getChildren().isEmpty() ? null
                : (VBox) termChatMessages.getChildren().get(termChatMessages.getChildren().size() - 1);
        final String cwd = terminalCwd == null ? getCurrentWorkspaceRootCached() : terminalCwd;
        final com.noturno.util.TerminalProjectContext ctx = terminalProjectContext;
        final String projectLabel = ctx == null ? "Projeto: (não detectado)" : ctx.getLabelText();
        final String tags = ctx == null ? "" : ctx.getTagsCsv();
        final String actions = ctx == null ? "" : joinActionsForPrompt(ctx.getQuickActions());
        final String docs = fetchTerminalDocsContext(q);
        final String prompt = "Voce e um assistente de terminal integrado ao Noturno IDE.\n"
                + "Responda em PT-BR, objetivo e seguro.\n"
                + "Nao execute nada automaticamente. Quando sugerir comando, coloque em um bloco de codigo bash/powershell.\n"
                + "Contexto:\n- SO: " + System.getProperty("os.name") + "\n- CWD: " + (cwd == null ? "" : cwd) + "\n"
                + "- " + projectLabel + (tags.isEmpty() ? "" : " (tags: " + tags + ")") + "\n"
                + (actions.isEmpty() ? "" : "- Acoes rapidas do projeto: " + actions + "\n")
                + (explainMode ? "" : "- Ultimas linhas do terminal:\n" + terminalTail + "\n")
                + (docs.isEmpty() ? "" : "\n" + docs + "\n")
                + "\nPedido do usuario: " + q;
        runAsync(null, new Task<String>() {
            @Override protected String call() throws Exception {
                String payload = "{"
                        + "\"message\":" + jsonQuote(prompt) + ","
                        + "\"history\":[],"
                        + "\"agentMode\":false,"
                        + "\"workspaceRoot\":\"\"}";
                return httpSend(apiBase() + "/chat", "POST", payload, true);
            }
        }, result -> {
            String reply = extractJsonString(result, "response");
            if (reply == null) reply = extractJsonStringLoose(result, "response");
            if (reply == null) reply = result;
            if (thinkingBox != null && termChatMessages != null) termChatMessages.getChildren().remove(thinkingBox);
            addTermChatMessage("assistant", reply);
            String suggested = extractFirstCodeBlock(reply);
            if (suggested != null && !suggested.trim().isEmpty()) {
                final String cmd = suggested.trim();
                if (terminalInput != null) {
                    terminalInput.setText(cmd);
                    terminalInput.positionCaret(cmd.length());
                }
                status("Sugest\u00e3o da IA pronta no input do terminal (Enter para executar)");
            }
        }, err -> {
            String msg = err == null || err.getMessage() == null ? "erro desconhecido" : err.getMessage();
            if (thinkingBox != null && termChatMessages != null) termChatMessages.getChildren().remove(thinkingBox);
            addTermChatMessage("assistant", "Erro ao consultar IA: " + msg);
        });
    }

    private void sendTermChat() {
        if (termChatInput == null) return;
        String q = termChatInput.getText() == null ? "" : termChatInput.getText().trim();
        if (q.isEmpty()) return;
        termChatInput.clear();
        // se o usuario digitou um comando direto com prefixo !, coloca no terminal
        if (q.startsWith("!")) {
            String cmd = q.substring(1).trim();
            if (!cmd.isEmpty() && terminalInput != null) {
                terminalInput.setText(cmd);
                terminalInput.requestFocus();
                terminalInput.positionCaret(cmd.length());
            }
            return;
        }
        runTerminalAiQuestion(q, false);
    }


    private String joinActionsForPrompt(List<String> actions) {
        if (actions == null || actions.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        int max = Math.min(actions.size(), 12);
        for (int i = 0; i < max; i++) {
            if (i > 0) sb.append(" | ");
            sb.append(actions.get(i));
        }
        return sb.toString();
    }

    private String fetchTerminalDocsContext(String question) {
        try {
            String q = question == null ? "" : question.trim();
            if (q.isEmpty()) q = "comandos build test run";
            String lang = terminalProjectContext == null ? "" : terminalProjectContext.getLang();
            String ctx = terminalProjectContext == null ? "" : terminalProjectContext.getTagsCsv();
            String url = apiBase() + "/docs/search?q=" + urlEnc(q)
                    + "&lang=" + urlEnc(lang)
                    + "&ctx=" + urlEnc(ctx)
                    + "&limit=3";
            String json = httpGet(url, true);
            List<String> chunks = parseDocChunksForTerminal(json);
            if (chunks.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            sb.append("DOCUMENTACAO NOTURNO (referencia, use se for relevante):\n");
            int budget = 1800;
            for (int i = 0; i < chunks.size(); i++) {
                String c = chunks.get(i);
                if (c == null) continue;
                String t = c.trim().replaceAll("\\s+", " ");
                if (t.length() > 700) t = t.substring(0, 700) + "...";
                if (t.isEmpty()) continue;
                if (budget - t.length() < 0) break;
                budget -= t.length();
                sb.append("- ").append(t).append("\n");
            }
            String out = sb.toString().trim();
            // se só sobrou o cabeçalho
            if (out.equals("DOCUMENTACAO NOTURNO (referencia, use se for relevante):")) return "";
            return out;
        } catch (Exception ignored) {
            return "";
        }
    }

    private List<String> parseDocChunksForTerminal(String json) {
        List<String> out = new ArrayList<String>();
        if (json == null || json.isEmpty()) return out;
        java.util.regex.Pattern p = java.util.regex.Pattern.compile("\"text\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
        java.util.regex.Matcher m = p.matcher(json);
        while (m.find() && out.size() < 3) {
            String raw = m.group(1);
            String text = unescapeJsonString(raw);
            if (text != null && !text.trim().isEmpty()) out.add(text.trim());
        }
        return out;
    }
    private void addTermChatMessage(String role, String text) {
        if (termChatMessages == null) return;
        boolean user = "user".equals(role);
        String safe = text == null ? "" : text;
        Label who = new Label(user ? "Voc\u00ea" : "IA");
        who.getStyleClass().add(user ? "chat-role-user" : "chat-role-assistant");
        Label body = new Label(safe);
        body.setWrapText(true);
        body.getStyleClass().add("chat-text");
        body.setMaxWidth(360);
        VBox bubble = new VBox(4, who, body);
        bubble.getStyleClass().addAll("chat-bubble", user ? "chat-bubble-user" : "chat-bubble-assistant");
        bubble.setFillWidth(true);
        HBox row = new HBox(bubble);
        row.setAlignment(user ? Pos.CENTER_RIGHT : Pos.CENTER_LEFT);
        row.setFillHeight(false);
        termChatMessages.getChildren().add(row);
        if (termChatHistory != null) {
            termChatHistory.add(new String[]{role, safe});
            if (termChatHistory.size() > 100) termChatHistory.subList(0, termChatHistory.size() - 100).clear();
        }
        Platform.runLater(() -> { if (termChatScroll != null) termChatScroll.setVvalue(1.0); });
    }

    private void applyLastTermAiSuggestion() {
        if (termChatHistory == null) return;
        for (int i = termChatHistory.size() - 1; i >= 0; i--) {
            String[] m = termChatHistory.get(i);
            if (m == null || !"assistant".equals(m[0])) continue;
            String cmd = extractFirstCodeBlock(m[1]);
            if (cmd != null && !cmd.trim().isEmpty() && terminalInput != null) {
                terminalInput.setText(cmd.trim());
                terminalInput.requestFocus();
                terminalInput.positionCaret(terminalInput.getText().length());
                status("Comando sugerido colocado no terminal (confirme com Enter)");
                return;
            }
        }
        status("Nenhum comando sugerido pela IA encontrado");
    }

    private String tailTerminalOutput(int maxLines) {
        if (terminalArea == null) return "";
        String t = terminalArea.getText();
        if (t == null || t.isEmpty()) return "";
        String[] lines = t.replace("\r","").split("\n");
        int from = Math.max(0, lines.length - maxLines);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < lines.length; i++) {
            sb.append(lines[i]).append('\n');
        }
        String out = sb.toString();
        if (out.length() > 6000) out = out.substring(out.length() - 6000);
        return out;
    }

    private static String extractFirstCodeBlock(String text) {
        if (text == null) return null;
        int start = text.indexOf("```");
        if (start < 0) return null;
        int lineEnd = text.indexOf('\n', start);
        if (lineEnd < 0) return null;
        int end = text.indexOf("```", lineEnd + 1);
        if (end < 0) return null;
        String block = text.substring(lineEnd + 1, end).trim();
        // evita blocos longos multi-comando inseguros; pega primeira linha útil
        String[] lines = block.replace("\r","").split("\n");
        for (String l : lines) {
            String t = l.trim();
            if (t.isEmpty()) continue;
            if (t.startsWith("#") || t.startsWith("//")) continue;
            return t;
        }
        return block;
    }

    private File terminalHistoryFile() {
        return new File(System.getProperty("user.home"), ".noturno_terminal_history.txt");
    }

    private void loadTerminalHistory() {
        File f = terminalHistoryFile();
        if (!f.exists()) return;
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8));
            String line;
            terminalHistory.clear();
            while ((line = r.readLine()) != null) {
                String t = line.trim();
                if (!t.isEmpty()) terminalHistory.add(t);
            }
            if (terminalHistory.size() > 300) {
                List<String> tail = new ArrayList<String>(terminalHistory.subList(terminalHistory.size() - 300, terminalHistory.size()));
                terminalHistory.clear();
                terminalHistory.addAll(tail);
            }
        } catch (Exception ignored) {
        } finally {
            try { if (r != null) r.close(); } catch (Exception ignored) {}
        }
    }

    private void saveTerminalHistory() {
        File f = terminalHistoryFile();
        java.io.Writer w = null;
        try {
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            w = new java.io.OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8);
            int start = Math.max(0, terminalHistory.size() - 300);
            for (int i = start; i < terminalHistory.size(); i++) {
                w.write(terminalHistory.get(i));
                w.write("\n");
            }
        } catch (Exception ignored) {
        } finally {
            try { if (w != null) w.close(); } catch (Exception ignored) {}
        }
    }
    private void ensureTerminalShell() {
        synchronized (terminalLock) {
            if (terminalAlive && terminalProcess != null) {
                try {
                    // Java 8: no isAlive(); use exitValue() probe
                    terminalProcess.exitValue();
                    // if we got here, process exited
                    terminalAlive = false;
                } catch (IllegalThreadStateException stillRunning) {
                    return;
                }
            }
        }
        startTerminalShell();
    }


    private void syncTerminalToWorkspace() {
        String root = getCurrentWorkspaceRootCached();
        if (root == null || root.trim().isEmpty()) return;
        boolean changed = (terminalCwd == null) || !terminalCwd.equals(root);
        terminalCwd = root;
        refreshTerminalProjectContext();
        boolean running;
        synchronized (terminalLock) { running = terminalAlive && terminalProcess != null; }
        if (!running) return; // proximo startTerminalShell() ja vai usar o cwd do workspace
        if (!changed) return;
        // reinicia shell no diretorio do workspace para evitar ficar em C:\Users\...
        appendTerminal("\n[workspace alterado] reiniciando terminal em: " + root + "\n");
        startTerminalShell();
    }
    private void startTerminalShell() {
        synchronized (terminalLock) {
            stopTerminalShell(false);
            try {
                String cwd = terminalCwd;
                if (cwd == null || cwd.trim().isEmpty()) cwd = getCurrentWorkspaceRootCached();
                if (cwd == null || cwd.trim().isEmpty()) cwd = System.getProperty("user.home");
                File dir = new File(cwd);
                if (!dir.exists() || !dir.isDirectory()) dir = new File(System.getProperty("user.home"));

                List<String> cmd = buildShellCommand();
                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.directory(dir);
                pb.redirectErrorStream(true);
                // keep environment (PATH etc.)
                Map<String, String> env = pb.environment();
                env.putIfAbsent("TERM", "xterm-256color");
                applyNoturnoJdkToEnv(env);

                terminalProcess = pb.start();
                terminalWriter = new java.io.BufferedWriter(new java.io.OutputStreamWriter(terminalProcess.getOutputStream(), StandardCharsets.UTF_8));
                terminalAlive = true;
                terminalCwd = dir.getAbsolutePath();

                // Oculta bootstrap do PowerShell (comando de encoding) e mostra prompt limpo.
                if (isWindows() && !cmd.isEmpty() && cmd.get(0).toLowerCase(Locale.ROOT).contains("powershell")) {
                    terminalBootstrapSuppress = true;
                    synchronized (terminalBootstrapBuffer) { terminalBootstrapBuffer.setLength(0); }
                    final String cwdShown = dir.getAbsolutePath();
                    javafx.application.Platform.runLater(new Runnable() {
                        @Override public void run() {
                            if (terminalArea == null) return;
                            String cur = terminalArea.getText();
                            boolean empty = (cur == null || cur.trim().isEmpty());
                            appendTerminal((empty ? "" : "\n") + "PS " + cwdShown + "> ");
                        }
                    });
                } else {
                    terminalBootstrapSuppress = false;
                }

                final Process proc = terminalProcess;
                terminalReaderThread = new Thread(new Runnable() {
                    @Override public void run() {
                        try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                            char[] buf = new char[2048];
                            int n;
                            while ((n = reader.read(buf)) != -1) {
                                final String chunk = new String(buf, 0, n);
                                final String toShow = filterTerminalBootstrapChunk(chunk);
                                if (toShow == null || toShow.isEmpty()) continue;
                                javafx.application.Platform.runLater(new Runnable() {
                                    @Override public void run() { appendTerminal(toShow); }
                                });
                            }
                        } catch (Exception ignored) {
                        } finally {
                            int code = -1;
                            try { code = proc.waitFor(); } catch (Exception ignored2) {}
                            final int exitCode = code;
                            boolean replaced;
                            synchronized (terminalLock) {
                                replaced = (terminalProcess != proc);
                                if (!replaced) terminalAlive = false;
                            }
                            // Se o shell foi trocado (restart / troca de projeto), nao avisar encerramento.
                            if (!replaced) {
                                javafx.application.Platform.runLater(new Runnable() {
                                    @Override public void run() {
                                        appendTerminal("\n[shell encerrado, exit " + exitCode + "]\n");
                                        status("Terminal encerrado");
                                    }
                                });
                            }
                        }
                    }
                }, "ide-llm-terminal-reader");
                terminalReaderThread.setDaemon(true);
                terminalReaderThread.start();

                status("Terminal pronto");
            } catch (Exception e) {
                terminalAlive = false;
                appendTerminal("[erro ao iniciar shell] " + e.getMessage() + "\n");
                showError("Terminal", "No foi possvel iniciar o shell: " + e.getMessage());
            }
        }
    }

    private List<String> buildShellCommand() {
        List<String> cmd = new ArrayList<String>();
        if (isWindows()) {
            // Prefer PowerShell; fallback cmd.exe
            File ps = findExecutable("powershell.exe");
            if (ps != null) {
                cmd.add(ps.getAbsolutePath());
                cmd.add("-NoLogo");
                cmd.add("-NoExit");
                cmd.add("-ExecutionPolicy");
                cmd.add("Bypass");
                cmd.add("-Command");
                cmd.add("[Console]::OutputEncoding = [System.Text.Encoding]::UTF8; $OutputEncoding = [System.Text.Encoding]::UTF8");
            } else {
                cmd.add("cmd.exe");
            }
        } else {
            String shell = System.getenv("SHELL");
            if (shell == null || shell.trim().isEmpty()) shell = "/bin/bash";
            cmd.add(shell);
            cmd.add("-i");
        }
        return cmd;
    }

    private File findExecutable(String name) {
        String path = System.getenv("PATH");
        if (path == null) return null;
        String[] parts = path.split(File.pathSeparator);
        for (String p : parts) {
            File f = new File(p, name);
            if (f.exists() && f.isFile()) return f;
        }
        // common locations
        File sys = new File("C:\\Windows\\System32\\WindowsPowerShell\\v1.0\\powershell.exe");
        if (sys.exists()) return sys;
        return null;
    }

    private boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    private String psQuote(String s) {
        if (s == null) return "''";
        return "'" + s.replace("'", "''") + "'";
    }

    private String shQuote(String s) {
        if (s == null) return "''";
        return "'" + s.replace("'", "'\"'\"'") + "'";
    }

    private void sendToTerminal(String command) {
        sendToTerminalRaw(command);
        // keep a local hint of cwd when user uses cd (best-effort)
        String t = command == null ? "" : command.trim();
        if (t.toLowerCase().startsWith("cd ") || t.toLowerCase().equals("cd")) {
            // best effort: update terminalCwd if absolute path; shell is the real source of truth
            String arg = t.length() > 2 ? t.substring(2).trim() : "";
            if (arg.toLowerCase().startsWith("/d ")) arg = arg.substring(3).trim();
            if ((arg.startsWith("\"") && arg.endsWith("\"")) || (arg.startsWith("'") && arg.endsWith("'"))) {
                arg = arg.substring(1, arg.length()-1);
            }
            if (!arg.isEmpty()) {
                File f = new File(arg);
                if (f.isAbsolute() && f.isDirectory()) terminalCwd = f.getAbsolutePath();
            }
        }
    }

    private void sendToTerminalRaw(String command) {
        synchronized (terminalLock) {
            if (!terminalAlive || terminalWriter == null) {
                appendTerminal("[shell n\u00e3o est\u00e1 em execu\u00e7\u00e3o. Clique em Reiniciar.]\n");
                return;
            }
            try {
                terminalWriter.write(command == null ? "" : command);
                terminalWriter.write("\r\n");
                terminalWriter.flush();
            } catch (Exception e) {
                appendTerminal("[erro ao enviar para shell] " + e.getMessage() + "\n");
                terminalAlive = false;
            }
        }
    }

    private void restartTerminalShell() {
        appendTerminal("\n[reiniciando terminal...]\n");
        startTerminalShell();
    }

    private void stopTerminalShell(boolean showMsg) {
        synchronized (terminalLock) {
            terminalAlive = false;
            Process p = terminalProcess;
            terminalProcess = null;
            if (terminalWriter != null) {
                try { terminalWriter.close(); } catch (Exception ignored) {}
                terminalWriter = null;
            }
            if (p != null) {
                try { p.destroy(); } catch (Exception ignored) {}
                try { p.destroyForcibly(); } catch (Exception ignored) {}
            }
        }
        if (showMsg) appendTerminal("[shell interrompido]\n");
    }

    private void applyNoturnoJdkToEnv(Map<String, String> env) {
        applyNoturnoJdkToEnv(env, getCurrentWorkspaceRootCached());
    }

    private void applyNoturnoJdkToEnv(Map<String, String> env, String workspaceRoot) {
        try {
            File cfg = new File(System.getProperty("user.home"), ".noturno/jdks.json");
            if (!cfg.isFile()) return;
            String json = new String(java.nio.file.Files.readAllBytes(cfg.toPath()), StandardCharsets.UTF_8);
            String path = null;
            if (workspaceRoot != null && !workspaceRoot.trim().isEmpty()) {
                path = extractJsonStringFromMap(json, "projectJdks", workspaceRoot);
            }
            if (path == null || path.trim().isEmpty() || "null".equals(path)) path = extractJsonString(json, "noturnoJdkPath");
            if (path == null || path.trim().isEmpty() || "null".equals(path)) return;
            File home = new File(path.trim());
            File bin = new File(home, "bin");
            if (!home.isDirectory() || !bin.isDirectory()) return;
            env.put("JAVA_HOME", home.getAbsolutePath());
            String pathKey = "PATH";
            for (String k : env.keySet()) { if ("PATH".equalsIgnoreCase(k)) { pathKey = k; break; } }
            String old = env.get(pathKey);
            String binPath = bin.getAbsolutePath();
            if (old == null || old.trim().isEmpty()) env.put(pathKey, binPath);
            else if (!old.toLowerCase(Locale.ROOT).startsWith(binPath.toLowerCase(Locale.ROOT) + ";") && !old.equalsIgnoreCase(binPath))
                env.put(pathKey, binPath + ";" + old);
        } catch (Exception ignored) {}
    }

    private void interruptTerminal() {
        // Without ConPTY, true Ctrl+C is limited. Best-effort: destroy and restart or send Ctrl+C char.
        // Sending 0x03 works only in PTY; on piped process it may not interrupt. We destroy current process and restart.
        appendTerminal("\n[interrompendo processo do shell...]\n");
        stopTerminalShell(false);
        startTerminalShell();
    }

    // --------------------- Status/connection ---------------------

        private void connectBackendAndOllama() {
        final String base = apiBase();
        status("Conectando ao backend/Ollama...");
        log("[conectar] Verificando backend e Ollama...");
        Task<String> t = new Task<String>() {
            @Override protected String call() throws Exception {
                boolean backendOk = false;
                // O backend embutido pode estar subindo: tenta por alguns segundos.
                for (int attempt = 0; attempt < 3 && !backendOk; attempt++) {
                    try { httpGetRaw(base + "/workspace/root", false, null); backendOk = true; } catch (Exception ignored) {}
                    if (!backendOk) {
                        try { httpGetRaw(base + "/chat/status", true, apiKey()); backendOk = true; } catch (Exception ignored) {}
                    }
                    if (!backendOk && attempt < 2) {
                        try { Thread.sleep(1000); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
                    }
                }
                if (!backendOk) return "BACKEND_OFF";

                if (isOllamaRunningLocal()) return "OK";

                startOllamaLocalProcess();
                for (int i = 0; i < 20; i++) {
                    if (isCancelled()) return "CANCELLED";
                    Thread.sleep(1000);
                    if (isOllamaRunningLocal()) return "STARTED";
                }
                return isOllamaRunningLocal() ? "STARTED" : "OLLAMA_TIMEOUT";
            }
        };
        t.setOnSucceeded(e -> {
            String r = t.getValue();
            if ("BACKEND_OFF".equals(r)) {
                status("Backend n\u00e3o conectado");
                showError("Backend n\u00e3o conectado",
                        "N\u00e3o foi poss\u00edvel acessar o backend em " + base + ".\n\n" +
                        "Se voc\u00ea abriu pelo c\u00f3digo-fonte, inicie o backend Spring Boot.\n" +
                        "Se abriu pelo JAR, verifique se a porta 8080 est\u00e1 livre.");
                if (ollamaLabel != null) {
                    ollamaLabel.setText("Sem conex\u00e3o");
                    ollamaLabel.getStyleClass().removeAll("conn-ok", "conn-off", "conn-err");
                    ollamaLabel.getStyleClass().add("conn-err");
                }
                return;
            }
            if ("OLLAMA_TIMEOUT".equals(r)) {
                status("Ollama n\u00e3o respondeu");
                log("[conectar] Ollama n\u00e3o respondeu ap?s tentativa de inicializa??o.");
                showError("Ollama n\u00e3o iniciou",
                        "Tentei iniciar o Ollama localmente, mas ele n\u00e3o respondeu em http://localhost:11434.\n\n" +
                        "Verifique se o Ollama est\u00e1 instalado e no PATH do Windows.\n" +
                        "Voc\u00ea tamb\u00e9m pode iniciar manualmente em um terminal:\n" +
                        "  ollama serve");
                checkStatus();
                return;
            }
            if ("STARTED".equals(r)) {
                log("[conectar] Ollama iniciado com sucesso.");
                status("Ollama iniciado");
            } else {
                log("[conectar] Ollama j\u00e1 estava em execu\u00e7\u00e3o.");
            }
            checkStatus();
            refreshModels();
            refreshWorkspace();
            refreshWorkspaceRootLabel();
            loadChangeApprovalConfig();
        });
        t.setOnFailed(e -> {
            Throwable err = t.getException();
            String msg = err == null ? "Falha desconhecida ao conectar" : err.getMessage();
            log("[erro conectar] " + msg);
            showError("Erro ao conectar", msg);
            if (ollamaLabel != null) {
                ollamaLabel.setText("Sem conex\u00e3o");
                ollamaLabel.getStyleClass().removeAll("conn-ok", "conn-off", "conn-err");
                ollamaLabel.getStyleClass().add("conn-err");
            }
        });
        Thread th = new Thread(t, "connect-ollama");
        th.setDaemon(true);
        th.start();
    }

    private boolean isOllamaRunningLocal() {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL("http://localhost:11434/api/tags").openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(1500);
            conn.setReadTimeout(2000);
            int code = conn.getResponseCode();
            return code >= 200 && code < 300;
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) try { conn.disconnect(); } catch (Exception ignored) {}
        }
    }

    private void startOllamaLocalProcess() throws Exception {
        if (isOllamaRunningLocal()) return;
        log("[conectar] Iniciando Ollama (ollama serve)...");
        // Sa?da vai para um log tempor?rio para n?o bloquear o processo.
        File ollamaLog = new File(System.getProperty("java.io.tmpdir"), "noturno_ollama.log");
        try {
            // Windows: inicia em background sem abrir janela nova bloqueante
            ProcessBuilder pb = new ProcessBuilder("cmd", "/c", "start", "", "/B", "ollama", "serve");
            pb.redirectErrorStream(true);
            pb.redirectOutput(ProcessBuilder.Redirect.appendTo(ollamaLog));
            pb.start();
        } catch (Exception ex) {
            // fallback
            ProcessBuilder pb = new ProcessBuilder("powershell", "-NoProfile", "-WindowStyle", "Hidden",
                    "-Command", "Start-Process -FilePath 'ollama' -ArgumentList 'serve' -WindowStyle Hidden");
            pb.redirectErrorStream(true);
            pb.redirectOutput(ProcessBuilder.Redirect.appendTo(ollamaLog));
            pb.start();
        }
    }

    private void checkStatus() {
        checkStatus(4);
    }

    private void checkStatus(final int retriesLeft) {
        runAsync("Testando conex\u00e3o...", new Task<String>() {
            @Override protected String call() throws Exception { return httpGet(apiBase() + "/chat/status", true); }
        }, result -> {
            String raw = result == null ? "" : result.trim();
            String available = extractJsonString(raw, "available");
            String msg = extractJsonString(raw, "message");
            String lower = raw.toLowerCase(Locale.ROOT);

            boolean ollamaOk = "true".equalsIgnoreCase(available)
                    || (msg != null && msg.toLowerCase(Locale.ROOT).contains("is running"))
                    || lower.contains("ollama is running");

            // Qualquer resposta HTTP 200 do endpoint j? confirma backend acess?vel.
            boolean backendOk = !raw.isEmpty();

            if (backendOk && ollamaOk) {
                ollamaLabel.setText("Ollama on");
                ollamaLabel.getStyleClass().removeAll("conn-ok", "conn-off", "conn-err");
                ollamaLabel.getStyleClass().add("conn-ok");
                status("Ollama conectado");
            } else if (backendOk) {
                ollamaLabel.setText("Ollama off");
                ollamaLabel.getStyleClass().removeAll("conn-ok", "conn-off", "conn-err");
                ollamaLabel.getStyleClass().add("conn-err");
                status("Ollama indispon\u00edvel (clique em Conectar para iniciar)");
            } else {
                ollamaLabel.setText("Sem conex\u00e3o");
                ollamaLabel.getStyleClass().removeAll("conn-ok", "conn-off", "conn-err");
                ollamaLabel.getStyleClass().add("conn-err");
                status("Sem conex\u00e3o");
            }
            updateChatContextChip();
            log("[status] " + (msg != null ? msg : raw));
        }, err -> {
            // Fallback: tenta endpoint que responde JSON para confirmar backend
            runAsync("Testando conex\u00e3o...", new Task<String>() {
                @Override protected String call() throws Exception { return httpGet(apiBase() + "/workspace/root", true); }
            }, r2 -> {
                ollamaLabel.setText("Ollama off");
                ollamaLabel.getStyleClass().removeAll("conn-ok", "conn-off", "conn-err");
                ollamaLabel.getStyleClass().add("conn-err");
                status("Ollama indispon\u00edvel (status n\u00e3o confirmado)");
                log("[status] fallback workspace/root ok");
            }, err2 -> {
                if (retriesLeft > 0) {
                    // O backend embutido pode ainda estar subindo: tenta novamente em 2s.
                    Timeline retry = new Timeline(new KeyFrame(Duration.seconds(2), ev -> checkStatus(retriesLeft - 1)));
                    retry.play();
                    log("[status] backend indispon\u00edvel, tentando novamente (" + retriesLeft + ")...");
                    return;
                }
                ollamaLabel.setText("Sem conex\u00e3o");
                ollamaLabel.getStyleClass().removeAll("conn-ok", "conn-off", "conn-err");
                ollamaLabel.getStyleClass().add("conn-err");
                log("[erro status] " + err.getMessage());
                status("Erro de conex\u00e3o");
            });
        });
    }

    private void refreshModels() {
        runAsync("Buscando modelos...", new Task<String>() {
            @Override protected String call() throws Exception { return httpGet(apiBase() + "/chat/models", false); }
        }, result -> {
            List<String> models = extractJsonStringArray(result, "models");
            String current = modelBox.getValue();
            if (!models.isEmpty()) {
                modelBox.getItems().setAll(models);
                if (current != null && models.contains(current)) modelBox.setValue(current);
                else modelBox.setValue(models.get(0));
                log("[modelos] " + models);
            } else {
                log("[modelos] nenhum modelo retornado (Ollama pode estar off).");
            }
        }, err -> log("[erro modelos] " + err.getMessage()));
    }

    // --------------------- HTTP helpers (Java 8) ---------------------

    private String apiBase() { String base = apiBaseField.getText().trim(); while (base.endsWith("/")) base = base.substring(0, base.length() - 1); return base; }
    private String apiKey() { return apiKeyField.getText() == null ? "" : apiKeyField.getText().trim(); }

    private String httpGet(String urlStr, boolean auth) throws Exception {
        return httpGetRaw(urlStr, auth, apiKey());
    }

    private String httpGetRaw(String urlStr, boolean auth, String key) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(30000);
        if (auth) conn.setRequestProperty("X-API-KEY", key == null ? "" : key);
        return readResponse(conn);
    }

    private String httpGetLimited(String urlStr, boolean auth, int maxBytes) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(30000);
        if (auth) conn.setRequestProperty("X-API-KEY", apiKey());
        return readResponse(conn, maxBytes);
    }

    private String httpSend(String urlStr, String method, String jsonBody, boolean auth) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(120000);
        conn.setRequestProperty("Accept", "application/json");
        if (auth) conn.setRequestProperty("X-API-KEY", apiKey());
        if (jsonBody != null && !jsonBody.isEmpty()) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
            OutputStream os = conn.getOutputStream();
            try { os.write(bytes); } finally { os.close(); }
        }
        return readResponse(conn);
    }

    private String readResponse(HttpURLConnection conn) throws Exception {
        return readResponse(conn, Integer.MAX_VALUE);
    }

    private String readResponse(HttpURLConnection conn, int maxBytes) throws Exception {
        int code = conn.getResponseCode();
        InputStream is = null;
        try {
            is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            if (is == null) {
                if (code >= 200 && code < 300) return "";
                throw new IOException("HTTP " + code);
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096]; int n; int total = 0;
            while ((n = is.read(buf)) != -1) {
                int allow = maxBytes - total;
                if (allow <= 0) {
                    // descarta resto (evita OOM/travamento)
                    while (is.read(buf) != -1) { /* drain */ }
                    break;
                }
                int toWrite = Math.min(n, allow);
                baos.write(buf, 0, toWrite);
                total += toWrite;
            }
            String body = new String(baos.toByteArray(), StandardCharsets.UTF_8);
            if (code < 200 || code >= 300) {
                String msg = extractJsonString(body, "message");
                if (msg == null) msg = extractJsonString(body, "error");
                throw new IOException("HTTP " + code + (msg != null ? ": " + msg : (body.isEmpty() ? "" : ": " + trimForError(body))));
            }
            if (total >= maxBytes && maxBytes != Integer.MAX_VALUE) {
                // marca truncamento de forma simples (o JSON pode ficar incompleto; tratamos no chamador)
                return body;
            }
            return body;
        } finally {
            if (is != null) try { is.close(); } catch (IOException ignored) {}
            conn.disconnect();
        }
    }

    private String trimForError(String s) { String t = s.replaceAll("\\s+", " ").trim(); return t.length() > 300 ? t.substring(0, 300) + "..." : t; }

    // --------------------- JSON helpers ---------------------

    private static String jsonQuote(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        sb.append('"');
        return sb.toString();
    }


    // Best-effort para respostas JSON truncadas (extrai "key":"... at? onde houver)
    private static String extractJsonStringLoose(String json, String key) {
        if (json == null) return null;
        String pattern = "\"" + Pattern.quote(key) + "\"\\s*:\\s*\"";
        Matcher m = Pattern.compile(pattern).matcher(json);
        if (!m.find()) return null;
        int start = m.end();
        StringBuilder out = new StringBuilder();
        boolean esc = false;
        for (int i = start; i < json.length(); i++) {
            char c = json.charAt(i);
            if (esc) {
                switch (c) {
                    case 'n': out.append('\n'); break;
                    case 'r': out.append('\r'); break;
                    case 't': out.append('\t'); break;
                    case '"': out.append('"'); break;
                    case '\\': out.append('\\'); break;
                    case '/': out.append('/'); break;
                    case 'b': out.append('\b'); break;
                    case 'f': out.append('\f'); break;
                    case 'u':
                        if (i + 4 < json.length()) {
                            String hex = json.substring(i + 1, i + 5);
                            try { out.append((char) Integer.parseInt(hex, 16)); i += 4; }
                            catch (Exception ex) { out.append("\\u"); }
                        }
                        break;
                    default: out.append(c); break;
                }
                esc = false;
            } else if (c == '\\') {
                esc = true;
            } else if (c == '"') {
                return out.toString(); // fechado normalmente
            } else {
                out.append(c);
            }
        }
        // truncado sem aspas finais
        return out.toString();
    }
    private static java.util.List<String> extractJsonObjects(String json, String key) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        if (json == null || key == null) return out;
        String marker = "\"" + key + "\"";
        int k = json.indexOf(marker);
        if (k < 0) return out;
        int arr = json.indexOf('[', k);
        if (arr < 0) return out;
        int depth = 0; int start = -1; boolean inStr = false; boolean esc = false;
        for (int i = arr; i < json.length(); i++) {
            char c = json.charAt(i);
            if (inStr) {
                if (esc) { esc = false; continue; }
                if (c == '\\') { esc = true; continue; }
                if (c == '"') inStr = false;
                continue;
            }
            if (c == '"') { inStr = true; continue; }
            if (c == '{') { if (depth == 0) start = i; depth++; }
            else if (c == '}') { depth--; if (depth == 0 && start >= 0) { out.add(json.substring(start, i + 1)); start = -1; } }
            else if (c == ']' && depth == 0) break;
        }
        return out;
    }

    private static String extractJsonStringFromMap(String json, String mapKey, String entryKey) {
        if (json == null || mapKey == null || entryKey == null) return null;
        String marker = "\"" + mapKey + "\"";
        int k = json.indexOf(marker);
        if (k < 0) return null;
        int obj = json.indexOf('{', k);
        if (obj < 0) return null;
        int depth = 0; boolean inStr = false; boolean esc = false; int end = obj;
        for (int i = obj; i < json.length(); i++) {
            char c = json.charAt(i);
            if (inStr) { if (esc) { esc = false; continue; } if (c == '\\') { esc = true; continue; } if (c == '"') inStr = false; continue; }
            if (c == '"') { inStr = true; continue; }
            if (c == '{') depth++; else if (c == '}') { depth--; if (depth == 0) { end = i; break; } }
        }
        String sub = json.substring(obj, Math.min(end + 1, json.length()));
        // try both raw and escaped key
        String v = extractJsonString(sub, entryKey);
        if (v != null) return v;
        String escKey = entryKey.replace("\\", "\\\\");
        return extractJsonString(sub, escKey);
    }

    private static String extractJsonString(String json, String key) {
        if (json == null) return null;
        String pattern = "\"" + Pattern.quote(key) + "\"\\s*:\\s*\"";
        Matcher m = Pattern.compile(pattern).matcher(json);
        if (!m.find()) return null;
        int start = m.end();
        StringBuilder out = new StringBuilder();
        boolean esc = false;
        for (int i = start; i < json.length(); i++) {
            char c = json.charAt(i);
            if (esc) {
                switch (c) {
                    case 'n': out.append('\n'); break;
                    case 'r': out.append('\r'); break;
                    case 't': out.append('\t'); break;
                    case '"': out.append('"'); break;
                    case '\\': out.append('\\'); break;
                    case '/': out.append('/'); break;
                    case 'b': out.append('\b'); break;
                    case 'f': out.append('\f'); break;
                    case 'u':
                        if (i + 4 < json.length()) {
                            String hex = json.substring(i + 1, i + 5);
                            try { out.append((char) Integer.parseInt(hex, 16)); } catch (Exception ignored) { out.append("\\u").append(hex); }
                            i += 4;
                        }
                        break;
                    default: out.append(c);
                }
                esc = false;
            } else if (c == '\\') { esc = true; }
            else if (c == '"') { return out.toString(); }
            else { out.append(c); }
        }
        return null;
    }

    private static String extractJsonRaw(String json, String key) {
        if (json == null) return null;
        Pattern p = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(-\\d+|true|false|null)");
        Matcher m = p.matcher(json);
        if (m.find()) return m.group(1);
        return null;
    }

    private static int extractJsonInt(String json, String key) {
        if (json == null) return 0;
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*(-?\\d+)").matcher(json);
        if (!m.find()) return 0;
        try { return Integer.parseInt(m.group(1)); } catch (Exception ignored) { return 0; }
    }

    /** Extrai um objeto JSON aninhado, mantendo as chaves, para reusar os helpers de campo. */
    private static String extractJsonObject(String json, String key) {
        if (json == null) return null;
        Pattern p = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\\{");
        Matcher m = p.matcher(json);
        if (!m.find()) return null;
        int start = m.end() - 1;
        int depth = 0;
        boolean inString = false;
        boolean esc = false;
        for (int i = start; i < json.length(); i++) {
            char c = json.charAt(i);
            if (inString) {
                if (esc) esc = false;
                else if (c == '\\') esc = true;
                else if (c == '"') inString = false;
                continue;
            }
            if (c == '"') inString = true;
            else if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return json.substring(start, i + 1);
            }
        }
        return null;
    }

    private static List<String> extractJsonStringListItems(String json) {
        List<String> result = new ArrayList<String>();
        if (json == null) return result;
        int start = json.indexOf('[');
        if (start < 0) return result;
        int end = json.lastIndexOf(']');
        if (end <= start) return result;
        String inner = json.substring(start + 1, end);
        Pattern p = Pattern.compile("\"((?:\\\\.|[^\"\\\\])*)\"");
        Matcher m = p.matcher(inner);
        while (m.find()) result.add(unescapeJsonString(m.group(1)));
        return result;
    }

    private static List<String> extractJsonStringArray(String json, String key) {
        List<String> result = new ArrayList<String>();
        if (json == null) return result;
        Pattern p = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\\[([^\\]]*)\\]", Pattern.DOTALL);
        Matcher m = p.matcher(json);
        if (!m.find()) return result;
        String inner = m.group(1);
        Pattern s = Pattern.compile("\"((:\\\\.|[^\"\\\\])*)\"");
        Matcher sm = s.matcher(inner);
        while (sm.find()) result.add(unescapeJsonString(sm.group(1)));
        return result;
    }

    private static String unescapeJsonString(String s) {
        StringBuilder out = new StringBuilder();
        boolean esc = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (esc) {
                switch (c) {
                    case 'n': out.append('\n'); break;
                    case 'r': out.append('\r'); break;
                    case 't': out.append('\t'); break;
                    case '"': out.append('"'); break;
                    case '\\': out.append('\\'); break;
                    case '/': out.append('/'); break;
                    case 'b': out.append('\b'); break;
                    case 'f': out.append('\f'); break;
                    case 'u':
                        if (i + 4 < s.length()) {
                            String hex = s.substring(i + 1, i + 5);
                            try { out.append((char) Integer.parseInt(hex, 16)); } catch (Exception ignored) { out.append("\\u").append(hex); }
                            i += 4;
                        }
                        break;
                    default: out.append(c);
                }
                esc = false;
            } else if (c == '\\') { esc = true; } else { out.append(c); }
        }
        return out.toString();
    }

    private static List<WorkspaceItemDto> parseWorkspaceItems(String json) {
        List<WorkspaceItemDto> items = new ArrayList<WorkspaceItemDto>();
        if (json == null) return items;
        // Match each JSON object in the array (non-greedy / no nested braces expected)
        Pattern obj = Pattern.compile("\\{([^{}]*)\\}", Pattern.DOTALL);
        Matcher m = obj.matcher(json);
        while (m.find()) {
            String o = m.group(1);
            String path = extractJsonString("{" + o + "}", "path");
            String type = extractJsonString("{" + o + "}", "type");
            if (path != null && type != null) items.add(new WorkspaceItemDto(path, type));
        }
        return items;
    }

    private static String urlEnc(String s) throws Exception { return URLEncoder.encode(s, "UTF-8"); }

    private static String join(List<String> items, String sep) { StringBuilder sb = new StringBuilder(); for (int i = 0; i < items.size(); i++) { if (i > 0) sb.append(sep); sb.append(items.get(i)); } return sb.toString(); }

    // --------------------- UI helpers ---------------------

    private interface UiSuccess { void ok(String result); }
    private interface UiError { void err(Exception e); }

    private void runAsync(String statusMsg, final Task<String> task, final UiSuccess onOk, final UiError onErr) {
        if (statusMsg != null && !statusMsg.trim().isEmpty()) status(statusMsg);
        task.setOnSucceeded(e -> onOk.ok(task.getValue()));
        task.setOnFailed(e -> { Throwable ex = task.getException(); Exception err = (ex instanceof Exception) ? (Exception) ex : new Exception(String.valueOf(ex)); onErr.err(err); });
        Thread t = new Thread(task, "ide-llm-task");
        t.setDaemon(true);
        t.start();
    }

    // --------------------- Chat rendering ---------------------

    private void clearChat() {
        if (chatMessages == null) return;
        chatMessages.getChildren().clear();
        chatTypingNode = null;
        chatEmptyState = buildChatEmptyState();
        chatMessages.getChildren().add(chatEmptyState);
        updateChatContextChip();
    }

    /** Re-renderiza a conversa em mem?ria (mant?m hist?rico ao reconstruir painel). */
    private void renderConversationHistory() {
        if (chatMessages == null) return;
        chatMessages.getChildren().clear();
        chatTypingNode = null;
        chatEmptyState = null;
        if (conversation == null || conversation.isEmpty()) {
            chatEmptyState = buildChatEmptyState();
            chatMessages.getChildren().add(chatEmptyState);
        } else {
            for (Map<String, String> m : conversation) {
                if (m == null) continue;
                String role = m.get("role");
                String content = m.get("content");
                if ("user".equals(role)) addUserMessageNode(content);
                else if ("assistant".equals(role)) addAssistantMessageNode(content, null, false);
            }
        }
        updateChatContextChip();
        scrollChatToBottom();
    }

    private Node buildChatEmptyState() {
        VBox box = new VBox(10);
        box.setAlignment(Pos.CENTER);
        box.setPadding(new Insets(28, 18, 24, 18));
        box.getStyleClass().add("chat-empty");
        Label icon = new Label("\u2726");
        icon.getStyleClass().add("chat-empty-icon");
        Label title = new Label("Como posso ajudar no seu c\u00f3digo?");
        title.getStyleClass().add("chat-empty-title");
        Label sub = new Label("Uso o contexto do workspace e do arquivo aberto no editor. Selecione um trecho para respostas mais precisas.");
        sub.getStyleClass().add("chat-empty-sub");
        sub.setWrapText(true);
        sub.setMaxWidth(320);
        sub.setTextAlignment(TextAlignment.CENTER);

        FlowPane suggestions = new FlowPane(8, 8);
        suggestions.setAlignment(Pos.CENTER);
        suggestions.getChildren().addAll(
                suggestionChip("Explique este c\u00f3digo", "Explique detalhadamente o c\u00f3digo em contexto, descrevendo finalidade, funcionamento e depend\u00eancias."),
                suggestionChip("Identifique erros", "Analise o c\u00f3digo em contexto, identifique poss\u00edveis erros e riscos, e proponha corre\u00e7\u00f5es."),
                suggestionChip("Sugira melhorias", "Analise o c\u00f3digo em contexto e sugira melhorias de legibilidade, manuten\u00e7\u00e3o e performance."),
                suggestionChip("Gere testes", "Analise o c\u00f3digo em contexto e sugira testes unit\u00e1rios para os principais cen\u00e1rios."),
                suggestionChip("Documente este m\u00e9todo", "Crie documenta\u00e7\u00e3o t\u00e9cnica para o c\u00f3digo em contexto, explicando responsabilidades, par\u00e2metros e retorno.")
        );

        box.getChildren().addAll(icon, title);
        String pname = projectName(currentWorkspaceRoot);
        if (!pname.isEmpty()) {
            Label project = new Label("Projeto: " + pname);
            project.getStyleClass().add("chat-empty-project");
            box.getChildren().add(project);
        }
        box.getChildren().addAll(sub, suggestions);
        return box;
    }

    private Button suggestionChip(String label, String instruction) {
        Button b = new Button(label);
        b.getStyleClass().addAll("ghost-btn", "small-btn", "suggestion-chip");
        b.setOnAction(e -> quickAction(instruction));
        return b;
    }

    private void removeEmptyState() {
        if (chatMessages != null && chatEmptyState != null) {
            chatMessages.getChildren().remove(chatEmptyState);
            chatEmptyState = null;
        }
    }

    private void scrollChatToBottom() {
        if (chatScroll == null) return;
        Platform.runLater(new Runnable() {
            @Override public void run() {
                chatScroll.applyCss();
                chatScroll.layout();
                chatScroll.setVvalue(1.0);
                Platform.runLater(new Runnable() {
                    @Override public void run() {
                        chatScroll.layout();
                        chatScroll.setVvalue(1.0);
                    }
                });
            }
        });
    }

    private void addUserMessage(String text) {
        if (chatMessages == null) return;
        removeEmptyState();
        addUserMessageNode(text);
        scrollChatToBottom();
    }

    private void addUserMessageNode(String text) {
        VBox bubble = new VBox(6);
        bubble.getStyleClass().addAll("msg", "msg-user");
        bubble.setMaxWidth(760);
        Node body = renderMarkdown(formatUserMessageForDisplay(text));
        bubble.getChildren().add(body);
        attachCopyContextMenu(bubble, text);

        HBox row = new HBox(bubble);
        row.setAlignment(Pos.CENTER_RIGHT);
        row.setMaxWidth(Double.MAX_VALUE);
        chatMessages.getChildren().add(row);
    }

    /** Menu de contexto "Copiar" para qualquer bolha do chat (o texto das bolhas nao e selecionavel). */
    private void attachCopyContextMenu(Node node, String text) {
        if (node == null) return;
        final String content = text == null ? "" : text;
        ContextMenu menu = new ContextMenu();
        MenuItem copy = new MenuItem("Copiar mensagem");
        copy.setOnAction(e -> { copyToClipboard(content); status("Mensagem copiada"); });
        menu.getItems().add(copy);
        node.setOnContextMenuRequested(e -> menu.show(node, e.getScreenX(), e.getScreenY()));
    }

    private static String formatUserMessageForDisplay(String text) {
        if (text == null) return "";
        String t = text.replace("\r\n", "\n").replace("\r", "\n");
        String trimmed = t.trim();
        if (trimmed.isEmpty()) return "";
        if (trimmed.contains("```")) return t; // ja tem blocos markdown

        int lines = trimmed.split("\n", -1).length;
        String lower = trimmed.toLowerCase(Locale.ROOT);
        boolean looksXml = trimmed.startsWith("<?xml")
                || trimmed.startsWith("<!doctype")
                || (trimmed.startsWith("<") && trimmed.contains(">") && (trimmed.contains("</") || trimmed.contains("/>")));
        boolean looksCode = looksXml
                || (lines >= 2 && (trimmed.contains("{") && trimmed.contains("}")
                    || trimmed.contains(";")
                    || lower.startsWith("package ")
                    || lower.startsWith("import ")
                    || lower.startsWith("select ")
                    || lower.startsWith("public ")
                    || lower.startsWith("private ")
                    || lower.startsWith("class ")));
        if (!looksCode) return t;
        if (lines < 2 && trimmed.length() < 80) return t;

        String lang = detectFenceLang(trimmed);
        return "```" + lang + "\n" + t + "\n```";
    }

    private static String detectFenceLang(String trimmed) {
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.contains("xmlns:h") || lower.contains("xmlns:f") || lower.contains("xmlns:ui")
                || lower.contains("xmlns:p") || lower.contains("<ui:composition") || lower.contains("<h:")) return "xhtml";
        if (trimmed.startsWith("<?xml") || trimmed.startsWith("<!doctype") || (trimmed.startsWith("<") && trimmed.contains("</"))) return "xml";
        if (lower.startsWith("select ") || lower.startsWith("insert ") || lower.startsWith("update ") || lower.startsWith("create table")) return "sql";
        if (lower.startsWith("package ") || lower.startsWith("import java") || lower.contains("public class ")) return "java";
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) return "json";
        if (lower.startsWith("def ") || lower.startsWith("import ") && lower.contains(":")) return "";
        return "";
    }

    /** Cabecalho das mensagens do assistente: icone do Ollama + nome. */
    private HBox buildAssistantHead() {
        Node icon;
        java.net.URL iconUrl = getClass().getResource("/ollama.png");
        if (iconUrl != null) {
            ImageView iv = new ImageView(iconUrl.toExternalForm());
            iv.setFitWidth(16);
            iv.setFitHeight(16);
            iv.setPreserveRatio(true);
            icon = iv;
        } else {
            icon = new Label("\u2726");
        }
        Label who = new Label("Ollama");
        who.getStyleClass().add("msg-author-assistant");
        HBox head = new HBox(6, icon, who);
        head.setAlignment(Pos.CENTER_LEFT);
        return head;
    }

    private void showStreamingAssistant() {
        if (chatMessages == null) return;
        removeEmptyState();
        VBox bubble = new VBox(8);
        bubble.getStyleClass().addAll("msg", "msg-assistant");
        bubble.setMaxWidth(Double.MAX_VALUE);
        HBox head = buildAssistantHead();

        chatStreamingBox = new VBox(8);
        chatStreamingBox.getStyleClass().add("md-root");
        chatStreamingLabel = new Label("Pensando");
        chatStreamingLabel.setWrapText(true);
        chatStreamingLabel.getStyleClass().add("msg-body");
        chatStreamingLabel.setStyle("-fx-text-fill: #e3e7ee; -fx-font-size: 13px;");
        // Apenas o texto com os pontinhos animados (sem spinner/efeito amarelo).
        chatStreamingBox.getChildren().add(chatStreamingLabel);

        bubble.getChildren().addAll(head, chatStreamingBox);
        chatStreamingRow = new HBox(bubble);
        chatStreamingRow.setAlignment(Pos.CENTER_LEFT);
        chatStreamingRow.setMaxWidth(Double.MAX_VALUE);
        chatMessages.getChildren().add(chatStreamingRow);

        chatStreamingBuffer.setLength(0);
        streamingStarted = false;
        chatStatusText = null;
        startThinkingAnimation();
        scrollChatToBottom();
    }

    private void startThinkingAnimation() {
        stopThinkingAnimation();
        if (chatStreamingLabel == null) return;
        thinkingTicks = 0;
        thinkingActivity = null;
        // Atualiza a cada 500ms: pontinhos em movimento + tempo decorrido + atividade atual.
        thinkingAnim = new Timeline(new KeyFrame(Duration.millis(500), e -> updateThinkingLabel()));
        thinkingAnim.setCycleCount(Timeline.INDEFINITE);
        thinkingAnim.play();
    }

    private void updateThinkingLabel() {
        if (streamingStarted || chatStreamingLabel == null) return;
        thinkingTicks++;
        int dots = (thinkingTicks % 3) + 1;
        // Base = ultimo status do agente (ex.: "Analisando a solicitacao...") ou "Pensando".
        String base = (chatStatusText != null && !chatStatusText.trim().isEmpty())
                ? chatStatusText.trim() : "Pensando";
        // Remove pontinhos/finais para nao duplicar ao animar.
        base = base.replaceAll("[.\\s]+$", "");
        StringBuilder text = new StringBuilder(base);
        for (int i = 0; i < dots; i++) text.append('.');
        if (thinkingActivity != null && !thinkingActivity.isEmpty()) {
            text.append("  ").append(thinkingActivity);
        }
        int seconds = thinkingTicks / 2;
        if (seconds >= 3) text.append("  (").append(seconds).append("s)");
        chatStreamingLabel.setText(text.toString());
    }

    /** Mostra o que a IA esta fazendo enquanto pensa (ex.: arquivo em investigacao). */
    private void setThinkingActivity(String activity) {
        thinkingActivity = activity;
    }

    /**
     * Exibe o status atual do agente como indicador animado (pontinhos em movimento),
     * evitando que o usuario pense que a interface travou durante tarefas longas.
     */
    private void showChatStatus(String status) {
        if (status == null || status.trim().isEmpty()) return;
        String s = status.trim();
        // Status multilinha (ex.: plano do Agent) fica ilegível no label animado:
        // mostra um resumo curto no indicador e preserva o texto completo no painel de atividade.
        String first = s;
        int nl = s.indexOf('\n');
        if (nl >= 0) {
            first = s.substring(0, nl).trim();
            // Caso "Plano:" seguido do conteúdo na próxima linha.
            if (first.endsWith(":") && s.length() > nl + 1) {
                first = first.substring(0, first.length() - 1).trim();
            }
        }
        if (first.length() > 96) first = first.substring(0, 93) + "...";
        chatStatusText = first.isEmpty() ? "Pensando" : first;
        if (streamingStarted) return; // resposta ja comecou a ser renderizada no corpo
        if (thinkingAnim == null && chatStreamingLabel != null) {
            thinkingTicks = 0;
            startThinkingAnimation();
        }
        updateThinkingLabel();
    }

    private void stopThinkingAnimation() {
        if (thinkingAnim != null) {
            try { thinkingAnim.stop(); } catch (Exception ignored) {}
            thinkingAnim = null;
        }
    }

    private void appendStreamingToken(String token) {
        if (token == null || (chatStreamingLabel == null && chatStreamingBox == null)) return;
        if (!streamingStarted) {
            streamingStarted = true;
            stopThinkingAnimation();
            chatStatusText = null;
            if (chatStreamingBox != null) {
                chatStreamingBox.getChildren().clear();
                // durante stream renderizamos como markdown (throttled) para nao mostrar "###"/``` crus
                chatStreamingBox.getChildren().add(renderMarkdown(""));
            }
            chatStreamingLabel = null;
        }
        chatStreamingBuffer.append(token);
        // limita overhead em respostas enormes
        if (chatStreamingBuffer.length() > 20000) {
            chatStreamingBuffer.delete(0, chatStreamingBuffer.length() - 20000);
        }
        scheduleStreamingRender();
    }

    private void scheduleStreamingRender() {
        if (chatStreamingBox == null) return;
        if (streamRenderThrottle != null) return; // ja agendado
        streamRenderThrottle = new Timeline(new KeyFrame(Duration.millis(90), e -> {
            streamRenderThrottle = null;
            renderStreamingMarkdownNow();
        }));
        streamRenderThrottle.setCycleCount(1);
        streamRenderThrottle.play();
    }

    private void renderStreamingMarkdownNow() {
        if (chatStreamingBox == null) return;
        Node rendered = renderMarkdown(chatStreamingBuffer.toString());
        chatStreamingBox.getChildren().setAll(rendered);
        scrollChatToBottom();
    }

    private void finishStreaming(String markdown, List<String> commands) {
        stopThinkingAnimation();
        if (streamRenderThrottle != null) {
            try { streamRenderThrottle.stop(); } catch (Exception ignored) {}
            streamRenderThrottle = null;
        }
        chatStreamingBuffer.setLength(0);
        if (chatMessages != null && chatStreamingRow != null) {
            chatMessages.getChildren().remove(chatStreamingRow);
        }
        chatStreamingRow = null;
        chatStreamingLabel = null;
        chatStreamingBox = null;
        streamingStarted = false;
        addAssistantMessageNode(markdown, commands, true);
        scrollChatToBottom();
    }

    private void addAssistantMessage(String markdown, List<String> commands) {
        if (chatMessages == null) return;
        removeEmptyState();
        addAssistantMessageNode(markdown, commands, true);
        scrollChatToBottom();
    }

    private void addAssistantMessageNode(String markdown, List<String> commands, boolean allowActions) {
        VBox bubble = new VBox(8);
        bubble.getStyleClass().addAll("msg", "msg-assistant");
        bubble.setMaxWidth(Double.MAX_VALUE);

        HBox head = buildAssistantHead();

        final String copyText = markdown == null ? "" : markdown;

        bubble.getChildren().add(head);
        bubble.getChildren().add(renderMarkdown(markdown));
        attachCopyContextMenu(bubble, copyText);

        if (commands != null && !commands.isEmpty()) {
            FlowPane chips = new FlowPane(6, 6);
            chips.getStyleClass().add("cmd-chips");
            for (final String c : commands) {
                if (c == null || c.trim().isEmpty()) continue;
                Button runCmd = new Button("\u25B8 " + oneLine(c));
                runCmd.getStyleClass().add("cmd-chip");
                runCmd.setTooltip(new Tooltip("Executar no terminal"));
                runCmd.setOnAction(e -> runInTerminal(c));
                chips.getChildren().add(runCmd);
            }
            if (!chips.getChildren().isEmpty()) {
                Label lbl = new Label("Comandos sugeridos");
                lbl.getStyleClass().add("cmd-chips-label");
                bubble.getChildren().addAll(lbl, chips);
            }
        }

        if (allowActions) {
            HBox footer = new HBox(6);
            footer.setAlignment(Pos.CENTER_LEFT);
            footer.getStyleClass().add("msg-footer");
            Button copyResp = chatActionIcon(
                    "M16 1H4c-1.1 0-2 .9-2 2v14h2V3h12V1zm3 4H8c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h11c1.1 0 2-.9 2-2V7c0-1.1-.9-2-2-2zm0 16H8V7h11v14z",
                    "Copiar resposta",
                    e -> { copyToClipboard(copyText); status("Resposta copiada"); });
            Button regen = chatActionIcon(
                    "M17.65 6.35C16.2 4.9 14.21 4 12 4c-4.42 0-7.99 3.58-7.99 8s3.57 8 7.99 8c3.73 0 6.84-2.55 7.73-6h-2.08c-.82 2.33-3.04 4-5.65 4-3.31 0-6-2.69-6-6s2.69-6 6-6c1.66 0 3.14.69 4.22 1.78L13 11h7V4l-2.35 2.35z",
                    "Reenviar a \u00faltima pergunta",
                    e -> resendLastUserPrompt());
            footer.getChildren().addAll(copyResp, regen);
            bubble.getChildren().add(footer);
        }

        chatMessages.getChildren().add(bubble);
    }

    private void addErrorMessage(String text) {
        if (chatMessages == null) return;
        removeEmptyState();
        VBox bubble = new VBox(6);
        bubble.getStyleClass().addAll("msg", "msg-error");
        bubble.setMaxWidth(Double.MAX_VALUE);
        Label who = new Label("Erro");
        who.getStyleClass().add("msg-author");
        Node body = renderMarkdown(text == null ? "" : text);

        HBox actions = new HBox(8);
        Button retry = new Button("Tentar novamente");
        retry.getStyleClass().addAll("ghost-btn", "small-btn");
        retry.setOnAction(e -> resendLastUserPrompt());
        actions.getChildren().add(retry);

        bubble.getChildren().addAll(who, body, actions);
        chatMessages.getChildren().add(bubble);
        scrollChatToBottom();
    }

    private void showTyping() {
        if (chatMessages == null) return;
        hideTyping();
        HBox bubble = new HBox(10);
        bubble.setAlignment(Pos.CENTER_LEFT);
        bubble.getStyleClass().addAll("msg", "msg-assistant", "msg-typing");

        ProgressIndicator pi = new ProgressIndicator();
        pi.setPrefSize(16, 16);
        pi.setMaxSize(16, 16);
        pi.getStyleClass().add("typing-indicator");

        Label txt = new Label("Pensando");
        txt.getStyleClass().add("typing-text");

        Label dots = new Label("...");
        dots.getStyleClass().add("typing-dots");

        final Timeline tl = new Timeline(
                new KeyFrame(Duration.ZERO, e -> dots.setText(".")),
                new KeyFrame(Duration.millis(350), e -> dots.setText("..")),
                new KeyFrame(Duration.millis(700), e -> dots.setText("...")),
                new KeyFrame(Duration.millis(1050))
        );
        tl.setCycleCount(Timeline.INDEFINITE);
        tl.play();
        bubble.setUserData(tl);

        bubble.getChildren().addAll(pi, txt, dots);
        chatTypingNode = bubble;
        chatMessages.getChildren().add(bubble);
        scrollChatToBottom();
    }

    private void hideTyping() {
        if (chatMessages != null && chatTypingNode != null) {
            if (chatTypingNode.getUserData() instanceof Timeline) {
                ((Timeline) chatTypingNode.getUserData()).stop();
            }
            chatMessages.getChildren().remove(chatTypingNode);
            chatTypingNode = null;
        }
    }

    private void runInTerminal(String cmd) {
        if (terminalInput == null || cmd == null || cmd.trim().isEmpty()) return;
        terminalInput.setText(cmd.trim());
        runTerminalCommand();
    }

    private static String oneLine(String s) {
        if (s == null) return "";
        String t = s.replace("\r", "").replace("\n", " ").trim();
        return t.length() > 60 ? t.substring(0, 57) + "\u2026" : t;
    }

    private static boolean isBullet(String trimmed) {
        if (trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ")) return true;
        int dot = trimmed.indexOf(". ");
        if (dot > 0 && dot <= 3) {
            boolean num = true;
            for (int i = 0; i < dot; i++) if (!Character.isDigit(trimmed.charAt(i))) { num = false; break; }
            return num;
        }
        return false;
    }

    private static boolean isHr(String trimmed) {
        if (trimmed.length() < 3) return false;
        char c = trimmed.charAt(0);
        if (c != '-' && c != '*' && c != '_') return false;
        for (int i = 0; i < trimmed.length(); i++) if (trimmed.charAt(i) != c) return false;
        return true;
    }

    private static boolean isTableRow(String trimmed) {
        return trimmed != null && trimmed.indexOf('|') >= 0;
    }

    private static boolean isTableSeparator(String s) {
        s = s == null ? "" : s.trim();
        if (s.isEmpty() || s.indexOf('-') < 0) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '-' && c != '|' && c != ':' && c != ' ') return false;
        }
        return true;
    }

    private static List<String> splitTableRow(String row) {
        String s = row == null ? "" : row.trim();
        if (s.startsWith("|")) s = s.substring(1);
        if (s.endsWith("|")) s = s.substring(0, s.length() - 1);
        List<String> cells = new ArrayList<String>();
        for (String cell : s.split("\\|", -1)) cells.add(cell.trim());
        return cells;
    }

    private Node buildTable(List<String> header, List<List<String>> rows) {
        GridPane grid = new GridPane();
        grid.getStyleClass().add("md-table");
        int cols = 0;
        for (List<String> r : rows) cols = Math.max(cols, r.size());
        cols = Math.max(cols, header.size());
        for (int c = 0; c < cols; c++) {
            ColumnConstraints cc = new ColumnConstraints();
            cc.setHgrow(Priority.SOMETIMES);
            grid.getColumnConstraints().add(cc);
        }
        for (int c = 0; c < cols; c++) {
            String txt = c < header.size() ? header.get(c) : "";
            TextFlow tf = new TextFlow();
            tf.getStyleClass().addAll("md-th", "md-para");
            appendInline(tf, txt);
            grid.add(tf, c, 0);
        }
        for (int r = 0; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            for (int c = 0; c < cols; c++) {
                String txt = c < row.size() ? row.get(c) : "";
                TextFlow tf = new TextFlow();
                tf.getStyleClass().addAll("md-td", "md-para");
                appendInline(tf, txt);
                grid.add(tf, c, r + 1);
            }
        }
        return grid;
    }

    // Normalizacao defensiva APENAS para exibicao: nao altera o texto original armazenado.
    // Corrige casos em que marcadores de bloco chegam colados (ex.: "texto###Titulo" ou "texto1. Item"),
    // sem tocar dentro de blocos de codigo fenced.
    private static String normalizeMarkdownForDisplay(String md) {
        if (md == null || md.isEmpty()) return md;
        String[] lines = md.split("\n", -1);
        StringBuilder out = new StringBuilder();
        boolean inFence = false;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                if (!inFence && out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append('\n');
                out.append(line);
                if (i < lines.length - 1) out.append('\n');
                inFence = !inFence;
                continue;
            }
            if (inFence) {
                out.append(line);
                if (i < lines.length - 1) out.append('\n');
                continue;
            }
            String fixed = line;
            // quebra antes de heading colado: "texto### Titulo" ou "texto###Titulo" (sem espaco)
            fixed = fixed.replaceAll("([^\\n#])(#{1,6})(?=[A-Za-z????????????????????????????????????0-9 ])", "$1\n$2");
            // garante espaco apos hashes quando faltar: "###Titulo" -> "### Titulo"
            fixed = fixed.replaceAll("(^|\\n)(#{1,6})([^#\\s])", "$1$2 $3");
            // quebra antes de fence colado
            fixed = fixed.replaceAll("([^\\n`])(```)", "$1\n$2");
            // quebra antes de lista numerada colada: "texto1. Item" / "texto:1. Item"
            fixed = fixed.replaceAll("([.:;!?\\)])(\\s*)(\\d+\\.\\s+)", "$1\n$3");
            // quebra antes de lista bullet colada: "texto- Item" (apenas apos pontuacao)
            fixed = fixed.replaceAll("([.:;!?\\)])(\\s*)([-*+]\\s+)", "$1\n$3");
            // pode ter inserido \n; processa cada segmento
            String[] segs = fixed.split("\n", -1);
            for (int si = 0; si < segs.length; si++) {
                String seg = splitGluedHeadingBody(segs[si]);
                out.append(seg);
                if (si < segs.length - 1) out.append('\n');
            }
            if (i < lines.length - 1) out.append('\n');
        }
        return out.toString();
    }

    private static String splitGluedHeadingBody(String line) {
        if (line == null) return line;
        String t = line.trim();
        if (!t.startsWith("#")) return line;
        int level = 0;
        while (level < t.length() && t.charAt(level) == '#') level++;
        if (level == 0 || level >= t.length() || t.charAt(level) != ' ') return line;
        String body = t.substring(level + 1);
        // Heuristica segura: "FinalidadeO arquivo" / "FuncionamentoO arquivo"
        // (minuscula + Maiuscula seguida de minuscula/espaco). Evita siglas comuns.
        for (int i = 1; i < body.length() - 1; i++) {
            char a = body.charAt(i - 1);
            char b = body.charAt(i);
            char c = body.charAt(i + 1);
            boolean boundary = Character.isLowerCase(a) && Character.isUpperCase(b)
                    && (Character.isLowerCase(c) || Character.isWhitespace(c));
            if (boundary) {
                String head = body.substring(0, i).trim();
                String rest = body.substring(i).trim();
                if (head.length() >= 3 && rest.length() >= 3) {
                    return t.substring(0, level + 1) + head + "\n\n" + rest;
                }
            }
        }
        return line;
    }

    private Node renderMarkdown(String markdown) {
        return renderMarkdown(markdown, null);
    }

    /** base != null habilita links relativos entre documentos da Knowledge Base NCI. */
    private Node renderMarkdown(String markdown, final String base) {
        VBox box = new VBox(10);
        box.getStyleClass().add("md-root");
        String md = markdown == null ? "" : markdown.replace("\r\n", "\n").replace("\r", "\n");
        md = normalizeMarkdownForDisplay(md);
        String[] lines = md.split("\n", -1);
        int[] codeStartLines = codeBlockStartLines(md);
        int codeBlockIndex = 0;
        int i = 0;
        while (i < lines.length) {
            String trimmed = lines[i].trim();

            if (trimmed.startsWith("```")) {
                String lang = trimmed.substring(3).trim();
                StringBuilder code = new StringBuilder();
                i++;
                while (i < lines.length && !lines[i].trim().startsWith("```")) {
                    code.append(lines[i]);
                    if (i < lines.length - 1) code.append("\n");
                    i++;
                }
                if (i < lines.length) i++; // closing fence
                int startLine = codeBlockIndex < codeStartLines.length ? codeStartLines[codeBlockIndex] : 1;
                codeBlockIndex++;
                box.getChildren().add(buildCodeBlock(lang, code.toString(), startLine));
                continue;
            }

            if (isHr(trimmed)) {
                Region hr = new Region();
                hr.getStyleClass().add("md-hr");
                hr.setMaxWidth(Double.MAX_VALUE);
                box.getChildren().add(hr);
                i++;
                continue;
            }

            if (trimmed.startsWith(">")) {
                StringBuilder quote = new StringBuilder();
                while (i < lines.length && lines[i].trim().startsWith(">")) {
                    String q = lines[i].trim().substring(1).trim();
                    if (quote.length() > 0) quote.append(' ');
                    quote.append(q);
                    i++;
                }
                TextFlow tf = new TextFlow();
                tf.getStyleClass().addAll("md-para", "md-quote");
                appendInline(tf, quote.toString(), base);
                box.getChildren().add(tf);
                continue;
            }

            if (isTableRow(trimmed) && i + 1 < lines.length && isTableSeparator(lines[i + 1])) {
                List<String> header = splitTableRow(lines[i]);
                i += 2;
                List<List<String>> rows = new ArrayList<List<String>>();
                while (i < lines.length && isTableRow(lines[i].trim())) {
                    rows.add(splitTableRow(lines[i]));
                    i++;
                }
                box.getChildren().add(buildTable(header, rows));
                continue;
            }

            if (trimmed.startsWith("#")) {
                int level = 0;
                while (level < trimmed.length() && trimmed.charAt(level) == '#') level++;
                String heading = trimmed.substring(level).trim();
                if (heading.isEmpty()) { i++; continue; }
                int hl = Math.min(level, 4);
                Text t = new Text(heading);
                t.getStyleClass().add("md-h" + hl);
                TextFlow tf = new TextFlow(t);
                tf.getStyleClass().addAll("md-para", "md-heading");
                if (hl <= 2) tf.getStyleClass().add("md-heading-rule");
                box.getChildren().add(tf);
                i++;
                continue;
            }

            if (isBullet(trimmed)) {
                // indentation level (2 spaces or tab)
                String raw = lines[i].replace("\t", "    ");
                int lead = 0; while (lead < raw.length() && raw.charAt(lead) == ' ') lead++;
                int level = Math.max(0, lead / 2);
                String indent = level <= 0 ? "" : String.format("%" + (level * 3) + "s", "");

                String content;
                String bulletText = "\u2022  ";
                if (trimmed.matches("^\\d+\\.\\s+.*")) {
                    int dot = trimmed.indexOf(". ");
                    String num = trimmed.substring(0, dot);
                    content = trimmed.substring(dot + 2).trim();
                    bulletText = num + ". ";
                } else {
                    content = trimmed.substring(2).trim();
                    if (level == 1) bulletText = "\u25E6  ";
                    else if (level >= 2) bulletText = "\u25AA  ";
                }
                Text bullet = new Text(indent + bulletText);
                bullet.getStyleClass().add("md-bullet");
                TextFlow tf = new TextFlow(bullet);
                tf.getStyleClass().addAll("md-para", "md-list");
                appendInline(tf, content, base);
                box.getChildren().add(tf);
                i++;
                continue;
            }

            if (trimmed.isEmpty()) { i++; continue; }

            StringBuilder para = new StringBuilder();
            while (i < lines.length) {
                String lt = lines[i].trim();
                boolean tableStart = isTableRow(lt) && i + 1 < lines.length && isTableSeparator(lines[i + 1]);
                if (lt.isEmpty() || lt.startsWith("```") || lt.startsWith("#") || isBullet(lt)
                        || lt.startsWith(">") || isHr(lt) || tableStart) break;
                if (para.length() > 0) para.append(" ");
                para.append(lt);
                i++;
            }
            if (para.length() == 0) { i++; continue; } // seguran?a: garante avan?o e evita loop infinito
            TextFlow tf = new TextFlow();
            tf.getStyleClass().add("md-para");
            appendInline(tf, para.toString(), base);
            box.getChildren().add(tf);
        }
        return box;
    }

    /**
     * Descobre a linha inicial do editor para cada bloco de codigo do markdown.
     * A acao rapida emite "Arquivo: `path`, linhas X-Y (numeracao do editor)" antes
     * do fence; o renderizador usa X para desenhar a unica coluna de numeros.
     */
    private static int[] codeBlockStartLines(String md) {
        List<Integer> starts = new ArrayList<Integer>();
        Pattern marker = Pattern.compile("linhas\\s+(\\d+)\\s*(?:[-\u2013]\\s*\\d+)?\\s*\\(numeracao do editor\\)", Pattern.CASE_INSENSITIVE);
        int pending = 1;
        String[] lines = md.split("\n", -1);
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                starts.add(pending);
                pending = 1;
                continue;
            }
            Matcher m = marker.matcher(trimmed);
            if (m.find()) {
                try { pending = Math.max(1, Integer.parseInt(m.group(1))); } catch (Exception ignored) {}
            }
        }
        int[] out = new int[starts.size()];
        for (int i = 0; i < out.length; i++) out[i] = starts.get(i);
        return out;
    }

    private void applyCodeBlockToEditor(String code) {
        if (code == null || code.trim().isEmpty()) return;
        String path = "snippet-" + System.currentTimeMillis() + ".txt";
        openTab(path, code);
        status("C\u00f3digo aberto no editor");
        log("[chat] bloco aplicado no editor: " + path);
    }

    private Node buildCodeBlock(String lang, String code) {
        return buildCodeBlock(lang, code, 1);
    }

    private Node buildCodeBlock(String lang, String code, int startLine) {
        VBox block = new VBox(0);
        block.getStyleClass().add("code-block");

        final String rawLang = (lang == null || lang.trim().isEmpty()) ? "" : lang.trim().toLowerCase(Locale.ROOT);
        String langText = rawLang.isEmpty() ? "CODE" : rawLang.toUpperCase(Locale.ROOT);
        Label langLabel = new Label(langText);
        langLabel.getStyleClass().add("code-lang");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        final Button copy = codeActionIcon(
                "M16 1H4c-1.1 0-2 .9-2 2v14h2V3h12V1zm3 4H8c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h11c1.1 0 2-.9 2-2V7c0-1.1-.9-2-2-2zm0 16H8V7h11v14z",
                "Copiar código",
                null);
        final Button run = codeActionIcon("M8 5v14l11-7z", "Enviar para o terminal", null);
        final Button view = codeActionIcon(
                "M12 5c-7 0-11 7-11 7s4 7 11 7 11-7 11-7-4-7-11-7zm0 11a4 4 0 1 1 0-8 4 4 0 0 1 0 8zm0-6a2 2 0 1 0 0 4 2 2 0 0 0 0-4z",
                "Visualizar código",
                null);

        HBox head = new HBox(8, langLabel, spacer, copy, run, view);
        head.setAlignment(Pos.CENTER_LEFT);
        head.getStyleClass().add("code-head");

        final String codeText = code == null ? "" : code;
        final TextFlow flow = buildCodeFlow(codeText, rawLang, startLine);

        final ScrollPane codeScroll = new ScrollPane(flow);
        codeScroll.getStyleClass().add("code-scroll");
        codeScroll.setFitToWidth(false);
        codeScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        codeScroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        codeScroll.setMaxHeight(320);
        codeScroll.setMinWidth(0);
        int lineCount = codeText.isEmpty() ? 1 : codeText.replace("\r\n", "\n").replace("\r", "\n").split("\n", -1).length;
        codeScroll.setPrefViewportHeight(Math.max(44, Math.min(lineCount * 17.0 + 12, 320)));

        copy.setOnAction(e -> {
            copyToClipboard(codeText);
            status("Código copiado");
        });
        run.setOnAction(e -> runInTerminal(codeText));
        view.setOnAction(e -> showCodeModal(langText, rawLang, codeText));

        block.getChildren().addAll(head, codeScroll);
        return block;
    }

    private TextFlow buildCodeFlow(String code, String rawLang) {
        return buildCodeFlow(code, rawLang, 1);
    }

    private TextFlow buildCodeFlow(String code, String rawLang, int startLine) {
        String codeText = code == null ? "" : code;
        String[] codeLines = codeText.replace("\r\n", "\n").replace("\r", "\n").split("\n", -1);
        final TextFlow flow = new TextFlow();
        flow.getStyleClass().add("code-flow");
        int base = Math.max(1, startLine);
        int lnWidth = Math.max(2, String.valueOf(base + codeLines.length - 1).length());
        for (int i = 0; i < codeLines.length; i++) {
            Text num = new Text(String.format("%" + lnWidth + "d  ", base + i));
            num.getStyleClass().add("code-ln");
            flow.getChildren().add(num);
            String line = codeLines[i].replace("\t", "    ");
            highlightLine(flow, rawLang, line);
            if (i < codeLines.length - 1) flow.getChildren().add(new Text("\n"));
        }
        return flow;
    }

    private void showCodeModal(String langText, String rawLang, String codeText) {
        final Stage modal = new Stage();
        Stage owner = primaryStage();
        if (owner != null) modal.initOwner(owner);
        modal.initModality(Modality.NONE);
        styleModalStage(modal, "Visualizar codigo" + (langText == null || langText.isEmpty() || "CODE".equals(langText) ? "" : " - " + langText));

        Button copy = codeActionIcon(
                "M16 1H4c-1.1 0-2 .9-2 2v14h2V3h12V1zm3 4H8c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h11c1.1 0 2-.9 2-2V7c0-1.1-.9-2-2-2zm0 16H8V7h11v14z",
                "Copiar codigo",
                e -> { copyToClipboard(codeText == null ? "" : codeText); status("Codigo copiado"); });
        HBox header = buildModalTitleBar(modal, "Visualizar codigo" + (langText == null || langText.isEmpty() || "CODE".equals(langText) ? "" : " (" + langText + ")"), copy);

        TextFlow flow = buildCodeFlow(codeText, rawLang);
        flow.setPadding(new Insets(4, 2, 8, 2));
        final ScrollPane scroll = new ScrollPane(flow);
        scroll.getStyleClass().add("code-scroll");
        scroll.setFitToWidth(false);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        scroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        scroll.setPannable(true);

        VBox codeCard = new VBox(scroll);
        codeCard.getStyleClass().add("code-block");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        BorderPane root = new BorderPane();
        root.setTop(header);
        root.setCenter(codeCard);
        BorderPane.setMargin(codeCard, new Insets(12));
        root.setStyle("-fx-background-color: #121418;");

        Scene scene = new Scene(root, 980, 700);
        scene.getStylesheets().add(getClass().getResource("/style.css").toExternalForm());
        scene.setOnKeyPressed(e -> {
            if (e.getCode() == javafx.scene.input.KeyCode.ESCAPE) modal.close();
        });
        modal.setScene(scene);
        modal.show();
    }

    /** Anexa um trecho de texto ao TextFlow com uma classe de estilo de token. */
    private static void tok(TextFlow flow, String text, String cls) {
        if (text == null || text.isEmpty()) return;
        Text t = new Text(text);
        t.getStyleClass().add(cls);
        flow.getChildren().add(t);
    }

    private static void flushTok(TextFlow flow, StringBuilder sb, String cls) {
        if (sb.length() > 0) { tok(flow, sb.toString(), cls); sb.setLength(0); }
    }

    // ---------- Syntax highlighting (heur\u00edstica por linguagem) ----------

    private static final Set<String> KW_JAVA = kw("abstract,assert,boolean,break,byte,case,catch,char,class,const,continue,default,do,double,else,enum,extends,final,finally,float,for,goto,if,implements,import,instanceof,int,interface,long,native,new,package,private,protected,public,return,short,static,strictfp,super,switch,synchronized,this,throw,throws,transient,try,void,volatile,while,true,false,null,var,record,sealed,yield");
    private static final Set<String> KW_JS = kw("var,let,const,function,return,if,else,for,while,do,switch,case,break,continue,new,class,extends,super,this,typeof,instanceof,null,undefined,true,false,import,export,from,default,async,await,yield,try,catch,finally,throw,delete,in,of,static,get,set,void,int,string,boolean,number,any,never,interface,type,enum,implements,public,private,protected,readonly,as,declare,namespace,module");
    private static final Set<String> KW_PY = kw("def,return,if,elif,else,for,while,import,from,as,class,try,except,finally,with,lambda,global,nonlocal,pass,break,continue,and,or,not,in,is,none,true,false,yield,async,await,raise,assert,del,self,print,len,range,enumerate,str,int,float,list,dict,set,tuple");
    private static final Set<String> KW_SQL = kw("select,from,where,insert,update,delete,join,left,right,inner,outer,full,on,group,by,order,having,limit,offset,into,values,set,create,table,alter,drop,add,column,primary,key,foreign,references,not,null,and,or,as,distinct,count,sum,avg,min,max,case,when,then,else,end,union,all,index,view,database,between,like,in,exists,default,asc,desc");
    private static final Set<String> KW_BASH = kw("if,then,else,elif,fi,for,while,do,done,case,esac,function,return,exit,echo,cd,export,local,read,set,unset,source,alias,printf,test,shift,trap,true,false");
    private static final Set<String> KW_PHP = kw("function,class,return,if,else,elseif,foreach,for,while,do,switch,case,break,continue,new,echo,print,public,private,protected,static,const,use,namespace,extends,implements,interface,trait,abstract,final,as,try,catch,finally,throw,array,null,true,false,require,include,isset,unset,global,this");
    private static final Set<String> KW_C = kw("auto,break,case,char,const,continue,default,do,double,else,enum,extern,float,for,goto,if,inline,int,long,register,restrict,return,short,signed,sizeof,static,struct,switch,typedef,union,unsigned,void,volatile,while,true,false,null,nullptr,class,public,private,protected,virtual,template,namespace,using,new,delete,try,catch,throw,constexpr,auto,bool,string,vector,std,size_t,uint32_t,uint64_t,int32_t");

    private static Set<String> kw(String csv) {
        Set<String> s = new HashSet<String>();
        for (String p : csv.split(",")) if (!p.isEmpty()) s.add(p);
        return s;
    }

    private static Set<String> keywordsFor(String lang) {
        if (lang == null) return KW_C;
        if (lang.startsWith("java") || lang.equals("kotlin") || lang.equals("scala") || lang.equals("groovy")) return KW_JAVA;
        if (lang.equals("js") || lang.equals("javascript") || lang.equals("jsx") || lang.equals("ts") || lang.equals("typescript") || lang.equals("tsx") || lang.equals("json5") || lang.equals("dart")) return KW_JS;
        if (lang.equals("py") || lang.equals("python") || lang.equals("rb") || lang.equals("ruby")) return KW_PY;
        if (lang.equals("sql") || lang.equals("mysql") || lang.equals("postgres") || lang.equals("plsql")) return KW_SQL;
        if (lang.equals("sh") || lang.equals("bash") || lang.equals("shell") || lang.equals("zsh") || lang.equals("bat") || lang.equals("powershell") || lang.equals("ps1")) return KW_BASH;
        if (lang.equals("php")) return KW_PHP;
        return KW_C;
    }

    private void highlightLine(TextFlow flow, String lang, String line) {
        if (line == null || line.isEmpty()) return;
        String l = lang == null ? "" : lang;
        if (l.equals("html") || l.equals("xml") || l.equals("svg") || l.equals("vue") || l.equals("xhtml")) { highlightMarkup(flow, line); return; }
        if (l.equals("css") || l.equals("scss") || l.equals("less")) { highlightCss(flow, line); return; }
        if (l.equals("json")) { highlightJson(flow, line); return; }
        if (l.equals("yaml") || l.equals("yml")) { highlightYaml(flow, line); return; }
        highlightGeneric(flow, l, line);
    }

    private static final Pattern RE_MARKUP = Pattern.compile(
            "(?<com><!--.*?-->)|(?<str>\"[^\"]*\"|'[^']*')|(?<tag></?[A-Za-z][\\w:.-]*|/?>)|(?<attr>[A-Za-z_:][\\w:.-]*)(?=\\s*=)|(?<punc>[<>=/])");

    private void highlightMarkup(TextFlow flow, String line) {
        Matcher m = RE_MARKUP.matcher(line);
        int last = 0;
        while (m.find()) {
            if (m.start() > last) tok(flow, line.substring(last, m.start()), "code-tok");
            String cls = m.group("com") != null ? "code-tok-com"
                    : m.group("str") != null ? "code-tok-str"
                    : m.group("tag") != null ? "code-tok-tag"
                    : m.group("attr") != null ? "code-tok-attr"
                    : "code-tok-op";
            tok(flow, m.group(), cls);
            last = m.end();
        }
        if (last < line.length()) tok(flow, line.substring(last), "code-tok");
    }

    private static final Pattern RE_CSS = Pattern.compile(
            "(?<com>/\\*.*?\\*/)|(?<str>\"[^\"]*\"|'[^']*')|(?<sel>[.#][\\w-]+)|(?<prop>[A-Za-z-]+)(?=\\s*:)|(?<num>#[0-9a-fA-F]{3,8}|\\b\\d+(?:\\.\\d+)?(?:px|em|rem|%|vh|vw|pt|s|ms)?\\b)|(?<kw>\\b(?:important|inherit|initial|none|auto|flex|grid|block|inline|absolute|relative|fixed|solid|transparent)\\b)|(?<punc>[{}:;,()])");

    private void highlightCss(TextFlow flow, String line) {
        Matcher m = RE_CSS.matcher(line);
        int last = 0;
        while (m.find()) {
            if (m.start() > last) tok(flow, line.substring(last, m.start()), "code-tok");
            String cls = m.group("com") != null ? "code-tok-com"
                    : m.group("str") != null ? "code-tok-str"
                    : m.group("sel") != null ? "code-tok-cls"
                    : m.group("prop") != null ? "code-tok-attr"
                    : m.group("num") != null ? "code-tok-num"
                    : m.group("kw") != null ? "code-tok-kw"
                    : "code-tok-op";
            tok(flow, m.group(), cls);
            last = m.end();
        }
        if (last < line.length()) tok(flow, line.substring(last), "code-tok");
    }

    private static final Pattern RE_JSON = Pattern.compile(
            "(?<key>\"(?:\\\\.|[^\"\\\\])*\")(?=\\s*:)|(?<str>\"(?:\\\\.|[^\"\\\\])*\")|(?<num>-?\\b\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?\\b)|(?<kw>\\b(?:true|false|null)\\b)|(?<punc>[{}\\[\\],:])");

    private void highlightJson(TextFlow flow, String line) {
        Matcher m = RE_JSON.matcher(line);
        int last = 0;
        while (m.find()) {
            if (m.start() > last) tok(flow, line.substring(last, m.start()), "code-tok");
            String cls = m.group("key") != null ? "code-tok-key"
                    : m.group("str") != null ? "code-tok-str"
                    : m.group("num") != null ? "code-tok-num"
                    : m.group("kw") != null ? "code-tok-kw"
                    : "code-tok-op";
            tok(flow, m.group(), cls);
            last = m.end();
        }
        if (last < line.length()) tok(flow, line.substring(last), "code-tok");
    }

    private static final Pattern RE_YAML = Pattern.compile(
            "(?<com>#.*)|(?<key>[A-Za-z_][\\w.-]*)(?=\\s*:)|(?<str>\"[^\"]*\"|'[^']*')|(?<num>\\b\\d+(?:\\.\\d+)?\\b)|(?<kw>\\b(?:true|false|null|yes|no|on|off)\\b)|(?<punc>[-:>|])");

    private void highlightYaml(TextFlow flow, String line) {
        Matcher m = RE_YAML.matcher(line);
        int last = 0;
        while (m.find()) {
            if (m.start() > last) tok(flow, line.substring(last, m.start()), "code-tok");
            String cls = m.group("com") != null ? "code-tok-com"
                    : m.group("key") != null ? "code-tok-key"
                    : m.group("str") != null ? "code-tok-str"
                    : m.group("num") != null ? "code-tok-num"
                    : m.group("kw") != null ? "code-tok-kw"
                    : "code-tok-op";
            tok(flow, m.group(), cls);
            last = m.end();
        }
        if (last < line.length()) tok(flow, line.substring(last), "code-tok");
    }

    private void highlightGeneric(TextFlow flow, String lang, String line) {
        Set<String> kw = keywordsFor(lang);
        boolean hashComment = lang.equals("py") || lang.equals("python") || lang.equals("rb") || lang.equals("ruby")
                || lang.equals("sh") || lang.equals("bash") || lang.equals("shell") || lang.equals("zsh")
                || lang.equals("yaml") || lang.equals("yml") || lang.equals("properties") || lang.equals("conf")
                || lang.equals("toml") || lang.equals("ini") || lang.equals("dockerfile") || lang.equals("makefile");
        boolean dashComment = lang.equals("sql") || lang.equals("mysql") || lang.equals("postgres") || lang.equals("plsql") || lang.equals("lua") || lang.equals("haskell");
        boolean dollarVar = lang.equals("sh") || lang.equals("bash") || lang.equals("shell") || lang.equals("zsh") || lang.equals("php") || lang.equals("perl") || lang.equals("makefile");
        boolean annotations = lang.startsWith("java") || lang.equals("kotlin") || lang.equals("scala") || lang.equals("cs") || lang.equals("csharp") || lang.equals("groovy");

        StringBuilder plain = new StringBuilder();
        int i = 0, n = line.length();
        while (i < n) {
            char c = line.charAt(i);
            if (hashComment && c == '#') { flushTok(flow, plain, "code-tok"); tok(flow, line.substring(i), "code-tok-com"); return; }
            if (dashComment && c == '-' && i + 1 < n && line.charAt(i + 1) == '-') { flushTok(flow, plain, "code-tok"); tok(flow, line.substring(i), "code-tok-com"); return; }
            if (c == '/' && i + 1 < n && line.charAt(i + 1) == '/') { flushTok(flow, plain, "code-tok"); tok(flow, line.substring(i), "code-tok-com"); return; }
            if (c == '/' && i + 1 < n && line.charAt(i + 1) == '*') {
                int end = line.indexOf("*/", i + 2);
                flushTok(flow, plain, "code-tok");
                int stop = end < 0 ? n : end + 2;
                tok(flow, line.substring(i, stop), "code-tok-com");
                i = stop;
                continue;
            }
            if (c == '"' || c == '\'' || c == '`') {
                flushTok(flow, plain, "code-tok");
                int j = i + 1;
                while (j < n) {
                    char d = line.charAt(j);
                    if (d == '\\') { j += 2; continue; }
                    if (d == c) { j++; break; }
                    j++;
                }
                if (j > n) j = n;
                tok(flow, line.substring(i, j), "code-tok-str");
                i = j;
                continue;
            }
            if (annotations && c == '@' && i + 1 < n && Character.isLetter(line.charAt(i + 1))) {
                flushTok(flow, plain, "code-tok");
                int j = i + 1;
                while (j < n && (Character.isLetterOrDigit(line.charAt(j)) || line.charAt(j) == '_')) j++;
                tok(flow, line.substring(i, j), "code-tok-ann");
                i = j;
                continue;
            }
            if (dollarVar && c == '$' && i + 1 < n && (Character.isLetter(line.charAt(i + 1)) || line.charAt(i + 1) == '_' || line.charAt(i + 1) == '{')) {
                flushTok(flow, plain, "code-tok");
                int j = i + 1;
                if (line.charAt(j) == '{') { int e = line.indexOf('}', j); j = e < 0 ? n : e + 1; }
                else while (j < n && (Character.isLetterOrDigit(line.charAt(j)) || line.charAt(j) == '_')) j++;
                tok(flow, line.substring(i, j), "code-tok-var");
                i = j;
                continue;
            }
            if (Character.isDigit(c) && (i == 0 || !Character.isLetterOrDigit(line.charAt(i - 1)))) {
                int j = i;
                while (j < n && (Character.isLetterOrDigit(line.charAt(j)) || line.charAt(j) == '.' || line.charAt(j) == '_')) j++;
                flushTok(flow, plain, "code-tok");
                tok(flow, line.substring(i, j), "code-tok-num");
                i = j;
                continue;
            }
            if (Character.isLetter(c) || c == '_' || c == '$') {
                int j = i;
                while (j < n && (Character.isLetterOrDigit(line.charAt(j)) || line.charAt(j) == '_' || line.charAt(j) == '$')) j++;
                String w = line.substring(i, j);
                int k = j;
                while (k < n && line.charAt(k) == ' ') k++;
                boolean call = k < n && line.charAt(k) == '(';
                if (kw.contains(w.toLowerCase(Locale.ROOT))) { flushTok(flow, plain, "code-tok"); tok(flow, w, "code-tok-kw"); }
                else if (call) { flushTok(flow, plain, "code-tok"); tok(flow, w, "code-tok-fn"); }
                else if (Character.isUpperCase(w.charAt(0))) { flushTok(flow, plain, "code-tok"); tok(flow, w, "code-tok-cls"); }
                else { plain.append(w); }
                i = j;
                continue;
            }
            if ("+-*/%=<>!&|^~?:".indexOf(c) >= 0) {
                flushTok(flow, plain, "code-tok");
                int j = i;
                while (j < n && "+-*/%=<>!&|^~?:".indexOf(line.charAt(j)) >= 0) j++;
                tok(flow, line.substring(i, j), "code-tok-op");
                i = j;
                continue;
            }
            plain.append(c);
            i++;
        }
        flushTok(flow, plain, "code-tok");
    }



    private void openIntelligenceResult(String item) {
        if (item == null) return;
        String s = item.trim();
        // format: path:line [kind] name
        int colon = s.indexOf(':');
        if (colon > 0) {
            String path = s.substring(0, colon).trim();
            int line = 0;
            int j = colon + 1;
            StringBuilder digits = new StringBuilder();
            while (j < s.length() && Character.isDigit(s.charAt(j))) { digits.append(s.charAt(j)); j++; }
            if (digits.length() > 0) {
                try { line = Integer.parseInt(digits.toString()); } catch (NumberFormatException ignored) {}
            }
            if (!path.isEmpty()) {
                openFileInEditorAtLine(path, line);
                return;
            }
        }
        // fallback: try first token that looks like a path
        String[] parts = s.split("\\s+");
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i].replace('\\', '/');
            if (looksLikeFilePath(p) || p.indexOf('/') >= 0) { openFileInEditor(p); return; }
        }
    }

    private static final class FileRefMatch {
        final String display;
        final String path;
        final int line;
        final int end;
        FileRefMatch(String display, String path, int line, int end) {
            this.display = display; this.path = path; this.line = line; this.end = end;
        }
    }

    private boolean isFileRefStart(String text, int i) {
        if (text == null || i < 0 || i >= text.length()) return false;
        char c = text.charAt(i);
        if (!(Character.isLetterOrDigit(c) || c == '_' || c == '.' || c == '/' || c == '\\')) return false;
        if (i > 0) {
            char p = text.charAt(i - 1);
            if (Character.isLetterOrDigit(p) || p == '_' || p == '/' || p == '\\') return false;
        }
        // quick probe: next chars must be able to form a filename with extension
        int limit = Math.min(text.length(), i + 260);
        boolean sawDot = false;
        for (int j = i; j < limit; j++) {
            char ch = text.charAt(j);
            if (ch == '.') { sawDot = true; break; }
            if (!(Character.isLetterOrDigit(ch) || ch == '_' || ch == '-' || ch == '/' || ch == '\\')) break;
        }
        return sawDot;
    }

    private FileRefMatch matchFileRef(String text, int i) {
        if (!isFileRefStart(text, i)) return null;
        int n = text.length();
        int j = i;
        while (j < n) {
            char ch = text.charAt(j);
            if (Character.isLetterOrDigit(ch) || ch == '_' || ch == '-' || ch == '.' || ch == '/' || ch == '\\' || ch == ':' || ch == '#') {
                j++;
            } else {
                break;
            }
        }
        // trim trailing punctuation that is unlikely part of ref
        while (j > i) {
            char tail = text.charAt(j - 1);
            if (tail == '.' || tail == ',' || tail == ';' || tail == ')' || tail == ']' || tail == '}') { j--; continue; }
            break;
        }
        if (j <= i) return null;
        String token = text.substring(i, j);
        String lower = token.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) return null;

        String path = token;
        int line = 0;
        int hash = token.indexOf('#');
        if (hash >= 0) {
            String frag = token.substring(hash + 1);
            path = token.substring(0, hash);
            if (frag.toUpperCase(Locale.ROOT).startsWith("L")) {
                try { line = Integer.parseInt(frag.substring(1).trim()); } catch (Exception ignored) { line = 0; }
            } else {
                return null; // unknown fragment
            }
        } else {
            int colon = token.lastIndexOf(':');
            if (colon > 0 && colon < token.length() - 1) {
                String tail = token.substring(colon + 1);
                boolean digits = true;
                for (int k = 0; k < tail.length(); k++) { if (!Character.isDigit(tail.charAt(k))) { digits = false; break; } }
                // avoid Windows drive letter like C:\...
                boolean windowsDrive = colon == 1 && Character.isLetter(token.charAt(0));
                if (digits && !windowsDrive) {
                    try { line = Integer.parseInt(tail); } catch (Exception ignored) { line = 0; }
                    path = token.substring(0, colon);
                }
            }
        }

        if (!looksLikeFilePath(path)) return null;
        String display = token;
        return new FileRefMatch(display, path.replace('\\', '/'), line, j);
    }

    private boolean looksLikeFilePath(String s) {
        if (s == null) return false;
        String t = s.trim();
        if (t.isEmpty() || t.length() > 260) return false;
        if (t.contains(" ") || t.contains("\n") || t.contains("\t")) return false;
        // common path patterns
        boolean hasSep = t.indexOf('/') >= 0 || t.indexOf('\\') >= 0;
        String lower = t.toLowerCase(Locale.ROOT);
        boolean hasExt = lower.matches(".*\\.(java|xml|xhtml|md|txt|json|yaml|yml|properties|gradle|kt|js|ts|tsx|jsx|css|html|sql|py|sh|bat|ps1|rb|go|rs|c|cpp|h|hpp|cs|jsp|jspx|vue|scss|less)$");
        if (!hasExt) return false;
        // avoid URLs
        if (lower.startsWith("http://") || lower.startsWith("https://")) return false;
        return hasSep || hasExt;
    }

    private void appendInlineLines(TextFlow flow, String text) {
        if (text == null || text.isEmpty()) return;
        String[] lines = text.replace("\r\n", "\n").replace("\r", "\n").split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) flow.getChildren().add(new Text("\n"));
            appendInline(flow, lines[i], null);
        }
    }

    private void appendInline(TextFlow flow, String text) {
        appendInline(flow, text, null);
    }

    private static int findSingleMarkerEnd(String text, char marker, int from) {
        for (int j = from; j < text.length(); j++) {
            if (text.charAt(j) != marker) continue;
            // don't treat ** as single *
            if (marker == '*' && j + 1 < text.length() && text.charAt(j + 1) == '*') { j++; continue; }
            if (marker == '*' && j - 1 >= 0 && text.charAt(j - 1) == '*') continue;
            if (marker == '_' && j + 1 < text.length() && text.charAt(j + 1) == '_') { j++; continue; }
            if (marker == '_' && j - 1 >= 0 && text.charAt(j - 1) == '_') continue;
            if (j == from) continue; // empty
            return j;
        }
        return -1;
    }

    private void appendInline(TextFlow flow, String text, final String base) {
        if (text == null || text.isEmpty()) return;
        int i = 0;
        int n = text.length();
        while (i < n) {
            char c = text.charAt(i);
            // inline code `...`
            if (c == '`') {
                int endTick = text.indexOf('`', i + 1);
                if (endTick > i) {
                    String code = text.substring(i + 1, endTick);
                    if (looksLikeFilePath(code)) {
                        final String p = code.trim().replace('\\', '/');
                        flow.getChildren().add(fileLinkChip(code, "Abrir " + p,
                                () -> openFileInEditor(p)));
                    } else {
                        tok(flow, code, "md-code-inline");
                    }
                    i = endTick + 1;
                    continue;
                }
                // backtick sem fechamento (stream parcial): renderiza sem mostrar o backtick cru
                String rest = text.substring(i + 1);
                if (!rest.isEmpty()) tok(flow, rest, "md-code-inline");
                break;
            }
            // bold **...**
            if (c == '*' && i + 1 < n && text.charAt(i + 1) == '*') {
                int end = text.indexOf("**", i + 2);
                if (end > i + 1) {
                    tok(flow, text.substring(i + 2, end), "md-bold");
                    i = end + 2;
                    continue;
                }
                // sem fechamento: nao mostrar "**"
                String rest = text.substring(i + 2);
                if (!rest.isEmpty()) tok(flow, rest, "md-bold");
                break;
            }
            // bold __...__
            if (c == '_' && i + 1 < n && text.charAt(i + 1) == '_') {
                int end = text.indexOf("__", i + 2);
                if (end > i + 1) {
                    tok(flow, text.substring(i + 2, end), "md-bold");
                    i = end + 2;
                    continue;
                }
                String rest = text.substring(i + 2);
                if (!rest.isEmpty()) tok(flow, rest, "md-bold");
                break;
            }
            // italic *...* or _..._
            if ((c == '*' || c == '_') && i + 1 < n && text.charAt(i + 1) != ' ' && text.charAt(i + 1) != c) {
                int end = findSingleMarkerEnd(text, c, i + 1);
                if (end > i + 1) {
                    tok(flow, text.substring(i + 1, end), "md-italic");
                    i = end + 1;
                    continue;
                }
                // sem fechamento: nao vazar marcador cru
                String rest = text.substring(i + 1);
                if (!rest.isEmpty()) tok(flow, rest, "md-italic");
                break;
            }
            // strikethrough ~~...~~
            if (c == '~' && i + 1 < n && text.charAt(i + 1) == '~') {
                int end = text.indexOf("~~", i + 2);
                if (end > i + 2) {
                    Text t = new Text(text.substring(i + 2, end));
                    t.getStyleClass().add("md-strike");
                    flow.getChildren().add(t);
                    i = end + 2;
                    continue;
                }
                // sem fechamento durante stream
                Text t = new Text(text.substring(i + 2));
                t.getStyleClass().add("md-strike");
                flow.getChildren().add(t);
                break;
            }
            // link [text](url)
            if (c == '[') {
                int rb = text.indexOf("](", i);
                int rp = rb > 0 ? text.indexOf(')', rb + 2) : -1;
                if (rb > 0 && rp > rb) {
                    final String url = text.substring(rb + 2, rp);
                    Text link = new Text(text.substring(i + 1, rb));
                    link.getStyleClass().add("md-link");
                    if (url.startsWith("http")) {
                        link.setOnMouseClicked(ev -> openLink(url));
                    } else {
                        final String target = url.trim().replace('\\', '/');
                        int hash = target.indexOf('#');
                        final String p = hash < 0 ? target : target.substring(0, hash);
                        final String frag = hash < 0 ? "" : target.substring(hash + 1);
                        int lineNo = 0;
                        if (frag.startsWith("L")) {
                            try { lineNo = Integer.parseInt(frag.substring(1)); } catch (Exception ignored) {}
                        }
                        final int line = lineNo;
                        flow.getChildren().add(fileLinkChip(text.substring(i + 1, rb),
                                line > 0 ? "Abrir " + p + " na linha " + line : "Abrir " + p,
                                () -> {
                                    if (line > 0) openFileInEditorAtLine(p, line);
                                    else openFileInEditor(p);
                                }));
                        i = rp + 1;
                        continue;
                    }
                    flow.getChildren().add(link);
                    i = rp + 1;
                    continue;
                }
            }
            // referencia de arquivo (ex.: src/Foo.java:42 ou Foo.xhtml#L10)
            FileRefMatch ref = matchFileRef(text, i);
            if (ref != null) {
                final String p = ref.path;
                final int lineNo = ref.line;
                flow.getChildren().add(fileLinkChip(ref.display,
                        lineNo > 0 ? "Abrir " + p + " na linha " + lineNo : "Abrir " + p,
                        () -> {
                            if (lineNo > 0) openFileInEditorAtLine(p, lineNo);
                            else openFileInEditor(p);
                        }));
                i = ref.end;
                continue;
            }

            int next = i + 1;
            while (next < n) {
                char ch = text.charAt(next);
                if (ch == '`' || ch == '[' || ch == '*' || ch == '_' || ch == '~') break;
                // nao consumir inicio de possivel referencia de arquivo
                if (isFileRefStart(text, next)) break;
                next++;
            }
            tok(flow, text.substring(i, next), "md-text");
            i = next;
        }
    }

    /**
     * Link de arquivo como "card" (chip) com hover: deixa explicito que o trecho
     * e clicavel, em vez de parecer apenas texto sublinhado.
     */
    private Label fileLinkChip(String text, String tooltip, final Runnable action) {
        Label chip = new Label(text == null ? "" : text);
        chip.getStyleClass().add("file-link-chip");
        chip.setAccessibleText(tooltip == null ? chip.getText() : tooltip);
        if (tooltip != null) chip.setTooltip(new Tooltip(tooltip));
        chip.setOnMouseClicked(e -> action.run());
        return chip;
    }

    private void openLink(String url) {
        try {
            if (java.awt.Desktop.isDesktopSupported()) {
                java.awt.Desktop.getDesktop().browse(new java.net.URI(url));
            } else {
                copyToClipboard(url);
                status("Link copiado");
            }
        } catch (Exception ex) {
            copyToClipboard(url);
            status("Link copiado (n\u00e3o foi poss\u00edvel abrir o navegador)");
        }
    }

    private VBox buildDiagnosticsPanel() {
        Label title = new Label("Problemas detectados");
        title.getStyleClass().add("diag-title");
        diagnosticsCountLabel = new Label("0 itens");
        diagnosticsCountLabel.getStyleClass().add("diag-count");

        Button clearBtn = new Button("Limpar");
        clearBtn.getStyleClass().add("ghost-btn");
        clearBtn.setOnAction(e -> clearDiagnostics());

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox header = new HBox(10, title, diagnosticsCountLabel, spacer, clearBtn);
        header.setAlignment(Pos.CENTER_LEFT);
        header.getStyleClass().add("diag-header");

        diagnosticsBox = new VBox(4);
        diagnosticsBox.getStyleClass().add("diag-list");
        if (diagnostics.isEmpty()) {
            renderDiagnosticsEmpty();
        } else {
            renderDiagnosticsList();
        }

        ScrollPane scroll = new ScrollPane(diagnosticsBox);
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("diag-scroll");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        VBox root = new VBox(0, header, scroll);
        root.getStyleClass().add("diagnostics-panel");
        VBox.setVgrow(scroll, Priority.ALWAYS);
        return root;
    }

    private void renderDiagnosticsEmpty() {
        if (diagnosticsBox == null) return;
        diagnosticsBox.getChildren().clear();
        Label empty = new Label("Nenhum problema detectado.\n\nErros de build/execu\u00e7\u00e3o capturados do terminal aparecer\u00e3o aqui.");
        empty.getStyleClass().add("diag-empty");
        empty.setWrapText(true);
        diagnosticsBox.getChildren().add(empty);
    }

    private void clearDiagnostics() {
        diagnostics.clear();
        synchronized (terminalLineBuffer) {
            terminalLineBuffer.setLength(0);
        }
        updateDiagnosticsCount();
        renderDiagnosticsEmpty();
    }

    private void updateDiagnosticsCount() {
        if (diagnosticsCountLabel != null) {
            int n = diagnostics.size();
            diagnosticsCountLabel.setText(n + (n == 1 ? " item" : " itens"));
        }
    }

    private void captureTerminalDiagnostics(String clean) {
        if (clean == null || clean.isEmpty()) return;
        List<String> lines = new ArrayList<String>();
        synchronized (terminalLineBuffer) {
            terminalLineBuffer.append(clean);
            String buf = terminalLineBuffer.toString();
            int start = 0;
            for (int i = 0; i < buf.length(); i++) {
                char c = buf.charAt(i);
                if (c == '\n') {
                    String line = buf.substring(start, i);
                    if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
                    lines.add(line);
                    start = i + 1;
                }
            }
            terminalLineBuffer.setLength(0);
            if (start < buf.length()) {
                terminalLineBuffer.append(buf.substring(start));
                // Flush long unterminated fragments to avoid missing errors.
                if (terminalLineBuffer.length() > 512) {
                    lines.add(terminalLineBuffer.toString());
                    terminalLineBuffer.setLength(0);
                }
            }
        }
        for (String line : lines) {
            maybeAddDiagnosticLine(line);
        }
    }

    private void maybeAddDiagnosticLine(String line) {
        if (line == null) return;
        String trimmed = line.trim();
        if (trimmed.isEmpty()) return;
        if (!looksLikeDiagnosticLine(trimmed)) return;

        DiagnosticItem item = parseDiagnosticLine(trimmed);
        if (item == null) return;
        // avoid obvious duplicates in a row
        int n = diagnostics.size();
        if (n > 0) {
            DiagnosticItem last = diagnostics.get(n - 1);
            if (safeEq(last.message, item.message) && safeEq(last.filePath, item.filePath) && last.line == item.line) {
                return;
            }
        }
        diagnostics.add(item);
        if (diagnostics.size() > 200) {
            diagnostics.remove(0);
        }
        renderDiagnosticsList();
    }

    private boolean looksLikeDiagnosticLine(String line) {
        String l = line;
        String lower = line.toLowerCase(Locale.ROOT);
        if (lower.contains("build failure")) return true;
        if (lower.contains("compilation failure")) return true;
        if (lower.contains("fatal error")) return true;
        if (lower.contains("cannot find symbol")) return true;
        if (lower.contains("exception in thread")) return true;
        if (lower.startsWith("caused by:")) return true;
        if (lower.contains("error:")) return true;
        if (lower.contains("[error]")) return true;
        if (lower.contains(" unresolved")) return true;
        // Maven/javac file error lines
        if (l.matches(".*\\.(java|kt|groovy|xml|gradle|js|ts|tsx|jsx|py|cs|go|rs|c|cpp|h|hpp):\\d+.*")) return true;
        if (l.matches(".*\\.(java|kt|groovy|xml|gradle|js|ts|tsx|jsx|py|cs|go|rs|c|cpp|h|hpp):\\[\\d+.*")) return true;
        if (lower.contains("failed") && (lower.contains("test") || lower.contains("build") || lower.contains("compile") || lower.contains("goal"))) return true;
        return false;
    }

    private DiagnosticItem parseDiagnosticLine(String line) {
        String severity = "error";
        String lower = line.toLowerCase(Locale.ROOT);
        if (lower.contains("warning") || lower.contains("[warn]")) severity = "warning";

        // [ERROR] /path/File.java:[12,3] message  (maven)
        DiagnosticItem maven = parseMavenStyleDiagnostic(line, severity);
        if (maven != null) return maven;

        // /path/File.java:123: message OR C:\path\File.java:123: message
        DiagnosticItem generic = parseGenericFileLineDiagnostic(line, severity);
        if (generic != null) return generic;

        // stack trace: at pkg.Clazz.method(File.java:12)
        DiagnosticItem stack = parseStackTraceDiagnostic(line, severity);
        if (stack != null) return stack;

        // no file ref, but still a meaningful diagnostic line
        String msg = trimDiagnosticMessage(line);
        if (msg.isEmpty()) return null;
        return new DiagnosticItem(msg, null, 0, severity);
    }

    private DiagnosticItem parseMavenStyleDiagnostic(String line, String severity) {
        // Example: [ERROR] /C:/x/Foo.java:[10,5] cannot find symbol
        // or      [ERROR] C:\x\Foo.java:[10,5] cannot find symbol
        Pattern p = Pattern.compile("^(?:\\[(?:ERROR|WARNING|INFO)\\]\\s*)?(.+?\\.\\w+):\\[(\\d+)(?:,\\d+)?\\]\\s*(.*)$");
        Matcher m = p.matcher(line);
        if (!m.find()) return null;
        String path = cleanDiagnosticPath(m.group(1));
        int ln = parseIntSafe(m.group(2), 0);
        String detail = m.group(3) == null ? "" : m.group(3).trim();
        String msg = trimDiagnosticMessage(detail.isEmpty() ? line : detail);
        return new DiagnosticItem(msg, path, ln, severity);
    }

    private DiagnosticItem parseGenericFileLineDiagnostic(String line, String severity) {
        // Matches: C:\foo\Bar.java:12: error: ...  or /foo/Bar.java:12: ...
        // Also: Foo.java:12: ...
        Pattern p = Pattern.compile("^(?:\\[(?:ERROR|WARNING|INFO)\\]\\s*)?((?:[A-Za-z]:[\\\\/]|/)?[^\\s:]+?\\.\\w+):(\\d+)(?::\\d+)?(?::\\s*(.*))?$");
        Matcher m = p.matcher(line);
        if (!m.find()) return null;
        String path = cleanDiagnosticPath(m.group(1));
        int ln = parseIntSafe(m.group(2), 0);
        String rest = m.group(3) == null ? "" : m.group(3).trim();
        String msg = trimDiagnosticMessage(rest.isEmpty() ? line : rest);
        // avoid matching random "time:12:" like things
        if (path == null || path.isEmpty()) return null;
        if (!looksLikeSourcePath(path)) return null;
        return new DiagnosticItem(msg, path, ln, severity);
    }

    private DiagnosticItem parseStackTraceDiagnostic(String line, String severity) {
        Pattern p = Pattern.compile("\\(([^()]+\\.\\w+):(\\d+)\\)");
        Matcher m = p.matcher(line);
        if (!m.find()) return null;
        // only keep stack frames that look useful as diagnostics entries when the line itself is error-ish
        String lower = line.toLowerCase(Locale.ROOT);
        boolean interesting = lower.contains("exception") || lower.contains("error") || lower.contains("caused by") || lower.contains("\tat ") || line.trim().startsWith("at ");
        if (!interesting) return null;
        String fileName = m.group(1);
        int ln = parseIntSafe(m.group(2), 0);
        String msg = trimDiagnosticMessage(line);
        return new DiagnosticItem(msg, fileName, ln, severity);
    }

    private boolean looksLikeSourcePath(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.endsWith(".java") || lower.endsWith(".kt") || lower.endsWith(".groovy")
                || lower.endsWith(".xml") || lower.endsWith(".gradle") || lower.endsWith(".properties")
                || lower.endsWith(".yml") || lower.endsWith(".yaml") || lower.endsWith(".js")
                || lower.endsWith(".ts") || lower.endsWith(".tsx") || lower.endsWith(".jsx")
                || lower.endsWith(".py") || lower.endsWith(".cs") || lower.endsWith(".go")
                || lower.endsWith(".rs") || lower.endsWith(".c") || lower.endsWith(".cpp")
                || lower.endsWith(".h") || lower.endsWith(".hpp") || lower.endsWith(".md")
                || lower.endsWith(".sql") || lower.endsWith(".json") || lower.endsWith(".pom")
                || lower.endsWith(".scala");
    }

    private String cleanDiagnosticPath(String path) {
        if (path == null) return null;
        String p = path.trim();
        if (p.startsWith("/") && p.length() > 3 && Character.isLetter(p.charAt(1)) && p.charAt(2) == ':') {
            p = p.substring(1); // /C:/foo -> C:/foo
        }
        p = p.replace('\\', '/');
        while (p.startsWith("./")) p = p.substring(2);
        return p;
    }

    private String trimDiagnosticMessage(String line) {
        if (line == null) return "";
        String msg = line.trim();
        msg = msg.replaceAll("\\s+", " ");
        if (msg.length() > 260) msg = msg.substring(0, 257) + "...";
        return msg;
    }

    private boolean safeEq(String a, String b) {
        if (a == null) return b == null;
        return a.equals(b);
    }

    private void renderDiagnosticsList() {
        if (diagnosticsBox == null) return;
        diagnosticsBox.getChildren().clear();
        if (diagnostics.isEmpty()) {
            renderDiagnosticsEmpty();
            updateDiagnosticsCount();
            return;
        }
        // show newest first
        for (int i = diagnostics.size() - 1; i >= 0; i--) {
            final DiagnosticItem item = diagnostics.get(i);
            HBox row = new HBox(8);
            row.getStyleClass().add("diag-item");
            row.getStyleClass().add("error".equals(item.severity) ? "diag-item-error" : "diag-item-warning");

            Label badge = new Label("error".equals(item.severity) ? "ERRO" : "AVISO");
            badge.getStyleClass().add("diag-badge");
            badge.getStyleClass().add("error".equals(item.severity) ? "diag-badge-error" : "diag-badge-warning");

            Label msg = new Label(item.message);
            msg.getStyleClass().add("diag-message");
            msg.setWrapText(true);
            msg.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(msg, Priority.ALWAYS);

            row.getChildren().addAll(badge, msg);

            if (item.filePath != null && !item.filePath.trim().isEmpty()) {
                String linkText = shortDiagnosticPath(item.filePath) + (item.line > 0 ? ":" + item.line : "");
                Hyperlink link = new Hyperlink(linkText);
                link.getStyleClass().add("diag-link");
                link.setOnAction(e -> openDiagnosticTarget(item));
                row.getChildren().add(link);
            }

            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2) openDiagnosticTarget(item);
            });
            diagnosticsBox.getChildren().add(row);
        }
        updateDiagnosticsCount();
    }

    private String shortDiagnosticPath(String path) {
        if (path == null) return "";
        String p = path.replace('\\', '/');
        int idx = p.lastIndexOf('/');
        if (idx >= 0 && idx < p.length() - 1) return p.substring(idx + 1);
        return p;
    }

    private void openDiagnosticTarget(DiagnosticItem item) {
        if (item == null || item.filePath == null || item.filePath.trim().isEmpty()) return;
        String path = item.filePath.trim().replace('\\', '/');
        String resolved = resolveDiagnosticPath(path);
        if (resolved == null || resolved.trim().isEmpty()) {
            log("[diagnostico] Nao foi possivel resolver caminho: " + path);
            return;
        }
        if (item.line > 0) {
            openFileInEditorAtLine(resolved, item.line);
        } else {
            openFileInEditor(resolved);
        }
    }

    private String resolveDiagnosticPath(String path) {
        if (path == null) return null;
        String p = path.trim().replace('\\', '/');
        if (p.isEmpty()) return null;

        File f = new File(path);
        if (f.isAbsolute() && f.isFile()) {
            String root = getCurrentWorkspaceRootCached();
            if (root != null && !root.trim().isEmpty()) {
                String rootNorm = new File(root).getAbsolutePath().replace('\\', '/');
                String absNorm = f.getAbsolutePath().replace('\\', '/');
                if (absNorm.toLowerCase(Locale.ROOT).startsWith(rootNorm.toLowerCase(Locale.ROOT))) {
                    String rel = absNorm.substring(rootNorm.length());
                    if (rel.startsWith("/")) rel = rel.substring(1);
                    if (!rel.isEmpty()) return rel;
                }
            }
            return f.getAbsolutePath().replace('\\', '/');
        }

        String root = getCurrentWorkspaceRootCached();
        if (root != null && !root.trim().isEmpty()) {
            File candidate = new File(root, p);
            if (candidate.isFile()) return p;
        }

        String fileName = shortDiagnosticPath(p);
        List<WorkspaceItemDto> items = lastWorkspaceItems;
        if (items != null && fileName != null && !fileName.isEmpty()) {
            String best = null;
            for (WorkspaceItemDto it : items) {
                if (it == null || "directory".equals(it.type)) continue;
                String ip = it.path;
                if (ip == null) continue;
                String norm = ip.replace('\\', '/');
                if (norm.equalsIgnoreCase(p) || norm.endsWith("/" + p.toLowerCase(Locale.ROOT))) return norm;
                if (shortDiagnosticPath(norm).equalsIgnoreCase(fileName)) {
                    if (best == null || norm.length() < best.length()) best = norm;
                }
            }
            if (best != null) return best;
        }

        if (p.contains("/")) return p;
        return p;
    }

    private void appendTerminal(String text) {
        if (text == null) return;
        String clean = stripAnsi(text);
        terminalArea.appendText(clean);
        captureTerminalDiagnostics(clean);
    }

    private String filterTerminalBootstrapChunk(String chunk) {
        if (!terminalBootstrapSuppress) return chunk;
        if (chunk == null || chunk.isEmpty()) return chunk;
        synchronized (terminalBootstrapBuffer) {
            terminalBootstrapBuffer.append(chunk);
            String buf = terminalBootstrapBuffer.toString();
            String normalized = buf.replace("\r\n", "\n").replace('\r', '\n');

            boolean hasBootstrapCmd = normalized.contains("OutputEncoding") && normalized.contains("UTF8");
            if (hasBootstrapCmd) {
                // Drop bootstrap echo and the prompt that follows it; keep anything after that prompt.
                int promptPos = normalized.lastIndexOf("\nPS ");
                if (promptPos < 0 && normalized.startsWith("PS ")) promptPos = 0;
                if (promptPos >= 0) {
                    int gt = normalized.indexOf('>', promptPos);
                    if (gt >= 0) {
                        String after = normalized.substring(gt + 1);
                        if (after.startsWith(" ")) after = after.substring(1);
                        after = after.replaceFirst("^[\\n]+", "");
                        terminalBootstrapSuppress = false;
                        terminalBootstrapBuffer.setLength(0);
                        return after.isEmpty() ? "" : after;
                    }
                }
                if (normalized.length() > 8192) {
                    terminalBootstrapSuppress = false;
                    terminalBootstrapBuffer.setLength(0);
                    return buf;
                }
                return "";
            }

            // No bootstrap command echoed (common with -Command). Swallow the first clean prompt only.
            String trimmed = normalized.trim();
            if (trimmed.matches("(?s)PS\\s+[^\\n]*>\\s*")) {
                terminalBootstrapSuppress = false;
                terminalBootstrapBuffer.setLength(0);
                return "";
            }

            // If we got real output quickly, stop suppressing and flush.
            if (normalized.contains("\n") || normalized.length() > 160) {
                terminalBootstrapSuppress = false;
                terminalBootstrapBuffer.setLength(0);
                return buf;
            }
            return "";
        }
    }

    private String stripAnsi(String s) {
        // Remove common ANSI escape sequences (colors/cursor). Keeps output readable in TextArea.
        return s.replaceAll("\u001B\\[[;\\d]*[ -/]*[@-~]", "")
                .replaceAll("\u001B\\][^\u0007]*(\u0007|\u001B\\\\)", "")
                .replace("\r", "");
    }
    private void log(String msg) { if (outputArea != null) outputArea.appendText(msg + "\n"); }
    private void status(String msg) { if (statusLabel != null) statusLabel.setText(msg); }

    private void updateCursor(TextArea area) {
        if (area == null) { if (cursorLabel != null) cursorLabel.setText(""); return; }
        int caret = area.getCaretPosition();
        String text = area.getText(0, caret);
        int line = 1; int col = 1;
        for (int i = 0; i < text.length(); i++) { if (text.charAt(i) == '\n') { line++; col = 1; } else { col++; } }
        if (cursorLabel != null) cursorLabel.setText("Ln " + line + ", Col " + col);
    }

    private void updateCursorForWidget(EditorWidget widget) {
        if (cursorLabel == null) return;
        if (widget == null) { cursorLabel.setText("Ln 1, Col 1"); return; }
        cursorLabel.setText("Ln " + Math.max(1, widget.caretLine) + ", Col " + Math.max(1, widget.caretCol));
    }

    /** O textarea HTML normaliza CRLF para LF; comparar sem normalizar marca o arquivo como sujo ao abrir. */
    private static String normalizeNewlines(String s) {
        if (s == null) return "";
        return s.replace("\r\n", "\n").replace("\r", "\n");
    }

    /** Sincroniza Ln/Col e intervalo de selecao diretamente do editor (fallback independente do javaBridge). */
    private void syncCaretFromEditor(EditorWidget widget) {
        if (widget == null || !widget.ready) return;
        try {
            Object v = widget.engine.executeScript("window.__getCaretInfo()");
            if (v == null) return;
            String[] p = String.valueOf(v).split("\\|");
            if (p.length < 4) return;
            widget.selStartLine = parseIntSafe(p[0], 1);
            widget.selStartCol = parseIntSafe(p[1], 1);
            widget.selEndLine = parseIntSafe(p[2], 1);
            widget.selEndCol = parseIntSafe(p[3], 1);
            widget.caretLine = widget.selStartLine;
            widget.caretCol = widget.selStartCol;
            updateCursorForWidget(widget);
        } catch (Exception ignored) {}
    }

    private static int parseIntSafe(String s, int fallback) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return fallback; }
    }

    private void startCaretSync() {
        if (caretSyncTimer != null) return;
        caretSyncTimer = new Timeline(new KeyFrame(Duration.millis(250), e -> {
            try {
                EditorWidget w = findEditorWidget(editorTabs.getSelectionModel().getSelectedItem());
                if (w != null && w.ready) syncCaretFromEditor(w);
            } catch (Exception ignored) {}
        }));
        caretSyncTimer.setCycleCount(Timeline.INDEFINITE);
        caretSyncTimer.play();
    }

    /** Linha inicial (1-based) da selecao atual no editor; -1 se nao houver selecao. */
    private int getSelectedStartLine() {
        Tab tab = editorTabs.getSelectionModel().getSelectedItem();
        EditorWidget w = findEditorWidget(tab);
        if (w == null) return -1;
        syncCaretFromEditor(w);
        String sel = getEditorSelection(w);
        if (sel == null || sel.isEmpty()) return -1;
        return Math.max(1, w.selStartLine);
    }

    private void installShortcuts(Scene scene) {
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.S, KeyCombination.CONTROL_DOWN), this::saveCurrentTab);
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.N, KeyCombination.CONTROL_DOWN), this::createNewFile);
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.W, KeyCombination.CONTROL_DOWN), this::closeCurrentTab);
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.O, KeyCombination.CONTROL_DOWN, KeyCombination.SHIFT_DOWN), this::openFolderPicker);
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.P, KeyCombination.CONTROL_DOWN), () -> showQuickOpen("files"));
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.F, KeyCombination.CONTROL_DOWN, KeyCombination.SHIFT_DOWN), () -> showQuickOpen("text"));
    }

    private void copyToClipboard(String text) {
        ClipboardContent c = new ClipboardContent(); c.putString(text == null ? "" : text); Clipboard.getSystemClipboard().setContent(c);
    }

    // --------------------- Editor (WebView + line numbers + lightweight syntax) ---------------------

    private EditorWidget createEditorWidget(String path, String content) {
        final WebView webView = new WebView();
        webView.setContextMenuEnabled(false);
        webView.getStyleClass().add("code-webview");
        final WebEngine engine = webView.getEngine();

        final boolean markdown = isMarkdownPath(path);
        final VBox mdBox = new VBox(8);
        mdBox.getStyleClass().add("md-root");
        mdBox.setPadding(new Insets(14));
        final ScrollPane mdScroll = new ScrollPane(mdBox);
        mdScroll.setFitToWidth(true);
        mdScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        mdScroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        mdScroll.getStyleClass().add("chat-scroll");

        final ToggleButton viewBtn = new ToggleButton("Preview MD");
        viewBtn.getStyleClass().addAll("ghost-btn", "small-btn");
        viewBtn.setVisible(markdown);
        viewBtn.setManaged(markdown);

        final StackPane stack = new StackPane(webView);
        if (markdown) {
            stack.getChildren().add(mdScroll);
            mdScroll.setVisible(false);
            mdScroll.setManaged(false);
        }

        final EditorWidget widget = new EditorWidget(webView, engine, path, markdown, stack, mdScroll, mdBox, viewBtn);
        widget.lastText = normalizeNewlines(content);
        widget.originalText = widget.lastText;
        widget.currentText = widget.lastText;

        viewBtn.setOnAction(e -> setMarkdownPreviewMode(widget, viewBtn.isSelected()));
        // arquivo .md abre em Preview por padrao
        if (markdown) {
            viewBtn.setSelected(true);
            setMarkdownPreviewMode(widget, true);
        }

        engine.getLoadWorker().stateProperty().addListener((obs, o, n) -> {
            if (n == Worker.State.SUCCEEDED) {
                try {
                    JSObject win = (JSObject) engine.executeScript("window");
                    widget.bridge = new EditorBridge(widget, NoturnoDesktop.this);
                    win.setMember("javaBridge", widget.bridge);
                    engine.executeScript("window.__setText(" + jsString(widget.lastText) + ");");
                    engine.executeScript("window.__setTheme(" + syntaxThemeJson(editorLangForPath(path)) + ");");
                    engine.executeScript("window.__setLang(" + jsString(editorLangForPath(path)) + ");");
                    widget.ready = true;
                    if (widget.pendingLine > 0) {
                        try { engine.executeScript("window.__gotoLine(" + widget.pendingLine + ");"); } catch (Exception ignored) {}
                        widget.pendingLine = 0;
                    }
                    Platform.runLater(() -> updateCursorForWidget(widget));
                } catch (Exception e) {
                    log("[editor] falha init JS: " + e.getMessage());
                }
            }
        });
        String html = buildEditorHtml(content == null ? "" : content, editorLangForPath(path));
        try {
            engine.loadContent(html);
        } catch (Throwable t) {
            // fallback: tenta abrir como texto simples sem highlight
            try {
                String safe = htmlEscape(content == null ? "" : content);
                engine.loadContent("<!doctype html><html><body style='margin:0;background:#101114;color:#e8eaf0'><pre style='white-space:pre-wrap;padding:12px;font:12px Consolas,monospace'>"+safe+"</pre></body></html>");
            } catch (Throwable ignored) {}
            log("[editor] falha ao carregar WebView: " + t.getMessage());
        }
        return widget;
    }

    private static boolean isMarkdownPath(String path) {
        if (path == null) return false;
        String p = path.toLowerCase(Locale.ROOT).trim();
        return p.endsWith(".md") || p.endsWith(".markdown");
    }

    private void setMarkdownPreviewMode(EditorWidget widget, boolean preview) {
        if (widget == null || !widget.markdown) return;
        widget.markdownPreviewMode = preview;
        if (widget.mdScroll != null) {
            widget.mdScroll.setVisible(preview);
            widget.mdScroll.setManaged(preview);
        }
        if (widget.webView != null) {
            widget.webView.setVisible(!preview);
            widget.webView.setManaged(!preview);
        }
        if (widget.viewModeBtn != null) {
            widget.viewModeBtn.setSelected(preview);
            widget.viewModeBtn.setText(preview ? "Editor" : "Preview MD");
            widget.viewModeBtn.setTooltip(new Tooltip(preview ? "Voltar para o editor" : "Visualizar Markdown"));
        }
        if (preview) {
            refreshMarkdownPreview(widget);
        }
    }

    private void refreshMarkdownPreview(EditorWidget widget) {
        if (widget == null || !widget.markdown || widget.mdBox == null) return;
        String md = getEditorText(widget);
        Node rendered = renderMarkdown(md == null ? "" : md);
        widget.mdBox.getChildren().setAll(rendered);
    }

    public static class EditorBridge {
        private final EditorWidget widget;
        private final NoturnoDesktop owner;
        public EditorBridge(EditorWidget widget, NoturnoDesktop owner) { this.widget = widget; this.owner = owner; }
        public void onTextChanged(String text, double line, double col) {
            widget.currentText = text == null ? "" : text;
            updateCaret((int) Math.round(line), (int) Math.round(col));
            final boolean dirty = !normalizeNewlines(widget.currentText).equals(normalizeNewlines(widget.originalText));
            if (dirty != widget.dirty) {
                widget.dirty = dirty;
                final NoturnoDesktop o = owner;
                Platform.runLater(() -> { if (o != null) o.updateTabDirtyIndicator(widget); });
            }
            if (widget.markdown && widget.markdownPreviewMode) {
                final NoturnoDesktop o = owner;
                Platform.runLater(() -> { if (o != null) o.refreshMarkdownPreview(widget); });
            }
        }
        public void onSelectionChanged(String text, double line, double col) {
            widget.selectedText = text == null ? "" : text;
            updateCaret((int) Math.round(line), (int) Math.round(col));
            if (owner != null) owner.syncCaretFromEditor(widget);
            final String sel = widget.selectedText;
            final NoturnoDesktop o = owner;
            if (o != null && sel != null && sel.trim().length() > 10) {
                Platform.runLater(() -> o.scheduleAutoInsight(sel));
            }
        }

        /** Atualiza a posicao do caret e reflete "Ln x, Col y" na barra de status. */
        private void updateCaret(int line, int col) {
            final int l = Math.max(1, line);
            final int c = Math.max(1, col);
            if (l == widget.caretLine && c == widget.caretCol) return;
            widget.caretLine = l;
            widget.caretCol = c;
            final NoturnoDesktop o = owner;
            if (o != null) Platform.runLater(() -> o.updateCursorForWidget(widget));
        }

        public void onHover(String token, double x, double y) {
            final NoturnoDesktop o = owner;
            final String t = token == null ? "" : token.trim();
            if (o == null || t.length() < 2) return;
            o.showHoverInsight(widget, t, (int) Math.round(x), (int) Math.round(y));
        }

        public void onComplete(String prefix) {
            final NoturnoDesktop o = owner;
            final String p = prefix == null ? "" : prefix.trim();
            if (o == null || p.length() < 2) return;
            o.requestDocCompletion(widget, p);
        }

        public void onKeywordDocs(String keywords) {
            final NoturnoDesktop o = owner;
            if (o != null) o.requestKeywordDocs(widget, keywords);
        }

        public void onKeywordClick(String token, double x, double y) {
            final NoturnoDesktop o = owner;
            final String t = token == null ? "" : token.trim();
            if (o == null || t.isEmpty()) return;
            o.showHoverInsight(widget, t, (int) Math.round(x), (int) Math.round(y));
        }

        public void copyText(String text) {
            final NoturnoDesktop o = owner;
            if (o != null && text != null) o.copyToClipboard(text);
        }
    }

    private static String jsString(String s) {
        if (s == null) s = "";
        // Evita estourar memoria/bridge do WebView ao abrir arquivos enormes (.log etc.)
        final int MAX = 400_000;
        boolean truncated = false;
        if (s.length() > MAX) {
            s = s.substring(0, MAX) + "\n\n[... truncado para exibicao ...]";
            truncated = true;
        }
        StringBuilder sb = new StringBuilder(s.length() + 32);
        sb.append("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': sb.append("\\\\"); break;
                case '"': sb.append("\\\""); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\u2028': sb.append("\\u2028"); break;
                case '\u2029': sb.append("\\u2029"); break;
                default:
                    if (c < 32) sb.append(String.format("\\u%04x", (int) c));
                    else if (c > 0x7FFF) {
                        // mantem unicode; JS aceita direto, mas garantimos escape seguro para BMP alto/surrogates
                        sb.append(String.format("\\u%04x", (int) c));
                    } else sb.append(c);
            }
        }
        sb.append("\"");
        return sb.toString();
    }

    private static String htmlEscape(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                case '\'': sb.append("&#39;"); break;
                default: sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String editorLangForPath(String path) {
        if (path == null) return "plain";
        String p = path.toLowerCase(Locale.ROOT);
        if (p.endsWith(".java")) return "java";
        if (p.endsWith(".py")) return "python";
        if (p.endsWith(".js")) return "javascript";
        if (p.endsWith(".ts")) return "typescript";
        if (p.endsWith(".html") || p.endsWith(".htm")) return "xml";
        if (p.endsWith(".xml") || p.endsWith(".pom")) return "xml";
        if (p.endsWith(".css")) return "css";
        if (p.endsWith(".json")) return "json";
        if (p.endsWith(".sql")) return "sql";
        if (p.endsWith(".yml") || p.endsWith(".yaml")) return "yaml";
        if (p.endsWith(".md")) return "markdown";
        if (p.endsWith(".sh") || p.endsWith(".bat") || p.endsWith(".ps1")) return "shell";
        if (p.endsWith(".properties") || p.endsWith(".conf") || p.endsWith(".ini")) return "properties";
        if (p.endsWith(".log") || p.endsWith(".txt") || p.endsWith(".out")) return "plain";
        return "plain";
    }

    private String buildEditorHtml(String content, String lang) {
        String raw = content == null ? "" : content;
        String codeEsc = htmlEscape(raw);
        String taEsc = htmlEscape(raw);
        String langJs = jsString(lang == null || lang.trim().isEmpty() ? "plain" : lang);
        String editorJs = loadEditorJs();
        // Editor: textarea transparente sobre a camada de highlight (#hl).
        // O comportamento (realce, autocomplete, tooltip) fica em resources/editor/editor.js.
        return "<!doctype html><html><head><meta charset='UTF-8'/>"
                + "<style>"
                + "html,body{margin:0;padding:0;height:100%;width:100%;overflow:hidden;background:#101114;color:#e8eaf0;}"
                + "*{box-sizing:border-box;}"
                + ".wrap{display:flex;height:100%;width:100%;min-width:0;}"
                + ".gutter{width:56px;min-width:56px;padding:12px 8px 40px 0;text-align:right;color:#6b7280;background:#14161b;"
                + "border-right:1px solid #252832;user-select:none;overflow:hidden;line-height:20px;font-size:12px;font-family:Consolas,'JetBrains Mono',monospace;white-space:pre;}"
                + ".editor{position:relative;flex:1 1 auto;min-width:0;height:100%;overflow:hidden;background:#101114;}"
                + "#hl,#ta{position:absolute;top:0;left:0;right:0;bottom:0;margin:0;padding:12px 14px 40px 14px;border:0;outline:none;"
                + "font-family:Consolas,'JetBrains Mono',monospace;font-size:13px;line-height:20px;tab-size:4;white-space:pre;letter-spacing:normal;"
                + "overflow:auto;width:100%;height:100%;}"
                + "#hl{pointer-events:none;color:#e8eaf0;background:#101114;z-index:1;}"
                + "#ta{resize:none;background:transparent;color:transparent;caret-color:#facc15;z-index:2;-webkit-text-fill-color:transparent;}"
                + "#ta.plain{color:#e8eaf0;-webkit-text-fill-color:#e8eaf0;}"
                + "#ta::selection{background:rgba(250,204,21,0.28);}"
                + "#code{display:block;font-family:inherit;white-space:pre;min-height:100%;}"
                + ".tok-chip{padding:0 3px;margin:0 -3px;border-radius:4px;background:rgba(255,255,255,.05);box-shadow:inset 0 0 0 1px rgba(255,255,255,.08);}"
                + ".tok-chip-off{opacity:.4;}"
                + ".hv-top{display:block;margin:0 0 6px 0;}"
                + ".hv-symbol{font:600 15px 'Segoe UI',Arial;color:#f2f6ff;word-break:break-word;}"
                + ".hv-pill{display:inline-block;margin-left:6px;padding:1px 8px;border-radius:999px;font:600 9.5px 'Segoe UI',Arial;letter-spacing:.6px;text-transform:uppercase;color:#a9c8ff;background:rgba(96,150,235,.16);border:1px solid rgba(120,170,240,.38);vertical-align:middle;}"
                + ".hv-sec{font:600 10px 'Segoe UI',Arial;color:#8fb4ff;text-transform:uppercase;letter-spacing:.7px;margin:11px 0 6px 0;padding-bottom:3px;border-bottom:1px solid rgba(120,150,200,.18);}"
                + ".hv-docs{display:block;}"
                + ".hv-card{margin:0 0 9px 0;padding:9px 11px;border-radius:8px;background:rgba(255,255,255,.035);border:1px solid rgba(120,150,200,.14);}"
                + ".hv-card-head{font:600 12.5px 'Segoe UI',Arial;color:#eef3fc;line-height:1.35;margin-bottom:2px;word-break:break-word;}"
                + ".hv-cont{display:inline-block;margin-left:4px;padding:0 6px;border-radius:999px;font:600 9px 'Segoe UI',Arial;color:#9fb6d8;background:rgba(120,150,200,.14);vertical-align:middle;text-transform:none;letter-spacing:0;}"
                + ".hv-card-src{font:10px Consolas,'JetBrains Mono',monospace;color:#77839a;margin:1px 0 7px 0;}"
                + ".hv-doc{font:12.5px/1.55 'Segoe UI',Arial;color:#c7d2e4;word-break:break-word;}"
                + ".hv-doc p{margin:5px 0;}"
                + ".hv-doc h1,.hv-doc h2,.hv-doc h3,.hv-doc h4{font:600 12.5px 'Segoe UI',Arial;color:#eaf1ff;margin:10px 0 5px 0;}"
                + ".hv-doc ul,.hv-doc ol{margin:5px 0 9px 22px;padding:0;}"
                + ".hv-doc li{margin:3px 0;}"
                + ".hv-doc blockquote{margin:6px 0;padding:6px 10px;border-left:3px solid rgba(120,170,240,.5);background:rgba(255,255,255,.03);color:#c3d0e4;}"
                + ".hv-doc hr{border:0;border-top:1px solid rgba(120,150,200,.18);margin:8px 0;}"
                + ".hv-doc a{color:#8ab4ff;text-decoration:underline;}"
                + ".hv-doc code{background:rgba(120,150,200,.14);padding:1px 4px;border-radius:4px;font:11.5px Consolas,'JetBrains Mono',monospace;color:#ffd48a;}"
                + ".hv-doc pre{background:rgba(6,10,18,.62);border:1px solid rgba(120,150,200,.18);border-radius:6px;padding:8px 10px;margin:7px 0 10px 0;overflow:auto;}"
                + ".hv-doc pre code{background:transparent;padding:0;color:#c8e6ff;font:11.5px/1.45 Consolas,'JetBrains Mono',monospace;white-space:pre;}"
                + ".hv-doc table{border-collapse:collapse;width:100%;margin:7px 0 10px 0;font-size:11.5px;}"
                + ".hv-doc th,.hv-doc td{border:1px solid rgba(120,150,200,.24);padding:5px 7px;text-align:left;vertical-align:top;}"
                + ".hv-doc th{background:rgba(120,150,200,.12);color:#dce8ff;font-weight:600;}"
                + ".hv-empty{font:12px 'Segoe UI',Arial;color:#8b96a8;}"
                + "#hoverTip .tip-body{max-height:520px;overflow:auto;word-break:break-word;-webkit-user-select:text;user-select:text;}"
                + "#hoverTip .tip-actions{text-align:right;margin-top:9px;padding-top:8px;border-top:1px solid rgba(120,150,200,.18);min-height:24px;}"
                + "#hoverTip .tip-hint{float:left;font:10px/22px 'Segoe UI',Arial;color:#5f6b7d;}"
                + "#hoverTip .tip-btn{display:inline-block;margin-left:6px;padding:3px 10px;border-radius:6px;border:1px solid rgba(120,170,240,.35);background:rgba(120,170,240,.14);color:#cfe0ff;font:600 10.5px 'Segoe UI',Arial;cursor:pointer;}"
                + "#hoverTip .tip-btn:hover{background:rgba(120,170,240,.26);}"
                + "</style></head><body>"
                + "<div class='wrap'>"
                + "<div id='gutter' class='gutter'>1</div>"
                + "<div id='editor' class='editor'>"
                + "<pre id='hl' aria-hidden='true'><code id='code'>" + codeEsc + "</code></pre>"
                + "<textarea id='ta' class='plain' spellcheck='false' wrap='off'>" + taEsc + "</textarea>"
                + "</div></div>"
                + "<script>window.__initialLang=" + langJs + ";</script>"
                + "<script>" + editorJs + "</script>"
                + "</body></html>";
    }

    /** Le o script do editor empacotado em resources/editor/editor.js. */
    private String loadEditorJs() {
        InputStream in = null;
        try {
            in = getClass().getResourceAsStream("/editor/editor.js");
            if (in == null) return "";
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int r;
            while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) { }
        }
    }



    private void copyCurrentPath() { String p = getCurrentPath(); if (p != null) { copyToClipboard(p); status("Caminho copiado: " + p); } }

    private void showError(String title, String msg) { showError(null, title, msg); }

    private void showError(Window owner, String title, String msg) {
        Alert a = new Alert(Alert.AlertType.ERROR, msg, ButtonType.OK);
        if (owner != null) a.initOwner(owner);
        a.setHeaderText(title);
        a.showAndWait();
        log("[erro] " + title + ": " + msg);
    }
    private void showInfo(String msg) { Alert a = new Alert(Alert.AlertType.INFORMATION, msg, ButtonType.OK); a.setHeaderText(null); a.showAndWait(); }

    private HBox buildStatusBar() {
        statusLabel = new Label("Pronto");
        statusLabel.getStyleClass().add("status-text");
        cursorLabel = new Label("Ln 1, Col 1");
        cursorLabel.getStyleClass().add("status-text");
        Label mode = new Label("NOTURNO");
        mode.getStyleClass().add("status-accent");
        Label right = new Label("Ollama local");
        right.getStyleClass().add("status-text");
        Region sp1 = new Region(); HBox.setHgrow(sp1, Priority.ALWAYS);
        HBox bar = new HBox(14, mode, new Separator(Orientation.VERTICAL), statusLabel, sp1, cursorLabel, new Separator(Orientation.VERTICAL), right);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("status-bar");
        return bar;
    }

    public static void main(String[] args) { launch(args); }
}
