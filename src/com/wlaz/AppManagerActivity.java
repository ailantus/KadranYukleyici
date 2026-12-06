package com.wlaz;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class AppManagerActivity extends Activity {

    private String addr = "";
    private int type = 1;
    private TextView tip;
    private BaseAdapter adapter;
    private final List<Object> data = new ArrayList<Object>();
    private final Handler h = new Handler(Looper.getMainLooper());
    private BroadcastReceiver installRx;
    private Object lbm;
    /** 替换法：当前可选的表盘槽列表（选完文件后再让用户选） */
    private List<Object> replaceFaces;
    private final java.util.Set<Uri> selectedHwt = new java.util.LinkedHashSet<Uri>();
    private volatile java.util.concurrent.CountDownLatch currentInstallLatch;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_apps);
        addr = getIntent().getStringExtra("addr");
        if (addr == null) addr = "";
        type = getIntent().getIntExtra("type", 2);
        type = 2;
        ((TextView) findViewById(R.id.title)).setText("Kadran yönetimi");
        tip = (TextView) findViewById(R.id.tip);
        findViewById(R.id.back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        findViewById(R.id.refresh).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (type == 2) scanWatchfaceFolder();
                else load();
            }
        });
        findViewById(R.id.installed).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                load();
            }
        });
        findViewById(R.id.add).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                chooseInstallMode();
            }
        });
        adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return data.size();
            }

            @Override
            public Object getItem(int p) {
                return data.get(p);
            }

            @Override
            public long getItemId(int p) {
                return p;
            }

            @Override
            public View getView(int p, View cv, ViewGroup parent) {
                if (cv == null) cv = LayoutInflater.from(AppManagerActivity.this).inflate(R.layout.item_watchface, parent, false);
                Object it = data.get(p);
                ImageView img = (ImageView) cv.findViewById(R.id.img);
                TextView name = (TextView) cv.findViewById(R.id.name);
                TextView details = (TextView) cv.findViewById(R.id.details);
                TextView status = (TextView) cv.findViewById(R.id.status);
                if (it instanceof HwtInfo) {
                    final HwtInfo hwt = (HwtInfo) it;
                    name.setText(hwt.title);
                    details.setText(hwt.screen + (hwt.version.length() > 0 ? " · v" + hwt.version : "") + "\n" + hwt.name);
                    if (isWatchfaceInstalledOnDevice(hwt)) {
                        status.setText("✓ Kurulu");
                        status.setTextColor(0xFF22C55E);
                    } else {
                        status.setText(selectedHwt.contains(hwt.uri) ? "☑ Seçili" : ".hwt");
                        status.setTextColor(selectedHwt.contains(hwt.uri) ? 0xFF22C55E : getResources().getColor(R.color.tx2));
                    }
                    if (hwt.preview != null) img.setImageBitmap(hwt.preview);
                    else img.setImageResource(R.drawable.ic_theme);
                    cv.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            hwtActions(hwt);
                        }
                    });
                    cv.setOnLongClickListener(new View.OnLongClickListener() {
                        @Override
                        public boolean onLongClick(View v) {
                            toggleHwtSelection(hwt);
                            return true;
                        }
                    });
                } else {
                    name.setText(Bridge.titleOf(it));
                    details.setText(Bridge.subOf(it));
                    status.setText("✓ Kurulu");
                    status.setTextColor(0xFF22C55E);
                    img.setImageResource(R.drawable.ic_theme);
                    final Object item = it;
                    cv.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            actions(item);
                        }
                    });
                }
                return cv;
            }
        };
        ((ListView) findViewById(R.id.list)).setAdapter(adapter);

        installRx = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                String act = i.getAction();
                if (WatchConst.ACTION_INSTALL_MESSAGE.equals(act)) {
                    tip.setText(String.valueOf(i.getStringExtra("message")));
                } else if (WatchConst.ACTION_INSTALL_PROGRESS.equals(act)) {
                    tip.setText("Kurulum paketi aktarılıyor " + i.getIntExtra("progress", 0) + "%");
                } else if (WatchConst.ACTION_INSTALL_FINISHED.equals(act)) {
                    if (currentInstallLatch != null) currentInstallLatch.countDown();
                    tip.setText("Kurulum tamamlandı; liste yenileniyor…");
                    h.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            load();
                        }
                    }, 1500);
                } else if (WatchConst.ACTION_INSTALL_FAILED.equals(act)) {
                    if (currentInstallLatch != null) currentInstallLatch.countDown();
                    tip.setText("Kurulum başarısız：" + i.getStringExtra("message"));
                }
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(WatchConst.ACTION_INSTALL_MESSAGE);
        f.addAction(WatchConst.ACTION_INSTALL_PROGRESS);
        f.addAction(WatchConst.ACTION_INSTALL_FINISHED);
        f.addAction(WatchConst.ACTION_INSTALL_FAILED);
        try {
            // LocalBroadcastManager 现在是本工程内的源码类（androidx.localbroadcastmanager 包），直接引用
            Class<?> lbc = Class.forName("androidx.localbroadcastmanager.content.LocalBroadcastManager", true, getClassLoader());
            lbm = lbc.getMethod("getInstance", Context.class).invoke(null, this);
            lbc.getMethod("registerReceiver", BroadcastReceiver.class, IntentFilter.class).invoke(lbm, installRx, f);
        } catch (Throwable t) {
            registerReceiver(installRx, f);
        }
        load();
        handleIncomingWatchface(getIntent());
        if (getIntent() != null && getIntent().getBooleanExtra("open_loadable", false)) scanWatchfaceFolder();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingWatchface(intent);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (installRx != null) {
            try {
                if (lbm != null) lbm.getClass().getMethod("unregisterReceiver", BroadcastReceiver.class).invoke(lbm, installRx);
                else unregisterReceiver(installRx);
            } catch (Throwable ignore) {
            }
        }
    }
    /** 右上角「Kur」：应用页问用哪种方式，表盘页问直接传还是替换法 */
    private void chooseInstallMode() {
        if (type == 2) {
            if (!selectedHwt.isEmpty()) {
                installSelectedWatchfaces();
                return;
            }
            scanWatchfaceFolder();
            return;
        }
        final String[] items = new String[]{
                "直接Kur（仅支持已签名的 .hap）",
                "签名后再Kur（仅支持 .app）",
                "İptal"};
        new AlertDialog.Builder(this)
                .setTitle("导入应用")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            pickPackage(7, new String[]{"*/*"}, "Kurulum paketi seç");
                        } else if (which == 1) {
                            if (!Dl.ensureConnected(AppManagerActivity.this)) return;
                            pickPackage(8, new String[]{"*/*"}, "Kurulum paketi seç");
                        }
                    }
                })
                .show();
    }

    /**
     * 表盘Kur方式选择。
     *
     * <ul>
     *   <li><b>Doğrudan aktar</b>：老流程，走普通「新增表盘」。固件 < 鸿蒙 6.0.0.32 可用。</li>
     *   <li><b>替换法</b>：鸿蒙 6.0.0.32 起普通新增会被Sunucu授权/绑定/摘要校验拦掉，
     *       改成挑一个手表上已登记的Normal kadran槽，用原资源 ID + 版本号 +1 做「新版本替换」。
     *       移植自 WristMirror-1.1.0。</li>
     * </ul>
     */
    private void chooseWatchfaceInstallMode() {
        final String[] items = new String[]{
                "Doğrudan aktarım (HarmonyOS 6.0.0.32 altı)",
                "Değiştirme yöntemi (HarmonyOS 6.0.0.32 ve üstü)",
                "İptal"};
        new AlertDialog.Builder(this)
                .setTitle("YÜKLE")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            pickPackage(9, new String[]{"application/octet-stream", "*/*"}, "Kadran dosyası seç (.hwt)");
                        } else if (which == 1) {
                            if (!Dl.ensureConnected(AppManagerActivity.this)) return;
                            startReplaceFlow();
                        }
                    }
                })
                .show();
    }

    /**
     * 替换法第 1 步：先选本地 .hwt。
     * 选完文件不会立即传输 —— 还要再选「替换哪一块表盘」并确认。
     */
    private void startReplaceFlow() {
        Bridge.log("REPLACE step1 startReplaceFlow enter addr=" + addr);
        if (!Bridge.ready()) {
            Bridge.init(this);
            if (!Bridge.ready()) {
                Bridge.log("REPLACE step1 ABORT bridge not ready: " + Bridge.error());
                tip.setText("Alt katman hazır değil: " + Bridge.error());
                return;
            }
        }
        List<Object> faces = new ArrayList<Object>();
        for (com.watch.assistant.bridge.WatchInstalledItem it : Bridge.items(addr, 2)) {
            faces.add(it);
        }
        Bridge.log("REPLACE step1 items=" + faces.size());
        if (faces.isEmpty()) {
            // 列表还没读到就先催一次，但不要卡住流程：
            // 选完文件后 chooseReplaceTarget 会再现场取一次列表。
            Bridge.requestApps(addr);
            tip.setText("Kadran listesi henüz okunamadı; liste yenilendi. Dosyayı seçin, sonra hedef kadranı seçin.");
        }
        replaceFaces = faces;
        pickPackage(10, new String[]{"application/octet-stream", "*/*"}, "Kadran dosyası seç (.hwt)");
    }

    /**
     * 替换法第 2 步：选要被替换的目标表盘槽。
     *
     * 排序规则：越可能被固件接受的越靠前。
     *   1. 真正的中性Normal kadran（不带预置位）—— 最稳
     *   2. 带可Sil位的Önceden yüklenmiş kadran —— 通常也能走原 ID 替换
     *   3. 其它可尝试的
     *   4. 视频/相册/贴纸这类扩展表盘 —— 直接禁用
     *
     * 能不能成功最终由固件回 need 决定，这里只负责把顺序排好。
     */
    private void chooseReplaceTarget(final Uri hwt) {
        Bridge.log("REPLACE step2 chooseReplaceTarget file=" + fileNameOf(hwt));
        // 不能只依赖成员变量 replaceFaces：选文件期间 Activity 可能被系统回收重建，
        // 重建后 replaceFaces 是 null。这里每次现场重新取一次列表。
        if (!Bridge.ready()) {
            Bridge.init(this);
            if (!Bridge.ready()) {
                Bridge.log("REPLACE step2 ABORT bridge not ready " + Bridge.error());
                tip.setText("Alt katman hazır değil: " + Bridge.error());
                return;
            }
        }
        List<Object> source = new ArrayList<Object>();
        for (com.watch.assistant.bridge.WatchInstalledItem it : Bridge.items(addr, 2)) {
            source.add(it);
        }
        if (source.isEmpty() && replaceFaces != null) {
            source = replaceFaces;
        }
        Bridge.log("REPLACE step2 items=" + source.size() + " addr=" + addr);
        if (source.isEmpty()) {
            Bridge.log("REPLACE step2 ABORT list empty");
            tip.setText("Kadran listesi boş; önce Yenile’ye dokunun, liste gelsin, sonra Kur’a dokunun.");
            new AlertDialog.Builder(this)
                    .setTitle("Değiştirilemiyor")
                    .setMessage("Kadran listesi boş.\nÖnce sağ üstten Yenile’ye dokunun; kadranlar görününce Kur → Değiştirme yöntemi seçin.")
                    .setPositiveButton("Tamam", null)
                    .show();
            return;
        }
        final List<Object> faces = source;
        if (faces == null || faces.isEmpty()) {
            tip.setText("Kadran listesi yok; önce bir kez Yenile’ye dokunun.");
            return;
        }

        // 先分拣再排序：只有严格değiştirilebilir(rank 0)才可选，其余一律 rank 9 禁用并写明原因。
        // 实测放宽放行的Önceden yüklenmiş kadran会被固件直接回 100014 / need=0，所以不再给「可尝试」入口。
        List<Object> ordered = new ArrayList<Object>();
        List<Integer> ranks = new ArrayList<Integer>();
        int strictCount = 0;
        for (int i = 0; i < faces.size(); i++) {
            Object it = faces.get(i);
            int rank;
            if (Bridge.isWatchfaceReplaceable(it)) {
                rank = 0;
                strictCount++;
            } else {
                rank = 9;
            }
            ordered.add(it);
            ranks.add(Integer.valueOf(rank));
        }
        Bridge.log("REPLACE step2 strictCount=" + strictCount + " total=" + faces.size());
        for (Object it : faces) {
            Bridge.log("REPLACE step2 item " + Bridge.titleOf(it)
                    + " ver=" + versionOf(it)
                    + " rawType=" + rawTypeOf(it)
                    + " expand=" + expandTypeOf(it)
                    + " replaceable=" + Bridge.isWatchfaceReplaceable(it)
                    + " why=" + Bridge.replaceabilityOf(it));
        }

        // 稳定插入排序：rank 小的往前，同 rank 保持原顺序
        List<Object> sorted = new ArrayList<Object>();
        List<Integer> sortedRanks = new ArrayList<Integer>();
        for (int targetRank = 0; targetRank <= 9; targetRank++) {
            for (int i = 0; i < ordered.size(); i++) {
                if (ranks.get(i).intValue() == targetRank) {
                    sorted.add(ordered.get(i));
                    sortedRanks.add(ranks.get(i));
                }
            }
        }

        int usable = 0;
        for (int i = 0; i < sortedRanks.size(); i++) {
            if (sortedRanks.get(i).intValue() != 9) usable++;
        }
        if (usable == 0) {
            Bridge.log("REPLACE step2 ABORT usable=0 total=" + sorted.size());
            String msg = "Bu saatte değiştirilebilecek hedef kadran yok (silinebilir olmalı; önceden yüklenmiş, deneme, video, galeri, kağıt/auflage ve özel kadranlar seçilemez).\n\n"
                    + sorted.size() + " kadran okundu; hiçbiri değiştirilemez.\n"
                    + "Önce saate üçüncü taraf bir kadran ekleyin, sonra tekrar deneyin.";
            tip.setText("Değiştirilebilir kadran yok; ayrıntılar için pencereye bakın.");
            new AlertDialog.Builder(this)
                    .setTitle("Değiştirilemiyor")
                    .setMessage(msg)
                    .setPositiveButton("Tamam", null)
                    .show();
            return;
        }

        final List<Object> targetList = sorted;
        final String[] labels = new String[sorted.size()];
        for (int i = 0; i < sorted.size(); i++) {
            Object it = sorted.get(i);
            int rank = sortedRanks.get(i).intValue();
            String title = Bridge.titleOf(it);
            if (title == null || title.trim().length() == 0) title = "Adsız kadran";
            String cur = versionOf(it);
            String next = Bridge.replacementVersionFor(it);
            boolean ok = rank != 9;

            StringBuilder sb = new StringBuilder();
            sb.append(ok ? "✓ " : "✗ ").append(title);
            if (cur != null && cur.length() > 0 && next != null && next.length() > 0) {
                sb.append("　").append(cur).append(" → ").append(next);
            }
            // 第二行只留最关键的短标签，避免像之前那样把整段说明挤成一坨
            if (rank == 0) {
                sb.append("\n    Normal kadran (firmware yeniden yazmaya izin veriyor); değiştirilebilir");
            } else {
                sb.append("\n　　").append(Bridge.replaceabilityOf(it)).append("，seçilemez");
            }
            labels[i] = sb.toString();
        }

        String note;
        if (strictCount == 0) {
            note = "Bu saatte firmware yeniden yazmaya izin veren normal kadran yok (silinebilir olmalı; önceden yüklenmiş, deneme ve özel kadranlar kabul edilmez).\n"
                    + "Önceden yüklenmiş kadranlarda firmware değiştirmeyi reddedebilir (100014 / need=0); bu nedenle seçenek kapatıldı.\n"
                    + "Önce saate üçüncü taraf bir kadran ekleyin, sonra tekrar deneyin.";
        } else {
            note = "Yalnızca normal kadran işaretli öğeler değiştirilebilir; diğerlerini firmware reddeder.";
        }

        // 不要用 setMessage + setItems：两者同时存在时，多行说明会把列表区挤成 0 高，
        // 弹窗只剩标题、说明和「İptal」，列表项完全看不见。这里自己拼一个可滚动列表。
        final AlertDialog[] holder = new AlertDialog[1];
        float density = getResources().getDisplayMetrics().density;
        int pad = (int) (density * 16);

        android.widget.LinearLayout root = new android.widget.LinearLayout(this);
        root.setOrientation(android.widget.LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView head = new TextView(this);
        head.setText(note);
        head.setTextSize(12);
        head.setPadding(0, 0, 0, pad);
        root.addView(head);

        android.widget.ScrollView sc = new android.widget.ScrollView(this);
        android.widget.LinearLayout list = new android.widget.LinearLayout(this);
        list.setOrientation(android.widget.LinearLayout.VERTICAL);
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView row = new TextView(this);
            row.setText(labels[i]);
            row.setTextSize(14);
            row.setPadding(pad / 2, pad, pad / 2, pad);
            if (sortedRanks.get(i).intValue() == 9) {
                row.setTextColor(0xFF888888);
                row.setAlpha(0.7f);
            }
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Object target = targetList.get(idx);
                    if (!Bridge.isWatchfaceReplaceable(target)) {
                        Toast.makeText(AppManagerActivity.this,
                                "Bu öğe değiştirmeyi desteklemiyor: " + Bridge.replaceabilityOf(target), Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (holder[0] != null) holder[0].dismiss();
                    confirmReplace(hwt, target);
                }
            });
            list.addView(row, new android.widget.LinearLayout.LayoutParams(-1, -2));
        }
        sc.addView(list, new android.widget.LinearLayout.LayoutParams(-1, -2));
        int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.55f);
        root.addView(sc, new android.widget.LinearLayout.LayoutParams(-1, maxH));

        holder[0] = new AlertDialog.Builder(this)
                .setTitle("Değiştirilecek kadranı seç")
                .setView(root)
                .setNegativeButton("İptal", null)
                .create();
        holder[0].show();
    }

    private String versionOf(Object it) {
        try {
            return String.valueOf(it.getClass().getMethod("getVersion").invoke(it));
        } catch (Throwable t) {
            return "";
        }
    }

    /** 日志用：表盘原始 type 位，-1 表示没读到 */
    private String rawTypeOf(Object it) {
        try {
            Object v = it.getClass().getMethod("getRawType").invoke(it);
            int n = ((Integer) v).intValue();
            return "0x" + Integer.toHexString(n & 0xFF) + (n < 0 ? "(未读到)" : "");
        } catch (Throwable t) {
            return "?";
        }
    }

    /** 日志用：表盘 expandType，-1 表示没读到 */
    private String expandTypeOf(Object it) {
        try {
            Object v = it.getClass().getMethod("getRawExpandType").invoke(it);
            return String.valueOf(((Integer) v).intValue());
        } catch (Throwable t) {
            return "?";
        }
    }

    /** 替换法第 3 步：确认 */
    private void confirmReplace(final Uri hwt, final Object target) {
        final String newVer = Bridge.replacementVersionFor(target);
        Bridge.log("REPLACE step2b confirmReplace dialog target=" + Bridge.titleOf(target)
                + " ver=" + versionOf(target) + " -> " + newVer);
        String msg = "Yerel dosya: " + fileNameOf(hwt)
                + "\nHedef kadran: " + Bridge.titleOf(target)
                + "\nSürüm: " + versionOf(target) + " → " + newVer
                + "\n\nDeğiştirme, bu kadran slotunun eski içeriğini silecektir."
                + "\nAktarım bittiğinde saatte görüntüyü onaylayın.";
        new AlertDialog.Builder(this)
                .setTitle("Değiştirmeyi onayla")
                .setMessage(msg)
                .setPositiveButton("Değiştirmeyi başlat", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        Bridge.log("REPLACE step2c user tapped Değiştirmeyi başlat target=" + Bridge.titleOf(target));
                        if (!Bridge.installWatchfaceByReplace(addr, target, hwt, AppManagerActivity.this)) {
                            String why = Bridge.error();
                            android.util.Log.w("WatchfaceReplace", "install by replace rejected: " + why);
                            tip.setText("Değiştirme başlatılamadı: " + why);
                            new AlertDialog.Builder(AppManagerActivity.this)
                                    .setTitle("Değiştirme başlatılamadı")
                                    .setMessage(why)
                                    .setPositiveButton("Tamam", null)
                                    .show();
                            return;
                        }
                        tip.setText("Değiştirme isteği gönderildi; saat yanıtı bekleniyor…");
                    }
                })
                .setNegativeButton("İptal", null)
                .show();
    }


    private static final int FOLDER_REQUEST = 99;
    private static final String WATCHFACE_FOLDER_KEY = "watchface_folder";

    /** Kadran kur: secili klasoru otomatik tara, .hwt kadranlari onizlemeli listele. */
    private void scanWatchfaceFolder() {
        SharedPreferences prefs = getSharedPreferences("kadran", MODE_PRIVATE);
        String saved = prefs.getString(WATCHFACE_FOLDER_KEY, null);
        if (saved != null && saved.length() > 0) {
            try {
                scanWatchfaceFolder(Uri.parse(saved));
                return;
            } catch (Throwable t) {
                prefs.edit().remove(WATCHFACE_FOLDER_KEY).apply();
            }
        }
        chooseWatchfaceFolder();
    }

    private void chooseWatchfaceFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(Intent.createChooser(i, "Kadran klasörünü seç"), FOLDER_REQUEST);
        } catch (Throwable t) {
            Toast.makeText(this, "Klasör seçici yok", Toast.LENGTH_SHORT).show();
        }
    }

    private void scanWatchfaceFolder(Uri folder) {
        selectedHwt.clear();
        List<HwtInfo> found = new ArrayList<HwtInfo>();
        if (!DuplicateWatchfaceFinder.isPhoneFolder(folder)) {
            data.clear();
            adapter.notifyDataSetChanged();
            tip.setText("Sadece telefondaki klasörler taranabilir.");
            return;
        }
        try {
            String rootId = DocumentsContract.getTreeDocumentId(folder);
            scanTree(folder, rootId, found);
        } catch (Throwable t) {
            tip.setText("Klasör okunamadı: " + t.getMessage());
        }
        Collections.sort(found, new Comparator<HwtInfo>() {
            @Override
            public int compare(HwtInfo a, HwtInfo b) {
                return a.title.compareToIgnoreCase(b.title);
            }
        });
        markInstalledHwt(found);
        data.clear();
        data.addAll(found);
        adapter.notifyDataSetChanged();
        if (found.isEmpty()) tip.setText("Seçili klasörde .hwt kadran bulunamadı. YÜKLE ile klasörü değiştirin.");
        else tip.setText(found.size() + " kadran bulundu. Önizlemeyi görüp kurmak için dokunun.");
    }


    private void markInstalledHwt(List<HwtInfo> found) {
        List<com.watch.assistant.bridge.WatchInstalledItem> installed = new ArrayList<com.watch.assistant.bridge.WatchInstalledItem>();
        try {
            Bridge.init(this);
            installed.addAll(Bridge.items(addr, 2));
        } catch (Throwable ignore) {
        }
        for (HwtInfo hwt : found) hwt.installedOnWatch = isInstalledMatch(hwt, installed);
    }

    private boolean isWatchfaceInstalledOnDevice(HwtInfo hwt) {
        if (hwt.installedOnWatch) return true;
        try {
            Bridge.init(this);
            return isInstalledMatch(hwt, Bridge.items(addr, 2));
        } catch (Throwable ignore) {
            return false;
        }
    }

    private boolean isInstalledMatch(HwtInfo hwt, List<com.watch.assistant.bridge.WatchInstalledItem> installed) {
        if (hwt == null || installed == null || installed.isEmpty()) return false;
        String hwtName = normalizeWatchfaceKey(hwt.name);
        String hwtTitle = normalizeWatchfaceKey(hwt.title);
        String hwtBase = hwtName.endsWith(".hwt") ? hwtName.substring(0, hwtName.length() - 4) : hwtName;
        String hwtBaseCompact = compactKey(hwtBase);
        String hwtTitleCompact = compactKey(hwtTitle);
        for (com.watch.assistant.bridge.WatchInstalledItem it : installed) {
            if (it == null) continue;
            String title = normalizeWatchfaceKey(it.getTitle());
            String id = normalizeWatchfaceKey(it.getIdentifier());
            String titleCompact = compactKey(title);
            String idCompact = compactKey(id);
            if (hwtTitleCompact.length() > 0 && (hwtTitleCompact.equals(titleCompact) || hwtTitleCompact.equals(idCompact))) return true;
            if (hwtBaseCompact.length() > 0 && (hwtBaseCompact.equals(titleCompact) || hwtBaseCompact.equals(idCompact))) return true;
            if (hwtBaseCompact.length() > 0 && idCompact.length() > 0 && (idCompact.contains(hwtBaseCompact) || hwtBaseCompact.contains(idCompact))) return true;
            if (hwtTitleCompact.length() > 0 && idCompact.length() > 0 && (idCompact.contains(hwtTitleCompact) || hwtTitleCompact.contains(idCompact))) return true;
            if (titleCompact.length() > 0 && (hwtBaseCompact.contains(titleCompact) || hwtTitleCompact.contains(titleCompact))) return true;
        }
        return false;
    }

    private String compactKey(String s) {
        if (s == null) return "";
        return s.trim().toLowerCase(Locale.US).replaceAll("[^a-z0-9]+", "");
    }

    private String normalizeWatchfaceKey(String s) {
        if (s == null) return "";
        return s.trim().toLowerCase(Locale.US).replace('_', ' ').replace('-', ' ');
    }

    private void scanTree(Uri tree, String docId, List<HwtInfo> out) {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        Cursor c = null;
        try {
            c = getContentResolver().query(children,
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
                    scanTree(tree, childId, out);
                } else if (name.toLowerCase(Locale.US).endsWith(".hwt")) {
                    Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, childId);
                    HwtInfo info = readHwt(doc, name);
                    if (info != null) out.add(info);
                }
            }
        } catch (Throwable ignore) {
        } finally {
            if (c != null) c.close();
        }
    }

    private HwtInfo readHwt(Uri uri, String name) {
        HwtInfo info = new HwtInfo();
        info.uri = uri;
        info.name = name;
        info.title = name.endsWith(".hwt") ? name.substring(0, name.length() - 4) : name;
        info.screen = "HWHD09";
        info.version = "";
        info.preview = null;
        String description = readZipText(uri, new String[]{"description.xml"});
        if (description != null) {
            String title = xmlTag(description, "title");
            String screen = xmlTag(description, "screen");
            String version = xmlTag(description, "version");
            if (title.length() > 0) info.title = title;
            if (screen.length() > 0) info.screen = screen;
            info.version = version;
        }
        byte[] preview = readZipEntry(uri, new String[]{"preview/cover.jpg", "preview/icon_small.jpg", "cover.jpg", "icon_small.jpg", "preview/aod.jpg"});
        if (preview != null) info.preview = BitmapFactory.decodeByteArray(preview, 0, preview.length);
        return info;
    }

    private String readZipText(Uri uri, String[] names) {
        byte[] b = readZipEntry(uri, names);
        return b == null ? null : new String(b, StandardCharsets.UTF_8);
    }

    private byte[] readZipEntry(Uri uri, String[] names) {
        InputStream in = null;
        ZipInputStream zip = null;
        try {
            in = getContentResolver().openInputStream(uri);
            if (in == null) return null;
            zip = new ZipInputStream(in);
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                String n = e.getName();
                for (String wanted : names) {
                    if (n.equalsIgnoreCase(wanted)) return readAll(zip);
                }
            }
        } catch (Throwable ignore) {
        } finally {
            try { if (zip != null) zip.close(); else if (in != null) in.close(); } catch (Throwable ignore) {}
        }
        return null;
    }

    private byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private String xmlTag(String xml, String tag) {
        try {
            java.util.regex.Matcher m = Pattern.compile("<" + tag + ">(.*?)</" + tag + ">", Pattern.DOTALL).matcher(xml);
            if (m.find()) return m.group(1).trim();
        } catch (Throwable ignore) {
        }
        return "";
    }

    private void hwtActions(final HwtInfo hwt) {
        toggleHwtSelection(hwt);
        String message = selectedHwt.size() + " kadran seçili.\n\n"
                + "Kadran: " + hwt.title
                + "\nSürüm: " + (hwt.version.length() > 0 ? hwt.version : "belirtilmemiş")
                + "\nEkran: " + hwt.screen
                + "\nDosya: " + hwt.name
                + "\n\nBirden fazla kadran seçmek için diğer kadranlara da dokunun.";
        new AlertDialog.Builder(this)
                .setTitle(selectedHwt.contains(hwt.uri) ? "Kadran seçildi" : "Kadran seçimi kaldırıldı")
                .setMessage(message)
                .setPositiveButton("Seçili kadranları yükle", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        installSelectedWatchfaces();
                    }
                })
                .setNeutralButton("Kadran yükle", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        selectedHwt.clear();
                        selectedHwt.add(hwt.uri);
                        installSelectedWatchfaces();
                    }
                })
                .setNegativeButton("Kapat", null)
                .show();
    }

    private void toggleHwtSelection(HwtInfo hwt) {
        if (hwt == null || hwt.uri == null) return;
        if (selectedHwt.contains(hwt.uri)) selectedHwt.remove(hwt.uri);
        else selectedHwt.add(hwt.uri);
        adapter.notifyDataSetChanged();
    }

    private void installSelectedWatchfaces() {
        final java.util.List<Uri> uris = new java.util.ArrayList<Uri>(selectedHwt);
        if (uris.isEmpty()) {
            Toast.makeText(this, "Kadran seçilmedi.", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Kadranlar yüklensin mi?")
                .setMessage(uris.size() + " kadran seçildi. Kadranları yüklemek istiyor musunuz?")
                .setPositiveButton("Kadranları yükle", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        installWatchfaces(uris);
                    }
                })
                .setNegativeButton("İptal", null)
                .show();
    }

    private void installWatchfaces(final java.util.List<Uri> uris) {
        Bridge.init(AppManagerActivity.this);
        if (!Bridge.ready()) {
            tip.setText("Alt katman hazır değil: " + Bridge.error());
            return;
        }
        tip.setText(uris.size() + " kadran yükleme kuyruğa alındı…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                int started = 0;
                for (Uri uri : uris) {
                    java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
                    currentInstallLatch = latch;
                    boolean ok = installWatchface(uri);
                    if (ok) started++;
                    if (ok) {
                        try {
                            latch.await(120000L, java.util.concurrent.TimeUnit.MILLISECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                    currentInstallLatch = null;
                }
                final int sent = started;
                h.post(new Runnable() {
                    @Override
                    public void run() {
                        selectedHwt.clear();
                        adapter.notifyDataSetChanged();
                        tip.setText(sent + "/" + uris.size() + " kadran için yükleme komutu gönderildi; saat yanıtı bekleniyor…");
                    }
                });
            }
        }).start();
    }


    private static class HwtInfo {
        Uri uri;
        String name;
        String title;
        String screen;
        String version;
        Bitmap preview;
        boolean installedOnWatch;
    }


    private void handleIncomingWatchface(Intent intent) {
        if (intent == null) return;
        Uri uri = null;
        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action)) {
            uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        } else if (Intent.ACTION_VIEW.equals(action)) {
            uri = intent.getData();
        }
        if (uri == null) return;
        String name = fileNameOf(uri);
        if (name.length() > 0 && !name.toLowerCase(Locale.US).endsWith(".hwt")) {
            Toast.makeText(this, "Kadran için .hwt dosyası seçin.", Toast.LENGTH_LONG).show();
            return;
        }
        HwtInfo info = readHwt(uri, name.length() > 0 ? name : "kadran.hwt");
        if (info == null) {
            Toast.makeText(this, ".hwt kadranı okunamadı.", Toast.LENGTH_LONG).show();
            return;
        }
        hwtActions(info);
    }

    private void pickPackage(int req) {
        pickPackage(req, new String[]{"*/*"}, "Kurulum paketi seç");
    }

    private void pickPackage(int req, String[] types, String title) {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType(types[0]);
        if (types.length > 1) {
            // 有些文件管理器会给 .hwt 报成 octet-stream，加一层兜底
            i.putExtra(Intent.EXTRA_MIME_TYPES, types);
        }
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(i, title), req);
        } catch (Exception e) {
            Toast.makeText(this, "Dosya seçici yok", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent d) {
        super.onActivityResult(req, res, d);
        if (res != RESULT_OK || d == null) return;
        if (req == FOLDER_REQUEST && d.getData() != null) {
            Uri folder = d.getData();
            try {
                getContentResolver().takePersistableUriPermission(folder, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Throwable ignore) {
            }
            SharedPreferences prefs = getSharedPreferences("kadran", MODE_PRIVATE);
            prefs.edit().putString(WATCHFACE_FOLDER_KEY, folder.toString()).apply();
            scanWatchfaceFolder(folder);
            return;
        }
        if (d.getData() == null) return;
        final Uri uri = d.getData();
        if (req == 7) {
            // 直接Kur：包必须是已签名 HAP，原样交给原版Kur引擎
            Bridge.init(this);
            if (!Bridge.install(addr, uri, this)) {
                tip.setText("Kurulum başlatılamadı：" + Bridge.error());
                return;
            }
            tip.setText("Kurulum isteği gönderildi; saat yanıtı bekleniyor…");
        } else if (req == 8) {
            signAndInstall(uri);
        } else if (req == 9) {
            installWatchface(uri);
        } else if (req == 10) {
            // 替换法：文件选完了，接着让用户选要替换哪一块
            chooseReplaceTarget(uri);
        }
    }

    /**
     * 表盘Kur（.hwt）。
     *
     * 表盘和 .hap/.app 是两套东西：.hwt 是手表表盘资源包，
     * 原版Kur引擎靠 HuaweiInstallPackageInspector 认出它是 watchface 后走
     * SERVICE_WATCHFACE 的上传通道，不需要也**不能**走 DevEco 签名流程
     * （签名只针对 hap/app，给 hwt 套签名会直接失败）。
     * 所以这里只做文件类型确认，然后原样交给原版引擎。
     */
    private boolean installWatchface(final Uri uri) {
        final String name = fileNameOf(uri);
        if (name.length() > 0 && !name.toLowerCase(java.util.Locale.US).endsWith(".hwt")) {
            h.post(new Runnable() {
                @Override public void run() {
                    new AlertDialog.Builder(AppManagerActivity.this)
                            .setTitle("Dosya türü yanlış")
                            .setMessage("Kadran için .hwt dosyası gerekir; seçilen: \n" + name)
                            .setPositiveButton("Tamam", null)
                            .show();
                }
            });
            return false;
        }
        Bridge.init(this);
        if (!Bridge.ready()) {
            setTipMain("Alt katman hazır değil: " + Bridge.error());
            return false;
        }
        if (!Bridge.install(addr, uri, this)) {
            setTipMain("Kurulum başlatılamadı：" + Bridge.error());
            return false;
        }
        setTipMain("YÜKLE komutu gönderildi; saat yanıtı bekleniyor…");
        return true;
    }

    private void setTipMain(final String text) {
        h.post(new Runnable() {
            @Override public void run() { tip.setText(text); }
        });
    }

    /** 签名后再Kur：把本地包交给 Dl 走与「Al」完全相同的 DevEco 签名流程 */
    private void signAndInstall(final Uri uri) {
        // appKey 必须和「Al」里对同一个软件用的值一致，才能复用同一个 AGC 应用/包名。
        // 本地导入时没有 AppItem.id，就按包内 bundleName 派生，得到 stable 的 u_<bundle> 与固定 com.wlaz.* 包名。
        final ProgressDialog pd = new ProgressDialog(this);
        pd.setMessage("Hazırlanıyor…");
        pd.setCancelable(false);
        pd.show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                File src = null;
                try {
                    File dir = new File(getCacheDir(), "hap");
                    if (!dir.exists()) dir.mkdirs();
                    String fname = fileNameOf(uri);
                    if (fname.length() == 0) fname = "upload_" + System.currentTimeMillis() + ".app";
                    src = new File(dir, fname);
                    copyTo(uri, src);
                    if (src.length() < 1000) throw new Exception("文件内容异常（" + src.length() + " 字节）");
                } catch (final Exception e) {
                    h.post(new Runnable() {
                        @Override
                        public void run() {
                            pd.dismiss();
                            tip.setText("读取Kur包失败：" + e.getMessage());
                        }
                    });
                    return;
                }
                final File f = src;
                // 读包名：既用来派生 appKey，也用于决定签名后的 bundleName。
                // ★ appKey 绝不能再用Dosya boyutu（"u" + f.length()）——
                //   两个不同软件只要字节数相同就会共用同一个 key，
                //   结果 bundle 被写串、装上去互相覆盖。改用包内 bundleName 派生。
                String rawBundle = Dl.rawBundleOf(f);
                String appKey = rawBundle.length() > 0 ? "u_" + rawBundle : "u" + f.length();
                String appName = rawBundle.length() > 0
                        ? rawBundle.substring(rawBundle.lastIndexOf('.') + 1)
                        : "app";
                final String fkey = appKey;
                final String fname2 = appName;
                h.post(new Runnable() {
                    @Override
                    public void run() {
                        pd.dismiss();
                        Dl.signAndInstallFile(AppManagerActivity.this, f, fkey, fname2, f.getName());
                    }
                });
            }
        }).start();
    }

    private String fileNameOf(Uri uri) {
        try {
            android.database.Cursor c = getContentResolver().query(uri, null, null, null, null);
            if (c != null) {
                try {
                    if (c.moveToFirst()) {
                        int i = c.getColumnIndex("_display_name");
                        if (i >= 0) {
                            String n = c.getString(i);
                            if (n != null && n.length() > 0) return n;
                        }
                    }
                } finally {
                    c.close();
                }
            }
        } catch (Throwable ignore) {
        }
        String p = uri.getLastPathSegment();
        return p == null ? "" : p;
    }

    private void copyTo(Uri uri, File dst) throws Exception {
        java.io.InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("无法读取所选文件");
        java.io.FileOutputStream fo = new java.io.FileOutputStream(dst);
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
        fo.close();
        in.close();
    }


    private void actions(final Object item) {
        final String[] items = type == 2
                ? new String[]{"Geçerli kadran yap", "Kadran silme", "İptal"}
                : new String[]{"Uygulamayı aç", "Uygulamayı kaldır", "İptal"};
        new AlertDialog.Builder(this)
                .setTitle(Bridge.titleOf(item))
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            tip.setText(Bridge.activateItem(addr, item) ? "Geçerli kadran komutu gönderildi." : "Geçerli kadran ayarlanamadı: " + Bridge.error());
                        } else if (which == 1) {
                            new AlertDialog.Builder(AppManagerActivity.this)
                                    .setTitle("Kadran silmeyi onayla")
                                    .setMessage(Bridge.titleOf(item))
                                    .setPositiveButton("Kadranı sil", new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface dd, int w) {
                                            tip.setText(Bridge.deleteItem(addr, item) ? "Silme komutu gönderildi; saat bekleniyor…" : "Silme başarısız: " + Bridge.error());
                                            h.postDelayed(new Runnable() {
                                                @Override
                                                public void run() {
                                                    load();
                                                }
                                            }, 2500);
                                        }
                                    })
                                    .setNegativeButton("İptal", null).show();
                        }
                    }
                }).show();
    }

    private void load() {
        tip.setText("Okunuyor…");
        Bridge.init(this);
        new Thread(new Runnable() {
            @Override
            public void run() {
                Bridge.requestApps(addr);
                try {
                    Thread.sleep(2000);
                } catch (Exception ignore) {
                }
                final List<com.watch.assistant.bridge.WatchInstalledItem> got = Bridge.items(addr, type);
                h.post(new Runnable() {
                    @Override
                    public void run() {
                        data.clear();
                        data.addAll(got);
                        adapter.notifyDataSetChanged();
                        tip.setText(got.isEmpty()
                                ? (type == 2 ? "Yüklü kadran yok; kurmak için sağ üstten YÜKLE seçeneğini kullanın." : "Yüklü uygulama yok，点右上Kur可导入。")
                                : "Toplam " + got.size() + (type == 2 ? " kadran (dokunarak yönetin)" : " 个应用（点击可管理）"));
                    }
                });
            }
        }).start();
    }
}