# ide_llm (IDE local com IA via Ollama)

IDE desktop estilo VS Code, especializada em desenvolvimento, com chat de IA integrado ao **Ollama** rodando localmente.

A arquitetura e: **Desktop JavaFX** -> **Backend Spring Boot** -> **Ollama** (local). O Ollama roda por tras; a IDE conversa com o backend, e o backend encaminha para o Ollama.

## Arquitetura

| Camada | Tecnologia | Responsabilidade |
|--------|-----------|------------------|
| **Desktop (IDE)** | JavaFX (Java 8+) | Interface estilo VS Code: explorador, editor com abas, terminal, chat IA |
| **Backend** | Java 8 + Spring Boot 2.7.18 | API REST, integracao com Ollama, workspace, execucao segura de comandos, historico |
| **IA** | Ollama (local) | Inferencia local (ex.: `qwen2.5-coder:7b`) |
| **Banco** | H2 (arquivo) | Historico de conversas |

## Recursos

- IDE desktop estilo VS Code (explorador, editor com abas, terminal/saida, barra de status).
- Chat IA integrado ao Ollama para desenvolvimento (explicar, corrigir, refatorar, gerar testes, documentar codigo).
- Acoes rapidas no chat usando o codigo selecionado no editor.
- Abrir pasta de projeto existente (seletor de pasta / caminho) e trocar o workspace ativo.
- Workspace via API: listar/abrir/criar/renomear/mover para lixeira/salvar arquivos.
- Terminal integrado (executa comandos permitidos pelo backend/whitelist).
- Seguranca: API Key (`X-API-KEY`), CORS restrito, whitelist de comandos, protecao contra path traversal.
- Persistencia de historico em H2.
- Empacotamento com Docker e build gerando `.jar` executavel.

## Estrutura

```text
ide_llm/
├── src/main/java/com/ide_llm/   # Backend Spring Boot
├── src/test/java/com/ide_llm/   # Testes (JUnit 5 + Mockito)
├── desktop/                     # Cliente desktop JavaFX (IDE)
│   ├── src/main/java/com/ide_llm/desktop/IdeLlmDesktop.java
│   ├── src/main/resources/style.css
│   └── run.ps1                  # Script para compilar/rodar o desktop
├── Dockerfile
├── docker-compose.yml
└── pom.xml
```

## Project Intelligence (an?lise do projeto)

A IDE inclui um m?dulo de **Project Intelligence**: varre o workspace, analisa
os arquivos (Java com JavaParser; outros linguagens por heur?stica) e gera um
?ndice estrutural em `<workspace>/.nocturne/index/project-index.json`.

A pasta `.nocturne` ? gerenciada pela IDE e fica fora do Explorer.

### Endpoints (protegidos pela API key)

| M?todo | Rota | Descri??o |
|---|---|---|
| `POST` | `/api/intelligence/scan` (corpo opcional `{"full":true}`) | Analisa o workspace (ou reaproveita por hash) |
| `GET` | `/api/intelligence/status` | Vis?o geral (arquivos, s?mbolos, linguagens) |
| `GET` | `/api/intelligence/search?q=...&limit=...` | Busca de s?mbolos (`file -> name`) |
| `GET` | `/api/intelligence/symbols?file=...` | S?mbolos de um arquivo |
| `GET` | `/api/intelligence/dependencies` | Imports, heran?a, implementa??es e chamadas |

