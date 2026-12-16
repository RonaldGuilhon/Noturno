package com.ide_llm.desktop;

import javafx.application.Application;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.util.Duration;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.*;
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
import javafx.scene.layout.*;
import javafx.scene.shape.SVGPath;
import javafx.scene.paint.Color;
import javafx.stage.DirectoryChooser;
import javafx.stage.Stage;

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
public class IdeLlmDesktop extends Application {

    private static final class EditorWidget {
        final WebView webView;
        final WebEngine engine;
        final String path;
        String lastText = "";
        volatile String currentText = "";
        volatile String selectedText = "";
        volatile int caretLine = 1;
        volatile int caretCol = 1;
        volatile boolean ready = false;

        EditorWidget(WebView webView, WebEngine engine, String path) {
            this.webView = webView;
            this.engine = engine;
            this.path = path;
        }
    }

    private static final class ExplorerEntry {
        final String name;
        final String type; // file|directory
        ExplorerEntry(String name, String type) { this.name = name; this.type = type; }
        @Override public String toString() { return name; }
    }

    private static final String DEFAULT_API_BASE = "http://localhost:8080/api";
    private static final String DEFAULT_MODEL = "qwen2.5-coder:7b";
    private static final String SYSTEM_PROMPT =
            "Voc? ? o assistente de IA integrado ao ide_llm, uma IDE local especializada em desenvolvimento de software. " +
            "Seja objetivo, t?cnico e pr?tico. " +
            "Voc? TEM acesso ao contexto do projeto aberto na IDE: a lista de arquivos do workspace e o arquivo atualmente aberto no editor (incluindo sele??o) podem ser enviados junto com a mensagem. " +
            "Use esse contexto para responder sobre o projeto real do usu?rio. Quando o usu?rio perguntar sobre o projeto/workspace, baseie-se no contexto fornecido. " +
            "Se o contexto de arquivos n?o for suficiente, pe?a ao usu?rio para abrir o arquivo no editor ou diga exatamente qual arquivo precisa ver. " +
            "Ajude com: explica??o de c?digo, bugs, refatora??o, testes, arquitetura, performance, seguran?a, Git e comandos. " +
            "Quando gerar c?digo, prefira c?digo completo e pronto para uso. " +
            "Quando sugerir comandos de terminal, use blocos markdown ```bash```. " +
            "Quando sugerir altera??es em arquivos, indique claramente o caminho do arquivo.";

    private TextField apiBaseField;
    private PasswordField apiKeyField;
    private ComboBox<String> modelBox;
    private Label statusLabel;
    private Label ollamaLabel;
    private Label cursorLabel;
    private Label workspaceLabel;

    private TreeView<ExplorerEntry> explorer;
    private TabPane editorTabs;
    private VBox chatMessages;
    private ScrollPane chatScroll;
    private Node chatTypingNode;
    private Node chatEmptyState;
    private TextArea promptArea;
    private TextArea terminalArea;
    private TextField terminalInput;
    private TextArea outputArea;
    private Button sendButton;
    private Task<String> chatTask;
    private List<Map<String, String>> conversation = new ArrayList<Map<String, String>>();

    // UI state
    private BorderPane rootShell;
    private SplitPane mainSplit;
    private VBox aiPanel;
    private StackPane sidePanelStack;
    private Button[] railButtons;
    private VBox explorerPanel;
    private VBox searchPanel;
    private VBox gitPanel;
    private VBox extensionsPanel;
    private VBox projectsPanel;
    private VBox settingsPanel;
    private Label breadcrumbLabel;
    private Label contextChipLabel;
    private Label workspaceFooterLabel;
    private Label chatModelLabel;
    private Label chatContextLabel;
    private Label ctxLangLabel;
    private VBox recentProjectsBox;
    private VBox recentProjectsBoxHome;
    private String activeNav = "explorer";
    private String terminalCwd; // null = workspace root
    private String currentWorkspaceRoot;

    // Real terminal (local shell)
    private Process terminalProcess;
    private java.io.BufferedWriter terminalWriter;
    private Thread terminalReaderThread;
    private volatile boolean terminalAlive = false;
    private final Object terminalLock = new Object();

    private static final String RECENTS_FILE = System.getProperty("user.home") + File.separator + ".ide_llm_recents.txt";

    private static final String PREFS_FILE = System.getProperty("user.home") + File.separator + ".ide_llm_prefs.properties";
    private final java.util.Properties uiPrefs = new java.util.Properties();
    private ComboBox<String> languageBox;

    @Override
    public void start(Stage primaryStage) {
        loadUiPrefs();
        primaryStage.setTitle("ide_llm ? Nocturne IDE");
        primaryStage.setMinWidth(1320);
        primaryStage.setMinHeight(820);

        rootShell = new BorderPane();
        rootShell.getStyleClass().add("root-shell");
        rootShell.setTop(buildTop());
        Node left = buildLeftRailAndPanel();
        Node center = buildEditorShell();
        aiPanel = buildAiPanel();

        mainSplit = new SplitPane();
        mainSplit.setOrientation(Orientation.HORIZONTAL);
        mainSplit.getItems().addAll(left, center, aiPanel);
        mainSplit.setDividerPositions(0.20, 0.74);
        SplitPane.setResizableWithParent(left, Boolean.FALSE);
        SplitPane.setResizableWithParent(aiPanel, Boolean.FALSE);

        rootShell.setCenter(mainSplit);
        rootShell.setBottom(buildStatusBar());

        Scene scene = new Scene(rootShell, 1520, 920);
        java.net.URL css = getClass().getResource("/style.css");
        if (css != null) scene.getStylesheets().add(css.toExternalForm());
        installShortcuts(scene);

        primaryStage.setScene(scene);
        primaryStage.setOnCloseRequest(e -> {
            stopTerminalShell(false);
        });
        primaryStage.show();

        showSidePanel("explorer");
        log("IDE iniciada.");
        startTerminalShell();
        log("Ollama roda por tr?s (backend local). Clique em Conectar para validar.");
        refreshWorkspace();
        refreshModels();
        checkStatus();
        loadRecents();
    }

    private VBox buildTop() {
        // Brand row
        Label mark = new Label("◆");
        mark.getStyleClass().add("brand-mark");
        Label name = new Label("ide_llm");
        name.getStyleClass().add("brand-name");
        Label tag = new Label("NOCTURNE  •  IDE local com IA");
        tag.getStyleClass().add("brand-tag");
        VBox brandText = new VBox(0, name, tag);
        HBox brand = new HBox(10, mark, brandText);
        brand.setAlignment(Pos.CENTER_LEFT);

        workspaceLabel = new Label("Nenhuma pasta aberta");
        workspaceLabel.getStyleClass().add("workspace-pill");
        workspaceLabel.setMaxWidth(520);
        workspaceLabel.setTooltip(new Tooltip("Clique para abrir uma pasta"));
        workspaceLabel.setOnMouseClicked(e -> openFolderPicker());

        Region sp = new Region(); HBox.setHgrow(sp, Priority.ALWAYS);

        ollamaLabel = new Label("Verificando conex?o...");
        ollamaLabel.getStyleClass().addAll("conn-pill", "conn-off");

        Button connectBtn = new Button("Conectar");
        connectBtn.getStyleClass().add("ghost-btn");
        connectBtn.setOnAction(e -> { checkStatus(); refreshModels(); refreshWorkspace(); refreshWorkspaceRootLabel(); });

        HBox brandBar = new HBox(14, brand, workspaceLabel, sp, ollamaLabel, connectBtn);
        brandBar.setAlignment(Pos.CENTER_LEFT);
        brandBar.getStyleClass().add("brand-bar");

        // Command bar
        apiBaseField = new TextField(DEFAULT_API_BASE);
        apiBaseField.setPrefWidth(260);
        apiBaseField.setPromptText("http://localhost:8080/api");
        apiKeyField = new PasswordField();
        apiKeyField.setText("change-me-in-production");
        apiKeyField.setPrefWidth(180);
        apiKeyField.setPromptText("X-API-KEY");

        modelBox = new ComboBox<String>();
        modelBox.setEditable(true);
        modelBox.getItems().add(DEFAULT_MODEL);
        modelBox.setValue(DEFAULT_MODEL);
        modelBox.setPrefWidth(220);

        Button openBtn = new Button("Abrir pasta");
        openBtn.getStyleClass().add("primary-cta");
        openBtn.setOnAction(e -> openFolderPicker());

        Button saveBtn = new Button("Salvar");
        saveBtn.getStyleClass().add("ghost-btn");
        saveBtn.setOnAction(e -> saveCurrentTab());

        Button runBtn = new Button("Terminal");
        runBtn.getStyleClass().add("ghost-btn");
        runBtn.setOnAction(e -> { showBottomDock(); terminalInput.requestFocus(); });

        Button homeBtn = new Button("Início");
        homeBtn.getStyleClass().add("ghost-btn");
        homeBtn.setOnAction(e -> openHomeTab());

        Button settingsBtn = new Button("Configurações");
        settingsBtn.getStyleClass().add("ghost-btn");
        settingsBtn.setOnAction(e -> toggleSettings());

        Label modelHint = new Label("Modelo:");
        modelHint.getStyleClass().add("muted");
        Label modelValue = new Label(DEFAULT_MODEL);
        modelValue.getStyleClass().add("workspace-pill");
        modelBox.valueProperty().addListener((obs, o, n) -> {
            if (n != null) modelValue.setText(n);
            if (chatModelLabel != null) chatModelLabel.setText("Ollama local ? " + (n == null || n.trim().isEmpty() ? DEFAULT_MODEL : n.trim()));
        });

        Region sp2 = new Region(); HBox.setHgrow(sp2, Priority.ALWAYS);

        HBox commandBar = new HBox(10,
                openBtn, saveBtn, runBtn, homeBtn,
                new Separator(Orientation.VERTICAL),
                modelHint, modelValue,
                sp2);
        commandBar.setAlignment(Pos.CENTER_LEFT);
        commandBar.getStyleClass().add("command-bar");

        MenuBar menuBar = buildMenuBar();
        menuBar.setVisible(false);
        menuBar.setManaged(false); // keep for accelerators only; visual is custom

        VBox top = new VBox(menuBar, brandBar, commandBar);
        top.getStyleClass().add("top-shell");
        return top;
    }

