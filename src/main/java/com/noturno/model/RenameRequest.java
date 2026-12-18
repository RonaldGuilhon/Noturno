package com.noturno.model;

public class RenameRequest {

    private String oldPath;
    private String newPath;

    public RenameRequest() {}

    public String getOldPath() { return oldPath; }
    public void setOldPath(String oldPath) { this.oldPath = oldPath; }
    public String getNewPath() { return newPath; }
    public void setNewPath(String newPath) { this.newPath = newPath; }
}
