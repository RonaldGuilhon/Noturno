# Noturno — Direção de melhorias (IDE polish)

## Intenção
Aproximar o Noturno (IDE desktop JavaFX + Spring Boot + Ollama local, Java 8) de uma IDE profissional, funcional, estilosa, moderna, simples e intuitiva, sem perder a identidade leve/local.

## Contexto (estado atual)
- Desktop JavaFX em desktop/src/main/java/com/noturno/desktop/NoturnoDesktop.java (UI principal: explorador, editor/abas, chat, terminal/saída, modais).
- Backend local /api (Spring Boot): workspace/arquivos, chat/stream Ollama (agente/ferramentas), docs externas, gerenciador de ambiente JDK/Maven/GlassFish, inteligência/analisador.
- Analisador de Projetos: gera .noturno/project-index.md + espelho fiel .noturno/files/**.md e explicações via chat nativo Ollama em .noturno/explanations/**.explicacao.md (assíncrono, com status).
- Build/testes passando (160 testes).

## Objetivos
- Tornar o fluxo diário de edição + IA confiável e fluido.
- Dar sensação de IDE (navegação, busca, diagnósticos, ações por projeto) com UI consistente.
- Manter simplicidade, desempenho e operação local.

## Não-objetivos (agora)
- Não virar IDE pesada/full LSP/debugger completo nesta etapa.
- Não depender de nuvem.
- Não reescrever a arquitetura inteira.

## Abordagens consideradas
1. **Polir editor + confiança da IA primeiro (escolhida).** Busca/navegação/diagnósticos + preview/diff/controle de contexto da IA. Maior impacto no uso diário, baixo risco, aproveita índice/inteligência já existentes.
2. **Capacidades de IDE primeiro (git/run/tasks/símbolos).** Útil, mas agrega complexidade antes de o fluxo base estar redondo.
3. **Reescrita visual/arquitetural grande.** Alto risco, pouco ganho imediato.

**Decisão (aprovada pelo usuário):** seguir com a abordagem 1 (blocos 1+2), depois 3 e 4.

## Escopo aprovado (fase 1)
### Bloco 1 — Editor/experiência
- Busca global no projeto (texto/regex, filtro por extensão/pasta) com resultados clicáveis rquivo:linha.
- Ir para arquivo/símbolo (Ctrl+P / Ctrl+Shift+O) usando índice existente.
- Painel de problemas/diagnósticos (build/execução/validação) clicável.
- Diff antes de aplicar alterações da IA + desfazer por alteração.
- Autosave opcional e indicador de “não salvo”.

### Bloco 2 — IA confiável e transparente
- Ações da IA revisáveis (preview de patch, aplicar/reverter, histórico por conversa).
- Contexto visível/controlável (arquivo/seleção/trechos enviados, toggles).
- Perfis de modelo/tarefa (rápido chat/explicar vs agente ferramentas) com fallback quando Ollama indisponível.
- Explicações do analisador: fila visível, cancelar/retentar por arquivo, link para .md.

## Fases seguintes (backlog)
- Bloco 3: Git básico integrado; Run/Tasks por projeto (Maven/Java) usando ambiente configurado; perfil do projeto no status bar.
- Bloco 4: design system leve (tokens/componentes), Command Palette, loading/skeleton/empty states/toasts, atalhos/foco acessíveis.
- Bloco 5: indexação/busca em background cancelável, streaming de logs sem travar UI, limites para arquivos grandes, telemetria local só diagnóstico.

## Restrições
- Java 8, Windows, stack atual (JavaFX + Spring Boot + Ollama).
- Não alterar env do sistema sem confirmação; preservar segurança de paths/workspace.
- Mudanças incrementais, testáveis, com build verde.

## Critérios de aceite (fase 1)
- Busca global retorna resultados navegáveis e abre no editor na linha.
- Ações da IA mostram diff e permitem aplicar/reverter com segurança.
- Contexto enviado à IA é visível e configurável.
- Analisador mostra fila/status e permite retentar/cancelar explicação.
- mvn -DskipTests clean install e testes passam.
