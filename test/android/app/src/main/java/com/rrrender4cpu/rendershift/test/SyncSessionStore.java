package com.rrrender4cpu.rendershift.test;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

import java.io.IOException;
import java.security.GeneralSecurityException;

public final class SyncSessionStore {
    private static final String PREFS_NAME = "rendershift-test-sync-session";
    private static final String REFRESH_TOKEN_KEY = "refresh_token";

    private SyncSessionStore() {
    }

    public static String getRefreshToken(Context context)
            throws GeneralSecurityException, IOException {
        return preferences(context).getString(REFRESH_TOKEN_KEY, null);
    }

    public static void saveRefreshToken(Context context, String refreshToken)
            throws GeneralSecurityException, IOException {
        boolean saved = preferences(context).edit()
                .putString(REFRESH_TOKEN_KEY, refreshToken)
                .commit();
        if (!saved) {
            throw new IOException("Unable to persist the anonymous auth session.");
        }
    }

    public static void clearRefreshToken(Context context)
            throws GeneralSecurityException, IOException {
        boolean cleared = preferences(context).edit()
                .remove(REFRESH_TOKEN_KEY)
                .commit();
        if (!cleared) {
            throw new IOException("Unable to clear the expired anonymous auth session.");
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
