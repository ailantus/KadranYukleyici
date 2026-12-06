package com.wlaz;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import com.watch.assistant.bridge.WatchInstalledItem;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class DuplicateWatchfaceFinder {
    private DuplicateWatchfaceFinder() {}

    public static final class Match {
        public Uri hwtUri;
        public String hwtName;
        public String title;
        public String version;
        public WatchInstalledItem installed;

        public String describe() {
            String installedName = installed == null ? "" : Bridge.titleOf(installed);
            String installedVersion = installed == null || installed.getVersion() == null ? "" : installed.getVersion();
            return title + (version.length() > 0 ? " v" + version : "")
                    + "\nDosya: " + hwtName
                    + "\nKurulu: " + installedName + (installedVersion.length() > 0 ? " v" + installedVersion : "");
        }
    }

    public static List<Match> find(Context context, Uri folder, List<WatchInstalledItem> installed) {
        List<Match> out = new ArrayList<Match>();
        if (context == null || folder == null || installed == null || installed.isEmpty()) return out;
        try {
            String rootId = DocumentsContract.getTreeDocumentId(folder);
            scanTree(context, folder, rootId, installed, out);
        } catch (Throwable ignore) {
        }
        return out;
    }

    private static void scanTree(Context context, Uri tree, String docId, List<WatchInstalledItem> installed, List<Match> out) {
        ContentResolver resolver = context.getContentResolver();
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        Cursor c = null;
        try {
            c = resolver.query(children,
                    new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            DocumentsContract.Document.COLUMN_MIME_TYPE},
                    null, null, null);
            if (c == null) return;
            while (c.moveToNext()) {
                String childId = c.getString(0);
                String name = c.getString(1);
                String mime = c.getString(2);
                if (name == null) name = "";
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    scanTree(context, tree, childId, installed, out);
                } else if (name.toLowerCase(Locale.US).endsWith(".hwt")) {
                    Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, childId);
                    String description = readZipText(resolver, doc, "description.xml");
                    String title = xmlTag(description, "title");
                    String version = xmlTag(description, "version");
                    String fileBase = name.toLowerCase(Locale.US).endsWith(".hwt") ? name.substring(0, name.length() - 4) : name;
                    if (title.length() == 0) title = fileBase;
                    WatchInstalledItem match = matchInstalled(title, fileBase, version, name, installed);
                    if (match != null) {
                        Match m = new Match();
                        m.hwtUri = doc;
                        m.hwtName = name;
                        m.title = title;
                        m.version = version;
                        m.installed = match;
                        out.add(m);
                    }
                }
            }
        } catch (Throwable ignore) {
        } finally {
            if (c != null) c.close();
        }
    }

    private static WatchInstalledItem matchInstalled(String title, String fileBase, String version, String name, List<WatchInstalledItem> installed) {
        String titleCompact = compactKey(title);
        String baseCompact = compactKey(fileBase);
        String nameCompact = compactKey(name);
        for (WatchInstalledItem it : installed) {
            if (it == null) continue;
            String installedTitle = compactKey(it.getTitle());
            String id = compactKey(it.getIdentifier());
            if (installedTitle.length() == 0 && id.length() == 0) continue;
            if (titleCompact.length() > 0 && titleCompact.equals(installedTitle)) return it;
            if (titleCompact.length() > 0 && titleCompact.equals(id)) return it;
            if (baseCompact.length() > 0 && baseCompact.equals(installedTitle)) return it;
            if (baseCompact.length() > 0 && baseCompact.equals(id)) return it;
            if (id.length() > 0 && baseCompact.contains(id)) return it;
            if (id.length() > 0 && id.contains(baseCompact)) return it;
            if (installedTitle.length() > 0 && (baseCompact.contains(installedTitle) || nameCompact.contains(installedTitle))) return it;
            if (titleCompact.length() > 0 && id.contains(titleCompact)) return it;
        }
        return null;
    }

    private static String readZipText(ContentResolver resolver, Uri uri, String wanted) {
        InputStream in = null;
        ZipInputStream zip = null;
        try {
            in = resolver.openInputStream(uri);
            if (in == null) return "";
            zip = new ZipInputStream(in);
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                if (wanted.equals(e.getName())) return new String(readAll(zip), StandardCharsets.UTF_8);
            }
        } catch (Throwable ignore) {
        } finally {
            try { if (zip != null) zip.close(); else if (in != null) in.close(); } catch (Throwable ignore) {}
        }
        return "";
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static String xmlTag(String xml, String tag) {
        if (xml == null) return "";
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("<" + tag + ">(.*?)</" + tag + ">", java.util.regex.Pattern.DOTALL).matcher(xml);
            if (m.find()) return m.group(1).trim();
        } catch (Throwable ignore) {
        }
        return "";
    }

    private static String compactKey(String s) {
        if (s == null) return "";
        return s.trim().toLowerCase(Locale.US).replaceAll("[^a-z0-9]+", "");
    }
}
