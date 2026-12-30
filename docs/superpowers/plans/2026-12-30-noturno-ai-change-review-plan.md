# AI Change Review (Fase 1B) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Fazer as alterações da IA no workspace serem revisáveis (diff/aprovar/rejeitar), reversíveis quando suportado e visíveis em histórico, reaproveitando o sistema de propostas existente.

**Architecture:** Evoluir o stack atual (`ChangeProposalService`/`ChangeController`/`ToolApprovalService` no backend; modal de proposta no `NoturnoDesktop` JavaFX). Backend ganha listagem de histórico e config runtime de aprovação; desktop ganha diff legível, histórico com reverter e toggle de revisão. Sem novo subsistema paralelo.

**Tech Stack:** Java 8, Spring Boot 2.7.x (web/JPA/H2), JavaFX 8 (desktop), Maven, JUnit 4/Spring test existentes.

**Spec:** `docs/superpowers/specs/2026-12-30-noturno-ai-change-review-design.md`

## Global Constraints

- Java 8 (`1.8`) e stack atual (Spring Boot + JavaFX + Ollama local); sem dependência de nuvem.
- Não criar sistema paralelo de preview; reaproveitar `ChangeProposalService`/`ChangeController`/`FileDiffService`/`ToolApprovalService`.
- Preservar segurança de paths/workspace (`WorkspaceService`/validação existente) e checagem de hash no approve/rollback.
- Não alterar env do sistema/usuário.
- UI em PT-BR; manter estilo Noturno (`style.css` tokens/classes, padrão `modal-shell`/title bar).
- Build verde: `mvn "-Dfile.encoding=UTF-8" test` e `mvn "-Dfile.encoding=UTF-8" -DskipTests clean install`.

## Review Focus

- Aprovação ligada: write/replace/rename/delete/mkdir via agente NÃO grava no disco antes de aprovar (proposta PENDING criada) — usuário vê risco real.
- Conflito de hash (arquivo mudou após proposta / após aplicar): approve/rollback retorna erro claro (409) e não corrompe conteúdo.
- Rollback só para operações suportadas (WRITE/RENAME/MKDIR); DELETE continua bloqueado com mensagem clara.
- Após aprovar/reverter, a aba aberta do arquivo afetado recarrega conteúdo do disco (sem perder outras abas) e renome/exclusão atualiza explorador.
- Toggle de revisão reflete estado real do backend (não só UI local) e não quebra quando backend reinicia (default volta ao configurado).

---

### Task 1: Backend - histórico de propostas + config de aprovação

**Files:**
- Modify: `src/main/java/com/noturno/repository/ChangeProposalRepository.java`
- Modify: `src/main/java/com/noturno/service/ChangeProposalService.java`
- Modify: `src/main/java/com/noturno/ai/tools/ToolApprovalService.java`
- Modify: `src/main/java/com/noturno/controller/ChangeController.java`
- Test: `src/test/java/com/noturno/service/ChangeProposalServiceTest.java` (create)

**Interfaces:**
- Consumes: `ChangeProposal`, `ChangeProposalRepository`, `WorkspaceService`, `FileDiffService`, existing `/changes` endpoints.
- Produces: `ChangeProposalRepository.findTop50ByOrderByCreatedAtDesc()` (or equivalent) used by service; `ChangeProposalService.listRecent()` returning `List<ChangeProposal>` (most recent first, max 50); `ToolApprovalService.isRequireApproval()` / `setRequireApproval(boolean)`; endpoints `GET /api/changes` (list summaries), `GET /api/changes/config` -> `{"requireApproval":boolean}`, `POST /api/changes/config` body `{"requireApproval":boolean}` -> same.

- [ ] **Step 1: Write the failing test**

