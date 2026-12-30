# Noturno Editor Navigation & Diagnostics (Phase 1A) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (- [ ]) syntax for tracking.

**Goal:** Add project-wide search, quick-open navigation, a diagnostics/problems panel, and an unsaved-file indicator so Noturno feels like a real IDE.

**Architecture:** Add small backend endpoints/services for workspace search and file index (reusing WorkspaceService/ProjectScanner rules) and expose them via a controller; build JavaFX UI panels/actions in NoturnoDesktop wired to existing httpGet/httpSend helpers and editor open/jump behavior. Keep changes incremental and Java-8 compatible.

**Tech Stack:** Java 8, Spring Boot 2.7.x, JUnit 5, Mockito, JavaFX 8 (desktop), Maven.

**Spec:** docs/superpowers/specs/2026-12-30-noturno-ide-polish-design.md

## Global Constraints

- Java 8 only (1.8 target) and current stack (Spring Boot + JavaFX + Ollama local); no cloud dependency.
- Do not alter system/user env without explicit confirmation; preserve workspace path safety (PathValidator/workspace root checks).
- Build must stay green: mvn "-Dfile.encoding=UTF-8" -DskipTests clean install and mvn "-Dfile.encoding=UTF-8" test.
- UI text in PT-BR; keep Noturno visual style (style.css tokens/classes, modal-shell pattern).
- Changes must not break existing chat/agent/workspace/env/docs flows.

## Review Focus

- Search returns paths outside workspace or follows ignored/binary files -> must only return safe, textual, in-workspace results.
- Regex search with invalid pattern -> must return a clear 400/error message, not a 500.
- Large workspace search blocks UI/server too long -> must run with limits (max results/size) and show progress/limit notice.
- Opening a search result jumps to wrong line (off-by-one / stale tab) -> must open file and scroll to the exact requested line.
- Unsaved indicator desync (shows clean when dirty or vice-versa) -> must update on edit, save, and tab switch.

---

## File Structure

- Create: src/main/java/com/noturno/service/WorkspaceSearchService.java — workspace text/filename search with limits and workspace-safe path handling.
- Create: src/main/java/com/noturno/controller/WorkspaceSearchController.java — /workspace/search and /workspace/files endpoints.
- Create: src/test/java/com/noturno/service/WorkspaceSearchServiceTest.java — search behavior (match, limit, regex invalid, workspace bounds).
- Modify: src/main/java/com/noturno/service/WorkspaceService.java — reuse/extend file listing helper for quick-open (no behavior change to existing API).
- Modify: desktop/src/main/java/com/noturno/desktop/NoturnoDesktop.java — search UI, quick-open dialog, diagnostics panel, unsaved indicator, open-at-line wiring.
- Modify: desktop/src/main/resources/style.css — styles for search/results/diagnostics/unsaved badge.

### Task 1: Workspace search backend (safe, limited)

**Files:**
- Create: src/main/java/com/noturno/service/WorkspaceSearchService.java
- Create: src/main/java/com/noturno/controller/WorkspaceSearchController.java
- Test: src/test/java/com/noturno/service/WorkspaceSearchServiceTest.java

**Interfaces:**
- Consumes: WorkspaceService.getWorkspaceRoot() / existing workspace root; ignores same dirs as workspace scanning (.git, 	arget, build dirs) and skips binary/oversized files.
- Produces: WorkspaceSearchService.search(query, regex, includeGlob, maxResults) returning List<Map<String,Object>> items {path,line,column,preview}; GET /api/workspace/search?q=&regex=&glob=&max= returning {results:[...],truncated:boolean}.

- [ ] **Step 1: Write the failing test**

