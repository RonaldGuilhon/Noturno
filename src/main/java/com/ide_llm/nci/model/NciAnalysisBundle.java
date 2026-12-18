package com.ide_llm.nci.model;

/** Snapshot imutavel de todos os indices usados pelo documentador. */
public class NciAnalysisBundle {

    public String projectId;
    public long generatedAt;
    public String model;
    public NciFileIndex fileIndex;
    public NciSymbolIndex symbols;
    public NciReferenceIndex references;
    public NciCallGraph callGraph;
    public NciDependencyIndex dependencies;
    public NciDatabaseMap databaseMap;
    public NciAnalysisMetadata metadata;

    public NciAnalysisBundle() {
    }
}
