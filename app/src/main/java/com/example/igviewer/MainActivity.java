package com.example.igviewer;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.spec.KeySpec;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

public class MainActivity extends AppCompatActivity {

    private static final String BASE_URL = "https://name-76555-default-rtdb.firebaseio.com/igbubble.json";
    private static final String PASS = "IgB-Venice-7fK2mQ9xLp4Rt8Zw-26";
    private static final byte[] SALT = "igbubble|v1|salt".getBytes(StandardCharsets.UTF_8);
    private static final int ITERATIONS = 120000;
    private static final int KEY_LEN = 256;
    private static final int IV_LEN = 12;
    private static final int TAG_BITS = 128;

    private enum Level { DEVICES, APPS, CONVS, MESSAGES }

    private static class MsgItem {
        final String device;
        final String app;
        final String conv;
        final String text;
        final boolean mine;
        final long ts;

        MsgItem(String device, String app, String conv, String text, boolean mine, long ts) {
            this.device = device;
            this.app = app;
            this.conv = conv;
            this.text = text;
            this.mine = mine;
            this.ts = ts;
        }
    }

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final List<MsgItem> allMessages = new ArrayList<>();

    private Level level = Level.DEVICES;
    private String selectedDevice = null;
    private String selectedApp = null;
    private String selectedConv = null;
    private String searchQuery = "";

    private TextView tvBack, tvTitle, tvPath, tvStats;
    private Button btnRefresh;
    private EditText etSearch;
    private ScrollView scrollView;
    private LinearLayout container;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tvBack = findViewById(R.id.tvBack);
        tvTitle = findViewById(R.id.tvTitle);
        tvPath = findViewById(R.id.tvPath);
        tvStats = findViewById(R.id.tvStats);
        btnRefresh = findViewById(R.id.btnRefresh);
        etSearch = findViewById(R.id.etSearch);
        scrollView = findViewById(R.id.scrollView);
        container = findViewById(R.id.container);

        tvBack.setOnClickListener(v -> stepBack());
        btnRefresh.setOnClickListener(v -> fetchData());

        etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchQuery = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                render();
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        fetchData();
    }

    @Override
    public void onBackPressed() {
        if (level != Level.DEVICES) {
            stepBack();
        } else {
            super.onBackPressed();
        }
    }

    private void stepBack() {
        if (level == Level.MESSAGES) {
            selectedConv = null;
            level = Level.CONVS;
        } else if (level == Level.CONVS) {
            selectedApp = null;
            level = Level.APPS;
        } else if (level == Level.APPS) {
            selectedDevice = null;
            level = Level.DEVICES;
        }
        render();
    }

    private SecretKey deriveKey() throws Exception {
        SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        KeySpec spec = new PBEKeySpec(PASS.toCharArray(), SALT, ITERATIONS, KEY_LEN);
        return new SecretKeySpec(factory.generateSecret(spec).getEncoded(), "AES");
    }

    private String decryptField(SecretKey key, String b64Data) throws Exception {
        if (b64Data == null || b64Data.isEmpty() || b64Data.startsWith("U2FsdGVk")) {
            throw new Exception("Unsupported cipher");
        }
        byte[] raw = Base64.decode(b64Data, Base64.DEFAULT);
        if (raw.length <= IV_LEN + 16) {
            throw new Exception("Short payload");
        }
        byte[] iv = new byte[IV_LEN];
        byte[] ct = new byte[raw.length - IV_LEN];
        System.arraycopy(raw, 0, iv, 0, IV_LEN);
        System.arraycopy(raw, IV_LEN, ct, 0, ct.length);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
        return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
    }

    private String httpGet(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        int code = conn.getResponseCode();
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(
                        code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream(),
                        StandardCharsets.UTF_8
                )
        );
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            sb.append(line);
        }
        reader.close();
        conn.disconnect();
        if (code < 200 || code >= 300) {
            throw new Exception("HTTP " + code);
        }
        return sb.toString();
    }

    private void fetchData() {
        btnRefresh.setEnabled(false);
        tvStats.setText("جاري جلب وفك تشفير الشجرة...");

        executor.execute(() -> {
            try {
                SecretKey key = deriveKey();
                String raw = httpGet(BASE_URL);
                JSONObject root = new JSONObject(raw);
                List<MsgItem> parsed = new ArrayList<>();

                // 1) شجرة الأجهزة -> التطبيقات -> المحادثات -> الرسائل
                JSONObject devicesObj = root.optJSONObject("devices");
                if (devicesObj != null) {
                    Iterator<String> devKeys = devicesObj.keys();
                    while (devKeys.hasNext()) {
                        String devNode = devKeys.next();
                        JSONObject devObj = devicesObj.optJSONObject(devNode);
                        if (devObj == null) continue;
                        String devLabel = devNode.replace('_', ' ');

                        JSONObject appsObj = devObj.optJSONObject("apps");
                        if (appsObj == null) continue;
                        Iterator<String> appKeys = appsObj.keys();
                        while (appKeys.hasNext()) {
                            String appNode = appKeys.next();
                            JSONObject appObj = appsObj.optJSONObject(appNode);
                            if (appObj == null) continue;

                            JSONObject convsObj = appObj.optJSONObject("convs");
                            if (convsObj == null) continue;
                            Iterator<String> convKeys = convsObj.keys();
                            while (convKeys.hasNext()) {
                                String convNode = convKeys.next();
                                JSONObject convObj = convsObj.optJSONObject(convNode);
                                if (convObj == null) continue;

                                JSONObject msgsObj = convObj.optJSONObject("messages");
                                if (msgsObj == null) continue;
                                Iterator<String> msgKeys = msgsObj.keys();
                                while (msgKeys.hasNext()) {
                                    String mKey = msgKeys.next();
                                    JSONObject mObj = msgsObj.optJSONObject(mKey);
                                    if (mObj == null) continue;
                                    MsgItem item = decodeEntry(key, mObj, devLabel, appNode, convNode);
                                    if (item != null) parsed.add(item);
                                }
                            }
                        }
                    }
                }

                // 2) دعم المسار المباشر القديم إذا احتوى على رسائل صالحة
                JSONObject legacyMsgs = root.optJSONObject("messages");
                if (legacyMsgs != null) {
                    Iterator<String> mKeys = legacyMsgs.keys();
                    while (mKeys.hasNext()) {
                        String mKey = mKeys.next();
                        JSONObject mObj = legacyMsgs.optJSONObject(mKey);
                        if (mObj == null) continue;
                        MsgItem item = decodeEntry(key, mObj, "جهاز سابق", "Instagram", "محادثة");
                        if (item != null) parsed.add(item);
                    }
                }

                parsed.sort(Comparator.comparingLong((MsgItem m) -> m.ts).reversed());

                runOnUiThread(() -> {
                    allMessages.clear();
                    allMessages.addAll(parsed);
                    btnRefresh.setEnabled(true);
                    render();
                });
            } catch (Exception e) {
                String err = "تعذر الاتصال أو القراءة: " + e.getMessage();
                runOnUiThread(() -> {
                    tvStats.setText(err);
                    btnRefresh.setEnabled(true);
                });
            }
        });
    }

    private MsgItem decodeEntry(SecretKey key, JSONObject entry, String fallbackDev, String fallbackApp, String fallbackConv) {
        String dCipher = entry.optString("d", "").trim();
        if (dCipher.isEmpty()) return null;

        String plainText;
        try {
            plainText = decryptField(key, dCipher).trim();
        } catch (Exception e) {
            return null;
        }
        if (plainText.isEmpty()) return null;

        String dev = fallbackDev;
        String app = fallbackApp;
        String conv = fallbackConv;
        boolean mine = entry.optInt("m", 0) == 1;
        long ts = entry.optLong("ts", 0L);

        String eCipher = entry.optString("e", "").trim();
        if (!eCipher.isEmpty()) {
            try {
                String metaRaw = decryptField(key, eCipher);
                JSONObject meta = new JSONObject(metaRaw);
                String mDev = meta.optString("dev", "").trim();
                String mApp = meta.optString("app", "").trim();
                String mConv = meta.optString("conv", "").trim();
                if (!mDev.isEmpty()) dev = mDev;
                if (!mApp.isEmpty()) app = mApp;
                if (!mConv.isEmpty()) conv = mConv.isEmpty() ? "إشعار عام" : mConv;
                mine = meta.optBoolean("mine", mine);
                long mTs = meta.optLong("t", ts);
                if (mTs > 0) ts = mTs;
            } catch (Exception ignored) {}
        }

        if (conv.trim().isEmpty()) conv = "عام";
        return new MsgItem(dev, app, conv, plainText, mine, ts);
    }

    private boolean matchesSearch(MsgItem m) {
        if (searchQuery.isEmpty()) return true;
        return m.text.toLowerCase(Locale.ROOT).contains(searchQuery)
                || m.conv.toLowerCase(Locale.ROOT).contains(searchQuery)
                || m.app.toLowerCase(Locale.ROOT).contains(searchQuery)
                || m.device.toLowerCase(Locale.ROOT).contains(searchQuery);
    }

    private void render() {
        container.removeAllViews();
        tvBack.setVisibility(level == Level.DEVICES ? View.GONE : View.VISIBLE);

        if (level == Level.DEVICES) {
            tvTitle.setText("IG Vault");
            tvPath.setText("التسلسل: الأجهزة");
            renderDevices();
        } else if (level == Level.APPS) {
            tvTitle.setText(selectedDevice);
            tvPath.setText("الأجهزة ▸ " + selectedDevice + " ▸ التطبيقات");
            renderApps();
        } else if (level == Level.CONVS) {
            tvTitle.setText(selectedApp);
            tvPath.setText(selectedDevice + " ▸ " + selectedApp + " ▸ المحادثات");
            renderConvs();
        } else {
            tvTitle.setText(selectedConv);
            tvPath.setText(selectedDevice + " ▸ " + selectedApp + " ▸ " + selectedConv);
            renderMessages();
        }
    }

    private void renderDevices() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        int totalVisible = 0;
        for (MsgItem m : allMessages) {
            if (!matchesSearch(m)) continue;
            totalVisible++;
            counts.put(m.device, counts.getOrDefault(m.device, 0) + 1);
        }
        tvStats.setText("الأجهزة: " + counts.size() + "  •  إجمالي الرسائل المفكوكة: " + totalVisible);

        if (counts.isEmpty()) {
            addEmptyCard("لا توجد رسائل مفكوكة مطابقة حالياً");
            return;
        }
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            String dev = entry.getKey();
            int cnt = entry.getValue();
            addNavCard("📱", dev, cnt + " رسالة مشفّرة مفكوكة", () -> {
                selectedDevice = dev;
                level = Level.APPS;
                render();
            });
        }
    }

    private void renderApps() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        int totalVisible = 0;
        for (MsgItem m : allMessages) {
            if (!m.device.equals(selectedDevice) || !matchesSearch(m)) continue;
            totalVisible++;
            counts.put(m.app, counts.getOrDefault(m.app, 0) + 1);
        }
        tvStats.setText("التطبيقات: " + counts.size() + "  •  الرسائل في الجهاز: " + totalVisible);

        if (counts.isEmpty()) {
            addEmptyCard("لا توجد تطبيقات مسجلة لهذا الجهاز");
            return;
        }
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            String app = entry.getKey();
            int cnt = entry.getValue();
            addNavCard("📦", app, cnt + " رسالة", () -> {
                selectedApp = app;
                level = Level.CONVS;
                render();
            });
        }
    }

    private void renderConvs() {
        Map<String, List<MsgItem>> grouped = new LinkedHashMap<>();
        int totalVisible = 0;
        for (MsgItem m : allMessages) {
            if (!m.device.equals(selectedDevice) || !m.app.equals(selectedApp) || !matchesSearch(m)) continue;
            totalVisible++;
            grouped.computeIfAbsent(m.conv, k -> new ArrayList<>()).add(m);
        }
        tvStats.setText("المحادثات: " + grouped.size() + "  •  الرسائل: " + totalVisible);

        if (grouped.isEmpty()) {
            addEmptyCard("لا توجد محادثات ضمن هذا التطبيق");
            return;
        }
        for (Map.Entry<String, List<MsgItem>> entry : grouped.entrySet()) {
            String conv = entry.getKey();
            List<MsgItem> msgs = entry.getValue();
            MsgItem latest = msgs.get(0);
            String preview = (latest.mine ? "أنت: " : "") + latest.text;
            if (preview.length() > 65) preview = preview.substring(0, 65) + "...";
            String sub = msgs.size() + " رسالة  •  " + preview;
            addNavCard("💬", conv, sub, () -> {
                selectedConv = conv;
                level = Level.MESSAGES;
                render();
            });
        }
    }

    private void renderMessages() {
        List<MsgItem> msgs = new ArrayList<>();
        for (MsgItem m : allMessages) {
            if (m.device.equals(selectedDevice)
                    && m.app.equals(selectedApp)
                    && m.conv.equals(selectedConv)
                    && matchesSearch(m)) {
                msgs.add(m);
            }
        }
        tvStats.setText("عدد الرسائل في المحادثة: " + msgs.size() + "  (اضغط مطولاً للنسخ)");

        if (msgs.isEmpty()) {
            addEmptyCard("لا توجد رسائل في هذه المحادثة");
            return;
        }

        // عرض تصاعدي داخل المحادثة لسهولة القراءة الطبيعية
        List<MsgItem> chronological = new ArrayList<>(msgs);
        chronological.sort(Comparator.comparingLong((MsgItem m) -> m.ts));

        for (MsgItem m : chronological) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            );
            rlp.topMargin = dp(6);
            rlp.bottomMargin = dp(6);
            rlp.gravity = m.mine ? Gravity.END : Gravity.START;
            row.setLayoutParams(rlp);

            LinearLayout bubble = new LinearLayout(this);
            bubble.setOrientation(LinearLayout.VERTICAL);
            bubble.setBackgroundResource(m.mine ? R.drawable.bg_msg_mine : R.drawable.bg_msg_other);
            bubble.setPadding(dp(14), dp(10), dp(14), dp(10));
            bubble.setElevation(2f);

            TextView senderTv = new TextView(this);
            senderTv.setText(m.mine ? "أنت" : m.conv);
            senderTv.setTextSize(11f);
            senderTv.setTypeface(null, Typeface.BOLD);
            senderTv.setTextColor(m.mine ? Color.parseColor("#FFE4F1") : Color.parseColor("#DD2A7B"));
            bubble.addView(senderTv);

            TextView bodyTv = new TextView(this);
            bodyTv.setText(m.text);
            bodyTv.setTextSize(15f);
            bodyTv.setTextColor(m.mine ? Color.WHITE : Color.parseColor("#1A1A1A"));
            bodyTv.setPadding(0, dp(3), 0, dp(4));
            bubble.addView(bodyTv);

            TextView timeTv = new TextView(this);
            timeTv.setText(formatTs(m.ts));
            timeTv.setTextSize(10f);
            timeTv.setTextColor(m.mine ? Color.parseColor("#F5D0E6") : Color.parseColor("#8C7B85"));
            timeTv.setGravity(Gravity.END);
            bubble.addView(timeTv);

            bubble.setOnLongClickListener(v -> {
                copyToClipboard(m.text);
                return true;
            });

            row.addView(bubble);
            container.addView(row);
        }

        scrollView.post(() -> scrollView.fullScroll(View.FOCUS_DOWN));
    }

    private void addNavCard(String badge, String title, String subtitle, Runnable onClick) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card);
        card.setPadding(dp(14), dp(13), dp(14), dp(13));
        card.setElevation(2f);

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        clp.bottomMargin = dp(10);
        card.setLayoutParams(clp);

        FrameLayout badgeBox = new FrameLayout(this);
        int bSize = dp(44);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(Color.parseColor("#FCE4EF"));
        badgeBox.setBackground(circle);
        badgeBox.setLayoutParams(new LinearLayout.LayoutParams(bSize, bSize));

        TextView iconTv = new TextView(this);
        iconTv.setText(badge);
        iconTv.setTextSize(18f);
        iconTv.setGravity(Gravity.CENTER);
        badgeBox.addView(iconTv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        ));

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMarginStart(dp(12));
        tlp.setMarginEnd(dp(8));
        textCol.setLayoutParams(tlp);

        TextView titleTv = new TextView(this);
        titleTv.setText(title);
        titleTv.setTextSize(16f);
        titleTv.setTypeface(null, Typeface.BOLD);
        titleTv.setTextColor(Color.parseColor("#181818"));
        textCol.addView(titleTv);

        TextView subTv = new TextView(this);
        subTv.setText(subtitle);
        subTv.setTextSize(12.5f);
        subTv.setTextColor(Color.parseColor("#6F5C66"));
        subTv.setPadding(0, dp(2), 0, 0);
        textCol.addView(subTv);

        TextView arrowTv = new TextView(this);
        arrowTv.setText("›");
        arrowTv.setTextSize(22f);
        arrowTv.setTextColor(Color.parseColor("#DD2A7B"));

        card.addView(badgeBox);
        card.addView(textCol);
        card.addView(arrowTv);
        card.setOnClickListener(v -> onClick.run());

        container.addView(card);
    }

    private void addEmptyCard(String message) {
        TextView tv = new TextView(this);
        tv.setText(message);
        tv.setTextSize(14f);
        tv.setTextColor(Color.parseColor("#7A6771"));
        tv.setGravity(Gravity.CENTER);
        tv.setBackgroundResource(R.drawable.bg_card);
        tv.setPadding(dp(18), dp(24), dp(18), dp(24));
        container.addView(tv);
    }

    private String formatTs(long millis) {
        if (millis <= 0L) return "";
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        return sdf.format(new Date(millis));
    }

    private void copyToClipboard(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("message", text));
            Toast.makeText(this, "تم نسخ الرسالة", Toast.LENGTH_SHORT).show();
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }
}