Create `src/test/java/com/noturno/service/ChangeProposalServiceTest.java`:
```java
package com.noturno.service;

import com.noturno.model.ChangeProposal;
import com.noturno.repository.ChangeProposalRepository;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.junit4.SpringRunner;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

@RunWith(SpringRunner.class)
@SpringBootTest
public class ChangeProposalServiceTest {

    @Autowired
    private ChangeProposalService service;

    @MockBean
    private ChangeProposalRepository repository;

    @MockBean
    private WorkspaceService workspaceService;

    @MockBean
    private FileDiffService diffService;

    @Test
    public void listRecentReturnsSummariesOrderedAndLimitedByRepo() {
        ChangeProposal p = new ChangeProposal();
        p.setProposalId("p1");
        p.setPath("src/A.java");
        p.setOperation("WRITE");
        p.setOldContent("old");
        p.setNewContent("new");
        p.setStatus("PENDING");
        p.setCreatedAt(LocalDateTime.of(2026, 12, 30, 10, 0));
        when(repository.findTop50ByOrderByCreatedAtDesc()).thenReturn(Arrays.asList(p));
        when(diffService.unifiedDiff("old", "new", "src/A.java"))
                .thenReturn(new FileDiffService.DiffResult("@@\n-old\n+new\n", 1, 1));

        List<Map<String, Object>> out = service.listRecentSummaries();
        assertEquals(1, out.size());
        assertEquals("p1", out.get(0).get("proposalId"));
        assertEquals("PENDING", out.get(0).get("status"));
        assertEquals("WRITE", out.get(0).get("operation"));
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `mvn "-Dfile.encoding=UTF-8" -Dtest=ChangeProposalServiceTest test`
Expected: FAIL (missing `listRecentSummaries` / repo method).

- [ ] **Step 3: Implement minimal backend support**

- In `ChangeProposalRepository.java` add:
  `List<ChangeProposal> findTop50ByOrderByCreatedAtDesc();`
- In `ChangeProposalService.java` add:
  ```java
  public List<ChangeProposal> listRecent() {
      return repository.findTop50ByOrderByCreatedAtDesc();
  }

  public List<Map<String, Object>> listRecentSummaries() {
      List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
      for (ChangeProposal p : listRecent()) out.add(summary(p));
      return out;
  }
  ```
- In `ToolApprovalService.java` add:
  ```java
  public boolean isRequireApproval() { return requireApproval; }
  public void setRequireApproval(boolean requireApproval) { this.requireApproval = requireApproval; }
  ```
- In `ChangeController.java` inject `ToolApprovalService` and add endpoints:
  ```java
  @GetMapping
  public ResponseEntity<List<Map<String, Object>>> recent() {
      return ResponseEntity.ok(service.listRecentSummaries());
  }

  @GetMapping("/config")
  public ResponseEntity<Map<String, Object>> config() {
      Map<String, Object> out = new LinkedHashMap<String, Object>();
      out.put("requireApproval", approvalService.isRequireApproval());
      return ResponseEntity.ok(out);
  }

  @PostMapping("/config")
  public ResponseEntity<Map<String, Object>> updateConfig(@RequestBody Map<String, Object> body) {
      boolean value = body != null && Boolean.TRUE.equals(body.get("requireApproval"));
      // allow string "true" too
      if (body != null && body.get("requireApproval") instanceof String) {
          value = Boolean.parseBoolean(String.valueOf(body.get("requireApproval")));
      }
      approvalService.setRequireApproval(value);
      return config();
  }
  ```
  (Add field/constructor arg `ToolApprovalService approvalService`.)

- [ ] **Step 4: Run test to verify it passes**

Run: `mvn "-Dfile.encoding=UTF-8" -Dtest=ChangeProposalServiceTest test`
Expected: PASS.

- [ ] **Step 5: Run full tests**

Run: `mvn "-Dfile.encoding=UTF-8" test`
Expected: BUILD SUCCESS.

- [ ] **Step 6: Commit**

```bash
git add src/main/java/com/noturno/repository/ChangeProposalRepository.java src/main/java/com/noturno/service/ChangeProposalService.java src/main/java/com/noturno/ai/tools/ToolApprovalService.java src/main/java/com/noturno/controller/ChangeController.java src/test/java/com/noturno/service/ChangeProposalServiceTest.java
git commit -m "feat: add change proposal history and approval config"
```

### Task 2: Desktop - modal de proposta com diff legível

**Files:**
- Modify: `desktop/src/main/java/com/noturno/desktop/NoturnoDesktop.java`
- Modify: `desktop/src/main/resources/style.css` (only if small style hook needed)

**Interfaces:**
- Consumes: existing `showProposalReview/openProposalDialog`, `/api/changes/{id}/diff` response fields (`operation,path,newPath,status,diff,additions,deletions`).
- Produces: modal shows operation/path header, monospaced diff area styled as code, Approve/Reject still functional; no behavior regression for queue.

- [ ] **Step 1: Implement modal polish**

In `NoturnoDesktop.java` inside `openProposalDialog(...)`:
- Keep title bar/buttons. Add an info block showing `Operação`, `Arquivo`, `Destino` (when present), and `+additions / -deletions` when operation is WRITE.
- Replace plain `chat-transcript` styling for diff with a code-like style class (e.g. `proposal-diff` / reuse `chat-transcript` but set font family Consolas/monospace and keep dark bg from CSS, not hardcoded inline `#121418` except if needed; prefer existing tokens). Set `diffArea.setStyle("-fx-font-family: 'Consolas'; -fx-font-size: 12px;");` minimally.
- When diff is empty and WRITE, show `(sem diferenças)`.

- [ ] **Step 2: Compile**

