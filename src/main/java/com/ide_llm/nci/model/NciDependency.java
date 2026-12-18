package com.ide_llm.nci.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public class NciDependency {

    public String id;
    public String name;
    public String version;
    public String kind;
    public String scope;
    public String evidenceFile;
    public String confidence;

    public NciDependency() {
    }

    public NciDependency(String id, String name, String version, String kind, String scope,
                         String evidenceFile, String confidence) {
        this.id = id;
        this.name = name;
        this.version = version;
        this.kind = kind;
        this.scope = scope;
        this.evidenceFile = evidenceFile;
        this.confidence = confidence;
    }
}
