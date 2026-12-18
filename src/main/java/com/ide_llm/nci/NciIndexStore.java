package com.ide_llm.nci;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.ide_llm.intelligence.ProjectIndexStore;
import com.ide_llm.intelligence.model.ProjectIndex;
import com.ide_llm.nci.model.NciAnalysisMetadata;
import com.ide_llm.nci.model.NciCallGraph;
import com.ide_llm.nci.model.NciConstants;
import com.ide_llm.nci.model.NciDatabaseMap;
import com.ide_llm.nci.model.NciDependencyIndex;
import com.ide_llm.nci.model.NciFileIndex;
import com.ide_llm.nci.model.NciManifest;
import com.ide_llm.nci.model.NciReferenceIndex;
import com.ide_llm.nci.model.NciSymbolIndex;
import org.springframework.stereotype.Service;

import java.io.File;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Persistencia dos indices NCI dentro de .nocturne (gerenciado pela IDE). */
@Service
public class NciIndexStore {

    private final ObjectMapper mapper;
    private final ProjectIndexStore legacyStore;

    public NciIndexStore(ProjectIndexStore legacyStore) {
        this.legacyStore = legacyStore;
        this.mapper = new ObjectMapper();
        this.mapper.enable(SerializationFeature.INDENT_OUTPUT);
    }

    public Path nocturneDir(Path root) {
        return root.resolve(NciConstants.NCI_DIR);
    }

    public Path symbolsFile(Path root) {
        return nocturneDir(root).resolve(NciConstants.SYMBOLS_DIR).resolve(NciConstants.SYMBOLS_FILE);
    }

    public Path fileIndexFile(Path root) {
        return nocturneDir(root).resolve(NciConstants.INDEX_DIR).resolve(NciConstants.FILE_INDEX_FILE);
    }

    public Path metadataFile(Path root) {
        return nocturneDir(root).resolve(NciConstants.INDEX_DIR).resolve(NciConstants.METADATA_FILE);
    }

    public void saveProjectIndex(Path root, ProjectIndex index) {
        legacyStore.save(root, index);
    }

    public ProjectIndex loadProjectIndex(Path root) {
        return legacyStore.load(root);
    }

    public void saveFileIndex(Path root, NciFileIndex index) {
        write(fileIndexFile(root), index);
    }

    public NciFileIndex loadFileIndex(Path root) {
        return read(fileIndexFile(root), NciFileIndex.class);
    }

    public void saveMetadata(Path root, NciAnalysisMetadata metadata) {
        write(metadataFile(root), metadata);
    }

    public NciAnalysisMetadata loadMetadata(Path root) {
        return read(metadataFile(root), NciAnalysisMetadata.class);
    }

    public void saveSymbols(Path root, NciSymbolIndex index) {
        write(symbolsFile(root), index);
    }

    public NciSymbolIndex loadSymbols(Path root) {
        return read(symbolsFile(root), NciSymbolIndex.class);
    }

    public Path referencesFile(Path root) {
        return nocturneDir(root).resolve(NciConstants.SYMBOLS_DIR).resolve(NciConstants.REFERENCES_FILE);
    }

    public Path callGraphFile(Path root) {
        return nocturneDir(root).resolve(NciConstants.SYMBOLS_DIR).resolve(NciConstants.CALL_GRAPH_FILE);
    }

    public Path dependenciesFile(Path root) {
        return nocturneDir(root).resolve(NciConstants.SYMBOLS_DIR).resolve(NciConstants.DEPENDENCIES_FILE);
    }

    public Path databaseMapFile(Path root) {
        return nocturneDir(root).resolve(NciConstants.SYMBOLS_DIR).resolve(NciConstants.DATABASE_MAP_FILE);
    }

    public void saveReferences(Path root, NciReferenceIndex index) {
        write(referencesFile(root), index);
    }

    public NciReferenceIndex loadReferences(Path root) {
        return read(referencesFile(root), NciReferenceIndex.class);
    }

    public void saveCallGraph(Path root, NciCallGraph graph) {
        write(callGraphFile(root), graph);
    }

    public NciCallGraph loadCallGraph(Path root) {
        return read(callGraphFile(root), NciCallGraph.class);
    }

    public void saveDependencies(Path root, NciDependencyIndex index) {
        write(dependenciesFile(root), index);
    }

    public NciDependencyIndex loadDependencies(Path root) {
        return read(dependenciesFile(root), NciDependencyIndex.class);
    }

    public void saveDatabaseMap(Path root, NciDatabaseMap map) {
        write(databaseMapFile(root), map);
    }

    public NciDatabaseMap loadDatabaseMap(Path root) {
        return read(databaseMapFile(root), NciDatabaseMap.class);
    }

    public Path manifestFile(Path root) {
        return nocturneDir(root).resolve("manifest.json");
    }

    public void saveManifest(Path root, NciManifest manifest) {
        write(manifestFile(root), manifest);
    }

    public NciManifest loadManifest(Path root) {
        return read(manifestFile(root), NciManifest.class);
    }

    public Path aiCacheFile(Path root, String key) {
        return nocturneDir(root).resolve(NciConstants.CACHE_DIR).resolve("ai")
                .resolve(key + ".json");
    }

    public void saveAiCache(Path root, String key, com.ide_llm.nci.docs.NciAiExplanation value) {
        write(aiCacheFile(root, key), value);
    }

    public com.ide_llm.nci.docs.NciAiExplanation loadAiCache(Path root, String key) {
        return read(aiCacheFile(root, key), com.ide_llm.nci.docs.NciAiExplanation.class);
    }

    private void write(Path file, Object value) {
        try {
            Path parent = file.getParent();
            if (parent != null) Files.createDirectories(parent);
            Path tmp = file.resolveSibling(file.getFileName().toString() + ".tmp");
            mapper.writeValue(tmp.toFile(), value);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            throw new RuntimeException("NCI: falha ao salvar " + file + ": " + e.getMessage(), e);
        }
    }

    private <T> T read(Path file, Class<T> type) {
        try {
            File f = file.toFile();
            if (!f.exists()) return null;
            return mapper.readValue(f, type);
        } catch (Exception e) {
            System.err.println("[nci-index] falha ao ler " + file + ": " + e.getMessage());
            return null;
        }
    }
}
