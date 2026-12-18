package com.noturno.model;

public class FileRequest {

    private String path;
    private String content = "";

    public FileRequest() {}

    public String getPath() { return path; }
    public void setPath(String path) { this.path = path; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
}
