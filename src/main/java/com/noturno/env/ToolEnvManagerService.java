package com.noturno.env;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Service
public class ToolEnvManagerService {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final Path configFile;
    private final Path backupDir;
    private final Path toolsDir;
    private final Map<String, InstallJob> installJobs = new ConcurrentHashMap<String, InstallJob>();

    public static class InstallJob {
        public volatile String id;
        public volatile String tool;
        public volatile String version;
        public volatile String status = "RUNNING"; // RUNNING|DONE|ERROR
        public volatile String message = "";
        public volatile int percent = 0;
        public volatile String installedPath;
        public volatile String log = "";
    }

    public ToolEnvManagerService() {
        String home = System.getProperty("user.home");
        Path base = Paths.get(home, ".noturno");
        this.configFile = base.resolve("tools-env.json");
        this.backupDir = base.resolve("backups");
        this.toolsDir = base.resolve("tools");
    }

    public static class Spec {
        public final String tool;
        public final String homeEnv;
        public final String exeName; // e.g. mvn.cmd or asadmin.bat
        public final String versionArg;
        public final List<String> roots;
        public Spec(String tool, String homeEnv, String exeName, String versionArg, List<String> roots) {
            this.tool = tool; this.homeEnv = homeEnv; this.exeName = exeName; this.versionArg = versionArg; this.roots = roots;
        }
    }

    public Spec mavenSpec() {
        List<String> roots = new ArrayList<String>();
        String pf = System.getenv("ProgramFiles");
        String pf86 = System.getenv("ProgramFiles(x86)");
        String home = System.getProperty("user.home");
        if (!isBlank(pf)) { roots.add(new File(pf, "Maven").getAbsolutePath()); roots.add(new File(pf, "Apache\\Maven").getAbsolutePath()); }
        if (!isBlank(pf86)) { roots.add(new File(pf86, "Maven").getAbsolutePath()); }
        roots.add("C:\\Maven"); roots.add("C:\\apache-maven"); roots.add("C:\\Program Files\\Maven");
        roots.add(new File(home, "maven").getAbsolutePath());
        roots.add(new File(home, "tools\\maven").getAbsolutePath());
        return new Spec("maven", "MAVEN_HOME", "mvn.cmd", "-v", roots);
    }

    public Spec glassfishSpec() {
        List<String> roots = new ArrayList<String>();
        String pf = System.getenv("ProgramFiles");
        String home = System.getProperty("user.home");
        if (!isBlank(pf)) roots.add(new File(pf, "glassfish").getAbsolutePath());
        roots.add("C:\\glassfish"); roots.add("C:\\glassfish5"); roots.add("C:\\glassfish6"); roots.add("C:\\glassfish7");
        roots.add(new File(home, "glassfish").getAbsolutePath());
        return new Spec("glassfish", "GLASSFISH_HOME", "asadmin.bat", "version", roots);
    }

    public Spec spec(String tool) {
        if ("maven".equalsIgnoreCase(tool)) return mavenSpec();
        if ("glassfish".equalsIgnoreCase(tool)) return glassfishSpec();
        throw new IllegalArgumentException("Ferramenta desconhecida: " + tool);
    }

    public synchronized ToolStatus status(String tool, String workspaceRoot) {
        Spec sp = spec(tool);
        ToolStatus s = new ToolStatus();
        s.setTool(sp.tool);
        s.setEnvHomeName(sp.homeEnv);
        String winHome = firstNonBlank(readWindowsUserEnv(sp.homeEnv), readWindowsMachineEnv(sp.homeEnv));
        s.setWindowsHome(winHome);
        Config cfg = loadConfig();
        ToolCfg tc = cfg.tools.get(sp.tool);
        if (tc == null) tc = new ToolCfg();
        s.setNoturnoHome(tc.noturnoHome);
        if (!isBlank(workspaceRoot) && tc.projectHomes != null) s.setProjectHome(tc.projectHomes.get(normalizePath(workspaceRoot)));
        s.setActiveExe(which(exeBase(sp)));
        if ("glassfish".equals(sp.tool)) {
            String vl = runVersionLineArgs(exeBase(sp), new String[]{"version", "--local"});
            if (isBlank(vl) || vl.toLowerCase(Locale.ROOT).contains("could not be obtained")) vl = "";
            s.setVersionLine(vl);
        } else {
            s.setVersionLine(runVersionLine(exeBase(sp), sp.versionArg));
        }
        List<ToolInstallation> list = scan(sp);
        String effectiveProject = s.getProjectHome();
        String winHomeNorm = normalizePath(winHome);
        boolean anyWinHomeMatch = false;
        for (ToolInstallation it : list) {
            String p = normalizePath(it.getPath());
            if (!isBlank(winHomeNorm) && p.equalsIgnoreCase(winHomeNorm)) { anyWinHomeMatch = true; break; }
        }
        for (ToolInstallation it : list) {
            String p = normalizePath(it.getPath());
            boolean byWinHome = !isBlank(winHomeNorm) && p.equalsIgnoreCase(winHomeNorm);
            // Prioriza o HOME efetivo do Windows (Usuário; fallback Sistema), sem heurística ambígua.
            it.setActiveWindows(byWinHome);
            it.setActiveNoturno(!isBlank(tc.noturnoHome) && p.equalsIgnoreCase(normalizePath(tc.noturnoHome)));
            it.setActiveProject(!isBlank(effectiveProject) && p.equalsIgnoreCase(normalizePath(effectiveProject)));
        }
        s.setInstallations(list);
        if (isBlank(winHome)) s.getWarnings().add(sp.homeEnv + " nao definido no Windows.");
        if (isBlank(s.getActiveExe())) s.getWarnings().add(exeBase(sp) + " nao encontrado no PATH atual.");
        return s;
    }

