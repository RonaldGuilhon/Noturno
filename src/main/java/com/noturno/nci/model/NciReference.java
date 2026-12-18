package com.noturno.nci.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Aresta do grafo: origem -> destino, com evidencia e nivel de confianca. */
@JsonIgnoreProperties(ignoreUnknown = true)
public class NciReference {

    public String id;
    public String from;
    public String to;
    public String type;
    public String file;
    public int line;
    public String confidence;
    public String evidence;
    public boolean resolved;
    public int candidates;

    public NciReference() {
    }

    public NciReference(String id, String from, String to, String type, String file,
                        int line, String confidence, String evidence, boolean resolved, int candidates) {
        this.id = id;
        this.from = from;
        this.to = to;
        this.type = type;
        this.file = file;
        this.line = line;
        this.confidence = confidence;
        this.evidence = evidence;
        this.resolved = resolved;
        this.candidates = candidates;
    }
}
