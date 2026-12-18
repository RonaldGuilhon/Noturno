package com.noturno.model;

import java.util.List;

public class ChatResponse {

    private String response;
    private List<String> commands;

    public ChatResponse() {}

    public ChatResponse(String response, List<String> commands) {
        this.response = response;
        this.commands = commands;
    }

    public String getResponse() { return response; }
    public void setResponse(String response) { this.response = response; }
    public List<String> getCommands() { return commands; }
    public void setCommands(List<String> commands) { this.commands = commands; }
}
