package com.example.igviewer;

import android.os.Bundle;
import android.util.Base64;
import android.widget.Button;
import android.widget.TextView;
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
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

public class MainActivity extends AppCompatActivity {

    private static final String DB_URL = "https://name-76555-default-rtdb.firebaseio.com/igbubble/messages.json";
    private static final String PASS = "IgB-Venice-7fK2mQ9xLp4Rt8Zw-26";
    private static final byte[] SALT = "igbubble|v1|salt".getBytes(StandardCharsets.UTF_8);
    private static final int ITERATIONS = 120000;
    private static final int KEY_LEN = 256;
    private static final int IV_LEN = 12;
    private static final int TAG_BITS = 128;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private TextView tvOutput;
    private Button btnRefresh;

    private static class CleanMessage {
        long sortTime;
        String conv;
        String senderLabel;
        String timeStr;
        String text;

        CleanMessage(long sortTime, String conv, String senderLabel, String timeStr, String text) {
            this.sortTime = sortTime;
            this.conv = conv;
            this.senderLabel = senderLabel;
            this.timeStr = timeStr;
            this.text = text;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tvOutput = findViewById(R.id.tvOutput);
        btnRefresh = findViewById(R.id.btnRefresh);

        btnRefresh.setOnClickListener(v -> fetchAndDecrypt());
        fetchAndDecrypt();
    }

    private SecretKey deriveKey() throws Exception {
        SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        KeySpec spec = new PBEKeySpec(PASS.toCharArray(), SALT, ITERATIONS, KEY_LEN);
        byte[] rawKey = factory.generateSecret(spec).getEncoded();
        return new SecretKeySpec(rawKey, "AES");
    }

    private String decryptField(SecretKey key, String b64Data) throws Exception {
        byte[] raw = Base64.decode(b64Data, Base64.DEFAULT);
        if (raw.length <= IV_LEN + 16) {
            throw new Exception("Invalid payload length");
        }
        byte[] iv = new byte[IV_LEN];
        byte[] ct = new byte[raw.length - IV_LEN];
        System.arraycopy(raw, 0, iv, 0, IV_LEN);
        System.arraycopy(raw, IV_LEN, ct, 0, ct.length);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        GCMParameterSpec spec = new GCMParameterSpec(TAG_BITS, iv);
        cipher.init(Cipher.DECRYPT_MODE, key, spec);
        byte[] plain = cipher.doFinal(ct);
        return new String(plain, StandardCharsets.UTF_8);
    }

    private String formatTime(long millis) {
        if (millis <= 0L) return "";
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        return sdf.format(new Date(millis));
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

    private void fetchAndDecrypt() {
        btnRefresh.setEnabled(false);
        tvOutput.setText("جاري التحديث...");

        executor.execute(() -> {
            try {
                SecretKey key = deriveKey();
                String rawJson = httpGet(DB_URL);
                JSONObject root = new JSONObject(rawJson);
                List<CleanMessage> list = new ArrayList<>();

                Iterator<String> keys = root.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    JSONObject obj = root.optJSONObject(k);
                    if (obj == null || !obj.has("d")) continue;

                    long ts = obj.optLong("ts", 0L);
                    String dVal = obj.optString("d", "").trim();
                    if (dVal.isEmpty()) continue;

                    try {
                        String decrypted = decryptField(key, dVal).trim();
                        if (decrypted.startsWith("{")) {
                            JSONObject msgObj = new JSONObject(decrypted);
                            String conv = msgObj.optString("conv", "محادثة");
                            String text = msgObj.optString("text", "").trim();
                            boolean mine = msgObj.optBoolean("mine", false);
                            long t = msgObj.optLong("t", ts);
                            if (!text.isEmpty()) {
                                String sender = mine ? "أنت" : conv;
                                list.add(new CleanMessage(t > 0 ? t : ts, conv, sender, formatTime(t > 0 ? t : ts), text));
                            }
                        } else if (!decrypted.isEmpty()) {
                            list.add(new CleanMessage(ts, "رسالة", "ملاحظة", formatTime(ts), decrypted));
                        }
                    } catch (Exception ignored) {
                        // تجاهل السلاسل المشفرة غير المتوافقة أو النصوص المشفرة الخام
                    }
                }

                list.sort(Comparator.comparingLong((CleanMessage m) -> m.sortTime).reversed());

                StringBuilder out = new StringBuilder();
                out.append("عدد الرسائل: ").append(list.size()).append("\n\n");
                for (CleanMessage m : list) {
                    out.append("▪ ").append(m.conv);
                    if (!m.senderLabel.equals(m.conv)) {
                        out.append(" — ").append(m.senderLabel);
                    }
                    if (!m.timeStr.isEmpty()) {
                        out.append("  (").append(m.timeStr).append(")");
                    }
                    out.append("\n");
                    out.append(m.text).append("\n");
                    out.append("────────────────────────\n");
                }

                String finalText = out.toString();
                runOnUiThread(() -> {
                    tvOutput.setText(finalText);
                    btnRefresh.setEnabled(true);
                });
            } catch (Exception e) {
                String err = "تعذر جلب البيانات: " + e.getMessage();
                runOnUiThread(() -> {
                    tvOutput.setText(err);
                    btnRefresh.setEnabled(true);
                });
            }
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }
}
