package com.noturno.docs;

import com.noturno.docs.model.DocChunk;
import com.noturno.docs.model.DocRepo;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Fachada do gerenciamento de documentacoes. Reune catalogo (store), sincronizacao
 * (GitHub) e recuperacao (indice) em uma API unica usada pelo controller REST, pela
 * ferramenta do agente e pela injecao de contexto no prompt da IA.
 */
@Component
public class DocumentationService {

    private final DocumentationStore store;
    private final GitHubSyncService syncService;
    private final DocumentationIndex index;

    private volatile boolean bootstrapped = false;

    public DocumentationService(DocumentationStore store, GitHubSyncService syncService, DocumentationIndex index) {
        this.store = store;
        this.syncService = syncService;
        this.index = index;
    }

    private void bootstrapIndexIfNeeded() {
        if (bootstrapped) return;
        bootstrapped = true;
        try {
            List<DocRepo> repos = store.loadCatalog();
            if (!repos.isEmpty() && index.search("x", null, 1).isEmpty()) {
                index.rebuild(repos);
            }
        } catch (Exception ignored) { }
    }

    public List<DocRepo> listRepos() {
        return store.loadCatalog();
    }

    /** Cadastra uma URL e sincroniza imediatamente (conforme especificacao). */
    public DocRepo addAndSync(String url, String name) throws IOException {
        GitHubSyncService.RepoRef ref = GitHubSyncService.parseUrl(url);
        String language = deriveLanguage(url, name);
        DocRepo repo = store.findById(ref.id());
        if (repo == null) {
            repo = new DocRepo(ref.id(), nameOr(name, language), url.trim(), language);
        } else {
            repo.url = url.trim();
            if (name != null && !name.trim().isEmpty()) repo.name = name.trim();
        }
        repo.status = "syncing";
        repo.message = "Sincronizando...";
        store.upsert(repo);
        try {
            syncService.sync(repo);
        } catch (Exception e) {
            repo.status = "error";
            repo.message = messageOf(e);
            store.upsert(repo);
            throw e;
        }
        store.upsert(repo);
        index.rebuildLanguage(repo.language);
        return repo;
    }

    /** Salva a lista informada (sem sincronizar), preservando metadados de itens ja existentes. */
    public List<DocRepo> saveRepos(List<DocRepo> incoming) {
        List<DocRepo> current = store.loadCatalog();
        List<DocRepo> result = new ArrayList<DocRepo>();
        if (incoming == null) incoming = new ArrayList<DocRepo>();
        for (DocRepo in : incoming) {
            if (in == null || in.url == null || in.url.trim().isEmpty()) continue;
            GitHubSyncService.RepoRef ref;
            try { ref = GitHubSyncService.parseUrl(in.url); }
            catch (Exception e) { continue; }
            DocRepo existing = null;
            for (DocRepo c : current) if (c.id != null && c.id.equals(ref.id())) { existing = c; break; }
            String language = deriveLanguage(in.url, in.name);
            if (existing != null) {
                existing.name = (in.name != null && !in.name.trim().isEmpty()) ? in.name.trim() : existing.name;
                existing.url = in.url.trim();
                if (language != null && !language.isEmpty()) existing.language = language;
                result.add(existing);
            } else {
                result.add(new DocRepo(ref.id(), nameOr(in.name, language), in.url.trim(), language));
            }
        }
        store.saveCatalog(result);
        return result;
    }

    public DocRepo sync(String id) throws IOException {
        List<DocRepo> repos = store.loadCatalog();
        if (id == null || id.trim().isEmpty()) {
            // sincroniza todos
            for (DocRepo repo : repos) syncOneQuiet(repo);
            return repos.isEmpty() ? null : repos.get(0);
        }
        for (DocRepo repo : repos) {
            if (id.equals(repo.id)) {
                syncOneQuiet(repo);
                return repo;
            }
        }
        throw new IOException("Documentacao nao encontrada: " + id);
    }

    public List<DocRepo> syncAll() {
        List<DocRepo> repos = store.loadCatalog();
        for (DocRepo repo : repos) syncOneQuiet(repo);
        return repos;
    }

    private void syncOneQuiet(DocRepo repo) {
        repo.status = "syncing";
        repo.message = "Sincronizando...";
        store.upsert(repo);
        try {
            syncService.sync(repo);
        } catch (Exception e) {
            repo.status = "error";
            repo.message = messageOf(e);
        }
        store.upsert(repo);
        index.rebuildLanguage(repo.language);
    }

