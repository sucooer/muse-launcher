package com.seekstars.muselauncher;

import android.Manifest;
import android.app.ActivityManager;
import android.app.Dialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.animation.LayoutTransition;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.util.Base64;
import android.util.Log;
import android.util.LruCache;
import android.util.SparseArray;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.HttpAuthHandler;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebBackForwardList;
import android.webkit.WebChromeClient;
import android.webkit.WebHistoryItem;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.Spinner;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends AppCompatActivity {

    private static final String START_URL = "https://muse.ai/";
    private static final int FIRST_FILE_REQUEST = 30000;
    private static final int LAST_FILE_REQUEST = 39999;
    private static int nextFileRequest = FIRST_FILE_REQUEST; // Main thread only; survives activity recreation.
    private int activeFileRequest = -1;
    private static final int REQ_CONFIG = 10002;
    private static final int REQ_WEB_PERMISSION = 10003;
    private static final int REQ_SHARED_ADD_FILES = 10004;
    private static final int REQ_SHARED_EXPORT_ZIP = 10005;
    private static final int REQ_SHARED_IMPORT_ZIP = 10006;
    private static final int REQ_PLUGIN_MIC = 10007;
    private static final int REQ_POST_NOTIFICATIONS = 10008;
    private static final int REQ_APPROVAL_NOTIFICATION = 10009;
    private static final long SHARED_FEED_ARM_MS = 45_000L;
    private static final String PLUGIN_SANDBOX_PROFILE = "plugin_sandbox";
    private static final long MIN_SPLASH_MS = 500;
    private static final long SPLASH_TIMEOUT_MS = 8000;
    private static final long POPUP_BRIDGE_TIMEOUT_MS = 15000;
    /** 退到后台超过此时长后回到前台，主动重置底层代理连接并触发前端重连，避免 WebSocket/QUIC 僵死 */
    private static final long STALE_BACKGROUND_RESET_MS = 2L * 60L * 1000L;
    /** muse.ai 登录会话 cookie（httpOnly）。匿名访问只会落下 hatch_native_auth_* 等流程 cookie。 */
    private static final String AUTH_COOKIE_MARKER = "hatch_sess=";

    /** 进程目录隔离切换发射器测试钩子（生产为 null，默认启动 ProcessSwitchActivity）。 */
    interface ProcessSwitchLauncher {
        void launch(Intent switchIntent);
    }

    static volatile ProcessSwitchLauncher processSwitchLauncherForTest;

    /** 切号执行结果：区分同进程已就绪、正在跨进程交接重启、或因隔离限制/错误失败。 */
    private enum SwitchResult {
        READY,
        RESTART_PENDING,
        FAILED
    }

    private AccountsStore store;
    private WebViewIsolationManager isolationManager;
    private ProfileStore profileStore;
    /** 本进程的启动自愈/安全阀决策（只在首个 MainActivity 评估一次，重建 Activity 不重算） */
    private static StartupGuard.Plan startupPlan;
    private static boolean startupCompleted;
    /** 安全阀模式：本进程不自动启动代理；用户手动保存代理/改账号配置时解除 */
    private static boolean proxyAutoStartSuppressed;
    /** 原生网络代理短缓存：插件市场一屏缩略图不要逐张重跑核心 ensure（仅后台线程访问） */
    private volatile String cachedNativeProxy;
    private volatile long cachedNativeProxyAccountId = Long.MIN_VALUE;
    private volatile long cachedNativeProxyAtMs;
    private boolean multiProfileSupported = true;
    private String pendingPostSwitchUrl;
    private boolean pendingPostSwitchFullscreen;
    private boolean processSwitchInFlight;
    private long proxySwitchGen;
    private boolean darkTheme = true;
    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback networkCallback;
    private volatile boolean networkResetNeeded;
    private volatile boolean networkCallbackReady;
    private volatile long lastNetworkHandle = -1L;
    private volatile boolean lastVpnActive;
    private final Runnable debouncedNetworkRecovery = this::runDebouncedNetworkRecovery;
    private long backgroundedAtMs;
    private String lastLoadedCurrentProxy = "";
    private long pendingProfileSyncAccountId = -1L;

    private View rootFrame;
    private DrawerLayout drawerLayout;
    private View drawerContent;
    private View rail;
    private View edgeSwipe;
    private View btnExitFullscreen;
    private View mainContentArea;
    private ImageButton btnRailExpand;
    private ImageButton btnThemeToggle;
    private ImageButton btnFullscreen;
    private ImageButton btnRailAdd;
    private ImageButton btnDrawerThemeToggle;
    private ImageButton btnCollapse;
    private LinearLayout railAvatars;
    private View bottomAccountBar;
    private View bottomBarRow;
    private View bottomSettingsItem;
    private LinearLayout bottomAccountItems;
    private LinearLayout accountList;
    private long draggingAccountId = -1;
    private boolean dragDropHandled;
    private View searchBox;
    private ImageView searchIcon;
    private EditText searchInput;
    private TextView drawerTitle;
    private View drawerEmpty;
    private TextView accCount;
    private View btnAddAccount;
    private ImageView addPlusIcon;
    private TextView addAccountTitle;
    private TextView addAccountSub;
    private ImageView shieldIcon;
    private TextView drawerFootnote;
    private FrameLayout webContainer;
    private View emptyState;
    private TextView emptyTile;
    private TextView emptyTitle;
    private TextView emptySub;
    private View standbyState;
    private TextView standbyTile;
    private TextView standbyTitle;
    private TextView standbySub;
    private View splash;
    private TextView splashTile;
    private TextView splashName;
    private TextView splashSub;
    private View errorOverlay;
    private TextView errorTile;
    private TextView errorTitle;
    private TextView errorMsg;
    private TextView errorHint;
    private TextView btnErrorConfig;
    private TextView btnErrorUseDirect;
    private String lastErrorMsg;
    private View btnBackToMuse;
    private ImageView iconBackToMuse;
    private TextView textBackToMuse;
    private ProgressBar webLoadProgress;
    private FrameLayout fullscreenVideoContainer;
    private View customFullscreenView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private Dialog activeContextDialog;
    private View downloadBanner;
    private FrameLayout downloadBadge;
    private ImageView downloadBadgeIcon;
    private TextView textDownloadTitle;
    private TextView textDownloadSaved;
    private ProgressBar downloadProgressBar;
    private TextView btnOpenDownload;
    private View btnGlobalSettings;
    private ImageView globalSettingsIcon;
    private TextView globalSettingsTitle;
    private TextView globalSettingsBadge;
    private int autoApproveLevel;
    private boolean autoApproveExtended;
    private final Map<WebView, AutoApproveHelper.Policy> appliedApprovalPolicies = new java.util.WeakHashMap<>();
    private ApprovalSession approvalSession;
    private BackgroundApprovalService.Client approvalService;
    private boolean releasingApprovalUi;
    private boolean approvalActivityResumed;
    private boolean approvalServiceFailed;
    private boolean approvalOffline;
    private final Map<WebView, Runnable> approvalHandoffs = new HashMap<>();
    private final Map<WebView, Runnable> approvalRetries = new HashMap<>();
    private final Map<WebView, Runnable> approvalCooldowns = new HashMap<>();
    private final Map<WebView, Runnable> approvalReloads = new HashMap<>();
    private static final long APPROVAL_RELOAD_GRACE_MS = 30_000L;
    private Dialog globalSettingsDialog;
    private View updateBadgeDot;
    private TextView updateVersionSub;
    private TaskBoardStore taskBoard;
    private boolean taskBoardEnabled;
    private boolean taskHistoryEnabled = true;
    private boolean systemNotificationsEnabled;
    private String notifyIntentToken = "";
    private final NotificationProbeHelper.NotificationThrottle notifyThrottle =
            new NotificationProbeHelper.NotificationThrottle();
    private final AccountOverviewHelper.NotificationEventDeduper notifyEventDeduper =
            new AccountOverviewHelper.NotificationEventDeduper();
    private FavoritesStore favoritesStore;
    private PromptMemoryStore promptMemoryStore;
    private final Map<Long, Integer> lastTitleUnreadByAccount = new ConcurrentHashMap<>();
    private Runnable pendingRefreshNotifyCard;
    private boolean showingTaskTab;
    private boolean taskListDirty = true;
    private View railTaskWrap;
    private ImageButton btnRailTasks;
    private TextView railTaskBadge;
    private View drawerTabBar;
    private TextView tabAccounts;
    private TextView tabTasks;
    private View accountListWrap;
    private View taskBoardPanel;
    private TextView taskBoardSummary;
    private TextView btnClearAllTasks;
    private TextView taskBoardEmpty;
    private EditText taskSearchInput;
    private LinearLayout taskList;
    private long taskOpenAttemptCounter;
    private TaskOpenAttempt pendingTaskOpen;
    private SharedSpaceStore sharedSpace;
    private boolean sharedSpaceEnabled = false;
    private boolean sharedAutoArchiveEnabled;
    private boolean showingSharedTab;
    private boolean sharedListDirty = true;
    private final Map<String, SharedSpaceStore.ArtifactItem> selectedSharedItems = new LinkedHashMap<>();
    // The workflow / pool URI slot is never used for manual handoffs.
    private Uri pendingSharedFeedUri;
    private long pendingSharedFeedExpiresAt;
    private SharedHandoff.Target pendingFeedTarget;
    private SharedHandoff.Target chooserTarget;
    private AlertDialog chooserDialog;
    private final ExecutorService handoffExecutor = new ThreadPoolExecutor(
            0, 1, 30L, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
    private java.util.concurrent.Future<?> handoffWork;
    private String preparingHandoffId;
    private final SharedHandoff.Pending pendingManualFeed = new SharedHandoff.Pending();
    private long sharedTargetGeneration;
    private final ThreadPoolExecutor quickImageExecutor = new ThreadPoolExecutor(
            0, 1, 15L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(1));
    private WorkbenchSheet incomingQuickAsk;
    private View railSharedWrap;
    private ImageButton btnRailShared;
    private TextView railSharedBadge;
    private TextView tabShared;
    private View sharedSpacePanel;
    private TextView btnSharedWsPicker;
    private TextView sharedBoundAccountsText;
    private TextView sharedUnboundWarning;
    private TextView btnSharedNewWs;
    private TextView btnSharedImportWs;
    private TextView btnSharedExportWs;
    private TextView btnSharedDeleteWs;
    private TextView btnSharedClearWs;
    private TextView btnSharedClipboard;
    private TextView btnSharedAddFiles;
    private TextView btnSharedAutoArchive;
    private TextView sharedSpaceSummary;
    private TextView btnSharedSelectAll;
    private TextView sharedSpaceEmpty;
    private LinearLayout sharedItemList;
    private TextView btnSharedFeed;
    private TextView sharedFeedHint;
    private WorkflowEngine workflowEngine;
    private boolean showingWorkflowSubTab = true;
    private boolean showingSharedHandoffSubTab;
    private boolean workflowAutoSend;
    private View sharedSubTabBar;
    private TextView btnSharedSubWorkflow;
    private TextView btnSharedSubFiles;
    private TextView btnSharedSubHandoffs;
    private View sharedWorkflowView;
    private View sharedFilesView;
    private View sharedHandoffsView;
    private SharedHandoffPanel sharedHandoffPanel;
    private TextView btnWfSetup;
    private TextView btnWfImportDag;
    private TextView btnWfAutoSend;
    private View workflowGoalCard;
    private TextView workflowGoalText;
    private TextView workflowPlannerText;
    private TextView btnWfDispatchPlanner;
    private TextView btnWfDispatchReplan;
    private TextView workflowStatusText;
    private TextView workflowEmptyText;
    private LinearLayout workflowNodeList;
    private MergedPoolStore mergedPools;
    /** 额度 action 发现单飞：部署级全局 id，只许一个账号扫 chunk，其余等种子广播。 */
    private long quotaDiscOwnerId = -1L;
    private long quotaDiscLeaseUntilMs;
    private long quotaDiscCooldownUntilMs;
    private String quotaDiscLastStaleId = "";
    private String quotaSeedBroadcastId = "";
    private long quotaSeedBroadcastAtMs;
    private final Set<String> expandedPoolIds = new HashSet<>();
    private String editPoolId;
    private EditText renamePoolInput;
    private final Map<String, PoolHandoffWaiter> pendingPoolHandoffs = new ConcurrentHashMap<>();
    private final Map<String, StreamedHandoffSession> activeMediaStreams = new ConcurrentHashMap<>();
    private record HandoffDownload(long accountId, List<File> files) {}
    private final Map<String, HandoffDownload> pendingHandoffDownloads = new ConcurrentHashMap<>();
    private final Map<Long, PendingPoolStitch> pendingPoolStitches = new HashMap<>();
    private final Map<String, Runnable> pendingRevealActions = new ConcurrentHashMap<>();
    private final Map<Long, Runnable> pendingPreloadReveals = new HashMap<>();
    private String activeQuotaPoolId;
    private long activeQuotaAccountId;
    private boolean activeQuotaBalanceConfirmMode;
    private boolean poolBalanceDialogShowing;
    private long lastAutoHandoffAtMs;
    private boolean poolHandoffBusy;
    private NetworkProvisionSession activeNetProvision;
    private NetworkUnpairSession activeNetUnpair;
    private int networkConcurrency = AccountsStore.DEFAULT_NETWORK_CONCURRENCY;
    private long pendingNetProvisionAccountId = -1L;
    private Runnable pendingNetProvisionAction;
    private final Map<Long, List<Runnable>> pendingNetReadyCallbacks = new HashMap<>();
    private TextView btnMergeAccounts;
    private View mergedPoolBar;
    private View poolBarLeft;
    private View mergedPoolBarDivider;
    private TextView poolBarTitle;
    private TextView btnPoolActiveMember;
    private ImageButton btnPoolMore;
    private View mergedQuotaBanner;
    private TextView poolQuotaText;
    private TextView btnPoolQuotaAction;
    private TextView btnPoolQuotaDismiss;
    private View downloadDirCard;
    private TextView downloadDirTitle;
    private TextView downloadDirPath;
    private TextView btnPickDownloadDir;
    private TextView btnResetDownloadDir;
    private View updateCard;
    private TextView updateCardTitle;
    private TextView btnCheckUpdate;
    private ActivityResultLauncher<Uri> pickDownloadDirLauncher;
    private ActivityResultLauncher<Intent> installPermissionLauncher;
    private ActivityResultLauncher<Intent> vpnPermissionLauncher;
    private ActivityResultLauncher<String> notificationPermissionLauncher;
    private Runnable pendingAfterNotification;
    private Runnable pendingVpnGranted;
    private Runnable pendingVpnDenied;
    private GlobalProxyVpnService.Listener vpnCardListener;
    /** 未授权提示本次进程只弹一次（不能静默，也不能每次冷启动刷屏到烦）。 */
    private static boolean vpnUnauthorizedWarned;
    private ActivityResultLauncher<String> backupExportLauncher;
    private ActivityResultLauncher<String> reviewExportLauncher;
    private String pendingReviewMarkdown;
    private ActivityResultLauncher<String[]> backupImportLauncher;
    private boolean pendingExportIncludeCreds = false;
    private ActivityResultLauncher<String[]> importPluginZipLauncher;

    // 扩展插件宿主状态（未启动插件时 WebView/语音对象全部为 null，零常驻内存）
    private PluginManager pluginManager;
    private final LruCache<String, Bitmap> pluginThumbCache = new LruCache<>(24);
    private View btnDrawerPlugins;
    private ImageView drawerPluginsIcon;
    private TextView drawerPluginsTitle;
    private TextView drawerPluginsBadge;
    private View pluginOverlay;
    private View pluginHostBar;
    private View pluginBarDivider;
    private TextView pluginHostTitle;
    private TextView btnPluginFuel;
    private TextView btnPluginPeek;
    private ImageButton btnPluginClose;
    private FrameLayout pluginWebContainer;
    private View btnReturnToPlugin;
    private ImageView iconReturnToPlugin;
    private TextView textReturnToPlugin;
    private Dialog pluginManagerDialog;
    private volatile PluginManifest activePlugin;
    private volatile WebView activePluginWebView;
    private PluginStorage activePluginStorage;
    private PluginVoiceHelper activePluginVoice;
    private boolean pluginPeekingMuse;
    private long activeFuelAccountId = -1L;
    private String activeFuelRequestId;
    private final MuseTextChannelRouter textChannelRouter = new MuseTextChannelRouter();
    private final Map<String, TextChannelCallback> textChannelCallbacks = new HashMap<>();
    private final java.util.concurrent.atomic.AtomicLong textChannelSeq = new java.util.concurrent.atomic.AtomicLong(1L);
    private String pendingPluginSttLang;
    private volatile String cachedPluginContextJson = "{}";
    private final List<String> fuelDebugLog = new ArrayList<>();

    private static final String UPDATE_DOWNLOAD_TOKEN = "__app_update__";
    /** 闲置 30 秒自动回收下载工作线程，不下载时零后台线程常驻 */
    private final ExecutorService downloadExecutor = new ThreadPoolExecutor(
            0, 1, 30L, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
    private final Map<String, WebDownloadSession> activeWebDownloads = new ConcurrentHashMap<>();
    private String bannerDownloadToken;
    private boolean bannerShowsApkReady;
    private MediaDownloadHelper.SavedMedia lastSavedMedia;
    private AppUpdateHelper.ReleaseInfo availableUpdate;
    private boolean checkingUpdate;
    private Dialog activeUpdateDialog;
    private File pendingInstallApk;
    private AtomicBoolean activeUpdateCancelFlag;
    private final Runnable hideDownloadBannerRunnable = this::hideDownloadBannerAnimated;

    private static final class TaskOpenAttempt {
        final long id;
        final long accountId;
        final String taskKey;
        final String targetUrl;
        final WebView webView;
        final Runnable afterOpen;

        TaskOpenAttempt(long id, long accountId, String taskKey, String targetUrl, WebView webView,
                        Runnable afterOpen) {
            this.id = id;
            this.accountId = accountId;
            this.taskKey = taskKey;
            this.targetUrl = targetUrl;
            this.webView = webView;
            this.afterOpen = afterOpen;
        }
    }

    /** 每个账号一个独立 WebView（Profile 只能在 WebView 初始化前设置一次）；按设备内存动态设定常驻上限 */
    private LruAccountRegistry<WebView> webViews = new LruAccountRegistry<>(3);
    private final SparseArray<Boolean> webLoaded = new SparseArray<>();
    /** 主框架加载出错标记（错误遮罩依据），重试成功后清除 */
    private final SparseArray<Boolean> webErrored = new SparseArray<>();
    /** 加载耗时统计起点 */
    private final SparseArray<Long> loadStartAt = new SparseArray<>();
    /** 每个 WebView 实例的启动期自动恢复状态机（按实例身份，销毁即移除） */
    private final Map<WebView, StartupReloadPolicy> startupReloadPolicies =
            new IdentityHashMap<>();
    /** 临时用于捕获 window.open / target="_blank" 的桥接 WebView，防止泄漏 */
    private final Set<WebView> transientPopups = new HashSet<>();
    private WebView currentWebView;
    /** 后台预加载：当前页加载完后空闲逐个预载未加载账号（并发 1），切号即秒切 */
    private long preloadAccountId = -1L;
    private final Runnable preloadRunnable = this::preloadNextAccount;
    private final Runnable preloadTimeoutRunnable = () -> {
        if (preloadAccountId >= 0L) finishPreload(preloadAccountId);
    };
    private Context cachedThemedContext;
    private boolean timersPaused;
    private boolean inBackground;
    private boolean delayedEvictPending;
    private final Runnable recheckBackgroundResources = this::applyBackgroundResourcePolicy;
    private long lastLoggedProbeAt;
    private final Runnable delayedEvictRunnable = () -> {
        delayedEvictPending = false;
        if (inBackground && !isFinishing() && !isDestroyed()
                && autoApproveLevel == AutoApproveHelper.LEVEL_FULL_BACKGROUND) {
            if (!hasSystemNotificationsKeepAlive()) {
                Set<Long> protectedIds = collectProtectedWebViewAccountIds();
                for (var entry : webViews.snapshot().entrySet()) {
                    if (canReleaseApprovalPage(entry.getKey(), entry.getValue(), protectedIds)) {
                        evictAfterHandoff(entry.getKey(), entry.getValue());
                    }
                }
            }
            return;
        }
        if (inBackground && autoApproveLevel != AutoApproveHelper.LEVEL_FULL_BACKGROUND
                && !isFinishing() && !isDestroyed()) {
            AvatarStore.trimMemory();
            AvatarTile.trimMemory();
            evictInactiveWebViews(true);
        }
    };

    private long editId = -1;
    private long confirmDelId = -1;
    private boolean hibernatedGroupExpanded;
    private long lastDrawerQuotaProbeAtMs;
    private EditText renameInput;
    private long splashShownAt;
    private final Runnable hideSplashRunnable = this::hideSplash;
    private ValueCallback<Uri[]> fileCallback;
    private File pendingCameraFile;
    private Uri pendingCameraUri;
    private PermissionRequest pendingPermissionRequest;
    private String[] pendingPermissionResources;
    private boolean fullscreen;
    private float edgeStartX;
    private long edgeDownAt;
    private float fabDownRawX;
    private float fabDownRawY;
    private float fabStartTransX;
    private float fabStartTransY;
    private boolean fabDragging;

    /** M4: 登录态分块探测。androidx Profile API 强制主线程调用，无法后台化；
     *  改为主线程分块（每块 20 个账号，块间让出一帧），账号多时不阻塞 UI，脏标记合并请求 */
    private static final int PROBE_CHUNK = 20;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    /** 代理核心就绪回调在后台线程触发，一律转 UI 线程再碰 WebView */
    private final Runnable proxyCoreReadyListener =
            () -> mainHandler.post(this::reloadStartupPendingWebViews);
    /** 显式保存/测试全局代理切核心期间不响应就绪重载（那时核心跑的是全局
     *  链接，恢复到当前有效代理后由显式路径自己补一次检查） */
    private volatile boolean explicitCoreSwitchInProgress;
    private NativeApprovalClient nativeApprovals;
    private ApprovalGateway approvalGateway;
    private ApprovalAuthorization approvalAuthorization;
    private final java.util.WeakHashMap<WebView, String> musePageTargetKeys = new java.util.WeakHashMap<>();
    private final java.util.Set<WebView> probingMusePageTargets =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private final java.util.WeakHashMap<WebView, Integer> musePageProbeAttempts = new java.util.WeakHashMap<>();
    private final java.util.WeakHashMap<WebView, Runnable> musePageProbeRetries = new java.util.WeakHashMap<>();
    private final java.util.WeakHashMap<WebView, Integer> musePageLoadGen = new java.util.WeakHashMap<>();
    private final java.util.concurrent.atomic.AtomicBoolean probeRunning =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private final java.util.concurrent.atomic.AtomicBoolean probeDirty =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private List<Account> probeQueue;
    private int probeIndex;
    private boolean probeChanged;

    private final Runnable probeStep = this::probeStep;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // 日志最先装：黑屏/崩溃也要在 Download/MuseLauncherPlus/logs/ 留下痕迹。
        // AppLog 内部全后台 + 吞异常，绝不阻塞或拖垮启动。
        AppLog.init(this);
        store = new AccountsStore(this);
        if (startupPlan == null) {
            boolean hasState = !store.all().isEmpty() || store.isFullscreen()
                    || store.getGlobalProxySources().isConfigured();
            startupPlan = StartupGuard.decide(store.getLastSeenVersionCode(),
                    BuildConfig.VERSION_CODE, store.getIncompleteStartupStreak(),
                    store.isFullscreen(), hasState);
            // 同步落盘（commit）：这次启动若又黑屏被杀，下次必须看得到未完成标记。
            // 只清坏的恢复状态（持久化全屏）；账号、登录态、代理配置本身一概不动。
            store.saveStartupState(startupPlan.versionToPersist,
                    startupPlan.streakToPersist, startupPlan.clearPersistedFullscreen);
            proxyAutoStartSuppressed = !startupPlan.autoStartProxy;
            AppLog.log("Startup", "start ver=" + BuildConfig.VERSION_NAME
                    + "(" + BuildConfig.VERSION_CODE + ") device=" + Build.MANUFACTURER
                    + " " + Build.MODEL + " android=" + Build.VERSION.RELEASE
                    + " sdk=" + Build.VERSION.SDK_INT
                    + " firstRunOfVersion=" + startupPlan.firstRunOfVersion
                    + " healed=" + startupPlan.healedLegacyState
                    + " safeMode=" + startupPlan.safeMode
                    + " streak=" + startupPlan.streakToPersist
                    + " restoreFullscreen=" + startupPlan.restoreFullscreen
                    + " autoStartProxy=" + startupPlan.autoStartProxy);
        }
        ProxyHelper.init(this, store);
        // 必须在 autostart / 首次 switchTo 之前注册：核心就绪后恢复启动期
        // 向死本机口加载而失败/挂起的 WebView（onDestroy 注销）。
        ProxyCore.setReadyListener(proxyCoreReadyListener);
        approvalSession = BackgroundApprovalService.sessionFor(store);
        nativeApprovals = approvalSession.approvals;
        approvalService = new BackgroundApprovalService.Client(this, approvalSession);
        approvalGateway = approvalSession.gateway;
        approvalSession.uiObserver = () -> mainHandler.post(() -> {
            if (!releasingApprovalUi && !isFinishing() && !isDestroyed()) {
                syncLoadedApprovals();
                refreshApprovalSelection(globalSettingsDialog);
            }
        });
        taskBoard = approvalSession.tasks;
        taskBoard.attachAccountsStore(store);
        darkTheme = store.isDarkTheme();
        AppCompatDelegate.setDefaultNightMode(
                darkTheme ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);
        LocaleHelper.applyLanguage(store.getLanguage());
        super.onCreate(savedInstanceState);

        isolationManager = WebViewIsolationManager.getInstance(this);
        boolean hwMultiProfile = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);
        multiProfileSupported = hwMultiProfile;
        if (!multiProfileSupported) {
            // 鸿蒙/旧版 WebView 兼容模式：不阻断启动，共享登录态继续运行（提示在 onCreate 末尾弹）；
            // 最终 multiProfileSupported 由下方 isolationManager 探测结果再定（进程目录隔离时为 false）
            AppLog.log("Startup", "webview multi-profile unsupported, compat mode");
        }
        if (BuildConfig.DEBUG) {
            WebView.setWebContentsDebuggingEnabled(true);
        }

        setContentView(R.layout.activity_main);
        webViews = new LruAccountRegistry<>(resolveWebViewCapacity());
        checkStoreNotice();
        if (hwMultiProfile) {
            try {
                profileStore = ProfileStore.getInstance();
            } catch (Exception e) {
                hwMultiProfile = false;
                profileStore = null;
            }
        } else {
            profileStore = null;
        }
        long probeAnchorId = store.getCurrentId();
        if (probeAnchorId <= 0L) {
            Account firstActiveForProbe = store.firstActiveAccount();
            if (firstActiveForProbe != null) probeAnchorId = firstActiveForProbe.id;
        }
        WebViewIsolationManager.Mode resolvedIsolation =
                isolationManager.recordMultiProfileProbeResult(hwMultiProfile, probeAnchorId);
        multiProfileSupported = (resolvedIsolation == WebViewIsolationManager.Mode.MULTI_PROFILE)
                && profileStore != null;
        if (!multiProfileSupported) {
            profileStore = null;
        }

        rootFrame = findViewById(R.id.rootFrame);
        drawerLayout = findViewById(R.id.drawerLayout);
        drawerContent = findViewById(R.id.drawerContent);
        rail = findViewById(R.id.rail);
        edgeSwipe = findViewById(R.id.edgeSwipe);
        btnExitFullscreen = findViewById(R.id.btnExitFullscreen);
        if (btnExitFullscreen != null) {
            btnExitFullscreen.setOnClickListener(v -> exitFullscreen());
        }
        mainContentArea = findViewById(R.id.mainContentArea);
        btnRailExpand = findViewById(R.id.btnRailExpand);
        btnThemeToggle = findViewById(R.id.btnThemeToggle);
        btnFullscreen = findViewById(R.id.btnFullscreen);
        btnDrawerThemeToggle = findViewById(R.id.btnDrawerThemeToggle);
        btnCollapse = findViewById(R.id.btnCollapse);
        bottomAccountBar = findViewById(R.id.bottomAccountBar);
        bottomAccountItems = findViewById(R.id.bottomAccountItems);
        bottomBarRow = findViewById(R.id.bottomBarRow);
        bottomSettingsItem = findViewById(R.id.bottomSettingsItem);
        if (bottomSettingsItem != null) {
            bottomSettingsItem.setOnClickListener(v -> showBottomSettingsMenu(v));
        }
        // 彻底放弃侧边：rail 不显示，抽屉锁定关闭（仅任务/共享面板程序化打开）
        if (rail != null) rail.setVisibility(View.GONE);
        if (drawerLayout != null && drawerContent != null) {
            drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED, drawerContent);
        }
        accountList = findViewById(R.id.accountList);
        accountList.setOnDragListener(this::onAccountListDrag);
        searchBox = findViewById(R.id.searchBox);
        searchIcon = findViewById(R.id.searchIcon);
        searchInput = findViewById(R.id.drawerSearch);
        drawerTitle = findViewById(R.id.drawerTitle);
        drawerEmpty = findViewById(R.id.drawerEmpty);
        accCount = findViewById(R.id.accCount);
        btnAddAccount = findViewById(R.id.btnAddAccount);
        addPlusIcon = findViewById(R.id.addPlusIcon);
        addAccountTitle = findViewById(R.id.addAccountTitle);
        addAccountSub = findViewById(R.id.addAccountSub);
        shieldIcon = findViewById(R.id.shieldIcon);
        drawerFootnote = findViewById(R.id.drawerFootnote);
        webContainer = findViewById(R.id.webContainer);
        errorOverlay = findViewById(R.id.errorOverlay);
        errorTile = findViewById(R.id.errorTile);
        errorTitle = findViewById(R.id.errorTitle);
        errorMsg = findViewById(R.id.errorMsg);
        errorHint = findViewById(R.id.errorHint);
        btnErrorConfig = findViewById(R.id.btnErrorConfig);
        btnErrorUseDirect = findViewById(R.id.btnErrorUseDirect);
        emptyState = findViewById(R.id.emptyState);
        emptyTile = findViewById(R.id.emptyTile);
        emptyTitle = findViewById(R.id.emptyTitle);
        emptySub = findViewById(R.id.emptySub);
        standbyState = findViewById(R.id.standbyState);
        standbyTile = findViewById(R.id.standbyTile);
        standbyTitle = findViewById(R.id.standbyTitle);
        standbySub = findViewById(R.id.standbySub);
        View btnStandbyPick = findViewById(R.id.btnStandbyPick);
        if (btnStandbyPick != null) {
            btnStandbyPick.setOnClickListener(v -> {
                if (drawerLayout != null && drawerContent != null) {
                    if (fullscreen) exitFullscreen();
                    drawerLayout.openDrawer(drawerContent);
                }
            });
        }
        splash = findViewById(R.id.splash);
        splashTile = findViewById(R.id.splashTile);
        splashName = findViewById(R.id.splashName);
        splashSub = findViewById(R.id.splashSub);
        btnBackToMuse = findViewById(R.id.btnBackToMuse);
        iconBackToMuse = findViewById(R.id.iconBackToMuse);
        textBackToMuse = findViewById(R.id.textBackToMuse);
        webLoadProgress = findViewById(R.id.webLoadProgress);
        fullscreenVideoContainer = findViewById(R.id.fullscreenVideoContainer);
        downloadBanner = findViewById(R.id.downloadBanner);
        downloadBadge = findViewById(R.id.downloadBadge);
        downloadBadgeIcon = findViewById(R.id.downloadBadgeIcon);
        textDownloadTitle = findViewById(R.id.textDownloadTitle);
        textDownloadSaved = findViewById(R.id.textDownloadSaved);
        downloadProgressBar = findViewById(R.id.downloadProgressBar);
        btnOpenDownload = findViewById(R.id.btnOpenDownload);
        btnGlobalSettings = findViewById(R.id.btnGlobalSettings);
        globalSettingsIcon = findViewById(R.id.globalSettingsIcon);
        globalSettingsTitle = findViewById(R.id.globalSettingsTitle);
        globalSettingsBadge = findViewById(R.id.globalSettingsBadge);
        autoApproveLevel = store.getAutoApproveLevel();
        autoApproveExtended = store.isAutoApproveExtendedEnabled();
        systemNotificationsEnabled = store.isSystemNotificationsEnabled();
        notifyIntentToken = store.getOrCreateNotifyIntentToken();
        MuseNotificationManager.ensureChannels(this);
        updateBadgeDot = findViewById(R.id.updateBadgeDot);
        updateVersionSub = findViewById(R.id.updateVersionSub);
        if (downloadBanner != null) {
            downloadBanner.setOnClickListener(v -> {
                if (bannerDownloadToken != null) return;
                if (bannerShowsApkReady && pendingInstallApk != null && pendingInstallApk.exists()) {
                    requestInstallApk(pendingInstallApk);
                } else {
                    openLastDownloadedMedia();
                }
            });
        }
        if (btnOpenDownload != null) {
            btnOpenDownload.setOnClickListener(v -> {
                if (bannerDownloadToken != null) {
                    cancelActiveDownload(bannerDownloadToken);
                } else if (bannerShowsApkReady && pendingInstallApk != null && pendingInstallApk.exists()) {
                    requestInstallApk(pendingInstallApk);
                } else {
                    openLastDownloadedMedia();
                }
            });
        }
        // 启动时异步清理过期拍照缓存与旧版安装包，避免缓存目录膨胀
        downloadExecutor.execute(() -> {
            long now = System.currentTimeMillis();
            ResourcePolicy.cleanupStaleCacheFiles(
                    new File(getCacheDir(), "captures"), now, ResourcePolicy.CAPTURE_CACHE_MAX_AGE_MS);
            ResourcePolicy.cleanupStaleCacheFiles(
                    new File(getCacheDir(), "updates"), now, 0L);
        });
        pickDownloadDirLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenDocumentTree(), this::onDownloadDirPicked);
        backupExportLauncher = registerForActivityResult(
                new ActivityResultContracts.CreateDocument("application/json"),
                this::onBackupExportPicked);
        backupImportLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(), this::onBackupImportPicked);
        reviewExportLauncher = registerForActivityResult(
                new ActivityResultContracts.CreateDocument("text/markdown"), this::onReviewExportPicked);
        installPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), result -> {
                    File apk = pendingInstallApk;
                    if (apk != null && apk.exists() && getPackageManager().canRequestPackageInstalls()) {
                        launchApkInstaller(apk);
                    }
                });
        importPluginZipLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(), this::onPluginZipUriPicked);
        vpnPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), result -> {
                    Runnable granted = pendingVpnGranted;
                    Runnable denied = pendingVpnDenied;
                    pendingVpnGranted = null;
                    pendingVpnDenied = null;
                    boolean ok = result.getResultCode() == RESULT_OK;
                    AppLog.log("Proxy", "vpn permission result=" + (ok ? "granted" : "denied")
                            + " pending=" + (granted != null));
                    if (ok && granted != null) granted.run();
                    else if (!ok && denied != null) denied.run();
                    else if (!ok) toast(getString(R.string.gs_proxy_vpn_denied));
                });
        notificationPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(), granted -> {
                    AppLog.log("Proxy", "notification permission=" + granted);
                    Runnable next = pendingAfterNotification;
                    pendingAfterNotification = null;
                    if (next != null) next.run(); // 拒绝不阻塞 VPN
                });
        // 代理 autostart 推迟到 initSharedSpaceUi() 之后（mergedPools 已就绪，
        // 才能按快捷方式/工作组解析将打开的初始账号，账号代理优先于全局）。
        pluginManager = new PluginManager(getFilesDir());
        btnDrawerPlugins = findViewById(R.id.btnDrawerPlugins);
        drawerPluginsIcon = findViewById(R.id.drawerPluginsIcon);
        drawerPluginsTitle = findViewById(R.id.drawerPluginsTitle);
        drawerPluginsBadge = findViewById(R.id.drawerPluginsBadge);
        pluginOverlay = findViewById(R.id.pluginOverlay);
        pluginHostBar = findViewById(R.id.pluginHostBar);
        pluginBarDivider = findViewById(R.id.pluginBarDivider);
        pluginHostTitle = findViewById(R.id.pluginHostTitle);
        btnPluginFuel = findViewById(R.id.btnPluginFuel);
        btnPluginPeek = findViewById(R.id.btnPluginPeek);
        btnPluginClose = findViewById(R.id.btnPluginClose);
        pluginWebContainer = findViewById(R.id.pluginWebContainer);
        btnReturnToPlugin = findViewById(R.id.btnReturnToPlugin);
        iconReturnToPlugin = findViewById(R.id.iconReturnToPlugin);
        textReturnToPlugin = findViewById(R.id.textReturnToPlugin);
        if (btnDrawerPlugins != null) {
            btnDrawerPlugins.setOnClickListener(v -> {
                if (drawerLayout != null && drawerLayout.isDrawerOpen(drawerContent)) {
                    drawerLayout.closeDrawer(drawerContent);
                }
                showPluginManagerDialog();
            });
        }
        if (btnPluginFuel != null) {
            btnPluginFuel.setOnClickListener(v -> showPluginFuelPickerDialog(null));
        }
        if (btnPluginPeek != null) {
            btnPluginPeek.setOnClickListener(v -> enterPluginPeekMode());
        }
        if (btnReturnToPlugin != null) {
            btnReturnToPlugin.setOnClickListener(v -> exitPluginPeekMode());
        }
        if (btnPluginClose != null) {
            btnPluginClose.setOnClickListener(v -> requestPluginClose(false));
        }
        // 插件目录扫描（含目录大小）走后台；安全阀模式启动时干脆不扫，手动开插件页仍可用
        if (startupPlan.scanPluginsAtStartup) refreshDrawerPluginsEntry();
        else if (btnDrawerPlugins != null) btnDrawerPlugins.setVisibility(View.GONE);
        if (pluginOverlay != null) pluginOverlay.setVisibility(View.GONE);
        if (btnPickDownloadDir != null) {
            btnPickDownloadDir.setOnClickListener(v -> openDownloadDirPicker());
        }
        if (btnResetDownloadDir != null) {
            btnResetDownloadDir.setOnClickListener(v -> resetDownloadDir());
        }
        View.OnClickListener updateClickListener = v -> {
            if (availableUpdate != null) {
                showUpdateDialog(availableUpdate);
            } else {
                checkForUpdates(true);
            }
        };
        if (btnGlobalSettings != null) {
            btnGlobalSettings.setOnClickListener(v -> showGlobalSettingsDialog());
        }
        // 原抽屉入口全部迁到底部设置菜单，抽屉内不再展示
        for (int hideId : new int[]{R.id.tabAccounts, R.id.btnAddAccount, R.id.btnMergeAccounts,
                R.id.btnDrawerPlugins, R.id.btnGlobalSettings, R.id.drawerBottomDivider,
                R.id.btnDrawerThemeToggle, R.id.accCount, R.id.shieldIcon,
                R.id.drawerFootnote, R.id.updateVersionSub, R.id.updateBadgeDot}) {
            View hv = findViewById(hideId);
            if (hv != null) hv.setVisibility(View.GONE);
        }
        refreshGlobalSettingsBadgeUi();
        refreshDownloadDirUi();
        refreshUpdateCardUi();
        // 冷启动满 24 小时延迟 3.5 秒静默检查一次更新，避免与首屏网页加载争抢带宽
        mainHandler.postDelayed(() -> {
            if (!isFinishing() && !isDestroyed() && store != null && !startupPlan.safeMode
                    && AppUpdateHelper.shouldAutoCheck(store.getLastUpdateCheckAt(), System.currentTimeMillis())) {
                checkForUpdates(false);
            }
        }, 3500L);

        btnRailExpand.setOnClickListener(v -> showBottomSettingsMenu(bottomSettingsItem));
        btnCollapse.setOnClickListener(v -> drawerLayout.closeDrawer(drawerContent));
        btnThemeToggle.setOnClickListener(v -> setDarkTheme(!darkTheme, true));
        btnDrawerThemeToggle.setOnClickListener(v -> setDarkTheme(!darkTheme, true));
        if (btnRailAdd != null) btnRailAdd.setOnClickListener(v -> addAccount());
        btnAddAccount.setOnClickListener(v -> addAccount());
        findViewById(R.id.btnEmptyAdd).setOnClickListener(v -> addAccount());
        btnFullscreen.setOnClickListener(v -> enterFullscreen());
        setupBackToMuseButton();
        taskBoardEnabled = store.isTaskBoardEnabled();
        taskHistoryEnabled = store.isTaskHistoryEnabled();
        favoritesStore = new FavoritesStore(new File(getFilesDir(), "favorites"));
        promptMemoryStore = new PromptMemoryStore(new File(getFilesDir(), "prompt_memory"));
        setupWorkbenchDrawerButtons();
        railTaskWrap = findViewById(R.id.railTaskWrap);
        btnRailTasks = findViewById(R.id.btnRailTasks);
        railTaskBadge = findViewById(R.id.railTaskBadge);
        drawerTabBar = findViewById(R.id.drawerTabBar);
        tabAccounts = findViewById(R.id.tabAccounts);
        tabTasks = findViewById(R.id.tabTasks);
        accountListWrap = findViewById(R.id.accountListWrap);
        taskBoardPanel = findViewById(R.id.taskBoardPanel);
        taskBoardSummary = findViewById(R.id.taskBoardSummary);
        btnClearAllTasks = findViewById(R.id.btnClearAllTasks);
        taskBoardEmpty = findViewById(R.id.taskBoardEmpty);
        taskSearchInput = findViewById(R.id.taskSearchInput);
        if (taskSearchInput != null) {
            taskSearchInput.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                    renderTaskBoard(true);
                }
                @Override public void afterTextChanged(Editable s) { }
            });
        }
        taskList = findViewById(R.id.taskList);
        if (btnRailTasks != null) {
            btnRailTasks.setOnClickListener(v -> {
                showingSharedTab = false;
                showingTaskTab = true;
                refreshTaskBoardVisibility();
                renderTaskBoard(true);
                openSidePanel();
            });
        }
        if (tabAccounts != null) {
            tabAccounts.setOnClickListener(v -> {
                showingTaskTab = false;
                showingSharedTab = false;
                refreshTaskBoardVisibility();
            });
        }
        if (tabTasks != null) {
            tabTasks.setOnClickListener(v -> {
                showingSharedTab = false;
                showingTaskTab = true;
                refreshTaskBoardVisibility();
                renderTaskBoard(true);
            });
        }
        initSharedSpaceUi();
        autostartInitialProxy(savedInstanceState == null);
        if (btnClearAllTasks != null) {
            btnClearAllTasks.setOnClickListener(v -> {
                if (taskBoard.clearAll() > 0) {
                    renderTaskBoard(true);
                    toast(getString(R.string.toast_task_board_cleared));
                }
            });
        }
        drawerLayout.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
            @Override
            public void onDrawerClosed(@NonNull View drawerView) {
                if (drawerView == drawerContent && drawerLayout != null) {
                    drawerLayout.setDrawerLockMode(
                            DrawerLayout.LOCK_MODE_LOCKED_CLOSED, drawerContent);
                }
            }

            @Override
            public void onDrawerOpened(@NonNull View drawerView) {
                if (drawerView == drawerContent && taskBoardEnabled && showingTaskTab && taskListDirty) {
                    renderTaskBoard(true);
                }
                if (drawerView == drawerContent && sharedSpaceEnabled && showingSharedTab && sharedListDirty) {
                    renderSharedSpace(true);
                }
                if (drawerView == drawerContent && currentWebView != null && store != null) {
                    long curId = store.getCurrentId();
                    long now = SystemClock.uptimeMillis();
                    if (curId >= 0 && Boolean.TRUE.equals(webLoaded.get((int) curId))
                            && !MuseUrlHelper.isAuthOrLoginPage(currentWebView.getUrl())
                            && (now - lastDrawerQuotaProbeAtMs) >= 15_000L) {
                        lastDrawerQuotaProbeAtMs = now;
                        if (mergedPools != null && mergedPools.findPoolForAccount(curId) != null) {
                            currentWebView.evaluateJavascript(MergedPoolBridgeHelper.buildProbeQuotaScript(false), null);
                        } else {
                            currentWebView.evaluateJavascript(
                                    AccountProfileSyncHelper.buildStandaloneQuotaProbeScript(store.getSubscriptionActionId()), null);
                        }
                    }
                }
            }
        });
        applyThemeToNativeUi();

        // 加载失败遮罩：强制重置代理并重建当前账号 WebView（不丢 Profile 登录态）
        findViewById(R.id.btnRetry).setOnClickListener(v -> {
            long curId = store.getCurrentId();
            if (curId >= 0) {
                reconnectAccount(curId);
            }
        });
        if (btnErrorConfig != null) {
            btnErrorConfig.setOnClickListener(v -> {
                long curId = store.getCurrentId();
                if (curId >= 0) {
                    openConfig(curId);
                }
            });
        }
        if (btnErrorUseDirect != null) {
            btnErrorUseDirect.setOnClickListener(v -> {
                long curId = store.getCurrentId();
                Account cur = curId >= 0 ? store.findById(curId) : null;
                if (cur != null) {
                    cur.setProxySources(ProxySources.of("", cur.proxySubscription, ProxySources.NONE));
                    store.save();
                    toast(getString(R.string.toast_proxy_cleared_reconnecting, cur.name));
                    reconnectAccount(cur.id);
                }
            });
        }

        // 注册现代 AndroidX 返回键分发器（兼容 Android 13+ 预测性返回，优先网页内部后退再退全屏）
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                handleBackNavigation();
            }
        });

        // 监听网络 / VPN 切换，及时断开僵死代理 Socket 并触发前端恢复
        registerNetworkCallback();

        // 搜索框：输入即时按名称 + 标签过滤
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                renderAccounts();
            }
        });

        edgeSwipe.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    edgeStartX = event.getX();
                    edgeDownAt = SystemClock.uptimeMillis();
                    return true;
                case MotionEvent.ACTION_UP: {
                    float dx = event.getX() - edgeStartX;
                    boolean swipeIn = dx > dp(24);
                    boolean tap = Math.abs(dx) < dp(8)
                            && (SystemClock.uptimeMillis() - edgeDownAt) < 500;
                    if (swipeIn || tap) exitFullscreen();
                    return true;
                }
                default:
                    return true;
            }
        });

        Intent launchIntent = getIntent();
        boolean fromProcessSwitch = false;
        boolean handoffFailed = false;
        // 通过内部一次性令牌校验来自 ProcessSwitchActivity 的交接，拒绝外部 Intent 伪造
        if (savedInstanceState == null && launchIntent != null) {
            String handoffToken = launchIntent.getStringExtra(ProcessSwitchActivity.EXTRA_HANDOFF_TOKEN);
            if (handoffToken != null && !handoffToken.isEmpty()) {
                WebViewIsolationManager.PendingHandoff handoff =
                        isolationManager.consumePendingHandoff(handoffToken, System.currentTimeMillis());
                if (handoff != null) {
                    long switchTargetId = handoff.targetAccountId;
                    if (switchTargetId > 0L && !isolationManager.isHandoffSatisfiedFor(switchTargetId)) {
                        // 隔离交接失败（含 setDataDirectorySuffix 实际抛错或后缀不匹配）：
                        // 绝不把目标账号 B 认领为默认目录所有者，严格按物理默认目录历史归属恢复或退回待机页
                        long safeOwner = isolationManager.getDefaultDirAccountId();
                        if (safeOwner <= 0L) safeOwner = isolationManager.getSingleEnvOwnerAccountId();
                        if (safeOwner == switchTargetId && isolationManager.didSuffixApplyFailInThisProcess()) {
                            safeOwner = -1L;
                        }
                        isolationManager.recordProcessSwitchFailed(safeOwner);
                        multiProfileSupported = false;
                        profileStore = null;
                        handoffFailed = true;
                        if (safeOwner > 0L && store.findById(safeOwner) != null) {
                            store.setCurrentSync(safeOwner);
                        } else {
                            store.setCurrentSync(-1L);
                        }
                    } else {
                        fromProcessSwitch = switchTargetId > 0L;
                        if (switchTargetId > 0L && store.findById(switchTargetId) != null) {
                            store.setCurrent(switchTargetId);
                        }
                        if (!handoff.targetUrl.isEmpty() && MuseUrlHelper.isMusePage(handoff.targetUrl)) {
                            pendingPostSwitchUrl = handoff.targetUrl;
                        }
                        pendingPostSwitchFullscreen = handoff.enterFullscreen;
                    }
                }
                Intent cleaned = new Intent(launchIntent);
                cleaned.removeExtra(ProcessSwitchActivity.EXTRA_HANDOFF_TOKEN);
                setIntent(cleaned);
                launchIntent = cleaned;
            }
        }
        boolean shortcutIntent = ShortcutsHelper.isShortcutIntent(launchIntent);
        boolean viaShortcut = savedInstanceState == null && !handoffFailed && handleShortcutIntent(launchIntent);
        boolean viaNotify = !viaShortcut && !handoffFailed && savedInstanceState == null && handleNotificationIntent(launchIntent);
        if (viaNotify) {
            consumeNotificationIntent(launchIntent);
        }

        if (!viaShortcut && !viaNotify) {
            Long cur = store.getCurrentId();
            Account curAcct = (cur != null && cur >= 0) ? store.findById(cur) : null;
            String postUrl = pendingPostSwitchUrl;
            boolean postFullscreen = pendingPostSwitchFullscreen;
            pendingPostSwitchUrl = null;
            pendingPostSwitchFullscreen = false;
            if (store.all().isEmpty() || handoffFailed) {
                renderAccounts();
                updateStandbyVisibility();
            } else if (!store.isAutoLoadOnStartup() && !fromProcessSwitch && postUrl == null) {
                renderAccounts();
                updateStandbyVisibility();
            } else if (curAcct != null && !curAcct.hibernated) {
                SwitchResult r = switchToInternal(curAcct.id, false, postUrl, postFullscreen);
                if (r == SwitchResult.READY && postFullscreen) enterFullscreen();
                if (r == SwitchResult.FAILED) {
                    renderAccounts();
                    updateStandbyVisibility();
                }
            } else {
                Account firstActive = store.firstActiveAccount();
                if (firstActive != null) {
                    SwitchResult r = switchToInternal(firstActive.id, false, postUrl, postFullscreen);
                    if (r == SwitchResult.READY && postFullscreen) enterFullscreen();
                    if (r == SwitchResult.FAILED) {
                        renderAccounts();
                        updateStandbyVisibility();
                    }
                } else {
                    renderAccounts();
                    updateStandbyVisibility();
                }
            }
        }

        // 只在正常同版本启动才恢复全屏：升级首次启动/安全阀已清掉持久化全屏，
        // 避免「全屏藏掉所有栏 + 死代理空白 WebView」= 黑屏无路可退。调试 extra 优先。
        if (startupPlan.restoreFullscreen) enterFullscreen();
        refreshIsolationFootnoteUi();

        // 仅当 MULTI_PROFILE 与进程目录隔离均不可用（真正共享单环境）时弹出受限说明
        if (handoffFailed || (isolationManager.isUnisolatedShared() && !store.isWebViewCompatNoticeDismissed())) {
            mainHandler.post(this::showWebViewCompatDialog);
        }

        // 调试入口：am start --ez show_drawer true / --el start_account <id> / --ez fullscreen true
        if (savedInstanceState == null && launchIntent != null && !shortcutIntent) {
            if (!handleShareSendIntent(launchIntent)) {
                handleLaunchExtras(launchIntent);
            }
        }
        if (shortcutIntent) consumeShortcutIntent(launchIntent);
        // 首帧之后才算启动完成并清未完成标记；在此之前被杀/崩溃，下次 streak+1
        if (rootFrame != null) rootFrame.post(this::markStartupCompletedOnce);
        else mainHandler.post(this::markStartupCompletedOnce);
    }

    private void markStartupCompletedOnce() {
        if (startupCompleted || store == null) return;
        startupCompleted = true;
        store.markStartupCompleted();
        AppLog.log("Startup", "first frame reached, streak cleared"
                + (startupPlan != null && startupPlan.safeMode ? " (safe mode)" : ""));
        if (isFinishing() || isDestroyed() || startupPlan == null) return;
        if (startupPlan.safeMode) {
            toast(getString(R.string.toast_startup_safe_mode));
        } else if (startupPlan.healedLegacyState) {
            toast(getString(R.string.toast_startup_healed));
        }
    }

    /** 自动路径（启动/切号/回前台）应用代理：安全阀模式下不自动起代理。 */
    private void applyProxyForAccount(long accountId, String proxy) {
        if (proxyAutoStartSuppressed) return;
        ProxyHelper.applyForAccount(accountId, proxy);
    }

    /** 有效代理链接（账号优先、VPN 模式全局，见 ProxyHelper），统一去空/trim。绝不进日志。 */
    private static String effectiveProxyLinkTrimmed(String accountProxy) {
        String link = ProxyHelper.effectiveProxyLink(accountProxy == null ? "" : accountProxy);
        return link == null ? "" : link.trim();
    }

    /** 有效代理是否走内置核心：全局一律走核心，账号只有核心类（认证/vless 等）才走。 */
    private static boolean effectiveProxyNeedsCore(String accountProxy) {
        String link = effectiveProxyLinkTrimmed(accountProxy);
        if (link.isEmpty()) return false;
        return "global".equals(ProxyHelper.effectiveProxySource(
                accountProxy == null ? "" : accountProxy)) || ProxyLink.needsCore(link);
    }

    /**
     * 预测本次启动将打开的账号，复用 onCreate 末尾的现有选账号逻辑：
     * 快捷方式（工作组取 active 成员 / 账号，校验同 handleShortcutIntent）
     * 无效则落回当前账号，再无效取列表第一个，都没有返回 null。
     * debug 的 start_account extra 不在此预测——它在初始 switchTo 之后
     * 才切号，switchTo 的 applyForAccount 会自己 ensureAsync。
     */
    private Account resolveInitialAccount(boolean allowShortcut) {
        if (allowShortcut) {
            Intent intent = getIntent();
            if (ShortcutsHelper.isPoolShortcutIntent(intent)) {
                if (mergedPools != null) mergedPools.reload();
                MergedPoolStore.MergedAccountPool pool =
                        ShortcutsHelper.resolvePool(mergedPools, intent);
                if (pool != null && !pool.memberAccountIds.isEmpty()) {
                    long target = pool.memberAccountIds.contains(pool.activeAccountId)
                            ? pool.activeAccountId : pool.memberAccountIds.get(0);
                    Account a = store.findById(target);
                    if (a != null) return a;
                }
            } else if (ShortcutsHelper.isShortcutIntent(intent)) {
                Account a = ShortcutsHelper.resolve(store, intent);
                if (a != null) return a;
            }
        }
        Account cur = store.findById(store.getCurrentId());
        if (cur != null) return cur;
        return store.all().isEmpty() ? null : store.all().get(0);
    }

    /**
     * 冷启动按初始账号的有效代理起核心（账号优先：当前账号有代理就直接起
     * 账号的，不先起全局再切换；无账号时全局仍可起）。安全阀模式跳过；
     * VPN 模式已授权仍起 VPN 服务（全局 TUN，账号代理此时不生效）；
     * 账号无认证直连类不起核心。本应用模式只在后台 ensure，失败照常进
     * 主界面只提示，fail-closed 不退回全局；superseded（被并发 apply 的
     * 同/新请求取代，核心由那一路负责）只记日志，绝不当失败弹 toast。
     */
    private void autostartInitialProxy(boolean allowShortcut) {
        Account initial = resolveInitialAccount(allowShortcut);
        String accountProxy = initial == null ? "" : initial.currentProxy();
        String link = effectiveProxyLinkTrimmed(accountProxy);
        String source = ProxyHelper.effectiveProxySource(accountProxy == null ? "" : accountProxy);
        long id = initial == null ? -1L : initial.id;
        boolean scopeVpn = store.isGlobalProxyVpn();
        boolean globalEmpty = store.getGlobalProxy().trim().isEmpty();
        boolean authorized = scopeVpn && !globalEmpty && VpnService.prepare(this) == null;
        VpnLifecycle.Decision d = VpnLifecycle.decideAutostart(startupPlan.autoStartProxy,
                scopeVpn, globalEmpty, authorized, GlobalProxyVpnService.isRunningOrStarting(),
                link.isEmpty(), effectiveProxyNeedsCore(accountProxy));
        // 全分支记日志：旧代码 scope=true 未授权静默回落，日志无法区分
        AppLog.log("Startup", "proxy autostart decision scope=" + (scopeVpn ? "vpn" : "app")
                + " globalEmpty=" + globalEmpty + " authorized=" + authorized
                + " vpn=" + GlobalProxyVpnService.snapshot() + " source=" + source
                + " id=" + id + " action=" + d.action + " reason=" + d.reason);
        if (d.action == VpnLifecycle.Action.START_VPN) {
            GlobalProxyVpnService.start(this, "autostart", s -> {
                AppLog.log("Startup", "proxy autostart vpn result " + s
                        + (s.detail.isEmpty() ? "" : " " + s.detail));
                if (s.phase == VpnLifecycle.Phase.FAILED) {
                    runOnUiThread(() -> {
                        if (!isFinishing() && !isDestroyed()) toast(vpnFailureText(s));
                    });
                }
            });
            return;
        }
        if (d.warnUnauthorized && !vpnUnauthorizedWarned) {
            vpnUnauthorizedWarned = true;
            toast(getString(R.string.gs_proxy_vpn_unauthorized));
        }
        if (d.action != VpnLifecycle.Action.START_APP_CORE) return;
        downloadExecutor.execute(() -> {
            String err = ProxyCore.ensure(link);
            if (err == null) return;
            if (ProxyCore.isSuperseded(err)) {
                AppLog.log("Startup", "proxy autostart superseded source=" + source
                        + " id=" + id + " (concurrent apply owns the core)");
                return;
            }
            AppLog.log("Startup", "proxy autostart failed source=" + source
                    + " id=" + id + ": " + err);
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    toast(getString(R.string.toast_startup_proxy_failed));
                }
            });
        });
    }

    /** VPN 失败阶段 -> 分开文案（授权/核心/establish/hev 不再一锅烩）。 */
    private String vpnFailureText(VpnLifecycle.Snapshot s) {
        if (s.phase == VpnLifecycle.Phase.REVOKED) return getString(R.string.gs_proxy_vpn_revoked);
        switch (s.failure) {
            case PERMISSION_DENIED: return getString(R.string.gs_proxy_fail_permission);
            case CORE: return getString(R.string.gs_proxy_fail_core, s.detail);
            case ESTABLISH_NULL: return getString(R.string.gs_proxy_fail_establish);
            case HEV: return getString(R.string.gs_proxy_fail_hev, s.detail);
            case EMPTY_LINK: return getString(R.string.gs_proxy_fail_empty);
            case FOREGROUND: return getString(R.string.gs_proxy_fail_foreground, s.detail);
            case CANCELLED: return getString(R.string.gs_proxy_fail_cancelled);
            default: return getString(R.string.gs_proxy_fail_unknown,
                    s.detail.isEmpty() ? s.failure.name() : s.detail);
        }
    }

    /** 通知权限运行时请求（拒绝不阻塞）；已授予/旧系统直接继续。 */
    private void requestNotificationThen(Runnable next) {
        if (Build.VERSION.SDK_INT < 33
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        == PackageManager.PERMISSION_GRANTED
                || notificationPermissionLauncher == null) {
            next.run();
            return;
        }
        pendingAfterNotification = next;
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
    }

    /** VpnService.prepare：已授权直接继续，未授权带本次流程回调去授权。 */
    private void withVpnPermission(String why, Runnable granted, Runnable denied) {
        Intent prep = VpnService.prepare(this);
        AppLog.log("Proxy", "vpn prepare why=" + why + " alreadyAuthorized=" + (prep == null));
        if (prep == null) {
            granted.run();
            return;
        }
        pendingVpnGranted = granted;
        pendingVpnDenied = denied;
        vpnPermissionLauncher.launch(prep);
    }

    /** 全局链接本地校验：订阅引用查可用性，单链接解析；null=可用。 */
    private String globalLinkError(SubscriptionStore subscriptions, String link) {
        String refError = SubscriptionUi.refError(this, subscriptions, link);
        if (refError != null) return refError;
        if (!SubscriptionRef.isSubscriptionRef(link)) {
            try {
                ProxyLink.parse(link);
            } catch (IllegalArgumentException e) {
                return e.getMessage();
            }
        }
        return null;
    }

    /**
     * 用户显式保存/测试全局代理可能把核心切到全局链接；最终生效仍按账号
     * 优先：后台把核心恢复到当前账号的有效代理（无核心需求就停掉，不留
     * 测试链接的核心）。只许后台线程调用（ensure 阻塞）；绝不日志链接。
     */
    private void restoreEffectiveCoreAfterExplicitProxy(String explicitLink, String why) {
        Account cur = store.findById(store.getCurrentId());
        String accountProxy = cur == null ? "" : cur.currentProxy();
        String link = effectiveProxyLinkTrimmed(accountProxy);
        String source = ProxyHelper.effectiveProxySource(accountProxy == null ? "" : accountProxy);
        long id = cur == null ? -1L : cur.id;
        if (link.isEmpty() || !effectiveProxyNeedsCore(accountProxy)) {
            ProxyCore.stop();
            AppLog.log("Proxy", "core stopped after " + why + " source=" + source + " id=" + id);
            return;
        }
        if (link.equals(explicitLink == null ? "" : explicitLink.trim())) return;
        String err = ProxyCore.ensure(link);
        AppLog.log("Proxy", "core restored after " + why + " source=" + source + " id=" + id
                + (err == null ? " ok"
                        : ProxyCore.isSuperseded(err) ? " superseded" : " failed: " + err));
    }

    /**
     * 核心就绪后恢复启动期未成功加载的 WebView（UI 线程）。ProxyController
     * 是 app 级全局开关、核心同一时刻只跑一条链接，所以只恢复有效链接与
     * 当前账号相同者（同走全局的多个账号可一起恢复；异账号代理的待恢复
     * 标记保留，切过去核心就绪时再恢复，绝不串代理）。每实例最多自动
     * 重载一次（状态机保证）；只碰仍在注册表里的实例。
     */
    private void reloadStartupPendingWebViews() {
        if (store == null || explicitCoreSwitchInProgress
                || isFinishing() || isDestroyed()) return;
        Account current = store.findById(store.getCurrentId());
        if (current == null || !effectiveProxyNeedsCore(current.currentProxy())) return;
        String currentLink = effectiveProxyLinkTrimmed(current.currentProxy());
        if (!ProxyCore.isReady(currentLink)) return; // 进程活着不算就绪
        for (Map.Entry<Long, WebView> en : webViews.snapshot().entrySet()) {
            long id = en.getKey();
            WebView wv = en.getValue();
            Account a = store.findById(id);
            if (wv == null || a == null
                    || !currentLink.equals(effectiveProxyLinkTrimmed(a.currentProxy()))) continue;
            StartupReloadPolicy policy = startupReloadPolicies.get(wv);
            // 先一次性消费状态机，再 stopLoading，避免 stop 的回调干扰
            String target = policy == null ? null : policy.consumeReloadOnCoreReady();
            if (target == null) continue;
            webErrored.put((int) id, false);
            loadStartAt.put((int) id, SystemClock.uptimeMillis());
            if (id == current.id) hideErrorOverlay();
            AppLog.log("WebView", "core ready, startup reload id=" + id);
            wv.stopLoading();
            wv.loadUrl(target);
        }
    }

    private void clearNativeProxyCache() {
        cachedNativeProxy = null;
        cachedNativeProxyAccountId = Long.MIN_VALUE;
        cachedNativeProxyAtMs = 0L;
    }

    @Override
    protected void onNewIntent(Intent launchIntent) {
        super.onNewIntent(launchIntent);
        setIntent(launchIntent);
        if (store == null || drawerLayout == null) return;
        store.reload();
        boolean shortcutIntent = ShortcutsHelper.isShortcutIntent(launchIntent);
        if (shortcutIntent) {
            handleShortcutIntent(launchIntent);
            consumeShortcutIntent(launchIntent);
        } else if (MuseNotificationManager.isNotificationIntent(launchIntent, notifyIntentToken)) {
            handleNotificationIntent(launchIntent);
            consumeNotificationIntent(launchIntent);
        } else if (launchIntent != null && handleShareSendIntent(launchIntent)) {
            // handled via Quick Ask dialog
        } else if (launchIntent != null) {
            handleLaunchExtras(launchIntent);
        }
    }

    private void consumeNotificationIntent(Intent intent) {
        if (intent == null) return;
        Intent consumed = new Intent(intent);
        consumed.removeExtra(MuseNotificationManager.EXTRA_NOTIFY_ACCOUNT_ID);
        consumed.removeExtra(MuseNotificationManager.EXTRA_NOTIFY_CHAT_URL);
        consumed.removeExtra(MuseNotificationManager.EXTRA_NOTIFY_TOKEN);
        setIntent(consumed);
    }

    private boolean handleNotificationIntent(Intent intent) {
        if (!MuseNotificationManager.isNotificationIntent(intent, notifyIntentToken)) return false;
        long accId = intent.getLongExtra(MuseNotificationManager.EXTRA_NOTIFY_ACCOUNT_ID, -1L);
        String chatUrl = intent.getStringExtra(MuseNotificationManager.EXTRA_NOTIFY_CHAT_URL);
        if (accId <= 0L) return false;
        MuseNotificationManager.cancelForAccount(this, accId);
        notifyThrottle.resetAccount(accId);
        Account a = store.findById(accId);
        if (a == null) return false;
        if (a.hibernated) {
            hibernatedGroupExpanded = true;
            renderAccounts();
            if (drawerLayout != null && drawerContent != null) {
                drawerLayout.openDrawer(drawerContent);
            }
            toast(getString(R.string.toast_hibernate_tap_hint, a.name));
            return true;
        }
        String safeChatUrl = (chatUrl != null && !chatUrl.trim().isEmpty() && MuseUrlHelper.isMusePage(chatUrl))
                ? chatUrl.trim() : null;
        // switchToInternal 已在代理生效回调中统一负责 safeChatUrl 导航（含新建页、复用页与跨进程交接），避免重复或提前 loadUrl
        SwitchResult res = switchToInternal(a.id, false, safeChatUrl, false);
        return res == SwitchResult.READY || res == SwitchResult.RESTART_PENDING;
    }

    /** 消费一次性启动参数，避免退出全屏/切号后重建 Activity 又重放旧快捷方式。 */
    private void consumeShortcutIntent(Intent intent) {
        Intent consumed = new Intent(intent);
        consumed.removeExtra(ShortcutsHelper.EXTRA_ACCOUNT);
        consumed.removeExtra(ShortcutsHelper.EXTRA_POOL);
        consumed.removeExtra(ShortcutsHelper.EXTRA_TOKEN);
        consumed.setAction(Intent.ACTION_MAIN);
        setIntent(consumed);
    }

    private boolean handleShortcutIntent(Intent i) {
        if (!ShortcutsHelper.isShortcutIntent(i)) return false;
        if (ShortcutsHelper.isPoolShortcutIntent(i)) {
            if (mergedPools != null) mergedPools.reload();
            MergedPoolStore.MergedAccountPool pool = ShortcutsHelper.resolvePool(mergedPools, i);
            if (pool == null || pool.memberAccountIds.isEmpty()) {
                toast(getString(R.string.toast_shortcut_invalid));
                return false;
            }
            activateMergedPool(pool.id);
            if (startupPlan == null || !startupPlan.safeMode) enterFullscreen();
            return true;
        }
        Account a = ShortcutsHelper.resolve(store, i);
        if (a == null) {
            toast(getString(R.string.toast_shortcut_invalid));
            return false;
        }
        if (a.hibernated) {
            hibernatedGroupExpanded = true;
            renderAccounts();
            if (drawerLayout != null && drawerContent != null) {
                drawerLayout.openDrawer(drawerContent);
            }
            toast(getString(R.string.toast_hibernate_tap_hint, a.name));
            return false;
        }
        boolean enterFs = startupPlan == null || !startupPlan.safeMode;
        SwitchResult res = switchToInternal(a.id, true, null, enterFs);
        if (res == SwitchResult.RESTART_PENDING) return true;
        if (res != SwitchResult.READY) return false;
        if (enterFs) enterFullscreen();
        return true;
    }

    private void handleLaunchExtras(Intent launchIntent) {
        // M1: 调试/自动化参数仅 debug 构建响应；release 对 intent extra 不做任何动作，
        // 避免第三方应用通过显式 intent 操纵账号配置（如改写代理）。
        if (!LaunchCommands.enabled(BuildConfig.DEBUG)) return;
        LaunchCommands cmd = LaunchCommands.fromIntent(launchIntent);
        // 先切账号（switchTo 会关抽屉），再处理全屏/主题，最后开抽屉，保证终态符合预期
        if (cmd.startAccount >= 0 && store.findById(cmd.startAccount) != null) {
            switchTo(cmd.startAccount, true);
        }
        if (cmd.hasDarkTheme) {
            setDarkTheme(cmd.darkTheme, false);
        }
        if (cmd.hasFullscreen) {
            if (cmd.fullscreen) {
                enterFullscreen();
            } else {
                exitFullscreen();
            }
        }
        if (cmd.showDrawer) {
            showBottomSettingsMenu(bottomSettingsItem);
        }
        if (cmd.hasOpenConfig) {
            long cfgId = cmd.openConfigId >= 0 ? cmd.openConfigId : store.getCurrentId();
            if (cfgId >= 0) {
                openConfig(cfgId, cmd.proxyPreset, cmd.proxyAutoTest, cmd.proxySave);
            }
        }
        if (launchIntent != null && launchIntent.getBooleanExtra("preview_update_dialog", false)) {
            AppUpdateHelper.ReleaseInfo sample = new AppUpdateHelper.ReleaseInfo(
                    "v1.4", "1.4", "Muse Launcher v1.4",
                    "• 新增：应用内一键检查更新与代理下载安装\n• 新增：可配置自定义下载目录与悬浮实时进度卡\n• 新增：长按图片保存、顶部渐变加载条与视频真全屏\n• 优化：后台延迟回收与 R8 精简（安装包缩至 1.4 MB）",
                    AppUpdateHelper.RELEASES_WEB_URL, "muse-launcher-v1.4.apk", 1450000L,
                    AppUpdateHelper.RELEASES_WEB_URL);
            availableUpdate = sample;
            refreshUpdateCardUi();
            mainHandler.postDelayed(() -> showUpdateDialog(sample), 300L);
        }
        if (launchIntent != null && launchIntent.getBooleanExtra("preview_context_menu", false)) {
            mainHandler.postDelayed(() -> {
                if (currentWebView != null) {
                    showWebContextMenu(currentWebView, store.getCurrentId(),
                            "https://cdn.muse.ai/assets/generated_poster_2026.png",
                            "https://muse.ai/space/demo");
                }
            }, 300L);
        }
        if (cmd.searchQuery != null) {
            searchInput.setText(cmd.searchQuery);
        }
        if (cmd.dumpAuth) {
            dumpAuthState();
        }
        if (cmd.addAccount) {
            addAccount();
        }
        if (cmd.hasDelAccount && cmd.delAccountId >= 0 && store.findById(cmd.delAccountId) != null) {
            deleteAccount(cmd.delAccountId);
        }
        if (cmd.pluginFuelMode != null) {
            if ("demo".equalsIgnoreCase(cmd.pluginFuelMode)) {
                store.setPluginFuelDemoMode(true);
            } else if ("live".equalsIgnoreCase(cmd.pluginFuelMode)) {
                store.setPluginFuelDemoMode(false);
            }
            refreshActivePluginFuelUi();
        }
        if (cmd.uninstallPlugin != null && !cmd.uninstallPlugin.trim().isEmpty()) {
            String targetId = cmd.uninstallPlugin.trim();
            if (activePlugin != null && targetId.equals(activePlugin.id)) {
                closeActivePlugin();
            }
            boolean ok = pluginManager != null && pluginManager.uninstall(targetId, true);
            Log.i("MusePlugin", "debug uninstall id=" + targetId + " ok=" + ok);
            refreshDrawerPluginsEntry();
        }
        if (cmd.installPluginZip != null && !cmd.installPluginZip.trim().isEmpty()) {
            final File zipFile = new File(cmd.installPluginZip.trim());
            final String launchAfter = cmd.launchPlugin;
            downloadExecutor.execute(() -> {
                try {
                    PluginManager.InstalledPlugin installed = pluginManager.installFromZipFile(zipFile, null);
                    Log.i("MusePlugin", "debug install ok id=" + installed.manifest.id + " ver=" + installed.manifest.version);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        refreshDrawerPluginsEntry();
                        toast(getString(R.string.pm_toast_installed, installed.manifest.displayName(isChineseUi())));
                        if (launchAfter != null && !launchAfter.trim().isEmpty()) {
                            launchPlugin(launchAfter.trim());
                        } else if (cmd.openPlugins) {
                            showPluginManagerDialog();
                        }
                    });
                } catch (Exception e) {
                    Log.w("MusePlugin", "debug install failed: " + e.getMessage());
                    runOnUiThread(() -> {
                        if (!isFinishing() && !isDestroyed()) {
                            toast(getString(R.string.pm_toast_install_failed, e.getMessage()));
                        }
                    });
                }
            });
        } else {
            if (cmd.launchPlugin != null && !cmd.launchPlugin.trim().isEmpty()) {
                mainHandler.postDelayed(() -> launchPlugin(cmd.launchPlugin.trim()), 250L);
            } else if (cmd.openPlugins) {
                mainHandler.postDelayed(this::showPluginManagerDialog, 250L);
            }
        }
    }

    private void dumpAuthState() {
        for (Account a : store.all()) {
            String cookies = null;
            try {
                CookieManager cm = getCookieManagerForAccount(a.id);
                cookies = cm != null ? cm.getCookie("https://muse.ai/") : null;
            } catch (Exception ignored) {
            }
            Log.i("MuseAuth", "acct=" + a.id + " name=" + a.name
                    + " cookies=" + cookieNames(cookies));
            WebView wv = webViews.get(a.id);
            if (wv != null) {
                wv.evaluateJavascript(
                        "(function(){try{return 'LS:'+(Object.keys(localStorage).join(',')||'-')"
                                + "+'|CK:'+document.cookie}catch(e){return 'ERR:'+e}})()",
                        v -> Log.i("MuseAuth", "acct=" + a.id + " js=" + v));
            } else {
                Log.i("MuseAuth", "acct=" + a.id + " js=<no webview>");
            }
        }
    }

    private static String cookieNames(String header) {
        if (header == null) return "null";
        StringBuilder sb = new StringBuilder("[");
        for (String c : header.split(";")) {
            c = c.trim();
            int eq = c.indexOf('=');
            sb.append(eq > 0 ? c.substring(0, eq) : c).append(' ');
        }
        return sb.append(']').toString();
    }

    // ---------- 日夜模式切换（侧栏 + Muse 网页同步） ----------

    private Configuration nightModeConfiguration() {
        Configuration cfg = new Configuration(getResources().getConfiguration());
        cfg.uiMode = (cfg.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | (darkTheme ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        return cfg;
    }

    /** 基于当前日夜模式缓存显式配置上下文，避免每次 renderAccounts 重复分配 Context/Resources */
    private Context themedContext() {
        if (cachedThemedContext == null) {
            cachedThemedContext = createConfigurationContext(nightModeConfiguration());
        }
        return cachedThemedContext;
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        cachedThemedContext = null;
    }

    private void setDarkTheme(boolean dark, boolean showToast) {
        if (darkTheme == dark) return;
        darkTheme = dark;
        cachedThemedContext = null;
        store.setDarkTheme(dark);
        AppCompatDelegate.setDefaultNightMode(
                dark ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);
        applyThemeToNativeUi();
        syncThemeToAllWebViews();
        if (showToast) {
            toast(getString(dark ? R.string.toast_theme_dark : R.string.toast_theme_light));
        }
    }

    private void styleTogglePill(Context ctx, TextView btn, boolean on) {
        if (btn == null) return;
        btn.setText(on ? R.string.gs_state_on : R.string.gs_state_off);
        btn.setBackground(ContextCompat.getDrawable(ctx,
                on ? R.drawable.bg_blue_btn : R.drawable.bg_editbtn));
        btn.setTextColor(on ? 0xFFFFFFFF : ContextCompat.getColor(ctx, R.color.btn_gray_text));
    }

    private void showGlobalSettingsDialog() {
        if (isFinishing() || isDestroyed()) return;
        if (globalSettingsDialog != null && globalSettingsDialog.isShowing()) {
            try { globalSettingsDialog.dismiss(); } catch (Exception ignored) {}
        }
        Context tc = themedContext();
        View content = LayoutInflater.from(tc).inflate(R.layout.dialog_global_settings, null);
        final int PAGE_HOME = 0;
        final int PAGE_WORKBENCH = 1;
        final int PAGE_TASKS_NOTIFY = 2;
        final int PAGE_SHARED_SPACE = 3;
        final int PAGE_APPROVAL = 4;
        final int PAGE_ISOLATION = 5;
        final int[] activePage = new int[] { PAGE_HOME };
        final Runnable[] popToHome = new Runnable[1];

        Dialog dialog = new Dialog(this) {
            @Override
            public void onBackPressed() {
                if (activePage[0] != PAGE_HOME && popToHome[0] != null) {
                    popToHome[0].run();
                } else {
                    super.onBackPressed();
                }
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(content);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int width = Math.min((int) (getResources().getDisplayMetrics().widthPixels * 0.96f), dp(520));
            dialog.getWindow().setGravity(Gravity.BOTTOM);
            dialog.getWindow().setWindowAnimations(R.style.Animation_MuseLauncher_Sheet);
            dialog.getWindow().setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        ImageView gsBtnBack = content.findViewById(R.id.gsBtnBack);
        TextView gsDialogTitle = content.findViewById(R.id.gsDialogTitle);
        TextView gsBtnPageHelp = content.findViewById(R.id.gsBtnPageHelp);
        TextView gsBtnClose = content.findViewById(R.id.gsBtnClose);
        android.widget.ScrollView gsScrollView = content.findViewById(R.id.gsScrollView);

        View[] pages = new View[] {
                content.findViewById(R.id.gsPageHome),
                content.findViewById(R.id.gsPageWorkbench),
                content.findViewById(R.id.gsPageTasksNotify),
                content.findViewById(R.id.gsPageSharedSpace),
                content.findViewById(R.id.gsPageApproval),
                content.findViewById(R.id.gsPageIsolation)
        };
        int[] pageTitles = new int[] {
                R.string.gs_title,
                R.string.gs_workbench_title,
                R.string.gs_tasks_notify_title,
                R.string.gs_shared_space_short_title,
                R.string.gs_auto_approve_title,
                R.string.gs_isolation_title
        };

        TextView gsWorkbenchHomeVal = content.findViewById(R.id.gsWorkbenchHomeVal);
        TextView gsTasksNotifyHomeVal = content.findViewById(R.id.gsTasksNotifyHomeVal);
        TextView gsSharedSpaceHomeVal = content.findViewById(R.id.gsSharedSpaceHomeVal);
        TextView gsPluginsHomeVal = content.findViewById(R.id.gsPluginsHomeVal);
        TextView gsIsolationHomeVal = content.findViewById(R.id.gsIsolationHomeVal);

        Runnable refreshHomeSummaries = () -> {
            Context cardCtx = themedContext();
            int muted = ContextCompat.getColor(cardCtx, R.color.text_muted);
            int blue = ContextCompat.getColor(cardCtx, R.color.blue);

            if (gsWorkbenchHomeVal != null) {
                int count = (store.isQuickAskEnabled() ? 1 : 0)
                        + (store.isDualCompareEnabled() ? 1 : 0)
                        + (store.isFavoritesEnabled() ? 1 : 0)
                        + (store.isTemplatesEnabled() ? 1 : 0);
                if (count == 0) {
                    gsWorkbenchHomeVal.setText(R.string.gs_state_off);
                    gsWorkbenchHomeVal.setTextColor(muted);
                } else {
                    gsWorkbenchHomeVal.setText(getString(R.string.gs_workbench_count_fmt, count, 4));
                    gsWorkbenchHomeVal.setTextColor(blue);
                }
            }
            if (gsTasksNotifyHomeVal != null) {
                List<String> onParts = new ArrayList<>(2);
                if (taskBoardEnabled) onParts.add(getString(R.string.gs_badge_task));
                boolean notifyOn = systemNotificationsEnabled
                        && MuseNotificationManager.areSystemNotificationsEnabled(this);
                if (notifyOn) onParts.add(getString(R.string.gs_badge_notify));
                if (onParts.isEmpty()) {
                    gsTasksNotifyHomeVal.setText(R.string.gs_state_off);
                    gsTasksNotifyHomeVal.setTextColor(muted);
                } else {
                    gsTasksNotifyHomeVal.setText(TextUtils.join(" · ", onParts));
                    gsTasksNotifyHomeVal.setTextColor(blue);
                }
            }
            if (gsSharedSpaceHomeVal != null) {
                gsSharedSpaceHomeVal.setText(sharedSpaceEnabled ? R.string.gs_state_on : R.string.gs_state_off);
                gsSharedSpaceHomeVal.setTextColor(sharedSpaceEnabled ? blue : muted);
            }
            if (gsPluginsHomeVal != null && pluginManager != null) {
                List<PluginManager.InstalledPlugin> installed = pluginManager.listInstalled();
                if (installed.isEmpty()) {
                    gsPluginsHomeVal.setText(R.string.gs_plugins_val_empty);
                    gsPluginsHomeVal.setTextColor(muted);
                } else {
                    gsPluginsHomeVal.setText(getString(R.string.gs_plugins_val_count, installed.size()));
                    gsPluginsHomeVal.setTextColor(blue);
                }
            }
        };

        final java.util.function.IntConsumer navigateTo = page -> {
            activePage[0] = page;
            for (int i = 0; i < pages.length; i++) {
                if (pages[i] != null) pages[i].setVisibility(i == page ? View.VISIBLE : View.GONE);
            }
            if (gsBtnBack != null) gsBtnBack.setVisibility(page == PAGE_HOME ? View.GONE : View.VISIBLE);
            if (gsDialogTitle != null && page >= 0 && page < pageTitles.length) {
                gsDialogTitle.setText(pageTitles[page]);
            }
            if (gsBtnPageHelp != null) {
                if (page == PAGE_APPROVAL || page == PAGE_ISOLATION) {
                    gsBtnPageHelp.setVisibility(View.VISIBLE);
                    final int helpTitle = page == PAGE_APPROVAL
                            ? R.string.gs_auto_approve_title : R.string.gs_isolation_title;
                    final int helpMsg = page == PAGE_APPROVAL
                            ? R.string.gs_auto_approve_help_msg : R.string.gs_isolation_help_msg;
                    gsBtnPageHelp.setOnClickListener(v -> new AlertDialog.Builder(this,
                            darkTheme ? androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert
                                    : androidx.appcompat.R.style.Theme_AppCompat_Light_Dialog_Alert)
                            .setTitle(helpTitle)
                            .setMessage(helpMsg)
                            .setPositiveButton(R.string.gs_done, null)
                            .show());
                } else {
                    gsBtnPageHelp.setVisibility(View.GONE);
                    gsBtnPageHelp.setOnClickListener(null);
                }
            }
            if (page == PAGE_HOME) {
                refreshHomeSummaries.run();
            }
            if (gsScrollView != null) gsScrollView.scrollTo(0, 0);
        };
        popToHome[0] = () -> navigateTo.accept(PAGE_HOME);
        if (gsBtnBack != null) gsBtnBack.setOnClickListener(v -> navigateTo.accept(PAGE_HOME));

        // 导航行点击 -> 二级页
        View gsRowWorkbench = content.findViewById(R.id.gsRowWorkbench);
        View gsRowTasksNotify = content.findViewById(R.id.gsRowTasksNotify);
        View gsRowSharedSpace = content.findViewById(R.id.gsRowSharedSpace);
        View gsRowPlugins = content.findViewById(R.id.gsRowPlugins);
        View gsRowAutoApprove = content.findViewById(R.id.gsRowAutoApprove);
        View gsRowIsolation = content.findViewById(R.id.gsRowIsolation);
        if (gsRowWorkbench != null) gsRowWorkbench.setOnClickListener(v -> navigateTo.accept(PAGE_WORKBENCH));
        if (gsRowTasksNotify != null) gsRowTasksNotify.setOnClickListener(v -> navigateTo.accept(PAGE_TASKS_NOTIFY));
        if (gsRowSharedSpace != null) gsRowSharedSpace.setOnClickListener(v -> navigateTo.accept(PAGE_SHARED_SPACE));
        if (gsRowAutoApprove != null) gsRowAutoApprove.setOnClickListener(v -> navigateTo.accept(PAGE_APPROVAL));
        if (gsRowIsolation != null) gsRowIsolation.setOnClickListener(v -> navigateTo.accept(PAGE_ISOLATION));
        if (gsRowPlugins != null) {
            gsRowPlugins.setOnClickListener(v -> {
                dialog.dismiss();
                showPluginManagerDialog();
            });
        }

        // 外观主题
        View gsRowTheme = content.findViewById(R.id.gsRowTheme);
        TextView gsBtnTheme = content.findViewById(R.id.gsBtnTheme);
        if (gsBtnTheme != null) {
            gsBtnTheme.setText(darkTheme ? R.string.gs_theme_dark_short : R.string.gs_theme_light_short);
        }
        View.OnClickListener themeClick = v -> {
            setDarkTheme(!darkTheme, true);
            dialog.dismiss();
            showGlobalSettingsDialog();
        };
        if (gsRowTheme != null) gsRowTheme.setOnClickListener(themeClick);
        if (gsBtnTheme != null) gsBtnTheme.setOnClickListener(themeClick);

        // 界面语言（单行分段）
        TextView gsBtnLangSystem = content.findViewById(R.id.gsBtnLangSystem);
        TextView gsBtnLangZh = content.findViewById(R.id.gsBtnLangZh);
        TextView gsBtnLangEn = content.findViewById(R.id.gsBtnLangEn);
        Runnable refreshLangButtons = () -> {
            String active = store.getLanguage();
            Context cardCtx = themedContext();
            styleLangButton(cardCtx, gsBtnLangSystem, LocaleHelper.LANG_SYSTEM.equals(active));
            styleLangButton(cardCtx, gsBtnLangZh, LocaleHelper.LANG_ZH.equals(active));
            styleLangButton(cardCtx, gsBtnLangEn, LocaleHelper.LANG_EN.equals(active));
        };
        refreshLangButtons.run();
        View.OnClickListener langClick = v -> {
            String chosen = v == gsBtnLangZh ? LocaleHelper.LANG_ZH
                    : v == gsBtnLangEn ? LocaleHelper.LANG_EN
                    : LocaleHelper.LANG_SYSTEM;
            if (chosen.equals(store.getLanguage())) return;
            store.setLanguage(chosen);
            dialog.dismiss();
            boolean changed = LocaleHelper.applyLanguage(chosen);
            if (!changed) {
                toast(getString(R.string.toast_language_changed));
            }
        };
        if (gsBtnLangSystem != null) gsBtnLangSystem.setOnClickListener(langClick);
        if (gsBtnLangZh != null) gsBtnLangZh.setOnClickListener(langClick);
        if (gsBtnLangEn != null) gsBtnLangEn.setOnClickListener(langClick);

        // 启动自动加载账号
        View gsRowAutoLoad = content.findViewById(R.id.gsRowAutoLoad);
        TextView gsBtnAutoLoad = content.findViewById(R.id.gsBtnAutoLoad);
        Runnable refreshAutoLoadCard = () ->
                styleTogglePill(themedContext(), gsBtnAutoLoad, store.isAutoLoadOnStartup());
        refreshAutoLoadCard.run();
        View.OnClickListener autoLoadClick = v -> {
            store.setAutoLoadOnStartup(!store.isAutoLoadOnStartup());
            refreshAutoLoadCard.run();
        };
        if (gsRowAutoLoad != null) gsRowAutoLoad.setOnClickListener(autoLoadClick);
        if (gsBtnAutoLoad != null) gsBtnAutoLoad.setOnClickListener(autoLoadClick);

        // 二级页 1：快捷工具栏（速问 / 双号对比 / 收藏 / 模板，默认全关）
        TextView gsBtnFeatQuickAsk = content.findViewById(R.id.gsBtnFeatQuickAsk);
        TextView gsBtnFeatCompare = content.findViewById(R.id.gsBtnFeatCompare);
        TextView gsBtnFeatFavorites = content.findViewById(R.id.gsBtnFeatFavorites);
        TextView gsBtnFeatTemplates = content.findViewById(R.id.gsBtnFeatTemplates);
        Runnable refreshWorkbenchToggles = () -> {
            Context cardCtx = themedContext();
            styleTogglePill(cardCtx, gsBtnFeatQuickAsk, store.isQuickAskEnabled());
            styleTogglePill(cardCtx, gsBtnFeatCompare, store.isDualCompareEnabled());
            styleTogglePill(cardCtx, gsBtnFeatFavorites, store.isFavoritesEnabled());
            styleTogglePill(cardCtx, gsBtnFeatTemplates, store.isTemplatesEnabled());
            refreshWorkbenchBarVisibility();
            refreshHomeSummaries.run();
        };
        refreshWorkbenchToggles.run();
        if (gsBtnFeatQuickAsk != null) {
            gsBtnFeatQuickAsk.setOnClickListener(v -> {
                store.setQuickAskEnabled(!store.isQuickAskEnabled());
                refreshWorkbenchToggles.run();
            });
        }
        if (gsBtnFeatCompare != null) {
            gsBtnFeatCompare.setOnClickListener(v -> {
                store.setDualCompareEnabled(!store.isDualCompareEnabled());
                refreshWorkbenchToggles.run();
            });
        }
        if (gsBtnFeatFavorites != null) {
            gsBtnFeatFavorites.setOnClickListener(v -> {
                store.setFavoritesEnabled(!store.isFavoritesEnabled());
                refreshWorkbenchToggles.run();
            });
        }
        if (gsBtnFeatTemplates != null) {
            gsBtnFeatTemplates.setOnClickListener(v -> {
                store.setTemplatesEnabled(!store.isTemplatesEnabled());
                refreshWorkbenchToggles.run();
            });
        }

        // 二级页 5：账号隔离引擎状态与强隔离模式开关
        TextView gsIsolationBadge = content.findViewById(R.id.gsIsolationBadge);
        TextView gsIsolationSub = content.findViewById(R.id.gsIsolationSub);
        TextView gsIsolationWebView = content.findViewById(R.id.gsIsolationWebView);
        TextView gsIsolationActionHint = content.findViewById(R.id.gsIsolationActionHint);
        TextView gsBtnIsolationToggle = content.findViewById(R.id.gsBtnIsolationToggle);
        if (isolationManager != null) {
            Context cardCtx = themedContext();
            WebViewIsolationManager.Mode isoMode = isolationManager.getMode();
            boolean forced = isolationManager.isForceProcessIsolation();
            boolean hwMulti = isolationManager.isHardwareMultiProfileSupported();
            String wvLabel = isolationManager.getWebViewDisplayLabel();
            if (gsIsolationWebView != null) {
                gsIsolationWebView.setText(wvLabel != null && !wvLabel.isEmpty()
                        ? getString(R.string.gs_isolation_wv_fmt, wvLabel)
                        : getString(R.string.gs_isolation_wv_unknown));
            }
            if (isoMode == WebViewIsolationManager.Mode.MULTI_PROFILE) {
                if (gsIsolationBadge != null) gsIsolationBadge.setText(R.string.gs_isolation_badge_profile);
                if (gsIsolationHomeVal != null) gsIsolationHomeVal.setText(R.string.gs_isolation_badge_profile);
                if (gsIsolationSub != null) gsIsolationSub.setText(R.string.gs_isolation_sub_profile);
                if (gsIsolationActionHint != null) gsIsolationActionHint.setText(R.string.gs_isolation_strong_hint);
                if (gsBtnIsolationToggle != null) {
                    gsBtnIsolationToggle.setVisibility(View.VISIBLE);
                    styleTogglePill(cardCtx, gsBtnIsolationToggle, false);
                    gsBtnIsolationToggle.setOnClickListener(v -> confirmToggleStrongIsolation(dialog, true));
                }
            } else if (isoMode == WebViewIsolationManager.Mode.PROCESS_DIRECTORY) {
                if (gsIsolationBadge != null) gsIsolationBadge.setText(R.string.gs_isolation_badge_process);
                if (gsIsolationHomeVal != null) gsIsolationHomeVal.setText(R.string.gs_isolation_badge_process);
                if (gsIsolationSub != null) {
                    gsIsolationSub.setText(forced
                            ? R.string.gs_isolation_sub_process_forced
                            : R.string.gs_isolation_sub_process_auto);
                }
                if (hwMulti) {
                    if (gsIsolationActionHint != null) gsIsolationActionHint.setText(R.string.gs_isolation_strong_hint);
                    if (gsBtnIsolationToggle != null) {
                        gsBtnIsolationToggle.setVisibility(View.VISIBLE);
                        styleTogglePill(cardCtx, gsBtnIsolationToggle, true);
                        gsBtnIsolationToggle.setOnClickListener(v -> confirmToggleStrongIsolation(dialog, false));
                    }
                } else {
                    if (gsIsolationActionHint != null) gsIsolationActionHint.setText(R.string.gs_isolation_auto_hint);
                    if (gsBtnIsolationToggle != null) gsBtnIsolationToggle.setVisibility(View.GONE);
                }
            } else {
                if (gsIsolationBadge != null) gsIsolationBadge.setText(R.string.gs_isolation_badge_unisolated);
                if (gsIsolationHomeVal != null) gsIsolationHomeVal.setText(R.string.gs_isolation_badge_unisolated);
                if (gsIsolationSub != null) gsIsolationSub.setText(R.string.gs_isolation_sub_unisolated);
                if (gsIsolationActionHint != null) gsIsolationActionHint.setText(R.string.gs_isolation_unisolated_hint);
                if (gsBtnIsolationToggle != null) {
                    gsBtnIsolationToggle.setVisibility(View.VISIBLE);
                    gsBtnIsolationToggle.setText(R.string.gs_isolation_retry_btn);
                    gsBtnIsolationToggle.setBackground(ContextCompat.getDrawable(cardCtx, R.drawable.bg_blue_btn));
                    gsBtnIsolationToggle.setTextColor(0xFFFFFFFF);
                    gsBtnIsolationToggle.setOnClickListener(v -> {
                        if (isolationManager.clearFailureLocksForRetry()) {
                            dialog.dismiss();
                            long curId = store != null ? store.getCurrentId() : -1L;
                            performProcessAccountSwitch(-1L, null, false, 1, curId);
                        } else {
                            toast(getString(R.string.toast_config_save_failed));
                        }
                    });
                }
            }
        }

        // 二级页 4：自动审批助手（L0~L3）
        android.widget.RadioGroup gsGroup = content.findViewById(R.id.gsAutoApproveGroup);
        String batteryHint = getString(approvalBatteryHintRes(Build.MANUFACTURER, Build.BRAND));
        View batteryGuide = content.findViewById(R.id.gsApprovalBatteryGuide);
        content.<TextView>findViewById(R.id.gsApprovalBatteryHint).setText(batteryHint);
        content.findViewById(R.id.gsBtnApprovalBattery).setOnClickListener(v -> openApprovalBatterySettings());
        TextView gsBtnAutoApproveExt = content.findViewById(R.id.gsBtnAutoApproveExtended);
        if (gsBtnAutoApproveExt != null) {
            gsBtnAutoApproveExt.setOnClickListener(v -> {
                if (autoApproveExtended) {
                    setAutoApproveExtended(false);
                } else {
                    new AlertDialog.Builder(this)
                            .setTitle(R.string.gs_auto_approve_ext_confirm_title)
                            .setMessage(R.string.gs_auto_approve_ext_confirm_msg)
                            .setNegativeButton(R.string.btn_cancel, null)
                            .setPositiveButton(R.string.gs_auto_approve_confirm_ok, (d, w) ->
                                    setAutoApproveExtended(true))
                            .show();
                }
            });
        }
        refreshApprovalSelection(dialog);
        if (gsGroup != null) {
            gsGroup.setOnCheckedChangeListener((group, checkedId) -> {
                RadioButton selected = group.findViewById(checkedId);
                if (selected == null || !selected.isChecked()) return;
                int chosen = checkedId == R.id.gsRbL3 ? AutoApproveHelper.LEVEL_FULL_BACKGROUND
                        : checkedId == R.id.gsRbL2 ? AutoApproveHelper.LEVEL_MULTI_ACCOUNT
                        : checkedId == R.id.gsRbL1 ? AutoApproveHelper.LEVEL_FOREGROUND
                        : AutoApproveHelper.LEVEL_OFF;
                if (chosen == autoApproveLevel) return;
                boolean background = chosen == AutoApproveHelper.LEVEL_FULL_BACKGROUND;
                if (autoApproveLevel == AutoApproveHelper.LEVEL_OFF || background) {
                    String message = background ? getString(R.string.approval_l3_confirm)
                            : getString(R.string.gs_auto_approve_confirm_msg, chosen, autoApproveLevelShortName(chosen));
                    if (background) message += "\n\n" + getString(R.string.approval_service_confirm, batteryHint);
                    new AlertDialog.Builder(this)
                            .setTitle(R.string.gs_auto_approve_confirm_title)
                            .setMessage(message)
                            .setNegativeButton(R.string.btn_cancel, null)
                            .setOnDismissListener(d -> refreshApprovalSelection(dialog))
                            .setPositiveButton(R.string.gs_auto_approve_confirm_ok, (d, w) -> {
                                setAutoApproveLevel(chosen);
                                if (!background) return;
                                batteryGuide.post(() -> {
                                    if (batteryGuide.isShown()) {
                                        batteryGuide.requestRectangleOnScreen(new Rect(0, 0,
                                                batteryGuide.getWidth(), batteryGuide.getHeight()));
                                    }
                                });
                                if (!MuseNotificationManager.hasPostPermission(this)) {
                                    ActivityCompat.requestPermissions(this,
                                            new String[]{Manifest.permission.POST_NOTIFICATIONS},
                                            REQ_APPROVAL_NOTIFICATION);
                                } else if (!MuseNotificationManager.areSystemNotificationsEnabled(this)) {
                                    toast(getString(R.string.approval_notification_hidden));
                                }
                            })
                            .show();
                } else {
                    setAutoApproveLevel(chosen);
                }
            });
        }

        // 二级页 2：任务与通知（主任务面板 + 任务历史 + 系统通知）
        TextView gsTaskBoardSub = content.findViewById(R.id.gsTaskBoardSub);
        TextView gsBtnTaskBoard = content.findViewById(R.id.gsBtnTaskBoard);
        Runnable refreshTaskBoardCard = () -> {
            if (gsTaskBoardSub != null) {
                gsTaskBoardSub.setText(taskBoardEnabled
                        ? R.string.gs_task_board_sub_on : R.string.gs_task_board_sub_off);
            }
            styleTogglePill(themedContext(), gsBtnTaskBoard, taskBoardEnabled);
            refreshHomeSummaries.run();
        };
        refreshTaskBoardCard.run();
        if (gsBtnTaskBoard != null) {
            gsBtnTaskBoard.setOnClickListener(v -> {
                setTaskBoardEnabled(!taskBoardEnabled);
                refreshTaskBoardCard.run();
            });
        }

        TextView gsTaskHistorySub = content.findViewById(R.id.gsTaskHistorySub);
        TextView gsBtnTaskHistory = content.findViewById(R.id.gsBtnTaskHistory);
        Runnable refreshTaskHistoryCard = () -> {
            if (gsTaskHistorySub != null) {
                gsTaskHistorySub.setText(taskHistoryEnabled
                        ? R.string.gs_task_history_sub_on : R.string.gs_task_history_sub_off);
            }
            styleTogglePill(themedContext(), gsBtnTaskHistory, taskHistoryEnabled);
        };
        refreshTaskHistoryCard.run();
        if (gsBtnTaskHistory != null) {
            gsBtnTaskHistory.setOnClickListener(v -> {
                setTaskHistoryEnabled(!taskHistoryEnabled);
                refreshTaskHistoryCard.run();
            });
        }

        TextView gsNotifySub = content.findViewById(R.id.gsNotifySub);
        TextView gsBtnNotifyTest = content.findViewById(R.id.gsBtnNotifyTest);
        TextView gsBtnNotifications = content.findViewById(R.id.gsBtnNotifications);
        Runnable refreshNotifyCard = () -> {
            boolean sysAllowed = MuseNotificationManager.areSystemNotificationsEnabled(this);
            boolean effectiveOn = systemNotificationsEnabled && sysAllowed;
            if (gsNotifySub != null) {
                if (effectiveOn) {
                    gsNotifySub.setText(R.string.gs_notify_sub_on);
                } else if (systemNotificationsEnabled && !sysAllowed) {
                    gsNotifySub.setText(R.string.gs_notify_sub_denied);
                } else {
                    gsNotifySub.setText(R.string.gs_notify_sub_off);
                }
            }
            styleTogglePill(themedContext(), gsBtnNotifications, effectiveOn);
            if (gsBtnNotifyTest != null) {
                gsBtnNotifyTest.setVisibility(effectiveOn ? View.VISIBLE : View.GONE);
            }
            refreshHomeSummaries.run();
        };
        refreshNotifyCard.run();
        if (gsBtnNotifications != null) {
            gsBtnNotifications.setOnClickListener(v -> {
                boolean sysAllowed = MuseNotificationManager.areSystemNotificationsEnabled(this);
                if (systemNotificationsEnabled && sysAllowed) {
                    setSystemNotificationsEnabled(false);
                    refreshNotifyCard.run();
                    return;
                }
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU
                        && !MuseNotificationManager.hasPostPermission(this)) {
                    pendingRefreshNotifyCard = refreshNotifyCard;
                    ActivityCompat.requestPermissions(
                            this,
                            new String[] { Manifest.permission.POST_NOTIFICATIONS },
                            REQ_POST_NOTIFICATIONS);
                    return;
                }
                if (!MuseNotificationManager.areSystemNotificationsEnabled(this)) {
                    showNotificationPermissionSettingsDialog();
                    return;
                }
                setSystemNotificationsEnabled(true);
                refreshNotifyCard.run();
            });
        }
        if (gsBtnNotifyTest != null) {
            gsBtnNotifyTest.setOnClickListener(v -> sendTestSystemNotification());
        }

        // 互联建连并发数（1~4）
        TextView gsBtnNetConcHelp = content.findViewById(R.id.gsBtnNetConcHelp);
        TextView[] gsConcBtns = new TextView[] {
                content.findViewById(R.id.gsBtnNetConc1),
                content.findViewById(R.id.gsBtnNetConc2),
                content.findViewById(R.id.gsBtnNetConc3),
                content.findViewById(R.id.gsBtnNetConc4)
        };
        Runnable refreshNetConcCard = () -> {
            Context cardCtx = themedContext();
            int curVal = AccountsStore.clampNetworkConcurrency(networkConcurrency);
            for (int i = 0; i < gsConcBtns.length; i++) {
                styleLangButton(cardCtx, gsConcBtns[i], (i + 1) == curVal);
            }
        };
        refreshNetConcCard.run();
        for (int i = 0; i < gsConcBtns.length; i++) {
            final int picked = i + 1;
            if (gsConcBtns[i] != null) {
                gsConcBtns[i].setOnClickListener(v -> {
                    networkConcurrency = picked;
                    store.setNetworkConcurrency(picked);
                    refreshNetConcCard.run();
                });
            }
        }
        if (gsBtnNetConcHelp != null) {
            gsBtnNetConcHelp.setOnClickListener(v -> new AlertDialog.Builder(this,
                    darkTheme ? androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert
                            : androidx.appcompat.R.style.Theme_AppCompat_Light_Dialog_Alert)
                    .setTitle(R.string.gs_net_conc_title)
                    .setMessage(R.string.gs_net_conc_help_msg)
                    .setPositiveButton(R.string.gs_done, null)
                    .show());
        }

        // 二级页 3：本地共享区（含自动归档）
        TextView gsBtnSharedSpace = content.findViewById(R.id.gsBtnSharedSpace);
        TextView gsBtnSharedAutoArchive = content.findViewById(R.id.gsBtnSharedAutoArchive);
        Runnable refreshSharedCard = () -> {
            Context cardCtx = themedContext();
            styleTogglePill(cardCtx, gsBtnSharedSpace, sharedSpaceEnabled);
            styleTogglePill(cardCtx, gsBtnSharedAutoArchive, sharedAutoArchiveEnabled);
            refreshHomeSummaries.run();
        };
        refreshSharedCard.run();
        if (gsBtnSharedSpace != null) {
            gsBtnSharedSpace.setOnClickListener(v -> {
                setSharedSpaceEnabled(!sharedSpaceEnabled);
                refreshSharedCard.run();
            });
        }
        if (gsBtnSharedAutoArchive != null) {
            gsBtnSharedAutoArchive.setOnClickListener(v -> {
                setSharedAutoArchiveEnabled(!sharedAutoArchiveEnabled);
                refreshSharedCard.run();
            });
        }

        // 扩展插件入口：主页 gsRowPlugins 整行点击 + gsPluginsHomeVal 已在上方接线，不重复
        // 下载目录
        View gsRowDownload = content.findViewById(R.id.gsRowDownload);
        TextView gsDownloadPath = content.findViewById(R.id.gsDownloadPath);
        TextView gsBtnResetDir = content.findViewById(R.id.gsBtnResetDir);
        TextView gsBtnPickDir = content.findViewById(R.id.gsBtnPickDir);
        String treeUri = store.getDownloadTreeUri();
        boolean hasCustomDir = treeUri != null && !treeUri.isEmpty();
        if (gsDownloadPath != null) {
            gsDownloadPath.setText(hasCustomDir
                    ? MediaDownloadHelper.formatTreeUriDisplay(treeUri)
                    : getString(R.string.drawer_download_dir_default));
        }
        if (gsBtnResetDir != null) {
            gsBtnResetDir.setVisibility(hasCustomDir ? View.VISIBLE : View.GONE);
            gsBtnResetDir.setOnClickListener(v -> {
                resetDownloadDir();
                if (gsDownloadPath != null) gsDownloadPath.setText(R.string.drawer_download_dir_default);
                gsBtnResetDir.setVisibility(View.GONE);
            });
        }
        View.OnClickListener pickDirClick = v -> {
            dialog.dismiss();
            openDownloadDirPicker();
        };
        if (gsRowDownload != null) gsRowDownload.setOnClickListener(pickDirClick);
        if (gsBtnPickDir != null) gsBtnPickDir.setOnClickListener(pickDirClick);

        // 账号备份（导出 / 导入）
        TextView gsBtnBackupExport = content.findViewById(R.id.gsBtnBackupExport);
        TextView gsBtnBackupImport = content.findViewById(R.id.gsBtnBackupImport);
        if (gsBtnBackupExport != null) {
            gsBtnBackupExport.setOnClickListener(v -> {
                dialog.dismiss();
                exportBackup();
            });
        }
        if (gsBtnBackupImport != null) {
            gsBtnBackupImport.setOnClickListener(v -> {
                dialog.dismiss();
                importBackup();
            });
        }

        // 版本更新
        View gsRowUpdate = content.findViewById(R.id.gsRowUpdate);
        TextView gsUpdateSub = content.findViewById(R.id.gsUpdateSub);
        TextView gsBtnCheckUpdate = content.findViewById(R.id.gsBtnCheckUpdate);
        if (gsUpdateSub != null) {
            gsUpdateSub.setText(availableUpdate != null
                    ? getString(R.string.drawer_update_available, availableUpdate.versionName)
                    : getString(R.string.drawer_update_current, BuildConfig.VERSION_NAME));
        }
        View.OnClickListener updateClick = v -> {
            dialog.dismiss();
            if (availableUpdate != null) showUpdateDialog(availableUpdate);
            else checkForUpdates(true);
        };
        if (gsRowUpdate != null) gsRowUpdate.setOnClickListener(updateClick);
        if (gsBtnCheckUpdate != null) {
            if (availableUpdate != null) {
                gsBtnCheckUpdate.setText(R.string.drawer_update_go);
                gsBtnCheckUpdate.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn_ok));
                gsBtnCheckUpdate.setTextColor(getColor(R.color.primary_text));
            }
            gsBtnCheckUpdate.setOnClickListener(updateClick);
        }

        setupGlobalProxyCard(content);
        TextView gsBtnLicenses = content.findViewById(R.id.gsBtnLicenses);
        if (gsBtnLicenses != null) {
            gsBtnLicenses.setOnClickListener(v ->
                    SubscriptionUi.showOpenSourceLicenses(this, tc));
        }
        // 日志目录（公共 Download 下，Android 16 文件管理器可直接打开）
        View gsRowUpdateForLog = content.findViewById(R.id.gsRowUpdate);
        if (gsRowUpdateForLog != null && gsRowUpdateForLog.getParent() instanceof LinearLayout) {
            TextView logPath = new TextView(this);
            // 显示真实落盘状态（公共文件写成/仅内部+原因），不再只报目录
            logPath.setText(getString(R.string.gs_log_path, AppLog.statusText()));
            logPath.setTextColor(ContextCompat.getColor(tc, R.color.text_muted));
            logPath.setTextSize(11f);
            logPath.setPadding(dp(12), dp(10), dp(12), dp(2));
            ((LinearLayout) gsRowUpdateForLog.getParent()).addView(logPath);
        }
        if (gsBtnClose != null) gsBtnClose.setOnClickListener(v -> dialog.dismiss());
        refreshHomeSummaries.run();
        navigateTo.accept(PAGE_HOME);

        dialog.setOnDismissListener(d -> {
            if (globalSettingsDialog != dialog) return;
            globalSettingsDialog = null;
            if (approvalAuthorization != null) approvalAuthorization.cancel();
        });
        globalSettingsDialog = dialog;
        dialog.show();
    }

    /** 全局设置里的全局代理卡片：保存并启动 / 范围切换 / 测试（diag 日志）。 */
    private void setupGlobalProxyCard(View content) {
        EditText input = content.findViewById(R.id.gsProxyInput);
        TextView scope = content.findViewById(R.id.gsProxyScope);
        TextView save = content.findViewById(R.id.gsProxySave);
        TextView test = content.findViewById(R.id.gsProxyTest);
        TextView status = content.findViewById(R.id.gsProxyStatus);
        TextView subscriptionsBtn = content.findViewById(R.id.gsProxySubscriptions);
        TextView pickNodeBtn = content.findViewById(R.id.gsProxyPickNode);
        if (input == null || scope == null || save == null || test == null) return;
        // 输入框只装手动链接，订阅引用由 ProxyField 单独持有，三个按钮切
        // 当前来源（手动/订阅/不使用），切换不丢另一份。
        SubscriptionStore subscriptions = new SubscriptionStore(this);
        SubscriptionUi.ProxyField proxyField =
                new SubscriptionUi.ProxyField(themedContext(), input, subscriptions);
        proxyField.bindSourceControls(content.findViewById(R.id.gsProxySourceStatus),
                content.findViewById(R.id.gsProxySourceManual),
                content.findViewById(R.id.gsProxySourceSubscription),
                content.findViewById(R.id.gsProxySourceNone));
        proxyField.setSources(store.getGlobalProxySources());
        // 1.8.2：vpn[0] 只镜像落盘 scope（真起来才变 true）；旧代码点击
        // 只翻内存布尔换文案，不落盘/不授权/不起服务——「范围不生效」根因。
        final boolean[] vpn = {store.isGlobalProxyVpn()};
        final boolean[] busy = {false};
        final boolean[] vpnCancellable = {false};
        java.util.function.Consumer<String> show = text -> {
            if (status != null) {
                status.setText(text);
                status.setVisibility(View.VISIBLE);
            }
        };
        java.util.function.Supplier<String> shownGlobal = () -> {
            String l = store.getGlobalProxy();
            return SubscriptionRef.isSubscriptionRef(l)
                    ? subscriptions.describeRef(l) : ProxyLink.redacted(l);
        };
        Runnable refreshScope = () -> scope.setText(vpnCancellable[0]
                ? R.string.gs_proxy_scope_starting
                : vpn[0] ? R.string.gs_proxy_scope_vpn : R.string.gs_proxy_scope_app);
        // 卡片只显示真实状态：服务快照 + 落盘 scope + 核心真就绪
        Runnable refreshStatus = () -> {
            VpnLifecycle.Snapshot s = GlobalProxyVpnService.snapshot();
            String link = store.getGlobalProxy();
            switch (s.phase) {
                case STARTING:
                    show.accept(getString(R.string.gs_proxy_vpn_starting));
                    return;
                case UP:
                    show.accept(getString(R.string.gs_proxy_running_vpn, shownGlobal.get())
                            + (Boolean.FALSE.equals(s.udpDnsOk)
                                    ? " · " + getString(R.string.gs_proxy_udp_dns_bad)
                                    : Boolean.TRUE.equals(s.udpDnsOk)
                                            ? " · " + getString(R.string.gs_proxy_udp_dns_ok) : ""));
                    return;
                case FAILED:
                    show.accept(vpnFailureText(s));
                    return;
                case REVOKED:
                    show.accept(getString(R.string.gs_proxy_vpn_revoked));
                    return;
                default:
                    break;
            }
            if (vpn[0]) show.accept(getString(R.string.gs_proxy_vpn_not_running));
            else if (link.trim().isEmpty()) show.accept(getString(R.string.gs_proxy_app_unconfigured));
            else if (ProxyCore.isReady(link)) {
                show.accept(getString(R.string.gs_proxy_running_app, shownGlobal.get()));
            } else show.accept(getString(R.string.gs_proxy_app_saved, shownGlobal.get()));
        };
        java.util.function.Consumer<Boolean> setBusy = b -> {
            busy[0] = b;
            save.setEnabled(!b);
            test.setEnabled(!b);
            scope.setEnabled(!b || vpnCancellable[0]);
            refreshScope.run();
        };
        GlobalProxyVpnService.removeListener(vpnCardListener);
        vpnCardListener = s -> runOnUiThread(refreshStatus);
        GlobalProxyVpnService.addListener(vpnCardListener);
        refreshScope.run();
        refreshStatus.run();

        // 统一起 VPN 链（范围点击/保存并启动共用）：通知权限 -> VPN 授权
        // -> 服务后台 ensure 核心/TUN/hev -> 真 UP 才落盘 scope=true；
        // 任一步失败回滚到尝试前 scope 并显示具体阶段原因。
        java.util.function.BiConsumer<String, Boolean> startVpnFlow = (why, previous) -> {
            vpnCancellable[0] = true;
            setBusy.accept(true);
            show.accept(getString(R.string.gs_proxy_vpn_starting));
            Runnable rollback = () -> {
                vpn[0] = VpnLifecycle.scopeAfterFailedStart(previous);
                store.setGlobalProxyVpn(vpn[0]);
                vpnCancellable[0] = false;
                setBusy.accept(false);
                reapplyCurrentProxy();
            };
            requestNotificationThen(() -> withVpnPermission(why,
                    () -> GlobalProxyVpnService.start(this, why, s -> runOnUiThread(() -> {
                        if (s.phase == VpnLifecycle.Phase.UP) {
                            store.setGlobalProxyVpn(true);
                            vpn[0] = true;
                            vpnCancellable[0] = false;
                            setBusy.accept(false);
                            AppLog.log("Proxy", "vpn scope persisted=true why=" + why + " " + s);
                            reapplyCurrentProxy();
                            Account cur = store.findById(store.getCurrentId());
                            if (currentWebView != null && "global".equals(ProxyHelper
                                    .effectiveProxySource(cur == null ? "" : cur.currentProxy()))) {
                                currentWebView.reload();
                            }
                            refreshStatus.run();
                        } else {
                            AppLog.log("Proxy", "vpn start not up why=" + why + " " + s
                                    + " rollbackScope=" + previous);
                            rollback.run();
                            // CANCELLED/REVOKED 快照刷新会盖掉原因时直接显示本次结果
                            show.accept(vpnFailureText(s));
                        }
                    })),
                    () -> {
                        AppLog.log("Proxy", "vpn permission denied why=" + why
                                + " rollbackScope=" + previous);
                        rollback.run();
                        show.accept(getString(R.string.gs_proxy_fail_permission));
                    }));
        };

        scope.setOnClickListener(v -> {
            if (vpnCancellable[0]) {
                AppLog.log("Proxy", "scope tap cancel vpn start");
                store.setGlobalProxyVpn(false);
                vpn[0] = false;
                GlobalProxyVpnService.stop(this, "scope-cancel");
                return;
            }
            if (busy[0]) return;
            if (!vpn[0]) {
                ProxySources sources = proxyField.sources();
                String link = sources.current();
                AppLog.log("Proxy", "scope tap from=app to=vpn linkEmpty=" + link.isEmpty());
                if (link.isEmpty()) {
                    show.accept(getString(R.string.gs_proxy_need_link_first));
                    return;
                }
                String err = globalLinkError(subscriptions, link);
                if (err != null) {
                    show.accept(getString(R.string.gs_proxy_failed, err));
                    return;
                }
                store.setGlobalProxySources(sources); // 来源落盘，scope 等真 UP
                startVpnFlow.accept("scope-tap", false);
            } else {
                AppLog.log("Proxy", "scope tap from=vpn to=app");
                GlobalProxyVpnService.stop(this, "scope-tap");
                store.setGlobalProxyVpn(false);
                vpn[0] = false;
                refreshScope.run();
                reapplyCurrentProxy(); // 恢复账号优先
                refreshStatus.run();
            }
        });
        if (subscriptionsBtn != null) {
            subscriptionsBtn.setOnClickListener(v -> SubscriptionUi.showManage(
                    this, themedContext(), subscriptions, store, proxyField::refreshDisplay));
        }
        if (pickNodeBtn != null) {
            pickNodeBtn.setOnClickListener(v -> SubscriptionUi.showPickNode(
                    this, themedContext(), subscriptions, store, proxyField.subscriptionRef(),
                    ref -> {
                        proxyField.pickSubscription(ref);
                        show.accept(getString(R.string.sub_selected_fmt,
                                subscriptions.describeRef(ref)));
                    }, proxyField::refreshDisplay));
        }
        save.setOnClickListener(v -> {
            if (busy[0]) return;
            ProxySources sources = proxyField.sources();
            String link = sources.current();
            AppLog.log("Proxy", "global save scope=" + (vpn[0] ? "vpn" : "app")
                    + " linkEmpty=" + link.isEmpty());
            if (link.isEmpty()) {
                store.setGlobalProxySources(sources);
                GlobalProxyVpnService.stop(this, "save-empty");
                ProxyCore.stop();
                reapplyCurrentProxy();
                show.accept(getString(sources.manual.isEmpty() && sources.subscription.isEmpty()
                        ? R.string.gs_proxy_cleared : R.string.gs_proxy_disabled_kept));
                return;
            }
            String err = globalLinkError(subscriptions, link);
            if (err != null) {
                show.accept(getString(R.string.gs_proxy_failed, err));
                return;
            }
            store.setGlobalProxySources(sources);
            if (vpn[0]) {
                startVpnFlow.accept("save", true); // 改链接/节点按当前 scope 同一链重建
                return;
            }
            setBusy.accept(true);
            show.accept(getString(R.string.gs_proxy_testing));
            downloadExecutor.execute(() -> {
                explicitCoreSwitchInProgress = true;
                String coreErr;
                try {
                    coreErr = ProxyCore.ensure(link);
                    restoreEffectiveCoreAfterExplicitProxy(link, "global-save");
                } finally {
                    explicitCoreSwitchInProgress = false;
                }
                mainHandler.post(this::reloadStartupPendingWebViews);
                runOnUiThread(() -> {
                    setBusy.accept(false);
                    if (coreErr != null) {
                        show.accept(getString(R.string.gs_proxy_failed, coreErr));
                        return;
                    }
                    reapplyCurrentProxy();
                    refreshStatus.run();
                    Account cur = store.findById(store.getCurrentId());
                    if (currentWebView != null && "global".equals(
                            ProxyHelper.effectiveProxySource(cur == null ? "" : cur.currentProxy()))) {
                        currentWebView.reload();
                    }
                });
            });
        });
        test.setOnClickListener(v -> {
            if (busy[0]) return;
            String link = proxyField.value();
            if (link.isEmpty()) {
                show.accept(getString(R.string.gs_proxy_empty));
                return;
            }
            String refError = SubscriptionUi.refError(this, subscriptions, link);
            if (refError != null) {
                show.accept(refError);
                return;
            }
            setBusy.accept(true);
            show.accept(getString(R.string.gs_proxy_testing));
            downloadExecutor.execute(() -> {
                explicitCoreSwitchInProgress = true;
                String result;
                try {
                    result = ProxyCore.test(link);
                    restoreEffectiveCoreAfterExplicitProxy(link, "global-test");
                } finally {
                    explicitCoreSwitchInProgress = false;
                }
                mainHandler.post(this::reloadStartupPendingWebViews);
                runOnUiThread(() -> {
                    setBusy.accept(false);
                    show.accept(result);
                });
            });
        });
    }

    private void reapplyCurrentProxy() {
        // 用户手动保存/清空代理 = 明确要代理，解除安全阀的自动启动抑制
        proxyAutoStartSuppressed = false;
        clearNativeProxyCache();
        Account cur = store.findById(store.getCurrentId());
        if (cur != null) ProxyHelper.applyForAccount(cur.id, cur.currentProxy());
        else ProxyHelper.apply("");
    }

    private boolean shouldKeepInactiveWebViewAlive(long accountId) {
        // 未读角标探针要在后台账号页面里持续运行（MutationObserver 监听新消息），
        // 故已加载的非当前账号一律保活不 pause；WebView 总量有 LRU 上限兜底。
        return true;
    }

    private int poolWarmupGen = 0;

    private boolean hasLiveWebActivity() {
        return !collectProtectedWebViewAccountIds().isEmpty() || hasSystemNotificationsKeepAlive();
    }

    private Set<Long> collectProtectedWebViewAccountIds() {
        Set<Long> ids = new HashSet<>();
        // AudioManager does not tell us which WebView owns a capture. Do not guess on switch.
        if (webViews != null && (hasActiveAudioRecording() || poolHandoffBusy)) {
            ids.addAll(webViews.snapshot().keySet());
        }
        if (chooserTarget != null) ids.add(chooserTarget.accountId);
        for (WebDownloadSession download : activeWebDownloads.values()) {
            if (!download.cancelled) ids.add(download.accountId);
        }
        for (HandoffDownload download : pendingHandoffDownloads.values()) ids.add(download.accountId());
        ids.addAll(pendingPreloadReveals.keySet());
        MergedPoolStore.MergedAccountPool curPool = getCurrentMergedPool();
        if (curPool != null && curPool.networkEnabled) {
            for (Long mid : curPool.memberAccountIds) {
                if (mid != null && mid > 0L) ids.add(mid);
            }
        }
        if (activeNetProvision != null) {
            if (activeNetProvision.hubAccountId > 0L) ids.add(activeNetProvision.hubAccountId);
            for (Long wid : activeNetProvision.workerIds) {
                if (wid != null && wid > 0L) ids.add(wid);
            }
        }
        if (activeNetUnpair != null) {
            if (activeNetUnpair.hubAccountId > 0L) ids.add(activeNetUnpair.hubAccountId);
            for (UnpairTarget t : activeNetUnpair.targets) {
                if (t != null && t.accountId > 0L) ids.add(t.accountId);
            }
        }
        if (activePlugin != null && activeFuelAccountId > 0L) {
            ids.add(activeFuelAccountId);
        }
        ids.addAll(textChannelRouter.getProtectedAccountIds());
        return ids;
    }

    private void warmUpNetworkPoolMembers(MergedPoolStore.MergedAccountPool pool) {
        if (pool == null || !pool.networkEnabled || store == null || isFinishing() || isDestroyed()) {
            return;
        }
        if (activeNetProvision != null || activeNetUnpair != null) {
            return;
        }
        final String targetPoolId = pool.id;
        final int gen = ++poolWarmupGen;
        final long currentId = store.getCurrentId();
        List<Long> toWarm = new ArrayList<>();
        for (Long mid : pool.memberAccountIds) {
            if (mid == null || mid <= 0L || mid == currentId) continue;
            Account ma = store.findById(mid);
            if (ma == null || ma.hibernated) continue;
            toWarm.add(mid);
        }
        if (toWarm.isEmpty()) return;
        Log.i("MusePoolWarmup", "start pool=" + targetPoolId + " cur=" + currentId
                + " members=" + toWarm.size() + " gen=" + gen);
        for (int i = 0; i < toWarm.size(); i++) {
            final long memberId = toWarm.get(i);
            final long delayMs = 350L + (i * 550L);
            mainHandler.postDelayed(() -> {
                if (isFinishing() || isDestroyed() || poolWarmupGen != gen) return;
                MergedPoolStore.MergedAccountPool cur = getCurrentMergedPool();
                if (cur == null || !cur.networkEnabled || !targetPoolId.equals(cur.id)) return;
                if (!cur.memberAccountIds.contains(memberId)) return;
                if (store.getCurrentId() == memberId) return;
                WebView existing = webViews.get(memberId);
                if (existing != null && Boolean.TRUE.equals(webLoaded.get((int) memberId))
                        && MuseUrlHelper.isMusePage(existing.getUrl())) {
                    if (existing != currentWebView) {
                        existing.setVisibility(View.INVISIBLE);
                        existing.onResume();
                        if (currentWebView != null) currentWebView.bringToFront();
                    }
                    syncAutoApprove(memberId, existing);
                    return;
                }
                Log.i("MusePoolWarmup", "warming memberId=" + memberId + " pool=" + targetPoolId);
                ensureBackgroundWebViewReady(memberId, false, () -> {
                    Log.i("MusePoolWarmup", "ready memberId=" + memberId + " pool=" + targetPoolId);
                });
            }, delayMs);
        }
    }

    private boolean isNetworkPoolAutoApproveRequired(long accountId) {
        if (accountId <= 0L) return false;
        if (activeNetProvision != null && activeNetProvision.involvesAccount(accountId)) {
            return true;
        }
        if (activeNetUnpair != null && activeNetUnpair.involvesAccount(accountId)) {
            return true;
        }
        if (mergedPools != null) {
            MergedPoolStore.MergedAccountPool pool = mergedPools.findPoolForAccount(accountId);
            if (pool != null && pool.networkEnabled) return true;
        }
        return false;
    }

    private boolean loadedApprovalPage(long id, WebView view) {
        Account account = store.findById(id);
        if (account == null || account.hibernated || view == null
                || !Boolean.TRUE.equals(webLoaded.get((int) id)) || webErrored.get((int) id, false)) return false;
        String url = view.getUrl();
        return url != null && url.startsWith("https://") && MuseUrlHelper.isMusePage(url);
    }

    /** Overridable in instrumentation tests to point native Muse Noise transport at a loopback mock server. */
    MuseGatewayClient createMuseGatewayClient() {
        return new MuseGatewayClient(new okhttp3.OkHttpClient(),
                SystemClock::elapsedRealtime, System::currentTimeMillis, approvalSession.handler::post);
    }

    /** Reads the isolated Muse cookie for {@code accountId} on the main looper without leaking MainActivity. */
    static String readMuseCookieForProfile(boolean multiProfile, ProfileStore ps, AccountsStore st, long accountId) {
        return readMuseCookieForProfile(multiProfile, ps, st, null, accountId);
    }

    static String readMuseCookieForProfile(boolean multiProfile, ProfileStore ps, AccountsStore st,
                                           WebViewIsolationManager iso, long accountId) {
        try {
            if (multiProfile && ps != null) {
                String name = "acct_" + accountId;
                Profile p = ps.getProfile(name);
                if (p == null || !name.equals(p.getName())) return null;
                return p.getCookieManager().getCookie(START_URL);
            }
            if (iso != null && !iso.isMultiProfileActive()) {
                if (!iso.isAccountAllowedInCurrentProcess(accountId)) return null;
                CookieManager cm = CookieManager.getInstance();
                return cm != null ? cm.getCookie(START_URL) : null;
            }
            // Single-profile fallback is only safe when at most one non-hibernated account exists.
            if (st != null) {
                int active = 0;
                for (Account a : st.all()) {
                    if (!a.hibernated) active++;
                }
                if (active > 1) return null;
            }
            CookieManager cm = CookieManager.getInstance();
            return cm != null ? cm.getCookie(START_URL) : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private MuseNativeApprovalProvider ensureMuseApprovalProvider() {
        if (approvalSession == null || autoApproveLevel != AutoApproveHelper.LEVEL_FULL_BACKGROUND) return null;
        final MergedPoolStore poolsSnapshot = mergedPools;
        approvalSession.networkPoolRequired = id -> {
            if (poolsSnapshot == null) return false;
            MergedPoolStore.MergedAccountPool pool = poolsSnapshot.findPoolForAccount(id);
            return pool != null && pool.networkEnabled;
        };
        if (approvalSession.museProvider == null) {
            final boolean multiProfile = multiProfileSupported;
            final ProfileStore ps = profileStore;
            final WebViewIsolationManager iso = isolationManager;
            final ApprovalSession session = approvalSession;
            approvalSession.museProvider = new MuseNativeApprovalProvider(
                    session.store,
                    id -> readMuseCookieForProfile(multiProfile, ps, session.store, iso, id),
                    createMuseGatewayClient(),
                    SystemClock::elapsedRealtime,
                    session.handler::post,
                    session::notifyChanged,
                    session::handleMuseAuthExpired,
                    session::handleMuseUnsupportedVm);
        }
        return approvalSession.museProvider;
    }

    private void cancelMusePageProbeRetry(WebView page) {
        if (page == null) return;
        Runnable r = musePageProbeRetries.remove(page);
        if (r != null) mainHandler.removeCallbacks(r);
        musePageProbeAttempts.remove(page);
    }

    private void probeMusePageTarget(long accountId, WebView page) {
        if (page == null || musePageTargetKeys.containsKey(page) || !probingMusePageTargets.add(page)) return;
        Runnable pending = musePageProbeRetries.remove(page);
        if (pending != null) mainHandler.removeCallbacks(pending);
        final int expectedGen = musePageLoadGen.getOrDefault(page, 0);
        String script = nativeApprovals.needsAuthorization(accountId)
                ? AutoApproveHelper.buildReauthorizationTargetScript()
                : AutoApproveHelper.buildApprovalTargetScript();
        page.evaluateJavascript(script, raw -> {
            probingMusePageTargets.remove(page);
            if (releasingApprovalUi || isFinishing() || isDestroyed() || webViews.snapshot().get(accountId) != page
                    || musePageLoadGen.getOrDefault(page, 0) != expectedGen) {
                return;
            }
            boolean found = false;
            try {
                if (raw != null && raw.length() <= 8192
                        && new org.json.JSONTokener(raw).nextValue() instanceof String key
                        && !key.trim().isEmpty() && key.length() <= 1024) {
                    found = true;
                    musePageTargetKeys.put(page, key);
                    MuseL3Log.i("page-target acct=" + accountId + " found=true escSlash=" + key.contains("\\/"));
                    cancelMusePageProbeRetry(page);
                    if (autoApproveLevel == AutoApproveHelper.LEVEL_FULL_BACKGROUND) {
                        syncLoadedApprovals();
                    }
                }
            } catch (org.json.JSONException ignored) {}
            if (!found && autoApproveLevel == AutoApproveHelper.LEVEL_FULL_BACKGROUND
                    && !nativeApprovals.owns(accountId) && loadedApprovalPage(accountId, page)
                    && !musePageProbeRetries.containsKey(page)) {
                int attempts = musePageProbeAttempts.getOrDefault(page, 0) + 1;
                long retryDelay = attempts <= 6 ? 3_000L : 15_000L;
                if (attempts == 1 || attempts == 6) {
                    final int logAttempt = attempts;
                    page.evaluateJavascript(AutoApproveHelper.buildApprovalTargetDiagScript(), diagRaw -> {
                        String diag = diagRaw == null ? "null" : diagRaw.replace("\"", "");
                        MuseL3Log.i("page-target acct=" + accountId + " found=false attempt="
                                + logAttempt + " diag=" + diag);
                    });
                }
                if (attempts <= 20) {
                    musePageProbeAttempts.put(page, attempts);
                    if (attempts == 1) {
                        // Allow profile-bound Muse native takeover if the page writer is idle.
                        syncLoadedApprovals();
                    }
                    Runnable retry = () -> {
                        musePageProbeRetries.remove(page);
                        if (!releasingApprovalUi && !isFinishing() && !isDestroyed()
                                && autoApproveLevel == AutoApproveHelper.LEVEL_FULL_BACKGROUND
                                && webViews.snapshot().get(accountId) == page
                                && loadedApprovalPage(accountId, page)
                                && !musePageTargetKeys.containsKey(page)
                                && !nativeApprovals.owns(accountId)) {
                            probeMusePageTarget(accountId, page);
                        }
                    };
                    musePageProbeRetries.put(page, retry);
                    mainHandler.postDelayed(retry, retryDelay);
                }
            }
        });
    }

    private void reconcileMuseNativeAccounts() {
        if (releasingApprovalUi || isFinishing() || isDestroyed()
                || autoApproveLevel != AutoApproveHelper.LEVEL_FULL_BACKGROUND || approvalOffline) return;
        MuseNativeApprovalProvider provider = ensureMuseApprovalProvider();
        if (provider == null) return;
        Map<Long, WebView> loaded = webViews.snapshot();
        Set<Long> protectedIds = collectProtectedWebViewAccountIds();
        for (Account account : store.all()) {
            long id = account.id;
            if (account.hibernated || isNetworkPoolAutoApproveRequired(id) || protectedIds.contains(id)) continue;
            if (approvalGateway != null && approvalGateway.offer(id) != null) continue;
            if (!provider.isEligibleForMuseNative(id) || provider.isUserOptedOut(id) || provider.isCvmUnsupported(id)) {
                continue;
            }
            WebView view = loaded.get(id);
            if (view != null) {
                if (!loadedApprovalPage(id, view)) continue; // Wait for page finish.
                String pageTarget = musePageTargetKeys.get(view);
                if (pageTarget == null && !musePageProbeRetries.containsKey(view)
                        && musePageProbeAttempts.getOrDefault(view, 0) < 20) {
                    probeMusePageTarget(id, view);
                }
                provider.ensureBootstrapped(id, pageTarget);
                NativeApprovalClient.Grant grant = provider.offer(id);
                boolean targetReadyOrProbed = pageTarget != null || musePageProbeAttempts.getOrDefault(view, 0) >= 1;
                if (targetReadyOrProbed && grant != null && !nativeApprovals.owns(id)
                        && !nativeApprovals.isBoundTo(id, grant)
                        && !approvalHandoffs.containsKey(view) && !approvalCooldowns.containsKey(view)) {
                    approvalSession.enable(id, grant);
                }
            } else {
                // Headless cold/evicted account: poll natively without creating any WebView.
                provider.ensureBootstrapped(id, null);
                NativeApprovalClient.Grant grant = provider.offer(id);
                if (grant != null && !nativeApprovals.owns(id)) {
                    if (approvalSession.enable(id, grant)) {
                        nativeApprovals.attachDetached(id);
                    }
                }
            }
        }
    }

    // Never leak credentials to third-party origins; Muse native protocol talks strictly to muse.ai & its VM gateway.
    NativeApprovalClient.Grant nativeApprovalOffer(long id) {
        if (approvalGateway != null) {
            NativeApprovalClient.Grant grant = approvalGateway.offer(id);
            if (grant != null) return grant;
        }
        if (approvalSession != null && approvalSession.museProvider != null) {
            NativeApprovalClient.Grant grant = approvalSession.museProvider.offer(id);
            if (grant != null) return grant;
        }
        if (!(getApplication() instanceof NativeApprovalClient.Provider provider)) return null;
        try { return provider.offer(id); } catch (RuntimeException unavailable) { return null; }
    }

    private boolean canAuthorizePage(long id, WebView page) {
        return !releasingApprovalUi && !isFinishing() && !isDestroyed()
                && eligibleDetachedAccount(id) && store.getCurrentId() == id && page == currentWebView
                && webViews.snapshot().get(id) == page && loadedApprovalPage(id, page);
    }

    private boolean canAuthorizeGatewayPage(long id, WebView page) {
        return canAuthorizePage(id, page) && approvalSession.eligibleForGateway(id);
    }

    private void authorizeApproval(long id, WebView page) {
        if (approvalAuthorization != null || !approvalActivityResumed || !canAuthorizeGatewayPage(id, page)) return;
        if (approvalGateway == null) {
            if (BuildConfig.APPROVAL_BASE_URL.isEmpty()) return;
            approvalGateway = new ApprovalGateway(BuildConfig.APPROVAL_BASE_URL, BuildConfig.APPROVAL_CLIENT_ID,
                    new okhttp3.OkHttpClient(), SystemClock::elapsedRealtime, approvalSession.handler::post);
        }
        approvalSession.gateway = approvalGateway;
        approvalAuthorization = new ApprovalAuthorization(this, approvalGateway, id, store.findById(id).name, page,
                nativeApprovals.needsAuthorization(id), () -> canAuthorizeGatewayPage(id, page),
                () -> approvalActivityResumed, grant -> {
                    approvalAuthorization = null;
                    if (grant != null) {
                        if (approvalSession.enable(id, grant)) {
                            approvalSession.wakeAtExpiry(approvalGateway.remainingMillis(id));
                        } else approvalGateway.forget(id);
                        syncLoadedApprovals();
                    }
                    refreshApprovalSelection(globalSettingsDialog);
                });
        approvalAuthorization.show();
    }

    private void disableNativeApproval(long id) {
        if (approvalAuthorization != null && approvalAuthorization.accountId == id) approvalAuthorization.cancel();
        cancelApprovalHandoff(webViews.snapshot().get(id));
        nativeApprovals.disable(id);
        if (store.hasNativeApprovalSelection(id)) store.setNativeApprovalSelected(id, false);
        if (approvalGateway != null) approvalGateway.forget(id);
        if (approvalSession != null && approvalSession.museProvider != null) {
            approvalSession.museProvider.forget(id);
        }
    }

    private void clearNativeApprovals() {
        if (approvalAuthorization != null) approvalAuthorization.cancel();
        for (WebView page : webViews.snapshot().values()) {
            cancelApprovalHandoff(page);
            cancelMusePageProbeRetry(page);
        }
        for (Runnable r : musePageProbeRetries.values()) mainHandler.removeCallbacks(r);
        musePageProbeRetries.clear();
        musePageProbeAttempts.clear();
        musePageTargetKeys.clear();
        probingMusePageTargets.clear();
        approvalSession.clear();
    }

    private boolean eligibleDetachedAccount(long id) {
        return approvalSession.eligible(id) && !isNetworkPoolAutoApproveRequired(id)
                && autoApproveLevel == AutoApproveHelper.LEVEL_FULL_BACKGROUND;
    }

    boolean canPollDetachedAccount(long id) {
        return !approvalOffline && approvalService.running() && nativeApprovals.owns(id)
                && eligibleDetachedAccount(id) && !collectProtectedWebViewAccountIds().contains(id);
    }

    // Keep an existing service through a reload, never start it or poll an unfinished page.
    private void beginApprovalLoad(long id, WebView view, String url) {
        if (approvalAuthorization != null && approvalAuthorization.page == view) approvalAuthorization.cancel();
        cancelMusePageProbeRetry(view);
        musePageLoadGen.put(view, musePageLoadGen.getOrDefault(view, 0) + 1);
        musePageTargetKeys.remove(view);
        probingMusePageTargets.remove(view);
        nativeApprovals.pageOpening(id);
        webLoaded.put((int) id, false);
        cancelApprovalHandoff(view);
        if (!approvalService.running() || url == null || !url.startsWith("https://")
                || !MuseUrlHelper.isMusePage(url)) {
            endApprovalLoad(view);
            return;
        }
        if (approvalReloads.containsKey(view)) return; // Redirects cannot extend the deadline.
        Runnable timeout = () -> {
            approvalReloads.remove(view);
            syncApprovalService();
        };
        approvalReloads.put(view, timeout);
        mainHandler.postDelayed(timeout, APPROVAL_RELOAD_GRACE_MS);
    }

    private void endApprovalLoad(WebView view) {
        Runnable timeout = approvalReloads.remove(view);
        if (timeout != null) mainHandler.removeCallbacks(timeout);
    }

    private boolean reloadingApprovalPage(long id, WebView view) {
        if (!approvalService.running() || !approvalReloads.containsKey(view)
                || webErrored.get((int) id, false)) return false;
        Account account = store.findById(id);
        return account != null && !account.hibernated;
    }

    private void syncApprovalService() {
        if (releasingApprovalUi || isFinishing() || isDestroyed()) return;
        if (approvalGateway != null) approvalGateway.retainEligible(id -> eligibleDetachedAccount(id) && approvalSession.eligibleForGateway(id));
        if (approvalAuthorization != null && !canAuthorizeGatewayPage(approvalAuthorization.accountId, approvalAuthorization.page)) {
            approvalAuthorization.cancel();
        }
        if (autoApproveLevel == AutoApproveHelper.LEVEL_FULL_BACKGROUND && !approvalServiceFailed
                && !isFinishing() && !isDestroyed()) {
            boolean work = nativeApprovals.hasWork(this::eligibleDetachedAccount);
            if (!work && approvalSession.museProvider != null && approvalSession.museProvider.hasPendingBootstrap()) {
                for (Account a : store.all()) {
                    if (!a.hibernated && eligibleDetachedAccount(a.id)
                            && !approvalSession.museProvider.isUserOptedOut(a.id)
                            && !approvalSession.museProvider.isCvmUnsupported(a.id)) {
                        work = true;
                        break;
                    }
                }
            }
            for (Map.Entry<Long, WebView> entry : webViews.snapshot().entrySet()) {
                if ((loadedApprovalPage(entry.getKey(), entry.getValue()) && !nativeApprovals.needsAuthorization(entry.getKey()))
                        || reloadingApprovalPage(entry.getKey(), entry.getValue())) {
                    work = true;
                    break;
                }
            }
            if (work) {
                approvalService.setBackground(inBackground);
                if (approvalActivityResumed && !inBackground) approvalService.start();
                return;
            }
        }
        for (Runnable timeout : approvalReloads.values()) mainHandler.removeCallbacks(timeout);
        approvalReloads.clear();
        approvalService.close();
    }

    private void pulseBackgroundApprovals(boolean networkRecovered) {
        if (!inBackground || autoApproveLevel != AutoApproveHelper.LEVEL_FULL_BACKGROUND
                || !approvalService.running() || isFinishing() || isDestroyed()) return;
        approvalService.wake();
        pulseApprovalPages(true, networkRecovered);
    }

    boolean reconcileApprovalPages(boolean pulse) {
        if (releasingApprovalUi || isFinishing() || isDestroyed()) return false;
        syncLoadedApprovals();
        if (inBackground && !delayedEvictPending) scheduleDelayedEviction();
        refreshApprovalSelection(globalSettingsDialog);
        return inBackground && approvalService.running() && !approvalOffline && pulseApprovalPages(pulse, false);
    }

    private boolean pulseApprovalPages(boolean pulse, boolean networkRecovered) {
        boolean work = false;
        for (Map.Entry<Long, WebView> entry : webViews.snapshot().entrySet()) {
            WebView view = entry.getValue();
            if (approvalHandoffs.containsKey(view) || !loadedApprovalPage(entry.getKey(), view)
                    || appliedApprovalPolicies.get(view) != AutoApproveHelper.Policy.BACKGROUND) continue;
            work = true;
            if (!pulse) continue;
            if (networkRecovered) dispatchOnlineRecovery(view);
            view.evaluateJavascript(AutoApproveHelper.buildBackgroundPulseScript(), null);
        }
        return work;
    }

    void onApprovalServiceUnavailable() {
        approvalServiceFailed = true;
        syncLoadedApprovals();
        if (!isFinishing() && !isDestroyed()) toast(getString(R.string.approval_service_unavailable));
    }

    void onApprovalServiceReady() {
        if (autoApproveLevel == AutoApproveHelper.LEVEL_FULL_BACKGROUND) syncLoadedApprovals();
    }

    void disableFromApprovalNotification() {
        if (autoApproveLevel != AutoApproveHelper.LEVEL_FULL_BACKGROUND) return;
        setAutoApproveLevel(AutoApproveHelper.LEVEL_OFF);
    }

    // A task, a call or notifications can keep a WebView alive without authorizing approval.
    private void syncAutoApprove(long accountId, WebView view) {
        if (releasingApprovalUi || view == null || !MuseUrlHelper.isMusePage(view.getUrl())) return;
        Account account = store != null ? store.findById(accountId) : null;
        int effectiveLevel = autoApproveLevel;
        boolean l3 = effectiveLevel == AutoApproveHelper.LEVEL_FULL_BACKGROUND;
        boolean authorized = l3 && nativeApprovals.enabled(accountId);
        boolean transferable = authorized && approvalService.running() && eligibleDetachedAccount(accountId)
                && loadedApprovalPage(accountId, view) && !collectProtectedWebViewAccountIds().contains(accountId);
        if (authorized && nativeApprovals.owns(accountId) && (!transferable || nativeApprovals.needsFallback(accountId))) {
            // Closing the channel invalidates callbacks before the page writer is restarted.
            nativeApprovals.pageOpening(accountId);
            if (transferable) deferApprovalTransfer(accountId, view, 60_000L);
        }
        if (approvalHandoffs.containsKey(view)) {
            if (transferable) return;
            cancelApprovalHandoff(view);
        }
        if (inBackground && effectiveLevel == AutoApproveHelper.LEVEL_FULL_BACKGROUND
                && (!approvalService.running() || !loadedApprovalPage(accountId, view))) {
            effectiveLevel = AutoApproveHelper.LEVEL_MULTI_ACCOUNT;
        }
        boolean stopped = l3 && (nativeApprovals.owns(accountId) || nativeApprovals.needsAuthorization(accountId));
        AutoApproveHelper.Policy policy = stopped || account == null || account.hibernated || isFinishing() || isDestroyed()
                ? AutoApproveHelper.Policy.OFF
                : AutoApproveHelper.policyFor(effectiveLevel, !inBackground, view == currentWebView,
                        isNetworkPoolAutoApproveRequired(accountId));
        AutoApproveHelper.Policy previous = appliedApprovalPolicies.put(view, policy);
        if (previous != policy && (previous != null || policy != AutoApproveHelper.Policy.OFF || stopped)) {
            String restore = nativeApprovals.restoreScript(accountId);
            view.evaluateJavascript(l3 ? AutoApproveHelper.buildL3PolicyScript(policy, restore, autoApproveExtended)
                    : AutoApproveHelper.buildPolicyScript(policy, restore, autoApproveExtended), null);
            if (policy == AutoApproveHelper.Policy.BACKGROUND) approvalService.wake();
        }
        boolean isMuseNative = approvalSession != null && approvalSession.museProvider != null
                && approvalSession.museProvider.offer(accountId) != null;
        boolean readyForKeepHandoff = !isMuseNative || musePageTargetKeys.containsKey(view)
                || musePageProbeAttempts.getOrDefault(view, 0) >= 1;
        if (transferable && !stopped && !approvalOffline && !approvalCooldowns.containsKey(view)
                && readyForKeepHandoff) {
            handoffBeforeEviction(accountId, view, Eviction.KEEP, false);
        }
    }

    private void deferApprovalTransfer(long id, WebView page, long delay) {
        Runnable previous = approvalCooldowns.remove(page);
        if (previous != null) mainHandler.removeCallbacks(previous);
        Runnable retry = () -> {
            approvalCooldowns.remove(page);
            if (webViews.snapshot().get(id) == page) syncAutoApprove(id, page);
        };
        approvalCooldowns.put(page, retry);
        mainHandler.postDelayed(retry, delay);
    }

    private void syncLoadedApprovals() {
        reconcileMuseNativeAccounts();
        syncApprovalService();
        for (Map.Entry<Long, WebView> entry : webViews.snapshot().entrySet()) {
            syncAutoApprove(entry.getKey(), entry.getValue());
        }
    }

    private boolean hasSystemNotificationsKeepAlive() {
        return systemNotificationsEnabled && MuseNotificationManager.areSystemNotificationsEnabled(this);
    }

    // shouldKeepInactiveWebViewAlive 见 reapplyCurrentProxy 下方 fork 版（一律保活，
    // 未读角标探针需后台页面持续运行）；上游版同名方法在此不重复定义。

    private void setSystemNotificationsEnabled(boolean enabled) {
        systemNotificationsEnabled = enabled;
        store.setSystemNotificationsEnabled(enabled);
        if (enabled) {
            MuseNotificationManager.ensureChannels(this);
        } else {
            MuseNotificationManager.cancelTaskNotifications(this, -1L);
            notifyEventDeduper.clear();
        }
        syncTaskProbes(true);
        refreshGlobalSettingsBadgeUi();
        toast(getString(enabled ? R.string.toast_notify_on : R.string.toast_notify_off));
    }

    private boolean tracksTasks() {
        return taskBoardEnabled || taskHistoryEnabled;
    }

    private boolean needsTaskProbe() {
        return tracksTasks() || systemNotificationsEnabled;
    }

    private void setTaskHistoryEnabled(boolean enabled) {
        store.setTaskHistoryEnabled(enabled);
        taskHistoryEnabled = enabled;
        syncTaskProbes(false);
    }

    private void syncTaskProbes(boolean syncNotifications) {
        String js = syncNotifications ? NotificationProbeHelper.buildSyncScript(systemNotificationsEnabled) : null;
        String taskProbeJs = TaskProbeHelper.buildSyncScript(needsTaskProbe());
        for (Map.Entry<Long, WebView> en : webViews.snapshot().entrySet()) {
            long accId = en.getKey();
            Account acc = store != null ? store.findById(accId) : null;
            if (acc == null || acc.hibernated) continue;
            WebView wv = en.getValue();
            if (wv == null) continue;
            if (wv != currentWebView) {
                boolean keepAlive = shouldKeepInactiveWebViewAlive(accId);
                wv.setVisibility(keepAlive ? View.INVISIBLE : View.GONE);
                if (keepAlive) wv.onResume();
                else wv.onPause();
            }
            if (wv.getUrl() == null || MuseUrlHelper.isMusePage(wv.getUrl())) {
                if (js != null) wv.evaluateJavascript(js, null);
                wv.evaluateJavascript(taskProbeJs, null);
            }
        }
    }

    private void showNotificationPermissionSettingsDialog() {
        new AlertDialog.Builder(this,
                darkTheme ? androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert
                        : androidx.appcompat.R.style.Theme_AppCompat_Light_Dialog_Alert)
                .setTitle(R.string.notify_perm_denied_title)
                .setMessage(R.string.notify_perm_denied_msg)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.notify_perm_open_settings,
                        (d, w) -> MuseNotificationManager.openAppNotificationSettings(this))
                .show();
    }

    private void sendTestSystemNotification() {
        if (!MuseNotificationManager.areSystemNotificationsEnabled(this)) {
            showNotificationPermissionSettingsDialog();
            return;
        }
        long targetId = store.getCurrentId();
        Account target = targetId > 0L ? store.findById(targetId) : null;
        if (target == null) {
            for (Account a : store.all()) {
                if (a != null && !a.hibernated) {
                    target = a;
                    break;
                }
            }
        }
        long accId = target != null ? target.id : 1L;
        String name = target != null ? target.name : "Muse";
        boolean ok = MuseNotificationManager.postAccountNotification(
                this,
                accId,
                MuseNotificationManager.CHANNEL_MESSAGES,
                getString(R.string.notify_test_title_fmt, name),
                getString(R.string.notify_test_body),
                "",
                notifyIntentToken);
        if (ok) {
            toast(getString(R.string.toast_notify_test_sent));
        } else {
            showNotificationPermissionSettingsDialog();
        }
    }

    private void maybeNotifyAccountEvent(long accountId, String category, String channelId,
                                         String title, String body, String chatUrl, String fingerprint) {
        if (!NotificationProbeHelper.shouldNotify(
                systemNotificationsEnabled, inBackground, accountId, store.getCurrentId())) {
            return;
        }
        if (!MuseNotificationManager.areSystemNotificationsEnabled(this)) return;
        Account targetAcc = store != null ? store.findById(accountId) : null;
        if (targetAcc != null && targetAcc.hibernated) return;
        long now = System.currentTimeMillis();
        boolean message = NotificationProbeHelper.TYPE_MESSAGE.equals(category);
        if (message) {
            if (!notifyThrottle.tryAcquire(accountId, category, fingerprint, now)) return;
        } else if (!notifyEventDeduper.shouldNotifyOnce(accountId, category, fingerprint, now)) {
            return;
        }
        if (!MuseNotificationManager.postAccountNotification(
                this, accountId, channelId, title, body, chatUrl, notifyIntentToken) && !message) {
            notifyEventDeduper.reset(accountId, category, fingerprint);
        }
    }

    private void maybeNotifyUnreadFromTitle(long accountId, int unreadCount, String url) {
        if (unreadCount <= 0) return;
        Account a = store != null ? store.findById(accountId) : null;
        String name = a != null ? a.name : ("Muse " + accountId);
        maybeNotifyAccountEvent(
                accountId,
                NotificationProbeHelper.TYPE_MESSAGE,
                MuseNotificationManager.CHANNEL_MESSAGES,
                getString(R.string.notify_title_message_fmt, name),
                getString(R.string.notify_body_message_unread_fmt, unreadCount),
                url,
                "title:" + unreadCount);
    }

    private void maybeNotifyTaskEvent(long accountId, TaskBoardStore.ParsedTaskEvent ev) {
        String url = TaskBoardStore.normalizeChatUrl(ev.url);
        if (!MuseUrlHelper.isMusePage(url)) return;
        if ("started".equals(ev.type) || "progress".equals(ev.type)) {
            notifyEventDeduper.reset(accountId, NotificationProbeHelper.TYPE_APPROVAL, url);
            if ("started".equals(ev.type)) {
                notifyEventDeduper.reset(accountId, NotificationProbeHelper.TYPE_TASK_DONE, url);
            }
            return;
        }
        Account a = store != null ? store.findById(accountId) : null;
        String name = a != null ? a.name : ("Muse " + accountId);
        if ("completed".equals(ev.type)) {
            String body = (ev.title != null && !ev.title.isEmpty())
                    ? ev.title
                    : ((ev.summary != null && !ev.summary.isEmpty())
                    ? ev.summary : getString(R.string.notify_body_task_done_default));
            maybeNotifyAccountEvent(
                    accountId,
                    NotificationProbeHelper.TYPE_TASK_DONE,
                    MuseNotificationManager.CHANNEL_TASKS,
                    getString(R.string.notify_title_task_done_fmt, name),
                    body,
                    url, url);
        } else if ("review".equals(ev.type)) {
            String body = (ev.summary != null && !ev.summary.isEmpty())
                    ? ev.summary
                    : ((ev.title != null && !ev.title.isEmpty())
                    ? ev.title : getString(R.string.notify_body_approval_default));
            maybeNotifyAccountEvent(
                    accountId,
                    NotificationProbeHelper.TYPE_APPROVAL,
                    MuseNotificationManager.CHANNEL_APPROVALS,
                    getString(R.string.notify_title_approval_fmt, name),
                    body,
                    url, url);
        }
    }

    private void handleNotifyProbeEvent(long accountId, NotificationProbeHelper.ParsedNotifyEvent ev) {
        if (ev == null) return;
        Account a = store != null ? store.findById(accountId) : null;
        String name = a != null ? a.name : ("Muse " + accountId);
        if (NotificationProbeHelper.TYPE_APPROVAL.equals(ev.type)) {
            // The probe defers automatic candidates once. Items still pending need a person.
            String body = !ev.summary.isEmpty() ? ev.summary
                    : (!ev.title.isEmpty() ? ev.title : getString(R.string.notify_body_approval_default));
            maybeNotifyAccountEvent(
                    accountId,
                    NotificationProbeHelper.TYPE_APPROVAL,
                    MuseNotificationManager.CHANNEL_APPROVALS,
                    getString(R.string.notify_title_approval_fmt, name),
                    body,
                    TaskBoardStore.normalizeChatUrl(ev.url), TaskBoardStore.normalizeChatUrl(ev.url));
        } else if (NotificationProbeHelper.TYPE_MESSAGE.equals(ev.type)) {
            String body = !ev.summary.isEmpty()
                    ? ev.summary
                    : getString(R.string.notify_body_message_unread_fmt, Math.max(1, ev.count));
            maybeNotifyAccountEvent(
                    accountId,
                    NotificationProbeHelper.TYPE_MESSAGE,
                    MuseNotificationManager.CHANNEL_MESSAGES,
                    getString(R.string.notify_title_message_fmt, name),
                    body,
                    ev.url,
                    "msg:" + body);
        }
    }

    static int approvalBatteryHintRes(String manufacturer, String brand) {
        return isXiaomiBrand(manufacturer) || isXiaomiBrand(brand)
                ? R.string.approval_battery_xiaomi : R.string.approval_battery_android;
    }

    private static boolean isXiaomiBrand(String name) {
        return "Xiaomi".equalsIgnoreCase(name) || "Redmi".equalsIgnoreCase(name) || "POCO".equalsIgnoreCase(name);
    }

    private void openApprovalBatterySettings() {
        if (autoApproveLevel != AutoApproveHelper.LEVEL_FULL_BACKGROUND) return;
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            toast(getString(R.string.approval_battery_unavailable));
        }
    }

    private void refreshApprovalSelection(Dialog dialog) {
        if (dialog == null || releasingApprovalUi) return;
        android.widget.RadioGroup group = dialog.findViewById(R.id.gsAutoApproveGroup);
        if (group != null) group.check(switch (autoApproveLevel) {
            case AutoApproveHelper.LEVEL_FULL_BACKGROUND -> R.id.gsRbL3;
            case AutoApproveHelper.LEVEL_MULTI_ACCOUNT -> R.id.gsRbL2;
            case AutoApproveHelper.LEVEL_FOREGROUND -> R.id.gsRbL1;
            default -> R.id.gsRbL0;
        });
        TextView badge = dialog.findViewById(R.id.gsAutoApproveBadge);
        String summaryText = autoApproveLevel == AutoApproveHelper.LEVEL_OFF
                ? getString(R.string.gs_auto_approve_off)
                : "L" + autoApproveLevel + " · " + autoApproveLevelShortName(autoApproveLevel);
        if (badge != null) badge.setText(summaryText);
        TextView homeVal = dialog.findViewById(R.id.gsAutoApproveHomeVal);
        if (homeVal != null) {
            homeVal.setText(autoApproveLevel == AutoApproveHelper.LEVEL_OFF
                    ? getString(R.string.gs_auto_approve_off)
                    : ("L" + autoApproveLevel + (autoApproveExtended ? "+" : "")));
            Context cardCtx = themedContext();
            homeVal.setTextColor(ContextCompat.getColor(cardCtx,
                    autoApproveLevel == AutoApproveHelper.LEVEL_OFF ? R.color.text_muted : R.color.blue));
        }
        boolean activeLevel = autoApproveLevel > AutoApproveHelper.LEVEL_OFF;
        View extDiv = dialog.findViewById(R.id.gsAutoApproveExtendedDivider);
        View extRow = dialog.findViewById(R.id.gsRowAutoApproveExtended);
        TextView extSub = dialog.findViewById(R.id.gsAutoApproveExtendedSub);
        TextView extBtn = dialog.findViewById(R.id.gsBtnAutoApproveExtended);
        if (extDiv != null) extDiv.setVisibility(activeLevel ? View.VISIBLE : View.GONE);
        if (extRow != null) extRow.setVisibility(activeLevel ? View.VISIBLE : View.GONE);
        if (extSub != null) {
            extSub.setText(autoApproveExtended
                    ? R.string.gs_auto_approve_ext_sub_on : R.string.gs_auto_approve_ext_sub_off);
        }
        if (extBtn != null) styleTogglePill(themedContext(), extBtn, autoApproveExtended);
        dialog.findViewById(R.id.gsApprovalBatteryGuide).setVisibility(
                autoApproveLevel == AutoApproveHelper.LEVEL_FULL_BACKGROUND ? View.VISIBLE : View.GONE);
        android.widget.CheckBox fallback = dialog.findViewById(R.id.gsNativeApproval);
        if (fallback == null) return;
        long id = store.getCurrentId();
        boolean enabled = nativeApprovals.enabled(id);
        WebView page = currentWebView;
        boolean l3 = autoApproveLevel == AutoApproveHelper.LEVEL_FULL_BACKGROUND;
        TextView status = dialog.findViewById(R.id.gsApprovalStatus);
        StringBuilder rows = new StringBuilder();
        if (l3) {
            Map<Long, WebView> loaded = webViews.snapshot();
            for (Account account : store.all()) {
                if (account.hibernated) continue;
                if (rows.length() > 0) rows.append('\n');
                rows.append(account.name).append(" · ").append(getString(approvalState(account.id, loaded.get(account.id))));
            }
        }
        status.setVisibility(rows.length() == 0 ? View.GONE : View.VISIBLE);
        if (!android.text.TextUtils.equals(rows, status.getText())) status.setText(rows);
        View resume = dialog.findViewById(R.id.gsResumePageApproval);
        resume.setVisibility(l3 && nativeApprovals.needsAuthorization(id) ? View.VISIBLE : View.GONE);
        resume.setOnClickListener(v -> {
            if (store.getCurrentId() != id || !nativeApprovals.needsAuthorization(id)) return;
            disableNativeApproval(id);
            if (approvalSession != null && approvalSession.museProvider != null) {
                approvalSession.museProvider.setUserOptedOut(id, true);
            }
            syncLoadedApprovals();
            refreshApprovalSelection(dialog);
        });
        MuseNativeApprovalProvider museProvider = l3 ? ensureMuseApprovalProvider() : null;
        boolean museEligible = museProvider != null && !isNetworkPoolAutoApproveRequired(id)
                && museProvider.isEligibleForMuseNative(id) && !museProvider.isCvmUnsupported(id);
        boolean museChecked = museEligible && !museProvider.isUserOptedOut(id)
                && !nativeApprovals.needsAuthorization(id)
                && (enabled || museProvider.isBootstrapping(id) || museProvider.offer(id) != null);
        boolean eligible = canAuthorizePage(id, page);
        boolean configured = (approvalGateway != null || !BuildConfig.APPROVAL_BASE_URL.isEmpty())
                && approvalSession.eligibleForGateway(id);
        boolean available = (eligible && (configured || NativeApprovalClient.available(id, nativeApprovalOffer(id))))
                || museEligible;
        fallback.setVisibility(enabled || available ? View.VISIBLE : View.GONE);
        fallback.setChecked(enabled || museChecked);
        fallback.setOnClickListener(v -> {
            if (store.getCurrentId() != id || currentWebView != page) {
                refreshApprovalSelection(dialog);
                return;
            }
            if (!fallback.isChecked()) {
                disableNativeApproval(id);
                if (museProvider != null) museProvider.setUserOptedOut(id, true);
            } else if (museEligible) {
                museProvider.setUserOptedOut(id, false);
                nativeApprovals.disable(id);
                museProvider.ensureBootstrapped(id, page != null ? musePageTargetKeys.get(page) : null);
            } else if (canAuthorizePage(id, page)) {
                NativeApprovalClient.Grant grant = nativeApprovalOffer(id);
                if (NativeApprovalClient.available(id, grant)) approvalSession.enable(id, grant);
                else if (configured) authorizeApproval(id, page);
            }
            syncLoadedApprovals();
            refreshApprovalSelection(dialog);
        });
    }

    private int approvalState(long id, WebView page) {
        if (approvalAuthorization != null && approvalAuthorization.accountId == id) return R.string.approval_status_authorizing;
        if (nativeApprovals.needsAuthorization(id)) return R.string.approval_status_auth;
        MuseNativeApprovalProvider museProvider = approvalSession != null ? approvalSession.museProvider : null;
        boolean owner = nativeApprovals.owns(id);
        boolean bootstrapping = museProvider != null && museProvider.isBootstrapping(id);
        if (!owner && !bootstrapping && !loadedApprovalPage(id, page)) return R.string.approval_status_idle;
        if (approvalOffline) return R.string.approval_status_offline;
        if (owner && nativeApprovals.backingOff(id)) return R.string.approval_status_retry;
        if (owner && nativeApprovals.verified(id)) return R.string.approval_status_native;
        if (owner || bootstrapping || approvalHandoffs.containsKey(page)) return R.string.approval_status_connecting;
        return approvalCooldowns.containsKey(page) ? R.string.approval_status_fallback : R.string.approval_status_web;
    }

    private void setAutoApproveLevel(int level) {
        int clamped = AutoApproveHelper.clampLevel(level);
        // Only L2 and foreground L3 share the ALL_LOADED enum but use different scopes.
        // Keep the prior policy on a downgrade to OFF so it actually sends the stop script.
        if (clamped != autoApproveLevel && clamped >= AutoApproveHelper.LEVEL_MULTI_ACCOUNT
                && autoApproveLevel >= AutoApproveHelper.LEVEL_MULTI_ACCOUNT) {
            appliedApprovalPolicies.values().removeIf(policy -> policy == AutoApproveHelper.Policy.ALL_LOADED);
        }
        autoApproveLevel = clamped;
        if (clamped != AutoApproveHelper.LEVEL_FULL_BACKGROUND) clearNativeApprovals();
        store.setAutoApproveLevel(clamped);
        approvalServiceFailed = false;
        if (clamped == AutoApproveHelper.LEVEL_FULL_BACKGROUND) {
            mainHandler.removeCallbacks(recheckBackgroundResources);
            cancelDelayedEviction();
            resumeWebViewTimersIfNeeded();
        }
        reconcileMuseNativeAccounts();
        syncApprovalService();
        refreshApprovalSelection(globalSettingsDialog);
        refreshGlobalSettingsBadgeUi();
        for (Map.Entry<Long, WebView> en : webViews.snapshot().entrySet()) {
            long accId = en.getKey();
            WebView wv = en.getValue();
            if (wv == null) continue;
            if (wv != currentWebView) {
                boolean keepAlive = shouldKeepInactiveWebViewAlive(accId);
                wv.setVisibility(keepAlive ? View.INVISIBLE : View.GONE);
                if (keepAlive) wv.onResume();
                else wv.onPause();
            }
            syncAutoApprove(accId, wv);
        }
        if (inBackground) applyBackgroundResourcePolicy();
        if (clamped == AutoApproveHelper.LEVEL_OFF) {
            toast(getString(R.string.toast_auto_approve_off));
        } else {
            toast(getString(R.string.toast_auto_approve_set, clamped, autoApproveLevelShortName(clamped)));
        }
    }

    private void setAutoApproveExtended(boolean enabled) {
        if (autoApproveExtended == enabled) return;
        autoApproveExtended = enabled;
        store.setAutoApproveExtendedEnabled(enabled);
        appliedApprovalPolicies.values().removeIf(policy -> policy != AutoApproveHelper.Policy.OFF);
        syncLoadedApprovals();
        if (autoApproveLevel == AutoApproveHelper.LEVEL_FULL_BACKGROUND && enabled) {
            nativeApprovals.refreshNow();
            if (approvalService.running()) approvalService.wake();
        }
        refreshApprovalSelection(globalSettingsDialog);
        refreshGlobalSettingsBadgeUi();
        toast(getString(enabled ? R.string.toast_auto_approve_ext_on : R.string.toast_auto_approve_ext_off));
    }

    private void styleLangButton(Context ctx, TextView btn, boolean selected) {
        if (btn == null) return;
        btn.setBackground(ContextCompat.getDrawable(ctx, selected ? R.drawable.bg_blue_btn : R.drawable.bg_editbtn));
        btn.setTextColor(selected ? 0xFFFFFFFF : ContextCompat.getColor(ctx, R.color.btn_gray_text));
    }

    private String autoApproveLevelShortName(int level) {
        switch (AutoApproveHelper.clampLevel(level)) {
            case AutoApproveHelper.LEVEL_FOREGROUND:
                return getString(R.string.gs_auto_approve_short_l1);
            case AutoApproveHelper.LEVEL_MULTI_ACCOUNT:
                return getString(R.string.gs_auto_approve_short_l2);
            case AutoApproveHelper.LEVEL_FULL_BACKGROUND:
                return getString(R.string.gs_auto_approve_short_l3);
            default:
                return getString(R.string.gs_auto_approve_short_l0);
        }
    }

    private String localizeTaskText(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        switch (raw) {
            case "新对话任务":
                return getString(R.string.task_default_title_new);
            case "重新生成任务":
                return getString(R.string.task_default_title_regen);
            case "等待审批":
                return getString(R.string.task_default_title_waiting);
            case "正在生成回复…":
                return getString(R.string.task_default_summary_generating);
            case "等待审核确认":
                return getString(R.string.task_default_summary_waiting);
            case "回复已完成":
                return getString(R.string.task_default_summary_done);
            case "页面已休眠回收，点击查看最新状态":
                return getString(R.string.task_default_summary_evicted);
            default:
                return raw;
        }
    }

    private void setTaskBoardEnabled(boolean enabled) {
        if (taskBoardEnabled == enabled) return;
        taskBoardEnabled = enabled;
        store.setTaskBoardEnabled(enabled);
        if (!enabled) showingTaskTab = false;
        syncTaskProbes(false);
        refreshTaskBoardVisibility();
        renderTaskBoard();
        refreshGlobalSettingsBadgeUi();
        toast(getString(enabled ? R.string.toast_task_board_on : R.string.toast_task_board_off));
    }

    private void refreshGlobalSettingsBadgeUi() {
        if (globalSettingsBadge == null) return;
        List<String> parts = new ArrayList<>(3);
        if (autoApproveLevel > AutoApproveHelper.LEVEL_OFF) {
            parts.add(getString(R.string.gs_badge_approve, autoApproveLevel));
        }
        if (taskBoardEnabled) {
            parts.add(getString(R.string.gs_badge_task));
        }
        if (hasSystemNotificationsKeepAlive()) {
            parts.add(getString(R.string.gs_badge_notify));
        }
        if (sharedSpaceEnabled) {
            parts.add(getString(R.string.gs_badge_shared));
        }
        if (parts.isEmpty()) {
            globalSettingsBadge.setVisibility(View.GONE);
        } else {
            globalSettingsBadge.setText(TextUtils.join(" · ", parts));
            globalSettingsBadge.setVisibility(View.VISIBLE);
        }
    }

    private void applyThemeToNativeUi() {
        Context tc = themedContext();
        int bg = ContextCompat.getColor(tc, R.color.bg);
        int chatBg = ContextCompat.getColor(tc, R.color.chat_bg);
        int railBg = ContextCompat.getColor(tc, R.color.rail_bg);
        int drawerBg = ContextCompat.getColor(tc, R.color.drawer_bg);
        int splashBg = ContextCompat.getColor(tc, R.color.splash_bg);
        int textPrimary = ContextCompat.getColor(tc, R.color.text_primary);
        int textMuted = ContextCompat.getColor(tc, R.color.text_muted);
        int textDim = ContextCompat.getColor(tc, R.color.text_dim);
        int iconPrimary = ContextCompat.getColor(tc, R.color.icon_primary);
        int iconSearch = ContextCompat.getColor(tc, R.color.icon_search);
        int blue = ContextCompat.getColor(tc, R.color.blue);
        int fabText = ContextCompat.getColor(tc, R.color.fab_text);

        Window window = getWindow();
        if (window != null) {
            window.setStatusBarColor(bg);
            window.setNavigationBarColor(bg);
            WindowInsetsControllerCompat insets =
                    WindowCompat.getInsetsController(window, window.getDecorView());
            if (insets != null) {
                insets.setAppearanceLightStatusBars(!darkTheme);
                insets.setAppearanceLightNavigationBars(!darkTheme);
            }
        }

        if (rootFrame != null) rootFrame.setBackgroundColor(bg);
        if (drawerLayout != null) drawerLayout.setBackgroundColor(bg);
        if (rail != null) rail.setBackgroundColor(railBg);
        if (drawerContent != null) drawerContent.setBackgroundColor(drawerBg);
        if (mainContentArea != null) mainContentArea.setBackgroundColor(chatBg);
        if (webContainer != null) webContainer.setBackgroundColor(chatBg);
        if (emptyState != null) emptyState.setBackgroundColor(chatBg);
        if (standbyState != null) standbyState.setBackgroundColor(chatBg);
        if (errorOverlay != null) errorOverlay.setBackgroundColor(chatBg);
        if (splash != null) splash.setBackgroundColor(splashBg);

        int toggleIcon = darkTheme ? R.drawable.ic_sun : R.drawable.ic_moon;
        String toggleCd = getString(darkTheme ? R.string.cd_theme_to_light : R.string.cd_theme_to_dark);
        ColorStateList iconPrimaryTint = ColorStateList.valueOf(iconPrimary);
        ColorStateList iconSearchTint = ColorStateList.valueOf(iconSearch);
        ColorStateList blueTint = ColorStateList.valueOf(blue);

        if (btnRailExpand != null) {
            btnRailExpand.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnRailExpand.setImageTintList(iconPrimaryTint);
        }
        if (btnThemeToggle != null) {
            btnThemeToggle.setImageResource(toggleIcon);
            btnThemeToggle.setContentDescription(toggleCd);
            btnThemeToggle.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnThemeToggle.setImageTintList(iconPrimaryTint);
        }
        if (btnFullscreen != null) {
            btnFullscreen.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnFullscreen.setImageTintList(iconPrimaryTint);
        }
        if (btnRailAdd != null) {
            btnRailAdd.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_add));
            btnRailAdd.setImageTintList(blueTint);
        }
        if (btnDrawerThemeToggle != null) {
            btnDrawerThemeToggle.setImageResource(toggleIcon);
            btnDrawerThemeToggle.setContentDescription(toggleCd);
            btnDrawerThemeToggle.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnDrawerThemeToggle.setImageTintList(iconPrimaryTint);
        }
        if (btnCollapse != null) {
            btnCollapse.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnCollapse.setImageTintList(iconPrimaryTint);
        }
        if (drawerTitle != null) drawerTitle.setTextColor(textPrimary);
        int[] shortcuts = { R.id.btnDrawerQuickAsk, R.id.btnDrawerCompare, R.id.btnDrawerFavorites, R.id.btnDrawerTemplates };
        int[] icons = { R.drawable.ic_work_quick_ask, R.drawable.ic_work_compare, R.drawable.ic_work_favorites, R.drawable.ic_work_templates };
        for (int i = 0; i < shortcuts.length; i++) {
            TextView action = findViewById(shortcuts[i]);
            action.setTextColor(textPrimary);
            action.setCompoundDrawablesWithIntrinsicBounds(null, ContextCompat.getDrawable(tc, icons[i]), null, null);
        }
        if (accCount != null) accCount.setTextColor(textMuted);
        if (searchBox != null) searchBox.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_search));
        if (searchIcon != null) searchIcon.setImageTintList(iconSearchTint);
        if (searchInput != null) {
            searchInput.setTextColor(textPrimary);
            searchInput.setHintTextColor(textDim);
        }
        if (drawerEmpty instanceof TextView) ((TextView) drawerEmpty).setTextColor(textMuted);
        if (btnAddAccount != null) {
            btnAddAccount.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_addcard));
        }
        if (addPlusIcon != null) addPlusIcon.setImageTintList(blueTint);
        if (addAccountTitle != null) addAccountTitle.setTextColor(textPrimary);
        if (addAccountSub != null) addAccountSub.setTextColor(textMuted);
        if (shieldIcon != null) shieldIcon.setImageTintList(iconSearchTint);
        if (drawerFootnote != null) drawerFootnote.setTextColor(textMuted);

        if (emptyTile != null) emptyTile.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_mtile));
        if (emptyTitle != null) emptyTitle.setTextColor(textPrimary);
        if (emptySub != null) emptySub.setTextColor(textMuted);
        if (standbyTile != null) standbyTile.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_mtile));
        if (standbyTitle != null) standbyTitle.setTextColor(textPrimary);
        if (standbySub != null) standbySub.setTextColor(textMuted);
        if (splashTile != null) splashTile.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_mtile));
        if (splashName != null) splashName.setTextColor(textPrimary);
        if (splashSub != null) splashSub.setTextColor(textMuted);
        if (errorTile != null) errorTile.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_mtile));
        if (errorTitle != null) errorTitle.setTextColor(textPrimary);
        if (errorMsg != null) errorMsg.setTextColor(textMuted);
        if (errorHint != null) errorHint.setTextColor(textMuted);
        int grayBtnText = ContextCompat.getColor(tc, R.color.btn_gray_text);
        if (btnErrorConfig != null) {
            btnErrorConfig.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
            btnErrorConfig.setTextColor(grayBtnText);
        }
        if (btnErrorUseDirect != null) {
            btnErrorUseDirect.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
            btnErrorUseDirect.setTextColor(grayBtnText);
        }

        if (btnBackToMuse != null) {
            btnBackToMuse.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_fab_muse));
        }
        if (iconBackToMuse != null) iconBackToMuse.setImageTintList(blueTint);
        if (textBackToMuse != null) textBackToMuse.setTextColor(fabText);
        if (downloadBanner != null) {
            downloadBanner.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_download_banner));
        }
        if (textDownloadTitle != null) textDownloadTitle.setTextColor(fabText);
        if (textDownloadSaved != null) textDownloadSaved.setTextColor(textMuted);
        if (downloadProgressBar != null) {
            downloadProgressBar.setProgressDrawable(
                    ContextCompat.getDrawable(tc, R.drawable.bg_download_progress));
        }
        int btnGrayText = ContextCompat.getColor(tc, R.color.btn_gray_text);
        if (downloadBadge != null && downloadBadgeIcon != null) {
            boolean active = bannerDownloadToken != null;
            downloadBadge.setBackground(ContextCompat.getDrawable(tc,
                    active ? R.drawable.bg_download_badge_active : R.drawable.bg_download_badge_done));
            downloadBadgeIcon.setImageTintList(ColorStateList.valueOf(active ? blue : Color.WHITE));
        }
        if (btnOpenDownload != null) {
            boolean active = bannerDownloadToken != null;
            btnOpenDownload.setBackground(ContextCompat.getDrawable(tc,
                    active ? R.drawable.bg_pill_btn_muted : R.drawable.bg_pill_btn_primary));
            btnOpenDownload.setTextColor(active ? btnGrayText : Color.WHITE);
        }
        View bottomDivider = findViewById(R.id.drawerBottomDivider);
        if (bottomDivider != null) {
            bottomDivider.setBackgroundColor(ContextCompat.getColor(tc, R.color.line));
        }
        if (btnGlobalSettings != null) {
            btnGlobalSettings.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
        }
        if (globalSettingsIcon != null) globalSettingsIcon.setImageTintList(ColorStateList.valueOf(textMuted));
        if (globalSettingsTitle != null) globalSettingsTitle.setTextColor(textPrimary);
        if (globalSettingsBadge != null) globalSettingsBadge.setTextColor(blue);
        if (btnDrawerPlugins != null) {
            btnDrawerPlugins.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
        }
        if (drawerPluginsIcon != null) drawerPluginsIcon.setImageTintList(blueTint);
        if (drawerPluginsTitle != null) drawerPluginsTitle.setTextColor(textPrimary);
        if (drawerPluginsBadge != null) drawerPluginsBadge.setTextColor(blue);
        if (pluginOverlay != null) pluginOverlay.setBackgroundColor(bg);
        if (pluginHostBar != null) pluginHostBar.setBackgroundColor(railBg);
        if (pluginBarDivider != null) pluginBarDivider.setBackgroundColor(ContextCompat.getColor(tc, R.color.line));
        if (pluginHostTitle != null) pluginHostTitle.setTextColor(textPrimary);
        if (btnPluginFuel != null) {
            btnPluginFuel.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
            btnPluginFuel.setTextColor(btnGrayText);
        }
        if (btnPluginPeek != null) {
            btnPluginPeek.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
            btnPluginPeek.setTextColor(btnGrayText);
        }
        if (btnPluginClose != null) {
            btnPluginClose.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnPluginClose.setImageTintList(iconPrimaryTint);
        }
        if (btnReturnToPlugin != null) {
            btnReturnToPlugin.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_fab_muse));
        }
        if (iconReturnToPlugin != null) iconReturnToPlugin.setImageTintList(blueTint);
        if (textReturnToPlugin != null) textReturnToPlugin.setTextColor(fabText);
        dispatchPluginContextChanged();
        refreshGlobalSettingsBadgeUi();
        if (downloadDirCard != null) {
            downloadDirCard.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
        }
        if (downloadDirTitle != null) downloadDirTitle.setTextColor(textPrimary);
        if (downloadDirPath != null) downloadDirPath.setTextColor(textMuted);
        if (btnPickDownloadDir != null) {
            btnPickDownloadDir.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
            btnPickDownloadDir.setTextColor(btnGrayText);
        }
        if (btnResetDownloadDir != null) {
            btnResetDownloadDir.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
            btnResetDownloadDir.setTextColor(btnGrayText);
        }
        if (btnRailTasks != null) {
            btnRailTasks.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnRailTasks.setImageTintList(ColorStateList.valueOf(iconPrimary));
        }
        if (taskBoardSummary != null) taskBoardSummary.setTextColor(textMuted);
        if (btnClearAllTasks != null) {
            btnClearAllTasks.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
            btnClearAllTasks.setTextColor(btnGrayText);
        }
        if (taskBoardEmpty != null) taskBoardEmpty.setTextColor(textMuted);
        applySharedSpaceThemeUi(tc, textPrimary, textMuted, iconPrimary, btnGrayText);
        refreshTaskBoardVisibility();
        renderTaskBoard();
        renderSharedSpace(false);
        refreshUpdateCardUi();

        renderAccounts();
    }

    private CookieManager getCookieManagerForAccount(long accountId) {
        return getCookieManagerForAccount(accountId, false);
    }

    /**
     * 按账号获取严格隔离的 CookieManager：
     * - MULTI_PROFILE 模式下绝不回退到共享 Default Profile（缺失时按 createIfMissing 返回 null 或显式创建）；
     * - PROCESS_DIRECTORY 模式下仅允许当前进程已绑定账号访问 CookieManager，杜绝跨号读取或写入。
     */
    private CookieManager getCookieManagerForAccount(long accountId, boolean createIfMissing) {
        if (multiProfileSupported && profileStore != null) {
            try {
                String name = profileName(accountId);
                Profile p = createIfMissing
                        ? profileStore.getOrCreateProfile(name)
                        : profileStore.getProfile(name);
                if (p != null && name.equals(p.getName())) {
                    return p.getCookieManager();
                }
            } catch (Exception ignored) {
            }
            return null;
        }
        if (isolationManager != null && !isolationManager.isMultiProfileActive()) {
            if (!isolationManager.isAccountAllowedInCurrentProcess(accountId)) {
                return null;
            }
        }
        try {
            return CookieManager.getInstance();
        } catch (Exception ignored) {
            return null;
        }
    }

    private void flushAccountCookies(long accountId) {
        try {
            CookieManager cm = getCookieManagerForAccount(accountId, false);
            if (cm != null) cm.flush();
        } catch (Exception ignored) {
        }
    }

    /**
     * 在 WebView 实例化后立即绑定独立 Profile 并做运行时强校验：
     * 若校验失败，永久按当前 WebView 包记录绑定失败（绝不被静态 feature flag 覆盖），
     * 并立即转入独立目录进程隔离重启进入干净的 acct_<id> 目录。
     */
    private boolean bindWebViewProfileOrDegrade(WebView view, String expectedName, long accountId) {
        if (!multiProfileSupported) return true;
        try {
            if (profileStore != null) {
                profileStore.getOrCreateProfile(expectedName);
            }
            WebViewCompat.setProfile(view, expectedName);
            Profile bound = WebViewCompat.getProfile(view);
            if (bound != null && expectedName.equals(bound.getName())) {
                return true;
            }
            Log.w("MuseIsolation", "WebView profile verification mismatch: expected=" + expectedName
                    + " actual=" + (bound != null ? bound.getName() : "null"));
        } catch (Exception e) {
            Log.w("MuseIsolation", "WebView setProfile failed for " + expectedName + ": " + e.getMessage());
        }
        if (isolationManager != null) {
            long fgId = store != null && store.getCurrentId() > 0L ? store.getCurrentId() : accountId;
            WebViewIsolationManager.Mode nextMode = isolationManager.recordProfileBindingFailure(fgId);
            multiProfileSupported = false;
            profileStore = null;
            refreshIsolationFootnoteUi();
            if (nextMode == WebViewIsolationManager.Mode.PROCESS_DIRECTORY && accountId > 0L) {
                toast(getString(R.string.toast_isolation_switched_process));
                // 默认目录已被标记退役，直接通过受控重启为目标账号绑定独立目录 acct_<id>
                performProcessAccountSwitch(accountId, null, false, 1);
            } else {
                toast(getString(R.string.toast_profile_create_failed, expectedName));
                mainHandler.post(this::showWebViewCompatDialog);
            }
        } else {
            toast(getString(R.string.toast_profile_create_failed, expectedName));
        }
        return false;
    }

    private void syncThemeCookie(long accountId) {
        try {
            CookieManager cm = getCookieManagerForAccount(accountId);
            if (cm == null) return;
            String existing = cm.getCookie(START_URL);
            cm.setCookie(START_URL, ThemeCookieHelper.buildClearHostThemeCookieHeader());
            cm.setCookie(START_URL, ThemeCookieHelper.buildThemeCookieHeader(existing, darkTheme));
            cm.flush();
        } catch (Exception ignored) {
        }
    }

    private void syncThemeToAllWebViews() {
        Configuration cfg = nightModeConfiguration();
        int chatBg = ContextCompat.getColor(themedContext(), R.color.chat_bg);
        String js = ThemeCookieHelper.buildDomThemeSyncScript(darkTheme);
        // 仅同步当前存活 WebView 的 Cookie 与 DOM（休眠账号打开时会自动同步主题 Cookie，免主线程全量刷盘）
        for (Map.Entry<Long, WebView> entry : webViews.snapshot().entrySet()) {
            syncThemeCookie(entry.getKey());
            WebView wv = entry.getValue();
            if (wv == null) continue;
            wv.setBackgroundColor(chatBg);
            try {
                wv.dispatchConfigurationChanged(cfg);
            } catch (Exception ignored) {
            }
            String url = wv.getUrl();
            if (url == null || MuseUrlHelper.isMusePage(url)) {
                wv.evaluateJavascript(js, null);
            }
        }
    }

    // ---------- 外部页面悬浮返回 Muse 按钮 ----------

    private void setupBackToMuseButton() {
        if (btnBackToMuse == null) return;
        final int touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        btnBackToMuse.setOnClickListener(v -> returnToMuse());
        btnBackToMuse.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    fabDownRawX = event.getRawX();
                    fabDownRawY = event.getRawY();
                    fabStartTransX = v.getTranslationX();
                    fabStartTransY = v.getTranslationY();
                    fabDragging = false;
                    v.setPressed(true);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = event.getRawX() - fabDownRawX;
                    float dy = event.getRawY() - fabDownRawY;
                    if (!fabDragging && Math.hypot(dx, dy) > touchSlop) {
                        fabDragging = true;
                        v.setPressed(false);
                    }
                    if (fabDragging && mainContentArea != null) {
                        float nextX = fabStartTransX + dx;
                        float nextY = fabStartTransY + dy;
                        int margin = dp(8);
                        float minTransX = -(v.getLeft() - margin);
                        float maxTransX = (mainContentArea.getWidth() - v.getRight()) - margin;
                        float minTransY = -(v.getTop() - margin);
                        float maxTransY = (mainContentArea.getHeight() - v.getBottom()) - margin;
                        if (minTransX > maxTransX) {
                            float tmp = minTransX;
                            minTransX = maxTransX;
                            maxTransX = tmp;
                        }
                        if (minTransY > maxTransY) {
                            float tmp = minTransY;
                            minTransY = maxTransY;
                            maxTransY = tmp;
                        }
                        v.setTranslationX(Math.max(minTransX, Math.min(maxTransX, nextX)));
                        v.setTranslationY(Math.max(minTransY, Math.min(maxTransY, nextY)));
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    v.setPressed(false);
                    if (!fabDragging) {
                        v.performClick();
                    }
                    fabDragging = false;
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    v.setPressed(false);
                    fabDragging = false;
                    return true;
                default:
                    return false;
            }
        });
    }

    private void updateBackToMuseButton() {
        if (btnBackToMuse == null) return;
        String url = currentWebView != null ? currentWebView.getUrl() : null;
        boolean show = currentWebView != null
                && !store.all().isEmpty()
                && MuseUrlHelper.isExternalPage(url);
        btnBackToMuse.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void returnToMuse() {
        if (currentWebView == null) return;
        long curId = store.getCurrentId();
        if (curId >= 0) webErrored.put((int) curId, false);
        hideErrorOverlay();

        WebBackForwardList list = currentWebView.copyBackForwardList();
        int step = 0;
        if (list != null && list.getSize() > 0) {
            List<String> urls = new ArrayList<>(list.getSize());
            for (int i = 0; i < list.getSize(); i++) {
                WebHistoryItem item = list.getItemAtIndex(i);
                urls.add(item != null ? item.getUrl() : null);
            }
            step = MuseUrlHelper.findLastMuseHistoryStep(urls, list.getCurrentIndex());
        }
        if (step < 0 && currentWebView.canGoBackOrForward(step)) {
            currentWebView.goBackOrForward(step);
        } else {
            currentWebView.loadUrl(START_URL);
        }
        btnBackToMuse.setVisibility(View.GONE);
    }

    // ---------- 全屏模式 ----------

    private void enterFullscreen() {
        if (fullscreen) return;
        fullscreen = true;
        store.setFullscreen(true);
        rail.setVisibility(View.GONE);
        if (bottomBarRow != null) bottomBarRow.setVisibility(View.GONE);
        else if (bottomAccountBar != null) bottomAccountBar.setVisibility(View.GONE);
        edgeSwipe.setVisibility(View.VISIBLE);
        if (btnExitFullscreen != null) btnExitFullscreen.setVisibility(View.VISIBLE);
        // 锁定抽屉，避免左缘手势先被抽屉拦截
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);
        drawerLayout.closeDrawer(drawerContent);
    }

    private void exitFullscreen() {
        if (!fullscreen) return;
        fullscreen = false;
        store.setFullscreen(false);
        rail.setVisibility(View.GONE);
        if (bottomBarRow != null) bottomBarRow.setVisibility(View.VISIBLE);
        else if (bottomAccountBar != null) bottomAccountBar.setVisibility(View.VISIBLE);
        edgeSwipe.setVisibility(View.GONE);
        if (btnExitFullscreen != null) btnExitFullscreen.setVisibility(View.GONE);
        // fork 无侧栏抽屉手势：退出全屏仍锁定抽屉（仅任务/共享面板程序化打开）
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED, drawerContent);
    }

    // ---------- WebView（每账号独立实例） ----------

    private WebView getOrCreateWebView(final Account a) {
        return getOrCreateWebView(a, START_URL, false);
    }

    private WebView getOrCreateWebView(final Account a, final String initialUrl, final boolean forceProxyReset) {
        // 硬不变量（含缓存命中前检查）：非 MULTI_PROFILE 模式下，绝不允许未获授权账号访问/创建 WebView
        if (isolationManager != null && !isolationManager.isMultiProfileActive()
                && !isolationManager.isAccountAllowedInCurrentProcess(a.id)) {
            Log.w("MuseIsolation", "blocked cross-account WebView access: acct="
                    + a.id + " mode=" + isolationManager.getMode()
                    + " activeSuffix=" + isolationManager.getActiveProcessSuffix());
            return null;
        }
        WebView wv = webViews.get(a.id);
        if (wv != null) return wv;

        wv = new ChatSelectionWebView(this, (view, action, text, url) ->
                onChatSelection(a.id, view, action, text, url));
        // 关键顺序：Profile 必须在 getSettings / setWebViewClient / addJavascriptInterface 之前立即绑定并校验
        if (multiProfileSupported) {
            if (!bindWebViewProfileOrDegrade(wv, profileName(a.id), a.id)) {
                wv.destroy();
                return null;
            }
        }
        wv.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        wv.setBackgroundColor(ContextCompat.getColor(themedContext(), R.color.chat_bg));

        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        // 支持 window.open / target="_blank"（空间与外链打开依赖）
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        // 允许语音通话与空间媒体直接播放，不被自动播放策略拦截
        s.setMediaPlaybackRequiresUserGesture(false);
        // muse.ai 原生支持日夜主题，禁用算法强行反色避免画面发灰/失真
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(s, false);
        }
        // 去掉 WebView 标识（; wv / Version/4.0），否则 muse.ai 会把页面重定向到 Play 商店
        String ua = s.getUserAgentString();
        if (ua != null) {
            String chromeUa = ua.replace("; wv", "");
            chromeUa = chromeUa.replaceAll("\\s*Version/[\\d.]+", "");
            s.setUserAgentString(chromeUa);
        }

        wv.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                beginApprovalLoad(a.id, view, url);
                if (view == currentWebView) invalidateSharedTarget();
                if (webErrored.get((int) a.id, false)) {
                    // 新一次加载开始：清错误标记，失败会由 onReceivedError 重新置位
                    webErrored.put((int) a.id, false);
                }
                if (url != null && MuseUrlHelper.isMusePage(url)) {
                    view.evaluateJavascript(MergedPoolBridgeHelper.buildUsageProbeScript(a.id), null);
                    if (mergedPools != null && !MuseUrlHelper.isAuthOrLoginPage(url)
                            && mergedPools.findPoolForAccount(a.id) != null) {
                        view.evaluateJavascript(MergedPoolBridgeHelper.buildEarlyNetworkSpyScript(), null);
                    }
                }
                if (a.id == store.getCurrentId()) {
                    updateBackToMuseButton();
                }
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                super.doUpdateVisitedHistory(view, url, isReload);
                if (view == currentWebView) invalidateSharedTarget();
                onWebViewPoolUrlChanged(a.id, url);
                if (a.id == store.getCurrentId()) {
                    updateBackToMuseButton();
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                // 错误页也会走到这里：靠 webErrored 区分，成功才清启动期标记
                StartupReloadPolicy startupPolicy = startupReloadPolicies.get(view);
                if (startupPolicy != null && startupPolicy.onPageFinished(
                        url, webErrored.get((int) a.id, false))) {
                    startupReloadPolicies.remove(view);
                }
                endApprovalLoad(view);
                webLoaded.put((int) a.id, true);
                syncApprovalService();
                Long st = loadStartAt.get((int) a.id);
                if (st != null) {
                    Log.i("MusePerf", "load end id=" + a.id + " cost="
                            + (SystemClock.uptimeMillis() - st) + "ms errored="
                            + webErrored.get((int) a.id, false));
                    loadStartAt.remove((int) a.id);
                }
                if (MuseUrlHelper.isMusePage(url)) {
                    view.evaluateJavascript(ThemeCookieHelper.buildDomThemeSyncScript(darkTheme), null);
                    if (approvalSession != null && approvalSession.museProvider != null) {
                        approvalSession.museProvider.invalidateCookieCache(a.id);
                    }
                    appliedApprovalPolicies.remove(view);
                    boolean isAuthPage = MuseUrlHelper.isAuthOrLoginPage(url);
                    if (!isAuthPage) {
                        reconcileMuseNativeAccounts();
                        syncAutoApprove(a.id, view);
                        if (view == currentWebView) refreshApprovalSelection(globalSettingsDialog);
                        if (needsTaskProbe()) {
                            view.evaluateJavascript(TaskProbeHelper.buildStartScript(), null);
                        }
                        if (systemNotificationsEnabled) {
                            view.evaluateJavascript(NotificationProbeHelper.buildStartScript(), null);
                        }
                        onWebViewPoolPageFinished(view, a.id, url);
                    }
                    // 未读探针 fork 独有；通知探针/池桥接已由上方 !isAuthPage 分支统一注入，不重复
                    view.evaluateJavascript(UnreadProbeHelper.buildProbeScript(), null);
                    if (pendingNetProvisionAccountId == a.id && pendingNetProvisionAction != null) {
                        Runnable act = pendingNetProvisionAction;
                        pendingNetProvisionAccountId = -1L;
                        pendingNetProvisionAction = null;
                        view.postDelayed(() -> {
                            if (!isFinishing() && !isDestroyed()) act.run();
                        }, 1400L);
                    }
                    List<Runnable> readyCbs = pendingNetReadyCallbacks.remove(a.id);
                    if (readyCbs != null && !readyCbs.isEmpty()) {
                        view.postDelayed(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            for (Runnable cb : readyCbs) {
                                if (cb != null) cb.run();
                            }
                        }, 1400L);
                    }
                    if (activeNetProvision != null
                            && "WORKER_ACCEPT".equals(activeNetProvision.phase)
                            && activeNetProvision.inviteUrlLoadAttempted
                            && activeNetProvision.currentWorkerId() == a.id) {
                        // /peer/accept#pc1... 会由前端重定向到 /connections，每次跳转完成都幂等补注接受页脚本，防止脚本被重定向冲掉
                        final NetworkProvisionSession sess = activeNetProvision;
                        view.postDelayed(() -> {
                            if (!isFinishing() && !isDestroyed()
                                    && activeNetProvision == sess
                                    && "WORKER_ACCEPT".equals(sess.phase)
                                    && sess.currentWorkerId() == a.id
                                    && webViews.get(a.id) == view) {
                                syncAutoApprove(a.id, view);
                                view.evaluateJavascript(
                                        MuseNetworkPoolHelper.buildWorkerAcceptPageScript(
                                                sess.runToken, sess.poolId, a.id, sess.currentInviteUrl, sess.hubHandle), null);
                            }
                        }, 1100L);
                    }
                    if ((mergedPools == null || mergedPools.findPoolForAccount(a.id) == null)
                            && !MuseUrlHelper.isAuthOrLoginPage(url)) {
                        view.postDelayed(() -> {
                            if (!isFinishing() && !isDestroyed() && webViews.get(a.id) == view
                                    && !MuseUrlHelper.isAuthOrLoginPage(view.getUrl())) {
                                view.evaluateJavascript(
                                        AccountProfileSyncHelper.buildStandaloneQuotaProbeScript(store.getSubscriptionActionId()), null);
                            }
                        }, 1400L);
                    }
                    if (pendingProfileSyncAccountId == a.id) {
                        pendingProfileSyncAccountId = -1L;
                        view.postDelayed(() -> executeOnlineProfileSyncOnWebView(view, a.id), 900L);
                    }
                    if ((activePlugin != null && a.id == activeFuelAccountId && !isPluginUsingDemoFuel())
                            || textChannelRouter.isProtected(a.id)) {
                        view.evaluateJavascript(MuseFuelHelper.buildFuelBridgeScript(), null);
                    }
                }
                if (MuseUrlHelper.isMusePage(url) || MuseUrlHelper.isAuthOrLoginPage(url)) {
                    flushAccountCookies(a.id);
                }
                view.evaluateJavascript(MediaDownloadHelper.buildRevokeObjectUrlGuardScript(), null);
                if (a.id == preloadAccountId && a.id != store.getCurrentId()) {
                    finishPreload(a.id);
                }
                if (a.id != store.getCurrentId()) return;
                scheduleAccountPreload(2500L);
                if (webErrored.get((int) a.id, false)) {
                    showErrorOverlay(null); // 错误页已渲染，保持遮罩等用户重试
                } else {
                    hideErrorOverlay();
                }
                updateBackToMuseButton();
                long elapsed = SystemClock.uptimeMillis() - splashShownAt;
                webContainer.postDelayed(hideSplashRunnable,
                        Math.max(0, MIN_SPLASH_MS - elapsed));
                if (MuseUrlHelper.isMusePage(url)) {
                    refreshLogged(false);
                }
                confirmPendingTaskOpen(view, a.id, url);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        WebResourceError error) {
                if (!request.isForMainFrame()) return;
                webErrored.put((int) a.id, true);
                StartupReloadPolicy startupPolicy = startupReloadPolicies.get(view);
                if (startupPolicy != null) startupPolicy.onMainFrameError();
                if (view == currentWebView) invalidateSharedTarget();
                clearPendingTaskOpen(view, a.id);
                Log.i("MusePerf", "load error id=" + a.id
                        + " desc=" + error.getDescription());
                AppLog.log("WebView", "main frame error account=" + a.id
                        + " code=" + error.getErrorCode()
                        + " host=" + (request.getUrl() != null ? request.getUrl().getHost() : "?")
                        + " desc=" + error.getDescription());
                if (a.id == store.getCurrentId()) {
                    showErrorOverlay(error.getDescription() != null
                            ? error.getDescription().toString() : null);
                    updateBackToMuseButton();
                }
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request,
                                            WebResourceResponse response) {
                if (!request.isForMainFrame()) return;
                webErrored.put((int) a.id, true);
                if (view == currentWebView) invalidateSharedTarget();
                clearPendingTaskOpen(view, a.id);
                if (a.id == store.getCurrentId()) {
                    showErrorOverlay(getString(R.string.toast_task_target_unavailable));
                }
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                clearPendingTaskOpen(view, a.id);
                // M2: 渲染进程崩溃时销毁并重建该账号的 WebView，返回 true 拦截，避免拖垮整个应用。
                // 账号的 Profile 数据不受影响，重建后仍是同一隔离环境（登录态保留）。
                Long crashedId = null;
                for (Map.Entry<Long, WebView> en : webViews.snapshot().entrySet()) {
                    if (en.getValue() == view) {
                        crashedId = en.getKey();
                        break;
                    }
                }
                webViews.remove(crashedId != null ? crashedId : -1L);
                if (crashedId != null) webLoaded.remove(crashedId.intValue());
                boolean wasCurrent = crashedId != null
                        && crashedId.longValue() == store.getCurrentId();
                // Defer reconciliation across the synchronous remove/replace pair.
                destroyWebView(view, wasCurrent);
                if (wasCurrent) {
                    currentWebView = null;
                    try {
                        Account ca = store.findById(crashedId);
                        WebView nv = ca != null ? getOrCreateWebView(ca) : null;
                        if (nv != null) {
                            nv.setVisibility(View.VISIBLE);
                            currentWebView = nv;
                        }
                    } finally {
                        syncApprovalService();
                    }
                    updateBackToMuseButton();
                }
                if (crashedId != null) {
                    Log.i("MuseWebview", "renderer gone, id=" + crashedId + " rebuilt=" + wasCurrent);
                    toast(getString(R.string.toast_webview_recovered));
                }
                return true;
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                WebResourceResponse handoffResp = tryServeVirtualHandoffMedia(a.id, request);
                if (handoffResp != null) return handoffResp;
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public void onReceivedHttpAuthRequest(WebView view, HttpAuthHandler handler,
                                                  String host, String realm) {
                // 代理 407 挑战兜底：本地转发层未启用时用账号代理中的账密应答
                Account latest = store != null ? store.findById(a.id) : a;
                String[] creds = ProxyHelper.parseCredentials(latest != null ? latest.currentProxy() : a.currentProxy());
                if (creds != null) {
                    handler.proceed(creds[0], creds[1]);
                } else {
                    handler.cancel();
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request != null ? request.getUrl() : null;
                if (u == null) return false;
                // 放行 http/https 以及 about/blob/data/javascript（空间 iframe 与前端路由依赖）
                if (MuseUrlHelper.isWebViewInternalScheme(u.getScheme())) return false;
                if (!request.isForMainFrame()) return true;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));
                } catch (Exception ignored) {
                }
                return true;
            }
        });

        wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                return handleShowFileChooser(callback, params, view, a.id);
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog,
                                          boolean isUserGesture, Message resultMsg) {
                return handleCreateWindow(view, a.id, resultMsg);
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                runOnUiThread(() -> handleWebPermissionRequest(request));
            }

            @Override
            public void onPermissionRequestCanceled(PermissionRequest request) {
                runOnUiThread(() -> {
                    if (pendingPermissionRequest == request) {
                        pendingPermissionRequest = null;
                        pendingPermissionResources = null;
                    }
                });
            }

            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (a.id == store.getCurrentId()) {
                    updatePageLoadProgress(newProgress);
                }
            }

            @Override
            public void onReceivedTitle(WebView view, String title) {
                super.onReceivedTitle(view, title);
                int curUnread = NotificationProbeHelper.parseTitleUnreadCount(title);
                Integer prev = lastTitleUnreadByAccount.put(a.id, curUnread);
                if (prev != null && curUnread > prev && systemNotificationsEnabled) {
                    maybeNotifyUnreadFromTitle(a.id, curUnread, view != null ? view.getUrl() : "");
                }
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                enterCustomFullscreenVideo(view, callback);
            }

            @Override
            public void onHideCustomView() {
                exitCustomFullscreenVideo();
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage consoleMessage) {
                if (BuildConfig.DEBUG && consoleMessage != null) {
                    Log.d("MuseConsole", consoleMessage.messageLevel() + ": "
                            + consoleMessage.message() + " (" + consoleMessage.sourceId()
                            + ":" + consoleMessage.lineNumber() + ")");
                }
                return super.onConsoleMessage(consoleMessage);
            }
        });

        wv.addJavascriptInterface(new MuseDownloadBridge(), "MuseDownload");
        wv.addJavascriptInterface(new MuseTaskBridge(a.id), "MuseTask");
        wv.addJavascriptInterface(new MuseNotifyBridge(a.id), "MuseNotify");
        wv.addJavascriptInterface(new MusePoolBridge(a.id), "MusePool");
        wv.addJavascriptInterface(new MuseFuelNativeBridge(a.id), "MuseFuelNative");
        wv.addJavascriptInterface(new MuseUnreadBridge(a.id), "MuseUnread");
        final WebView downloadWebView = wv;
        wv.setDownloadListener((url, userAgent, contentDisposition, mimeType, length) ->
                handleWebDownload(downloadWebView, a.id, url, userAgent, contentDisposition, mimeType));
        wv.setOnLongClickListener(v -> handleWebLongClick(downloadWebView, a.id));

        // 允许第三方 Cookie（muse.ai 空间 iframe 托管在 *.metaaiusercontent.com，默认禁用三方 Cookie 会导致空间打不开）
        try {
            CookieManager cm = getCookieManagerForAccount(a.id, true);
            if (cm != null) {
                cm.setAcceptCookie(true);
                cm.setAcceptThirdPartyCookies(wv, true);
            }
        } catch (Exception ignored) {
        }
        syncThemeCookie(a.id);

        final String targetUrl = (initialUrl != null && !initialUrl.trim().isEmpty())
                ? initialUrl.trim() : START_URL;
        if (forceProxyReset) ProxyHelper.resetActiveConnections();
        applyProxyForAccount(a.id, a.currentProxy());
        // apply 只 ensureAsync 后台起核心就立即返回本机口：记下这次首次
        // 加载开始时核心是否就绪，未就绪且没成功加载的在核心就绪时自动
        // 重载一次（reloadStartupPendingWebViews），不再白屏等用户重试。
        boolean needsCore = !proxyAutoStartSuppressed && effectiveProxyNeedsCore(a.currentProxy());
        // 1.8.2 根因：旧代码传 isRunning()（spawn 即 true），半就绪时
        // pending=false，就绪回调什么都不做，页面超时后无人重载。
        // 不另加「启动期错误自动重试」：未就绪时报错 pending 本就保留，
        // 就绪重载一次已覆盖；再加一条只会和它抢、还可能盖用户导航。
        boolean coreReady = ProxyCore.isReady(effectiveProxyLinkTrimmed(a.currentProxy()));
        StartupReloadPolicy startupPolicy =
                new StartupReloadPolicy(targetUrl, needsCore, coreReady);
        startupReloadPolicies.put(wv, startupPolicy);
        AppLog.log("WebView", "startup policy id=" + a.id + " needsCore=" + needsCore
                + " coreReady=" + coreReady + " pending=" + startupPolicy.isPending()
                + " suppressed=" + proxyAutoStartSuppressed);
        // 上游 L3 审批加载登记；CloudBrowserCompat.install/addView/webViews.put 在下方尾部已有，不重复
        beginApprovalLoad(a.id, wv, targetUrl);
        loadStartAt.put((int) a.id, SystemClock.uptimeMillis());
        Log.i("MusePerf", "load start id=" + a.id);
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(wv,
                        MergedPoolBridgeHelper.buildUsageProbeScript(a.id),
                        Collections.singleton("https://muse.ai"));
            }
        } catch (Exception ignored) {
        }
        CloudBrowserCompat.install(wv);
        wv.loadUrl(targetUrl);
        webContainer.addView(wv);
        webViews.put(a.id, wv);
        return wv;
    }

    /**
     * 捕获 window.open / target="_blank"（空间与外链打开）：
     * 使用绑定同一账号 Profile 的临时桥接 WebView 获取目标 URL 后在当前 WebView 打开，
     * 既不丢隔离态，也不会让 window.open 静默失效。
     */
    private boolean handleCreateWindow(final WebView parentView, long accountId, Message resultMsg) {
        if (resultMsg == null || !(resultMsg.obj instanceof WebView.WebViewTransport)) {
            return false;
        }
        final WebView child = new WebView(this);
        if (multiProfileSupported) {
            if (!bindWebViewProfileOrDegrade(child, profileName(accountId), accountId)) {
                child.destroy();
                return false;
            }
        }
        WebSettings cs = child.getSettings();
        cs.setJavaScriptEnabled(true);
        try {
            CookieManager cm = getCookieManagerForAccount(accountId, true);
            if (cm != null) {
                cm.setAcceptCookie(true);
                cm.setAcceptThirdPartyCookies(child, true);
            }
        } catch (Exception ignored) {
        }
        transientPopups.add(child);
        final boolean[] routed = {false};
        final Runnable cleanup = () -> destroyTransientPopup(child);
        mainHandler.postDelayed(cleanup, POPUP_BRIDGE_TIMEOUT_MS);

        final java.util.function.Consumer<Uri> routeTarget = uri -> {
            if (routed[0] || uri == null) return;
            String scheme = uri.getScheme();
            String urlStr = uri.toString();
            if ("about".equalsIgnoreCase(scheme) || urlStr.isEmpty()) return;
            routed[0] = true;
            mainHandler.removeCallbacks(cleanup);
            child.stopLoading();
            if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                parentView.loadUrl(urlStr);
            } else if (!MuseUrlHelper.isWebViewInternalScheme(scheme)) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (Exception ignored) {
                }
            }
            mainHandler.post(cleanup);
        };

        child.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                WebResourceResponse handoffResp = tryServeVirtualHandoffMedia(accountId, request);
                if (handoffResp != null) return handoffResp;
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request != null ? request.getUrl() : null;
                if (u != null) {
                    routeTarget.accept(u);
                    return true;
                }
                return false;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (url != null && !url.isEmpty() && !"about:blank".equals(url)) {
                    routeTarget.accept(Uri.parse(url));
                }
            }
        });

        ((WebView.WebViewTransport) resultMsg.obj).setWebView(child);
        resultMsg.sendToTarget();
        return true;
    }

    private void destroyTransientPopup(WebView popup) {
        if (popup == null) return;
        if (transientPopups.remove(popup)) {
            try {
                popup.stopLoading();
                popup.destroy();
            } catch (Exception ignored) {
            }
        }
    }

    // ---------- 附件上传（修复 + 号上传失败） ----------

    private boolean handleShowFileChooser(ValueCallback<Uri[]> callback,
                                          WebChromeClient.FileChooserParams params,
                                          WebView sourceView, long sourceAccountId) {
        if (chooserTarget != null || sourceView != currentWebView || store.getCurrentId() != sourceAccountId
                || isFinishing() || isDestroyed()) {
            callback.onReceiveValue(null);
            return true;
        }
        clearPendingCameraCapture();
        SharedHandoff.Target target = sharedTarget(sourceView, sourceAccountId);
        long now = SystemClock.elapsedRealtime();
        if (pendingManualFeed.waiting()) {
            if (expirePendingHandoff(now)) {
                callback.onReceiveValue(null);
                return true;
            }
            SharedHandoff request = pendingManualFeed.take(now, target);
            if (request == null || !matchesSharedTarget(request.target)) {
                restorePendingHandoffDraft(request == null ? pendingManualFeed.clear() : request);
                callback.onReceiveValue(null);
                toast(getString(R.string.shared_feed_target_changed));
                return true;
            }
            chooserTarget = request.target;
            fileCallback = callback;
            if (!recordHandoffState(request.batchId, SharedSpaceStore.HandoffRecordState.PREPARING)) {
                cancelSharedChooser(request.target);
                return true;
            }
            prepareSharedFeed(request);
            return true;
        }
        chooserTarget = target;
        fileCallback = callback;
        long preparedDeadline = pendingSharedFeedExpiresAt;
        Uri armed = consumePendingSharedFeedUri();
        int sharedCount = sharedSpaceEnabled ? countBoundActiveSharedItemsSafe() : 0;
        if (sharedCount == 0 && armed == null) return launchSystemFilePicker(params);
        List<String> choices = new ArrayList<>();
        if (armed != null) choices.add(getString(R.string.shared_chooser_prepared, armed.getLastPathSegment()));
        if (sharedCount > 0) choices.add(getString(R.string.shared_chooser_from_space, sharedCount));
        choices.add(getString(R.string.shared_chooser_from_system));
        chooserDialog = new AlertDialog.Builder(this)
                .setTitle(R.string.shared_chooser_title)
                .setItems(choices.toArray(new String[0]), (d, which) -> {
                    if (chooserTarget != target) return;
                    if (!matchesPage(target)) {
                        cancelSharedChooser(target);
                        toast(getString(R.string.shared_feed_target_changed));
                    } else if (which == choices.size() - 1) {
                        launchSystemFilePicker(params);
                    } else if (armed != null && which == 0) {
                        if (SystemClock.elapsedRealtime() < preparedDeadline) {
                            finishChooser(target, new Uri[]{armed});
                            toast(getString(R.string.toast_shared_feed_done));
                        } else {
                            cancelSharedChooser(target);
                            toast(getString(R.string.shared_feed_expired));
                        }
                    } else {
                        showSharedSpacePickerForUpload(target);
                    }
                })
                .setNegativeButton(R.string.btn_cancel, (d, w) -> cancelSharedChooser(target))
                .setOnCancelListener(d -> cancelSharedChooser(target))
                .show();
        return true;
    }

    private void invalidateSharedTarget() {
        sharedTargetGeneration++;
        restorePendingHandoffDraft(pendingManualFeed.clear());
        clearPreparedFeed();
        cancelSharedChooser(chooserTarget);
    }

    private boolean matchesPage(SharedHandoff.Target target) {
        return target != null && !isFinishing() && !isDestroyed() && currentWebView != null && store != null
                && target.samePage(store.getCurrentId(), currentWebView.getUrl(), currentWebView, sharedTargetGeneration);
    }

    private void cancelSharedChooser(SharedHandoff.Target expected) {
        finishChooser(expected, null);
    }

    // Target identity owns the dialog, worker and callback, including a drawer review with no callback yet.
    private void finishChooser(SharedHandoff.Target expected, Uri[] result) {
        if (expected == null || chooserTarget != expected) return;
        ValueCallback<Uri[]> callback = fileCallback;
        String batchId = preparingHandoffId;
        preparingHandoffId = null;
        chooserTarget = null;
        fileCallback = null;
        activeFileRequest = -1;
        clearPendingCameraCapture();
        if (handoffWork != null) handoffWork.cancel(true);
        handoffWork = null;
        if (chooserDialog != null) chooserDialog.dismiss();
        chooserDialog = null;
        if (result == null && batchId != null) recordHandoffState(batchId, SharedSpaceStore.HandoffRecordState.DRAFT);
        if (callback != null) callback.onReceiveValue(result);
    }

    private boolean launchSystemFilePicker(WebChromeClient.FileChooserParams params) {
        if (!matchesPage(chooserTarget)) {
            cancelSharedChooser(chooserTarget);
            return true;
        }
        // An old activity result must never complete a newer WebView request.
        activeFileRequest = nextFileRequest++;
        if (nextFileRequest > LAST_FILE_REQUEST) nextFileRequest = FIRST_FILE_REQUEST;
        Uri cameraUri = null;
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            cameraUri = createCameraOutputUri();
        }
        Intent intent = FileChooserHelper.buildPickerIntent(
                params, cameraUri, getString(R.string.chooser_pick_file));
        try {
            startActivityForResult(intent, activeFileRequest);
        } catch (Exception primaryErr) {
            clearPendingCameraCapture();
            try {
                startActivityForResult(FileChooserHelper.buildFallbackDocumentIntent(params), activeFileRequest);
            } catch (Exception fallbackErr) {
                cancelSharedChooser(chooserTarget);
                toast(getString(R.string.toast_no_filechooser));
            }
        }
        return true;
    }

    private Uri createCameraOutputUri() {
        try {
            File dir = new File(getCacheDir(), "captures");
            if (!dir.exists() && !dir.mkdirs()) return null;
            File file = File.createTempFile("muse_upload_", ".jpg", dir);
            pendingCameraFile = file;
            pendingCameraUri = FileProvider.getUriForFile(
                    this, BuildConfig.APPLICATION_ID + ".fileprovider", file);
            return pendingCameraUri;
        } catch (IOException | IllegalArgumentException e) {
            clearPendingCameraCapture();
            return null;
        }
    }

    private void clearPendingCameraCapture() {
        if (pendingCameraFile != null && pendingCameraFile.exists() && pendingCameraFile.length() == 0) {
            //noinspection ResultOfMethodCallIgnored
            pendingCameraFile.delete();
        }
        pendingCameraFile = null;
        pendingCameraUri = null;
    }

    // ---------- 网页麦克风 / 摄像头权限（启动器有权限即可直接放行） ----------

    private void handleWebPermissionRequest(PermissionRequest request) {
        if (request == null) return;
        String[] requested = request.getResources();
        if (requested == null || requested.length == 0) {
            request.deny();
            return;
        }
        List<String> supported = new ArrayList<>();
        for (String res : requested) {
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)
                    || PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)
                    || PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID.equals(res)) {
                supported.add(res);
            }
        }
        if (supported.isEmpty()) {
            request.deny();
            return;
        }
        final String[] grantCandidates = supported.toArray(new String[0]);
        String origin = request.getOrigin() != null ? request.getOrigin().toString() : null;

        if (MuseUrlHelper.isTrustedWebPermissionOrigin(origin)) {
            grantOrRequestAndroidPermissions(request, grantCandidates);
            return;
        }

        // 非 Muse 的第三方网页需要用户确认一次
        boolean wantsAudio = supported.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE);
        boolean wantsVideo = supported.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE);
        if (!wantsAudio && !wantsVideo) {
            request.grant(grantCandidates);
            return;
        }
        int msgRes = wantsAudio && wantsVideo ? R.string.perm_dialog_msg_both
                : wantsAudio ? R.string.perm_dialog_msg_mic : R.string.perm_dialog_msg_cam;
        new AlertDialog.Builder(this)
                .setTitle(R.string.perm_dialog_title)
                .setMessage(getString(msgRes, MuseUrlHelper.displayHost(origin)))
                .setPositiveButton(R.string.btn_allow,
                        (d, w) -> grantOrRequestAndroidPermissions(request, grantCandidates))
                .setNegativeButton(R.string.btn_deny, (d, w) -> request.deny())
                .setOnCancelListener(d -> request.deny())
                .show();
    }

    private void grantOrRequestAndroidPermissions(PermissionRequest request, String[] resources) {
        List<String> missingAndroidPerms = new ArrayList<>();
        for (String res : resources) {
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)
                    && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                missingAndroidPerms.add(Manifest.permission.RECORD_AUDIO);
            } else if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)
                    && ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                    != PackageManager.PERMISSION_GRANTED) {
                missingAndroidPerms.add(Manifest.permission.CAMERA);
            }
        }
        if (missingAndroidPerms.isEmpty()) {
            try {
                request.grant(resources);
            } catch (Exception ignored) {
            }
            return;
        }
        if (pendingPermissionRequest != null) {
            try {
                pendingPermissionRequest.deny();
            } catch (Exception ignored) {
            }
        }
        pendingPermissionRequest = request;
        pendingPermissionResources = resources;
        ActivityCompat.requestPermissions(this,
                missingAndroidPerms.toArray(new String[0]), REQ_WEB_PERMISSION);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        if (requestCode == REQ_APPROVAL_NOTIFICATION) {
            // Foreground service visibility is independent of message and task notifications.
            if (autoApproveLevel != AutoApproveHelper.LEVEL_FULL_BACKGROUND) return;
            if (MuseNotificationManager.areSystemNotificationsEnabled(this)) {
                approvalService.refreshNotification();
            } else {
                toast(getString(R.string.approval_notification_hidden));
            }
            return;
        }
        if (requestCode == REQ_POST_NOTIFICATIONS) {
            Runnable refresh = pendingRefreshNotifyCard;
            pendingRefreshNotifyCard = null;
            if (MuseNotificationManager.areSystemNotificationsEnabled(this)) {
                setSystemNotificationsEnabled(true);
            } else {
                showNotificationPermissionSettingsDialog();
            }
            if (refresh != null) refresh.run();
            return;
        }
        if (requestCode == REQ_PLUGIN_MIC) {
            String lang = pendingPluginSttLang;
            pendingPluginSttLang = null;
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED) {
                if (activePluginVoice != null && lang != null) {
                    activePluginVoice.startStt(lang);
                }
            } else {
                toast(getString(R.string.toast_mic_denied));
                dispatchPluginSttEvent("sttError", "", "ERROR_PERMISSIONS");
                dispatchPluginSttEvent("sttEnd", "", "");
            }
            return;
        }
        if (requestCode == REQ_WEB_PERMISSION && pendingPermissionRequest != null) {
            PermissionRequest req = pendingPermissionRequest;
            String[] candidates = pendingPermissionResources;
            pendingPermissionRequest = null;
            pendingPermissionResources = null;

            List<String> granted = new ArrayList<>();
            boolean wantedAudio = false;
            if (candidates != null) {
                for (String res : candidates) {
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)) {
                        wantedAudio = true;
                        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                                == PackageManager.PERMISSION_GRANTED) {
                            granted.add(res);
                        }
                    } else if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)) {
                        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                                == PackageManager.PERMISSION_GRANTED) {
                            granted.add(res);
                        }
                    } else {
                        granted.add(res);
                    }
                }
            }
            try {
                if (!granted.isEmpty()) {
                    req.grant(granted.toArray(new String[0]));
                } else {
                    req.deny();
                    toast(getString(wantedAudio ? R.string.toast_mic_denied : R.string.toast_perm_denied));
                }
            } catch (Exception ignored) {
            }
            return;
        }
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    private void showErrorOverlay(String msg) {
        if (msg != null && !msg.isEmpty()) {
            lastErrorMsg = msg;
        }
        String effectiveMsg = (msg != null && !msg.isEmpty()) ? msg : lastErrorMsg;
        Account cur = store != null ? store.findById(store.getCurrentId()) : null;
        boolean hasCustomProxy = cur != null && !cur.currentProxy().trim().isEmpty();
        LocalProxyRelay.RelayFailure relayFailure = hasCustomProxy
                ? ProxyHelper.getRecentRelayFailure(15_000L) : null;

        if (relayFailure != null && relayFailure.kind == LocalProxyRelay.RelayFailure.Kind.AUTH_FAILED) {
            String hostPort = relayFailure.upstreamDisplay.isEmpty()
                    ? ProxyHelper.sanitizeForLog(cur.currentProxy()) : relayFailure.upstreamDisplay;
            errorMsg.setText(getString(R.string.error_proxy_auth_msg_fmt, hostPort));
            if (errorHint != null) errorHint.setText(R.string.error_proxy_auth_hint);
        } else if (relayFailure != null && relayFailure.kind == LocalProxyRelay.RelayFailure.Kind.CONNECT_FAILED) {
            String hostPort = relayFailure.upstreamDisplay.isEmpty()
                    ? ProxyHelper.sanitizeForLog(cur.currentProxy()) : relayFailure.upstreamDisplay;
            errorMsg.setText(getString(R.string.error_proxy_connect_msg_fmt, hostPort));
            if (errorHint != null) errorHint.setText(R.string.error_proxy_connect_hint);
        } else {
            if (effectiveMsg != null && !effectiveMsg.isEmpty()) {
                errorMsg.setText(effectiveMsg);
            } else {
                errorMsg.setText(R.string.error_generic);
            }
            if (errorHint != null) errorHint.setText(R.string.error_hint);
        }
        if (btnErrorConfig != null) {
            btnErrorConfig.setVisibility(cur != null ? View.VISIBLE : View.GONE);
        }
        if (btnErrorUseDirect != null) {
            btnErrorUseDirect.setVisibility(hasCustomProxy ? View.VISIBLE : View.GONE);
        }
        errorOverlay.setVisibility(View.VISIBLE);
    }

    private void hideErrorOverlay() {
        lastErrorMsg = null;
        errorOverlay.setVisibility(View.GONE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode >= FIRST_FILE_REQUEST && requestCode <= LAST_FILE_REQUEST) {
            if (requestCode != activeFileRequest || fileCallback == null) return;
            if (!matchesPage(chooserTarget)) {
                cancelSharedChooser(chooserTarget);
                return;
            }
            boolean cameraReady = pendingCameraFile != null
                    && pendingCameraFile.exists()
                    && pendingCameraFile.length() > 0;
            Uri[] results = FileChooserHelper.extractUris(
                    resultCode, data, pendingCameraUri, cameraReady);
            finishChooser(chooserTarget, results);
            return;
        }
        if (requestCode == REQ_CONFIG && resultCode == RESULT_OK && store != null) {
            store.reload();
            if (mergedPools != null) mergedPools.reload();
            proxyAutoStartSuppressed = false; // 用户刚改完账号配置，解除安全阀抑制
            clearNativeProxyCache();
            Account cur = store.findById(store.getCurrentId());
            String newProxy = cur != null ? cur.currentProxy().trim() : "";
            boolean proxyChanged = cur != null && !newProxy.equals(lastLoadedCurrentProxy);
            // 头像图片可能已更新，失效对应账号/工作组的内存缓存再重渲染
            long changedId = data != null ? data.getLongExtra("account_id", -1) : -1;
            boolean wantSyncProfile = data != null && data.getBooleanExtra("sync_online_profile", false);
            if (changedId >= 0) AvatarStore.evict(changedId);
            String changedPoolId = data != null ? data.getStringExtra("pool_id") : null;
            if (changedPoolId != null && !changedPoolId.isEmpty()) AvatarStore.evictPool(changedPoolId);
            dockAvatarEpoch++; // 头像文件可能已换，强制 Dock 重建一次
            renderAccounts();
            refreshMergedPoolBar();
            syncCurrentWebViewPoolHistory();
            if (cur != null) {
                if (proxyChanged && currentWebView != null) {
                    reconnectAccount(cur.id);
                } else {
                    ProxyHelper.applyForAccount(cur.id, cur.currentProxy());
                }
            }
            if (wantSyncProfile && changedId >= 0) {
                syncAccountProfileOnline(changedId);
            }
            return;
        }
        if (requestCode == REQ_SHARED_ADD_FILES && resultCode == RESULT_OK && data != null) {
            handleSharedAddFilesResult(data);
            return;
        }
        if (requestCode == REQ_SHARED_EXPORT_ZIP && resultCode == RESULT_OK && data != null && data.getData() != null) {
            handleSharedExportResult(data.getData());
            return;
        }
        if (requestCode == REQ_SHARED_IMPORT_ZIP && resultCode == RESULT_OK && data != null && data.getData() != null) {
            handleSharedImportResult(data.getData());
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    protected void onStart() {
        super.onStart();
        inBackground = false;
        approvalService.setBackground(false);
        mainHandler.removeCallbacks(recheckBackgroundResources);
        cancelDelayedEviction();
        resumeWebViewTimersIfNeeded();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (store == null || drawerLayout == null) return;
        inBackground = false;
        approvalActivityResumed = true;
        approvalServiceFailed = false;
        cancelDelayedEviction();
        resumeWebViewTimersIfNeeded();
        if (currentWebView != null) currentWebView.onResume();
        if (activePluginWebView != null) activePluginWebView.onResume();
        // 元数据刷新不能依赖 Cookie 状态发生变化。
        store.reload();
        checkStoreNotice();
        syncLoadedApprovals();
        if (approvalAuthorization != null) approvalAuthorization.onResume();
        refreshApprovalSelection(globalSettingsDialog);
        renderAccounts();
        refreshLogged(false);
        maybeRelaunchVpnOnResume();
        Account cur = store.findById(store.getCurrentId());
        if (cur != null) {
            MuseNotificationManager.cancelForAccount(this, cur.id);
            notifyThrottle.resetAccount(cur.id);
        }
        refreshGlobalSettingsBadgeUi();
        boolean longBackground = backgroundedAtMs > 0
                && (SystemClock.uptimeMillis() - backgroundedAtMs) >= STALE_BACKGROUND_RESET_MS;
        // A long pause alone is not evidence of a broken call, transfer or peer connection.
        boolean needNetworkRecovery = networkResetNeeded
                || (longBackground && collectProtectedWebViewAccountIds().isEmpty());
        networkResetNeeded = false;
        backgroundedAtMs = 0L;
        if (needNetworkRecovery && currentWebView != null && !proxyAutoStartSuppressed) {
            ProxyHelper.resetActiveConnections();
            final WebView activeWv = currentWebView;
            Runnable recoverAll = () -> runOnUiThread(() -> {
                dispatchOnlineRecovery(activeWv);
                for (long pid : collectProtectedWebViewAccountIds()) {
                    WebView pwv = webViews.get(pid);
                    if (pwv != null && pwv != activeWv) {
                        pwv.setVisibility(View.INVISIBLE);
                        pwv.onResume();
                        dispatchOnlineRecovery(pwv);
                    }
                }
                if (activeWv != null) activeWv.bringToFront();
            });
            if (cur != null) {
                ProxyHelper.applyForAccount(cur.id, cur.currentProxy(), true, recoverAll);
            } else {
                ProxyHelper.apply("", true, recoverAll);
            }
        } else {
            if (cur != null) applyProxyForAccount(cur.id, cur.currentProxy());
            else if (!proxyAutoStartSuppressed) ProxyHelper.apply("");
        }
        MergedPoolStore.MergedAccountPool resumedPool = getCurrentMergedPool();
        if (resumedPool != null && resumedPool.networkEnabled && currentWebView != null) {
            warmUpNetworkPoolMembers(resumedPool);
        }
    }

    /**
     * 回前台时 scope=true、已授权、VPN 没跑就拉起（防被系统杀）。
     * 本进程内被 revoke（用户在系统里断开/别的 VPN 抢占）绝不立刻强拉，
     * 等用户点范围或新进程冷启动；用户点本应用已落盘 false，也不会拉。
     */
    private void maybeRelaunchVpnOnResume() {
        boolean scopeVpn = store.isGlobalProxyVpn();
        if (!scopeVpn || GlobalProxyVpnService.isRunningOrStarting()) return;
        boolean globalEmpty = store.getGlobalProxy().trim().isEmpty();
        boolean authorized = !globalEmpty && VpnService.prepare(this) == null;
        boolean revoked = GlobalProxyVpnService.wasRevokedInProcess();
        boolean go = VpnLifecycle.shouldRelaunchOnResume(!proxyAutoStartSuppressed,
                scopeVpn, globalEmpty, authorized, false, revoked);
        AppLog.log("Proxy", "vpn resume check globalEmpty=" + globalEmpty
                + " authorized=" + authorized + " revokedInProcess=" + revoked
                + " suppressed=" + proxyAutoStartSuppressed + " relaunch=" + go);
        if (!go) return;
        GlobalProxyVpnService.start(this, "resume", s ->
                AppLog.log("Proxy", "vpn resume result " + s
                        + (s.detail.isEmpty() ? "" : " " + s.detail)));
    }

    @Override
    protected void onPause() {
        approvalActivityResumed = false;
        if (currentWebView != null && autoApproveLevel < AutoApproveHelper.LEVEL_FULL_BACKGROUND
                && !hasLiveWebActivity()) {
            currentWebView.onPause();
        }
        if (activePluginVoice != null) {
            activePluginVoice.stopTts();
            activePluginVoice.stopStt();
        }
        if (activePluginWebView != null) {
            activePluginWebView.onPause();
        }
        // 只刷新存在存活 WebView 的账号 Cookie，避免遍历全部账号造成主线程无谓 IPC 与磁盘刷写
        try {
            if (multiProfileSupported && profileStore != null) {
                for (Long aliveId : webViews.snapshot().keySet()) {
                    Profile p = profileStore.getProfile(profileName(aliveId));
                    if (p != null) p.getCookieManager().flush();
                }
            } else {
                CookieManager cm = CookieManager.getInstance();
                if (cm != null) cm.flush();
            }
        } catch (Exception ignored) {
        }
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        inBackground = true;
        mainHandler.removeCallbacks(preloadRunnable);
        syncLoadedApprovals();
        backgroundedAtMs = SystemClock.uptimeMillis();
        applyBackgroundResourcePolicy();
    }

    private void applyBackgroundResourcePolicy() {
        mainHandler.removeCallbacks(recheckBackgroundResources);
        if (!inBackground || isFinishing() || isDestroyed() || isChangingConfigurations()
                || autoApproveLevel == AutoApproveHelper.LEVEL_FULL_BACKGROUND
                || hasSystemNotificationsKeepAlive()) return;
        if (!collectProtectedWebViewAccountIds().isEmpty()) {
            // Capture may end without an Activity callback. Keep just one non-waking check queued.
            mainHandler.postDelayed(recheckBackgroundResources, 30_000L);
            return;
        }
        scheduleDelayedEviction();
        if (currentWebView != null && !timersPaused) {
            try {
                currentWebView.pauseTimers();
                timersPaused = true;
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (ResourcePolicy.shouldTrimBitmapCache(level)) {
            AvatarStore.trimMemory();
            AvatarTile.trimMemory();
            // In-flight virtual URLs are still needed by fetch(). They expire after 90 seconds.
            if (!poolHandoffBusy && pendingHandoffDownloads.isEmpty()
                    && mergedPools != null && downloadExecutor != null && !downloadExecutor.isShutdown()) {
                downloadExecutor.execute(() -> mergedPools.pruneHandoffMedia());
            }
        }
        if (ResourcePolicy.shouldEvictInactiveWebViewsImmediately(level)) {
            cancelDelayedEviction();
            boolean criticalMem = level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
                    || level >= android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE;
            evictInactiveWebViews(!criticalMem);
        } else if (ResourcePolicy.shouldScheduleDelayedEviction(level)) {
            scheduleDelayedEviction();
        }
    }

    private boolean canReleaseApprovalPage(long id, WebView view, Set<Long> protectedIds) {
        return view != currentWebView && store.getCurrentId() != id && !protectedIds.contains(id)
                && !taskBoard.hasRunningTask(id) && !isNetworkPoolAutoApproveRequired(id)
                && approvalService.running() && nativeApprovals.verified(id) && loadedApprovalPage(id, view);
    }

    private void scheduleDelayedEviction() {
        if (delayedEvictPending || isFinishing() || isDestroyed()) return;
        if (webViews == null || webViews.size() <= 1) return;
        if (autoApproveLevel == AutoApproveHelper.LEVEL_FULL_BACKGROUND) {
            if (!inBackground || hasSystemNotificationsKeepAlive()) return;
            Set<Long> protectedIds = collectProtectedWebViewAccountIds();
            boolean candidate = false;
            for (var entry : webViews.snapshot().entrySet()) {
                if (canReleaseApprovalPage(entry.getKey(), entry.getValue(), protectedIds)) {
                    candidate = true;
                    break;
                }
            }
            if (!candidate) return;
        }
        delayedEvictPending = true;
        mainHandler.postDelayed(delayedEvictRunnable, ResourcePolicy.BACKGROUND_EVICT_DELAY_MS);
        Log.i("MuseWebview", "scheduled delayed eviction in "
                + (ResourcePolicy.BACKGROUND_EVICT_DELAY_MS / 1000L) + "s");
    }

    private void cancelDelayedEviction() {
        if (delayedEvictPending) {
            mainHandler.removeCallbacks(delayedEvictRunnable);
            delayedEvictPending = false;
        }
    }

    private void resumeWebViewTimersIfNeeded() {
        if (timersPaused && currentWebView != null) {
            try {
                currentWebView.resumeTimers();
            } catch (Exception ignored) {
            }
            timersPaused = false;
        }
    }

    boolean hasActiveAudioRecording() {
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            return am != null && !am.getActiveRecordingConfigurations().isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    private int resolveWebViewCapacity() {
        try {
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                int accounts = store != null ? store.all().size() : 6;
                return ResourcePolicy.recommendedWebViewCapacity(
                        mi.totalMem, am.isLowRamDevice(), accounts);
            }
        } catch (Exception ignored) {
        }
        return 2;
    }

    /** 账号增减后同步保活上限（resolveWebViewCapacity 按账号数封顶）。 */
    private void refreshWebViewCapacity() {
        if (webViews != null) webViews.setMaxAlive(resolveWebViewCapacity());
    }

    private void scheduleAccountPreload(long delayMs) {
        if (isFinishing() || isDestroyed()) return;
        mainHandler.removeCallbacks(preloadRunnable);
        mainHandler.postDelayed(preloadRunnable, delayMs);
    }

    /**
     * 空闲预加载一个未加载账号（并发 1）：仅当前页已加载完、前台、保活名额有余时跑；
     * 仅预载与当前账号有效代理相同的账号——WebView 代理是进程级全局设置，
     * 预载异代理账号会把当前页的代理切走。异代理账号只能切过去时现载。
     */
    private void preloadNextAccount() {
        if (inBackground || isFinishing() || isDestroyed() || store == null) return;
        if (preloadAccountId >= 0L) return;
        Account cur = store.findById(store.getCurrentId());
        if (cur == null || currentWebView == null) return;
        if (!Boolean.TRUE.equals(webLoaded.get((int) cur.id))
                || webErrored.get((int) cur.id, false)) {
            scheduleAccountPreload(5000L);
            return;
        }
        refreshWebViewCapacity();
        if (webViews.size() >= webViews.capacity()) return;
        String curProxy = effectiveProxyLinkTrimmed(cur.currentProxy());
        for (Account a : store.all()) {
            if (a.id == cur.id) continue;
            WebView existing = webViews.get(a.id);
            if (existing != null && Boolean.TRUE.equals(webLoaded.get((int) a.id))) continue;
            if (existing == null && webViews.size() >= webViews.capacity()) return;
            if (webErrored.get((int) a.id, false)) continue;
            if (!curProxy.equals(effectiveProxyLinkTrimmed(a.currentProxy()))) continue;
            preloadAccountId = a.id;
            WebView wv = getOrCreateWebView(a);
            if (wv == null) {
                preloadAccountId = -1L;
                scheduleAccountPreload(1500L);
                return;
            }
            wv.setVisibility(View.INVISIBLE);
            currentWebView.setVisibility(View.VISIBLE);
            currentWebView.bringToFront();
            wv.onResume();
            wv.evaluateJavascript(MergedPoolBridgeHelper.buildSetPausedScript(false), null);
            AppLog.log("WebView", "preload start id=" + a.id
                    + " alive=" + webViews.size() + "/" + webViews.capacity());
            mainHandler.removeCallbacks(preloadTimeoutRunnable);
            mainHandler.postDelayed(preloadTimeoutRunnable, 45000L);
            return;
        }
    }

    private void finishPreload(long accountId) {
        if (preloadAccountId != accountId) return;
        preloadAccountId = -1L;
        mainHandler.removeCallbacks(preloadTimeoutRunnable);
        WebView wv = webViews.get(accountId);
        if (wv != null && wv != currentWebView) {
            wv.setVisibility(View.INVISIBLE);
            if (!shouldKeepInactiveWebViewAlive(accountId)) wv.onPause();
        }
        AppLog.log("WebView", "preload done id=" + accountId
                + " loaded=" + Boolean.TRUE.equals(webLoaded.get((int) accountId)));
        scheduleAccountPreload(1500L);
    }

    /** 回收全部隐藏态非当前 WebView（保留当前账号页与所有账号的 Profile 登录数据），立即释放渲染进程内存 */
    private void evictInactiveWebViews(boolean respectRunningTasks) {
        if (webViews == null) return;
        Set<Long> protectedIds = collectProtectedWebViewAccountIds();
        int evicted = 0;
        boolean markedTask = false;
        for (Map.Entry<Long, WebView> entry : webViews.snapshot().entrySet()) {
            WebView wv = entry.getValue();
            if (wv == null || wv == currentWebView) continue;
            long id = entry.getKey();
            if (respectRunningTasks && tracksTasks() && taskBoard.hasRunningTask(id)) {
                continue;
            }
            if (protectedIds.contains(id)) continue;
            if (handoffBeforeEviction(id, wv, respectRunningTasks ? Eviction.TRIM : Eviction.CRITICAL, false)) continue;
            WebView removed = webViews.remove(id);
            if (removed != null) {
                webLoaded.remove((int) id);
                destroyWebView(removed);
                evicted++;
                if (tracksTasks() && taskBoard.hasRunningTask(id)) {
                    taskBoard.markEvicted(id);
                    markedTask = true;
                }
            }
        }
        if (markedTask) {
            renderTaskBoard();
        }
        if (evicted > 0) {
            Log.i("MuseWebview", "trim evicted inactive count=" + evicted);
        }
    }

    private enum Eviction { KEEP, CAPACITY, TRIM, CRITICAL }

    private boolean stillEvictable(long id, WebView view, Eviction why) {
        if (isFinishing() || isDestroyed() || currentWebView == view || webViews.snapshot().get(id) != view) return false;
        Set<Long> protectedIds = collectProtectedWebViewAccountIds();
        if (protectedIds.contains(id)) return false;
        return switch (why) {
            case KEEP -> false;
            case CAPACITY -> webViews.evictionCandidates(store.getCurrentId(), protectedIds).get(id) == view;
            case TRIM -> !tracksTasks() || !taskBoard.hasRunningTask(id);
            case CRITICAL -> true;
        };
    }

    // KEEP transfers only the writer. LRU/trim can also release the renderer after acknowledgement.
    private boolean handoffBeforeEviction(long id, WebView view, Eviction why, boolean retry) {
        if (nativeApprovals.owns(id)) return false;
        if (approvalHandoffs.containsKey(view)) return true;
        if (approvalRetries.containsKey(view)) return why != Eviction.CRITICAL;
        if (!nativeApprovals.enabled(id) || !approvalService.running() || !eligibleDetachedAccount(id)
                || !loadedApprovalPage(id, view) || collectProtectedWebViewAccountIds().contains(id)) return false;
        final boolean allowIdleMuseTakeover = approvalSession != null
                && approvalSession.museProvider != null
                && approvalSession.museProvider.offer(id) != null
                && !musePageTargetKeys.containsKey(view);
        final int expectedGen = musePageLoadGen.getOrDefault(view, 0);
        Runnable timeout = () -> finishApprovalHandoff(id, view, why, retry, null, allowIdleMuseTakeover, expectedGen);
        approvalHandoffs.put(view, timeout);
        mainHandler.postDelayed(timeout, 2_000L);
        String handoffJs = allowIdleMuseTakeover
                ? AutoApproveHelper.buildMuseHandoffScript()
                : AutoApproveHelper.buildHandoffScript();
        view.evaluateJavascript(handoffJs, snapshot -> {
            if (approvalHandoffs.get(view) == timeout) {
                finishApprovalHandoff(id, view, why, retry, snapshot, allowIdleMuseTakeover, expectedGen);
            }
        });
        return true;
    }

    private static boolean isIdleStoppedSnapshot(String snapshot) {
        if (snapshot == null || snapshot.length() > 256) return false;
        try {
            org.json.JSONObject obj = new org.json.JSONObject(snapshot);
            return Boolean.TRUE.equals(obj.opt("idleStopped"));
        } catch (org.json.JSONException ignored) {
            return false;
        }
    }

    private void finishApprovalHandoff(long id, WebView view, Eviction why, boolean retry, String snapshot,
                                       boolean allowIdleMuseTakeover, int expectedGen) {
        Runnable timeout = approvalHandoffs.remove(view);
        if (timeout == null) return;
        mainHandler.removeCallbacks(timeout);
        if (isFinishing() || isDestroyed() || webViews.snapshot().get(id) != view) return;
        boolean sameDoc = musePageLoadGen.getOrDefault(view, 0) == expectedGen;
        boolean evict = why != Eviction.KEEP && stillEvictable(id, view, why);
        boolean eligibleNow = sameDoc && (evict || why == Eviction.KEEP) && approvalService.running()
                && eligibleDetachedAccount(id) && !collectProtectedWebViewAccountIds().contains(id)
                && loadedApprovalPage(id, view);
        boolean idleTaken = false;
        boolean transferred = eligibleNow && nativeApprovals.handoff(id, snapshot);
        if (!transferred && eligibleNow && allowIdleMuseTakeover && isIdleStoppedSnapshot(snapshot)
                && approvalSession != null && approvalSession.museProvider != null
                && approvalSession.museProvider.offer(id) != null) {
            transferred = nativeApprovals.attachDetached(id);
            idleTaken = transferred;
        }
        MuseL3Log.i("handoff acct=" + id + " why=" + why + " idle=" + idleTaken + " transferred=" + transferred
                + " snapshotNull=" + (snapshot == null || "null".equals(snapshot)));
        if (transferred) {
            cancelMusePageProbeRetry(view);
            appliedApprovalPolicies.put(view, AutoApproveHelper.Policy.OFF);
            approvalService.wake();
            if (evict) evictAfterHandoff(id, view);
            return;
        }
        if (evict && retry) {
            evictAfterHandoff(id, view);
            return;
        }
        deferApprovalTransfer(id, view, 15_000L);
        appliedApprovalPolicies.remove(view);
        syncAutoApprove(id, view);
        refreshApprovalSelection(globalSettingsDialog);
        if (!evict) return;
        // Give the page one recovery window. Never retain an idle, over-budget page indefinitely.
        Runnable again = () -> {
            approvalRetries.remove(view);
            if (stillEvictable(id, view, why) && !handoffBeforeEviction(id, view, why, true)) {
                evictAfterHandoff(id, view);
            }
        };
        approvalRetries.put(view, again);
        mainHandler.postDelayed(again, 15_000L);
    }

    private void evictAfterHandoff(long id, WebView view) {
        webViews.remove(id);
        webLoaded.remove((int) id);
        webErrored.remove((int) id);
        loadStartAt.remove((int) id);
        destroyWebView(view);
        if (tracksTasks() && taskBoard.hasRunningTask(id)) {
            taskBoard.markEvicted(id);
            renderTaskBoard();
        }
    }

    private void cancelApprovalHandoff(WebView view) {
        Runnable timeout = approvalHandoffs.remove(view);
        if (timeout != null) {
            mainHandler.removeCallbacks(timeout);
            // The acknowledgement may still be queued. Force the next policy, even OFF.
            appliedApprovalPolicies.put(view, null);
            view.evaluateJavascript(AutoApproveHelper.buildStopScript(), null);
        }
        Runnable cooldown = approvalCooldowns.remove(view);
        if (cooldown != null) mainHandler.removeCallbacks(cooldown);
        Runnable again = approvalRetries.remove(view);
        if (again != null) mainHandler.removeCallbacks(again);
    }

    private void destroyWebView(WebView view) {
        destroyWebView(view, false);
    }

    private void destroyWebView(WebView view, boolean replacing) {
        if (view != null && view == currentWebView) invalidateSharedTarget();
        if (view == null) return;
        startupReloadPolicies.remove(view);
        if (approvalAuthorization != null && approvalAuthorization.page == view) approvalAuthorization.cancel();
        cancelApprovalHandoff(view);
        endApprovalLoad(view);
        appliedApprovalPolicies.remove(view);
        try {
            view.stopLoading();
            view.removeJavascriptInterface("MuseDownload");
            view.removeJavascriptInterface("MuseTask");
            view.removeJavascriptInterface("MuseNotify");
            view.removeJavascriptInterface("MusePool");
            view.removeJavascriptInterface("MuseFuelNative");
            view.removeJavascriptInterface("MuseUnread");
            view.setWebChromeClient(null);
            view.setWebViewClient(new WebViewClient());
            view.setDownloadListener(null);
            view.setOnLongClickListener(null);
            if (webContainer != null) webContainer.removeView(view);
            view.loadUrl("about:blank");
            view.removeAllViews();
            view.destroy();
        } catch (Exception ignored) {
        } finally {
            if (!replacing) syncApprovalService();
        }
    }

    @Override
    protected void onDestroy() {
        ProxyCore.clearReadyListener(proxyCoreReadyListener);
        GlobalProxyVpnService.removeListener(vpnCardListener);
        if (incomingQuickAsk != null) incomingQuickAsk.dismiss();
        quickImageExecutor.shutdownNow();
        approvalActivityResumed = false;
        releasingApprovalUi = true;
        if (approvalSession != null) approvalSession.uiObserver = null;
        if (approvalAuthorization != null) approvalAuthorization.cancel();
        for (Runnable r : musePageProbeRetries.values()) mainHandler.removeCallbacks(r);
        musePageProbeRetries.clear();
        musePageProbeAttempts.clear();
        Set<Long> protectedIds = collectProtectedWebViewAccountIds();
        boolean keepOwners = approvalService.running() && (nativeApprovals.hasWork(
                id -> eligibleDetachedAccount(id) && !protectedIds.contains(id))
                || (approvalSession.museProvider != null && approvalSession.museProvider.hasPendingBootstrap()));
        if (!keepOwners && (approvalSession.host == null || approvalService.running())) {
            clearNativeApprovals();
        }
        if (globalSettingsDialog != null) globalSettingsDialog.dismiss();
        approvalService.disconnect(keepOwners);
        invalidateSharedTarget();
        handoffExecutor.shutdownNow();
        exitCustomFullscreenVideo();
        cancelNetworkProvisioning(false);
        cancelNetworkUnpair(false);
        closeActivePlugin();
        if (pluginManagerDialog != null) {
            try {
                pluginManagerDialog.dismiss();
            } catch (Exception ignored) {
            }
            pluginManagerDialog = null;
        }
        if (activeContextDialog != null) {
            try {
                activeContextDialog.dismiss();
            } catch (Exception ignored) {
            }
            activeContextDialog = null;
        }
        if (activeUpdateDialog != null) {
            try {
                activeUpdateDialog.dismiss();
            } catch (Exception ignored) {
            }
            activeUpdateDialog = null;
        }
        if (activeUpdateCancelFlag != null) {
            activeUpdateCancelFlag.set(true);
            activeUpdateCancelFlag = null;
        }
        mainHandler.removeCallbacksAndMessages(null);
        if (webContainer != null) webContainer.removeCallbacks(hideSplashRunnable);
        probeQueue = null;
        for (WebView popup : new ArrayList<>(transientPopups)) {
            destroyTransientPopup(popup);
        }
        for (Map.Entry<Long, WebView> entry : webViews.snapshot().entrySet()) {
            WebView view = webViews.remove(entry.getKey());
            destroyWebView(view);
        }
        currentWebView = null;
        clearPendingCameraCapture();
        if (pendingPermissionRequest != null) {
            try {
                pendingPermissionRequest.deny();
            } catch (Exception ignored) {
            }
            pendingPermissionRequest = null;
            pendingPermissionResources = null;
        }
        for (WebDownloadSession session : activeWebDownloads.values()) {
            if (session.pending != null) session.pending.abort();
        }
        activeWebDownloads.clear();
        for (StreamedHandoffSession hs : activeMediaStreams.values()) {
            hs.closeCurrentStream(false);
        }
        activeMediaStreams.clear();
        pendingHandoffDownloads.clear();
        pendingPoolHandoffs.clear();
        pendingPoolStitches.clear();
        pendingRevealActions.clear();
        pendingPreloadReveals.clear();
        downloadExecutor.shutdownNow();
        unregisterNetworkCallback();
        if (isFinishing()) {
            ProxyHelper.shutdownRelay();
        }
        super.onDestroy();
    }

    private void registerNetworkCallback() {
        try {
            connectivityManager = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (connectivityManager == null) return;
            networkCallbackReady = false;
            Network active = connectivityManager.getActiveNetwork();
            approvalOffline = active == null;
            if (approvalSession.offline != approvalOffline) approvalSession.networkChanged(approvalOffline);
            if (active != null) {
                lastNetworkHandle = active.getNetworkHandle();
                NetworkCapabilities caps = connectivityManager.getNetworkCapabilities(active);
                lastVpnActive = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
            }
            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(@NonNull Network network) {
                    long handle = network.getNetworkHandle();
                    if (!networkCallbackReady) {
                        lastNetworkHandle = handle;
                        networkCallbackReady = true;
                        if (approvalOffline) onNetworkChanged("available");
                        return;
                    }
                    if (handle != lastNetworkHandle || approvalOffline) {
                        lastNetworkHandle = handle;
                        onNetworkChanged("available");
                    }
                }

                @Override
                public void onCapabilitiesChanged(@NonNull Network network,
                                                  @NonNull NetworkCapabilities caps) {
                    boolean vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
                    if (!networkCallbackReady) {
                        lastVpnActive = vpn;
                        networkCallbackReady = true;
                        return;
                    }
                    if (vpn != lastVpnActive) {
                        lastVpnActive = vpn;
                        onNetworkChanged(vpn ? "vpn-on" : "vpn-off");
                    }
                }

                @Override
                public void onLost(@NonNull Network network) {
                    if (network.getNetworkHandle() == lastNetworkHandle) {
                        lastNetworkHandle = -1L;
                        onNetworkChanged("lost");
                    }
                }
            };
            // 使用默认网络回调，避免多网卡/双卡冷启动时瞬间触发多次伪网络变更事件
            connectivityManager.registerDefaultNetworkCallback(networkCallback, mainHandler);
        } catch (Exception e) {
            Log.w("MuseProxy", "registerNetworkCallback failed: " + e.getMessage());
        }
    }

    private void unregisterNetworkCallback() {
        mainHandler.removeCallbacks(debouncedNetworkRecovery);
        if (connectivityManager != null && networkCallback != null) {
            try {
                connectivityManager.unregisterNetworkCallback(networkCallback);
            } catch (Exception ignored) {
            }
            networkCallback = null;
        }
    }

    private void onNetworkChanged(String reason) {
        if (releasingApprovalUi) return;
        if ("lost".equals(reason)) approvalOffline = true;
        else if ("available".equals(reason)) approvalOffline = false;
        approvalSession.networkChanged(approvalOffline);
        Log.i("MuseProxy", "network changed: " + reason + " inBg=" + inBackground);
        ProxyHelper.resetActiveConnections();
        mainHandler.removeCallbacks(debouncedNetworkRecovery);
        if (inBackground) networkResetNeeded = true;
        if ("lost".equals(reason) || (inBackground && !approvalService.running())) return;
        mainHandler.postDelayed(debouncedNetworkRecovery, 400L);
    }

    private void runDebouncedNetworkRecovery() {
        if (isFinishing() || isDestroyed() || store == null) return;
        if (inBackground) {
            // The proxy is process-wide. Reuse its existing route, never switch it per hidden page.
            pulseBackgroundApprovals(true);
            return;
        }
        Account cur = store.findById(store.getCurrentId());
        final WebView activeWv = currentWebView;
        if (cur != null) {
            ProxyHelper.applyForAccount(cur.id, cur.currentProxy(), true,
                    () -> runOnUiThread(() -> dispatchOnlineRecovery(activeWv)));
        } else {
            ProxyHelper.apply("", true,
                    () -> runOnUiThread(() -> dispatchOnlineRecovery(activeWv)));
        }
    }

    /** 通知前端 SPA 网络已恢复，促使卡在“连接错误 / 仍在发送中”的 WebSocket 立刻触发重连 */
    private void dispatchOnlineRecovery(WebView wv) {
        if (wv == null || isFinishing() || isDestroyed()) return;
        if (MuseUrlHelper.isAuthOrLoginPage(wv.getUrl())) return;
        try {
            wv.evaluateJavascript(
                    "(function(){try{window.dispatchEvent(new Event('online'));}catch(e){}})()",
                    null);
        } catch (Exception ignored) {
        }
    }

    // ---------- 下载目录配置 + 媒体与文件下载 ----------

    private void openDownloadDirPicker() {
        if (pickDownloadDirLauncher == null) return;
        try {
            String current = store != null ? store.getDownloadTreeUri() : "";
            Uri initial = (current != null && !current.isEmpty()) ? Uri.parse(current) : null;
            pickDownloadDirLauncher.launch(initial);
        } catch (Exception e) {
            toast(getString(R.string.toast_download_dir_pick_failed));
        }
    }

    private void onDownloadDirPicked(Uri treeUri) {
        if (treeUri == null || store == null) return;
        int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        try {
            getContentResolver().takePersistableUriPermission(treeUri, flags);
        } catch (Exception ignored) {
        }
        String old = store.getDownloadTreeUri();
        String next = treeUri.toString();
        if (old != null && !old.isEmpty() && !old.equals(next)) {
            try {
                getContentResolver().releasePersistableUriPermission(Uri.parse(old), flags);
            } catch (Exception ignored) {
            }
        }
        store.setDownloadTreeUri(next);
        refreshDownloadDirUi();
        toast(getString(R.string.toast_download_dir_set,
                MediaDownloadHelper.formatTreeUriDisplay(next)));
    }

    private void resetDownloadDir() {
        if (store == null) return;
        String old = store.getDownloadTreeUri();
        if (old != null && !old.isEmpty()) {
            try {
                getContentResolver().releasePersistableUriPermission(
                        Uri.parse(old),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) {
            }
        }
        store.setDownloadTreeUri("");
        refreshDownloadDirUi();
        toast(getString(R.string.toast_download_dir_reset));
    }

    // ---------- 账号备份（导出 / 导入） ----------

    private void exportBackup() {
        if (store == null) return;
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        layout.setPadding(pad, dp(8), pad, 0);
        TextView warn = new TextView(this);
        warn.setText(R.string.backup_warn_msg);
        warn.setTextSize(15f);
        layout.addView(warn);
        CheckBox includeCreds = new CheckBox(this);
        includeCreds.setText(R.string.backup_include_creds);
        includeCreds.setChecked(false);
        layout.addView(includeCreds);
        new AlertDialog.Builder(this)
                .setTitle(R.string.backup_warn_title)
                .setView(layout)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.gs_backup_export, (d, w) -> {
                    if (backupExportLauncher == null) return;
                    pendingExportIncludeCreds = includeCreds.isChecked();
                    try {
                        String name = "muse-launcher-accounts-"
                                + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
                                        .format(new Date()) + ".json";
                        backupExportLauncher.launch(name);
                    } catch (Exception e) {
                        toast(getString(R.string.toast_backup_export_failed));
                    }
                })
                .show();
    }

    private void onBackupExportPicked(Uri uri) {
        if (uri == null || store == null) return;
        String json = AccountBackup.exportJson(store.all(), pendingExportIncludeCreds);
        pendingExportIncludeCreds = false;
        if (json == null) {
            toast(getString(R.string.toast_backup_export_failed));
            return;
        }
        try (OutputStream out = getContentResolver().openOutputStream(uri)) {
            if (out == null) throw new IOException("openOutputStream returned null");
            out.write(json.getBytes(StandardCharsets.UTF_8));
            out.flush();
            toast(getString(R.string.toast_backup_export_ok));
        } catch (Exception e) {
            toast(getString(R.string.toast_backup_export_failed));
        }
    }

    private void importBackup() {
        if (backupImportLauncher == null) return;
        try {
            backupImportLauncher.launch(new String[]{"application/json"});
        } catch (Exception e) {
            toast(getString(R.string.toast_backup_import_failed));
        }
    }

    private void onBackupImportPicked(Uri uri) {
        if (uri == null || store == null) return;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("openInputStream returned null");
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
            String raw = buf.toString(StandardCharsets.UTF_8.name());
            List<Account> parsed = AccountBackup.parseImport(raw);
            if (parsed == null || parsed.isEmpty()) {
                toast(getString(R.string.toast_backup_import_corrupt));
                return;
            }
            AccountBackup.ImportSummary summary =
                    AccountBackup.summarize(store.all(), parsed);
            if (isolationManager != null && isolationManager.isUnisolatedShared()
                    && (summary.total > 1 || (summary.add > 0 && !store.all().isEmpty()))) {
                showUnisolatedMultiAccountBlockedDialog();
                return;
            }
            new AlertDialog.Builder(this)
                    .setTitle(R.string.backup_import_title)
                    .setMessage(getString(R.string.backup_import_msg,
                            summary.total, summary.update, summary.add))
                    .setNegativeButton(R.string.btn_cancel, null)
                    .setPositiveButton(R.string.gs_backup_import, (d, w) -> {
                        int count = store.importAccounts(parsed);
                        if (count <= 0) {
                            toast(getString(R.string.toast_backup_import_corrupt));
                            return;
                        }
                        renderAccounts();
                        toast(getString(R.string.toast_backup_import_ok, count));
                    })
                    .show();
        } catch (Exception e) {
            toast(getString(R.string.toast_backup_import_failed));
        }
    }

    private void refreshDownloadDirUi() {
        if (downloadDirPath == null || store == null) return;
        String custom = store.getDownloadTreeUri();
        boolean hasCustom = custom != null && !custom.isEmpty();
        downloadDirPath.setText(hasCustom
                ? MediaDownloadHelper.formatTreeUriDisplay(custom)
                : getString(R.string.drawer_download_dir_default));
        if (btnResetDownloadDir != null) {
            btnResetDownloadDir.setVisibility(hasCustom ? View.VISIBLE : View.GONE);
        }
    }

    private static final class WebDownloadSession {
        final String token;
        final long accountId;
        final String url;
        final String userAgent;
        final String referer;
        final String contentDisposition;
        final String mimeType;
        final CookieManager cookieManager;
        final String proxy;
        final String customTreeUri;
        volatile String displayName;
        volatile boolean cancelled;
        volatile long downloadedBytes;
        volatile long totalBytes;
        volatile long lastProgressUiAt;
        MediaDownloadHelper.PendingMedia pending;

        WebDownloadSession(String token, long accountId, String url, String userAgent, String referer,
                           String contentDisposition, String mimeType,
                           CookieManager cookieManager, String proxy, String customTreeUri,
                           String displayName) {
            this.token = token;
            this.accountId = accountId;
            this.url = url;
            this.userAgent = userAgent;
            this.referer = referer;
            this.contentDisposition = contentDisposition;
            this.mimeType = mimeType;
            this.cookieManager = cookieManager;
            this.proxy = proxy;
            this.customTreeUri = customTreeUri;
            this.displayName = displayName;
        }
    }

    private void handleWebDownload(WebView view, long accountId, String url,
                                   String userAgent, String contentDisposition, String mimeType) {
        if (url == null || url.trim().isEmpty()) return;
        final String customTreeUri = store != null ? store.getDownloadTreeUri() : "";
        MediaDownloadHelper.Destination preview = MediaDownloadHelper.resolveDestination(
                url, contentDisposition, mimeType, null);

        // 1. data: URL 直接本地解码写入（优先用户配置目录，未配置走默认 MediaStore）
        if (url.regionMatches(true, 0, "data:", 0, 5)) {
            showDownloadProgressBanner(null, preview.fileName, 0L, 0L);
            downloadExecutor.execute(() -> {
                MediaDownloadHelper.PendingMedia pending = null;
                try {
                    MediaDownloadHelper.DataUrlPayload payload = MediaDownloadHelper.parseDataUrl(url);
                    if (payload == null || payload.bytes.length == 0) {
                        throw new IOException("Invalid data URL");
                    }
                    MediaDownloadHelper.Destination dest = MediaDownloadHelper.resolveDestination(
                            url, contentDisposition, payload.mimeType, null);
                    pending = MediaDownloadHelper.openPendingDownload(
                            getApplicationContext(), dest, customTreeUri);
                    pending.out.write(payload.bytes);
                    MediaDownloadHelper.SavedMedia saved = pending.commit();
                    runOnUiThread(() -> showDownloadSavedBanner(saved));
                } catch (Exception e) {
                    if (pending != null) pending.abort();
                    Log.w("MuseDownload", "data download failed: " + e.getMessage());
                    runOnUiThread(() -> {
                        hideDownloadBannerAnimated();
                        toast(getString(R.string.toast_download_failed));
                    });
                }
            });
            return;
        }

        // 在主线程提取该账号的 Profile CookieManager 与代理（androidx ProfileStore 要求主线程访问）
        CookieManager accountCookies = null;
        String accountProxy = "";
        try {
            accountCookies = getCookieManagerForAccount(accountId);
            Account acct = store != null ? store.findById(accountId) : null;
            if (acct != null) accountProxy = acct.currentProxy();
        } catch (Exception ignored) {
        }

        // 2. blob: 与 http(s): 优先在当前 WebView 内流式 fetch（复用账号独立 Profile Cookie 与代理）
        //    若 http(s): 遇跨域 CORS 失败，onFetchFailed 会自动无缝回退原生流式下载或公共 DownloadManager
        String token = UUID.randomUUID().toString();
        String referer = view != null ? view.getUrl() : START_URL;
        WebDownloadSession session = new WebDownloadSession(
                token, accountId, url, userAgent, referer, contentDisposition, mimeType,
                accountCookies, accountProxy, customTreeUri, preview.fileName);
        activeWebDownloads.put(token, session);
        showDownloadProgressBanner(token, preview.fileName, 0L, 0L);
        if (view != null) {
            view.evaluateJavascript(MediaDownloadHelper.buildWebFetchDownloadScript(token, url), null);
        } else {
            fallbackNativeDownload(session);
        }
    }

    private void notifyDownloadProgressThrottled(WebDownloadSession session, boolean force) {
        if (session == null || session.cancelled) return;
        long now = SystemClock.uptimeMillis();
        if (!force && (now - session.lastProgressUiAt) < 150L) return;
        session.lastProgressUiAt = now;
        final String token = session.token;
        final String name = session.displayName;
        final long done = session.downloadedBytes;
        final long total = session.totalBytes;
        runOnUiThread(() -> {
            if (!session.cancelled && token.equals(bannerDownloadToken)) {
                showDownloadProgressBanner(token, name, done, total);
            }
        });
    }

    private void cancelActiveDownload(String token) {
        if (token == null) return;
        if (UPDATE_DOWNLOAD_TOKEN.equals(token)) {
            if (activeUpdateCancelFlag != null) {
                activeUpdateCancelFlag.set(true);
                activeUpdateCancelFlag = null;
            }
            if (token.equals(bannerDownloadToken)) {
                bannerDownloadToken = null;
                bannerShowsApkReady = false;
                hideDownloadBannerAnimated();
            }
            toast(getString(R.string.toast_download_cancelled));
            return;
        }
        WebDownloadSession session = activeWebDownloads.remove(token);
        if (session != null) {
            session.cancelled = true;
            downloadExecutor.execute(() -> {
                if (session.pending != null) {
                    session.pending.abort();
                    session.pending = null;
                }
            });
        }
        if (token.equals(bannerDownloadToken)) {
            bannerDownloadToken = null;
            bannerShowsApkReady = false;
            hideDownloadBannerAnimated();
        }
        toast(getString(R.string.toast_download_cancelled));
    }

    void reportTaskEvent(long accountId, TaskBoardStore.ParsedTaskEvent ev) {
        if (!needsTaskProbe()) return;
        boolean changed = tracksTasks() && taskBoard.reportEvent(accountId, ev.type, ev.url,
                ev.title, ev.summary, System.currentTimeMillis());
        if (systemNotificationsEnabled) maybeNotifyTaskEvent(accountId, ev);
        if (changed && taskBoardEnabled) renderTaskBoard();
        if (changed && nativeApprovals.owns(accountId)) approvalService.wake();
    }

    private final class MuseTaskBridge {
        private final long accountId;

        MuseTaskBridge(long accountId) {
            this.accountId = accountId;
        }

        @JavascriptInterface
        public void onTaskEvent(String json) {
            if (json == null || json.length() > 16_384) return;
            TaskBoardStore.ParsedTaskEvent ev = TaskBoardStore.parseEventJson(json);
            if (ev == null) return;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed() || !needsTaskProbe()) return;
                Account acc = store.findById(accountId);
                if (acc == null || acc.hibernated) return;
                WebView wv = webViews.snapshot().get(accountId);
                if (wv == null) return;
                String currentUrl = wv.getUrl();
                if (currentUrl != null && !currentUrl.isEmpty() && !MuseUrlHelper.isMusePage(currentUrl)) {
                    return;
                }
                reportTaskEvent(accountId, ev);
                if ("completed".equals(ev.type)
                        && wv != currentWebView
                        && !shouldKeepInactiveWebViewAlive(accountId)) {
                    wv.onPause();
                    wv.setVisibility(View.GONE);
                }
            });
        }
    }

    private final class MuseNotifyBridge {
        private final long accountId;

        MuseNotifyBridge(long accountId) {
            this.accountId = accountId;
        }

        @JavascriptInterface
        public void onNotifyEvent(String json) {
            if (!systemNotificationsEnabled || json == null || json.length() > 8_192) return;
            NotificationProbeHelper.ParsedNotifyEvent ev = NotificationProbeHelper.parseEventJson(json);
            if (ev == null) return;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed() || !systemNotificationsEnabled) return;
                if (store.findById(accountId) == null) return;
                WebView wv = webViews.snapshot().get(accountId);
                if (wv == null) return;
                String currentUrl = wv.getUrl();
                if (currentUrl != null && !currentUrl.isEmpty() && !MuseUrlHelper.isMusePage(currentUrl)) {
                    return;
                }
                handleNotifyProbeEvent(accountId, ev);
            });
        }
    }

    private final class MuseDownloadBridge {
        @JavascriptInterface
        public boolean isCancelled(String token) {
            WebDownloadSession session = activeWebDownloads.get(token);
            return session == null || session.cancelled;
        }

        @JavascriptInterface
        public void onBegin(String token, String contentType, String contentDisposition, long length) {
            WebDownloadSession session = activeWebDownloads.get(token);
            if (session == null || session.cancelled) return;
            session.totalBytes = Math.max(0L, length);
            downloadExecutor.execute(() -> {
                if (session.cancelled || !activeWebDownloads.containsKey(token)) return;
                try {
                    String cd = (contentDisposition != null && !contentDisposition.isEmpty())
                            ? contentDisposition : session.contentDisposition;
                    String mime = (contentType != null && !contentType.isEmpty())
                            ? contentType : session.mimeType;
                    MediaDownloadHelper.Destination dest = MediaDownloadHelper.resolveDestination(
                            session.url, cd, mime, null);
                    session.displayName = dest.fileName;
                    session.pending = MediaDownloadHelper.openPendingDownload(
                            getApplicationContext(), dest, session.customTreeUri);
                    notifyDownloadProgressThrottled(session, true);
                } catch (Exception e) {
                    activeWebDownloads.remove(token);
                    Log.w("MuseDownload", "openPendingDownload failed: " + e.getMessage());
                    runOnUiThread(() -> {
                        if (token.equals(bannerDownloadToken)) {
                            bannerDownloadToken = null;
                            hideDownloadBannerAnimated();
                        }
                        toast(getString(R.string.toast_download_failed));
                    });
                }
            });
        }

        @JavascriptInterface
        public void onChunk(String token, String base64Chunk) {
            WebDownloadSession session = activeWebDownloads.get(token);
            if (session == null || session.cancelled || base64Chunk == null) return;
            downloadExecutor.execute(() -> {
                if (session.cancelled || session.pending == null) return;
                try {
                    byte[] bytes = Base64.decode(base64Chunk, Base64.DEFAULT);
                    session.pending.out.write(bytes);
                    session.downloadedBytes += bytes.length;
                    notifyDownloadProgressThrottled(session, false);
                } catch (Exception e) {
                    session.pending.abort();
                    session.pending = null;
                    activeWebDownloads.remove(token);
                    Log.w("MuseDownload", "write chunk failed: " + e.getMessage());
                    runOnUiThread(() -> {
                        if (token.equals(bannerDownloadToken)) {
                            bannerDownloadToken = null;
                            hideDownloadBannerAnimated();
                        }
                        toast(getString(R.string.toast_download_failed));
                    });
                }
            });
        }

        @JavascriptInterface
        public void onEnd(String token) {
            WebDownloadSession session = activeWebDownloads.remove(token);
            if (session == null || session.cancelled) return;
            downloadExecutor.execute(() -> {
                if (session.cancelled) {
                    if (session.pending != null) {
                        session.pending.abort();
                        session.pending = null;
                    }
                    return;
                }
                if (session.pending == null) return;
                try {
                    MediaDownloadHelper.SavedMedia saved = session.pending.commit();
                    session.pending = null;
                    runOnUiThread(() -> showDownloadSavedBanner(saved));
                } catch (Exception e) {
                    session.pending.abort();
                    session.pending = null;
                    Log.w("MuseDownload", "commit failed: " + e.getMessage());
                    runOnUiThread(() -> {
                        if (token.equals(bannerDownloadToken)) {
                            bannerDownloadToken = null;
                            hideDownloadBannerAnimated();
                        }
                        toast(getString(R.string.toast_download_failed));
                    });
                }
            });
        }

        @JavascriptInterface
        public void onFetchFailed(String token, String reason) {
            WebDownloadSession session = activeWebDownloads.get(token);
            if (session == null || session.cancelled) {
                activeWebDownloads.remove(token);
                return;
            }
            downloadExecutor.execute(() -> {
                if (session.pending != null) {
                    session.pending.abort();
                    session.pending = null;
                }
                if (session.cancelled) {
                    activeWebDownloads.remove(token);
                    return;
                }
                if (session.url.regionMatches(true, 0, "http://", 0, 7)
                        || session.url.regionMatches(true, 0, "https://", 0, 8)) {
                    Log.i("MuseDownload", "web fetch failed (" + reason + "), fallback to native HTTP");
                    fallbackNativeDownload(session);
                } else {
                    activeWebDownloads.remove(token);
                    Log.w("MuseDownload", "blob fetch failed: " + reason);
                    runOnUiThread(() -> {
                        if (token.equals(bannerDownloadToken)) {
                            bannerDownloadToken = null;
                            hideDownloadBannerAnimated();
                        }
                        toast(getString(R.string.toast_download_failed));
                    });
                }
            });
        }
    }

    /** 兜底路径：先原生带代理+Cookie 流式写入 MediaStore，失败再回退系统 DownloadManager（公共 Download/Muse/） */
    private void fallbackNativeDownload(WebDownloadSession session) {
        downloadExecutor.execute(() -> {
            if (session.cancelled) {
                activeWebDownloads.remove(session.token);
                return;
            }
            session.downloadedBytes = 0L;
            session.totalBytes = 0L;
            try {
                MediaDownloadHelper.SavedMedia saved = MediaDownloadHelper.downloadHttpToMediaStore(
                        getApplicationContext(),
                        session.url,
                        session.userAgent,
                        session.referer,
                        session.contentDisposition,
                        session.mimeType,
                        session.cookieManager,
                        // 账号>全局>直连、需核心时走本地核心（本线程是 downloadExecutor，可同步 ensure）
                        ProxyHelper.effectiveNativeProxy(session.proxy),
                        session.customTreeUri,
                        new MediaDownloadHelper.DownloadProgressListener() {
                            @Override
                            public void onProgress(long downloadedBytes, long totalBytes) {
                                session.downloadedBytes = downloadedBytes;
                                session.totalBytes = Math.max(0L, totalBytes);
                                notifyDownloadProgressThrottled(session, downloadedBytes == 0L);
                            }

                            @Override
                            public boolean isCancelled() {
                                return session.cancelled;
                            }
                        });
                activeWebDownloads.remove(session.token);
                runOnUiThread(() -> showDownloadSavedBanner(saved));
                return;
            } catch (MediaDownloadHelper.DownloadCancelledException cancelled) {
                activeWebDownloads.remove(session.token);
                return;
            } catch (Exception nativeErr) {
                Log.w("MuseDownload", "native HTTP fallback failed: " + nativeErr.getMessage());
            }

            activeWebDownloads.remove(session.token);
            if (session.cancelled) return;
            // 最终兜底：系统 DownloadManager 明确落盘到公共 Download/Muse/（绝不进私有隐藏缓存）
            runOnUiThread(() -> {
                if (session.token.equals(bannerDownloadToken)) {
                    bannerDownloadToken = null;
                    hideDownloadBannerAnimated();
                }
                enqueuePublicDownloadManager(session, session.cookieManager);
            });
        });
    }

    private void enqueuePublicDownloadManager(WebDownloadSession session, CookieManager cm) {
        try {
            MediaDownloadHelper.Destination dest = MediaDownloadHelper.resolveDestination(
                    session.url, session.contentDisposition, session.mimeType, null);
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(session.url));
            req.setTitle(dest.fileName);
            req.setDescription("Download/Muse/" + dest.fileName);
            req.setMimeType(dest.mimeType);
            req.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS, "Muse/" + dest.fileName);
            if (session.userAgent != null && !session.userAgent.isEmpty()) {
                req.addRequestHeader("User-Agent", session.userAgent);
            }
            if (session.referer != null && !session.referer.isEmpty()) {
                req.addRequestHeader("Referer", session.referer);
            }
            if (cm != null) {
                String cookies = cm.getCookie(session.url);
                if (cookies != null && !cookies.isEmpty()) {
                    req.addRequestHeader("Cookie", cookies);
                }
            }
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            dm.enqueue(req);
            toast(getString(R.string.toast_download_fallback_dm, dest.fileName));
        } catch (Exception e) {
            Log.w("MuseDownload", "DownloadManager fallback failed: " + e.getMessage());
            toast(getString(R.string.toast_download_failed));
        }
    }

    private void showDownloadProgressBanner(String token, String fileName,
                                            long downloadedBytes, long totalBytes) {
        if (isFinishing() || isDestroyed() || downloadBanner == null) return;
        mainHandler.removeCallbacks(hideDownloadBannerRunnable);
        bannerDownloadToken = token;
        bannerShowsApkReady = false;
        Context tc = themedContext();
        int blue = ContextCompat.getColor(tc, R.color.blue);
        int btnGrayText = ContextCompat.getColor(tc, R.color.btn_gray_text);

        if (downloadBadge != null && downloadBadgeIcon != null) {
            downloadBadge.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_download_badge_active));
            downloadBadgeIcon.setImageResource(R.drawable.ic_download);
            downloadBadgeIcon.setImageTintList(ColorStateList.valueOf(blue));
        }
        String title;
        if (totalBytes > 0) {
            title = getString(R.string.download_title_active_ratio,
                    MediaDownloadHelper.formatBytes(downloadedBytes),
                    MediaDownloadHelper.formatBytes(totalBytes));
        } else if (downloadedBytes > 0) {
            title = getString(R.string.download_title_active_bytes,
                    MediaDownloadHelper.formatBytes(downloadedBytes));
        } else {
            title = getString(R.string.download_title_active);
        }
        if (textDownloadTitle != null) textDownloadTitle.setText(title);
        if (textDownloadSaved != null) {
            textDownloadSaved.setText(fileName != null ? fileName : "");
        }
        if (downloadProgressBar != null) {
            downloadProgressBar.setVisibility(View.VISIBLE);
            int pct = MediaDownloadHelper.computeProgressPercent(downloadedBytes, totalBytes);
            if (pct >= 0) {
                downloadProgressBar.setIndeterminate(false);
                downloadProgressBar.setProgress(pct, true);
            } else {
                downloadProgressBar.setIndeterminate(true);
            }
        }
        if (btnOpenDownload != null) {
            if (token != null) {
                btnOpenDownload.setVisibility(View.VISIBLE);
                btnOpenDownload.setText(R.string.btn_cancel);
                btnOpenDownload.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_pill_btn_muted));
                btnOpenDownload.setTextColor(btnGrayText);
            } else {
                btnOpenDownload.setVisibility(View.GONE);
            }
        }
        revealDownloadBannerAnimated();
    }

    private void showDownloadSavedBanner(MediaDownloadHelper.SavedMedia saved) {
        if (isFinishing() || isDestroyed() || saved == null) return;
        maybeAutoArchiveDownloadToSharedSpace(saved);
        bannerDownloadToken = null;
        bannerShowsApkReady = false;
        lastSavedMedia = saved;
        Context tc = themedContext();
        String title;
        if (saved.customDirFallback) {
            title = getString(R.string.download_title_custom_fallback);
        } else if (!saved.usedCustomDir && (saved.destination.category == MediaDownloadHelper.Category.IMAGE
                || saved.destination.category == MediaDownloadHelper.Category.VIDEO)) {
            title = getString(R.string.download_title_saved_gallery);
        } else {
            title = getString(R.string.download_title_saved_file);
        }
        String subtitle = saved.destination.relativePath + "/" + saved.destination.fileName;

        if (downloadBanner != null && textDownloadSaved != null) {
            if (downloadBadge != null && downloadBadgeIcon != null) {
                downloadBadge.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_download_badge_done));
                downloadBadgeIcon.setImageResource(R.drawable.ic_check);
                downloadBadgeIcon.setImageTintList(ColorStateList.valueOf(Color.WHITE));
            }
            if (textDownloadTitle != null) textDownloadTitle.setText(title);
            textDownloadSaved.setText(subtitle);
            if (downloadProgressBar != null) {
                downloadProgressBar.setIndeterminate(false);
                downloadProgressBar.setVisibility(View.GONE);
            }
            if (btnOpenDownload != null) {
                btnOpenDownload.setVisibility(View.VISIBLE);
                btnOpenDownload.setText(R.string.btn_open_download);
                btnOpenDownload.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_pill_btn_primary));
                btnOpenDownload.setTextColor(getColor(R.color.primary_text));
            }
            revealDownloadBannerAnimated();
            mainHandler.removeCallbacks(hideDownloadBannerRunnable);
            mainHandler.postDelayed(hideDownloadBannerRunnable, 6000);
        } else {
            Toast.makeText(this, title + " · " + subtitle, Toast.LENGTH_LONG).show();
        }
    }

    private void revealDownloadBannerAnimated() {
        if (downloadBanner == null) return;
        downloadBanner.animate().cancel();
        if (downloadBanner.getVisibility() != View.VISIBLE) {
            downloadBanner.setAlpha(0f);
            downloadBanner.setTranslationY(-dp(10));
            downloadBanner.setVisibility(View.VISIBLE);
            downloadBanner.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(180)
                    .start();
        } else {
            downloadBanner.setAlpha(1f);
            downloadBanner.setTranslationY(0f);
        }
    }

    private void hideDownloadBannerAnimated() {
        if (downloadBanner == null || downloadBanner.getVisibility() != View.VISIBLE) return;
        downloadBanner.animate().cancel();
        downloadBanner.animate()
                .alpha(0f)
                .translationY(-dp(10))
                .setDuration(160)
                .withEndAction(() -> {
                    if (downloadBanner != null) {
                        downloadBanner.setVisibility(View.GONE);
                        downloadBanner.setAlpha(1f);
                        downloadBanner.setTranslationY(0f);
                    }
                })
                .start();
    }

    private void openLastDownloadedMedia() {
        MediaDownloadHelper.SavedMedia saved = lastSavedMedia;
        if (saved == null) return;
        mainHandler.removeCallbacks(hideDownloadBannerRunnable);
        hideDownloadBannerAnimated();
        try {
            Intent viewIntent = new Intent(Intent.ACTION_VIEW);
            viewIntent.setDataAndType(saved.uri, saved.destination.mimeType);
            viewIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(viewIntent);
        } catch (Exception e) {
            toast(getString(R.string.toast_cannot_open_file, saved.destination.relativePath));
        }
    }

    // ---------- 顶部加载进度条 / 视频真全屏 / 长按图片与链接操作面板 ----------

    private void updatePageLoadProgress(int progress) {
        if (webLoadProgress == null) return;
        if (progress <= 0 || progress >= 100) {
            if (webLoadProgress.getVisibility() == View.VISIBLE) {
                webLoadProgress.setProgress(100, true);
                webLoadProgress.animate().cancel();
                webLoadProgress.animate()
                        .alpha(0f)
                        .setDuration(200)
                        .withEndAction(() -> {
                            if (webLoadProgress != null) {
                                webLoadProgress.setVisibility(View.GONE);
                                webLoadProgress.setProgress(0);
                                webLoadProgress.setAlpha(1f);
                            }
                        })
                        .start();
            }
            return;
        }
        webLoadProgress.animate().cancel();
        webLoadProgress.setAlpha(1f);
        if (webLoadProgress.getVisibility() != View.VISIBLE) {
            webLoadProgress.setVisibility(View.VISIBLE);
        }
        webLoadProgress.setProgress(Math.max(8, progress), true);
    }

    private void resetPageLoadProgress() {
        if (webLoadProgress == null) return;
        webLoadProgress.animate().cancel();
        webLoadProgress.setVisibility(View.GONE);
        webLoadProgress.setProgress(0);
        webLoadProgress.setAlpha(1f);
    }

    private void enterCustomFullscreenVideo(View view, WebChromeClient.CustomViewCallback callback) {
        if (view == null || fullscreenVideoContainer == null) {
            if (callback != null) callback.onCustomViewHidden();
            return;
        }
        if (customFullscreenView != null) {
            if (callback != null) callback.onCustomViewHidden();
            return;
        }
        customFullscreenView = view;
        customViewCallback = callback;
        fullscreenVideoContainer.removeAllViews();
        fullscreenVideoContainer.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        fullscreenVideoContainer.setVisibility(View.VISIBLE);
        fullscreenVideoContainer.setKeepScreenOn(true);
        setSystemBarsVisible(false);
    }

    private void exitCustomFullscreenVideo() {
        if (customFullscreenView == null) return;
        View view = customFullscreenView;
        WebChromeClient.CustomViewCallback cb = customViewCallback;
        customFullscreenView = null;
        customViewCallback = null;
        if (fullscreenVideoContainer != null) {
            fullscreenVideoContainer.removeView(view);
            fullscreenVideoContainer.setVisibility(View.GONE);
            fullscreenVideoContainer.setKeepScreenOn(false);
        }
        setSystemBarsVisible(true);
        if (cb != null) {
            try {
                cb.onCustomViewHidden();
            } catch (Exception ignored) {
            }
        }
    }

    private void setSystemBarsVisible(boolean visible) {
        Window window = getWindow();
        if (window == null) return;
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(window, window.getDecorView());
        if (controller == null) return;
        if (visible) {
            controller.show(WindowInsetsCompat.Type.systemBars());
        } else {
            controller.setSystemBarsBehavior(
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsetsCompat.Type.systemBars());
        }
    }

    private boolean handleWebLongClick(WebView view, long accountId) {
        if (view == null || isFinishing() || isDestroyed()) return false;
        WebView.HitTestResult hit = view.getHitTestResult();
        if (hit == null) return false;
        int type = hit.getType();
        String extra = hit.getExtra();
        if (type == WebView.HitTestResult.IMAGE_TYPE) {
            if (extra == null || extra.trim().isEmpty()) return false;
            showWebContextMenu(view, accountId, extra.trim(), null);
            return true;
        }
        if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE) {
            if (extra == null || extra.trim().isEmpty()) return false;
            showWebContextMenu(view, accountId, null, extra.trim());
            return true;
        }
        if (type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
            final String fallbackImg = extra != null ? extra.trim() : null;
            Message msg = Message.obtain(new Handler(Looper.getMainLooper()) {
                @Override
                public void handleMessage(@NonNull Message m) {
                    Bundle data = m.getData();
                    String href = data != null ? data.getString("url") : null;
                    String src = data != null ? data.getString("src") : null;
                    String imgUrl = (src != null && !src.trim().isEmpty()) ? src.trim() : fallbackImg;
                    String linkUrl = (href != null && !href.trim().isEmpty()) ? href.trim() : null;
                    if (imgUrl != null || linkUrl != null) {
                        showWebContextMenu(view, accountId, imgUrl, linkUrl);
                    }
                }
            });
            view.requestFocusNodeHref(msg);
            return true;
        }
        return false;
    }

    private void showWebContextMenu(WebView view, long accountId, String imageUrl, String linkUrl) {
        if (isFinishing() || isDestroyed()) return;
        if (activeContextDialog != null) {
            try {
                activeContextDialog.dismiss();
            } catch (Exception ignored) {
            }
            activeContextDialog = null;
        }
        Context tc = themedContext();
        View content = LayoutInflater.from(tc).inflate(R.layout.dialog_web_context_menu, null);
        TextView badge = content.findViewById(R.id.sheetBadge);
        TextView subtitle = content.findViewById(R.id.sheetSubtitle);
        LinearLayout actionsCard = content.findViewById(R.id.sheetActionsCard);
        TextView cancelBtn = content.findViewById(R.id.sheetCancel);

        boolean hasImage = imageUrl != null && !imageUrl.isEmpty();
        boolean hasLink = linkUrl != null && !linkUrl.isEmpty();
        badge.setText(hasImage ? R.string.sheet_badge_image : R.string.sheet_badge_link);
        String previewUrl = hasImage ? imageUrl : linkUrl;
        if (previewUrl != null && previewUrl.regionMatches(true, 0, "data:", 0, 5)) {
            subtitle.setText("data:image/...");
        } else {
            subtitle.setText(previewUrl != null ? previewUrl : "");
        }

        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(content);
        dialog.setCanceledOnTouchOutside(true);

        int blue = ContextCompat.getColor(tc, R.color.blue);
        int iconColor = ContextCompat.getColor(tc, R.color.icon_primary);
        int textColor = ContextCompat.getColor(tc, R.color.text_primary);
        int lineColor = ContextCompat.getColor(tc, R.color.line);

        List<View> rows = new ArrayList<>();
        if (hasImage) {
            rows.add(makeSheetActionRow(tc, R.drawable.ic_download, blue,
                    getString(R.string.sheet_action_save_image), textColor, true, v -> {
                        dialog.dismiss();
                        String ua = view.getSettings() != null ? view.getSettings().getUserAgentString() : null;
                        handleWebDownload(view, accountId, imageUrl, ua, null, "image/*");
                    }));
            rows.add(makeSheetActionRow(tc, R.drawable.ic_copy, iconColor,
                    getString(R.string.sheet_action_copy_image_url), textColor, false, v -> {
                        dialog.dismiss();
                        copyTextToClipboard(imageUrl);
                    }));
        }
        if (hasLink) {
            rows.add(makeSheetActionRow(tc, R.drawable.ic_copy, iconColor,
                    getString(R.string.sheet_action_copy_link), textColor, false, v -> {
                        dialog.dismiss();
                        copyTextToClipboard(linkUrl);
                    }));
            if (linkUrl.regionMatches(true, 0, "http://", 0, 7)
                    || linkUrl.regionMatches(true, 0, "https://", 0, 8)) {
                rows.add(makeSheetActionRow(tc, R.drawable.ic_open_external, iconColor,
                        getString(R.string.sheet_action_open_external), textColor, false, v -> {
                            dialog.dismiss();
                            try {
                                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(linkUrl)));
                            } catch (Exception ignored) {
                            }
                        }));
            }
        }

        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) {
                View divider = new View(tc);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
                dlp.leftMargin = dp(48);
                dlp.rightMargin = dp(14);
                divider.setLayoutParams(dlp);
                divider.setBackgroundColor(lineColor);
                actionsCard.addView(divider);
            }
            actionsCard.addView(rows.get(i));
        }

        cancelBtn.setOnClickListener(v -> dialog.dismiss());
        dialog.setOnDismissListener(d -> {
            if (activeContextDialog == dialog) activeContextDialog = null;
        });

        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setGravity(Gravity.BOTTOM);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.dimAmount = 0.45f;
            w.setAttributes(lp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        activeContextDialog = dialog;
        dialog.show();
    }

    private View makeSheetActionRow(Context tc, int iconRes, int iconTint, String label,
                                    int textColor, boolean bold, View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(tc);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(50));
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_row));
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(onClick);

        ImageView iv = new ImageView(tc);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(20), dp(20));
        iv.setLayoutParams(ilp);
        iv.setImageResource(iconRes);
        iv.setImageTintList(ColorStateList.valueOf(iconTint));
        row.addView(iv);

        TextView tv = new TextView(tc);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(12);
        tv.setLayoutParams(tlp);
        tv.setText(label);
        tv.setTextColor(textColor);
        tv.setTextSize(14.5f);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(tv);
        return row;
    }

    private void copyTextToClipboard(String text) {
        if (text == null || text.isEmpty()) return;
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Muse", text));
                toast(getString(R.string.toast_copied));
            }
        } catch (Exception ignored) {
        }
    }

    // ---------- 应用内在线检查更新与一键安装（方案 A） ----------

    private void refreshUpdateCardUi() {
        Context tc = themedContext();
        int textPrimary = ContextCompat.getColor(tc, R.color.text_primary);
        int textMuted = ContextCompat.getColor(tc, R.color.text_muted);
        int blue = ContextCompat.getColor(tc, R.color.blue);
        int btnGrayText = ContextCompat.getColor(tc, R.color.btn_gray_text);

        if (updateBadgeDot != null) {
            updateBadgeDot.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_update_dot));
            updateBadgeDot.setVisibility(availableUpdate != null ? View.VISIBLE : View.GONE);
        }
        if (updateVersionSub != null) {
            updateVersionSub.setText("v" + BuildConfig.VERSION_NAME);
            updateVersionSub.setTextColor(textMuted);
        }
        if (updateCard == null) return;
        updateCard.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
        if (updateCardTitle != null) updateCardTitle.setTextColor(textPrimary);
        if (updateVersionSub != null) {
            if (availableUpdate != null) {
                updateVersionSub.setText(getString(R.string.drawer_update_available, availableUpdate.versionName));
                updateVersionSub.setTextColor(blue);
            } else {
                updateVersionSub.setText(getString(R.string.drawer_update_current, BuildConfig.VERSION_NAME));
                updateVersionSub.setTextColor(textMuted);
            }
        }
        if (btnCheckUpdate != null) {
            if (checkingUpdate) {
                btnCheckUpdate.setText(R.string.drawer_update_checking);
                btnCheckUpdate.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
                btnCheckUpdate.setTextColor(textMuted);
                btnCheckUpdate.setEnabled(false);
            } else if (availableUpdate != null) {
                btnCheckUpdate.setText(R.string.drawer_update_go);
                btnCheckUpdate.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn_ok));
                btnCheckUpdate.setTextColor(getColor(R.color.primary_text));
                btnCheckUpdate.setEnabled(true);
            } else {
                btnCheckUpdate.setText(R.string.drawer_update_check);
                btnCheckUpdate.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
                btnCheckUpdate.setTextColor(btnGrayText);
                btnCheckUpdate.setEnabled(true);
            }
        }
    }

    /**
     * 原生网络（插件市场/更新/下载）用的代理。只能在后台线程调用：
     * effectiveNativeProxy 可能同步 ensure 代理核心（死核心一次几秒），
     * 以前在主线程调用正是点插件卡死/黑屏的直接原因之一。
     * 60 秒短缓存，避免市场一屏缩略图逐张重跑 ensure；改代理配置时清缓存。
     */
    private String currentAccountProxy() {
        if (store == null || proxyAutoStartSuppressed) return "";
        Account cur = store.findById(store.getCurrentId());
        long id = cur != null ? cur.id : -1L;
        long now = SystemClock.uptimeMillis();
        String cached = cachedNativeProxy;
        if (cached != null && cachedNativeProxyAccountId == id
                && now - cachedNativeProxyAtMs < 60_000L) {
            return cached;
        }
        String account = cur != null ? cur.currentProxy().trim() : "";
        // 全局优先；认证/https/vless/vmess 统一变成本机 mixed 口，原生下载也能用
        String resolved = ProxyHelper.effectiveNativeProxy(account);
        cachedNativeProxy = resolved;
        cachedNativeProxyAccountId = id;
        cachedNativeProxyAtMs = now;
        return resolved;
    }

    private void checkForUpdates(boolean userInitiated) {
        if (checkingUpdate || isFinishing() || isDestroyed()) return;
        checkingUpdate = true;
        refreshUpdateCardUi();
        downloadExecutor.execute(() -> {
            final String proxy = currentAccountProxy(); // 后台：可能 ensure 核心
            try {
                AppUpdateHelper.ReleaseInfo info = AppUpdateHelper.fetchLatestRelease(proxy);
                if (store != null) store.setLastUpdateCheckAt(System.currentTimeMillis());
                boolean newer = AppUpdateHelper.isNewerVersion(info.versionName, BuildConfig.VERSION_NAME);
                runOnUiThread(() -> {
                    checkingUpdate = false;
                    if (isFinishing() || isDestroyed()) return;
                    if (newer) {
                        availableUpdate = info;
                        refreshUpdateCardUi();
                        String skipped = store != null ? store.getSkippedUpdateTag() : "";
                        if (userInitiated || !info.tagName.equalsIgnoreCase(skipped)) {
                            showUpdateDialog(info);
                        }
                    } else {
                        availableUpdate = null;
                        refreshUpdateCardUi();
                        if (userInitiated) {
                            toast(getString(R.string.toast_update_latest, BuildConfig.VERSION_NAME));
                        }
                    }
                });
            } catch (Exception e) {
                Log.w("MuseUpdate", "check update failed: " + e.getMessage());
                runOnUiThread(() -> {
                    checkingUpdate = false;
                    refreshUpdateCardUi();
                    if (userInitiated && !isFinishing() && !isDestroyed()) {
                        toast(getString(R.string.toast_update_check_failed));
                    }
                });
            }
        });
    }

    private void showUpdateDialog(AppUpdateHelper.ReleaseInfo info) {
        if (info == null || isFinishing() || isDestroyed()) return;
        if (activeUpdateDialog != null) {
            try {
                activeUpdateDialog.dismiss();
            } catch (Exception ignored) {
            }
            activeUpdateDialog = null;
        }
        Context tc = themedContext();
        View content = LayoutInflater.from(tc).inflate(R.layout.dialog_app_update, null);
        TextView verBadge = content.findViewById(R.id.updateDialogVersion);
        TextView notesView = content.findViewById(R.id.updateDialogNotes);
        View notesScroll = content.findViewById(R.id.updateDialogNotesScroll);
        TextView btnNow = content.findViewById(R.id.btnUpdateNow);
        TextView btnLater = content.findViewById(R.id.btnUpdateLater);
        TextView btnSkip = content.findViewById(R.id.btnUpdateSkip);
        TextView btnBrowser = content.findViewById(R.id.btnUpdateBrowser);

        if (info.apkSizeBytes > 0) {
            verBadge.setText(getString(R.string.update_dialog_version_size_fmt,
                    BuildConfig.VERSION_NAME, info.versionName,
                    MediaDownloadHelper.formatBytes(info.apkSizeBytes)));
        } else {
            verBadge.setText(getString(R.string.update_dialog_version_fmt,
                    BuildConfig.VERSION_NAME, info.versionName));
        }
        String notes = (info.notes != null && !info.notes.isEmpty())
                ? info.notes : getString(R.string.update_notes_default);
        notesView.setText(notes);
        // 限制更新日志卡片最大高度，确保小屏不溢出
        notesView.post(() -> {
            int maxH = dp(210);
            if (notesScroll.getHeight() > maxH) {
                ViewGroup.LayoutParams lp = notesScroll.getLayoutParams();
                lp.height = maxH;
                notesScroll.setLayoutParams(lp);
            }
        });

        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(content);
        dialog.setCanceledOnTouchOutside(true);

        btnNow.setOnClickListener(v -> {
            dialog.dismiss();
            if (drawerLayout != null && drawerLayout.isDrawerOpen(drawerContent)) {
                drawerLayout.closeDrawer(drawerContent);
            }
            startApkUpdateDownload(info);
        });
        btnLater.setOnClickListener(v -> dialog.dismiss());
        btnSkip.setOnClickListener(v -> {
            if (store != null) store.setSkippedUpdateTag(info.tagName);
            dialog.dismiss();
        });
        btnBrowser.setOnClickListener(v -> {
            dialog.dismiss();
            openExternalUrl(info.htmlUrl);
        });
        dialog.setOnDismissListener(d -> {
            if (activeUpdateDialog == dialog) activeUpdateDialog = null;
        });

        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = w.getAttributes();
            int screenW = getResources().getDisplayMetrics().widthPixels;
            lp.width = Math.min(dp(336), Math.max(dp(260), screenW - dp(40)));
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.dimAmount = 0.48f;
            w.setAttributes(lp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        activeUpdateDialog = dialog;
        dialog.show();
    }

    private void startApkUpdateDownload(AppUpdateHelper.ReleaseInfo info) {
        if (info == null) return;
        if (info.apkUrl == null || info.apkUrl.isEmpty()) {
            toast(getString(R.string.toast_update_no_apk));
            openExternalUrl(info.htmlUrl);
            return;
        }
        if (activeUpdateCancelFlag != null) {
            activeUpdateCancelFlag.set(true);
        }
        final AtomicBoolean cancelFlag = new AtomicBoolean(false);
        activeUpdateCancelFlag = cancelFlag;
        final String fileName = (info.apkName != null && !info.apkName.isEmpty())
                ? info.apkName : ("muse-launcher-" + info.tagName + ".apk");
        final File destFile = new File(new File(getCacheDir(), "updates"), fileName);
        final long[] lastUiAt = {0L};

        showDownloadProgressBanner(UPDATE_DOWNLOAD_TOKEN, fileName, 0L, info.apkSizeBytes);
        downloadExecutor.execute(() -> {
            final String proxy = currentAccountProxy(); // 后台：可能 ensure 核心
            try {
                File apk = AppUpdateHelper.downloadApkToFile(
                        info.apkUrl, destFile, proxy,
                        new MediaDownloadHelper.DownloadProgressListener() {
                            @Override
                            public void onProgress(long downloadedBytes, long totalBytes) {
                                if (cancelFlag.get()) return;
                                long now = SystemClock.uptimeMillis();
                                if (downloadedBytes > 0 && (now - lastUiAt[0]) < 150L) return;
                                lastUiAt[0] = now;
                                long displayTotal = totalBytes > 0 ? totalBytes : info.apkSizeBytes;
                                runOnUiThread(() -> {
                                    if (!cancelFlag.get() && UPDATE_DOWNLOAD_TOKEN.equals(bannerDownloadToken)) {
                                        showDownloadProgressBanner(
                                                UPDATE_DOWNLOAD_TOKEN, fileName, downloadedBytes, displayTotal);
                                    }
                                });
                            }

                            @Override
                            public boolean isCancelled() {
                                return cancelFlag.get();
                            }
                        });
                // 若 Release 附带 .sha256 校验文件，安装前强制校验（校验失败或无法拉取时删除安装包并拒绝安装）
                String shaError = null;
                if (info.sha256Url != null && !info.sha256Url.isEmpty()) {
                    try {
                        String expected = AppUpdateHelper.fetchExpectedSha256(
                                info.sha256Url, info.apkName, proxy);
                        if (!AppUpdateHelper.verifyApkSha256(apk, expected)) {
                            shaError = getString(R.string.toast_update_sha256_mismatch);
                        }
                    } catch (Exception e) {
                        shaError = getString(R.string.toast_update_sha256_failed);
                    }
                }
                final String shaErrorFinal = shaError;
                if (shaErrorFinal != null) {
                    //noinspection ResultOfMethodCallIgnored
                    apk.delete();
                }
                runOnUiThread(() -> {
                    if (activeUpdateCancelFlag == cancelFlag) activeUpdateCancelFlag = null;
                    if (cancelFlag.get() || isFinishing() || isDestroyed()) return;
                    if (shaErrorFinal != null) {
                        if (UPDATE_DOWNLOAD_TOKEN.equals(bannerDownloadToken)) {
                            bannerDownloadToken = null;
                            bannerShowsApkReady = false;
                            hideDownloadBannerAnimated();
                        }
                        toast(shaErrorFinal);
                        return;
                    }
                    pendingInstallApk = apk;
                    showUpdateReadyBanner(apk);
                    requestInstallApk(apk);
                });
            } catch (MediaDownloadHelper.DownloadCancelledException ignored) {
                runOnUiThread(() -> {
                    if (activeUpdateCancelFlag == cancelFlag) activeUpdateCancelFlag = null;
                });
            } catch (Exception e) {
                Log.w("MuseUpdate", "APK download failed: " + e.getMessage());
                runOnUiThread(() -> {
                    if (activeUpdateCancelFlag == cancelFlag) activeUpdateCancelFlag = null;
                    if (UPDATE_DOWNLOAD_TOKEN.equals(bannerDownloadToken)) {
                        bannerDownloadToken = null;
                        bannerShowsApkReady = false;
                        hideDownloadBannerAnimated();
                    }
                    if (!isFinishing() && !isDestroyed()) {
                        toast(getString(R.string.toast_update_download_failed));
                    }
                });
            }
        });
    }

    private void showUpdateReadyBanner(File apkFile) {
        if (isFinishing() || isDestroyed() || downloadBanner == null || apkFile == null) return;
        bannerDownloadToken = null;
        bannerShowsApkReady = true;
        Context tc = themedContext();
        if (downloadBadge != null && downloadBadgeIcon != null) {
            downloadBadge.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_download_badge_done));
            downloadBadgeIcon.setImageResource(R.drawable.ic_check);
            downloadBadgeIcon.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        }
        if (textDownloadTitle != null) textDownloadTitle.setText(R.string.update_banner_ready);
        if (textDownloadSaved != null) textDownloadSaved.setText(apkFile.getName());
        if (downloadProgressBar != null) {
            downloadProgressBar.setIndeterminate(false);
            downloadProgressBar.setVisibility(View.GONE);
        }
        if (btnOpenDownload != null) {
            btnOpenDownload.setVisibility(View.VISIBLE);
            btnOpenDownload.setText(R.string.update_btn_install);
            btnOpenDownload.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_pill_btn_primary));
            btnOpenDownload.setTextColor(getColor(R.color.primary_text));
        }
        revealDownloadBannerAnimated();
        mainHandler.removeCallbacks(hideDownloadBannerRunnable);
        mainHandler.postDelayed(hideDownloadBannerRunnable, 8000);
    }

    private void requestInstallApk(File apkFile) {
        if (apkFile == null || !apkFile.exists() || isFinishing() || isDestroyed()) return;
        pendingInstallApk = apkFile;
        if (!getPackageManager().canRequestPackageInstalls()) {
            toast(getString(R.string.toast_update_install_permission));
            try {
                Intent permIntent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName()));
                installPermissionLauncher.launch(permIntent);
            } catch (Exception e) {
                toast(getString(R.string.toast_update_install_failed));
            }
            return;
        }
        launchApkInstaller(apkFile);
    }

    private void launchApkInstaller(File apkFile) {
        if (apkFile == null || !apkFile.exists()) return;
        try {
            Uri uri = FileProvider.getUriForFile(
                    this, BuildConfig.APPLICATION_ID + ".fileprovider", apkFile);
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(uri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(install);
        } catch (Exception e) {
            Log.w("MuseUpdate", "launch installer failed: " + e.getMessage());
            toast(getString(R.string.toast_update_install_failed));
        }
    }

    private void openExternalUrl(String url) {
        if (url == null || url.trim().isEmpty()) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url.trim())));
        } catch (Exception ignored) {
        }
    }

    private void handleBackNavigation() {
        boolean videoFs = customFullscreenView != null;
        boolean pluginVis = activePlugin != null && pluginOverlay != null
                && pluginOverlay.getVisibility() == View.VISIBLE;
        boolean pluginBack = pluginVis && activePluginWebView != null && activePluginWebView.canGoBack();
        boolean pluginPeek = activePlugin != null && pluginPeekingMuse;
        boolean hasDrawer = drawerLayout != null;
        boolean drawerOpen = hasDrawer && drawerContent != null && drawerLayout.isDrawerOpen(drawerContent);
        boolean webBack = currentWebView != null && currentWebView.canGoBack();

        BackNavigationPolicy.Action action = BackNavigationPolicy.resolve(
                videoFs, pluginVis, pluginBack, pluginPeek,
                hasDrawer, drawerOpen, webBack, fullscreen);
        switch (action) {
            case EXIT_CUSTOM_VIDEO:
                exitCustomFullscreenVideo();
                break;
            case PLUGIN_GO_BACK:
                if (activePluginWebView != null) activePluginWebView.goBack();
                break;
            case CLOSE_PLUGIN:
                requestPluginClose(true);
                break;
            case EXIT_PLUGIN_PEEK:
                exitPluginPeekMode();
                break;
            case FINISH:
                finish();
                break;
            case CLOSE_DRAWER:
                if (drawerLayout != null && drawerContent != null) {
                    drawerLayout.closeDrawer(drawerContent);
                }
                break;
            case WEB_GO_BACK:
                if (currentWebView != null) currentWebView.goBack();
                break;
            case EXIT_FULLSCREEN:
                exitFullscreen();
                break;
            case MOVE_TO_BACK:
            default:
                moveTaskToBack(true);
                break;
        }
    }

    /**
     * 强制重连指定账号：断开旧代理 Socket + 强制刷新 ProxyController + 销毁并重建该账号的 WebView。
     * Profile 与 Cookie 完整保留，无需重新登录，可彻底恢复“连接错误 / 仍在发送中”僵死会话。
     */
    private void reconnectAccount(long id) {
        if (store == null) return;
        Account a = store.findById(id);
        if (a == null) return;

        WebView old = webViews.remove(id);
        String targetUrl = START_URL;
        if (old != null) {
            try {
                String curUrl = old.getUrl();
                if (curUrl != null && (curUrl.startsWith("https://") || curUrl.startsWith("http://"))) {
                    targetUrl = curUrl;
                }
            } catch (Exception ignored) {
            }
            if (old == currentWebView) {
                invalidateSharedTarget();
                currentWebView = null;
            }
            webLoaded.remove((int) id);
            destroyWebView(old);
        }
        webErrored.put((int) id, false);
        ProxyHelper.resetActiveConnections();
        hideErrorOverlay();
        if (standbyState != null) standbyState.setVisibility(View.GONE);

        WebView rebuilt = getOrCreateWebView(a, targetUrl, true);
        if (rebuilt == null) {
            updateStandbyVisibility();
            return;
        }
        invalidateSharedTarget();
        store.setCurrent(id);
        lastLoadedCurrentProxy = a.currentProxy().trim();
        rebuilt.setVisibility(View.VISIBLE);
        rebuilt.bringToFront();
        rebuilt.onResume();
        currentWebView = rebuilt;
        syncWebViewPoolBridge(rebuilt, a.id);
        rebuilt.evaluateJavascript(MergedPoolBridgeHelper.buildSetPausedScript(false), null);
        for (Map.Entry<Long, WebView> en : webViews.snapshot().entrySet()) {
            if (en.getValue() != rebuilt) {
                en.getValue().setVisibility(
                        shouldKeepInactiveWebViewAlive(en.getKey()) ? View.INVISIBLE : View.GONE);
            }
        }
        renderAccounts();
        refreshMergedPoolBar();
        resetPageLoadProgress();
        updateBackToMuseButton();
        if (drawerLayout != null && drawerContent != null) {
            drawerLayout.closeDrawer(drawerContent);
        }
        toast(getString(R.string.toast_reconnecting, a.name));
    }

    /**
     * 移入休眠组（离线但保留登录态）：
     * 1. 关闭并销毁该账号 WebView，彻底停止后台网络与资源占用；
     * 2. 完整保留该账号独立 Profile 的 Cookie 与 WebStorage，后续唤醒无需重新输账密登录；
     * 3. 标记 hibernated=true 并持久化，从左侧快捷栏隐藏、收纳到侧栏「休眠组」；
     * 4. 若当前正在显示该账号，释放代理并切回待机选号页。
     */
    private void disconnectAccount(long id) {
        if (store == null || isFinishing() || isDestroyed()) return;
        Account a = store.findById(id);
        if (a == null || a.hibernated) return;
        performHibernateAccount(id);
    }

    private void performHibernateAccount(long id) {
        if (store == null) return;
        Account a = store.findById(id);
        if (a == null) return;
        disableNativeApproval(id);
        syncApprovalService();

        WebView old = webViews.remove(id);
        boolean wasCurrent = (old != null && old == currentWebView) || store.getCurrentId() == id;
        if (old != null) {
            webLoaded.remove((int) id);
            webErrored.put((int) id, false);
            destroyWebView(old);
        }

        // 保留独立 Profile 的 Cookie、WebStorage 与额度缓存，仅离线收纳到休眠组，唤醒时无需重新登录
        a.hibernated = true;
        store.save();

        if (wasCurrent) {
            if (old == null) invalidateSharedTarget();
            currentWebView = null;
            lastLoadedCurrentProxy = "";
            store.setCurrent(-1L);
            ProxyHelper.resetActiveConnections();
            ProxyHelper.apply("");
            hideErrorOverlay();
            hideSplash();
            resetPageLoadProgress();
        }

        hibernatedGroupExpanded = true;
        renderAccounts();
        refreshMergedPoolBar();
        updateStandbyVisibility();
        toast(getString(R.string.toast_account_disconnected, a.name));
    }

    /** 在「休眠组」中点击「启用」按钮：立即移出休眠组并直接以原登录态恢复上线。 */
    private void wakeHibernatedAccount(long id) {
        if (store == null) return;
        Account a = store.findById(id);
        if (a == null) return;
        if (a.hibernated) {
            a.hibernated = false;
            store.save();
        }
        renderAccounts();
        switchTo(id, true);
        refreshLogged(true);
        if (drawerLayout != null && drawerContent != null && drawerLayout.isDrawerOpen(drawerContent)) {
            drawerLayout.closeDrawer(drawerContent);
        }
        toast(getString(R.string.toast_hibernate_woken, a.name));
    }

    private void updateStandbyVisibility() {
        if (standbyState == null || store == null) return;
        boolean showStandby = !store.all().isEmpty() && currentWebView == null;
        standbyState.setVisibility(showStandby ? View.VISIBLE : View.GONE);
    }

    // ---------- 账号操作 ----------

    private void openConfig(long id) {
        openConfig(id, null, false, false);
    }

    private void openConfig(long id, String proxyPreset, boolean autoTest, boolean autoSave) {
        Intent i = new Intent(this, AccountConfigActivity.class);
        i.putExtra("account_id", id);
        if (proxyPreset != null) {
            i.putExtra("proxy_preset", proxyPreset);
            i.putExtra("proxy_autotest", autoTest);
            i.putExtra("proxy_save", autoSave);
        }
        startActivityForResult(i, REQ_CONFIG);
    }

    private void addAccount() {
        // 仅当 MULTI_PROFILE 与独立目录进程隔离均不可用时，禁止继续创建共享登录态的“假多号”
        if (isolationManager != null && isolationManager.isUnisolatedShared() && !store.all().isEmpty()) {
            showUnisolatedMultiAccountBlockedDialog();
            return;
        }
        // 新环境继承当前账号的代理：国内直连 muse.ai 不通，空代理的新环境必然卡在加载（问题 2）
        Account prev = store.findById(store.getCurrentId());
        long prevAccountId = prev != null ? prev.id : -1L;
        if (prev != null) flushAccountCookies(prev.id);
        Account a = store.addDefaultInheriting(prev != null ? prev.proxySources() : null);
        editId = -1;
        confirmDelId = -1;
        if (isolationManager != null && isolationManager.isProcessDirectoryActive()) {
            toast(getString(R.string.toast_created_process_isolated, a.name));
        } else if (isolationManager != null && isolationManager.isUnisolatedShared()) {
            toast(getString(R.string.toast_created_compat_single, a.name));
        } else {
            toast(getString(R.string.toast_created, a.name));
        }
        switchToInternal(a.id, true, null, false, prevAccountId);
    }

    private boolean switchTo(long id, boolean animate) {
        return switchToInternal(id, animate, null, false) == SwitchResult.READY;
    }

    private SwitchResult switchToInternal(long id, boolean animate, String optionalTargetUrl,
                                          boolean enterFullscreenAfter) {
        long prevId = store != null ? store.getCurrentId() : -1L;
        return switchToInternal(id, animate, optionalTargetUrl, enterFullscreenAfter, prevId);
    }

    private SwitchResult switchToInternal(long id, boolean animate, String optionalTargetUrl,
                                          boolean enterFullscreenAfter, long rollbackAccountId) {
        if (pendingTaskOpen != null && pendingTaskOpen.accountId != id) pendingTaskOpen = null;
        Account a = store.findById(id);
        if (a == null || a.hibernated) return SwitchResult.FAILED;
        // 用户切号优先：取消待预载；正在预载别的账号则暂停它让出带宽，
        // 其页面已部分加载，后续预载会 onResume 续上（不重建）。
        mainHandler.removeCallbacks(preloadRunnable);
        if (preloadAccountId >= 0L && preloadAccountId != id) {
            WebView pw = webViews.get(preloadAccountId);
            if (pw != null && pw != currentWebView
                    && !shouldKeepInactiveWebViewAlive(preloadAccountId)) {
                pw.onPause();
            }
            mainHandler.removeCallbacks(preloadTimeoutRunnable);
            preloadAccountId = -1L;
        } else if (preloadAccountId == id) {
            mainHandler.removeCallbacks(preloadTimeoutRunnable);
            preloadAccountId = -1L;
        }
        refreshWebViewCapacity();
        Account previous = store.findById(rollbackAccountId > 0L ? rollbackAccountId : store.getCurrentId());
        if (previous != null && previous.id != id) {
            flushAccountCookies(previous.id);
        }

        // 受限单环境硬拦截：绝不允许切换到第二个账号进共享目录（包括已有账号或备份导入账号）
        if (isolationManager != null && isolationManager.isUnisolatedShared()) {
            if (!isolationManager.ensureSingleEnvOwnerOrReject(a.id)) {
                showUnisolatedMultiAccountBlockedDialog();
                return SwitchResult.FAILED;
            }
        }

        String safeTargetUrl = (optionalTargetUrl != null && !optionalTargetUrl.trim().isEmpty()
                && MuseUrlHelper.isMusePage(optionalTargetUrl.trim()))
                ? optionalTargetUrl.trim() : null;

        // 独立目录进程隔离模式：目标账号的物理目录与当前进程不匹配时，同步提交目标账号并安全交接进程
        if (isolationManager != null && isolationManager.isProcessDirectoryActive()
                && isolationManager.ensureBoundOrNeedsSwitch(a.id)) {
            boolean started = performProcessAccountSwitch(a.id, safeTargetUrl, enterFullscreenAfter, 1, rollbackAccountId);
            return started ? SwitchResult.RESTART_PENDING : SwitchResult.FAILED;
        }

        boolean existedBefore = webViews.get(a.id) != null;
        // fork 代理口径：currentProxy()（手动/订阅二选一），不用裸 proxy 字段
        boolean proxyChanged = previous != null && previous.id != a.id
                && !sameNormalizedProxy(previous.currentProxy(), a.currentProxy());
        if (currentWebView != null && previous != null && previous.id != a.id && proxyChanged) {
            // 跨代理切号（无论新建还是复用）前先暂停离场页，避免旧账号后台请求经由新账号代理出口发出
            currentWebView.evaluateJavascript(MergedPoolBridgeHelper.buildSetPausedScript(true), null);
            if (!hasActiveAudioRecording() && !poolHandoffBusy) {
                currentWebView.onPause();
            }
        }
        // fork：切号先按账号>全局>直连应用有效代理（安全阀抑制时跳过），新建页在 getOrCreate 内再应用一次
        applyProxyForAccount(a.id, a.currentProxy());
        WebView target = existedBefore ? webViews.get(a.id)
                : getOrCreateWebView(a, safeTargetUrl != null ? safeTargetUrl : START_URL, false);
        if (target == null) {
            if (previous != null) applyProxyForAccount(previous.id, previous.currentProxy());
            else if (!proxyAutoStartSuppressed) ProxyHelper.apply("");
            return SwitchResult.FAILED;
        }
        // 目标准备成功后才发布选中账号，避免失败时画面/代理/账号互相错位。
        if (approvalAuthorization != null && approvalAuthorization.page != target) approvalAuthorization.cancel();
        if (currentWebView != target) invalidateSharedTarget();
        store.setCurrent(id);
        clearUnread(id);
        MuseNotificationManager.cancelForAccount(this, id);
        notifyThrottle.resetAccount(id);
        lastLoadedCurrentProxy = a.currentProxy().trim();
        if (standbyState != null) standbyState.setVisibility(View.GONE);
        if (currentWebView != null && currentWebView != target) {
            currentWebView.evaluateJavascript(MergedPoolBridgeHelper.buildSetPausedScript(true), null);
            if (previous == null || proxyChanged || !shouldKeepInactiveWebViewAlive(previous.id)) {
                currentWebView.onPause();
            }
        }

        target.setVisibility(View.VISIBLE);
        target.setFocusable(true);
        target.setFocusableInTouchMode(true);
        target.bringToFront();
        target.requestFocus();
        currentWebView = target;
        refreshApprovalSelection(globalSettingsDialog);
        if (autoApproveLevel == AutoApproveHelper.LEVEL_FOREGROUND) syncLoadedApprovals();
        renderAccounts();
        renderSharedSpace(false);
        refreshMergedPoolBar();
        syncWebViewPoolBridge(target, a.id);
        if (existedBefore) {
            final WebView resumeTarget = target;
            final long targetAccountId = a.id;
            final String targetUrlToOpen = safeTargetUrl;
            final long gen = ++proxySwitchGen;
            // 代理生效回调后再恢复页面与网络探测（带代次号淘汰过期回调）
            // 安全阀抑制时不自动起代理、直接恢复页面（fork 原行为）；否则代理生效回调后再恢复
            Runnable resumeAfterProxy = () -> runOnUiThread(() -> {
                if (gen != proxySwitchGen || isFinishing() || isDestroyed() || currentWebView != resumeTarget) return;
                resumeTarget.onResume();
                resumeTarget.evaluateJavascript(MergedPoolBridgeHelper.buildSetPausedScript(false), null);
                if (targetUrlToOpen != null && !targetUrlToOpen.equals(resumeTarget.getUrl())) {
                    resumeTarget.loadUrl(targetUrlToOpen);
                    return;
                }
                String curUrl = resumeTarget.getUrl();
                if (MuseUrlHelper.isAuthOrLoginPage(curUrl)) {
                    return;
                }
                dispatchOnlineRecovery(resumeTarget);
                if (mergedPools != null && mergedPools.findPoolForAccount(targetAccountId) != null) {
                    resumeTarget.evaluateJavascript(MergedPoolBridgeHelper.buildProbeQuotaScript(true), null);
                } else {
                    resumeTarget.evaluateJavascript(
                            AccountProfileSyncHelper.buildStandaloneQuotaProbeScript(store.getSubscriptionActionId()), null);
                }
            });
            if (proxyAutoStartSuppressed) resumeAfterProxy.run();
            else ProxyHelper.applyForAccount(a.id, a.currentProxy(), false, resumeAfterProxy);
        } else {
            ++proxySwitchGen;
            target.onResume();
            target.evaluateJavascript(MergedPoolBridgeHelper.buildSetPausedScript(false), null);
        }
        for (Map.Entry<Long, WebView> en : webViews.snapshot().entrySet()) {
            if (en.getValue() != target) {
                en.getValue().setFocusable(false);
                en.getValue().setFocusableInTouchMode(false);
                // 已加载的非当前页保持 INVISIBLE（attached）而非 GONE：
                // GONE 更易被 Chromium 丢弃渲染表面，切回白屏重绘像重载。
                en.getValue().setVisibility(View.INVISIBLE);
            }
        }
        // M4: LRU 驱逐超出上限的旧账号页面（当前激活工作组成员受保护不被驱逐）
        boolean markedEvicted = false;
        webViews.put(a.id, target);
        Map<Long, WebView> evicted = webViews.evictionCandidates(a.id, collectProtectedWebViewAccountIds());
        for (Map.Entry<Long, WebView> entry : evicted.entrySet()) {
            long evictedId = entry.getKey();
            flushAccountCookies(evictedId);
            if (handoffBeforeEviction(evictedId, entry.getValue(), Eviction.CAPACITY, false)) continue;
            webViews.remove(evictedId);
            webLoaded.remove((int) evictedId);
            webErrored.remove((int) evictedId);
            loadStartAt.remove((int) evictedId);
            destroyWebView(entry.getValue());
            Log.i("MuseWebview", "lru evict id=" + evictedId);
            if (tracksTasks() && taskBoard.hasRunningTask(evictedId)) {
                taskBoard.markEvicted(evictedId);
                markedEvicted = true;
            }
        }
        if (markedEvicted) renderTaskBoard();

        // 目标页面若处于错误态：直接强制重连并重建 WebView，彻底清理僵死连接与错误状态
        if (webErrored.get((int) a.id, false)) {
            reconnectAccount(a.id);
            return SwitchResult.READY;
        }
        hideErrorOverlay();
        resetPageLoadProgress();
        updateBackToMuseButton();

        if (animate) showSplashFor(a);
        drawerLayout.closeDrawer(drawerContent);
        if (Boolean.TRUE.equals(webLoaded.get((int) a.id))) {
            scheduleAccountPreload(2500L);
        }
        MergedPoolStore.MergedAccountPool activePoolAfterSwitch = getCurrentMergedPool();
        if (activePoolAfterSwitch != null && activePoolAfterSwitch.networkEnabled
                && (isolationManager == null || isolationManager.isMultiProfileActive())) {
            warmUpNetworkPoolMembers(activePoolAfterSwitch);
        } else {
            poolWarmupGen++;
        }
        return SwitchResult.READY;
    }

    private static boolean sameNormalizedProxy(String a, String b) {
        String na = a == null ? "" : a.trim();
        String nb = b == null ? "" : b.trim();
        if (na.isEmpty() && nb.isEmpty()) return true;
        if (na.isEmpty() || nb.isEmpty()) return false;
        return ProxyHelper.normalize(na).equals(ProxyHelper.normalize(nb));
    }

    private boolean performProcessAccountSwitch(long targetAccountId, String optionalTargetUrl,
                                                boolean enterFullscreen, int attempt) {
        long rollbackId = store != null ? store.getCurrentId() : -1L;
        return performProcessAccountSwitch(targetAccountId, optionalTargetUrl, enterFullscreen, attempt, rollbackId);
    }

    /**
     * 独立目录进程隔离模式下的事务性进程交接（含失败全量回滚）：
     * 1. 防重入保护 + 先写内部一次性交接令牌再同步落盘目标 currentId（任意提交失败立即回滚中止）；
     * 2. 刷新当前账号 Cookie 并暂停存活 WebView；
     * 3. 成功拉起 :switcher 跳板后再销毁页面并退出旧主进程；若拉起失败则清令牌、回滚原账号并恢复已暂停页面。
     */
    private boolean performProcessAccountSwitch(long targetAccountId, String optionalTargetUrl,
                                                boolean enterFullscreen, int attempt, long rollbackAccountId) {
        if (processSwitchInFlight) return false;
        processSwitchInFlight = true;
        String safeUrl = (optionalTargetUrl != null && !optionalTargetUrl.trim().isEmpty()
                && MuseUrlHelper.isMusePage(optionalTargetUrl.trim()))
                ? optionalTargetUrl.trim() : "";
        String token = isolationManager != null
                ? isolationManager.savePendingHandoff(targetAccountId, safeUrl, enterFullscreen,
                attempt, System.currentTimeMillis())
                : null;
        if (token == null || token.isEmpty()) {
            processSwitchInFlight = false;
            toast(getString(R.string.toast_config_save_failed));
            return false;
        }
        if (store != null && targetAccountId > 0L && !store.setCurrentSync(targetAccountId)) {
            isolationManager.clearPendingHandoff();
            processSwitchInFlight = false;
            toast(getString(R.string.toast_config_save_failed));
            return false;
        }
        try {
            CookieManager cm = CookieManager.getInstance();
            if (cm != null) cm.flush();
        } catch (Exception ignored) {
        }
        Intent switchIntent = ProcessSwitchActivity.buildIntent(
                this, android.os.Process.myPid(), token, darkTheme);
        ProcessSwitchLauncher testLauncher = processSwitchLauncherForTest;
        if (testLauncher != null) {
            processSwitchInFlight = false;
            testLauncher.launch(switchIntent);
            return true;
        }
        List<WebView> pausedViews = new ArrayList<>();
        try {
            if (drawerLayout != null && drawerContent != null) {
                drawerLayout.closeDrawer(drawerContent);
            }
            for (WebView alive : webViews.snapshot().values()) {
                try {
                    alive.onPause();
                    pausedViews.add(alive);
                } catch (Exception ignored) {
                }
            }
            startActivity(switchIntent);
            overridePendingTransition(0, 0);
        } catch (Exception e) {
            processSwitchInFlight = false;
            if (isolationManager != null) isolationManager.clearPendingHandoff();
            if (store != null && rollbackAccountId > 0L && rollbackAccountId != targetAccountId) {
                store.setCurrentSync(rollbackAccountId);
            }
            for (WebView v : pausedViews) {
                try { v.onResume(); } catch (Exception ignored) {}
            }
            Log.w("MuseIsolation", "failed to launch ProcessSwitchActivity: " + e.getMessage());
            toast(getString(R.string.toast_config_save_failed));
            return false;
        }
        for (Map.Entry<Long, WebView> entry : webViews.snapshot().entrySet()) {
            webViews.remove(entry.getKey());
            destroyWebView(entry.getValue(), true);
        }
        currentWebView = null;
        finishAffinity();
        overridePendingTransition(0, 0);
        return true;
    }

    /** 仅清除指定账号的 WebView HTTP 缓存并重载，不动其他账号的 Cookie 与登录态。 */
    private void clearAccountCache(long id) {
        if (store == null) return;
        Account a = store.findById(id);
        if (a == null) return;
        flushAccountCookies(id);
        WebView wv = webViews.get(id);
        if (wv != null) {
            boolean cleared = false;
            try {
                wv.clearCache(true);
                cleared = true;
            } catch (Exception ignored) {
            }
            toast(getString(cleared ? R.string.toast_account_cache_cleared : R.string.toast_account_cache_none, a.name));
            reconnectAccount(id);
        } else if (isolationManager != null && isolationManager.isProcessDirectoryActive()
                && !isolationManager.isAccountAllowedInCurrentProcess(id)) {
            String suffix = isolationManager.requiredSuffixForAccount(id);
            boolean deletedAny = false;
            if (!suffix.isEmpty()) {
                java.io.File cacheDir = new java.io.File(getCacheDir(), "WebView_" + suffix);
                if (cacheDir.exists()) deletedAny |= deleteDirQuietly(cacheDir);
                java.io.File httpCache = new java.io.File(
                        new java.io.File(getDataDir(), "app_webview_" + suffix), "Default/Cache");
                if (httpCache.exists()) deletedAny |= deleteDirQuietly(httpCache);
                toast(getString(deletedAny
                        ? R.string.toast_account_cache_cleared
                        : R.string.toast_account_cache_none, a.name));
            } else {
                // 非当前进程的默认目录账号：为避免误触默认目录内其他元数据，提示切入该账号后再清理
                toast(getString(R.string.toast_account_cache_switch_first, a.name));
            }
        } else {
            SwitchResult res = switchToInternal(id, false, null, false);
            if (res == SwitchResult.READY) {
                WebView active = webViews.get(id);
                if (active != null) {
                    boolean cleared = false;
                    try {
                        active.clearCache(true);
                        cleared = true;
                    } catch (Exception ignored) {
                    }
                    active.reload();
                    toast(getString(cleared ? R.string.toast_account_cache_cleared : R.string.toast_account_cache_none, a.name));
                    return;
                }
            }
            if (res == SwitchResult.FAILED) {
                toast(getString(R.string.toast_account_cache_switch_first, a.name));
            }
        }
    }

    private static boolean deleteDirQuietly(java.io.File dir) {
        if (dir == null || !dir.exists()) return false;
        if (dir.isDirectory()) {
            java.io.File[] children = dir.listFiles();
            if (children != null) {
                for (java.io.File child : children) {
                    deleteDirQuietly(child);
                }
            }
        }
        try {
            return dir.delete();
        } catch (Exception ignored) {
            return false;
        }
    }

    WebViewIsolationManager getIsolationManagerForTest() {
        return isolationManager;
    }

    boolean isMultiProfileSupportedForTest() {
        return multiProfileSupported;
    }

    CookieManager getCookieManagerForAccountForTest(long accountId) {
        return getCookieManagerForAccount(accountId, false);
    }

    private void commitRename(long id) {
        Account a = store.findById(id);
        editId = -1;
        if (a == null) {
            renderAccounts();
            return;
        }
        String name = renameInput != null ? renameInput.getText().toString().trim() : "";
        if (name.length() > 16) name = name.substring(0, 16);
        if (name.isEmpty() || name.equals(a.name)) {
            renderAccounts();
            return;
        }
        if (!store.rename(id, name)) {
            renderAccounts();
            toast(getString(R.string.toast_config_save_failed));
            return;
        }
        // 已固定的桌面快捷方式同步新名称（图标不变，仅刷新 label）
        ShortcutsHelper.refresh(this, a, null);
        renderAccounts();
        toast(getString(R.string.toast_renamed, name));
    }

    private void deleteAccount(long id) {
        Account a = store.findById(id);
        if (a == null) return;
        if (!store.remove(id)) {
            toast(getString(R.string.toast_config_save_failed));
            return;
        }
        disableNativeApproval(id);
        nativeApprovals.forget(id);
        syncApprovalService();
        if (multiProfileSupported && profileStore != null) {
            try {
                Profile p = profileStore.getProfile(profileName(id));
                if (p != null) {
                    p.getCookieManager().removeAllCookies(null);
                    p.getCookieManager().flush();
                    p.getWebStorage().deleteAllData();
                }
                profileStore.deleteProfile(profileName(id));
            } catch (Exception ignored) {
            }
        } else if (isolationManager != null && isolationManager.isProcessDirectoryActive()) {
            // 独立目录进程隔离：若是当前进程账号先清空当前 Cookie/WebStorage，再清理或排队清理物理目录
            if (isolationManager.isAccountAllowedInCurrentProcess(id)) {
                try {
                    CookieManager cm = CookieManager.getInstance();
                    if (cm != null) {
                        cm.removeAllCookies(null);
                        cm.flush();
                    }
                    android.webkit.WebStorage.getInstance().deleteAllData();
                } catch (Exception ignored) {
                }
            }
            isolationManager.onAccountDeleted(id, getDataDir(), getCacheDir());
        } else if (isolationManager != null && isolationManager.isUnisolatedShared()) {
            // 受限单环境模式：删除唯一归属账号时无论列表中是否还有其他账号，必须先清空默认目录 Cookie 与 WebStorage，再释放归属锁
            boolean wasOwner = isolationManager.getSingleEnvOwnerAccountId() == id
                    || isolationManager.getDefaultDirAccountId() == id
                    || store.all().isEmpty();
            if (wasOwner) {
                try {
                    CookieManager cm = CookieManager.getInstance();
                    if (cm != null) {
                        cm.removeAllCookies(null);
                        cm.flush();
                    }
                    android.webkit.WebStorage.getInstance().deleteAllData();
                } catch (Exception ignored) {
                }
                isolationManager.resetSingleEnvAfterOwnerWiped(id);
            }
        } else if (store.all().isEmpty()) {
            // 兜底：当所有账号都被清空时清共享 Cookie
            try {
                CookieManager cm = CookieManager.getInstance();
                if (cm != null) {
                    cm.removeAllCookies(null);
                    cm.flush();
                }
            } catch (Exception ignored) {
            }
        }
        // 销毁该账号的 WebView 实例
        WebView wv = webViews.remove(id);
        if (wv != null) {
            if (wv == currentWebView) {
                invalidateSharedTarget();
                currentWebView = null;
            }
            webLoaded.remove((int) id);
            destroyWebView(wv);
        }
        // 同步清理：头像图片文件 + 桌面上残留的快捷方式（置灰失效）
        AvatarStore.clear(this, id);
        ShortcutsHelper.disable(this, id);
        editId = -1;
        confirmDelId = -1;
        taskBoard.removeByAccount(id);
        MuseNotificationManager.cancelTaskNotifications(this, id);
        if (mergedPools != null) mergedPools.removeDeletedAccount(id, a.name);
        syncLoadedApprovals();
        renderTaskBoard();
        renderAccounts();
        refreshMergedPoolBar();
        syncCurrentWebViewPoolHistory();
        toast(getString(R.string.toast_deleted));
        long cur = store.getCurrentId();
        if (cur >= 0) switchTo(cur, true);
        else updateBackToMuseButton();
    }

    private void refreshLogged(boolean force) {
        long now = SystemClock.uptimeMillis();
        if (!force && lastLoggedProbeAt > 0
                && (now - lastLoggedProbeAt) < ResourcePolicy.LOGGED_PROBE_THROTTLE_MS) {
            return;
        }
        if (!probeRunning.compareAndSet(false, true)) {
            probeDirty.set(true); // 已有一轮在跑，结束后补一轮
            return;
        }
        lastLoggedProbeAt = now;
        probeQueue = new ArrayList<>(store.all());
        probeIndex = 0;
        probeChanged = false;
        probeStep();
    }

    private void probeStep() {
        if (probeQueue == null || probeIndex >= probeQueue.size()) {
            if (probeChanged) {
                if (editId == -1 && confirmDelId == -1 && editPoolId == null) renderAccounts();
                syncCurrentWebViewPoolHistory();
            }
            probeQueue = null;
            probeRunning.set(false);
            probeChanged = false;
            if (probeDirty.compareAndSet(true, false)) refreshLogged(true);
            return;
        }
        int end = Math.min(probeIndex + PROBE_CHUNK, probeQueue.size());
        for (int i = probeIndex; i < end; i++) {
            Account a = probeQueue.get(i);
            if (a.hibernated) {
                continue;
            }
            try {
                CookieManager cm = getCookieManagerForAccount(a.id, false);
                if (cm == null) continue;
                // 不能用 hasCookies()：匿名访问也会落下 Cloudflare/Meta 埋点 cookie，一律误判已登录。
                // 只认 muse.ai 的登录会话 cookie hatch_sess。
                String cookies = cm.getCookie("https://muse.ai/");
                boolean logged = cookies != null && cookies.contains(AUTH_COOKIE_MARKER);
                if (logged != a.logged) {
                    a.logged = logged;
                    if (approvalSession != null && approvalSession.museProvider != null) {
                        approvalSession.museProvider.invalidateCookieCache(a.id);
                    }
                    if (!logged && (nativeApprovals.enabled(a.id) || (approvalAuthorization != null
                            && approvalAuthorization.accountId == a.id))) {
                        if (approvalAuthorization != null && approvalAuthorization.accountId == a.id) approvalAuthorization.cancel();
                        cancelApprovalHandoff(webViews.snapshot().get(a.id));
                        if (nativeApprovals.enabled(a.id)) nativeApprovals.requireAuthorization(a.id);
                        if (approvalGateway != null) approvalGateway.forget(a.id);
                        if (approvalSession != null && approvalSession.museProvider != null) {
                            approvalSession.museProvider.forget(a.id);
                        }
                        syncLoadedApprovals();
                    } else if (logged && autoApproveLevel == AutoApproveHelper.LEVEL_FULL_BACKGROUND) {
                        syncLoadedApprovals();
                    }
                    probeChanged = true;
                }
            } catch (Exception ignored) {
            }
        }
        probeIndex = end;
        mainHandler.postDelayed(probeStep, 16); // 让出一帧再继续下一块
    }

    private String profileName(long id) {
        return "acct_" + id;
    }

    // ---------- 渲染 ----------

    private AccountOverviewHelper.FilterBucket accountFilter = AccountOverviewHelper.FilterBucket.ALL;

    private static int filterTitle(AccountOverviewHelper.FilterBucket bucket) {
        return switch (bucket) {
            case RESETTING_SOON -> R.string.work_soon;
            case EXHAUSTED_OR_COOLING -> R.string.work_limited;
            case UNKNOWN_RESET -> R.string.work_unknown;
            case HIBERNATED -> R.string.work_sleeping;
            default -> R.string.work_all_accounts;
        };
    }

    private void showAccountFilters(View anchor) {
        android.widget.PopupMenu menu = new android.widget.PopupMenu(this, anchor);
        for (AccountOverviewHelper.FilterBucket bucket : AccountOverviewHelper.FilterBucket.values()) {
            if (bucket == AccountOverviewHelper.FilterBucket.NORMAL) continue;
            menu.getMenu().add(1, bucket.ordinal() + 1, 0, filterTitle(bucket))
                    .setCheckable(true).setChecked(accountFilter == bucket)
                    .setOnMenuItemClickListener(item -> {
                        accountFilter = bucket;
                        renderAccounts();
                        return true;
                    });
        }
        menu.getMenu().setGroupCheckable(1, true, true);
        menu.show();
    }

    private void renderAccounts() {
        if (accountList == null) return;
        Context tc = themedContext();
        if (railAvatars != null) railAvatars.removeAllViews();
        accountList.removeAllViews();
        String q = query();
        boolean filtered = accountFilter != AccountOverviewHelper.FilterBucket.ALL;
        int[] shownRef = new int[]{0};
        Set<Long> pooledIds = renderMergedPoolsInSidebar(tc, q, shownRef);
        int shown = shownRef[0];
        List<Account> hibernatedList = new ArrayList<>();
        for (Account a : store.all()) {
            if (pooledIds.contains(a.id) || !matches(a, q)) continue;
            if (!a.hibernated && railAvatars != null) railAvatars.addView(makeRailAvatar(tc, a));
            if (filtered) continue;
            shown++;
            if (a.hibernated) hibernatedList.add(a);
            else accountList.addView(makeDrawerRow(tc, a));
        }
        // A status query lists matching members individually; keep normal pools on the rail.
        if (filtered) {
            AccountOverviewHelper.OverviewSummary overview = AccountOverviewHelper.buildOverview(
                    store.all(), buildProductivityHost().cooldownSnapshot(), System.currentTimeMillis());
            for (AccountOverviewHelper.OverviewItem item : AccountOverviewHelper.filter(
                    overview.items, accountFilter, "", false)) {
                Account a = store.findById(item.accountId);
                if (a == null || !matches(a, q)) continue;
                shown++;
                if (a.hibernated) hibernatedList.add(a);
                else accountList.addView(makeDrawerRow(tc, a));
            }
        }
        if (!hibernatedList.isEmpty()) {
            accountList.addView(makeDrawerHibernatedGroupCard(tc, hibernatedList, filtered || !q.isEmpty()));
        }
        renderBottomAccountBar(tc);
        ImageButton filter = findViewById(R.id.btnFilterAccounts);
        if (filter != null) {
            filter.setImageTintList(ColorStateList.valueOf(tc.getColor(filtered ? R.color.work_ask : R.color.icon_primary)));
            filter.setSelected(filtered);
        }
        accCount.setText(filtered ? getString(R.string.work_filter_count, getString(filterTitle(accountFilter)), shown)
                : getString(R.string.accounts_count_fmt, store.all().size()));
        emptyState.setVisibility(store.all().isEmpty() ? View.VISIBLE : View.GONE);
        updateStandbyVisibility();
        drawerEmpty.setVisibility((filtered || !q.isEmpty()) && shown == 0 ? View.VISIBLE : View.GONE);
        updateBackToMuseButton();
    }


    // ---------- 底部账号栏（头像 + 名称 + 免费额度剩余，末尾添加） ----------

    /**
     * 底部横向账号栏，与侧栏同序：合并池作为一个条目（总虚拟形象头像 +
     * 成员剩余平均，口径见 BottomAccountQuota），池成员不重复出现；
     * 非池账号额度无现成数据源，显示「剩 --」。额度随 renderAccounts
     * 刷新（池桥接 QUOTA_STATUS 到达时已调用 renderAccounts）。
     */
    /** 额度进度环：剩余百分比弧长，绿 >20 / 橙 <=20 / 红 <=5 / 无数据灰环。无动画，增量更新只 invalidate。 */
    private static final class QuotaRingView extends View {
        private int percent;
        private int arcColor;
        private final int trackColor;
        private final float strokePx;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        QuotaRingView(Context c, int percent, int arcColor, int trackColor, float strokePx) {
            super(c);
            this.percent = percent;
            this.arcColor = arcColor;
            this.trackColor = trackColor;
            this.strokePx = strokePx;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(strokePx);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        /** 同值不重绘；变化只重绘本环，不触发父布局。 */
        void setPercent(int newPercent, int newArcColor) {
            if (percent == newPercent && arcColor == newArcColor) return;
            percent = newPercent;
            arcColor = newArcColor;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float inset = strokePx / 2f + 0.5f;
            RectF rect = new RectF(inset, inset, getWidth() - inset, getHeight() - inset);
            paint.setColor(trackColor);
            canvas.drawArc(rect, 0f, 360f, false, paint);
            if (percent > 0) {
                paint.setColor(arcColor);
                canvas.drawArc(rect, -90f, 360f * Math.min(100, percent) / 100f, false, paint);
            }
        }
    }

    private int quotaRingColor(Context tc, int remainingPercent) {
        if (remainingPercent < 0) return ContextCompat.getColor(tc, R.color.quota_none);
        if (remainingPercent <= 5) return ContextCompat.getColor(tc, R.color.quota_bad);
        if (remainingPercent <= 20) return ContextCompat.getColor(tc, R.color.quota_low);
        return ContextCompat.getColor(tc, R.color.quota_ok);
    }

    /** Dock 条目模型：key 稳定标识，itemSig 决定是否需替换该条目，rem 只增量更新。 */
    private static final class DockEntry {
        String key;
        String itemSig;
        String name;
        int rem;
        int unread;
        boolean active;
        Account account;
        MergedPoolStore.MergedAccountPool pool;
        Account activeMember;
        View.OnClickListener onClick;
        View.OnLongClickListener onLongClick;
    }

    /** 已渲染条目的可增量更新部分，挂在条目 View 的 tag 上。 */
    private static final class DockHolder {
        String itemSig;
        String name;
        int rem;
        int unread;
        QuotaRingView ring;
        TextView remText;
    }

    private String dockStructureKey;
    private String dockActiveKey;
    private int dockViewportPx = -1;
    private String dockCenteredKey;
    private int dockCenteredViewportPx = -1;
    private String dockPendingCenterKey;
    private int dockAvatarEpoch;
    private boolean dockLayoutHooked;
    private Boolean dockBgDarkTheme;

    /** 每账号未读状态：sig 为最后一条 assistant 消息签名基线。 */
    private static final class UnreadState {
        String sig;
        int unread;
        int explicit;
    }

    private final java.util.Map<Long, UnreadState> unreadStates =
            new java.util.HashMap<>();

    private int unreadCount(long accountId) {
        UnreadState st = unreadStates.get(accountId);
        if (st == null) return 0;
        return st.explicit > 0 ? st.explicit : st.unread;
    }

    private void clearUnread(long accountId) {
        UnreadState st = unreadStates.get(accountId);
        if (st != null) {
            st.unread = 0;
            st.explicit = 0;
        }
    }

    private void onUnreadEvent(long accountId, String json) {
        if (json == null || json.length() > 4096) return;
        final int titleCount;
        final int ariaCount;
        final String sig;
        try {
            JSONObject o = new JSONObject(json);
            titleCount = Math.max(0, Math.min(999, o.optInt("t", 0)));
            ariaCount = Math.max(0, Math.min(999, o.optInt("a", 0)));
            sig = o.optString("s", "");
        } catch (Exception e) {
            return;
        }
        mainHandler.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (store == null || store.findById(accountId) == null) return;
            UnreadState st = unreadStates.get(accountId);
            if (st == null) {
                st = new UnreadState();
                unreadStates.put(accountId, st);
            }
            int before = unreadCount(accountId);
            if (accountId == store.getCurrentId()) {
                // 正在看的账号：只更新基线，不记未读
                if (!sig.isEmpty()) st.sig = sig;
                st.unread = 0;
                st.explicit = 0;
            } else {
                st.explicit = Math.max(titleCount, ariaCount);
                if (!sig.isEmpty()) {
                    if (st.sig == null) {
                        st.sig = sig; // 首次基线，不误报
                    } else if (!sig.equals(st.sig)) {
                        st.sig = sig;
                        st.unread++;
                    }
                }
            }
            int after = unreadCount(accountId);
            if (after != before) {
                AppLog.log("Unread", "id=" + accountId + " count=" + after);
                renderAccounts();
            }
        });
    }

    private final class MuseUnreadBridge {
        private final long accountId;

        MuseUnreadBridge(long accountId) {
            this.accountId = accountId;
        }

        @JavascriptInterface
        public void onEvent(String json) {
            onUnreadEvent(accountId, json);
        }
    }

    /** 头像右上角未读角标：红 pill + 呼吸脉冲光晕 + 弹跳缩放。 */
    private void addUnreadBadge(FrameLayout wrap, int count) {
        if (count <= 0) return;
        wrap.setClipChildren(false);
        wrap.setClipToPadding(false);
        int badgeH = dp(16);
        // 光晕层（扩散淡出）
        View halo = new View(this);
        GradientDrawable haloBg = new GradientDrawable();
        haloBg.setShape(GradientDrawable.OVAL);
        haloBg.setColor(0x66E5484D);
        halo.setBackground(haloBg);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(badgeH, badgeH,
                Gravity.TOP | Gravity.END);
        halo.setLayoutParams(hlp);
        wrap.addView(halo);
        // 角标本体
        TextView badge = new TextView(this);
        badge.setText(count > 99 ? "99+" : String.valueOf(count));
        badge.setTextColor(Color.WHITE);
        badge.setTextSize(10f);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setGravity(Gravity.CENTER);
        badge.setIncludeFontPadding(false);
        badge.setMinWidth(badgeH);
        badge.setPadding(dp(4), 0, dp(4), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(999));
        bg.setColor(0xFFE5484D);
        bg.setStroke(Math.max(1, dp(1)), Color.WHITE);
        badge.setBackground(bg);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, badgeH, Gravity.TOP | Gravity.END);
        badge.setLayoutParams(blp);
        wrap.addView(badge);
        // 动画：挂载时启动、卸载时取消，避免 Dock 重建后动画泄漏
        final ObjectAnimator[] anims = new ObjectAnimator[2];
        badge.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                ObjectAnimator pulse = ObjectAnimator.ofPropertyValuesHolder(badge,
                        PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.18f),
                        PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.18f));
                pulse.setDuration(620);
                pulse.setRepeatMode(ValueAnimator.REVERSE);
                pulse.setRepeatCount(ValueAnimator.INFINITE);
                pulse.start();
                ObjectAnimator ripple = ObjectAnimator.ofPropertyValuesHolder(halo,
                        PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.7f),
                        PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.7f),
                        PropertyValuesHolder.ofFloat(View.ALPHA, 0.55f, 0f));
                ripple.setDuration(1240);
                ripple.setRepeatCount(ValueAnimator.INFINITE);
                ripple.start();
                anims[0] = pulse;
                anims[1] = ripple;
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                for (ObjectAnimator a : anims) {
                    if (a != null) a.cancel();
                }
                badge.setScaleX(1f);
                badge.setScaleY(1f);
                halo.setScaleX(1f);
                halo.setScaleY(1f);
                halo.setAlpha(0f);
            }
        });
    }

    private static int shadeColor(int color, float factor) {
        int r = Math.min(255, Math.round(Color.red(color) * factor));
        int g = Math.min(255, Math.round(Color.green(color) * factor));
        int b = Math.min(255, Math.round(Color.blue(color) * factor));
        return Color.rgb(r, g, b);
    }

    private static double relativeLuminance(int color) {
        double r = channelLuminance(Color.red(color) / 255.0);
        double g = channelLuminance(Color.green(color) / 255.0);
        double b = channelLuminance(Color.blue(color) / 255.0);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    private static double channelLuminance(double c) {
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static double contrastRatio(int a, int b) {
        double la = relativeLuminance(a);
        double lb = relativeLuminance(b);
        double hi = Math.max(la, lb);
        double lo = Math.min(la, lb);
        return (hi + 0.05) / (lo + 0.05);
    }

    private void renderBottomAccountBar(Context tc) {
        if (bottomAccountBar == null || bottomAccountItems == null || store == null) return;
        // 悬浮玻璃 Dock：半透明胶囊 + 细边框 + 阴影（真模糊需 RenderEffect，半透明近似）
        if (bottomBarRow != null && (dockBgDarkTheme == null || dockBgDarkTheme != darkTheme)) {
            dockBgDarkTheme = darkTheme;
            GradientDrawable dockBg = new GradientDrawable();
            dockBg.setColor(ContextCompat.getColor(tc, R.color.dock_bg));
            dockBg.setCornerRadius(dp(999));
            dockBg.setStroke(Math.max(1, dp(1)), ContextCompat.getColor(tc, R.color.dock_stroke));
            bottomBarRow.setBackground(dockBg);
            bottomBarRow.setElevation(dp(12));
        }
        bottomAccountBar.setBackgroundColor(Color.TRANSPARENT);
        // 容器左右 padding 必须为 0：DockLayout 按视口宽精确求解，padding 会让第六个露边
        bottomAccountItems.setPadding(0, dp(6), 0, dp(6));
        if (bottomAccountBar instanceof ViewGroup) {
            ((ViewGroup) bottomAccountBar).setClipToPadding(true);
            ((ViewGroup) bottomAccountBar).setClipChildren(true);
        }
        if (bottomBarRow instanceof ViewGroup) {
            ((ViewGroup) bottomBarRow).setClipChildren(true);
        }
        if (bottomAccountItems.getLayoutTransition() == null) {
            // 只动画条目 bounds 变化（切号时胶囊展开/收起），额度增量更新不改布局、不触发
            LayoutTransition lt = new LayoutTransition();
            lt.enableTransitionType(LayoutTransition.CHANGING);
            lt.setDuration(220);
            bottomAccountItems.setLayoutTransition(lt);
        }
        if (!dockLayoutHooked) {
            dockLayoutHooked = true;
            bottomAccountBar.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                int wPx = r - l;
                if (wPx > 0 && dockViewportPx > 0 && Math.abs(wPx - dockViewportPx) > dp(2)) {
                    renderBottomAccountBar(themedContext());
                }
            });
        }

        long now = System.currentTimeMillis();
        long curId = store.getCurrentId();
        List<MergedPoolStore.MergedAccountPool> pools =
                mergedPools != null ? mergedPools.listPools() : new ArrayList<>();
        Set<Long> pooledIds = new HashSet<>();
        Map<Long, Account> acctMap = new HashMap<>();
        for (Account a : store.all()) acctMap.put(a.id, a);

        List<DockEntry> entries = new ArrayList<>();
        for (MergedPoolStore.MergedAccountPool pool : pools) {
            List<Account> members = new ArrayList<>();
            for (Long id : pool.memberAccountIds) {
                Account a = acctMap.get(id);
                if (a != null) members.add(a);
            }
            if (members.isEmpty()) continue;
            for (Account m : members) pooledIds.add(m.id);
            Account activeMember = members.get(0);
            boolean active = false;
            for (Account m : members) {
                if (m.id == curId) { active = true; activeMember = m; break; }
                if (m.id == pool.activeAccountId) activeMember = m;
            }
            DockEntry e = new DockEntry();
            e.key = "pool:" + pool.id;
            e.name = pool.name;
            e.rem = BottomAccountQuota.poolRemainingPercent(pool, now);
            e.active = active;
            int poolUnread = 0;
            for (Account m : members) poolUnread += unreadCount(m.id);
            e.unread = poolUnread;
            e.pool = pool;
            e.activeMember = activeMember;
            e.itemSig = active + "|" + pool.name + "|" + pool.avatar + "|" + pool.hasImage
                    + "|" + pool.memberAccountIds + "|" + activeMember.id
                    + "|" + activeMember.avatar + "|" + activeMember.hasImage
                    + "|u" + e.unread;
            e.onClick = v -> activateMergedPool(pool.id);
            e.onLongClick = v -> { showBottomPoolMenu(v, pool); return true; };
            entries.add(e);
        }
        for (Account a : store.all()) {
            if (pooledIds.contains(a.id) || a.hibernated) continue;
            DockEntry e = new DockEntry();
            e.key = "acct:" + a.id;
            e.name = a.name;
            int rem = BottomAccountQuota.accountRemainingPercent(pools, a.id, now);
            if (rem < 0) rem = standaloneQuotaRemaining(a.id, now);
            e.rem = rem;
            e.unread = unreadCount(a.id);
            e.active = a.id == curId;
            e.account = a;
            e.itemSig = e.active + "|" + a.name + "|" + a.avatar + "|" + a.hasImage
                    + "|u" + e.unread;
            e.onClick = v -> switchTo(a.id, true);
            e.onLongClick = v -> { showAccountRowMenu(v, a); return true; };
            entries.add(e);
        }

        // 尺寸：按 Dock 视口宽 px 精确求解，5 个总宽与视口相等、第六个不露边，见 DockLayout
        float density = getResources().getDisplayMetrics().density;
        int viewportPx = bottomAccountBar.getWidth() > 0
                ? bottomAccountBar.getWidth()
                : getResources().getDisplayMetrics().widthPixels - dp(24);
        dockViewportPx = viewportPx;
        int textPrefPx = measureDockTextPrefPx(tc, entries);
        DockLayout.Metrics metrics =
                DockLayout.compute(viewportPx, entries.size(), textPrefPx, density);

        StringBuilder sb = new StringBuilder();
        sb.append(darkTheme).append('|').append(dockAvatarEpoch)
                .append('|').append(metrics.avatarPx).append('|').append(metrics.textPx)
                .append('|').append(metrics.inactivePx).append('|').append(metrics.spacerPx);
        String newActiveKey = null;
        int activeIndex = -1;
        for (int i = 0; i < entries.size(); i++) {
            DockEntry e = entries.get(i);
            sb.append('|').append(e.key);
            if (e.active) { newActiveKey = e.key; activeIndex = i; }
        }
        String structureKey = sb.toString();
        boolean activeChanged = dockActiveKey != null
                && newActiveKey != null && !newActiveKey.equals(dockActiveKey);
        // 居中只在切号/初次/视口宽度变化时触发，手动横滑后额度刷新不会拉回
        boolean needCenter = newActiveKey != null && activeIndex >= 0
                && (activeChanged || dockCenteredKey == null
                || !newActiveKey.equals(dockCenteredKey)
                || Math.abs(viewportPx - dockCenteredViewportPx) > dp(2));
        boolean smoothCenter = activeChanged && dockCenteredKey != null;

        if (structureKey.equals(dockStructureKey)
                && bottomAccountItems.getChildCount() == entries.size() + 2) {
            // 结构无变化：额度只增量更新环+文字；选中/名字/头像变化只替换对应条目。
            // 这是闪烁修复核心——高频 quota 事件不再 removeAllViews 全量重建。
            for (int i = 0; i < entries.size(); i++) {
                DockEntry e = entries.get(i);
                View child = bottomAccountItems.getChildAt(i);
                DockHolder h = child.getTag() instanceof DockHolder
                        ? (DockHolder) child.getTag() : null;
                if (h == null || !e.itemSig.equals(h.itemSig)) {
                    View item = makeBottomAccountItem(tc, e, metrics,
                            e.active && activeChanged);
                    bottomAccountItems.removeViewAt(i);
                    bottomAccountItems.addView(item, i);
                } else if (e.rem != h.rem) {
                    h.rem = e.rem;
                    h.ring.setPercent(e.rem, quotaRingColor(tc, e.rem));
                    if (h.remText != null) h.remText.setText(remainingText(e.rem));
                    child.setContentDescription(e.name + "，" + remainingText(e.rem));
                }
            }
            dockActiveKey = newActiveKey;
            if (needCenter) centerDockActive(newActiveKey, activeIndex, metrics,
                    viewportPx, smoothCenter);
            return;
        }

        // 结构变化（增删/排序/主题/尺寸/头像文件）：全量重建一次，动画只在切号时跑
        dockStructureKey = structureKey;
        dockActiveKey = newActiveKey;
        bottomAccountItems.removeAllViews();
        for (DockEntry e : entries) {
            bottomAccountItems.addView(makeBottomAccountItem(tc, e, metrics,
                    e.active && activeChanged));
        }
        bottomAccountItems.addView(makeBottomAddItem(tc, metrics));
        bottomAccountItems.addView(makeBottomSettingsItem(tc, metrics));
        // 全量重建会把 scrollX 打回 0：始终重新定位到选中账号，避免停在最左
        if (newActiveKey != null && activeIndex >= 0) {
            centerDockActive(newActiveKey, activeIndex, metrics,
                    viewportPx, smoothCenter);
        }
    }

    /**
     * 把选中胶囊滚到 Dock 中央。目标量按最终尺寸算术求得，不受展开动画影响；
     * 切号平滑滚、初次/视口变化直接定位。pending 守卫防旧任务把新选中拉回。
     */
    private void centerDockActive(String activeKey, int activeIndex,
                                  DockLayout.Metrics metrics, int viewportPx,
                                  boolean smooth) {
        if (!(bottomAccountBar instanceof HorizontalScrollView)) return;
        HorizontalScrollView scroll = (HorizontalScrollView) bottomAccountBar;
        int contentPx = bottomAccountItems.getWidth();
        int maxScroll = contentPx > 0 ? Math.max(0, contentPx - viewportPx)
                : Integer.MAX_VALUE;
        int target = Math.min(maxScroll,
                DockLayout.centerScrollPx(activeIndex, metrics, viewportPx));
        dockPendingCenterKey = activeKey;
        Runnable apply = () -> {
            if (!activeKey.equals(dockPendingCenterKey)) return; // 已被更新的居中取代
            dockPendingCenterKey = null;
            if (smooth) scroll.smoothScrollTo(target, 0);
            else scroll.scrollTo(target, 0);
            dockCenteredKey = activeKey;
            dockCenteredViewportPx = viewportPx;
        };
        if (scroll.getWidth() == viewportPx && bottomAccountItems.getWidth() > 0) {
            apply.run();
        } else {
            scroll.post(apply);
        }
    }

    private String remainingText(int remainingPercent) {
        return remainingPercent >= 0
                ? getString(R.string.bottom_account_remaining_fmt, remainingPercent)
                : getString(R.string.bottom_account_remaining_unknown);
    }

    /** 文字偏好宽：所有条目名字（13sp 粗）与剩%（11sp）实测最大值，px。取全体最大值使切号时尺寸稳定。 */
    private int measureDockTextPrefPx(Context tc, List<DockEntry> entries) {
        float scaled = getResources().getDisplayMetrics().scaledDensity;
        Paint namePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        namePaint.setTypeface(Typeface.DEFAULT_BOLD);
        namePaint.setTextSize(13f * scaled);
        Paint remPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        remPaint.setTextSize(11f * scaled);
        float maxPx = remPaint.measureText(remainingText(100));
        for (DockEntry e : entries) {
            if (e.name != null) maxPx = Math.max(maxPx, namePaint.measureText(e.name));
        }
        return Math.round(maxPx);
    }

    private View makeBottomAccountItem(Context tc, DockEntry e, DockLayout.Metrics metrics,
                                       boolean animateIn) {
        String remText = remainingText(e.rem);
        float density = getResources().getDisplayMetrics().density;
        float avatarTextSp = Math.max(11f, Math.min(15f,
                15f * metrics.avatarPx / (40f * density)));
        int tilePx = e.active ? metrics.activeAvatarPx : metrics.avatarPx;
        View tile = e.pool != null
                ? AvatarTile.createCircularForPool(tc, tilePx,
                        avatarTextSp, e.pool, e.activeMember)
                : AvatarTile.createCircular(tc, tilePx,
                        avatarTextSp, e.account);

        LinearLayout item = new LinearLayout(tc);
        item.setOrientation(LinearLayout.HORIZONTAL);
        // 未选中内容居中（宽屏多出的间距均分两侧）；选中胶囊左对齐填满
        item.setGravity(e.active ? Gravity.CENTER_VERTICAL : Gravity.CENTER);
        item.setContentDescription(e.name + "，" + remText
                + (e.unread > 0 ? "，" + e.unread + " 条未读" : ""));
        // 显式宽度 = DockLayout 模型宽 - 左右 margin，保证 5 个总宽与视口精确相等
        int footprintPx = e.active ? metrics.activePx : metrics.inactivePx;
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                footprintPx - 2 * metrics.marginPx, dp(52));
        ilp.leftMargin = metrics.marginPx;
        ilp.rightMargin = metrics.marginPx;
        item.setLayoutParams(ilp);
        item.setOnClickListener(e.onClick);
        item.setOnLongClickListener(e.onLongClick);

        DockHolder holder = new DockHolder();
        holder.itemSig = e.itemSig;
        holder.name = e.name;
        holder.rem = e.rem;
        holder.unread = e.unread;
        item.setTag(holder);

        if (e.active) {
            // 选中展开胶囊：背景按头像主色取色（渐变到深一档），
            // 整体压暗到与白字对比度 >= 4.5（宽度模型见 DockLayout）
            int baseColor = e.pool != null
                    ? AvatarTile.dominantColorForPool(tc, e.pool, e.activeMember)
                    : AvatarTile.dominantColor(tc, e.account);
            int pillStart = baseColor;
            int pillEnd = shadeColor(baseColor, 0.72f);
            for (int i = 0; i < 16 && contrastRatio(Color.WHITE, pillStart) < 4.5; i++) {
                pillStart = shadeColor(pillStart, 0.88f);
                pillEnd = shadeColor(pillEnd, 0.88f);
            }
            GradientDrawable pill = new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{pillStart, pillEnd});
            pill.setCornerRadius(dp(999));
            item.setBackground(pill);
            item.setPadding(metrics.activePadLeftPx, dp(5),
                    metrics.activePadRightPx, dp(5));
            int ringOuterPx = metrics.avatarPx + metrics.activeRingExtraPx;
            FrameLayout wrap = new FrameLayout(tc);
            wrap.setLayoutParams(new LinearLayout.LayoutParams(ringOuterPx, ringOuterPx));
            QuotaRingView ring = new QuotaRingView(tc, e.rem,
                    quotaRingColor(tc, e.rem),
                    ContextCompat.getColor(tc, R.color.quota_none), dp(2));
            holder.ring = ring;
            wrap.addView(ring, new FrameLayout.LayoutParams(ringOuterPx, ringOuterPx, Gravity.CENTER));
            tile.setLayoutParams(new FrameLayout.LayoutParams(
                    metrics.activeAvatarPx, metrics.activeAvatarPx, Gravity.CENTER));
            wrap.addView(tile);
            addUnreadBadge(wrap, e.unread);
            item.addView(wrap);
            LinearLayout texts = new LinearLayout(tc);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    metrics.textPx, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.leftMargin = metrics.textMarginPx;
            texts.setLayoutParams(tlp);
            TextView tvName = new TextView(tc);
            tvName.setText(e.name);
            tvName.setTextColor(Color.WHITE);
            tvName.setTextSize(13f);
            tvName.setTypeface(null, Typeface.BOLD);
            tvName.setMaxLines(1);
            tvName.setEllipsize(TextUtils.TruncateAt.END);
            tvName.setIncludeFontPadding(false);
            texts.addView(tvName);
            TextView tvRem = new TextView(tc);
            tvRem.setText(remText);
            tvRem.setTextColor(Color.argb(200, 255, 255, 255));
            tvRem.setTextSize(11f);
            tvRem.setMaxLines(1);
            tvRem.setEllipsize(TextUtils.TruncateAt.END);
            tvRem.setIncludeFontPadding(false);
            holder.remText = tvRem;
            texts.addView(tvRem);
            item.addView(texts);
            if (animateIn) {
                // 只在切号成为选中时淡入一次；额度刷新走增量路径，永不重跑
                item.setAlpha(0f);
                item.animate().alpha(1f).setDuration(180).start();
            }
        } else {
            // 未选中（宽度模型见 DockLayout）
            item.setPadding(metrics.inactivePadPx, dp(3), metrics.inactivePadPx, dp(3));
            int ringOuterPx = metrics.avatarPx + metrics.inactiveRingExtraPx;
            FrameLayout wrap = new FrameLayout(tc);
            wrap.setLayoutParams(new LinearLayout.LayoutParams(ringOuterPx, ringOuterPx));
            QuotaRingView ring = new QuotaRingView(tc, e.rem,
                    quotaRingColor(tc, e.rem),
                    ContextCompat.getColor(tc, R.color.quota_none), dp(2));
            holder.ring = ring;
            wrap.addView(ring, new FrameLayout.LayoutParams(ringOuterPx, ringOuterPx, Gravity.CENTER));
            tile.setLayoutParams(new FrameLayout.LayoutParams(
                    metrics.avatarPx, metrics.avatarPx, Gravity.CENTER));
            wrap.addView(tile);
            addUnreadBadge(wrap, e.unread);
            item.addView(wrap);
        }
        return item;
    }

    private View makeBottomIconItem(Context tc, String desc, View icon,
                                    DockLayout.Metrics metrics,
                                    View.OnClickListener onClick,
                                    View.OnLongClickListener onLongClick) {
        FrameLayout item = new FrameLayout(tc);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                metrics.inactivePx - 2 * metrics.marginPx, dp(52));
        ilp.leftMargin = metrics.marginPx;
        ilp.rightMargin = metrics.marginPx;
        item.setLayoutParams(ilp);
        item.setContentDescription(desc);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(ContextCompat.getColor(tc, R.color.btn_gray));
        icon.setBackground(bg);
        int iconPx = Math.max(dp(28), Math.min(dp(38), metrics.avatarPx - dp(2)));
        item.addView(icon, new FrameLayout.LayoutParams(iconPx, iconPx, Gravity.CENTER));
        item.setOnClickListener(onClick);
        if (onLongClick != null) item.setOnLongClickListener(onLongClick);
        return item;
    }

    private View makeBottomAddItem(Context tc, DockLayout.Metrics metrics) {
        TextView plus = new TextView(tc);
        plus.setText("+");
        plus.setTextColor(ContextCompat.getColor(tc, R.color.icon_primary));
        plus.setTextSize(20f);
        plus.setGravity(Gravity.CENTER);
        plus.setIncludeFontPadding(false);
        return makeBottomIconItem(tc, getString(R.string.bottom_account_add), plus, metrics,
                v -> addAccount(),
                v -> { showCreateMergedPoolDialog(); return true; });
    }

    /** Dock 末尾设置小图标（账号 → 添加 → 设置，全部可横滚滑出）。 */
    private View makeBottomSettingsItem(Context tc, DockLayout.Metrics metrics) {
        ImageView gear = new ImageView(tc);
        gear.setImageResource(R.drawable.ic_settings);
        gear.setImageTintList(ColorStateList.valueOf(
                ContextCompat.getColor(tc, R.color.icon_primary)));
        gear.setPadding(dp(9), dp(9), dp(9), dp(9));
        return makeBottomIconItem(tc, getString(R.string.bottom_settings), gear, metrics,
                v -> showBottomSettingsMenu(v), null);
    }


    /** 底部设置菜单：收纳全部原侧边/rail 功能。 */
    private void showBottomSettingsMenu(View anchor) {
        List<OverflowMenuItem> items = new ArrayList<>();
        items.add(new OverflowMenuItem(getString(R.string.bottom_menu_global), null, false, false, false,
                () -> showGlobalSettingsDialog()));
        items.add(new OverflowMenuItem(getString(R.string.btn_merge_accounts), null, false, false, false,
                () -> showCreateMergedPoolDialog()));
        items.add(new OverflowMenuItem(getString(R.string.pm_drawer_entry), null, false, false, false,
                () -> showPluginManagerDialog()));
        if (taskBoardEnabled) {
            items.add(new OverflowMenuItem(getString(R.string.task_board_title), null, false, false, true,
                    () -> {
                        showingSharedTab = false;
                        showingTaskTab = true;
                        refreshTaskBoardVisibility();
                        renderTaskBoard(true);
                        openSidePanel();
                    }));
        }
        if (sharedSpaceEnabled) {
            items.add(new OverflowMenuItem(getString(R.string.shared_space_title), null, false, false,
                    !taskBoardEnabled,
                    () -> {
                        showingTaskTab = false;
                        showingSharedTab = true;
                        refreshTaskBoardVisibility();
                        renderSharedSpace(true);
                        openSidePanel();
                    }));
        }
        items.add(new OverflowMenuItem(
                getString(darkTheme ? R.string.cd_theme_to_light : R.string.cd_theme_to_dark),
                null, false, false, true,
                () -> setDarkTheme(!darkTheme, true)));
        items.add(new OverflowMenuItem(getString(R.string.cd_fullscreen), null, false, false, false,
                () -> enterFullscreen()));
        items.add(new OverflowMenuItem(getString(R.string.bottom_menu_update),
                availableUpdate != null ? getString(R.string.bottom_menu_update_badge) : null,
                availableUpdate != null, false, true,
                () -> {
                    if (availableUpdate != null) showUpdateDialog(availableUpdate);
                    else checkForUpdates(true);
                }));
        showOverflowMenuPopup(anchor != null ? anchor : bottomSettingsItem, items);
    }

    /** 任务/共享面板：全宽覆盖打开（无侧边手势入口），关闭后重新锁定。 */
    private void openSidePanel() {
        if (drawerLayout == null || drawerContent == null) return;
        if (drawerTitle != null) {
            drawerTitle.setText(showingSharedTab
                    ? R.string.shared_space_title : R.string.task_board_title);
        }
        drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED, drawerContent);
        drawerLayout.openDrawer(drawerContent);
    }

    private void refreshTaskBoardVisibility() {
        if (railTaskWrap != null) {
            railTaskWrap.setVisibility(taskBoardEnabled ? View.VISIBLE : View.GONE);
        }
        if (railSharedWrap != null) {
            railSharedWrap.setVisibility(sharedSpaceEnabled ? View.VISIBLE : View.GONE);
        }
        if (!taskBoardEnabled) {
            showingTaskTab = false;
        }
        if (!sharedSpaceEnabled) {
            showingSharedTab = false;
        }
        if (showingTaskTab && showingSharedTab) {
            showingTaskTab = false;
        }
        boolean showTabBar = taskBoardEnabled || sharedSpaceEnabled;
        if (drawerTabBar != null) {
            drawerTabBar.setVisibility(showTabBar ? View.VISIBLE : View.GONE);
        }
        if (tabTasks != null) {
            tabTasks.setVisibility(taskBoardEnabled ? View.VISIBLE : View.GONE);
            ViewGroup.LayoutParams lp = tabTasks.getLayoutParams();
            if (lp instanceof LinearLayout.LayoutParams) {
                ((LinearLayout.LayoutParams) lp).setMarginEnd(sharedSpaceEnabled ? dp(6) : 0);
                tabTasks.setLayoutParams(lp);
            }
        }
        if (tabShared != null) {
            tabShared.setVisibility(sharedSpaceEnabled ? View.VISIBLE : View.GONE);
        }
        boolean showTasks = taskBoardEnabled && showingTaskTab;
        boolean showShared = sharedSpaceEnabled && showingSharedTab;
        boolean showAccounts = false;
        if (tabAccounts != null) tabAccounts.setVisibility(View.GONE);
        if (accountListWrap != null) {
            accountListWrap.setVisibility(View.GONE);
        }
        if (taskBoardPanel != null) {
            taskBoardPanel.setVisibility(showTasks ? View.VISIBLE : View.GONE);
        }
        if (sharedSpacePanel != null) {
            sharedSpacePanel.setVisibility(showShared ? View.VISIBLE : View.GONE);
        }
        Context tc = themedContext();
        int grayText = ContextCompat.getColor(tc, R.color.btn_gray_text);
        if (tabAccounts != null) {
            tabAccounts.setBackground(ContextCompat.getDrawable(tc, showAccounts ? R.drawable.bg_blue_btn : R.drawable.bg_editbtn));
            tabAccounts.setTextColor(showAccounts ? 0xFFFFFFFF : grayText);
        }
        if (tabTasks != null) {
            tabTasks.setBackground(ContextCompat.getDrawable(tc, showTasks ? R.drawable.bg_blue_btn : R.drawable.bg_editbtn));
            tabTasks.setTextColor(showTasks ? 0xFFFFFFFF : grayText);
        }
        if (tabShared != null) {
            tabShared.setBackground(ContextCompat.getDrawable(tc, showShared ? R.drawable.bg_blue_btn : R.drawable.bg_editbtn));
            tabShared.setTextColor(showShared ? 0xFFFFFFFF : grayText);
        }
    }

    private void renderTaskBoard() {
        renderTaskBoard(false);
    }

    private void renderTaskBoard(boolean forceList) {
        if (!taskBoardEnabled) {
            if (railTaskBadge != null) railTaskBadge.setVisibility(View.GONE);
            if (tabTasks != null) tabTasks.setText(R.string.tab_tasks);
            if (taskList != null && taskList.getChildCount() > 0) taskList.removeAllViews();
            taskListDirty = false;
            return;
        }
        TaskBoardStore.Snapshot snap = taskBoard.snapshot();
        if (railTaskBadge != null) {
            int badgeCount = snap.attentionCount;
            if (badgeCount == 0) {
                railTaskBadge.setVisibility(View.GONE);
            } else {
                railTaskBadge.setVisibility(View.VISIBLE);
                railTaskBadge.setText(badgeCount > 99 ? "99+" : String.valueOf(badgeCount));
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.RECTANGLE);
                bg.setCornerRadius(dp(8));
                int color = snap.needsReviewCount > 0 ? 0xFFF59E0B
                        : (snap.runningCount > 0 ? 0xFF404040 : 0xFF16A34A);
                bg.setColor(color);
                railTaskBadge.setBackground(bg);
            }
        }
        if (tabTasks != null) {
            tabTasks.setText(snap.totalCount() > 0
                    ? getString(R.string.tab_tasks_count, snap.totalCount())
                    : getString(R.string.tab_tasks));
        }
        if (taskList == null) return;

        boolean listVisible = forceList
                || (taskBoardEnabled && showingTaskTab
                && drawerLayout != null && drawerLayout.isDrawerOpen(drawerContent));
        if (!listVisible) {
            taskListDirty = true;
            return;
        }
        taskListDirty = false;

        if (taskBoardSummary != null) {
            if (snap.totalCount() == 0) {
                taskBoardSummary.setText(R.string.task_board_empty_summary);
            } else {
                StringBuilder sb = new StringBuilder();
                if (snap.needsReviewCount > 0) {
                    sb.append(getString(R.string.task_summary_review, snap.needsReviewCount));
                }
                if (snap.runningCount > 0) {
                    if (sb.length() > 0) sb.append(" · ");
                    sb.append(getString(R.string.task_summary_running, snap.runningCount));
                }
                if (snap.completedCount > 0) {
                    if (sb.length() > 0) sb.append(" · ");
                    sb.append(getString(R.string.task_summary_completed, snap.completedCount));
                }
                if (snap.unreadCount > 0) {
                    if (sb.length() > 0) sb.append(" · ");
                    sb.append(getString(R.string.task_summary_unread, snap.unreadCount));
                }
                taskBoardSummary.setText(sb.toString());
            }
        }
        if (btnClearAllTasks != null) {
            btnClearAllTasks.setVisibility(snap.totalCount() > 0 ? View.VISIBLE : View.GONE);
        }
        if (taskSearchInput != null) {
            taskSearchInput.setVisibility(snap.totalCount() > 0 ? View.VISIBLE : View.GONE);
        }
        if (taskBoardEmpty != null) {
            taskBoardEmpty.setVisibility(snap.totalCount() == 0 ? View.VISIBLE : View.GONE);
        }

        taskList.removeAllViews();
        if (snap.totalCount() == 0) return;

        Context tc = themedContext();
        List<TaskBoardStore.TaskBrief> inProgress = new ArrayList<>();
        List<TaskBoardStore.TaskBrief> done = new ArrayList<>();
        String search = taskSearchInput != null && taskSearchInput.getText() != null
                ? taskSearchInput.getText().toString().trim().toLowerCase(Locale.ROOT)
                : "";
        for (TaskBoardStore.TaskBrief b : snap.tasks) {
            if (!search.isEmpty()) {
                Account taskAccount = store.findById(b.accountId);
                String accountName = taskAccount != null ? taskAccount.name : "";
                String haystack = (localizeTaskText(b.title) + " " + localizeTaskText(b.summary) + " " + accountName)
                        .toLowerCase(Locale.ROOT);
                if (!haystack.contains(search)) continue;
            }
            if (b.state == TaskBoardStore.State.COMPLETED) done.add(b);
            else inProgress.add(b);
        }
        if (inProgress.isEmpty() && done.isEmpty()) {
            TextView noResults = new TextView(tc);
            noResults.setText(R.string.task_search_no_results);
            noResults.setTextColor(ContextCompat.getColor(tc, R.color.text_muted));
            noResults.setTextSize(12f);
            noResults.setGravity(Gravity.CENTER);
            noResults.setPadding(dp(18), dp(20), dp(18), dp(20));
            taskList.addView(noResults);
            return;
        }
        if (!inProgress.isEmpty()) {
            taskList.addView(makeTaskSectionHeader(tc, getString(R.string.task_section_in_progress, inProgress.size())));
            for (TaskBoardStore.TaskBrief b : inProgress) {
                taskList.addView(makeTaskCard(tc, b));
            }
        }
        if (!done.isEmpty()) {
            taskList.addView(makeTaskSectionHeader(tc, getString(R.string.task_section_completed, done.size())));
            for (TaskBoardStore.TaskBrief b : done) {
                taskList.addView(makeTaskCard(tc, b));
            }
        }
    }

    private View makeTaskSectionHeader(Context tc, String title) {
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(ContextCompat.getColor(tc, R.color.text_muted));
        tv.setTextSize(11f);
        tv.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(4);
        lp.bottomMargin = dp(6);
        lp.leftMargin = dp(4);
        tv.setLayoutParams(lp);
        return tv;
    }

    private View makeTaskCard(Context tc, TaskBoardStore.TaskBrief brief) {
        int textPrimary = ContextCompat.getColor(tc, R.color.text_primary);
        int textMuted = ContextCompat.getColor(tc, R.color.text_muted);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
        card.setAlpha(brief.isRead ? 0.78f : 1f);
        card.setPadding(dp(11), dp(9), dp(9), dp(9));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = dp(8);
        card.setLayoutParams(clp);

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        Account acct = store.findById(brief.accountId);
        if (acct != null) {
            topRow.addView(makeTile(tc, acct, dp(22), 11f));
            View gap = new View(this);
            topRow.addView(gap, new LinearLayout.LayoutParams(dp(6), 1));
        }

        TextView accName = new TextView(this);
        accName.setText(acct != null ? acct.name : getString(R.string.task_account_fallback, brief.accountId));
        accName.setTextColor(textPrimary);
        accName.setTextSize(12f);
        accName.setTypeface(null, Typeface.BOLD);
        accName.setMaxLines(1);
        accName.setEllipsize(TextUtils.TruncateAt.END);
        topRow.addView(accName, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        String statusLabel;
        int statusColor;
        if (brief.state == TaskBoardStore.State.NEEDS_REVIEW) {
            statusLabel = getString(R.string.task_status_review);
            statusColor = 0xFFD97706;
        } else if (brief.evicted) {
            statusLabel = getString(R.string.task_status_evicted);
            statusColor = 0xFF64748B;
        } else if (brief.state == TaskBoardStore.State.COMPLETED) {
            statusLabel = getString(R.string.task_status_completed);
            statusColor = 0xFF16A34A;
        } else {
            statusLabel = getString(R.string.task_status_running);
            statusColor = 0xFF404040;
        }
        TextView badge = new TextView(this);
        badge.setText(statusLabel);
        badge.setTextColor(0xFFFFFFFF);
        badge.setTextSize(10f);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setPadding(dp(7), dp(2), dp(7), dp(2));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setShape(GradientDrawable.RECTANGLE);
        badgeBg.setCornerRadius(dp(6));
        badgeBg.setColor(statusColor);
        badge.setBackground(badgeBg);
        topRow.addView(badge);
        if (!brief.isRead) {
            TextView unreadBadge = new TextView(this);
            unreadBadge.setText(R.string.task_status_unread);
            unreadBadge.setTextColor(0xFFFFFFFF);
            unreadBadge.setTextSize(10f);
            unreadBadge.setTypeface(null, Typeface.BOLD);
            unreadBadge.setPadding(dp(7), dp(2), dp(7), dp(2));
            GradientDrawable unreadBg = new GradientDrawable();
            unreadBg.setShape(GradientDrawable.RECTANGLE);
            unreadBg.setCornerRadius(dp(6));
            unreadBg.setColor(0xFF2563EB);
            unreadBadge.setBackground(unreadBg);
            LinearLayout.LayoutParams unreadLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            unreadLp.leftMargin = dp(4);
            topRow.addView(unreadBadge, unreadLp);
        }

        TextView btnRemove = new TextView(this);
        btnRemove.setText("×");
        btnRemove.setTextColor(textMuted);
        btnRemove.setTextSize(16f);
        btnRemove.setTypeface(null, Typeface.BOLD);
        btnRemove.setGravity(Gravity.CENTER);
        btnRemove.setMinWidth(dp(26));
        btnRemove.setPadding(dp(4), 0, dp(4), 0);
        btnRemove.setOnClickListener(v -> {
            taskBoard.remove(brief.key);
            renderTaskBoard();
        });
        topRow.addView(btnRemove);

        card.addView(topRow);

        TextView titleView = new TextView(this);
        titleView.setText(localizeTaskText(brief.title));
        titleView.setTextColor(textPrimary);
        titleView.setTextSize(13f);
        titleView.setTypeface(null, brief.isRead ? Typeface.NORMAL : Typeface.BOLD);
        titleView.setMaxLines(2);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(5);
        titleView.setLayoutParams(tlp);
        card.addView(titleView);

        if (brief.summary != null && !brief.summary.isEmpty()) {
            TextView summaryView = new TextView(this);
            summaryView.setText(localizeTaskText(brief.summary));
            summaryView.setTextColor(textMuted);
            summaryView.setTextSize(11.5f);
            summaryView.setMaxLines(2);
            summaryView.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(2);
            summaryView.setLayoutParams(slp);
            card.addView(summaryView);
        }

        if (sharedSpaceEnabled && sharedSpace != null
                && !SharedHandoff.Target.conversationUrl(brief.chatUrl).isEmpty()) {
            TextView handoff = new TextView(tc);
            handoff.setText(R.string.shared_handoff_start);
            handoff.setTextColor(ContextCompat.getColor(tc, R.color.btn_gray_text));
            handoff.setTextSize(12f);
            handoff.setGravity(Gravity.CENTER_VERTICAL);
            handoff.setPadding(dp(8), 0, dp(8), 0);
            handoff.setMinHeight(dp(40));
            handoff.setOnClickListener(v -> startTaskHandoff(brief));
            card.addView(handoff, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        card.setOnClickListener(v -> openTaskBrief(brief));
        return card;
    }

    private void openTaskBrief(TaskBoardStore.TaskBrief brief) {
        openTaskConversation(brief.accountId, brief.chatUrl, brief.key, null);
    }

    private void openTaskConversation(long accountId, String url, String taskKey, Runnable afterOpen) {
        pendingTaskOpen = null;
        Account a = store.findById(accountId);
        if (a == null || a.hibernated) {
            toast(getString(R.string.toast_account_missing));
            return;
        }
        String targetUrl = TaskBoardStore.normalizeChatUrl(url);
        if (targetUrl.isEmpty() || !MuseUrlHelper.isMusePage(targetUrl)) {
            toast(getString(R.string.toast_task_target_unavailable));
            return;
        }
        // 统一先经 switchToInternal（处理跨进程交接、离场页暂停与代理切换），绝不在切号前私自创建目标 WebView
        SwitchResult res = switchToInternal(a.id, false, targetUrl, false);
        if (res == SwitchResult.RESTART_PENDING) {
            return;
        }
        if (res != SwitchResult.READY || currentWebView == null) {
            toast(getString(R.string.toast_task_target_unavailable));
            return;
        }
        WebView taskTarget = currentWebView;
        long attemptId = ++taskOpenAttemptCounter;
        pendingTaskOpen = new TaskOpenAttempt(attemptId, a.id, taskKey, targetUrl, taskTarget, afterOpen);
        mainHandler.postDelayed(() -> {
            TaskOpenAttempt pending = pendingTaskOpen;
            if (pending != null && pending.id == attemptId) {
                pendingTaskOpen = null;
                if (afterOpen != null) toast(getString(R.string.toast_task_target_unavailable));
            }
        }, 20_000L);

        String curNorm = TaskBoardStore.normalizeChatUrl(taskTarget.getUrl());
        if (targetUrl.equals(curNorm) && Boolean.TRUE.equals(webLoaded.get((int) a.id))
                && !webErrored.get((int) a.id, false)) {
            confirmPendingTaskOpen(taskTarget, a.id, targetUrl);
            return;
        }
    }

    private void confirmPendingTaskOpen(WebView view, long accountId, String url) {
        TaskOpenAttempt pending = pendingTaskOpen;
        if (pending == null || pending.webView != view || pending.accountId != accountId
                || store.getCurrentId() != accountId || currentWebView != view
                || webErrored.get((int) accountId, false)) return;
        String normalized = TaskBoardStore.normalizeChatUrl(url);
        if (!pending.targetUrl.equals(normalized)
                || !pending.targetUrl.equals(TaskBoardStore.normalizeChatUrl(view.getUrl()))) {
            return;
        }
        pendingTaskOpen = null;
        if (!TextUtils.isEmpty(pending.taskKey) && taskBoard.markRead(pending.taskKey, System.currentTimeMillis())) {
            renderTaskBoard();
        }
        if (pending.afterOpen != null) pending.afterOpen.run();
    }

    private void clearPendingTaskOpen(WebView view, long accountId) {
        TaskOpenAttempt pending = pendingTaskOpen;
        if (pending != null && pending.webView == view && pending.accountId == accountId) {
            pendingTaskOpen = null;
        }
    }

    private String query() {
        return searchInput != null ? searchInput.getText().toString().trim() : "";
    }

    /** 按 名称 + 标签 过滤（忽略大小写，空 query 全匹配） */
    private boolean matches(Account a, String q) {
        if (q.isEmpty()) return true;
        String key = q.toLowerCase();
        if (a.name.toLowerCase().contains(key)) return true;
        for (String t : a.tags) {
            if (t.toLowerCase().contains(key)) return true;
        }
        return false;
    }

    private void showSplashFor(Account a) {
        Boolean loaded = webLoaded.get((int) a.id);
        if (loaded != null && loaded && webViews.get(a.id) != null
                && !webErrored.get((int) a.id, false)) {
            hideSplash();
            return;
        }
        splashName.setText(a.name);
        splash.setVisibility(View.VISIBLE);
        if (splashTile != null) {
            splashTile.animate().cancel();
            splashTile.setAlpha(1f);
            splashTile.animate().alpha(0.45f).setDuration(700)
                    .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
                    .withEndAction(new Runnable() {
                        @Override public void run() {
                            if (splash.getVisibility() == View.VISIBLE) {
                                splashTile.animate().alpha(1f).setDuration(700)
                                        .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
                                        .withEndAction(this).start();
                            }
                        }
                    }).start();
        }
        splashShownAt = SystemClock.uptimeMillis();
        webContainer.removeCallbacks(hideSplashRunnable);
        webContainer.postDelayed(hideSplashRunnable, SPLASH_TIMEOUT_MS);
    }

    private void hideSplash() {
        webContainer.removeCallbacks(hideSplashRunnable);
        if (splashTile != null) { splashTile.animate().cancel(); splashTile.setAlpha(1f); }
        splash.setVisibility(View.GONE);
    }

    private View makeRailAvatar(Context tc, Account a) {
        boolean active = currentWebView != null && a.id == store.getCurrentId();

        FrameLayout row = new FrameLayout(this);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        rlp.topMargin = dp(2);
        rlp.bottomMargin = dp(2);
        row.setLayoutParams(rlp);

        // 左侧边缘高对比选中指示条（类似 Discord / Slack，收缩态一眼辨认当前会话）
        if (active) {
            View bar = new View(this);
            bar.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_indicator));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    Math.max(dp(4), Math.round(getResources().getDisplayMetrics().density * 3.5f)),
                    dp(24),
                    Gravity.START | Gravity.CENTER_VERTICAL);
            row.addView(bar, blp);
        }

        // 外框 44dp + 内头像 36dp，留出完整 2dp 蓝环 + 2dp 呼吸间距，不再被头像本体遮挡
        FrameLayout wrap = new FrameLayout(this);
        wrap.setBackground(ContextCompat.getDrawable(tc,
                active ? R.drawable.bg_rail_active : R.drawable.bg_rail_btn));
        row.addView(wrap, new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER));

        View tile = makeTile(tc, a, dp(36), 19f);
        if (!active) {
            tile.setAlpha(darkTheme ? 0.68f : 0.82f);
        }
        wrap.addView(tile, new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));

        View dot = new View(this);
        dot.setBackground(ContextCompat.getDrawable(tc,
                a.logged ? R.drawable.bg_dot_on : R.drawable.bg_dot_off));
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(dp(11), dp(11),
                Gravity.BOTTOM | Gravity.END);
        dlp.rightMargin = dp(2);
        dlp.bottomMargin = dp(2);
        wrap.addView(dot, dlp);

        row.setOnClickListener(v -> switchTo(a.id, true));
        row.setOnLongClickListener(v -> {
            showAccountRowMenu(v, a);
            return true;
        });
        return row;
    }

    private View makeDrawerRow(Context tc, Account a) {
        int colorText = ContextCompat.getColor(tc, R.color.text_primary);
        int colorMuted = ContextCompat.getColor(tc, R.color.text_muted);
        int colorDim = ContextCompat.getColor(tc, R.color.text_dim);
        int colorIcon = ContextCompat.getColor(tc, R.color.icon_gray);
        int colorGreen = ContextCompat.getColor(tc, R.color.green);
        int colorDotOff = ContextCompat.getColor(tc, R.color.dot_off);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(9), dp(10), dp(9));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(4);
        row.setLayoutParams(rlp);

        // 删除确认态
        if (confirmDelId == a.id) {
            row.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_row));
            TextView msg = new TextView(this);
            msg.setText(getString(R.string.confirm_delete_fmt, a.name));
            msg.setTextColor(colorText);
            msg.setTextSize(11.5f);
            msg.setLineSpacing(dp(2), 1f);
            row.addView(msg, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(makeTextBtn(tc, getString(R.string.btn_delete), true,
                    v -> deleteAccount(a.id)));
            row.addView(makeTextBtn(tc, getString(R.string.btn_cancel), false,
                    v -> {
                        confirmDelId = -1;
                        renderAccounts();
                    }));
            return row;
        }

        // 重命名编辑态
        if (editId == a.id) {
            row.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_row));
            row.addView(makeTile(tc, a, dp(40), 20f));

            EditText input = new EditText(this);
            input.setText(a.name);
            input.setTextColor(colorText);
            input.setHintTextColor(colorDim);
            input.setHint(R.string.rename_hint);
            input.setTextSize(13.5f);
            input.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rename));
            input.setSingleLine(true);
            input.setInputType(InputType.TYPE_CLASS_TEXT);
            input.setImeOptions(EditorInfo.IME_ACTION_DONE);
            input.setPadding(dp(10), dp(7), dp(10), dp(7));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            ilp.leftMargin = dp(8);
            input.setLayoutParams(ilp);
            input.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    commitRename(a.id);
                    return true;
                }
                return false;
            });
            row.addView(input);
            renameInput = input;

            row.addView(makeIconBtn(tc, R.drawable.ic_check, 0xFFFFFFFF, R.drawable.bg_editbtn_ok,
                    getString(R.string.cd_rename), v -> commitRename(a.id)));
            row.addView(makeIconBtn(tc, R.drawable.ic_close, colorIcon, R.drawable.bg_editbtn,
                    getString(R.string.btn_cancel), v -> {
                        editId = -1;
                        renderAccounts();
                    }));
            row.post(() -> {
                input.requestFocus();
                input.selectAll();
            });
            return row;
        }

        // 常规态：外层纵向卡片（上方为头像+标题+更多按钮，已登录账号在图标下方展示周额进度条与剩余词元）
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(Gravity.NO_GRAVITY);
        row.setBackground(ContextCompat.getDrawable(tc,
                (currentWebView != null && a.id == store.getCurrentId())
                        ? R.drawable.bg_row_active : R.drawable.bg_row));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        topRow.addView(makeTile(tc, a, dp(40), 20f));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ilp.leftMargin = dp(11);
        info.setLayoutParams(ilp);

        TextView name = new TextView(this);
        name.setText(a.name);
        name.setTextColor(colorText);
        name.setTextSize(14.5f);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(name);

        String status = getString(a.logged ? R.string.status_logged : R.string.status_not_logged);
        SpannableString ss = new SpannableString("●  " + status);
        ss.setSpan(new ForegroundColorSpan(a.logged ? colorGreen : colorDotOff),
                0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView sub = new TextView(this);
        sub.setText(ss);
        sub.setTextColor(colorMuted);
        sub.setTextSize(11.5f);
        sub.setPadding(0, dp(3), 0, 0);
        sub.setMaxLines(1);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(sub);

        topRow.addView(info);
        topRow.addView(makeIconBtn(tc, R.drawable.ic_more, colorIcon, R.drawable.bg_rail_btn,
                getString(R.string.cd_more_actions), v -> showAccountRowMenu(v, a)));
        row.addView(topRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (a.logged) {
            AccountProfileSyncHelper.DrawerQuotaState qs = resolveDrawerQuotaState(
                    a, null, System.currentTimeMillis());
            row.addView(buildDrawerQuotaBar(tc, qs, false));
        }

        // 长按拖动排序（拖动框架不可用或取消时弹出上移/下移菜单兜底）
        row.setTag(a.id);
        row.setOnLongClickListener(v -> {
            ClipData clip = ClipData.newPlainText("muse-account", String.valueOf(a.id));
            draggingAccountId = a.id;
            dragDropHandled = false;
            boolean started = v.startDragAndDrop(clip, new View.DragShadowBuilder(v), v, 0);
            if (started) {
                v.setAlpha(0.5f);
            } else {
                draggingAccountId = -1;
                showReorderMenu(a);
            }
            return true;
        });

        row.setOnClickListener(v -> switchTo(a.id, true));
        return row;
    }

    private AccountProfileSyncHelper.DrawerQuotaState resolveDrawerQuotaState(
            Account a, MergedPoolStore.PoolMemberStats st, long now) {
        int weeklyPct = a != null ? a.weeklyPercentUsed : -1;
        long resetAt = a != null ? a.weeklyResetAtMs : 0L;
        boolean exhaustedOverride = false;
        String topupLabel = a != null && a.topupLabel != null ? a.topupLabel : "";
        long topupBalance = a != null ? a.topupBalance : -1L;
        if (st != null) {
            if (st.weeklyPercentUsed >= 0) {
                weeklyPct = MergedPoolStore.effectiveWeeklyPercent(st, now);
                // 保留未来刷新时间戳以便侧栏展示「M月d日刷新」；已过期则清零避免重复折算
                long stReset = st.weeklyResetAtMs > now ? st.weeklyResetAtMs : 0L;
                long acctReset = (a != null && a.weeklyResetAtMs > now) ? a.weeklyResetAtMs : 0L;
                resetAt = stReset > 0L ? stReset : acctReset;
                exhaustedOverride = MergedPoolStore.isWeeklyExhausted(st, now);
            }
            if (st.topupLabel != null && !st.topupLabel.trim().isEmpty()) {
                topupLabel = st.topupLabel.trim();
            }
            if (st.topupBalance >= 0L) {
                topupBalance = st.topupBalance;
            }
        }
        return AccountProfileSyncHelper.buildDrawerQuotaState(
                weeklyPct, resetAt, exhaustedOverride, topupLabel, topupBalance,
                now, isEffectiveChinese());
    }

    /** 侧栏展开态：在已登录账号图标下方展示周额进度条、刷新日期与剩余词元。 */
    private View buildDrawerQuotaBar(Context tc, AccountProfileSyncHelper.DrawerQuotaState qs, boolean compact) {
        int colorText = ContextCompat.getColor(tc, R.color.text_primary);
        int colorMuted = ContextCompat.getColor(tc, R.color.text_muted);
        int colorDim = ContextCompat.getColor(tc, R.color.text_dim);
        int colorBlue = ContextCompat.getColor(tc, R.color.blue);

        LinearLayout wrap = new LinearLayout(tc);
        wrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.topMargin = dp(compact ? 6 : 8);
        wrap.setLayoutParams(wlp);

        // 顶部文字行：左为周额百分比 + 刷新日期，右为剩余词元（xxxB）
        LinearLayout labels = new LinearLayout(tc);
        labels.setOrientation(LinearLayout.HORIZONTAL);
        labels.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvWeekly = new TextView(tc);
        tvWeekly.setTextSize(compact ? 9.5f : 10.5f);
        tvWeekly.setMaxLines(1);
        tvWeekly.setEllipsize(TextUtils.TruncateAt.END);
        int primaryWeeklyColor;
        if (!qs.weeklyKnown) {
            primaryWeeklyColor = colorDim;
        } else if (qs.weeklyExhausted) {
            primaryWeeklyColor = 0xFFF87171;
        } else if (qs.weeklyRemainingPercent <= 20) {
            primaryWeeklyColor = 0xFFF59E0B;
        } else {
            primaryWeeklyColor = colorText;
        }
        if (qs.weeklyKnown && !qs.resetDayLabel.isEmpty()) {
            String suffix = " · " + qs.resetDayLabel;
            int idx = qs.weeklyLabel.indexOf(suffix);
            if (idx > 0) {
                SpannableString wSpan = new SpannableString(qs.weeklyLabel);
                wSpan.setSpan(new ForegroundColorSpan(primaryWeeklyColor), 0, idx, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                wSpan.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), 0, idx, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                wSpan.setSpan(new ForegroundColorSpan(colorMuted), idx, qs.weeklyLabel.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                tvWeekly.setText(wSpan);
            } else {
                tvWeekly.setText(qs.weeklyLabel);
                tvWeekly.setTextColor(primaryWeeklyColor);
                tvWeekly.setTypeface(null, Typeface.BOLD);
            }
        } else {
            tvWeekly.setText(qs.weeklyLabel);
            tvWeekly.setTextColor(primaryWeeklyColor);
            if (qs.weeklyKnown) {
                tvWeekly.setTypeface(null, Typeface.BOLD);
            }
        }
        labels.addView(tvWeekly, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvTokens = new TextView(tc);
        tvTokens.setText(qs.tokenLabel);
        tvTokens.setTextSize(compact ? 9.5f : 10.5f);
        tvTokens.setMaxLines(1);
        tvTokens.setEllipsize(TextUtils.TruncateAt.END);
        if (!qs.extraQuotaB.isEmpty()) {
            tvTokens.setTextColor(darkTheme ? 0xFF60A5FA : 0xFF2563EB);
            tvTokens.setTypeface(null, Typeface.BOLD);
        } else {
            tvTokens.setTextColor(colorDim);
        }
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(8);
        labels.addView(tvTokens, tlp);

        wrap.addView(labels, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 底部圆角进度条（展示剩余周额比例）
        int barHeight = dp(compact ? 4 : 5);
        LinearLayout track = new LinearLayout(tc);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setWeightSum(100f);
        int trackColor = qs.weeklyExhausted
                ? (darkTheme ? 0xFF3A2226 : 0xFFFDE8E8)
                : (darkTheme ? 0xFF282C36 : 0xFFE2E6EE);
        track.setBackground(makePillDrawable(trackColor, 3));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, barHeight);
        barLp.topMargin = dp(compact ? 3 : 4);
        track.setLayoutParams(barLp);

        if (qs.weeklyKnown && qs.weeklyRemainingPercent > 0) {
            int rem = Math.min(100, qs.weeklyRemainingPercent);
            int fillColor = rem <= 20 ? 0xFFF59E0B : colorBlue;
            View fill = new View(tc);
            fill.setBackground(makePillDrawable(fillColor, 3));
            fill.setMinimumWidth(dp(4));
            track.addView(fill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, (float) rem));
            if (rem < 100) {
                View empty = new View(tc);
                track.addView(empty, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, (float) (100 - rem)));
            }
        }
        wrap.addView(track);
        return wrap;
    }

    /** 抽屉账号列表的拖动落点处理（跳过非独立账号行，兼容联合工作组卡片）。 */
    private boolean onAccountListDrag(View v, DragEvent event) {
        if (accountList == null) return false;
        switch (event.getAction()) {
            case DragEvent.ACTION_DRAG_STARTED: {
                ClipDescription desc = event.getClipDescription();
                return desc != null && "muse-account".equals(desc.getLabel());
            }
            case DragEvent.ACTION_DRAG_LOCATION: {
                for (int i = 0; i < accountList.getChildCount(); i++) {
                    View child = accountList.getChildAt(i);
                    if (!(child.getTag() instanceof Long)) continue;
                    child.setAlpha(event.getY() < child.getTop() + child.getHeight() / 2f ? 0.5f : 1f);
                }
                return true;
            }
            case DragEvent.ACTION_DRAG_EXITED: {
                for (int i = 0; i < accountList.getChildCount(); i++) {
                    View child = accountList.getChildAt(i);
                    if (child.getTag() instanceof Long) child.setAlpha(1f);
                }
                return true;
            }
            case DragEvent.ACTION_DROP: {
                long id = -1;
                try {
                    CharSequence text = event.getClipData().getItemAt(0).getText();
                    if (text != null) id = Long.parseLong(text.toString());
                } catch (Exception ignored) {
                }
                dragDropHandled = true;
                draggingAccountId = -1;
                if (id >= 0) {
                    store.move(id, dropTargetIndex(event.getY(), id));
                }
                renderAccounts();
                return true;
            }
            case DragEvent.ACTION_DRAG_ENDED: {
                long id = draggingAccountId;
                draggingAccountId = -1;
                renderAccounts();
                if (!dragDropHandled && id >= 0) {
                    Account a = store.findById(id);
                    if (a != null) showReorderMenu(a);
                }
                return true;
            }
            default:
                return false;
        }
    }

    private int dropTargetIndex(float y, long draggedId) {
        if (accountList == null) return Math.max(0, store.all().size() - 1);
        for (int i = 0; i < accountList.getChildCount(); i++) {
            View child = accountList.getChildAt(i);
            Object tag = child.getTag();
            if (!(tag instanceof Long)) continue;
            long childId = (Long) tag;
            if (childId == draggedId) continue;
            if (y < child.getTop() + child.getHeight() / 2f) {
                for (int j = 0; j < store.all().size(); j++) {
                    if (store.all().get(j).id == childId) return j;
                }
            }
        }
        return Math.max(0, store.all().size() - 1);
    }

    /** 排序菜单：上移 / 下移 / 移到最前面 / 移到最后面 */
    private void showReorderMenu(Account a) {
        CharSequence[] items = new CharSequence[]{
                getString(R.string.reorder_move_left),
                getString(R.string.reorder_move_right),
                getString(R.string.reorder_move_start),
                getString(R.string.reorder_move_end)};
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.reorder_title, a.name))
                .setItems(items, (dialog, which) -> {
                    boolean ok;
                    if (which == 0) ok = store.moveUp(a.id);
                    else if (which == 1) ok = store.moveDown(a.id);
                    else if (which == 2) ok = store.move(a.id, 0);
                    else ok = store.move(a.id, store.all().size() - 1);
                    if (ok) renderAccounts();
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private static final class OverflowMenuItem {
        final String label;
        final String badge;
        final boolean badgeActive;
        final boolean destructive;
        final boolean dividerBefore;
        final Runnable action;

        OverflowMenuItem(String label, String badge, boolean badgeActive, boolean destructive,
                         boolean dividerBefore, Runnable action) {
            this.label = label;
            this.badge = badge;
            this.badgeActive = badgeActive;
            this.destructive = destructive;
            this.dividerBefore = dividerBefore;
            this.action = action;
        }
    }

    private void showOverflowMenuPopup(View anchor, List<OverflowMenuItem> items) {
        showSheetMenu(items, null, null, null);
    }

    /** 底部面板菜单：抓手 + 可选账号头（头像/名字/额度）+ 操作行，危险操作红色。 */
    private void showSheetMenu(List<OverflowMenuItem> items, View headerTile,
                               String headerName, String headerSub) {
        if (items == null || items.isEmpty() || isFinishing() || isDestroyed()) return;
        Context tc = themedContext();
        int textPrimary = ContextCompat.getColor(tc, R.color.text_primary);
        int textMuted = ContextCompat.getColor(tc, R.color.text_muted);
        int danger = ContextCompat.getColor(tc, R.color.danger);

        LinearLayout sheet = new LinearLayout(tc);
        sheet.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ContextCompat.getColor(tc, R.color.sheet_bg));
        bg.setCornerRadii(new float[]{dp(24), dp(24), dp(24), dp(24), 0, 0, 0, 0});
        sheet.setBackground(bg);
        sheet.setPadding(dp(16), dp(10), dp(16), dp(18));

        View handle = new View(tc);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setColor(ContextCompat.getColor(tc, R.color.dot_off));
        handleBg.setCornerRadius(dp(99));
        handle.setBackground(handleBg);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(40), dp(4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(12);
        sheet.addView(handle, hlp);

        if (headerName != null) {
            LinearLayout header = new LinearLayout(tc);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.setPadding(dp(4), dp(2), dp(4), dp(14));
            if (headerTile != null) {
                headerTile.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
                header.addView(headerTile);
            }
            LinearLayout texts = new LinearLayout(tc);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tlp.leftMargin = dp(12);
            texts.setLayoutParams(tlp);
            TextView tvName = new TextView(tc);
            tvName.setText(headerName);
            tvName.setTextColor(textPrimary);
            tvName.setTextSize(17f);
            tvName.setTypeface(null, Typeface.BOLD);
            tvName.setMaxLines(1);
            tvName.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(tvName);
            if (headerSub != null && !headerSub.isEmpty()) {
                TextView tvSub = new TextView(tc);
                tvSub.setText(headerSub);
                tvSub.setTextColor(textMuted);
                tvSub.setTextSize(12f);
                texts.addView(tvSub);
            }
            header.addView(texts);
            sheet.addView(header);
        }

        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        ScrollView scroll = new ScrollView(tc);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout rows = new LinearLayout(tc);
        rows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(rows);
        sheet.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        for (OverflowMenuItem item : items) {
            if (item.dividerBefore) {
                View div = new View(tc);
                div.setBackgroundColor(ContextCompat.getColor(tc, R.color.line));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
                dlp.setMargins(dp(4), dp(6), dp(4), dp(6));
                rows.addView(div, dlp);
            }
            LinearLayout row = new LinearLayout(tc);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(8), dp(6), dp(8), dp(6));
            row.setMinimumHeight(dp(52));
            row.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_row));
            row.setContentDescription(item.label);

            // 低饱和色块小图标（按标签稳定分配）
            TextView chip = new TextView(tc);
            String first = item.label == null || item.label.isEmpty()
                    ? "·" : item.label.substring(0, 1);
            chip.setText(item.destructive ? "!" : first);
            chip.setTextColor(0xFFFFFFFF);
            chip.setTextSize(13f);
            chip.setTypeface(null, Typeface.BOLD);
            chip.setGravity(Gravity.CENTER);
            chip.setIncludeFontPadding(false);
            GradientDrawable chipBg = new GradientDrawable();
            chipBg.setCornerRadius(dp(9));
            int[] chipColors = {0xFF7D9B76, 0xFF5B8A9E, 0xFFA98A5B, 0xFF8A7D9B, 0xFF9B7D7D, 0xFF6B8E8A};
            chipBg.setColor(item.destructive ? danger
                    : chipColors[Math.floorMod((item.label == null ? "" : item.label).hashCode(), chipColors.length)]);
            chip.setBackground(chipBg);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(30), dp(30));
            clp.rightMargin = dp(12);
            row.addView(chip, clp);

            TextView tv = new TextView(tc);
            tv.setText(item.label);
            tv.setTextColor(item.destructive ? danger : textPrimary);
            tv.setTextSize(15f);
            tv.setMaxLines(1);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(tv, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (item.badge != null && !item.badge.isEmpty()) {
                TextView pill = new TextView(tc);
                pill.setText(item.badge);
                pill.setTextSize(12f);
                pill.setTextColor(item.badgeActive
                        ? ContextCompat.getColor(tc, R.color.green) : textMuted);
                pill.setPadding(dp(6), dp(2), dp(2), dp(2));
                row.addView(pill);
            }
            TextView chevron = new TextView(tc);
            chevron.setText("›");
            chevron.setTextColor(ContextCompat.getColor(tc, R.color.text_dim));
            chevron.setTextSize(18f);
            chevron.setIncludeFontPadding(false);
            row.addView(chevron);

            row.setOnClickListener(v -> {
                dialog.dismiss();
                if (item.action != null) item.action.run();
            });
            rows.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        dialog.setContentView(sheet);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setGravity(Gravity.BOTTOM);
            w.setWindowAnimations(R.style.Animation_MuseLauncher_Sheet);
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            int width = Math.min(dm.widthPixels, dp(520));
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setDimAmount(0.35f);
        }
        dialog.show();
    }

    /** 侧栏「休眠组」折叠卡片：收纳已休眠并退出登录的账号，避免误触激活，点「登录」才移出休眠组。 */
    private View makeDrawerHibernatedGroupCard(Context tc, List<Account> hibernatedList, boolean forceExpanded) {
        int textPrimary = ContextCompat.getColor(tc, R.color.text_primary);
        int textMuted = ContextCompat.getColor(tc, R.color.text_muted);
        int colorDim = ContextCompat.getColor(tc, R.color.text_dim);
        int grayText = ContextCompat.getColor(tc, R.color.btn_gray_text);
        boolean expanded = forceExpanded || hibernatedGroupExpanded;

        LinearLayout outer = new LinearLayout(tc);
        outer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        olp.topMargin = dp(6);
        olp.bottomMargin = dp(6);
        outer.setLayoutParams(olp);

        LinearLayout header = new LinearLayout(tc);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_row));
        header.setPadding(dp(10), dp(9), dp(8), dp(9));

        TextView iconTile = new TextView(tc);
        iconTile.setText("Zz");
        iconTile.setTextColor(textMuted);
        iconTile.setTextSize(14f);
        iconTile.setTypeface(null, Typeface.BOLD);
        iconTile.setGravity(Gravity.CENTER);
        iconTile.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
        header.addView(iconTile, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout info = new LinearLayout(tc);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ilp.leftMargin = dp(10);
        ilp.rightMargin = dp(4);
        info.setLayoutParams(ilp);

        TextView tvName = new TextView(tc);
        tvName.setText(R.string.hibernate_group_title);
        tvName.setTextColor(textMuted);
        tvName.setTextSize(14f);
        tvName.setTypeface(Typeface.DEFAULT_BOLD);
        tvName.setMaxLines(1);
        info.addView(tvName);

        TextView tvSub = new TextView(tc);
        tvSub.setText(getString(R.string.hibernate_group_sub_fmt, hibernatedList.size()));
        tvSub.setTextColor(colorDim);
        tvSub.setTextSize(11.5f);
        tvSub.setPadding(0, dp(2), 0, 0);
        tvSub.setMaxLines(1);
        info.addView(tvSub);
        header.addView(info);

        TextView btnExpand = new TextView(tc);
        btnExpand.setText(expanded ? "▾" : "▸");
        btnExpand.setTextColor(grayText);
        btnExpand.setTextSize(12f);
        btnExpand.setGravity(Gravity.CENTER);
        btnExpand.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
        LinearLayout.LayoutParams expLp = new LinearLayout.LayoutParams(dp(26), dp(26));
        expLp.leftMargin = dp(4);
        btnExpand.setLayoutParams(expLp);
        View.OnClickListener toggle = v -> {
            hibernatedGroupExpanded = !hibernatedGroupExpanded;
            renderAccounts();
        };
        btnExpand.setOnClickListener(toggle);
        header.setOnClickListener(toggle);
        header.addView(btnExpand);
        outer.addView(header);

        if (expanded) {
            LinearLayout subWrap = new LinearLayout(tc);
            subWrap.setOrientation(LinearLayout.VERTICAL);
            subWrap.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
            subWrap.setPadding(dp(8), dp(6), dp(6), dp(6));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.leftMargin = dp(12);
            slp.topMargin = dp(4);
            subWrap.setLayoutParams(slp);

            for (Account a : hibernatedList) {
                subWrap.addView(makeHibernatedMemberRow(tc, a, textPrimary, textMuted, colorDim));
            }
            outer.addView(subWrap);
        }
        return outer;
    }

    private View makeHibernatedMemberRow(Context tc, Account a, int textPrimary, int textMuted, int colorDim) {
        int colorIcon = ContextCompat.getColor(tc, R.color.icon_gray);

        LinearLayout row = new LinearLayout(tc);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6), dp(6), dp(4), dp(6));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(3);
        row.setLayoutParams(rlp);

        // 删除确认态
        if (confirmDelId == a.id) {
            TextView msg = new TextView(tc);
            msg.setText(getString(R.string.confirm_delete_fmt, a.name));
            msg.setTextColor(textPrimary);
            msg.setTextSize(12f);
            row.addView(msg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(makeTextBtn(tc, getString(R.string.btn_delete), true, v -> deleteAccount(a.id)));
            row.addView(makeTextBtn(tc, getString(R.string.btn_cancel), false, v -> {
                confirmDelId = -1;
                renderAccounts();
            }));
            return row;
        }

        // 重命名编辑态
        if (editId == a.id) {
            View tile = makeTile(tc, a, dp(30), 14f);
            tile.setAlpha(0.65f);
            row.addView(tile);

            EditText input = new EditText(this);
            input.setText(a.name);
            input.setTextColor(textPrimary);
            input.setHintTextColor(colorDim);
            input.setHint(R.string.rename_hint);
            input.setTextSize(13f);
            input.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rename));
            input.setSingleLine(true);
            input.setInputType(InputType.TYPE_CLASS_TEXT);
            input.setImeOptions(EditorInfo.IME_ACTION_DONE);
            input.setPadding(dp(8), dp(6), dp(8), dp(6));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            ilp.leftMargin = dp(8);
            input.setLayoutParams(ilp);
            input.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    commitRename(a.id);
                    return true;
                }
                return false;
            });
            row.addView(input);
            renameInput = input;
            row.addView(makeIconBtn(tc, R.drawable.ic_check, 0xFFFFFFFF, R.drawable.bg_editbtn_ok,
                    getString(R.string.cd_rename), v -> commitRename(a.id)));
            row.addView(makeIconBtn(tc, R.drawable.ic_close, colorIcon, R.drawable.bg_editbtn,
                    getString(R.string.btn_cancel), v -> {
                        editId = -1;
                        renderAccounts();
                    }));
            row.post(() -> {
                input.requestFocus();
                input.selectAll();
            });
            return row;
        }

        View tile = makeTile(tc, a, dp(30), 14f);
        tile.setAlpha(0.6f);
        row.addView(tile);

        LinearLayout info = new LinearLayout(tc);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ilp.leftMargin = dp(8);
        ilp.rightMargin = dp(6);
        info.setLayoutParams(ilp);

        TextView tvName = new TextView(tc);
        tvName.setText(a.name);
        tvName.setTextColor(textMuted);
        tvName.setTextSize(12.5f);
        tvName.setTypeface(null, Typeface.BOLD);
        tvName.setMaxLines(1);
        tvName.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(tvName);

        TextView tvSub = new TextView(tc);
        tvSub.setText(R.string.hibernate_member_sub);
        tvSub.setTextColor(colorDim);
        tvSub.setTextSize(10f);
        tvSub.setMaxLines(1);
        tvSub.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(tvSub);
        row.addView(info);

        TextView btnLogin = new TextView(tc);
        btnLogin.setText(R.string.hibernate_btn_login);
        btnLogin.setTextColor(0xFFFFFFFF);
        btnLogin.setTextSize(11f);
        btnLogin.setTypeface(null, Typeface.BOLD);
        btnLogin.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_blue_btn));
        btnLogin.setPadding(dp(11), dp(5), dp(11), dp(5));
        btnLogin.setOnClickListener(v -> wakeHibernatedAccount(a.id));
        row.addView(btnLogin);

        row.addView(makeIconBtn(tc, R.drawable.ic_more, colorIcon, R.drawable.bg_rail_btn,
                getString(R.string.cd_more_actions), v -> showAccountRowMenu(v, a)));

        // 点击休眠行本身不自动激活，避免误触，仅提示点击「登录」按钮
        row.setOnClickListener(v -> toast(getString(R.string.toast_hibernate_tap_hint, a.name)));
        return row;
    }

    private void showAccountRowMenu(View anchor, Account a) {
        if (a == null) return;
        List<OverflowMenuItem> items = new ArrayList<>();
        if (a.hibernated) {
            items.add(new OverflowMenuItem(getString(R.string.hibernate_menu_login), null, false, false, false,
                    () -> wakeHibernatedAccount(a.id)));
        } else {
            items.add(new OverflowMenuItem(getString(R.string.cd_reconnect), null, false, false, false,
                    () -> reconnectAccount(a.id)));
            items.add(new OverflowMenuItem(getString(R.string.cd_clear_account_cache), null, false, false, false,
                    () -> clearAccountCache(a.id)));
            items.add(new OverflowMenuItem(getString(R.string.cd_sync_profile), null, false, false, false,
                    () -> syncAccountProfileOnline(a.id)));
            items.add(new OverflowMenuItem(getString(R.string.cd_disconnect_account), null, false, false, false,
                    () -> disconnectAccount(a.id)));
        }
        items.add(new OverflowMenuItem(getString(R.string.cd_config), null, false, false, false,
                () -> openConfig(a.id)));
        items.add(new OverflowMenuItem(getString(R.string.cd_rename), null, false, false, false,
                () -> showRenameAccountDialog(a)));
        if (!a.hibernated && store != null && store.all().size() > 1) {
            items.add(new OverflowMenuItem(getString(R.string.cd_reorder), null, false, false, false,
                    () -> showReorderMenu(a)));
        }
        items.add(new OverflowMenuItem(getString(R.string.cd_delete), null, false, true, true,
                () -> showDeleteAccountDialog(a)));
        Context tc = themedContext();
        int rem = standaloneQuotaRemaining(a.id, System.currentTimeMillis());
        showSheetMenu(items, AvatarTile.createCircular(tc, dp(44), 16f, a), a.name,
                rem >= 0 ? getString(R.string.bottom_account_remaining_fmt, rem)
                        : getString(R.string.bottom_account_remaining_unknown));
    }

    private void showRenameAccountDialog(Account a) {
        EditText input = new EditText(this);
        input.setText(a.name);
        input.setSingleLine(true);
        input.setHint(R.string.rename_hint);
        input.setSelection(input.getText().length());
        int pad = dp(20);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(pad, dp(8), pad, 0);
        wrap.addView(input);
        new AlertDialog.Builder(this)
                .setTitle(R.string.cd_rename)
                .setView(wrap)
                .setPositiveButton(R.string.config_save, (d, w) -> {
                    String raw = input.getText().toString().trim();
                    if (raw.isEmpty() || raw.equals(a.name)) return;
                    if (store.rename(a.id, raw)) {
                        renderAccounts();
                        toast(getString(R.string.toast_renamed, raw));
                    }
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
        input.post(() -> { input.requestFocus(); input.selectAll(); });
    }

    private void showDeleteAccountDialog(Account a) {
        List<OverflowMenuItem> items = new ArrayList<>();
        items.add(new OverflowMenuItem(getString(R.string.btn_delete), null, false, true, false,
                () -> deleteAccount(a.id)));
        items.add(new OverflowMenuItem(getString(R.string.btn_cancel), null, false, false, true, null));
        Context tc = themedContext();
        showSheetMenu(items, AvatarTile.createCircular(tc, dp(44), 16f, a), a.name,
                getString(R.string.confirm_delete_fmt, a.name));
    }

    private void showRenamePoolDialog(MergedPoolStore.MergedAccountPool pool) {
        EditText input = new EditText(this);
        input.setText(pool.name);
        input.setSingleLine(true);
        input.setHint(R.string.rename_hint);
        int pad = dp(20);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(pad, dp(8), pad, 0);
        wrap.addView(input);
        new AlertDialog.Builder(this)
                .setTitle(R.string.cd_rename)
                .setView(wrap)
                .setPositiveButton(R.string.config_save, (d, w) -> {
                    String raw = input.getText().toString().trim();
                    if (mergedPools == null || raw.isEmpty() || raw.equals(pool.name)) return;
                    if (mergedPools.renamePool(pool.id, raw)) {
                        renderAccounts();
                        refreshMergedPoolBar();
                        toast(getString(R.string.toast_renamed, raw));
                    } else {
                        toast(getString(R.string.toast_config_save_failed));
                    }
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
        input.post(() -> { input.requestFocus(); input.selectAll(); });
    }

    /** 底部合并池长按菜单：池卡片操作 + 池调度条操作合并，不丢功能。 */
    private void showBottomPoolMenu(View anchor, MergedPoolStore.MergedAccountPool pool) {
        if (pool == null) return;
        String onText = getString(R.string.gs_state_on);
        String offText = getString(R.string.gs_state_off);
        List<OverflowMenuItem> items = new ArrayList<>();
        items.add(new OverflowMenuItem(getString(R.string.pool_menu_new_chat), null, false, false, false,
                () -> startMergedPoolNewChat(pool.id)));
        items.add(new OverflowMenuItem(getString(R.string.pool_menu_manual_handoff), null, false, false, false,
                () -> performMergedPoolHandoff(pool.id, false, "manual", false)));
        items.add(new OverflowMenuItem(getString(R.string.pool_menu_history), null, false, false, false,
                () -> showMergedPoolHistoryDialog(pool)));
        items.add(new OverflowMenuItem(getString(R.string.pool_menu_config), null, false, false, true,
                () -> openPoolConfig(pool.id)));
        items.add(new OverflowMenuItem(getString(R.string.cd_rename), null, false, false, false,
                () -> showRenamePoolDialog(pool)));
        items.add(new OverflowMenuItem(getString(R.string.pool_btn_edit_members), null, false, false, false,
                () -> showEditMergedPoolDialog(pool)));
        items.add(new OverflowMenuItem(
                getString(R.string.pool_menu_auto_fmt, "").replace("：", "").replace(":", "").trim(),
                pool.autoHandoffOnQuota ? onText : offText,
                pool.autoHandoffOnQuota, false, true, () -> {
            if (mergedPools == null) return;
            mergedPools.setAutoHandoffOnQuota(pool.id, !pool.autoHandoffOnQuota);
            refreshMergedPoolBar();
            MergedPoolStore.MergedAccountPool fp = mergedPools.getPool(pool.id);
            if (fp != null && currentWebView != null) syncQuotaGuardForWebView(currentWebView, fp, store.getCurrentId());
        }));
        items.add(new OverflowMenuItem(
                getString(R.string.pool_menu_sticky_fmt, "").replace("：", "").replace(":", "").trim(),
                pool.heavyMediaSticky ? onText : offText,
                pool.heavyMediaSticky, false, false, () -> {
            if (mergedPools == null) return;
            mergedPools.setHeavyMediaSticky(pool.id, !pool.heavyMediaSticky);
            refreshMergedPoolBar();
        }));
        items.add(new OverflowMenuItem(getString(R.string.pool_btn_dissolve), null, false, true, true,
                () -> confirmDissolveMergedPool(pool)));
        Context tc = themedContext();
        int rem = BottomAccountQuota.poolRemainingPercent(pool, System.currentTimeMillis());
        showSheetMenu(items, AvatarTile.createCircularForPool(tc, dp(44), 16f, pool, null), pool.name,
                rem >= 0 ? getString(R.string.bottom_account_remaining_fmt, rem)
                        : getString(R.string.bottom_account_remaining_unknown));
    }

    // ---------- 非池账号额度（独立探测，持久化到 SharedPreferences） ----------

    private int standaloneQuotaRemaining(long accountId, long nowMs) {
        android.content.SharedPreferences sp = getSharedPreferences("bottom_quota", MODE_PRIVATE);
        int used = sp.getInt("used_" + accountId, -1);
        if (used < 0) return -1;
        long reset = sp.getLong("reset_" + accountId, 0L);
        if (reset > 0L && nowMs >= reset) return 100;
        return BottomAccountQuota.clampPercent(100 - used);
    }

    private void saveStandaloneQuota(long accountId, MergedPoolBridgeHelper.ParsedPoolEvent ev) {
        if (ev.weeklyPercentUsed < 0) return;
        android.content.SharedPreferences sp = getSharedPreferences("bottom_quota", MODE_PRIVATE);
        int used = Math.min(100, ev.weeklyPercentUsed);
        // 同值 quota 高频重复到达（探针/页面事件）：不写盘、不刷新 UI
        if (sp.getInt("used_" + accountId, -1) == used
                && (ev.weeklyResetAtMs <= 0L
                        || sp.getLong("reset_" + accountId, 0L) == ev.weeklyResetAtMs)) {
            return;
        }
        android.content.SharedPreferences.Editor ed = sp.edit()
                .putInt("used_" + accountId, used);
        if (ev.weeklyResetAtMs > 0L) ed.putLong("reset_" + accountId, ev.weeklyResetAtMs);
        ed.apply();
        renderAccounts();
    }

    private static final class QuotaGrant {
        final String seed;
        final boolean allowScan;
        QuotaGrant(String seed, boolean allowScan) {
            this.seed = seed;
            this.allowScan = allowScan;
        }
    }

    /**
     * 全局共享发现决策：有新鲜种子直接用；无种子时只给一个账号发扫描租约
     * （75s，覆盖 JS 45s 扫描上限+订阅页/action 请求），扫描失败冷却 10 分钟
     * 内谁都不扫（只走 /subscriptions 与默认 action），避免多账号并行扫同一批 chunk。
     */
    private QuotaGrant quotaGrantFor(long accountId) {
        long now = System.currentTimeMillis();
        android.content.SharedPreferences sp =
                getSharedPreferences("quota_discovery", MODE_PRIVATE);
        String seed = sp.getString("sub_action_id", "");
        long at = sp.getLong("sub_action_at", 0L);
        if (MergedPoolBridgeHelper.isUsableSeed(seed, at, now)
                && !seed.equals(quotaDiscLastStaleId)) {
            return new QuotaGrant(seed, false);
        }
        if (now < quotaDiscCooldownUntilMs) return new QuotaGrant(null, false);
        if (quotaDiscOwnerId < 0L || now >= quotaDiscLeaseUntilMs
                || quotaDiscOwnerId == accountId) {
            quotaDiscOwnerId = accountId;
            quotaDiscLeaseUntilMs = now + 75_000L;
            return new QuotaGrant(null, true);
        }
        return new QuotaGrant(null, false);
    }

    /** JS 回报的发现事件：FOUND 持久化+广播种子，MISS 冷却，SKIP 释放租约，STALE 清种子重扫。 */
    private void handleQuotaActionEvent(long accountId,
                                        MergedPoolBridgeHelper.ParsedPoolEvent ev) {
        long now = System.currentTimeMillis();
        if ("QUOTA_ACTION_FOUND".equals(ev.type)) {
            String id = ev.actionId;
            if (!MergedPoolBridgeHelper.isValidSubActionId(id)
                    || MergedPoolBridgeHelper.DEFAULT_SUBSCRIPTION_ACTION_ID.equals(id)) {
                AppLog.log("Quota", "sa found invalid id=" + accountId);
                return;
            }
            if (id.equals(quotaDiscLastStaleId)) {
                // 扫到的还是刚 409 的旧 id：部署未更新，冷却防发现-失效循环
                quotaDiscCooldownUntilMs = now + 600_000L;
                if (quotaDiscOwnerId == accountId) quotaDiscOwnerId = -1L;
                AppLog.log("Quota", "sa found stale id=" + accountId);
                return;
            }
            android.content.SharedPreferences sp =
                    getSharedPreferences("quota_discovery", MODE_PRIVATE);
            boolean sameFresh = id.equals(sp.getString("sub_action_id", ""))
                    && MergedPoolBridgeHelper.isUsableSeed(
                            id, sp.getLong("sub_action_at", 0L), now);
            sp.edit().putString("sub_action_id", id)
                    .putLong("sub_action_at", now).apply();
            quotaDiscOwnerId = -1L;
            quotaDiscLeaseUntilMs = 0L;
            quotaDiscCooldownUntilMs = 0L;
            AppLog.log("Quota", "sa found id=" + accountId);
            // 老账号种子成功会反复回报名：同种子广播限流 60s 防风暴，
            // 但已打开等种子的新账号仍能在一个周期内收到。
            if (!sameFresh || !id.equals(quotaSeedBroadcastId)
                    || now - quotaSeedBroadcastAtMs >= 60_000L) {
                quotaSeedBroadcastId = id;
                quotaSeedBroadcastAtMs = now;
                broadcastQuotaSeed(accountId, id);
            }
        } else if ("QUOTA_ACTION_MISS".equals(ev.type)) {
            if (quotaDiscOwnerId == accountId) quotaDiscOwnerId = -1L;
            quotaDiscCooldownUntilMs = now + 600_000L;
            AppLog.log("Quota", "sa miss id=" + accountId);
        } else if ("QUOTA_ACTION_SKIP".equals(ev.type)) {
            if (quotaDiscOwnerId == accountId) {
                quotaDiscOwnerId = -1L;
                quotaDiscLeaseUntilMs = 0L;
            }
            AppLog.log("Quota", "sa skip id=" + accountId);
        } else if ("QUOTA_ACTION_STALE".equals(ev.type)) {
            String id = ev.actionId;
            boolean already = id != null && !id.isEmpty()
                    && id.equals(quotaDiscLastStaleId);
            if (MergedPoolBridgeHelper.isValidSubActionId(id)) {
                quotaDiscLastStaleId = id;
            }
            android.content.SharedPreferences sp =
                    getSharedPreferences("quota_discovery", MODE_PRIVATE);
            if (id != null && id.equals(sp.getString("sub_action_id", ""))) {
                sp.edit().remove("sub_action_id").remove("sub_action_at").apply();
            }
            broadcastQuotaClear(id);
            if (quotaDiscOwnerId == accountId) quotaDiscOwnerId = -1L;
            AppLog.log("Quota", "sa stale id=" + accountId);
            if (already && now < quotaDiscCooldownUntilMs) return;
            if (quotaDiscOwnerId >= 0L && quotaDiscOwnerId != accountId
                    && now < quotaDiscLeaseUntilMs) return;
            WebView wv = webViews.get(accountId);
            if (wv != null) syncWebViewPoolBridge(wv, accountId, true);
        }
    }

    /** 种子广播：注入其他账号 WebView 并立即重探（池成员走 probeQuota，独立账号强制重跑）。 */
    private void broadcastQuotaSeed(long excludeAccountId, String seed) {
        for (Map.Entry<Long, WebView> en : webViews.snapshot().entrySet()) {
            long otherId = en.getKey();
            WebView wv = en.getValue();
            if (otherId == excludeAccountId || wv == null) continue;
            String url = wv.getUrl();
            if (url == null || !MuseUrlHelper.isMusePage(url)) continue;
            wv.evaluateJavascript(
                    MergedPoolBridgeHelper.buildSeedQuotaActionScript(seed), null);
            if (mergedPools != null
                    && mergedPools.findPoolForAccount(otherId) != null) {
                wv.evaluateJavascript(
                        MergedPoolBridgeHelper.buildProbeQuotaScript(true), null);
            } else {
                wv.evaluateJavascript(MergedPoolBridgeHelper
                        .buildStandaloneQuotaProbeScript(otherId, seed, false, true), null);
            }
        }
    }

    private void broadcastQuotaClear(String staleId) {
        for (Map.Entry<Long, WebView> en : webViews.snapshot().entrySet()) {
            WebView wv = en.getValue();
            if (wv == null) continue;
            String url = wv.getUrl();
            if (url == null || !MuseUrlHelper.isMusePage(url)) continue;
            wv.evaluateJavascript(
                    MergedPoolBridgeHelper.buildClearQuotaActionScript(staleId), null);
        }
    }

    /** 账号头像磁贴：图片头像（圆角位图）优先，否则文字磁贴（按字宽自动缩放，双字不换行不裁切） */
    private View makeTile(Context tc, Account a, int sizePx, float textSp) {
        return AvatarTile.create(tc, sizePx, textSp, a);
    }

    private ImageButton makeIconBtn(Context tc, int icon, int tint, int bg, String cd,
                                    View.OnClickListener onClick) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(tint));
        b.setBackground(ContextCompat.getDrawable(tc, bg));
        b.setContentDescription(cd);
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        b.setPadding(dp(6), dp(6), dp(6), dp(6));
        b.setOnClickListener(onClick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(30), dp(30));
        lp.leftMargin = dp(6);
        b.setLayoutParams(lp);
        return b;
    }

    private TextView makeTextBtn(Context tc, String text, boolean danger,
                                 View.OnClickListener onClick) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextColor(danger ? 0xFFFFFFFF : ContextCompat.getColor(tc, R.color.btn_gray_text));
        b.setTextSize(12);
        b.setGravity(Gravity.CENTER);
        b.setBackground(ContextCompat.getDrawable(tc,
                danger ? R.drawable.bg_delbtn_ok : R.drawable.bg_editbtn));
        b.setPadding(dp(10), dp(6), dp(10), dp(6));
        b.setOnClickListener(onClick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(6);
        b.setLayoutParams(lp);
        return b;
    }

    // ---------- 扩展插件宿主（按需下载、独立沙箱、Muse 燃料桥接与原生语音） ----------

    private boolean isChineseUi() {
        String pref = store != null ? store.getLanguage() : LocaleHelper.LANG_SYSTEM;
        if (LocaleHelper.LANG_ZH.equals(pref)) return true;
        if (LocaleHelper.LANG_EN.equals(pref)) return false;
        Locale loc = getResources().getConfiguration().getLocales().get(0);
        return loc != null && "zh".equalsIgnoreCase(loc.getLanguage());
    }

    private void refreshDrawerPluginsEntry() {
        if (btnDrawerPlugins == null || pluginManager == null) return;
        // listInstalled 要扫目录+算大小，绝不放主线程（启动路径尤其）
        downloadExecutor.execute(() -> {
            List<PluginManager.InstalledPlugin> list;
            try {
                list = pluginManager.listInstalled();
            } catch (Exception e) {
                AppLog.log("Plugin", "listInstalled failed: " + e.getClass().getSimpleName());
                return;
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || btnDrawerPlugins == null) return;
                if (list.isEmpty()) {
                    btnDrawerPlugins.setVisibility(View.GONE);
                    return;
                }
                btnDrawerPlugins.setVisibility(View.GONE);
                if (drawerPluginsBadge != null) {
                    drawerPluginsBadge.setText(getString(R.string.pm_drawer_badge_fmt, list.size()));
                }
            });
        });
    }

    private Account resolvePluginFuelAccount() {
        if (store == null) return null;
        long preferred = store.getPluginFuelAccountId();
        if (preferred >= 0) {
            Account found = store.findById(preferred);
            if (found != null) return found;
        }
        Account cur = store.findById(store.getCurrentId());
        if (cur != null) return cur;
        List<Account> all = store.all();
        return all.isEmpty() ? null : all.get(0);
    }

    private boolean isPluginUsingDemoFuel() {
        if (store == null || store.isPluginFuelDemoMode()) return true;
        return resolvePluginFuelAccount() == null;
    }

    private String formatFuelSummary() {
        if (store != null && store.isPluginFuelDemoMode()) {
            return getString(R.string.pm_fuel_demo);
        }
        Account acc = resolvePluginFuelAccount();
        if (acc == null) {
            return getString(R.string.pm_fuel_none);
        }
        String st = getString(acc.logged ? R.string.status_logged : R.string.status_not_logged);
        return getString(R.string.pm_fuel_account_fmt, acc.name, st);
    }

    private void refreshActivePluginFuelUi() {
        if (btnPluginFuel != null) {
            if (isPluginUsingDemoFuel()) {
                btnPluginFuel.setText(R.string.pm_fuel_pill_demo);
            } else {
                Account acc = resolvePluginFuelAccount();
                btnPluginFuel.setText(getString(R.string.pm_fuel_pill_live,
                        acc != null ? acc.name : "Muse"));
            }
        }
        dispatchPluginContextChanged();
    }

    private String buildPluginContextJson() {
        JSONObject o = new JSONObject();
        try {
            boolean demo = isPluginUsingDemoFuel();
            Account acc = demo ? null : resolvePluginFuelAccount();
            o.put("pluginId", activePlugin != null ? activePlugin.id : "");
            o.put("pluginVersion", activePlugin != null ? activePlugin.version : "");
            o.put("bridgeVersion", PluginManifest.SUPPORTED_BRIDGE_VERSION);
            o.put("platform", "android");
            o.put("fuelMode", demo ? "demo" : "live");
            o.put("accountId", acc != null ? acc.id : -1L);
            o.put("accountName", acc != null ? acc.name : "");
            o.put("accountLoggedIn", acc != null && acc.logged);
            o.put("supportsTextChannel", true);
            o.put("multiAccountAllowed", activePlugin != null && activePlugin.hasPermission("muse.fuel.multi"));
            o.put("darkTheme", darkTheme);
            o.put("language", isChineseUi() ? "zh" : "en");
        } catch (Exception ignored) {
        }
        String json = o.toString();
        cachedPluginContextJson = json;
        return json;
    }

    private void dispatchPluginContextChanged() {
        String ctxJson = buildPluginContextJson();
        if (activePluginWebView == null) return;
        try {
            JSONObject ev = new JSONObject();
            ev.put("event", "contextChanged");
            ev.put("context", new JSONObject(ctxJson));
            dispatchToPluginWebView(ev);
        } catch (Exception ignored) {
        }
    }

    private void dispatchToPluginWebView(JSONObject payload) {
        if (payload == null) return;
        final String js = MuseFuelHelper.buildDispatchToPluginScript(payload.toString());
        runOnUiThread(() -> {
            if (activePluginWebView != null && !isFinishing() && !isDestroyed()) {
                try {
                    activePluginWebView.evaluateJavascript(js, null);
                } catch (Exception ignored) {
                }
            }
        });
    }

    private void dispatchPluginTtsEvent(String eventName, String utteranceId, String errorMsg) {
        try {
            JSONObject o = new JSONObject();
            o.put("event", eventName);
            o.put("utteranceId", utteranceId != null ? utteranceId : "");
            if (errorMsg != null) o.put("message", errorMsg);
            dispatchToPluginWebView(o);
        } catch (Exception ignored) {
        }
    }

    private void dispatchPluginSttEvent(String eventName, String text, String errorCode) {
        try {
            JSONObject o = new JSONObject();
            o.put("event", eventName);
            if (text != null) o.put("text", text);
            if (errorCode != null && !errorCode.isEmpty()) o.put("code", errorCode);
            dispatchToPluginWebView(o);
        } catch (Exception ignored) {
        }
    }

    private void appendFuelLog(String line) {
        synchronized (fuelDebugLog) {
            if (fuelDebugLog.size() >= 30) fuelDebugLog.remove(0);
            fuelDebugLog.add(line);
        }
        if (BuildConfig.DEBUG) {
            Log.i("MuseFuel", line);
        }
    }

    private void showPluginManagerDialog() {
        if (isFinishing() || isDestroyed() || pluginManager == null) return;
        AppLog.log("Plugin", "plugin manager opened");
        try {
            showPluginManagerDialogInternal();
        } catch (Exception e) {
            // 插件页再怎么坏也只能弹提示，不能拖垮主界面
            AppLog.log("Plugin", "plugin manager failed: " + e.getClass().getSimpleName()
                    + " " + e.getMessage());
            toast(getString(R.string.toast_plugin_page_failed));
        }
    }

    private void showPluginManagerDialogInternal() {
        if (pluginManagerDialog != null && pluginManagerDialog.isShowing()) {
            try { pluginManagerDialog.dismiss(); } catch (Exception ignored) {}
        }
        Context tc = themedContext();
        View content = LayoutInflater.from(tc).inflate(R.layout.dialog_plugins, null);
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true); // 市场请求再慢也能返回/点外面关掉
        dialog.setCanceledOnTouchOutside(true);
        dialog.setContentView(content);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int width = Math.min((int) (getResources().getDisplayMetrics().widthPixels * 0.96f), dp(520));
            dialog.getWindow().setGravity(Gravity.BOTTOM);
            dialog.getWindow().setWindowAnimations(R.style.Animation_MuseLauncher_Sheet);
            dialog.getWindow().setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        TextView pmBtnClose = content.findViewById(R.id.pmBtnClose);
        TextView pmFuelSub = content.findViewById(R.id.pmFuelSub);
        TextView pmBtnSwitchFuel = content.findViewById(R.id.pmBtnSwitchFuel);
        TextView pmBtnImportZip = content.findViewById(R.id.pmBtnImportZip);
        TextView pmBtnFetchCatalog = content.findViewById(R.id.pmBtnFetchCatalog);
        TextView pmEmptyHint = content.findViewById(R.id.pmEmptyHint);
        LinearLayout pmInstalledList = content.findViewById(R.id.pmInstalledList);
        TextView pmFilterAll = content.findViewById(R.id.pmFilterAll);
        TextView pmFilterMobile = content.findViewById(R.id.pmFilterMobile);
        TextView pmCatalogStatus = content.findViewById(R.id.pmCatalogStatus);
        LinearLayout pmCatalogList = content.findViewById(R.id.pmCatalogList);

        final List<PluginManager.CatalogEntry> loadedCatalog = new ArrayList<>();
        final boolean[] mobileOnlyFilter = new boolean[]{false};

        Runnable refreshFuelLabel = () -> {
            if (pmFuelSub != null) pmFuelSub.setText(formatFuelSummary());
        };
        refreshFuelLabel.run();

        Runnable[] renderInstalledHolder = new Runnable[1];
        Runnable[] applyCatalogFilter = new Runnable[1];

        Runnable updateFilterButtons = () -> {
            Context c = themedContext();
            int grayText = ContextCompat.getColor(c, R.color.btn_gray_text);
            if (pmFilterAll != null) {
                pmFilterAll.setBackground(ContextCompat.getDrawable(c,
                        mobileOnlyFilter[0] ? R.drawable.bg_editbtn : R.drawable.bg_blue_btn));
                pmFilterAll.setTextColor(mobileOnlyFilter[0] ? grayText : 0xFFFFFFFF);
            }
            if (pmFilterMobile != null) {
                pmFilterMobile.setBackground(ContextCompat.getDrawable(c,
                        mobileOnlyFilter[0] ? R.drawable.bg_blue_btn : R.drawable.bg_editbtn));
                pmFilterMobile.setTextColor(mobileOnlyFilter[0] ? 0xFFFFFFFF : grayText);
            }
        };

        applyCatalogFilter[0] = () -> {
            if (pmCatalogList == null) return;
            List<PluginManager.CatalogEntry> filtered = new ArrayList<>();
            for (PluginManager.CatalogEntry e : loadedCatalog) {
                if (!mobileOnlyFilter[0] || e.isMobileCompatible()) {
                    filtered.add(e);
                }
            }
            if (filtered.isEmpty()) {
                pmCatalogList.removeAllViews();
                pmCatalogList.setVisibility(View.GONE);
                if (pmCatalogStatus != null) {
                    pmCatalogStatus.setText(R.string.pm_catalog_empty);
                    pmCatalogStatus.setVisibility(View.VISIBLE);
                }
            } else {
                if (pmCatalogStatus != null) pmCatalogStatus.setVisibility(View.GONE);
                pmCatalogList.setVisibility(View.VISIBLE);
                renderCatalogEntries(pmCatalogList, filtered, dialog, () -> {
                    renderInstalledHolder[0].run();
                    applyCatalogFilter[0].run();
                });
            }
        };

        renderInstalledHolder[0] = () -> {
            if (pmInstalledList == null) return;
            pmInstalledList.removeAllViews();
            List<PluginManager.InstalledPlugin> installed = pluginManager.listInstalled();
            if (pmEmptyHint != null) {
                pmEmptyHint.setVisibility(installed.isEmpty() ? View.VISIBLE : View.GONE);
            }
            boolean zh = isChineseUi();
            Context c = themedContext();
            int colorPrimary = ContextCompat.getColor(c, R.color.text_primary);
            int colorMuted = ContextCompat.getColor(c, R.color.text_muted);
            int colorBtnGray = ContextCompat.getColor(c, R.color.btn_gray_text);

            for (PluginManager.InstalledPlugin p : installed) {
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackground(ContextCompat.getDrawable(c, R.drawable.bg_card));
                card.setPadding(dp(11), dp(10), dp(11), dp(10));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                clp.bottomMargin = dp(8);
                card.setLayoutParams(clp);

                LinearLayout topRow = new LinearLayout(this);
                topRow.setOrientation(LinearLayout.HORIZONTAL);
                topRow.setGravity(Gravity.CENTER_VERTICAL);

                // Local 16:9 compact thumbnail preview (88x50dp)
                FrameLayout thumbWrap = createRoundedThumbFrame(dp(88), dp(50), dp(8), p.manifest.id, p.manifest.displayName(zh));
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(88), dp(50));
                tlp.rightMargin = dp(10);
                thumbWrap.setLayoutParams(tlp);
                File localThumb = PluginManager.getInstalledThumbnailFile(p);
                if (localThumb != null) {
                    loadLocalThumbInto(thumbWrap, localThumb);
                }
                topRow.addView(thumbWrap);

                LinearLayout meta = new LinearLayout(this);
                meta.setOrientation(LinearLayout.VERTICAL);
                meta.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView title = new TextView(this);
                title.setText(p.manifest.displayName(zh));
                title.setTextColor(colorPrimary);
                title.setTextSize(13.5f);
                title.setTypeface(Typeface.DEFAULT_BOLD);
                title.setMaxLines(1);
                title.setEllipsize(TextUtils.TruncateAt.END);
                meta.addView(title);

                LinearLayout badgeRow = new LinearLayout(this);
                badgeRow.setOrientation(LinearLayout.HORIZONTAL);
                badgeRow.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams brp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                brp.topMargin = dp(3);
                badgeRow.setLayoutParams(brp);
                badgeRow.addView(createPlatformBadgeView(p.manifest.platform, zh, false));

                TextView verText = new TextView(this);
                verText.setText("  v" + p.manifest.version);
                verText.setTextColor(colorMuted);
                verText.setTextSize(10.5f);
                badgeRow.addView(verText);
                meta.addView(badgeRow);

                TextView sub = new TextView(this);
                sub.setText(getString(R.string.pm_size_fmt,
                        p.manifest.version,
                        MediaDownloadHelper.formatBytes(p.installedBytes),
                        MediaDownloadHelper.formatBytes(p.saveDataBytes)));
                sub.setTextColor(colorMuted);
                sub.setTextSize(10.5f);
                sub.setPadding(0, dp(2), 0, 0);
                sub.setMaxLines(1);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                meta.addView(sub);

                topRow.addView(meta);
                card.addView(topRow);

                String desc = p.manifest.displayDescription(zh);
                if (desc != null && !desc.isEmpty()) {
                    TextView descView = new TextView(this);
                    descView.setText(desc);
                    descView.setTextColor(colorMuted);
                    descView.setTextSize(11.5f);
                    descView.setMaxLines(2);
                    descView.setEllipsize(TextUtils.TruncateAt.END);
                    descView.setPadding(0, dp(7), 0, 0);
                    card.addView(descView);
                }

                LinearLayout actionRow = new LinearLayout(this);
                actionRow.setOrientation(LinearLayout.HORIZONTAL);
                actionRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams arp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                arp.topMargin = dp(8);
                actionRow.setLayoutParams(arp);

                TextView btnDel = new TextView(this);
                btnDel.setText(R.string.pm_btn_uninstall);
                btnDel.setTextColor(colorBtnGray);
                btnDel.setTextSize(11.5f);
                btnDel.setTypeface(Typeface.DEFAULT_BOLD);
                btnDel.setBackground(ContextCompat.getDrawable(c, R.drawable.bg_editbtn));
                btnDel.setPadding(dp(11), dp(5), dp(11), dp(5));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                dlp.rightMargin = dp(7);
                btnDel.setLayoutParams(dlp);
                btnDel.setOnClickListener(v -> confirmUninstallPlugin(p, () -> {
                    refreshDrawerPluginsEntry();
                    renderInstalledHolder[0].run();
                    if (!loadedCatalog.isEmpty()) applyCatalogFilter[0].run();
                }));
                actionRow.addView(btnDel);

                TextView btnLaunch = new TextView(this);
                btnLaunch.setText(R.string.pm_btn_launch);
                btnLaunch.setTextColor(getColor(R.color.primary_text));
                btnLaunch.setTextSize(11.5f);
                btnLaunch.setTypeface(Typeface.DEFAULT_BOLD);
                btnLaunch.setBackground(ContextCompat.getDrawable(c, R.drawable.bg_blue_btn));
                btnLaunch.setPadding(dp(14), dp(5), dp(14), dp(5));
                btnLaunch.setOnClickListener(v -> {
                    dialog.dismiss();
                    launchPlugin(p.manifest.id);
                });
                actionRow.addView(btnLaunch);

                card.addView(actionRow);
                pmInstalledList.addView(card);
            }
        };
        renderInstalledHolder[0].run();

        Runnable fetchCatalogAction = () -> {
            if (pmCatalogList != null) {
                pmCatalogList.removeAllViews();
                pmCatalogList.setVisibility(View.GONE);
            }
            if (pmCatalogStatus != null) {
                pmCatalogStatus.setText(R.string.pm_catalog_loading);
                pmCatalogStatus.setVisibility(View.VISIBLE);
            }
            String catalogUrl = store != null ? store.getPluginCatalogUrl() : "";
            downloadExecutor.execute(() -> {
                String proxy = currentAccountProxy(); // 后台：死核心也不能卡住插件页
                try {
                    List<PluginManager.CatalogEntry> entries = PluginManager.fetchCatalog(catalogUrl, proxy);
                    runOnUiThread(() -> {
                        if (!dialog.isShowing() || isFinishing() || isDestroyed()) return;
                        loadedCatalog.clear();
                        loadedCatalog.addAll(entries);
                        applyCatalogFilter[0].run();
                    });
                } catch (Exception e) {
                    AppLog.log("Plugin", "catalog fetch failed: " + e.getClass().getSimpleName()
                            + " " + e.getMessage());
                    runOnUiThread(() -> {
                        if (!dialog.isShowing() || isFinishing() || isDestroyed()) return;
                        if (pmCatalogStatus != null) {
                            pmCatalogStatus.setText(getString(R.string.pm_catalog_error,
                                    e.getMessage() != null ? e.getMessage() : "network"));
                            pmCatalogStatus.setVisibility(View.VISIBLE);
                        }
                    });
                }
            });
        };

        if (pmFilterAll != null) {
            pmFilterAll.setOnClickListener(v -> {
                if (!mobileOnlyFilter[0]) return;
                mobileOnlyFilter[0] = false;
                updateFilterButtons.run();
                if (!loadedCatalog.isEmpty()) applyCatalogFilter[0].run();
            });
        }
        if (pmFilterMobile != null) {
            pmFilterMobile.setOnClickListener(v -> {
                if (mobileOnlyFilter[0]) return;
                mobileOnlyFilter[0] = true;
                updateFilterButtons.run();
                if (!loadedCatalog.isEmpty()) applyCatalogFilter[0].run();
            });
        }
        updateFilterButtons.run();

        if (pmBtnSwitchFuel != null) {
            pmBtnSwitchFuel.setOnClickListener(v -> showPluginFuelPickerDialog(refreshFuelLabel));
        }
        if (pmBtnImportZip != null) {
            pmBtnImportZip.setOnClickListener(v -> {
                dialog.dismiss();
                if (importPluginZipLauncher != null) {
                    try {
                        importPluginZipLauncher.launch(new String[]{
                                "application/zip",
                                "application/x-zip-compressed",
                                "application/octet-stream",
                                "*/*"
                        });
                    } catch (Exception e) {
                        toast(getString(R.string.toast_no_filechooser));
                    }
                }
            });
        }
        if (pmBtnFetchCatalog != null) {
            pmBtnFetchCatalog.setOnClickListener(v -> fetchCatalogAction.run());
        }
        if (pmBtnClose != null) pmBtnClose.setOnClickListener(v -> dialog.dismiss());
        dialog.setOnDismissListener(d -> {
            if (pluginManagerDialog == dialog) pluginManagerDialog = null;
        });
        pluginManagerDialog = dialog;
        dialog.show();
        // Auto-load online catalog storefront on open
        fetchCatalogAction.run();
    }

    private TextView createPlatformBadgeView(String platform, boolean zh, boolean overlayStyle) {
        String norm = PluginManifest.normalizePlatform(platform);
        int bgColor;
        int fgColor;
        if ("mobile".equals(norm)) {
            bgColor = overlayStyle ? 0xD91D4ED8 : 0x262563EB;
            fgColor = overlayStyle ? 0xFFFFFFFF : 0xFF737373;
        } else if ("desktop".equals(norm)) {
            bgColor = overlayStyle ? 0xD9B45309 : 0x26D97706;
            fgColor = overlayStyle ? 0xFFFFFFFF : 0xFFFBBF24;
        } else {
            bgColor = overlayStyle ? 0xD9047857 : 0x2610B981;
            fgColor = overlayStyle ? 0xFFFFFFFF : 0xFF34D399;
        }
        TextView pill = new TextView(this);
        pill.setText(PluginManifest.formatPlatformLabel(norm, zh));
        pill.setTextColor(fgColor);
        pill.setTextSize(10f);
        pill.setTypeface(Typeface.DEFAULT_BOLD);
        pill.setPadding(dp(7), dp(2), dp(7), dp(2));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(99));
        bg.setColor(bgColor);
        pill.setBackground(bg);
        return pill;
    }

    private FrameLayout createRoundedThumbFrame(int widthPx, int heightPx, int radiusPx, String seedId, String label) {
        FrameLayout box = new FrameLayout(this);
        box.setLayoutParams(new LinearLayout.LayoutParams(widthPx, heightPx));
        int hash = Math.abs((seedId != null ? seedId : "muse").hashCode());
        int[][] palettes = new int[][]{
                {0xFF16222E, 0xFF0E1722},
                {0xFF1B2432, 0xFF10151F},
                {0xFF1F1D2B, 0xFF12101A},
                {0xFF152524, 0xFF0D1717}
        };
        int[] grad = palettes[hash % palettes.length];
        GradientDrawable placeholderBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, grad);
        placeholderBg.setCornerRadius(radiusPx);
        box.setBackground(placeholderBg);
        box.setClipToOutline(true);
        box.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
            }
        });

        TextView fallback = new TextView(this);
        String ch = (label != null && !label.isEmpty()) ? label.substring(0, 1) : "M";
        fallback.setText(ch);
        fallback.setTextColor(0x55FFFFFF);
        fallback.setTextSize(heightPx > dp(80) ? 28f : 18f);
        fallback.setTypeface(Typeface.DEFAULT_BOLD);
        fallback.setGravity(Gravity.CENTER);
        fallback.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        box.addView(fallback);

        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        img.setTag("thumb_image");
        box.addView(img);
        return box;
    }

    private void loadLocalThumbInto(FrameLayout thumbWrap, File file) {
        ImageView img = thumbWrap.findViewWithTag("thumb_image");
        if (img == null || file == null) return;
        String key = "local:" + file.getAbsolutePath() + ":" + file.lastModified();
        Bitmap cached = pluginThumbCache.get(key);
        if (cached != null && !cached.isRecycled()) {
            img.setImageBitmap(cached);
            return;
        }
        downloadExecutor.execute(() -> {
            Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath());
            if (bmp != null) {
                pluginThumbCache.put(key, bmp);
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) img.setImageBitmap(bmp);
                });
            }
        });
    }

    private void loadRemoteThumbInto(FrameLayout thumbWrap, String thumbUrl, String cacheId) {
        ImageView img = thumbWrap.findViewWithTag("thumb_image");
        if (img == null || thumbUrl == null || thumbUrl.isEmpty()) return;
        Bitmap cached = pluginThumbCache.get(thumbUrl);
        if (cached != null && !cached.isRecycled()) {
            img.setImageBitmap(cached);
            return;
        }
        final File diskDir = new File(getCacheDir(), "plugin_thumbs");
        final File diskFile = new File(diskDir, Math.abs(thumbUrl.hashCode()) + "_" + cacheId + ".img");
        downloadExecutor.execute(() -> {
            final String proxy = currentAccountProxy(); // 后台+短缓存，逐张缩略图不再卡主线程
            try {
                Bitmap bmp = null;
                if (diskFile.isFile() && diskFile.length() > 0) {
                    bmp = BitmapFactory.decodeFile(diskFile.getAbsolutePath());
                }
                if (bmp == null) {
                    byte[] raw = PluginManager.fetchThumbnailBytes(thumbUrl, proxy);
                    bmp = BitmapFactory.decodeByteArray(raw, 0, raw.length);
                    if (bmp != null) {
                        //noinspection ResultOfMethodCallIgnored
                        diskDir.mkdirs();
                        try (FileOutputStream fos = new FileOutputStream(diskFile)) {
                            fos.write(raw);
                        } catch (Exception ignored) {
                        }
                    }
                }
                if (bmp != null) {
                    final Bitmap ready = bmp;
                    pluginThumbCache.put(thumbUrl, ready);
                    runOnUiThread(() -> {
                        if (!isFinishing() && !isDestroyed()) img.setImageBitmap(ready);
                    });
                }
            } catch (Exception ignored) {
            }
        });
    }

    private void renderCatalogEntries(
            LinearLayout container,
            List<PluginManager.CatalogEntry> entries,
            Dialog parentDialog,
            Runnable onInstalled) {
        container.removeAllViews();
        boolean zh = isChineseUi();
        Context c = themedContext();
        int colorPrimary = ContextCompat.getColor(c, R.color.text_primary);
        int colorMuted = ContextCompat.getColor(c, R.color.text_muted);

        for (PluginManager.CatalogEntry entry : entries) {
            PluginManager.InstalledPlugin existing = pluginManager.getInstalled(entry.id);
            boolean hasUpdate = existing != null
                    && AppUpdateHelper.isNewerVersion(entry.version, existing.manifest.version);

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(ContextCompat.getDrawable(c, R.drawable.bg_card));
            card.setPadding(dp(10), dp(10), dp(10), dp(12));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.bottomMargin = dp(10);
            card.setLayoutParams(clp);

            // 16:9 Rounded Cover Banner with floating platform badge & version pill
            FrameLayout banner = createRoundedThumbFrame(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(152), dp(10), entry.id, entry.displayName(zh));
            if (!entry.thumbnailUrl.isEmpty()) {
                loadRemoteThumbInto(banner, entry.thumbnailUrl, entry.id);
            }

            // Bottom subtle dark scrim for contrast
            View scrim = new View(this);
            GradientDrawable scrimBg = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x44000000, 0x00000000, 0x77000000});
            scrim.setBackground(scrimBg);
            scrim.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            banner.addView(scrim);

            // Top-left floating platform pill (PC / 手机, 仅手机, 仅 PC)
            TextView platBadge = createPlatformBadgeView(entry.platform, zh, true);
            FrameLayout.LayoutParams pbp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.START);
            pbp.setMargins(dp(8), dp(8), 0, 0);
            platBadge.setLayoutParams(pbp);
            banner.addView(platBadge);

            // Top-right floating version pill
            TextView verPill = new TextView(this);
            verPill.setText("v" + entry.version);
            verPill.setTextColor(0xFFFFFFFF);
            verPill.setTextSize(10f);
            verPill.setTypeface(Typeface.DEFAULT_BOLD);
            verPill.setPadding(dp(7), dp(2), dp(7), dp(2));
            GradientDrawable vbg = new GradientDrawable();
            vbg.setCornerRadius(dp(99));
            vbg.setColor(0xB30F172A);
            verPill.setBackground(vbg);
            FrameLayout.LayoutParams vpp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.END);
            vpp.setMargins(0, dp(8), dp(8), 0);
            verPill.setLayoutParams(vpp);
            banner.addView(verPill);

            card.addView(banner);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(10);
            row.setLayoutParams(rlp);

            LinearLayout meta = new LinearLayout(this);
            meta.setOrientation(LinearLayout.VERTICAL);
            meta.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            meta.setPadding(0, 0, dp(8), 0);

            TextView name = new TextView(this);
            name.setText(entry.displayName(zh));
            name.setTextColor(colorPrimary);
            name.setTextSize(14f);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setMaxLines(1);
            name.setEllipsize(TextUtils.TruncateAt.END);
            meta.addView(name);

            StringBuilder metaLine = new StringBuilder();
            if (!entry.author.isEmpty()) {
                metaLine.append(entry.author);
            }
            if (entry.sizeBytes > 0) {
                if (metaLine.length() > 0) metaLine.append(" · ");
                metaLine.append(MediaDownloadHelper.formatBytes(entry.sizeBytes));
            }
            if (metaLine.length() > 0) {
                TextView sub = new TextView(this);
                sub.setText(metaLine.toString());
                sub.setTextColor(colorMuted);
                sub.setTextSize(11f);
                sub.setPadding(0, dp(2), 0, 0);
                meta.addView(sub);
            }
            row.addView(meta);

            TextView btn = new TextView(this);
            btn.setTextSize(11.5f);
            btn.setTypeface(Typeface.DEFAULT_BOLD);
            btn.setPadding(dp(12), dp(6), dp(12), dp(6));
            if (existing == null || hasUpdate) {
                btn.setText(hasUpdate ? R.string.pm_btn_update : R.string.pm_btn_install);
                btn.setBackground(ContextCompat.getDrawable(c, R.drawable.bg_blue_btn));
                btn.setTextColor(getColor(R.color.primary_text));
                btn.setOnClickListener(v -> downloadAndInstallCatalogEntry(entry, btn, parentDialog, onInstalled));
            } else {
                btn.setText(R.string.pm_btn_installed);
                btn.setBackground(ContextCompat.getDrawable(c, R.drawable.bg_editbtn));
                btn.setTextColor(ContextCompat.getColor(c, R.color.btn_gray_text));
            }
            row.addView(btn);
            card.addView(row);

            String desc = entry.displayDescription(zh);
            if (!desc.isEmpty()) {
                TextView dv = new TextView(this);
                dv.setText(desc);
                dv.setTextColor(colorMuted);
                dv.setTextSize(11.5f);
                dv.setMaxLines(2);
                dv.setEllipsize(TextUtils.TruncateAt.END);
                dv.setLineSpacing(dp(2), 1f);
                dv.setPadding(0, dp(6), 0, 0);
                card.addView(dv);
            }

            if (!entry.isMobileCompatible()) {
                TextView warn = new TextView(this);
                warn.setText("⚠ " + getString(R.string.pm_desktop_only_hint));
                warn.setTextColor(0xFFF59E0B);
                warn.setTextSize(10.5f);
                warn.setPadding(0, dp(5), 0, 0);
                card.addView(warn);
            }

            container.addView(card);
        }
    }

    private void downloadAndInstallCatalogEntry(
            PluginManager.CatalogEntry entry,
            TextView actionBtn,
            Dialog parentDialog,
            Runnable onInstalled) {
        actionBtn.setEnabled(false);
        actionBtn.setText("…");
        toast(getString(R.string.pm_toast_downloading, entry.displayName(isChineseUi())));
        AppLog.log("Plugin", "install click id=" + entry.id + " ver=" + entry.version);
        final File tmpZip = new File(new File(getCacheDir(), "plugins"), entry.id + "-" + entry.version + ".zip");
        downloadExecutor.execute(() -> {
            final String proxy = currentAccountProxy(); // 后台：可能 ensure 核心
            try {
                PluginManager.downloadPluginZip(entry.downloadUrl, tmpZip, proxy, null);
                PluginManager.InstalledPlugin installed = pluginManager.installFromZipFile(tmpZip, entry.sha256);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    refreshDrawerPluginsEntry();
                    toast(getString(R.string.pm_toast_installed, installed.manifest.displayName(isChineseUi())));
                    if (parentDialog.isShowing()) {
                        actionBtn.setText(R.string.pm_btn_installed);
                        actionBtn.setEnabled(false);
                        if (onInstalled != null) onInstalled.run();
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    actionBtn.setEnabled(true);
                    actionBtn.setText(R.string.pm_btn_install);
                    toast(getString(R.string.pm_toast_install_failed,
                            e.getMessage() != null ? e.getMessage() : "download error"));
                });
            } finally {
                //noinspection ResultOfMethodCallIgnored
                tmpZip.delete();
            }
        });
    }

    private void onPluginZipUriPicked(Uri uri) {
        if (uri == null || pluginManager == null) return;
        downloadExecutor.execute(() -> {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("Cannot read selected file");
                PluginManager.InstalledPlugin installed = pluginManager.installFromZip(in, null);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    refreshDrawerPluginsEntry();
                    toast(getString(R.string.pm_toast_installed, installed.manifest.displayName(isChineseUi())));
                    showPluginManagerDialog();
                });
            } catch (Exception e) {
                Log.w("MusePlugin", "import zip failed: " + e.getMessage());
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        toast(getString(R.string.pm_toast_install_failed,
                                e.getMessage() != null ? e.getMessage() : "invalid zip"));
                    }
                });
            }
        });
    }

    private void confirmUninstallPlugin(PluginManager.InstalledPlugin plugin, Runnable onDone) {
        if (plugin == null) return;
        boolean zh = isChineseUi();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(12), dp(22), dp(4));

        TextView msg = new TextView(this);
        msg.setText(getString(R.string.pm_uninstall_msg, plugin.manifest.displayName(zh)));
        msg.setTextSize(13.5f);
        box.addView(msg);

        CheckBox cbDeleteData = new CheckBox(this);
        cbDeleteData.setText(getString(R.string.pm_uninstall_delete_data,
                MediaDownloadHelper.formatBytes(plugin.saveDataBytes)));
        cbDeleteData.setChecked(false);
        LinearLayout.LayoutParams cblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cblp.topMargin = dp(10);
        cbDeleteData.setLayoutParams(cblp);
        box.addView(cbDeleteData);

        new AlertDialog.Builder(this)
                .setTitle(R.string.pm_uninstall_title)
                .setView(box)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.pm_btn_uninstall, (d, w) -> {
                    if (activePlugin != null && plugin.manifest.id.equals(activePlugin.id)) {
                        closeActivePlugin();
                    }
                    pluginManager.uninstall(plugin.manifest.id, cbDeleteData.isChecked());
                    toast(getString(R.string.pm_toast_uninstalled, plugin.manifest.displayName(zh)));
                    if (onDone != null) onDone.run();
                })
                .show();
    }

    private void showPluginFuelPickerDialog(Runnable onChanged) {
        if (store == null || isFinishing() || isDestroyed()) return;
        List<Account> accounts = new ArrayList<>(store.all());
        List<String> labels = new ArrayList<>();
        labels.add(getString(R.string.pm_fuel_picker_demo));
        for (Account a : accounts) {
            String st = getString(a.logged ? R.string.status_logged : R.string.status_not_logged);
            labels.add(getString(R.string.pm_fuel_account_fmt, a.name, st));
        }
        final int idxNewChat = activePlugin != null && !isPluginUsingDemoFuel() ? labels.size() : -1;
        if (idxNewChat >= 0) labels.add(getString(R.string.pm_fuel_picker_new_chat));
        final int idxDiag = activePlugin != null ? labels.size() : -1;
        if (idxDiag >= 0) labels.add(getString(R.string.pm_fuel_picker_debug));

        new AlertDialog.Builder(this)
                .setTitle(R.string.pm_fuel_picker_title)
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    if (which == 0) {
                        store.setPluginFuelDemoMode(true);
                        refreshActivePluginFuelUi();
                        toast(getString(R.string.pm_toast_fuel_set, getString(R.string.pm_fuel_pill_demo)));
                        if (onChanged != null) onChanged.run();
                    } else if (which <= accounts.size()) {
                        Account picked = accounts.get(which - 1);
                        store.setPluginFuelDemoMode(false);
                        store.setPluginFuelAccountId(picked.id);
                        activeFuelAccountId = picked.id;
                        if (activePlugin != null) {
                            switchTo(picked.id, false);
                        }
                        refreshActivePluginFuelUi();
                        toast(getString(R.string.pm_toast_fuel_set, picked.name));
                        if (onChanged != null) onChanged.run();
                    } else if (which == idxNewChat) {
                        Account acc = resolvePluginFuelAccount();
                        if (acc != null) {
                            WebView fuelWv = ensureFuelWebViewReady(acc);
                            if (fuelWv != null) {
                                fuelWv.evaluateJavascript(MuseFuelHelper.buildFuelBridgeScript(), null);
                                fuelWv.evaluateJavascript(MuseFuelHelper.buildFuelNewChatCall(), null);
                                toast(getString(R.string.pm_toast_new_chat));
                            }
                        }
                    } else if (which == idxDiag) {
                        showFuelDiagnosticsDialog();
                    }
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private void showFuelDiagnosticsDialog() {
        Account acc = resolvePluginFuelAccount();
        WebView wv = acc != null ? webViews.get(acc.id) : null;
        StringBuilder header = new StringBuilder();
        header.append("Plugin: ").append(activePlugin != null ? activePlugin.id : "none").append('\n');
        header.append("FuelMode: ").append(isPluginUsingDemoFuel() ? "demo" : "live").append('\n');
        header.append("Account: ").append(acc != null ? (acc.name + " (#" + acc.id + ", logged=" + acc.logged + ")") : "none").append('\n');
        synchronized (fuelDebugLog) {
            header.append("\n--- Recent Fuel Events (").append(fuelDebugLog.size()).append(") ---\n");
            for (String line : fuelDebugLog) {
                header.append(line).append('\n');
            }
        }
        if (wv == null) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.plugin_diag_title)
                    .setMessage(header.toString() + "\nFuel WebView: not created")
                    .setPositiveButton(R.string.gs_done, null)
                    .show();
            return;
        }
        wv.evaluateJavascript(MuseFuelHelper.buildFuelBridgeScript(), null);
        wv.evaluateJavascript("(function(){try{return window.__museFuelBridge?window.__museFuelBridge.diagnose():'no-bridge'}catch(e){return 'err:'+e}})()", res -> {
            if (isFinishing() || isDestroyed()) return;
            new AlertDialog.Builder(this)
                    .setTitle(R.string.plugin_diag_title)
                    .setMessage(header + "\n--- Muse DOM State ---\n" + res)
                    .setPositiveButton(R.string.gs_done, null)
                    .show();
        });
    }

    private void launchPlugin(String pluginId) {
        AppLog.log("Plugin", "launch click id=" + pluginId);
        try {
            launchPluginInternal(pluginId);
        } catch (Exception e) {
            AppLog.log("Plugin", "launch failed id=" + pluginId + ": "
                    + e.getClass().getSimpleName() + " " + e.getMessage());
            try { closeActivePlugin(); } catch (Exception ignored) {}
            toast(getString(R.string.toast_plugin_page_failed));
        }
    }

    private void launchPluginInternal(String pluginId) {
        if (pluginManager == null || pluginOverlay == null || pluginWebContainer == null) return;
        PluginManager.InstalledPlugin plugin = pluginManager.getInstalled(pluginId);
        if (plugin == null) {
            toast(getString(R.string.pm_toast_not_found, pluginId));
            return;
        }
        showPlugin(plugin.manifest, new WebViewAssetLoader.InternalStoragePathHandler(this, plugin.installDir));
    }

    private void openDualReview() {
        if (activePlugin == BuiltinDualReview.MANIFEST && activePluginWebView != null) {
            exitPluginPeekMode();
            return;
        }
        showPlugin(BuiltinDualReview.MANIFEST, new BuiltinDualReview(getAssets()));
    }

    private void showPlugin(PluginManifest manifest, WebViewAssetLoader.PathHandler files) {
        boolean builtIn = manifest == BuiltinDualReview.MANIFEST;
        closeActivePlugin();
        if (pluginManagerDialog != null && pluginManagerDialog.isShowing()) {
            try { pluginManagerDialog.dismiss(); } catch (Exception ignored) {}
        }
        if (drawerLayout != null && drawerLayout.isDrawerOpen(drawerContent)) {
            drawerLayout.closeDrawer(drawerContent);
        }

        activePlugin = manifest;
        activePluginStorage = builtIn ? new PluginStorage(new File(getFilesDir(), "workbench/dual-review"))
                : pluginManager.openStorage(manifest.id);
        btnPluginFuel.setVisibility(builtIn ? View.GONE : View.VISIBLE);
        btnPluginPeek.setVisibility(builtIn ? View.GONE : View.VISIBLE);
        btnPluginClose.setContentDescription(getString(builtIn ? R.string.btn_close : R.string.plugin_btn_close));
        textReturnToPlugin.setText(builtIn ? R.string.work_return_compare : R.string.plugin_btn_return);
        iconReturnToPlugin.setImageResource(builtIn ? R.drawable.ic_work_compare : R.drawable.ic_plugins);
        activePluginVoice = builtIn ? null : new PluginVoiceHelper(this, new PluginVoiceHelper.Callback() {
            @Override
            public void onTtsEvent(String eventName, String utteranceId, String errorMsg) {
                dispatchPluginTtsEvent(eventName, utteranceId, errorMsg);
            }

            @Override
            public void onSttEvent(String eventName, String text, String errorCode) {
                dispatchPluginSttEvent(eventName, text, errorCode);
            }
        });
        pluginPeekingMuse = false;

        if (!builtIn && !isPluginUsingDemoFuel()) {
            Account fuelAcc = resolvePluginFuelAccount();
            if (fuelAcc != null) {
                activeFuelAccountId = fuelAcc.id;
                ensureFuelWebViewReady(fuelAcc);
            }
        } else {
            activeFuelAccountId = -1L;
        }

        final String expectedHost = builtIn ? BuiltinDualReview.HOST : PluginManager.virtualHost(manifest.id);
        final String expectedOrigin = "https://" + expectedHost;
        final WebViewAssetLoader assetLoader = new WebViewAssetLoader.Builder()
                .setDomain(expectedHost)
                .addPathHandler("/", files)
                .build();

        WebView wv = new WebView(this);
        // 独立沙箱 Profile 必须在 getSettings / addJavascriptInterface 之前立即设置
        if (multiProfileSupported) {
            try {
                if (profileStore != null) profileStore.getOrCreateProfile(PLUGIN_SANDBOX_PROFILE);
                WebViewCompat.setProfile(wv, PLUGIN_SANDBOX_PROFILE);
            } catch (Exception ignored) {
            }
        }
        wv.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        wv.setBackgroundColor(builtIn ? themedContext().getColor(R.color.drawer_bg) : 0xFF090B0E);

        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setMediaPlaybackRequiresUserGesture(false);

        wv.addJavascriptInterface(new PluginHostNativeBridge(manifest.id, wv), "__MuseHostNative");
        if (builtIn) wv.addJavascriptInterface(new ReviewActions(wv), "MuseReviewActions");
        final String shimScript = MuseFuelHelper.buildPluginHostShimScript(buildPluginContextJson());
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(wv, shimScript, Collections.singleton(expectedOrigin));
        }

        wv.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri u = request != null ? request.getUrl() : null;
                if (u == null) return null;
                String scheme = u.getScheme();
                if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                    return null;
                }
                if (expectedHost.equalsIgnoreCase(u.getHost()) && "https".equalsIgnoreCase(scheme)) {
                    WebResourceResponse local = assetLoader.shouldInterceptRequest(u);
                    if (local != null || !builtIn) return local;
                }
                // 严禁沙箱插件私自直连外部域名，所有 AI 能力均经 MusePluginHost 通道
                return new WebResourceResponse("text/plain", "utf-8", 403, "Sandbox Blocked",
                        Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request != null ? request.getUrl() : null;
                return u == null || !expectedHost.equalsIgnoreCase(u.getHost())
                        || (builtIn && !(expectedOrigin + "/" + manifest.entry).equals(u.toString()));
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (view != activePluginWebView) return;
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    view.evaluateJavascript(MuseFuelHelper.buildPluginHostShimScript(buildPluginContextJson()), null);
                }
                dispatchPluginContextChanged();
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        WebResourceError error) {
                if (request == null || !request.isForMainFrame()) return;
                // 宿主栏（含关闭按钮）保留，用户永远能返回；只记录+提示
                AppLog.log("Plugin", "plugin page error id=" + manifest.id
                        + " code=" + error.getErrorCode() + " desc=" + error.getDescription());
                toast(getString(R.string.toast_plugin_page_failed));
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                AppLog.log("Plugin", "plugin renderer gone id=" + manifest.id);
                if (view == activePluginWebView) closeActivePlugin();
                return true;
            }
        });

        wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage cm) {
                if (BuildConfig.DEBUG && cm != null) {
                    Log.d("MusePluginJS", cm.messageLevel() + ": " + cm.message()
                            + " (" + cm.sourceId() + ":" + cm.lineNumber() + ")");
                }
                return super.onConsoleMessage(cm);
            }
        });

        activePluginWebView = wv;
        pluginWebContainer.removeAllViews();
        pluginWebContainer.addView(wv);
        if (pluginHostTitle != null) {
            pluginHostTitle.setText(manifest.displayName(isChineseUi()));
        }
        refreshActivePluginFuelUi();
        pluginOverlay.setVisibility(View.VISIBLE);
        if (btnReturnToPlugin != null) btnReturnToPlugin.setVisibility(View.GONE);
        wv.loadUrl(expectedOrigin + "/" + manifest.entry);
        Log.i("MusePlugin", "launched id=" + manifest.id + " ver=" + manifest.version);
    }

    private void requestPluginClose(boolean fromBack) {
        WebView page = activePluginWebView;
        if (page == null || activePlugin != BuiltinDualReview.MANIFEST) {
            closeActivePlugin();
            return;
        }
        // The built-in page may dismiss an open sheet or flush its edits before calling host.close().
        page.evaluateJavascript("window.museReviewClose && window.museReviewClose(" + fromBack + ")", handled -> {
            if (page == activePluginWebView && !"true".equals(handled)) closeActivePlugin();
        });
    }

    private void closeActivePlugin() {
        String closingId = activePlugin != null ? activePlugin.id : null;
        if (closingId != null && !closingId.isEmpty()) {
            releaseTextChannelOwner(pluginTextChannelOwner(closingId));
        }
        if (activeFuelAccountId >= 0) {
            WebView fuelWv = webViews != null ? webViews.get(activeFuelAccountId) : null;
            if (fuelWv != null) {
                try {
                    fuelWv.evaluateJavascript(MuseFuelHelper.buildFuelStopScript(), null);
                } catch (Exception ignored) {
                }
            }
        }
        activeFuelRequestId = null;
        activeFuelAccountId = -1L;
        pluginPeekingMuse = false;
        activePlugin = null;
        activePluginStorage = null;
        pendingPluginSttLang = null;

        if (activePluginVoice != null) {
            activePluginVoice.release();
            activePluginVoice = null;
        }
        if (activePluginWebView != null) {
            WebView wv = activePluginWebView;
            activePluginWebView = null;
            try {
                wv.stopLoading();
                wv.removeJavascriptInterface("__MuseHostNative");
                wv.removeJavascriptInterface("MuseReviewActions");
                wv.setWebChromeClient(null);
                wv.setWebViewClient(new WebViewClient());
                if (pluginWebContainer != null) pluginWebContainer.removeView(wv);
                wv.loadUrl("about:blank");
                wv.removeAllViews();
                wv.destroy();
            } catch (Exception ignored) {
            }
        }
        if (pluginOverlay != null) pluginOverlay.setVisibility(View.GONE);
        if (btnReturnToPlugin != null) btnReturnToPlugin.setVisibility(View.GONE);
    }

    private void enterPluginPeekMode() {
        if (activePlugin == null || pluginOverlay == null) return;
        pluginPeekingMuse = true;
        Account acc = resolvePluginFuelAccount();
        if (acc != null && store != null && acc.id != store.getCurrentId()) {
            switchTo(acc.id, false);
        }
        pluginOverlay.setVisibility(View.GONE);
        if (btnReturnToPlugin != null) btnReturnToPlugin.setVisibility(View.VISIBLE);
    }

    private void exitPluginPeekMode() {
        if (activePlugin == null || pluginOverlay == null) return;
        pluginPeekingMuse = false;
        pluginOverlay.setVisibility(View.VISIBLE);
        if (btnReturnToPlugin != null) btnReturnToPlugin.setVisibility(View.GONE);
        refreshLogged(false);
        refreshActivePluginFuelUi();
    }

    private WebView ensureFuelWebViewReady(Account fuelAcc) {
        if (fuelAcc == null) return null;
        activeFuelAccountId = fuelAcc.id;
        if (store != null && store.getCurrentId() != fuelAcc.id) {
            switchTo(fuelAcc.id, false);
        }
        WebView wv = getOrCreateWebView(fuelAcc);
        if (wv != null) {
            wv.onResume();
        }
        return wv;
    }

    private void handlePluginSendTurn(String requestId, String prompt, boolean newChat, String stopMarker) {
        if (activePlugin == null || activePluginWebView == null) return;
        if (isPluginUsingDemoFuel()) {
            emitFuelErrorToPlugin(requestId, "DEMO_MODE", "Offline demo fuel is selected");
            return;
        }
        Account fuelAcc = resolvePluginFuelAccount();
        if (fuelAcc == null) {
            emitFuelErrorToPlugin(requestId, "NO_ACCOUNT", "No Muse account configured");
            return;
        }
        WebView fuelWv = ensureFuelWebViewReady(fuelAcc);
        if (fuelWv == null) {
            emitFuelErrorToPlugin(requestId, "WEBVIEW_UNAVAILABLE", "Cannot initialize Muse WebView");
            return;
        }
        activeFuelRequestId = requestId;
        appendFuelLog("send req=" + requestId + " acc=" + fuelAcc.name + " newChat=" + newChat + " len=" + (prompt != null ? prompt.length() : 0));

        Runnable dispatchSend = () -> {
            if (!requestId.equals(activeFuelRequestId) || activePlugin == null) return;
            fuelWv.evaluateJavascript(MuseFuelHelper.buildFuelBridgeScript(), null);
            fuelWv.evaluateJavascript(MuseFuelHelper.buildFuelSendCall(requestId, prompt, stopMarker), null);
        };

        if (newChat) {
            fuelWv.evaluateJavascript(MuseFuelHelper.buildFuelBridgeScript(), null);
            fuelWv.evaluateJavascript(MuseFuelHelper.buildFuelNewChatCall(), res -> {
                if ("\"stay\"".equals(res)) {
                    dispatchSend.run();
                } else {
                    mainHandler.postDelayed(dispatchSend, 650L);
                }
            });
        } else {
            dispatchSend.run();
        }
    }

    private void handlePluginCancelTurn() {
        activeFuelRequestId = null;
        if (activeFuelAccountId >= 0) {
            WebView fuelWv = webViews != null ? webViews.get(activeFuelAccountId) : null;
            if (fuelWv != null) {
                fuelWv.evaluateJavascript(MuseFuelHelper.buildFuelStopScript(), null);
            }
        }
    }

    // ---------- 内部纯文字快速通道 API（MuseTextChannel：多账号隔离直连，零前台切换） ----------

    /** 纯文字快速通道回调：可被任意宿主内部模块或插件桥直接复用。 */
    public interface TextChannelCallback {
        default void onSent(String requestId, long accountId) {
        }

        default void onDelta(String requestId, long accountId, String text) {
        }

        void onDone(String requestId, long accountId, String text, long durationMs, boolean truncated);

        void onError(String requestId, long accountId, String code, String message);
    }

    private static String pluginTextChannelOwner(String pluginId) {
        return "plugin:" + (pluginId == null ? "" : pluginId);
    }

    /** 列出当前可用于纯文字快速通道的非休眠账号列表（供内部模块与授权插件使用，线程安全）。 */
    public List<Account> listTextChannelAccounts() {
        List<Account> out = new ArrayList<>();
        if (store == null) return out;
        synchronized (store) {
            for (Account a : store.all()) {
                if (a != null && !a.hibernated && a.id > 0L) {
                    out.add(a);
                }
            }
        }
        return out;
    }

    /** 保活并错峰后台预热指定账号的独立 WebView（绝不切换用户当前前台页面）。 */
    public void pinTextChannelAccounts(String ownerTag, Collection<Long> accountIds) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            textChannelRouter.pinAccounts(ownerTag, accountIds);
            if (accountIds == null || accountIds.isEmpty()) return;
            int idx = 0;
            for (Long id : accountIds) {
                if (id == null || id <= 0L) continue;
                final long accId = id;
                final long delayMs = idx * 240L;
                idx++;
                if (delayMs == 0L) {
                    warmTextChannelAccount(accId, null);
                } else {
                    mainHandler.postDelayed(() -> {
                        if (!isFinishing() && !isDestroyed() && textChannelRouter.isProtected(accId)) {
                            warmTextChannelAccount(accId, null);
                        }
                    }, delayMs);
                }
            }
        });
    }

    /** 后台预热单个账号的纯文字旁聊通道（仅用于 MuseTextChannel）：冷启动直达 /thread/new，绝不污染主对话 /，绝不切换前台。 */
    public void warmTextChannelAccount(long accountId, Runnable onReady) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            Account acc = store != null ? store.findById(accountId) : null;
            if (acc == null || acc.hibernated) {
                if (onReady != null) onReady.run();
                return;
            }
            WebView existing = webViews != null ? webViews.get(accountId) : null;
            boolean alreadyLoaded = existing != null
                    && Boolean.TRUE.equals(webLoaded.get((int) accountId))
                    && MuseUrlHelper.isMusePage(existing.getUrl());
            if (alreadyLoaded) {
                if (existing != currentWebView) {
                    existing.setFocusable(false);
                    existing.setFocusableInTouchMode(false);
                    existing.setVisibility(View.INVISIBLE);
                }
                existing.onResume();
                existing.evaluateJavascript(MuseFuelHelper.buildFuelBridgeScript(), null);
                // 若后台已加载的账号停留在主对话 /，预热阶段直接静默切到空白旁聊 /thread/new
                if (existing != currentWebView && !MuseTextChannelRouter.isSideChatUrl(existing.getUrl())) {
                    final java.util.concurrent.atomic.AtomicBoolean fired = new java.util.concurrent.atomic.AtomicBoolean(false);
                    Runnable once = () -> {
                        if (!fired.compareAndSet(false, true)) return;
                        if (isFinishing() || isDestroyed()) return;
                        WebView w = webViews != null ? webViews.get(accountId) : null;
                        if (w != null) {
                            w.onResume();
                            w.evaluateJavascript(MuseFuelHelper.buildFuelBridgeScript(), null);
                        }
                        if (onReady != null) onReady.run();
                    };
                    List<Runnable> list = pendingNetReadyCallbacks.get(accountId);
                    if (list == null) {
                        list = new ArrayList<>();
                        pendingNetReadyCallbacks.put(accountId, list);
                    }
                    list.add(once);
                    existing.loadUrl(MuseTextChannelRouter.SIDE_CHAT_NEW_URL);
                    mainHandler.postDelayed(once, 4500L);
                    return;
                }
                if (onReady != null) onReady.run();
                return;
            }
            // 冷启动：直接创建隐藏态 WebView 并初始加载旁聊页 /thread/new（不改动既有 ensureBackgroundWebViewReady）
            WebView created = getOrCreateWebView(acc, MuseTextChannelRouter.SIDE_CHAT_NEW_URL, false);
            if (created == null) {
                // 非 MULTI_PROFILE 模式下跨号创建被隔离拒绝，不假报 onReady
                if (onReady != null && (isolationManager == null || isolationManager.isMultiProfileActive())) {
                    onReady.run();
                }
                return;
            }
            if (created != currentWebView) {
                created.setFocusable(false);
                created.setFocusableInTouchMode(false);
                created.setVisibility(View.INVISIBLE);
                created.onResume();
                if (currentWebView != null) {
                    currentWebView.bringToFront();
                    currentWebView.requestFocus();
                }
            }
            final java.util.concurrent.atomic.AtomicBoolean fired = new java.util.concurrent.atomic.AtomicBoolean(false);
            Runnable once = () -> {
                if (!fired.compareAndSet(false, true)) return;
                if (isFinishing() || isDestroyed()) return;
                WebView readyWv = webViews != null ? webViews.get(accountId) : null;
                if (readyWv != null) {
                    if (readyWv != currentWebView) {
                        readyWv.setFocusable(false);
                        readyWv.setFocusableInTouchMode(false);
                        readyWv.setVisibility(View.INVISIBLE);
                        if (currentWebView != null) {
                            currentWebView.bringToFront();
                            currentWebView.requestFocus();
                        }
                    }
                    readyWv.onResume();
                    readyWv.evaluateJavascript(MuseFuelHelper.buildFuelBridgeScript(), null);
                }
                if (onReady != null) onReady.run();
            };
            List<Runnable> list = pendingNetReadyCallbacks.get(accountId);
            if (list == null) {
                list = new ArrayList<>();
                pendingNetReadyCallbacks.put(accountId, list);
            }
            list.add(once);
            mainHandler.postDelayed(once, 9000L);
        });
    }

    /**
     * 内部纯文字快速通道核心入口：向指定 accountId 直发一轮纯文字请求。
     * 跨账号真并发，同账号自动按 FIFO 串行排队，且绝不切换当前前台账号页。
     */
    public String sendTextChannelTurn(
            String requestId,
            long accountId,
            String prompt,
            boolean newChat,
            String stopMarker,
            String ownerTag,
            TextChannelCallback callback) {
        final String reqId = (requestId != null && !requestId.trim().isEmpty())
                ? requestId.trim()
                : ("itc_" + accountId + "_" + textChannelSeq.getAndIncrement() + "_" + System.currentTimeMillis());
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                if (callback != null) callback.onError(reqId, accountId, "HOST_CLOSED", "Host activity closed");
                return;
            }
            Account acc = store != null ? store.findById(accountId) : null;
            if (acc == null) {
                if (callback != null) callback.onError(reqId, accountId, "ACCOUNT_NOT_FOUND", "Target Muse account not found");
                return;
            }
            if (acc.hibernated) {
                if (callback != null) callback.onError(reqId, accountId, "ACCOUNT_HIBERNATED", "Target Muse account is hibernated");
                return;
            }
            if (prompt == null || prompt.trim().isEmpty()) {
                if (callback != null) callback.onError(reqId, accountId, "EMPTY_PROMPT", "Prompt is empty");
                return;
            }
            MuseTextChannelRouter.Request req = new MuseTextChannelRouter.Request(
                    reqId, accountId, prompt, newChat, stopMarker, ownerTag, System.currentTimeMillis());
            MuseTextChannelRouter.EnqueueResult res = textChannelRouter.enqueue(req);
            if (!res.accepted) {
                if (callback != null) callback.onError(reqId, accountId, "DUPLICATE_REQUEST", "Request could not be enqueued");
                return;
            }
            if (callback != null) {
                textChannelCallbacks.put(reqId, callback);
            }
            appendFuelLog("tc enqueue req=" + reqId + " acc=" + acc.name + "(" + accountId + ") startNow=" + res.startNow
                    + " q=" + res.queueDepth + " newChat=" + newChat + " len=" + prompt.length());
            if (res.startNow) {
                dispatchTextChannelRequest(req);
            }
        });
        return reqId;
    }

    private void dispatchTextChannelRequest(final MuseTextChannelRouter.Request req) {
        if (req == null || isFinishing() || isDestroyed()) return;
        if (!textChannelRouter.isActiveRequest(req.accountId, req.requestId)) return;

        final Account targetAcc = store != null ? store.findById(req.accountId) : null;
        if (targetAcc == null || targetAcc.hibernated) {
            failActiveTextChannelRequest(req.accountId, req.requestId, "ACCOUNT_UNAVAILABLE", "Target Muse account unavailable");
            return;
        }

        ProxyHelper.applyForAccount(targetAcc.id, targetAcc.currentProxy(), false, () -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (!textChannelRouter.isActiveRequest(req.accountId, req.requestId)) return;
            warmTextChannelAccount(req.accountId, () -> {
                if (isFinishing() || isDestroyed()) return;
                if (!textChannelRouter.isActiveRequest(req.accountId, req.requestId)) return;
                final WebView targetWv = webViews != null ? webViews.get(req.accountId) : null;
                if (targetWv == null) {
                    failActiveTextChannelRequest(req.accountId, req.requestId, "WEBVIEW_UNAVAILABLE", "Cannot initialize Muse WebView");
                    return;
                }
                targetWv.onResume();

                final Runnable sendNow = () -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (!textChannelRouter.isActiveRequest(req.accountId, req.requestId)) return;
                    WebView liveWv = webViews != null ? webViews.get(req.accountId) : null;
                    if (liveWv == null) {
                        failActiveTextChannelRequest(req.accountId, req.requestId, "WEBVIEW_UNAVAILABLE", "Muse WebView evicted");
                        return;
                    }
                    liveWv.onResume();
                    liveWv.evaluateJavascript(MuseFuelHelper.buildFuelBridgeScript(), null);
                    liveWv.evaluateJavascript(MuseFuelHelper.buildFuelSendCall(
                            req.requestId, req.prompt, req.stopMarker, req.sideChatOnly), null);
                };

                final Runnable navigateToFreshSideChat = () -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (!textChannelRouter.isActiveRequest(req.accountId, req.requestId)) return;
                    WebView navWv = webViews != null ? webViews.get(req.accountId) : null;
                    if (navWv == null) {
                        failActiveTextChannelRequest(req.accountId, req.requestId, "WEBVIEW_UNAVAILABLE", "Muse WebView evicted");
                        return;
                    }
                    final java.util.concurrent.atomic.AtomicBoolean fired = new java.util.concurrent.atomic.AtomicBoolean(false);
                    Runnable onceSend = () -> {
                        if (fired.compareAndSet(false, true)) sendNow.run();
                    };
                    List<Runnable> cbs = pendingNetReadyCallbacks.get(req.accountId);
                    if (cbs == null) {
                        cbs = new ArrayList<>();
                        pendingNetReadyCallbacks.put(req.accountId, cbs);
                    }
                    cbs.add(onceSend);
                    appendFuelLog("tc open side-chat req=" + req.requestId + " acc=" + req.accountId);
                    navWv.loadUrl(MuseTextChannelRouter.SIDE_CHAT_NEW_URL);
                    mainHandler.postDelayed(onceSend, 4500L);
                };

                String curUrl = targetWv.getUrl();
                boolean onSideChat = MuseTextChannelRouter.isSideChatUrl(curUrl);
                boolean onNewDraft = MuseTextChannelRouter.isNewSideChatDraftUrl(curUrl);
                boolean mustOpenFreshSideChat = req.newChat || (req.sideChatOnly && !onSideChat);

                if (mustOpenFreshSideChat) {
                    if (onNewDraft) {
                        targetWv.evaluateJavascript(MuseFuelHelper.buildFuelBridgeScript(), null);
                        targetWv.evaluateJavascript(MuseFuelHelper.buildFuelNewSideChatCall(), res -> {
                            if (!textChannelRouter.isActiveRequest(req.accountId, req.requestId)) return;
                            if ("\"stay\"".equals(res)) {
                                sendNow.run();
                            } else {
                                final java.util.concurrent.atomic.AtomicBoolean fired = new java.util.concurrent.atomic.AtomicBoolean(false);
                                Runnable onceSend = () -> {
                                    if (fired.compareAndSet(false, true)) sendNow.run();
                                };
                                List<Runnable> cbs = pendingNetReadyCallbacks.get(req.accountId);
                                if (cbs == null) {
                                    cbs = new ArrayList<>();
                                    pendingNetReadyCallbacks.put(req.accountId, cbs);
                                }
                                cbs.add(onceSend);
                                mainHandler.postDelayed(onceSend, 4200L);
                            }
                        });
                    } else {
                        navigateToFreshSideChat.run();
                    }
                } else {
                    sendNow.run();
                }
            });
        }));
    }

    private void failActiveTextChannelRequest(long accountId, String requestId, String code, String message) {
        MuseTextChannelRouter.CompleteResult comp = textChannelRouter.complete(accountId, requestId);
        TextChannelCallback cb = textChannelCallbacks.remove(requestId);
        if (cb != null) {
            cb.onError(requestId, accountId, code, message);
        }
        if (comp.nextToStart != null) {
            dispatchTextChannelRequest(comp.nextToStart);
        }
    }

    /** 按 requestId 取消单条纯文字通道请求。 */
    public void cancelTextChannelRequest(String requestId) {
        runOnUiThread(() -> {
            MuseTextChannelRouter.CancelResult res = textChannelRouter.cancelRequest(requestId);
            if (res.cancelled == null) return;
            if (res.wasActive) {
                stopFuelScriptOnAccount(res.cancelled.accountId);
            }
            TextChannelCallback cb = textChannelCallbacks.remove(res.cancelled.requestId);
            if (cb != null) {
                cb.onError(res.cancelled.requestId, res.cancelled.accountId, "CANCELLED", "Cancelled");
            }
            if (res.nextToStart != null) {
                dispatchTextChannelRequest(res.nextToStart);
            }
        });
    }

    /** 取消指定账号上的全部纯文字通道请求。 */
    public void cancelTextChannelAccount(long accountId) {
        runOnUiThread(() -> {
            MuseTextChannelRouter.BulkCancelResult res = textChannelRouter.cancelAccount(accountId);
            for (Long stoppedId : res.stoppedActiveAccounts) {
                stopFuelScriptOnAccount(stoppedId);
            }
            for (MuseTextChannelRouter.Request r : res.cancelledRequests) {
                TextChannelCallback cb = textChannelCallbacks.remove(r.requestId);
                if (cb != null) {
                    cb.onError(r.requestId, r.accountId, "CANCELLED", "Cancelled");
                }
            }
        });
    }

    /** 取消某归属方（如已关闭插件）的全部请求并释放其账号保活锁。 */
    public void releaseTextChannelOwner(String ownerTag) {
        runOnUiThread(() -> {
            MuseTextChannelRouter.BulkCancelResult res = textChannelRouter.cancelOwner(ownerTag);
            for (Long stoppedId : res.stoppedActiveAccounts) {
                stopFuelScriptOnAccount(stoppedId);
            }
            for (MuseTextChannelRouter.Request r : res.cancelledRequests) {
                TextChannelCallback cb = textChannelCallbacks.remove(r.requestId);
                if (cb != null) {
                    cb.onError(r.requestId, r.accountId, "CANCELLED", "Owner released");
                }
            }
            for (MuseTextChannelRouter.Request next : res.nextToStart) {
                dispatchTextChannelRequest(next);
            }
        });
    }

    private void stopFuelScriptOnAccount(long accountId) {
        if (accountId <= 0L || webViews == null) return;
        WebView wv = webViews.get(accountId);
        if (wv != null) {
            try {
                wv.evaluateJavascript(MuseFuelHelper.buildFuelStopScript(), null);
            } catch (Exception ignored) {
            }
        }
    }

    private void enterTextChannelPeekMode(long accountId) {
        if (activePlugin == null || pluginOverlay == null) return;
        Account acc = store != null ? store.findById(accountId) : null;
        if (acc == null || acc.hibernated) {
            if (activePlugin == BuiltinDualReview.MANIFEST) {
                dispatchPluginContextChanged();
                return;
            }
            enterPluginPeekMode();
            return;
        }
        pluginPeekingMuse = true;
        if (store != null && acc.id != store.getCurrentId()) {
            switchTo(acc.id, false);
        }
        pluginOverlay.setVisibility(View.GONE);
        if (btnReturnToPlugin != null) btnReturnToPlugin.setVisibility(View.VISIBLE);
    }

    private void emitFuelErrorToPlugin(String requestId, String code, String message) {
        emitFuelErrorToPlugin(requestId, -1L, code, message);
    }

    private void emitFuelErrorToPlugin(String requestId, long accountId, String code, String message) {
        try {
            JSONObject o = new JSONObject();
            o.put("event", "fuelError");
            o.put("requestId", requestId != null ? requestId : "");
            if (accountId > 0L) o.put("accountId", accountId);
            o.put("code", code != null ? code : "FUEL_ERROR");
            o.put("message", message != null ? message : "");
            dispatchToPluginWebView(o);
        } catch (Exception ignored) {
        }
    }

    private final class MuseFuelNativeBridge {
        private final long accountId;

        MuseFuelNativeBridge(long accountId) {
            this.accountId = accountId;
        }

        @JavascriptInterface
        public void onFuelEvent(String rawJson) {
            if (rawJson == null || rawJson.isEmpty()) return;
            runOnUiThread(() -> {
                try {
                    JSONObject msg = new JSONObject(rawJson);
                    String type = msg.optString("type", "");
                    String reqId = msg.optString("requestId", "");

                    // 1. 优先路由至内部纯文字快速通道（支持多账号并发 + 同账号 FIFO 队列 + 内部模块直接复用）
                    if (textChannelRouter.isActiveRequest(accountId, reqId)) {
                        TextChannelCallback cb = textChannelCallbacks.get(reqId);
                        if ("sent".equals(type)) {
                            appendFuelLog("tc sent ok req=" + reqId + " acc=" + accountId);
                            if (cb != null) cb.onSent(reqId, accountId);
                            return;
                        }
                        if ("delta".equals(type)) {
                            if (cb != null) cb.onDelta(reqId, accountId, msg.optString("text", ""));
                            return;
                        }
                        if ("done".equals(type)) {
                            String text = msg.optString("text", "");
                            long dur = msg.optLong("durationMs", 0L);
                            boolean truncated = msg.optBoolean("truncated", false);
                            appendFuelLog("tc done req=" + reqId + " acc=" + accountId + " chars=" + text.length() + " ms=" + dur);
                            MuseTextChannelRouter.CompleteResult comp = textChannelRouter.complete(accountId, reqId);
                            TextChannelCallback doneCb = textChannelCallbacks.remove(reqId);
                            if (doneCb != null) doneCb.onDone(reqId, accountId, text, dur, truncated);
                            if (comp.nextToStart != null) dispatchTextChannelRequest(comp.nextToStart);
                            return;
                        }
                        if ("error".equals(type)) {
                            String code = msg.optString("code", "FUEL_ERROR");
                            String errMsg = msg.optString("message", "");
                            String debug = msg.optString("debug", "");
                            appendFuelLog("tc err req=" + reqId + " acc=" + accountId + " code=" + code + " " + errMsg
                                    + (debug.isEmpty() ? "" : " | " + debug));
                            failActiveTextChannelRequest(accountId, reqId, code, errMsg);
                            return;
                        }
                        return;
                    }

                    // 2. 兼容既有单账号插件燃料通道（bridgeVersion 1 旧接口零破坏）
                    if (activePlugin == null || activePluginWebView == null || accountId != activeFuelAccountId) {
                        return;
                    }
                    if (!reqId.equals(activeFuelRequestId)) return;

                    if ("sent".equals(type)) {
                        appendFuelLog("sent ok req=" + reqId);
                        return;
                    }
                    if ("delta".equals(type)) {
                        JSONObject out = new JSONObject();
                        out.put("event", "fuelDelta");
                        out.put("requestId", reqId);
                        out.put("accountId", accountId);
                        out.put("text", msg.optString("text", ""));
                        dispatchToPluginWebView(out);
                        return;
                    }
                    if ("done".equals(type)) {
                        activeFuelRequestId = null;
                        String text = msg.optString("text", "");
                        long dur = msg.optLong("durationMs", 0L);
                        appendFuelLog("done req=" + reqId + " chars=" + text.length() + " ms=" + dur);
                        JSONObject out = new JSONObject();
                        out.put("event", "fuelDone");
                        out.put("requestId", reqId);
                        out.put("accountId", accountId);
                        out.put("text", text);
                        out.put("fuelMode", "live");
                        out.put("durationMs", dur);
                        out.put("truncated", msg.optBoolean("truncated", false));
                        dispatchToPluginWebView(out);
                        return;
                    }
                    if ("error".equals(type)) {
                        activeFuelRequestId = null;
                        String code = msg.optString("code", "FUEL_ERROR");
                        String errMsg = msg.optString("message", "");
                        String debug = msg.optString("debug", "");
                        appendFuelLog("err req=" + reqId + " code=" + code + " " + errMsg
                                + (debug.isEmpty() ? "" : " | " + debug));
                        emitFuelErrorToPlugin(reqId, accountId, code, errMsg);
                    }
                } catch (Exception e) {
                    appendFuelLog("parse err: " + e.getMessage());
                }
            });
        }
    }

    private final class ReviewActions {
        private final WebView page;

        ReviewActions(WebView page) { this.page = page; }

        private boolean ready(String text) {
            return !isFinishing() && !isDestroyed() && activePlugin == BuiltinDualReview.MANIFEST
                    && activePluginWebView == page && page.isShown() && text != null && !text.trim().isEmpty()
                    && ("https://" + BuiltinDualReview.HOST + "/" + BuiltinDualReview.MANIFEST.entry).equals(page.getUrl());
        }

        @JavascriptInterface public void favorite(String text, long accountId) {
            runOnUiThread(() -> {
                if (!ready(text)) return;
                Account source = accountId > 0 ? store.findById(accountId) : null;
                ProductivityPanels.editFavorite(buildProductivityHost(), favoritesStore, text, null,
                        source == null ? 0L : source.id,
                        source == null ? getString(R.string.prod_nav_compare) : source.name, "");
            });
        }

        @JavascriptInterface public void exportMarkdown(String markdown) {
            runOnUiThread(() -> {
                if (!ready(markdown) || pendingReviewMarkdown != null) return;
                pendingReviewMarkdown = markdown;
                try {
                    reviewExportLauncher.launch("Muse-review-" + System.currentTimeMillis() + ".md");
                } catch (RuntimeException unavailable) {
                    pendingReviewMarkdown = null;
                    toast(getString(R.string.work_export_failed));
                }
            });
        }
    }

    private void onReviewExportPicked(Uri uri) {
        String markdown = pendingReviewMarkdown;
        pendingReviewMarkdown = null;
        if (uri == null) return;
        if (markdown == null) {
            toast(getString(R.string.work_export_failed));
            return;
        }
        downloadExecutor.execute(() -> {
            try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException("No output stream");
                out.write(markdown.getBytes(StandardCharsets.UTF_8));
            } catch (IOException | RuntimeException failure) {
                runOnUiThread(() -> toast(getString(R.string.work_export_failed)));
                return;
            }
            runOnUiThread(() -> toast(getString(R.string.work_export_saved)));
        });
    }

    private final class PluginHostNativeBridge {
        private final String pluginId;

        private final WebView owner;

        PluginHostNativeBridge(String pluginId, WebView owner) {
            this.pluginId = pluginId;
            this.owner = owner;
        }

        private boolean isCurrent() {
            PluginManifest current = activePlugin;
            return owner == activePluginWebView && current != null && pluginId.equals(current.id);
        }

        @JavascriptInterface
        public String getContextJson() {
            return cachedPluginContextJson;
        }

        @JavascriptInterface
        public String startSession(String optsJson) {
            JSONObject res = new JSONObject();
            try {
                boolean newChat = false;
                if (optsJson != null && !optsJson.isEmpty()) {
                    newChat = new JSONObject(optsJson).optBoolean("newChat", false);
                }
                final boolean doNewChat = newChat;
                runOnUiThread(() -> {
                    if (!isCurrent()) return;
                    if (!isPluginUsingDemoFuel()) {
                        Account acc = resolvePluginFuelAccount();
                        WebView wv = ensureFuelWebViewReady(acc);
                        if (wv != null && doNewChat) {
                            wv.evaluateJavascript(MuseFuelHelper.buildFuelBridgeScript(), null);
                            wv.evaluateJavascript(MuseFuelHelper.buildFuelNewChatCall(), null);
                        }
                    }
                });
                res.put("ok", true);
                res.put("fuelMode", isPluginUsingDemoFuel() ? "demo" : "live");
            } catch (Exception ignored) {
            }
            return res.toString();
        }

        @JavascriptInterface
        public void sendTurn(String requestId, String prompt, boolean newChat) {
            sendTurnWithMarker(requestId, prompt, newChat, "");
        }

        @JavascriptInterface
        public void sendTurnWithMarker(String requestId, String prompt, boolean newChat, String stopMarker) {
            runOnUiThread(() -> {
                if (!isCurrent()) return;
                handlePluginSendTurn(requestId, prompt, newChat, stopMarker);
            });
        }

        @JavascriptInterface
        public void cancelTurn() {
            runOnUiThread(() -> {
                if (!isCurrent()) return;
                handlePluginCancelTurn();
            });
        }

        private boolean canAccessAccount(long targetAccountId) {
            if (!isCurrent() || targetAccountId <= 0L) return false;
            if (activePlugin.hasPermission("muse.fuel.multi")) return true;
            Account def = resolvePluginFuelAccount();
            return def != null && def.id == targetAccountId && activePlugin.hasPermission("muse.fuel");
        }

        @JavascriptInterface
        public String listTextChannelAccountsJson() {
            if (!isCurrent()) return "[]";
            long curId = store != null ? store.getCurrentId() : -1L;
            Account def = resolvePluginFuelAccount();
            long defId = def != null ? def.id : -1L;
            if (activePlugin.hasPermission("muse.fuel.multi")) {
                return MuseFuelHelper.buildTextChannelAccountsJson(listTextChannelAccounts(), curId, defId);
            }
            if (def != null && !def.hibernated && activePlugin.hasPermission("muse.fuel")) {
                return MuseFuelHelper.buildTextChannelAccountsJson(Collections.singletonList(def), curId, defId);
            }
            return "[]";
        }

        @JavascriptInterface
        public String warmUpTextChannel(String accountIdsJson) {
            JSONObject res = new JSONObject();
            try {
                if (!isCurrent()) {
                    res.put("ok", false);
                    res.put("count", 0);
                    return res.toString();
                }
                List<Long> allowed = new ArrayList<>();
                if (accountIdsJson != null && !accountIdsJson.trim().isEmpty()) {
                    JSONArray arr = new JSONArray(accountIdsJson);
                    for (int i = 0; i < arr.length(); i++) {
                        long id = arr.optLong(i, -1L);
                        if (id > 0L && canAccessAccount(id) && !allowed.contains(id)) {
                            allowed.add(id);
                        }
                    }
                }
                pinTextChannelAccounts(pluginTextChannelOwner(pluginId), allowed);
                res.put("ok", true);
                res.put("count", allowed.size());
            } catch (Exception ignored) {
                try {
                    res.put("ok", false);
                    res.put("count", 0);
                } catch (Exception ignored2) {
                }
            }
            return res.toString();
        }

        @JavascriptInterface
        public void sendTurnToAccount(String requestId, long accountId, String prompt, boolean newChat, String stopMarker) {
            runOnUiThread(() -> {
                if (!isCurrent()) return;
                if (!canAccessAccount(accountId)) {
                    emitFuelErrorToPlugin(requestId, accountId, "PERMISSION_DENIED", "Plugin lacks muse.fuel.multi permission for target account");
                    return;
                }
                sendTextChannelTurn(requestId, accountId, prompt, newChat, stopMarker,
                        pluginTextChannelOwner(pluginId), new TextChannelCallback() {
                            @Override
                            public void onDelta(String reqId, long accId, String text) {
                                if (!isCurrent()) return;
                                try {
                                    JSONObject out = new JSONObject();
                                    out.put("event", "fuelDelta");
                                    out.put("requestId", reqId);
                                    out.put("accountId", accId);
                                    out.put("text", text != null ? text : "");
                                    dispatchToPluginWebView(out);
                                } catch (Exception ignored) {
                                }
                            }

                            @Override
                            public void onDone(String reqId, long accId, String text, long durationMs, boolean truncated) {
                                if (!isCurrent()) return;
                                try {
                                    JSONObject out = new JSONObject();
                                    out.put("event", "fuelDone");
                                    out.put("requestId", reqId);
                                    out.put("accountId", accId);
                                    out.put("text", text != null ? text : "");
                                    out.put("fuelMode", "direct");
                                    out.put("durationMs", durationMs);
                                    out.put("truncated", truncated);
                                    dispatchToPluginWebView(out);
                                } catch (Exception ignored) {
                                }
                            }

                            @Override
                            public void onError(String reqId, long accId, String code, String message) {
                                if (!isCurrent()) return;
                                emitFuelErrorToPlugin(reqId, accId, code, message);
                            }
                        });
            });
        }

        @JavascriptInterface
        public void cancelTextChannelRequest(String requestId) {
            runOnUiThread(() -> {
                if (!isCurrent()) return;
                MuseTextChannelRouter.Request target = textChannelRouter.findRequest(requestId);
                if (target != null && pluginTextChannelOwner(pluginId).equals(target.ownerTag)) {
                    MainActivity.this.cancelTextChannelRequest(requestId);
                }
            });
        }

        @JavascriptInterface
        public void cancelTextChannelAccount(long accountId) {
            runOnUiThread(() -> {
                if (!isCurrent() || !canAccessAccount(accountId)) return;
                MuseTextChannelRouter.Request active = textChannelRouter.getActiveRequest(accountId);
                if (active != null && pluginTextChannelOwner(pluginId).equals(active.ownerTag)) {
                    MainActivity.this.cancelTextChannelRequest(active.requestId);
                }
            });
        }

        @JavascriptInterface
        public void releaseTextChannel() {
            runOnUiThread(() -> {
                if (!isCurrent()) return;
                releaseTextChannelOwner(pluginTextChannelOwner(pluginId));
            });
        }

        @JavascriptInterface
        public void peekAccountChat(long accountId) {
            runOnUiThread(() -> {
                if (!isCurrent() || !canAccessAccount(accountId)) return;
                enterTextChannelPeekMode(accountId);
            });
        }

        @JavascriptInterface
        public void peekMuseChat() {
            runOnUiThread(() -> {
                if (isCurrent()) enterPluginPeekMode();
            });
        }

        @JavascriptInterface
        public void openFuelPicker() {
            runOnUiThread(() -> {
                if (isCurrent()) showPluginFuelPickerDialog(null);
            });
        }

        @JavascriptInterface
        public void closePlugin() {
            runOnUiThread(() -> {
                if (isCurrent()) closeActivePlugin();
            });
        }

        @JavascriptInterface
        public String storageGet(String key) {
            PluginStorage st = activePluginStorage;
            return (isCurrent() && st != null) ? st.get(key) : null;
        }

        @JavascriptInterface
        public boolean storageSet(String key, String value) {
            PluginStorage st = activePluginStorage;
            return isCurrent() && st != null && st.set(key, value);
        }

        @JavascriptInterface
        public boolean storageRemove(String key) {
            PluginStorage st = activePluginStorage;
            return isCurrent() && st != null && st.remove(key);
        }

        @JavascriptInterface
        public boolean storageClear() {
            PluginStorage st = activePluginStorage;
            return isCurrent() && st != null && st.clear();
        }

        @JavascriptInterface
        public boolean ttsIsAvailable() {
            PluginVoiceHelper vh = activePluginVoice;
            return isCurrent() && vh != null && vh.isTtsAvailable();
        }

        @JavascriptInterface
        public String ttsListVoicesJson() {
            PluginVoiceHelper vh = activePluginVoice;
            return (isCurrent() && vh != null) ? vh.listVoicesJson() : "[]";
        }

        @JavascriptInterface
        public boolean ttsSpeak(String utteranceId, String text, String optsJson) {
            PluginVoiceHelper vh = activePluginVoice;
            return isCurrent() && vh != null && vh.speak(utteranceId, text, optsJson);
        }

        @JavascriptInterface
        public void ttsStop() {
            PluginVoiceHelper vh = activePluginVoice;
            if (isCurrent() && vh != null) vh.stopTts();
        }

        @JavascriptInterface
        public boolean sttIsAvailable() {
            PluginVoiceHelper vh = activePluginVoice;
            return isCurrent() && vh != null && vh.isSttAvailable();
        }

        @JavascriptInterface
        public boolean sttStart(String langTag) {
            if (!isCurrent() || activePluginVoice == null || !activePluginVoice.isSttAvailable()) {
                return false;
            }
            runOnUiThread(() -> {
                if (!isCurrent() || activePluginVoice == null) return;
                if (ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED) {
                    pendingPluginSttLang = langTag;
                    ActivityCompat.requestPermissions(MainActivity.this,
                            new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PLUGIN_MIC);
                    return;
                }
                activePluginVoice.startStt(langTag);
            });
            return true;
        }

        @JavascriptInterface
        public void sttStop() {
            PluginVoiceHelper vh = activePluginVoice;
            if (isCurrent() && vh != null) vh.stopStt();
        }
    }

    // ---------- 其他 ----------

    private void confirmToggleStrongIsolation(Dialog parentDialog, boolean enable) {
        if (isFinishing() || isDestroyed() || isolationManager == null) return;
        new AlertDialog.Builder(this)
                .setTitle(enable
                        ? R.string.gs_isolation_confirm_enable_title
                        : R.string.gs_isolation_confirm_disable_title)
                .setMessage(enable
                        ? R.string.gs_isolation_confirm_enable_msg
                        : R.string.gs_isolation_confirm_disable_msg)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.gs_isolation_confirm_ok, (d, w) -> {
                    if (!isolationManager.setForceProcessIsolation(enable)) {
                        toast(getString(R.string.toast_config_save_failed));
                        return;
                    }
                    if (parentDialog != null && parentDialog.isShowing()) {
                        try { parentDialog.dismiss(); } catch (Exception ignored) {}
                    }
                    long targetId = store != null ? store.getCurrentId() : -1L;
                    performProcessAccountSwitch(targetId, null, false, 1);
                })
                .show();
    }

    private void refreshIsolationFootnoteUi() {
        if (drawerFootnote == null || isolationManager == null) return;
        WebViewIsolationManager.Mode mode = isolationManager.getMode();
        if (mode == WebViewIsolationManager.Mode.PROCESS_DIRECTORY) {
            drawerFootnote.setText(R.string.drawer_footnote_process);
        } else if (mode == WebViewIsolationManager.Mode.UNISOLATED_SHARED) {
            drawerFootnote.setText(R.string.drawer_footnote_unisolated);
        } else {
            drawerFootnote.setText(R.string.drawer_footnote_short);
        }
    }

    private void openSystemWebViewUpdate() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("market://details?id=com.google.android.webview")));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(
                        "https://play.google.com/store/apps/details?id=com.google.android.webview")));
            } catch (Exception ignored) {
            }
        }
    }

    /** 仅当 MULTI_PROFILE 与进程目录隔离均不可用时的诚实提示（不再伪装隔离多号） */
    private void showWebViewCompatDialog() {
        if (isFinishing() || isDestroyed()) return;
        new AlertDialog.Builder(this)
                .setTitle(R.string.webview_compat_title)
                .setMessage(R.string.webview_compat_msg)
                .setCancelable(true)
                .setPositiveButton(R.string.webview_compat_continue, (d, w) -> {
                    if (store != null) store.setWebViewCompatNoticeDismissed(true);
                })
                .setNegativeButton(R.string.webview_update_btn, (d, w) -> {
                    if (store != null) store.setWebViewCompatNoticeDismissed(true);
                    openSystemWebViewUpdate();
                })
                .show();
    }

    /** 受限单环境模式下点击添加第二个账号时的拦截弹窗（严禁伪装创建共享登录态的假多号） */
    private void showUnisolatedMultiAccountBlockedDialog() {
        if (isFinishing() || isDestroyed()) return;
        new AlertDialog.Builder(this)
                .setTitle(R.string.webview_unisolated_add_title)
                .setMessage(R.string.webview_unisolated_add_msg)
                .setCancelable(true)
                .setPositiveButton(R.string.webview_compat_continue, null)
                .setNegativeButton(R.string.webview_update_btn, (d, w) -> openSystemWebViewUpdate())
                .show();
    }

    // ---------- 本地共享区（方案一：多账号零登录接力） ----------

    private void initSharedSpaceUi() {
        sharedSpaceEnabled = store.isSharedSpaceEnabled();
        sharedAutoArchiveEnabled = store.isSharedSpaceAutoArchive();
        networkConcurrency = store.getNetworkConcurrency();
        try {
            sharedSpace = new SharedSpaceStore(new File(getFilesDir(), "shared_space"));
            workflowEngine = new WorkflowEngine(sharedSpace);
        } catch (IOException e) {
            Log.w("MuseSharedSpace", "init failed: " + e.getMessage());
            sharedSpace = null;
            workflowEngine = null;
        }

        railSharedWrap = findViewById(R.id.railSharedWrap);
        btnRailShared = findViewById(R.id.btnRailShared);
        railSharedBadge = findViewById(R.id.railSharedBadge);
        tabShared = findViewById(R.id.tabShared);
        sharedSpacePanel = findViewById(R.id.sharedSpacePanel);
        btnSharedWsPicker = findViewById(R.id.btnSharedWsPicker);
        sharedBoundAccountsText = findViewById(R.id.sharedBoundAccountsText);
        sharedUnboundWarning = findViewById(R.id.sharedUnboundWarning);
        btnSharedNewWs = findViewById(R.id.btnSharedNewWs);
        btnSharedImportWs = findViewById(R.id.btnSharedImportWs);
        btnSharedExportWs = findViewById(R.id.btnSharedExportWs);
        btnSharedDeleteWs = findViewById(R.id.btnSharedDeleteWs);
        btnSharedClearWs = findViewById(R.id.btnSharedClearWs);
        btnSharedClipboard = findViewById(R.id.btnSharedClipboard);
        btnSharedAddFiles = findViewById(R.id.btnSharedAddFiles);
        btnSharedAutoArchive = findViewById(R.id.btnSharedAutoArchive);
        sharedSpaceSummary = findViewById(R.id.sharedSpaceSummary);
        btnSharedSelectAll = findViewById(R.id.btnSharedSelectAll);
        sharedSpaceEmpty = findViewById(R.id.sharedSpaceEmpty);
        sharedItemList = findViewById(R.id.sharedItemList);
        btnSharedFeed = findViewById(R.id.btnSharedFeed);
        sharedFeedHint = findViewById(R.id.sharedFeedHint);
        sharedSubTabBar = findViewById(R.id.sharedSubTabBar);
        btnSharedSubWorkflow = findViewById(R.id.btnSharedSubWorkflow);
        btnSharedSubFiles = findViewById(R.id.btnSharedSubFiles);
        btnSharedSubHandoffs = findViewById(R.id.btnSharedSubHandoffs);
        sharedWorkflowView = findViewById(R.id.sharedWorkflowView);
        sharedFilesView = findViewById(R.id.sharedFilesView);
        sharedHandoffsView = findViewById(R.id.sharedHandoffsView);
        btnWfSetup = findViewById(R.id.btnWfSetup);
        btnWfImportDag = findViewById(R.id.btnWfImportDag);
        btnWfAutoSend = findViewById(R.id.btnWfAutoSend);
        workflowGoalCard = findViewById(R.id.workflowGoalCard);
        workflowGoalText = findViewById(R.id.workflowGoalText);
        workflowPlannerText = findViewById(R.id.workflowPlannerText);
        btnWfDispatchPlanner = findViewById(R.id.btnWfDispatchPlanner);
        btnWfDispatchReplan = findViewById(R.id.btnWfDispatchReplan);
        workflowStatusText = findViewById(R.id.workflowStatusText);
        workflowEmptyText = findViewById(R.id.workflowEmptyText);
        workflowNodeList = findViewById(R.id.workflowNodeList);

        if (btnRailShared != null) {
            btnRailShared.setOnClickListener(v -> {
                showingTaskTab = false;
                showingSharedTab = true;
                refreshTaskBoardVisibility();
                renderSharedSpace(true);
                openSidePanel();
            });
        }
        if (tabShared != null) {
            tabShared.setOnClickListener(v -> {
                showingTaskTab = false;
                showingSharedTab = true;
                refreshTaskBoardVisibility();
                renderSharedSpace(true);
            });
        }
        if (btnSharedWsPicker != null) btnSharedWsPicker.setOnClickListener(v -> showSharedWorkspaceSwitchDialog());
        if (btnSharedNewWs != null) btnSharedNewWs.setOnClickListener(v -> showNewSharedWorkspaceDialog());
        if (btnSharedImportWs != null) btnSharedImportWs.setOnClickListener(v -> startImportSharedArchivePicker());
        if (btnSharedExportWs != null) btnSharedExportWs.setOnClickListener(v -> startExportSharedArchivePicker());
        if (btnSharedDeleteWs != null) btnSharedDeleteWs.setOnClickListener(v -> confirmDeleteSharedWorkspace());
        if (btnSharedClearWs != null) btnSharedClearWs.setOnClickListener(v -> confirmClearSharedWorkspace());
        if (btnSharedClipboard != null) btnSharedClipboard.setOnClickListener(v -> saveClipboardToSharedSpace());
        if (btnSharedAddFiles != null) btnSharedAddFiles.setOnClickListener(v -> startAddFilesToSharedSpacePicker());
        if (btnSharedAutoArchive != null) {
            btnSharedAutoArchive.setOnClickListener(v -> setSharedAutoArchiveEnabled(!sharedAutoArchiveEnabled));
        }
        if (btnSharedSelectAll != null) btnSharedSelectAll.setOnClickListener(v -> toggleSelectAllSharedItems());
        if (btnSharedFeed != null) btnSharedFeed.setOnClickListener(v -> feedSelectedSharedItemsToCurrentAccount());
        if (btnSharedSubWorkflow != null) {
            btnSharedSubWorkflow.setOnClickListener(v -> {
                showingWorkflowSubTab = true;
                showingSharedHandoffSubTab = false;
                renderSharedSpace(true);
            });
        }
        if (btnSharedSubFiles != null) {
            btnSharedSubFiles.setOnClickListener(v -> {
                showingWorkflowSubTab = false;
                showingSharedHandoffSubTab = false;
                renderSharedSpace(true);
            });
        }
        if (btnSharedSubHandoffs != null) {
            btnSharedSubHandoffs.setOnClickListener(v -> {
                showingSharedHandoffSubTab = true;
                showingWorkflowSubTab = false;
                renderSharedSpace(true);
            });
        }
        if (sharedSpace != null && sharedHandoffsView != null) {
            sharedHandoffPanel = new SharedHandoffPanel(this, sharedSpace, new SharedHandoffPanel.Actions() {
                @Override public void open(SharedSpaceStore.HandoffRecord record, boolean source) {
                    if (source) openHandoffConversation(record, true, null);
                    else openHandoffTargetForReview(record);
                }
                @Override public void resume(SharedSpaceStore.HandoffRecord record) {
                    resumeSharedHandoff(record);
                }
                @Override public void copyAndReturn(SharedSpaceStore.HandoffRecord record, String summary, boolean keep) {
                    copyHandoffReturnDraft(record, summary, keep);
                }
                @Override public boolean busy() { return sharedHandoffBusy(); }
            });
        }
        if (btnWfSetup != null) btnWfSetup.setOnClickListener(v -> onWfSetupClick());
        if (btnWfImportDag != null) btnWfImportDag.setOnClickListener(v -> onWfImportDagClick());
        if (btnWfAutoSend != null) {
            btnWfAutoSend.setOnClickListener(v -> {
                workflowAutoSend = !workflowAutoSend;
                refreshWorkflowAutoSendButtonUi();
            });
        }
        if (btnWfDispatchPlanner != null) btnWfDispatchPlanner.setOnClickListener(v -> onWfDispatchPlannerClick());
        if (btnWfDispatchReplan != null) btnWfDispatchReplan.setOnClickListener(v -> onWfDispatchReplanClick());
        refreshWorkflowAutoSendButtonUi();
        initMergedPoolsUi();
    }

    private void setSharedSpaceEnabled(boolean enabled) {
        if (sharedSpaceEnabled == enabled) return;
        invalidateSharedTarget();
        sharedSpaceEnabled = enabled;
        store.setSharedSpaceEnabled(enabled);
        if (!enabled) showingSharedTab = false;
        refreshTaskBoardVisibility();
        renderSharedSpace(false);
        if (taskBoardEnabled) renderTaskBoard();
        refreshGlobalSettingsBadgeUi();
        toast(getString(enabled ? R.string.toast_shared_on : R.string.toast_shared_off));
    }

    private void setSharedAutoArchiveEnabled(boolean enabled) {
        if (sharedAutoArchiveEnabled == enabled) return;
        sharedAutoArchiveEnabled = enabled;
        store.setSharedSpaceAutoArchive(enabled);
        refreshSharedAutoArchiveButtonUi();
        toast(getString(enabled ? R.string.toast_shared_auto_on : R.string.toast_shared_auto_off));
    }

    private void applySharedSpaceThemeUi(Context tc, int textPrimary, int textMuted, int iconPrimary, int btnGrayText) {
        if (btnRailShared != null) {
            btnRailShared.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnRailShared.setImageTintList(ColorStateList.valueOf(iconPrimary));
        }
        if (btnSharedWsPicker != null) {
            btnSharedWsPicker.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
            btnSharedWsPicker.setTextColor(textPrimary);
        }
        if (sharedBoundAccountsText != null) {
            sharedBoundAccountsText.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
            sharedBoundAccountsText.setTextColor(textMuted);
        }
        for (TextView b : new TextView[]{btnSharedNewWs, btnSharedImportWs, btnSharedExportWs, btnSharedClearWs, btnSharedSelectAll}) {
            if (b != null) {
                b.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
                b.setTextColor(btnGrayText);
            }
        }
        for (TextView b : new TextView[]{btnSharedClipboard, btnSharedAddFiles}) {
            if (b != null) {
                b.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
                b.setTextColor(textPrimary);
            }
        }
        if (sharedSpaceSummary != null) sharedSpaceSummary.setTextColor(textMuted);
        if (sharedSpaceEmpty != null) sharedSpaceEmpty.setTextColor(textMuted);
        if (sharedFeedHint != null) sharedFeedHint.setTextColor(textMuted);
        if (btnSharedFeed != null) {
            btnSharedFeed.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_blue_btn));
            btnSharedFeed.setTextColor(getColor(R.color.primary_text));
        }
        if (workflowGoalCard != null) {
            workflowGoalCard.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
        }
        if (workflowGoalText != null) workflowGoalText.setTextColor(textPrimary);
        if (workflowPlannerText != null) workflowPlannerText.setTextColor(textMuted);
        if (workflowStatusText != null) workflowStatusText.setTextColor(textMuted);
        if (workflowEmptyText != null) workflowEmptyText.setTextColor(textMuted);
        for (TextView b : new TextView[]{btnWfSetup, btnWfImportDag}) {
            if (b != null) {
                b.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
                b.setTextColor(textPrimary);
            }
        }
        if (btnWfDispatchPlanner != null) {
            btnWfDispatchPlanner.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_blue_btn));
            btnWfDispatchPlanner.setTextColor(getColor(R.color.primary_text));
        }
        if (btnWfDispatchReplan != null) {
            btnWfDispatchReplan.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_delbtn_ok));
            btnWfDispatchReplan.setTextColor(getColor(R.color.primary_text));
        }
        refreshSharedAutoArchiveButtonUi();
        refreshWorkflowAutoSendButtonUi();
        refreshSharedSubTabButtonsUi();
        applyMergedPoolsThemeUi(tc, textPrimary, textMuted, btnGrayText);
    }

    private void refreshSharedAutoArchiveButtonUi() {
        if (btnSharedAutoArchive == null) return;
        Context tc = themedContext();
        int grayText = ContextCompat.getColor(tc, R.color.btn_gray_text);
        btnSharedAutoArchive.setText(sharedAutoArchiveEnabled
                ? R.string.shared_auto_archive_on : R.string.shared_auto_archive_off);
        btnSharedAutoArchive.setBackground(ContextCompat.getDrawable(tc,
                sharedAutoArchiveEnabled ? R.drawable.bg_blue_btn : R.drawable.bg_editbtn));
        btnSharedAutoArchive.setTextColor(sharedAutoArchiveEnabled ? 0xFFFFFFFF : grayText);
    }

    private int countBoundActiveSharedItemsSafe() {
        if (sharedSpace == null || store == null) return 0;
        long curId = store.getCurrentId();
        if (curId <= 0L) return 0;
        String wsId = sharedSpace.getActiveWorkspaceId();
        if (wsId == null || !sharedSpace.isAccountBound(wsId, curId)) return 0;
        try {
            return sharedSpace.getManifest(wsId).items.size();
        } catch (IOException e) {
            return 0;
        }
    }

    private String formatBoundAccountsDisplay(List<Long> ids, List<String> fallbackNames) {
        List<String> out = new ArrayList<>(ids.size());
        for (int i = 0; i < ids.size(); i++) {
            long id = ids.get(i);
            Account live = store != null ? store.findById(id) : null;
            if (live != null && live.name != null && !live.name.trim().isEmpty()) {
                out.add(live.name.trim());
            } else if (fallbackNames != null && i < fallbackNames.size()
                    && fallbackNames.get(i) != null && !fallbackNames.get(i).trim().isEmpty()) {
                out.add(fallbackNames.get(i).trim());
            } else {
                out.add("Muse " + id);
            }
        }
        return TextUtils.join("、", out);
    }

    private void setViewEnabledVisual(View v, boolean enabled) {
        if (v == null) return;
        v.setEnabled(enabled);
        v.setAlpha(enabled ? 1.0f : 0.42f);
    }

    private void clearPreparedFeed() {
        pendingSharedFeedUri = null;
        pendingFeedTarget = null;
        pendingSharedFeedExpiresAt = 0L;
    }

    private boolean armPreparedFeed(WebView view, long accountId, Uri uri, long duration) {
        long now = SystemClock.elapsedRealtime();
        if (view == null || view != currentWebView || store.getCurrentId() != accountId
                || sharedHandoffBusy() || !MuseUrlHelper.isMusePage(view.getUrl())) {
            return false;
        }
        pendingFeedTarget = sharedTarget(view, accountId);
        pendingSharedFeedUri = uri;
        pendingSharedFeedExpiresAt = now + duration;
        return true;
    }

    private Uri consumePendingSharedFeedUri() {
        Uri uri = matchesPage(pendingFeedTarget) && SystemClock.elapsedRealtime() < pendingSharedFeedExpiresAt
                ? pendingSharedFeedUri : null;
        clearPreparedFeed();
        return uri;
    }

    private void renderSharedSpace(boolean forceList) {
        if (sharedSpace == null) return;
        if (!sharedSpaceEnabled) {
            if (railSharedBadge != null) railSharedBadge.setVisibility(View.GONE);
            if (tabShared != null) tabShared.setText(R.string.tab_shared);
            if (sharedItemList != null && sharedItemList.getChildCount() > 0) sharedItemList.removeAllViews();
            sharedListDirty = false;
            return;
        }
        try {
            String wsId = sharedSpace.getActiveWorkspaceId();
            if (wsId == null) {
                selectedSharedItems.clear();
                if (railSharedBadge != null) railSharedBadge.setVisibility(View.GONE);
                if (tabShared != null) tabShared.setText(R.string.tab_shared);
                if (btnSharedWsPicker != null) btnSharedWsPicker.setVisibility(View.GONE);
                if (sharedBoundAccountsText != null) sharedBoundAccountsText.setVisibility(View.GONE);
                if (sharedUnboundWarning != null) sharedUnboundWarning.setVisibility(View.GONE);
                if (sharedSpaceSummary != null) {
                    sharedSpaceSummary.setText(getString(R.string.shared_summary_fmt, 0, "0 B"));
                }
                if (sharedSpaceEmpty != null) {
                    sharedSpaceEmpty.setText(R.string.shared_no_projects_empty);
                    sharedSpaceEmpty.setVisibility(View.VISIBLE);
                }
                setViewEnabledVisual(btnSharedExportWs, false);
                setViewEnabledVisual(btnSharedDeleteWs, false);
                setViewEnabledVisual(btnSharedClearWs, false);
                setViewEnabledVisual(btnSharedSelectAll, false);
                setViewEnabledVisual(btnSharedClipboard, false);
                setViewEnabledVisual(btnSharedAddFiles, false);
                setViewEnabledVisual(btnSharedFeed, false);
                if (btnSharedFeed != null) btnSharedFeed.setText(R.string.shared_btn_feed);
                if (sharedItemList != null) sharedItemList.removeAllViews();
                refreshSharedAutoArchiveButtonUi();
                boolean visible = forceList || (showingSharedTab && drawerLayout != null
                        && drawerLayout.isDrawerOpen(drawerContent));
                renderWorkflowSubView(null, visible);
                sharedListDirty = !visible;
                return;
            }

            SharedSpaceStore.WorkspaceManifest manifest = sharedSpace.getManifest(wsId);
            SharedSpaceStore.WorkspaceInfo activeInfo = sharedSpace.getWorkspaceInfo(wsId);
            int count = manifest.items.size();
            long totalBytes = 0L;
            for (SharedSpaceStore.ArtifactItem it : manifest.items) {
                totalBytes += Math.max(0L, it.sizeBytes);
            }

            long curId = store != null ? store.getCurrentId() : -1L;
            Account curAcct = curId > 0L ? store.findById(curId) : null;
            String curName = curAcct != null ? curAcct.name : ("Muse " + curId);
            boolean curBound = curId > 0L && sharedSpace.isAccountBound(wsId, curId);

            if (btnSharedWsPicker != null) {
                btnSharedWsPicker.setVisibility(View.VISIBLE);
                btnSharedWsPicker.setText(manifest.workspaceName + " (" + count + ")  ▾");
            }
            if (sharedBoundAccountsText != null) {
                sharedBoundAccountsText.setVisibility(View.VISIBLE);
                sharedBoundAccountsText.setText(getString(R.string.shared_bound_accounts_fmt,
                        formatBoundAccountsDisplay(manifest.boundAccountIds, manifest.boundAccountNames)));
            }
            if (sharedUnboundWarning != null) {
                if (curId > 0L && !curBound) {
                    sharedUnboundWarning.setVisibility(View.VISIBLE);
                    sharedUnboundWarning.setText(getString(R.string.shared_unbound_warning_fmt, curName));
                } else {
                    sharedUnboundWarning.setVisibility(View.GONE);
                }
            }

            if (railSharedBadge != null) {
                if (count == 0) {
                    railSharedBadge.setVisibility(View.GONE);
                } else {
                    railSharedBadge.setVisibility(View.VISIBLE);
                    railSharedBadge.setText(count > 99 ? "99+" : String.valueOf(count));
                    GradientDrawable bg = new GradientDrawable();
                    bg.setShape(GradientDrawable.RECTANGLE);
                    bg.setCornerRadius(dp(8));
                    bg.setColor(0xFF16A34A);
                    railSharedBadge.setBackground(bg);
                }
            }
            if (tabShared != null) {
                tabShared.setText(count > 0
                        ? getString(R.string.tab_shared_count, count)
                        : getString(R.string.tab_shared));
            }
            if (sharedSpaceSummary != null) {
                sharedSpaceSummary.setText(getString(R.string.shared_summary_fmt, count, SharedSpaceStore.formatByteSize(totalBytes)));
            }
            if (sharedSpaceEmpty != null) {
                sharedSpaceEmpty.setText(R.string.shared_empty_hint);
                sharedSpaceEmpty.setVisibility(count == 0 ? View.VISIBLE : View.GONE);
            }

            setViewEnabledVisual(btnSharedExportWs, true);
            setViewEnabledVisual(btnSharedDeleteWs, true);
            setViewEnabledVisual(btnSharedClearWs, count > 0);
            setViewEnabledVisual(btnSharedSelectAll, count > 0);
            setViewEnabledVisual(btnSharedClipboard, curBound);
            setViewEnabledVisual(btnSharedAddFiles, curBound);
            setViewEnabledVisual(btnSharedFeed, !selectedSharedItems.isEmpty() && curBound);
            if (btnSharedFeed != null) {
                btnSharedFeed.setText(selectedSharedItems.isEmpty()
                        ? getString(R.string.shared_btn_feed)
                        : getString(R.string.shared_btn_feed_selected, selectedSharedItems.size()));
            }
            refreshSharedAutoArchiveButtonUi();

            boolean visible = forceList
                    || (sharedSpaceEnabled && showingSharedTab
                    && drawerLayout != null && drawerLayout.isDrawerOpen(drawerContent));
            renderWorkflowSubView(activeInfo, visible);

            if (sharedItemList == null) return;
            if (!visible || showingWorkflowSubTab || showingSharedHandoffSubTab) {
                sharedListDirty = true;
                return;
            }
            sharedListDirty = false;
            sharedItemList.removeAllViews();
            Context tc = themedContext();
            int textPrimary = ContextCompat.getColor(tc, R.color.text_primary);
            int textMuted = ContextCompat.getColor(tc, R.color.text_muted);
            int grayText = ContextCompat.getColor(tc, R.color.btn_gray_text);

            for (SharedSpaceStore.ArtifactItem item : manifest.items) {
                LinearLayout card = new LinearLayout(tc);
                card.setOrientation(LinearLayout.HORIZONTAL);
                card.setGravity(Gravity.CENTER_VERTICAL);
                card.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
                card.setPadding(dp(8), dp(7), dp(8), dp(7));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.bottomMargin = dp(6);
                card.setLayoutParams(lp);

                CheckBox cb = new CheckBox(tc);
                cb.setChecked(selectedSharedItems.containsKey(item.id));
                cb.setOnCheckedChangeListener((btn, checked) -> {
                    invalidateSharedTarget();
                    if (checked) selectedSharedItems.put(item.id, item);
                    else selectedSharedItems.remove(item.id);
                    renderSharedSpace(true);
                });
                card.addView(cb);

                LinearLayout info = new LinearLayout(tc);
                info.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                infoLp.setMarginStart(dp(4));
                infoLp.setMarginEnd(dp(4));
                info.setLayoutParams(infoLp);

                TextView tvName = new TextView(tc);
                tvName.setText("[" + item.kind.toUpperCase(Locale.ROOT) + "] " + item.fileName);
                tvName.setTextColor(textPrimary);
                tvName.setTextSize(12f);
                tvName.setTypeface(null, Typeface.BOLD);
                tvName.setMaxLines(1);
                tvName.setEllipsize(TextUtils.TruncateAt.END);
                info.addView(tvName);

                String from = item.sourceAccountName.isEmpty()
                        ? getString(R.string.shared_from_local) : item.sourceAccountName;
                TextView tvMeta = new TextView(tc);
                tvMeta.setText(from + " · " + SharedSpaceStore.formatByteSize(item.sizeBytes));
                tvMeta.setTextColor(textMuted);
                tvMeta.setTextSize(10.5f);
                tvMeta.setMaxLines(1);
                tvMeta.setEllipsize(TextUtils.TruncateAt.END);
                info.addView(tvMeta);

                if (!item.summary.isEmpty()) {
                    TextView tvSum = new TextView(tc);
                    tvSum.setText(item.summary);
                    tvSum.setTextColor(textMuted);
                    tvSum.setTextSize(10.5f);
                    tvSum.setMaxLines(1);
                    tvSum.setEllipsize(TextUtils.TruncateAt.END);
                    info.addView(tvSum);
                }
                card.addView(info);

                TextView btnDel = new TextView(tc);
                btnDel.setText("×");
                btnDel.setTextColor(grayText);
                btnDel.setTextSize(14f);
                btnDel.setGravity(Gravity.CENTER);
                btnDel.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
                btnDel.setPadding(dp(8), dp(3), dp(8), dp(3));
                btnDel.setOnClickListener(v -> {
                    try {
                        sharedSpace.removeItem(wsId, item.id);
                        selectedSharedItems.remove(item.id);
                        invalidateSharedTarget();
                        renderSharedSpace(true);
                    } catch (IOException ex) {
                        toast(getString(R.string.toast_shared_op_failed, ex.getMessage()));
                    }
                });
                card.addView(btnDel);

                sharedItemList.addView(card);
            }
            Set<String> liveIds = new HashSet<>();
            for (SharedSpaceStore.ArtifactItem item : manifest.items) liveIds.add(item.id);
            for (SharedSpaceStore.ArtifactItem stale : new ArrayList<>(selectedSharedItems.values())) {
                if (liveIds.contains(stale.id)) continue;
                TextView missing = new TextView(tc);
                missing.setText(getString(R.string.shared_feed_selection_missing, sharedItemLabel(stale)));
                missing.setTextColor(textMuted);
                missing.setPadding(dp(12), dp(8), dp(8), dp(8));
                missing.setOnClickListener(v -> {
                    selectedSharedItems.remove(stale.id);
                    invalidateSharedTarget();
                    renderSharedSpace(true);
                });
                sharedItemList.addView(missing);
            }
        } catch (IOException e) {
            Log.w("MuseSharedSpace", "render failed: " + e.getMessage());
        }
    }

    private interface ProjectBindCallback {
        void onConfirmed(String projectName, List<Long> accountIds, Map<Long, String> accountNames);
    }

    /** 新建/导入项目弹窗：输入名称并手动勾选参与账号（默认全不选，至少 1 个，创建后永久锁定）。 */
    private void showProjectAccountBindDialog(int titleRes, String defaultName, ProjectBindCallback callback) {
        List<Account> accounts = store != null ? new ArrayList<>(store.all()) : new ArrayList<>();
        if (accounts.isEmpty()) {
            toast(getString(R.string.toast_shared_need_account_first));
            return;
        }
        Context tc = themedContext();
        int textPrimary = ContextCompat.getColor(tc, R.color.text_primary);
        int textMuted = ContextCompat.getColor(tc, R.color.text_muted);

        LinearLayout root = new LinearLayout(tc);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(10), dp(18), dp(6));

        EditText input = new EditText(tc);
        input.setHint(R.string.shared_ws_new_hint);
        if (defaultName != null && !defaultName.isEmpty()) {
            input.setText(defaultName);
            input.setSelection(defaultName.length());
        }
        input.setSingleLine(true);
        input.setTextColor(textPrimary);
        input.setHintTextColor(textMuted);
        root.addView(input);

        TextView hint = new TextView(tc);
        hint.setText(R.string.shared_pick_accounts_hint);
        hint.setTextColor(textMuted);
        hint.setTextSize(11.5f);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = dp(10);
        hintLp.bottomMargin = dp(6);
        hint.setLayoutParams(hintLp);
        root.addView(hint);

        ScrollView scroller = new ScrollView(tc);
        LinearLayout listBox = new LinearLayout(tc);
        listBox.setOrientation(LinearLayout.VERTICAL);
        List<CheckBox> boxes = new ArrayList<>(accounts.size());

        AlertDialog dialog = new AlertDialog.Builder(this,
                darkTheme ? androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert
                        : androidx.appcompat.R.style.Theme_AppCompat_Light_Dialog_Alert)
                .setTitle(titleRes)
                .setView(root)
                .setPositiveButton(R.string.gs_done, null)
                .setNegativeButton(R.string.btn_cancel, null)
                .create();

        Runnable updatePositiveState = () -> {
            Button ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (ok == null) return;
            boolean any = false;
            for (CheckBox cb : boxes) {
                if (cb.isChecked()) {
                    any = true;
                    break;
                }
            }
            ok.setEnabled(any);
        };

        for (Account a : accounts) {
            CheckBox cb = new CheckBox(tc);
            cb.setText(a.name);
            cb.setTextColor(textPrimary);
            cb.setChecked(false); // 强制手动勾选
            cb.setOnCheckedChangeListener((b, c) -> updatePositiveState.run());
            boxes.add(cb);
            listBox.addView(cb);
        }
        scroller.addView(listBox);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.min(dp(220), dp(46) * accounts.size()));
        scroller.setLayoutParams(scrollLp);
        root.addView(scroller);

        dialog.setOnShowListener(d -> {
            updatePositiveState.run();
            Button ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (ok != null) {
                ok.setOnClickListener(v -> {
                    List<Long> chosenIds = new ArrayList<>();
                    Map<Long, String> nameMap = new HashMap<>();
                    for (int i = 0; i < accounts.size(); i++) {
                        if (boxes.get(i).isChecked()) {
                            Account a = accounts.get(i);
                            chosenIds.add(a.id);
                            nameMap.put(a.id, a.name);
                        }
                    }
                    if (chosenIds.isEmpty()) {
                        toast(getString(R.string.toast_shared_select_at_least_one));
                        return;
                    }
                    String name = input.getText() != null ? input.getText().toString().trim() : "";
                    if (name.isEmpty()) name = defaultName != null && !defaultName.isEmpty() ? defaultName : SharedSpaceStore.DEFAULT_WORKSPACE_NAME_ZH;
                    dialog.dismiss();
                    callback.onConfirmed(name, chosenIds, nameMap);
                });
            }
        });
        dialog.show();
    }

    private void showSharedWorkspaceSwitchDialog() {
        if (sharedSpace == null) return;
        try {
            List<SharedSpaceStore.WorkspaceInfo> list = sharedSpace.listWorkspaces();
            if (list.isEmpty()) {
                showNewSharedWorkspaceDialog();
                return;
            }
            String[] labels = new String[list.size()];
            for (int i = 0; i < list.size(); i++) {
                SharedSpaceStore.WorkspaceInfo w = list.get(i);
                String bound = formatBoundAccountsDisplay(w.boundAccountIds, w.boundAccountNames);
                labels[i] = w.name + " (" + w.itemCount + ") · 🔒" + bound;
            }
            new AlertDialog.Builder(this)
                    .setTitle(R.string.shared_ws_switch_title)
                    .setItems(labels, (d, which) -> {
                        try {
                            sharedSpace.setActiveWorkspace(list.get(which).id);
                            selectedSharedItems.clear();
                            invalidateSharedTarget();
                            renderSharedSpace(true);
                        } catch (IOException ex) {
                            toast(getString(R.string.toast_shared_op_failed, ex.getMessage()));
                        }
                    })
                    .setPositiveButton(R.string.shared_btn_new, (d, w) -> showNewSharedWorkspaceDialog())
                    .setNegativeButton(R.string.btn_cancel, null)
                    .show();
        } catch (IOException ex) {
            toast(getString(R.string.toast_shared_op_failed, ex.getMessage()));
        }
    }

    private void showNewSharedWorkspaceDialog() {
        if (sharedSpace == null) return;
        showProjectAccountBindDialog(R.string.shared_ws_new_title, SharedSpaceStore.DEFAULT_WORKSPACE_NAME_ZH,
                (name, ids, nameMap) -> {
                    try {
                        SharedSpaceStore.WorkspaceInfo created = sharedSpace.createWorkspace(name, ids, nameMap);
                        selectedSharedItems.clear();
                        invalidateSharedTarget();
                        renderSharedSpace(true);
                        toast(getString(R.string.toast_shared_ws_created, created.name));
                    } catch (Exception ex) {
                        toast(getString(R.string.toast_shared_op_failed, ex.getMessage()));
                    }
                });
    }

    private void confirmDeleteSharedWorkspace() {
        if (sharedSpace == null) return;
        String wsId = sharedSpace.getActiveWorkspaceId();
        if (wsId == null) return;
        try {
            SharedSpaceStore.WorkspaceManifest m = sharedSpace.getManifest(wsId);
            String wsName = m.workspaceName;
            new AlertDialog.Builder(this)
                    .setTitle(R.string.shared_delete_confirm_title)
                    .setMessage(getString(R.string.shared_delete_confirm_msg, wsName))
                    .setPositiveButton(R.string.shared_btn_delete, (d, w) -> {
                        try {
                            sharedSpace.deleteWorkspace(wsId);
                            selectedSharedItems.clear();
                            invalidateSharedTarget();
                            renderSharedSpace(true);
                            toast(getString(R.string.toast_shared_ws_deleted, wsName));
                        } catch (IOException ex) {
                            toast(getString(R.string.toast_shared_op_failed, ex.getMessage()));
                        }
                    })
                    .setNegativeButton(R.string.btn_cancel, null)
                    .show();
        } catch (IOException ex) {
            toast(getString(R.string.toast_shared_op_failed, ex.getMessage()));
        }
    }

    private void confirmClearSharedWorkspace() {
        if (sharedSpace == null) return;
        String wsId = sharedSpace.getActiveWorkspaceId();
        if (wsId == null) return;
        try {
            SharedSpaceStore.WorkspaceManifest m = sharedSpace.getManifest(wsId);
            if (m.items.isEmpty()) return;
            new AlertDialog.Builder(this)
                    .setTitle(R.string.shared_clear_confirm_title)
                    .setMessage(getString(R.string.shared_clear_confirm_msg, m.workspaceName))
                    .setPositiveButton(R.string.shared_btn_clear, (d, w) -> {
                        try {
                            sharedSpace.clearWorkspace(wsId);
                            selectedSharedItems.clear();
                            invalidateSharedTarget();
                            renderSharedSpace(true);
                            toast(getString(R.string.toast_shared_ws_cleared));
                        } catch (IOException ex) {
                            toast(getString(R.string.toast_shared_op_failed, ex.getMessage()));
                        }
                    })
                    .setNegativeButton(R.string.btn_cancel, null)
                    .show();
        } catch (IOException ex) {
            toast(getString(R.string.toast_shared_op_failed, ex.getMessage()));
        }
    }

    private String requireBoundActiveWorkspaceForCurrentAccount() {
        if (sharedSpace == null) return null;
        String wsId = sharedSpace.getActiveWorkspaceId();
        if (wsId == null) {
            toast(getString(R.string.toast_shared_need_project_first));
            return null;
        }
        long curId = store != null ? store.getCurrentId() : -1L;
        if (curId <= 0L) {
            toast(getString(R.string.toast_shared_need_account_first));
            return null;
        }
        if (!sharedSpace.isAccountBound(wsId, curId)) {
            String wsName = wsId;
            try { wsName = sharedSpace.getManifest(wsId).workspaceName; } catch (IOException ignored) {}
            toast(getString(R.string.toast_shared_account_not_bound, wsName));
            return null;
        }
        return wsId;
    }

    private void saveClipboardToSharedSpace() {
        String wsId = requireBoundActiveWorkspaceForCurrentAccount();
        if (wsId == null) return;
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        String text = null;
        if (cm != null && cm.hasPrimaryClip()) {
            ClipData clip = cm.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0) {
                CharSequence cs = clip.getItemAt(0).coerceToText(this);
                if (cs != null) text = cs.toString();
            }
        }
        if (text == null || text.trim().isEmpty()) {
            toast(getString(R.string.toast_shared_clipboard_empty));
            return;
        }
        try {
            long curId = store.getCurrentId();
            Account cur = store.findById(curId);
            SharedSpaceStore.ArtifactItem saved = sharedSpace.addNoteText(
                    wsId, text, curId, null, cur != null ? cur.name : "");
            renderSharedSpace(true);
            toast(getString(R.string.toast_shared_note_saved, saved.fileName));
        } catch (Exception ex) {
            toast(getString(R.string.toast_shared_op_failed, ex.getMessage()));
        }
    }

    private void startAddFilesToSharedSpacePicker() {
        if (requireBoundActiveWorkspaceForCurrentAccount() == null) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(intent, REQ_SHARED_ADD_FILES);
        } catch (Exception ex) {
            toast(getString(R.string.toast_no_filechooser));
        }
    }

    private void handleSharedAddFilesResult(Intent data) {
        String wsId = requireBoundActiveWorkspaceForCurrentAccount();
        if (wsId == null) return;
        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null && clip.getItemCount() > 0) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri u = clip.getItemAt(i).getUri();
                if (u != null) uris.add(u);
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;

        long curId = store.getCurrentId();
        Account cur = store.findById(curId);
        String curName = cur != null ? cur.name : "";
        downloadExecutor.execute(() -> {
            int added = 0;
            try {
                for (Uri u : uris) {
                    String name = queryDisplayName(u);
                    try (InputStream in = getContentResolver().openInputStream(u)) {
                        if (in != null) {
                            sharedSpace.addFromStream(wsId, in, name, curId, curName, null);
                            added++;
                        }
                    }
                }
                int finalAdded = added;
                runOnUiThread(() -> {
                    renderSharedSpace(true);
                    if (finalAdded > 0) toast(getString(R.string.toast_shared_files_added, finalAdded));
                });
            } catch (Exception ex) {
                runOnUiThread(() -> toast(getString(R.string.toast_shared_op_failed, ex.getMessage())));
            }
        });
    }

    private void startExportSharedArchivePicker() {
        if (sharedSpace == null) return;
        String wsId = sharedSpace.getActiveWorkspaceId();
        if (wsId == null) {
            toast(getString(R.string.toast_shared_need_project_first));
            return;
        }
        try {
            SharedSpaceStore.WorkspaceManifest m = sharedSpace.getManifest(wsId);
            String name = SharedSpaceStore.sanitizeDisplayFileName(m.workspaceName, "workspace") + ".musespace.zip";
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/zip");
            intent.putExtra(Intent.EXTRA_TITLE, name);
            startActivityForResult(intent, REQ_SHARED_EXPORT_ZIP);
        } catch (Exception ex) {
            toast(getString(R.string.toast_shared_op_failed, ex.getMessage()));
        }
    }

    private void handleSharedExportResult(Uri destUri) {
        if (sharedSpace == null) return;
        String wsId = sharedSpace.getActiveWorkspaceId();
        if (wsId == null) return;
        downloadExecutor.execute(() -> {
            try {
                try (OutputStream out = getContentResolver().openOutputStream(destUri)) {
                    if (out == null) throw new IOException("Unable to open output stream");
                    sharedSpace.exportWorkspaceArchive(wsId, out);
                }
                runOnUiThread(() -> toast(getString(R.string.toast_shared_exported)));
            } catch (Exception ex) {
                runOnUiThread(() -> toast(getString(R.string.toast_shared_op_failed, ex.getMessage())));
            }
        });
    }

    private void startImportSharedArchivePicker() {
        if (store == null || store.all().isEmpty()) {
            toast(getString(R.string.toast_shared_need_account_first));
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQ_SHARED_IMPORT_ZIP);
        } catch (Exception ex) {
            toast(getString(R.string.toast_no_filechooser));
        }
    }

    private void handleSharedImportResult(Uri srcUri) {
        if (sharedSpace == null) return;
        downloadExecutor.execute(() -> {
            File tempZip = new File(getCacheDir(), "import_preview_" + System.currentTimeMillis() + ".zip");
            try {
                try (InputStream in = getContentResolver().openInputStream(srcUri);
                     OutputStream out = new FileOutputStream(tempZip)) {
                    if (in == null) throw new IOException("Unable to open archive");
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                }
                SharedSpaceStore.ArchiveImportPreview preview = sharedSpace.previewWorkspaceArchive(tempZip);
                runOnUiThread(() -> ProductivityPanels.showArchiveImportPreviewDialog(
                        buildProductivityHost(), preview, (policy, suggestedName) -> {
                            if (policy == SharedSpaceStore.ConflictPolicy.SKIP) {
                                //noinspection ResultOfMethodCallIgnored
                                tempZip.delete();
                                toast(getString(R.string.prod_import_skipped));
                                return;
                            }
                            showProjectAccountBindDialog(R.string.shared_import_bind_title, suggestedName,
                                    (projectName, chosenIds, nameMap) -> downloadExecutor.execute(() -> {
                                        try {
                                            SharedSpaceStore.WorkspaceInfo imported =
                                                    sharedSpace.importWorkspaceArchiveWithPlan(
                                                            tempZip, chosenIds, nameMap, policy, projectName);
                                            runOnUiThread(() -> {
                                                if (imported == null) {
                                                    toast(getString(R.string.prod_import_skipped));
                                                    return;
                                                }
                                                selectedSharedItems.clear();
                                                invalidateSharedTarget();
                                                renderSharedSpace(true);
                                                toast(getString(R.string.toast_shared_imported,
                                                        imported.name, imported.itemCount));
                                            });
                                        } catch (Exception ex) {
                                            runOnUiThread(() -> toast(getString(R.string.toast_shared_op_failed,
                                                    ex.getMessage())));
                                        } finally {
                                            //noinspection ResultOfMethodCallIgnored
                                            tempZip.delete();
                                        }
                                    }));
                        }));
            } catch (Exception ex) {
                //noinspection ResultOfMethodCallIgnored
                tempZip.delete();
                runOnUiThread(() -> toast(getString(R.string.toast_shared_op_failed, ex.getMessage())));
            }
        });
    }

    private void setupWorkbenchDrawerButtons() {
        findViewById(R.id.btnFilterAccounts).setOnClickListener(this::showAccountFilters);
        bindWorkbenchShortcut(R.id.btnDrawerQuickAsk,
                () -> ProductivityPanels.showQuickAskDialog(buildProductivityHost(), null));
        bindWorkbenchShortcut(R.id.btnDrawerCompare, this::openDualReview);
        bindWorkbenchShortcut(R.id.btnDrawerFavorites,
                () -> ProductivityPanels.showFavoritesDialog(buildProductivityHost(), favoritesStore));
        bindWorkbenchShortcut(R.id.btnDrawerTemplates,
                () -> ProductivityPanels.showPromptMemoryDialog(buildProductivityHost(), promptMemoryStore));
        refreshWorkbenchBarVisibility();
    }

    private void refreshWorkbenchBarVisibility() {
        if (store == null) return;
        boolean quickAsk = store.isQuickAskEnabled();
        boolean compare = store.isDualCompareEnabled();
        boolean favorites = store.isFavoritesEnabled();
        boolean templates = store.isTemplatesEnabled();
        View btnQuickAsk = findViewById(R.id.btnDrawerQuickAsk);
        View btnCompare = findViewById(R.id.btnDrawerCompare);
        View btnFavorites = findViewById(R.id.btnDrawerFavorites);
        View btnTemplates = findViewById(R.id.btnDrawerTemplates);
        if (btnQuickAsk != null) btnQuickAsk.setVisibility(quickAsk ? View.VISIBLE : View.GONE);
        if (btnCompare != null) btnCompare.setVisibility(compare ? View.VISIBLE : View.GONE);
        if (btnFavorites != null) btnFavorites.setVisibility(favorites ? View.VISIBLE : View.GONE);
        if (btnTemplates != null) btnTemplates.setVisibility(templates ? View.VISIBLE : View.GONE);
        View bar = findViewById(R.id.drawerWorkbenchBar);
        if (bar != null) {
            bar.setVisibility((quickAsk || compare || favorites || templates) ? View.VISIBLE : View.GONE);
        }
    }

    private void bindWorkbenchShortcut(int id, Runnable open) {
        TextView button = findViewById(id);
        button.setTooltipText(button.getText());
        button.setOnClickListener(v -> {
            drawerLayout.closeDrawer(drawerContent);
            open.run();
        });
    }

    private void onChatSelection(long accountId, WebView view, ChatSelectionWebView.Action action,
                                 String text, String url) {
        if (isFinishing() || isDestroyed() || store == null || accountId != store.getCurrentId()
                || currentWebView != view || webViews.get(accountId) != view || !url.equals(view.getUrl())
                || !ChatSelectionWebView.Selection.isChat(url) || !view.isShown()) return;
        Account source = store.findById(accountId);
        if (source == null || source.hibernated) return;
        ProductivityPanels.Host host = buildProductivityHost();
        switch (action) {
            case FAVORITE -> ProductivityPanels.showSelectedFavorite(host, favoritesStore, text);
            case QUOTE -> ProductivityPanels.showQuickAskDialog(host,
                    QuickAskHelper.fromSharedPayload("", text, false, ""));
            case FORWARD -> ProductivityPanels.showForwardDialog(host, accountId, text);
        }
    }

    private boolean handleShareSendIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return false;
        if (incomingQuickAsk != null) incomingQuickAsk.dismiss();
        QuickAskImage.Source image;
        QuickAskHelper.QuickAskDraft draft;
        try {
            image = QuickAskImage.source(intent);
            CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            draft = QuickAskHelper.fromSharedPayload(intent.getStringExtra(Intent.EXTRA_SUBJECT),
                    text == null ? "" : text.toString(), image != null, "");
        } catch (RuntimeException invalid) {
            toast(getString(R.string.prod_quick_image_invalid));
            return true;
        }
        if (draft.isEmpty()) return true;
        mainHandler.post(new Runnable() {
            boolean refreshed;
            @Override public void run() {
                if (isFinishing() || isDestroyed() || getIntent() != intent) return;
                // onNewIntent/onResume reloads the store without the transient login flags.
                if (image != null && !refreshed) {
                    refreshed = true;
                    refreshLogged(true);
                }
                if (image != null && probeRunning.get()) {
                    mainHandler.postDelayed(this, 32L);
                    return;
                }
                quickImageExecutor.purge();
                WorkbenchSheet sheet = ProductivityPanels.showSharedQuickAsk(
                        buildProductivityHost(), draft, image, quickImageExecutor);
                incomingQuickAsk = sheet;
                if (sheet == null) return;
                sheet.getWindow().getDecorView().addOnAttachStateChangeListener(
                        new View.OnAttachStateChangeListener() {
                            @Override public void onViewAttachedToWindow(View view) { }
                            @Override public void onViewDetachedFromWindow(View view) {
                                if (incomingQuickAsk == sheet) incomingQuickAsk = null;
                            }
                        });
            }
        });
        return true;
    }

    private boolean quickImageSignedIn(long accountId, WebView page) {
        if (!multiProfileSupported || profileStore == null) return false;
        try {
            String name = profileName(accountId);
            Profile profile = page == null ? profileStore.getProfile(name) : WebViewCompat.getProfile(page);
            if (profile == null || !name.equals(profile.getName())) return false;
            String cookies = profile.getCookieManager().getCookie("https://muse.ai/");
            if (cookies == null) return false;
            for (String item : cookies.split(";")) {
                String cookie = item.trim();
                if (cookie.startsWith(AUTH_COOKIE_MARKER) && cookie.length() > AUTH_COOKIE_MARKER.length()) return true;
            }
        } catch (RuntimeException ignored) { }
        return false;
    }

    private ProductivityPanels.Host buildProductivityHost() {
        return new ProductivityPanels.Host() {
            @Override public Context uiContext() { return MainActivity.this; }
            @Override public boolean isChinese() {
                String lang = getResources().getConfiguration().locale.getLanguage();
                return lang != null && lang.toLowerCase(Locale.ROOT).startsWith("zh");
            }
            @Override public List<Account> allAccounts() {
                return store != null ? store.all() : Collections.emptyList();
            }
            @Override public long currentAccountId() {
                return store != null ? store.getCurrentId() : -1L;
            }
            @Override public String currentAccountName() {
                Account a = store != null ? store.findById(store.getCurrentId()) : null;
                return a != null ? a.name : "";
            }
            @Override public String currentPageUrl() {
                return currentWebView != null && currentWebView.getUrl() != null ? currentWebView.getUrl() : "";
            }
            @Override public Map<Long, Long> cooldownSnapshot() {
                Map<Long, Long> map = new HashMap<>();
                if (mergedPools != null) {
                    long now = System.currentTimeMillis();
                    for (MergedPoolStore.MergedAccountPool p : mergedPools.listPools()) {
                        for (Map.Entry<String, MergedPoolStore.PoolMemberStats> e : p.memberStats.entrySet()) {
                            MergedPoolStore.PoolMemberStats st = e.getValue();
                            if (st != null && st.cooldownUntilMs > now) {
                                try {
                                    long accId = Long.parseLong(e.getKey());
                                    Long prev = map.get(accId);
                                    if (prev == null || st.cooldownUntilMs > prev) {
                                        map.put(accId, st.cooldownUntilMs);
                                    }
                                } catch (NumberFormatException ignored) {
                                }
                            }
                        }
                    }
                }
                return map;
            }
            @Override public void toast(String message) { MainActivity.this.toast(message); }
            @Override public void openAccount(long accountId, String optionalUrl) {
                if (switchTo(accountId, true) && optionalUrl != null && !optionalUrl.isEmpty()
                        && currentWebView != null && MuseUrlHelper.isMusePage(optionalUrl)) {
                    currentWebView.loadUrl(optionalUrl);
                }
            }
            @Override public void sendQuickAskSideChat(long accountId, String promptText) {
                Account acc = store != null ? store.findById(accountId) : null;
                String name = acc != null ? acc.name : ("Muse " + accountId);
                MainActivity.this.toast(getString(R.string.prod_quick_ask_sending, name));
                sendTextChannelTurn(null, accountId, promptText, true, "", "quick_ask",
                        new TextChannelCallback() {
                            @Override
                            public void onDone(String requestId, long accId, String text, long durationMs, boolean truncated) {
                                runOnUiThread(() -> showQuickAskReply(accId, name, promptText, text, favoritesStore));
                            }

                            @Override
                            public void onError(String requestId, long accId, String code, String message) {
                                runOnUiThread(() -> MainActivity.this.toast(
                                        getString(R.string.prod_quick_ask_failed, message)));
                            }
                        });
            }
            @Override public void openAccountAndFillPrompt(long accountId, String promptText,
                    java.util.function.BooleanSupplier active, java.util.function.IntConsumer result) {
                if (!switchTo(accountId, true) || currentWebView == null) {
                    result.accept(R.string.work_fill_failed);
                    return;
                }
                fillQuickAsk(accountId, currentWebView, promptText, null, active, result);
            }
            @Override public void openAccountAndFillImage(long accountId, String caption, QuickAskImage image,
                    java.util.function.BooleanSupplier active, java.util.function.IntConsumer result) {
                if (!active.getAsBoolean() || image == null || !quickImageSignedIn(accountId, null) || activePlugin != null
                        || textChannelRouter.isProtected(accountId) || sharedHandoffBusy() || pendingFeedTarget != null
                        || !switchTo(accountId, true) || currentWebView == null) {
                    result.accept(R.string.prod_quick_image_failed);
                    return;
                }
                fillQuickAsk(accountId, currentWebView, caption, image, active, result);
            }
        };
    }

    private void fillQuickAsk(long id, WebView page, String draft, QuickAskImage image,
                              java.util.function.BooleanSupplier active, java.util.function.IntConsumer result) {
        // Cold WebViews start at START_URL. Never follow a redirect or a later chat switch with a draft.
        int failure = image == null ? R.string.work_fill_failed : R.string.prod_quick_image_failed;
        String initial = page.getUrl();
        String expected = initial == null || "about:blank".equals(initial) ? START_URL : initial;
        if (!ChatSelectionWebView.Selection.isChat(expected)) {
            result.accept(failure);
            return;
        }
        class Fill implements Runnable {
            boolean finished;
            long generation = -1;
            int chunkIndex;
            final String imageKey = image == null ? null : "quickAsk_" + java.util.UUID.randomUUID();
            final int timeoutMs = image == null ? 8000 : 20000;
            final long expires = System.currentTimeMillis() + timeoutMs;
            final Runnable timeout = () -> finish(failure);

            void finish(int error) {
                if (finished) return;
                finished = true;
                mainHandler.removeCallbacks(this);
                mainHandler.removeCallbacks(timeout);
                if (imageKey != null && !isDestroyed() && webViews.get(id) == page) {
                    page.evaluateJavascript("delete document[" + JSONObject.quote(imageKey) + "];", null);
                }
                if (!isFinishing() && !isDestroyed() && active.getAsBoolean()) result.accept(error);
            }

            boolean valid() {
                if (finished || isFinishing() || isDestroyed() || !active.getAsBoolean()) return false;
                Account account = store.findById(id);
                String url = page == currentWebView ? page.getUrl() : null;
                boolean starting = generation < 0 && (url == null || "about:blank".equals(url));
                return account != null && !account.hibernated && id == store.getCurrentId()
                        && (image == null || (account.logged && !inBackground && activePlugin == null
                            && !textChannelRouter.isProtected(id) && !sharedHandoffBusy() && pendingFeedTarget == null
                            && System.currentTimeMillis() < expires))
                        && page == currentWebView && page == webViews.get(id) && page.isShown()
                        && !webErrored.get((int) id, false) && (starting || expected.equals(url))
                        && (generation < 0 || generation == sharedTargetGeneration);
            }

            @Override public void run() {
                if (!valid()) {
                    finish(failure);
                    return;
                }
                if (!Boolean.TRUE.equals(webLoaded.get((int) id)) || !expected.equals(page.getUrl())) {
                    mainHandler.postDelayed(this, 200L);
                    return;
                }
                if (image != null && (generation < 0 || chunkIndex * QuickAskImage.CHUNK_BYTES >= image.size())
                        && !quickImageSignedIn(id, page)) {
                    finish(R.string.prod_quick_image_login);
                    return;
                }
                generation = sharedTargetGeneration;
                if (image != null && chunkIndex * QuickAskImage.CHUNK_BYTES < image.size()) {
                    String part = QuickAskHelper.buildImageChunkScript(expected, imageKey, chunkIndex,
                            image.chunk(chunkIndex), image.name, image.mime, image.size(), expires);
                    page.evaluateJavascript(part, response -> {
                        if (!valid() || !"true".equals(response)) finish(failure);
                        else {
                            chunkIndex++;
                            mainHandler.post(this);
                        }
                    });
                    return;
                }
                page.evaluateJavascript(QuickAskHelper.buildFillScript(draft, expected, imageKey), response -> {
                    if (!valid()) finish(failure);
                    else if ("\"ok\"".equals(response)) finish(0);
                    else if ("\"no_composer\"".equals(response) || "\"no_image_input\"".equals(response)
                            || (image != null && "\"image_pending\"".equals(response))) {
                        mainHandler.postDelayed(this, 250L);
                    }
                    else if ("\"occupied\"".equals(response)) finish(R.string.work_fill_occupied);
                    else finish(failure);
                });
            }
        }
        Fill fill = new Fill();
        mainHandler.postDelayed(fill.timeout, fill.timeoutMs);
        fill.run();
    }

    void showQuickAskReply(long accountId, String name, String promptText, String text, FavoritesStore favorites) {
        if (isFinishing() || isDestroyed()) return;
        ProductivityPanels.showReply(buildProductivityHost(), accountId, name, promptText, text, favorites);
    }

    private void toggleSelectAllSharedItems() {
        if (sharedSpace == null) return;
        String wsId = sharedSpace.getActiveWorkspaceId();
        if (wsId == null) return;
        try {
            List<SharedSpaceStore.ArtifactItem> items = sharedSpace.getManifest(wsId).items;
            if (items.isEmpty()) return;
            invalidateSharedTarget();
            Set<String> liveIds = new HashSet<>();
            for (SharedSpaceStore.ArtifactItem item : items) liveIds.add(item.id);
            boolean allSelected = selectedSharedItems.keySet().equals(liveIds);
            selectedSharedItems.clear();
            if (!allSelected) {
                for (SharedSpaceStore.ArtifactItem it : items) selectedSharedItems.put(it.id, it);
            }
            renderSharedSpace(true);
        } catch (IOException ignored) {
        }
    }

    private SharedHandoff.Target sharedTarget(WebView view, long accountId) {
        return new SharedHandoff.Target(sharedSpace != null ? sharedSpace.getActiveWorkspaceId() : null,
                accountId, view != null ? view.getUrl() : null, view, sharedTargetGeneration);
    }

    private boolean matchesSharedTarget(SharedHandoff.Target target) {
        if (isFinishing() || isDestroyed() || !sharedSpaceEnabled || sharedSpace == null
                || currentWebView == null || currentWebView != target.view || store == null) return false;
        Account account = store.findById(target.accountId);
        return account != null && !account.hibernated && webViews.get(account.id) == currentWebView
                && Boolean.TRUE.equals(webLoaded.get((int) account.id)) && !webErrored.get((int) account.id, false)
                && target.matches(sharedSpace.getActiveWorkspaceId(), store.getCurrentId(),
                        currentWebView.getUrl(), currentWebView, sharedTargetGeneration)
                && sharedSpace.isAccountBound(target.workspaceId, account.id);
    }

    private boolean sharedHandoffBusy() {
        expirePendingHandoff(SystemClock.elapsedRealtime());
        return chooserTarget != null || pendingManualFeed.waiting();
    }

    private boolean canStartSharedHandoff() {
        if (!sharedSpaceEnabled || sharedSpace == null || isFinishing() || isDestroyed()) return false;
        if (!sharedHandoffBusy()) return true;
        toast(getString(R.string.shared_feed_busy));
        return false;
    }

    private void startTaskHandoff(TaskBoardStore.TaskBrief source) {
        if (!canStartSharedHandoff()) return;
        try {
            List<SharedSpaceStore.WorkspaceInfo> projects = new ArrayList<>();
            List<String> names = new ArrayList<>();
            for (SharedSpaceStore.WorkspaceInfo ws : sharedSpace.listWorkspaces()) {
                if (!ws.boundAccountIds.contains(source.accountId)) continue;
                for (long id : ws.boundAccountIds) {
                    Account peer = store.findById(id);
                    if (id == source.accountId || peer == null || peer.hibernated) continue;
                    projects.add(ws);
                    names.add(ws.name + " (" + ws.itemCount + ")");
                    break;
                }
            }
            if (projects.isEmpty()) {
                toast(getString(R.string.shared_handoff_no_project));
                return;
            }
            new AlertDialog.Builder(this).setTitle(R.string.shared_handoff_pick_project)
                    .setItems(names.toArray(new String[0]), (d, which) ->
                            pickTaskHandoffTarget(source, projects.get(which)))
                    .setNegativeButton(R.string.btn_cancel, null).show();
        } catch (IOException ex) {
            toast(getString(R.string.shared_handoff_history_error));
        }
    }

    private void pickTaskHandoffTarget(TaskBoardStore.TaskBrief source, SharedSpaceStore.WorkspaceInfo ws) {
        Map<String, Runnable> destinations = new LinkedHashMap<>();
        List<String> labels = new ArrayList<>();
        for (TaskBoardStore.TaskBrief task : taskBoard.snapshot().tasks) {
            addTaskHandoffTarget(source, ws, destinations, labels, task.accountId, task.chatUrl, task.title);
        }
        for (long id : ws.boundAccountIds) {
            WebView live = webViews.get(id);
            if (live != null) {
                addTaskHandoffTarget(source, ws, destinations, labels, id, live.getUrl(), live.getTitle());
            }
        }
        if (destinations.isEmpty()) {
            new AlertDialog.Builder(this).setMessage(R.string.shared_handoff_no_conversation)
                    .setPositiveButton(android.R.string.ok, null).show();
            return;
        }
        List<Runnable> choices = new ArrayList<>(destinations.values());
        new AlertDialog.Builder(this).setTitle(R.string.shared_handoff_pick_conversation)
                .setItems(labels.toArray(new String[0]), (d, which) -> choices.get(which).run())
                .setNegativeButton(R.string.btn_cancel, null).show();
    }

    private void addTaskHandoffTarget(TaskBoardStore.TaskBrief source, SharedSpaceStore.WorkspaceInfo ws,
                                      Map<String, Runnable> destinations, List<String> labels,
                                      long targetAccountId, String url, String title) {
        Account account = store.findById(targetAccountId);
        String chatUrl = SharedHandoff.Target.conversationUrl(url);
        if (account == null || account.hibernated || targetAccountId == source.accountId || chatUrl.isEmpty()
                || !ws.boundAccountIds.contains(targetAccountId)) return;
        String key = TaskBoardStore.buildKey(targetAccountId, chatUrl);
        if (destinations.containsKey(key)) return;
        labels.add(account.name + " (#" + targetAccountId + ") · "
                + (TextUtils.isEmpty(title) ? chatUrl : localizeTaskText(title) + "\n" + chatUrl));
        destinations.put(key, () -> {
            if (!canStartSharedHandoff()) return;
            openTaskConversation(targetAccountId, chatUrl, null, () -> {
                SharedHandoff.Target target = beginSharedHandoffAt(ws.id, targetAccountId, chatUrl);
                if (target != null) showSharedSpacePickerForUpload(target, source);
            });
        });
    }

    private SharedHandoff.Target beginSharedHandoffAt(String workspace, long accountId, String chatUrl) {
        if (!canStartSharedHandoff()) return null;
        if (currentWebView == null || store.getCurrentId() != accountId || !chatUrl.equals(
                SharedHandoff.Target.conversationUrl(currentWebView.getUrl()))) {
            toast(getString(R.string.shared_feed_target_changed));
            return null;
        }
        try {
            if (!sharedSpace.isAccountBound(workspace, accountId)) throw new IOException("Unbound handoff target");
            if (!workspace.equals(sharedSpace.getActiveWorkspaceId())) {
                sharedSpace.setActiveWorkspace(workspace);
                selectedSharedItems.clear();
                invalidateSharedTarget();
            }
        } catch (IOException ex) {
            toast(getString(R.string.shared_handoff_project_unavailable));
            return null;
        }
        SharedHandoff.Target target = sharedTarget(currentWebView, accountId);
        if (!matchesSharedTarget(target)) {
            toast(getString(R.string.shared_feed_target_unknown));
            return null;
        }
        clearPreparedFeed();
        chooserTarget = target;
        return target;
    }

    private void openHandoffConversation(SharedSpaceStore.HandoffRecord record, boolean source, Runnable afterOpen) {
        long accountId = source ? record.sourceAccountId : record.targetAccountId;
        String url = SharedHandoff.Target.conversationUrl(source ? record.sourceChatUrl : record.targetChatUrl);
        if (accountId <= 0 || url.isEmpty()) {
            toast(getString(R.string.toast_task_target_unavailable));
            return;
        }
        openTaskConversation(accountId, url, source ? record.sourceTaskKey : null, afterOpen);
    }

    private void openHandoffTargetForReview(SharedSpaceStore.HandoffRecord record) {
        if (record == null || !record.canInspectTarget()) return;
        openHandoffConversation(record, false, () -> {
            SharedHandoff.Target target = sharedTarget(currentWebView, store.getCurrentId());
            if (target == null || target.accountId != record.targetAccountId
                    || !record.targetChatUrl.equals(target.chatUrl) || !matchesSharedTarget(target)) {
                toast(getString(R.string.shared_feed_target_changed));
                return;
            }
            SharedSpaceStore.HandoffRecord current = sharedSpace.getHandoffRecord(record.id);
            if (current == null || !current.canInspectTarget()) return;
            if (recordHandoffState(record.id, SharedSpaceStore.HandoffRecordState.TARGET_OPENED)) {
                renderSharedSpace(true);
                toast(getString(R.string.shared_handoffs_target_opened));
            }
        });
    }

    private void resumeSharedHandoff(SharedSpaceStore.HandoffRecord record) {
        if (!canStartSharedHandoff() || !record.canResume()) return;
        openHandoffConversation(record, false, () -> {
            SharedHandoff.Target target = beginSharedHandoffAt(record.workspaceId, record.targetAccountId,
                    record.targetChatUrl);
            if (target == null) return;
            try {
                SharedHandoff request = sharedSpace.restoreHandoffRequest(record, target);
                chooserDialog = new AlertDialog.Builder(this).setTitle(R.string.shared_feed_confirm_title)
                        .setMessage(sharedHandoffConfirmation(request, record.workspaceName))
                        .setNegativeButton(R.string.btn_cancel, (d, w) -> cancelSharedChooser(target))
                        .setOnCancelListener(d -> cancelSharedChooser(target))
                        .setPositiveButton(R.string.shared_feed_confirm_button, (d, w) -> {
                            if (chooserTarget != target) return;
                            boolean matches = matchesSharedTarget(target);
                            finishChooser(target, null);
                            if (!matches) {
                                toast(getString(R.string.shared_feed_target_changed));
                            } else if (recordHandoffState(record.id, SharedSpaceStore.HandoffRecordState.WAITING_FOR_PICKER)) {
                                armSharedFeed(request);
                            }
                        }).show();
            } catch (IOException ex) {
                cancelSharedChooser(target);
                toast(getString(R.string.shared_handoff_history_error));
            }
        });
    }

    private void copyHandoffReturnDraft(SharedSpaceStore.HandoffRecord record, String summary, boolean keep) {
        if (!canStartSharedHandoff()) return;
        try {
            if (!sharedSpace.updateHandoffReturnDraft(record.id, summary, keep, System.currentTimeMillis())) {
                toast(getString(R.string.shared_handoff_history_error));
                return;
            }
        } catch (IOException ex) {
            toast(getString(R.string.shared_handoff_history_error));
            return;
        }
        copyTextToClipboard(getString(R.string.shared_handoff_return_label), summary.trim());
        toast(getString(R.string.shared_handoff_return_copied));
        openHandoffConversation(record, true, null);
    }

    private void feedSelectedSharedItemsToCurrentAccount() {
        if (requireBoundActiveWorkspaceForCurrentAccount() == null) return;
        if (!canStartSharedHandoff()) return;
        clearPreparedFeed();
        chooserTarget = sharedTarget(currentWebView, store.getCurrentId());
        reviewSharedFeed(chooserTarget, new ArrayList<>(selectedSharedItems.values()));
    }

    private String sharedItemLabel(SharedSpaceStore.ArtifactItem item) {
        String source = item.sourceAccountName.isEmpty() ? getString(R.string.shared_from_local) : item.sourceAccountName;
        return item.fileName + " · " + source + " · " + SharedSpaceStore.formatByteSize(item.sizeBytes)
                + " · #" + item.id.substring(Math.max(0, item.id.length() - 8));
    }

    private void showSharedSpacePickerForUpload(SharedHandoff.Target target) {
        showSharedSpacePickerForUpload(target, null);
    }

    private void showSharedSpacePickerForUpload(SharedHandoff.Target target, TaskBoardStore.TaskBrief source) {
        if (!matchesSharedTarget(target)) {
            cancelSharedChooser(target);
            toast(getString(R.string.shared_feed_target_unknown));
            return;
        }
        try {
            List<SharedSpaceStore.ArtifactItem> items = sharedSpace.getManifest(target.workspaceId).items;
            if (items.isEmpty()) {
                cancelSharedChooser(target);
                toast(getString(R.string.toast_shared_no_items));
                return;
            }
            String[] labels = new String[items.size()];
            boolean[] checked = new boolean[items.size()];
            for (int i = 0; i < items.size(); i++) labels[i] = sharedItemLabel(items.get(i));
            chooserDialog = new AlertDialog.Builder(this)
                    .setTitle(R.string.shared_pick_items_title)
                    .setMultiChoiceItems(labels, checked, (d, which, enabled) -> {
                        checked[which] = enabled;
                        boolean any = false;
                        for (boolean selected : checked) any |= selected;
                        ((AlertDialog) d).getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(any);
                    })
                    .setPositiveButton(R.string.shared_pick_items_ok, (d, w) -> {
                        if (chooserTarget != target) return;
                        List<SharedSpaceStore.ArtifactItem> selected = new ArrayList<>();
                        for (int i = 0; i < checked.length; i++) {
                            if (checked[i]) selected.add(items.get(i));
                        }
                        reviewSharedFeed(target, selected, source);
                    })
                    .setNegativeButton(R.string.btn_cancel, (d, w) -> cancelSharedChooser(target))
                    .setOnCancelListener(d -> cancelSharedChooser(target))
                    .show();
            chooserDialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        } catch (IOException ex) {
            failSharedFeed(target, ex);
        }
    }

    private void showHandoffProgress(SharedHandoff.Target target) {
        chooserDialog = new AlertDialog.Builder(this)
                .setMessage(R.string.shared_feed_checking)
                .setNegativeButton(R.string.btn_cancel, (d, w) -> cancelSharedChooser(target))
                .setOnCancelListener(d -> cancelSharedChooser(target))
                .show();
    }

    private void reviewSharedFeed(SharedHandoff.Target target, List<SharedSpaceStore.ArtifactItem> items) {
        reviewSharedFeed(target, items, null);
    }

    private void reviewSharedFeed(SharedHandoff.Target target, List<SharedSpaceStore.ArtifactItem> items,
                                  TaskBoardStore.TaskBrief source) {
        if (!matchesSharedTarget(target)) {
            cancelSharedChooser(target);
            toast(getString(R.string.shared_feed_target_unknown));
            return;
        }
        SharedHandoff selection = new SharedHandoff(target, items, null);
        showHandoffProgress(target);
        handoffWork = handoffExecutor.submit(() -> {
            try {
                SharedHandoff reviewed = sharedSpace.reviewHandoff(selection);
                SharedSpaceStore.WorkspaceManifest workspace = sharedSpace.getManifest(target.workspaceId);
                runOnUiThread(() -> {
                    if (chooserTarget != target) return;
                    if (!matchesSharedTarget(target)) {
                        cancelSharedChooser(target);
                        toast(getString(R.string.shared_feed_target_changed));
                        return;
                    }
                    chooserDialog.dismiss();
                    showHandoffConfirmation(reviewed, workspace, source);
                });
            } catch (Exception ex) {
                runOnUiThread(() -> failSharedFeed(target, ex));
            }
        });
    }

    private String sharedHandoffConfirmation(SharedHandoff request, String workspaceName) {
        SharedHandoff.Target target = request.target;
        List<String> labels = new ArrayList<>();
        for (SharedSpaceStore.ArtifactItem item : request.items) labels.add("• " + sharedItemLabel(item));
        String title = currentWebView.getTitle();
        String account = store.findById(target.accountId).name + " (#" + target.accountId + ")";
        return getString(R.string.shared_feed_confirm_fmt, workspaceName, account,
                TextUtils.isEmpty(title) ? target.chatUrl : title, target.chatUrl, TextUtils.join("\n", labels));
    }

    private void showHandoffConfirmation(SharedHandoff reviewed, SharedSpaceStore.WorkspaceManifest workspace,
                                         TaskBoardStore.TaskBrief fixedSource) {
        SharedHandoff.Target target = reviewed.target;
        String message = sharedHandoffConfirmation(reviewed, workspace.workspaceName);

        // A task-card entry pins the source; other entry points require an explicit choice.
        List<TaskBoardStore.TaskBrief> sources = new ArrayList<>();
        List<String> taskNames = new ArrayList<>();
        if (fixedSource != null) {
            sources.add(fixedSource);
            taskNames.add(handoffSourceLabel(fixedSource));
        } else {
            sources.add(null);
            taskNames.add(getString(R.string.shared_feed_unlinked));
            if (taskBoardEnabled) {
                for (TaskBoardStore.TaskBrief task : taskBoard.snapshot().tasks) {
                    if (!workspace.boundAccountIds.contains(task.accountId)
                            || SharedHandoff.Target.conversationUrl(task.chatUrl).isEmpty()) continue;
                    sources.add(task);
                    taskNames.add(handoffSourceLabel(task));
                }
            }
        }
        Context tc = themedContext();
        Spinner source = new Spinner(tc, Spinner.MODE_DIALOG);
        source.setPrompt(getString(R.string.shared_feed_source_task));
        ArrayAdapter<String> adapter = new ArrayAdapter<>(tc, android.R.layout.simple_spinner_item, taskNames);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        source.setAdapter(adapter);
        source.setEnabled(sources.size() > 1);
        LinearLayout body = new LinearLayout(tc);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(22), dp(12), dp(22), dp(8));
        TextView summary = new TextView(tc);
        summary.setText(message);
        summary.setTextColor(ContextCompat.getColor(tc, R.color.text_primary));
        body.addView(summary);
        TextView sourceLabel = new TextView(tc);
        sourceLabel.setText(R.string.shared_feed_source_task);
        sourceLabel.setPadding(0, dp(16), 0, dp(4));
        sourceLabel.setTextColor(ContextCompat.getColor(tc, R.color.text_muted));
        body.addView(sourceLabel);
        body.addView(source);
        ScrollView scroll = new ScrollView(tc);
        scroll.addView(body);
        chooserDialog = new AlertDialog.Builder(this)
                .setTitle(R.string.shared_feed_confirm_title)
                .setView(scroll)
                .setNegativeButton(R.string.btn_cancel, (d, w) -> cancelSharedChooser(target))
                .setOnCancelListener(d -> cancelSharedChooser(target))
                .setPositiveButton(R.string.shared_feed_confirm_button, (d, w) -> {
                    if (chooserTarget != target) return;
                    if (!matchesSharedTarget(target)) {
                        cancelSharedChooser(target);
                        toast(getString(R.string.shared_feed_target_changed));
                        return;
                    }
                    TaskBoardStore.TaskBrief selectedSource = sources.get(Math.max(0, source.getSelectedItemPosition()));
                    SharedHandoff request = reviewed.withSourceTask(selectedSource == null ? null : selectedSource.key);
                    boolean waiting = fileCallback == null;
                    SharedSpaceStore.HandoffRecord record = sharedSpace.createHandoffRecord(request,
                            workspace.workspaceName, selectedSource == null ? 0 : selectedSource.accountId,
                            selectedSource == null ? null : SharedHandoff.Target.conversationUrl(selectedSource.chatUrl),
                            selectedSource == null ? null : localizeTaskText(selectedSource.title),
                            store.findById(target.accountId).name, currentWebView.getTitle(),
                            waiting ? SharedSpaceStore.HandoffRecordState.WAITING_FOR_PICKER
                                    : SharedSpaceStore.HandoffRecordState.PREPARING,
                            null, System.currentTimeMillis());
                    try {
                        sharedSpace.saveHandoffRecord(record);
                    } catch (IOException ex) {
                        cancelSharedChooser(target);
                        toast(getString(R.string.shared_handoff_history_error));
                        return;
                    }
                    if (waiting) {
                        finishChooser(target, null);
                        armSharedFeed(request);
                    } else {
                        prepareSharedFeed(request);
                    }
                })
                .show();
    }

    private String handoffSourceLabel(TaskBoardStore.TaskBrief task) {
        return localizeTaskText(task.title) + " · #" + task.accountId + " · " + task.chatUrl;
    }

    private boolean recordHandoffState(String batchId, SharedSpaceStore.HandoffRecordState state) {
        try {
            if (sharedSpace.updateHandoffRecordState(batchId, state, System.currentTimeMillis())) {
                sharedListDirty = true;
                return true;
            }
        } catch (IOException ex) {
            Log.w("MuseSharedSpace", "handoff history update failed", ex);
        }
        if (!isFinishing() && !isDestroyed()) toast(getString(R.string.shared_handoff_history_error));
        return false;
    }

    private void armSharedFeed(SharedHandoff request) {
        long now = SystemClock.elapsedRealtime();
        expirePendingHandoff(now);
        if (!pendingManualFeed.arm(request, now, now + SHARED_FEED_ARM_MS)) {
            restorePendingHandoffDraft(request);
            toast(getString(R.string.shared_feed_busy));
            return;
        }
        if (drawerLayout != null) drawerLayout.closeDrawer(drawerContent);
        toast(getString(R.string.shared_feed_waiting));
        mainHandler.postDelayed(() -> {
            if (pendingManualFeed.cancel(request)) {
                restorePendingHandoffDraft(request);
                toast(getString(R.string.shared_feed_expired));
            }
        }, SHARED_FEED_ARM_MS);
    }

    private void restorePendingHandoffDraft(SharedHandoff request) {
        if (request != null) recordHandoffState(request.batchId, SharedSpaceStore.HandoffRecordState.DRAFT);
    }

    private boolean expirePendingHandoff(long now) {
        SharedHandoff expired = pendingManualFeed.expire(now);
        if (expired == null) return false;
        restorePendingHandoffDraft(expired);
        toast(getString(R.string.shared_feed_expired));
        return true;
    }

    private void prepareSharedFeed(SharedHandoff request) {
        boolean chinese = isEffectiveChinese();
        SharedHandoff.Target target = request.target;
        preparingHandoffId = request.batchId;
        showHandoffProgress(target);
        handoffWork = handoffExecutor.submit(() -> {
            try {
                SharedSpaceStore.FeedPayload payload = sharedSpace.prepareManualHandoff(request, chinese);
                Uri uri = FileProvider.getUriForFile(this, BuildConfig.APPLICATION_ID + ".fileprovider", payload.file);
                runOnUiThread(() -> {
                    if (chooserTarget != target || !matchesSharedTarget(target)) {
                        sharedSpace.discardHandoff(request);
                        if (chooserTarget == target) {
                            cancelSharedChooser(target);
                            if (!isFinishing() && !isDestroyed()) toast(getString(R.string.shared_feed_target_changed));
                        }
                        return;
                    }
                    if (fileCallback == null || !recordHandoffState(request.batchId,
                            SharedSpaceStore.HandoffRecordState.HANDING_TO_PICKER)) {
                        sharedSpace.discardHandoff(request);
                        cancelSharedChooser(target);
                        return;
                    }
                    try {
                        finishChooser(target, new Uri[]{uri});
                    } catch (RuntimeException ex) {
                        // The callback may have accepted the URI before throwing. Keep the uncertain record.
                        Log.w("MuseSharedSpace", "handoff chooser result is uncertain", ex);
                        toast(getString(R.string.shared_handoffs_state_picker_uncertain));
                        return;
                    }
                    if (!recordHandoffState(request.batchId, SharedSpaceStore.HandoffRecordState.PICKER_RETURNED)) return;
                    copyTextToClipboard("Muse Handoff", payload.handoffPrompt);
                    toast(getString(R.string.shared_feed_handed_fmt, payload.itemCount, request.items.size()));
                });
            } catch (Exception ex) {
                sharedSpace.discardHandoff(request);
                runOnUiThread(() -> failSharedFeed(target, ex));
            }
        });
    }

    private void failSharedFeed(SharedHandoff.Target target, Exception error) {
        if (chooserTarget != target) return;
        cancelSharedChooser(target);
        if (isFinishing() || isDestroyed()) return;
        String message = getString(R.string.shared_feed_verify_failed);
        if (error instanceof SharedSpaceStore.FeedPreparationException failure) {
            switch (failure.reason) {
                case NO_SELECTION: message = getString(R.string.shared_feed_no_selection); break;
                case SELECTION_CHANGED: message = getString(R.string.shared_feed_selection_changed); break;
                case SIZE_LIMIT: message = getString(R.string.shared_feed_too_large); break;
                case FILES_UNAVAILABLE:
                    message = getString(R.string.shared_feed_preflight_failed_fmt, failure.availableCount,
                            failure.selectedCount, TextUtils.join(", ", failure.affectedNames));
                    break;
            }
        }
        new AlertDialog.Builder(this).setMessage(message).setPositiveButton(android.R.string.ok, null).show();
    }

    private void maybeAutoArchiveDownloadToSharedSpace(MediaDownloadHelper.SavedMedia saved) {
        if (!sharedAutoArchiveEnabled || sharedSpace == null || store == null || saved == null || saved.uri == null) return;
        long curId = store.getCurrentId();
        String wsId = sharedSpace.getActiveWorkspaceId();
        if (curId <= 0L || wsId == null || !sharedSpace.isAccountBound(wsId, curId)) return;
        Account cur = store.findById(curId);
        String curName = cur != null ? cur.name : "";
        String fileName = saved.destination != null ? saved.destination.fileName : "download.bin";
        downloadExecutor.execute(() -> {
            try (InputStream in = getContentResolver().openInputStream(saved.uri)) {
                if (in == null) return;
                SharedSpaceStore.ArtifactItem added = sharedSpace.addFromStream(
                        wsId, in, fileName, curId, curName, null);
                runOnUiThread(() -> {
                    renderSharedSpace(false);
                    toast(getString(R.string.toast_shared_archived, added.fileName));
                });
            } catch (Exception ex) {
                Log.w("MuseSharedSpace", "auto-archive failed: " + ex.getMessage());
            }
        });
    }

    // ---------- 多账号联合工作流（DAG 编排 + WebView 提示词注入/抽取） ----------

    private interface TextCallback {
        void onText(String text);
    }

    private interface AccountIdCallback {
        void onPicked(long accountId);
    }

    private boolean isEffectiveChinese() {
        return LocaleHelper.LANG_ZH.equals(LocaleHelper.resolveEffectiveLanguage(
                store != null ? store.getLanguage() : LocaleHelper.LANG_SYSTEM,
                Locale.getDefault().toLanguageTag()));
    }

    private void refreshSharedSubTabButtonsUi() {
        if (btnSharedSubWorkflow == null || btnSharedSubFiles == null) return;
        Context tc = themedContext();
        int grayText = ContextCompat.getColor(tc, R.color.btn_gray_text);
        btnSharedSubWorkflow.setBackground(ContextCompat.getDrawable(tc,
                showingWorkflowSubTab ? R.drawable.bg_blue_btn : R.drawable.bg_editbtn));
        btnSharedSubWorkflow.setTextColor(showingWorkflowSubTab ? 0xFFFFFFFF : grayText);
        boolean showingFiles = !showingWorkflowSubTab && !showingSharedHandoffSubTab;
        btnSharedSubFiles.setBackground(ContextCompat.getDrawable(tc,
                showingFiles ? R.drawable.bg_blue_btn : R.drawable.bg_editbtn));
        btnSharedSubFiles.setTextColor(showingFiles ? 0xFFFFFFFF : grayText);
        if (btnSharedSubHandoffs != null) {
            btnSharedSubHandoffs.setBackground(ContextCompat.getDrawable(tc,
                    showingSharedHandoffSubTab ? R.drawable.bg_blue_btn : R.drawable.bg_editbtn));
            btnSharedSubHandoffs.setTextColor(showingSharedHandoffSubTab ? 0xFFFFFFFF : grayText);
        }
    }

    private void refreshWorkflowAutoSendButtonUi() {
        if (btnWfAutoSend == null) return;
        Context tc = themedContext();
        int grayText = ContextCompat.getColor(tc, R.color.btn_gray_text);
        btnWfAutoSend.setText(workflowAutoSend ? R.string.wf_auto_send_on : R.string.wf_auto_send_off);
        btnWfAutoSend.setBackground(ContextCompat.getDrawable(tc,
                workflowAutoSend ? R.drawable.bg_blue_btn : R.drawable.bg_editbtn));
        btnWfAutoSend.setTextColor(workflowAutoSend ? 0xFFFFFFFF : grayText);
    }

    private String resolveAccountDisplayName(long accountId, SharedSpaceStore.WorkspaceInfo wsInfo) {
        Account live = store != null ? store.findById(accountId) : null;
        if (live != null && live.name != null && !live.name.trim().isEmpty()) {
            return live.name.trim();
        }
        if (wsInfo != null) {
            for (int i = 0; i < wsInfo.boundAccountIds.size(); i++) {
                if (wsInfo.boundAccountIds.get(i) == accountId && i < wsInfo.boundAccountNames.size()) {
                    String n = wsInfo.boundAccountNames.get(i);
                    if (n != null && !n.trim().isEmpty()) return n.trim();
                }
            }
        }
        return "Muse " + accountId;
    }

    private void renderWorkflowSubView(SharedSpaceStore.WorkspaceInfo activeInfo, boolean drawerVisible) {
        if (sharedSubTabBar == null || sharedWorkflowView == null || sharedFilesView == null) return;
        boolean hasWorkflow = activeInfo != null && workflowEngine != null;
        boolean showWorkflow = showingWorkflowSubTab && hasWorkflow;
        sharedSubTabBar.setVisibility(hasWorkflow || sharedHandoffPanel != null ? View.VISIBLE : View.GONE);
        if (btnSharedSubWorkflow != null) btnSharedSubWorkflow.setVisibility(hasWorkflow ? View.VISIBLE : View.GONE);
        if (sharedHandoffsView != null) {
            sharedHandoffsView.setVisibility(showingSharedHandoffSubTab ? View.VISIBLE : View.GONE);
        }
        refreshSharedSubTabButtonsUi();
        sharedWorkflowView.setVisibility(showWorkflow ? View.VISIBLE : View.GONE);
        sharedFilesView.setVisibility(showWorkflow || showingSharedHandoffSubTab ? View.GONE : View.VISIBLE);
        if (drawerVisible && showingSharedHandoffSubTab && sharedHandoffPanel != null) {
            sharedHandoffPanel.render(themedContext());
        }
        if (!showWorkflow || !drawerVisible) return;

        workflowEngine.recoverExpiredLeases(activeInfo.id);
        WorkflowEngine.WorkflowState state = workflowEngine.getWorkflow(activeInfo.id);
        if (workflowNodeList != null) workflowNodeList.removeAllViews();

        if (state == null) {
            if (workflowGoalCard != null) workflowGoalCard.setVisibility(View.GONE);
            if (workflowStatusText != null) workflowStatusText.setVisibility(View.GONE);
            if (btnWfImportDag != null) {
                btnWfImportDag.setText(R.string.wf_btn_import_dag);
                setViewEnabledVisual(btnWfImportDag, false);
            }
            if (workflowEmptyText != null) {
                workflowEmptyText.setText(R.string.wf_empty_init_hint);
                workflowEmptyText.setVisibility(View.VISIBLE);
            }
            return;
        }

        String plannerName = resolveAccountDisplayName(state.plannerAccountId, activeInfo);
        if (workflowGoalCard != null) workflowGoalCard.setVisibility(View.VISIBLE);
        if (workflowGoalText != null) workflowGoalText.setText(state.goal);
        if (workflowPlannerText != null) {
            workflowPlannerText.setText(getString(R.string.wf_planner_label_fmt, plannerName, state.graphVersion));
        }

        boolean hasNodes = !state.nodes.isEmpty();
        boolean hasReplan = state.pendingReplanReason != null && !state.pendingReplanReason.trim().isEmpty();
        if (btnWfImportDag != null) {
            setViewEnabledVisual(btnWfImportDag, true);
            btnWfImportDag.setText(hasReplan ? R.string.wf_btn_patch_dag : R.string.wf_btn_import_dag);
        }
        if (btnWfDispatchPlanner != null) {
            btnWfDispatchPlanner.setVisibility(!hasNodes ? View.VISIBLE : View.GONE);
        }
        if (btnWfDispatchReplan != null) {
            btnWfDispatchReplan.setVisibility(hasReplan ? View.VISIBLE : View.GONE);
        }

        if (!hasNodes) {
            if (workflowStatusText != null) workflowStatusText.setVisibility(View.GONE);
            if (workflowEmptyText != null) {
                workflowEmptyText.setText(R.string.wf_empty_dag_hint);
                workflowEmptyText.setVisibility(View.VISIBLE);
            }
            return;
        }

        int ready = 0, running = 0, verifying = 0, committed = 0;
        for (WorkflowEngine.WorkflowNode n : state.nodes) {
            if (WorkflowEngine.STATUS_READY.equals(n.status) || WorkflowEngine.STATUS_REWORK.equals(n.status)) ready++;
            else if (WorkflowEngine.STATUS_RUNNING.equals(n.status)) running++;
            else if (WorkflowEngine.STATUS_VERIFYING.equals(n.status)) verifying++;
            else if (WorkflowEngine.STATUS_COMMITTED.equals(n.status)) committed++;
        }
        if (workflowStatusText != null) {
            workflowStatusText.setText(getString(R.string.wf_summary_fmt, ready, running, verifying, committed, state.nodes.size()));
            workflowStatusText.setVisibility(View.VISIBLE);
        }
        if (workflowEmptyText != null) workflowEmptyText.setVisibility(View.GONE);
        if (workflowNodeList == null) return;

        Context tc = themedContext();
        for (WorkflowEngine.WorkflowNode node : state.nodes) {
            workflowNodeList.addView(makeWorkflowNodeCard(tc, activeInfo, node));
        }
    }

    private int workflowStatusColor(String status) {
        if (WorkflowEngine.STATUS_READY.equals(status) || WorkflowEngine.STATUS_RUNNING.equals(status)) return 0xFF404040;
        if (WorkflowEngine.STATUS_VERIFYING.equals(status)) return 0xFF8A7D9B;
        if (WorkflowEngine.STATUS_REWORK.equals(status)) return 0xFFD97706;
        if (WorkflowEngine.STATUS_COMMITTED.equals(status)) return 0xFF16A34A;
        if (WorkflowEngine.STATUS_FAILED.equals(status)) return 0xFFDC2626;
        return 0xFF6B7280;
    }

    private GradientDrawable makePillDrawable(int bgColor, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setCornerRadius(dp(radiusDp));
        gd.setColor(bgColor);
        return gd;
    }

    private View makeWorkflowNodeCard(Context tc, SharedSpaceStore.WorkspaceInfo wsInfo, WorkflowEngine.WorkflowNode node) {
        int textPrimary = ContextCompat.getColor(tc, R.color.text_primary);
        int textMuted = ContextCompat.getColor(tc, R.color.text_muted);
        int grayText = ContextCompat.getColor(tc, R.color.btn_gray_text);

        LinearLayout card = new LinearLayout(tc);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
        card.setPadding(dp(9), dp(8), dp(9), dp(8));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(7);
        card.setLayoutParams(cardLp);

        LinearLayout topRow = new LinearLayout(tc);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView badge = new TextView(tc);
        badge.setText(node.status);
        badge.setTextColor(0xFFFFFFFF);
        badge.setTextSize(9f);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setPadding(dp(5), dp(1), dp(5), dp(1));
        badge.setBackground(makePillDrawable(workflowStatusColor(node.status), 5));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeLp.setMarginEnd(dp(6));
        badge.setLayoutParams(badgeLp);
        topRow.addView(badge);

        TextView title = new TextView(tc);
        title.setText(node.nodeId + " · " + node.title);
        title.setTextColor(textPrimary);
        title.setTextSize(12f);
        title.setTypeface(null, Typeface.BOLD);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        title.setLayoutParams(titleLp);
        topRow.addView(title);
        card.addView(topRow);

        List<String> metaParts = new ArrayList<>();
        if (!node.deps.isEmpty()) {
            metaParts.add(getString(R.string.wf_node_deps_fmt, TextUtils.join(",", node.deps)));
        }
        if (!node.requiredCaps.isEmpty()) {
            metaParts.add(getString(R.string.wf_node_caps_fmt, TextUtils.join(",", node.requiredCaps)));
        }
        if (node.criticRequired) metaParts.add("Critic");
        if (!metaParts.isEmpty()) {
            TextView tvMeta = new TextView(tc);
            tvMeta.setText(TextUtils.join(" · ", metaParts));
            tvMeta.setTextColor(textMuted);
            tvMeta.setTextSize(10f);
            LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mLp.topMargin = dp(3);
            tvMeta.setLayoutParams(mLp);
            card.addView(tvMeta);
        }

        if (node.reworkFeedback != null && !node.reworkFeedback.trim().isEmpty()) {
            TextView tvWarn = new TextView(tc);
            tvWarn.setText("⚠ " + node.reworkFeedback);
            tvWarn.setTextColor(0xFFD97706);
            tvWarn.setTextSize(10.5f);
            LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wLp.topMargin = dp(3);
            tvWarn.setLayoutParams(wLp);
            card.addView(tvWarn);
        }

        if (WorkflowEngine.STATUS_COMMITTED.equals(node.status)) {
            TextView tvDone = new TextView(tc);
            tvDone.setText(getString(R.string.wf_node_committed_fmt, node.artifactItemIds.size()));
            tvDone.setTextColor(0xFF16A34A);
            tvDone.setTextSize(10.5f);
            tvDone.setTypeface(null, Typeface.BOLD);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dLp.topMargin = dp(4);
            tvDone.setLayoutParams(dLp);
            card.addView(tvDone);
            if (node.outputSummary != null && !node.outputSummary.trim().isEmpty()) {
                TextView tvSum = new TextView(tc);
                tvSum.setText(node.outputSummary);
                tvSum.setTextColor(textMuted);
                tvSum.setTextSize(10.5f);
                tvSum.setMaxLines(2);
                tvSum.setEllipsize(TextUtils.TruncateAt.END);
                card.addView(tvSum);
            }
        } else if (WorkflowEngine.STATUS_READY.equals(node.status) || WorkflowEngine.STATUS_REWORK.equals(node.status)) {
            try {
                WorkflowEngine.AccountRecommendation rec = workflowEngine.recommendAccountForNode(wsInfo.id, node.nodeId, false);
                String recName = resolveAccountDisplayName(rec.accountId, wsInfo);
                LinearLayout row = new LinearLayout(tc);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rLp.topMargin = dp(6);
                row.setLayoutParams(rLp);

                TextView btnGo = new TextView(tc);
                btnGo.setText(getString(R.string.wf_btn_dispatch_fmt, recName));
                btnGo.setTextColor(getColor(R.color.primary_text));
                btnGo.setTextSize(11f);
                btnGo.setTypeface(null, Typeface.BOLD);
                btnGo.setGravity(Gravity.CENTER);
                btnGo.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_blue_btn));
                btnGo.setPadding(dp(8), dp(6), dp(8), dp(6));
                LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                gLp.setMarginEnd(dp(5));
                btnGo.setLayoutParams(gLp);
                btnGo.setOnClickListener(v -> dispatchWorkflowNode(wsInfo.id, node.nodeId, rec.accountId));
                row.addView(btnGo);

                TextView btnPick = new TextView(tc);
                btnPick.setText(R.string.wf_btn_pick_acct);
                btnPick.setTextColor(grayText);
                btnPick.setTextSize(10.5f);
                btnPick.setTypeface(null, Typeface.BOLD);
                btnPick.setGravity(Gravity.CENTER);
                btnPick.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
                btnPick.setPadding(dp(9), dp(6), dp(9), dp(6));
                btnPick.setOnClickListener(v -> showPickBoundAccountDialog(wsInfo, 0L,
                        chosenId -> dispatchWorkflowNode(wsInfo.id, node.nodeId, chosenId)));
                row.addView(btnPick);
                card.addView(row);
            } catch (IOException ignored) {
            }
        } else if (WorkflowEngine.STATUS_RUNNING.equals(node.status)) {
            String workerName = resolveAccountDisplayName(node.assignedAccountId, wsInfo);
            TextView tvRun = new TextView(tc);
            tvRun.setText("▶ " + workerName + " (Attempt #" + node.attempt + ")");
            tvRun.setTextColor(0xFF404040);
            tvRun.setTextSize(10.5f);
            tvRun.setTypeface(null, Typeface.BOLD);
            LinearLayout.LayoutParams runLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            runLp.topMargin = dp(4);
            tvRun.setLayoutParams(runLp);
            card.addView(tvRun);

            LinearLayout row = new LinearLayout(tc);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.topMargin = dp(6);
            row.setLayoutParams(rLp);

            TextView btnSubmit = new TextView(tc);
            btnSubmit.setText(R.string.wf_btn_submit_l1);
            btnSubmit.setTextColor(0xFFFFFFFF);
            btnSubmit.setTextSize(11f);
            btnSubmit.setTypeface(null, Typeface.BOLD);
            btnSubmit.setGravity(Gravity.CENTER);
            btnSubmit.setBackground(makePillDrawable(0xFF16A34A, 8));
            btnSubmit.setPadding(dp(8), dp(6), dp(8), dp(6));
            LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            sLp.setMarginEnd(dp(5));
            btnSubmit.setLayoutParams(sLp);
            btnSubmit.setOnClickListener(v -> submitWorkflowNode(wsInfo, node));
            row.addView(btnSubmit);

            TextView btnTrip = new TextView(tc);
            btnTrip.setText(R.string.wf_btn_trip_cap);
            btnTrip.setTextColor(0xFFFFFFFF);
            btnTrip.setTextSize(10.5f);
            btnTrip.setTypeface(null, Typeface.BOLD);
            btnTrip.setGravity(Gravity.CENTER);
            btnTrip.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_delbtn_ok));
            btnTrip.setPadding(dp(8), dp(6), dp(8), dp(6));
            btnTrip.setOnClickListener(v -> tripWorkflowCapability(wsInfo, node));
            row.addView(btnTrip);
            card.addView(row);
        } else if (WorkflowEngine.STATUS_VERIFYING.equals(node.status)) {
            try {
                WorkflowEngine.AccountRecommendation recCritic = workflowEngine.recommendAccountForNode(wsInfo.id, node.nodeId, true);
                String criticName = resolveAccountDisplayName(recCritic.accountId, wsInfo);
                LinearLayout row = new LinearLayout(tc);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rLp.topMargin = dp(6);
                row.setLayoutParams(rLp);

                TextView btnCritic = new TextView(tc);
                btnCritic.setText(getString(R.string.wf_btn_dispatch_critic_fmt, criticName));
                btnCritic.setTextColor(0xFFFFFFFF);
                btnCritic.setTextSize(11f);
                btnCritic.setTypeface(null, Typeface.BOLD);
                btnCritic.setGravity(Gravity.CENTER);
                btnCritic.setBackground(makePillDrawable(0xFF8A7D9B, 8));
                btnCritic.setPadding(dp(8), dp(6), dp(8), dp(6));
                LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                cLp.setMarginEnd(dp(5));
                btnCritic.setLayoutParams(cLp);
                btnCritic.setOnClickListener(v -> dispatchWorkflowCritic(wsInfo.id, node.nodeId, recCritic.accountId));
                row.addView(btnCritic);

                TextView btnVerdict = new TextView(tc);
                btnVerdict.setText(R.string.wf_btn_submit_critic);
                btnVerdict.setTextColor(0xFFFFFFFF);
                btnVerdict.setTextSize(10.5f);
                btnVerdict.setTypeface(null, Typeface.BOLD);
                btnVerdict.setGravity(Gravity.CENTER);
                btnVerdict.setBackground(makePillDrawable(0xFF16A34A, 8));
                btnVerdict.setPadding(dp(9), dp(6), dp(9), dp(6));
                btnVerdict.setOnClickListener(v -> submitWorkflowCriticVerdict(wsInfo, node));
                row.addView(btnVerdict);
                card.addView(row);
            } catch (IOException ignored) {
            }
        }
        return card;
    }

    private void onWfSetupClick() {
        if (sharedSpace == null || workflowEngine == null) return;
        String wsId = sharedSpace.getActiveWorkspaceId();
        if (wsId == null) {
            toast(getString(R.string.toast_shared_need_project_first));
            return;
        }
        try {
            SharedSpaceStore.WorkspaceInfo wsInfo = sharedSpace.getWorkspaceInfo(wsId);
            if (wsInfo == null) return;
            WorkflowEngine.WorkflowState existing = workflowEngine.getWorkflow(wsId);
            showWorkflowSetupDialog(wsInfo, existing);
        } catch (IOException ex) {
            toast(getString(R.string.toast_wf_error_fmt, ex.getMessage()));
        }
    }

    private void showWorkflowSetupDialog(SharedSpaceStore.WorkspaceInfo wsInfo, WorkflowEngine.WorkflowState existing) {
        Context tc = themedContext();
        int textPrimary = ContextCompat.getColor(tc, R.color.text_primary);
        int textMuted = ContextCompat.getColor(tc, R.color.text_muted);

        ScrollView scroller = new ScrollView(tc);
        LinearLayout root = new LinearLayout(tc);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(10), dp(18), dp(8));

        TextView goalLabel = new TextView(tc);
        goalLabel.setText(R.string.wf_goal_label);
        goalLabel.setTextColor(textPrimary);
        goalLabel.setTextSize(12.5f);
        goalLabel.setTypeface(null, Typeface.BOLD);
        root.addView(goalLabel);

        EditText goalInput = new EditText(tc);
        goalInput.setHint(R.string.wf_goal_hint);
        goalInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        goalInput.setMinLines(2);
        goalInput.setMaxLines(4);
        goalInput.setTextColor(textPrimary);
        goalInput.setHintTextColor(textMuted);
        if (existing != null && existing.goal != null) {
            goalInput.setText(existing.goal);
            goalInput.setSelection(existing.goal.length());
        }
        root.addView(goalInput);

        TextView plannerLabel = new TextView(tc);
        plannerLabel.setText(R.string.wf_planner_pick_label);
        plannerLabel.setTextColor(textPrimary);
        plannerLabel.setTextSize(12f);
        plannerLabel.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pLp.topMargin = dp(10);
        plannerLabel.setLayoutParams(pLp);
        root.addView(plannerLabel);

        RadioGroup plannerGroup = new RadioGroup(tc);
        plannerGroup.setOrientation(RadioGroup.VERTICAL);
        List<RadioButton> plannerRadios = new ArrayList<>();
        long prePlanner = existing != null ? existing.plannerAccountId
                : (wsInfo.boundAccountIds.isEmpty() ? 0L : wsInfo.boundAccountIds.get(0));
        for (int i = 0; i < wsInfo.boundAccountIds.size(); i++) {
            long aid = wsInfo.boundAccountIds.get(i);
            RadioButton rb = new RadioButton(tc);
            rb.setId(View.generateViewId());
            rb.setTag(aid);
            rb.setText(resolveAccountDisplayName(aid, wsInfo));
            rb.setTextColor(textPrimary);
            plannerGroup.addView(rb);
            plannerRadios.add(rb);
            if (aid == prePlanner || (i == 0 && prePlanner == 0L)) {
                plannerGroup.check(rb.getId());
            }
        }
        root.addView(plannerGroup);

        TextView capsLabel = new TextView(tc);
        capsLabel.setText(R.string.wf_caps_label);
        capsLabel.setTextColor(textPrimary);
        capsLabel.setTextSize(12f);
        capsLabel.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.topMargin = dp(10);
        cLp.bottomMargin = dp(4);
        capsLabel.setLayoutParams(cLp);
        root.addView(capsLabel);

        Map<Long, List<CheckBox>> capBoxes = new HashMap<>();
        List<String> defaultCaps = Arrays.asList("research", "browser", "writing", "code");
        for (long aid : wsInfo.boundAccountIds) {
            LinearLayout card = new LinearLayout(tc);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
            card.setPadding(dp(10), dp(7), dp(10), dp(7));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.bottomMargin = dp(6);
            card.setLayoutParams(clp);

            TextView acctTitle = new TextView(tc);
            acctTitle.setText(resolveAccountDisplayName(aid, wsInfo));
            acctTitle.setTextColor(textPrimary);
            acctTitle.setTextSize(12f);
            acctTitle.setTypeface(null, Typeface.BOLD);
            card.addView(acctTitle);

            Set<String> activeCaps = new HashSet<>(defaultCaps);
            if (existing != null) {
                for (WorkflowEngine.AccountCapabilityProfile prof : existing.accountProfiles) {
                    if (prof.accountId == aid && !prof.capabilities.isEmpty()) {
                        activeCaps = new HashSet<>(prof.capabilities);
                        break;
                    }
                }
            }

            List<CheckBox> acctList = new ArrayList<>();
            for (int r = 0; r < WorkflowEngine.KNOWN_CAPABILITIES.length; r += 3) {
                LinearLayout row = new LinearLayout(tc);
                row.setOrientation(LinearLayout.HORIZONTAL);
                for (int j = r; j < Math.min(r + 3, WorkflowEngine.KNOWN_CAPABILITIES.length); j++) {
                    String cap = WorkflowEngine.KNOWN_CAPABILITIES[j];
                    CheckBox cb = new CheckBox(tc);
                    cb.setText(cap);
                    cb.setTag(cap);
                    cb.setTextColor(textMuted);
                    cb.setTextSize(10.5f);
                    cb.setChecked(activeCaps.contains(cap));
                    cb.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    acctList.add(cb);
                    row.addView(cb);
                }
                card.addView(row);
            }
            capBoxes.put(aid, acctList);
            root.addView(card);
        }

        scroller.addView(root);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.wf_setup_title)
                .setView(scroller)
                .setPositiveButton(R.string.gs_done, null)
                .setNegativeButton(R.string.btn_cancel, null)
                .create();
        dialog.setOnShowListener(d -> {
            Button ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (ok != null) {
                ok.setOnClickListener(v -> {
                    String goal = goalInput.getText() != null ? goalInput.getText().toString().trim() : "";
                    if (goal.isEmpty()) return;
                    long plannerId = wsInfo.boundAccountIds.get(0);
                    int checkedId = plannerGroup.getCheckedRadioButtonId();
                    for (RadioButton rb : plannerRadios) {
                        if (rb.getId() == checkedId && rb.getTag() instanceof Long) {
                            plannerId = (Long) rb.getTag();
                            break;
                        }
                    }
                    Map<Long, List<String>> capsMap = new HashMap<>();
                    for (Map.Entry<Long, List<CheckBox>> en : capBoxes.entrySet()) {
                        List<String> picked = new ArrayList<>();
                        for (CheckBox cb : en.getValue()) {
                            if (cb.isChecked() && cb.getTag() instanceof String) {
                                picked.add((String) cb.getTag());
                            }
                        }
                        if (picked.isEmpty()) picked.add("writing");
                        capsMap.put(en.getKey(), picked);
                    }
                    try {
                        workflowEngine.initWorkflow(wsInfo.id, goal, plannerId, capsMap);
                        showingWorkflowSubTab = true;
                        showingSharedHandoffSubTab = false;
                        dialog.dismiss();
                        renderSharedSpace(true);
                        toast(getString(R.string.toast_wf_initialized));
                    } catch (Exception ex) {
                        toast(getString(R.string.toast_wf_error_fmt, ex.getMessage()));
                    }
                });
            }
        });
        dialog.show();
    }

    private void showPickBoundAccountDialog(SharedSpaceStore.WorkspaceInfo wsInfo, long excludeId, AccountIdCallback cb) {
        List<Long> ids = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (long id : wsInfo.boundAccountIds) {
            if (id == excludeId) continue;
            ids.add(id);
            labels.add(resolveAccountDisplayName(id, wsInfo));
        }
        if (ids.isEmpty()) return;
        new AlertDialog.Builder(this)
                .setTitle(R.string.wf_pick_account_title)
                .setItems(labels.toArray(new String[0]), (d, which) -> cb.onPicked(ids.get(which)))
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private void onWfDispatchPlannerClick() {
        if (sharedSpace == null || workflowEngine == null) return;
        String wsId = sharedSpace.getActiveWorkspaceId();
        if (wsId == null) return;
        try {
            WorkflowEngine.WorkflowState state = workflowEngine.getWorkflow(wsId);
            if (state == null) return;
            String prompt = workflowEngine.buildPlannerPrompt(wsId, isEffectiveChinese());
            switchAndDeliverWorkflowPrompt(state.plannerAccountId, prompt, null,
                    getString(R.string.toast_wf_planner_dispatched));
        } catch (Exception ex) {
            toast(getString(R.string.toast_wf_error_fmt, ex.getMessage()));
        }
    }

    private void onWfDispatchReplanClick() {
        if (sharedSpace == null || workflowEngine == null) return;
        String wsId = sharedSpace.getActiveWorkspaceId();
        if (wsId == null) return;
        try {
            WorkflowEngine.WorkflowState state = workflowEngine.getWorkflow(wsId);
            if (state == null) return;
            String prompt = workflowEngine.buildReplanPrompt(wsId, state.pendingReplanReason, isEffectiveChinese());
            switchAndDeliverWorkflowPrompt(state.plannerAccountId, prompt, null,
                    getString(R.string.toast_wf_planner_dispatched));
        } catch (Exception ex) {
            toast(getString(R.string.toast_wf_error_fmt, ex.getMessage()));
        }
    }

    private void onWfImportDagClick() {
        if (sharedSpace == null || workflowEngine == null) return;
        String wsId = sharedSpace.getActiveWorkspaceId();
        if (wsId == null) return;
        WorkflowEngine.WorkflowState state = workflowEngine.getWorkflow(wsId);
        if (state == null) return;
        captureJsonSourceFromPageOrClipboard(raw -> {
            if (raw == null || raw.trim().isEmpty()) {
                toast(getString(R.string.toast_wf_no_json_found));
                return;
            }
            try {
                boolean hasCommitted = false;
                for (WorkflowEngine.WorkflowNode n : state.nodes) {
                    if (WorkflowEngine.STATUS_COMMITTED.equals(n.status)) {
                        hasCommitted = true;
                        break;
                    }
                }
                if (state.pendingReplanReason != null && !state.pendingReplanReason.trim().isEmpty() && hasCommitted) {
                    WorkflowEngine.WorkflowState patched = workflowEngine.hotPatchSubDag(wsId, raw);
                    renderSharedSpace(true);
                    toast(getString(R.string.toast_wf_subdag_patched_fmt, patched.graphVersion));
                } else {
                    WorkflowEngine.WorkflowState compiled = workflowEngine.compileDagFromJson(wsId, raw);
                    int readyCount = 0;
                    for (WorkflowEngine.WorkflowNode n : compiled.nodes) {
                        if (WorkflowEngine.STATUS_READY.equals(n.status)) readyCount++;
                    }
                    renderSharedSpace(true);
                    toast(getString(R.string.toast_wf_dag_compiled_fmt, compiled.nodes.size(), readyCount));
                }
            } catch (Exception ex) {
                toast(getString(R.string.toast_wf_error_fmt, ex.getMessage()));
            }
        });
    }

    private void dispatchWorkflowNode(String wsId, String nodeId, long targetAccountId) {
        if (workflowEngine == null) return;
        boolean chinese = isEffectiveChinese();
        downloadExecutor.execute(() -> {
            try {
                WorkflowEngine.DispatchPackage pkg = workflowEngine.claimAndBuildDispatch(wsId, nodeId, targetAccountId, chinese);
                runOnUiThread(() -> {
                    renderSharedSpace(true);
                    Account a = store != null ? store.findById(targetAccountId) : null;
                    String name = a != null ? a.name : ("Muse " + targetAccountId);
                    String msg = pkg.attachment != null
                            ? getString(R.string.toast_wf_dispatched_armed_fmt, nodeId, name)
                            : getString(R.string.toast_wf_dispatched_fmt, nodeId, name);
                    switchAndDeliverWorkflowPrompt(targetAccountId, pkg.prompt, pkg.attachment, msg);
                });
            } catch (Exception ex) {
                runOnUiThread(() -> toast(getString(R.string.toast_wf_error_fmt, ex.getMessage())));
            }
        });
    }

    private void dispatchWorkflowCritic(String wsId, String nodeId, long criticAccountId) {
        if (workflowEngine == null) return;
        boolean chinese = isEffectiveChinese();
        downloadExecutor.execute(() -> {
            try {
                WorkflowEngine.DispatchPackage pkg = workflowEngine.buildCriticDispatch(wsId, nodeId, criticAccountId, chinese);
                runOnUiThread(() -> {
                    renderSharedSpace(true);
                    Account a = store != null ? store.findById(criticAccountId) : null;
                    String name = a != null ? a.name : ("Muse " + criticAccountId);
                    String msg = pkg.attachment != null
                            ? getString(R.string.toast_wf_dispatched_armed_fmt, nodeId, name)
                            : getString(R.string.toast_wf_dispatched_fmt, nodeId, name);
                    switchAndDeliverWorkflowPrompt(criticAccountId, pkg.prompt, pkg.attachment, msg);
                });
            } catch (Exception ex) {
                runOnUiThread(() -> toast(getString(R.string.toast_wf_error_fmt, ex.getMessage())));
            }
        });
    }

    private void submitWorkflowNode(SharedSpaceStore.WorkspaceInfo wsInfo, WorkflowEngine.WorkflowNode node) {
        if (workflowEngine == null) return;
        long workerId = node.assignedAccountId > 0L ? node.assignedAccountId : (store != null ? store.getCurrentId() : 0L);
        String workerName = resolveAccountDisplayName(workerId, wsInfo);
        boolean chinese = isEffectiveChinese();
        captureJsonSourceFromPageOrClipboard(raw -> {
            if (raw == null || raw.trim().isEmpty()) {
                toast(getString(R.string.toast_wf_no_json_found));
                return;
            }
            try {
                WorkflowEngine.L1SubmitResult res = workflowEngine.submitNodeOutput(
                        wsInfo.id, node.nodeId, raw, workerId, workerName, null, chinese);
                renderSharedSpace(true);
                if (!res.passed) {
                    copyTextToClipboard("Muse L1 Fix", res.correctionPrompt);
                    if (store != null && store.getCurrentId() == workerId && currentWebView != null) {
                        injectPromptIntoWebView(currentWebView, res.correctionPrompt, false);
                    }
                    toast(getString(R.string.toast_wf_l1_failed_fmt, node.nodeId, TextUtils.join("; ", res.errors)));
                    return;
                }
                if (WorkflowEngine.STATUS_VERIFYING.equals(res.newStatus)) {
                    toast(getString(R.string.toast_wf_l1_verifying_fmt, node.nodeId));
                } else {
                    String unlocked = res.unlockedNodeIds.isEmpty() ? "-" : TextUtils.join(", ", res.unlockedNodeIds);
                    toast(getString(R.string.toast_wf_l1_passed_fmt, node.nodeId, unlocked));
                }
            } catch (Exception ex) {
                toast(getString(R.string.toast_wf_error_fmt, ex.getMessage()));
            }
        });
    }

    private void submitWorkflowCriticVerdict(SharedSpaceStore.WorkspaceInfo wsInfo, WorkflowEngine.WorkflowNode node) {
        if (workflowEngine == null) return;
        boolean chinese = isEffectiveChinese();
        captureJsonSourceFromPageOrClipboard(raw -> {
            if (raw == null || raw.trim().isEmpty()) {
                toast(getString(R.string.toast_wf_no_json_found));
                return;
            }
            try {
                WorkflowEngine.CriticSubmitResult res = workflowEngine.submitCriticVerdict(
                        wsInfo.id, node.nodeId, raw, chinese);
                renderSharedSpace(true);
                if ("PASS".equals(res.verdict)) {
                    String unlocked = res.unlockedNodeIds.isEmpty() ? "-" : TextUtils.join(", ", res.unlockedNodeIds);
                    toast(getString(R.string.toast_wf_critic_pass_fmt, node.nodeId, unlocked));
                } else if ("REWORK".equals(res.verdict)) {
                    toast(getString(R.string.toast_wf_critic_rework_fmt, node.nodeId, TextUtils.join("; ", res.issues)));
                } else {
                    copyTextToClipboard("Muse Replan", res.replanPrompt);
                    toast(getString(R.string.toast_wf_critic_replan_fmt, node.nodeId));
                }
            } catch (Exception ex) {
                toast(getString(R.string.toast_wf_error_fmt, ex.getMessage()));
            }
        });
    }

    private void tripWorkflowCapability(SharedSpaceStore.WorkspaceInfo wsInfo, WorkflowEngine.WorkflowNode node) {
        if (workflowEngine == null) return;
        try {
            long acctId = node.assignedAccountId > 0L ? node.assignedAccountId : (store != null ? store.getCurrentId() : 0L);
            WorkflowEngine.CircuitBreakerResult res = workflowEngine.tripCapabilityCircuitBreaker(
                    wsInfo.id, node.nodeId, acctId, null, WorkflowEngine.DEFAULT_COOLDOWN_MS);
            renderSharedSpace(true);
            toast(res.message);
        } catch (Exception ex) {
            toast(getString(R.string.toast_wf_error_fmt, ex.getMessage()));
        }
    }

    private void copyTextToClipboard(String label, String text) {
        if (text == null) return;
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
        }
    }

    private void switchAndDeliverWorkflowPrompt(long targetAccountId, String prompt,
                                                SharedSpaceStore.FeedPayload attachment, String toastMsg) {
        copyTextToClipboard("Muse Workflow", prompt);
        boolean switched = false;
        if (store != null && store.getCurrentId() != targetAccountId) {
            switched = switchTo(targetAccountId, false);
        } else if (drawerLayout != null && drawerLayout.isDrawerOpen(drawerContent)) {
            drawerLayout.closeDrawer(drawerContent);
        }

        if (currentWebView == null || store.getCurrentId() != targetAccountId) return;
        SharedHandoff.Target destination = sharedTarget(currentWebView, targetAccountId);
        if (attachment != null && attachment.file != null && attachment.file.isFile()) {
            try {
                Uri contentUri = FileProvider.getUriForFile(
                        MainActivity.this, BuildConfig.APPLICATION_ID + ".fileprovider", attachment.file);
                if (!armPreparedFeed(currentWebView, targetAccountId, contentUri, SHARED_FEED_ARM_MS)) {
                    Log.w("MuseWorkflow", "prepared attachment dropped because target was not stable");
                    toast(getString(R.string.shared_feed_busy));
                    return;
                }
            } catch (Exception ex) {
                Log.w("MuseWorkflow", "fileprovider arm failed: " + ex.getMessage());
                return;
            }
        } else if (attachment != null) {
            toast(getString(R.string.shared_feed_verify_failed));
            return;
        }

        SharedHandoff.Target armedTarget = pendingFeedTarget;
        boolean allowAutoSend = workflowAutoSend && attachment == null;
        long delayMs = switched ? 360L : 120L;
        mainHandler.postDelayed(() -> {
            WebView wv = currentWebView;
            if (!matchesPage(destination) || (attachment != null && pendingFeedTarget != armedTarget)) return;
            injectPromptIntoWebView(wv, prompt, allowAutoSend);
            if (attachment != null) {
                mainHandler.postDelayed(() -> {
                    if (pendingFeedTarget == armedTarget && matchesPage(armedTarget)
                            && SystemClock.elapsedRealtime() < pendingSharedFeedExpiresAt) {
                        wv.evaluateJavascript(
                                "(function(){var a=document.querySelectorAll('input[type=file]');"
                                        + "if(a&&a.length){a[a.length-1].click();return '1';}return '0';})()",
                                null);
                    }
                }, 220L);
            }
        }, delayMs);

        if (toastMsg != null && !toastMsg.isEmpty()) toast(toastMsg);
    }

    private void injectPromptIntoWebView(WebView wv, String prompt, boolean autoSend) {
        if (wv == null || prompt == null || prompt.trim().isEmpty()) return;
        String jsText = JSONObject.quote(prompt);
        String jsSend = autoSend ? "true" : "false";
        String script = "(function(){"
                + "var text=" + jsText + ";"
                + "var autoSend=" + jsSend + ";"
                + "function isVisible(el){if(!el||!el.isConnected)return false;var r=el.getBoundingClientRect();return r&&r.width>10&&r.height>10;}"
                + "var boxes=Array.prototype.slice.call(document.querySelectorAll('textarea,[contenteditable=\"true\"][role=\"textbox\"],[contenteditable=\"true\"]'));"
                + "var target=null;for(var i=boxes.length-1;i>=0;i--){if(isVisible(boxes[i])){target=boxes[i];break;}}"
                + "if(!target)return '0';"
                + "target.focus();"
                + "if(target.tagName==='TEXTAREA'||target.tagName==='INPUT'){"
                + "var proto=target.tagName==='TEXTAREA'?window.HTMLTextAreaElement.prototype:window.HTMLInputElement.prototype;"
                + "var desc=Object.getOwnPropertyDescriptor(proto,'value');"
                + "if(desc&&desc.set)desc.set.call(target,text);else target.value=text;"
                + "target.dispatchEvent(new Event('input',{bubbles:true}));"
                + "target.dispatchEvent(new Event('change',{bubbles:true}));"
                + "}else{"
                + "try{document.execCommand('selectAll',false,null);if(!document.execCommand('insertText',false,text)){target.textContent=text;}}catch(e){target.textContent=text;}"
                + "target.dispatchEvent(new InputEvent('input',{bubbles:true,data:text,inputType:'insertText'}));"
                + "}"
                + "if(autoSend){setTimeout(function(){"
                + "var btns=document.querySelectorAll('button,[role=\"button\"],input[type=\"submit\"]');"
                + "for(var j=btns.length-1;j>=0;j--){var b=btns[j];if(!isVisible(b)||b.disabled||b.getAttribute('aria-disabled')==='true')continue;"
                + "var aria=(b.getAttribute('aria-label')||'').trim();"
                + "var sig=[aria,b.getAttribute('title'),b.getAttribute('data-testid'),b.textContent].join(' ').trim();"
                + "if(/(语音|附加|返回|voice|attach|back|upload|mic)/i.test(sig))continue;"
                + "if(/^(发送|提交|send|submit)$/i.test(aria)||/(发送消息|发送提示|\\bsend\\b|arrow-up|paper-plane)/i.test(sig)){b.click();return;}}"
                + "target.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',code:'Enter',bubbles:true}));"
                + "},300);}"
                + "return '1';})();";
        wv.evaluateJavascript(script, null);
    }

    private void captureJsonSourceFromPageOrClipboard(TextCallback callback) {
        WebView wv = currentWebView;
        Runnable fallbackClipboard = () -> {
            String clipText = readClipboardText();
            if (WorkflowEngine.extractJsonObject(clipText) != null) {
                callback.onText(clipText);
            } else {
                callback.onText("");
            }
        };
        if (wv == null) {
            fallbackClipboard.run();
            return;
        }
        String script = "(function(){"
                + "var root=document.querySelector('main')||document.body;if(!root)return '';"
                + "var codes=root.querySelectorAll('pre code, pre');"
                + "for(var i=codes.length-1;i>=0;i--){var t=(codes[i].textContent||'').trim();if(t.length>=2&&t.indexOf('{')!==-1&&t.indexOf('}')!==-1)return t;}"
                + "var msgs=root.querySelectorAll('[data-message-author-role=\"assistant\"],article,[class*=\"assistant\"],[class*=\"message\"]');"
                + "for(var j=msgs.length-1;j>=0;j--){var mt=(msgs[j].textContent||'').trim();if(mt.length>=2&&mt.indexOf('{')!==-1&&mt.indexOf('}')!==-1)return mt;}"
                + "return '';})();";
        wv.evaluateJavascript(script, raw -> {
            String decoded = "";
            if (raw != null && !raw.isEmpty() && !"null".equals(raw)) {
                try {
                    decoded = new JSONArray("[" + raw + "]").optString(0, "");
                } catch (Exception ignored) {
                }
            }
            if (WorkflowEngine.extractJsonObject(decoded) != null) {
                callback.onText(decoded);
            } else {
                fallbackClipboard.run();
            }
        });
    }

    private String readClipboardText() {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null && cm.hasPrimaryClip()) {
            ClipData clip = cm.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0) {
                CharSequence cs = clip.getItemAt(0).coerceToText(this);
                if (cs != null) return cs.toString();
            }
        }
        return "";
    }

    // ---------- 合并虚拟账号池（侧栏长按展开 + 额度轮转 + 跨号图文视频缝合续聊） ----------

    private interface PoolHandoffWaiter {
        void onSnapshot(MergedPoolBridgeHelper.ParsedPoolEvent ev);
    }

    private static final class PendingPoolStitch {
        final String poolId;
        final long fromAccountId;
        final String stitchedHtml;
        final String promptText;
        final List<File> mediaFiles;
        final String revealToken;
        final boolean autoSend;

        PendingPoolStitch(String poolId, long fromAccountId, String stitchedHtml, String promptText,
                          List<File> mediaFiles, String revealToken, boolean autoSend) {
            this.poolId = poolId;
            this.fromAccountId = fromAccountId;
            this.stitchedHtml = stitchedHtml;
            this.promptText = promptText;
            this.mediaFiles = mediaFiles;
            this.revealToken = revealToken;
            this.autoSend = autoSend;
        }
    }

    private static final class StreamedHandoffSession {
        private static final long MAX_TOTAL_STREAM_BYTES = 260L * 1024L * 1024L;
        final File workDir;
        final List<File> savedFiles = new ArrayList<>();
        volatile long lastActivityAtMs = SystemClock.uptimeMillis();
        private File currentFile;
        private BufferedOutputStream currentOut;
        private long totalWritten;
        private boolean failed;

        StreamedHandoffSession(File workDir) {
            this.workDir = workDir;
        }

        synchronized void beginFile(String kind, String fileName, String mimeType) {
            lastActivityAtMs = SystemClock.uptimeMillis();
            closeCurrentStream(false);
            failed = false;
            try {
                if (!workDir.exists()) //noinspection ResultOfMethodCallIgnored
                    workDir.mkdirs();
                int idx = savedFiles.size() + 1;
                String ext = MergedPoolStore.guessExtensionForMedia(mimeType, fileName, kind);
                String base = MergedPoolStore.sanitizeMediaBase(fileName, kind == null || kind.isEmpty() ? "media" : kind);
                currentFile = new File(workDir, String.format(Locale.ROOT, "%02d_%s%s", idx, base, ext));
                currentOut = new BufferedOutputStream(new FileOutputStream(currentFile), 64 * 1024);
            } catch (Exception e) {
                failed = true;
                closeCurrentStream(false);
            }
        }

        synchronized void appendChunk(String base64Chunk) {
            lastActivityAtMs = SystemClock.uptimeMillis();
            if (failed || currentOut == null || base64Chunk == null || base64Chunk.isEmpty()) return;
            try {
                byte[] bytes = Base64.decode(base64Chunk, Base64.DEFAULT);
                if (bytes.length == 0) return;
                if (totalWritten + bytes.length > MAX_TOTAL_STREAM_BYTES) {
                    failed = true;
                    closeCurrentStream(false);
                    return;
                }
                currentOut.write(bytes);
                totalWritten += bytes.length;
            } catch (Exception e) {
                failed = true;
                closeCurrentStream(false);
            }
        }

        synchronized void closeCurrentStream(boolean commit) {
            lastActivityAtMs = SystemClock.uptimeMillis();
            if (currentOut != null) {
                try {
                    currentOut.flush();
                } catch (Exception ignored) {
                }
                try {
                    currentOut.close();
                } catch (Exception ignored) {
                }
                currentOut = null;
            }
            if (currentFile != null) {
                if (commit && !failed && currentFile.isFile() && currentFile.length() > 0L) {
                    savedFiles.add(currentFile);
                } else {
                    //noinspection ResultOfMethodCallIgnored
                    currentFile.delete();
                }
                currentFile = null;
            }
        }

        synchronized List<File> snapshotFiles() {
            closeCurrentStream(false);
            return new ArrayList<>(savedFiles);
        }
    }

    private WebResourceResponse tryServeVirtualHandoffMedia(long accountId, WebResourceRequest request) {
        if (request == null || request.getUrl() == null) return null;
        String method = request.getMethod();
        if (method != null && !"GET".equalsIgnoreCase(method)) return null;
        Uri uri = request.getUrl();
        String host = uri.getHost();
        String path = uri.getPath();
        if (host == null || !host.equalsIgnoreCase("muse.ai")
                || path == null || !path.startsWith(MergedPoolBridgeHelper.VIRTUAL_HANDOFF_PREFIX)) {
            return null;
        }
        String rest = path.substring(MergedPoolBridgeHelper.VIRTUAL_HANDOFF_PREFIX.length());
        int slash = rest.indexOf('/');
        if (slash <= 0 || slash >= rest.length() - 1) return null;
        String token = rest.substring(0, slash);
        HandoffDownload download = pendingHandoffDownloads.get(token);
        if (download == null || accountId != download.accountId()) return null;
        List<File> files = download.files();
        int idx;
        try {
            idx = Integer.parseInt(rest.substring(slash + 1));
        } catch (NumberFormatException e) {
            return null;
        }
        if (idx < 0 || idx >= files.size()) return null;
        File f = files.get(idx);
        if (f == null || !f.isFile()) return null;
        try {
            String mime = MergedPoolBridgeHelper.guessMimeFromName(f.getName());
            Map<String, String> headers = new HashMap<>();
            headers.put("Cache-Control", "no-store");
            headers.put("Content-Length", String.valueOf(f.length()));
            return new WebResourceResponse(
                    mime,
                    null,
                    200,
                    "OK",
                    headers,
                    new BufferedInputStream(new FileInputStream(f), 16 * 1024));
        } catch (Exception e) {
            Log.w("MusePool", "virtual handoff stream failed: " + e.getMessage());
            return null;
        }
    }

    private final class MusePoolBridge {
        private final long accountId;

        MusePoolBridge(long accountId) {
            this.accountId = accountId;
        }

        @JavascriptInterface
        public void onPoolEvent(String json) {
            if (json == null || json.isEmpty()) return;
            MergedPoolBridgeHelper.ParsedPoolEvent ev = MergedPoolBridgeHelper.parsePoolEvent(json);
            if (ev == null) return;
            mainHandler.post(() -> handlePoolBridgeEvent(accountId, ev));
        }

        @JavascriptInterface
        public void onMediaBegin(String token, String kind, String fileName, String mimeType) {
            if (token == null || token.isEmpty()) return;
            StreamedHandoffSession s = activeMediaStreams.get(token);
            if (s != null) s.beginFile(kind, fileName, mimeType);
        }

        @JavascriptInterface
        public void onMediaChunk(String token, String base64Chunk) {
            if (token == null || token.isEmpty()) return;
            StreamedHandoffSession s = activeMediaStreams.get(token);
            if (s != null) s.appendChunk(base64Chunk);
        }

        @JavascriptInterface
        public void onMediaEnd(String token, boolean ok) {
            if (token == null || token.isEmpty()) return;
            StreamedHandoffSession s = activeMediaStreams.get(token);
            if (s != null) s.closeCurrentStream(ok);
        }

        @JavascriptInterface
        public void onHandoffStreamConsumed(String token) {
            if (token == null || token.isEmpty()) return;
            HandoffDownload download = pendingHandoffDownloads.get(token);
            if (download != null && download.accountId() == accountId
                    && pendingHandoffDownloads.remove(token, download)) {
                List<File> consumed = download.files();
                // 阅后即焚：Chromium 已通过 fetch().blob() 接管媒体，延后 3 秒删除本地临时大文件以释放存储空间
                mainHandler.postDelayed(() -> {
                    if (downloadExecutor != null && !downloadExecutor.isShutdown()) {
                        downloadExecutor.execute(() -> {
                            int n = MergedPoolStore.deleteTempMediaFiles(consumed);
                            if (n > 0) Log.i("MusePool", "burn-after-attach deleted files=" + n);
                        });
                    }
                }, 3000L);
            }
        }

        @JavascriptInterface
        public void onHandoffRevealReady(String revealToken) {
            if (revealToken == null || revealToken.isEmpty()) return;
            mainHandler.post(() -> runPendingReveal(revealToken));
        }

        @JavascriptInterface
        public void onProfileSync(String json) {
            if (json == null || json.isEmpty()) return;
            mainHandler.post(() -> handleProfileSyncResult(accountId, json));
        }

        @JavascriptInterface
        public void onStandaloneQuota(String json) {
            if (json == null || json.isEmpty()) return;
            mainHandler.post(() -> handleStandaloneQuotaResult(accountId, json));
        }
    }

    /** 仅在用户主动点击「同步头像与名称」按钮时触发：确保目标账号切到前台可见后再抓取其顶部 Muse 角色头像与自定义名称。 */
    private void syncAccountProfileOnline(long accountId) {
        if (store == null) return;
        Account a = store.findById(accountId);
        if (a == null) return;
        toast(getString(R.string.toast_profile_syncing, a.name));
        WebView wv = webViews.get(accountId);
        boolean alreadyLoaded = wv != null && Boolean.TRUE.equals(webLoaded.get((int) accountId))
                && MuseUrlHelper.isMusePage(wv.getUrl());
        if (alreadyLoaded) {
            if (wv != currentWebView) {
                switchTo(accountId, false);
                final WebView targetWv = webViews.get(accountId);
                if (targetWv != null) {
                    targetWv.postDelayed(() -> executeOnlineProfileSyncOnWebView(targetWv, accountId), 450L);
                }
            } else {
                executeOnlineProfileSyncOnWebView(wv, accountId);
            }
            return;
        }
        pendingProfileSyncAccountId = accountId;
        switchTo(accountId, false);
    }

    private void executeOnlineProfileSyncOnWebView(WebView wv, long accountId) {
        if (wv == null || isFinishing() || isDestroyed()) return;
        try {
            wv.evaluateJavascript(AccountProfileSyncHelper.buildExtractOnlineProfileScript(), null);
        } catch (Exception ignored) {
        }
    }

    private void handleProfileSyncResult(long accountId, String rawJson) {
        if (isFinishing() || isDestroyed() || store == null) return;
        Account a = store.findById(accountId);
        if (a == null) return;
        AccountProfileSyncHelper.SyncedProfile synced = AccountProfileSyncHelper.parseProfileSyncJson(rawJson);
        if (synced == null || !synced.hasAnyData()) {
            toast(getString(R.string.toast_profile_sync_empty));
            return;
        }
        final String newName = synced.name;
        final String avatarDataUrl = synced.avatarDataUrl;
        downloadExecutor.execute(() -> {
            boolean savedAvatar = false;
            if (!avatarDataUrl.isEmpty()) {
                try {
                    int comma = avatarDataUrl.indexOf(',');
                    if (comma > 0) {
                        byte[] rawImg = Base64.decode(avatarDataUrl.substring(comma + 1), Base64.DEFAULT);
                        byte[] png = AvatarStore.convertBytesToPng(rawImg);
                        if (png != null && AvatarStore.persist(MainActivity.this, accountId, png)) {
                            savedAvatar = true;
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            final boolean finalSavedAvatar = savedAvatar;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || store == null) return;
                Account target = store.findById(accountId);
                if (target == null) return;
                boolean nameChanged = false;
                if (!newName.isEmpty() && !newName.equals(target.name)) {
                    target.name = newName;
                    nameChanged = true;
                }
                if (finalSavedAvatar) {
                    target.hasImage = true;
                    AvatarStore.evict(accountId);
                }
                if (nameChanged || finalSavedAvatar) {
                    store.save();
                    ShortcutsHelper.refresh(MainActivity.this, target,
                            AvatarStore.shortcutIcon(MainActivity.this, target));
                    renderAccounts();
                    refreshMergedPoolBar();
                    if (nameChanged && finalSavedAvatar) {
                        toast(getString(R.string.toast_profile_synced, target.name));
                    } else if (finalSavedAvatar) {
                        toast(getString(R.string.toast_profile_synced_avatar, target.name));
                    } else {
                        toast(getString(R.string.toast_profile_synced, target.name));
                    }
                } else {
                    toast(getString(R.string.toast_profile_sync_empty));
                }
            });
        });
    }

    private void handleStandaloneQuotaResult(long accountId, String rawJson) {
        if (isFinishing() || isDestroyed() || store == null) return;
        AccountProfileSyncHelper.QuotaSnapshot snap = AccountProfileSyncHelper.parseStandaloneQuotaJson(rawJson);
        if (snap == null) return;
        if (!snap.discoveredActionId.isEmpty()) {
            store.setSubscriptionActionId(snap.discoveredActionId);
        }
        if (applyQuotaToAccount(accountId, snap.weeklyPercentUsed, snap.weeklyResetAtMs,
                snap.topupBalance, snap.topupLabel)) {
            renderAccounts();
            refreshMergedPoolBar();
        }
    }

    private boolean applyQuotaToAccount(long accountId, int weeklyPercentUsed, long weeklyResetAtMs,
                                        long topupBalance, String topupLabel) {
        if (store == null) return false;
        Account a = store.findById(accountId);
        if (a == null) return false;
        boolean changed = false;
        if (weeklyPercentUsed >= 0 && a.weeklyPercentUsed != weeklyPercentUsed) {
            a.weeklyPercentUsed = Math.min(100, weeklyPercentUsed);
            changed = true;
        }
        long now = System.currentTimeMillis();
        if (weeklyResetAtMs > now && a.weeklyResetAtMs != weeklyResetAtMs) {
            a.weeklyResetAtMs = weeklyResetAtMs;
            changed = true;
        } else if (a.weeklyResetAtMs > 0L && a.weeklyResetAtMs <= now) {
            a.weeklyResetAtMs = 0L;
            changed = true;
        }
        if (topupBalance >= 0L && a.topupBalance != topupBalance) {
            a.topupBalance = topupBalance;
            changed = true;
        }
        if (topupLabel != null && !topupLabel.trim().isEmpty()
                && !topupLabel.trim().equals(a.topupLabel)) {
            a.topupLabel = topupLabel.trim();
            changed = true;
        }
        if (changed) {
            store.save();
        }
        return changed;
    }

    private void runPendingReveal(String revealToken) {
        if (revealToken == null || revealToken.isEmpty()) return;
        Runnable action = pendingRevealActions.remove(revealToken);
        if (action != null && !isFinishing() && !isDestroyed()) {
            action.run();
        }
    }

    private void initMergedPoolsUi() {
        try {
            mergedPools = new MergedPoolStore(new File(getFilesDir(), "merged_pools"));
        } catch (IOException e) {
            Log.w("MusePool", "init failed: " + e.getMessage());
            mergedPools = null;
        }
        btnMergeAccounts = findViewById(R.id.btnMergeAccounts);
        mergedPoolBar = findViewById(R.id.mergedPoolBar);
        poolBarLeft = findViewById(R.id.poolBarLeft);
        mergedPoolBarDivider = findViewById(R.id.mergedPoolBarDivider);
        poolBarTitle = findViewById(R.id.poolBarTitle);
        btnPoolActiveMember = findViewById(R.id.btnPoolActiveMember);
        btnPoolMore = findViewById(R.id.btnPoolMore);
        mergedQuotaBanner = findViewById(R.id.mergedQuotaBanner);
        poolQuotaText = findViewById(R.id.poolQuotaText);
        btnPoolQuotaAction = findViewById(R.id.btnPoolQuotaAction);
        btnPoolQuotaDismiss = findViewById(R.id.btnPoolQuotaDismiss);

        if (btnMergeAccounts != null) btnMergeAccounts.setOnClickListener(v -> showCreateMergedPoolDialog());
        View.OnClickListener openPoolDrawer = v -> {
            MergedPoolStore.MergedAccountPool p = getCurrentMergedPool();
            if (p == null) return;
            showPoolBarMoreMenu(v, p);
        };
        if (poolBarLeft != null) poolBarLeft.setOnClickListener(openPoolDrawer);
        if (btnPoolActiveMember != null) btnPoolActiveMember.setOnClickListener(openPoolDrawer);
        if (btnPoolMore != null) {
            btnPoolMore.setOnClickListener(v -> {
                MergedPoolStore.MergedAccountPool p = getCurrentMergedPool();
                if (p != null) showPoolBarMoreMenu(v, p);
            });
        }
        if (btnPoolQuotaAction != null) {
            btnPoolQuotaAction.setOnClickListener(v -> {
                MergedPoolStore.MergedAccountPool p = getCurrentMergedPool();
                if (p == null) return;
                if (activeQuotaBalanceConfirmMode) {
                    long curId = store.getCurrentId();
                    MergedPoolStore.QuotaDecision dec = mergedPools.evaluateQuotaAction(p.id, curId, System.currentTimeMillis());
                    showBalanceConsumptionConfirmDialog(p, curId, dec, "", false, null);
                } else {
                    performMergedPoolHandoff(p.id, true, "quota_detected", false);
                }
            });
        }
        if (btnPoolQuotaDismiss != null) {
            btnPoolQuotaDismiss.setOnClickListener(v -> {
                activeQuotaPoolId = null;
                activeQuotaBalanceConfirmMode = false;
                if (mergedQuotaBanner != null) mergedQuotaBanner.setVisibility(View.GONE);
            });
        }
        refreshMergedPoolBar();
    }

    private void applyMergedPoolsThemeUi(Context tc, int textPrimary, int textMuted, int btnGrayText) {
        int blue = ContextCompat.getColor(tc, R.color.blue);
        if (btnMergeAccounts != null) {
            btnMergeAccounts.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
            btnMergeAccounts.setTextColor(blue);
        }
        if (mergedPoolBar != null) {
            mergedPoolBar.setBackgroundColor(ContextCompat.getColor(tc, R.color.chat_bg));
        }
        if (mergedPoolBarDivider != null) {
            mergedPoolBarDivider.setBackgroundColor(ContextCompat.getColor(tc, R.color.line));
        }
        if (poolBarTitle != null) poolBarTitle.setTextColor(textPrimary);
        if (btnPoolActiveMember != null) {
            btnPoolActiveMember.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
            btnPoolActiveMember.setTextColor(btnGrayText);
        }
        if (btnPoolMore != null) {
            btnPoolMore.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rail_btn));
            btnPoolMore.setImageTintList(ColorStateList.valueOf(ContextCompat.getColor(tc, R.color.icon_primary)));
        }
        refreshMergedPoolBar();
    }

    private void showPoolBarMoreMenu(View anchor, MergedPoolStore.MergedAccountPool pool) {
        if (pool == null) return;
        List<OverflowMenuItem> items = new ArrayList<>();
        items.add(new OverflowMenuItem(
                getString(R.string.pool_menu_network),
                formatPoolNetworkBadge(pool),
                pool.networkEnabled && MergedPoolStore.NETWORK_STATUS_READY.equals(pool.networkStatus),
                false, false, () -> showPoolNetworkStatusDialog(pool)));
        items.add(new OverflowMenuItem(
                getString(R.string.pool_menu_sync_roster),
                null, false, false, false, () -> syncPoolRosterToHubNow(pool)));
        items.add(new OverflowMenuItem(
                getString(R.string.pool_menu_switch_hub),
                null, false, false, true, () -> showSwitchPoolHubDialog(pool)));
        items.add(new OverflowMenuItem(getString(R.string.pool_btn_edit_members), null, false, false, false,
                () -> showEditMergedPoolDialog(pool)));
        items.add(new OverflowMenuItem(getString(R.string.pool_menu_config), null, false, false, false,
                () -> openPoolConfig(pool.id)));
        items.add(new OverflowMenuItem(getString(R.string.pool_btn_dissolve), null, false, true, true,
                () -> confirmDissolveMergedPool(pool)));
        showOverflowMenuPopup(anchor, items);
    }

    private void showPoolCardMenu(View anchor, MergedPoolStore.MergedAccountPool pool) {
        if (pool == null) return;
        List<OverflowMenuItem> items = new ArrayList<>();
        items.add(new OverflowMenuItem(
                getString(R.string.pool_menu_network),
                formatPoolNetworkBadge(pool),
                pool.networkEnabled && MergedPoolStore.NETWORK_STATUS_READY.equals(pool.networkStatus),
                false, false, () -> showPoolNetworkStatusDialog(pool)));
        items.add(new OverflowMenuItem(
                getString(R.string.pool_menu_switch_hub),
                null, false, false, false, () -> showSwitchPoolHubDialog(pool)));
        items.add(new OverflowMenuItem(getString(R.string.pool_menu_config), null, false, false, true,
                () -> openPoolConfig(pool.id)));
        items.add(new OverflowMenuItem(getString(R.string.cd_rename), null, false, false, false, () -> {
            editPoolId = pool.id;
            editId = -1;
            confirmDelId = -1;
            renderAccounts();
        }));
        items.add(new OverflowMenuItem(getString(R.string.pool_btn_edit_members), null, false, false, false,
                () -> showEditMergedPoolDialog(pool)));
        items.add(new OverflowMenuItem(getString(R.string.pool_btn_dissolve), null, false, true, true,
                () -> confirmDissolveMergedPool(pool)));
        showOverflowMenuPopup(anchor, items);
    }

    private MergedPoolStore.MergedAccountPool getCurrentMergedPool() {
        if (mergedPools == null || store == null) return null;
        long curId = store.getCurrentId();
        return curId > 0L ? mergedPools.findPoolForAccount(curId) : null;
    }

    private Set<Long> renderMergedPoolsInSidebar(Context tc, String q, int[] shownRef) {
        Set<Long> pooledIds = new HashSet<>();
        if (mergedPools == null || store == null) return pooledIds;

        Map<Long, Account> acctMap = new HashMap<>();
        for (Account a : store.all()) acctMap.put(a.id, a);

        List<MergedPoolStore.MergedAccountPool> pools = mergedPools.listPools();
        for (MergedPoolStore.MergedAccountPool pool : pools) {
            List<Account> members = new ArrayList<>();
            for (Long id : pool.memberAccountIds) {
                Account a = acctMap.get(id);
                if (a != null) members.add(a);
            }
            if (members.isEmpty()) continue;
            for (Account m : members) pooledIds.add(m.id);

            boolean matchesPool = q.isEmpty() || pool.name.toLowerCase(Locale.ROOT).contains(q.toLowerCase(Locale.ROOT));
            if (!matchesPool && pool.tags != null) {
                String ql = q.toLowerCase(Locale.ROOT);
                for (String tg : pool.tags) {
                    if (tg != null && tg.toLowerCase(Locale.ROOT).contains(ql)) {
                        matchesPool = true;
                        break;
                    }
                }
            }
            if (!matchesPool) {
                for (Account m : members) {
                    if (matches(m, q)) {
                        matchesPool = true;
                        break;
                    }
                }
            }
            if (!matchesPool) continue;

            // fork 无 rail 侧栏（布局无 railAvatars）：守卫后实际只走 Dock/抽屉池卡
            if (railAvatars != null) railAvatars.addView(makeRailPoolTile(tc, pool, members));
            if (accountFilter == AccountOverviewHelper.FilterBucket.ALL) {
                shownRef[0]++;
                accountList.addView(makeDrawerPoolCard(tc, pool, members, !q.isEmpty()));
            }
        }
        return pooledIds;
    }

    private void openPoolConfig(String poolId) {
        if (poolId == null || poolId.isEmpty()) return;
        Intent i = new Intent(this, AccountConfigActivity.class);
        i.putExtra("pool_id", poolId);
        startActivityForResult(i, REQ_CONFIG);
    }

    private void commitPoolRename(String poolId) {
        String raw = renamePoolInput != null ? renamePoolInput.getText().toString().trim() : "";
        editPoolId = null;
        renamePoolInput = null;
        if (mergedPools == null || raw.isEmpty()) {
            renderAccounts();
            return;
        }
        MergedPoolStore.MergedAccountPool before = mergedPools.getPool(poolId);
        if (before == null || raw.equals(before.name)) {
            renderAccounts();
            return;
        }
        if (!mergedPools.renamePool(poolId, raw)) {
            renderAccounts();
            toast(getString(R.string.toast_config_save_failed));
            return;
        }
        MergedPoolStore.MergedAccountPool updated = mergedPools.getPool(poolId);
        if (updated != null) {
            Account fb = store.findById(updated.activeAccountId);
            ShortcutsHelper.refreshPool(this, updated, AvatarStore.poolShortcutIcon(this, updated, fb));
        }
        renderAccounts();
        refreshMergedPoolBar();
        syncCurrentWebViewPoolHistory();
        toast(getString(R.string.toast_renamed, updated != null ? updated.name : raw));
    }

    private View makeRailPoolTile(Context tc, MergedPoolStore.MergedAccountPool pool, List<Account> members) {
        long curId = store.getCurrentId();
        long hubId = pool.networkEnabled ? MergedPoolStore.resolveHubAccountId(pool) : -1L;
        boolean isActive = false;
        Account activeMember = members.get(0);
        for (Account m : members) {
            if (m.id == curId) isActive = true;
            if (hubId > 0L) {
                if (m.id == hubId) activeMember = m;
            } else {
                if (m.id == curId) {
                    activeMember = m;
                    break;
                }
                if (m.id == pool.activeAccountId) activeMember = m;
            }
        }

        FrameLayout wrap = new FrameLayout(tc);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(48), dp(46));
        lp.topMargin = dp(2);
        lp.bottomMargin = dp(2);
        wrap.setLayoutParams(lp);

        View tile = AvatarTile.createForPool(tc, dp(36), 17f, pool, activeMember);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER);
        tile.setLayoutParams(tlp);
        wrap.addView(tile);

        if (isActive) {
            View bar = new View(tc);
            bar.setBackground(makePillDrawable(ContextCompat.getColor(tc, R.color.blue), 2));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(3), dp(22), Gravity.START | Gravity.CENTER_VERTICAL);
            wrap.addView(bar, blp);
        }

        TextView badge = new TextView(tc);
        badge.setText("×" + members.size());
        badge.setTextColor(0xFFFFFFFF);
        badge.setTextSize(8.5f);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setPadding(dp(4), 0, dp(4), 0);
        badge.setBackground(makePillDrawable(ContextCompat.getColor(tc, R.color.blue), 7));
        FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(14), Gravity.BOTTOM | Gravity.END);
        badgeLp.bottomMargin = dp(2);
        badgeLp.rightMargin = dp(2);
        wrap.addView(badge, badgeLp);

        wrap.setOnClickListener(v -> activateMergedPool(pool.id));
        wrap.setOnLongClickListener(v -> {
            expandedPoolIds.add(pool.id);
            showingTaskTab = false;
            showingSharedTab = false;
            refreshTaskBoardVisibility();
            renderAccounts();
            return true;
        });
        return wrap;
    }

    private View makeDrawerPoolCard(Context tc, MergedPoolStore.MergedAccountPool pool, List<Account> members, boolean forceExpanded) {
        long now = System.currentTimeMillis();
        long curId = store.getCurrentId();
        long hubId = pool.networkEnabled ? MergedPoolStore.resolveHubAccountId(pool) : -1L;
        boolean isActive = false;
        Account activeMember = members.get(0);
        for (Account m : members) {
            if (m.id == curId) isActive = true;
            if (hubId > 0L) {
                if (m.id == hubId) activeMember = m;
            } else {
                if (m.id == curId) {
                    activeMember = m;
                    break;
                }
                if (m.id == pool.activeAccountId) activeMember = m;
            }
        }
        int healthy = mergedPools.countHealthyMembers(pool, now);
        int cooled = members.size() - healthy;
        int unavailThreads = countPoolUnavailableThreads(pool);
        boolean expanded = forceExpanded || expandedPoolIds.contains(pool.id);

        int textPrimary = ContextCompat.getColor(tc, R.color.text_primary);
        int textMuted = ContextCompat.getColor(tc, R.color.text_muted);
        int colorDim = ContextCompat.getColor(tc, R.color.text_dim);
        int colorIcon = ContextCompat.getColor(tc, R.color.icon_primary);
        int grayText = ContextCompat.getColor(tc, R.color.btn_gray_text);
        int blue = ContextCompat.getColor(tc, R.color.blue);

        LinearLayout outer = new LinearLayout(tc);
        outer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        olp.bottomMargin = dp(6);
        outer.setLayoutParams(olp);

        LinearLayout header = new LinearLayout(tc);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackground(ContextCompat.getDrawable(tc, isActive ? R.drawable.bg_row_active : R.drawable.bg_row));
        header.setPadding(dp(10), dp(9), dp(8), dp(9));

        LinearLayout headerTop = new LinearLayout(tc);
        headerTop.setOrientation(LinearLayout.HORIZONTAL);
        headerTop.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout avatarWrap = new FrameLayout(tc);
        avatarWrap.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        avatarWrap.addView(AvatarTile.createForPool(tc, dp(40), 19f, pool, activeMember));
        TextView countPill = new TextView(tc);
        countPill.setText("×" + members.size());
        countPill.setTextColor(0xFFFFFFFF);
        countPill.setTextSize(8.5f);
        countPill.setTypeface(null, Typeface.BOLD);
        countPill.setPadding(dp(4), 0, dp(4), 0);
        countPill.setBackground(makePillDrawable(blue, 7));
        avatarWrap.addView(countPill, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(14), Gravity.BOTTOM | Gravity.END));
        headerTop.addView(avatarWrap);

        if (pool.id.equals(editPoolId)) {
            EditText input = new EditText(this);
            input.setText(pool.name);
            input.setTextColor(textPrimary);
            input.setHintTextColor(colorDim);
            input.setHint(R.string.rename_hint);
            input.setTextSize(13.5f);
            input.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_rename));
            input.setSingleLine(true);
            input.setInputType(InputType.TYPE_CLASS_TEXT);
            input.setImeOptions(EditorInfo.IME_ACTION_DONE);
            input.setPadding(dp(10), dp(7), dp(10), dp(7));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            ilp.leftMargin = dp(8);
            input.setLayoutParams(ilp);
            input.setOnEditorActionListener((v, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    commitPoolRename(pool.id);
                    return true;
                }
                return false;
            });
            headerTop.addView(input);
            renamePoolInput = input;
            headerTop.addView(makeIconBtn(tc, R.drawable.ic_check, 0xFFFFFFFF, R.drawable.bg_editbtn_ok,
                    getString(R.string.cd_rename), v -> commitPoolRename(pool.id)));
            headerTop.addView(makeIconBtn(tc, R.drawable.ic_close, colorIcon, R.drawable.bg_editbtn,
                    getString(R.string.btn_cancel), v -> {
                        editPoolId = null;
                        renamePoolInput = null;
                        renderAccounts();
                    }));
            headerTop.post(() -> {
                input.requestFocus();
                input.selectAll();
            });
            header.addView(headerTop, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            outer.addView(header);
            return outer;
        }

        LinearLayout info = new LinearLayout(tc);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ilp.leftMargin = dp(10);
        ilp.rightMargin = dp(4);
        info.setLayoutParams(ilp);

        TextView tvName = new TextView(tc);
        tvName.setText(pool.name);
        tvName.setTextColor(textPrimary);
        tvName.setTextSize(14f);
        tvName.setTypeface(Typeface.DEFAULT_BOLD);
        tvName.setMaxLines(1);
        tvName.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(tvName);

        String subLine;
        MergedPoolStore.PoolMemberStats activeSt = pool.memberStats.get(String.valueOf(activeMember.id));
        if (unavailThreads > 0) {
            subLine = activeMember.name + getString(R.string.pool_sub_unavail_fmt, unavailThreads);
        } else if (MergedPoolStore.areAllWeeklyQuotasExhausted(pool, now) && MergedPoolStore.isBalanceApproved(pool, now)) {
            subLine = getString(R.string.pool_sub_balance_fmt, activeMember.name);
        } else if (cooled > 0) {
            subLine = getString(R.string.pool_sub_cool_short_fmt, activeMember.name, cooled);
        } else {
            subLine = getString(R.string.pool_sub_ready_short_fmt, activeMember.name, healthy);
        }
        if (pool.networkEnabled) {
            if (MergedPoolStore.NETWORK_STATUS_READY.equals(pool.networkStatus)) {
                subLine += " · " + getString(R.string.pool_net_badge_ready_short);
            } else if (MergedPoolStore.NETWORK_STATUS_PROVISIONING.equals(pool.networkStatus)) {
                subLine += " · " + getString(R.string.pool_net_badge_provisioning_short);
            } else {
                subLine += " · " + getString(R.string.pool_net_badge_partial_short);
            }
        }
        TextView tvSub = new TextView(tc);
        tvSub.setText(subLine);
        tvSub.setTextColor(unavailThreads > 0 ? 0xFFF87171 : textMuted);
        tvSub.setTextSize(11.5f);
        tvSub.setPadding(0, dp(2), 0, 0);
        tvSub.setMaxLines(1);
        tvSub.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(tvSub);
        headerTop.addView(info);

        TextView btnExpand = new TextView(tc);
        btnExpand.setText(expanded ? "▾" : "▸");
        btnExpand.setTextColor(grayText);
        btnExpand.setTextSize(12f);
        btnExpand.setGravity(Gravity.CENTER);
        btnExpand.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
        LinearLayout.LayoutParams expLp = new LinearLayout.LayoutParams(dp(26), dp(26));
        expLp.leftMargin = dp(4);
        btnExpand.setLayoutParams(expLp);
        btnExpand.setOnClickListener(v -> togglePoolExpanded(pool.id));
        headerTop.addView(btnExpand);

        ImageButton btnMore = makeIconBtn(tc, R.drawable.ic_more, colorIcon, R.drawable.bg_rail_btn,
                getString(R.string.cd_more_actions), v -> showPoolCardMenu(v, pool));
        LinearLayout.LayoutParams moreLp = new LinearLayout.LayoutParams(dp(28), dp(28));
        moreLp.leftMargin = dp(4);
        btnMore.setLayoutParams(moreLp);
        headerTop.addView(btnMore);

        header.addView(headerTop, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AccountProfileSyncHelper.DrawerQuotaState activeQs = resolveDrawerQuotaState(activeMember, activeSt, now);
        if (activeMember.logged || activeQs.weeklyKnown || !activeQs.extraQuotaB.isEmpty()) {
            header.addView(buildDrawerQuotaBar(tc, activeQs, false));
        }

        header.setOnClickListener(v -> activateMergedPool(pool.id));
        header.setOnLongClickListener(v -> {
            togglePoolExpanded(pool.id);
            return true;
        });
        outer.addView(header);

        if (expanded) {
            LinearLayout subWrap = new LinearLayout(tc);
            subWrap.setOrientation(LinearLayout.VERTICAL);
            subWrap.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_card));
            subWrap.setPadding(dp(8), dp(6), dp(6), dp(6));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.leftMargin = dp(12);
            slp.topMargin = dp(4);
            subWrap.setLayoutParams(slp);

            for (Account m : members) {
                subWrap.addView(makeExpandedPoolMemberRow(tc, pool, m, curId, now, textPrimary, textMuted));
            }

            LinearLayout foot = new LinearLayout(tc);
            foot.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            flp.topMargin = dp(4);
            foot.setLayoutParams(flp);

            TextView btnEdit = new TextView(tc);
            btnEdit.setText(R.string.pool_btn_edit_members);
            btnEdit.setTextColor(grayText);
            btnEdit.setTextSize(10.5f);
            btnEdit.setTypeface(null, Typeface.BOLD);
            btnEdit.setGravity(Gravity.CENTER);
            btnEdit.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_editbtn));
            btnEdit.setPadding(dp(6), dp(5), dp(6), dp(5));
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            elp.rightMargin = dp(5);
            btnEdit.setLayoutParams(elp);
            btnEdit.setOnClickListener(v -> showEditMergedPoolDialog(pool));
            foot.addView(btnEdit);

            TextView btnDissolve = new TextView(tc);
            btnDissolve.setText(R.string.pool_btn_dissolve);
            btnDissolve.setTextColor(0xFFFFFFFF);
            btnDissolve.setTextSize(10.5f);
            btnDissolve.setTypeface(null, Typeface.BOLD);
            btnDissolve.setGravity(Gravity.CENTER);
            btnDissolve.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_delbtn_ok));
            btnDissolve.setPadding(dp(6), dp(5), dp(6), dp(5));
            btnDissolve.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            btnDissolve.setOnClickListener(v -> confirmDissolveMergedPool(pool));
            foot.addView(btnDissolve);

            subWrap.addView(foot);
            outer.addView(subWrap);
        }
        return outer;
    }

    private View makeExpandedPoolMemberRow(Context tc, MergedPoolStore.MergedAccountPool pool, Account m,
                                           long curId, long now, int textPrimary, int textMuted) {
        boolean isCur = m.id == curId;
        boolean cooled = MergedPoolStore.isInCooldown(pool, m.id, now);
        MergedPoolStore.PoolMemberStats st = pool.memberStats.get(String.valueOf(m.id));
        int uses = st != null ? st.dispatchCount : 0;

        LinearLayout row = new LinearLayout(tc);
        row.setOrientation(LinearLayout.VERTICAL);
        if (isCur) row.setBackground(ContextCompat.getDrawable(tc, R.drawable.bg_row_active));
        row.setPadding(dp(6), dp(6), dp(6), dp(6));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(4);
        row.setLayoutParams(rlp);

        LinearLayout topRow = new LinearLayout(tc);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        topRow.addView(makeTile(tc, m, dp(26), 12f));

        LinearLayout info = new LinearLayout(tc);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ilp.leftMargin = dp(7);
        ilp.rightMargin = dp(4);
        info.setLayoutParams(ilp);

        TextView tvName = new TextView(tc);
        tvName.setText(m.name);
        tvName.setTextColor(textPrimary);
        tvName.setTextSize(12f);
        tvName.setTypeface(null, isCur ? Typeface.BOLD : Typeface.NORMAL);
        tvName.setMaxLines(1);
        tvName.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(tvName);

        int tier = MergedPoolStore.classifyMemberTier(pool, m.id, now);
        String dot;
        if (pool.networkEnabled) {
            long hubId = MergedPoolStore.resolveHubAccountId(pool);
            if (m.id == hubId) {
                dot = "🔵 " + getString(R.string.pool_net_role_hub);
            } else if (st != null && MergedPoolStore.PEER_STATE_READY.equals(st.networkPeerState)) {
                dot = "🟢 " + getString(R.string.pool_net_state_ready);
            } else if (st != null && MergedPoolStore.PEER_STATE_FAILED.equals(st.networkPeerState)) {
                dot = "🔴 " + getString(R.string.pool_net_state_failed_fmt,
                        formatNetworkError(st.networkError));
            } else {
                dot = "⚪ " + getString(R.string.pool_net_state_pending);
            }
        } else {
            dot = tier == MergedPoolStore.TIER_EXHAUSTED ? ("🔴 " + getString(R.string.pool_member_cool))
                    : (tier == MergedPoolStore.TIER_BALANCE_ONLY ? ("🟡 " + (isCur ? getString(R.string.pool_member_active) : getString(R.string.pool_member_idle)))
                    : (isCur ? ("🔵 " + getString(R.string.pool_member_active)) : ("🟢 " + getString(R.string.pool_member_idle))));
        }
        AccountProfileSyncHelper.DrawerQuotaState memberQs = resolveDrawerQuotaState(m, st, now);
        boolean showQuotaBar = m.logged || memberQs.weeklyKnown || !memberQs.extraQuotaB.isEmpty();
        String metaText = (showQuotaBar || pool.networkEnabled) ? dot : (dot + " · " + getString(R.string.pool_member_uses_fmt, uses));
        TextView tvMeta = new TextView(tc);
        tvMeta.setText(metaText);
        tvMeta.setTextColor(tier == MergedPoolStore.TIER_EXHAUSTED ? 0xFFF87171
                : (tier == MergedPoolStore.TIER_BALANCE_ONLY ? 0xFFF59E0B : textMuted));
        tvMeta.setTextSize(10f);
        tvMeta.setMaxLines(1);
        tvMeta.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(tvMeta);
        topRow.addView(info);

        if (cooled) {
            TextView btnUncool = new TextView(tc);
            btnUncool.setText(R.string.pool_btn_clear_cool);
            btnUncool.setTextColor(0xFFFFFFFF);
            btnUncool.setTextSize(9.5f);
            btnUncool.setTypeface(null, Typeface.BOLD);
            btnUncool.setBackground(makePillDrawable(0xFFD97706, 6));
            btnUncool.setPadding(dp(6), dp(3), dp(6), dp(3));
            btnUncool.setOnClickListener(v -> {
                mergedPools.clearMemberCooldown(pool.id, m.id);
                renderAccounts();
                refreshMergedPoolBar();
                MergedPoolStore.MergedAccountPool fp = mergedPools.getPool(pool.id);
                if (fp != null && currentWebView != null) syncQuotaGuardForWebView(currentWebView, fp, store.getCurrentId());
                toast(getString(R.string.toast_pool_cool_cleared_fmt, m.name));
            });
            topRow.addView(btnUncool);
        }

        int colorIcon = ContextCompat.getColor(tc, R.color.icon_primary);
        topRow.addView(makeIconBtn(tc, R.drawable.ic_settings, colorIcon, R.drawable.bg_rail_btn,
                getString(R.string.cd_config), v -> openConfig(m.id)));
        row.addView(topRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (showQuotaBar) {
            row.addView(buildDrawerQuotaBar(tc, memberQs, true));
        }

        row.setOnClickListener(v -> {
            mergedPools.setActivePoolId(pool.id);
            mergedPools.setPoolActiveMember(pool.id, m.id);
            switchTo(m.id, false);
        });
        return row;
    }

    private void togglePoolExpanded(String poolId) {
        if (!expandedPoolIds.add(poolId)) expandedPoolIds.remove(poolId);
        renderAccounts();
    }

    private void activateMergedPool(String poolId) {
        if (mergedPools == null) return;
        MergedPoolStore.MergedAccountPool pool = mergedPools.getPool(poolId);
        if (pool == null || pool.memberAccountIds.isEmpty()) return;
        mergedPools.setActivePoolId(pool.id);
        long hubId = MergedPoolStore.resolveHubAccountId(pool);
        long targetId = hubId > 0L ? hubId
                : (pool.memberAccountIds.contains(pool.activeAccountId)
                ? pool.activeAccountId : pool.memberAccountIds.get(0));
        mergedPools.setPoolActiveMember(pool.id, targetId);
        if (store.getCurrentId() != targetId || currentWebView == null) {
            switchTo(targetId, false);
        } else {
            refreshMergedPoolBar();
            if (drawerLayout != null && drawerLayout.isDrawerOpen(drawerContent)) {
                drawerLayout.closeDrawer(drawerContent);
            }
            if (pool.networkEnabled) {
                warmUpNetworkPoolMembers(pool);
            }
        }
    }

    private void refreshMergedPoolBar() {
        if (mergedPoolBar == null) return;
        MergedPoolStore.MergedAccountPool pool = getCurrentMergedPool();
        if (pool == null || currentWebView == null) {
            mergedPoolBar.setVisibility(View.GONE);
            if (mergedQuotaBanner != null) mergedQuotaBanner.setVisibility(View.GONE);
            return;
        }
        long curId = store.getCurrentId();
        Account acct = store.findById(curId);
        long now = System.currentTimeMillis();
        int healthy = mergedPools.countHealthyMembers(pool, now);
        mergedPoolBar.setVisibility(View.VISIBLE);
        if (poolBarTitle != null) poolBarTitle.setText(pool.name);
        if (btnPoolActiveMember != null) {
            String rawName = acct != null ? acct.name : ("Muse " + curId);
            String acctName = rawName;
            if (pool.networkEnabled) {
                long hubId = MergedPoolStore.resolveHubAccountId(pool);
                acctName = (curId == hubId
                        ? (isEffectiveChinese() ? "主号 " : "Hub ")
                        : (isEffectiveChinese() ? "子号 " : "Worker ")) + rawName;
            }
            MergedPoolStore.PoolMemberStats curSt = pool.memberStats.get(String.valueOf(curId));
            boolean weeklyKnown = (curSt != null && curSt.weeklyPercentUsed >= 0)
                    || (acct != null && acct.weeklyPercentUsed >= 0);
            boolean weeklyExhausted = curSt != null && MergedPoolStore.isWeeklyExhausted(curSt, now);
            int weeklyRemainPct = 0;
            if (curSt != null && curSt.weeklyPercentUsed >= 0) {
                weeklyRemainPct = Math.max(0, 100 - MergedPoolStore.effectiveWeeklyPercent(curSt, now));
            } else if (acct != null && acct.weeklyPercentUsed >= 0) {
                int eff = (acct.weeklyResetAtMs > 0L && now >= acct.weeklyResetAtMs) ? 0 : acct.weeklyPercentUsed;
                weeklyRemainPct = Math.max(0, 100 - eff);
            }
            String topupLabel = (curSt != null && curSt.topupLabel != null && !curSt.topupLabel.isEmpty())
                    ? curSt.topupLabel : (acct != null ? acct.topupLabel : "");
            long topupBal = (curSt != null && curSt.topupBalance >= 0L)
                    ? curSt.topupBalance : (acct != null ? acct.topupBalance : -1L);
            String extraB = AccountProfileSyncHelper.formatExtraQuotaB(topupLabel, topupBal);
            String formatted = AccountProfileSyncHelper.formatPoolBarMemberLabel(
                    acctName, weeklyRemainPct, extraB, weeklyKnown, weeklyExhausted, isEffectiveChinese());
            if (formatted != null) {
                btnPoolActiveMember.setText(formatted);
            } else {
                btnPoolActiveMember.setText(getString(R.string.pool_bar_active_fmt,
                        acctName, healthy, pool.memberAccountIds.size()));
            }
        }
        if (mergedQuotaBanner != null && (!pool.id.equals(activeQuotaPoolId) || activeQuotaAccountId != curId)) {
            mergedQuotaBanner.setVisibility(View.GONE);
        }
    }

    private Map<Long, String> buildPoolAccountNameMap(MergedPoolStore.MergedAccountPool pool) {
        Map<Long, String> names = new HashMap<>();
        if (pool == null || store == null) return names;
        for (Long id : pool.memberAccountIds) {
            if (id == null) continue;
            Account a = store.findById(id);
            names.put(id, a != null ? a.name : ("Muse " + id));
        }
        for (MergedPoolStore.MergedPoolThread t : pool.threads) {
            if (t == null || names.containsKey(t.accountId)) continue;
            Account a = store.findById(t.accountId);
            if (a != null) names.put(t.accountId, a.name);
            else if (t.accountNameSnapshot != null && !t.accountNameSnapshot.isEmpty()) {
                names.put(t.accountId, t.accountNameSnapshot);
            } else {
                names.put(t.accountId, "Muse " + t.accountId);
            }
        }
        return names;
    }

    private Map<Long, Boolean> buildPoolMemberLoggedMap(MergedPoolStore.MergedAccountPool pool) {
        Map<Long, Boolean> loggedMap = new HashMap<>();
        if (pool == null || store == null) return loggedMap;
        for (Long id : pool.memberAccountIds) {
            if (id == null) continue;
            Account a = store.findById(id);
            if (a != null) loggedMap.put(id, a.logged);
        }
        return loggedMap;
    }

    private int countPoolUnavailableThreads(MergedPoolStore.MergedAccountPool pool) {
        if (pool == null || pool.threads.isEmpty()) return 0;
        Set<Long> memberSet = new HashSet<>(pool.memberAccountIds);
        Map<Long, Boolean> loggedMap = buildPoolMemberLoggedMap(pool);
        int count = 0;
        for (MergedPoolStore.MergedPoolThread t : pool.threads) {
            if (t == null) continue;
            if (t.chatUrl != null && t.chatUrl.toLowerCase(Locale.ROOT).endsWith("/thread/new")) continue;
            if (!MergedPoolBridgeHelper.resolveEffectiveUnavailableReason(t, memberSet, loggedMap).isEmpty()) {
                count++;
            }
        }
        return count;
    }

    private void injectPoolHistoryIntoWebView(WebView wv, MergedPoolStore.MergedAccountPool pool) {
        if (wv == null || pool == null || pool.networkEnabled) return;
        Set<Long> memberSet = new HashSet<>(pool.memberAccountIds);
        wv.evaluateJavascript(MergedPoolBridgeHelper.buildInjectMergedHistoryScript(
                pool.name, pool.threads, wv.getUrl(),
                buildPoolAccountNameMap(pool), memberSet, buildPoolMemberLoggedMap(pool),
                isEffectiveChinese()), null);
    }

    private void syncCurrentWebViewPoolHistory() {
        if (currentWebView == null || mergedPools == null || store == null) return;
        MergedPoolStore.MergedAccountPool pool = getCurrentMergedPool();
        if (pool != null) injectPoolHistoryIntoWebView(currentWebView, pool);
    }

    private String resolveAccountName(long accountId) {
        Account a = store != null ? store.findById(accountId) : null;
        return a != null ? a.name : "";
    }

    private boolean hasHealthyBackupMember(MergedPoolStore.MergedAccountPool pool, long excludeAccountId, long nowMs) {
        if (pool == null) return false;
        for (Long id : pool.memberAccountIds) {
            if (id != null && id != excludeAccountId && !MergedPoolStore.isInCooldown(pool, id, nowMs)) {
                return true;
            }
        }
        return false;
    }

    private WebView prepareOffscreenPoolWebView(Account targetAcct) {
        if (targetAcct == null) return null;
        Account curAcct = store.findById(store.getCurrentId());
        String curProxy = curAcct != null ? curAcct.currentProxy() : "";
        String tgtProxy = targetAcct.currentProxy();
        if (!tgtProxy.equals(curProxy)) {
            applyProxyForAccount(targetAcct.id, tgtProxy);
        }
        WebView targetWv = getOrCreateWebView(targetAcct);
        if (targetWv == null) {
            if (!tgtProxy.equals(curProxy) && curAcct != null) {
                ProxyHelper.applyForAccount(curAcct.id, curProxy);
            }
            return null;
        }
        if (targetWv != currentWebView) {
            targetWv.setVisibility(View.INVISIBLE);
            if (currentWebView != null) {
                currentWebView.setVisibility(View.VISIBLE);
                currentWebView.bringToFront();
            }
        }
        targetWv.onResume();
        targetWv.evaluateJavascript(MergedPoolBridgeHelper.buildSetPausedScript(false), null);
        return targetWv;
    }

    private void syncQuotaGuardForWebView(WebView wv, MergedPoolStore.MergedAccountPool pool, long accountId) {
        if (wv == null || pool == null || mergedPools == null) return;
        if (pool.networkEnabled) {
            wv.evaluateJavascript(MergedPoolBridgeHelper.buildSetQuotaGuardScript("allow"), null);
            return;
        }
        MergedPoolStore.QuotaDecision dec = mergedPools.evaluateQuotaAction(pool.id, accountId, System.currentTimeMillis());
        String mode = "allow";
        if (MergedPoolStore.QUOTA_ACTION_SILENT_SWITCH_WEEKLY.equals(dec.action)) {
            mode = pool.autoHandoffOnQuota ? "switch_weekly" : "allow";
        } else if (MergedPoolStore.QUOTA_ACTION_CONFIRM_BALANCE.equals(dec.action)) {
            mode = "confirm_balance";
        } else if (MergedPoolStore.QUOTA_ACTION_SILENT_SWITCH_BALANCE.equals(dec.action)) {
            mode = pool.autoHandoffOnQuota ? "switch_balance" : "allow";
        } else if (MergedPoolStore.QUOTA_ACTION_ALL_EXHAUSTED.equals(dec.action)) {
            mode = "exhausted";
        }
        wv.evaluateJavascript(MergedPoolBridgeHelper.buildSetQuotaGuardScript(mode), null);
    }

    private void probeOtherWarmMembersQuota(MergedPoolStore.MergedAccountPool pool, long excludeAccountId) {
        if (pool == null) return;
        long now = System.currentTimeMillis();
        for (Long mid : pool.memberAccountIds) {
            if (mid == null || mid == excludeAccountId) continue;
            WebView otherWv = webViews.get(mid);
            if (otherWv == null || !Boolean.TRUE.equals(webLoaded.get((int) mid.longValue()))) continue;
            MergedPoolStore.PoolMemberStats st = pool.memberStats.get(String.valueOf(mid));
            if (st != null && st.quotaCheckedAtMs > 0L && (now - st.quotaCheckedAtMs) < 60_000L) continue;
            otherWv.evaluateJavascript(MergedPoolBridgeHelper.buildProbeQuotaScript(true), null);
        }
    }

    private void switchMergedPoolToMemberSilently(String poolId, long targetAccountId, boolean openNewThread) {
        if (mergedPools == null || targetAccountId <= 0L || store.getCurrentId() == targetAccountId) return;
        Account targetAcct = store.findById(targetAccountId);
        if (targetAcct == null) return;
        mergedPools.setActivePoolId(poolId);
        mergedPools.setPoolActiveMember(poolId, targetAccountId);
        String targetUrl = openNewThread ? MergedPoolBridgeHelper.NEW_THREAD_URL : null;
        WebView targetWv = prepareOffscreenPoolWebView(targetAcct);
        if (targetWv == null) {
            switchTo(targetAccountId, false);
            if (targetUrl != null && currentWebView != null) currentWebView.loadUrl(targetUrl);
            renderAccounts();
            refreshMergedPoolBar();
            return;
        }
        if (targetUrl != null) {
            AtomicBoolean revealed = new AtomicBoolean(false);
            Runnable reveal = () -> {
                if (!revealed.compareAndSet(false, true) || isFinishing() || isDestroyed()) return;
                pendingPreloadReveals.remove(targetAccountId);
                switchTo(targetAccountId, false);
                renderAccounts();
                refreshMergedPoolBar();
            };
            pendingPreloadReveals.put(targetAccountId, reveal);
            targetWv.loadUrl(targetUrl);
            mainHandler.postDelayed(reveal, 3800L);
        } else {
            switchTo(targetAccountId, false);
            renderAccounts();
            refreshMergedPoolBar();
        }
    }

    private void syncWebViewPoolBridge(WebView wv, long accountId) {
        syncWebViewPoolBridge(wv, accountId, false);
    }

    private void syncWebViewPoolBridge(WebView wv, long accountId, boolean forceQuota) {
        if (wv == null || mergedPools == null) return;
        String url = wv.getUrl();
        // 空白页 / 非 muse.ai / 登录页不启动额度探测，也不占发现租约
        if (url == null || url.isEmpty() || "about:blank".equals(url)
                || !MuseUrlHelper.isMusePage(url) || MuseUrlHelper.isAuthOrLoginPage(url)) return;
        MergedPoolStore.MergedAccountPool pool = mergedPools.findPoolForAccount(accountId);
        QuotaGrant grant = quotaGrantFor(accountId);
        if (pool == null) {
            wv.evaluateJavascript(MergedPoolBridgeHelper.buildStopScript(), null);
            // 非池账号也探测免费额度，底部栏显示剩余百分比。
            // 延后 4 秒再探：种子已持久化时只是一次 POST，但不与首载/切号抢带宽；
            // 旁听探针立即装（只劫持不发请求）。
            wv.evaluateJavascript(MergedPoolBridgeHelper.buildUsageProbeScript(accountId), null);
            final WebView quotaWv = wv;
            final String quotaSeed = grant.seed;
            final boolean quotaAllowScan = grant.allowScan;
            mainHandler.postDelayed(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (webViews.get(accountId) != quotaWv) return;
                String u = quotaWv.getUrl();
                if (u == null || !MuseUrlHelper.isMusePage(u)) return;
                quotaWv.evaluateJavascript(
                        MergedPoolBridgeHelper.buildStandaloneQuotaProbeScript(
                                accountId, quotaSeed, quotaAllowScan, forceQuota), null);
                quotaWv.evaluateJavascript(
                        MergedPoolBridgeHelper.buildRefreshUsageScript(true), null);
            }, 4000L);
            return;
        }
        if (store != null) {
            String cachedAct = store.getSubscriptionActionId();
            if (!cachedAct.isEmpty()) {
                wv.evaluateJavascript("if(!window.__museSubActionId)window.__museSubActionId='" + cachedAct + "';", null);
            }
        }
        wv.evaluateJavascript(MergedPoolBridgeHelper.buildStartBridgeScript(
                pool.id, pool.name, accountId, grant.seed, grant.allowScan, pool.networkEnabled), null);
        wv.evaluateJavascript(MergedPoolBridgeHelper.buildUsageProbeScript(accountId), null);
        wv.evaluateJavascript(MergedPoolBridgeHelper.buildRefreshUsageScript(true), null);
        syncQuotaGuardForWebView(wv, pool, accountId);
        if (!pool.networkEnabled && !pool.threads.isEmpty()) {
            injectPoolHistoryIntoWebView(wv, pool);
        }
    }

    private void onWebViewPoolUrlChanged(long accountId, String url) {
        if (mergedPools == null || url == null || !MuseUrlHelper.isMusePage(url)) return;
        MergedPoolStore.MergedAccountPool pool = mergedPools.findPoolForAccount(accountId);
        if (pool == null) return;
        mergedPools.upsertThread(pool.id, accountId, resolveAccountName(accountId), url, null, 0L, null, null, System.currentTimeMillis());
    }

    private void onWebViewPoolPageFinished(WebView view, long accountId, String url) {
        if (mergedPools == null || view == null) return;
        MergedPoolStore.MergedAccountPool pool = mergedPools.findPoolForAccount(accountId);
        if (pool == null) {
            syncWebViewPoolBridge(view, accountId);
            return;
        }
        syncWebViewPoolBridge(view, accountId);
        mergedPools.upsertThread(pool.id, accountId, resolveAccountName(accountId), url, null, 0L, null, null, System.currentTimeMillis());
        if (url != null && url.contains("/thread/")) {
            PendingPoolStitch pending = pendingPoolStitches.get(accountId);
            if (pending != null) {
                deliverPendingPoolStitchToWebView(view, accountId, pending);
            } else {
                Runnable preloadReveal = pendingPreloadReveals.remove(accountId);
                if (preloadReveal != null) {
                    mainHandler.postDelayed(() -> {
                        if (!isFinishing() && !isDestroyed()) preloadReveal.run();
                    }, 160L);
                }
            }
        }
    }


    private void handlePoolBridgeEvent(long accountId, MergedPoolBridgeHelper.ParsedPoolEvent ev) {
        if (isFinishing() || isDestroyed()) return;
        if ("QUOTA_DIAG".equals(ev.type)) {
            AppLog.log("Quota", "diag id=" + accountId + " " + ev.detail);
            return;
        }
        if (ev.type.startsWith("QUOTA_ACTION_")) {
            handleQuotaActionEvent(accountId, ev);
            return;
        }
        if ("QUOTA_STATUS".equals(ev.type)
                && (mergedPools == null || mergedPools.findPoolForAccount(accountId) == null)) {
            saveStandaloneQuota(accountId, ev);
            return;
        }
        if (mergedPools == null) return;
        if ("HANDOFF_SNAPSHOT".equals(ev.type) && !ev.token.isEmpty()) {
            PoolHandoffWaiter waiter = pendingPoolHandoffs.remove(ev.token);
            if (waiter != null) waiter.onSnapshot(ev);
            return;
        }
        if (ev.type != null && ev.type.startsWith("NET_")) {
            if ("NET_RPC_DIAG".equals(ev.type)) {
                android.util.Log.i("MuseNetRpc", "diag acct=" + accountId + " detail=" + ev.detail);
            } else if ("NET_HUB_LIVE_PEERS".equals(ev.type)) {
                android.util.Log.i("MuseNetRpc", "live_peers acct=" + accountId + " detail=" + ev.detail);
                handleHubLivePeersCheck(accountId, ev);
            } else if ("NET_DISMISS_SHEET".equals(ev.type)) {
                dispatchTrustedWebViewBackdropTap(accountId);
            } else if ("NET_UNPAIR_DONE".equals(ev.type)) {
                android.util.Log.i("MuseNetRpc", "unpair acct=" + accountId + " detail=" + ev.detail);
                handleNetworkUnpairEvent(accountId, ev);
            } else {
                android.util.Log.i("MuseNetRpc", "prov acct=" + accountId + " type=" + ev.type + " detail=" + ev.detail);
                handleNetworkProvisionEvent(accountId, ev);
            }
            return;
        }
        MergedPoolStore.MergedAccountPool pool = mergedPools.findPoolForAccount(accountId);
        if (pool == null) return;

        if ("NEW_CHAT_REQUEST".equals(ev.type)) {
            if (!pool.networkEnabled) {
                startMergedPoolNewChat(pool.id);
            }
        } else if ("THREAD_TITLE".equals(ev.type) && !ev.url.isEmpty() && !ev.title.isEmpty()) {
            mergedPools.upsertThread(pool.id, accountId, resolveAccountName(accountId), ev.url, ev.title, 0L, null, null, System.currentTimeMillis());
            if (currentWebView != null) {
                MergedPoolStore.MergedAccountPool fresh = mergedPools.getPool(pool.id);
                if (fresh != null) injectPoolHistoryIntoWebView(currentWebView, fresh);
            }
        } else if ("HISTORY_SYNC".equals(ev.type)) {
            int changed = mergedPools.syncScrapedThreads(pool.id, accountId, resolveAccountName(accountId), ev.historyItems, System.currentTimeMillis());
            if (changed > 0 && currentWebView != null) {
                MergedPoolStore.MergedAccountPool fresh = mergedPools.getPool(pool.id);
                if (fresh != null) injectPoolHistoryIntoWebView(currentWebView, fresh);
            }
        } else if ("OPEN_THREAD".equals(ev.type) && ev.accountId > 0L && !ev.url.isEmpty()) {
            openMergedPoolThread(pool.id, ev.accountId, ev.url);
        } else if ("OPEN_UNAVAILABLE_THREAD".equals(ev.type)) {
            showUnavailablePoolThreadDialog(pool, ev.threadId, ev.accountId, ev.url, ev.title, ev.detail, ev.acct);
        } else if ("THREAD_UNAVAILABLE".equals(ev.type) && !ev.url.isEmpty()) {
            if (mergedPools.markThreadUnavailable(pool.id, accountId, ev.url,
                    MergedPoolStore.REASON_THREAD_MISSING, resolveAccountName(accountId), System.currentTimeMillis())) {
                renderAccounts();
                syncCurrentWebViewPoolHistory();
            }
        } else if ("QUOTA_STATUS".equals(ev.type)) {
            long now = System.currentTimeMillis();
            int remBefore = BottomAccountQuota.poolRemainingPercent(pool, now);
            mergedPools.updateMemberQuota(pool.id, accountId,
                    ev.weeklyPercentUsed, ev.weeklyQuotaStatus, ev.weeklyResetAtMs,
                    ev.topupBalance, ev.topupTotal, ev.usageLabel, ev.topupLabel, now);
            applyQuotaToAccount(accountId, ev.weeklyPercentUsed, ev.weeklyResetAtMs,
                    ev.topupBalance, ev.topupLabel);
            MergedPoolStore.MergedAccountPool fresh = mergedPools.getPool(pool.id);
            if (fresh == null) return;
            // 剩余% 无变化不刷新 UI（同值事件高频到达，是 Dock 闪烁源头之一）
            if (BottomAccountQuota.poolRemainingPercent(fresh, now) != remBefore) {
                renderAccounts();
                refreshMergedPoolBar();
            }
            WebView wv = webViews.get(accountId);
            if (wv != null) syncQuotaGuardForWebView(wv, fresh, accountId);
            if (store.getCurrentId() == accountId && !fresh.networkEnabled) {
                if (ev.weeklyPercentUsed >= 85) {
                    probeOtherWarmMembersQuota(fresh, accountId);
                }
                MergedPoolStore.QuotaDecision dec = mergedPools.evaluateQuotaAction(fresh.id, accountId, now);
                if (MergedPoolStore.QUOTA_ACTION_SILENT_SWITCH_WEEKLY.equals(dec.action)
                        && fresh.autoHandoffOnQuota && !poolHandoffBusy
                        && dec.recommendedAccountId > 0L && dec.recommendedAccountId != accountId) {
                    String curUrl = currentWebView != null ? currentWebView.getUrl() : "";
                    boolean onBlankNew = curUrl == null || curUrl.isEmpty()
                            || curUrl.endsWith("/thread/new")
                            || curUrl.matches("^https?://[^/]+/?$");
                    if (onBlankNew && (now - lastAutoHandoffAtMs) >= 8_000L) {
                        lastAutoHandoffAtMs = now;
                        switchMergedPoolToMemberSilently(fresh.id, dec.recommendedAccountId, curUrl != null && curUrl.endsWith("/thread/new"));
                    }
                } else if (MergedPoolStore.QUOTA_ACTION_CONFIRM_BALANCE.equals(dec.action)) {
                    showPoolBalanceWarningBanner(fresh, accountId);
                } else if (MergedPoolStore.QUOTA_ACTION_OK.equals(dec.action) && activeQuotaBalanceConfirmMode) {
                    activeQuotaPoolId = null;
                    activeQuotaBalanceConfirmMode = false;
                    if (mergedQuotaBanner != null) mergedQuotaBanner.setVisibility(View.GONE);
                }
            }
        } else if ("PRE_SEND_GUARD".equals(ev.type) || "QUOTA_DETECTED".equals(ev.type)) {
            handlePoolQuotaOrPreSend(pool, accountId, ev);
        }
    }

    private void handlePoolQuotaOrPreSend(MergedPoolStore.MergedAccountPool pool, long accountId,
                                          MergedPoolBridgeHelper.ParsedPoolEvent ev) {
        if (pool == null || mergedPools == null || pool.networkEnabled) return;
        long now = System.currentTimeMillis();
        boolean isPreSend = "PRE_SEND_GUARD".equals(ev.type);
        if (!isPreSend) {
            // 实时命中 out_of_credits / 429 / 402：若当前账号此前仍被视为周额可用，则立即标为本轮额度受限
            MergedPoolStore.PoolMemberStats curSt = pool.memberStats.get(String.valueOf(accountId));
            int prevTier = MergedPoolStore.classifyMemberTier(pool, accountId, now);
            if (prevTier <= MergedPoolStore.TIER_WEEKLY_UNKNOWN) {
                mergedPools.updateMemberQuota(pool.id, accountId, 100, "EXHAUSTED",
                        curSt != null ? curSt.weeklyResetAtMs : 0L,
                        curSt != null ? curSt.topupBalance : 0L,
                        curSt != null ? curSt.topupTotal : -1L,
                        curSt != null ? curSt.usageLabel : "",
                        curSt != null ? curSt.topupLabel : "", now);
            }
        }
        MergedPoolStore.MergedAccountPool fresh = mergedPools.getPool(pool.id);
        if (fresh == null) return;
        if (currentWebView != null && store.getCurrentId() == accountId) {
            syncQuotaGuardForWebView(currentWebView, fresh, accountId);
        }
        probeOtherWarmMembersQuota(fresh, accountId);
        MergedPoolStore.QuotaDecision dec = mergedPools.evaluateQuotaAction(fresh.id, accountId, now);

        if ((MergedPoolStore.QUOTA_ACTION_SILENT_SWITCH_WEEKLY.equals(dec.action)
                || MergedPoolStore.QUOTA_ACTION_SILENT_SWITCH_BALANCE.equals(dec.action))
                && fresh.autoHandoffOnQuota
                && !poolHandoffBusy
                && store.getCurrentId() == accountId
                && (now - lastAutoHandoffAtMs) >= 12_000L
                && dec.recommendedAccountId > 0L && dec.recommendedAccountId != accountId) {
            lastAutoHandoffAtMs = now;
            String reason = MergedPoolStore.QUOTA_ACTION_SILENT_SWITCH_WEEKLY.equals(dec.action)
                    ? "auto_weekly" : "auto_balance";
            performMergedPoolHandoff(fresh.id, true, reason, true, ev.userDraft);
            return;
        }

        if (MergedPoolStore.QUOTA_ACTION_CONFIRM_BALANCE.equals(dec.action) && store.getCurrentId() == accountId) {
            showBalanceConsumptionConfirmDialog(fresh, accountId, dec, ev.userDraft, isPreSend, null);
            return;
        }

        if (MergedPoolStore.QUOTA_ACTION_ALL_EXHAUSTED.equals(dec.action)) {
            showPoolQuotaBanner(fresh, accountId, getString(R.string.pool_all_exhausted_banner));
            return;
        }

        // 若因状态尚未同步导致 dec 仍为 OK，但实际收到了 QUOTA_DETECTED 且有其他健康/周额备份号，同样自动无感切换
        if (!isPreSend && fresh.autoHandoffOnQuota && !poolHandoffBusy
                && store.getCurrentId() == accountId
                && (now - lastAutoHandoffAtMs) >= 12_000L
                && hasHealthyBackupMember(fresh, accountId, now)) {
            lastAutoHandoffAtMs = now;
            performMergedPoolHandoff(fresh.id, true, "auto_quota", true, ev.userDraft);
        } else if (!isPreSend) {
            showPoolQuotaBanner(fresh, accountId, ev.detail);
        }
    }

    private void showPoolBalanceWarningBanner(MergedPoolStore.MergedAccountPool pool, long accountId) {
        if (store.getCurrentId() != accountId || mergedQuotaBanner == null) return;
        activeQuotaPoolId = pool.id;
        activeQuotaAccountId = accountId;
        activeQuotaBalanceConfirmMode = true;
        if (poolQuotaText != null) poolQuotaText.setText(R.string.pool_balance_banner_text);
        if (btnPoolQuotaAction != null) {
            btnPoolQuotaAction.setText(R.string.pool_balance_banner_action);
            setViewEnabledVisual(btnPoolQuotaAction, true);
        }
        mergedQuotaBanner.setVisibility(View.VISIBLE);
    }

    private void showBalanceConsumptionConfirmDialog(MergedPoolStore.MergedAccountPool pool, long accountId,
                                                     MergedPoolStore.QuotaDecision dec, String draftText,
                                                     boolean resumeSendOnConfirm, Runnable onApprovedOverride) {
        if (poolBalanceDialogShowing || isFinishing() || isDestroyed() || mergedPools == null) return;
        poolBalanceDialogShowing = true;
        long now = System.currentTimeMillis();
        StringBuilder details = new StringBuilder();
        for (Long mid : pool.memberAccountIds) {
            Account a = store.findById(mid);
            String name = a != null ? a.name : ("Muse " + mid);
            MergedPoolStore.PoolMemberStats st = pool.memberStats.get(String.valueOf(mid));
            details.append("• ").append(name).append("：");
            details.append(getString(R.string.pool_member_weekly_done));
            if (st != null && st.topupBalance > 0L) {
                if (st.topupLabel != null && !st.topupLabel.isEmpty()) {
                    details.append(" · ").append(st.topupLabel);
                } else {
                    details.append(" · ").append(getString(R.string.pool_member_has_balance));
                }
            }
            details.append("\n");
        }
        String body = getString(R.string.pool_balance_dialog_body_fmt, pool.name, details.toString().trim());
        new AlertDialog.Builder(this)
                .setTitle(R.string.pool_balance_dialog_title)
                .setMessage(body)
                .setPositiveButton(R.string.pool_balance_dialog_confirm, (dlg, which) -> {
                    poolBalanceDialogShowing = false;
                    mergedPools.approveBalanceConsumption(pool.id, System.currentTimeMillis());
                    activeQuotaPoolId = null;
                    activeQuotaBalanceConfirmMode = false;
                    if (mergedQuotaBanner != null) mergedQuotaBanner.setVisibility(View.GONE);
                    MergedPoolStore.MergedAccountPool updated = mergedPools.getPool(pool.id);
                    renderAccounts();
                    refreshMergedPoolBar();
                    toast(getString(R.string.toast_pool_balance_approved));
                    if (onApprovedOverride != null) {
                        onApprovedOverride.run();
                        return;
                    }
                    if (updated == null) return;
                    if (dec != null && dec.recommendedAccountId > 0L && dec.recommendedAccountId != accountId) {
                        performMergedPoolHandoff(updated.id, false, "balance_mode", resumeSendOnConfirm, draftText);
                    } else if (currentWebView != null && store.getCurrentId() == accountId) {
                        syncQuotaGuardForWebView(currentWebView, updated, accountId);
                        if (resumeSendOnConfirm) {
                            mainHandler.postDelayed(() -> {
                                if (currentWebView != null && store.getCurrentId() == accountId) {
                                    currentWebView.evaluateJavascript(MergedPoolBridgeHelper.buildTriggerSendScript(), null);
                                }
                            }, 160L);
                        }
                    }
                })
                .setNegativeButton(R.string.pool_balance_dialog_cancel, (dlg, which) -> {
                    poolBalanceDialogShowing = false;
                    showPoolBalanceWarningBanner(pool, accountId);
                })
                .setOnCancelListener(d -> poolBalanceDialogShowing = false)
                .show();
    }

    private void showPoolQuotaBanner(MergedPoolStore.MergedAccountPool pool, long accountId, String detail) {
        if (store.getCurrentId() != accountId || mergedQuotaBanner == null) return;
        activeQuotaPoolId = pool.id;
        activeQuotaAccountId = accountId;
        activeQuotaBalanceConfirmMode = false;
        Account cur = store.findById(accountId);
        String curName = cur != null ? cur.name : ("Muse " + accountId);
        long now = System.currentTimeMillis();
        long nextId = 0L;
        for (Long id : pool.memberAccountIds) {
            if (id != accountId && !MergedPoolStore.isInCooldown(pool, id, now)) {
                nextId = id;
                break;
            }
        }
        if (nextId == 0L) {
            for (Long id : pool.memberAccountIds) {
                if (id != accountId) {
                    nextId = id;
                    break;
                }
            }
        }
        Account next = nextId > 0L ? store.findById(nextId) : null;
        String nextName = next != null ? next.name : (nextId > 0L ? ("Muse " + nextId) : "-");
        if (poolQuotaText != null) {
            poolQuotaText.setText(getString(R.string.pool_quota_banner_fmt, curName,
                    detail == null || detail.trim().isEmpty() ? "Quota" : detail.trim()));
        }
        if (btnPoolQuotaAction != null) {
            btnPoolQuotaAction.setText(getString(R.string.pool_quota_banner_action, nextName));
            setViewEnabledVisual(btnPoolQuotaAction, nextId > 0L);
        }
        mergedQuotaBanner.setVisibility(View.VISIBLE);
    }

    private void startMergedPoolNewChat(String poolId) {
        if (mergedPools == null) return;
        MergedPoolStore.MergedAccountPool prePool = mergedPools.getPool(poolId);
        if (prePool != null && prePool.networkEnabled) {
            long hubId = MergedPoolStore.resolveHubAccountId(prePool);
            if (hubId > 0L) {
                mergedPools.setActivePoolId(prePool.id);
                mergedPools.setPoolActiveMember(prePool.id, hubId);
                if (store.getCurrentId() != hubId || currentWebView == null) {
                    switchTo(hubId, false);
                }
                if (currentWebView != null) {
                    currentWebView.loadUrl(MergedPoolBridgeHelper.NEW_THREAD_URL);
                }
                renderAccounts();
                refreshMergedPoolBar();
            }
            return;
        }
        long now = System.currentTimeMillis();
        if (prePool != null
                && MergedPoolStore.areAllWeeklyQuotasExhausted(prePool, now)
                && MergedPoolStore.countBalanceAvailableMembers(prePool, now) > 0
                && !MergedPoolStore.isBalanceApproved(prePool, now)) {
            MergedPoolStore.QuotaDecision dec = mergedPools.evaluateQuotaAction(poolId, store.getCurrentId(), now);
            showBalanceConsumptionConfirmDialog(prePool, store.getCurrentId(), dec, "", false,
                    () -> startMergedPoolNewChat(poolId));
            return;
        }
        try {
            MergedPoolStore.PoolRouteResult route = mergedPools.pickAccountForNewChat(poolId, null, now);
            activeQuotaPoolId = null;
            activeQuotaBalanceConfirmMode = false;
            if (mergedQuotaBanner != null) mergedQuotaBanner.setVisibility(View.GONE);
            Account a = store.findById(route.accountId);
            String name = a != null ? a.name : ("Muse " + route.accountId);
            String msg = route.allInCooldown
                    ? getString(R.string.toast_pool_new_chat_all_cool_fmt, name)
                    : getString(R.string.toast_pool_new_chat_fmt, name);

            if (store.getCurrentId() == route.accountId || a == null) {
                switchTo(route.accountId, false);
                if (currentWebView != null) {
                    currentWebView.loadUrl(MergedPoolBridgeHelper.NEW_THREAD_URL);
                }
                renderAccounts();
                refreshMergedPoolBar();
                toast(msg);
                return;
            }

            // 双缓冲无感切换：后台隐藏加载 /thread/new，就绪后单帧原子切换，杜绝黑屏/白屏闪烁
            WebView targetWv = prepareOffscreenPoolWebView(a);
            if (targetWv == null) {
                switchTo(route.accountId, false);
                if (currentWebView != null) currentWebView.loadUrl(MergedPoolBridgeHelper.NEW_THREAD_URL);
                renderAccounts();
                refreshMergedPoolBar();
                toast(msg);
                return;
            }
            AtomicBoolean revealed = new AtomicBoolean(false);
            Runnable reveal = () -> {
                if (!revealed.compareAndSet(false, true) || isFinishing() || isDestroyed()) return;
                pendingPreloadReveals.remove(route.accountId);
                switchTo(route.accountId, false);
                renderAccounts();
                refreshMergedPoolBar();
                toast(msg);
            };
            pendingPreloadReveals.put(route.accountId, reveal);
            targetWv.loadUrl(MergedPoolBridgeHelper.NEW_THREAD_URL);
            mainHandler.postDelayed(reveal, 3800L);
        } catch (Exception ex) {
            toast(getString(R.string.toast_pool_error_fmt, ex.getMessage()));
        }
    }

    private void openMergedPoolThread(String poolId, long accountId, String url) {
        if (mergedPools == null) return;
        mergedPools.setActivePoolId(poolId);
        mergedPools.setPoolActiveMember(poolId, accountId);
        String normTarget = url == null ? "" : url.replaceAll("/+$", "");
        if (store.getCurrentId() == accountId) {
            if (currentWebView != null && !normTarget.isEmpty()) {
                String curUrl = currentWebView.getUrl();
                if (curUrl == null || !curUrl.replaceAll("/+$", "").equalsIgnoreCase(normTarget)) {
                    currentWebView.loadUrl(url);
                }
            }
            renderAccounts();
            refreshMergedPoolBar();
            return;
        }
        Account targetAcct = store.findById(accountId);
        WebView existingWv = webViews.get(accountId);
        String existingUrl = existingWv != null ? existingWv.getUrl() : null;
        boolean alreadyAtUrl = existingWv != null && Boolean.TRUE.equals(webLoaded.get((int) accountId))
                && existingUrl != null && !normTarget.isEmpty()
                && existingUrl.replaceAll("/+$", "").equalsIgnoreCase(normTarget);
        if (alreadyAtUrl || targetAcct == null || normTarget.isEmpty()) {
            switchTo(accountId, false);
            if (currentWebView != null && !normTarget.isEmpty()) {
                String curUrl = currentWebView.getUrl();
                if (curUrl == null || !curUrl.replaceAll("/+$", "").equalsIgnoreCase(normTarget)) {
                    currentWebView.loadUrl(url);
                }
            }
            renderAccounts();
            refreshMergedPoolBar();
            return;
        }
        WebView targetWv = prepareOffscreenPoolWebView(targetAcct);
        if (targetWv == null) {
            switchTo(accountId, false);
            if (currentWebView != null) currentWebView.loadUrl(url);
            renderAccounts();
            refreshMergedPoolBar();
            return;
        }
        AtomicBoolean revealed = new AtomicBoolean(false);
        Runnable reveal = () -> {
            if (!revealed.compareAndSet(false, true) || isFinishing() || isDestroyed()) return;
            pendingPreloadReveals.remove(accountId);
            switchTo(accountId, false);
            renderAccounts();
            refreshMergedPoolBar();
        };
        pendingPreloadReveals.put(accountId, reveal);
        targetWv.loadUrl(url);
        mainHandler.postDelayed(reveal, 3800L);
    }

    private void performMergedPoolHandoff(String poolId, boolean markFromCooldown, String reason) {
        performMergedPoolHandoff(poolId, markFromCooldown, reason, false, null);
    }

    private void performMergedPoolHandoff(String poolId, boolean markFromCooldown, String reason, boolean autoSend) {
        performMergedPoolHandoff(poolId, markFromCooldown, reason, autoSend, null);
    }

    private void performMergedPoolHandoff(String poolId, boolean markFromCooldown, String reason, boolean autoSend, String overrideDraft) {
        if (mergedPools == null || poolHandoffBusy) return;
        MergedPoolStore.MergedAccountPool pool = mergedPools.getPool(poolId);
        if (pool == null) return;
        if (pool.memberAccountIds.size() < 2) {
            toast(getString(R.string.toast_pool_no_backup));
            return;
        }
        poolHandoffBusy = true;
        long fromId = store.getCurrentId();
        Account fromAcct = store.findById(fromId);
        String fromName = fromAcct != null ? fromAcct.name : ("Muse " + fromId);
        if (!autoSend) {
            toast(getString(R.string.toast_pool_handoff_started));
        }

        final String streamToken = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        StreamedHandoffSession createdSession = null;
        try {
            createdSession = new StreamedHandoffSession(mergedPools.createHandoffWorkDir(pool.id));
            activeMediaStreams.put(streamToken, createdSession);
        } catch (IOException ignored) {
        }
        final StreamedHandoffSession mediaSession = createdSession;

        final AtomicBoolean finished = new AtomicBoolean(false);
        PoolHandoffWaiter finishHandoff = ev -> {
            if (!finished.compareAndSet(false, true)) return;
            activeMediaStreams.remove(streamToken);
            boolean chinese = isEffectiveChinese();
            downloadExecutor.execute(() -> {
                try {
                    List<MergedPoolStore.HandoffTurn> turns = ev != null ? ev.turns : new ArrayList<>();
                    List<MergedPoolStore.ExtractedMediaPayload> media = ev != null ? ev.media : new ArrayList<>();
                    List<File> streamedFiles = mediaSession != null ? mediaSession.snapshotFiles() : Collections.emptyList();
                    List<String> previews = ev != null ? ev.stitchPreviews : Collections.emptyList();
                    String effectiveDraft = (overrideDraft != null && !overrideDraft.trim().isEmpty())
                            ? overrideDraft.trim()
                            : (ev != null ? ev.userDraft : "");
                    MergedPoolStore.SavedHandoffPackage pkg = mergedPools.saveHandoffPackageWithPreSavedMedia(
                            mediaSession != null ? mediaSession.workDir : null,
                            pool.id, pool.name, fromName, turns,
                            streamedFiles, media, previews,
                            ev != null && ev.videoUsedKeyframesOnly,
                            effectiveDraft,
                            chinese);
                    MergedPoolStore.PoolRouteResult route = mergedPools.triggerQuotaHandoff(
                            pool.id, fromId, markFromCooldown, reason,
                            MergedPoolStore.DEFAULT_COOLDOWN_MS, System.currentTimeMillis());

                    List<File> attachFiles = new ArrayList<>(pkg.mediaFiles);
                    if (!turns.isEmpty() && pkg.transcriptFile != null
                            && pkg.transcriptFile.isFile() && pkg.transcriptFile.length() > 0L) {
                        attachFiles.add(pkg.transcriptFile);
                    }

                    runOnUiThread(() -> {
                        if (route.accountId <= 0L) {
                            poolHandoffBusy = false;
                            toast(getString(R.string.toast_pool_no_backup));
                            return;
                        }
                        activeQuotaPoolId = null;
                        if (mergedQuotaBanner != null) mergedQuotaBanner.setVisibility(View.GONE);

                        Account targetAcct = store.findById(route.accountId);
                        String targetName = targetAcct != null ? targetAcct.name : ("Muse " + route.accountId);
                        String revealToken = UUID.randomUUID().toString().replace("-", "").substring(0, 12);

                        AtomicBoolean revealed = new AtomicBoolean(false);
                        Runnable revealAction = () -> {
                            if (!revealed.compareAndSet(false, true) || isFinishing() || isDestroyed()) return;
                            pendingRevealActions.remove(revealToken);
                            poolHandoffBusy = false;
                            switchTo(route.accountId, false);
                            renderAccounts();
                            refreshMergedPoolBar();
                            if (autoSend) {
                                toast(getString(R.string.toast_pool_auto_handoff_fmt, targetName));
                            }
                        };
                        pendingRevealActions.put(revealToken, revealAction);

                        PendingPoolStitch ctx = new PendingPoolStitch(
                                pool.id, fromId, pkg.stitchedHtml, pkg.promptText, attachFiles, revealToken, autoSend);
                        pendingPoolStitches.put(route.accountId, ctx);

                        WebView targetWv = prepareOffscreenPoolWebView(targetAcct);
                        if (targetWv != null) {
                            // 后台预装配完成后由 onHandoffRevealReady 单帧切至前台；7.5s 兜底防止网络慢时卡死
                            targetWv.loadUrl(MergedPoolBridgeHelper.NEW_THREAD_URL);
                            mainHandler.postDelayed(() -> runPendingReveal(revealToken), 7500L);
                        } else {
                            runPendingReveal(revealToken);
                            if (currentWebView != null) {
                                currentWebView.loadUrl(MergedPoolBridgeHelper.NEW_THREAD_URL);
                            }
                        }
                    });
                } catch (Exception ex) {
                    runOnUiThread(() -> {
                        poolHandoffBusy = false;
                        toast(getString(R.string.toast_pool_error_fmt, ex.getMessage()));
                    });
                }
            });
        };

        if (currentWebView != null && Boolean.TRUE.equals(webLoaded.get((int) fromId))) {
            pendingPoolHandoffs.put(streamToken, finishHandoff);
            // 256KB 分片流式落盘：视频放宽至 250MB、图片 20MB，峰值内存 < 2MB（超限仍自动截关键帧 PNG）
            currentWebView.evaluateJavascript(
                    MergedPoolBridgeHelper.buildExtractHandoffSnapshotScript(
                            streamToken, 250L * 1024L * 1024L, 20L * 1024L * 1024L), null);
            final long startedAt = SystemClock.uptimeMillis();
            final Runnable[] watchdog = new Runnable[1];
            watchdog[0] = () -> {
                if (finished.get()) return;
                long nowUp = SystemClock.uptimeMillis();
                long lastAct = mediaSession != null ? mediaSession.lastActivityAtMs : startedAt;
                // 活跃超时：只要持续有分片写入就不掐断，连续 12s 无新分片或总耗时达 180s 兜底结束
                if ((nowUp - lastAct) >= 12_000L || (nowUp - startedAt) >= 180_000L) {
                    if (pendingPoolHandoffs.remove(streamToken) != null) {
                        finishHandoff.onSnapshot(null);
                    }
                } else {
                    mainHandler.postDelayed(watchdog[0], 3000L);
                }
            };
            mainHandler.postDelayed(watchdog[0], 4000L);
        } else {
            finishHandoff.onSnapshot(null);
        }
    }

    private void deliverPendingPoolStitchToWebView(WebView wv, long accountId, PendingPoolStitch ctx) {
        if (pendingPoolStitches.remove(accountId) == null || wv == null) return;
        Runnable applyUi = () -> {
            // 注意：双缓冲预装配期间 wv 处于 View.INVISIBLE 后台态，因此校验 webViews.get(accountId) == wv 而非 currentWebView == wv
            if (isFinishing() || isDestroyed() || webViews.get(accountId) != wv) return;
            wv.evaluateJavascript(MergedPoolBridgeHelper.buildStitchHistoryScript(ctx.stitchedHtml, darkTheme), null);
            injectPromptIntoWebView(wv, ctx.promptText, false);
        };
        mainHandler.postDelayed(() -> {
            if (isFinishing() || isDestroyed() || webViews.get(accountId) != wv) return;
            copyTextToClipboard("Muse Continuation", ctx.promptText);
            applyUi.run();
            // SPA 水合可能滞后，1.2 秒后再温和补挂一次顶部缝合气泡（仅手动模式补填输入框，避免自动发送后重复写回草稿）
            mainHandler.postDelayed(() -> {
                if (isFinishing() || isDestroyed() || webViews.get(accountId) != wv) return;
                wv.evaluateJavascript(MergedPoolBridgeHelper.buildStitchHistoryScript(ctx.stitchedHtml, darkTheme), null);
                if (!ctx.autoSend) {
                    wv.evaluateJavascript(
                            "(function(){var t=document.querySelector('textarea');return (t&&t.value&&t.value.length>0)?'1':'0';})()",
                            hasVal -> {
                                if (hasVal == null || !hasVal.contains("1")) {
                                    injectPromptIntoWebView(wv, ctx.promptText, false);
                                }
                            });
                }
            }, 1200L);

            // <=120MB：同源虚拟路径 + shouldInterceptRequest 零 Base64 流式自动挂入，接管后 3s 阅后即焚；
            // >120MB（120MB~250MB 超大视频）：避免 WebView 渲染进程持有过大 Blob，自动切换 FileProvider 零拷贝直填。
            boolean hasMedia = ctx.mediaFiles != null && !ctx.mediaFiles.isEmpty();
            Account target = store.findById(accountId);
            String targetName = target != null ? target.name : ("Muse " + accountId);

            if (hasMedia) {
                long totalMediaBytes = 0L;
                for (File f : ctx.mediaFiles) {
                    if (f != null && f.isFile()) totalMediaBytes += f.length();
                }

                if (totalMediaBytes <= 120L * 1024L * 1024L) {
                    String dlToken = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
                    List<File> filesCopy = new ArrayList<>(ctx.mediaFiles);
                    pendingHandoffDownloads.put(dlToken, new HandoffDownload(accountId, filesCopy));
                    mainHandler.postDelayed(() -> {
                        HandoffDownload expired = pendingHandoffDownloads.remove(dlToken);
                        if (expired != null && downloadExecutor != null && !downloadExecutor.isShutdown()) {
                            downloadExecutor.execute(() -> MergedPoolStore.deleteTempMediaFiles(expired.files()));
                        }
                    }, 90_000L);
                    String attachJs = MergedPoolBridgeHelper.buildAttachFilesViaVirtualUrlScript(
                            dlToken, filesCopy, ctx.revealToken, ctx.autoSend);
                    if (attachJs != null) {
                        wv.evaluateJavascript(attachJs, null);
                    } else {
                        mainHandler.postDelayed(() -> runPendingReveal(ctx.revealToken), 350L);
                    }
                    if (!ctx.autoSend) {
                        toast(getString(R.string.toast_pool_handoff_done_fmt, targetName, filesCopy.size()));
                    }
                } else {
                    File primary = ctx.mediaFiles.get(0);
                    // The pool prepares a hidden WebView. Bind only after it becomes the active page.
                    runPendingReveal(ctx.revealToken);
                    boolean armed = false;
                    if (primary != null && primary.isFile()) {
                        try {
                            Uri attachment = FileProvider.getUriForFile(
                                    MainActivity.this, BuildConfig.APPLICATION_ID + ".fileprovider", primary);
                            armed = armPreparedFeed(wv, accountId, attachment, 15L * 60L * 1000L);
                        } catch (Exception ex) {
                            Log.w("MusePool", "fileprovider arm failed: " + ex.getMessage());
                        }
                    }
                    toast(armed
                            ? getString(R.string.toast_pool_handoff_armed_fmt, targetName)
                            : getString(R.string.toast_pool_handoff_done_fmt, targetName, 0));
                }
            } else {
                mainHandler.postDelayed(() -> {
                    runPendingReveal(ctx.revealToken);
                    if (ctx.autoSend && webViews.get(accountId) == wv) {
                        injectPromptIntoWebView(wv, ctx.promptText, true);
                    }
                }, 350L);
                if (!ctx.autoSend) {
                    toast(getString(R.string.toast_pool_handoff_done_fmt, targetName, 0));
                }
            }
        }, 700L);
    }

    private void showUnavailablePoolThreadDialog(MergedPoolStore.MergedAccountPool pool,
                                                 String threadId, long accountId, String url,
                                                 String title, String reason, String acctSnapshot) {
        if (pool == null || mergedPools == null) return;
        Account existingAcct = store != null && accountId > 0L ? store.findById(accountId) : null;
        String acctName = existingAcct != null ? existingAcct.name
                : (acctSnapshot != null && !acctSnapshot.isEmpty() ? acctSnapshot : ("Muse " + accountId));
        String msg;
        if (MergedPoolStore.REASON_ACCOUNT_DELETED.equals(reason)) {
            msg = getString(R.string.pool_unavail_msg_deleted_fmt, acctName);
        } else if (MergedPoolStore.REASON_MEMBER_REMOVED.equals(reason)) {
            msg = getString(R.string.pool_unavail_msg_removed_fmt, acctName);
        } else if (MergedPoolStore.REASON_ACCOUNT_LOGGED_OUT.equals(reason)) {
            msg = getString(R.string.pool_unavail_msg_logged_out_fmt, acctName);
        } else if (MergedPoolStore.REASON_ACCOUNT_CHANGED.equals(reason)) {
            msg = getString(R.string.pool_unavail_msg_changed_fmt, acctName);
        } else {
            msg = getString(R.string.pool_unavail_msg_missing_fmt, acctName);
        }
        String dialogTitle = (title != null && !title.isEmpty())
                ? title + " · " + getString(R.string.pool_unavail_dialog_title)
                : getString(R.string.pool_unavail_dialog_title);

        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(dialogTitle)
                .setMessage(msg);

        if (MergedPoolStore.REASON_MEMBER_REMOVED.equals(reason) && existingAcct != null
                && mergedPools.findPoolForAccount(existingAcct.id) == null) {
            b.setPositiveButton(R.string.pool_unavail_btn_readd, (d, w) -> {
                try {
                    List<Long> nextIds = new ArrayList<>(pool.memberAccountIds);
                    nextIds.add(existingAcct.id);
                    mergedPools.updatePoolMembers(pool.id, pool.name, nextIds, buildPoolAccountNameMap(pool), System.currentTimeMillis());
                    renderAccounts();
                    refreshMergedPoolBar();
                    syncCurrentWebViewPoolHistory();
                    toast(getString(R.string.toast_pool_member_readded_fmt, existingAcct.name));
                } catch (Exception ex) {
                    toast(getString(R.string.toast_pool_error_fmt, ex.getMessage()));
                }
            });
            b.setNeutralButton(R.string.pool_unavail_btn_open_standalone, (d, w) -> {
                switchTo(existingAcct.id, false);
                if (currentWebView != null && url != null && !url.isEmpty()) currentWebView.loadUrl(url);
            });
        } else if (MergedPoolStore.REASON_ACCOUNT_LOGGED_OUT.equals(reason) && existingAcct != null) {
            b.setPositiveButton(R.string.pool_unavail_btn_go_login, (d, w) -> {
                switchTo(existingAcct.id, false);
            });
        }

        if (threadId != null && !threadId.isEmpty()) {
            b.setNegativeButton(R.string.pool_unavail_btn_remove, (d, w) -> {
                if (mergedPools.removeThread(pool.id, threadId)) {
                    renderAccounts();
                    syncCurrentWebViewPoolHistory();
                    toast(getString(R.string.toast_pool_thread_removed));
                }
            });
        } else {
            b.setNegativeButton(R.string.btn_cancel, null);
        }
        b.show();
    }

    private void showMergedPoolHistoryDialog(MergedPoolStore.MergedAccountPool pool) {
        if (pool.threads.isEmpty()) {
            toast(getString(R.string.pool_history_empty));
            return;
        }
        boolean hasReal = false;
        for (MergedPoolStore.MergedPoolThread th : pool.threads) {
            if (th.chatUrl != null && !th.chatUrl.toLowerCase(Locale.ROOT).endsWith("/thread/new")) {
                hasReal = true;
                break;
            }
        }
        List<MergedPoolStore.MergedPoolThread> display = new ArrayList<>();
        for (MergedPoolStore.MergedPoolThread th : pool.threads) {
            if (hasReal && th.chatUrl != null && th.chatUrl.toLowerCase(Locale.ROOT).endsWith("/thread/new")) {
                continue;
            }
            display.add(th);
        }
        if (display.isEmpty()) display.addAll(pool.threads);

        Set<Long> memberSet = new HashSet<>(pool.memberAccountIds);
        Map<Long, Boolean> loggedMap = buildPoolMemberLoggedMap(pool);
        boolean zh = isEffectiveChinese();
        int unavailCount = 0;
        String[] labels = new String[display.size()];
        String[] reasons = new String[display.size()];
        for (int i = 0; i < display.size(); i++) {
            MergedPoolStore.MergedPoolThread th = display.get(i);
            Account a = store.findById(th.accountId);
            String name = a != null ? a.name
                    : (th.accountNameSnapshot != null && !th.accountNameSnapshot.isEmpty()
                    ? th.accountNameSnapshot : ("Muse " + th.accountId));
            String reason = MergedPoolBridgeHelper.resolveEffectiveUnavailableReason(th, memberSet, loggedMap);
            reasons[i] = reason;
            if (!reason.isEmpty()) {
                unavailCount++;
                String tag = MergedPoolBridgeHelper.unavailableBadgeLabel(reason, zh);
                labels[i] = "[" + tag + "] " + th.title + "\n(" + name + ")";
            } else {
                labels[i] = th.title + "\n(" + name + ")";
            }
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.pool_history_title_fmt, pool.name))
                .setItems(labels, (d, which) -> {
                    MergedPoolStore.MergedPoolThread th = display.get(which);
                    if (!reasons[which].isEmpty()) {
                        showUnavailablePoolThreadDialog(pool, th.id, th.accountId, th.chatUrl,
                                th.title, reasons[which], th.accountNameSnapshot);
                    } else {
                        openMergedPoolThread(pool.id, th.accountId, th.chatUrl);
                    }
                })
                .setNegativeButton(R.string.btn_cancel, null);
        if (unavailCount > 0) {
            builder.setNeutralButton(getString(R.string.pool_history_clear_unavail_fmt, unavailCount), (d, w) -> {
                int removed = mergedPools.removeUnavailableThreads(pool.id);
                renderAccounts();
                syncCurrentWebViewPoolHistory();
                toast(getString(R.string.toast_pool_unavail_cleared_fmt, removed));
            });
        }
        builder.show();
    }

    private interface PoolPickCallback {
        void onConfirmed(String poolName, long hubAccountId, List<Long> orderedMemberIds, boolean networkEnabled);
    }

    private void showPoolMembersDialog(int titleRes, String defaultName, List<Account> candidates,
                                       long initialHubId, Set<Long> preselectedWorkers,
                                       int minWorkers, boolean showModeSelector,
                                       boolean initialNetworkEnabled, PoolPickCallback callback) {
        Context tc = themedContext();
        int textPrimary = ContextCompat.getColor(tc, R.color.text_primary);
        int textMuted = ContextCompat.getColor(tc, R.color.text_muted);

        LinearLayout root = new LinearLayout(tc);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(10), dp(18), dp(6));

        EditText input = new EditText(tc);
        input.setHint(R.string.pool_name_hint);
        if (defaultName != null && !defaultName.isEmpty()) {
            input.setText(defaultName);
            input.setSelection(defaultName.length());
        }
        input.setSingleLine(true);
        input.setTextColor(textPrimary);
        input.setHintTextColor(textMuted);
        root.addView(input);

        RadioGroup modeGroup = new RadioGroup(tc);
        modeGroup.setOrientation(RadioGroup.VERTICAL);
        RadioButton localMode = new RadioButton(tc);
        localMode.setId(View.generateViewId());
        localMode.setText(R.string.pool_mode_local);
        localMode.setTextColor(textPrimary);
        localMode.setTextSize(13f);
        RadioButton networkMode = new RadioButton(tc);
        networkMode.setId(View.generateViewId());
        networkMode.setText(R.string.pool_mode_network);
        networkMode.setTextColor(textPrimary);
        networkMode.setTextSize(13f);
        modeGroup.addView(localMode);
        modeGroup.addView(networkMode);
        modeGroup.check(initialNetworkEnabled ? networkMode.getId() : localMode.getId());
        modeGroup.setVisibility(showModeSelector ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams modeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        modeLp.topMargin = dp(6);
        root.addView(modeGroup, modeLp);

        TextView modeHint = new TextView(tc);
        modeHint.setTextColor(textMuted);
        modeHint.setTextSize(11f);
        modeHint.setText(showModeSelector
                ? getString(initialNetworkEnabled ? R.string.pool_mode_network_desc : R.string.pool_mode_local_desc)
                : getString(initialNetworkEnabled ? R.string.pool_mode_current_network : R.string.pool_mode_current_local));
        LinearLayout.LayoutParams modeHintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        modeHintLp.leftMargin = dp(4);
        modeHintLp.rightMargin = dp(4);
        root.addView(modeHint, modeHintLp);
        if (showModeSelector) {
            modeGroup.setOnCheckedChangeListener((group, checkedId) -> modeHint.setText(
                    checkedId == networkMode.getId()
                            ? R.string.pool_mode_network_desc
                            : R.string.pool_mode_local_desc));
        }

        TextView hubLabel = new TextView(tc);
        hubLabel.setText(R.string.pool_pick_hub_label);
        hubLabel.setTextColor(textPrimary);
        hubLabel.setTextSize(12.5f);
        hubLabel.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams hllp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hllp.topMargin = dp(10);
        hllp.bottomMargin = dp(4);
        hubLabel.setLayoutParams(hllp);
        root.addView(hubLabel);

        List<String> hubNames = new ArrayList<>(candidates.size());
        int initialHubPos = 0;
        for (int i = 0; i < candidates.size(); i++) {
            hubNames.add(candidates.get(i).name);
            if (candidates.get(i).id == initialHubId) initialHubPos = i;
        }
        Spinner hubSpinner = new Spinner(tc);
        int bgSurface = darkTheme ? 0xFF2B2B2E : 0xFFFFFFFF;
        ArrayAdapter<String> hubAdapter = new ArrayAdapter<String>(tc, android.R.layout.simple_spinner_item, hubNames) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                View v = super.getView(position, convertView, parent);
                if (v instanceof TextView) {
                    ((TextView) v).setTextColor(textPrimary);
                    ((TextView) v).setTextSize(14f);
                }
                return v;
            }

            @Override
            public View getDropDownView(int position, View convertView, ViewGroup parent) {
                View v = super.getDropDownView(position, convertView, parent);
                v.setBackgroundColor(bgSurface);
                if (v instanceof TextView) {
                    ((TextView) v).setTextColor(textPrimary);
                    ((TextView) v).setTextSize(14f);
                }
                return v;
            }
        };
        hubAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        hubSpinner.setAdapter(hubAdapter);
        hubSpinner.setSelection(initialHubPos);
        root.addView(hubSpinner);

        TextView workerLabel = new TextView(tc);
        workerLabel.setText(R.string.pool_pick_workers_label);
        workerLabel.setTextColor(textPrimary);
        workerLabel.setTextSize(12.5f);
        workerLabel.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams wllp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wllp.topMargin = dp(10);
        wllp.bottomMargin = dp(4);
        workerLabel.setLayoutParams(wllp);
        root.addView(workerLabel);

        ScrollView scroller = new ScrollView(tc);
        LinearLayout list = new LinearLayout(tc);
        list.setOrientation(LinearLayout.VERTICAL);
        List<CheckBox> boxes = new ArrayList<>(candidates.size());

        AlertDialog dialog = new AlertDialog.Builder(this,
                darkTheme ? androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert
                        : androidx.appcompat.R.style.Theme_AppCompat_Light_Dialog_Alert)
                .setTitle(titleRes)
                .setView(root)
                .setPositiveButton(R.string.gs_done, null)
                .setNegativeButton(R.string.btn_cancel, null)
                .create();

        Runnable updateOkAndHubMask = () -> {
            int selHubIdx = Math.max(0, Math.min(candidates.size() - 1, hubSpinner.getSelectedItemPosition()));
            int workerCount = 0;
            for (int i = 0; i < candidates.size(); i++) {
                CheckBox cb = boxes.get(i);
                if (i == selHubIdx) {
                    cb.setChecked(false);
                    cb.setVisibility(View.GONE);
                } else {
                    cb.setVisibility(View.VISIBLE);
                    if (cb.isChecked()) workerCount++;
                }
            }
            Button ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (ok != null) ok.setEnabled(workerCount >= minWorkers);
        };

        for (Account a : candidates) {
            CheckBox cb = new CheckBox(tc);
            cb.setText(a.name);
            cb.setTextColor(textPrimary);
            cb.setChecked(preselectedWorkers != null && preselectedWorkers.contains(a.id));
            cb.setOnCheckedChangeListener((b, c) -> updateOkAndHubMask.run());
            boxes.add(cb);
            list.addView(cb);
        }
        scroller.addView(list);
        scroller.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.min(dp(190), dp(46) * Math.max(1, candidates.size() - 1))));
        root.addView(scroller);

        hubSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                updateOkAndHubMask.run();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        dialog.setOnShowListener(d -> {
            updateOkAndHubMask.run();
            Button ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (ok != null) {
                ok.setOnClickListener(v -> {
                    int selHubIdx = Math.max(0, Math.min(candidates.size() - 1, hubSpinner.getSelectedItemPosition()));
                    long chosenHubId = candidates.get(selHubIdx).id;
                    List<Long> ordered = new ArrayList<>();
                    ordered.add(chosenHubId);
                    for (int i = 0; i < candidates.size(); i++) {
                        if (i != selHubIdx && boxes.get(i).isChecked()) {
                            ordered.add(candidates.get(i).id);
                        }
                    }
                    if (ordered.size() - 1 < minWorkers) return;
                    String enteredName = input.getText() != null ? input.getText().toString().trim() : "";
                    final String nm = enteredName.isEmpty() ? defaultName : enteredName;
                    boolean networkEnabled = modeGroup.getCheckedRadioButtonId() == networkMode.getId();
                    if (showModeSelector && networkEnabled) {
                        showPoolNetworkConsent(dialog, nm, chosenHubId, ordered,
                                () -> callback.onConfirmed(nm, chosenHubId, ordered, true));
                    } else {
                        dialog.dismiss();
                        callback.onConfirmed(nm, chosenHubId, ordered, networkEnabled);
                    }
                });
            }
        });
        dialog.show();
    }

    private void showPoolNetworkConsent(AlertDialog pickerDialog, String poolName,
                                        long hubAccountId, List<Long> orderedMemberIds,
                                        Runnable onConfirmed) {
        Account hub = store.findById(hubAccountId);
        String hubName = hub != null ? hub.name : getString(R.string.pool_network_unknown_account);
        List<String> workerNames = new ArrayList<>();
        for (Long id : orderedMemberIds) {
            if (id == null || id == hubAccountId) continue;
            Account worker = store.findById(id);
            workerNames.add(worker != null ? worker.name : getString(R.string.pool_network_unknown_account));
        }
        String message = getString(R.string.pool_mode_consent_message,
                poolName, hubName, TextUtils.join(", ", workerNames));
        new AlertDialog.Builder(this,
                darkTheme ? androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert
                        : androidx.appcompat.R.style.Theme_AppCompat_Light_Dialog_Alert)
                .setTitle(R.string.pool_mode_consent_title)
                .setMessage(message)
                .setPositiveButton(R.string.pool_mode_consent_accept, (d, w) -> {
                    if (pickerDialog != null) pickerDialog.dismiss();
                    onConfirmed.run();
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private void showCreateMergedPoolDialog() {
        if (mergedPools == null || store == null) return;
        List<Account> eligible = new ArrayList<>();
        for (Account a : store.all()) {
            if (!a.hibernated && mergedPools.findPoolForAccount(a.id) == null) eligible.add(a);
        }
        if (eligible.size() < 2) {
            toast(getString(R.string.toast_pool_need_two));
            return;
        }
        boolean hasActiveAccount = currentWebView != null
                && (standbyState == null || standbyState.getVisibility() != View.VISIBLE);
        long defaultHub = eligible.get(0).id;
        if (hasActiveAccount) {
            long curId = store.getCurrentId();
            for (Account a : eligible) {
                if (a.id == curId) {
                    defaultHub = curId;
                    break;
                }
            }
        }
        showPoolMembersDialog(R.string.pool_dialog_create_title, getString(R.string.pool_name_default),
                eligible, defaultHub, null, 1, true, false, (name, hubId, orderedIds, networkEnabled) -> {
                    try {
                        MergedPoolStore.MergedAccountPool created = mergedPools.createPool(
                                name, orderedIds, networkEnabled, System.currentTimeMillis());
                        if (networkEnabled) {
                            mergedPools.setPoolNetworkConfig(created.id, true, hubId,
                                    MergedPoolStore.NETWORK_STATUS_PROVISIONING);
                        }
                        renderAccounts();
                        refreshMergedPoolBar();
                        activateMergedPool(created.id);
                        if (networkEnabled) startNetworkProvisioning(created.id, false, null, true);
                    } catch (Exception ex) {
                        toast(getString(R.string.toast_pool_error_fmt, ex.getMessage()));
                    }
                });
    }

    private void showEditMergedPoolDialog(MergedPoolStore.MergedAccountPool pool) {
        if (mergedPools == null || store == null) return;
        List<Account> eligible = new ArrayList<>();
        for (Account a : store.all()) {
            MergedPoolStore.MergedAccountPool owner = mergedPools.findPoolForAccount(a.id);
            if (owner == null || owner.id.equals(pool.id)) eligible.add(a);
        }
        long oldHubId = MergedPoolStore.resolveHubAccountId(pool);
        Set<Long> preWorkers = new HashSet<>();
        for (Long id : pool.memberAccountIds) {
            if (id != null && id != oldHubId) preWorkers.add(id);
        }
        showPoolMembersDialog(R.string.pool_dialog_edit_title, pool.name, eligible, oldHubId, preWorkers, 1,
                false, pool.networkEnabled, (name, newHubId, orderedIds, networkEnabled) -> {
                    boolean hubChanged = newHubId != oldHubId;
                    List<Long> removed = new ArrayList<>();
                    for (Long old : pool.memberAccountIds) {
                        if (!orderedIds.contains(old)) removed.add(old);
                    }
                    List<Long> unpairTargets = new ArrayList<>();
                    if (pool.networkEnabled) {
                        if (hubChanged) {
                            for (Long id : pool.memberAccountIds) {
                                // 旧主号与新主号之间本身已是双向互联，无需先断开再重连
                                if (id != null && id != oldHubId && id != newHubId) unpairTargets.add(id);
                            }
                        } else {
                            for (Long rem : removed) {
                                if (rem != null && rem != oldHubId) unpairTargets.add(rem);
                            }
                        }
                    }

                    Runnable commitEdit = () -> {
                        try {
                            Map<Long, String> snaps = buildPoolAccountNameMap(pool);
                            MergedPoolStore.PoolUpdateResult res = mergedPools.updatePoolMembers(
                                    pool.id, name, orderedIds, snaps, System.currentTimeMillis());
                            if (pool.networkEnabled) {
                                mergedPools.setPoolNetworkConfig(pool.id, true, newHubId, null);
                            }
                            syncLoadedApprovals();
                            if (pool.networkEnabled && hubChanged) {
                                for (Long id : orderedIds) {
                                    if (id != null && id != newHubId) {
                                        mergedPools.updateMemberNetworkState(pool.id, id, null, null,
                                                MergedPoolStore.PEER_STATE_NONE, "", System.currentTimeMillis());
                                    }
                                }
                            }
                            if (pool.networkEnabled) mergedPools.recomputePoolNetworkStatus(pool.id);
                            for (Long remId : res.removedAccountIds) {
                                WebView wv = webViews.snapshot().get(remId);
                                if (wv != null) wv.evaluateJavascript(MergedPoolBridgeHelper.buildStopScript(), null);
                            }
                            mergedPools.setPoolActiveMember(pool.id, newHubId);
                            if (store.getCurrentId() != newHubId) {
                                switchTo(newHubId, false);
                            }
                            renderAccounts();
                            refreshMergedPoolBar();
                            toast(getString(R.string.toast_pool_updated_fmt, res.pool.name));
                            MergedPoolStore.MergedAccountPool fresh = mergedPools.getPool(pool.id);
                            if (pool.networkEnabled && fresh != null && fresh.memberAccountIds.size() >= 2) {
                                if (hubChanged || MergedPoolStore.countReadyNetworkPeers(fresh) < fresh.memberAccountIds.size()) {
                                    Set<Long> preLinked = new HashSet<>();
                                    if (hubChanged && orderedIds.contains(oldHubId)) {
                                        MergedPoolStore.PoolMemberStats newHubOldSt = pool.memberStats.get(String.valueOf(newHubId));
                                        if (newHubOldSt != null && MergedPoolStore.PEER_STATE_READY.equals(newHubOldSt.networkPeerState)) {
                                            preLinked.add(oldHubId);
                                        }
                                    }
                                    startNetworkProvisioning(pool.id, hubChanged, preLinked);
                                } else if (!res.removedAccountIds.isEmpty()) {
                                    syncPoolRosterToHubNow(fresh);
                                }
                            }
                        } catch (Exception ex) {
                            toast(getString(R.string.toast_pool_error_fmt, ex.getMessage()));
                        }
                    };

                    Runnable confirmRemovalAndCommit = () -> {
                        if (!unpairTargets.isEmpty()) {
                            String msg = hubChanged
                                    ? getString(R.string.pool_switch_hub_confirm_fmt, resolveAccountName(newHubId))
                                    : getString(R.string.pool_edit_remove_unpair_warn_fmt, unpairTargets.size());
                            new AlertDialog.Builder(this)
                                    .setTitle(R.string.pool_dialog_edit_title)
                                    .setMessage(msg)
                                    .setPositiveButton(R.string.gs_done, (d, w) ->
                                            startNetworkUnpairFlow(pool, oldHubId, unpairTargets,
                                                    getString(R.string.pool_net_unpair_title), commitEdit))
                                    .setNegativeButton(R.string.btn_cancel, null)
                                    .show();
                        } else {
                            commitEdit.run();
                        }
                    };
                    List<Long> networkAuthorizationTargets = new ArrayList<>();
                    if (hubChanged) {
                        for (Long id : orderedIds) {
                            if (id != null && id != newHubId) networkAuthorizationTargets.add(id);
                        }
                    } else {
                        for (Long id : orderedIds) {
                            if (id != null && !pool.memberAccountIds.contains(id)) {
                                networkAuthorizationTargets.add(id);
                            }
                        }
                    }
                    if (pool.networkEnabled && !networkAuthorizationTargets.isEmpty()) {
                        showPoolNetworkConsent(null, name, newHubId, networkAuthorizationTargets, confirmRemovalAndCommit);
                    } else {
                        confirmRemovalAndCommit.run();
                    }
                });
    }

    private void showSwitchPoolHubDialog(MergedPoolStore.MergedAccountPool pool) {
        if (pool == null || mergedPools == null || pool.memberAccountIds.size() < 2) return;
        long oldHubId = MergedPoolStore.resolveHubAccountId(pool);
        List<Long> workerIds = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (Long id : pool.memberAccountIds) {
            if (id == null || id == oldHubId) continue;
            workerIds.add(id);
            Account a = store.findById(id);
            MergedPoolStore.PoolMemberStats st = pool.memberStats.get(String.valueOf(id));
            int rem = resolveMemberWeeklyRemainPct(a, st, now);
            String label = resolveAccountName(id);
            if (rem >= 0) label += " (" + getString(R.string.pool_member_weekly_rem_fmt, rem) + ")";
            labels.add(label);
        }
        if (workerIds.isEmpty()) return;
        new AlertDialog.Builder(this)
                .setTitle(R.string.pool_menu_switch_hub)
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    long newHubId = workerIds.get(which);
                    List<Long> oldOtherWorkers = new ArrayList<>();
                    for (Long id : pool.memberAccountIds) {
                        // 旧主号与新主号本身已双向互联，只需解除旧主号与其他多余子号的连接
                        if (id != null && id != oldHubId && id != newHubId) oldOtherWorkers.add(id);
                    }
                    MergedPoolStore.PoolMemberStats newHubOldSt = pool.memberStats.get(String.valueOf(newHubId));
                    final boolean oldAndNewAlreadyLinked = newHubOldSt != null
                            && MergedPoolStore.PEER_STATE_READY.equals(newHubOldSt.networkPeerState);
                    Runnable finishSwap = () -> {
                        List<Long> reordered = new ArrayList<>();
                        reordered.add(newHubId);
                        for (Long id : pool.memberAccountIds) {
                            if (id != null && id != newHubId) reordered.add(id);
                        }
                        try {
                            mergedPools.updatePoolMembers(pool.id, pool.name, reordered,
                                    buildPoolAccountNameMap(pool), System.currentTimeMillis());
                            if (pool.networkEnabled) {
                                mergedPools.setPoolNetworkConfig(pool.id, true, newHubId,
                                        MergedPoolStore.NETWORK_STATUS_PROVISIONING);
                                for (Long id : reordered) {
                                    if (id != newHubId) {
                                        mergedPools.updateMemberNetworkState(pool.id, id, null, null,
                                                MergedPoolStore.PEER_STATE_NONE, "", System.currentTimeMillis());
                                    }
                                }
                            }
                            mergedPools.setPoolActiveMember(pool.id, newHubId);
                            renderAccounts();
                            refreshMergedPoolBar();
                            if (pool.networkEnabled) {
                                Set<Long> preLinked = new HashSet<>();
                                if (oldAndNewAlreadyLinked) preLinked.add(oldHubId);
                                startNetworkProvisioning(pool.id, true, preLinked);
                            }
                        } catch (Exception ex) {
                            toast(getString(R.string.toast_pool_error_fmt, ex.getMessage()));
                        }
                    };
                    new AlertDialog.Builder(this,
                            darkTheme ? androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert
                                    : androidx.appcompat.R.style.Theme_AppCompat_Light_Dialog_Alert)
                            .setTitle(R.string.pool_menu_switch_hub)
                            .setMessage(getString(R.string.pool_switch_hub_confirm_fmt, resolveAccountName(newHubId)))
                            .setPositiveButton(R.string.gs_done, (d2, w2) -> {
                                if (pool.networkEnabled && !oldOtherWorkers.isEmpty()) {
                                    startNetworkUnpairFlow(pool, oldHubId, oldOtherWorkers,
                                            getString(R.string.pool_net_unpair_title), finishSwap);
                                } else {
                                    finishSwap.run();
                                }
                            })
                            .setNegativeButton(R.string.btn_cancel, null)
                            .show();
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private int resolveMemberWeeklyRemainPct(Account a, MergedPoolStore.PoolMemberStats st, long now) {
        if (st != null && st.weeklyPercentUsed >= 0) {
            return Math.max(0, 100 - MergedPoolStore.effectiveWeeklyPercent(st, now));
        }
        if (a != null && a.weeklyPercentUsed >= 0) {
            int eff = (a.weeklyResetAtMs > 0L && now >= a.weeklyResetAtMs) ? 0 : a.weeklyPercentUsed;
            return Math.max(0, 100 - eff);
        }
        return -1;
    }

    private List<MuseNetworkPoolHelper.WorkerRosterEntry> buildWorkerRosterEntries(MergedPoolStore.MergedAccountPool pool) {
        List<MuseNetworkPoolHelper.WorkerRosterEntry> out = new ArrayList<>();
        if (pool == null) return out;
        long hubId = MergedPoolStore.resolveHubAccountId(pool);
        long now = System.currentTimeMillis();
        for (Long id : pool.memberAccountIds) {
            if (id == null || id == hubId) continue;
            MergedPoolStore.PoolMemberStats st = pool.memberStats.get(String.valueOf(id));
            if (st != null && MergedPoolStore.PEER_STATE_FAILED.equals(st.networkPeerState)) continue;
            Account a = store != null ? store.findById(id) : null;
            String handle = st != null && st.networkHandle != null ? st.networkHandle : "";
            int rem = resolveMemberWeeklyRemainPct(a, st, now);
            out.add(new MuseNetworkPoolHelper.WorkerRosterEntry(resolveAccountName(id), handle, rem));
        }
        return out;
    }

    private void syncPoolRosterToHubNow(MergedPoolStore.MergedAccountPool pool) {
        if (pool == null || mergedPools == null) return;
        MergedPoolStore.MergedAccountPool fresh = mergedPools.getPool(pool.id);
        if (fresh == null) return;
        List<MuseNetworkPoolHelper.WorkerRosterEntry> roster = buildWorkerRosterEntries(fresh);
        if (roster.isEmpty()) {
            toast(getString(R.string.pool_net_roster_empty));
            return;
        }
        long hubId = MergedPoolStore.resolveHubAccountId(fresh);
        if (store.getCurrentId() != hubId || currentWebView == null) switchTo(hubId, false);
        WebView hubWv = webViews.get(hubId);
        if (hubWv == null) return;
        String tok = "roster_" + System.currentTimeMillis();
        hubWv.evaluateJavascript(MuseNetworkPoolHelper.buildHubSyncRosterScript(
                tok, fresh.id, hubId, fresh.name, roster), null);
        toast(getString(R.string.pool_net_roster_sent_fmt, roster.size()));
    }

    // ---------- Muse Network 零配置自动组网状态机 ----------

    private static final class WorkerProvisionSlot {
        final long workerId;
        final String slotToken;
        final List<String> hubPeersBefore = new ArrayList<>();
        String phase = "HUB_INVITE";
        String inviteUrl = "";
        String relGenId = "";
        String workerMuseId = "";
        boolean workerWebViewReady;
        boolean inviteUrlLoadAttempted;
        Runnable pendingWorkerAction;
        Runnable timeoutRunnable;

        WorkerProvisionSlot(long workerId, String slotToken) {
            this.workerId = workerId;
            this.slotToken = slotToken;
        }
    }

    private static final class NetworkProvisionSession {
        final String runToken;
        final String poolId;
        final long hubAccountId;
        final List<Long> workerIds;
        final int concurrency;
        final Set<Long> skipPairWorkerIds = new HashSet<>();
        final List<Long> failedWorkerIds = new ArrayList<>();
        final List<String> hubPeersBeforeWorker = new ArrayList<>();
        final Set<Long> newlyAcceptedWorkers = new LinkedHashSet<>();
        final Map<Long, String> newlyPairedHandles = new LinkedHashMap<>();
        final Set<Long> readyWorkerIds = new LinkedHashSet<>();
        final Map<String, WorkerProvisionSlot> activeSlots = new LinkedHashMap<>();
        final boolean rollbackOnEmptySuccess;
        int workerIndex;
        int nextQueueIdx;
        String phase = "";
        String hubHandle = "";
        String hubDisplayName = "";
        String hubMuseId = "";
        String currentInviteUrl = "";
        String currentRelGenId = "";
        String currentWorkerMuseId = "";
        String lastFailureReason = "";
        int successCount;
        int failedCount;
        AlertDialog dialog;
        TextView tvStatus;
        TextView tvDetail;
        Runnable timeoutRunnable;
        Runnable clipPollRunnable;
        String initialClipboardSnapshot = "";
        boolean hubPeersSnapshotReady;
        long hubInviteStartedAtMs;
        boolean inviteUrlLoadAttempted;

        NetworkProvisionSession(String runToken, String poolId, long hubAccountId,
                                List<Long> workerIds, boolean rollbackOnEmptySuccess, int concurrency) {
            this.runToken = runToken;
            this.poolId = poolId;
            this.hubAccountId = hubAccountId;
            this.workerIds = workerIds;
            this.rollbackOnEmptySuccess = rollbackOnEmptySuccess;
            this.concurrency = AccountsStore.clampNetworkConcurrency(concurrency);
        }

        boolean isConcurrentMode() {
            return concurrency > 1 && workerIds.size() >= 2;
        }

        long currentWorkerId() {
            return (workerIndex >= 0 && workerIndex < workerIds.size()) ? workerIds.get(workerIndex) : -1L;
        }

        boolean involvesAccount(long id) {
            return id == hubAccountId || workerIds.contains(id);
        }
    }

    private String formatPoolNetworkBadge(MergedPoolStore.MergedAccountPool pool) {
        if (pool == null || !pool.networkEnabled) return getString(R.string.pool_net_badge_off);
        int ready = MergedPoolStore.countReadyNetworkPeers(pool);
        int total = pool.memberAccountIds.size();
        if (MergedPoolStore.NETWORK_STATUS_PROVISIONING.equals(pool.networkStatus)) {
            return getString(R.string.pool_net_badge_provisioning_short);
        }
        if (ready >= total && total >= 2) {
            return getString(R.string.pool_net_badge_ready_fmt, ready, total);
        }
        return getString(R.string.pool_net_badge_partial_fmt, ready, total);
    }

    private String formatNetworkError(String code) {
        if (code == null || code.trim().isEmpty()) return isEffectiveChinese() ? "未知错误" : "Unknown error";
        String c = code.trim();
        boolean zh = isEffectiveChinese();
        if ("timeout_waiting_invite_link".equals(c) || "timeout_hub_invite".equals(c)) {
            return zh ? "主号获取邀请链接超时" : "Hub invite link timeout";
        }
        if ("timeout_worker_accept".equals(c)) {
            return zh ? "子号接受邀请超时" : "Worker accept timeout";
        }
        if ("timeout_hub_confirm".equals(c) || "timeout_hub_pair_confirm".equals(c)
                || "timeout_hub_connections_verify".equals(c)) {
            return zh ? "主号互联列表未检测到新子号" : "Hub connections did not show new peer";
        }
        if ("peer_not_connected_yet".equals(c)) {
            return zh ? "互联连接尚未生效" : "Peer not connected yet";
        }
        if ("timeout_trust_rule".equals(c) || "timeout_grant_trust".equals(c)) {
            return zh ? "写入全量互信规则超时" : "Trust rule timeout";
        }
        if ("invite_expired_or_invalid".equals(c)) {
            return zh ? "邀请链接已失效" : "Invite expired";
        }
        if ("composer_not_found".equals(c)) {
            return zh ? "页面未就绪（未找到输入框）" : "Chat box not ready";
        }
        return c;
    }

    private String activeNetStatusToken = "";
    private String activeNetStatusPoolId = "";
    private AlertDialog activeNetStatusDialog;

    private String formatPoolNetworkStatusMessage(MergedPoolStore.MergedAccountPool fresh) {
        long hubId = MergedPoolStore.resolveHubAccountId(fresh);
        StringBuilder sb = new StringBuilder();
        for (Long id : fresh.memberAccountIds) {
            if (id == null) continue;
            String name = resolveAccountName(id);
            MergedPoolStore.PoolMemberStats st = fresh.memberStats.get(String.valueOf(id));
            String handle = st != null && st.networkHandle != null && !st.networkHandle.isEmpty()
                    ? (" (" + st.networkHandle + ")") : "";
            String stateLabel;
            if (id == hubId) {
                stateLabel = getString(R.string.pool_net_role_hub);
            } else if (st != null && MergedPoolStore.PEER_STATE_READY.equals(st.networkPeerState)) {
                stateLabel = getString(R.string.pool_net_state_ready);
            } else if (st != null && MergedPoolStore.PEER_STATE_FAILED.equals(st.networkPeerState)) {
                stateLabel = getString(R.string.pool_net_state_failed_fmt,
                        formatNetworkError(st.networkError));
            } else {
                stateLabel = getString(R.string.pool_net_state_pending);
            }
            if (sb.length() > 0) sb.append('\n');
            sb.append("• ").append(name).append(handle).append(" — ").append(stateLabel);
        }
        return sb.toString();
    }

    private void handleHubLivePeersCheck(long accountId, MergedPoolBridgeHelper.ParsedPoolEvent ev) {
        if (mergedPools == null || ev == null || activeNetStatusToken.isEmpty()
                || !activeNetStatusToken.equals(ev.token) || activeNetStatusPoolId.isEmpty()) return;
        MergedPoolStore.MergedAccountPool pool = mergedPools.getPool(activeNetStatusPoolId);
        if (pool == null) return;
        long hubId = MergedPoolStore.resolveHubAccountId(pool);
        if (accountId != hubId) return;
        List<String> live = ev.peers != null ? ev.peers : Collections.emptyList();
        boolean changed = false;
        long now = System.currentTimeMillis();
        Set<Integer> matchedLiveIdx = new HashSet<>();
        for (Long id : pool.memberAccountIds) {
            if (id == null || id == hubId) continue;
            MergedPoolStore.PoolMemberStats st = pool.memberStats.get(String.valueOf(id));
            String h = st != null && st.networkHandle != null ? st.networkHandle.trim() : "";
            if (h.isEmpty()) continue;
            int foundIdx = -1;
            for (int i = 0; i < live.size(); i++) {
                String lp = live.get(i);
                if (lp != null && (lp.equalsIgnoreCase(h)
                        || lp.toLowerCase(Locale.ROOT).contains(h.toLowerCase(Locale.ROOT))
                        || h.toLowerCase(Locale.ROOT).contains(lp.toLowerCase(Locale.ROOT)))) {
                    foundIdx = i;
                    break;
                }
            }
            if (foundIdx >= 0) {
                matchedLiveIdx.add(foundIdx);
            } else if (st != null && MergedPoolStore.PEER_STATE_READY.equals(st.networkPeerState)) {
                mergedPools.updateMemberNetworkState(pool.id, id, null, null,
                        MergedPoolStore.PEER_STATE_NONE, "", now);
                changed = true;
            }
        }
        // 若仍有无 handle 的 READY 子号，但实时在线列表中已没有任何未归属的 peer，说明其也已断联
        int remainingUnmatchedLive = Math.max(0, live.size() - matchedLiveIdx.size());
        if (remainingUnmatchedLive == 0) {
            for (Long id : pool.memberAccountIds) {
                if (id == null || id == hubId) continue;
                MergedPoolStore.PoolMemberStats st = pool.memberStats.get(String.valueOf(id));
                String h = st != null && st.networkHandle != null ? st.networkHandle.trim() : "";
                if (h.isEmpty() && st != null && MergedPoolStore.PEER_STATE_READY.equals(st.networkPeerState)) {
                    mergedPools.updateMemberNetworkState(pool.id, id, null, null,
                            MergedPoolStore.PEER_STATE_NONE, "", now);
                    changed = true;
                }
            }
        }
        if (changed) {
            mergedPools.recomputePoolNetworkStatus(pool.id);
            renderAccounts();
            refreshMergedPoolBar();
            MergedPoolStore.MergedAccountPool updated = mergedPools.getPool(pool.id);
            if (updated != null && activeNetStatusDialog != null && activeNetStatusDialog.isShowing()) {
                activeNetStatusDialog.setMessage(formatPoolNetworkStatusMessage(updated));
            }
        }
    }

    private void showPoolNetworkStatusDialog(MergedPoolStore.MergedAccountPool pool) {
        if (pool == null || mergedPools == null) return;
        MergedPoolStore.MergedAccountPool fresh = mergedPools.getPool(pool.id);
        if (fresh == null) return;
        if (!fresh.networkEnabled) {
            requestPoolNetworkProvisioning(fresh.id, true);
            return;
        }
        long hubId = MergedPoolStore.resolveHubAccountId(fresh);
        AlertDialog dlg = new AlertDialog.Builder(this,
                darkTheme ? androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert
                        : androidx.appcompat.R.style.Theme_AppCompat_Light_Dialog_Alert)
                .setTitle(getString(R.string.pool_net_dialog_title_fmt, fresh.name))
                .setMessage(formatPoolNetworkStatusMessage(fresh))
                .setPositiveButton(R.string.pool_net_btn_provision,
                        (d, w) -> requestPoolNetworkProvisioning(fresh.id, true))
                .setNeutralButton(R.string.pool_net_btn_regrant_all,
                        (d, w) -> requestPoolNetworkProvisioning(fresh.id, true))
                .setNegativeButton(R.string.btn_cancel, null)
                .create();
        activeNetStatusPoolId = fresh.id;
        activeNetStatusToken = "chk_" + System.currentTimeMillis();
        activeNetStatusDialog = dlg;
        dlg.setOnDismissListener(d -> {
            if (activeNetStatusDialog == dlg) {
                activeNetStatusDialog = null;
                activeNetStatusToken = "";
                activeNetStatusPoolId = "";
            }
        });
        dlg.show();
        // 静默用 0.3s RPC 向主号实时校对在线列表并刷新页面缓存，有外部解绑时立即更新弹窗状态
        WebView hubWv = webViews.get(hubId);
        if (hubWv != null && Boolean.TRUE.equals(webLoaded.get((int) hubId))
                && MuseUrlHelper.isMusePage(hubWv.getUrl())
                && activeNetProvision == null && activeNetUnpair == null) {
            hubWv.evaluateJavascript(
                    MuseNetworkPoolHelper.buildHubCheckConnectionsScript(activeNetStatusToken, fresh.id, hubId), null);
        }
    }

    private void requestPoolNetworkProvisioning(String poolId, boolean forceAllWorkers) {
        if (mergedPools == null || poolId == null || poolId.isEmpty()) return;
        MergedPoolStore.MergedAccountPool pool = mergedPools.getPool(poolId);
        if (pool == null || pool.memberAccountIds.size() < 2) return;
        if (pool.networkEnabled) {
            startNetworkProvisioning(poolId, forceAllWorkers);
            return;
        }
        long hubId = MergedPoolStore.resolveHubAccountId(pool);
        List<Long> workers = new ArrayList<>();
        for (Long id : pool.memberAccountIds) {
            if (id != null && id != hubId) workers.add(id);
        }
        showPoolNetworkConsent(null, pool.name, hubId, workers, () -> {
            mergedPools.setPoolNetworkConfig(pool.id, true, hubId,
                    MergedPoolStore.NETWORK_STATUS_PROVISIONING);
            startNetworkProvisioning(pool.id, forceAllWorkers);
        });
    }

    private void startNetworkProvisioning(String poolId, boolean forceAllWorkers) {
        startNetworkProvisioning(poolId, forceAllWorkers, null, false);
    }

    private void startNetworkProvisioning(String poolId, boolean forceAllWorkers, Set<Long> preLinkedWorkers) {
        startNetworkProvisioning(poolId, forceAllWorkers, preLinkedWorkers, false);
    }

    private void startNetworkProvisioning(String poolId, boolean forceAllWorkers,
                                          Set<Long> preLinkedWorkers, boolean rollbackOnEmptySuccess) {
        if (mergedPools == null || store == null || poolId == null || poolId.isEmpty()) return;
        MergedPoolStore.MergedAccountPool pool = mergedPools.getPool(poolId);
        if (pool == null || pool.memberAccountIds.size() < 2) {
            toast(getString(R.string.toast_pool_need_two));
            return;
        }
        cancelNetworkProvisioning(false);

        long hubId = MergedPoolStore.resolveHubAccountId(pool);
        mergedPools.setPoolNetworkConfig(pool.id, true, hubId, MergedPoolStore.NETWORK_STATUS_PROVISIONING);

        List<Long> workers = new ArrayList<>();
        for (Long id : pool.memberAccountIds) {
            if (id == null || id == hubId) continue;
            MergedPoolStore.PoolMemberStats st = pool.memberStats.get(String.valueOf(id));
            if (forceAllWorkers || st == null || !MergedPoolStore.PEER_STATE_READY.equals(st.networkPeerState)) {
                workers.add(id);
            }
        }
        if (workers.isEmpty()) {
            mergedPools.recomputePoolNetworkStatus(pool.id);
            renderAccounts();
            refreshMergedPoolBar();
            toast(getString(R.string.pool_net_all_ready));
            return;
        }

        String token = "net_" + System.currentTimeMillis() + "_" + (int) (Math.random() * 10000);
        int conc = AccountsStore.clampNetworkConcurrency(networkConcurrency);
        NetworkProvisionSession session = new NetworkProvisionSession(
                token, pool.id, hubId, workers, rollbackOnEmptySuccess, conc);
        if (preLinkedWorkers != null) session.skipPairWorkerIds.addAll(preLinkedWorkers);
        MergedPoolStore.PoolMemberStats hubSt = pool.memberStats.get(String.valueOf(hubId));
        if (hubSt != null) {
            session.hubHandle = hubSt.networkHandle == null ? "" : hubSt.networkHandle;
            session.hubDisplayName = hubSt.networkDisplayName == null ? "" : hubSt.networkDisplayName;
        }
        activeNetProvision = session;
        syncLoadedApprovals();

        if (drawerLayout != null && drawerContent != null && drawerLayout.isDrawerOpen(drawerContent)) {
            drawerLayout.closeDrawer(drawerContent);
        }

        Context tc = themedContext();
        LinearLayout box = new LinearLayout(tc);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(14), dp(20), dp(8));

        TextView tvStatus = new TextView(tc);
        tvStatus.setTextColor(ContextCompat.getColor(tc, R.color.text_primary));
        tvStatus.setTextSize(14f);
        tvStatus.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(tvStatus);

        TextView tvDetail = new TextView(tc);
        tvDetail.setTextColor(ContextCompat.getColor(tc, R.color.text_muted));
        tvDetail.setTextSize(12f);
        tvDetail.setPadding(0, dp(6), 0, 0);
        box.addView(tvDetail);

        session.tvStatus = tvStatus;
        session.tvDetail = tvDetail;
        session.dialog = new AlertDialog.Builder(this,
                darkTheme ? androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert
                        : androidx.appcompat.R.style.Theme_AppCompat_Light_Dialog_Alert)
                .setTitle(R.string.pool_net_progress_title)
                .setView(box)
                .setCancelable(false)
                .setNegativeButton(R.string.btn_cancel, (d, w) -> cancelNetworkProvisioning(true))
                .create();
        session.dialog.show();

        renderAccounts();
        if (session.isConcurrentMode()) {
            startConcurrentNetworkProvisioning(session);
        } else {
            runNextNetworkWorker(session);
        }
    }

    private void ensureBackgroundWebViewReady(long accountId, boolean keepInForeground, Runnable onReady) {
        if (isFinishing() || isDestroyed()) return;
        Account a = store != null ? store.findById(accountId) : null;
        if (a == null || a.hibernated) {
            if (onReady != null) onReady.run();
            return;
        }
        boolean alreadyLoaded = Boolean.TRUE.equals(webLoaded.get((int) accountId))
                && webViews.get(accountId) != null;
        WebView wv;
        if (keepInForeground) {
            if (store.getCurrentId() != accountId || currentWebView == null) {
                switchTo(accountId, false);
            }
            wv = webViews.get(accountId);
        } else {
            wv = getOrCreateWebView(a);
            if (wv != null && wv != currentWebView) {
                wv.setFocusable(false);
                wv.setFocusableInTouchMode(false);
                wv.setVisibility(View.INVISIBLE);
                wv.onResume();
                if (currentWebView != null) {
                    currentWebView.bringToFront();
                    currentWebView.requestFocus();
                }
            }
        }
        if (wv == null) {
            // 非 MULTI_PROFILE 模式下跨号预热被隔离拒绝，不得假报已就绪
            if (onReady != null && (isolationManager == null || isolationManager.isMultiProfileActive())) {
                onReady.run();
            }
            return;
        }
        if (alreadyLoaded && MuseUrlHelper.isMusePage(wv.getUrl())) {
            dispatchOnlineRecovery(wv);
            syncAutoApprove(accountId, wv);
            mainHandler.postDelayed(() -> {
                if (!isFinishing() && !isDestroyed() && onReady != null) onReady.run();
            }, 650L);
            return;
        }
        final java.util.concurrent.atomic.AtomicBoolean fired = new java.util.concurrent.atomic.AtomicBoolean(false);
        Runnable once = () -> {
            if (!fired.compareAndSet(false, true)) return;
            if (isFinishing() || isDestroyed()) return;
            WebView readyWv = webViews.get(accountId);
            if (readyWv != null) {
                if (!keepInForeground && readyWv != currentWebView) {
                    readyWv.setFocusable(false);
                    readyWv.setFocusableInTouchMode(false);
                    readyWv.setVisibility(View.INVISIBLE);
                    readyWv.onResume();
                    if (currentWebView != null) {
                        currentWebView.bringToFront();
                        currentWebView.requestFocus();
                    }
                }
                syncAutoApprove(accountId, readyWv);
            } else if (isolationManager != null && !isolationManager.isMultiProfileActive()) {
                return;
            }
            if (onReady != null) onReady.run();
        };
        List<Runnable> list = pendingNetReadyCallbacks.get(accountId);
        if (list == null) {
            list = new ArrayList<>();
            pendingNetReadyCallbacks.put(accountId, list);
        }
        list.add(once);
        mainHandler.postDelayed(once, 9000L);
    }

    private void updateConcurrentProvisionUi(NetworkProvisionSession s) {
        if (s == null || activeNetProvision != s) return;
        int doneCount = s.successCount + s.failedCount;
        int total = s.workerIds.size();
        List<String> runningNames = new ArrayList<>();
        for (WorkerProvisionSlot slot : s.activeSlots.values()) {
            runningNames.add(resolveAccountName(slot.workerId));
        }
        String joined = runningNames.isEmpty() ? "-" : TextUtils.join("、", runningNames);
        updateNetProvisionUi(s,
                getString(R.string.pool_net_concurrent_status_fmt, doneCount, total, runningNames.size(), joined),
                getString(R.string.pool_net_concurrent_detail_fmt, s.concurrency));
    }

    private void startConcurrentNetworkProvisioning(NetworkProvisionSession s) {
        if (activeNetProvision != s) return;
        s.phase = "CONCURRENT";
        updateConcurrentProvisionUi(s);
        ensureBackgroundWebViewReady(s.hubAccountId, true, () -> {
            if (activeNetProvision != s) return;
            pumpConcurrentProvisionSlots(s);
        });
    }

    private void scheduleConcurrentSlotTimeout(NetworkProvisionSession s, WorkerProvisionSlot slot, long timeoutMs, String reason) {
        if (slot.timeoutRunnable != null) {
            mainHandler.removeCallbacks(slot.timeoutRunnable);
        }
        slot.timeoutRunnable = () -> {
            if (activeNetProvision != s || !s.activeSlots.containsKey(slot.slotToken)) return;
            failConcurrentSlot(s, slot, reason);
        };
        mainHandler.postDelayed(slot.timeoutRunnable, timeoutMs);
    }

    private void runOnConcurrentWorkerReady(NetworkProvisionSession s, WorkerProvisionSlot slot, Runnable action) {
        if (activeNetProvision != s || !s.activeSlots.containsKey(slot.slotToken)) return;
        if (slot.workerWebViewReady) {
            action.run();
        } else {
            slot.pendingWorkerAction = action;
        }
    }

    private void pumpConcurrentProvisionSlots(NetworkProvisionSession s) {
        if (activeNetProvision != s) return;
        while (s.activeSlots.size() < s.concurrency && s.nextQueueIdx < s.workerIds.size()) {
            long wid = s.workerIds.get(s.nextQueueIdx++);
            String slotToken = s.runToken + "_w" + wid;
            WorkerProvisionSlot slot = new WorkerProvisionSlot(wid, slotToken);
            s.activeSlots.put(slotToken, slot);
            startConcurrentWorkerSlot(s, slot);
        }
        updateConcurrentProvisionUi(s);
        if (s.activeSlots.isEmpty() && s.nextQueueIdx >= s.workerIds.size()) {
            pendingNetReadyCallbacks.clear();
            if (s.successCount > 0 && !"HUB_ROSTER".equals(s.phase)) {
                startHubSyncRosterPhase(s);
            } else {
                finishNetworkProvisioning(s);
            }
        }
    }

    private void startConcurrentWorkerSlot(NetworkProvisionSession s, WorkerProvisionSlot slot) {
        if (activeNetProvision != s) return;
        long wid = slot.workerId;
        // 同步在底层预热该子号 WebView（主号界面保持在前台不动）
        ensureBackgroundWebViewReady(wid, false, () -> {
            if (activeNetProvision != s || !s.activeSlots.containsKey(slot.slotToken)) return;
            slot.workerWebViewReady = true;
            Runnable pending = slot.pendingWorkerAction;
            slot.pendingWorkerAction = null;
            if (pending != null) pending.run();
        });
        if (s.skipPairWorkerIds.contains(wid) && !s.hubHandle.isEmpty()) {
            startConcurrentSlotGrantTrust(s, slot);
            return;
        }
        MergedPoolStore.MergedAccountPool curPool = mergedPools.getPool(s.poolId);
        MergedPoolStore.PoolMemberStats workerSt = curPool != null ? curPool.memberStats.get(String.valueOf(wid)) : null;
        final String knownWorkerHandle = workerSt != null && workerSt.networkHandle != null ? workerSt.networkHandle : "";
        slot.phase = "HUB_INVITE";
        mergedPools.updateMemberNetworkState(s.poolId, wid, null, null,
                MergedPoolStore.PEER_STATE_PAIRING, "", System.currentTimeMillis());
        scheduleConcurrentSlotTimeout(s, slot, 45_000L, "timeout_hub_invite");
        WebView hubWv = webViews.get(s.hubAccountId);
        if (hubWv == null) {
            failConcurrentSlot(s, slot, "hub_webview_null");
            return;
        }
        hubWv.evaluateJavascript(
                MuseNetworkPoolHelper.buildHubConcurrentInviteScript(
                        slot.slotToken, s.poolId, s.hubAccountId, knownWorkerHandle, s.hubHandle), null);
    }

    private void startConcurrentSlotGrantTrust(NetworkProvisionSession s, WorkerProvisionSlot slot) {
        if (activeNetProvision != s || !s.activeSlots.containsKey(slot.slotToken)) return;
        slot.phase = "WORKER_TRUST";
        mergedPools.updateMemberNetworkState(s.poolId, slot.workerId, null, null,
                MergedPoolStore.PEER_STATE_GRANTING, "", System.currentTimeMillis());
        scheduleConcurrentSlotTimeout(s, slot, 75_000L, "timeout_grant_trust");
        runOnConcurrentWorkerReady(s, slot, () -> {
            if (activeNetProvision != s || !s.activeSlots.containsKey(slot.slotToken)) return;
            WebView wWv = webViews.get(slot.workerId);
            if (wWv == null) {
                failConcurrentSlot(s, slot, "worker_webview_null");
                return;
            }
            syncAutoApprove(slot.workerId, wWv);
            wWv.evaluateJavascript(
                    MuseNetworkPoolHelper.buildWorkerGrantFullTrustScript(
                            slot.slotToken, s.poolId, slot.workerId, s.hubHandle, s.hubDisplayName,
                            s.hubMuseId, slot.relGenId), null);
        });
    }

    private void failConcurrentSlot(NetworkProvisionSession s, WorkerProvisionSlot slot, String reason) {
        if (activeNetProvision != s || slot == null) return;
        if (slot.timeoutRunnable != null) {
            mainHandler.removeCallbacks(slot.timeoutRunnable);
            slot.timeoutRunnable = null;
        }
        if (s.activeSlots.remove(slot.slotToken) == null) return;
        String err = reason == null ? "failed" : reason;
        s.lastFailureReason = err;
        if (slot.workerId > 0L) {
            if (!s.failedWorkerIds.contains(slot.workerId)) s.failedWorkerIds.add(slot.workerId);
            if (mergedPools != null) {
                mergedPools.updateMemberNetworkState(s.poolId, slot.workerId,
                        null, null, MergedPoolStore.PEER_STATE_FAILED, err, System.currentTimeMillis());
            }
        }
        s.failedCount++;
        pumpConcurrentProvisionSlots(s);
    }

    private void handleConcurrentProvisionEvent(NetworkProvisionSession s, WorkerProvisionSlot slot,
                                                long accountId, MergedPoolBridgeHelper.ParsedPoolEvent ev) {
        if (activeNetProvision != s || slot == null || ev == null) return;
        if ("NET_HUB_PEERS_SNAPSHOT".equals(ev.type) && "HUB_INVITE".equals(slot.phase)) {
            slot.hubPeersBefore.clear();
            if (ev.peers != null) slot.hubPeersBefore.addAll(ev.peers);
            return;
        }
        if ("NET_INVITE_CAPTURED".equals(ev.type) && "HUB_INVITE".equals(slot.phase)) {
            MuseNetworkPoolHelper.InviteInfo info = MuseNetworkPoolHelper.parseInviteLink(ev.url);
            slot.inviteUrl = info.url;
            if (ev.relGenId != null && !ev.relGenId.trim().isEmpty()) slot.relGenId = ev.relGenId.trim();
            if (!info.handle.isEmpty()) s.hubHandle = info.handle;
            if (!info.displayName.isEmpty()) s.hubDisplayName = info.displayName;
            if (ev.peers != null && !ev.peers.isEmpty()) {
                slot.hubPeersBefore.clear();
                slot.hubPeersBefore.addAll(ev.peers);
            }
            mergedPools.updateMemberNetworkState(s.poolId, s.hubAccountId,
                    s.hubHandle, s.hubDisplayName, MergedPoolStore.PEER_STATE_HUB, "", System.currentTimeMillis());
            slot.phase = "WORKER_ACCEPT";
            scheduleConcurrentSlotTimeout(s, slot, 75_000L, "timeout_worker_accept");
            runOnConcurrentWorkerReady(s, slot, () -> {
                if (activeNetProvision != s || !s.activeSlots.containsKey(slot.slotToken)) return;
                WebView wWv = webViews.get(slot.workerId);
                if (wWv == null) {
                    failConcurrentSlot(s, slot, "worker_webview_null");
                    return;
                }
                wWv.evaluateJavascript(
                        MuseNetworkPoolHelper.buildWorkerAcceptInviteScript(
                                slot.slotToken, s.poolId, slot.workerId, slot.inviteUrl, s.hubHandle,
                                slot.hubPeersBefore), null);
            });
        } else if ("NET_OPEN_INVITE_URL".equals(ev.type) && "WORKER_ACCEPT".equals(slot.phase)) {
            if (slot.inviteUrlLoadAttempted || slot.inviteUrl.isEmpty()) return;
            slot.inviteUrlLoadAttempted = true;
            WebView wWv = webViews.get(slot.workerId);
            if (wWv == null) {
                failConcurrentSlot(s, slot, "worker_webview_null");
                return;
            }
            Runnable injectAccept = () -> {
                if (activeNetProvision != s || !s.activeSlots.containsKey(slot.slotToken)
                        || !"WORKER_ACCEPT".equals(slot.phase)) return;
                WebView rwv = webViews.get(slot.workerId);
                if (rwv == null) return;
                syncAutoApprove(slot.workerId, rwv);
                rwv.evaluateJavascript(
                        MuseNetworkPoolHelper.buildWorkerAcceptPageScript(
                                slot.slotToken, s.poolId, slot.workerId, slot.inviteUrl, s.hubHandle), null);
            };
            List<Runnable> cbs = pendingNetReadyCallbacks.get(slot.workerId);
            if (cbs == null) {
                cbs = new ArrayList<>();
                pendingNetReadyCallbacks.put(slot.workerId, cbs);
            }
            cbs.add(injectAccept);
            mainHandler.postDelayed(injectAccept, 6000L);
            mainHandler.postDelayed(injectAccept, 14_000L);
            wWv.loadUrl(slot.inviteUrl);
        } else if ("NET_ALREADY_CONNECTED".equals(ev.type)
                && ("HUB_INVITE".equals(slot.phase) || "WORKER_ACCEPT".equals(slot.phase))) {
            if (ev.hubMuseId != null && !ev.hubMuseId.trim().isEmpty()) s.hubMuseId = ev.hubMuseId.trim();
            if ("HUB_INVITE".equals(slot.phase) && ev.acct != null && !ev.acct.trim().isEmpty() && s.hubHandle.isEmpty()) {
                s.hubHandle = ev.acct.trim();
            } else if ("WORKER_ACCEPT".equals(slot.phase)
                    && "rpc_both_sides_already_connected".equals(ev.detail)
                    && ev.acct != null && !ev.acct.trim().isEmpty()
                    && !ev.acct.trim().equalsIgnoreCase(s.hubHandle)) {
                mergedPools.updateMemberNetworkState(s.poolId, slot.workerId,
                        ev.acct.trim(), null, MergedPoolStore.PEER_STATE_GRANTING, "", System.currentTimeMillis());
            }
            mainHandler.postDelayed(() -> {
                if (activeNetProvision == s && s.activeSlots.containsKey(slot.slotToken)) {
                    startConcurrentSlotGrantTrust(s, slot);
                }
            }, 250L);
        } else if ("NET_WORKER_ACCEPTED".equals(ev.type) && "WORKER_ACCEPT".equals(slot.phase)) {
            s.newlyAcceptedWorkers.add(slot.workerId);
            if (ev.hubMuseId != null && !ev.hubMuseId.trim().isEmpty()) s.hubMuseId = ev.hubMuseId.trim();
            if (ev.relGenId != null && !ev.relGenId.trim().isEmpty()) slot.relGenId = ev.relGenId.trim();
            if (ev.workerMuseId != null && !ev.workerMuseId.trim().isEmpty()) slot.workerMuseId = ev.workerMuseId.trim();
            slot.phase = "HUB_CONFIRM";
            scheduleConcurrentSlotTimeout(s, slot, 55_000L, "timeout_hub_connections_verify");
            WebView hubWv = webViews.get(s.hubAccountId);
            if (hubWv == null) {
                failConcurrentSlot(s, slot, "hub_webview_null");
                return;
            }
            hubWv.evaluateJavascript(
                    MuseNetworkPoolHelper.buildHubConcurrentConfirmScript(
                            slot.slotToken, s.poolId, s.hubAccountId,
                            slot.hubPeersBefore, slot.relGenId, slot.workerMuseId), null);
        } else if ("NET_HUB_PAIR_CONFIRMED".equals(ev.type) && "HUB_CONFIRM".equals(slot.phase)) {
            String confirmedHandle = ev.acct != null ? ev.acct.trim() : "";
            s.newlyAcceptedWorkers.add(slot.workerId);
            s.newlyPairedHandles.put(slot.workerId, confirmedHandle);
            if (!confirmedHandle.isEmpty()) {
                mergedPools.updateMemberNetworkState(s.poolId, slot.workerId,
                        confirmedHandle, null, MergedPoolStore.PEER_STATE_GRANTING, "", System.currentTimeMillis());
            }
            mainHandler.postDelayed(() -> {
                if (activeNetProvision == s && s.activeSlots.containsKey(slot.slotToken)) {
                    startConcurrentSlotGrantTrust(s, slot);
                }
            }, 300L);
        } else if ("NET_TRUST_GRANTED".equals(ev.type) && "WORKER_TRUST".equals(slot.phase)) {
            if (slot.timeoutRunnable != null) {
                mainHandler.removeCallbacks(slot.timeoutRunnable);
                slot.timeoutRunnable = null;
            }
            if (s.activeSlots.remove(slot.slotToken) == null) return;
            mergedPools.updateMemberNetworkState(s.poolId, slot.workerId,
                    null, null, MergedPoolStore.PEER_STATE_READY, "", System.currentTimeMillis());
            s.readyWorkerIds.add(slot.workerId);
            s.successCount++;
            pumpConcurrentProvisionSlots(s);
        } else if ("NET_INVITE_FAILED".equals(ev.type) || "NET_STEP_FAILED".equals(ev.type)) {
            failConcurrentSlot(s, slot, ev.detail != null && !ev.detail.isEmpty() ? ev.detail : ev.type);
        }
    }

    private void updateNetProvisionUi(NetworkProvisionSession s, String status, String detail) {
        if (s == null || activeNetProvision != s) return;
        if (s.tvStatus != null) s.tvStatus.setText(status);
        if (s.tvDetail != null) s.tvDetail.setText(detail);
    }

    private void scheduleNetProvisionTimeout(NetworkProvisionSession s, long timeoutMs, String reason) {
        if (s.timeoutRunnable != null) {
            mainHandler.removeCallbacks(s.timeoutRunnable);
        }
        s.timeoutRunnable = () -> {
            if (activeNetProvision != s) return;
            onNetworkWorkerFailed(s, reason);
        };
        mainHandler.postDelayed(s.timeoutRunnable, timeoutMs);
    }

    private void runWhenAccountWebViewReady(NetworkProvisionSession s, long accountId, Runnable action) {
        if (activeNetProvision != s || isFinishing() || isDestroyed()) return;
        pendingNetProvisionAccountId = -1L;
        pendingNetProvisionAction = null;

        boolean alreadyLoaded = Boolean.TRUE.equals(webLoaded.get((int) accountId))
                && webViews.get(accountId) != null;
        if (store.getCurrentId() != accountId || currentWebView == null) {
            switchTo(accountId, false);
        }
        WebView wv = webViews.get(accountId);
        if (wv == null) {
            onNetworkWorkerFailed(s, "webview_unavailable");
            return;
        }
        if (alreadyLoaded && MuseUrlHelper.isMusePage(wv.getUrl())) {
            syncAutoApprove(accountId, wv);
            mainHandler.postDelayed(() -> {
                if (activeNetProvision == s) action.run();
            }, 700L);
        } else {
            pendingNetProvisionAccountId = accountId;
            pendingNetProvisionAction = () -> {
                if (activeNetProvision != s) return;
                WebView readyWv = webViews.get(accountId);
                if (readyWv != null) {
                    syncAutoApprove(accountId, readyWv);
                    mainHandler.postDelayed(() -> {
                        if (activeNetProvision == s) action.run();
                    }, 1800L);
                } else {
                    onNetworkWorkerFailed(s, "webview_lost");
                }
            };
            // 兜底：若页面已就绪但未再次触发 onPageFinished，8 秒后强制继续
            mainHandler.postDelayed(() -> {
                if (activeNetProvision == s && pendingNetProvisionAccountId == accountId && pendingNetProvisionAction != null) {
                    Runnable fb = pendingNetProvisionAction;
                    pendingNetProvisionAccountId = -1L;
                    pendingNetProvisionAction = null;
                    fb.run();
                }
            }, 8000L);
        }
    }

    private void runNextNetworkWorker(NetworkProvisionSession s) {
        if (activeNetProvision != s) return;
        if (s.workerIndex >= s.workerIds.size()) {
            if (s.successCount > 0 && !"HUB_ROSTER".equals(s.phase)) {
                startHubSyncRosterPhase(s);
            } else {
                finishNetworkProvisioning(s);
            }
            return;
        }
        long workerId = s.currentWorkerId();
        String hubName = resolveAccountName(s.hubAccountId);
        String workerName = resolveAccountName(workerId);
        int idx = s.workerIndex + 1;
        int total = s.workerIds.size();

        if (s.skipPairWorkerIds.contains(workerId) && !s.hubHandle.isEmpty()) {
            startWorkerGrantTrustPhase(s);
            return;
        }
        MergedPoolStore.MergedAccountPool curPool = mergedPools.getPool(s.poolId);
        MergedPoolStore.PoolMemberStats workerSt = curPool != null ? curPool.memberStats.get(String.valueOf(workerId)) : null;
        final String knownWorkerHandle = workerSt != null && workerSt.networkHandle != null ? workerSt.networkHandle : "";

        s.phase = "HUB_INVITE";
        s.currentInviteUrl = "";
        s.currentRelGenId = "";
        s.currentWorkerMuseId = "";
        s.hubPeersBeforeWorker.clear();
        s.hubPeersSnapshotReady = false;
        s.hubInviteStartedAtMs = System.currentTimeMillis();
        s.inviteUrlLoadAttempted = false;
        s.initialClipboardSnapshot = readSystemClipboardTextSafe();
        mergedPools.updateMemberNetworkState(s.poolId, workerId, null, null,
                MergedPoolStore.PEER_STATE_PAIRING, "", System.currentTimeMillis());
        updateNetProvisionUi(s,
                getString(R.string.pool_net_step_fmt, idx, total, workerName),
                getString(R.string.pool_net_phase_hub_invite, hubName));
        scheduleNetProvisionTimeout(s, 95_000L, "timeout_hub_invite");
        startHubInviteClipboardFallbackPoll(s);

        runWhenAccountWebViewReady(s, s.hubAccountId, () -> {
            WebView hubWv = webViews.get(s.hubAccountId);
            if (hubWv == null) {
                onNetworkWorkerFailed(s, "hub_webview_null");
                return;
            }
            hubWv.evaluateJavascript(
                    MuseNetworkPoolHelper.buildHubGenerateInviteScript(
                            s.runToken, s.poolId, s.hubAccountId, knownWorkerHandle, s.hubHandle), null);
        });
    }

    private String readSystemClipboardTextSafe() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()) {
                ClipData cd = cm.getPrimaryClip();
                if (cd != null && cd.getItemCount() > 0) {
                    CharSequence cs = cd.getItemAt(0).coerceToText(this);
                    return cs != null ? cs.toString().trim() : "";
                }
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private void stopHubInviteClipboardFallbackPoll(NetworkProvisionSession s) {
        if (s != null && s.clipPollRunnable != null) {
            mainHandler.removeCallbacks(s.clipPollRunnable);
            s.clipPollRunnable = null;
        }
    }

    private void startHubInviteClipboardFallbackPoll(NetworkProvisionSession s) {
        stopHubInviteClipboardFallbackPoll(s);
        s.clipPollRunnable = new Runnable() {
            @Override
            public void run() {
                if (activeNetProvision != s || !"HUB_INVITE".equals(s.phase)) return;
                String clip = readSystemClipboardTextSafe();
                boolean snapshotOk = s.hubPeersSnapshotReady
                        || (System.currentTimeMillis() - s.hubInviteStartedAtMs >= 12_000L);
                if (snapshotOk && !clip.isEmpty() && !clip.equals(s.initialClipboardSnapshot)
                        && MuseNetworkPoolHelper.isInviteUrl(clip)) {
                    stopHubInviteClipboardFallbackPoll(s);
                    MergedPoolBridgeHelper.ParsedPoolEvent fake = new MergedPoolBridgeHelper.ParsedPoolEvent();
                    fake.type = "NET_INVITE_CAPTURED";
                    fake.token = s.runToken;
                    fake.url = clip;
                    handleNetworkProvisionEvent(s.hubAccountId, fake);
                    return;
                }
                mainHandler.postDelayed(this, 700L);
            }
        };
        mainHandler.postDelayed(s.clipPollRunnable, 900L);
    }

    private void startHubSyncRosterPhase(NetworkProvisionSession s) {
        if (activeNetProvision != s) return;
        MergedPoolStore.MergedAccountPool fresh = mergedPools != null ? mergedPools.getPool(s.poolId) : null;
        List<MuseNetworkPoolHelper.WorkerRosterEntry> roster = buildWorkerRosterEntries(fresh);
        if (fresh == null || roster.isEmpty()) {
            finishNetworkProvisioning(s);
            return;
        }
        s.phase = "HUB_ROSTER";
        updateNetProvisionUi(s,
                getString(R.string.pool_net_phase_roster_title),
                getString(R.string.pool_net_phase_roster_detail, resolveAccountName(s.hubAccountId), roster.size()));
        if (s.timeoutRunnable != null) mainHandler.removeCallbacks(s.timeoutRunnable);
        s.timeoutRunnable = () -> {
            if (activeNetProvision == s) finishNetworkProvisioning(s);
        };
        mainHandler.postDelayed(s.timeoutRunnable, 15_000L);

        runWhenAccountWebViewReady(s, s.hubAccountId, () -> {
            WebView hubWv = webViews.get(s.hubAccountId);
            if (hubWv == null) {
                finishNetworkProvisioning(s);
                return;
            }
            hubWv.evaluateJavascript(
                    MuseNetworkPoolHelper.buildHubSyncRosterScript(
                            s.runToken, s.poolId, s.hubAccountId, fresh.name, roster), null);
        });
    }

    private void startWorkerGrantTrustPhase(NetworkProvisionSession s) {
        if (activeNetProvision != s) return;
        long workerId = s.currentWorkerId();
        String workerName = resolveAccountName(workerId);
        int idx = s.workerIndex + 1;
        int total = s.workerIds.size();

        s.phase = "WORKER_TRUST";
        mergedPools.updateMemberNetworkState(s.poolId, workerId, null, null,
                MergedPoolStore.PEER_STATE_GRANTING, "", System.currentTimeMillis());
        updateNetProvisionUi(s,
                getString(R.string.pool_net_step_fmt, idx, total, workerName),
                getString(R.string.pool_net_phase_grant_trust, workerName));
        scheduleNetProvisionTimeout(s, 70_000L, "timeout_grant_trust");

        runWhenAccountWebViewReady(s, workerId, () -> {
            WebView wWv = webViews.get(workerId);
            if (wWv == null) {
                onNetworkWorkerFailed(s, "worker_webview_null");
                return;
            }
            syncAutoApprove(workerId, wWv);
            wWv.evaluateJavascript(
                    MuseNetworkPoolHelper.buildWorkerGrantFullTrustScript(
                            s.runToken, s.poolId, workerId, s.hubHandle, s.hubDisplayName,
                            s.hubMuseId, s.currentRelGenId), null);
        });
    }

    private void dispatchTrustedWebViewBackdropTap(long accountId) {
        WebView wv = webViews.get(accountId);
        if (wv == null || wv.getWidth() <= 0 || wv.getHeight() <= 0) return;
        final float tapX = wv.getWidth() * 0.18f;
        final float tapY = Math.min(dp(115), wv.getHeight() * 0.14f);
        final long downTime = android.os.SystemClock.uptimeMillis();
        android.view.MotionEvent down = android.view.MotionEvent.obtain(
                downTime, downTime, android.view.MotionEvent.ACTION_DOWN, tapX, tapY, 0);
        try {
            wv.dispatchTouchEvent(down);
        } finally {
            down.recycle();
        }
        mainHandler.postDelayed(() -> {
            WebView wv2 = webViews.get(accountId);
            if (wv2 == null || isFinishing() || isDestroyed()) return;
            long upTime = android.os.SystemClock.uptimeMillis();
            android.view.MotionEvent up = android.view.MotionEvent.obtain(
                    downTime, upTime, android.view.MotionEvent.ACTION_UP, tapX, tapY, 0);
            try {
                wv2.dispatchTouchEvent(up);
            } finally {
                up.recycle();
            }
        }, 45L);
        // 同步追加一次 Vaul 抽屉顶部拖动手柄下拉手势（覆盖无关闭按钮且遮罩忽略点击的「批准记录」弹窗）
        mainHandler.postDelayed(() -> dispatchVaulDrawerSwipeDown(accountId), 190L);
    }

    private void dispatchVaulDrawerSwipeDown(long accountId) {
        WebView wv = webViews.get(accountId);
        if (wv == null || wv.getWidth() <= 0 || wv.getHeight() <= 0 || isFinishing() || isDestroyed()) return;
        final float sx = wv.getWidth() * 0.5f;
        final float yStart = wv.getHeight() * 0.25f;
        final float yEnd = wv.getHeight() * 0.86f;
        final int steps = 6;
        final long baseDown = android.os.SystemClock.uptimeMillis();
        android.view.MotionEvent evDown = android.view.MotionEvent.obtain(
                baseDown, baseDown, android.view.MotionEvent.ACTION_DOWN, sx, yStart, 0);
        try {
            wv.dispatchTouchEvent(evDown);
        } finally {
            evDown.recycle();
        }
        for (int i = 1; i <= steps; i++) {
            final int step = i;
            mainHandler.postDelayed(() -> {
                WebView cur = webViews.get(accountId);
                if (cur == null || isFinishing() || isDestroyed()) return;
                float y = yStart + (yEnd - yStart) * (step / (float) steps);
                long now = android.os.SystemClock.uptimeMillis();
                int action = (step == steps)
                        ? android.view.MotionEvent.ACTION_UP
                        : android.view.MotionEvent.ACTION_MOVE;
                android.view.MotionEvent ev = android.view.MotionEvent.obtain(baseDown, now, action, sx, y, 0);
                try {
                    cur.dispatchTouchEvent(ev);
                } finally {
                    ev.recycle();
                }
            }, step * 26L);
        }
    }

    private void handleNetworkProvisionEvent(long accountId, MergedPoolBridgeHelper.ParsedPoolEvent ev) {
        NetworkProvisionSession s = activeNetProvision;
        if (s == null || ev == null) return;
        if (s.isConcurrentMode() && ev.token != null && s.activeSlots.containsKey(ev.token)) {
            handleConcurrentProvisionEvent(s, s.activeSlots.get(ev.token), accountId, ev);
            return;
        }
        if (!s.runToken.equals(ev.token)) return;
        long workerId = s.currentWorkerId();
        String hubName = resolveAccountName(s.hubAccountId);
        String workerName = resolveAccountName(workerId);
        int idx = s.workerIndex + 1;
        int total = s.workerIds.size();

        if ("NET_HUB_PEERS_SNAPSHOT".equals(ev.type) && "HUB_INVITE".equals(s.phase)) {
            s.hubPeersBeforeWorker.clear();
            if (ev.peers != null) s.hubPeersBeforeWorker.addAll(ev.peers);
            s.hubPeersSnapshotReady = true;
            return;
        }
        if ("NET_OPEN_INVITE_URL".equals(ev.type) && "WORKER_ACCEPT".equals(s.phase)) {
            if (s.inviteUrlLoadAttempted || s.currentInviteUrl == null || s.currentInviteUrl.isEmpty()) return;
            s.inviteUrlLoadAttempted = true;
            WebView wWv = webViews.get(workerId);
            if (wWv == null) {
                onNetworkWorkerFailed(s, "worker_webview_null");
                return;
            }
            Runnable injectAcceptPage = () -> {
                if (activeNetProvision != s || !"WORKER_ACCEPT".equals(s.phase)) return;
                WebView readyWv = webViews.get(workerId);
                if (readyWv == null) {
                    onNetworkWorkerFailed(s, "worker_webview_null");
                    return;
                }
                syncAutoApprove(workerId, readyWv);
                readyWv.evaluateJavascript(
                        MuseNetworkPoolHelper.buildWorkerAcceptPageScript(
                                s.runToken, s.poolId, workerId, s.currentInviteUrl, s.hubHandle), null);
            };
            pendingNetProvisionAccountId = workerId;
            pendingNetProvisionAction = injectAcceptPage;
            mainHandler.postDelayed(() -> {
                if (activeNetProvision == s && "WORKER_ACCEPT".equals(s.phase) && s.currentWorkerId() == workerId) {
                    if (pendingNetProvisionAccountId == workerId) {
                        pendingNetProvisionAccountId = -1L;
                        pendingNetProvisionAction = null;
                    }
                    injectAcceptPage.run();
                }
            }, 6000L);
            mainHandler.postDelayed(() -> {
                if (activeNetProvision == s && "WORKER_ACCEPT".equals(s.phase) && s.currentWorkerId() == workerId) {
                    injectAcceptPage.run();
                }
            }, 14_000L);
            wWv.loadUrl(s.currentInviteUrl);
            return;
        }
        if ("NET_INVITE_CAPTURED".equals(ev.type) && "HUB_INVITE".equals(s.phase)) {
            stopHubInviteClipboardFallbackPoll(s);
            MuseNetworkPoolHelper.InviteInfo info = MuseNetworkPoolHelper.parseInviteLink(ev.url);
            s.currentInviteUrl = info.url;
            if (ev.relGenId != null && !ev.relGenId.trim().isEmpty()) {
                s.currentRelGenId = ev.relGenId.trim();
            }
            if (!info.handle.isEmpty()) s.hubHandle = info.handle;
            if (!info.displayName.isEmpty()) s.hubDisplayName = info.displayName;
            if (ev.peers != null && !ev.peers.isEmpty()) {
                s.hubPeersBeforeWorker.clear();
                s.hubPeersBeforeWorker.addAll(ev.peers);
            }
            mergedPools.updateMemberNetworkState(s.poolId, s.hubAccountId,
                    s.hubHandle, s.hubDisplayName, MergedPoolStore.PEER_STATE_HUB, "", System.currentTimeMillis());

            s.phase = "WORKER_ACCEPT";
            updateNetProvisionUi(s,
                    getString(R.string.pool_net_step_fmt, idx, total, workerName),
                    getString(R.string.pool_net_phase_worker_accept, workerName));
            scheduleNetProvisionTimeout(s, 110_000L, "timeout_worker_accept");

            runWhenAccountWebViewReady(s, workerId, () -> {
                WebView wWv = webViews.get(workerId);
                if (wWv == null) {
                    onNetworkWorkerFailed(s, "worker_webview_null");
                    return;
                }
                wWv.evaluateJavascript(
                        MuseNetworkPoolHelper.buildWorkerAcceptInviteScript(
                                s.runToken, s.poolId, workerId, s.currentInviteUrl, s.hubHandle,
                                s.hubPeersBeforeWorker), null);
            });
        } else if ("NET_ALREADY_CONNECTED".equals(ev.type) && ("WORKER_ACCEPT".equals(s.phase) || "HUB_INVITE".equals(s.phase))) {
            stopHubInviteClipboardFallbackPoll(s);
            if (ev.hubMuseId != null && !ev.hubMuseId.trim().isEmpty()) {
                s.hubMuseId = ev.hubMuseId.trim();
            }
            if ("HUB_INVITE".equals(s.phase) && ev.acct != null && !ev.acct.trim().isEmpty() && s.hubHandle.isEmpty()) {
                s.hubHandle = ev.acct.trim();
            } else if ("WORKER_ACCEPT".equals(s.phase)
                    && "rpc_both_sides_already_connected".equals(ev.detail)
                    && ev.acct != null && !ev.acct.trim().isEmpty()
                    && !ev.acct.trim().equalsIgnoreCase(s.hubHandle)) {
                mergedPools.updateMemberNetworkState(s.poolId, workerId,
                        ev.acct.trim(), null, MergedPoolStore.PEER_STATE_GRANTING, "", System.currentTimeMillis());
            }
            if (ev.peers != null && !ev.peers.isEmpty()) {
                s.hubPeersBeforeWorker.clear();
                s.hubPeersBeforeWorker.addAll(ev.peers);
            }
            // 若主号互联列表里恰好只有 1 个尚未分配给其他成员的完整 handle，顺便回填给当前已连子号
            MergedPoolStore.MergedAccountPool curPool = mergedPools.getPool(s.poolId);
            if (curPool != null && !s.hubPeersBeforeWorker.isEmpty()) {
                MergedPoolStore.PoolMemberStats wSt = curPool.memberStats.get(String.valueOf(workerId));
                if (wSt == null || wSt.networkHandle == null || wSt.networkHandle.isEmpty()) {
                    Set<String> assigned = new HashSet<>();
                    if (!s.hubHandle.isEmpty()) assigned.add(s.hubHandle.toLowerCase(Locale.ROOT));
                    for (MergedPoolStore.PoolMemberStats st : curPool.memberStats.values()) {
                        if (st != null && st.networkHandle != null && !st.networkHandle.isEmpty()) {
                            assigned.add(st.networkHandle.toLowerCase(Locale.ROOT));
                        }
                    }
                    List<String> unassigned = new ArrayList<>();
                    for (String p : s.hubPeersBeforeWorker) {
                        if (p != null && !p.trim().isEmpty()
                                && !p.trim().toLowerCase(Locale.ROOT).startsWith("muse1")
                                && !assigned.contains(p.trim().toLowerCase(Locale.ROOT))) {
                            unassigned.add(p.trim());
                        }
                    }
                    if (unassigned.size() == 1) {
                        mergedPools.updateMemberNetworkState(s.poolId, workerId,
                                unassigned.get(0), null, MergedPoolStore.PEER_STATE_GRANTING, "", System.currentTimeMillis());
                    }
                }
            }
            boolean isRpc = ev.detail != null && ev.detail.startsWith("rpc_");
            mainHandler.postDelayed(() -> {
                if (activeNetProvision == s) startWorkerGrantTrustPhase(s);
            }, isRpc ? 250L : ("HUB_INVITE".equals(s.phase) ? 600L : 2000L));
        } else if ("NET_WORKER_ACCEPTED".equals(ev.type) && "WORKER_ACCEPT".equals(s.phase)) {
            if (workerId > 0L) s.newlyAcceptedWorkers.add(workerId);
            if (ev.hubMuseId != null && !ev.hubMuseId.trim().isEmpty()) s.hubMuseId = ev.hubMuseId.trim();
            if (ev.relGenId != null && !ev.relGenId.trim().isEmpty()) s.currentRelGenId = ev.relGenId.trim();
            if (ev.workerMuseId != null && !ev.workerMuseId.trim().isEmpty()) s.currentWorkerMuseId = ev.workerMuseId.trim();
            s.phase = "HUB_CONFIRM";
            updateNetProvisionUi(s,
                    getString(R.string.pool_net_step_fmt, idx, total, workerName),
                    getString(R.string.pool_net_phase_hub_confirm, hubName));
            scheduleNetProvisionTimeout(s, 90_000L, "timeout_hub_connections_verify");

            List<String> beforePeers = new ArrayList<>(s.hubPeersBeforeWorker);
            if (beforePeers.isEmpty()) {
                MergedPoolStore.MergedAccountPool curPool = mergedPools.getPool(s.poolId);
                if (curPool != null) {
                    for (Map.Entry<String, MergedPoolStore.PoolMemberStats> e : curPool.memberStats.entrySet()) {
                        if (String.valueOf(s.hubAccountId).equals(e.getKey())) continue;
                        MergedPoolStore.PoolMemberStats st = e.getValue();
                        if (st != null && MergedPoolStore.PEER_STATE_READY.equals(st.networkPeerState)
                                && st.networkHandle != null && !st.networkHandle.isEmpty()) {
                            beforePeers.add(st.networkHandle);
                        }
                    }
                }
            }
            runWhenAccountWebViewReady(s, s.hubAccountId, () -> {
                WebView hubWv = webViews.get(s.hubAccountId);
                if (hubWv == null) {
                    onNetworkWorkerFailed(s, "hub_webview_null");
                    return;
                }
                syncAutoApprove(s.hubAccountId, hubWv);
                hubWv.evaluateJavascript(
                        MuseNetworkPoolHelper.buildHubWatchPairConfirmScript(
                                s.runToken, s.poolId, s.hubAccountId, beforePeers,
                                s.currentRelGenId, s.currentWorkerMuseId), null);
            });
        } else if ("NET_HUB_PAIR_CONFIRMED".equals(ev.type) && "HUB_CONFIRM".equals(s.phase)) {
            String confirmedHandle = ev.acct != null ? ev.acct.trim() : "";
            if (workerId > 0L) {
                s.newlyAcceptedWorkers.add(workerId);
                s.newlyPairedHandles.put(workerId, confirmedHandle);
            }
            if (!confirmedHandle.isEmpty()) {
                mergedPools.updateMemberNetworkState(s.poolId, workerId,
                        confirmedHandle, null, MergedPoolStore.PEER_STATE_GRANTING, "", System.currentTimeMillis());
            }
            boolean isRpcConfirm = ev.detail != null && ev.detail.startsWith("rpc_");
            mainHandler.postDelayed(() -> {
                if (activeNetProvision == s) startWorkerGrantTrustPhase(s);
            }, isRpcConfirm ? 300L : 3500L);
        } else if ("NET_TRUST_GRANTED".equals(ev.type) && "WORKER_TRUST".equals(s.phase)) {
            if (s.timeoutRunnable != null) {
                mainHandler.removeCallbacks(s.timeoutRunnable);
                s.timeoutRunnable = null;
            }
            mergedPools.updateMemberNetworkState(s.poolId, workerId,
                    null, null, MergedPoolStore.PEER_STATE_READY, "", System.currentTimeMillis());
            if (workerId > 0L) s.readyWorkerIds.add(workerId);
            s.successCount++;
            s.workerIndex++;
            runNextNetworkWorker(s);
        } else if ("NET_ROSTER_SYNCED".equals(ev.type) && "HUB_ROSTER".equals(s.phase)) {
            finishNetworkProvisioning(s);
        } else if ("NET_INVITE_FAILED".equals(ev.type) || "NET_STEP_FAILED".equals(ev.type)) {
            onNetworkWorkerFailed(s, ev.detail != null && !ev.detail.isEmpty() ? ev.detail : ev.type);
        }
    }

    private void onNetworkWorkerFailed(NetworkProvisionSession s, String reason) {
        if (activeNetProvision != s) return;
        stopHubInviteClipboardFallbackPoll(s);
        if (s.timeoutRunnable != null) {
            mainHandler.removeCallbacks(s.timeoutRunnable);
            s.timeoutRunnable = null;
        }
        long workerId = s.currentWorkerId();
        String err = reason == null ? "failed" : reason;
        s.lastFailureReason = err;
        if (workerId > 0L) {
            if (!s.failedWorkerIds.contains(workerId)) s.failedWorkerIds.add(workerId);
            if (mergedPools != null) {
                mergedPools.updateMemberNetworkState(s.poolId, workerId,
                        null, null, MergedPoolStore.PEER_STATE_FAILED, err, System.currentTimeMillis());
            }
        }
        s.failedCount++;
        s.workerIndex++;
        runNextNetworkWorker(s);
    }

    private void finishNetworkProvisioning(NetworkProvisionSession s) {
        if (activeNetProvision != s) return;
        stopHubInviteClipboardFallbackPoll(s);
        if (s.timeoutRunnable != null) {
            mainHandler.removeCallbacks(s.timeoutRunnable);
            s.timeoutRunnable = null;
        }
        for (WorkerProvisionSlot slot : s.activeSlots.values()) {
            if (slot.timeoutRunnable != null) {
                mainHandler.removeCallbacks(slot.timeoutRunnable);
                slot.timeoutRunnable = null;
            }
        }
        s.activeSlots.clear();
        pendingNetReadyCallbacks.clear();
        pendingNetProvisionAccountId = -1L;
        pendingNetProvisionAction = null;
        activeNetProvision = null;
        if (s.dialog != null) {
            try {
                s.dialog.dismiss();
            } catch (Exception ignored) {
            }
            s.dialog = null;
        }
        if (s.rollbackOnEmptySuccess && s.successCount == 0 && mergedPools != null) {
            List<UnpairTarget> rollbackTargets = collectResidualRollbackTargets(s, false);
            rollbackFailedNewPool(s);
            Runnable doneToast = () -> toast(getString(R.string.pool_net_create_failed_rollback_fmt,
                    formatNetworkError(s.lastFailureReason)));
            if (!rollbackTargets.isEmpty()) {
                startNetworkUnpairTargetsFlow(s.poolId, s.hubAccountId, s.hubHandle,
                        !s.hubDisplayName.isEmpty() ? s.hubDisplayName : resolveAccountName(s.hubAccountId),
                        rollbackTargets, getString(R.string.pool_net_rollback_unpair_title), () -> {
                            if (store.getCurrentId() != s.hubAccountId || currentWebView == null) {
                                switchTo(s.hubAccountId, false);
                            }
                            renderAccounts();
                            refreshMergedPoolBar();
                            doneToast.run();
                        });
            } else {
                doneToast.run();
            }
            return;
        }
        List<UnpairTarget> partialRollbackTargets = collectResidualRollbackTargets(s, true);
        if (s.rollbackOnEmptySuccess && s.successCount > 0 && !s.failedWorkerIds.isEmpty() && mergedPools != null) {
            MergedPoolStore.MergedAccountPool cur = mergedPools.getPool(s.poolId);
            if (cur != null) {
                List<Long> kept = new ArrayList<>();
                for (Long id : cur.memberAccountIds) {
                    if (id != null && !s.failedWorkerIds.contains(id)) kept.add(id);
                }
                if (kept.size() >= 2) {
                    try {
                        mergedPools.updatePoolMembers(cur.id, cur.name, kept,
                                buildPoolAccountNameMap(cur), System.currentTimeMillis());
                        for (Long fid : s.failedWorkerIds) {
                            WebView fwv = webViews.snapshot().get(fid);
                            if (fwv != null) fwv.evaluateJavascript(MergedPoolBridgeHelper.buildStopScript(), null);
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        if (mergedPools != null) {
            mergedPools.recomputePoolNetworkStatus(s.poolId);
            mergedPools.setPoolActiveMember(s.poolId, s.hubAccountId);
        }
        if (store.getCurrentId() != s.hubAccountId || currentWebView == null) {
            switchTo(s.hubAccountId, false);
        }
        // 确保主号与各子号 WebView 保持后台自动审批在线
        for (Long id : s.workerIds) {
            if (s.rollbackOnEmptySuccess && s.failedWorkerIds.contains(id)) continue;
            WebView wv = webViews.get(id);
            if (wv != null) {
                wv.setVisibility(View.INVISIBLE);
                wv.onResume();
            }
        }
        syncLoadedApprovals();
        renderAccounts();
        refreshMergedPoolBar();
        Runnable showSummaryToast = () -> {
            if (s.failedCount == 0) {
                toast(getString(R.string.pool_net_done_ok_fmt, s.successCount));
            } else if (s.rollbackOnEmptySuccess) {
                toast(getString(R.string.pool_net_create_partial_trimmed_fmt, s.successCount, s.failedCount));
            } else {
                toast(getString(R.string.pool_net_done_partial_fmt, s.successCount, s.failedCount));
            }
        };
        if (!partialRollbackTargets.isEmpty()) {
            startNetworkUnpairTargetsFlow(s.poolId, s.hubAccountId, s.hubHandle,
                    !s.hubDisplayName.isEmpty() ? s.hubDisplayName : resolveAccountName(s.hubAccountId),
                    partialRollbackTargets, getString(R.string.pool_net_rollback_unpair_title), () -> {
                        if (store.getCurrentId() != s.hubAccountId || currentWebView == null) {
                            switchTo(s.hubAccountId, false);
                        }
                        renderAccounts();
                        refreshMergedPoolBar();
                        showSummaryToast.run();
                    });
        } else {
            showSummaryToast.run();
        }
    }

    /**
     * 收集本次组网会话中已触发配对（S2接受或S3确认）但最终未留存/未就绪的子号，
     * 用于自动撤回残留的 Muse Network 互联，防止多号合并失败或中途取消后留下孤立连接。
     * 仅针对本次会话新建的互联，绝不误删组网前原本就存在的老连接。
     */
    private List<UnpairTarget> collectResidualRollbackTargets(NetworkProvisionSession s, boolean excludeReady) {
        List<UnpairTarget> out = new ArrayList<>();
        if (s == null) return out;
        Set<Long> candidates = new LinkedHashSet<>();
        candidates.addAll(s.newlyAcceptedWorkers);
        candidates.addAll(s.newlyPairedHandles.keySet());
        MergedPoolStore.MergedAccountPool pool = mergedPools != null ? mergedPools.getPool(s.poolId) : null;
        for (Long wid : candidates) {
            if (wid == null || wid == s.hubAccountId) continue;
            if (excludeReady && s.readyWorkerIds.contains(wid)) continue;
            String handle = s.newlyPairedHandles.get(wid);
            if ((handle == null || handle.isEmpty()) && pool != null) {
                MergedPoolStore.PoolMemberStats st = pool.memberStats.get(String.valueOf(wid));
                if (st != null && st.networkHandle != null) handle = st.networkHandle;
            }
            if (handle == null) handle = "";
            String dname = resolveAccountName(wid);
            if (!handle.isEmpty() || !s.hubHandle.isEmpty()) {
                out.add(new UnpairTarget(wid, handle, dname));
            }
        }
        return out;
    }

    private void rollbackFailedNewPool(NetworkProvisionSession s) {
        if (s == null || mergedPools == null) return;
        MergedPoolStore.MergedAccountPool p = mergedPools.getPool(s.poolId);
        List<Long> members = p != null ? new ArrayList<>(p.memberAccountIds) : new ArrayList<>();
        mergedPools.deletePool(s.poolId);
        syncLoadedApprovals();
        for (Long id : members) {
            WebView wv = webViews.snapshot().get(id);
            if (wv != null) wv.evaluateJavascript(MergedPoolBridgeHelper.buildStopScript(), null);
        }
        if (store.getCurrentId() != s.hubAccountId || currentWebView == null) {
            switchTo(s.hubAccountId, false);
        }
        renderAccounts();
        refreshMergedPoolBar();
    }

    private void cancelNetworkProvisioning(boolean showToast) {
        NetworkProvisionSession s = activeNetProvision;
        pendingNetProvisionAccountId = -1L;
        pendingNetProvisionAction = null;
        if (s == null) return;
        activeNetProvision = null;
        stopHubInviteClipboardFallbackPoll(s);
        if (s.timeoutRunnable != null) {
            mainHandler.removeCallbacks(s.timeoutRunnable);
            s.timeoutRunnable = null;
        }
        for (WorkerProvisionSlot slot : s.activeSlots.values()) {
            if (slot.timeoutRunnable != null) {
                mainHandler.removeCallbacks(slot.timeoutRunnable);
                slot.timeoutRunnable = null;
            }
        }
        s.activeSlots.clear();
        pendingNetReadyCallbacks.clear();
        if (s.dialog != null) {
            try {
                s.dialog.dismiss();
            } catch (Exception ignored) {
            }
            s.dialog = null;
        }
        String stopJs = MuseNetworkPoolHelper.buildStopProvisionScript();
        for (WebView wv : webViews.snapshot().values()) {
            if (wv != null) wv.evaluateJavascript(stopJs, null);
        }
        if (s.rollbackOnEmptySuccess && s.successCount == 0 && mergedPools != null) {
            List<UnpairTarget> rollbackTargets = showToast ? collectResidualRollbackTargets(s, false) : Collections.emptyList();
            rollbackFailedNewPool(s);
            if (!rollbackTargets.isEmpty()) {
                startNetworkUnpairTargetsFlow(s.poolId, s.hubAccountId, s.hubHandle,
                        !s.hubDisplayName.isEmpty() ? s.hubDisplayName : resolveAccountName(s.hubAccountId),
                        rollbackTargets, getString(R.string.pool_net_rollback_unpair_title), () -> {
                            if (store.getCurrentId() != s.hubAccountId || currentWebView == null) {
                                switchTo(s.hubAccountId, false);
                            }
                            renderAccounts();
                            refreshMergedPoolBar();
                            toast(getString(R.string.pool_net_create_cancelled_rollback));
                        });
            } else if (showToast) {
                toast(getString(R.string.pool_net_create_cancelled_rollback));
            }
            return;
        }
        List<UnpairTarget> cancelRollbackTargets = showToast ? collectResidualRollbackTargets(s, true) : Collections.emptyList();
        if (s.rollbackOnEmptySuccess && s.successCount > 0 && mergedPools != null) {
            MergedPoolStore.MergedAccountPool cur = mergedPools.getPool(s.poolId);
            if (cur != null) {
                List<Long> kept = new ArrayList<>();
                for (Long id : cur.memberAccountIds) {
                    if (id != null && (id == s.hubAccountId || s.readyWorkerIds.contains(id))) kept.add(id);
                }
                if (kept.size() >= 2 && kept.size() < cur.memberAccountIds.size()) {
                    try {
                        mergedPools.updatePoolMembers(cur.id, cur.name, kept,
                                buildPoolAccountNameMap(cur), System.currentTimeMillis());
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        if (mergedPools != null) {
            mergedPools.recomputePoolNetworkStatus(s.poolId);
        }
        renderAccounts();
        refreshMergedPoolBar();
        syncLoadedApprovals();
        if (!cancelRollbackTargets.isEmpty()) {
            startNetworkUnpairTargetsFlow(s.poolId, s.hubAccountId, s.hubHandle,
                    !s.hubDisplayName.isEmpty() ? s.hubDisplayName : resolveAccountName(s.hubAccountId),
                    cancelRollbackTargets, getString(R.string.pool_net_rollback_unpair_title), () -> {
                        if (store.getCurrentId() != s.hubAccountId || currentWebView == null) {
                            switchTo(s.hubAccountId, false);
                        }
                        renderAccounts();
                        refreshMergedPoolBar();
                        toast(getString(R.string.pool_net_cancelled));
                    });
        } else if (showToast) {
            toast(getString(R.string.pool_net_cancelled));
        }
    }

    // ---------- 退出工作组 / 移出成员 / 更换主号 自动解除 Muse Network 互联 ----------

    private static final class UnpairTarget {
        final long accountId;
        final String handle;
        final String displayName;

        UnpairTarget(long accountId, String handle, String displayName) {
            this.accountId = accountId;
            this.handle = handle == null ? "" : handle;
            this.displayName = displayName == null ? "" : displayName;
        }
    }

    private static final class UnpairSlot {
        final UnpairTarget target;
        final String slotToken;
        boolean workerPhase;
        Runnable timeoutRunnable;

        UnpairSlot(UnpairTarget target, String slotToken) {
            this.target = target;
            this.slotToken = slotToken;
        }
    }

    private static final class NetworkUnpairSession {
        final String runToken;
        final String poolId;
        final long hubAccountId;
        final String hubHandle;
        final String hubDisplayName;
        final List<UnpairTarget> targets;
        final Runnable onComplete;
        final int concurrency;
        final Map<String, UnpairSlot> activeUnpairSlots = new LinkedHashMap<>();
        int index;
        int nextQueueIdx;
        int completedCount;
        boolean cleanupWorkerSide;
        AlertDialog dialog;
        TextView tvStatus;
        TextView tvDetail;
        Runnable timeoutRunnable;

        NetworkUnpairSession(String runToken, String poolId, long hubAccountId,
                             String hubHandle, String hubDisplayName,
                             List<UnpairTarget> targets, Runnable onComplete, int concurrency) {
            this.runToken = runToken;
            this.poolId = poolId;
            this.hubAccountId = hubAccountId;
            this.hubHandle = hubHandle == null ? "" : hubHandle.trim();
            this.hubDisplayName = hubDisplayName == null ? "" : hubDisplayName.trim();
            this.targets = targets;
            this.onComplete = onComplete;
            this.concurrency = AccountsStore.clampNetworkConcurrency(concurrency);
        }

        boolean isConcurrentMode() {
            return concurrency > 1 && targets.size() >= 2;
        }

        boolean involvesAccount(long id) {
            if (id == hubAccountId) return true;
            for (UnpairTarget t : targets) if (t.accountId == id) return true;
            return false;
        }
    }

    private void startNetworkUnpairFlow(MergedPoolStore.MergedAccountPool pool, long hubAccountId,
                                        List<Long> workerAccountIds, String dialogTitle, Runnable onFinished) {
        if (pool == null || workerAccountIds == null || workerAccountIds.isEmpty()) {
            if (onFinished != null) onFinished.run();
            return;
        }
        cancelNetworkProvisioning(false);
        cancelNetworkUnpair(false);

        List<UnpairTarget> targets = new ArrayList<>();
        for (Long wid : workerAccountIds) {
            if (wid == null || wid == hubAccountId) continue;
            MergedPoolStore.PoolMemberStats st = pool.memberStats.get(String.valueOf(wid));
            String handle = st != null && st.networkHandle != null ? st.networkHandle : "";
            String dname = st != null && st.networkDisplayName != null && !st.networkDisplayName.isEmpty()
                    ? st.networkDisplayName : resolveAccountName(wid);
            // 若该子号曾配对过或工作组已启用互联，则自动执行解除
            if (pool.networkEnabled || !handle.isEmpty()
                    || (st != null && MergedPoolStore.PEER_STATE_READY.equals(st.networkPeerState))) {
                targets.add(new UnpairTarget(wid, handle, dname));
            }
        }
        if (targets.isEmpty()) {
            if (onFinished != null) onFinished.run();
            return;
        }

        MergedPoolStore.PoolMemberStats hubSt = pool.memberStats.get(String.valueOf(hubAccountId));
        String hubHandle = hubSt != null && hubSt.networkHandle != null ? hubSt.networkHandle : "";
        String hubDisplayName = hubSt != null && hubSt.networkDisplayName != null && !hubSt.networkDisplayName.isEmpty()
                ? hubSt.networkDisplayName : resolveAccountName(hubAccountId);
        startNetworkUnpairTargetsFlow(pool.id, hubAccountId, hubHandle, hubDisplayName, targets, dialogTitle, onFinished);
    }

    private void startNetworkUnpairTargetsFlow(String poolId, long hubAccountId,
                                               String hubHandle, String hubDisplayName,
                                               List<UnpairTarget> targets, String dialogTitle, Runnable onFinished) {
        if (targets == null || targets.isEmpty()) {
            if (onFinished != null) onFinished.run();
            return;
        }
        cancelNetworkUnpair(false);
        if (drawerLayout != null && drawerContent != null && drawerLayout.isDrawerOpen(drawerContent)) {
            drawerLayout.closeDrawer(drawerContent);
        }

        String token = "unpair_" + System.currentTimeMillis() + "_" + (int) (Math.random() * 10000);
        NetworkUnpairSession s = new NetworkUnpairSession(token, poolId, hubAccountId, hubHandle, hubDisplayName,
                targets, onFinished, AccountsStore.clampNetworkConcurrency(networkConcurrency));
        activeNetUnpair = s;
        syncLoadedApprovals();

        Context tc = themedContext();
        LinearLayout box = new LinearLayout(tc);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(14), dp(20), dp(8));

        TextView tvStatus = new TextView(tc);
        tvStatus.setTextColor(ContextCompat.getColor(tc, R.color.text_primary));
        tvStatus.setTextSize(14f);
        tvStatus.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(tvStatus);

        TextView tvDetail = new TextView(tc);
        tvDetail.setTextColor(ContextCompat.getColor(tc, R.color.text_muted));
        tvDetail.setTextSize(12f);
        tvDetail.setPadding(0, dp(6), 0, 0);
        box.addView(tvDetail);

        s.tvStatus = tvStatus;
        s.tvDetail = tvDetail;
        s.dialog = new AlertDialog.Builder(this,
                darkTheme ? androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert
                        : androidx.appcompat.R.style.Theme_AppCompat_Light_Dialog_Alert)
                .setTitle(dialogTitle)
                .setView(box)
                .setCancelable(false)
                .setNeutralButton(R.string.pool_net_unpair_skip_btn, (d, w) -> finishNetworkUnpair(s, true))
                .setNegativeButton(R.string.btn_cancel, (d, w) -> cancelNetworkUnpair(true))
                .create();
        s.dialog.show();

        if (s.isConcurrentMode()) {
            startConcurrentNetworkUnpair(s);
        } else {
            runNextNetworkUnpair(s);
        }
    }

    private void startConcurrentNetworkUnpair(NetworkUnpairSession s) {
        if (activeNetUnpair != s) return;
        if (s.tvStatus != null) {
            s.tvStatus.setText(getString(R.string.pool_net_unpair_step_fmt, 1, s.targets.size(),
                    resolveAccountName(s.targets.get(0).accountId)));
        }
        if (s.tvDetail != null) {
            s.tvDetail.setText(getString(R.string.pool_net_unpair_concurrent_detail_fmt,
                    Math.min(s.concurrency, s.targets.size())));
        }
        ensureBackgroundWebViewReady(s.hubAccountId, true, () -> {
            if (activeNetUnpair != s) return;
            pumpConcurrentUnpairSlots(s);
        });
    }

    private void pumpConcurrentUnpairSlots(NetworkUnpairSession s) {
        if (activeNetUnpair != s) return;
        while (s.activeUnpairSlots.size() < s.concurrency && s.nextQueueIdx < s.targets.size()) {
            UnpairTarget t = s.targets.get(s.nextQueueIdx++);
            String slotToken = s.runToken + "_u" + t.accountId;
            UnpairSlot slot = new UnpairSlot(t, slotToken);
            s.activeUnpairSlots.put(slotToken, slot);
            startConcurrentUnpairSlot(s, slot);
        }
        if (s.tvStatus != null) {
            List<String> names = new ArrayList<>();
            for (UnpairSlot sl : s.activeUnpairSlots.values()) names.add(resolveAccountName(sl.target.accountId));
            s.tvStatus.setText(getString(R.string.pool_net_concurrent_status_fmt,
                    s.completedCount, s.targets.size(), names.size(),
                    names.isEmpty() ? "-" : TextUtils.join("、", names)));
        }
        if (s.activeUnpairSlots.isEmpty() && s.nextQueueIdx >= s.targets.size()) {
            finishNetworkUnpair(s, true);
        }
    }

    private void startConcurrentUnpairSlot(NetworkUnpairSession s, UnpairSlot slot) {
        if (activeNetUnpair != s) return;
        UnpairTarget t = slot.target;
        slot.workerPhase = false;
        if (slot.timeoutRunnable != null) mainHandler.removeCallbacks(slot.timeoutRunnable);
        slot.timeoutRunnable = () -> finishConcurrentUnpairSlot(s, slot);
        mainHandler.postDelayed(slot.timeoutRunnable, 22_000L);
        if (!t.handle.isEmpty() || s.hubHandle.isEmpty()) {
            WebView hubWv = webViews.get(s.hubAccountId);
            if (hubWv == null) {
                finishConcurrentUnpairSlot(s, slot);
                return;
            }
            hubWv.evaluateJavascript(
                    MuseNetworkPoolHelper.buildHubConcurrentDisconnectScript(
                            slot.slotToken, s.poolId, s.hubAccountId, t.handle, t.displayName), null);
        } else {
            runConcurrentUnpairWorkerCleanup(s, slot);
        }
    }

    private void runConcurrentUnpairWorkerCleanup(NetworkUnpairSession s, UnpairSlot slot) {
        if (activeNetUnpair != s || !s.activeUnpairSlots.containsKey(slot.slotToken)) return;
        slot.workerPhase = true;
        if (slot.timeoutRunnable != null) mainHandler.removeCallbacks(slot.timeoutRunnable);
        slot.timeoutRunnable = () -> finishConcurrentUnpairSlot(s, slot);
        mainHandler.postDelayed(slot.timeoutRunnable, 16_000L);
        ensureBackgroundWebViewReady(slot.target.accountId, false, () -> {
            if (activeNetUnpair != s || !s.activeUnpairSlots.containsKey(slot.slotToken)) return;
            WebView wWv = webViews.get(slot.target.accountId);
            if (wWv == null) {
                finishConcurrentUnpairSlot(s, slot);
                return;
            }
            wWv.evaluateJavascript(
                    MuseNetworkPoolHelper.buildDisconnectPeerRpcOnlyScript(
                            slot.slotToken, s.poolId, slot.target.accountId, s.hubHandle, s.hubDisplayName), null);
        });
    }

    private void finishConcurrentUnpairSlot(NetworkUnpairSession s, UnpairSlot slot) {
        if (activeNetUnpair != s || slot == null) return;
        if (slot.timeoutRunnable != null) {
            mainHandler.removeCallbacks(slot.timeoutRunnable);
            slot.timeoutRunnable = null;
        }
        if (s.activeUnpairSlots.remove(slot.slotToken) == null) return;
        if (mergedPools != null && mergedPools.getPool(s.poolId) != null) {
            mergedPools.updateMemberNetworkState(s.poolId, slot.target.accountId, null, null,
                    MergedPoolStore.PEER_STATE_NONE, "", System.currentTimeMillis());
        }
        s.completedCount++;
        pumpConcurrentUnpairSlots(s);
    }

    private void handleConcurrentUnpairEvent(NetworkUnpairSession s, UnpairSlot slot,
                                             long accountId, MergedPoolBridgeHelper.ParsedPoolEvent ev) {
        if (activeNetUnpair != s || slot == null) return;
        if (!slot.workerPhase && accountId == s.hubAccountId && !s.hubHandle.isEmpty()) {
            runConcurrentUnpairWorkerCleanup(s, slot);
            return;
        }
        finishConcurrentUnpairSlot(s, slot);
    }

    private void runNextNetworkUnpair(NetworkUnpairSession s) {
        if (activeNetUnpair != s) return;
        if (s.index >= s.targets.size()) {
            finishNetworkUnpair(s, true);
            return;
        }
        UnpairTarget t = s.targets.get(s.index);
        // 优先在主号侧移除子号 handle；主号断开后，若已知主号 handle，再对称在子号侧做快速纯 RPC 清理（消除半开残留与前端缓存）。
        final boolean runOnWorkerSide = s.cleanupWorkerSide || (t.handle.isEmpty() && !s.hubHandle.isEmpty());
        final long executorAccountId = runOnWorkerSide ? t.accountId : s.hubAccountId;
        final String peerHandleToRemove = runOnWorkerSide ? s.hubHandle : t.handle;
        final String peerNameToRemove = runOnWorkerSide ? s.hubDisplayName : t.displayName;
        String label = !t.handle.isEmpty() ? (resolveAccountName(t.accountId) + " (" + t.handle + ")")
                : resolveAccountName(t.accountId);
        if (s.tvStatus != null) {
            s.tvStatus.setText(getString(R.string.pool_net_unpair_step_fmt, s.index + 1, s.targets.size(), label));
        }
        if (s.tvDetail != null) {
            s.tvDetail.setText(getString(R.string.pool_net_unpair_detail, resolveAccountName(executorAccountId)));
        }
        if (s.timeoutRunnable != null) mainHandler.removeCallbacks(s.timeoutRunnable);
        final boolean isWorkerCleanup = s.cleanupWorkerSide;
        s.timeoutRunnable = () -> {
            if (activeNetUnpair != s) return;
            s.cleanupWorkerSide = false;
            s.index++;
            runNextNetworkUnpair(s);
        };
        mainHandler.postDelayed(s.timeoutRunnable, isWorkerCleanup ? 15_000L : 95_000L);

        boolean alreadyLoaded = Boolean.TRUE.equals(webLoaded.get((int) executorAccountId))
                && webViews.get(executorAccountId) != null;
        if (store.getCurrentId() != executorAccountId || currentWebView == null) {
            switchTo(executorAccountId, false);
        }
        WebView execWv = webViews.get(executorAccountId);
        if (execWv == null) {
            s.cleanupWorkerSide = false;
            s.index++;
            runNextNetworkUnpair(s);
            return;
        }
        Runnable fire = () -> {
            if (activeNetUnpair != s) return;
            WebView wv = webViews.get(executorAccountId);
            if (wv == null) {
                s.cleanupWorkerSide = false;
                s.index++;
                runNextNetworkUnpair(s);
                return;
            }
            if (isWorkerCleanup) {
                wv.evaluateJavascript(
                        MuseNetworkPoolHelper.buildDisconnectPeerRpcOnlyScript(
                                s.runToken, s.poolId, executorAccountId, peerHandleToRemove, peerNameToRemove), null);
            } else {
                syncAutoApprove(executorAccountId, wv);
                wv.evaluateJavascript(
                        MuseNetworkPoolHelper.buildDisconnectPeerScript(
                                s.runToken, s.poolId, executorAccountId, peerHandleToRemove, peerNameToRemove), null);
            }
        };
        if (alreadyLoaded && MuseUrlHelper.isMusePage(execWv.getUrl())) {
            mainHandler.postDelayed(fire, 600L);
        } else {
            pendingNetProvisionAccountId = executorAccountId;
            pendingNetProvisionAction = fire;
            mainHandler.postDelayed(() -> {
                if (activeNetUnpair == s && pendingNetProvisionAccountId == executorAccountId && pendingNetProvisionAction != null) {
                    Runnable fb = pendingNetProvisionAction;
                    pendingNetProvisionAccountId = -1L;
                    pendingNetProvisionAction = null;
                    fb.run();
                }
            }, 8000L);
        }
    }

    private void handleNetworkUnpairEvent(long accountId, MergedPoolBridgeHelper.ParsedPoolEvent ev) {
        NetworkUnpairSession s = activeNetUnpair;
        if (s == null || ev == null) return;
        if (s.isConcurrentMode() && ev.token != null && s.activeUnpairSlots.containsKey(ev.token)) {
            handleConcurrentUnpairEvent(s, s.activeUnpairSlots.get(ev.token), accountId, ev);
            return;
        }
        if (!s.runToken.equals(ev.token)) return;
        if (s.timeoutRunnable != null) {
            mainHandler.removeCallbacks(s.timeoutRunnable);
            s.timeoutRunnable = null;
        }
        if (s.index >= 0 && s.index < s.targets.size()) {
            UnpairTarget t = s.targets.get(s.index);
            if (mergedPools != null && mergedPools.getPool(s.poolId) != null) {
                mergedPools.updateMemberNetworkState(s.poolId, t.accountId, null, null,
                        MergedPoolStore.PEER_STATE_NONE, "", System.currentTimeMillis());
            }
            // 主号侧断连完成后，再对称对子号做一次纯 RPC 清理，消除子号端残留的半开连接与前端缓存
            if (!s.cleanupWorkerSide && accountId == s.hubAccountId && !s.hubHandle.isEmpty()) {
                s.cleanupWorkerSide = true;
                runNextNetworkUnpair(s);
                return;
            }
        }
        s.cleanupWorkerSide = false;
        s.index++;
        runNextNetworkUnpair(s);
    }

    private void finishNetworkUnpair(NetworkUnpairSession s, boolean runCallback) {
        if (activeNetUnpair != s) return;
        activeNetUnpair = null;
        pendingNetProvisionAccountId = -1L;
        pendingNetProvisionAction = null;
        if (s.timeoutRunnable != null) {
            mainHandler.removeCallbacks(s.timeoutRunnable);
            s.timeoutRunnable = null;
        }
        for (UnpairSlot sl : s.activeUnpairSlots.values()) {
            if (sl.timeoutRunnable != null) {
                mainHandler.removeCallbacks(sl.timeoutRunnable);
                sl.timeoutRunnable = null;
            }
        }
        s.activeUnpairSlots.clear();
        pendingNetReadyCallbacks.clear();
        if (s.dialog != null) {
            try {
                s.dialog.dismiss();
            } catch (Exception ignored) {
            }
            s.dialog = null;
        }
        String stopJs = MuseNetworkPoolHelper.buildStopProvisionScript();
        WebView hubWv = webViews.get(s.hubAccountId);
        if (hubWv != null) hubWv.evaluateJavascript(stopJs, null);
        for (UnpairTarget t : s.targets) {
            if (t == null) continue;
            WebView wv = webViews.get(t.accountId);
            if (wv != null && wv != hubWv) wv.evaluateJavascript(stopJs, null);
        }
        if (runCallback && s.onComplete != null) {
            s.onComplete.run();
        }
        syncLoadedApprovals();
    }

    private void cancelNetworkUnpair(boolean showToast) {
        NetworkUnpairSession s = activeNetUnpair;
        if (s == null) return;
        finishNetworkUnpair(s, false);
        if (showToast) toast(getString(R.string.pool_net_unpair_cancelled));
    }

    private void confirmDissolveMergedPool(MergedPoolStore.MergedAccountPool pool) {
        if (mergedPools == null) return;
        long hubId = MergedPoolStore.resolveHubAccountId(pool);
        List<Long> workers = new ArrayList<>();
        for (Long id : pool.memberAccountIds) {
            if (id != null && id != hubId) workers.add(id);
        }
        Runnable doDissolve = () -> {
            for (Long id : pool.memberAccountIds) {
                WebView wv = webViews.snapshot().get(id);
                if (wv != null) wv.evaluateJavascript(MergedPoolBridgeHelper.buildStopScript(), null);
            }
            AvatarStore.clearPool(this, pool.id);
            ShortcutsHelper.disablePool(this, pool.id);
            mergedPools.deletePool(pool.id);
            syncLoadedApprovals();
            expandedPoolIds.remove(pool.id);
            renderAccounts();
            refreshMergedPoolBar();
            toast(getString(R.string.toast_pool_dissolved_fmt, pool.name));
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.pool_dissolve_title)
                .setMessage(getString(pool.networkEnabled && !workers.isEmpty()
                        ? R.string.pool_dissolve_unpair_confirm_fmt
                        : R.string.pool_dissolve_confirm_fmt, pool.name))
                .setPositiveButton(R.string.pool_btn_dissolve, (d, w) -> {
                    if (pool.networkEnabled && !workers.isEmpty()) {
                        startNetworkUnpairFlow(pool, hubId, workers,
                                getString(R.string.pool_net_unpair_title), doDissolve);
                    } else {
                        doDissolve.run();
                    }
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private String queryDisplayName(Uri uri) {
        if (uri == null) return "artifact.bin";
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String n = c.getString(idx);
                    if (n != null && !n.trim().isEmpty()) return n.trim();
                }
            }
        } catch (Exception ignored) {
        }
        String last = uri.getLastPathSegment();
        return (last == null || last.trim().isEmpty()) ? "artifact.bin" : last.trim();
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    /** M3: 账号存储损坏/自愈提示（takeLoadNotice 取走即清，不重复弹） */
    private void checkStoreNotice() {
        String n = store.takeLoadNotice();
        if ("recovered".equals(n)) {
            toast(getString(R.string.toast_store_recovered));
        } else if ("corrupt".equals(n)) {
            toast(getString(R.string.toast_store_corrupt));
        } else if ("proxy-decrypt".equals(n)) {
            toast(getString(R.string.toast_proxy_decrypt_failed));
        }
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }
}
