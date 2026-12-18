package com.noturno.nci.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public class NciDependencyIndex {

    public int schemaVersion = NciConstants.SCHEMA_VERSION;
    public String projectId;
    public long generatedAt;
    public int dependencyCount;
    public List<NciDependency> dependencies = new ArrayList<NciDependency>();

    public NciDependencyIndex() {
    }
}
