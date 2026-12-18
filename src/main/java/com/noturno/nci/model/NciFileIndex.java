package com.noturno.nci.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public class NciFileIndex {

    public int schemaVersion = NciConstants.SCHEMA_VERSION;
    public String projectId;
    public String root;
    public long generatedAt;
    public int fileCount;
    public int symbolCount;
    public List<NciFileEntry> files = new ArrayList<NciFileEntry>();

    public NciFileIndex() {
    }
}
