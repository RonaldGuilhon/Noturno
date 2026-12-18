package com.noturno.nci.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public class NciFileEntry {

    public String path;
    public String language;
    public long sizeBytes;
    public String hash;
    public String status;
    public String error;
    public int symbolCount;
    public long analyzedAt;
    public List<NciSymbol> symbols = new ArrayList<NciSymbol>();
    public List<String> imports = new ArrayList<String>();
    public List<String> extendsTypes = new ArrayList<String>();
    public List<String> implementsTypes = new ArrayList<String>();
    public List<NciCall> calls = new ArrayList<NciCall>();

    public NciFileEntry() {
    }
}
