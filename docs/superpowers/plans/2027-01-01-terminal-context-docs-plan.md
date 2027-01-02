# Terminal Contexto + Docs do Noturno Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Fazer o terminal detectar o tipo/linguagem do projeto, mostrar ações rápidas contextuais e usar a documentação do Noturno como contexto nas respostas da IA do terminal.

**Architecture:** Mudança focada no cliente desktop (`NoturnoDesktop.java`): detectar marcadores do workspace (pom/gradle/package etc.), derivar tags/ações rápidas curadas e repovoar o combo ao abrir/trocar projeto; ao perguntar à IA, consultar `/api/docs/search` e incluir trechos no prompt. Sem mudanças de backend.

**Tech Stack:** Java 8, JavaFX (desktop), Spring Boot backend existente (`/api/docs/search`, `/api/docs/repos`), Maven.

**Spec:** `docs/superpowers/specs/2027-01-01-terminal-context-docs-design.md`

## Global Constraints

- Java 8 / JavaFX (sem APIs > 8).
- Não executar comandos automaticamente; IA só sugere (confirmação com Enter).
- Ações rápidas devem ser curadas/seguras (sem comandos destrutivos).
- Atualizar contexto automaticamente ao abrir/trocar workspace.
- Usar docs do Noturno já existentes (`/api/docs/*`), sem quebrar endpoints.
- Build deve passar: `$env:JAVA_HOME='C:\Program Files\Java\jdk1.8.0_201'; & 'C:\Program Files\Maven\apache-maven-3.9.5\bin\mvn.cmd' "-Dfile.encoding=UTF-8" test` e `-DskipTests clean install`.

## Review Focus

- Projeto com `pom.xml` deve mostrar ações Maven e tag `maven/java` (não lista genérica vazia).
- Monorepo/misto (ex.: `pom.xml` + `package.json`) deve combinar ações (sem duplicar descontrolado).
- Sem docs sincronizadas ou busca vazia: IA e ações rápidas continuam funcionando (fallback).
- Troca de workspace atualiza contexto/ações (sem ficar preso ao projeto anterior).
- Prompt da IA inclui contexto de docs quando houver resultado, mas não vaza/duplica lixo e respeita limite de tamanho.

---

### Task 1: Detectar contexto do projeto e ações rápidas dinâmicas

**Files:**
- Modify: `desktop/src/main/java/com/noturno/desktop/NoturnoDesktop.java`

**Interfaces:**
- Consumes: `lastWorkspaceItems` (List<WorkspaceItemDto>), `getCurrentWorkspaceRootCached()`, `refreshWorkspace()` callback, `syncTerminalToWorkspace()`.
- Produces: campos/estado `terminalQuickCombo` (ComboBox<String>), `terminalContextLabel` (Label), `terminalContextTags` (List<String>), `terminalContextLang` (String); métodos `refreshTerminalProjectContext()`, `detectTerminalContext(List<WorkspaceItemDto>)`, `buildTerminalQuickActions(Set<String> kinds)`.

- [ ] **Step 1: Adicionar campos de contexto do terminal**
  No bloco de campos do terminal, adicionar:
  ```java
  private ComboBox<String> terminalQuickCombo;
  private Label terminalContextLabel;
  private final java.util.List<String> terminalContextTags = new ArrayList<String>();
  private String terminalContextLang = "";
  ```

- [ ] **Step 2: Tornar o combo de ações rápidas um campo e mostrar label de contexto**
  Em `buildBottomDock()`:
  - trocar `ComboBox<String> quick = ...` por `terminalQuickCombo = new ComboBox<String>();` e usar `terminalQuickCombo` no restante.
  - adicionar `terminalContextLabel = new Label("Projeto: detectando..."); terminalContextLabel.getStyleClass().add("muted");`
  - inserir o label no `bottomBar` (acima da toolbar) ou no header do terminal (discreto). Ex.: `VBox bottomBar = new VBox(6, terminalContextLabel, termToolbar, termRow, hint);`

