package com.geminicon.app; // <-- ĐỔI LẠI CHO KHỚP VỚI PACKAGE CỦA APP GEMINI CON

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class CodeMemoryModule {

    private static final String PREF_NAME = "gemini_con_code_bank_v1";
    private static final String KEY_MANUAL_CODE = "manual_code_json";
    private static final String KEY_API_CODE = "api_code_json";

    private static final int MAX_API_SNIPPETS = 120;
    private static final int MAX_CODE_LEN = 12000;

    private static final Pattern CODE_BLOCK_PATTERN =
            Pattern.compile("```([a-zA-Z0-9+#_-]*)\\s*\\r?\\n([\\s\\S]*?)```");
    private static final Pattern QUOTED_PATTERN =
            Pattern.compile("[\"“]([^\"”]{1,120})[\"”]");

    private static final Set<String> KNOWN_LANGS = new HashSet<>(Arrays.asList(
            "java", "kotlin", "kt", "python", "py", "html", "css",
            "javascript", "js", "xml", "json", "sql", "bash", "sh",
            "c", "cpp", "csharp", "cs", "php", "dart"
    ));

    private static final Set<String> CODE_STOP_WORDS = new HashSet<>(Arrays.asList(
            "code", "viet", "tao", "sinh", "cho", "toi", "minh", "sep", "con",
            "giup", "dum", "ho", "cai", "mot", "bang", "voi", "nha", "nhe",
            "di", "la", "cua", "va", "hay", "mau", "doan", "chuong", "trinh",
            "don", "gian", "trong", "nay", "ten", "noi", "dung", "tieu", "de",
            "luu", "cach", "lam", "xem", "thu", "de"
    ));

    private static final Set<String> BAD_CLASS_NAMES = new HashSet<>(Arrays.asList(
            "java", "android", "python", "html", "xml", "code", "co", "cho",
            "de", "la", "ten", "nay", "moi", "va", "trong", "don", "gian"
    ));

    private final SharedPreferences prefs;
    private final LinkedHashMap<String, CodeEntry> manualCode = new LinkedHashMap<>();
    private final LinkedHashMap<String, CodeEntry> apiCode = new LinkedHashMap<>();

    public static class CodeEntry {
        public final String title;
        public final String langs;   // VD: "java" hoặc "xml,java"
        public final String note;    // Mô tả ngắn
        public final String code;    // Có thể chứa block ```...``` hoặc code thuần
        public final String keyNorm;

        public CodeEntry(String title, String langs, String note, String code) {
            this.title = title;
            this.langs = langs == null ? "code" : langs.toLowerCase(Locale.ROOT);
            this.note = note == null ? "" : note;
            this.code = code;
            this.keyNorm = GeminiConBrain.normalizeText(title + " " + this.langs);
        }
    }

    public CodeMemoryModule(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        loadMap(KEY_MANUAL_CODE, manualCode);
        loadMap(KEY_API_CODE, apiCode);
    }

    // =========================================================================
    // 1. LỆNH QUẢN LÝ KHO CODE (LUÔN XỬ LÝ NỘI BỘ, KHÔNG TỐN API)
    // =========================================================================

    public String handleCommandIfMatched(String rawMessage) {
        if (rawMessage == null) return null;
        String raw = rawMessage.trim();
        String lower = raw.toLowerCase(Locale.ROOT);

        if (lower.startsWith("/daycode ") || lower.startsWith("/dạycode ")) {
            return handleDayCode(raw);
        }
        if (lower.equals("/khocode") || lower.equals("/code")) {
            return listSavedCode();
        }
        if (lower.startsWith("/xoacode ")) {
            return handleDeleteCode(raw);
        }
        return null;
    }

    /**
     * Cú pháp:
     *   /daycode <mô tả> | <ngôn ngữ> | <đoạn code>
     *   hoặc: /daycode <mô tả> | <đoạn code>
     */
    private String handleDayCode(String raw) {
        int spaceIdx = raw.indexOf(' ');
        if (spaceIdx < 0) {
            return "Sai cú pháp rồi sếp! Gõ:\n/daycode mô tả | ngôn ngữ | đoạn code";
        }
        String body = raw.substring(spaceIdx + 1).trim();
        String[] parts3 = body.split("\\|", 3);

        String title;
        String lang;
        String code;

        if (parts3.length == 3 && isKnownLang(parts3[1].trim())) {
            title = parts3[0].trim();
            lang = canonicalLang(parts3[1].trim());
            code = parts3[2].trim();
        } else {
            int firstPipe = body.indexOf('|');
            if (firstPipe <= 0 || firstPipe >= body.length() - 1) {
                return "Sai cú pháp rồi sếp! Ví dụ:\n/daycode hien toast android | java | Toast.makeText(this, \"Ok\", Toast.LENGTH_SHORT).show();";
            }
            title = body.substring(0, firstPipe).trim();
            code = body.substring(firstPipe + 1).trim();
            lang = guessLanguage(code, title);
        }

        if (title.isEmpty() || code.isEmpty()) {
            return "Mô tả hoặc đoạn code đang bị trống sếp ơi!";
        }
        if (code.length() > MAX_CODE_LEN) {
            return "Đoạn code hơi dài quá mức lưu trữ (" + MAX_CODE_LEN + " ký tự). Sếp tách nhỏ giúp con nhé!";
        }

        String key = GeminiConBrain.normalizeText(title);
        manualCode.put(key, new CodeEntry(title, lang, "Sếp dạy tay", code));
        saveMap(KEY_MANUAL_CODE, manualCode);
        return "Đã nạp code \"" + title + "\" [" + lang + "] vào kho! Lúc mất mạng sếp hỏi lại là con lôi ra ngay 💻";
    }

    private String listSavedCode() {
        if (manualCode.isEmpty() && apiCode.isEmpty()) {
            return "Kho code của con đang trống 💻\n"
                    + "• Dạy tay: /daycode mô tả | java | đoạn code\n"
                    + "• Hoặc dán API Key hỏi code, con sẽ tự tách khối code lưu lại!\n"
                    + "• Khi Offline vẫn tự dựng được khung: class Java, Toast, Button, Intent, HTML, hàm Python, vòng lặp for.";
        }
        StringBuilder sb = new StringBuilder("💻 Kho code của Gemini Con:\n");
        if (!manualCode.isEmpty()) {
            sb.append("\n— Sếp dạy tay (").append(manualCode.size()).append(") —\n");
            int count = 0;
            for (CodeEntry e : manualCode.values()) {
                if (++count > 20) {
                    sb.append("... và ").append(manualCode.size() - 20).append(" mục khác\n");
                    break;
                }
                sb.append("• ").append(e.title).append(" [").append(e.langs).append("]\n");
            }
        }
        if (!apiCode.isEmpty()) {
            sb.append("\n— Tự học từ bố Gemini (").append(apiCode.size()).append(") —\n");
            int count = 0;
            for (CodeEntry e : apiCode.values()) {
                if (++count > 20) {
                    sb.append("... và ").append(apiCode.size() - 20).append(" mục khác\n");
                    break;
                }
                sb.append("• ").append(e.title).append(" [").append(e.langs).append("]\n");
            }
        }
        sb.append("\n(Gõ /xoacode <tên> để xóa bớt, hoặc /xoacode het)");
        return sb.toString().trim();
    }

    private String handleDeleteCode(String raw) {
        String target = raw.substring(raw.indexOf(' ') + 1).trim();
        String norm = GeminiConBrain.normalizeText(target);
        if (norm.equals("het") || norm.equals("tat ca")) {
            manualCode.clear();
            apiCode.clear();
            prefs.edit().remove(KEY_MANUAL_CODE).remove(KEY_API_CODE).apply();
            return "Đã dọn sạch toàn bộ kho code!";
        }
        if (removeMatchingEntry(manualCode, KEY_MANUAL_CODE, norm)
                || removeMatchingEntry(apiCode, KEY_API_CODE, norm)) {
            return "Đã xóa snippet khớp với \"" + target + "\" rồi nhé sếp!";
        }
        return "Không tìm thấy snippet nào khớp \"" + target + "\". Gõ /khocode để xem tên nhé!";
    }

    private boolean removeMatchingEntry(LinkedHashMap<String, CodeEntry> map, String prefKey, String norm) {
        for (Iterator> it = map.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, CodeEntry> entry = it.next();
            String kNorm = entry.getValue().keyNorm;
            if (entry.getKey().equals(norm) || kNorm.contains(norm) || norm.contains(entry.getKey())) {
                it.remove();
                saveMap(prefKey, map);
                return true;
            }
        }
        return false;
    }

    // =========================================================================
    // 2. TỰ BÓC TÁCH & HỌC CODE KHI GỌI GEMINI API THÀNH CÔNG
    // =========================================================================

    /**
     * Trả về true nếu câu trả lời của API có chứa khối code markdown ```...``` và đã lưu lại.
     */
    public boolean learnCodeFromApi(String question, String apiReply) {
        if (question == null || apiReply == null) return false;
        String q = question.trim();
        if (q.length() < 3 || q.startsWith("/")) return false;

        Matcher m = CODE_BLOCK_PATTERN.matcher(apiReply);
        StringBuilder blocks = new StringBuilder();
        Set<String> langs = new HashSet<>();
        int firstStart = -1;
        int count = 0;

        while (m.find()) {
            if (firstStart < 0) firstStart = m.start();
            String rawLang = m.group(1) == null ? "" : m.group(1).trim().toLowerCase(Locale.ROOT);
            String codeBody = m.group(2) == null ? "" : m.group(2).trim();
            if (codeBody.isEmpty()) continue;

            String lang = isKnownLang(rawLang) ? canonicalLang(rawLang) : guessLanguage(codeBody, q);
            langs.add(lang);

            if (blocks.length() > 0) blocks.append("\n\n");
            blocks.append("```").append(lang).append("\n").append(codeBody).append("\n```");
            count++;
        }

        if (count == 0 || blocks.length() > MAX_CODE_LEN) return false;

        String note = "";
        if (firstStart > 0) {
            String pre = apiReply.substring(0, firstStart).replaceAll("\\s+", " ").trim();
            if (pre.length() > 220) pre = pre.substring(0, 220) + "...";
            note = pre;
        }

        String langStr = joinSet(langs);
        String key = GeminiConBrain.normalizeText(q);
        if (key.isEmpty()) return false;

        if (apiCode.containsKey(key)) {
            apiCode.remove(key);
        } else if (apiCode.size() >= MAX_API_SNIPPETS) {
            Iterator<String> it = apiCode.keySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            }
        }
        apiCode.put(key, new CodeEntry(q, langStr, note, blocks.toString()));
        saveMap(KEY_API_CODE, apiCode);
        return true;
    }

    // =========================================================================
    // 3. TRẢ LỜI CODE KHI OFFLINE (KHO ĐÃ DẠY -> DỰNG KHUNG -> KHO HỌC TỪ API)
    // =========================================================================

    public String answerCodeOffline(String userMessage) {
        if (userMessage == null || userMessage.trim().isEmpty()) return null;
        String raw = userMessage.trim();
        String norm = GeminiConBrain.normalizeText(raw);

        // Ưu tiên 1: Code sếp tự dạy tay khớp rất sát
        CodeEntry exactManual = findBestCode(norm, manualCode.values(), 0.78);
        if (exactManual != null) {
            return formatEntry(exactManual, "Sếp đã dạy con đoạn này 💻");
        }

        // Ưu tiên 2: Dựng khung code theo yêu cầu có tên/tham số cụ thể
        String templateAns = tryBuildTemplate(raw, norm);
        if (templateAns != null) {
            return templateAns;
        }

        // Ưu tiên 3: Tìm mờ trong cả kho dạy tay và kho tự học từ bố Gemini
        CodeEntry manualFuzzy = findBestCode(norm, manualCode.values(), 0.44);
        if (manualFuzzy != null) {
            return formatEntry(manualFuzzy, "Con lục lại code sếp từng dạy 💻");
        }

        CodeEntry apiFuzzy = findBestCode(norm, apiCode.values(), 0.46);
        if (apiFuzzy != null) {
            return formatEntry(apiFuzzy, "Con nhớ lần trước bố Gemini chỉ đoạn này 💻");
        }

        // Nếu rõ ràng đang hỏi code mà kho chưa có
        if (looksLikeCodeRequest(norm)) {
            return "Kho code Offline của con chưa có bài này 😅\n"
                    + "• Sếp dán API Key hỏi 1 lần để con tự tách & lưu lại cho lần sau\n"
                    + "• Hoặc dạy tay: /daycode " + raw + " | java | đoạn code";
        }
        return null;
    }

    private CodeEntry findBestCode(String queryNorm, Iterable<CodeEntry> corpus, double threshold) {
        Set<String> qTokens = meaningfulCodeTokens(queryNorm);
        String reqLang = detectRequestedLang(queryNorm);
        double bestScore = 0.0;
        CodeEntry best = null;

        for (CodeEntry e : corpus) {
            double score;
            if (e.keyNorm.equals(queryNorm)) {
                score = 1.0;
            } else {
                Set<String> tTokens = meaningfulCodeTokens(e.keyNorm);
                if (qTokens.isEmpty() || tTokens.isEmpty()) continue;

                int overlap = 0;
                for (String qt : qTokens) {
                    if (tTokens.contains(qt)) overlap++;
                }
                if (overlap == 0) continue;

                double jaccard = (double) overlap / (qTokens.size() + tTokens.size() - overlap);
                double contain = (double) overlap / Math.min(qTokens.size(), tTokens.size());
                score = (jaccard * 0.50) + (contain * 0.50);

                if (reqLang != null) {
                    if (Arrays.asList(e.langs.split(",")).contains(reqLang)) {
                        score += 0.15;
                    } else {
                        score -= 0.18;
                    }
                }
            }

            if (score > bestScore) {
                bestScore = score;
                best = e;
            }
        }
        return (best != null && bestScore >= threshold) ? best : null;
    }

    private String formatEntry(CodeEntry e, String header) {
        StringBuilder sb = new StringBuilder();
        sb.append(header).append(" (").append(e.langs).append("):\n");
        if (!e.note.isEmpty() && !"Sếp dạy tay".equals(e.note)) {
            sb.append(e.note).append("\n\n");
        }
        if (e.code.contains("```")) {
            sb.append(e.code);
        } else {
            sb.append("```").append(e.langs).append("\n").append(e.code).append("\n```");
        }
        return sb.toString();
    }

    // =========================================================================
    // 4. BỘ DỰNG KHUNG CODE MẪU OFFLINE (TỰ ĐIỀN TÊN / TIÊU ĐỀ / SỐ LƯỢNG)
    // =========================================================================

    private String tryBuildTemplate(String raw, String norm) {
        boolean createCue = containsWord(norm, "tao") || containsWord(norm, "viet")
                || containsWord(norm, "sinh") || containsWord(norm, "code")
                || containsWord(norm, "mau") || containsWord(norm, "dung");
        if (!createCue) return null;

        // 4.1. Class Java
        if (containsWord(norm, "class") && (containsWord(norm, "java") || !containsWord(norm, "python"))) {
            String className = "MyHelper";
            Matcher m = Pattern.compile("(?i)\\bclass\\s+(?:java\\s+)?(?:(?:t[eê]n|l[aà])\\s+)?([A-Za-z_][A-Za-z0-9_]*)").matcher(raw);
            if (m.find()) {
                String candidate = m.group(1);
                if (!BAD_CLASS_NAMES.contains(candidate.toLowerCase(Locale.ROOT))) {
                    className = capitalize(candidate);
                }
            }
            return "Con dựng sẵn khung class Java \"" + className + "\" nhé sếp:\n```java\n"
                    + "public class " + className + " {\n\n"
                    + "    public " + className + "() {\n"
                    + "        // Khởi tạo ở đây\n"
                    + "    }\n\n"
                    + "    public void run() {\n"
                    + "        System.out.println(\"Xin chào từ " + className + "\");\n"
                    + "    }\n"
                    + "}\n```";
        }

        // 4.2. Android Toast
        if (containsWord(norm, "toast")) {
            String msg = extractTextParam(raw, "(?i)(?:n[oộ]i\\s+dung|ch[uữ]|text|l[aà])\\s+(.+)", "Đã xong!");
            return "Code hiện Toast trên Android đây sếp:\n```java\n"
                    + "Toast.makeText(this, \"" + escapeJava(msg) + "\", Toast.LENGTH_SHORT).show();\n```";
        }

        // 4.3. Android Button + sự kiện bấm
        if ((containsWord(norm, "button") || containsWord(norm, "nut")) && containsWord(norm, "android")) {
            String label = extractTextParam(raw, "(?i)(?:ch[uữ]|text|t[eê]n|n[oộ]i\\s+dung)\\s+(.+)", "Bắt đầu");
            return "Khung tạo Button bằng Java trên Android:\n```java\n"
                    + "Button btn = new Button(this);\n"
                    + "btn.setText(\"" + escapeJava(label) + "\");\n"
                    + "btn.setAllCaps(false);\n"
                    + "btn.setOnClickListener(v -> {\n"
                    + "    Toast.makeText(this, \"Đã bấm " + escapeJava(label) + "\", Toast.LENGTH_SHORT).show();\n"
                    + "});\n```";
        }

        // 4.4. Android Intent chuyển màn hình
        if (containsWord(norm, "intent") && (containsWord(norm, "mo") || containsWord(norm, "chuyen") || containsWord(norm, "activity"))) {
            String target = "SecondActivity";
            Matcher m = Pattern.compile("(?i)(?:sang|m[oở]|t[eê]n)\\s+([A-Za-z_][A-Za-z0-9_]*Activity|[A-Za-z_][A-Za-z0-9_]*)").matcher(raw);
            if (m.find()) {
                String cand = m.group(1);
                if (!BAD_CLASS_NAMES.contains(cand.toLowerCase(Locale.ROOT))) {
                    target = capitalize(cand);
                }
            }
            return "Code mở Activity \"" + target + "\" bằng Intent:\n```java\n"
                    + "Intent intent = new Intent(this, " + target + ".class);\n"
                    + "startActivity(intent);\n```";
        }

        // 4.5. SharedPreferences lưu/đọc dữ liệu
        if (norm.contains("sharedpreferences") || (containsWord(norm, "luu") && norm.contains("du lieu") && containsWord(norm, "android"))) {
            return "Khung lưu và đọc dữ liệu cục bộ bằng SharedPreferences:\n```java\n"
                    + "SharedPreferences prefs = getSharedPreferences(\"app_data\", MODE_PRIVATE);\n"
                    + "// Lưu\n"
                    + "prefs.edit().putString(\"key_name\", \"gia_tri\").apply();\n"
                    + "// Đọc\n"
                    + "String val = prefs.getString(\"key_name\", \"\");\n```";
        }

        // 4.6. Trang HTML5
        if (containsWord(norm, "html")) {
            String title = extractTextParam(raw, "(?i)(?:ti[eê]u\\s+[dđ][eề]|title|t[eê]n)\\s+(.+)", "Trang Web Gemini Con");
            String safeTitle = escapeHtml(title);
            return "Khung trang HTML5 có sẵn giao diện cơ bản cho sếp:\n```html\n"
                    + "<!DOCTYPE html>\n"
                    + "<html lang=\"vi\">\n"
                    + "<head>\n"
                    + "    <meta charset=\"UTF-8\">\n"
                    + "    <meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">\n"
                    + "    <title>" + safeTitle + "</title>\n"
                    + "    <style>\n"
                    + "        body { font-family: sans-serif; padding: 20px; background: #121212; color: #fff; }\n"
                    + "        button { padding: 10px 16px; border: 0; border-radius: 6px; background: #1e88e5; color: #fff; }\n"
                    + "    </style>\n"
                    + "</head>\n"
                    + "<body>\n"
                    + "    <h1>" + safeTitle + "</h1>\n"
                    + "    <button onclick=\"alert('Xin chào!')\">Bấm thử</button>\n"
                    + "</body>\n"
                    + "</html>\n```";
        }

        // 4.7. Hàm Python
        if (containsWord(norm, "python") && (containsWord(norm, "ham") || containsWord(norm, "function") || containsWord(norm, "def"))) {
            String rawName = "xu_ly";
            Matcher m = Pattern.compile("(?i)(?:t[eê]n|def)\\s+([A-Za-z_][A-Za-z0-9_ ]{1,30})").matcher(raw);
            if (m.find()) {
                rawName = m.group(1).trim();
            }
            String fnName = sanitizePyName(rawName);
            return "Khung hàm Python `" + fnName + "`:\n```python\n"
                    + "def " + fnName + "(data):\n"
                    + "    # Xử lý logic tại đây\n"
                    + "    return data\n\n"
                    + "if __name__ == \"__main__\":\n"
                    + "    print(" + fnName + "(\"ok\"))\n```";
        }

        // 4.8. Vòng lặp for Java / Python
        if ((norm.contains("vong lap") || containsWord(norm, "for"))
                && (containsWord(norm, "java") || containsWord(norm, "python"))) {
            int count = 10;
            Matcher numM = Pattern.compile("(\\d{1,6})").matcher(raw);
            if (numM.find()) {
                try {
                    count = Integer.parseInt(numM.group(1));
                } catch (Exception ignored) {
                }
            }
            if (containsWord(norm, "python")) {
                return "Vòng lặp for Python chạy " + count + " lần:\n```python\n"
                        + "for i in range(" + count + "):\n"
                        + "    print(i)\n```";
            }
            return "Vòng lặp for Java chạy " + count + " lần:\n```java\n"
                    + "for (int i = 0; i < " + count + "; i++) {\n"
                    + "    System.out.println(i);\n"
                    + "}\n```";
        }

        return null;
    }

    public int getTotalSnippetCount() {
        return manualCode.size() + apiCode.size();
    }

    // =========================================================================
    // 5. TIỆN ÍCH LƯU / ĐỌC & PHÂN TÍCH NGÔN NGỮ
    // =========================================================================

    private void loadMap(String prefKey, LinkedHashMap<String, CodeEntry> target) {
        String s = prefs.getString(prefKey, "");
        if (s.isEmpty()) return;
        try {
            JSONObject root = new JSONObject(s);
            Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                JSONObject o = root.getJSONObject(k);
                String code = o.optString("code", "");
                if (!code.isEmpty()) {
                    target.put(k, new CodeEntry(
                            o.optString("title", k),
                            o.optString("langs", "code"),
                            o.optString("note", ""),
                            code
                    ));
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void saveMap(String prefKey, LinkedHashMap<String, CodeEntry> map) {
        try {
            JSONObject root = new JSONObject();
            for (Map.Entry<String, CodeEntry> e : map.entrySet()) {
                JSONObject o = new JSONObject();
                o.put("title", e.getValue().title);
                o.put("langs", e.getValue().langs);
                o.put("note", e.getValue().note);
                o.put("code", e.getValue().code);
                root.put(e.getKey(), o);
            }
            prefs.edit().putString(prefKey, root.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private static boolean looksLikeCodeRequest(String norm) {
        return containsWord(norm, "code") || norm.contains("lap trinh")
                || containsWord(norm, "java") || containsWord(norm, "python")
                || containsWord(norm, "html") || containsWord(norm, "css")
                || containsWord(norm, "javascript") || containsWord(norm, "kotlin")
                || containsWord(norm, "xml") || containsWord(norm, "sql")
                || containsWord(norm, "class") || containsWord(norm, "script")
                || containsWord(norm, "toast") || containsWord(norm, "intent")
                || norm.contains("sharedpreferences") || norm.contains("vong lap")
                || (containsWord(norm, "ham") && (containsWord(norm, "viet") || containsWord(norm, "tao")));
    }

    private static String detectRequestedLang(String norm) {
        if (containsWord(norm, "python") || containsWord(norm, "py")) return "python";
        if (containsWord(norm, "kotlin") || containsWord(norm, "kt")) return "kotlin";
        if (containsWord(norm, "javascript") || containsWord(norm, "js")) return "javascript";
        if (containsWord(norm, "html")) return "html";
        if (containsWord(norm, "css")) return "css";
        if (containsWord(norm, "xml")) return "xml";
        if (containsWord(norm, "sql")) return "sql";
        if (containsWord(norm, "java") || containsWord(norm, "android")) return "java";
        return null;
    }

    private static String guessLanguage(String code, String title) {
        String byTitle = detectRequestedLang(GeminiConBrain.normalizeText(title));
        if (byTitle != null) return byTitle;

        String lower = code.toLowerCase(Locale.ROOT);
        if (lower.contains("<!doctype html") || lower.contains("<html")) return "html";
        if (lower.contains("def ") && lower.contains(":")) return "python";
        if (lower.contains("public class ") || lower.contains("system.out.") || lower.contains("toast.maketext")) return "java";
        if (lower.contains("fun ") && lower.contains("val ")) return "kotlin";
        if (lower.contains("console.log(") || lower.contains("document.getelementbyid")) return "javascript";
        if (lower.contains("<linearlayout") || lower.contains("xmlns:android")) return "xml";
        return "code";
    }

    private static boolean isKnownLang(String s) {
        return KNOWN_LANGS.contains(s.toLowerCase(Locale.ROOT));
    }

    private static String canonicalLang(String s) {
        String l = s.toLowerCase(Locale.ROOT);
        if (l.equals("py")) return "python";
        if (l.equals("js")) return "javascript";
        if (l.equals("kt")) return "kotlin";
        if (l.equals("cs")) return "csharp";
        if (l.equals("sh")) return "bash";
        return l;
    }

    private static Set<String> meaningfulCodeTokens(String norm) {
        Set<String> out = new HashSet<>();
        for (String w : norm.split("\\s+")) {
            if (w.length() >= 2 && !CODE_STOP_WORDS.contains(w)) out.add(w);
        }
        return out;
    }

    private static boolean containsWord(String text, String word) {
        return (" " + text + " ").contains(" " + word + " ");
    }

    private static String extractTextParam(String raw, String regex, String fallback) {
        Matcher qm = QUOTED_PATTERN.matcher(raw);
        if (qm.find()) return qm.group(1).trim();

        Matcher m = Pattern.compile(regex).matcher(raw);
        if (m.find()) {
            String val = m.group(1).trim().replaceAll("[.!?,;:\"'“”]+$", "").trim();
            if (!val.isEmpty()) return val;
        }
        return fallback;
    }

    private static String sanitizePyName(String raw) {
        String norm = GeminiConBrain.normalizeText(raw).replaceAll("[^a-z0-9]+", "_");
        norm = norm.replaceAll("^_+|_+$", "");
        if (norm.isEmpty()) return "xu_ly";
        if (Character.isDigit(norm.charAt(0))) norm = "fn_" + norm;
        return norm;
    }

    private static String escapeJava(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }

    private static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) return "";
        return s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1);
    }

    private static String joinSet(Set<String> set) {
        StringBuilder sb = new StringBuilder();
        for (String s : set) {
            if (sb.length() > 0) sb.append(',');
            sb.append(s);
        }
        return sb.length() == 0 ? "code" : sb.toString();
    }
}
