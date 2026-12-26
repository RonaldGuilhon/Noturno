package com.noturno.env;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class JdkManagerService {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final Path configFile;
    private final Path backupDir;

    public JdkManagerService() {
        String home = System.getProperty("user.home");
        Path base = Paths.get(home, ".noturno");
        this.configFile = base.resolve("jdks.json");
        this.backupDir = base.resolve("backups");
    }

    public synchronized JdkStatus status() {
        return status(null);
    }

    public synchronized JdkStatus status(String workspaceRoot) {
        JdkStatus s = new JdkStatus();
        String userHome = readWindowsUserEnv("JAVA_HOME"); String machineHome = readWindowsMachineEnv("JAVA_HOME"); s.setWindowsJavaHome(!isBlank(userHome) ? userHome : machineHome); if (isBlank(userHome) && !isBlank(machineHome)) s.getWarnings().add("JAVA_HOME definido no sistema (não no usuário).");
        s.setWindowsPath(readWindowsUserEnv("Path"));
        s.setActiveJavaExe(which("java"));
        s.setActiveJavacExe(which("javac"));
        s.setJavaVersionLine(runVersionLine("java", "-version"));
        s.setJavacVersionLine(runVersionLine("javac", "-version"));
        Config cfg = loadConfig();
        s.setNoturnoJdkPath(cfg.noturnoJdkPath);
        s.setNoturnoJdkId(cfg.noturnoJdkId);
        if (!isBlank(workspaceRoot) && cfg.projectJdks != null) {
            s.setProjectJdkPath(cfg.projectJdks.get(normalizePath(workspaceRoot)));
        }
        // Detecta a versao Java exigida pelo projeto (pom.xml / build.gradle).
        String required = detectProjectJavaVersion(workspaceRoot);
        s.setProjectJavaVersion(required);
        int requiredMajor = parseMajor(required);
        List<JdkInstallation> list = scanInstallations();
        String windowsHome = normalizePath(s.getWindowsJavaHome());
        String activeJava = normalizePath(s.getActiveJavaExe());
        String projectHome = (!isBlank(workspaceRoot) && cfg.projectJdks != null) ? cfg.projectJdks.get(normalizePath(workspaceRoot)) : null;
        boolean anyWinHomeMatch = false;
        for (JdkInstallation j : list) {
            String jHome = normalizePath(j.getPath());
            if (!isBlank(windowsHome) && jHome.equalsIgnoreCase(windowsHome)) { anyWinHomeMatch = true; break; }
        }
        for (JdkInstallation j : list) {
            String jHome = normalizePath(j.getPath());
            boolean byWinHome = !isBlank(windowsHome) && jHome.equalsIgnoreCase(windowsHome);
            boolean byExe = !activeJava.isEmpty() && normalizePath(j.getJavaExe()).equalsIgnoreCase(activeJava);
            // Prioriza JAVA_HOME do Windows. Só usa o java do PATH como fallback quando
            // nenhum JAVA_HOME configurado corresponde a uma instalação detectada.
            j.setActiveWindows(anyWinHomeMatch ? byWinHome : (byWinHome || byExe));
            j.setActiveNoturno(!isBlank(cfg.noturnoJdkPath) && jHome.equalsIgnoreCase(normalizePath(cfg.noturnoJdkPath)));
            j.setActiveProject(!isBlank(projectHome) && jHome.equalsIgnoreCase(normalizePath(projectHome)));
            j.setRecommended(requiredMajor > 0 && j.getMajor() == requiredMajor);
        }
        s.setInstallations(list);
        if (isBlank(s.getWindowsJavaHome())) s.getWarnings().add("JAVA_HOME do usuario nao esta definido no Windows.");
        if (isBlank(s.getActiveJavacExe())) s.getWarnings().add("javac nao encontrado no PATH atual.");
        // Aviso inteligente: JDK do projeto ativo nao corresponde a versao exigida.
        if (requiredMajor > 0 && !isBlank(projectHome)) {
            JdkInstallation active = null;
            for (JdkInstallation j : list) if (j.isActiveProject()) { active = j; break; }
            if (active != null && active.getMajor() != requiredMajor) {
                s.getWarnings().add("Projeto exige Java " + requiredMajor + " mas o JDK do projeto e Java " + active.getMajor() + ".");
            }
        }
        return s;
    }

    /**
     * Detecta a versao Java alvo do projeto lendo pom.xml (maven.compiler.source/target,
     * java.version, release) ou build.gradle (sourceCompatibility/targetCompatibility).
     * Retorna null se nao encontrar ou nao houver workspace.
     */
    private String detectProjectJavaVersion(String workspaceRoot) {
        if (isBlank(workspaceRoot)) return null;
        File root = new File(workspaceRoot);
        if (!root.isDirectory()) return null;
        File pom = new File(root, "pom.xml");
        if (pom.isFile()) {
            String v = readPomJavaVersion(pom);
            if (!isBlank(v)) return v;
        }
        File gradle = new File(root, "build.gradle");
        if (gradle.isFile()) {
            String v = readGradleJavaVersion(gradle);
            if (!isBlank(v)) return v;
        }
        return null;
    }

    private String readPomJavaVersion(File pom) {
        try {
            String xml = new String(Files.readAllBytes(pom.toPath()), StandardCharsets.UTF_8);
            String[] props = {"maven.compiler.release", "maven.compiler.source", "maven.compiler.target", "java.version"};
            for (String p : props) {
                String v = extractTag(xml, p);
                if (!isBlank(v)) return resolveProperty(v, xml);
            }
            String pluginBlock = extractBlock(xml, "maven-compiler-plugin");
            if (pluginBlock != null) {
                for (String t : new String[]{"release", "source", "target"}) {
                    String v = extractTag(pluginBlock, t);
                    if (!isBlank(v)) return resolveProperty(v, xml);
                }
            }
            String s = extractTag(xml, "source");
            String t = extractTag(xml, "target");
            if (!isBlank(s)) return resolveProperty(s, xml);
            if (!isBlank(t)) return resolveProperty(t, xml);
        } catch (Exception ignored) { }
        return null;
    }

    private String readGradleJavaVersion(File gradle) {
        try {
            String txt = new String(Files.readAllBytes(gradle.toPath()), StandardCharsets.UTF_8);
            String[] keys = {"sourceCompatibility", "targetCompatibility"};
            for (String k : keys) {
                int i = txt.indexOf(k);
                if (i >= 0) {
                    int eq = txt.indexOf('=', i);
                    if (eq > i && eq - i < 80) {
                        String val = txt.substring(eq + 1).trim();
                        int nl = val.indexOf('\n');
                        if (nl > 0) val = val.substring(0, nl);
                        val = val.trim().replace("'", "").replace("\"", "").trim();
                        if (val.startsWith("JavaVersion.VERSION_")) val = val.substring("JavaVersion.VERSION_".length()).replace('_', '.');
                        if (!isBlank(val)) return val;
                    }
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    private static String extractTag(String xml, String tag) {
        Pattern p = Pattern.compile("<" + Pattern.quote(tag) + ">([^<]*)</" + Pattern.quote(tag) + ">");
        Matcher m = p.matcher(xml);
        return m.find() ? m.group(1).trim() : null;
    }

    private static String extractBlock(String xml, String artifactId) {
        String key = "<artifactId>" + artifactId + "</artifactId>";
        int i = xml.indexOf(key);
        if (i < 0) return null;
        // encontra o <plugin> que abre este bloco
        int pluginStart = xml.lastIndexOf("<plugin>", i);
        if (pluginStart < 0) return null;
        int pluginEnd = xml.indexOf("</plugin>", pluginStart);
        if (pluginEnd < 0) return null;
        return xml.substring(pluginStart, pluginEnd + "</plugin>".length());
    }

    private String resolveProperty(String value, String pomXml) {
        if (value == null || !value.contains("${")) return value;
        Matcher m = Pattern.compile("\\$\\{([^}]+)\\}").matcher(value);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String prop = m.group(1).trim();
            String resolved = extractTag(pomXml, prop);
            m.appendReplacement(sb, Matcher.quoteReplacement(resolved != null ? resolved : m.group(0)));
        }
        m.appendTail(sb);
        return sb.toString().trim();
    }

    public synchronized List<JdkInstallation> scanInstallations() {
        Map<String, JdkInstallation> byPath = new LinkedHashMap<String, JdkInstallation>();
        List<String> roots = defaultRoots();
        for (String root : roots) {
            collectFromRoot(new File(root), byPath, "scan");
        }
        // JAVA_HOME
        String jh = firstNonBlank(readWindowsUserEnv("JAVA_HOME"), System.getenv("JAVA_HOME"));
        if (!isBlank(jh)) addCandidate(new File(jh), byPath, "JAVA_HOME");
        // where java/javac
        for (String exe : Arrays.asList(which("java"), which("javac"))) {
            if (isBlank(exe)) continue;
            File f = new File(exe);
            File bin = f.getParentFile();
            if (bin != null && bin.getName().equalsIgnoreCase("bin")) addCandidate(bin.getParentFile(), byPath, "PATH");
        }
        // Noturno config
        Config cfg = loadConfig();
        if (!isBlank(cfg.noturnoJdkPath)) addCandidate(new File(cfg.noturnoJdkPath), byPath, "noturno");
        List<JdkInstallation> list = new ArrayList<JdkInstallation>(byPath.values());
        Collections.sort(list, new Comparator<JdkInstallation>() {
            public int compare(JdkInstallation a, JdkInstallation b) {
                int c = Integer.valueOf(b.getMajor()).compareTo(Integer.valueOf(a.getMajor()));
                if (c != 0) return c;
                return safe(a.getName()).compareToIgnoreCase(safe(b.getName()));
            }
        });
        return list;
    }

    public synchronized JdkStatus setNoturnoJdk(String path) throws IOException {
        Config cfg = loadConfig();
        if (isBlank(path)) {
            cfg.noturnoJdkPath = null;
            cfg.noturnoJdkId = null;
        } else {
            File dir = new File(path);
            if (!isJdkHome(dir)) throw new IllegalArgumentException("Caminho invalido de JDK: " + path);
            cfg.noturnoJdkPath = dir.getAbsolutePath();
            cfg.noturnoJdkId = normalizePath(dir.getAbsolutePath());
        }
        saveConfig(cfg);
        return status();
    }

    public synchronized Map<String, Object> applyWindowsUserEnv(String jdkPath, boolean confirm) throws Exception {
        return applyWindowsEnv(jdkPath, confirm, "user");
    }

    public synchronized Map<String, Object> applyWindowsEnv(String jdkPath, boolean confirm, String scope) throws Exception {
        if (!confirm) throw new IllegalArgumentException("Confirmacao obrigatoria para alterar variaveis de ambiente do Windows.");
        File dir = new File(jdkPath);
        if (!isJdkHome(dir)) throw new IllegalArgumentException("Caminho invalido de JDK: " + jdkPath);
        String javaHome = dir.getAbsolutePath();
        String bin = new File(dir, "bin").getAbsolutePath();
        String sc = isBlank(scope) ? "user" : scope.trim().toLowerCase(Locale.ROOT);
        boolean doUser = "user".equals(sc) || "both".equals(sc) || "all".equals(sc);
        boolean doMachine = "machine".equals(sc) || "system".equals(sc) || "both".equals(sc) || "all".equals(sc);
        if (!doUser && !doMachine) throw new IllegalArgumentException("Escopo invalido: " + scope);

        String oldUserHome = readWindowsUserEnv("JAVA_HOME");
        String oldUserPath = readWindowsUserEnv("Path");
        String oldMachineHome = readWindowsMachineEnv("JAVA_HOME");
        String oldMachinePath = readWindowsMachineEnv("Path");
        backupWindowsEnv(oldUserHome, oldUserPath, oldMachineHome, oldMachinePath, sc);

        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("ok", Boolean.TRUE);
        out.put("javaHome", javaHome);
        out.put("scope", sc);

        if (doUser) {
            String newPath = mergeJavaBinIntoUserPath(oldUserPath, bin);
            setWindowsEnv("JAVA_HOME", javaHome, "User");
            setWindowsEnv("Path", newPath, "User");
            out.put("userUpdated", Boolean.TRUE);
        }
        if (doMachine) {
            try {
                String newPath = mergeJavaBinIntoUserPath(oldMachinePath, bin);
                setWindowsEnv("JAVA_HOME", javaHome, "Machine");
                setWindowsEnv("Path", newPath, "Machine");
                out.put("machineUpdated", Boolean.TRUE);
            } catch (Exception e) {
                out.put("machineUpdated", Boolean.FALSE);
                out.put("machineError", e.getMessage());
                if (!doUser) throw e;
                out.put("note", "Usuario atualizado, mas falhou ao atualizar Sistema (Machine). Execute o Noturno como Administrador para alterar variaveis do sistema.");
            }
        }

        out.put("backup", backupDir.toAbsolutePath().toString());
        if (!out.containsKey("note")) {
            out.put("note", "Variaveis atualizadas (" + sc + "). Abra um novo terminal para ver a mudanca.");
        }
        out.put("status", status());
        return out;
    }

    public synchronized String getNoturnoJavaHome() {
        Config cfg = loadConfig();
        if (!isBlank(cfg.noturnoJdkPath) && isJdkHome(new File(cfg.noturnoJdkPath))) return new File(cfg.noturnoJdkPath).getAbsolutePath();
        return null;
    }

    public synchronized String getJavaHomeForWorkspace(String workspaceRoot) {
        Config cfg = loadConfig();
        if (!isBlank(workspaceRoot)) {
            String p = cfg.projectJdks == null ? null : cfg.projectJdks.get(normalizePath(workspaceRoot));
            if (!isBlank(p) && isJdkHome(new File(p))) return new File(p).getAbsolutePath();
        }
        return getNoturnoJavaHome();
    }

    public synchronized JdkStatus statusForWorkspace(String workspaceRoot) {
        JdkStatus s = status();
        Config cfg = loadConfig();
        String p = (!isBlank(workspaceRoot) && cfg.projectJdks != null) ? cfg.projectJdks.get(normalizePath(workspaceRoot)) : null;
        try {
            java.lang.reflect.Method m = s.getClass().getMethod("setProjectJdkPath", String.class);
            m.invoke(s, p);
        } catch (Exception ignored) {
            // fallback: no field; UI will use separate endpoint
        }
        return s;
    }

    public synchronized Map<String, Object> setProjectJdk(String workspaceRoot, String path) throws IOException {
        if (isBlank(workspaceRoot)) throw new IllegalArgumentException("workspaceRoot obrigatorio");
        Config cfg = loadConfig();
        if (cfg.projectJdks == null) cfg.projectJdks = new java.util.HashMap<String, String>();
        String key = normalizePath(workspaceRoot);
        if (isBlank(path)) {
            cfg.projectJdks.remove(key);
        } else {
            File dir = new File(path);
            if (!isJdkHome(dir)) throw new IllegalArgumentException("Caminho invalido de JDK: " + path);
            cfg.projectJdks.put(key, dir.getAbsolutePath());
        }
        saveConfig(cfg);
        Map<String, Object> out = new java.util.LinkedHashMap<String, Object>();
        out.put("ok", Boolean.TRUE);
        out.put("workspaceRoot", key);
        out.put("projectJdkPath", isBlank(path) ? null : new File(path).getAbsolutePath());
        out.put("status", status());
        return out;
    }

    public synchronized Map<String, Object> verifyJdk(String path) throws Exception {
        File dir = new File(path);
        if (!isJdkHome(dir)) throw new IllegalArgumentException("Caminho invalido de JDK: " + path);
        File java = new File(dir, "bin/java.exe"); if (!java.isFile()) java = new File(dir, "bin/java");
        File javac = new File(dir, "bin/javac.exe"); if (!javac.isFile()) javac = new File(dir, "bin/javac");
        Map<String, Object> out = new java.util.LinkedHashMap<String, Object>();
        out.put("path", dir.getAbsolutePath());
        out.put("java", runVersionLine(java.getAbsolutePath(), "-version"));
        out.put("javac", javac.isFile() ? runVersionLine(javac.getAbsolutePath(), "-version") : "");
        out.put("hasJavac", Boolean.valueOf(javac.isFile()));
        out.put("ok", Boolean.TRUE);
        return out;
    }

    public synchronized InstallJob getInstallJob() { return installJob; }

    public synchronized Map<String, Object> diagnostics(String workspaceRoot) throws Exception {
        Map<String, Object> out = new java.util.LinkedHashMap<String, Object>();
        String userPath = readWindowsUserEnv("Path");
        String sysPath = readWindowsMachineEnv("Path");
        out.put("windowsUserPath", userPath);
        out.put("windowsSystemPath", sysPath);
        out.put("javaHomeUser", readWindowsUserEnv("JAVA_HOME"));
        out.put("javaHomeSystem", readWindowsMachineEnv("JAVA_HOME"));
        out.put("whereJava", whereAll("java"));
        out.put("whereJavac", whereAll("javac"));
        out.put("conflicts", detectPathConflicts(userPath, sysPath));
        out.put("workspaceRoot", workspaceRoot);
        out.put("effectiveJavaHome", getJavaHomeForWorkspace(workspaceRoot));
        return out;
    }

    public synchronized Map<String, Object> removeInstallation(String path, boolean deleteFiles, boolean confirm) throws Exception {
        if (!confirm) throw new IllegalArgumentException("Confirmacao obrigatoria.");
        File dir = new File(path);
        if (!isJdkHome(dir)) throw new IllegalArgumentException("Caminho invalido de JDK: " + path);
        String target = dir.getAbsolutePath();
        Config cfg = loadConfig();
        boolean changed = false;
        if (!isBlank(cfg.noturnoJdkPath) && normalizePath(cfg.noturnoJdkPath).equalsIgnoreCase(normalizePath(target))) {
            cfg.noturnoJdkPath = null; cfg.noturnoJdkId = null; changed = true;
        }
        if (cfg.projectJdks != null) {
            java.util.Iterator<java.util.Map.Entry<String,String>> it = cfg.projectJdks.entrySet().iterator();
            while (it.hasNext()) {
                java.util.Map.Entry<String,String> e = it.next();
                if (e.getValue() != null && normalizePath(e.getValue()).equalsIgnoreCase(normalizePath(target))) { it.remove(); changed = true; }
            }
        }
        if (changed) saveConfig(cfg);

        boolean deleted = false;
        if (deleteFiles) {
            if (!isSafeToDelete(target)) {
                throw new IllegalArgumentException("Por segurança, a exclusão de arquivos só é permitida para JDKs em pastas gerenciadas (ex.: Program Files\\Java, Eclipse Adoptium, ~/.noturno/jdks). Para este JDK, use \"Remover cadastro\" ou exclua manualmente pelo Explorador de Arquivos.");
            }
            String winHome = readWindowsUserEnv("JAVA_HOME");
            if (!isBlank(winHome) && normalizePath(winHome).equalsIgnoreCase(normalizePath(target))) {
                throw new IllegalArgumentException("Este JDK esta definido como JAVA_HOME do usuario. Troque o JAVA_HOME antes de excluir.");
            }
            deleteRecursive(dir);
            deleted = !dir.exists();
        }
        Map<String, Object> out = new java.util.LinkedHashMap<String, Object>();
        out.put("ok", Boolean.TRUE);
        out.put("removedFromConfig", Boolean.valueOf(changed));
        out.put("deletedFiles", Boolean.valueOf(deleted));
        out.put("status", status());
        return out;
    }

    public synchronized Map<String, Object> catalog() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        List<Map<String, Object>> items = new ArrayList<Map<String, Object>>();
        int[] majors = new int[]{8, 11, 17, 21, 25};
        for (int m : majors) {
            Map<String, Object> it = new LinkedHashMap<String, Object>();
            it.put("major", Integer.valueOf(m));
            it.put("name", "Java " + m);
            it.put("vendor", "Eclipse Temurin");
            it.put("distribution", "temurin");
            it.put("os", "windows");
            it.put("arch", arch());
            it.put("available", Boolean.TRUE);
            items.add(it);
        }
        out.put("items", items);
        out.put("installRootDefault", defaultInstallRoot());
        out.put("note", "Instalacao automatica usa pacotes ZIP oficiais do Eclipse Temurin (Adoptium).");
        return out;
    }

    public synchronized Map<String, Object> installTemurin(final int major, final String targetDir) throws Exception {
        if (installJob.running) throw new IllegalStateException("Ja existe uma instalacao em andamento.");
        installJob.running = true;
        installJob.phase = "starting";
        installJob.percent = 0;
        installJob.message = "Preparando instalacao...";
        installJob.error = null;
        installJob.installedPath = null;
        installJob.log = "";
        final String root = isBlank(targetDir) ? defaultInstallRoot() : targetDir;
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    doInstallTemurin(major, root);
                } catch (Exception e) {
                    installJob.error = e.getMessage() == null ? e.toString() : e.getMessage();
                    installJob.message = "Falha na instalacao";
                    installJob.phase = "error";
                    appendInstallLog("ERRO: " + installJob.error);
                } finally {
                    installJob.running = false;
                }
            }
        }, "jdk-install");
        t.setDaemon(true);
        t.start();
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("started", Boolean.TRUE);
        out.put("major", Integer.valueOf(major));
        out.put("job", getInstallJob());
        return out;
    }

    private synchronized void appendInstallLog(String line) {
        if (line == null) return;
        String cur = installJob.log == null ? "" : installJob.log;
        if (cur.length() > 8000) cur = cur.substring(cur.length() - 8000);
        installJob.log = cur + (cur.isEmpty() ? "" : "\n") + line;
    }

    private void doInstallTemurin(int major, String root) throws Exception {
        installJob.phase = "metadata"; installJob.percent = 5; installJob.message = "Consultando Adoptium..."; appendInstallLog("Consultando Adoptium para Java " + major);
        String arch = arch();
        File rootDir = new File(root);
        if (!rootDir.exists() && !rootDir.mkdirs()) throw new IOException("Nao foi possivel criar diretorio: " + rootDir);
        String api = "https://api.adoptium.net/v3/assets/latest/" + major + "/hotspot?architecture=" + urlEnc(arch)
                + "&image_type=jdk&os=windows&vendor=eclipse";
        String json = httpGet(api);
        String[] pkg = findZipPackage(json);
        String name = pkg[0];
        String link = pkg[1];
        String checksum = pkg[2];
        if (isBlank(link) || isBlank(name)) {
            throw new IOException("Nao encontrei pacote ZIP do Temurin para Java " + major + " (" + arch + ").");
        }
        appendInstallLog("Pacote: " + name);
        installJob.phase = "download"; installJob.percent = 15; installJob.message = "Baixando pacote...";
        File zip = Files.createTempFile("noturno-jdk-" + major + "-", ".zip").toFile();
        download(link, zip);
        installJob.percent = 65; installJob.message = "Download concluido."; appendInstallLog("Download concluido: " + zip.length() + " bytes");
        if (!isBlank(checksum)) {
            installJob.phase = "checksum"; installJob.percent = 70; installJob.message = "Verificando SHA-256...";
            String got = sha256(zip);
            if (!got.equalsIgnoreCase(checksum)) {
                deleteQuiet(zip);
                throw new IOException("Checksum SHA-256 invalido para o pacote baixado.");
            }
            appendInstallLog("Checksum SHA-256 OK");
        } else {
            appendInstallLog("Checksum nao informado pela API (pulando verificacao).");
        }
        installJob.phase = "extract"; installJob.percent = 80; installJob.message = "Extraindo...";
        File dest = new File(rootDir, "jdk-" + major + "-temurin");
        if (dest.exists()) dest = new File(rootDir, "jdk-" + major + "-temurin-" + System.currentTimeMillis());
        unzip(zip.toPath(), dest.toPath());
        deleteQuiet(zip);
        File jdkHome = findJdkHome(dest);
        if (jdkHome == null) throw new IOException("Instalacao concluida, mas nao foi possivel localizar o JDK extraido.");
        installJob.phase = "done"; installJob.percent = 100; installJob.message = "JDK instalado.";
        installJob.installedPath = jdkHome.getAbsolutePath();
        appendInstallLog("Instalado em: " + jdkHome.getAbsolutePath());
    }

    // ---------------- internals ----------------

    private void collectFromRoot(File root, Map<String, JdkInstallation> byPath, String source) {
        if (root == null || !root.isDirectory()) return;
        File[] kids = root.listFiles();
        if (kids == null) return;
        for (File kid : kids) {
            if (kid == null) continue;
            addCandidate(kid, byPath, source);
            // some vendors nest one extra level
            File[] grand = kid.listFiles();
            if (grand != null) {
                for (File g : grand) addCandidate(g, byPath, source);
            }
        }
        addCandidate(root, byPath, source);
    }

    private void addCandidate(File dir, Map<String, JdkInstallation> byPath, String source) {
        if (!isJdkHome(dir)) return;
        File home = dir.getAbsolutePath() == null ? dir : dir;
        String key = normalizePath(home.getAbsolutePath()).toLowerCase(Locale.ROOT);
        if (byPath.containsKey(key)) return;
        JdkInstallation j = readInstallation(home, source);
        if (j != null) byPath.put(key, j);
    }

    private boolean isJdkHome(File dir) {
        if (dir == null || !dir.isDirectory()) return false;
        File java = new File(dir, "bin/java.exe");
        File javaUnix = new File(dir, "bin/java");
        return java.isFile() || javaUnix.isFile();
    }

    private JdkInstallation readInstallation(File dir, String source) {
        try {
            JdkInstallation j = new JdkInstallation();
            j.setPath(dir.getAbsolutePath());
            j.setId(normalizePath(dir.getAbsolutePath()));
            File javac = new File(dir, "bin/javac.exe");
            if (!javac.isFile()) javac = new File(dir, "bin/javac");
            File java = new File(dir, "bin/java.exe");
            if (!java.isFile()) java = new File(dir, "bin/java");
            j.setJavaExe(java.isFile() ? java.getAbsolutePath() : null);
            j.setJavacExe(javac.isFile() ? javac.getAbsolutePath() : null);
            j.setHasJavac(javac.isFile());
            j.setSource(source);
            Map<String, String> rel = readRelease(dir);
            String ver = firstNonBlank(rel.get("JAVA_VERSION"), rel.get("JAVA_RUNTIME_VERSION"));
            ver = unquote(ver);
            j.setVersion(ver);
            j.setMajor(parseMajor(ver));
            j.setVendor(firstNonBlank(unquote(rel.get("IMPLEMENTOR")), unquote(rel.get("JAVA_VENDOR")), guessVendor(dir.getName())));
            j.setArch(firstNonBlank(unquote(rel.get("OS_ARCH")), arch()));
            j.setName(buildName(j));
            return j;
        } catch (Exception e) {
            return null;
        }
    }

    private String buildName(JdkInstallation j) {
        String v = j.getMajor() > 0 ? ("Java " + j.getMajor()) : (isBlank(j.getVersion()) ? "Java" : ("Java " + j.getVersion()));
        String vendor = safe(j.getVendor());
        if (!vendor.isEmpty()) return v + " - " + vendor;
        return v;
    }

    private Map<String, String> readRelease(File dir) {
        Map<String, String> out = new HashMap<String, String>();
        File rel = new File(dir, "release");
        if (!rel.isFile()) return out;
        BufferedReader br = null;
        try {
            br = new BufferedReader(new InputStreamReader(new FileInputStream(rel), StandardCharsets.UTF_8));
            String line;
            while ((line = br.readLine()) != null) {
                int i = line.indexOf('=');
                if (i <= 0) continue;
                out.put(line.substring(0, i).trim(), line.substring(i + 1).trim());
            }
        } catch (Exception ignored) {
        } finally {
            closeQuiet(br);
        }
        return out;
    }

    private int parseMajor(String version) {
        if (isBlank(version)) return 0;
        String v = version.trim();
        if (v.startsWith("1.")) {
            // 1.8.0_xxx
            if (v.length() > 2 && Character.isDigit(v.charAt(2))) return v.charAt(2) - '0';
        }
        Matcher m = Pattern.compile("(\\d+)").matcher(v);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (Exception ignored) {}
        }
        return 0;
    }

    private String guessVendor(String name) {
        String n = safe(name).toLowerCase(Locale.ROOT);
        if (n.contains("temurin") || n.contains("adoptium")) return "Eclipse Temurin";
        if (n.contains("oracle") || n.contains("graal")) return "Oracle";
        if (n.contains("zulu")) return "Azul Zulu";
        if (n.contains("corretto")) return "Amazon Corretto";
        if (n.contains("microsoft")) return "Microsoft";
        if (n.contains("liberica")) return "BellSoft Liberica";
        if (n.contains("semeru")) return "IBM Semeru";
        if (n.contains("sapmachine")) return "SAP SapMachine";
        return "";
    }

    private List<String> defaultRoots() {
        List<String> r = new ArrayList<String>();
        String pf = System.getenv("ProgramFiles");
        String pf86 = System.getenv("ProgramFiles(x86)");
        String lad = System.getenv("LOCALAPPDATA");
        String home = System.getProperty("user.home");
        add(r, pf, "Java"); add(r, pf, "Eclipse Adoptium"); add(r, pf, "Eclipse Foundation");
        add(r, pf, "Temurin"); add(r, pf, "Microsoft"); add(r, pf, "Zulu"); add(r, pf, "Amazon Corretto");
        add(r, pf, "BellSoft"); add(r, pf, "Semeru"); add(r, pf, "SapMachine");
        add(r, pf86, "Java");
        add(r, lad, "Programs\\Eclipse Adoptium");
        add(r, "C:\\", "Java");
        add(r, "C:\\", "jdk");
        add(r, home, ".jdks");
        add(r, home, "jdk");
        return r;
    }
    private void add(List<String> out, String base, String child) {
        if (isBlank(base)) return;
        out.add(new File(base, child).getAbsolutePath());
    }

    private String defaultInstallRoot() {
        String pf = System.getenv("ProgramFiles");
        if (isBlank(pf)) pf = "C:\\Program Files";
        return new File(pf, "Java").getAbsolutePath();
    }

    private String arch() {
        String a = System.getenv("PROCESSOR_ARCHITECTURE");
        String a2 = System.getenv("PROCESSOR_ARCHITEW6432");
        String v = !isBlank(a2) ? a2 : a;
        if (v == null) return "x64";
        v = v.toLowerCase(Locale.ROOT);
        if (v.contains("64")) return "x64";
        if (v.contains("86")) return "x86";
        if (v.contains("arm")) return "aarch64";
        return "x64";
    }

    // ---- env / process ----

    private String runVersionLine(String cmd, String arg) {
        try {
            ProcessBuilder pb = new ProcessBuilder(Arrays.asList(cmd, arg));
            pb.redirectErrorStream(true);
            Process p = pb.start();
            String out = readAll(p.getInputStream());
            p.waitFor();
            String[] lines = out.split("\\r?\\n");
            for (String l : lines) { if (!isBlank(l)) return l.trim(); }
            return out.trim();
        } catch (Exception e) {
            return "";
        }
    }

    private String which(String cmd) {
        try {
            boolean win = isWindows();
            List<String> args = win ? Arrays.asList("cmd.exe", "/c", "where " + cmd) : Arrays.asList("which", cmd);
            ProcessBuilder pb = new ProcessBuilder(args);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            String out = readAll(p.getInputStream());
            p.waitFor();
            String[] lines = out.split("\\r?\\n");
            for (String l : lines) {
                String t = l.trim();
                if (t.isEmpty()) continue;
                if (t.toLowerCase(Locale.ROOT).endsWith(".exe") || new File(t).isFile()) return t;
            }
            return "";
        } catch (Exception e) {
            return "";
        }
    }

    private String readWindowsUserEnv(String name) {
        if (!isWindows()) return safe(System.getenv(name));
        try {
            String ps = "[Environment]::GetEnvironmentVariable('" + name.replace("'", "''") + "','User')";
            String out = runPowerShell(ps);
            return out == null ? "" : out.trim();
        } catch (Exception e) {
            return safe(System.getenv(name));
        }
    }

    private void setWindowsUserEnv(String name, String value) throws Exception {
        setWindowsEnv(name, value, "User");
    }

    private void setWindowsEnv(String name, String value, String scope) throws Exception {
        String sc = isBlank(scope) ? "User" : scope.trim();
        String ps = "[Environment]::SetEnvironmentVariable('" + name.replace("'", "''") + "','" + value.replace("'", "''") + "','" + sc.replace("'", "''") + "')";
        runPowerShellChecked(ps);
    }

    private void backupWindowsEnv(String javaHome, String path) throws Exception {
        backupWindowsEnv(javaHome, path, null, null, "user");
    }

    private void backupWindowsEnv(String userJavaHome, String userPath, String machineJavaHome, String machinePath, String scope) throws Exception {
        if (!Files.exists(backupDir)) Files.createDirectories(backupDir);
        Map<String, Object> b = new LinkedHashMap<String, Object>();
        b.put("timestamp", new Date().toString());
        b.put("scope", scope);
        b.put("user_JAVA_HOME", userJavaHome);
        b.put("user_Path", userPath);
        b.put("machine_JAVA_HOME", machineJavaHome);
        b.put("machine_Path", machinePath);
        // compat
        b.put("JAVA_HOME", userJavaHome);
        b.put("Path", userPath);
        String ts = String.valueOf(System.currentTimeMillis());
        File f = backupDir.resolve("env-" + (scope == null ? "user" : scope) + "-" + ts + ".json").toFile();
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(f, b);
    }

    private String mergeJavaBinIntoUserPath(String oldPath, String bin) {
        String target = normalizePath(bin);
        List<String> parts = new ArrayList<String>();
        if (!isBlank(oldPath)) {
            for (String p : oldPath.split(";")) {
                String t = p.trim();
                if (t.isEmpty()) continue;
                // remove duplicate of same bin and other obvious java\bin entries? keep others.
                if (normalizePath(t).equalsIgnoreCase(target)) continue;
                // avoid duplicated same-value entries
                boolean dup = false;
                for (String ex : parts) if (normalizePath(ex).equalsIgnoreCase(normalizePath(t))) { dup = true; break; }
                if (!dup) parts.add(t);
            }
        }
        parts.add(0, bin);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(';');
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    private String runPowerShell(String script) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(Arrays.asList("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", script));
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = readAll(p.getInputStream());
        p.waitFor();
        return out;
    }
    private void runPowerShellChecked(String script) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(Arrays.asList("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", script));
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = readAll(p.getInputStream());
        int code = p.waitFor();
        if (code != 0) throw new IOException("PowerShell falhou (" + code + "): " + out);
    }

    private String readAll(InputStream is) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) >= 0) {
            bos.write(buf, 0, n);
            if (bos.size() > 200000) break;
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private boolean isWindows() {
        return safe(System.getProperty("os.name")).toLowerCase(Locale.ROOT).contains("win");
    }

    // ---- install helpers ----

    private static final String HTTP_UA = "Noturno/2.0 (Windows; Java)";

    private String httpGet(String url) throws IOException {
        java.net.HttpURLConnection c = openHttp(url, "GET", "application/json");
        int code = c.getResponseCode();
        InputStream is = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
        if (is == null) throw new IOException("HTTP " + code + " ao consultar " + url);
        String body = readAll(is);
        try { is.close(); } catch (Exception ignored) {}
        if (code < 200 || code >= 300) throw new IOException("HTTP " + code + ": " + body);
        return body;
    }

    private void download(String url, File dest) throws IOException {
        java.net.HttpURLConnection c = openHttp(url, "GET", "application/octet-stream");
        int code = c.getResponseCode();
        if (code < 200 || code >= 300) {
            InputStream es = c.getErrorStream();
            String body = es == null ? "" : readAll(es);
            if (es != null) try { es.close(); } catch (Exception ignored) {}
            throw new IOException("HTTP " + code + " ao baixar JDK: " + body);
        }
        long total = c.getContentLengthLong();
        InputStream is = c.getInputStream();
        FileOutputStream fos = new FileOutputStream(dest);
        try {
            byte[] buf = new byte[8192]; int n; long got = 0; long last = 0;
            while ((n = is.read(buf)) >= 0) {
                fos.write(buf, 0, n);
                got += n;
                if (total > 0) {
                    int pct = 15 + (int) Math.min(50, (got * 50 / total));
                    installJob.percent = pct;
                    installJob.message = "Baixando pacote... " + (got / (1024 * 1024)) + " MB / " + (total / (1024 * 1024)) + " MB";
                } else if (got - last > 5 * 1024 * 1024) {
                    installJob.message = "Baixando pacote... " + (got / (1024 * 1024)) + " MB";
                    last = got;
                }
            }
        } finally {
            try { fos.close(); } catch (Exception ignored) {}
            try { is.close(); } catch (Exception ignored) {}
        }
    }

    private java.net.HttpURLConnection openHttp(String url, String method, String accept) throws IOException {
        String current = url;
        for (int i = 0; i < 5; i++) {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(current).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod(method);
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
            c.setRequestProperty("User-Agent", HTTP_UA);
            if (accept != null && !accept.isEmpty()) c.setRequestProperty("Accept", accept);
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                try { InputStream s = c.getInputStream(); if (s != null) s.close(); } catch (Exception ignored) { try { InputStream es = c.getErrorStream(); if (es != null) es.close(); } catch (Exception ignored2) {} }
                c.disconnect();
                if (isBlank(loc)) throw new IOException("Redirect sem Location ao acessar: " + current);
                java.net.URL base = new java.net.URL(current);
                current = new java.net.URL(base, loc).toString();
                continue;
            }
            return c;
        }
        throw new IOException("Muitos redirecionamentos ao acessar: " + url);
    }

    private void unzip(Path zip, Path dest) throws IOException {
        if (!Files.exists(dest)) Files.createDirectories(dest);
        java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(new BufferedInputStream(Files.newInputStream(zip)));
        try {
            java.util.zip.ZipEntry e;
            byte[] buf = new byte[8192];
            while ((e = zis.getNextEntry()) != null) {
                Path out = dest.resolve(e.getName()).normalize();
                if (!out.startsWith(dest.normalize())) throw new IOException("Entrada ZIP invalida: " + e.getName());
                if (e.isDirectory()) {
                    Files.createDirectories(out);
                } else {
                    if (out.getParent() != null) Files.createDirectories(out.getParent());
                    OutputStream os = Files.newOutputStream(out);
                    try { int n; while ((n = zis.read(buf)) >= 0) os.write(buf, 0, n); } finally { try { os.close(); } catch (Exception ignored) {} }
                }
                zis.closeEntry();
            }
        } finally {
            try { zis.close(); } catch (Exception ignored) {}
        }
    }

    private File findJdkHome(File root) {
        if (isJdkHome(root)) return root;
        File[] kids = root.listFiles();
        if (kids == null) return null;
        for (File k : kids) {
            if (isJdkHome(k)) return k;
            if (k.isDirectory()) {
                File[] g = k.listFiles();
                if (g != null) for (File gg : g) if (isJdkHome(gg)) return gg;
            }
        }
        return null;
    }

    private String sha256(File f) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        InputStream is = new FileInputStream(f);
        try {
            byte[] buf = new byte[8192]; int n;
            while ((n = is.read(buf)) >= 0) md.update(buf, 0, n);
        } finally { try { is.close(); } catch (Exception ignored) {} }
        byte[] d = md.digest();
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    // returns [name, link, checksum] for the .zip package (preferred)
    private String[] findZipPackage(String json) {
        String name = null, link = null, checksum = null;
        if (json == null) return new String[]{null, null, null};
        Matcher nm = Pattern.compile("\"name\"\\s*:\\s*\"([^\"]+\\.zip)\"", Pattern.CASE_INSENSITIVE).matcher(json);
        if (!nm.find()) {
            return new String[]{null, null, null};
        }
        name = nm.group(1);
        int center = nm.start();
        int from = Math.max(0, center - 3000);
        int to = Math.min(json.length(), center + 5000);
        String window = json.substring(from, to);
        // prefer link that points to a .zip
        Matcher lm = Pattern.compile("\"link\"\\s*:\\s*\"([^\"]+\\.zip[^\"]*)\"", Pattern.CASE_INSENSITIVE).matcher(window);
        if (lm.find()) {
            link = lm.group(1);
            int lpos = lm.start();
            // pick checksum closest to the zip link (can appear before or after)
            Matcher cm = Pattern.compile("\"checksum\"\\s*:\\s*\"([^\"]+)\"").matcher(window);
            int bestDist = Integer.MAX_VALUE;
            while (cm.find()) {
                int dist = Math.abs(cm.start() - lpos);
                if (dist < bestDist) { bestDist = dist; checksum = cm.group(1); }
            }
        } else {
            link = findJsonString(window, "link");
            checksum = findJsonString(window, "checksum");
        }
        if (isBlank(link)) {
            Matcher lm2 = Pattern.compile("\"link\"\\s*:\\s*\"([^\"]+\\.zip[^\"]*)\"", Pattern.CASE_INSENSITIVE).matcher(json);
            if (lm2.find()) link = lm2.group(1);
        }
        if (isBlank(checksum)) {
            if (!isBlank(link)) {
                int idx = json.indexOf(link);
                if (idx >= 0) {
                    String around = json.substring(Math.max(0, idx - 1500), Math.min(json.length(), idx + 1500));
                    checksum = findJsonString(around, "checksum");
                }
            }
            if (isBlank(checksum)) checksum = findJsonString(json, "checksum");
        }
        return new String[]{name, link, checksum};
    }
    private String findJsonString(String json, String key) {
        if (json == null) return null;
        Matcher m = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
        return m.find() ? m.group(1) : null;
    }

    private String urlEnc(String s) {
        try { return java.net.URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    private void deleteQuiet(File f) { try { if (f != null && f.exists()) f.delete(); } catch (Exception ignored) {} }
    private void closeQuiet(Closeable c) { try { if (c != null) c.close(); } catch (Exception ignored) {} }

    private String readWindowsMachineEnv(String name) {
        if (!isWindows()) return "";
        try {
            String ps = "[Environment]::GetEnvironmentVariable('" + name.replace("'", "''") + "','Machine')";
            String out = runPowerShell(ps);
            return out == null ? "" : out.trim();
        } catch (Exception e) {
            return "";
        }
    }

    private java.util.List<String> whereAll(String cmd) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        try {
            boolean win = isWindows();
            List<String> args = win ? Arrays.asList("cmd.exe", "/c", "where " + cmd) : Arrays.asList("which", "-a", cmd);
            ProcessBuilder pb = new ProcessBuilder(args);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            String txt = readAll(p.getInputStream());
            p.waitFor();
            for (String l : txt.split("\\r?\\n")) {
                String t = l.trim();
                if (t.isEmpty()) continue;
                if (new File(t).isFile() || t.toLowerCase(Locale.ROOT).endsWith(".exe")) out.add(t);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private java.util.List<String> detectPathConflicts(String userPath, String sysPath) {
        java.util.List<String> issues = new java.util.ArrayList<String>();
        java.util.Set<String> seen = new java.util.LinkedHashSet<String>();
        int javaBins = 0;
        for (String part : (safe(sysPath) + ";" + safe(userPath)).split(";")) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            String n = normalizePath(p).toLowerCase(Locale.ROOT);
            if (!seen.add(n)) issues.add("Entrada duplicada no PATH: " + p);
            if (n.endsWith("\\bin") && (n.contains("java") || n.contains("jdk") || n.contains("temurin") || n.contains("corretto") || n.contains("zulu"))) {
                javaBins++;
            }
        }
        if (javaBins > 2) issues.add("Multiplas entradas de JDK no PATH (" + javaBins + "). Isso pode causar conflito de versao.");
        return issues;
    }

    private boolean isSafeToDelete(String target) {
        String t = normalizePath(target).toLowerCase(Locale.ROOT);
        java.util.List<String> allowed = new java.util.ArrayList<String>();
        allowed.add(normalizePath(defaultInstallRoot()).toLowerCase(Locale.ROOT));
        allowed.add(normalizePath(Paths.get(System.getProperty("user.home"), ".noturno", "jdks").toString()).toLowerCase(Locale.ROOT));
        allowed.add(normalizePath(Paths.get(System.getProperty("user.home"), ".jdks").toString()).toLowerCase(Locale.ROOT));
        String pf = System.getenv("ProgramFiles");
        String pf86 = System.getenv("ProgramFiles(x86)");
        if (!isBlank(pf)) {
            allowed.add(normalizePath(new File(pf, "Java").getAbsolutePath()).toLowerCase(Locale.ROOT));
            allowed.add(normalizePath(new File(pf, "Eclipse Adoptium").getAbsolutePath()).toLowerCase(Locale.ROOT));
            allowed.add(normalizePath(new File(pf, "Eclipse Foundation").getAbsolutePath()).toLowerCase(Locale.ROOT));
            allowed.add(normalizePath(new File(pf, "Temurin").getAbsolutePath()).toLowerCase(Locale.ROOT));
            allowed.add(normalizePath(new File(pf, "Microsoft").getAbsolutePath()).toLowerCase(Locale.ROOT));
            allowed.add(normalizePath(new File(pf, "Zulu").getAbsolutePath()).toLowerCase(Locale.ROOT));
            allowed.add(normalizePath(new File(pf, "Amazon Corretto").getAbsolutePath()).toLowerCase(Locale.ROOT));
            allowed.add(normalizePath(new File(pf, "BellSoft").getAbsolutePath()).toLowerCase(Locale.ROOT));
            allowed.add(normalizePath(new File(pf, "Semeru").getAbsolutePath()).toLowerCase(Locale.ROOT));
            allowed.add(normalizePath(new File(pf, "SapMachine").getAbsolutePath()).toLowerCase(Locale.ROOT));
        }
        if (!isBlank(pf86)) {
            allowed.add(normalizePath(new File(pf86, "Java").getAbsolutePath()).toLowerCase(Locale.ROOT));
            allowed.add(normalizePath(new File(pf86, "Eclipse Adoptium").getAbsolutePath()).toLowerCase(Locale.ROOT));
        }
        for (String root : allowed) {
            if (isBlank(root)) continue;
            if (t.equals(root)) return true;
            if (t.startsWith(root + "\\")) return true;
        }
        return false;
    }

    private void deleteRecursive(File f) throws IOException {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursive(k);
        }
        if (!f.delete()) throw new IOException("Nao foi possivel excluir: " + f.getAbsolutePath());
    }

    // ---- config ----

    private static class Config {
        public String noturnoJdkPath;
        public String noturnoJdkId;
        public java.util.Map<String, String> projectJdks = new java.util.HashMap<String, String>();
    }

    public static class InstallJob {
        public volatile boolean running;
        public volatile String phase;
        public volatile int percent;
        public volatile String message;
        public volatile String error;
        public volatile String installedPath;
        public volatile String log = "";
    }

    private final InstallJob installJob = new InstallJob();

    private Config loadConfig() {
        try {
            if (Files.exists(configFile)) return MAPPER.readValue(configFile.toFile(), Config.class);
        } catch (Exception ignored) {}
        return new Config();
    }
    private void saveConfig(Config cfg) throws IOException {
        if (!Files.exists(configFile.getParent())) Files.createDirectories(configFile.getParent());
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(configFile.toFile(), cfg);
    }

    // ---- util ----

    private static String normalizePath(String p) {
        if (p == null) return "";
        try { return Paths.get(p).toAbsolutePath().normalize().toString(); }
        catch (Exception e) { return p.trim(); }
    }
    private static boolean isBlank(String s) { return s == null || s.trim().isEmpty(); }
    private static String safe(String s) { return s == null ? "" : s; }
    private static String firstNonBlank(String... vals) {
        if (vals == null) return "";
        for (String v : vals) if (!isBlank(v)) return v.trim();
        return "";
    }
    private static String unquote(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) return t.substring(1, t.length() - 1);
        return t;
    }
}
