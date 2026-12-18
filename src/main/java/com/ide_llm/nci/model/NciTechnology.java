package com.ide_llm.nci.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public class NciTechnology {

    public String name;
    public String version;
    public String kind;
    public String evidenceFile;
    public String confidence;

    public NciTechnology() {
    }

    public NciTechnology(String name, String version, String kind, String evidenceFile, String confidence) {
        this.name = name;
        this.version = version;
        this.kind = kind;
        this.evidenceFile = evidenceFile;
        this.confidence = confidence;
    }
}
