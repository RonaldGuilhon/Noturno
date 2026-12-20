# Noturno

IDE desktop local com IA integrada, feita em **JavaFX** com backend **Spring Boot** e inferência via **Ollama** rodando na própria máquina.

O objetivo é ser um ambiente de desenvolvimento completo (explorador, editor, terminal, documentação do projeto) com um assistente que enxerga o projeto real, investiga arquivos relacionados, executa tarefas com ferramentas e propõe alterações revisáveis.

```
Desktop JavaFX  ──HTTP/SSE──▶  Backend Spring Boot  ──HTTP──▶  Ollama (local)
   IDE + chat                    API, agente, workspace            qwen2.5-coder:7b
                                 H2 (histórico, memória, tarefas)
```

## Arquitetura

| Camada | Tecnologia | Responsabilidade |
|--------|-----------|------------------|
| **Desktop (IDE)** | JavaFX (JDK 8) | Explorador, editor com abas, terminal, chat, Agent, Diff, histórico |
| **Backend** | Java 8 + Spring Boot 2.7.18 | API REST/SSE, agente de IA, workspace, ferramentas, histórico, memória |
| **IA** | Ollama (local) | Inferência local (ex.: `qwen2.5-coder:7b`) |
| **Banco** | H2 (arquivo `./data/noturno`) | Histórico de conversas, propostas de alteração, tarefas do Agent, memória |
| **Análise Java** | JavaParser 3.25.9 | Índice estrutural do projeto (Project Intelligence / NCI) |

## Recursos

### IDE desktop
- Explorador de workspace (favoritos, recentes, filtro, criar/renomear/remover para lixeira).
- Editor com abas, numeração de linhas, destaque leve, preview de Markdown e indicador de alteração.
- Terminal integrado (PowerShell no Windows) com comandos validados pelo backend.
- Barra de status, busca de símbolos, painéis de inteligência e base de conhecimento.

### Chat de IA
- Conversa com o modelo configurado, com **contexto do arquivo aberto, da seleção e do workspace**.
- **Investigação automática**: antes de responder, o backend localiza e lê arquivos relacionados (Managed Beans, DAOs, entidades) a partir do arquivo aberto e do índice do projeto.
- **Ferramentas (function calling)**: a IA pode listar/ler/buscar arquivos, abrir no editor, criar/editar arquivos e pastas, renomear e mover para a lixeira.
- **Streaming real** do Ollama (NDJSON) repassado por SSE, com cancelamento propagado até a geração.
- **Guardas de qualidade**: idioma sempre pt-BR, resposta ancorada em arquivos reais do projeto, inventário determinístico de métodos para perguntas do tipo "liste os métodos utilizados" e remoção de JSON de ferramenta vazado na resposta.
- Links clicáveis para arquivos e linhas, cards de código com copiar/visualizar/executar.

### Modo Agent
- Checkbox **Agent** no chat: o objetivo é enviado para `/api/agent/stream`.
- O agente gera um **plano curto**, executa o plano com ferramentas e relata o resultado.
- Tarefas persistidas em H2 (`/api/agent/tasks`), acompanhamento por SSE (`status`, `token`, `tool`, `done`, `error`) e cancelamento.

### Alterações com Diff e aprovação
- Escritas da IA podem ser convertidas em **propostas** em vez de gravar direto (`ide.llm.tools.require-approval=true`).
- Cada proposta tem **Diff unificado**, aprovação com verificação de hash SHA-256 do arquivo original, rejeição e **rollback**.
- Modal de revisão no desktop com botões Aprovar/Rejeitar e fila de propostas pendentes.

### Memória, modelos e métricas
- **Memória por projeto** (isolada por workspace): convenções, decisões, tecnologias e notas injetadas no contexto da IA.
- **Capacidades de modelos**: suporte estimado a ferramentas, janela de contexto e modelo recomendado por tarefa.
- **Métricas**: contadores de requisições do chat/Agent e rejeições.

### Project Intelligence
- Varre o workspace, analisa arquivos (Java com JavaParser; outras linguagens por heurística) e persiste o índice em `<workspace>/.noturno/index/project-index.json`.
- Índice incremental por hash SHA-256, busca de símbolos, dependências e chamadas.
- **Busca contextual**: dado o texto da pergunta + arquivo aberto, ranqueia os arquivos mais relevantes do índice e os inclui na investigação do chat.

