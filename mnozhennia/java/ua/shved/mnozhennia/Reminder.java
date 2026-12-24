package ua.shved.mnozhennia;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import java.util.Calendar;
import java.util.TimeZone;

/** Щоденне нагадування; мовчить, якщо сьогодні заняття вже пройдене. */
public class Reminder extends BroadcastReceiver {
    private static final String FIRE = "ua.shved.mnozhennia.REMIND";

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("reminder", Context.MODE_PRIVATE);
    }

    static void schedule(Context c) {
        SharedPreferences p = prefs(c);
        AlarmManager alarms = c.getSystemService(AlarmManager.class);
        PendingIntent fire = PendingIntent.getBroadcast(c, 0,
                new Intent(c, Reminder.class).setAction(FIRE),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        alarms.cancel(fire);
        if (!p.getBoolean("on", true)) return;
        Calendar at = Calendar.getInstance();
        at.set(Calendar.HOUR_OF_DAY, p.getInt("hour", 17));
        at.set(Calendar.MINUTE, p.getInt("minute", 0));
        at.set(Calendar.SECOND, 0);
        if (at.getTimeInMillis() <= System.currentTimeMillis()) at.add(Calendar.DATE, 1);
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.getTimeInMillis(), fire);
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        schedule(c);
        if (!FIRE.equals(intent.getAction())) return;
        long now = System.currentTimeMillis();
        long today = (now + TimeZone.getDefault().getOffset(now)) / 86400000L;
        if (prefs(c).getInt("done", -1) == today) return;

        NotificationManager nm = c.getSystemService(NotificationManager.class);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(
                    "daily", "Нагадування", NotificationManager.IMPORTANCE_HIGH));
            b = new Notification.Builder(c, "daily");
        } else {
            b = new Notification.Builder(c);
        }
        int weak = prefs(c).getInt("weak", 0);
        b.setSmallIcon(R.drawable.notify)
                .setContentTitle("Час потренувати табличку ✖️")
                .setContentText(weak > 0 ? "Чекають важкі приклади: " + weak : "20 прикладів — і вільний!")
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(c, 0,
                        new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
        nm.notify(1, b.build());
    }
}
