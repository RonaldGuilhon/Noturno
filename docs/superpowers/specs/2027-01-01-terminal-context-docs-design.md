# Terminal: contexto do projeto + docs (design curto)

## Pedido
No modal do Terminal, a IA deve ter acesso à documentação do Noturno (docs sincronizadas). O modal deve identificar o tipo/linguagem do projeto para montar contexto de comandos, e listar esses comandos em "Ações rápidas". (Pedido do usuário; opção 1 escolhida.)

## Objetivo / por quê
Tornar o terminal mais profissional e intuitivo: comandos relevantes ao projeto aparecem prontos, e a IA responde com base nas docs/stack do projeto (ex.: comandos Maven quando houver `pom.xml`).

## Escopo
- Inclui: detecção de stack do projeto, ações rápidas dinâmicas, contexto de docs na IA do terminal, indicador de contexto no modal.
- Não inclui: extrair comandos automaticamente do texto das docs (frágil), executar comando sem confirmação, tarefas por projeto persistidas (futuro).

## Abordagens consideradas
1. **Catálogo por stack + docs como contexto da IA (escolhida).** Ações rápidas curadas por stack detectada; IA recebe trechos das docs do Noturno via `/api/docs/search`. Confiável e simples.
2. **Só catálogo por stack.** Simples, mas ignora docs sincronizadas.
3. **Extrair comandos das docs.** Frágil/ruidoso; pode sugerir comandos errados.

## Design (o que será construído)

### 1) Detecção de contexto do projeto (automática)
- Ao abrir o modal/trocar workspace, inspecionar arquivos do workspace (lista já carregada / árvore) por marcadores:
  - `pom.xml` => Maven + Java
  - `build.gradle` / `build.gradle.kts` => Gradle (+ Java/Kotlin)
  - `package.json` => Node (npm)
  - `pyproject.toml` / `requirements.txt` => Python
  - `go.mod` => Go
  - `Cargo.toml` => Rust
  - `composer.json` => PHP
  - `*.csproj`/`*.sln` => .NET
  - sempre: Git (`.git`/comandos git)
- Produzir: `projectKinds` (labels), `tags` (maven/gradle/node/...), `language` principal.
- Atualiza automaticamente ao trocar workspace/projeto (hook no sync do workspace).

### 2) Ações rápidas dinâmicas
- Substituir lista fixa por lista gerada: base (git/dir/cls) + ações por stack detectada.
- Exemplos Maven: `mvn clean install -DskipTests`, `mvn test`, `mvn clean package`, `mvn dependency:tree`.
- Exemplos Node: `npm install`, `npm test`, `npm run build`, `npm run dev`.
- Exemplos Gradle: `gradlew build`, `gradlew test`.
- (Conjunto pequeno, seguro/curado; fácil de ampliar.)
- Combo "Ações rápidas" é repovoado quando o contexto muda; mantém seleção/permite digitar.

### 3) Acesso às docs do Noturno na IA do terminal
- Ao perguntar à IA do terminal, buscar contexto de docs no backend: `GET /api/docs/search?q=<pergunta>&lang=<lang>&ctx=<tags>&limit=3` (e fallback sem lang).
- Incluir os trechos retornados no prompt enviado ao `/api/chat` (bloco "DOCUMENTAÇÃO NOTURNO"), junto com SO/CWD/saída do terminal.
- Também mostrar no cabeçalho do chat lateral um indicador: `Contexto: Maven, Java · Docs: N fonte(s)` (contagem via `/api/docs/repos` ou resultado da busca; fallback simples = "docs consultadas").

### 4) UI (mudança pequena)
- No header do terminal: linha de contexto `Projeto detectado: ...` (labels).
- Ações rápidas viram dinâmicas (mesmo combo).
- Chat lateral ganha indicador de contexto/docs (texto pequeno).
- Sem mudança de fluxo de execução: comando só roda com Enter/Enviar.

## Componentes afetados
- `desktop/src/main/java/com/noturno/desktop/NoturnoDesktop.java` (detecção, ações rápidas, prompt da IA com docs, atualização no sync de workspace).
- Nenhuma mudança de backend obrigatória (usa `/api/docs/search` e `/api/docs/repos` existentes). Se necessário, só leitura.

## Riscos / decisões
- Docs podem estar vazias: ok, ações rápidas por stack continuam; IA responde sem trecho de doc.
- Detecção por marcadores pode errar em monorepo: usar todos os marcadores encontrados (lista), não só um.
- Não executar nada automaticamente.

## Critério de aceite
- Abrir projeto Maven (com `pom.xml`) mostra ações rápidas Maven automaticamente.
- Trocar de workspace atualiza as ações rápidas.
- Pergunta no chat do terminal inclui contexto de docs (quando houver docs sincronizadas relevantes) na resposta/prompt.
- Build/testes verdes (`mvn -Dfile.encoding=UTF-8 test`).
