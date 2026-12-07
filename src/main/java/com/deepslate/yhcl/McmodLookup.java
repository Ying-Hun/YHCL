package com.deepslate.yhcl;

import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 中文 → 英文搜索词：实时查询 MC百科（mcmod.cn）的中文词条，再从词条标题括号 / 词条页「相关链接」里
 * 取出英文名或 CurseForge / Modrinth 的项目 slug 作为英文搜索词。
 * <p>数据来源为 MC百科公开页面（robots.txt 允许 /s 与 /class/ 路径），不依赖第三方启动器的离线词库。
 * 结果带内存缓存；连续失败时短暂停用，避免拖慢搜索。
 */
public final class McmodLookup {

    private McmodLookup() {}

    /** 命中返回英文关键词；未收录/无外链返回 null，交给机器翻译 */
    public record Result(String english) {}

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .cookieHandler(new CookieManager())   // 复用 MCMOD_SEED，减少站点反爬命中
            .connectTimeout(Duration.ofSeconds(4))
            .build();

    private static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36";

    /** 词条页锚点：/class/{id}.html */
    private static final Pattern CLASS_LINK = Pattern.compile(
            "<a[^>]+href=\"[^\"]*/class/(\\d+)\\.html\"[^>]*>(.*?)</a>", Pattern.DOTALL);
    private static final Pattern TITLE_ATTR = Pattern.compile("title=\"([^\"]*)\"");
    private static final Pattern BRACKET_PREFIX = Pattern.compile("^(\\[[^\\]]*\\]\\s*)+");
    /** 标题中的英文括号注释 */
    private static final Pattern PAREN = Pattern.compile("\\(([^)]*)\\)");

    /** 相关链接经过 link.mcmod.cn 的 base64 跳转 */
    private static final Pattern TARGET_LINK = Pattern.compile("link\\.mcmod\\.cn/target/([A-Za-z0-9+/=_-]+)");
    private static final Pattern CF_URL = Pattern.compile(
            "https?://(?:www\\.)?curseforge\\.com/minecraft/(?:mc-mods|modpacks|texture-packs|customclass)/([^/?#\"'\\s]+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern MR_URL = Pattern.compile(
            "https?://(?:www\\.)?modrinth\\.com/(?:mod|modpack|shader|datapack|resourcepack|plugin)/([^/?#\"'\\s]+)",
            Pattern.CASE_INSENSITIVE);

    private static final Map<String, Result> CACHE = new ConcurrentHashMap<>();
    /** 未收录/无外链的短期负缓存，避免同一关键词反复请求 */
    private static final Map<String, Long> NEGATIVE = new ConcurrentHashMap<>();
    /** 磁盘缓存：常用中文词条的翻译结果，重启后依然秒回 */
    private static final java.nio.file.Path CACHE_FILE = Launcher.appDir().resolve("mcmod-cache.tsv");
    private static volatile Map<String, String> DISK;
    /** 连续失败后的冷却时间（毫秒时间戳），期间直接走机器翻译 */
    private static volatile long disabledUntil;
    /** 上次请求时间：两次 mcmod 请求至少间隔 350ms，避免触发站点频控 */
    private static long lastRequestAt;

    /**
     * 查询中文词条对应的英文搜索词。网络失败或没有外链时返回 null。
     */
    public static Result translateChinese(String query) {
        String q = query == null ? "" : query.trim();
        if (q.isEmpty() || !SearchI18n.hasChinese(q)) return null;
        long now = System.currentTimeMillis();
        if (now < disabledUntil) return null;
        Long neg = NEGATIVE.get(q);
        if (neg != null) {
            if (now < neg) return null;
            NEGATIVE.remove(q);
        }
        Result cached = CACHE.get(q);
        if (cached != null) return cached;
        String saved = disk().get(q);
        if (saved != null) {
            Result r = new Result(saved);
            CACHE.put(q, r);
            return r;
        }

        try {
            Hit hit = findBestTitle(q);
            if (hit == null) { rememberMissing(q); return null; }
            // 标题括号里通常就是英文名（如「工业时代2 (Industrial Craft 2)」），可省掉词条页请求
            String english = englishFromTitle(hit.title());
            if (english == null) {
                String page = get("https://www.mcmod.cn/class/" + hit.id() + ".html", 8);
                english = extractEnglish(page);
            }
            if (english == null || english.isBlank() || SearchI18n.hasChinese(english)) {
                rememberMissing(q);
                return null;
            }
            Result r = new Result(english);
            if (CACHE.size() > 512) CACHE.clear();
            CACHE.put(q, r);
            saveToDisk(q, english);
            return r;
        } catch (Exception e) {
            // 网络/解析异常：冷却 3 分钟，避免每次搜索都等超时
            disabledUntil = System.currentTimeMillis() + 3 * 60_000L;
            return null;
        }
    }

