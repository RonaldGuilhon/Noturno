package com.noturno.controller;

import com.noturno.model.ProjectMemory;
import com.noturno.service.ProjectMemoryService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Memoria persistente por projeto usada pela IA. */
@RestController
@RequestMapping("/memory")
public class MemoryController {

    private final ProjectMemoryService service;

    public MemoryController(ProjectMemoryService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> list() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("workspaceKey", service.workspaceKey());
        out.put("memories", service.list());
        return ResponseEntity.ok(out);
    }

    @PostMapping
    public ResponseEntity<ProjectMemory> add(@RequestBody Map<String, String> body) {
        return ResponseEntity.ok(service.add(
                body.get("kind"), body.get("content"), body.get("source")));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Map<String, String>> delete(@PathVariable Long id) {
        service.delete(id);
        Map<String, String> out = new LinkedHashMap<String, String>();
        out.put("status", "ok");
        return ResponseEntity.ok(out);
    }
}