- [ ] **Step 3: Implementar detecção e construção de ações**
  Adicionar métodos (estáticos/helpers privados):
  ```java
  private static class TerminalContext {
      final java.util.List<String> labels = new ArrayList<String>();
      final java.util.LinkedHashSet<String> tags = new java.util.LinkedHashSet<String>();
      final java.util.LinkedHashSet<String> actions = new java.util.LinkedHashSet<String>();
      String lang = "";
  }
  ```
  - `private TerminalContext detectTerminalContext(List<WorkspaceItemDto> items, String rootPath)`:
    - varre `items` (e considera root) e detecta marcadores por nome/base:
      - `pom.xml` -> labels += `Maven, Java`, tags += `maven,java`, lang `java`, actions Maven.
      - `build.gradle`/`build.gradle.kts` -> `Gradle`, tags `gradle,java`, actions Gradle.
      - `package.json` -> `Node.js`, tags `node,javascript`, lang `javascript`, actions npm.
      - `pyproject.toml`/`requirements.txt` -> `Python`, tags `python`.
      - `go.mod` -> `Go`, tags `go`.
      - `Cargo.toml` -> `Rust`, tags `rust`.
      - `composer.json` -> `PHP`, tags `php`.
      - `.csproj`/`.sln` -> `.NET`, tags `dotnet,csharp`.
    - sempre adiciona ações base: `git status`, `git log --oneline -10`, `dir`, `cls`.
    - dedup por LinkedHashSet.
  - `private void refreshTerminalProjectContext()` (roda na FX thread): lê `lastWorkspaceItems` e `getCurrentWorkspaceRootCached()`, calcula contexto, atualiza `terminalContextTags/lang`, atualiza `terminalContextLabel` (`Projeto: Maven, Java` ou `Projeto: (não detectado)`), repovoa `terminalQuickCombo` (preservando seleção se ainda existir).

  Ações curadas sugeridas:
  - Maven: `mvn -DskipTests clean install`, `mvn test`, `mvn clean package`, `mvn dependency:tree`, `mvn spring-boot:run`
  - Gradle: `gradlew test`, `gradlew build`, `gradlew clean build`
  - Node: `npm install`, `npm test`, `npm run build`, `npm run dev`
  - Python: `python --version`, `pip install -r requirements.txt`, `pytest`
  - Go: `go test ./...`, `go build ./...`
  - Rust: `cargo test`, `cargo build`
  - .NET: `dotnet test`, `dotnet build`

- [ ] **Step 4: Conectar refresh automático**
  - Em `refreshWorkspace(...)` no callback de sucesso, após `lastWorkspaceItems = items;` / montagem da árvore, chamar `refreshTerminalProjectContext();` (já na FX thread).
  - Em `syncTerminalToWorkspace()`, quando mudar root, chamar `refreshTerminalProjectContext();` (seguro se combo ainda nulo).

- [ ] **Step 5: Compilar**
  Run: `$env:JAVA_HOME='C:\Program Files\Java\jdk1.8.0_201'; & 'C:\Program Files\Maven\apache-maven-3.9.5\bin\mvn.cmd' "-Dfile.encoding=UTF-8" -DskipTests clean compile`
  Expected: BUILD SUCCESS.

- [ ] **Step 6: Commit**
  ```bash
  git add desktop/src/main/java/com/noturno/desktop/NoturnoDesktop.java
  git commit -m "feat(terminal): detectar stack e acoes rapidas dinamicas"
  ```

### Task 2: IA do terminal com contexto da documentação do Noturno

**Files:**
- Modify: `desktop/src/main/java/com/noturno/desktop/NoturnoDesktop.java`

**Interfaces:**
- Consumes: `/api/docs/search?q=&lang=&ctx=&limit=3` (existente), `terminalContextTags`, `terminalContextLang`, `urlEnc(...)`, `httpGet(...)`.
- Produces: método `fetchTerminalDocsContext(String question)` retornando String (bloco ou vazio); `runTerminalAiQuestion(...)` inclui bloco no prompt.

