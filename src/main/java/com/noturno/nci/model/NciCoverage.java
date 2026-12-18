package com.noturno.nci.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public class NciCoverage {

    public int filesFound;
    public int filesEligible;
    public int filesAnalyzed;
    public int filesPartial;
    public int filesUnsupported;
    public int filesIgnored;
    public int analysisErrors;
    public int symbolsFound;
    public int referencesFound;
    public int referencesUnresolved;
    public int dependenciesFound;
    public int databaseTablesFound;
    public int documentsGenerated;

    public NciCoverage() {
    }
}
