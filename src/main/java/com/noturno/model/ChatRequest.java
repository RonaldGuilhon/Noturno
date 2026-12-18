package com.noturno.model;

import javax.validation.constraints.NotBlank;
import java.util.List;

public class ChatRequest {

    @NotBlank(message = "prompt is required")
    private String prompt;

    private List<ChatMessage> messages;

    private String model;

    public ChatRequest() {}

    public String getPrompt() { return prompt; }
    public void setPrompt(String prompt) { this.prompt = prompt; }
    public List<ChatMessage> getMessages() { return messages; }
    public void setMessages(List<ChatMessage> messages) { this.messages = messages; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
}
