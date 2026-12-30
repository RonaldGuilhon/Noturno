package com.noturno.controller;

import com.noturno.service.WorkspaceSearchService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/workspace")
public class WorkspaceSearchController {

    private final WorkspaceSearchService workspaceSearchService;

    public WorkspaceSearchController(WorkspaceSearchService workspaceSearchService) {
        this.workspaceSearchService = workspaceSearchService;
    }

    @GetMapping("/search")
    public ResponseEntity<Map<String, Object>> search(
            @RequestParam(value = "q", required = false, defaultValue = "") String query,
            @RequestParam(value = "regex", required = false, defaultValue = "false") boolean regex,
            @RequestParam(value = "glob", required = false) String glob,
            @RequestParam(value = "max", required = false, defaultValue = "200") int maxResults) {

        WorkspaceSearchService.SearchResponse response = workspaceSearchService.searchWithMeta(query, regex, glob, maxResults);

        Map<String, Object> body = new HashMap<String, Object>();
        body.put("results", response.getResults());
        body.put("truncated", Boolean.valueOf(response.isTruncated()));
        return ResponseEntity.ok(body);
    }

    @GetMapping("/files")
    public ResponseEntity<Map<String, Object>> files(
            @RequestParam(value = "q", required = false, defaultValue = "") String query,
            @RequestParam(value = "max", required = false, defaultValue = "200") int maxResults) {

        Map<String, Object> body = new HashMap<String, Object>();
        body.put("files", workspaceSearchService.listFiles(query, maxResults));
        return ResponseEntity.ok(body);
    }
}