### NCI (base de conhecimento)
- Geração de documentação navegável do projeto (arquivos, símbolos, referências, grafo de chamadas, tecnologias, cobertura) com explicações opcionais por IA.

## Estrutura

```text
noturno/
├── src/main/java/com/noturno/
│   ├── ai/                  # Motor de IA: cliente Ollama, contexto, ferramentas
│   ├── config/              # OllamaConfig, SecurityConfig, AppConfig
│   ├── controller/          # Chat, Agent, Changes, Memory, Models, Metrics, History, Workspace, Exec, Intelligence
│   ├── intelligence/        # Índice do projeto, busca contextual, insights
│   ├── model/               # Entidades e DTOs
│   ├── nci/                 # Base de conhecimento gerada do projeto
│   ├── repository/          # Spring Data JPA
│   ├── security/            # ApiKeyFilter
│   ├── service/             # Regras de negócio
│   └── util/                # PathValidator, HashUtils, FileSystemUtils
├── src/test/java/com/noturno/   # Testes (JUnit 5 + Mockito)
├── desktop/                     # Cliente desktop JavaFX
│   ├── src/main/java/com/noturno/desktop/NoturnoDesktop.java
│   ├── src/main/resources/style.css
│   └── run.ps1                  # Script para compilar/rodar o desktop
├── Dockerfile
├── docker-compose.yml
└── pom.xml
```

## Ferramentas disponíveis para a IA

Os nomes seguem o padrão do TRAE (em inglês); cada ferramenta também aceita aliases em português.

| Ferramenta | Aliases (pt) | Categoria | Aprovação* | O que faz |
|---|---|---|---|---|
| `list_dir` | `listar_arquivos`, `ls` | leitura | não | Lista arquivos/pastas do workspace |
| `view_file` | `ler_arquivo`, `cat` | leitura | não | Lê um arquivo do workspace |
| `grep_search` | `buscar_no_workspace`, `grep` | leitura | não | Busca termo e retorna `arquivo:linha:trecho` |
| `find_symbol` | `encontrar_simbolo` | leitura | não | Localiza um símbolo no projeto |
| `open_file` | `abrir_no_editor` | leitura/UI | não | Abre o arquivo no editor da IDE |
| `write_to_file` | `criar_arquivo`, `editar_arquivo`, `escrever_arquivo` | escrita | sim | Cria/sobrescreve arquivo (e pastas-pai) |
| `str_replace` | `substituir_trecho` | escrita | sim | Substitui um trecho exato |
| `create_dir` | `criar_pasta` | escrita | sim | Cria diretório |
| `rename_file` | `renomear_item` | escrita | sim | Renomeia arquivo ou pasta |
| `move_file` | `mover_arquivo` | escrita | sim | Move arquivo/pasta |
| `delete_file` | `mover_para_lixeira`, `excluir_arquivo` | escrita | sim | Remove de forma recuperável |
| `run_command` | `executar_comando` | execução | sim | Executa um comando de terminal permitido |
| `compile_maven` | `compilar_maven` | build | sim | Compila o projeto via Maven |
| `run_tests` | `rodar_testes` | build | sim | Executa os testes via Maven |
| `read_lints` | `read_build_errors` | build | não | Lê erros de compilação/diagnóstico |
| `git` | `git_status` | git | não | Consulta status/diff/log do repositório |
| `git_commit` | `commitar` | git | sim | Cria um commit |
| `index_project` | `indexar_projeto` | inteligência | não | Indexa o projeto para análise |
| `search_symbols` | `buscar_simbolos_projeto` | inteligência | não | Consulta símbolos do índice |
| `get_class_structure` | `estrutura_classe` | inteligência | não | Mostra a estrutura de uma classe |
| `get_method_details` | `detalhes_metodo` | inteligência | não | Detalha um método |
| `get_method_references` | `referencias_metodo` | inteligência | não | Lista usos de um método |
| `get_class_dependencies` | `dependencias_classe` | inteligência | não | Lista dependências de uma classe |
| `web_search` | `pesquisar_web` | web | não | Pesquisa na web |
| `web_fetch` | `buscar_url` | web | não | Busca e extrai o conteúdo de uma URL |
| `todo_write` | `escrever_todos` | agente | não | Registra a lista de tarefas do agente |
| `attempt_completion` | `concluir_tarefa` | agente | não | Declara a tarefa concluída e entrega o resultado final |

