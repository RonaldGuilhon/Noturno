package com.noturno.docs;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.noturno.docs.model.DocRepo;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Armazenamento local das documentacoes: catalogo de repositorios + arquivos .md
 * organizados por linguagem. Fica fora do codigo-fonte da IDE (docs.root, padrao
 * ./data/documentation).
 */
@Component
public class DocumentationStore {

    private final ObjectMapper mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    private final Path root;

    public DocumentationStore(@Value("${docs.root:data/documentation}") String docsRoot) {
        this.root = resolveRoot(docsRoot);
    }

    /**
     * Resolve a raiz das documentacoes. Caminhos relativos sao ancorados em um diretorio
     * estavel do usuario (~/.noturno), nunca no diretorio de trabalho do processo: caso
     * contrario o catalogo acabaria em pastas volateis (ex.: target/) e sumiria ao limpar o build.
     */
    private static Path resolveRoot(String docsRoot) {
        String v = (docsRoot == null || docsRoot.trim().isEmpty()) ? "data/documentation" : docsRoot.trim();
        Path p = Paths.get(v);
        if (!p.isAbsolute()) {
            String home = System.getProperty("user.home", ".");
            p = Paths.get(home, ".noturno").resolve(v);
        }
        return p.toAbsolutePath().normalize();
    }

    public Path root() {
        return root;
    }

    /** Diretorio base de um slug, garantindo que fique dentro de root. */
    public Path languageDir(String language) {
        Path dir = root.resolve(sanitizeSlug(language)).normalize();
        if (!dir.startsWith(root)) {
            throw new IllegalArgumentException("Linguagem invalida: " + language);
        }
        return dir;
    }

    /** Diretorio exclusivo da fonte (por storageKey/scopeKey), sem colidir com outras fontes. */
    public Path repoDir(DocRepo repo) {
        if (repo == null) throw new IllegalArgumentException("Repositorio nulo");
        return languageDir(repo.scopeKey());
    }

    /**
     * Migra os .md de uma pasta legada (<language>) para a pasta propria da fonte,
     * quando o storageKey foi atribuido posteriormente. Nao apaga a origem se o
     * destino ja existir (evita sobrescrever dados mais recentes).
     */
    public synchronized void migrateRepoDir(DocRepo repo) {
        if (repo == null || repo.storageKey == null || repo.storageKey.trim().isEmpty()) return;
        String legacy = sanitizeSlug(repo.language);
        String target = repo.scopeKey();
        if (legacy.isEmpty() || legacy.equals(target)) return;
        Path from = languageDir(legacy);
        Path to = languageDir(target);
        if (!Files.isDirectory(from) || Files.exists(to)) return;
        try {
            Files.createDirectories(to.getParent());
            Files.move(from, to);
        } catch (Exception e) {
            try { copyDirContents(from, to); } catch (Exception ignored) { }
        }
    }

    private void copyDirContents(Path from, Path to) throws Exception {
        Files.createDirectories(to);
        try (java.util.stream.Stream<Path> walk = Files.walk(from)) {
            for (Path p : (Iterable<Path>) walk::iterator) {
                Path rel = from.relativize(p);
                Path out = to.resolve(rel.toString());
                if (Files.isDirectory(p)) Files.createDirectories(out);
                else Files.copy(p, out, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private Path catalogFile() {
        return root.resolve("catalog.json");
    }

    private Path indexFile() {
        return root.resolve("index.json");
    }

    public Path indexFileRef() {
        return indexFile();
    }

    private synchronized void ensureRoot() {
        try { Files.createDirectories(root); } catch (Exception ignored) { }
    }

    public synchronized List<DocRepo> loadCatalog() {
        ensureRoot();
        File f = catalogFile().toFile();
        if (!f.exists()) return new ArrayList<DocRepo>();
        try {
            DocRepo[] arr = mapper.readValue(f, DocRepo[].class);
            List<DocRepo> list = new ArrayList<DocRepo>();
            if (arr != null) for (DocRepo r : arr) list.add(r);
            return list;
        } catch (Exception e) {
            return new ArrayList<DocRepo>();
        }
    }

    public synchronized void saveCatalog(List<DocRepo> repos) {
        ensureRoot();
        writeJson(catalogFile(), repos == null ? new ArrayList<DocRepo>() : repos);
    }

    public synchronized DocRepo findById(String id) {
        if (id == null) return null;
        for (DocRepo r : loadCatalog()) {
            if (id.equals(r.id)) return r;
        }
        return null;
    }

    /** Adiciona ou substitui (por id) um repositorio no catalogo. */
    public synchronized void upsert(DocRepo repo) {
        List<DocRepo> list = loadCatalog();
        boolean found = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id != null && list.get(i).id.equals(repo.id)) {
                list.set(i, repo);
                found = true;
                break;
            }
        }
        if (!found) list.add(repo);
        writeJson(catalogFile(), list);
    }

    /**
     * Remove um repositorio do catalogo. Quando deleteFiles=true, apaga os .md
     * correspondentes da pasta da linguagem (sem afetar os demais repositorios,
     * pois cada linguagem possui sua propria pasta).
     */
    public synchronized boolean remove(String id, boolean deleteFiles) {
        List<DocRepo> list = loadCatalog();
        DocRepo removed = null;
        List<DocRepo> kept = new ArrayList<DocRepo>();
        for (DocRepo r : list) {
            if (id != null && id.equals(r.id)) {
                removed = r;
            } else {
                kept.add(r);
            }
        }
        if (removed == null) return false;
        writeJson(catalogFile(), kept);
        if (deleteFiles) {
            // Cada fonte tem sua propria pasta; nao remove pasta compartilhada.
            deleteDir(repoDir(removed));
        }
        return true;
    }

    public void deleteDir(Path dir) {
        if (dir == null) return;
        try {
            if (!Files.exists(dir)) return;
            Files.walk(dir)
                    .sorted(java.util.Comparator.reverseOrder())
                    .forEach(p -> { try { Files.deleteIfExists(p); } catch (Exception ignored) { } });
        } catch (Exception ignored) { }
    }

    public synchronized void writeIndex(Object indexModel) {
        ensureRoot();
        writeJson(indexFile(), indexModel);
    }

    public synchronized <T> T readIndex(Class<T> type) {
        File f = indexFile().toFile();
        if (!f.exists()) return null;
        try { return mapper.readValue(f, type); } catch (Exception e) { return null; }
    }

    public ObjectMapper mapper() {
        return mapper;
    }

    /** Escrita atomica (arquivo .tmp + move) para nao corromper o catalogo/indice. */
    private void writeJson(Path target, Object value) {
        try {
            Files.createDirectories(target.getParent());
            Path tmp = target.resolveSibling(target.getFileName().toString() + ".tmp");
            mapper.writeValue(tmp.toFile(), value);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception moveEx) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            throw new RuntimeException("Falha ao gravar " + target + ": " + e.getMessage(), e);
        }
    }

    public static String sanitizeSlug(String s) {
        if (s == null) return "";
        String t = s.trim().toLowerCase(java.util.Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '_') {
                sb.append(c);
            } else if (c == '/') {
                sb.append("__");
            } else if (c == ' ' || c == '.') {
                sb.append('-');
            }
        }
        return sb.toString();
    }
}
