package com.noturno.desktop;

final class ExplorerEntry {
    final String name;
    final String type; // file|directory

    ExplorerEntry(String name, String type) {
        this.name = name;
        this.type = type;
    }

    @Override
    public String toString() {
        return name;
    }
}
