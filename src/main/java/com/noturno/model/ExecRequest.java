package com.noturno.model;

public class ExecRequest {

    private String command;
    private String cwd;

    public ExecRequest() {}

    public String getCommand() { return command; }
    public void setCommand(String command) { this.command = command; }
    public String getCwd() { return cwd; }
    public void setCwd(String cwd) { this.cwd = cwd; }
}
