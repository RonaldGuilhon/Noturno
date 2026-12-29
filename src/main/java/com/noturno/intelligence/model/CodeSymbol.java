package com.noturno.intelligence.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Símbolo estrutural extraído do código-fonte (classe, método, campo, função...).
 * Dados factuais: nome, tipo, assinatura e posição real no arquivo.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class CodeSymbol {

    public String file;
    public String kind;        // type | method | constructor | field | function | heading | table | import | annotation
    public String typeKind;    // class | interface | enum | annotation (quando kind = type)
    public String name;
    public String parent;      // classe/escopo que contem o simbolo
    public String signature;
    public String returnType;
    public List<String> params = new ArrayList<String>();
    public List<String> modifiers = new ArrayList<String>();
    public List<String> annotations = new ArrayList<String>();
    public String visibility;  // public | protected | private | package
    public boolean isStatic;
    public boolean isAbstract;
    public String documentation;
    public String docPath;
    public int startLine;
    public int endLine;

    public CodeSymbol() {
    }

    public CodeSymbol(String file, String kind, String name, int startLine, int endLine) {
        this.file = file;
        this.kind = kind;
        this.name = name;
        this.startLine = startLine;
        this.endLine = endLine;
    }

    @JsonIgnore
    public String getQualifiedName() {
        if (parent == null || parent.trim().isEmpty()) return name;
        return parent + "." + name;
    }
}
