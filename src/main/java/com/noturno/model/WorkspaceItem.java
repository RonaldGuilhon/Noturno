package com.noturno.model;

public class WorkspaceItem {

    private String path;
    private String type; // "file" or "folder"

    public WorkspaceItem() {}

    public WorkspaceItem(String path, String type) {
        this.path = path;
        this.type = type;
    }

    public String getPath() { return path; }
    public void setPath(String path) { this.path = path; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
}
