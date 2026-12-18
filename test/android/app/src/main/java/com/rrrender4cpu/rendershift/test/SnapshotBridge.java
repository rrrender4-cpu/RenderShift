package com.rrrender4cpu.rendershift.test;

import android.content.Context;
import android.util.Log;
import android.webkit.JavascriptInterface;

import org.json.JSONException;

import java.io.IOException;

public final class SnapshotBridge {
    private static final String TAG = "RenderShiftSnapshot";
    private final Context context;

    public SnapshotBridge(Context context) {
        this.context = context.getApplicationContext();
    }

    @JavascriptInterface
    public boolean saveSnapshot(String json) {
        try {
            SnapshotStore.write(context, json);
            return true;
        } catch (IOException | JSONException | IllegalArgumentException error) {
            Log.e(TAG, "Unable to persist the local app snapshot.", error);
            return false;
        }
    }
}