    private void toggleSettings() {
        showSidePanel(activeNav.equals("settings") ? "explorer" : "settings");
    }

    private void showBottomDock() {
        // ensure bottom dock visible
        if (rootShell.getCenter() instanceof SplitPane) {
            SplitPane sp = (SplitPane) rootShell.getCenter();
            if (sp.getItems().size() > 1) sp.setDividerPositions(0.72);
        }
    }

    private HBox buildLeftRailAndPanel() {
        VBox rail = new VBox(10);
        rail.getStyleClass().add("activity-rail");
        rail.setAlignment(Pos.TOP_CENTER);

        Button navExplorer = railBtn("\u2630", "Explorer");
        Button navGit = railBtn("\u2387", "Git");
        Button navProj = railBtn("\u25A3", "Projetos");
        Region grow = new Region(); VBox.setVgrow(grow, Priority.ALWAYS);
        Button navSettings = railBtn("\u2699", "Configura??es");

        navExplorer.setOnAction(e -> showSidePanel("explorer"));
        navGit.setOnAction(e -> showSidePanel("git"));
        navProj.setOnAction(e -> showSidePanel("projects"));
        navSettings.setOnAction(e -> showSidePanel("settings"));

        rail.getChildren().addAll(navExplorer, navGit, navProj, grow, navSettings);
        // store refs by userData
        navExplorer.setUserData("explorer");
        navGit.setUserData("git");
        navProj.setUserData("projects");
        navSettings.setUserData("settings");
        railButtons = new Button[]{navExplorer, navGit, navProj, navSettings};
        rail.setUserData(railButtons);

        explorerPanel = buildExplorerPanel();
        searchPanel = buildPlaceholderPanel("BUSCA", "Busca no projeto", "A busca global no workspace ser? conectada aqui. Use o Explorador e o Terminal (grep) enquanto isso.", "Abrir terminal", () -> { showBottomDock(); terminalInput.requestFocus(); });
        gitPanel = buildPlaceholderPanel("GIT", "Controle de vers?o", "Integra??o Git visual planejada. Use o terminal integrado para comandos git no projeto aberto.", "Focar terminal", () -> { showBottomDock(); terminalInput.setText("git status"); terminalInput.requestFocus(); });
        extensionsPanel = buildPlaceholderPanel("EXTENS?ES", "Extens?es", "Gerenciador de extens?es planejado. A arquitetura atual foca no n?cleo IDE + Ollama local.", null, null);
        projectsPanel = buildProjectsPanel();
        settingsPanel = buildSettingsPanel();

        // Pain?is removidos da rail (Busca/Extens?es/IA) n?o aparecem no menu lateral.
        sidePanelStack = new StackPane(explorerPanel, searchPanel, gitPanel, extensionsPanel, projectsPanel, settingsPanel);
        searchPanel.setVisible(false); searchPanel.setManaged(false);
        gitPanel.setVisible(false); gitPanel.setManaged(false);
        extensionsPanel.setVisible(false); extensionsPanel.setManaged(false);
        projectsPanel.setVisible(false); projectsPanel.setManaged(false);
        settingsPanel.setVisible(false); settingsPanel.setManaged(false);

        HBox wrap = new HBox(rail, sidePanelStack);
        HBox.setHgrow(sidePanelStack, Priority.ALWAYS);
        return wrap;
    }

    private Button railBtn(String icon, String tooltip) {
        Button b = new Button(icon);
        b.getStyleClass().add("rail-btn");
        b.setTooltip(new Tooltip(tooltip));
        return b;
    }

