package com.rrrender4cpu.rendershift.test;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

public final class ActivationStore {
    // v2 forces a one-time reactivation because legacy local flags were not server-verified.
    private static final String PREFS_NAME = "rendershift-test-device-activation-v2";
    private static final String ACTIVATED_KEY = "activated";
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 20_000;

    private ActivationStore() {
    }

    public static boolean isActivated(Context context)
            throws GeneralSecurityException, IOException {
        return preferences(context).getBoolean(ACTIVATED_KEY, false);
    }

    public static boolean validateAndActivate(Context context, String enteredPassword)
            throws GeneralSecurityException, IOException, JSONException {
        if (enteredPassword == null || enteredPassword.trim().isEmpty()) {
            return false;
        }

        String deviceId = getDeviceId(context);
        if (deviceId.isEmpty()) {
            return false;
        }

        String passwordHash = sha256(enteredPassword.trim().toUpperCase(Locale.ROOT));
        if (!redeemRemoteCode(deviceId, passwordHash)) {
            return false;
        }

        // Only a local activated flag is kept. The one-time password is never persisted.
        if (!preferences(context).edit()
                .putBoolean(ACTIVATED_KEY, true)
                .commit()) {
            throw new IOException("Unable to save the activation state.");
        }
        return true;
    }

    public static String getDeviceId(Context context) {
        String androidId = Settings.Secure.getString(
                context.getContentResolver(),
                Settings.Secure.ANDROID_ID);
        return androidId == null ? "" : androidId.trim();
    }

    private static boolean redeemRemoteCode(String deviceId, String passwordHash)
            throws IOException, JSONException {
        HttpURLConnection connection = (HttpURLConnection) new URL(
                BuildConfig.SUPABASE_URL
                        + "/rest/v1/rpc/redeem_render_shift_activation"
        ).openConnection();

        try {
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setDoOutput(true);
            connection.setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY);
            // The sb_publishable key is an API key, not a user JWT.
            // Keep it in apikey; do not send it as Authorization: Bearer.
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Content-Profile", BuildConfig.SUPABASE_SCHEMA);
            connection.setRequestProperty("Accept-Profile", BuildConfig.SUPABASE_SCHEMA);

            byte[] requestBody = new JSONObject()
                    .put("p_device_id", deviceId)
                    .put("p_password_hash", passwordHash)
                    .toString()
                    .getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(requestBody.length);

            try (OutputStream output = connection.getOutputStream()) {
                output.write(requestBody);
            }

            int statusCode = connection.getResponseCode();
            InputStream responseStream = statusCode >= 400
                    ? connection.getErrorStream()
                    : connection.getInputStream();
            String body = responseStream == null ? "" : readBody(responseStream);

            if (statusCode < 200 || statusCode >= 300) {
                throw new IOException("Activation request failed with HTTP " + statusCode);
            }
            return "true".equalsIgnoreCase(body.trim());
        } finally {
            connection.disconnect();
        }
    }

    private static String sha256(String value) throws IOException {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                result.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException error) {
            throw new IOException("SHA-256 is not available.", error);
        }
    }

    private static String readBody(InputStream input) throws IOException {
        try (InputStream stream = input;
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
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
