package com.ide_llm.nci.docs;

import com.ide_llm.nci.NciIndexStore;
import com.ide_llm.nci.model.NciAnalysisBundle;
import com.ide_llm.nci.model.NciDoc;
import com.ide_llm.nci.model.NciFileEntry;
import com.ide_llm.nci.model.NciSymbol;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Valida integridade dos documentos gerados antes de fechar o manifesto. */
@Component
public class NciValidator {

    private static final Pattern MD_LINK = Pattern.compile("\\[[^\\]]*\\]\\(([^)]+)\\)");
    private final NciSecretRedactor redactor;

    public NciValidator(NciSecretRedactor redactor) {
        this.redactor = redactor;
    }

    public List<String> validate(Path root, List<NciDoc> docs, NciAnalysisBundle bundle) {
        List<String> issues = new ArrayList<String>();
        if (docs == null) return issues;

        NciIndexStore paths = new NciIndexStore(null);
        Path nocturne = paths.nocturneDir(root);
        Set<String> symbolIds = new HashSet<String>();
        Map<String, String> hashes = new HashMap<String, String>();
        if (bundle != null) {
            if (bundle.symbols != null && bundle.symbols.symbols != null) {
                for (NciSymbol s : bundle.symbols.symbols) if (s != null && s.id != null) symbolIds.add(s.id);
            }
            if (bundle.fileIndex != null && bundle.fileIndex.files != null) {
                for (NciFileEntry e : bundle.fileIndex.files) {
                    if (e != null && e.path != null) hashes.put(e.path, e.hash);
                }
            }
        }

        for (NciDoc d : docs) {
            if (d.content == null || d.content.trim().isEmpty()) {
                issues.add("Documento vazio: " + d.path);
                continue;
            }
            if (!d.content.contains("nci-id:")) {
                issues.add("Front-matter ausente: " + d.path);
            }
            if (redactor.containsSecret(d.content)) {
                issues.add("Possível valor sensível em: " + d.path);
            }

            Path docFile = nocturne.resolve(d.path).normalize();
            if (!docFile.startsWith(nocturne) || !Files.isRegularFile(docFile)) {
                issues.add("Arquivo do documento não encontrado: " + d.path);
                continue;
            }

            Matcher links = MD_LINK.matcher(d.content);
            while (links.find()) {
                String target = links.group(1).split("#")[0].trim();
                if (target.isEmpty() || target.startsWith("nci://") || target.startsWith("http")
                        || target.startsWith("mailto:")) continue;
                if (target.startsWith("#")) continue;
                Path resolved = docFile.getParent().resolve(target).normalize();
                boolean insideDocs = resolved.startsWith(nocturne);
                boolean insideWorkspace = resolved.startsWith(root);
                if ((!insideDocs && !insideWorkspace) || !Files.exists(resolved)) {
                    issues.add("Link quebrado em " + d.path + ": " + target);
                }
            }

            Matcher symbolRefs = Pattern.compile("nci://symbol/([A-Za-z0-9]+)").matcher(d.content);
            while (symbolRefs.find()) {
                if (!symbolIds.contains(symbolRefs.group(1))) {
                    issues.add("Símbolo inexistente em " + d.path + ": " + symbolRefs.group(1));
                }
            }

            if ("file".equals(d.kind) && d.source != null && !d.source.isEmpty()) {
                String expected = hashes.get(d.source);
                if (expected != null && !expected.equals(d.sourceHash)) {
                    issues.add("Hash desatualizado em " + d.path);
                }
            }
        }
        return issues;
    }
}
