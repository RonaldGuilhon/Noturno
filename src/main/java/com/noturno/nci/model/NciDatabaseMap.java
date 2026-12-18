package com.noturno.nci.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.ArrayList;
import java.util.List;

/** Mapa de banco: apenas evidencias estruturais. NUNCA guarda valores de credenciais. */
@JsonIgnoreProperties(ignoreUnknown = true)
public class NciDatabaseMap {

    public static class Connection {
        public String property;
        public String driver;
        public boolean valueRedacted = true;
        public boolean tested;
        public String mode;
        public String evidenceFile;
        public String confidence;
    }

    public static class Table {
        public String name;
        public String evidenceFile;
        public int line;
        public List<String> columns = new ArrayList<String>();
        public List<String> primaryKeys = new ArrayList<String>();
        public List<String> foreignKeys = new ArrayList<String>();
        public String confidence;
    }

    public static class Entity {
        public String name;
        public String tableName;
        public String evidenceFile;
        public int line;
        public String confidence;
    }

    public int schemaVersion = NciConstants.SCHEMA_VERSION;
    public String projectId;
    public long generatedAt;
    public List<Connection> connections = new ArrayList<Connection>();
    public List<Table> tables = new ArrayList<Table>();
    public List<Entity> entities = new ArrayList<Entity>();
    public String message;

    public NciDatabaseMap() {
    }
}
