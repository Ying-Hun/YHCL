package com.deepslate.yhcl;

import com.sun.jna.*;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.LongByReference;
import com.sun.jna.ptr.PointerByReference;

import java.util.UUID;
import java.util.function.IntConsumer;

/**
 * Windows SMTC（系统媒体传输控制）桥：让 YHCL 背景音乐出现在系统媒体浮窗/任务栏，
 * 并接收其播放/暂停/切歌按钮。
 * 走 Win32 官方 interop 路径：RoGetActivationFactory → ISystemMediaTransportControlsInterop::GetForWindow。
 * 全部 IID/vtable 索引取自 Windows SDK 头与系统 winmd（ABI 级固定值）。
 */
final class SmtcBridge {

    /** combase.dll：WinRT 字符串与激活工厂 */
    private interface Combase extends Library {
        Combase INSTANCE = Native.load("combase", Combase.class);
        int RoGetActivationFactory(Pointer hstring, Structure riid, PointerByReference factory);
        int WindowsCreateString(WString str, int len, PointerByReference out);
        int WindowsDeleteString(Pointer hstring);
    }

    private interface User32E extends Library {
        User32E INSTANCE = Native.load("user32", User32E.class);
        int EnumWindows(EnumProc cb, Pointer lParam);
        int GetWindowThreadProcessId(Pointer hwnd, IntByReference pid);
        int IsWindowVisible(Pointer hwnd);
    }

    private interface Kernel32E extends Library {
        Kernel32E INSTANCE = Native.load("kernel32", Kernel32E.class);
        int GetCurrentProcessId();
    }

    private interface EnumProc extends Callback {
        boolean invoke(Pointer hwnd, Pointer lParam);
    }

    private interface QICb extends Callback {
        int invoke(Pointer self, Pointer riid, PointerByReference out);
    }

    private interface RefCb extends Callback {
        int invoke(Pointer self);
    }

    private interface InvokeCb extends Callback {
        int invoke(Pointer self, Pointer sender, Pointer args);
    }

    /** GUID（16 字节，COM REFIID 布局） */
    private static final class Guid extends Structure {
        public int Data1;
        public short Data2;
        public short Data3;
        public byte[] Data4 = new byte[8];

        Guid(String s) {
            UUID u = UUID.fromString(s);
            long msb = u.getMostSignificantBits(), lsb = u.getLeastSignificantBits();
            Data1 = (int) msb;
            Data2 = (short) (msb >>> 32);
            Data3 = (short) (msb >>> 48);
            for (int i = 0; i < 8; i++) Data4[i] = (byte) (lsb >>> (56 - 8 * i));
        }
    }

    // IID（Windows SDK / 系统 winmd 提取，ABI 固定）
    private static final Guid IID_INTEROP = new Guid("DDB0472D-C911-4A1F-86D9-DC3D71A95F5A");
    private static final Guid IID_SMTC = new Guid("99FA3FF4-1742-42A6-902E-087D41F965EC");

    // vtable 索引（0..5 = IInspectable；其后按元数据方法顺序）
    private static final int VT_GET_FOR_WINDOW = 6;                 // Interop
    private static final int VT_PUT_STATUS = 7;                      // SMTC.put_PlaybackStatus
    private static final int VT_GET_DISPLAY = 8;                     // SMTC.get_DisplayUpdater
    private static final int VT_PUT_ENABLED = 11;                    // SMTC.put_IsEnabled
    private static final int VT_PUT_PLAY = 13;                       // SMTC.put_IsPlayEnabled
    private static final int VT_PUT_PAUSE = 17;                      // SMTC.put_IsPauseEnabled
    private static final int VT_PUT_PREV = 25;                       // SMTC.put_IsPreviousEnabled
    private static final int VT_PUT_NEXT = 27;                       // SMTC.put_IsNextEnabled
    private static final int VT_ADD_BUTTON = 32;                     // SMTC.add_ButtonPressed
    private static final int VT_REMOVE_BUTTON = 33;                  // SMTC.remove_ButtonPressed
    private static final int VT_PUT_TYPE = 7;                        // Display.put_Type
    private static final int VT_GET_MUSIC_PROPS = 12;                // Display.get_MusicProperties
    private static final int VT_DISPLAY_UPDATE = 17;                 // Display.Update
    private static final int VT_PUT_TITLE = 7;                       // Music.put_Title
    private static final int VT_PUT_ARTIST = 11;                     // Music.put_Artist
    private static final int VT_GET_BUTTON = 6;                      // EventArgs.get_Button

    /** MediaPlaybackStatus：3=Stopped 4=Playing 5=Paused */
    static final int STATUS_STOPPED = 3, STATUS_PLAYING = 4, STATUS_PAUSED = 5;

    private Pointer factory;      // ISystemMediaTransportControlsInterop
    private Pointer smtc;         // ISystemMediaTransportControls
    private Memory handlerObj;    // IEventHandler 委托 COM 对象
    private Memory handlerVt;     // 其 vtable（必须强引用防 GC）
    private long token;
    private boolean inited;

    /** vtable 调用：com 对象 + 方法索引 + 参数（x64 调用约定统一） */
    private static int vcall(Pointer com, int idx, Object... args) {
        Pointer vt = com.getPointer(0);
        Function f = Function.getFunction(vt.getPointer(8L * idx));
        Object[] full = new Object[args.length + 1];
        full[0] = com;
        System.arraycopy(args, 0, full, 1, args.length);
        return f.invokeInt(full);
    }

