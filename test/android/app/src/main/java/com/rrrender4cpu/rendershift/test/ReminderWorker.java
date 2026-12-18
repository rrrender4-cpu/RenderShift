package com.rrrender4cpu.rendershift.test;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.json.JSONObject;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

public final class ReminderWorker extends Worker {
    private static final String PREFS = "rendershift-reminder-state";

    public ReminderWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();
        try {
            String snapshot = SnapshotStore.read(context);
            if (snapshot == null) {
                return Result.success();
            }

            JSONObject db = new JSONObject(snapshot);
            JSONObject settings = db.getJSONObject("settings");
            if (LocalDate.now().getDayOfWeek().getValue() == 5) {
                return Result.success();
            }

            LocalDateTime now = LocalDateTime.now();
            String date = now.format(DateTimeFormatter.ISO_LOCAL_DATE);
            SharedPreferences sent = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);

            String start = settings.optString("start", "08:00");
            String end = settings.optString("end", "17:00");
            if (minutesMatch(now, start, -5)
                    && settings.optBoolean("remindIn", true)
                    && markSent(sent, date, "in")) {
                NotificationHelper.show(context, "تذكير الحضور",
                        "متبقي 5 دقائق على موعد الحضور.", 2001);
            }
            if (minutesMatch(now, end, -30)
                    && settings.optBoolean("remindNight", true)
                    && markSent(sent, date, "night")) {
                NotificationHelper.show(context, "تذكير السهرة",
                        "متبقي نصف ساعة على موعد الانصراف. هل لديك سهرة؟", 2002);
            }
            if (minutesMatch(now, end, -5)
                    && settings.optBoolean("remindOut", true)
                    && markSent(sent, date, "out")) {
                NotificationHelper.show(context, "تذكير الانصراف",
                        "متبقي 5 دقائق على موعد الانصراف.", 2003);
            }
            return Result.success();
        } catch (Exception error) {
            return Result.success();
        }
    }

    private static boolean minutesMatch(LocalDateTime now, String time, int offsetMinutes) {
        String[] parts = time.split(":");
        int hours = Integer.parseInt(parts[0]);
        int minutes = Integer.parseInt(parts[1]);
        LocalDateTime target = now.withHour(hours).withMinute(minutes).withSecond(0).withNano(0)
                .plusMinutes(offsetMinutes);
        return now.getHour() == target.getHour()
                && now.getMinute() >= target.getMinute()
                && now.getMinute() <= target.getMinute() + 14;
    }

    private static boolean markSent(SharedPreferences preferences, String date, String key) {
        String fullKey = date + "-" + key;
        if (preferences.getBoolean(fullKey, false)) {
            return false;
        }
        preferences.edit().putBoolean(fullKey, true).apply();
        return true;
    }
}
