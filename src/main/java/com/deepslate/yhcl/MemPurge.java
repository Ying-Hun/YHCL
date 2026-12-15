package com.deepslate.yhcl;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalTime;
import java.util.List;

/**
 * 内存优化（与 PCL2 百宝箱一致）：清空 Windows 待机缓存（任务管理器「内存 → 已缓存」）
 * 并修剪系统缓存工作集。
 * <p>
 * 这些操作需要管理员权限（普通权限下 NtSetSystemInformation 返回 0xC0000061、
 * SetSystemFileCacheSize 返回 Access Denied），因此由主进程通过 ShellExecuteEx("runas")
 * 以管理员身份重启 YHCL.exe（--purge-memory），由 SFX 外壳转交给本类的 {@link #main}，
 * 清理完把结果写进临时文件回传。
 */
public final class MemPurge {

    private MemPurge() {
    }

    /** SystemMemoryListInformation */
    private static final int SYSTEM_MEMORY_LIST_INFORMATION = 80;
    /** MemoryPurgeStandbyList */
    private static final int MEMORY_PURGE_STANDBY_LIST = 4;

    /** 提权入口参数：stub 收到后不启动界面，直接跑清理 */
    public static final String ARG = "--purge-memory";

    /* ==================== 供界面调用 ==================== */

