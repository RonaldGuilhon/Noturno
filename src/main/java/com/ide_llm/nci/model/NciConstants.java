package com.ide_llm.nci.model;

public final class NciConstants {

    public static final String NCI_DIR = ".nocturne";
    public static final String INDEX_DIR = "index";
    public static final String SYMBOLS_DIR = "symbols";
    public static final String ANALYSIS_DIR = "analysis";
    public static final String FILES_DIR = "files";
    public static final String DIAGRAMS_DIR = "diagrams";
    public static final String DATABASE_DIR = "database";
    public static final String CACHE_DIR = "cache";

    public static final String FILE_INDEX_FILE = "file-index.json";
    public static final String METADATA_FILE = "analysis-metadata.json";
    public static final String SYMBOLS_FILE = "symbols.json";
    public static final String REFERENCES_FILE = "references.json";
    public static final String CALL_GRAPH_FILE = "call-graph.json";
    public static final String DEPENDENCIES_FILE = "dependencies.json";
    public static final String DATABASE_MAP_FILE = "database-map.json";

    public static final int SCHEMA_VERSION = 1;
    public static final String PARSER_VERSION = "nci-fase1-1.0";
    public static final String SCANNER_VERSION = "nci-scanner-1.0";
    public static final int MAX_FILE_BYTES = 1024 * 1024;
    public static final int MAX_FILES = 8000;

    public static final String STATUS_OK = "OK";
    public static final String STATUS_PARTIAL = "PARTIAL";
    public static final String STATUS_ERROR = "ERROR";

    public static final String CONFIDENCE_FACT = "FACT";
    public static final String CONFIDENCE_HEURISTIC = "HEURISTIC";
    public static final String CONFIDENCE_INFERRED = "INFERRED";
    public static final String CONFIDENCE_AI = "AI";
    public static final String CONFIDENCE_NOT_FOUND = "NOT_FOUND";

    public static final String REF_CALL = "call";
    public static final String REF_IMPORT = "import";
    public static final String REF_EXTENDS = "extends";
    public static final String REF_IMPLEMENTS = "implements";

    private NciConstants() {
    }
}
