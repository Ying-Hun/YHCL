package com.deepslate.yhcl;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 崩溃报告启发式分析：从 crash-report 文本里提取描述与常见故障特征，
 * 给出「可能原因 + 处理建议」。不联网，纯规则匹配。
 */
public final class CrashAnalyzer {

    private CrashAnalyzer() {}

    /** headline：报告 Description；reasons：可能原因；suggestions：处理建议 */
    public record Report(String headline, List<String> reasons, List<String> suggestions) {}

    private static final Pattern DESCRIPTION = Pattern.compile("(?m)^Description:\\s*(.+)$");
    private static final Pattern CAUSED_BY = Pattern.compile("(?m)^Caused by:\\s*(.+)$");

    public static Report analyze(String text) {
        String t = text == null ? "" : text;
        String lower = t.toLowerCase(Locale.ROOT);
        String headline = match(DESCRIPTION, t);
        if (headline == null || headline.isBlank()) headline = "游戏启动/运行过程中发生崩溃";

        LinkedHashSet<String> reasons = new LinkedHashSet<>();
        LinkedHashSet<String> suggestions = new LinkedHashSet<>();

        if (lower.contains("outofmemoryerror") || lower.contains("java heap space")) {
            reasons.add("内存不足（Java 堆溢出）");
            if (lower.contains("metaspace")) reasons.add("元空间不足（加载的 Mod 过多）");
            suggestions.add("在版本设置里调大最大内存（如 4096~8192 MB），并关闭占用内存高的程序");
            suggestions.add("减少同时安装的 Mod 数量，或排查内存泄漏的 Mod");
        }
        if (lower.contains("unsupportedclassversionerror") || lower.contains("class file version")) {
            reasons.add("Java 版本与游戏/Mod 要求不匹配");
            suggestions.add("在版本设置中切换合适的 Java（1.16.5 及以下常见 Java 8，1.17+ 用 Java 17/21）");
        }
        if (lower.contains("mixin apply failed") || lower.contains("invalidmixin")
                || lower.contains("mixin.injection") || lower.contains("mixintransformererror")) {
            reasons.add("Mixin 注入失败：Mod 之间或 Mod 与游戏版本不兼容");
            suggestions.add("逐批禁用最近安装的 Mod，定位冲突项；确认 Mod 与当前游戏版本、加载器版本匹配");
        }
        if (lower.contains("nosuchmethoderror") || lower.contains("nosuchfielderror")
                || lower.contains("classnotfoundexception") || lower.contains("noclassdeffounderror")) {
            reasons.add("缺少类/方法：Mod 与游戏版本不匹配，或缺前置 Mod");
            suggestions.add("检查 Mod 是否为对应游戏版本；补齐前置 Mod（如 Fabric API、Architectury 等）");
        }
        if (lower.contains("duplicatemodsfoundexception") || lower.contains("duplicate mod")
                || (lower.contains("already") && lower.contains("mod file"))) {
            reasons.add("存在重复/冲突的 Mod 文件");
            suggestions.add("打开 mods 目录，删除重复版本（同名 Mod 只保留一个）");
        }
        if (lower.contains("glfw error") || lower.contains("opengl") && lower.contains("error")
                || lower.contains("pixel format not accelerated") || lower.contains("failed to create window")) {
            reasons.add("图形驱动/OpenGL 初始化失败");
            suggestions.add("更新显卡驱动；笔记本切换到独立显卡运行；关闭光影或降低画质后再试");
        }
        if (lower.contains("invalid session") || lower.contains("authentication")) {
            reasons.add("登录凭据失效");
            suggestions.add("退出账户后重新登录正版账户");
        }
        if (lower.contains("mod resolution") || lower.contains("modresolutionexception")) {
            reasons.add("Mod 依赖解析失败");
            suggestions.add("查看报告里的依赖缺失项，补装对应前置 Mod 或移除冲突 Mod");
        }

        // 直接原因（异常链前几条），便于快速定位
        Matcher cm = CAUSED_BY.matcher(t);
        int n = 0;
        while (cm.find() && n < 3) {
            String c = cm.group(1).trim();
            if (!c.isEmpty()) { reasons.add("直接原因：" + shortText(c)); n++; }
        }
        if (lower.contains("java version:")) {
            Matcher jm = Pattern.compile("(?m)^\\s*Java Version:\\s*(.+)$").matcher(t);
            if (jm.find()) reasons.add("运行环境：Java " + jm.group(1).trim());
        }

        if (reasons.isEmpty()) {
            reasons.add("未识别到明确特征，可能是偶发问题或某个 Mod 的隐藏冲突");
            suggestions.add("查看崩溃报告里的 Caused by 与堆栈顶部，或先禁用最近安装的 Mod 再试");
        }
        if (suggestions.isEmpty()) {
            suggestions.add("先尝试「修复游戏文件」；仍崩溃则逐个禁用最近安装的 Mod 排查");
        }
        suggestions.add("如仍无法解决，可把崩溃报告发到交流群/论坛求助");
        return new Report(headline, new ArrayList<>(reasons), new ArrayList<>(suggestions));
    }

    private static String match(Pattern p, String text) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group(1).trim() : null;
    }

    private static String shortText(String s) {
        String x = s.replaceAll("\\s+", " ").trim();
        return x.length() > 160 ? x.substring(0, 160) + "…" : x;
    }
}
