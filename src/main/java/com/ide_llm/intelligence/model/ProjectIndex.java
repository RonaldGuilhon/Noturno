package com.ide_llm.intelligence.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Índice estrutural de um workspace, persistido em .nocturne/index/project-index.json.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class ProjectIndex {

    public String root;
    public long generatedAt;
    public int fileCount;
    public int analyzedFiles;
    public int symbolCount;
    public Map<String, Integer> languages = new LinkedHashMap<String, Integer>();
    public List<FileAnalysis> files = new ArrayList<FileAnalysis>();

    public ProjectIndex() {
    }

    public ProjectIndex(String root) {
        this.root = root;
    }
}
