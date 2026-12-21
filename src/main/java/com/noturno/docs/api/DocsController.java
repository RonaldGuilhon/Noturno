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

    /** Cadastra uma URL e sincroniza em seguida. */
    @PostMapping("/repos")
    public Map<String, Object> addRepo(@RequestBody Map<String, Object> body) {
        String url = str(body, "url");
        String name = str(body, "name");
        Map<String, Object> resp = new LinkedHashMap<String, Object>();
        try {
            DocRepo repo = service.addAndSync(url, name);
            resp.put("repo", repo);
            resp.put("error", null);
        } catch (Exception e) {
            resp.put("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
        resp.putAll(reposResponse());
        return resp;
    }

    /** Salva a lista de URLs informada (sem sincronizar). */
    @PostMapping("/repos/save")
    public Map<String, Object> saveRepos(@RequestBody Map<String, Object> body) {
        List<DocRepo> incoming = new ArrayList<DocRepo>();
        Object reposObj = body == null ? null : body.get("repos");
        if (reposObj instanceof List) {
            for (Object o : (List<?>) reposObj) {
                if (o instanceof Map) {
                    Map<?, ?> m = (Map<?, ?>) o;
                    DocRepo r = new DocRepo();
                    r.url = m.get("url") == null ? "" : String.valueOf(m.get("url"));
                    r.name = m.get("name") == null ? "" : String.valueOf(m.get("name"));
                    incoming.add(r);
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

    /** Remove uma documentacao. files=true apaga tambem os arquivos locais. */
    @DeleteMapping("/repos/{id}")
    public ResponseEntity<Map<String, Object>> delete(@PathVariable("id") String id,
                                                      @RequestParam(value = "files", required = false, defaultValue = "false") boolean files) {
        boolean ok = service.remove(id, files);
        Map<String, Object> resp = reposResponse();
        if (!ok) resp.put("error", "Documentacao nao encontrada: " + id);
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/search")
    public Map<String, Object> search(@RequestParam("q") String q,
                                      @RequestParam(value = "lang", required = false) String lang,
                                      @RequestParam(value = "limit", required = false, defaultValue = "5") int limit) {
        List<DocChunk> chunks = service.search(q, lang, limit);
        Map<String, Object> resp = new LinkedHashMap<String, Object>();
        resp.put("chunks", chunks);
        return resp;
    }

    @GetMapping("/complete")
    public Map<String, Object> complete(@RequestParam("prefix") String prefix,
                                        @RequestParam(value = "lang", required = false) String lang,
                                        @RequestParam(value = "limit", required = false, defaultValue = "10") int limit) {
        List<String> items = service.complete(prefix, lang, limit);
        Map<String, Object> resp = new LinkedHashMap<String, Object>();
        resp.put("items", items);
        return resp;
    }

    /** Palavras reservadas que possuem documentacao: devolve quais de `words` existem no indice. */
    @GetMapping("/keywords")
    public Map<String, Object> keywords(@RequestParam("lang") String lang,
                                        @RequestParam(value = "words", required = false) String words) {
        java.util.Set<String> vocab = service.vocabulary(lang);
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
}
