package com.qwen.ghdownloader;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.Signature;
import android.content.pm.ShortcutManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.Icon;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.text.SpannableString;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 闪载 · GitHub 多线程下载器 v2
 * 功能：链接解析勾选、多线程分块、暂停/继续、断点续传（重启可恢复）、后台下载+通知栏进度、
 *      限速、仅WiFi、批量链接、接收系统分享、剪贴板识别、镜像加速、剩余时间、失败重试、下载历史
 */
public class MainActivity extends Activity {

    private EditText urlInput, mirrorInput;
    private Switch mirrorCheck, wifiCheck, floatBallCheck, notifyEntryCheck, autoUpdateCheck;
    private Switch autoMirrorCheck, autoThreadsCheck;   // 自动镜像测速 / 自适应线程
    private Button parseBtn, pasteBtn, downloadBtn, pauseBtn, cancelBtn, retryFailedBtn,
            selectAllBtn, clearHistoryBtn, exportLogBtn;
    private Spinner threadSpinner, limitSpinner;
    private LinearLayout resultList, historyList;
    private ProgressBar progressBar;
    private TextView statusText, logText;
    private ScrollView rootScroll;
    // 抽屉（原生侧边栏）：根容器为 FrameLayout，主内容在下层，遮罩+左滑面板在上层
    private FrameLayout rootFrame;
    // 三页式底部导航（首页下载管理 / 订阅更新 / 设置）
    private ScrollView pageHome, pageUpdates, pageSettings;
    private int currentTab = 0;
    private final List<TextView> tabIcons = new ArrayList<>();
    private final List<TextView> tabTexts = new ArrayList<>();
    private final List<LinearLayout> tabItems = new ArrayList<>();
    private EditText homeSearch;                  // 候选列表过滤
    private LinearLayout taskListContainer;        // 任务队列卡
    private int taskRowBuilt = -1;
    private final List<RingProgressView> taskRings = new ArrayList<>();
    private final List<TextView> taskStates = new ArrayList<>();
    private SpeedChartView speedChart;             // 实时速度曲线
    private TextView selectedCountText, progressPct;
    private TextView refreshBtn;               // 主页右上角手动检查更新
    private Button checkUpdateBtn;             // 抽屉「工具与关于」立即检查更新
    private View rowThreads, rowLimit;         // 下载参数行（受显示开关控制）
    private boolean logExpanded = false;

    // ---------------- 订阅式常驻更新（MAA / 终末地） ----------------
    private final List<Subscription> subscriptions = new CopyOnWriteArrayList<>();
    private ExecutorService subPool;               // 订阅专用小队列，与手动下载会话隔离
    private long lastSubCheckTime = 0L;            // onResume 节流：10 分钟内不重复
    private LinearLayout subListContainer;
    private TextView subLastDownloadText;
    private TextView subQueueText;                 // 问题3-3：订阅队列状态汇总（检查中/待下载/下载中/失败冷却/已是最新）
    private static final int NOTIFY_SUB_DONE = 5;
    private static final int NOTIFY_SUB_PENDING = 2000;                 // 首次基线大文件「待下载」通知 ID 基址
    private static final long SUB_RETRY_COOLDOWN_MS = 30 * 60 * 1000L;  // 问题2：下载失败冷却 30 分钟
    private static final long SUB_MANUAL_DEBOUNCE_MS = 15 * 1000L;      // 问题2：手动重试防抖 15 秒
    private static final long SUB_FIRST_AUTO_MAX_BYTES = 50L * 1024 * 1024; // 问题3：首次基线自动下载上限 50MB

    /** 订阅项：链接 + 基线（tag/资产/ETag/Last-Modified/长度/SHA-256/本地路径）+ 状态 */
    private static class Subscription {
        long id;
        String name;
        String url = "";
        boolean enabled = true;
        boolean wifiOnly = false;
        boolean autoDownload = true;
        String matchRules = "";            // 逗号分隔关键词；空 = 默认 win-x64,zip
        String assetName = "", assetUrl = "", tag = "";
        String etag = "", lastModified = "";
        long length = -1;
        String sha256 = "";                // 本地已保存文件的 SHA-256
        String localPath = "";             // content:// uri 或文件路径
        String lastDownloadName = "", lastDownloadPath = "";
        long lastCheck = 0;
        String state = "未配置";
        String error = "";
        String presetKey = "";             // 预置订阅标识（maa/okef/dshgo/dsha）；空=用户自建
        String assetType = "";             // 预置类型：apk / zip / exe；空=按文件名推断
        String expectedPkg = "";           // APK 预期包名（预置校验用）
        // P0-1：发现新版后的待提交基线快照（保留兼容；问题2起基线在检查成功时直接持久化）
        String pendingName = "", pendingUrl = "", pendingTag = "";
        String pendingEtag = "", pendingLm = "";
        long pendingLen = -1;
        // 问题2：版本基线（tag/assetName/assetUrl/length/etag/lastCheck）与下载结果分开记录
        String downloadedTag = "";         // 最近一次成功下载（或确认一致）的版本 tag
        String downloadedAsset = "";       // 最近一次成功下载的资产名
        String lastLocalPath = "";         // 最近一次成功下载的本地路径（content:// 或文件路径）
        String lastSha256 = "";            // 最近一次成功下载的 SHA-256
        String lastError = "";             // 最近一次下载失败原因（空 = 无失败）
        long lastAttemptTime = 0;          // 最近一次下载尝试时间
        long nextRetryTime = 0;            // 失败冷却截止时间（此前自动检查不重复下载同一版本）
        String holdTag = "";               // 问题3：首次基线大文件仅手动下载的版本标识（点击下载后清空）
        volatile boolean downloadBusy = false;  // 问题2-5：同一订阅同版本只允许一个下载任务
        volatile boolean busy = false;     // 同一订阅同时只跑一个检查/下载

