package com.ide_llm.intelligence.model;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Resultado da análise de um único arquivo: símbolos, imports, herança e chamadas.
 */
public class FileAnalysis {

    public static class CallRef {
        public String from;
        public String to;
        public int line;

        public CallRef() {
        }

        public CallRef(String from, String to, int line) {
            this.from = from;
            this.to = to;
            this.line = line;
        }
    }

    public String file;
    public String language;
    public String hash;
    public long sizeBytes;
    public List<CodeSymbol> symbols = new ArrayList<CodeSymbol>();
    public Set<String> imports = new LinkedHashSet<String>();
    public Set<String> extendsTypes = new LinkedHashSet<String>();
    public Set<String> implementsTypes = new LinkedHashSet<String>();
    public List<CallRef> calls = new ArrayList<CallRef>();
    public String error;

    public FileAnalysis() {
    }

    public FileAnalysis(String file, String language) {
        this.file = file;
        this.language = language;
    }
}
