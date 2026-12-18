package com.ide_llm.nci.docs;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public class NciAiExplanation {

    public String key;
    public String unit;
    public String sourceHash;
    public String model;
    public String promptVersion;
    public String text;
    public long generatedAt;

    public NciAiExplanation() {
    }
}
