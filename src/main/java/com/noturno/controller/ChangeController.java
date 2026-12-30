package com.noturno.controller;

import com.noturno.ai.tools.ToolApprovalService;
import com.noturno.model.ChangeProposal;
import com.noturno.service.ChangeProposalService;
import com.noturno.service.FileDiffService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Revisao e aprovacao das alteracoes propostas pela IA.
 */
@RestController
@RequestMapping("/changes")
public class ChangeController {

    private final ChangeProposalService service;
    private final ToolApprovalService approvalService;

    public ChangeController(ChangeProposalService service, ToolApprovalService approvalService) {
        this.service = service;
        this.approvalService = approvalService;
    }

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

    @GetMapping("/pending")
    public ResponseEntity<List<Map<String, Object>>> pending() {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        for (ChangeProposal p : service.pending()) out.add(service.summary(p));
        return ResponseEntity.ok(out);
    }

    @GetMapping("/{proposalId}")
    public ResponseEntity<Map<String, Object>> get(@PathVariable String proposalId) {
        return ResponseEntity.ok(service.summary(service.get(proposalId)));
    }

    @GetMapping("/{proposalId}/diff")
    public ResponseEntity<Map<String, Object>> diff(@PathVariable String proposalId) {
        ChangeProposal proposal = service.get(proposalId);
        FileDiffService.DiffResult d = service.diff(proposalId);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("proposalId", proposal.getProposalId());
        out.put("operation", proposal.getOperation() == null ? "WRITE" : proposal.getOperation());
        out.put("path", proposal.getPath());
        out.put("newPath", proposal.getNewPath());
        out.put("status", proposal.getStatus());
        out.put("diff", d.text);
        out.put("additions", d.additions);
        out.put("deletions", d.deletions);
        return ResponseEntity.ok(out);
    }

    @PostMapping("/{proposalId}/approve")
    public ResponseEntity<Map<String, Object>> approve(@PathVariable String proposalId) {
        return ResponseEntity.ok(service.summary(service.approve(proposalId)));
    }

    @PostMapping("/{proposalId}/reject")
    public ResponseEntity<Map<String, Object>> reject(@PathVariable String proposalId) {
        return ResponseEntity.ok(service.summary(service.reject(proposalId)));
    }

    @PostMapping("/{proposalId}/rollback")
    public ResponseEntity<Map<String, Object>> rollback(@PathVariable String proposalId) {
        return ResponseEntity.ok(service.summary(service.rollback(proposalId)));
    }
}
