package com.noturno.nci.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public class NciSymbol {

    public String id;
    public String file;
    public String language;
    public String kind;
    public String typeKind;
    public String name;
    public String qualifiedName;
    public String signature;
    public String returnType;
    public List<String> params = new ArrayList<String>();
    public int startLine;
    public int endLine;
    public String fileHash;
    public String confidence;
    public String source;

    public NciSymbol() {
    }
}
