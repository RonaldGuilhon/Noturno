package com.noturno.controller;

import com.noturno.env.ToolEnvManagerService;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/tools")
public class ToolEnvController {

    private final ToolEnvManagerService service;

    public ToolEnvController(ToolEnvManagerService service) {
        this.service = service;
    }

    @GetMapping("/{tool}/status")
    public Object status(@PathVariable String tool,
                         @RequestParam(value = "workspaceRoot", required = false) String workspaceRoot) {
        return service.status(tool, workspaceRoot);
    }

    @PostMapping("/{tool}/select")
    public Map<String, Object> select(@PathVariable String tool, @RequestBody Map<String, String> body) throws Exception {
        return service.setNoturno(tool, body == null ? null : body.get("path"));
    }

    @PostMapping("/{tool}/select-project")
    public Map<String, Object> selectProject(@PathVariable String tool, @RequestBody Map<String, String> body) throws Exception {
        return service.setProject(tool, body == null ? null : body.get("workspaceRoot"), body == null ? null : body.get("path"));
    }

    @PostMapping("/{tool}/verify")
    public Map<String, Object> verify(@PathVariable String tool, @RequestBody Map<String, String> body) throws Exception {
        return service.verify(tool, body == null ? null : body.get("path"));
    }

    @PostMapping("/{tool}/apply-windows")
    public Map<String, Object> applyWindows(@PathVariable String tool, @RequestBody Map<String, Object> body) throws Exception {
        String path = body == null ? null : String.valueOf(body.get("path"));
        boolean confirm = body != null && Boolean.TRUE.equals(body.get("confirm"));
        String scope = body == null ? "user" : String.valueOf(body.get("scope"));
        return service.applyWindows(tool, path, confirm, scope);
    }
}