    /** 当前待机缓存大小（MB，即任务管理器里的「已缓存」主体）；读取失败返回 -1 */
    public static long standbyMB() {
        try {
            SYS_MEM_LIST info = new SYS_MEM_LIST();
            IntByReference ret = new IntByReference();
            int status = NtdllLib.INSTANCE.NtQuerySystemInformation(
                    SYSTEM_MEMORY_LIST_INFORMATION, info, info.size(), ret);
            if (status != 0) return -1;
            info.read();
            long pages = 0;
            for (long v : info.PageCountByPriority) pages += v;
            return pages / 256;   // 4KB 页 → MB
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 清空待机缓存 + 修剪系统缓存工作集（需管理员），至少一步成功返回 true */
    public static boolean purge() {
        enablePrivilege("SeProfileSingleProcessPrivilege");
        enablePrivilege("SeIncreaseQuotaPrivilege");
        int nt = 1;
        try {
            com.sun.jna.Memory arg = new com.sun.jna.Memory(4);
            arg.setInt(0, MEMORY_PURGE_STANDBY_LIST);
            nt = NtdllLib.INSTANCE.NtSetSystemInformation(
                    SYSTEM_MEMORY_LIST_INFORMATION, arg, 4);
        } catch (Throwable t) {
            diag("NtSetSystemInformation 异常：" + t);
        }
        boolean cache = false;
        try {
            cache = Kernel32Lib.INSTANCE.SetSystemFileCacheSize(-1L, -1L, 0);
            diag("purge: nt=0x" + Integer.toHexString(nt) + " cache=" + cache
                    + " err=" + (cache ? 0 : Native.getLastError()));
        } catch (Throwable t) {
            diag("SetSystemFileCacheSize 异常：" + t);
        }
        return nt == 0 || cache;
    }

    /**
     * 提权执行一次清理并等待结果（会弹 UAC，显示的是 YHCL 而不是 Java）。
     * 返回直接显示在设置页的文本。
     */
    public static String runElevated() {
        Path result = null;
        try {
            result = Files.createTempFile("yhcl-mempurge-", ".txt");
            Files.deleteIfExists(result);
            Path exe = launcherExe();
            String err;
            if (exe != null) {
                // 提权跑 YHCL.exe 自身：UAC 里显示的是 YHCL 的图标与名称
                err = shellRunAs(exe.toString(), ARG + " \"" + result + "\"",
                        exe.getParent() == null ? null : exe.getParent().toString());
            } else {
                // 开发环境（没有 exe）：退回提权 javaw
                Path jhome = Path.of(System.getProperty("java.home", ""));
                Path javaw = jhome.resolve("bin").resolve("javaw.exe");
                if (Files.notExists(javaw)) javaw = jhome.resolve("bin").resolve("java.exe");
                if (Files.notExists(javaw)) return "找不到 Java 运行时，无法清理系统缓存";
                String jar = jarPath();
                err = shellRunAs(javaw.toString(),
                        "-cp \"" + jar + "\" com.deepslate.yhcl.MemPurge \"" + result + "\"",
                        new File(jar).getParent());
            }
            if (err != null) return err;

            long deadline = System.currentTimeMillis() + 90_000;
            while (System.currentTimeMillis() < deadline) {
                if (Files.exists(result)) {
                    String text = new String(Files.readAllBytes(result), StandardCharsets.UTF_8).trim();
                    return text.isEmpty() ? "已清理系统缓存" : text;
                }
                Thread.sleep(200);
            }
            return "提权进程没有返回结果";
        } catch (Exception ex) {
            return "内存优化失败：" + ex.getMessage();
        } finally {
            if (result != null) {
                try { Files.deleteIfExists(result); } catch (Exception ignored) { }
            }
        }
    }

    /* ==================== 提权进程入口 ==================== */

    public static void main(String[] args) {
        long before = standbyMB();
        boolean ok = purge();
        try { Thread.sleep(600); } catch (InterruptedException ignored) { }
        long after = standbyMB();
        String text;
        if (!ok) {
            text = "清理失败（管理员权限不足）";
        } else if (before >= 0 && after >= 0 && before - after >= 32) {
            text = "已清理缓存约 " + (before - after) + " MB";
        } else {
            text = "已执行清理，待机缓存未下降";
        }
        diag("mempurge 完成：before=" + before + " after=" + after + " ok=" + ok + " → " + text);
        if (args.length > 0) {
            try {
                Files.writeString(Path.of(args[0]), text, StandardCharsets.UTF_8);
            } catch (Exception ignored) { }
        }
        System.exit(0);
    }

    /* ==================== 工具 ==================== */

    private static String jarPath() {
        try {
            return Path.of(MemPurge.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        } catch (Exception ex) {
            return Launcher.appDir().resolve("app").resolve("yhcl.jar").toString();
        }
    }

    /** 当前启动器 exe（stub 启动时写在 YHCL\launcher.path） */
    private static Path launcherExe() {
        try {
            Path p = Launcher.appDir().resolve("launcher.path");
            if (Files.exists(p)) {
                Path exe = Path.of(Files.readString(p, StandardCharsets.UTF_8).trim());
                if (Files.exists(exe)) return exe;
            }
        } catch (Exception ignored) { }
        try {
            Path p = Launcher.exeDir().resolve("YHCL.exe");
            if (Files.exists(p)) return p;
        } catch (Exception ignored) { }
        return null;
    }

    /** 诊断写 yhcl.log（提权进程可写） */
    private static void diag(String msg) {
        try {
            Files.writeString(Launcher.appDir().resolve("yhcl.log"),
                    LocalTime.now() + " [mempurge] " + msg + System.lineSeparator(),
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception ignored) { }
    }

    /** 以管理员身份启动（弹 UAC）；成功返回 null，失败返回提示文本 */
    private static String shellRunAs(String file, String params, String dir) {
        try {
            SHELLEXECUTEINFO sei = new SHELLEXECUTEINFO();
            sei.cbSize = sei.size();
            sei.fMask = 0x00000040 | 0x00000100;   // SEE_MASK_NOCLOSEPROCESS | SEE_MASK_NOASYNC
            sei.lpVerb = new WString("runas");
            sei.lpFile = new WString(file);
            sei.lpParameters = new WString(params);
            sei.lpDirectory = new WString(dir == null ? "" : dir);
            sei.nShow = 0;                          // SW_HIDE
            if (!Shell32Lib.INSTANCE.ShellExecuteExW(sei)) {
                int code = Native.getLastError();
                diag("ShellExecuteEx 失败：err=" + code + " file=" + file);
                return code == 1223 ? "已取消管理员授权" : "无法启动提权进程（错误码 " + code + "）";
            }
            if (sei.hProcess != null) Kernel32Lib.INSTANCE.CloseHandle(sei.hProcess);
            return null;
        } catch (Throwable t) {
            diag("ShellExecuteEx 异常：" + t);
            return "无法启动提权进程：" + t.getMessage();
        }
    }

    /** 启用本进程的一个特权（管理员身份下才有效） */
    private static void enablePrivilege(String name) {
        try {
            PointerByReference token = new PointerByReference();
            if (!Advapi32Lib.INSTANCE.OpenProcessToken(Kernel32Lib.INSTANCE.GetCurrentProcess(),
                    0x0008 | 0x0020, token)) {   // TOKEN_ADJUST_PRIVILEGES | TOKEN_QUERY
                diag("OpenProcessToken 失败：" + Native.getLastError());
                return;
            }
            Pointer h = token.getValue();
            try {
                LUID luid = new LUID();
                if (!Advapi32Lib.INSTANCE.LookupPrivilegeValueW(null, new WString(name), luid)) {
                    diag("LookupPrivilegeValue 失败：" + name + " err=" + Native.getLastError());
                    return;
                }
                luid.read();
                TOKEN_PRIVILEGES tp = new TOKEN_PRIVILEGES();
                tp.PrivilegeCount = 1;
                tp.Privileges[0].Luid = luid;
                tp.Privileges[0].Attributes = 0x00000002;   // SE_PRIVILEGE_ENABLED
                boolean ok = Advapi32Lib.INSTANCE.AdjustTokenPrivileges(h, false, tp, 0, null, null);
                diag("启用特权 " + name + " ok=" + ok + " err=" + Native.getLastError());
            } finally {
                Kernel32Lib.INSTANCE.CloseHandle(h);
            }
        } catch (Throwable t) {
            diag("启用特权异常 " + name + "：" + t);
        }
    }

    /* ==================== JNA 绑定 ==================== */

    private interface NtdllLib extends Library {
        NtdllLib INSTANCE = Native.load("ntdll", NtdllLib.class);
        int NtQuerySystemInformation(int cls, Structure info, int len, IntByReference retLen);
        int NtSetSystemInformation(int cls, Pointer info, int len);
    }

    private interface Kernel32Lib extends Library {
        Kernel32Lib INSTANCE = Native.load("kernel32", Kernel32Lib.class);
        Pointer GetCurrentProcess();
        boolean CloseHandle(Pointer h);
        boolean SetSystemFileCacheSize(long min, long max, int flags);
    }

    private interface Advapi32Lib extends Library {
        Advapi32Lib INSTANCE = Native.load("advapi32", Advapi32Lib.class);
        boolean OpenProcessToken(Pointer process, int access, PointerByReference token);
        boolean LookupPrivilegeValueW(WString system, WString name, LUID luid);
        boolean AdjustTokenPrivileges(Pointer token, boolean disableAll, TOKEN_PRIVILEGES state,
                                      int len, Pointer previous, IntByReference retLen);
    }

    private interface Shell32Lib extends Library {
        Shell32Lib INSTANCE = Native.load("shell32", Shell32Lib.class);
        boolean ShellExecuteExW(SHELLEXECUTEINFO info);
    }

    /** SYSTEM_MEMORY_LIST_INFORMATION：PageCountByPriority 是 8 条待机链表的页数 */
    public static class SYS_MEM_LIST extends Structure {
        public long ZeroPageCount;
        public long FreePageCount;
        public long ModifiedPageCount;
        public long ModifiedNoWritePageCount;
        public long BadPageCount;
        public long[] PageCountByPriority = new long[8];
        public long[] RepurposedPagesByPriority = new long[8];
        public long ModifiedPageCountPageFile;

        @Override
        protected List<String> getFieldOrder() {
            return List.of("ZeroPageCount", "FreePageCount", "ModifiedPageCount",
                    "ModifiedNoWritePageCount", "BadPageCount", "PageCountByPriority",
                    "RepurposedPagesByPriority", "ModifiedPageCountPageFile");
        }
    }

    public static class LUID extends Structure {
        public int LowPart;
        public int HighPart;

        @Override
        protected List<String> getFieldOrder() {
            return List.of("LowPart", "HighPart");
        }
    }

    public static class LUID_AND_ATTRIBUTES extends Structure {
        public LUID Luid = new LUID();
        public int Attributes;

        @Override
        protected List<String> getFieldOrder() {
            return List.of("Luid", "Attributes");
        }
    }

    public static class TOKEN_PRIVILEGES extends Structure {
        public int PrivilegeCount;
        public LUID_AND_ATTRIBUTES[] Privileges = new LUID_AND_ATTRIBUTES[]{new LUID_AND_ATTRIBUTES()};

        @Override
        protected List<String> getFieldOrder() {
            return List.of("PrivilegeCount", "Privileges");
        }
    }

    /** ShellExecuteEx 参数结构（x64 布局） */
    public static class SHELLEXECUTEINFO extends Structure {
        public int cbSize;
        public int fMask;
        public Pointer hwnd;
        public WString lpVerb;
        public WString lpFile;
        public WString lpParameters;
        public WString lpDirectory;
        public int nShow;
        public Pointer hInstApp;
        public Pointer lpIDList;
        public WString lpClass;
        public Pointer hkeyClass;
        public int dwHotKey;
        public Pointer hIcon;
        public Pointer hProcess;

        @Override
        protected List<String> getFieldOrder() {
            return List.of("cbSize", "fMask", "hwnd", "lpVerb", "lpFile", "lpParameters",
                    "lpDirectory", "nShow", "hInstApp", "lpIDList", "lpClass", "hkeyClass",
                    "dwHotKey", "hIcon", "hProcess");
        }
    }
}
