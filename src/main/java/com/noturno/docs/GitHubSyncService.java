package com.noturno.docs;

import com.noturno.docs.model.DocRepo;
import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Sincroniza documentacoes a partir de repositorios publicos do GitHub.
 *
 * Estrategia: baixa o "zipball" do repositorio (codeload.github.com) em uma unica
 * requisicao HTTP e extrai apenas os arquivos Markdown (.md), sem exigir git nem
 * executar qualquer codigo do repositorio. A extracao acontece em um diretorio de
 * staging; somente apos sucesso ele substitui a pasta da linguagem, garantindo que
 * uma sincronizacao com falha nao substitua uma documentacao valida.
 */
@Component
public class GitHubSyncService {

    private static final int CONNECT_MS = 15000;
    private static final int READ_MS = 60000;

    private final DocumentationStore store;

    public GitHubSyncService(DocumentationStore store) {
        this.store = store;
    }

    /** Referencia parseada de uma URL do GitHub. */
    public static final class RepoRef {
        public final String owner;
        public final String repo;
        public RepoRef(String owner, String repo) { this.owner = owner; this.repo = repo; }
        public String id() { return owner + "/" + repo; }
    }

    /**
     * Valida e converte uma URL do GitHub em owner/repo.
     * Aceita https://github.com/owner/repo, com ou sem .git, e sufixos (/tree/<branch>).
     * Lanca IllegalArgumentException quando a URL nao e um repositorio GitHub valido.
     */
    public static RepoRef parseUrl(String url) {
        if (url == null || url.trim().isEmpty()) {
            throw new IllegalArgumentException("URL vazia.");
        }
        String u = url.trim();
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            u = "https://" + u;
        }
        String host;
        String path;
        try {
            URL parsed = new URL(u);
            host = parsed.getHost() == null ? "" : parsed.getHost().toLowerCase(java.util.Locale.ROOT);
            path = parsed.getPath() == null ? "" : parsed.getPath();
        } catch (Exception e) {
            throw new IllegalArgumentException("URL invalida: " + url);
        }
        if (!host.equals("github.com") && !host.equals("www.github.com")) {
            throw new IllegalArgumentException("Apenas URLs do github.com sao aceitas: " + url);
        }
        String[] parts = path.split("/");
        java.util.List<String> seg = new java.util.ArrayList<String>();
        for (String p : parts) if (p != null && !p.trim().isEmpty()) seg.add(p.trim());
        if (seg.size() < 2) {
            throw new IllegalArgumentException("URL deve conter owner/repositorio: " + url);
        }
        String owner = seg.get(0);
        String repo = seg.get(1);
        if (repo.endsWith(".git")) repo = repo.substring(0, repo.length() - 4);
        if (owner.isEmpty() || repo.isEmpty()) {
            throw new IllegalArgumentException("URL deve conter owner/repositorio: " + url);
        }
        return new RepoRef(owner, repo);
    }

    /**
     * Baixa e extrai a documentacao do repositorio informado, atualizando os metadados
     * do {@link DocRepo}. Em caso de falha, a documentacao anterior e preservada.
     */
    public void sync(DocRepo repo) throws IOException {
        RepoRef ref = parseUrl(repo.url);
        Path root = store.root();
        Files.createDirectories(root);
        Path tmpZip = root.resolve("." + ref.repo + "-download.zip");

        Path staging = root.resolve(".staging-" + DocumentationStore.sanitizeSlug(repo.language) + "-" + System.nanoTime());
        int mdCount = 0;
        try {
            downloadZipball(ref, tmpZip);
            mdCount = extractMarkdown(tmpZip, staging);
            if (mdCount == 0) {
                throw new IOException("Nenhum arquivo Markdown (.md) encontrado no repositorio.");
            }
            Path dest = store.languageDir(repo.language);
            store.deleteDir(dest);
            Files.createDirectories(dest.getParent());
            try {
                Files.move(staging, dest, StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception moveEx) {
                copyDir(staging, dest);
                store.deleteDir(staging);
            }
            repo.status = "ok";
            repo.fileCount = mdCount;
            repo.lastSync = java.time.OffsetDateTime.now().toString();
            repo.message = mdCount + " arquivo(s) Markdown sincronizado(s)";
        } finally {
            try { Files.deleteIfExists(tmpZip); } catch (Exception ignored) { }
            store.deleteDir(staging);
        }
    }

    /** Baixa o zipball tentando algumas referencias de branch comuns. */
    private void downloadZipball(RepoRef ref, Path target) throws IOException {
        String[] urls = new String[] {
                "https://codeload.github.com/" + ref.owner + "/" + ref.repo + "/zip/HEAD",
                "https://codeload.github.com/" + ref.owner + "/" + ref.repo + "/zip/refs/heads/main",
                "https://codeload.github.com/" + ref.owner + "/" + ref.repo + "/zip/refs/heads/master",
                "https://github.com/" + ref.owner + "/" + ref.repo + "/archive/HEAD.zip"
        };
        IOException last = null;
        for (String url : urls) {
            try {
                download(url, target);
                return;
            } catch (IOException e) {
                last = e;
                // 404 pode indicar branch inexistente: tenta a proxima referencia.
                if (e.getMessage() != null && e.getMessage().indexOf("nao encontrado") >= 0) continue;
                if (e.getMessage() != null && e.getMessage().indexOf("rate limit") >= 0) throw e;
            }
        }
        throw last != null ? last : new IOException("Falha ao baixar o repositorio.");
    }

    private void download(String url, Path target) throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_MS);
            conn.setReadTimeout(READ_MS);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "NoturnoIDE");
            conn.setRequestProperty("Accept", "application/zip, application/octet-stream");
            int status = conn.getResponseCode();
            if (status == 404) {
                throw new IOException("Repositorio nao encontrado (404): " + url);
            }
            if (status == 403) {
                String remaining = conn.getHeaderField("X-RateLimit-Remaining");
                if ("0".equals(remaining)) {
                    throw new IOException("rate limit da API do GitHub atingido. Tente novamente mais tarde.");
                }
                throw new IOException("Acesso negado (403) ao repositorio.");
            }
            if (status < 200 || status >= 300) {
                throw new IOException("Falha no download (HTTP " + status + ").");
            }
            InputStream in = new BufferedInputStream(conn.getInputStream());
            try (FileOutputStream out = new FileOutputStream(target.toFile())) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            } finally {
                try { in.close(); } catch (Exception ignored) { }
            }
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Erro de conexao: " + e.getMessage(), e);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Extrai somente .md/.markdown do zip, descartando o primeiro segmento (repo-branch/). */
    private int extractMarkdown(Path zip, Path staging) throws IOException {
        Files.createDirectories(staging);
        int count = 0;
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(Files.newInputStream(zip)))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String name = entry.getName().replace('\\', '/');
                String lower = name.toLowerCase(java.util.Locale.ROOT);
                if (!(lower.endsWith(".md") || lower.endsWith(".markdown"))) continue;
                int slash = name.indexOf('/');
                String rel = slash >= 0 ? name.substring(slash + 1) : name;
                if (rel.trim().isEmpty()) continue;
                Path target = staging.resolve(rel).normalize();
                if (!target.startsWith(staging)) continue; // protecao contra path traversal
                Files.createDirectories(target.getParent());
                Files.copy(zis, target, StandardCopyOption.REPLACE_EXISTING);
                count++;
            }
        }
        return count;
    }

    private void copyDir(Path src, Path dest) throws IOException {
        Files.createDirectories(dest);
        Files.walk(src).forEach(p -> {
            try {
                Path rel = src.relativize(p);
                Path out = dest.resolve(rel.toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(out);
                } else {
                    Files.createDirectories(out.getParent());
                    Files.copy(p, out, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (Exception ignored) { }
        });
    }
}
