package com.noturno.env;

import java.util.ArrayList;
import java.util.List;

public class ToolStatus {
    private String tool;
    private String envHomeName;
    private String windowsHome;
    private String noturnoHome;
    private String projectHome;
    private String activeExe;
    private String versionLine;
    private List<ToolInstallation> installations = new ArrayList<ToolInstallation>();
    private List<String> warnings = new ArrayList<String>();

    public String getTool() { return tool; }
    public void setTool(String tool) { this.tool = tool; }
    public String getEnvHomeName() { return envHomeName; }
    public void setEnvHomeName(String envHomeName) { this.envHomeName = envHomeName; }
    public String getWindowsHome() { return windowsHome; }
    public void setWindowsHome(String windowsHome) { this.windowsHome = windowsHome; }
    public String getNoturnoHome() { return noturnoHome; }
    public void setNoturnoHome(String noturnoHome) { this.noturnoHome = noturnoHome; }
    public String getProjectHome() { return projectHome; }
    public void setProjectHome(String projectHome) { this.projectHome = projectHome; }
    public String getActiveExe() { return activeExe; }
    public void setActiveExe(String activeExe) { this.activeExe = activeExe; }
    public String getVersionLine() { return versionLine; }
    public void setVersionLine(String versionLine) { this.versionLine = versionLine; }
    public List<ToolInstallation> getInstallations() { return installations; }
    public void setInstallations(List<ToolInstallation> installations) { this.installations = installations; }
    public List<String> getWarnings() { return warnings; }
    public void setWarnings(List<String> warnings) { this.warnings = warnings; }
}
