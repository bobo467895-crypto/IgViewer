package com.igviewer;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

  static final int DEV = 0, APP = 1, CONV = 2, MSG = 3;
  static final int PINK = 0xFFDD2A7B;

  int level = DEV;
  final List<String> segs = new ArrayList<>();
  final List<String> names = new ArrayList<>();
  final Handler h = new Handler(Looper.getMainLooper());
  LinearLayout box;
  ScrollView sv;
  int gen = 0;

  final Runnable poll = new Runnable() {
    @Override public void run() { load(); h.postDelayed(this, 8000); }
  };

  int dp(int v){ return (int)(v * getResources().getDisplayMetrics().density + 0.5f); }

  TextView tv(String s, int sp, int col, boolean bold){
    TextView t = new TextView(this);
    t.setText(s); t.setTextSize(sp); t.setTextColor(col);
    if (bold) t.setTypeface(null, Typeface.BOLD);
    return t;
  }

  @Override protected void onCreate(Bundle b){
    super.onCreate(b);
    sv = new ScrollView(this);
    sv.setBackgroundColor(0xFFFFF5F9);
    box = new LinearLayout(this);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setPadding(dp(16), dp(16), dp(16), dp(24));
    sv.addView(box);
    setContentView(sv);
    load();
  }

  @Override protected void onResume(){ super.onResume(); h.postDelayed(poll, 8000); }

  @Override protected void onPause(){ super.onPause(); h.removeCallbacks(poll); }

  @Override public void onBackPressed(){
    if (level > DEV) { up(); return; }
    super.onBackPressed();
  }

  void down(String seg, String name){
    segs.add(seg); names.add(name); level++;
    load();
  }

  void up(){
    if (level > DEV) {
      level--;
      if (!segs.isEmpty()) segs.remove(segs.size() - 1);
      if (!names.isEmpty()) names.remove(names.size() - 1);
      load();
    }
  }

  String nodeUrl(){
    StringBuilder b = new StringBuilder(Crypto.CLOUD);
    switch (level) {
      case DEV:  b.append("/devices"); break;
      case APP:  b.append("/devices/").append(segs.get(0)).append("/apps"); break;
      case CONV: b.append("/devices/").append(segs.get(0))
                  .append("/apps/").append(segs.get(1)).append("/convs"); break;
      default:   b.append("/devices/").append(segs.get(0))
                  .append("/apps/").append(segs.get(1))
                  .append("/convs/").append(segs.get(2)).append("/messages"); break;
    }
    return b.append(".json").toString();
  }

  static String get(String u) throws Exception {
    HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
    c.setConnectTimeout(15000);
    c.setReadTimeout(20000);
    c.setRequestProperty("Accept", "application/json");
    int code = c.getResponseCode();
    InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
    StringBuilder sb = new StringBuilder();
    if (in != null) {
      BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
      String s;
      while ((s = r.readLine()) != null) sb.append(s);
      r.close();
    }
    c.disconnect();
    if (code >= 400) throw new Exception("HTTP " + code);
    return sb.toString();
  }

  void load(){
    final int g = ++gen;
    draw(null, true);
    new Thread(() -> {
      String raw = null, err = null;
      try { raw = get(nodeUrl()); } catch (Exception e) { err = e.getMessage(); }
      final String r = raw, e2 = err;
      h.post(() -> {
        if (g != gen) return;
        if (e2 != null) draw(null, false);
        else draw(r, false);
      });
    }).start();
  }

  void draw(String raw, boolean loading){
    box.removeAllViews();

    if (level > DEV) {
      TextView back = tv("← رجوع", 15, PINK, true);
      back.setPadding(0, dp(4), 0, dp(12));
      back.setOnClickListener(v -> up());
      box.addView(back);
    }

    box.addView(tv("IgViewer", 22, PINK, true));
    TextView crumb = tv(names.isEmpty() ? "كل الأجهزة" : TextUtils.join(" ▸ ", names),
        13, 0xFF555555, false);
    crumb.setPadding(0, dp(4), 0, dp(12));
    box.addView(crumb);

    LinearLayout bar = new LinearLayout(this);
    bar.setGravity(Gravity.CENTER_VERTICAL);
    bar.setPadding(0, 0, 0, dp(12));
    TextView rf = tv("تحديث", 14, PINK, true);
    rf.setPadding(dp(12), dp(8), dp(12), dp(8));
    rf.setOnClickListener(v -> load());
    bar.addView(rf);
    if (level == MSG) {
      TextView cp = tv("نسخ المحادثة", 14, PINK, true);
      cp.setPadding(dp(12), dp(8), dp(12), dp(8));
      cp.setOnClickListener(v -> copyVisible());
      bar.addView(cp);
    }
    box.addView(bar);

    if (loading) { box.addView(tv("جارٍ التحميل…", 14, 0xFF888888, false)); return; }

    if (raw == null) { box.addView(tv("تعذّر الاتصال بـ Firebase", 14, 0xFFB00020, false)); return; }
    String t = raw.trim();
    if (t.isEmpty() || t.equals("null")) {
      box.addView(tv("لا توجد عناصر في هذا المستوى", 14, 0xFF888888, false));
      return;
    }

    try {
      JSONObject o = new JSONObject(t);
      if (level == MSG) messages(o);
      else children(o);
    } catch (Exception e) {
      box.addView(tv("خطأ في القراءة: " + e, 13, 0xFFB00020, false));
    }
  }

  void children(JSONObject o){
    List<String> keys = new ArrayList<>();
    Iterator<String> it = o.keys();
    while (it.hasNext()) keys.add(it.next());
    Collections.sort(keys);

    if (keys.isEmpty()) {
      box.addView(tv("لا توجد عناصر", 14, 0xFF888888, false));
      return;
    }

    for (String k : keys) {
      boolean legacy = !Crypto.canDec(k);
      String name = Crypto.decOr(k, k);

      LinearLayout r = new LinearLayout(this);
      r.setGravity(Gravity.CENTER_VERTICAL);
      r.setPadding(dp(12), dp(12), dp(12), dp(12));
      GradientDrawable bg = new GradientDrawable();
      bg.setColor(Color.WHITE);
      bg.setCornerRadius(dp(14));
      r.setBackground(bg);

      String icon = level == DEV ? "▣" : level == APP ? "❖" : "✉";
      r.addView(tv(icon, 18, PINK, false));

      LinearLayout c = new LinearLayout(this);
      c.setOrientation(LinearLayout.VERTICAL);
      TextView n = tv(name, 15, 0xFF111111, true);
      n.setSingleLine(true);
      n.setEllipsize(TextUtils.TruncateAt.MIDDLE);
      c.addView(n);
      if (legacy) c.addView(tv("عقد قديم غير مشفّر", 11, 0xFFAA6600, false));
      LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, -2, 1);
      cl.setMargins(dp(10), 0, dp(8), 0);
      r.addView(c, cl);

      r.addView(tv("›", 18, 0xFF999999, false));
      r.setOnClickListener(v -> down(k, name));

      LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
      rl.setMargins(0, 0, 0, dp(8));
      box.addView(r, rl);
    }
  }

  void messages(JSONObject o){
    List<JSONObject> list = new ArrayList<>();
    Iterator<String> it = o.keys();
    while (it.hasNext()) {
      JSONObject m = o.optJSONObject(it.next());
      if (m != null) list.add(m);
    }
    Collections.sort(list, new Comparator<JSONObject>() {
      @Override public int compare(JSONObject a, JSONObject b) {
        return Long.compare(a.optLong("ts", 0), b.optLong("ts", 0));
      }
    });

    if (list.isEmpty()) {
      box.addView(tv("لا توجد رسائل", 14, 0xFF888888, false));
      return;
    }

    for (JSONObject m : list) {
      boolean mine = m.optInt("m", 0) == 1;
      String rawD = m.optString("d", "");
      String txt = Crypto.decOr(rawD, "[غير مشفّر] " + rawD);

      LinearLayout row = new LinearLayout(this);
      row.setOrientation(LinearLayout.VERTICAL);

      TextView b = tv(txt, 15, mine ? Color.WHITE : 0xFF222222, false);
      b.setPadding(dp(12), dp(8), dp(12), dp(8));
      GradientDrawable g = mine
          ? new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{PINK, 0xFF8134AF})
          : new GradientDrawable();
      if (!mine) g.setColor(0xFFF1F1F1);
      g.setCornerRadius(dp(18));
      b.setBackground(g);
      final String cp = txt;
      b.setOnLongClickListener(v -> { copy(cp); return true; });
      row.addView(b);

      TextView ts = tv(time(m.optLong("ts", 0)), 10, 0xFF999999, false);
      ts.setGravity(mine ? Gravity.END : Gravity.START);
      row.addView(ts);

      LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
      rl.setMargins(0, dp(4), 0, dp(4));
      box.addView(row, rl);
    }
  }

  String time(long t){
    if (t <= 0) return "";
    return new SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(new Date(t));
  }

  void copy(String s){
    try {
      ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
      cm.setPrimaryClip(ClipData.newPlainText("msg", s));
      Toast.makeText(this, "نُسخ", Toast.LENGTH_SHORT).show();
    } catch (Exception e) {}
  }

  void copyVisible(){
    StringBuilder sb = new StringBuilder();
    sb.append(TextUtils.join(" ▸ ", names)).append('\n');
    for (int i = 0; i < box.getChildCount(); i++) {
      View v = box.getChildAt(i);
      if (v instanceof LinearLayout) {
        View f = ((LinearLayout) v).getChildAt(0);
        if (f instanceof TextView) sb.append(((TextView) f).getText()).append('\n');
      }
    }
    copy(sb.toString());
  }
}
