package com.noturno.env;

public class ToolInstallation {
    private String id;
    private String name;
    private String version;
    private String path;
    private String exe;
    private String source;
    private boolean activeWindows;
    private boolean activeNoturno;
    private boolean activeProject;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
    public String getPath() { return path; }
    public void setPath(String path) { this.path = path; }
    public String getExe() { return exe; }
    public void setExe(String exe) { this.exe = exe; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public boolean isActiveWindows() { return activeWindows; }
    public void setActiveWindows(boolean activeWindows) { this.activeWindows = activeWindows; }
    public boolean isActiveNoturno() { return activeNoturno; }
    public void setActiveNoturno(boolean activeNoturno) { this.activeNoturno = activeNoturno; }
    public boolean isActiveProject() { return activeProject; }
    public void setActiveProject(boolean activeProject) { this.activeProject = activeProject; }
}