    private static void rememberMissing(String q) {
        long now = System.currentTimeMillis();
        if (NEGATIVE.size() > 512) NEGATIVE.clear();
        NEGATIVE.put(q, now + 5 * 60_000L);
    }

    /** 搜索命中的词条：MC百科 class id 与清洗后的标题 */
    private record Hit(String id, String title) {}

    /**
     * 在 MC百科搜索结果里挑与查询最接近的词条；找不到包含关系时返回 null。
     * 站点偶尔会返回残缺的轻量页（无结果列表），此时短暂等待后重试一次。
     */
    private static Hit findBestTitle(String query) throws Exception {
        for (int attempt = 0; attempt < 3; attempt++) {
            String html = get("https://www.mcmod.cn/s?key=" + URLEncoder.encode(query, StandardCharsets.UTF_8), 6);
            Hit hit = parseBest(query, html);
            if (hit != null) return hit;
            // 正常的「没有找到」页 / 完整页面：确实无结果，不必重试
            if (html.contains("没有找到") || html.length() >= 30000) return null;
            Thread.sleep(600L * (attempt + 1));        // 残缺页：逐步等待后重试
        }
        return null;
    }

    private static Hit parseBest(String query, String html) {
        Matcher m = CLASS_LINK.matcher(html);
        String bestTitle = null;
        String bestId = null;
        int bestScore = -1;
        while (m.find()) {
            String id = m.group(1);
            String raw = m.group(2);
            Matcher ta = TITLE_ATTR.matcher(m.group(0));
            String title = ta.find() ? ta.group(1) : raw.replaceAll("<[^>]+>", "");
            title = title.replace("&amp;", "&").replace("&quot;", "\"")
                    .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
                    .replaceAll("\\s+", " ").trim();
            if (title.isEmpty()) continue;
            int score = titleScore(query, title);
            if (score > bestScore) { bestScore = score; bestTitle = title; bestId = id; }
        }
        return bestScore > 0 ? new Hit(bestId, bestTitle) : null;
    }

    /** 标题打分：中文名完全一致 > 包含查询 > 查询包含中文名 > 全标题包含；都不满足返回 -1 */
    private static int titleScore(String query, String title) {
        String q = query.replaceAll("\\s+", "");
        String base = chineseName(title).replaceAll("\\s+", "");
        if (base.equals(q)) return 1000;
        if (base.contains(q)) return 700 - Math.min(200, base.indexOf(q));
        if (q.contains(base) && base.length() >= 2) return 600;
        if (title.replaceAll("\\s+", "").contains(q)) return 500;
        return -1;
    }

    /** 从 "[IC2] 工业时代2 (Industrial Craft 2)" 提取「工业时代2」 */
    private static String chineseName(String title) {
        String t = BRACKET_PREFIX.matcher(title).replaceFirst("").trim();
        int p = t.indexOf(" (");
        if (p > 0) t = t.substring(0, p);
        int d = t.indexOf(" - ");
        if (d > 0) t = t.substring(0, d);
        return t.trim();
    }

