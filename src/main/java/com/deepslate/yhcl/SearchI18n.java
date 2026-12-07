package com.deepslate.yhcl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 下载模块搜索的跨语言辅助：中文 ↔ 英文 ↔ 拼音互相转换后再交给搜索接口。
 * 术语优先用内置词表（Minecraft 常用词更准），其余走网络翻译：
 * MyMemory 免费接口（国内可直连）→ Google 免 key 接口；结果带内存缓存，避免重复请求。
 */
public final class SearchI18n {

    private SearchI18n() {}

    /** 一次搜索的查询计划：queries 按优先级排列（第一条为主查询，第二条用于跨语言补充）；note 为给用户看的翻译说明 */
    public record Plan(List<String> queries, String note) {}

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(3))
            .build();

    /** 翻译结果缓存（key = 目标语言 + 原文），容量上限 512，超限整体清空 */
    private static final Map<String, String> CACHE = new ConcurrentHashMap<>();

    /* ================= 对外入口 ================= */

    /** 异步生成查询计划（真正的网络请求在后台线程完成，不阻塞 UI） */
    public static CompletableFuture<Plan> planAsync(String raw) {
        return CompletableFuture.supplyAsync(() -> plan(raw));
    }

    /** 是否包含中日韩字符 */
    public static boolean hasChinese(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 0x4E00 && c <= 0x9FFF) || (c >= 0x3400 && c <= 0x4DBF)) return true;
        }
        return false;
    }

    /* ================= 查询计划 ================= */

    private static Plan plan(String raw) {
        String q = raw == null ? "" : raw.trim();
        if (q.isEmpty() || "*".equals(q)) return new Plan(List.of(""), "");
        if (q.length() > 60) q = q.substring(0, 60);

        LinkedHashMap<String, Boolean> queries = new LinkedHashMap<>();   // 有序去重（忽略大小写）
        String note = "";

        boolean zhInput = hasChinese(q);
        if (zhInput) {
            // 中文 → 英文：完全一致的常用词 → PCL2 的 MC百科词库 → 网络翻译 → 词库模糊匹配
            String en = null;
            String src = "";
            Term exact = lookupTermExact(q);
            if (exact != null) en = exact.primaryEn();
            if (en == null) {
                McmodLookup.Result db = McmodLookup.translateChinese(q);
                if (db != null) { en = db.english(); src = "（MC百科）"; }
            }
            if (en == null) en = translateCached(q, "en");
            if (en == null || en.isBlank() || hasChinese(en)) {
                Term hit = lookupTerm(q);
                if (hit != null) en = hit.primaryEn();
            }
            if (en != null && !en.isBlank() && !hasChinese(en)) {
                add(queries, en);
                if (!equalsIgnoreCase(en, q)) note = q + " → " + en + src;
            }
            add(queries, q);   // 原文也查一次：中文标题项目可能直接命中
        } else {
            add(queries, q);   // 英文/拼音原样作为主查询（接口原生匹配）
            Term hit = lookupTerm(q);
            if (hit != null) {
                String en = hit.primaryEn();
                boolean isPinyin = true;
                for (String e : hit.ens) if (e.trim().equalsIgnoreCase(q)) { isPinyin = false; break; }
                if (isPinyin && !equalsIgnoreCase(en, q)) {
                    // 拼音 → 英文（jixie → mechanical）
                    queries.clear();
                    add(queries, en);
                    note = q + " → " + en;
                }
                add(queries, hit.zh);   // 中文词条：再查一遍中文，命中中文标题的项目
            } else {
                // 英文 → 中文：找中文标题的项目（结果会按“标题/简介含中文”过滤后再合并）
                String zh = cleanZhTranslation(translateCached(q, "zh-Hans"));
                if (zh != null && hasChinese(zh)) {
                    add(queries, zh);
                    if (note.isBlank()) note = q + " → " + zh;
                }
            }
        }

        List<String> out = new ArrayList<>();
        for (String s : queries.keySet()) {
            if (out.size() >= 2) break;
            if (s != null && !s.isBlank()) out.add(s.trim());
        }
        if (out.isEmpty()) out.add(q);
        return new Plan(out, note);
    }

    private static void add(LinkedHashMap<String, Boolean> map, String s) {
        if (s == null || s.isBlank()) return;
        for (String k : map.keySet()) if (equalsIgnoreCase(k, s)) return;
        map.put(s, Boolean.TRUE);
    }

    private static boolean equalsIgnoreCase(String a, String b) {
        return a != null && b != null && a.equalsIgnoreCase(b);
    }

    /* ================= 本地词表（中/英/拼音） ================= */

    private static final class Term {
        final String zh;
        final List<String> ens;   // 第一个是首选搜索词
        final List<String> pys;

        Term(String zh, String en, String py) {
            this.zh = zh;
            this.ens = List.of(en.split(","));
            List<String> p = new ArrayList<>();
            p.add(py);
            this.pys = p;
        }

        String primaryEn() { return ens.get(0).trim(); }
    }

    /** 词表：中文|英文（逗号分隔，首个为搜索首选）|拼音 */
    private static final String[] DICT_SRC = {
            "工业|industrial,industry|gongye",
            "机械|mechanical,machine|jixie",
            "机械动力|create|jixiedongli",
            "科技|technology,tech|keji",
            "魔法|magic|mofa",
            "冒险|adventure|maoxian",
            "生存|survival|shengcun",
            "建筑|building,build|jianzhu",
            "家具|furniture,furnish|jiaju",
            "食物|food|shiwu",
            "农业|farming,agriculture|nongye",
            "生物|mob,creature,entity|shengwu",
            "怪物|mob,monster|guaiwu",
            "武器|weapon,combat|wuqi",
            "工具|tool,equipment|gongju",
            "装备|equipment,armor|zhuangbei",
            "盔甲|armor|kuijia",
            "附魔|enchantment,enchant|fumo",
            "药水|potion|yaoshui",
            "存储|storage|chuncun",
            "能源|energy,power|nengyuan",
            "电力|electricity,power|dianli",
            "管道|pipe|guandao",
            "自动化|automation,automated|zidonghua",
            "传送|teleport,portal|chuansong",
            "传送门|portal|chuansongmen",
            "地图|map|ditu",
            "小地图|minimap|xiaoditu",
            "背包|inventory,backpack|beibao",
            "界面|interface,ui|jiemian",
            "优化|optimization,performance|youhua",
            "性能|performance,fps|xingneng",
            "光影|shader,shaders|guangying",
            "光影包|shader pack|guangyingbao",
            "材质|texture,resource pack|caizhi",
            "材质包|resource pack,texture pack|caizhibao",
            "整合包|modpack,mod pack|zhenghebao",
            "模组|mod,mods|mozu",
            "插件|plugin|chajian",
            "数据包|datapack,data pack|shujubao",
            "服务器|server|fuwuqi",
            "多人|multiplayer|duoren",
            "客户端|client|kehuduan",
            "声音|sound,audio|shengyin",
            "音效|sound effect|yinxiao",
            "音乐|music|yinyue",
            "渲染|render,rendering|xuanran",
            "动画|animation|donghua",
            "世界|world|shijie",
            "维度|dimension|weidu",
            "下界|nether|xiajie",
            "末地|the end|modi",
            "村庄|village|chunzhuang",
            "村民|villager|cunmin",
            "交易|trade,trading|jiaoyi",
            "钓鱼|fishing|diaoyu",
            "烹饪|cooking,cook|pengren",
            "作物|crop|zuowu",
            "矿石|ore|kuangshi",
            "矿物|mineral,ore|kuangwu",
            "钻石|diamond|zuanshi",
            "红石|redstone|hongshi",
            "命令|command|mingling",
            "合成|crafting,recipe|hecheng",
            "配方|recipe|peifang",
            "战利品|loot|zhanlipin",
            "任务|quest,mission|renwu",
            "成就|advancement,achievement|chengjiu",
            "天气|weather|tianqi",
            "视角|camera,perspective|shijiao",
            "快捷|shortcut,keybind|kuaijie",
            "矿车|minecart|kuangche",
            "鞘翅|elytra|qiaochi",
            "皮肤|skin|pifu",
            "披风|cape|pifeng",
            "字体|font|ziti",
            "生物群系|biome|shengwuqunxi",
            "遗迹|structure,ruins|yiji",
            "地牢|dungeon|dilao",
            "塔|tower|ta",
            "火箭|rocket|huojian",
            "太空|space|taikong",
            "汽车|car,vehicle|qiche",
            "飞机|plane,aircraft|feiji",
            "枪|gun|qiang",
            "炸弹|bomb,explosive|zhadan",
            "核能|nuclear|heneng",
            "发电机|generator|fadianji",
            "太阳能|solar|taiyangneng",
            "电线|cable,wire|dianxian",
            "机器|machine|jiqi",
            "机器人|robot|jiqiren",
            "无人机|drone|wurenji",
            "鼠标|mouse|shubiao",
            "键盘|keyboard|jianpan",
            "汉化|chinese translation|hanhua",
            "翻译|translation,translate|fanyi",
            "下界合金|netherite|xiajiehejin",
            "潜影盒|shulker box,shulker|qianyinghe",
            "刷怪笼|spawner,mob spawner|shaguailong",
            "拔刀剑|slashblade,katana|badajian",
            "匠魂|tinkers construct,tinkers|jianghun",
            "植物魔法|botania|zhiwumofa",
            "通用机械|mekanism|tongyongjixie",
            "等价交换|projecte,equivalent exchange|dengjiajiaohuan",
            "星辉魔法|astral sorcery|xinghuimofa",
            "无尽贪婪|avaritia|wujintanlan",
            "神秘时代|thaumcraft|shenmishidai",
            "热力膨胀|thermal expansion|relipengzhang",
    };

    private static volatile List<Term> terms;

    private static List<Term> terms() {
        List<Term> t = terms;
        if (t != null) return t;
        synchronized (SearchI18n.class) {
            if (terms != null) return terms;
            List<Term> list = new ArrayList<>();
            for (String src : DICT_SRC) {
                String[] p = src.split("\\|");
                if (p.length >= 3) list.add(new Term(p[0], p[1], p[2].toLowerCase(Locale.ROOT)));
            }
            terms = list;
            return terms;
        }
    }

    /** 精确匹配词条：中文原文、英文单词、拼音（忽略空格与大小写） */
    private static Term lookupTerm(String q) {
        String s = q.trim();
        if (s.isEmpty()) return null;
        String compact = s.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
        Term best = null;
        int bestLen = 0;
        for (Term t : terms()) {
            boolean hit = false;
            if (hasChinese(s)) {
                // 中文输入可能带修饰词：取命中的最长词条
                if (t.zh.length() > bestLen && s.contains(t.zh)) { hit = true; bestLen = t.zh.length(); }
            } else {
                if (t.pys.contains(compact)) hit = true;
                else for (String en : t.ens) if (en.trim().equalsIgnoreCase(s)) { hit = true; break; }
            }
            if (hit) best = t;
        }
        return best;
    }

    /** 中文与词条完全一致（避免「工业时代2」被「工业」抢先匹配） */
    private static Term lookupTermExact(String q) {
        String s = q.trim();
        for (Term t : terms()) if (t.zh.equals(s)) return t;
        return null;
    }

    /* ================= 翻译实现 ================= */

    /** 带缓存的翻译：目标语言 to = en / zh-Hans；失败返回 null（不缓存失败，下次搜索可重试） */
    private static String translateCached(String text, String to) {
        String key = to + "\u0000" + text;
        String c = CACHE.get(key);
        if (c != null) return c;
        String r = null;
        try { r = myMemoryTranslate(text, to); } catch (Exception ignored) { }
        if (r == null || r.isBlank()) {
            try { r = googleTranslate(text, to); } catch (Exception ignored) { }
        }
        if (r != null && !r.isBlank()) {
            String v = r.trim();
            if (CACHE.size() > 512) CACHE.clear();
            CACHE.put(key, v);
            return v;
        }
        return null;
    }

    /** MyMemory 免费翻译接口（国内可直连，无需 key）：中文 ↔ 英文 */
    private static String myMemoryTranslate(String text, String to) throws Exception {
        String langpair = to.startsWith("zh") ? "en-US|zh-CN" : "zh-CN|en-US";
        String url = "https://api.mymemory.translated.net/get?q=" + URLEncoder.encode(text, StandardCharsets.UTF_8)
                + "&langpair=" + URLEncoder.encode(langpair, StandardCharsets.UTF_8);
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(4))
                .header("User-Agent", "Mozilla/5.0 YHCL/" + Launcher.VERSION)
                .GET().build();
        HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() != 200) return null;
        JsonNode root = MAPPER.readTree(resp.body());
        if (root.path("quotaFinished").asBoolean(false)) return null;
        String tr = unescapeHtml(root.path("responseData").path("translatedText").asText("")).trim();
        if (tr.isEmpty() || tr.equalsIgnoreCase(text)) return null;
        if (tr.contains("MYMEMORY WARNING") || tr.contains("QUERY LENGTH LIMIT")) return null;
        return tr;
    }

    /** 清洗英译中的结果：去掉 HTML 与词性标记，只保留第一个分号前的释义 */
    private static String cleanZhTranslation(String s) {
        if (s == null) return null;
        String t = unescapeHtml(s).replaceAll("<[^>]+>", " ").trim();
        t = t.replaceAll("^(?:(?:n|v|vt|vi|adj|adv|prep|pron|conj|int|num|art|aux|abbr)\\.\\s*)+", "");
        int cut = t.length();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == ';' || c == '；') { cut = i; break; }
        }
        t = t.substring(0, cut).trim();
        return t.isEmpty() ? null : t;
    }

    private static String unescapeHtml(String s) {
        return s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
                .replace("&nbsp;", " ");
    }

    private static String googleTranslate(String text, String to) throws Exception {
        String url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl="
                + URLEncoder.encode(to, StandardCharsets.UTF_8)
                + "&dt=t&q=" + URLEncoder.encode(text, StandardCharsets.UTF_8);
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(3))
                .header("User-Agent", "Mozilla/5.0 YHCL/" + Launcher.VERSION)
                .GET().build();
        HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() != 200) return null;
        JsonNode arr = MAPPER.readTree(resp.body());
        if (!arr.isArray() || arr.isEmpty() || !arr.get(0).isArray()) return null;
        StringBuilder sb = new StringBuilder();
        for (JsonNode seg : arr.get(0)) if (seg.isArray() && !seg.isEmpty()) sb.append(seg.get(0).asText(""));
        return sb.length() == 0 ? null : sb.toString();
    }
}
