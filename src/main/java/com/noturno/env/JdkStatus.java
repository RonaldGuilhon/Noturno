package com.noturno.env;

import java.util.ArrayList;
import java.util.List;

public class JdkStatus {
    private String noturnoJdkPath;
    private String noturnoJdkId;
    private String windowsJavaHome;
    private String windowsPath;
    private String javaVersionLine;
    private String javacVersionLine;
    private String activeJavaExe;
    private String activeJavacExe;
    private String projectJdkPath;
    /** Versao Java exigida pelo projeto (detectada de pom.xml/build.gradle), ou null. */
    private String projectJavaVersion;
    private List<JdkInstallation> installations = new ArrayList<JdkInstallation>();
    private List<String> warnings = new ArrayList<String>();

    public String getNoturnoJdkPath() { return noturnoJdkPath; }
    public void setNoturnoJdkPath(String noturnoJdkPath) { this.noturnoJdkPath = noturnoJdkPath; }
    public String getNoturnoJdkId() { return noturnoJdkId; }
    public void setNoturnoJdkId(String noturnoJdkId) { this.noturnoJdkId = noturnoJdkId; }
    public String getWindowsJavaHome() { return windowsJavaHome; }
    public void setWindowsJavaHome(String windowsJavaHome) { this.windowsJavaHome = windowsJavaHome; }
    public String getWindowsPath() { return windowsPath; }
    public void setWindowsPath(String windowsPath) { this.windowsPath = windowsPath; }
    public String getJavaVersionLine() { return javaVersionLine; }
    public void setJavaVersionLine(String javaVersionLine) { this.javaVersionLine = javaVersionLine; }
    public String getJavacVersionLine() { return javacVersionLine; }
    public void setJavacVersionLine(String javacVersionLine) { this.javacVersionLine = javacVersionLine; }
    public String getActiveJavaExe() { return activeJavaExe; }
    public void setActiveJavaExe(String activeJavaExe) { this.activeJavaExe = activeJavaExe; }
    public String getActiveJavacExe() { return activeJavacExe; }
    public void setActiveJavacExe(String activeJavacExe) { this.activeJavacExe = activeJavacExe; }
    public String getProjectJdkPath() { return projectJdkPath; }
    public void setProjectJdkPath(String projectJdkPath) { this.projectJdkPath = projectJdkPath; }
    public String getProjectJavaVersion() { return projectJavaVersion; }
    public void setProjectJavaVersion(String projectJavaVersion) { this.projectJavaVersion = projectJavaVersion; }
    public List<JdkInstallation> getInstallations() { return installations; }
    public void setInstallations(List<JdkInstallation> installations) { this.installations = installations; }
    public List<String> getWarnings() { return warnings; }
    public void setWarnings(List<String> warnings) { this.warnings = warnings; }
}
