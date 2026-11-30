package com.deepslate.yhcl;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 崩溃一键诊断：读最近的 crash-report（没有则退回 latest.log 尾部），
 * 按规则库匹配成「人话结论 + 建议」。纯逻辑无 UI，线程与展示由调用方负责。
 */
public final class CrashDiagnosis {

    private CrashDiagnosis() {}

    /** 一条诊断结论：原因 + 建议（建议可为 null） */
    public record Finding(String icon, String cause, String advice) {}

    /** 诊断结果：依据文件名 + 结论列表 */
    public record Result(String source, List<Finding> findings) {}

    /** 找最近的 latest.log（全局 → 各版本隔离目录），返回路径；没有返回 null */
    public static String findLatestLog(Path gameDir) {
        List<Path> dirs = new ArrayList<>();
        Path global = gameDir.resolve("logs");
        if (Files.isDirectory(global)) dirs.add(global);
        Path vers = gameDir.resolve("versions");
        if (Files.isDirectory(vers)) {
            try (var s = Files.list(vers)) {
                s.filter(Files::isDirectory).forEach(v -> {
                    Path d = v.resolve("logs");
                    if (Files.isDirectory(d)) dirs.add(d);
                });
            } catch (IOException ignored) { }
        }
        Path best = null;
        long bestTime = 0;
        for (Path d : dirs) {
            Path f = d.resolve("latest.log");
            if (Files.isRegularFile(f)) {
                long t = f.toFile().lastModified();
                if (t > bestTime) { bestTime = t; best = f; }
            }
        }
        return best == null ? null : best.toString();
    }

    /**
     * 主入口。crashPath 可空（空则自动退回 latest.log）。
     * 依据文件：crash-report 优先（信息最全），日志兜底（闪退无报告的场景）。
     */
    public static Result diagnose(Path gameDir, String crashPath) {
        String src = "";
        String text = "";
        if (crashPath != null && !crashPath.isBlank()) {
            Path p = Path.of(crashPath);
            if (Files.isRegularFile(p)) {
                src = p.getFileName().toString();
                text = readTail(p, 512 * 1024);
            }
        }
        if (text.isEmpty()) {
            String log = findLatestLog(gameDir);
            if (log != null) {
                src = "logs/latest.log";
                text = readTail(Path.of(log), 512 * 1024);
            }
        }
        if (text.isEmpty()) {
            return new Result("", List.of(new Finding("ℹ️",
                    "没有找到崩溃报告或游戏日志",
                    "游戏可能从未崩溃过，或日志已被清理；若刚闪退过，先复现一次再点诊断")));
        }
        List<Finding> out = new ArrayList<>();
        matchRules(text, out);
        if (out.isEmpty()) {
            out.add(new Finding("⚠️", "没有匹配到已知崩溃模式",
                    "把崩溃报告发给开发者进一步分析（日志页「打开游戏目录」→ crash-reports）"));
        }
        return new Result(src, out);
    }

