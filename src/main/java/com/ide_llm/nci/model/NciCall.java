package com.ide_llm.nci.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public class NciCall {

    public String from;
    public String to;
    public int line;
    public String confidence;

    public NciCall() {
    }

    public NciCall(String from, String to, int line, String confidence) {
        this.from = from;
        this.to = to;
        this.line = line;
        this.confidence = confidence;
    }
}