Run: `mvn "-Dfile.encoding=UTF-8" -DskipTests clean compile`
Expected: BUILD SUCCESS.

- [ ] **Step 3: Commit**

```bash
git add desktop/src/main/java/com/noturno/desktop/NoturnoDesktop.java desktop/src/main/resources/style.css
git commit -m "feat: improve AI proposal review dialog"
```

### Task 3: Desktop - histórico de alterações com ver diff / reverter

**Files:**
- Modify: `desktop/src/main/java/com/noturno/desktop/NoturnoDesktop.java`

**Interfaces:**
- Consumes: `GET /api/changes` (list), `GET /api/changes/{id}/diff`, `POST /api/changes/{id}/rollback`, `POST /api/changes/{id}/reject`.
- Produces: UI action to open "Alterações da IA" modal listing proposals; buttons per selected item: Ver diff, Reverter (enabled only for `APPLIED` and operation in WRITE/RENAME/MKDIR), Rejeitar (enabled only for PENDING/FAILED). After rollback, refresh workspace and reload affected tab(s).

- [ ] **Step 1: Add history modal**

In `NoturnoDesktop.java` add:
- `private void openChangeHistoryModal()` that fetches `/changes` on background thread (`runAsync`/`Task`), renders a `ListView<Map-like item>` (simple private static class `ChangeProposalItem`) showing status/op/path/date/+/-.
- Buttons: `Atualizar`, `Ver diff` (reuses diff fetch + opens read-only modal), `Reverter`, `Rejeitar`, `Fechar`.
- Reverter calls `POST /changes/{id}/rollback`; on success status "Alteração revertida", refreshWorkspace(true), reload affected path(s) (`path` and for rename also `newPath`), refresh list.
- Rejeitar calls reject endpoint (for pending).

- [ ] **Step 2: Expose entry point**

Add a button near chat actions (or in existing menu area) labeled `Alterações IA` / `Histórico IA` that calls `openChangeHistoryModal()`. Keep PT-BR and existing style class (`ghost-btn`/toolbar style consistent).

- [ ] **Step 3: Compile**

Run: `mvn "-Dfile.encoding=UTF-8" -DskipTests clean compile`
Expected: BUILD SUCCESS.

- [ ] **Step 4: Commit**

```bash
git add desktop/src/main/java/com/noturno/desktop/NoturnoDesktop.java
git commit -m "feat: add AI change history with rollback"
```

### Task 4: Desktop - toggle de exigência de aprovação

**Files:**
- Modify: `desktop/src/main/java/com/noturno/desktop/NoturnoDesktop.java`

**Interfaces:**
- Consumes: `GET /api/changes/config`, `POST /api/changes/config` body `{"requireApproval":true|false}`.
- Produces: visible toggle (CheckBox) "Exigir aprovação da IA" in settings/chat area; reflects backend state on load/open; changing it calls backend and shows status.

- [ ] **Step 1: Add toggle UI + wiring**

- Add a `CheckBox requireApprovalToggle` (label PT-BR: "Exigir aprovação da IA") in the AI chat panel (near existing chat action buttons/header), styled with existing classes.
- On app connect/startup (`connectBackendAndOllama()`/initial load path already used in desktop), fetch config (`GET /changes/config`) and set selected (default false on error).
- On toggle action, POST config; on success show status ("Revisão de alterações da IA: ligada/desligada"); on failure revert selection and show error.

- [ ] **Step 2: Compile**

Run: `mvn "-Dfile.encoding=UTF-8" -DskipTests clean compile`
Expected: BUILD SUCCESS.

- [ ] **Step 3: Commit**

```bash
git add desktop/src/main/java/com/noturno/desktop/NoturnoDesktop.java
git commit -m "feat: add toggle for AI change approval"
```

### Task 5: Verificação final

**Files:**
- No code changes expected (unless fix needed).

- [ ] **Step 1: Run tests**

Run: `mvn "-Dfile.encoding=UTF-8" test`
Expected: BUILD SUCCESS.

- [ ] **Step 2: Clean install**

Run: `mvn "-Dfile.encoding=UTF-8" -DskipTests clean install`
Expected: BUILD SUCCESS.

- [ ] **Step 3: Manual smoke (human)**

- Ligar "Exigir aprovação da IA"; pedir à IA uma edição pequena => modal de proposta aparece, nada grava antes de aprovar.
- Aprovar => arquivo/aba atualiza; Rejeitar => nada muda.
- Abrir "Alterações da IA" => ver histórico; Reverter uma WRITE aplicada => conteúdo volta.
- Conflito de hash: editar arquivo após proposta e tentar aprovar => erro claro.

- [ ] **Step 4: Commit (only if fixes were needed)**

```bash
git add -A
git commit -m "fix: address phase 1B verification issues"
```
