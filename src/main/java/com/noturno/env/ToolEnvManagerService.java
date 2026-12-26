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
public class ToolEnvManagerService {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final Path configFile;
    private final Path backupDir;

    public ToolEnvManagerService() {
        String home = System.getProperty("user.home");
        Path base = Paths.get(home, ".noturno");
        this.configFile = base.resolve("tools-env.json");
        this.backupDir = base.resolve("backups");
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
        for (ToolInstallation it : list) {
            String p = normalizePath(it.getPath());
            it.setActiveWindows(!isBlank(winHome) && p.equalsIgnoreCase(normalizePath(winHome)));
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
