package com.noturno.docs.api;

import com.noturno.docs.DocumentationService;
import com.noturno.docs.model.DocChunk;
import com.noturno.docs.model.DocRepo;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * API REST de gerenciamento das documentacoes tecnicas externas.
 * Todas as rotas ficam sob o context path /api e exigem a API key (X-API-KEY).
 */
@RestController
@RequestMapping("/docs")
public class DocsController {

    private final DocumentationService service;

    public DocsController(DocumentationService service) {
        this.service = service;
    }

    @GetMapping("/repos")
    public Map<String, Object> repos() {
        return reposResponse();
    }

    /** Cadastra uma URL e sincroniza em seguida (aceita metadados explicitos). */
    @PostMapping("/repos")
    public Map<String, Object> addRepo(@RequestBody Map<String, Object> body) {
        String url = str(body, "url");
        String title = firstNonBlank(str(body, "title"), str(body, "name"));
        String language = str(body, "language");
        String category = str(body, "category");
        String version = str(body, "version");
        List<String> topics = DocRepo.parseTopics(str(body, "topics"));
        Map<String, Object> resp = new LinkedHashMap<String, Object>();
        try {
            DocRepo repo = service.addAndSync(url, title, language, category, topics, version);
            resp.put("repo", repo);
            resp.put("error", null);
        } catch (Exception e) {
            resp.put("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
        resp.putAll(reposResponse());
        return resp;
    }

    /** Salva a lista de fontes informada (sem sincronizar), com metadados explicitos. */
    @PostMapping("/repos/save")
    public Map<String, Object> saveRepos(@RequestBody Map<String, Object> body) {
        List<DocRepo> incoming = new ArrayList<DocRepo>();
        Object reposObj = body == null ? null : body.get("repos");
        if (reposObj instanceof List) {
            for (Object o : (List<?>) reposObj) {
                if (o instanceof Map) {
                    incoming.add(fromMap((Map<?, ?>) o));
                }
            }
        }
        service.saveRepos(incoming);
        return reposResponse();
    }

    /** Sincroniza uma documentacao (id) ou todas quando id ausente. */
    @PostMapping("/sync")
    public Map<String, Object> sync(@RequestBody(required = false) Map<String, Object> body) {
        String id = body == null ? null : str(body, "id");
        try {
            service.sync(id);
        } catch (Exception e) {
            Map<String, Object> resp = reposResponse();
            resp.put("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            return resp;
        }
        return reposResponse();
    }

    /**
     * Remove uma documentacao. files=true apaga tambem os arquivos locais.
     * O id e "owner/repo"; envia-lo no path (%2F) e rejeitado pelo Tomcat,
     * por isso a forma preferencial e o parametro de query ?id=owner/repo.
     * A rota de path e mantida para compatibilidade com chamadores antigos.
     */
    @DeleteMapping({"/repos", "/repos/{id:.+}"})
    public ResponseEntity<Map<String, Object>> delete(
            @PathVariable(value = "id", required = false) String pathId,
            @RequestParam(value = "id", required = false) String queryId,
            @RequestParam(value = "files", required = false, defaultValue = "false") boolean files) {
        String target = (queryId != null && !queryId.trim().isEmpty()) ? queryId.trim() : pathId;
        if (target == null || target.trim().isEmpty()) {
            Map<String, Object> bad = reposResponse();
            bad.put("error", "Informe o id da documentacao");
            return ResponseEntity.badRequest().body(bad);
        }
        boolean ok = service.remove(target, files);
        Map<String, Object> resp = reposResponse();
        if (!ok) resp.put("error", "Documentacao nao encontrada: " + target);
        return ResponseEntity.ok(resp);
    }

    /**
     * Busca de trechos: lang = linguagem do arquivo, ctx = topicos detectados no
     * projeto (pom.xml, build.gradle, persistence.xml, etc.).
     */
    @GetMapping("/search")
    public Map<String, Object> search(@RequestParam("q") String q,
                                      @RequestParam(value = "lang", required = false) String lang,
                                      @RequestParam(value = "ctx", required = false) String ctx,
                                      @RequestParam(value = "limit", required = false, defaultValue = "5") int limit) {
        List<DocChunk> chunks = service.search(q, lang, DocRepo.parseTopics(ctx), limit);
        Map<String, Object> resp = new LinkedHashMap<String, Object>();
        resp.put("chunks", chunks);
        return resp;
    }

    @GetMapping("/complete")
    public Map<String, Object> complete(@RequestParam("prefix") String prefix,
                                        @RequestParam(value = "lang", required = false) String lang,
                                        @RequestParam(value = "ctx", required = false) String ctx,
                                        @RequestParam(value = "limit", required = false, defaultValue = "10") int limit) {
        List<String> items = service.complete(prefix, lang, DocRepo.parseTopics(ctx), limit);
        Map<String, Object> resp = new LinkedHashMap<String, Object>();
        resp.put("items", items);
        return resp;
    }

    /** Palavras reservadas que possuem documentacao: devolve quais de `words` existem no indice. */
    @GetMapping("/keywords")
    public Map<String, Object> keywords(@RequestParam("lang") String lang,
                                        @RequestParam(value = "ctx", required = false) String ctx,
                                        @RequestParam(value = "words", required = false) String words) {
        java.util.Set<String> vocab = service.vocabulary(lang, DocRepo.parseTopics(ctx));
        List<String> documented = new ArrayList<String>();
        if (words != null) {
            for (String w : words.split(",")) {
                String t = w.trim();
                if (!t.isEmpty() && vocab.contains(t.toLowerCase(java.util.Locale.ROOT))) documented.add(t);
            }
        }
        Map<String, Object> resp = new LinkedHashMap<String, Object>();
        resp.put("language", lang);
        resp.put("documented", documented);
        return resp;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        return service.status();
    }

    private static DocRepo fromMap(Map<?, ?> m) {
        DocRepo r = new DocRepo();
        r.url = m.get("url") == null ? "" : String.valueOf(m.get("url"));
        r.name = m.get("name") == null ? "" : String.valueOf(m.get("name"));
        r.title = m.get("title") == null ? "" : String.valueOf(m.get("title"));
        r.language = m.get("language") == null ? "" : String.valueOf(m.get("language"));
        r.category = m.get("category") == null ? "" : String.valueOf(m.get("category"));
        r.version = m.get("version") == null ? "" : String.valueOf(m.get("version"));
        r.storageKey = m.get("storageKey") == null ? "" : String.valueOf(m.get("storageKey"));
        r.icon = m.get("icon") == null ? "" : String.valueOf(m.get("icon"));
        Object topics = m.get("topics");
        if (topics instanceof List) {
            List<String> list = new ArrayList<String>();
            for (Object o : (List<?>) topics) if (o != null) list.add(String.valueOf(o));
            r.topics = DocRepo.cleanTopics(list);
        } else {
            r.topics = DocRepo.parseTopics(m.get("topics") == null ? "" : String.valueOf(m.get("topics")));
        }
        return r;
    }

    private Map<String, Object> reposResponse() {
        Map<String, Object> resp = new LinkedHashMap<String, Object>();
        resp.put("repos", service.listRepos());
        return resp;
    }

    private static String str(Map<String, Object> body, String key) {
        if (body == null) return "";
        Object v = body.get(key);
        return v == null ? "" : String.valueOf(v).trim();
    }

    private static String firstNonBlank(String a, String b) {
        return a.isEmpty() ? b : a;
    }
}
