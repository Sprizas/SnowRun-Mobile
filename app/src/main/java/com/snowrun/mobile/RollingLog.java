package com.snowrun.mobile;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;

/** Serialized, bounded UTF-8 records. Never reads game text, images or private account data. */
final class RollingLog {
    static final int PARTS = 4, LIMIT = 256 * 1024;
    private final File dir;
    private final SimpleDateFormat format =
            new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US);

    RollingLog(File dir) {
        this.dir = dir;
    }

    private File part(int n) {
        return new File(dir, "flight-" + n + ".log");
    }

    synchronized void append(long wall, String text) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create flight log");
        if (text.length() > 12000) text = text.substring(0, 12000) + " [truncated]";
        byte[] record =
                (format.format(new Date(wall)) + "  " + text + "\n")
                        .getBytes(StandardCharsets.UTF_8);
        if (part(0).length() + record.length > LIMIT) {
            for (int n = PARTS - 1; n > 0; n--) {
                File from = part(n - 1), to = part(n);
                if (from.exists() && !from.renameTo(to))
                    throw new IOException("Log rotation failed");
            }
        }
        try (FileOutputStream file = new FileOutputStream(part(0), true)) {
            file.write(record);
        }
    }

    // Snapshot under the lock, then let the caller do slow document-provider IO separately.
    synchronized byte[] snapshot() throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int i = PARTS - 1; i >= 0; i--) {
            if (!part(i).exists()) continue;
            try (FileInputStream in = new FileInputStream(part(i))) {
                int count;
                while ((count = in.read(buffer)) != -1) data.write(buffer, 0, count);
            }
        }
        return data.toByteArray();
    }
}