\* Com `ide.llm.tools.require-approval=true`, ferramentas de escrita viram propostas pendentes de aprovação. Sem isso, executam direto (comportamento padrão atual).

## API (principais rotas)

Todas as rotas têm prefixo `/api` e exigem `X-API-KEY`, exceto as públicas indicadas.

| Método | Rota | Auth | Descrição |
|--------|------|------|-----------|
| GET | `/chat/status` | pública | Status do Ollama |
| GET | `/chat/models` | pública | Lista modelos |
| POST | `/chat` | chave | Resposta completa do chat |
| POST | `/chat/stream` | chave | Chat em SSE (`token`, `tool`, `done`, `error`) |
| POST | `/chat/apply` | chave | Aplica alterações de arquivos em lote |
| POST | `/agent/stream` | chave | Modo Agent em SSE (`status`, `token`, `tool`, `done`, `error`) |
| GET | `/agent/tasks` | chave | Lista tarefas do Agent |
| GET | `/agent/tasks/{taskId}` | chave | Detalhe de uma tarefa |
| POST | `/agent/tasks/{taskId}/cancel` | chave | Cancela uma tarefa |
| GET | `/changes/pending` | chave | Propostas de alteração pendentes |
| GET | `/changes/{id}/diff` | chave | Diff unificado da proposta |
| POST | `/changes/{id}/approve` | chave | Aprova e aplica (valida hash) |
| POST | `/changes/{id}/reject` | chave | Rejeita |
| POST | `/changes/{id}/rollback` | chave | Reverte proposta aplicada |
| GET/POST | `/memory` | chave | Lista/adiciona memória do projeto |
| DELETE | `/memory/{id}` | chave | Remove memória |
| GET | `/models` | chave | Modelos com capacidades estimadas |
| GET | `/models/recommended?task=` | chave | Modelo recomendado por tarefa |
| GET | `/metrics` | chave | Contadores de execução |
| GET | `/workspace` | chave | Lista workspace |
| GET/POST | `/workspace/root` | chave | Obtém/troca a pasta raiz |
| GET/POST/DELETE | `/workspace/file` | chave | Lê/grava/remove arquivo |
| POST | `/workspace/remove` | chave | Move para lixeira |
| POST | `/workspace/rename` | chave | Renomeia |
| POST | `/workspace/apply` | chave | Aplica lote de alterações |
| POST | `/exec` | chave | Executa comando (whitelist) |
| GET | `/exec/allowed-commands` | chave | Comandos permitidos |
| POST | `/intelligence/scan` | chave | Analisa o workspace |
| GET | `/intelligence/status` | chave | Visão geral do índice |
| GET | `/intelligence/search` | chave | Busca símbolos |
| GET | `/intelligence/symbols?file=` | chave | Símbolos de um arquivo |
| GET | `/intelligence/dependencies` | chave | Imports, herança e chamadas |
| POST | `/intelligence/insight` | chave | Análise de um trecho |
| POST | `/intelligence/ask` | chave | Pergunta sobre o projeto |
| GET | `/history` | chave | Lista conversas |
| GET | `/history/search?q=` | chave | Pesquisa conversas |
| GET/POST/DELETE | `/history/{id}` | chave | Ler/salvar/excluir conversa |
| POST | `/history/{id}/rename` | chave | Renomeia conversa |
| GET | `/history/{id}/export?format=md\|json` | chave | Exporta conversa |
| POST | `/nci/scan` | chave | Varre o projeto para a base NCI |
| GET | `/nci/status` | chave | Status da base NCI |
| GET | `/nci/docs/tree` | chave | Árvore de documentação |
| GET | `/nci/docs/content?path=` | chave | Conteúdo de um documento |
| POST | `/nci/docs/generate` | chave | Gera a documentação |

## Como executar

### Pré-requisitos
- **Ollama** instalado e rodando: https://ollama.com/download
- **JDK 8** (com JavaFX embutido) e **Maven 3.8+**
- (Opcional) **Docker Desktop** para subir o backend em container

### 1) Iniciar o Ollama

```powershell
ollama pull qwen2.5-coder:7b
curl.exe http://localhost:11434/api/tags
```