`java
@Test
void searchFindsLineAndRespectsLimit() throws Exception {
    Files.write(temp.resolve("A.java"), "class A { void x(){} }".getBytes(StandardCharsets.UTF_8));
    WorkspaceService ws = mock(WorkspaceService.class);
    when(ws.getWorkspaceRoot()).thenReturn(temp);
    WorkspaceSearchService svc = new WorkspaceSearchService(ws);
    List<Map<String, Object>> r = svc.search("void x", false, null, 10);
    assertEquals(1, r.size());
    assertEquals("A.java", r.get(0).get("path"));
    assertEquals(1, ((Number) r.get(0).get("line")).intValue());
}
`

- [ ] **Step 2: Run test to verify it fails**

Run: mvn "-Dfile.encoding=UTF-8" -Dtest=WorkspaceSearchServiceTest test
Expected: FAIL (class/method missing).

- [ ] **Step 3: Implement minimal search service/controller**

Implement WorkspaceSearchService scanning text files under workspace root only (!path.startsWith(root) rejected), skipping ignored dirs/binary/large files, returning first maxResults matches with line/column/preview; throw IllegalArgumentException for invalid regex. Add WorkspaceSearchController with GET /workspace/search mapping params to service and returning {results,truncated}.

- [ ] **Step 4: Run test to verify it passes**

Run: mvn "-Dfile.encoding=UTF-8" -Dtest=WorkspaceSearchServiceTest test
Expected: PASS.

- [ ] **Step 5: Commit**

`ash
git add src/main/java/com/noturno/service/WorkspaceSearchService.java src/main/java/com/noturno/controller/WorkspaceSearchController.java src/test/java/com/noturno/service/WorkspaceSearchServiceTest.java
git commit -m "feat: add workspace search endpoint"
`

### Task 2: Quick-open file list backend

**Files:**
- Modify: src/main/java/com/noturno/service/WorkspaceService.java
- Modify: src/main/java/com/noturno/controller/WorkspaceSearchController.java (or WorkspaceController)
- Test: src/test/java/com/noturno/service/WorkspaceSearchServiceTest.java

**Interfaces:**
- Consumes: existing workspace listing rules.
- Produces: GET /api/workspace/files?q=&max= returning {files:[{path,name}]} filtered by name/path contains query.

- [ ] **Step 1: Write the failing test**

`java
@Test
void listFilesFiltersByQuery() throws Exception {
    Files.write(temp.resolve("Main.java"), "x".getBytes(StandardCharsets.UTF_8));
    Files.write(temp.resolve("Readme.md"), "x".getBytes(StandardCharsets.UTF_8));
    WorkspaceService ws = mock(WorkspaceService.class);
    when(ws.getWorkspaceRoot()).thenReturn(temp);
    WorkspaceSearchService svc = new WorkspaceSearchService(ws);
    List<Map<String, Object>> files = svc.listFiles("main", 50);
    assertEquals(1, files.size());
    assertEquals("Main.java", files.get(0).get("path"));
}
`

- [ ] **Step 2: Run test to verify it fails**

Run: mvn "-Dfile.encoding=UTF-8" -Dtest=WorkspaceSearchServiceTest test
Expected: FAIL.

- [ ] **Step 3: Implement listFiles(query,max) and endpoint**

Add listFiles in WorkspaceSearchService (walk workspace root, skip ignored dirs, return files matching query, limit). Add GET /workspace/files endpoint returning {files:...}.

- [ ] **Step 4: Run test to verify it passes**

Run: mvn "-Dfile.encoding=UTF-8" -Dtest=WorkspaceSearchServiceTest test
Expected: PASS.

- [ ] **Step 5: Commit**

`ash
git add src/main/java/com/noturno/service/WorkspaceSearchService.java src/main/java/com/noturno/controller/WorkspaceSearchController.java src/test/java/com/noturno/service/WorkspaceSearchServiceTest.java
git commit -m "feat: add quick-open file listing"
`

### Task 3: Search panel + open result at line (desktop)

**Files:**
- Modify: desktop/src/main/java/com/noturno/desktop/NoturnoDesktop.java
- Modify: desktop/src/main/resources/style.css

