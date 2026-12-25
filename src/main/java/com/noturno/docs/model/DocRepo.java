package com.noturno.docs.model;

import com.noturno.docs.DocumentationStore;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Metadados de uma fonte de documentacao cadastrada pelo usuario.
 * Persistido em JSON no catalogo local (docs.root/catalog.json).
 *
 * Um repositorio nao e mais "uma linguagem": ele tem titulo livre, categoria,
 * topicos de aplicabilidade e versao. {@link #language} e mantido como compatibilidade
 * e como escopo primario para arquivos de codigo; {@link #storageKey} isola a pasta
 * fisica quando dois repositorios compartilham o mesmo escopo.
 */
public class DocRepo {

    /** Identificador estavel (owner/repo). */
    public String id;
    /** Titulo amigavel e explicito exibido na UI (ex.: "Documentacao Java 8"). */
    public String title;
    /** Nome legado / rotulo alternativo (mantido para compatibilidade). */
    public String name;
    /** URL do repositorio GitHub. */
    public String url;
    /** Escopo primario legado (ex.: "java", "java-8"); nao e derivado do titulo. */
    public String language;
    /** Categoria: linguagem | framework | ferramenta | servidor | arquitetura | seguranca | cli | referencia | geral. */
    public String category;
    /** Slug do icone da tecnologia (ex.: java, spring, postgresql), resolvido automaticamente na importacao. */
    public String icon;
    /** Topicos de aplicabilidade usados na busca (ex.: java, maven, hibernate, geral). */
    public List<String> topics = new ArrayList<String>();
    /** Versao opcional da tecnologia (ex.: "8", "17", "21"). */
    public String version;
    /** Chave fisica do diretorio/indice; vazia usa {@link #language} (legado). */
    public String storageKey;
    /** Data da ultima sincronizacao (ISO-8601) ou null. */
    public String lastSync;
    /** never | syncing | ok | error */
    public String status;
    /** Ultima mensagem de status/erro exibida na UI. */
    public String message;
    /** Quantidade de arquivos .md baixados na ultima sincronizacao. */
    public int fileCount;

    public DocRepo() {
    }

    /** Construtor legado: mantem compatibilidade com chamadas e testes antigos. */
    public DocRepo(String id, String name, String url, String language) {
        this.id = id;
        this.name = name;
        this.title = name;
        this.url = url;
        this.language = language;
        this.status = "never";
        this.message = "Nunca sincronizado";
        this.fileCount = 0;
    }

    /** Rotulo a exibir: titulo explicito > nome legado > idioma > id. */
    public String displayTitle() {
        if (title != null && !title.trim().isEmpty()) return title.trim();
        if (name != null && !name.trim().isEmpty()) return name.trim();
        if (language != null && !language.trim().isEmpty()) return language.trim();
        return (id == null || id.isEmpty()) ? "documentacao" : id;
    }

    /** Chave unica de armazenamento e indice, isolando repositorios com mesmo escopo. */
    public String scopeKey() {
        if (storageKey != null && !storageKey.trim().isEmpty()) {
            return DocumentationStore.sanitizeSlug(storageKey);
        }
        return DocumentationStore.sanitizeSlug(language);
    }

    /** Todos os slugs que podem ativar esta fonte: topicos, categoria, linguagem e titulo. */
    public Set<String> tags() {
        Set<String> out = new LinkedHashSet<String>();
        addTag(out, language);
        addTag(out, category);
        if (topics != null) {
            for (String t : topics) addTag(out, t);
        }
        return out;
    }

    private static void addTag(Set<String> out, String value) {
        if (value == null) return;
        String s = DocumentationStore.sanitizeSlug(value);
        if (!s.isEmpty()) out.add(s);
    }

    /** Normaliza a lista de topicos (sem vazios, sem duplicatas, em minusculo). */
    public static List<String> cleanTopics(List<String> raw) {
        List<String> out = new ArrayList<String>();
        if (raw == null) return out;
        Set<String> seen = new LinkedHashSet<String>();
        for (String s : raw) {
            if (s == null) continue;
            for (String part : s.split("[,;]")) {
                String t = DocumentationStore.sanitizeSlug(part);
                if (!t.isEmpty() && seen.add(t)) out.add(t);
            }
        }
        return out;
    }

    public static List<String> parseTopics(String csv) {
        List<String> raw = new ArrayList<String>();
        if (csv == null || csv.trim().isEmpty()) return raw;
        for (String p : csv.split("[,;]")) raw.add(p);
        return cleanTopics(raw);
    }

    public static String joinTopics(List<String> topics) {
        if (topics == null || topics.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String t : topics) {
            if (t == null || t.trim().isEmpty()) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(t.trim().toLowerCase(Locale.ROOT));
        }
        return sb.toString();
    }
}
