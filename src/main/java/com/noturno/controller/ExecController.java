package com.noturno.controller;

import com.noturno.model.ExecRequest;
import com.noturno.service.CommandService;
import com.noturno.service.CommandService.ExecResult;
import javax.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/exec")
public class ExecController {

    private final CommandService commandService;

    public ExecController(CommandService commandService) {
        this.commandService = commandService;
    }

    @PostMapping
    public ResponseEntity<ExecResult> execute(@Valid @RequestBody ExecRequest request) {
        ExecResult result = commandService.execute(request);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/allowed-commands")
    public ResponseEntity<Map<String, List<String>>> allowedCommands() {
        Map<String, List<String>> result = new HashMap<>();
        result.put("allowed", new ArrayList<>(CommandService.ALLOWED_COMMANDS));
        result.put("blocked", new ArrayList<>(CommandService.BLOCKED_COMMANDS));
        return ResponseEntity.ok(result);
    }
}