    public synchronized List<ToolInstallation> scan(Spec sp) {
        Map<String, ToolInstallation> byPath = new LinkedHashMap<String, ToolInstallation>();
        for (String root : sp.roots) collectFromRoot(new File(root), sp, byPath, "scan");
        // also scan Program Files for matching folder names (e.g. glassfish-4.1.1, apache-maven-3.9.5)
        String pf = System.getenv("ProgramFiles");
        String pf86 = System.getenv("ProgramFiles(x86)");
        if (!isBlank(pf)) collectMatchingFrom(new File(pf), sp, byPath, "scan");
        if (!isBlank(pf86)) collectMatchingFrom(new File(pf86), sp, byPath, "scan");
        collectMatchingFrom(new File("C:\\"), sp, byPath, "scan");
        // env homes
        addCandidate(new File(readWindowsUserEnv(sp.homeEnv)), sp, byPath, sp.homeEnv + " (usuario)");
        addCandidate(new File(readWindowsMachineEnv(sp.homeEnv)), sp, byPath, sp.homeEnv + " (sistema)");
        addCandidate(new File(safe(System.getenv(sp.homeEnv))), sp, byPath, sp.homeEnv);
        // PATH exe
        String exe = which(exeBase(sp));
        if (!isBlank(exe)) {
            File f = new File(exe);
            File bin = f.getParentFile();
            if (bin != null && "bin".equalsIgnoreCase(bin.getName())) addCandidate(bin.getParentFile(), sp, byPath, "PATH");
        }
        // config
        Config cfg = loadConfig(); ToolCfg tc = cfg.tools.get(sp.tool);
        if (tc != null) {
            if (!isBlank(tc.noturnoHome)) addCandidate(new File(tc.noturnoHome), sp, byPath, "noturno");
            if (tc.projectHomes != null) for (String v : tc.projectHomes.values()) addCandidate(new File(v), sp, byPath, "projeto");
        }
        List<ToolInstallation> list = new ArrayList<ToolInstallation>(byPath.values());
        Collections.sort(list, new Comparator<ToolInstallation>() { public int compare(ToolInstallation a, ToolInstallation b) { return safe(b.getVersion()).compareToIgnoreCase(safe(a.getVersion())); } });
        return list;
    }

