package com.noturno.docs;

import com.noturno.docs.model.DocChunk;
import com.noturno.docs.model.DocRepo;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Indexa o conteudo Markdown das documentacoes baixadas e oferece recuperacao de
 * trechos relevantes (base para Tooltip, Autocomplete e RAG da IA).
 *
 * O indice atual e lexical (tokens ponderados por frequencia e posicao), mantendo os
 * chunks completos em disco para permitir, futuramente, indexacao semantica/embeddings.
 */
@Component
public class DocumentationIndex {

    private static final int MAX_CHUNK_CHARS = 1800;
    private static final int MAX_TERMS_PER_LANG = 4000;
    /** Incrementar quando o algoritmo de indexacao mudar: forca reconstrucao automatica do indice. */
    private static final int INDEX_VERSION = 2;
    private static final Pattern HEADING = Pattern.compile("^\\s{0,3}(#{1,6})\\s+(.*)$");
    private static final Pattern FENCE = Pattern.compile("^\\s*(```|~~~).*$");
    private static final Pattern INLINE_CODE = Pattern.compile("`([A-Za-z_][A-Za-z0-9_.]{1,})`");
    private static final Pattern CAMEL = Pattern.compile("[A-Z][A-Za-z0-9_]{2,}");
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{1,}");
    private static final Pattern WORD = Pattern.compile("[a-z_][a-z0-9_]*");
    /** Titulos de sumario/indice: sao listas de links, casam com quase tudo e nao sao conteudo util. */
    private static final Pattern TOC_HEADING = Pattern.compile(
            "^\\s*(sum[aá]rio|[ií]ndice|table of contents|contents|toc)\\s*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Set<String> STOPWORDS = new HashSet<String>(Arrays.asList(
            "the","and","for","are","but","not","you","all","any","can","her","was","one","our","out",
            "que","para","como","com","uma","dos","das","por","mais","este","esta","isso","sao","nao",
            "seu","sua","pode","ser","tem","aos","pelo","pela","exemplo","tambem","quando","onde",
            "usar","using","use","example","file","arquivo","code","codigo","value","valor",
            "java","jdk","jvm","jre","ide","cli","api","json","xml","yaml","http","https","html",
            "css","sql","utf","lts","vm","os","io","url","uri"));

    /** Estrutura persistida em index.json. */
    public static class IndexData {
        public int version = INDEX_VERSION;
        public Map<String, List<DocChunk>> chunks = new LinkedHashMap<String, List<DocChunk>>();
        public Map<String, List<String>> terms = new LinkedHashMap<String, List<String>>();
        public String builtAt;
    }

    private final DocumentationStore store;
    private volatile IndexData data;

    public DocumentationIndex(DocumentationStore store) {
        this.store = store;
    }

    private synchronized IndexData data() {
        if (data == null) {
            IndexData loaded = store.readIndex(IndexData.class);
            data = loaded == null ? new IndexData() : loaded;
            if (data.version != INDEX_VERSION) {
                // Indice em formato antigo: reconstroi a partir do catalogo ja cadastrado.
                rebuild(store.loadCatalog());
            }
        }
        return data;
    }

    /** (Re)constroi o indice a partir dos repositorios cadastrados. */
    public synchronized IndexData rebuild(List<DocRepo> repos) {
        IndexData fresh = new IndexData();
        if (repos != null) {
            for (DocRepo repo : repos) {
                if (repo == null || repo.language == null || repo.language.trim().isEmpty()) continue;
                String lang = DocumentationStore.sanitizeSlug(repo.language);
                Path dir = store.languageDir(lang);
                if (!Files.isDirectory(dir)) continue;
                List<DocChunk> chunks = indexDir(lang, dir);
                fresh.chunks.put(lang, chunks);
                fresh.terms.put(lang, collectTerms(chunks));
            }
        }
        fresh.builtAt = java.time.OffsetDateTime.now().toString();
        data = fresh;
        store.writeIndex(fresh);
        return fresh;
    }

    /** (Re)constroi apenas uma linguagem, preservando as demais. */
    public synchronized void rebuildLanguage(String language) {
        IndexData current = data();
        String lang = DocumentationStore.sanitizeSlug(language);
        Path dir = store.languageDir(lang);
        List<DocChunk> chunks = Files.isDirectory(dir) ? indexDir(lang, dir) : new ArrayList<DocChunk>();
        current.chunks.put(lang, chunks);
        current.terms.put(lang, collectTerms(chunks));
        current.builtAt = java.time.OffsetDateTime.now().toString();
        store.writeIndex(current);
    }

    public synchronized void removeLanguage(String language) {
        IndexData current = data();
        String lang = DocumentationStore.sanitizeSlug(language);
        current.chunks.remove(lang);
        current.terms.remove(lang);
        store.writeIndex(current);
    }

    public boolean hasLanguage(String language) {
        return data().chunks.containsKey(DocumentationStore.sanitizeSlug(language));
    }

    /** Trechos relevantes para uma consulta, opcionalmente restrito a uma linguagem. */
    public List<DocChunk> search(String query, String language, int limit) {
        IndexData d = data();
        if (query == null || query.trim().isEmpty() || limit <= 0) return new ArrayList<DocChunk>();
        Set<String> tokens = tokenize(query);
        if (tokens.isEmpty()) return new ArrayList<DocChunk>();

        List<String> langs = languageFamily(language, d.chunks.keySet());

        List<Scored> scored = new ArrayList<Scored>();
        for (String lang : langs) {
            List<DocChunk> chunks = d.chunks.get(lang);
            if (chunks == null) continue;
            for (DocChunk c : chunks) {
                double score = scoreChunk(c, tokens);
                if (score > 0) scored.add(new Scored(score, c));
            }
        }
        Collections.sort(scored, (a, b) -> Double.compare(b.score, a.score));
        List<DocChunk> out = new ArrayList<DocChunk>();
        for (int i = 0; i < scored.size() && out.size() < limit; i++) {
            out.add(scored.get(i).chunk);
        }
        return out;
    }

    /**
     * Slugs de documentacao que atendem a uma linguagem: o slug exato e variantes com
     * sufixo separado (java -> java-8, java_17, java.docs). O separador e obrigatorio
     * para que "java" nunca traga "javascript". Sem linguagem, usa tudo que esta indexado.
     */
    private static List<String> languageFamily(String language, Set<String> available) {
        List<String> out = new ArrayList<String>();
        if (available == null) return out;
        if (language == null || language.trim().isEmpty()) {
            out.addAll(available);
            return out;
        }
        String base = DocumentationStore.sanitizeSlug(language);
        for (String slug : available) {
            if (slug == null) continue;
            if (slug.equals(base) || slug.startsWith(base + "-")
                    || slug.startsWith(base + "_") || slug.startsWith(base + ".")) {
                out.add(slug);
            }
        }
        return out;
    }

    /** Vocabulario (palavras em minusculo) presente na documentacao de uma linguagem. */
    public Set<String> vocabulary(String language) {
        IndexData d = data();
        Set<String> out = new HashSet<String>();
        for (String lang : languageFamily(language, d.chunks.keySet())) {
            List<DocChunk> chunks = d.chunks.get(lang);
            if (chunks == null) continue;
            for (DocChunk c : chunks) {
                String text = ((c.heading == null ? "" : c.heading) + " " + (c.text == null ? "" : c.text))
                        .toLowerCase(Locale.ROOT);
                Matcher m = WORD.matcher(text);
                while (m.find()) out.add(m.group());
            }
        }
        return out;
    }

    /** Sugestoes de simbolos/termos para autocomplete por prefixo. */
    public List<String> complete(String prefix, String language, int limit) {
        IndexData d = data();
        if (prefix == null || prefix.length() < 2 || limit <= 0) return new ArrayList<String>();
        String p = prefix.toLowerCase(Locale.ROOT);
        List<String> langs = languageFamily(language, d.terms.keySet());
        LinkedHashSet<String> out = new LinkedHashSet<String>();
        for (String lang : langs) {
            List<String> terms = d.terms.get(lang);
            if (terms == null) continue;
            for (String t : terms) {
                if (t.toLowerCase(Locale.ROOT).startsWith(p)) {
                    out.add(t);
                    if (out.size() >= limit) return new ArrayList<String>(out);
                }
            }
        }
        return new ArrayList<String>(out);
    }

    private double scoreChunk(DocChunk c, Set<String> tokens) {
        String text = c.text == null ? "" : c.text;
        String flat = text.toLowerCase(Locale.ROOT);
        String heading = c.heading == null ? "" : c.heading.toLowerCase(Locale.ROOT);
        double score = 0;
        for (String t : tokens) {
            String lt = t.toLowerCase(Locale.ROOT);
            int inHeading = countOccurrences(heading, lt);
            if (inHeading > 0) score += 6.0 * inHeading;
            int inText = countOccurrences(flat, lt);
            if (inText > 0) score += Math.min(3.0, inText) * 1.0;
        }
        // Sumarios/indices (listas de links) casam com quase qualquer termo e nao trazem conteudo:
        // reduzem drasticamente o score para nunca competir com as secoes reais.
        if (TOC_HEADING.matcher(heading).matches() || isLinkListing(text)) score *= 0.15;
        return score;
    }

    /** Verdadeiro quando o trecho e predominantemente uma lista de links (ex.: sumario/indice). */
    private static boolean isLinkListing(String text) {
        if (text == null || text.isEmpty()) return false;
        String[] lines = text.split("\n");
        int total = 0, withLink = 0;
        for (String ln : lines) {
            String s = ln.trim();
            if (s.isEmpty()) continue;
            total++;
            if (s.contains("](") || s.contains("](#") || s.matches(".*\\[[^\\]]+\\]\\([^)]*\\).*")) withLink++;
        }
        return total >= 5 && withLink * 10 >= total * 6; // >= 60% das linhas sao links
    }

    private static int countOccurrences(String haystack, String needle) {
        if (haystack == null || needle == null || needle.isEmpty()) return 0;
        int count = 0, idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
            if (count > 50) break;
        }
        return count;
    }

    private List<DocChunk> indexDir(String lang, Path dir) {
        List<DocChunk> chunks = new ArrayList<DocChunk>();
        List<Path> files = new ArrayList<Path>();
        try (Stream<Path> walk = Files.walk(dir)) {
            files = walk.filter(Files::isRegularFile)
                    .filter(p -> {
                        String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
                        return n.endsWith(".md") || n.endsWith(".markdown");
                    })
                    .collect(Collectors.toList());
        } catch (Exception ignored) { }

        for (Path f : files) {
            String rel;
            try { rel = dir.relativize(f).toString().replace('\\', '/'); } catch (Exception e) { rel = f.getFileName().toString(); }
            String content;
            try { content = new String(Files.readAllBytes(f), StandardCharsets.UTF_8); }
            catch (Exception e) { continue; }
            chunks.addAll(splitIntoChunks(lang, rel, content));
        }
        return chunks;
    }

    private List<DocChunk> splitIntoChunks(String lang, String file, String content) {
        List<DocChunk> chunks = new ArrayList<DocChunk>();
        String[] lines = content.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        StringBuilder buf = new StringBuilder();
        String heading = file;
        int ordinal = 0;
        boolean inFence = false;
        for (String line : lines) {
            if (FENCE.matcher(line).matches()) {
                // Dentro de blocos de codigo nao ha titulos: apenas alterna o estado da cerca.
                inFence = !inFence;
                buf.append(line).append('\n');
            } else {
                Matcher m = inFence ? null : HEADING.matcher(line);
                if (m != null && m.matches()) {
                    if (buf.toString().trim().length() > 0) {
                        chunks.add(new DocChunk(lang + "|" + file + "#" + ordinal, lang, file, heading, buf.toString().trim()));
                        ordinal++;
                        buf.setLength(0);
                    }
                    heading = m.group(2).trim();
                    buf.append(line).append('\n');
                } else {
                    buf.append(line).append('\n');
                }
            }
            if (buf.length() > MAX_CHUNK_CHARS) {
                chunks.add(new DocChunk(lang + "|" + file + "#" + ordinal, lang, file, heading, buf.toString().trim()));
                ordinal++;
                buf.setLength(0);
            }
        }
        if (buf.toString().trim().length() > 0) {
            chunks.add(new DocChunk(lang + "|" + file + "#" + ordinal, lang, file, heading, buf.toString().trim()));
        }
        return chunks;
    }

    private List<String> collectTerms(List<DocChunk> chunks) {
        LinkedHashSet<String> terms = new LinkedHashSet<String>();
        // 1a passada: titulos e identificadores em `code` (termos de maior sinal para autocomplete).
        for (DocChunk c : chunks) {
            if (c.text != null && isLinkListing(c.text)) continue; // sumarios nao geram termos
            if (c.heading != null) {
                for (String w : c.heading.split("[^A-Za-z0-9_.]+")) addTerm(terms, w);
            }
            Matcher ic = INLINE_CODE.matcher(c.text == null ? "" : c.text);
            while (ic.find()) addTerm(terms, ic.group(1));
            if (terms.size() > MAX_TERMS_PER_LANG) break;
        }
        // 2a passada: identificadores CamelCase na prosa (classes/metodos), como complemento.
        for (DocChunk c : chunks) {
            if (c.text != null && isLinkListing(c.text)) continue;
            Matcher cm = CAMEL.matcher(c.text == null ? "" : c.text);
            while (cm.find()) addTerm(terms, cm.group());
            if (terms.size() > MAX_TERMS_PER_LANG) break;
        }
        List<String> out = new ArrayList<String>(terms);
        if (out.size() > MAX_TERMS_PER_LANG) out = out.subList(0, MAX_TERMS_PER_LANG);
        return out;
    }

    /** Adiciona um termo de autocomplete, descartando ruido (stopwords, siglas curtas, tokens curtos). */
    private static void addTerm(LinkedHashSet<String> terms, String w) {
        if (w == null) return;
        String t = w.trim();
        if (t.length() < 3) return;
        if (!t.matches("[A-Za-z_][A-Za-z0-9_.]*")) return; // apenas identificadores
        if (STOPWORDS.contains(t.toLowerCase(Locale.ROOT))) return;
        if (t.equals(t.toUpperCase(Locale.ROOT)) && t.length() <= 3) return; // siglas curtas (JDK, JVM, API...)
        terms.add(t);
    }

    private Set<String> tokenize(String q) {
        Set<String> tokens = new HashSet<String>();
        Matcher m = TOKEN.matcher(q);
        while (m.find()) {
            String t = m.group();
            // 2 caracteres: cobre palavras curtas da linguagem (if, do, in, is...).
            // O titulo exato vale 6 pontos, bem acima do ruido de substring no texto.
            if (t.length() >= 2 && !STOPWORDS.contains(t.toLowerCase(Locale.ROOT))) tokens.add(t);
        }
        return tokens;
    }

    private static final class Scored {
        final double score;
        final DocChunk chunk;
        Scored(double score, DocChunk chunk) { this.score = score; this.chunk = chunk; }
    }
}
