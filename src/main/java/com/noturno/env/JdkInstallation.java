package com.noturno.env;

public class JdkInstallation {
    private String id;
    private String name;
    private String version;
    private int major;
    private String vendor;
    private String path;
    private String javaExe;
    private String javacExe;
    private String arch;
    private boolean hasJavac;
    private boolean activeNoturno;
    private boolean activeWindows;
    private boolean activeProject;
    /** Verdadeiro quando a versao major deste JDK corresponde a versao exigida pelo projeto. */
    private boolean recommended;
    private String source;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
    public int getMajor() { return major; }
    public void setMajor(int major) { this.major = major; }
    public String getVendor() { return vendor; }
    public void setVendor(String vendor) { this.vendor = vendor; }
    public String getPath() { return path; }
    public void setPath(String path) { this.path = path; }
    public String getJavaExe() { return javaExe; }
    public void setJavaExe(String javaExe) { this.javaExe = javaExe; }
    public String getJavacExe() { return javacExe; }
    public void setJavacExe(String javacExe) { this.javacExe = javacExe; }
    public String getArch() { return arch; }
    public void setArch(String arch) { this.arch = arch; }
    public boolean isHasJavac() { return hasJavac; }
    public void setHasJavac(boolean hasJavac) { this.hasJavac = hasJavac; }
    public boolean isActiveNoturno() { return activeNoturno; }
    public void setActiveNoturno(boolean activeNoturno) { this.activeNoturno = activeNoturno; }
    public boolean isActiveProject() { return activeProject; }
    public void setActiveProject(boolean activeProject) { this.activeProject = activeProject; }
    public boolean isActiveWindows() { return activeWindows; }
    public void setActiveWindows(boolean activeWindows) { this.activeWindows = activeWindows; }
    public boolean isRecommended() { return recommended; }
    public void setRecommended(boolean recommended) { this.recommended = recommended; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
}
