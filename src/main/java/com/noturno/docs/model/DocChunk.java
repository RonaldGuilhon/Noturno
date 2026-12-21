package com.noturno.docs.model;

/**
 * Trecho (chunk) de documentacao Markdown usado como unidade de recuperacao (RAG).
 * Persistido no indice local (docs.root/index.json).
 */
public class DocChunk {

    /** Identificador estavel: lang|file#ordinal. */
    public String id;
    /** Linguagem a que o trecho pertence (slug). */
    public String lang;
    /** Caminho relativo do arquivo .md dentro da pasta da linguagem. */
    public String file;
    /** Titulo/secao do trecho (heading mais proximo). */
    public String heading;
    /** Texto do trecho (Markdown). */
    public String text;

    public DocChunk() {
    }

    public DocChunk(String id, String lang, String file, String heading, String text) {
        this.id = id;
        this.lang = lang;
        this.file = file;
        this.heading = heading;
        this.text = text;
    }
}
