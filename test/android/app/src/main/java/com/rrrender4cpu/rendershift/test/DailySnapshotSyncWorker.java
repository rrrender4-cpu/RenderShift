package com.rrrender4cpu.rendershift.test;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.security.GeneralSecurityException;

public final class DailySnapshotSyncWorker extends Worker {
    private static final String TAG = "RenderShiftSync";

    public DailySnapshotSyncWorker(
            @NonNull Context context,
            @NonNull WorkerParameters workerParams) {
        super(context, workerParams);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();
        try {
            String snapshot = SnapshotStore.read(context);
            if (snapshot == null) {
                DailySyncScheduler.scheduleNext(context);
                return Result.success();
            }

            JSONObject payload = new JSONObject(snapshot);
            if (!payload.has("settings")
                    || !payload.has("attendance")
                    || !payload.has("employees")) {
                Log.e(TAG, "The local app snapshot is incomplete.");
                DailySyncScheduler.scheduleNext(context);
                return Result.failure();
            }

            SupabaseSyncClient.Session session = SupabaseSyncClient.getSession(context);
            SupabaseSyncClient.Response response =
                    SupabaseSyncClient.uploadSnapshot(session, payload);
            if (response.isSuccessful()) {
                DailySyncScheduler.scheduleNext(context);
                return Result.success();
            }

            Log.e(TAG, "Snapshot upload failed with HTTP " + response.statusCode);
            if (response.isRetryable()) {
                return Result.retry();
            }

            DailySyncScheduler.scheduleNext(context);
            return Result.failure();
        } catch (SupabaseSyncClient.HttpFailure error) {
            Log.e(TAG, "Supabase request failed with HTTP " + error.statusCode);
            if (error.isRetryable()) {
                return Result.retry();
            }
            DailySyncScheduler.scheduleNext(context);
            return Result.failure();
        } catch (IOException error) {
            Log.e(TAG, "Network or local file error during background sync.", error);
            return Result.retry();
        } catch (JSONException | GeneralSecurityException error) {
            Log.e(TAG, "Unable to prepare the background sync.", error);
            DailySyncScheduler.scheduleNext(context);
            return Result.failure();
        }
    }
}
