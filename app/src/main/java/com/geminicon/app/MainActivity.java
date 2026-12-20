package com.geminicon.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.Locale;

public class MainActivity extends Activity {
    private WebView webView;
    private GeminiConBrain brain;
    private CodeMemoryModule codeBank;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().setStatusBarColor(Color.parseColor("#1E293B"));
        getWindow().setNavigationBarColor(Color.parseColor("#1E293B"));

        // Khởi tạo bộ não Offline và kho code
        brain = new GeminiConBrain(this);
        codeBank = new CodeMemoryModule(this);

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#0F172A"));

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowFileAccessFromFileURLs(true);
        settings.setAllowUniversalAccessFromFileURLs(true);

        // Cầu nối để file index.html gọi sang GeminiConBrain & CodeMemoryModule
        webView.addJavascriptInterface(new BrainBridge(), "NativeBrain");

        webView.setWebViewClient(new WebViewClient());
        setContentView(webView);
        webView.loadUrl("file:///android_asset/index.html");
    }

    private class BrainBridge {

        @JavascriptInterface
        public String handleLocalOrCommand(String userMsg) {
            JSONObject obj = new JSONObject();
            try {
                String msg = (userMsg == null) ? "" : userMsg;
                String lower = msg.trim().toLowerCase(Locale.ROOT);

                synchronized (MainActivity.this) {
                    // 1. Lệnh kho code (/daycode, /khocode, /xoacode)
                    String codeCmdReply = codeBank.handleCommandIfMatched(msg);
                    if (codeCmdReply != null) {
                        obj.put("handled", true);
                        obj.put("preferOnlineApi", false);
                        obj.put("reply", codeCmdReply);
                        return obj.toString();
                    }

                    // 2. Xử lý nội bộ của GeminiConBrain (/day, /nho, /quen, /thongke, Toán, Trí nhớ, Ngày giờ)
                    GeminiConBrain.BrainResult local = brain.processLocalPriority(msg);
                    String reply = (local.reply != null) ? local.reply : "";
                    if (local.handled && (lower.equals("/thongke") || lower.equals("/stats"))) {
                        reply += "\n• Kho code đã lưu (/khocode): " + codeBank.getTotalSnippetCount() + " đoạn";
                    }

                    obj.put("handled", local.handled);
                    obj.put("preferOnlineApi", local.preferOnlineApi);
                    obj.put("reply", reply);
                }
            } catch (Exception e) {
                try {
                    obj.put("handled", false);
                    obj.put("preferOnlineApi", true);
                    obj.put("reply", "");
                } catch (Exception ignored) {
                }
            }
            return obj.toString();
        }

        @JavascriptInterface
        public String answerOffline(String userMsg) {
            synchronized (MainActivity.this) {
                String msg = (userMsg == null) ? "" : userMsg;
                String offlineCode = codeBank.answerCodeOffline(msg);
                if (offlineCode != null) {
                    return offlineCode;
                }
                return brain.answerOfflineFallback(msg);
            }
        }

        @JavascriptInterface
        public String buildPromptWithMemory(String userMsg) {
            synchronized (MainActivity.this) {
                return brain.buildPromptWithMemory(userMsg == null ? "" : userMsg);
            }
        }

        @JavascriptInterface
        public boolean learnFromApi(String userMsg, String apiReply) {
            synchronized (MainActivity.this) {
                if (userMsg == null || apiReply == null) return false;
                boolean savedCode = codeBank.learnCodeFromApi(userMsg, apiReply);
                if (!savedCode) {
                    brain.learnFromApi(userMsg, apiReply);
                }
                return savedCode;
            }
        }

        @JavascriptInterface
        public void copyText(String text) {
            runOnUiThread(() -> {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("GeminiCon", text == null ? "" : text));
                        Toast.makeText(MainActivity.this, "Đã copy!", Toast.LENGTH_SHORT).show();
                    }
                } catch (Exception ignored) {
                }
            });
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }
}