### 2) Gerar o executável

```powershell
mvn -DskipTests clean package
```

Isso gera `target/noturno-2.0.0.jar` (no JDK 8, o jar inclui o desktop).

### 3) Rodar

```powershell
java -jar target\noturno-2.0.0.jar            # IDE + backend
java -jar target\noturno-2.0.0.jar --server   # só backend
java -jar target\noturno-2.0.0.jar --desktop  # força abrir a IDE
```

Se o JavaFX não estiver disponível (JDK 11+), o jar sobe apenas o backend. Nesse caso rode o desktop separado:

```powershell
powershell -ExecutionPolicy Bypass -File .\desktop\run.ps1
```

### 3b) Alternativa com Docker

```powershell
docker compose up -d --build
docker logs -f noturno-backend
```

> Com Docker, o backend só enxerga pastas dentro do container/volumes montados. Para usar uma pasta do host como workspace, rode o backend localmente ou ajuste o volume no `docker-compose.yml`.

### 4) Usar a IDE
- Confira **API**: `http://localhost:8080/api`
- Confira **API Key**: `change-me-in-production` (ou `NOTURNO_API_KEY`)
- Clique em **Conectar/Testar**
- Abra uma pasta de projeto (`Ctrl+Shift+O`), edite, converse com a IA, use o terminal e o modo Agent.

## Configuração

Padrões em [application.properties](src/main/resources/application.properties):

```properties
server.port=8080
server.servlet.context-path=/api

ollama.url=http://localhost:11434
ollama.model=qwen2.5-coder:7b
ollama.timeout=120

workspace.root=${user.home}/noturno_workspace
workspace.trash=${user.home}/.noturno_trash

ide.llm.api.key=change-me-in-production
ide.llm.allowed.origins=http://localhost:5173,http://127.0.0.1:5173

spring.datasource.url=jdbc:h2:file:./data/noturno
```

Configurações opcionais (via propriedade ou variável de ambiente):

| Propriedade | Padrão | Descrição |
|---|---|---|
| `ide.llm.tools.require-approval` | `false` | Escritas da IA viram propostas com Diff para aprovação |
| `ide.llm.model.chat` | modelo padrão | Modelo para conversa |
| `ide.llm.model.code` | modelo padrão | Modelo para tarefas de código |
| `ide.llm.model.plan` | modelo padrão | Modelo para planejamento/Agent |

No Docker, sobrescreva via `docker-compose.yml`/variáveis: `OLLAMA_URL`, `OLLAMA_MODEL`, `NOTURNO_API_KEY`, `WORKSPACE_ROOT`, `WORKSPACE_TRASH`, `SPRING_DATASOURCE_URL`.

## Segurança

- Autenticação por `X-API-KEY`; rotas públicas apenas `/api/chat/status` e `/api/chat/models` (comparação exata).
- Comparação da API key em tempo constante.
- CORS restrito às origens configuradas.
- `PathValidator`: bloqueia path traversal e escape por symlink (inclusive em diretórios-pai).
- Whitelist de comandos no terminal (bloqueia encadeamento, redirecionamento, expansão e caracteres de controle).
- Mensagens internas de erro não são expostas ao cliente.
- A IA só pode escrever dentro do workspace; remoções vão para a lixeira.
- Contexto do cliente limitado em quantidade/tamanho; papéis `system`/`tool` não são aceitos do cliente.
- Troque `ide.llm.api.key` antes de expor a aplicação.

## Testes

```powershell
mvn test
```

Build do desktop (no JDK 8):

```powershell
mvn -DskipTests -Pbundle-desktop compile
```

## Observações e limitações

- O Ollama deve estar rodando localmente; o backend faz a ponte entre a IDE e ele.
- No streaming, as guardas de qualidade rodam sobre o texto final consolidado (os tokens provisórios já foram exibidos).
- O uso de ferramentas depende de o modelo instalado suportar function calling; há fallback determinístico de investigação.
- A investigação automática lê no máximo 8 arquivos e ~60 mil caracteres por requisição.
- A aprovação por Diff cobre escrita de conteúdo de arquivos; renomear/excluir ainda executam direto (reversíveis pela lixeira).
- O editor é funcional (texto/abas), sem LSP completo.

---

Licença: MIT
