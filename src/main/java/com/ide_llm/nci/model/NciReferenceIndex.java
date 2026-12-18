package com.ide_llm.nci.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public class NciReferenceIndex {

    public int schemaVersion = NciConstants.SCHEMA_VERSION;
    public String projectId;
    public long generatedAt;
    public int edgeCount;
    public List<NciReference> edges = new ArrayList<NciReference>();

    public NciReferenceIndex() {
    }
}
