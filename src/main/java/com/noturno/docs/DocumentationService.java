package com.noturno.docs;

import com.noturno.docs.model.DocChunk;
import com.noturno.docs.model.DocRepo;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Fachada do gerenciamento de documentacoes. Reune catalogo (store), sincronizacao
 * (GitHub) e recuperacao (indice) em uma API unica usada pelo controller REST, pela
 * ferramenta do agente e pela injecao de contexto no prompt da IA.
 *
 * Uma fonte de documentacao nao e limitada a uma linguagem: possui titulo explicito,
 * categoria, topicos e versao. A ativacao ocorre pela linguagem do arquivo aberto,
 * pelos topicos detectados no projeto e por fontes marcadas como gerais.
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
            boolean changed = normalizeStorageKeys(repos);
            if (ensureIcons(repos)) changed = true;
            if (changed) store.saveCatalog(repos);
            if (!repos.isEmpty() && index.search("x", null, 1).isEmpty()) {
                index.rebuild(repos);
            }
        } catch (Exception ignored) { }
    }

    /**
     * Atribui a cada fonte uma pasta propria baseada no id (owner__repo) e migra
     * arquivos de pastas legadas (<language>) quando necessario. Isso garante que
     * duas fontes com o mesmo escopo nunca sobrescrevam uma a outra.
     */
    private boolean normalizeStorageKeys(List<DocRepo> repos) {
        boolean changed = false;
        if (repos == null) return false;
        for (DocRepo r : repos) {
            if (r == null || r.id == null || r.id.trim().isEmpty()) continue;
            if (r.storageKey == null || r.storageKey.trim().isEmpty()) {
                r.storageKey = DocumentationStore.sanitizeSlug(r.id);
                changed = true;
            }
            store.migrateRepoDir(r);
        }
        return changed;
    }

    public List<DocRepo> listRepos() {
        List<DocRepo> repos = store.loadCatalog();
        if (ensureIcons(repos)) store.saveCatalog(repos);
        return repos;
    }

    /** Atribui automaticamente o icone de toda fonte que ainda nao tem um slug valido. */
    private boolean ensureIcons(List<DocRepo> repos) {
        boolean changed = false;
        if (repos == null) return false;
        for (DocRepo r : repos) {
            if (r == null) continue;
            String want = DocIconResolver.detect(r.icon, r);
            if (!eq(r.icon, want)) {
                r.icon = want;
                changed = true;
            }
        }
        return changed;
    }

    private static boolean eq(String a, String b) {
        return (a == null ? "" : a).equals(b == null ? "" : b);
    }

    /** Cadastra uma URL e sincroniza imediatamente (metodo legado). */
    public DocRepo addAndSync(String url, String name) throws IOException {
        return addAndSync(url, name, "", "", null, "");
    }

    /** Cadastra uma URL com metadados explicitos e sincroniza imediatamente. */
    public DocRepo addAndSync(String url, String title, String language, String category,
                              List<String> topics, String version) throws IOException {
        GitHubSyncService.RepoRef ref = GitHubSyncService.parseUrl(url);
        DocRepo in = new DocRepo();
        in.url = url.trim();
        in.title = firstNonBlank(title, ref.repo);
        in.name = in.title;
        in.language = language;
        in.category = category;
        in.topics = topics;
        in.version = version;
        List<DocRepo> all = new ArrayList<DocRepo>(store.loadCatalog());
        all.add(in);
        saveRepos(all);
        sync(ref.id());
        return store.findById(ref.id());
    }

    /**
     * Salva a lista informada (sem sincronizar), preservando metadados de itens ja existentes.
     * O titulo e livre e nunca define o escopo: language/topics/category sao explicitos.
     */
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
            DocRepo repo = (existing == null) ? new DocRepo() : existing;
            repo.id = ref.id();
            repo.url = in.url.trim();

            String newTitle = firstNonBlank(in.title, in.name);
            if (newTitle != null && !newTitle.isEmpty()) repo.title = newTitle;
            if (repo.title == null || repo.title.trim().isEmpty()) repo.title = ref.repo;
            if (repo.name == null || repo.name.trim().isEmpty()) repo.name = repo.title;

            String lang = explicitSlug(in.language);
            List<String> topics = DocRepo.cleanTopics(in.topics);
            if (lang.isEmpty() && topics.isEmpty()) {
                // Compatibilidade com cadastros antigos que so informavam o nome.
                lang = DocumentationStore.sanitizeSlug(firstNonBlank(in.name, ref.repo));
                if (lang.isEmpty()) lang = "docs";
            }
            if (lang.isEmpty() && !topics.isEmpty()) lang = topics.get(0);
            if (!lang.isEmpty()) repo.language = lang;
            String cat = explicitSlug(in.category);
            if (!cat.isEmpty()) repo.category = cat;
            if (!topics.isEmpty()) repo.topics = topics;
            if (repo.topics == null) repo.topics = new ArrayList<String>();
            String ver = explicit(in.version);
            if (!ver.isEmpty()) repo.version = ver;
            String sk = explicitSlug(in.storageKey);
            if (!sk.isEmpty()) repo.storageKey = sk;
            if (repo.status == null) {
                repo.status = "never";
                repo.message = "Nunca sincronizado";
            }
            // Icone automatico na importacao/edicao, preservando escolha explicita.
            String explicitIcon = DocIconResolver.canonical(in.icon);
            if (!explicitIcon.isEmpty()) {
                repo.icon = explicitIcon;
            } else {
                DocRepo probe = new DocRepo();
                probe.id = repo.id;
                probe.title = repo.title;
                probe.name = repo.name;
                probe.url = repo.url;
                probe.language = repo.language;
                probe.category = repo.category;
                probe.topics = repo.topics;
                repo.icon = DocIconResolver.detect("", probe);
            }

            result.add(repo);
        }
        // Pasta exclusiva por id, sem colisao mesmo quando duas fontes tem o mesmo escopo.
        normalizeStorageKeys(result);
        store.saveCatalog(result);
        return result;
    }

    public DocRepo sync(String id) throws IOException {
        List<DocRepo> repos = store.loadCatalog();
        if (id == null || id.trim().isEmpty()) {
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
        store.migrateRepoDir(repo);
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
        index.rebuildRepo(repo);
    }

    public boolean remove(String id, boolean deleteFiles) {
        DocRepo repo = store.findById(id);
        boolean ok = store.remove(id, deleteFiles);
        if (ok && repo != null) index.removeRepo(repo);
        return ok;
    }

    public List<DocChunk> search(String query, String language, int limit) {
        return search(query, language, null, limit);
    }

    public List<DocChunk> search(String query, String language, Collection<String> contextTags, int limit) {
        bootstrapIndexIfNeeded();
        return index.search(query, language, contextTags, limit);
    }

    public List<String> complete(String prefix, String language, int limit) {
        return complete(prefix, language, null, limit);
    }

    public List<String> complete(String prefix, String language, Collection<String> contextTags, int limit) {
        bootstrapIndexIfNeeded();
        return index.complete(prefix, language, contextTags, limit);
    }

    /** Vocabulario documentado dos escopos ativos (para marcar palavras-chave no editor). */
    public java.util.Set<String> vocabulary(String language) {
        return vocabulary(language, null);
    }

    public java.util.Set<String> vocabulary(String language, Collection<String> contextTags) {
        bootstrapIndexIfNeeded();
        return index.vocabulary(language, contextTags);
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
     * Topicos detectados no projeto a partir de arquivos marcadores na raiz.
     * Le apenas nomes de arquivos e (no maximo) os primeiros 64 KB de pom.xml /
     * build.gradle, sem percorrer arvores grandes do workspace.
     */
    public List<String> projectContextTags(String workspaceRoot) {
        Set<String> tags = new LinkedHashSet<String>();
        if (workspaceRoot == null || workspaceRoot.trim().isEmpty()) return new ArrayList<String>();
        Path root;
        try { root = Paths.get(workspaceRoot.trim()).toAbsolutePath().normalize(); }
        catch (Exception e) { return new ArrayList<String>(); }
        if (!Files.isDirectory(root)) return new ArrayList<String>();

        Set<String> names = new LinkedHashSet<String>();
        try (java.util.stream.Stream<Path> s = Files.list(root)) {
            s.filter(Files::isRegularFile)
                    .forEach(p -> names.add(p.getFileName().toString().toLowerCase(Locale.ROOT)));
        } catch (Exception ignored) { }

        String marker = "";
        for (String n : names) {
            if (n.equals("pom.xml")) { tags.add("maven"); tags.add("java"); marker = "pom.xml"; }
            else if (n.equals("build.gradle") || n.equals("build.gradle.kts")) { tags.add("gradle"); tags.add("java"); marker = n; }
            else if (n.equals("settings.gradle") || n.equals("settings.gradle.kts")) { tags.add("gradle"); }
            else if (n.equals("glassfish-web.xml") || n.equals("sun-web.xml") || n.equals("domain.xml")) tags.add("glassfish");
            else if (n.equals("persistence.xml") || n.equals("hibernate.cfg.xml")) { tags.add("jpa"); tags.add("hibernate"); }
            else if (n.equals("application.properties") || n.equals("application.yml") || n.equals("application.yaml")) tags.add("spring");
            else if (n.equals("dockerfile") || n.equals("docker-compose.yml") || n.equals("docker-compose.yaml")) tags.add("docker");
            else if (n.equals("package.json")) { tags.add("node"); tags.add("npm"); }
            else if (n.equals("requirements.txt") || n.equals("pyproject.toml")) tags.add("python");
            else if (n.equals("go.mod")) tags.add("go");
            else if (n.equals("cargo.toml")) tags.add("rust");
            else if (n.equals(".noturno") || n.equals("readme.md")) { /* nao ativa topicos */ }
        }
        if (!marker.isEmpty()) {
            String text = readHead(root.resolve(marker), 64 * 1024).toLowerCase(Locale.ROOT);
            if (text.contains("hibernate")) tags.add("hibernate");
            if (text.contains("spring-boot") || text.contains("springframework")) tags.add("spring");
            if (text.contains("glassfish") || text.contains("payara")) tags.add("glassfish");
            if (text.contains("spring-security") || text.contains("security")) tags.add("seguranca");
            if (text.contains("junit") || text.contains("junit-jupiter")) tags.add("junit");
            if (text.contains("jakarta.servlet") || text.contains("javax.servlet")) tags.add("servlet");
            if (text.contains("microprofile") || text.contains("ejb")) tags.add("java-ee");
        }
        return new ArrayList<String>(tags);
    }

    private static String readHead(Path file, int maxBytes) {
        try {
            byte[] all = Files.readAllBytes(file);
            int n = Math.min(all.length, maxBytes);
            return new String(all, 0, n, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Monta um bloco de contexto com trechos relevantes de documentacao para injetar
     * no prompt da IA. Retorna "" quando nao ha documentacao aplicavel.
     */
    public String buildContextBlock(String currentPath, String query) {
        return buildContextBlock(null, currentPath, query);
    }

    public String buildContextBlock(String workspaceRoot, String currentPath, String query) {
        bootstrapIndexIfNeeded();
        String lang = languageForPath(currentPath);
        List<String> context = projectContextTags(workspaceRoot);
        List<DocChunk> chunks = search(query, lang, context, 3);
        if (chunks.isEmpty() && (lang == null || lang.isEmpty())) {
            chunks = search(query, null, context, 2);
        }
        if (chunks.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("DOCUMENTACAO DE REFERENCIA (fontes cadastradas na IDE). ")
                .append("Use como fonte de conhecimento do projeto e respectivas ferramentas. ")
                .append("Respeite a versao da tecnologia configurada no projeto antes de sugerir recursos mais recentes.\n");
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

    /** Mapeia a extensao do arquivo atual para o escopo primario das documentacoes. */
    public static String languageForPath(String path) {
        if (path == null) return "";
        String p = path.toLowerCase(Locale.ROOT);
        String name = p.contains("/") ? p.substring(p.lastIndexOf('/') + 1) : p;
        if (name.equals("pom.xml")) return "maven";
        if (name.equals("build.gradle") || name.equals("build.gradle.kts")) return "gradle";
        if (name.equals("dockerfile") || name.startsWith("dockerfile.")) return "docker";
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
        if (p.endsWith(".xml")) return "xml";
        if (p.endsWith(".properties")) return "properties";
        if (p.endsWith(".yml") || p.endsWith(".yaml")) return "yaml";
        if (p.endsWith(".md") || p.endsWith(".markdown")) return "markdown";
        return "";
    }

    private static String explicit(String s) {
        return s == null ? "" : s.trim();
    }

    private static String explicitSlug(String s) {
        return DocumentationStore.sanitizeSlug(s);
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.trim().isEmpty()) return a.trim();
        if (b != null && !b.trim().isEmpty()) return b.trim();
        return "";
    }

    private static String messageOf(Exception e) {
        String m = e.getMessage();
        return (m == null || m.trim().isEmpty()) ? e.getClass().getSimpleName() : m;
    }
}
