package com.deepslate.yhcl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.deepslate.yhcl.MinecraftService.DownloadMonitor;
import javafx.animation.Animation;

import javafx.animation.AnimationTimer;

import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.ParallelTransition;
import javafx.animation.PauseTransition;
import javafx.animation.ScaleTransition;
import javafx.animation.Timeline;
import javafx.animation.TranslateTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Point2D;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.geometry.VPos;
import javafx.scene.CacheHint;
import javafx.scene.Cursor;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.*;
import javafx.scene.control.skin.VirtualFlow;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.DragEvent;
import javafx.scene.input.Dragboard;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.PixelReader;
import javafx.scene.image.PixelWriter;
import javafx.scene.image.WritableImage;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.LinearGradient;
import javafx.scene.paint.Stop;
import javafx.scene.shape.Arc;
import javafx.scene.shape.ArcType;

import javafx.scene.effect.GaussianBlur;
import javafx.scene.shape.Rectangle;
import javafx.scene.shape.SVGPath;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.shape.StrokeLineJoin;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.util.Duration;

import java.awt.Desktop;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import javax.imageio.ImageIO;

public final class App extends Application {

    private final MinecraftService mc = new MinecraftService();
    private final FrpManager frp = new FrpManager();
    private final GameProfile profile = new GameProfile();
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final ObjectMapper mapper = new ObjectMapper();
    /** 每个版本的独立设置（版本 ID → 设置） */
    private final Map<String, VerSetting> verSettings = new LinkedHashMap<>();
    /** 版本备注：版本 id → 用户自定义备注（持久化到 config.json） */
    private final Map<String, String> verNotes = new LinkedHashMap<>();
    /** 界面语言（zh/en/ja）：UI 构建前从 config 预读，loadConfig 复核，切换后重启生效 */
    private String uiLang = "zh";
    /** translateTree 漏翻诊断预算：每次全树翻译前重置，miss 的中文文本写 yhcl.log（限流防刷屏） */
    private int i18nDiagLeft;
    /**
     * 配置存放在「与 exe 同目录的 YHCL 文件夹」里（appDir()\config.json），不同文件夹互不影响；
     * 同时在 %APPDATA%\YHCL\profiles\<目录指纹>\ 镜像一份备份（含背景图）：
     * 整个 exe 文件夹被删掉重建（同一路径）时自动恢复设置，避免「更新后设置全丢」；
     * 换到新文件夹 = 新指纹、没有备份，按首次运行用默认配置（不复制其他位置的设置）。
     */
    private static final Path CONFIG = initConfig();

    private static Path initConfig() {
        Path local = Launcher.appDir().resolve("config.json");
        try {
            Path bdir = backupDir();
            if (bdir == null) return local;
            Path bak = bdir.resolve("config.json");
            if (Files.notExists(local) && Files.exists(bak)) {
                Files.copy(bak, local);   // 同目录重建：用上次的备份恢复
            }
        } catch (Exception ignored) { }
        return local;
    }

    /** 当前 exe 目录对应的备份目录（%APPDATA% 不可用时返回 null） */
    private static Path backupDir() {
        try {
            String appdata = System.getenv("APPDATA");
            if (appdata == null || appdata.isBlank()) return null;
            Path exeDir = Launcher.appDir().getParent();
            return Path.of(appdata, "YHCL", "profiles",
                    profileKey(exeDir == null ? Launcher.appDir() : exeDir));
        } catch (Exception ex) {
            return null;
        }
    }

    /** exe 目录 → 稳定短指纹（路径不变指纹不变；换目录就是另一份配置） */
    private static String profileKey(Path dir) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256")
                    .digest(dir.toString().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 6; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString();
        } catch (Exception ex) {
            return "default";
        }
    }

    /** 配置镜像到用户目录（原子写）：文件夹被删掉重建后靠它恢复 */
    private void mirrorConfigToBackup() {
        Path bdir = backupDir();
        if (bdir == null) return;
        try {
            Files.createDirectories(bdir);
            Path bak = bdir.resolve("config.json");
            Path tmp = bdir.resolve("config.json.tmp");
            Files.copy(CONFIG, tmp, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Files.move(tmp, bak, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ex) {
            log("备份配置失败：" + ex.getMessage());
        }
    }

    /** 背景图备份到用户目录（配置里记的是原路径，文件夹被删后靠这份恢复） */
    private void backupBgFile(Path src) {
        Path bdir = backupDir();
        if (bdir == null || src == null) return;
        try {
            Path bgDir = bdir.resolve("bg");
            Files.createDirectories(bgDir);
            Files.copy(src, bgDir.resolve(src.getFileName()),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ex) {
            log("备份背景图失败：" + ex.getMessage());
        }
    }

    /** 配置里的背景图丢了（换机/删目录重建）时，从备份目录补回 bg\ 并使用 */
    private void restoreBackupBg() {
        if (customBgFile == null || customBgFile.isBlank()) return;
        try {
            if (Files.exists(Path.of(customBgFile))) return;
            Path bdir = backupDir();
            if (bdir == null) return;
            Path bak = bdir.resolve("bg").resolve(Path.of(customBgFile).getFileName());
            if (!Files.exists(bak)) return;
            Path dir = Launcher.appDir().resolve("bg");
            Files.createDirectories(dir);
            Path dest = dir.resolve(bak.getFileName());
            Files.copy(bak, dest, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            customBgFile = dest.toString();
            log("已从备份恢复背景图：" + dest);
        } catch (Exception ex) {
            log("恢复背景图失败：" + ex.getMessage());
        }
    }

    /**
     * 账号登录态跨目录共享：同一台电脑上任意位置的 YHCL 登录一次后，
     * 其他目录的启动器启动时也会自动登录（其余设置仍然各自隔离）。
     */
    private static final Path SHARED_ACCOUNT = sharedAccountPath();

    private static Path sharedAccountPath() {
        try {
            String appdata = System.getenv("APPDATA");
            if (appdata != null && !appdata.isBlank()) return Path.of(appdata, "YHCL", "account.json");
        } catch (Exception ignored) { }
        return Launcher.appDir().resolve("account-share.json");
    }

    /** 读取共享登录态：存在且带 token 时覆盖本目录配置里的账号字段 */
    private void loadSharedAccount() {
        try {
            if (Files.notExists(SHARED_ACCOUNT)) return;
            com.fasterxml.jackson.databind.JsonNode n = mapper.readTree(SHARED_ACCOUNT.toFile());
            String t = n.path("accountToken").asText("");
            if (t.isBlank()) return;
            accountName = n.path("accountName").asText("");
            accountUuid = n.path("accountUuid").asText("");
            accountToken = t;
            accountRefresh = n.path("accountRefresh").asText("");
            accountType = n.path("accountType").asText("microsoft");
            authApi = n.path("authApi").asText("");
            authClientToken = n.path("authClientToken").asText("");
            log("已从共享登录态恢复账号：" + accountName);
        } catch (Exception ex) {
            log("读取共享登录态失败：" + ex.getMessage());
        }
    }

    /** 写入共享登录态（未登录时什么也不做：启动早期的保存不能把已共享的登录态删掉） */
    private void saveSharedAccount() {
        try {
            if (accountToken == null || accountToken.isBlank()) return;
            com.fasterxml.jackson.databind.node.ObjectNode n = mapper.createObjectNode();
            n.put("accountName", accountName);
            n.put("accountUuid", accountUuid);
            n.put("accountToken", accountToken);
            n.put("accountRefresh", accountRefresh);
            n.put("accountType", accountType);
            n.put("authApi", authApi);
            n.put("authClientToken", authClientToken);
            if (SHARED_ACCOUNT.getParent() != null) Files.createDirectories(SHARED_ACCOUNT.getParent());
            Path tmp = SHARED_ACCOUNT.resolveSibling("account.json.tmp");
            mapper.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(), n);
            Files.move(tmp, SHARED_ACCOUNT, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ex) {
            log("保存共享登录态失败：" + ex.getMessage());
        }
    }

    /** 删除共享登录态（退出登录时调用） */
    private void clearSharedAccount() {
        try {
            Files.deleteIfExists(SHARED_ACCOUNT);
        } catch (Exception ex) {
            log("清除共享登录态失败：" + ex.getMessage());
        }
    }
    private static final String DARKSLATE_CSS = "/darkslate.css";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    /* ---- 账户状态（持久化到 config.json） ---- */
    private String accountName = "";
    /** 已保存账号列表 + 账号卡片里的切换下拉框 */
    private final List<AccountRec> accounts = new ArrayList<>();
    private ComboBox<AccountRec> accountSwitchBox;
    /** 账号卡片里的「Microsoft 正版登录」按钮行（已登录时整行隐藏） */
    private HBox accLoginRow;
    /** 账号下拉末尾的「添加账号」哨兵项：只存在于下拉列表，不写进 accounts / 配置 */
    private static final AccountRec ADD_ACCOUNT_ITEM = new AccountRec();
    private String accountUuid = "";
    private String accountToken = "";
    private String accountRefresh = "";
    private String accountType = "";          // microsoft | yggdrasil（空 = 未登录）
    private String authApi = "";              // 第三方登录 Yggdrasil API 地址
    private String authClientToken = "";      // 第三方登录 clientToken
    private final AtomicBoolean loginCancelled = new AtomicBoolean(false);
    private Stage loginStage;
    /**
     * 是否正在加载配置。初始为 true：启动阶段构建设置页时控件 setValue 会触发 onChange → saveConfig，
     * 若此时允许保存，默认值会先写进 config，loadConfig 随后读到的就是默认值（表现为「每次重启设置全丢」）。
     */
    private boolean loading = true;

    /* ---- UI 控件 ---- */
    private TextArea logArea;
    private Label crumb, memLabel, selLabel, statusLabel, manifestInfo, javaScanInfo;
    private Label accountLabel;
    private Label offlineTipLb;   // 首页「离线玩家名」标签（登录后整组隐藏）
    private Label yggdrNote;   // 版本设置「第三方登录」状态行
    private TextField userField, javaField, dirField, jvmField, searchField;
    private Slider memSlider;
    /* ---- 设置页内存分配卡（PCL2 风格） ---- */
    private String globalMemMode = "auto";   // 全局内存分配模式：auto | custom
    private boolean globalIsolation = true;  // 全局版本隔离（默认开启）：各版本独立游戏目录（mods/存档互不干扰），版本设置可单独覆盖
    private ToggleButton glMemAuto, glMemCustom;
    private Label glMemUsed, glMemAlloc;
    private ProgressBar glMemBar, glMemAllocBar;   // 深色=已用 / 浅色=已用+游戏分配
    /* ---- 内存范围（启动时检测本机物理内存） ---- */
    private int totalMemMB = 0;   // 本机物理内存总量；0 = 未检测到
    private int minMemMB = 1024;  // MC 所需最低内存
    private int maxMemMB = 16384; // 可调上限 = 本机物理内存（向下取整到 256 的倍数）
    private ComboBox<String> installedVerBox;
    /** 上次选择的游戏版本 id：持久化到 config.json，下次启动自动选中 */
    private String lastVersionId = "";
    /** 启动器更新提示方式：auto（自动下载）/ notify（显示提示）/ critical（仅重大漏洞更新）/ off（关闭） */
    private String updateMode = "notify";
    private CheckBox autoJavaBox;
    /** 设置页滚动容器（全局搜索定位设置项时滚动用） */
    private ScrollPane settingsScroll;
    /** 设置卡片 → 所属分类按钮（全局搜索定位时先切到对应分类再滚动） */
    private final Map<Node, ToggleButton> settingCatOf = new HashMap<>();

    /* ---- 设置页「下载」区块（PCL2 风格：下载源 / 线程数 / 速度限制 / 目标文件夹 / SSL） ---- */
    private ComboBox<String> fileSrcBox, metaSrcBox;
    private Slider threadSlider, speedSlider;
    private Label threadValLb, speedValLb;
    private CheckBox sslBox;
    private ListView<VersionEntry> manifestList;
    private ProgressBar launchProg;
    private Button launchBtn, manifestBtn, msLoginBtn, msLogoutBtn;
    private VBox homePage, versionsPage, settingsPage, logsPage, detailPage;
    private StackPane pageHolder;
    private Pane currentPage;
    private String currentPageName = "首页";   // 当前面包屑名：语言切换重建 UI 后恢复显示
    private Scene mainScene;                   // 主场景：语言切换重建 UI 时 setRoot 换根（CSS/事件过滤器保留）
    private ParallelTransition pageAnim;   // 当前页面入场动画（快速连击时先停旧的）
    private Node animNode;                 // 正在做入场动画的节点（stop 后须手动复位）
    private final List<Node> animKids = new ArrayList<>();   // 页面入场逐级动画的顶层子节点
    /* ---- 左侧导航选中滑块（PCL2 顶部导航药丸同款：在选项之间滑动） ---- */
    private StackPane railRoot;
    private VBox railBox;
    private Region railPill;
    private boolean railPillPlaced;
    private static final String PILL_ANIM = "yhclRailPillAnim";
    private static final String EXIT_ANIM = "yhclPageExitAnim";
    private Animation crumbAnim;           // 面包屑文字淡出淡入
    private Animation toastAnim;           // 提示条滑入/滑出
    private Node pressedBtn;               // 当前按下的按钮（全局按压缩放）
    private static final String PRESS_ANIM = "yhclPressAnim";
    private static final Set<String> PRESS_CLASSES =
            Set.of("accent-btn", "ghost-btn", "chip", "rail-btn", "win-btn");

    /* ---- PCL2 风格缓动（对齐开源仓库 ModAnimation.vb 的 AniEaseOutFluent / AniEaseOutBack） ---- */
    private static final Interpolator EASE_OUT_WEAK = fluentOut(2);     // Weak
    private static final Interpolator EASE_OUT_MIDDLE = fluentOut(3);   // Middle
    private static final Interpolator EASE_OUT_STRONG = fluentOut(4);   // Strong
    private static final Interpolator EASE_OUT_EXTRA = fluentOut(5);    // ExtraStrong
    /** 轻 back-out：接近终点时轻微冲过头再回落（PCL2 AniEaseOutBack，过冲压到 ~6% 保丝滑不发抖） */
    private static final Interpolator EASE_OUT_BACK = new Interpolator() {
        @Override protected double curve(double t) {
            double u = t - 1, c1 = 1.1, c3 = c1 + 1;
            return 1 + c3 * u * u * u + c1 * u * u;
        }
    };

    /** AniEaseOutFluent(power)：1 - (1 - t)^power */
    private static Interpolator fluentOut(int power) {
        return new Interpolator() {
            @Override protected double curve(double t) {
                return 1 - Math.pow(1 - t, power);
            }
        };
    }
    private ToggleButton railHome, railDl, railFrp, railShots, railSkin, railSett, railLogs;
    private StackPane rootPane;
    /** 开屏动画层（盖在 rootPane 最上，初始化完成后淡出移除） */
    private StackPane splashLayer;
    /* ---- 托盘常驻 ---- */
    private java.awt.TrayIcon trayIcon;      // null = 系统不支持托盘，关闭窗口仍直接退出
    private Stage trayMenuStage;             // 托盘右键菜单（JavaFX 自绘，避免 AWT 菜单中文乱码）
    private double trayMenuW = 170, trayMenuH = 90;   // 菜单实际尺寸（show 之前定位用）
    private boolean trayMenuFocusedOnce;     // 菜单拿到过焦点后才允许「失焦即收起」，避免刚弹出就被主窗抢焦点收起
    private boolean exitAfterDownload;       // 关闭窗口时有下载在跑：下载完成后自动退出
    private String lastDownloadTitle = "";   // 通知里显示的下载任务名
    private boolean quietDownloadNotice;     // 启动游戏触发的下载：结束时不弹托盘通知
    /* ---- 全局搜索（Ctrl+K） ---- */
    private StackPane gsLayer;
    private TextField gsField;
    private ListView<SearchHit> gsList;
    private boolean searchKeysInstalled;     // Ctrl+K / Esc / Enter 的 Scene 过滤器只注册一次
    /** 搜索结果条目：label 显示、hint 分类、action 跳转、keywords 额外可搜词（简介/作者等） */
    private record SearchHit(String label, String hint, Runnable action, String keywords) {
        SearchHit(String label, String hint, Runnable action) { this(label, hint, action, ""); }
    }
    /** 全局搜索的卡片索引：下载列表 / 版本清单 / 截图 / 收藏，数据刷新时同步重建 */
    private final Map<String, List<SearchHit>> cardHitsByKind = new LinkedHashMap<>();
    private Label toast;
    private PauseTransition toastHide;
    private List<VersionEntry> manifestCache = List.of();
    private ToggleButton typeAll, typeRelease, typeSnapshot, typeLegacy;
    private String typeFilter = "all";

    /* ---- 版本详情页（二级界面） ---- */
    private VersionEntry detailVersion;
    private Label detailTitle, detailType, detailTime, detailJava, detailSize, detailInstalled, detailStatus;
    private ToggleButton loaderVanilla, loaderForge, loaderNeo, loaderFabric;
    private ComboBox<String> loaderVerCombo;
    /** 选 Fabric 时显示：Fabric API 安装选项（不安装 / 自动最新 / 具体版本） */
    private VBox detailFabricApiRow;
    private ComboBox<String> detailFabricApiCombo;
    /** 有可用 Fabric API 但用户选「不安装」时的红字警告 */
    private Label detailFabricApiWarn;
    private List<MinecraftService.ModVersion> detailFabricApiVersions = List.of();
    private List<MinecraftService.ModVersion> detailFabricApiAll = List.of();
    private boolean detailFabricApiLoaded;   // 版本名单已拉到（空列表 = 该 MC 版本无 Fabric API）
    private boolean detailFabricApiFailed;   // 版本名单拉取失败（退回「不安装/自动最新」）
    private long detailFabricApiSeq;
    private String detailFabricApiMcVer;   // 当前列表对应的 MC 版本
    /** 选 Forge 且该版本有 OptiFine 时显示：OptiFine 安装选项 */
    private VBox detailOptiFineRow;
    private ComboBox<String> detailOptiFineCombo;
    private List<String> detailOptiFineVersions = List.of();
    /** OptiFine label → 兼容的最高 Forge 版本（"" = 旧版任意，null = 不兼容） */
    private Map<String, String> detailOptiFineCompat = Map.of();
    private String detailOptiFineMcVer;
    private Button detailBack, detailInstallBtn;
    private ProgressBar detailProg;
    /** 加载器版本列表缓存：key = kind|mcVer，30 分钟内直接复用；future 同键并发去重 */
    private record LoaderList(CompletableFuture<List<String>> future, long at) { }
    private static final long LOADER_LIST_TTL_MS = 30 * 60 * 1000L;
    private final Map<String, LoaderList> loaderListCache = new ConcurrentHashMap<>();

    /* ---- Mods 页（二级界面） ---- */
    private ListView<MinecraftService.ModEntry> modList;
    private Label modDirLabel, modStatus;
    /** 上次「检查更新」的结果与当时游戏版本：供「全部更新」使用 */
    private List<MinecraftService.ModUpdate> lastModUpdates = List.of();
    private String lastModMcVer = "", lastModLoader = "";
    private Button modUpdAllBtn;

    /* ---- 截图（一级页面） ---- */
    private VBox shotsPage;
    private FlowPane shotsGrid;          // 缩略图网格
    private Label shotsStatus;           // 状态行（目录 + 张数）
    private final List<Path> shotsList = new ArrayList<>();   // 当前展示的截图文件（与网格一一对应）

    /* ---- 皮肤创作（一级页面） ---- */
    private VBox skinPage;
    private Canvas skinCanvas;
    private static final int SKIN_ZOOM = 3;         // 画布基础缩放：64×64 → 192×192（滚轮可再放大/缩小）
    private final int[] skinPixels = new int[64 * 64];   // 非预乘 ARGB 像素
    private ToggleButton skinToolPencil, skinToolEraser, skinToolPicker, skinToolFill;
    private ColorPicker skinColorPicker;
    private Button skinUndoBtn, skinRedoBtn;
    private ImageView skinHeadPreview, skinBodyPreview;
    private Label skinEditorStatus, skinSavedNote;
    private final Deque<int[]> skinUndoStack = new ArrayDeque<>();
    private final Deque<int[]> skinRedoStack = new ArrayDeque<>();
    private int skinLastX = -1, skinLastY = -1;
    /* 3D 模型视图（与平面贴图切换） */
    private Canvas skin3dCanvas;
    private ToggleButton skinViewFlat, skinView3d;
    private double skinYaw = -26, skinPitch = 8, skinDragX, skinDragY;
    /** 平面图/3D 视图的滚轮缩放倍数（作用于 Canvas 节点，鼠标坐标仍是本地坐标） */
    private double skinViewZoom = 1.0;
    /** 平面图右键拖动平移：按下时的场景坐标与画布原始位移 */
    private double skinPanAnchorX, skinPanAnchorY, skinPanBaseX, skinPanBaseY;
    /** 3D 视图右键拖动平移：同上 */
    private double skin3dPanAnchorX, skin3dPanAnchorY, skin3dPanBaseX, skin3dPanBaseY;
    /** 画布容器：用于限制平移范围（不让整张图被拖出可视区） */
    private StackPane skinCanvasBox;
    private final Map<String, Image> skinFaceTexCache = new HashMap<>();

    /* ---- 联机模块：一级入口 + 樱花二级子页 ---- */
    private VBox frpHubPage;

    /* ---- 联机（陶瓦 Terracotta）页 ---- */
    private VBox terraPage;
    private Label terraStatusLb;
    private Button terraToggleBtn, terraOpenBtn, terraDlDetailBtn;
    private Process terraProc;
    private volatile String terraUrl;
    private boolean terraDownloading;
    private boolean terraPendingLaunch;

    /* ---- 联机（VoxLink Mod）页 ---- */
    private VBox voxPage;
    private Label voxStatusLb;
    private ComboBox<String> voxVer;
    private Button voxInstallBtn;

    /* ---- 设置页：游戏窗口 / 启动行为 / 高级选项 ---- */
    private Stage mainStage;
    private TextField winTitleField, customInfoField, gameArgsField, preCmdField;
    private ComboBox<String> visBox, priBox, sizeBox, gcBox, skinBox;
    private CheckBox memOptBox, chkHighGpu, chkLaunchWrap, chkLwjglAgent;
    private ImageView skinPreview;
    private Label skinFileNote;
    private ImageView homeAvatar;        // 首页账户头像（正版取角色皮肤，未登录取离线皮肤）
    private Label homeAvatarLetter;      // 无皮肤时的首字母占位
    private Button skinImportBtn;   // 仅皮肤模式为「自定义」时可点
    // 运行时设置值（随 config.json 持久化）
    private String windowTitle = "", customInfo = "", launcherVis = "keep",
            processPriority = "normal", windowSize = "default", gameArgs = "",
            preLaunchCmd = "", gcMode = "g1", offlineSkin = "random",
            customSkinFile = "", customBgFile = "";
    private double customBgDim = 0.35;   // 背景暗色蒙版不透明度 0~0.8
    /* ---- 网络代理（设置页「网络」卡片，实际生效在 MinecraftService 的静态代理选择器里） ---- */
    private boolean proxyEnabled = false;
    private String proxyType = "http", proxyHost = "", proxyUser = "", proxyPass = "";
    private int proxyPort = 0;
    private CheckBox proxyCb;
    private ComboBox<String> proxyTypeBox;
    private TextField proxyHostField, proxyPortField, proxyUserField;
    private PasswordField proxyPassField;
    private VBox netDiagBox;      // 网络诊断结果行容器
    /** 背景图自适应方式：smart | center | fit | stretch | tile | topLeft | topRight | bottomLeft | bottomRight */
    private String bgFitMode = "smart";
    private ComboBox<String> bgFitBox;
    private static final String[] BG_FIT_TEXTS = { "智能", "居中", "适应", "拉伸", "平铺",
            "居于左上", "居于右上", "居于左下", "居于右下" };
    private static final String[] BG_FIT_KEYS = { "smart", "center", "fit", "stretch", "tile",
            "topLeft", "topRight", "bottomLeft", "bottomRight" };
    private String musicFile = "";        // 背景音乐单曲路径（导入后位于 YHCL/music/）
    private String musicDir = "";         // 音乐文件夹（优先于单曲：扫描建播放列表）
    private double musicVolume = 0.5;     // 背景音乐音量 0~1
    private boolean musicLoop = true, musicAutoPlay = true, musicStarted;
    private boolean musicShuffle = false;      // 随机播放
    private boolean musicPauseOnLaunch = true; // 游戏启动后自动暂停，游戏退出后自动开始播放
    private boolean musicPlayOnLaunch = false; // 游戏启动后自动开始播放，游戏退出后自动暂停播放
    private boolean musicPauseByGame;          // 当前暂停是否由游戏联动触发
    private final java.util.List<Path> musicPlaylist = new java.util.ArrayList<>(); // 扫描出的播放列表
    private int musicIndex;               // 当前曲目索引（持久化，重启接着放）
    private int musicGen;                 // 播放代际：异步转码回调时防过期切歌
    private javafx.scene.media.MediaPlayer bgPlayer;   // 背景音乐播放器（不在场景树，rebuildUI 不打断播放）
    private SmtcBridge smtc;              // SMTC 系统媒体控制桥（懒初始化）
    private boolean smtcTried;            // SMTC init 失败只试一次
    private String ffmpegPath;            // 外部 ffmpeg 路径（FLAC 转码优先使用，探测一次后缓存）
    private boolean ffmpegChecked;        // 是否已探测过 ffmpeg
    private StackPane musicBall;          // 右下角音乐圆球（PCL 式，常驻）
    private Label musicBallIcon;          // ♪ 播放中 / ▶ 已暂停
    private Label musicFileLb, musicStatusLb;
    private Slider musicVolSlider;
    private CheckBox musicLoopCb, musicAutoCb, musicShuffleCb, musicPauseGameCb, musicPlayGameCb;
    private boolean memOptimize = false, highPerfGpu = false,
            disableLaunchWrapper = false, disableLwjglAgent = false;
    /** 自动备份存档（每 30 分钟一次，默认关闭）；lastSavesBackupMs 为上次自动备份时间 */
    private boolean autoBackupSaves = false;
    private long lastSavesBackupMs = 0L;
    private Timeline autoBackupTimer;
    private Label saveBakInfoLabel;
    private Pane bgLayer, bgDim, bgTint;   // 自定义背景图层 + 暗色蒙版层 + 全局色调层（root 最底层）
    private Color bgDomColor;                 // 背景图主打色（直方图主色，全 UI 文字配色依据）
    private String textThemeMemo;             // 当前文字主题变量串（防重复 setStyle 触发全树样式失效）
    private final java.util.Map<Label, String> adaptiveTextStyles = new java.util.WeakHashMap<>();
    private ImageView bgThumb;           // 设置页背景图缩略图
    private Label bgNote;                // 设置页背景图状态说明
    private Slider dimSlider;            // 背景蒙版滑块（字段：调试导航钩子需触达）

    /* ---- 背景容器（自定义背景图+蒙版，root 最底层） ---- */
    private StackPane bgWrap;

    /* ---- iOS 26 液态玻璃（模块卡片/导航栏）：所有卡片共用同一套实时玻璃渲染 ---- */

    private Image glassBackdrop;                       // 实时渲染的卡片后背景图（壁纸+蒙版），null=无背景（默认纯色底）

    private Image glassFrost;                          // 背景磨砂图（blur+saturate，liquid-glass-react 等价 backdrop-filter）

    private Timeline glassDebounce;                    // 窗口尺寸变化防抖（字段防 GC）

    private Timeline glassApplyDebounce;               // 动态节点增删防抖（只补套不重建背景）

    private Timeline glassSettle;                      // 滚动停稳补一次全质量重绘（字段防 GC）

    private long glassDimTick;                         // 蒙版拖动时玻璃重合成节流时间戳


    private int glassVer;                              // 背景版本号，重建后自增

    // 玻璃画布/兜底图/几何缓存挂在 node.getProperties()（不占全局 Map，节点销毁即释放）

    private double glassTw, glassTh;                   // 快照瞬间 bgWrap 的逻辑尺寸：采样换算只认快照基准，杜绝布局时序错位

    private Rectangle bgClip;                          // bgWrap 的圆角裁剪（与 shell 同界，快照会被它裁掉一圈）
    private double glassCropX, glassCropY;             // 快照裁剪偏移（裁剪框在 bgWrap 坐标里的原点）
    private double glassSnapW, glassSnapH;             // 快照内容区的逻辑尺寸（下载剪范围，比整窗小一圈）
    private static final boolean GLASS_DBG = false;   // 玻璃诊断日志（定位错位时临时开启）
    private long glassDrawCount;                       // 诊断用：面板绘制计数

    private long glassLiveFire;                       // 诊断用：滚动脉冲触发计数（vvalue 变化）
        private long glassLiveReq;                       // 诊断用：requestGlassLive 调用计数
    private long glassStyleN;                        // 诊断用：applyGlassStyle 调用计数
    private long glassWRec;                          // 诊断用：walk 卡记录计数

    private void glassDiag(String s) {
        // "noclip" 是 verify-jar 校验标记：drawGlassPanel 绝不用 g.clip()（OpenJFX JDK-8295062/8352209
        // clip 泄漏 VRAM 致渲染循环 NPE 永久中断）。注意：GLASS_DBG=false 时 javac 会把 guard 后的
        // 死代码全部折叠消除，所以标记只能放在 guard 之前的无条件语句里。
        s = "filter-only noclip " + s;
        if (!GLASS_DBG) return;
        try {
            Files.writeString(Path.of("glass-diag.log").toAbsolutePath(),
                    LocalTime.now().format(TIME) + " " + s + System.lineSeparator(),
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (Exception ignored) { }
    }

    private static void dumpImagePpm(Image img, String name) {
        if (img == null) return;
        try {
            int w = (int) img.getWidth(), h = (int) img.getHeight();
            PixelReader pr = img.getPixelReader();
            if (pr == null || w < 2 || h < 2) return;
            byte[] px = new byte[w * h * 3];
            int i = 0;
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    Color c = pr.getColor(x, y);
                    px[i++] = (byte) Math.round(c.getRed() * 255);
                    px[i++] = (byte) Math.round(c.getGreen() * 255);
                    px[i++] = (byte) Math.round(c.getBlue() * 255);
                }
            }
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            bo.write(("P6\n" + w + " " + h + "\n255\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            bo.write(px);
            Files.write(Path.of(name).toAbsolutePath(), bo.toByteArray());
        } catch (Exception ignored) { }
    }



    /* ---- 联机（SakuraFrp）页 ---- */
    private VBox frpPage;
    /** 「我的服务器」二级页（点服务器行进入，内容按服务器动态构建） */
    private VBox srvDetailPage;
        private Label frpStatusLabel;
    private TextField frpAccessKeyField, frpTunnelInput;
    private PasswordField frpAccessKeyPw;
    private Button frpToggleBtn, frpAddTunnelBtn, frpDelTunnelBtn;
    private ListView<String> frpTunnelList;
    private TextArea frpLogArea;
    private Timeline frpTicker;

    /* ---- 下载模块：一级容器 + 两个二级子页 ---- */
    private VBox downloadHubPage, modDlPage;
    private StackPane downloadHubContentHolder;   // 下载模块内 Tab 切换的内容容器
    private Pane detailReturnPage;                // 版本详情页「返回列表」的落点（下载模块 or 版本管理）
    private ToggleButton dlHubTabVers, dlHubTabMods;
    /* ---- 自定义下载（任意直链，多线程分片 + 队列） ---- */
    private ToggleButton dlHubTabCustom;
    private VBox customDlPage;
    private TextArea customUrlsArea;
    private TextField customDirField;
    /** 自定义下载目录（持久化到 config.json）：空 = 跟随 Windows「下载」文件夹 */
    private String customDlDir = "";
    private Button customStartBtn, customPauseBtn, customCancelBtn, customOpenBtn;
    private ProgressBar customBar;
    private Label customStatus, customHistoryLabel;
    private VBox customTaskRows;
    private Timeline customPoll;
    private boolean dlQueueRunning, dlQueueStop;
    private long customLastBytes, customLastMs;
    private final List<DlTask> dlTasks = new ArrayList<>();

    /** 自定义下载队列里的一个任务 */
    private static final class DlTask {
        final String url;
        final String name;
        String state = "等待";
        String error = "";
        Path path;
        DlTask(String url, String name) { this.url = url; this.name = name; }
    }
    private TextField modDlSearch;
    private ComboBox<String> modDlMcVersion, modDlLoader, modDlSort, modDlTargetVer;
    private ComboBox<String> modDlCat;   // 分类下拉（Modrinth/CurseForge 共通分类）
    private String modDlCategory = "";   // 选中的分类（Modrinth slug，"" = 全部）
    private boolean modDlVerQuiet;               // 程序化改写版本下拉值时不触发搜索
    private boolean mcVerLoading, mcVerLoaded;   // 游戏版本清单获取状态（点击下载模块自动获取）
    private VBox modDlCards;   // Mod 搜索结果卡片容器（与头部同在一个 ScrollPane 内滚动）
    private Label modDlStatus;
    private ScrollPane modDlScroll;      // 统一滚动容器（一级列表页 / 二级版本页切换内容）
    /* ---- 收藏（模组/整合包/材质包/光影） ---- */
    private final List<FavEntry> favList = new ArrayList<>();   // 持久化到 config.json
    /* ---- 联机页「我的服务器」（持久化到 config.json，Server List Ping 查 Motd/延迟） ---- */
    private final List<ServerEntry> serverList = new ArrayList<>();
    private VBox srvCards;
    private Label srvStatus;
    private TextField srvNameField, srvAddrField;
    /* ---- 游戏管理页（截图 | 存档 两个 tab） ---- */
    private VBox savesBox, shotsBody, savesBody;
    private Label savesStatus;
    private ToggleGroup shotsTabG;
    /* ---- 版本设置页：资源包管理 ---- */
    private ListView<ResPackInfo> resPackList;
    private Label resPackDirLabel, resPackStatus;
    /* ---- 版本设置页：修复游戏文件 ---- */
    private Button vsRepairBtn;
    private Label vsRepairStatus;
    private VBox favPage, favCards;
    private Label favStatus;
    private VBox modDlListContent;       // 一级页：搜索 + 过滤 + 卡片列表
    private HBox modDlFilterRow;         // 过滤行（进二级页时「下载到」控件会临时搬走）
    private HBox modDlPageBar;           // 分页栏：上一页 + 页码 + 下一页
    private int modDlCurPage = 1;        // 当前页码（1 起）
    private long modDlTotal;             // 搜索命中总数（分页用）
    private long modDlSeq;               // 搜索请求序号（丢弃过期响应）
    private static final int MOD_PAGE_SIZE = 30;   // 每页条数（与旧版单次加载条数一致）
    private Label modDlTargetTip;
    private Button modDlBrowseBtn;
    /* ---- 下载子模块：整合包 / 光影 / 材质包（共用一套构建逻辑） ---- */
    private PackDl packModpack, packShader, packRes, packData;
    private ToggleButton dlHubTabPack, dlHubTabShader, dlHubTabRes, dlHubTabData, dlHubTabFav;
    private List<String> mcVerIds = List.of();   // 游戏版本清单缓存（填进各子模块版本下拉）

    /* ---- 版本设置页（单版本独立设置 + Mod 管理） ---- */
    private VBox verSetPage;
    private VBox vsContent;                 // 有选中版本时显示的设置内容
    private Label vsNoVer;                  // 未扫描到版本时的占位提示
    private ComboBox<String> vsIsolation, vsJava, vsMemOpt, vsLogin;
    private ToggleButton vsMemGlobal, vsMemAuto, vsMemCustom;
    private TextField vsServer, vsJvm, vsEnv;
    private Slider vsMemSlider;
    private Label vsJavaHint, vsMemUsed, vsMemAlloc, vsMemAutoNote;
    private ProgressBar vsMemBar;          // 深色段：已使用内存
    private ProgressBar vsMemAllocBar;     // 浅色段：已使用 + 游戏分配（叠在深色段下方）
    private boolean vsLoading;

    /* ---- 版本选择二级页面 + 自绘标题栏 ---- */
    private Button verSelBtn;
    private VBox verSelPage;
    private VBox verSelGroups;          // 版本分组卡片容器
    private double dragDX, dragDY;
    private Label appTitleLabel;        // 标题栏文字（含自定义信息，随设置刷新）
    private ImageView appTitleImage;    // 标题栏图片（图片模式）
    /** 启动器标题栏显示方式：none（无）/ default（默认）/ text（文本）/ image（图片） */
    private String titleMode = "default";
    private String titleText = "";      // 文本模式的标题文字（空 = 默认标题）
    private String titleImage = "";     // 图片模式的图片路径

    /* ---- 下载监控：右下角悬浮球 + 下载详情页（二级界面） ---- */
    private StackPane downloadBall;
    private Arc ballRing;
    private SVGPath ballIcon;
    /** 悬浮球是否处于「启动游戏」的下载阶段：图标显示电源键，点击即取消启动 */
    private boolean ballForLaunch;
    /** 本次启动是否被用户从悬浮球取消（取消时只弹提示条，不弹「启动失败」窗口） */
    private boolean launchCancelled;
    private Tooltip ballTip;
    private VBox downloadPage;
    private ProgressBar dlProg;
    private Label dlPhase, dlStats, dlSpeed, dlFail, dlNote;
    private ListView<Integer> dlList;
    private Timeline dlTicker;
    private PauseTransition ballAutoHide;
    private Button dlStopBtn;
    private Button dlCancelBtn;
    /** 下载详情页当前渲染了多少行，用于判断是否需要重建列表 */
    private int dlListCount = -1;
    /** 上一次重画文件列表时的进度签名，避免空转重绘几千行 */
    private long dlSig = -1;
    /** 当前速度/ETA：按已下字节实时增量做 EMA 平滑（上次采样的字节数与时刻） */
    private long dlLastLive, dlLastTickNs;
    private double dlSmoothBps;

    private static final String ICON_DOWNLOAD = "M12 2 V14 M7 9 L12 14 L17 9 M4 19 H20";
    /** 电源键图标（24x24 网格）：启动游戏的下载阶段显示，点击取消启动 */
    private static final String ICON_POWER = "M12 3 L12 12 M18.36 6.64 A9 9 0 1 1 5.64 6.64";
    private static final String ICON_DONE = "M5 13 L10 18 L19 6";
    private static final String ICON_FAIL = "M7 7 L17 17 M17 7 L7 17";

    public static void main(String[] args) { launch(args); }

    /** 从 jar 资源加载 logo PNG（打包时由 MakeIcon 生成，与界面 .logo 同款）。
     *  用资源图片比 Canvas.snapshot 更可靠地显示在 Windows 任务栏。 */
    private static Image loadLogo(String res) {
        try (java.io.InputStream in = App.class.getResourceAsStream(res)) {
            if (in == null) return null;
            return new Image(in);
        } catch (Exception e) {
            return null;
        }
    }

    /** 检测本机物理内存总量（MB）。取不到时返回 0，由调用方回退。 */
    static int detectTotalMemoryMB() {
        try {
            java.lang.management.OperatingSystemMXBean os =
                    java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            if (os instanceof com.sun.management.OperatingSystemMXBean sun) {
                long bytes = sun.getTotalMemorySize();
                if (bytes > 0) return (int) (bytes / (1024 * 1024));
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    /** 探测本机内存，确定内存滑块的 [最低, 上限] 区间；上限 = 本机物理内存。
     *  取不到物理内存时回退到 16384 MB。 */
    private void detectMemoryRange() {
        int total = detectTotalMemoryMB();
        if (total <= 0) {
            maxMemMB = 16384;
            return;
        }
        totalMemMB = total;
        // 上限向下取整到 256 的倍数，且不小于最低值
        int rounded = (total / 256) * 256;
        maxMemMB = Math.max(minMemMB, rounded);
    }

    /** 默认分配内存：取 4096 与本机上限的较小值，夹在 [最低, 上限] 内并取 256 整数倍。 */
    private int defaultMemory() {
        int base = Math.min(4096, maxMemMB);
        int v = Math.round(base / 256.0f) * 256;
        return Math.max(minMemMB, Math.min(v, maxMemMB));
    }

    /** PCL2 的内存自动分配算法（GetRam，PageSetupLaunch.xaml.vb）：
     *  目标档位随 Mod 数量上浮（T1 勉强带动 / T2 没啥问题 / T3 海量材质光影），
     *  再按「当前可用物理内存」四档扣减式分配——越高的档位，单位可用内存换到的分配额越少
     *  （0~T1 给 100%、T1~T2 给 70%、T2~T3 给 40%、T3~2T3 给 15%）。
     *  每次调用都按当下可用内存实时重算（与 PCL 一致）；breakdown 非空时写入估算明细。 */
    private int autoMemoryFor(String id, StringBuilder breakdown) {
        if (id == null || id.isBlank()) {
            int v = defaultMemory();
            if (breakdown != null) breakdown.append("未选择版本，按默认分配 ").append(v).append(" MB");
            return v;
        }
        int modCount = 0;
        try {
            for (MinecraftService.ModEntry e : mc.listMods(modsDirFor(id)))
                if (e.enabled()) modCount++;
        } catch (Exception ignored) {
        }
        // 目标档位（单位 GB）；modMin = 无论如何也要保证的最低限度
        double modMin, t1, t2, t3;
        if (!mc.getVersionLoader(id).isBlank()) {
            // 可装 Mod 的版本（Forge/NeoForge/Fabric/Quilt）
            modMin = 0.5 + modCount / 150.0;
            t1 = 1.5 + modCount / 90.0;
            t2 = 2.7 + modCount / 50.0;
            t3 = 4.5 + modCount / 25.0;
        } else {
            // 普通版本
            modMin = 0.5; t1 = 1.5; t2 = 2.5; t3 = 4.0;
        }
        double avail = 0;
        try {
            com.sun.management.OperatingSystemMXBean os =
                    (com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            avail = Math.round(os.getFreeMemorySize() / 1073741824.0 * 10) / 10.0;
        } catch (Exception ignored) {
        }
        double give = 0, a = avail, delta;
        delta = t1;                                        // 阶段一 0~T1，100%
        give += Math.min(a, delta); a -= delta;
        if (a >= 0.1) {
            delta = t2 - t1;                               // 阶段二 T1~T2，70%
            give += Math.min(a * 0.7, delta); a -= delta / 0.7;
        }
        if (a >= 0.1) {
            delta = t3 - t2;                               // 阶段三 T2~T3，40%
            give += Math.min(a * 0.4, delta); a -= delta / 0.4;
        }
        if (a >= 0.1) {
            delta = t3;                                    // 阶段四 T3~2T3，15%
            give += Math.min(a * 0.15, delta); a -= delta / 0.15;
        }
        give = Math.round(Math.max(give, modMin) * 10) / 10.0;
        int v = Math.max(minMemMB, Math.min((int) Math.floor(give * 1024), maxMemMB));
        if (breakdown != null) breakdown.append(String.format(
                "PCL GetRam 四档分配：Mod %d 个，可用内存 %.1f GB → %.1f GB（%d MB）",
                modCount, avail, give, v));
        return v;
    }

    /** 内存滑块下方的说明文字，包含检测到的本机内存。 */
    private String memRangeText() {
        String range = minMemMB + "–" + maxMemMB + " MB";
        if (totalMemMB > 0) {
            return String.format(I18n.t("可调范围 %s（本机内存 %d MB），改动自动保存"), range, totalMemMB);
        }
        return String.format(I18n.t("可调范围 %s，改动自动保存"), range);
    }

    /* ==================== 启动 ==================== */
    @Override
    public void start(Stage stage) {
        detectMemoryRange();          // 先探测本机物理内存，再构建设置页
        // UI 构建前先加载语言包（t() 在构建时求值；完整配置在入场后 loadConfig 复核）
        try {
            if (Files.exists(CONFIG)) {
                Config c0 = mapper.readValue(CONFIG.toFile(), Config.class);
                uiLang = c0.uiLang == null || c0.uiLang.isBlank() ? "zh" : c0.uiLang;
                I18n.load(uiLang);
            }
        } catch (Exception ignored) { }
        homePage = buildHome();
        versionsPage = buildVersions();
        detailPage = buildDetail();
        modDlPage = buildModDownload();
        packModpack = new PackDl("modpack", "整合包", null);
        packModpack.page = buildPackDownload(packModpack);
        packShader = new PackDl("shader", "光影", "shaderpacks");
        packShader.page = buildPackDownload(packShader);
        packRes = new PackDl("resourcepack", "材质包", "resourcepacks");
        packRes.page = buildPackDownload(packRes);
        packData = new PackDl("datapack", "数据包", "datapacks");
        packData.page = buildPackDownload(packData);
        downloadHubPage = buildDownloadHub();
        verSetPage = buildVerSettings();
        verSelPage = buildVerSelPage();
        downloadPage = buildDownloadPage();
        frpPage = buildFrp();
        terraPage = buildTerra();
        voxPage = buildVox();
        frpHubPage = buildFrpHub();
        shotsPage = buildShots();
        skinPage = buildSkin();
        settingsPage = buildSettings();
        logsPage = buildLogs();

        downloadBall = buildDownloadBall();
        musicBall = buildMusicBall();
        dlTicker = new Timeline(new KeyFrame(Duration.millis(400), e -> refreshDownload()));
        dlTicker.setCycleCount(Animation.INDEFINITE);
        ballAutoHide = new PauseTransition(Duration.seconds(6));
        ballAutoHide.setOnFinished(e -> hideBall());

        HBox content = new HBox(18, buildRail(), buildCenter());
        content.setPadding(new Insets(6, 18, 18, 18));
        HBox.setHgrow(content.getChildren().get(1), Priority.ALWAYS);

        // 自绘标题栏（去掉系统白边）+ 整块玻璃外壳
        Pane titleBar = buildTitleBar(stage);
        VBox shell = new VBox(titleBar, content);
        shell.getStyleClass().add("shell");
        VBox.setVgrow(content, Priority.ALWAYS);

        // 自定义背景图层（最底）+ 暗色蒙版层；未设背景图时窗口保持纯色外壳底（不加装饰图层）
        bgLayer = new Pane();
        bgLayer.getStyleClass().add("bg-image");
        bgLayer.setVisible(false);
        bgLayer.setManaged(false);
        bgDim = new Pane();
        bgDim.getStyleClass().add("bg-dim");
        bgDim.setVisible(false);
        bgDim.setManaged(false);
        // 背景图裁剪到主页面（玻璃外壳）的圆角范围内，不溢出到窗口边距
                bgWrap = new StackPane(bgLayer, bgDim);
        bgWrap.getStyleClass().add("bg-base");   // 无壁纸时的默认底色，随 bgWrap 进玻璃快照
        bgClip = new Rectangle();
        bgClip.setArcWidth(48);   // Rectangle arc = 2×半径，与 .shell（radius 24）圆角一致
        bgClip.setArcHeight(48);
        bgClip.widthProperty().bind(shell.widthProperty());
        bgClip.heightProperty().bind(shell.heightProperty());
        bgClip.layoutXProperty().bind(shell.layoutXProperty());
        bgClip.layoutYProperty().bind(shell.layoutYProperty());
        bgWrap.setClip(bgClip);

        // 全局色调层：与玻璃卡片的色调填充同参数铺满卡缝（bgWrap 之上、shell 之下），

        // 卡缝与卡内同调，消除卡缝与卡内的色调断条；

        // 不进 bgWrap 快照（玻璃采样源），卡片不会双重叠加色调

        bgTint = new Pane();

        bgTint.setMouseTransparent(true);

        bgTint.setVisible(false);

        bgTint.setManaged(false);



        // 悬浮球叠在最上层，固定在右下角

        StackPane root = new StackPane(bgWrap, bgTint, shell, downloadBall, musicBall);

        StackPane.setAlignment(downloadBall, Pos.BOTTOM_RIGHT);
        StackPane.setAlignment(musicBall, Pos.BOTTOM_RIGHT);

        StackPane.setMargin(shell, new Insets(10));

        StackPane.setMargin(downloadBall, new Insets(0, 34, 34, 0));
        StackPane.setMargin(musicBall, new Insets(0, 34, 34, 0));

        rootPane = root;
        hardenComboPopups(root);   // 全部下拉弹层文字锁固定深色（白底弹层防白字）
        installPressAnim(root);    // PCL2 同款按钮按压缩放（按下 0.955，松开回弹）
        splashLayer = buildSplash();
        rootPane.getChildren().add(splashLayer);   // 开屏层盖最上（stage.show 前入树，首帧即有内容）



        // 色调层与壁纸同范围裁剪（同一圆角），缝隙色调与卡内严格同界

        Rectangle tintClip = new Rectangle();

        tintClip.setArcWidth(48);

        tintClip.setArcHeight(48);

        tintClip.widthProperty().bind(shell.widthProperty());

        tintClip.heightProperty().bind(shell.heightProperty());

        tintClip.layoutXProperty().bind(shell.layoutXProperty());

        tintClip.layoutYProperty().bind(shell.layoutYProperty());

        bgTint.setClip(tintClip);



                Scene scene = new Scene(root, 1180, 760);
        mainScene = scene;
        scene.setFill(Color.TRANSPARENT);
        installCss(scene);
        installModDrop(scene);   // 拖入 .jar / 整合包压缩包自动安装
        installWheelBoost(scene);   // 滚轮加速（所有可滚区域）
        installSearch(scene);       // Ctrl+K 全局搜索面板
        // 诊断：事件是否进入场景（配合 yhcl.log 判定"点击/滚轮无反应"是事件链断了还是动作链断了）
        scene.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED, e ->
                Launcher.diag("MOUSE_PRESSED target=" + e.getTarget()));
        scene.addEventFilter(ScrollEvent.SCROLL, e ->
                Launcher.diag("SCROLL target=" + e.getTarget()));
        // FX 线程未捕获异常（事件处理器抛出的异常最终落到这里）
        Thread.currentThread().setUncaughtExceptionHandler((t, ex) -> {
            Launcher.diag("FX UNCAUGHT: " + ex);
            for (StackTraceElement el : ex.getStackTrace()) Launcher.diag("    at " + el);
        });
        // 下拉弹窗/对话框等新窗口出现时同样加速滚轮
        javafx.stage.Window.getWindows().addListener(
                (javafx.collections.ListChangeListener<javafx.stage.Window>) ch -> {
            while (ch.next()) for (javafx.stage.Window w : ch.getAddedSubList()) {
                if (w.getScene() != null) installWheelBoost(w.getScene());
                else w.sceneProperty().addListener((o, a, b) -> installWheelBoost(b));
            }
        });

        // frp 日志回调 + 状态刷新定时器
        frp.setLogCallback(this::frpLog);
        frpTicker = new Timeline(new KeyFrame(Duration.millis(500), e -> refreshFrpUi()));
        frpTicker.setCycleCount(Animation.INDEFINITE);

        stage.initStyle(StageStyle.TRANSPARENT);   // 无系统边框，用自绘标题栏
        stage.setTitle("YHCL · Minecraft 启动器");
        stage.setScene(scene);
        stage.setMinWidth(980);
        stage.setMinHeight(660);
        installEdgeResize(scene, stage);   // 无系统边框：鼠标滑到窗口边缘拖拽缩放
        for (Image logo : new Image[]{
                loadLogo("/logo-256.png"), loadLogo("/logo-64.png"), loadLogo("/logo-32.png")}) {
            if (logo != null) stage.getIcons().add(logo);   // 资源缺失时跳过，避免 getIcons() 收 null 直接崩溃
        }
        stage.setOnCloseRequest(e -> {
            // 只有「正在下载」才收进托盘等待完成；空闲时关闭即退出
            boolean downloading = mc.monitor.running() && trayIcon != null;
            if (downloading) {
                e.consume();
                exitAfterDownload = true;
                stage.hide();
                try {
                    trayIcon.displayMessage("YHCL · 下载进行中",
                            "已最小化到托盘，下载完成后启动器会自动关闭",
                            java.awt.TrayIcon.MessageType.INFO);
                } catch (Exception ignored) { }
                return;
            }
            shutdownLauncher();
        });
        // 窗口尺寸变化 → 防抖重建液态玻璃背景
        stage.widthProperty().addListener((o, a, b) -> scheduleGlassRefresh());
        stage.heightProperty().addListener((o, a, b) -> scheduleGlassRefresh());
        stage.show();
        mainStage = stage;
        Platform.setImplicitExit(false);   // 托盘常驻：主窗隐藏后 JavaFX 运行时不能自动退出
        installTray();   // 托盘常驻：关闭窗口不退出，下载完成弹系统通知
        Platform.runLater(this::scheduleGlassRefresh);   // 首轮布局完成后套上玻璃

        if (GLASS_DBG) {   // 调试导航钩子：启动时读 glass-nav.txt 直达指定页面（交付版 GLASS_DBG=false 不生效）
            try {
                String nav = Files.readString(Path.of("glass-nav.txt").toAbsolutePath()).trim();
                Platform.runLater(() -> {
                    if (nav.startsWith("settings")) showPage(settingsPage, "设置");
                    if (nav.startsWith("settings-v:")) {
                        final double v = Double.parseDouble(nav.substring("settings-v:".length()));
                        PauseTransition t1 = new PauseTransition(Duration.millis(4000));
                        t1.setOnFinished(ev -> {
                            for (Node nd : settingsPage.lookupAll(".scroll-pane")) {
                                if (nd instanceof ScrollPane sp) { sp.setVvalue(v); }
                            }
                        });
                        t1.play();
                    }
                    if (nav.startsWith("settings-dim:")) {
                        final double v = Double.parseDouble(nav.substring("settings-dim:".length()));
                        PauseTransition t1 = new PauseTransition(Duration.millis(4000));
                        t1.setOnFinished(ev -> {
                            if (dimSlider != null) dimSlider.setValue(v);   // 0~80，走监听器触发玻璃重合成
                        });
                        t1.play();
                    }
                    if ("settings-bottom".equals(nav)) {
                        PauseTransition t1 = new PauseTransition(Duration.millis(4000));
                        t1.setOnFinished(ev -> {
                            for (Node nd : settingsPage.lookupAll(".scroll-pane")) {
                                if (nd instanceof ScrollPane sp) { sp.setVvalue(1.0); }
                            }
                        });
                        t1.play();
                    }
                    if ("settings-drag".equals(nav)) {
                        PauseTransition t1 = new PauseTransition(Duration.millis(4000));
                        t1.setOnFinished(ev -> {
                            for (Node nd : settingsPage.lookupAll(".scroll-pane")) {
                                if (nd instanceof ScrollPane sp) {
                                    Timeline drag = new Timeline();
                                    for (int i = 1; i <= 24; i++) {
                                        final double v = i / 24.0;
                                        drag.getKeyFrames().add(new KeyFrame(Duration.millis(35L * i), e2 -> sp.setVvalue(v)));
                                    }
                                    drag.play();
                                }
                            }
                        });
                        t1.play();
                    }
                });
            } catch (Exception ignored) { }
        }
        // 隐藏启动器模式下窗口被 hide 不退出应用
        Platform.setImplicitExit(false);

        // 开屏动画：入场（logo 浮现 + 错峰上浮）播完 → 初始化 → 主页入场与开屏淡出交叉交接
        playSplashIn(() -> {
            loadConfig();
            detectLocalGameDir();
            mc.cleanupTrash();   // 清理上次删除时被占用、没删净的版本目录
            ensureJavaOnFirstRun();
            refreshInstalled();
            showPage(homePage, "首页");
            i18nDiagLeft = 100;
            translateTree(rootPane);   // 非中文启动时全树翻译（构建时 t() 只覆盖了部分文案）
            log("YHCL 已启动。游戏目录：" + mc.gameDir);
            silentRefresh();
            startFxWatchdog();
            checkUpdateInBackground();
            playSplashOut(() -> rootPane.getChildren().remove(splashLayer));
        });
    }

    /** 启动后检查更新：按「更新提示」设置决定自动下载、弹窗提示、仅重大更新提示或完全关闭 */
    private void checkUpdateInBackground() {
        if ("off".equals(updateMode)) return;
        pool.submit(() -> {
            try {
                UpdateChecker.Latest l = UpdateChecker.check(Launcher.VERSION);
                if (l == null) return;
                String mode = updateMode;
                if ("off".equals(mode)) {
                    log("发现新版本 " + l.tag() + "（已关闭更新提示），可在设置页手动检查");
                    return;
                }
                if ("critical".equals(mode) && !isCriticalUpdate(l.tag())) {
                    log("发现小版本更新 " + l.tag() + "（仅提示重大漏洞更新），已跳过提示");
                    return;
                }
                if ("auto".equals(mode)) {
                    log("发现新版本 " + l.tag() + "，按设置自动下载更新…");
                    Platform.runLater(() -> autoApplyUpdate(l));
                    return;
                }
                Platform.runLater(() -> {
                    log("发现新版本 " + l.tag() + "（来源：" + l.source() + "），可立即更新");
                    showUpdateFoundDialog(l);
                });
            } catch (Exception ignored) { }   // 断网/仓库不可达时安静跳过，不影响正常使用
        });
    }

    /** 「有新版本时自动下载」：静默下载并替换 exe，完成后自动重启；失败则退回手动更新提示 */
    private void autoApplyUpdate(UpdateChecker.Latest up) {
        Path exe = currentExePath();
        if (exe == null) {
            showToast("发现新版本 " + up.tag() + "，设置页可手动更新", false);
            return;
        }
        showToast("正在自动更新到 " + up.tag() + "…", false);
        pool.submit(() -> {
            Path tmp = exe.resolveSibling(exe.getFileName().toString() + ".new");
            try {
                UpdateChecker.download(up, tmp, (d, t) -> { });
                long size = Files.size(tmp);
                if (size < 3L * 1024 * 1024 || !isPeFile(tmp)) {   // 防止把错误页/半截文件当成 exe
                    Files.deleteIfExists(tmp);
                    throw new IOException("下载文件校验失败（" + size + " 字节）");
                }
                Files.move(tmp, exe, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                log("自动更新完成：" + exe + "（" + size + " 字节），准备重启");
                Platform.runLater(() -> relaunchApplication(exe));
            } catch (Exception e) {
                try { Files.deleteIfExists(tmp); } catch (Exception ignored) { }
                log("自动更新失败：" + e.getMessage() + "，可在设置页手动更新");
                Platform.runLater(() -> showToast("自动更新失败，可在设置页手动更新", true));
            }
        });
    }

    /** 是否为重大更新：主/次版本号提升（如 0.1.x → 0.2.x、1.0） */
    private static boolean isCriticalUpdate(String tag) {
        java.util.regex.Matcher cur = java.util.regex.Pattern.compile("(\\d+)\\.(\\d+)")
                .matcher(Launcher.VERSION);
        java.util.regex.Matcher nw = java.util.regex.Pattern.compile("(\\d+)\\.(\\d+)").matcher(tag == null ? "" : tag);
        if (!cur.find() || !nw.find()) return false;
        int c1 = Integer.parseInt(cur.group(1)), c2 = Integer.parseInt(cur.group(2));
        int n1 = Integer.parseInt(nw.group(1)), n2 = Integer.parseInt(nw.group(2));
        return n1 > c1 || (n1 == c1 && n2 > c2);
    }

    /** FX 线程心跳（看门狗线程写） */
    private volatile long fxBeatMs;

    /**
     * FX 线程卡死看门狗：每 2 秒投一次心跳，超过 6 秒没被消费就判定界面假死，
     * 把全线程栈写进 yhcl.log 留下现场（此类冻结事后无法从代码静态定位）。
     */
    private void startFxWatchdog() {
        AtomicBoolean reported = new AtomicBoolean();
        Thread t = new Thread(() -> {
            while (true) {
                try { Thread.sleep(2000); } catch (InterruptedException e) { return; }
                long at = System.currentTimeMillis();
                Platform.runLater(() -> fxBeatMs = at);
                if (at - fxBeatMs > 6000 && reported.compareAndSet(false, true)) {
                    StringBuilder sb = new StringBuilder("FX 线程疑似冻结，全线程栈：\n");
                    for (var e : Thread.getAllStackTraces().entrySet()) {
                        Thread th = e.getKey();
                        sb.append('"').append(th.getName()).append("\" ").append(th.getState()).append('\n');
                        for (StackTraceElement f : e.getValue()) sb.append("    at ").append(f).append('\n');
                    }
                    Launcher.diag(sb.toString());
                }
                if (at - fxBeatMs < 6000) reported.set(false);
            }
        }, "yhcl-fx-watchdog");
        t.setDaemon(true);
        t.start();
    }

    private void installCss(Scene scene) {
        var url = getClass().getResource(DARKSLATE_CSS);
        if (url != null) scene.getStylesheets().add(url.toExternalForm());
    }

        /* ==================== 自绘标题栏 + 液态玻璃背景 ==================== */

    /** 自绘标题栏：应用名 + 最小化/关闭按钮，整条空白区域可拖动窗口 */
    private Pane buildTitleBar(Stage stage) {
        appTitleLabel = new Label("YHCL · Minecraft 启动器");
        appTitleLabel.getStyleClass().addAll("muted-2", "small");
        appTitleImage = new ImageView();
        appTitleImage.setFitHeight(20);
        appTitleImage.setPreserveRatio(true);
        appTitleImage.setSmooth(true);
        appTitleImage.setVisible(false);
        appTitleImage.setManaged(false);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Button minBtn = new Button("—");
        minBtn.getStyleClass().add("win-btn");
        minBtn.setOnAction(e -> stage.setIconified(true));
        Button closeBtn = new Button("✕");
        closeBtn.getStyleClass().addAll("win-btn", "win-close");
        closeBtn.setOnAction(e -> shutdownLauncher());
        HBox bar = new HBox(6, appTitleImage, appTitleLabel, spacer, minBtn, closeBtn);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(12, 14, 0, 20));
        // 拖动窗口（按住标题栏空白处）
        bar.setOnMousePressed(e -> {
            dragDX = stage.getX() - e.getScreenX();
            dragDY = stage.getY() - e.getScreenY();
        });
        bar.setOnMouseDragged(e -> {
            // 可自由拖出屏幕范围（不再限制在可视区内）
            stage.setX(e.getScreenX() + dragDX);
            stage.setY(e.getScreenY() + dragDY);
        });
        refreshTitleText();   // 按已保存的标题栏模式初始化（无/默认/文本/图片）
        return bar;
    }

    /** 窗口所在屏幕的可视区域（已排除任务栏）：拉伸/恢复窗口尺寸时用，避免压住任务栏 */
    private static javafx.geometry.Rectangle2D visualBoundsOf(Stage stage) {
        double cx = stage.getX() + stage.getWidth() / 2;
        double cy = stage.getY() + stage.getHeight() / 2;
        for (javafx.stage.Screen s : javafx.stage.Screen.getScreens()) {
            javafx.geometry.Rectangle2D b = s.getBounds();
            if (cx >= b.getMinX() && cx < b.getMaxX() && cy >= b.getMinY() && cy < b.getMaxY())
                return s.getVisualBounds();
        }
        return javafx.stage.Screen.getPrimary().getVisualBounds();
    }

    /** 无边框窗口边缘拖拽缩放：鼠标滑到四边/四角（8px 热区）变调整光标，按住拖动改窗口尺寸；拖完即存配置 */
    private void installEdgeResize(Scene scene, Stage stage) {
        final double M = 8;
        final double[] start = new double[4];
        final double[] press = new double[2];
        final boolean[] resizing = {false};
        final int[] dir = {0};
        scene.addEventFilter(MouseEvent.MOUSE_MOVED, e -> {
            if (resizing[0]) return;
            double x = e.getScreenX() - stage.getX();
            double y = e.getScreenY() - stage.getY();
            double w = stage.getWidth(), h = stage.getHeight();
            // R角（圆角 24px 范围）优先判对角：角部只给对角拉伸，不出现横向/竖向光标；
            // 四边中段（8px 热区）才给单向拉伸
            final double C = 24;
            int d;
            if (x < C && y < C) d = 5;                    // 左上角 → 左上/右下对角
            else if (x > w - C && y < C) d = 6;           // 右上角 → 右上/左下对角
            else if (x < C && y > h - C) d = 9;           // 左下角 → 左下/右上对角
            else if (x > w - C && y > h - C) d = 10;      // 右下角 → 右下/左上对角
            else if (x < M) d = 1;
            else if (x > w - M) d = 2;
            else if (y < M) d = 4;
            else if (y > h - M) d = 8;
            else d = 0;
            dir[0] = d;
            scene.setCursor(switch (d) {
                case 1 -> Cursor.W_RESIZE; case 2 -> Cursor.E_RESIZE;
                case 4 -> Cursor.N_RESIZE; case 8 -> Cursor.S_RESIZE;
                case 5 -> Cursor.NW_RESIZE; case 6 -> Cursor.NE_RESIZE;
                case 9 -> Cursor.SW_RESIZE; case 10 -> Cursor.SE_RESIZE;
                default -> null;
            });
        });
        scene.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
            if (dir[0] == 0 || e.getButton() != MouseButton.PRIMARY) return;
            resizing[0] = true;
            start[0] = stage.getX(); start[1] = stage.getY();
            start[2] = stage.getWidth(); start[3] = stage.getHeight();
            press[0] = e.getScreenX(); press[1] = e.getScreenY();
            e.consume();   // 拦下标题栏拖动/按钮点击，避免缩放时误拖窗口
        });
        scene.addEventFilter(MouseEvent.MOUSE_DRAGGED, e -> {
            if (!resizing[0]) return;
            double dx = e.getScreenX() - press[0], dy = e.getScreenY() - press[1];
            int d = dir[0];
            double minW = stage.getMinWidth(), minH = stage.getMinHeight();
            // 右/下边界在拉伸时保持不动，只改尺寸；左/上拉伸的位置由「固定边 - 新尺寸」反推。
            // 这样尺寸被最小尺寸卡住时，窗口不会再整体平移（否则表现为「拖左边却在移动窗口」）
            double right = start[0] + start[2], bottom = start[1] + start[3];

            double nw = start[2], nh = start[3];
            if ((d & 2) != 0) nw = start[2] + dx;          // 右边
            if ((d & 8) != 0) nh = start[3] + dy;          // 下边
            if ((d & 1) != 0) nw = start[2] - dx;          // 左边
            if ((d & 4) != 0) nh = start[3] - dy;          // 上边

            nw = Math.max(minW, nw);
            nh = Math.max(minH, nh);

            double nx = (d & 1) != 0 ? right - nw : start[0];
            double ny = (d & 4) != 0 ? bottom - nh : start[1];
            stage.setX(nx); stage.setY(ny);
            stage.setWidth(nw); stage.setHeight(nh);
            e.consume();
        });
        scene.addEventFilter(MouseEvent.MOUSE_RELEASED, e -> {
            if (resizing[0]) {
                resizing[0] = false;
                syncWindowSizeBox();   // 手拉后「窗口大小」显示自定义（与预设一致则显示预设）
                saveConfig();          // 拖完即存，下次启动恢复该尺寸
                e.consume();
            }
        });
    }

    /** 刷新启动器标题：按「标题栏」设置显示 无 / 默认 / 文本 / 图片 */
    private void refreshTitleText() {
        String base = "YHCL · Minecraft 启动器";
        String mode = titleMode == null || titleMode.isBlank() ? "default" : titleMode;
        Image img = "image".equals(mode) ? loadTitleImage() : null;
        boolean showImage = img != null;

        String text;
        if ("none".equals(mode) || showImage) text = "";
        else if ("text".equals(mode)) text = (titleText == null || titleText.isBlank()) ? base : titleText.trim();
        else text = base;

        if (appTitleLabel != null) {
            appTitleLabel.setText(text);
            appTitleLabel.setVisible(!text.isBlank());
            appTitleLabel.setManaged(!text.isBlank());
        }
        if (appTitleImage != null) {
            appTitleImage.setImage(showImage ? img : null);
            appTitleImage.setVisible(showImage);
            appTitleImage.setManaged(showImage);
        }
        if (mainStage != null) mainStage.setTitle(text.isBlank() ? base : text);
    }

    /** 图片模式读取标题图片；路径无效或读取失败返回 null（回落到默认文字） */
    private Image loadTitleImage() {
        if (titleImage == null || titleImage.isBlank()) return null;
        try {
            Image img = new Image(Path.of(titleImage).toUri().toString());
            return img.isError() ? null : img;
        } catch (Exception ex) {
            return null;
        }
    }

    /** 「清除图片」按钮：取消标题栏图片选择，标题栏回落为默认文字 */
    private Button makeClearTitleImageBtn(ImageView preview, Label note) {
        Button clear = new Button("清除图片");
        clear.getStyleClass().add("ghost-btn");
        clear.setOnAction(e -> {
            titleImage = "";
            if (preview != null) preview.setImage(null);
            if (note != null) note.setText("未选择（显示默认文字）");
            clear.setVisible(false);
            clear.setManaged(false);
            saveConfig();
            refreshTitleText();
        });
        return clear;
    }

    /** 应用「窗口大小」到启动器主窗口（默认 1024x700；具体分辨率按可视区收缩，不越过任务栏） */
    private void applyLauncherWindowSize(String v) {
        if (mainStage == null || v == null) return;
        int w = 1024, h = 700;
        if (!"default".equalsIgnoreCase(v) && !"自定义".equals(v)) {
            int xi = v.toLowerCase().indexOf('x');
            if (xi <= 0) return;
            try {
                w = Integer.parseInt(v.substring(0, xi).trim());
                h = Integer.parseInt(v.substring(xi + 1).trim());
            } catch (NumberFormatException ex) {
                return;
            }
        }
        javafx.geometry.Rectangle2D vb = visualBoundsOf(mainStage);
        mainStage.setWidth(Math.max(980, Math.min(w, vb.getWidth())));
        mainStage.setHeight(Math.max(660, Math.min(h, vb.getHeight())));
    }

    /** 手拉窗口后同步「窗口大小」：匹配预设则选中预设并移除「自定义」，否则临时加入并选中「自定义」 */
    private void syncWindowSizeBox() {
        if (sizeBox == null || mainStage == null) return;
        int w = (int) Math.round(mainStage.getWidth());
        int h = (int) Math.round(mainStage.getHeight());
        String hit = null;
        if (w == 1024 && h == 700) hit = "默认";
        else {
            for (String it : new String[]{"1600x900", "1920x1080", "2560x1440"}) {
                int xi = it.indexOf('x');
                if (w == Integer.parseInt(it.substring(0, xi))
                        && h == Integer.parseInt(it.substring(xi + 1))) {
                    hit = it;
                    break;
                }
            }
        }
        if (hit != null) {
            windowSize = "默认".equals(hit) ? "default" : hit;
            sizeBox.getItems().remove("自定义");
            sizeBox.setValue(hit);
        } else {
            windowSize = "自定义";
            if (!sizeBox.getItems().contains("自定义")) sizeBox.getItems().add("自定义");
            sizeBox.setValue("自定义");
        }
    }

    /* ==================== 离线皮肤：自定义皮肤导入 / 预览 ==================== */

    /** 导入自定义皮肤 PNG（64x64 或 64x32），复制到启动器数据目录并预览 */
    private void onImportSkin() {
        FileChooser fc = new FileChooser();
        fc.setTitle("选择皮肤 PNG");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("皮肤图片 (*.png)", "*.png"));
        File f = fc.showOpenDialog(mainStage);
        if (f == null) return;
        try {
            Image img = new Image(f.toURI().toString());
            if (img.isError()) throw new IOException("无法读取该图片");
            int w = (int) img.getWidth(), h = (int) img.getHeight();
            if (!((w == 64 && h == 64) || (w == 64 && h == 32))) {
                alert("皮肤尺寸不支持", "皮肤图片必须是 64x64 或 64x32 像素，当前 " + w + "x" + h + "。");
                return;
            }
            Path dir = Launcher.appDir().resolve("skins");
            Files.createDirectories(dir);
            Path dest = dir.resolve("custom-skin.png");
            Files.copy(f.toPath(), dest, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            customSkinFile = dest.toString();
            refreshSkinPreview();
            refreshHomeAvatar();
            saveConfig();
            log("离线自定义皮肤已导入：" + dest);
        } catch (Exception ex) {
            alert("导入皮肤失败", ex.getMessage());
        }
    }

    /** 刷新自定义皮肤预览与文件状态说明；导入按钮仅「自定义」模式可点 */
    private void refreshSkinPreview() {
        if (skinImportBtn != null) skinImportBtn.setDisable(!"custom".equals(offlineSkin));
        if (skinPreview == null) return;
        boolean ok = false;
        try {
            ok = customSkinFile != null && !customSkinFile.isBlank()
                    && Files.exists(Path.of(customSkinFile));
        } catch (Exception ignored) { }
        if (ok) {
            skinPreview.setImage(new Image(Path.of(customSkinFile).toUri().toString()));
            skinPreview.setVisible(true);
            skinPreview.setManaged(true);
            if (skinFileNote != null) skinFileNote.setText("已导入：" + Path.of(customSkinFile).getFileName());
        } else {
            skinPreview.setImage(null);
            skinPreview.setVisible(false);
            skinPreview.setManaged(false);
            if (skinFileNote != null)
                skinFileNote.setText("未导入皮肤（自定义/随机模式将使用默认 Steve/Alex 皮肤）");
        }
    }

    /* ==================== 首页账户头像 ==================== */

    /** 刷新首页头像：正版登录取该角色皮肤，否则取当前离线皮肤（自定义 / 默认 Steve、Alex / 正版同名） */
    private void refreshHomeAvatar() {
        if (homeAvatar == null) return;
        boolean ms = !accountToken.isBlank() && "microsoft".equals(accountType);
        String name = ms ? accountName : (userField != null ? userField.getText().trim() : "");
        final String initial = name.isBlank() ? "?" : name.substring(0, 1).toUpperCase(Locale.ROOT);
        final String uuid = accountUuid;
        final String ver = currentVersionId();
        pool.submit(() -> {
            Image head = null;
            try {
                byte[] png = ms ? Files.readAllBytes(mc.fetchSkin(uuid, false)) : offlineSkinPng(name, ver);
                if (png != null) head = headFromSkin(png);
            } catch (Exception ignored) {   // 没有皮肤 / 网络不通：保留首字母占位
            }
            final Image img = head;
            Platform.runLater(() -> applyHomeAvatar(img, initial));
        });
    }

    private void applyHomeAvatar(Image img, String initial) {
        if (homeAvatar == null) return;
        boolean has = img != null;
        homeAvatar.setImage(img);
        homeAvatar.setVisible(has);
        homeAvatar.setManaged(has);
        if (homeAvatarLetter != null) {
            homeAvatarLetter.setText(initial);
            homeAvatarLetter.setVisible(!has);
            homeAvatarLetter.setManaged(!has);
        }
    }

    /** 未登录时的头像贴图：official → 同名正版皮肤；导入过自定义皮肤就用它；否则取内置/版本 jar 的 Steve、Alex */
    private byte[] offlineSkinPng(String name, String ver) throws Exception {
        String mode = offlineSkin == null || offlineSkin.isBlank() ? "random" : offlineSkin;
        Path custom = null;
        try {
            if (customSkinFile != null && !customSkinFile.isBlank()) custom = Path.of(customSkinFile);
        } catch (Exception ignored) { }
        boolean hasCustom = custom != null && Files.isRegularFile(custom);
        if ("official".equals(mode)) {
            try {
                String uuid = mc.premiumUuidByName(name);
                return Files.readAllBytes(mc.fetchSkin(uuid, false));
            } catch (Exception e) {
                // 查不到/没皮肤：继续走下面的本地皮肤
            }
        }
        if (hasCustom) return Files.readAllBytes(custom);   // 导入过自定义皮肤：优先显示它
        return mc.defaultSkinPng(ver, "alex".equals(mode));
    }

    /** 从整张皮肤贴图裁出头像：取 8×8 原始像素后按 7 倍整数复制放大成 56×56（像素块锐利，与游戏内一致） */
    private static Image headFromSkin(byte[] png) {
        if (png == null || png.length == 0) return null;
        Image src = new Image(new ByteArrayInputStream(png));
        if (src.isError()) return null;
        int w = (int) src.getWidth(), h = (int) src.getHeight();
        if (w < 64 || h < 32) return null;
        int scale = Math.max(1, w / 64);
        int half = Math.max(0, scale / 2);      // HD 皮肤取每块的中心像素，缩回标准 8×8
        int[] pix = new int[64];                // 先取出 8×8 颜色
        PixelReader r = src.getPixelReader();
        int hx = 8 * scale, hy = 8 * scale;
        for (int y = 0; y < 8; y++)
            for (int x = 0; x < 8; x++)
                pix[y * 8 + x] = r.getArgb(hx + x * scale + half, hy + y * scale + half);
        int ox = 40 * scale, oy = 8 * scale;    // 帽子/头发层（旧版 64x32 皮肤没有这一层）
        if (w >= ox + 8 * scale && h >= oy + 8 * scale) {
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    int top = r.getArgb(ox + x * scale + half, oy + y * scale + half);
                    int a = (top >>> 24) & 0xFF;
                    if (a == 0) continue;
                    pix[y * 8 + x] = blendArgb(top, a, pix[y * 8 + x]);
                }
            }
        }
        // 代码里先放大成 56×56：不依赖 GPU 的缩放过滤，任何 DPI 下都是硬边像素块
        final int box = 56, factor = box / 8;
        WritableImage out = new WritableImage(box, box);
        var pw = out.getPixelWriter();
        for (int y = 0; y < box; y++)
            for (int x = 0; x < box; x++)
                pw.setArgb(x, y, pix[(y / factor) * 8 + (x / factor)]);
        return out;
    }

    /** 非预乘 ARGB 叠加：src 以 alpha 覆盖在 dst 上 */
    private static int blendArgb(int src, int a, int dst) {
        double sa = a / 255.0;
        int r = (int) Math.round(((src >> 16) & 0xFF) * sa + ((dst >> 16) & 0xFF) * (1 - sa));
        int g = (int) Math.round(((src >> 8) & 0xFF) * sa + ((dst >> 8) & 0xFF) * (1 - sa));
        int b = (int) Math.round((src & 0xFF) * sa + (dst & 0xFF) * (1 - sa));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /* ==================== 自定义背景图 ==================== */

    /** 选择自定义背景图：校验后复制到 YHCL/bg/ 并应用 */
    private void onChooseBg() {
        FileChooser fc = new FileChooser();
        fc.setTitle("选择背景图片");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("图片 (*.png *.jpg *.jpeg *.bmp)", "*.png", "*.jpg", "*.jpeg", "*.bmp"));
        File f = fc.showOpenDialog(mainStage);
        if (f == null) return;
        try {
            Image probe = new Image(f.toURI().toString(), false);
            if (probe.isError()) throw new IOException("无法读取该图片");
            String name = f.getName();
            String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "png";
            Path dir = Launcher.appDir().resolve("bg");
            Files.createDirectories(dir);
            Path dest = dir.resolve("custom-bg." + ext);
            Files.copy(f.toPath(), dest, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            customBgFile = dest.toString();
            applyCustomBg();
            saveConfig();
            backupBgFile(dest);   // 另存一份到用户目录，整个文件夹被删后也能恢复背景
            log("自定义背景图已设置：" + dest);
        } catch (Exception ex) {
            alert("设置背景图失败", ex.getMessage());
        }
    }

    /** 恢复默认背景（液态玻璃光斑） */
    private void onResetBg() {
        customBgFile = "";
        customBgDim = 0.35;
        applyCustomBg();
        saveConfig();
        log("已恢复默认背景");
    }

    /**
     * 按当前窗口大小适配背景图比例：以「能让背景图完整显示」的那一边（窗口宽或高）为基准，
     * 另一边按图片宽高比拉伸到对应长度，使窗口可视区域与图片同比例（cover 即等价完整显示）。
     */
    private void onFitWindowToBg() {
        if (customBgFile == null || customBgFile.isBlank()) {
            alert("未设置背景图", "请先选择一张背景图，再按背景图比例适配窗口。");
            return;
        }
        try {
            Image img = new Image(Path.of(customBgFile).toUri().toString());
            if (img.isError() || img.getWidth() <= 1) throw new IOException("背景图读取失败");
            double ratio = img.getWidth() / img.getHeight();
            Scene sc = mainStage.getScene();
            // 窗口边框（含标题栏）占用的宽高：背景铺满的是场景，而非整个窗口
            double chromeW = sc == null ? 0 : Math.max(0, mainStage.getWidth() - sc.getWidth());
            double chromeH = sc == null ? 0 : Math.max(0, mainStage.getHeight() - sc.getHeight());
            double sw = sc == null ? mainStage.getWidth() : sc.getWidth();
            double sh = sc == null ? mainStage.getHeight() : sc.getHeight();
            double minSw = Math.max(320, mainStage.getMinWidth() - chromeW);
            double minSh = Math.max(240, mainStage.getMinHeight() - chromeH);
            double nw, nh;
            if (sw / ratio <= sh) {
                // 以宽为基准时图片高度能完整放进窗口
                nw = sw;
                nh = sw / ratio;
            } else {
                // 以高为基准时图片宽度能完整放进窗口
                nh = sh;
                nw = sh * ratio;
            }
            nw = Math.max(minSw, nw);
            nh = Math.max(minSh, nh);
            mainStage.setWidth(nw + chromeW);
            mainStage.setHeight(nh + chromeH);
            log("窗口已按背景图比例适配：" + (int) (nw + chromeW) + " × " + (int) (nh + chromeH)
                    + "（背景 " + (int) img.getWidth() + " × " + (int) img.getHeight() + "）");
        } catch (Exception ex) {
            alert("适配失败", ex.getMessage());
        }
    }

    /* ==================== 背景音乐 ==================== */

    /** 选择背景音乐单曲：复制到 YHCL/music/ 作为播放列表（单曲）开始播放 */
    private void onChooseMusic() {
        javafx.stage.FileChooser fc = new javafx.stage.FileChooser();
        fc.setTitle("选择背景音乐");
        fc.getExtensionFilters().add(new javafx.stage.FileChooser.ExtensionFilter(
                "音频 (*.mp3 *.wav *.m4a *.aac *.aiff *.ogg *.flac)", "*.mp3", "*.wav", "*.m4a", "*.aac", "*.aiff", "*.ogg", "*.flac"));
        java.io.File f = fc.showOpenDialog(mainStage);
        if (f == null) return;
        try {
            Path dir = Launcher.appDir().resolve("music");
            Files.createDirectories(dir);
            Path dest = dir.resolve(f.getName());
            Files.copy(f.toPath(), dest, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            musicFile = dest.toString();
            musicDir = "";   // 单曲模式优先于文件夹
            musicIndex = 0;
            saveConfig();
            refreshPlaylist();
            playIndex(0);
            log("背景音乐已设置：" + dest);
        } catch (Exception ex) {
            alert("设置背景音乐失败", ex.getMessage());
        }
        refreshMusicRow();
    }

    /** 重新扫描播放列表（文件夹优先；单曲模式只含 musicFile） */
    private void refreshPlaylist() {
        musicPlaylist.clear();
        if (!musicDir.isBlank()) {
            Path d = Path.of(musicDir);
            if (Files.isDirectory(d)) {
                try (var s = Files.list(d)) {
                    s.filter(App::isMusicFile)
                      .sorted(java.util.Comparator.comparing(
                              p -> p.getFileName().toString().toLowerCase(java.util.Locale.ROOT)))
                      .forEach(musicPlaylist::add);
                } catch (Exception ex) {
                    log("扫描音乐文件夹失败：" + ex.getMessage());
                }
            }
        } else if (!musicFile.isBlank() && Files.exists(Path.of(musicFile))) {
            musicPlaylist.add(Path.of(musicFile));
        }
        if (musicPlaylist.isEmpty()) musicIndex = -1;
        else musicIndex = Math.floorMod(musicIndex, musicPlaylist.size());
    }

    /** 是否音频文件（播放列表扫描白名单） */
    private static boolean isMusicFile(Path p) {
        String n = p.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        return n.endsWith(".mp3") || n.endsWith(".wav") || n.endsWith(".m4a")
                || n.endsWith(".aac") || n.endsWith(".aiff") || n.endsWith(".ogg")
                || n.endsWith(".flac");
    }

    /** FLAC → WAV（缓存于 YHCL/cache/music/，原文件更新则重转）：JavaFX Media 不支持 flac。
     *  jflac 的 JavaSound SPI 由 shade ServicesResourceTransformer 合并 META-INF/services 提供。
     *  实测两个坑：① jflac 只支持 FLAC→同位深 PCM（24bit 源转 16bit 会 Unsupported conversion）；
     *  ② 转换流 frameLength=-1，AudioSystem.write(WAVE) 抛 "stream length not specified"——
     *  故目标位深跟随源、全量读入内存后手写 WAV 头 */
    private Path flacToWav(Path flac) throws Exception {
        // 缓存名带 .16：旧版本可能留下非 16bit WAV（JavaFX 放不出），不能复用
        Path out = Launcher.appDir().resolve("cache").resolve("music")
                .resolve(flac.getFileName().toString() + ".16.wav");
        if (Files.exists(out) && Files.getLastModifiedTime(out).toMillis()
                >= Files.getLastModifiedTime(flac).toMillis()) return out;
        Files.createDirectories(out.getParent());

        // 首选外部 ffmpeg（原生解码，任意位深/采样率都稳，直接输出 16bit 44.1k 立体声 WAV）
        String ff = ffmpegExe();
        if (ff != null) {
            Path tmp = out.resolveSibling(out.getFileName() + ".part");
            try {
                Process pr = new ProcessBuilder(ff, "-y", "-v", "error", "-i", flac.toString(),
                        "-vn", "-map", "0:a:0", "-ac", "2", "-ar", "44100", "-c:a", "pcm_s16le",
                        "-f", "wav", tmp.toString()).redirectErrorStream(true).start();
                String err = new String(pr.getInputStream().readAllBytes(),
                        java.nio.charset.StandardCharsets.UTF_8);
                if (!pr.waitFor(300, java.util.concurrent.TimeUnit.SECONDS)) {
                    pr.destroyForcibly();
                    throw new IOException("ffmpeg 转换超时");
                }
                if (pr.exitValue() != 0 || !Files.isRegularFile(tmp) || Files.size(tmp) <= 44) {
                    throw new IOException(err.isBlank() ? "ffmpeg 退出码 " + pr.exitValue() : err.trim());
                }
                Files.move(tmp, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                log("FLAC 转码完成（ffmpeg）：" + out.getFileName());
                return out;
            } catch (Exception ex) {
                try { Files.deleteIfExists(tmp); } catch (Exception ignored) { }
                log("ffmpeg 转码失败，改用 jflac：" + ex.getMessage());
            }
        }

        // 回退：jflac 按源位深解码，再手动降到 16bit（JavaFX 只认 16bit PCM WAV）
        javax.sound.sampled.AudioInputStream ais =
                javax.sound.sampled.AudioSystem.getAudioInputStream(flac.toFile());
        javax.sound.sampled.AudioFormat fmt = ais.getFormat();
        int srcBits = fmt.getSampleSizeInBits() <= 0 ? 16 : fmt.getSampleSizeInBits();
        int ch = fmt.getChannels() <= 0 ? 2 : fmt.getChannels();
        javax.sound.sampled.AudioFormat target = new javax.sound.sampled.AudioFormat(
                javax.sound.sampled.AudioFormat.Encoding.PCM_SIGNED,
                fmt.getSampleRate(), srcBits, ch, (srcBits / 8) * ch, fmt.getSampleRate(), false);
        javax.sound.sampled.AudioInputStream conv =
                javax.sound.sampled.AudioSystem.getAudioInputStream(target, ais);
        java.io.ByteArrayOutputStream pcm = new java.io.ByteArrayOutputStream(1 << 24);
        try {
            byte[] buf = new byte[16384];
            int n;
            while ((n = conv.read(buf)) > 0) pcm.write(buf, 0, n);
        } finally {
            try { conv.close(); } catch (Exception ignored) { }
            try { ais.close(); } catch (Exception ignored) { }
        }
        byte[] data = pcm.toByteArray();
        int bits = srcBits;
        if (srcBits != 16) {
            data = to16Bit(data, srcBits);
            bits = 16;
        }
        try (java.io.OutputStream os = Files.newOutputStream(out)) {
            writeWavHeader(os, data.length, (int) fmt.getSampleRate(), ch, bits);
            os.write(data);
        }
        log("FLAC 转码完成（jflac）：" + out.getFileName());
        return out;
    }

    /** 探测 ffmpeg：PATH → WinGet 安装目录 → 常见目录；结果只探测一次 */
    private String ffmpegExe() {
        if (ffmpegChecked) return ffmpegPath;
        ffmpegChecked = true;
        String path = System.getenv("PATH");
        if (path != null) {
            for (String d : path.split(";")) {
                if (d.isBlank()) continue;
                java.io.File f = new java.io.File(d.trim(), "ffmpeg.exe");
                if (f.isFile()) { ffmpegPath = f.getAbsolutePath(); break; }
            }
        }
        String local = System.getenv("LOCALAPPDATA");
        String userHome = System.getProperty("user.home");
        if (ffmpegPath == null && local != null) {
            Path link = Path.of(local, "Microsoft", "WinGet", "Links", "ffmpeg.exe");
            if (Files.isRegularFile(link)) ffmpegPath = link.toString();
        }
        // WinGet 包目录：只遍历 Gyan.FFmpeg* 子目录，避免逐个深度扫描 Packages（里面常有拒绝访问的目录）
        if (ffmpegPath == null && local != null) {
            Path pkgs = Path.of(local, "Microsoft", "WinGet", "Packages");
            if (Files.isDirectory(pkgs)) {
                try (java.nio.file.DirectoryStream<Path> dirs =
                             Files.newDirectoryStream(pkgs, "Gyan.FFmpeg*")) {
                    for (Path d : dirs) {
                        try (java.util.stream.Stream<Path> walk = Files.walk(d, 4)) {
                            ffmpegPath = walk.filter(f -> f.getFileName().toString()
                                            .equalsIgnoreCase("ffmpeg.exe"))
                                    .map(Path::toString).findFirst().orElse(null);
                        } catch (Exception ignored) { }
                        if (ffmpegPath != null) break;
                    }
                } catch (Exception ignored) { }
            }
        }
        if (ffmpegPath == null) {
            java.util.List<String> cands = new java.util.ArrayList<>();
            if (userHome != null) cands.add(userHome + "\\scoop\\shims\\ffmpeg.exe");
            cands.add("C:\\ProgramData\\chocolatey\\bin\\ffmpeg.exe");
            cands.add("C:\\ffmpeg\\bin\\ffmpeg.exe");
            cands.add("C:\\Program Files\\ffmpeg\\bin\\ffmpeg.exe");
            for (String c : cands) {
                if (Files.isRegularFile(Path.of(c))) { ffmpegPath = c; break; }
            }
        }
        return ffmpegPath;
    }

    /** 8/24/32bit PCM 降为 16bit（保留高位字节） */
    private static byte[] to16Bit(byte[] src, int bits) {
        int bytes = bits / 8;
        if (bytes <= 0) return src;
        java.nio.ByteBuffer out = java.nio.ByteBuffer
                .allocate(src.length / bytes * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i + bytes <= src.length; i += bytes) {
            if (bits == 8) {
                out.putShort((short) (((src[i] & 0xFF) - 128) << 8));
            } else {
                out.put(src[i + bytes - 2]);
                out.put(src[i + bytes - 1]);
            }
        }
        return out.array();
    }

    /** 手写 44 字节 WAV 头（PCM little-endian，dataSize 为实际字节数） */
    private static void writeWavHeader(java.io.OutputStream os, int dataSize, int rate, int ch, int bits)
            throws java.io.IOException {
        int byteRate = rate * ch * bits / 8;
        int blockAlign = ch * bits / 8;
        byte[] h = new byte[44];
        java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(h).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt(36 + dataSize);
        b.put("WAVE".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        b.put("fmt ".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt(16);
        b.putShort((short) 1);          // PCM
        b.putShort((short) ch);
        b.putInt(rate);
        b.putInt(byteRate);
        b.putShort((short) blockAlign);
        b.putShort((short) bits);
        b.put("data".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        b.putInt(dataSize);
        os.write(h);
    }

    /** 播放列表第 i 首（越界回绕）；flac 后台转码后播放，其余格式直接播 */
    private void playIndex(int i) {
        if (musicPlaylist.isEmpty()) refreshPlaylist();
        if (musicPlaylist.isEmpty()) { stopBgMusic(); refreshMusicRow(); return; }
        musicIndex = Math.floorMod(i, musicPlaylist.size());
        musicPauseByGame = false;
        saveConfig();
        stopBgMusic();
        final int gen = ++musicGen;
        Path p = musicPlaylist.get(musicIndex);
        if (p.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".flac")) {
            // JavaFX Media 不支持 flac：jflac 后台转码成 WAV 再播（带缓存），不卡 UI
            pool.submit(() -> {
                try {
                    Path wav = flacToWav(p);
                    Platform.runLater(() -> {
                        if (gen == musicGen) startPlayer(wav);
                    });
                } catch (Exception ex) {
                    Platform.runLater(() -> {
                        if (gen != musicGen) return;
                        log("FLAC 转码失败：" + ex.getMessage());
                        showToast("无法播放该 FLAC 文件：" + ex.getMessage(), true);
                        refreshMusicRow();
                    });
                }
            });
            refreshMusicRow();
            return;
        }
        startPlayer(p);
    }

    /** 构造 Media 并开始播放（路径为原文件或转码后的 WAV） */
    private void startPlayer(Path mediaPath) {
        try {
            javafx.scene.media.Media media = new javafx.scene.media.Media(mediaPath.toUri().toString());
            bgPlayer = new javafx.scene.media.MediaPlayer(media);
            // 单曲+循环=原地循环；多曲=每曲播一遍，由 onEndOfMedia 切下一首
            bgPlayer.setCycleCount(musicLoop && musicPlaylist.size() == 1
                    ? javafx.scene.media.MediaPlayer.INDEFINITE : 1);
            bgPlayer.setVolume(musicVolume);
            bgPlayer.setOnError(() -> log("背景音乐播放错误：" + bgPlayer.getError()));
            bgPlayer.setOnEndOfMedia(this::nextMusic);
            // play() 后状态异步 READY→PLAYING：监听状态变化刷新圆球图标，开始播放即变 ♪
            bgPlayer.statusProperty().addListener((o, a, b) -> refreshMusicRow());
            bgPlayer.play();
        } catch (Exception ex) {
            log("背景音乐播放失败：" + ex.getMessage());
            bgPlayer = null;
            showToast("无法播放该音乐：" + ex.getMessage(), true);
        }
        if (bgPlayer != null) smtcSync(SmtcBridge.STATUS_PLAYING);
        refreshMusicRow();
    }

    /** 下一首：随机模式随机切；顺序模式到尾按循环设置回绕或停止 */
    private void nextMusic() {
        if (musicPlaylist.isEmpty()) return;
        if (musicShuffle && musicPlaylist.size() > 1) {
            int r;
            do { r = (int) (Math.random() * musicPlaylist.size()); } while (r == musicIndex);
            playIndex(r);
        } else if (musicIndex + 1 < musicPlaylist.size()) {
            playIndex(musicIndex + 1);
        } else if (musicLoop) {
            playIndex(0);
        } else {
            stopBgMusic();
            smtcSync(SmtcBridge.STATUS_STOPPED);
            refreshMusicRow();
        }
    }

    /** 上一首（随机模式下同样随机） */
    private void prevMusic() {
        if (musicPlaylist.isEmpty()) return;
        if (musicShuffle && musicPlaylist.size() > 1) {
            int r;
            do { r = (int) (Math.random() * musicPlaylist.size()); } while (r == musicIndex);
            playIndex(r);
        } else {
            playIndex(musicIndex - 1);
        }
    }

    /** 播放背景音乐：重建播放列表并从当前索引开始 */
    private void playBgMusic() {
        refreshPlaylist();
        if (musicPlaylist.isEmpty()) {
            stopBgMusic();
            refreshMusicRow();
            return;
        }
        playIndex(musicIndex < 0 ? 0 : musicIndex);
    }

    /** 游戏联动（启动）：按设置自动开始播放，或自动暂停背景音乐 */
    private void pauseForGame() {
        if (musicPlayOnLaunch) {
            // 游戏启动后自动开始播放
            if (bgPlayer == null) {
                playBgMusic();
            } else if (bgPlayer.getStatus() == javafx.scene.media.MediaPlayer.Status.PAUSED) {
                bgPlayer.play();
                musicPauseByGame = false;
                smtcSync(SmtcBridge.STATUS_PLAYING);
                refreshMusicRow();
                log("游戏已启动，背景音乐自动开始播放");
            }
        } else if (musicPauseOnLaunch && bgPlayer != null
                && bgPlayer.getStatus() == javafx.scene.media.MediaPlayer.Status.PLAYING) {
            bgPlayer.pause();
            musicPauseByGame = true;
            smtcSync(SmtcBridge.STATUS_PAUSED);
            refreshMusicRow();
            log("游戏已启动，背景音乐已暂停");
        }
    }

    /** 游戏联动（退出）：按设置自动暂停，或恢复因游戏暂停的背景音乐 */
    private void resumeAfterGame() {
        if (musicPlayOnLaunch) {
            if (bgPlayer != null
                    && bgPlayer.getStatus() == javafx.scene.media.MediaPlayer.Status.PLAYING) {
                bgPlayer.pause();
                smtcSync(SmtcBridge.STATUS_PAUSED);
                refreshMusicRow();
                log("游戏已退出，背景音乐已暂停");
            }
            return;
        }
        if (musicPauseByGame) {
            musicPauseByGame = false;
            if (bgPlayer != null
                    && bgPlayer.getStatus() == javafx.scene.media.MediaPlayer.Status.PAUSED) {
                bgPlayer.play();
                smtcSync(SmtcBridge.STATUS_PLAYING);
                refreshMusicRow();
                log("游戏已退出，背景音乐继续播放");
            }
        }
    }

    /* ==================== SMTC 系统媒体控制 ==================== */

    /** 懒初始化 SMTC 桥：首次播放时窗口已显示；无窗口可重试，init 失败只试一次 */
    private void smtcEnsure() {
        if (smtc != null || smtcTried) return;
        if (mainStage == null || !mainStage.isShowing()) return;
        long hwnd = SmtcBridge.findTopLevelHwnd();
        if (hwnd == 0) return;
        SmtcBridge b = new SmtcBridge();
        if (b.init(hwnd, cmd -> Platform.runLater(() -> onSmtcButton(cmd)))) {
            smtc = b;
            log("系统媒体控制（SMTC）已接入，可在系统媒体浮窗控制背景音乐");
        } else {
            smtcTried = true;
            log("SMTC 接入失败（背景音乐功能不受影响）");
        }
    }

    /** 系统媒体浮窗按钮 → 播放器控制（MediaPlaybackCommand：0=Play 1=Pause 2=Stop 6=Next 7=Previous） */
    private void onSmtcButton(int cmd) {
        switch (cmd) {
            case 0 -> {   // Play
                if (bgPlayer == null) playBgMusic();
                else if (bgPlayer.getStatus() == javafx.scene.media.MediaPlayer.Status.PAUSED) {
                    bgPlayer.play();
                    musicPauseByGame = false;
                    smtcSync(SmtcBridge.STATUS_PLAYING);
                    refreshMusicRow();
                }
            }
            case 1 -> pauseBgMusic();     // Pause
            case 2 -> {                   // Stop
                stopBgMusic();
                smtcSync(SmtcBridge.STATUS_STOPPED);
                refreshMusicRow();
            }
            case 6 -> nextMusic();        // Next
            case 7 -> prevMusic();        // Previous
            default -> { }
        }
    }

    /** 同步播放状态与曲目元数据到系统媒体浮窗 */
    private void smtcSync(int status) {
        smtcEnsure();
        if (smtc == null) return;
        smtc.setStatus(status);
        if (status == SmtcBridge.STATUS_PLAYING
                && musicIndex >= 0 && musicIndex < musicPlaylist.size()) {
            String t = musicPlaylist.get(musicIndex).getFileName().toString();
            int dot = t.lastIndexOf('.');
            if (dot > 0) t = t.substring(0, dot);
            smtc.updateMeta(t, "YHCL");
        }
    }

    /** 右下角音乐圆球（PCL 式）：♪ 播放中 / ▶ 已暂停，点击切换播放暂停；无音乐时隐藏 */
    private StackPane buildMusicBall() {
        musicBallIcon = new Label("▶");
        musicBallIcon.setStyle("-fx-text-fill: white; -fx-font-size: 34px; -fx-font-weight: bold;");
        StackPane ball = new StackPane(musicBallIcon);
        ball.getStyleClass().add("download-ball");
        ball.setMinSize(58, 58);
        ball.setPrefSize(58, 58);
        ball.setMaxSize(58, 58);
        ball.setCursor(Cursor.HAND);
        ball.setOnMouseClicked(e -> toggleMusicPlay());
        Tooltip.install(ball, new Tooltip("播放 / 暂停背景音乐"));
        ball.setVisible(!musicDir.isBlank() || !musicFile.isBlank());
        return ball;
    }

    /** 圆球点击：播放中→暂停；暂停→续播；空→开始播放 */
    private void toggleMusicPlay() {
        if (bgPlayer != null && bgPlayer.getStatus() == javafx.scene.media.MediaPlayer.Status.PLAYING) {
            pauseBgMusic();
        } else if (bgPlayer != null && bgPlayer.getStatus() == javafx.scene.media.MediaPlayer.Status.PAUSED) {
            bgPlayer.play();
            musicPauseByGame = false;
            smtcSync(SmtcBridge.STATUS_PLAYING);
            refreshMusicRow();
        } else {
            playBgMusic();
        }
    }

    /** 暂停背景音乐（保留进度，可继续播放） */
    private void pauseBgMusic() {
        if (bgPlayer != null) {
            bgPlayer.pause();
            smtcSync(SmtcBridge.STATUS_PAUSED);
            refreshMusicRow();
        }
    }

    /** 停止并释放播放器 */
    private void stopBgMusic() {
        if (bgPlayer != null) {
            try { bgPlayer.stop(); } catch (Exception ignored) { }
            try { bgPlayer.dispose(); } catch (Exception ignored) { }
            bgPlayer = null;
        }
    }

    /** 红色警告确认弹窗（PCL 式：红色「警告」标题 + 红分隔线 + 正文 + 确定/取消）；点确定返回 true */
    private boolean confirmWarning(String message) {
        // 用自定义模态 Stage 而不是 Dialog：Dialog 在部分环境下不显示/立即返回，
        // 导致「点了删除但什么都没发生」（日志里只有请求、没有结果）
        boolean[] confirmed = {false};
        Stage st = new Stage();
        if (mainStage != null) st.initOwner(mainStage);
        st.initModality(Modality.APPLICATION_MODAL);
        st.setTitle("警告");
        st.setResizable(false);

        Label t = new Label("警告");
        t.setStyle("-fx-font-size: 21px; -fx-font-weight: bold; -fx-text-fill: #e5484d;");
        Region sep = new Region();
        sep.setPrefHeight(2);
        sep.setMaxWidth(Double.MAX_VALUE);
        sep.setStyle("-fx-background-color: #e5484d;");
        Label m = new Label(message);
        m.setWrapText(true);
        m.setStyle("-fx-font-size: 14px; -fx-text-fill: #333333;");
        Button ok = new Button("确定");
        ok.setStyle("-fx-background-color: white; -fx-border-color: #e5484d; -fx-border-width: 1.5;"
                + " -fx-text-fill: #e5484d; -fx-background-radius: 6; -fx-border-radius: 6; -fx-padding: 6 24;");
        Button cancel = new Button("取消");
        cancel.setStyle("-fx-background-color: white; -fx-border-color: #cccccc; -fx-border-width: 1;"
                + " -fx-text-fill: #333333; -fx-background-radius: 6; -fx-border-radius: 6; -fx-padding: 6 24;");
        ok.setOnAction(e -> { confirmed[0] = true; st.close(); });
        cancel.setOnAction(e -> st.close());
        HBox btns = new HBox(10, ok, cancel);
        btns.setAlignment(Pos.CENTER_RIGHT);
        VBox box = new VBox(14, t, sep, m, btns);
        box.setPadding(new Insets(24, 28, 20, 28));
        box.setPrefWidth(470);
        box.setStyle("-fx-background-color: white;");

        Scene sc = new Scene(box);
        if (mainScene != null) sc.getStylesheets().setAll(mainScene.getStylesheets());
        sc.setOnKeyPressed(e -> { if (e.getCode() == javafx.scene.input.KeyCode.ESCAPE) st.close(); });
        st.setScene(sc);
        st.setOnShown(e -> {
            if (mainStage != null) {
                st.setX(mainStage.getX() + (mainStage.getWidth() - st.getWidth()) / 2);
                st.setY(mainStage.getY() + (mainStage.getHeight() - st.getHeight()) / 2);
            }
            st.toFront();
            ok.requestFocus();
        });
        st.showAndWait();
        return confirmed[0];
    }

    /** 清空背景音乐：红色警告确认后删除音乐文件并清空配置 */
    private void onRemoveMusic() {
        if (!confirmWarning("即将删除背景音乐文件夹中的所有文件。\n此操作不可撤销，是否确定？")) return;
        stopBgMusic();
        int deleted = 0;
        // 文件夹模式：删除文件夹内全部音频文件
        if (!musicDir.isBlank()) {
            Path d = Path.of(musicDir);
            if (Files.isDirectory(d)) {
                try (var s = Files.list(d)) {
                    for (Path f : s.toList()) {
                        if (Files.isRegularFile(f) && isMusicFile(f)) {
                            try { Files.delete(f); deleted++; } catch (Exception ignored) { }
                        }
                    }
                } catch (Exception ignored) { }
            }
        }
        // 单曲模式：删除导入到 YHCL/music/ 的文件
        if (!musicFile.isBlank()) {
            try { if (Files.deleteIfExists(Path.of(musicFile))) deleted++; } catch (Exception ignored) { }
        }
        musicFile = "";
        musicDir = "";
        musicIndex = 0;
        musicPauseByGame = false;
        saveConfig();
        refreshPlaylist();
        smtcSync(SmtcBridge.STATUS_STOPPED);
        refreshMusicRow();
        log("背景音乐已清空（删除 " + deleted + " 个音乐文件）");
    }

    /** 刷新音乐卡片控件状态（rebuildUI 后控件为 null 时跳过） */
    private void refreshMusicRow() {
        if (musicFileLb != null) {
            if (!musicDir.isBlank()) {
                musicFileLb.setText(Path.of(musicDir).getFileName().toString()
                        + "（" + musicPlaylist.size() + " 首）");
            } else if (!musicFile.isBlank()) {
                musicFileLb.setText(Path.of(musicFile).getFileName().toString());
            } else {
                musicFileLb.setText("未选择音乐");
            }
        }
        if (musicStatusLb != null) {
            if (bgPlayer != null && musicIndex >= 0 && musicIndex < musicPlaylist.size()) {
                boolean playing = bgPlayer.getStatus() == javafx.scene.media.MediaPlayer.Status.PLAYING;
                musicStatusLb.setText((playing ? "播放中" : "已暂停") + " · " + (musicIndex + 1) + "/"
                        + musicPlaylist.size() + " · " + musicPlaylist.get(musicIndex).getFileName());
            } else {
                musicStatusLb.setText(musicPlaylist.isEmpty() ? ""
                        : (musicIndex >= 0 ? (musicIndex + 1) : 0) + "/" + musicPlaylist.size());
            }
        }
        if (musicBall != null && musicBallIcon != null) {
            // 无背景音乐配置时圆球不出现
            boolean hasMusic = !musicDir.isBlank() || !musicFile.isBlank();
            musicBall.setVisible(hasMusic);
            if (hasMusic) {
                boolean playing = bgPlayer != null
                        && bgPlayer.getStatus() == javafx.scene.media.MediaPlayer.Status.PLAYING;
                musicBallIcon.setText(playing ? "♪" : "▶");
                musicBallIcon.setStyle("-fx-text-fill: white; -fx-font-size: "
                        + (playing ? 30 : 34) + "px; -fx-font-weight: bold;");
            }
        }
        if (musicVolSlider != null && !musicVolSlider.isValueChanging()) {
            musicVolSlider.setValue(Math.round(musicVolume * 100));
        }
    }

    /** 按自适应方式构建背景：智能=铺满(cover)，另有居中/适应/拉伸/平铺/四角定位 */
    private Background buildBg(Image img) {
        String mode = bgFitMode == null ? "smart" : bgFitMode;
        BackgroundRepeat rep = BackgroundRepeat.NO_REPEAT;
        BackgroundPosition pos = BackgroundPosition.CENTER;
        BackgroundSize size;
        switch (mode) {
            case "center" -> size = autoBgSize();
            case "fit" -> size = new BackgroundSize(BackgroundSize.AUTO, BackgroundSize.AUTO, false, false, true, false);
            case "stretch" -> size = new BackgroundSize(1, 1, true, true, false, false);
            case "tile" -> { rep = BackgroundRepeat.REPEAT; pos = BackgroundPosition.DEFAULT; size = autoBgSize(); }
            case "topLeft" -> { pos = bgCorner(false, false); size = autoBgSize(); }
            case "topRight" -> { pos = bgCorner(true, false); size = autoBgSize(); }
            case "bottomLeft" -> { pos = bgCorner(false, true); size = autoBgSize(); }
            case "bottomRight" -> { pos = bgCorner(true, true); size = autoBgSize(); }
            default -> size = new BackgroundSize(1, 1, true, true, false, true);   // 智能：cover 居中
        }
        return new Background(new BackgroundImage(img, rep, rep, pos, size));
    }

    /** 图片原始尺寸 */
    private static BackgroundSize autoBgSize() {
        return new BackgroundSize(BackgroundSize.AUTO, BackgroundSize.AUTO, false, false, false, false);
    }

    private static BackgroundPosition bgCorner(boolean right, boolean bottom) {
        return new BackgroundPosition(
                right ? Side.RIGHT : Side.LEFT, 0, true,
                bottom ? Side.BOTTOM : Side.TOP, 0, true);
    }

    private static String bgFitText(String key) {
        for (int i = 0; i < BG_FIT_KEYS.length; i++) if (BG_FIT_KEYS[i].equals(key)) return BG_FIT_TEXTS[i];
        return BG_FIT_TEXTS[0];
    }

    private static String bgFitKey(String text) {
        for (int i = 0; i < BG_FIT_TEXTS.length; i++) if (BG_FIT_TEXTS[i].equals(text)) return BG_FIT_KEYS[i];
        return BG_FIT_KEYS[0];
    }

    /** 应用自定义背景图：成功显示图+蒙版并隐藏光斑，失败回退默认 */
    private void applyCustomBg() {
        if (bgLayer == null) return;
        boolean ok = false;
        Image probe = null;
        try {
            ok = customBgFile != null && !customBgFile.isBlank()
                    && Files.exists(Path.of(customBgFile));
            if (ok) {
                probe = new Image(Path.of(customBgFile).toUri().toString(), false);
                ok = !probe.isError();

                if (ok) {

                    // CSS 背景图为异步载入：等真实像素就绪（progress=1）再重采样玻璃，

                    // 彻底消除“快照早于图片上屏”的空/旧窗快照

                    Image track = probe;

                    track.progressProperty().addListener((o, a, b) -> {

                        if (b.doubleValue() >= 1.0 && !track.isError())

                            Platform.runLater(() -> {

                                if (rootPane != null) rootPane.layout();

                                scheduleGlassRefresh();

                            });

                    });

                    if (track.getProgress() >= 1.0) scheduleGlassRefresh();

                }
            }
        } catch (Exception ignored) { ok = false; }
                bgDomColor = ok && probe != null ? dominantColor(probe) : null;
        if (ok) {
            // 用 BackgroundImage API 直接铺背景：旧方案把路径拼进 CSS url()，
            // 一旦 URI 含转义字符/中文等导致 CSS 解析失败，probe 能加载但背景显示为空（“选了图但背景没变”）
            bgLayer.setStyle(null);
            bgLayer.setBackground(buildBg(probe));
        } else {
            bgLayer.setStyle(null);
            bgLayer.setBackground(null);
            if (customBgFile != null && !customBgFile.isBlank()) {
                boolean exists = false;
                try { exists = Files.exists(Path.of(customBgFile)); } catch (Exception ignored) { }
                log("背景图加载失败（已暂时回退默认）：" + customBgFile
                        + "，文件存在=" + exists
                        + (probe != null && probe.isError() ? "，解码失败=" + probe.getException() : ""));
                Launcher.diag("BG FAILED: " + customBgFile + " exists=" + exists
                        + (probe != null && probe.isError() ? " decodeErr=" + probe.getException() : ""));
                // 注意：不清空 customBgFile —— 一次加载失败（文件被占用/临时损坏）不能顺带把设置写没
                if (bgNote != null) bgNote.setText("背景图无法加载，已暂时恢复默认");
            }
        }
        bgLayer.setVisible(ok);
        bgLayer.setManaged(ok);
        bgDim.setVisible(ok);
        bgDim.setManaged(ok);
        bgDim.setOpacity(customBgDim);

        // 滤镜不改变背景颜色：卡缝直接显示纯背景，全局色调层永不启用



        if (bgTint != null) {

            bgTint.setVisible(false);

            bgTint.setManaged(false);



        }

                // 背景图激活时外壳/面板底色透明，背景图铺满主页面（方块卡片保持原样）
        if (rootPane != null) {
            rootPane.getStyleClass().remove("custom-bg");
            if (ok) rootPane.getStyleClass().add("custom-bg");
        }
        refreshBgPreview();
        applyAdaptiveTextColors();
        scheduleGlassRefresh();
    }

    /* ==================== iOS 26 液态玻璃（模块卡片/导航栏） ==================== */

    /** 窗口尺寸变化后防抖重建玻璃背景（Timeline 存字段防 GC） */

    private void scheduleGlassRefresh() {

        if (glassDebounce == null) {

            glassDebounce = new Timeline(new KeyFrame(Duration.millis(300), e -> {

                regenGlassBackdrop();

                applyGlassStyle();

            }));

            glassDebounce.setCycleCount(1);

        }

        glassDebounce.playFromStart();

    }



    /** 动态节点（如 mod 列表卡片）增删后防抖补套玻璃：共享背景不变，只给新节点合成面板图 */

    private void scheduleGlassApply() {

        if (glassApplyDebounce == null) {

            glassApplyDebounce = new Timeline(new KeyFrame(Duration.millis(120), e -> applyGlassStyle()));

            glassApplyDebounce.setCycleCount(1);

        }

        glassApplyDebounce.playFromStart();

    }



    /**

     * 滚动容器滚动时逐帧重绘玻璃。卡片后背景（bgWrap 壁纸+蒙版）在滚动中是静止的，

     * 采样源图（含磨砂）只需在换壁纸/改尺寸时重建一次；滚动中只把缓存磨砂图按卡片

     * 新位置重采样画进卡片画布——单帧只剩布局+少量 drawImage，追得上 60fps。

     * 重绘挂在 AnimationTimer（脉冲动画步，先于本脉冲的布局与渲染）：强制布局取到

     * 新坐标后立刻作画，玻璃与卡片同帧落位零滞后；同帧内多次滚轮事件自动合并一次重绘。

     */

    private void trackGlassScroll(ScrollPane sp) {

        sp.vvalueProperty().addListener((o, a, b) -> {
            long n = ++glassLiveFire;
            if (GLASS_DBG && (n <= 250 || n % 30 == 0)) {
                double ch = sp.getContent() != null ? sp.getContent().getBoundsInLocal().getHeight() : -1;
                double vp = sp.getViewportBounds().getHeight();
                glassDiag("vval #" + n + " " + a + "->" + b + " d=" + (b.doubleValue() - a.doubleValue()) + " contentH=" + ch + " vp=" + vp);
            }
            requestGlassLive();
        });

        sp.hvalueProperty().addListener((o, a, b) -> {
            long n = ++glassLiveFire;
            if (GLASS_DBG && (n <= 250 || n % 30 == 0)) {
                glassDiag("hval #" + n + " " + a + "->" + b + " d=" + (b.doubleValue() - a.doubleValue()));
            }
            requestGlassLive();
        });

    }



    /* ==================== 滚轮灵敏度加速 ==================== */

    /** 滚轮加速倍数（Windows 原生一格约 40px，长列表滚太慢） */
    private static final double WHEEL_BOOST = 3.5;
    /** 每格滚动即时响应的比例，剩余转为惯性余滑 */
    private static final double WHEEL_DIRECT = 0.8;
    /** 惯性余滑的轻微放量（总滚动量约为原来的 1.04 倍，不多滑） */
    private static final double WHEEL_GLIDE_EXTRA = 1.2;
    /** 惯性余滑存量上限（px），快速连滚也不会越滑越远 */
    private static final double WHEEL_GLIDE_MAX = 280;

    /* ---- 滚轮惯性：停止滚动后余滑一小段（指数衰减，总量受控） ---- */
    private double wheelGlidePx;         // 待余滑的剩余像素（向下为正）
    private long wheelGlideLastNs;       // 上一帧时间戳
    private Node wheelGlideTarget;       // 余滑目标容器（ScrollPane / VirtualFlow）
    private boolean wheelGlideRunning;
    private final AnimationTimer wheelGlideTimer = new AnimationTimer() {
        @Override public void handle(long now) {
            Node t = wheelGlideTarget;
            if (t == null || t.getScene() == null || Math.abs(wheelGlidePx) < 0.5) { stopGlide(); return; }
            double dt = Math.min(50, Math.max(1, (now - wheelGlideLastNs) / 1e6));   // ms
            wheelGlideLastNs = now;
            double step = wheelGlidePx * (1 - Math.exp(-dt / 90.0));   // 时间恒定衰减，与帧率无关
            wheelGlidePx -= step;
            scrollByPixels(t, step);
        }
    };

    /** 开始/累加余滑：同一目标继续，换目标则丢弃旧余滑 */
    private void startGlide(Node target, double px) {
        if (wheelGlideTarget != target) { wheelGlidePx = 0; wheelGlideTarget = target; }
        wheelGlidePx = Math.max(-WHEEL_GLIDE_MAX, Math.min(WHEEL_GLIDE_MAX, wheelGlidePx + px));
        if (!wheelGlideRunning) {
            wheelGlideRunning = true;
            wheelGlideLastNs = System.nanoTime();
            wheelGlideTimer.start();
        }
    }

    private void stopGlide() {
        wheelGlideTimer.stop();
        wheelGlideRunning = false;
        wheelGlidePx = 0;
        wheelGlideTarget = null;
    }

    /** 按像素滚动容器（向下为正）：ScrollPane 用 vvalue 换算，ListView 虚拟流用 scrollPixels */
    private void scrollByPixels(Node target, double px) {
        if (target instanceof ScrollPane sp && sp.getContent() != null) {
            double range = sp.getContent().getBoundsInLocal().getHeight() - sp.getViewportBounds().getHeight();
            if (range > 0) sp.setVvalue(sp.getVvalue() + px / range);
        } else if (target instanceof VirtualFlow<?> flow) {
            flow.scrollPixels(px);
        }
    }

    /** 给场景装滚轮加速过滤器（主窗口 + 下拉弹窗/对话框全覆盖，重复调用幂等） */
    private void installWheelBoost(Scene scene) {
        if (scene == null || scene.getProperties().put("yhclWheelBoost", Boolean.TRUE) != null) return;
        scene.addEventFilter(ScrollEvent.SCROLL, this::boostWheelScroll);
    }

    /** 滚轮事件：就近找可滚容器（ScrollPane / ListView 虚拟流），即时滚动 + 惯性余滑后吞掉原事件 */
    private void boostWheelScroll(ScrollEvent e) {
        // JavaFX 约定：正 delta = 往上滚（同 ScrollPaneSkin 原生取负语义），取负换算成「向下为正」
        double dy = -e.getDeltaY(), dx = -e.getDeltaX();
        if (dy == 0 && dx == 0) return;
        Node n = e.getTarget() instanceof Node nd ? nd : e.getPickResult().getIntersectedNode();
        for (Node cur = n; cur != null; cur = cur.getParent()) {
            if (cur instanceof ScrollPane sp && sp.getContent() != null) {
                boolean moved = false;
                if (dy != 0) {
                    double range = sp.getContent().getBoundsInLocal().getHeight() - sp.getViewportBounds().getHeight();
                    if (range > 0) {
                        double px = dy * WHEEL_BOOST;
                        scrollByPixels(cur, px * WHEEL_DIRECT);
                        startGlide(cur, px * (1 - WHEEL_DIRECT) * WHEEL_GLIDE_EXTRA);
                        moved = true;
                    }
                }
                if (dx != 0) {
                    double range = sp.getContent().getBoundsInLocal().getWidth() - sp.getViewportBounds().getWidth();
                    if (range > 0) { sp.setHvalue(sp.getHvalue() + dx * WHEEL_BOOST / range); moved = true; }
                }
                if (moved) { e.consume(); return; }   // 本层滚不动（无溢出）就继续找外层容器
            } else if (cur instanceof VirtualFlow<?> flow) {
                double px = dy * WHEEL_BOOST;
                flow.scrollPixels(px * WHEEL_DIRECT);
                startGlide(flow, px * (1 - WHEEL_DIRECT) * WHEEL_GLIDE_EXTRA);
                e.consume();
                return;
            } else if (cur instanceof Control ctl && dy != 0) {
                // 兜底：皮肤自带滚动条的控件（如 TextArea 直接点在控件上）
                for (Node bar : ctl.lookupAll(".scroll-bar")) {
                    if (bar instanceof ScrollBar vb && vb.getOrientation() == javafx.geometry.Orientation.VERTICAL
                            && vb.isVisible() && vb.getUnitIncrement() > 0) {
                        vb.adjustValue(vb.getValue() + (dy / 40.0) * vb.getUnitIncrement() * WHEEL_BOOST);
                        e.consume();
                        return;
                    }
                }
            }
        }
    }

    /** 同帧多次玻璃重绘请求的合并标记 */
    private boolean glassLivePending;

    private void requestGlassLive() {

        if (GLASS_DBG && ++glassLiveReq < 250) glassDiag("live #" + glassLiveReq);
        // 脉冲末尾重绘：布局已由场景自身完成，坐标是当帧最终值；
        // 绝不能强制 rootPane.layout()——那会扰动 ScrollPane 的 vvalue 钳位回路（爬行/风暴根因）
        if (glassLivePending) return;   // 同帧多次滚轮事件合并成一次重绘，防 runLater 堆积
        glassLivePending = true;
        Platform.runLater(() -> {
            glassLivePending = false;
            if (glassBackdrop == null) renderGlassBackdrop();   // 采样源缺失才重建（滚动中常态命中缓存）
            applyGlassStyle();
        });
        if (glassSettle == null) {

            glassSettle = new Timeline(
                    new KeyFrame(Duration.millis(180), e -> Platform.runLater(App.this::applyGlassStyle)),
                    new KeyFrame(Duration.millis(800), e -> Platform.runLater(() -> {
                        glassVer++;   // 收尾重生成：布局已静止，位置读数最终可信，全部玻璃无条件重画一次
                        applyGlassStyle();
                    })));
            glassSettle.setCycleCount(1);

        }

        glassSettle.playFromStart();   // 滚动停稳后补一次重绘收尾

    }





    /** 重建玻璃采样源（尺寸/背景变化后旧图作废，bust 版本缓存） */

    private void regenGlassBackdrop() {

        glassVer++;

        glassDiag("regen ver=" + glassVer);

        glassBackdrop = null;

        glassFrost = null;

        renderGlassBackdrop();

    }



    /**

     * 实时渲染「卡片正后方背景图」：对壁纸层（含暗色蒙版）整幅真实快照，全分辨率零模糊。

     * 无自定义壁纸时返回 null：默认背景是纯色外壳，玻璃走平色磨砂兜底。绝不能拿别的

     * 装饰图层冒充背景——采样源与卡缝后的真实画面对不上，就是"提前渲染好/割裂"的总根因。

     */

    private void renderGlassBackdrop() {

        boolean hasBg = bgWrap != null && bgLayer != null && bgLayer.isVisible();

        if (!hasBg) {

            glassBackdrop = null;

            glassFrost = null;

            glassDiag("backdrop: no wallpaper visible");

            return;

        }

        try {

            glassTw = bgWrap.getWidth();

            glassTh = bgWrap.getHeight();

            glassBackdrop = bgWrap.snapshot(transparentSnap(), null);   // 快照即卡片正后方真实画面（壁纸+蒙版）

            // bgWrap 自带 bgClip（shell 圆角裁剪）：快照只含裁剪框内画面（如 1160x740 vs 整窗 1180x760）。
            // 采样必须按快照内容区换算：原点减裁剪偏移、尺度按内容区尺寸，
            // 否则卡内画面会被系统性压缩+位移（“一张脸变三张脸”的根因）。
                        // glassSnapW/H 是快照内容区的【逻辑】尺寸（bgClip 裁剪范围），绝不能取 Image 像素宽：
            // kw = 磨砂图像素宽(含pad) - 2*pad 后再除以逻辑宽，商恰好等于 renderScale，
            // 采样窗才能在 HiDPI（125%/150%）下把逻辑坐标正确换算到图像像素。
            // 取像素宽会让 kw 恒等于 1，高分屏缩放下采样窗偏小、卡内背景被放大错位
            // （卡片看起来像"单独渲染"的一块贴片，与身后背景对不上）
            glassSnapW = bgClip != null ? bgClip.getWidth() : glassTw;

            glassSnapH = bgClip != null ? bgClip.getHeight() : glassTh;

            glassCropX = bgClip != null ? bgClip.getLayoutX() : 0;

            glassCropY = bgClip != null ? bgClip.getLayoutY() : 0;

                        glassFrost = glassBackdrop != null ? frostImage(glassBackdrop) : null;

            glassVer++;   // 快照就绪/更新后强制全部玻璃卡重画，避免停留在旧的白兜底缓存

            if (GLASS_DBG) {
                dumpImagePpm(glassBackdrop, "glass-backdrop.ppm");
                dumpImagePpm(glassFrost, "glass-frost.ppm");
                glassDiag("clip=" + (bgClip != null ? bgClip.getLayoutX() + "," + bgClip.getLayoutY()
                        + " " + bgClip.getWidth() + "x" + bgClip.getHeight() + " arc=" + bgClip.getArcWidth() : "none"));
            }

            glassDiag("backdrop bgWrap=" + glassTw + "x" + glassTh

                    + " snap=" + (glassBackdrop != null ? glassBackdrop.getWidth() + "x" + glassBackdrop.getHeight() : "null")

                    + " frost=" + (glassFrost != null ? glassFrost.getWidth() + "x" + glassFrost.getHeight() : "null"));

        } catch (Exception ex) {

            glassBackdrop = null;

            glassFrost = null;

        }

    }



    /**

     * 磨砂图：等价 liquid-glass-react 的 backdrop-filter: blur(6px) saturate(140%)。

     * GaussianBlur 纯磨砂一次成像；四周 GLASS_PAD 边距用拉伸图铺底（边缘延拓），

     * 既堵模糊出血透明边，也保证采样窗滑到窗口外时各带贴到一致内容、不错位成台阶。

     */

    private static Image frostImage(Image src) {

        try {

            int iw = (int) Math.ceil(src.getWidth()), ih = (int) Math.ceil(src.getHeight());

            if (iw < 8 || ih < 8) return src;

            int pw = iw + 2 * GLASS_PAD, ph = ih + 2 * GLASS_PAD;

            Canvas c = new Canvas(pw, ph);

            GraphicsContext g = c.getGraphicsContext2D();

            g.setImageSmoothing(true);

            // 边缘复制铺底（与正图边界像素级连续，采样窗探出窗口不会错位出条纹），同时堵住模糊出血的透明边

            g.drawImage(src, GLASS_PAD, GLASS_PAD, iw, ih);

            g.drawImage(src, 0, 0, 1, ih, 0, GLASS_PAD, GLASS_PAD, ih);

            g.drawImage(src, iw - 1, 0, 1, ih, GLASS_PAD + iw, GLASS_PAD, GLASS_PAD, ih);

            g.drawImage(src, 0, 0, iw, 1, 0, 0, iw, GLASS_PAD);

            g.drawImage(src, 0, ih - 1, iw, 1, 0, GLASS_PAD + ih, iw, GLASS_PAD);

            g.drawImage(src, 0, 0, 1, 1, 0, 0, GLASS_PAD, GLASS_PAD);

            g.drawImage(src, iw - 1, 0, 1, 1, GLASS_PAD + iw, 0, GLASS_PAD, GLASS_PAD);

            g.drawImage(src, 0, ih - 1, 1, 1, 0, GLASS_PAD + ih, GLASS_PAD, GLASS_PAD);

            g.drawImage(src, iw - 1, ih - 1, 1, 1, GLASS_PAD + iw, GLASS_PAD + ih, GLASS_PAD, GLASS_PAD);

            // backdrop-filter: blur(6px) —— 纯磨砂不调色（saturate 会改变背景颜色）



            GaussianBlur blur = new GaussianBlur(6);





            g.setEffect(blur);

            g.drawImage(src, GLASS_PAD, GLASS_PAD, iw, ih);

            g.setEffect(null);

            return c.snapshot(transparentSnap(), null);

        } catch (Exception e) {

            return src;

        }

    }



    /** 对所有卡片/导航栏一次性套上合成玻璃图（几何/背景版本不变时命中缓存零开销） */

    private void applyGlassStyle() {

        if (rootPane == null) return;

        if (GLASS_DBG && ++glassStyleN <= 250) {
            int pi = 0;
            for (Node nd : settingsPage.lookupAll(".scroll-pane")) {
                if (nd instanceof ScrollPane sp && sp.getContent() != null) {
                    glassDiag("style #" + glassStyleN + " pane[" + pi + "] v=" + sp.getVvalue() + " contentH=" + sp.getContent().getBoundsInLocal().getHeight() + " contentY=" + sp.getContent().localToScene(0, 0).getY());
                }
                pi++;
            }
        }

        double tw = bgWrap != null ? bgWrap.getWidth() : 0;

        double th = bgWrap != null ? bgWrap.getHeight() : 0;

        applyGlassWalk(rootPane, tw, th);

    }



    private static final String GLASS_CV = "yhclGlassCanvas";   // 常驻玻璃画布

    private static final String GLASS_IMG = "yhclGlassImg";     // 非 Pane 兜底快照图

    private static final String GLASS_GEOM = "yhclGlassGeom";   // {x, y, w, h, ver}

    private static final int GLASS_PAD = 32;                    // 磨砂图四周延拓边距（px）

    private static final Color GLASS_BASE = Color.rgb(255, 255, 255, 0.35);   // 合成失败兜底：中性半透明，保留背景本色



    private void applyGlassWalk(Parent p, double tw, double th) {

        for (Node n : p.getChildrenUnmodifiable()) {

            boolean isRail = n.getStyleClass().contains("rail");

            boolean isCard = n.getStyleClass().contains("card");

            boolean isMod = n.getStyleClass().contains("mod-cell-card");

            // .rail 外层方形卡片恢复玻璃（药丸动效已回退）
            if ((isRail || isCard || isMod) && n instanceof Region r && n.isVisible()) {

                // 尺寸取整到像素：布局浮点抖动（如 673.33↔674.0）会让每帧都"变了尺寸"，

                // 画布缓冲随之逐帧重建，渲染层来不及上传就是整卡闪空

                double w = Math.ceil(r.getWidth()), h = Math.ceil(r.getHeight());

                if (w >= 4 && h >= 4) {

                    Point2D sc = r.localToScene(0, 0);

                    var props = n.getProperties();

                    double[] g = (double[]) props.get(GLASS_GEOM);

                    boolean hasGlass = props.containsKey(GLASS_CV) || props.containsKey(GLASS_IMG);

                    boolean cached = g != null && g[4] == glassVer && g[0] == sc.getX()

                            && g[1] == sc.getY() && g[2] == w && g[3] == h && hasGlass;

                    if (GLASS_DBG && ++glassWRec <= 1000) glassDiag("wrec y=" + sc.getY() + " on=" + (sc.getX() + w > 0 && sc.getY() + h > 0 && sc.getX() < tw && sc.getY() < th) + " cached=" + cached + " has=" + hasGlass + " cls=" + n.getStyleClass().toString().substring(0, Math.min(24, n.getStyleClass().toString().length())));

                    if (!cached) {

                        // 视口外且已有玻璃的节点跳过重绘（被裁剪不可见）；

                        // 尚无玻璃的节点一律绘制，滚动进视野前就有玻璃，不会闪白

                        boolean onScreen = sc.getX() + w > 0 && sc.getY() + h > 0

                                && sc.getX() < tw && sc.getY() < th;

                        if (onScreen || !hasGlass) {

                            double radius = isRail ? 26 : (isMod ? 16 : 18);

                            try {

                                if (r instanceof Pane pane) {

                                    // 常驻画布铺在内容下层：滚动时直接重画玻璃，实时跟随

                                    Canvas cv = (Canvas) props.get(GLASS_CV);

                                    if (cv == null) {

                                        cv = new Canvas();

                                        cv.setMouseTransparent(true);

                                        cv.setManaged(false);

                                        pane.getChildren().add(0, cv);

                                        props.put(GLASS_CV, cv);

                                        r.setBackground(Background.EMPTY);   // 兜底残留纯色须清掉（只设一次，逐帧设会无效化节点）

                                    }

                                    if (cv.getWidth() != w || cv.getHeight() != h) {

                                        cv.setWidth(w);

                                        cv.setHeight(h);

                                    }

                                    drawGlassPanel(cv.getGraphicsContext2D(), w, h,

                                            sc.getX(), sc.getY(), radius, tw, th);

                                } else {

                                    // 非 Pane 区域无法垫画布，退回快照贴背景——同一套 drawGlassPanel

                                    // 渲染、同一几何缓存节奏，与画布卡完全同款

                                    Image img = glassPanelImage(w, h, sc.getX(), sc.getY(), radius, tw, th);

                                    props.put(GLASS_IMG, img);

                                    r.setBackground(new Background(new BackgroundImage(img,

                                            BackgroundRepeat.NO_REPEAT, BackgroundRepeat.NO_REPEAT,

                                            BackgroundPosition.DEFAULT,

                                            new BackgroundSize(w, h, false, false, false, false))));

                                }

                                props.put(GLASS_GEOM, new double[]{sc.getX(), sc.getY(), w, h, glassVer});

                            } catch (Exception ex) {

                                // 单面板合成失败不中断整树，落到纯色兜底

                                props.remove(GLASS_CV);

                                props.remove(GLASS_IMG);

                                r.setBackground(Background.fill(GLASS_BASE));

                            }

                        }

                    }

                }

            }

            // 不可见子树整体跳过：隐藏页/折叠区里的卡 isVisible() 仍为 true，不拦会给它们全量
            // 建画布重绘（分组卡数百张时收尾重生成/滚动重绘会拖垮 UI）；显示时由 applyGlassStyle 补画
            if (n.isVisible() && n instanceof Parent cp) applyGlassWalk(cp, tw, th);

        }

    }



    private void drawGlassPanel(GraphicsContext g, double w, double h, double sceneX, double sceneY,

                                double radius, double tw, double th) {

        g.clearRect(0, 0, w, h);

        g.save();

        // 绝不能用 g.clip()：OpenJFX 已知 bug（JDK-8295062 / JDK-8352209）——Canvas 内 clip 走
        // blendAthruBintoC 内部合成路径会持续泄漏 VRAM，纹理池随后误回收仍被引用的纹理，
        // D3DTexture.update 抛 NPE 后渲染循环永久中断（画面冻结、点击/滚轮全部失效）。
        // 视觉等价替代：直接用圆角路径填充（GraphicsContext 路径是累积的，每条子路径前须 beginPath）。
        g.beginPath();

        g.appendSVGPath(roundRectPath(0, 0, w, h, radius));

        g.setFill(Color.rgb(255, 255, 255, 0.14));

        g.fill();

        if (GLASS_DBG && glassDrawCount++ < 30) {
            glassDiag("panel " + w + "x" + h + " at " + sceneX + "," + sceneY + " (filter-only noclip)");
        }

        // liquid-glass-react 双层边框高光：135° 渐变环（两端透明、中段最亮）+ inset 白描边 + 顶部柔光
        // Layer A（原 screen 层）淡底光；Layer B（原 overlay 层）主亮带。环占边缘 0~1.5px

        // 顶部柔光（原 box-shadow inset 0 1px 3px rgba(255,255,255,0.25)）
        // 纵向渐变超出 y=4 后即透明（NO_CYCLE 末端色），整板圆角路径填充 == 原 clip+fillRect(0,0,w,4)
        g.setFill(new LinearGradient(0, 0, 0, 4, false, CycleMethod.NO_CYCLE,

                new Stop(0, Color.rgb(255, 255, 255, 0.25)),

                new Stop(1, Color.rgb(255, 255, 255, 0))));

        g.beginPath();

        g.appendSVGPath(roundRectPath(0, 0, w, h, radius));

        g.fill();

        g.beginPath();

        g.appendSVGPath(roundRectPath(0.75, 0.75, w - 1.5, h - 1.5, Math.max(radius - 0.75, 0.75)));

        g.setLineWidth(1.5);

        g.setStroke(new LinearGradient(0, 0, w, h, false, CycleMethod.NO_CYCLE,

                new Stop(0, Color.rgb(255, 255, 255, 0)),

                new Stop(0.33, Color.rgb(255, 255, 255, 0.04)),

                new Stop(0.66, Color.rgb(255, 255, 255, 0.10)),

                new Stop(1, Color.rgb(255, 255, 255, 0))));

        g.stroke();

        g.beginPath();

        g.appendSVGPath(roundRectPath(0.75, 0.75, w - 1.5, h - 1.5, Math.max(radius - 0.75, 0.75)));

        g.setStroke(new LinearGradient(0, 0, w, h, false, CycleMethod.NO_CYCLE,

                new Stop(0, Color.rgb(255, 255, 255, 0)),

                new Stop(0.33, Color.rgb(255, 255, 255, 0.14)),

                new Stop(0.66, Color.rgb(255, 255, 255, 0.30)),

                new Stop(1, Color.rgb(255, 255, 255, 0))));

        g.stroke();

        // inset 锐描边（原 box-shadow 0 0 0 0.5px rgba(255,255,255,0.5) inset）
        g.beginPath();

        g.appendSVGPath(roundRectPath(1, 1, w - 2, h - 2, Math.max(radius - 1, 2)));

        g.setLineWidth(1);

        g.setStroke(Color.rgb(255, 255, 255, 0.45));

        g.stroke();

        g.restore();

    }






    /** 非 Pane 节点用：drawGlassPanel 内容的快照版，作为背景图贴上（无法垫画布时的退路，与画布卡同一套渲染） */

    private Image glassPanelImage(double w, double h, double sceneX, double sceneY,

                                  double radius, double tw, double th) {

        Canvas c = new Canvas(w, h);

        drawGlassPanel(c.getGraphicsContext2D(), w, h, sceneX, sceneY, radius, tw, th);

        return c.snapshot(transparentSnap(), null);

    }



    /**

     * 透明填充的快照参数。默认 snapshot(null, null) 会用不透明白色填充未绘制区域，

     * 圆角 clip 外侧的角落会残留白色楔形（即 r 角白边），必须用透明填充。

     */

    private static SnapshotParameters transparentSnap() {
        SnapshotParameters sp = new SnapshotParameters();
        sp.setFill(Color.TRANSPARENT);
        return sp;
    }

    /** 圆角矩形 SVG 路径（供 GraphicsContext.clip 用），x/y 为左上角偏移 */
    private static String roundRectPath(double x, double y, double w, double h, double r) {
        return "M " + (x + r) + " " + y + " H " + (x + w - r) + " A " + r + " " + r + " 0 0 1 " + (x + w) + " " + (y + r)
                + " V " + (y + h - r) + " A " + r + " " + r + " 0 0 1 " + (x + w - r) + " " + (y + h)
                + " H " + (x + r) + " A " + r + " " + r + " 0 0 1 " + x + " " + (y + h - r)
                + " V " + (y + r) + " A " + r + " " + r + " 0 0 1 " + (x + r) + " " + y + " Z";
    }

    /* ==================== 背景主打色系文字主题（全 UI 文字动态配色） ==================== */

        /** 主题变量名（顺序与 textPalette 返回值一一对应）：按文字所在背景分组，每组各自取对比色：
        ①②③ 裸壁纸底文字（tx/tx-muted/tx-faint，壁纸主色反转）
        ④⑤⑥ 玻璃卡片面文字（tx-card*，玻璃提亮基色反转，与裸底字不同色）
        ⑦⑧⑨ 浅色控件面文字（tx-solid*，恒深字随壁纸色相）
        ⑩⑪⑫ 按钮/药丸面（tx-solid-2/3/strong）
        ⑬⑭⑮ 强调/警告（tx-accent/accent-strong/amber）
        ⑯⑰⑱ 日志深底/提示/卡片强调（tx-solid-log/prompt/card-accent） */
    private static final String[] THEME_VARS_NAMES = {
            "tx", "tx-muted", "tx-faint",
            "tx-card", "tx-card-muted", "tx-card-faint",
            "tx-solid", "tx-solid-muted", "tx-solid-faint",
            "tx-solid-2", "tx-solid-3", "tx-solid-strong",
            "tx-accent", "tx-accent-strong", "tx-amber",
            "tx-solid-log", "tx-solid-prompt", "tx-card-accent"
    };

    /** 8×8×8 直方图主打色：比平均色更贴“主打色系”（平均色会被大面积渐变拉平） */
    private static Color dominantColor(Image img) {
        try {
            javafx.scene.image.PixelReader pr = img.getPixelReader();
            if (pr == null) return null;
            int w = (int) img.getWidth(), h = (int) img.getHeight();
            if (w <= 0 || h <= 0) return null;
            long[] hist = new long[512];
            int step = Math.max(1, Math.max(w, h) / 256);
            for (int y = 0; y < h; y += step) {
                for (int x = 0; x < w; x += step) {
                    int argb = pr.getArgb(x, y);
                    if (((argb >>> 24) & 0xFF) < 16) continue;   // 透明像素不参与
                    int ri = ((argb >> 16) & 0xFF) >> 5, gi = ((argb >> 8) & 0xFF) >> 5, bi = (argb & 0xFF) >> 5;
                    hist[(ri << 6) | (gi << 3) | bi]++;
                }
            }
            int best = 0;
            for (int i = 1; i < hist.length; i++) if (hist[i] > hist[best]) best = i;
            if (hist[best] == 0) return null;
            return Color.rgb(((best >> 6) & 7) * 32 + 16, ((best >> 3) & 7) * 32 + 16, (best & 7) * 32 + 16);
        } catch (Exception e) {
            return null;
        }
    }

                /**
     * 文字色板（18 个 hex，顺序同 THEME_VARS_NAMES）：按文字所在背景分组各取对比色，
     * 不同背景上的文字颜色各不相同，全部随背景图实时变化：
     * · 裸壁纸底（tx/tx-muted/tx-faint）：基色=壁纸主色（含蒙版），完全反转——黑底白字、白底黑字；
     * · 玻璃卡片面（tx-card*）：卡片玻璃把壁纸提亮后作基色再反转，字色带一丝色相，与裸底字天然分色；
     * · 浅色控件面（tx-solid*，输入框/列表/版本行/按钮等白底条）：底色≈白 → 恒深字，
     *   但色相/饱和度跟随壁纸主色，每个背景图下深字颜色各不相同；
     * · 强调/琥珀（tx-accent 与 tx-amber）：高饱和独立色系；
     * · 日志深底（tx-solid-log）：底色固定深 → 恒亮字。
     */
    private static String[] textPalette(Color dom, double dim) {
        double k = 1.0 - dim;
        Color eff = new Color(Math.min(1, dom.getRed() * k), Math.min(1, dom.getGreen() * k), Math.min(1, dom.getBlue() * k), 1);
        double lum = 0.299 * eff.getRed() + 0.587 * eff.getGreen() + 0.114 * eff.getBlue();
        double h = eff.getHue();
        boolean dark = lum < 0.5;
        double ah = (38 + ((((h - 38) % 360 + 540) % 360 - 180) * 0.35) + 360) % 360;
        // 文字实际压在哪层底色上：玻璃卡 ≈ 壁纸叠 14% 白，卡内控件再叠 14% 白（同 drawGlassPanel / CSS）
        Color card = eff.interpolate(Color.WHITE, 0.14);
        Color ctrl = card.interpolate(Color.WHITE, 0.14);
        // 强调色同时出现在裸底与卡片/控件上，取“更难读”的一侧做基准（深底取更亮、浅底取更暗）
        Color accentBg = dark ? ctrl : eff;
        String[] v = new String[18];
        // ① 裸壁纸底文字：与壁纸明暗完全相反（黑底白字、白底黑字），近无色保干净
        v[0] = readableOn(eff, Color.hsb(h, 0.06, dark ? 0.98 : 0.07), 7.0);
        v[1] = readableOn(eff, Color.hsb(h, 0.09, dark ? 0.86 : 0.20), 4.5);
        v[2] = readableOn(eff, Color.hsb(h, 0.12, dark ? 0.72 : 0.34), 3.0);
        // ② 玻璃卡片面文字：玻璃提亮后反转，带一丝壁纸色相，与裸底字分色
        v[3] = readableOn(card, Color.hsb(h, dark ? 0.18 : 0.28, dark ? 0.94 : 0.14), 7.0);
        v[4] = readableOn(card, Color.hsb(h, dark ? 0.15 : 0.22, dark ? 0.82 : 0.30), 4.5);
        v[5] = readableOn(card, Color.hsb(h, dark ? 0.12 : 0.18, dark ? 0.68 : 0.44), 3.0);
        // ③ 浅色控件面（白底条）：恒深字，色相/饱和随壁纸主色 → 每张壁纸深字颜色不同
        v[6] = hex(Color.hsb(h, 0.42, 0.22));
        v[7] = hex(Color.hsb(h, 0.32, 0.34));
        v[8] = hex(Color.hsb(h, 0.24, 0.46));
        // ④ 按钮/药丸面白底字：恒深字，另一组色相/饱和与正文区分
        v[9] = hex(Color.hsb(h, 0.50, 0.26));
        v[10] = hex(Color.hsb(h, 0.38, 0.32));
        v[11] = hex(Color.hsb(h, 0.72, 0.30));
        // ⑤ 强调/警告：高饱和独立色系（色相与壁纸接近时按对比度自动提亮/压暗，避免同色系看不清）
        v[12] = readableOn(accentBg, Color.hsb((h + 18) % 360, dark ? 0.85 : 0.92, dark ? 0.95 : 0.28), 4.5);
        v[13] = readableOn(accentBg, Color.hsb((h + 18) % 360, dark ? 0.92 : 1.00, dark ? 0.88 : 0.20), 4.5);
        v[14] = readableOn(accentBg, Color.hsb(ah, dark ? 0.95 : 1.00, dark ? 0.98 : 0.42), 4.5);
        // ⑥ 日志深底（恒亮字）/ 提示灰 / 卡片强调
        v[15] = readableOn(eff, Color.hsb(h, 0.15, dark ? 0.88 : 0.62), 4.5);
        v[16] = readableOn(card, Color.hsb(h, 0.12, dark ? 0.72 : 0.52), 3.0);
        v[17] = readableOn(accentBg, Color.hsb((h + 18) % 360, dark ? 0.88 : 0.95, dark ? 0.92 : 0.32), 4.5);
        return v;
    }

    private static String hex(Color c) {
        return String.format(java.util.Locale.ROOT, "#%02X%02X%02X",
                (int) Math.round(c.getRed() * 255), (int) Math.round(c.getGreen() * 255), (int) Math.round(c.getBlue() * 255));
    }

    /** sRGB 分量线性化（WCAG 相对亮度） */
    private static double lin(double v) {
        return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    /** WCAG 相对亮度 0~1 */
    private static double relLum(Color c) {
        return 0.2126 * lin(c.getRed()) + 0.7152 * lin(c.getGreen()) + 0.0722 * lin(c.getBlue());
    }

    /** 两色对比度 1~21 */
    private static double contrast(Color a, Color b) {
        double la = relLum(a), lb = relLum(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    /**
     * 保证文字在底色上看得清：候选色对比度不足时就保持色相向白/黑逐步混合
     * （深底混白、浅底混黑），直到达到目标对比度，避免与背景同色系时“蓝底蓝字”。
     */
    private static String readableOn(Color bg, Color fg, double minRatio) {
        Color target = relLum(bg) < 0.5 ? Color.WHITE : Color.BLACK;
        Color c = fg;
        for (double t = 0; t < 1.0 && contrast(c, bg) < minRatio; t += 0.06) {
            c = fg.interpolate(target, Math.min(1, t + 0.06));
        }
        if (contrast(c, bg) < minRatio) {   // 极端中灰底：取对比更高的一侧兜底
            c = contrast(Color.WHITE, bg) >= contrast(Color.BLACK, bg) ? Color.WHITE : Color.BLACK;
        }
        return hex(c);
    }

    /** 主题变量串：rootPane.setStyle 整套覆写，全场景文字（含动态 cell）随主打色系切换 */
    private static String textThemeVars(Color dom, double dim) {
        String[] v = textPalette(dom, dim);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < v.length; i++) sb.append(THEME_VARS_NAMES[i]).append(": ").append(v[i]).append("; ");
        return sb.toString();
    }

    /** 裸壁纸文字（walkAdaptiveText 内联）：主打色系文字 + 深底加投影保可读 */
    private static String bgTextStyle(Color dom, double dim) {
        double k = 1.0 - dim;
        Color eff = new Color(Math.min(1, dom.getRed() * k), Math.min(1, dom.getGreen() * k), Math.min(1, dom.getBlue() * k), 1);
        double lum = 0.299 * eff.getRed() + 0.587 * eff.getGreen() + 0.114 * eff.getBlue();
        String shadow = lum < 0.5 ? " -fx-effect: dropshadow(gaussian, rgba(0,0,0,0.65), 8, 0.35, 0, 2);" : "";
        return "-fx-text-fill: " + textPalette(dom, dim)[0] + ";" + shadow;
    }

    /** 全场景文字主题变量：随背景主打色系/蒙版整套覆写（无壁纸回 CSS 默认=原配色） */
    private void updateTextTheme() {
        if (rootPane == null) return;
        String vars = (bgLayer != null && bgLayer.isVisible() && bgDomColor != null)
                ? textThemeVars(bgDomColor, bgDim == null ? 0 : bgDim.getOpacity()) : "";
        if (vars.equals(textThemeMemo)) return;   // 未变化不重设，避免整树样式失效
        textThemeMemo = vars;
        rootPane.setStyle(vars);
        glassDiag("theme " + (vars.isBlank() ? "(default)" : vars));
    }

    /** 自定义背景生效时给背景上的文字上色；恢复默认背景时还原 */
    private void applyAdaptiveTextColors() {
        if (rootPane == null || bgLayer == null) return;
        updateTextTheme();   // 卡片/导航/控件内文字：-tx* 主题变量统一跟随主打色系
        if (!bgLayer.isVisible()) {
            for (var it = adaptiveTextStyles.entrySet().iterator(); it.hasNext(); ) {
                var e = it.next();
                if (e.getKey().getStyle() == null || e.getKey().getStyle().equals(e.getValue())) {
                    e.getKey().setStyle(null);
                }
                it.remove();
            }
            return;
        }
        String style = bgTextStyle(bgDomColor == null ? Color.BLACK : bgDomColor, bgDim.getOpacity());
        walkAdaptiveText(rootPane, style, false);
    }

    private void walkAdaptiveText(javafx.scene.Parent parent, String style, boolean inModule) {
        for (Node n : parent.getChildrenUnmodifiable()) {
            if (n == bgLayer || n == bgDim) continue;
            if (!n.isVisible()) continue;   // 隐藏页面整棵跳过，避免切页时大面积 setStyle 卡顿
            boolean module = inModule || isTextModule(n);
            if (n instanceof Label l) {
                if (module) continue;
                String cur = l.getStyle();
                boolean ours = adaptiveTextStyles.containsKey(l);
                // 只接管无内联样式的文字；被其它逻辑（如状态色）改过样式的跳过
                if (cur == null || cur.isBlank() || (ours && adaptiveTextStyles.get(l).equals(cur))) {
                    l.setStyle(style);
                    adaptiveTextStyles.put(l, style);
                }
            } else if (!module && n instanceof javafx.scene.Parent p) {
                walkAdaptiveText(p, style, false);
            }
        }
    }

    /** 卡片/侧栏等模块 + 自带浅色底条的控件面：文字走 CSS 主题/固定色，不套内联样式（防投影/串色） */
    private static boolean isTextModule(Node n) {
        for (String c : n.getStyleClass()) {
            if (c.contains("card") || c.contains("rail") || c.contains("ver-row") || c.contains("ver-ico")
                    || c.contains("list-cell") || c.contains("dl-cell") || c.contains("chip") || c.contains("toast")
                    || c.contains("titled-pane") || c.contains("log-area") || c.contains("dark-combo")
                    || c.contains("dark-box") || c.contains("logo")) return true;
        }
        return false;
    }

    /** 刷新设置页背景缩略图与状态说明 */
    private void refreshBgPreview() {
        if (bgThumb == null) return;
        boolean ok = false;
        try {
            ok = customBgFile != null && !customBgFile.isBlank()
                    && Files.exists(Path.of(customBgFile));
        } catch (Exception ignored) { }
        if (ok) {
            bgThumb.setImage(new Image(Path.of(customBgFile).toUri().toString()));
            bgThumb.setVisible(true);
            bgThumb.setManaged(true);
            if (bgNote != null) bgNote.setText(I18n.t("已设置：") + Path.of(customBgFile).getFileName());
        } else {
            bgThumb.setImage(null);
            bgThumb.setVisible(false);
            bgThumb.setManaged(false);
            if (bgNote != null && (bgNote.getText() == null || !bgNote.getText().contains("无法加载")))
                bgNote.setText("未设置（使用默认纯色背景）");
        }
    }

    /* ==================== 版本选择（二级页面） ==================== */

        /** 版本选择页：按加载器分组的版本列表 + 刷新 / 导入整合包（删除入口在版本行悬停的垃圾桶上） */
    private VBox buildVerSelPage() {
        Button back = new Button("← 返回首页");
        back.getStyleClass().add("ghost-btn");
        back.setOnAction(e -> showPage(homePage, "首页"));
        Label title = new Label("版本选择");
        title.getStyleClass().add("h2");
        HBox head = new HBox(12, back, title);
        head.setAlignment(Pos.CENTER_LEFT);

        verSelGroups = new VBox(14);
                ScrollPane scroll = new ScrollPane(verSelGroups);
        wrapScroll(scroll);

        scroll.getStyleClass().add("card");
        VBox.setVgrow(scroll, Priority.ALWAYS);

                Button refreshB = new Button("刷新");
        refreshB.getStyleClass().add("ghost-btn");
        refreshB.setOnAction(e -> { refreshInstalled(); refreshVerSelPage(); showToast("已刷新版本列表", false); });
        Button importB = new Button("导入整合包…");
        importB.getStyleClass().add("ghost-btn");
        importB.setOnAction(e -> onImportModpack(importB));
        Button openDirB = new Button("打开版本文件夹");
        openDirB.getStyleClass().add("ghost-btn");
        openDirB.setOnAction(e -> openVersionFolder());
        HBox btns = new HBox(10, refreshB, importB, openDirB);
        btns.setAlignment(Pos.CENTER_LEFT);

        VBox panel = new VBox(16, head, scroll, btns);
        panel.getStyleClass().addAll("panel", "ring");
        VBox page = new VBox(panel);
        page.setPadding(new Insets(10));
        VBox.setVgrow(panel, Priority.ALWAYS);
        return page;
    }

    /** 打开当前所选版本的文件夹：开启版本隔离时是 versions/&lt;id&gt;，否则是游戏根目录 */
    private void openVersionFolder() {
        String id = currentVersionId();
        if (id == null) {
            showToast("请先选择一个版本，再打开版本文件夹", true);
            return;
        }
        Path dir = isolationFor(id)
                ? mc.gameDir.resolve("versions").resolve(id)
                : mc.gameDir;
        try {
            Files.createDirectories(dir);
            java.awt.Desktop.getDesktop().open(dir.toFile());
            log("已打开版本文件夹：" + dir);
        } catch (Exception ex) {
            log("打开版本文件夹失败：" + ex.getMessage());
            showToast("无法打开版本文件夹", true);
        }
    }

    /** 重新填充版本分组：NeoForge / Forge / Fabric / 常规版本 */
    private void refreshVerSelPage() {
        verSelGroups.getChildren().clear();
        List<String> installed = mc.getInstalled();
        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (String id : installed) groups.computeIfAbsent(groupOf(id), k -> new ArrayList<>()).add(id);
        String[] order = {"NeoForge", "Forge", "Fabric", "常规版本"};
        String[] letters = {"NF", "F", "FB", "MC"};
        String[] colors = {"#f97316", "#b45309", "#d4a843", "#5cb85c"};
        boolean any = false;
        for (int i = 0; i < order.length; i++) {
            List<String> ids = groups.get(order[i]);
            if (ids == null || ids.isEmpty()) continue;
            any = true;
            Label gt = new Label(order[i] + "（" + ids.size() + "）");
            gt.getStyleClass().add("h2");
            VBox card = new VBox(8, gt);
            card.getStyleClass().add("card");
            for (String id : ids) card.getChildren().add(verSelRow(id, letters[i], colors[i]));
            verSelGroups.getChildren().add(card);
        }
                if (!any) {
            Label empty = new Label("还没有安装任何版本，请到「下载」页获取");
            empty.getStyleClass().addAll("muted");
            verSelGroups.getChildren().add(empty);
        }
        // 残缺版本（安装中断/被外部清理）：列出来让用户看得见、删得掉，不再隐形
        List<String> broken = mc.getBrokenVersions();
        if (!broken.isEmpty()) {
            Label gt = new Label("安装不完整（" + broken.size() + "）");
            gt.getStyleClass().add("h2");
            VBox card = new VBox(8, gt);
            card.getStyleClass().add("card");
            for (String id : broken) card.getChildren().add(verSelRow(id, "!", "#8a939b", true));
            verSelGroups.getChildren().add(card);
        }
    }

    /** 按 id 判断版本所属分组：注意 neoforge 包含 forge，要先判 neoforge。 */
    private String groupOf(String id) {
        String s = id.toLowerCase();
        if (s.contains("neoforge")) return "NeoForge";
        if (s.contains("forge")) return "Forge";
        if (s.contains("fabric")) return "Fabric";
        // 整合包版本以整合包名命名，id 里没有加载器字样，读版本 json 的 yhclLoader 标记
        return switch (loaderTag(id)) {
            case "neoforge" -> "NeoForge";
            case "forge" -> "Forge";
            case "fabric" -> "Fabric";
            default -> "常规版本";
        };
    }

    /** 版本 id → 加载器标签（缓存，避免界面反复读版本 json；refreshInstalled 时重建） */
    private final java.util.Map<String, String> loaderTagCache = new HashMap<>();

    private String loaderTag(String id) {
        if (id == null) return "";
        String t = loaderTagCache.get(id);
        if (t == null) {
            t = mc.getVersionLoader(id);
            loaderTagCache.put(id, t);
        }
        return t;
    }

        /** 单个版本行：彩色图标 + 版本名 + 「正式版 x.y」副标题，点击即选为当前版本；悬停行尾出现垃圾桶可删除 */
    private HBox verSelRow(String id, String letter, String color) {
        return verSelRow(id, letter, color, false);
    }

    /** broken=true 表示残缺版本（缺 <id>.json）：不可选中启动，只提示并允许删除 */
    private HBox verSelRow(String id, String letter, String color, boolean broken) {
        StackPane icon = new StackPane(new Label(letter));
        icon.getStyleClass().add("ver-ico");
        icon.setStyle("-fx-background-color: " + color + ";");
        icon.setPrefSize(38, 38);

        String note = verNotes.getOrDefault(id, "");
        Label name = new Label(verDisplay(id) + (note.isBlank() ? "" : " · " + note));
        name.getStyleClass().add("ver-row-name");
        String mcVer = broken ? null : mc.getMcVersion(id);
        Label sub = new Label(broken ? "安装不完整：缺少版本定义，无法启动"
                : "正式版 " + (mcVer == null || mcVer.isBlank() ? id : mcVer));
        sub.getStyleClass().addAll("muted", "small");
        VBox text = new VBox(2, name, sub);
        HBox.setHgrow(text, Priority.ALWAYS);   // 把垃圾桶挤到行最右侧

                        // 放大的悬停垃圾桶：实心深色 SVG 图标（不用线框 emoji），悬停灰色圆角底 + 缩放动画
        StackPane del = rowIcon("M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z");
        final String delBase = "-fx-background-radius: 10px; -fx-padding: 7 12 7 12;";
        final String delHover = "-fx-background-color: rgba(128,128,128,0.45); "
                + "-fx-background-radius: 10px; -fx-padding: 7 12 7 12;";
        del.setStyle(delBase);
        del.setCursor(Cursor.HAND);
        del.setPickOnBounds(true);   // 整个按钮区域（含内边距）都可点击，不只图标本身
        del.setVisible(false);
        del.setManaged(false);
        ScaleTransition delZoom = new ScaleTransition(javafx.util.Duration.millis(150), del);
        del.setOnMouseEntered(e -> {
            del.setStyle(delHover);
            delZoom.stop();
            delZoom.setToX(1.15);
            delZoom.setToY(1.15);
            delZoom.playFromStart();
        });
        del.setOnMouseExited(e -> {
            del.setStyle(delBase);
            delZoom.stop();
            delZoom.setToX(1.0);
            delZoom.setToY(1.0);
            delZoom.playFromStart();
        });
        del.setOnMouseClicked(e -> {
            e.consume();   // 不冒泡成行的「选中版本」点击
            onDeleteVersion(id);
        });

        // 悬停复制 / 备注按钮（与垃圾桶同款显隐节奏）
        StackPane dup = hoverIconBtn(rowIcon("M16 1H4c-1.1 0-2 .9-2 2v14h2V3h12V1zm3 4H8c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h11c1.1 0 2-.9 2-2V7c0-1.1-.9-2-2-2zm0 16H8V7h11v14z"), e -> {
            e.consume();
            onDuplicateVersion(id);
        });
        StackPane noteBtn = hoverIconBtn(rowIcon("M3 17.25V21h3.75L17.81 9.94l-3.75-3.75L3 17.25zM20.71 7.04a1 1 0 0 0 0-1.41l-2.34-2.34a1 1 0 0 0-1.41 0l-1.83 1.83 3.75 3.75 1.83-1.83z"), e -> {
            e.consume();
            onEditVerNote(id);
        });
        // 导出整合包（实例备份 / 分享）
        StackPane exp = hoverIconBtn(rowIcon("M9 16h6v-6h4l-7-7-7 7h4zm-4 2h14v2H5z"), e -> {
            e.consume();
            onExportInstance(id);
        });
        javafx.scene.control.Tooltip.install(exp, new javafx.scene.control.Tooltip("导出整合包"));

        HBox row = new HBox(12, icon, text, exp, dup, noteBtn, del);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("ver-row");
        row.hoverProperty().addListener((o, was, hover) -> {
            exp.setVisible(hover);
            exp.setManaged(hover);
            dup.setVisible(hover);
            dup.setManaged(hover);
            noteBtn.setVisible(hover);
            noteBtn.setManaged(hover);
            del.setVisible(hover);
            del.setManaged(hover);
        });
                row.setOnMouseClicked(e -> {
            if (broken) {
                showToast("「" + id + "」缺少版本定义，无法启动；请删除后到「下载」页重新安装", true);
                return;
            }
            refreshInstalled();
            installedVerBox.getSelectionModel().select(id);
            showToast("已选择版本：" + id, false);
            showPage(homePage, "首页");
        });
        return row;
    }

    /** 行尾小图标：24x24 Material 路径，按最大边归一化到 18px，保证各图标视觉尺寸一致 */
    private StackPane rowIcon(String path) {
        javafx.scene.shape.SVGPath svg = new javafx.scene.shape.SVGPath();
        svg.setContent(path);
        svg.setFill(Color.web("#22333b"));
        Bounds b = svg.getBoundsInLocal();
        double k = 18.0 / Math.max(1, Math.max(b.getWidth(), b.getHeight()));
        svg.setScaleX(k);
        svg.setScaleY(k);
        StackPane holder = new StackPane(svg);
        holder.setMinSize(18, 18);
        holder.setPrefSize(18, 18);
        holder.setMaxSize(18, 18);
        return holder;
    }

    /** 版本行悬停小按钮：统一图标，hover 变灰底；显隐由行 hover 统一控制 */
    private StackPane hoverIconBtn(Node icon, javafx.event.EventHandler<javafx.scene.input.MouseEvent> click) {
        StackPane b = new StackPane(icon);
        final String base = "-fx-background-radius: 10px; -fx-padding: 7 12 7 12;";
        final String hover = "-fx-background-color: rgba(128,128,128,0.45); -fx-background-radius: 10px; -fx-padding: 7 12 7 12;";
        b.setStyle(base);
        b.setCursor(Cursor.HAND);
        b.setPickOnBounds(true);   // 整个按钮区域（含内边距）都可点击，不只图标本身
        b.setVisible(false);
        b.setManaged(false);
        b.setOnMouseEntered(e -> b.setStyle(hover));
        b.setOnMouseExited(e -> b.setStyle(base));
        b.setOnMouseClicked(click);
        return b;
    }

    /** 导出实例为整合包 zip：minecraft/ 下带 mods、config、options.txt 等，便于备份或分享 */
    private void onExportInstance(String id) {
        FileChooser fc = new FileChooser();
        fc.setTitle("导出整合包（" + id + "）");
        fc.setInitialFileName(id + "-yhcl.zip");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("整合包 (*.zip)", "*.zip"));
        File out = fc.showSaveDialog(pageHolder.getScene().getWindow());
        if (out == null) return;
        showToast("正在导出整合包…", false);
        Path dst = out.toPath();
        pool.submit(() -> {
            try {
                int n = writeInstanceZip(id, dst);
                Platform.runLater(() -> {
                    showToast("已导出整合包（" + n + " 个文件）：" + dst.getFileName(), false);
                    log("导出整合包：" + dst);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> showToast("导出失败：" + ex.getMessage(), true));
                log("导出整合包失败：" + id + "：" + ex);
            }
        });
    }

    /** 写实例 zip（返回写入文件数）：mods + config + options.txt / servers.dat 等 */
    private int writeInstanceZip(String id, Path out) throws IOException {
        Path vdir = mc.gameDir.resolve("versions").resolve(id);
        Path base = isolationFor(id) ? vdir : mc.gameDir;
        int n = 0;
        java.util.Set<String> seen = new java.util.HashSet<>();
        try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(
                new java.io.BufferedOutputStream(Files.newOutputStream(out)))) {
            n += zipDir(zos, modsDirFor(id), "minecraft/mods/", seen);
            n += zipDir(zos, base.resolve("config"), "minecraft/config/", seen);
            for (String f : new String[]{"options.txt", "optionsof.txt", "servers.dat"}) {
                Path p = base.resolve(f);
                if (!Files.isRegularFile(p)) continue;
                zos.putNextEntry(new java.util.zip.ZipEntry("minecraft/" + f));
                Files.copy(p, zos);
                zos.closeEntry();
                n++;
            }
            String mcVer = mc.getMcVersion(id);
            String manifest = "{\"format\":1,\"name\":\"" + id.replace("\"", "")
                    + "\",\"minecraft\":\"" + (mcVer == null ? "" : mcVer.replace("\"", ""))
                    + "\",\"loader\":\"" + mc.getVersionLoader(id) + "\"}";
            zos.putNextEntry(new java.util.zip.ZipEntry("yhcl-pack.json"));
            zos.write(manifest.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return n;
    }

    /** 递归把目录内容写进 zip（prefix 为包内前缀），返回文件数 */
    private int zipDir(java.util.zip.ZipOutputStream zos, Path dir, String prefix,
                       java.util.Set<String> seen) throws IOException {
        if (!Files.isDirectory(dir)) return 0;
        int n = 0;
        try (java.util.stream.Stream<Path> walk = Files.walk(dir)) {
            for (Path p : (Iterable<Path>) walk::iterator) {
                if (!Files.isRegularFile(p)) continue;
                String rel = dir.relativize(p).toString().replace('\\', '/');
                String name = prefix + rel;
                if (!seen.add(name)) continue;
                zos.putNextEntry(new java.util.zip.ZipEntry(name));
                Files.copy(p, zos);
                zos.closeEntry();
                n++;
            }
        }
        return n;
    }

    /** 复制版本：后台整目录复制（json id / jar 同步改名），完成后刷新列表 */
    private void onDuplicateVersion(String id) {
        showToast("正在复制版本「" + id + "」…", false);
        pool.submit(() -> {
            try {
                String newId = mc.duplicateVersion(id);
                Platform.runLater(() -> {
                    refreshInstalled();
                    refreshVerSelPage();
                    showToast("已复制：" + id + " → " + newId, false);
                    log("复制版本：" + id + " → " + newId);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> showToast("复制失败：" + ex.getMessage(), true));
            }
        });
    }

    /** 编辑版本备注：输入框写入 verNotes（空文本=清除备注），刷新列表即时显示 */
    private void onEditVerNote(String id) {
        javafx.scene.control.TextInputDialog dlg = new javafx.scene.control.TextInputDialog(verNotes.getOrDefault(id, ""));
        dlg.setTitle("版本备注");
        dlg.setHeaderText("为「" + id + "」设置备注");
        dlg.setContentText("备注（留空清除）：");
        dlg.showAndWait().ifPresent(text -> {
            String v = text == null ? "" : text.trim();
            if (v.isBlank()) verNotes.remove(id);
            else verNotes.put(id, v);
            saveConfig();
            refreshVerSelPage();
        });
    }

    /** 内置更新日志（新版本在顶部追加；与 Launcher.VERSION 对齐） */
    private static final String CHANGELOG = """
            v0.1.18beta（当前）
            · 新增：网络代理（HTTP / SOCKS5，支持账号密码）与网络诊断（官方源 / BMCLAPI / Modrinth / CurseForge 并发测速）
            · 新增：日志查看器（来源切换 / 关键字过滤 / 只看错误 / 自动刷新）与一键导出诊断包
            · 新增：游戏异常退出且没有崩溃报告时，自动分析 latest.log 并弹窗给出原因与建议
            · 新增：存档复制 / 重命名 / 导出 zip / 从 zip 导入（隔离版本自动放进对应目录）
            · 新增：截图大图页「设为启动器背景」
            · 新增：版本设置页「资源包管理」（启用 / 禁用 / 调整加载顺序，直接读写 options.txt）

            v0.1.17beta
            · 修复：重启启动器后背景图 / 标题栏 / 高性能显卡 / 窗口大小等设置被重置为默认
            · 修复：更新或删除旧启动器文件夹后设置丢失（配置与背景图自动备份并恢复）
            · 修复：勾选「使用高性能显卡」不生效（改为启动前写入显卡首选项）
            · 修复：联机列表点进服务器只启动游戏、不直接进服（1.20+ 使用 quickPlayMultiplayer）
            · 新增：设置页分类（启动 / 个性化 / 其他）
            · 新增：设置 → 其他 →「内存优化」（清空 Windows 待机缓存「已缓存」，与 PCL2 一致，需管理员授权）
            · 新增：同一台电脑任意目录登录一次后，其他目录的启动器自动登录
            · 优化：下载 Java 改为按并发数并行下载，进度与速度显示在下载悬浮球
            · 优化：启动器窗口可自由拖出 / 拉出屏幕范围

            v0.1.16beta
            · 新增：Mod 列表支持批量更新与逐个启停（复选框即时生效）
            · 新增：自定义下载支持批量链接、下载队列、暂停继续与历史记录
            · 新增：设置页「标题栏」（无 / 默认 / 文本 / 图片，图片可清除）
            · 新增：联机「我的服务器」可记忆服务器并绑定版本，点进二级页直接启动进入服务器
            · 新增：模组体检以 Fabric API 为首要检测项（缺失或版本不符直接提示并跳过其余检查）
            · 新增：Mod 更新检查支持 CurseForge，并大幅缩短检查耗时
            · 优化：自定义下载默认使用 Windows「下载」文件夹并记住上次选择的目录
            · 优化：大文件分片临时文件移入隐藏目录，下载结束自动清理
            · 优化：设置页「窗口大小」真正调整启动器窗口，手拉窗口后显示「自定义」
            · 优化：设置页「窗口大小」预设不会超过屏幕可视区
            · 修复：背景图下列表文字对比度过低看不清
            · 修复：多行链接输入框样式与其他输入框不一致

            v0.1.15beta
            · 新增：下载模块「自定义下载」，粘贴直链即可用 YHCL 多线程下载（分片并发 / 暂停继续 / 进度同步悬浮球）
            · 新增：设置页「缓存清理」（删除运行日志与扫描缓存，不动 cache 目录、存档、Mod 和设置）
            · 新增：设置页「问题反馈」（一键打开 GitHub / Gitee issue，自动附带版本、系统、Java 与最近日志）
            · 优化：外壳诊断日志合并进 yhcl.log（[stub] 前缀），不再单独生成 stub.log
            · 优化：任务管理器里的进程显示为 YHCL（内置运行时 exe 写入图标与版本信息）

            v0.1.14beta
            · 修复：没有 Java 环境变量的电脑上启动器闪退、不弹窗（where java 的提示文字被误当路径）
            · 新增：外壳启动日志与失败弹窗（解压失败 / 找不到 Java / 启动后立即退出都会提示并记录）

            v0.1.13beta
            · 新增：内置精简 Java 21 运行时，启动器不再依赖系统 Java
            · 新增：Mod 下载前置资源（显示在对应版本分组内，Fabric API 不作为前置出现）
            · 新增：背景图自适应方式（智能 / 居中 / 适应 / 拉伸 / 平铺 / 四角）
            · 新增：Java 缺失弹窗支持下载进度与暂停，「确定」直接进入启动器
            · 修复：无 Java 时启动器进不去、Java 扫描遗漏 .minecraft\\runtime 等目录
            · 修复：下载模块标签与实际页面不同步、Mod 详情「返回」不回上一页
            · 修复：Java 提示窗四周黑边、exe 文件版本显示 0.0.0.0
            · 移除：直连联机功能

            v0.1.12beta
            · 新增：设置页「更新提示」模式（有新版本自动下载 / 显示提示 / 仅重大漏洞更新 / 关闭更新提示）
            · 新增：关闭更新提示前弹出红色警告确认，避免误关后收不到修复
            · 新增：没有可用 Java 时启动器可一键下载便携 JRE 21 并直接进入，不再被挡在门外
            · 新增：进游戏缺 Java 的弹窗提供「打开 Java 官网」与「下载对应 Java」两个按钮
            · 新增：Java 搜索范围扩展到官方启动器托管运行时（.minecraft\\runtime）
            · 新增：版本选择页「打开版本文件夹」按钮
            · 新增：皮肤「当前皮肤」支持读取正版 / 第三方账户正在使用的皮肤
            · 新增：皮肤 3D 预览渲染外层（夹克 / 袖子 / 裤腿层）
            · 优化：皮肤平面图改为白底网格，支持滚轮缩放、右键平移，3D 视图右键拖动
            · 修复：Java 缺失提示窗四周黑边（关闭 DWM 边框/阴影并重绘背景）
            · 修复：设置页下拉菜单选项浅色文字看不清
            · 修复：皮肤 3D 模型左右侧面贴图反了

            v0.1.11beta
            · 新增：崩溃报告分析（游戏异常退出后自动解析最新报告并弹窗给出原因与建议）
            · 新增：数据包下载（搜索/详情/下载到指定存档的 datapacks）
            · 新增：Mod / 整合包 / 光影 / 材质包搜索支持中文、英文、拼音互搜（自动翻译后检索）
            · 新增：OptiFine 安装（以 Forge Mod 方式，仅在当前 Forge 版本兼容时显示可选版本）
            · 新增：Fabric 安装时可选 Fabric API，只列出与所选 Fabric Loader 兼容的版本
            · 新增：Fabric API 有可用版本但选择「不安装」时显示醒目红色提醒
            · 修复：不支持 NeoForge 的版本不再显示 NeoForge（Forge / Fabric 同理由真实版本列表决定）
            · 修复：Fabric API 兼容性检测下载整包 jar 过慢导致一直「加载中」
            · 修复：原版安装方式下残留的加载器版本下拉框与附加选项
            · 优化：记住上次选择的游戏版本，下次启动自动选中

            v0.1.10beta
            · 新增：存档页按版本分组，卡片式下拉展开/收起（全局存档单独一组）
            · 新增：皮肤 3D 预览支持 Alex 细手臂模型（自动识别 slim 皮肤）
            · 修复：从版本详情「返回列表」后无法切换下载模块其他 Tab
            · 修复：下载页「暂无数据」与加载动画叠加显示
            · 修复：首次打开存档页时卡片玻璃背景缺失
            · 优化：折叠/展开存档分组后玻璃背景即时重绘

            v0.1.9beta
            · 新增：下载页 Forge 打铁加载动画（版本 / Mod / 整合包 / 光影 / 材质包）
            · 新增：旧版本自动使用 Java 8；本机没有时自动下载并缓存（jre-legacy）
            · 新增：全局搜索支持设置项，回车直达并高亮对应设置卡片
            · 修复：1.16.5 Forge 因 classpath 上 log4j 版本重复而在 Java 17 下崩溃
            · 修复：启动游戏被资源补全误报为「缺 Java」而拦下
            · 修复：切页后加载动画残留 / 不消失
            · 优化：下载模块首次加载后才重放动画，切页自动刷新改为静默
            · 优化：托盘「下载完成」通知不再出现在启动游戏的资源下载上

            v0.1.8beta
            · 新增：实例导出整合包（版本行 ⇪，打包 mods / config / options / servers.dat）
            · 新增：模组体检（缺失依赖、重复 ID、加载器不匹配、无法识别的 jar）
            · 新增：全局搜索 Ctrl+K（页面 / 已安装版本 / 常用功能快捷跳转）
            · 新增：托盘常驻 + 下载完成通知（无下载时关闭直接退出，下载中收进托盘并在完成后自动关闭）
            · 修复：确认弹窗不显示导致删除版本毫无反应
            · 修复：托盘右键菜单中文显示为方块（改为 JavaFX 自绘菜单）
            · 优化：版本行图标统一尺寸、行底色更透明

            v0.1.7beta
            · 新增：皮肤创作页（64×64 像素编辑器，平面 / 3D 预览切换，导入导出）
            · 新增：PCL2 风格过渡动画（页面错峰入场、旧页淡出、导航滑块、按钮按压、提示条）
            · 新增：背景音乐（本地音频播放、音量 / 随机 / 循环、系统媒体浮窗 SMTC）
            · 新增：游戏音乐联动（启动播放·退出暂停，或启动暂停·退出播放）
            · 优化：自定义背景图按比例适配窗口（不再按图片原始像素拉伸）
            · 优化：设置页背景音乐区统一为玻璃卡片风格

            v0.1.6beta
            · 新增：联机页「我的服务器」——Motd / 在线人数 / 延迟实时查询
            · 新增：游戏管理页（截图 + 存档双页签）：世界打开 / 备份 zip / 删除
            · 新增：Mod 更新检查（Modrinth 哈希比对，过滤当前游戏版本）
            · 新增：一键修复游戏文件（全量 SHA1 校验，缺损自动补下）
            · 新增：版本复制（整目录复制，json / jar 同步改名）
            · 新增：版本备注（版本列表行内编辑与显示）
            · 新增：设置备份导出 / 导入（单文件，导入前自动留备份）
            · 新增：界面语言切换（中 / 英 / 日，重启生效）
            · 优化：主页卡片纵向压缩，一屏展示、滚轮不再滑动
            · 优化：JVM 原生开屏图，双击瞬间即有画面

            v0.1.5beta
            · 智能测速下载源（双源实测自动选最快）
            · 启动环境体检（六项毫秒级本地检查）
            · 启动器自更新（Gitee 优先 / GitHub 回退）

            v0.1.4beta
            · 开屏动画与玻璃拟态外观
            · 背景图主色提取、文字对比色自动翻转
            · Mod / 整合包 / 光影 / 材质双源下载与收藏
            """;

    /** 更新日志弹窗（内置 changelog，公告机制的本地内容源） */
    private void showChangelogDialog() {
        javafx.scene.control.Alert a = new javafx.scene.control.Alert(javafx.scene.control.Alert.AlertType.INFORMATION);
        a.setTitle("更新日志");
        a.setHeaderText("YHCL v" + Launcher.VERSION + " 更新日志");
        javafx.scene.control.TextArea ta = new javafx.scene.control.TextArea(CHANGELOG);
        ta.setEditable(false);
        ta.setWrapText(false);
        ta.setPrefSize(520, 380);
        ta.setStyle("-fx-font-family: 'Consolas', 'Microsoft YaHei UI', monospace; -fx-font-size: 12px;");
        a.getDialogPane().setContent(ta);
        a.showAndWait();
    }

    /** 导出设置备份：先落盘 config.json，再另存为用户选择的文件 */
    private void onExportSettings(javafx.scene.Node owner) {
        try {
            saveConfig();
            javafx.stage.FileChooser fc = new javafx.stage.FileChooser();
            fc.setTitle("导出设置备份");
            fc.getExtensionFilters().add(new javafx.stage.FileChooser.ExtensionFilter("YHCL 设置备份", "*.json"));
            fc.setInitialFileName("yhcl-设置备份-" + java.time.LocalDate.now() + ".json");
            java.io.File f = fc.showSaveDialog(owner.getScene() != null ? owner.getScene().getWindow() : null);
            if (f == null) return;
            Files.copy(CONFIG, f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            showToast("已导出设置备份：" + f.getName(), false);
            log("导出设置备份：" + f.getPath());
        } catch (Exception ex) {
            showToast("导出失败：" + ex.getMessage(), true);
        }
    }

    /** 导入设置备份：校验为合法配置后覆盖 config.json（旧配置留 .bak），重启启动器生效 */
    private void onImportSettings(javafx.scene.Node owner) {
        try {
            javafx.stage.FileChooser fc = new javafx.stage.FileChooser();
            fc.setTitle("导入设置备份");
            fc.getExtensionFilters().add(new javafx.stage.FileChooser.ExtensionFilter("YHCL 设置备份", "*.json"));
            java.io.File f = fc.showOpenDialog(owner.getScene() != null ? owner.getScene().getWindow() : null);
            if (f == null) return;
            // 先反序列化验证，坏文件不覆盖现有配置
            mapper.readValue(f, Config.class);
            if (Files.exists(CONFIG))
                Files.copy(CONFIG, CONFIG.resolveSibling("config.json.bak"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Files.copy(f.toPath(), CONFIG, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            showToast("设置已导入，重启启动器后生效", false);
            log("导入设置备份：" + f.getPath());
        } catch (Exception ex) {
            showToast("导入失败（不是有效的 YHCL 配置）：" + ex.getMessage(), true);
        }
    }

    /**
     * 设置页「内存优化」：清空 Windows 待机缓存（任务管理器「内存 → 已缓存」），与 PCL2 百宝箱一致。
     * 该操作需要管理员权限，点击时弹 UAC 提权，由 {@link MemPurge} 子进程执行后回传结果。
     */
    /* ==================== 存档备份 ==================== */

    /** 备份根目录：exe 目录\YHCL\backups\saves\<时间戳>\<存档名>.zip */
    private static Path savesBackupRoot() {
        return Launcher.appDir().resolve("backups").resolve("saves");
    }

    /** 设置页状态文字：最近一次备份 + 份数 */
    private static String savesBackupInfoText() {
        try {
            Path root = savesBackupRoot();
            if (Files.notExists(root)) return "还没有备份";
            List<Path> dirs;
            try (var st = Files.list(root)) { dirs = st.filter(Files::isDirectory).sorted().toList(); }
            if (dirs.isEmpty()) return "还没有备份";
            return "最近备份：" + dirs.get(dirs.size() - 1).getFileName() + "（共 " + dirs.size() + " 份）";
        } catch (Exception ex) {
            return "还没有备份";
        }
    }

    /** 备份全部存档：全局 saves + 各版本隔离目录 versions\<id>\saves（zip 名带版本前缀），只保留最近 5 份 */
    private int backupSaves() throws IOException {
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path dir = savesBackupRoot().resolve(stamp);
        Files.createDirectories(dir);
        int n = 0;
        Path globalSaves = mc.gameDir.resolve("saves");
        if (Files.isDirectory(globalSaves)) {
            try (var st = Files.list(globalSaves)) {
                for (Path p : st.toList()) {
                    if (!Files.isDirectory(p) || Files.notExists(p.resolve("level.dat"))) continue;   // 只备份有效存档
                    zipDirectory(p, dir.resolve(p.getFileName() + ".zip"));
                    n++;
                }
            }
        }
        Path versions = mc.gameDir.resolve("versions");
        if (Files.isDirectory(versions)) {
            try (var vst = Files.list(versions)) {
                for (Path v : vst.toList()) {
                    Path vs = v.resolve("saves");
                    if (!Files.isDirectory(vs)) continue;
                    String vid = v.getFileName().toString();
                    try (var st = Files.list(vs)) {
                        for (Path p : st.toList()) {
                            if (!Files.isDirectory(p) || Files.notExists(p.resolve("level.dat"))) continue;   // 只备份有效存档
                            zipDirectory(p, dir.resolve(vid + "__" + p.getFileName() + ".zip"));
                            n++;
                        }
                    }
                }
            }
        }
        if (n == 0) { try { Files.deleteIfExists(dir); } catch (Exception ignored) { } }
        pruneSavesBackups(5);
        return n;
    }

    /** 单目录递归压缩为 zip（保留相对路径） */
    private static void zipDirectory(Path src, Path zip) throws IOException {
        Files.createDirectories(zip.getParent());
        try (var zos = new java.util.zip.ZipOutputStream(Files.newOutputStream(zip));
             var walk = Files.walk(src)) {
            for (Path p : walk.toList()) {
                if (p.equals(src)) continue;
                String name = src.relativize(p).toString().replace('\\', '/');
                if (Files.isDirectory(p)) {
                    zos.putNextEntry(new java.util.zip.ZipEntry(name + "/"));
                    zos.closeEntry();
                } else {
                    zos.putNextEntry(new java.util.zip.ZipEntry(name));
                    Files.copy(p, zos);
                    zos.closeEntry();
                }
            }
        }
    }

    /** 解压 zip 到指定目录（跳过越界路径） */
    private static void unzipInto(Path zip, Path dst) throws IOException {
        try (var zis = new java.util.zip.ZipInputStream(Files.newInputStream(zip))) {
            java.util.zip.ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                Path out = dst.resolve(e.getName()).normalize();
                if (!out.startsWith(dst)) { zis.closeEntry(); continue; }
                if (e.isDirectory()) Files.createDirectories(out);
                else { Files.createDirectories(out.getParent()); Files.copy(zis, out); }
                zis.closeEntry();
            }
        }
    }

    /** 只保留最近 keep 份备份，其余整目录删除 */
    private static void pruneSavesBackups(int keep) {
        try {
            Path root = savesBackupRoot();
            if (Files.notExists(root)) return;
            List<Path> dirs;
            try (var st = Files.list(root)) { dirs = st.filter(Files::isDirectory).sorted().toList(); }
            for (int i = 0; i < dirs.size() - keep; i++) {
                try (var walk = Files.walk(dirs.get(i))) {
                    for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
                }
            }
        } catch (Exception ignored) { }
    }

    /** 立即备份：后台压缩，结束后刷新状态文字 */
    private void onBackupSaves(Button btn, Label info) {
        btn.setDisable(true);
        info.setText("正在备份…");
        pool.submit(() -> {
            int n;
            try {
                n = backupSaves();
            } catch (Exception ex) {
                Platform.runLater(() -> { btn.setDisable(false); info.setText("备份失败：" + ex.getMessage()); });
                return;
            }
            Platform.runLater(() -> {
                btn.setDisable(false);
                info.setText(n > 0 ? "已备份 " + n + " 个存档 · " + savesBackupInfoText() : "没有找到存档（saves 目录为空）");
                showToast(n > 0 ? "已备份 " + n + " 个存档" : "没有找到存档", n == 0);
                if (n > 0) { lastSavesBackupMs = System.currentTimeMillis(); saveConfig(); }
            });
        });
    }

    /** 恢复最近一次备份：当前同名存档先改名备份，再解压 */
    private void onRestoreSaves(Button btn, Label info) {
        List<Path> dirs;
        try {
            Path root = savesBackupRoot();
            if (Files.notExists(root)) { showToast("还没有任何存档备份", true); return; }
            try (var st = Files.list(root)) { dirs = st.filter(Files::isDirectory).sorted().toList(); }
        } catch (Exception ex) {
            showToast("读取备份目录失败", true);
            return;
        }
        if (dirs.isEmpty()) { showToast("还没有任何存档备份", true); return; }
        Path last = dirs.get(dirs.size() - 1);
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                "将用备份 " + last.getFileName() + " 覆盖 saves 里的同名存档。\n当前存档会先改名保留（.bak-时间戳），不会直接丢失。是否继续？",
                ButtonType.OK, ButtonType.CANCEL);
        confirm.setHeaderText("恢复存档备份");
        confirm.initOwner(mainStage);
        if (confirm.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) return;
        btn.setDisable(true);
        info.setText("正在恢复…");
        pool.submit(() -> {
            try {
                Path saves = mc.gameDir.resolve("saves");
                Files.createDirectories(saves);
                String bak = ".bak-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
                int n = 0;
                try (var st = Files.list(last)) {
                    for (Path zip : st.filter(p -> p.getFileName().toString().endsWith(".zip")).toList()) {
                        String name = zip.getFileName().toString();
                        name = name.substring(0, name.length() - 4);
                        Path savesDir = saves;
                        int sep = name.indexOf("__");
                        if (sep > 0) {
                            Path vroot = mc.gameDir.resolve("versions").resolve(name.substring(0, sep));
                            if (Files.isDirectory(vroot)) {
                                savesDir = vroot.resolve("saves");
                                name = name.substring(sep + 2);
                            }
                        }
                        Files.createDirectories(savesDir);
                        Path dst = savesDir.resolve(name);
                        if (Files.exists(dst)) Files.move(dst, savesDir.resolve(name + bak));
                        Files.createDirectories(dst);
                        unzipInto(zip, dst);
                        n++;
                    }
                }
                int cnt = n;
                Platform.runLater(() -> {
                    btn.setDisable(false);
                    info.setText(cnt > 0 ? "已恢复 " + cnt + " 个存档（原存档已改名 " + bak + "）" : "备份里没有存档");
                    showToast(cnt > 0 ? "已恢复 " + cnt + " 个存档" : "备份里没有存档", cnt == 0);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> { btn.setDisable(false); info.setText("恢复失败：" + ex.getMessage()); });
            }
        });
    }

    /** 上次自动备份尝试时间：10 秒防抖，避免勾选开关 / 定时器 / 手动操作同时触发重复备份 */
    private volatile long lastAutoBackupAttemptMs = 0L;

    /** 存档备份卡片（游戏管理 → 存档页）：立即备份 / 恢复最近备份 / 打开备份文件夹 / 自动备份开关 */
    private Node buildSavesBackupCard() {
        Label tip = new Label("存档备份");
        tip.getStyleClass().add("muted");
        Label desc = new Label("把每个存档压缩成 zip 备份到启动器目录（backups\\saves\\时间戳\\），"
                + "自动只保留最近 5 份；恢复时会把当前存档改名保留，不会直接覆盖。");
        desc.getStyleClass().addAll("muted", "small");
        desc.setWrapText(true);
        saveBakInfoLabel = new Label(savesBackupInfoText());
        saveBakInfoLabel.getStyleClass().addAll("muted", "small");
        Button backup = new Button("立即备份");
        backup.getStyleClass().add("accent-btn");
        backup.setOnAction(e -> onBackupSaves(backup, saveBakInfoLabel));
        Button restore = new Button("恢复最近备份");
        restore.getStyleClass().add("ghost-btn");
        restore.setOnAction(e -> onRestoreSaves(restore, saveBakInfoLabel));
        Button openDir = new Button("打开备份文件夹");
        openDir.getStyleClass().add("ghost-btn");
        openDir.setOnAction(e -> {
            Path t = savesBackupRoot();
            pool.submit(() -> {
                try {
                    Files.createDirectories(t);
                    Desktop.getDesktop().open(t.toFile());
                } catch (Exception ex) {
                    Platform.runLater(() -> showToast("打开目录失败：" + ex.getMessage(), true));
                }
            });
        });
        HBox row = new HBox(10, backup, restore, openDir, saveBakInfoLabel);
        row.setAlignment(Pos.CENTER_LEFT);
        CheckBox auto = new CheckBox("自动备份（每 30 分钟一次）");
        auto.getStyleClass().add("small");
        auto.setSelected(autoBackupSaves);
        auto.setOnAction(e -> {
            autoBackupSaves = auto.isSelected();
            saveConfig();
            updateAutoBackupTimer();
            if (autoBackupSaves) autoBackupTick();   // 开启后立即备份一次，之后每 30 分钟
        });
        VBox card = new VBox(10, tip, desc, row, auto);
        card.getStyleClass().add("card");
        return card;
    }

    /** 自动备份一次（后台执行，不阻塞界面） */
    private void autoBackupTick() {
        if (!autoBackupSaves) return;
        long now = System.currentTimeMillis();
        if (now - lastAutoBackupAttemptMs < 10_000) return;   // 10 秒内已触发过，直接跳过
        lastAutoBackupAttemptMs = now;
        pool.submit(() -> {
            try {
                int n = backupSaves();
                if (n <= 0) return;
                Platform.runLater(() -> {
                    lastSavesBackupMs = System.currentTimeMillis();
                    saveConfig();
                    if (saveBakInfoLabel != null) saveBakInfoLabel.setText(savesBackupInfoText());
                    log("已自动备份存档：" + n + " 个");
                });
            } catch (Exception ex) {
                log("自动备份存档失败：" + ex.getMessage());
            }
        });
    }

    /** 根据开关启停每 30 分钟的定时备份（关闭时不创建定时器） */
    private void updateAutoBackupTimer() {
        if (autoBackupTimer != null) { autoBackupTimer.stop(); autoBackupTimer = null; }
        if (!autoBackupSaves) return;
        autoBackupTimer = new Timeline(new KeyFrame(Duration.minutes(30), e -> autoBackupTick()));
        autoBackupTimer.setCycleCount(Timeline.INDEFINITE);
        autoBackupTimer.play();
    }

    private void optimizeMemory(Button btn, Label info) {
        btn.setDisable(true);
        info.setText("正在优化…（请在弹窗中点「是」授权）");
        pool.execute(() -> {
            String text = MemPurge.runElevated();
            Platform.runLater(() -> {
                btn.setDisable(false);
                info.setText(text);
                log("内存优化：" + text);
            });
        });
    }

    /** 内存优化卡片旁的实时文字：当前待机缓存（任务管理器里的「已缓存」） */
    private static String memLabelText() {
        long mb = MemPurge.standbyMB();
        return mb >= 0 ? "当前已缓存约 " + mb + " MB" : "";
    }

    /** 设置页「删除缓存」：清理日志与扫描缓存（不动 cache 目录 / 存档 / Mod / 设置） */
    private void onClearCache(Button btn) {
        if (!confirmWarning("即将删除启动器日志与扫描缓存：\n"
                + "· yhcl.log（运行日志）\n"
                + "· java.cache / mcmod-cache.tsv（扫描缓存）\n\n"
                + "不会删除 cache 目录、存档、Mod、整合包和设置。"
                + "删除后首次启动会重新扫描 Java。\n是否继续？"))
            return;
        btn.setDisable(true);
        pool.submit(() -> {
            long freed = 0;
            List<String> failed = new ArrayList<>();
            Path appDir = Launcher.appDir();

            // 日志：Windows 下当前进程可能仍持有句柄，删不掉就退化为清空
            Path logFile = appDir.resolve("yhcl.log");
            try {
                if (Files.exists(logFile)) {
                    long size = Files.size(logFile);
                    try {
                        Files.deleteIfExists(logFile);
                    } catch (IOException busy) {
                        Files.write(logFile, new byte[0]);
                    }
                    freed += size;
                }
            } catch (IOException ignored) { }

            for (Path p : List.of(appDir.resolve("java.cache"), appDir.resolve("mcmod-cache.tsv"))) {
                try {
                    if (Files.isRegularFile(p)) {
                        long size = Files.size(p);
                        Files.deleteIfExists(p);
                        freed += size;
                    }
                } catch (IOException ex) {
                    failed.add(p.getFileName().toString());
                }
            }
            JavaLocator.clearCache();   // 内存里的扫描结果也清掉，下次重新扫描
            long freedFinal = freed;
            Platform.runLater(() -> {
                btn.setDisable(false);
                if (failed.isEmpty()) showToast("缓存已删除，释放 " + fmtSize(freedFinal), false);
                else showToast("部分缓存无法删除（可能被占用）：" + String.join("、", failed), true);
            });
        });
    }

    /** 反馈用的诊断信息：版本 / 系统 / Java / 游戏目录 / 最近日志 */
    private String diagnosticsText() {
        StringBuilder sb = new StringBuilder();
        sb.append("启动器版本：").append(Launcher.VERSION).append('\n');
        sb.append("系统：").append(System.getProperty("os.name")).append(' ')
                .append(System.getProperty("os.version")).append(' ')
                .append(System.getProperty("os.arch")).append('\n');
        sb.append("Java：").append(System.getProperty("java.version")).append(' ')
                .append(System.getProperty("java.vendor")).append('\n');
        sb.append("游戏目录：").append(mc.gameDir).append('\n');
        Path log = Launcher.appDir().resolve("yhcl.log");
        if (Files.isRegularFile(log)) {
            try {
                List<String> lines = Files.readAllLines(log, StandardCharsets.UTF_8);
                int from = Math.max(0, lines.size() - 30);
                String tail = String.join("\n", lines.subList(from, lines.size()));
                if (tail.length() > 1200) tail = tail.substring(tail.length() - 1200);
                sb.append("\n最近日志：\n```\n").append(tail).append("\n```");
            } catch (IOException ignored) { }
        }
        return sb.toString();
    }

    private void copyDiagnostics(Button btn) {
        ClipboardContent cc = new ClipboardContent();
        cc.putString(diagnosticsText());
        Clipboard.getSystemClipboard().setContent(cc);
        showToast("诊断信息已复制，粘贴到反馈里即可", false);
    }

    /** 打开 GitHub / Gitee 新建 issue 页面，预填标题、问题描述模板和诊断信息 */
    private void openIssueFeedback(boolean github) {
        String title = "Bug 反馈：";
        String body = "### 问题描述\n（请在这里描述问题、复现步骤和期望结果）\n\n### 诊断信息\n"
                + diagnosticsText();
        try {
            String url;
            if (github) {
                url = "https://github.com/Ying-Hun/YHCL/issues/new?title=" + enc(title)
                        + "&body=" + enc(body);
            } else {
                url = "https://gitee.com/Ying_Hun/YHCL/issues/new?issue[title]=" + enc(title)
                        + "&issue[description]=" + enc(body);
            }
            Desktop.getDesktop().browse(new URI(url));
        } catch (Exception ex) {
            showToast("打开发布页面失败：" + ex.getMessage(), true);
        }
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** 导入整合包：文件选择器 → 复用拖入整合包的安装管线 */
    private void onImportModpack(javafx.scene.Node owner) {        FileChooser fc = new FileChooser();
        fc.setTitle("选择整合包（.mrpack / .zip，支持 Modrinth / CurseForge / MCBBS / HMCL / MultiMC / PCL 懒人包）");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("整合包", "*.mrpack", "*.zip"));
        File f = fc.showOpenDialog(owner.getScene() != null ? owner.getScene().getWindow() : null);
        if (f != null) handleDroppedModpack(f.toPath());
    }

    /* ==================== 左侧导航 ==================== */
    private StackPane buildRail() {
        VBox rail = new VBox(10);
        railBox = rail;
        rail.setPadding(new Insets(18, 12, 18, 12));
        rail.setPrefWidth(96);
        rail.setMinWidth(96);   // 菜单栏绝不允许被右侧内容压缩
        rail.setAlignment(Pos.TOP_CENTER);

        // 选中滑块：垫在按钮下方的圆角色块，切换页面时滑动到新按钮位置（PCL2 导航药丸效果）
        Region pill = new Region();
        pill.getStyleClass().add("rail-pill");
        pill.setMouseTransparent(true);
        pill.setManaged(false);
        pill.setOpacity(0);
        railPill = pill;

        StackPane railRoot = new StackPane(pill, rail);
        railRoot.getStyleClass().add("rail");
        railRoot.setPrefWidth(96);
        railRoot.setMinWidth(96);
        this.railRoot = railRoot;

        Label logoText = new Label("YH");
        StackPane logo = new StackPane(logoText);
        logo.getStyleClass().add("logo");
        logo.setPrefSize(56, 56);

        ToggleGroup g = new ToggleGroup();
        g.selectedToggleProperty().addListener((o, ov, nv) -> {
            if (nv == null && ov != null) { ov.setSelected(true); return; }
            if (nv instanceof Node nb) animateRailPill(nb);
        });
        ToggleButton home = railHome = railBtn(I18n.t("首页"), g, true);
        ToggleButton dl = railDl = railBtn(I18n.t("下载"), g, false);
        ToggleButton shots = railShots = railBtn(I18n.t("游戏管理"), g, false);
        ToggleButton skin = railSkin = railBtn(I18n.t("皮肤"), g, false);
        ToggleButton frp = railFrp = railBtn(I18n.t("联机"), g, false);
        ToggleButton sett = railSett = railBtn(I18n.t("设置"), g, false);
        ToggleButton logs = railLogs = railBtn(I18n.t("日志"), g, false);
        home.setOnAction(e -> {
            showPage(homePage, "首页");
            detectLocalGameDir();
            refreshInstalled();
        });
        dl.setOnAction(e -> {
            showPage(downloadHubPage, "下载 / 版本下载");
            refreshDownloadHubMcVersions();   // 进入下载模块时自动刷新游戏版本下拉
            ensureMcVersionChoices();   // 点击下载模块即自动获取游戏版本清单（完成前下拉显示「正在加载」）
            // 默认切到版本下载 Tab 首次自动获取版本列表
            switchDownloadHubTab("versions");
            if (manifestCache.isEmpty()) onLoadManifest();
        });
        shots.setOnAction(e -> {
            showPage(shotsPage, "截图");
            refreshShots();   // 点开截图自动识别截图文件夹并加载截图
        });
        skin.setOnAction(e -> showPage(skinPage, "皮肤"));
        frp.setOnAction(e -> {
            showPage(frpHubPage, "联机");
            refreshDownloadHubMcVersions();   // 进入联机模块时刷新游戏版本下拉（含 VoxLink 页目标版本）
        });
        sett.setOnAction(e -> showPage(settingsPage, "设置"));
        logs.setOnAction(e -> showPage(logsPage, "运行日志"));

        Region spacer = new Region();
        VBox.setVgrow(spacer, Priority.ALWAYS);
        Label ver = new Label("v" + Launcher.VERSION);
        ver.getStyleClass().addAll("muted-2", "small");

        Region gap = new Region();
        gap.setPrefHeight(14);
        rail.getChildren().addAll(logo, gap, home, dl, shots, skin, frp, sett, logs, spacer, ver);
        return railRoot;
    }

    /** 选中滑块滑动到目标导航按钮：首次直接落位，之后 220ms 强平滑滑动（PCL2 导航高亮） */
    private void animateRailPill(Node btn) {
        if (railPill == null || railBox == null) return;
        Bounds b = btn.getBoundsInParent();
        if (b.getHeight() <= 1 || b.getWidth() <= 1) {
            // 首帧尚未布局完成：等下一帧再量，最多重试 60 帧
            int tries = railPill.getProperties().get("yhclPillTries") instanceof Integer i ? i : 0;
            if (tries >= 60) return;
            railPill.getProperties().put("yhclPillTries", tries + 1);
            Platform.runLater(() -> animateRailPill(btn));
            return;
        }
        railPill.getProperties().remove("yhclPillTries");
        railPill.resizeRelocate(b.getMinX(), 0, b.getWidth(), b.getHeight());
        railPill.setOpacity(1);
        Object prev = railPill.getProperties().get(PILL_ANIM);
        if (prev instanceof Animation a) a.stop();
        double target = b.getMinY();
        if (!railPillPlaced) {
            railPill.setTranslateY(target);
            railPillPlaced = true;
            return;
        }
        Timeline tl = new Timeline(
                new KeyFrame(Duration.ZERO, new KeyValue(railPill.translateYProperty(), railPill.getTranslateY())),
                new KeyFrame(Duration.millis(220),
                        new KeyValue(railPill.translateYProperty(), target, EASE_OUT_STRONG)));
        railPill.getProperties().put(PILL_ANIM, tl);
        tl.play();
    }

    private ToggleButton railBtn(String text, ToggleGroup g, boolean sel) {
        ToggleButton b = new ToggleButton(text);
        b.getStyleClass().add("rail-btn");
        b.setToggleGroup(g);
        b.setSelected(sel);
        b.setMaxWidth(Double.MAX_VALUE);
        return b;
    }

    /* ==================== 中部容器 ==================== */
    private VBox buildCenter() {
        crumb = new Label("首页");
        crumb.getStyleClass().addAll("muted", "small");

        // 顶部搜索框：点击或直接输入即打开全局搜索（与 Ctrl+K 同一套面板）
        TextField topSearch = new TextField();
        topSearch.setPromptText("搜索页面、版本、功能…  Ctrl+K");
        topSearch.getStyleClass().add("top-search");
        topSearch.setPrefWidth(260);
        topSearch.setMinWidth(160);
        topSearch.setMaxWidth(320);
        topSearch.setOnMouseClicked(e -> openSearch(""));
        topSearch.textProperty().addListener((o, a, b) -> {
            if (b == null || b.isEmpty()) return;
            topSearch.clear();   // 输入的字符转交给全局搜索面板，避免顶栏残留
            openSearch(b);
        });
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox header = new HBox(10, crumb, spacer, topSearch);
        header.setAlignment(Pos.CENTER_LEFT);
        header.setPadding(new Insets(2, 6, 0, 6));

        pageHolder = new StackPane();
        VBox.setVgrow(pageHolder, Priority.ALWAYS);

        VBox center = new VBox(10, header, pageHolder);
        return center;
    }

    private void showPage(Pane page, String name) {
        Launcher.diag("showPage -> " + name);
        setCrumb(name);
        // 页面常驻场景、仅切可见性：节点被摘出场景再挂回时，CSS 计算状态会被清空且约一半概率
        // 不再重算（卡片 padding/背景/字体回落默认，表现为"模块完全透明"），故不再 setAll 摘挂
        // 先收掉上一轮未完成的出场动画并复位，避免快速连切时把当前页误隐藏
        for (Node c : pageHolder.getChildren()) {
            Object a = c.getProperties().remove(EXIT_ANIM);
            if (a instanceof Animation an) an.stop();
            c.setOpacity(1);
            c.setTranslateY(0);
        }
        List<Node> exiting = new ArrayList<>();
        for (Node c : pageHolder.getChildren()) {
            if (c != page) {
                if (c.isVisible()) exiting.add(c);
                else c.setManaged(false);
            }
        }
        if (!pageHolder.getChildren().contains(page)) pageHolder.getChildren().add(page);
        page.setVisible(true);
        page.setManaged(true);
        i18nDiagLeft = 30;   // 本轮漏翻诊断预算
        translateTree(page);   // 页面按需入树：首次显示时补翻（构建时 t() 只覆盖部分文案，未入树页面全树翻译够不到）
        hardenComboPopups(page);   // 页面首次入树后才扫得到内部下拉框（启动时未入树的页面会漏加固）
        currentPage = page;
        currentPageName = name;
        animateIn(page);
        // 旧页面淡出 + 轻微上移（PCL2 切页时旧内容先退出，再让新页面入场）
        for (Node c : exiting) fadeOutPage(c);
        syncRail(page);
        applyAdaptiveTextColors();   // 新页面背景上的文字跟随背景配色
        if (page == settingsPage) updateGlMemLabels();
        if (page == terraPage) ensureTerraTool();   // 点开陶瓦模块即开始下载工具
        if (page == downloadHubPage && downloadHubContentHolder != null) {
            if (downloadHubContentHolder.getChildren().isEmpty()) {
                switchDownloadHubTab("versions");   // 子页被单独显示过（节点被移走）时补回默认 Tab
            } else {
                syncDownloadHubTabSelection();   // 上方 Tab 跟随实际内容，避免选中项与页面不一致
            }
        }
        if (page == downloadPage) { refreshDownload(); hideBall(); }
        else if (mc.monitor.running()) showBall();   // 离开详情页时若下载仍在进行，重新弹出悬浮球
        syncDlTicker();
        syncMcLoading();   // 切页：只在发起加载的页面显示动画，其余页面暂停并隐藏
        // frp 页面打开时启动状态刷新，离开就停
        if (frpTicker != null) {
            if (page == frpPage) {
                refreshFrpUi();
                if (frpTicker.getStatus() != Animation.Status.RUNNING) frpTicker.play();
            } else if (frpTicker.getStatus() == Animation.Status.RUNNING) {
                frpTicker.stop();
            }
        }
    }

    /* ==================== 托盘常驻 + 下载通知 ==================== */

    /** 创建托盘图标：支持则关闭窗口仅收进托盘；不支持则保持原「关闭即退出」 */
    private void installTray() {
        try {
            if (!java.awt.SystemTray.isSupported()) return;
            java.awt.Image img = toAwtImage(loadLogo("/logo-64.png"));
            if (img == null) img = toAwtImage(loadLogo("/logo-32.png"));
            if (img == null) return;
            // AWT 原生 PopupMenu 在 Windows 上无法渲染中文（设置任何字体都显示方块），
            // 所以右键菜单改用 JavaFX 自绘，文案与应用内完全一致
            trayIcon = new java.awt.TrayIcon(img, "YHCL · Minecraft 启动器");
            trayIcon.setImageAutoSize(true);
            trayIcon.addActionListener(e -> Platform.runLater(this::showMainWindow));
            trayIcon.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override public void mouseReleased(java.awt.event.MouseEvent e) {
                    if (e.isPopupTrigger()) Platform.runLater(App.this::showTrayMenu);
                }
            });
            java.awt.SystemTray.getSystemTray().add(trayIcon);
            log("托盘图标已启用");
        } catch (Exception ex) {
            trayIcon = null;
            log("托盘不可用（关闭窗口将直接退出）：" + ex.getMessage());
        }
    }

    /** 托盘右键菜单：JavaFX 自绘（AWT 原生菜单在 Windows 上中文只能显示方块） */
    private void showTrayMenu() {
        if (mainStage == null) return;
        if (trayMenuStage != null && trayMenuStage.isShowing()) { trayMenuStage.hide(); return; }
        if (trayMenuStage == null) {
            VBox menu = new VBox(2);
            menu.setPadding(new Insets(8));
            menu.setPrefWidth(170);
            menu.setStyle("-fx-background-color: rgba(16, 30, 40, 0.97);"
                    + "-fx-background-radius: 12;"
                    + "-fx-border-color: rgba(45, 212, 191, 0.45);"
                    + "-fx-border-radius: 12; -fx-border-width: 1;");
            Button showBtn = trayMenuBtn("显示主界面");
            showBtn.setOnAction(e -> { trayMenuStage.hide(); showMainWindow(); });
            Button exitBtn = trayMenuBtn("退出 YHCL");
            exitBtn.setOnAction(e -> { trayMenuStage.hide(); shutdownLauncher(); });
            Region sep = new Region();
            sep.setPrefHeight(1);
            sep.setStyle("-fx-background-color: rgba(255, 255, 255, 0.15);");
            menu.getChildren().addAll(showBtn, sep, exitBtn);
            Scene sc = new Scene(menu);
            sc.setFill(Color.TRANSPARENT);
            trayMenuStage = new Stage(StageStyle.TRANSPARENT);
            trayMenuStage.setScene(sc);
            trayMenuStage.setAlwaysOnTop(true);
            trayMenuStage.focusedProperty().addListener((o, a, f) -> {
                if (f) {
                    trayMenuFocusedOnce = true;
                } else if (trayMenuFocusedOnce) {
                    trayMenuFocusedOnce = false;
                    trayMenuStage.hide();   // 点到别处自动收起
                }
            });
            menu.applyCss();
            menu.layout();
            trayMenuW = Math.max(60, menu.prefWidth(-1));
            trayMenuH = Math.max(40, menu.prefHeight(-1));
        }
        trayMenuFocusedOnce = false;

        // 用 JavaFX 自己的逻辑屏幕坐标取鼠标位置（AWT 是物理像素，缩放后会对不上）
        javafx.scene.robot.Robot robot = new javafx.scene.robot.Robot();
        double mx = robot.getMouseX();
        double my = robot.getMouseY();
        javafx.stage.Screen scr = javafx.stage.Screen.getPrimary();
        for (javafx.stage.Screen s : javafx.stage.Screen.getScreens()) {
            if (s.getBounds().contains(mx, my)) { scr = s; break; }
        }
        javafx.geometry.Rectangle2D vb = scr.getVisualBounds();
        double x = mx - 12;
        double y = my - trayMenuH - 12;          // 默认弹在鼠标（托盘图标）上方
        if (y < vb.getMinY() + 4) y = my + 12;   // 上方放不下就翻到下方
        x = Math.max(vb.getMinX() + 4, Math.min(x, vb.getMaxX() - trayMenuW - 4));
        y = Math.max(vb.getMinY() + 4, Math.min(y, vb.getMaxY() - trayMenuH - 4));
        // 必须在 show() 之前定位：新 Stage 默认居中，show 后再设会被初始定位覆盖
        trayMenuStage.setX(x);
        trayMenuStage.setY(y);
        trayMenuStage.show();
        trayMenuStage.toFront();
        trayMenuStage.requestFocus();
    }

    private Button trayMenuBtn(String text) {
        Button b = new Button(text);
        b.setMaxWidth(Double.MAX_VALUE);
        b.setAlignment(Pos.CENTER_LEFT);
        String base = "-fx-background-color: transparent; -fx-text-fill: #e8f1f5;"
                + "-fx-font-size: 13px; -fx-padding: 8 16; -fx-background-radius: 8;";
        String hover = "-fx-background-color: rgba(45, 212, 191, 0.24); -fx-text-fill: #ffffff;"
                + "-fx-font-size: 13px; -fx-padding: 8 16; -fx-background-radius: 8;";
        b.setStyle(base);
        b.setOnMouseEntered(e -> b.setStyle(hover));
        b.setOnMouseExited(e -> b.setStyle(base));
        return b;
    }

    /** JavaFX Image → AWT Image（托盘图标；不依赖 javafx.swing 模块） */
    private static java.awt.Image toAwtImage(Image fx) {
        if (fx == null) return null;
        int w = (int) Math.max(1, fx.getWidth());
        int h = (int) Math.max(1, fx.getHeight());
        java.awt.image.BufferedImage bi = new java.awt.image.BufferedImage(w, h,
                java.awt.image.BufferedImage.TYPE_INT_ARGB);
        PixelReader pr = fx.getPixelReader();
        if (pr == null) return null;
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) bi.setRGB(x, y, pr.getArgb(x, y));
        return bi;
    }

    private void showMainWindow() {
        if (mainStage == null) return;
        if (!mainStage.isShowing()) mainStage.show();
        mainStage.setIconified(false);
        mainStage.toFront();
        mainStage.requestFocus();
    }

    /* ==================== 全局搜索面板（Ctrl+K） ==================== */

    private void installSearch(Scene scene) {
        if (!searchKeysInstalled) {
            searchKeysInstalled = true;
            scene.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
                if (e.isControlDown() && e.getCode() == javafx.scene.input.KeyCode.K) {
                    e.consume();
                    toggleSearch();
                } else if (gsLayer != null && gsLayer.isVisible()) {
                    if (e.getCode() == javafx.scene.input.KeyCode.ESCAPE) { e.consume(); hideSearch(); }
                    else if (e.getCode() == javafx.scene.input.KeyCode.ENTER) { e.consume(); runSearchHit(); }
                }
            });
        }
        if (rootPane == null) return;
        if (gsLayer != null && rootPane.getChildren().contains(gsLayer)) return;
        gsField = new TextField();
        gsField.setPromptText("搜索页面、版本、Mod、整合包、光影、材质包、截图或功能…（Enter 打开，Esc 关闭）");
        gsField.getStyleClass().add("dark-box");
        gsField.setMinWidth(0);   // 输入框默认最小宽度会超过面板宽度，必须归零
        gsList = new ListView<>();
        gsList.setPrefHeight(320);
        gsList.setMinWidth(0);    // 同上：ListView 默认最小宽度会把 VBox 撑出面板
        gsList.setPrefWidth(548);
        Label gsEmpty = new Label("输入关键词开始搜索");
        gsEmpty.setStyle("-fx-text-fill: #cbd5dc;");
        gsList.setPlaceholder(gsEmpty);
        gsList.setCellFactory(lv -> new ListCell<>() {
            @Override protected void updateItem(SearchHit h, boolean empty) {
                super.updateItem(h, empty);
                if (empty || h == null) { setText(null); return; }
                setText(h.label() + "   ·  " + h.hint());
            }
        });
        VBox box = new VBox(10, gsField, gsList);
        box.setMinWidth(0);          // 防止子控件最小宽度反向撑宽面板
        box.setPrefWidth(580);
        box.setMaxWidth(580);
        box.setMaxHeight(Region.USE_PREF_SIZE);   // 高度按内容收缩，不要撑满整窗
        box.setPadding(new Insets(16));
        // 实底深色面板：不能用 .card（该样式本身无底色，靠运行时玻璃图，会让下层页面文字透出来）
        box.setStyle("-fx-background-color: rgba(13, 28, 38, 0.96);"
                + "-fx-background-radius: 16;"
                + "-fx-border-color: rgba(45, 212, 191, 0.45);"
                + "-fx-border-width: 1;"
                + "-fx-border-radius: 16;"
                + "-fx-effect: dropshadow(gaussian, rgba(0, 0, 0, 0.45), 20, 0.2, 0, 8);");
        StackPane.setAlignment(box, Pos.TOP_CENTER);
        StackPane.setMargin(box, new Insets(110, 0, 0, 0));
        gsLayer = new StackPane(box);
        gsLayer.setStyle("-fx-background-color: rgba(0, 0, 0, 0.35);");
        gsLayer.setOnMousePressed(e -> { if (e.getTarget() == gsLayer) hideSearch(); });
        gsLayer.setVisible(false);
        gsLayer.setManaged(false);
        rootPane.getChildren().add(gsLayer);
        gsField.textProperty().addListener((o, a, b) -> updateSearch(b));
        gsField.setOnAction(e -> runSearchHit());
        gsList.setOnMouseClicked(e -> { if (e.getClickCount() == 1) runSearchHit(); });
    }

    private void toggleSearch() {
        if (gsLayer == null) return;
        if (gsLayer.isVisible()) { hideSearch(); return; }
        gsLayer.setVisible(true);
        gsLayer.setManaged(true);
        gsField.clear();
        updateSearch("");
        gsField.requestFocus();
    }

    /** 直接打开全局搜索面板（可带初始关键词）：供顶部搜索框复用 */
    private void openSearch(String preset) {
        if (gsLayer == null || gsField == null) return;
        gsLayer.setVisible(true);
        gsLayer.setManaged(true);
        String q = preset == null ? "" : preset;
        gsField.setText(q);
        updateSearch(q);
        gsField.requestFocus();
        gsField.positionCaret(q.length());
    }

    private void hideSearch() {
        if (gsLayer == null) return;
        gsLayer.setVisible(false);
        gsLayer.setManaged(false);
    }

    private void runSearchHit() {
        SearchHit h = gsList == null ? null : gsList.getSelectionModel().getSelectedItem();
        if (h == null) return;
        hideSearch();
        h.action().run();
    }

    private void updateSearch(String q) {
        if (gsList == null) return;
        String s = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        List<SearchHit> hits = new ArrayList<>();
        for (SearchHit h : buildSearchHits()) {
            if (s.isEmpty() || h.label().toLowerCase(Locale.ROOT).contains(s)
                    || h.hint().toLowerCase(Locale.ROOT).contains(s)
                    || h.keywords().toLowerCase(Locale.ROOT).contains(s)) hits.add(h);
            if (hits.size() >= 60) break;
        }
        gsList.getItems().setAll(hits);
        if (!hits.isEmpty()) gsList.getSelectionModel().selectFirst();
    }

    private List<SearchHit> buildSearchHits() {
        List<SearchHit> hits = new ArrayList<>();
        hits.add(new SearchHit("首页", "页面", () -> showPage(homePage, "首页")));
        hits.add(new SearchHit("下载", "页面", () -> showPage(downloadPage, "下载")));
        hits.add(new SearchHit("联机", "页面", () -> showPage(frpHubPage, "联机")));
        hits.add(new SearchHit("截图", "页面", () -> showPage(shotsPage, "截图")));
        hits.add(new SearchHit("皮肤", "页面", () -> showPage(skinPage, "皮肤")));
        hits.add(new SearchHit("设置", "页面", () -> showPage(settingsPage, "设置")));
        hits.add(new SearchHit("日志", "页面", () -> showPage(logsPage, "日志")));
        hits.add(new SearchHit("版本管理", "页面", () -> showPage(verSelPage, "版本管理")));
        hits.add(new SearchHit("导入整合包", "功能", () -> onImportModpack(gsLayer)));
        hits.add(new SearchHit("打开游戏目录", "功能", () -> {
            try { Desktop.getDesktop().open(mc.gameDir.toFile()); } catch (Exception ignored) { }
        }));
        hits.add(new SearchHit("检查启动器更新", "功能", () -> pool.submit(() -> {
            try {
                UpdateChecker.Latest l = UpdateChecker.check(Launcher.VERSION);
                Platform.runLater(() -> {
                    if (l == null) showUpdateDialog("已是最新版本", "v" + Launcher.VERSION,
                            "当前已是最新版本，无需更新。", null);
                    else showUpdateFoundDialog(l);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> showUpdateDialog("检查更新失败", "网络不通或仓库不可达",
                        ex.getMessage(), null));
            }
        })));
        for (String id : mc.getInstalled()) {
            hits.add(new SearchHit(id, "已安装版本", () -> {
                refreshInstalled();
                installedVerBox.getSelectionModel().select(id);
                showPage(homePage, "首页");
                showToast("已选择版本：" + id, false);
            }));
        }
        // 各页面当前卡片：下载列表 / 版本清单 / 截图 / 收藏（数据刷新时更新索引）
        for (List<SearchHit> list : cardHitsByKind.values()) hits.addAll(list);
        return hits;
    }

    /* ==================== 语言即时切换（重建 UI，无需重启） ==================== */

    /** 切换界面语言：加载语言包 → 存配置 → 立即重建全部界面并恢复当前页 */
    private void switchLanguage(String code) {
        if (code == null || code.equals(uiLang)) return;
        uiLang = code;
        I18n.load(code);
        saveConfig();
        rebuildUI();
        String name = "zh".equals(code) ? "中文" : "en".equals(code) ? "English" : "日本語";
        showToast(I18n.t("界面语言") + "：" + name, false);
        log("界面语言已切换：" + code);
    }

    /**
     * 重建整棵 UI 树并换入同一 Scene（CSS/事件过滤器/滚轮加速全部保留）：
     * 文案在构建时经 I18n.t() 求值，重建即完成翻译生效；配置经 loadConfig 回填新控件、背景图重新应用。
     * 构建序列与 start() 保持同步——新增页面时两处都要加。
     */
    private void rebuildUI() {
        String key = currentPageKey();
        if (dlTicker != null) dlTicker.stop();
        if (ballAutoHide != null) ballAutoHide.stop();
        toast = null;          // toast 挂在旧 root 上，重建后在新 root 重新创建
        toastAnim = null;
        toastHide = null;

        // ==== 与 start() 的构建序列保持同步 ====
        homePage = buildHome();
        versionsPage = buildVersions();
        detailPage = buildDetail();
        modDlPage = buildModDownload();
        packModpack = new PackDl("modpack", "整合包", null);
        packModpack.page = buildPackDownload(packModpack);
        packShader = new PackDl("shader", "光影", "shaderpacks");
        packShader.page = buildPackDownload(packShader);
        packRes = new PackDl("resourcepack", "材质包", "resourcepacks");
        packRes.page = buildPackDownload(packRes);
        packData = new PackDl("datapack", "数据包", "datapacks");
        packData.page = buildPackDownload(packData);
        downloadHubPage = buildDownloadHub();
        verSetPage = buildVerSettings();
        verSelPage = buildVerSelPage();
        downloadPage = buildDownloadPage();
        frpPage = buildFrp();
        terraPage = buildTerra();
        voxPage = buildVox();
        frpHubPage = buildFrpHub();
        shotsPage = buildShots();
        skinPage = buildSkin();
        settingsPage = buildSettings();
        logsPage = buildLogs();

        downloadBall = buildDownloadBall();
        musicBall = buildMusicBall();
        dlTicker = new Timeline(new KeyFrame(Duration.millis(400), e -> refreshDownload()));
        dlTicker.setCycleCount(Animation.INDEFINITE);
        ballAutoHide = new PauseTransition(Duration.seconds(6));
        ballAutoHide.setOnFinished(e -> hideBall());

        HBox content = new HBox(18, buildRail(), buildCenter());
        content.setPadding(new Insets(6, 18, 18, 18));
        HBox.setHgrow(content.getChildren().get(1), Priority.ALWAYS);

        Pane titleBar = buildTitleBar(mainStage);
        VBox shell = new VBox(titleBar, content);
        shell.getStyleClass().add("shell");
        VBox.setVgrow(content, Priority.ALWAYS);

        bgLayer = new Pane();
        bgLayer.getStyleClass().add("bg-image");
        bgLayer.setVisible(false);
        bgLayer.setManaged(false);
        bgDim = new Pane();
        bgDim.getStyleClass().add("bg-dim");
        bgDim.setVisible(false);
        bgDim.setManaged(false);
        bgWrap = new StackPane(bgLayer, bgDim);
        bgWrap.getStyleClass().add("bg-base");
        bgClip = new Rectangle();
        bgClip.setArcWidth(48);
        bgClip.setArcHeight(48);
        bgClip.widthProperty().bind(shell.widthProperty());
        bgClip.heightProperty().bind(shell.heightProperty());
        bgClip.layoutXProperty().bind(shell.layoutXProperty());
        bgClip.layoutYProperty().bind(shell.layoutYProperty());
        bgWrap.setClip(bgClip);

        bgTint = new Pane();
        bgTint.setMouseTransparent(true);
        bgTint.setVisible(false);
        bgTint.setManaged(false);

        StackPane root = new StackPane(bgWrap, bgTint, shell, downloadBall, musicBall);
        StackPane.setAlignment(downloadBall, Pos.BOTTOM_RIGHT);
        StackPane.setAlignment(musicBall, Pos.BOTTOM_RIGHT);
        StackPane.setMargin(shell, new Insets(10));
        StackPane.setMargin(downloadBall, new Insets(0, 34, 34, 0));
        StackPane.setMargin(musicBall, new Insets(0, 34, 34, 0));

        rootPane = root;
        hardenComboPopups(root);
        installPressAnim(root);
        // 重建 UI 后旧的动画节点随旧 pageHolder 一起废弃
        mcLoading = null;
        mcLoadingBox = null;
        forge = null;
        loadingBusy.clear();
        loadingAnchors.clear();
        // 语言切换不重播开屏动画（splashLayer 保持已结束状态，不加入新 root）

        Rectangle tintClip = new Rectangle();
        tintClip.setArcWidth(48);
        tintClip.setArcHeight(48);
        tintClip.widthProperty().bind(shell.widthProperty());
        tintClip.heightProperty().bind(shell.heightProperty());
        tintClip.layoutXProperty().bind(shell.layoutXProperty());
        tintClip.layoutYProperty().bind(shell.layoutYProperty());
        bgTint.setClip(tintClip);
        // ==== 构建序列结束 ====

        adaptiveTextStyles.clear();   // 旧树的文字接管记录作废
        mainScene.setRoot(root);      // 同一 Scene 换根：CSS/诊断过滤器/滚轮加速/拖入安装全部保留
        installSearch(mainScene);     // 新根上重建搜索面板（快捷键过滤器不重复注册）

        loadConfig();                 // 配置回填新控件 + 背景图重新应用到新 bgLayer
        refreshInstalled();           // 版本列表回填并恢复选中
        showPage(pageByKey(key), currentPageName);
        i18nDiagLeft = 100;
        translateTree(rootPane);      // 全树按语言包翻译（未命中词条保持原文）
        Platform.runLater(this::scheduleGlassRefresh);
    }

    /** 当前页面 → 稳定标识（对象身份比较；重建后字段已指向新实例，故须在重建前调用） */
    private String currentPageKey() {
        Pane p = currentPage;
        if (p == null) return "home";
        if (p == settingsPage) return "settings";
        if (p == logsPage) return "logs";
        if (p == verSelPage) return "versel";
        if (p == verSetPage) return "verset";
        if (p == shotsPage) return "shots";
        if (p == skinPage) return "skin";
        if (p == frpPage) return "frp";
        if (p == frpHubPage) return "frphub";
        if (p == srvDetailPage) return "frphub";   // 服务器二级页是动态内容，重建后回联机总览
        if (p == terraPage) return "terra";
        if (p == voxPage) return "vox";
        if (p == downloadPage) return "dl";
        if (p == downloadHubPage) return "dlhub";
        if (p == modDlPage) return "moddl";
        if (p == detailPage) return "detail";
        if (p == versionsPage) return "versions";
        if (packModpack != null && p == packModpack.page) return "pack-modpack";
        if (packShader != null && p == packShader.page) return "pack-shader";
        if (packRes != null && p == packRes.page) return "pack-res";
        return "home";
    }

    /** 稳定标识 → 重建后的新页面对象 */
    private Pane pageByKey(String k) {
        if (k == null) return homePage;
        return switch (k) {
            case "settings" -> settingsPage;
            case "logs" -> logsPage;
            case "versel" -> verSelPage;
            case "verset" -> verSetPage;
            case "shots" -> shotsPage;
            case "skin" -> skinPage;
            case "frp" -> frpPage;
            case "frphub" -> frpHubPage;
            case "terra" -> terraPage;
            case "vox" -> voxPage;
            case "dl" -> downloadPage;
            case "dlhub" -> downloadHubPage;
            case "moddl" -> modDlPage;
            case "detail" -> detailPage;
            case "versions" -> versionsPage;
            case "pack-modpack" -> packModpack != null ? packModpack.page : homePage;
            case "pack-shader" -> packShader != null ? packShader.page : homePage;
            case "pack-res" -> packRes != null ? packRes.page : homePage;
            default -> homePage;
        };
    }

    /**
     * 全树文字翻译：界面构建完成后按语言包统一查表——Label/Button/CheckBox 等标签文本与输入框提示文字，
     * 命中词条即替换，未命中保持原文；只翻展示文本，绝不碰用户输入内容（用户名/路径/备注等 value）。
     */
    private void translateTree(Node n) {
        if (n instanceof Labeled l && l.getText() != null && !l.getText().isBlank()) {
            String tr = I18n.t(l.getText());
            if (!tr.equals(l.getText())) l.setText(tr);
            else if (i18nDiagLeft > 0 && !"zh".equals(I18n.lang())
                    && hasChinese(l.getText()) && !I18n.knownValue(l.getText())) {
                i18nDiagLeft--;
                Launcher.diag("i18n-miss: " + l.getText());
            }
        }
        if (n instanceof javafx.scene.control.TextField tf) {
            if (tf.getPromptText() != null && !tf.getPromptText().isBlank()) {
                String tr = I18n.t(tf.getPromptText());
                if (!tr.equals(tf.getPromptText())) tf.setPromptText(tr);
            }
        } else if (n instanceof javafx.scene.control.ComboBox<?> cb) {
            if (cb.getPromptText() != null && !cb.getPromptText().isBlank()) {
                String tr = I18n.t(cb.getPromptText());
                if (!tr.equals(cb.getPromptText())) cb.setPromptText(tr);
            }
            // 虚拟化视图的 placeholder 不在 children 递归路径里，单独翻译
            if (cb.getPlaceholder() instanceof Node ph) translateTree(ph);
        }
        if (n instanceof javafx.scene.control.ListView<?> lv && lv.getPlaceholder() instanceof Node ph) {
            translateTree(ph);
        }
        if (n instanceof javafx.scene.Parent p) {
            for (Node c : p.getChildrenUnmodifiable()) translateTree(c);
        }
    }

    /** 是否含 CJK 汉字（漏翻诊断过滤：路径/英文动态文本不记） */
    private static boolean hasChinese(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) return true;
        }
        return false;
    }

    /** 左侧导航高亮实时跟随右侧页面：二级页面归到所属分区 */
    private void syncRail(Pane page) {
        ToggleButton b;
        if (page == downloadHubPage || page == modDlPage || page == downloadPage
                || page == versionsPage || page == detailPage) b = railDl;
        else if (page == shotsPage) b = railShots;
        else if (page == skinPage) b = railSkin;
        else if (page == frpHubPage || page == frpPage
                || page == terraPage || page == voxPage || page == srvDetailPage) b = railFrp;
        else if (page == settingsPage) b = railSett;
        else if (page == logsPage) b = railLogs;
        else b = railHome;   // 首页、版本选择、版本设置等
        if (b != null && b.getToggleGroup() != null
                && b.getToggleGroup().getSelectedToggle() != b) {
            b.setSelected(true);
        }
    }

    /* ==================== 开屏动画 ==================== */

    /** 开屏层：logo + 名称 + 版本 + 提示，居中盖住初始化期间的空界面（与 shell 同 margin/圆角） */
    private StackPane buildSplash() {
        Image img = loadLogo("/logo-256.png");
        List<Node> kids = new ArrayList<>();
        if (img != null) {
            ImageView v = new ImageView(img);
            v.setFitWidth(96);
            v.setFitHeight(96);
            v.setPreserveRatio(true);
            v.getStyleClass().add("splash-logo");
            kids.add(v);
        }
        Label title = new Label("YHCL");
        title.getStyleClass().add("splash-title");
        Label ver = new Label("v" + Launcher.VERSION);
        ver.getStyleClass().add("splash-ver");
        Label hint = new Label("启动中…");
        hint.getStyleClass().add("splash-hint");
        kids.add(title);
        kids.add(ver);
        kids.add(hint);
        VBox box = new VBox(14, kids.toArray(new Node[0]));
        box.setAlignment(Pos.CENTER);
        StackPane splash = new StackPane(box);
        splash.getStyleClass().add("splash");
        StackPane.setAlignment(box, Pos.CENTER);
        StackPane.setMargin(splash, new Insets(10));   // 与 shell 同 margin，圆角外四角保持窗口透明
        return splash;
    }

    /** 开屏入场：logo 缩放淡入（轻回弹）+ 名称/版本/提示错峰上浮，播完回调 onDone（FX 线程） */
    private void playSplashIn(Runnable onDone) {
        // JavaFX 开屏层已就绪，关闭 JVM 原生开屏（MANIFEST Splash-Screen-Image，双击瞬间显示的那张）
        try {
            java.awt.SplashScreen nativeSplash = java.awt.SplashScreen.getSplashScreen();
            if (nativeSplash != null) nativeSplash.close();
        } catch (Throwable ignored) { }
        Node logo = splashLayer.lookup(".splash-logo");
        Node title = splashLayer.lookup(".splash-title");
        Node ver = splashLayer.lookup(".splash-ver");
        Node hint = splashLayer.lookup(".splash-hint");
        List<Animation> list = new ArrayList<>();
        if (logo != null) {
            logo.setOpacity(0);
            logo.setScaleX(0.92);
            logo.setScaleY(0.92);
            FadeTransition ft = new FadeTransition(Duration.millis(450), logo);
            ft.setToValue(1);
            ft.setInterpolator(EASE_OUT_BACK);
            ScaleTransition st = new ScaleTransition(Duration.millis(450), logo);
            st.setToX(1);
            st.setToY(1);
            st.setInterpolator(EASE_OUT_BACK);
            list.add(ft);
            list.add(st);
        }
        int i = 0;
        for (Node x : new Node[]{title, ver, hint}) {
            if (x == null) continue;
            int d = 150 + i * 90;
            x.setOpacity(0);
            x.setTranslateY(14);
            FadeTransition ft = new FadeTransition(Duration.millis(300), x);
            ft.setToValue(1);
            ft.setDelay(Duration.millis(d));
            ft.setInterpolator(EASE_OUT_MIDDLE);
            TranslateTransition tt = new TranslateTransition(Duration.millis(300), x);
            tt.setFromY(14);
            tt.setToY(0);
            tt.setDelay(Duration.millis(d));
            tt.setInterpolator(EASE_OUT_BACK);
            list.add(ft);
            list.add(tt);
            i++;
        }
        if (list.isEmpty()) { onDone.run(); return; }
        ParallelTransition pt = new ParallelTransition(list.toArray(new Animation[0]));
        pt.setOnFinished(e -> onDone.run());
        pt.play();
    }

    /** 开屏出场：整层柔和淡出 + 轻微上移，与主页入场动画交叉，完成后移出节点树并回调 */
    private void playSplashOut(Runnable onDone) {
        splashLayer.setMouseTransparent(true);   // 交接期放行点击
        FadeTransition ft = new FadeTransition(Duration.millis(350), splashLayer);
        ft.setToValue(0);
        ft.setInterpolator(EASE_OUT_MIDDLE);
        TranslateTransition tt = new TranslateTransition(Duration.millis(350), splashLayer);
        tt.setToY(-10);
        tt.setInterpolator(EASE_OUT_MIDDLE);
        ParallelTransition pt = new ParallelTransition(ft, tt);
        pt.setOnFinished(e -> onDone.run());
        pt.play();
    }

    /**
     * 页面入场动画：PCL2 风格逐元素错峰入场（对齐开源仓库 MyPageRight.vb TriggerEnterAnimation）。
     * 每个顶层元素：从上方 16px、透明开始 → 100ms 淡入（Weak）；350ms 回弹下滑归位（OutBack）；
     * 相邻元素间隔 25ms，形成从左到右/从上到下的层叠感。出场仍为瞬切。
     */
    private void animateIn(Node n) {
        if (pageAnim != null) {
            pageAnim.stop();
            resetNode(animNode);   // stop 不触发 onFinished，须手动复位防残影
            resetAnimKids();
        }
        n.setOpacity(1);
        n.setTranslateY(0);
        n.setCache(false);
        n.setCacheHint(CacheHint.DEFAULT);
        // 先按最终布局铺好玻璃：动画期间元素整体平移/淡入，不再重算玻璃（画布随卡片一起动）
        applyGlassStyle();
        List<Animation> list = new ArrayList<>();
        // 基础延迟 50ms：让旧页面先淡出，避免新旧内容在同一位置叠字（PCL2 先退后进）
        int delay = 50;
        if (n instanceof Pane page) {
            for (Node c : page.getChildren()) {
                if (!c.isVisible() || !c.isManaged() || c.getOpacity() <= 0.01) continue;
                // 逐元素缓存成纹理：位移/透明度只做合成，不逐帧重绘文字与圆角
                c.setCache(true);
                c.setCacheHint(CacheHint.SPEED);
                c.setOpacity(0);
                c.setTranslateY(-16);
                animKids.add(c);
                // 淡入与位移近乎同时收尾（260/320）：先亮后落的长脱节是"不丝滑"主因
                FadeTransition ft = new FadeTransition(Duration.millis(260), c);
                ft.setToValue(1);
                ft.setDelay(Duration.millis(delay));
                ft.setInterpolator(EASE_OUT_MIDDLE);
                TranslateTransition tt = new TranslateTransition(Duration.millis(320), c);
                tt.setFromY(-16);
                tt.setToY(0);
                tt.setDelay(Duration.millis(delay));
                tt.setInterpolator(EASE_OUT_BACK);
                list.add(ft);
                list.add(tt);
                delay = Math.min(delay + 25, 340);
            }
        }
        if (list.isEmpty()) {
            // 空页面兜底：整页淡入
            n.setOpacity(0);
            FadeTransition ft = new FadeTransition(Duration.millis(220), n);
            ft.setToValue(1);
            ft.setDelay(Duration.millis(50));
            ft.setInterpolator(EASE_OUT_MIDDLE);
            list.add(ft);
        }
        ParallelTransition pt = new ParallelTransition(list.toArray(new Animation[0]));
        pt.setOnFinished(e -> {
            resetAnimKids();
            resetNode(n);
            if (pageAnim == pt) { pageAnim = null; animNode = null; }
            applyGlassStyle();   // 动画归位后校正玻璃背景（缓存命中时零开销）
        });
        pageAnim = pt;
        animNode = n;
        pt.play();
    }

    /** 旧页面出场：130ms 柔和淡出 + 轻微上移，与新页入场前 50ms 形成交叉溶解重叠（PCL2 切页退出过渡） */
    private void fadeOutPage(Node old) {
        if (old == null || !old.isVisible()) return;
        old.setOpacity(1);
        old.setTranslateY(0);
        FadeTransition ft = new FadeTransition(Duration.millis(130), old);
        ft.setToValue(0);
        ft.setInterpolator(EASE_OUT_MIDDLE);
        TranslateTransition tt = new TranslateTransition(Duration.millis(130), old);
        tt.setToY(-8);
        tt.setInterpolator(EASE_OUT_MIDDLE);
        ParallelTransition pt = new ParallelTransition(ft, tt);
        pt.setOnFinished(e -> {
            old.getProperties().remove(EXIT_ANIM);
            if (old != currentPage) {   // 若期间又切回该页则保持显示
                old.setVisible(false);
                old.setManaged(false);
            }
            old.setOpacity(1);
            old.setTranslateY(0);
        });
        old.getProperties().put(EXIT_ANIM, pt);
        pt.play();
    }

    /** 复位入场动画的元素属性（opacity/translate/cache），防止残值影响布局与渲染 */
    private void resetAnimKids() {
        for (Node c : animKids) {
            c.setOpacity(1);
            c.setTranslateY(0);
            c.setCache(false);
            c.setCacheHint(CacheHint.DEFAULT);
        }
        animKids.clear();
    }

    /** 面包屑文字切换：淡出 → 换字 → 淡入（PCL2 标题栏同款节奏） */
    private void setCrumb(String name) {
        String text = I18n.t(name);   // 面包屑显示文本按当前语言翻译（运行时切页也走这里）
        if (crumb == null || text.equals(crumb.getText())) return;
        if (crumbAnim != null) crumbAnim.stop();
        FadeTransition out = new FadeTransition(Duration.millis(90), crumb);
        out.setToValue(0);
        out.setInterpolator(EASE_OUT_WEAK);
        out.setOnFinished(e -> {
            crumb.setText(text);
            FadeTransition in = new FadeTransition(Duration.millis(150), crumb);
            in.setToValue(1);
            in.setDelay(Duration.millis(20));
            in.setInterpolator(EASE_OUT_MIDDLE);
            crumbAnim = in;
            in.play();
        });
        crumbAnim = out;
        out.play();
    }

    /* ---- 全局按压缩放（PCL2 MyButton 同参数：按下 0.955/80ms ExtraStrong，松开 1/300ms Middle） ---- */

    private void installPressAnim(Node root) {
        root.addEventFilter(MouseEvent.MOUSE_PRESSED, e -> {
            if (!e.isPrimaryButtonDown()) return;
            releasePressedBtn();
            ButtonBase b = buttonOf(e.getTarget());
            if (b != null && !b.isDisabled() && isPressAnimated(b)) {
                pressedBtn = b;
                animatePress(b, true);
            }
        });
        root.addEventFilter(MouseEvent.MOUSE_RELEASED, e -> releasePressedBtn());
        // 指针移出被按住的按钮本身时提前复原（子节点移出不算）
        root.addEventFilter(MouseEvent.MOUSE_EXITED, e -> {
            if (pressedBtn != null && e.getTarget() == pressedBtn) releasePressedBtn();
        });
    }

    private static ButtonBase buttonOf(Object target) {
        Node n = target instanceof Node nd ? nd : null;
        while (n != null) {
            if (n instanceof ButtonBase b) return b;
            n = n.getParent();
        }
        return null;
    }

    private static boolean isPressAnimated(ButtonBase b) {
        if (b instanceof CheckBox || b instanceof RadioButton) return false;
        for (String cls : b.getStyleClass()) {
            if (PRESS_CLASSES.contains(cls)) return true;
        }
        return false;
    }

    private void releasePressedBtn() {
        Node b = pressedBtn;
        if (b == null) return;
        pressedBtn = null;
        animatePress(b, false);
    }

    private void animatePress(Node b, boolean down) {
        Object prev = b.getProperties().get(PRESS_ANIM);
        if (prev instanceof Animation a) a.stop();
        ScaleTransition st = new ScaleTransition(Duration.millis(down ? 100 : 300), b);
        st.setToX(down ? 0.955 : 1);
        st.setToY(down ? 0.955 : 1);
        st.setInterpolator(down ? EASE_OUT_STRONG : EASE_OUT_MIDDLE);
        if (!down) st.setDelay(Duration.millis(10));
        st.setOnFinished(e -> {
            if (b.getProperties().get(PRESS_ANIM) == st) b.getProperties().remove(PRESS_ANIM);
        });
        b.getProperties().put(PRESS_ANIM, st);
        st.play();
    }

    /** 复位节点动画属性，避免 opacity/translate 残值影响布局 */
    private void resetNode(Node n) {
        if (n != null) {
            n.setOpacity(1);
            n.setTranslateY(0);
            n.setCache(false);
            n.setCacheHint(CacheHint.DEFAULT);
        }
    }

    /* ==================== 下载监控（悬浮球 + 详情页） ==================== */

    /** 右下角悬浮球：进度环 + 下载图标，点击进入下载详情二级页 */
    private StackPane buildDownloadBall() {
        Arc track = new Arc(0, 0, 24, 24, 90, -360);
        track.setType(ArcType.OPEN);
        track.setFill(Color.TRANSPARENT);
        track.setStroke(Color.rgb(255, 255, 255, 0.4));
        track.setStrokeWidth(3.4);

        ballRing = new Arc(0, 0, 24, 24, 90, 0);
        ballRing.setType(ArcType.OPEN);
        ballRing.setFill(Color.TRANSPARENT);
        ballRing.setStroke(Color.WHITE);
        ballRing.setStrokeWidth(3.4);
        ballRing.setStrokeLineCap(StrokeLineCap.ROUND);

        ballIcon = new SVGPath();
        ballIcon.setContent(ICON_DOWNLOAD);
        ballIcon.setFill(null);
        ballIcon.setStroke(Color.WHITE);
        ballIcon.setStrokeWidth(1.9);
        ballIcon.setStrokeLineCap(StrokeLineCap.ROUND);
        ballIcon.setStrokeLineJoin(StrokeLineJoin.ROUND);
        // 图标坐标系是 24x24 网格，视觉中心约在 (12, 10.5)；平移后让它与圆环中心 (0,0) 重合，
        // 避免 StackPane 按各自 layoutBounds 居中时出现上下错位。
        ballIcon.setTranslateX(-12);
        ballIcon.setTranslateY(-10.5);

        // 用 Group 承载轨道/进度环/图标，三者共用原点，StackPane 只负责把 Group 居中。
        Group glyph = new Group(track, ballRing, ballIcon);
        StackPane ball = new StackPane(glyph);
        ball.getStyleClass().add("download-ball");
        ball.setMinSize(58, 58);
        ball.setPrefSize(58, 58);
        ball.setMaxSize(58, 58);
        ball.setCursor(Cursor.HAND);
        ball.setVisible(false);
        ball.setOnMouseClicked(e -> {
            if (ballForLaunch) {
                // 启动游戏的下载阶段：点一下即取消启动（中止下载，启动流程会以取消收尾）
                launchCancelled = true;
                if (mc.monitor.running()) mc.monitor.cancelAndDelete();
                log("已取消启动（点击悬浮球电源键）");
                syncDlTicker();
                return;
            }
            showPage(downloadPage, "下载详情");
            refreshDownload();
        });
        ballTip = new Tooltip("查看下载进度");
        Tooltip.install(ball, ballTip);
        return ball;
    }

    /** 悬浮球图标/提示随「启动中 / 普通下载」切换 */
    private void updateBallIcon() {
        if (ballIcon == null) return;
        if (ballForLaunch) {
            ballIcon.setContent(ICON_POWER);
            // 电源键的视觉中心在 (12, 12)，与圆环中心对齐
            ballIcon.setTranslateX(-12);
            ballIcon.setTranslateY(-12);
            if (ballTip != null) ballTip.setText("点击取消启动");
        } else {
            ballIcon.setContent(ICON_DOWNLOAD);
            ballIcon.setTranslateX(-12);
            ballIcon.setTranslateY(-10.5);
            if (ballTip != null) ballTip.setText("查看下载进度");
        }
    }

    /** 下载详情页：全过程可视化（总进度、速度、耗时、失败数、逐文件状态、实时输出） */
    private VBox buildDownloadPage() {
        Button back = new Button("← 返回首页");
        back.getStyleClass().add("ghost-btn");
        back.setOnAction(e -> showPage(homePage, "首页"));
        Label title = new Label("下载详情");
        title.getStyleClass().add("h2");
        dlPhase = new Label("尚未开始");
        dlPhase.getStyleClass().addAll("muted", "small");
        HBox head = new HBox(12, back, title, dlPhase);
        head.setAlignment(Pos.CENTER_LEFT);

        dlProg = new ProgressBar(0);
        dlProg.setMaxWidth(Double.MAX_VALUE);
        dlStats = new Label("-");
        dlStats.getStyleClass().addAll("muted", "small");
        dlSpeed = new Label("");
        dlSpeed.getStyleClass().addAll("muted", "small");
        dlFail = new Label("");
        dlFail.getStyleClass().addAll("small");
        dlFail.setStyle("-fx-text-fill: #ff8a7a;");
        HBox stats = new HBox(16, dlStats, dlSpeed, dlFail);
        stats.setAlignment(Pos.CENTER_LEFT);
        VBox summary = new VBox(8, dlProg, stats);
        summary.getStyleClass().add("card");

        dlNote = new Label("");
        dlNote.getStyleClass().addAll("muted", "small");
        dlStopBtn = new Button("暂停下载");
        dlStopBtn.getStyleClass().add("ghost-btn");
        dlStopBtn.setDisable(true);
        dlStopBtn.setOnAction(e -> {
            boolean paused = mc.monitor.togglePause();
            dlStopBtn.setText(paused ? "继续下载" : "暂停下载");
            refreshDownload();
        });
        dlCancelBtn = new Button("取消下载");
        dlCancelBtn.getStyleClass().add("ghost-btn");
        dlCancelBtn.setDisable(true);
        dlCancelBtn.setOnAction(e -> {
            mc.monitor.cancelAndDelete();
            dlStopBtn.setDisable(true);
            dlCancelBtn.setDisable(true);
            refreshDownload();
        });
        HBox noteRow = new HBox(12, dlNote, dlStopBtn, dlCancelBtn);
        noteRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(dlNote, Priority.ALWAYS);

        dlList = new ListView<>();
        dlList.setPlaceholder(new Label("还没有下载任务"));
        dlList.setCellFactory(lv -> new ListCell<>() {
            { getStyleClass().add("dl-cell"); }

            @Override
            protected void updateItem(Integer idx, boolean empty) {
                super.updateItem(idx, empty);
                if (empty || idx == null) {
                    setText(null);
                    setStyle("");
                    return;
                }
                DownloadMonitor m = mc.monitor;
                String mark;
                String color;
                switch (m.state(idx)) {
                    case DOWNLOADING -> { mark = "▼"; color = "#3ddc97"; }
                    case DONE -> { mark = "✓"; color = "#7c95a1"; }
                    case FAILED -> { mark = "✕"; color = "#ff8a7a"; }
                    default -> { mark = "·"; color = "#526671"; }
                }
                String note = m.itemNote(idx);
                setText(mark + "  " + m.name(idx) + (note.isBlank() ? "" : "   —— " + note));
                setStyle("-fx-text-fill: " + color + ";");
            }
        });
        VBox.setVgrow(dlList, Priority.ALWAYS);

        VBox card = new VBox(8, noteRow, dlList);
        card.getStyleClass().add("card");
        VBox.setVgrow(card, Priority.ALWAYS);

        VBox panel = new VBox(14, head, summary, card);
        panel.getStyleClass().add("panel");
        VBox.setVgrow(panel, Priority.ALWAYS);
        return panel;
    }

    /** 下载开始：弹出悬浮球 + 启动刷新定时器 */
    private void onDownloadStart(String title) {
        lastDownloadTitle = title;
        // 启动游戏的下载阶段用电源键图标（点击取消启动）；其他下载仍为下载图标
        ballForLaunch = title != null && title.startsWith("启动 ");
        updateBallIcon();
        mc.monitor.begin(title);
        dlListCount = -1;
        dlSig = -1;
        if (dlList != null) dlList.getItems().clear();
        dlStopBtn.setDisable(false);
        dlStopBtn.setText("暂停下载");
        dlCancelBtn.setDisable(false);
        showBall();
        refreshDownload();
        syncDlTicker();
    }

    /** 下载结束：悬浮球切到结果态并延迟淡出，详情页保留最后一次结果 */
    private void onDownloadEnd() {
        ballForLaunch = false;   // 结果态恢复成普通下载球（点击查看详情）
        dlStopBtn.setDisable(true);
        dlCancelBtn.setDisable(true);
        dlStopBtn.setText("暂停下载");
        if (mc.monitor.consumeDeleteRequest()) deleteCancelledFiles();
        refreshDownload();
        syncDlTicker();
        ballAutoHide.playFromStart();   // 6 秒后收球，避免长期挡住画面
        boolean autoClose = exitAfterDownload
                && mc.monitor.phase() == MinecraftService.Phase.DONE;
        exitAfterDownload = false;
        // 启动游戏也会走下载监控（补文件/下 Java），但那不是用户主动下载的任务，不弹「下载完成」
        if (trayIcon != null && !quietDownloadNotice) {
            try {
                String msg = lastDownloadTitle.isBlank() ? "下载任务已结束" : lastDownloadTitle;
                if (autoClose) msg += "；启动器即将自动关闭";
                trayIcon.displayMessage(autoClose ? "下载完成" : "下载结束", msg,
                        java.awt.TrayIcon.MessageType.INFO);
            } catch (Exception ignored) { }
        }
        quietDownloadNotice = false;
        if (autoClose) {
            PauseTransition close = new PauseTransition(Duration.millis(2500));
            close.setOnFinished(e -> shutdownLauncher());
            close.play();
        }
    }

    /** 取消下载后删除本次会话下载的文件（后台删除，避免卡界面） */
    private void deleteCancelledFiles() {
        List<java.nio.file.Path> files = mc.monitor.drainSessionFiles();
        if (files.isEmpty()) return;
        Thread t = new Thread(() -> {
            int n = 0;
            for (java.nio.file.Path p : files) {
                try {
                    if (java.nio.file.Files.deleteIfExists(p)) n++;
                } catch (Exception ignored) { }
            }
            final int deleted = n;
            Platform.runLater(() ->
                    mc.monitor.setNote("已删除本次下载的 " + deleted + " 个文件"));
        }, "yhcl-dl-cleanup");
        t.setDaemon(true);
        t.start();
    }

    private void showBall() {
        ballAutoHide.stop();
        if (downloadBall.isVisible() && downloadBall.getOpacity() >= 1) return;
        if (musicBall != null) {   // 下载球弹出时音乐球让位上移
            javafx.animation.TranslateTransition mt = new javafx.animation.TranslateTransition(Duration.millis(220), musicBall);
            mt.setToY(-70);
            mt.play();
        }
        downloadBall.setVisible(true);
        downloadBall.setOpacity(0);
        downloadBall.setScaleX(0.4);
        downloadBall.setScaleY(0.4);
        ScaleTransition st = new ScaleTransition(Duration.millis(220), downloadBall);
        st.setToX(1);
        st.setToY(1);
        st.play();
        FadeTransition ft = new FadeTransition(Duration.millis(220), downloadBall);
        ft.setToValue(1);
        ft.play();
    }

    private void hideBall() {
        if (!downloadBall.isVisible()) return;
        FadeTransition ft = new FadeTransition(Duration.millis(260), downloadBall);
        ft.setToValue(0);
        ft.setOnFinished(e -> {
            downloadBall.setVisible(false);
            if (musicBall != null) {   // 下载球消失后音乐球归位右下角
                javafx.animation.TranslateTransition mt = new javafx.animation.TranslateTransition(Duration.millis(220), musicBall);
                mt.setToY(0);
                mt.play();
            }
        });
        ft.play();
    }

    /** 只有正在下载或正停在详情页时才需要刷新 */
    private void syncDlTicker() {
        if (dlTicker == null) return;
        boolean need = mc.monitor.running()
                || currentPage == downloadPage;
        if (need) {
            if (dlTicker.getStatus() != Animation.Status.RUNNING) dlTicker.play();
        } else if (dlTicker.getStatus() == Animation.Status.RUNNING) {
            dlTicker.stop();
        }
    }

    /** 把监控器当前状态刷到悬浮球和详情页上（每 400ms 一次） */
    private void refreshDownload() {
        DownloadMonitor m = mc.monitor;
        int total = m.total();
        int done = m.doneCount();
        int fail = m.failCount();
        int finished = done + fail;
        double p = m.progress();

        dlProg.setProgress(p);
        ballRing.setLength(-360 * p);

        long elapsed = m.elapsedMs();
        // 当前速度：已下字节的实时增量做 EMA 平滑；暂停/新会话/进度回退时清零重来
        long live = m.liveBytes();
        long nowNs = System.nanoTime();
        if (!m.running() || live < dlLastLive || dlLastTickNs == 0) {
            dlLastLive = live;
            dlLastTickNs = nowNs;
            dlSmoothBps = 0;
        } else {
            double dt = (nowNs - dlLastTickNs) / 1e9;
            if (dt >= 0.2) {
                double inst = (live - dlLastLive) / dt;
                dlSmoothBps = dlSmoothBps <= 0 ? inst : dlSmoothBps * 0.6 + inst * 0.4;
                dlLastLive = live;
                dlLastTickNs = nowNs;
            }
        }
        double mbps = dlSmoothBps / 1048576.0;
        // 预计剩余 = （预计总大小 - 已下字节）/ 当前速度
        String eta = "";
        if (m.running() && dlSmoothBps > 0) {
            long remain = Math.max(0, m.estimatedTotalBytes() - live);
            eta = " · 预计剩余 " + fmtDur((long) (remain / dlSmoothBps * 1000));
        }
        dlStats.setText("进度 " + finished + " / " + total
                + "（" + Math.round(p * 100) + "%） · 并发 " + m.activeCount()
                + " · 已下载 " + fmtSize(live));
        dlSpeed.setText(String.format("速度 %.2f MB/s · 用时 %s%s", mbps, fmtDur(elapsed), eta));
        dlFail.setText(fail > 0 ? "失败 " + fail : "");
        dlPhase.setText(m.paused() ? "已暂停" : m.phaseText());
        dlNote.setText(m.note());

        switch (m.phase()) {
            case DONE -> setBallState(ICON_DONE, "download-ball-done");
            case FAILED, ABORTED -> setBallState(ICON_FAIL, "download-ball-fail");
            // 启动游戏的下载阶段显示电源键（点击取消启动），普通下载显示下载图标
            default -> setBallState(ballForLaunch ? ICON_POWER : ICON_DOWNLOAD, null);
        }

        if (dlListCount != total) {
            dlListCount = total;
            List<Integer> rows = new ArrayList<>(total);
            for (int i = 0; i < total; i++) rows.add(i);
            dlList.getItems().setAll(rows);
            dlSig = -1;
        } else if (!dlList.getItems().isEmpty()) {
            // 几千行时 refresh() 不便宜：只有状态真的变了才重画可见行
            long sig = ((long) finished << 32) ^ (m.activeCount() * 131L + total);
            if (sig != dlSig) {
                dlSig = sig;
                dlList.refresh();
            }
        }
    }

    /** 悬浮球当前状态样式（只在真变化时改样式，避免每 400ms 触发全场景 CSS 失效） */
    private String ballStateKey = "";

    private void setBallState(String icon, String extraClass) {
        String key = extraClass == null ? "" : extraClass;
        if (!key.equals(ballStateKey)) {
            ballStateKey = key;
            if (extraClass == null) downloadBall.getStyleClass().setAll("download-ball");
            else downloadBall.getStyleClass().setAll("download-ball", extraClass);
        }
        ballIcon.setContent(icon);
        // 电源键视觉中心在 (12,12)，其余图标在 (12,10.5)：分别对齐圆环中心
        ballIcon.setTranslateY(ICON_POWER.equals(icon) ? -12 : -10.5);
    }

    private static String fmtDur(long ms) {
        long s = Math.max(0, ms / 1000);
        if (s >= 3600) return (s / 3600) + " 小时 " + (s % 3600 / 60) + " 分";
        if (s >= 60) return (s / 60) + " 分 " + (s % 60) + " 秒";
        return s + " 秒";
    }

    /* ==================== 首页 ==================== */
    private VBox buildHome() {
        Label title = new Label(I18n.t("YHCL 启动器"));
        title.getStyleClass().add("h1");
        Label subtitle = new Label(I18n.t("简洁的 Minecraft: Java Edition 启动器"));
        subtitle.getStyleClass().add("muted");
        VBox head = new VBox(6, title, subtitle);

        /* ---- 账户卡片 ---- */
        Label accTitle = new Label(I18n.t("账户"));
        accTitle.getStyleClass().add("h2");
        accountLabel = new Label(I18n.t("未登录（离线模式）"));
        accountLabel.getStyleClass().add("muted");

        // 头像：正版登录后取该角色皮肤，未登录显示当前离线皮肤；取不到时用首字母占位
        homeAvatar = new ImageView();
        homeAvatar.setFitWidth(56);
        homeAvatar.setFitHeight(56);
        homeAvatar.setSmooth(false);            // 8×8 原始像素按 7 倍整数放大，和游戏内一样锐利
        Rectangle avatarClip = new Rectangle(56, 56);
        avatarClip.setArcWidth(18);
        avatarClip.setArcHeight(18);
        homeAvatar.setClip(avatarClip);
        homeAvatarLetter = new Label("?");
        homeAvatarLetter.setStyle("-fx-font-size: 22px; -fx-font-weight: 800; -fx-text-fill: white;");
        StackPane avatarBox = new StackPane(homeAvatarLetter, homeAvatar);
        avatarBox.setMinSize(56, 56);
        avatarBox.setPrefSize(56, 56);
        avatarBox.setMaxSize(56, 56);
        avatarBox.setStyle("-fx-background-radius: 18;"
                + " -fx-background-color: linear-gradient(from 0% 0% to 100% 100%, #2dd4bf, #0d9488);");
        // 注销按钮放账户名同一行、紧跟名字右侧
        msLogoutBtn = new Button(I18n.t("注销"));
        msLogoutBtn.getStyleClass().add("ghost-btn");
        msLogoutBtn.setVisible(false);
        msLogoutBtn.setManaged(false);
        msLogoutBtn.setOnAction(e -> onMicrosoftLogout());
        HBox accNameRow = new HBox(10, accountLabel, msLogoutBtn);
        accNameRow.setAlignment(Pos.CENTER_LEFT);
        HBox accHead = new HBox(12, avatarBox, new VBox(4, accTitle, accNameRow));
        accHead.setAlignment(Pos.CENTER_LEFT);

        msLoginBtn = new Button(I18n.t("Microsoft 正版登录"));
        msLoginBtn.getStyleClass().add("accent-btn");
        msLoginBtn.setOnAction(e -> onMicrosoftLogin());
        accLoginRow = new HBox(10, msLoginBtn);
        accLoginRow.setAlignment(Pos.CENTER_LEFT);

        offlineTipLb = new Label(I18n.t("离线玩家名"));
        offlineTipLb.getStyleClass().addAll("muted", "small");
        userField = new TextField("Steve");
        userField.getStyleClass().add("dark-box");
        userField.setPromptText("例如 Steve");
        userField.textProperty().addListener((o, a, b) -> saveConfig());

        accountSwitchBox = new ComboBox<>();
        accountSwitchBox.getStyleClass().add("dark-combo");
        accountSwitchBox.setMaxWidth(Double.MAX_VALUE);
        accountSwitchBox.setPromptText("选择账号");
        accountSwitchBox.setVisible(false);
        accountSwitchBox.setManaged(false);
        // 下拉项 = 已登录的全部账号（当前账号打勾）+ 末尾「添加账号」
        accountSwitchBox.setCellFactory(lv -> accountComboCell());
        accountSwitchBox.setButtonCell(accountComboCell());
        accountSwitchBox.setOnAction(e -> {
            AccountRec a = accountSwitchBox.getValue();
            if (a == null) return;
            if (a == ADD_ACCOUNT_ITEM) {
                accountSwitchBox.setValue(currentAccountRec());   // 先恢复显示当前账号
                onMicrosoftLogin();                              // 再走登录流程添加新账号
                return;
            }
            if (!sameAsCurrent(a)) switchAccount(a);
        });

        VBox accountCard = new VBox(8, accHead, accLoginRow, accountSwitchBox, offlineTipLb, userField);
        accountCard.getStyleClass().add("card");

        /* ---- 版本卡片 ---- */
        Label verTitle = new Label(I18n.t("游戏版本"));
        verTitle.getStyleClass().add("h2");
        installedVerBox = new ComboBox<>();
        installedVerBox.getStyleClass().add("dark-combo");
        installedVerBox.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(installedVerBox, Priority.ALWAYS);
        installedVerBox.setCellFactory(lv -> new ListCell<>() {
            @Override protected void updateItem(String id, boolean empty) {
                super.updateItem(id, empty);
                if (empty || id == null) { setText(null); setGraphic(null); return; }
                setText(verDisplay(id));
            }
        });
        installedVerBox.setButtonCell(new ListCell<>() {
            @Override protected void updateItem(String id, boolean empty) {
                super.updateItem(id, empty);
                if (empty || id == null) { setText(null); setGraphic(null); return; }
                setText(verDisplay(id));
            }
        });
        installedVerBox.getSelectionModel().selectedItemProperty()
                .addListener((ob, o, n) -> {
                    if (n != null && !n.equals(lastVersionId)) {
                        lastVersionId = n;   // 记住选择，下次启动自动选中
                        saveConfig();
                    }
                    updateSelLabel();
                });
        // 版本选择 / 版本设置：两个静态按钮，内容点进二级菜单后才出现
        verSelBtn = new Button(I18n.t("版本选择"));
        verSelBtn.getStyleClass().addAll("ghost-btn", "ring");
        verSelBtn.setPrefWidth(120);
        verSelBtn.setOnAction(e -> { showPage(verSelPage, "版本选择"); refreshVerSelPage(); });
        Button verSetBtn = new Button(I18n.t("版本设置"));
        verSetBtn.getStyleClass().addAll("ghost-btn", "ring");
        verSetBtn.setPrefWidth(120);
        verSetBtn.setOnAction(e -> { showPage(verSetPage, "版本设置"); refreshVerSettings(); });
        HBox verRow = new HBox(10, verSelBtn, verSetBtn);
        verRow.setAlignment(Pos.CENTER_LEFT);
        selLabel = new Label("");
        selLabel.getStyleClass().addAll("muted", "small");
        VBox versionCard = new VBox(8, verTitle, verRow, selLabel);
        versionCard.getStyleClass().add("card");

        /* ---- 启动区 ---- */
        launchBtn = new Button(I18n.t("启 动 游 戏"));
        launchBtn.getStyleClass().add("accent-btn");
        launchBtn.setMaxWidth(Double.MAX_VALUE);
        launchBtn.setPrefHeight(48);
        launchBtn.setStyle("-fx-font-size: 17px;");
        launchBtn.setOnAction(e -> onLaunch());
        launchProg = new ProgressBar(0);
        launchProg.setMaxWidth(Double.MAX_VALUE);
        statusLabel = new Label("就绪");
        statusLabel.getStyleClass().addAll("muted", "small");

        VBox panel = new VBox(12, head, accountCard, versionCard, launchBtn, launchProg, statusLabel);
        panel.getStyleClass().add("panel");

        ScrollPane scroll = new ScrollPane(panel);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setVbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);   // 首页彻底不显示滚动条（滚轮仍可滚动）
        // 主页固定一屏展示：拦截滚轮，内容不随滚轮滑动
        scroll.addEventFilter(javafx.scene.input.ScrollEvent.SCROLL, javafx.event.Event::consume);

        trackGlassScroll(scroll);

        VBox page = new VBox(scroll);
        VBox.setVgrow(scroll, Priority.ALWAYS);
                return page;
    }

    /** 滚动条自动隐藏：滚动时隐约浮现（半透明），停滚 600ms 后淡出（macOS 风格） */
    private void makeScrollbarAutoHide(ScrollPane sp) {
        sp.skinProperty().addListener((o, ov, nv) -> {
            if (nv != null) attachAllBars(sp);
        });
        if (sp.getSkin() != null) attachAllBars(sp);
    }

    private void attachAllBars(ScrollPane sp) {
        for (Node n : sp.lookupAll(".scroll-bar")) {
            if (n instanceof ScrollBar bar && bar.getOpacity() > 0.01) attachAutoHide(sp, bar);
        }
    }

    private void attachAutoHide(ScrollPane sp, ScrollBar bar) {
        bar.setOpacity(0);
        FadeTransition fadeIn = new FadeTransition(Duration.millis(1), bar);
        fadeIn.setToValue(1.0);
        FadeTransition fadeOut = new FadeTransition(Duration.millis(300), bar);
        fadeOut.setToValue(0);
        PauseTransition delay = new PauseTransition(Duration.millis(600));
        delay.setOnFinished(e -> fadeOut.playFromStart());
        Runnable onScroll = () -> {
            fadeOut.stop();
            delay.stop();
            fadeIn.playFromStart();
            delay.playFromStart();
        };
                sp.vvalueProperty().addListener((o, ov, nv) -> onScroll.run());
        sp.hvalueProperty().addListener((o, ov, nv) -> onScroll.run());
    }

    /** 滚动容器统一处理：自适应宽度、隐藏横向滚动条、滚动条自动隐藏、玻璃滚动联动 */
    private void wrapScroll(ScrollPane scroll) {
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        makeScrollbarAutoHide(scroll);
        trackGlassScroll(scroll);
    }

    /* ==================== 截图（游戏内截图管理） ==================== */

    /** 自动识别截图目录：当前版本（含隔离目录）优先，再加全局与其它版本的 screenshots 目录 */
    private List<Path> shotsDirs() {
        List<Path> dirs = new ArrayList<>();
        String id = currentVersionId();
        if (id != null && isolationFor(id)) {
            Path d = mc.gameDir.resolve("versions").resolve(id).resolve("screenshots");
            if (Files.isDirectory(d)) dirs.add(d);
        }
        Path global = mc.gameDir.resolve("screenshots");
        if (Files.isDirectory(global) && !dirs.contains(global)) dirs.add(global);
        File[] vs = mc.gameDir.resolve("versions").toFile().listFiles();
        if (vs != null) {
            for (File v : vs) {
                if (!v.isDirectory()) continue;
                Path d = v.toPath().resolve("screenshots");
                if (Files.isDirectory(d) && !dirs.contains(d)) dirs.add(d);
            }
        }
        return dirs;
    }

    /** 存档世界条目：dir=世界目录，name=目录名（即世界名），size=目录总大小（字节），mtime=最后修改时间，group=所属版本（全局存档为「全局」） */
    private record WorldInfo(Path dir, String name, long size, long mtime, String group) {}

    /** 存档目录集合：当前隔离版本 + 全局 + 各版本目录（与 shotsDirs 同口径，saves 目录） */
    private List<Path> savesDirs() {
        List<Path> dirs = new ArrayList<>();
        String id = currentVersionId();
        if (id != null && isolationFor(id)) {
            Path d = mc.gameDir.resolve("versions").resolve(id).resolve("saves");
            if (Files.isDirectory(d)) dirs.add(d);
        }
        Path global = mc.gameDir.resolve("saves");
        if (Files.isDirectory(global) && !dirs.contains(global)) dirs.add(global);
        File[] vs = mc.gameDir.resolve("versions").toFile().listFiles();
        if (vs != null) {
            for (File v : vs) {
                if (!v.isDirectory()) continue;
                Path d = v.toPath().resolve("saves");
                if (Files.isDirectory(d) && !dirs.contains(d)) dirs.add(d);
            }
        }
        return dirs;
    }

    /** 扫描全部 saves 目录：含 level.dat 的子目录视为世界，后台算大小后回主线程渲染 */
    private void refreshSaves() {
        if (savesBox == null) return;
        savesStatus.setText("正在扫描存档…");
        pool.execute(() -> {
            List<WorldInfo> worlds = new ArrayList<>();
            Path global = mc.gameDir.resolve("saves");
            for (Path root : savesDirs()) {
                // 归属：全局 saves 目录，或 versions/<版本 id>/saves 的版本 id
                String group = root.equals(global) ? "全局" :
                        (root.getParent() != null ? root.getParent().getFileName().toString() : root.toString());
                File[] fs = root.toFile().listFiles();
                if (fs == null) continue;
                for (File w : fs) {
                    if (!w.isDirectory() || !new File(w, "level.dat").isFile()) continue;
                    worlds.add(new WorldInfo(w.toPath(), w.getName(), dirSize(w.toPath()), w.lastModified(), group));
                }
            }
            // 按版本分组（全局在最前），组内最近玩过的在前
            worlds.sort(Comparator
                    .comparingInt((WorldInfo w) -> w.group().equals("全局") ? 0 : 1)
                    .thenComparing(WorldInfo::group, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing((a, b) -> Long.compare(b.mtime(), a.mtime())));
            Platform.runLater(() -> renderSaves(worlds));
        });
    }

    /** 递归计算目录总大小（字节） */
    private long dirSize(Path dir) {
        long[] sum = {0};
        try (var walk = Files.walk(dir)) {
            walk.filter(Files::isRegularFile).forEach(p -> {
                try { sum[0] += Files.size(p); } catch (Exception ignored) { }
            });
        } catch (Exception ignored) { }
        return sum[0];
    }

    /** 渲染存档行：世界名 + 大小 + 最后游玩时间 + 打开/备份/删除 */
    private void renderSaves(List<WorldInfo> worlds) {
        savesBox.getChildren().clear();
        if (worlds.isEmpty()) {
            Label ph = new Label("没有扫描到世界存档：进入游戏创建世界后，这里会自动显示（含各版本隔离目录）");
            ph.getStyleClass().addAll("muted", "small");
            ph.setWrapText(true);
            savesBox.getChildren().add(ph);
            savesStatus.setText("未找到存档");
            return;
        }
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm");
        // 按版本分组：组标题可点击折叠/展开（与 Mod 下载「查看版本详情」同一种下拉交互）
        Map<String, List<WorldInfo>> grouped = new LinkedHashMap<>();
        for (WorldInfo w : worlds) grouped.computeIfAbsent(w.group(), k -> new ArrayList<>()).add(w);

        boolean firstGroup = true;
        for (Map.Entry<String, List<WorldInfo>> en : grouped.entrySet()) {
            final String g = en.getKey();
            List<WorldInfo> list = en.getValue();
            Label arrow = new Label("▾");
            arrow.getStyleClass().addAll("muted", "small");
            Label gh = new Label(g.equals("全局") ? "全局存档（未隔离）" : g);
            gh.getStyleClass().addAll("bold", "accent-text");
            Label gc = new Label(list.size() + " 个世界");
            gc.getStyleClass().addAll("muted", "small");
            HBox head = new HBox(8, arrow, gh, gc);
            head.setAlignment(Pos.CENTER_LEFT);
            head.setCursor(Cursor.HAND);
            Path groupDir = g.equals("全局") ? mc.gameDir.resolve("saves")
                    : mc.gameDir.resolve("versions").resolve(g).resolve("saves");
            Tooltip.install(head, new Tooltip(groupDir.toString()));
            VBox body = new VBox(6);
            body.setPadding(new Insets(4, 0, 2, 22));
            for (WorldInfo w : list) {
                Label nm = new Label(w.name());
                nm.getStyleClass().add("bold");
                Label meta = new Label(fmt.format(new java.util.Date(w.mtime())) + "  ·  " + fmtSize(w.size()));
                meta.getStyleClass().addAll("muted", "small");
                Button open = new Button("打开");
                open.getStyleClass().add("ghost-btn");
                open.setOnAction(e -> pool.submit(() -> {
                    try {
                        Desktop.getDesktop().open(w.dir().toFile());
                    } catch (Exception ex) {
                        Platform.runLater(() -> showToast("打开失败：" + ex.getMessage(), true));
                    }
                }));
                Button bak = new Button("备份");
                bak.getStyleClass().add("ghost-btn");
                bak.setOnAction(e -> backupWorld(w));
                Button dup = new Button("复制");
                dup.getStyleClass().add("ghost-btn");
                dup.setOnAction(e -> copyWorld(w));
                Button ren = new Button("重命名");
                ren.getStyleClass().add("ghost-btn");
                ren.setOnAction(e -> renameWorld(w));
                Button exp = new Button("导出 zip");
                exp.getStyleClass().add("ghost-btn");
                exp.setOnAction(e -> exportWorld(w));
                Button del = new Button("删除");
                del.getStyleClass().add("ghost-btn");
                del.setOnAction(e -> deleteWorld(w));
                HBox row = new HBox(10, nm, meta, open, bak, dup, ren, exp, del);
                row.setAlignment(Pos.CENTER_LEFT);
                HBox.setHgrow(meta, Priority.ALWAYS);
                Tooltip.install(row, new Tooltip(w.dir().toString()));
                body.getChildren().add(row);
            }

            head.setOnMouseClicked(e -> {
                boolean show = !body.isVisible();
                body.setVisible(show);
                body.setManaged(show);
                arrow.setText(show ? "▾" : "▸");
                requestGlassLive();   // 卡片高度变化后重画玻璃
            });
            // 整组套一张玻璃卡片（与 Mod 下载卡片同款背景），标题点击收起/展开
            VBox groupCard = new VBox(0, head, body);
            groupCard.getStyleClass().add("card");
            groupCard.setPadding(new Insets(14, 18, 14, 18));
            if (!firstGroup) VBox.setMargin(groupCard, new Insets(8, 0, 0, 0));
            firstGroup = false;
            savesBox.getChildren().add(groupCard);
        }
        savesStatus.setText("共 " + worlds.size() + " 个世界  ·  " + grouped.size()
                + " 个版本目录  ·  点击版本标题可收起/展开 ·  备份保存在各世界同级的 yhcl-backups 文件夹");
        requestGlassLive();   // 新卡片等布局完成后再补画玻璃（直接同步画会因尺寸未定而漏掉）
    }

    /** 把世界目录打包成 zip 到同级 yhcl-backups/（文件名带时间戳，后台执行） */
    private void backupWorld(WorldInfo w) {
        savesStatus.setText("正在备份「" + w.name() + "」…");
        pool.submit(() -> {
            try {
                Path backupDir = w.dir().getParent().resolve("yhcl-backups");
                Files.createDirectories(backupDir);
                String zipName = w.name() + "-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss").format(new java.util.Date()) + ".zip";
                Path zip = backupDir.resolve(zipName);
                try (var zos = new java.util.zip.ZipOutputStream(Files.newOutputStream(zip))) {
                    try (var walk = Files.walk(w.dir())) {
                        for (Path p : (Iterable<Path>) walk.filter(Files::isRegularFile)::iterator) {
                            String entry = w.dir().relativize(p).toString().replace('\\', '/');
                            zos.putNextEntry(new java.util.zip.ZipEntry(entry));
                            Files.copy(p, zos);
                            zos.closeEntry();
                        }
                    }
                }
                Platform.runLater(() -> {
                    showToast("已备份：" + zipName, false);
                    refreshSaves();
                });
            } catch (Exception ex) {
                Platform.runLater(() -> showToast("备份失败：" + ex.getMessage(), true));
            }
        });
    }

    /** 删除世界：确认弹窗 → 递归删除目录 → 刷新列表（只删该世界目录，不动备份） */
    private void deleteWorld(WorldInfo w) {
        if (!confirmWarning("即将永久删除世界「" + w.name() + "」：\n" + w.dir()
                + "\n\n此操作不可恢复（如有备份 zip 不受影响），是否确定？")) return;
        pool.submit(() -> {
            try (var walk = Files.walk(w.dir())) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                    try { Files.delete(p); } catch (Exception ignored) { }
                });
                Platform.runLater(() -> {
                    showToast("已删除世界：" + w.name(), false);
                    refreshSaves();
                });
            } catch (Exception ex) {
                Platform.runLater(() -> showToast("删除失败：" + ex.getMessage(), true));
            }
        });
    }

    /** 复制世界：在同级目录生成「原名 - 副本」（重名自动加序号，不覆盖已有存档） */
    private void copyWorld(WorldInfo w) {
        Path parent = w.dir().getParent();
        if (parent == null) return;
        savesStatus.setText("正在复制「" + w.name() + "」…");
        pool.submit(() -> {
            try {
                Path dest = uniqueDir(parent, w.name() + " - 副本");
                copyDirTree(w.dir(), dest);
                Platform.runLater(() -> {
                    showToast("已复制为：" + dest.getFileName(), false);
                    refreshSaves();
                });
            } catch (Exception ex) {
                Platform.runLater(() -> showToast("复制失败：" + ex.getMessage(), true));
            }
        });
    }

    /** 重命名世界：世界在列表里显示的是目录名，改名即改目录名 */
    private void renameWorld(WorldInfo w) {
        TextInputDialog dlg = new TextInputDialog(w.name());
        dlg.setTitle("重命名世界");
        dlg.setHeaderText(null);
        dlg.setContentText("新的世界名（目录名）：");
        dlg.showAndWait().ifPresent(name -> {
            String n = name == null ? "" : name.trim();
            if (n.isEmpty() || n.equals(w.name())) return;
            if (n.matches(".*[\\\\/:*?\"<>|].*")) {
                showToast("名称不能包含 \\ / : * ? \" < > |", true);
                return;
            }
            Path dest = w.dir().resolveSibling(n);
            if (Files.exists(dest)) {
                showToast("已存在同名世界：" + n, true);
                return;
            }
            pool.submit(() -> {
                try {
                    Files.move(w.dir(), dest);
                    Platform.runLater(() -> {
                        showToast("已重命名为：" + n, false);
                        refreshSaves();
                    });
                } catch (Exception ex) {
                    Platform.runLater(() -> showToast("重命名失败：" + ex.getMessage(), true));
                }
            });
        });
    }

    /** 导出世界为 zip：zip 内以世界目录名为根，可直接用「从 zip 导入」还原 */
    private void exportWorld(WorldInfo w) {
        FileChooser fc = new FileChooser();
        fc.setTitle("导出世界为 zip");
        fc.setInitialFileName(w.name() + ".zip");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("压缩包 (*.zip)", "*.zip"));
        File f = fc.showSaveDialog(pageHolder.getScene() == null ? mainStage : pageHolder.getScene().getWindow());
        if (f == null) return;
        Path zip = f.toPath();
        savesStatus.setText("正在导出「" + w.name() + "」…");
        pool.submit(() -> {
            try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
                try (var walk = Files.walk(w.dir())) {
                    for (Path p : (Iterable<Path>) walk.filter(Files::isRegularFile)::iterator) {
                        String entry = w.name() + "/" + w.dir().relativize(p).toString().replace('\\', '/');
                        zos.putNextEntry(new ZipEntry(entry));
                        Files.copy(p, zos);
                        zos.closeEntry();
                    }
                }
                Platform.runLater(() -> showToast("已导出：" + zip.getFileName(), false));
            } catch (Exception ex) {
                Platform.runLater(() -> showToast("导出失败：" + ex.getMessage(), true));
            }
        });
    }

    /** 从 zip 导入世界：解压到当前版本实际生效的 saves 目录（隔离版本进 versions/<id>/saves） */
    private void importWorldZip() {
        FileChooser fc = new FileChooser();
        fc.setTitle("选择世界压缩包（.zip）");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("压缩包 (*.zip)", "*.zip"));
        File f = fc.showOpenDialog(pageHolder.getScene() == null ? mainStage : pageHolder.getScene().getWindow());
        if (f == null) return;
        Path root = savesRootFor(currentVersionId());
        savesStatus.setText("正在导入 " + f.getName() + "…");
        pool.submit(() -> {
            Path tmp = null;
            try {
                Files.createDirectories(root);
                tmp = Files.createTempDirectory("yhcl-save-import");
                unzipTo(f.toPath(), tmp);
                // 世界目录判定：解压后带 level.dat 的那一层（zip 自带外层目录时用它，否则沿用 zip 文件名）
                Path world = tmp;
                File[] top = tmp.toFile().listFiles();
                if (top != null && top.length == 1 && top[0].isDirectory() && new File(top[0], "level.dat").isFile())
                    world = top[0].toPath();
                else if (!new File(tmp.toFile(), "level.dat").isFile())
                    throw new IOException("压缩包里没有找到 level.dat，看起来不是世界存档");
                String fallback = f.getName().replaceAll("(?i)\\.zip$", "");
                String baseName = world.equals(tmp) ? fallback : world.getFileName().toString();
                if (baseName.isBlank()) baseName = "导入的世界";
                Path dest = uniqueDir(root, baseName);
                copyDirTree(world, dest);
                Platform.runLater(() -> {
                    showToast("已导入世界：" + dest.getFileName(), false);
                    refreshSaves();
                });
            } catch (Exception ex) {
                Platform.runLater(() -> showToast("导入失败：" + ex.getMessage(), true));
            } finally {
                if (tmp != null) deleteQuietly(tmp);
            }
        });
    }

    /** 当前版本实际生效的 saves 目录（隔离版本用 versions/<id>/saves） */
    private Path savesRootFor(String id) {
        return id != null && isolationFor(id)
                ? mc.gameDir.resolve("versions").resolve(id).resolve("saves")
                : mc.gameDir.resolve("saves");
    }

    /** 在 parent 下取一个不冲突的目录名：base、base (2)、base (3)… */
    private static Path uniqueDir(Path parent, String base) {
        Path p = parent.resolve(base);
        int i = 2;
        while (Files.exists(p)) p = parent.resolve(base + " (" + i++ + ")");
        return p;
    }

    /** 递归复制目录（文件覆盖写，保留内容） */
    private static void copyDirTree(Path src, Path dst) throws IOException {
        Files.createDirectories(dst);
        try (var walk = Files.walk(src)) {
            for (Path p : (Iterable<Path>) walk::iterator) {
                Path target = dst.resolve(src.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    if (target.getParent() != null) Files.createDirectories(target.getParent());
                    Files.copy(p, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    /** 解压 zip 到目标目录（忽略越界条目，防 Zip Slip） */
    private static void unzipTo(Path zip, Path dest) throws IOException {
        try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(zip), StandardCharsets.UTF_8)) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                Path target = dest.resolve(e.getName()).normalize();
                if (!target.startsWith(dest)) continue;
                if (e.isDirectory()) {
                    Files.createDirectories(target);
                } else {
                    if (target.getParent() != null) Files.createDirectories(target.getParent());
                    Files.copy(zis, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    /** 静默递归删除临时目录 */
    private static void deleteQuietly(Path dir) {
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.delete(p); } catch (Exception ignored) { }
            });
        } catch (Exception ignored) { }
    }

    /** 点开截图自动识别截图文件夹并加载全部截图（新→旧排列） */
    private void refreshShots() {
        shotsStatus.setText("正在识别截图目录并加载截图…");
        pool.execute(() -> {
            List<Path> dirs = shotsDirs();
            List<Path> files = new ArrayList<>();
            for (Path d : dirs) {
                File[] fs = d.toFile().listFiles();
                if (fs == null) continue;
                for (File f : fs) {
                    String n = f.getName().toLowerCase(Locale.ROOT);
                    if (f.isFile() && (n.endsWith(".png") || n.endsWith(".jpg")
                            || n.endsWith(".jpeg") || n.endsWith(".webp") || n.endsWith(".bmp")))
                        files.add(f.toPath());
                }
            }
            files.sort((a, b) -> Long.compare(b.toFile().lastModified(), a.toFile().lastModified()));
            Platform.runLater(() -> renderShots(dirs, files));
        });
    }

    /** 渲染缩略图网格 */
    private void renderShots(List<Path> dirs, List<Path> files) {
        shotsList.clear();
        shotsList.addAll(files);
        shotsGrid.getChildren().clear();
        for (Path p : files) shotsGrid.getChildren().add(shotCell(p));
        if (files.isEmpty()) {
            Label empty = new Label(dirs.isEmpty()
                    ? "还没有识别到截图文件夹。启动一次游戏生成 screenshots 目录后，这里会自动显示游戏截图"
                    : "截图文件夹里还没有截图。进入游戏按 F2 截图后点「刷新」查看");
            empty.getStyleClass().addAll("muted", "small");
            empty.setWrapText(true);
            empty.setMaxWidth(560);
            StackPane box = new StackPane(empty);
            box.setPadding(new Insets(30, 10, 30, 10));
            shotsGrid.getChildren().add(box);
        }
        String where = dirs.isEmpty() ? "未找到截图目录（当前版本隔离目录 / 全局 / 各版本）"
                : dirs.size() == 1 ? "截图目录：" + dirs.get(0)
                : "截图目录：" + dirs.get(0) + " 等 " + dirs.size() + " 个";
        shotsStatus.setText(where + "  ·  共 " + files.size() + " 张截图  ·  点击缩略图查看大图");
        // 全局搜索索引：每张截图卡片按文件名可搜，回车直接打开大图
        List<SearchHit> shotHits = new ArrayList<>();
        for (Path p : files) {
            shotHits.add(new SearchHit(p.getFileName().toString(), "截图", () -> {
                showPage(shotsPage, "截图");
                Platform.runLater(() -> openShotViewer(p));
            }));
        }
        cardHitsByKind.put("shots", shotHits);
    }

    /** 单张截图缩略图卡片 */
    private Node shotCell(Path p) {
        ImageView iv = new ImageView(new Image(p.toUri().toString(), 240, 135, true, true, true));
        iv.setFitWidth(240);
        iv.setFitHeight(135);
        iv.setPreserveRatio(true);
        iv.setSmooth(true);
        Rectangle clip = new Rectangle(240, 135);
        clip.setArcWidth(16);
        clip.setArcHeight(16);
        iv.setClip(clip);
        StackPane wrap = new StackPane(iv);
        wrap.setMinSize(240, 135);
        wrap.setMaxSize(240, 135);
        wrap.setStyle("-fx-background-color: rgba(255,255,255,0.06); -fx-background-radius: 8;");

        Label name = new Label(p.getFileName().toString());
        name.getStyleClass().addAll("muted", "small");
        name.setMaxWidth(240);
        Label meta = new Label(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").format(p.toFile().lastModified())
                + "  ·  " + fmtSize(p.toFile().length()));
        meta.getStyleClass().addAll("muted-2", "small");

        VBox cell = new VBox(6, wrap, name, meta);
        cell.setPadding(new Insets(8));
        cell.getStyleClass().add("mod-cell-card");
        cell.setCursor(Cursor.HAND);
        cell.setOnMouseClicked(e -> openShotViewer(p));
        return cell;
    }

    /** 大图查看器（root 上的全屏遮罩层） */
    private StackPane shotViewer;
    private ImageView shotViewerImg;
    private Label shotViewerName;
    private Path shotViewerPath;

    private void openShotViewer(Path p) {
        if (shotViewer == null) buildShotViewer();
        showShotAt(shotsList.indexOf(p));
    }

    private void buildShotViewer() {
        shotViewerImg = new ImageView();
        shotViewerImg.setPreserveRatio(true);
        shotViewerImg.setSmooth(true);
        shotViewerImg.fitWidthProperty().bind(rootPane.widthProperty().multiply(0.78));
        shotViewerImg.fitHeightProperty().bind(rootPane.heightProperty().multiply(0.70));

        shotViewerName = new Label();
        shotViewerName.getStyleClass().addAll("muted", "small");

        Button prev = new Button("‹ 上一张");
        prev.getStyleClass().add("ghost-btn");
        prev.setOnAction(e -> showShotAt(shotsList.indexOf(shotViewerPath) - 1));
        Button next = new Button("下一张 ›");
        next.getStyleClass().add("ghost-btn");
        next.setOnAction(e -> showShotAt(shotsList.indexOf(shotViewerPath) + 1));
        Button openDir = new Button("打开所在文件夹");
        openDir.getStyleClass().add("ghost-btn");
        openDir.setOnAction(e -> {
            Path dir = shotViewerPath == null ? null : shotViewerPath.getParent();
            if (dir == null) return;
            pool.submit(() -> {
                try {
                    Desktop.getDesktop().open(dir.toFile());
                } catch (Exception ex) {
                    Platform.runLater(() -> showToast("打开目录失败：" + ex.getMessage(), true));
                }
            });
        });
        Button del = new Button("删除");
        del.getStyleClass().add("ghost-btn");
        del.setOnAction(e -> deleteShot(shotViewerPath));
        Button asBg = new Button("设为背景");
        asBg.getStyleClass().add("ghost-btn");
        asBg.setOnAction(e -> setShotAsBg(shotViewerPath));
        Button close = new Button("关闭");
        close.getStyleClass().add("ghost-btn");
        close.setOnAction(e -> closeShotViewer());

        HBox bar = new HBox(10, shotViewerName, new Region(), prev, next, openDir, asBg, del, close);
        HBox.setHgrow(bar.getChildren().get(1), Priority.ALWAYS);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(10, 16, 10, 16));
        bar.setStyle("-fx-background-color: rgba(20,28,32,0.85); -fx-background-radius: 12;");

        VBox content = new VBox(10, shotViewerImg, bar);
        content.setAlignment(Pos.CENTER);

        Region backdrop = new Region();
        backdrop.setStyle("-fx-background-color: rgba(0,0,0,0.78);");
        backdrop.setOnMouseClicked(e -> closeShotViewer());

        shotViewer = new StackPane(backdrop, content);
        shotViewer.setVisible(false);
        shotViewer.setManaged(false);
        StackPane.setMargin(content, new Insets(20));
        rootPane.getChildren().add(shotViewer);
    }

    /** 显示 shotsList 第 idx 张大图（越界自动关闭） */
    private void showShotAt(int idx) {
        if (idx < 0 || idx >= shotsList.size()) {
            closeShotViewer();
            return;
        }
        Path p = shotsList.get(idx);
        shotViewerPath = p;
        shotViewerImg.setImage(new Image(p.toUri().toString(), true));
        shotViewerName.setText(p.getFileName() + "  ·  " + fmtSize(p.toFile().length()));
        shotViewer.setVisible(true);
        shotViewer.setManaged(true);
        shotViewer.toFront();
    }

    private void closeShotViewer() {
        if (shotViewer == null) return;
        shotViewer.setVisible(false);
        shotViewer.setManaged(false);
        shotViewerImg.setImage(null);
        shotViewerPath = null;
    }

    /** 删除截图：确认后删文件并刷新网格 */
    private void deleteShot(Path p) {
        if (p == null) return;
        Alert c = new Alert(Alert.AlertType.CONFIRMATION);
        c.setTitle("删除截图");
        c.setHeaderText(null);
        c.setContentText("确定删除截图 " + p.getFileName() + " 吗？删除后无法恢复。");
        c.showAndWait().filter(r -> r == ButtonType.OK).ifPresent(r -> {
            try {
                Files.deleteIfExists(p);
                showToast("已删除：" + p.getFileName(), false);
                log("截图已删除：" + p);
            } catch (Exception ex) {
                showToast("删除失败：" + ex.getMessage(), true);
            }
            closeShotViewer();
            refreshShots();
        });
    }

    /** 把截图复制到 YHCL/bg/ 并设为启动器背景（与设置页「选择背景图」同一套逻辑） */
    private void setShotAsBg(Path p) {
        if (p == null) return;
        try {
            Image probe = new Image(p.toUri().toString(), false);
            if (probe.isError()) throw new IOException("无法读取该图片");
            String name = p.getFileName().toString();
            String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "png";
            Path dir = Launcher.appDir().resolve("bg");
            Files.createDirectories(dir);
            Path dest = dir.resolve("custom-bg." + ext);
            Files.copy(p, dest, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            customBgFile = dest.toString();
            applyCustomBg();
            refreshBgPreview();
            saveConfig();
            backupBgFile(dest);
            showToast("已设为启动器背景：" + name, false);
            log("截图已设为背景：" + p);
        } catch (Exception ex) {
            showToast("设置背景失败：" + ex.getMessage(), true);
        }
    }

    /* ==================== Mod 管理（嵌入版本设置页） ==================== */

    private static String fmtSize(long bytes) {
        if (bytes >= 1 << 20) return String.format("%.1f MB", bytes / 1048576.0);
        if (bytes >= 1 << 10) return (bytes / 1024) + " KB";
        return bytes + " B";
    }

    /** 当前选中版本实际生效的 mods 目录 */
    private Path effectiveModsDir() {
        return modsDirFor(currentVersionId());
    }

    /** 指定版本实际生效的 mods 目录：开了版本隔离用 versions/<id>/mods，否则全局 mods */
    private Path modsDirFor(String id) {
        if (isolationFor(id))
            return mc.gameDir.resolve("versions").resolve(id).resolve("mods");
        return mc.gameDir.resolve("mods");
    }

    /** 该版本是否开启版本隔离：版本设置三态（on/off/global），global 跟随设置页「启动选项」的全局开关 */
    private boolean isolationFor(String id) {
        String v = id == null ? "global" : verSetting(id).isolation;
        if ("on".equals(v)) return true;
        if ("off".equals(v)) return false;
        return globalIsolation;
    }

    private void refreshMods() {
        Path dir = effectiveModsDir();
        List<MinecraftService.ModEntry> mods = mc.listMods(dir);
        modList.getItems().setAll(mods);
        long enabled = mods.stream().filter(MinecraftService.ModEntry::enabled).count();
        modDirLabel.setText("目录：" + dir
                + "  ·  共 " + mods.size() + " 个（启用 " + enabled + "）  ·  支持把 .jar 或 .mrpack/.zip 整合包拖进窗口直接安装");
    }

    /* ==================== 资源包管理（resourcepacks + options.txt 顺序） ==================== */

    /** 资源包条目：id = options.txt 里的标识（file/<名字>），enabled = 是否已启用 */
    private record ResPackInfo(String id, String name, boolean enabled) {}

    /** 该版本实际生效的游戏工作目录（与启动时 game_directory 一致：隔离版本用 versions/<id>） */
    private Path workDirFor(String id) {
        return id != null && isolationFor(id)
                ? mc.gameDir.resolve("versions").resolve(id)
                : mc.gameDir;
    }

    /** 该版本实际生效的 resourcepacks 目录 */
    private Path resPackDirFor(String id) {
        return workDirFor(id).resolve("resourcepacks");
    }

    /** 该版本实际生效的 options.txt（启用列表与顺序都存在这里） */
    private Path optionsFileFor(String id) {
        return workDirFor(id).resolve("options.txt");
    }

    /** 重新扫描资源包：已启用的按 options.txt 顺序排在前，未启用的按名称排在后 */
    private void refreshResourcePacks() {
        if (resPackList == null) return;
        String vid = currentVersionId();
        Path dir = resPackDirFor(vid);
        resPackDirLabel.setText("目录：" + dir + "  ·  列表顺序即游戏内材质包的加载优先级（越靠上越优先）");
        // 目录里的资源包：.zip 文件，或带 pack.mcmeta 的文件夹
        List<String> names = new ArrayList<>();
        File[] fs = dir.toFile().listFiles();
        if (fs != null) {
            for (File f : fs) {
                String n = f.getName();
                if (f.isFile() && n.toLowerCase(Locale.ROOT).endsWith(".zip")) names.add(n);
                else if (f.isDirectory() && new File(f, "pack.mcmeta").isFile()) names.add(n);
            }
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        List<String> enabledIds = readResPackIds(optionsFileFor(vid));
        List<ResPackInfo> items = new ArrayList<>();
        for (String id : enabledIds) {
            if (!id.startsWith("file/")) continue;         // vanilla / programmer_art 等内置项不在此管理
            String name = id.substring(5);
            if (names.contains(name)) items.add(new ResPackInfo(id, name, true));
        }
        for (String name : names) {
            final String n = name;
            if (items.stream().noneMatch(p -> p.name().equals(n)))
                items.add(new ResPackInfo("file/" + name, name, false));
        }
        resPackList.getItems().setAll(items);
        long on = items.stream().filter(ResPackInfo::enabled).count();
        resPackStatus.setText("共 " + items.size() + " 个资源包（启用 " + on + " 个）");
    }

    /** 读出 options.txt 里的 resourcePacks 列表（保持原顺序，含内置项） */
    private List<String> readResPackIds(Path opt) {
        List<String> ids = new ArrayList<>();
        if (opt == null || !Files.exists(opt)) return ids;
        try {
            for (String line : Files.readAllLines(opt, StandardCharsets.UTF_8)) {
                if (!line.startsWith("resourcePacks:")) continue;
                String body = line.substring("resourcePacks:".length()).trim();
                int l = body.indexOf('['), r = body.lastIndexOf(']');
                if (l < 0 || r <= l) break;
                for (String part : body.substring(l + 1, r).split(",")) {
                    String s = part.trim();
                    if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length() - 1);
                    if (!s.isBlank()) ids.add(s);
                }
                break;
            }
        } catch (Exception ex) {
            log("读取 resourcePacks 失败：" + ex.getMessage());
        }
        return ids;
    }

    /** 写回 resourcePacks：保留 vanilla 等内置项在原位置，file/ 项按传入顺序排列 */
    private void writeResPackIds(Path opt, List<String> fileIds) {
        try {
            List<String> lines = Files.exists(opt)
                    ? new ArrayList<>(Files.readAllLines(opt, StandardCharsets.UTF_8))
                    : new ArrayList<>();
            List<String> keep = new ArrayList<>();
            int idx = -1;
            for (int i = 0; i < lines.size(); i++) {
                if (!lines.get(i).startsWith("resourcePacks:")) continue;
                idx = i;
                for (String id : readResPackIds(opt)) if (!id.startsWith("file/")) keep.add(id);
                break;
            }
            StringBuilder sb = new StringBuilder("resourcePacks:[");
            List<String> out = new ArrayList<>(keep);
            out.addAll(fileIds);
            for (int i = 0; i < out.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append('"').append(out.get(i)).append('"');
            }
            sb.append(']');
            if (idx >= 0) lines.set(idx, sb.toString());
            else lines.add(sb.toString());
            if (opt.getParent() != null) Files.createDirectories(opt.getParent());
            Files.write(opt, lines, StandardCharsets.UTF_8);
            log("已更新资源包顺序：" + fileIds);
        } catch (Exception ex) {
            showToast("写入 options.txt 失败：" + ex.getMessage(), true);
        }
    }

    /** 启用 / 禁用某个资源包（启用的追加到列表末尾 = 最低优先级） */
    private void setResPackEnabled(ResPackInfo p, boolean on) {
        if (p == null) return;
        Path opt = optionsFileFor(currentVersionId());
        List<String> cur = new ArrayList<>();
        for (String id : readResPackIds(opt)) if (id.startsWith("file/")) cur.add(id);
        if (on) {
            if (!cur.contains(p.id())) cur.add(p.id());
        } else {
            cur.remove(p.id());
        }
        writeResPackIds(opt, cur);
        refreshResourcePacks();
    }

    /** 调整资源包顺序：delta = -1 上移 / +1 下移（只对已启用的生效） */
    private void moveResPack(int delta) {
        if (resPackList == null) return;
        ResPackInfo p = resPackList.getSelectionModel().getSelectedItem();
        if (p == null) {
            showToast("请先在列表里选中一个资源包", true);
            return;
        }
        if (!p.enabled()) {
            showToast("未启用的资源包不参与排序，请先勾选启用", true);
            return;
        }
        Path opt = optionsFileFor(currentVersionId());
        List<String> cur = new ArrayList<>();
        for (String id : readResPackIds(opt)) if (id.startsWith("file/")) cur.add(id);
        int i = cur.indexOf(p.id());
        int j = i + delta;
        if (i < 0 || j < 0 || j >= cur.size()) return;
        Collections.swap(cur, i, j);
        writeResPackIds(opt, cur);
        refreshResourcePacks();
        // 刷新后找回原条目并保持选中，方便连续点击上移/下移
        for (ResPackInfo item : resPackList.getItems()) {
            if (item.id().equals(p.id())) {
                resPackList.getSelectionModel().select(item);
                resPackList.scrollTo(item);
                break;
            }
        }
    }

    private void onAddMod() {
        FileChooser fc = new FileChooser();
        fc.setTitle("选择 Mod 文件（.jar，可多选）");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Mod 文件", "*.jar"));
        List<File> files = fc.showOpenMultipleDialog(pageHolder.getScene().getWindow());
        if (files == null || files.isEmpty()) return;
        int ok = 0;
        StringBuilder errs = new StringBuilder();
        for (File f : files) {
            try {
                mc.addMod(f.toPath(), effectiveModsDir());
                ok++;
                log("已添加 mod：" + f.getName());
            } catch (Exception ex) {
                errs.append(f.getName()).append("（").append(ex.getMessage()).append("）");
            }
        }
        refreshMods();
        modStatus.setText(errs.isEmpty()
                ? "已添加 " + ok + " 个 mod"
                : "添加 " + ok + "/" + files.size() + " 个；失败：" + errs);
    }

    /* ==================== 模组体检（缺失依赖 / 加载器不匹配 / 重复版本） ==================== */

    /** 单个 jar 的 Mod 元数据 */
    private static final class JarMeta {
        String id = "", version = "", loader = "";
        final java.util.Set<String> requires = new java.util.LinkedHashSet<>();
        /** jar-in-jar 内嵌的 mod id（视为已提供，不算缺失） */
        final java.util.Set<String> provides = new java.util.LinkedHashSet<>();
    }

    /** 游戏/加载器自身，不算前置依赖 */
    private static final java.util.Set<String> SKIP_DEPS = java.util.Set.of(
            "minecraft", "java", "fabricloader", "forge", "neoforge", "quilt_loader");

    /** Fabric API / 加载器提供的依赖（不是独立 jar，不应报缺失） */
    private static boolean isPlatformDep(String id) {
        if (id == null) return true;
        String s = id.toLowerCase(Locale.ROOT);
        if (SKIP_DEPS.contains(s)) return true;
        return s.equals("fabric") || s.equals("fabric-api") || s.equals("fabric_api")
                || s.startsWith("fabric-") || s.startsWith("fabric_")
                || s.startsWith("quilted_") || s.startsWith("quilt_base");
    }

    private void onModCheck() {
        Path dir = effectiveModsDir();
        String verId = currentVersionId();
        showToast("正在体检 mods…", false);
        pool.submit(() -> {
            String report;
            try {
                report = buildModReport(dir, verId);
            } catch (Exception ex) {
                report = "体检失败：" + ex;
            }
            String r = report;
            Platform.runLater(() -> showModCheckReport(r));
        });
    }

    private String buildModReport(Path dir, String verId) {
        List<MinecraftService.ModEntry> mods = mc.listMods(dir);
        if (mods.isEmpty()) return "mods 目录为空，没有可体检的内容。\n目录：" + dir;
        String verLoader = verId == null ? "" : mc.getVersionLoader(verId);
        Map<String, JarMeta> byId = new LinkedHashMap<>();
        Map<String, String> idToFile = new LinkedHashMap<>();
        java.util.Set<String> provided = new java.util.LinkedHashSet<>();
        List<String> dup = new ArrayList<>();
        List<String> mismatch = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        for (MinecraftService.ModEntry m : mods) {
            Path f = dir.resolve(m.fileName());
            JarMeta jm;
            try {
                jm = readJarMeta(f);
            } catch (Exception ex) {
                unknown.add(m.fileName() + "（读取失败：" + ex.getMessage() + "）");
                continue;
            }
            if (jm == null) { unknown.add(m.fileName()); continue; }
            provided.add(jm.id);
            provided.addAll(jm.provides);
            JarMeta prev = byId.get(jm.id);
            if (prev == null) {
                byId.put(jm.id, jm);
                idToFile.put(jm.id, m.fileName());
            } else if (!prev.version.equals(jm.version)) {
                dup.add(jm.id + "：" + idToFile.get(jm.id) + "（" + prev.version
                        + "）与 " + m.fileName() + "（" + jm.version + "）");
            }
            if (!verLoader.isBlank() && !jm.loader.isBlank() && !loaderMatches(verLoader, jm.loader))
                mismatch.add(m.fileName() + " 是 " + jm.loader + " 模组，当前版本加载器是 " + verLoader);
        }
        // Fabric / Quilt 版本：Fabric API 是首要前置，缺失或版本不符时其余检查全无意义，直接停止
        boolean fabricLike = verLoader.equalsIgnoreCase("fabric") || verLoader.equalsIgnoreCase("quilt");
        if (fabricLike) {
            String mcVer = mcVersionOf(verId);
            if (mcVer.isBlank() && verId != null) mcVer = mcVersionOf(mc.getMcVersion(verId));
            JarMeta api = byId.get("fabric-api");
            if (api == null) api = byId.get("fabric");
            String apiFile = api == null ? null : idToFile.get(api.id);
            if (api == null || !fabricApiMatches(api, apiFile, mcVer)) {
                StringBuilder sb = new StringBuilder();
                sb.append("目录：").append(dir).append('\n');
                sb.append("版本：").append(verId == null ? "-" : verId)
                        .append("（").append(verLoader).append("）\n");
                sb.append("共 ").append(mods.size()).append(" 个文件\n\n");
                sb.append("【未安装 Fabric API】\n");
                if (api == null) {
                    sb.append("  · mods 里没有 fabric-api，Fabric 版本必须安装 Fabric API。\n");
                } else {
                    sb.append("  · 找到 ").append(apiFile).append("（").append(api.version)
                            .append("），与当前游戏版本 ").append(mcVer).append(" 不匹配。\n");
                }
                sb.append("  · 已跳过其余检查：Fabric API 缺失/不匹配时其它依赖会被大量误报，")
                        .append("请先安装与 ").append(mcVer).append(" 匹配的 Fabric API 后再体检。\n");
                return sb.toString();
            }
        }
        for (JarMeta jm : byId.values()) {
            for (String dep : jm.requires) {
                if (!byId.containsKey(dep) && !provided.contains(dep) && !isPlatformDep(dep))
                    missing.add(idToFile.get(jm.id) + " 需要 " + dep + "（未找到）");
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append("目录：").append(dir).append('\n');
        sb.append("版本：").append(verId == null ? "-" : verId)
                .append("（").append(verLoader.isBlank() ? "原版 / 未识别加载器" : verLoader).append("）\n");
        sb.append("共 ").append(mods.size()).append(" 个文件\n\n");
        if (missing.isEmpty() && dup.isEmpty() && mismatch.isEmpty())
            sb.append("未发现明显问题。\n\n");
        if (!missing.isEmpty()) {
            sb.append("【缺失前置依赖】\n");
            for (String s : missing) sb.append("  · ").append(s).append('\n');
            sb.append('\n');
        }
        if (!dup.isEmpty()) {
            sb.append("【重复 Mod（同一 id 多个版本）】\n");
            for (String s : dup) sb.append("  · ").append(s).append('\n');
            sb.append('\n');
        }
        if (!mismatch.isEmpty()) {
            sb.append("【加载器不匹配】\n");
            for (String s : mismatch) sb.append("  · ").append(s).append('\n');
            sb.append('\n');
        }
        if (!unknown.isEmpty()) {
            sb.append("【无法识别的 jar（不是标准 Mod 或结构特殊）】\n");
            for (int i = 0; i < Math.min(10, unknown.size()); i++)
                sb.append("  · ").append(unknown.get(i)).append('\n');
            if (unknown.size() > 10) sb.append("  … 另有 ").append(unknown.size() - 10).append(" 个\n");
        }
        return sb.toString();
    }

    /** 读 jar 内 fabric.mod.json 或 mods.toml；不是 Mod 返回 null */
    private JarMeta readJarMeta(Path jar) throws Exception {
        if (!jar.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) return null;
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(jar.toFile())) {
            var fe = zf.getEntry("fabric.mod.json");
            if (fe != null) {
                var root = mapper.readTree(zf.getInputStream(fe));
                JarMeta jm = new JarMeta();
                jm.id = root.path("id").asText("");
                jm.version = root.path("version").asText("");
                jm.loader = "fabric";
                var deps = root.path("depends");
                if (deps.isObject()) {
                    var it = deps.fieldNames();
                    while (it.hasNext()) {
                        String k = it.next();
                        if (!isPlatformDep(k)) jm.requires.add(k);
                    }
                }
                collectNestedProvides(zf, jm.provides);
                return jm.id.isBlank() ? null : jm;
            }
            var ne = zf.getEntry("META-INF/neoforge.mods.toml");
            var te = zf.getEntry("META-INF/mods.toml");
            var entry = ne != null ? ne : te;
            if (entry == null) return null;
            String toml = new String(zf.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
            JarMeta jm = new JarMeta();
            jm.loader = ne != null ? "neoforge" : "forge";
            String section = "";
            // Forge/NeoForge 的依赖是「一个 [[dependencies.x]] 块一条」，块内 mandatory/type 指明是否必装：
            // 先按块累积，遇到下一节才落表，否则 optional 依赖会被误报成缺失前置
            String curDep = "";
            boolean curOptional = false;
            for (String raw : toml.split("\\R")) {
                String line = raw.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                if (line.startsWith("[")) {
                    if (!curDep.isBlank() && !curOptional && !isPlatformDep(curDep)) jm.requires.add(curDep);
                    curDep = "";
                    curOptional = false;
                    section = line;
                    continue;
                }
                if ("[[mods]]".equals(section)) {
                    if (jm.id.isBlank() && line.startsWith("modId")) jm.id = tomlValue(line);
                    else if (jm.version.isBlank() && line.startsWith("version")) jm.version = tomlValue(line);
                } else if (section.startsWith("[[dependencies.")) {
                    if (line.startsWith("modId")) curDep = tomlValue(line);
                    else if (line.startsWith("mandatory") && "false".equalsIgnoreCase(tomlValue(line))) curOptional = true;
                    else if (line.startsWith("type")) {
                        String t = tomlValue(line).toLowerCase(Locale.ROOT);
                        if (t.equals("optional") || t.equals("incompatible") || t.equals("discouraged")) curOptional = true;
                    }
                }
            }
            if (!curDep.isBlank() && !curOptional && !isPlatformDep(curDep)) jm.requires.add(curDep);
            collectNestedProvides(zf, jm.provides);
            return jm.id.isBlank() ? null : jm;
        }
    }

    /** 读取 jar-in-jar（META-INF/jars/*.jar）里的 mod id，作为「已提供」依赖 */
    private void collectNestedProvides(java.util.zip.ZipFile zf, java.util.Set<String> out) {
        var en = zf.entries();
        while (en.hasMoreElements()) {
            var e = en.nextElement();
            String name = e.getName();
            if (!name.startsWith("META-INF/jars/") || !name.toLowerCase(Locale.ROOT).endsWith(".jar")) continue;
            try (var zis = new java.util.zip.ZipInputStream(zf.getInputStream(e))) {
                java.util.zip.ZipEntry ze;
                while ((ze = zis.getNextEntry()) != null) {
                    if ("fabric.mod.json".equals(ze.getName())) {
                        var root = mapper.readTree(zis.readAllBytes());
                        String id = root.path("id").asText("");
                        if (!id.isBlank()) out.add(id);
                        break;
                    }
                    if ("META-INF/mods.toml".equals(ze.getName())
                            || "META-INF/neoforge.mods.toml".equals(ze.getName())) {
                        String toml = new String(zis.readAllBytes(), StandardCharsets.UTF_8);
                        for (String raw : toml.split("\\R")) {
                            String line = raw.trim();
                            if (line.startsWith("modId")) {
                                String id = tomlValue(line);
                                if (!id.isBlank()) out.add(id);
                                break;
                            }
                        }
                        break;
                    }
                }
            } catch (Exception ignored) { }
        }
    }

    private static String tomlValue(String line) {
        int i = line.indexOf('=');
        return i < 0 ? "" : line.substring(i + 1).trim().replace("\"", "");
    }

    private static boolean loaderMatches(String verLoader, String jarLoader) {
        String v = verLoader.toLowerCase(Locale.ROOT);
        String j = jarLoader.toLowerCase(Locale.ROOT);
        if (v.equals(j)) return true;
        return v.equals("quilt") && j.equals("fabric");   // Quilt 兼容 Fabric 模组
    }

    /** 从版本 id / 版本名里取实际 MC 版本（如 1.21.11-Fabric 0.19.3 → 1.21.11） */
    private static String mcVersionOf(String s) {
        if (s == null) return "";
        var m = java.util.regex.Pattern.compile("(\\d+\\.\\d+(?:\\.\\d+)?)").matcher(s);
        return m.find() ? m.group(1) : "";
    }

    /** fabric-api 是否匹配当前游戏版本：版本号或文件名里带 +&lt;mc版本&gt; / mc&lt;mc版本&gt; */
    private static boolean fabricApiMatches(JarMeta api, String fileName, String mcVer) {
        if (mcVer == null || mcVer.isBlank()) return true;
        String v = mcVer.toLowerCase(Locale.ROOT);
        String hay = ((api.version == null ? "" : api.version) + " "
                + (fileName == null ? "" : fileName)).toLowerCase(Locale.ROOT);
        return hay.contains("+" + v) || hay.contains("mc" + v) || hay.contains("-" + v);
    }

    /** 体检报告弹窗（只读文本 + 关闭） */
    private void showModCheckReport(String report) {
        Stage st = new Stage();
        st.initOwner(mainStage);
        st.initModality(Modality.APPLICATION_MODAL);
        st.setTitle("模组体检结果");
        TextArea ta = new TextArea(report);
        ta.setEditable(false);
        ta.setWrapText(true);
        ta.setPrefRowCount(18);
        Button close = new Button("关闭");
        close.getStyleClass().add("accent-btn");
        close.setOnAction(e -> st.close());
        VBox box = new VBox(12, ta, close);
        box.setPadding(new Insets(16));
        box.getStyleClass().add("panel");
        Scene sc = new Scene(box, 660, 500);
        if (mainScene != null) sc.getStylesheets().setAll(mainScene.getStylesheets());
        st.setScene(sc);
        st.show();
    }

    /* ==================== 拖拽 .jar / 整合包压缩包自动安装 ==================== */

    /** 把 .jar 或整合包压缩包（.mrpack/.zip）拖到窗口任意位置，自动安装。 */
    private void installModDrop(Scene scene) {
        scene.addEventFilter(DragEvent.DRAG_OVER, e -> {
            if (hasDroppable(e.getDragboard())) {
                e.acceptTransferModes(TransferMode.COPY);
                e.consume();
            }
        });
        scene.addEventFilter(DragEvent.DRAG_DROPPED, e -> {
            List<File> jars = jarFiles(e.getDragboard());
            List<File> packs = packFiles(e.getDragboard());
            if (jars.isEmpty() && packs.isEmpty()) {
                if (e.getDragboard().hasFiles())
                    showToast("未识别到可安装的文件，支持 .jar / .zip / .mrpack 或只含一个压缩包的文件夹", true);
                return;
            }
            boolean ok = jars.isEmpty() || handleDroppedMods(jars);
            for (File p : packs) handleDroppedModpack(p.toPath());
            e.setDropCompleted(ok);
            e.consume();
        });
    }

    /**
     * 把拖入的 .jar 复制到当前游戏目录的 mods/ 下。
     * 返回是否至少成功添加了一个。
     */
    boolean handleDroppedMods(List<File> jars) {
        int ok = 0;
        StringBuilder errs = new StringBuilder();
        for (File f : jars) {
            try {
                mc.addMod(f.toPath(), effectiveModsDir());
                ok++;
                log("拖入添加 mod：" + f.getName());
            } catch (Exception ex) {
                if (errs.length() > 0) errs.append("；");
                errs.append(f.getName()).append("（").append(ex.getMessage()).append("）");
            }
        }
        refreshMods();
        String where = currentVersionId() == null ? "" : "（版本 " + currentVersionId() + "）";
        String msg = errs.isEmpty()
                ? "已添加 " + ok + " 个 mod"
                : "添加 " + ok + "/" + jars.size() + " 个；失败：" + errs;
        if (currentPage == verSetPage) modStatus.setText(msg);
        if (ok > 0) showToast("已添加 " + ok + " 个 mod 到 mods 文件夹" + where, false);
        else showToast("添加失败：" + errs, true);
        return ok > 0;
    }

    /** 拖入整合包压缩包：解析并自动下载安装（接入下载监控悬浮球）。支持 Modrinth .mrpack、CurseForge / MCBBS / HMCL / MultiMC 的 zip 与 PCL 全量游戏包 */
    private void handleDroppedModpack(Path archive) {
        if (!MinecraftService.looksLikeModpack(archive)) {
            showToast("无法识别整合包格式：支持 .mrpack，以及 Modrinth / CurseForge / MCBBS / HMCL / MultiMC / PCL 懒人包 zip", true);
            return;
        }
        if (mc.monitor.running()) {
            showToast("已有下载任务进行中，请先等待完成或停止", true);
            return;
        }
        String fileName = archive.getFileName().toString();
        onDownloadStart("整合包安装：" + fileName);
        log("拖入整合包：" + archive);
        mc.installModpack(archive, this::log).whenComplete((res, ex) -> Platform.runLater(() -> {
            onDownloadEnd();
            if (ex != null) {
                Throwable c = ex.getCause() != null ? ex.getCause() : ex;
                String msg = c.getMessage() == null ? c.toString() : c.getMessage();
                showToast("整合包安装失败：" + msg, true);
                log("整合包安装失败：" + msg);
                return;
            }
            String msg = "整合包安装完成：下载 " + res.installed() + " 个"
                    + (res.failed() > 0 ? "，失败 " + res.failed() + " 个" : "")
                    + "，overrides " + res.overrides() + " 个";
            if (res.versionId() != null && !res.versionId().isBlank()) {
                msg += "；已安装版本 " + res.versionId();
                enableIsolationFor(res.versionId());   // 整合包默认开版本隔离
                refreshInstalled();
                installedVerBox.getSelectionModel().select(res.versionId());
            }
            if (res.dependencies() != null && !res.dependencies().isBlank())
                msg += "；依赖：" + res.dependencies();
            showToast(msg, res.failed() > 0);
            refreshMods();
        }));
    }

    /** 当前选中的版本 id；没有已安装版本时返回 null。 */
    private String currentVersionId() {
        String id = installedVerBox == null ? null : installedVerBox.getValue();
        return (id == null || id.isBlank()) ? null : id;
    }

    private static boolean hasDroppable(Dragboard db) {
        if (!db.hasFiles()) return false;
        return db.getFiles().stream().map(App::packShell).anyMatch(f -> {
            String n = f.getName().toLowerCase(Locale.ROOT);
            return n.endsWith(".jar") || n.endsWith(".zip") || n.endsWith(".mrpack");
        });
    }

    /** 回收站还原等场景会出现「文件夹壳」：同名文件夹（名字常以 .zip 结尾）里装着真正的压缩包，
     *  拖入这种壳时自动深入到里面唯一的压缩包；找不到唯一压缩包就原样返回 */
    private static File packShell(File f) {
        if (!f.isDirectory()) return f;
        File[] kids = f.listFiles();
        if (kids == null) return f;
        File found = null;
        for (File x : kids) {
            String n = x.getName().toLowerCase(Locale.ROOT);
            if (x.isFile() && (n.endsWith(".zip") || n.endsWith(".mrpack") || n.endsWith(".jar"))) {
                if (found != null) return f;   // 里面不止一个压缩包，不猜
                found = x;
            }
        }
        return found != null ? found : f;
    }

    private static List<File> jarFiles(Dragboard db) {
        if (!db.hasFiles()) return List.of();
        return db.getFiles().stream()
                .map(App::packShell)
                .filter(File::isFile)
                .filter(f -> f.getName().toLowerCase(Locale.ROOT).endsWith(".jar"))
                .toList();
    }

    private static List<File> packFiles(Dragboard db) {
        if (!db.hasFiles()) return List.of();
        return db.getFiles().stream()
                .map(App::packShell)
                .filter(File::isFile)
                .filter(f -> {
                    String n = f.getName().toLowerCase(Locale.ROOT);
                    return n.endsWith(".zip") || n.endsWith(".mrpack");
                })
                .toList();
    }

    /** 顶部短暂提示（拖入 mod 等操作的反馈）。 */
    private void showToast(String msg, boolean error) {
        if (toast == null) {
            toast = new Label();
            toast.getStyleClass().add("toast");
            toast.setMouseTransparent(true);
            toast.setWrapText(true);        // 超长报错自动换行（分两行显示，不超出启动器）
            toast.setMaxWidth(560);
            toast.setOpacity(0);
            StackPane.setAlignment(toast, Pos.TOP_CENTER);
            StackPane.setMargin(toast, new Insets(26, 0, 0, 0));
            rootPane.getChildren().add(toast);
            toastHide = new PauseTransition(Duration.millis(2500));
            toastHide.setOnFinished(e -> hideToast());
        }
        if (toastAnim != null) toastAnim.stop();
        toastHide.stop();
        toast.setText(msg);
        toast.getStyleClass().remove("toast-error");
        if (error) toast.getStyleClass().add("toast-error");
        // PCL2 提示条：快速淡入 + 带回弹的下滑落位
        toast.setTranslateY(-18);
        FadeTransition ft = new FadeTransition(Duration.millis(110), toast);
        ft.setToValue(1);
        ft.setInterpolator(EASE_OUT_WEAK);
        TranslateTransition tt = new TranslateTransition(Duration.millis(350), toast);
        tt.setFromY(-18);
        tt.setToY(0);
        tt.setInterpolator(EASE_OUT_BACK);
        ParallelTransition in = new ParallelTransition(ft, tt);
        toastAnim = in;
        in.play();
        // 停留时长随文本长度变化（PCL2 Hint 同公式：800 + 字数 × 180ms）
        int len = Math.max(5, Math.min(23, msg.length()));
        toastHide.setDuration(Duration.millis(800 + len * 180));
        toastHide.playFromStart();
    }

    /** 提示条退出：淡出 + 上滑（PCL2 Hint 消失动画） */
    private void hideToast() {
        if (toast == null) return;
        if (toastAnim != null) toastAnim.stop();
        FadeTransition ft = new FadeTransition(Duration.millis(150), toast);
        ft.setToValue(0);
        ft.setInterpolator(EASE_OUT_WEAK);
        TranslateTransition tt = new TranslateTransition(Duration.millis(200), toast);
        tt.setFromY(0);
        tt.setToY(-30);
        tt.setInterpolator(EASE_OUT_MIDDLE);
        ParallelTransition out = new ParallelTransition(ft, tt);
        toastAnim = out;
        out.play();
    }

    /** 检查 Mod 更新：mods 目录全部 jar → Modrinth SHA1 哈希定位 → 结果汇总到 modStatus */
    private void onCheckModUpdates() {
        Path dir;
        try {
            dir = effectiveModsDir();
            Files.createDirectories(dir);
        } catch (Exception ex) {
            showToast("读取 mods 目录失败：" + ex.getMessage(), true);
            return;
        }
        List<Path> jars;
        try (var stream = Files.list(dir)) {
            jars = stream.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")).toList();
        } catch (Exception ex) {
            showToast("读取 mods 目录失败：" + ex.getMessage(), true);
            return;
        }
        if (jars.isEmpty()) { showToast("mods 文件夹里没有 Mod", true); return; }
        modStatus.setWrapText(true);
        modStatus.setText("正在检查 " + jars.size() + " 个 Mod 的更新…（Modrinth + CurseForge 比对，视网络约几秒）");
        String id = currentVersionId();
        String mcVer;
        try { mcVer = id == null ? "" : mc.getMcVersion(id); } catch (Exception ignored) { mcVer = ""; }
        mcVer = mcVersionOf(mcVer);
        if (mcVer.isBlank()) mcVer = mcVersionOf(id);
        final String ver = mcVer;
        String loader;
        try { loader = id == null ? "" : mc.getVersionLoader(id); } catch (Exception ignored) { loader = ""; }
        final String ldr = loader == null ? "" : loader;
        pool.submit(() -> {
            try {
                List<MinecraftService.ModUpdate> ups = mc.checkModUpdates(jars, ver, ldr);
                Platform.runLater(() -> {
                    lastModUpdates = ups;
                    lastModMcVer = ver;
                    lastModLoader = ldr;
                    if (modUpdAllBtn != null) modUpdAllBtn.setDisable(ups.isEmpty());
                    if (ups.isEmpty()) {
                        modStatus.setText("已检查 " + jars.size() + " 个 Mod：没有可更新项（全部最新，或不在 Modrinth）");
                        return;
                    }
                    StringBuilder sb = new StringBuilder("发现 " + ups.size() + " 个可更新（请自行确认与当前版本兼容）：");
                    for (int i = 0; i < ups.size() && i < 8; i++) {
                        MinecraftService.ModUpdate u = ups.get(i);
                        sb.append("\n").append(u.fileName()).append("  →  ").append(u.newVersion());
                    }
                    if (ups.size() > 8) sb.append("\n…等共 ").append(ups.size()).append(" 个");
                    modStatus.setText(sb.toString());
                });
            } catch (Exception ex) {
                Platform.runLater(() -> modStatus.setText("检查更新失败：" + ex.getMessage()));
            }
        });
    }

    /** 全部更新：按上次检查结果逐个下载新版本、删除旧文件（失败跳过，不中断其余） */
    private void onModUpdateAll() {
        if (lastModUpdates.isEmpty()) { showToast("请先点「检查更新」", true); return; }
        if (!confirmWarning("将下载并替换 " + lastModUpdates.size() + " 个 Mod 的新版本，旧文件会被删除。\n"
                + "请确认新版本与当前游戏版本兼容（检查结果已按当前版本过滤）。\n是否继续？")) return;
        Path dir;
        try {
            dir = effectiveModsDir();
            Files.createDirectories(dir);
        } catch (Exception ex) {
            showToast("读取 mods 目录失败：" + ex.getMessage(), true);
            return;
        }
        List<MinecraftService.ModUpdate> list = new ArrayList<>(lastModUpdates);
        String ver = lastModMcVer;
        final String ldr = lastModLoader;
        modUpdAllBtn.setDisable(true);
        modStatus.setText("开始批量更新 " + list.size() + " 个 Mod…");
        mc.monitor.begin("Mod 批量更新");
        pool.submit(() -> {
            int ok = 0, fail = 0;
            for (int i = 0; i < list.size(); i++) {
                MinecraftService.ModUpdate u = list.get(i);
                if (mc.monitor.cancelRequested()) break;
                int idx = i + 1;
                Platform.runLater(() -> modStatus.setText("正在更新 " + idx + "/" + list.size() + "：" + u.fileName()));
                try {
                    String pid = u.projectId() == null ? "" : u.projectId();
                    MinecraftService.ModFileInfo fi = pid.startsWith("cf:")
                            ? mc.latestCfModFile(pid.substring(3), ver, ldr)
                            : mc.latestModFile(pid, ver, ldr);
                    if (fi == null || fi.url().isBlank()) { fail++; continue; }
                    mc.downloadCustom(fi.url(), dir, fi.fileName());
                    try { Files.deleteIfExists(dir.resolve(u.fileName())); } catch (Exception ignored) { }
                    ok++;
                } catch (Exception ex) {
                    fail++;
                }
            }
            mc.monitor.finishOk();
            int okF = ok, failF = fail;
            boolean canceled = mc.monitor.cancelRequested();
            Platform.runLater(() -> {
                modUpdAllBtn.setDisable(list.isEmpty());
                modStatus.setText("批量更新结束：成功 " + okF + "，失败 " + failF
                        + (canceled ? "（已取消）" : "") + "。建议重启游戏验证。");
                showToast("Mod 更新完成：成功 " + okF + " / 失败 " + failF, failF > 0);
                refreshMods();
                // 更新后的新版本可能引入了新前置：批量更新结束顺带做一次依赖检测
                if (!canceled) checkMissingDeps(dir, ver, ldr, "Mod 批量更新完成");
            });
        });
    }

    /** 修复当前版本：复用 prepare() 的校验+补下链路（client jar / 依赖库 / 资源全量 SHA1 校验，缺损重下） */
    private void onRepairVersion() {
        String id = currentVersionId();
        if (id == null) { showToast("请先在版本选择里选中一个版本", true); return; }
        vsRepairBtn.setDisable(true);
        vsRepairStatus.setText("正在校验 " + id + " 的文件完整性…");
        pool.submit(() -> {
            try {
                mc.prepare(id, this::log, p -> { }, s -> Platform.runLater(() -> vsRepairStatus.setText(s)));
                Platform.runLater(() -> {
                    vsRepairStatus.setText("修复完成：" + id + " 的缺失/损坏文件已补全");
                    showToast("修复完成", false);
                    log("修复完成：" + id);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    vsRepairStatus.setText("修复失败：" + ex.getMessage());
                    log("修复失败：" + id + "：" + ex.getMessage());
                });
            } finally {
                Platform.runLater(() -> vsRepairBtn.setDisable(false));
            }
        });
    }

    private void onToggleMod() {
        MinecraftService.ModEntry m = modList.getSelectionModel().getSelectedItem();
        if (m == null) { modStatus.setText("请先在列表中选中一个 mod"); return; }
        try {
            mc.setModEnabled(m.fileName(), !m.enabled(), effectiveModsDir());
            log((m.enabled() ? "已禁用 mod：" : "已启用 mod：") + m.fileName());
            modStatus.setText("");
        } catch (Exception ex) {
            modStatus.setText("操作失败：" + ex.getMessage());
        }
        refreshMods();
    }

    private void onDeleteMod() {
        MinecraftService.ModEntry m = modList.getSelectionModel().getSelectedItem();
        if (m == null) { modStatus.setText("请先在列表中选中一个 mod"); return; }
        if (!confirmWarning("即将删除 Mod 文件：\n" + m.fileName()
                + "\n\n此操作不可撤销，是否确定？")) return;
        try {
            mc.deleteMod(m.fileName(), effectiveModsDir());
            log("已删除 mod：" + m.fileName());
            modStatus.setText("");
        } catch (Exception ex) {
            modStatus.setText("删除失败：" + ex.getMessage());
        }
        refreshMods();
    }

    /* ==================== 版本页 ==================== */
    private VBox buildVersions() {
        Label title = new Label("版本管理");
        title.getStyleClass().add("h2");

        searchField = new TextField();
        searchField.getStyleClass().add("dark-box");
        searchField.setPromptText("搜索版本号…");
        searchField.textProperty().addListener((o, a, b) -> filterManifest());
        HBox.setHgrow(searchField, Priority.ALWAYS);

        manifestBtn = new Button("获取版本列表");
        manifestBtn.getStyleClass().add("accent-btn");
        manifestBtn.setOnAction(e -> onLoadManifest());

        HBox top = new HBox(10, searchField, manifestBtn);
        top.setAlignment(Pos.CENTER_LEFT);

        ToggleGroup tg = new ToggleGroup();
        tg.selectedToggleProperty().addListener((o, ov, nv) -> {
            if (nv == null && ov != null) ov.setSelected(true);
        });
        typeAll = chipBtn("全部", tg, true);
        typeRelease = chipBtn("正式版", tg, false);
        typeSnapshot = chipBtn("快照", tg, false);
        typeLegacy = chipBtn("远古版", tg, false);
        typeAll.setOnAction(e -> applyTypeFilter("all"));
        typeRelease.setOnAction(e -> applyTypeFilter("release"));
        typeSnapshot.setOnAction(e -> applyTypeFilter("snapshot"));
        typeLegacy.setOnAction(e -> applyTypeFilter("legacy"));
        HBox chips = new HBox(10, typeAll, typeRelease, typeSnapshot, typeLegacy);
        chips.setAlignment(Pos.CENTER_LEFT);

        manifestInfo = new Label("点击「获取版本列表」拉取全部版本，单击版本进入详情页安装");
        manifestInfo.getStyleClass().addAll("muted", "small");

        manifestList = new ListView<>();
        manifestList.setPlaceholder(new Label("暂无数据"));
        VBox.setVgrow(manifestList, Priority.ALWAYS);
        manifestList.setOnMouseClicked(e -> {
            VersionEntry sel = manifestList.getSelectionModel().getSelectedItem();
            if (sel != null) openDetail(sel);
        });

        VBox panel = new VBox(14, title, top, chips, manifestInfo, manifestList);
        panel.getStyleClass().add("panel");
        VBox.setVgrow(panel, Priority.ALWAYS);
        VBox page = new VBox(panel);
        VBox.setVgrow(panel, Priority.ALWAYS);
        return page;
    }

    private ToggleButton chipBtn(String text, ToggleGroup g, boolean sel) {
        ToggleButton b = new ToggleButton(text);
        b.getStyleClass().add("chip");
        b.setToggleGroup(g);
        b.setSelected(sel);
        return b;
    }

    /** 内存分配卡的单选项（圆圈样式） */
    private RadioButton memRadioBtn(String text, ToggleGroup g, boolean sel) {
        RadioButton r = new RadioButton(text);
        r.getStyleClass().add("mem-radio");
        r.setToggleGroup(g);
        r.setSelected(sel);
        return r;
    }

    /* ==================== 下载模块（一级容器 + 二级子页） ==================== */

    /** 下载模块一级页：顶部 Tab 栏 + 下方子页容器。Tab 切换：版本下载 / Mod 下载 */
    private VBox buildDownloadHub() {
        Label title = new Label("下载模块");
        title.getStyleClass().add("h2");

        ToggleGroup tabG = new ToggleGroup();
        tabG.selectedToggleProperty().addListener((o, ov, nv) -> {
            if (nv == null && ov != null) ov.setSelected(true);
        });
        dlHubTabVers = chipBtn("版本下载", tabG, true);
        dlHubTabMods = chipBtn("Mod 下载", tabG, false);
        dlHubTabPack = chipBtn("整合包", tabG, false);
        dlHubTabShader = chipBtn("光影", tabG, false);
        dlHubTabRes = chipBtn("材质包", tabG, false);
        dlHubTabData = chipBtn("数据包", tabG, false);
        dlHubTabFav = chipBtn("收藏", tabG, false);
        dlHubTabCustom = chipBtn("自定义下载", tabG, false);
        dlHubTabVers.setOnAction(e -> switchDownloadHubTab("versions"));
        dlHubTabMods.setOnAction(e -> switchDownloadHubTab("mods"));
        dlHubTabPack.setOnAction(e -> switchDownloadHubTab("modpack"));
        dlHubTabShader.setOnAction(e -> switchDownloadHubTab("shader"));
        dlHubTabRes.setOnAction(e -> switchDownloadHubTab("resourcepack"));
        dlHubTabData.setOnAction(e -> switchDownloadHubTab("datapack"));
        dlHubTabFav.setOnAction(e -> switchDownloadHubTab("favorites"));
        dlHubTabCustom.setOnAction(e -> switchDownloadHubTab("custom"));

        HBox tabs = new HBox(10, dlHubTabVers, dlHubTabMods, dlHubTabPack, dlHubTabShader, dlHubTabRes,
                dlHubTabData, dlHubTabFav, dlHubTabCustom);
        tabs.setAlignment(Pos.CENTER_LEFT);

        // 内容容器（StackPane：哪个子页 Tab 被选中就显示哪个）
        StackPane hubContent = new StackPane();
        VBox.setVgrow(hubContent, Priority.ALWAYS);
        hubContent.getChildren().setAll(versionsPage);   // 默认版本下载

        // 把 hubContent 存成一个可引用的字段，方便 Tab 切换时 setAll
        downloadHubContentHolder = hubContent;

        VBox hub = new VBox(14, title, tabs, hubContent);
        hub.getStyleClass().add("panel");
        VBox.setVgrow(hub, Priority.ALWAYS);
        return new VBox(hub);
    }

    /** Tab 切换：显示 versionsPage 或 modDlPage */
    private void switchDownloadHubTab(String which) {
        if (downloadHubContentHolder == null) return;
        selectDownloadHubTab(which);   // 内容切换时同步上方 Tab 选中项（程序切页也不留旧高亮）
        if ("favorites".equals(which)) {
            if (favPage == null) favPage = buildFavPage();
            downloadHubContentHolder.getChildren().setAll(favPage);
            animateIn(favPage);
            setCrumb("下载 / 收藏");
            refreshFavPage();
            syncMcLoading();
            return;
        }
        if ("custom".equals(which)) {
            if (customDlPage == null) customDlPage = buildCustomDlPage();
            downloadHubContentHolder.getChildren().setAll(customDlPage);
            animateIn(customDlPage);
            setCrumb("下载 / 自定义下载");
            syncMcLoading();
            return;
        }
        if (!"mods".equals(which) && !"versions".equals(which)) { switchDownloadHubPack(which); return; }
        if ("mods".equals(which)) {
            downloadHubContentHolder.getChildren().setAll(modDlPage);
            animateIn(modDlPage);
            setCrumb("下载 / Mod 下载");
            syncMcLoading();
            ensureMcVersionChoices();   // 版本清单未获取完则继续获取（不打断），完成前下拉显示「正在加载」
            // 点击「Mod 下载」自动获取 Mod 信息并按热度（下载量）排序
            Platform.runLater(() -> {
                if (!"热度".equals(modDlSort.getValue())) {
                    modDlSort.setValue("热度");   // 值变化触发监听器自动搜索
                } else {
                    onModSearch();
                }
            });
        } else {
            downloadHubContentHolder.getChildren().setAll(versionsPage);
            animateIn(versionsPage);
            setCrumb("下载 / 版本下载");
            syncMcLoading();
            Platform.runLater(() -> {
                if (manifestCache.isEmpty()) onLoadManifest();   // 点开版本下载自动拉取版本清单
            });
        }
    }

    /** 上方 Tab 选中项切到 which 对应的按钮（setSelected 不触发 onAction，不会递归切页） */
    private void selectDownloadHubTab(String which) {
        ToggleButton b = switch (which) {
            case "mods" -> dlHubTabMods;
            case "modpack" -> dlHubTabPack;
            case "shader" -> dlHubTabShader;
            case "resourcepack" -> dlHubTabRes;
            case "datapack" -> dlHubTabData;
            case "favorites" -> dlHubTabFav;
            case "custom" -> dlHubTabCustom;
            default -> dlHubTabVers;
        };
        selectToggle(b);
    }

    /** 按内容容器里实际显示的页面校正上方 Tab 选中项：回到下载模块时不会停留在旧 Tab */
    private void syncDownloadHubTabSelection() {
        if (downloadHubContentHolder == null || downloadHubContentHolder.getChildren().isEmpty()) return;
        Node cur = downloadHubContentHolder.getChildren().get(0);
        ToggleButton b;
        if (cur == versionsPage) b = dlHubTabVers;
        else if (cur == modDlPage) b = dlHubTabMods;
        else if (favPage != null && cur == favPage) b = dlHubTabFav;
        else if (customDlPage != null && cur == customDlPage) b = dlHubTabCustom;
        else if (packModpack != null && cur == packModpack.page) b = dlHubTabPack;
        else if (packShader != null && cur == packShader.page) b = dlHubTabShader;
        else if (packRes != null && cur == packRes.page) b = dlHubTabRes;
        else if (packData != null && cur == packData.page) b = dlHubTabData;
        else return;
        selectToggle(b);
    }

    /** 选中指定 Toggle 按钮：与当前选中项不一致时才切换 */
    private static void selectToggle(ToggleButton b) {
        if (b != null && b.getToggleGroup() != null
                && b.getToggleGroup().getSelectedToggle() != b) {
            b.setSelected(true);
        }
    }

    /* ==================== 自定义下载（把 YHCL 当多线程下载器） ==================== */

    /** 自定义下载目录：用户上次保存的自定义目录优先，否则 Windows 的「下载」文件夹 */
    private Path customDownloadDir() {
        String t = customDlDir == null ? "" : customDlDir.trim();
        if (!t.isEmpty()) {
            try {
                Path p = Path.of(t);
                Path root = p.getRoot();
                // 盘符已不存在（U 盘/移动硬盘拔掉）时回落到默认目录，别把下载卡死在无效路径
                if (root == null || Files.exists(root)) return p;
            } catch (Exception ignored) { }
        }
        return windowsDownloadsDir();
    }

    /** Windows「下载」文件夹：优先 OneDrive 重定向后的目录，其次 %USERPROFILE%\Downloads */
    private static Path windowsDownloadsDir() {
        String oneDrive = System.getenv("OneDrive");
        if (oneDrive != null && !oneDrive.isBlank()) {
            Path od = Path.of(oneDrive, "Downloads");
            if (Files.isDirectory(od)) return od;
        }
        Path home = Path.of(System.getProperty("user.home", "."));
        Path dl = home.resolve("Downloads");
        if (Files.isDirectory(dl)) return dl;
        try { Files.createDirectories(dl); } catch (Exception ignored) { }
        return home;
    }

    /** 记住用户修改后的下载目录（回车/失焦/开始下载时写入配置，下次作为默认值） */
    private void saveCustomDir() {
        if (customDirField == null) return;
        String t = customDirField.getText() == null ? "" : customDirField.getText().trim();
        if (t.equals(customDlDir)) return;
        customDlDir = t;
        saveConfig();
    }

    private VBox buildCustomDlPage() {
        Label title = new Label("自定义下载");
        title.getStyleClass().add("h2");
        Label tip = new Label("粘贴文件直链，用 YHCL 多线程下载。大文件自动分片并发（并发数取设置页的「最大线程数」），"
                + "支持暂停 / 继续 / 取消，进度也会同步到右下角下载悬浮球。");
        tip.getStyleClass().addAll("muted", "small");
        tip.setWrapText(true);

        customUrlsArea = new TextArea();
        customUrlsArea.setPromptText("每行一个文件直链，可一次粘贴多条，按顺序排队下载\n"
                + "例如：https://example.com/a.zip");
        customUrlsArea.getStyleClass().add("dark-box");
        customUrlsArea.setPrefRowCount(4);
        customUrlsArea.setWrapText(false);

        customDirField = new TextField(customDownloadDir().toString());
        customDirField.getStyleClass().add("dark-box");
        HBox.setHgrow(customDirField, Priority.ALWAYS);
        customDirField.setOnAction(e -> saveCustomDir());   // 回车即记住
        customDirField.focusedProperty().addListener((o, ov, nv) -> { if (!nv) saveCustomDir(); });
        Button pickDir = new Button("选择目录");
        pickDir.getStyleClass().add("ghost-btn");
        pickDir.setOnAction(e -> {
            DirectoryChooser dc = new DirectoryChooser();
            try {
                File d = new File(customDirField.getText());
                if (d.isDirectory()) dc.setInitialDirectory(d);
            } catch (Exception ignored) { }
            File sel = dc.showDialog(customDirField.getScene() == null
                    ? null : customDirField.getScene().getWindow());
            if (sel != null) { customDirField.setText(sel.getAbsolutePath()); saveCustomDir(); }
        });
        HBox dirRow = new HBox(10, customDirField, pickDir);
        dirRow.setAlignment(Pos.CENTER_LEFT);

        customStartBtn = new Button("开始下载");
        customStartBtn.getStyleClass().add("accent-btn");
        customStartBtn.setOnAction(e -> startCustomDownload());
        customPauseBtn = new Button("暂停");
        customPauseBtn.getStyleClass().add("ghost-btn");
        customPauseBtn.setDisable(true);
        customPauseBtn.setOnAction(e -> {
            if (!mc.monitor.running()) return;
            boolean paused = mc.monitor.togglePause();
            customPauseBtn.setText(paused ? "继续" : "暂停");
        });
        customCancelBtn = new Button("取消全部");
        customCancelBtn.getStyleClass().add("ghost-btn");
        customCancelBtn.setDisable(true);
        customCancelBtn.setOnAction(e -> {
            dlQueueStop = true;
            mc.monitor.cancel();
        });
        customOpenBtn = new Button("打开所在文件夹");
        customOpenBtn.getStyleClass().add("ghost-btn");
        customOpenBtn.setDisable(true);
        HBox btns = new HBox(10, customStartBtn, customPauseBtn, customCancelBtn, customOpenBtn);
        btns.setAlignment(Pos.CENTER_LEFT);

        customBar = new ProgressBar(0);
        customBar.setMaxWidth(Double.MAX_VALUE);
        customStatus = new Label("输入链接后点「开始下载」");
        customStatus.getStyleClass().addAll("muted", "small");

        Label tasksTitle = new Label("下载任务");
        tasksTitle.getStyleClass().add("bold");
        customTaskRows = new VBox(6);
        customHistoryLabel = new Label(historyText());
        customHistoryLabel.getStyleClass().addAll("muted", "small");
        customHistoryLabel.setWrapText(true);

        VBox card = new VBox(12, tip, customUrlsArea, dirRow, btns, customBar, customStatus,
                tasksTitle, customTaskRows, customHistoryLabel);
        card.getStyleClass().add("card");
        VBox page = new VBox(16, title, card);
        page.setPadding(new Insets(4, 0, 0, 0));
        return page;
    }

    private void startCustomDownload() {
        if (dlQueueRunning) { showToast("下载队列正在运行中", true); return; }
        List<String> urls = new ArrayList<>();
        for (String line : customUrlsArea.getText().split("\\R")) {
            String u = line.trim();
            if (u.isEmpty()) continue;
            if (!u.startsWith("http://") && !u.startsWith("https://")) {
                showToast("链接必须以 http/https 开头：" + u, true);
                return;
            }
            urls.add(u);
        }
        if (urls.isEmpty()) { showToast("请先粘贴下载链接", true); return; }
        Path dir;
        try {
            String txt = customDirField.getText() == null ? "" : customDirField.getText().trim();
            dir = txt.isEmpty() ? customDownloadDir() : Path.of(txt);
        } catch (Exception ex) {
            showToast("保存目录无效", true);
            return;
        }
        saveCustomDir();   // 本次生效的目录同时记为下次默认
        dlTasks.clear();
        for (String u : urls) dlTasks.add(new DlTask(u, MinecraftService.fileNameFromUrl(u)));
        dlQueueStop = false;
        dlQueueRunning = true;
        customStartBtn.setDisable(true);
        customPauseBtn.setDisable(false);
        customPauseBtn.setText("暂停");
        customCancelBtn.setDisable(false);
        customOpenBtn.setDisable(true);
        customOpenBtn.setOnAction(e -> openFolder(dir));
        rebuildCustomTaskRows();
        runNextCustomTask(dir);
    }

    /** 取队列里下一个「等待」任务执行；没有则收尾 */
    private void runNextCustomTask(Path dir) {
        DlTask next = null;
        for (DlTask t : dlTasks) if ("等待".equals(t.state)) { next = t; break; }
        if (next == null || dlQueueStop) { finishCustomQueue(); return; }
        DlTask task = next;
        task.state = "下载中";
        rebuildCustomTaskRows();
        mc.monitor.begin("自定义下载");
        customLastBytes = 0;
        customLastMs = System.currentTimeMillis();
        customBar.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
        customStatus.setText("正在连接：" + task.name);
        startCustomPoll();
        pool.submit(() -> {
            boolean canceled = false;
            try {
                Path out = mc.downloadCustom(task.url, dir, task.name);
                mc.monitor.finishOk();
                task.state = "完成";
                task.path = out;
                recordDownloadHistory(out);
            } catch (Exception ex) {
                canceled = mc.monitor.cancelRequested();
                mc.monitor.finishFail(canceled ? "已取消" : ex.getMessage());
                task.state = canceled ? "已取消" : "失败";
                if (!canceled) task.error = ex.getMessage() == null ? "未知错误" : ex.getMessage();
            }
            boolean cn = canceled;
            Platform.runLater(() -> {
                stopCustomPoll();
                if (cn) dlQueueStop = true;
                rebuildCustomTaskRows();
                runNextCustomTask(dir);
            });
        });
    }

    /** 队列收尾：恢复按钮状态并汇总结果 */
    private void finishCustomQueue() {
        dlQueueRunning = false;
        customBar.setProgress(0);
        customStartBtn.setDisable(false);
        customPauseBtn.setDisable(true);
        customCancelBtn.setDisable(true);
        customOpenBtn.setDisable(false);
        int ok = 0, fail = 0;
        for (DlTask t : dlTasks) {
            if ("完成".equals(t.state)) ok++;
            else if ("失败".equals(t.state)) fail++;
        }
        customStatus.setText("队列结束：完成 " + ok + "，失败 " + fail);
        customHistoryLabel.setText(historyText());
        showToast("下载队列结束：完成 " + ok + " / 失败 " + fail, fail > 0);
    }

    private void rebuildCustomTaskRows() {
        if (customTaskRows == null) return;
        customTaskRows.getChildren().clear();
        for (int i = 0; i < dlTasks.size(); i++) {
            DlTask t = dlTasks.get(i);
            String txt = (i + 1) + ". [" + t.state + "] " + t.name
                    + (t.error.isEmpty() ? "" : "（" + t.error + "）");
            Label lb = new Label(txt);
            lb.getStyleClass().addAll("muted", "small");
            lb.setWrapText(true);
            customTaskRows.getChildren().add(lb);
        }
    }

    /** 记录一条下载历史（download-history.txt，最多保留 50 行） */
    private void recordDownloadHistory(Path out) {
        try {
            Path f = Launcher.appDir().resolve("download-history.txt");
            List<String> lines = Files.exists(f)
                    ? new ArrayList<>(Files.readAllLines(f, StandardCharsets.UTF_8))
                    : new ArrayList<>();
            lines.add(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                    + "\t" + out.getFileName() + "\t" + out);
            while (lines.size() > 50) lines.removeFirst();
            Files.write(f, lines, StandardCharsets.UTF_8);
        } catch (Exception ignored) { }
    }

    private String historyText() {
        try {
            Path f = Launcher.appDir().resolve("download-history.txt");
            if (!Files.exists(f)) return "最近下载：暂无记录";
            List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
            StringBuilder sb = new StringBuilder("最近下载：");
            int from = Math.max(0, lines.size() - 5);
            for (int i = lines.size() - 1; i >= from; i--) {
                String[] parts = lines.get(i).split("\t");
                if (parts.length >= 2) sb.append("\n· ").append(parts[0]).append("  ").append(parts[1]);
            }
            return sb.toString();
        } catch (Exception ex) {
            return "最近下载：读取失败";
        }
    }

    private void startCustomPoll() {
        stopCustomPoll();
        customPoll = new Timeline(new KeyFrame(Duration.millis(300), e -> updateCustomProgress()));
        customPoll.setCycleCount(Animation.INDEFINITE);
        customPoll.play();
    }

    private void stopCustomPoll() {
        if (customPoll != null) { customPoll.stop(); customPoll = null; }
    }

    private void updateCustomProgress() {
        long got = mc.monitor.liveBytes();
        long total = mc.monitor.estimatedTotalBytes();
        if (total > 0) customBar.setProgress(Math.min(1, (double) got / total));
        long now = System.currentTimeMillis();
        double speed = (got - customLastBytes) * 1000.0 / Math.max(1, now - customLastMs);
        customLastBytes = got;
        customLastMs = now;
        int idx = 0;
        for (int i = 0; i < dlTasks.size(); i++) {
            if ("下载中".equals(dlTasks.get(i).state)) { idx = i + 1; break; }
        }
        String state = mc.monitor.paused() ? "已暂停" : "下载中";
        customStatus.setText((idx > 0 ? idx + "/" + dlTasks.size() + " " : "") + state + " "
                + fmtSize(got) + (total > 0 ? " / " + fmtSize(total) : "")
                + " · " + fmtSize((long) speed) + "/s");
        customPauseBtn.setText(mc.monitor.paused() ? "继续" : "暂停");
        if (!mc.monitor.running()) stopCustomPoll();
    }

    private void openFolder(Path dir) {
        try {
            if (dir != null) Desktop.getDesktop().open(dir.toFile());
        } catch (Exception ex) {
            showToast("打开文件夹失败：" + ex.getMessage(), true);
        }
    }

    /** 刷新下载模块的「目标版本」下拉：填真实版本 id（下载目录按 id 解析），显示成「MC 主版本 · 版本 id」 */
    private void refreshDownloadHubMcVersions() {
        if (modDlTargetVer == null) return;
        List<String> installed = mc.getInstalled();
        // Mod 只能装进带加载器的版本：原版（无加载器）不进 Mod「下载到」候选
        List<String> modded = new ArrayList<>();
        for (String id : installed) if (hasLoader(id)) modded.add(id);
        modDlTargetVer.getItems().setAll(modded);
        if (modDlTargetVer.getItems().isEmpty()) {
            // 没有带加载器的版本时给出「全部」选项：下载到默认 mods 目录
            modDlTargetVer.getItems().add("全部");
            modDlTargetVer.setValue("全部");
        } else if (modDlTargetVer.getValue() == null
                || !modDlTargetVer.getItems().contains(modDlTargetVer.getValue())) {
            modDlTargetVer.setValue(modDlTargetVer.getItems().get(0));
        }
        for (PackDl st : new PackDl[] { packShader, packRes }) {
            if (st == null || st.targetVer == null) continue;
            st.targetVer.getItems().setAll(installed);
            if (st.targetVer.getItems().isEmpty()) {
                st.targetVer.getItems().add("全部");
                st.targetVer.setValue("全部");
            } else if (st.targetVer.getValue() == null || !st.targetVer.getItems().contains(st.targetVer.getValue())) {
                st.targetVer.setValue(st.targetVer.getItems().get(0));
            }
        }
        // VoxLink 页的目标版本下拉同源填充
        if (voxVer != null) {
            voxVer.getItems().setAll(installed);
            if (!voxVer.getItems().isEmpty() && (voxVer.getValue() == null
                    || !voxVer.getItems().contains(voxVer.getValue()))) {
                voxVer.setValue(voxVer.getItems().get(0));
            }
            refreshVoxStatus();
        }
    }

    /** 下拉选项显示用 cell：版本 id 显示成「MC 主版本 · 版本 id」，「全部」原样显示 */
    private ListCell<String> verIdCell() {
        return new ListCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null
                        : "全部".equals(item) ? item : verDisplay(item));
            }
        };
    }

    /** 全场景下拉弹层加固：递归找所有 ComboBox，把弹层 cell 的文字锁成固定深色 */
    private static void hardenComboPopups(Parent root) {
        if (root instanceof ComboBox<?> cb) hardenComboPopup(cb);
        for (Node n : root.getChildrenUnmodifiable()) {
            if (n instanceof Parent p) hardenComboPopups(p);
        }
        // ScrollPane 的 content 在皮肤创建前不在 children 里（设置页等滚动页会被漏掉）
        if (root instanceof ScrollPane sp && sp.getContent() instanceof Parent p) hardenComboPopups(p);
    }

    /** ComboBox 下拉弹层是独立 Scene，但 cell 的 CSS 父链会连回所属控件，
     *  .custom-bg 的浅色主题字（tx*）串进弹层后，白底固定色弹层上就是白底白字、完全看不清。
     *  内联样式优先级最高：弹层 cell 一律强制固定深色文字；
     *  收起时显示的按钮 cell（setButtonCell）不在此列，保持主题字色。 */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void hardenComboPopup(ComboBox<?> cb) {
        if (Boolean.TRUE.equals(cb.getProperties().get("yhclComboPopupHardened"))) return;   // 只加固一次
        cb.getProperties().put("yhclComboPopupHardened", Boolean.TRUE);
        ComboBox raw = (ComboBox) cb;
        javafx.util.Callback old = raw.getCellFactory();
        raw.setCellFactory(lv -> {
            ListCell c = old != null ? (ListCell) old.call(lv) : new ListCell() {
                @Override
                protected void updateItem(Object item, boolean empty) {
                    super.updateItem(item, empty);
                    setText(empty || item == null ? null : item.toString());
                }
            };
            c.setStyle("-fx-text-fill: #22333b;");
            return c;
        });
    }

    /* ==================== 版本设置（每个版本单独设置） ==================== */

    /** 标签 + 控件的一行 */
    private HBox vsRow(String name, Control c) {
        Label l = new Label(name);
        l.setMinWidth(140);
        HBox b = new HBox(12, l, c);
        b.setAlignment(Pos.CENTER_LEFT);
        if (c instanceof Region r) HBox.setHgrow(r, Priority.ALWAYS);
        return b;
    }

    private VBox buildVerSettings() {
        Button back = new Button("← 返回首页");
        back.getStyleClass().add("ghost-btn");
        back.setOnAction(e -> showPage(homePage, "首页"));
        Label title = new Label("版本设置");
        title.getStyleClass().add("h2");
        HBox head = new HBox(12, back, title);
        head.setAlignment(Pos.CENTER_LEFT);
        Label subtitle = new Label("为每个版本单独设置；留空或「跟随全局设置」表示使用全局配置");
        subtitle.getStyleClass().addAll("muted", "small");

        // 不再单独选版本：直接使用「版本选择」页选中的版本；没选到就只显示提示
        vsNoVer = new Label("未扫描到可用版本：请先在首页「版本选择」里选择一个版本，或到「下载」页安装");
        vsNoVer.getStyleClass().addAll("muted");
        vsNoVer.setWrapText(true);

        /* ---- 启动选项 ---- */
        vsIsolation = new ComboBox<>();
        vsIsolation.getItems().addAll("跟随全局设置", "开启", "关闭");
        vsIsolation.getStyleClass().add("dark-combo");
        vsIsolation.setMaxWidth(Double.MAX_VALUE);

        vsJava = new ComboBox<>();
        vsJava.getItems().add("自动选择");
        String foundJava = MinecraftService.findJava();
        if (foundJava != null && !foundJava.isBlank()) vsJava.getItems().add(foundJava);
        vsJava.setEditable(true);
        vsJava.getStyleClass().add("dark-combo");
        vsJava.setMaxWidth(Double.MAX_VALUE);
        vsJavaHint = new Label("");
        vsJavaHint.getStyleClass().addAll("muted", "small");
        vsJavaHint.setStyle("-fx-text-fill: #7ec2c0;");

        VBox launchCard = new VBox(10,
                new Label("启动选项"),
                vsRow("版本隔离", vsIsolation),
                vsRow("Java", vsJava),
                vsJavaHint);
        launchCard.getStyleClass().add("card");
        ((Label) launchCard.getChildren().getFirst()).getStyleClass().add("bold");

        /* ---- 内存分配（PCL2 风格：单选行 + 自定义行内嵌滑块 + 双数值 + 双色进度条） ---- */
        ToggleGroup memG = new ToggleGroup();
        vsMemGlobal = memRadioBtn("跟随全局设置", memG, true);
        vsMemAuto = memRadioBtn("自动配置", memG, false);
        vsMemCustom = memRadioBtn("自定义", memG, false);
        memG.selectedToggleProperty().addListener((o, ov, nv) -> {
            if (nv == null) { ov.setSelected(true); return; }
            vsMemSlider.setDisable(nv != vsMemCustom);
            applyVerSetting();
        });

        vsMemSlider = new Slider(minMemMB, maxMemMB, Math.min(maxMemMB, Math.max(minMemMB, 4096)));
        vsMemSlider.setBlockIncrement(256);
        vsMemSlider.setMaxWidth(Double.MAX_VALUE);
        vsMemSlider.setDisable(true);
        Rectangle vsClip = new Rectangle();
        vsClip.widthProperty().bind(vsMemSlider.widthProperty());
        vsClip.heightProperty().bind(vsMemSlider.heightProperty());
        vsMemSlider.setClip(vsClip);
        vsMemSlider.valueProperty().addListener((o, a, b) -> applyVerSetting());

        HBox memCustomRow = new HBox(14, vsMemCustom);
        HBox.setHgrow(vsMemSlider, Priority.ALWAYS);
        memCustomRow.getChildren().add(vsMemSlider);
        memCustomRow.setAlignment(Pos.CENTER_LEFT);

        vsMemOpt = new ComboBox<>();
        vsMemOpt.getItems().addAll("跟随全局设置", "开启", "关闭");
        vsMemOpt.getStyleClass().add("dark-combo");
        vsMemOpt.setMaxWidth(Double.MAX_VALUE);

        vsMemAutoNote = new Label("");
        vsMemAutoNote.getStyleClass().addAll("muted-2", "small");
        vsMemAutoNote.setWrapText(true);

        // 底部双数值：小标签在上、大字号值在下（已使用内存 | 游戏分配）
        Label vsMemUsedCap = new Label("已使用内存");
        vsMemUsedCap.getStyleClass().addAll("muted", "small");
        vsMemUsed = new Label("");
        vsMemUsed.getStyleClass().add("mem-value");
        VBox memUsedCol = new VBox(3, vsMemUsedCap, vsMemUsed);

        Label vsMemAllocCap = new Label("游戏分配");
        vsMemAllocCap.getStyleClass().addAll("muted", "small");
        vsMemAlloc = new Label("");
        vsMemAlloc.getStyleClass().addAll("mem-value", "accent-text");
        VBox memAllocCol = new VBox(3, vsMemAllocCap, vsMemAlloc);
        memAllocCol.setAlignment(Pos.CENTER_RIGHT);
        HBox.setHgrow(memUsedCol, Priority.ALWAYS);

        HBox memValues = new HBox(30, memUsedCol, memAllocCol);
        memValues.setAlignment(Pos.CENTER_LEFT);

        // 双色进度条：浅色段 = 已用 + 游戏分配（底层），深色段 = 已用（上层）
        vsMemAllocBar = new ProgressBar(0);
        vsMemAllocBar.getStyleClass().add("progress-alloc");
        vsMemAllocBar.setMaxWidth(Double.MAX_VALUE);
        vsMemBar = new ProgressBar(0);
        vsMemBar.getStyleClass().add("progress-used");
        vsMemBar.setMaxWidth(Double.MAX_VALUE);
        StackPane memBarStack = new StackPane(vsMemAllocBar, vsMemBar);
        memBarStack.setPrefHeight(10);

        VBox memCard = new VBox(10,
                new Label("内存分配"),
                vsMemGlobal,
                vsMemAuto,
                memCustomRow,
                vsRow("启动游戏前进行内存优化", vsMemOpt),
                vsMemAutoNote,
                memValues,
                memBarStack);
        memCard.getStyleClass().add("card");
        ((Label) memCard.getChildren().getFirst()).getStyleClass().add("bold");

        /* ---- 服务器 ---- */
        vsLogin = new ComboBox<>();
        vsLogin.getItems().addAll("正版登录或离线登录", "仅正版登录", "仅离线登录",
                "第三方登录（Authlib Injector / LittleSkin）");
        vsLogin.getStyleClass().add("dark-combo");
        vsLogin.setMaxWidth(Double.MAX_VALUE);

        vsServer = new TextField();
        vsServer.setPromptText("例如 mc.example.com:25565，留空不自动进入");
        vsServer.getStyleClass().add("dark-box");

        Button yggdrBtn = new Button("第三方登录…");
        yggdrBtn.getStyleClass().add("ghost-btn");
        yggdrBtn.setOnAction(e -> onYggdrLogin());
        yggdrNote = new Label("未登录第三方账户");
        yggdrNote.getStyleClass().addAll("muted", "small");
        yggdrNote.setWrapText(true);

        VBox serverCard = new VBox(10,
                new Label("服务器"),
                vsRow("登录方式", vsLogin),
                vsRow("第三方登录", yggdrBtn),
                yggdrNote,
                vsRow("自动进入服务器", vsServer));
        serverCard.getStyleClass().add("card");
        ((Label) serverCard.getChildren().getFirst()).getStyleClass().add("bold");

        /* ---- 高级选项（默认折叠） ---- */
        vsJvm = new TextField();
        vsJvm.setPromptText("留空使用全局 JVM 参数，如 -Dfoo=bar -XX:+UseG1GC");
        vsJvm.getStyleClass().add("dark-box");
        vsEnv = new TextField();
        vsEnv.setPromptText("留空不设置；格式：KEY=值 KEY2=值2");
        vsEnv.getStyleClass().add("dark-box");
        TitledPane adv = new TitledPane("高级选项",
                new VBox(10, vsRow("JVM 参数", vsJvm), vsRow("环境变量", vsEnv)));
        adv.setExpanded(false);

        /* ---- Mod 管理（管理当前选中版本实际生效的 mods 目录） ---- */
        Label modTitle = new Label("Mod 管理");
        modTitle.getStyleClass().add("bold");
        modDirLabel = new Label("");
        modDirLabel.getStyleClass().addAll("muted", "small");
        modDirLabel.setWrapText(true);
        modList = new ListView<>();
        modList.setPlaceholder(new Label("mods 文件夹是空的：点「添加 Mod」，或把 .jar / .mrpack 整合包直接拖进窗口"));
        modList.setPrefHeight(220);
        modList.setCellFactory(lv -> new ListCell<>() {
            private final CheckBox cb = new CheckBox();
            private final Label name = new Label();
            private final HBox box = new HBox(10, cb, name);
            {
                box.setAlignment(Pos.CENTER_LEFT);
                cb.setOnAction(e -> {
                    MinecraftService.ModEntry m = getItem();
                    if (m == null) return;
                    try {
                        mc.setModEnabled(m.fileName(), cb.isSelected(), effectiveModsDir());
                        log((cb.isSelected() ? "已启用 mod：" : "已禁用 mod：") + m.fileName());
                        modStatus.setText("");
                    } catch (Exception ex) {
                        modStatus.setText("操作失败：" + ex.getMessage());
                    }
                    refreshMods();
                });
            }
            @Override protected void updateItem(MinecraftService.ModEntry m, boolean empty) {
                super.updateItem(m, empty);
                if (empty || m == null) { setText(null); setGraphic(null); return; }
                setText(null);
                cb.setSelected(m.enabled());
                name.setText(m.fileName() + "（" + fmtSize(m.size()) + (m.enabled() ? "" : " · 已禁用") + "）");
                setGraphic(box);
            }
        });
        Button addBtn = new Button("添加 Mod…");
        addBtn.getStyleClass().add("accent-btn");
        addBtn.setOnAction(e -> onAddMod());
        Button toggleBtn = new Button("启用 / 禁用");
        toggleBtn.getStyleClass().add("ghost-btn");
        toggleBtn.setOnAction(e -> onToggleMod());
        Button delBtn = new Button("删除选中");
        delBtn.getStyleClass().add("ghost-btn");
        delBtn.setOnAction(e -> onDeleteMod());
        Button openBtn = new Button("打开 mods 文件夹");
        openBtn.getStyleClass().add("ghost-btn");
        openBtn.setOnAction(e -> {
            try {
                Files.createDirectories(effectiveModsDir());
                Desktop.getDesktop().open(effectiveModsDir().toFile());
            } catch (Exception ignored) { }
        });
        Button updBtn = new Button("检查更新");
        updBtn.getStyleClass().add("ghost-btn");
        updBtn.setOnAction(e -> onCheckModUpdates());
        modUpdAllBtn = new Button("全部更新");
        modUpdAllBtn.getStyleClass().add("ghost-btn");
        modUpdAllBtn.setDisable(true);
        modUpdAllBtn.setOnAction(e -> onModUpdateAll());
        Button checkBtn = new Button("模组体检");
        checkBtn.getStyleClass().add("ghost-btn");
        checkBtn.setOnAction(e -> onModCheck());
        HBox modActions = new HBox(10, addBtn, toggleBtn, delBtn, openBtn, updBtn, modUpdAllBtn, checkBtn);
        modActions.setAlignment(Pos.CENTER_LEFT);
        modStatus = new Label("");
        modStatus.getStyleClass().addAll("muted", "small");
        VBox modCard = new VBox(10, modTitle, modDirLabel, modList, modActions, modStatus);
        modCard.getStyleClass().add("card");

        /* ---- 资源包管理（读写 options.txt 的 resourcePacks，实现启用与排序） ---- */
        Label rpTitle = new Label("资源包管理");
        rpTitle.getStyleClass().add("bold");
        resPackDirLabel = new Label("");
        resPackDirLabel.getStyleClass().addAll("muted", "small");
        resPackDirLabel.setWrapText(true);
        resPackList = new ListView<>();
        resPackList.setPrefHeight(180);
        resPackList.setPlaceholder(new Label("resourcepacks 文件夹是空的：到「下载」页下载材质包，或把 zip 拖进窗口"));
        resPackList.setCellFactory(lv -> new ListCell<>() {
            private final CheckBox cb = new CheckBox();
            private final Label lb = new Label();
            private final HBox box = new HBox(10, cb, lb);
            {
                box.setAlignment(Pos.CENTER_LEFT);
                cb.setOnAction(e -> {
                    ResPackInfo p = getItem();
                    if (p != null) setResPackEnabled(p, cb.isSelected());
                });
            }
            @Override protected void updateItem(ResPackInfo p, boolean empty) {
                super.updateItem(p, empty);
                if (empty || p == null) { setText(null); setGraphic(null); return; }
                setText(null);
                cb.setSelected(p.enabled());
                lb.setText(p.name() + (p.enabled() ? "（已启用）" : "（未启用）"));
                setGraphic(box);
            }
        });
        Button rpUp = new Button("上移");
        rpUp.getStyleClass().add("ghost-btn");
        rpUp.setOnAction(e -> moveResPack(-1));
        Button rpDown = new Button("下移");
        rpDown.getStyleClass().add("ghost-btn");
        rpDown.setOnAction(e -> moveResPack(1));
        Button rpRefreshBtn = new Button("刷新");
        rpRefreshBtn.getStyleClass().add("ghost-btn");
        rpRefreshBtn.setOnAction(e -> refreshResourcePacks());
        Button rpOpen = new Button("打开 resourcepacks 文件夹");
        rpOpen.getStyleClass().add("ghost-btn");
        rpOpen.setOnAction(e -> {
            try {
                Path d = resPackDirFor(currentVersionId());
                Files.createDirectories(d);
                Desktop.getDesktop().open(d.toFile());
            } catch (Exception ex) {
                showToast("打开目录失败：" + ex.getMessage(), true);
            }
        });
        HBox rpActions = new HBox(10, rpUp, rpDown, rpRefreshBtn, rpOpen);
        rpActions.setAlignment(Pos.CENTER_LEFT);
        resPackStatus = new Label("");
        resPackStatus.getStyleClass().addAll("muted", "small");
        VBox resPackCard = new VBox(10, rpTitle, resPackDirLabel, resPackList, rpActions, resPackStatus);
        resPackCard.getStyleClass().add("card");

        /* ---- 跳转全局设置 ---- */
        Button globalBtn = new Button("→ 全局设置");
        globalBtn.getStyleClass().add("ghost-btn");
        globalBtn.setOnAction(e -> showPage(settingsPage, "设置"));

        /* ---- 监听改动立即保存 ---- */
        vsIsolation.valueProperty().addListener((o, a, b) -> applyVerSetting());
        vsMemOpt.valueProperty().addListener((o, a, b) -> applyVerSetting());
        vsLogin.valueProperty().addListener((o, a, b) -> applyVerSetting());
        vsServer.textProperty().addListener((o, a, b) -> applyVerSetting());
        vsJvm.textProperty().addListener((o, a, b) -> applyVerSetting());
        vsEnv.textProperty().addListener((o, a, b) -> applyVerSetting());
        vsJava.valueProperty().addListener((o, a, b) -> applyVerSetting());
        vsJava.getEditor().textProperty().addListener((o, a, b) -> applyVerSetting());

        /* ---- 维护：修复游戏文件（PCL2 同款，复用 prepare 校验+补下链路） ---- */
        vsRepairBtn = new Button("修复游戏文件");
        vsRepairBtn.getStyleClass().add("accent-btn");
        vsRepairBtn.setOnAction(e -> onRepairVersion());
        Label repairTip = new Label("全量校验当前版本的游戏本体、依赖库与资源（SHA1），缺失或损坏的文件自动重新下载；不动存档、Mod 与设置");
        repairTip.getStyleClass().addAll("muted", "small");
        repairTip.setWrapText(true);
        vsRepairStatus = new Label("");
        vsRepairStatus.getStyleClass().addAll("muted", "small");
        vsRepairStatus.setWrapText(true);
        VBox repairCard = new VBox(10, new Label("维护"), repairTip, vsRepairBtn, vsRepairStatus);
        repairCard.getStyleClass().add("card");
        ((Label) repairCard.getChildren().getFirst()).getStyleClass().add("bold");

        vsContent = new VBox(14, launchCard, memCard, serverCard, adv, modCard, resPackCard, repairCard, globalBtn);
        VBox page = new VBox(14, head, subtitle, vsNoVer, vsContent);
        page.getStyleClass().addAll("panel", "ring");
        page.setPadding(new Insets(6));

        // 包一层 ScrollPane：内容超高时可滚动，支持鼠标滚轮上下翻页
                ScrollPane scroll = new ScrollPane(page);
        wrapScroll(scroll);

        VBox out = new VBox(scroll);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        return out;
    }

    /** 刷新版本设置页：有选中版本才显示设置内容，否则只显示提示 */
    private void refreshVerSettings() {
        if (vsContent == null || vsNoVer == null) return;
        String id = currentVersionId();
        boolean has = id != null && !id.isBlank();
        vsNoVer.setVisible(!has);
        vsNoVer.setManaged(!has);
        vsContent.setVisible(has);
        vsContent.setManaged(has);
        if (has) {
            loadVerSetting();
            refreshMods();
            refreshResourcePacks();
        }
    }

    /** 把某版本的设置加载到控件 */
    private void loadVerSetting() {
        String id = currentVersionId();
        if (id == null || id.isBlank()) return;
        vsLoading = true;
        try {
            VerSetting s = verSetting(id);
            vsIsolation.setValue("on".equals(s.isolation) ? "开启" : "off".equals(s.isolation) ? "关闭" : "跟随全局设置");
            vsJava.setValue(s.javaPath.isBlank() ? "自动选择" : s.javaPath);
            vsMemGlobal.setSelected("global".equals(s.memoryMode));
            vsMemAuto.setSelected("auto".equals(s.memoryMode));
            vsMemCustom.setSelected("custom".equals(s.memoryMode));
            if (!vsMemGlobal.isSelected() && !vsMemAuto.isSelected() && !vsMemCustom.isSelected())
                vsMemGlobal.setSelected(true);
            vsMemSlider.setDisable(!vsMemCustom.isSelected());
            vsMemSlider.setValue(Math.max(minMemMB, Math.min(maxMemMB, s.memoryMB <= 0 ? 4096 : s.memoryMB)));
            vsMemOpt.setValue("on".equals(s.memOptimize) ? "开启" : "off".equals(s.memOptimize) ? "关闭" : "跟随全局设置");
            vsLogin.setValue("online".equals(s.loginMode) ? "仅正版登录"
                    : "offline".equals(s.loginMode) ? "仅离线登录"
                    : "yggdr".equals(s.loginMode) ? "第三方登录（Authlib Injector / LittleSkin）"
                    : "正版登录或离线登录");
            vsServer.setText(s.serverIp);
            vsJvm.setText(s.jvmArgs);
            vsEnv.setText(s.envVars);
            updateVsJavaHint();
            updateVsMemLabels();
        } finally {
            vsLoading = false;
        }
    }

    /** 控件当前值写回设置对象并保存 */
    private void applyVerSetting() {
        String curId = currentVersionId();
        if (vsLoading || curId == null || curId.isBlank()) return;
        VerSetting s = verSetting(curId);
        s.isolation = vsCombo3(vsIsolation, "开启", "关闭", "on", "off", "global");
        String jv = vsJava.getValue() == null ? "" : vsJava.getValue().trim();
        s.javaPath = jv.isBlank() || "自动选择".equals(jv) ? "" : jv;
        s.memoryMode = vsMemCustom.isSelected() ? "custom" : vsMemAuto.isSelected() ? "auto" : "global";
        s.memoryMB = (int) vsMemSlider.getValue();
        s.memOptimize = vsCombo3(vsMemOpt, "开启", "关闭", "on", "off", "global");
        String lv = vsLogin.getValue();
        s.loginMode = "仅正版登录".equals(lv) ? "online"
                : "仅离线登录".equals(lv) ? "offline"
                : "第三方登录（Authlib Injector / LittleSkin）".equals(lv) ? "yggdr" : "both";
        s.serverIp = vsText(vsServer);
        s.jvmArgs = vsText(vsJvm);
        s.envVars = vsText(vsEnv);
        updateVsJavaHint();
        updateVsMemLabels();
        saveConfig();
    }

    private static String vsText(TextField f) {
        return f.getText() == null ? "" : f.getText().trim();
    }

    /** 三态下拉 → 内部值 */
    private static String vsCombo3(ComboBox<String> box, String v1, String v2, String r1, String r2, String r0) {
        String v = box.getValue();
        if (v1.equals(v)) return r1;
        if (v2.equals(v)) return r2;
        return r0;
    }

    private void updateVsJavaHint() {
        String j = vsJava.getValue() == null ? "" : vsJava.getValue().trim();
        if (j.isBlank() || "自动选择".equals(j)) {
            String fj = MinecraftService.findJava();
            vsJavaHint.setText("将会使用：" + (fj == null || fj.isBlank() ? "自动检测的 Java" : fj));
        } else {
            vsJavaHint.setText("将会使用：" + j);
        }
    }

    /** 已使用内存 / 游戏分配 显示（双数值 + 双色进度条） */
    private void updateVsMemLabels() {
        try {
            com.sun.management.OperatingSystemMXBean os =
                    (com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            long total = os.getTotalMemorySize(), free = os.getFreeMemorySize();
            long used = Math.max(0, total - free);
            vsMemUsed.setText(String.format("%.1f GB / %.1f GB",
                    used / 1073741824.0, total / 1073741824.0));
            StringBuilder autoNote = new StringBuilder();
            int auto = autoMemoryFor(currentVersionId(), autoNote);
            int alloc = vsMemCustom.isSelected() ? (int) vsMemSlider.getValue()
                    : vsMemAuto.isSelected() ? auto
                    : "custom".equals(globalMemMode) ? mc.memoryMB : auto;
            vsMemAlloc.setText(String.format("%.1f GB", alloc / 1024.0));
            double usedP = total == 0 ? 0 : (double) used / total;
            double withAllocP = total == 0 ? 0 : Math.min(1.0, (used + alloc * 1048576.0) / total);
            vsMemBar.setProgress(usedP);
            if (vsMemAllocBar != null) vsMemAllocBar.setProgress(Math.max(usedP, withAllocP));
            if (vsMemAutoNote != null) vsMemAutoNote.setText("自动配置估算：" + autoNote);
        } catch (Exception e) {
            vsMemUsed.setText("内存信息不可用");
            vsMemAlloc.setText("");
        }
    }

    /** 设置页内存卡：已使用内存 / 游戏分配 + 双色进度条 */
    private void updateGlMemLabels() {
        if (glMemUsed == null) return;
        try {
            com.sun.management.OperatingSystemMXBean os =
                    (com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            long total = os.getTotalMemorySize(), free = os.getFreeMemorySize();
            long used = Math.max(0, total - free);
            glMemUsed.setText(String.format("%.1f GB / %.1f GB",
                    used / 1073741824.0, total / 1073741824.0));
            int alloc = "custom".equals(globalMemMode) ? mc.memoryMB : autoMemoryFor(currentVersionId(), null);
            glMemAlloc.setText(String.format("%.1f GB", alloc / 1024.0));
            double usedP = total == 0 ? 0 : (double) used / total;
            double withAllocP = total == 0 ? 0 : Math.min(1.0, (used + alloc * 1048576.0) / total);
            glMemBar.setProgress(usedP);
            glMemAllocBar.setProgress(Math.max(usedP, withAllocP));
        } catch (Exception e) {
            glMemUsed.setText("内存信息不可用");
            glMemAlloc.setText("");
        }
    }

    /** 取某版本的设置对象（没有则创建默认） */
    private VerSetting verSetting(String id) {
        return verSettings.computeIfAbsent(id, k -> new VerSetting());
    }

    /** 给指定版本强制开启版本隔离（整合包安装后默认隔离，Mod / 存档独立目录），并持久化 */
    private void enableIsolationFor(String id) {
        if (id == null || id.isBlank()) return;
        verSetting(id).isolation = "on";
        saveConfig();
    }

    /* ==================== Mod 下载子页（Modrinth API） ==================== */

    private VBox buildModDownload() {
        /* ---- 搜索行（PCL2 风格：大搜索框 + 搜索按钮） ---- */
        modDlSearch = new TextField();
        modDlSearch.getStyleClass().add("dark-box");
        modDlSearch.setPromptText("搜索 Mod（中文/英文/拼音自动翻译），回车或点「搜索」；留空查看热门");
        modDlSearch.setOnAction(e -> onModSearch());

        Button searchBtn = new Button("搜索");
        searchBtn.getStyleClass().add("accent-btn");
        searchBtn.setPrefWidth(96);
        searchBtn.setOnAction(e -> onModSearch());

        HBox searchRow = new HBox(10, modDlSearch, searchBtn);
        searchRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(modDlSearch, Priority.ALWAYS);

        /* ---- 过滤 + 目标行（合并单行压缩头部：游戏版本 / 加载器 / 分类 / 排序 / 下载到） ---- */
        Label verCap = new Label("游戏版本");
        verCap.getStyleClass().addAll("muted", "small");
        modDlMcVersion = new ComboBox<>();
        modDlMcVersion.setPromptText("全部");
        modDlMcVersion.getItems().add("全部");
        modDlMcVersion.setValue("全部");
        modDlMcVersion.getStyleClass().addAll("dark-box", "filter-combo");
        modDlMcVersion.setEditable(false);   // 砍掉手动输入版本，只能从下拉选（点击也不会出现输入光标）
        modDlMcVersion.setPrefWidth(120);
        // 选中某个版本即按该版本过滤 Mod
        modDlMcVersion.valueProperty().addListener((o, a, b) -> {
            if (modDlVerQuiet) return;
            if (b != null && !"正在加载".equals(b) && modDlMcVersion.getItems().contains(b)) onModSearch();
        });
        // 版本清单在点击下载模块时自动获取（ensureMcVersionChoices），获取完成前下拉显示「正在加载」

        Label loaderCap = new Label("加载器");
        loaderCap.getStyleClass().addAll("muted", "small");
        modDlLoader = new ComboBox<>();
        modDlLoader.getItems().addAll("全部", "fabric", "forge", "neoforge");
        modDlLoader.setValue("全部");
        modDlLoader.getStyleClass().addAll("dark-box", "filter-combo");
        modDlLoader.setPrefWidth(120);
        modDlLoader.setMinWidth(Region.USE_PREF_SIZE);   // 不参与压缩，保证 "neoforge" 完整显示

        Label catCap = new Label("分类");
        catCap.getStyleClass().addAll("muted", "small");
        modDlCat = new ComboBox<>();
        modDlCat.getItems().add("全部");
        for (String[] row : MinecraftService.MOD_CATEGORIES) modDlCat.getItems().add(row[0]);
        modDlCat.setValue("全部");
        modDlCat.getStyleClass().addAll("dark-box", "filter-combo");
        modDlCat.setEditable(false);
        modDlCat.setPrefWidth(110);
        // 选中分类即回到第 1 页重新搜索（「全部」= 不过滤）
        modDlCat.valueProperty().addListener((o, a, b) -> {
            modDlCategory = categorySlug(b);
            modDlCurPage = 1;
            loadModPage();
        });

        Label sortCap = new Label("排序");
        sortCap.getStyleClass().addAll("muted", "small");
        modDlSort = new ComboBox<>();
        modDlSort.getItems().addAll("热度", "综合", "最近更新", "最多收藏");
        modDlSort.setValue("热度");
        modDlSort.getStyleClass().addAll("dark-box", "filter-combo");
        modDlSort.setPrefWidth(130);
        modDlSort.setMinWidth(Region.USE_PREF_SIZE);   // 不参与压缩，保证「最多收藏」等完整显示
        modDlSort.valueProperty().addListener((o, a, b) -> onModSearch());

        modDlTargetTip = new Label("下载到");
        modDlTargetTip.getStyleClass().addAll("muted", "small");
        modDlTargetVer = new ComboBox<>();
        modDlTargetVer.setPromptText("选择一个已安装版本");
        modDlTargetVer.getStyleClass().addAll("dark-box", "filter-combo");
        modDlTargetVer.setEditable(false);
        modDlTargetVer.setCellFactory(lv -> verIdCell());
        modDlTargetVer.setButtonCell(verIdCell());
        modDlTargetVer.setPrefWidth(185);

        modDlBrowseBtn = new Button("打开 mods 目录");
        modDlBrowseBtn.getStyleClass().add("ghost-btn");
        modDlBrowseBtn.setOnAction(e -> {
            try {
                String id = modDlTargetVer.getValue();
                Path dir = (id == null || "全部".equals(id))
                        ? mc.gameDir.resolve("mods")
                        : modsDirFor(id);
                Files.createDirectories(dir);
                Desktop.getDesktop().open(dir.toFile());
            } catch (Exception ex) { showToast("打开 mods 目录失败", true); }
        });

        modDlFilterRow = new HBox(8, verCap, modDlMcVersion, loaderCap, modDlLoader, catCap, modDlCat,
                sortCap, modDlSort, modDlTargetTip, modDlTargetVer, modDlBrowseBtn);
        modDlFilterRow.setAlignment(Pos.CENTER_LEFT);
        // 行内空间不足时优先压缩下拉框，标题文字和按钮不截断
        for (Label cap : new Label[] { verCap, loaderCap, catCap, sortCap, modDlTargetTip }) {
            cap.setMinWidth(Region.USE_PREF_SIZE);
        }
        modDlBrowseBtn.setMinWidth(Region.USE_PREF_SIZE);

        /* ---- 状态提示 ---- */
        modDlStatus = new Label("");
        modDlStatus.getStyleClass().addAll("muted", "small");

        /* ---- 结果卡片列表（与头部同在一个 ScrollPane 内滚动） ---- */
        modDlCards = new VBox(10);
        Label placeholder = new Label("按回车或点「搜索」开始查找 Mod（首次自动加载热门）");
        placeholder.getStyleClass().addAll("muted", "small");
        modDlCards.getChildren().add(placeholder);

        /* ---- 分页栏：上一页 + 页码 + 下一页，点页码即重新加载对应页 ---- */
        modDlPageBar = new HBox(6);
        modDlPageBar.setAlignment(Pos.CENTER);

        modDlListContent = new VBox(10, searchRow, modDlFilterRow, modDlStatus, modDlCards, modDlPageBar);
        modDlScroll = new ScrollPane(modDlListContent);
        modDlScroll.setFitToWidth(true);
                modDlScroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        makeScrollbarAutoHide(modDlScroll);

        trackGlassScroll(modDlScroll);


        VBox panel = new VBox(modDlScroll);
        panel.getStyleClass().add("panel");
        VBox.setVgrow(modDlScroll, Priority.ALWAYS);
        VBox.setVgrow(panel, Priority.ALWAYS);
        return panel;
    }

    /* ==================== 下载子模块：整合包 / 光影 / 材质包 ==================== */

    /** 整合包/光影/材质包子模块的状态与控件（三页共用一套构建逻辑，kind 区分搜索类型与安装目录） */
    private static final class PackDl {
        final String kind;      // Modrinth project_type：modpack | shader | resourcepack | datapack
        final String label;     // 展示名：整合包 / 光影 / 材质包 / 数据包
        final String dirName;   // 安装目录名（shaderpacks / resourcepacks）；null = 整合包（安装成版本）
        VBox page;
        TextField search;
        ComboBox<String> mcVer, sort, targetVer;
        Label status;
        VBox cards, listContent;
        HBox pageBar, filterRow;
        ScrollPane scroll;
        List<Node> targetNodes = List.of();   // 「下载到」控件组（进二级页时临时搬走）
        final Map<String, Path> worlds = new LinkedHashMap<>();   // 数据包：存档显示名 → 存档目录
        int curPage = 1;
        long total, seq;
        boolean verQuiet;
        PackDl(String kind, String label, String dirName) {
            this.kind = kind;
            this.label = label;
            this.dirName = dirName;
        }
    }

    /** 按 kind 取子模块状态 */
    private PackDl packFor(String kind) {
        return switch (kind) {
            case "shader" -> packShader;
            case "resourcepack" -> packRes;
            case "datapack" -> packData;
            default -> packModpack;
        };
    }

    /** 切到整合包/光影/材质包子模块：首次进入自动拉取热门列表 */
    private void switchDownloadHubPack(String which) {
        PackDl st = packFor(which);
        downloadHubContentHolder.getChildren().setAll(st.page);
        animateIn(st.page);
        setCrumb("下载 / " + st.label + "下载");
        syncMcLoading();   // 切子页：上一子页的加载动画隐藏，当前子页的在等任务继续显示
        ensureMcVersionChoices();
        applyMcVerChoices(mcVerIds);
        if ("datapack".equals(st.kind)) refreshDatapackWorlds(st);   // 数据包要选存档
        Platform.runLater(() -> loadPackPage(st));   // 点开子模块就自动检索（与 Mod 下载页一致）
    }

    /** 把游戏版本清单填进整合包/光影/材质包的版本下拉（保留用户当前值） */
    private void applyMcVerChoices(List<String> ids) {
        if (ids == null || ids.isEmpty()) return;
        for (PackDl st : new PackDl[] { packModpack, packShader, packRes, packData }) {
            if (st == null || st.mcVer == null) continue;
            st.verQuiet = true;
            String cur = st.mcVer.getValue();
            st.mcVer.getItems().setAll(ids);
            if (ids.size() > 1 && cur != null && !cur.isBlank() && !"正在加载".equals(cur)) st.mcVer.setValue(cur);
            else st.mcVer.setValue("全部");
            st.verQuiet = false;
        }
    }

    /** 数据包下载页：扫描全部存档（全局 + 各版本 saves），填充「下载到存档」下拉 */
    private void refreshDatapackWorlds(PackDl st) {
        Map<String, Path> worlds = new LinkedHashMap<>();
        Path global = mc.gameDir.resolve("saves");
        for (Path root : savesDirs()) {
            File[] fs = root.toFile().listFiles();
            if (fs == null) continue;
            for (File w : fs) {
                if (!w.isDirectory() || !new File(w, "level.dat").isFile()) continue;
                String group = root.equals(global) ? "全局"
                        : (root.getParent() != null ? root.getParent().getFileName().toString() : "");
                String label = group + " / " + w.getName();
                String key = label;
                int n = 2;
                while (worlds.containsKey(key)) key = label + " (" + (n++) + ")";
                worlds.put(key, w.toPath());
            }
        }
        st.worlds.clear();
        st.worlds.putAll(worlds);
        String keep = st.targetVer.getValue();
        st.targetVer.getItems().setAll(worlds.keySet());
        if (keep != null && worlds.containsKey(keep)) st.targetVer.setValue(keep);
        else if (!worlds.isEmpty()) st.targetVer.setValue(worlds.keySet().iterator().next());
        else st.targetVer.setPromptText("没有存档，请先创建存档");
    }

    /** 整合包/光影/材质包子模块页：搜索 + 版本/排序过滤 + 结果卡片 + 分页 */
    private VBox buildPackDownload(PackDl st) {
        /* ---- 搜索行 ---- */
        st.search = new TextField();
        st.search.getStyleClass().add("dark-box");
        st.search.setPromptText("搜索" + st.label + "（中文/英文/拼音自动翻译），回车或点「搜索」；留空查看热门");
        st.search.setOnAction(e -> onPackSearch(st));

        Button searchBtn = new Button("搜索");
        searchBtn.getStyleClass().add("accent-btn");
        searchBtn.setPrefWidth(96);
        searchBtn.setOnAction(e -> onPackSearch(st));

        HBox searchRow = new HBox(10, st.search, searchBtn);
        searchRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(st.search, Priority.ALWAYS);

        /* ---- 过滤 + 目标行 ---- */
        Label verCap = new Label("游戏版本");
        verCap.getStyleClass().addAll("muted", "small");
        verCap.setMinWidth(Region.USE_PREF_SIZE);
        st.mcVer = new ComboBox<>();
        st.mcVer.setPromptText("全部");
        st.mcVer.getItems().add("全部");
        st.mcVer.setValue("全部");
        st.mcVer.getStyleClass().addAll("dark-box", "filter-combo");
        st.mcVer.setEditable(false);
        st.mcVer.setPrefWidth(120);
        st.mcVer.valueProperty().addListener((o, a, b) -> {
            if (st.verQuiet) return;
            if (b != null && !"正在加载".equals(b) && st.mcVer.getItems().contains(b)) onPackSearch(st);
        });

        Label sortCap = new Label("排序");
        sortCap.getStyleClass().addAll("muted", "small");
        sortCap.setMinWidth(Region.USE_PREF_SIZE);
        st.sort = new ComboBox<>();
        st.sort.getItems().addAll("热度", "综合", "最近更新", "最多收藏");
        st.sort.setValue("热度");
        st.sort.getStyleClass().addAll("dark-box", "filter-combo");
        st.sort.setPrefWidth(130);
        st.sort.setMinWidth(Region.USE_PREF_SIZE);
        st.sort.valueProperty().addListener((o, a, b) -> onPackSearch(st));

        if ("datapack".equals(st.kind)) {
            Label targetTip = new Label("下载到存档");
            targetTip.getStyleClass().addAll("muted", "small");
            targetTip.setMinWidth(Region.USE_PREF_SIZE);
            st.targetVer = new ComboBox<>();
            st.targetVer.setPromptText("没有存档，请先创建存档");
            st.targetVer.getStyleClass().addAll("dark-box", "filter-combo");
            st.targetVer.setEditable(false);
            st.targetVer.setPrefWidth(230);
            Button browseBtn = new Button("打开数据包目录");
            browseBtn.getStyleClass().add("ghost-btn");
            browseBtn.setMinWidth(Region.USE_PREF_SIZE);
            browseBtn.setOnAction(e -> {
                try {
                    Path w = st.worlds.get(st.targetVer.getValue());
                    Path dir = w != null ? w.resolve("datapacks") : mc.gameDir.resolve("saves");
                    Files.createDirectories(dir);
                    Desktop.getDesktop().open(dir.toFile());
                } catch (Exception ex) {
                    showToast("打开目录失败", true);
                }
            });
            st.filterRow = new HBox(8, verCap, st.mcVer, sortCap, st.sort, targetTip, st.targetVer, browseBtn);
            st.targetNodes = List.of(targetTip, st.targetVer, browseBtn);
        } else if (st.dirName != null) {
            Label targetTip = new Label("下载到");
            targetTip.getStyleClass().addAll("muted", "small");
            targetTip.setMinWidth(Region.USE_PREF_SIZE);
            st.targetVer = new ComboBox<>();
            st.targetVer.setPromptText("选择一个已安装版本");
            st.targetVer.getStyleClass().addAll("dark-box", "filter-combo");
            st.targetVer.setEditable(false);
            st.targetVer.setCellFactory(lv -> verIdCell());
            st.targetVer.setButtonCell(verIdCell());
            st.targetVer.setPrefWidth(185);
            Button browseBtn = new Button("打开" + st.label + "目录");
            browseBtn.getStyleClass().add("ghost-btn");
            browseBtn.setMinWidth(Region.USE_PREF_SIZE);
            browseBtn.setOnAction(e -> {
                try {
                    Path dir = packsDirFor(st.dirName, st.targetVer.getValue());
                    Files.createDirectories(dir);
                    Desktop.getDesktop().open(dir.toFile());
                } catch (Exception ex) {
                    showToast("打开目录失败", true);
                }
            });
            st.filterRow = new HBox(8, verCap, st.mcVer, sortCap, st.sort, targetTip, st.targetVer, browseBtn);
            st.targetNodes = List.of(targetTip, st.targetVer, browseBtn);
        } else {
            st.filterRow = new HBox(8, verCap, st.mcVer, sortCap, st.sort);
        }
        st.filterRow.setAlignment(Pos.CENTER_LEFT);

        /* ---- 状态 + 结果卡片 + 分页 ---- */
        st.status = new Label("点「搜索」开始查找" + st.label + "（首次自动加载热门）");
        st.status.getStyleClass().addAll("muted", "small");

        st.cards = new VBox(10);
        Label placeholder = new Label("按回车或点「搜索」开始查找" + st.label);
        placeholder.getStyleClass().addAll("muted", "small");
        st.cards.getChildren().add(placeholder);

        st.pageBar = new HBox(6);
        st.pageBar.setAlignment(Pos.CENTER);

        st.listContent = new VBox(10, searchRow, st.filterRow, st.status, st.cards, st.pageBar);
        st.scroll = new ScrollPane(st.listContent);
        st.scroll.setFitToWidth(true);
        st.scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        makeScrollbarAutoHide(st.scroll);
        trackGlassScroll(st.scroll);

        VBox panel = new VBox(st.scroll);
        panel.getStyleClass().add("panel");
        VBox.setVgrow(st.scroll, Priority.ALWAYS);
        VBox.setVgrow(panel, Priority.ALWAYS);
        return panel;
    }

    /** 子模块搜索按钮回调：回到第 1 页重新搜索 */
    private void onPackSearch(PackDl st) {
        st.curPage = 1;
        loadPackPage(st);
    }

    /** 加载第 st.curPage 页列表（每页 MOD_PAGE_SIZE 个，翻页时重新请求 API） */
    private void loadPackPage(PackDl st) {
        String q = st.search == null ? "" : st.search.getText();
        String mcVer = st.mcVer == null ? "" : st.mcVer.getValue();
        if (mcVer != null && (mcVer.isBlank() || "全部".equals(mcVer) || "正在加载".equals(mcVer))) mcVer = null;
        String sort = st.sort == null ? "" : st.sort.getValue();
        String rawQ = q == null ? "" : q.trim();
        boolean searching = !rawQ.isBlank();
        // 搜索时不用热度排序：按名称与搜索词的接近度排序（API 取回按 relevance，页内再按名称接近度重排）
        String index = searching ? "relevance"
                : "热度".equals(sort) ? "downloads"
                : "最近更新".equals(sort) ? "updated"
                : "最多收藏".equals(sort) ? "follows" : "relevance";

        long seq = ++st.seq;
        st.status.setText("正在加载第 " + st.curPage + " 页…");
        st.status.setStyle("-fx-text-fill: #9eb4be;");
        int offset = (st.curPage - 1) * MOD_PAGE_SIZE;
        // 新一次检索：先清空旧结果与分页，立刻重放加载动画
        st.cards.getChildren().clear();
        st.pageBar.getChildren().clear();
        showMcLoading(true, st.page, st.scroll);
        final String fVer = mcVer, fIndex = index;
        if (!searching) {
            runPackSearch(st, seq, rawQ, List.of(""), "", fVer, fIndex, offset);
            return;
        }
        // 中文/英文/拼音先自动翻译，再用译文搜索（译文与原文都查，结果合并去重）
        st.status.setText("正在翻译并搜索…");
        SearchI18n.planAsync(rawQ).whenComplete((plan, ex) -> Platform.runLater(() -> {
            if (seq != st.seq) return;   // 已发起新搜索/翻页，丢弃过期翻译
            SearchI18n.Plan p = plan != null ? plan : new SearchI18n.Plan(List.of(rawQ), "");
            runPackSearch(st, seq, rawQ, p.queries(), p.note(), fVer, fIndex, offset);
        }));
    }

    /** 真正发起（可能多查询的）整合包/光影/材质包搜索并渲染结果 */
    private void runPackSearch(PackDl st, long seq, String rawQ, List<String> queries, String note,
                               String mcVer, String index, int offset) {
        runPackSearch(st, seq, rawQ, queries, note, mcVer, index, offset, false);
    }

    /** retried=true 表示这是自动重试的一次；仍失败才把真实原因显示出来 */
    private void runPackSearch(PackDl st, long seq, String rawQ, List<String> queries, String note,
                               String mcVer, String index, int offset, boolean retried) {
        boolean searching = !rawQ.isBlank();
        List<CompletableFuture<MinecraftService.ModSearchPage>> futures = new ArrayList<>();
        // 保留第一条真实异常：双源（Modrinth / CurseForge）都失败时用它说明原因，而不是只显示「搜索失败」
        java.util.concurrent.atomic.AtomicReference<Throwable> firstErr = new java.util.concurrent.atomic.AtomicReference<>();
        for (String t : queries)
            futures.add(mc.searchPacksPage(t, mcVer, st.kind, index, offset, MOD_PAGE_SIZE)
                    .exceptionally(e -> { firstErr.compareAndSet(null, e); return null; }));
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).whenComplete((v, ex) ->
            Platform.runLater(() -> {
                if (seq != st.seq) return;    // 已发起新搜索/翻页，丢弃过期响应（动画交给最新请求收）
                List<MinecraftService.ModSearchPage> pages = new ArrayList<>();
                for (CompletableFuture<MinecraftService.ModSearchPage> f : futures) pages.add(f.getNow(null));
                MinecraftService.ModSearchPage page = mergeSearchPages(queries, pages);
                if (page == null && !retried) {
                    // 搜索源偶发抖动（DNS 慢/连接超时）：先自动重试一次，避免直接报错
                    st.status.setText("搜索失败，正在重试…");
                    PauseTransition again = new PauseTransition(Duration.millis(800));
                    again.setOnFinished(e -> {
                        if (seq == st.seq) runPackSearch(st, seq, rawQ, queries, note, mcVer, index, offset, true);
                    });
                    again.play();
                    return;
                }
                showMcLoading(false, st.page);   // 数据已返回：先收动画，再铺内容
                if (page == null) {
                    Throwable c = firstErr.get();
                    Throwable real = c != null && c.getCause() != null ? c.getCause() : c;
                    String msg = real == null ? "网络请求失败"
                            : (real.getMessage() == null ? real.getClass().getSimpleName() : real.getMessage());
                    st.status.setText("搜索失败：" + msg);
                    st.status.setStyle("-fx-text-fill: #ff8a7a;");
                    setPackPlaceholder(st, "搜索失败，请点「搜索」重试");
                    st.pageBar.getChildren().clear();
                    log("搜索" + st.label + "失败：" + msg);
                    return;
                }
                st.total = page.totalHits();
                List<MinecraftService.ModSearchResult> list = page.items();
                if (searching) list = sortByTitleMatch(queries, list);   // 搜索时按名称与搜索词的接近度排序（近的在前）
                if (list.isEmpty()) {
                    setPackPlaceholder(st, st.curPage > 1 ? "这一页没有内容，点上一页返回" : "没有找到匹配的" + st.label);
                } else {
                    st.cards.getChildren().clear();
                    for (MinecraftService.ModSearchResult r : list) st.cards.getChildren().add(modCard(st.kind, r, () -> onPackOpenDetail(st, r)));
                    scheduleGlassApply();   // 新卡片套液态玻璃
                }
                buildPackPageBar(st);
                st.status.setText("共 " + fmtCount(st.total) + " 个" + st.label + " · 第 "
                        + st.curPage + " / " + packPageCount(st) + " 页"
                        + (note == null || note.isBlank() ? "" : " · 已翻译：" + note));
            }));
    }

    /** 总页数（搜索最多返回约 1 万个结果，钳一下避免请求越界的页） */
    private int packPageCount(PackDl st) {
        long n = (st.total + MOD_PAGE_SIZE - 1) / MOD_PAGE_SIZE;
        return (int) Math.max(1, Math.min(Math.max(n, st.curPage), 334));
    }

    /** 用一行灰字占位替换子模块卡片列表内容 */
    private void setPackPlaceholder(PackDl st, String text) {
        Label ph = new Label(text);
        ph.getStyleClass().addAll("muted", "small");
        st.cards.getChildren().setAll(ph);
    }

    /** 分页栏：上一页 + 页码（当前 ±2，首尾常驻，中间省略号）+ 下一页 */
    private void buildPackPageBar(PackDl st) {
        st.pageBar.getChildren().clear();
        if (st.total <= 0 && st.curPage <= 1) return;
        int pages = packPageCount(st);
        st.pageBar.getChildren().add(packPageBtn(st, "上一页", st.curPage - 1, st.curPage <= 1, false));

        java.util.TreeSet<Integer> shown = new java.util.TreeSet<>();
        shown.add(1);
        shown.add(pages);
        for (int p = st.curPage - 2; p <= st.curPage + 2; p++)
            if (p >= 1 && p <= pages) shown.add(p);
        int last = 0;
        for (int p : shown) {
            if (last != 0 && p > last + 1) {
                Label dots = new Label("…");
                dots.getStyleClass().addAll("muted", "small");
                st.pageBar.getChildren().add(dots);
            }
            st.pageBar.getChildren().add(packPageBtn(st, String.valueOf(p), p, false, p == st.curPage));
            last = p;
        }
        st.pageBar.getChildren().add(packPageBtn(st, "下一页", st.curPage + 1, st.curPage >= pages, false));
    }

    /** 子模块分页按钮：点击即重新加载对应页并回到列表顶部 */
    private Button packPageBtn(PackDl st, String text, int page, boolean disabled, boolean current) {
        Button b = new Button(text);
        b.getStyleClass().add(current ? "accent-btn" : "ghost-btn");
        b.setDisable(disabled);
        b.setOnAction(e -> {
            if (page == st.curPage) return;
            st.curPage = page;
            loadPackPage(st);
            st.scroll.setVvalue(0);
        });
        return b;
    }

    /** 单击卡片进入二级页：简介 + 版本列表，在版本行里挑版本下载 */
    private void onPackOpenDetail(PackDl st, MinecraftService.ModSearchResult item) {
        // 「下载到」控件搬到二级页（JavaFX 节点只有一个父容器，切换页面时挪动）
        if (!st.targetNodes.isEmpty()) st.filterRow.getChildren().removeAll(st.targetNodes);

        Button backBtn = new Button("← 返回列表");
        backBtn.getStyleClass().add("ghost-btn");
        backBtn.setOnAction(e -> {
            if (!st.targetNodes.isEmpty()) st.filterRow.getChildren().addAll(st.targetNodes);
            st.scroll.setContent(st.listContent);
            st.scroll.setVvalue(0);
            animateIn(st.listContent);
        });

        /* ---- 简介卡 ---- */
        ImageView icon = new ImageView();
        icon.setFitWidth(72);
        icon.setFitHeight(72);
        icon.setPreserveRatio(true);
        icon.setSmooth(true);
        Rectangle iconClip = new Rectangle(72, 72);
        iconClip.setArcWidth(20);
        iconClip.setArcHeight(20);
        icon.setClip(iconClip);
        icon.setOpacity(0.0);
        StackPane iconWrap = new StackPane(icon);
        iconWrap.setStyle("-fx-background-color: rgba(45,212,191,0.10); -fx-background-radius: 13;");
        iconWrap.setMinSize(72, 72);
        iconWrap.setMaxSize(72, 72);
        if (item.iconUrl() != null && !item.iconUrl().isBlank()) {
            loadModIcon(item.iconUrl(), icon);
        }
        Label nameLbl = new Label(item.title());
        nameLbl.getStyleClass().add("h2");
        Label authorLbl = new Label(item.author() == null || item.author().isBlank() ? "" : "作者 " + item.author());
        authorLbl.getStyleClass().addAll("muted", "small");
        Label summaryLbl = new Label(item.summary() == null ? "" : item.summary().replaceAll("\\s+", " ").trim());
        summaryLbl.getStyleClass().addAll("muted", "small");
        summaryLbl.setWrapText(true);
        summaryLbl.setMaxWidth(820);
        Label statLbl = new Label("下载 " + fmtCount(item.downloads()) + " · 收藏 " + fmtCount(item.follows())
                + " · " + fmtDate(item.dateModified()) + " 更新");
        statLbl.getStyleClass().add("mod-stat");
        VBox infoMid = new VBox(4, nameLbl, authorLbl, summaryLbl, statLbl);
        HBox.setHgrow(infoMid, Priority.ALWAYS);
        HBox infoCard = new HBox(16, iconWrap, infoMid);
        infoCard.setAlignment(Pos.CENTER_LEFT);
        infoCard.setPadding(new Insets(16, 18, 16, 18));
        infoCard.getStyleClass().add("mod-cell-card");

        Label verTitle = new Label("版本列表（点游戏版本标签筛选，点分组标题展开/收起）");
        verTitle.getStyleClass().add("h2");
        FlowPane verFilterRow = new FlowPane(8, 8);
        Label verStatus = new Label("正在加载版本列表…");
        verStatus.getStyleClass().addAll("muted", "small");
        VBox verGroupsBox = new VBox(10);

        VBox detail = new VBox(12, backBtn, infoCard);
        if (!st.targetNodes.isEmpty()) {
            HBox targetRow = new HBox(8);
            targetRow.setAlignment(Pos.CENTER_LEFT);
            targetRow.getChildren().addAll(st.targetNodes);
            detail.getChildren().add(targetRow);
        }
        detail.getChildren().addAll(verTitle, verFilterRow, verStatus, verGroupsBox);
        st.scroll.setContent(detail);
        st.scroll.setVvalue(0);
        animateIn(detail);

        // CF-only 条目的版本列表走 CurseForge，双源条目走 Modrinth（页面不展示来源）
        CompletableFuture<List<MinecraftService.ModVersion>> verReq =
                item.projectId().isBlank() && !item.cfProjectId().isBlank()
                        ? mc.listCfModVersions(item.cfProjectId())
                        : mc.listModVersions(item.projectId());
        showMcLoading(true, st.page, st.scroll);
        verReq.whenComplete((versions, ex) -> Platform.runLater(() -> {
            showMcLoading(false, st.page);   // 数据已返回：先收动画，再铺内容
            if (ex != null) {
                verStatus.setText("版本列表加载失败：" + (ex.getCause() == null ? ex.getMessage() : ex.getCause().getMessage()));
                verStatus.setStyle("-fx-text-fill: #ff8a7a;");
                return;
            }
            if (versions.isEmpty()) {
                verStatus.setText("该" + st.label + "没有可下载的版本");
                return;
            }
            verStatus.setText("共 " + versions.size() + " 个版本");
            buildPackVersionGroups(st, item, versions, verFilterRow, verGroupsBox, verStatus);
        }));
    }

    /** 二级页版本列表（整合包/光影/材质包）：游戏版本筛选标签 + 按游戏版本分组的折叠卡片 */
    private void buildPackVersionGroups(PackDl st, MinecraftService.ModSearchResult mod,
                                        List<MinecraftService.ModVersion> versions,
                                        FlowPane filterRow, VBox groupsBox, Label verStatus) {
        // 收集游戏版本（新版本在前）
        List<String> mcVers = new ArrayList<>();
        for (MinecraftService.ModVersion v : versions)
            for (String gv : v.gameVersions()) if (!mcVers.contains(gv)) mcVers.add(gv);
        mcVers.sort((a, b) -> compareMcVersion(b, a));

        // 分组：每个游戏版本一组（同一版本文件可属于多个游戏版本组）
        Map<String, List<MinecraftService.ModVersion>> groups = new LinkedHashMap<>();
        for (String gv : mcVers)
            for (MinecraftService.ModVersion v : versions)
                if (v.gameVersions().contains(gv)) groups.computeIfAbsent(gv, k -> new ArrayList<>()).add(v);
        Map<String, ModVerGroup> groupCards = new LinkedHashMap<>();
        for (Map.Entry<String, List<MinecraftService.ModVersion>> en : groups.entrySet())
            groupCards.put(en.getKey(), packVerGroup(st, en.getKey(), en.getValue(), mod, verStatus));

        // 游戏版本筛选标签（「全部」+ 正式版 x.y 主线）
        List<String> chipTexts = new ArrayList<>();
        chipTexts.add("全部");
        for (String gv : mcVers) {
            String base = gv.split("-")[0];
            if (!base.matches("\\d+(\\.\\d+)*")) continue;
            String[] seg = base.split("\\.");
            String line = seg.length >= 2 ? seg[0] + "." + seg[1] : base;
            if (!chipTexts.contains(line)) chipTexts.add(line);
        }
        ToggleGroup tg = new ToggleGroup();
        List<ToggleButton> chips = new ArrayList<>();
        for (String text : chipTexts) {
            ToggleButton chip = new ToggleButton(text);
            chip.getStyleClass().add("chip");
            chip.setToggleGroup(tg);
            if ("全部".equals(text)) chip.setSelected(true);
            chips.add(chip);
        }
        filterRow.getChildren().setAll(chips);

        Runnable applyFilter = () -> {
            Toggle sel = tg.getSelectedToggle();
            String gv = sel == null ? "全部" : ((ToggleButton) sel).getText();
            groupsBox.getChildren().clear();
            for (Map.Entry<String, ModVerGroup> en : groupCards.entrySet()) {
                if ("全部".equals(gv) || mcTagMatches(en.getKey(), gv)) groupsBox.getChildren().add(en.getValue().box);
            }
            scheduleGlassApply();   // 分组卡增删后补套玻璃
        };
        tg.selectedToggleProperty().addListener((o, a, b) -> applyFilter.run());
        applyFilter.run();
    }

    /** 二级页分组卡片（整合包/光影/材质包）：点标题行折叠/展开版本行 */
    private ModVerGroup packVerGroup(PackDl st, String key, List<MinecraftService.ModVersion> items,
                                     MinecraftService.ModSearchResult mod, Label verStatus) {
        Label nameLbl = new Label(key);
        nameLbl.getStyleClass().add("mod-title");
        Label countLbl = new Label("共 " + items.size() + " 个版本");
        countLbl.getStyleClass().addAll("muted", "small");
        Label arrow = new Label("▲");
        arrow.getStyleClass().addAll("muted", "small");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox head = new HBox(10, nameLbl, countLbl, spacer, arrow);
        head.setAlignment(Pos.CENTER_LEFT);
        head.setPadding(new Insets(10, 12, 10, 14));
        head.setCursor(Cursor.HAND);

        VBox rows = new VBox(6);
        rows.setPadding(new Insets(2, 4, 6, 4));
        VBox box = new VBox(head, rows);
        box.getStyleClass().add("mod-cell-card");

        ModVerGroup group = new ModVerGroup(box, rows, arrow,
                () -> { for (MinecraftService.ModVersion v : items) rows.getChildren().add(packVerRow(st, mod, v, verStatus)); });
        group.setExpanded(false);   // 默认折叠，展开时才建行
        head.setOnMouseClicked(e -> {
            group.setExpanded(!rows.isVisible());
            scheduleGlassApply();
        });
        return group;
    }

    /** 二级页版本行（整合包/光影/材质包）：文件名 + 下载数/日期 + 下载按钮 */
    private HBox packVerRow(PackDl st, MinecraftService.ModSearchResult mod, MinecraftService.ModVersion v, Label verStatus) {
        String fn = v.fileName() == null ? "" : v.fileName();
        int dot = fn.lastIndexOf('.');
        Label nameLbl = new Label(fn.isBlank() ? v.versionNumber() : (dot > 0 ? fn.substring(0, dot) : fn));
        nameLbl.getStyleClass().add("mod-title");
        Label subLbl = new Label("版本 " + v.versionNumber()
                + " · 下载 " + fmtCount(v.downloads()) + " 次 · " + fmtDate(v.datePublished()) + " 更新");
        subLbl.getStyleClass().addAll("muted", "small");
        VBox mid = new VBox(3, nameLbl, subLbl);
        HBox.setHgrow(mid, Priority.ALWAYS);

        Button dlBtn = new Button("下载");
        dlBtn.getStyleClass().add("accent-btn");
        dlBtn.setPrefWidth(84);
        dlBtn.setOnAction(e -> onPackDownloadVersion(st, mod, v, verStatus));

        HBox box = new HBox(14, mid, dlBtn);
        box.setAlignment(Pos.CENTER_LEFT);
        box.setPadding(new Insets(8, 10, 8, 10));
        return box;
    }

    /** 下载二级页选中的版本文件：光影/材质包装进对应目录，整合包下载后走整合包安装链路 */
    private void onPackDownloadVersion(PackDl st, MinecraftService.ModSearchResult mod,
                                       MinecraftService.ModVersion ver, Label verStatus) {
        if (mc.monitor.running()) { showToast("已有下载任务正在进行，请稍后再试", true); return; }
        String targetVer = st.targetVer == null ? null : st.targetVer.getValue();
        if ("datapack".equals(st.kind)) {
            if (targetVer == null || st.worlds.get(targetVer) == null) {
                showToast("请先选择存档；没有存档请先进游戏创建", true);
                return;
            }
        } else if (st.dirName != null && (targetVer == null || targetVer.isBlank())) {
            showToast("请先选择目标版本", true);
            return;
        }
        // 双源下载 URL（Modrinth 优先，下载缓慢/失败自动切 CurseForge 备用源）
        List<String> primary = new ArrayList<>();
        if (mod.projectId().isBlank() && !mod.cfProjectId().isBlank()) {
            try {
                primary.addAll(MinecraftService.cfFileUrls(Long.parseLong(ver.id()), ver.fileName(), mod.cfProjectId()));
            } catch (NumberFormatException ignored) {
                primary.add(ver.fileUrl());
            }
        } else {
            primary.add(ver.fileUrl());
        }
        java.util.function.Supplier<List<String>> fallback =
                mod.projectId().isBlank() || mod.cfProjectId().isBlank() ? null
                        : () -> mc.cfModDownloadUrls(mod.cfProjectId(),
                                ver.gameVersions().isEmpty() ? "" : ver.gameVersions().get(0),
                                ver.loaders().isEmpty() ? "" : ver.loaders().get(0),
                                ver.versionNumber().isBlank() ? ver.name() : ver.versionNumber());

        onDownloadStart((st.dirName == null ? "整合包安装：" : "下载" + st.label + "：") + mod.title());
        final int idx = mc.monitor.addBatch(List.of(ver.fileName()));
        mc.monitor.markDownloading(idx);
        verStatus.setText("正在下载 " + mod.title() + " " + ver.versionNumber() + "…");
        verStatus.setStyle("-fx-text-fill: #ffcf6a;");
        mc.monitor.setPhase(MinecraftService.Phase.DOWNLOAD, "正在下载 " + mod.title() + "…");

        if (st.dirName == null) {
            // 整合包：压缩包先下到临时目录，再走整合包安装链路（下载 mods + 解压 overrides + 生成版本）
            final Path tmpDir;
            try {
                tmpDir = Files.createTempDirectory("yhcl-pack");
            } catch (IOException io) {
                mc.monitor.markFailed(idx, io.getMessage());
                mc.monitor.finishFail(io.getMessage());
                onDownloadEnd();
                verStatus.setText("创建临时目录失败：" + io.getMessage());
                verStatus.setStyle("-fx-text-fill: #ff8a7a;");
                return;
            }
            mc.downloadModSmart(ver.fileName(), tmpDir, primary, fallback)
                .whenComplete((path, dlEx) -> {
                    if (dlEx != null) {
                        Throwable c = dlEx.getCause() != null ? dlEx.getCause() : dlEx;
                        String msg = c.getMessage() == null ? c.toString() : c.getMessage();
                        mc.monitor.markFailed(idx, msg);
                        mc.monitor.finishFail(msg);
                        Platform.runLater(() -> {
                            onDownloadEnd();
                            verStatus.setText("下载失败：" + msg);
                            verStatus.setStyle("-fx-text-fill: #ff8a7a;");
                            showToast("下载失败：" + msg, true);
                        });
                        return;
                    }
                    mc.monitor.markDone(idx, path);
                    // installModpack 自己推进下载阶段并 finishOk/finishFail
                    mc.installModpack(path, this::log).whenComplete((res, ex) -> Platform.runLater(() -> {
                        onDownloadEnd();
                        try { Files.deleteIfExists(path); } catch (Exception ignored) { }
                        if (ex != null) {
                            Throwable c = ex.getCause() != null ? ex.getCause() : ex;
                            String msg = c.getMessage() == null ? c.toString() : c.getMessage();
                            verStatus.setText("安装失败：" + msg);
                            verStatus.setStyle("-fx-text-fill: #ff8a7a;");
                            showToast("整合包安装失败：" + msg, true);
                            log("整合包安装失败：" + msg);
                            return;
                        }
                        String msg = "整合包安装完成：下载 " + res.installed() + " 个"
                                + (res.failed() > 0 ? "，失败 " + res.failed() + " 个" : "")
                                + "，overrides " + res.overrides() + " 个";
                        if (res.versionId() != null && !res.versionId().isBlank()) {
                            msg += "；已安装版本 " + res.versionId();
                            enableIsolationFor(res.versionId());   // 整合包默认开版本隔离
                            refreshInstalled();
                            if (installedVerBox != null) installedVerBox.getSelectionModel().select(res.versionId());
                        }
                        if (res.dependencies() != null && !res.dependencies().isBlank())
                            msg += "；依赖：" + res.dependencies();
                        verStatus.setText(msg);
                        verStatus.setStyle("-fx-text-fill: #7ec2c0;");
                        showToast(msg, res.failed() > 0);
                        log(msg);
                    }));
                });
            return;
        }

        // 光影/材质包：下载到目标版本实际生效的 shaderpacks / resourcepacks 目录；
        // 数据包：放进所选存档的 datapacks 目录
        final Path dir = "datapack".equals(st.kind)
                ? st.worlds.get(targetVer).resolve("datapacks")
                : packsDirFor(st.dirName, targetVer);
        try {
            Files.createDirectories(dir);
        } catch (IOException io) {
            mc.monitor.markFailed(idx, io.getMessage());
            mc.monitor.finishFail(io.getMessage());
            onDownloadEnd();
            verStatus.setText("创建目录失败：" + io.getMessage());
            verStatus.setStyle("-fx-text-fill: #ff8a7a;");
            return;
        }
        mc.downloadModSmart(ver.fileName(), dir, primary, fallback)
            .whenComplete((path, ex) -> Platform.runLater(() -> {
                String msg = ex != null ? (ex.getCause() == null ? ex.getMessage() : ex.getCause().getMessage()) : null;
                if (msg != null) {
                    mc.monitor.markFailed(idx, msg);
                    mc.monitor.finishFail(msg);
                    onDownloadEnd();
                    verStatus.setText("下载失败：" + msg);
                    verStatus.setStyle("-fx-text-fill: #ff8a7a;");
                    showToast("下载失败：" + msg, true);
                } else {
                    mc.monitor.markDone(idx, path);
                    mc.monitor.finishOk();
                    onDownloadEnd();
                    verStatus.setText("下载完成：" + path.getFileName());
                    verStatus.setStyle("-fx-text-fill: #7ec2c0;");
                    showToast("已下载到 " + path, false);
                }
            }));
    }

    /** 光影/材质包的安装目录：「全部」或未开版本隔离放全局目录，否则放版本独立目录 */
    private Path packsDirFor(String dirName, String targetVer) {
        if (targetVer != null && !"全部".equals(targetVer) && isolationFor(targetVer))
            return mc.gameDir.resolve("versions").resolve(targetVer).resolve(dirName);
        return mc.gameDir.resolve(dirName);
    }

    /** Mod 搜索按钮回调：回到第 1 页重新搜索 */
    private void onModSearch() {
        modDlCurPage = 1;
        loadModPage();
    }

    /**
     * 游戏版本下拉数据：点击下载模块时自动获取（切到 Mod 下载不打断、不重复发起）。
     * 获取完成前下拉显示「正在加载」，完成后自动填入版本清单（「全部」在首位，保留用户当前值）。
     * 获取失败不置位，下次点击下载模块可重试。
     */
    private void ensureMcVersionChoices() {
        if (mcVerLoading || mcVerLoaded) return;
        mcVerLoading = true;
        if (modDlMcVersion != null) {
            modDlVerQuiet = true;
            modDlMcVersion.getItems().setAll("正在加载");
            modDlMcVersion.setValue("正在加载");
            modDlVerQuiet = false;
        }
        CompletableFuture.supplyAsync(() -> {
            try {
                return mc.getManifest();
            } catch (Exception e) {
                return List.<VersionEntry>of();
            }
        }).whenComplete((list, ex) -> Platform.runLater(() -> {
            mcVerLoading = false;
            List<String> ids = new ArrayList<>();
            ids.add("全部");
            if (list != null) for (VersionEntry v : list) {
                // 只留正式版：快照 / 旧 Beta / 旧 Alpha 都不进下拉
                if (v.id != null && !v.id.isBlank() && "release".equals(v.type)) ids.add(v.id);
            }
            if (ids.size() > 1) mcVerLoaded = true;
            mcVerIds = ids;
            applyMcVerChoices(ids);
            if (modDlMcVersion == null) return;
            String cur = modDlMcVersion.getValue();
            modDlVerQuiet = true;
            modDlMcVersion.getItems().setAll(ids);
            if (ids.size() > 1 && cur != null && !cur.isBlank() && !"正在加载".equals(cur)) {
                modDlMcVersion.setValue(cur);   // 保留用户已选的版本
            } else {
                modDlMcVersion.setValue("全部");
            }
            modDlVerQuiet = false;
        }));
    }

    /** 分类显示名 → Modrinth slug（「全部」或未知返回 "" = 不过滤） */
    private static String categorySlug(String name) {
        if (name == null || "全部".equals(name)) return "";
        for (String[] row : MinecraftService.MOD_CATEGORIES)
            if (row[0].equals(name)) return row[1];
        return "";
    }

    /** 加载第 modDlCurPage 页 Mod 列表（每页 MOD_PAGE_SIZE 个，翻页时重新请求 API） */
    private void loadModPage() {
        String q = modDlSearch == null ? "" : modDlSearch.getText();
        String mcVer = modDlMcVersion == null ? "" : modDlMcVersion.getValue();
        String loader = modDlLoader == null ? "" : modDlLoader.getValue();
        if (mcVer != null && (mcVer.isBlank() || "全部".equals(mcVer) || "正在加载".equals(mcVer))) mcVer = null;
        if (loader != null && (loader.isBlank() || "全部".equals(loader))) loader = null;
        String sort = modDlSort == null ? "" : modDlSort.getValue();
        String rawQ = q == null ? "" : q.trim();
        boolean searching = !rawQ.isBlank();
        // 搜索时不用热度排序：按名称与搜索词的接近度排序（API 取回按 relevance，页内再按名称接近度重排）
        String index = searching ? "relevance"
                : "热度".equals(sort) ? "downloads"
                : "最近更新".equals(sort) ? "updated"
                : "最多收藏".equals(sort) ? "follows" : "relevance";

        long seq = ++modDlSeq;
        modDlStatus.setText("正在加载第 " + modDlCurPage + " 页…");
        modDlStatus.setStyle("-fx-text-fill: #9eb4be;");
        int offset = (modDlCurPage - 1) * MOD_PAGE_SIZE;
        // 新一次检索：先清空旧结果与分页，立刻重放加载动画
        modDlCards.getChildren().clear();
        modDlPageBar.getChildren().clear();
        showMcLoading(true, modDlPage, modDlScroll);
        final String fVer = mcVer, fLoader = loader;
        final String fCat = modDlCategory == null ? "" : modDlCategory;
        final String fIndex = index;
        if (!searching) {
            runModSearch(seq, rawQ, List.of(""), "", fVer, fLoader, fCat, fIndex, offset);
            return;
        }
        // 中文/英文/拼音先自动翻译，再用译文搜索（译文与原文都查，结果合并去重）
        modDlStatus.setText("正在翻译并搜索…");
        SearchI18n.planAsync(rawQ).whenComplete((plan, ex) -> Platform.runLater(() -> {
            if (seq != modDlSeq) return;   // 已发起新搜索/翻页，丢弃过期翻译
            SearchI18n.Plan p = plan != null ? plan : new SearchI18n.Plan(List.of(rawQ), "");
            runModSearch(seq, rawQ, p.queries(), p.note(), fVer, fLoader, fCat, fIndex, offset);
        }));
    }

    /** 真正发起（可能多查询的）Mod 搜索并渲染结果 */
    private void runModSearch(long seq, String rawQ, List<String> queries, String note,
                              String mcVer, String loader, String category, String index, int offset) {
        boolean searching = !rawQ.isBlank();
        List<CompletableFuture<MinecraftService.ModSearchPage>> futures = new ArrayList<>();
        for (String t : queries)
            futures.add(mc.searchModsPage(t, mcVer, loader, category, index, offset, MOD_PAGE_SIZE)
                    .exceptionally(e -> null));
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).whenComplete((v, ex) ->
            Platform.runLater(() -> {
                if (seq != modDlSeq) return;    // 已发起新搜索/翻页，丢弃过期响应（动画交给最新请求收）
                showMcLoading(false, modDlPage);   // 数据已返回：先收动画，再铺内容
                List<MinecraftService.ModSearchPage> pages = new ArrayList<>();
                for (CompletableFuture<MinecraftService.ModSearchPage> f : futures) pages.add(f.getNow(null));
                MinecraftService.ModSearchPage page = mergeSearchPages(queries, pages);
                if (page == null) {
                    String msg = ex == null ? "搜索失败" : (ex.getCause() == null ? ex.getMessage() : ex.getCause().getMessage());
                    modDlStatus.setText("搜索失败：" + msg);
                    modDlStatus.setStyle("-fx-text-fill: #ff8a7a;");
                    setModDlPlaceholder("搜索失败，请重试");
                    modDlPageBar.getChildren().clear();
                    return;
                }
                modDlTotal = page.totalHits();
                List<MinecraftService.ModSearchResult> list = page.items();
                if (searching) list = sortByTitleMatch(queries, list);   // 搜索时按名称与搜索词的接近度排序（近的在前）
                if (list.isEmpty()) {
                    setModDlPlaceholder(modDlCurPage > 1 ? "这一页没有内容，点上一页返回" : "没有找到匹配的 Mod");
                } else {
                    modDlCards.getChildren().clear();
                    for (MinecraftService.ModSearchResult r : list) modDlCards.getChildren().add(modCard("mod", r, () -> onModOpenDetail(r)));
                    scheduleGlassApply();   // 新卡片套液态玻璃
                }
                buildModPageBar();
                modDlStatus.setText("共 " + fmtCount(modDlTotal) + " 个 Mod · 第 "
                        + modDlCurPage + " / " + modPageCount() + " 页"
                        + (note == null || note.isBlank() ? "" : " · 已翻译：" + note));
            }));
    }

    /**
     * 合并多查询结果：第一条为主查询全部保留；后续查询若为中文，只保留标题/简介含中文的条目
     * （英文搜中文项目时避免中文译文带进无关结果）；按项目去重并截断到一页大小。
     */
    private static MinecraftService.ModSearchPage mergeSearchPages(List<String> queries,
            List<MinecraftService.ModSearchPage> pages) {
        if (pages == null || pages.isEmpty()) return null;
        boolean any = false;
        for (MinecraftService.ModSearchPage p : pages) if (p != null) any = true;
        if (!any) return null;
        List<MinecraftService.ModSearchResult> merged = new ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();
        long total = 0;
        for (int i = 0; i < pages.size(); i++) {
            MinecraftService.ModSearchPage p = pages.get(i);
            if (p == null) continue;
            total = Math.max(total, p.totalHits());
            String q = i < queries.size() ? queries.get(i) : "";
            boolean cjkQuery = SearchI18n.hasChinese(q);
            for (MinecraftService.ModSearchResult r : p.items()) {
                if (i > 0 && cjkQuery && !SearchI18n.hasChinese(r.title()) && !SearchI18n.hasChinese(r.summary()))
                    continue;
                String key = r.projectId() != null && !r.projectId().isBlank()
                        ? r.projectId() : (r.site() + "|" + r.title());
                if (!seen.add(key)) continue;
                merged.add(r);
            }
        }
        if (merged.size() > MOD_PAGE_SIZE)
            merged = new ArrayList<>(merged.subList(0, MOD_PAGE_SIZE));
        return new MinecraftService.ModSearchPage(merged, Math.max(total, merged.size()));
    }

    /** 总页数（Modrinth 搜索最多返回约 1 万个结果，钳一下避免请求越界的页） */
    private int modPageCount() {
        long n = (modDlTotal + MOD_PAGE_SIZE - 1) / MOD_PAGE_SIZE;
        return (int) Math.max(1, Math.min(Math.max(n, modDlCurPage), 334));
    }

    /** 分页栏：上一页 + 页码（当前 ±2，首尾常驻，中间省略号）+ 下一页 */
    private void buildModPageBar() {
        modDlPageBar.getChildren().clear();
        if (modDlTotal <= 0 && modDlCurPage <= 1) return;
        int pages = modPageCount();
        modDlPageBar.getChildren().add(pageBtn("上一页", modDlCurPage - 1, modDlCurPage <= 1, false));

        java.util.TreeSet<Integer> shown = new java.util.TreeSet<>();
        shown.add(1);
        shown.add(pages);
        for (int p = modDlCurPage - 2; p <= modDlCurPage + 2; p++)
            if (p >= 1 && p <= pages) shown.add(p);
        int last = 0;
        for (int p : shown) {
            if (last != 0 && p > last + 1) {
                Label dots = new Label("…");
                dots.getStyleClass().addAll("muted", "small");
                modDlPageBar.getChildren().add(dots);
            }
            modDlPageBar.getChildren().add(pageBtn(String.valueOf(p), p, false, p == modDlCurPage));
            last = p;
        }
        modDlPageBar.getChildren().add(pageBtn("下一页", modDlCurPage + 1, modDlCurPage >= pages, false));
    }

    /** 分页按钮：点击即重新加载对应页并回到列表顶部 */
    private Button pageBtn(String text, int page, boolean disabled, boolean current) {
        Button b = new Button(text);
        b.getStyleClass().add(current ? "accent-btn" : "ghost-btn");
        b.setDisable(disabled);
        b.setOnAction(e -> {
            if (page == modDlCurPage) return;
            modDlCurPage = page;
            loadModPage();
            modDlScroll.setVvalue(0);
        });
        return b;
    }

    /** 用一行灰字占位替换卡片列表内容 */
    private void setModDlPlaceholder(String text) {
        Label ph = new Label(text);
        ph.getStyleClass().addAll("muted", "small");
        modDlCards.getChildren().setAll(ph);
    }

    /** 单击卡片进入二级页：Mod 简介 + 版本列表（PCL2 风格），在版本行里挑版本下载 */
    private void onModOpenDetail(MinecraftService.ModSearchResult item) {
        onModOpenDetail(item, false);
    }

    /** 打开 Mod 详情；backToFavorites = 从收藏页进来，返回时回到收藏页而不是 Mod 列表 */
    private void onModOpenDetail(MinecraftService.ModSearchResult item, boolean backToFavorites) {
        // 记录当前视图，供「返回」恢复上一页（Mod 列表 / 上一个 Mod 详情）
        final Node prevContent = modDlScroll.getContent();
        final HBox prevTargetRow = (prevContent != null && prevContent != modDlListContent
                && prevContent instanceof VBox pv && pv.getChildren().size() > 2
                && pv.getChildren().get(2) instanceof HBox h) ? h : null;

        // 「下载到」控件搬到二级页（JavaFX 节点只有一个父容器，切换页面时挪动）
        modDlFilterRow.getChildren().removeAll(modDlTargetTip, modDlTargetVer, modDlBrowseBtn);
        HBox detailTargetRow = new HBox(8, modDlTargetTip, modDlTargetVer, modDlBrowseBtn);
        detailTargetRow.setAlignment(Pos.CENTER_LEFT);

        Button backBtn = new Button("← 返回");
        backBtn.getStyleClass().add("ghost-btn");
        backBtn.setOnAction(e -> {
            // 返回上一页：控件放回上一页的「下载到」行，并恢复上一页内容
            if (prevTargetRow != null) {
                prevTargetRow.getChildren().setAll(modDlTargetTip, modDlTargetVer, modDlBrowseBtn);
            } else {
                modDlFilterRow.getChildren().addAll(modDlTargetTip, modDlTargetVer, modDlBrowseBtn);
            }
            Node back = prevContent == null ? modDlListContent : prevContent;
            modDlScroll.setContent(back);
            modDlScroll.setVvalue(0);
            animateIn(back);
            if (backToFavorites) switchDownloadHubTab("favorites");
        });

        /* ---- Mod 简介卡 ---- */
        ImageView icon = new ImageView();
        icon.setFitWidth(72);
        icon.setFitHeight(72);
        icon.setPreserveRatio(true);
        icon.setSmooth(true);
        Rectangle iconClip = new Rectangle(72, 72);
        iconClip.setArcWidth(20);
        iconClip.setArcHeight(20);
        icon.setClip(iconClip);
        icon.setOpacity(0.0);
        StackPane iconWrap = new StackPane(icon);
        iconWrap.setStyle("-fx-background-color: rgba(45,212,191,0.10); -fx-background-radius: 13;");
        iconWrap.setMinSize(72, 72);
        iconWrap.setMaxSize(72, 72);
        if (item.iconUrl() != null && !item.iconUrl().isBlank()) {
            loadModIcon(item.iconUrl(), icon);
        }
        Label nameLbl = new Label(item.title());
        nameLbl.getStyleClass().add("h2");
        Label authorLbl = new Label(item.author() == null || item.author().isBlank() ? "" : "作者 " + item.author());
        authorLbl.getStyleClass().addAll("muted", "small");
        Label summaryLbl = new Label(item.summary() == null ? "" : item.summary().replaceAll("\\s+", " ").trim());
        summaryLbl.getStyleClass().addAll("muted", "small");
        summaryLbl.setWrapText(true);
        summaryLbl.setMaxWidth(820);
        Label statLbl = new Label("下载 " + fmtCount(item.downloads()) + " · 收藏 " + fmtCount(item.follows())
                + " · " + fmtDate(item.dateModified()) + " 更新");
        statLbl.getStyleClass().add("mod-stat");
        VBox infoMid = new VBox(4, nameLbl, authorLbl, summaryLbl, statLbl);
        HBox.setHgrow(infoMid, Priority.ALWAYS);
        HBox infoCard = new HBox(16, iconWrap, infoMid);
        infoCard.setAlignment(Pos.CENTER_LEFT);
        infoCard.setPadding(new Insets(16, 18, 16, 18));
        infoCard.getStyleClass().add("mod-cell-card");

        Label verTitle = new Label("版本列表（点游戏版本标签筛选，点分组标题展开/收起）");
        verTitle.getStyleClass().add("h2");
        FlowPane verFilterRow = new FlowPane(8, 8);
        Label verStatus = new Label("正在加载版本列表…");
        verStatus.getStyleClass().addAll("muted", "small");
        VBox verGroupsBox = new VBox(10);

        VBox detail = new VBox(12, backBtn, infoCard, detailTargetRow,
                verTitle, verFilterRow, verStatus, verGroupsBox);
        modDlScroll.setContent(detail);
        modDlScroll.setVvalue(0);
        animateIn(detail);

        // CF-only 的 Mod 版本列表走 CurseForge，双源 Mod 走 Modrinth（页面不展示来源）
        CompletableFuture<List<MinecraftService.ModVersion>> verReq =
                item.projectId().isBlank() && !item.cfProjectId().isBlank()
                        ? mc.listCfModVersions(item.cfProjectId())
                        : mc.listModVersions(item.projectId());
        showMcLoading(true, modDlPage, modDlScroll);
        verReq.whenComplete((versions, ex) -> {
            if (ex != null) {
                Platform.runLater(() -> {
                    showMcLoading(false, modDlPage);
                    verStatus.setText("版本列表加载失败：" + (ex.getCause() == null ? ex.getMessage() : ex.getCause().getMessage()));
                    verStatus.setStyle("-fx-text-fill: #ff8a7a;");
                });
                return;
            }
            if (versions.isEmpty()) {
                Platform.runLater(() -> {
                    showMcLoading(false, modDlPage);
                    verStatus.setText("该 Mod 没有可下载的版本");
                });
                return;
            }
            // 分组计算放后台线程：大 Mod（上百游戏版本 × 上千版本）的组合遍历放 FX 线程会卡死界面
            ModVerModel model = computeModVerGroups(versions);

            Platform.runLater(() -> {
                showMcLoading(false, modDlPage);   // 数据已返回：先收动画，再铺内容
                if (detail.getScene() == null) {   // 已退出详情页，过期响应作废
                    return;
                }
                // 版本在 200ms 内就到时入场动画的整页缓存还开着：先关缓存再建卡，
                // 否则分组卡进缓存会反复重建超大纹理，直接卡死
                if (detail.isCache()) {
                    detail.setCache(false);
                    detail.setCacheHint(CacheHint.DEFAULT);
                }
                verStatus.setText("共 " + versions.size() + " 个版本");
                buildModVersionGroups(item, model, verFilterRow, verGroupsBox, verStatus);
            });
        });
    }

    /** 预计算的版本分组模型：分组计算在后台线程完成，FX 线程只负责组装 UI */
    private record ModVerModel(Map<String, List<MinecraftService.ModVersion>> groups, List<String> chipTexts) { }

    /** 分组卡分批追加的每批张数：大 Mod 可有数百个「加载器+游戏版本」分组，一次性建卡+布局+套玻璃会卡死 UI */
    private static final int GROUP_BATCH = 40;
    /** 分批追加序号：切换筛选/退出详情页后旧批次作废 */
    private long groupBatchSeq;
    /** 前置资源概要缓存（key 前缀 mr: / cf:），避免多个分组重复请求同一依赖 */
    private final Map<String, MinecraftService.ModSearchResult> modDepInfoCache = new ConcurrentHashMap<>();

    /**
     * 版本分组纯计算（后台线程执行）：单遍分桶 O(Σ游戏版本×加载器)，
     * 再按「游戏版本新→旧 × 加载器常用在前」重排分组，观感与旧三重循环一致。
     */
    private static ModVerModel computeModVerGroups(List<MinecraftService.ModVersion> versions) {
        // 收集游戏版本（新版本在前）与加载器（常用在前）
        java.util.LinkedHashSet<String> gvSet = new java.util.LinkedHashSet<>();
        java.util.LinkedHashSet<String> ldSet = new java.util.LinkedHashSet<>();
        for (MinecraftService.ModVersion v : versions) {
            gvSet.addAll(v.gameVersions());
            ldSet.addAll(v.loaders());
        }
        List<String> mcVers = new ArrayList<>(gvSet);
        List<String> loaders = new ArrayList<>(ldSet);
        mcVers.sort((a, b) -> compareMcVersion(b, a));
        String[] loaderOrder = { "neoforge", "forge", "fabric", "quilt" };
        loaders.sort((a, b) -> Integer.compare(loaderOrderIndex(a, loaderOrder), loaderOrderIndex(b, loaderOrder)));

        // 单遍分桶：key = 「加载器 游戏版本」；单版本去重后遍历，同键只进一次
        Map<String, List<MinecraftService.ModVersion>> buckets = new LinkedHashMap<>();
        for (MinecraftService.ModVersion v : versions) {
            java.util.LinkedHashSet<String> gvs = new java.util.LinkedHashSet<>(v.gameVersions());
            java.util.LinkedHashSet<String> lds = new java.util.LinkedHashSet<>(v.loaders());
            for (String ld : lds) {
                for (String gv : gvs) {
                    buckets.computeIfAbsent(loaderDisplayName(ld) + " " + gv, k -> new ArrayList<>()).add(v);
                }
            }
        }
        // 按「游戏版本 × 加载器」循环序重排分组（与旧三重循环的分组顺序一致）
        Map<String, List<MinecraftService.ModVersion>> groups = new LinkedHashMap<>();
        for (String gv : mcVers) {
            for (String ld : loaders) {
                String key = loaderDisplayName(ld) + " " + gv;
                List<MinecraftService.ModVersion> list = buckets.get(key);
                if (list != null) groups.put(key, list);
            }
        }

        // 游戏版本筛选标签（「全部」+ 正式版 x.y 主线，PCL2 式）：快照/预发布版归到对应主线标签
        List<String> chipTexts = new ArrayList<>();
        chipTexts.add("全部");
        for (String gv : mcVers) {
            String base = gv.split("-")[0];
            if (!base.matches("\\d+(\\.\\d+)*")) continue;   // 26w14a 这类周快照不单独出标签
            String[] seg = base.split("\\.");
            String line = seg.length >= 2 ? seg[0] + "." + seg[1] : base;
            if (!chipTexts.contains(line)) chipTexts.add(line);
        }
        return new ModVerModel(groups, chipTexts);
    }

    /** 二级页版本列表（PCL2 式）：游戏版本筛选标签 + 「加载器 + 游戏版本」分组折叠卡片 */
    private void buildModVersionGroups(MinecraftService.ModSearchResult mod, ModVerModel model,
                                       FlowPane filterRow, VBox groupsBox, Label verStatus) {
        Map<String, ModVerGroup> groupCards = new LinkedHashMap<>();
        ToggleGroup tg = new ToggleGroup();
        List<ToggleButton> chips = new ArrayList<>();
        for (String text : model.chipTexts()) {
            ToggleButton chip = new ToggleButton(text);
            chip.getStyleClass().add("chip");
            chip.setToggleGroup(tg);
            if ("全部".equals(text)) chip.setSelected(true);
            chips.add(chip);
        }
        filterRow.getChildren().setAll(chips);

        Runnable applyFilter = () -> {
            Toggle sel = tg.getSelectedToggle();
            String gv = sel == null ? "全部" : ((ToggleButton) sel).getText();
            groupsBox.getChildren().clear();
            // 组 key = 「加载器 游戏版本」，取后缀匹配标签主线（"1.20" 命中 "1.20.4"）
            List<Map.Entry<String, List<MinecraftService.ModVersion>>> shown = new ArrayList<>();
            for (Map.Entry<String, List<MinecraftService.ModVersion>> en : model.groups().entrySet()) {
                String keyGv = en.getKey().substring(en.getKey().indexOf(' ') + 1);
                if ("全部".equals(gv) || mcTagMatches(keyGv, gv)) shown.add(en);
            }
            appendGroupBatch(++groupBatchSeq, shown, 0, groupCards, groupsBox, mod, verStatus);
        };
        tg.selectedToggleProperty().addListener((o, a, b) -> applyFilter.run());
        applyFilter.run();
    }

    /** 分批建分组卡并追加（每批 GROUP_BATCH 张，批间让出 FX 线程）；换筛选/退出页面后旧批次作废 */
    private void appendGroupBatch(long ticket, List<Map.Entry<String, List<MinecraftService.ModVersion>>> shown,
                                  int from, Map<String, ModVerGroup> groupCards, VBox groupsBox,
                                  MinecraftService.ModSearchResult mod, Label verStatus) {
        if (ticket != groupBatchSeq || groupsBox.getScene() == null) return;
        int to = Math.min(from + GROUP_BATCH, shown.size());
        for (int i = from; i < to; i++) {
            Map.Entry<String, List<MinecraftService.ModVersion>> en = shown.get(i);
            ModVerGroup g = groupCards.get(en.getKey());
            if (g == null) {
                g = modVerGroup(en.getKey(), en.getValue(), mod, verStatus);
                groupCards.put(en.getKey(), g);
            }
            groupsBox.getChildren().add(g.box);
        }
        scheduleGlassApply();   // 分组卡增删后补套玻璃
        if (to < shown.size()) {
            int next = to;
            Platform.runLater(() -> appendGroupBatch(ticket, shown, next, groupCards, groupsBox, mod, verStatus));
        }
    }

    /** 标签主线匹配："1.20" 命中 "1.20"/"1.20.4"/"1.20.4-rc-1"，但不命中 "1.201" */
    private static boolean mcTagMatches(String gameVersion, String tag) {
        String base = gameVersion.split("-")[0];
        return base.equals(tag) || base.startsWith(tag + ".");
    }

    /** 二级页分组卡片：点标题行折叠/展开（前置资源 + 版本行） */
        private static final class ModVerGroup {
        final VBox box;
        private final VBox rows;
        private final Label arrow;
        private final Runnable buildRows;
        private boolean built;
        ModVerGroup(VBox box, VBox rows, Label arrow, Runnable buildRows) {
            this.box = box; this.rows = rows; this.arrow = arrow; this.buildRows = buildRows;
        }
        void setExpanded(boolean show) {
            // 版本行懒构建：首次展开才建，避免进详情页一次性创建几千个节点卡死 UI
            if (show && !built) { built = true; buildRows.run(); }
            rows.setVisible(show);
            rows.setManaged(show);
            arrow.setText(show ? "▲" : "▼");
        }
    }

    private ModVerGroup modVerGroup(String key, List<MinecraftService.ModVersion> items,
                                    MinecraftService.ModSearchResult mod, Label verStatus) {
        Label nameLbl = new Label(key);
        nameLbl.getStyleClass().add("mod-title");
        Label countLbl = new Label("共 " + items.size() + " 个版本");
        countLbl.getStyleClass().addAll("muted", "small");
        Label arrow = new Label("▲");
        arrow.getStyleClass().addAll("muted", "small");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox head = new HBox(10, nameLbl, countLbl, spacer, arrow);
        head.setAlignment(Pos.CENTER_LEFT);
        head.setPadding(new Insets(10, 12, 10, 14));
        head.setCursor(Cursor.HAND);

        VBox rows = new VBox(6);
        rows.setPadding(new Insets(2, 4, 6, 4));
        // 组内前置资源：只显示该组各版本必装依赖（排除 Fabric API），有依赖时才出现
        VBox depBox = new VBox(8);
        depBox.setVisible(false);
        depBox.setManaged(false);
        depBox.setPadding(new Insets(4, 6, 0, 6));
        loadGroupDeps(mod, items, depBox);
        VBox body = new VBox(8, depBox, rows);
        VBox box = new VBox(head, body);
        box.getStyleClass().add("mod-cell-card");

        ModVerGroup group = new ModVerGroup(box, body, arrow,
                () -> { for (MinecraftService.ModVersion v : items) rows.getChildren().add(modVerRow(mod, v, verStatus)); });
        group.setExpanded(false);   // 默认折叠（标题上显示数量），展开时才建行
        head.setOnMouseClicked(e -> {
            group.setExpanded(!body.isVisible());
            scheduleGlassApply();   // 展开/收起改变卡片高度，重合成玻璃图
        });
        return group;
    }

    /** Modrinth 版 Fabric API 项目 id 与 CurseForge 版 mod id：不作为前置资源展示 */
    private static final String FABRIC_API_MR_ID = "P7dR8mSH";
    private static final String FABRIC_API_CF_ID = "306612";

    /**
     * 组内前置资源：取该组各版本必装依赖（排除 Fabric API）的并集，
     * 异步解析名称/图标后填入 depBox；没有依赖时保持隐藏。
     */
    private void loadGroupDeps(MinecraftService.ModSearchResult mod,
                               List<MinecraftService.ModVersion> items, VBox depBox) {
        java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>();
        for (MinecraftService.ModVersion v : items) {
            if (v.requiredDeps() == null) continue;
            for (String d : v.requiredDeps()) {
                if (!FABRIC_API_MR_ID.equals(d) && !FABRIC_API_CF_ID.equals(d)) ids.add(d);
            }
        }
        if (ids.isEmpty()) return;
        boolean cfOnly = mod.projectId().isBlank() && !mod.cfProjectId().isBlank();
        String prefix = cfOnly ? "cf:" : "mr:";

        Label depTitle = new Label("前置资源");
        depTitle.getStyleClass().add("mod-title");
        Label rowsTitle = new Label("版本列表");
        rowsTitle.getStyleClass().add("mod-title");

        Runnable apply = () -> {
            if (depBox.getScene() == null) return;   // 已退出详情页
            List<HBox> cards = new ArrayList<>();
            for (String d : ids) {
                MinecraftService.ModSearchResult r = modDepInfoCache.get(prefix + d);
                if (r != null) cards.add(modDepCard(r));
            }
            if (cards.isEmpty()) return;
            depBox.getChildren().setAll(depTitle);
            depBox.getChildren().addAll(cards);
            depBox.getChildren().add(rowsTitle);
            depBox.setVisible(true);
            depBox.setManaged(true);
            scheduleGlassApply();
        };

        List<String> missing = new ArrayList<>();
        for (String d : ids) if (!modDepInfoCache.containsKey(prefix + d)) missing.add(d);
        if (missing.isEmpty()) { apply.run(); return; }
        (cfOnly ? mc.resolveCfProjects(missing) : mc.resolveModrinthProjects(missing))
                .whenComplete((deps, err) -> {
                    if (deps != null) {
                        for (MinecraftService.ModSearchResult d : deps) {
                            String key = cfOnly ? d.cfProjectId() : d.projectId();
                            if (key != null && !key.isBlank()) modDepInfoCache.put(prefix + key, d);
                        }
                    }
                    Platform.runLater(apply);
                });
    }

    /** 前置 Mod 卡片：图标 + 名称 + 分类 + 简介 + 下载/更新时间，点击进入该前置 Mod 详情页 */
    private HBox modDepCard(MinecraftService.ModSearchResult dep) {
        ImageView icon = new ImageView();
        icon.setFitWidth(44);
        icon.setFitHeight(44);
        icon.setPreserveRatio(true);
        icon.setSmooth(true);
        Rectangle clip = new Rectangle(44, 44);
        clip.setArcWidth(14);
        clip.setArcHeight(14);
        icon.setClip(clip);
        if (dep.iconUrl() != null && !dep.iconUrl().isBlank()) loadModIcon(dep.iconUrl(), icon);
        StackPane iconWrap = new StackPane(icon);
        iconWrap.setMinSize(44, 44);
        iconWrap.setMaxSize(44, 44);
        iconWrap.setStyle("-fx-background-color: rgba(45,212,191,0.10); -fx-background-radius: 10;");

        Label nameLbl = new Label(dep.title());
        nameLbl.getStyleClass().add("mod-title");
        String cat = dep.categories() == null ? "" : String.join(" / ", dep.categories());
        Label catLbl = new Label(cat);
        catLbl.getStyleClass().addAll("muted", "small");
        HBox nameRow = new HBox(8, nameLbl, catLbl);
        nameRow.setAlignment(Pos.CENTER_LEFT);

        Label sumLbl = new Label(dep.summary() == null ? "" : dep.summary().replaceAll("\\s+", " ").trim());
        sumLbl.getStyleClass().addAll("muted", "small");
        sumLbl.setMaxWidth(760);

        Label metaLbl = new Label("下载 " + fmtCount(dep.downloads())
                + " · " + fmtDate(dep.dateModified()) + " 更新 · "
                + (dep.cfProjectId() == null || dep.cfProjectId().isBlank() ? "Modrinth" : "CurseForge"));
        metaLbl.getStyleClass().addAll("muted", "small");

        VBox mid = new VBox(2, nameRow, sumLbl, metaLbl);
        HBox.setHgrow(mid, Priority.ALWAYS);
        HBox card = new HBox(12, iconWrap, mid);
        card.setAlignment(Pos.CENTER_LEFT);
        card.setPadding(new Insets(10, 14, 10, 14));
        card.getStyleClass().add("mod-cell-card");
        card.setCursor(Cursor.HAND);
        card.setOnMouseClicked(e -> onModOpenDetail(dep));
        return card;
    }

    /** 二级页版本行：文件名 + 加载器/前置数/下载数/日期 + 下载按钮 */
    private HBox modVerRow(MinecraftService.ModSearchResult mod, MinecraftService.ModVersion v, Label verStatus) {
        String fn = v.fileName() == null ? "" : v.fileName();
        if (fn.toLowerCase(Locale.ROOT).endsWith(".jar")) fn = fn.substring(0, fn.length() - 4);
        Label nameLbl = new Label(fn.isBlank() ? v.versionNumber() : fn);
        nameLbl.getStyleClass().add("mod-title");
        String depTxt = v.requiredDeps() == null || v.requiredDeps().isEmpty()
                ? "" : " · " + v.requiredDeps().size() + " 项前置";
        Label subLbl = new Label(String.join("/", v.loaders())
                + " · 版本 " + v.versionNumber() + depTxt
                + " · 下载 " + fmtCount(v.downloads()) + " 次 · " + fmtDate(v.datePublished()) + " 更新");
        subLbl.getStyleClass().addAll("muted", "small");
        VBox mid = new VBox(3, nameLbl, subLbl);
        HBox.setHgrow(mid, Priority.ALWAYS);

        Button dlBtn = new Button("下载");
        dlBtn.getStyleClass().add("accent-btn");
        dlBtn.setPrefWidth(84);
        dlBtn.setOnAction(e -> onModDownloadVersion(mod, v, verStatus));

        HBox box = new HBox(14, mid, dlBtn);
        box.setAlignment(Pos.CENTER_LEFT);
        box.setPadding(new Insets(8, 10, 8, 10));
        return box;
    }

    private static int loaderOrderIndex(String ld, String[] loaderOrder) {
        for (int i = 0; i < loaderOrder.length; i++) if (loaderOrder[i].equals(ld)) return i;
        return loaderOrder.length;
    }

    private static String loaderDisplayName(String ld) {
        if (ld == null || ld.isBlank()) return "";
        switch (ld.toLowerCase(Locale.ROOT)) {
            case "neoforge": return "NeoForge";
            case "forge": return "Forge";
            case "fabric": return "Fabric";
            case "quilt": return "Quilt";
            case "liteloader": return "LiteLoader";
            default: return Character.toUpperCase(ld.charAt(0)) + ld.substring(1);
        }
    }

    /** "1.20.4"/"26.3"/"26.4-snapshot-5" 解析成 3 个数字段（忽略快照后缀） */
    private static int[] mcVerParts(String v) {
        String[] seg = (v == null ? "" : v).split("[^0-9.]+")[0].split("\\.");
        int[] out = new int[3];
        for (int i = 0; i < 3 && i < seg.length; i++) {
            try { out[i] = Integer.parseInt(seg[i]); } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    private static int compareMcVersion(String a, String b) {
        int[] pa = mcVerParts(a), pb = mcVerParts(b);
        for (int i = 0; i < 3; i++) if (pa[i] != pb[i]) return Integer.compare(pa[i], pb[i]);
        return 0;
    }

    /** 该版本是否带加载器（Fabric/Forge/NeoForge 等）：Mod 只能下进带加载器的版本，原版装不了 */
    private boolean hasLoader(String id) {
        return id != null && !mc.getMcVersion(id).equals(id);
    }

    /** 下载二级页选中的版本文件到目标版本的 mods/ */
    private void onModDownloadVersion(MinecraftService.ModSearchResult mod, MinecraftService.ModVersion ver, Label verStatus) {
        if (mc.monitor.running()) { showToast("已有下载任务正在进行，请稍后再试", true); return; }
        String targetVer = modDlTargetVer == null ? null : modDlTargetVer.getValue();
        if (targetVer == null || targetVer.isBlank()) {
            showToast("请先选择目标版本", true);
            return;
        }
        // 防呆：原版游戏没有加载器，装 Mod 不会生效，禁止下载进去
        if (!"全部".equals(targetVer) && !hasLoader(targetVer)) {
            showToast("原版游戏没有加载器，无法下载 Mod，请选择带加载器的版本", true);
            return;
        }
        // 「全部」= 不指定版本，下载到默认 mods 目录；指定版本则跟随版本隔离设置取实际生效的 mods 目录
        final Path modsDir = "全部".equals(targetVer)
                ? mc.gameDir.resolve("mods")
                : modsDirFor(targetVer);

        // 接入下载监控：悬浮球 + 下载详情页可视化
        onDownloadStart("下载 Mod：" + mod.title());
        final int idx = mc.monitor.addBatch(List.of(ver.fileName()));
        mc.monitor.markDownloading(idx);

        verStatus.setText("正在下载 " + mod.title() + " " + ver.versionNumber() + "…");
        verStatus.setStyle("-fx-text-fill: #ffcf6a;");
        mc.monitor.setPhase(MinecraftService.Phase.DOWNLOAD, "正在下载 " + mod.title() + "…");

        // 双源下载：Modrinth 优先，下载缓慢/失败时自动切换 CurseForge 备用源（页面不展示来源）
        List<String> primary = new ArrayList<>();
        if (mod.projectId().isBlank() && !mod.cfProjectId().isBlank()) {
            // CF-only Mod：版本行直接走 CF CDN 主机组
            try {
                primary.addAll(MinecraftService.cfFileUrls(Long.parseLong(ver.id()), ver.fileName(), mod.cfProjectId()));
            } catch (NumberFormatException ignored) {
                primary.add(ver.fileUrl());
            }
        } else {
            primary.add(ver.fileUrl());
        }
        java.util.function.Supplier<List<String>> fallback =
                mod.projectId().isBlank() || mod.cfProjectId().isBlank() ? null
                        : () -> mc.cfModDownloadUrls(mod.cfProjectId(),
                                ver.gameVersions().isEmpty() ? "" : ver.gameVersions().get(0),
                                ver.loaders().isEmpty() ? "" : ver.loaders().get(0),
                                ver.versionNumber().isBlank() ? ver.name() : ver.versionNumber());

        mc.downloadModSmart(ver.fileName(), modsDir, primary, fallback)
            .whenComplete((path, ex) -> Platform.runLater(() -> {
                String msg = ex != null ? (ex.getCause() == null ? ex.getMessage() : ex.getCause().getMessage()) : null;
                if (msg != null) {
                    mc.monitor.markFailed(idx, msg);
                    mc.monitor.finishFail(msg);
                    onDownloadEnd();
                    verStatus.setText("下载失败：" + msg);
                    verStatus.setStyle("-fx-text-fill: #ff8a7a;");
                    showToast("下载失败：" + msg, true);
                } else {
                    mc.monitor.markDone(idx, path);
                    mc.monitor.finishOk();
                    onDownloadEnd();
                    verStatus.setText("下载完成：" + path.getFileName());
                    verStatus.setStyle("-fx-text-fill: #7ec2c0;");
                    showToast("已下载到 " + path, false);
                    // 刷新本地 mods 列表（如果玩家当前在版本设置页）
                    refreshLocalModsIfVisible();
                    // 前置依赖检测：缺前置时提示，可一键把能自动装的都装上
                    String dMc = targetVer != null && !"全部".equals(targetVer) ? mcVersionOf(targetVer) : "";
                    String dLdr = targetVer != null && !"全部".equals(targetVer) ? mc.getVersionLoader(targetVer) : "";
                    if (dMc.isBlank() && !ver.gameVersions().isEmpty()) dMc = ver.gameVersions().get(0);
                    if (dLdr.isBlank() && !ver.loaders().isEmpty()) dLdr = ver.loaders().get(0);
                    checkMissingDeps(modsDir, dMc, dLdr, "「" + mod.title() + "」已下载完成");
                }
            }));
    }

    /* ==================== Mod 前置依赖检测 / 一键安装 ==================== */

    /** 缺失的必需前置：id = Mod 声明的依赖 id，by = 需要它的 Mod 文件名 */
    private record MissingDep(String id, String by) {}

    /**
     * 扫描 mods 目录里所有 jar 的依赖声明（fabric.mod.json / mods.toml），返回缺失的必需前置。
     * 刚下载完的 jar 已经在目录里，所以整体扫描即可同时覆盖「新装 Mod」与「批量更新后」两种场景。
     */
    private List<MissingDep> scanMissingDeps(Path dir) {
        Map<String, String> fileOf = new LinkedHashMap<>();          // 已装 mod id → 文件名
        java.util.Set<String> provided = new java.util.LinkedHashSet<>();
        List<JarMeta> metas = new ArrayList<>();
        for (MinecraftService.ModEntry m : mc.listMods(dir)) {
            JarMeta jm;
            try {
                jm = readJarMeta(dir.resolve(m.fileName()));
            } catch (Exception ex) {
                continue;
            }
            if (jm == null) continue;
            fileOf.putIfAbsent(jm.id, m.fileName());
            provided.add(jm.id);
            provided.addAll(jm.provides);
            metas.add(jm);
        }
        Map<String, MissingDep> out = new LinkedHashMap<>();
        for (JarMeta jm : metas) {
            for (String dep : jm.requires) {
                if (isPlatformDep(dep) || provided.contains(dep)) continue;
                out.putIfAbsent(dep, new MissingDep(dep, fileOf.get(jm.id)));
            }
        }
        return new ArrayList<>(out.values());
    }

    /**
     * 检测 mods 目录缺失的前置，缺失时弹窗提示一键安装。
     * mcVer / ldr 用于在 Modrinth 上筛「兼容当前游戏版本 + 加载器」的版本；查不到的只能手动装。
     */
    private void checkMissingDeps(Path dir, String mcVer, String ldr, String reason) {
        pool.submit(() -> {
            List<MissingDep> missing = scanMissingDeps(dir);
            if (missing.isEmpty()) return;
            Map<String, MinecraftService.ModVersion> picks = new LinkedHashMap<>();
            List<String> lines = new ArrayList<>();
            for (MissingDep dep : missing) {
                MinecraftService.ModVersion pick = null;
                try {
                    for (MinecraftService.ModVersion v : mc.listModVersions(dep.id(), mcVer, ldr)
                            .get(20, java.util.concurrent.TimeUnit.SECONDS)) {
                        if (v.fileUrl() != null && !v.fileUrl().isBlank()) { pick = v; break; }
                    }
                } catch (Exception ignored) { }
                String by = dep.by() == null || dep.by().isBlank() ? "" : "（" + dep.by() + " 需要）";
                if (pick == null) {
                    lines.add(dep.id() + by + " · 未找到兼容版本，需手动安装");
                } else {
                    picks.put(dep.id(), pick);
                    lines.add(dep.id() + by + " · " + pick.fileName());
                }
            }
            List<String> fLines = new ArrayList<>(lines);
            Map<String, MinecraftService.ModVersion> fPicks = new LinkedHashMap<>(picks);
            Platform.runLater(() -> showMissingDepsDialog(reason, fLines, fPicks, dir));
        });
    }

    /** 缺失前置提示窗：列出缺什么，可一键把能自动装的都装上 */
    private void showMissingDepsDialog(String reason, List<String> lines,
                                       Map<String, MinecraftService.ModVersion> picks, Path dir) {
        StringBuilder sb = new StringBuilder();
        if (reason != null && !reason.isBlank()) sb.append(reason).append("\n\n");
        sb.append("检测到缺失的必需前置 Mod：\n");
        for (String l : lines) sb.append("  · ").append(l).append('\n');
        if (!picks.isEmpty()) sb.append("\n是否现在自动下载安装？（只下载与当前游戏版本匹配的版本）");

        Stage st = new Stage();
        if (mainStage != null) st.initOwner(mainStage);
        st.initModality(Modality.APPLICATION_MODAL);
        st.setTitle("缺少前置 Mod");
        Label title = new Label("缺少前置 Mod");
        title.getStyleClass().add("h2");
        TextArea ta = new TextArea(sb.toString());
        ta.setEditable(false);
        ta.setWrapText(true);
        ta.setPrefRowCount(Math.min(14, lines.size() + 5));
        Button install = new Button(picks.isEmpty() ? "知道了" : "自动安装（" + picks.size() + " 个）");
        install.getStyleClass().add("accent-btn");
        Button later = new Button("稍后手动");
        later.getStyleClass().add("ghost-btn");
        install.setOnAction(e -> {
            st.close();
            if (!picks.isEmpty()) installMissingDeps(picks.values(), dir);
        });
        later.setOnAction(e -> st.close());
        HBox btns = new HBox(10);
        btns.setAlignment(Pos.CENTER_RIGHT);
        if (!picks.isEmpty()) btns.getChildren().add(later);
        btns.getChildren().add(install);
        VBox box = new VBox(12, title, ta, btns);
        box.setPadding(new Insets(16));
        box.getStyleClass().add("panel");
        Scene sc = new Scene(box, 640, Math.min(540, 230 + lines.size() * 24));
        if (mainScene != null) sc.getStylesheets().setAll(mainScene.getStylesheets());
        st.setScene(sc);
        st.show();
    }

    /** 逐个下载缺失前置（复用下载监控：悬浮球 + 下载详情页可见进度） */
    private void installMissingDeps(java.util.Collection<MinecraftService.ModVersion> picks, Path dir) {
        if (mc.monitor.running()) { showToast("已有下载任务正在进行，请稍后再试", true); return; }
        List<MinecraftService.ModVersion> todo = new ArrayList<>(picks);
        onDownloadStart("安装前置 Mod：" + todo.size() + " 个");
        mc.monitor.setPhase(MinecraftService.Phase.DOWNLOAD, "正在安装前置 Mod…");
        pool.submit(() -> {
            int ok = 0, fail = 0;
            for (MinecraftService.ModVersion v : todo) {
                if (mc.monitor.cancelRequested()) break;
                int batch = mc.monitor.addBatch(List.of(v.fileName()));
                mc.monitor.markDownloading(batch);
                try {
                    Path p = mc.downloadModSmart(v.fileName(), dir, List.of(v.fileUrl()), null).join();
                    mc.monitor.markDone(batch, p);
                    ok++;
                    log("已安装前置：" + v.fileName());
                } catch (Exception ex) {
                    Throwable c = ex.getCause() == null ? ex : ex.getCause();
                    mc.monitor.markFailed(batch, String.valueOf(c.getMessage()));
                    fail++;
                }
            }
            mc.monitor.finishOk();
            int okF = ok, failF = fail;
            Platform.runLater(() -> {
                onDownloadEnd();
                showToast("前置安装完成：成功 " + okF
                        + (failF > 0 ? "，失败 " + failF + "（可稍后手动安装）" : ""), failF > 0);
                refreshLocalModsIfVisible();
            });
        });
    }

    /** 如果版本设置页当前在显示，刷新它的 mods 列表 */
    private void refreshLocalModsIfVisible() {
        if (currentPage == verSetPage) {
            if (modList != null) refreshMods();
        }
    }

    /** 大数字格式化：1234 → 1234；12345 → 1.2万；1.2亿 */
    private static String fmtCount(long n) {
        if (n >= 100000000L) return String.format("%.1f亿", n / 100000000.0);
        if (n >= 10000L) return String.format("%.1f万", n / 10000.0);
        return String.valueOf(n);
    }

    /** Modrinth 的 ISO 时间（2026-01-02T15:04:05.000Z）截成 yyyy-MM-dd */
    private static String fmtDate(String iso) {
        if (iso == null || iso.length() < 10) return "未知日期";
        return iso.substring(0, 10);
    }

    /** Mod 搜索结果卡片（PCL2 风格）：大图标 + 标题/作者 + 简介 + 统计行 + 右上角星形收藏键 + 右侧详情 */
    private StackPane modCard(String kind, MinecraftService.ModSearchResult item, Runnable onOpen) {
        ImageView icon = new ImageView();
        icon.setFitWidth(56);
        icon.setFitHeight(56);
        icon.setPreserveRatio(true);
        icon.setSmooth(true);
        Rectangle iconClip = new Rectangle(56, 56);
        iconClip.setArcWidth(18);
        iconClip.setArcHeight(18);
        icon.setClip(iconClip);
        icon.setOpacity(0.0);   // 没图标时隐藏占位
        StackPane iconWrap = new StackPane(icon);
        iconWrap.setStyle("-fx-background-color: rgba(45,212,191,0.10); -fx-background-radius: 11;");
        iconWrap.setMinSize(56, 56);
        iconWrap.setMaxSize(56, 56);

        Label titleLbl = new Label(item.title());
        titleLbl.getStyleClass().add("mod-title");
        Label authorLbl = new Label(item.author() == null || item.author().isBlank() ? "" : "作者 " + item.author());
        authorLbl.getStyleClass().addAll("muted", "small");
        Label summaryLbl = new Label();
        summaryLbl.getStyleClass().addAll("muted", "small");
        summaryLbl.setWrapText(true);
        summaryLbl.setMaxWidth(620);
        String s = item.summary() == null ? "" : item.summary().replaceAll("\\s+", " ").trim();
        summaryLbl.setText(s.length() > 110 ? s.substring(0, 110) + "…" : s);
        Label statLbl = new Label("下载 " + fmtCount(item.downloads()) + " · 收藏 " + fmtCount(item.follows())
                + " · " + fmtDate(item.dateModified()) + " 更新");
        statLbl.getStyleClass().add("mod-stat");

        // 标签：加载器 + 分类（去重后最多 4 个）
        HBox tagRow = new HBox(6);
        tagRow.setAlignment(Pos.CENTER_LEFT);
        List<String> tags = new ArrayList<>();
        if (item.loaders() != null) tags.addAll(item.loaders());
        if (item.categories() != null) tags.addAll(item.categories());
        for (String t : tags.stream().distinct().limit(4).toList()) {
            Label chip = new Label(t);
            chip.getStyleClass().add("mod-tag");
            tagRow.getChildren().add(chip);
        }

        HBox subRow = new HBox(10, authorLbl, tagRow);
        subRow.setAlignment(Pos.CENTER_LEFT);
        VBox mid = new VBox(3, titleLbl, subRow, summaryLbl, statLbl);
        HBox.setHgrow(mid, Priority.ALWAYS);

        Label hintLbl = new Label("详情 ›");
        hintLbl.getStyleClass().addAll("muted", "small");

        /* ---- 星形收藏键（悬浮在卡片右上角）：
           未收藏：默认隐藏，鼠标悬停该卡片时显示空心星；
           已收藏：常驻黄色实心星。 ---- */
        SVGPath star = new SVGPath();
        star.setContent("M12 2l2.9 6.6 7.1.6-5.4 4.7 1.6 7-6.2-3.7-6.2 3.7 1.6-7L2 9.2l7.1-.6z");
        star.setStrokeWidth(1.6);
        star.setStrokeLineJoin(StrokeLineJoin.ROUND);
        StackPane starWrap = new StackPane(star);
        starWrap.setMinSize(30, 30);
        starWrap.setMaxSize(30, 30);   // 不加 max 会被 StackPane 拉伸填满卡片，星形跟着跑到正中
        starWrap.setPickOnBounds(true);   // 整块 30×30 都是点击热区
        starWrap.setCursor(Cursor.HAND);
        applyFavStar(star, kind, item);
        starWrap.setOnMouseClicked(e -> {
            e.consume();   // 别再触发卡片整行的打开详情
            toggleFav(kind, item);
            applyFavStar(star, kind, item);
            starWrap.setVisible(isFav(kind, item) || starWrap.isHover());
            // 收藏页里取消收藏后立即刷新列表
            if (favPage != null && downloadHubContentHolder != null
                    && downloadHubContentHolder.getChildren().contains(favPage)) refreshFavPage();
        });

        HBox box = new HBox(14, iconWrap, mid, hintLbl);
        box.setAlignment(Pos.CENTER_LEFT);
        box.setPadding(new Insets(14, 16, 14, 16));
        box.getStyleClass().add("mod-cell-card");
        box.setCursor(Cursor.HAND);
        // 单击卡片进入二级页（Mod 简介 + 版本列表），在二级页里选版本下载
        box.setOnMouseClicked(e -> onOpen.run());

        // 星形悬浮层钉在卡片右上角：已收藏常驻显示，未收藏仅悬停时出现
        StackPane card = new StackPane(box, starWrap);
        StackPane.setAlignment(starWrap, Pos.TOP_RIGHT);
        StackPane.setMargin(starWrap, new Insets(5, 12, 0, 0));
        starWrap.setVisible(isFav(kind, item));
        card.hoverProperty().addListener((o, was, now) ->
                starWrap.setVisible(now || isFav(kind, item)));

        // 异步加载图标
        if (item.iconUrl() != null && !item.iconUrl().isBlank()) {
            loadModIcon(item.iconUrl(), icon);
        }
        return card;
    }

    /* ==================== Mod 图标加载 ====================
     * Modrinth 的 icon_url 大多是 _96.webp 缩略图，JavaFX Image 不支持 WebP，
     * 直接 new Image(url) 会静默失败（只有 png 图标能显示）。
     * 这里后台下载字节后用 ImageIO（webp-imageio SPI）自解码成 BufferedImage 再转 JavaFX Image。 */
    private static final int ICON_CACHE_MAX = 300;
    private static final Map<String, Image> ICON_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<String, Image>(64, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, Image> e) {
                    return size() > ICON_CACHE_MAX;
                }
            });
    private static final Set<String> ICON_LOADING = ConcurrentHashMap.newKeySet();

        /** 同一 URL 的所有等待 view：下载完成后统一回填（只更新发起 view 会让下载期间新建的 view 永远 opacity=0 不显示） */
    private static final Map<String, Set<ImageView>> ICON_WAITERS = new ConcurrentHashMap<>();

    static {
        // 强制扫描 classpath 插件，确保 webp-imageio SPI 注册（缺 jar 时解码会返回 null）
        try { ImageIO.scanForPlugins(); } catch (Exception ignored) { }
    }

    private void loadModIcon(String url, ImageView view) {
        Image cached = ICON_CACHE.get(url);
        if (cached != null) {
            view.setImage(cached);
            view.setOpacity(1.0);
            return;
        }
        ICON_WAITERS.computeIfAbsent(url, k -> ConcurrentHashMap.newKeySet()).add(view);
        if (!ICON_LOADING.add(url)) return;   // 已在下载：view 已注册，完成时随 waiters 一起回填
                pool.execute(() -> {
            Image loaded = null;
            try {
                Path disk = iconDiskCacheDir().resolve(iconCacheKey(url) + ".img");
                byte[] data = null;
                if (Files.isRegularFile(disk)) {
                    try { data = Files.readAllBytes(disk); } catch (IOException ignored) { }
                }
                if (data == null) {   // 磁盘 miss 才走网络，下载成功回写磁盘（重启后秒出）
                    data = mc.fetchIcon(url);
                    if (data != null) {
                        try {
                            Files.createDirectories(disk.getParent());
                            Files.write(disk, data);
                        } catch (IOException ignored) { }
                    }
                }
                if (data != null) loaded = decodeFxImage(data);
            } catch (Exception ignored) { }
            Launcher.diag("loadModIcon done url=" + url + " ok=" + (loaded != null)
                    + " waiters=" + (ICON_WAITERS.get(url) == null ? 0 : ICON_WAITERS.get(url).size()));
            if (loaded != null) ICON_CACHE.put(url, loaded);   // 先入缓存再撤标记，堵住 miss 窗口
            ICON_LOADING.remove(url);
            Set<ImageView> waiters = ICON_WAITERS.remove(url);
            if (loaded == null || waiters == null) return;
            Image img = loaded;
            Platform.runLater(() -> {
                for (ImageView v : waiters) {
                    v.setImage(img);
                    v.setOpacity(1.0);
                }
            });
        });
    }

    /** 图标磁盘缓存目录：PCL2 式秒出的关键——重启后直接读盘，免重复走海外 CDN */
    private Path iconDiskCacheDir() {
        return mc.gameDir.resolve("cache").resolve("icons");
    }

    private static String iconCacheKey(String url) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(url.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(h.length * 2);
            for (byte b : h) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return "u" + Integer.toHexString(url.hashCode());
        }
    }

    /** 字节流解码为 JavaFX Image（png/jpg/gif/bmp/webp，webp 走 webp-imageio SPI） */
    private static Image decodeFxImage(byte[] data) throws IOException {
                BufferedImage bi = ImageIO.read(new ByteArrayInputStream(data));
        if (bi == null) {
            // 常见根因：运行 classpath 缺 lib/webp-imageio.jar → ImageIO 无 webp reader → 返回 null
            String magic = data.length >= 4 ? new String(data, 0, 4, StandardCharsets.ISO_8859_1) : "?";
            System.err.println("[icon] ImageIO decode failed: bytes=" + data.length + ", magic=" + magic);
            return null;
        }
        int w = bi.getWidth(), h = bi.getHeight();
        WritableImage img = new WritableImage(w, h);
        img.getPixelWriter().setPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(),
                bi.getRGB(0, 0, w, h, null, 0, w), 0, w);
        return img;
    }

    private void applyTypeFilter(String f) {
        typeFilter = f;
        filterManifest();
    }

    /* ==================== 设置页 ==================== */
    private VBox buildSettings() {
        Label title = new Label("设置");
        title.getStyleClass().add("h2");

        /* 游戏目录 */
        Label dirTip = new Label("游戏目录");
        dirTip.getStyleClass().add("muted");
        dirField = new TextField(mc.gameDir.toString());
        dirField.getStyleClass().add("dark-box");
        HBox.setHgrow(dirField, Priority.ALWAYS);
        dirField.setOnAction(e -> applyGameDir());
        Button dirBtn = new Button("浏览…");
        dirBtn.getStyleClass().add("ghost-btn");
        dirBtn.setOnAction(e -> browseDir());
        VBox dirCard = new VBox(10, dirTip, new HBox(10, dirField, dirBtn));
        dirCard.getStyleClass().add("card");

        /* 内存分配（PCL2 风格：自动配置/自定义单选 + 自定义行内嵌滑块 + 双数值 + 双色进度条）
           滑块范围 = [MC 最低内存, 本机物理内存]，启动时自动检测 */
        ToggleGroup glMemG = new ToggleGroup();
        glMemAuto = memRadioBtn("自动配置", glMemG, !"custom".equals(globalMemMode));
        glMemCustom = memRadioBtn("自定义", glMemG, "custom".equals(globalMemMode));
        glMemG.selectedToggleProperty().addListener((o, ov, nv) -> {
            if (nv == null) { ov.setSelected(true); return; }
            globalMemMode = nv == glMemCustom ? "custom" : "auto";
            memSlider.setDisable(!"custom".equals(globalMemMode));
            updateGlMemLabels();
            saveConfig();
        });

        int defMem = defaultMemory();
        memSlider = new Slider(minMemMB, maxMemMB, defMem);
        memSlider.setBlockIncrement(256);
        memSlider.setMaxWidth(Double.MAX_VALUE);
        memSlider.setDisable(!"custom".equals(globalMemMode));
        memSlider.valueProperty().addListener((o, a, b) -> {
            int mb = (int) (Math.round(b.doubleValue() / 256.0) * 256);
            mb = Math.max(minMemMB, Math.min(mb, maxMemMB));
            mc.memoryMB = mb;
            updateGlMemLabels();
            saveConfig();
        });
        // 默认 Slider 皮肤会把轨道画得比控件更宽（左右各溢出约 89px），
        // 使可视轨道比 thumb 的可拖动范围长；把滑块裁剪到自身边界即可让两者对齐。
        Rectangle memClip = new Rectangle();
        memClip.widthProperty().bind(memSlider.widthProperty());
        memClip.heightProperty().bind(memSlider.heightProperty());
        memSlider.setClip(memClip);

        HBox memCustomRow = new HBox(14, glMemCustom);
        HBox.setHgrow(memSlider, Priority.ALWAYS);
        memCustomRow.getChildren().add(memSlider);
        memCustomRow.setAlignment(Pos.CENTER_LEFT);

        memLabel = new Label(memRangeText());
        memLabel.getStyleClass().addAll("muted", "small");

        // 底部双数值（已使用内存 | 游戏分配）+ 双色进度条，与版本设置页一致
        Label glUsedCap = new Label("已使用内存");
        glUsedCap.getStyleClass().addAll("muted", "small");
        glMemUsed = new Label("");
        glMemUsed.getStyleClass().add("mem-value");
        VBox glUsedCol = new VBox(3, glUsedCap, glMemUsed);

        Label glAllocCap = new Label("游戏分配");
        glAllocCap.getStyleClass().addAll("muted", "small");
        glMemAlloc = new Label("");
        glMemAlloc.getStyleClass().addAll("mem-value", "accent-text");
        VBox glAllocCol = new VBox(3, glAllocCap, glMemAlloc);
        glAllocCol.setAlignment(Pos.CENTER_RIGHT);
        HBox.setHgrow(glUsedCol, Priority.ALWAYS);
        HBox memValues = new HBox(30, glUsedCol, glAllocCol);
        memValues.setAlignment(Pos.CENTER_LEFT);

        glMemAllocBar = new ProgressBar(0);
        glMemAllocBar.getStyleClass().add("progress-alloc");
        glMemAllocBar.setMaxWidth(Double.MAX_VALUE);
        glMemBar = new ProgressBar(0);
        glMemBar.getStyleClass().add("progress-used");
        glMemBar.setMaxWidth(Double.MAX_VALUE);
        StackPane memBarStack = new StackPane(glMemAllocBar, glMemBar);

        VBox memCard = new VBox(10,
                new Label("内存分配"),
                glMemAuto,
                memCustomRow,
                memLabel,
                memValues,
                memBarStack);
        memCard.getStyleClass().add("card");
        ((Label) memCard.getChildren().getFirst()).getStyleClass().add("bold");
        updateGlMemLabels();

        /* 启动选项（Java 运行环境 + 版本隔离） */
        Label javaTip = new Label("启动选项");
        javaTip.getStyleClass().add("muted");
        autoJavaBox = new CheckBox("自动选择最合适的 Java（推荐）");
        autoJavaBox.getStyleClass().add("dark-check");
        autoJavaBox.setSelected(true);
        autoJavaBox.setOnAction(e -> {
            mc.autoJava = autoJavaBox.isSelected();
            javaField.setDisable(mc.autoJava);
            saveConfig();
        });
        javaField = new TextField();
        javaField.getStyleClass().add("dark-box");
        javaField.setPromptText("手动指定 javaw.exe 路径");
        javaField.setDisable(true);
        HBox.setHgrow(javaField, Priority.ALWAYS);
        javaField.setOnAction(e -> { mc.javaPath = javaField.getText().trim(); saveConfig(); });
        Button javaBtn = new Button("浏览…");
        javaBtn.getStyleClass().add("ghost-btn");
        javaBtn.setOnAction(e -> browseJava());
        Button scanBtn = new Button("重新扫描");
        scanBtn.getStyleClass().add("ghost-btn");
        scanBtn.setOnAction(e -> rescanJava());
        javaScanInfo = new Label("");
        javaScanInfo.getStyleClass().addAll("muted", "small");
        // 版本隔离（全局开关）：各版本以 versions/<id> 作为游戏目录，Mod / 存档互不干扰；
        // 单个版本可在「版本设置 → 版本隔离」里单独覆盖（开启 / 关闭 / 跟随全局设置）
        CheckBox isoBox = new CheckBox("版本隔离（每个版本使用独立 Mod / 存档目录）");
        isoBox.getStyleClass().add("dark-check");
        isoBox.setSelected(globalIsolation);
        isoBox.setOnAction(e -> {
            globalIsolation = isoBox.isSelected();
            saveConfig();
            if (modList != null) refreshMods();
        });
        Label isoTip = new Label("开启后各版本以 versions/<版本号> 作为游戏目录，Mod 互不干扰；单个版本可在「版本设置 → 版本隔离」里单独覆盖。");
        isoTip.getStyleClass().addAll("muted", "small");
        isoTip.setWrapText(true);
        VBox javaCard = new VBox(10, javaTip, autoJavaBox,
                new HBox(10, javaField, javaBtn, scanBtn), javaScanInfo, isoBox, isoTip);
        javaCard.getStyleClass().add("card");

        /* 下载（PCL2 风格「下载」区块：下载源 / 线程数 / 速度限制 / 目标文件夹说明 / SSL） */
        Label dlTip = new Label("下载");
        dlTip.getStyleClass().add("bold");
        String[] srcOpts = {
                "智能测速（自动选最快，推荐）",
                "优先使用官方源，在加载缓慢时换用镜像源",
                "优先使用镜像源，在加载缓慢时换用官方源",
                "仅使用官方源",
                "仅使用镜像源"};

        Label fileSrcLb = new Label("文件下载源");
        fileSrcLb.getStyleClass().add("muted");
        fileSrcBox = new ComboBox<>();
        fileSrcBox.getStyleClass().addAll("dark-box", "compact-combo");
        fileSrcBox.getItems().setAll(srcOpts);
        fileSrcBox.setValue(srcModeText(mc.fileSourceMode));
        fileSrcBox.valueProperty().addListener((o, a, b) -> {
            if (b == null) return;
            mc.fileSourceMode = srcModeOf(b);
            saveConfig();
        });

        // 源下拉 + 立即测速：现场对比官方/镜像速度并写入测速缓存
        Button srcTestBtn = new Button("立即测速");
        srcTestBtn.getStyleClass().add("ghost-btn");
        srcTestBtn.setOnAction(e -> {
            srcTestBtn.setDisable(true);
            srcTestBtn.setText("测速中…");
            pool.submit(() -> {
                String r;
                try {
                    r = mc.speedTestReport();
                } catch (Exception ex) {
                    r = "测速失败：" + ex.getMessage();
                }
                final String msg = r;   // 单赋值点中转：r 在 try/catch 各赋值一次，不能被 lambda 捕获
                Platform.runLater(() -> {
                    alert("下载源测速", msg);
                    srcTestBtn.setText("立即测速");
                    srcTestBtn.setDisable(false);
                });
            });
        });
        HBox fileSrcRow = new HBox(10, fileSrcBox, srcTestBtn);

        Label metaSrcLb = new Label("版本列表源");
        metaSrcLb.getStyleClass().add("muted");
        metaSrcBox = new ComboBox<>();
        metaSrcBox.getStyleClass().addAll("dark-box", "compact-combo");
        metaSrcBox.getItems().setAll(srcOpts);
        metaSrcBox.setValue(srcModeText(mc.metaSourceMode));
        metaSrcBox.valueProperty().addListener((o, a, b) -> {
            if (b == null) return;
            mc.metaSourceMode = srcModeOf(b);
            saveConfig();
        });

        Label threadLb = new Label("最大线程数");
        threadLb.getStyleClass().add("muted");
        threadSlider = new Slider(1, 256, mc.downloadThreads);
        threadSlider.setBlockIncrement(1);
        threadSlider.setMaxWidth(Double.MAX_VALUE);
        clipSlider(threadSlider);
        threadValLb = new Label(String.valueOf(mc.downloadThreads));
        threadValLb.getStyleClass().addAll("muted", "small");
        threadValLb.setMinWidth(36);
        threadValLb.setAlignment(Pos.CENTER_RIGHT);
        threadSlider.valueProperty().addListener((o, a, b) -> {
            int n = (int) Math.round(b.doubleValue());
            mc.setDownloadThreads(n);
            threadValLb.setText(String.valueOf(n));
            saveConfig();
        });
        HBox threadRow = new HBox(10, threadSlider, threadValLb);
        HBox.setHgrow(threadSlider, Priority.ALWAYS);

        Label speedLb = new Label("速度限制");
        speedLb.getStyleClass().add("muted");
        speedSlider = new Slider(0, 100, sliderFromSpeedKb(mc.speedLimitKb));
        speedSlider.setBlockIncrement(1);
        speedSlider.setMaxWidth(Double.MAX_VALUE);
        clipSlider(speedSlider);
        speedValLb = new Label(speedText(mc.speedLimitKb));
        speedValLb.getStyleClass().addAll("muted", "small");
        speedValLb.setMinWidth(76);
        speedValLb.setAlignment(Pos.CENTER_RIGHT);
        speedSlider.valueProperty().addListener((o, a, b) -> {
            int pos = (int) Math.round(b.doubleValue());
            mc.setSpeedLimitKb(pos >= 100 ? 0 : speedKbFromSlider(pos));
            speedValLb.setText(speedText(mc.speedLimitKb));
            saveConfig();
        });
        HBox speedRow = new HBox(10, speedSlider, speedValLb);
        HBox.setHgrow(speedSlider, Priority.ALWAYS);

        Label dlDirLb = new Label("目标文件夹");
        dlDirLb.getStyleClass().add("muted");
        Label dlDirNote = new Label("请在 启动 → 版本选择 → 文件夹列表 中更改下载目标文件夹。\n"
                + "在某个文件夹或游戏版本上右键，即可选择打开对应文件夹。");
        dlDirNote.getStyleClass().addAll("muted-2", "small");
        dlDirNote.setWrapText(true);

        GridPane dlGrid = new GridPane();
        dlGrid.setHgap(16);
        dlGrid.setVgap(12);
        ColumnConstraints dlCol1 = new ColumnConstraints();
        dlCol1.setMinWidth(Region.USE_PREF_SIZE);
        ColumnConstraints dlCol2 = new ColumnConstraints();
        dlCol2.setHgrow(Priority.ALWAYS);
        dlCol2.setFillWidth(true);
        dlGrid.getColumnConstraints().addAll(dlCol1, dlCol2);
        dlGrid.addRow(0, fileSrcLb, fileSrcRow);
        dlGrid.addRow(1, metaSrcLb, metaSrcBox);
        dlGrid.addRow(2, threadLb, threadRow);
        dlGrid.addRow(3, speedLb, speedRow);
        dlGrid.addRow(4, dlDirLb, dlDirNote);
        GridPane.setValignment(fileSrcLb, VPos.CENTER);
        GridPane.setValignment(metaSrcLb, VPos.CENTER);
        GridPane.setValignment(threadLb, VPos.CENTER);
        GridPane.setValignment(speedLb, VPos.CENTER);
        GridPane.setValignment(dlDirLb, VPos.TOP);

        sslBox = new CheckBox("在正版登录时验证 SSL 证书");
        sslBox.getStyleClass().add("dark-check");
        sslBox.setSelected(MicrosoftAuth.verifySsl);
        sslBox.setOnAction(e -> { MicrosoftAuth.verifySsl = sslBox.isSelected(); saveConfig(); });

        VBox dlCard = new VBox(12, dlTip, dlGrid, sslBox);
        dlCard.getStyleClass().add("card");

        /* 网络：代理服务器 + 连通性诊断（下载 / 登录 / 资源站共用同一份代理设置） */
        Label netTip = new Label("网络代理");
        netTip.getStyleClass().add("bold");
        proxyCb = new CheckBox("启用代理服务器（下载、登录、资源站全部走代理）");
        proxyCb.getStyleClass().add("dark-check");
        proxyCb.setSelected(proxyEnabled);

        proxyTypeBox = new ComboBox<>();
        proxyTypeBox.getStyleClass().addAll("dark-box", "compact-combo");
        proxyTypeBox.getItems().setAll("HTTP / HTTPS 代理", "SOCKS5 代理");
        proxyTypeBox.getSelectionModel().select("socks5".equals(proxyType) ? 1 : 0);

        proxyHostField = new TextField(proxyHost);
        proxyHostField.getStyleClass().add("dark-box");
        proxyHostField.setPromptText("代理主机，例如 127.0.0.1");
        HBox.setHgrow(proxyHostField, Priority.ALWAYS);
        proxyPortField = new TextField(proxyPort > 0 ? String.valueOf(proxyPort) : "");
        proxyPortField.getStyleClass().add("dark-box");
        proxyPortField.setPromptText("端口");
        proxyPortField.setPrefWidth(96);
        proxyPortField.setMaxWidth(110);

        proxyUserField = new TextField(proxyUser);
        proxyUserField.getStyleClass().add("dark-box");
        proxyUserField.setPromptText("用户名（可选）");
        HBox.setHgrow(proxyUserField, Priority.ALWAYS);
        proxyPassField = new PasswordField();
        proxyPassField.getStyleClass().add("dark-box");
        proxyPassField.setPromptText("密码（可选）");
        HBox.setHgrow(proxyPassField, Priority.ALWAYS);

        Label ptLb = new Label("代理类型");
        ptLb.getStyleClass().addAll("muted", "small");
        Label phLb = new Label("地址与端口");
        phLb.getStyleClass().addAll("muted", "small");
        Label paLb = new Label("账号与密码");
        paLb.getStyleClass().addAll("muted", "small");

        GridPane proxyGrid = new GridPane();
        proxyGrid.setHgap(16);
        proxyGrid.setVgap(10);
        ColumnConstraints pc1 = new ColumnConstraints();
        pc1.setMinWidth(Region.USE_PREF_SIZE);
        ColumnConstraints pc2 = new ColumnConstraints();
        pc2.setHgrow(Priority.ALWAYS);
        pc2.setFillWidth(true);
        proxyGrid.getColumnConstraints().addAll(pc1, pc2);
        proxyGrid.addRow(0, ptLb, proxyTypeBox);
        proxyGrid.addRow(1, phLb, new HBox(10, proxyHostField, proxyPortField));
        proxyGrid.addRow(2, paLb, new HBox(10, proxyUserField, proxyPassField));
        GridPane.setValignment(ptLb, VPos.CENTER);
        GridPane.setValignment(phLb, VPos.CENTER);
        GridPane.setValignment(paLb, VPos.CENTER);

        Label proxyNote = new Label("本机地址（localhost / 127.0.0.1）自动直连；账号密码仅保存在本机 config.json 中。"
                + "改完立即生效，无需重启启动器。");
        proxyNote.getStyleClass().addAll("muted-2", "small");
        proxyNote.setWrapText(true);

        // 代理输入框联动：勾选/失焦/回车都重新应用一次（loading 期间不写配置）
        proxyCb.setOnAction(e -> onProxyEdited());
        proxyTypeBox.valueProperty().addListener((o, a, b) -> onProxyEdited());
        for (TextField f : List.of(proxyHostField, proxyPortField, proxyUserField, proxyPassField)) {
            f.setOnAction(e -> onProxyEdited());
            f.focusedProperty().addListener((o, a, b) -> { if (!Boolean.TRUE.equals(b)) onProxyEdited(); });
        }
        refreshProxyEnableState();

        /* ---- 网络诊断：各下载源 / 资源站的连通性与延迟 ---- */
        Label diagTip = new Label("网络诊断");
        diagTip.getStyleClass().add("bold");
        Label diagDesc = new Label("检测官方源、BMCLAPI 镜像、Modrinth、CurseForge 镜像是否可访问（并发探测，最慢 8 秒）。"
                + "启用代理后按当前代理配置检测，可用来确认代理是否真的起作用。");
        diagDesc.getStyleClass().addAll("muted-2", "small");
        diagDesc.setWrapText(true);
        netDiagBox = new VBox(6);
        netDiagBox.getChildren().add(diagHintLabel("尚未检测，点右侧「重新检测」开始"));
        Button diagBtn = new Button("重新检测");
        diagBtn.getStyleClass().add("ghost-btn");
        diagBtn.setMinWidth(Region.USE_PREF_SIZE);
        diagBtn.setOnAction(e -> runNetworkDiagnostics(diagBtn));
        Region diagSpacer = new Region();
        HBox.setHgrow(diagSpacer, Priority.ALWAYS);
        HBox diagHead = new HBox(10, diagTip, diagSpacer, diagBtn);
        diagHead.setAlignment(Pos.CENTER_LEFT);

        VBox netCard = new VBox(12, netTip, proxyCb, proxyGrid, proxyNote,
                new Separator(), diagHead, diagDesc, netDiagBox);
        netCard.getStyleClass().add("card");

        /* JVM 参数 */
        Label jvmTip = new Label("Java 虚拟机参数");
        jvmTip.getStyleClass().add("muted");
        jvmField = new TextField(mc.jvmArgs);
        jvmField.getStyleClass().add("dark-box");
        jvmField.setOnAction(e -> { mc.jvmArgs = jvmField.getText().trim(); saveConfig(); });

        /* 游戏窗口与启动行为 */
        Label winTip = new Label("游戏窗口与启动行为");
        winTip.getStyleClass().add("muted");
        Label winTitleLb = new Label("游戏窗口标题");
        winTitleLb.getStyleClass().addAll("muted", "small");
        winTitleField = new TextField(windowTitle);
        winTitleField.getStyleClass().add("dark-box");
        winTitleField.setPromptText("默认");
        winTitleField.setOnAction(e -> { windowTitle = winTitleField.getText().trim(); saveConfig(); });
        winTitleField.focusedProperty().addListener((o, a, b) -> {
            if (!Boolean.TRUE.equals(b)) { windowTitle = winTitleField.getText().trim(); saveConfig(); }
        });
        Label visLb = new Label("启动器可见性");
        visLb.getStyleClass().addAll("muted", "small");
        visBox = new ComboBox<>();
        visBox.getStyleClass().addAll("dark-box", "compact-combo");
        visBox.getItems().setAll("游戏启动后仍保持不变", "隐藏启动器（游戏退出后恢复）", "退出启动器（游戏继续运行）");
        visBox.setValue("keep".equals(launcherVis) ? visBox.getItems().get(0)
                : "hide".equals(launcherVis) ? visBox.getItems().get(1) : visBox.getItems().get(2));
        visBox.valueProperty().addListener((o, a, b) -> {
            if (b == null) return;
            launcherVis = b == visBox.getItems().get(0) ? "keep"
                    : b == visBox.getItems().get(1) ? "hide" : "exit";
            saveConfig();
        });
        Label priLb = new Label("进程优先级");
        priLb.getStyleClass().addAll("muted", "small");
        priBox = new ComboBox<>();
        priBox.getStyleClass().addAll("dark-box", "compact-combo");
        priBox.getItems().setAll("低", "中（平衡）", "高");
        priBox.setValue("low".equals(processPriority) ? "低"
                : "high".equals(processPriority) ? "高" : "中（平衡）");
        priBox.valueProperty().addListener((o, a, b) -> {
            if (b == null) return;
            processPriority = "低".equals(b) ? "low" : "高".equals(b) ? "high" : "normal";
            saveConfig();
        });
        Label sizeLb = new Label("窗口大小");
        sizeLb.getStyleClass().addAll("muted", "small");
        sizeBox = new ComboBox<>();
        sizeBox.getStyleClass().addAll("dark-box", "compact-combo");
        sizeBox.getItems().setAll("默认", "1600x900", "1920x1080", "2560x1440");
        // 「自定义」平时不在列表里，只有手拉过窗口（尺寸不匹配任何预设）才临时出现
        boolean customSize = windowSize != null && !windowSize.isBlank()
                && !"default".equals(windowSize) && !sizeBox.getItems().contains(windowSize);
        if (customSize) sizeBox.getItems().add("自定义");
        sizeBox.setValue(customSize ? "自定义"
                : "default".equals(windowSize) || windowSize == null || windowSize.isBlank()
                ? "默认" : windowSize);
        sizeBox.valueProperty().addListener((o, a, b) -> {
            if (b == null || loading || "自定义".equals(b)) return;   // 「自定义」只是显示态，不改窗口
            sizeBox.getItems().remove("自定义");                       // 选了具体尺寸后「自定义」自动消失
            windowSize = "默认".equals(b) ? "default" : b;
            saveConfig();
            applyLauncherWindowSize(windowSize);   // 作用对象是启动器主窗口
        });
        VBox winCard = new VBox(8, winTip, winTitleLb, winTitleField,
                visLb, visBox, priLb, priBox, sizeLb, sizeBox);
        winCard.getStyleClass().add("card");

        /* 启动器标题栏显示方式：无 / 默认 / 文本 / 图片 */
        Label titleTip = new Label("标题栏");
        titleTip.getStyleClass().add("muted");
        ToggleGroup titleTg = new ToggleGroup();
        RadioButton rbNone = new RadioButton("无");
        RadioButton rbDefault = new RadioButton("默认");
        RadioButton rbText = new RadioButton("文本");
        RadioButton rbImage = new RadioButton("图片");
        for (RadioButton rb : new RadioButton[]{rbNone, rbDefault, rbText, rbImage}) rb.setToggleGroup(titleTg);
        HBox titleOpts = new HBox(32, rbNone, rbDefault, rbText, rbImage);
        titleOpts.setAlignment(Pos.CENTER_LEFT);

        TextField titleTextF = new TextField(titleText);
        titleTextF.getStyleClass().add("dark-box");
        titleTextF.setPromptText("标题文字，留空则用默认标题");
        HBox.setHgrow(titleTextF, Priority.ALWAYS);
        HBox titleTextRow = new HBox(titleTextF);
        titleTextF.textProperty().addListener((o, a, b) -> {
            titleText = b == null ? "" : b.trim();
            saveConfig();
            refreshTitleText();
        });

        ImageView titlePrev = new ImageView();
        titlePrev.setFitHeight(30);
        titlePrev.setPreserveRatio(true);
        Image preTitleImg = loadTitleImage();
        if (preTitleImg != null) titlePrev.setImage(preTitleImg);
        Button titlePick = new Button("选择图片…");
        titlePick.getStyleClass().add("ghost-btn");
        Label titleImgNote = new Label(titleImage == null || titleImage.isBlank()
                ? "未选择（显示默认文字）" : titleImage.replaceAll(".*[\\\\/]", ""));
        titleImgNote.getStyleClass().addAll("muted-2", "small");
        Button titleClear = makeClearTitleImageBtn(titlePrev, titleImgNote);
        titleClear.setVisible(titleImage != null && !titleImage.isBlank());   // 未选图片时不显示
        titleClear.setManaged(titleClear.isVisible());
        titlePick.setOnAction(e -> {
            FileChooser fc = new FileChooser();
            fc.setTitle("选择标题栏图片");
            fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("图片", "*.png", "*.jpg", "*.jpeg", "*.gif", "*.bmp"));
            File f = fc.showOpenDialog(mainStage);
            if (f == null) return;
            Image im = new Image(f.toURI().toString());
            if (im.isError()) { showToast("无法读取该图片", true); return; }
            titleImage = f.getAbsolutePath();
            titlePrev.setImage(im);
            titleImgNote.setText(f.getName());
            titleClear.setVisible(true);
            titleClear.setManaged(true);
            saveConfig();
            refreshTitleText();
        });
        HBox titleImgRow = new HBox(12, titlePrev, titlePick, titleClear, titleImgNote);
        titleImgRow.setAlignment(Pos.CENTER_LEFT);

        Runnable syncTitleRows = () -> {
            boolean textOn = "text".equals(titleMode), imgOn = "image".equals(titleMode);
            titleTextRow.setVisible(textOn);
            titleTextRow.setManaged(textOn);
            titleImgRow.setVisible(imgOn);
            titleImgRow.setManaged(imgOn);
        };
        titleTg.selectedToggleProperty().addListener((o, a, b) -> {
            if (b == null) return;
            titleMode = b == rbNone ? "none" : b == rbText ? "text" : b == rbImage ? "image" : "default";
            syncTitleRows.run();
            saveConfig();
            refreshTitleText();
        });
        switch (titleMode == null ? "default" : titleMode) {
            case "none" -> rbNone.setSelected(true);
            case "text" -> rbText.setSelected(true);
            case "image" -> rbImage.setSelected(true);
            default -> rbDefault.setSelected(true);
        }
        syncTitleRows.run();
        VBox titleCard = new VBox(12, titleTip, titleOpts, titleTextRow, titleImgRow);
        titleCard.getStyleClass().add("card");

        /* 离线皮肤（占位） */
        Label skinTip = new Label("离线皮肤");
        skinTip.getStyleClass().add("muted");
        Label skinWarn = new Label("通过覆盖原版默认皮肤贴图实现；资源包或 Mod 自带同名贴图时会被其覆盖。");
        skinWarn.getStyleClass().addAll("small");
        skinWarn.setStyle("-fx-text-fill:#d97706; -fx-border-color:#d97706; -fx-border-width:0 0 0 3; -fx-padding:4 8;");
        skinBox = new ComboBox<>();
        skinBox.getStyleClass().addAll("dark-box", "compact-combo");
        skinBox.getItems().setAll("随机", "Steve", "Alex", "正版皮肤", "自定义");
        skinBox.setValue("random".equals(offlineSkin) ? "随机"
                : "steve".equals(offlineSkin) ? "Steve" : "alex".equals(offlineSkin) ? "Alex"
                : "official".equals(offlineSkin) ? "正版皮肤" : "自定义");
        skinBox.valueProperty().addListener((o, a, b) -> {
            if (b == null) return;
            offlineSkin = "随机".equals(b) ? "random" : "Steve".equals(b) ? "steve"
                    : "Alex".equals(b) ? "alex" : "正版皮肤".equals(b) ? "official" : "custom";
            saveConfig();
            refreshSkinPreview();
            refreshHomeAvatar();
        });
        Label skinNote = new Label("仅对离线模式生效。随机＝每次启动在 Steve/Alex/自定义皮肤中随机；"
                + "正版皮肤＝使用同名正版玩家的皮肤；自定义＝使用下方导入的皮肤");
        skinNote.getStyleClass().addAll("muted-2", "small");
        skinNote.setWrapText(true);
        Label skinImportLb = new Label("自定义皮肤");
        skinImportLb.getStyleClass().addAll("muted", "small");
        skinPreview = new ImageView();
        skinPreview.setFitWidth(64);
        skinPreview.setFitHeight(64);
        skinPreview.setPreserveRatio(true);
        skinPreview.setSmooth(false);
        skinImportBtn = new Button("导入皮肤 PNG…");
        skinImportBtn.getStyleClass().add("ghost-btn");
        skinImportBtn.setOnAction(e -> onImportSkin());
        skinFileNote = new Label("");
        skinFileNote.getStyleClass().addAll("muted-2", "small");
        skinFileNote.setWrapText(true);
        VBox skinFileBox = new VBox(6, skinImportBtn, skinFileNote);
        HBox.setHgrow(skinFileBox, Priority.ALWAYS);
        HBox skinRow = new HBox(12, skinPreview, skinFileBox);
        skinRow.setAlignment(Pos.CENTER_LEFT);
        VBox skinCard = new VBox(10, skinTip, skinWarn, skinBox, skinNote, skinImportLb, skinRow);
        skinCard.getStyleClass().add("card");
        refreshSkinPreview();

        /* 自定义背景图 */
        Label bgTip = new Label("自定义背景图");
        bgTip.getStyleClass().add("muted");
        bgThumb = new ImageView();
        bgThumb.setFitWidth(120);
        bgThumb.setFitHeight(68);
        bgThumb.setPreserveRatio(true);
        bgThumb.setVisible(false);
        bgThumb.setManaged(false);
        Button bgChooseBtn = new Button("选择背景图…");
        bgChooseBtn.getStyleClass().add("ghost-btn");
        bgChooseBtn.setOnAction(e -> onChooseBg());
        Button bgResetBtn = new Button("恢复默认");
        bgResetBtn.getStyleClass().add("ghost-btn");
        bgResetBtn.setOnAction(e -> onResetBg());
        Button bgFitBtn = new Button("按背景图比例适配窗口");
        bgFitBtn.getStyleClass().add("ghost-btn");
        bgFitBtn.setOnAction(e -> onFitWindowToBg());
        bgNote = new Label("");
        bgNote.getStyleClass().addAll("muted-2", "small");
        bgNote.setWrapText(true);
        HBox bgBtnRow = new HBox(10, bgChooseBtn, bgResetBtn, bgFitBtn);
        VBox bgBtnBox = new VBox(8, bgBtnRow, bgNote);
        HBox.setHgrow(bgBtnBox, Priority.ALWAYS);
        HBox bgRow = new HBox(12, bgThumb, bgBtnBox);
        bgRow.setAlignment(Pos.CENTER_LEFT);
        Label fitLb = new Label("自适应方式");
        fitLb.getStyleClass().addAll("muted", "small");
        bgFitBox = new ComboBox<>();
        bgFitBox.getStyleClass().addAll("dark-box", "compact-combo");
        bgFitBox.getItems().setAll(BG_FIT_TEXTS);
        bgFitBox.setValue(bgFitText(bgFitMode));
        bgFitBox.valueProperty().addListener((o, a, b) -> {
            if (b == null) return;
            bgFitMode = bgFitKey(b);
            applyCustomBg();   // 立即按新方式重铺背景
            saveConfig();
        });
        HBox fitRow = new HBox(10, fitLb, bgFitBox);
        Label dimLb = new Label("背景蒙版");
        dimLb.getStyleClass().addAll("muted", "small");
        Label dimValLb = new Label(Math.round(customBgDim * 100) + "%");
        dimValLb.getStyleClass().addAll("muted", "small");
        dimValLb.setMinWidth(Region.USE_PREF_SIZE);
        dimSlider = new Slider(0, 80, Math.round(customBgDim * 100));
        dimSlider.getStyleClass().add("dark-box");
        // 默认 Slider 皮肤会把轨道画得比控件更宽，裁剪到自身边界让可见轨道与可拖动范围对齐
        Rectangle dimClip = new Rectangle();
        dimClip.widthProperty().bind(dimSlider.widthProperty());
        dimClip.heightProperty().bind(dimSlider.heightProperty());
        dimSlider.setClip(dimClip);
        dimSlider.valueProperty().addListener((o, a, b) -> {
            int pct = (int) Math.round(b.doubleValue());
            if (bgDim != null) bgDim.setOpacity(pct / 100.0);   // 拖动实时预览
            dimValLb.setText(pct + "%");
            if (!dimSlider.isValueChanging()) {
                customBgDim = pct / 100.0;
                saveConfig();
            }
            // 蒙版是整窗蒙版：卡片/导航栏玻璃采样自 bgWrap 快照（含蒙版层），
            // 蒙版一变必须作废采样源重合成，玻璃才随蒙版一起变灰/变亮；
            // 文字主题（rootPane.setStyle 全树失效）也随蒙版亮度跟随。
            // 快照+磨砂较贵，拖动时节流 150ms，松手（isValueChanging=false）必收尾一次
            long now = System.currentTimeMillis();
            if (bgLayer != null && bgLayer.isVisible()
                    && (!dimSlider.isValueChanging() || now - glassDimTick > 150)) {
                glassDimTick = now;
                regenGlassBackdrop();
                applyGlassStyle();
                applyAdaptiveTextColors();
            }
        });
        HBox dimRow = new HBox(10, dimLb, dimSlider, dimValLb);
        HBox.setHgrow(dimSlider, Priority.ALWAYS);
        VBox bgCard = new VBox(10, bgTip, bgRow, fitRow, dimRow);
        bgCard.getStyleClass().add("card");
        refreshBgPreview();

        /* 背景音乐 */
        Label musicTip = new Label("背景音乐");
        musicTip.getStyleClass().add("muted");
        musicFileLb = new Label(musicFile.isBlank() ? "未选择音乐" : Path.of(musicFile).getFileName().toString());
        musicFileLb.getStyleClass().addAll("muted-2", "small");
        Button musicPickBtn = new Button("选择音乐…");
        musicPickBtn.getStyleClass().add("ghost-btn");
        musicPickBtn.setOnAction(e -> onChooseMusic());
        Button musicRefreshBtn = new Button("刷新");
        musicRefreshBtn.getStyleClass().add("ghost-btn");
        musicRefreshBtn.setOnAction(e -> {
            int old = Math.max(0, musicIndex);
            refreshPlaylist();
            if (musicPlaylist.isEmpty()) {
                stopBgMusic();
            } else if (bgPlayer == null) {
                playIndex(Math.min(old, musicPlaylist.size() - 1));
            }
            refreshMusicRow();
            log("播放列表已刷新：" + musicPlaylist.size() + " 首");
        });
        Button musicRemoveBtn = new Button("清空背景音乐");
        musicRemoveBtn.getStyleClass().add("danger-btn");
        musicRemoveBtn.setOnAction(e -> onRemoveMusic());
        Button musicOpenDirBtn = new Button("打开文件夹");
        musicOpenDirBtn.getStyleClass().add("ghost-btn");
        musicOpenDirBtn.setOnAction(e -> {
            try {
                String d = !musicDir.isBlank() ? musicDir
                        : (!musicFile.isBlank() && Path.of(musicFile).getParent() != null
                                ? Path.of(musicFile).getParent().toString() : null);
                if (d == null) { alert("还没有选择音乐", "请先选择音乐文件或文件夹"); return; }
                java.awt.Desktop.getDesktop().open(new java.io.File(d));
            } catch (Exception ex) { log("打开文件夹失败：" + ex.getMessage()); }
        });
        Button musicPrevBtn = new Button("⏮");
        musicPrevBtn.getStyleClass().add("ghost-btn");
        musicPrevBtn.setOnAction(e -> prevMusic());
        Button musicNextBtn = new Button("⏭");
        musicNextBtn.getStyleClass().add("ghost-btn");
        musicNextBtn.setOnAction(e -> nextMusic());
        Label musicVolLb = new Label("音量");
        musicVolLb.getStyleClass().addAll("muted", "small");
        musicVolSlider = new Slider(0, 100, Math.round(musicVolume * 100));
        musicVolSlider.getStyleClass().add("dark-box");
        musicVolSlider.setPrefWidth(150);
        // 与背景蒙版滑条同款裁剪：默认皮肤轨道比控件宽，裁到自身边界对齐可拖范围
        Rectangle musicClip = new Rectangle();
        musicClip.widthProperty().bind(musicVolSlider.widthProperty());
        musicClip.heightProperty().bind(musicVolSlider.heightProperty());
        musicVolSlider.setClip(musicClip);
        musicVolSlider.valueProperty().addListener((o, a, b) -> {
            musicVolume = b.doubleValue() / 100.0;
            if (bgPlayer != null) bgPlayer.setVolume(musicVolume);
            if (!musicVolSlider.isValueChanging()) saveConfig();
        });
        musicShuffleCb = new CheckBox("随机");
        musicShuffleCb.getStyleClass().add("dark-check");
        musicShuffleCb.setSelected(musicShuffle);
        musicShuffleCb.setOnAction(e -> { musicShuffle = musicShuffleCb.isSelected(); saveConfig(); });
        musicLoopCb = new CheckBox("循环播放");
        musicLoopCb.getStyleClass().add("dark-check");
        musicLoopCb.setSelected(musicLoop);
        musicLoopCb.setOnAction(e -> {
            musicLoop = musicLoopCb.isSelected();
            // 单曲才原地循环；多曲循环靠 onEndOfMedia 切歌回绕
            if (bgPlayer != null) bgPlayer.setCycleCount(
                    musicLoop && musicPlaylist.size() == 1 ? javafx.scene.media.MediaPlayer.INDEFINITE : 1);
            saveConfig();
        });
        musicAutoCb = new CheckBox("启动时自动播放");
        musicAutoCb.getStyleClass().add("dark-check");
        musicAutoCb.setSelected(musicAutoPlay);
        musicAutoCb.setOnAction(e -> { musicAutoPlay = musicAutoCb.isSelected(); saveConfig(); });
        // 游戏联动（二选一）：勾选一项会自动取消另一项，都不勾则游戏启动/退出不联动音乐
        musicPlayGameCb = new CheckBox("游戏启动后自动开始播放，游戏退出后自动暂停播放");
        musicPlayGameCb.getStyleClass().add("dark-check");
        musicPlayGameCb.setSelected(musicPlayOnLaunch);
        musicPlayGameCb.setOnAction(e -> {
            musicPlayOnLaunch = musicPlayGameCb.isSelected();
            if (musicPlayOnLaunch) {
                musicPauseOnLaunch = false;
                musicPauseGameCb.setSelected(false);
            }
            saveConfig();
        });
        musicPauseGameCb = new CheckBox("游戏启动后自动暂停播放，游戏退出后自动开始播放");
        musicPauseGameCb.getStyleClass().add("dark-check");
        musicPauseGameCb.setSelected(musicPauseOnLaunch);
        musicPauseGameCb.setOnAction(e -> {
            musicPauseOnLaunch = musicPauseGameCb.isSelected();
            if (musicPauseOnLaunch) {
                musicPlayOnLaunch = false;
                musicPlayGameCb.setSelected(false);
            }
            saveConfig();
        });
        musicStatusLb = new Label("");
        musicStatusLb.getStyleClass().addAll("muted-2", "small");
        HBox musicRow1 = new HBox(10, musicFileLb, musicPickBtn, musicRefreshBtn, musicOpenDirBtn, musicRemoveBtn);
        HBox.setHgrow(musicFileLb, Priority.ALWAYS);
        musicRow1.setAlignment(Pos.CENTER_LEFT);
        HBox musicRow2 = new HBox(10, musicPrevBtn, musicNextBtn, musicVolLb, musicVolSlider,
                musicShuffleCb, musicLoopCb);
        musicRow2.setAlignment(Pos.CENTER_LEFT);
        VBox musicRow3 = new VBox(8, musicAutoCb, musicPlayGameCb, musicPauseGameCb);
        musicRow3.setAlignment(Pos.CENTER_LEFT);
        VBox musicCard = new VBox(10, musicTip, musicRow1, musicRow2, musicRow3, musicStatusLb);
        // 与其他设置区块一致：普通玻璃卡片，不加深色底，文字沿用主题色
        musicCard.getStyleClass().add("card");
        refreshMusicRow();

        /* 高级选项 */
        Label advTip = new Label("高级选项");
        advTip.getStyleClass().add("muted");
        Label gameArgsLb = new Label("游戏参数");
        gameArgsLb.getStyleClass().addAll("muted", "small");
        gameArgsField = new TextField(gameArgs);
        gameArgsField.getStyleClass().add("dark-box");
        gameArgsField.setPromptText("拼接在启动参数末尾，空格分隔");
        gameArgsField.setOnAction(e -> { gameArgs = gameArgsField.getText().trim(); saveConfig(); });
        Label preCmdLb = new Label("启动前执行命令");
        preCmdLb.getStyleClass().addAll("muted", "small");
        preCmdField = new TextField(preLaunchCmd);
        preCmdField.getStyleClass().add("dark-box");
        preCmdField.setPromptText("例如 echo hello 或 start \"\" 某程序.exe");
        preCmdField.setOnAction(e -> { preLaunchCmd = preCmdField.getText().trim(); saveConfig(); });
        Label gcLb = new Label("内存管理");
        gcLb.getStyleClass().addAll("muted", "small");
        gcBox = new ComboBox<>();
        gcBox.getStyleClass().addAll("dark-box", "compact-combo");
        gcBox.getItems().setAll("默认", "调优 G1GC（推荐）", "ZGC（低延迟）", "Shenandoah");
        gcBox.setValue("g1".equals(gcMode) ? gcBox.getItems().get(1)
                : "zgc".equals(gcMode) ? gcBox.getItems().get(2)
                : "shenandoah".equals(gcMode) ? gcBox.getItems().get(3) : gcBox.getItems().get(0));
        gcBox.valueProperty().addListener((o, a, b) -> {
            if (b == null) return;
            gcMode = b == gcBox.getItems().get(0) ? "default"
                    : b == gcBox.getItems().get(1) ? "g1"
                    : b == gcBox.getItems().get(2) ? "zgc" : "shenandoah";
            saveConfig();
        });
        // 下拉框默认会被按钮单元格撑得比输入框高：统一绑成与同页文本输入框等高
        for (ComboBox<?> cb : List.of(visBox, priBox, sizeBox, skinBox, gcBox, bgFitBox, fileSrcBox, metaSrcBox,
                proxyTypeBox)) {
            cb.prefHeightProperty().bind(winTitleField.heightProperty());
            cb.minHeightProperty().bind(winTitleField.heightProperty());
            cb.maxHeightProperty().bind(winTitleField.heightProperty());
        }
        chkLaunchWrap = new CheckBox("禁用 Java Launch Wrapper");
        chkLaunchWrap.getStyleClass().add("dark-check");
        chkLaunchWrap.setSelected(disableLaunchWrapper);
        chkLaunchWrap.setOnAction(e -> { disableLaunchWrapper = chkLaunchWrap.isSelected(); saveConfig(); });
        Label wrapNote = new Label("旧版 Forge 由 LaunchWrapper 启动；勾选后跳过 LaunchWrapper 直接以原版主类启动，"
                + "Mod 不会加载，仅用于排障");
        wrapNote.getStyleClass().addAll("muted-2", "small");
        wrapNote.setWrapText(true);
        chkLwjglAgent = new CheckBox("禁用 LWJGL Unsafe Agent");
        chkLwjglAgent.getStyleClass().add("dark-check");
        chkLwjglAgent.setSelected(disableLwjglAgent);
        chkLwjglAgent.setOnAction(e -> { disableLwjglAgent = chkLwjglAgent.isSelected(); saveConfig(); });
        Label lwjglNote = new Label("默认注入 LWJGL Unsafe Agent，放开 sun.misc.Unsafe 内存访问限制"
                + "（新版 Java 运行旧版 LWJGL 需要）；勾选后不再注入");
        lwjglNote.getStyleClass().addAll("muted-2", "small");
        lwjglNote.setWrapText(true);
        chkHighGpu = new CheckBox("使用高性能显卡");
        chkHighGpu.getStyleClass().add("dark-check");
        chkHighGpu.setSelected(highPerfGpu);
        chkHighGpu.setOnAction(e -> { highPerfGpu = chkHighGpu.isSelected(); saveConfig(); });
        Label gpuNote = new Label("启动游戏时为游戏 Java 设置 Windows 高性能显卡偏好");
        gpuNote.getStyleClass().addAll("muted-2", "small");
        Label advInfo = new Label("版本独立设置中还有更多高级选项可供调整。");
        advInfo.getStyleClass().addAll("muted", "small");
        Button vsShortcutBtn = new Button("→ 版本独立设置");
        vsShortcutBtn.getStyleClass().add("accent-btn");
        vsShortcutBtn.setOnAction(e -> { showPage(verSetPage, "版本设置"); refreshVerSettings(); });
        VBox advCard = new VBox(10, advTip, jvmTip, jvmField,
                gameArgsLb, gameArgsField, preCmdLb, preCmdField,
                gcLb, gcBox,
                new VBox(2, chkLaunchWrap, wrapNote),
                new VBox(2, chkLwjglAgent, lwjglNote),
                new VBox(2, chkHighGpu, gpuNote),
                advInfo, vsShortcutBtn);
        advCard.getStyleClass().add("card");

        /* 启动游戏前进行内存优化（挂到内存卡） */
        memOptBox = new CheckBox("启动游戏前进行内存优化");
        memOptBox.getStyleClass().add("dark-check");
        memOptBox.setSelected(memOptimize);
        memOptBox.setOnAction(e -> { memOptimize = memOptBox.isSelected(); saveConfig(); });
        memCard.getChildren().add(memOptBox);

        /* 关于与更新（自更新：Gitee 优先、GitHub 回退） */
        Label aboutTip = new Label("关于与更新");
        aboutTip.getStyleClass().add("muted");
        Label curVerLb = new Label(I18n.t("当前版本：") + "v" + Launcher.VERSION);
        curVerLb.getStyleClass().addAll("muted", "small");
        Button checkUpdBtn = new Button("检查更新");
        checkUpdBtn.getStyleClass().add("accent-btn");
        checkUpdBtn.setOnAction(e -> {
            checkUpdBtn.setDisable(true);
            checkUpdBtn.setText("检查中…");
            pool.submit(() -> {
                UpdateChecker.Latest l = null;
                String ferr = null;
                try {
                    l = UpdateChecker.check(Launcher.VERSION);
                } catch (Exception ex) {
                    ferr = ex.getMessage();
                }
                final UpdateChecker.Latest fl = l;
                final String fErr = ferr;
                Platform.runLater(() -> {
                    checkUpdBtn.setText("检查更新");
                    checkUpdBtn.setDisable(false);
                    if (fErr != null) {
                        showUpdateDialog("检查更新失败", "网络不通或仓库不可达", fErr, null);
                    } else if (fl == null) {
                        showUpdateDialog("已是最新版本", "v" + Launcher.VERSION,
                                "当前已是最新版本，无需更新。", null);
                    } else {
                        showUpdateFoundDialog(fl);
                    }
                });
            });
        });
        Button changelogBtn = new Button("更新日志");
        changelogBtn.getStyleClass().add("ghost-btn");
        changelogBtn.setOnAction(e -> showChangelogDialog());
        HBox aboutBtns = new HBox(10, checkUpdBtn, changelogBtn);
        aboutBtns.setAlignment(Pos.CENTER_LEFT);
        // 更新提示方式（下拉）：自动下载 / 显示提示 / 仅重大漏洞更新 / 关闭
        Label updModeTip = new Label("更新提示");
        updModeTip.getStyleClass().add("muted");
        javafx.scene.control.ComboBox<String> updModeBox = new javafx.scene.control.ComboBox<>(
                javafx.collections.FXCollections.observableArrayList(
                        "有新版本时自动下载", "有新版本时显示提示",
                        "仅在重大漏洞更新时显示提示", "关闭更新提示"));
        updModeBox.getStyleClass().add("dark-combo");
        updModeBox.setPrefWidth(230);
        updModeBox.setValue(switch (updateMode) {
            case "auto" -> "有新版本时自动下载";
            case "critical" -> "仅在重大漏洞更新时显示提示";
            case "off" -> "关闭更新提示";
            default -> "有新版本时显示提示";
        });
        updModeBox.setOnAction(e -> {
            String newMode = switch (updModeBox.getValue()) {
                case "有新版本时自动下载" -> "auto";
                case "仅在重大漏洞更新时显示提示" -> "critical";
                case "关闭更新提示" -> "off";
                default -> "notify";
            };
            // 关闭更新提示：先弹红色警告确认，取消则还原为原来的选项
            if ("off".equals(newMode) && !"off".equals(updateMode)) {
                boolean ok = confirmWarning(
                        "若选择此项，即使在启动器将来出现严重问题时，你也无法获取更新并获得修复。\n"
                                + "例如，如果官方修改了登录方式，从而导致现有启动器无法登录，"
                                + "你可能就会因为无法更新而无法开始游戏。\n\n"
                                + "一般选择「仅在重大漏洞更新时显示提示」就可以让你尽量不受打扰了。\n"
                                + "除非你在制作服务器整合包，或时常手动更新启动器，否则极度不推荐选择此项！");
                if (!ok) {
                    updModeBox.setValue(switch (updateMode) {
                        case "auto" -> "有新版本时自动下载";
                        case "critical" -> "仅在重大漏洞更新时显示提示";
                        default -> "有新版本时显示提示";
                    });
                    return;
                }
            }
            updateMode = newMode;
            saveConfig();
        });
        HBox updModeRow = new HBox(10, updModeTip, updModeBox);
        updModeRow.setAlignment(Pos.CENTER_LEFT);
        /* ---- 界面语言（切换后重启生效） ---- */
        Label langTip = new Label(I18n.t("界面语言"));
        langTip.getStyleClass().add("muted");
        javafx.scene.control.ComboBox<String> langBox = new javafx.scene.control.ComboBox<>(
                javafx.collections.FXCollections.observableArrayList("中文", "English", "日本語"));
        langBox.getStyleClass().add("dark-combo");
        langBox.setPrefWidth(160);
        langBox.setValue(switch (uiLang) {
            case "en" -> "English";
            case "ja" -> "日本語";
            default -> "中文";
        });
        langBox.setOnAction(e -> {
            String sel = langBox.getValue();
            String code = "English".equals(sel) ? "en" : "日本語".equals(sel) ? "ja" : "zh";
            if (code.equals(uiLang)) return;
            switchLanguage(code);   // 即时重建 UI，无需重启启动器
        });
        HBox langRow = new HBox(10, langTip, langBox);
        langRow.setAlignment(Pos.CENTER_LEFT);
        langRow.setVisible(false);   // 语言切换入口暂时隐藏（词条补全中）；恢复：下方 aboutCard 里加回 langRow
        langRow.setManaged(false);

        VBox aboutCard = new VBox(10, aboutTip, curVerLb, aboutBtns, updModeRow);
        aboutCard.getStyleClass().add("card");

        /* ---- 设置备份（导出 / 导入 config.json） ---- */
        Label bakTip = new Label("设置备份");
        bakTip.getStyleClass().add("muted");
        Label bakDesc = new Label("把当前全部设置（版本备注、收藏、联机配置、外观等）导出为单个备份文件；导入后重启启动器生效，导入前会自动留一份 config.json.bak 保险");
        bakDesc.getStyleClass().addAll("muted", "small");
        bakDesc.setWrapText(true);
        Button exportCfgBtn = new Button("导出设置…");
        exportCfgBtn.getStyleClass().add("accent-btn");
        exportCfgBtn.setOnAction(e -> onExportSettings(exportCfgBtn));
        Button importCfgBtn = new Button("导入设置…");
        importCfgBtn.getStyleClass().add("ghost-btn");
        importCfgBtn.setOnAction(e -> onImportSettings(importCfgBtn));
        HBox bakBtns = new HBox(10, exportCfgBtn, importCfgBtn);
        bakBtns.setAlignment(Pos.CENTER_LEFT);
        VBox bakCard = new VBox(10, bakTip, bakDesc, bakBtns);
        bakCard.getStyleClass().add("card");

        /* ---- 缓存清理（日志 / Java 扫描缓存 / 下载缓存） ---- */
        Label cacheTip = new Label("缓存清理");
        cacheTip.getStyleClass().add("muted");
        Label cacheDesc = new Label("删除启动器日志（yhcl.log）、Java 扫描缓存、Mod 信息缓存。"
                + "不会删除 cache 目录（图标 / 皮肤 / 音乐 / 游戏 Java 运行时）、存档、Mod、整合包和设置。");
        cacheDesc.getStyleClass().addAll("muted", "small");
        cacheDesc.setWrapText(true);
        Button clearCacheBtn = new Button("删除缓存");
        clearCacheBtn.getStyleClass().add("ghost-btn");
        clearCacheBtn.setOnAction(e -> onClearCache(clearCacheBtn));
        VBox cacheCard = new VBox(10, cacheTip, cacheDesc, clearCacheBtn);
        cacheCard.getStyleClass().add("card");

        /* ---- 内存优化（同 PCL2 百宝箱：清空待机缓存「已缓存」） ---- */
        Label memOptTip = new Label("内存优化");
        memOptTip.getStyleClass().add("muted");
        Label memOptInfo = new Label(memLabelText());
        memOptInfo.getStyleClass().addAll("muted", "small");
        Button memOptBtn = new Button("立即优化");
        memOptBtn.getStyleClass().add("accent-btn");
        HBox memOptRow = new HBox(10, memOptBtn, memOptInfo);
        memOptRow.setAlignment(Pos.CENTER_LEFT);
        memOptBtn.setOnAction(e -> optimizeMemory(memOptBtn, memOptInfo));
        VBox memOptCard = new VBox(10, memOptTip, memOptRow);
        memOptCard.getStyleClass().add("card");

        /* 存档备份入口已移到「游戏管理 → 存档」页（buildSavesBackupCard） */


        /* ---- 问题反馈（GitHub / Gitee Issues，自动附带诊断信息） ---- */
        Label fbTip = new Label("问题反馈");
        fbTip.getStyleClass().add("muted");
        Label fbDesc = new Label("遇到 Bug 可以一键提交：会自动带上启动器版本、系统、Java 和最近的日志，"
                + "打开页面后补充问题描述即可。也可以先「复制诊断信息」再自行发到群里。");
        fbDesc.getStyleClass().addAll("muted", "small");
        fbDesc.setWrapText(true);
        Button fbGhBtn = new Button("在 GitHub 反馈");
        fbGhBtn.getStyleClass().add("ghost-btn");
        fbGhBtn.setOnAction(e -> openIssueFeedback(true));
        Button fbGiteeBtn = new Button("在 Gitee 反馈");
        fbGiteeBtn.getStyleClass().add("ghost-btn");
        fbGiteeBtn.setOnAction(e -> openIssueFeedback(false));
        Button fbCopyBtn = new Button("复制诊断信息");
        fbCopyBtn.getStyleClass().add("ghost-btn");
        fbCopyBtn.setOnAction(e -> copyDiagnostics(fbCopyBtn));
        HBox fbBtns = new HBox(10, fbGhBtn, fbGiteeBtn, fbCopyBtn);
        fbBtns.setAlignment(Pos.CENTER_LEFT);
        VBox fbCard = new VBox(10, fbTip, fbDesc, fbBtns);
        fbCard.getStyleClass().add("card");

        /* 设置页分类：启动 / 个性化 / 其他（左侧切换，右侧显示对应卡片） */
        VBox cardHost = new VBox(16);
        cardHost.getStyleClass().add("panel");
        ScrollPane scroll = new ScrollPane(cardHost);
        wrapScroll(scroll);
        settingsScroll = scroll;

        List<Node> startCards = List.of(memCard, javaCard, dlCard, netCard, winCard, dirCard);
        List<Node> customCards = List.of(titleCard, skinCard, bgCard, musicCard);
        List<Node> otherCards = List.of(advCard, bakCard, cacheCard, memOptCard, fbCard, aboutCard);

        ToggleGroup catTg = new ToggleGroup();
        ToggleButton catStart = settingsCatButton("启动", catTg);
        ToggleButton catCustom = settingsCatButton("个性化", catTg);
        ToggleButton catOther = settingsCatButton("其他", catTg);
        HBox catNav = new HBox(8, catStart, catCustom, catOther);
        catNav.setAlignment(Pos.CENTER_LEFT);
        for (Node n : startCards) settingCatOf.put(n, catStart);
        for (Node n : customCards) settingCatOf.put(n, catCustom);
        for (Node n : otherCards) settingCatOf.put(n, catOther);

        Runnable[] switchCat = new Runnable[1];
        switchCat[0] = () -> {
            Toggle t = catTg.getSelectedToggle();
            cardHost.getChildren().setAll(t == catCustom ? customCards
                    : t == catOther ? otherCards : startCards);
            scroll.setVvalue(0);
        };
        catTg.selectedToggleProperty().addListener((o, a, b) -> {
            if (b == null) {   // 不允许取消选中，保持始终有一个分类
                if (a != null) a.setSelected(true);
                return;
            }
            switchCat[0].run();
        });
        catStart.setSelected(true);
        switchCat[0].run();

        // 全局搜索：设置页各项都能搜到，回车跳转并定位到对应卡片
        cardHitsByKind.put("settings", List.of(
                settingHit("游戏目录", "设置 · 游戏文件夹位置", dirCard,
                        "目录 文件夹 路径 minecraft gameDir .minecraft 位置"),
                settingHit("内存分配", "设置 · 自动配置 / 自定义 / 启动前内存优化", memCard,
                        "内存 分配 自动配置 自定义 内存优化 Xmx 已使用 占用"),
                settingHit("Java 运行环境", "设置 · 自动选择 / 手动路径 / 重新扫描", javaCard,
                        "java jdk jre 运行环境 路径 自动选择 重新扫描 扫描"),
                settingHit("版本隔离", "设置 · 每个版本独立 Mod / 存档目录", javaCard,
                        "隔离 独立目录 mods 存档 互不干扰"),
                settingHit("下载设置", "设置 · 下载源 / 线程数 / 速度限制 / SSL", dlCard,
                        "下载 下载源 镜像 官方 测速 线程 并发 速度 限速 SSL 证书 目标文件夹"),
                settingHit("网络代理", "设置 · HTTP / SOCKS5 代理服务器", netCard,
                        "代理 proxy socks5 http 网络 端口 账号 密码 梯子"),
                settingHit("网络诊断", "设置 · 各下载源 / 资源站连通性检测", netCard,
                        "诊断 网络 连通性 延迟 ping 可用 官方 镜像 modrinth curseforge 检测"),
                settingHit("Java 虚拟机参数", "设置 · JVM 参数", advCard,
                        "jvm 虚拟机 参数 启动参数 Xmx Xms 垃圾回收"),
                settingHit("游戏窗口与启动行为", "设置 · 窗口标题 / 可见性 / 优先级 / 分辨率", winCard,
                        "窗口 标题 自定义信息 可见性 隐藏 退出 进程 优先级 大小 分辨率 1600 1920 2560"),
                settingHit("离线皮肤", "设置 · Steve / Alex / 正版 / 自定义皮肤", skinCard,
                        "皮肤 steve alex 正版 自定义 导入 png 离线"),
                settingHit("自定义背景图", "设置 · 背景图 / 蒙版浓度 / 适配窗口", bgCard,
                        "背景 背景图 蒙版 透明度 浓度 适配 恢复默认"),
                settingHit("背景音乐", "设置 · 播放列表 / 音量 / 随机 / 循环 / 游戏联动", musicCard,
                        "音乐 背景音乐 播放 音量 随机 循环 自动播放 游戏联动 上一首 下一首"),
                settingHit("高级选项", "设置 · GC / Agent / 高性能显卡 / 启动前命令", advCard,
                        "高级 gc g1gc zgc shenandoah launchwrapper agent unsaf agent 显卡 独显 高性能 启动前 命令 游戏参数"),
                settingHit("关于与更新", "设置 · 检查更新 / 更新日志 / 当前版本", aboutCard,
                        "关于 更新 检查更新 更新日志 版本 about"),
                settingHit("设置备份", "设置 · 导出 / 导入全部设置", bakCard,
                        "备份 导出 导入 config 迁移 恢复设置"),
                settingHit("缓存清理", "设置 · 删除日志与扫描缓存", cacheCard,
                        "缓存 清理 删除 日志 log yhcl.log java.cache 扫描缓存"),
                settingHit("问题反馈", "设置 · 提交 Bug / 附带诊断信息", fbCard,
                        "反馈 问题 bug 提交 issue github gitee 报告 日志 诊断")));

        VBox body = new VBox(14, catNav, scroll);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        VBox.setVgrow(body, Priority.ALWAYS);
        VBox page = new VBox(14, title, body);
        VBox.setVgrow(page, Priority.ALWAYS);
        return page;
    }

    /** 设置页分类按钮（横向排列：启动 / 个性化 / 其他） */
    private ToggleButton settingsCatButton(String text, ToggleGroup tg) {
        ToggleButton b = new ToggleButton(text);
        b.setToggleGroup(tg);
        b.getStyleClass().add("cat-btn");
        return b;
    }

    /** 设置项搜索条目：跳转设置页、滚动到对应卡片并高亮 */
    private SearchHit settingHit(String label, String hint, Node card, String keywords) {
        return new SearchHit(label, hint, () -> openSettingCard(card, label), keywords);
    }

    /* ==================== 网络代理与诊断 ==================== */

    /** 代理输入变化：读控件 → 应用给 MinecraftService → 记住并保存 */
    private void onProxyEdited() {
        if (loading || proxyCb == null) return;
        proxyEnabled = proxyCb.isSelected();
        proxyType = proxyTypeBox.getSelectionModel().getSelectedIndex() == 1 ? "socks5" : "http";
        proxyHost = proxyHostField.getText() == null ? "" : proxyHostField.getText().trim();
        String pt = proxyPortField.getText() == null ? "" : proxyPortField.getText().trim();
        try {
            proxyPort = pt.isEmpty() ? 0 : Integer.parseInt(pt);
        } catch (NumberFormatException ex) {
            proxyPort = 0;   // 端口乱填按未配置处理（等价直连）
        }
        proxyUser = proxyUserField.getText() == null ? "" : proxyUserField.getText().trim();
        proxyPass = proxyPassField.getText() == null ? "" : proxyPassField.getText();
        refreshProxyEnableState();
        MinecraftService.applyProxy(proxyEnabled, proxyType, proxyHost, proxyPort, proxyUser, proxyPass);
        saveConfig();
    }

    /** 未启用代理时把其余输入框置灰 */
    private void refreshProxyEnableState() {
        boolean on = proxyCb != null && proxyCb.isSelected();
        for (Node n : new Node[] { proxyTypeBox, proxyHostField, proxyPortField,
                proxyUserField, proxyPassField }) {
            if (n != null) n.setDisable(!on);
        }
    }

    /** 网络诊断区域的提示文字 */
    private static Label diagHintLabel(String text) {
        Label l = new Label(text);
        l.getStyleClass().addAll("muted-2", "small");
        return l;
    }

    /** 后台并发探测各服务连通性，回到 UI 线程刷新结果行 */
    private void runNetworkDiagnostics(Button btn) {
        if (netDiagBox == null) return;
        btn.setDisable(true);
        btn.setText("检测中…");
        netDiagBox.getChildren().setAll(diagHintLabel("正在检测（" + MinecraftService.proxyLabel() + "）…"));
        pool.submit(() -> {
            List<MinecraftService.DiagResult> res = List.of();
            try {
                res = mc.networkDiagnostics();
            } catch (Exception ex) {
                log("网络诊断失败：" + ex.getMessage());
            }
            final List<MinecraftService.DiagResult> finalRes = res;
            Platform.runLater(() -> {
                netDiagBox.getChildren().clear();
                if (finalRes.isEmpty()) netDiagBox.getChildren().add(diagHintLabel("检测失败：网络不可达"));
                for (MinecraftService.DiagResult r : finalRes) {
                    Label nm = new Label(r.name());
                    nm.getStyleClass().add("small");
                    nm.setMinWidth(150);
                    Label st = new Label(r.ok() ? "可用" : "不可用");
                    st.getStyleClass().addAll("small", r.ok() ? "accent-text" : "amber-text");
                    st.setMinWidth(44);
                    Label dt = new Label(r.ms() + " ms · " + r.detail());
                    dt.getStyleClass().addAll("small", "muted-2");
                    HBox row = new HBox(10, nm, st, dt);
                    row.setAlignment(Pos.CENTER_LEFT);
                    netDiagBox.getChildren().add(row);
                }
                btn.setText("重新检测");
                btn.setDisable(false);
            });
        });
    }

    private void openSettingCard(Node card, String name) {
        showPage(settingsPage, "设置");
        if (card == null) return;
        // 目标卡片可能在别的分类里：先切到它所在的分类，再滚动定位
        ToggleButton cat = settingCatOf.get(card);
        if (cat != null && !cat.isSelected()) cat.setSelected(true);
        Platform.runLater(() -> {
            if (settingsScroll != null && settingsScroll.getContent() instanceof Parent content) {
                content.applyCss();
                content.layout();
                Bounds cb = card.localToScene(card.getBoundsInLocal());
                Bounds vb = settingsScroll.localToScene(settingsScroll.getBoundsInLocal());
                double contentH = content.getBoundsInLocal().getHeight();
                double viewH = settingsScroll.getViewportBounds().getHeight();
                double scrollable = Math.max(1, contentH - viewH);
                double y = cb.getMinY() - vb.getMinY() + settingsScroll.getVvalue() * scrollable;
                settingsScroll.setVvalue(Math.max(0, Math.min(1, (y - 20) / scrollable)));
            }
            // 高亮目标卡片 1.5 秒
            String old = card.getStyle();
            card.setStyle("-fx-border-color: #2dd4bf; -fx-border-width: 2; -fx-border-radius: 14;");
            PauseTransition pt = new PauseTransition(Duration.seconds(1.5));
            pt.setOnFinished(ev -> card.setStyle(old == null ? "" : old));
            pt.play();
            showToast("已定位设置项：" + name, false);
        });
    }

    private void applyGameDir() {
        String t = dirField.getText().trim();
        if (!t.isEmpty()) {
            mc.gameDir = Path.of(t);
            saveConfig();
            refreshInstalled();
        }
    }

    /* ==================== 设置页「下载」区块辅助 ==================== */

    /** 源选择模式 → 下拉框文案 */
    private static String srcModeText(String mode) {
        return switch (mode) {
            case "auto" -> "智能测速（自动选最快，推荐）";
            case "mirror_first" -> "优先使用镜像源，在加载缓慢时换用官方源";
            case "official_only" -> "仅使用官方源";
            case "mirror_only" -> "仅使用镜像源";
            default -> "优先使用官方源，在加载缓慢时换用镜像源";
        };
    }

    /** 下拉框文案 → 源选择模式 */
    private static String srcModeOf(String text) {
        return switch (text) {
            case "智能测速（自动选最快，推荐）" -> "auto";
            case "优先使用镜像源，在加载缓慢时换用官方源" -> "mirror_first";
            case "仅使用官方源" -> "official_only";
            case "仅使用镜像源" -> "mirror_only";
            default -> "official_first";
        };
    }

        /** 旧配置迁移：没有独立的源选择字段时，默认镜像优先（官方源国内直连太慢） */
    private static String normSrcMode(String saved, boolean legacyUseMirror) {
        if ("auto".equals(saved) || "official_first".equals(saved) || "mirror_first".equals(saved)
                || "official_only".equals(saved) || "mirror_only".equals(saved)) return saved;
        return "mirror_first";
    }

    /* 速度限制滑块：位置 0~100 对数映射到 0.1KB/s ~ 100MB/s，位置 100 = 无限制 */
    private static final double SPEED_MIN_KB = 0.1, SPEED_MAX_KB = 100 * 1024;

    private static double speedKbFromSlider(double pos) {
        double kb = SPEED_MIN_KB * Math.pow(SPEED_MAX_KB / SPEED_MIN_KB, pos / 100.0);
        // 取 2 位有效数字，避免出现 17.3642KB/s 这类值
        double mag = Math.pow(10, Math.floor(Math.log10(kb)) - 1);
        return Math.round(kb / mag) * mag;
    }

    private static double sliderFromSpeedKb(double kb) {
        if (kb <= 0) return 100;
        double p = 100.0 * Math.log(kb / SPEED_MIN_KB) / Math.log(SPEED_MAX_KB / SPEED_MIN_KB);
        return Math.max(0, Math.min(100, p));
    }

    private static String speedText(double kbPerSec) {
        if (kbPerSec <= 0) return "无限制";
        return kbPerSec < 1024 ? trimZero(kbPerSec) + " KB/s" : trimZero(kbPerSec / 1024) + " MB/s";
    }

    private static String trimZero(double v) {
        String s = String.format(Locale.ROOT, "%.1f", v);
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }

    /** 默认 Slider 皮肤会把轨道画得比控件更宽（左右各溢出约 89px），
     *  使可视轨道比 thumb 的可拖动范围长；把滑块裁剪到自身边界即可让两者对齐。 */
    private static void clipSlider(Slider s) {
        Rectangle clip = new Rectangle();
        clip.widthProperty().bind(s.widthProperty());
        clip.heightProperty().bind(s.heightProperty());
        s.setClip(clip);
    }

    /* ==================== 截图页面 ==================== */
    private VBox buildShots() {
        Label title = new Label("截图");
        title.getStyleClass().add("h2");

        /* ---- Tab：截图 | 存档 ---- */
        shotsTabG = new ToggleGroup();
        ToggleButton tabShots = chipBtn("截图", shotsTabG, true);
        ToggleButton tabSaves = chipBtn("存档", shotsTabG, false);
        HBox tabs = new HBox(8, tabShots, tabSaves);
        tabs.setAlignment(Pos.CENTER_LEFT);

        /* ---- 截图区 ---- */
        Button refresh = new Button("刷新");
        refresh.getStyleClass().add("ghost-btn");
        refresh.setOnAction(e -> refreshShots());
        Button openDir = new Button("打开截图目录");
        openDir.getStyleClass().add("ghost-btn");
        openDir.setOnAction(e -> {
            List<Path> dirs = shotsDirs();
            Path target = dirs.isEmpty() ? mc.gameDir.resolve("screenshots") : dirs.get(0);
            Path t = target;
            pool.submit(() -> {
                try {
                    Files.createDirectories(t);
                    Desktop.getDesktop().open(t.toFile());
                } catch (Exception ex) {
                    Platform.runLater(() -> showToast("打开目录失败：" + ex.getMessage(), true));
                }
            });
        });
        HBox bar = new HBox(10, refresh, openDir);
        bar.setAlignment(Pos.CENTER_LEFT);

        shotsStatus = new Label("点击左侧「游戏管理」自动识别游戏截图文件夹");
        shotsStatus.getStyleClass().addAll("muted", "small");

        shotsGrid = new FlowPane(12, 12);
        shotsGrid.setPrefWrapLength(960);
        shotsBody = new VBox(14, bar, shotsStatus, shotsGrid);

        /* ---- 存档区（世界列表：打开 / 备份 / 删除） ---- */
        Button savesRefresh = new Button("刷新");
        savesRefresh.getStyleClass().add("ghost-btn");
        savesRefresh.setOnAction(e -> refreshSaves());
        Button importSavesBtn = new Button("从 zip 导入");
        importSavesBtn.getStyleClass().add("ghost-btn");
        importSavesBtn.setOnAction(e -> importWorldZip());
        Button savesOpenDir = new Button("打开 saves 目录");
        savesOpenDir.getStyleClass().add("ghost-btn");
        savesOpenDir.setOnAction(e -> {
            Path t = mc.gameDir.resolve("saves");
            pool.submit(() -> {
                try {
                    Files.createDirectories(t);
                    Desktop.getDesktop().open(t.toFile());
                } catch (Exception ex) {
                    Platform.runLater(() -> showToast("打开目录失败：" + ex.getMessage(), true));
                }
            });
        });
        HBox savesBar = new HBox(10, savesRefresh, importSavesBtn, savesOpenDir);
        savesBar.setAlignment(Pos.CENTER_LEFT);
        savesStatus = new Label("扫描游戏目录与各版本隔离目录下的世界存档（含 level.dat 的目录）");
        savesStatus.getStyleClass().addAll("muted", "small");
        savesBox = new VBox(8);
        /** 存档备份卡片：立即备份 / 恢复最近备份 / 打开备份文件夹 / 自动备份开关 */
        savesBody = new VBox(14, savesBar, buildSavesBackupCard(), savesStatus, savesBox);
        savesBody.setVisible(false);
        savesBody.setManaged(false);

        shotsTabG.selectedToggleProperty().addListener((o, ov, nv) -> {
            boolean isShots = nv == tabShots;
            shotsBody.setVisible(isShots);
            shotsBody.setManaged(isShots);
            savesBody.setVisible(!isShots);
            savesBody.setManaged(!isShots);
            if (!isShots) refreshSaves();   // 切到存档自动扫描
        });

        VBox listContent = new VBox(14, title, tabs, shotsBody, savesBody);
        ScrollPane scroll = new ScrollPane(listContent);
        wrapScroll(scroll);

        VBox panel = new VBox(scroll);
        panel.getStyleClass().add("panel");
        VBox.setVgrow(scroll, Priority.ALWAYS);
        VBox.setVgrow(panel, Priority.ALWAYS);
        return panel;
    }

    /* ==================== 皮肤创作页面 ==================== */

    private VBox buildSkin() {
        Label title = new Label("皮肤");
        title.getStyleClass().add("h2");
        Label sub = new Label("64×64 像素皮肤编辑器：左键绘制、右键拖动平移，保存后立即应用到离线皮肤与首页头像");
        sub.getStyleClass().addAll("muted", "small");
        sub.setWrapText(true);

        /* ---- 工具行 ---- */
        ToggleGroup tools = new ToggleGroup();
        skinToolPencil = skinToolBtn("铅笔", tools, true);
        skinToolEraser = skinToolBtn("橡皮", tools, false);
        skinToolPicker = skinToolBtn("吸管", tools, false);
        skinToolFill = skinToolBtn("填充", tools, false);
        ToggleGroup viewGroup = new ToggleGroup();
        skinViewFlat = skinViewBtn("平面图", viewGroup, true);
        skinView3d = skinViewBtn("3D", viewGroup, false);
        Region toolSpacer = new Region();
        HBox.setHgrow(toolSpacer, Priority.ALWAYS);
        HBox toolRow = new HBox(6, skinToolPencil, skinToolEraser, skinToolPicker, skinToolFill,
                toolSpacer, skinViewFlat, skinView3d);
        toolRow.setAlignment(Pos.CENTER_LEFT);

        skinColorPicker = new ColorPicker(Color.web("#3b82f6"));
        skinColorPicker.getStyleClass().add("dark-box");
        skinColorPicker.setPrefWidth(104);
        skinUndoBtn = new Button("撤销");
        skinUndoBtn.getStyleClass().add("ghost-btn");
        skinUndoBtn.setOnAction(e -> undoSkin());
        skinRedoBtn = new Button("重做");
        skinRedoBtn.getStyleClass().add("ghost-btn");
        skinRedoBtn.setOnAction(e -> redoSkin());
        updateSkinUndoButtons();
        HBox colorRow = new HBox(6);
        colorRow.setAlignment(Pos.CENTER_LEFT);
        colorRow.getChildren().add(skinColorPicker);
        String[] preset = {"#ffffff", "#1f1f1f", "#f2c29b", "#8b5a3c", "#3b82f6", "#ef4444"};
        for (String hex : preset) {
            Button sw = new Button();
            sw.setMinSize(18, 18);
            sw.setPrefSize(18, 18);
            sw.setStyle("-fx-background-color:" + hex + "; -fx-background-radius: 5; -fx-cursor: hand;"
                    + "-fx-border-color: rgba(0,0,0,0.28); -fx-border-radius: 5; -fx-padding: 0;");
            sw.setOnAction(e -> skinColorPicker.setValue(Color.web(hex)));
            colorRow.getChildren().add(sw);
        }
        colorRow.getChildren().addAll(skinUndoBtn, skinRedoBtn);

        /* ---- 画布 ---- */
        skinCanvas = new Canvas(64 * SKIN_ZOOM, 64 * SKIN_ZOOM);
        skinCanvas.setCursor(Cursor.CROSSHAIR);
        skinCanvas.setOnMousePressed(e -> {
            if (e.getButton() == MouseButton.SECONDARY) {   // 右键拖动平移画布
                skinPanAnchorX = e.getSceneX();
                skinPanAnchorY = e.getSceneY();
                skinPanBaseX = skinCanvas.getTranslateX();
                skinPanBaseY = skinCanvas.getTranslateY();
                skinLastX = -1;
                skinLastY = -1;
                skinCanvas.setCursor(Cursor.CLOSED_HAND);
                return;
            }
            int x = skinPointX(e.getX()), y = skinPointY(e.getY());
            if ("picker".equals(skinTool())) {
                pickSkinColor(x, y);
                return;
            }
            if (e.getButton() != MouseButton.PRIMARY) return;
            pushSkinUndo();
            if ("fill".equals(skinTool())) {
                skinFloodFill(x, y, skinArgb());
            } else {
                skinPaint(x, y, "eraser".equals(skinTool()) ? 0 : skinArgb());
                skinLastX = x;
                skinLastY = y;
            }
            redrawSkin();
            updateSkinStatus(x, y);
        });
        skinCanvas.setOnMouseDragged(e -> {
            if (e.isSecondaryButtonDown()) {   // 右键拖动：平移整张皮肤图
                skinCanvas.setTranslateX(skinPanBaseX + e.getSceneX() - skinPanAnchorX);
                skinCanvas.setTranslateY(skinPanBaseY + e.getSceneY() - skinPanAnchorY);
                clampSkinPan();
                return;
            }
            int x = skinPointX(e.getX()), y = skinPointY(e.getY());
            updateSkinStatus(x, y);
            if (!e.isPrimaryButtonDown()) return;
            String tool = skinTool();
            if ("picker".equals(tool) || "fill".equals(tool)) return;
            int argb = "eraser".equals(tool) ? 0 : skinArgb();
            if (skinLastX >= 0) skinLine(skinLastX, skinLastY, x, y, argb);
            else skinPaint(x, y, argb);
            skinLastX = x;
            skinLastY = y;
            redrawSkin();
        });
        skinCanvas.setOnMouseReleased(e -> {
            skinLastX = -1;
            skinLastY = -1;
            skinCanvas.setCursor(Cursor.CROSSHAIR);
        });
        skinCanvas.setOnMouseMoved(e -> updateSkinStatus(skinPointX(e.getX()), skinPointY(e.getY())));
        skinCanvas.setOnMouseExited(e -> updateSkinStatusHint());

        skin3dCanvas = new Canvas(64 * SKIN_ZOOM, 64 * SKIN_ZOOM);
        skin3dCanvas.setCursor(Cursor.OPEN_HAND);
        skin3dCanvas.setVisible(false);
        skin3dCanvas.setOnMousePressed(e -> {
            if (e.getButton() == MouseButton.SECONDARY) {   // 右键拖动平移 3D 模型
                skin3dPanAnchorX = e.getSceneX();
                skin3dPanAnchorY = e.getSceneY();
                skin3dPanBaseX = skin3dCanvas.getTranslateX();
                skin3dPanBaseY = skin3dCanvas.getTranslateY();
                skin3dCanvas.setCursor(Cursor.MOVE);
                return;
            }
            skinDragX = e.getX();
            skinDragY = e.getY();
            skin3dCanvas.setCursor(Cursor.CLOSED_HAND);
        });
        skin3dCanvas.setOnMouseDragged(e -> {
            if (e.isSecondaryButtonDown()) {   // 右键拖动：平移模型位置
                skin3dCanvas.setTranslateX(skin3dPanBaseX + e.getSceneX() - skin3dPanAnchorX);
                skin3dCanvas.setTranslateY(skin3dPanBaseY + e.getSceneY() - skin3dPanAnchorY);
                clampSkinPan();
                return;
            }
            skinYaw += (e.getX() - skinDragX) * 0.7;
            skinPitch = Math.max(-35, Math.min(35, skinPitch + (e.getY() - skinDragY) * 0.4));
            skinDragX = e.getX();
            skinDragY = e.getY();
            renderSkin3d();
        });
        skin3dCanvas.setOnMouseReleased(e -> skin3dCanvas.setCursor(Cursor.OPEN_HAND));
        skin3dCanvas.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2) {
                skinYaw = -26;
                skinPitch = 8;
                resetSkinView();   // 双击复位视角、缩放与平移
                renderSkin3d();
            }
        });
        installSkinViewZoom(skinCanvas);
        installSkinViewZoom(skin3dCanvas);
        skinViewZoom = 1.0;   // 页面重建时画布尺寸重置，缩放倍数同步复位

        StackPane canvasBox = new StackPane(skinCanvas, skin3dCanvas);
        canvasBox.setPadding(new Insets(10));
        canvasBox.setStyle("-fx-background-color: rgba(8, 18, 24, 0.5); -fx-background-radius: 14;");
        // 滚轮放大后画布会超出卡片：裁剪到卡片范围，避免盖住其他控件
        Rectangle canvasClip = new Rectangle();
        canvasClip.widthProperty().bind(canvasBox.widthProperty());
        canvasClip.heightProperty().bind(canvasBox.heightProperty());
        canvasBox.setClip(canvasClip);
        // 画布固定高度：禁止父布局把它压扁（否则画布会溢出卡片、盖住下方文字）；宽度可随卡片伸展，画布居中
        canvasBox.setMinSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        canvasBox.setMaxSize(Double.MAX_VALUE, Region.USE_PREF_SIZE);
        skinCanvasBox = canvasBox;

        viewGroup.selectedToggleProperty().addListener((o, ov, nv) -> {
            if (nv == null && ov != null) {
                ov.setSelected(true);
                return;
            }
            boolean d3 = nv == skinView3d;
            skinCanvas.setVisible(!d3);
            skin3dCanvas.setVisible(d3);
            resetSkinView();   // 切视图复位缩放/平移，保证另一个视图看到完整模型
            if (d3) renderSkin3d();
            else redrawSkin();
            updateSkinStatusHint();
        });

        skinEditorStatus = new Label();
        skinEditorStatus.getStyleClass().addAll("muted", "small");
        skinEditorStatus.setWrapText(true);
        updateSkinStatusHint();

        VBox canvasCard = new VBox(10, toolRow, colorRow, canvasBox);
        canvasCard.getStyleClass().add("card");
        canvasCard.setStyle("-fx-padding: 14;");
        VBox left = new VBox(10, title, sub, canvasCard, skinEditorStatus);

        /* ---- 右侧：预览 ---- */
        skinHeadPreview = new ImageView();
        skinHeadPreview.setFitWidth(40);
        skinHeadPreview.setFitHeight(40);
        skinHeadPreview.setSmooth(false);
        skinBodyPreview = new ImageView();
        skinBodyPreview.setFitWidth(40);
        skinBodyPreview.setFitHeight(80);
        skinBodyPreview.setSmooth(false);
        Label headLb = new Label("头像");
        headLb.getStyleClass().addAll("muted-2", "small");
        Label bodyLb = new Label("正面");
        bodyLb.getStyleClass().addAll("muted-2", "small");
        VBox headBox = new VBox(6, headLb, skinHeadPreview);
        headBox.setAlignment(Pos.TOP_CENTER);
        VBox bodyBox = new VBox(6, bodyLb, skinBodyPreview);
        bodyBox.setAlignment(Pos.TOP_CENTER);
        HBox pvRow = new HBox(20, headBox, bodyBox);
        pvRow.setAlignment(Pos.CENTER_LEFT);
        Label pvTitle = new Label("预览");
        pvTitle.getStyleClass().add("h2");
        VBox previewCard = new VBox(8, pvTitle, pvRow);
        previewCard.getStyleClass().add("card");
        previewCard.setStyle("-fx-padding: 10;");

        /* ---- 右侧：模板 ---- */
        Label tplTitle = new Label("模板");
        tplTitle.getStyleClass().add("h2");
        Button tplBlank = skinTplBtn("空白");
        tplBlank.setOnAction(e -> loadSkinTemplate("blank"));
        Button tplSteve = skinTplBtn("Steve");
        tplSteve.setOnAction(e -> loadSkinTemplate("steve"));
        Button tplAlex = skinTplBtn("Alex");
        tplAlex.setOnAction(e -> loadSkinTemplate("alex"));
        Button tplCurrent = skinTplBtn("当前皮肤");
        tplCurrent.setOnAction(e -> loadSkinTemplate("current"));
        FlowPane tplGrid = new FlowPane(8, 8, tplBlank, tplSteve, tplAlex, tplCurrent);
        tplGrid.setPrefWrapLength(240);
        Button importBtn = new Button("导入 PNG…");
        importBtn.getStyleClass().add("ghost-btn");
        importBtn.setMaxWidth(Double.MAX_VALUE);
        importBtn.setOnAction(e -> onSkinEditorImport());
        VBox tplCard = new VBox(8, tplTitle, tplGrid, importBtn);
        tplCard.getStyleClass().add("card");
        tplCard.setStyle("-fx-padding: 10;");

        /* ---- 右侧：保存 ---- */
        Label saveTitle = new Label("保存");
        saveTitle.getStyleClass().add("h2");
        Button applyBtn = new Button("保存并应用");
        applyBtn.getStyleClass().add("accent-btn");
        applyBtn.setMaxWidth(Double.MAX_VALUE);
        applyBtn.setOnAction(e -> applySkinFromEditor());
        Button exportBtn = new Button("导出 PNG…");
        exportBtn.getStyleClass().add("ghost-btn");
        exportBtn.setMaxWidth(Double.MAX_VALUE);
        exportBtn.setOnAction(e -> exportSkin());
        skinSavedNote = new Label();
        skinSavedNote.getStyleClass().addAll("muted-2", "small");
        skinSavedNote.setWrapText(true);
        VBox saveCard = new VBox(8, saveTitle, applyBtn, exportBtn, skinSavedNote);
        saveCard.getStyleClass().add("card");
        saveCard.setStyle("-fx-padding: 10;");

        VBox right = new VBox(6, previewCard, tplCard, saveCard);
        right.setPrefWidth(286);
        right.setMinWidth(266);

        HBox body = new HBox(18, left, right);
        body.setAlignment(Pos.TOP_LEFT);
        HBox.setHgrow(left, Priority.ALWAYS);

        VBox panel = new VBox(body);
        panel.getStyleClass().add("panel");
        panel.setStyle("-fx-padding: 16;");
        panel.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
        VBox.setVgrow(panel, Priority.ALWAYS);
        initSkinEditor();
        return panel;
    }

    /** 平面图 / 3D 画布共用滚轮缩放：以画布中心为锚点，范围 0.75×～2.5× */
    private void installSkinViewZoom(Canvas canvas) {
        canvas.setOnScroll(e -> {
            if (e.getDeltaY() == 0) return;
            double next = skinViewZoom * (e.getDeltaY() > 0 ? 1.12 : 1 / 1.12);
            skinViewZoom = Math.max(0.75, Math.min(2.5, next));
            if (skinCanvas != null) {
                skinCanvas.setScaleX(skinViewZoom);
                skinCanvas.setScaleY(skinViewZoom);
            }
            if (skin3dCanvas != null) {
                skin3dCanvas.setScaleX(skinViewZoom);
                skin3dCanvas.setScaleY(skinViewZoom);
            }
            if (skinViewZoom <= 1.0) {   // 缩小到完整可见：居中
                if (skinCanvas != null) { skinCanvas.setTranslateX(0); skinCanvas.setTranslateY(0); }
                if (skin3dCanvas != null) { skin3dCanvas.setTranslateX(0); skin3dCanvas.setTranslateY(0); }
            } else {
                clampSkinPan();
            }
            e.consume();
        });
    }

    /** 复位缩放与平移，恢复完整视图（切换平面图/3D 时调用，避免另一个视图被裁掉） */
    private void resetSkinView() {
        skinViewZoom = 1.0;
        for (Canvas c : new Canvas[]{skinCanvas, skin3dCanvas}) {
            if (c == null) continue;
            c.setScaleX(1);
            c.setScaleY(1);
            c.setTranslateX(0);
            c.setTranslateY(0);
        }
    }

    /** 限制平移范围：放大后不允许把画布边缘拖进可视区，防止头/腿被拖出视野 */
    private void clampSkinPan() {
        if (skinCanvasBox == null) return;
        double boxW = Math.max(1, skinCanvasBox.getWidth() - 20);
        double boxH = Math.max(1, skinCanvasBox.getHeight() - 20);
        double size = 64.0 * SKIN_ZOOM * skinViewZoom;
        double maxX = Math.max(0, (size - boxW) / 2);
        double maxY = Math.max(0, (size - boxH) / 2);
        for (Canvas c : new Canvas[]{skinCanvas, skin3dCanvas}) {
            if (c == null) continue;
            c.setTranslateX(Math.max(-maxX, Math.min(maxX, c.getTranslateX())));
            c.setTranslateY(Math.max(-maxY, Math.min(maxY, c.getTranslateY())));
        }
    }

    private ToggleButton skinToolBtn(String text, ToggleGroup g, boolean sel) {
        ToggleButton b = new ToggleButton(text);
        b.getStyleClass().add("chip");
        b.setToggleGroup(g);
        b.setSelected(sel);
        return b;
    }

    private Button skinTplBtn(String text) {
        Button b = new Button(text);
        b.getStyleClass().add("ghost-btn");
        b.setMinWidth(112);
        return b;
    }

    private ToggleButton skinViewBtn(String text, ToggleGroup g, boolean sel) {
        ToggleButton b = new ToggleButton(text);
        b.getStyleClass().add("chip");
        b.setStyle("-fx-padding: 6 10; -fx-font-size: 11px;");
        b.setToggleGroup(g);
        b.setSelected(sel);
        return b;
    }

    /** 打开皮肤页时的初始画布：优先已保存/导入的自定义皮肤，否则 Steve；登录账户时再异步换成账户皮肤 */
    private void initSkinEditor() {
        Image img = currentSkinImage();
        if (img != null) loadSkinImage(img);
        redrawSkin();
        updateSkinSavedNote();
        boolean loggedIn = !accountToken.isBlank()
                && ("microsoft".equals(accountType) || "yggdrasil".equals(accountType));
        if (loggedIn) loadCurrentSkinAsync();
    }

    /** 读入一张皮肤图（支持 64×64 / 64×32 及同比例高清），64×32 自动镜像补齐左臂左腿 */
    private boolean loadSkinImage(Image img) {
        if (img == null || img.isError()) return false;
        int w = (int) img.getWidth(), h = (int) img.getHeight();
        if (w < 64 || w % 64 != 0 || (h != w && h != w / 2)) return false;
        int scale = w / 64, half = scale / 2;
        PixelReader r = img.getPixelReader();
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 64; x++) {
                int sx = Math.min(w - 1, x * scale + half);
                int sy = Math.min(h - 1, y * scale + half);
                skinPixels[y * 64 + x] = r.getArgb(sx, sy);
            }
        }
        if (h * 2 <= w) {   // 64×32 旧版皮肤：清空下半区，再由右臂/右腿镜像出左臂/左腿
            for (int i = 32 * 64; i < 64 * 64; i++) skinPixels[i] = 0;
            mirrorSkinBlock(40, 16, 32, 48);
            mirrorSkinBlock(0, 16, 16, 48);
        }
        return true;
    }

    /** 把 src 处 16×16 区块水平镜像复制到 dst（旧版皮肤补全左臂/左腿） */
    private void mirrorSkinBlock(int sx, int sy, int dx, int dy) {
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                skinPixels[(dy + y) * 64 + dx + x] = skinPixels[(sy + y) * 64 + sx + (15 - x)];
            }
        }
    }

    private Image currentSkinImage() {
        try {
            if (customSkinFile != null && !customSkinFile.isBlank()) {
                Path p = Path.of(customSkinFile);
                if (Files.isRegularFile(p)) {
                    Image img = new Image(p.toUri().toString());
                    if (!img.isError()) return img;
                }
            }
        } catch (Exception ignored) {
        }
        return skinResource("alex".equals(offlineSkin) ? "alex.png" : "steve.png");
    }

    private Image skinResource(String file) {
        try (var in = App.class.getResourceAsStream("/skins/" + file)) {
            return in == null ? null : new Image(in);
        } catch (Exception e) {
            return null;
        }
    }

    private void loadSkinTemplate(String kind) {
        if ("blank".equals(kind)) {
            pushSkinUndo();
            for (int i = 0; i < skinPixels.length; i++) skinPixels[i] = 0;
            redrawSkin();
            skinEditorStatus.setText("模板：空白画布 · 可以直接开始画");
            return;
        }
        if ("current".equals(kind)) {   // 当前皮肤：登录账户时异步拉取账户皮肤
            loadCurrentSkinAsync();
            return;
        }
        Image img = "steve".equals(kind) ? skinResource("steve.png") : skinResource("alex.png");
        applySkinTemplateImage(img, "steve".equals(kind) ? "Steve" : "Alex");
    }

    /** 把一张皮肤图应用到编辑画布（带撤销记录） */
    private void applySkinTemplateImage(Image img, String label) {
        if (img == null || img.isError()) {
            showToast("模板加载失败", true);
            return;
        }
        pushSkinUndo();
        if (loadSkinImage(img)) {
            redrawSkin();
            skinEditorStatus.setText("模板：" + label);
        }
    }

    /** 当前皮肤：正版/第三方登录时取账户正在使用的皮肤；否则用导入的自定义皮肤或默认皮肤 */
    private void loadCurrentSkinAsync() {
        boolean ms = !accountToken.isBlank() && "microsoft".equals(accountType);
        boolean ygg = !accountToken.isBlank() && "yggdrasil".equals(accountType);
        if (!ms && !ygg) {
            applySkinTemplateImage(currentSkinImage(), "当前皮肤");
            return;
        }
        String uuid = accountUuid, api = authApi;
        skinEditorStatus.setText("模板：正在获取账户当前皮肤…");
        pool.submit(() -> {
            Image got = null;
            try {
                Path p = ms ? mc.fetchSkin(uuid, true) : mc.fetchYggdrasilSkin(api, uuid, true);
                Image t = new Image(p.toUri().toString());
                if (!t.isError()) got = t;
            } catch (Exception ignored) {
            }
            final Image img = got;
            Platform.runLater(() -> {
                if (img != null) applySkinTemplateImage(img, "当前皮肤（账户）");
                else applySkinTemplateImage(currentSkinImage(), "当前皮肤");
            });
        });
    }

    private String skinTool() {
        if (skinToolEraser != null && skinToolEraser.isSelected()) return "eraser";
        if (skinToolPicker != null && skinToolPicker.isSelected()) return "picker";
        if (skinToolFill != null && skinToolFill.isSelected()) return "fill";
        return "pencil";
    }

    private int skinArgb() {
        Color c = skinColorPicker == null ? Color.WHITE : skinColorPicker.getValue();
        if (c == null) c = Color.WHITE;
        return 0xFF000000
                | ((int) Math.round(c.getRed() * 255) << 16)
                | ((int) Math.round(c.getGreen() * 255) << 8)
                | (int) Math.round(c.getBlue() * 255);
    }

    private static int skinPointX(double mouseX) {
        return Math.max(0, Math.min(63, (int) (mouseX / SKIN_ZOOM)));
    }

    private static int skinPointY(double mouseY) {
        return Math.max(0, Math.min(63, (int) (mouseY / SKIN_ZOOM)));
    }

    private void pickSkinColor(int x, int y) {
        int argb = skinPixels[y * 64 + x];
        int a = (argb >>> 24) & 0xFF;
        if (a == 0) {
            skinEditorStatus.setText("吸管：该像素是透明的");
            return;
        }
        skinColorPicker.setValue(Color.rgb((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF));
        skinEditorStatus.setText("吸管：已取色 #" + String.format("%06X", argb & 0xFFFFFF));
    }

    private void skinPaint(int x, int y, int argb) {
        skinPixels[y * 64 + x] = argb;
    }

    /** Bresenham：把拖动路径上经过的每个像素都填上，避免快速拖动断点 */
    private void skinLine(int x0, int y0, int x1, int y1, int argb) {
        int dx = Math.abs(x1 - x0), sx = x0 < x1 ? 1 : -1;
        int dy = -Math.abs(y1 - y0), sy = y0 < y1 ? 1 : -1;
        int err = dx + dy;
        while (true) {
            skinPaint(x0, y0, argb);
            if (x0 == x1 && y0 == y1) break;
            int e2 = 2 * err;
            if (e2 >= dy) { err += dy; x0 += sx; }
            if (e2 <= dx) { err += dx; y0 += sy; }
        }
    }

    /** 油漆桶：把与起点同色的连通区域整体替换 */
    private void skinFloodFill(int sx, int sy, int argb) {
        int target = skinPixels[sy * 64 + sx];
        if (target == argb) return;
        ArrayDeque<Integer> stack = new ArrayDeque<>();
        stack.push(sy * 64 + sx);
        while (!stack.isEmpty()) {
            int idx = stack.pop();
            if (skinPixels[idx] != target) continue;
            skinPixels[idx] = argb;
            int x = idx % 64, y = idx / 64;
            if (x > 0) stack.push(idx - 1);
            if (x < 63) stack.push(idx + 1);
            if (y > 0) stack.push(idx - 64);
            if (y < 63) stack.push(idx + 64);
        }
    }

    private void pushSkinUndo() {
        skinUndoStack.push(skinPixels.clone());
        while (skinUndoStack.size() > 50) skinUndoStack.removeLast();
        skinRedoStack.clear();
        updateSkinUndoButtons();
    }

    private void undoSkin() {
        if (skinUndoStack.isEmpty()) return;
        skinRedoStack.push(skinPixels.clone());
        System.arraycopy(skinUndoStack.pop(), 0, skinPixels, 0, skinPixels.length);
        updateSkinUndoButtons();
        redrawSkin();
    }

    private void redoSkin() {
        if (skinRedoStack.isEmpty()) return;
        skinUndoStack.push(skinPixels.clone());
        System.arraycopy(skinRedoStack.pop(), 0, skinPixels, 0, skinPixels.length);
        updateSkinUndoButtons();
        redrawSkin();
    }

    private void updateSkinUndoButtons() {
        if (skinUndoBtn != null) skinUndoBtn.setDisable(skinUndoStack.isEmpty());
        if (skinRedoBtn != null) skinRedoBtn.setDisable(skinRedoStack.isEmpty());
    }

    private void redrawSkin() {
        if (skinCanvas == null) return;
        skinFaceTexCache.clear();   // 像素变了：3D 面贴图缓存失效
        GraphicsContext g = skinCanvas.getGraphicsContext2D();
        int size = 64 * SKIN_ZOOM;
        g.setTransform(1, 0, 0, 1, 0, 0);
        g.clearRect(0, 0, size, size);
        // 白色底 + 方格子（贴近常见皮肤编辑器的观感，避免深色底影响对皮肤颜色的判断）
        g.setFill(Color.WHITE);
        g.fillRect(0, 0, size, size);
        // 像素
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 64; x++) {
                int argb = skinPixels[y * 64 + x];
                int a = (argb >>> 24) & 0xFF;
                if (a == 0) continue;
                g.setFill(Color.rgb((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF, a / 255.0));
                g.fillRect(x * SKIN_ZOOM, y * SKIN_ZOOM, SKIN_ZOOM, SKIN_ZOOM);
            }
        }
        // 1px 网格 + 每 8px 分区线
        g.setLineWidth(1);
        for (int i = 0; i <= 64; i++) {
            g.setStroke(i % 8 == 0 ? Color.rgb(120, 132, 142, 0.55) : Color.rgb(150, 160, 170, 0.35));
            double p = i * SKIN_ZOOM + 0.5;
            g.strokeLine(p, 0, p, size);
            g.strokeLine(0, p, size, p);
        }
        renderSkinPreviews();
        if (skin3dCanvas != null && skin3dCanvas.isVisible()) renderSkin3d();   // 换模板后模型（粗细臂）同步刷新
    }

    private void renderSkinPreviews() {
        if (skinHeadPreview != null) skinHeadPreview.setImage(scalePixels(headFromPixels(), 8, 8, 8));
        if (skinBodyPreview != null) skinBodyPreview.setImage(scalePixels(frontFromPixels(), 16, 32, 4));
    }

    /** 头像 8×8：头部正面 + 帽子层叠加 */
    private int[] headFromPixels() {
        int[] out = new int[64];
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                int base = skinPixels[(8 + y) * 64 + 8 + x];
                int top = skinPixels[(8 + y) * 64 + 40 + x];
                out[y * 8 + x] = overArgb(top, base);
            }
        }
        return out;
    }

    /** 正面 16×32：头 + 身体 + 双臂 + 双腿（含帽子层） */
    private int[] frontFromPixels() {
        int[] out = new int[16 * 32];
        copySkinRect(out, 4, 20, 4, 12, 4, 20);    // 右腿（身体正下方）
        copySkinRect(out, 8, 20, 4, 12, 20, 52);   // 左腿
        copySkinRect(out, 0, 8, 4, 12, 44, 20);    // 右臂
        copySkinRect(out, 12, 8, 4, 12, 36, 52);   // 左臂
        copySkinRect(out, 4, 8, 8, 12, 20, 20);    // 身体
        copySkinRect(out, 4, 0, 8, 8, 8, 8);       // 头
        for (int y = 0; y < 8; y++) {              // 帽子层
            for (int x = 0; x < 8; x++) {
                int base = out[y * 16 + 4 + x];
                int top = skinPixels[(8 + y) * 64 + 40 + x];
                out[y * 16 + 4 + x] = overArgb(top, base);
            }
        }
        return out;
    }

    private void copySkinRect(int[] dst, int dx, int dy, int w, int h, int sx, int sy) {
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                dst[(dy + y) * 16 + dx + x] = skinPixels[(sy + y) * 64 + sx + x];
            }
        }
    }

    /** 非预乘 ARGB 的 over 叠加（top 盖在 base 上） */
    private static int overArgb(int top, int base) {
        int a = (top >>> 24) & 0xFF;
        if (a == 0) return base;
        if (a == 255) return top;
        int ba = (base >>> 24) & 0xFF;
        if (ba == 0) return top;
        return blendArgb(top, a, base);
    }

    /** 整数倍最近邻放大成图片，保证像素锐利 */
    private static Image scalePixels(int[] src, int w, int h, int factor) {
        WritableImage img = new WritableImage(w * factor, h * factor);
        PixelWriter pw = img.getPixelWriter();
        for (int y = 0; y < h * factor; y++) {
            for (int x = 0; x < w * factor; x++) {
                pw.setArgb(x, y, src[(y / factor) * w + (x / factor)]);
            }
        }
        return img;
    }

    /* ==================== 皮肤 3D 模型预览 ==================== */

    /** 立方体部件：中心坐标 / 长宽深 / 贴图区域边长 / 六面贴图起点（top,bottom,right,front,left,back） */
    private record SkinBox(double cx, double cy, double cz, double w, double h, double d,
                           int tw, int th, int td, int[] t) { }

    private record SkinFace(Image tex, double[] p0, double[] p1, double[] p2, double[] n) { }

    private record SkinProj(Image tex, double x0, double y0, double x1, double y1,
                            double x2, double y2, double z) { }

    /**
     * 当前皮肤是否为 Alex 细手臂模型：选的是 Alex 皮肤，或贴图里手臂外侧列透明
     * （标准判定：宽臂皮肤 54,20 / 46,52 处有像素，细臂皮肤该处透明）
     */
    private boolean skinSlimModel() {
        if ("alex".equals(offlineSkin) && (customSkinFile == null || customSkinFile.isBlank())) return true;
        return ((skinPixels[20 * 64 + 54] >>> 24) == 0) || ((skinPixels[52 * 64 + 46] >>> 24) == 0);
    }

    /** 标准 64×64 皮肤拼成的角色：头（含帽子层）、身体、双臂、双腿；细手臂时双臂宽度 3 */
    private List<SkinBox> skin3dBoxes() {
        List<SkinBox> list = new ArrayList<>();
        list.add(new SkinBox(0, 28, 0, 8, 8, 8, 8, 8, 8,
                new int[]{8, 0, 16, 0, 0, 8, 8, 8, 16, 8, 24, 8}));
        list.add(new SkinBox(0, 28, 0, 8.4, 8.4, 8.4, 8, 8, 8,
                new int[]{40, 0, 48, 0, 32, 8, 40, 8, 48, 8, 56, 8}));   // 帽子/第二层
        list.add(new SkinBox(0, 18, 0, 8, 12, 4, 8, 12, 4,
                new int[]{20, 16, 28, 16, 16, 20, 20, 20, 28, 20, 32, 20}));
        // 身体外层（夹克层）
        list.add(new SkinBox(0, 18, 0, 8.4, 12.4, 4.4, 8, 12, 4,
                new int[]{20, 32, 28, 32, 16, 36, 20, 36, 28, 36, 32, 36}));
        if (skinSlimModel()) {
            // Alex 细臂：臂宽 3，贴图区 14×16（右臂 40,16 起；左臂 32,48 起）
            list.add(new SkinBox(-5.5, 18, 0, 3, 12, 4, 3, 12, 4,
                    new int[]{44, 16, 47, 16, 40, 20, 44, 20, 47, 20, 51, 20}));
            list.add(new SkinBox(5.5, 18, 0, 3, 12, 4, 3, 12, 4,
                    new int[]{36, 48, 39, 48, 32, 52, 36, 52, 39, 52, 43, 52}));
            // 细臂外层
            list.add(new SkinBox(-5.5, 18, 0, 3.4, 12.4, 4.4, 3, 12, 4,
                    new int[]{44, 32, 47, 32, 40, 36, 44, 36, 47, 36, 51, 36}));
            list.add(new SkinBox(5.5, 18, 0, 3.4, 12.4, 4.4, 3, 12, 4,
                    new int[]{52, 48, 55, 48, 48, 52, 52, 52, 55, 52, 59, 52}));
        } else {
            list.add(new SkinBox(-6, 18, 0, 4, 12, 4, 4, 12, 4,
                    new int[]{44, 16, 48, 16, 40, 20, 44, 20, 48, 20, 52, 20}));
            list.add(new SkinBox(6, 18, 0, 4, 12, 4, 4, 12, 4,
                    new int[]{36, 48, 40, 48, 32, 52, 36, 52, 40, 52, 44, 52}));
            // 手臂外层（袖子层）
            list.add(new SkinBox(-6, 18, 0, 4.4, 12.4, 4.4, 4, 12, 4,
                    new int[]{44, 32, 48, 32, 40, 36, 44, 36, 48, 36, 52, 36}));
            list.add(new SkinBox(6, 18, 0, 4.4, 12.4, 4.4, 4, 12, 4,
                    new int[]{52, 48, 56, 48, 48, 52, 52, 52, 56, 52, 60, 52}));
        }
        list.add(new SkinBox(-2, 6, 0, 4, 12, 4, 4, 12, 4,
                new int[]{4, 16, 8, 16, 0, 20, 4, 20, 8, 20, 12, 20}));
        list.add(new SkinBox(2, 6, 0, 4, 12, 4, 4, 12, 4,
                new int[]{20, 48, 24, 48, 16, 52, 20, 52, 24, 52, 28, 52}));
        // 腿部外层（裤腿层）
        list.add(new SkinBox(-2, 6, 0, 4.4, 12.4, 4.4, 4, 12, 4,
                new int[]{4, 32, 8, 32, 0, 36, 4, 36, 8, 36, 12, 36}));
        list.add(new SkinBox(2, 6, 0, 4.4, 12.4, 4.4, 4, 12, 4,
                new int[]{4, 48, 8, 48, 0, 52, 4, 52, 8, 52, 12, 52}));
        return list;
    }

    /** 用正交投影 + 画家算法把角色画到 3D 画布；可按住拖动旋转、双击复位 */
    private void renderSkin3d() {
        if (skin3dCanvas == null) return;
        GraphicsContext g = skin3dCanvas.getGraphicsContext2D();
        int size = 64 * SKIN_ZOOM;
        g.setTransform(1, 0, 0, 1, 0, 0);
        g.clearRect(0, 0, size, size);
        g.setImageSmoothing(false);

        double scale = (64.0 * SKIN_ZOOM) / 40.0;   // 随画布尺寸缩放模型（256 画布对应 6.4）
        double cx = size / 2.0;
        double cy = size / 2.0 + 8;
        double feetY = cy + 16 * scale;
        g.setFill(Color.rgb(0, 0, 0, 0.22));
        g.fillOval(cx - 8 * scale, feetY - 10, 16 * scale, 20);

        List<SkinFace> faces = new ArrayList<>();
        for (SkinBox b : skin3dBoxes()) addSkinBoxFaces(faces, b);

        double yaw = Math.toRadians(skinYaw), pitch = Math.toRadians(skinPitch);
        double cyw = Math.cos(yaw), syw = Math.sin(yaw);
        double cpt = Math.cos(pitch), spt = Math.sin(pitch);

        List<SkinProj> projs = new ArrayList<>();
        for (SkinFace f : faces) {
            double[] n = rotateSkinPoint(f.n, 0, cyw, syw, cpt, spt);
            if (n[2] <= 0) continue;   // 背面剔除
            double[] a = rotateSkinPoint(f.p0, 16, cyw, syw, cpt, spt);
            double[] b = rotateSkinPoint(f.p1, 16, cyw, syw, cpt, spt);
            double[] c = rotateSkinPoint(f.p2, 16, cyw, syw, cpt, spt);
            projs.add(new SkinProj(f.tex,
                    cx + a[0] * scale, cy - a[1] * scale,
                    cx + b[0] * scale, cy - b[1] * scale,
                    cx + c[0] * scale, cy - c[1] * scale,
                    (a[2] + b[2] + c[2]) / 3));
        }
        projs.sort((a, b) -> Double.compare(a.z(), b.z()));   // 远的先画
        // 自适应缩放：若模型投影超出画布（窗口/画布较小时），整体缩小到留边距，保证头脚完整可见
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (SkinProj p : projs) {
            minX = Math.min(minX, Math.min(p.x0(), Math.min(p.x1(), p.x2())));
            maxX = Math.max(maxX, Math.max(p.x0(), Math.max(p.x1(), p.x2())));
            minY = Math.min(minY, Math.min(p.y0(), Math.min(p.y1(), p.y2())));
            maxY = Math.max(maxY, Math.max(p.y0(), Math.max(p.y1(), p.y2())));
        }
        if (!projs.isEmpty()) {
            double fit = Math.min(1, Math.min((size - 8) / Math.max(1, maxX - minX),
                    (size - 8) / Math.max(1, maxY - minY)));
            if (fit < 1) {
                List<SkinProj> fitted = new ArrayList<>(projs.size());
                for (SkinProj p : projs) {
                    fitted.add(new SkinProj(p.tex,
                            cx + (p.x0() - cx) * fit, cy + (p.y0() - cy) * fit,
                            cx + (p.x1() - cx) * fit, cy + (p.y1() - cy) * fit,
                            cx + (p.x2() - cx) * fit, cy + (p.y2() - cy) * fit,
                            p.z()));
                }
                projs = fitted;
            }
        }
        for (SkinProj p : projs) drawSkinFace(g, p);
        g.setTransform(1, 0, 0, 1, 0, 0);
    }

    private static double[] rotateSkinPoint(double[] p, double cy, double cyw, double syw,
                                            double cpt, double spt) {
        double x = p[0], y = p[1] - cy, z = p[2];
        double x1 = x * cyw - z * syw;     // 绕 Y 轴旋转（左右转头）
        double z1 = x * syw + z * cyw;
        double y2 = y * cpt - z1 * spt;    // 绕 X 轴旋转（俯仰）
        double z2 = y * spt + z1 * cpt;
        return new double[]{x1, y2, z2};
    }

    /** 把一个部件的 6 个面加入待绘制列表（每个面带贴图与法线） */
    private void addSkinBoxFaces(List<SkinFace> out, SkinBox b) {
        double x0 = b.cx - b.w / 2, x1 = b.cx + b.w / 2;
        double y0 = b.cy - b.h / 2, y1 = b.cy + b.h / 2;
        double z0 = b.cz - b.d / 2, z1 = b.cz + b.d / 2;
        int[] t = b.t;
        // 顶面 / 底面
        out.add(new SkinFace(skinFaceTex(t[0], t[1], b.tw, b.td),
                new double[]{x0, y1, z0}, new double[]{x1, y1, z0}, new double[]{x0, y1, z1},
                new double[]{0, 1, 0}));
        out.add(new SkinFace(skinFaceTex(t[2], t[3], b.tw, b.td),
                new double[]{x0, y0, z1}, new double[]{x1, y0, z1}, new double[]{x0, y0, z0},
                new double[]{0, -1, 0}));
        // 右侧（-X，角色右侧）/ 正面 / 左侧（+X，角色左侧）/ 背面
        // 贴图里 (0,8) 列是角色右侧、(16,8) 列是角色左侧；模型 +X 是角色左边，所以两侧贴图必须交叉对应
        out.add(new SkinFace(skinFaceTex(t[8], t[9], b.td, b.th),
                new double[]{x1, y1, z1}, new double[]{x1, y1, z0}, new double[]{x1, y0, z1},
                new double[]{1, 0, 0}));
        out.add(new SkinFace(skinFaceTex(t[6], t[7], b.tw, b.th),
                new double[]{x0, y1, z1}, new double[]{x1, y1, z1}, new double[]{x0, y0, z1},
                new double[]{0, 0, 1}));
        out.add(new SkinFace(skinFaceTex(t[4], t[5], b.td, b.th),
                new double[]{x0, y1, z0}, new double[]{x0, y1, z1}, new double[]{x0, y0, z0},
                new double[]{-1, 0, 0}));
        out.add(new SkinFace(skinFaceTex(t[10], t[11], b.tw, b.th),
                new double[]{x1, y1, z0}, new double[]{x0, y1, z0}, new double[]{x1, y0, z0},
                new double[]{0, 0, -1}));
    }

    /** 从 64×64 像素里裁一块贴图（带缓存，编辑后清空） */
    private Image skinFaceTex(int x, int y, int w, int h) {
        String key = x + "," + y + "," + w + "," + h;
        Image cached = skinFaceTexCache.get(key);
        if (cached != null) return cached;
        WritableImage img = new WritableImage(w, h);
        PixelWriter pw = img.getPixelWriter();
        for (int j = 0; j < h; j++) {
            for (int i = 0; i < w; i++) {
                int sx = Math.max(0, Math.min(63, x + i));
                int sy = Math.max(0, Math.min(63, y + j));
                pw.setArgb(i, j, skinPixels[sy * 64 + sx]);
            }
        }
        skinFaceTexCache.put(key, img);
        return img;
    }

    /** 正交投影下矩形面是平行四边形：用仿射变换把整块贴图直接画上去 */
    private static void drawSkinFace(GraphicsContext g, SkinProj f) {
        double tw = f.tex.getWidth(), th = f.tex.getHeight();
        g.setTransform((f.x1 - f.x0) / tw, (f.y1 - f.y0) / tw,
                (f.x2 - f.x0) / th, (f.y2 - f.y0) / th,
                f.x0, f.y0);
        g.drawImage(f.tex, 0, 0);
    }

    private static String skinRegionName(int x, int y) {
        if (x >= 8 && x < 16 && y >= 8 && y < 16) return "头部正面";
        if (x >= 40 && x < 48 && y >= 8 && y < 16) return "帽子层";
        if (x >= 20 && x < 28 && y >= 20 && y < 32) return "身体正面";
        if (x >= 44 && x < 48 && y >= 20 && y < 32) return "右臂正面";
        if (x >= 36 && x < 40 && y >= 52 && y < 64) return "左臂正面";
        if (x >= 4 && x < 8 && y >= 20 && y < 32) return "右腿正面";
        if (x >= 20 && x < 24 && y >= 52 && y < 64) return "左腿正面";
        return "皮肤贴图";
    }

    private void updateSkinStatus(int x, int y) {
        if (skinEditorStatus == null) return;
        String tool = switch (skinTool()) {
            case "eraser" -> "橡皮";
            case "picker" -> "吸管";
            case "fill" -> "填充";
            default -> "铅笔";
        };
        skinEditorStatus.setText(tool + " · 像素 (" + x + ", " + y + ") · " + skinRegionName(x, y));
    }

    private void updateSkinStatusHint() {
        if (skinEditorStatus == null) return;
        if (skinView3d != null && skinView3d.isSelected()) {
            skinEditorStatus.setText("3D 模型 · 左键拖动旋转，右键拖动平移，双击复位，滚轮缩放；切到「平面图」可继续绘制");
        } else {
            skinEditorStatus.setText("铅笔 · 左键绘制，右键拖动平移，滚轮缩放；撤销/重做可回退每一步");
        }
    }

    private void onSkinEditorImport() {
        FileChooser fc = new FileChooser();
        fc.setTitle("导入皮肤 PNG");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("皮肤图片 (*.png)", "*.png"));
        File f = fc.showOpenDialog(mainStage);
        if (f == null) return;
        try {
            Image img = new Image(f.toURI().toString());
            if (img.isError()) throw new IOException("无法读取该图片");
            int w = (int) img.getWidth(), h = (int) img.getHeight();
            if (w < 64 || w % 64 != 0 || (h != w && h != w / 2)) {
                alert("皮肤尺寸不支持", "皮肤图片必须是 64×64 或 64×32（或同比例高清），当前 " + w + "×" + h + "。");
                return;
            }
            pushSkinUndo();
            if (!loadSkinImage(img)) throw new IOException("皮肤尺寸不支持");
            redrawSkin();
            skinEditorStatus.setText("已导入：" + f.getName());
        } catch (Exception ex) {
            alert("导入皮肤失败", ex.getMessage());
        }
    }

    /** 保存为 YHCL\skins\custom-skin.png，并切换离线皮肤为「自定义」 */
    private void applySkinFromEditor() {
        try {
            Path dir = Launcher.appDir().resolve("skins");
            Files.createDirectories(dir);
            Path dest = dir.resolve("custom-skin.png");
            ImageIO.write(skinBufferedImage(), "png", dest.toFile());
            customSkinFile = dest.toString();
            offlineSkin = "custom";
            if (skinBox != null) skinBox.setValue("自定义");
            refreshSkinPreview();
            refreshHomeAvatar();
            saveConfig();
            updateSkinSavedNote();
            showToast("皮肤已保存并应用到首页头像", false);
            log("皮肤创作已保存：" + dest);
        } catch (Exception ex) {
            alert("保存皮肤失败", ex.getMessage());
        }
    }

    private void exportSkin() {
        FileChooser fc = new FileChooser();
        fc.setTitle("导出皮肤 PNG");
        fc.setInitialFileName("my-skin.png");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("PNG 图片 (*.png)", "*.png"));
        File f = fc.showSaveDialog(mainStage);
        if (f == null) return;
        try {
            Path out = f.toPath();
            if (!out.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".png"))
                out = out.resolveSibling(out.getFileName() + ".png");
            ImageIO.write(skinBufferedImage(), "png", out.toFile());
            showToast("皮肤已导出", false);
            log("皮肤已导出：" + out);
        } catch (Exception ex) {
            alert("导出皮肤失败", ex.getMessage());
        }
    }

    private BufferedImage skinBufferedImage() {
        BufferedImage bi = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        bi.setRGB(0, 0, 64, 64, skinPixels, 0, 64);
        return bi;
    }

    private void updateSkinSavedNote() {
        if (skinSavedNote == null) return;
        boolean saved = false;
        try {
            saved = customSkinFile != null && !customSkinFile.isBlank() && Files.isRegularFile(Path.of(customSkinFile));
        } catch (Exception ignored) {
        }
        skinSavedNote.setText(saved
                ? "当前离线皮肤：" + Path.of(customSkinFile).getFileName() + "（保存会覆盖该文件）"
                : "保存位置：YHCL\\skins\\custom-skin.png");
    }

    /* ==================== 日志页 ==================== */
    private VBox buildLogs() {
        Label title = new Label("运行日志");
        title.getStyleClass().add("h2");

        Button clear = new Button("清空日志");
        clear.getStyleClass().add("ghost-btn");
        clear.setOnAction(e -> logArea.clear());
        Button openDir = new Button("打开游戏目录");
        openDir.getStyleClass().add("ghost-btn");
        openDir.setOnAction(e -> pool.submit(() -> {
            try {
                Files.createDirectories(mc.gameDir);
                Desktop.getDesktop().open(mc.gameDir.toFile());
            } catch (Exception ex) {
                log("打开目录失败：" + ex.getMessage());
            }
        }));
        Button diagBtn = new Button("崩溃一键诊断");
        diagBtn.getStyleClass().add("ghost-btn");
        diagBtn.setOnAction(e -> {
            diagBtn.setDisable(true);
            pool.submit(() -> {
                try {
                    CrashDiagnosis.Result r =
                            CrashDiagnosis.diagnose(mc.gameDir, mc.findLatestCrashReport(null));
                    StringBuilder sb = new StringBuilder();
                    if (!r.source().isEmpty()) sb.append("诊断依据：").append(r.source()).append("\n\n");
                    for (CrashDiagnosis.Finding f : r.findings()) {
                        sb.append(f.icon()).append(" ").append(f.cause()).append("\n");
                        if (f.advice() != null) sb.append("   💡 ").append(f.advice()).append("\n\n");
                    }
                    String msg = sb.toString().strip();
                    Platform.runLater(() -> {
                        log("崩溃一键诊断：\n" + msg);
                        alert("崩溃一键诊断", msg);
                        diagBtn.setDisable(false);
                    });
                } catch (Exception ex) {
                    Platform.runLater(() -> {
                        log("诊断失败：" + ex.getMessage());
                        diagBtn.setDisable(false);
                    });
                }
            });
        });
        // 环境体检：对当前选中版本跑启动前体检，全量报告（含正常项）弹窗展示
        Button preBtn = new Button("环境体检");
        preBtn.getStyleClass().add("ghost-btn");
        preBtn.setOnAction(e -> {
            String vid = installedVerBox.getValue();
            if (vid == null || vid.isBlank()) {
                alert("环境体检", "请先在「版本」页选择一个游戏版本。");
                return;
            }
            VerSetting vs = verSettings.containsKey(vid) ? verSettings.get(vid) : new VerSetting();
            preBtn.setDisable(true);
            preBtn.setText("体检中…");
            pool.submit(() -> {
                List<MinecraftService.Preflight> pf = mc.preflight(vid, vs.javaPath,
                        vs.jvmArgs.isBlank() ? mc.jvmArgs : vs.jvmArgs);
                StringBuilder sb = new StringBuilder("体检版本：").append(vid).append("\n\n");
                int ok = 0, warn = 0, fail = 0;
                for (MinecraftService.Preflight p : pf) {
                    String ic = switch (p.level()) {
                        case "ok" -> "✅";
                        case "warn" -> "⚠️";
                        default -> "❌";
                    };
                    sb.append(ic).append(" ").append(p.name()).append("：").append(p.detail()).append("\n");
                    if ("ok".equals(p.level())) ok++;
                    else if ("warn".equals(p.level())) warn++;
                    else fail++;
                }
                sb.append("\n共 ").append(ok).append(" 项正常、").append(warn)
                        .append(" 项提醒、").append(fail).append(" 项障碍");
                String msg = sb.toString();
                Platform.runLater(() -> {
                    log("环境体检（" + vid + "）：\n" + msg);
                    alert("环境体检", msg);
                    preBtn.setText("环境体检");
                    preBtn.setDisable(false);
                });
            });
        });
        HBox bar = new HBox(10, clear, openDir, diagBtn, preBtn);
        bar.setAlignment(Pos.CENTER_LEFT);
        // 内置日志查看器：启动器日志 / 游戏 latest.log / 崩溃报告，可过滤、复制、导出诊断包
        Button viewerBtn = new Button("日志查看器");
        viewerBtn.getStyleClass().add("ghost-btn");
        viewerBtn.setOnAction(e -> showLogViewer(null));
        Button zipBtn = new Button("导出诊断包");
        zipBtn.getStyleClass().add("ghost-btn");
        zipBtn.setOnAction(e -> exportDiagnosticsZip());
        bar.getChildren().addAll(viewerBtn, zipBtn);

        logArea = new TextArea();
        logArea.getStyleClass().add("log-area");
        logArea.setEditable(false);
        VBox.setVgrow(logArea, Priority.ALWAYS);

        VBox panel = new VBox(12, title, bar, logArea);
        panel.getStyleClass().add("panel");
        VBox page = new VBox(panel);
        VBox.setVgrow(panel, Priority.ALWAYS);
        return page;
    }

    /* ==================== Microsoft 正版登录 ==================== */
    private void onMicrosoftLogin() {
        msLoginBtn.setDisable(true);
        loginCancelled.set(false);
        pool.submit(() -> {
            try {
                log("正在向 Microsoft 申请登录代码…");
                MicrosoftAuth.DeviceCode dc = MicrosoftAuth.beginDeviceLogin();
                Platform.runLater(() -> showDeviceCodeDialog(dc));
                MicrosoftAuth.Result r =
                        MicrosoftAuth.completeDeviceLogin(dc, null, loginCancelled, this::log);
                Platform.runLater(() -> {
                    closeLoginDialog();
                    applyAccount(r);
                    saveConfig();
                    alert("登录成功", "欢迎，" + r.name + "！\n账户已保存，下次启动会自动续期。");
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    closeLoginDialog();
                    log("登录失败：" + ex.getMessage());
                    alert("登录失败", ex.getMessage());
                });
            } finally {
                Platform.runLater(() -> msLoginBtn.setDisable(false));
            }
        });
    }

    private void onMicrosoftLogout() {
        accountName = accountUuid = accountToken = accountRefresh = "";
        accountType = "";
        authApi = "";
        authClientToken = "";
        profile.isMicrosoft = false;
        profile.isYggdrasil = false;
        profile.authApi = "";
        profile.uuid = "";
        profile.accessToken = "";
        profile.name = userField.getText().trim().isEmpty() ? "Steve" : userField.getText().trim();
        updateAccountUi();
        saveConfig();
        clearSharedAccount();   // 主动注销才清共享登录态（其他位置下次启动不再自动登录）
        log("已注销账户，切换到离线模式。");
    }

    /* ==================== 第三方登录（Authlib Injector / LittleSkin） ==================== */
    private void onYggdrLogin() {
        Stage st = new Stage();
        st.initModality(Modality.APPLICATION_MODAL);
        st.initOwner(rootPane.getScene().getWindow());
        st.setTitle("第三方登录（Authlib Injector / LittleSkin）");
        st.setResizable(false);

        Label tip = new Label("使用皮肤站（Yggdrasil 外置验证）账户登录，例如 LittleSkin。");
        tip.getStyleClass().add("muted");
        tip.setWrapText(true);

        TextField apiField = new TextField(authApi.isBlank() ? "https://littleskin.cn/api/yggdrasil" : authApi);
        apiField.getStyleClass().add("dark-box");
        apiField.setPromptText("https://littleskin.cn/api/yggdrasil");

        TextField nameField = new TextField("yggdrasil".equals(accountType) ? accountName : "");
        nameField.getStyleClass().add("dark-box");
        nameField.setPromptText("皮肤站用户名 / 邮箱");

        PasswordField passField = new PasswordField();
        passField.getStyleClass().add("dark-box");
        passField.setPromptText("皮肤站密码");

        Label err = new Label("");
        err.getStyleClass().addAll("accent-text", "small");
        err.setWrapText(true);

        Button loginBtn = new Button("登录");
        loginBtn.getStyleClass().add("accent-btn");
        Button cancelBtn = new Button("取消");
        cancelBtn.getStyleClass().add("ghost-btn");
        cancelBtn.setOnAction(e -> st.close());

        VBox box = new VBox(12, tip,
                vsRow("API 地址", apiField),
                vsRow("账户", nameField),
                vsRow("密码", passField),
                err, new HBox(10, loginBtn, cancelBtn));
        box.setPadding(new Insets(24));
        ((HBox) box.getChildren().getLast()).setAlignment(Pos.CENTER_RIGHT);

        loginBtn.setOnAction(e -> {
            String api = apiField.getText() == null ? "" : apiField.getText().trim();
            String un = nameField.getText() == null ? "" : nameField.getText().trim();
            String pw = passField.getText() == null ? "" : passField.getText();
            if (api.isBlank() || un.isBlank() || pw.isBlank()) {
                err.setText("请填写 API 地址、账户和密码。");
                return;
            }
            loginBtn.setDisable(true);
            err.setText("正在登录…");
            pool.submit(() -> {
                try {
                    YggdrasilAuth.Result r = YggdrasilAuth.authenticate(api, un, pw);
                    Platform.runLater(() -> {
                        accountName = r.name;
                        accountUuid = r.uuid;
                        accountToken = r.accessToken;
                        accountRefresh = "";
                        accountType = "yggdrasil";
                        authApi = api;
                        authClientToken = r.clientToken;
                        profile.name = r.name;
                        profile.uuid = r.uuid;
                        profile.accessToken = r.accessToken;
                        profile.isMicrosoft = false;
                        profile.isYggdrasil = true;
                        profile.authApi = api;
                        updateAccountUi();
                        saveConfig();
                        st.close();
                        log("第三方登录成功：" + r.name + "（" + api + "）");
                        alert("登录成功", "欢迎，" + r.name + "！\n启动游戏时将通过 Authlib Injector 使用该皮肤站账户。");
                    });
                } catch (Exception ex) {
                    Platform.runLater(() -> {
                        loginBtn.setDisable(false);
                        err.setText("登录失败：" + ex.getMessage());
                    });
                }
            });
        });

        Scene scene = new Scene(box);
        var css = getClass().getResource(DARKSLATE_CSS);
        if (css != null) scene.getStylesheets().add(css.toExternalForm());
        st.setScene(scene);
        st.show();
    }

    /** 设备码弹窗：显示 8 位代码，提供打开网页 / 复制代码 / 取消 */
    private void showDeviceCodeDialog(MicrosoftAuth.DeviceCode dc) {
        closeLoginDialog();
        Stage st = new Stage();
        st.initModality(Modality.APPLICATION_MODAL);
        st.initOwner(rootPane.getScene().getWindow());
        st.setTitle("Microsoft 正版登录");
        st.setResizable(false);

        Label tip = new Label("请在浏览器中打开下面的网址，输入此代码完成登录：");
        tip.getStyleClass().add("muted");
        tip.setWrapText(true);

        Label code = new Label(dc.userCode);
        code.getStyleClass().addAll("h1", "mono", "accent-text");

        Label url = new Label(dc.verifyUrl);
        url.getStyleClass().addAll("mono", "small", "muted");

        Button open = new Button("打开登录网页");
        open.getStyleClass().add("accent-btn");
        open.setOnAction(e -> pool.submit(() -> {
            try {
                Desktop.getDesktop().browse(URI.create(dc.verifyUrl));
            } catch (Exception ex) {
                log("无法自动打开浏览器，请手动访问 " + dc.verifyUrl);
            }
        }));
        Button copy = new Button("复制代码");
        copy.getStyleClass().add("ghost-btn");
        copy.setOnAction(e -> {
            ClipboardContent cc = new ClipboardContent();
            cc.putString(dc.userCode);
            Clipboard.getSystemClipboard().setContent(cc);
            copy.setText("已复制");
        });
        Button cancel = new Button("取消");
        cancel.getStyleClass().add("ghost-btn");
        cancel.setOnAction(e -> { loginCancelled.set(true); st.close(); });
        HBox btns = new HBox(10, open, copy, cancel);
        btns.setAlignment(Pos.CENTER);

        Label waiting = new Label("完成网页登录后，此窗口会自动关闭…");
        waiting.getStyleClass().addAll("muted", "small");

        VBox box = new VBox(14, tip, code, url, btns, waiting);
        box.setAlignment(Pos.CENTER);
        box.setPadding(new Insets(28));

        Scene scene = new Scene(box, 480, 280);
        var css = getClass().getResource(DARKSLATE_CSS);
        if (css != null) scene.getStylesheets().add(css.toExternalForm());
        st.setScene(scene);
        st.setOnCloseRequest(e -> loginCancelled.set(true));
        st.show();
        loginStage = st;
    }

    private void closeLoginDialog() {
        if (loginStage != null) {
            loginStage.close();
            loginStage = null;
        }
    }

    private void applyAccount(MicrosoftAuth.Result r) {
        accountName = r.name;
        accountUuid = r.uuid;
        accountToken = r.accessToken;
        accountRefresh = r.refreshToken;
        accountType = "microsoft";
        authApi = "";
        authClientToken = "";
        profile.name = r.name;
        profile.uuid = r.uuid;
        profile.accessToken = r.accessToken;
        profile.isMicrosoft = true;
        profile.isYggdrasil = false;
        profile.authApi = "";
        updateAccountUi();
    }

    private void updateAccountUi() {
        boolean logged = !accountToken.isBlank();
        boolean ygg = logged && "yggdrasil".equals(accountType);
        accountLabel.setText(logged ? (ygg ? "第三方 · " : "") + accountName : "未登录（离线模式）");
        accountLabel.getStyleClass().removeAll(List.of("muted", "accent-text"));
        accountLabel.getStyleClass().add(logged ? "accent-text" : "muted");
        msLogoutBtn.setVisible(logged);
        msLogoutBtn.setManaged(logged);
        // 已登录时账号入口统一收到下拉框（末尾有「添加账号」），不再单留一个「切换账号」按钮
        msLoginBtn.setText("Microsoft 正版登录");
        msLoginBtn.setVisible(!logged);
        msLoginBtn.setManaged(!logged);
        if (accLoginRow != null) {
            accLoginRow.setVisible(!logged);
            accLoginRow.setManaged(!logged);
        }
        // 登录后离线玩家名用不到，整组隐藏（注销后恢复）
        userField.setDisable(logged);
        userField.setVisible(!logged);
        userField.setManaged(!logged);
        if (offlineTipLb != null) {
            offlineTipLb.setVisible(!logged);
            offlineTipLb.setManaged(!logged);
        }
        if (yggdrNote != null) {
            yggdrNote.setText(ygg ? "已登录第三方账户：" + accountName + "（" + authApi + "）"
                    : "未登录第三方账户");
        }
        // 多账号：把当前登录态存入已保存账号，并刷新切换下拉
        upsertCurrentAccount();
        if (accountSwitchBox != null) {
            List<AccountRec> items = new ArrayList<>(accounts);
            items.add(ADD_ACCOUNT_ITEM);
            accountSwitchBox.getItems().setAll(items);
            accountSwitchBox.setValue(currentAccountRec());
            boolean show = !accounts.isEmpty();
            accountSwitchBox.setVisible(show);
            accountSwitchBox.setManaged(show);
        }
        refreshHomeAvatar();
    }

    /** 账号下拉的列表项 / 按钮区渲染：账号名原样显示，末尾「添加账号」用强调色 */
    private ListCell<AccountRec> accountComboCell() {
        return new ListCell<>() {
            @Override protected void updateItem(AccountRec a, boolean empty) {
                super.updateItem(a, empty);
                if (empty || a == null) { setText(null); setStyle(""); return; }
                if (a == ADD_ACCOUNT_ITEM) {
                    setText("＋ 添加账号（登录新账号）");
                    setStyle("-fx-text-fill: #2dd4bf; -fx-font-weight: bold;");
                    return;
                }
                setText(a.toString());
                setStyle("");
            }
        };
    }

    /** 已保存账号里与当前登录态对应的那条，没有则 null */
    private AccountRec currentAccountRec() {
        for (AccountRec a : accounts) if (sameAsCurrent(a)) return a;
        return null;
    }

    /** 当前登录态是否就是这条已保存账号（uuid 优先，离线/无 uuid 时按类型 + 名字） */
    private boolean sameAsCurrent(AccountRec a) {
        if (a == null) return false;
        if (a.uuid != null && !a.uuid.isBlank() && !accountUuid.isBlank()
                && a.uuid.equalsIgnoreCase(accountUuid)) return true;
        return a.name != null && a.name.equalsIgnoreCase(accountName)
                && ("yggdrasil".equals(a.type) == "yggdrasil".equals(accountType));
    }

    /** 把当前登录态写入「已保存账号」（去重后更新 token / 续期令牌） */
    private void upsertCurrentAccount() {
        if (accountToken == null || accountToken.isBlank()) return;
        AccountRec cur = null;
        for (AccountRec a : accounts) if (sameAsCurrent(a)) { cur = a; break; }
        boolean added = false;
        if (cur == null) { cur = new AccountRec(); accounts.add(cur); added = true; }
        cur.name = accountName == null ? "" : accountName;
        cur.uuid = accountUuid == null ? "" : accountUuid;
        cur.token = accountToken;
        cur.refresh = accountRefresh == null ? "" : accountRefresh;
        cur.type = (accountType == null || accountType.isBlank()) ? "microsoft" : accountType;
        cur.authApi = authApi == null ? "" : authApi;
        cur.clientToken = authClientToken == null ? "" : authClientToken;
        cur.lastUsed = System.currentTimeMillis();
        if (added) log("已保存账号：" + cur.name);
    }

    /** 切换到已保存账号：恢复登录态并同步给其他目录 */
    private void switchAccount(AccountRec a) {
        if (a == null || sameAsCurrent(a)) return;
        accountName = a.name == null ? "" : a.name;
        accountUuid = a.uuid == null ? "" : a.uuid;
        accountToken = a.token == null ? "" : a.token;
        accountRefresh = a.refresh == null ? "" : a.refresh;
        accountType = (a.type == null || a.type.isBlank()) ? "microsoft" : a.type;
        authApi = a.authApi == null ? "" : a.authApi;
        authClientToken = a.clientToken == null ? "" : a.clientToken;
        a.lastUsed = System.currentTimeMillis();
        updateAccountUi();
        saveConfig();
        saveSharedAccount();
        log("已切换账号：" + accountName);
        showToast("已切换到 " + accountName, false);
    }

    /** 启动时用 refresh_token 静默续期 */
    private void silentRefresh() {
        if (accountRefresh.isBlank()) return;
        log("检测到已保存的账户，正在自动续期…");
        pool.submit(() -> {
            try {
                MicrosoftAuth.Result r = MicrosoftAuth.refresh(accountRefresh, this::log);
                Platform.runLater(() -> {
                    applyAccount(r);
                    saveConfig();
                });
            } catch (Exception ex) {
                Platform.runLater(() ->
                        log("自动续期失败（可能是网络问题）：" + ex.getMessage()
                                + "。可稍后重启启动器或重新登录。"));
            }
        });
    }

    /* ==================== 启动游戏 ==================== */

    /** 统一退出清理（关闭按钮 / 系统关闭 / 「退出启动器」模式共用）。清理全放后台线程做，FX 线程绝不阻塞 */
    private void shutdownLauncher() {
        if (trayMenuStage != null) {
            try { trayMenuStage.hide(); } catch (Exception ignored) { }
        }
        if (trayIcon != null) {
            try { java.awt.SystemTray.getSystemTray().remove(trayIcon); } catch (Exception ignored) { }
            trayIcon = null;
        }
        saveConfig();
        stopBgMusic();
        if (smtc != null) { smtc.dispose(); smtc = null; }
        Thread t = new Thread(() -> {
            try { stopTerracotta(); } catch (Exception ignored) { }
            try { frp.shutdown(); } catch (Exception ignored) { }
            try { pool.shutdownNow(); } catch (Exception ignored) { }
            Platform.exit();
            // 兜底：不管还有什么非 daemon 线程在收尾，保证进程退出，绝不留下假死窗口
            try { Thread.sleep(800); } catch (InterruptedException ignored) { }
            System.exit(0);
        }, "yhcl-shutdown");
        t.setDaemon(true);
        t.start();
    }

    /** 游戏进程启动后：设置 Windows 高性能显卡偏好（DirectX UserGpuPreferences 注册表） */
    /** 启动前写入高性能显卡偏好：Windows 在进程创建时读取该设置，启动后才写就只能下次生效 */
    private void preApplyHighPerfGpu(String javaPath) {
        List<String> cands = new ArrayList<>();
        if (javaPath != null && !javaPath.isBlank()) {
            try {
                Path jp = Path.of(javaPath.trim());
                Path w = jp.resolveSibling("javaw.exe");
                cands.add(Files.exists(w) ? w.toString() : jp.toString());
            } catch (Exception ignored) { }
        }
        Path rt = Launcher.appDir().resolve("runtime/jre21-lite/bin");
        for (String n : new String[]{"YHCL.exe", "javaw.exe"}) {
            Path p = rt.resolve(n);
            if (Files.exists(p)) cands.add(p.toString());
        }
        for (String exe : cands) writeGpuPreference(exe);
    }

    /** 写 Windows 图形首选项（等价于 设置→系统→显示→图形→该程序→高性能） */
    private void writeGpuPreference(String exe) {
        try {
            int rc = new ProcessBuilder("reg", "add",
                    "HKCU\\Software\\Microsoft\\DirectX\\UserGpuPreferences",
                    "/v", exe, "/t", "REG_SZ", "/d", "GpuPreference=2;", "/f")
                    .redirectErrorStream(true).start().waitFor();
            if (rc == 0) log("已设置高性能显卡偏好（启动前）：" + exe);
        } catch (Exception ex) {
            log("设置高性能显卡偏好失败：" + ex.getMessage());
        }
    }

    private void applyHighPerfGpu(Process p) {
        try {
            String exe = p.info().command().orElse("");
            if (exe.isBlank()) return;
            int rc = new ProcessBuilder("reg", "add",
                    "HKCU\\Software\\Microsoft\\DirectX\\UserGpuPreferences",
                    "/v", exe, "/t", "REG_SZ", "/d", "GpuPreference=2;", "/f")
                    .redirectErrorStream(true).start().waitFor();
            if (rc == 0) log("已设置高性能显卡偏好：" + exe);
            else log("设置高性能显卡偏好失败（不影响游戏启动）");
        } catch (Exception ex) {
            log("设置高性能显卡偏好失败：" + ex.getMessage());
        }
    }

    /** 游戏进程启动后：设置进程优先级 */
    private void applyProcessPriority(Process p, String level) {
        String cls = switch (level) {
            case "high" -> "High";
            case "low" -> "BelowNormal";
            default -> "Normal";
        };
        try {
            int rc = new ProcessBuilder("powershell", "-NoProfile", "-Command",
                    "(Get-Process -Id " + p.pid() + ").PriorityClass='" + cls + "'")
                    .redirectErrorStream(true).start().waitFor();
            if (rc == 0) log("游戏进程优先级已设为：" + cls);
            else log("设置进程优先级失败（不影响游戏启动）");
        } catch (Exception ex) {
            log("设置进程优先级失败：" + ex.getMessage());
        }
    }

    /** 等待游戏窗口真正出现（最多 3 分钟），随后在 UI 线程执行动作 */
    private void awaitGameWindowThen(long pid, Runnable action) {
        Thread t = new Thread(() -> {
            boolean shown = false;
            try {
                String script = "for($i=0;$i -lt 360;$i++){ $p=Get-Process -Id " + pid
                        + " -ErrorAction SilentlyContinue; if($null -eq $p){exit 1}; "
                        + "if($p.MainWindowHandle -ne 0){exit 0}; Start-Sleep -Milliseconds 500 }; exit 1";
                Process w = new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive",
                        "-Command", script).redirectErrorStream(true).start();
                w.getInputStream().readAllBytes();
                shown = w.waitFor() == 0;
            } catch (Exception ignored) {}
            if (shown) Platform.runLater(action);
            else log("未检测到游戏窗口，跳过启动器可见性设置");
        }, "yhcl-game-window-watch");
        t.setDaemon(true);
        t.start();
    }

    /** 游戏窗口出现后：用 Win32 SetWindowText 改窗口标题（title 为空则保留游戏原标题；
     *  suffix 为自定义信息，追加在标题末尾；持续补写 20 秒，防游戏重设标题） */
    private void applyGameWindowTitle(long pid, String title, String suffix) {
        String fixed = title == null ? "" : title;
        String sfx = suffix == null ? "" : suffix;
        String script = "Add-Type -MemberDefinition '[DllImport(\"user32.dll\",CharSet=CharSet.Unicode)] "
                + "public static extern bool SetWindowText(IntPtr h,string t);' -Name W -Namespace U; "
                + "for($i=0;$i -lt 600;$i++){ $p=Get-Process -Id " + pid + " -ErrorAction SilentlyContinue; "
                + "if($null -eq $p){exit 1}; $p.Refresh(); if($p.MainWindowHandle -ne 0){break}; Start-Sleep -Milliseconds 500 }; "
                + "for($j=0;$j -lt 20;$j++){ $p.Refresh(); if($p.MainWindowHandle -eq 0){exit 0}; "
                + "$t='" + fixed.replace("'", "''") + "'; "
                + "if($t -eq ''){ $cur=[string]$p.MainWindowTitle; if($cur -eq ''){$cur='Minecraft'}; $t=$cur }; "
                + "$fx='" + sfx.replace("'", "''") + "'; "
                + "if($fx -ne '' -and -not $t.Contains($fx)){ $t=$t+' · '+$fx }; "
                + "[U.W]::SetWindowText([IntPtr]$p.MainWindowHandle,$t)|Out-Null; "
                + "if($j -eq 0){Write-Output ('APPLIED ' + $t)}; Start-Sleep -Milliseconds 1000 }; exit 0";
        // 用 EncodedCommand 传脚本，避免命令行引号被转义破坏
        String b64 = java.util.Base64.getEncoder()
                .encodeToString(script.getBytes(java.nio.charset.StandardCharsets.UTF_16LE));
        Thread t = new Thread(() -> {
            try {
                Process w = new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive",
                        "-EncodedCommand", b64).redirectErrorStream(true).start();
                try (var br = new java.io.BufferedReader(new java.io.InputStreamReader(w.getInputStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        if (line.startsWith("APPLIED"))
                            log("游戏窗口标题已设为：" + line.substring("APPLIED".length()).trim());
                    }
                }
                w.waitFor();
            } catch (Exception ex) {
                log("设置游戏窗口标题失败（不影响游戏启动）：" + ex.getMessage());
            }
        }, "yhcl-game-title");
        t.setDaemon(true);
        t.start();
    }

    /** 启动游戏前：清空 Windows 待机缓存「已缓存」（与设置页「立即优化」同一套实现，需管理员授权） */
    private void runMemoryOptimize() {
        log("启动前内存优化：清理 Windows 待机缓存（已缓存）…");
        String text = MemPurge.runElevated();   // 弹 UAC 提权；取消授权时返回提示，不阻断游戏启动
        log("启动前内存优化：" + text);
        if (text.startsWith("已清理")) {
            Platform.runLater(() -> showToast("启动前内存优化：" + text, false));
        }
    }

    private void onLaunch() { launchVersion("", ""); }

    /**
     * 启动游戏：versionId 为空时用界面上当前选中的版本；
     * serverOverride 非空时启动后直接进入该服务器（「我的服务器」一键进服，
     * 不改动该版本设置里保存的服务器地址）。
     */
    private void launchVersion(String versionId, String serverOverride) {
        String id = versionId == null || versionId.isBlank() ? installedVerBox.getValue() : versionId;
        if (versionId != null && !versionId.isBlank() && installedVerBox != null)
            installedVerBox.setValue(versionId);   // 让界面选中项与实际启动的版本保持一致
        if (id == null || id.isBlank()) {
            alert("没有可启动的版本", "请先在「下载」页安装一个游戏版本。");
            return;
        }
        // 该版本的独立设置
        VerSetting vs = verSettings.containsKey(id) ? verSettings.get(id) : new VerSetting();
        boolean msAccount = !accountToken.isBlank() && "microsoft".equals(accountType);
        boolean ygAccount = !accountToken.isBlank() && "yggdrasil".equals(accountType);
        if ("yggdr".equals(vs.loginMode) && !ygAccount) {
            alert("此版本仅允许第三方登录", "该版本的登录方式设置为「第三方登录」，"
                    + "请先在版本设置的「第三方登录」中登录（Authlib Injector / LittleSkin）。");
            return;
        }
        if ("online".equals(vs.loginMode) && !msAccount) {
            alert("此版本仅允许正版登录", "该版本的登录方式设置为「仅正版登录」，请先点击「Microsoft 正版登录」。");
            return;
        }
        if ("yggdr".equals(vs.loginMode)) {
            // 第三方登录（Authlib Injector / LittleSkin）
            profile.name = accountName;
            profile.uuid = accountUuid;
            profile.accessToken = accountToken;
            profile.isMicrosoft = false;
            profile.isYggdrasil = true;
            profile.authApi = authApi;
        } else if (msAccount && !"offline".equals(vs.loginMode)) {
            profile.name = accountName;
            profile.uuid = accountUuid;
            profile.accessToken = accountToken;
            profile.isMicrosoft = true;
            profile.isYggdrasil = false;
            profile.authApi = "";
        } else {
            String name = userField.getText() == null ? "" : userField.getText().trim();
            if (name.isBlank()) {
                alert("没有玩家名", "请输入离线玩家名，或点击「Microsoft 正版登录」。");
                return;
            }
            profile.name = name;
            profile.uuid = "";
            profile.accessToken = "";
            profile.isMicrosoft = false;
            profile.isYggdrasil = false;
            profile.authApi = "";
        }
        saveConfig();

        // 进游戏前检查 Java：需要 Java 8 且本机缺失的旧版本，不拦启动，交给 launch 自动下载；
        // 其他情况（需要高版本 Java / 版本设置指定了错误的 Java）才弹窗阻止
        MinecraftService.JavaCheck jc = mc.checkJavaForLaunch(id, vs.javaPath);
        if (!jc.ok()) {
            boolean canAutoDownload = mc.autoJava
                    && (vs.javaPath == null || vs.javaPath.isBlank())
                    && jc.requiredMajor() <= 8;
            if (!canAutoDownload) {
                statusLabel.setText("缺少可用的 Java，已阻止启动");
                log("启动已阻止：本机没有满足该版本要求的 Java。");
                // 缓存里可能是上次扫描的 #empty：清掉，用户装好 Java 后再点「启动游戏」会重新扫盘
                JavaLocator.clearCache();
                showJavaMissingDialog("无法启动游戏：缺少 Java", jc.message(), jc.requiredMajor());
                return;
            }
            log("本机没有 Java 8，启动时将自动下载 Mojang 官方 Java 8 运行时（仅首次，约 40MB）…");
        }

        // 启动前环境体检：致命项弹窗确认，提醒项记日志（体检只做本地 stat，毫秒级）
        List<MinecraftService.Preflight> pf = mc.preflight(id, vs.javaPath,
                vs.jvmArgs.isBlank() ? mc.jvmArgs : vs.jvmArgs);
        StringBuilder pfWarn = new StringBuilder();
        StringBuilder pfFail = new StringBuilder();
        for (MinecraftService.Preflight p : pf) {
            if ("fail".equals(p.level()))
                pfFail.append("❌ ").append(p.name()).append("：").append(p.detail()).append("\n");
            else if ("warn".equals(p.level()))
                pfWarn.append("⚠️ ").append(p.name()).append("：").append(p.detail()).append("\n");
        }
        if (!pfWarn.isEmpty()) log("启动前体检提醒：\n" + pfWarn.toString().strip());
        if (!pfFail.isEmpty()) {
            Alert c = new Alert(Alert.AlertType.CONFIRMATION);
            c.setTitle("启动前体检");
            c.setHeaderText("发现启动障碍，建议先修复再启动");
            c.setContentText(pfFail.toString().strip()
                    + "\n\n点「确定」强行尝试启动（大概率失败），点「取消」放弃本次启动。");
            var r = c.showAndWait();
            if (r.isEmpty() || r.get() != javafx.scene.control.ButtonType.OK) {
                statusLabel.setText("启动已取消（体检发现启动障碍）");
                log("启动已取消：体检发现致命问题，未强行启动。");
                return;
            }
            log("体检发现致命问题，已选择强行启动。");
        }

        launchBtn.setDisable(true);
        launchProg.setProgress(0);
        statusLabel.setText("正在准备启动…");
        quietDownloadNotice = true;   // 启动不是下载任务：结束时静默，不弹托盘「下载完成」
        launchCancelled = false;      // 本次启动未取消（点悬浮球电源键时才置 true）
        onDownloadStart("启动 " + id);
        // 组装该版本的启动覆盖项
        MinecraftService.LaunchOpts opts = new MinecraftService.LaunchOpts();
        if (isolationFor(id)) opts.isolation = true;
        if (!vs.javaPath.isBlank()) opts.javaPath = vs.javaPath.trim();
        if (!vs.jvmArgs.isBlank()) opts.jvmArgs = vs.jvmArgs;
        if (!vs.envVars.isBlank()) opts.envVars = vs.envVars;
        opts.serverIp = serverOverride == null || serverOverride.isBlank()
                ? (vs.serverIp == null ? "" : vs.serverIp.trim())
                : serverOverride.trim();
        if ("custom".equals(vs.memoryMode)) opts.memoryMB = Math.max(512, vs.memoryMB);
        else if ("auto".equals(vs.memoryMode)) {
            StringBuilder memNote = new StringBuilder();
            opts.memoryMB = autoMemoryFor(id, memNote);
            log("自动配置内存：" + memNote);
        } else if ("auto".equals(globalMemMode)) {
            // 版本跟随全局 + 全局=自动配置
            StringBuilder memNote = new StringBuilder();
            opts.memoryMB = autoMemoryFor(id, memNote);
            log("自动配置内存（全局）：" + memNote);
        }
        // 版本跟随全局 + 全局=自定义：用全局滑块值（LaunchOpts 为空时回退 mc.memoryMB）
        // 全局设置：游戏参数 / 内存管理（GC）
        // 注意：「窗口大小」设置的是启动器主窗口，不传给游戏（游戏窗口尺寸由游戏内设置决定）
        opts.gameArgs = gameArgs;
        // 离线皮肤（仅离线登录时生效，由 MinecraftService 注入皮肤贴图）
        opts.skinMode = offlineSkin;
        opts.skinFile = customSkinFile == null ? "" : customSkinFile;
        // 高级选项：禁用 Launch Wrapper / LWJGL Unsafe Agent
        opts.disableLaunchWrapper = disableLaunchWrapper;
        opts.disableLwjglAgent = disableLwjglAgent;
        String gcArgs = switch (gcMode) {
            case "g1" -> "-XX:+UseG1GC -XX:MaxGCPauseMillis=50 -XX:+UnlockExperimentalVMOptions -XX:G1NewSizePercent=20";
            case "zgc" -> "-XX:+UseZGC";
            case "shenandoah" -> "-XX:+UseShenandoahGC";
            default -> "";
        };
        if (!gcArgs.isBlank())
            opts.jvmArgs = (opts.jvmArgs == null || opts.jvmArgs.isBlank() ? gcArgs : opts.jvmArgs + " " + gcArgs);
        Path warnModsDir = modsDirFor(id);   // 启动前 Mod 兼容性检查用：与本次启动实际生效的 mods 目录一致
        boolean doMemOpt = memOptimize || "on".equals(vs.memOptimize);
        String preCmd = preLaunchCmd == null ? "" : preLaunchCmd;
        pool.submit(() -> {
            try {
                // 内存优化 / 启动前命令都同步等外部进程，必须在后台线程跑；
                // 放 FX 线程会在进程卡住时冻结整个界面（实测卡死到看门狗报活全家桶栈）
                if (doMemOpt) runMemoryOptimize();
                if (!preCmd.isBlank()) {
                    log("执行启动前命令：" + preCmd);
                    try {
                        Process pc = new ProcessBuilder("cmd", "/c", preCmd)
                                .redirectErrorStream(true).start();
                        if (!pc.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)) {
                            pc.destroyForcibly();
                            log("启动前命令超时（30 秒），已终止");
                        } else {
                            try (var br = new java.io.BufferedReader(new java.io.InputStreamReader(pc.getInputStream()))) {
                                String line;
                                while ((line = br.readLine()) != null) log("[启动前] " + line);
                            }
                            log("启动前命令已结束，退出码 " + pc.exitValue());
                        }
                    } catch (Exception ex) {
                        log("启动前命令失败：" + ex.getMessage());
                    }
                }
                // 启动前 Mod 兼容性检查（只警告不阻止）：mods 里混入其他 MC 版本的 Mod 会让游戏直接崩溃退出
                String baseVer = mc.getMcVersion(id);
                List<String> badMods = mc.findIncompatibleMods(warnModsDir, baseVer);
                if (!badMods.isEmpty()) {
                    log("警告：" + warnModsDir + " 里有 " + badMods.size() + " 个 Mod 不适配 MC " + baseVer + "，可能导致启动失败：");
                    for (String b : badMods) log("  · " + b);
                    log("如游戏异常退出，请先把上述 Mod 移出 mods 目录（或开启版本隔离，让各版本用独立 mods 目录）。");
                    Platform.runLater(() -> showToast("检测到 " + badMods.size() + " 个不兼容 Mod，可能启动失败（详见日志）", true));
                }
                // 启动前内存优化（等 UAC 授权）或启动前命令期间用户可能点了悬浮球电源键取消：
                // 这里必须显式收尾，否则取消后仍会继续把游戏启动起来
                if (launchCancelled) {
                    mc.monitor.finishFail("用户取消启动");
                    Platform.runLater(() -> {
                        onDownloadEnd();
                        launchCancelled = false;
                        log("启动已取消（点击悬浮球电源键）");
                        statusLabel.setText("启动已取消");
                        showToast("启动已取消", false);
                    });
                    return;
                }
                // 高性能显卡偏好必须在进程创建前写好才有用（启动后再写只对下次生效）
                if (highPerfGpu) preApplyHighPerfGpu(opts.javaPath);
                Process p = mc.launch(id, profile, this::log,
                        d -> Platform.runLater(() -> launchProg.setProgress(d / 100.0)), opts);
                mc.monitor.finishOk();
                // 启动后设置：进程优先级 / 高性能显卡 / 自定义窗口标题
                if (!"normal".equals(processPriority)) applyProcessPriority(p, processPriority);
                if (highPerfGpu) applyHighPerfGpu(p);
                if (!windowTitle.isBlank() || !customInfo.isBlank())
                    applyGameWindowTitle(p.pid(), windowTitle.trim(), customInfo.trim());
                Platform.runLater(() -> {
                    onDownloadEnd();
                    pauseForGame();   // 游戏联动：启动即暂停背景音乐
                    statusLabel.setText("游戏运行中（PID " + p.pid() + "）");
                    if ("hide".equals(launcherVis) || "exit".equals(launcherVis)) {
                        log("等待游戏窗口出现后" + ("hide".equals(launcherVis) ? "隐藏启动器" : "退出启动器") + "…");
                    }
                });
                // 启动器可见性：等游戏窗口真正出现后再触发
                if ("hide".equals(launcherVis) || "exit".equals(launcherVis)) {
                    awaitGameWindowThen(p.pid(), () -> {
                        if ("hide".equals(launcherVis) && mainStage != null && mainStage.isShowing()) {
                            mainStage.hide();
                            log("游戏窗口已出现，启动器已隐藏（游戏退出后自动恢复）");
                        } else if ("exit".equals(launcherVis)) {
                            log("游戏窗口已出现，按设置退出启动器（游戏继续运行）");
                            shutdownLauncher();
                        }
                    });
                }
                p.onExit().thenAccept(proc -> Platform.runLater(() -> {
                    resumeAfterGame();   // 游戏联动：因游戏暂停的背景音乐继续播放
                    // 隐藏模式下游戏退出后恢复窗口
                    if ("hide".equals(launcherVis) && mainStage != null && !mainStage.isShowing()) {
                        mainStage.show();
                        mainStage.toFront();
                        log("游戏已退出，启动器窗口已恢复");
                    }
                    statusLabel.setText("游戏已退出，代码 " + proc.exitValue());
                    if (proc.exitValue() != 0) {
                        String crash = mc.findLatestCrashReport(id);
                        log("游戏异常退出。" + (crash.isBlank() ? "" : "崩溃报告：" + crash));
                        if (!crash.isBlank()) pool.submit(() -> analyzeCrashReport(Path.of(crash)));
                        else pool.submit(() -> analyzeLogsOnly());
                    }
                }));
            } catch (Exception ex) {
                mc.monitor.finishFail(ex.getMessage());
                Platform.runLater(() -> {
                    onDownloadEnd();
                    boolean cancelled = launchCancelled;
                    launchCancelled = false;
                    if (cancelled) {
                        // 用户主动点悬浮球取消：不弹「启动失败」，只在上方弹一条提示
                        log("启动已取消（点击悬浮球电源键）");
                        statusLabel.setText("启动已取消");
                        showToast("启动已取消", false);
                        return;
                    }
                    log("启动失败：" + ex.getMessage());
                    statusLabel.setText("启动失败");
                    alert("启动失败", ex.getMessage());
                });
            } finally {
                Platform.runLater(() -> launchBtn.setDisable(false));
            }
        });
    }

    /** 读取崩溃报告并分析（后台线程），只对本次启动产生的新报告弹窗 */
    private void analyzeCrashReport(Path report) {
        try {
            if (!Files.isRegularFile(report)) return;
            long age = System.currentTimeMillis() - Files.getLastModifiedTime(report).toMillis();
            if (age > 10 * 60_000L) return;   // 旧报告（比如上次留下的）不弹窗
            CrashAnalyzer.Report rep = CrashAnalyzer.analyze(Files.readString(report, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            sb.append("可能原因：").append(System.lineSeparator());
            for (String r : rep.reasons()) sb.append("• ").append(r).append(System.lineSeparator());
            sb.append(System.lineSeparator()).append("处理建议：").append(System.lineSeparator());
            for (String s : rep.suggestions()) sb.append("• ").append(s).append(System.lineSeparator());
            log("崩溃分析：" + rep.headline() + "；" + String.join("；", rep.reasons()));
            Platform.runLater(() -> showCrashAnalysis(report, rep, sb.toString()));
        } catch (Exception ex) {
            log("读取崩溃报告失败：" + ex.getMessage());
        }
    }

    /** 没有崩溃报告（闪退 / 被杀进程）时退回分析 latest.log，照样给出人话结论 */
    private void analyzeLogsOnly() {
        try {
            String logPath = CrashDiagnosis.findLatestLog(mc.gameDir);
            if (logPath == null) return;
            long age = System.currentTimeMillis() - Files.getLastModifiedTime(Path.of(logPath)).toMillis();
            if (age > 10 * 60_000L) return;   // 很久以前的日志不弹窗，避免误报
            CrashDiagnosis.Result r = CrashDiagnosis.diagnose(mc.gameDir, null);
            StringBuilder sb = new StringBuilder();
            if (!r.source().isEmpty()) sb.append("诊断依据：").append(r.source()).append("\n\n");
            for (CrashDiagnosis.Finding f : r.findings()) {
                sb.append(f.icon()).append(" ").append(f.cause()).append('\n');
                if (f.advice() != null) sb.append("   💡 ").append(f.advice()).append('\n');
                sb.append('\n');
            }
            String msg = sb.toString().strip();
            log("游戏异常退出（无崩溃报告），日志分析：\n" + msg);
            Platform.runLater(() -> alert("游戏异常退出", msg));
        } catch (Exception ex) {
            log("日志分析失败：" + ex.getMessage());
        }
    }

    /** 崩溃分析弹窗：原因 + 建议 + 打开报告 */
    private void showCrashAnalysis(Path report, CrashAnalyzer.Report rep, String details) {
        if (mainStage == null) return;
        Dialog<Void> d = new Dialog<>();
        d.initOwner(mainStage);
        d.initModality(Modality.WINDOW_MODAL);
        d.setTitle("游戏崩溃分析");
        d.getDialogPane().getButtonTypes().add(new ButtonType("关闭", ButtonBar.ButtonData.CANCEL_CLOSE));

        Label head = new Label(rep.headline());
        head.setWrapText(true);
        head.getStyleClass().add("h2");
        Label tip = new Label("检测到游戏异常退出，已自动分析最近的崩溃报告：");
        tip.getStyleClass().addAll("muted", "small");

        TextArea ta = new TextArea(details);
        ta.setEditable(false);
        ta.setWrapText(true);
        ta.setPrefRowCount(12);
        ta.setPrefColumnCount(52);

        Button open = new Button("打开崩溃报告");
        open.getStyleClass().add("ghost-btn");
        open.setOnAction(e -> {
            try {
                Desktop.getDesktop().open(report.toFile());
            } catch (Exception ex) {
                showToast("打开失败：" + ex.getMessage(), true);
            }
        });
        Button logBtn = new Button("打开启动器目录");
        logBtn.getStyleClass().add("ghost-btn");
        logBtn.setOnAction(e -> {
            try {
                Desktop.getDesktop().open(CONFIG.getParent().toFile());
            } catch (Exception ex) {
                showToast("打开失败：" + ex.getMessage(), true);
            }
        });
        // 查看完整日志：内置查看器里直接看这份报告与游戏 latest.log（不必再找文件夹）
        Button fullLogBtn = new Button("查看完整日志");
        fullLogBtn.getStyleClass().add("ghost-btn");
        fullLogBtn.setOnAction(e -> {
            String text = readTailText(report, 2 * 1024 * 1024);
            showLogViewer(text);
        });

        VBox box = new VBox(10, head, tip, ta, new HBox(10, open, fullLogBtn, logBtn));
        box.setPrefWidth(600);
        d.getDialogPane().setContent(box);
        if (mainScene != null) d.getDialogPane().getStylesheets().addAll(mainScene.getStylesheets());
        d.showAndWait();
    }

    /* ==================== 内置日志查看器 / 诊断包导出 ==================== */

    private Stage logViewerStage;

    /**
     * 打开内置日志查看器（独立窗口，可一边跑游戏一边看）：
     * 启动器日志 / 游戏 latest.log / 最近崩溃报告，支持关键字过滤、只看错误、自动刷新、
     * 复制、打开所在文件夹与导出诊断包。crashText 非空时直接以崩溃报告为初始内容。
     */
    private void showLogViewer(String crashText) {
        if (logViewerStage != null && logViewerStage.isShowing()) {
            logViewerStage.toFront();
            return;
        }
        final String vid = installedVerBox == null ? null : installedVerBox.getValue();

        Stage st = new Stage();
        logViewerStage = st;
        st.setTitle("日志查看器");
        if (mainStage != null) st.initOwner(mainStage);

        ComboBox<String> srcBox = new ComboBox<>();
        srcBox.getStyleClass().addAll("dark-box", "compact-combo");
        srcBox.getItems().addAll("启动器日志（本次运行）", "启动器日志（yhcl.log）", "游戏日志（全局）",
                "游戏日志（版本 " + (vid == null || vid.isBlank() ? "未选择" : vid) + "）", "最近崩溃报告");
        srcBox.setValue(crashText != null ? "最近崩溃报告" : "启动器日志（本次运行）");
        srcBox.setPrefWidth(250);

        TextField filter = new TextField();
        filter.getStyleClass().add("dark-box");
        filter.setPromptText("按关键字过滤（留空显示全部）");
        HBox.setHgrow(filter, Priority.ALWAYS);
        CheckBox onlyErr = new CheckBox("只看错误");
        onlyErr.getStyleClass().add("dark-check");
        CheckBox auto = new CheckBox("自动刷新");
        auto.getStyleClass().add("dark-check");

        TextArea area = new TextArea();
        area.getStyleClass().add("log-area");
        area.setEditable(false);
        area.setWrapText(false);
        VBox.setVgrow(area, Priority.ALWAYS);

        Label info = new Label("");
        info.getStyleClass().addAll("muted", "small");

        final String[] raw = { "" };      // 原始全文（未过滤）
        final String[] pathNow = { "" };  // 当前文件路径（内存来源为空）

        Runnable render = () -> {
            String kw = filter.getText() == null ? "" : filter.getText().trim().toLowerCase(Locale.ROOT);
            boolean err = onlyErr.isSelected();
            String text = raw[0];
            if (kw.isEmpty() && !err) {
                area.setText(text);
            } else {
                StringBuilder sb = new StringBuilder();
                for (String line : text.split("\r?\n", -1)) {
                    String low = line.toLowerCase(Locale.ROOT);
                    if (!kw.isEmpty() && !low.contains(kw)) continue;
                    if (err && !(low.contains("error") || low.contains("severe") || low.contains("exception")
                            || low.contains("caused by") || low.contains("fatal") || low.contains("崩溃")))
                        continue;
                    sb.append(line).append('\n');
                }
                area.setText(sb.toString());
            }
            area.positionCaret(area.getLength());
            int lines = area.getText().isEmpty() ? 0 : area.getText().split("\n", -1).length;
            info.setText(raw[0].isEmpty() ? "未找到日志内容（可能还没生成，或已被清理）"
                    : "共 " + lines + " 行" + (pathNow[0].isEmpty() ? "" : " · " + pathNow[0]));
        };

        Runnable reload = () -> {
            String src = srcBox.getValue();
            Path p = logSourceFile(src, vid);
            pathNow[0] = p == null ? "" : p.toString();
            raw[0] = p == null ? logSourceText(src) : readTailText(p, 2 * 1024 * 1024);
            render.run();
        };
        srcBox.valueProperty().addListener((o, a, b) -> reload.run());
        filter.textProperty().addListener((o, a, b) -> render.run());
        onlyErr.setOnAction(e -> render.run());

        Button refreshBtn = new Button("刷新");
        refreshBtn.getStyleClass().add("ghost-btn");
        refreshBtn.setOnAction(e -> reload.run());
        Button copyBtn = new Button("复制全部");
        copyBtn.getStyleClass().add("ghost-btn");
        copyBtn.setOnAction(e -> {
            ClipboardContent cc = new ClipboardContent();
            cc.putString(area.getText());
            Clipboard.getSystemClipboard().setContent(cc);
            showToast("已复制 " + area.getText().length() + " 字符", false);
        });
        Button folderBtn = new Button("打开所在文件夹");
        folderBtn.getStyleClass().add("ghost-btn");
        folderBtn.setOnAction(e -> {
            try {
                Path p = pathNow[0].isEmpty() ? Launcher.appDir() : Path.of(pathNow[0]).getParent();
                if (p != null) Desktop.getDesktop().open(p.toFile());
            } catch (Exception ex) {
                showToast("打开失败：" + ex.getMessage(), true);
            }
        });
        Button zipBtn = new Button("导出诊断包");
        zipBtn.getStyleClass().add("ghost-btn");
        zipBtn.setOnAction(e -> exportDiagnosticsZip());
        Button closeBtn = new Button("关闭");
        closeBtn.getStyleClass().add("ghost-btn");
        closeBtn.setOnAction(e -> st.close());

        HBox bar1 = new HBox(10, new Label("日志来源"), srcBox, filter, onlyErr, auto);
        bar1.setAlignment(Pos.CENTER_LEFT);
        HBox bar2 = new HBox(10, refreshBtn, copyBtn, folderBtn, zipBtn, closeBtn);
        bar2.setAlignment(Pos.CENTER_LEFT);

        VBox root = new VBox(10, bar1, bar2, area, info);
        root.setStyle("-fx-background-color: #f4fbfa; -fx-padding: 14;");
        Scene sc = new Scene(root, 1000, 700);
        if (mainScene != null) sc.getStylesheets().addAll(mainScene.getStylesheets());
        st.setScene(sc);

        // 自动刷新：2 秒一次重读文件（只对文件来源生效，避免覆盖内存日志）
        Timeline ticker = new Timeline(new KeyFrame(Duration.seconds(2), e -> {
            if (auto.isSelected() && st.isShowing() && !pathNow[0].isEmpty()) reload.run();
        }));
        ticker.setCycleCount(Animation.INDEFINITE);
        ticker.play();
        st.setOnHidden(e -> ticker.stop());

        st.show();
        if (crashText != null) {
            raw[0] = crashText;
            pathNow[0] = logSourceFile("最近崩溃报告", vid) == null ? ""
                    : logSourceFile("最近崩溃报告", vid).toString();
            render.run();
        } else {
            reload.run();
        }
    }

    /** 日志来源 → 文件路径；null 表示内存来源（本次运行的启动器日志） */
    private Path logSourceFile(String src, String vid) {
        if (src == null) return null;
        if (src.startsWith("启动器日志（本次运行")) return null;
        if (src.startsWith("启动器日志（yhcl.log")) return Launcher.appDir().resolve("yhcl.log");
        if (src.startsWith("游戏日志（全局")) return mc.gameDir.resolve("logs").resolve("latest.log");
        if (src.startsWith("游戏日志（版本")) {
            if (vid == null || vid.isBlank()) return null;
            Path iso = mc.gameDir.resolve("versions").resolve(vid).resolve("logs").resolve("latest.log");
            return Files.isRegularFile(iso) ? iso : mc.gameDir.resolve("logs").resolve("latest.log");
        }
        String c = mc.findLatestCrashReport(vid);
        return c.isBlank() ? null : Path.of(c);
    }

    /** 内存来源的日志内容（目前只有「本次运行」的启动器日志） */
    private String logSourceText(String src) {
        if (src != null && src.startsWith("启动器日志（本次运行")) {
            return logArea == null ? "" : logArea.getText();
        }
        return "";
    }

    /** 读文件尾部（只取最后 maxBytes 字节，大日志不会撑爆内存） */
    private static String readTailText(Path p, int maxBytes) {
        if (p == null || !Files.isRegularFile(p)) return "";
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(p.toFile(), "r")) {
            long len = raf.length();
            long from = Math.max(0, len - maxBytes);
            raf.seek(from);
            byte[] buf = new byte[(int) (len - from)];
            raf.readFully(buf);
            return new String(buf, StandardCharsets.UTF_8);
        } catch (Exception ex) {
            return "";
        }
    }

    /** 导出诊断包 zip：运行环境信息 + 启动器日志 + 游戏日志 + 最近崩溃报告（不含账号与设置） */
    private void exportDiagnosticsZip() {
        if (mainStage == null) return;
        FileChooser fc = new FileChooser();
        fc.setTitle("导出诊断包");
        fc.setInitialFileName("YHCL-诊断包-"
                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")) + ".zip");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("压缩包", "*.zip"));
        File f = fc.showSaveDialog(mainStage);
        if (f == null) return;
        final Path target = f.toPath();
        final String vid = installedVerBox == null ? null : installedVerBox.getValue();
        pool.submit(() -> {
            try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(target))) {
                addTextToZip(zos, "launcher-info.txt", diagnosticsText());
                addFileToZip(zos, Launcher.appDir().resolve("yhcl.log"), "yhcl.log", 2 * 1024 * 1024);
                Path globalLog = mc.gameDir.resolve("logs").resolve("latest.log");
                addFileToZip(zos, globalLog, "game-latest.log", 4 * 1024 * 1024);
                if (vid != null && !vid.isBlank()) {
                    Path iso = mc.gameDir.resolve("versions").resolve(vid).resolve("logs").resolve("latest.log");
                    if (Files.isRegularFile(iso) && !iso.equals(globalLog)) {
                        addFileToZip(zos, iso, "game-" + vid + "-latest.log", 4 * 1024 * 1024);
                    }
                }
                String crash = mc.findLatestCrashReport(vid);
                if (!crash.isBlank()) addFileToZip(zos, Path.of(crash), "crash-report.txt", 4 * 1024 * 1024);
                zos.finish();
                Platform.runLater(() -> showToast("诊断包已导出：" + target.getFileName(), false));
            } catch (Exception ex) {
                log("导出诊断包失败：" + ex.getMessage());
                Platform.runLater(() -> showToast("导出失败：" + ex.getMessage(), true));
            }
        });
    }

    private static void addTextToZip(ZipOutputStream zos, String name, String text) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(text == null ? new byte[0] : text.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    private static void addFileToZip(ZipOutputStream zos, Path src, String name, int maxBytes) {
        try {
            if (src == null || !Files.isRegularFile(src)) return;
            zos.putNextEntry(new ZipEntry(name));
            zos.write(readTailText(src, maxBytes).getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        } catch (Exception ignored) {
            // 单个文件读失败不影响整包导出
        }
    }

    /* ==================== 版本列表 / 安装 ==================== */
    private StackPane mcLoading;   // 加载动画覆盖层（懒创建）
    private VBox mcLoadingBox;     // 动画本体容器（按内容列表区域居中）
    private ForgeSplash forge;     // 像素风铁锤砸铁砧
    // 各页面正在进行的加载数：快速切页时多个子页可能同时在加载，动画只跟随当前可见页，
    // 且一个页面加载结束不会误收另一个页面的动画
    private final Map<Node, Integer> loadingBusy = new java.util.IdentityHashMap<>();
    // 各页面的居中锚点：实际展示版本/Mod 列表的容器
    private final Map<Node, Node> loadingAnchors = new java.util.IdentityHashMap<>();

    /** 加载动画：仿旧版 Forge 启动画面的像素风「铁锤砸铁砧」 */
    private StackPane buildMcLoading() {
        forge = new ForgeSplash();
        StackPane holder = new StackPane(forge.node());
        holder.setMinSize(200, 180);
        holder.setPrefSize(200, 180);
        holder.setMaxSize(200, 180);
        holder.setMouseTransparent(true);

        Label tip = new Label("正在获取…");
        tip.getStyleClass().addAll("muted", "small");
        mcLoadingBox = new VBox(2, holder, tip);
        mcLoadingBox.setAlignment(Pos.CENTER);
        mcLoadingBox.setMouseTransparent(true);
        StackPane ov = new StackPane(mcLoadingBox);
        ov.setAlignment(Pos.CENTER);
        ov.setMouseTransparent(true);   // 遮罩只做展示，不拦截点击（按钮加载时已 disable）
        return ov;
    }

    /** 显示/隐藏加载动画（仅当仍停留在发起加载的页面时可见；切页自动暂停并隐藏） */
    private void showMcLoading(boolean on) {
        showMcLoading(on, null, null);
    }

    private void showMcLoading(boolean on, Pane owner) {
        showMcLoading(on, owner, null);
    }

    private void showMcLoading(boolean on, Pane owner, Node anchor) {
        // 以页面为 key 分别计数：快速切页时一个页面加载结束不会误收另一个页面仍在等待的动画
        Node key = owner != null ? owner : currentPage;
        if (key == null) return;
        if (on) {
            // 只记「该页正在加载」，不做累加：重复切页/自动重搜可能并发多个请求，
            // 累加的话任何一个请求卡住都会让动画一直收不掉
            loadingBusy.put(key, 1);
            if (anchor != null) loadingAnchors.put(key, anchor);
        } else {
            loadingBusy.remove(key);
            loadingAnchors.remove(key);
        }
        syncMcLoading();
    }

    /** 同步动画：只跟随「当前真正显示在界面上、且仍在加载」的页面 */
    private void syncMcLoading() {
        Node shown = null;
        for (Node n : loadingBusy.keySet()) {
            if (!isEffectivelyVisible(n)) continue;
            shown = n;
            if (n == currentPage) break;   // 优先当前页面
        }
        boolean visible = shown != null;
        if (mcLoading == null) {
            if (!visible) return;
            mcLoading = buildMcLoading();
            // 挂到页面容器上（而不是场景根），保证浮在页面卡片内容之上
            if (pageHolder != null) pageHolder.getChildren().add(mcLoading);
        }
        mcLoading.setVisible(visible);
        mcLoading.setManaged(visible);
        // 「暂无数据」只在列表确实为空且没有加载动画时显示（加载开始时由 onLoadManifest 摘掉）
        if (manifestList != null && !visible && manifestList.getPlaceholder() == null
                && manifestList.getItems().isEmpty()) {
            manifestList.setPlaceholder(new Label("暂无数据"));
        }
        if (visible) mcLoading.toFront();   // 确保浮在页面卡片之上，不被半透明卡片盖住
        if (visible && mcLoadingBox != null && pageHolder != null && pageHolder.getScene() != null) {
            // 刚切页时新页面可能还没完成布局，先强制布局一次，否则锚点坐标是旧的/为零，动画会偏上
            pageHolder.applyCss();
            pageHolder.layout();
            // 居中到「实际展示版本/Mod 列表的区域」，而不是整个页面
            Node anchor = loadingAnchors.get(shown);
            javafx.geometry.Bounds ph = null;
            if (anchor != null && anchor.getScene() != null) {
                javafx.geometry.Bounds b = anchor.localToScene(anchor.getBoundsInLocal());
                if (b.getWidth() > 10 && b.getHeight() > 10) ph = b;
            }
            if (ph == null) {
                javafx.geometry.Bounds base = pageHolder.localToScene(pageHolder.getBoundsInLocal());
                ph = new javafx.geometry.BoundingBox(
                        base.getMinX(), base.getMinY() + 90,
                        base.getWidth(), Math.max(60, base.getHeight() - 120));
            }
            double cx = (ph.getMinX() + ph.getMaxX()) / 2;
            // 搜索/筛选/状态行也在滚动区顶部，卡片区域的重心比视口中心略低，整体下移一点
            double cy = anchor instanceof ScrollPane
                    ? ph.getMinY() + ph.getHeight() * 0.57
                    : (ph.getMinY() + ph.getMaxY()) / 2;
            javafx.geometry.Bounds base = pageHolder.localToScene(pageHolder.getBoundsInLocal());
            double sx = (base.getMinX() + base.getMaxX()) / 2;
            double sy = (base.getMinY() + base.getMaxY()) / 2;
            mcLoadingBox.setTranslateX(cx - sx);
            mcLoadingBox.setTranslateY(cy - sy);
        }
        if (forge != null) {
            if (visible) forge.play();
            else forge.pause();
        }
    }

    /** 节点自身及所有祖先都可见、且仍挂在场景上（Hub 子页切走后旧页会脱离场景） */
    private static boolean isEffectivelyVisible(Node n) {
        if (n == null || n.getScene() == null) return false;
        for (Node c = n; c != null; c = c.getParent()) if (!c.isVisible()) return false;
        return true;
    }

    private void onLoadManifest() {
        manifestBtn.setDisable(true);
        manifestInfo.setText(I18n.t("正在获取版本列表…"));
        if (manifestList != null) manifestList.setPlaceholder(null);   // 加载期间不显示「暂无数据」
        showMcLoading(true, versionsPage, manifestList);
        pool.submit(() -> {
            try {
                List<VersionEntry> list = mc.getManifest();
                long releases = list.stream().filter(v -> "release".equals(v.type)).count();
                long snapshots = list.stream().filter(v -> "snapshot".equals(v.type)).count();
                Platform.runLater(() -> {
                    showMcLoading(false, versionsPage);   // 数据已返回：先收动画，再铺内容
                    manifestCache = list;
                    manifestInfo.setText("共 " + list.size() + " 个版本 · "
                            + releases + " 正式 · " + snapshots + " 快照");
                    filterManifest();
                    // 返回空清单（源异常）才补回「暂无数据」
                    if (manifestList != null && manifestList.getItems().isEmpty())
                        manifestList.setPlaceholder(new Label("暂无数据"));
                    log("版本列表已更新，共 " + list.size() + " 个版本。");
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    showMcLoading(false, versionsPage);
                    manifestInfo.setText(I18n.t("获取失败"));
                    log("获取版本列表失败：" + ex.getMessage());
                    alert("获取版本列表失败", ex.getMessage());
                });
            } finally {
                Platform.runLater(() -> manifestBtn.setDisable(false));
            }
        });
    }

    private void filterManifest() {
        if (manifestCache == null || manifestList == null) return;
        String q = searchField.getText() == null ? "" : searchField.getText().trim().toLowerCase();
        List<VersionEntry> filtered = manifestCache.stream().filter(v -> {
            boolean typeOk = switch (typeFilter) {
                case "release" -> "release".equals(v.type);
                case "snapshot" -> "snapshot".equals(v.type);
                case "legacy" -> !"release".equals(v.type) && !"snapshot".equals(v.type);
                default -> true;
            };
            return typeOk && (q.isEmpty() || v.id.toLowerCase().contains(q));
        }).toList();
        manifestList.getItems().setAll(filtered);
    }

    /* ==================== 版本详情页（二级界面） ==================== */
    private VBox buildDetail() {
        detailBack = new Button("← 返回列表");
        detailBack.getStyleClass().add("ghost-btn");
        detailBack.setOnAction(e -> {
            Pane back = detailReturnPage;
            detailReturnPage = null;
            if (back == downloadHubPage && downloadHubContentHolder != null) {
                switchDownloadHubTab("versions");   // 回到下载模块的「版本下载」Tab，保留可切换的 Tab 栏
                showPage(downloadHubPage, "下载 / 版本下载");
            } else {
                showPage(versionsPage, "版本管理");
            }
        });
        detailTitle = new Label("版本详情");
        detailTitle.getStyleClass().add("h2");
        HBox head = new HBox(12, detailBack, detailTitle);
        head.setAlignment(Pos.CENTER_LEFT);

        detailType = detailInfo(I18n.t("类型：") + "-");
        detailTime = detailInfo(I18n.t("发布时间：") + "-");
        detailJava = detailInfo(I18n.t("Java 要求：") + "-");
        detailSize = detailInfo(I18n.t("客户端大小：") + "-");
        detailInstalled = detailInfo(I18n.t("安装状态：") + "-");
        VBox infoCard = new VBox(8, detailType, detailTime, detailJava, detailSize, detailInstalled);
        infoCard.getStyleClass().add("card");

        /* 安装方式：ToggleGroup 防呆，原版/Forge/NeoForge/Fabric 互斥单选 */
        Label kindTip = new Label("安装方式（只能选一种）");
        kindTip.getStyleClass().add("muted");
        ToggleGroup lg = new ToggleGroup();
        lg.selectedToggleProperty().addListener((o, ov, nv) -> {
            if (nv == null && ov != null) ov.setSelected(true);   // 不允许取消到空
        });
        loaderVanilla = chipBtn("原版", lg, true);
        loaderForge = chipBtn("Forge", lg, false);
        loaderNeo = chipBtn("NeoForge", lg, false);
        loaderFabric = chipBtn("Fabric", lg, false);
        for (ToggleButton t : List.of(loaderVanilla, loaderForge, loaderNeo, loaderFabric))
            t.setOnAction(e -> onLoaderKindChanged());
        HBox kinds = new HBox(10, loaderVanilla, loaderForge, loaderNeo, loaderFabric);
        kinds.setAlignment(Pos.CENTER_LEFT);
        VBox kindCard = new VBox(10, kindTip, kinds);
        kindCard.getStyleClass().add("card");

        /* 加载器版本（原版时禁用） + 统一安装按钮 */
        loaderVerCombo = new ComboBox<>();
        loaderVerCombo.getStyleClass().add("dark-combo");
        loaderVerCombo.setMaxWidth(Double.MAX_VALUE);
        loaderVerCombo.setPromptText("原版无需选择");
        loaderVerCombo.setDisable(true);
        loaderVerCombo.setVisible(false);
        loaderVerCombo.setManaged(false);
        // 换加载器版本时：重新判定 OptiFine 兼容性；Fabric 还要重新筛选 Fabric API
        loaderVerCombo.valueProperty().addListener((o, a, b) -> {
            updateOptiFineRowSelection();
            if ("fabric".equals(selectedLoader())) refreshFabricApiCompat();
        });

        Label apiCap = new Label("Fabric API");
        apiCap.getStyleClass().add("muted");
        detailFabricApiCombo = new ComboBox<>();
        detailFabricApiCombo.getStyleClass().add("dark-combo");
        detailFabricApiCombo.setMaxWidth(Double.MAX_VALUE);
        detailFabricApiCombo.setPromptText("不安装");
        detailFabricApiWarn = new Label("如果不安装 Fabric API，大多数 Mod 都会无法使用！");
        detailFabricApiWarn.getStyleClass().add("fabric-api-warn");
        detailFabricApiWarn.setWrapText(true);
        detailFabricApiWarn.setMaxWidth(Double.MAX_VALUE);
        detailFabricApiWarn.setVisible(false);
        detailFabricApiWarn.setManaged(false);
        detailFabricApiCombo.valueProperty().addListener((o, a, b) -> updateFabricApiWarning());
        detailFabricApiRow = new VBox(8, apiCap, detailFabricApiCombo, detailFabricApiWarn);
        detailFabricApiRow.setVisible(false);
        detailFabricApiRow.setManaged(false);

        Label ofCap = new Label("OptiFine");
        ofCap.getStyleClass().add("muted");
        detailOptiFineCombo = new ComboBox<>();
        detailOptiFineCombo.getStyleClass().add("dark-combo");
        detailOptiFineCombo.setMaxWidth(Double.MAX_VALUE);
        detailOptiFineCombo.setPromptText("不安装");
        detailOptiFineRow = new VBox(8, ofCap, detailOptiFineCombo);
        detailOptiFineRow.setVisible(false);
        detailOptiFineRow.setManaged(false);

        detailInstallBtn = new Button("安 装");
        detailInstallBtn.getStyleClass().add("accent-btn");
        detailInstallBtn.setMaxWidth(Double.MAX_VALUE);
        detailInstallBtn.setOnAction(e -> onDetailInstall());

        detailProg = new ProgressBar(0);
        detailProg.setMaxWidth(Double.MAX_VALUE);
        detailStatus = new Label("");
        detailStatus.getStyleClass().addAll("muted", "small");

        VBox panel = new VBox(14, head, infoCard, kindCard, loaderVerCombo,
                detailFabricApiRow, detailOptiFineRow, detailInstallBtn, detailProg, detailStatus);
        panel.getStyleClass().add("panel");
        VBox.setVgrow(panel, Priority.ALWAYS);
        VBox page = new VBox(panel);
        VBox.setVgrow(panel, Priority.ALWAYS);
        // 只显示该 MC 版本真实存在的加载器（NeoForge/Forge/Fabric）
        if (detailVersion != null) checkLoaderAvailability(detailVersion.id);
        return page;
    }

    /** 按当前 MC 版本隐藏不存在的加载器选项；若正在选中的加载器不可用则退回原版 */
    private void checkLoaderAvailability(String mcVer) {
        for (String kind : List.of("forge", "neoforge", "fabric")) {
            loaderListFuture(kind, mcVer).whenComplete((vs, err) -> Platform.runLater(() -> {
                if (detailVersion == null || !mcVer.equals(detailVersion.id)) return;
                boolean ok = err == null && vs != null && !vs.isEmpty();
                ToggleButton chip = switch (kind) {
                    case "forge" -> loaderForge;
                    case "neoforge" -> loaderNeo;
                    default -> loaderFabric;
                };
                if (chip == null) return;
                chip.setVisible(ok);
                chip.setManaged(ok);
                if (!ok && chip.isSelected()) {
                    loaderVanilla.setSelected(true);
                    onLoaderKindChanged();
                }
            }));
        }
    }

    private Label detailInfo(String text) {
        Label l = new Label(text);
        l.getStyleClass().addAll("muted", "small");
        return l;
    }

    private String selectedLoader() {
        if (loaderForge.isSelected()) return "forge";
        if (loaderNeo.isSelected()) return "neoforge";
        if (loaderFabric.isSelected()) return "fabric";
        return "vanilla";
    }

    private String kindLabel(String kind) {
        return switch (kind) {
            case "forge" -> "Forge";
            case "neoforge" -> "NeoForge";
            case "fabric" -> "Fabric";
            default -> "原版";
        };
    }

    /** 进入详情页：自动获取版本信息；加载器列表按需（选中时才拉取） */
    private void openDetail(VersionEntry v) {
        detailVersion = v;
        detailReturnPage = currentPage;   // 从下载模块进来就回下载模块，从版本管理进来就回版本管理
        detailTitle.setText(I18n.t("版本详情") + " · " + v.id);
        detailType.setText(I18n.t("类型：") + switch (v.type) {
            case "release" -> I18n.t("正式版");
            case "snapshot" -> I18n.t("快照");
            case "old_alpha", "old_beta" -> I18n.t("远古版本");
            default -> v.type;
        });
        detailTime.setText(I18n.t("发布时间：获取中…"));
        detailJava.setText(I18n.t("Java 要求：获取中…"));
        detailSize.setText(I18n.t("客户端大小：获取中…"));
        detailInstalled.setText(I18n.t("安装状态：检查中…"));
        detailProg.setProgress(0);
        detailStatus.setText("");
        detailInstallBtn.setDisable(false);
        // 按该 MC 版本隐藏不存在的加载器（NeoForge 仅 1.20.1+，Forge/Fabric 同理由版本列表判定）
        checkLoaderAvailability(v.id);
        // 预取各加载器版本列表（后台并行），点选时大多直接命中缓存
        for (String kind : List.of("fabric", "forge", "neoforge")) loaderListFuture(kind, v.id);
        loaderVanilla.setSelected(true);          // 重置为原版（互斥组自动取消其余）
        onLoaderKindChanged();
        showPage(detailPage, I18n.t("版本管理") + " / " + v.id);

        pool.submit(() -> {
            try {
                MinecraftService.VersionMeta m = mc.fetchVersionMeta(v.url);
                Platform.runLater(() -> {
                    String t = m.releaseTime();
                    detailTime.setText(I18n.t("发布时间：") + (t.length() >= 10 ? t.substring(0, 10) : t));
                    detailJava.setText(I18n.t("Java 要求：") + (m.javaVersion().isEmpty() ? I18n.t("默认") : "Java " + m.javaVersion()));
                    detailSize.setText(I18n.t("客户端大小：") +
                            (m.clientSize() > 0 ? String.format("%.1f MB", m.clientSize() / 1048576.0) : "-"));
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    detailTime.setText(I18n.t("版本信息获取失败：") + ex.getMessage());
                    detailJava.setText(I18n.t("Java 要求：") + "-");
                    detailSize.setText(I18n.t("客户端大小：") + "-");
                });
            }

            boolean inst = mc.getInstalled().contains(v.id);
            Platform.runLater(() -> {
                detailInstalled.setText(I18n.t("安装状态：") + (inst ? I18n.t("已安装") : I18n.t("未安装")));
                if ("vanilla".equals(selectedLoader()))
                    detailInstallBtn.setText(inst ? I18n.t("重装原版") : I18n.t("安 装"));
            });
        });
    }

    /** 安装方式切换：原版禁用版本框；选加载器时取该加载器版本列表（缓存命中即秒显） */
    private void onLoaderKindChanged() {
        if (detailVersion == null) return;
        String kind = selectedLoader();
        if ("vanilla".equals(kind)) {
            loaderVerCombo.getItems().clear();
            loaderVerCombo.setPromptText("原版无需选择");
            loaderVerCombo.setDisable(true);
            // 原版没有附加项：版本选择与 Fabric API / OptiFine 两行都不显示
            loaderVerCombo.setVisible(false);
            loaderVerCombo.setManaged(false);
            detailFabricApiRow.setVisible(false);
            detailFabricApiRow.setManaged(false);
            detailOptiFineRow.setVisible(false);
            detailOptiFineRow.setManaged(false);
            boolean inst = mc.getInstalled().contains(detailVersion.id);
            detailInstallBtn.setText(inst ? "重装原版" : "安 装");
            return;
        }
        detailInstallBtn.setText("安装 " + kindLabel(kind));
        boolean fabric = "fabric".equals(kind);
        detailFabricApiRow.setVisible(fabric);
        detailFabricApiRow.setManaged(fabric);
        if (fabric) loadFabricApiChoices(detailVersion.id);
        // OptiFine 只在 Forge + 该 MC 版本有 OptiFine 构建时显示（拉取成功且非空才出现）
        detailOptiFineRow.setVisible(false);
        detailOptiFineRow.setManaged(false);
        if ("forge".equals(kind)) loadOptiFineChoices(detailVersion.id);
        loaderVerCombo.setVisible(true);
        loaderVerCombo.setManaged(true);
        loaderVerCombo.setDisable(false);
        loaderVerCombo.getItems().clear();
        loaderVerCombo.setPromptText("加载中…");
        String mcVer = detailVersion.id;
        loaderListFuture(kind, mcVer).whenComplete((vs, err) -> Platform.runLater(() -> {
            if (!kind.equals(selectedLoader()) || !mcVer.equals(detailVersion.id)) return;   // 已切换则不覆盖
            if (err != null) {
                loaderListCache.remove(kind + "|" + mcVer);   // 失败不留缓存，重选可重试
                log(kindLabel(kind) + " 版本列表获取失败：" + (err.getCause() != null ? err.getCause() : err).getMessage());
                loaderVerCombo.setPromptText("加载失败，重选可重试");
                return;
            }
            fillLoaderCombo(vs);
        }));
    }

    /** 取（或发起）某加载器在某 MC 版本下的版本列表请求：同键并发去重，30 分钟内复用 */
    private CompletableFuture<List<String>> loaderListFuture(String kind, String mcVer) {
        String key = kind + "|" + mcVer;
        synchronized (loaderListCache) {
            LoaderList cached = loaderListCache.get(key);
            if (cached != null && System.currentTimeMillis() - cached.at() < LOADER_LIST_TTL_MS) return cached.future();
            CompletableFuture<List<String>> f = new CompletableFuture<>();
            loaderListCache.put(key, new LoaderList(f, System.currentTimeMillis()));
            pool.submit(() -> {
                try {
                    f.complete(mc.listLoaderVersions(kind, mcVer));
                } catch (Exception ex) {
                    f.completeExceptionally(ex);
                }
            });
            return f;
        }
    }

    /** Fabric API 下拉项：不安装 / 自动（最新） / 该 MC 版本下可用的具体版本 */
    private void loadFabricApiChoices(String mcVer) {
        detailFabricApiMcVer = mcVer;
        detailFabricApiAll = List.of();
        detailFabricApiVersions = List.of();
        detailFabricApiLoaded = false;
        detailFabricApiFailed = false;
        detailFabricApiSeq++;   // 丢弃上一轮仍在进行的过滤结果
        detailFabricApiCombo.getItems().setAll("加载中…");
        detailFabricApiCombo.getSelectionModel().selectFirst();
        detailFabricApiCombo.setDisable(true);
        mc.listModVersions("fabric-api", mcVer, "fabric").whenComplete((vs, err) -> {
            Platform.runLater(() -> {
                if (!mcVer.equals(detailFabricApiMcVer) || !"fabric".equals(selectedLoader())) return;
                if (err != null) {
                    Throwable cause = err.getCause() != null ? err.getCause() : err;
                    log("Fabric API 版本列表获取失败：" + cause.getMessage());
                    // 拉取失败时退回旧行为：允许直接装最新（不阻塞安装）
                    detailFabricApiFailed = true;
                    detailFabricApiCombo.setDisable(false);
                    detailFabricApiCombo.getItems().setAll("不安装", "自动（最新）");
                    detailFabricApiCombo.getSelectionModel().select(1);
                    updateFabricApiWarning();
                    return;
                }
                detailFabricApiAll = vs == null ? List.of() : vs;
                detailFabricApiLoaded = true;
                refreshFabricApiCompat();
            });
        });
    }

    /** 按当前选中的 Fabric Loader 过滤 Fabric API；没有兼容版本时显示「无可用版本」并禁用下拉 */
    private void refreshFabricApiCompat() {
        long seq = ++detailFabricApiSeq;
        if (detailFabricApiCombo == null) return;
        String loaderVer = selectedLoaderVersion();
        detailFabricApiVersions = List.of();
        if (detailFabricApiFailed) {   // 名单拉取失败：保持可用的「不安装 / 自动最新」
            detailFabricApiCombo.getItems().setAll("不安装", "自动（最新）");
            detailFabricApiCombo.getSelectionModel().select(1);
            detailFabricApiCombo.setDisable(false);
            updateFabricApiWarning();
            return;
        }
        detailFabricApiCombo.getItems().setAll("加载中…");
        detailFabricApiCombo.getSelectionModel().selectFirst();
        detailFabricApiCombo.setDisable(true);
        if (detailFabricApiLoaded && detailFabricApiAll.isEmpty()) {
            // 该 MC 版本没有 Fabric API：显示「无可用版本」并禁用
            detailFabricApiCombo.getItems().setAll("无可用版本");
            detailFabricApiCombo.getSelectionModel().selectFirst();
            updateFabricApiWarning();
            return;
        }
        // 名单或加载器版本还没就绪：保持加载中，等另一项就绪时会再次刷新
        if (!detailFabricApiLoaded || loaderVer == null) return;
        List<MinecraftService.ModVersion> all = detailFabricApiAll;
        pool.submit(() -> {
            List<MinecraftService.ModVersion> compat;
            try {
                compat = filterFabricApiForLoader(all, loaderVer);
            } catch (Exception ex) {
                Platform.runLater(() -> log("Fabric API 兼容性检测失败：" + ex.getMessage()));
                compat = null;
            }
            List<MinecraftService.ModVersion> f = compat;
            Platform.runLater(() -> {
                if (seq != detailFabricApiSeq || !"fabric".equals(selectedLoader())) return;
                detailFabricApiCombo.setDisable(false);
                if (f == null) {
                    detailFabricApiCombo.getItems().setAll("不安装", "自动（最新）");
                    detailFabricApiCombo.getSelectionModel().select(1);
                    updateFabricApiWarning();
                    return;
                }
                detailFabricApiVersions = f;
                if (f.isEmpty()) {
                    detailFabricApiCombo.getItems().setAll("无可用版本");
                    detailFabricApiCombo.getSelectionModel().selectFirst();
                    detailFabricApiCombo.setDisable(true);
                    updateFabricApiWarning();
                    return;
                }
                List<String> items = new ArrayList<>();
                items.add("不安装");
                items.add("自动（最新）");
                for (MinecraftService.ModVersion v : f) {
                    if (v.versionNumber() != null && !v.versionNumber().isBlank())
                        items.add(v.versionNumber());
                }
                String keep = detailFabricApiCombo.getValue();
                detailFabricApiCombo.getItems().setAll(items);
                if (keep != null && items.contains(keep)) detailFabricApiCombo.setValue(keep);
                else detailFabricApiCombo.getSelectionModel().select(1);
                updateFabricApiWarning();
            });
        });
    }

    /** 有可用 Fabric API 但用户选了「不安装」时显示红字警告；加载中/无可用版本/未安装列表时不显示 */
    private void updateFabricApiWarning() {
        if (detailFabricApiWarn == null || detailFabricApiCombo == null) return;
        boolean show = "fabric".equals(selectedLoader())
                && !detailFabricApiCombo.isDisable()
                && !detailFabricApiVersions.isEmpty()
                && "不安装".equals(detailFabricApiCombo.getValue());
        detailFabricApiWarn.setVisible(show);
        detailFabricApiWarn.setManaged(show);
    }

    /**
     * Fabric API 的 Loader 最低要求随时间单调升高（越新的 API 要求越新的 Loader），
     * 因此用二分查找定位第一个兼容版本，它及更旧的版本都视为兼容。
     */
    private List<MinecraftService.ModVersion> filterFabricApiForLoader(
            List<MinecraftService.ModVersion> all, String loaderVer) throws Exception {
        List<MinecraftService.ModVersion> sorted = new ArrayList<>(all);
        sorted.sort((a, b) -> {
            String da = a.datePublished() == null ? "" : a.datePublished();
            String db = b.datePublished() == null ? "" : b.datePublished();
            return db.compareTo(da);
        });
        int lo = 0, hi = sorted.size();
        // 常见情况：最新版就兼容（只下载 1 个 jar）
        if (isLoaderCompatible(sorted.get(0), loaderVer)) return new ArrayList<>(sorted);
        // 最老的也不兼容 → 无可用版本
        if (!isLoaderCompatible(sorted.get(sorted.size() - 1), loaderVer)) return List.of();
        while (lo < hi) {
            int mid = (lo + hi) / 2;
            if (isLoaderCompatible(sorted.get(mid), loaderVer)) hi = mid;
            else lo = mid + 1;
        }
        if (lo >= sorted.size()) return List.of();
        return new ArrayList<>(sorted.subList(lo, sorted.size()));
    }

    private boolean isLoaderCompatible(MinecraftService.ModVersion v, String loaderVer) throws Exception {
        String min = mc.fabricApiMinLoader(v);
        return min.isBlank() || MinecraftService.versionAtLeast(loaderVer, min);
    }

    /** Forge 页面：拉取该 MC 版本可用的 OptiFine，并查它们对 Forge 的兼容性 */
    private void loadOptiFineChoices(String mcVer) {
        detailOptiFineMcVer = mcVer;
        detailOptiFineVersions = List.of();
        detailOptiFineCompat = Map.of();
        detailOptiFineCombo.getItems().setAll("不安装");
        detailOptiFineCombo.getSelectionModel().clearSelection();
        detailOptiFineCombo.setPromptText("加载中…");
        loaderListFuture("optifine", mcVer).whenComplete((vs, err) -> {
            if (err != null || vs == null || vs.isEmpty()) return;   // 该 MC 版本没有 OptiFine
            pool.submit(() -> {
                Map<String, String> compat;
                try {
                    compat = mc.optiFineForgeCompat(mcVer, vs);
                } catch (Exception ex) {
                    log("OptiFine 兼容信息获取失败：" + ex.getMessage());
                    compat = Map.of();
                }
                Map<String, String> fCompat = compat;
                Platform.runLater(() -> {
                    if (!mcVer.equals(detailOptiFineMcVer) || !"forge".equals(selectedLoader())) return;
                    detailOptiFineCombo.setPromptText(null);
                    detailOptiFineVersions = vs;
                    detailOptiFineCompat = fCompat;
                    updateOptiFineRowSelection();
                });
            });
        });
    }

    /** 当前加载器选择解析出的具体版本号；「自动」取列表里最新的那个 */
    private String selectedLoaderVersion() {
        if (loaderVerCombo == null) return null;
        String v = loaderVerCombo.getValue();
        if (v == null || v.isBlank() || "加载中…".equals(v)) return null;
        if (v.startsWith("自动")) {
            for (String s : loaderVerCombo.getItems()) {
                if (s != null && !s.startsWith("自动") && !s.isBlank()) return s;
            }
            return null;
        }
        return v;
    }

    /** 按当前 Forge 版本刷新 OptiFine 行：只列出兼容该 Forge 的 OptiFine，没有就整行隐藏 */
    private void updateOptiFineRowSelection() {
        if (detailOptiFineCombo == null || detailOptiFineRow == null) return;
        if (!"forge".equals(selectedLoader())) {
            detailOptiFineRow.setVisible(false);
            detailOptiFineRow.setManaged(false);
            return;
        }
        String fv = selectedLoaderVersion();
        if (fv == null) {
            detailOptiFineRow.setVisible(false);
            detailOptiFineRow.setManaged(false);
            return;
        }
        List<String> eligible = new ArrayList<>();
        for (String label : detailOptiFineVersions) {
            if (!detailOptiFineCompat.containsKey(label)) continue;
            String limit = detailOptiFineCompat.get(label);
            if (limit == null) continue;   // 明确不兼容
            if (limit.isBlank() || MinecraftService.forgeVersionAtMost(fv, limit)) eligible.add(label);
        }
        if (eligible.isEmpty()) {
            detailOptiFineRow.setVisible(false);
            detailOptiFineRow.setManaged(false);
            return;
        }
        List<String> items = new ArrayList<>();
        items.add("不安装");
        items.addAll(eligible);
        String keep = detailOptiFineCombo.getValue();
        detailOptiFineCombo.getItems().setAll(items);
        if (keep != null && items.contains(keep)) detailOptiFineCombo.setValue(keep);
        else detailOptiFineCombo.getSelectionModel().clearSelection();   // 默认空白，不自动选
        detailOptiFineRow.setVisible(true);
        detailOptiFineRow.setManaged(true);
    }

    private void fillLoaderCombo(List<String> vs) {
        loaderVerCombo.getItems().clear();
        if (vs.isEmpty()) {
            loaderVerCombo.setPromptText("无可用版本");
            return;
        }
        loaderVerCombo.getItems().add("自动（最新）");
        loaderVerCombo.getItems().addAll(vs);
        loaderVerCombo.getSelectionModel().selectFirst();
        loaderVerCombo.setPromptText(null);
    }

    /** 统一安装入口：按当前互斥选中的安装方式执行 */
    private void onDetailInstall() {
        if (detailVersion == null) return;
        String kind = selectedLoader();
        String mcVer = detailVersion.id;
        String apiChoice = detailFabricApiCombo == null ? null : detailFabricApiCombo.getValue();
        // 「不安装」跳过；未选择（null）或选了「自动（最新）」→ 装最新兼容版；否则装指定版本
        final boolean fabricApiEnabled = "fabric".equals(kind) && detailFabricApiCombo != null
                && !detailFabricApiCombo.isDisable() && !"不安装".equals(apiChoice)
                && !"无可用版本".equals(apiChoice);
        final String apiWanted = (apiChoice == null || apiChoice.startsWith("自动")) ? null : apiChoice;
        final List<MinecraftService.ModVersion> apiVersions = detailFabricApiVersions;
        String ofChoice = detailOptiFineCombo == null ? null : detailOptiFineCombo.getValue();
        // Forge 页面：只有当前 Forge 版本支持且用户明确选了 OptiFine 才安装（默认空白）
        final boolean optifineEnabled = "forge".equals(kind) && detailOptiFineRow != null
                && detailOptiFineRow.isVisible() && ofChoice != null && !"不安装".equals(ofChoice);
        final String ofWanted = ofChoice;
        final List<String> ofVersions = new ArrayList<>();
        if (detailOptiFineCombo != null) {
            for (String it : detailOptiFineCombo.getItems()) {
                if (!"不安装".equals(it) && !it.startsWith("自动")) ofVersions.add(it);
            }
        }
        String loaderVer = null;
        if (!"vanilla".equals(kind)) {
            String v = loaderVerCombo.getValue();
            if (v == null || v.isBlank()) {
                alert("未选择版本", "请先选择要安装的 " + kindLabel(kind) + " 版本。");
                return;
            }
            if (!v.startsWith("自动")) loaderVer = v;
        }
        final String fLoaderVer = loaderVer;
        detailInstallBtn.setDisable(true);
        detailProg.setProgress(0);
        detailStatus.setText("准备安装…");
        onDownloadStart("安装 " + kindLabel(kind) + " · " + mcVer);
        pool.submit(() -> {
            try {
                String id;
                if ("vanilla".equals(kind)) {
                    mc.install(detailVersion, this::log,
                            d -> Platform.runLater(() -> detailProg.setProgress(d / 100.0)),
                            s -> Platform.runLater(() -> detailStatus.setText(s)));
                    id = mcVer;
                } else {
                    id = mc.installLoader(kind, mcVer, fLoaderVer, this::log,
                            d -> Platform.runLater(() -> detailProg.setProgress(d / 100.0)),
                            s -> Platform.runLater(() -> detailStatus.setText(s)));
                }
                // Fabric：按用户选择安装 Fabric API（只允许当前 Loader 兼容的版本）
                if (fabricApiEnabled) {
                    final String loaderId = id;
                    Platform.runLater(() -> detailStatus.setText("正在安装 Fabric API…"));
                    try {
                        String apiUrl = null;
                        if (apiWanted != null) {
                            for (MinecraftService.ModVersion v : apiVersions) {
                                if (apiWanted.equals(v.versionNumber())) { apiUrl = v.fileUrl(); break; }
                            }
                        } else if (!apiVersions.isEmpty()) {
                            apiUrl = apiVersions.get(0).fileUrl();   // 最新兼容版
                        }
                        if (apiUrl == null || apiUrl.isBlank()) {
                            log("当前 Fabric Loader 没有可用的 Fabric API 版本，已跳过");
                        } else {
                            Path mods = modsDirFor(loaderId);
                            mc.downloadModByUrl(apiUrl, mods).join();
                            log("已安装 Fabric API" + (apiWanted == null ? "（最新兼容版）" : " " + apiWanted)
                                    + " → " + mods);
                        }
                    } catch (Exception fe) {
                        Throwable cause = fe.getCause() != null ? fe.getCause() : fe;
                        log("Fabric API 安装失败：" + cause.getMessage()
                                + "（Fabric 已装好，可稍后在 Mod 下载页手动安装）");
                    }
                }
                // Forge：可选把 OptiFine 以 Mod 形式放进 mods（不安装 / 自动最新 / 指定版本）
                if (optifineEnabled) {
                    final String loaderId = id;
                    try {
                        String label = ofWanted != null ? ofWanted
                                : (ofVersions.isEmpty() ? null : ofVersions.get(0));
                        if (label == null) {
                            log("未找到可用的 OptiFine 版本，已跳过");
                        } else {
                            Platform.runLater(() -> detailStatus.setText("正在安装 OptiFine…"));
                            Path mods = modsDirFor(loaderId);
                            String fn = mc.installOptiFineMod(mcVer, label, mods);
                            log("已安装 OptiFine " + label + " → " + mods.resolve(fn));
                        }
                    } catch (Exception oe) {
                        Throwable cause = oe.getCause() != null ? oe.getCause() : oe;
                        log("OptiFine 安装失败：" + cause.getMessage()
                                + "（Forge 已装好，可稍后在 Mod 下载页手动安装）");
                    }
                }
                mc.monitor.finishOk();
                String fId = id;
                Platform.runLater(() -> {
                    onDownloadEnd();
                    detailStatus.setText("安装完成：" + fId);
                    detailInstalled.setText(I18n.t("安装状态：已安装"));
                    refreshInstalled();
                    installedVerBox.getSelectionModel().select(fId);
                });
            } catch (Exception ex) {
                mc.monitor.finishFail(ex.getMessage());
                Platform.runLater(() -> {
                    onDownloadEnd();
                    log(kindLabel(kind) + " 安装失败：" + ex.getMessage());
                    detailStatus.setText("安装失败：" + ex.getMessage());
                    showToast("安装失败：" + ex.getMessage(), true);
                });
            } finally {
                Platform.runLater(() -> detailInstallBtn.setDisable(false));
            }
        });
    }

    /* ==================== 文件浏览 ==================== */
    private void browseJava() {
        FileChooser fc = new FileChooser();
        fc.setTitle("选择 Java 可执行文件");
        fc.getExtensionFilters().add(
                new FileChooser.ExtensionFilter("Java", "javaw.exe", "java.exe"));
        File f = fc.showOpenDialog(javaField.getScene().getWindow());
        if (f != null) {
            javaField.setText(f.getAbsolutePath());
            mc.javaPath = f.getAbsolutePath();
            mc.autoJava = false;
            autoJavaBox.setSelected(false);
            javaField.setDisable(false);
            saveConfig();
        }
    }

    private void browseDir() {
        DirectoryChooser dc = new DirectoryChooser();
        dc.setTitle("选择游戏目录");
        if (Files.isDirectory(mc.gameDir)) dc.setInitialDirectory(mc.gameDir.toFile());
        File f = dc.showDialog(dirField.getScene().getWindow());
        if (f != null) {
            mc.gameDir = f.toPath();
            dirField.setText(mc.gameDir.toString());
            saveConfig();
            refreshInstalled();
        }
    }

    private void rescanJava() {
        pool.submit(() -> {
            JavaLocator.clearCache();
            List<JavaLocator.JavaInfo> all = JavaLocator.scan();
            String text = all.isEmpty() ? "未找到任何 Java，请先安装。"
                    : "找到 " + all.size() + " 个 Java："
                    + String.join("、", all.stream().map(j -> "Java " + j.major).distinct().toList());
            Platform.runLater(() -> {
                javaScanInfo.setText(text);
                log(text);
            });
        });
    }

    /**
     * 首次启动的 Java 初始化（只在 java.cache 缓存文件不存在时真正扫盘）：
     * 1) 有缓存 → 直接读缓存里的 Java，不扫描；
     * 2) 无缓存（首次启动）→ 全盘扫描一次并把结果写进 YHCL\java.cache；
     * 3) 首扫一个 Java 都没有 → 弹窗提醒安装（不自动下载），点击按钮用浏览器打开 Java 官网。
     * 之后每次启动都只读缓存，不再扫描系统。
     */
    private void ensureJavaOnFirstRun() {
        pool.submit(() -> {
            try {
                List<JavaLocator.JavaInfo> found = JavaLocator.scan();   // 首次=全盘扫+落盘；以后=读缓存
                if (!found.isEmpty()) return;
                log("未在电脑上找到任何 Java，请按弹窗提示前往官网安装。");
                // 清掉 #empty 缓存：用户装好 Java 后下次启动会重新扫盘（否则缓存会一直返回空）
                JavaLocator.clearCache();
                Platform.runLater(() -> showJavaMissingDialog("未检测到 Java",
                        "启动器需要电脑上安装 Java 21 或更高版本才能运行和启动游戏。\n"
                                + "请点击下方按钮前往 Java 官方网站下载安装，安装完成后重新打开启动器。", 21));
            } catch (Exception e) {
                log("Java 初始化失败：" + e.getMessage());
            }
        });
    }

    /**
     * Java 缺失提示弹窗（与启动器同一套浅色玻璃 + 青绿按钮风格）：
     * 不提供任何需要复制的网址，点按钮直接用系统浏览器打开官方下载页。
     */
    private void showJavaMissingDialog(String title, String message, int requiredMajor) {
        if (!Platform.isFxApplicationThread()) {
            Platform.runLater(() -> showJavaMissingDialog(title, message, requiredMajor));
            return;
        }
        Stage st = new Stage();
        st.initModality(Modality.APPLICATION_MODAL);
        st.initOwner(rootPane.getScene().getWindow());
        st.setTitle(title);
        st.setResizable(false);

        Label badge = new Label("!");
        badge.setStyle("-fx-background-color: linear-gradient(from 0% 0% to 100% 100%, #2dd4bf, #0d9488);"
                + " -fx-background-radius: 16; -fx-text-fill: white; -fx-font-size: 20px;"
                + " -fx-font-weight: 900; -fx-min-width: 36; -fx-min-height: 36; -fx-alignment: center;");

        Label head = new Label(title);
        head.getStyleClass().add("h2");
        Label sub = new Label("可选择手动安装，或由启动器直接下载");
        sub.getStyleClass().addAll("small", "muted");
        VBox headBox = new VBox(3, head, sub);
        HBox header = new HBox(12, badge, headBox);
        header.setAlignment(Pos.CENTER_LEFT);

        Label tip = new Label(message);
        tip.getStyleClass().add("muted");
        tip.setWrapText(true);
        tip.setMaxWidth(430);

        Label note = new Label("「打开 Java 官网」会用浏览器打开 Eclipse Adoptium 官方下载页；"
                + "「下载 Java N」会直接把 Mojang 官方的对应版本运行时下载到启动器目录，完成后重新点「启动游戏」即可。"
                        .replace("N", String.valueOf(requiredMajor > 0 ? requiredMajor : 21)));
        note.getStyleClass().addAll("small", "muted");
        note.setWrapText(true);
        note.setMaxWidth(430);

        int need = requiredMajor > 0 ? requiredMajor : 21;
        Button open = new Button("打开 Java 官网");
        open.getStyleClass().add("ghost-btn");
        open.setOnAction(e -> openJavaOfficial(requiredMajor));
        Button dl = new Button("下载 Java " + need);
        dl.getStyleClass().add("accent-btn");
        dl.setOnAction(e -> {
            // 点击后立刻关闭弹窗，下载进度改由右下角下载球展示
            st.close();
            onDownloadStart("下载 Java " + need + "：");
            pool.submit(() -> {
                String got = null;
                try {
                    got = mc.ensureJavaRuntime(need, App.this::log);
                } catch (Exception ex) {
                    log("下载 Java " + need + " 失败：" + ex.getMessage());
                }
                final String ok = got;
                Platform.runLater(() -> {
                    if (ok != null) {
                        JavaLocator.clearCache();
                        mc.monitor.setPhase(MinecraftService.Phase.DONE, "Java " + need + " 已就绪");
                        showToast("Java " + need + " 已就绪，请再次点击「启动游戏」", false);
                        log("Java " + need + " 已安装：" + ok);
                    } else {
                        mc.monitor.setPhase(MinecraftService.Phase.FAILED, "Java " + need + " 下载失败");
                        showToast("Java 下载失败，请改用「打开 Java 官网」手动安装", true);
                    }
                    onDownloadEnd();
                });
            });
        });
        HBox btns = new HBox(10, open, dl);
        btns.setAlignment(Pos.CENTER_RIGHT);

        VBox box = new VBox(16, header, tip, note, btns);
        box.setPadding(new Insets(26));
        box.setPrefWidth(490);

        Scene scene = new Scene(box);
        scene.setFill(Color.web("#f4fbfa"));
        var css = getClass().getResource(DARKSLATE_CSS);
        if (css != null) scene.getStylesheets().add(css.toExternalForm());
        st.setScene(scene);
        st.show();
    }

    /** 用系统浏览器打开 Java 官方下载页（Eclipse Adoptium / Temurin） */
    private void openJavaOfficial(int requiredMajor) {
        int v = requiredMajor > 0 ? requiredMajor : 21;
        String url = "https://adoptium.net/temurin/releases/?version=" + v;
        try {
            Desktop.getDesktop().browse(URI.create(url));
            log("已在浏览器打开 Java 官方下载页：" + url);
        } catch (Exception ex) {
            log("无法自动打开浏览器，请手动访问 " + url);
            showToast("无法自动打开浏览器", true);
        }
    }

    /**
     * 更新弹窗左侧圆形徽标：箭头用填充图形绘制（够大够粗，不依赖字体字重）。
     * arrow = true 显示向上箭头，false 显示信息图标。
     */
    private StackPane updateBadge(boolean arrow) {
        StackPane badge = new StackPane();
        badge.setMinSize(44, 44);
        badge.setPrefSize(44, 44);
        badge.setMaxSize(44, 44);
        badge.setStyle("-fx-background-color: linear-gradient(from 0% 0% to 100% 100%, #2dd4bf, #0d9488);"
                + " -fx-background-radius: 22;");
        if (arrow) {
            SVGPath p = new SVGPath();
            p.setContent("M12 2 L4 10 L8.6 10 L8.6 21 L15.4 21 L15.4 10 L20 10 Z");
            p.setFill(Color.WHITE);
            p.setScaleX(1.45);
            p.setScaleY(1.45);
            badge.getChildren().add(p);
        } else {
            Label i = new Label("i");
            i.setStyle("-fx-text-fill: white; -fx-font-size: 23px; -fx-font-weight: 900;");
            badge.getChildren().add(i);
        }
        return badge;
    }

    /**
     * 更新提示弹窗：与启动器同风格的浅色卡片 + 圆角徽标；
     * pageUrl 非空时显示「打开发布页」（一键浏览器打开）与「稍后再说」，为空时只显示「我知道了」。
     */
    private void showUpdateDialog(String title, String subtitle, String message, String pageUrl) {
        if (!Platform.isFxApplicationThread()) {
            Platform.runLater(() -> showUpdateDialog(title, subtitle, message, pageUrl));
            return;
        }
        Stage st = new Stage();
        st.initModality(Modality.APPLICATION_MODAL);
        st.initOwner(rootPane.getScene().getWindow());
        st.setTitle("检查更新");
        st.setResizable(false);

        StackPane badge = updateBadge(pageUrl != null);

        Label head = new Label(title);
        head.getStyleClass().add("h2");
        Label sub = new Label(subtitle);
        sub.getStyleClass().addAll("small", "muted");
        sub.setWrapText(true);
        sub.setMaxWidth(420);
        VBox headBox = new VBox(3, head, sub);
        HBox header = new HBox(12, badge, headBox);
        header.setAlignment(Pos.CENTER_LEFT);

        Label tip = new Label(message);
        tip.getStyleClass().add("muted");
        tip.setWrapText(true);
        tip.setMaxWidth(430);

        HBox btns;
        if (pageUrl != null) {
            Button later = new Button("稍后再说");
            later.getStyleClass().add("ghost-btn");
            later.setOnAction(e -> st.close());
            Button open = new Button("打开发布页");
            open.getStyleClass().add("accent-btn");
            open.setOnAction(e -> {
                st.close();
                openUpdatePage(pageUrl);
            });
            btns = new HBox(10, later, open);
        } else {
            Button ok = new Button("我知道了");
            ok.getStyleClass().add("ghost-btn");
            ok.setOnAction(e -> st.close());
            btns = new HBox(ok);
        }
        btns.setAlignment(Pos.CENTER_RIGHT);

        VBox box = new VBox(16, header, tip, btns);
        box.setPadding(new Insets(26));
        box.setPrefWidth(490);

        Scene scene = new Scene(box);
        scene.setFill(Color.web("#f4fbfa"));
        var css = getClass().getResource(DARKSLATE_CSS);
        if (css != null) scene.getStylesheets().add(css.toExternalForm());
        st.setScene(scene);
        st.show();
    }

    /** 用系统浏览器打开发布页（失败则提示，不抛异常） */
    private void openUpdatePage(String url) {
        try {
            Desktop.getDesktop().browse(URI.create(url));
            log("已在浏览器打开发布页：" + url);
        } catch (Exception ex) {
            log("无法自动打开发布页：" + ex.getMessage());
            showToast("无法自动打开浏览器", true);
        }
    }

    /** 发现新版本：可直接在启动器内下载新版，覆盖原 exe 后自动重启到新版本 */
    private void showUpdateFoundDialog(UpdateChecker.Latest up) {
        if (!Platform.isFxApplicationThread()) {
            Platform.runLater(() -> showUpdateFoundDialog(up));
            return;
        }
        Stage st = new Stage();
        st.initModality(Modality.APPLICATION_MODAL);
        st.initOwner(rootPane.getScene().getWindow());
        st.setTitle("检查更新");
        st.setResizable(false);

        StackPane badge = updateBadge(true);

        Label head = new Label("发现新版本 " + up.tag());
        head.getStyleClass().add("h2");
        Label sub = new Label("数据源：" + up.source() + "　当前版本：v" + Launcher.VERSION);
        sub.getStyleClass().addAll("small", "muted");
        sub.setWrapText(true);
        sub.setMaxWidth(420);
        VBox headBox = new VBox(3, head, sub);
        HBox header = new HBox(12, badge, headBox);
        header.setAlignment(Pos.CENTER_LEFT);

        Label tip = new Label("点「立即更新」直接下载新版并覆盖当前启动器，下载完成后会自动关闭并重新打开。");
        tip.getStyleClass().add("muted");
        tip.setWrapText(true);
        tip.setMaxWidth(430);

        ProgressBar bar = new ProgressBar(0);
        bar.setMaxWidth(Double.MAX_VALUE);
        bar.setVisible(false);
        bar.setManaged(false);
        Label status = new Label();
        status.getStyleClass().addAll("small", "muted");
        status.setWrapText(true);
        status.setMaxWidth(430);
        status.setVisible(false);
        status.setManaged(false);

        Button later = new Button("稍后再说");
        later.getStyleClass().add("ghost-btn");
        later.setOnAction(e -> st.close());
        Button page = new Button("打开发布页");
        page.getStyleClass().add("ghost-btn");
        page.setOnAction(e -> openUpdatePage(up.pageUrl()));
        Button upd = new Button("立即更新");
        upd.getStyleClass().add("accent-btn");
        upd.setOnAction(e -> {
            Path exe = currentExePath();
            if (exe == null) {
                status.setText("没找到启动器 exe 的位置（可能是以 jar 方式运行），请用「打开发布页」手动下载。");
                status.setVisible(true);
                status.setManaged(true);
                st.sizeToScene();   // 新行显示后同步窗口高度，避免文字/按钮挤在一起
                return;
            }
            upd.setDisable(true);
            later.setDisable(true);
            page.setDisable(true);
            upd.setText("下载中…");
            bar.setVisible(true);
            bar.setManaged(true);
            status.setVisible(true);
            status.setManaged(true);
            status.setText("正在下载 " + up.tag() + "…");
            st.sizeToScene();   // 进度条与状态行出现后窗口要跟着长高，否则会和按钮重叠
            pool.submit(() -> downloadAndApplyUpdate(up, exe, bar, status, () -> {
                upd.setText("立即更新");
                upd.setDisable(false);
                later.setDisable(false);
                page.setDisable(false);
                st.sizeToScene();
            }));
        });
        HBox btns = new HBox(10, later, page, upd);
        btns.setAlignment(Pos.CENTER_RIGHT);

        VBox box = new VBox(16, header, tip, bar, status, btns);
        box.setPadding(new Insets(26));
        box.setPrefWidth(490);

        Scene scene = new Scene(box);
        scene.setFill(Color.web("#f4fbfa"));
        var css = getClass().getResource(DARKSLATE_CSS);
        if (css != null) scene.getStylesheets().add(css.toExternalForm());
        st.setScene(scene);
        st.show();
    }

    /** 当前启动器 exe 的完整路径（SFX stub 启动时写入 YHCL\launcher.path）；开发期以 jar 运行返回 null */
    private static Path currentExePath() {
        try {
            Path f = Launcher.appDir().resolve("launcher.path");
            if (Files.isRegularFile(f)) {
                String s = Files.readString(f, StandardCharsets.UTF_8).trim();
                if (!s.isEmpty()) {
                    Path p = Path.of(s);
                    if (Files.isRegularFile(p)) return p;
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    /** 下载新版到临时文件 → 校验是 PE 可执行文件 → 覆盖原 exe → 延迟重启 */
    private void downloadAndApplyUpdate(UpdateChecker.Latest up, Path exe,
                                        ProgressBar bar, Label status, Runnable onFail) {
        Path tmp = exe.resolveSibling(exe.getFileName().toString() + ".new");
        try {
            long[] lastUi = {0};
            UpdateChecker.download(up, tmp, (done, total) -> {
                long now = System.currentTimeMillis();
                if (now - lastUi[0] < 120 && (total <= 0 || done < total)) return;   // 限频，别把 FX 线程刷爆
                lastUi[0] = now;
                String txt = total > 0
                        ? String.format(java.util.Locale.ROOT, "正在下载 %s：%.1f / %.1f MB（%.0f%%）",
                        up.tag(), done / 1048576.0, total / 1048576.0, done * 100.0 / total)
                        : String.format(java.util.Locale.ROOT, "正在下载 %s：%.1f MB", up.tag(), done / 1048576.0);
                Platform.runLater(() -> {
                    if (total > 0) bar.setProgress(Math.min(1, done * 1.0 / total));
                    status.setText(txt);
                });
            });
            long size = Files.size(tmp);
            if (size < 3L * 1024 * 1024 || !isPeFile(tmp)) {   // 防止把错误页/半截文件当成 exe
                Files.deleteIfExists(tmp);
                throw new IOException("下载文件校验失败（" + size + " 字节），请稍后重试");
            }
            Platform.runLater(() -> status.setText("下载完成，正在替换启动器…"));
            try {
                Files.move(tmp, exe, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception e) {
                Files.deleteIfExists(tmp);
                throw new IOException("无法覆盖原启动器（可能被占用或没有写入权限）：" + e.getMessage());
            }
            log("自更新完成：" + exe + "（" + size + " 字节），准备重启");
            Platform.runLater(() -> {
                status.setText("更新完成，正在重启启动器…");
                PauseTransition wait = new PauseTransition(Duration.millis(900));
                wait.setOnFinished(ev -> relaunchApplication(exe));
                wait.play();
            });
        } catch (Exception e) {
            log("自更新失败：" + e);
            try { Files.deleteIfExists(tmp); } catch (Exception ignored) { }
            Platform.runLater(() -> {
                status.setText("更新失败：" + e.getMessage());
                onFail.run();
            });
        }
    }

    /** 文件头是否为 PE（MZ） */
    private static boolean isPeFile(Path p) {
        try (var in = Files.newInputStream(p)) {
            byte[] b = in.readNBytes(2);
            return b.length == 2 && b[0] == 'M' && b[1] == 'Z';
        } catch (Exception e) {
            return false;
        }
    }

    /** 延迟启动新 exe：先让当前进程完全退出（释放 jar 文件锁），再启动新版 */
    private void relaunchApplication(Path exe) {
        try {
            new ProcessBuilder("powershell", "-NoProfile", "-WindowStyle", "Hidden", "-Command",
                    "Start-Sleep -Milliseconds 1500; Start-Process -FilePath '" + exe + "'").start();
        } catch (Exception e) {
            log("重启启动器失败：" + e);
        }
        Platform.exit();
        System.exit(0);
    }

    /* ==================== 杂项 ==================== */
        private void onDeleteVersion(String id) {
        if (id == null || id.isBlank()) { statusLabel.setText("没有可删除的版本"); return; }
        log("请求删除版本：" + id);
        Launcher.diag("delete request: " + id + " dir=" + mc.gameDir.resolve("versions").resolve(id));
        if (!confirmWarning("即将删除版本 " + id + "：\nversions\\" + id
                + " 目录将被永久删除（存档和 mods 不受影响），是否确定？")) return;
        statusLabel.setText("正在删除 " + id + "…");
        pool.submit(() -> {
            try {
                mc.deleteVersion(id);
                log("版本已删除：" + id);
                Launcher.diag("delete ok: " + id);
                Platform.runLater(() -> {
                    refreshInstalled();
                    refreshVerSelPage();   // 版本选择页同步移除该行
                    statusLabel.setText("已删除：" + id);
                    showToast("已删除版本：" + id, false);
                });
            } catch (Exception ex) {
                log("删除版本失败：" + ex.getMessage());
                Launcher.diag("delete fail: " + id + " -> " + ex);
                Platform.runLater(() -> {
                    statusLabel.setText("删除失败：" + ex.getMessage());
                    showToast("删除失败：" + ex.getMessage(), true);
                });
            }
        });
    }

    /* ==================== 同目录 .minecraft 检测 ==================== */

    /**
     * 在启动器所在目录搜索 .minecraft 并显示已有的版本。
     * exe 模式下启动器本体在「exe 同级的 YHCL 解压目录」里运行，
     * 所以两处都找：解压目录本身 + exe 所在目录（解压目录的上一级）。
     * 找到装有版本最多的那个就切换过去 —— 用户把游戏和启动器放一起时无需手动配置。
     */
    private void detectLocalGameDir() {
        Path app = Launcher.appDir();
        List<Path> roots = new ArrayList<>(List.of(app));
        Path parent = app.getParent();
        if (parent != null) roots.add(parent);

        Path best = null;
        int bestCount = -1;
        for (Path root : roots) {
            Path g = root.resolve(".minecraft");
            int n = countVersions(g);
            if (n > bestCount) { bestCount = n; best = g; }
        }
        if (best == null || bestCount == 0 || best.equals(mc.gameDir)) return;

        mc.gameDir = best;
        dirField.setText(best.toString());
        saveConfig();
        log("检测到启动器同目录的 .minecraft（含 " + bestCount + " 个版本），已切换游戏目录：" + best);
    }

    /** 统计某个游戏目录下装了几个版本（有 <id>/<id>.json 才算） */
    private static int countVersions(Path gameDir) {
        Path dir = gameDir.resolve("versions");
        if (!Files.isDirectory(dir)) return 0;
        try (var s = Files.list(dir)) {
            return (int) s.filter(Files::isDirectory)
                    .filter(p -> Files.exists(p.resolve(p.getFileName().toString() + ".json")))
                    .count();
        } catch (IOException e) {
            return 0;
        }
    }

    private void refreshInstalled() {
        List<String> installed = mc.getInstalled();
        loaderTagCache.clear();   // 版本目录/版本 json 可能刚被整合包安装改写，重新识别加载器
        String prev = installedVerBox.getValue();
        installedVerBox.getItems().setAll(installed);
        // 优先恢复上次选择的版本；不存在（被删/改名）再退回本次会话的选择，最后取第一个
        String want = null;
        if (lastVersionId != null && !lastVersionId.isBlank() && installed.contains(lastVersionId)) want = lastVersionId;
        else if (prev != null && installed.contains(prev)) want = prev;
        if (want != null) installedVerBox.getSelectionModel().select(want);
        else if (!installed.isEmpty()) installedVerBox.getSelectionModel().selectFirst();
        updateSelLabel();
    }

    /** 把版本 id 显示成「MC 主版本 · 版本 id」，方便识别加载器版本对应的原版。 */
    private String verDisplay(String id) {
        if (id == null) return "";
        String mcVer = mc.getMcVersion(id);
        if (mcVer == null || mcVer.equals(id) || mcVer.isBlank()) return id;
        return mcVer + "  ·  " + id;
    }

    /** 下拉框下方的说明文字：选中版本的 MC 主版本 + 已安装总数。 */
    private void updateSelLabel() {
        List<String> installed = mc.getInstalled();
        if (installed.isEmpty()) {
            selLabel.setText("还没有安装任何版本，请到「下载」页下载");
            return;
        }
        String id = installedVerBox.getValue();
        if (id == null) {
            selLabel.setText("已安装 " + installed.size() + " 个版本");
            return;
        }
        String mcVer = mc.getMcVersion(id);
        String kind = id.equals(mcVer) ? "原版" : loaderName(id);
        selLabel.setText("Minecraft " + mcVer + "（" + kind + "） · 已安装 " + installed.size() + " 个版本");
    }

    /** 从版本 id 粗略判断加载器类型，仅用于显示。 */
    private String loaderName(String id) {
        if (id == null) return "原版";
        return switch (loaderTag(id)) {
            case "neoforge" -> "NeoForge";
            case "forge" -> "Forge";
            case "fabric" -> "Fabric";
            case "quilt" -> "Quilt";
            default -> "加载器";
        };
    }

    /** 从版本 id 推断 Modrinth 加载器 key（fabric/forge/neoforge），原版或未知返回 null */
    private String loaderKey(String id) {
        if (id == null) return null;
        String tag = loaderTag(id);
        return tag.isBlank() || "quilt".equals(tag) ? null : tag;
    }

        /* 日志批量合并：安装器/下载可能一秒吐几十行，逐行 runLater 会把 UI 队列刷爆导致卡死 */
    private final java.util.concurrent.ConcurrentLinkedQueue<String> logQueue = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private final java.util.concurrent.atomic.AtomicBoolean logFlushScheduled = new java.util.concurrent.atomic.AtomicBoolean();

    private void log(String msg) {
        logQueue.add("[" + LocalTime.now().format(TIME) + "] " + msg);
        if (logFlushScheduled.compareAndSet(false, true)) {
            Platform.runLater(() -> {
                logFlushScheduled.set(false);
                if (logArea == null) return;
                StringBuilder sb = new StringBuilder();
                String l;
                while ((l = logQueue.poll()) != null) sb.append(l).append('\n');
                if (sb.length() == 0) return;
                logArea.appendText(sb.toString());
                int len = logArea.getLength();
                if (len > 120_000) logArea.deleteText(0, len - 80_000);   // 防 TextArea 无限膨胀变卡
            });
        }
    }

    private void alert(String title, String msg) {
        Platform.runLater(() -> {
            Alert a = new Alert(Alert.AlertType.INFORMATION);
            a.setTitle(title);
            a.setHeaderText(null);
            a.setContentText(msg);
            a.showAndWait();
        });
    }

    /* ==================== 联机模块：一级入口（樱花 / UU 两个二级页） ==================== */

    private VBox buildFrpHub() {
        Label title = new Label("联机");
        title.getStyleClass().add("h2");
        HBox head = new HBox(12, title);
        head.setAlignment(Pos.CENTER_LEFT);

        /* ---- 樱花联机卡片 ---- */
        Label sakuraName = new Label("樱花联机（SakuraFrp）");
        sakuraName.getStyleClass().add("h2");
        Label sakuraDesc = new Label("通过 frpc 内网穿透实现 Minecraft 局域网联机："
                + "填写 SakuraFrp 访问密钥和隧道 ID，一键启动穿透，好友直连你的房间。");
        sakuraDesc.getStyleClass().addAll("muted", "small");
        sakuraDesc.setWrapText(true);
        Button sakuraBtn = new Button("打开樱花联机 →");
        sakuraBtn.getStyleClass().add("accent-btn");
        sakuraBtn.setPrefWidth(170);
        sakuraBtn.setPrefHeight(38);
        sakuraBtn.setOnAction(e -> showPage(frpPage, "联机 / 樱花联机"));
        VBox sakuraCard = new VBox(12, sakuraName, sakuraDesc, sakuraBtn);
        sakuraCard.getStyleClass().add("card");
        VBox.setVgrow(sakuraCard, Priority.ALWAYS);
        sakuraDesc.prefWidthProperty().bind(sakuraCard.widthProperty().subtract(32));

        /* ---- 陶瓦联机卡片 ---- */
        Label terraName = new Label("陶瓦联机（Terracotta）");
        terraName.getStyleClass().add("h2");
        Label terraDesc = new Label("开源 P2P 联机工具：一键创建房间生成邀请码，"
                + "好友输入邀请码加入即可联机；房间与 HMCL / PCL-CE / FMCL 等启动器互通。");
        terraDesc.getStyleClass().addAll("muted", "small");
        terraDesc.setWrapText(true);
        Button terraBtn = new Button("打开陶瓦联机 →");
        terraBtn.getStyleClass().add("accent-btn");
        terraBtn.setPrefWidth(170);
        terraBtn.setPrefHeight(38);
        terraBtn.setOnAction(e -> showPage(terraPage, "联机 / 陶瓦联机"));
        VBox terraCard = new VBox(12, terraName, terraDesc, terraBtn);
        terraCard.getStyleClass().add("card");
        VBox.setVgrow(terraCard, Priority.ALWAYS);
        terraDesc.prefWidthProperty().bind(terraCard.widthProperty().subtract(32));

        /* ---- VoxLink 卡片 ---- */
        Label voxName = new Label("VoxLink 联机");
        voxName.getStyleClass().add("h2");
        Label voxDesc = new Label("游戏内房间码联机 Mod：创建房间把 6 位房间码发给好友即可联机，"
                + "无需公网 IP；启动器一键把 Mod 装进游戏，进世界就能开房间。");
        voxDesc.getStyleClass().addAll("muted", "small");
        voxDesc.setWrapText(true);
        Button voxCBtn = new Button("打开 VoxLink 联机 →");
        voxCBtn.getStyleClass().add("accent-btn");
        voxCBtn.setPrefWidth(170);
        voxCBtn.setPrefHeight(38);
        voxCBtn.setOnAction(e -> showPage(voxPage, "联机 / VoxLink 联机"));
        VBox voxCard = new VBox(12, voxName, voxDesc, voxCBtn);
        voxCard.getStyleClass().add("card");
        VBox.setVgrow(voxCard, Priority.ALWAYS);
        voxDesc.prefWidthProperty().bind(voxCard.widthProperty().subtract(32));

        // 三张卡片并排（高度按内容走，不抢纵向空间，把余量留给下面的「我的服务器」）
        HBox row1 = new HBox(14, sakuraCard, terraCard, voxCard);
        HBox.setHgrow(sakuraCard, Priority.ALWAYS);
        HBox.setHgrow(terraCard, Priority.ALWAYS);
        HBox.setHgrow(voxCard, Priority.ALWAYS);
        row1.setAlignment(Pos.TOP_LEFT);
        VBox cards = new VBox(14, row1);
        cards.setMinHeight(Region.USE_PREF_SIZE);

        /* ---- 我的服务器（Server List Ping：Motd / 在线人数 / 延迟） ---- */
        Label srvTip = new Label("我的服务器");
        srvTip.getStyleClass().add("muted");
        srvNameField = new TextField();
        srvNameField.setPromptText("名称（可选）");
        srvNameField.getStyleClass().add("dark-box");
        srvAddrField = new TextField();
        srvAddrField.setPromptText("地址，如 mc.hypixel.net 或 ip:25565");
        srvAddrField.getStyleClass().add("dark-box");
        HBox.setHgrow(srvAddrField, Priority.ALWAYS);
        srvAddrField.setOnAction(e -> addServer());   // 回车即添加
        Button srvAddBtn = new Button("添加");
        srvAddBtn.getStyleClass().add("accent-btn");
        srvAddBtn.setOnAction(e -> addServer());
        Button srvRefreshBtn = new Button("刷新全部");
        srvRefreshBtn.getStyleClass().add("ghost-btn");
        srvRefreshBtn.setOnAction(e -> refreshServers());
        HBox addRow = new HBox(8, srvNameField, srvAddrField, srvAddBtn, srvRefreshBtn);
        addRow.setAlignment(Pos.CENTER_LEFT);
        srvCards = new VBox(8);
        ScrollPane srvScroll = new ScrollPane(srvCards);
        srvScroll.getStyleClass().add("srv-scroll");
        srvScroll.setMinHeight(52);
        srvScroll.setPrefViewportHeight(92);
        wrapScroll(srvScroll);
        VBox.setVgrow(srvScroll, Priority.ALWAYS);
        srvStatus = new Label("添加服务器后自动查询 Motd 与延迟；点服务器行可选用版本并直接启动进服（列表已保存，重启后仍会保留）");
        srvStatus.getStyleClass().addAll("muted", "small");
        VBox srvCard = new VBox(10, srvTip, addRow, srvScroll, srvStatus);
        srvCard.getStyleClass().add("card");
        VBox.setVgrow(srvCard, Priority.ALWAYS);
        renderServers();   // 配置里已有的服务器先渲染出来（ping 由「刷新全部」或添加时触发）

        VBox panel = new VBox(14, head, cards, srvCard);
        panel.getStyleClass().add("panel");
        VBox.setVgrow(panel, Priority.ALWAYS);
        return panel;
    }

    /* ==================== 我的服务器（Server List Ping） ==================== */

    /** 添加服务器：地址必填（名称缺省用地址），重复地址忽略；入列后立即 ping */
    private void addServer() {
        String addr = srvAddrField.getText() == null ? "" : srvAddrField.getText().trim();
        if (addr.isEmpty()) { showToast("请填写服务器地址", true); return; }
        String name = srvNameField.getText() == null || srvNameField.getText().isBlank() ? addr : srvNameField.getText().trim();
        synchronized (serverList) {
            for (ServerEntry s : serverList) {
                if (addr.equalsIgnoreCase(s.address)) { showToast("该服务器已在列表中", true); return; }
            }
            ServerEntry e = new ServerEntry();
            e.name = name;
            e.address = addr;
            serverList.add(e);
        }
        srvNameField.clear();
        srvAddrField.clear();
        saveConfig();
        renderServers();
        refreshServers();
    }

    /** 删除服务器条目并保存 */
    private void deleteServer(ServerEntry entry) {
        synchronized (serverList) { serverList.remove(entry); }
        saveConfig();
        renderServers();
    }

    /** 服务器行悬停底色（浅色/深色壁纸下都能分辨的一抹青色） */
    private static final String SRV_ROW_FLAT =
            "-fx-padding: 4 8; -fx-background-radius: 10; -fx-background-color: transparent;";
    private static final String SRV_ROW_HOVER =
            "-fx-padding: 4 8; -fx-background-radius: 10; -fx-background-color: rgba(45, 212, 191, 0.16);";

    /** 重建服务器行（ping 状态归零为「…」）；空列表显示占位文案 */
    private void renderServers() {
        if (srvCards == null) return;
        List<ServerEntry> items;
        synchronized (serverList) { items = new ArrayList<>(serverList); }
        srvCards.getChildren().clear();
        if (items.isEmpty()) {
            Label ph = new Label("还没有服务器：在上方输入地址添加（添加后自动保存，下次启动仍会列出），"
                    + "可查询 Motd、在线人数与延迟；点服务器行可选用哪个版本一键进服");
            ph.getStyleClass().addAll("muted", "small");
            srvCards.getChildren().add(ph);
            if (srvStatus != null) srvStatus.setText("添加服务器后自动查询 Motd 与延迟");
            return;
        }
        for (ServerEntry s : items) {
            Label nm = new Label(s.name);
            nm.getStyleClass().add("bold");
            Label addr = new Label(s.address);
            addr.getStyleClass().addAll("muted", "small");
            Label ver = new Label(s.versionId == null || s.versionId.isBlank()
                    ? "未绑定版本（点击选择）" : verDisplay(s.versionId));
            ver.getStyleClass().addAll("muted", "small");
            Label ping = new Label("…");
            ping.getStyleClass().add("small");
            ping.setPrefWidth(64);
            Label motd = new Label("等待查询…");
            motd.getStyleClass().addAll("muted", "small");
            motd.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(motd, Priority.ALWAYS);
            Button del = new Button("✕");
            del.getStyleClass().add("ghost-btn");
            del.addEventFilter(MouseEvent.MOUSE_CLICKED, javafx.event.Event::consume);   // 别触发行点击
            del.setOnAction(e -> deleteServer(s));
            HBox row = new HBox(10, nm, addr, ver, ping, motd, del);
            row.setAlignment(Pos.CENTER_LEFT);
            row.setCursor(Cursor.HAND);
            row.setStyle(SRV_ROW_FLAT);
            row.setOnMouseEntered(e -> row.setStyle(SRV_ROW_HOVER));
            row.setOnMouseExited(e -> row.setStyle(SRV_ROW_FLAT));
            row.setOnMouseClicked(e -> showServerDetail(s));   // 点行：进入服务器二级页选版本并一键进服
            row.getProperties().put("srvEntry", s);
            row.getProperties().put("srvPing", ping);
            row.getProperties().put("srvMotd", motd);
            srvCards.getChildren().add(row);
        }
    }

    /**
     * 点服务器行：选择用哪个已安装版本启动，并直接启动游戏进入该服务器。
     * 选定的版本会记在服务器条目上（versionId，随 config.json 持久化），下次默认沿用。
     */
    /**
     * 服务器二级页：选择用哪个已安装版本启动，并直接启动游戏进入该服务器。
     * 选定的版本记在服务器条目上（versionId，随 config.json 持久化），下次默认沿用。
     */
    private void showServerDetail(ServerEntry entry) {
        if (entry == null) return;
        if (!Platform.isFxApplicationThread()) {
            Platform.runLater(() -> showServerDetail(entry));
            return;
        }
        List<String> installed = mc.getInstalled();
        HBox head = frpSubHead("进入服务器", entry.name + "  ·  " + entry.address);

        Label vLbl = new Label("使用版本");
        vLbl.getStyleClass().add("bold");
        ComboBox<String> verBox = new ComboBox<>();
        verBox.getStyleClass().add("dark-box");
        verBox.setMaxWidth(460);
        verBox.getItems().setAll(installed);
        verBox.setCellFactory(lv -> verIdCell());
        verBox.setButtonCell(verIdCell());
        if (!installed.isEmpty()) {
            String def = entry.versionId != null && installed.contains(entry.versionId) ? entry.versionId
                    : (installedVerBox != null && installed.contains(installedVerBox.getValue())
                    ? installedVerBox.getValue() : installed.get(0));
            verBox.setValue(def);
        }
        hardenComboPopups(verBox);

        Label tip = new Label(installed.isEmpty()
                ? "还没有安装任何游戏版本：请先到「下载」页安装一个版本，再回来启动进服。"
                : "启动后会自动连进这台服务器，跳过主菜单；下次点这台服务器会记住这次选的版本"
                + "（不会改动该版本设置里保存的服务器地址）。");
        tip.getStyleClass().addAll("muted", "small");
        tip.setWrapText(true);

        Button run = new Button("启动游戏并进入");
        run.getStyleClass().add("accent-btn");
        run.setPrefWidth(170);
        run.setDisable(installed.isEmpty());
        run.setOnAction(e -> {
            String id = verBox.getValue();
            if (id == null || id.isBlank()) return;
            entry.versionId = id;
            saveConfig();
            renderServers();               // 总览页行内的版本标签同步刷新
            launchVersion(id, entry.address);
        });

        Label state = new Label("点击「刷新状态」查询在线人数与延迟");
        state.getStyleClass().addAll("muted", "small");
        Button refresh = new Button("刷新状态");
        refresh.getStyleClass().add("ghost-btn");
        refresh.setOnAction(e -> {
            state.setText("正在查询…");
            pool.submit(() -> {
                ServerPing.PingResult r = ServerPing.ping(entry.address, 4000);
                Platform.runLater(() -> state.setText(r.ok()
                        ? "在线 · " + r.latencyMs() + "ms"
                        + (r.players().isBlank() ? "" : " · " + r.players())
                        + (r.version().isBlank() ? "" : " · " + r.version())
                        + (r.motd().isBlank() ? "" : " · " + r.motd())
                        : "离线：" + r.error()));
            });
        });
        HBox actions = new HBox(10, run, refresh);
        actions.setAlignment(Pos.CENTER_LEFT);

        VBox card = new VBox(12, vLbl, verBox, tip, actions, state);
        card.getStyleClass().add("card");

        VBox page = new VBox(16, head, card);
        page.getStyleClass().add("panel");
        page.setPadding(new Insets(4, 0, 0, 0));
        srvDetailPage = page;
        showPage(page, "联机 / 进入服务器");
    }

    /** 后台逐个 ping 全部服务器并回填对应行（4s 超时，串行避免并发打爆慢服务器） */
    private void refreshServers() {
        List<ServerEntry> items;
        synchronized (serverList) { items = new ArrayList<>(serverList); }
        if (items.isEmpty()) return;
        srvStatus.setText("正在查询 " + items.size() + " 个服务器…");
        pool.submit(() -> {
            for (ServerEntry s : items) {
                ServerPing.PingResult r = ServerPing.ping(s.address, 4000);
                Platform.runLater(() -> updateServerRow(s, r));
            }
            Platform.runLater(() -> srvStatus.setText("已更新 " + items.size() + " 个服务器"));
        });
    }

    /** 按条目找到行并回填 ping / motd 结果（延迟三档配色：<100ms 绿 / <300ms 黄 / 其余红） */
    private void updateServerRow(ServerEntry entry, ServerPing.PingResult r) {
        if (srvCards == null) return;
        for (Node n : srvCards.getChildren()) {
            if (n.getProperties().get("srvEntry") != entry) continue;
            Label ping = (Label) n.getProperties().get("srvPing");
            Label motd = (Label) n.getProperties().get("srvMotd");
            if (r.ok()) {
                ping.setText(r.latencyMs() + "ms");
                ping.setStyle("-fx-text-fill: " + (r.latencyMs() < 100 ? "#4ade80" : r.latencyMs() < 300 ? "#facc15" : "#f87171") + ";");
                StringBuilder t = new StringBuilder(r.motd() == null || r.motd().isBlank() ? "（无 Motd）" : r.motd());
                if (!r.players().isBlank()) t.append("  [").append(r.players()).append("]");
                if (!r.version().isBlank()) t.append("  (").append(r.version()).append(")");
                motd.setText(t.toString());
            } else {
                ping.setText("离线");
                ping.setStyle("-fx-text-fill: #f87171;");
                motd.setText("无法连接：" + r.error());
            }
            return;
        }
    }

    /* ==================== 联机（SakuraFrp）页 ==================== */

        /** 联机子页统一页头：返回按钮 + 标题 + 副标题 */
    private HBox frpSubHead(String titleText, String subtitleText) {
        Label title = new Label(titleText);
        title.getStyleClass().add("h2");
        Label subtitle = new Label(subtitleText);
        subtitle.getStyleClass().addAll("muted", "small");
        Button back = new Button("← 返回联机");
        back.getStyleClass().add("ghost-btn");
        back.setOnAction(e -> showPage(frpHubPage, "联机"));
        HBox head = new HBox(12, back, title, subtitle);
        head.setAlignment(Pos.CENTER_LEFT);
        return head;
    }

    /** 联机子页统一说明卡片（标题固定「使用步骤」） */
    private VBox helpCard(String text) {
        Label helpTip = new Label("使用步骤");
        helpTip.getStyleClass().add("muted");
        Label help = new Label(text);
        help.getStyleClass().addAll("muted", "small");
        help.setWrapText(true);
        VBox helpCard = new VBox(10, helpTip, help);
        helpCard.getStyleClass().add("card");
        help.prefWidthProperty().bind(helpCard.widthProperty().subtract(32));
        return helpCard;
    }

    private VBox buildFrp() {
        HBox head = frpSubHead("樱花联机（SakuraFrp）",
                "使用 SakuraFrp frpc 客户端实现 Minecraft 局域网联机穿透");

        frpStatusLabel = new Label("状态：未运行");
        frpStatusLabel.getStyleClass().addAll("muted", "small");

        // 内置 frpc（jar 资源）：已释放则自动关联；缺失时在「启动穿透」时按需释放（不占非联机用户的磁盘）
        Path builtinFrpc = builtinFrpcPath();
        if (!frp.frpcReady() && Files.isRegularFile(builtinFrpc)) frp.setFrpcPath(builtinFrpc);

        /* ---- 访问密钥 ---- */
        Label keyTip = new Label("访问密钥（在 SakuraFrp 管理面板复制）");
        keyTip.getStyleClass().add("muted");
        frpAccessKeyPw = new PasswordField();
        frpAccessKeyPw.getStyleClass().add("dark-box");
        frpAccessKeyPw.setPromptText("粘贴您的访问密钥");
        frpAccessKeyPw.textProperty().addListener((o, a, b) -> saveConfig());
        HBox.setHgrow(frpAccessKeyPw, Priority.ALWAYS);
        VBox keyCard = new VBox(10, keyTip, frpAccessKeyPw);
        keyCard.getStyleClass().add("card");

        /* ---- 隧道 ID 列表 ---- */
        Label tunnelTip = new Label("隧道 ID（在管理面板创建隧道后复制 ID）");
        tunnelTip.getStyleClass().add("muted");

        frpTunnelInput = new TextField();
        frpTunnelInput.getStyleClass().add("dark-box");
        frpTunnelInput.setPromptText("输入隧道 ID，按 Enter 或点添加按钮");
        frpTunnelInput.setOnAction(e -> onFrpAddTunnel());

        Button fillMcBtn = new Button("常用 MC 端口 (25565)");
        fillMcBtn.getStyleClass().add("ghost-btn");
        fillMcBtn.setOnAction(e -> frpTunnelInput.setText("25565"));

        frpAddTunnelBtn = new Button("添加");
        frpAddTunnelBtn.getStyleClass().add("accent-btn");
        frpAddTunnelBtn.setOnAction(e -> onFrpAddTunnel());

        frpDelTunnelBtn = new Button("删除选中");
        frpDelTunnelBtn.getStyleClass().add("ghost-btn");
        frpDelTunnelBtn.setOnAction(e -> onFrpDelTunnel());

        HBox tunnelInputRow = new HBox(10, frpTunnelInput, fillMcBtn, frpAddTunnelBtn, frpDelTunnelBtn);
        tunnelInputRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(frpTunnelInput, Priority.ALWAYS);

        frpTunnelList = new ListView<>();
        frpTunnelList.setPlaceholder(new Label("还没有添加隧道 ID"));
        VBox.setVgrow(frpTunnelList, Priority.ALWAYS);

        VBox tunnelCard = new VBox(10, tunnelTip, tunnelInputRow, frpTunnelList);
        tunnelCard.getStyleClass().add("card");
        VBox.setVgrow(tunnelCard, Priority.ALWAYS);

        /* ---- 启动/停止按钮 ---- */
        frpToggleBtn = new Button("启动穿透");
        frpToggleBtn.getStyleClass().add("accent-btn");
        frpToggleBtn.setMaxWidth(Double.MAX_VALUE);
        frpToggleBtn.setPrefHeight(44);
        frpToggleBtn.setOnAction(e -> onFrpStartStop());

        /* ---- 日志区 ---- */
        Label logTip = new Label("运行日志");
        logTip.getStyleClass().add("muted");
        Button clearLogBtn = new Button("清空日志");
        clearLogBtn.getStyleClass().add("ghost-btn");
        clearLogBtn.setOnAction(e -> frpLogArea.clear());
        HBox logHead = new HBox(logTip);
        Region logSpacer = new Region();
        HBox.setHgrow(logSpacer, Priority.ALWAYS);
        logHead.getChildren().add(logSpacer);
        logHead.getChildren().add(clearLogBtn);

        frpLogArea = new TextArea();
        frpLogArea.getStyleClass().add("log-area");
        frpLogArea.setEditable(false);
        frpLogArea.setWrapText(true);
        frpLogArea.setPrefRowCount(8);
        VBox.setVgrow(frpLogArea, Priority.ALWAYS);

        VBox logCard = new VBox(8, logHead, frpLogArea);
        logCard.getStyleClass().add("card");
        VBox.setVgrow(logCard, Priority.ALWAYS);

        VBox panel = new VBox(14, head, keyCard, tunnelCard, frpToggleBtn, logCard);
        panel.getStyleClass().add("panel");
        VBox.setVgrow(panel, Priority.ALWAYS);
        return panel;
    }

    /** 内置 frpc 路径：exe 同级 YHCL\tools\frpc\frpc.exe（随安装包预装，按需释放，免手动下载） */
    private static Path builtinFrpcPath() {
        return Launcher.appDir().resolve("tools").resolve("frpc").resolve("frpc.exe");
    }

    /** 从安装包资源（yhcl.jar 内 frpc.exe）释放内置 frpc：杀软删除后可自愈 */
    private static boolean releaseBuiltinFrpc() {
        Path dest = builtinFrpcPath();
        try {
            try (var in = App.class.getResourceAsStream("/frpc.exe")) {
                if (in == null) return false;
                Files.createDirectories(dest.getParent());
                Files.write(dest, in.readAllBytes());
            }
            return Files.isRegularFile(dest);
        } catch (Exception ex) {
            System.out.println("释放内置 frpc 失败：" + ex.getMessage());
            return false;
        }
    }

    /** 工具自动下载失败：打开官方下载页，并告知手动放置的位置 */
    private void showToolDownloadFailed(String tool, String page, String hint) {
        try {
            Desktop.getDesktop().browse(URI.create(page));
        } catch (Exception ex) {
            System.out.println("打开下载页失败：" + ex.getMessage());
        }
        alert(tool + "自动下载失败", "可能是网络受限或下载源暂时不可用。\n\n" + hint
                + "\n\n已为你打开官方下载页，也可稍后重试。");
    }

    /** 杀毒软件拦截 frpc 时的修复弹窗：提权加排除项 + 重新释放 frpc */
    private void showFrpcFixDialog(String reason) {
        Stage st = new Stage();
        st.initModality(Modality.APPLICATION_MODAL);
        st.initOwner(rootPane.getScene().getWindow());
        st.setTitle("樱花联机修复");
        st.setResizable(false);

        Label tip = new Label(reason + "\n\nWindows Defender 等杀毒软件常把樱花 frpc（内网穿透工具）"
                + "误判为风险程序，拦截运行或直接删除文件。\n\n一键修复会请求管理员授权：把 YHCL\\tools\\frpc "
                + "加入杀毒软件排除项，并重新释放内置的 frpc 文件。请在弹出的 UAC 窗口点「是」。");
        tip.getStyleClass().add("muted");
        tip.setWrapText(true);

        Label err = new Label("");
        err.getStyleClass().addAll("accent-text", "small");
        err.setWrapText(true);

        Button fixBtn = new Button("一键修复（需管理员授权）");
        fixBtn.getStyleClass().add("accent-btn");
        Button cancelBtn = new Button("取消");
        cancelBtn.getStyleClass().add("ghost-btn");
        cancelBtn.setOnAction(e -> st.close());

        VBox box = new VBox(12, tip, err, new HBox(10, fixBtn, cancelBtn));
        box.setPadding(new Insets(24));
        box.setPrefWidth(440);
        ((HBox) box.getChildren().getLast()).setAlignment(Pos.CENTER_RIGHT);

        fixBtn.setOnAction(e -> {
            fixBtn.setDisable(true);
            err.setText("正在请求管理员授权…");
            pool.submit(() -> {
                String res;
                try {
                    res = runFrpcFix();
                } catch (Exception ex) {
                    res = "修复失败：" + ex.getMessage();
                }
                final String fRes = res;
                Platform.runLater(() -> {
                    if (fRes.startsWith("OK")) {
                        st.close();
                        showToast("修复完成，樱花联机已可正常使用", false);
                        frpLog("一键修复完成：杀毒软件排除项已添加，frpc 已就绪（" + fRes.substring(2).trim() + "）");
                        refreshFrpUi();
                    } else {
                        fixBtn.setDisable(false);
                        err.setText(fRes + "\n若反复失败，请手动在 Windows 安全中心「病毒和威胁防护 → "
                                + "排除项」里添加 YHCL\\tools\\frpc 目录后再试。");
                    }
                });
            });
        });

        Scene scene = new Scene(box);
        var css = getClass().getResource(DARKSLATE_CSS);
        if (css != null) scene.getStylesheets().add(css.toExternalForm());
        st.setScene(scene);
        st.show();
    }

    /** 一键修复：提权把 frpc 目录加入 Defender 排除项，重新释放内置 frpc 并验证可运行。返回 OK 开头=成功 */
    private String runFrpcFix() throws Exception {
        Path frpc = builtinFrpcPath();
        String dirQ = frpc.getParent().toString().replace("'", "''");
        Path script = Files.createTempFile("yhcl-frpcfix", ".ps1");
        Path result = Files.createTempFile("yhcl-frpcfix", ".txt");
        Files.deleteIfExists(result);
        try {
            String resQ = result.toString().replace("'", "''");
            String ps = "$ErrorActionPreference='Continue'\r\n"
                    + "try {\r\n"
                    + "  Add-MpPreference -ExclusionPath '" + dirQ + "'\r\n"
                    + "  $ok = (Get-MpPreference).ExclusionPath -contains '" + dirQ + "'\r\n"
                    + "  if ($ok) { Set-Content -LiteralPath '" + resQ + "' -Value 'YHCL-FIX-OK' -Encoding Ascii }\r\n"
                    + "  else { Set-Content -LiteralPath '" + resQ + "' -Value 'YHCL-FIX-FAIL' -Encoding Ascii }\r\n"
                    + "} catch {\r\n"
                    + "  Set-Content -LiteralPath '" + resQ + "' -Value ('YHCL-FIX-ERR ' + $_.Exception.Message) -Encoding Ascii\r\n"
                    + "}\r\n";
            // UTF-8 带 BOM：PowerShell 5 对无 BOM 文件按 ANSI 读，中文路径会乱码
            Files.write(script, ("\\uFEFF" + ps).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String scriptQ = script.toString().replace("'", "''");
            Process p = new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive",
                    "-ExecutionPolicy", "Bypass", "-Command",
                    "Start-Process powershell -Verb RunAs -Wait -ArgumentList "
                            + "'-NoProfile','-ExecutionPolicy','Bypass','-File','" + scriptQ + "'")
                    .redirectErrorStream(true).start();
            try (var br = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()))) {
                while (br.readLine() != null) { /* 抽干输出防止阻塞 */ }
            }
            p.waitFor();
            String res = Files.isRegularFile(result) ? Files.readString(result).trim() : "";
            if (!res.startsWith("YHCL-FIX-OK")) {
                return "修复未完成" + (res.isEmpty() ? "（管理员授权被取消或杀毒软件不可配置）" : "：" + res);
            }
            if (!Files.isRegularFile(frpc) && !releaseBuiltinFrpc()) {
                return "排除项已添加，但 frpc 文件释放失败";
            }
            try {
                ProcessBuilder pb = new ProcessBuilder(frpc.toString(), "--version");
                pb.directory(frpc.getParent().toFile());
                pb.redirectErrorStream(true);
                Process v = pb.start();
                String out = new String(v.getInputStream().readAllBytes()).trim();
                if (!v.waitFor(15, java.util.concurrent.TimeUnit.SECONDS)) {
                    v.destroyForcibly();
                    return "frpc 验证超时";
                }
                if (v.exitValue() != 0) return "frpc 仍无法运行（退出码 " + v.exitValue() + "）";
                frp.setFrpcPath(frpc);
                return "OK " + (out.isBlank() ? "frpc 就绪" : out);
            } catch (Exception ex) {
                return "frpc 仍无法运行：" + ex.getMessage();
            }
        } finally {
            Files.deleteIfExists(script);
            Files.deleteIfExists(result);
        }
    }

    /* ==================== 联机（陶瓦 Terracotta）页 ==================== */

        private VBox buildTerra() {
        HBox head = frpSubHead("陶瓦联机（Terracotta）", "开源 P2P 联机工具，房间码机制，与 HMCL / PCL-CE / FMCL 等启动器互通");

        /* ---- 启动控制 ---- */
        Label ctrlTip = new Label("陶瓦工具（进入本页自动下载约 8MB，存于 tools\\terracotta）");
        ctrlTip.getStyleClass().add("muted");
        terraStatusLb = new Label("未启动");
        terraStatusLb.getStyleClass().addAll("muted", "small");
        terraStatusLb.setWrapText(true);
        terraToggleBtn = new Button("启动陶瓦联机");
        terraToggleBtn.getStyleClass().add("accent-btn");
        terraToggleBtn.setOnAction(e -> onTerraToggle());
        terraOpenBtn = new Button("打开控制页");
        terraOpenBtn.getStyleClass().add("ghost-btn");
        terraOpenBtn.setDisable(true);
        terraOpenBtn.setOnAction(e -> openTerraUrl());
        terraDlDetailBtn = new Button("下载详情");
        terraDlDetailBtn.getStyleClass().add("ghost-btn");
        terraDlDetailBtn.setVisible(false);
        terraDlDetailBtn.setManaged(false);
        terraDlDetailBtn.setOnAction(e -> {
            showPage(downloadPage, "下载详情");
            refreshDownload();
        });
        HBox ctrlRow = new HBox(10, terraToggleBtn, terraOpenBtn, terraDlDetailBtn);
        ctrlRow.setAlignment(Pos.CENTER_LEFT);
        VBox ctrlCard = new VBox(10, ctrlTip, terraStatusLb, ctrlRow);
        ctrlCard.getStyleClass().add("card");
        terraStatusLb.prefWidthProperty().bind(ctrlCard.widthProperty().subtract(32));

        /* ---- 使用说明 ---- */
                VBox helpCard = helpCard("1. 主机进入单人世界 →「对局域网开放」；\n"
                + "2. 点「启动陶瓦联机」，在打开的控制页里创建房间，把邀请码发给好友；\n"
                + "3. 好友在自己的启动器里打开陶瓦联机（YHCL / HMCL / PCL-CE / FMCL 均可），输入邀请码加入房间；\n"
                + "4. 按控制页的指引进入游戏直连即可。\n"
                + "注意：联机期间请保持陶瓦运行，关闭启动器时会自动停止。");

        /* ---- 版权声明（AGPL 例外要求标识） ---- */
        Label cr = new Label("陶瓦联机 Terracotta © Burning_TNT · AGPL-3.0 开源（基于 EasyTier）｜源码：github.com/BurningTNT/Terracotta");
        cr.getStyleClass().addAll("muted-2", "small");
        cr.setWrapText(true);
        VBox crCard = new VBox(8, cr);
        crCard.getStyleClass().add("card");
        cr.prefWidthProperty().bind(crCard.widthProperty().subtract(32));

        VBox panel = new VBox(14, head, ctrlCard, helpCard, crCard);
        panel.getStyleClass().add("panel");
        VBox.setVgrow(panel, Priority.ALWAYS);
        return panel;
    }

    /** 陶瓦工具路径：YHCL\tools\terracotta\terracotta.exe（首次进入本页时自动下载，不随安装包分发） */
    private static Path builtinTerraPath() {
        return Launcher.appDir().resolve("tools").resolve("terracotta").resolve("terracotta.exe");
    }

    /** 进入陶瓦页时确保工具就绪：缺失则立即开始下载（带下载详情页） */
    private void ensureTerraTool() {
        Path exe = builtinTerraPath();
        if (Files.isRegularFile(exe)) {
            if (!terraDownloading && (terraProc == null || !terraProc.isAlive())) {
                terraStatusLb.setText("陶瓦工具已就绪");
            }
            return;
        }
        if (terraDownloading) return;
        if (mc.monitor.running()) {
            terraStatusLb.setText("其他下载任务进行中，稍后再进入本页会自动下载陶瓦工具");
            return;
        }
        startTerraDownload(false);
    }

    /** 下载陶瓦工具，进度显示在「下载详情」页；launchAfter=true 时完成后自动启动 */
    private void startTerraDownload(boolean launchAfter) {
        if (terraDownloading) {
            terraPendingLaunch |= launchAfter;
            return;
        }
        Path dir = builtinTerraPath().getParent();
        Path archive = dir.resolve("terracotta-download.tar.gz");
        terraDownloading = true;
        terraPendingLaunch = launchAfter;
        terraToggleBtn.setDisable(true);
        terraStatusLb.setText("正在下载陶瓦联机工具（约 8MB）…");
        terraDlDetailBtn.setVisible(true);
        terraDlDetailBtn.setManaged(true);

        onDownloadStart("准备陶瓦联机工具");
        final int item = mc.monitor.addBatch(List.of("terracotta.exe（约 8MB）"));
        mc.monitor.markDownloading(item);
        mc.monitor.setPhase(MinecraftService.Phase.DOWNLOAD, "正在从 Gitee 镜像下载陶瓦联机工具…");
        mc.monitor.registerDownloaded(archive);

        pool.submit(() -> {
            String err = null;
            try {
                ToolDownloader.downloadTerra(dir, new ToolDownloader.Progress() {
                    @Override public void begin(long total) {
                        if (total > 0) mc.monitor.noteItemSize(archive, total);
                    }
                    @Override public void advance(long bytes) throws IOException {
                        mc.monitor.gate();
                        mc.monitor.setItemBytes(archive, bytes);
                    }
                });
                mc.monitor.setPhase(MinecraftService.Phase.INSTALL, "正在解压陶瓦联机工具…");
            } catch (Exception ex) {
                err = ex.getMessage() == null ? ex.toString() : ex.getMessage();
            }
            final String fErr = err;
            Platform.runLater(() -> {
                terraDownloading = false;
                terraToggleBtn.setDisable(false);
                terraDlDetailBtn.setVisible(false);
                terraDlDetailBtn.setManaged(false);
                Path exe = builtinTerraPath();
                if (fErr == null) {
                    // 字节进度已按安装包计过（解压后 exe 更大），传 null 避免重复计入
                    mc.monitor.markDone(item, null);
                    mc.monitor.finishOk();
                    onDownloadEnd();
                    terraStatusLb.setText("陶瓦工具已就绪");
                    if (terraPendingLaunch) {
                        terraPendingLaunch = false;
                        launchTerra(exe);
                    }
                } else {
                    boolean cancelled = mc.monitor.cancelRequested();
                    mc.monitor.markFailed(item, cancelled ? "已取消" : fErr);
                    mc.monitor.finishFail(cancelled ? "已取消" : fErr);
                    onDownloadEnd();
                    terraStatusLb.setText(cancelled
                            ? "下载已取消，重新进入本页可重试"
                            : "陶瓦工具下载失败：" + fErr);
                    if (!cancelled) {
                        showToolDownloadFailed("陶瓦工具", ToolDownloader.TERRA_DOWNLOAD_PAGE,
                                "手动下载后解压，把其中的 exe 改名为 terracotta.exe、DLL 保留为 VCRUNTIME140.DLL，一起放到：\n"
                                        + exe.getParent());
                    }
                }
            });
        });
    }

    /** 启动/停止陶瓦工具 */
    private void onTerraToggle() {
        if (terraProc != null && terraProc.isAlive()) {
            stopTerracotta();
            // 停止后必须复位按钮状态，否则再点会误入启动分支重新拉起工具
            terraToggleBtn.setText("启动陶瓦联机");
            terraOpenBtn.setDisable(true);
            terraStatusLb.setText("陶瓦已停止");
            return;
        }
        Path exe = builtinTerraPath();
        if (!Files.isRegularFile(exe)) {
            // 工具还没下好：确保下载，完成后自动启动
            startTerraDownload(true);
            return;
        }
        launchTerra(exe);
    }

    /** 实际拉起陶瓦进程（工具已就绪） */
    private void launchTerra(Path exe) {
        terraToggleBtn.setDisable(true);
        terraStatusLb.setText("正在启动…");
        pool.submit(() -> {
            try {
                ProcessBuilder pb = new ProcessBuilder(exe.toString());
                pb.directory(exe.getParent().toFile());
                pb.redirectErrorStream(true);
                Process p = pb.start();
                terraProc = p;
                // 读取输出，抓取本地控制页地址（Rocket has launched from http://...）
                Thread t = new Thread(() -> {
                    try (var r = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()))) {
                        String line;
                        while ((line = r.readLine()) != null) {
                            int i = line.indexOf("http://127.0.0.1:");
                            if (i >= 0) {
                                String url = line.substring(i).trim();
                                terraUrl = url;
                                Platform.runLater(() -> {
                                    terraStatusLb.setText("陶瓦已启动，控制页：" + url
                                            + "\n请在控制页创建/加入房间（本工具会自动打开浏览器）。");
                                    terraOpenBtn.setDisable(false);
                                });
                            }
                        }
                    } catch (Exception ignore) { }
                    Platform.runLater(() -> {
                        if (terraProc == p && !p.isAlive()) {
                            terraToggleBtn.setText("启动陶瓦联机");
                            terraToggleBtn.setDisable(false);
                            terraOpenBtn.setDisable(true);
                            terraStatusLb.setText("陶瓦已退出");
                        }
                    });
                }, "terra-out");
                t.setDaemon(true);
                t.start();
                Platform.runLater(() -> {
                    terraToggleBtn.setText("停止陶瓦");
                    terraToggleBtn.setDisable(false);
                    terraStatusLb.setText("陶瓦正在启动…");
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    terraToggleBtn.setDisable(false);
                    terraStatusLb.setText("启动失败：" + ex.getMessage());
                });
            }
        });
    }

    /** 停止陶瓦工具 */
    private void stopTerracotta() {
        Process p = terraProc;
        terraProc = null;
        terraUrl = null;
        if (p != null && p.isAlive()) p.destroyForcibly();
    }

    /** 用系统浏览器打开陶瓦控制页 */
    private void openTerraUrl() {
        String url = terraUrl;
        if (url == null || url.isBlank()) return;
        try {
            java.awt.Desktop.getDesktop().browse(java.net.URI.create(url));
        } catch (Exception ex) {
            showToast("打开浏览器失败：" + ex.getMessage(), true);
        }
    }

    /* ==================== 联机（VoxLink Mod）页 ==================== */

        private VBox buildVox() {
        HBox head = frpSubHead("VoxLink 联机", "游戏内房间码联机 Mod：6 位房间码，免公网 IP，直连失败自动走 TURN 中继");

        /* ---- 一键安装 ---- */
        Label insTip = new Label("一键安装 VoxLink Mod（自动匹配该版本的 MC 版本与加载器）");
        insTip.getStyleClass().add("muted");
        voxVer = new ComboBox<>();
        voxVer.setPromptText("选择一个已安装版本");
        voxVer.getStyleClass().add("dark-box");
        voxVer.setEditable(false);
        voxVer.setCellFactory(lv -> verIdCell());
        voxVer.setButtonCell(verIdCell());
        voxVer.valueProperty().addListener((o, a, b) -> refreshVoxStatus());
        voxInstallBtn = new Button("一键安装 VoxLink");
        voxInstallBtn.getStyleClass().add("accent-btn");
        voxInstallBtn.setOnAction(e -> onVoxInstall());
        Button voxDirBtn = new Button("打开 mods 目录");
        voxDirBtn.getStyleClass().add("ghost-btn");
        voxDirBtn.setOnAction(e -> {
            try {
                String id = voxVer.getValue();
                if (id == null || id.isBlank()) { showToast("请先选择版本", true); return; }
                Path dir = modsDirFor(id);
                Files.createDirectories(dir);
                Desktop.getDesktop().open(dir.toFile());
            } catch (Exception ex) { showToast("打开 mods 目录失败", true); }
        });
        HBox insRow = new HBox(10, voxInstallBtn, voxDirBtn);
        insRow.setAlignment(Pos.CENTER_LEFT);
        voxStatusLb = new Label("未检测");
        voxStatusLb.getStyleClass().addAll("muted", "small");
        voxStatusLb.setWrapText(true);
        VBox insCard = new VBox(10, insTip, voxVer, insRow, voxStatusLb);
        insCard.getStyleClass().add("card");
        voxStatusLb.prefWidthProperty().bind(insCard.widthProperty().subtract(32));

        /* ---- 使用说明 ---- */
                VBox helpCard = helpCard("1. 给要联机的版本一键安装 VoxLink（好友也需要安装，VoxLink 是游戏内 Mod）；\n"
                + "2. 启动游戏，进入单人世界，用 VoxLink 的界面创建房间，得到 6 位房间码；\n"
                + "3. 把房间码发给好友，好友在游戏中输入房间码加入；\n"
                + "4. 先尝试 P2P 直连，20 秒未连上可由房主选择 TURN 中继；\n"
                + "5. 连接成功后按游戏内提示进入世界即可。\n"
                + "提示：1.0.4 起 VoxLink 还可选启用陶瓦 P2P（在 Mod 设置里开启）。");

        VBox panel = new VBox(14, head, insCard, helpCard);
        panel.getStyleClass().add("panel");
        VBox.setVgrow(panel, Priority.ALWAYS);
        return panel;
    }

    /** 刷新 VoxLink 安装状态 */
    private void refreshVoxStatus() {
        if (voxStatusLb == null || voxVer == null) return;
        String id = voxVer.getValue();
        if (id == null || id.isBlank()) {
            voxStatusLb.setText("请先选择要联机的游戏版本");
            return;
        }
        try {
            Path dir = modsDirFor(id);
            if (Files.isDirectory(dir)) {
                try (var s = Files.list(dir)) {
                    var hit = s.filter(f -> f.getFileName().toString().toLowerCase().contains("voxlink"))
                            .map(f -> f.getFileName().toString()).findFirst();
                    if (hit.isPresent()) {
                        voxStatusLb.setText("已安装：" + hit.get() + "（如需更新可再点一次安装）");
                        voxInstallBtn.setText("重新安装 VoxLink");
                        return;
                    }
                }
            }
        } catch (Exception ignore) { }
        voxStatusLb.setText("未安装 VoxLink，点「一键安装 VoxLink」下载到该版本的 mods 目录");
        voxInstallBtn.setText("一键安装 VoxLink");
    }

    /** 一键安装 VoxLink Mod：复用 Modrinth 解析/下载通道 */
    private void onVoxInstall() {
        String targetVer = voxVer == null ? null : voxVer.getValue();
        if (targetVer == null || targetVer.isBlank()) {
            showToast("请先选择要联机的游戏版本", true);
            return;
        }
        if (mc.monitor.running()) { showToast("已有下载任务正在进行，请稍后再试", true); return; }
        String mcVer = mc.getMcVersion(targetVer);
        String loader = loaderKey(targetVer);
        if (loader == null) {
            showToast("VoxLink 仅支持 Fabric / Forge / NeoForge 版本", true);
            return;
        }
        final Path modsDir = modsDirFor(targetVer);
        final String fMcVer = mcVer;

        onDownloadStart("下载 VoxLink Mod");
        final int idx = mc.monitor.addBatch(List.of("VoxLink.jar"));
        mc.monitor.markDownloading(idx);
        voxInstallBtn.setDisable(true);
        voxStatusLb.setText("正在解析 VoxLink 下载地址…");

        mc.resolveModDownloadUrl("voxlink", fMcVer, loader)
            .thenCompose(opt -> {
                if (opt.isEmpty()) return CompletableFuture.completedFuture(null);
                Platform.runLater(() -> {
                    mc.monitor.setPhase(MinecraftService.Phase.DOWNLOAD, "正在下载 VoxLink…");
                    voxStatusLb.setText("正在下载 VoxLink…");
                });
                return mc.downloadModByUrl(opt.get(), modsDir);
            })
            .whenComplete((path, ex) -> Platform.runLater(() -> {
                voxInstallBtn.setDisable(false);
                String msg = ex != null ? (ex.getCause() == null ? ex.getMessage() : ex.getCause().getMessage())
                        : (path == null ? "该版本/加载器暂无可用的 VoxLink" : null);
                if (msg != null) {
                    mc.monitor.markFailed(idx, msg);
                    mc.monitor.finishFail(msg);
                    onDownloadEnd();
                    voxStatusLb.setText("安装失败：" + msg);
                    showToast("安装失败：" + msg, true);
                } else {
                    mc.monitor.markDone(idx, path);
                    mc.monitor.finishOk();
                    onDownloadEnd();
                    showToast("VoxLink 已安装到 " + path, false);
                    refreshVoxStatus();
                    refreshLocalModsIfVisible();
                }
            }));
    }

    /** 添加一个隧道 ID 到列表 */
    private void onFrpAddTunnel() {
        String raw = frpTunnelInput.getText();
        if (raw == null) return;
        // 支持逗号/空格分隔多个 ID
        String[] ids = raw.split("[,\\s]+");
        boolean added = false;
        for (String id : ids) {
            String trimmed = id.trim();
            if (trimmed.isEmpty()) continue;
            // 简单验证：看起来像隧道ID（数字或短字符串）
            if (frpTunnelList.getItems().contains(trimmed)) continue;
            frpTunnelList.getItems().add(trimmed);
            added = true;
        }
        if (added) {
            frpTunnelInput.clear();
            saveConfig();
        }
    }

    /** 从列表删除选中的隧道 ID */
    private void onFrpDelTunnel() {
        String sel = frpTunnelList.getSelectionModel().getSelectedItem();
        if (sel != null) {
            frpTunnelList.getItems().remove(sel);
            saveConfig();
        }
    }

    /** 启动/停止 frpc */
    private void onFrpStartStop() {
        if (frp.isRunning() || frp.state() == FrpManager.State.LAUNCHING) {
            // 停止
            frp.stop();
            refreshFrpUi();
            showToast("已停止 frpc", false);
            return;
        }
        // 先验证输入，避免为了错误配置去下载 14MB 的 frpc
        String key = frpAccessKeyPw.getText() == null ? "" : frpAccessKeyPw.getText().trim();
        if (key.isEmpty()) {
            alert("缺少访问密钥", "请先在 SakuraFrp 管理面板复制您的访问密钥并粘贴到输入框。");
            return;
        }
        List<String> ids = new ArrayList<>(frpTunnelList.getItems());
        if (ids.isEmpty()) {
            alert("没有隧道", "请先在 SakuraFrp 管理面板创建至少一个隧道，把隧道 ID 添加到列表里。");
            return;
        }

        // frpc 随安装包预装：缺失时释放内置副本，仍不可用则走一键修复（多为杀软删除）
        Path builtinFrpc = builtinFrpcPath();
        if (!frp.frpcReady() && !Files.isRegularFile(builtinFrpc)) releaseBuiltinFrpc();
        if (!frp.frpcReady() && Files.isRegularFile(builtinFrpc)) frp.setFrpcPath(builtinFrpc);
        if (!frp.frpcReady()) {
            frpLog("未找到内置 frpc（YHCL\\tools\\frpc\\frpc.exe），可能已被杀毒软件删除");
            showFrpcFixDialog("未找到内置 frpc 文件（YHCL\\tools\\frpc\\frpc.exe），可能已被杀毒软件删除。");
            refreshFrpUi();
            return;
        }

        startFrp(key, ids);
    }

    /** 实际启动 frpc（输入已验证、frpc 已就绪） */
    private void startFrp(String key, List<String> ids) {
        frpToggleBtn.setDisable(true);
        refreshFrpUi();

        final String fKey = key;
        final List<String> fIds = ids;
        pool.submit(() -> {
            try {
                frp.start(fKey, fIds);
                Platform.runLater(() -> {
                    frpToggleBtn.setText("停止穿透");
                    refreshFrpUi();
                    showToast("隧道已启动", false);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    refreshFrpUi();
                    frpLog("启动失败：" + ex.getMessage());
                    String m = String.valueOf(ex.getMessage());
                    // 错误 225：杀毒软件拦截执行（文件被判定为风险程序）
                    if (m.contains("225") || m.toLowerCase(java.util.Locale.ROOT).contains("virus")) {
                        showFrpcFixDialog("frpc.exe 被杀毒软件拦截运行（Windows 错误 225）。");
                    } else {
                        showToast("启动失败：" + ex.getMessage(), true);
                    }
                });
            } finally {
                Platform.runLater(() -> {
                    frpToggleBtn.setDisable(false);
                });
            }
        });
    }

    /** 每 500ms 刷新 frp 状态显示 */
    private void refreshFrpUi() {
        if (frpStatusLabel == null) return;
        FrpManager.State s = frp.state();
        switch (s) {
            case RUNNING -> {
                frpStatusLabel.setText("状态：运行中");
                frpStatusLabel.setStyle("-fx-text-fill: #7ec2c0;");
                frpToggleBtn.setText("停止穿透");
            }
            case LAUNCHING -> {
                frpStatusLabel.setText("状态：启动中…");
                frpStatusLabel.setStyle("-fx-text-fill: #ffcf6a;");
            }
            case ERROR -> {
                frpStatusLabel.setText("状态：错误 - " + (frp.error().isBlank() ? "未知" : frp.error()));
                frpStatusLabel.setStyle("-fx-text-fill: #ff8a7a;");
                frpToggleBtn.setText("启动穿透");
            }
            default -> {
                frpStatusLabel.setText("状态：未运行");
                frpStatusLabel.setStyle("-fx-text-fill: #9eb4be;");
                frpToggleBtn.setText("启动穿透");
            }
        }
    }

    /** frp 日志回调：写入日志区 + 主日志 */
    private void frpLog(String line) {
        if (line == null || line.isBlank()) return;
        String prefix = "[Frp] ";
        // 先写主日志（加时间戳由它处理）
        log(line.startsWith(prefix) ? line : prefix + line);
        // 再写 frp 专用日志区（FX 线程）
        Platform.runLater(() -> {
            if (frpLogArea == null) return;
            String text = frpLogArea.getText();
            frpLogArea.appendText(line + "\n");
            // 限制日志行数，避免无限增长
            int lines = frpLogArea.getText().split("\n").length;
            if (lines > 500) {
                int idx = text.indexOf('\n', 0) + 1;
                frpLogArea.deleteText(0, idx);
            }
            // 自动滚动到底部
            frpLogArea.setScrollTop(Double.MAX_VALUE);
        });
    }

    /* ==================== 配置读写 ==================== */
    /** 单个版本的独立设置（空白/默认 = 跟随全局设置） */
    public static final class VerSetting {
        public String isolation = "global";    // global | on | off —— 版本隔离
        public String windowTitle = "";        // 游戏窗口标题（游戏窗口出现后 Win32 SetWindowText）
        public String customInfo = "";         // 自定义信息（保存为备注）
        public String javaPath = "";           // 空 = 自动选择
        public String memoryMode = "global";   // global | auto | custom
        public int memoryMB = 4096;
        public String memOptimize = "global";  // global | on | off
        public String loginMode = "both";      // both | online | offline
        public String serverIp = "";           // 启动后自动进入 host[:port]
        public String jvmArgs = "";
        public String envVars = "";
    }

    /** 已保存的账号（多账号快速切换，存于 config.json） */
    static final class AccountRec {
        public String name = "", uuid = "", token = "", refresh = "", type = "microsoft",
                authApi = "", clientToken = "";
        public long lastUsed = 0;

        @Override public String toString() {
            if (name == null || name.isBlank()) return "（空账号）";
            return ("yggdrasil".equals(type) ? "第三方 · " : "") + name;
        }
    }

    static final class Config {
        public String gameDir = "";
        public String lastVersion = "";           // 上次选择的游戏版本 id（启动时自动选中）
        public String updateMode = "notify";      // 更新提示方式：auto | notify | critical | off
        public String javaPath = "";
        public boolean autoJava = true;
        public boolean useMirror = true;
        public int memoryMB = 4096;
        public String globalMemMode = "auto";    // 设置页内存分配：auto | custom
        public Boolean globalIsolation;          // 全局版本隔离：null(缺字段/旧配置)=默认开启；显式 true/false 才覆盖
        public String jvmArgs = "";
        public String playerName = "Steve";
        public String accountName = "";
        public String accountUuid = "";
        public String accountToken = "";
        public String accountRefresh = "";
        public String accountType = "";       // microsoft | yggdrasil（旧配置空 = microsoft）
        public String authApi = "";           // 第三方登录 Yggdrasil API
        public String authClientToken = "";   // 第三方登录 clientToken
        public List<AccountRec> accounts = new ArrayList<>();   // 已保存账号（多账号快速切换）
        // frp 联机配置
        public String frpAccessKey = "";
        public List<String> frpTunnelIds = List.of();
        public String frpcPath = "";
        // 设置页：游戏窗口 / 启动行为 / 高级选项
        public String windowTitle = "";
        public String customInfo = "";
        public String titleMode = "default";     // 启动器标题栏：none | default | text | image
        public String titleText = "";            // 文本模式的标题文字（空 = 默认标题）
        public String titleImage = "";           // 图片模式的图片路径
        public String launcherVis = "keep";      // keep | hide | exit
        public String processPriority = "normal"; // low | normal | high
        public String windowSize = "default";    // default | 宽x高
        public int winW = 0;                     // 启动器窗口宽（0=未记录，用默认尺寸）
        public int winH = 0;                     // 启动器窗口高（边缘拉伸后记录，下次启动恢复）
        public boolean memOptimize = false;
        public boolean autoBackupSaves = false;  // 自动备份存档（每 30 分钟一次，默认关闭）
        public long lastSavesBackupMs = 0;       // 上次自动备份时间戳（毫秒）
        public String gameArgs = "";
        public String preLaunchCmd = "";
        public String gcMode = "g1";             // default | g1 | zgc | shenandoah
        public boolean disableLaunchWrapper = false; // 禁用 Java Launch Wrapper（旧版 Forge 排障）
        public boolean disableLwjglAgent = false;    // 禁用 LWJGL Unsafe Agent 注入
        public boolean highPerfGpu = false;
        public String offlineSkin = "random";    // random | steve | alex | official | custom
        public String customSkinFile = "";       // 自定义皮肤 PNG 路径（导入后位于 YHCL/skins/）
        public String customBgFile = "";         // 自定义背景图路径（位于 YHCL/bg/）
        public double customBgDim = 0.35;        // 背景暗色蒙版不透明度 0~0.8
        public String customBgFit = "smart";     // 背景图自适应方式（smart/center/fit/stretch/tile/四角）
        public String customDlDir = "";          // 自定义下载的保存目录（空 = Windows「下载」文件夹）
        public String musicFile = "";            // 背景音乐单曲路径（导入后位于 YHCL/music/）
        public String musicDir = "";             // 音乐文件夹（优先于单曲，扫描建播放列表）
        public double musicVolume = 0.5;         // 背景音乐音量 0~1
        public boolean musicLoop = true;         // 循环播放（列表>1 时为列表循环）
        public boolean musicAutoPlay = true;     // 启动时自动播放
        public boolean musicShuffle = false;     // 随机播放
        public boolean musicPauseOnLaunch = true;// 游戏启动后自动暂停、退出后自动播放
        public boolean musicPlayOnLaunch = false; // 游戏启动后自动播放、退出后自动暂停
        public int musicIndex = 0;               // 上次播放的曲目索引
        // 设置页：下载
        public String fileSourceMode = "";       // auto | official_first | mirror_first | official_only | mirror_only（空 = 由 useMirror 折算）
        public String metaSourceMode = "";       // 版本列表源，取值同上
        public int downloadThreads = 64;         // 最大下载线程数 1~256
        public double speedLimitKb = 0;          // 全局下载速度上限 KB/s，0 = 无限制
        public boolean verifySsl = true;         // 正版登录时校验 SSL 证书
        // 设置页：网络代理（保存到本地 config.json，密码为明文，仅本机使用）
        public boolean proxyEnabled = false;
        public String proxyType = "http";        // http | socks5
        public String proxyHost = "";
        public int proxyPort = 0;
        public String proxyUser = "";
        public String proxyPass = "";
        public List<FavEntry> favorites = List.of();  // 收藏（模组/整合包/材质包/光影）
        public List<ServerEntry> servers = List.of(); // 联机页「我的服务器」
        public Map<String, VerSetting> verSettings;
        public Map<String, String> verNotes;       // 版本备注：id → 备注文本
        public String uiLang = "zh";               // 界面语言：zh | en | ja（重启生效）
    }

    /** 联机页保存的服务器条目（持久化到 config.json 的 servers 字段） */
    public static final class ServerEntry {
        public String name = "";
        public String address = "";
        /** 绑定的游戏版本 id（点服务器行选定的启动版本，空 = 未绑定） */
        public String versionId = "";
    }

    /** 收藏条目：ModSearchResult 快照 + 所属下载模块（kind = mod | modpack | shader | resourcepack） */
    public static final class FavEntry {
        public String kind = "mod";
        public String projectId = "", cfProjectId = "", title = "", summary = "",
                iconUrl = "", site = "", author = "", dateModified = "";
        public long downloads = 0, follows = 0;
        public List<String> categories = List.of(), mcVersions = List.of(), loaders = List.of();

        MinecraftService.ModSearchResult toResult() {
            return new MinecraftService.ModSearchResult(projectId, title, summary, iconUrl, site,
                    author, downloads, follows, dateModified, categories, mcVersions, loaders, cfProjectId);
        }

        static FavEntry of(String kind, MinecraftService.ModSearchResult r) {
            FavEntry e = new FavEntry();
            e.kind = kind;
            e.projectId = r.projectId();
            e.cfProjectId = r.cfProjectId();
            e.title = r.title();
            e.summary = r.summary();
            e.iconUrl = r.iconUrl();
            e.site = r.site();
            e.author = r.author();
            e.downloads = r.downloads();
            e.follows = r.follows();
            e.dateModified = r.dateModified();
            e.categories = r.categories();
            e.mcVersions = r.mcVersions();
            e.loaders = r.loaders();
            return e;
        }
    }

    /** 收藏键：kind + 项目 id（Modrinth 优先，CF 条目用 cfProjectId） */
    private static String favKey(String kind, MinecraftService.ModSearchResult r) {
        String id = r.projectId() == null || r.projectId().isBlank() ? r.cfProjectId() : r.projectId();
        return kind + "|" + id;
    }

    private boolean isFav(String kind, MinecraftService.ModSearchResult r) {
        String key = favKey(kind, r);
        synchronized (favList) {
            return favList.stream().anyMatch(f -> favKey(f.kind, f.toResult()).equals(key));
        }
    }

    private void toggleFav(String kind, MinecraftService.ModSearchResult r) {
        String key = favKey(kind, r);
        synchronized (favList) {
            boolean[] removed = { false };
            favList.removeIf(f -> {
                if (favKey(f.kind, f.toResult()).equals(key)) { removed[0] = true; return true; }
                return false;
            });
            if (!removed[0]) favList.add(FavEntry.of(kind, r));
        }
        saveConfig();
    }

    /** 应用星形收藏键外观：已收藏=黄色实心星，未收藏=空心星 */
    private void applyFavStar(SVGPath star, String kind, MinecraftService.ModSearchResult item) {
        if (isFav(kind, item)) {
            star.setFill(Color.web("#FFC93C"));   // 黄色实心
            star.setStroke(Color.web("#FFC93C"));
        } else {
            star.setFill(Color.TRANSPARENT);      // 空心
            star.setStroke(Color.web("#8fa3b0"));
        }
    }

    /* ==================== 收藏页（下载模块子页） ==================== */

    /** 收藏页：列出全部已收藏的模组/整合包/材质包/光影，点卡片进详情，点星形取消收藏 */
    private VBox buildFavPage() {
        Label title = new Label("我的收藏");
        title.getStyleClass().add("h2");
        Label tip = new Label("在 Mod / 整合包 / 材质包 / 光影卡片右上角点星形按钮收藏，再点一次取消");
        tip.getStyleClass().addAll("muted", "small");
        favStatus = new Label("");
        favStatus.getStyleClass().addAll("muted", "small");
        favCards = new VBox(10);

        VBox content = new VBox(10, title, tip, favStatus, favCards);
        content.setPadding(new Insets(2, 2, 12, 2));
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        makeScrollbarAutoHide(scroll);
        trackGlassScroll(scroll);

        VBox panel = new VBox(scroll);
        panel.getStyleClass().add("panel");
        VBox.setVgrow(scroll, Priority.ALWAYS);
        VBox.setVgrow(panel, Priority.ALWAYS);
        return panel;
    }

    /** 重建收藏列表卡片（进入收藏页或收藏变化后调用） */
    private void refreshFavPage() {
        if (favCards == null) return;
        List<FavEntry> items;
        synchronized (favList) { items = new ArrayList<>(favList); }
        favCards.getChildren().clear();
        if (items.isEmpty()) {
            favStatus.setText("");
            Label ph = new Label("暂无收藏：点下载卡片右上角的星形按钮即可收藏");
            ph.getStyleClass().addAll("muted", "small");
            favCards.getChildren().add(ph);
            return;
        }
        favStatus.setText("共 " + items.size() + " 个收藏");
        for (FavEntry f : items) {
            MinecraftService.ModSearchResult r = f.toResult();
            favCards.getChildren().add(modCard(f.kind, r, () -> onFavOpenDetail(f.kind, r)));
        }
        scheduleGlassApply();   // 新卡片套液态玻璃
    }

    /** 从收藏页打开详情：先切到对应下载子模块，再进二级详情页 */
    private void onFavOpenDetail(String kind, MinecraftService.ModSearchResult r) {
        if ("mod".equals(kind)) {
            switchDownloadHubTab("mods");
            Platform.runLater(() -> onModOpenDetail(r, true));
        } else {
            switchDownloadHubPack(kind);
            Platform.runLater(() -> onPackOpenDetail(packFor(kind), r));
        }
    }

    /** 搜索结果重排：按标题与任一搜索词（原文/译文）的接近度降序，近的在前 */
    private static List<MinecraftService.ModSearchResult> sortByTitleMatch(List<String> queries,
            List<MinecraftService.ModSearchResult> list) {
        if (queries == null || list == null || list.size() < 2) return list;
        List<String> qs = new ArrayList<>();
        for (String s : queries) {
            if (s == null || s.isBlank()) continue;
            qs.add(s.trim().toLowerCase(Locale.ROOT));
        }
        if (qs.isEmpty()) return list;
        List<MinecraftService.ModSearchResult> out = new ArrayList<>(list);
        out.sort((a, b) -> Double.compare(bestTitlesCloseness(qs, b.title()), bestTitlesCloseness(qs, a.title())));
        return out;
    }

    /** 标题与多个搜索词中最接近的那个的得分 */
    private static double bestTitlesCloseness(List<String> qs, String title) {
        double best = Double.NEGATIVE_INFINITY;
        for (String q : qs) best = Math.max(best, titleCloseness(q, title));
        return best;
    }

    /** 标题与搜索词的接近度得分（越大越近）：完全匹配 > 前缀 > 包含 > 公共前缀/编辑距离 */
    private static double titleCloseness(String qLower, String title) {
        String t = title == null ? "" : title.trim().toLowerCase(Locale.ROOT);
        if (t.isEmpty()) return -1;
        if (t.equals(qLower)) return 1000;
        if (t.startsWith(qLower)) return 800 - Math.min(300, t.length() - qLower.length());
        if (t.contains(qLower)) return 600 - Math.min(300, t.indexOf(qLower));
        // 否则按公共前缀长度 + 编辑距离倒数粗略评分
        int p = 0, n = Math.min(qLower.length(), t.length());
        while (p < n && qLower.charAt(p) == t.charAt(p)) p++;
        double dist = editDistance(qLower, t);
        return p * 2.0 + 200.0 / (1.0 + dist);
    }

    /** 简单编辑距离（Levenshtein），两词较短，直接 DP */
    private static int editDistance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev; prev = cur; cur = tmp;
        }
        return prev[b.length()];
    }

    private void loadConfig() {
        // 加载完成前禁止保存（见 loading 字段注释）：否则启动阶段控件初始化会把默认值写进 config
        loading = true;
        try {
            if (!Files.exists(CONFIG)) {
                // 未保存过配置：采用按本机内存推算的默认值
                mc.memoryMB = defaultMemory();
                return;
            }
            Config c = mapper.readValue(CONFIG.toFile(), Config.class);
            {

                // 恢复上次窗口大小（边缘拉伸后保存的；旧配置 0 = 用默认）；超出屏幕可视区时收缩，避免压住任务栏
                if (mainStage != null && c.winW >= 980 && c.winH >= 660) {
                    javafx.geometry.Rectangle2D vb = javafx.stage.Screen.getPrimary().getVisualBounds();
                    mainStage.setWidth(Math.min(c.winW, vb.getWidth()));
                    mainStage.setHeight(Math.min(c.winH, vb.getHeight()));
                }
                if (c.gameDir != null && !c.gameDir.isBlank()) mc.gameDir = Path.of(c.gameDir);
                lastVersionId = c.lastVersion == null ? "" : c.lastVersion;
                updateMode = c.updateMode == null ? "notify" : c.updateMode;
                mc.javaPath = c.javaPath == null ? "" : c.javaPath;
                mc.autoJava = c.autoJava;
                // 下载设置（旧配置没有源选择字段时按 useMirror 折算）
                                mc.fileSourceMode = normSrcMode(c.fileSourceMode, c.useMirror);
                mc.metaSourceMode = normSrcMode(c.metaSourceMode, c.useMirror);
                // 旧配置存过 official_first 的（含用旧默认值保存的）统一迁到镜像优先：
                // 官方源在国内是慢速涓流/黑洞，是“下载原版也慢”的直接原因
                if ("official_first".equals(mc.fileSourceMode)) mc.fileSourceMode = "mirror_first";
                if ("official_first".equals(mc.metaSourceMode)) mc.metaSourceMode = "mirror_first";
                mc.setDownloadThreads(c.downloadThreads);
                mc.setSpeedLimitKb(c.speedLimitKb);
                MicrosoftAuth.verifySsl = c.verifySsl;
                mc.memoryMB = c.memoryMB <= 0 ? defaultMemory() : c.memoryMB;
                // 夹到当前可调区间（内存可能变化，或旧配置超范围）
                mc.memoryMB = Math.max(minMemMB, Math.min(mc.memoryMB, maxMemMB));
                globalMemMode = "custom".equals(c.globalMemMode) ? "custom" : "auto";
                // 缺字段/旧配置（null）默认开启全局版本隔离，不用用户自己开；显式 false 才关闭
                globalIsolation = c.globalIsolation == null || c.globalIsolation;
                if (c.jvmArgs != null && !c.jvmArgs.isBlank()) mc.jvmArgs = c.jvmArgs;

                accountName = c.accountName == null ? "" : c.accountName;
                accounts.clear();
                if (c.accounts != null) {
                    for (AccountRec a : c.accounts) {
                        if (a != null && a.name != null && !a.name.isBlank()) accounts.add(a);
                    }
                }
                accountUuid = c.accountUuid == null ? "" : c.accountUuid;
                accountToken = c.accountToken == null ? "" : c.accountToken;
                accountRefresh = c.accountRefresh == null ? "" : c.accountRefresh;
                accountType = c.accountType == null ? "" : c.accountType;
                // 旧配置无 accountType：有 token 的账户都是 Microsoft
                if (accountType.isBlank() && !accountToken.isBlank()) accountType = "microsoft";
                authApi = c.authApi == null ? "" : c.authApi;
                authClientToken = c.authClientToken == null ? "" : c.authClientToken;
                // 跨目录共享登录态：本机任意位置的启动器登录一次即可共用；本目录旧配置的账号也会写进共享文件
                loadSharedAccount();
                if (!accountToken.isBlank()) saveSharedAccount();

                // 收藏（模组/整合包/材质包/光影）
                synchronized (favList) {
                    favList.clear();
                    if (c.favorites != null) for (FavEntry f : c.favorites) if (f != null) favList.add(f);
                }

                // 联机页「我的服务器」
                synchronized (serverList) {
                    serverList.clear();
                    if (c.servers != null) for (ServerEntry s : c.servers) {
                        if (s == null || s.address == null || s.address.isBlank()) continue;
                        if (s.name == null || s.name.isBlank()) s.name = s.address;
                        if (s.versionId == null) s.versionId = "";
                        serverList.add(s);
                    }
                }
                Platform.runLater(this::renderServers);   // UI 已在 start() 中构建，回填服务器行

                // frp 配置
                String savedKey = c.frpAccessKey == null ? "" : c.frpAccessKey;
                List<String> savedIds = c.frpTunnelIds == null ? List.of() : c.frpTunnelIds;
                String savedFrpc = c.frpcPath == null ? "" : c.frpcPath;
                // UI 控件可能还未构建（首次加载），等 start() 结束后再填
                Platform.runLater(() -> {
                    if (frpAccessKeyPw != null && !savedKey.isBlank())
                        frpAccessKeyPw.setText(savedKey);
                    if (frpTunnelList != null) {
                        frpTunnelList.getItems().clear();
                        for (String id : savedIds)
                            if (id != null && !id.isBlank()) frpTunnelList.getItems().add(id);
                    }
                    if (!savedFrpc.isBlank()) {
                        Path p = Path.of(savedFrpc);
                        if (Files.exists(p)) frp.setFrpcPath(p);
                    }
                    // 手动选的路径无效时回退到内置 frpc
                    if (!frp.frpcReady()) {
                        Path builtin = builtinFrpcPath();
                        if (Files.isRegularFile(builtin)) frp.setFrpcPath(builtin);
                    }
                });

                // 版本独立设置
                verSettings.clear();
                if (c.verSettings != null) verSettings.putAll(c.verSettings);
                verNotes.clear();
                if (c.verNotes != null) verNotes.putAll(c.verNotes);
                // 界面语言：预读已加载过语言包，这里复核并保持一致
                uiLang = c.uiLang == null || c.uiLang.isBlank() ? "zh" : c.uiLang;
                I18n.load(uiLang);

                dirField.setText(mc.gameDir.toString());
                javaField.setText(mc.javaPath);
                autoJavaBox.setSelected(mc.autoJava);
                javaField.setDisable(mc.autoJava);
                if (fileSrcBox != null) fileSrcBox.setValue(srcModeText(mc.fileSourceMode));
                if (metaSrcBox != null) metaSrcBox.setValue(srcModeText(mc.metaSourceMode));
                if (threadSlider != null) threadSlider.setValue(mc.downloadThreads);
                if (threadValLb != null) threadValLb.setText(String.valueOf(mc.downloadThreads));
                if (speedSlider != null) speedSlider.setValue(sliderFromSpeedKb(mc.speedLimitKb));
                if (speedValLb != null) speedValLb.setText(speedText(mc.speedLimitKb));
                if (sslBox != null) sslBox.setSelected(MicrosoftAuth.verifySsl);
                // 网络代理：回填控件并落到 MinecraftService 的静态代理上
                proxyEnabled = c.proxyEnabled;
                proxyType = "socks5".equals(c.proxyType) ? "socks5" : "http";
                proxyHost = c.proxyHost == null ? "" : c.proxyHost;
                proxyPort = c.proxyPort;
                proxyUser = c.proxyUser == null ? "" : c.proxyUser;
                proxyPass = c.proxyPass == null ? "" : c.proxyPass;
                if (proxyCb != null) {
                    proxyCb.setSelected(proxyEnabled);
                    proxyHostField.setText(proxyHost);
                    proxyPortField.setText(proxyPort > 0 ? String.valueOf(proxyPort) : "");
                    proxyUserField.setText(proxyUser);
                    proxyPassField.setText(proxyPass);
                    proxyTypeBox.getSelectionModel().select("socks5".equals(proxyType) ? 1 : 0);
                    refreshProxyEnableState();
                }
                MinecraftService.applyProxy(proxyEnabled, proxyType, proxyHost, proxyPort, proxyUser, proxyPass);
                memSlider.setValue(mc.memoryMB);
                if (glMemAuto != null) glMemAuto.setSelected(!"custom".equals(globalMemMode));
                if (glMemCustom != null) glMemCustom.setSelected("custom".equals(globalMemMode));
                if (memSlider != null) memSlider.setDisable(!"custom".equals(globalMemMode));
                updateGlMemLabels();
                jvmField.setText(mc.jvmArgs);
                userField.setText(c.playerName == null || c.playerName.isBlank() ? "Steve" : c.playerName);

                // 设置页：游戏窗口 / 启动行为 / 高级选项
                windowTitle = c.windowTitle == null ? "" : c.windowTitle;
                titleMode = c.titleMode == null || c.titleMode.isBlank() ? "default" : c.titleMode;
                titleText = c.titleText == null ? "" : c.titleText;
                titleImage = c.titleImage == null ? "" : c.titleImage;
                Platform.runLater(this::refreshTitleText);   // 标题栏按保存的模式恢复（文字/图片/无）
                customInfo = c.customInfo == null ? "" : c.customInfo;
                launcherVis = c.launcherVis == null || c.launcherVis.isBlank() ? "keep" : c.launcherVis;
                processPriority = c.processPriority == null || c.processPriority.isBlank() ? "normal" : c.processPriority;
                windowSize = c.windowSize == null || c.windowSize.isBlank() ? "default" : c.windowSize;
                // 保存的是预设分辨率时，直接把启动器窗口调成该尺寸
                if (mainStage != null && !"default".equals(windowSize) && !"自定义".equals(windowSize))
                    applyLauncherWindowSize(windowSize);
                memOptimize = c.memOptimize;
                autoBackupSaves = c.autoBackupSaves;
                lastSavesBackupMs = c.lastSavesBackupMs;
                gameArgs = c.gameArgs == null ? "" : c.gameArgs;
                preLaunchCmd = c.preLaunchCmd == null ? "" : c.preLaunchCmd;
                gcMode = c.gcMode == null || c.gcMode.isBlank() ? "g1" : c.gcMode;
                disableLaunchWrapper = c.disableLaunchWrapper;
                disableLwjglAgent = c.disableLwjglAgent;
                highPerfGpu = c.highPerfGpu;
                offlineSkin = c.offlineSkin == null || c.offlineSkin.isBlank() ? "random" : c.offlineSkin;
                customSkinFile = c.customSkinFile == null ? "" : c.customSkinFile;
                customBgFile = c.customBgFile == null ? "" : c.customBgFile;
                restoreBackupBg();   // 背景图文件随文件夹被删掉时，从备份补回
                customBgDim = c.customBgDim >= 0 && c.customBgDim <= 0.8 ? c.customBgDim : 0.35;
                bgFitMode = bgFitKey(bgFitText(c.customBgFit == null ? "smart" : c.customBgFit));
                customDlDir = c.customDlDir == null ? "" : c.customDlDir;
                if (customDirField != null && !customDlDir.isBlank()) {
                    String keep = customDlDir;
                    Platform.runLater(() -> customDirField.setText(keep));
                }
                if (bgFitBox != null) bgFitBox.setValue(bgFitText(bgFitMode));
                musicFile = c.musicFile == null ? "" : c.musicFile;
                musicDir = c.musicDir == null ? "" : c.musicDir;
                musicVolume = c.musicVolume >= 0 && c.musicVolume <= 1 ? c.musicVolume : 0.5;
                musicLoop = c.musicLoop;
                musicAutoPlay = c.musicAutoPlay;
                musicShuffle = c.musicShuffle;
                musicPauseOnLaunch = c.musicPauseOnLaunch;
                musicPlayOnLaunch = c.musicPlayOnLaunch;
                musicIndex = Math.max(0, c.musicIndex);
                if (winTitleField != null) winTitleField.setText(windowTitle);
                if (customInfoField != null) customInfoField.setText(customInfo);
                if (gameArgsField != null) gameArgsField.setText(gameArgs);
                if (preCmdField != null) preCmdField.setText(preLaunchCmd);
                if (memOptBox != null) memOptBox.setSelected(memOptimize);
                if (chkHighGpu != null) chkHighGpu.setSelected(highPerfGpu);
                if (chkLaunchWrap != null) chkLaunchWrap.setSelected(disableLaunchWrapper);
                if (chkLwjglAgent != null) chkLwjglAgent.setSelected(disableLwjglAgent);
                if (visBox != null) visBox.setValue("keep".equals(launcherVis) ? visBox.getItems().get(0)
                        : "hide".equals(launcherVis) ? visBox.getItems().get(1) : visBox.getItems().get(2));
                if (priBox != null) priBox.setValue("low".equals(processPriority) ? "低"
                        : "high".equals(processPriority) ? "高" : "中（平衡）");
                if (sizeBox != null) {
                    // 保存的是手拉尺寸（非预设）→ 临时把「自定义」加进列表并选中
                    boolean cs = windowSize != null && !windowSize.isBlank()
                            && !"default".equals(windowSize) && !sizeBox.getItems().contains(windowSize);
                    if (cs && !sizeBox.getItems().contains("自定义")) sizeBox.getItems().add("自定义");
                    sizeBox.setValue(cs ? "自定义"
                            : "default".equals(windowSize) ? "默认" : windowSize);
                }
                if (gcBox != null) gcBox.setValue("g1".equals(gcMode) ? gcBox.getItems().get(1)
                        : "zgc".equals(gcMode) ? gcBox.getItems().get(2)
                        : "shenandoah".equals(gcMode) ? gcBox.getItems().get(3) : gcBox.getItems().get(0));
                if (skinBox != null) skinBox.setValue("random".equals(offlineSkin) ? "随机"
                        : "steve".equals(offlineSkin) ? "Steve" : "alex".equals(offlineSkin) ? "Alex"
                        : "official".equals(offlineSkin) ? "正版皮肤" : "自定义");
                refreshTitleText();
                refreshSkinPreview();
                if (musicVolSlider != null) musicVolSlider.setValue(Math.round(musicVolume * 100));
                if (musicLoopCb != null) musicLoopCb.setSelected(musicLoop);
                if (musicAutoCb != null) musicAutoCb.setSelected(musicAutoPlay);
                if (musicShuffleCb != null) musicShuffleCb.setSelected(musicShuffle);
                if (musicPauseGameCb != null) musicPauseGameCb.setSelected(musicPauseOnLaunch);
                if (musicPlayGameCb != null) musicPlayGameCb.setSelected(musicPlayOnLaunch);
                refreshMusicRow();
                if (!musicStarted && musicAutoPlay && (!musicFile.isBlank() || !musicDir.isBlank())) {
                    musicStarted = true;
                    Platform.runLater(this::playBgMusic);   // 首次加载自动播放；rebuildUI 重入不打断当前播放
                }
                Platform.runLater(this::applyCustomBg);

                if (!accountToken.isBlank()) {
                    profile.name = accountName;
                    profile.uuid = accountUuid;
                    profile.accessToken = accountToken;
                    profile.isMicrosoft = "microsoft".equals(accountType);
                    profile.isYggdrasil = "yggdrasil".equals(accountType);
                    profile.authApi = profile.isYggdrasil ? authApi : "";
                } else {
                    profile.name = userField.getText().trim();
                }
                updateAccountUi();
                log("配置已加载：" + CONFIG.toAbsolutePath());
            }
        } catch (Exception ex) {
            log("读取配置失败：" + ex.getMessage());
            // 备份损坏的配置，避免随后用默认值覆盖、彻底失去手工恢复的机会
            try {
                Path bad = CONFIG.resolveSibling("config.json.bad-" + System.currentTimeMillis());
                Files.copy(CONFIG, bad);
                log("已备份无法解析的配置：" + bad);
            } catch (Exception ignored) { }
        } finally {
            loading = false;
            // 配置加载完成后按开关启停自动备份定时器（开启后每 30 分钟一次）
            updateAutoBackupTimer();
        }
    }

    private void saveConfig() {
        if (loading) return;
        try {
            Config c = new Config();
            c.gameDir = mc.gameDir.toString();
            c.lastVersion = lastVersionId;
            c.updateMode = updateMode;
            c.javaPath = mc.javaPath;
            c.autoJava = mc.autoJava;
            c.useMirror = mc.fileSourceMode.contains("mirror");   // 兼容旧版配置字段
            c.fileSourceMode = mc.fileSourceMode;
            c.metaSourceMode = mc.metaSourceMode;
            c.downloadThreads = mc.downloadThreads;
            c.speedLimitKb = mc.speedLimitKb;
            c.verifySsl = MicrosoftAuth.verifySsl;
            // 网络代理
            c.proxyEnabled = proxyEnabled;
            c.proxyType = proxyType;
            c.proxyHost = proxyHost;
            c.proxyPort = proxyPort;
            c.proxyUser = proxyUser;
            c.proxyPass = proxyPass;
            c.memoryMB = mc.memoryMB;
            c.globalMemMode = globalMemMode;
            c.globalIsolation = globalIsolation;
            c.jvmArgs = mc.jvmArgs;
            c.playerName = userField == null ? profile.name
                    : userField.getText().trim().isEmpty() ? "Steve" : userField.getText().trim();
            c.accountName = accountName;
            c.accounts = new ArrayList<>(accounts);
            c.accountUuid = accountUuid;
            c.accountToken = accountToken;
            c.accountRefresh = accountRefresh;
            c.accountType = accountType;
            c.authApi = authApi;
            c.authClientToken = authClientToken;
            // frp
            c.frpAccessKey = frpAccessKeyPw == null ? ""
                    : frpAccessKeyPw.getText() == null ? "" : frpAccessKeyPw.getText().trim();
            c.frpTunnelIds = frpTunnelList == null ? List.of()
                    : List.copyOf(frpTunnelList.getItems());
            c.frpcPath = frp.frpcPath() == null ? "" : frp.frpcPath().toString();
            // 设置页：游戏窗口 / 启动行为 / 高级选项
            // 启动器窗口尺寸：边缘拉伸/关闭时记录，下次启动恢复同样大小
            if (mainStage != null && !mainStage.isMaximized()) {
                c.winW = (int) mainStage.getWidth();
                c.winH = (int) mainStage.getHeight();
            }
            c.windowTitle = windowTitle;
            c.customInfo = customInfo;
            c.titleMode = titleMode;
            c.titleText = titleText;
            c.titleImage = titleImage;
            c.launcherVis = launcherVis;
            c.processPriority = processPriority;
            c.windowSize = windowSize;
            c.memOptimize = memOptimize;
            c.autoBackupSaves = autoBackupSaves;
            c.lastSavesBackupMs = lastSavesBackupMs;
            c.gameArgs = gameArgs;
            c.preLaunchCmd = preLaunchCmd;
            c.gcMode = gcMode;
            c.disableLaunchWrapper = disableLaunchWrapper;
            c.disableLwjglAgent = disableLwjglAgent;
            c.highPerfGpu = highPerfGpu;
            c.offlineSkin = offlineSkin;
            c.customSkinFile = customSkinFile;
            c.customBgFile = customBgFile;
            c.customBgDim = customBgDim;
            c.customBgFit = bgFitMode;
            c.customDlDir = customDlDir;
            c.musicFile = musicFile;
            c.musicDir = musicDir;
            c.musicVolume = musicVolume;
            c.musicLoop = musicLoop;
            c.musicAutoPlay = musicAutoPlay;
            c.musicShuffle = musicShuffle;
            c.musicPauseOnLaunch = musicPauseOnLaunch;
            c.musicPlayOnLaunch = musicPlayOnLaunch;
            c.musicIndex = musicIndex;
            c.verSettings = verSettings;
            c.verNotes = verNotes;
            c.uiLang = uiLang;
            synchronized (favList) { c.favorites = new ArrayList<>(favList); }
            synchronized (serverList) { c.servers = new ArrayList<>(serverList); }
            // 原子保存：先写临时文件再替换，避免保存瞬间进程被结束/断电导致 config.json 半截或清零
            Path tmp = CONFIG.resolveSibling("config.json.tmp");
            mapper.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(), c);
            Files.move(tmp, CONFIG, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            mirrorConfigToBackup();   // 同步备份到用户目录：整个 exe 文件夹被删掉重建后能恢复
            saveSharedAccount();   // 登录 / 退出登录 / token 刷新后同步给其他目录的启动器
        } catch (Exception ex) {
            log("保存配置失败：" + ex.getMessage());
        }
    }
}
