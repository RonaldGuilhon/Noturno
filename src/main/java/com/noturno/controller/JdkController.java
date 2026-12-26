package com.noturno.controller;

import com.noturno.env.JdkManagerService;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/jdk")
public class JdkController {

    private final JdkManagerService jdk;

    public JdkController(JdkManagerService jdk) {
        this.jdk = jdk;
    }

    @GetMapping("/status")
    public Object status(@RequestParam(value = "workspaceRoot", required = false) String workspaceRoot) {
        return jdk.status(workspaceRoot);
    }

    @GetMapping("/catalog")
    public Object catalog() {
        return jdk.catalog();
    }

    @PostMapping("/scan")
    public Object scan(@RequestParam(value = "workspaceRoot", required = false) String workspaceRoot) {
        return jdk.status(workspaceRoot);
    }

    @PostMapping("/select")
    public Object select(@RequestBody Map<String, Object> body) throws Exception {
        String path = body == null ? null : str(body.get("path"));
        return jdk.setNoturnoJdk(path);
    }

    @PostMapping("/select-project")
    public Object selectProject(@RequestBody Map<String, Object> body) throws Exception {
        String workspaceRoot = body == null ? null : str(body.get("workspaceRoot"));
        String path = body == null ? null : str(body.get("path"));
        return jdk.setProjectJdk(workspaceRoot, path);
    }

    @PostMapping("/verify")
    public Object verify(@RequestBody Map<String, Object> body) throws Exception {
        String path = body == null ? null : str(body.get("path"));
        return jdk.verifyJdk(path);
    }

    @PostMapping("/apply-windows")
    public Object applyWindows(@RequestBody Map<String, Object> body) throws Exception {
        String path = body == null ? null : str(body.get("path"));
        boolean confirm = body != null && Boolean.TRUE.equals(body.get("confirm"));
        String scope = body == null ? "user" : str(body.get("scope"));
        if (scope == null || scope.isEmpty()) scope = "user";
        return jdk.applyWindowsEnv(path, confirm, scope);
    }

    @PostMapping("/install")
    public Object install(@RequestBody Map<String, Object> body) throws Exception {
        int major = 0;
        if (body != null && body.get("major") instanceof Number) major = ((Number) body.get("major")).intValue();
        else if (body != null) try { major = Integer.parseInt(String.valueOf(body.get("major"))); } catch (Exception ignored) {}
        String targetDir = body == null ? null : str(body.get("targetDir"));
        if (major <= 0) throw new IllegalArgumentException("Informe a versao major (ex.: 17).");
        return jdk.installTemurin(major, targetDir);
    }

    @GetMapping("/install-status")
    public Object installStatus() {
        return jdk.getInstallJob();
    }

    @GetMapping("/diagnostics")
    public Object diagnostics(@RequestParam(value = "workspaceRoot", required = false) String workspaceRoot) throws Exception {
        return jdk.diagnostics(workspaceRoot);
    }

    @PostMapping("/remove")
    public Object remove(@RequestBody Map<String, Object> body) throws Exception {
        String path = body == null ? null : str(body.get("path"));
        boolean deleteFiles = body != null && Boolean.TRUE.equals(body.get("deleteFiles"));
        boolean confirm = body != null && Boolean.TRUE.equals(body.get("confirm"));
        return jdk.removeInstallation(path, deleteFiles, confirm);
    }

    @PostMapping("/toolchains-snippet")
    public Object toolchains(@RequestBody Map<String, Object> body) {
        String path = body == null ? "" : str(body.get("path"));
        String version = body == null ? "" : str(body.get("version"));
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("snippet", buildToolchainsSnippet(path, version));
        return out;
    }

    private static String buildToolchainsSnippet(String jdkHome, String version) {
        String v = (version == null || version.trim().isEmpty()) ? "17" : version.trim();
        // pega major se veio "17.0.10"
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)").matcher(v);
        if (m.find()) v = m.group(1);
        return "<toolchain>\n  <type>jdk</type>\n  <provides>\n    <version>" + v + "</version>\n  </provides>\n  <configuration>\n    <jdkHome>" + (jdkHome == null ? "" : jdkHome) + "</jdkHome>\n  </configuration>\n</toolchain>";
    }

    @GetMapping("/ping")
    public Map<String, Object> ping() {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("ok", Boolean.TRUE);
        return out;
    }

    private static String str(Object o) { return o == null ? "" : String.valueOf(o).trim(); }
}
