package com.noturno.service;

import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Regras do projeto (estilo TRAE/Cursor): le arquivos de regras do workspace e devolve um
 * bloco que entra no system prompt da IA. Locais procurados, em ordem:
 *
 * <ul>
 *   <li>&lt;raiz&gt;/.noturno/rules.md (arquivo unico)</li>
 *   <li>&lt;raiz&gt;/.noturno/rules/*.md ou *.txt (varios arquivos, ordem alfabetica)</li>
 * </ul>
 *
 * As regras tem prioridade sobre preferencias gerais do modelo.
 */
@Service
public class ProjectRulesService {

    private static final int MAX_FILES = 20;
    private static final int MAX_CHARS = 24000;

    private final WorkspaceService workspaceService;

    public ProjectRulesService(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    /** Bloco de regras do projeto para o system prompt. Retorna "" quando nao ha regras. */
    public String buildRulesContext() {
        Path root;
        try {
            root = workspaceService.getWorkspaceRoot();
        } catch (Exception e) {
            return "";
        }
        if (root == null) return "";

        List<Path> files = new ArrayList<Path>();
        Path metaDir = root.resolve(".noturno");
        Path single = metaDir.resolve("rules.md");
        Path dir = metaDir.resolve("rules");
        try {
            if (Files.isRegularFile(single)) files.add(single);
            if (Files.isDirectory(dir)) {
                try (Stream<Path> stream = Files.list(dir)) {
                    stream.filter(Files::isRegularFile)
                          .filter(ProjectRulesService::isRuleFile)
                          .sorted()
                          .forEach(files::add);
                }
            }
        } catch (Exception ignored) {
            // sem regras acessaveis
        }
        if (files.isEmpty()) return "";

        StringBuilder sb = new StringBuilder();
        sb.append("=== REGRAS DO PROJETO (.noturno/rules) ===\n");
        sb.append("Siga estas regras do projeto em TODAS as respostas e alteracoes de codigo. ");
        sb.append("Elas tem prioridade sobre preferencias gerais do modelo.\n\n");

        int used = 0;
        int count = 0;
        for (Path p : files) {
            if (count >= MAX_FILES || used >= MAX_CHARS) break;
            String content;
            try {
                content = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
            } catch (Exception e) {
                continue;
            }
            if (content == null || content.trim().isEmpty()) continue;

            String rel = root.relativize(p).toString().replace('\\', '/');
            String body = content.trim();
            String block = "--- " + rel + " ---\n" + body + "\n\n";
            if (used + block.length() > MAX_CHARS) {
                int room = Math.max(0, MAX_CHARS - used);
                block = block.substring(0, Math.min(block.length(), room)) + "\n... [regras truncadas]\n";
            }
            sb.append(block);
            used += block.length();
            count++;
        }
        return sb.toString();
    }

    private static boolean isRuleFile(Path p) {
        String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".md") || name.endsWith(".txt");
    }
}