    private void showSidePanel(String name) {
        activeNav = name;
        setPanelVisible(explorerPanel, "explorer".equals(name));
        setPanelVisible(searchPanel, "search".equals(name));
        setPanelVisible(gitPanel, "git".equals(name));
        setPanelVisible(extensionsPanel, "extensions".equals(name));
        setPanelVisible(projectsPanel, "projects".equals(name));
        setPanelVisible(settingsPanel, "settings".equals(name));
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

    private void setPanelVisible(VBox panel, boolean v) { panel.setVisible(v); panel.setManaged(v); }

    private VBox buildExplorerPanel() {
        Label kicker = new Label("WORKSPACE");
        kicker.getStyleClass().add("panel-kicker");
        Label title = new Label("Explorador");
        title.getStyleClass().add("panel-title");
        Label sub = new Label("Arquivos e pastas do projeto aberto");
        sub.getStyleClass().add("panel-sub");
        VBox titles = new VBox(2, kicker, title, sub);
        HBox.setHgrow(titles, Priority.ALWAYS);

        Button newFile = iconActionSvg("M9 3h2v4h4v2h-4v4H9V9H5V7h4z", "Novo arquivo", e -> createNewFile());
        Button newFolder = iconActionSvg("M2 4h4l1.2 1.5H14V13H2V4zm1.2 2.8V11.8h9.6V6.8H2.2z", "Nova pasta", e -> createNewFolder());
        Button refresh = iconActionSvg("M12.8 7.2A4.9 4.9 0 1 0 12 11l1.2 1.2A6.5 6.5 0 1 1 14.4 6.6V4h-1.6v3.2z", "Atualizar workspace", e -> refreshWorkspace());
        HBox actions = new HBox(6, newFile, newFolder, refresh);
        actions.setAlignment(Pos.TOP_RIGHT);

        HBox topRow = new HBox(8, titles, actions);
        topRow.setAlignment(Pos.TOP_LEFT);

        VBox header = new VBox(4, topRow, sub);
        header.getStyleClass().add("panel-header");

        explorer = buildExplorer();
        VBox.setVgrow(explorer, Priority.ALWAYS);

        workspaceFooterLabel = new Label("Nenhuma pasta aberta");
        workspaceFooterLabel.getStyleClass().add("muted");
        workspaceFooterLabel.setTooltip(new Tooltip("Pasta atual do workspace"));
        workspaceFooterLabel.setPadding(new Insets(10, 14, 12, 14));
        workspaceFooterLabel.setWrapText(true);

        VBox box = new VBox(header, explorer, workspaceFooterLabel);
        box.getStyleClass().add("side-panel");
        box.setPrefWidth(320);
        box.setMinWidth(260);
        return box;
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
        b.setMinSize(30, 30);
        b.setPrefSize(30, 30);
        return b;
    }

    private Button iconActionSvg(String svg, String tooltip, javafx.event.EventHandler<javafx.event.ActionEvent> handler) {
        SVGPath path = new SVGPath();
        path.setContent(svg);
        path.setFill(Color.web("#F1F3F6"));
        path.setScaleX(0.9);
        path.setScaleY(0.9);
        StackPane g = new StackPane(path);
        g.setMinSize(16, 16);
        g.setPrefSize(16, 16);
        g.setMaxSize(16, 16);
        g.setAlignment(Pos.CENTER);
        Button b = new Button();
        b.setGraphic(g);
        b.setOnAction(handler);
        b.setTooltip(new Tooltip(tooltip));
        b.getStyleClass().addAll("ghost-btn", "icon-action-btn");
        b.setMinSize(30, 30);
        b.setPrefSize(30, 30);
        b.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        b.setAccessibleText(tooltip);
        return b;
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

    private VBox buildSettingsPanel() {
        Label kicker = new Label("CONFIGURA??ES");
        kicker.getStyleClass().add("panel-kicker");
        Label title = new Label("Ambiente");
        title.getStyleClass().add("panel-title");
        Label sub = new Label("Conex?o local do backend, modelo Ollama e prefer?ncias do chat.");
        sub.getStyleClass().add("panel-sub");
        sub.setWrapText(true);

        languageBox = new ComboBox<String>();
        languageBox.getItems().addAll("Portugu?s (pt-BR)", "English (en)");
        languageBox.setValue("en".equals(chatLanguage()) ? "English (en)" : "Portugu?s (pt-BR)");
        languageBox.setMaxWidth(Double.MAX_VALUE);
        languageBox.valueProperty().addListener((obs, o, n) -> {
            String lang = (n != null && n.toLowerCase().contains("english")) ? "en" : "pt-BR";
            uiPrefs.setProperty("chat.language", lang);
            saveUiPrefs();
            log("[config] idioma da IA: " + ("en".equals(lang) ? "English" : "Portugu?s (pt-BR)"));
            status("Idioma da IA: " + ("en".equals(lang) ? "English" : "Portugu?s (pt-BR)"));
        });

        Label langHint = new Label("For?a o idioma das respostas da IA (recomendado: Portugu?s pt-BR).");
        langHint.getStyleClass().add("muted");
        langHint.setWrapText(true);

        GridPane grid = new GridPane();
        grid.setHgap(10); grid.setVgap(10);
        grid.add(new Label("API base"), 0, 0); grid.add(apiBaseField, 1, 0);
        grid.add(new Label("API key"), 0, 1); grid.add(apiKeyField, 1, 1);
        grid.add(new Label("Modelo"), 0, 2); grid.add(modelBox, 1, 2);
        grid.add(new Label("Idioma da IA"), 0, 3); grid.add(languageBox, 1, 3);
        GridPane.setHgrow(apiBaseField, Priority.ALWAYS);
        GridPane.setHgrow(apiKeyField, Priority.ALWAYS);
        GridPane.setHgrow(modelBox, Priority.ALWAYS);
        GridPane.setHgrow(languageBox, Priority.ALWAYS);

        Button test = new Button("Testar conex?o");
        test.getStyleClass().add("primary-cta");
        test.setOnAction(e -> { checkStatus(); refreshModels(); refreshWorkspace(); });
        Button refreshModels = new Button("Recarregar modelos");
        refreshModels.getStyleClass().add("ghost-btn");
        refreshModels.setOnAction(e -> refreshModels());

        Label hint = new Label("Dica: para abrir pastas do Windows, execute o .jar localmente. No Docker, o workspace padr?o ? /data/workspace.");
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);

        VBox content = new VBox(12, kicker, title, sub, new Separator(), grid, langHint, new HBox(8, test, refreshModels), hint);
        content.setPadding(new Insets(18));
        VBox box = new VBox(content);
        box.getStyleClass().add("side-panel");
        box.setPrefWidth(360);
        box.setMinWidth(300);
        return box;
    }

    private SplitPane buildEditorShell() {
        editorTabs = new TabPane();
        editorTabs.getStyleClass().add("editor-tabs");
        editorTabs.setTabClosingPolicy(TabPane.TabClosingPolicy.ALL_TABS);

        breadcrumbLabel = new Label("Pronto para come?ar");
        breadcrumbLabel.getStyleClass().add("breadcrumb-text");
        Label crumbIcon = new Label("◦");
        crumbIcon.getStyleClass().add("breadcrumb-active");
        HBox breadcrumb = new HBox(8, crumbIcon, breadcrumbLabel);
        
        breadcrumb.setAlignment(Pos.CENTER_LEFT);
        breadcrumb.getStyleClass().add("breadcrumb-bar");

        openHomeTab();

        VBox editorArea = new VBox(breadcrumb, editorTabs);
        VBox.setVgrow(editorTabs, Priority.ALWAYS);
        editorArea.getStyleClass().add("editor-shell");

        TabPane bottom = buildBottomDock();
        SplitPane split = new SplitPane(editorArea, bottom);
        split.setOrientation(Orientation.VERTICAL);
        split.setDividerPositions(0.74);
        return split;
    }

    private void openHomeTab() {
        for (Tab t : editorTabs.getTabs()) {
            if ("Início".equals(t.getText())) { editorTabs.getSelectionModel().select(t); updateBreadcrumb(null); return; }
        }
        Tab tab = new Tab("Início", buildHomeView());
        tab.setClosable(true);
        tab.setOnSelectionChanged(e -> { if (tab.isSelected()) updateBreadcrumb(null); });
        editorTabs.getTabs().add(tab);
        editorTabs.getSelectionModel().select(tab);
        updateBreadcrumb(null);
    }

    private void showAiPanel() {
        if (mainSplit == null) return;
        if (aiPanel == null) aiPanel = buildAiPanel();
        if (!mainSplit.getItems().contains(aiPanel)) {
            mainSplit.getItems().add(aiPanel);
            mainSplit.setDividerPositions(0.20, 0.74);
            SplitPane.setResizableWithParent(aiPanel, Boolean.FALSE);
        }
    }

    private VBox buildAiPanel() {
        Label kicker = new Label("ASSISTENTE DE CODIGO");
        kicker.getStyleClass().add("panel-kicker");
        Label title = new Label("Inteligencia de codigo");
        title.getStyleClass().add("ai-title");
        chatModelLabel = new Label("Ollama local ? " + safeModelName());
        chatModelLabel.getStyleClass().add("ai-sub");
        VBox titleBox = new VBox(2, kicker, title, chatModelLabel);

        HBox headTop = new HBox(titleBox);
        headTop.setAlignment(Pos.CENTER_LEFT);

        // cartao de contexto (arquivo em contexto + linguagem)
        Label ctxIcon = new Label("</>");
        ctxIcon.getStyleClass().add("ctx-icon");
        contextChipLabel = new Label("\u2014");
        contextChipLabel.getStyleClass().add("ctx-file");
        chatContextLabel = new Label("Nenhum arquivo aberto");
        chatContextLabel.getStyleClass().add("ctx-sub");
        VBox ctxText = new VBox(1, contextChipLabel, chatContextLabel);
        Region ctxSpacer = new Region();
        HBox.setHgrow(ctxSpacer, Priority.ALWAYS);
        ctxLangLabel = new Label("");
        ctxLangLabel.getStyleClass().add("ctx-lang");
        HBox ctxCard = new HBox(10, ctxIcon, ctxText, ctxSpacer, ctxLangLabel);
        ctxCard.setAlignment(Pos.CENTER_LEFT);
        ctxCard.getStyleClass().add("ctx-card");

        VBox header = new VBox(12, headTop, ctxCard);
        header.getStyleClass().add("ai-header");

        chatMessages = new VBox(12);
        chatMessages.getStyleClass().add("chat-messages");
        chatMessages.setPadding(new Insets(8, 8, 12, 8));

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
        promptArea.setPrefRowCount(5);
        promptArea.setMinHeight(120);
        promptArea.setPrefHeight(130);
        promptArea.setMaxHeight(180);
        promptArea.setWrapText(true);
        promptArea.getStyleClass().add("prompt-input");
        promptArea.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER && !e.isShiftDown()) {
                sendChat();
                e.consume();
            }
        });

        sendButton = new Button("Enviar");
        sendButton.getStyleClass().addAll("primary-cta", "send-btn");
        sendButton.setTooltip(new Tooltip("Enviar prompt (Enter)"));
        sendButton.setDefaultButton(false);
        sendButton.setOnAction(e -> sendChat());
        sendButton.setDisable(true);

        promptArea.textProperty().addListener((obs, o, n) -> {
            boolean has = n != null && !n.trim().isEmpty();
            // mant?m habilitado (cancelar) durante envio
            if (chatTask != null && chatTask.isRunning()) return;
            sendButton.setDisable(!has);
        });

        Label ctxActive = new Label("\u25CE Contexto ativo");
        ctxActive.getStyleClass().add("ctx-active");
        Region promptSpacer = new Region();
        HBox.setHgrow(promptSpacer, Priority.ALWAYS);
        HBox promptBottom = new HBox(8, ctxActive, promptSpacer, sendButton);
        promptBottom.setAlignment(Pos.CENTER_LEFT);

        VBox promptShell = new VBox(8, promptArea, promptBottom);
        promptShell.getStyleClass().add("prompt-shell");

        FlowPane quick = new FlowPane(8, 8);
        quick.getChildren().addAll(
                quickChip("Explicar", "Explique detalhadamente o c\u00f3digo em contexto, descrevendo finalidade, funcionamento e depend\u00eancias."),
                quickChip("Corrigir", "Analise o c\u00f3digo em contexto, identifique poss\u00edveis erros e apresente uma corre\u00e7\u00e3o justificada."),
                quickChip("Refatorar", "Analise o c\u00f3digo em contexto e proponha uma refatora\u00e7\u00e3o que melhore legibilidade, organiza\u00e7\u00e3o e manuten\u00e7\u00e3o, preservando o comportamento."),
                quickChip("Testes", "Analise o c\u00f3digo em contexto e sugira testes unit\u00e1rios para validar seus principais comportamentos."),
                quickChip("Documentar", "Crie documenta\u00e7\u00e3o t\u00e9cnica para o c\u00f3digo em contexto, explicando responsabilidades, par\u00e2metros e retornos.")
        );

        VBox body = new VBox(12, chatStack, quick, promptShell);
        body.setPadding(new Insets(12, 14, 12, 14));
        VBox.setVgrow(chatStack, Priority.ALWAYS);

        VBox panel = new VBox(header, body);
        VBox.setVgrow(body, Priority.ALWAYS);
        panel.getStyleClass().add("ai-panel");
        panel.setPrefWidth(430);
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
        terminalInput.setPromptText("Terminal real (shell local)  digite comandos e pressione Enter");
        terminalInput.setOnAction(e -> runTerminalCommand());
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
        Label promptMark = new Label("?");
        promptMark.getStyleClass().add("prompt-mark");
        HBox termRow = new HBox(8, promptMark, terminalInput, runBtn, clearTerm, restartTerm, stopTerm);
        HBox.setHgrow(terminalInput, Priority.ALWAYS);
        termRow.setAlignment(Pos.CENTER_LEFT);
        termRow.getStyleClass().add("terminal-input-row");
        VBox termBox = new VBox(0, terminalArea, termRow);
        VBox.setVgrow(terminalArea, Priority.ALWAYS);
        Tab termTab = new Tab("Terminal", termBox);

        Tab outTab = new Tab("Saída", outputArea);

        TextArea problems = new TextArea("Nenhum problema detectado.\n\nUse o Chat IA para analisar erros e stack traces.");
        problems.setEditable(false);
        problems.setWrapText(true);
        problems.getStyleClass().add("output-area");
        Tab probTab = new Tab("Problemas", problems);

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
        Label title = new Label("Bem-vindo ao ide_llm");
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
        connect.setOnAction(e -> { checkStatus(); refreshModels(); refreshWorkspace(); });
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
    }

    private void saveUiPrefs() {
        FileOutputStream out = null;
        try {
            File f = new File(PREFS_FILE);
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            out = new FileOutputStream(f);
            uiPrefs.store(out, "ide_llm UI preferences");
        } catch (Exception e) {
            log("[prefs] falha ao salvar: " + e.getMessage());
        } finally {
            try { if (out != null) out.close(); } catch (Exception ignored) {}
        }
    }

    private String chatLanguage() {
        String v = uiPrefs.getProperty("chat.language", "pt-BR");
        return "en".equalsIgnoreCase(v) ? "en" : "pt-BR";
    }

    private String chatLanguageInstruction() {
        if ("en".equals(chatLanguage())) {
            return "LANGUAGE INSTRUCTION: Reply in English by default.\n";
        }
        return "INSTRU??O DE IDIOMA (OBRIGAT?RIA): Responda SEMPRE em Portugu?s do Brasil (pt-BR), mesmo que a pergunta, o c?digo, logs, erros ou trechos colados estejam em ingl?s. "
                + "Mantenha em ingl?s apenas identificadores de c?digo, nomes de arquivos, comandos, chaves/valores literais quando necess?rio. "
                + "As explica??es, t?tulos, listas e coment?rios da resposta devem ser em pt-BR.\n";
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
        MenuItem miExplorer = new MenuItem("Explorer");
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

    private void updateChatContextChip() {
        if (contextChipLabel == null) return;
        String path = getCurrentPath();
        if (path == null || path.trim().isEmpty()) {
            contextChipLabel.setText("workspace");
            if (chatContextLabel != null) chatContextLabel.setText("Nenhum arquivo aberto");
            if (ctxLangLabel != null) ctxLangLabel.setText("");
            contextChipLabel.setTooltip(new Tooltip("O prompt ser\u00e1 enviado com o contexto do workspace."));
        } else {
            String sel = getSelectedEditorText();
            contextChipLabel.setText(shortName(path));
            if (ctxLangLabel != null) ctxLangLabel.setText(langFromPath(path));
            if (sel != null && !sel.trim().isEmpty()) {
                int lines = 1; for (int i = 0; i < sel.length(); i++) if (sel.charAt(i) == '\n') lines++;
                if (chatContextLabel != null) chatContextLabel.setText("Arquivo em contexto \u00b7 sele\u00e7\u00e3o (" + lines + " linha" + (lines == 1 ? "" : "s") + ")");
                contextChipLabel.setTooltip(new Tooltip("Arquivo: " + path + "\nSele\u00e7\u00e3o ser\u00e1 enviada como contexto."));
            } else {
                if (chatContextLabel != null) chatContextLabel.setText("Arquivo em contexto");
                contextChipLabel.setTooltip(new Tooltip("Arquivo aberto: " + path));
            }
        }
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
        StringBuilder sb = new StringBuilder();
        sb.append(instruction == null ? "" : instruction.trim());
        if (selected != null && !selected.trim().isEmpty()) {
            sb.append("\n\n");
            if (path != null) sb.append("Arquivo: ").append(path).append("\n");
            sb.append("C?digo selecionado:\n```\n").append(selected).append("\n```");
        } else if (path != null && !path.trim().isEmpty()) {
            sb.append("\n\nArquivo em contexto: ").append(path);
            sb.append("\n(Se precisar, use o conte?do do arquivo aberto no contexto enviado pela IDE.)");
        } else {
            sb.append("\n\n(Nenhum arquivo aberto/selecionado no momento. Cole o c?digo aqui se quiser.)");
        }
        promptArea.setText(sb.toString());
        promptArea.requestFocus();
        promptArea.positionCaret(promptArea.getText().length());
        updateChatContextChip();
        status("Prompt preenchido pela a??o r?pida");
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
                Label icon = new Label(iconForEntry(item));
                icon.getStyleClass().add("tree-icon");
                icon.getStyleClass().removeAll("tree-icon-dir", "tree-icon-file");
                if (isDirectoryEntry(item)) {
                    icon.getStyleClass().add("tree-icon-dir");
                    if (!getStyleClass().contains("tree-dir")) getStyleClass().add("tree-dir");
                } else {
                    icon.getStyleClass().add("tree-icon-file");
                }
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
        MenuItem refresh = new MenuItem("Atualizar"); refresh.setOnAction(e -> refreshWorkspace());
        menu.getItems().addAll(open, rename, del, copyPath, new SeparatorMenuItem(), refresh);
        tree.setContextMenu(menu);
        return tree;
    }

    private String iconForEntry(ExplorerEntry item) {
        if (item == null) return "?";
        if (isDirectoryEntry(item)) return "DIR";
        String n = item.name == null ? "" : item.name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".java")) return "J";
        if (n.endsWith(".py")) return "PY";
        if (n.endsWith(".js")) return "JS";
        if (n.endsWith(".ts")) return "TS";
        if (n.endsWith(".tsx")) return "TX";
        if (n.endsWith(".jsx")) return "JX";
        if (n.endsWith(".html") || n.endsWith(".htm")) return "<>";
        if (n.endsWith(".css") || n.endsWith(".scss")) return "#";
        if (n.endsWith(".json")) return "{}";
        if (n.endsWith(".xml") || n.equals("pom.xml")) return "XML";
        if (n.endsWith(".yml") || n.endsWith(".yaml")) return "YML";
        if (n.endsWith(".md")) return "MD";
        if (n.endsWith(".sql")) return "SQL";
        if (n.endsWith(".sh") || n.endsWith(".bat") || n.endsWith(".ps1") || n.endsWith(".cmd")) return ">_";
        if (n.endsWith(".properties") || n.endsWith(".conf") || n.endsWith(".ini") || n.endsWith(".env")) return "CFG";
        if (n.endsWith(".txt") || n.endsWith(".log")) return "TXT";
        if (n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".gif") || n.endsWith(".svg") || n.endsWith(".webp")) return "IMG";
        if (n.endsWith(".jar")) return "JAR";
        if (n.endsWith(".csv")) return "CSV";
        return "FILE";
    }

    private boolean isDirectoryEntry(ExplorerEntry item) {
        if (item == null || item.type == null) return false;
        String t = item.type.trim().toLowerCase(Locale.ROOT);
        return "directory".equals(t) || "folder".equals(t) || "dir".equals(t);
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
                if (workspaceFooterLabel != null) workspaceFooterLabel.setText(root);
                if (breadcrumbLabel != null && ("Pronto para come?ar".equals(breadcrumbLabel.getText()) || breadcrumbLabel.getText() == null || breadcrumbLabel.getText().trim().isEmpty())) {
                    breadcrumbLabel.setText(root);
                }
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
            showError("Abrir pasta", "Informe um caminho de pasta v?lido.");
            return;
        }
        log("[workspace] solicitando abertura: " + requested);
        // feedback imediato na UI
        status("Abrindo pasta: " + requested);
        if (workspaceLabel != null) workspaceLabel.setText(requested);
        if (workspaceFooterLabel != null) workspaceFooterLabel.setText(requested);
        if (breadcrumbLabel != null) breadcrumbLabel.setText(requested);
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
            String root = extractJsonString(result, "root");
            if (root == null || root.isEmpty()) root = requested;
            currentWorkspaceRoot = root;
            if (workspaceLabel != null) workspaceLabel.setText(root);
            if (workspaceFooterLabel != null) workspaceFooterLabel.setText(root);
            if (breadcrumbLabel != null) breadcrumbLabel.setText(root);
            saveRecent(root);
            // reset terminal cwd to new workspace (best effort)
            terminalCwd = root;
            refreshWorkspace();
            status("Pasta aberta: " + root);
            log("[workspace] aberto: " + root);
        }, err -> {
            log("[erro abrir pasta] " + err.getMessage());
            status("Falha ao abrir pasta");
            showError("Erro ao abrir pasta", err.getMessage() + "\n\nVerifique se o backend est? rodando e se a pasta existe.");
        });
    }
    private void refreshWorkspace() {
        runAsync("Carregando workspace...", new Task<String>() {
            @Override protected String call() throws Exception { return httpGet(apiBase() + "/workspace", true); }
        }, result -> {
            List<WorkspaceItemDto> items = parseWorkspaceItems(result);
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
            explorer.setRoot(root);
            log("[workspace] " + items.size() + " itens carregados.");
            status(items.isEmpty() ? "Workspace aberto (vazio)" : "Workspace carregado (" + items.size() + " itens)");
            String wr = getCurrentWorkspaceRootCached();
            if (wr != null && !wr.isEmpty() && workspaceLabel != null) workspaceLabel.setText(wr);
            if (wr != null && !wr.isEmpty() && workspaceFooterLabel != null) workspaceFooterLabel.setText(wr);
            if (wr != null && !wr.isEmpty() && breadcrumbLabel != null) breadcrumbLabel.setText(wr);
        }, err -> {
            log("[erro workspace] " + err.getMessage());
            status("Falha ao carregar workspace");
            showError("Erro ao carregar workspace", err.getMessage() + "\n\nDica: confirme se o backend est? rodando e se a pasta existe.");
        });
    }

    private void openFileInEditor(final String path) {
        final String safePath = path == null ? "" : path.replace('\\', '/').trim();
        if (safePath.isEmpty()) return;
        log("[abrir] " + safePath);
        runAsync("Abrindo " + safePath + "...", new Task<String>() {
            @Override protected String call() throws Exception {
                return httpGet(apiBase() + "/workspace/file?path=" + urlEnc(safePath), true);
            }
        }, result -> {
            String content = extractJsonString(result, "content");
            if (content == null) content = "";
            openTab(safePath, content);
            status("Aberto: " + safePath);
            log("[aberto] " + safePath);
        }, err -> {
            log("[erro abrir] " + err.getMessage());
            showError("Erro ao abrir arquivo", safePath + "\n\n" + err.getMessage());
        });
    }

    private void openTab(String path, String content) {
        for (Tab tab : editorTabs.getTabs()) {
            if (path.equals(tab.getUserData())) {
                editorTabs.getSelectionModel().select(tab);
                EditorWidget w = findEditorWidget(tab);
                if (w != null) setEditorText(w, content == null ? "" : content);
                updateBreadcrumb(path);
                updateChatContextChip();
                updateCursorForWidget(w);
                return;
            }
        }
        EditorWidget widget = createEditorWidget(path, content == null ? "" : content);
        widget.webView.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.S && e.isControlDown()) { saveCurrentTab(); e.consume(); }
        });

        BorderPane wrap = new BorderPane(widget.webView);
        wrap.setPadding(Insets.EMPTY);
        wrap.setUserData(widget);

        Tab tab = new Tab(shortName(path), wrap);
        tab.setUserData(path);
        tab.setTooltip(new Tooltip(path));
        tab.setOnSelectionChanged(e -> {
            if (tab.isSelected()) {
                updateBreadcrumb(path);
                updateChatContextChip();
                updateCursorForWidget(findEditorWidget(tab));
            }
        });
        editorTabs.getTabs().add(tab);
        editorTabs.getSelectionModel().select(tab);
        updateBreadcrumb(path);
        updateChatContextChip();
        updateCursorForWidget(widget);
    }

    private void updateBreadcrumb(String path) {
        if (breadcrumbLabel == null) return;
        if (path == null || path.trim().isEmpty()) {
            breadcrumbLabel.setText("Pronto para come?ar");
        } else {
            breadcrumbLabel.setText(path.replace('\\', '/'));
        }
        updateChatContextChip();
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
        widget.lastText = text == null ? "" : text;
        widget.currentText = widget.lastText;
        if (widget.ready) {
            try { widget.engine.executeScript("window.__setText(" + jsString(widget.lastText) + ");"); }
            catch (Exception e) { log("[editor] falha ao atualizar texto: " + e.getMessage()); }
        }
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
        }, result -> { status("Salvo: " + path); log("[salvo] " + path); refreshWorkspace(); },
           err -> showError("Erro ao salvar", err.getMessage()));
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

    private void sendChat() {
        // Se j? h? uma requisi??o em andamento, o bot?o funciona como "Cancelar".
        if (chatTask != null && chatTask.isRunning()) {
            chatTask.cancel(true);
            chatTask = null;
            hideTyping();
            sendButton.setText("Enviar");
            sendButton.setDisable(promptArea.getText() == null || promptArea.getText().trim().isEmpty());
            status("Gera\u00e7\u00e3o cancelada");
            return;
        }
        final String prompt = promptArea.getText() == null ? "" : promptArea.getText().trim();
        if (prompt.isEmpty()) {
            status("Digite um prompt para enviar");
            promptArea.requestFocus();
            return;
        }
        final String model = modelBox.getValue() != null ? modelBox.getValue().trim() : DEFAULT_MODEL;
        final String currentPath = getCurrentPath();
        final String currentContent = getCurrentEditorText();
        final String selected = getSelectedEditorText();
        final String rootCached = currentWorkspaceRoot;
        // mant?m o tamanho do campo est?vel (n?o encolhe ap?s envio)
        addUserMessage(prompt);
        promptArea.clear();
        promptArea.setPrefRowCount(5);
        promptArea.setMinHeight(120);
        promptArea.setPrefHeight(130);
        Map<String, String> userMsg = new HashMap<String, String>();
        userMsg.put("role", "user");
        userMsg.put("content", prompt);
        conversation.add(userMsg);

        sendButton.setDisable(false);
        sendButton.setText("Cancelar");
        showTyping();
        status("Consultando Ollama (" + model + ")...");
        log("[chat] enviando para modelo " + model + " (com contexto do workspace)");
        updateChatContextChip();

        final String apiBaseNow = apiBase();
        final String apiKeyNow = apiKey();
        final String languageInstruction = chatLanguageInstruction();
        final Task<String> task = new Task<String>() {
            @Override protected String call() throws Exception {
                String context = buildWorkspaceContext(apiBaseNow, apiKeyNow, rootCached, currentPath, currentContent, selected);
                StringBuilder json = new StringBuilder();
                json.append("{");
                json.append("\"prompt\":").append(jsonQuote(prompt)).append(",");
                json.append("\"model\":").append(jsonQuote(model)).append(",");
                json.append("\"messages\":[");
                // system prompt + contexto do projeto + ultimas mensagens
                json.append("{\"role\":\"system\",\"content\":").append(jsonQuote(languageInstruction + SYSTEM_PROMPT)).append("}");
                if (context != null && !context.isEmpty()) {
                    json.append(",{\"role\":\"system\",\"content\":").append(jsonQuote(context)).append("}");
                }
                int start = Math.max(0, conversation.size() - 20);
                for (int i = start; i < conversation.size(); i++) {
                    Map<String, String> m = conversation.get(i);
                    json.append(",{\"role\":").append(jsonQuote(m.get("role")))
                        .append(",\"content\":").append(jsonQuote(m.get("content"))).append("}");
                }
                json.append("]}");
                return httpSend(apiBase() + "/chat", "POST", json.toString(), true);
            }
        };
        chatTask = task;
        runAsync("Chat...", task, result -> {
            chatTask = null;
            hideTyping();
            String response = extractJsonString(result, "response");
            if (response == null) response = result;
            List<String> commands = extractJsonStringArray(result, "commands");
            Map<String, String> assistantMsg = new HashMap<String, String>();
            assistantMsg.put("role", "assistant");
            assistantMsg.put("content", response);
            conversation.add(assistantMsg);
            addAssistantMessage(response, commands);
            if (!commands.isEmpty()) {
                appendTerminal("[sugest?es da IA]\n" + join(commands, "\n") + "\n");
            }
            sendButton.setText("Enviar ?");
            sendButton.setDisable(promptArea.getText() == null || promptArea.getText().trim().isEmpty());
            promptArea.setPrefRowCount(5);
            promptArea.setMinHeight(120);
            promptArea.setPrefHeight(130);
            status("Resposta recebida");
            log("[chat] resposta recebida (" + response.length() + " chars)");
            updateChatContextChip();
        }, err -> {
            chatTask = null;
            hideTyping();
            String msg = err.getMessage();
            addErrorMessage("N?o foi poss?vel obter resposta do assistente.\n\n" + msg +
                    "\n\nVerifique se o backend est? rodando, se o Ollama est? ativo e se o modelo selecionado est? instalado.");
            log("[erro chat] " + msg);
            sendButton.setText("Enviar ?");
            sendButton.setDisable(promptArea.getText() == null || promptArea.getText().trim().isEmpty());
            promptArea.setPrefRowCount(5);
            promptArea.setMinHeight(120);
            promptArea.setPrefHeight(130);
            status("Erro no chat");
        });
    }



    private String buildWorkspaceContext(String base, String key, String rootCached, String currentPath, String currentContent, String selected) {
        StringBuilder ctx = new StringBuilder();
        ctx.append("CONTEXTO DO PROJETO (IDE ide_llm)\n");
        String root = rootCached;
        try {
            String rootJson = httpGetRaw(base + "/workspace/root", true, key);
            String r = extractJsonString(rootJson, "root");
            if (r != null && !r.isEmpty()) root = r;
        } catch (Exception ignored) {}
        if (root != null && !root.isEmpty()) {
            ctx.append("Pasta do workspace: ").append(root).append("\n");
        } else {
            ctx.append("Pasta do workspace: (não informada)\n");
        }

        try {
            String listJson = httpGetRaw(base + "/workspace", true, key);
            List<WorkspaceItemDto> items = parseWorkspaceItems(listJson);
            ctx.append("Arquivos/pastas no workspace (").append(items.size()).append(" itens, limite 200):\n");
            int max = Math.min(items.size(), 200);
            for (int i = 0; i < max; i++) {
                WorkspaceItemDto it = items.get(i);
                ctx.append("- [").append(it.type).append("] ").append(it.path).append("\n");
            }
            if (items.size() > max) ctx.append("- ... (").append(items.size() - max).append(" itens omitidos)\n");
        } catch (Exception e) {
            ctx.append( "Não foi possível listar o workspace: ").append(e.getMessage()).append("\n");
        }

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
            if (sel.length() > 4000) sel = sel.substring(0, 4000) + "\n... [sele??o truncada]";
            ctx.append("\nTrecho selecionado pelo usu?rio no editor:\n```\n").append(sel).append("\n```\n");
        }

        ctx.append("\nUse este contexto para responder sobre o projeto real. Se precisar de outro arquivo, peça o nome exato do caminho.");
        return ctx.toString();
    }

    private void copyLastAssistantReply() {
        for (int i = conversation.size() - 1; i >= 0; i--) {
            Map<String, String> m = conversation.get(i);
            if ("assistant".equals(m.get("role"))) { copyToClipboard(m.get("content")); status("Resposta copiada"); return; }
        }
        showInfo("N?o h? resposta da IA para copiar.");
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
        showInfo("N?o h? pergunta anterior para reenviar.");
    }

    private void copyFirstCodeBlock(String markdown) {
        if (markdown == null) return;
        String md = markdown.replace("\r\n", "\n");
        int start = md.indexOf("```");
        if (start < 0) { showInfo("Nenhum bloco de c?digo encontrado na resposta."); return; }
        int lineEnd = md.indexOf('\n', start);
        if (lineEnd < 0) { showInfo("Nenhum bloco de c?digo encontrado na resposta."); return; }
        int end = md.indexOf("```", lineEnd + 1);
        if (end < 0) end = md.length();
        String code = md.substring(lineEnd + 1, end);
        if (code.endsWith("\n")) code = code.substring(0, code.length() - 1);
        copyToClipboard(code);
        status("C?digo copiado");
    }

    // --------------------- Terminal ---------------------

    private void runTerminalCommand() {
        final String cmd = terminalInput.getText();
        if (cmd == null) return;
        String trimmed = cmd.trim();
        if (trimmed.isEmpty()) {
            // send empty line to shell to get prompt back
            ensureTerminalShell();
            sendToTerminal("");
            terminalInput.clear();
            return;
        }
        terminalInput.clear();

        // local convenience
        String lower = trimmed.toLowerCase();
        if (lower.equals("cls") || lower.equals("clear-screen")) {
            terminalArea.clear();
            return;
        }

        ensureTerminalShell();
        sendToTerminal(cmd);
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

                terminalProcess = pb.start();
                terminalWriter = new java.io.BufferedWriter(new java.io.OutputStreamWriter(terminalProcess.getOutputStream(), StandardCharsets.UTF_8));
                terminalAlive = true;
                terminalCwd = dir.getAbsolutePath();

                final Process proc = terminalProcess;
                terminalReaderThread = new Thread(new Runnable() {
                    @Override public void run() {
                        try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                            char[] buf = new char[2048];
                            int n;
                            while ((n = reader.read(buf)) != -1) {
                                final String chunk = new String(buf, 0, n);
                                javafx.application.Platform.runLater(new Runnable() {
                                    @Override public void run() { appendTerminal(chunk); }
                                });
                            }
                        } catch (Exception ignored) {
                        } finally {
                            int code = -1;
                            try { code = proc.waitFor(); } catch (Exception ignored2) {}
                            final int exitCode = code;
                            synchronized (terminalLock) {
                                if (terminalProcess == proc) terminalAlive = false;
                            }
                            javafx.application.Platform.runLater(new Runnable() {
                                @Override public void run() {
                                    appendTerminal("\n[shell encerrado, exit " + exitCode + "]\n");
                                    status("Terminal encerrado");
                                }
                            });
                        }
                    }
                }, "ide-llm-terminal-reader");
                terminalReaderThread.setDaemon(true);
                terminalReaderThread.start();

                appendTerminal("[terminal real iniciado: " + String.join(" ", cmd) + "]\n");
                appendTerminal("[cwd] " + dir.getAbsolutePath() + "\n");
                status("Terminal pronto");

                // For PowerShell, set UTF-8 output to avoid garbled chars
                if (isWindows() && cmd.get(0).toLowerCase().contains("powershell")) {
                    sendToTerminalRaw("[Console]::OutputEncoding = [System.Text.Encoding]::UTF8; $OutputEncoding = [System.Text.Encoding]::UTF8");
                }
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
                appendTerminal("[shell n?o est? em execu??o. Clique em Reiniciar.]\n");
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

    private void interruptTerminal() {
        // Without ConPTY, true Ctrl+C is limited. Best-effort: destroy and restart or send Ctrl+C char.
        // Sending 0x03 works only in PTY; on piped process it may not interrupt. We destroy current process and restart.
        appendTerminal("\n[interrompendo processo do shell...]\n");
        stopTerminalShell(false);
        startTerminalShell();
    }

    // --------------------- Status/connection ---------------------

        private void checkStatus() {
        runAsync("Testando conex?o...", new Task<String>() {
            @Override protected String call() throws Exception { return httpGet(apiBase() + "/chat/status", true); }
        }, result -> {
            String raw = result == null ? "" : result.trim();
            String available = extractJsonString(raw, "available");
            String msg = extractJsonString(raw, "message");
            String lower = raw.toLowerCase();

            boolean ollamaOk = "true".equalsIgnoreCase(available)
                    || (msg != null && msg.toLowerCase().contains("running"))
                    || lower.contains("ollama is running");
            boolean ollamaDown = "false".equalsIgnoreCase(available)
                    || lower.contains("not available")
                    || lower.contains("n?o est?")
                    || lower.contains("not running");

            // Qualquer resposta HTTP 200 do endpoint j? confirma backend acess?vel.
            boolean backendOk = !raw.isEmpty();

            if (backendOk && ollamaOk) {
                ollamaLabel.setText("Conectado");
                ollamaLabel.getStyleClass().removeAll("conn-ok", "conn-off", "conn-err");
                ollamaLabel.getStyleClass().add("conn-ok");
                status("Backend e Ollama conectados");
            } else if (backendOk) {
                ollamaLabel.setText(ollamaDown ? "Backend ok ? Ollama off" : "Backend conectado");
                ollamaLabel.getStyleClass().removeAll("conn-ok", "conn-off", "conn-err");
                ollamaLabel.getStyleClass().add("conn-off");
                status(ollamaDown ? "Backend ok, Ollama indispon?vel" : "Backend conectado");
            } else {
                ollamaLabel.setText("Sem conex?o");
                ollamaLabel.getStyleClass().removeAll("conn-ok", "conn-off", "conn-err");
                ollamaLabel.getStyleClass().add("conn-err");
                status("Sem conex?o");
            }
            if (chatModelLabel != null) chatModelLabel.setText("Ollama local \u00b7 " + safeModelName());
            updateChatContextChip();
            log("[status] " + (msg != null ? msg : raw));
        }, err -> {
            // Fallback: tenta endpoint que responde JSON para confirmar backend
            runAsync("Testando conex?o...", new Task<String>() {
                @Override protected String call() throws Exception { return httpGet(apiBase() + "/workspace/root", true); }
            }, r2 -> {
                ollamaLabel.setText("Backend conectado");
                ollamaLabel.getStyleClass().removeAll("conn-ok", "conn-off", "conn-err");
                ollamaLabel.getStyleClass().add("conn-off");
                    status("Backend conectado (status do Ollama indispon?vel)");
                log("[status] fallback workspace/root ok");
            }, err2 -> {
                ollamaLabel.setText("Sem conex?o");
                ollamaLabel.getStyleClass().removeAll("conn-ok", "conn-off", "conn-err");
                ollamaLabel.getStyleClass().add("conn-err");
                    log("[erro status] " + err.getMessage());
                status("Erro de conex?o");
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
                if (chatModelLabel != null) chatModelLabel.setText("Ollama local \u00b7 " + safeModelName());
            } else {
                log("[modelos] nenhum modelo retornado (Ollama pode estar off).");
                if (chatModelLabel != null) chatModelLabel.setText("Ollama local \u00b7 " + safeModelName());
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

    private String httpSend(String urlStr, String method, String jsonBody, boolean auth) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(120000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        if (auth) conn.setRequestProperty("X-API-KEY", apiKey());
        byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
        OutputStream os = conn.getOutputStream();
        try { os.write(bytes); } finally { os.close(); }
        return readResponse(conn);
    }

    private String readResponse(HttpURLConnection conn) throws Exception {
        int code = conn.getResponseCode();
        InputStream is = null;
        try {
            is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            if (is == null) {
                if (code >= 200 && code < 300) return "";
                throw new IOException("HTTP " + code);
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096]; int n;
            while ((n = is.read(buf)) != -1) baos.write(buf, 0, n);
            String body = new String(baos.toByteArray(), StandardCharsets.UTF_8);
            if (code < 200 || code >= 300) {
                String msg = extractJsonString(body, "message");
                if (msg == null) msg = extractJsonString(body, "error");
                throw new IOException("HTTP " + code + (msg != null ? ": " + msg : (body.isEmpty() ? "" : ": " + trimForError(body))));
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

    private static List<String> extractJsonStringArray(String json, String key) {
        List<String> result = new ArrayList<String>();
        if (json == null) return result;
        Pattern p = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\\[(.*)\\]", Pattern.DOTALL);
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

    private static class WorkspaceItemDto { String path; String type; WorkspaceItemDto(String path, String type) { this.path = path; this.type = type; } }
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
        status(statusMsg);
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

        box.getChildren().addAll(icon, title, sub, suggestions);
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
            @Override public void run() { chatScroll.setVvalue(1.0); }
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
        TextFlow body = new TextFlow();
        body.getStyleClass().add("md-para");
        appendInlineLines(body, text == null ? "" : text);
        bubble.getChildren().add(body);

        HBox row = new HBox(bubble);
        row.setAlignment(Pos.CENTER_RIGHT);
        row.setMaxWidth(Double.MAX_VALUE);
        chatMessages.getChildren().add(row);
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

        Label avatar = new Label("\u2726");
        avatar.getStyleClass().add("msg-avatar");
        Label who = new Label("Assistente");
        who.getStyleClass().add("msg-author-assistant");
        HBox head = new HBox(8, avatar, who);
        head.setAlignment(Pos.CENTER_LEFT);

        final String copyText = markdown == null ? "" : markdown;

        bubble.getChildren().add(head);
        bubble.getChildren().add(renderMarkdown(markdown));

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
            Button copyResp = new Button("\u29C9 Copiar resposta");
            copyResp.getStyleClass().addAll("ghost-btn", "small-btn");
            copyResp.setOnAction(e -> { copyToClipboard(copyText); status("Resposta copiada"); });
            Button regen = new Button("\u21BB Regenerar");
            regen.getStyleClass().addAll("ghost-btn", "small-btn");
            regen.setTooltip(new Tooltip("Reenviar a \u00faltima pergunta"));
            regen.setOnAction(e -> resendLastUserPrompt());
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
        TextFlow body = new TextFlow();
        body.getStyleClass().add("md-para");
        appendInlineLines(body, text == null ? "" : text);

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

    private Node renderMarkdown(String markdown) {
        VBox box = new VBox(8);
        box.getStyleClass().add("md-root");
        String md = markdown == null ? "" : markdown.replace("\r\n", "\n").replace("\r", "\n");
        String[] lines = md.split("\n", -1);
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
                box.getChildren().add(buildCodeBlock(lang, code.toString()));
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
                appendInline(tf, quote.toString());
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
                Text t = new Text(heading);
                t.getStyleClass().add("md-h" + Math.min(level, 3));
                TextFlow tf = new TextFlow(t);
                tf.getStyleClass().add("md-para");
                box.getChildren().add(tf);
                i++;
                continue;
            }

            if (isBullet(trimmed)) {
                String content = trimmed.substring(2).trim();
                if (trimmed.charAt(0) >= '0' && trimmed.charAt(0) <= '9') {
                    int dot = trimmed.indexOf(". ");
                    content = trimmed.substring(dot + 2).trim();
                }
                Text bullet = new Text("\u2022  ");
                bullet.getStyleClass().add("md-bullet");
                TextFlow tf = new TextFlow(bullet);
                tf.getStyleClass().addAll("md-para", "md-list");
                appendInline(tf, content);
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
            appendInline(tf, para.toString());
            box.getChildren().add(tf);
        }
        return box;
    }

    private Node buildCodeBlock(String lang, String code) {
        VBox block = new VBox(0);
        block.getStyleClass().add("code-block");

        final String rawLang = (lang == null || lang.trim().isEmpty()) ? "" : lang.trim().toLowerCase(Locale.ROOT);
        String langText = rawLang.isEmpty() ? "CODE" : rawLang.toUpperCase(Locale.ROOT);
        Label langLabel = new Label(langText);
        langLabel.getStyleClass().add("code-lang");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        final Button wrapBtn = new Button("\u21C4");
        wrapBtn.getStyleClass().add("code-btn");
        wrapBtn.setTooltip(new Tooltip("Ativar/desativar quebra de linha"));
        final Button copy = new Button("\u29C9 Copiar c\u00f3digo");
        copy.getStyleClass().add("code-btn");
        copy.setTooltip(new Tooltip("Copiar apenas o conte\u00fado do bloco"));
        final Button run = new Button("\u25B6");
        run.getStyleClass().add("code-btn");
        run.setTooltip(new Tooltip("Enviar para o terminal"));

        HBox head = new HBox(8, langLabel, spacer, wrapBtn, copy, run);
        head.setAlignment(Pos.CENTER_LEFT);
        head.getStyleClass().add("code-head");

        final String codeText = code == null ? "" : code;
        String[] codeLines = codeText.replace("\r\n", "\n").replace("\r", "\n").split("\n", -1);

        final TextFlow flow = new TextFlow();
        flow.getStyleClass().add("code-flow");
        int lnWidth = Math.max(2, String.valueOf(codeLines.length).length());
        for (int i = 0; i < codeLines.length; i++) {
            Text num = new Text(String.format("%" + lnWidth + "d  ", i + 1));
            num.getStyleClass().add("code-ln");
            flow.getChildren().add(num);
            String line = codeLines[i].replace("\t", "    ");
            highlightLine(flow, rawLang, line);
            if (i < codeLines.length - 1) flow.getChildren().add(new Text("\n"));
        }

        final ScrollPane codeScroll = new ScrollPane(flow);
        codeScroll.getStyleClass().add("code-scroll");
        codeScroll.setFitToWidth(false);
        codeScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        codeScroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.AS_NEEDED);
        codeScroll.setMaxHeight(440);
        codeScroll.setMinWidth(0);
        codeScroll.setPrefViewportHeight(Math.max(40, Math.min(codeLines.length * 17.0 + 12, 440)));

        final boolean[] wrapped = { false };
        wrapBtn.setOnAction(e -> {
            wrapped[0] = !wrapped[0];
            if (wrapped[0]) {
                codeScroll.setFitToWidth(true);
                flow.prefWidthProperty().bind(codeScroll.widthProperty().subtract(24));
                if (!wrapBtn.getStyleClass().contains("code-btn-active")) wrapBtn.getStyleClass().add("code-btn-active");
            } else {
                flow.prefWidthProperty().unbind();
                flow.setPrefWidth(Region.USE_COMPUTED_SIZE);
                codeScroll.setFitToWidth(false);
                wrapBtn.getStyleClass().remove("code-btn-active");
            }
        });

        copy.setOnAction(e -> {
            copyToClipboard(codeText);
            status("C\u00f3digo copiado");
            copy.setText("\u2713 Copiado!");
            new Thread(() -> {
                try { Thread.sleep(1200); } catch (InterruptedException ignored) {}
                Platform.runLater(() -> copy.setText("\u29C9 Copiar c\u00f3digo"));
            }).start();
        });
        run.setOnAction(e -> runInTerminal(codeText));

        block.getChildren().addAll(head, codeScroll);
        return block;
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

    private void appendInlineLines(TextFlow flow, String text) {
        String[] lines = text.replace("\r\n", "\n").replace("\r", "\n").split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) flow.getChildren().add(new Text("\n"));
            appendInline(flow, lines[i]);
        }
    }

    private void appendInline(TextFlow flow, String text) {
        if (text == null || text.isEmpty()) return;
        int i = 0;
        int n = text.length();
        while (i < n) {
            char c = text.charAt(i);
            // inline code `...`
            if (c == '`') {
                int end = text.indexOf('`', i + 1);
                if (end > i) {
                    tok(flow, text.substring(i + 1, end), "md-code-inline");
                    i = end + 1;
                    continue;
                }
            }
            // bold **...**
            if (c == '*' && i + 1 < n && text.charAt(i + 1) == '*') {
                int end = text.indexOf("**", i + 2);
                if (end > i) {
                    tok(flow, text.substring(i + 2, end), "md-bold");
                    i = end + 2;
                    continue;
                }
            }
            // italic *...* or _..._
            if ((c == '*' || c == '_') && i + 1 < n && text.charAt(i + 1) != ' ' && text.charAt(i + 1) != c) {
                int end = text.indexOf(c, i + 1);
                if (end > i + 1 && (end + 1 >= n || text.charAt(end + 1) != c)) {
                    tok(flow, text.substring(i + 1, end), "md-italic");
                    i = end + 1;
                    continue;
                }
            }
            // link [text](url)
            if (c == '[') {
                int rb = text.indexOf("](", i);
                int rp = rb > 0 ? text.indexOf(')', rb + 2) : -1;
                if (rb > 0 && rp > rb) {
                    final String url = text.substring(rb + 2, rp);
                    Text link = new Text(text.substring(i + 1, rb));
                    link.getStyleClass().add("md-link");
                    if (url.startsWith("http")) link.setOnMouseClicked(ev -> openLink(url));
                    flow.getChildren().add(link);
                    i = rp + 1;
                    continue;
                }
            }
            int next = i + 1;
            while (next < n) {
                char ch = text.charAt(next);
                if (ch == '`' || ch == '[' || ch == '*' || ch == '_') break;
                next++;
            }
            tok(flow, text.substring(i, next), "md-text");
            i = next;
        }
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

    private void appendTerminal(String text) {
        if (text == null) return;
        terminalArea.appendText(stripAnsi(text));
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

    private void installShortcuts(Scene scene) {
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.S, KeyCombination.CONTROL_DOWN), this::saveCurrentTab);
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.N, KeyCombination.CONTROL_DOWN), this::createNewFile);
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.W, KeyCombination.CONTROL_DOWN), this::closeCurrentTab);
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.O, KeyCombination.CONTROL_DOWN, KeyCombination.SHIFT_DOWN), this::openFolderPicker);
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
        final EditorWidget widget = new EditorWidget(webView, engine, path);
        widget.lastText = content == null ? "" : content;
        widget.currentText = widget.lastText;

        engine.getLoadWorker().stateProperty().addListener((obs, o, n) -> {
            if (n == Worker.State.SUCCEEDED) {
                try {
                    JSObject win = (JSObject) engine.executeScript("window");
                    win.setMember("javaBridge", new EditorBridge(widget));
                    engine.executeScript("window.__setText(" + jsString(widget.lastText) + ");");
                    engine.executeScript("window.__setLang(" + jsString(editorLangForPath(path)) + ");");
                    widget.ready = true;
                    Platform.runLater(() -> updateCursorForWidget(widget));
                } catch (Exception e) {
                    log("[editor] falha init JS: " + e.getMessage());
                }
            }
        });
        engine.loadContent(buildEditorHtml(content == null ? "" : content, editorLangForPath(path)));
        return widget;
    }

    public static class EditorBridge {
        private final EditorWidget widget;
        public EditorBridge(EditorWidget widget) { this.widget = widget; }
        public void onTextChanged(String text, int line, int col) {
            widget.currentText = text == null ? "" : text;
            widget.caretLine = Math.max(1, line);
            widget.caretCol = Math.max(1, col);
        }
        public void onSelectionChanged(String text, int line, int col) {
            widget.selectedText = text == null ? "" : text;
            widget.caretLine = Math.max(1, line);
            widget.caretCol = Math.max(1, col);
        }
    }

    private static String jsString(String s) {
        if (s == null) s = "";
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': sb.append("\\\\"); break;
                case '"': sb.append("\\\""); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 32) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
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
        return "plain";
    }

    private String buildEditorHtml(String content, String lang) {
        String raw = content == null ? "" : content;
        String codeEsc = htmlEscape(raw);
        String taEsc = htmlEscape(raw);
        String langJs = jsString(editorLangForPath(lang == null ? "" : lang));
        // Editor robusto: textarea vis?vel (sempre mostra conte?do) + gutter.
        // O highlight ? aplicado no pr?prio conte?do via overlay; se falhar, o texto do textarea continua vis?vel.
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
                + ".tok-keyword{color:#f5c84c;font-weight:600;}"
                + ".tok-string{color:#9be28f;}"
                + ".tok-comment{color:#7f8a99;font-style:italic;}"
                + ".tok-number{color:#7dd3fc;}"
                + ".tok-type{color:#d8b4fe;}"
                + ".tok-annotation{color:#fda4af;}"
                + ".tok-fn{color:#93c5fd;}"
                + "</style></head><body>"
                + "<div class='wrap'>"
                + "<div id='gutter' class='gutter'>1</div>"
                + "<div id='editor' class='editor'>"
                + "<pre id='hl' aria-hidden='true'><code id='code'>" + codeEsc + "</code></pre>"
                + "<textarea id='ta' class='plain' spellcheck='false' wrap='off'>" + taEsc + "</textarea>"
                + "</div></div>"
                + "<script>(function(){"
                + "var ta=document.getElementById('ta');"
                + "var code=document.getElementById('code');"
                + "var gutter=document.getElementById('gutter');"
                + "var hl=document.getElementById('hl');"
                + "var lang=" + langJs + ";"
                + "function esc(s){return String(s==null?'':s).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');}"
                + "function nums(t){var n=String(t||'').split('\\n').length; if(n<1) n=1; var out=''; for(var i=1;i<=n;i++){out+=String(i)+(i<n?'\\n':'');} gutter.textContent=out;}"
                + "function syncScroll(){ gutter.scrollTop=ta.scrollTop; hl.scrollTop=ta.scrollTop; hl.scrollLeft=ta.scrollLeft; }"
                + "function kw(){"
                + " if(lang==='java') return 'abstract|assert|boolean|break|byte|case|catch|char|class|const|continue|default|do|double|else|enum|extends|final|finally|float|for|if|implements|import|instanceof|int|interface|long|native|new|package|private|protected|public|return|short|static|strictfp|super|switch|synchronized|this|throw|throws|transient|try|void|volatile|while|true|false|null|var|record|sealed|permits|yield';"
                + " if(lang==='python') return 'def|class|import|from|as|return|if|elif|else|for|while|try|except|finally|with|lambda|True|False|None|and|or|not|in|is|pass|break|continue|raise|yield|async|await|global|nonlocal';"
                + " if(lang==='sql') return 'select|from|where|join|left|right|inner|outer|on|group|by|order|insert|into|values|update|set|delete|create|table|alter|drop|and|or|not|null|as|distinct|limit|offset|having|union|all|primary|key|foreign|references|index|case|when|then|end|desc|asc';"
                + " if(lang==='json') return 'true|false|null';"
                + " if(lang==='xml' || lang==='markdown' || lang==='plain' || lang==='properties' || lang==='yaml') return 'true|false|null';"
                + " return 'function|const|let|var|return|if|else|for|while|do|switch|case|break|continue|try|catch|finally|throw|new|class|extends|import|from|export|default|async|await|true|false|null|undefined|this|super|typeof|instanceof|void|delete';"
                + "}"
                + "function highlight(t){"
                + " try{"
                + "  var s=esc(t||'');"
                + "  if(lang==='xml'){"
                + "    s=s.replace(/(&lt;\\/?)([A-Za-z0-9_:\\-]+)([^&]*?)(\\/?&gt;)/g,function(m,a,b,c,d){"
                + "      c=c.replace(/([A-Za-z_:\\-]+)(=)/g,'<span class=\"tok-fn\">$1</span>$2');"
                + "      c=c.replace(/(&quot;[^&]*?&quot;)/g,'<span class=\"tok-string\">$1</span>');"
                + "      return '<span class=\"tok-keyword\">'+a+b+'</span>'+c+'<span class=\"tok-keyword\">'+d+'</span>';"
                + "    });"
                + "    s=s.replace(/(&lt;!--[\\s\\S]*?--&gt;)/g,'<span class=\"tok-comment\">$1</span>');"
                + "    return s;"
                + "  }"
                + "  var ph=[]; function hold(x){ph.push(x); return '___PH'+(ph.length-1)+'___';}"
                + "  s=s.replace(/(\\/\\*[\\s\\S]*?\\*\\/)/g,function(m){return hold('<span class=\"tok-comment\">'+m+'</span>');});"
                + "  s=s.replace(/(\\/\\/[^\\n]*)/g,function(m){return hold('<span class=\"tok-comment\">'+m+'</span>');});"
                + "  if(lang==='python' || lang==='shell' || lang==='yaml' || lang==='properties'){"
                + "    s=s.replace(/(^|\\n)(#[^\\n]*)/g,function(m,a,b){return a+hold('<span class=\"tok-comment\">'+b+'</span>');});"
                + "  }"
                + "  s=s.replace(/(&quot;(?:\\\\.|[^&])*?&quot;|&#39;(?:\\\\.|[^&])*?&#39;)/g,function(m){return hold('<span class=\"tok-string\">'+m+'</span>');});"
                + "  if(lang==='java'){ s=s.replace(/(@[A-Za-z_][A-Za-z0-9_]*)/g,'<span class=\"tok-annotation\">$1</span>'); }"
                + "  var kws=kw();"
                + "  if(kws){ s=s.replace(new RegExp('\\\\b('+kws+')\\\\b','g'),'<span class=\"tok-keyword\">$1</span>'); }"
                + "  s=s.replace(/\\b([A-Z][A-Za-z0-9_]{1,})\\b/g,'<span class=\"tok-type\">$1</span>');"
                + "  s=s.replace(/\\b(\\d+(?:\\.\\d+)?)\\b/g,'<span class=\"tok-number\">$1</span>');"
                + "  s=s.replace(/\\b([a-zA-Z_][A-Za-z0-9_]*)(?=\\s*\\()/g,'<span class=\"tok-fn\">$1</span>');"
                + "  for(var i=0;i<ph.length;i++){ s=s.replace('___PH'+i+'___', ph[i]); }"
                + "  return s;"
                + " }catch(e){ return esc(t||''); }"
                + "}"
                + "function caretPos(){var v=ta.value||''; var p=ta.selectionStart||0; var before=v.substring(0,p); var lines=before.split('\\n'); return {line:lines.length,col:lines[lines.length-1].length+1}; }"
                + "function notify(){ try{ if(window.javaBridge){ var p=caretPos(); window.javaBridge.onTextChanged(ta.value||'', p.line, p.col); var sel=(ta.value||'').substring(ta.selectionStart||0, ta.selectionEnd||0); window.javaBridge.onSelectionChanged(sel, p.line, p.col); } }catch(e){} }"
                + "function render(){ try{ var t=ta.value||''; nums(t); code.innerHTML = highlight(t) + '\\n'; ta.className=''; syncScroll(); notify(); }catch(e){ try{ var t2=ta.value||''; nums(t2); code.textContent=t2; ta.className='plain'; syncScroll(); notify(); }catch(_e){} } }"
                + "window.__setText=function(t){ try{ ta.value = (t==null ? '' : String(t)); render(); ta.scrollTop=0; ta.scrollLeft=0; syncScroll(); }catch(e){ ta.value=(t==null?'':String(t)); ta.className='plain'; nums(ta.value); code.textContent=ta.value; } };"
                + "window.__getText=function(){ return ta.value||''; };"
                + "window.__getSelection=function(){ try{return (ta.value||'').substring(ta.selectionStart||0, ta.selectionEnd||0);}catch(e){return '';} };"
                + "window.__setLang=function(l){ lang=l||'plain'; render(); };"
                + "window.__insertText=function(t){ var s=ta.selectionStart||0; var e=ta.selectionEnd||0; var v=ta.value||''; var ins=(t==null?'':String(t)); ta.value=v.substring(0,s)+ins+v.substring(e); ta.selectionStart=ta.selectionEnd=s+ins.length; render(); };"
                + "ta.addEventListener('input', render);"
                + "ta.addEventListener('scroll', syncScroll);"
                + "ta.addEventListener('keyup', notify);"
                + "ta.addEventListener('click', notify);"
                + "ta.addEventListener('mouseup', notify);"
                + "ta.addEventListener('select', notify);"
                + "ta.addEventListener('keydown', function(e){ if(e.key==='Tab'){ e.preventDefault(); var s=ta.selectionStart||0; var en=ta.selectionEnd||0; var v=ta.value||''; ta.value=v.substring(0,s)+'    '+v.substring(en); ta.selectionStart=ta.selectionEnd=s+4; render(); } });"
                + "try{ render(); }catch(e){ ta.className='plain'; nums(ta.value||''); code.textContent=ta.value||''; }"
                + "})();</script></body></html>";
    }



    private void copyCurrentPath() { String p = getCurrentPath(); if (p != null) { copyToClipboard(p); status("Caminho copiado: " + p); } }

    private void showError(String title, String msg) {
        Alert a = new Alert(Alert.AlertType.ERROR, msg, ButtonType.OK); a.setHeaderText(title); a.showAndWait(); log("[erro] " + title + ": " + msg);
    }
    private void showInfo(String msg) { Alert a = new Alert(Alert.AlertType.INFORMATION, msg, ButtonType.OK); a.setHeaderText(null); a.showAndWait(); }

    private HBox buildStatusBar() {
        statusLabel = new Label("Pronto");
        statusLabel.getStyleClass().add("status-text");
        cursorLabel = new Label("Ln 1, Col 1");
        cursorLabel.getStyleClass().add("status-text");
        Label mode = new Label("NOCTURNE");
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