    /** 读文件尾部（日志可能很大，只取最后 maxBytes 字节） */
    private static String readTail(Path p, int maxBytes) {
        try {
            byte[] all = Files.readAllBytes(p);
            if (all.length <= maxBytes) return new String(all, StandardCharsets.UTF_8);
            return new String(all, all.length - maxBytes, maxBytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private static void add(List<Finding> out, String icon, String cause, String advice) {
        for (Finding f : out) if (f.cause().equals(cause)) return;   // 去重
        out.add(new Finding(icon, cause, advice));
    }

    /** 规则库：先具体后通用；contains 匹配崩溃报告/日志文本 */
    private static void matchRules(String t, List<Finding> out) {
        // —— 内存 ——
        if (t.contains("OutOfMemoryError") || t.contains("Java heap space"))
            add(out, "❌", "游戏内存不足（OutOfMemoryError）",
                    "设置 → 内存管理把最大内存调大（整合包建议 4GB+）");
        if (t.contains("Could not create the Java Virtual Machine")
                || t.contains("Could not reserve enough space"))
            add(out, "❌", "Java 虚拟机启动失败（内存分配不足）",
                    "调小内存分配，或检查自定义 JVM 参数是否互相冲突");

        // —— Java 版本 ——
        if (t.contains("UnsupportedClassVersionError"))
            add(out, "❌", "Java 版本与游戏不匹配",
                    "旧版本（≤1.16.5）用 Java 8/17，新版本用 17/21；在版本独立设置里切换 Java");
        if (t.contains("InaccessibleObjectException") || t.contains("Unable to make field")
                || (t.contains("sun.misc.Unsafe") && t.contains("IllegalAccess")))
            add(out, "❌", "新版 Java 访问受限（运行旧版 LWJGL/Forge 时常见）",
                    "保持「禁用 LWJGL Unsafe Agent」不勾选；或给该版本换 Java 8/17");

        // —— Mod / 加载器 ——
        if (t.contains("Mixin") && (t.contains("apply failed") || t.contains("Critical injection failure")
                || t.contains("MixinTargetAlreadyLoadedException")))
            add(out, "❌", "Mod 混入（Mixin）冲突",
                    "按 mods 安装时间倒序逐个移出排查，最近装的最可疑");
        if (t.contains("ModResolutionException") || t.contains("Mod resolution failed")
                || t.contains("Incompatible mod set") || t.contains("depends on mod"))
            add(out, "❌", "Mod 依赖缺失或版本冲突",
                    "按报错补齐前置 Mod，或把不兼容的 Mod 移出 mods 文件夹");
        if (t.contains("NoClassDefFoundError") || t.contains("ClassNotFoundException")) {
            String cls = extractClass(t);
            add(out, "❌", cls != null ? "运行时缺少类：" + cls
                            : "运行时缺少类（Mod/加载器依赖不全）",
                    "多为 Mod 缺前置依赖或加载器不匹配，检查 mods 与 Forge/Fabric 版本");
        }
        if (t.contains("NoSuchMethodError") || t.contains("NoSuchFieldError"))
            add(out, "❌", "Mod 与游戏/加载器版本不匹配",
                    "确认该 Mod 支持当前游戏版本与加载器，不匹配的移除");
        if (t.contains("TweakClass") || t.contains("LaunchWrapper") || t.contains("tweakClass"))
            add(out, "⚠️", "旧版 Forge 启动链异常",
                    "确认「禁用 Java Launch Wrapper」未勾选；Forge 版本要与游戏版本对应");

        // —— 显卡 / 原生库 ——
        if (t.contains("GLFW error") || t.contains("Pixel format not accelerated")
                || t.contains("OpenGL") && (t.contains("not supported") || t.contains("failed")))
            add(out, "❌", "显卡/驱动问题（OpenGL 初始化失败）",
                    "更新显卡驱动；笔记本勾选「使用高性能显卡」");
        if (t.contains("UnsatisfiedLinkError") || t.contains("no lwjgl")
                || t.contains("Can't load AMD 64-bit"))
            add(out, "❌", "原生库（LWJGL）加载失败",
                    "杀毒软件可能隔离了文件；重新安装该版本，或切换 Java 试试");

        // —— JVM 本体 ——
        if (t.contains("A fatal error has been detected") || t.contains("hs_err_pid"))
            add(out, "❌", "JVM 本体崩溃（驱动/硬件层）",
                    "更新显卡驱动；若频繁出现，检查内存稳定性");

        // —— 文件缺失 ——
        if (t.contains("NoSuchFileException") || t.contains("FileNotFoundException")) {
            if (t.contains(".json"))
                add(out, "❌", "版本定义文件（.json）缺失",
                        "该版本已损坏：删除后重新安装");
            else if (t.contains(".jar"))
                add(out, "❌", "游戏/库文件（.jar）缺失",
                        "在版本页重新校验或重装该版本");
        }

        // —— 登录 ——
        if (t.contains("Invalid session") || t.contains("authentication servers down")
                || t.contains("Unauthorized") || t.contains("401"))
            add(out, "⚠️", "登录会话失效",
                    "重新登录账户；离线模式检查用户名是否被占用");
    }

    /** 从 NoClassDefFoundError/ClassNotFoundException 行里提取类名 */
    private static String extractClass(String t) {
        Matcher m = Pattern.compile("(?:NoClassDefFoundError|ClassNotFoundException)\\s*:\\s*([\\w.$/]+)")
                .matcher(t);
        if (m.find()) return m.group(1).replace('/', '.');
        return null;
    }
}
