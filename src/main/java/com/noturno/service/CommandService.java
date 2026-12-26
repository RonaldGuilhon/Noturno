package com.noturno.service;

import com.noturno.config.OllamaConfig;
import com.noturno.env.JdkManagerService;
import com.noturno.model.ExecRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class CommandService {

    public static final List<String> ALLOWED_COMMANDS = Arrays.asList(
            "ls", "dir", "pwd", "echo", "cat", "type", "head", "tail", "wc",
            "find", "grep", "tree",
            "mkdir", "touch", "cp", "mv", "cd",
            "date", "whoami", "hostname", "where", "which",
            "git",
            "python", "python3", "pip", "pip3",
            "node", "npm", "npx", "ng", "yarn", "pnpm",
            "mvn", "mvnw", "gradle", "gradlew",
            "java", "javac",
            "dotnet"
    );

    public static final List<String> BLOCKED_COMMANDS = Arrays.asList(
            "rm", "del", "rmdir", "remove-item",
            "curl", "wget",
            "docker", "docker-compose",
            "format", "fdisk", "mkfs",
            "shutdown", "reboot", "halt",
            "net", "netsh", "iptables", "reg",
            "sudo", "su", "runas",
            "powershell", "pwsh", "cmd"
    );

    private static final Pattern COMMAND_PATTERN = Pattern.compile("^[a-zA-Z0-9_\\-\\.\\/\\\\]+");

    /** Tempo maximo (segundos) que um comando pode rodar quando o cliente pede um timeout maior. */
    private static final int MAX_TIMEOUT_SECONDS = 600;

    /** Tempo maximo (segundos) padrao de execucao de um comando. */
    private static final int DEFAULT_TIMEOUT_SECONDS = 30;

    private final WorkspaceService workspaceService;

    @Autowired(required = false)
    private JdkManagerService jdkManagerService;

    @Autowired(required = false)
    private com.noturno.env.ToolEnvManagerService toolEnvManagerService;

    public CommandService(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    public ExecResult execute(ExecRequest request) {
        String command = request.getCommand();
        if (command == null || command.trim().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "command is required");
        }

        String trimmed = command.trim();
        Matcher matcher = COMMAND_PATTERN.matcher(trimmed);
        if (!matcher.find()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Invalid command format");
        }

        String cmdName = matcher.group(0)
                .replaceAll("[/\\\\].*", "")
                .toLowerCase();

        if (cmdName.endsWith(".exe") || cmdName.endsWith(".cmd") || cmdName.endsWith(".bat")) {
            cmdName = cmdName.substring(0, cmdName.lastIndexOf("."));
        }

        if (BLOCKED_COMMANDS.contains(cmdName.toLowerCase())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Command blocked for security: " + cmdName);
        }

        if (!ALLOWED_COMMANDS.contains(cmdName)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Command not allowed: " + cmdName);
        }

        Path workspaceRoot = workspaceService.getWorkspaceRoot();
        Path cwd = workspaceRoot;
        if (request.getCwd() != null && !request.getCwd().trim().isEmpty()) {
            Path candidate = Paths.get(request.getCwd());
            if (!candidate.isAbsolute()) {
                candidate = workspaceRoot.resolve(candidate);
            }
            candidate = candidate.toAbsolutePath().normalize();
            if (java.nio.file.Files.isDirectory(candidate)) {
                cwd = candidate;
            } else {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "cwd does not exist: " + candidate);
            }
        }

        try {
            List<String> args = buildCommandArgs(trimmed, cmdName);
            ProcessBuilder pb = new ProcessBuilder(args);
            pb.directory(cwd.toFile());
            pb.redirectErrorStream(true);
            applyNoturnoJdkEnv(pb);

            Process process = pb.start();
            StringBuilder output = new StringBuilder();

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), "UTF-8"))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append("\n");
                    if (output.length() > 20000) {
                        output.append("\n[output truncated]\n");
                        break;
                    }
                }
            }

            boolean finished = process.waitFor(resolveTimeout(request), java.util.concurrent.TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return new ExecResult(output.toString().trim() + "\n[process timed out]", -1);
            }
            int exitCode = process.exitValue();
            return new ExecResult(output.toString().trim(), exitCode);

        } catch (IOException e) {
            return new ExecResult("Command not found or I/O error: " + e.getMessage(), -1);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new ExecResult("Command interrupted: " + e.getMessage(), -1);
        }
    }

    /** Timeout respeitando o pedido do cliente, limitado a MAX_TIMEOUT_SECONDS. */
    private int resolveTimeout(ExecRequest request) {
        Integer requested = request.getTimeoutSeconds();
        if (requested == null || requested <= 0) return DEFAULT_TIMEOUT_SECONDS;
        return Math.min(requested, MAX_TIMEOUT_SECONDS);
    }

    private List<String> buildCommandArgs(String command, String cmdName) {
        boolean isWindows = System.getProperty("os.name", "").toLowerCase().contains("win");
        if (isWindows) {
            // On Windows, run via cmd.exe to support built-ins and .cmd/.bat shims (npm, ng, npx, mvn, etc.)
            // Block basic shell chaining/redirection to reduce abuse risk.
            if (containsUnsafeShellChars(command)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Shell operators are not allowed (use one command at a time).");
            }
            List<String> args = new ArrayList<>();
            args.add("cmd.exe");
            args.add("/c");
            args.add(command);
            return args;
        }
        if (containsUnsafeShellChars(command)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Shell operators are not allowed (use one command at a time).");
        }
        return parseCommand(command);
    }

    private boolean containsUnsafeShellChars(String command) {
        // allow letters/numbers/space/._-\/:"'= and common path chars; block chaining/redirection/subshell
        if (command.matches(".*[&|;<>`].*") || command.contains("$(")) return true;
        // cmd.exe: expansao de variaveis (%) e caracteres de escape (^ !) permitem evasao
        if (command.matches(".*[%^!].*")) return true;
        // Block control chars (inclui quebras de linha usadas para encadear comandos)
        for (int i = 0; i < command.length(); i++) {
            if (command.charAt(i) < 0x20) return true;
        }
        return false;
    }

    private List<String> parseCommand(String command) {
        List<String> args = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;

        for (int i = 0; i < command.length(); i++) {
            char c = command.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (c == ' ' && !inQuotes) {
                if (current.length() > 0) {
                    args.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(c);
            }
        }
        if (current.length() > 0) {
            args.add(current.toString());
        }
        return args;
    }

    public static class ExecResult {
        private String output;
        private int exitCode;

        public ExecResult() {}

        public ExecResult(String output, int exitCode) {
            this.output = output;
            this.exitCode = exitCode;
        }

        public String getOutput() { return output; }
        public void setOutput(String output) { this.output = output; }
        public int getExitCode() { return exitCode; }
        public void setExitCode(int exitCode) { this.exitCode = exitCode; }
    }
    private void applyNoturnoJdkEnv(ProcessBuilder pb) {
        try {
            if (pb == null) return;
            String workspaceRoot = null;
            try { if (workspaceService != null && workspaceService.getWorkspaceRoot() != null) workspaceRoot = workspaceService.getWorkspaceRoot().toString(); } catch (Exception ignored) {}
            java.util.Map<String, String> env = pb.environment();
            if (jdkManagerService != null) {
                String javaHome = jdkManagerService.getJavaHomeForWorkspace(workspaceRoot);
                applyToolHomeEnv(env, "JAVA_HOME", javaHome);
            }
            if (toolEnvManagerService != null) {
                applyToolHomeEnv(env, "MAVEN_HOME", toolEnvManagerService.getHomeForWorkspace("maven", workspaceRoot));
                String mv = env.get("MAVEN_HOME");
                if (mv != null && !mv.trim().isEmpty()) env.put("M2_HOME", mv);
                applyToolHomeEnv(env, "GLASSFISH_HOME", toolEnvManagerService.getHomeForWorkspace("glassfish", workspaceRoot));
            }
        } catch (Exception ignored) {
            // nao bloqueia execucao de comandos
        }
    }

    private void applyToolHomeEnv(java.util.Map<String, String> env, String homeName, String home) {
        if (home == null || home.trim().isEmpty()) return;
        java.io.File bin = new java.io.File(home, "bin");
        env.put(homeName, home);
        if (!bin.isDirectory()) return;
        String pathKey = "PATH";
        for (String k : env.keySet()) { if ("PATH".equalsIgnoreCase(k)) { pathKey = k; break; } }
        String oldPath = env.get(pathKey);
        String binPath = bin.getAbsolutePath();
        if (oldPath == null || oldPath.trim().isEmpty()) {
            env.put(pathKey, binPath);
        } else if (!oldPath.toLowerCase().startsWith(binPath.toLowerCase() + ";") && !oldPath.equalsIgnoreCase(binPath)) {
            env.put(pathKey, binPath + ";" + oldPath);
        }
    }

}
