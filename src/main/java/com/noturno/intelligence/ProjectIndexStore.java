package com.noturno.intelligence;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.noturno.intelligence.model.FileAnalysis;
import com.noturno.intelligence.model.ProjectIndex;
import com.noturno.model.IndexedFile;
import com.noturno.repository.IndexedFileRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.File;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Persistencia do indice de Project Intelligence. Alem do arquivo portatil
 * <workspace>/.noturno/index/project-index.json, grava cada arquivo analisado no
 * H2 (tabela project_indexed_file) para consulta e indexacao incremental.
 */
@Service
public class ProjectIndexStore {

    public static final String NOTURNO_DIR = ".noturno";
    public static final String INDEX_DIR = "index";
    public static final String INDEX_FILE = "project-index.json";

    private final IndexedFileRepository repository;
    private final ObjectMapper mapper;

    /** Construtor sem H2 (usado em testes que nao carregam o contexto Spring). */
    public ProjectIndexStore() {
        this(null);
    }

    @Autowired
    public ProjectIndexStore(IndexedFileRepository repository) {
        this.repository = repository;
        this.mapper = new ObjectMapper();
        this.mapper.enable(SerializationFeature.INDENT_OUTPUT);
    }

    public Path indexFile(Path workspaceRoot) {
        return workspaceRoot.resolve(NOTURNO_DIR).resolve(INDEX_DIR).resolve(INDEX_FILE);
    }

    @Transactional
    public void save(Path workspaceRoot, ProjectIndex index) {
        writeJson(workspaceRoot, index);
        if (repository != null) persistToH2(index);
    }

    public ProjectIndex load(Path workspaceRoot) {
        if (repository != null) {
            ProjectIndex fromDb = loadFromH2(workspaceRoot);
            if (fromDb != null) return fromDb;
        }
        return loadJson(workspaceRoot);
    }

    @Transactional
    public void clear(Path workspaceRoot) {
        try {
            Files.deleteIfExists(indexFile(workspaceRoot));
        } catch (Exception ignored) {
        }
        if (repository != null) {
            try {
                repository.deleteByWorkspaceKey(workspaceRoot.toString());
            } catch (Exception ignored) {
            }
        }
    }

    // ---------------------------------------------------------------------
    // Arquivo JSON portatil
    // ---------------------------------------------------------------------

    private void writeJson(Path workspaceRoot, ProjectIndex index) {
        try {
            Path file = indexFile(workspaceRoot);
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(INDEX_FILE + ".tmp");
            mapper.writeValue(tmp.toFile(), index);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            throw new RuntimeException("Não foi possível salvar o índice do projeto: " + e.getMessage(), e);
        }
    }

    private ProjectIndex loadJson(Path workspaceRoot) {
        try {
            File file = indexFile(workspaceRoot).toFile();
            if (!file.exists()) return null;
            return mapper.readValue(file, ProjectIndex.class);
        } catch (Exception e) {
            System.err.println("[index-load] erro: " + e.getMessage());
            return null;
        }
    }

    // ---------------------------------------------------------------------
    // H2
    // ---------------------------------------------------------------------

    @Transactional
    void persistToH2(ProjectIndex index) {
        if (index == null || index.root == null) return;
        try {
            repository.deleteByWorkspaceKey(index.root);
            List<IndexedFile> rows = new ArrayList<IndexedFile>();
            if (index.files != null) {
                for (FileAnalysis fa : index.files) {
                    if (fa == null || fa.file == null) continue;
                    IndexedFile row = new IndexedFile();
                    row.setWorkspaceKey(index.root);
                    row.setFilePath(fa.file);
                    row.setHash(fa.hash);
                    row.setAnalysisJson(mapper.writeValueAsString(fa));
                    row.setUpdatedAt(LocalDateTime.now());
                    rows.add(row);
                }
            }
            repository.saveAll(rows);
        } catch (Exception e) {
            // Nao interrompe o fluxo: o indice em JSON permanece valido.
            System.err.println("[index-h2] erro ao persistir indice: " + e.getMessage());
        }
    }

    private ProjectIndex loadFromH2(Path workspaceRoot) {
        try {
            String key = workspaceRoot.toString();
            List<IndexedFile> rows = repository.findByWorkspaceKey(key);
            if (rows == null || rows.isEmpty()) return null;
            ProjectIndex index = new ProjectIndex(key);
            Map<String, Integer> languages = new LinkedHashMap<String, Integer>();
            int analyzed = 0;
            int symbols = 0;
            long generatedAt = 0L;
            for (IndexedFile row : rows) {
                if (row.getAnalysisJson() == null) continue;
                FileAnalysis fa = mapper.readValue(row.getAnalysisJson(), FileAnalysis.class);
                index.files.add(fa);
                String lang = fa.language == null ? "other" : fa.language;
                Integer count = languages.get(lang);
                languages.put(lang, count == null ? 1 : count + 1);
                if (fa.symbols != null) symbols += fa.symbols.size();
                if (fa.error == null) analyzed++;
                if (row.getUpdatedAt() != null) {
                    generatedAt = Math.max(generatedAt, row.getUpdatedAt().toEpochSecond(java.time.ZoneOffset.UTC));
                }
            }
            if (index.files.isEmpty()) return null;
            index.fileCount = index.files.size();
            index.analyzedFiles = analyzed;
            index.symbolCount = symbols;
            index.languages = languages;
            index.generatedAt = generatedAt > 0 ? generatedAt * 1000L : System.currentTimeMillis();
            return index;
        } catch (Exception e) {
            System.err.println("[index-h2-load] erro: " + e.getMessage());
            return null;
        }
    }
}