**Interfaces:**
- Consumes: GET /api/workspace/search and existing openFileInEditor(path) / editor tab structures.
- Produces: a Search view/panel (query, regex toggle, results list) that opens selected result and jumps to line.

- [ ] **Step 1: Add failing/guard manual check note and small unit-safe refactor point**

Identify openFileInEditor and editor WebView (EditorWidget); add a method signature openFileAtLine(String path, int line) (no behavior yet) referenced by TODO comment removed in Step 3.

- [ ] **Step 2: Run build to verify baseline**

Run: mvn "-Dfile.encoding=UTF-8" -DskipTests clean compile
Expected: PASS.

- [ ] **Step 3: Implement search UI and line jump**

Add search field + results list (path:line + preview). On click call openFileInEditor(path) then openFileAtLine to scroll/highlight via WebEngine JS (scrollToLine/CodeMirror or current editor API used in file). Show “sem resultados”/erro states.

- [ ] **Step 4: Run build to verify it passes**

Run: mvn "-Dfile.encoding=UTF-8" -DskipTests clean compile
Expected: PASS.

- [ ] **Step 5: Commit**

`ash
git add desktop/src/main/java/com/noturno/desktop/NoturnoDesktop.java desktop/src/main/resources/style.css
git commit -m "feat: add project search panel"
`

### Task 4: Quick-open (Ctrl+P) (desktop)

**Files:**
- Modify: desktop/src/main/java/com/noturno/desktop/NoturnoDesktop.java
- Modify: desktop/src/main/resources/style.css

**Interfaces:**
- Consumes: GET /api/workspace/files endpoint.
- Produces: modal/overlay quick-open with filter input and keyboard navigation; Enter opens file.

- [ ] **Step 1: Implement quick-open UI and keybinding**

Add action/button + Ctrl+P handler opening a small modal listing files, filtering as user types (server query or local filter of loaded list) and opening selected with openFileInEditor.

- [ ] **Step 2: Build and smoke**

Run: mvn "-Dfile.encoding=UTF-8" -DskipTests clean compile
Expected: PASS.

- [ ] **Step 3: Commit**

`ash
git add desktop/src/main/java/com/noturno/desktop/NoturnoDesktop.java desktop/src/main/resources/style.css
git commit -m "feat: add quick open file dialog"
`

### Task 5: Unsaved indicator + diagnostics panel

**Files:**
- Modify: desktop/src/main/java/com/noturno/desktop/NoturnoDesktop.java
- Modify: desktop/src/main/resources/style.css

**Interfaces:**
- Consumes: existing editor dirty tracking / save flow / command output events.
- Produces: visible unsaved dot/label per tab and a diagnostics panel listing recent build/run errors (click opens file/line when parseable).

- [ ] **Step 1: Implement unsaved indicator**

Hook editor change/save/tab switch to set a clear dirty marker (dot or suffix in tab label, not * on open-without-edit) consistent with current UX rules.

- [ ] **Step 2: Implement diagnostics panel**

Add a panel/section that collects stderr/build failures from command execution results and renders clickable items.

- [ ] **Step 3: Build and tests**

Run: mvn "-Dfile.encoding=UTF-8" test
Expected: PASS (160+ tests).

- [ ] **Step 4: Commit**

`ash
git add desktop/src/main/java/com/noturno/desktop/NoturnoDesktop.java desktop/src/main/resources/style.css
git commit -m "feat: add diagnostics panel and unsaved indicator"
`

### Task 6: Full validation

**Files:**
- Modify: none (unless fixes required)

- [ ] **Step 1: Run full tests**

Run: mvn "-Dfile.encoding=UTF-8" test
Expected: PASS.

- [ ] **Step 2: Build install**

Run: mvn "-Dfile.encoding=UTF-8" -DskipTests clean install
Expected: BUILD SUCCESS.

- [ ] **Step 3: Manual smoke checklist (report results)**

Run app and verify: search finds text and opens at line; Ctrl+P opens file; unsaved indicator toggles on edit/save; diagnostics show failed command output.
