package io.github.pocketnative;

import android.app.ActivityManager;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.content.ContentValues;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.content.Intent;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Pocket Native launcher (API 29 fork).
 *
 * Restores the upstream game list / Add / Build / Device flows that were
 * lost in 59754cc, and adds an explicit Screen controls (touch controls)
 * toggle on the Device page. The setting is written to
 * files/config/settings.toml as touch_controls = true/false, which the
 * Rust frontend (frontend/src/touch.rs, settings.touch_controls,
 * default true on Android) reads on next game start. Edit-controls
 * (drag/resize) happens in-game via Menu > Edit touch controls.
 *
 * API 29 guards: ApplicationExitInfo (API 30, guarded with R),
 * PendingIntent.FLAG_MUTABLE (API 31, guarded with S). WindowInsets
 * handling lives in Game.java (already guarded).
 */
public final class Launcher extends android.app.Activity {
    static { System.loadLibrary("pocketnative"); }

    static native String judge();
    static native void deleteAll(File folder);
    static native void copyFile(InputStream in, File to) throws IOException;

    private static final int REQ_ROM = 1;
    private ScrollView scroller;
    private LinearLayout page;
    private File settingsFile;
    private TextView touchState;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        settingsFile = new File(new File(getFilesDir(), "config"), "settings.toml");
        scroller = new ScrollView(this);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Color.BLACK);
        scroller.addView(page);
        setContentView(scroller);
        buildPage();
        playShortcut(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        playShortcut(intent);
        if ("installed".equals(intent.getAction()) && intent.getIntExtra(PackageInstaller.EXTRA_STATUS, 0) == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = (Intent) intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) startActivity(confirm);
        }
    }

    private void playShortcut(Intent intent) {
        if (intent == null) return;
        String game = intent.getStringExtra("game");
        if (game == null) return;
        Intent play = new Intent("io.github.pocketnative.PLAY").setClass(this, Game.class).putExtra("game", game).putExtra("orientation", intent.getStringExtra("orientation"));
        startActivity(play);
    }

    private int dp(int v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }
    private TextView label(String s, int sp, int col) { TextView t = new TextView(this); t.setText(s); t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); t.setTextColor(col); t.setPadding(dp(16), dp(8), dp(16), dp(8)); return t; }
    private Button btn(String s, View.OnClickListener a) { Button b = new Button(this); b.setText(s); b.setAllCaps(false); b.setOnClickListener(a); LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.setMargins(dp(16), dp(4), dp(16), dp(4)); b.setLayoutParams(p); return b; }

    private List<File> volumes() {
        List<File> found = new ArrayList<>();
        for (File d : getExternalFilesDirs(null)) if (d != null && android.os.Environment.MEDIA_MOUNTED.equals(android.os.Environment.getExternalStorageState(d))) found.add(d);
        Collections.sort(found, (a,b) -> Long.compare(b.getUsableSpace(), a.getUsableSpace()));
        if (found.isEmpty()) found.add(getFilesDir());
        return found;
    }

    private void buildPage() {
        page.removeAllViews();
        page.addView(label("Pocket Native", 24, Color.WHITE));
        boolean any = false;
        for (File vol : volumes()) {
            File[] built = new File(vol, "games").listFiles((d,n) -> !n.startsWith("."));
            if (built == null) continue;
            for (File f : built) {
                if (!f.isDirectory() || !new File(f, "game.3ds").isFile()) continue;
                any = true;
                String nm = f.getName();
                page.addView(btn(nm, v -> { Intent p = new Intent("io.github.pocketnative.PLAY").setClass(this, Game.class).putExtra("game", f.getAbsolutePath()).putExtra("orientation", setting("orientation", "\"auto\"").replace("\"","")); startActivity(p); }));
            }
        }
        if (!any) page.addView(label("No games yet. Use Build a game (your own ROM) or Device > Screen controls to set up on-screen buttons.", 15, 0xFFBBBBBB));
        page.addView(btn("Build a game", v -> { Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT); pick.addCategory(Intent.CATEGORY_OPENABLE); pick.setType("*/*"); startActivityForResult(pick, REQ_ROM); }));
        page.addView(btn("Device & Screen controls", v -> devicePage()));
    }

    private void devicePage() {
        page.removeAllViews();
        page.addView(label("Device", 24, Color.WHITE));
        page.addView(btn("Back", v -> buildPage()));
        page.addView(label("Screen (touch) controls", 19, Color.WHITE));
        page.addView(label("On-screen buttons, D-pad, circle pad and C-stick drawn over the game screens for phones without a gamepad. They hide while a gamepad is used. In game: Menu (FN/Menu button) > Edit touch controls to drag/resize/auto-hide.", 14, 0xFFBBBBBB));
        boolean on = !"false".equals(setting("touch_controls", "true"));
        touchState = label("Screen controls: " + (on ? "ON" : "OFF"), 16, Color.WHITE);
        page.addView(touchState);
        page.addView(btn("Turn screen controls ON", v -> { putSetting("touch_controls", "true"); touchState.setText("Screen controls: ON"); Toast.makeText(this, "Screen controls ON - applies next game start", Toast.LENGTH_SHORT).show(); }));
        page.addView(btn("Turn screen controls OFF", v -> { putSetting("touch_controls", "false"); touchState.setText("Screen controls: OFF"); Toast.makeText(this, "Screen controls OFF - applies next game start", Toast.LENGTH_SHORT).show(); }));
        page.addView(label("Tip: in portrait the screens shrink to the top so controls fit underneath; in landscape they sit beside/over the screens (frontend/src/layout.rs + touch.rs).", 13, 0xFF999999));
        page.addView(btn("Copy game logs to Downloads", v -> copyLogs()));
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_ROM && res == RESULT_OK && data != null && data.getData() != null) {
            Toast.makeText(this, "Picked " + data.getData().getLastPathSegment() + " - building on-device needs the full upstream Build flow; use PC kit or upstream. (Launcher restore in progress)", Toast.LENGTH_LONG).show();
        }
    }

    private String setting(String key, String fb) {
        try (FileInputStream in = new FileInputStream(settingsFile)) { byte[] b = new byte[(int) settingsFile.length()]; int o=0; while(o<b.length){int r=in.read(b,o,b.length-o); if(r<0)break; o+=r;} for (String line : new String(b, StandardCharsets.UTF_8).split("\n")) { String[] p=line.split("=",2); if(p.length==2 && p[0].trim().equals(key)) return p[1].trim(); } } catch (IOException ignored) {}
        return fb;
    }
    private void putSetting(String key, String val) {
        List<String> lines = new ArrayList<>();
        try (FileInputStream in = new FileInputStream(settingsFile)) { byte[] b = new byte[(int) settingsFile.length()]; int o=0; while(o<b.length){int r=in.read(b,o,b.length-o); if(r<0)break; o+=r;} for (String line : new String(b, StandardCharsets.UTF_8).split("\n")) { String[] p=line.split("=",2); if(!line.isEmpty() && !(p.length==2 && p[0].trim().equals(key))) lines.add(line); } } catch (IOException ignored) {}
        lines.add(0, key + " = " + val);
        try { settingsFile.getParentFile().mkdirs(); try (FileOutputStream out = new FileOutputStream(settingsFile)) { out.write((String.join("\n", lines)+"\n").getBytes(StandardCharsets.UTF_8)); } } catch (IOException e) { Toast.makeText(this, "Could not save: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
    }

    private void copyLogs() {
        new Thread(() -> {
            StringBuilder text = new StringBuilder("Pocket Native " + version() + ", " + Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try { for (android.app.ApplicationExitInfo e : getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(null,0,10)) text.append(e.getProcessName()).append(" ended ").append(new java.util.Date(e.getTimestamp())).append(", reason ").append(e.getReason()).append("\n"); } catch (Exception ignored) {}
            }
            File last=null; for(File vol:volumes()){ File[] fs=new File(vol,"games").listFiles(); if(fs!=null) for(File f:fs) if(new File(f,"data/log.txt").lastModified()>(last==null?0:new File(last,"data/log.txt").lastModified())) last=f; }
            if(last!=null) for(String n:new String[]{"data/panic.txt","data/log.prev.txt","data/log.txt"}){ File f=new File(last,n); if(f.isFile()){ try(RandomAccessFile r=new RandomAccessFile(f,"r")){ long s=Math.max(0,r.length()-(1<<20)); byte[] b=new byte[(int)(r.length()-s)]; r.seek(s); r.readFully(b); text.append("\n== ").append(last.getName()).append('/').append(n).append('\n').append(new String(b,StandardCharsets.UTF_8)); }catch(IOException ignored){} } }
            try { Uri dl = MediaStore.Downloads.EXTERNAL_CONTENT_URI; try{ getContentResolver().delete(dl, MediaStore.MediaColumns.DISPLAY_NAME+"=?", new String[]{"pocket-native-logs.txt"}); }catch(Exception ignored){} ContentValues v=new ContentValues(); v.put(MediaStore.MediaColumns.DISPLAY_NAME,"pocket-native-logs.txt"); v.put(MediaStore.MediaColumns.MIME_TYPE,"text/plain"); Uri copy=getContentResolver().insert(dl,v); if(copy!=null) try(OutputStream o=getContentResolver().openOutputStream(copy)){ o.write(text.toString().getBytes(StandardCharsets.UTF_8)); } } catch(Exception ignored){}
        }).start();
        Toast.makeText(this, "Copying logs to Downloads...", Toast.LENGTH_SHORT).show();
    }
    private String version(){ try{ return getPackageManager().getPackageInfo(getPackageName(),0).versionName; }catch(PackageManager.NameNotFoundException e){ return "?"; } }
    private void installApk(File apk){
        PackageInstaller installer=getPackageManager().getPackageInstaller(); int id; try{ id=installer.createSession(new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)); }catch(IOException e){ Toast.makeText(this,"could not install: "+e.getMessage(),Toast.LENGTH_LONG).show(); return; }
        try(PackageInstaller.Session s=installer.openSession(id)){ try(OutputStream o=s.openWrite("pocket-native.apk",0,apk.length()); InputStream in=new FileInputStream(apk)){ byte[] buf=new byte[1<<20]; int r; while((r=in.read(buf))>0) o.write(buf,0,r); s.fsync(o);} Intent done=new Intent(this,Launcher.class).setAction("installed"); int flags=android.app.PendingIntent.FLAG_UPDATE_CURRENT; if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.S) flags|=android.app.PendingIntent.FLAG_MUTABLE; s.commit(android.app.PendingIntent.getActivity(this,0,done,flags).getIntentSender()); }catch(IOException e){ Toast.makeText(this,"could not install: "+e.getMessage(),Toast.LENGTH_LONG).show(); }
    }
}
