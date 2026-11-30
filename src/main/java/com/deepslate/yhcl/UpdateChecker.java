package com.deepslate.yhcl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 启动器自更新检查：Gitee 优先、GitHub 回退，读 Releases（404 再退 Tags）拿最新版本号并比对。
 * 只负责取回与比较，下载与替换由调用方处理。
 */
public final class UpdateChecker {

    private UpdateChecker() {}

    /**
     * 最新版本信息：tag=最新版本号（如 v0.1.4），pageUrl=该版本的发布页，assetUrl=安装包直链
     * （Tags 源或未发布可执行文件时为 null），source=数据源名（Gitee / GitHub）
     */
    public record Latest(String tag, String pageUrl, String assetUrl, String source) {}

    private static final String[][] SOURCES = {
            {"https://gitee.com/api/v5/repos/Ying_Hun/YHCL", "https://gitee.com/Ying_Hun/YHCL", "Gitee"},
            {"https://api.github.com/repos/Ying-Hun/YHCL", "https://github.com/Ying-Hun/YHCL", "GitHub"},
    };

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    /** 两个源并行查询的总等待上限：GitHub 在国内常连不上，不能让它把手动检查拖到几十秒 */
    private static final long TOTAL_WAIT_MS = 12000;

    /**
     * 检查更新：返回比 current 更新的版本信息；已是最新（或最新不比当前新）返回 null；
     * 所有源都取不到时抛出最后一次异常，由调用方提示「检查失败」。
     *
     * @param current 当前版本号，形如 "0.1.3beta"——比较只看数字段，0.1.3 与 0.1.3beta 视为同版本
     */
    public static Latest check(String current) throws Exception {
        List<CompletableFuture<Latest>> futures = new ArrayList<>();
        for (String[] src : SOURCES) {
            final String api = src[0], page = src[1], name = src[2];
            futures.add(CompletableFuture.supplyAsync(() -> {
                try {
                    return fetch(api, page, name);
                } catch (Exception e) {
                    throw new CompletionException(e);
                }
            }));
        }
        Latest best = null;
        Exception last = null;
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TOTAL_WAIT_MS);
        for (CompletableFuture<Latest> f : futures) {
            long remainMs = Math.max(1, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
            try {
                Latest l = f.get(remainMs, TimeUnit.MILLISECONDS);
                // 两个源都查完再比：Gitee 发布晚于 GitHub 时也能发现新版
                if (l != null && (best == null || isNewer(best.tag(), l.tag()))) best = l;
            } catch (ExecutionException ee) {
                Throwable cause = ee.getCause();
                last = cause instanceof Exception ? (Exception) cause : ee;
                f.cancel(true);
            } catch (Exception e) {   // 超时/中断：放弃该源
                last = e;
                f.cancel(true);
            }
        }
        if (best != null) return isNewer(current, best.tag()) ? best : null;
        if (last != null) throw last;
        return null;
    }

    /** 从单个源取最新版本：先 releases/latest，取不到再退 tags 里版本号最大的一条 */
    private static Latest fetch(String apiBase, String pageBase, String source) throws Exception {
        try {
            JsonNode r = getJson(apiBase + "/releases/latest");
            String tag = r.path("tag_name").asText("");
            if (!tag.isEmpty()) {
                // Gitee 的 release 响应没有 html_url 字段，直接按 tag 拼版本页，别退成列表页
                String page = r.path("html_url").asText("");
                if (page.isBlank()) page = pageBase + "/releases/tag/" + tag;
                String asset = null;
                for (JsonNode a : r.path("assets")) {
                    String n = a.path("name").asText("").toLowerCase();
                    if (n.endsWith(".exe") || n.endsWith(".jar")) {   // 发布物是 YHCL.exe，不是 jar
                        String url = a.path("browser_download_url").asText("");
                        if (!url.isBlank()) asset = url;
                        break;
                    }
                }
                return new Latest(tag, page, asset, source);
            }
        } catch (Exception ignored) {
            // releases 不存在（404）/ 无 html_url / 网络错误 → 退回 tags
        }
        String best = newestTag(getJson(apiBase + "/tags?per_page=100"));
        if (best != null) return new Latest(best, pageBase + "/releases/tag/" + best, null, source);
        return null;   // 该源既无 release 也无 tag
    }

    /** tags 接口不保证按版本排序，取全部后挑版本号最大的一条 */
    private static String newestTag(JsonNode tags) {
        String best = null;
        if (tags != null && tags.isArray()) {
            for (JsonNode t : tags) {
                String name = t.path("name").asText("");
                if (name.isEmpty()) continue;
                if (best == null || isNewer(best, name)) best = name;
            }
        }
        return best;
    }

    private static JsonNode getJson(String url) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("User-Agent", "YHCL-Updater")   // GitHub API 强制要求 UA，缺了 403
                .header("Accept", "application/json")
                .GET().build();
        HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() / 100 != 2)
            throw new java.io.IOException("HTTP " + resp.statusCode() + "：" + url);
        return MAPPER.readTree(resp.body());
    }

    /** latest 是否比 current 新：数字段逐段比较，长度不等补 0；全相等视为同版本 */
    public static boolean isNewer(String current, String latest) {
        List<BigInteger> a = nums(current), b = nums(latest);
        int n = Math.max(a.size(), b.size());
        for (int i = 0; i < n; i++) {
            BigInteger x = i < a.size() ? a.get(i) : BigInteger.ZERO;
            BigInteger y = i < b.size() ? b.get(i) : BigInteger.ZERO;
            int c = y.compareTo(x);
            if (c > 0) return true;
            if (c < 0) return false;
        }
        return false;
    }

    private static final Pattern DIGITS = Pattern.compile("\\d+");

    /** 提取字符串里的全部数字段（"v0.1.4beta" → {0,1,4}）；用 BigInteger 防超长数字溢出 */
    private static List<BigInteger> nums(String v) {
        List<BigInteger> l = new ArrayList<>();
        Matcher m = DIGITS.matcher(v == null ? "" : v);
        while (m.find()) l.add(new BigInteger(m.group()));
        return l;
    }
}
