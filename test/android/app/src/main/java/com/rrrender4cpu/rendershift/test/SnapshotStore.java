package com.rrrender4cpu.rendershift.test;

import android.content.Context;
import android.util.AtomicFile;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class SnapshotStore {
    private static final int MAX_SNAPSHOT_BYTES = 8 * 1024 * 1024;
    private static final String FILE_NAME = "rendershift-test-snapshot.json";
    private static final Object LOCK = new Object();

    private SnapshotStore() {
    }

    public static void write(Context context, String json) throws IOException, JSONException {
        if (json == null) {
            throw new IllegalArgumentException("Snapshot cannot be null.");
        }

        byte[] content = json.getBytes(StandardCharsets.UTF_8);
        if (content.length > MAX_SNAPSHOT_BYTES) {
            throw new IllegalArgumentException("Snapshot exceeds the supported size.");
        }

        JSONObject data = new JSONObject(json);
        if (!data.has("settings") || !data.has("attendance") || !data.has("employees")) {
            throw new JSONException("Snapshot is missing required app data.");
        }

        AtomicFile file = new AtomicFile(new File(context.getFilesDir(), FILE_NAME));
        synchronized (LOCK) {
            FileOutputStream output = file.startWrite();
            try {
                output.write(content);
                output.getFD().sync();
                file.finishWrite(output);
            } catch (IOException error) {
                file.failWrite(output);
                throw error;
            }
        }
    }

    public static String read(Context context) throws IOException {
        AtomicFile file = new AtomicFile(new File(context.getFilesDir(), FILE_NAME));
        synchronized (LOCK) {
            if (!file.getBaseFile().exists()) {
                return null;
            }

            try (FileInputStream input = file.openRead();
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                }
                return output.toString(StandardCharsets.UTF_8.name());
            }
        }
    }
}
