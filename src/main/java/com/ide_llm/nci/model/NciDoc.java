package com.ide_llm.nci.model;

/** Documento Markdown gerado (ainda nao gravado em disco). */
public class NciDoc {

    public final String id;
    public final String path;
    public final String kind;
    public final String source;
    public final String sourceHash;
    public final String content;
    public final String confidence;
    public final boolean aiEnhanced;

    public NciDoc(String id, String path, String kind, String source, String sourceHash,
                  String content, String confidence, boolean aiEnhanced) {
        this.id = id;
        this.path = path;
        this.kind = kind;
        this.source = source;
        this.sourceHash = sourceHash;
        this.content = content;
        this.confidence = confidence;
        this.aiEnhanced = aiEnhanced;
    }
}
