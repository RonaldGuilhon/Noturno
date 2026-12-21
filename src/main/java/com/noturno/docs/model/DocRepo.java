package com.noturno.docs.model;

/**
 * Metadados de um repositorio de documentacao cadastrado pelo usuario.
 * Persistido em JSON no catalogo local (docs.root/catalog.json).
 */
public class DocRepo {

    /** Identificador estavel (owner/repo). */
    public String id;
    /** Nome amigavel / identificacao da linguagem informada pelo usuario. */
    public String name;
    /** URL do repositorio GitHub. */
    public String url;
    /** Slug usado como pasta local (ex.: "java", "python"). */
    public String language;
    /** Data da ultima sincronizacao (ISO-8601) ou null. */
    public String lastSync;
    /** never | syncing | ok | error */
    public String status;
    /** Ultima mensagem de status/erro exibida ao usuario. */
    public String message;
    /** Quantidade de arquivos .md baixados na ultima sincronizacao. */
    public int fileCount;

    public DocRepo() {
    }

    public DocRepo(String id, String name, String url, String language) {
        this.id = id;
        this.name = name;
        this.url = url;
        this.language = language;
        this.status = "never";
        this.message = "Nunca sincronizado";
        this.fileCount = 0;
    }
}
