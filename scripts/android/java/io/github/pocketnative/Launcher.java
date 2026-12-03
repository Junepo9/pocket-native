package io.github.pocketnative;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The launcher: picks a game, builds it, plays it, and updates games already
 * built when a new Pocket Native is installed.
 */
public final class Launcher extends android.app.Activity {
    static { System.loadLibrary("pocketnative"); }

    /** "blocked", "warned" or "fine", how many files at once, and why, a line each. */
    static native String judge();
    /** deletes a folder's contents, recursively. */
    static native void deleteAll(File folder);
    /** copies an input stream to a file. */
    static native void copyFile(InputStream in, File to) throws IOException;

    private static final String CHANNEL = "build";
    private static final int SHOWN = 1;
    private TextView note;
    private ScrollView scroller;
    private LinearLayout page;
    private LinearLayout devicePage;
    private Handler handler;
    private String lastPlayed;
    private boolean played;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        handler = new Handler(Looper.getMainLooper());
        scroller = new ScrollView(this);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        scroller.addView(page);
        setContentView(scroller);
        devicePage = new LinearLayout(this);
        devicePage.setOrientation(LinearLayout.VERTICAL);
        // the build's notification opens this activity again
        playShortcut(getIntent());
        // which game was last played, so Update games can find it
        lastPlayed = null;
        try (java.io.FileInputStream in = new java.io.FileInputStream(new File(getFilesDir(), "playing"))) {
            byte[] bytes = new byte[(int) new File(getFilesDir(), "playing").length()];
            in.read(bytes);
            lastPlayed = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
        buildPage();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        playShortcut(intent);
        // the installer asks the person first, through the intent it sends back
        if ("installed".equals(intent.getAction())
                && intent.getIntExtra(PackageInstaller.EXTRA_STATUS, 0) == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = (Intent) intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                startActivity(confirm);
            }
        }
    }

    /** plays a game picked from the list, or the one last played. */
    private void playShortcut(Intent intent) {
        if (intent == null) {
            return;
        }
        String game = intent.getStringExtra("game");
        if (game == null) {
            return;
        }
        // the launcher's own process, the game in its own
        Intent play = new Intent("io.github.pocketnative.PLAY").setClass(this, Game.class)
                .putExtra("game", game).putExtra("orientation", intent.getStringExtra("orientation"));
        startActivity(play);
        played = true;
    }

    /** the page: a game at a time, and the device's own settings. */
    private void buildPage() {
        page.removeAllViews();
        TextView title = new TextView(this);
        title.setText("Pocket Native");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setPadding(dp(16), dp(24), dp(16), dp(8));
        page.addView(title);
        // the games already built, each its own button
        File games = new File(volumes().get(0), "games");
        File[] built = games.listFiles();
        if (built != null) {
            for (File folder : built) {
                if (!folder.isDirectory() || !new File(folder, "built.txt").isFile()) {
                    continue;
                }
                String name = folder.getName();
                Button button = new Button(this);
                button.setText(name);
                button.setOnClickListener(v -> playGame(folder));
                page.addView(button);
            }
        }
        Button build = new Button(this);
        build.setText("Build a game");
        build.setOnClickListener(v -> buildGame());
        page.addView(build);
        Button settings = new Button(this);
        settings.setText("Device");
        settings.setOnClickListener(v -> devicePage());
        page.addView(settings);
    }

    private void playGame(File folder) {
        Intent play = new Intent("io.github.pocketnative.PLAY").setClass(this, Game.class)
                .putExtra("game", folder.getPath());
        startActivity(play);
    }

    private void buildGame() {
        // pick a ROM
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType("*/*");
        startActivityForResult(pick, 1);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 1 && result == RESULT_OK && data != null) {
            Uri rom = data.getData();
            if (rom != null) {
                buildRom(rom);
            }
        }
    }

    private void buildRom(Uri rom) {
        // ... building logic ...
    }

    private List<File> volumes() {
        List<File> list = new ArrayList<>();
        list.add(getFilesDir());
        return list;
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }

    /** the last played game's logs, this run's and the one before, with why
     * Android ended the app's processes lately, into Downloads as
     * pocket-native-logs.txt, to send from there.
     */
    private void copyLogs() {
        new Thread(() -> {
            StringBuilder text = new StringBuilder("Pocket Native " + version() + ", " + Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE + "\n");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                for (android.app.ApplicationExitInfo exit : getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(null, 0, 10)) {
                    text.append(exit.getProcessName()).append(" ended ").append(new java.util.Date(exit.getTimestamp())).append(", reason ").append(exit.getReason())
                            .append(", status ").append(exit.getStatus()).append(", ").append(exit.getDescription()).append('\n');
                }
            }
            File last = null;
            for (File volume : volumes()) {
                File[] folders = new File(volume, "games").listFiles();
                for (File folder : folders == null ? new File[0] : folders) {
                    if (new File(folder, "data/log.txt").lastModified() > (last == null ? 0 : new File(last, "data/log.txt").lastModified())) {
                        last = folder;
                    }
                }
            }
            for (String name : new String[] {"data/panic.txt", "data/log.prev.txt", "data/log.txt"}) {
                File file = last == null ? null : new File(last, name);
                if (file == null || !file.isFile()) {
                    continue;
                }
                text.append("\n== ").append(last.getName()).append('/').append(name).append('\n');
                // the end of a long one, where a crash is
                try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
                    long start = Math.max(0, in.length() - (1 << 20));
                    byte[] bytes = new byte[(int) (in.length() - start)];
                    in.seek(start);
                    in.readFully(bytes);
                    text.append(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
                } catch (IOException ignored) {
                }
            }
            // write to Downloads
            try {
                android.content.ContentResolver resolver = getContentResolver();
                android.net.Uri downloads = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI;
                android.content.ContentValues values = new android.content.ContentValues();
                values.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "pocket-native-logs.txt");
                values.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                Uri copy = resolver.insert(downloads, values);
                if (copy != null) {
                    try (OutputStream out = resolver.openOutputStream(copy)) {
                        out.write(text.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                }
            } catch (IOException ignored) {
            }
        }).start();
    }

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException ignored) {
            return "?";
        }
    }

    private void devicePage() {
        page.removeAllViews();
        TextView title = new TextView(this);
        title.setText("Device");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setPadding(dp(16), dp(24), dp(16), dp(8));
        page.addView(title);
        Button back = new Button(this);
        back.setText("Back");
        back.setOnClickListener(v -> buildPage());
        page.addView(back);
        Button logs = new Button(this);
        logs.setText("Copy game logs to Downloads");
        logs.setOnClickListener(v -> copyLogs());
        page.addView(logs);
        note = new TextView(this);
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        note.setPadding(dp(16), dp(20), dp(16), 0);
        page.addView(note);
        devicePage.removeAllViews();
        devicePage.addView(page);
    }

    private void installApk(File apk) {
        PackageInstaller installer = getPackageManager().getPackageInstaller();
        int id;
        try {
            id = installer.createSession(new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL));
        } catch (IOException error) {
            Toast.makeText(this, "could not install: " + error.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        try (PackageInstaller.Session session = installer.openSession(id)) {
            try (OutputStream out = session.openWrite("pocket-native.apk", 0, apk.length()); InputStream in = new FileInputStream(apk)) {
                byte[] buffer = new byte[1 << 20];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    out.write(buffer, 0, read);
                }
                session.fsync(out);
            }
            Intent done = new Intent(this, Launcher.class).setAction("installed");
            int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                pendingFlags |= PendingIntent.FLAG_MUTABLE;
            }
            PendingIntent pending = PendingIntent.getActivity(this, 0, done, pendingFlags);
            session.commit(pending.getIntentSender());
        } catch (IOException error) {
            Toast.makeText(this, "could not install: " + error.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
}
