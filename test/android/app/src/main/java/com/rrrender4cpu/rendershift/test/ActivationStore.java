package com.rrrender4cpu.rendershift.test;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public final class ActivationStore {
    private static final String PREFS_NAME = "rendershift-test-device-activation";
    private static final String ACTIVATION_PASSWORD_KEY = "activation_password";
    private static final String ACTIVATED_KEY = "activated";
    private ActivationStore() {
    }

    public static boolean isActivated(Context context)
            throws GeneralSecurityException, IOException {
        return preferences(context).getBoolean(ACTIVATED_KEY, false);
    }

    public static boolean validateAndActivate(Context context, String enteredPassword)
            throws GeneralSecurityException, IOException, JSONException {
        if (enteredPassword == null) {
            return false;
        }

        String deviceId = getDeviceId(context);
        String remotePassword = fetchRemotePassword(deviceId);
        if (remotePassword == null
                || !remotePassword.equalsIgnoreCase(enteredPassword.trim())) {
            return false;
        }
        if (!preferences(context).edit()
                .putBoolean(ACTIVATED_KEY, true)
                .putString(ACTIVATION_PASSWORD_KEY, remotePassword)
                .commit()) {
            throw new IOException("Unable to save the activation state.");
        }
        return true;
    }

    public static String getDeviceId(Context context) {
        String androidId = Settings.Secure.getString(
                context.getContentResolver(),
                Settings.Secure.ANDROID_ID);
        return androidId == null || androidId.trim().isEmpty()
                ? "غير متوفر"
                : androidId.trim();
    }

    private static String fetchRemotePassword(String deviceId)
            throws IOException, JSONException {
        String encodedDeviceId = java.net.URLEncoder.encode(
                deviceId,
                StandardCharsets.UTF_8.name());
        URL url = new URL(BuildConfig.SUPABASE_URL
                + "/rest/v1/rendershift_device_activation_test"
                + "?device_id=eq." + encodedDeviceId
                + "&select=activation_password&limit=1");
        HttpURLConnection connection =
                (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("GET");
        connection.setConnectTimeout(15_000);
        connection.setReadTimeout(20_000);
        connection.setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("Accept-Profile", "rendershift_test");

        int statusCode = connection.getResponseCode();
        InputStream stream = statusCode >= 400
                ? connection.getErrorStream()
                : connection.getInputStream();
        String body = stream == null ? "[]" : readBody(stream);
        connection.disconnect();
        if (statusCode < 200 || statusCode >= 300) {
            throw new IOException("Activation lookup failed with HTTP " + statusCode);
        }

        JSONArray rows = new JSONArray(body);
        if (rows.length() == 0) {
            return null;
        }
        JSONObject row = rows.getJSONObject(0);
        return row.optString("activation_password", null);
    }

    private static String readBody(InputStream input) throws IOException {
        try (InputStream stream = input;
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = stream.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            return output.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static SharedPreferences preferences(Context context)
            throws GeneralSecurityException, IOException {
        MasterKey masterKey = new MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build();
        return EncryptedSharedPreferences.create(
                context,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
    }
}