### O que ? coletado
- **Java**: classes, interfaces, enums, m?todos, construtores, campos, imports, heran?a/implementa??o e chamadas de m?todo (com linha).
- **Outras linguagens** (Python, JS/TS, Go, Rust, Ruby, PHP, SQL, Markdown, C/C++/C#): detec??o heur?stica de s?mbolos (fun??es, classes, headings, tabelas, etc.).
- ?ndice persistido por arquivo com hash (SHA-256) para atualiza??o incremental.

## Como executar (recomendado)

### Pre-requisitos
- **Ollama** instalado e rodando: https://ollama.com/download
- **Java 8+** (para rodar o `.jar`/backend) e **JDK 8+ com JavaFX** (para a IDE desktop)
- (Opcional) **Docker Desktop** para subir o backend em container

### 1) Iniciar o Ollama (por tras)

Abra o app do Ollama (ou rode `ollama serve`) e baixe o modelo:

```powershell
ollama pull qwen2.5-coder:7b
```

Verifique:

```powershell
curl.exe http://localhost:11434/api/tags
```

### 2) Subir o backend (opcao A: arquivo .jar gerado)

Gere o artefato:

```powershell
cd c:\Users\rsimplicio\Documents\GitHub\ide_llm
mvn -DskipTests clean package
```

Isso gera `target/de-llm-java-2.0.0.jar`. Rode:

```powershell
java -jar target/de-llm-java-2.0.0.jar
```

Teste rapido:

```powershell
curl.exe http://localhost:8080/api/chat/status
curl.exe -H "X-API-KEY: change-me-in-production" http://localhost:8080/api/workspace
```

### 2b) Subir o backend (opcao B: Docker)

```powershell
docker compose up -d --build
docker logs -f ide_llm-backend
```

### 3) Abrir a IDE (cliente desktop JavaFX)

O `.jar` inclui a IDE desktop. Em um JDK com JavaFX (ex.: JDK 8), rodar o jar abre a janela e sobe o backend por tras:

```powershell
java -jar target\de-llm-java-2.0.0.jar
```

Modos uteis:

```powershell
java -jar target\de-llm-java-2.0.0.jar --server   # so backend (sem janela)
java -jar target\de-llm-java-2.0.0.jar --desktop   # forca abrir a IDE
```

Se o JavaFX nao estiver disponivel (JDK 11+), o jar sobe apenas o backend. Nesse caso, compile/rode o modulo desktop separado:

```powershell
powershell -ExecutionPolicy Bypass -File .\desktop\run.ps1
```

> A IDE desktop so e incluida no jar quando o build roda no **JDK 8** (perfil `bundle-desktop` do `pom.xml`). No **JDK 17** (Docker/CI) o build gera apenas o backend, pois o JavaFX nao vem embutido.

### 4) Usar a IDE

- Confira **API**: `http://localhost:8080/api`
- Confira **API Key**: `change-me-in-production` (ou o valor de `IDE_LLM_API_KEY`)
- Clique em **Conectar/Testar** (valida backend + Ollama e carrega modelos)
- Use:
  - **Abrir pasta**: selecione uma pasta de projeto existente (menu `Arquivo > Abrir pasta...`, atalho `Ctrl+Shift+O`, ou botao "Abrir pasta")
  - **Explorador**: abrir/criar/renomear/remover arquivos do workspace
  - **Editor**: editar e salvar (`Ctrl+S`)
  - **Chat IA (Ollama)**: perguntar, explicar codigo selecionado, corrigir, refatorar, gerar testes (`Ctrl+Enter` envia)
  - **Terminal**: executar comandos permitidos (whitelist)

> **Importante (workspace):** para abrir qualquer pasta existente do seu Windows, rode o backend localmente (`mvn spring-boot:run` ou `java -jar ...`). Quando o backend roda em Docker, ele so enxerga pastas dentro do container/volumes montados (padrao: `./data/workspace`). Se quiser usar Docker com uma pasta do host, monte-a como volume no `docker-compose.yml`.

## Execucao local do backend (sem Docker)

Requer **Java 8+** e **Maven 3.8+**, com o Ollama rodando.

```powershell
mvn clean package
java -jar target/de-llm-java-2.0.0.jar
```

Ou em desenvolvimento:

```powershell
mvn spring-boot:run
```

## Configuracao

Padroes em [application.properties](src/main/resources/application.properties):

```properties
server.port=8080
server.servlet.context-path=/api

ollama.url=http://localhost:11434
ollama.model=qwen2.5-coder:7b
ollama.timeout=120

workspace.root=${user.home}/ide_llm_workspace
workspace.trash=${user.home}/.ide_llm_trash

ide.llm.api.key=change-me-in-production
ide.llm.allowed.origins=http://localhost:5173,http://127.0.0.1:5173

spring.datasource.url=jdbc:h2:file:./data/ide_llm
```

No Docker, sobrescreva via `docker-compose.yml`/variaveis de ambiente:

| Variavel | Padrao no compose | Descricao |
|----------|-------------------|-----------|
| `OLLAMA_URL` | `http://host.docker.internal:11434` | Endereco do Ollama visto pelo container |
| `OLLAMA_MODEL` | `qwen2.5-coder:7b` | Modelo padrao |
| `IDE_LLM_API_KEY` | `change-me-in-production` | Valor do header `X-API-KEY` |
| `WORKSPACE_ROOT` | `/data/workspace` | Pasta do workspace |
| `WORKSPACE_TRASH` | `/data/trash` | Lixeira |
| `SPRING_DATASOURCE_URL` | `jdbc:h2:file:/data/ide_llm` | Banco H2 |

## API (principais rotas)

Todas as rotas tem prefixo `/api`.

| Metodo | Rota | Auth | Descricao |
|--------|------|------|-----------|
| GET | `/api/chat/status` | publica | Status do Ollama |
| GET | `/api/chat/models` | publica | Lista modelos |
| POST | `/api/chat` | `X-API-KEY` | Chat com o modelo (Ollama) |
| POST | `/api/chat/apply` | `X-API-KEY` | Aplica alteracoes de arquivos |
| GET | `/api/workspace` | `X-API-KEY` | Lista workspace |
| GET/POST | `/api/workspace/root` | `X-API-KEY` | Obter/trocar pasta raiz do workspace |
| GET/POST/DELETE | `/api/workspace/file` | `X-API-KEY` | Ler/gravar/remover arquivo |
| POST | `/api/workspace/remove` | `X-API-KEY` | Move para lixeira |
| POST | `/api/workspace/rename` | `X-API-KEY` | Renomeia |
| POST | `/api/workspace/apply` | `X-API-KEY` | Aplica lote de alteracoes |
| POST | `/api/exec` | `X-API-KEY` | Executa comando (whitelist) |
| GET/POST/DELETE | `/api/history/{id}` | `X-API-KEY` | Historico de conversas |

## Seguranca

- Autenticacao por header `X-API-KEY` (rotas publicas: `/api/chat/status`, `/api/chat/models`).
- CORS restrito a origens locais configuradas.
- Whitelist de comandos para `/api/exec` (comandos perigosos bloqueados).
- Validacao de path para evitar path traversal no workspace.
- Troque `ide.llm.api.key` antes de expor a aplicacao.

## Testes

```powershell
mvn test
```

## Observacoes

- O Ollama deve estar rodando localmente; o backend faz a ponte entre a IDE e o Ollama.
- O desktop e um cliente JavaFX leve (sem dependencias externas no modulo). Em JDKs sem JavaFX embutido, e necessario disponibilizar o JavaFX no runtime.
- O editor atual e funcional (texto/abas), sem LSP/syntax highlighting avancado.

---
Licenca: MIT
