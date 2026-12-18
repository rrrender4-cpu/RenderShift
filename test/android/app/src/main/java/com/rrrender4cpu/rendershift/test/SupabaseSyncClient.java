package com.rrrender4cpu.rendershift.test;

import android.content.Context;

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

public final class SupabaseSyncClient {
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 20_000;

    private SupabaseSyncClient() {
    }

    public static Session getSession(Context context)
            throws IOException, JSONException, GeneralSecurityException, HttpFailure {
        String refreshToken = SyncSessionStore.getRefreshToken(context);
        if (refreshToken == null || refreshToken.isEmpty()) {
            return createAnonymousSession(context);
        }

        JSONObject body = new JSONObject().put("refresh_token", refreshToken);
        Response response = post(
                "/auth/v1/token?grant_type=refresh_token",
                body,
                null,
                null);
        if (response.isSuccessful()) {
            return saveSession(context, response);
        }

        if (response.statusCode == HttpURLConnection.HTTP_BAD_REQUEST
                || response.statusCode == HttpURLConnection.HTTP_UNAUTHORIZED) {
            SyncSessionStore.clearRefreshToken(context);
            return createAnonymousSession(context);
        }
        throw new HttpFailure(response.statusCode);
    }

    public static Response uploadSnapshot(Session session, JSONObject payload)
            throws IOException, JSONException {
        JSONObject row = new JSONObject()
                .put("user_id", session.userId)
                .put("payload", payload)
                .put("updated_at", java.time.Instant.now().toString());
        String path = "/rest/v1/"
                + BuildConfig.SUPABASE_TABLE
                + "?on_conflict=user_id";
        return post(path, row, session.accessToken, BuildConfig.SUPABASE_SCHEMA);
    }

    private static Session createAnonymousSession(Context context)
            throws IOException, JSONException, GeneralSecurityException, HttpFailure {
        JSONObject body = new JSONObject().put("data", new JSONObject());
        Response response = post("/auth/v1/signup", body, null, null);
        if (!response.isSuccessful()) {
            throw new HttpFailure(response.statusCode);
        }
        return saveSession(context, response);
    }

    private static Session saveSession(Context context, Response response)
            throws JSONException, GeneralSecurityException, IOException {
        JSONObject session = new JSONObject(response.body);
        String accessToken = session.getString("access_token");
        String refreshToken = session.getString("refresh_token");
        String userId = session.getJSONObject("user").getString("id");
        SyncSessionStore.saveRefreshToken(context, refreshToken);
        return new Session(accessToken, userId);
    }

    private static Response post(
            String path,
            JSONObject body,
            String accessToken,
            String schema) throws IOException {
        HttpURLConnection connection =
                (HttpURLConnection) new URL(BuildConfig.SUPABASE_URL + path).openConnection();
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(READ_TIMEOUT_MS);
        connection.setDoOutput(true);
        connection.setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY);
        connection.setRequestProperty("Content-Type", "application/json");
        if (accessToken != null) {
            connection.setRequestProperty("Authorization", "Bearer " + accessToken);
        }
        if (schema != null) {
            connection.setRequestProperty("Content-Profile", schema);
            connection.setRequestProperty("Accept-Profile", schema);
            connection.setRequestProperty("Prefer", "resolution=merge-duplicates,return=minimal");
        }

        byte[] requestBody = body.toString().getBytes(StandardCharsets.UTF_8);
        connection.setFixedLengthStreamingMode(requestBody.length);
        try {
            try (OutputStream output = connection.getOutputStream()) {
                output.write(requestBody);
            }

            int statusCode = connection.getResponseCode();
            InputStream responseStream = statusCode >= 400
                    ? connection.getErrorStream()
                    : connection.getInputStream();
            String responseBody = responseStream == null ? "" : readBody(responseStream);
            return new Response(statusCode, responseBody);
        } finally {
            connection.disconnect();
        }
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

    public static final class Session {
        public final String accessToken;
        public final String userId;

        private Session(String accessToken, String userId) {
            this.accessToken = accessToken;
            this.userId = userId;
        }
    }

    public static final class Response {
        public final int statusCode;
        public final String body;

        private Response(int statusCode, String body) {
            this.statusCode = statusCode;
            this.body = body;
        }

        public boolean isSuccessful() {
            return statusCode >= 200 && statusCode < 300;
        }

        public boolean isRetryable() {
            return statusCode == 408 || statusCode == 429 || statusCode >= 500;
        }
    }

    public static final class HttpFailure extends Exception {
        public final int statusCode;

        private HttpFailure(int statusCode) {
            this.statusCode = statusCode;
        }

        public boolean isRetryable() {
            return statusCode == 408 || statusCode == 429 || statusCode >= 500;
        }
    }
}
