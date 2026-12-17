package com.ide_llm.intelligence;

import com.ide_llm.intelligence.model.CodeSymbol;
import com.ide_llm.intelligence.model.FileAnalysis;
import com.ide_llm.intelligence.model.ProjectIndex;
import com.ide_llm.service.WorkspaceService;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Map;

@Service
public class KnowledgeBaseService {

    private final WorkspaceService workspaceService;
    private final ProjectIntelligenceService intelligenceService;

    public KnowledgeBaseService(WorkspaceService workspaceService,
                                ProjectIntelligenceService intelligenceService) {
        this.workspaceService = workspaceService;
        this.intelligenceService = intelligenceService;
    }

    public synchronized Path generate() throws IOException {
        ProjectIndex index = intelligenceService.scan(false);
        Path root = workspaceService.getWorkspaceRoot();
        Path docsDir = root.resolve(".nocturne").resolve("docs");
        Files.createDirectories(docsDir);

        write(docsDir.resolve("overview.md"), buildOverview(index));
        write(docsDir.resolve("symbols.md"), buildSymbols(index));
        write(docsDir.resolve("dependencies.md"), buildDependencies(index));
        return docsDir;
    }

    public Path docsDir() {
        return workspaceService.getWorkspaceRoot().resolve(".nocturne").resolve("docs");
    }

    private void write(Path file, String content) throws IOException {
        Files.write(file, content.getBytes(StandardCharsets.UTF_8));
    }

    private String buildOverview(ProjectIndex index) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Visao Geral do Projeto\n\n");
        sb.append("- Raiz: `").append(safe(index.root)).append("`\n");
        sb.append("- Gerado em: ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date())).append("\n");
        sb.append("- Arquivos analisados: ").append(index.analyzedFiles).append("/").append(index.fileCount).append("\n");
        sb.append("- Simbolos: ").append(index.symbolCount).append("\n\n");
        sb.append("## Linguagens\n\n");
        if (index.languages == null || index.languages.isEmpty()) {
            sb.append("(nenhuma)\n");
        } else {
            for (Map.Entry<String, Integer> e : index.languages.entrySet()) {
                sb.append("- ").append(safe(e.getKey())).append(": ").append(e.getValue()).append("\n");
            }
        }
        sb.append("\n## Arquivos\n\n");
        if (index.files == null || index.files.isEmpty()) {
            sb.append("(nenhum arquivo indexado)\n");
        } else {
            for (FileAnalysis fa : index.files) {
                if (fa == null) continue;
                sb.append("- `").append(safe(fa.file)).append("`");
                if (fa.language != null) sb.append(" _(").append(safe(fa.language)).append(")_");
                if (fa.symbols != null && !fa.symbols.isEmpty()) sb.append(" — ").append(fa.symbols.size()).append(" simbolo(s)");
                if (fa.error != null) sb.append(" — erro: ").append(safe(fa.error));
                sb.append("\n");
            }
        }
        sb.append("\n## Documentos\n\n");
        sb.append("- [Simbolos](symbols.md)\n");
        sb.append("- [Dependencias](dependencies.md)\n");
        return sb.toString();
    }

    private String buildSymbols(ProjectIndex index) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Simbolos do Projeto\n\n");
        sb.append("Gerado a partir do indice do Project Intelligence.\n\n");
        if (index.files == null) return sb.toString();
        for (FileAnalysis fa : index.files) {
            if (fa == null) continue;
            sb.append("## `").append(safe(fa.file)).append("`\n\n");
            if (fa.symbols == null || fa.symbols.isEmpty()) {
                sb.append("(nenhum simbolo)\n\n");
                continue;
            }
            for (CodeSymbol s : fa.symbols) {
                if (s == null) continue;
                sb.append("- ").append(safe(s.kind)).append(" **").append(safe(s.name)).append("**");
                if (s.startLine > 0) sb.append(" (linha ").append(s.startLine).append(")");
                if (s.parent != null && !s.parent.isEmpty()) sb.append(" — pai: `").append(safe(s.parent)).append("`");
                if (s.signature != null && !s.signature.isEmpty()) sb.append("\n  - `").append(safe(s.signature)).append("`");
                sb.append("\n");
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    private String buildDependencies(ProjectIndex index) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Dependencias / Referencias\n\n");
        Map<String, Object> deps = intelligenceService.dependencies();
        if (deps == null || deps.isEmpty()) {
            sb.append("(sem dados - execute a analise)\n");
            return sb.toString();
        }
        appendList(sb, "Imports/Dependencias", deps.get("imports"));
        appendList(sb, "Extends", deps.get("extends"));
        appendList(sb, "Implements", deps.get("implements"));
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private void appendList(StringBuilder sb, String title, Object value) {
        sb.append("## ").append(title).append("\n\n");
        if (!(value instanceof List)) {
            sb.append("(nenhum)\n\n");
            return;
        }
        List<?> list = (List<?>) value;
        if (list.isEmpty()) {
            sb.append("(nenhum)\n\n");
            return;
        }
        for (Object o : list) {
            sb.append("- `").append(safe(String.valueOf(o))).append("`\n");
        }
        sb.append("\n");
    }

    private String safe(String s) {
        return s == null ? "" : s.replace("`", "'");
    }
}