- [ ] **Step 1: Implementar busca de contexto de docs**
  Adicionar:
  ```java
  private String fetchTerminalDocsContext(String question) {
      try {
          String q = question == null ? "" : question.trim();
          if (q.isEmpty()) q = "comandos build test run";
          String lang = terminalContextLang == null ? "" : terminalContextLang;
          String ctx = String.join(",", terminalContextTags);
          String url = apiBase() + "/docs/search?q=" + urlEnc(q) + "&lang=" + urlEnc(lang) + "&ctx=" + urlEnc(ctx) + "&limit=3";
          String json = httpGet(url, true);
          List<String> chunks = parseDocChunksForTerminal(json); // extrai text/file/heading, limita tamanho
          if (chunks.isEmpty()) return "";
          StringBuilder sb = new StringBuilder();
          sb.append("DOCUMENTACAO NOTURNO (referencia):\n");
          int budget = 1800;
          for (String c : chunks) {
              if (c == null) continue;
              String t = c.length() > 700 ? c.substring(0, 700) + "..." : c;
              if (budget - t.length() < 0) break;
              budget -= t.length();
              sb.append("- ").append(t).append("\n");
          }
          return sb.toString();
      } catch (Exception ignored) {
          return "";
      }
  }
  ```
  - `parseDocChunksForTerminal(String json)`: extrair campos `text` (e opcionalmente `heading`/`file`) dos objetos em `chunks` com parsing simples/regex já no padrão do arquivo (sem novas deps). Limitar a 3 itens.

- [ ] **Step 2: Incluir contexto de docs no prompt do terminal**
  Em `runTerminalAiQuestion(...)`:
  - obter `final String docs = fetchTerminalDocsContext(q);`
  - montar prompt incluindo:
    - `- Projeto detectado: <labels/tags>`
    - `- Acoes rapidas: <top N ações atuais>`
    - bloco `docs` quando não vazio
  - manter instrução "Nao execute nada automaticamente... responda em PT-BR".

- [ ] **Step 3: Indicador discreto no chat lateral**
  - Ao montar `termAiPanel`, guardar label `terminalDocsLabel` (muted) ex.: "Contexto: (detectando) · Docs: sob demanda".
  - Em `refreshTerminalProjectContext()` atualizar para `Contexto: <labels> · Docs Noturno: consultadas na pergunta`.
  - (Opcional simples) em `fetchTerminalDocsContext` retornar também contagem; se vazio manter mensagem honesta.

- [ ] **Step 4: Compilar e testar**
  Run: `$env:JAVA_HOME='C:\Program Files\Java\jdk1.8.0_201'; & 'C:\Program Files\Maven\apache-maven-3.9.5\bin\mvn.cmd' "-Dfile.encoding=UTF-8" -DskipTests clean compile`
  Expected: BUILD SUCCESS.
  Run: `$env:JAVA_HOME='C:\Program Files\Java\jdk1.8.0_201'; & 'C:\Program Files\Maven\apache-maven-3.9.5\bin\mvn.cmd' "-Dfile.encoding=UTF-8" test`
  Expected: BUILD SUCCESS (167+ testes).

- [ ] **Step 5: Commit**
  ```bash
  git add desktop/src/main/java/com/noturno/desktop/NoturnoDesktop.java
  git commit -m "feat(terminal): usar docs do Noturno no contexto da IA"
  ```

### Task 3: Verificação final / smoke manual

**Files:**
- Modify: none (validação)

- [ ] **Step 1: Build install**
  Run: `$env:JAVA_HOME='C:\Program Files\Java\jdk1.8.0_201'; & 'C:\Program Files\Maven\apache-maven-3.9.5\bin\mvn.cmd' "-Dfile.encoding=UTF-8" -DskipTests clean install`
  Expected: BUILD SUCCESS.

- [ ] **Step 2: Smoke manual (GUI)**
  - Abrir projeto com `pom.xml` => ações rápidas mostram Maven.
  - Trocar workspace => ações rápidas mudam.
  - Perguntar "como rodar testes do maven?" no chat lateral => resposta coerente; se houver doc Maven sincronizada, usa contexto.
  - `? comando ...` no terminal envia para chat lateral.

- [ ] **Step 3: Reportar resultado**
  Informar arquivos mudados, testes, e limites (docs dependem de estarem sincronizadas no Noturno).
