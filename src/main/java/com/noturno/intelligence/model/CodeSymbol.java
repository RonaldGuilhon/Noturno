package com.noturno.intelligence.model;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.ArrayList;
import java.util.List;

/**
 * Símbolo estrutural extraído do código-fonte (classe, método, campo, função...).
 * Dados factuais: nome, tipo, assinatura e posição real no arquivo.
 */
public class CodeSymbol {

    public String file;
    public String kind;        // type | method | constructor | field | function | heading | table
    public String typeKind;    // class | interface | enum | annotation (quando kind = type)
    public String name;
    public String parent;      // classe/escopo que contém o símbolo
    public String signature;
    public String returnType;
    public List<String> params = new ArrayList<String>();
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
