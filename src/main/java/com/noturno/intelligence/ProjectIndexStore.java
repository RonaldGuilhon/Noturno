package com.noturno.intelligence;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.noturno.intelligence.model.ProjectIndex;
import org.springframework.stereotype.Service;

import java.io.File;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Persistência do índice em <workspace>/.noturno/index/project-index.json.
 * O diretório .noturno é gerenciado pela IDE e fica fora da árvore do Explorer.
 */
@Service
public class ProjectIndexStore {

    public static final String NOTURNO_DIR = ".noturno";
    public static final String INDEX_DIR = "index";
    public static final String INDEX_FILE = "project-index.json";

    private final ObjectMapper mapper;

    public ProjectIndexStore() {
        this.mapper = new ObjectMapper();
        this.mapper.enable(SerializationFeature.INDENT_OUTPUT);
    }

    public Path indexFile(Path workspaceRoot) {
        return workspaceRoot.resolve(NOTURNO_DIR).resolve(INDEX_DIR).resolve(INDEX_FILE);
    }

    public void save(Path workspaceRoot, ProjectIndex index) {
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

    public ProjectIndex load(Path workspaceRoot) {
        try {
            File file = indexFile(workspaceRoot).toFile();
            if (!file.exists()) return null;
            return mapper.readValue(file, ProjectIndex.class);
        } catch (Exception e) {
            System.err.println("[index-load] erro: " + e.getMessage());
            e.printStackTrace();
            return null;
        }
    }

    public void clear(Path workspaceRoot) {
        try {
            Files.deleteIfExists(indexFile(workspaceRoot));
        } catch (Exception ignored) {
        }
    }
}
