package ua.shved.mnozhennia;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebView;

/** Тренажер живе в assets/index.html; тут лише вікно для нього й зв'язок із нагадуванням. */
public class MainActivity extends Activity {
    private WebView web;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.setWebChromeClient(new WebChromeClient());
        web.addJavascriptInterface(this, "Android");
        web.loadUrl("file:///android_asset/index.html");
        setContentView(web);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    @JavascriptInterface
    public void sync(int practicedDay, int weak) {
        Reminder.prefs(this).edit().putInt("done", practicedDay).putInt("weak", weak).apply();
    }

    @JavascriptInterface
    public void setReminder(boolean on, int hour, int minute) {
        Reminder.prefs(this).edit().putBoolean("on", on).putInt("hour", hour).putInt("minute", minute).apply();
        Reminder.schedule(this);
    }
}
