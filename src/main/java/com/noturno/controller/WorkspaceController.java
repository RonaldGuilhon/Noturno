package com.noturno.controller;

import com.noturno.model.FileRequest;
import com.noturno.model.RenameRequest;
import com.noturno.model.WorkspaceItem;
import com.noturno.service.WorkspaceService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/workspace")
public class WorkspaceController {

    private final WorkspaceService workspaceService;

    public WorkspaceController(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    @GetMapping
    public ResponseEntity<List<WorkspaceItem>> list() {
        return ResponseEntity.ok(workspaceService.listWorkspace());
    }

    @GetMapping("/root")
    public ResponseEntity<Map<String, String>> getRoot() {
        Map<String, String> result = new HashMap<>();
        result.put("root", workspaceService.getWorkspaceRoot().toString());
        return ResponseEntity.ok(result);
    }

    @PostMapping("/root")
    public ResponseEntity<Map<String, String>> setRoot(@RequestBody Map<String, String> body) {
        String path = body != null ? body.get("path") : null;
        workspaceService.setWorkspaceRoot(path);
        Map<String, String> result = new HashMap<>();
        result.put("status", "ok");
        result.put("root", workspaceService.getWorkspaceRoot().toString());
        return ResponseEntity.ok(result);
    }

    @GetMapping("/file")
    public ResponseEntity<Map<String, String>> readFile(@RequestParam String path) {
        String content = workspaceService.readFile(path);
        Map<String, String> result = new HashMap<>();
        result.put("path", path);
        result.put("content", content);
        return ResponseEntity.ok(result);
    }

    @PostMapping("/file")
    public ResponseEntity<Map<String, String>> writeFile(@RequestBody FileRequest request) {
        workspaceService.writeFile(request);
        Map<String, String> result = new HashMap<>();
        result.put("status", "ok");
        result.put("path", request.getPath());
        return ResponseEntity.ok(result);
    }

    @DeleteMapping("/file")
    public ResponseEntity<Map<String, String>> deleteFile(@RequestBody FileRequest request) {
        workspaceService.deleteFile(request.getPath());
        Map<String, String> result2 = new HashMap<>();
        result2.put("status", "ok");
        result2.put("path", request.getPath());
        return ResponseEntity.ok(result2);
    }

    @PostMapping("/remove")
    public ResponseEntity<Map<String, String>> removeFromWorkspace(@RequestBody FileRequest request) {
        workspaceService.removeFromWorkspace(request.getPath());
        Map<String, String> result3 = new HashMap<>();
        result3.put("status", "ok");
        result3.put("path", request.getPath());
        return ResponseEntity.ok(result3);
    }

    @PostMapping("/rename")
    public ResponseEntity<Map<String, String>> renameFile(@RequestBody RenameRequest request) {
        workspaceService.renameFile(request);
        Map<String, String> result = new HashMap<>();
        result.put("status", "ok");
        result.put("old_path", request.getOldPath());
        result.put("new_path", request.getNewPath());
        return ResponseEntity.ok(result);
    }

    @PostMapping("/apply")
    public ResponseEntity<Map<String, Object>> applyChanges(
            @RequestBody List<WorkspaceService.FileChangeRequest> changes) {
        workspaceService.applyChanges(changes);
        Map<String, Object> result = new HashMap<>();
        result.put("applied", changes.size());
        return ResponseEntity.ok(result);
    }
}