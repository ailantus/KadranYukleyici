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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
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
        public WatchInstalledItem keep;

        public String describe() {
            String deleteName = installed == null ? "" : Bridge.titleOf(installed);
            String deleteVersion = installed == null || installed.getVersion() == null ? "" : installed.getVersion();
            String keepName = keep == null ? "" : Bridge.titleOf(keep);
            String keepVersion = keep == null || keep.getVersion() == null ? "" : keep.getVersion();
            return "Silinecek: " + deleteName + (deleteVersion.length() > 0 ? " v" + deleteVersion : "")
                    + "\nKalacak: " + keepName + (keepVersion.length() > 0 ? " v" + keepVersion : "")
                    + "\nKaynak dosya: " + hwtName;
        }
    }

    public static List<Match> find(Context context, Uri folder, List<WatchInstalledItem> installed) {
        List<Match> raw = new ArrayList<Match>();
        List<Match> out = new ArrayList<Match>();
        if (context == null || folder == null || installed == null || installed.isEmpty()) return out;
        if (!isPhoneFolder(folder)) return out;
        try {
            String rootId = DocumentsContract.getTreeDocumentId(folder);
            scanTree(context, folder, rootId, installed, raw);
        } catch (Throwable ignore) {
        }
        Set<String> handledGroups = new HashSet<String>();
        Set<String> handledItems = new HashSet<String>();
        for (Match source : raw) {
            List<WatchInstalledItem> group = matchingGroup(source.title, source.hwtName, source.version, installed);
            if (group.size() < 2) continue;
            WatchInstalledItem keep = group.get(0);
            String groupKey = installedKey(keep);
            if (handledGroups.contains(groupKey)) continue;
            handledGroups.add(groupKey);
            for (int i = 1; i < group.size(); i++) {
                WatchInstalledItem delete = group.get(i);
                String itemKey = installedItemKey(delete);
                if (handledItems.contains(itemKey)) continue;
                handledItems.add(itemKey);
                Match m = new Match();
                m.hwtUri = source.hwtUri;
                m.hwtName = source.hwtName;
                m.title = source.title;
                m.version = source.version;
                m.installed = delete;
                m.keep = keep;
                out.add(m);
            }
        }
        return out;
    }


    public static boolean isPhoneFolder(Uri folder) {
        if (folder == null) return false;
        String scheme = folder.getScheme();
        if (scheme == null) return false;
        if ("file".equalsIgnoreCase(scheme)) return isPhonePath(folder.getPath());
        if (!"content".equalsIgnoreCase(scheme)) return false;
        String authority = folder.getAuthority() == null ? "" : folder.getAuthority().toLowerCase(Locale.US);
        if ("com.android.externalstorage.documents".equals(authority) || "com.android.externalstorage".equals(authority)) {
            String docId = "";
            try { docId = DocumentsContract.getTreeDocumentId(folder); } catch (Throwable ignore) { docId = folder.getLastPathSegment() == null ? "" : folder.getLastPathSegment(); }
            String lower = docId.toLowerCase(Locale.US);
            return "primary".equals(lower)
                    || lower.startsWith("primary:")
                    || lower.startsWith("raw:/storage/emulated/0")
                    || lower.startsWith("raw:/sdcard")
                    || lower.startsWith("raw:/mnt/sdcard")
                    || lower.startsWith("raw:/storage/self/primary");
        }
        if ("com.android.providers.downloads.documents".equals(authority)
                || "com.android.providers.downloads".equals(authority)
                || "com.android.downloads".equals(authority)
                || "com.android.providers.media.documents".equals(authority)
                || "com.android.providers.media".equals(authority)) return true;
        return false;
    }

    private static boolean isPhonePath(String path) {
        if (path == null) return false;
        String p = path.toLowerCase(Locale.US);
        return p.startsWith("/storage/emulated/0")
                || p.startsWith("/sdcard")
                || p.startsWith("/mnt/sdcard")
                || p.startsWith("/storage/self/primary");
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
                    Match m = new Match();
                    m.hwtUri = doc;
                    m.hwtName = name;
                    m.title = title;
                    m.version = version;
                    out.add(m);
                }
            }
        } catch (Throwable ignore) {
        } finally {
            if (c != null) c.close();
        }
    }

    private static List<WatchInstalledItem> matchingGroup(String title, String name, String version, List<WatchInstalledItem> installed) {
        String titleCompact = compactKey(title);
        String baseCompact = compactKey(stripHwt(name));
        String nameCompact = compactKey(name);
        List<WatchInstalledItem> group = new ArrayList<WatchInstalledItem>();
        for (WatchInstalledItem it : installed) {
            if (it == null) continue;
            String installedTitle = compactKey(it.getTitle());
            String id = compactKey(it.getIdentifier());
            if (installedTitle.length() == 0 && id.length() == 0) continue;
            boolean match = false;
            if (titleCompact.length() > 0 && titleCompact.equals(installedTitle)) match = true;
            if (titleCompact.length() > 0 && titleCompact.equals(id)) match = true;
            if (baseCompact.length() > 0 && baseCompact.equals(installedTitle)) match = true;
            if (baseCompact.length() > 0 && baseCompact.equals(id)) match = true;
            if (id.length() > 0 && baseCompact.contains(id)) match = true;
            if (id.length() > 0 && id.contains(baseCompact)) match = true;
            if (installedTitle.length() > 0 && (baseCompact.contains(installedTitle) || nameCompact.contains(installedTitle))) match = true;
            if (titleCompact.length() > 0 && id.contains(titleCompact)) match = true;
            if (match) group.add(it);
        }
        java.util.Collections.sort(group, new java.util.Comparator<WatchInstalledItem>() {
            @Override public int compare(WatchInstalledItem a, WatchInstalledItem b) { return installedItemKey(a).compareTo(installedItemKey(b)); }
        });
        return group;
    }

    private static String installedKey(WatchInstalledItem item) {
        return compactKey(item.getTitle()) + "|" + compactKey(item.getVersion());
    }

    private static String installedItemKey(WatchInstalledItem item) {
        return installedKey(item) + "|" + compactKey(item.getIdentifier());
    }

    private static String stripHwt(String name) {
        if (name == null) return "";
        return name.toLowerCase(Locale.US).endsWith(".hwt") ? name.substring(0, name.length() - 4) : name;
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
