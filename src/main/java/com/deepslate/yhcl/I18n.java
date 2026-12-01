package com.deepslate.yhcl;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 极简多语言：以中文原文为 key，en/ja 语言包为 JSON 资源（/i18n/&lt;code&gt;.json）。
 * zh 或未命中直接返回原文；语言选择存 config 的 uiLang，UI 构建前加载、切换后重启生效。
 */
public final class I18n {

    private static final ObjectMapper M = new ObjectMapper();
    private static String lang = "zh";
    private static Map<String, String> dict = Map.of();

    private I18n() {}

    /** 加载语言包（UI 构建前与切换语言时调用；zh 无需资源文件） */
    public static synchronized void load(String code) {
        lang = code == null || code.isBlank() ? "zh" : code;
        if ("zh".equals(lang)) {
            dict = Map.of();
            return;
        }
        try (InputStream in = I18n.class.getResourceAsStream("/i18n/" + lang + ".json")) {
            if (in == null) {
                dict = Map.of();
                return;
            }
            @SuppressWarnings("unchecked")
            Map<String, String> m = M.readValue(in, M.getTypeFactory()
                    .constructMapType(LinkedHashMap.class, String.class, String.class));
            dict = m;
        } catch (Exception e) {
            dict = Map.of();   // 语言包缺失/损坏：回退中文原文
        }
    }

    /** 翻译：中文原文即 key；zh、语言包缺失或未命中时返回原文 */
    public static synchronized String t(String zh) {
        if (zh == null || dict.isEmpty()) return zh;
        String v = dict.get(zh);
        return v == null || v.isBlank() ? zh : v;
    }

    /** 当前语言代码：zh | en | ja */
    public static synchronized String lang() {
        return lang;
    }

    /** 当前语言包是否已包含该译文（漏翻诊断过滤：已翻译的外语文本不再误记为 miss） */
    public static synchronized boolean knownValue(String s) {
        return s != null && dict.containsValue(s);
    }
}
