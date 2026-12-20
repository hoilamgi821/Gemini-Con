package com.geminicon.app; // <-- ĐỔI LẠI CHO KHỚP VỚI PACKAGE TRONG MainActivity.java CỦA BẠN

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.text.DecimalFormat;
import java.text.Normalizer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class GeminiConBrain {

    private static final String PREF_NAME = "gemini_con_brain_v2";
    private static final String KEY_MANUAL_QA = "manual_qa_json";
    private static final String KEY_API_CACHE = "api_cache_json";
    private static final String KEY_FACTS = "personal_facts_json";
    private static final int MAX_API_CACHE = 400;

    private final SharedPreferences prefs;
    private final LinkedHashMap<String, QAEntry> manualQA = new LinkedHashMap<>();
    private final LinkedHashMap<String, QAEntry> apiCacheQA = new LinkedHashMap<>();
    private final List<QAEntry> builtInQA = new ArrayList<>();
    private final LinkedHashMap<String, FactEntry> facts = new LinkedHashMap<>();
    private final Random random = new Random();

    private static final Set<String> STOP_WORDS = new HashSet<>(Arrays.asList(
            "la", "thi", "ma", "oi", "a", "nha", "nhe", "di", "cho", "voi",
            "cua", "nay", "qua", "lam", "the", "vay", "nhi", "co", "duoc",
            "khong", "khong", "ban", "con", "bo", "sep", "toi", "minh", "em",
            "anh", "chi", "giup", "dum", "ho", "cai", "mot", "nhung", "cac",
            "nay", "kia", "do", "day", "bay", "gio", "nua", "roi", "ha"
    ));

    private static final Map<String, String> SLANG_MAP = new HashMap<>();
    static {
        SLANG_MAP.put("hnay", "hom nay");
        SLANG_MAP.put("hqua", "hom qua");
        SLANG_MAP.put("j", "gi");
        SLANG_MAP.put("ji", "gi");
        SLANG_MAP.put("ko", "khong");
        SLANG_MAP.put("k", "khong");
        SLANG_MAP.put("kh", "khong");
        SLANG_MAP.put("dc", "duoc");
        SLANG_MAP.put("dk", "duoc");
        SLANG_MAP.put("vs", "voi");
        SLANG_MAP.put("bt", "biet");
        SLANG_MAP.put("ntn", "nhu the nao");
        SLANG_MAP.put("bn", "bao nhieu");
        SLANG_MAP.put("t", "toi");
        SLANG_MAP.put("mk", "minh");
        SLANG_MAP.put("b", "ban");
        SLANG_MAP.put("ng", "nguoi");
        SLANG_MAP.put("cx", "cung");
        SLANG_MAP.put("trc", "truoc");
        SLANG_MAP.put("nma", "nhung ma");
        SLANG_MAP.put("r", "roi");
        SLANG_MAP.put("wa", "qua");
        SLANG_MAP.put("z", "vay");
    }

    public static class QAEntry {
        public final String question;
        public final String answer;
        public final String normalized;

        public QAEntry(String question, String answer) {
            this.question = question;
            this.answer = answer;
            this.normalized = normalizeText(question);
        }
    }

    public static class FactEntry {
        public final String keyNorm;
        public final String label;
        public final String value;

        public FactEntry(String keyNorm, String label, String value) {
            this.keyNorm = keyNorm;
            this.label = label;
            this.value = value;
        }
    }

    public static class BrainResult {
        public final String reply;
        public final boolean handled;
        public final boolean preferOnlineApi;

        public BrainResult(String reply, boolean handled, boolean preferOnlineApi) {
            this.reply = reply;
            this.handled = handled;
            this.preferOnlineApi = preferOnlineApi;
        }
    }

    public GeminiConBrain(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        initBuiltInKnowledge();
        loadAllFromStorage();
    }

    // =========================================================================
    // 1. HÀM XỬ LÝ CHÍNH (GỌI TRƯỚC KHI ĐẨY LÊN API HOẶC DÙNG KHI OFFLINE)
    // =========================================================================

    /**
     * Xử lý các tác vụ ưu tiên nội bộ (Lệnh /day, Toán, Trí nhớ cá nhân, Ngày giờ).
     * Nếu trả về handled == true và preferOnlineApi == false -> hiện luôn không cần tốn API.
     */
    public BrainResult processLocalPriority(String userMessage) {
        if (userMessage == null || userMessage.trim().isEmpty()) {
            return new BrainResult("Sếp nhắn gì đi, con đang nghe nè!", true, false);
        }
        String raw = userMessage.trim();
        String lower = raw.toLowerCase(Locale.ROOT);

        // 1.1. Các lệnh điều khiển
        if (lower.startsWith("/day ") || lower.startsWith("/dạy ")) {
            return new BrainResult(handleTeachCommand(raw), true, false);
        }
        if (lower.equals("/nho") || lower.equals("/nhớ") || lower.equals("/trinho")) {
            return new BrainResult(listAllFacts(), true, false);
        }
        if (lower.startsWith("/quen ") || lower.startsWith("/quên ")) {
            return new BrainResult(handleForgetCommand(raw), true, false);
        }
        if (lower.equals("/thongke") || lower.equals("/stats")) {
            return new BrainResult(getStatsText(), true, false);
        }

        // 1.2. Tính toán Offline (hỗ trợ cả "17 cộng 28 bằng mấy?" và "(12+8)*3")
        String mathAns = trySolveMath(raw);
        if (mathAns != null) {
            return new BrainResult(mathAns, true, false);
        }

        // 1.3. Hỏi lại thông tin cá nhân đã dặn nhớ
        String recallAns = tryRecallPersonalFact(raw);
        if (recallAns != null) {
            return new BrainResult(recallAns, true, false);
        }

        // 1.4. Ghi nhớ thông tin cá nhân mới
        String saveFactAns = trySavePersonalFact(raw);
        if (saveFactAns != null) {
            return new BrainResult(saveFactAns, true, false);
        }

        // 1.5. Ngày giờ thực tế của máy
        String timeAns = tryAnswerDateTime(raw);
        if (timeAns != null) {
            return new BrainResult(timeAns, true, false);
        }

        // 1.6. Câu do chính sếp dạy tay bằng /day (khớp cao >= 0.78 thì ưu tiên trả lời luôn)
        String manualMatch = findBestMatch(raw, manualQA.values(), 0.78);
        if (manualMatch != null) {
            return new BrainResult(manualMatch, true, false);
        }

        // Chưa xử lý ở tầng ưu tiên -> có thể hỏi API (nếu có Key), hoặc fallback sang answerOfflineFallback()
        return new BrainResult(null, false, true);
    }

    /**
     * Dùng khi KHÔNG có API Key, mất mạng, hoặc API bị lỗi.
     * Tự tìm trong: Dữ liệu dạy tay (/day) -> Kiến thức tự học từ API -> Gói kiến thức nền Offline.
     */
    public String answerOfflineFallback(String userMessage) {
        // Ưu tiên 1: Kiến thức dạy tay (/day) với ngưỡng rộng hơn
        String ans = findBestMatch(userMessage, manualQA.values(), 0.52);
        if (ans != null) return ans;

        // Ưu tiên 2: Kiến thức từng học được từ bố Gemini qua API
        ans = findBestMatch(userMessage, apiCacheQA.values(), 0.56);
        if (ans != null) return ans;

        // Ưu tiên 3: Gói kiến thức nền cài sẵn
        ans = findBestMatch(userMessage, builtInQA, 0.50);
        if (ans != null) return ans;

        // Không tìm thấy -> phản hồi tự nhiên + gợi ý dạy
        return "Câu này con chưa học tới nên chưa chắc lắm 😅\n"
                + "Sếp có thể dạy con bằng lệnh:\n"
                + "/day " + userMessage.trim() + " | câu trả lời";
    }

    /**
     * Gọi hàm này NGAY KHI Gemini API trả lời thành công để con tự ghi sổ cho lần Offline sau.
     */
    public void learnFromApi(String question, String apiAnswer) {
        if (question == null || apiAnswer == null) return;
        String q = question.trim();
        String a = apiAnswer.trim();
        if (q.length() < 3 || a.length() < 2 || a.length() > 1500) return;

        // Không lưu lệnh hệ thống hay câu báo lỗi API
        String qLower = q.toLowerCase(Locale.ROOT);
        String aLower = a.toLowerCase(Locale.ROOT);
        if (qLower.startsWith("/")) return;
        if (aLower.contains("lỗi kết nối") || aLower.contains("api key") || aLower.contains("quota")) return;

        // Không lưu câu hỏi ngày giờ (vì ngày giờ thay đổi liên tục)
        if (tryAnswerDateTime(q) != null) return;

        String key = normalizeText(q);
        if (key.isEmpty()) return;

        // Giới hạn tối đa MAX_API_CACHE mục (cũ nhất tự xóa để máy luôn nhẹ)
        if (apiCacheQA.containsKey(key)) {
            apiCacheQA.remove(key);
        } else if (apiCacheQA.size() >= MAX_API_CACHE) {
            Iterator<String> it = apiCacheQA.keySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            }
        }
        apiCacheQA.put(key, new QAEntry(q, a));
        saveMapToPrefs(KEY_API_CACHE, apiCacheQA);
    }

    /**
     * Kèm trí nhớ cá nhân vào prompt gửi lên Gemini API để online và offline nhớ đồng bộ nhau.
     */
    public String buildPromptWithMemory(String userMessage) {
        StringBuilder sb = new StringBuilder();
        sb.append("Bạn là Gemini Con, trợ lý AI thân thiện, dí dỏm, xưng 'con' và gọi người dùng là 'sếp'. Trả lời ngắn gọn, tự nhiên bằng tiếng Việt.\n");
        if (!facts.isEmpty()) {
            sb.append("Thông tin cá nhân sếp đã dặn nhớ:\n");
            for (FactEntry f : facts.values()) {
                sb.append("- ").append(f.label).append(": ").append(f.value).append("\n");
            }
        }
        sb.append("Tin nhắn của sếp: ").append(userMessage);
        return sb.toString();
    }

    // =========================================================================
    // 2. BỘ TÍNH TOÁN OFFLINE (SỐ HỌC + TIẾNG VIỆT)
    // =========================================================================

    private String trySolveMath(String raw) {
        String norm = normalizeText(raw);
        if (!norm.matches(".*\\d+.*")) return null;

        // Tránh nhận nhầm câu nhớ thông tin hoặc hỏi ngày tháng thành toán
        if (norm.contains("ngay") || norm.contains("thang") || norm.contains("nam ")
                || norm.contains("gio") || norm.contains("sdt") || norm.contains("so dien thoai")) {
            if (!norm.contains("cong") && !norm.contains("tru") && !norm.contains("nhan")
                    && !norm.contains("chia") && !raw.matches(".*[+*/^].*")) {
                return null;
            }
        }

        // Xử lý nhanh căn bậc hai: "căn bậc hai của 81", "căn 144"
        Matcher sqrtMatcher = Pattern.compile("(?:can bac hai|can bac 2|can)\\s*(?:cua)?\\s*(\\d+(?:[.,]\\d+)?)").matcher(norm);
        if (sqrtMatcher.find()) {
            try {
                double val = Double.parseDouble(sqrtMatcher.group(1).replace(',', '.'));
                if (val < 0) return "Số âm không lấy căn bậc hai thực được sếp ơi 😅";
                return "Căn bậc hai của " + formatNumber(val) + " bằng " + formatNumber(Math.sqrt(val)) + " nhé sếp!";
            } catch (Exception ignored) {
            }
        }

        // Xử lý nhanh bình phương: "12 bình phương"
        Matcher sqMatcher = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(?:binh phuong|mu 2)").matcher(norm);
        if (sqMatcher.find()) {
            try {
                double val = Double.parseDouble(sqMatcher.group(1).replace(',', '.'));
                return formatNumber(val) + " bình phương bằng " + formatNumber(val * val) + " nhé sếp!";
            } catch (Exception ignored) {
            }
        }

        // Chuyển các phép tính tiếng Việt sang ký hiệu toán học
        String expr = raw.toLowerCase(Locale.ROOT);
        expr = removeDiacritics(expr);
        expr = expr.replaceAll("(?<=\\d),(?=\\d)", ".");
        expr = expr.replaceAll("\\bcong\\b", " + ");
        expr = expr.replaceAll("\\btru\\b", " - ");
        expr = expr.replaceAll("\\bnhan\\b", " * ");
        expr = expr.replaceAll("\\bchia\\b", " / ");
        expr = expr.replaceAll("\\bmu\\b", " ^ ");
        expr = expr.replace("×", "*").replace("÷", "/");
        expr = expr.replaceAll("(?<=\\d)\\s*[xX]\\s*(?=\\d)", " * ");
        expr = expr.replaceAll("(?<=\\d)\\s*:\\s*(?=\\d)", " / ");

        // Bỏ các từ dẫn chuyện phổ biến quanh phép tính
        String cleaned = expr.replaceAll(
                "\\b(tinh|giup|dum|ho|toi|minh|cho|hoi|con|oi|sep|ket qua|bang may|la may|bang bao nhieu|la bao nhieu|bao nhieu|may|bang|la|duoc|nhi|nha|nhe|di|xem|thu|nao)\\b",
                " "
        );
        cleaned = cleaned.replace("?", " ").replace("=", " ").replace("!", " ").replace(",", " ").trim();
        cleaned = cleaned.replaceAll("\\s+", " ");

        // Chỉ tính khi chuỗi sau khi lọc chỉ còn số + toán tử và có ít nhất 1 phép toán
        if (!cleaned.matches("[0-9+\\-*/^().\\s]+")) return null;
        if (!cleaned.matches(".*[+\\-*/^].*")) return null;

        // Tránh trường hợp chỉ là 1 số âm đứng một mình như "-5"
        if (cleaned.matches("-?\\d+(\\.\\d+)?")) return null;

        try {
            double result = new SimpleMathParser(cleaned).parse();
            if (Double.isNaN(result) || Double.isInfinite(result)) {
                return "Phép tính này chia cho 0 hoặc vượt giới hạn rồi sếp ơi 😅";
            }
            return cleaned + " = " + formatNumber(result) + " nhé sếp! 🧮";
        } catch (Exception e) {
            return null;
        }
    }

    private static String formatNumber(double value) {
        if (Math.abs(value - Math.rint(value)) < 1e-9 && Math.abs(value) < 1e15) {
            return String.valueOf(Math.round(value));
        }
        DecimalFormat df = new DecimalFormat("#.####");
        return df.format(value);
    }

    private static class SimpleMathParser {
        private final String str;
        private int pos = -1, ch;

        SimpleMathParser(String str) {
            this.str = str;
        }

        void nextChar() {
            ch = (++pos < str.length()) ? str.charAt(pos) : -1;
        }

        boolean eat(int charToEat) {
            while (ch == ' ') nextChar();
            if (ch == charToEat) {
                nextChar();
                return true;
            }
            return false;
        }

        double parse() {
            nextChar();
            double x = parseExpression();
            if (pos < str.length()) throw new RuntimeException("Unexpected: " + (char) ch);
            return x;
        }

        double parseExpression() {
            double x = parseTerm();
            for (; ; ) {
                if (eat('+')) x += parseTerm();
                else if (eat('-')) x -= parseTerm();
                else return x;
            }
        }

        double parseTerm() {
            double x = parseFactor();
            for (; ; ) {
                if (eat('*')) x *= parseFactor();
                else if (eat('/')) x /= parseFactor();
                else return x;
            }
        }

        double parseFactor() {
            if (eat('+')) return parseFactor();
            if (eat('-')) return -parseFactor();

            double x;
            int startPos = this.pos;
            if (eat('(')) {
                x = parseExpression();
                if (!eat(')')) throw new RuntimeException("Missing ')'");
            } else if ((ch >= '0' && ch <= '9') || ch == '.') {
                while ((ch >= '0' && ch <= '9') || ch == '.') nextChar();
                x = Double.parseDouble(str.substring(startPos, this.pos));
            } else {
                throw new RuntimeException("Unexpected: " + (char) ch);
            }

            if (eat('^')) x = Math.pow(x, parseFactor());
            return x;
        }
    }

    // =========================================================================
    // 3. TRÍ NHỚ CÁ NHÂN (TỰ NHỚ & TỰ LỤC LẠI THÔNG TIN CỦA SẾP)
    // =========================================================================

    private String trySavePersonalFact(String raw) {
        String norm = normalizeText(raw);
        if (raw.trim().endsWith("?")) return null;
        if (isQuestionText(norm)) return null;

        boolean hasRememberCue = norm.contains("nho ky") || norm.contains("nho ki")
                || norm.contains("nho nhe") || norm.contains("nho nha")
                || norm.contains("nho giup") || norm.contains("nho dum")
                || norm.contains("ghi nho") || norm.contains("dung quen")
                || norm.contains("luu y");

        // Mẫu 1: "... <chủ đề> là <giá trị>" (VD: "Nhớ kỹ nhé, món tủ của tôi là phở bò.")
        Matcher m1 = Pattern.compile("(?i)(.+?)\\s+là\\s+(.+)").matcher(raw);
        if (m1.matches()) {
            String leftRaw = m1.group(1).trim();
            String valRaw = cleanTailPunctuation(m1.group(2));
            String leftNorm = normalizeText(leftRaw);

            boolean hasPersonalPronoun = leftNorm.contains("cua toi") || leftNorm.contains("cua minh")
                    || leftNorm.contains("cua sep") || leftNorm.contains("cua anh")
                    || leftNorm.contains("cua bo") || leftNorm.contains("cua tao")
                    || leftNorm.endsWith("toi ten") || leftNorm.endsWith("minh ten")
                    || leftNorm.equals("ten toi") || leftNorm.equals("ten minh");

            if ((hasRememberCue || hasPersonalPronoun) && !valRaw.isEmpty()) {
                String label = cleanFactLabel(leftRaw);
                String keyNorm = normalizeText(label);
                if (!keyNorm.isEmpty() && keyNorm.length() <= 40) {
                    saveFact(keyNorm, label, valRaw);
                    return "Dạ con ghi chặt vào não rồi nhé! " + capitalizeFirst(label) + " của sếp là: " + valRaw + " 🧠";
                }
            }
        }

        // Mẫu 2: "Tôi thích / ghét / học ở / sống ở ..."
        Matcher m2 = Pattern.compile("(?i)(?:.*\\b)?(?:tôi|mình|anh|sếp|tao)\\s+(thích|ghét|học ở|sống ở|đang chơi)\\s+(.+)").matcher(raw);
        if (m2.matches()) {
            String verb = m2.group(1).toLowerCase(Locale.ROOT);
            String val = cleanTailPunctuation(m2.group(2));
            if (!val.isEmpty()) {
                String label;
                if (verb.contains("thích")) label = "sở thích";
                else if (verb.contains("ghét")) label = "thứ sếp ghét";
                else if (verb.contains("học")) label = "nơi học";
                else if (verb.contains("sống")) label = "nơi ở";
                else label = "game đang chơi";

                saveFact(normalizeText(label), label, val);
                return "Ok sếp! Con đã nhớ " + label + " của sếp là: " + val + " 🧠";
            }
        }

        return null;
    }

    private String tryRecallPersonalFact(String raw) {
        if (facts.isEmpty()) return null;
        String norm = normalizeText(raw);

        boolean asking = raw.trim().endsWith("?")
                || isQuestionText(norm)
                || norm.contains("nay toi bao")
                || norm.contains("luc nay")
                || norm.contains("toi noi")
                || norm.contains("co nho")
                || norm.contains("nho khong");

        if (!asking) return null;

        // Tìm khóa dài nhất xuất hiện trong câu hỏi
        FactEntry best = null;
        for (FactEntry entry : facts.values()) {
            if (containsWholePhrase(norm, entry.keyNorm)) {
                if (best == null || entry.keyNorm.length() > best.keyNorm.length()) {
                    best = entry;
                }
            }
        }

        // Trường hợp hỏi gián tiếp: "tôi thích gì?", "tôi tên gì?"
        if (best == null) {
            if (norm.contains("ten gi") || norm.contains("ten la gi")) {
                best = facts.get("ten");
            } else if (norm.contains("thich gi") || norm.contains("thich an gi")) {
                best = facts.get("so thich");
            }
        }

        if (best != null) {
            return "Con nhớ chứ! Sếp bảo " + best.label + " của sếp là: " + best.value + " 🧠";
        }
        return null;
    }

    private void saveFact(String keyNorm, String label, String value) {
        facts.put(keyNorm, new FactEntry(keyNorm, label, value));
        try {
            JSONObject root = new JSONObject();
            for (FactEntry f : facts.values()) {
                JSONObject item = new JSONObject();
                item.put("label", f.label);
                item.put("value", f.value);
                root.put(f.keyNorm, item);
            }
            prefs.edit().putString(KEY_FACTS, root.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private String listAllFacts() {
        if (facts.isEmpty()) {
            return "Con chưa ghi nhớ thông tin cá nhân nào của sếp cả. Sếp thử nói: \"Nhớ kỹ nhé, món tủ của tôi là phở bò.\" xem!";
        }
        StringBuilder sb = new StringBuilder("Sổ trí nhớ của con về sếp 🧠:\n");
        for (FactEntry f : facts.values()) {
            sb.append("• ").append(capitalizeFirst(f.label)).append(": ").append(f.value).append("\n");
        }
        sb.append("\n(Gõ /quen <tên mục> để xóa bớt nhé!)");
        return sb.toString().trim();
    }

    private String handleForgetCommand(String raw) {
        String target = raw.substring(raw.indexOf(' ') + 1).trim();
        String normTarget = normalizeText(target);
        if (normTarget.equals("het") || normTarget.equals("tat ca")) {
            facts.clear();
            prefs.edit().remove(KEY_FACTS).apply();
            return "Đã xóa sạch sổ trí nhớ cá nhân của sếp!";
        }
        String removedKey = null;
        for (String key : facts.keySet()) {
            if (key.equals(normTarget) || key.contains(normTarget) || normTarget.contains(key)) {
                removedKey = key;
                break;
            }
        }
        if (removedKey != null) {
            FactEntry removed = facts.remove(removedKey);
            saveAllFacts();
            return "Con đã quên mục \"" + removed.label + "\" rồi nhé!";
        }
        return "Con không thấy mục \"" + target + "\" trong sổ nhớ. Gõ /nho để xem danh sách nhé!";
    }

    private void saveAllFacts() {
        try {
            JSONObject root = new JSONObject();
            for (FactEntry f : facts.values()) {
                JSONObject item = new JSONObject();
                item.put("label", f.label);
                item.put("value", f.value);
                root.put(f.keyNorm, item);
            }
            prefs.edit().putString(KEY_FACTS, root.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private static String cleanFactLabel(String rawLeft) {
        String s = rawLeft.trim();
        // Cắt phần mở đầu như "Nhớ kỹ nhé,", "Ghi nhớ giúp tôi,"
        s = s.replaceAll("(?i)^.*?(?:ghi\\s+nhớ|nhớ\\s*(?:kỹ|kĩ|giúp|dùm|nhé|nha|lấy|đi)?(?:\\s+(?:nhé|nha|đi))?|đừng\\s+quên|lưu\\s+ý)[,:\\-\\s]+", "");
        // Cắt các đại từ sở hữu ở cuối
        s = s.replaceAll("(?i)\\s+của\\s+(?:tôi|mình|anh|chị|em|bố|sếp|tao)$", "");
        // "tôi tên" -> "tên"
        s = s.replaceAll("(?i)^(?:tôi|mình|anh|sếp|tao)\\s+tên$", "tên");
        s = s.replaceAll("(?i)^tên\\s+(?:tôi|mình|anh|sếp|tao)$", "tên");
        return cleanTailPunctuation(s);
    }

    // =========================================================================
    // 4. NGÀY GIỜ THỰC TẾ OFFLINE
    // =========================================================================

    private String tryAnswerDateTime(String raw) {
        String norm = normalizeText(raw);
        Calendar cal = Calendar.getInstance();
        if (norm.contains("may gio") || norm.contains("gio may") || norm.contains("xem gio")) {
            String time = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(cal.getTime());
            return "Bây giờ là " + time + " rồi nhé sếp! ⏰";
        }
        if (norm.contains("hom nay thu may") || norm.contains("thu may roi")) {
            String[] days = {"Chủ Nhật", "Thứ Hai", "Thứ Ba", "Thứ Tư", "Thứ Năm", "Thứ Sáu", "Thứ Bảy"};
            String dayName = days[cal.get(Calendar.DAY_OF_WEEK) - 1];
            String date = new SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(cal.getTime());
            return "Hôm nay là " + dayName + ", ngày " + date + " nhé sếp! 📅";
        }
        if (norm.contains("hom nay ngay") || norm.contains("ngay may") || norm.contains("ngay bao nhieu")) {
            String date = new SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(cal.getTime());
            return "Hôm nay là ngày " + date + " nhé sếp! 📅";
        }
        return null;
    }

    // =========================================================================
    // 5. LỆNH /day VÀ THỐNG KÊ
    // =========================================================================

    private String handleTeachCommand(String raw) {
        String body = raw.substring(raw.indexOf(' ') + 1).trim();
        int sep = body.indexOf('|');
        if (sep <= 0 || sep >= body.length() - 1) {
            return "Sai cú pháp rồi sếp ơi! Gõ đúng dạng:\n/day câu hỏi | câu trả lời";
        }
        String q = body.substring(0, sep).trim();
        String a = body.substring(sep + 1).trim();
        if (q.isEmpty() || a.isEmpty()) {
            return "Câu hỏi hoặc câu trả lời đang bị trống sếp ơi!";
        }
        String key = normalizeText(q);
        manualQA.put(key, new QAEntry(q, a));
        saveMapToPrefs(KEY_MANUAL_QA, manualQA);
        return "Dạ con thuộc bài rồi! Lần sau sếp hỏi gần giống \"" + q + "\" con sẽ đáp lại ngay 🐣";
    }

    private String getStatsText() {
        return "📊 Dung lượng não Gemini Con hiện tại:\n"
                + "• Dạy tay (/day): " + manualQA.size() + " câu\n"
                + "• Tự học từ bố Gemini (API): " + apiCacheQA.size() + " câu\n"
                + "• Trí nhớ cá nhân (/nho): " + facts.size() + " mục\n"
                + "• Kiến thức nền cài sẵn: " + builtInQA.size() + " câu";
    }

    // =========================================================================
    // 6. SO KHỚP TỪ KHÓA GẦN ĐÚNG (FUZZY MATCHING TIẾNG VIỆT)
    // =========================================================================

    private String findBestMatch(String userQuery, Iterable<QAEntry> corpus, double minThreshold) {
        String qNorm = normalizeText(userQuery);
        if (qNorm.isEmpty()) return null;

        Set<String> qTokens = tokenizeMeaningful(qNorm);
        double bestScore = 0.0;
        QAEntry bestEntry = null;

        for (QAEntry entry : corpus) {
            if (entry.normalized.equals(qNorm)) {
                return pickVariant(entry.answer);
            }
            double score = computeSimilarity(qNorm, qTokens, entry.normalized);
            if (score > bestScore) {
                bestScore = score;
                bestEntry = entry;
            }
        }

        if (bestEntry != null && bestScore >= minThreshold) {
            return pickVariant(bestEntry.answer);
        }
        return null;
    }

    private double computeSimilarity(String qNorm, Set<String> qTokens, String targetNorm) {
        if (qNorm.isEmpty() || targetNorm.isEmpty()) return 0.0;

        // Khớp bao hàm cụm từ dài
        if (targetNorm.length() >= 6 && (qNorm.contains(targetNorm) || targetNorm.contains(qNorm))) {
            double lenRatio = (double) Math.min(qNorm.length(), targetNorm.length())
                    / Math.max(qNorm.length(), targetNorm.length());
            if (lenRatio >= 0.45) {
                return Math.max(0.72, lenRatio);
            }
        }

        Set<String> tTokens = tokenizeMeaningful(targetNorm);
        if (qTokens.isEmpty() || tTokens.isEmpty()) {
            return diceBigramSimilarity(qNorm, targetNorm);
        }

        int overlap = 0;
        for (String qt : qTokens) {
            if (tTokens.contains(qt)) {
                overlap++;
            } else {
                // Hỗ trợ lỗi gõ nhầm 1 ký tự với từ dài >= 4
                for (String tt : tTokens) {
                    if (qt.length() >= 4 && tt.length() >= 4 && levenshtein(qt, tt) <= 1) {
                        overlap++;
                        break;
                    }
                }
            }
        }

        if (overlap == 0) return 0.0;

        double union = qTokens.size() + tTokens.size() - overlap;
        double jaccard = overlap / union;
        double containment = (double) overlap / Math.min(qTokens.size(), tTokens.size());
        double bigram = diceBigramSimilarity(qNorm, targetNorm);

        return (jaccard * 0.45) + (containment * 0.35) + (bigram * 0.20);
    }

    private static Set<String> tokenizeMeaningful(String normText) {
        Set<String> set = new HashSet<>();
        for (String w : normText.split("\\s+")) {
            if (w.length() >= 2 && !STOP_WORDS.contains(w)) {
                set.add(w);
            }
        }
        // Nếu câu quá ngắn toàn từ dừng thì giữ lại toàn bộ
        if (set.isEmpty()) {
            for (String w : normText.split("\\s+")) {
                if (!w.isEmpty()) set.add(w);
            }
        }
        return set;
    }

    private static double diceBigramSimilarity(String a, String b) {
        if (a.length() < 2 || b.length() < 2) return a.equals(b) ? 1.0 : 0.0;
        Set<String> setA = new HashSet<>();
        for (int i = 0; i < a.length() - 1; i++) setA.add(a.substring(i, i + 2));
        Set<String> setB = new HashSet<>();
        for (int i = 0; i < b.length() - 1; i++) setB.add(b.substring(i, i + 2));

        int inter = 0;
        for (String s : setA) {
            if (setB.contains(s)) inter++;
        }
        return (2.0 * inter) / (setA.size() + setB.size());
    }

    private static int levenshtein(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] curr = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            curr[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = (a.charAt(i - 1) == b.charAt(j - 1)) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[b.length()];
    }

    private String pickVariant(String answer) {
        // Cho phép dùng "||" để tạo nhiều câu trả lời ngẫu nhiên cho tự nhiên
        if (answer.contains("||")) {
            String[] parts = answer.split("\\|\\|");
            return parts[random.nextInt(parts.length)].trim();
        }
        return answer;
    }

    // =========================================================================
    // 7. GÓI KIẾN THỨC NỀN OFFLINE CÀI SẴN
    // =========================================================================

    private void initBuiltInKnowledge() {
        addBuiltIn("chao con con la ai", "Dạ con là Gemini Con 🐣 — trợ lý mini của riêng sếp! Con biết tính toán, ghi nhớ chuyện của sếp và nói chuyện giải trí kể cả khi mất mạng.");
        addBuiltIn("xin chao hello hi alo", "Dạ Gemini Con nghe đây sếp ơi! || Chào sếp, hôm nay có việc gì giao cho con không? 🐣");
        addBuiltIn("hom nay chan qua lam gi cho vui bay gio",
                "Đang chán thì sếp thử mấy kèo này xem:\n1. Làm 1 ván game hoặc đi săn Boss đổi gió\n2. Nghe 1 bản nhạc remix hoặc xem vài clip hài ngắn\n3. Đi làm bát đồ ăn ngon nạp năng lượng\n4. Hoặc thử đố toán, dạy con nói chuyện bựa cho vui nè! 😎");
        addBuiltIn("buon qua tam su an ui",
                "Có chuyện gì làm sếp buồn thế? Kể con nghe đi, con ngồi nghe sếp xả stress hết mình luôn 🐣 || Đừng buồn nữa sếp ơi, hít thở sâu, uống ngụm nước rồi từ từ gỡ từng việc một nhé!");
        addBuiltIn("tai sao bau troi co mau xanh",
                "Do hiện tượng tán xạ Rayleigh sếp ơi! Ánh sáng Mặt Trời gồm nhiều màu, khi đi qua khí quyển Trái Đất thì ánh sáng màu xanh lam có bước sóng ngắn bị các phân tử không khí tán xạ mạnh nhất ra khắp nơi, nên mắt mình nhìn lên thấy trời màu xanh 🌤️");
        addBuiltIn("tai sao nuoc bien man",
                "Vì nước mưa hòa tan muối khoáng từ đất đá trên lục địa rồi chảy theo sông đổ ra biển suốt hàng triệu năm. Khi nước biển bốc hơi thành mây, muối ở lại nên biển ngày càng mặn 🌊");
        addBuiltIn("tai sao phai ngu",
                "Ngủ giúp não bộ dọn dẹp độc tố, sắp xếp lại trí nhớ và sửa chữa cơ bắp sau một ngày hoạt động. Thức khuya nhiều dễ mệt và giảm tập trung lắm, sếp nhớ ngủ đủ giấc nha! 😴");
        addBuiltIn("ke chuyen cuoi di",
                "Vợ hỏi chồng: 'Anh ơi, giữa em và game anh chọn ai?'\nChồng trả lời: 'Tất nhiên là chọn em rồi!'\nVợ vui lắm, hỏi tiếp: 'Sao anh tốt thế?'\nChồng đáp: 'Vì game còn bật Auto được chứ vợ thì không!' 😂"
                + "|| Cô giáo hỏi: 'Em hãy đặt câu có từ đường.'\nHọc sinh đáp: 'Thưa cô, hôm nay trời nắng to quá.'\nCô giáo ngơ ngác: 'Ủa từ đường đâu?'\nHọc sinh: 'Dạ nắng quá nên đường tan mất rồi ạ!' 😂");
        addBuiltIn("doi bung qua an gi bay gio",
                "Sếp thử phở bò, cơm tấm, bún chả hoặc làm gói mì trứng xúc xích cho nhanh gọn nè! Nếu sếp có món tủ thì dặn con nhớ đi, lần sau con nhắc 🍜");
        addBuiltIn("met qua",
                "Sếp nghỉ tay 10-15 phút, uống cốc nước mát và giãn vai một chút đi, sức khỏe là quan trọng nhất đó! 💪");
        addBuiltIn("cam on con",
                "Không có gì đâu sếp! Cần gì cứ gọi con nha 🐣 || Sếp khách sáo quá, việc của con mà!");
        addBuiltIn("ngu ngon",
                "Chúc sếp ngủ thật ngon và mơ đẹp nhé! Mai dậy lại cày tiếp 🌙✨");
        addBuiltIn("con khon khong",
                "Con đang thông minh lên từng ngày nhờ sếp dạy đó! Sếp cứ hỏi toán, dặn con nhớ đồ hoặc dạy thêm bằng /day là con lên level vèo vèo 🧠");
        addBuiltIn("cach dung huong dan lenh",
                "Mấy lệnh xịn sếp dùng được ngay cả khi Offline:\n• Gõ phép tính trực tiếp (VD: 17 cộng 28 bằng mấy?)\n• Dặn nhớ (VD: Nhớ kỹ nhé, món tủ của tôi là phở bò)\n• /nho — Xem những gì con đang nhớ về sếp\n• /quen <tên> — Xóa 1 mục nhớ\n• /day câu hỏi | câu trả lời — Dạy câu mới\n• /thongke — Xem dung lượng não của con");
    }

    private void addBuiltIn(String q, String a) {
        builtInQA.add(new QAEntry(q, a));
    }

    // =========================================================================
    // 8. LƯU / TẢI DỮ LIỆU & TIỆN ÍCH CHUẨN HÓA TIẾNG VIỆT
    // =========================================================================

    private void loadAllFromStorage() {
        loadMapFromPrefs(KEY_MANUAL_QA, manualQA);
        loadMapFromPrefs(KEY_API_CACHE, apiCacheQA);

        String factStr = prefs.getString(KEY_FACTS, "");
        if (!factStr.isEmpty()) {
            try {
                JSONObject root = new JSONObject(factStr);
                Iterator<String> keys = root.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    JSONObject item = root.getJSONObject(k);
                    facts.put(k, new FactEntry(k, item.optString("label", k), item.optString("value", "")));
                }
            } catch (Exception ignored) {
            }
        }
    }

    private void loadMapFromPrefs(String prefKey, LinkedHashMap<String, QAEntry> target) {
        String jsonStr = prefs.getString(prefKey, "");
        if (jsonStr.isEmpty()) return;
        try {
            JSONObject root = new JSONObject(jsonStr);
            Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                JSONObject item = root.getJSONObject(k);
                String q = item.optString("q", k);
                String a = item.optString("a", "");
                if (!a.isEmpty()) {
                    target.put(k, new QAEntry(q, a));
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void saveMapToPrefs(String prefKey, LinkedHashMap<String, QAEntry> map) {
        try {
            JSONObject root = new JSONObject();
            for (Map.Entry<String, QAEntry> e : map.entrySet()) {
                JSONObject item = new JSONObject();
                item.put("q", e.getValue().question);
                item.put("a", e.getValue().answer);
                root.put(e.getKey(), item);
            }
            prefs.edit().putString(prefKey, root.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static String normalizeText(String input) {
        if (input == null) return "";
        String s = removeDiacritics(input.toLowerCase(Locale.ROOT));
        s = s.replaceAll("[^a-z0-9\\s]", " ");
        s = s.replaceAll("\\s+", " ").trim();
        if (s.isEmpty()) return "";

        String[] words = s.split(" ");
        StringBuilder sb = new StringBuilder();
        for (String w : words) {
            String mapped = SLANG_MAP.containsKey(w) ? SLANG_MAP.get(w) : w;
            if (sb.length() > 0) sb.append(' ');
            sb.append(mapped);
        }
        return sb.toString();
    }

    private static String removeDiacritics(String s) {
        String normalized = Normalizer.normalize(s, Normalizer.Form.NFD);
        normalized = normalized.replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
        return normalized.replace('đ', 'd').replace('Đ', 'D');
    }

    private static boolean isQuestionText(String norm) {
        return norm.contains(" gi") || norm.endsWith(" gi")
                || norm.contains("la gi") || norm.contains("bao nhieu")
                || norm.contains("o dau") || norm.contains("tai sao")
                || norm.contains("vi sao") || norm.contains("nhu the nao")
                || norm.contains("may ") || norm.endsWith(" may");
    }

    private static boolean containsWholePhrase(String text, String phrase) {
        if (phrase == null || phrase.isEmpty()) return false;
        return (" " + text + " ").contains(" " + phrase + " ");
    }

    private static String cleanTailPunctuation(String s) {
        return s.trim().replaceAll("[.!?,;:\\s]+$", "").trim();
    }

    private static String capitalizeFirst(String s) {
        if (s == null || s.isEmpty()) return "";
        return s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1);
    }
}
