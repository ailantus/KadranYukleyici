package com.wlaz;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public final class GitHubUpdate {
    public static final String REPO = "ailantus/KadranYukleyici";
    public static final String LATEST_RELEASE_API = "https://api.github.com/repos/" + REPO + "/releases/latest";
    public static final String RELEASES_PAGE = "https://github.com/" + REPO + "/releases/latest";
    public static final String APK_ASSET = "KadranYukleyici-tr.apk";

    private GitHubUpdate() {}

    public static void check(final Activity activity) {
        check(activity, false);
    }

    public static void check(final Activity activity, final boolean autoDownload) {
        if (!autoDownload) Toast.makeText(activity, "GitHub güncellemesi kontrol ediliyor…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final Release release = fetchLatestRelease();
                    final int currentVersionCode = currentVersionCode(activity);
                    final String currentVersionName = currentVersionName(activity);
                    new Handler(Looper.getMainLooper()).post(new Runnable() {
                        @Override public void run() { showResult(activity, release, currentVersionCode, currentVersionName, autoDownload); }
                    });
                } catch (final Exception e) {
                    new Handler(Looper.getMainLooper()).post(new Runnable() {
                        @Override public void run() {
                            if (!autoDownload) {
                        new AlertDialog.Builder(activity)
                                    .setTitle("GitHub güncellemesi")
                                    .setMessage("GitHub kontrol edilemedi: " + e.getMessage())
                                    .setPositiveButton("Tamam", null)
                                    .show();
                    }
                        }
                    });
                }
            }
        }).start();
    }

    private static Release fetchLatestRelease() throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(LATEST_RELEASE_API).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(15000);
        c.setRequestProperty("Accept", "application/vnd.github+json");
        c.setRequestProperty("User-Agent", "KadranYukleyici");
        try {
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
            String json = readAll(c.getInputStream());
            JSONObject o = new JSONObject(json);
            Release r = new Release();
            r.tag = o.optString("tag_name", "");
            r.name = o.optString("name", r.tag);
            r.body = o.optString("body", "");
            r.page = o.optString("html_url", RELEASES_PAGE);
            JSONArray assets = o.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) continue;
                    String name = a.optString("name", "");
                    String download = a.optString("browser_download_url", "");
                    if (name.toLowerCase().endsWith(".apk") && download.length() > 0) {
                        boolean chosen = name.equals(APK_ASSET) || r.apkUrl.isEmpty();
                        if (chosen) {
                            r.apkUrl = download;
                            r.apkName = name;
                            r.apkSize = a.optLong("size", 0);
                            r.apkUpdatedAt = a.optString("updated_at", "");
                            r.apkDownloadCount = a.optInt("download_count", 0);
                        }
                        if (name.equals(APK_ASSET)) break;
                    }
                }
            }
            return r;
        } finally {
            c.disconnect();
        }
    }

    private static void showResult(final Activity activity, Release release, int currentVersionCode, String currentVersionName, boolean autoDownload) {
        int latestVersionCode = parseVersionCode(release.tag, release.body, release.name);
        boolean update = latestVersionCode > currentVersionCode;
        String title = update ? "Yeni GitHub sürümü var" : "Güncel";
        android.view.View dialogView = android.view.LayoutInflater.from(activity).inflate(R.layout.dialog_github_update, null);
        android.widget.TextView updateTitle = dialogView.findViewById(R.id.updateTitle);
        android.widget.TextView updateSubtitle = dialogView.findViewById(R.id.updateSubtitle);
        android.widget.TextView updateCurrent = dialogView.findViewById(R.id.updateCurrent);
        android.widget.TextView updateGithub = dialogView.findViewById(R.id.updateGithub);
        android.widget.TextView updateNotes = dialogView.findViewById(R.id.updateNotes);
        android.widget.TextView btnClose = dialogView.findViewById(R.id.btnClose);
        android.widget.TextView btnDownload = dialogView.findViewById(R.id.btnDownload);
        updateTitle.setText(title);
        updateSubtitle.setText(update ? "Yeni sürüm indirilebilir" : "Yüklü sürüm güncel görünüyor");
        updateCurrent.setText("Yüklü: " + currentVersionName + " (versionCode=" + currentVersionCode + ")");
        updateGithub.setText("GitHub: " + (release.tag.isEmpty() ? release.name : release.tag) + "\nversionCode=" + latestVersionCode + "\nSürüm sayfası: " + (release.page.isEmpty() ? RELEASES_PAGE : release.page));
        String notes = release.body == null ? "" : release.body.trim();
        if (release.apkName.length() > 0 || release.apkUrl.length() > 0) {
            notes += (notes.length() > 0 ? "\n\n" : "") + "APK: " + (release.apkName.isEmpty() ? "KadranYukleyici-tr.apk" : release.apkName);
            notes += "\nBoyut: " + formatBytes(release.apkSize);
            if (release.apkUpdatedAt.length() > 0) notes += "\nGüncellendi: " + release.apkUpdatedAt;
            if (release.apkDownloadCount > 0) notes += "\nİndirme sayısı: " + release.apkDownloadCount;
            notes += "\nKurulum: Android kurulum onayı istenir.";
        }
        if (!update) notes += (notes.length() > 0 ? "\n\n" : "") + "Güncel sürüm; indirme gerekli değil.";
        updateNotes.setVisibility(notes.length() == 0 ? android.view.View.GONE : android.view.View.VISIBLE);
        updateNotes.setText(notes);
        final AlertDialog dialog = new AlertDialog.Builder(activity).setView(dialogView).setCancelable(true).create();
        btnClose.setOnClickListener(new ViewOnClick(dialog));
        if (update && !release.apkUrl.isEmpty()) {
            btnDownload.setVisibility(android.view.View.VISIBLE);
            btnDownload.setOnClickListener(new android.view.View.OnClickListener() { @Override public void onClick(android.view.View v) {
                dialog.dismiss();
                downloadAndInstall(activity, release.apkUrl);
            } });
        }
        if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        if (!update || !autoDownload) dialog.show();
        if (update && autoDownload && !release.apkUrl.isEmpty()) {
            dialog.show();
            downloadAndInstall(activity, release.apkUrl);
        }
    }

    private static final class ViewOnClick implements android.view.View.OnClickListener {
        private final AlertDialog dialog;
        ViewOnClick(AlertDialog dialog) { this.dialog = dialog; }
        @Override public void onClick(android.view.View v) { dialog.dismiss(); }
    }

    private static void downloadAndInstall(final Activity activity, final String apkUrl) {
        if (!canInstallApks(activity)) {
            Toast.makeText(activity, "Bu kaynaktan kurulum izni verilmeli.", Toast.LENGTH_LONG).show();
            Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(i);
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final File dest = new File(new File(activity.getCacheDir(), "hap"), "KadranYukleyici-update.apk");
                    if (dest.getParentFile() != null) dest.getParentFile().mkdirs();
                    download(apkUrl, dest);
                    new Handler(Looper.getMainLooper()).post(new Runnable() {
                        @Override public void run() { installApk(activity, dest); }
                    });
                } catch (final Exception e) {
                    new Handler(Looper.getMainLooper()).post(new Runnable() {
                        @Override public void run() { Toast.makeText(activity, "APK indirilemedi: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
                    });
                }
            }
        }).start();
    }

    private static void installApk(Context context, File apk) {
        Uri uri = HapProvider.uriFor(apk);
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri, "application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(context, "Kurulum ekranı açılamadı: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static boolean canInstallApks(Context context) {
        try {
            PackageManager pm = context.getPackageManager();
            return pm.canRequestPackageInstalls();
        } catch (Throwable t) {
            return true;
        }
    }

    private static void download(String url, File dest) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "KadranYukleyici");
        try {
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
            InputStream in = c.getInputStream();
            OutputStream out = new FileOutputStream(dest);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            out.close();
            in.close();
        } finally {
            c.disconnect();
        }
    }

    private static int currentVersionCode(Context context) {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return (int) pi.versionCode;
        } catch (Throwable t) {
            return 0;
        }
    }

    private static String currentVersionName(Context context) {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return pi.versionName == null ? "" : pi.versionName;
        } catch (Throwable t) {
            return "";
        }
    }

    private static int parseVersionCode(String tag, String body, String name) {
        int[] values = new int[]{-1};
        String all = (tag == null ? "" : tag) + "\n" + (body == null ? "" : body) + "\n" + (name == null ? "" : name);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:versionCode|versioncode|version_code)\\s*[=:]\\s*(\\d+)").matcher(all);
        if (m.find()) return Integer.parseInt(m.group(1));
        m = java.util.regex.Pattern.compile("(?<![0-9])([0-9]+)(?![0-9])").matcher(tag == null ? "" : tag);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (NumberFormatException ignored) {}
        }
        return -1;
    }

    private static boolean isDifferentVersion(String tag, String currentVersionName) {
        if (tag == null || tag.length() == 0 || currentVersionName == null) return false;
        String a = tag.trim();
        String b = currentVersionName.trim();
        if (a.startsWith("v")) a = a.substring(1);
        if (a.startsWith("V")) a = a.substring(1);
        return !a.equals(b);
    }

    private static void openBrowser(Context context, String url) {
        try { context.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Throwable ignored) {}
    }

    private static String readAll(InputStream in) throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = r.readLine()) != null) sb.append(line);
        return sb.toString();
    }

    private static String formatBytes(long bytes) {
        if (bytes <= 0) return "bilinmiyor";
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private static final class Release {
        String tag = "";
        String name = "";
        String body = "";
        String page = "";
        String apkUrl = "";
        String apkName = "";
        long apkSize = 0;
        String apkUpdatedAt = "";
        int apkDownloadCount = 0;
    }
}