    /** 从标题括号里取英文名：如「工业时代2 (Industrial Craft 2)」→ industrial craft；没有则返回 null */
    private static String englishFromTitle(String title) {
        Matcher m = PAREN.matcher(title);
        String best = null;
        int bestLetters = 0;
        while (m.find()) {
            String g = m.group(1).trim();
            if (g.isEmpty()) continue;
            boolean ascii = true, hasLetter = false;
            for (int i = 0; i < g.length(); i++) {
                char c = g.charAt(i);
                if (c > 127) { ascii = false; break; }
                if (Character.isLetter(c)) hasLetter = true;
            }
            if (!ascii || !hasLetter) continue;
            int letters = 0;
            for (int i = 0; i < g.length(); i++) if (Character.isLetter(g.charAt(i))) letters++;
            if (letters > bestLetters) { bestLetters = letters; best = g; }
        }
        if (best == null) return null;
        String words = wordsFromSlug(best);
        return words.isBlank() ? null : words;
    }

    /** 解析词条页「相关链接」：优先 Modrinth，其次 CurseForge，slug 换成空格分隔的英文词 */
    private static String extractEnglish(String html) {
        String mr = null, cf = null;
        Matcher tm = TARGET_LINK.matcher(html);
        while (tm.find() && (mr == null || cf == null)) {
            String url = decodeTarget(tm.group(1));
            if (url == null) continue;
            if (mr == null) {
                Matcher mm = MR_URL.matcher(url);
                if (mm.find()) mr = mm.group(1);
            }
            if (cf == null) {
                Matcher cm = CF_URL.matcher(url);
                if (cm.find()) cf = cm.group(1);
            }
        }
        String slug = mr != null ? mr : cf;
        if (slug == null) return null;
        return wordsFromSlug(slug);
    }

    private static String decodeTarget(String b64) {
        String s = b64.replace('-', '+').replace('_', '/');
        int pad = s.length() % 4;
        if (pad == 2) s += "==";
        else if (pad == 3) s += "=";
        try {
            return new String(Base64.getDecoder().decode(s), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    /** slug / 英文名 → 搜索词：去掉纯数字与常见虚词 */
    private static String wordsFromSlug(String slug) {
        LinkedHashSet<String> words = new LinkedHashSet<>();
        for (String w : slug.toLowerCase(Locale.ROOT).replace('-', ' ').replace('_', ' ').split("\\s+")) {
            if (w.isEmpty() || w.chars().allMatch(Character::isDigit)) continue;
            if (w.equals("the") || w.equals("of") || w.equals("a") || w.equals("mod")) continue;
            words.add(w);
        }
        return String.join(" ", words);
    }

    /** 读取磁盘缓存（key\tenglish 每行一条），失败返回空表 */
    private static Map<String, String> disk() {
        Map<String, String> d = DISK;
        if (d != null) return d;
        synchronized (McmodLookup.class) {
            if (DISK != null) return DISK;
            Map<String, String> map = new ConcurrentHashMap<>();
            try {
                if (java.nio.file.Files.exists(CACHE_FILE)) {
                    for (String line : java.nio.file.Files.readAllLines(CACHE_FILE, StandardCharsets.UTF_8)) {
                        int tab = line.indexOf('\t');
                        if (tab > 0) map.put(line.substring(0, tab), line.substring(tab + 1));
                    }
                }
            } catch (Exception ignored) { }
            DISK = map;
            return DISK;
        }
    }

    private static void saveToDisk(String query, String english) {
        try {
            disk().put(query, english);
            java.nio.file.Files.createDirectories(CACHE_FILE.getParent());
            synchronized (McmodLookup.class) {
                java.nio.file.Files.writeString(CACHE_FILE,
                        query + "\t" + english + System.lineSeparator(),
                        StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE,
                        java.nio.file.StandardOpenOption.APPEND);
            }
        } catch (Exception ignored) { }
    }

    private static String get(String url, int timeoutSec) throws Exception {
        pace();
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(timeoutSec))
                .header("User-Agent", UA)
                .header("Accept-Language", "zh-CN,zh;q=0.9")
                .header("Referer", "https://www.mcmod.cn/")
                .GET().build();
        HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() != 200) throw new IllegalStateException("mcmod HTTP " + resp.statusCode());
        return resp.body();
    }

    /** 请求节流：两次 mcmod 请求之间至少间隔 350ms */
    private static synchronized void pace() throws InterruptedException {
        long now = System.currentTimeMillis();
        long wait = lastRequestAt + 350 - now;
        if (wait > 0) Thread.sleep(wait);
        lastRequestAt = System.currentTimeMillis();
    }
}
