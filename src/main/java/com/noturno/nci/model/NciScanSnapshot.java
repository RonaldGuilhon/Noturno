package com.noturno.nci.model;

import java.util.ArrayList;
import java.util.List;

public class NciScanSnapshot {

    public static class ScannedFile {
        public final String path;
        public final String language;
        public final long sizeBytes;
        public final boolean eligible;
        public final boolean tooLarge;

        public ScannedFile(String path, String language, long sizeBytes, boolean eligible, boolean tooLarge) {
            this.path = path;
            this.language = language;
            this.sizeBytes = sizeBytes;
            this.eligible = eligible;
            this.tooLarge = tooLarge;
        }
    }

    public final List<ScannedFile> files = new ArrayList<ScannedFile>();
    public int filesFound;
    public int filesIgnored;
    public int filesUnsupported;

    public NciScanSnapshot() {
    }
}
