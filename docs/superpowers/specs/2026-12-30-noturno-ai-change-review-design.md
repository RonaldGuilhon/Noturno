# Noturno - Fase 1B: alterações da IA revisáveis e reversíveis

## Intenção
Tornar as alterações feitas pela IA no workspace seguras e transparentes: o usuário vê o que vai mudar, aplica conscientemente e consegue reverter quando suportado. Sem perder simplicidade/local.

## Por quê (este recorte)
A Fase 1A (busca/quick-open/diagnósticos/dirty) já foi entregue. O maior risco restante no uso diário é a IA alterar arquivos sem revisão clara e sem desfazer fácil. O backend já possui base de propostas (`ChangeProposalService`/`ChangeController`/`FileDiffService`/`ToolApprovalService`) com diff, approve/reject/rollback e checagem de hash; falta torná-la utilizável de ponta a ponta.

## Objetivos
- Revisar antes de aplicar: diff legível + operação/arquivo claro + Aprovar/Rejeitar.
- Controlar o modo: revisão ligada/desligada por configuração local (default seguro a definir na implementação, com UI/toggle visível).
- Reverter alterações aplicadas suportadas (WRITE/RENAME/MKDIR) a partir de histórico.
- Histórico visível de propostas (pendentes/aplicadas/rejeitadas/falhas/revertidas) com status.
- Após aplicar/reverter, refletir no editor/abas e informar no chat/atividade.

## Não-objetivos
- Não criar sistema paralelo de preview; reaproveitar `ChangeProposal*`.
- Não implementar rollback automático de DELETE (já bloqueado pelo backend por segurança; manter mensagem clara).
- Não implementar versionamento git completo nem "undo infinito" global.
- Não depender de nuvem.

## Abordagens consideradas
1. **Evoluir o sistema de propostas existente (escolhida).** Reusa diff/hash/rollback/transação já implementados; menor risco e menos duplicação.
2. **Preview só no chat (sem persistir proposta).** Simples na UI, mas perde histórico, rollback confiável e checagem de hash — descartada.
3. **Camada de versionamento própria (snapshots).** Mais poderosa, mas complexa demais para Java 8/escopo atual — descartada.

## Design (o que será construído)

### Backend (reuso/ajustes pequenos)
- Manter `POST /api/changes/propose`, `GET /api/changes/pending`, `GET /api/changes/{id}/diff`, `POST /approve`, `POST /reject`, `POST /rollback` (já existem).
- Adicionar listagem de histórico (ex.: `GET /api/changes` ou `/recent`) retornando resumo (sem conteúdo) ordenado por data, com status/operação/path.
- Expor/ler configuração de "exigir aprovação" de forma controlável em runtime local (propriedade existente `ide.llm.tools.require-approval`), com endpoint simples de get/set ou via config existente — decisão de implementação: preferir endpoint dedicado para a UI, persistindo em config local.
- Garantir que aprovar/rejeitar/reverter retornem resumo consistente para a UI.

### Desktop (JavaFX)
- **Modal de proposta** (já existe): manter fila; melhorar leitura do diff (fonte monoespaçada, cores suaves +/-, cabeçalho com operação/arquivo/destino; fallback texto atual). Botões Aprovar/Rejeitar mantidos.
- **Histórico de alterações**: novo painel/modal acessível pelo chat/atividade com lista de propostas (status, operação, arquivo, data, +/−). Ações: "Ver diff", "Reverter" (só quando `APPLIED` e operação suportada), "Rejeitar" (quando `PENDING`).
- **Toggle de revisão**: controle visível (Configurações ou barra do chat) para ligar/desligar exigência de aprovação; estado refletido claramente.
- **Integração editor/chat**: ao aprovar/reverter, recarregar aba(s) afetadas (já parcial), atualizar explorador quando RENOMEAR/CRIAR/EXCLUIR/MKDIR, e registrar mensagem curta no chat/atividade.

### Segurança/consistência
- Preservar checagem de hash (conflito => não aplica/reverte e informa).
- Paths sempre pelo `WorkspaceService`/validação existente.
- Sem alterar env do sistema; sem cloud.

## Critérios de aceite
- Com revisão ligada, ferramenta de escrita gera proposta pendente (nada grava antes de aprovar); diff e operação ficam visíveis.
- Aprovar aplica e atualiza arquivo/aba; Rejeitar não altera arquivo.
- Reverter (WRITE/RENAME/MKDIR aplicado) restaura estado anterior; conflito de hash mostra erro claro.
- Histórico lista propostas e permite ver diff/reverter.
- `mvn "-Dfile.encoding=UTF-8" test` e `mvn "-Dfile.encoding=UTF-8" -DskipTests clean install` passam.
