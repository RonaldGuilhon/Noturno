package com.ide_llm.nci.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public class NciSymbolIndex {

    public int schemaVersion = NciConstants.SCHEMA_VERSION;
    public String projectId;
    public long generatedAt;
    public int symbolCount;
    public List<NciSymbol> symbols = new ArrayList<NciSymbol>();

    public NciSymbolIndex() {
    }
}