    /** 枚举当前进程可见顶层窗口，取第一个作为 SMTC 注册窗口 */
    static long findTopLevelHwnd() {
        final long[] found = {0};
        int pid = Kernel32E.INSTANCE.GetCurrentProcessId();
        User32E.INSTANCE.EnumWindows((h, l) -> {
            IntByReference p = new IntByReference();
            User32E.INSTANCE.GetWindowThreadProcessId(h, p);
            if (p.getValue() == pid && User32E.INSTANCE.IsWindowVisible(h) != 0) {
                found[0] = Pointer.nativeValue(h);
                return false;
            }
            return true;
        }, null);
        return found[0];
    }

    /** 构造 IEventHandler 委托 COM 对象（QI/AddRef/Release/Invoke 四槽 vtable） */
    private void makeHandler(IntConsumer onButton) {
        QICb qi = (self, riid, out) -> {
            out.setValue(self);
            return 0;                       // 宽容 QI：任何 IID 返回自身
        };
        RefCb ref = self -> 1;              // 单例对象，计数恒 1
        InvokeCb invoke = (self, sender, args) -> {
            try {
                IntByReference b = new IntByReference();
                if (vcall(args, VT_GET_BUTTON, b) >= 0 && onButton != null) {
                    onButton.accept(b.getValue());
                }
            } catch (Throwable ignored) {
            }
            return 0;
        };
        handlerVt = new Memory(4L * Native.POINTER_SIZE);
        handlerVt.setPointer(0, CallbackReference.getFunctionPointer(qi));
        handlerVt.setPointer(Native.POINTER_SIZE, CallbackReference.getFunctionPointer(ref));
        handlerVt.setPointer(2L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(ref));
        handlerVt.setPointer(3L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(invoke));
        handlerObj = new Memory(Native.POINTER_SIZE);
        handlerObj.setPointer(0, handlerVt);
    }

    /**
     * 初始化 SMTC 桥。
     * @param hwnd 本进程顶层窗口句柄
     * @param onButton 系统媒体按钮回调（MediaPlaybackCommand：0=Play 1=Pause 2=Stop 6=Next 7=Previous），在系统线程触发
     */
    boolean init(long hwnd, IntConsumer onButton) {
        if (inited) return true;
        try {
            String cls = "Windows.Media.SystemMediaTransportControls";
            PointerByReference h = new PointerByReference();
            Combase.INSTANCE.WindowsCreateString(new WString(cls), cls.length(), h);
            PointerByReference fac = new PointerByReference();
            int hr = Combase.INSTANCE.RoGetActivationFactory(h.getValue(), IID_INTEROP, fac);
            Combase.INSTANCE.WindowsDeleteString(h.getValue());
            if (hr < 0 || fac.getValue() == null) return false;
            factory = fac.getValue();

            PointerByReference s = new PointerByReference();
            hr = vcall(factory, VT_GET_FOR_WINDOW, new Pointer(hwnd), IID_SMTC, s);
            if (hr < 0 || s.getValue() == null) return false;
            smtc = s.getValue();

            // 启用系统媒体浮窗的 播放/暂停/上一首/下一首
            vcall(smtc, VT_PUT_ENABLED, (byte) 1);
            vcall(smtc, VT_PUT_PLAY, (byte) 1);
            vcall(smtc, VT_PUT_PAUSE, (byte) 1);
            vcall(smtc, VT_PUT_PREV, (byte) 1);
            vcall(smtc, VT_PUT_NEXT, (byte) 1);

            makeHandler(onButton);
            LongByReference tok = new LongByReference();
            hr = vcall(smtc, VT_ADD_BUTTON, handlerObj, tok);
            if (hr < 0) return false;
            token = tok.getValue();
            inited = true;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 同步播放状态到系统媒体浮窗 */
    void setStatus(int status) {
        if (!inited) return;
        try {
            vcall(smtc, VT_PUT_STATUS, status);
        } catch (Throwable ignored) {
        }
    }

    /** 更新系统媒体浮窗显示的曲目信息 */
    void updateMeta(String title, String artist) {
        if (!inited) return;
        try {
            PointerByReference d = new PointerByReference();
            if (vcall(smtc, VT_GET_DISPLAY, d) < 0 || d.getValue() == null) return;
            Pointer disp = d.getValue();
            vcall(disp, VT_PUT_TYPE, 1);                 // MediaPlaybackType.Music
            PointerByReference m = new PointerByReference();
            if (vcall(disp, VT_GET_MUSIC_PROPS, m) < 0 || m.getValue() == null) return;
            Pointer music = m.getValue();
            putHString(music, VT_PUT_TITLE, title);
            putHString(music, VT_PUT_ARTIST, artist);
            vcall(disp, VT_DISPLAY_UPDATE, 0);           // 提交显示更新
        } catch (Throwable ignored) {
        }
    }

    private static void putHString(Pointer target, int idx, String s) {
        String v = s == null ? "" : s;
        PointerByReference hs = new PointerByReference();
        Combase.INSTANCE.WindowsCreateString(new WString(v), v.length(), hs);
        vcall(target, idx, hs.getValue());
        Combase.INSTANCE.WindowsDeleteString(hs.getValue());
    }

    /** 注销按钮事件（退出时调用） */
    void dispose() {
        if (!inited) return;
        try {
            vcall(smtc, VT_REMOVE_BUTTON, handlerObj, token);
        } catch (Throwable ignored) {
        }
        inited = false;
    }
}
