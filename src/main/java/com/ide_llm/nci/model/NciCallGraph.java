package com.ide_llm.nci.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@JsonIgnoreProperties(ignoreUnknown = true)
public class NciCallGraph {

    public int schemaVersion = NciConstants.SCHEMA_VERSION;
    public String projectId;
    public long generatedAt;
    public int nodeCount;
    public int edgeCount;
    public List<String> nodes = new ArrayList<String>();
    public Map<String, List<String>> callers = new LinkedHashMap<String, List<String>>();
    public Map<String, List<String>> callees = new LinkedHashMap<String, List<String>>();

    public NciCallGraph() {
    }
}