    public boolean remove(String id, boolean deleteFiles) {
        DocRepo repo = store.findById(id);
        boolean ok = store.remove(id, deleteFiles);
        if (ok && repo != null && repo.language != null) {
            index.removeLanguage(repo.language);
        }
        return ok;
    }

    public List<DocChunk> search(String query, String language, int limit) {
        bootstrapIndexIfNeeded();
        return index.search(query, language, limit);
    }

    public List<String> complete(String prefix, String language, int limit) {
        bootstrapIndexIfNeeded();
        return index.complete(prefix, language, limit);
    }

    /** Vocabulario documentado de uma linguagem (para marcar palavras reservadas sem doc). */
    public java.util.Set<String> vocabulary(String language) {
        bootstrapIndexIfNeeded();
        return index.vocabulary(language);
    }

    public Map<String, Object> status() {
        List<DocRepo> repos = store.loadCatalog();
        int ok = 0, error = 0, never = 0;
        for (DocRepo r : repos) {
            if ("ok".equals(r.status)) ok++;
            else if ("error".equals(r.status)) error++;
            else never++;
        }
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("total", repos.size());
        m.put("ok", ok);
        m.put("error", error);
        m.put("never", never);
        m.put("root", store.root().toString());
        return m;
    }

    public void rebuildIndex() {
        index.rebuild(store.loadCatalog());
    }

    /**
     * Monta um bloco de contexto com trechos relevantes de documentacao para injetar
     * no prompt da IA. Retorna "" quando nao ha documentacao aplicavel.
     */
    public String buildContextBlock(String currentPath, String query) {
        bootstrapIndexIfNeeded();
        String lang = languageForPath(currentPath);
        List<DocChunk> chunks = search(query, lang, 3);
        if (chunks.isEmpty() && (lang == null || lang.isEmpty())) {
            // Sem linguagem detectada: tenta qualquer documentacao cadastrada.
            chunks = search(query, null, 2);
        }
        if (chunks.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("DOCUMENTACAO DE REFERENCIA (repositorios cadastrados na IDE). ")
                .append("Use como fonte de conhecimento da linguagem. ")
                .append("Respeite a versao da linguagem configurada no projeto antes de sugerir recursos mais recentes.\n");
        int budget = 2400;
        for (DocChunk c : chunks) {
            String t = c.text == null ? "" : c.text.trim();
            if (t.length() > 900) t = t.substring(0, 900) + "...";
            String block = "--- " + c.file + (c.heading != null && !c.heading.isEmpty() ? " :: " + c.heading : "") + " ---\n" + t + "\n";
            if (budget - block.length() < 0) break;
            budget -= block.length();
            sb.append(block);
        }
        return sb.toString();
    }

    /** Mapeia a extensao do arquivo atual para o slug de linguagem das documentacoes. */
    public static String languageForPath(String path) {
        if (path == null) return "";
        String p = path.toLowerCase(Locale.ROOT);
        if (p.endsWith(".java")) return "java";
        if (p.endsWith(".py")) return "python";
        if (p.endsWith(".js") || p.endsWith(".mjs") || p.endsWith(".cjs")) return "javascript";
        if (p.endsWith(".ts") || p.endsWith(".tsx")) return "typescript";
        if (p.endsWith(".cs")) return "csharp";
        if (p.endsWith(".go")) return "go";
        if (p.endsWith(".rb")) return "ruby";
        if (p.endsWith(".php")) return "php";
        if (p.endsWith(".rs")) return "rust";
        if (p.endsWith(".kt") || p.endsWith(".kts")) return "kotlin";
        if (p.endsWith(".swift")) return "swift";
        if (p.endsWith(".c") || p.endsWith(".h")) return "c";
        if (p.endsWith(".cpp") || p.endsWith(".cc") || p.endsWith(".hpp") || p.endsWith(".cxx")) return "cpp";
        if (p.endsWith(".sql")) return "sql";
        return "";
    }

    private static String deriveLanguage(String url, String name) {
        String fromName = DocumentationStore.sanitizeSlug(name);
        if (!fromName.isEmpty()) return fromName;
        try {
            GitHubSyncService.RepoRef ref = GitHubSyncService.parseUrl(url);
            return DocumentationStore.sanitizeSlug(ref.repo);
        } catch (Exception e) {
            return "docs";
        }
    }

    private static String nameOr(String name, String fallback) {
        if (name != null && !name.trim().isEmpty()) return name.trim();
        return fallback == null || fallback.isEmpty() ? "documentacao" : fallback;
    }

    private static String messageOf(Exception e) {
        String m = e.getMessage();
        return (m == null || m.trim().isEmpty()) ? e.getClass().getSimpleName() : m;
    }
}