        /** #3 修复：字段快照在对象锁内完成，避免与另一线程正在写入的字段组交错（落盘半更新状态） */
        synchronized JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("name", name);
                o.put("url", url);
                o.put("enabled", enabled);
                o.put("wifiOnly", wifiOnly);
                o.put("autoDownload", autoDownload);
                o.put("matchRules", matchRules);
                o.put("assetName", assetName);
                o.put("assetUrl", assetUrl);
                o.put("tag", tag);
                o.put("etag", etag);
                o.put("lastModified", lastModified);
                o.put("length", length);
                o.put("sha256", sha256);
                o.put("localPath", localPath);
                o.put("lastDownloadName", lastDownloadName);
                o.put("lastDownloadPath", lastDownloadPath);
                o.put("lastCheck", lastCheck);
                o.put("state", state);
                o.put("error", error);
                o.put("presetKey", presetKey);
                o.put("assetType", assetType);
                o.put("expectedPkg", expectedPkg);
                o.put("pendingName", pendingName);
                o.put("pendingUrl", pendingUrl);
                o.put("pendingTag", pendingTag);
                o.put("pendingEtag", pendingEtag);
                o.put("pendingLm", pendingLm);
                o.put("pendingLen", pendingLen);
                o.put("downloadedTag", downloadedTag);
                o.put("downloadedAsset", downloadedAsset);
                o.put("lastLocalPath", lastLocalPath);
                o.put("lastSha256", lastSha256);
                o.put("lastError", lastError);
                o.put("lastAttemptTime", lastAttemptTime);
                o.put("nextRetryTime", nextRetryTime);
                o.put("holdTag", holdTag);
            } catch (Exception ignored) {}
            return o;
        }
    }

    private final List<Candidate> candidates = new ArrayList<>();
    private final List<CheckBox> checkBoxes = new ArrayList<>();
    private final Handler ui = new Handler(Looper.getMainLooper());

    // 会话状态
    private final List<Task> tasks = new CopyOnWriteArrayList<>();
    private int sessionThreads = 8;
    private boolean sessionMirrorOn = false;
    private String sessionMirrorPrefix = "";
    private boolean sessionAutoMirror = true;      // 自动镜像测速（手动镜像未开时生效）
    private boolean sessionAutoThreads = true;     // 自适应线程（按实测吞吐定线程数）
    private long sessionLimit = 0;
    private Throttle throttle = new Throttle(0);
    // 测速缓存：key=完整镜像 URL，value=吞吐(B/s)；-2 表示本次会话已测失败
    private final Map<String, Long> mirrorSpeedCache = new ConcurrentHashMap<>();

    private ExecutorService pool;
    private volatile boolean cancelled = false;
    private volatile boolean paused = false;
    private volatile boolean downloading = false;
    /** 每次分享请求的序号，用于丢弃过期结果；新分享总是生效，不再静默丢弃 */
    private final AtomicInteger shareSeq = new AtomicInteger(0);
    private String lastClipboardHandled = null;
    private boolean skipClipboardOnce = false;
    private boolean clipboardReadForResume = false;
    private boolean activityResumed = false;
    private final AtomicLong doneBytes = new AtomicLong(0);
    private volatile long totalBytes = 0;
    private volatile String currentFile = "";
    private long lastTickBytes = 0;
    private long lastTickTime = 0;
    private long lastSaveTime = 0;
    private final List<String> recentLogs = new ArrayList<>();
    private final Object logLock = new Object();
    /** #2 缓解：Activity 实例已销毁（旋转/主题切换重建），旧实例残留任务不再写盘/刷 UI */
    private volatile boolean destroyed = false;
    /** 跨实例日志文件写锁（#2 缓解：新旧实例不交叉写同一日志文件） */
    private static final Object LOG_FILE_LOCK = new Object();

    // ---------------- 自动更新状态 ----------------
    private static final String UPDATE_OWNER = "chaichen707";
    private static final String UPDATE_REPO = "shanzai";
    /** 与 build.sh 使用的 shanzai.jks 一致：自动更新安装包必须由该证书签名 */
    private static final String UPDATE_CERT_SHA256 =
            "02d710eba60cc22d898c4d8e1877359eb2acde59e2f5e961e5841af49f195306";
    /** 每次进程启动只自动检查一次 */
    private boolean updateCheckStarted = false;
    private volatile boolean updateChecking = false;
    /** 上次检查是否失败 / 失败时间：回前台超过 60 秒自动重试一次 */
    private volatile boolean updateCheckFailed = false;
    private long lastCheckFailTime = 0L;
    /** 本次检查是否由手动按钮触发：跳过时给用户可见提示 */
    private volatile boolean manualCheckActive = false;
    /** 本次启动由分享意图拉起：优先处理分享内容，跳过自动更新 */
    private boolean launchedFromShare = false;
    /** 自动更新下载的资产名；非空表示当前任务来自自动更新 */
    private volatile String pendingUpdateAssetName = null;
    /** 自动更新安装包的期望 SHA-256（来自 Release API digest，可为空） */
    private volatile String pendingUpdateSha256 = null;
    /** 自动更新目标 Release 的 tag（用于记录校验失败的坏资产） */
    private volatile String pendingUpdateTag = null;
    /** 下载完成且成功后自动调起安装 */
    private volatile boolean pendingUpdateInstall = false;
    /** 更新包已下载完成但当时不在前台：回前台后继续安装 */
    private volatile boolean pendingUpdateReady = false;
    private volatile String pendingUpdateReadyName = null;
    /** 缺少存储权限（Android 6–9）时暂存的更新信息，授权后继续 */
    private UpdateInfo pendingUpdateInfo = null;
    /** 自动填入输入框的剪贴板内容，用于区分“自动填入”与“用户自己的内容” */
    private String autoFilledInput = null;
    private boolean autoStartingUpdate = false;
    /** publishToDownloads 成功后的落点，供自动更新安装使用 */
    private volatile Uri lastPublishedUri = null;
    private volatile File lastPublishedFile = null;
    private volatile String lastPublishedName = null;
    /** 待安装的新版本安装包（下载完成后写入，授权返回后继续安装） */
    private Uri installUri = null;
    private File installFile = null;
    private boolean pendingInstallAfterGrant = false;

    private static final String UA =
            "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36";

    private static final String[] FILE_EXTS = {
            ".zip", ".tar.gz", ".tgz", ".tar.xz", ".tar.bz2", ".tar", ".gz", ".7z", ".rar",
            ".apk", ".exe", ".msi", ".dmg", ".pkg", ".deb", ".rpm", ".appimage", ".jar",
            ".iso", ".bin", ".whl", ".ipa", ".aab", ".pdf", ".xz", ".bz2",
            ".m3u8", ".mp4", ".mkv", ".avi", ".flv", ".mov", ".wmv", ".webm", ".mp3",
            ".m4a", ".flac", ".wav", ".ogg", ".aac", ".torrent", ".epub", ".mobi",
            ".ppt", ".pptx", ".xls", ".xlsx", ".doc", ".docx", ".txt", ".csv"
    };

    private static final long[] LIMITS = {0, 512 * 1024, 1024 * 1024, 2 * 1024 * 1024, 5 * 1024 * 1024};

    // ---------------- 自动镜像测速 / 自适应线程 ----------------
    /** 自动镜像前缀池：国内可用 gh-proxy 前缀，逐个测速选最快（按实测速度从快到慢排列） */
    private static final String[] AUTO_MIRROR_PREFIXES = {
            "https://github.cnxiaobai.com/",
            "https://ghproxy.cxkpro.top/",
            "https://cors.isteed.cc/",
            "https://gh-proxy.org/",
            "https://gh-proxy.gdpicp.top/",
            "https://git.669966.xyz/",
            "https://ghproxy.mirror.skybyte.me/",
            "https://gh.noki.eu.org/",
            "https://g.blfrp.cn/",
            "https://gh-proxy.com/",
            "https://ghproxy.net/"
    };
    private static final long MIN_MULTI_SIZE = 8L * 1024 * 1024;   // 8MB 以下自动单流
    private static final long CHUNK_BYTES = 2L * 1024 * 1024;       // 固定 2MB 分块（每块新连接）
    private static final int AUTO_CONCURRENCY = 24;                 // 分块并发数
    private static final int PROBE_BYTES = 64 * 1024;               // 测速探测字节（64KB）
    private static final long MIRROR_PROBE_TIMEOUT_MS = 5000L;      // 镜像测速总时限
    private static final int MAX_AUTO_THREADS = 32;                 // 自适应线程硬上限

    /** 第一批：单流/分块统一最大重试次数（与原版本说明一致：6 次），指数退避 + 随机抖动 */
    private static final int MAX_RETRY = 6;
    private static final long RETRY_BASE_MS = 500L;
    private static final long RETRY_MAX_MS = 8000L;
    private static final long RETRY_JITTER_MS = 300L;

    // v4.2 亮蓝色板：主蓝整体提亮，辅以青/紫/薄荷/琥珀/粉点缀，避免整屏单调深蓝灰
    private static final int BLUE = Color.parseColor("#4DA3FF");
    private static final int DARK_BLUE = Color.parseColor("#2E7BE8");
    // 深浅双主题色板：buildUi 开头按系统夜间模式解析（resolveThemeColors），深浅切换走 Activity 重建
    private int TEXT_MAIN;
    private int TEXT_SUB;
    private int COL_BG;
    private int COL_CARD;
    private int COL_INPUT_BG, COL_INPUT_STROKE;
    private int COL_LOG_BG, COL_LOG_TEXT;
    private int COL_CHECK_TEXT, COL_HINT;
    private int COL_BTN2_BG, COL_BTN2_PRESSED, COL_ACCENT;
    private int COL_DANGER_TEXT, COL_DANGER_BG, COL_DANGER_PRESSED;
    private int COL_TRACK;                                   // 进度条轨道
    private static final int GRAD_A = 0xFF6FD2FF;            // 亮天蓝（渐变起点）
    private static final int GRAD_B = 0xFF4A8CFF;            // 明亮蓝（渐变终点）
    /** 分区点缀色：卡片标题竖条 / 卡片背景晕染 / 分块进度条轮转使用 */
    private static final int[] ZONE_COLORS = {
        0xFF5CB6FF,   // 亮蓝
        0xFF4EDDD0,   // 青绿
        0xFFA88BFF,   // 柔紫
        0xFF6FE3A8,   // 薄荷绿
        0xFFFFC46B,   // 琥珀
        0xFFFF8FB1    // 柔粉
    };
    /** 两色按 ratio 混合（ratio=0 取 base，1 取 tint），用于卡片淡晕染与渐变起点 */
    private static int blend(int base, int tint, float ratio) {
        int r = (int) (Color.red(base) + (Color.red(tint) - Color.red(base)) * ratio);
        int g = (int) (Color.green(base) + (Color.green(tint) - Color.green(base)) * ratio);
        int b = (int) (Color.blue(base) + (Color.blue(tint) - Color.blue(base)) * ratio);
        return Color.rgb(r, g, b);
    }
    private int cardZoneSeq = 0;                            // 分区色轮转序号，buildUi 开头重置
    private LinearLayout chunkCard, chunkBars;               // 多线程分块进度卡
    private int chunkCountBuilt = 0;

    /** 按系统夜间模式取色：浅色保持原配色，深色用低亮度蓝灰板 */
    /** 参考设计色板：深色科技风（青→蓝渐变强调色），主界面统一使用该观感 */
    private void resolveThemeColors() {
        TEXT_MAIN = Color.parseColor("#E9EEF8");
        TEXT_SUB = Color.parseColor("#9AAAC4");
        COL_BG = Color.parseColor("#0B0F1A");
        COL_CARD = Color.parseColor("#151C2C");
        COL_INPUT_BG = Color.parseColor("#1B2942");
        COL_INPUT_STROKE = Color.parseColor("#33456B");
        COL_LOG_BG = Color.parseColor("#0D1422");
        COL_LOG_TEXT = Color.parseColor("#9AAAC4");
        COL_CHECK_TEXT = Color.parseColor("#D5E1F2");
        COL_HINT = Color.parseColor("#7186A6");
        COL_BTN2_BG = Color.parseColor("#1E2B48");
        COL_BTN2_PRESSED = Color.parseColor("#2C3E68");
        COL_ACCENT = Color.parseColor("#5CB6FF");
        COL_DANGER_TEXT = Color.parseColor("#FF8C8C");
        COL_DANGER_BG = Color.parseColor("#33222A");
        COL_DANGER_PRESSED = Color.parseColor("#452A30");
        COL_TRACK = Color.parseColor("#2B3A5E");
    }

    /** 青→蓝渐变胶囊进度条（参考设计） */
    private android.graphics.drawable.Drawable gradientProgressBarDrawable() {
        return gradientProgressBarDrawable(-1);
    }

    /** idx<0 用主渐变；idx>=0 按分区色轮转，让多分块进度条不再一片同色 */
    private android.graphics.drawable.Drawable gradientProgressBarDrawable(int idx) {
        GradientDrawable track = new GradientDrawable();
        track.setColor(COL_TRACK);
        track.setCornerRadius(dp(8));
        int zone = idx < 0 ? GRAD_B : ZONE_COLORS[idx % ZONE_COLORS.length];
        int[] colors = idx < 0 ? new int[]{GRAD_A, GRAD_B}
                : new int[]{blend(zone, Color.WHITE, 0.32f), zone};
        GradientDrawable fill = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                colors);
        fill.setCornerRadius(dp(8));
        android.graphics.drawable.ClipDrawable clip = new android.graphics.drawable.ClipDrawable(
                fill, Gravity.LEFT, android.graphics.drawable.ClipDrawable.HORIZONTAL);
        android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{track, clip});
        ld.setId(0, android.R.id.background);
        ld.setId(1, android.R.id.progress);
        return ld;
    }

    /** 大号百分比文字青→蓝渐变（参考设计） */
    private void applyPercentGradient() {
        try {
            float w = progressPct.getPaint().measureText(progressPct.getText().toString());
            if (w <= 0) w = dp(140);
            progressPct.getPaint().setShader(new LinearGradient(0, 0, w, 0,
                    GRAD_A, GRAD_B, Shader.TileMode.CLAMP));
            progressPct.invalidate();
        } catch (Exception ignored) {}
    }

    /** 圆形控制按钮：主钮青→蓝渐变，副钮深色底白符号（参考设计） */
    private Button roundControl(String glyph, boolean primary) {
        Button b = new Button(this);
        b.setText(glyph);
        b.setTextSize(primary ? 22 : 16);
        b.setTypeface(null, Typeface.BOLD);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        b.setPadding(0, 0, 0, 0);
        GradientDrawable normal = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                primary ? new int[]{GRAD_A, GRAD_B} : new int[]{COL_BTN2_BG, COL_BTN2_BG});
        normal.setShape(GradientDrawable.OVAL);
        GradientDrawable pressed = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                primary ? new int[]{0xFF4A8CFF, 0xFF2E6AE0} : new int[]{COL_BTN2_PRESSED, COL_BTN2_PRESSED});
        pressed.setShape(GradientDrawable.OVAL);
        b.setBackground(pressable(normal, pressed));
        b.setStateListAnimator(null);
        return b;
    }

    /** 原生滑块跟随参考设计配色：选中轨道亮青、滑块白（API 24+，低版本用系统默认） */
    private void tintSwitch(Switch s) {
        if (Build.VERSION.SDK_INT >= 24) {
            int[][] ss = {{android.R.attr.state_checked}, {}};
            s.setTrackTintList(new android.content.res.ColorStateList(ss,
                    new int[]{0xFF5CB6FF, 0xFF34446A}));
            s.setThumbTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        }
    }

    /** 多线程分块进度卡：每条对应一个下载分块（参考设计的多轨进度） */
    private void updateChunkBars() {
        if (chunkCard == null || chunkBars == null) return;
        Task cur = null;
        for (Task t : tasks) {
            if (t.status == 0) { cur = t; break; }
        }
        boolean show = cur != null && cur.chunks() > 1 && cur.size > 0;
        chunkCard.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;
        final int chunks = cur.chunks();
        final int bars = Math.min(chunks, 24);   // 分块多时合并显示，最多 24 条
        if (chunkCountBuilt != cur.chunks()) {
            chunkBars.removeAllViews();
            for (int i = 0; i < bars; i++) {
                ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                pb.setMax(1000);
                pb.setProgressDrawable(gradientProgressBarDrawable(i));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
                lp.topMargin = dp(4);
                chunkBars.addView(pb, lp);
            }
            chunkCountBuilt = cur.chunks();
        }
        for (int b = 0; b < bars; b++) {
            ProgressBar pb = (ProgressBar) chunkBars.getChildAt(b);
            int from = (int) ((long) b * chunks / bars);
            int to = (int) ((long) (b + 1) * chunks / bars);
            long total = 0, done = 0;
            for (int i = from; i < to; i++) {
                long ct = Math.max(0, cur.end(i) - cur.start(i) + 1);
                total += ct;
                done += Math.max(0, Math.min(ct, cur.pos[i] - cur.start(i)));
            }
            pb.setProgress((int) (done * 1000 / Math.max(1, total)));
        }
    }

    /** 按钮按压态：按下换深一档底色，无立体阴影 */
    private android.graphics.drawable.StateListDrawable pressable(GradientDrawable normal, GradientDrawable pressed) {
        android.graphics.drawable.StateListDrawable s = new android.graphics.drawable.StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, pressed);
        s.addState(new int[]{}, normal);
        return s;
    }

    private static final AtomicLong CANDIDATE_SEQ = new AtomicLong(0);

    private static class Candidate {
        final long id = CANDIDATE_SEQ.incrementAndGet();
        String url; String name; long size;
        String note = "";                // 额外标注（如「源码包」）
        Candidate(String url, String name, long size) {
            this.url = url; this.name = name; this.size = size;
        }
        Candidate(String url, String name, long size, String note) {
            this.url = url; this.name = name; this.size = size;
            this.note = note == null ? "" : note;
        }
    }

    /** 下载任务：status 0=未完成 1=完成 2=失败；pos 为每块下一个待写字节 */
    private static class Task {
        String url; String name; long size; int status; boolean rangeOk; long[] pos;
        volatile String etag = "";
        volatile String lastModified = "";
        volatile String finalUrl = "";      // ⑨ 重定向后的最终 URL，空表示未缓存
        volatile int generation;
        volatile boolean aborted;
        volatile boolean releaseRetryDone;
        volatile boolean isUpdateAsset;     // P2-6：自动更新包标志，校验不依赖文件名匹配
        volatile int connFailCount;         // 连续失败计数：到 3 提示开镜像（Issue #18），不持久化
        synchronized void clearValidators() {
            finalUrl = ""; etag = ""; lastModified = "";
        }
        synchronized int bumpConnFail() { return ++connFailCount; }
        int chunks() { return pos.length; }
        long start(int i) { return (long) i * CHUNK_BYTES; }
        long end(int i) {
            if (i == pos.length - 1) return size - 1;
            return Math.min(size - 1, (long) (i + 1) * CHUNK_BYTES - 1);
        }
        /** BUG-019：进度写入统一在对象锁内，与 saveSession 的 synchronized(t) 读取对称 */
        synchronized void addPos(int idx, long n) { if (idx >= 0 && idx < pos.length) pos[idx] += n; }
        synchronized void setPos(int idx, long v) { if (idx >= 0 && idx < pos.length) pos[idx] = v; }
        synchronized long posAt(int idx) { return idx >= 0 && idx < pos.length ? pos[idx] : 0; }
        void resetPos() {
            for (int i = 0; i < pos.length; i++) pos[i] = start(i);
        }
        long downloaded() {
            if (status == 1) return Math.max(size, 0);
            long d = 0;
            for (int i = 0; i < pos.length; i++) d += Math.max(0, pos[i] - start(i));
            return d;
        }
    }

    private static class SourceInfo {
        String finalUrl = "";
        long length = -1;
        boolean acceptRanges;
        String etag = "";
        String lastModified = "";
        String contentType = "";
    }

    /** 全局限速（四分之一秒配额） */
    private static class Throttle {
        long limit; long winStart; long winBytes;
        Throttle(long l) { limit = l; }
        synchronized void consume(int n) {
            if (limit <= 0) return;
            long now = System.currentTimeMillis();
            if (winStart == 0) { winStart = now; winBytes = 0; }
            winBytes += n;
            long quota = Math.max(1024, limit / 4);
            if (winBytes >= quota) {
                long elapsed = System.currentTimeMillis() - winStart;
                if (elapsed < 250) {
                    try { wait(250 - elapsed); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }   // BUG-076：恢复中断标志
                }
                winStart = System.currentTimeMillis();
                winBytes = 0;
            }
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 内容延伸到状态栏后面：状态栏区域由界面背景色覆盖，不依赖 statusBarColor 是否被系统采纳
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
        buildUi();
        setContentView(rootFrame);
        loadHistory();
        loadSubscriptions();
        rebuildSubscriptions();
        // 仅在首次创建时处理启动分享；Activity 重建时 getIntent() 仍是旧分享，不能重复触发
        if (savedInstanceState == null) {
            appendLog("闪载 " + currentVersionName() + " (versionCode " + currentVersionCode() + ") 启动");   // Issue #19：跨版本会话可分段
            handleShareIntent(getIntent());
        }
        handleInstallExtra(getIntent());
        if (loadSession() && hasUnfinished()) {
            setStatus("检测到未完成的下载任务，点「继续」接着下");
        }
        refreshControls();
        restoreEntries();
        // 每次启动（新建界面）自动检查仓库最新 Release；由分享拉起时跳过，避免覆盖用户正在处理的内容
        if (savedInstanceState == null) {
            ui.postDelayed(new Runnable() {
                @Override public void run() { autoCheckUpdate(); }
            }, 1200L);
            ui.postDelayed(new Runnable() {
                @Override public void run() { runSubscriptionChecks(false); }
            }, 2500L);
        }
        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT < 29) {
            if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
            }
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShareIntent(intent);
        handleInstallExtra(intent);
    }

    /** 订阅 APK 通知点击：按订阅 id 进入「确认安装」流程（复用 subscribeInstall，不静默安装） */
    private void handleInstallExtra(Intent intent) {
        if (intent == null) return;
        final long sid = intent.getLongExtra(EXTRA_INSTALL_SUB_ID, -1L);
        if (sid < 0) return;
        intent.removeExtra(EXTRA_INSTALL_SUB_ID);
        final Subscription s = subById(sid);
        if (s == null) return;
        ui.post(new Runnable() {
            @Override public void run() { subscribeInstall(s); }
        });
    }

    private void handleShareIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        String mime = intent.getType();
        if (mime != null && !"text/plain".equals(mime)) return;
        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (text == null || text.trim().isEmpty()) return;
        launchedFromShare = true;
        // 从后台/分享任务启动时不读取剪贴板，避免覆盖分享内容
        if (!activityResumed) skipClipboardOnce = true;

        // DeepSeek 分享链接：提取 share_id 后后台读取分享内容
        Matcher sm = DEEPSEEK_SHARE_PATTERN.matcher(text);
        if (sm.find()) {
            fetchDeepSeekShare(sm.group(1), text);
            return;
        }

        // 其余分享：保留原有纯文本提取逻辑
        String url = extractUrl(text);
        if (url != null) {
            urlInput.setText(url);
            autoFilledInput = null;
            toast("已接收分享链接，点「解析链接」");
        }
    }

    private static final String DEEPSEEK_SHARE_API =
            "https://chat.deepseek.com/api/v0/share/content?share_id=";
    private static final Pattern SHARE_LINK_PATTERN =
            Pattern.compile("https?://[\\w\\-./?%&=+#:@~,;!()'\\[\\]\\p{IsHan}]+");   // P3-6：支持中文 URL
    private static final Pattern DEEPSEEK_SHARE_PATTERN =
            Pattern.compile("chat\\.deepseek\\.com/share/([A-Za-z0-9_-]+)");

    private static final String SHARE_FAIL_NO_LINK = "未能从分享链接提取到下载链接";

    private static class DeepSeekShareResponse {
        int httpCode = -1;
        Integer apiCode;
        Integer bizCode;
        String bizMsg = "";
        String body = "";
        String bodyHead = "";
        int bodyLength;
        String texts = "";
        int textLength;
        String error;
        String failure;
    }

    private void fetchDeepSeekShare(final String shareId, final String shareText) {
        final int seq = shareSeq.incrementAndGet();
        setStatus("正在读取 DeepSeek 分享内容…");
        appendLog("收到 DeepSeek 分享，正在提取下载链接");
        new Thread(new Runnable() {
            @Override public void run() {
                DeepSeekShareResponse resp = null;
                try {
                    resp = fetchDeepSeekShareJson(shareId);
                } catch (Throwable t) {
                    resp = new DeepSeekShareResponse();
                    resp.error = t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
                    resp.failure = SHARE_FAIL_NO_LINK;
                    appendLog("DeepSeek 诊断：请求异常=" + resp.error);
                }
                // 已有更新的分享请求：丢弃本次过期结果，避免旧结果覆盖新分享
                if (seq != shareSeq.get()) {
                    appendLog("DeepSeek：已收到更新的分享请求，忽略本次旧结果");
                    return;
                }
                final DeepSeekShareResponse r = resp;
                List<String> extracted = new ArrayList<>();
                if (r.failure == null) {
                    extracted = extractShareDownloadLinks(r.texts);
                    // 结构化消息文本没取到链接时，改从完整响应体（不限前 500 字）兜底扫描
                    if (extracted.isEmpty() && !r.body.isEmpty()) {
                        extracted = extractShareDownloadLinks(collectJsonStrings(r.body));
                        if (!extracted.isEmpty()) {
                            appendLog("DeepSeek：结构化文本未取到链接，已从完整响应体兜底提取");
                        }
                    }
                }
                final List<String> links = extracted;
                final String failure;
                if (r.failure != null) failure = r.failure;
                else if (links.isEmpty()) failure = SHARE_FAIL_NO_LINK;
                else failure = null;
                ui.post(new Runnable() {
                    @Override public void run() {
                        // 页面已关闭或已有更新的分享请求时，不再更新界面/弹窗
                        if (seq != shareSeq.get() || isFinishing() || isDestroyed()) return;
                        if (failure == null) {
                            showShareLinks(links);
                            return;
                        }
                        appendLog("DeepSeek 分享失败：" + failure
                                + (r.httpCode > 0 ? "（HTTP " + r.httpCode + "）" : ""));
                        setStatus("已就绪");
                        toast(failure);
                        // 备用：请求/解析失败且分享文本中另有非 DeepSeek 链接时按纯文本填入
                        if (failure.startsWith(SHARE_FAIL_NO_LINK)) {
                            String fallback = extractNonDeepSeekUrl(shareText);
                            if (fallback != null) {
                                urlInput.setText(fallback);
                                autoFilledInput = null;
                                appendLog("已按纯文本方式填入分享中的链接");
                            }
                        }
                    }
                });
            }
        }).start();
    }

    /** 单次 GET，15 秒超时，不重试；记录 HTTP 状态码、biz_code、响应体前 500 字符 */
    private DeepSeekShareResponse fetchDeepSeekShareJson(String shareId) {
        DeepSeekShareResponse r = new DeepSeekShareResponse();
        HttpURLConnection c = null;
        try {
            URL url = new URL(DEEPSEEK_SHARE_API + URLEncoder.encode(shareId, "UTF-8"));
            c = (HttpURLConnection) url.openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(15000);
            c.setRequestMethod("GET");
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("User-Agent", UA);
            r.httpCode = c.getResponseCode();
            InputStream in = (r.httpCode >= 200 && r.httpCode < 400)
                    ? c.getInputStream() : c.getErrorStream();
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            if (in != null) {
                byte[] buf = new byte[16384];
                int n;
                long total = 0;
                try {
                    while ((n = in.read(buf)) > 0) {
                        bos.write(buf, 0, n);
                        total += n;
                        if (total > 4 * 1024 * 1024) {
                            appendLog("分享响应超过 4MB，已截断解析");   // BUG-101
                            break;
                        }
                    }
                } finally {
                    try { in.close(); } catch (Exception ignored) {}
                }
            }
            String body = bos.toString("UTF-8");
            r.body = body;
            r.bodyLength = body.length();
            r.bodyHead = head500(body);

            JSONObject root = null;
            if (body.trim().startsWith("{")) {
                try {
                    root = new JSONObject(body);
                    r.apiCode = root.has("code") && !root.isNull("code")
                            ? Integer.valueOf(root.optInt("code")) : null;
                    r.bizCode = readBizCode(root);
                    r.bizMsg = readBizMsg(root);
                } catch (Exception pe) {
                    r.error = "JSON 解析失败: " + pe.getClass().getSimpleName()
                            + ": " + String.valueOf(pe.getMessage());
                }
            }

            if (r.httpCode == 401 || r.httpCode == 403) {
                r.failure = "分享未公开或已失效";
            } else if (r.httpCode == 429) {
                r.failure = "请求被限流，稍后重试";
            } else if (r.httpCode != 200) {
                r.failure = SHARE_FAIL_NO_LINK + "（HTTP " + r.httpCode + "）";
            } else if (r.bizCode != null && r.bizCode != 0) {
                r.failure = "分享不存在或未公开";
            } else if (root == null) {
                r.failure = SHARE_FAIL_NO_LINK;
                if (r.error == null) r.error = "响应不是有效 JSON";
            } else {
                r.texts = parseDeepSeekShareText(root);
                r.textLength = r.texts.length();
            }
        } catch (Exception e) {
            r.error = e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage());
            if (r.failure == null) r.failure = SHARE_FAIL_NO_LINK;
        } finally {
            if (c != null) c.disconnect();
        }

        appendLog("DeepSeek 诊断：HTTP=" + (r.httpCode > 0 ? String.valueOf(r.httpCode) : "未获取")
                + "，biz_code=" + (r.bizCode == null ? "未返回" : String.valueOf(r.bizCode))
                + (r.apiCode == null ? "" : "，code=" + r.apiCode)
                + (r.bizMsg.isEmpty() ? "" : "，biz_msg=" + r.bizMsg)
                + (r.error == null ? "" : "，异常=" + r.error)
                + "，响应总长=" + r.bodyLength + "字符"
                + "，解析文本=" + r.textLength + "字符"
                + "，前500字预览=" + (r.bodyHead.isEmpty() ? "(空)" : r.bodyHead));
        return r;
    }

    /** 递归收集完整 JSON 中所有字符串值，供完整响应体兜底提取链接（不限于前 500 字） */
    private static String collectJsonStrings(String json) {
        try {
            StringBuilder sb = new StringBuilder();
            collectJsonStrings(new JSONObject(json), sb);
            return sb.toString();
        } catch (Exception e) {
            return json == null ? "" : json.replace("\\/", "/");
        }
    }

    private static void collectJsonStrings(Object node, StringBuilder out) {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            Iterator<String> it = obj.keys();
            while (it.hasNext()) {
                collectJsonStrings(obj.opt(it.next()), out);
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                collectJsonStrings(arr.opt(i), out);
            }
        } else if (node instanceof String) {
            out.append((String) node).append('\n');
        }
    }

    private static Integer readBizCode(JSONObject root) {
        if (root == null) return null;
        if (root.has("biz_code") && !root.isNull("biz_code"))
            return Integer.valueOf(root.optInt("biz_code"));
        JSONObject data = root.optJSONObject("data");
        if (data != null && data.has("biz_code") && !data.isNull("biz_code"))
            return Integer.valueOf(data.optInt("biz_code"));
        return null;
    }

    private static String readBizMsg(JSONObject root) {
        if (root == null) return "";
        String[] bizKeys = {"biz_msg", "bizMsg"};
        String[] msgKeys = {"msg", "message"};
        for (String k : bizKeys) {
            String v = root.optString(k, "");
            if (!v.isEmpty()) return v;
        }
        JSONObject data = root.optJSONObject("data");
        if (data != null) {
            for (String k : bizKeys) {
                String v = data.optString(k, "");
                if (!v.isEmpty()) return v;
            }
        }
        for (String k : msgKeys) {
            String v = root.optString(k, "");
            if (!v.isEmpty()) return v;
        }
        if (data != null) {
            for (String k : msgKeys) {
                String v = data.optString(k, "");
                if (!v.isEmpty()) return v;
            }
        }
        return "";
    }

    private static String head500(String body) {
        if (body == null) return "";
        String s = body.replace('\n', ' ').replace('\r', ' ').trim();
        return s.length() <= 500 ? s : s.substring(0, 500);
    }

    /** 优先尝试 data.biz_data.messages，再尝试 data.messages；遍历全部消息并记录诊断 */
    private String parseDeepSeekShareText(JSONObject root) {
        if (root == null) return "";
        JSONObject data = root.optJSONObject("data");
        if (data == null) {
            appendLog("DeepSeek 解析：data 为空，无法读取 messages");
            return "";
        }

        JSONArray messages = null;
        String path = "";
        JSONObject bizData = data.optJSONObject("biz_data");
        if (bizData != null) {
            JSONArray bizMsgs = bizData.optJSONArray("messages");
            if (bizMsgs != null && bizMsgs.length() > 0) {
                messages = bizMsgs;
                path = "data.biz_data.messages";
            }
        }
        if (messages == null) {
            JSONArray legacy = data.optJSONArray("messages");
            if (legacy != null && legacy.length() > 0) {
                messages = legacy;
                path = "data.messages";
            }
        }
        if (messages == null) {
            appendLog("DeepSeek 解析：data.biz_data.messages 与 data.messages 均不存在或为空");
            return "";
        }
        appendLog("DeepSeek 解析：消息来源=" + path + "，消息总数=" + messages.length());

        StringBuilder fromFragments = new StringBuilder();
        int reqCount = 0, respCount = 0, otherCount = 0, fragTextCount = 0;
        for (int i = 0; i < messages.length(); i++) {
            JSONObject msg = messages.optJSONObject(i);
            if (msg == null) {
                appendLog("DeepSeek 消息[" + i + "] 不是 JSON 对象");
                continue;
            }
            String role = msg.optString("role", "(无)");
            JSONArray fragments = msg.optJSONArray("fragments");
            if (fragments == null) {
                appendLog("DeepSeek 消息[" + i + "] role=" + role + " fragments=无");
                continue;
            }
            StringBuilder typeList = new StringBuilder();
            for (int j = 0; j < fragments.length(); j++) {
                JSONObject f = fragments.optJSONObject(j);
                if (typeList.length() > 0) typeList.append(",");
                if (f == null) {
                    typeList.append("(非对象)");
                    continue;
                }
                String type = f.optString("type", "");
                typeList.append(type.isEmpty() ? "(空)" : type);
                if ("REQUEST".equalsIgnoreCase(type)) {
                    reqCount++;
                } else if ("RESPONSE".equalsIgnoreCase(type)) {
                    respCount++;
                } else {
                    otherCount++;
                    continue;
                }
                String t = f.optString("content", "");
                if (t.isEmpty()) t = f.optString("text", "");
                if (!t.isEmpty()) {
                    fromFragments.append(t).append('\n');
                    fragTextCount++;
                }
            }
            appendLog("DeepSeek 消息[" + i + "] role=" + role + " fragments类型=[" + typeList + "]");
        }

        if (fromFragments.length() > 0) {
            String result = fromFragments.toString();
            appendLog("DeepSeek 解析：片段文本拼接完成，REQUEST片段=" + reqCount
                    + "，RESPONSE片段=" + respCount + "，其他类型=" + otherCount
                    + "，有效文本片段=" + fragTextCount + "，文本长度=" + result.length()
                    + "，拼接文本前500字=" + head500(result));
            return result;
        }

        StringBuilder fromContent = new StringBuilder();
        for (int i = 0; i < messages.length(); i++) {
            JSONObject msg = messages.optJSONObject(i);
            if (msg == null) continue;
            String content = msg.optString("content", "");
            if (!content.isEmpty()) fromContent.append(content).append('\n');
        }
        String result = fromContent.toString();
        appendLog("DeepSeek 解析：无可用 REQUEST/RESPONSE 片段文本（REQUEST=" + reqCount
                + "，RESPONSE=" + respCount + "，其他类型=" + otherCount
                + "），回退 messages[].content，文本长度=" + result.length()
                + "，拼接文本前500字=" + head500(result));
        return result;
    }

    private List<String> extractShareDownloadLinks(String text) {
        List<String> rawUrls = new ArrayList<>();
        if (text != null) {
            Matcher m = SHARE_LINK_PATTERN.matcher(text);
            while (m.find()) rawUrls.add(m.group());
        }
        appendLog("DeepSeek 链接：待扫描文本长度=" + (text == null ? 0 : text.length())
                + "，正则匹配到 " + rawUrls.size() + " 个原始URL=" + rawUrls);

        LinkedHashSet<String> all = new LinkedHashSet<>();
        for (String raw : rawUrls) {
            String link = cleanUrl(raw);
            if (link.isEmpty()) {
                appendLog("DeepSeek 链接：过滤 " + raw + "，原因=清理尾部标点后为空");
                continue;
            }
            if (!link.equals(raw)) {
                appendLog("DeepSeek 链接：cleanUrl " + raw + " -> " + link);
            }
            if (isDeepSeekLink(link)) {
                appendLog("DeepSeek 链接：过滤 " + link + "，原因=DeepSeek 自身链接");
                continue;
            }
            if (!all.add(link)) {
                appendLog("DeepSeek 链接：过滤 " + link + "，原因=重复链接");
            }
        }

        List<String> preferred = new ArrayList<>();
        for (String link : all) {
            if (isPreferredDownloadLink(link)) preferred.add(link);
        }
        List<String> result;
        if (!preferred.isEmpty()) {
            for (String link : all) {
                if (!preferred.contains(link)) {
                    appendLog("DeepSeek 链接：过滤 " + link
                            + "，原因=非优先下载链接（已有 .apk/.zip/.exe/.msi/.dmg/.tar.gz 或 GitHub Releases 链接）");
                }
            }
            result = preferred;
        } else {
            result = new ArrayList<>(all);
        }
        appendLog("DeepSeek 链接：过滤后保留 " + result.size() + " 个=" + result);
        return result;
    }

    /** 统一清理 URL 尾部：中文标点、英文标点、Markdown 符号、% 与 &，循环直到末尾干净 */
    private static String cleanUrl(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        while (s.length() > 0) {
            char c = s.charAt(s.length() - 1);
            boolean trim = c == '。' || c == '，' || c == '、' || c == '；' || c == '：'
                    || c == '！' || c == '？' || c == '）' || c == '】' || c == '》'
                    || c == '」' || c == '』' || c == '”' || c == '’'
                    || c == ')' || c == ']' || c == '}' || c == '>'
                    || c == '"' || c == '\'' || c == '`' || c == '*'
                    || c == '.' || c == ',' || c == ';' || c == '!' || c == '?'
                    || c == '%' || c == '&';
            if (!trim) break;
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static boolean isDeepSeekLink(String url) {
        try {
            String host = Uri.parse(url).getHost();
            if (host != null && lower(host).contains("deepseek.com")) return true;
        } catch (Exception ignored) {}
        return lower(url).contains("deepseek.com/");
    }

    private static boolean isPreferredDownloadLink(String url) {
        String l = lower(url);
        if (l.contains(".apk") || l.contains(".zip") || l.contains(".exe")
                || l.contains(".msi") || l.contains(".dmg") || l.contains(".tar.gz")) return true;
        return l.contains("github.com/") && l.contains("/releases/");
    }

    private static String extractNonDeepSeekUrl(String text) {
        if (text == null) return null;
        Matcher m = SHARE_LINK_PATTERN.matcher(text);
        while (m.find()) {
            String link = cleanUrl(m.group());
            if (!link.isEmpty() && !isDeepSeekLink(link)) return link;
        }
        return null;
    }

    private void showShareLinks(final List<String> links) {
        if (isFinishing() || isDestroyed()) return;
        if (links.size() == 1) {
            urlInput.setText(links.get(0));
            autoFilledInput = null;
            appendLog("已从 DeepSeek 分享提取到下载链接，开始解析");
            toast("已提取下载链接，正在解析");
            startParse();
            return;
        }
        final boolean[] checked = new boolean[links.size()];
        for (int i = 0; i < checked.length; i++) checked[i] = true;
        new AlertDialog.Builder(this)
                .setTitle("选择要解析的链接（共 " + links.size() + " 个）")
                .setMultiChoiceItems(links.toArray(new String[0]), checked,
                        new DialogInterface.OnMultiChoiceClickListener() {
                            @Override public void onClick(DialogInterface dialog, int which, boolean isChecked) {
                                checked[which] = isChecked;
                            }
                        })
                .setPositiveButton("解析所选", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        StringBuilder sb = new StringBuilder();
                        for (int i = 0; i < links.size(); i++) {
                            if (!checked[i]) continue;
                            if (sb.length() > 0) sb.append('\n');
                            sb.append(links.get(i));
                        }
                        if (sb.length() == 0) {
                            toast("请至少勾选一个链接");
                            return;
                        }
                        urlInput.setText(sb.toString());
                        autoFilledInput = null;
                        appendLog("已从 DeepSeek 分享提取到 " + links.size() + " 个链接，开始解析所选");
                        startParse();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static String extractUrl(String text) {
        Matcher m = SHARE_LINK_PATTERN.matcher(text);
        return m.find() ? cleanUrl(m.group()) : null;
    }

    @Override
    public void onBackPressed() {
        if (currentTab != 0) { switchTab(0); return; }   // 非首页先回首页
        if (downloading) {
            moveTaskToBack(true);
            toast("下载在后台继续，通知栏可看进度");
        } else {
            super.onBackPressed();
        }
    }

    private int dp(int v) {
        return (int) (getResources().getDisplayMetrics().density * v + 0.5f);
    }

    // ---------------- 界面 ----------------

    private GradientDrawable roundRect(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp((int) radiusDp));
        return d;
    }

    private GradientDrawable gradient(int c1, int c2, float radiusDp) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{c1, c2});
        d.setCornerRadius(dp((int) radiusDp));
        return d;
    }

    private GradientDrawable roundRectStroke(int fill, int stroke, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setStroke(dp(1), stroke);
        d.setCornerRadius(dp((int) radiusDp));
        return d;
    }

    /** 卡片背景：深底 + 分区色淡晕染渐变，让各卡片有层次又不刺眼 */
    private GradientDrawable cardBackground(int zone) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.BR_TL,
                new int[]{blend(COL_CARD, zone, 0.10f), COL_CARD});
        d.setCornerRadius(dp(18));
        return d;
    }

    private LinearLayout newCard(String sectionTitle) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int zone = ZONE_COLORS[cardZoneSeq % ZONE_COLORS.length];
        cardZoneSeq++;
        card.setBackground(cardBackground(zone));
        card.setElevation(dp(2));
        card.setPadding(dp(16), dp(14), dp(16), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        card.setLayoutParams(lp);
        if (sectionTitle != null) {
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setPadding(0, 0, 0, dp(10));
            View bar = new View(this);
            bar.setBackground(roundRect(zone, 2));
            head.addView(bar, new LinearLayout.LayoutParams(dp(4), dp(16)));
            TextView t = new TextView(this);
            t.setText(sectionTitle);
            t.setTextSize(15);
            t.setTypeface(null, Typeface.BOLD);
            t.setTextColor(TEXT_MAIN);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.leftMargin = dp(8);
            head.addView(t, tlp);
            card.addView(head);
        }
        return card;
    }

    private Button primaryButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(15);
        b.setTypeface(null, Typeface.BOLD);
        b.setBackground(pressable(gradient(BLUE, DARK_BLUE, 26),
                gradient(DARK_BLUE, Color.parseColor("#1D5FCF"), 26)));
        b.setStateListAnimator(null);
        b.setAllCaps(false);
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        return b;
    }

    private Button plainButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(COL_ACCENT);
        b.setTextSize(13);
        b.setBackground(pressable(roundRect(COL_BTN2_BG, 26), roundRect(COL_BTN2_PRESSED, 26)));
        b.setStateListAnimator(null);
        b.setAllCaps(false);
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        return b;
    }

    /** 危险按钮：红字浅红底，与普通次按钮区分层级 */
    private Button dangerButton(String text) {
        Button b = plainButton(text);
        b.setTextColor(COL_DANGER_TEXT);
        b.setBackground(pressable(roundRect(COL_DANGER_BG, 26), roundRect(COL_DANGER_PRESSED, 26)));
        return b;
    }

    private void buildUi() {
        resolveThemeColors();
        cardZoneSeq = 0;
        rootFrame = new FrameLayout(this);
        rootFrame.setBackgroundColor(COL_BG);
        // 全屏绘制后把状态栏/导航栏/输入法高度转成 padding：背景铺满，内容不被遮挡
        rootFrame.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int top, bottom;
                if (Build.VERSION.SDK_INT >= 30) {
                    top = insets.getInsets(WindowInsets.Type.statusBars()).top;
                    bottom = Math.max(insets.getInsets(WindowInsets.Type.navigationBars()).bottom,
                            insets.getInsets(WindowInsets.Type.ime()).bottom);
                } else {
                    top = insets.getSystemWindowInsetTop();
                    bottom = 0;
                }
                rootFrame.setPadding(0, top, 0, bottom);
                return insets;
            }
        });

        FrameLayout content = new FrameLayout(this);

        // ================= 首页：下载管理 =================
        rootScroll = new GestureScrollView(this);
        rootScroll.setFillViewport(true);
        rootScroll.setClipToPadding(false);
        LinearLayout home = new LinearLayout(this);
        home.setOrientation(LinearLayout.VERTICAL);
        home.setPadding(dp(14), dp(12), dp(14), dp(24));
        home.setBackgroundColor(COL_BG);

        // 标题栏：闪电图标 + 标题 + ↻ 手动检查更新 + 头像（进设置）
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(2), dp(2), dp(2), dp(10));
        TextView bolt = new TextView(this);
        bolt.setText("⚡");
        bolt.setTextSize(18);
        bolt.setGravity(Gravity.CENTER);
        GradientDrawable boltBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{GRAD_A, GRAD_B});
        boltBg.setCornerRadius(dp(12));
        bolt.setBackground(boltBg);
        header.addView(bolt, new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("闪载");
        title.setTextSize(20);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(Color.WHITE);
        titleCol.addView(title);
        TextView subtitle = new TextView(this);
        subtitle.setText("多线程下载 · 断点续传");
        subtitle.setTextSize(11);
        subtitle.setTextColor(TEXT_SUB);
        titleCol.addView(subtitle);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(10);
        header.addView(titleCol, tlp);
        refreshBtn = new TextView(this);
        refreshBtn.setText("↻");
        refreshBtn.setTextSize(18);
        refreshBtn.setTypeface(null, Typeface.BOLD);
        refreshBtn.setTextColor(COL_ACCENT);
        refreshBtn.setGravity(Gravity.CENTER);
        refreshBtn.setBackground(pressable(roundRect(COL_CARD, 12), roundRect(COL_BTN2_PRESSED, 12)));
        refreshBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { checkUpdateNow(true); }
        });
        header.addView(refreshBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));
        ImageView avatar = new ImageView(this);
        avatar.setImageResource(R.drawable.shanzai_avatar);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatar.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { switchTab(2); }
        });
        LinearLayout.LayoutParams avlp = new LinearLayout.LayoutParams(dp(40), dp(40));
        avlp.leftMargin = dp(8);
        header.addView(avatar, avlp);
        home.addView(header);

        // 搜索框：过滤候选文件
        LinearLayout searchBox = new LinearLayout(this);
        searchBox.setOrientation(LinearLayout.HORIZONTAL);
        searchBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBox.setBackground(roundRect(COL_CARD, 22));
        searchBox.setPadding(dp(14), dp(6), dp(14), dp(6));
        TextView searchIcon = new TextView(this);
        searchIcon.setText("🔍");
        searchIcon.setTextSize(13);
        searchIcon.setTextColor(COL_HINT);
        searchBox.addView(searchIcon);
        homeSearch = new EditText(this);
        homeSearch.setHint("搜索候选文件…");
        homeSearch.setTextSize(13);
        homeSearch.setSingleLine(true);
        homeSearch.setTextColor(TEXT_MAIN);
        homeSearch.setHintTextColor(COL_HINT);
        homeSearch.setBackgroundColor(Color.TRANSPARENT);
        homeSearch.setPadding(dp(8), 0, 0, 0);
        homeSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a2, int b2, int c2) {}
            @Override public void onTextChanged(CharSequence c, int a2, int b2, int c2) {}
            @Override public void afterTextChanged(android.text.Editable e2) { applyCandidateFilter(); }
        });
        searchBox.addView(homeSearch, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sblp.topMargin = dp(4);
        home.addView(searchBox, sblp);

        // ① 输入链接
        LinearLayout card1 = newCard("① 输入链接（支持多行批量）");
        urlInput = new EditText(this);
        urlInput.setHint("粘贴网页链接，如 https://github.com/用户/仓库/releases\n多个直链可每行一个");
        urlInput.setTextSize(13);
        urlInput.setSingleLine(false);
        urlInput.setMaxLines(3);
        urlInput.setTextColor(TEXT_MAIN);
        urlInput.setHintTextColor(COL_HINT);
        urlInput.setBackground(roundRectStroke(COL_INPUT_BG, COL_INPUT_STROKE, 12));
        urlInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        card1.addView(urlInput);
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setPadding(0, dp(8), 0, 0);
        parseBtn = primaryButton("解析链接");
        parseBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startParse(); }
        });
        row1.addView(parseBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f));
        pasteBtn = plainButton("粘贴");
        pasteBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pasteFromClipboard(); }
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        plp.leftMargin = dp(8);
        row1.addView(pasteBtn, plp);
        card1.addView(row1);
        home.addView(card1);

        // ② 选择文件
        LinearLayout card2 = newCard("② 选择文件");
        LinearLayout selRow = new LinearLayout(this);
        selRow.setOrientation(LinearLayout.HORIZONTAL);
        selRow.setGravity(Gravity.CENTER_VERTICAL);
        selectedCountText = new TextView(this);
        selectedCountText.setText("0/0 已选");
        selectedCountText.setTextSize(12);
        selectedCountText.setTextColor(TEXT_SUB);
        selRow.addView(selectedCountText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        selectAllBtn = plainButton("全选/全不选");
        selectAllBtn.setTextSize(12);
        selectAllBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean allChecked = true;
                for (CheckBox c : checkBoxes) if (!c.isChecked()) { allChecked = false; break; }
                for (CheckBox c : checkBoxes) c.setChecked(!allChecked);
                updateSelectedCount();
            }
        });
        selRow.addView(selectAllBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card2.addView(selRow);
        resultList = new LinearLayout(this);
        resultList.setOrientation(LinearLayout.VERTICAL);
        resultList.setPadding(0, dp(6), 0, 0);
        card2.addView(resultList);
        TextView emptyHint = new TextView(this);
        emptyHint.setText("解析后这里会列出可下载的文件");
        emptyHint.setTextSize(12);
        emptyHint.setTextColor(TEXT_SUB);
        resultList.addView(emptyHint);
        home.addView(card2);

        // ③ 下载：大号渐变百分比 + 渐变进度条 + 状态 + 速度曲线 + 分块进度 + 圆钮 + 日志
        LinearLayout card3 = newCard("③ 下载");
        progressPct = new TextView(this);
        progressPct.setText("0%");
        progressPct.setTextSize(52);
        progressPct.setTypeface(null, Typeface.BOLD);
        card3.addView(progressPct);
        applyPercentGradient();

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(1000);
        progressBar.setProgressDrawable(gradientProgressBarDrawable());
        progressBar.setPadding(0, dp(8), 0, 0);
        card3.addView(progressBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(14)));

        statusText = new TextView(this);
        statusText.setText("就绪");
        statusText.setTextSize(13);
        statusText.setTextColor(COL_ACCENT);
        statusText.setPadding(0, dp(6), 0, 0);
        card3.addView(statusText);

        speedChart = new SpeedChartView(this);
        LinearLayout.LayoutParams sclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(70));
        sclp.topMargin = dp(8);
        card3.addView(speedChart, sclp);

        chunkCard = new LinearLayout(this);
        chunkCard.setOrientation(LinearLayout.VERTICAL);
        chunkCard.setBackground(roundRect(COL_CARD, 12));
        chunkCard.setPadding(dp(12), dp(10), dp(12), dp(10));
        chunkCard.setVisibility(View.GONE);
        TextView chunkTitle = new TextView(this);
        chunkTitle.setText("分块进度（多线程）");
        chunkTitle.setTextSize(11);
        chunkTitle.setTextColor(TEXT_SUB);
        chunkCard.addView(chunkTitle);
        chunkBars = new LinearLayout(this);
        chunkBars.setOrientation(LinearLayout.VERTICAL);
        chunkCard.addView(chunkBars);
        LinearLayout.LayoutParams cclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cclp.topMargin = dp(10);
        card3.addView(chunkCard, cclp);

        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        row3.setGravity(Gravity.CENTER_HORIZONTAL);
        row3.setPadding(0, dp(14), 0, 0);
        downloadBtn = roundControl("▶", true);
        downloadBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startDownload(); }
        });
        row3.addView(downloadBtn, new LinearLayout.LayoutParams(dp(64), dp(64)));
        pauseBtn = roundControl("‖", false);
        pauseBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (downloading) { doPause(); } else { doResume(); }
            }
        });
        LinearLayout.LayoutParams pslp = new LinearLayout.LayoutParams(dp(52), dp(52));
        pslp.leftMargin = dp(18);
        row3.addView(pauseBtn, pslp);
        cancelBtn = roundControl("✕", false);
        cancelBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doCancel(); }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(52), dp(52));
        clp.leftMargin = dp(18);
        row3.addView(cancelBtn, clp);
        card3.addView(row3);

        retryFailedBtn = plainButton("重试失败项");
        retryFailedBtn.setTextSize(12);
        retryFailedBtn.setVisibility(View.GONE);
        retryFailedBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { retryFailed(); }
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(6);
        card3.addView(retryFailedBtn, rlp);

        logText = new TextView(this);
        logText.setTextSize(11);
        logText.setTextColor(COL_LOG_TEXT);
        logText.setBackground(roundRect(COL_LOG_BG, 10));
        logText.setPadding(dp(10), dp(8), dp(10), dp(8));
        logText.setTextIsSelectable(true);
        logText.setMaxHeight(dp(96));
        logText.setMovementMethod(new android.text.method.ScrollingMovementMethod());
        logText.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (logExpanded) { logText.setMaxHeight(dp(96)); logExpanded = false; }
                else { logText.setMaxHeight(dp(420)); logExpanded = true; }
            }
        });
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.topMargin = dp(10);
        card3.addView(logText, llp);
        TextView logHint = new TextView(this);
        logHint.setText("运行日志（默认收起，点日志区展开/收起）");
        logHint.setTextSize(10);
        logHint.setTextColor(TEXT_SUB);
        card3.addView(logHint);
        home.addView(card3);

        // 任务队列卡：每任务一行（图标 + 名称/状态 + 环形进度）
        LinearLayout cardQ = newCard("任务队列");
        taskListContainer = new LinearLayout(this);
        taskListContainer.setOrientation(LinearLayout.VERTICAL);
        cardQ.addView(taskListContainer);
        home.addView(cardQ);

        rootScroll.addView(home, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        pageHome = rootScroll;

        // ================= 订阅更新页 =================
        pageUpdates = new ScrollView(this);
        pageUpdates.setFillViewport(true);
        LinearLayout upd = new LinearLayout(this);
        upd.setOrientation(LinearLayout.VERTICAL);
        upd.setPadding(dp(14), dp(12), dp(14), dp(24));
        upd.setBackgroundColor(COL_BG);
        LinearLayout updHead = new LinearLayout(this);
        updHead.setOrientation(LinearLayout.HORIZONTAL);
        updHead.setGravity(Gravity.CENTER_VERTICAL);
        updHead.setPadding(dp(2), dp(4), dp(2), dp(10));
        TextView updTitle = new TextView(this);
        updTitle.setText("订阅更新");
        updTitle.setTextSize(22);
        updTitle.setTypeface(null, Typeface.BOLD);
        updTitle.setTextColor(Color.WHITE);
        updHead.addView(updTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView manageBtn = new TextView(this);
        manageBtn.setText("管理");
        manageBtn.setTextSize(14);
        manageBtn.setTextColor(COL_ACCENT);
        manageBtn.setPadding(dp(8), dp(8), dp(4), dp(8));
        manageBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSubDialog(null); }
        });
        updHead.addView(manageBtn);
        upd.addView(updHead);

        LinearLayout promo = new LinearLayout(this);
        promo.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable promoBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF182238, 0xFF0F1626});
        promoBg.setCornerRadius(dp(16));
        promo.setBackground(promoBg);
        promo.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout promoHead = new LinearLayout(this);
        promoHead.setOrientation(LinearLayout.HORIZONTAL);
        promoHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView promoIcon = new TextView(this);
        promoIcon.setText("⬆");
        promoIcon.setTextSize(15);
        promoIcon.setGravity(Gravity.CENTER);
        GradientDrawable pibg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{GRAD_A, GRAD_B});
        pibg.setCornerRadius(dp(10));
        promoIcon.setBackground(pibg);
        promoHead.addView(promoIcon, new LinearLayout.LayoutParams(dp(38), dp(38)));
        TextView promoTitle = new TextView(this);
        promoTitle.setText("让工具保持最新");
        promoTitle.setTextSize(15);
        promoTitle.setTypeface(null, Typeface.BOLD);
        promoTitle.setTextColor(TEXT_MAIN);
        LinearLayout.LayoutParams ptlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ptlp.leftMargin = dp(12);
        promoHead.addView(promoTitle, ptlp);
        promo.addView(promoHead);
        TextView promoSub = new TextView(this);
        promoSub.setText("自动跟踪 MAA / 终末地 ok-ef / DSH-Go / DSHA 的新版本，发现即保存到下载目录");
        promoSub.setTextSize(12);
        promoSub.setTextColor(TEXT_SUB);
        promoSub.setPadding(0, dp(8), 0, dp(12));
        promo.addView(promoSub);
        Button subCheckBtn = primaryButton("全部检查");
        subCheckBtn.setTextSize(14);
        subCheckBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { runSubscriptionChecks(true); }
        });
        promo.addView(subCheckBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        Button restorePresetBtn = plainButton("恢复默认预置订阅");
        restorePresetBtn.setTextSize(13);
        restorePresetBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { restorePresetSubscriptions(); }
        });
        LinearLayout.LayoutParams rpbp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        rpbp.topMargin = dp(8);
        promo.addView(restorePresetBtn, rpbp);
        upd.addView(promo);

        // 轮播指示点（参考设计装饰）
        LinearLayout dots = new LinearLayout(this);
        dots.setOrientation(LinearLayout.HORIZONTAL);
        dots.setGravity(Gravity.CENTER_HORIZONTAL);
        dots.setPadding(0, dp(10), 0, dp(2));
        for (int i = 0; i < 3; i++) {
            View dot = new View(this);
            GradientDrawable dg = new GradientDrawable();
            dg.setColor(i == 0 ? COL_ACCENT : COL_TRACK);
            dg.setCornerRadius(dp(3));
            dot.setBackground(dg);
            LinearLayout.LayoutParams dlp2 = new LinearLayout.LayoutParams(i == 0 ? dp(16) : dp(6), dp(6));
            dlp2.leftMargin = dp(4);
            dlp2.rightMargin = dp(4);
            dots.addView(dot, dlp2);
        }
        upd.addView(dots);

        subQueueText = new TextView(this);
        subQueueText.setTextSize(11);
        subQueueText.setTextColor(TEXT_SUB);
        subQueueText.setPadding(0, dp(8), 0, dp(2));
        upd.addView(subQueueText);
        subListContainer = new LinearLayout(this);
        subListContainer.setOrientation(LinearLayout.VERTICAL);
        subListContainer.setPadding(0, dp(6), 0, 0);
        upd.addView(subListContainer);
        subLastDownloadText = new TextView(this);
        subLastDownloadText.setTextSize(11);
        subLastDownloadText.setTextColor(TEXT_SUB);
        subLastDownloadText.setPadding(0, dp(8), 0, 0);
        upd.addView(subLastDownloadText);
        pageUpdates.addView(upd, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ================= 设置页 =================
        pageSettings = new ScrollView(this);
        pageSettings.setFillViewport(true);
        LinearLayout setRoot = new LinearLayout(this);
        setRoot.setOrientation(LinearLayout.VERTICAL);
        setRoot.setPadding(dp(14), dp(12), dp(14), dp(24));
        setRoot.setBackgroundColor(COL_BG);

        // 品牌区：头像 + 闪载 + 版本
        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.HORIZONTAL);
        brand.setGravity(Gravity.CENTER_VERTICAL);
        brand.setPadding(dp(2), dp(4), dp(2), dp(12));
        ImageView mascot = new ImageView(this);
        mascot.setImageResource(R.drawable.shanzai_avatar);
        mascot.setScaleType(ImageView.ScaleType.CENTER_CROP);
        brand.addView(mascot, new LinearLayout.LayoutParams(dp(52), dp(52)));
        LinearLayout brandCol = new LinearLayout(this);
        brandCol.setOrientation(LinearLayout.VERTICAL);
        TextView brandName = new TextView(this);
        brandName.setText("闪载");
        brandName.setTextSize(19);
        brandName.setTypeface(null, Typeface.BOLD);
        brandName.setTextColor(Color.WHITE);
        brandCol.addView(brandName);
        TextView brandVer = new TextView(this);
        brandVer.setText(currentVersionName() + " (versionCode " + currentVersionCode() + ") · 多线程下载器");
        brandVer.setTextSize(11);
        brandVer.setTextColor(TEXT_SUB);
        brandCol.addView(brandVer);
        LinearLayout.LayoutParams bclp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bclp.leftMargin = dp(12);
        brand.addView(brandCol, bclp);
        setRoot.addView(brand);

        // 分组 0：显示哪些设置项
        LinearLayout dCard0 = newCard("显示哪些设置项");
        TextView showHint = new TextView(this);
        showHint.setText("取消勾选即可隐藏对应设置项；随时回来重新打开，立即生效。");
        showHint.setTextSize(11);
        showHint.setTextColor(TEXT_SUB);
        showHint.setPadding(0, 0, 0, dp(6));
        dCard0.addView(showHint);
        addShowToggle(dCard0, "线程数", "show_threads");
        addShowToggle(dCard0, "限速", "show_limit");
        addShowToggle(dCard0, "仅 WiFi 下载", "show_wifi");
        addShowToggle(dCard0, "镜像加速", "show_mirror");
        addShowToggle(dCard0, "悬浮球入口", "show_float");
        addShowToggle(dCard0, "通知栏常驻入口", "show_notify");
        addShowToggle(dCard0, "自动更新开关", "show_auto_update");
        addShowToggle(dCard0, "立即检查更新按钮", "show_check_update");
        addShowToggle(dCard0, "导出日志按钮", "show_export_log");
        setRoot.addView(dCard0);

        // 分组 1：下载参数
        LinearLayout dCard1 = newCard("下载参数");
        LinearLayout rowThreads = new LinearLayout(this);
        rowThreads.setOrientation(LinearLayout.HORIZONTAL);
        rowThreads.setGravity(Gravity.CENTER_VERTICAL);
        TextView tv = new TextView(this);
        tv.setText("线程");
        tv.setTextSize(13);
        tv.setTextColor(TEXT_MAIN);
        rowThreads.addView(tv);
        threadSpinner = new Spinner(this);
        threadSpinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item,
                new String[]{"1", "2", "4", "8", "16", "32"}));
        threadSpinner.setSelection(3);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(72), ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = dp(4);
        rowThreads.addView(threadSpinner, slp);
        rowThreads.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dCard1.addView(rowThreads);
        this.rowThreads = rowThreads;

        autoThreadsCheck = new Switch(this);
        tintSwitch(autoThreadsCheck);
        autoThreadsCheck.setText("自适应线程（按实测网速自动定线程数，小文件单流）");
        autoThreadsCheck.setTextSize(12);
        autoThreadsCheck.setTextColor(COL_CHECK_TEXT);
        autoThreadsCheck.setPadding(0, dp(4), 0, 0);
        autoThreadsCheck.setChecked(prefs().getBoolean("auto_threads", true));
        autoThreadsCheck.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs().edit().putBoolean("auto_threads", autoThreadsCheck.isChecked()).apply();
            }
        });
        dCard1.addView(autoThreadsCheck);

        LinearLayout rowLimit = new LinearLayout(this);
        rowLimit.setOrientation(LinearLayout.HORIZONTAL);
        rowLimit.setGravity(Gravity.CENTER_VERTICAL);
        TextView tv2 = new TextView(this);
        tv2.setText("限速");
        tv2.setTextSize(13);
        tv2.setTextColor(TEXT_MAIN);
        rowLimit.addView(tv2);
        limitSpinner = new Spinner(this);
        limitSpinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item,
                new String[]{"不限", "512KB/s", "1MB/s", "2MB/s", "5MB/s"}));
        limitSpinner.setSelection(0);
        rowLimit.addView(limitSpinner, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        rowLimit.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dCard1.addView(rowLimit);
        this.rowLimit = rowLimit;

        wifiCheck = new Switch(this);
        tintSwitch(wifiCheck);
        wifiCheck.setText("仅 WiFi 下载");
        wifiCheck.setTextSize(12);
        wifiCheck.setTextColor(COL_CHECK_TEXT);
        dCard1.addView(wifiCheck);

        autoMirrorCheck = new Switch(this);
        tintSwitch(autoMirrorCheck);
        autoMirrorCheck.setText("自动镜像测速（未开手动镜像时，自动选最快通道）");
        autoMirrorCheck.setTextSize(12);
        autoMirrorCheck.setTextColor(COL_CHECK_TEXT);
        autoMirrorCheck.setPadding(0, dp(4), 0, 0);
        autoMirrorCheck.setChecked(prefs().getBoolean("auto_mirror", true));
        autoMirrorCheck.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs().edit().putBoolean("auto_mirror", autoMirrorCheck.isChecked()).apply();
            }
        });
        dCard1.addView(autoMirrorCheck);

        mirrorCheck = new Switch(this);
        tintSwitch(mirrorCheck);
        mirrorCheck.setText("手动镜像加速（自定前缀，优先于自动测速）");
        mirrorCheck.setTextSize(12);
        mirrorCheck.setTextColor(COL_CHECK_TEXT);
        dCard1.addView(mirrorCheck);
        mirrorInput = new EditText(this);
        mirrorInput.setText("https://ghfast.top/");
        mirrorInput.setTextSize(12);
        mirrorInput.setSingleLine(true);
        mirrorInput.setTextColor(TEXT_MAIN);
        mirrorInput.setBackground(roundRectStroke(COL_INPUT_BG, COL_INPUT_STROKE, 10));
        mirrorInput.setPadding(dp(10), dp(8), dp(10), dp(8));
        mirrorInput.setVisibility(View.GONE);
        dCard1.addView(mirrorInput);
        mirrorCheck.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs().edit().putBoolean("mirror_on", mirrorCheck.isChecked()).apply();
                applyRowVisibility();
            }
        });
        mirrorCheck.setChecked(prefs().getBoolean("mirror_on", false));
        String savedPrefix = prefs().getString("mirror_prefix", null);
        if (savedPrefix != null && !savedPrefix.isEmpty()) mirrorInput.setText(savedPrefix);
        mirrorInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a2, int b2, int c2) {}
            @Override public void onTextChanged(CharSequence c, int a2, int b2, int c2) {}
            @Override public void afterTextChanged(android.text.Editable e2) {
                prefs().edit().putString("mirror_prefix", e2.toString()).apply();
            }
        });
        setRoot.addView(dCard1);

        // 分组 2：快捷入口
        LinearLayout dCard2 = newCard("快捷入口");
        Button shortcutBtn = plainButton("创建桌面快捷方式");
        shortcutBtn.setTextSize(12);
        shortcutBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { createShortcut(); }
        });
        dCard2.addView(shortcutBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        floatBallCheck = new Switch(this);
        tintSwitch(floatBallCheck);
        floatBallCheck.setText("悬浮球入口（其他应用上方的小球，点一下回到闪载）");
        floatBallCheck.setTextSize(12);
        floatBallCheck.setTextColor(COL_CHECK_TEXT);
        floatBallCheck.setPadding(0, dp(6), 0, 0);
        floatBallCheck.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleFloatBall(floatBallCheck.isChecked()); }
        });
        dCard2.addView(floatBallCheck);
        notifyEntryCheck = new Switch(this);
        tintSwitch(notifyEntryCheck);
        notifyEntryCheck.setText("通知栏常驻入口（下拉通知点一下进入闪载）");
        notifyEntryCheck.setTextSize(12);
        notifyEntryCheck.setTextColor(COL_CHECK_TEXT);
        notifyEntryCheck.setPadding(0, dp(6), 0, 0);
        notifyEntryCheck.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleNotifyEntry(notifyEntryCheck.isChecked()); }
        });
        dCard2.addView(notifyEntryCheck);
        setRoot.addView(dCard2);

        // 分组 3：下载历史
        LinearLayout dCard3 = newCard("下载历史");
        historyList = new LinearLayout(this);
        historyList.setOrientation(LinearLayout.VERTICAL);
        dCard3.addView(historyList);
        clearHistoryBtn = dangerButton("清空历史");
        clearHistoryBtn.setTextSize(12);
        clearHistoryBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { clearHistory(); }
        });
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(6);
        dCard3.addView(clearHistoryBtn, hlp);
        setRoot.addView(dCard3);

        // 分组 4：工具与关于
        LinearLayout dCard4 = newCard("工具与关于");
        exportLogBtn = plainButton("导出日志（反馈问题用）");
        exportLogBtn.setTextSize(12);
        exportLogBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { exportLog(); }
        });
        dCard4.addView(exportLogBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        autoUpdateCheck = new Switch(this);
        tintSwitch(autoUpdateCheck);
        autoUpdateCheck.setText("每次启动自动检查并下载新版本（GitHub 仓库最新 Release 的 APK）");
        autoUpdateCheck.setTextSize(12);
        autoUpdateCheck.setTextColor(COL_CHECK_TEXT);
        autoUpdateCheck.setPadding(0, dp(6), 0, 0);
        autoUpdateCheck.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs().edit().putBoolean("auto_update", autoUpdateCheck.isChecked()).apply();
                if (autoUpdateCheck.isChecked()) {
                    prefs().edit().remove("update_bad_asset").apply();
                }
                appendLog("自动更新已" + (autoUpdateCheck.isChecked() ? "开启" : "关闭"));
            }
        });
        dCard4.addView(autoUpdateCheck);
        checkUpdateBtn = plainButton("立即检查更新");
        checkUpdateBtn.setTextSize(12);
        checkUpdateBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { checkUpdateNow(true); }
        });
        dCard4.addView(checkUpdateBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView shareHint = new TextView(this);
        shareHint.setText("分享入口：在浏览器中选中链接 →「分享」→ 选择「闪载」，即可带链接直接进入。");
        shareHint.setTextSize(11);
        shareHint.setTextColor(TEXT_SUB);
        shareHint.setPadding(0, dp(6), 0, 0);
        dCard4.addView(shareHint);
        setRoot.addView(dCard4);
        pageSettings.addView(setRoot, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ================= 组装：内容区 + 底部导航 + FAB =================
        content.addView(pageHome, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(pageUpdates, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(pageSettings, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams cntlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        cntlp.bottomMargin = dp(64);
        rootFrame.addView(content, cntlp);
        rootFrame.addView(buildBottomNav(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(64), Gravity.BOTTOM));

        // 右下角悬浮 ＋：回到输入框开始新下载
        TextView fab = new TextView(this);
        fab.setText("＋");
        fab.setTextSize(26);
        fab.setTextColor(Color.WHITE);
        fab.setGravity(Gravity.CENTER);
        fab.setElevation(dp(8));
        GradientDrawable fabBg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{GRAD_A, GRAD_B});
        fabBg.setShape(GradientDrawable.OVAL);
        GradientDrawable fabPressed = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF4A8CFF, 0xFF2E6AE0});
        fabPressed.setShape(GradientDrawable.OVAL);
        fab.setBackground(pressable(fabBg, fabPressed));
        fab.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                switchTab(0);
                rootScroll.smoothScrollTo(0, 0);
                urlInput.requestFocus();
                toast("输入或粘贴链接，点「解析链接」");
            }
        });
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(dp(56), dp(56));
        flp.gravity = Gravity.BOTTOM | Gravity.END;
        flp.bottomMargin = dp(80);
        flp.rightMargin = dp(16);
        rootFrame.addView(fab, flp);

        switchTab(0);
        applyRowVisibility();
        logExpanded = false;
    }

    // ---------------- 侧边栏（原生抽屉） ----------------



    /** 设置项显隐偏好：默认全部显示 */
    private boolean showPref(String key) { return prefs().getBoolean(key, true); }

    private void addShowToggle(LinearLayout parent, String label, final String key) {
        Switch cb = new Switch(this);
        tintSwitch(cb);
        cb.setText("显示：" + label);
        cb.setTextSize(12);
        cb.setTextColor(COL_CHECK_TEXT);
        cb.setChecked(showPref(key));
        cb.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean isChecked) {
                prefs().edit().putBoolean(key, isChecked).apply();
                applyRowVisibility();
                toast(label + (isChecked ? " 已显示" : " 已隐藏"));
            }
        });
        parent.addView(cb);
    }

    /** 按显示开关偏好统一应用各设置项可见性（镜像前缀额外跟随镜像开关状态） */
    private void applyRowVisibility() {
        wifiCheck.setVisibility(showPref("show_wifi") ? View.VISIBLE : View.GONE);
        mirrorCheck.setVisibility(showPref("show_mirror") ? View.VISIBLE : View.GONE);
        autoMirrorCheck.setVisibility(showPref("show_mirror") ? View.VISIBLE : View.GONE);
        mirrorInput.setVisibility((showPref("show_mirror") && mirrorCheck.isChecked()) ? View.VISIBLE : View.GONE);
        if (rowThreads != null) rowThreads.setVisibility(showPref("show_threads") ? View.VISIBLE : View.GONE);
        autoThreadsCheck.setVisibility(showPref("show_threads") ? View.VISIBLE : View.GONE);
        if (rowLimit != null) rowLimit.setVisibility(showPref("show_limit") ? View.VISIBLE : View.GONE);
        floatBallCheck.setVisibility(showPref("show_float") ? View.VISIBLE : View.GONE);
        notifyEntryCheck.setVisibility(showPref("show_notify") ? View.VISIBLE : View.GONE);
        autoUpdateCheck.setVisibility(showPref("show_auto_update") ? View.VISIBLE : View.GONE);
        if (checkUpdateBtn != null) checkUpdateBtn.setVisibility(showPref("show_check_update") ? View.VISIBLE : View.GONE);
        if (refreshBtn != null) refreshBtn.setVisibility(showPref("show_check_update") ? View.VISIBLE : View.GONE);
        if (exportLogBtn != null) exportLogBtn.setVisibility(showPref("show_export_log") ? View.VISIBLE : View.GONE);
    }

    /** 抽屉跟手拖动：关闭中向左拖 / 打开中向右拖统一处理；松手按位移过半决定开或关 */

    /** 主内容 ScrollView：左边缘横向右滑 → 滑入设置页（跟手简化为滑入动画） */
    private class GestureScrollView extends ScrollView {
        private float sx, sy;
        private boolean cand;
        GestureScrollView(Context c) { super(c); }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                sx = e.getX();
                sy = e.getY();
                cand = currentTab != 2 && sx < dp(24);
            } else if (a == MotionEvent.ACTION_MOVE && cand) {
                float dx = e.getX() - sx, dy = e.getY() - sy;
                if (dx > dp(24) && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                    cand = false;
                    showSettingsWithSlide();
                    return true;
                }
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                cand = false;
            }
            return super.onInterceptTouchEvent(e);
        }
    }

    // ---------------- 底部导航 / 搜索 / 任务队列 ----------------

    private void switchTab(int idx) {
        currentTab = idx;
        if (pageHome != null) pageHome.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        if (pageUpdates != null) pageUpdates.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        if (pageSettings != null) pageSettings.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
        for (int i = 0; i < tabIcons.size(); i++) {
            int c = (i == idx) ? COL_ACCENT : COL_HINT;
            tabIcons.get(i).setTextColor(c);
            tabTexts.get(i).setTextColor(c);
            if (i < tabItems.size()) {
                tabItems.get(i).setBackground(i == idx ? tabSelectedBg() : null);
            }
        }
        if (idx == 1) rebuildSubscriptions();
    }

    /** 左边缘右滑：滑入设置页（从左侧滑入动画） */
    private void showSettingsWithSlide() {
        if (currentTab == 2 || pageSettings == null) return;
        switchTab(2);
        pageSettings.setTranslationX(-pageSettings.getWidth());
        pageSettings.animate().translationX(0f).setDuration(240)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                .start();
    }

    /** 底部导航选中态：亮蓝淡渐变胶囊，替代原来只换文字颜色 */
    private GradientDrawable tabSelectedBg() {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{blend(COL_CARD, 0xFF5CB6FF, 0.20f),
                          blend(COL_CARD, 0xFFA88BFF, 0.12f)});
        d.setCornerRadius(dp(14));
        return d;
    }

    private View buildBottomNav() {
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(COL_CARD);
        nav.setElevation(dp(10));
        String[] icons = {"⌂", "⬇", "⚙"};
        String[] labels = {"首页", "订阅", "设置"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            ilp.leftMargin = dp(8);
            ilp.rightMargin = dp(8);
            ilp.topMargin = dp(6);
            ilp.bottomMargin = dp(6);
            item.setLayoutParams(ilp);
            TextView ic = new TextView(this);
            ic.setText(icons[i]);
            ic.setTextSize(19);
            ic.setGravity(Gravity.CENTER);
            TextView tx = new TextView(this);
            tx.setText(labels[i]);
            tx.setTextSize(11);
            tx.setGravity(Gravity.CENTER);
            item.addView(ic);
            item.addView(tx);
            item.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { switchTab(idx); }
            });
            tabIcons.add(ic);
            tabTexts.add(tx);
            tabItems.add(item);
            nav.addView(item);
        }
        return nav;
    }

    /** 搜索框按文件名过滤候选（隐藏项不参与下载） */
    private void applyCandidateFilter() {
        if (homeSearch == null || resultList == null) return;
        String q = homeSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
        for (int i = 0; i < resultList.getChildCount(); i++) {
            View v = resultList.getChildAt(i);
            if (!(v instanceof CheckBox)) continue;
            String name = ((CheckBox) v).getText().toString().toLowerCase(Locale.ROOT);
            v.setVisibility(q.isEmpty() || name.contains(q) ? View.VISIBLE : View.GONE);
        }
    }

    /** 任务队列卡重建（任务数变化或新会话开始时） */
    private void rebuildTaskRows() {
        if (taskListContainer == null) return;
        taskListContainer.removeAllViews();
        taskRings.clear();
        taskStates.clear();
        taskRowBuilt = tasks.size();
        if (tasks.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("暂无下载任务");
            empty.setTextSize(11);
            empty.setTextColor(TEXT_SUB);
            taskListContainer.addView(empty);
            return;
        }
        for (int i = 0; i < tasks.size(); i++) {
            Task t = tasks.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(7), 0, dp(7));
            TextView icon = new TextView(this);
            icon.setText("⬇");
            icon.setTextSize(13);
            icon.setGravity(Gravity.CENTER);
            GradientDrawable ibg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{GRAD_A, GRAD_B});
            ibg.setCornerRadius(dp(10));
            icon.setBackground(ibg);
            row.addView(icon, new LinearLayout.LayoutParams(dp(34), dp(34)));
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView nameT = new TextView(this);
            nameT.setText(t.name == null ? "未命名" : t.name);
            nameT.setTextSize(13);
            nameT.setTextColor(TEXT_MAIN);
            nameT.setSingleLine(true);
            nameT.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            col.addView(nameT);
            TextView stT = new TextView(this);
            stT.setText("等待中");
            stT.setTextSize(11);
            stT.setTextColor(TEXT_SUB);
            col.addView(stT);
            LinearLayout.LayoutParams colp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            colp.leftMargin = dp(10);
            row.addView(col, colp);
            RingProgressView ring = new RingProgressView(this);
            row.addView(ring, new LinearLayout.LayoutParams(dp(34), dp(34)));
            taskStates.add(stT);
            taskRings.add(ring);
            taskListContainer.addView(row);
        }
    }

    /** ticker 刷新任务行状态与环形进度 */
    private void updateTaskRows() {
        if (taskListContainer == null) return;
        if (taskRowBuilt != tasks.size()) rebuildTaskRows();
        for (int i = 0; i < tasks.size() && i < taskRings.size(); i++) {
            Task t = tasks.get(i);
            String st;
            float f = 0f;
            if (t.status == 1) { st = "已完成 · " + human(t.size); f = 1f; }
            else if (t.status == 3) { st = "已作废"; f = 0f; }
            else if (t.status == 2) { st = "失败，待重试"; f = t.size > 0 ? clamp01((float) t.downloaded() / t.size) : 0f; }
            else if (t.size > 0 && downloading && t.name != null && t.name.equals(currentFile)) {
                f = clamp01((float) t.downloaded() / t.size);
                st = "下载中 " + String.format(Locale.ROOT, "%.0f%%", f * 100);
            } else {
                f = t.size > 0 ? clamp01((float) t.downloaded() / t.size) : 0f;
                st = f > 0 ? "已暂停 " + String.format(Locale.ROOT, "%.0f%%", f * 100) : "等待中";
            }
            taskStates.get(i).setText(st);
            taskRings.get(i).setProgress(f);
            taskRings.get(i).setDone(t.status == 1);
        }
    }

    private static float clamp01(float v) { return v < 0f ? 0f : (v > 1f ? 1f : v); }

    /** 实时速度曲线（参考设计面积图）：保留最近 60 个采样点 */
    private class SpeedChartView extends View {
        private final List<Float> pts = new ArrayList<>();
        SpeedChartView(Context c) { super(c); }
        void addPoint(float v) {
            if (pts.size() >= 60) pts.remove(0);
            pts.add(v);
            invalidate();
        }
        void clear() { pts.clear(); invalidate(); }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            Paint base = new Paint(Paint.ANTI_ALIAS_FLAG);
            base.setColor(COL_TRACK);
            base.setStrokeWidth(dp(1));
            canvas.drawLine(0, h - dp(1), w, h - dp(1), base);
            int n = pts.size();
            if (n < 2) return;
            float max = 1f;
            for (int i = 0; i < n; i++) if (pts.get(i) > max) max = pts.get(i);
            Path line = new Path();
            Path area = new Path();
            float lastX = 0, lastY = 0;
            for (int i = 0; i < n; i++) {
                float x = w * i / (float) (n - 1);
                float y = h - dp(4) - (h - dp(12)) * (pts.get(i) / max);
                if (i == 0) { line.moveTo(x, y); area.moveTo(x, h); area.lineTo(x, y); }
                else { line.lineTo(x, y); area.lineTo(x, y); }
                lastX = x;
                lastY = y;
            }
            area.lineTo(w, h);
            area.close();
            Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            fill.setShader(new LinearGradient(0, 0, 0, h, 0x665CB6FF, 0x005CB6FF, Shader.TileMode.CLAMP));
            canvas.drawPath(area, fill);
            Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(dp(2));
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            stroke.setShader(new LinearGradient(0, 0, w, 0, GRAD_A, GRAD_B, Shader.TileMode.CLAMP));
            canvas.drawPath(line, stroke);
            Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
            dot.setColor(GRAD_A);
            canvas.drawCircle(lastX - dp(2), lastY, dp(3), dot);
        }
    }

    /** 任务环形进度（参考设计任务卡右侧圆环；完成时打勾） */
    private class RingProgressView extends View {
        private float p;
        private boolean done;
        RingProgressView(Context c) { super(c); }
        void setProgress(float v) { p = clamp01(v); invalidate(); }
        void setDone(boolean d) { done = d; invalidate(); }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float r = Math.min(w, h) / 2f - dp(3);
            float cx = w / 2f, cy = h / 2f;
            Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
            track.setStyle(Paint.Style.STROKE);
            track.setStrokeWidth(dp(3));
            track.setColor(COL_TRACK);
            canvas.drawCircle(cx, cy, r, track);
            if (done) {
                Paint ok = new Paint(Paint.ANTI_ALIAS_FLAG);
                ok.setStyle(Paint.Style.STROKE);
                ok.setStrokeWidth(dp(3));
                ok.setColor(0xFF6FE3A8);
                ok.setStrokeCap(Paint.Cap.ROUND);
                Path path = new Path();
                path.moveTo(cx - r * 0.45f, cy);
                path.lineTo(cx - r * 0.1f, cy + r * 0.35f);
                path.lineTo(cx + r * 0.5f, cy - r * 0.35f);
                canvas.drawPath(path, ok);
                return;
            }
            if (p <= 0f) return;
            Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
            arc.setStyle(Paint.Style.STROKE);
            arc.setStrokeWidth(dp(3));
            arc.setStrokeCap(Paint.Cap.ROUND);
            arc.setShader(new android.graphics.SweepGradient(cx, cy,
                    new int[]{GRAD_A, GRAD_B, GRAD_A}, null));
            canvas.drawArc(new android.graphics.RectF(cx - r, cy - r, cx + r, cy + r),
                    -90f, 360f * p, false, arc);
        }
    }

    private void updateSelectedCount() {
        if (selectedCountText == null) return;
        int sel = 0;
        for (CheckBox c : checkBoxes) if (c.isChecked()) sel++;
        selectedCountText.setText(sel + "/" + checkBoxes.size() + " 已选");
    }

    // ---------------- 快捷入口 ----------------

    private SharedPreferences prefs() { return getSharedPreferences("entry", MODE_PRIVATE); }

    private void createShortcut() {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                ShortcutManager sm = (ShortcutManager) getSystemService(Context.SHORTCUT_SERVICE);
                if (sm != null && sm.isRequestPinShortcutSupported()) {
                    Intent launch = new Intent(this, MainActivity.class)
                            .setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
                    ShortcutInfo si = new ShortcutInfo.Builder(this, "shanzai_launch")
                            .setShortLabel("闪载")
                            .setLongLabel("闪载 · 多线程下载器")
                            .setIcon(Icon.createWithResource(this, R.mipmap.ic_launcher))
                            .setIntent(launch)
                            .build();
                    sm.requestPinShortcut(si, null);
                    toast("已发送创建请求，请在桌面确认");
                } else {
                    toast("当前桌面不支持一键创建快捷方式，请在应用列表长按「闪载」拖到桌面");
                }
            } else {
                Intent i = new Intent("com.android.launcher.action.INSTALL_SHORTCUT");
                i.putExtra(Intent.EXTRA_SHORTCUT_NAME, "闪载");
                i.putExtra(Intent.EXTRA_SHORTCUT_ICON_RESOURCE,
                        Intent.ShortcutIconResource.fromContext(this, R.mipmap.ic_launcher));
                i.putExtra(Intent.EXTRA_SHORTCUT_INTENT,
                        new Intent(this, MainActivity.class).setAction(Intent.ACTION_MAIN));
                sendBroadcast(i);
                toast("已发送创建请求，请看桌面");
            }
            appendLog("桌面快捷方式：已请求创建");
        } catch (Exception e) {
            logThrowable("创建快捷方式失败", e);
            toast("创建快捷方式失败: " + e.getMessage());
        }
    }

    private boolean hasOverlayPermission() {
        if (Build.VERSION.SDK_INT >= 23) return Settings.canDrawOverlays(this);
        return true;
    }

    private void toggleFloatBall(boolean on) {
        if (on) {
            if (!hasOverlayPermission()) {
                floatBallCheck.setChecked(false);
                toast("请先允许「显示在其他应用上层」，授权后回来再勾选一次");
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                } catch (Exception e) { logThrowable("打开悬浮窗权限设置失败", e); }
                return;
            }
            startService(new Intent(this, FloatBallService.class));
            FloatBallService.setAppForeground(true);   // P2-1：开启瞬间不盖在当前页面
            prefs().edit().putBoolean("float", true).apply();
            appendLog("悬浮球入口已开启");
        } else {
            stopService(new Intent(this, FloatBallService.class));
            prefs().edit().putBoolean("float", false).apply();
            appendLog("悬浮球入口已关闭");
        }
    }

    private void toggleNotifyEntry(boolean on) {
        if (on && Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 3);
        }
        setEntryNotification(on);
        prefs().edit().putBoolean("notify", on).apply();
        appendLog(on ? "通知栏常驻入口已开启" : "通知栏常驻入口已关闭");
    }

    private void setEntryNotification(boolean on) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (!on) { nm.cancel(2); return; }
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel("shanzai_entry", "快捷入口",
                        NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getActivity(this, 1,
                    new Intent(this, MainActivity.class), flags);
            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, "shanzai_entry");
            else { b = new Notification.Builder(this); b.setPriority(Notification.PRIORITY_LOW); }
            b.setSmallIcon(android.R.drawable.stat_sys_download)
                    .setContentTitle("闪载")
                    .setContentText("点一下打开闪载 · 多线程下载器")
                    .setOngoing(true)
                    .setShowWhen(false)
                    .setContentIntent(pi);
            nm.notify(2, b.build());
        } catch (Exception e) {
            logThrowable("通知栏入口设置失败", e);
        }
    }

    private void restoreEntries() {
        autoUpdateCheck.setChecked(prefs().getBoolean("auto_update", true));
        if (prefs().getBoolean("notify", false)) {
            notifyEntryCheck.setChecked(true);
            setEntryNotification(true);
        }
        if (prefs().getBoolean("float", false) && hasOverlayPermission()) {
            floatBallCheck.setChecked(true);
            startService(new Intent(this, FloatBallService.class));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityResumed = true;
        clipboardReadForResume = false;
        FloatBallService.setAppForeground(true);
        // 订阅式常驻检查：回前台距上次检查超过 10 分钟才跑（runSubscriptionChecks 内部再节流）
        runSubscriptionChecks(false);
        // 上次自动检查失败：回到前台且超过 60 秒时重试一次，不再静默失败
        if (updateCheckFailed && !updateChecking && !downloading
                && prefs().getBoolean("auto_update", true)
                && System.currentTimeMillis() - lastCheckFailTime > 60000L) {
            updateCheckStarted = false;
            autoCheckUpdate();
        }
        // 后台下载完成的更新包：回到前台后继续安装（P1-3）
        if (pendingUpdateReady) {
            boolean ready = lastPublishedName != null
                    && lastPublishedName.equals(pendingUpdateReadyName)
                    && (lastPublishedUri != null || lastPublishedFile != null);
            pendingUpdateReady = false;
            pendingUpdateReadyName = null;
            if (ready) {
                appendLog("自动更新：回到应用，继续安装新版本");
                beginUpdateInstall();
            } else {
                appendLog("自动更新：待安装的安装包状态已变化，请到下载目录手动安装");
            }
        }
        if (pendingInstallAfterGrant) {
            pendingInstallAfterGrant = false;
            // BUG-097：前往设置授权的往返期间，installUri/installFile 可能被订阅安装流程改写
            if (installUri == null && installFile == null) {
                appendLog("自动更新：安装目标已失效，取消本次安装");
            } else if (Build.VERSION.SDK_INT >= 26 && getPackageManager().canRequestPackageInstalls()) {
                appendLog("自动更新：已获得安装权限，继续安装");
                launchInstaller();
            } else {
                appendLog("自动更新：未开启「允许安装未知应用」，可到下载目录手动安装");
            }
        }
    }

    /**
     * Android 10+ 仅在应用窗口获得焦点时允许读取剪贴板；onResume 阶段读取会被系统静默拒绝。
     * 因此改为在窗口真正获得焦点后读取，且每次回到前台只读取一次。
     */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus || !activityResumed || clipboardReadForResume) return;
        clipboardReadForResume = true;
        if (skipClipboardOnce) {
            // 本次由分享启动/唤起：不读剪贴板，避免覆盖分享内容
            skipClipboardOnce = false;
            return;
        }
        autoFillFromClipboard();
    }

    @Override
    protected void onPause() {
        super.onPause();
        activityResumed = false;
        FloatBallService.setAppForeground(false);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean granted = grantResults != null && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        // P2-2：通知权限回调（code 2 来自 startDownload，code 3 来自 toggleNotifyEntry）
        if (requestCode == 2 || requestCode == 3) {
            if (requestCode == 3) {
                if (granted) {
                    setEntryNotification(true);
                    appendLog("通知栏权限已授予，常驻入口已启用");
                } else {
                    notifyEntryCheck.setChecked(false);
                    prefs().edit().putBoolean("notify", false).apply();
                    toast("未授予通知权限，常驻入口保持关闭");
                }
                return;
            }
            // #4 修复：通知权限不是下载/自动更新的前置条件，被拒仅记录，不清理 pendingUpdateInfo
            if (!granted) {
                appendLog("未授予通知权限：下载与更新继续，但不显示进度通知");
            }
            return;
        }
        if (requestCode != 1) return;
        if (!granted) {
            if (pendingUpdateInfo != null) {
                pendingUpdateInfo = null;
                appendLog("自动更新：未授予存储权限，跳过本次自动更新");
            }
            return;
        }
        if (pendingUpdateInfo != null) {
            final UpdateInfo info = pendingUpdateInfo;
            pendingUpdateInfo = null;
            appendLog("自动更新：已授予存储权限，继续更新");
            ui.post(new Runnable() {
                @Override public void run() { onUpdateFound(info); }
            });
        }
    }

    private void refreshControls() {
        // BUG-087：后台线程/延迟回调可能在视图未构建或已销毁时调用
        if (parseBtn == null || downloadBtn == null || pauseBtn == null || cancelBtn == null) return;
        if (destroyed || isFinishing() || isDestroyed()) return;
        boolean unfinished = hasUnfinished();
        boolean failed = hasFailed();
        parseBtn.setEnabled(!downloading);
        downloadBtn.setEnabled(!downloading && !unfinished);
        pauseBtn.setEnabled(downloading || unfinished);
        pauseBtn.setText(downloading && !paused ? "‖" : "▶");
        cancelBtn.setEnabled(downloading || unfinished);
        retryFailedBtn.setVisibility(failed && !downloading ? View.VISIBLE : View.GONE);
    }

    /** 未完成：0=待下/进行中、2=失败待重试；1=已完成、3=更新包校验未通过已作废 */
    private boolean hasUnfinished() {
        for (Task t : tasks) if (t.status == 0 || t.status == 2) return true;
        return false;
    }

    private boolean hasFailed() {
        for (Task t : tasks) if (t.status == 2) return true;
        return false;
    }

    private void appendLog(final String s) {
        final String line = "[" + new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date()) + "] " + s;
        synchronized (logLock) {
            recentLogs.add(line);
            while (recentLogs.size() > 400) recentLogs.remove(0);
            synchronized (LOG_FILE_LOCK) {   // #2 缓解：新旧实例不交叉写同一日志文件
            try {
                File lf = logFile();
                FileOutputStream out = new FileOutputStream(lf, true);
                out.write((line + "\n").getBytes("UTF-8"));
                out.close();
                // P1-4：磁盘日志限幅，超过 512KB 保留尾部约 256KB（按行切，避免半行乱码）
                if (lf.length() > 512 * 1024) {
                    byte[] all = new byte[(int) lf.length()];
                    FileInputStream fin = new FileInputStream(lf);
                    int off = 0;
                    while (off < all.length) {
                        int r = fin.read(all, off, all.length - off);
                        if (r <= 0) break;
                        off += r;
                    }
                    fin.close();
                    int start = Math.max(0, all.length - 256 * 1024);
                    int limit = Math.min(all.length, start + 64 * 1024);
                    int nl = -1;
                    for (int i = start; i < limit; i++) {
                        if (all[i] == '\n') { nl = i; break; }
                    }
                    if (nl >= 0) start = nl + 1;
                    FileOutputStream trunc = new FileOutputStream(lf);
                    trunc.write(all, start, all.length - start);
                    trunc.close();
                }
            } catch (Exception ignored) {}
            }
        }
        if (destroyed) return;   // BUG-088：界面销毁后不再排队 UI 日志刷新
        ui.post(new Runnable() {
            @Override public void run() {
                if (destroyed || logText == null) return;
                logText.append(line + "\n");
                // P1-4：TextView 文本同样限幅，避免长运行内存持续膨胀
                try {
                    if (logText.getLineCount() > 400) {
                        int cut = logText.getLayout().getLineStart(logText.getLineCount() - 400);
                        if (cut > 0 && logText.getText() instanceof android.text.Editable) {
                            ((android.text.Editable) logText.getText()).delete(0, cut);
                        }
                    }
                } catch (Exception ignored) {}
            }
        });
    }

    private void logThrowable(String what, Throwable e) {
        StringBuilder sb = new StringBuilder();
        sb.append(what).append(": ").append(e.getClass().getSimpleName())
                .append(" ").append(String.valueOf(e.getMessage()));
        StackTraceElement[] st = e.getStackTrace();
        for (int i = 0; i < st.length && i < 5; i++) {
            sb.append("\n    at ").append(st[i].toString());
        }
        Throwable c = e.getCause();
        if (c != null) sb.append("\n  caused by: ").append(c.getClass().getSimpleName()).append(" ").append(String.valueOf(c.getMessage()));
        appendLog(sb.toString());
    }

    private File logFile() { return new File(getFilesDir(), "runlog.txt"); }

    /** 生成日志报告并导出到下载目录，同时弹出系统分享 */
    private void exportLog() {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("=== 闪载 日志 ===\n");
            sb.append("版本: ").append(currentVersionName()).append(" (versionCode ")
                    .append(currentVersionCode()).append(")\n");
            sb.append("设备: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
            sb.append("Android: ").append(Build.VERSION.RELEASE)
                    .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
            sb.append("时间: ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date())).append('\n');
            String curInput = urlInput.getText().toString().trim();
            if (curInput.length() > 0) {
                sb.append("最近输入链接: ").append(curInput.length() > 300 ? curInput.substring(0, 300) + "…" : curInput).append('\n');
            }
            sb.append("--- 日志开始 ---\n");
            synchronized (logLock) {
                if (logFile().exists() && logFile().length() > 0) {
                    // BUG-085：日志按 UTF-8 写，导出时用平台默认编码读会乱码
                    BufferedReader r = new BufferedReader(new java.io.InputStreamReader(
                            new FileInputStream(logFile()), "UTF-8"));
                    String line;
                    StringBuilder all = new StringBuilder();
                    while ((line = r.readLine()) != null) all.append(line).append('\n');
                    r.close();
                    String content = all.toString();
                    if (content.length() > 200000) content = content.substring(content.length() - 200000);
                    sb.append(content);
                } else {
                    for (String l : recentLogs) sb.append(l).append('\n');
                }
            }
            sb.append("--- 日志结束 ---\n");
            String report = sb.toString();

            String name = "闪载日志_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(new Date()) + ".txt";
            boolean saved = saveTextToDownloads(name, report);
            appendLog("日志已导出" + (saved ? "到下载目录: " + name : "（保存失败）"));

            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_SUBJECT, "闪载问题反馈日志");
            // BUG-031：binder 事务上限约 1MB，20 万字符日志直接塞 EXTRA_TEXT 会抛
            // TransactionTooLargeException；改为摘要 + 已落盘文件提示，完整日志从下载目录取
            String brief = report.length() > 8000 ? report.substring(0, 8000)
                    + "\n…（完整日志已保存到下载目录：" + name + "）" : report;
            send.putExtra(Intent.EXTRA_TEXT, brief);
            startActivity(Intent.createChooser(send, "分享日志给闪载开发者"));
            if (saved) toast("已保存到下载目录并打开分享");
        } catch (Exception e) {
            logThrowable("导出日志失败", e);
            // BUG-095：异常信息可能为 null，直接拼接会显示 "null" 且丢失原因
            toast("导出日志失败: " + rootMsg(e));
        }
    }

    private boolean saveTextToDownloads(String name, String content) {
        try {
            byte[] data = content.getBytes("UTF-8");
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, name);
                values.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
                values.put(MediaStore.Downloads.IS_PENDING, 1);
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) return false;
                OutputStream out = null;
                try {
                    out = getContentResolver().openOutputStream(uri);
                    if (out == null) throw new IOException("无法打开下载目录输出流");
                    out.write(data);
                    out.flush();
                } catch (Exception we) {
                    try { if (out != null) out.close(); } catch (Exception ignored) {}
                    // BUG-032：写入失败必须删除 IS_PENDING=1 条目，否则留下永远不可见的垃圾文件
                    try { getContentResolver().delete(uri, null, null); } catch (Exception ignored) {}
                    throw we;
                }
                out.close();
                values.clear();
                values.put(MediaStore.Downloads.IS_PENDING, 0);
                getContentResolver().update(uri, values, null, null);
                return true;
            } else {
                File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                if (!dir.exists()) dir.mkdirs();
                FileOutputStream out = new FileOutputStream(new File(dir, name));
                out.write(data);
                out.close();
                return true;
            }
        } catch (Exception e) {
            logThrowable("日志写入下载目录失败", e);
            return false;
        }
    }

    private void setStatus(final String s) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (destroyed || isFinishing() || isDestroyed() || statusText == null) return;
                statusText.setText(s);
            }
        });
    }

    private void toast(final String s) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(MainActivity.this, s, Toast.LENGTH_LONG).show();
            }
        });
    }

    // ---------------- 剪贴板 ----------------

    private String clipboardText() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()) {
                ClipData.Item item = cm.getPrimaryClip().getItemAt(0);
                if (item != null && item.getText() != null) return item.getText().toString().trim();
            }
        } catch (Exception ignored) {}
        return null;
    }

    private void autoFillFromClipboard() {
        if (pendingUpdateInstall) {
            appendLog("自动更新进行中，暂不处理剪贴板");
            return;
        }
        String t = clipboardText();
        if (t == null) return;
        t = t.trim();
        if (t.isEmpty() || t.equals(lastClipboardHandled)) return;
        // P1-7：用户自己输入的内容不被剪贴板覆盖（也不弹分享解析打断）
        String inBox = urlInput.getText().toString().trim();
        if (!inBox.isEmpty() && (autoFilledInput == null || !autoFilledInput.equals(inBox))) {
            lastClipboardHandled = t;
            return;
        }

        // 剪贴板是 DeepSeek 分享链接：走现有分享解析流程
        Matcher dm = DEEPSEEK_SHARE_PATTERN.matcher(t);
        if (dm.find()) {
            lastClipboardHandled = t;
            appendLog("剪贴板识别到 DeepSeek 分享链接");
            fetchDeepSeekShare(dm.group(1), t);
            return;
        }

        // 纯 URL：清理尾部标点后保持直接填入
        String cleaned = cleanUrl(t);
        if (isAllowedScheme(cleaned)
                && cleaned.length() < 2000 && !cleaned.matches(".*\\s.*")) {
            lastClipboardHandled = t;
            urlInput.setText(cleaned);
            autoFilledInput = cleaned;
            return;
        }

        // 一段文本：提取所有 http(s) 链接，优先安装包/压缩包/GitHub Releases
        List<String> links = extractClipboardLinks(t);
        if (links.isEmpty()) {
            lastClipboardHandled = t;
            return;
        }
        lastClipboardHandled = t;
        appendLog("剪贴板文本提取到 " + links.size() + " 个链接=" + links);
        if (links.size() == 1) {
            urlInput.setText(links.get(0));
            autoFilledInput = links.get(0);
            toast("已从剪贴板识别到链接");
            return;
        }
        showClipboardLinksDialog(links);
    }

    private static List<String> extractClipboardLinks(String text) {
        LinkedHashSet<String> all = new LinkedHashSet<>();
        if (text != null) {
            Matcher m = SHARE_LINK_PATTERN.matcher(text);
            while (m.find()) {
                String link = cleanUrl(m.group());
                if (link.isEmpty() || isDeepSeekLink(link)) continue;
                all.add(link);
            }
        }
        List<String> preferred = new ArrayList<>();
        for (String link : all) {
            if (isPreferredClipboardLink(link)) preferred.add(link);
        }
        return preferred.isEmpty() ? new ArrayList<>(all) : preferred;
    }

    private static boolean isPreferredClipboardLink(String url) {
        String l = lower(url);
        if (l.contains(".apk") || l.contains(".zip") || l.contains(".exe")) return true;
        return l.contains("github.com/") && l.contains("/releases/");
    }

    private void showClipboardLinksDialog(final List<String> links) {
        if (isFinishing() || isDestroyed()) return;
        final boolean[] checked = new boolean[links.size()];
        for (int i = 0; i < checked.length; i++) checked[i] = true;
        new AlertDialog.Builder(this)
                .setTitle("剪贴板检测到多个链接，请选择（共 " + links.size() + " 个）")
                .setMultiChoiceItems(links.toArray(new String[0]), checked,
                        new DialogInterface.OnMultiChoiceClickListener() {
                            @Override public void onClick(DialogInterface dialog, int which, boolean isChecked) {
                                checked[which] = isChecked;
                            }
                        })
                .setPositiveButton("填入所选", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        StringBuilder sb = new StringBuilder();
                        int count = 0;
                        for (int i = 0; i < links.size(); i++) {
                            if (!checked[i]) continue;
                            if (sb.length() > 0) sb.append('\n');
                            sb.append(links.get(i));
                            count++;
                        }
                        if (count == 0) {
                            toast("请至少勾选一个链接");
                            return;
                        }
                        urlInput.setText(sb.toString());
                        autoFilledInput = sb.toString();
                        toast("已填入所选链接");
                        appendLog("剪贴板已填入 " + count + " 个链接");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void pasteFromClipboard() {
        String t = clipboardText();
        if (t == null || t.trim().isEmpty()) { toast("剪贴板是空的"); return; }
        String text = t.trim();
        Matcher dm = DEEPSEEK_SHARE_PATTERN.matcher(text);
        if (dm.find()) {
            lastClipboardHandled = text;
            appendLog("剪贴板识别到 DeepSeek 分享链接");
            fetchDeepSeekShare(dm.group(1), text);
            return;
        }
        List<String> links = extractClipboardLinks(text);
        if (links.isEmpty()) {
            String one = cleanUrl(text);
            if (isAllowedScheme(one)) {
                urlInput.setText(one);
                autoFilledInput = null;
                toast("已粘贴");
            } else {
                toast("剪贴板里没有可用链接");
            }
            return;
        }
        lastClipboardHandled = text;
        if (links.size() == 1) {
            urlInput.setText(links.get(0));
            autoFilledInput = null;
            toast("已粘贴");
            return;
        }
        showClipboardLinksDialog(links);
    }

    // ---------------- 下载历史 ----------------

    private File historyFile() { return new File(getFilesDir(), "history.txt"); }

    private void loadHistory() {
        historyList.removeAllViews();
        List<String> lines = new ArrayList<>();
        try {
            // BUG-084：addHistory 按 UTF-8 写，loadHistory 用平台默认编码读，中文文件名乱码
            BufferedReader r = new BufferedReader(new java.io.InputStreamReader(
                    new FileInputStream(historyFile()), "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) if (!line.isEmpty()) lines.add(line);
            r.close();
        } catch (Exception ignored) {}
        if (lines.isEmpty()) {
            TextView t = new TextView(this);
            t.setText("暂无下载记录");
            t.setTextSize(12);
            t.setTextColor(TEXT_SUB);
            historyList.addView(t);
            return;
        }
        int from = Math.max(0, lines.size() - 20);
        for (int i = lines.size() - 1; i >= from; i--) {
            final String[] parts = lines.get(i).split("\t");
            if (parts.length < 3) continue;
            TextView t = new TextView(this);
            String size = "";
            try { size = "  " + human(Long.parseLong(parts[1])); } catch (Exception ignored) {}
            String time = "";
            try {
                time = new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(new Date(Long.parseLong(parts[2])));
            } catch (Exception ignored) {}
            t.setText("• " + parts[0] + size + "  " + time);
            t.setTextSize(12);
            t.setTextColor(TEXT_MAIN);
            t.setPadding(0, dp(4), 0, dp(4));
            if (parts.length >= 4) {
                final String url = parts[3];
                t.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        urlInput.setText(url);
                        autoFilledInput = null;
                        switchTab(0);
                        rootScroll.smoothScrollTo(0, 0);
                        toast("链接已填入，点「解析链接」或直接下载");
                    }
                });
            }
            historyList.addView(t);
        }
    }

    private void addHistory(String name, long size, String url) {
        try {
            FileOutputStream out = new FileOutputStream(historyFile(), true);
            // BUG-083：文件名/URL 含制表符或换行会污染 history.txt 的行结构
            String safeName = sanitizeSessionField(name), safeUrl = sanitizeSessionField(url);
            out.write((safeName + "\t" + size + "\t" + System.currentTimeMillis() + "\t" + safeUrl + "\n")
                    .getBytes("UTF-8"));
            out.close();
            trimHistory();   // Issue #15：超过 256KB 只留最近 200 条
        } catch (Exception ignored) {}
        ui.post(new Runnable() {
            @Override public void run() {
                if (destroyed || isFinishing() || isDestroyed()) return;   // BUG-092
                loadHistory();
            }
        });
    }

    /** 下载历史超 256KB 时裁剪到最近 200 条（Issue #15） */
    private void trimHistory() {
        try {
            File f = historyFile();
            if (f.length() <= 256 * 1024) return;
            BufferedReader r = new BufferedReader(new FileReader(f));
            List<String> lines = new ArrayList<>();
            String line;
            while ((line = r.readLine()) != null) if (!line.isEmpty()) lines.add(line);
            r.close();
            int from = Math.max(0, lines.size() - 200);
            StringBuilder sb = new StringBuilder();
            for (int i = from; i < lines.size(); i++) sb.append(lines.get(i)).append('\n');
            FileOutputStream out = new FileOutputStream(f);
            out.write(sb.toString().getBytes("UTF-8"));
            out.close();
            appendLog("下载历史已裁剪，保留最近 200 条");
        } catch (Exception ignored) {}
    }

    private void clearHistory() {
        historyFile().delete();
        loadHistory();
        toast("历史已清空");
    }

    // ---------------- 会话持久化（断点续传） ----------------

    private File sessionFile() { return new File(getFilesDir(), "session.txt"); }

    private synchronized void saveSession() {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append(sessionThreads).append('\t').append(sessionMirrorOn ? 1 : 0).append('\t')
                    .append(sessionMirrorPrefix).append('\t').append(sessionLimit).append('\n');
            for (Task t : tasks) {
                synchronized (t) {
                    sb.append(sanitizeSessionField(t.url)).append('\t')
                            .append(sanitizeSessionField(t.name)).append('\t').append(t.size).append('\t')
                            .append(t.status).append('\t').append(t.rangeOk ? 1 : 0).append('\t');
                    for (int i = 0; i < t.pos.length; i++) {
                        if (i > 0) sb.append(',');
                        sb.append(t.pos[i]);
                    }
                    sb.append('\t').append(t.etag == null ? "" : t.etag)
                            .append('\t').append(t.lastModified == null ? "" : t.lastModified)
                            .append('\t').append(t.finalUrl == null ? "" : t.finalUrl)
                            // P0-1：自动更新包标记必须随断点持久化，否则恢复会话会跳过验签与 SHA-256
                            .append('\t').append(t.isUpdateAsset ? 1 : 0);
                    sb.append('\n');
                }
            }
            // BUG-006：tmp + fsync + rename 原子替换，避免写中途进程被杀导致全部断点作废
            File dst = sessionFile();
            File tmp = new File(dst.getParentFile(), dst.getName() + ".tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            out.write(sb.toString().getBytes("UTF-8"));
            out.flush();
            out.getFD().sync();
            out.close();
            if (dst.exists() && !dst.delete()) throw new IOException("无法清理旧会话文件");
            if (!tmp.renameTo(dst)) throw new IOException("会话文件原子替换失败");
        } catch (Exception e) {
            // BUG-100：会话写盘失败完全静默，断点丢失后用户无从排查
            appendLog("会话保存失败: " + rootMsg(e));
        }
    }

    private void saveSessionThrottled() {
        long now = System.currentTimeMillis();
        synchronized (this) {
            if (now - lastSaveTime < 1000) return;
            lastSaveTime = now;
        }
        saveSession();
    }

    private boolean loadSession() {
        tasks.clear();
        File f = sessionFile();
        if (!f.exists()) return false;
        try {
            BufferedReader r = new BufferedReader(new java.io.InputStreamReader(new FileInputStream(f), "UTF-8"));
            String header = r.readLine();
            if (header == null) { r.close(); return false; }
            String[] h = header.split("\t");
            // BUG-008：头部单字段损坏不应让全部断点作废
            try { sessionThreads = Math.max(1, Math.min(64, Integer.parseInt(h[0]))); }
            catch (Exception ignored) { sessionThreads = 8; }
            sessionMirrorOn = h.length > 1 && "1".equals(h[1]);
            sessionMirrorPrefix = h.length > 2 ? h[2] : "";
            sessionLimit = h.length > 3 ? Long.parseLong(h[3]) : 0;
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isEmpty()) continue;
                try {
                    String[] p = line.split("\t");
                    if (p.length < 6) continue;
                    Task t = new Task();
                    t.url = p[0];
                    t.name = sanitizeName(p[1]);
                    t.size = Long.parseLong(p[2]);
                    t.status = Integer.parseInt(p[3]);
                    t.rangeOk = "1".equals(p[4]);
                    String[] ps = p[5].split(",");
                    t.pos = new long[ps.length];
                    for (int i = 0; i < ps.length; i++) t.pos[i] = Long.parseLong(ps[i]);
                    if (p.length > 6) t.etag = p[6];
                    if (p.length > 7) t.lastModified = p[7];
                    if (p.length > 8) t.finalUrl = p[8];
                    // P0-1：旧 session.txt 没有第 10 列，默认 false，由 doResume()/retryFailed() 按 pendingUpdateInstall 补设
                    if (p.length > 9) t.isUpdateAsset = "1".equals(p[9]);
                    if (t.rangeOk && t.size >= MIN_MULTI_SIZE) {
                        long want = (t.size + CHUNK_BYTES - 1) / CHUNK_BYTES;
                        if (want > 200000) want = 200000;
                        int wantChunks = (int) Math.max(1, want);
                        if (t.pos.length != wantChunks) {
                            t.pos = new long[wantChunks];
                            t.resetPos();
                        }
                    }
                    tasks.add(t);
                } catch (Exception ignored) {
                    // P2-5：单行损坏跳过，不清空全部任务与断点进度
                }
            }
            r.close();
            return !tasks.isEmpty();
        } catch (Exception e) {
            tasks.clear();
            return false;
        }
    }

    private void clearSession() {
        tasks.clear();
        sessionFile().delete();
    }

    private File tmpDir() {
        File d = getExternalFilesDir(null);
        return d != null ? d : getFilesDir();
    }

    private File partFile(Task t) {
        return new File(tmpDir(), t.name + ".part");
    }

    /** 合并目标：所有分块按序写入该文件，校验通过后 rename 为 partFile */
    private File mergeFile(Task t) {
        return new File(tmpDir(), t.name + ".merge");
    }

    /** 每个分块独立临时文件：name.part.0、name.part.1 … 禁止多线程写同一个文件 */
    private File chunkFile(Task t, int idx) {
        File f = new File(tmpDir(), t.name + ".part." + idx);
        try {
            String base = tmpDir().getCanonicalPath() + File.separator;
            if (!f.getCanonicalPath().startsWith(base)) {
                appendLog("非法临时文件路径，已改用默认名: " + f.getName());
                return new File(tmpDir(), "download.bin.part." + idx);
            }
        } catch (IOException e) {
            // 忽略，继续用原路径
        }
        return f;
    }

    // ---------------- 网络基础 ----------------

    /** BUG-009：统一协议白名单，仅放行 HTTPS 与本机调试白名单，杜绝明文下载与降级重定向 */
    private static boolean isAllowedScheme(String u) {
        if (u == null) return false;
        String l = u.toLowerCase(Locale.ROOT);
        if (l.startsWith("https://")) return true;
        try {
            String host = new URL(u).getHost();
            return "10.0.2.2".equals(host) || "localhost".equals(host) || "127.0.0.1".equals(host);
        } catch (Exception e) { return false; }
    }

    private HttpURLConnection open(String urlStr, String range) throws IOException {
        return open(urlStr, range, null);
    }

    private HttpURLConnection open(String urlStr, String range, String ifRange) throws IOException {
        // BUG-010：入口拦截非 HTTPS 链接，给出可理解的失败原因而不是系统层 cleartext 报错
        if (!isAllowedScheme(urlStr)) throw new IOException("仅支持 HTTPS 链接: " + hostOf(urlStr));
        String cur = urlStr;
        for (int i = 0; i < 8; i++) {
            URL url = new URL(cur);
            HttpURLConnection c = (HttpURLConnection) url.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(20000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "*/*");
            if (range != null) c.setRequestProperty("Range", range);
            if (ifRange != null && !ifRange.isEmpty()) c.setRequestProperty("If-Range", ifRange);
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException("重定向缺少 Location");
                cur = new URL(new URL(cur), loc).toString();
                // BUG-011：重定向不得降级到明文 HTTP
                if (!isAllowedScheme(cur)) throw new IOException("重定向目标不是 HTTPS: " + hostOf(cur));
                continue;
            }
            return c;
        }
        throw new IOException("重定向次数过多");
    }

    private String fetchText(String urlStr) throws IOException {
        HttpURLConnection c = open(urlStr, null);
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            InputStream in = c.getInputStream();
            try {
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                long total = 0;
                while ((n = in.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                    total += n;
                    if (total > 4 * 1024 * 1024) {
                        appendLog("页面内容超过 4MB，已截断解析（可能漏掉部分链接）");   // BUG-091
                        break;
                    }
                }
                return bos.toString("UTF-8");
            } finally {
                try { in.close(); } catch (Exception ignored) {}   // P3-10：异常路径关流
            }
        } finally {
            c.disconnect();
        }
    }

    private static String lower(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT); }

    private static long contentLength(HttpURLConnection c) {
        String v = c.getHeaderField("Content-Length");
        if (v == null) return -1;
        try {
            long n = Long.parseLong(v.trim());
            // BUG-016：负 Content-Length 是非法响应，按未知长度处理
            return n < 0 ? -1 : n;
        } catch (NumberFormatException e) { return -1; }
    }

    private static boolean looksLikeFile(String url) {
        String path = lower(url.split("[?#]")[0]);
        for (String ext : FILE_EXTS) if (path.endsWith(ext)) return true;
        String host = lower(Uri.parse(url).getHost());
        return host.contains("objects.githubusercontent.com")
                || host.contains("release-assets.githubusercontent.com")
                || host.contains("raw.githubusercontent.com")
                || host.contains("codeload.github.com");
    }

    private static String sanitizeName(String raw) {
        if (raw == null || raw.isEmpty()) return "download.bin";
        String s = raw;
        // P3-5：URLDecoder 会把字面 '+' 解成空格，先转义为 %2B 保住文件名里的加号
        try { s = URLDecoder.decode(s.replace("+", "%2B"), "UTF-8"); } catch (Exception ignored) {}
        s = s.replaceAll("[\\\\/:*?\"<>|\\u0000-\\u001F]", "_");
        while (s.startsWith(".")) s = s.substring(1);
        while (s.endsWith(".") || s.endsWith(" ")) {
            s = s.substring(0, Math.max(0, s.length() - 1));
        }
        if (s.isEmpty()) return "download.bin";
        if (s.length() > 120) {
            int dot = s.lastIndexOf('.');
            if (dot > 0 && s.length() - dot <= 10) {
                int keepHead = 120 - (s.length() - dot);
                if (keepHead > 0) s = s.substring(0, keepHead) + s.substring(dot);
                else s = s.substring(0, 120);
            } else {
                s = s.substring(0, 120);
            }
        }
        return s;
    }

    /** P2-5：session 持久化字段过滤 \t\r\n，防止多行输入污染断点文件 */
    private static String sanitizeSessionField(String s) {
        if (s == null) return "";
        return s.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ');
    }

    /** P3-5：URL 路径段解码，先保住字面 '+'（URLDecoder 会把它解成空格） */
    private static String decodePathSegment(String s) {
        if (s == null) return "";
        try { return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8"); } catch (Exception e) { return s; }
    }

    private static String nameFromUrl(String url) {
        try {
            String path = url.split("[?#]")[0];
            String seg = path.substring(path.lastIndexOf('/') + 1);
            if (seg.isEmpty()) return "download.bin";
            return sanitizeName(seg);
        } catch (Exception e) {
            return "download.bin";
        }
    }

    private SourceInfo probe(String urlStr) {
        try {
            return probeInternal(urlStr);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 问题4：同 probe，但网络异常向上抛出、404/410 明确报“不存在”，
     * 让订阅检查能区分“网络失败”和“资产不存在”，不再把超时误判成资产没了。
     */
    private SourceInfo probeInternal(String urlStr) throws IOException {
        HttpURLConnection c = open(urlStr, "bytes=0-0");
        try {
            int code = c.getResponseCode();
            SourceInfo si = new SourceInfo();
            try { si.finalUrl = c.getURL().toString(); } catch (Exception ignored) {}
            si.etag = headerOrEmpty(c, "ETag");
            si.lastModified = headerOrEmpty(c, "Last-Modified");
            si.contentType = headerOrEmpty(c, "Content-Type");
            if (code == 206) {
                String cr = c.getHeaderField("Content-Range");
                if (cr != null && cr.contains("/")) {
                    String tail = cr.substring(cr.lastIndexOf('/') + 1).trim();
                    if (!tail.equals("*")) {
                        try { si.length = Long.parseLong(tail); } catch (NumberFormatException ignored) {}
                    }
                }
                si.acceptRanges = true;
                return si;
            } else if (code == 200) {
                si.length = contentLength(c);
                String ar = c.getHeaderField("Accept-Ranges");
                si.acceptRanges = "bytes".equalsIgnoreCase(ar);
                return si;
            }
            if (code == 404 || code == 410) {
                throw new IOException("链接不存在或已失效（HTTP " + code + "）");
            }
            return null;
        } finally {
            c.disconnect();
        }
    }

    private static String headerOrEmpty(HttpURLConnection c, String name) {
        try {
            String v = c.getHeaderField(name);
            return v == null ? "" : v.trim();
        } catch (Exception e) {
            return "";
        }
    }

    // ---------------- 解析页面 ----------------

    private void startParse() {
        String rawInput = urlInput.getText().toString().trim().replace("\r", "");
        String cleanedInput;
        if (!rawInput.contains("\n")) {
            cleanedInput = cleanUrl(rawInput);
        } else {
            StringBuilder sb = new StringBuilder();
            for (String line : rawInput.split("\n")) {
                String l = cleanUrl(line.trim());
                if (!l.startsWith("http://") && !l.startsWith("https://")) {
                    String u = extractUrl(l);
                    if (u != null) l = u;
                }
                if (l.isEmpty() || !isAllowedScheme(l)) continue;
                if (sb.length() > 0) sb.append('\n');
                sb.append(l);
            }
            cleanedInput = sb.toString();
        }
        if (!isAllowedScheme(cleanedInput)) {
            String u = extractUrl(cleanedInput);
            if (u != null) cleanedInput = u;
        }
        final String input = cleanedInput;
        if (input.isEmpty()) { toast("请先输入链接"); return; }
        if (!isAllowedScheme(input)) {
            toast("链接需以 https:// 开头（仅支持 HTTPS）"); return;
        }
        candidates.clear();
        checkBoxes.clear();
        resultList.removeAllViews();
        parseBtn.setEnabled(false);
        setStatus("正在解析…");
        appendLog("解析: " + (input.length() > 80 ? input.substring(0, 80) + "…" : input));

        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    LinkedHashMap<String, Candidate> found = new LinkedHashMap<>();
                    String[] lines = input.split("\n");
                    if (lines.length > 1) {
                        for (String line : lines) {
                            String l = line.trim();
                            if (isAllowedScheme(l)) {
                                addCandidate(found, l, null);
                            }
                        }
                        appendLog("批量模式：识别到 " + found.size() + " 个链接");
                    } else if (looksLikeFile(input) || parseReleaseLink(stripMirrorPrefix(input)) != null) {
                        addCandidate(found, input, null);
                    } else {
                        ReleaseLink project = parseProjectLink(input);
                        if (project != null) {
                            // GitHub 项目地址：只解析真实 Release 资产（API→HTML 回退），无资产时才给源码包
                            found.putAll(resolveGithubProjectAssets(project));
                            if (found.isEmpty()) {
                                appendLog("解析提示：未找到可下载文件（该项目可能暂无 Release 附件）");
                                toast("未找到可下载文件（该项目可能暂无 Release 附件）");
                            }
                        } else {
                            String html = fetchText(input);
                            collectLinks(html, input, found);
                            if (found.isEmpty()) {
                                // 普通网页未发现文件链接：若返回的是 HTML 页面，绝不把网页本身当候选
                                SourceInfo si = probe(input);
                                String ct = si == null ? "" : lower(si.contentType);
                                boolean isHtml = ct.contains("text/html") || ct.contains("application/xhtml");
                                if (si != null && !isHtml) {
                                    addCandidate(found, input, null);
                                    appendLog("该链接返回非 HTML 内容（Content-Type=" + ct + "），已作为文件候选");
                                } else {
                                    appendLog("解析提示：未找到可下载文件（该链接是网页，Content-Type="
                                            + (ct.isEmpty() ? "未知" : ct) + "），未把网页本身作为候选");
                                    toast("未找到可下载文件（该链接是网页，未发现文件链接）");
                                }
                            }
                        }
                    }
                    int probed = 0;
                    for (Candidate c : found.values()) {
                        if (probed >= 20) break;
                        SourceInfo si = probe(c.url);
                        if (si != null && si.length > 0) c.size = si.length;
                        probed++;
                    }
                    final List<Candidate> foundList = new ArrayList<>(found.values());
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (destroyed || isFinishing() || isDestroyed()) return;   // BUG-074
                            candidates.clear();
                            candidates.addAll(foundList);
                            showCandidates();
                            setStatus(foundList.isEmpty() ? "未找到可下载文件"
                                    : "解析完成，共 " + foundList.size() + " 个候选，请勾选后下载");
                        }
                    });
                } catch (final Exception e) {
                    setStatus("解析失败");
                    logThrowable("解析失败 (" + input + ")", e);
                    toast("解析失败: " + e.getMessage());
                } finally {
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (destroyed || isFinishing() || isDestroyed() || parseBtn == null) return;   // BUG-075
                            parseBtn.setEnabled(true);
                        }
                    });
                }
            }
        }).start();
    }

    private String absUrl(String base, String href) {
        try {
            return new URL(new URL(base), href.replace("&amp;", "&")).toString();
        } catch (Exception e) {
            return href;
        }
    }

    private void collectLinks(String html, String base, LinkedHashMap<String, Candidate> found) {
        // 把脚本里转义的斜杠还原，便于抓取 JSON 里的链接

        String text = html.replace("\\/", "/").replace("&amp;", "&");
        LinkedHashSet<String> raws = new LinkedHashSet<>();
        // 常见属性里的链接
        Matcher m1 = Pattern.compile(
                "(?:href|src|data-src|data-url|data-video|data-original|data-file|data-href|data-link)\\s*=\\s*[\"']([^\"']+)[\"']")
                .matcher(text);
        while (m1.find()) raws.add(m1.group(1).trim());
        // 页面文本/脚本里出现的裸链接（含 m3u8/mp4 等媒体地址）
        Matcher m2 = Pattern.compile("https?://[^\\s\"'<>\\\\]+").matcher(text);
        while (m2.find()) raws.add(m2.group().trim());
        for (String raw : raws) {
            while (raw.endsWith(")") || raw.endsWith(",") || raw.endsWith(";")
                    || raw.endsWith(".") || raw.endsWith("]")) {
                raw = raw.substring(0, raw.length() - 1);
            }
            if (raw.isEmpty() || raw.startsWith("#") || lower(raw).startsWith("javascript:")
                    || lower(raw).startsWith("data:")) continue;
            String abs = absUrl(base, raw);
            // BUG-013：startsWith("http") 会放行 httpanything 之类畸形串，且明文链接不该成为候选
            if (!abs.startsWith("https://")) continue;
            String l = lower(abs);
            boolean isFile = looksLikeFile(abs)
                    || l.contains("/releases/download/")
                    || l.contains("/archive/refs/")
                    || (l.contains("github.com/") && l.contains("/archive/"))
                    || l.contains("download") || l.contains("%e4%b8%8b%e8%bd%bd")
                    || l.contains("magnet:?");
            if (isFile) addCandidate(found, abs, null);
        }
    }

    private void addCandidate(LinkedHashMap<String, Candidate> found, String url, String name) {
        if (found.containsKey(url)) return;
        if (found.size() >= 300) return;
        found.put(url, new Candidate(url, name != null ? name : nameFromUrl(url), -1));
    }

    /** 候选行文本：文件名 + 大小 + 扩展名徽标（徽标带底色，一眼分清类型） */
    private CharSequence candidateLabel(Candidate c) {
        String name = c.name == null ? "" : c.name;
        String size = c.size > 0 ? "  " + human(c.size) : "";
        int dot = name.lastIndexOf('.');
        String ext = (dot > 0 && name.length() - dot > 1 && name.length() - dot <= 6)
                ? name.substring(dot + 1).toUpperCase(Locale.ROOT) : "";
        String note = (c.note == null || c.note.isEmpty()) ? "" : "  " + c.note;
        SpannableString sp = new SpannableString(name + size + (ext.isEmpty() ? "" : "  " + ext) + note);
        if (!ext.isEmpty()) {
            int st = (name + size + "  ").length();
            int en = st + ext.length();
            sp.setSpan(new android.text.style.BackgroundColorSpan(COL_BTN2_BG), st, en,
                    SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE);
            sp.setSpan(new android.text.style.ForegroundColorSpan(COL_ACCENT), st, en,
                    SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return sp;
    }

    private void showCandidates() {
        resultList.removeAllViews();
        checkBoxes.clear();
        for (int i = 0; i < candidates.size(); i++) {
            Candidate c = candidates.get(i);
            CheckBox cb = new CheckBox(this);
            cb.setText(candidateLabel(c));
            cb.setTextSize(13);
            cb.setTextColor(TEXT_MAIN);
            cb.setSingleLine(true);
            cb.setEllipsize(android.text.TextUtils.TruncateAt.END);
            cb.setChecked(true);
            cb.setPadding(0, dp(4), 0, dp(4));
            cb.setTag(Long.valueOf(c.id));
            cb.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(CompoundButton b, boolean isChecked) { updateSelectedCount(); }
            });
            resultList.addView(cb);
            checkBoxes.add(cb);
        }
        updateSelectedCount();
        applyCandidateFilter();
    }

    private static String human(long b) {
        if (b < 0) return "未知";
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", b / 1024.0);
        if (b < 1024L * 1024 * 1024) return String.format(Locale.ROOT, "%.1f MB", b / 1024.0 / 1024);
        return String.format(Locale.ROOT, "%.2f GB", b / 1024.0 / 1024 / 1024);
    }

    private static String sha256File(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            byte[] d = md.digest();
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte x : d) sb.append(String.format(Locale.ROOT, "%02x", x & 0xff));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException("设备不支持 SHA-256");
        } finally {
            try { in.close(); } catch (Exception ignored) {}
        }
    }

    private static String fmtDuration(long sec) {
        if (sec < 0) return "未知";
        if (sec < 60) return sec + "秒";
        if (sec < 3600) return (sec / 60) + "分" + (sec % 60) + "秒";
        return (sec / 3600) + "小时" + ((sec % 3600) / 60) + "分";
    }

    // ---------------- 镜像加速 ----------------

    private String applyMirror(String url, boolean enabled, String prefix) {
        if (!enabled || prefix == null || prefix.trim().isEmpty()) return url;
        String p = prefix.trim();
        // BUG-012：自定义镜像前缀必须是 HTTPS，否则会把下载请求发往明文代理
        if (!p.toLowerCase(Locale.ROOT).startsWith("https://")) return url;
        if (isGithubAsset(url)) {
            return p + (p.endsWith("/") ? "" : "/") + url;
        }
        return url;
    }

    /** 是否为 GitHub 托管资产（可被 gh-proxy 前缀加速） */
    private static boolean isGithubAsset(String url) {
        if (url == null) return false;
        String l = lower(url);
        return l.startsWith("https://github.com/")
                || l.startsWith("https://raw.githubusercontent.com/")
                || l.startsWith("https://codeload.github.com/")
                || l.startsWith("https://objects.githubusercontent.com/")
                || l.startsWith("https://release-assets.githubusercontent.com/");
    }

    /** 提取镜像前缀 host 用于日志展示 */
    private static String hostOf(String url) {
        // BUG-090：解析失败时不要把含签名参数的完整 URL 写进运行日志
        try { return new URL(url).getHost(); } catch (Exception e) { return "未知地址"; }
    }

    /**
     * 测速：短超时下载 PROBE_BYTES 字节，返回吞吐（B/s）；失败返回 -1。
     * 专用于镜像测速，超时比正式下载更短，避免拖慢启动。
     */
    private long measureSpeed(String urlStr) {
        HttpURLConnection c = null;
        try {
            URL url = new URL(urlStr);
            c = (HttpURLConnection) url.openConnection();
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(2000);
            c.setReadTimeout(3000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "*/*");
            c.setRequestProperty("Range", "bytes=0-" + (PROBE_BYTES - 1));
            int code = c.getResponseCode();
            if (code != 206 && code != 200) return -1;
            InputStream in = c.getInputStream();
            long t0 = System.nanoTime();
            byte[] buf = new byte[8192];
            int got = 0, n;
            while (got < PROBE_BYTES && (n = in.read(buf, 0, Math.min(buf.length, PROBE_BYTES - got))) > 0) {
                got += n;
            }
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            try { in.close(); } catch (Exception ignored) {}
            if (got <= 0 || ms <= 0) return -1;
            return got * 1000L / ms;
        } catch (Exception e) {
            return -1;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /**
     * 并行测速全部内置镜像（每个短超时、64KB），总时限 5 秒，按速度从快到慢返回可用镜像完整 URL。
     */
    private List<String> pickMirrors(String url) {
        List<String> result = new ArrayList<>();
        if (!isGithubAsset(url)) return result;
        final String[] prefixes = AUTO_MIRROR_PREFIXES;
        List<String> mirrorUrls = new ArrayList<>();
        List<Future<Long>> futures = new ArrayList<>();
        ExecutorService probePool = Executors.newFixedThreadPool(prefixes.length);
        try {
            for (String p : prefixes) {
                final String m = p + (p.endsWith("/") ? "" : "/") + url;
                mirrorUrls.add(m);
                Long cached = mirrorSpeedCache.get(m);
                if (cached != null && cached == -2L) {
                    futures.add(null);
                    continue;
                }
                if (cached != null && cached > 0) {
                    futures.add(probePool.submit(new java.util.concurrent.Callable<Long>() {
                        @Override public Long call() { return cached; }
                    }));
                    continue;
                }
                futures.add(probePool.submit(new java.util.concurrent.Callable<Long>() {
                    @Override public Long call() { return measureSpeed(m); }
                }));
            }
            appendLog("镜像测速：并行测试 " + prefixes.length + " 个镜像（超时 " + (MIRROR_PROBE_TIMEOUT_MS / 1000) + " 秒）…");
            long deadline = System.currentTimeMillis() + MIRROR_PROBE_TIMEOUT_MS;
            Map<String, Long> speeds = new HashMap<>();
            for (int i = 0; i < futures.size(); i++) {
                Future<Long> f = futures.get(i);
                if (f == null) continue;
                long remain = deadline - System.currentTimeMillis();
                if (remain <= 0) { f.cancel(true); mirrorSpeedCache.put(mirrorUrls.get(i), -2L); continue; }
                try {
                    long sp = f.get(remain, TimeUnit.MILLISECONDS);
                    String m = mirrorUrls.get(i);
                    if (sp > 0) {
                        speeds.put(m, sp);
                        mirrorSpeedCache.put(m, sp);
                    } else {
                        mirrorSpeedCache.put(m, -2L);
                    }
                } catch (Exception e) {
                    f.cancel(true);
                    mirrorSpeedCache.put(mirrorUrls.get(i), -2L);
                }
            }
            List<Map.Entry<String, Long>> entries = new ArrayList<>(speeds.entrySet());
            java.util.Collections.sort(entries, new java.util.Comparator<Map.Entry<String, Long>>() {
                @Override public int compare(Map.Entry<String, Long> a, Map.Entry<String, Long> b) {
                    return Long.compare(b.getValue(), a.getValue());
                }
            });
            for (Map.Entry<String, Long> e : entries) result.add(e.getKey());
            if (result.isEmpty()) {
                appendLog("镜像测速：全部不可用，改用直连");
            } else {
                appendLog("镜像测速完成：" + result.size() + " 个可用，最快 " + hostOf(result.get(0))
                        + " " + human(speeds.get(result.get(0))) + "/s");
            }
        } finally {
            probePool.shutdownNow();
        }
        return result;
    }

    private String pickFastestMirror(String url) {
        List<String> list = pickMirrors(url);
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * 问题1：订阅下载的候选源列表，复用现有规则：手动镜像（自定前缀优先）> 自动并行测速（最快优先，镜像池 11 个）
     * 与手动下载完全一致：全部镜像失败后才轮到列表最后的直连。已带镜像前缀的 URL 先剥离，避免重复加前缀；
     * 规则同样适用于 GitHub Release 资产 URL 以及探测重定向后的 CDN URL（objects/release-assets 等）。
     */
    private List<String> buildSubDownloadCandidates(String rawUrl) {
        List<String> out = new ArrayList<>();
        if (rawUrl == null) return out;
        String direct = stripMirrorPrefix(rawUrl.trim());
        if (direct.isEmpty()) return out;
        boolean manualOn = prefs().getBoolean("mirror_on", false);
        String manualPrefix = prefs().getString("mirror_prefix", "");
        boolean autoOn = prefs().getBoolean("auto_mirror", true);
        if (manualOn && manualPrefix != null && !manualPrefix.trim().isEmpty()) {
            String m = applyMirror(direct, true, manualPrefix);
            if (!m.equals(direct) && !out.contains(m)) out.add(m);
        } else if (autoOn && isGithubAsset(direct)) {
            for (String m : pickMirrors(direct)) {
                if (m != null && !m.isEmpty() && !out.contains(m)) out.add(m);
            }
        }
        if (!out.contains(direct)) out.add(direct);
        return out;
    }

    /** 自动线程：分块引擎固定并发 24，小文件单流 */
    private int pickThreadsByProbe(Task t, String mirrorUrl, String directUrl) {
        long size = t.size;
        if (size > 0 && size < MIN_MULTI_SIZE) {
            appendLog("文件较小(" + human(size) + ")，自动单流: " + t.name);
            return 1;
        }
        appendLog("分块下载：2MB/块，并发 " + AUTO_CONCURRENCY + ": " + t.name);
        return AUTO_CONCURRENCY;
    }

    private boolean isWifi() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            // BUG-099：API 23+ 用废弃的 NetworkInfo 判网络类型，VPN/双网叠加下会误判；且 cm 为 null 时原本 NPE
            if (Build.VERSION.SDK_INT >= 23) {
                android.net.Network n = cm.getActiveNetwork();
                if (n == null) return false;
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                return nc != null && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI);
            }
            NetworkInfo ni = cm.getActiveNetworkInfo();
            return ni != null && ni.isConnected() && ni.getType() == ConnectivityManager.TYPE_WIFI;
        } catch (Exception e) {
            return false;
        }
    }

    // ---------------- 下载控制 ----------------

    private void startDownload() {
        if (downloading) { toast("已有下载任务进行中"); return; }
        if (hasUnfinished()) { toast("有未完成任务，请先继续或取消"); return; }
        List<Candidate> selected = new ArrayList<>();
        for (int i = 0; i < resultList.getChildCount(); i++) {
            View v = resultList.getChildAt(i);
            if (!(v instanceof CheckBox)) continue;
            CheckBox cb = (CheckBox) v;
            if (cb.getVisibility() != View.VISIBLE) continue;   // 搜索过滤隐藏的候选不参与下载
            if (!cb.isChecked()) continue;
            Object tag = cb.getTag();
            if (!(tag instanceof Long)) continue;
            long id = (Long) tag;
            for (Candidate c : candidates) {
                if (c.id == id) { selected.add(c); break; }
            }
        }
        if (selected.isEmpty()) {
            String input = urlInput.getText().toString().trim();
            // P2-5：多行输入只取第一行合法 URL，避免换行符写入 session 破坏断点
            String first = input.split("\\R", 2)[0].trim();
            if (isAllowedScheme(first)) {
                selected.add(new Candidate(first, nameFromUrl(first), -1));
            } else {
                toast("请先解析并勾选要下载的文件"); return;
            }
        }
        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT < 29
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
            toast("需要存储权限，请授权后重试");
            return;
        }
        if (wifiCheck.isChecked() && !isWifi()) {
            toast("已勾选仅 WiFi，当前不是 WiFi 网络"); return;
        }
        if (!autoStartingUpdate && Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
        }
        sessionThreads = Integer.parseInt((String) threadSpinner.getSelectedItem());
        sessionMirrorOn = mirrorCheck.isChecked();
        sessionMirrorPrefix = mirrorInput.getText().toString();
        sessionAutoMirror = autoMirrorCheck.isChecked();
        sessionAutoThreads = autoThreadsCheck.isChecked();
        sessionLimit = LIMITS[limitSpinner.getSelectedItemPosition()];

        autoFilledInput = null;
        tasks.clear();
        for (Candidate c : selected) {
            Task t = new Task();
            t.url = c.url;
            t.name = sanitizeName(c.name);
            t.size = c.size;
            t.status = 0;
            t.rangeOk = false;
            t.pos = new long[]{0};
            t.isUpdateAsset = pendingUpdateInstall;   // P2-6：自动更新包标记
            tasks.add(t);
        }
        appendLog("开始下载 " + tasks.size() + " 个文件，线程 " + sessionThreads
                + (sessionMirrorOn ? "，镜像开" : "")
                + (sessionLimit > 0 ? "，限速 " + human(sessionLimit) + "/s" : ""));
        saveSession();
        runSession();
    }

    /** 锁屏冻结下载线程的一次性提示（配合 DownloadService 的 WakeLock，Issue #16） */
    private void maybeBatteryHint() {
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
                if (!pm.isIgnoringBatteryOptimizations(getPackageName())
                        && !prefs().getBoolean("battery_hint_shown", false)) {
                    prefs().edit().putBoolean("battery_hint_shown", true).apply();
                    appendLog("提示：锁屏后系统可能冻结下载线程，建议在系统设置中允许闪载后台运行/关闭电池优化");
                    toast("提示：建议允许闪载后台运行，避免锁屏后下载被冻结");
                }
            }
        } catch (Exception ignored) {}
    }

    private void doPause() {
        if (!downloading || paused) return;   // Issue #17：连点去重
        paused = true;
        appendLog("已标记暂停：等待当前连接超时后停止（最多约 20 秒）");
    }

    /**
     * P0-1：会话恢复/失败重试时补回自动更新包验签标记。
     * 兼容不带该列的旧 session.txt，以及进程重建后实例字段丢失的场景；按资产名匹配，避免误验签普通文件。
     */
    private void restoreUpdateVerifyFlag() {
        if (!pendingUpdateInstall) return;
        String asset = pendingUpdateAssetName;
        int active = 0;
        Task only = null;
        for (Task t : tasks) {
            if (t.status == 1 || t.status == 3) continue;
            active++;
            only = t;
            if (!t.isUpdateAsset && asset != null && asset.equals(t.name)) t.isUpdateAsset = true;
        }
        // 无可用资产名（如旧会话字段丢失）且会话只有一个任务时，按更新意图兜底
        if ((asset == null || asset.isEmpty()) && active == 1 && only != null) only.isUpdateAsset = true;
    }

    private void doResume() {
        if (downloading) return;
        if (!hasUnfinished()) { toast("没有可继续的任务"); return; }
        if (wifiCheck.isChecked() && !isWifi()) {
            toast("已勾选仅 WiFi，当前不是 WiFi 网络"); return;
        }
        restoreUpdateVerifyFlag();
        for (Task t : tasks) {
            if (t.status == 2) {
                t.status = 0;
                if (!t.rangeOk) t.resetPos();   // P2-4：支持 Range 的保留分块进度，交给 alignChunkFiles 校验
            }
                        if (!t.rangeOk && t.status == 0) t.setPos(0, 0);   // BUG-068：不支持 Range 的只能重下，改同步写
        }
        appendLog("继续下载");
        saveSession();
        runSession();
    }

    private void retryFailed() {
        if (downloading) return;
        restoreUpdateVerifyFlag();   // P0-1：重试同样要恢复验签标记
        for (Task t : tasks) {
            if (t.status == 2) {
                t.status = 0;
                if (!t.rangeOk) t.resetPos();   // P2-4：支持 Range 的保留分块进度
            }
        }
        saveSession();
        runSession();
    }

    private void doCancel() {
        cancelled = true;
        pendingUpdateInstall = false;
        pendingUpdateAssetName = null;
        pendingUpdateSha256 = null;
        pendingUpdateTag = null;
        pendingUpdateReady = false;
        pendingUpdateReadyName = null;
        pendingUpdateInfo = null;
        cancelUpdateReadyNotification();
        prefs().edit().remove("update_ready").remove("update_ready_name")
                .remove("update_ready_uri").remove("update_ready_file")
                .remove("update_ready_sha").apply();
        if (!downloading) {
            cleanupParts();
            clearSession();
            setStatus("已取消");
            refreshControls();
        } else {
            appendLog("正在取消…");
        }
    }

    private void cleanupParts() {
        for (Task t : tasks) deleteTaskTemp(t);
    }

    private void startDlService() {
        Intent i = new Intent(this, DownloadService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
    }

    private void runSession() {
        cancelled = false;
        paused = false;
        downloading = true;
        throttle = new Throttle(sessionLimit);
        totalBytes = 0;
        long done = 0;
        for (Task t : tasks) {
            if (t.size > 0) totalBytes += t.size;
            done += t.downloaded();
        }
        doneBytes.set(done);
        progressBar.setProgress(totalBytes > 0 ? (int) Math.min(1000, done * 1000 / totalBytes) : 0);
        progressPct.setText(totalBytes > 0 ? String.format(Locale.ROOT, "%.0f%%", done * 100.0 / totalBytes) : "0%");
        applyPercentGradient();
        chunkCountBuilt = 0;
        taskRowBuilt = -1;
        if (speedChart != null) speedChart.clear();
        rebuildTaskRows();
        startDlService();
        maybeBatteryHint();   // Issue #16：一次性提示休眠冻结风险
        ui.post(new Runnable() {
            @Override public void run() { refreshControls(); }
        });

        final Runnable ticker = new Runnable() {
            @Override public void run() {
                if (!downloading) return;
                long now = System.currentTimeMillis();
                long d = doneBytes.get();
                double speed = 0;
                if (lastTickTime > 0 && now > lastTickTime) {
                    speed = (d - lastTickBytes) * 1000.0 / (now - lastTickTime);
                }
                lastTickBytes = d;
                lastTickTime = now;
                String pct = totalBytes > 0
                        ? String.format(Locale.ROOT, "%.1f%%", d * 100.0 / totalBytes)
                        : human(d);
                String eta = "";
                if (speed > 0 && totalBytes > d) {
                    eta = "  剩余约" + fmtDuration((long) ((totalBytes - d) / speed));
                }
                String s;
                if (paused) {
                    // Issue #17：暂停标记后 UI 明确"在等连接超时"，不再重复进度
                    s = "已标记暂停：等待当前连接超时后停止（最多约 20 秒）";
                } else {
                    s = currentFile + "  " + pct + "  " + human((long) speed) + "/s" + eta;
                }
                progressPct.setText(totalBytes > 0 ? pct : "—");
                applyPercentGradient();
                updateChunkBars();
                updateTaskRows();
                if (speedChart != null && speed > 0) speedChart.addPoint((float) speed);
                statusText.setText(s);
                if (totalBytes > 0) {
                    progressBar.setProgress((int) Math.min(1000, d * 1000 / totalBytes));
                }
                // BUG-070：旧 Activity 的 ticker 持有 Activity Context 传给服务通知，
                // 后台下载保活期间会连带持有整个窗口；通知更新只需 Application Context
                if (destroyed || isFinishing() || isDestroyed()) return;
                DownloadService.update(getApplicationContext(), s,
                        totalBytes > 0 ? (int) Math.min(1000, d * 1000 / totalBytes) : 0,
                        totalBytes > 0 ? 1000 : 0, true);
                ui.postDelayed(this, 500);
            }
        };
        lastTickTime = 0;
        lastTickBytes = doneBytes.get();
        ui.postDelayed(ticker, 500);

        final ExecutorService sessionPool = Executors.newFixedThreadPool(Math.max(sessionThreads, AUTO_CONCURRENCY) + 1);
        pool = sessionPool;
        sessionPool.submit(new Runnable() {
            @Override public void run() {
                try {
                int ok = 0, fail = 0;
                long start = System.currentTimeMillis();
                for (Task t : tasks) {
                    if (cancelled || paused) break;
                    if (t.status == 1) { ok++; continue; }
                    if (t.status == 3) continue;
                    currentFile = t.name;
                    try {
                        downloadTask(t);
                        if (cancelled || paused) break;
                        t.status = 1;
                        ok++;
                        saveSession();
                        addHistory(t.name, t.size, t.url);
                        appendLog("✔ " + t.name + " 已保存到下载目录");
                    } catch (Exception e) {
                        if (cancelled || paused) break;
                        if (e instanceof UpdateVerifyException) {
                            // 更新包自身校验失败：重试也不会通过，作废任务并记录坏资产，避免每次启动重复下载
                            t.status = 3;
                            fail++;
                            saveSession();
                            appendLog("✘ " + t.name + " 校验未通过，已放弃该版本：" + e.getMessage());
                            if (t.isUpdateAsset) {
                                String badKey = (pendingUpdateTag == null ? "" : pendingUpdateTag)
                                        + "|" + pendingUpdateAssetName;
                                prefs().edit().putString("update_bad_asset", badKey).apply();
                            }
                        } else {
                            t.status = 2;
                            fail++;
                            saveSession();
                            appendLog("✘ " + t.name + " 失败：" + e.getMessage());
                            logThrowable("下载失败 " + t.url, e);
                        }
                    }
                }
                final boolean wasPaused = paused;
                final boolean wasCancelled = cancelled;
                final int fok = ok, ffail = fail;
                final long elapsed = System.currentTimeMillis() - start;
                final long bytes = doneBytes.get();
                downloading = false;

                if (wasCancelled) {
                    cleanupParts();
                    clearSession();
                } else if (wasPaused) {
                    for (Task t : tasks) {
                        if (!t.rangeOk && t.status == 0) t.setPos(0, 0);   // BUG-067
                    }
                    saveSession();
                } else if (!hasUnfinished()) {
                    cleanupParts();
                    clearSession();
                } else {
                    saveSession();
                }
                DownloadService.stop(getApplicationContext());   // BUG-072：停止服务不需要 Activity Context

                ui.post(new Runnable() {
                    @Override public void run() {
                        // BUG-073：完成回调可能落在已销毁的 Activity 上并弹 Toast / 调起安装
                        if (destroyed || isFinishing() || isDestroyed()) return;
                        String msg;
                        if (wasCancelled) {
                            msg = "已取消";
                        } else if (wasPaused) {
                            msg = "已暂停，进度已保存，点「继续」接着下";
                        } else {
                            msg = "全部完成。成功 " + fok + " 个，失败 " + ffail + " 个";
                            if (elapsed > 0 && bytes > 0) {
                                msg += "，平均 " + human(bytes * 1000 / elapsed) + "/s";
                            }
                            if (ffail == 0 && totalBytes > 0) progressBar.setProgress(1000);
                            if (ffail == 0) { progressPct.setText("100%"); applyPercentGradient(); }
                            if (ffail == 0) {
                                DownloadService.update(getApplicationContext(), "下载完成：" + fok + " 个文件", 0, 0, false);   // BUG-071
                            }
                        }
                        statusText.setText(msg);
                        if (!wasCancelled && !wasPaused) {
                            Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                        }
                        if (!wasCancelled && !wasPaused && pendingUpdateInstall) {
                            final String doneTag = pendingUpdateTag;
                            final String doneAsset = pendingUpdateAssetName;
                            final String readySha = pendingUpdateSha256;   // P0-1：持久化期望摘要供安装前复核
                            pendingUpdateInstall = false;
                            pendingUpdateAssetName = null;
                            pendingUpdateSha256 = null;
                            pendingUpdateTag = null;
                            if (ffail == 0) {
                                // 记录“已下载未安装”的更新包：下次启动直接安装，不再重复下载（P2-4）
                                try {
                                    prefs().edit()
                                            .putString("update_ready", (doneTag == null ? "" : doneTag)
                                                    + "|" + doneAsset)
                                            .putString("update_ready_name", lastPublishedName)
                                            .putString("update_ready_uri",
                                                    lastPublishedUri == null ? "" : lastPublishedUri.toString())
                                            .putString("update_ready_file",
                                                    lastPublishedFile == null ? "" : lastPublishedFile.getAbsolutePath())
                                            .putString("update_ready_sha", readySha == null ? "" : readySha)
                                            .apply();
                                } catch (Exception ignored) {}
                                appendLog("自动更新：新版本下载完成");
                                if (activityResumed && !isFinishing() && !isDestroyed()) {
                                    pendingUpdateReady = false;
                                    pendingUpdateReadyName = null;
                                    beginUpdateInstall();
                                } else {
                                    // 不在前台：保留待安装标记，发通知，回到应用时 onResume 续装
                                    pendingUpdateReady = true;
                                    pendingUpdateReadyName = lastPublishedName;
                                    appendLog("自动更新：当前不在前台，回到应用后继续安装");
                                    notifyUpdateReady();
                                }
                            } else {
                                appendLog("自动更新：新版本下载失败或校验未通过，跳过自动安装");
                            }
                        }
                        refreshControls();
                    }
                });
                } finally {
                    if (pool == sessionPool) pool.shutdown();
                }
            }
        });
    }

    // ---------------- GitHub Release 直链解析 ----------------

    private static class ReleaseLink {
        final String owner, repo, tag, requestedName;
        ReleaseLink(String owner, String repo, String tag, String requestedName) {
            this.owner = owner; this.repo = repo; this.tag = tag; this.requestedName = requestedName;
        }
        boolean isLatest() { return tag == null || tag.isEmpty(); }
    }

    private static class ReleaseAsset {
        final String name, url, digest;
        final long size;
        ReleaseAsset(String name, String url, long size) { this(name, url, size, ""); }
        ReleaseAsset(String name, String url, long size, String digest) {
            this.name = name; this.url = url; this.size = size; this.digest = digest == null ? "" : digest;
        }
    }

    /** 若 URL 带镜像前缀，剥离出原始 github.com 地址 */
    private static String stripMirrorPrefix(String url) {
        if (url == null) return "";
        String u = url.trim();
        int i = u.indexOf("github.com/");
        if (i > 0 && !u.startsWith("https://github.com/") && !u.startsWith("http://github.com/")) {
            return "https://" + u.substring(i);
        }
        // BUG-020：明文 github.com 地址统一升级为 HTTPS
        if (u.startsWith("http://github.com/")) return "https://" + u.substring("http://".length());
        return u;
    }

    /** 识别 /releases/latest/download/{name} 与 /releases/download/{tag}/{name}，忽略 query */
    private static ReleaseLink parseReleaseLink(String url) {
        try {
            String u = url.trim().split("[?#]")[0];
            Matcher m = Pattern.compile("^https?://github\\.com/([^/]+)/([^/]+)/releases/latest/download/([^/]+)/?$").matcher(u);
            if (m.find()) return new ReleaseLink(m.group(1), m.group(2), null, decodePathSegment(m.group(3)));
            m = Pattern.compile("^https?://github\\.com/([^/]+)/([^/]+)/releases/download/([^/]+)/([^/]+)/?$").matcher(u);
            if (m.find()) return new ReleaseLink(m.group(1), m.group(2), decodePathSegment(m.group(3)), decodePathSegment(m.group(4)));
        } catch (Exception ignored) {}
        return null;
    }

    /** 识别 GitHub 项目/Release 页面地址（仓库页、releases、releases/latest、releases/tag/x），镜像前缀先剥离 */
    private static ReleaseLink parseProjectLink(String url) {
        try {
            String u = stripMirrorPrefix(url.trim()).split("[?#]")[0];
            Matcher m = Pattern.compile("^https?://github\\.com/([^/]+)/([^/]+)/releases/tag/([^/]+)/?$").matcher(u);
            if (m.find()) return new ReleaseLink(m.group(1), m.group(2), m.group(3), null);
            m = Pattern.compile("^https?://github\\.com/([^/]+)/([^/]+)/releases/latest/?$").matcher(u);
            if (m.find()) return new ReleaseLink(m.group(1), m.group(2), null, null);
            m = Pattern.compile("^https?://github\\.com/([^/]+)/([^/]+)/releases/?$").matcher(u);
            if (m.find()) return new ReleaseLink(m.group(1), m.group(2), null, null);
            m = Pattern.compile("^https?://github\\.com/([^/]+)/([^/]+?)(?:\\.git)?/?$").matcher(u);
            if (m.find()) return new ReleaseLink(m.group(1), m.group(2), null, null);
        } catch (Exception ignored) {}
        return null;
    }

    /**
     * 把 GitHub 项目地址解析成真实 Release 资产候选：API 优先 → HTML 回退 → 都没有时仅给 codeload 源码包（标注「源码包」）。
     * 绝不返回项目网页 URL 本身。
     */
    private LinkedHashMap<String, Candidate> resolveGithubProjectAssets(ReleaseLink rl) {
        LinkedHashMap<String, Candidate> out = new LinkedHashMap<>();
        String[] tagOut = new String[]{rl.tag == null ? "" : rl.tag};
        try {
            List<ReleaseAsset> assets = fetchReleaseAssets(rl, tagOut);
            for (ReleaseAsset a : assets) addCandidate(out, a.url, a.name);
            appendLog("项目解析：tag=" + (tagOut[0] == null || tagOut[0].isEmpty() ? "-" : tagOut[0])
                    + "，找到 " + out.size() + " 个 Release 资产");
            return out;
        } catch (Exception e) {
            appendLog("项目解析：未取得 Release 资产（" + rootMsg(e) + "），尝试源码包");
        }
        for (String br : new String[]{"main", "master"}) {
            String zip = "https://codeload.github.com/" + rl.owner + "/" + rl.repo + "/zip/refs/heads/" + br;
            SourceInfo si = probe(zip);
            if (si != null) {
                addCandidate(out, zip, rl.repo + "-" + br + ".zip");
                Candidate c = out.get(zip);
                if (c != null) c.note = "源码包";
            }
        }
        if (out.isEmpty()) {
            appendLog("项目解析：该项目暂无 Release 附件，也未找到可下载源码包");
        } else {
            appendLog("项目解析：该项目暂无 Release 附件，仅提供源码包候选（非可安装文件）");
        }
        return out;
    }

    /** 直连 GET 文本（不走镜像、不带 Range），失败重试 retries 次 */
    private String httpGetText(String urlStr, String accept, int retries) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt <= retries; attempt++) {
            try {
                return httpGetTextOnce(urlStr, accept);
            } catch (IOException e) {
                last = e;
                if (attempt < retries) {
                    try { Thread.sleep(600L * (attempt + 1)); } catch (InterruptedException ignored) {}
                }
            }
        }
        throw last;
    }

    private String httpGetTextOnce(String urlStr, String accept) throws IOException {
        String cur = urlStr;
        for (int i = 0; i < 6; i++) {
            HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(18000);
            c.setReadTimeout(18000);
            String ua = (accept != null && accept.contains("application/vnd.github")) ? "Shanzai/2.3" : UA;
            c.setRequestProperty("User-Agent", ua);
            c.setRequestProperty("Accept", accept);
            int code = c.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException("重定向缺少 Location");
                cur = new URL(new URL(cur), loc).toString();
                // BUG-042：GitHub API/HTML 抓取的重定向同样禁止降级到明文
                if (!isAllowedScheme(cur)) throw new IOException("重定向目标不是 HTTPS: " + hostOf(cur));
                continue;
            }
            try {
                if (code != 200) throw new IOException("HTTP " + code);
                InputStream in = c.getInputStream();
                try {
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[16384];
                    int n;
                    long total = 0;
                    while ((n = in.read(buf)) > 0) {
                        bos.write(buf, 0, n);
                        total += n;
                        if (total > 2 * 1024 * 1024) break; // 限制 2MB，防止异常页面占内存
                    }
                    return bos.toString("UTF-8");
                } finally {
                    try { in.close(); } catch (Exception ignored) {}   // P3-10：异常路径关流
                }
            } finally {
                c.disconnect();
            }
        }
        throw new IOException("重定向次数过多");
    }

    /** 获取页面：先走镜像（如开启），镜像失败退回直连 */
    private String fetchWithMirrorFallback(String url) throws IOException {
        String m = applyMirror(url, sessionMirrorOn, sessionMirrorPrefix);
        try {
            return httpGetText(m, "text/html", 2);
        } catch (IOException e) {
            if (!m.equals(url)) {
                appendLog("镜像解析页面失败，改用直连: " + e.getMessage());
                return httpGetText(url, "text/html", 2);
            }
            throw e;
        }
    }

    /** 获取 Release 资产列表：优先 GitHub API（直连），失败回退 HTML（可走镜像） */
    private List<ReleaseAsset> fetchReleaseAssets(ReleaseLink rl, String[] outTag) throws IOException {
        // a) API 直连
        try {
            String api = "https://api.github.com/repos/" + rl.owner + "/" + rl.repo + "/releases/"
                    + (rl.isLatest() ? "latest" : "tags/" + rl.tag);
            String json = httpGetText(api, "application/vnd.github+json", 2);
            JSONObject obj = new JSONObject(json);
            outTag[0] = obj.optString("tag_name", rl.tag == null ? "" : rl.tag);
            JSONArray arr = obj.optJSONArray("assets");
            List<ReleaseAsset> list = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    String name = o.optString("name", "");
                    String url = o.optString("browser_download_url", "");
                    long size = o.optLong("size", -1);
                    String digest = o.optString("digest", "");
                    if (!name.isEmpty() && !url.isEmpty()) list.add(new ReleaseAsset(name, url, size, digest));
                }
            }
            if (!list.isEmpty()) return list;
            throw new IOException("API 返回的资产列表为空");
        } catch (Exception apiErr) {
            String am = apiErr.getMessage();
            String hint = (am != null && am.contains("403")) ? "，可能触发 GitHub API 限流" : "";
            appendLog("GitHub API 解析失败(" + am + hint + ")，改用页面解析");
        }
        // b) HTML 回退
        String tag = rl.isLatest() ? null : rl.tag;
        if (rl.isLatest()) {
            String page = fetchWithMirrorFallback("https://github.com/" + rl.owner + "/" + rl.repo + "/releases/latest");
            Matcher m = Pattern.compile("releases/tag/([^\"?#/]+)").matcher(page);
            if (m.find()) tag = m.group(1);
            if (tag == null) throw new IOException("未能从页面识别最新 Release 版本号");
        }
        outTag[0] = tag;
        String frag = "https://github.com/" + rl.owner + "/" + rl.repo + "/releases/expanded_assets/" + tag;
        String html = fetchWithMirrorFallback(frag);
        List<ReleaseAsset> list = new ArrayList<>();
        Matcher hm = Pattern.compile("href=\"([^\"]*/releases/download/[^\"]+)\"").matcher(html);
        while (hm.find()) {
            String href = hm.group(1).replace("&amp;", "&");
            // BUG-021：HTML 里的绝对地址统一规范化，禁止明文资产进入下载队列
            String abs = href.startsWith("http://") ? "https://" + href.substring(7)
                    : href.startsWith("https://") ? href : "https://github.com" + href;
            String name = nameFromUrl(abs);
            if (!name.isEmpty()) list.add(new ReleaseAsset(name, abs, -1));
        }
        if (list.isEmpty()) throw new IOException("页面中未找到 Release 资产");
        return list;
    }

    private static String assetNames(List<ReleaseAsset> assets) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < assets.size() && i < 6; i++) {
            if (i > 0) sb.append(", ");
            sb.append(assets.get(i).name);
        }
        if (assets.size() > 6) sb.append(" 等" + assets.size() + "个");
        return sb.toString();
    }

    /** 按需求名匹配真实资产：精确 → latest 核心词 → 模糊唯一候选；失败抛出带候选列表的异常 */
    private static ReleaseAsset matchReleaseAsset(List<ReleaseAsset> assets, String requestedName) throws IOException {
        String req = requestedName == null ? "" : requestedName;
        String lreq = lower(req);
        for (ReleaseAsset a : assets) if (a.name.equalsIgnoreCase(req)) return a;
        int dot = lreq.lastIndexOf('.');
        String ext = dot >= 0 ? lreq.substring(dot) : "";
        String core = dot >= 0 ? lreq.substring(0, dot) : lreq;
        boolean isLatest = core.contains("latest");
        if (isLatest) {
            core = core.replace("latest", "");
            core = core.replaceAll("^[-_.]+", "").replaceAll("[-_.]+$", "");
        }
        if (core.isEmpty()) {
            throw new IOException("最新 Release 中未找到 " + req + "；候选：" + assetNames(assets));
        }
        List<ReleaseAsset> cands = new ArrayList<>();
        for (ReleaseAsset a : assets) {
            String an = lower(a.name);
            if (!an.endsWith(ext)) continue;
            if (!an.contains(core)) continue;
            cands.add(a);
        }
        if (cands.isEmpty()) {
            throw new IOException("最新 Release 中未找到 " + req + "；候选：" + assetNames(assets));
        }
        if (cands.size() == 1) return cands.get(0);
        if (isLatest) {
            List<ReleaseAsset> rel = new ArrayList<>();
            for (ReleaseAsset a : cands) {
                String an = lower(a.name);
                if (an.contains("-release.") || an.contains("release")) rel.add(a);
            }
            if (rel.size() == 1) return rel.get(0);
            if (rel.size() > 1) cands = rel;
            long max = -1; ReleaseAsset best = null; boolean tie = false;
            for (ReleaseAsset a : cands) {
                if (a.size > max) { max = a.size; best = a; tie = false; }
                else if (a.size == max && max > 0) tie = true;
            }
            if (best != null && max > 0 && !tie) return best;
            // P2-6：HTML 回退等 size 未知（-1）场景退化为取第一个候选，而非必然抛错
            if (max <= 0 && !cands.isEmpty()) return cands.get(0);
        }
        throw new IOException("未找到与 " + req + " 对应的唯一资产，请改用 Release 页面链接解析选择；候选：" + assetNames(cands));
    }

    /** 解析并匹配 Release 资产 */
    private ReleaseAsset resolveReleaseAsset(ReleaseLink rl) throws IOException {
        String[] tagOut = new String[]{rl.tag == null ? "" : rl.tag};
        List<ReleaseAsset> assets = fetchReleaseAssets(rl, tagOut);
        return matchReleaseAsset(assets, rl.requestedName);
    }

    /** 404 诊断：指定 tag 的资产解析也失败时，查仓库最新 Release 给出可操作提示；查不到返回空串 */
    private String diagnoseLatestRelease(ReleaseLink rl) {
        try {
            ReleaseLink latest = new ReleaseLink(rl.owner, rl.repo, null, rl.requestedName);
            String[] tagOut = new String[]{""};
            List<ReleaseAsset> assets = fetchReleaseAssets(latest, tagOut);
            String tag = tagOut[0] == null ? "" : tagOut[0];
            if (tag.isEmpty() && assets.isEmpty()) return "";
            StringBuilder sb = new StringBuilder("该 tag 或文件名可能不存在");
            if (!tag.isEmpty()) sb.append("；仓库最新 Release 为 ").append(tag);
            if (!assets.isEmpty()) sb.append("，可用资产：").append(assetNames(assets));
            sb.append("（请核对链接后重试）");
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** 把解析结果应用到任务：真实 URL、真实文件名、大小 */
    private void applyResolvedAsset(Task t, ReleaseLink rl, ReleaseAsset a) {
        boolean renamed = a.name != null && !a.name.isEmpty() && !a.name.equals(t.name);
        String oldUrl = t.url;
        boolean urlChanged = a.url != null && !a.url.isEmpty() && !a.url.equals(oldUrl);
        boolean sizeChanged = a.size > 0 && t.size > 0 && a.size != t.size;
        if (renamed || urlChanged || sizeChanged) {
            // BUG-017：换源/改名/变长后必须丢弃旧断点、校验器与临时文件，否则旧内容会被拼进新资产
            long dl = t.downloaded();
            if (dl > 0) doneBytes.addAndGet(-dl);
            if (renamed) deleteTaskTemp(t);
            deleteChunkFiles(t);
            t.clearValidators();
            t.pos = new long[]{0};
            t.rangeOk = false;
            if (renamed) t.name = sanitizeName(a.name);
            long oldSize = t.size;
            t.size = a.size > 0 ? a.size : -1;
            if (a.size > 0) totalBytes += (a.size - Math.max(0, oldSize));
        } else if (a.size > 0 && t.size <= 0) {
            t.size = a.size;
            totalBytes += a.size;
        }
        t.url = a.url;
        t.releaseRetryDone = true;
        if (renamed) appendLog("已将 " + rl.requestedName + " 自动匹配为 " + a.name);   // Issue #19：同名不刷日志
    }

    // ---------------- 下载引擎 ----------------

    /** 服务器忽略 Range（返回200整文件）时抛出，用于降级单流 */
    private static class NoRangeException extends IOException {
        NoRangeException(String m) { super(m); }
    }

    /** 404/403 等不可恢复错误：立即失败，不重试 */
    private static class FatalHttpException extends IOException {
        final int httpCode;   // 0=未携带；403/410 时触发切源/清缓存恢复路径（Issue #1 #9）
        FatalHttpException(String m) { super(m); httpCode = 0; }
        FatalHttpException(String m, int code) { super(m); httpCode = code; }
    }

    /** 重试次数用尽或数据不完整：明确失败，原因上报界面与通知 */
    private static class RetryExhaustedException extends IOException {
        RetryExhaustedException(String m) { super(m); }
    }


    private static void checkFatalHttp(int code) throws FatalHttpException {
        if (code == 404 || code == 410) {
            throw new FatalHttpException("文件不存在（HTTP " + code + "）：链接可能已失效，请改用 Release 页面链接解析后选择文件", code);
        }
        if (code == 401 || code == 403) {
            throw new FatalHttpException("服务器拒绝访问（HTTP " + code + "）：需要登录或链接已过期", code);
        }
    }

    private static boolean hasFatalHttp(Throwable e) {
        Throwable t = e;
        while (t != null) {
            if (t instanceof FatalHttpException) return true;
            t = t.getCause();
        }
        return false;
    }

    private static boolean hasNoRange(Throwable e) {
        Throwable t = e;
        while (t != null) {
            if (t instanceof NoRangeException) return true;
            t = t.getCause();
        }
        return false;
    }

    private void downloadTask(Task t) throws Exception {
        t.aborted = false;
        t.releaseRetryDone = false;
        // 指定 tag 的 releases/download/... 本身就是直链，直接下；
        // 只有 /releases/latest/download/... 这类需要先查 API 找真实 tag/资产。
        ReleaseLink rl = parseReleaseLink(stripMirrorPrefix(t.url));
        if (rl != null && rl.isLatest()) {
            try {
                ReleaseAsset a = resolveReleaseAsset(rl);
                if (a != null) applyResolvedAsset(t, rl, a);
            } catch (Exception e) {
                appendLog("Release 解析提示: " + e.getMessage());
            }
        }
        try {
            downloadTaskInner(t);
        } catch (Exception e) {
            // 原始链接下载仍 404 且属于 Release 直链、尚未二次解析：再解析重试一次
            if (rl != null && hasFatalHttp(e) && !t.releaseRetryDone) {
                t.releaseRetryDone = true;
                appendLog("下载返回 404，重新解析 Release 资产后重试: " + t.name);
                try {
                    ReleaseAsset a = resolveReleaseAsset(rl);
                    applyResolvedAsset(t, rl, a);
                    downloadTaskInner(t);
                } catch (Exception re) {
                    String diag = diagnoseLatestRelease(rl);
                    if (!diag.isEmpty()) {
                        appendLog("404 诊断: " + diag);
                        throw new IOException(diag + "（原始错误：" + rootMsg(re) + "）", re);
                    }
                    throw re;
                }
            } else {
                throw e;
            }
        }
    }

    private void downloadTaskInner(Task t) throws Exception {
        t.generation++;
        final String directUrl = t.url;
        // 源选择：手动镜像 > 自动并行测速得到的多个可用镜像 > 直连。
        // 镜像列表用于分块轮转；直连放最后兜底。
        List<String> mirrors = new ArrayList<>();
        if (sessionMirrorOn) {
            mirrors.add(applyMirror(directUrl, true, sessionMirrorPrefix));
        } else if (sessionAutoMirror && isGithubAsset(directUrl)) {
            mirrors.addAll(pickMirrors(directUrl));
        }
        if (mirrors.isEmpty()) mirrors.add(directUrl);
        String mirrorUrl = mirrors.get(0);

        SourceInfo infoM = probe(mirrorUrl);
        if (infoM == null && !mirrorUrl.equals(directUrl)) {
            // 主镜像探测失败：依次试列表里其它镜像，最后退回直连
            String chosen = null;
            SourceInfo retryInfo = null;
            for (int i = 1; i < mirrors.size(); i++) {
                retryInfo = probe(mirrors.get(i));
                if (retryInfo != null) { chosen = mirrors.get(i); break; }
            }
            if (retryInfo == null) {
                retryInfo = probe(directUrl);
                chosen = directUrl;
            }
            if (retryInfo != null) {
                appendLog("镜像不可用，改用 " + hostOf(chosen) + ": " + t.name);
                mirrorUrl = chosen;
                infoM = retryInfo;
                if (mirrorUrl.equals(directUrl)) {
                    mirrors.clear();
                    mirrors.add(directUrl);
                } else {
                    mirrors.remove(mirrorUrl);
                    mirrors.add(0, mirrorUrl);
                }
            } else {
                mirrorUrl = directUrl;
                mirrors.clear();
                mirrors.add(directUrl);
            }
        }
        // BUG-018：恢复「主镜像 vs 直连」一致性校验（v3.8 起 infoD 恒 null，整段是死代码）
        SourceInfo infoD = null;
        if (mirrors.size() > 1 && !mirrorUrl.equals(directUrl)) infoD = probe(directUrl);
        boolean consistent = true;
        if (infoD != null && infoM != null) {
            if (infoM.length > 0 && infoD.length > 0 && infoM.length != infoD.length) {
                consistent = false;
                appendLog("多源长度不一致（" + infoM.length + " vs " + infoD.length + "），改用主源单流: " + t.name);
            } else if (!infoM.etag.isEmpty() && !infoD.etag.isEmpty() && !infoM.etag.equals(infoD.etag)) {
                consistent = false;
                appendLog("多源 ETag 不一致，改用主源单流: " + t.name);
            }
        }

        long size = infoM != null ? infoM.length : -1;
        boolean rangeOk = infoM != null && infoM.acceptRanges && size > 0 && consistent;
        if (size > 0 && t.size > 0 && size != t.size) {
            long old = t.size;
            doneBytes.addAndGet(-t.downloaded());   // Issue #12：长度变更重下时同步扣减进度
            t.size = size;
            t.resetPos();
            t.etag = "";
            t.lastModified = "";
            t.finalUrl = "";
            deleteTaskTemp(t);
            totalBytes += (size - old);
        }
        if (size > 0 && t.size <= 0) {
            t.size = size;
            totalBytes += size;
        }
        t.rangeOk = rangeOk;
        if (infoM != null && infoM.finalUrl != null && !infoM.finalUrl.isEmpty()) {
            t.finalUrl = infoM.finalUrl;
        }
        // P1-9：把 probe 得到的 ETag/Last-Modified 写入 Task，避免会话恢复后 If-Range 为空
        if (infoM != null) {
            if (!t.etag.isEmpty() && !infoM.etag.isEmpty() && !t.etag.equals(infoM.etag)) {
                appendLog("源文件 ETag 已变化，重下: " + t.name);
                doneBytes.addAndGet(-t.downloaded());
                t.clearValidators();
                t.resetPos();
                deleteTaskTemp(t);
            } else {
                if (t.etag.isEmpty() && !infoM.etag.isEmpty()) t.etag = infoM.etag;
                if (t.lastModified.isEmpty() && !infoM.lastModified.isEmpty()) {
                    t.lastModified = infoM.lastModified;
                }
            }
        }

        if (t.size > 0) {
            long need = (long) (t.size * 2.2);
            long free = tmpDir().getUsableSpace();
            if (need > 0 && free < need) {
                throw new IOException("剩余空间不足：需要约 " + human(need) + "，剩余 " + human(free));
            }
        }

        int effThreads;
        if (sessionAutoThreads) {
            effThreads = pickThreadsByProbe(t, mirrorUrl, directUrl);
        } else {
            effThreads = Math.max(1, sessionThreads);
        }
        // 固定 2MB 分块：size 已知且支持 Range 时，分块数 = ceil(size / 2MB)
        if (rangeOk && t.size >= MIN_MULTI_SIZE) {
            long want = (t.size + CHUNK_BYTES - 1) / CHUNK_BYTES;
            if (want > 200000) want = 200000;
            int wantChunks = (int) Math.max(1, want);
            if (t.chunks() != wantChunks) {
                long oldDone = t.downloaded();
                if (oldDone > 0) doneBytes.addAndGet(-oldDone);
                deleteChunkFiles(t);
                t.pos = new long[wantChunks];
                t.resetPos();
            }
        } else if (!rangeOk && t.chunks() != 1) {
            long oldDone = t.downloaded();
            if (oldDone > 0) doneBytes.addAndGet(-oldDone);
            deleteChunkFiles(t);
            t.pos = new long[]{0};
        }
        File tmp = partFile(t);
        File parent = tmp.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();

        boolean multi = rangeOk && t.chunks() > 1;
        if (multi) {
            migrateLegacyPart(t);
            alignChunkFiles(t);
            List<Integer> todo = new ArrayList<>();
            for (int i = 0; i < t.chunks(); i++) {
                if (t.pos[i] <= t.end(i)) todo.add(i);
            }
            List<Future<?>> futures = new ArrayList<>();
            final CountDownLatch chunkDone = new CountDownLatch(todo.size());
            final AtomicInteger chunkStarted = new AtomicInteger(0);   // P2-2：跟踪已启动块数，避免 cancel 后 latch 白等
            final List<String> fMirrors = new ArrayList<>(mirrors);
            if (!fMirrors.contains(directUrl)) fMirrors.add(directUrl);
            final int concurrency = Math.max(1, Math.min(effThreads, AUTO_CONCURRENCY));
            final java.util.concurrent.Semaphore gate = new java.util.concurrent.Semaphore(concurrency);
            for (final int idx : todo) {
                futures.add(pool.submit(new Runnable() {
                    @Override public void run() {
                        chunkStarted.incrementAndGet();
                        boolean acquired = false;
                        try {
                            gate.acquire();
                            acquired = true;
                            downloadRange(t, idx, fMirrors, directUrl, chunkFile(t, idx));
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            throw new RuntimeException(ie);
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        } finally {
                            if (acquired) gate.release();
                            chunkDone.countDown();
                        }
                    }
                }));
            }
            Exception chunkError = null;
            boolean interrupted = false;
            try {
                for (Future<?> f : futures) {
                    try {
                        f.get();
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        interrupted = true;
                        break;
                    } catch (CancellationException ce) {
                        interrupted = true;
                        break;
                    } catch (ExecutionException ee) {
                        Throwable cause = ee.getCause() != null ? ee.getCause() : ee;
                        if (hasNoRange(cause)) {
                            chunkError = new NoRangeException("服务器不支持分块");
                        } else if (hasFatalHttp(cause)) {
                            chunkError = new FatalHttpException(rootMsg(cause));
                        } else {
                            chunkError = new IOException("分块下载失败: " + rootMsg(cause));
                        }
                        break;
                    }
                }
            } finally {
                if (chunkError != null || interrupted || paused || cancelled) {
                    t.aborted = true;
                    for (Future<?> f : futures) {
                        if (!f.isDone()) f.cancel(true);
                    }
                    // P2-2：未启动的块被 cancel 后不执行 run()，手动补齐 countDown，避免固定等满 35 秒
                    int notStarted = futures.size() - chunkStarted.get();
                    for (int i = 0; i < notStarted; i++) chunkDone.countDown();
                    awaitChunksQuietly(chunkDone, t);
                }
            }
            if (interrupted || paused || cancelled) return;
            if (chunkError != null) {
                if (hasNoRange(chunkError)) {
                    appendLog("服务器不支持分块，改单流下载: " + t.name);
                    long dl = t.downloaded();
                    if (dl > 0) doneBytes.addAndGet(-dl);
                    deleteChunkFiles(t);
                    t.rangeOk = false;
                    t.pos = new long[]{0};
                    t.aborted = false;
                    t.etag = "";
                    t.generation++;
                    multi = false;
                } else if (hasFatalHttp(chunkError)) {
                    throw new FatalHttpException(rootMsg(chunkError));
                } else {
                    throw new IOException(rootMsg(chunkError));
                }
            }
        }
        if (multi) {
            mergeChunks(t);
        } else {
            if (cancelled || paused) return;
            // #5 修复：进度已满且 part 文件完整时直接收尾，避免重试/恢复时 416 或全量重下
            if (t.size > 0 && t.pos[0] >= t.size) {
                if (tmp != null && tmp.exists() && tmp.length() == t.size) {
                    finalizeTask(t, tmp);
                    return;
                }
                // part 文件缺失或被截断：重置进度后正常单流重下
                if (t.pos[0] > 0) {
                    doneBytes.addAndGet(-t.pos[0]);
                    t.setPos(0, 0);   // BUG-069：part 缺失/截断后的进度归零改同步写
                }
                t.rangeOk = false;
            }
            if (t.pos[0] > 0 && !t.rangeOk) {
                doneBytes.addAndGet(-t.pos[0]);
                t.pos[0] = 0;
            }
            singleStream(t, mirrors, directUrl, tmp);
        }
        if (cancelled || paused) return;
        finalizeTask(t, tmp);
    }

    /** 单流下载：续传、失败重试（上限 MAX_RETRY）、镜像轮换、结束必须做长度校验 */
    private void singleStream(Task t, List<String> mirrorsIn, String directUrl, File tmp) throws Exception {
        final int gen = t.generation;
        List<String> candidates = new ArrayList<>();
        if (mirrorsIn != null) {
            for (String m : mirrorsIn) {
                if (m != null && !m.isEmpty() && !candidates.contains(m)) candidates.add(m);
            }
        }
        if (!candidates.contains(directUrl)) candidates.add(directUrl);
        int candIdx = 0;
        String url = candidates.get(0);
        int retry = 0;
        int totalFail = 0;
        int fatalSwitch = 0;
        while (true) {
            if (isChunkStopped(t, gen)) return;
            HttpURLConnection conn = null;
            try {
                long pos = t.pos[0];
                String ifRange = (!t.etag.isEmpty()) ? t.etag : t.lastModified;
                conn = open(url, pos > 0 ? "bytes=" + pos + "-" : null, ifRange);
                int code = conn.getResponseCode();
                noteValidators(t, conn);
                if (code == 200 && pos > 0) {
                    doneBytes.addAndGet(-pos);
                    pos = 0;
                    t.setPos(0, 0);   // BUG-066：服务器忽略 Range 时的进度归零同样走同步写
                }
                if (code != 200 && code != 206) {
                    checkFatalHttp(code);
                    throw new IOException("HTTP " + code);
                }
                long expected = -1;
                if (code == 206) {
                    checkRangeStart(conn, pos);
                    long total = parseContentRangeTotal(conn);
                    if (total > 0) expected = total;
                } else {
                    long len = contentLength(conn);
                    if (len == 0) {
                        if (t.size <= 0) t.size = 0;
                        return;
                    }
                    if (len > 0) expected = len;
                }
                if (expected > 0) {
                    if (t.size <= 0) {
                        t.size = expected;
                        totalBytes += expected;
                    } else if (t.size != expected) {
                        throw new IOException("远端文件长度变化（" + t.size + " -> " + expected + "），请重新解析后下载");
                    }
                }
                InputStream in = conn.getInputStream();
                RandomAccessFile raf = new RandomAccessFile(tmp, "rw");
                try {
                    if (pos == 0) raf.setLength(0);
                    raf.seek(pos);
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (isChunkStopped(t, gen)) return;
                        int w = n;
                        if (t.size > 0) {
                            long remain = t.size - pos;
                            if (remain <= 0) break;
                            if (w > remain) w = (int) remain;
                        }
                        raf.write(buf, 0, w);
                        pos += w;
                        t.setPos(0, pos);   // BUG-064：与 saveSession 的 synchronized(t) 读取对称
                        doneBytes.addAndGet(w);
                        throttle.consume(w);
                        saveSessionThrottled();
                    }
                    try { raf.getFD().sync(); } catch (Exception ignored) {}
                } finally {
                    try { raf.close(); } catch (Exception ignored) {}
                    try { in.close(); } catch (Exception ignored) {}
                }
                if (t.size > 0) {
                    if (pos != t.size) {
                        throw new IOException("单流数据不完整：已写入 " + pos + " / " + t.size + " 字节");
                    }
                } else {
                    if (pos <= 0) throw new IOException("单流未读到任何数据");
                    t.size = pos;
                }
                return;
            } catch (FatalHttpException e) {
                if (e.httpCode == 403 || e.httpCode == 410) {
                    fatalSwitch++;
                    if (fatalSwitch > candidates.size() * 2) throw e;
                    candIdx = (candIdx + 1) % candidates.size();
                    url = candidates.get(candIdx);
                    t.clearValidators();
                    appendLog("单流切换线路(HTTP " + e.httpCode + "): " + hostOf(url) + " " + t.name);
                    continue;
                }
                throw e;
            } catch (Exception e) {
                if (isChunkStopped(t, gen)) return;
                retry++;
                totalFail++;
                int fails = t.bumpConnFail();
                if (fails == 3 && !sessionMirrorOn) {
                    appendLog("提示：持续超时/失败，建议检查网络或开启镜像加速（抽屉 → 下载参数 → 镜像加速）");
                }
                if (totalFail > MAX_RETRY * Math.max(1, candidates.size())) {
                    throw new RetryExhaustedException("单流重试 " + totalFail + " 次仍失败（" + t.name + "）：" + rootMsg(e));
                }
                candIdx = (candIdx + 1) % candidates.size();
                url = candidates.get(candIdx);
                t.clearValidators();
                appendLog("单流重试/换线路(" + totalFail + ") " + hostOf(url) + " " + t.name + " @" + t.pos[0] + " : " + rootMsg(e));
                if (!backoffSleep(t, Math.min(retry, MAX_RETRY))) return;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
    }

    private static String rootMsg(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null) t = t.getCause();
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }

    /** 问题4：失败原因是否属于网络类（超时/连接失败/DNS 等），网络失败不应被归类成资产不存在 */
    private static boolean isNetworkError(String msg) {
        if (msg == null) return false;
        String m = msg.toLowerCase(Locale.ROOT);
        if (m.contains("网络失败") || m.contains("网络不可达")) return true;
        if (m.contains("超时") || m.contains("连接失败") || m.contains("网络异常")) return true;   // BUG-082：中文网络错误未归类
        String[] keys = {"timed out", "timeout", "etimedout", "failed to connect", "connect failed",
                "connect timed out", "connection refused", "connection reset", "unknownhost",
                "unable to resolve host", "network is unreachable", "no route to host",
                "broken pipe", "sockettimeout", "econnrefused", "econnreset", "ehostunreach",
                "handshake", "sslhandshake", "failed to host", "connection closed"};
        for (String k : keys) {
            if (m.contains(k)) return true;
        }
        return false;
    }

    /** 下载任务 t 的第 idx 块到独立临时文件（file = name.part.idx）。
     *  服务器忽略 Range 抛 NoRangeException；失败时在镜像列表里轮换，最后才用直连。 */
    private void downloadRange(Task t, int idx, List<String> mirrorsIn, String directUrl, File file) throws Exception {
        final int gen = t.generation;
        final long start = t.start(idx);
        final long end = t.end(idx);
        List<String> candidates = new ArrayList<>();
        if (mirrorsIn != null) {
            for (String m : mirrorsIn) {
                if (m != null && !m.isEmpty() && !candidates.contains(m)) candidates.add(m);
            }
        }
        if (!candidates.contains(directUrl)) candidates.add(directUrl);
        int candIdx = candidates.size() <= 1 ? 0 : idx % Math.min(candidates.size(), 3);
        String url = candidates.get(candIdx);
        int retry = 0;
        int totalFail = 0;
        int fatalSwitch = 0;
        RandomAccessFile raf = new RandomAccessFile(file, "rw");
        try {
            if (t.pos[idx] <= start) {
                try { raf.setLength(0); } catch (Exception ignored) {}
            }
            while (t.pos[idx] <= end) {
                if (isChunkStopped(t, gen)) return;
                HttpURLConnection conn = null;
                try {
                    long from = t.pos[idx];
                    // 不再使用 probe 缓存的 finalUrl（避免 302 后绕过镜像），分块请求不带 If-Range
                    conn = open(url, "bytes=" + from + "-" + end, null);
                    int code = conn.getResponseCode();
                    if (code == 200) {
                        if (candIdx + 1 < candidates.size()) {
                            candIdx++;
                            url = candidates.get(candIdx);
                            appendLog("线路忽略 Range，换下一线路: " + hostOf(url) + " 块" + (idx + 1));
                            continue;
                        }
                        throw new NoRangeException("服务器忽略Range");
                    }
                    if (code != 206) {
                        checkFatalHttp(code);
                        throw new IOException("HTTP " + code);
                    }
                    checkRangeStart(conn, from);
                    noteValidators(t, conn);
                    InputStream in = conn.getInputStream();
                    long got = 0;
                    try {
                        byte[] buf = new byte[65536];
                        int n;
                        while (t.pos[idx] <= end && (n = in.read(buf)) > 0) {
                            if (isChunkStopped(t, gen)) return;
                            long remain = end - t.pos[idx] + 1;
                            int w = (int) Math.min(n, remain);
                            raf.seek(t.pos[idx] - start);
                            raf.write(buf, 0, w);
                            t.addPos(idx, w);   // BUG-065：24 个分块线程的进度写入纳入对象锁
                            got += w;
                            doneBytes.addAndGet(w);
                            throttle.consume(w);
                            saveSessionThrottled();
                        }
                    } finally {
                        try { raf.getFD().sync(); } catch (Exception ignored) {}
                        try { in.close(); } catch (Exception ignored) {}
                    }
                    if (t.pos[idx] > end) return;
                    throw new IOException("分块数据不完整（块" + (idx + 1) + " 还剩 "
                            + (end - t.pos[idx] + 1) + " 字节，本次收到 " + got + "）");
                } catch (NoRangeException e) {
                    throw e;
                } catch (FatalHttpException e) {
                    if (e.httpCode == 403 || e.httpCode == 410) {
                        fatalSwitch++;
                        if (fatalSwitch > candidates.size() * 2) throw e;
                        candIdx = (candIdx + 1) % candidates.size();
                        url = candidates.get(candIdx);
                        t.clearValidators();
                        appendLog("分块切换线路(HTTP " + e.httpCode + "): " + hostOf(url) + " " + t.name + " 块" + (idx + 1));
                        continue;
                    }
                    throw e;
                } catch (Exception e) {
                    if (isChunkStopped(t, gen)) return;
                    retry++;
                    totalFail++;
                    int fails = t.bumpConnFail();
                    if (fails == 3 && !sessionMirrorOn) {
                        appendLog("提示：持续超时/失败，建议检查网络或开启镜像加速");
                    }
                    if (totalFail > MAX_RETRY * Math.max(1, candidates.size())) {
                        throw new RetryExhaustedException("分块重试 " + totalFail + " 次仍失败（"
                                + t.name + " 块" + (idx + 1) + "）：" + rootMsg(e));
                    }
                    candIdx = (candIdx + 1) % candidates.size();
                    url = candidates.get(candIdx);
                    t.clearValidators();
                    appendLog("分块重试/换线路(" + totalFail + ") " + hostOf(url) + " " + t.name
                            + " 块" + (idx + 1) + " @" + t.pos[idx] + " : " + rootMsg(e));
                    if (!backoffSleep(t, Math.min(retry, MAX_RETRY))) return;
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
        } finally {
            try { raf.getFD().sync(); } catch (Exception ignored) {}
            try { raf.close(); } catch (Exception ignored) {}
        }
    }

    /** 发布到公共下载目录：API>=29 走 MediaStore IS_PENDING 并复核字节数；API<29 同目录 .tmp 后 renameTo */
    private void publishToDownloads(File tmp, String name, long expectedLen) throws IOException {
        // #1 修复：0 字节文件是合法结果（服务器声明 Content-Length: 0）；仅负值视为非法
        if (expectedLen < 0) throw new IOException("待发布文件长度未知");
        if (Build.VERSION.SDK_INT >= 29) {
            Uri uri = null;
            try {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, uniqueName(name));
                values.put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream");
                values.put(MediaStore.Downloads.IS_PENDING, 1);
                uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) throw new IOException("无法在下载目录创建条目");
                OutputStream out = getContentResolver().openOutputStream(uri);
                if (out == null) throw new IOException("无法打开下载目录输出流");
                long written;
                try {
                    written = copyAndCount(tmp, out);
                    out.flush();
                } finally {
                    try { out.close(); } catch (Exception ignored) {}
                }
                if (written != expectedLen) {
                    throw new IOException("写入下载目录的字节数不符：期望 " + expectedLen + "，实际 " + written);
                }
                values.clear();
                values.put(MediaStore.Downloads.IS_PENDING, 0);
                int rows = getContentResolver().update(uri, values, null, null);
                if (rows <= 0) throw new IOException("无法提交下载目录条目");
                lastPublishedUri = uri;
                lastPublishedFile = null;
                lastPublishedName = name;
                uri = null;   // 提交成功，不在 finally 里删除
            } finally {
                if (uri != null) {
                    try { getContentResolver().delete(uri, null, null); } catch (Exception ignored) {}
                    appendLog("下载目录残留条目已清理: " + name);
                }
            }
        } else {
            File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建下载目录");
            File dst = new File(dir, uniqueName(name));
            File tmpOut = new File(dir, dst.getName() + ".tmp");
            boolean ok = false;
            FileOutputStream out = null;
            try {
                out = new FileOutputStream(tmpOut);
                long written = copyAndCount(tmp, out);
                out.flush();
                try { out.getFD().sync(); } catch (Exception ignored) {}
                out.close();
                out = null;
                if (written != expectedLen) {
                    throw new IOException("写入下载目录的字节数不符：期望 " + expectedLen + "，实际 " + written);
                }
                if (dst.exists() && !dst.delete()) throw new IOException("无法覆盖同名文件: " + dst.getName());
                if (!tmpOut.renameTo(dst)) {
                    // BUG-063：手动下载发布路径同样在重命名失败时残留临时文件
                    try { tmpOut.delete(); } catch (Exception ignored) {}
                    throw new IOException("重命名失败: " + dst.getName());
                }
                ok = true;
                lastPublishedUri = null;
                lastPublishedFile = dst;
                lastPublishedName = dst.getName();
            } finally {
                if (out != null) {
                    try { out.close(); } catch (Exception ignored) {}
                }
                if (!ok && tmpOut.exists()) {
                    try { tmpOut.delete(); } catch (Exception ignored) {}
                }
            }
        }
    }

    private String uniqueName(String name) {
        int dot = name.lastIndexOf('.');
        String stamp = String.valueOf(System.currentTimeMillis()) + "_"
                + Integer.toHexString((int) (Math.random() * 0xFFFFFF));
        if (dot > 0) return name.substring(0, dot) + "_" + stamp + name.substring(dot);
        return name + "_" + stamp;
    }



    // ---------------- 自动更新：每次启动检查仓库最新 Release 并下载 APK ----------------

    /** 更新包自身校验失败（包名/版本/签名不符）：重试也不会通过，直接放弃该资产 */
    private static class UpdateVerifyException extends IOException {
        UpdateVerifyException(String msg) { super(msg); }
    }

    private static String sha256Hex(byte[] data) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(data);
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte x : d) sb.append(String.format(Locale.ROOT, "%02x", x & 0xff));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            return "";
        }
    }

    private static class UpdateInfo {
        int versionCode;
        String tag;
        String assetName;
        String url;
        long size;
        String sha256;   // 来自 Release API 的 digest（可能为空，为空时跳过校验）
    }

    /** 从 tag / 资产文件名中取 vcNN 的版本码，取不到返回 -1 */
    private static int parseVc(String s) {
        if (s == null) return -1;
        Matcher m = Pattern.compile("(?i)\\bvc(\\d+)").matcher(s);   // P3-3：加词边界，避免 xavc99 之类误判
        int best = -1;
        while (m.find()) {
            try {
                int v = Integer.parseInt(m.group(1));
                if (v > best) best = v;
            } catch (NumberFormatException ignored) {}
        }
        return best;
    }

    @SuppressWarnings("deprecation")
    private int currentVersionCode() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= 28) return (int) pi.getLongVersionCode();
            return pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    private String currentVersionName() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return pi.versionName == null ? "?" : pi.versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private static void copyFileTo(File src, File dst) throws IOException {
        InputStream in = new FileInputStream(src);
        OutputStream out = new FileOutputStream(dst);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
        } finally {
            try { in.close(); } catch (Exception ignored) {}
            try { out.close(); } catch (Exception ignored) {}
        }
    }

    /**
     * 校验下载到的更新包自身：包名一致、包内 versionCode 高于当前版本、签名证书指纹匹配。
     * 复制到内部缓存再解析，避免外部存储路径在部分 ROM 上取不到包信息。
     * 包信息不符抛 UpdateVerifyException（确定性失败）；读取/解析 IO 异常抛普通 IOException（可重试）。
     */
    @SuppressWarnings("deprecation")
    private int verifyUpdateApk(File apk) throws IOException {
        File probe = new File(getCacheDir(), "update_verify_" + System.currentTimeMillis() + ".apk");
        try {
            copyFileTo(apk, probe);
            int flags = Build.VERSION.SDK_INT >= 28
                    ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
            PackageInfo pi;
            try {
                pi = getPackageManager().getPackageArchiveInfo(probe.getAbsolutePath(), flags);
            } catch (Exception e) {
                throw new IOException("解析安装包失败: " + e.getMessage());
            }
            if (pi == null) throw new IOException("无法解析安装包（文件可能损坏或不是 APK）");
            if (!getPackageName().equals(pi.packageName)) {
                throw new UpdateVerifyException("安装包包名不符: " + pi.packageName);
            }
            int vc = Build.VERSION.SDK_INT >= 28 ? (int) pi.getLongVersionCode() : pi.versionCode;
            int cur = currentVersionCode();
            if (vc <= cur) {
                throw new UpdateVerifyException("安装包 versionCode 未高于当前版本（包内 vc" + vc
                        + "，当前 vc" + cur + "）");
            }
            Signature[] sigs = null;
            if (Build.VERSION.SDK_INT >= 28) {
                if (pi.signingInfo != null) sigs = pi.signingInfo.getApkContentsSigners();
            } else {
                sigs = pi.signatures;
            }
            if (sigs == null || sigs.length == 0) throw new IOException("安装包缺少签名信息");
            // BUG-033：校验全部签名者，而不是只看 sigs[0]
            for (Signature sg : sigs) {
                String certSha = sha256Hex(sg.toByteArray());
                if (!UPDATE_CERT_SHA256.equalsIgnoreCase(certSha)) {
                    throw new UpdateVerifyException("安装包签名证书指纹不匹配: " + certSha);
                }
            }
            return vc;
        } finally {
            try { if (probe.exists()) probe.delete(); } catch (Exception ignored) {}
        }
    }

    /** 读取仓库最新 Release，取 APK 资产与版本码（API 失败时 fetchReleaseAssets 会回退 HTML 解析） */
    private UpdateInfo fetchLatestUpdate() throws Exception {
        String[] tagOut = new String[]{""};
        List<ReleaseAsset> assets = fetchReleaseAssets(
                new ReleaseLink(UPDATE_OWNER, UPDATE_REPO, null, null), tagOut);
        String tag = tagOut[0] == null ? "" : tagOut[0];
        ReleaseAsset best = null;
        int bestVc = -1;
        for (ReleaseAsset a : assets) {
            if (a.name == null || !lower(a.name).endsWith(".apk")) continue;
            int vc = parseVc(a.name);
            if (best == null || vc > bestVc || (vc == bestVc && a.size > best.size)) {
                best = a;
                bestVc = vc;
            }
        }
        if (best == null) throw new IOException("最新 Release(" + tag + ") 中没有 APK 资产");
        int vc = parseVc(tag);
        if (vc < 0) vc = bestVc;
        if (vc < 0) throw new IOException("无法从版本标签识别 versionCode: " + tag);
        UpdateInfo info = new UpdateInfo();
        info.tag = tag;
        info.versionCode = vc;
        info.assetName = best.name;
        info.url = best.url;
        info.size = best.size;
        String dg = lower(best.digest);
        if (dg.startsWith("sha256:")) info.sha256 = dg.substring("sha256:".length()).trim();
        return info;
    }

    /** 每次启动调用一次：检查仓库最新 Release，比当前版本新则自动用内置下载引擎下载并引导安装 */
    private void autoCheckUpdate() {
        if (!prefs().getBoolean("auto_update", true)) {
            appendLog("自动更新已关闭，跳过检查");
            return;
        }
        if (updateCheckStarted || updateChecking) return;
        if (launchedFromShare) {
            appendLog("本次由分享启动，跳过自动更新");
            return;
        }
        updateCheckStarted = true;
        checkUpdateNow(false);
    }

    /** 手动按钮与自动检查共用：真正发起检查，并把结果直接显示在界面上 */
    private void checkUpdateNow(final boolean manual) {
        if (updateChecking) {
            toast("正在检查更新，请稍候");
            return;
        }
        updateChecking = true;
        if (manual) manualCheckActive = true;
        setStatus("正在检查更新…");
        appendLog(manual ? "手动检查更新" : "启动时自动检查更新");
        if (manual) toast("正在检查更新…");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final UpdateInfo info = fetchLatestUpdate();
                    final int cur = currentVersionCode();
                    ui.post(new Runnable() {
                        @Override public void run() {
                            manualCheckActive = false;   // Issue #14：先复位，Activity 销毁提前 return 也不卡死标志
                            if (isFinishing() || isDestroyed()) {
                                updateCheckFailed = false;
                                lastCheckFailTime = 0L;
                                return;
                            }
                            updateCheckFailed = false;
                            lastCheckFailTime = 0L;
                            if (info.versionCode <= cur) {
                                String msg = "已是最新版本 " + currentVersionName()
                                        + " (vc" + cur + ")，仓库最新 " + info.tag;
                                setStatus(msg);
                                if (manual) toast(msg);
                                appendLog("自动更新：" + msg);
                            } else {
                                appendLog("自动更新：发现新版本 " + info.tag + " (vc"
                                        + info.versionCode + ")，资产 " + info.assetName
                                        + " " + human(info.size));
                                if (manual) toast("发现新版本 " + info.tag + "，开始下载");
                                onUpdateFound(info);
                            }
                            manualCheckActive = false;
                        }
                    });
                } catch (final Exception e) {
                    ui.post(new Runnable() {
                        @Override public void run() {
                            // BUG-096：检查失败的回调无生命周期守卫，且只用表层异常信息
                            if (destroyed || isFinishing() || isDestroyed()) {
                                updateCheckFailed = false; lastCheckFailTime = 0L;
                                manualCheckActive = false; return;
                            }
                            String reason = rootMsg(e);
                            String msg = "检查更新失败：" + reason;
                            setStatus(msg);
                            toast(msg);
                            appendLog("自动更新检查失败: " + reason);
                            updateCheckFailed = true;
                            lastCheckFailTime = System.currentTimeMillis();
                            updateCheckStarted = false;   // 允许回前台时重试
                            manualCheckActive = false;
                        }
                    });
                } finally {
                    updateChecking = false;
                }
            }
        }).start();
    }

    /** 检查通过但当前不适合下载时，把原因显示在界面上（手动检查时再弹提示） */
    private void updateSkip(String reason) {
        appendLog("自动更新：" + reason);
        setStatus("自动更新：" + reason);
        if (manualCheckActive) toast(reason);
    }

    /** 主线程：确认当前没有在进行别的操作后，把新版本 APK 交给内置下载流程 */
    private void onUpdateFound(final UpdateInfo info) {
        if (isFinishing() || isDestroyed()) return;
        String badKey = (info.tag == null ? "" : info.tag) + "|" + info.assetName;
        if (badKey.equals(prefs().getString("update_bad_asset", ""))) {
            updateSkip("该版本安装包上次校验未通过，已跳过（" + info.tag + "）");
            return;
        }
        // 上次已下载但未安装的更新包：直接安装，不再重复下载（P2-4）
        if (badKey.equals(prefs().getString("update_ready", ""))) {
            if (restoreReadyInstall()) {
                appendLog("自动更新：检测到已下载未安装的 " + info.assetName + "，直接安装");
                setStatus("自动更新：正在安装已下载的 " + info.assetName);
                if (manualCheckActive) toast("已下载未安装，正在调起安装");
                beginUpdateInstall();
            } else {
                appendLog("自动更新：已下载的更新包已不存在，将重新下载");
                setStatus("自动更新：重新下载新版本");
                prefs().edit().remove("update_ready").remove("update_ready_name")
                        .remove("update_ready_uri").remove("update_ready_file")
                        .remove("update_ready_sha").apply();
            }
            return;
        }
        if (downloading) {
            updateSkip("有下载任务进行中，跳过本次自动更新");
            return;
        }
        if (wifiCheck.isChecked() && !isWifi()) {
            updateSkip("已勾选仅 WiFi，当前不是 WiFi，跳过");
            return;
        }
        // Android 6–9 首次没有存储权限：暂存更新信息，用户授权后在回调里继续（P2-3）
        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT < 29
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            pendingUpdateInfo = info;
            updateSkip("需要存储权限，授权后继续");
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
            return;
        }
        if (hasUnfinished()) {
            Task mine = null;
            boolean onlyMine = true;
            for (Task t : tasks) {
                if (t.status == 1 || t.status == 3) continue;
                // 上次失败的更新任务（status==2）只要名字等于本次更新资产，就视为可续任务（P1-2）
                if (mine == null && t.name != null && t.name.equals(info.assetName)
                        && (t.status == 0 || t.status == 2)) {
                    mine = t;
                } else {
                    onlyMine = false;
                }
            }
            if (onlyMine && mine != null) {
                appendLog("自动更新：继续上次未完成的新版本下载");
                setStatus("自动更新：继续上次未完成的新版本下载");
                pendingUpdateAssetName = info.assetName;
                pendingUpdateSha256 = info.sha256;
                pendingUpdateTag = info.tag;
                pendingUpdateInstall = true;
                doResume();
                if (!downloading) {
                    pendingUpdateInstall = false;
                    pendingUpdateAssetName = null;
                    pendingUpdateSha256 = null;
                    pendingUpdateTag = null;
                }
            } else {
                // Issue #20：旧版本更新包卡住会挡住新版本，给出可操作的出路
                String stuck = "";
                int stuckVc = -1;
                for (Task t : tasks) {
                    if (t.status == 1 || t.status == 3) continue;
                    if (t.name == null || t.name.equals(info.assetName)) continue;
                    int v = parseVc(t.name);
                    if (v > 0 && v < info.versionCode) { stuck = t.name; stuckVc = v; break; }
                }
                if (stuckVc > 0) {
                    updateSkip("旧版本更新任务「" + stuck + "」未完成且已挡住新版本下载 —— 点「取消」清掉它，再点 ↻ 重新检查");
                } else {
                    updateSkip("有未完成的其他下载任务，跳过本次自动更新 —— 可先取消或继续旧任务");
                }
            }
            return;
        }
        // 剪贴板自动填入的内容不算“用户输入”，只有用户自己填的才跳过（P1-1）
        String in = urlInput.getText().toString().trim();
        boolean untouchedAuto = autoFilledInput != null && autoFilledInput.equals(in)
                && candidates.isEmpty();
        if (!in.isEmpty() && !untouchedAuto) {
            updateSkip("输入框已有用户内容，跳过本次自动更新");
            return;
        }
        if (untouchedAuto) {
            appendLog("自动更新：输入框为剪贴板自动填入，改为下载新版本");
            setStatus("自动更新：开始下载新版本");
            urlInput.setText("");
        }
        autoFilledInput = null;
        pendingUpdateAssetName = info.assetName;
        pendingUpdateSha256 = info.sha256;
        pendingUpdateTag = info.tag;
        pendingUpdateInstall = true;
        urlInput.setText(info.url);
        candidates.clear();
        checkBoxes.clear();
        resultList.removeAllViews();
        candidates.add(new Candidate(info.url, info.assetName, info.size));
        showCandidates();
        appendLog("自动更新：开始下载 " + info.assetName + "（vc" + info.versionCode + "）");
        autoStartingUpdate = true;
        try {
            startDownload();
        } finally {
            autoStartingUpdate = false;
        }
        if (!downloading) {
            pendingUpdateInstall = false;
            pendingUpdateAssetName = null;
            pendingUpdateSha256 = null;
            pendingUpdateTag = null;
            updateSkip("下载未能启动（可能缺少权限或被其他任务占用）");
        } else {
            // P0-2：自动更新不留自身 URL 在输入框，否则下次启动会判定「用户内容」永久跳过自动更新
            urlInput.setText("");
            candidates.clear();
            checkBoxes.clear();
            resultList.removeAllViews();
            autoFilledInput = null;
            toast("发现新版本 " + info.tag + "，正在自动下载");
        }
    }

    /** 从 prefs 恢复上次下载完成的更新包落点，有效返回 true 并填充 lastPublished* 字段 */
    private boolean restoreReadyInstall() {
        lastPublishedUri = null;
        lastPublishedFile = null;
        lastPublishedName = prefs().getString("update_ready_name", "");
        String uriS = prefs().getString("update_ready_uri", "");
        if (!uriS.isEmpty()) {
            android.os.ParcelFileDescriptor pfd = null;
            try {
                Uri u = Uri.parse(uriS);
                pfd = getContentResolver().openFileDescriptor(u, "r");
                if (pfd != null) { lastPublishedUri = u; return true; }
            } catch (Exception ignored) {
            } finally {
                try { if (pfd != null) pfd.close(); } catch (Exception ignored) {}
            }
        }
        String fileS = prefs().getString("update_ready_file", "");
        if (!fileS.isEmpty()) {
            File f = new File(fileS);
            if (f.exists() && f.length() > 0) {
                lastPublishedFile = f;
                return true;
            }
        }
        return false;
    }

    /**
     * P0-1：安装前强制完整性复核，与任务标记 isUpdateAsset 解耦。
     * 覆盖全部安装入口（下载完成自动安装、进程重启恢复、onResume 续装、权限授予回调）。
     * 把已发布到下载目录的安装包复制到内部缓存，重新校验包名/versionCode/签名证书指纹，
     * 并在存在 GitHub API 摘要时比对整包 SHA-256。返回 null 表示通过，否则返回阻止安装的原因。
     */
    private String recheckUpdatePackage(Uri uri, File file, String wantSha) {
        File probe = new File(getCacheDir(), "update_recheck.apk");
        InputStream in = null;
        OutputStream out = null;
        try {
            if (uri != null) {
                in = getContentResolver().openInputStream(uri);
                if (in == null) return "无法读取已下载的安装包（下载目录条目不可访问）";
            } else {
                if (file == null || !file.exists()) return "已下载的安装包不存在";
                in = new FileInputStream(file);
            }
            out = new FileOutputStream(probe);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
            out.close(); out = null;
            in.close(); in = null;
            if (probe.length() <= 0) return "已下载的安装包为空";
            verifyUpdateApk(probe);   // 包名一致 + 包内 versionCode 更高 + 签名证书指纹匹配
            if (wantSha != null && !wantSha.isEmpty()) {
                String got = sha256File(probe);
                if (!wantSha.equalsIgnoreCase(got)) {
                    return "安装包 SHA-256 校验失败：期望 " + wantSha + "，实际 " + got;
                }
            }
            return null;
        } catch (Exception e) {
            return "安装包完整性复核失败：" + (e.getMessage() == null ? e.toString() : e.getMessage());
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            try { if (out != null) out.close(); } catch (Exception ignored) {}
            try { if (probe.exists()) probe.delete(); } catch (Exception ignored) {}
        }
    }

    /** 新版本下载完成：先复核完整性，再确认可安装未知应用，最后调起系统安装器 */
    private void beginUpdateInstall() {
        cancelUpdateReadyNotification();
        final Uri uri = lastPublishedUri;
        final File file = lastPublishedFile;
        if (uri == null && file == null) {
            appendLog("自动更新：未找到已下载的安装包");
            toast("新版本已下载，请到下载目录手动安装");
            return;
        }
        installUri = uri;
        installFile = file;
        final String wantSha = prefs().getString("update_ready_sha", "");
        final String readyKey = prefs().getString("update_ready", "");
        appendLog("自动更新：安装前复核安装包完整性…");
        // 后台线程执行整包复制与解析，避免主线程 ANR（参见巡检报告 P1-3）
        new Thread(new Runnable() {
            @Override public void run() {
                final String err = recheckUpdatePackage(uri, file, wantSha);
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (destroyed || isFinishing() || isDestroyed()) return;
                        if (err != null) {
                            installUri = null;
                            installFile = null;
                            prefs().edit().putString("update_bad_asset", readyKey)
                                    .remove("update_ready").remove("update_ready_name")
                                    .remove("update_ready_uri").remove("update_ready_file")
                                    .remove("update_ready_sha").apply();
                            cancelUpdateReadyNotification();
                            pendingUpdateReady = false;
                            pendingUpdateReadyName = null;
                            appendLog("自动更新：安装前复核未通过，已阻止安装：" + err);
                            setStatus("自动更新：安装包校验未通过，已阻止安装");
                            toast("自动更新：安装包校验未通过，已阻止安装");
                            return;
                        }
                        appendLog("自动更新：安装前复核通过（签名指纹与摘要一致）");
                        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
                            appendLog("自动更新：尚未允许安装未知应用，弹出引导");
                            showInstallPermissionDialog();
                            return;
                        }
                        launchInstaller();
                    }
                });
            }
        }, "update-recheck").start();
    }

    private void showInstallPermissionDialog() {
        if (isFinishing() || isDestroyed()) return;
        new AlertDialog.Builder(this)
                .setTitle("安装新版本")
                .setMessage("新版本安装包已下载完成。\n请允许「闪载」安装应用：进入设置后打开「允许来自此来源的应用」，返回本应用会自动继续安装。")
                .setPositiveButton("前往设置", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        pendingInstallAfterGrant = true;
                        try {
                            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + getPackageName())));
                        } catch (Exception e) {
                            pendingInstallAfterGrant = false;
                            logThrowable("打开未知来源设置失败", e);
                            toast("请到系统设置中允许本应用安装应用");
                        }
                    }
                })
                .setNegativeButton("稍后", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        appendLog("自动更新：用户暂缓安装，可到下载目录手动安装");
                    }
                })
                .show();
    }

    private void launchInstaller() {
        Uri uri = null;
        if (Build.VERSION.SDK_INT >= 29 && installUri != null) {
            uri = installUri;
        } else if (installFile != null) {
            uri = UpdateFileProvider.uriFor(installFile);
        } else {
            uri = installUri;
        }
        if (uri == null) {
            toast("安装包不可用，请到下载目录手动安装");
            return;
        }
        pendingInstallAfterGrant = false;
        Intent it = new Intent(Intent.ACTION_VIEW);
        it.setDataAndType(uri, "application/vnd.android.package-archive");
        it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(it);
            appendLog("自动更新：已调起系统安装器 " + lastPublishedName);
            toast("新版本已下载完成，请按系统提示安装");
        } catch (Exception e) {
            logThrowable("调起安装器失败", e);
            toast("无法调起安装器，请到下载目录手动安装");
        }
    }

    private static final int NOTIFY_UPDATE_READY = 3;

    /** 后台下载完成时发可点击通知，点一下回到应用继续安装 */
    private void notifyUpdateReady() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                return;   // 未授权通知：回到应用时 onResume 仍会继续安装
            }
            // BUG-098：连续发现多个新版本时旧「可安装」通知不取消，通知栏堆积误导用户
            nm.cancel(NOTIFY_UPDATE_READY);
            String chId = "shanzai_update";
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(chId, "版本更新",
                        NotificationManager.IMPORTANCE_DEFAULT);
                nm.createNotificationChannel(ch);
            }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            Intent open = new Intent(this, MainActivity.class);
            open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(this, 3, open, flags);
            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, chId);
            else { b = new Notification.Builder(this).setPriority(Notification.PRIORITY_DEFAULT); }
            b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("新版本已下载完成")
                    .setContentText("点一下打开闪载并安装新版本")
                    .setAutoCancel(true)
                    .setContentIntent(pi);
            nm.notify(NOTIFY_UPDATE_READY, b.build());
        } catch (Exception e) {
            logThrowable("发送更新完成通知失败", e);
        }
    }

    private void cancelUpdateReadyNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIFY_UPDATE_READY);
        } catch (Exception ignored) {}
    }

    // ---------------- 订阅式常驻更新（MAA / 终末地） ----------------

    private File subFile() { return new File(getFilesDir(), "auto_update_subscriptions.json"); }

    private Subscription newSub(String name) {
        Subscription s = new Subscription();
        s.id = prefs().getLong("sub_next_id", 1L);
        prefs().edit().putLong("sub_next_id", s.id + 1L).apply();
        s.name = name;
        return s;
    }

    private void loadSubscriptions() {
        subscriptions.clear();
        try {
            File f = subFile();
            if (!f.exists()) {
                // 新装：由预置播种统一写入 4 条默认常驻订阅
                seedPresetSubscriptionsIfNeeded();
                return;
            }
            BufferedReader r = new BufferedReader(new FileReader(f));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
            JSONArray arr = new JSONArray(sb.toString());
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Subscription s = new Subscription();
                s.id = o.optLong("id", 0);
                s.name = o.optString("name", "订阅");
                s.url = o.optString("url", "");
                s.enabled = o.optBoolean("enabled", true);
                s.wifiOnly = o.optBoolean("wifiOnly", false);
                s.autoDownload = o.optBoolean("autoDownload", true);
                s.matchRules = o.optString("matchRules", "");
                s.assetName = o.optString("assetName", "");
                s.assetUrl = o.optString("assetUrl", "");
                s.tag = o.optString("tag", "");
                s.etag = o.optString("etag", "");
                s.lastModified = o.optString("lastModified", "");
                s.length = o.optLong("length", -1);
                s.sha256 = o.optString("sha256", "");
                s.localPath = o.optString("localPath", "");
                s.lastDownloadName = o.optString("lastDownloadName", "");
                s.lastDownloadPath = o.optString("lastDownloadPath", "");
                s.lastCheck = o.optLong("lastCheck", 0);
                s.state = o.optString("state", "未配置");
                s.error = o.optString("error", "");
                s.presetKey = o.optString("presetKey", "");
                s.assetType = o.optString("assetType", "");
                s.expectedPkg = o.optString("expectedPkg", "");
                s.pendingName = o.optString("pendingName", "");
                s.pendingUrl = o.optString("pendingUrl", "");
                s.pendingTag = o.optString("pendingTag", "");
                s.pendingEtag = o.optString("pendingEtag", "");
                s.pendingLm = o.optString("pendingLm", "");
                s.pendingLen = o.optLong("pendingLen", -1);
                s.downloadedTag = o.optString("downloadedTag", "");
                s.downloadedAsset = o.optString("downloadedAsset", "");
                s.lastLocalPath = o.optString("lastLocalPath", "");
                s.lastSha256 = o.optString("lastSha256", "");
                s.lastError = o.optString("lastError", "");
                s.lastAttemptTime = o.optLong("lastAttemptTime", 0);
                s.nextRetryTime = o.optLong("nextRetryTime", 0);
                s.holdTag = o.optString("holdTag", "");
                // 旧配置迁移：老版本基线只在下载成功后提交，已有 sha256/localPath 视为该版本已下载
                if (s.downloadedTag.isEmpty() && s.downloadedAsset.isEmpty()
                        && !s.sha256.isEmpty() && !s.assetName.isEmpty() && !s.localPath.isEmpty()) {
                    s.downloadedTag = s.tag;
                    s.downloadedAsset = s.assetName;
                    s.lastLocalPath = s.localPath;
                    s.lastSha256 = s.sha256;
                }
                subscriptions.add(s);
            }
        } catch (Exception e) {
            // BUG-061：配置损坏时先留一份备份再重置，避免用户自建订阅不可恢复地丢失
            try {
                File bak = new File(getFilesDir(), "auto_update_subscriptions.json.bak");
                copyFileTo(subFile(), bak);
                appendLog("订阅配置已备份到 " + bak.getName());
            } catch (Exception ignored) {}
            appendLog("订阅配置读取失败，已重置: " + e.getMessage());
            subscriptions.clear();
            prefs().edit().remove(PREF_PRESET_SEEDED).apply();
        }
        // 旧版本升级：首次补写 4 条默认预置订阅（只播一次；用户之后删除/停用不会强行恢复）
        seedPresetSubscriptionsIfNeeded();
    }

    /** 预置常驻订阅定义（仅首次播种 / 恢复默认预置订阅时使用） */
    private static class PresetDef {
        final String key, name, url, type, pkg;
        PresetDef(String key, String name, String url, String type, String pkg) {
            this.key = key; this.name = name; this.url = url; this.type = type; this.pkg = pkg;
        }
    }

    private static final String PREF_PRESET_SEEDED = "preset_subscriptions_seeded_v1";
    private static final String EXTRA_INSTALL_SUB_ID = "install_sub_id";

    private static final PresetDef[] PRESET_SUBS = new PresetDef[]{
            new PresetDef("maa", "明日方舟 MAA",
                    "https://github.com/MaaAssistantArknights/MaaAssistantArknights/releases/latest",
                    "zip", ""),
            new PresetDef("okef", "终末地 ok-ef",
                    "https://github.com/AliceJump/ok-end-field/releases/latest",
                    "exe", ""),
            new PresetDef("dshgo", "DSH-Go",
                    "https://github.com/ccch1mneyyy/dsh-go/releases/latest",
                    "apk", "io.github.ccch1mneyyy.dsh_app"),
            new PresetDef("dsha", "DSHA",
                    "https://github.com/DSH-APP/DSHA/releases/latest",
                    "apk", "dsh.android.client")
    };

    /** 首次升级写入 4 条默认订阅（只执行一次；已删除/停用的用户订阅不会被恢复） */
    private void seedPresetSubscriptionsIfNeeded() {
        if (prefs().getBoolean(PREF_PRESET_SEEDED, false)) return;
        // 清掉旧版遗留的空白默认项（MAA / 终末地MAA 且从未配置链接），避免与新预置重复
        for (Iterator<Subscription> it = subscriptions.iterator(); it.hasNext(); ) {
            Subscription s = it.next();
            String n = s.name == null ? "" : s.name.trim();
            boolean legacyEmpty = (s.url == null || s.url.trim().isEmpty())
                    && ("MAA".equals(n) || "终末地MAA".equals(n));
            if (legacyEmpty) it.remove();
        }
        int added = addMissingPresetSubscriptions();
        prefs().edit().putBoolean(PREF_PRESET_SEEDED, true).apply();
        saveSubscriptions();
        appendLog("预置订阅：首次初始化 " + added + " 条默认常驻订阅");
    }

    /** 补回缺失的预置订阅（按 presetKey / 同 URL 去重，不重复添加、不改已有项），返回补回条数 */
    private int addMissingPresetSubscriptions() {
        int added = 0;
        for (PresetDef d : PRESET_SUBS) {
            boolean exists = false;
            for (Subscription s : subscriptions) {
                if (d.key.equals(s.presetKey)) { exists = true; break; }
                if (s.url != null && s.url.trim().equalsIgnoreCase(d.url)) { exists = true; break; }
            }
            if (exists) continue;
            Subscription s = newSub(d.name);
            s.url = d.url;
            s.presetKey = d.key;
            s.assetType = d.type;
            s.expectedPkg = d.pkg;
            s.enabled = true;
            s.autoDownload = true;
            s.matchRules = "";
            s.state = "待检查";
            subscriptions.add(s);
            added++;
        }
        return added;
    }

    /** 「恢复默认预置订阅」按钮：只补回缺失项，不重复添加 */
    private void restorePresetSubscriptions() {
        int added = addMissingPresetSubscriptions();
        saveSubscriptions();
        rebuildSubscriptions();
        toast(added == 0 ? "预置订阅已齐全，无需恢复" : "已恢复 " + added + " 条预置订阅");
        appendLog("预置订阅：恢复默认预置订阅，补回 " + added + " 条");
    }

    /** 跨 Activity 实例写盘互斥锁（#2 缓解：旧实例残留任务不会和新实例同时写同一份配置） */
    private static final Object SUB_FILE_LOCK = new Object();

    /** P1-3 + #3：静态锁 + 逐订阅对象锁快照 + 临时文件原子替换，避免并发写坏配置或落盘半更新状态 */
    private void saveSubscriptions() {
        synchronized (SUB_FILE_LOCK) {
            if (destroyed) return;   // #2 缓解：已销毁的旧实例不再写盘，避免覆盖新实例状态
            File target = subFile();
            File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
            FileOutputStream out = null;
            try {
                JSONArray arr = new JSONArray();
                for (Subscription s : new ArrayList<>(subscriptions)) {
                    arr.put(s.toJson());
                }
                out = new FileOutputStream(tmp);
                out.write(arr.toString(2).getBytes("UTF-8"));
                out.flush();
                out.getFD().sync();
                out.close();
                out = null;
                if (!tmp.renameTo(target)) {
                    target.delete();
                    if (!tmp.renameTo(target)) throw new IOException("订阅配置重命名失败");
                }
            } catch (Exception e) {
                if (out != null) try { out.close(); } catch (Exception ignored2) {}
                tmp.delete();
                // BUG-089：订阅配置写盘失败完全静默，用户看不到配置丢失
                appendLog("订阅配置保存失败: " + e.getMessage());
            }
        }
    }

    private Subscription subById(long id) {
        for (Subscription s : subscriptions) if (s.id == id) return s;
        return null;
    }

    private void setSubState(Subscription s, String state, String error) {
        synchronized (s) {   // #3：状态字段成组写入，避免与另一线程的基线提交交错
            s.state = state;
            s.error = error == null ? "" : error;
        }
        saveSubscriptions();
        ui.post(new Runnable() {
            @Override public void run() {
                if (destroyed || isFinishing() || isDestroyed()) return;
                rebuildSubscriptions();
            }
        });
    }

    private static boolean subDiffers(String a, String b) {
        return a != null && a.length() > 0 && !a.equals(b);
    }

    /** 解析订阅链接：GitHub API/latest/tag/download 形态 → ReleaseLink；否则 null（按普通直链处理） */
    private ReleaseLink parseSubLink(String raw) {
        try {
            String u = stripMirrorPrefix(raw.trim().split("[?#]")[0]);
            Matcher m = Pattern.compile("^https?://api\\.github\\.com/repos/([^/]+)/([^/]+)(?:/releases(?:/tags/([^/?#]+))?)?/?$").matcher(u);
            if (m.find()) return new ReleaseLink(m.group(1), m.group(2), m.group(3), null);
            m = Pattern.compile("^https?://github\\.com/([^/]+)/([^/]+)/releases/latest/download/([^/]+)").matcher(u);
            if (m.find()) return new ReleaseLink(m.group(1), m.group(2), null, decodePathSegment(m.group(3)));
            m = Pattern.compile("^https?://github\\.com/([^/]+)/([^/]+)/releases/download/([^/]+)/([^/]+)").matcher(u);
            if (m.find()) return new ReleaseLink(m.group(1), m.group(2), m.group(3), decodePathSegment(m.group(4)));
            m = Pattern.compile("^https?://github\\.com/([^/]+)/([^/]+)/releases/latest/?$").matcher(u);
            if (m.find()) return new ReleaseLink(m.group(1), m.group(2), null, null);
            m = Pattern.compile("^https?://github\\.com/([^/]+)/([^/]+)/releases(?:/tag/([^/?#]+))?/?$").matcher(u);
            if (m.find()) return new ReleaseLink(m.group(1), m.group(2), m.group(3), null);
            m = Pattern.compile("^https?://github\\.com/([^/]+)/([^/]+)(?:\\.git)?/?$").matcher(u);
            if (m.find()) return new ReleaseLink(m.group(1), m.group(2), null, null);
        } catch (Exception ignored) {}
        return null;
    }

    /** 按关键词规则匹配资产（全部包含才算命中）；多个命中取体积唯一最大者；0 命中在 note 里带候选 */
    private ReleaseAsset matchSubAsset(List<ReleaseAsset> assets, String rules, StringBuilder note) {
        String kw = rules == null || rules.trim().isEmpty() ? "win-x64,zip" : rules.trim();
        String[] keys = kw.toLowerCase(Locale.ROOT).split("[,，\\s]+");
        List<ReleaseAsset> hits = new ArrayList<>();
        for (ReleaseAsset a : assets) {
            String an = lower(a.name);
            boolean all = true;
            for (String k : keys) {
                if (!k.isEmpty() && !an.contains(k)) { all = false; break; }
            }
            if (all) hits.add(a);
        }
        if (hits.isEmpty()) {
            note.append("未命中规则[").append(kw).append("]，候选：").append(assetNames(assets));
            return null;
        }
        if (hits.size() == 1) return hits.get(0);
        long max = -1;
        ReleaseAsset best = null;
        boolean tie = false;
        for (ReleaseAsset a : hits) {
            if (a.size > max) { max = a.size; best = a; tie = false; }
            else if (a.size == max && max > 0) tie = true;
        }
        if (best != null && !tie) {
            note.append("命中 ").append(hits.size()).append(" 个，已选体积最大的 ").append(best.name);
            return best;
        }
        note.append("命中 ").append(hits.size()).append(" 个且体积相同，已选第一个 ").append(hits.get(0).name);
        return hits.get(0);
    }

    /** 源码包等非安装资产的识别（预置匹配时排除掉） */
    private static boolean isSourceAsset(ReleaseAsset a) {
        String n = lower(a.name);
        String u = lower(a.url);
        return n.contains("source") || u.contains("/archive/") || u.contains("/codeload");
    }

    /**
     * 预置订阅的专属资产匹配：
     *  maa   → 含 win-x64 且 .zip（排除 MAAComponent / DebugSymbol 等）
     *  okef  → 优先 ok-ef-win32-China-setup*.exe；否则含 china 的 .exe（排除 Global）
     *  dshgo → 含 arm64 且 .apk（排除 x64 / universal）
     *  dsha  → 优先含 arm64 的 .apk；否则标准版 .apk；候选不唯一时列候选、不乱下
     */
    private ReleaseAsset matchPresetAsset(Subscription s, List<ReleaseAsset> assets, StringBuilder note) {
        String key = s.presetKey == null ? "" : s.presetKey;
        List<ReleaseAsset> clean = new ArrayList<>();
        for (ReleaseAsset a : assets) {
            if (!isSourceAsset(a)) clean.add(a);
        }
        List<ReleaseAsset> hits = new ArrayList<>();
        if ("maa".equals(key)) {
            for (ReleaseAsset a : clean) {
                String n = lower(a.name);
                if (n.endsWith(".zip") && n.contains("win-x64")
                        && !n.contains("component") && !n.contains("debug") && !n.contains("symbol")) {
                    hits.add(a);
                }
            }
        } else if ("okef".equals(key)) {
            for (ReleaseAsset a : clean) {
                String n = lower(a.name);
                if (n.endsWith(".exe") && n.contains("ok-ef-win32-china-setup")) hits.add(a);
            }
            if (hits.isEmpty()) {
                for (ReleaseAsset a : clean) {
                    String n = lower(a.name);
                    if (n.endsWith(".exe") && n.contains("china") && !n.contains("global")) hits.add(a);
                }
            }
        } else if ("dshgo".equals(key)) {
            for (ReleaseAsset a : clean) {
                String n = lower(a.name);
                if (n.endsWith(".apk") && n.contains("arm64")
                        && !n.contains("x64") && !n.contains("universal")) {
                    hits.add(a);
                }
            }
        } else if ("dsha".equals(key)) {
            for (ReleaseAsset a : clean) {
                String n = lower(a.name);
                if (n.endsWith(".apk") && n.contains("arm64")) hits.add(a);
            }
            if (hits.isEmpty()) {
                for (ReleaseAsset a : clean) {
                    if (lower(a.name).endsWith(".apk")) hits.add(a);
                }
            }
            if (hits.size() > 1) {
                // 候选不唯一：只列候选不乱下（arm64 多个或标准版多个都适用）
                note.append("候选不唯一，请手动选择：").append(assetNames(hits));
                return null;
            }
        }
        if (hits.isEmpty()) {
            note.append("未命中预置规则[").append(key).append("]，候选：").append(assetNames(assets));
            return null;
        }
        if (hits.size() == 1) return hits.get(0);
        long max = -1;
        ReleaseAsset best = null;
        boolean tie = false;
        for (ReleaseAsset a : hits) {
            if (a.size > max) { max = a.size; best = a; tie = false; }
            else if (a.size == max && max > 0) tie = true;
        }
        if (best != null && !tie) {
            note.append("命中 ").append(hits.size()).append(" 个，已选体积最大的 ").append(best.name);
            return best;
        }
        note.append("命中 ").append(hits.size()).append(" 个且体积相同，已选第一个 ").append(hits.get(0).name);
        return hits.get(0);
    }

    /** 调度：manual=true 立即跑全部启用订阅；否则按 10 分钟节流。每订阅独立任务，同订阅互斥 */
    private void runSubscriptionChecks(final boolean manual) {
        // BUG-052：界面已销毁时不得再新建线程池（onCreate 的 2500ms 延迟任务曾能复活 subPool）
        if (destroyed || isFinishing() || isDestroyed()) return;
        synchronized (this) {
            if (subPool == null || subPool.isShutdown()) subPool = Executors.newFixedThreadPool(2);
        }
        // P3-7：用单调时钟节流，避免系统时间回拨/前拨影响 10 分钟判定
        long now = android.os.SystemClock.elapsedRealtime();
        if (!manual && now - lastSubCheckTime < 10 * 60 * 1000L) return;
        lastSubCheckTime = now;
        for (final Subscription s : new ArrayList<>(subscriptions)) {
            if (!s.enabled || s.busy) continue;
            if (s.url == null || s.url.trim().isEmpty()) continue;
            s.busy = true;
            subPool.submit(new Runnable() {
                @Override public void run() {
                    try { checkSubscription(s, manual); }
                    finally { s.busy = false; }
                }
            });
        }
    }

    /** 单订阅检查：GitHub Release 走资产匹配，普通直链走探测；基线任一变化判为新版 */
    /** 已安装应用的版本号；未安装或不可见返回 -1 */
    private long installedVersionCode(String pkg) {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(pkg, 0);
            return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) {
            return -1L;
        }
    }

    /** 订阅上次保存的本地文件是否仍然存在且非空 */
    private boolean subLocalFileExists(Subscription s) {
        try {
            String p = s.localPath == null ? "" : s.localPath.trim();
            if (p.isEmpty()) return false;
            if (p.startsWith("content://")) {
                InputStream in = getContentResolver().openInputStream(Uri.parse(p));
                if (in == null) return false;
                // BUG-060：只判断能打开流，0 字节的占位条目也会被当作有效本地文件
                try { return in.available() > 0 || in.read() >= 0; }
                finally { try { in.close(); } catch (Exception ignored) {} }
            }
            File f = new File(p);
            return f.exists() && f.length() > 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** 版本标识：Release 订阅用 tag，直链订阅用资产名 */
    private static String subVersionKey(String tag, String name) {
        return (tag != null && !tag.isEmpty()) ? tag : (name == null ? "" : name);
    }

    /** 当前基线版本是否已经成功下载过（问题2-2：下载结果与版本基线分开判定） */
    private boolean subDownloadedCurrent(Subscription s, String tag, String name) {
        // BUG-059：下载结果必须与本地文件一致；换链接/文件消失后不得沿用旧的「已下载」结论
        if (s.lastLocalPath.isEmpty() && !subLocalFileExists(s)) return false;
        if (s.downloadedTag.isEmpty() && s.downloadedAsset.isEmpty()) return false;
        if (tag != null && !tag.isEmpty()) return tag.equals(s.downloadedTag);
        return name != null && !name.isEmpty() && name.equals(s.downloadedAsset);
    }

    /** 问题2：下载成功后记录下载结果并清空失败信息/冷却 */
    private void markSubDownloadOk(Subscription s, String asset, String tag, String sha, String localPath) {
        synchronized (s) {   // #3：下载结果字段组成组更新
            s.downloadedTag = tag == null ? "" : tag;
            s.downloadedAsset = asset == null ? "" : asset;
            s.lastSha256 = sha == null ? "" : sha;
            s.lastLocalPath = localPath == null ? "" : localPath;
            s.lastError = "";
            s.nextRetryTime = 0;
            s.holdTag = "";
            s.sha256 = s.lastSha256;
        }
        saveSubscriptions();
    }

    /** 问题2：下载失败后记录 lastError / lastAttemptTime / nextRetryTime（30 分钟冷却） */
    private void markSubDownloadFail(Subscription s, String msg) {
        long now = System.currentTimeMillis();
        synchronized (s) {   // #3：失败字段组成组更新
            s.lastError = msg == null ? "" : msg;
            s.lastAttemptTime = now;
            s.nextRetryTime = now + SUB_RETRY_COOLDOWN_MS;
        }
        saveSubscriptions();
    }

    private static String fmtClock(long timeMs) {
        return new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date(timeMs));
    }

    private void checkSubscription(Subscription s, boolean manual) {
        try {
            setSubState(s, "检查中", "");
            synchronized (s) { s.lastCheck = System.currentTimeMillis(); }   // #3：字段成组更新
            String url = s.url.trim();
            appendLog("订阅[" + s.name + "] 开始检查: " + url);
            ReleaseLink rl = parseSubLink(url);
            String newTag = "", newName = "", newUrl = "", newEtag = "", newLm = "";
            long newLen = -1;
            StringBuilder note = new StringBuilder();
            if (rl != null) {
                String[] tagOut = new String[]{""};
                List<ReleaseAsset> assets = fetchReleaseAssets(rl, tagOut);
                newTag = tagOut[0] == null ? "" : tagOut[0];
                ReleaseAsset a = (s.presetKey != null && !s.presetKey.isEmpty())
                        ? matchPresetAsset(s, assets, note)
                        : matchSubAsset(assets, s.matchRules, note);
                if (a == null) throw new IOException(note.toString());
                newName = a.name;
                newUrl = a.url;
                newLen = a.size;
            } else {
                if (!isAllowedScheme(url)) {
                    throw new IOException("链接需以 https:// 开头（仅支持 HTTPS）");
                }
                SourceInfo si;
                try {
                    si = probeInternal(url);
                } catch (IOException pe) {
                    throw new IOException("网络失败（" + rootMsg(pe) + "）");
                }
                if (si == null) throw new IOException("探测失败：链接无响应（资产可能不存在或链接无效）");
                newUrl = si.finalUrl.isEmpty() ? url : si.finalUrl;
                newEtag = si.etag;
                newLm = si.lastModified;
                newLen = si.length;
                newName = nameFromUrl(newUrl);
            }
            String baselineShow = (newTag.isEmpty() ? "-" : newTag) + " / " + newName
                    + (newLen > 0 ? " (" + human(newLen) + ")" : "");
            appendLog("订阅[" + s.name + "] 检查完成：基线版本 " + baselineShow
                    + "，URL=" + newUrl + (note.length() > 0 ? "（" + note + "）" : ""));

            boolean hasBaseline = s.assetName != null && !s.assetName.isEmpty();
            // P2-9：URL 不参与变更判定（直链 finalUrl 常带 CDN 轮转签名，每次不同会导致误判重复下载）
            boolean changed;
            if (rl != null) {
                changed = !hasBaseline
                        || subDiffers(newTag, s.tag) || subDiffers(newName, s.assetName)
                        || (newLen > 0 && s.length > 0 && newLen != s.length);
            } else {
                changed = !hasBaseline
                        || subDiffers(newEtag, s.etag) || subDiffers(newLm, s.lastModified)
                        || (newLen > 0 && s.length > 0 && newLen != s.length);
            }
            // 问题2-1：检查解析成功后立即持久化版本基线（tag/assetName/assetUrl/size/etag/lastCheckTime）
            synchronized (s) { s.lastCheck = System.currentTimeMillis(); }
            if (changed) {
                commitSubBaseline(s, newName, newUrl, newTag, newEtag, newLm, newLen, s.sha256, newLen);
            } else {
                saveSubscriptions();
            }

            boolean downloaded = subDownloadedCurrent(s, newTag, newName);
            if (!changed && downloaded) {
                setSubState(s, "已是最新", "");
                appendLog("订阅[" + s.name + "] 无变化，已是最新（基线版本 " + baselineShow + "）");
                if (manual) toast("[" + s.name + "] 已是最新");
                return;
            }

            // 本地已有对应文件（旧版升级场景）：记录为已下载，不重复下载
            if (!hasBaseline && subLocalFileExists(s)) {
                markSubDownloadOk(s, newName, newTag, s.sha256, s.localPath);
                setSubState(s, "已是最新", "");
                appendLog("订阅[" + s.name + "] 首次基线：本地已有对应文件，记录基线不重复下载（"
                        + newName + " → " + s.localPath + "）");
                if (manual) toast("[" + s.name + "] 已是最新");
                return;
            }

            // 问题2-3：失败冷却期内自动检查不重复下载同一版本；手动“立即检查/重试”可强制，但防抖
            long now = System.currentTimeMillis();
            boolean cooling = s.nextRetryTime > now && !s.lastError.isEmpty();
            String nextStr = s.nextRetryTime > 0 ? fmtClock(s.nextRetryTime) : "-";
            if (cooling) {
                if (manual) {
                    long since = now - s.lastAttemptTime;
                    if (s.lastAttemptTime > 0 && since >= 0 && since < SUB_MANUAL_DEBOUNCE_MS) {
                        setSubState(s, "失败冷却", s.lastError + "；下次重试 " + nextStr);
                        appendLog("订阅[" + s.name + "] 手动重试过于频繁（" + (since / 1000)
                                + " 秒前刚失败），已忽略；下次重试 " + nextStr);
                        toast("[" + s.name + "] 操作过于频繁，请稍后再试");
                        return;
                    }
                    appendLog("订阅[" + s.name + "] 手动重试：忽略冷却（上次失败：" + s.lastError + "）");
                } else {
                    setSubState(s, "失败冷却", s.lastError + "；下次重试 " + nextStr);
                    appendLog("订阅[" + s.name + "] 版本 " + baselineShow + " 下载失败冷却中（" + s.lastError
                            + "），跳过自动下载，下次重试 " + nextStr);
                    return;
                }
            }

            String vKey = subVersionKey(newTag, newName);
            if (!hasBaseline) {
                // 问题3：首次预置订阅默认不自动下载超大文件；仅 WiFi + 单文件 <= 50MB 才自动（队列最多 2 并发）
                appendLog("订阅[" + s.name + "] 首次基线：已记录基线版本 " + baselineShow + "，评估是否自动下载");
                if (newLen <= 0 || newLen > SUB_FIRST_AUTO_MAX_BYTES) {
                    // 问题3-1：超大/大小未知 → 只标记待下载并通知用户点击，不自动跑流量
                    synchronized (s) { s.holdTag = vKey; }   // #3
                    saveSubscriptions();
                    String reason = newLen > 0
                            ? ("首次自动下载仅限 " + human(SUB_FIRST_AUTO_MAX_BYTES) + " 以内，当前 "
                               + human(newLen) + "，请点击下载")
                            : "文件大小未知，请点击下载";
                    setSubState(s, "待下载", reason);
                    notifySubPending(s, newName, newLen);
                    appendLog("订阅[" + s.name + "] 首次基线文件较大（" + (newLen > 0 ? human(newLen) : "大小未知")
                            + "），不自动下载，已标记待下载并通知点击下载");
                    return;
                }
                if (!s.autoDownload) {
                    setSubState(s, "待下载", "未开启自动下载，点击下载");
                    appendLog("订阅[" + s.name + "] 未开启自动下载，保持待下载状态");
                    return;
                }
                if (!isWifi()) {
                    setSubState(s, "待下载", "等待 WiFi 自动下载");
                    appendLog("订阅[" + s.name + "] 首次自动下载仅在 WiFi 下执行，当前非 WiFi，已标记待下载");
                    return;
                }
                appendLog("订阅[" + s.name + "] 首次基线自动下载：WiFi + 体积 " + human(newLen)
                        + " ≤ " + human(SUB_FIRST_AUTO_MAX_BYTES) + "，进入下载队列");
            } else {
                if (changed) {
                    appendLog("订阅[" + s.name + "] 发现新版本："
                            + (s.tag.equals(newTag) ? newName : s.tag + " → " + newTag + " / " + newName));
                } else {
                    appendLog("订阅[" + s.name + "] 同版本待下载（尚未完成），继续评估下载条件（" + baselineShow + "）");
                }
                setSubState(s, "待下载", "");
                // 问题3：首次基线标记为“仅手动下载”的大文件，后续自动检查也不擅自下载，等用户点下载
                if (!s.holdTag.isEmpty() && s.holdTag.equals(vKey)) {
                    setSubState(s, "待下载", "大文件需手动确认，请点击下载");
                    appendLog("订阅[" + s.name + "] " + baselineShow + " 待用户点击下载（首次大文件不自动下载）");
                    return;
                }
                if (s.wifiOnly && !isWifi()) {
                    setSubState(s, "待下载", "等待 WiFi");
                    appendLog("订阅[" + s.name + "] 已发现新版，等待 WiFi（仅 WiFi 时下载）");
                    return;
                }
                if (!s.autoDownload) {
                    appendLog("订阅[" + s.name + "] 未开启自动下载，保持待下载状态");
                    return;
                }
            }
            downloadSubscription(s, manual);
        } catch (Exception e) {
            String msg = rootMsg(e);
            boolean net = isNetworkError(msg);
            // BUG-047：检查阶段失败原本并未写冷却，文案却声称「已冷却」，队列统计与下次重试时间都不准
            markSubDownloadFail(s, msg);
            setSubState(s, net ? "网络失败，已冷却" : "检查失败", msg);
            appendLog("订阅[" + s.name + "] 检查失败: " + msg);
            if (manual) toast("[" + s.name + "] 检查失败: " + msg);
        }
    }

    private void clearSubPending(Subscription s) {
        s.pendingName = ""; s.pendingUrl = ""; s.pendingTag = "";
        s.pendingEtag = ""; s.pendingLm = ""; s.pendingLen = -1;
    }

    /** P0-1：下载成功或确认内容一致后，一次性提交新基线并清空待提交快照 */
    private void commitSubBaseline(Subscription s, String name, String url, String tag,
            String etag, String lm, long expectLen, String sha, long len) {
        synchronized (s) {   // #3：基线字段组与 pending 快照成组提交，避免落盘半更新状态
            s.assetName = name;
            s.assetUrl = url;
            s.tag = tag;
            s.etag = etag;
            s.lastModified = lm;
            s.length = len > 0 ? len : expectLen;
            s.sha256 = sha;
            clearSubPending(s);
        }
        saveSubscriptions();
    }

    /**
     * 订阅下载（问题1/2/3）：
     *  - 下载源：复用镜像池（手动镜像 > 自动测速最快镜像 > 直连兜底），不再裸连 GitHub；
     *  - 失败：写 lastError + 30 分钟冷却，冷却期内自动检查不重复下载；
     *  - 互斥：同一订阅同版本只允许一个下载任务（downloadBusy）+ 手动重试防抖。
     */
    private void downloadSubscription(Subscription s, boolean manual) {
        long now = System.currentTimeMillis();
        // 手动重试防抖：同一订阅 15 秒内重复点击忽略（问题2-3）
        if (manual && !s.lastError.isEmpty() && s.lastAttemptTime > 0) {
            long since = now - s.lastAttemptTime;
            if (since >= 0 && since < SUB_MANUAL_DEBOUNCE_MS) {
                appendLog("订阅[" + s.name + "] 手动重试过于频繁（" + (since / 1000) + " 秒前刚失败），已忽略");
                toast("[" + s.name + "] 操作过于频繁，请稍后再试");
                return;
            }
        }
        // 问题2-5：同一订阅同版本只允许一个下载任务
        synchronized (s) {
            if (s.downloadBusy) {
                appendLog("订阅[" + s.name + "] 已有下载任务进行中，跳过重复下载");
                return;
            }
            s.downloadBusy = true;
        }
        File ext = getExternalFilesDir(null);
        // BUG-056：外部存储不可用时 getExternalFilesDir 返回 null，new File(null, ...) 直接 NPE
        if (ext == null) { toast("[" + s.name + "] 外部存储不可用"); return; }
        File tmp = new File(ext, "sub_" + s.id + ".part");
        String baselineShow = "";
        try {
            String useName = sanitizeName(s.assetName);
            String useUrl = s.assetUrl.isEmpty() ? s.url.trim() : s.assetUrl;
            String useTag = s.tag == null ? "" : s.tag.trim();
            long useLen = s.length;
            baselineShow = (useTag.isEmpty() ? "-" : useTag) + " / " + useName
                    + (useLen > 0 ? " (" + human(useLen) + ")" : "");
            // BUG-057：订阅下载缺磁盘预检，手动下载链路已有 2.2×size 检查
            if (useLen > 0) {
                long need = (long) (useLen * 2.2);
                long free = tmp.getParentFile() == null ? 0 : tmp.getParentFile().getUsableSpace();
                if (need > 0 && free < need) {
                    throw new IOException("剩余空间不足：需要约 " + human(need) + "，剩余 " + human(free));
                }
            }
            if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT < 29
                    && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                throw new IOException("缺少存储权限，请在系统设置中授予后重试");
            }
            if (useName.isEmpty()) throw new IOException("订阅资产名为空，无法发布文件");
            synchronized (s) {   // #3：尝试时间与解除“仅手动”标记成组更新
                s.lastAttemptTime = System.currentTimeMillis();
                if (!s.holdTag.isEmpty()) s.holdTag = "";   // 用户主动点击下载后解除“仅手动”
            }
            setSubState(s, "下载中", "");
            appendLog("订阅[" + s.name + "] 开始下载：" + useName
                    + (useLen > 0 ? " (" + human(useLen) + ")" : "") + "，当前基线版本 " + baselineShow);

            // 问题1：镜像测速/镜像池/回退（手动镜像 > 自动测速最快 > 直连），不再裸连 GitHub
            String directUrl = stripMirrorPrefix(useUrl);
            List<String> candidates = buildSubDownloadCandidates(directUrl);
            if (candidates.isEmpty()) throw new IOException("订阅下载地址为空");
            StringBuilder candDesc = new StringBuilder();
            for (String c : candidates) {
                if (candDesc.length() > 0) candDesc.append(" > ");
                candDesc.append(c.equals(directUrl) ? "直连" : hostOf(c));
            }
            appendLog("订阅[" + s.name + "] 下载源候选：" + candDesc);

            IOException last = null;
            String usedUrl = "";
            for (int i = 0; i < candidates.size(); i++) {
                String use = candidates.get(i);
                boolean isDirect = use.equals(directUrl);
                try {
                    downloadUrlToFile(use, tmp);
                    usedUrl = use;
                    break;
                } catch (FatalHttpException fe) {
                    last = fe;
                    appendLog("订阅[" + s.name + "] 下载源失败(" + (i + 1) + "/" + candidates.size() + ") "
                            + (isDirect ? "直连" : hostOf(use)) + "：" + rootMsg(fe));
                    if (isDirect) throw fe;   // 直连也 404/403：确认不可恢复
                } catch (IOException ie) {
                    last = ie;
                    appendLog("订阅[" + s.name + "] 下载源失败(" + (i + 1) + "/" + candidates.size() + ") "
                            + (isDirect ? "直连" : hostOf(use)) + "：" + rootMsg(ie));
                }
            }
            if (usedUrl.isEmpty()) throw new IOException(last == null ? "下载失败" : rootMsg(last));
            String sourceShow = usedUrl.equals(directUrl) ? "直连" : hostOf(usedUrl);
            appendLog("订阅[" + s.name + "] 下载连接成功，使用源：" + sourceShow);

            String sha = sha256File(tmp);
            long len = tmp.length();
            // P1-2：下载长度校验，弱网截断文件不得被当作「新版本」发布或固化基线
            if (useLen > 0 && len != useLen) {
                throw new IOException("订阅下载长度校验失败：期望 " + useLen + " 字节，实际 " + len + " 字节");
            }
            String prevSha = !s.lastSha256.isEmpty() ? s.lastSha256 : s.sha256;
            // 长度与 SHA 均未变：服务器可能只是缓存刷新，内容相同 → 不重复下载/通知，但记录下载结果
            if (len > 0 && len == s.length && !prevSha.isEmpty() && prevSha.equalsIgnoreCase(sha)) {
                markSubDownloadOk(s, useName, useTag, sha,
                        s.lastLocalPath.isEmpty() ? s.localPath : s.lastLocalPath);
                setSubState(s, "已是最新", "");
                appendLog("订阅[" + s.name + "] 内容与本地一致（SHA-256 相同），不重复下载（版本 "
                        + baselineShow + "，来源 " + sourceShow + "）");
                return;
            }
            boolean isApk = "apk".equals(s.assetType) || lower(useName).endsWith(".apk");
            if (isApk) {
                // APK 订阅：解析校验包名 + 版本号比已装新（不静默安装，通知点击后走确认安装流程）
                // BUG-058：外部存储路径在部分 ROM 上取不到包信息，复制到内部缓存再解析（与 verifyUpdateApk 一致）
                File apkProbe = new File(getCacheDir(), "sub_apk_probe_" + System.currentTimeMillis() + ".apk");
                copyFileTo(tmp, apkProbe);
                PackageInfo api = getPackageManager().getPackageArchiveInfo(apkProbe.getAbsolutePath(), 0);
                if (apkProbe.exists()) apkProbe.delete();
                if (api == null || api.packageName == null || api.packageName.isEmpty()) {
                    throw new IOException("APK 无法解析（PackageInfo 为空），已放弃");
                }
                String wantPkg = s.expectedPkg == null ? "" : s.expectedPkg.trim();
                if (!wantPkg.isEmpty() && !wantPkg.equals(api.packageName)) {
                    throw new IOException("APK 包名不符：期望 " + wantPkg + "，实际 " + api.packageName);
                }
                long newVc = Build.VERSION.SDK_INT >= 28 ? api.getLongVersionCode() : api.versionCode;
                long installedVc = installedVersionCode(api.packageName);
                if (installedVc > 0 && newVc <= installedVc) {
                    markSubDownloadOk(s, useName, useTag, sha,
                            s.lastLocalPath.isEmpty() ? s.localPath : s.lastLocalPath);
                    setSubState(s, "已是最新", "");
                    appendLog("订阅[" + s.name + "] APK 版本不高于已安装（已装 vc" + installedVc
                            + "，包内 vc" + newVc + "），跳过安装");
                    return;
                }
                appendLog("订阅[" + s.name + "] APK 校验通过：包名 " + api.packageName
                        + "，包内 vc" + newVc + (installedVc > 0 ? " > 已装 vc" + installedVc : "（未安装）"));
            }
            String saved = publishSubFile(tmp, useName);
            synchronized (s) {   // #3：下载落点与长度成组更新
                s.lastDownloadName = useName;
                s.lastDownloadPath = saved;
                s.localPath = saved;
                if (len > 0) s.length = len;
            }
            markSubDownloadOk(s, useName, useTag, sha, saved);
            setSubState(s, "已下载", "");
            if (isApk) notifySubApkReady(s);
            else notifySubDone(s.name, useName, s.id);
            appendLog("订阅[" + s.name + "] 新版本已保存到下载目录: " + useName
                    + "（" + human(len) + "，SHA-256 " + sha.substring(0, 8) + "…，版本 " + baselineShow
                    + "，来源 " + sourceShow + "）");
            if (manual) toast("[" + s.name + "] "
                    + (isApk ? "新版本已下载，点击通知或列表「安装」" : "新版本已保存到下载目录"));
        } catch (Exception e) {
            String msg = rootMsg(e);
            boolean net = isNetworkError(msg);
            // BUG-048：404/410 是确定性失败，不应与网络抖动同档进入 30 分钟冷却后反复重试
            if (hasFatalHttp(e)) {
                synchronized (s) { s.lastError = msg; s.lastAttemptTime = System.currentTimeMillis();
                    s.nextRetryTime = System.currentTimeMillis() + 6L * 60 * 60 * 1000; }
                saveSubscriptions();
            } else {
                markSubDownloadFail(s, msg);
            }
            String nextStr = fmtClock(s.nextRetryTime);
            setSubState(s, net ? "网络失败，已冷却" : "失败冷却", msg + "；下次重试 " + nextStr);
            appendLog("订阅[" + s.name + "] 下载失败: " + msg
                    + "（" + (net ? "网络失败" : "下载失败") + "，已冷却，下次重试 " + nextStr
                    + (baselineShow.isEmpty() ? "" : "，当前基线版本 " + baselineShow) + "）");
            if (manual) toast("[" + s.name + "] 下载失败: " + msg);
        } finally {
            // P1-5：不论成功失败都删除临时文件，避免每订阅滞留一份安装包副本
            if (tmp.exists()) tmp.delete();
            // BUG-055：与读取方 synchronized(s) 对称，保证 downloadBusy 的释放对所有线程可见
            synchronized (s) { s.downloadBusy = false; }
        }
    }

    /** 下载单个 URL 到临时文件（仅 200 写入；404/403 抛 FatalHttpException 由调用方决定是否换源） */
    private void downloadUrlToFile(String url, File tmp) throws IOException {
        HttpURLConnection conn = open(url, null, null);
        try {
            int code = conn.getResponseCode();
            if (code != 200) { checkFatalHttp(code); throw new IOException("HTTP " + code); }
            InputStream in = conn.getInputStream();
            FileOutputStream out = new FileOutputStream(tmp);
            byte[] buf = new byte[65536];
            int n;
            try {
                // BUG-046：订阅下载完全不受界面销毁控制，也不设体积上限，删除订阅后仍会持续写盘
                long total = 0;
                while ((n = in.read(buf)) > 0) {
                    if (destroyed) throw new IOException("订阅下载已取消（界面已销毁）");
                    total += n;
                    if (total > 2L * 1024 * 1024 * 1024) throw new IOException("订阅文件超过 2GB 安全上限");
                    out.write(buf, 0, n);
                }
            } finally {
                try { out.close(); } catch (Exception ignored) {}
                try { in.close(); } catch (Exception ignored) {}
            }
        } finally {
            conn.disconnect();
        }
    }

    /** 问题3：首次基线大文件「待下载」通知：点击打开应用，由用户手动点下载 */
    private void notifySubPending(Subscription s, String fileName, long size) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                return;
            }
            String chId = "shanzai_sub";
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(chId, "订阅更新",
                        NotificationManager.IMPORTANCE_DEFAULT);
                nm.createNotificationChannel(ch);
            }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            Intent open = new Intent(this, MainActivity.class);
            open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int nid = NOTIFY_SUB_PENDING + (int) (Math.abs(s.id) % 1000);
            PendingIntent pi = PendingIntent.getActivity(this, nid, open, flags);
            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, chId);
            else { b = new Notification.Builder(this).setPriority(Notification.PRIORITY_DEFAULT); }
            b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("「" + s.name + "」发现新版本")
                    .setContentText(fileName + (size > 0 ? " (" + human(size) + ")" : "")
                            + " · 点击打开并手动下载")
                    .setAutoCancel(true)
                    .setContentIntent(pi);
            nm.notify(nid, b.build());
        } catch (Exception ignored) {}
    }

    /** 发布到公共下载子目录 Download/ShanzaiAutoUpdate/；返回 content:// uri 或文件路径 */
    private String publishSubFile(File tmp, String name) throws IOException {
        name = sanitizeName(name == null ? "" : name);
        if (name.isEmpty()) throw new IOException("订阅文件名非法");
        String dir = Environment.DIRECTORY_DOWNLOADS + "/ShanzaiAutoUpdate";
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, name);
            v.put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream");
            v.put(MediaStore.Downloads.RELATIVE_PATH, dir);
            v.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IOException("无法在下载目录创建条目");
            OutputStream out = null;
            boolean ok = false;
            try {
                out = getContentResolver().openOutputStream(uri);
                if (out == null) throw new IOException("无法打开下载目录输出流");
                // BUG-043：必须复核实际写入字节数，否则截断文件会被当作成功下载并固化基线/通知安装
                long written = copyAndCount(tmp, out);
                if (written != tmp.length()) {
                    throw new IOException("订阅发布写入字节数不符：期望 " + tmp.length() + "，实际 " + written);
                }
                try { out.flush(); } catch (Exception ignored) {}
                out.close();
                out = null;
                v.clear();
                v.put(MediaStore.Downloads.IS_PENDING, 0);
                if (getContentResolver().update(uri, v, null, null) <= 0) throw new IOException("无法提交下载目录条目");
                ok = true;
                return uri.toString();
            } finally {
                if (out != null) { try { out.close(); } catch (Exception ignored) {} }
                if (!ok) { try { getContentResolver().delete(uri, null, null); } catch (Exception ignored) {} }
            }
        }
        File d = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "ShanzaiAutoUpdate");
        if (!d.exists() && !d.mkdirs()) throw new IOException("无法创建目录: " + d.getName());
        File dst = new File(d, name);
        File tmpOut = new File(d, name + ".tmp");
        FileOutputStream out = new FileOutputStream(tmpOut);
        try {
            // BUG-044：API<29 路径同样要复核写入长度，在 renameTo 之前拦截截断文件
            long written = copyAndCount(tmp, out);
            if (written != tmp.length()) {
                throw new IOException("订阅发布写入字节数不符：期望 " + tmp.length() + "，实际 " + written);
            }
            try { out.getFD().sync(); } catch (Exception ignored) {}
        } finally {
            try { out.close(); } catch (Exception ignored) {}
        }
        if (dst.exists() && !dst.delete()) throw new IOException("无法覆盖旧版本: " + dst.getName());
        if (!tmpOut.renameTo(dst)) {
            // BUG-045：重命名失败时清理临时文件，避免占用双倍空间且下次发布被旧 tmp 干扰
            try { tmpOut.delete(); } catch (Exception ignored) {}
            throw new IOException("重命名失败: " + dst.getName());
        }
        return dst.getAbsolutePath();
    }

    /** 订阅下载完成通知：点击回到应用（侧边栏可见文件路径）；每个订阅独立通知 ID */
    private void notifySubDone(String subName, String fileName, long subId) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                return;
            }
            String chId = "shanzai_sub";
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(chId, "订阅更新",
                        NotificationManager.IMPORTANCE_DEFAULT);
                nm.createNotificationChannel(ch);
            }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            Intent open = new Intent(this, MainActivity.class);
            open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int nid = NOTIFY_SUB_DONE + (int) (Math.abs(subId) % 1000);
            PendingIntent pi = PendingIntent.getActivity(this, nid, open, flags);
            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, chId);
            else { b = new Notification.Builder(this).setPriority(Notification.PRIORITY_DEFAULT); }
            b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("「" + subName + "」已更新")
                    .setContentText(fileName + " 已保存到 Download/ShanzaiAutoUpdate/")
                    .setAutoCancel(true)
                    .setContentIntent(pi);
            nm.notify(NOTIFY_SUB_DONE + (int) (Math.abs(subId) % 1000), b.build());
        } catch (Exception ignored) {}
    }

    /** APK 订阅下载完成：通知「点击校验并安装」，点了才走确认安装流程（不静默安装） */
    private void notifySubApkReady(Subscription s) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                return;
            }
            String chId = "shanzai_sub";
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(chId, "订阅更新",
                        NotificationManager.IMPORTANCE_DEFAULT);
                nm.createNotificationChannel(ch);
            }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            Intent open = new Intent(this, MainActivity.class);
            open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            open.putExtra(EXTRA_INSTALL_SUB_ID, s.id);
            int nid = NOTIFY_SUB_DONE + (int) (Math.abs(s.id) % 1000);
            PendingIntent pi = PendingIntent.getActivity(this, nid, open, flags);
            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= 26) b = new Notification.Builder(this, chId);
            else b = new Notification.Builder(this).setPriority(Notification.PRIORITY_DEFAULT);
            b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("「" + s.name + "」新版本已下载")
                    .setContentText(s.lastDownloadName + " · 点击校验并安装")
                    .setAutoCancel(true)
                    .setContentIntent(pi);
            nm.notify(nid, b.build());
        } catch (Exception ignored) {}
    }

    /** 订阅 APK 安装：复用主更新链路的未知来源引导（installUri/installFile 字段） */
    private void subscribeInstall(Subscription s) {
        installUri = null;
        installFile = null;
        lastPublishedName = (s.lastDownloadName == null || s.lastDownloadName.isEmpty())
                ? s.assetName : s.lastDownloadName;
        String p = s.localPath == null ? "" : s.localPath;
        if (p.startsWith("content://")) {
            installUri = Uri.parse(p);
        } else if (!p.isEmpty()) {
            File f = new File(p);
            if (f.exists() && f.length() > 0) installFile = f;
        }
        if (installUri == null && installFile == null) {
            toast("安装包文件不存在，请重新检查订阅");
            return;
        }
        // P2-8：安装前解析校验 + 用户确认，避免在「闪载已下载」信任上下文里静默安装任意 APK
        File probe = new File(getCacheDir(), "sub_install_" + System.currentTimeMillis() + ".apk");
        try {
            if (installFile != null) {
                copyFileTo(installFile, probe);
            } else {
                InputStream in = getContentResolver().openInputStream(installUri);
                if (in == null) throw new IOException("无法读取安装包");
                OutputStream out = new FileOutputStream(probe);
                byte[] buf = new byte[65536];
                int n;
                try {
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    out.flush();
                } finally {
                    try { out.close(); } catch (Exception ignored) {}
                    try { in.close(); } catch (Exception ignored) {}
                }
            }
            final PackageInfo pi = getPackageManager().getPackageArchiveInfo(probe.getAbsolutePath(), 0);
            if (pi == null || pi.packageName == null || pi.packageName.isEmpty()) {
                toast("安装包无效（无法解析包名），已取消安装");
                return;
            }
            String wantPkg = s.expectedPkg == null ? "" : s.expectedPkg.trim();
            if (!wantPkg.isEmpty() && !wantPkg.equals(pi.packageName)) {
                toast("安装包包名不符（期望 " + wantPkg + "，实际 " + pi.packageName + "），已取消安装");
                return;
            }
            final String pkgName = pi.packageName;
            final String verName = pi.versionName == null ? "?" : pi.versionName;
            new AlertDialog.Builder(this)
                    .setTitle("确认安装订阅应用")
                    .setMessage("来源订阅：「" + s.name + "」\n包名：" + pkgName + "\n版本：" + verName
                            + "\n\n请确认这是你信任的安装包。")
                    .setPositiveButton("安装", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int w) {
                            if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
                                showInstallPermissionDialog();
                                return;
                            }
                            launchInstaller();
                        }
                    })
                    .setNegativeButton("取消", null).show();
        } catch (Exception e) {
            toast("安装包校验失败：" + e.getMessage());
        } finally {
            if (probe.exists()) probe.delete();
        }
    }

    // ---------------- 订阅 UI ----------------

    private void rebuildSubscriptions() {
        if (subListContainer == null) return;
        subListContainer.removeAllViews();
        for (final Subscription s : subscriptions) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackground(roundRect(COL_INPUT_BG, 12));
            row.setPadding(dp(10), dp(8), dp(10), dp(10));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(8);
            row.setLayoutParams(rlp);

            // 顶行：渐变图标块 + 名称/状态色点 + 启用滑块
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            TextView icon = new TextView(this);
            icon.setText("⚡");
            icon.setTextSize(14);
            icon.setGravity(Gravity.CENTER);
            GradientDrawable ibg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{GRAD_A, GRAD_B});
            ibg.setCornerRadius(dp(10));
            icon.setBackground(ibg);
            head.addView(icon, new LinearLayout.LayoutParams(dp(36), dp(36)));

            LinearLayout infoCol = new LinearLayout(this);
            infoCol.setOrientation(LinearLayout.VERTICAL);
            TextView nameT = new TextView(this);
            nameT.setText(s.name);
            nameT.setTextSize(13);
            nameT.setTypeface(null, Typeface.BOLD);
            nameT.setTextColor(TEXT_MAIN);
            infoCol.addView(nameT);
            int stColor = COL_HINT;
            if (s.state.startsWith("已是最新") || s.state.equals("已下载")) stColor = 0xFF6FE3A8;
            else if (s.state.startsWith("待下载") || s.state.startsWith("发现新版") || s.state.equals("下载中")) stColor = 0xFFFFCC7A;
            else if (s.state.equals("检查中")) stColor = COL_ACCENT;
            else if (s.state.startsWith("失败") || s.state.startsWith("网络失败")) stColor = 0xFFFF8C8C;
            TextView stateT = new TextView(this);
            stateT.setText("● " + s.state + (s.error.isEmpty() ? "" : "（" + s.error + "）")
                    + (s.assetName.isEmpty() ? "" : " · " + s.assetName
                       + (s.length > 0 ? " (" + human(s.length) + ")" : "")));
            stateT.setTextSize(11);
            stateT.setTextColor(stColor);
            infoCol.addView(stateT);
            LinearLayout.LayoutParams iclp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            iclp.leftMargin = dp(10);
            head.addView(infoCol, iclp);
            Switch en = new Switch(this);
            en.setChecked(s.enabled);
            tintSwitch(en);
            en.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(CompoundButton b, boolean isChecked) {
                    s.enabled = isChecked;
                    saveSubscriptions();
                    appendLog("订阅[" + s.name + "] 已" + (isChecked ? "启用" : "停用"));
                }
            });
            head.addView(en, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            row.addView(head);

            TextView metaT = new TextView(this);
            StringBuilder metaSb = new StringBuilder();
            metaSb.append("上次检查: ").append(s.lastCheck == 0 ? "未检查"
                    : new SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(new Date(s.lastCheck)));
            if (!s.tag.isEmpty() || !s.assetName.isEmpty()) {
                metaSb.append(" · 基线: ").append(s.tag.isEmpty() ? s.assetName : s.tag);
                if (s.length > 0) metaSb.append(" (").append(human(s.length)).append(")");
            }
            if (s.nextRetryTime > System.currentTimeMillis() && !s.lastError.isEmpty()) {
                metaSb.append(" · 下次重试: ").append(fmtClock(s.nextRetryTime));
            }
            metaT.setText(metaSb.toString());
            metaT.setTextSize(11);
            metaT.setTextColor(TEXT_SUB);
            metaT.setPadding(0, dp(4), 0, 0);
            row.addView(metaT);

            LinearLayout btns = new LinearLayout(this);
            btns.setOrientation(LinearLayout.HORIZONTAL);
            btns.setPadding(0, dp(6), 0, 0);
            final boolean canDownload = s.state.startsWith("待下载") || s.state.startsWith("发现新版");
            final boolean canRetry = !canDownload
                    && (s.state.startsWith("失败") || s.state.startsWith("网络失败"));
            if (canDownload || canRetry) {
                Button upd = primaryButton(canDownload ? "下载" : "重试");
                upd.setTextSize(11);
                upd.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (s.busy) { toast("该订阅正在处理中"); return; }
                        s.busy = true;
                        if (subPool == null) subPool = Executors.newFixedThreadPool(2);
                        subPool.submit(new Runnable() {
                            @Override public void run() {
                                try { downloadSubscription(s, true); } finally { s.busy = false; }
                            }
                        });
                    }
                });
                btns.addView(upd, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
            Button editBtn = plainButton("编辑");
            editBtn.setTextSize(11);
            editBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showSubDialog(s); }
            });
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (canDownload || canRetry) elp.leftMargin = dp(6);
            btns.addView(editBtn, elp);
            Button delBtn = dangerButton("删除");
            delBtn.setTextSize(11);
            delBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("删除订阅")
                            .setMessage("确定删除「" + s.name + "」？（已下载的文件不受影响）")
                            .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface d, int w) {
                                    // BUG-054：检查/下载在途时删除订阅，后台任务仍会发布文件并弹「新版本已下载」通知
                                    if (s.busy || s.downloadBusy) {
                                        toast("该订阅正在检查或下载中，请稍后再删除");
                                        return;
                                    }
                                    subscriptions.remove(s);
                                    saveSubscriptions();
                                    rebuildSubscriptions();
                                    appendLog("订阅[" + s.name + "] 已删除");
                                }
                            })
                            .setNegativeButton("取消", null).show();
                }
            });
            LinearLayout.LayoutParams dblp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            dblp.leftMargin = dp(6);
            btns.addView(delBtn, dblp);
            boolean canInstall = !s.localPath.isEmpty() && lower(s.assetName).endsWith(".apk")
                    && (s.state.equals("已下载") || s.state.startsWith("已是最新"))
                    && (s.tag.isEmpty() ? s.downloadedAsset.equals(s.assetName)
                                        : s.downloadedTag.equals(s.tag));
            if (canInstall) {
                Button insBtn = primaryButton("安装");
                insBtn.setTextSize(11);
                insBtn.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { subscribeInstall(s); }
                });
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                ilp.leftMargin = dp(6);
                btns.addView(insBtn, ilp);
            }
            row.addView(btns);
            subListContainer.addView(row);
        }
        String recent = "";
        for (Subscription s : subscriptions) {
            if (!s.lastDownloadName.isEmpty()) {
                recent = "最近自动下载: " + s.name + " → " + s.lastDownloadName
                        + (s.lastDownloadPath.startsWith("content://")
                           ? "（Download/ShanzaiAutoUpdate/）"
                           : "（" + s.lastDownloadPath + "）");
                break;
            }
        }
        if (subQueueText != null) {
            int nCheck = 0, nWait = 0, nDown = 0, nCool = 0, nLatest = 0;
            for (Subscription s : subscriptions) {
                if (s.state.equals("检查中")) nCheck++;
                else if (s.state.startsWith("待下载") || s.state.startsWith("发现新版")) nWait++;
                else if (s.state.equals("下载中")) nDown++;
                else if (s.state.startsWith("失败") || s.state.startsWith("网络失败")) nCool++;
                else if (s.state.startsWith("已是最新") || s.state.equals("已下载")) nLatest++;
            }
            subQueueText.setText("队列状态：检查中 " + nCheck + " · 待下载 " + nWait
                    + " · 下载中 " + nDown + " · 失败冷却 " + nCool + " · 已是最新 " + nLatest);
        }
        subLastDownloadText.setText(recent.isEmpty() ? "尚未自动下载过文件" : recent);
    }

    /** 添加/编辑订阅弹窗：名称、链接、仅 WiFi、自动下载、匹配规则 */
    private void showSubDialog(final Subscription editing) {
        if (isFinishing() || isDestroyed()) return;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), 0);
        final EditText nameE = new EditText(this);
        nameE.setHint("名称（如 MAA / 终末地MAA）");
        nameE.setSingleLine(true);
        final EditText urlE = new EditText(this);
        urlE.setHint("链接：GitHub Release 页或固定直链");
        urlE.setSingleLine(true);
        final Switch wifiS = new Switch(this);
        wifiS.setText("仅 WiFi 时下载");
        wifiS.setTextSize(12);
        final Switch autoS = new Switch(this);
        autoS.setText("发现新版本自动下载");
        autoS.setTextSize(12);
        final EditText rulesE = new EditText(this);
        rulesE.setHint("资产匹配关键词（逗号分隔；预置订阅留空=内置规则，留空=win-x64,zip）");
        rulesE.setSingleLine(true);
        if (editing != null) {
            nameE.setText(editing.name);
            urlE.setText(editing.url);
            wifiS.setChecked(editing.wifiOnly);
            autoS.setChecked(editing.autoDownload);
            rulesE.setText(editing.matchRules);
        } else {
            autoS.setChecked(true);
        }
        box.addView(nameE);
        box.addView(urlE, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ((LinearLayout.LayoutParams) urlE.getLayoutParams()).topMargin = dp(6);
        box.addView(wifiS, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(autoS, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(rulesE, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this)
                .setTitle(editing == null ? "添加订阅" : "编辑订阅")
                .setView(box)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        String name = nameE.getText().toString().trim();
                        String url = urlE.getText().toString().trim();
                        if (name.isEmpty()) { toast("请填写名称"); return; }
                        if (!url.isEmpty() && !isAllowedScheme(url)) {
                            toast("链接需以 https:// 开头（仅支持 HTTPS）");
                            return;
                        }
                        final Subscription s = editing != null ? editing
                                : newSub(name.isEmpty() ? "订阅" : name);
                        final boolean isNew = editing == null;
                        final String oldUrl = s.url == null ? "" : s.url;
                        final String oldRules = s.matchRules == null ? "" : s.matchRules;
                        // BUG-050：先 add 再逐字段赋值，后台 saveSubscriptions 可能序列化到半初始化对象
                        s.name = name;
                        s.url = url;
                        String newRules = rulesE.getText().toString().trim();
                        // 修改链接或匹配规则后重置旧基线与待提交快照，避免继续用旧资产名发布
                        if (!isNew && (!url.equals(oldUrl) || !newRules.equals(oldRules))) {
                            s.assetName = ""; s.assetUrl = ""; s.tag = "";
                            s.etag = ""; s.lastModified = ""; s.length = -1; s.sha256 = "";
                            s.localPath = ""; s.lastDownloadName = ""; s.lastDownloadPath = "";
                            // BUG-049：编辑换链接/规则后必须一并清空下载结果与冷却字段，
                            // 否则新目标恰好同名同 tag 会被 subDownloadedCurrent 误判「已是最新」
                            s.downloadedTag = ""; s.downloadedAsset = "";
                            s.lastLocalPath = ""; s.lastSha256 = "";
                            s.lastError = ""; s.lastAttemptTime = 0; s.nextRetryTime = 0;
                            s.holdTag = ""; s.lastCheck = 0;
                            clearSubPending(s);
                            s.state = url.isEmpty() ? "未配置" : "待检查";
                            s.error = "";
                            // 清除该订阅旧的「待下载/已下载」通知
                            try {
                                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                                if (nm != null) nm.cancel(NOTIFY_SUB_PENDING + (int) (Math.abs(s.id) % 1000));
                                if (nm != null) nm.cancel(NOTIFY_SUB_DONE + (int) (Math.abs(s.id) % 1000));
                            } catch (Exception ignored) {}
                        }
                        if (!isNew && !url.equals(oldUrl)) s.presetKey = "";   // 改了链接即退出预置匹配
                        if (!newRules.isEmpty()) s.presetKey = "";              // 用户填写自定义规则则按规则匹配
                        s.wifiOnly = wifiS.isChecked();
                        s.autoDownload = autoS.isChecked();
                        s.matchRules = newRules;
                        if (isNew) subscriptions.add(s);   // BUG-051：字段就绪后再入列
                        saveSubscriptions();
                        rebuildSubscriptions();
                        appendLog("订阅[" + s.name + "] 已" + (isNew ? "添加" : "更新")
                                + "（" + (s.url.isEmpty() ? "未配置链接" : "已配置链接") + "）");
                        if (isNew && !s.url.isEmpty()) {
                            s.busy = true;
                            // BUG-062：新建订阅触发的后台检查同样需要生命周期守卫与同步懒创建
                            if (destroyed || isFinishing() || isDestroyed()) return;
                            synchronized (MainActivity.this) {
                                if (subPool == null || subPool.isShutdown()) subPool = Executors.newFixedThreadPool(2);
                            }
                            subPool.submit(new Runnable() {
                                @Override public void run() {
                                    try { checkSubscription(s, true); } finally { s.busy = false; }
                                }
                            });
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------------- 第一批新增：校验 / 重试 / 合并 / 清理 ----------------

    /** 暂停、取消、分块中止、线程中断的统一判断 */
    private boolean isStopped(Task t) {
        if (cancelled || paused) return true;
        if (t != null && t.aborted) return true;
        return Thread.currentThread().isInterrupted();
    }

    /** 分块/单流线程是否已失效：暂停取消、被中止、线程中断，或任务代次已变（新一轮/已降级） */
    private boolean isChunkStopped(Task t, int gen) {
        return isStopped(t) || t.generation != gen;
    }

    /** 指数退避 + 随机抖动；可被暂停/取消/中断打断，被打断返回 false */
    private boolean backoffSleep(Task t, int retry) {
        int shift = Math.max(0, Math.min(retry - 1, 4));
        long delay = Math.min(RETRY_MAX_MS, RETRY_BASE_MS << shift);
        long jitter = (long) (Math.random() * RETRY_JITTER_MS);
        long deadline = System.currentTimeMillis() + delay + jitter;
        while (true) {
            if (isStopped(t)) return false;
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) return true;
            try {
                Thread.sleep(Math.min(200L, left));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    /** 等待本任务的全部分块线程真正退出 */
    private void awaitChunksQuietly(CountDownLatch latch, Task t) {
        if (latch == null) return;
        boolean done = false;
        try {
            done = latch.await(35, TimeUnit.SECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
        if (!done) appendLog("警告：分块线程等待超时，已放弃该分块数据: " + t.name);
    }

    /** 记录服务端 ETag / Last-Modified（第一批只记录，用于续传比对与问题排查） */
    private static synchronized void noteValidators(Task t, HttpURLConnection c) {
        try {
            if (t.etag == null) t.etag = "";
            if (t.lastModified == null) t.lastModified = "";
            String et = c.getHeaderField("ETag");
            if (et != null && et.trim().length() > 0 && t.etag.length() == 0) t.etag = et.trim();
            String lm = c.getHeaderField("Last-Modified");
            if (lm != null && lm.trim().length() > 0 && t.lastModified.length() == 0) {
                t.lastModified = lm.trim();
            }
        } catch (Exception ignored) {}
    }

    /** 解析 Content-Range 总长度；未知返回 -1 */
    private static long parseContentRangeTotal(HttpURLConnection c) {
        try {
            String cr = c.getHeaderField("Content-Range");
            if (cr == null || cr.indexOf('/') < 0) return -1;
            String tail = cr.substring(cr.lastIndexOf('/') + 1).trim();
            if (tail.length() == 0 || "*".equals(tail)) return -1;
            return Long.parseLong(tail);
        } catch (Exception ignored) {
            return -1;
        }
    }

    /** 校验 206 响应的 Content-Range 起点与请求一致，防止把错位数据写进文件 */
    private static void checkRangeStart(HttpURLConnection c, long expectedStart) throws IOException {
        try {
            String cr = c.getHeaderField("Content-Range");
            if (cr == null) return;
            String v = cr.trim();
            if (v.toLowerCase(Locale.ROOT).startsWith("bytes ")) v = v.substring(6).trim();
            int dash = v.indexOf('-');
            if (dash <= 0) return;
            long s = Long.parseLong(v.substring(0, dash).trim());
            // BUG-086：负的区间起点是非法响应，必须拒绝而不是当作合法偏移继续写文件
            if (s < 0) throw new IOException("服务器返回非法区间起点: " + s);
            if (s != expectedStart) {
                throw new IOException("服务器返回区间起点不符：请求 " + expectedStart + "，实际 " + s);
            }
        } catch (NumberFormatException ignored) {}
    }

    /** 统一成功出口：长度校验 → 发布 → 清理；任何校验不通过都抛异常，绝不标记成功、不写历史 */
    private void finalizeTask(Task t, File tmp) throws IOException {
        if (cancelled || paused) return;
        if (tmp == null || !tmp.exists()) throw new IOException("临时文件不存在: " + t.name);
        long len = tmp.length();
        // #1 修复：服务器声明 0 字节（t.size==0 且收到成功响应）时 0 字节是合法结果；其余空临时文件仍判失败
        if (len <= 0 && !(len == 0 && t.size == 0)) throw new IOException("临时文件为空: " + t.name);
        if (t.size > 0 && len != t.size) {
            throw new IOException("文件长度校验失败：期望 " + t.size + " 字节，实际 " + len + " 字节");
        }
        if (t.size <= 0) t.size = len;   // 长度未知：以实收字节为准
        if (t.isUpdateAsset) {   // P2-6：更新任务无条件校验，不依赖文件名是否被净化
            // 1) 包自身校验：包名、包内 versionCode、签名证书指纹（HTML 回退无摘要时这是唯一完整性保障）
            int pkgVc = verifyUpdateApk(tmp);
            appendLog("自动更新：安装包校验通过（包名一致、包内 vc" + pkgVc + "、签名指纹匹配）");
            // 2) GitHub API 提供的整包 SHA-256 摘要（仅 API 路径可用）
            String wantSha = pendingUpdateSha256;
            if (wantSha != null && !wantSha.isEmpty()) {
                String gotSha = sha256File(tmp);
                if (!wantSha.equalsIgnoreCase(gotSha)) {
                    throw new UpdateVerifyException("自动更新安装包 SHA-256 校验失败：期望 " + wantSha + "，实际 " + gotSha);   // Issue #11：digest 不匹配重试无用，作废并记 bad_asset
                }
                appendLog("自动更新：安装包 SHA-256 校验通过");
            } else {
                appendLog("自动更新：本次无可用 SHA-256 摘要（页面回退），已按包签名与版本信息校验");
            }
        }
        publishToDownloads(tmp, t.name, len);
        deleteTaskTemp(t);
        t.status = 1;   // P2-3：发布完成即标记，避免暂停打断导致「已完成任务复活→合并失败→整文件重下」
        appendLog("校验通过并已发布: " + t.name + " (" + human(len)
                + (t.etag == null || t.etag.length() == 0 ? "" : "，ETag " + t.etag) + ")");
    }

    /** 全部分块完成后按序合并到 name.merge，长度校验通过后再 rename 成最终临时文件 name.part */
    private void mergeChunks(Task t) throws IOException {
        File merged = mergeFile(t);
        if (merged.exists() && !merged.delete()) throw new IOException("无法清理旧合并文件: " + merged.getName());
        FileOutputStream out = null;
        boolean ok = false;
        try {
            out = new FileOutputStream(merged);
            byte[] buf = new byte[131072];
            long total = 0;
            for (int i = 0; i < t.chunks(); i++) {
                if (isStopped(t)) throw new IOException("合并被中断");
                long start = t.start(i);
                long end = t.end(i);
                long expect = end - start + 1;
                if (expect <= 0) continue;   // P2-1：文件小于线程数时空分块跳过，避免 copyExact 对不存在文件抛异常
                File cf = chunkFile(t, i);
                long actual = cf.exists() ? cf.length() : 0;
                if (actual != expect) {
                    throw new IOException("第 " + (i + 1) + " 块文件不完整：期望 " + expect + " 字节，实际 " + actual + " 字节");
                }
                long got = copyExact(cf, out, buf, expect);
                if (got != expect) throw new IOException("第 " + (i + 1) + " 块合并字节数不符");
                total += got;
            }
            out.flush();
            try { out.getFD().sync(); } catch (Exception ignored) {}
            out.close();
            out = null;
            if (t.size > 0 && total != t.size) {
                throw new IOException("合并后长度校验失败：期望 " + t.size + "，实际 " + total);
            }
            if (t.size <= 0) t.size = total;
            File tmp = partFile(t);
            if (tmp.exists() && !tmp.delete()) throw new IOException("无法清理旧临时文件");
            if (!merged.renameTo(tmp)) throw new IOException("合并文件重命名失败");
            ok = true;
        } finally {
            if (out != null) {
                try { out.close(); } catch (Exception ignored) {}
            }
            if (!ok && merged.exists()) {
                try { merged.delete(); } catch (Exception ignored) {}
            }
        }
    }

    /** 读取整个分块文件写入 out，返回字节数；超过预期长度视为异常 */
    private static long copyExact(File src, OutputStream out, byte[] buf, long expect) throws IOException {
        InputStream in = new FileInputStream(src);
        try {
            long total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                total += n;
                if (total > expect) throw new IOException("分块文件比预期更大");
            }
            return total;
        } finally {
            try { in.close(); } catch (Exception ignored) {}
        }
    }

    /** 分块临时文件长度与 session 记录的 pos 对齐：没文件/偏短则回退 pos，偏长则截断 */
    private void alignChunkFiles(Task t) throws IOException {
        for (int i = 0; i < t.chunks(); i++) {
            long oldPos = t.pos[i];
            long start = t.start(i);
            long end = t.end(i);
            long chunkLen = end - start + 1;
            File cf = chunkFile(t, i);
            long actual = cf.exists() ? cf.length() : 0;
            long want = t.pos[i] - start;
            if (want < 0) want = 0;
            if (want > chunkLen) want = chunkLen;
            if (actual > want) {
                RandomAccessFile raf = new RandomAccessFile(cf, "rw");
                try { raf.setLength(want); } finally { raf.close(); }
            } else if (actual < want) {
                want = actual;
            }
            t.pos[i] = start + want;
            if (t.pos[i] > end + 1) t.pos[i] = end + 1;
            // Issue #12：回退 pos 时同步扣减全局已完成字节，避免进度虚高
            if (t.pos[i] < oldPos) doneBytes.addAndGet(-(oldPos - t.pos[i]));
        }
    }

    /** 兼容旧版本会话：旧格式只有一个 name.part、多块进度都写在这个文件里。
     *  升级后首次运行时把旧文件里各块的有效区间拆到 part.N，避免丢进度。 */
    private boolean migrateLegacyPart(Task t) {
        File legacy = partFile(t);
        if (legacy == null || !legacy.exists() || legacy.length() <= 0) return false;
        if (t.chunks() <= 1) return false;
        for (int i = 0; i < t.chunks(); i++) {
            if (chunkFile(t, i).exists()) return false;   // 已经是新格式
        }
        RandomAccessFile src = null;
        boolean ok = true;
        try {
            src = new RandomAccessFile(legacy, "r");
            long srcLen = src.length();
            for (int i = 0; i < t.chunks(); i++) {
                long start = t.start(i);
                long end = t.end(i);
                long have = Math.min(t.pos[i], end + 1) - start;
                if (have <= 0 || start >= srcLen) continue;
                have = Math.min(have, srcLen - start);
                File cf = chunkFile(t, i);
                RandomAccessFile dst = new RandomAccessFile(cf, "rw");
                try {
                    byte[] buf = new byte[65536];
                    src.seek(start);
                    long done = 0;
                    while (done < have) {
                        int r = src.read(buf, 0, (int) Math.min(buf.length, have - done));
                        if (r <= 0) break;
                        dst.write(buf, 0, r);
                        done += r;
                    }
                    dst.setLength(done);
                } finally {
                    try { dst.close(); } catch (Exception ignored) {}
                }
            }
        } catch (Exception e) {
            ok = false;
            appendLog("旧版临时文件迁移失败（将重新下载该文件）: " + t.name + " - " + e.getMessage());
        } finally {
            if (src != null) {
                try { src.close(); } catch (Exception ignored) {}
            }
        }
        if (ok) {
            if (!legacy.delete()) appendLog("旧版 .part 删除失败: " + t.name);
        } else {
            doneBytes.addAndGet(-t.downloaded());   // Issue #12
            deleteChunkFiles(t);
            for (int i = 0; i < t.pos.length; i++) t.pos[i] = t.start(i);
        }
        return ok;
    }

    /** 删除分块文件（part.N 与 merge） */
    private void deleteChunkFiles(Task t) {
        for (int i = 0; i < t.pos.length; i++) {
            File f = chunkFile(t, i);
            if (f.exists()) {
                try { f.delete(); } catch (Exception ignored) {}
            }
        }
        File m = mergeFile(t);
        if (m.exists()) {
            try { m.delete(); } catch (Exception ignored) {}
        }
    }

    /** 删除某个任务的全部临时文件：name.part、name.part.N、name.merge */
    private void deleteTaskTemp(Task t) {
        if (t == null || t.name == null) return;
        String base = t.name;
        if (base.indexOf('/') >= 0 || base.indexOf('\\') >= 0 || base.contains("..")) return;
        File[] files = tmpDir().listFiles();
        if (files == null) return;
        String partPrefix = base + ".part.";
        for (File f : files) {
            String n = f.getName();
            boolean hit = n.equals(base + ".part") || n.equals(base + ".merge");
            if (!hit && n.startsWith(partPrefix)) {
                String suf = n.substring(partPrefix.length());
                hit = suf.length() > 0;
                for (int i = 0; i < suf.length() && hit; i++) {
                    hit = Character.isDigit(suf.charAt(i));
                }
            }
            if (hit) {
                try { f.delete(); } catch (Exception ignored) {}
            }
        }
    }

    private static long copyAndCount(File src, OutputStream out) throws IOException {
        InputStream in = new FileInputStream(src);
        try {
            byte[] buf = new byte[65536];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                total += n;
            }
            return total;
        } finally {
            try { in.close(); } catch (Exception ignored) {}
        }
    }
    @Override
    protected void onDestroy() {
        destroyed = true;   // #2 缓解：先置位，旧实例残留任务不再写订阅配置
        // BUG-029：清掉 ticker / 延迟任务 / 完成回调，避免已销毁 Activity 被 Handler 持续引用
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
        if (!downloading) {
            cancelled = true;
            if (pool != null) pool.shutdownNow();
        }
        // P3-1：订阅线程池随 Activity 销毁关闭，避免重建泄漏核心线程
        if (subPool != null) { subPool.shutdownNow(); subPool = null; }
        // 下载中退出界面：前台服务保活，任务继续
    }
}
