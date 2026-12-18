package com.ide_llm.nci.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public class NciManifest {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Entry {
        public String id;
        public String path;
        public String kind;
        public String source;
        public String sourceHash;
        public long generatedAt;
        public String confidence;
        public boolean aiEnhanced;
        public boolean stale;
    }

    public int schemaVersion = NciConstants.SCHEMA_VERSION;
    public String projectId;
    public long generatedAt;
    public String model;
    public String parserVersion = NciConstants.PARSER_VERSION;
    public int docCount;
    public int staleCount;
    public boolean validationValid = true;
    public List<String> validationIssues = new ArrayList<String>();
    public List<Entry> documents = new ArrayList<Entry>();

    public NciManifest() {
    }
}
