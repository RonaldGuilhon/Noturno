package com.ide_llm.nci.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public class NciAnalysisMetadata {

    public int schemaVersion = NciConstants.SCHEMA_VERSION;
    public String projectId;
    public String root;
    public long generatedAt;
    public String parserVersion = NciConstants.PARSER_VERSION;
    public String scannerVersion = NciConstants.SCANNER_VERSION;
    public String model;
    public List<String> exclusions = new ArrayList<String>();
    public NciCoverage coverage = new NciCoverage();
    public List<NciTechnology> technologies = new ArrayList<NciTechnology>();
    public String message;

    public NciAnalysisMetadata() {
    }
}
