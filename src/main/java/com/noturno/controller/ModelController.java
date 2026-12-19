package com.noturno.controller;

import com.noturno.service.ModelCapabilitiesService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Modelos disponiveis com capacidades estimadas e recomendacao por tarefa. */
@RestController
@RequestMapping("/models")
public class ModelController {

    private final ModelCapabilitiesService service;

    public ModelController(ModelCapabilitiesService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> list() {
        return ResponseEntity.ok(service.describeInstalledModels());
    }

    @GetMapping("/recommended")
    public ResponseEntity<Map<String, Object>> recommended(@RequestParam(defaultValue = "chat") String task) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("task", task);
        out.put("model", service.recommendedModel(task));
        return ResponseEntity.ok(out);
    }
}