    private void collectFromRoot(File root, Spec sp, Map<String, ToolInstallation> byPath, String source) {
        if (root == null || !root.isDirectory()) return;
        boolean rootValid = isToolHome(root, sp);
        addCandidate(root, sp, byPath, source);
        // if root is already a valid install home, don't treat its internal subdirs as separate installs
        if (rootValid) return;
        File[] kids = root.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (k == null || !k.isDirectory()) continue;
            boolean kidValid = isToolHome(k, sp);
            addCandidate(k, sp, byPath, source);
            if (kidValid) continue; // avoid adding nested internal dirs of a valid install
            File[] grand = k.listFiles();
            if (grand != null) for (File g : grand) addCandidate(g, sp, byPath, source);
        }
    }

    private void collectMatchingFrom(File base, Spec sp, Map<String, ToolInstallation> byPath, String source) {
        if (base == null || !base.isDirectory()) return;
        File[] kids = base.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (k == null || !k.isDirectory()) continue;
            String name = k.getName().toLowerCase(Locale.ROOT);
            boolean match = false;
            if ("maven".equals(sp.tool)) match = name.contains("maven");
            else if ("glassfish".equals(sp.tool)) match = name.contains("glassfish") || name.contains("payara");
            if (!match) continue;
            boolean rootValid = isToolHome(k, sp);
            if (rootValid) {
                addCandidate(k, sp, byPath, source);
            } else {
                // only probe nested glassfish dir when root itself is not a valid home
                File nested = new File(k, "glassfish");
                if (nested.isDirectory()) addCandidate(nested, sp, byPath, source);
                File[] grand = k.listFiles();
                if (grand != null) for (File g : grand) addCandidate(g, sp, byPath, source);
            }
        }
    }

    private void addCandidate(File dir, Spec sp, Map<String, ToolInstallation> byPath, String source) {
        if (!isToolHome(dir, sp)) return;
        String key = normalizePath(dir.getAbsolutePath()).toLowerCase(Locale.ROOT);
        if (byPath.containsKey(key)) return;
        ToolInstallation it = new ToolInstallation();
        it.setId(normalizePath(dir.getAbsolutePath()));
        it.setPath(dir.getAbsolutePath());
        File exe = findExe(dir, sp);
        it.setExe(exe == null ? null : exe.getAbsolutePath());
        it.setVersion(readVersion(dir, sp));
        it.setName(buildName(sp, it.getVersion(), dir.getName()));
        it.setSource(source);
        byPath.put(key, it);
    }

    private boolean isToolHome(File dir, Spec sp) {
        return dir != null && dir.isDirectory() && findExe(dir, sp) != null;
    }

    private File findExe(File dir, Spec sp) {
        if (dir == null) return null;
        File bin = new File(dir, "bin");
        File a = new File(bin, sp.exeName);
        if (a.isFile()) return a;
        String noCmd = sp.exeName.replace(".cmd", "").replace(".bat", "");
        File b = new File(bin, noCmd);
        if (b.isFile()) return b;
        if ("maven".equals(sp.tool)) { File c = new File(bin, "mvn"); if (c.isFile()) return c; }
        if ("glassfish".equals(sp.tool)) { File c = new File(bin, "asadmin"); if (c.isFile()) return c; }
        return null;
    }

    private String readVersion(File dir, Spec sp) {
        // try release/README/version hints quickly
        if ("glassfish".equals(sp.tool)) {
            String v = readGlassFishVersion(dir);
            if (!isBlank(v)) return v;
        }
        if ("maven".equals(sp.tool)) {
            String v = readMavenVersion(dir);
            if (!isBlank(v)) return v;
        }
        // fallback to running exe (avoid server-contacting commands)
        File exe = findExe(dir, sp);
        if (exe != null) {
            String line;
            if ("glassfish".equals(sp.tool)) {
                line = runVersionLineArgs(exe.getAbsolutePath(), new String[]{"version", "--local"});
                if (isBlank(line) || line.toLowerCase(Locale.ROOT).contains("could not be obtained")) {
                    line = runVersionLineArgs(exe.getAbsolutePath(), new String[]{"--version"});
                }
            } else {
                line = runVersionLine(exe.getAbsolutePath(), sp.versionArg);
            }
            String v = extractVersion(line);
            if (!isBlank(v) && !v.toLowerCase(Locale.ROOT).contains("could not be obtained")) return v;
        }
        return "";
    }

    private String readMavenVersion(File dir) {
        // Maven home often has lib/maven-core-*.jar
        File lib = new File(dir, "lib");
        File[] kids = lib.listFiles();
        if (kids != null) {
            for (File f : kids) {
                String n = f == null ? "" : f.getName();
                Matcher m = Pattern.compile("maven-core-([0-9][0-9A-Za-z.\\-]+)\\.jar").matcher(n);
                if (m.find()) return m.group(1);
            }
        }
        return "";
    }

    private String readGlassFishVersion(File dir) {
        File[] candidates = new File[] {
                new File(dir, "glassfish/config/branding/glassfish-version.properties"),
                new File(dir, "config/branding/glassfish-version.properties"),
                new File(dir, "glassfish/config/glassfish-version.properties"),
                new File(dir, "config/glassfish-version.properties")
        };
        for (File f : candidates) {
            if (f == null || !f.isFile()) continue;
            String v = readProp(f, "product_version");
            if (isBlank(v)) v = readProp(f, "full_version");
            if (isBlank(v)) v = readProp(f, "version");
            if (!isBlank(v)) return v;
            String major = readProp(f, "major_version");
            String minor = readProp(f, "minor_version");
            String update = readProp(f, "update_version");
            if (!isBlank(major)) {
                StringBuilder sb = new StringBuilder();
                sb.append(major.trim());
                if (!isBlank(minor)) sb.append('.').append(minor.trim());
                if (!isBlank(update)) sb.append('.').append(update.trim());
                String build = readProp(f, "build_id");
                if (!isBlank(build)) sb.append(" (").append(build.trim()).append(")");
                return sb.toString();
            }
        }
        return "";
    }

    private String readProp(File f, String key) {
        if (f == null || !f.isFile()) return null;
        BufferedReader br = null;
        try {
            br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8));
            String line;
            while ((line = br.readLine()) != null) {
                int i = line.indexOf('=');
                if (i <= 0) continue;
                if (line.substring(0, i).trim().equals(key)) return line.substring(i + 1).trim();
            }
        } catch (Exception ignored) {} finally { closeQuiet(br); }
        return null;
    }

    private String extractVersion(String line) {
        if (isBlank(line)) return "";
        Matcher m = Pattern.compile("(\\d+\\.\\d+(?:\\.\\d+)?(?:[-A-Za-z0-9.]*)?)").matcher(line);
        return m.find() ? m.group(1) : line.trim();
    }

    private String buildName(Spec sp, String version, String folder) {
        String base = "maven".equals(sp.tool) ? "Maven" : "GlassFish";
        if (!isBlank(version)) return base + " " + version;
        return base + " (" + folder + ")";
    }

    private String exeBase(Spec sp) {
        return sp.exeName.replace(".cmd", "").replace(".bat", "");
    }

    public synchronized Map<String, Object> setNoturno(String tool, String path) throws Exception {
        Spec sp = spec(tool);
        Config cfg = loadConfig(); ToolCfg tc = cfg.tools.get(sp.tool); if (tc == null) { tc = new ToolCfg(); cfg.tools.put(sp.tool, tc); }
        if (isBlank(path)) { tc.noturnoHome = null; }
        else { File dir = new File(path); if (!isToolHome(dir, sp)) throw new IllegalArgumentException("Caminho invalido para " + sp.tool + ": " + path); tc.noturnoHome = dir.getAbsolutePath(); }
        saveConfig(cfg);
        Map<String, Object> out = new LinkedHashMap<String, Object>(); out.put("ok", Boolean.TRUE); out.put("status", status(tool, null)); return out;
    }

    public synchronized Map<String, Object> setProject(String tool, String workspaceRoot, String path) throws Exception {
        Spec sp = spec(tool);
        if (isBlank(workspaceRoot)) throw new IllegalArgumentException("workspaceRoot obrigatorio");
        Config cfg = loadConfig(); ToolCfg tc = cfg.tools.get(sp.tool); if (tc == null) { tc = new ToolCfg(); cfg.tools.put(sp.tool, tc); }
        String key = normalizePath(workspaceRoot);
        if (isBlank(path)) tc.projectHomes.remove(key);
        else { File dir = new File(path); if (!isToolHome(dir, sp)) throw new IllegalArgumentException("Caminho invalido para " + sp.tool + ": " + path); tc.projectHomes.put(key, dir.getAbsolutePath()); }
        saveConfig(cfg);
        Map<String, Object> out = new LinkedHashMap<String, Object>(); out.put("ok", Boolean.TRUE); out.put("status", status(tool, workspaceRoot)); return out;
    }

    public synchronized Map<String, Object> verify(String tool, String path) throws Exception {
        Spec sp = spec(tool);
        File dir = new File(path);
        if (!isToolHome(dir, sp)) throw new IllegalArgumentException("Caminho invalido para " + sp.tool + ": " + path);
        File exe = findExe(dir, sp);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("ok", Boolean.TRUE);
        out.put("path", dir.getAbsolutePath());
        out.put("exe", exe == null ? null : exe.getAbsolutePath());
        out.put("version", exe == null ? "" : runVersionLine(exe.getAbsolutePath(), sp.versionArg));
        return out;
    }

    public synchronized Map<String, Object> applyWindows(String tool, String path, boolean confirm, String scope) throws Exception {
        Spec sp = spec(tool);
        if (!confirm) throw new IllegalArgumentException("Confirmacao obrigatoria para alterar variaveis de ambiente do Windows.");
        File dir = new File(path);
        if (!isToolHome(dir, sp)) throw new IllegalArgumentException("Caminho invalido para " + sp.tool + ": " + path);
        String home = dir.getAbsolutePath();
        String bin = new File(dir, "bin").getAbsolutePath();
        String sc = isBlank(scope) ? "user" : scope.trim().toLowerCase(Locale.ROOT);
        boolean doUser = "user".equals(sc) || "both".equals(sc) || "all".equals(sc);
        boolean doMachine = "machine".equals(sc) || "system".equals(sc) || "both".equals(sc) || "all".equals(sc);
        if (!doUser && !doMachine) throw new IllegalArgumentException("Escopo invalido: " + scope);
        backupEnv(sp.homeEnv, sc);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("ok", Boolean.TRUE); out.put("home", home); out.put("scope", sc);
        if (doUser) {
            String oldPath = readWindowsUserEnv("Path");
            setWindowsEnv(sp.homeEnv, home, "User");
            setWindowsEnv("Path", mergeBinIntoPath(oldPath, bin), "User");
            out.put("userUpdated", Boolean.TRUE);
        }
        if (doMachine) {
            try {
                String oldPath = readWindowsMachineEnv("Path");
                setWindowsEnv(sp.homeEnv, home, "Machine");
                setWindowsEnv("Path", mergeBinIntoPath(oldPath, bin), "Machine");
                out.put("machineUpdated", Boolean.TRUE);
            } catch (Exception e) {
                out.put("machineUpdated", Boolean.FALSE);
                out.put("machineError", e.getMessage());
                if (!doUser) throw e;
            }
        }
        out.put("backup", backupDir.toAbsolutePath().toString());
        out.put("status", status(tool, null));
        return out;
    }

    public synchronized String getHomeForWorkspace(String tool, String workspaceRoot) {
        Config cfg = loadConfig(); ToolCfg tc = cfg.tools.get(tool);
        if (tc != null) {
            if (!isBlank(workspaceRoot) && tc.projectHomes != null) {
                String p = tc.projectHomes.get(normalizePath(workspaceRoot));
                if (!isBlank(p) && new File(p).isDirectory()) return new File(p).getAbsolutePath();
            }
            if (!isBlank(tc.noturnoHome) && new File(tc.noturnoHome).isDirectory()) return new File(tc.noturnoHome).getAbsolutePath();
        }
        return null;
    }

    // ---------------- catalog / install ----------------

    public List<Map<String, Object>> catalog(String tool) {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        if ("maven".equalsIgnoreCase(tool)) {
            out.add(cat("maven", "3.9.9", "https://archive.apache.org/dist/maven/maven-3/3.9.9/binaries/apache-maven-3.9.9-bin.zip", "https://archive.apache.org/dist/maven/maven-3/3.9.9/binaries/apache-maven-3.9.9-bin.zip.sha512"));
            out.add(cat("maven", "3.9.8", "https://archive.apache.org/dist/maven/maven-3/3.9.8/binaries/apache-maven-3.9.8-bin.zip", "https://archive.apache.org/dist/maven/maven-3/3.9.8/binaries/apache-maven-3.9.8-bin.zip.sha512"));
            out.add(cat("maven", "3.9.6", "https://archive.apache.org/dist/maven/maven-3/3.9.6/binaries/apache-maven-3.9.6-bin.zip", "https://archive.apache.org/dist/maven/maven-3/3.9.6/binaries/apache-maven-3.9.6-bin.zip.sha512"));
            out.add(cat("maven", "3.8.8", "https://archive.apache.org/dist/maven/maven-3/3.8.8/binaries/apache-maven-3.8.8-bin.zip", "https://archive.apache.org/dist/maven/maven-3/3.8.8/binaries/apache-maven-3.8.8-bin.zip.sha512"));
        } else if ("glassfish".equalsIgnoreCase(tool)) {
            out.add(cat("glassfish", "7.0.21", "https://download.eclipse.org/ee4j/glassfish/glassfish-7.0.21.zip", null));
            out.add(cat("glassfish", "7.0.15", "https://download.eclipse.org/ee4j/glassfish/glassfish-7.0.15.zip", null));
            out.add(cat("glassfish", "6.2.5", "https://download.eclipse.org/ee4j/glassfish/glassfish-6.2.5.zip", null));
            out.add(cat("glassfish", "5.1.0", "https://download.eclipse.org/ee4j/glassfish/glassfish-5.1.0.zip", null));
        }
        return out;
    }

    private Map<String, Object> cat(String tool, String version, String url, String shaUrl) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("tool", tool); m.put("version", version); m.put("url", url); m.put("shaUrl", shaUrl);
        m.put("name", ("maven".equals(tool) ? "Maven " : "GlassFish ") + version);
        return m;
    }

    public synchronized InstallJob startInstall(String tool, String version, String targetDir) throws Exception {
        Spec sp = spec(tool);
        Map<String, Object> item = findCatalogItem(tool, version);
        if (item == null) throw new IllegalArgumentException("Versao nao encontrada no catalogo: " + version);
        final String url = String.valueOf(item.get("url"));
        final String shaUrl = item.get("shaUrl") == null ? null : String.valueOf(item.get("shaUrl"));
        final InstallJob job = new InstallJob();
        job.id = tool + "-" + version + "-" + System.currentTimeMillis();
        job.tool = sp.tool; job.version = version;
        job.message = "Iniciando download...";
        job.log = "Preparando instalacao de " + sp.tool + " " + version + "\n";
        installJobs.put(job.id, job);

        final Path targetRoot = isBlank(targetDir) ? toolsDir.resolve(sp.tool) : Paths.get(targetDir.trim());
        final Path destDir = targetRoot.resolve(sp.tool + "-" + version.replace('.', '_'));
        if (Files.exists(destDir)) {
            // if already exists and looks valid, return as done
            if (isToolHome(destDir.toFile(), sp)) {
                job.status = "DONE"; job.percent = 100; job.installedPath = destDir.toAbsolutePath().toString();
                job.message = "Já instalado."; job.log += "Já existe: " + destDir + "\n";
                return job;
            }
        }

        Thread t = new Thread(new Runnable() { public void run() {
            try {
                Files.createDirectories(targetRoot);
                Path tmp = Files.createTempFile("noturno-" + sp.tool + "-", ".zip");
                try {
                    job.message = "Baixando..."; job.log += "URL: " + url + "\n";
                    downloadToFile(url, tmp, job);
                    if (!isBlank(shaUrl)) {
                        job.message = "Verificando checksum..."; job.log += "Baixando checksum: " + shaUrl + "\n";
                        String sha = downloadText(shaUrl).trim();
                        String expected = sha.split("\\s+")[0].trim();
                        String algo = expected.length() == 128 ? "SHA-512" : (expected.length() == 64 ? "SHA-256" : null);
                        if (algo != null) {
                            String got = shaFile(tmp, algo);
                            job.log += "Checksum esperado ("+algo+"): " + expected + "\n";
                            job.log += "Checksum calculado: " + got + "\n";
                            if (!expected.equalsIgnoreCase(got)) {
                                throw new IOException("Checksum invalido para o pacote baixado");
                            }
                        } else {
                            job.log += "Checksum ignorado (formato desconhecido).\n";
                        }
                    } else {
                        job.log += "Sem checksum publicado para esta versao (download sem verificacao de hash).\n";
                    }
                    job.message = "Extraindo..."; job.percent = Math.max(job.percent, 90);
                    Path extractRoot = targetRoot.resolve(".tmp-extract-" + System.currentTimeMillis());
                    Files.createDirectories(extractRoot);
                    unzip(tmp, extractRoot);
                    Path home = detectExtractedHome(extractRoot, sp);
                    if (home == null) throw new IOException("Nao foi possivel localizar o diretorio do " + sp.tool + " apos extracao.");
                    if (Files.exists(destDir)) deleteRecursive(destDir);
                    Files.createDirectories(destDir.getParent());
                    Files.move(home, destDir);
                    // cleanup extract root
                    try { deleteRecursive(extractRoot); } catch (Exception ignored) {}
                    if (!isToolHome(destDir.toFile(), sp)) throw new IOException("Instalacao extraida, mas o executavel nao foi encontrado.");
                    job.installedPath = destDir.toAbsolutePath().toString();
                    job.percent = 100; job.status = "DONE"; job.message = "Instalacao concluida.";
                    job.log += "Instalado em: " + job.installedPath + "\n";
                } finally {
                    try { Files.deleteIfExists(tmp); } catch (Exception ignored) {}
                }
            } catch (Exception e) {
                job.status = "ERROR";
                job.message = e.getMessage() == null ? "Falha na instalacao" : e.getMessage();
                job.log += "ERRO: " + job.message + "\n";
            }
        } }, "noturno-tool-install-" + sp.tool);
        t.setDaemon(true);
        t.start();
        return job;
    }

    public InstallJob getInstallJob(String id) { return id == null ? null : installJobs.get(id); }

    private Map<String, Object> findCatalogItem(String tool, String version) {
        for (Map<String, Object> it : catalog(tool)) {
            if (version != null && version.equalsIgnoreCase(String.valueOf(it.get("version")))) return it;
        }
        return null;
    }

    private void downloadToFile(String urlStr, Path dest, InstallJob job) throws Exception {
        HttpURLConnection conn = openConnection(urlStr);
        int code = conn.getResponseCode();
        if (code >= 300 && code < 400) {
            String loc = conn.getHeaderField("Location");
            if (!isBlank(loc)) { conn.disconnect(); conn = openConnection(loc); code = conn.getResponseCode(); }
        }
        if (code != 200) throw new IOException("HTTP " + code + " ao baixar pacote");
        long total = conn.getContentLengthLong();
        InputStream in = conn.getInputStream();
        OutputStream out = null;
        try {
            out = Files.newOutputStream(dest);
            byte[] buf = new byte[8192]; int n; long read = 0; long lastPct = -1;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n); read += n;
                if (total > 0) {
                    int pct = (int) Math.max(1, Math.min(89, (read * 89L) / total));
                    job.percent = pct;
                    if (pct != lastPct && pct % 5 == 0) { job.message = "Baixando... " + pct + "%"; lastPct = pct; }
                } else {
                    job.message = "Baixando... " + (read / (1024*1024)) + " MB";
                }
            }
        } finally {
            try { if (out != null) out.close(); } catch (Exception ignored) {}
            try { in.close(); } catch (Exception ignored) {}
            conn.disconnect();
        }
    }

    private HttpURLConnection openConnection(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(60000);
        conn.setRequestProperty("User-Agent", "Noturno/2.0 (Windows; Java)");
        conn.setRequestProperty("Accept", "*/*");
        return conn;
    }

    private String downloadText(String urlStr) throws Exception {
        HttpURLConnection conn = openConnection(urlStr);
        try {
            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = conn.getHeaderField("Location");
                if (!isBlank(loc)) { conn.disconnect(); conn = openConnection(loc); code = conn.getResponseCode(); }
            }
            if (code != 200) throw new IOException("HTTP " + code + " ao baixar checksum");
            return readAll(conn.getInputStream());
        } finally { conn.disconnect(); }
    }

    private String shaFile(Path file, String algo) throws Exception {
        MessageDigest md = MessageDigest.getInstance(algo);
        InputStream in = Files.newInputStream(file);
        try {
            byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) >= 0) md.update(buf, 0, n);
        } finally { try { in.close(); } catch (Exception ignored) {} }
        byte[] d = md.digest(); StringBuilder sb = new StringBuilder();
        for (int i = 0; i < d.length; i++) sb.append(String.format("%02x", d[i]));
        return sb.toString();
    }

    private void unzip(Path zip, Path dest) throws Exception {
        InputStream fis = Files.newInputStream(zip);
        ZipInputStream zis = null;
        try {
            zis = new ZipInputStream(new BufferedInputStream(fis));
            ZipEntry e;
            byte[] buf = new byte[8192];
            while ((e = zis.getNextEntry()) != null) {
                Path out = dest.resolve(e.getName()).normalize();
                if (!out.startsWith(dest)) throw new IOException("Entrada ZIP invalida: " + e.getName());
                if (e.isDirectory()) { Files.createDirectories(out); continue; }
                if (out.getParent() != null) Files.createDirectories(out.getParent());
                OutputStream os = Files.newOutputStream(out);
                try { int n; while ((n = zis.read(buf)) >= 0) os.write(buf, 0, n); } finally { try { os.close(); } catch (Exception ignored) {} }
                zis.closeEntry();
            }
        } finally {
            try { if (zis != null) zis.close(); } catch (Exception ignored) {}
            try { fis.close(); } catch (Exception ignored) {}
        }
    }

    private Path detectExtractedHome(Path extractRoot, Spec sp) {
        // common case: single top-level folder which is the tool home
        if (isToolHome(extractRoot.toFile(), sp)) return extractRoot;
        File[] kids = extractRoot.toFile().listFiles();
        if (kids == null) return null;
        for (File k : kids) {
            if (k != null && isToolHome(k, sp)) return k.toPath();
            if (k != null && k.isDirectory()) {
                File[] grand = k.listFiles();
                if (grand != null) for (File g : grand) if (g != null && isToolHome(g, sp)) return g.toPath();
            }
        }
        return null;
    }

    private void deleteRecursive(Path p) throws IOException {
        if (p == null || !Files.exists(p)) return;
        Files.walkFileTree(p, new java.nio.file.SimpleFileVisitor<Path>() {
            @Override public java.nio.file.FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes attrs) throws IOException { Files.deleteIfExists(file); return java.nio.file.FileVisitResult.CONTINUE; }
            @Override public java.nio.file.FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException { Files.deleteIfExists(dir); return java.nio.file.FileVisitResult.CONTINUE; }
        });
    }

    // ----- helpers (reuse simple logic) -----
    private static class Config { public Map<String, ToolCfg> tools = new HashMap<String, ToolCfg>(); }
    private static class ToolCfg { public String noturnoHome; public Map<String,String> projectHomes = new HashMap<String,String>(); }

    private Config loadConfig() {
        try { if (Files.exists(configFile)) { Config c = MAPPER.readValue(configFile.toFile(), Config.class); if (c.tools == null) c.tools = new HashMap<String, ToolCfg>(); return c; } } catch (Exception ignored) {}
        Config c = new Config(); c.tools = new HashMap<String, ToolCfg>(); return c;
    }
    private void saveConfig(Config cfg) throws IOException { if (!Files.exists(configFile.getParent())) Files.createDirectories(configFile.getParent()); MAPPER.writerWithDefaultPrettyPrinter().writeValue(configFile.toFile(), cfg); }

    private void backupEnv(String homeName, String scope) throws Exception {
        if (!Files.exists(backupDir)) Files.createDirectories(backupDir);
        Map<String, Object> b = new LinkedHashMap<String, Object>();
        b.put("timestamp", new Date().toString()); b.put("scope", scope);
        b.put("homeName", homeName);
        b.put("user_home", readWindowsUserEnv(homeName)); b.put("user_path", readWindowsUserEnv("Path"));
        b.put("machine_home", readWindowsMachineEnv(homeName)); b.put("machine_path", readWindowsMachineEnv("Path"));
        File f = backupDir.resolve("env-" + homeName.toLowerCase(Locale.ROOT) + "-" + System.currentTimeMillis() + ".json").toFile();
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(f, b);
    }

    private void setWindowsEnv(String name, String value, String scope) throws Exception {
        String ps = "[Environment]::SetEnvironmentVariable('" + name.replace("'", "''") + "','" + value.replace("'", "''") + "','" + scope.replace("'", "''") + "')";
        runPowerShellChecked(ps);
    }

    private String mergeBinIntoPath(String oldPath, String bin) {
        String target = normalizePath(bin);
        List<String> parts = new ArrayList<String>();
        if (!isBlank(oldPath)) {
            for (String p : oldPath.split(";")) {
                String t = p.trim(); if (t.isEmpty()) continue;
                if (normalizePath(t).equalsIgnoreCase(target)) continue;
                boolean dup = false; for (String ex : parts) if (normalizePath(ex).equalsIgnoreCase(normalizePath(t))) { dup = true; break; }
                if (!dup) parts.add(t);
            }
        }
        parts.add(0, bin);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) { if (i > 0) sb.append(';'); sb.append(parts.get(i)); }
        return sb.toString();
    }

    private String runVersionLine(String cmd, String arg) {
        return runVersionLineArgs(cmd, new String[]{arg});
    }

    private String runVersionLineArgs(String cmd, String[] args) {
        try {
            List<String> all = new ArrayList<String>();
            all.add(cmd);
            if (args != null) for (String a : args) all.add(a);
            ProcessBuilder pb = new ProcessBuilder(all);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            String out = readAll(p.getInputStream());
            p.waitFor();
            String[] lines = out.split("\\r?\\n");
            for (String l : lines) { if (!isBlank(l)) return l.trim(); }
            return out.trim();
        } catch (Exception e) { return ""; }
    }
    private String which(String cmd) {
        try { boolean win = isWindows(); List<String> args = win ? Arrays.asList("cmd.exe", "/c", "where " + cmd) : Arrays.asList("which", cmd); ProcessBuilder pb = new ProcessBuilder(args); pb.redirectErrorStream(true); Process p = pb.start(); String out = readAll(p.getInputStream()); p.waitFor(); for (String l : out.split("\\r?\\n")) { String t = l.trim(); if (t.isEmpty()) continue; if (t.toLowerCase(Locale.ROOT).endsWith(".exe") || t.toLowerCase(Locale.ROOT).endsWith(".cmd") || t.toLowerCase(Locale.ROOT).endsWith(".bat") || new File(t).isFile()) return t; } return ""; } catch (Exception e) { return ""; }
    }
    private String readWindowsUserEnv(String name) { if (!isWindows()) return safe(System.getenv(name)); try { return runPowerShell("[Environment]::GetEnvironmentVariable('" + name.replace("'", "''") + "','User')").trim(); } catch (Exception e) { return safe(System.getenv(name)); } }
    private String readWindowsMachineEnv(String name) { if (!isWindows()) return ""; try { return runPowerShell("[Environment]::GetEnvironmentVariable('" + name.replace("'", "''") + "','Machine')").trim(); } catch (Exception e) { return ""; } }
    private String runPowerShell(String script) throws Exception { ProcessBuilder pb = new ProcessBuilder(Arrays.asList("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", script)); pb.redirectErrorStream(true); Process p = pb.start(); String out = readAll(p.getInputStream()); p.waitFor(); return out; }
    private void runPowerShellChecked(String script) throws Exception { ProcessBuilder pb = new ProcessBuilder(Arrays.asList("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", script)); pb.redirectErrorStream(true); Process p = pb.start(); String out = readAll(p.getInputStream()); int code = p.waitFor(); if (code != 0) throw new IOException("PowerShell falhou (" + code + "): " + out); }
    private String readAll(InputStream is) throws IOException { ByteArrayOutputStream bos = new ByteArrayOutputStream(); byte[] buf = new byte[4096]; int n; while ((n = is.read(buf)) >= 0) { bos.write(buf, 0, n); if (bos.size() > 200000) break; } return new String(bos.toByteArray(), StandardCharsets.UTF_8); }
    private boolean isWindows() { return safe(System.getProperty("os.name")).toLowerCase(Locale.ROOT).contains("win"); }

    private static String normalizePath(String p) { if (p == null) return ""; try { return Paths.get(p).toAbsolutePath().normalize().toString(); } catch (Exception e) { return p.trim(); } }
    private static boolean isBlank(String s) { return s == null || s.trim().isEmpty(); }
    private static String safe(String s) { return s == null ? "" : s; }
    private static String firstNonBlank(String... vals) { if (vals == null) return ""; for (String v : vals) if (!isBlank(v)) return v.trim(); return ""; }
    private static void closeQuiet(Closeable c) { try { if (c != null) c.close(); } catch (Exception ignored) {} }
}
