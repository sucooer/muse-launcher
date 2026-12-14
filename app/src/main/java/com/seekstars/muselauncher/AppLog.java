package com.seekstars.muselauncher;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 应用日志：启动即写公共目录 Download/MuseLauncherPlus/logs/muse-yyyy-MM-dd.txt
 * （MediaStore，minSdk 29 无需存储权限；Android 16 打不开 Android/data）。
 *
 * 1.7.2 真机（Android 16）目录建了但为空。旧写法的问题叠加：
 * insert IS_PENDING=1 后立刻 unchecked 地 update 成 0（0 字节先发布、返回值
 * 不看），再 "wa" 追加；查询不带 includePending，看不见自己留下的 pending
 * 条目（pending 在盘上是 .pending- 前缀的隐藏文件，文件管理器里就是空目录）；
 * 任一步抛异常就整进程静默回退内部目录，公共目录永远空且无任何线索。
 * （AOSP 源码核对：.log+text/plain 不匹配只会被 FileUtils.splitFileName
 * 改名成 .log.txt、"wa" 在 AOSP 是 O_APPEND，两者本身都不是空目录的原因；
 * 但 OEM MediaProvider 不保证，索性全部绕开。）
 *
 * 现在的写法（简单优先，日志每天最多 5 MB、条数很少）：
 * - 内部 files/logs/<name>.txt 是主文件，每条先追加落盘；
 * - 每条再把主文件整份以 "wt" 同步到 MediaStore 的 .txt 条目，不用追加模式；
 * - 新建条目先写满内容、close，再清 IS_PENDING 且必须 update>=1，随后回查
 *   IS_PENDING==0 才算成功；查询一律 setIncludePending，能看见并复用/清理
 *   自己留下的 pending/旧 .log/空条目；
 * - 公共目录失败不放弃：记下错误给设置页看，下一条重试（10 秒退避，
 *   崩溃写入不退避）；缓存 Uri 失效时当场重新解析一次。
 *
 * 纪律：公共目录其他应用可能看到，log() 内部统一过 redact()（代理链接、
 * UUID、密码/令牌/Cookie 键值、长 base64/hex 一律抹掉）；写入走单线程
 * 后台队列，绝不阻塞主线程；所有 IO 异常吞掉，日志永远不能成为黑屏原因；
 * 保留 7 天、总计 5 MB、单文件 5 MB，轮转只删自己目录里的日志。
 */
public final class AppLog {

    static final long MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000;
    static final long MAX_TOTAL_BYTES = 5L * 1024 * 1024;
    static final long MAX_FILE_BYTES = 5L * 1024 * 1024;
    private static final long PUBLIC_RETRY_BACKOFF_MS = 10_000L;
    private static final String RELATIVE_PATH =
            Environment.DIRECTORY_DOWNLOADS + "/MuseLauncherPlus/logs";
    private static final Object WRITE_LOCK = new Object();

    private static volatile Context appCtx;
    private static volatile ThreadPoolExecutor executor;
    private static volatile boolean publicOk;
    private static volatile String lastPublicError;
    private static volatile String lastWrittenName;
    private static volatile long lastPublicFailureMs;
    private static boolean crashHandlerInstalled;
    // 以下只在 WRITE_LOCK 内访问
    private static String cachedDateName;
    private static Uri cachedUri;
    private static String lastCleanupDateName;

    private AppLog() {
    }

    public static void init(Context ctx) {
        try {
            if (ctx == null || appCtx != null) return;
            appCtx = ctx.getApplicationContext();
            executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(512),
                    r -> {
                        Thread t = new Thread(r, "app-log");
                        t.setDaemon(true);
                        return t;
                    },
                    new ThreadPoolExecutor.DiscardOldestPolicy());
            installCrashHandlerOnce();
            // 不在 init 里排清理：第一条日志先落盘，清理在首条写完后顺带做，
            // 免得清理的 MediaStore 查询拖慢甚至挡住启动那一条。
        } catch (Throwable ignored) {
            // 日志初始化失败也不能影响启动
        }
    }

    public static void log(String tag, String msg) {
        try {
            if (appCtx == null || executor == null) return;
            final long at = System.currentTimeMillis();
            final String t = tag == null ? "App" : tag;
            final String m = msg == null ? "" : msg;
            enqueue(() -> writeEntry(at, t, m, false, false));
        } catch (Throwable ignored) {
        }
    }

    public static String logDirPath() {
        return appCtx == null ? "" : "Download/MuseLauncherPlus/logs/";
    }

    /** 设置页显示的真实状态：公共文件是否写成，没写成时给出原因（已脱敏）。 */
    public static String statusText() {
        String name = lastWrittenName;
        if (name == null) {
            name = fileNameFor(System.currentTimeMillis(), TimeZone.getDefault());
        }
        String path = "Download/MuseLauncherPlus/logs/" + name;
        if (publicOk) return path + " (public OK)";
        String err = lastPublicError;
        if (err != null) return path + " (internal only, retrying: " + err + ")";
        return path + " (not written yet)";
    }

    private static void enqueue(Runnable r) {
        try {
            ThreadPoolExecutor e = executor;
            if (e != null) e.execute(r);
        } catch (Throwable ignored) {
        }
    }

    // ---------- 崩溃 ----------

    private static synchronized void installCrashHandlerOnce() {
        if (crashHandlerInstalled) return;
        crashHandlerInstalled = true;
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                StringWriter sw = new StringWriter();
                error.printStackTrace(new PrintWriter(sw));
                // 进程马上要死，同步尽力写一笔（同一把写锁，不走队列、不退避）
                writeEntry(System.currentTimeMillis(), "Crash",
                        "thread=" + thread.getName() + "\n" + sw, true, true);
            } catch (Throwable ignored) {
            }
            if (previous != null) {
                previous.uncaughtException(thread, error); // 不吞崩溃
            } else {
                android.os.Process.killProcess(android.os.Process.myPid());
                System.exit(10);
            }
        });
    }

    // ---------- 写入 ----------

    private static void writeEntry(long atMs, String tag, String msg,
                                   boolean multiLine, boolean forcePublic) {
        synchronized (WRITE_LOCK) {
            try {
                String name = fileNameFor(atMs, TimeZone.getDefault());
                String clean = redact(msg);
                if (!multiLine) clean = clean.replace('\r', ' ').replace("\n", " | ");
                SimpleDateFormat fmt =
                        new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);
                String line = fmt.format(new Date(atMs)) + " [" + redact(tag) + "] "
                        + clean + "\n";
                File internal = appendInternal(name,
                        line.getBytes(StandardCharsets.UTF_8));
                lastWrittenName = name;
                if (internal != null) {
                    long now = System.currentTimeMillis();
                    boolean backoff = !forcePublic && lastPublicFailureMs > 0
                            && now - lastPublicFailureMs < PUBLIC_RETRY_BACKOFF_MS;
                    if (!backoff) {
                        try {
                            syncMediaStore(name, internal);
                            publicOk = true;
                            lastPublicError = null;
                            lastPublicFailureMs = 0L;
                        } catch (Throwable e) {
                            // 不整进程放弃：记下原因，下一条（退避后）再试
                            publicOk = false;
                            lastPublicFailureMs = now;
                            lastPublicError = describe(e);
                            cachedUri = null;
                            cachedDateName = null;
                        }
                    }
                }
                if (!name.equals(lastCleanupDateName)) {
                    lastCleanupDateName = name;
                    cleanupLocked(name);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static String describe(Throwable e) {
        String m = e.getMessage();
        String s = redact(e.getClass().getSimpleName() + (m == null ? "" : ": " + m))
                .replace('\n', ' ');
        return s.length() > 120 ? s.substring(0, 120) : s;
    }

    /** 内部主文件：先并入同日旧版 .log（若有），再追加本条。返回主文件，失败 null。 */
    private static File appendInternal(String name, byte[] bytes) {
        try {
            Context ctx = appCtx;
            if (ctx == null) return null;
            File dir = new File(ctx.getFilesDir(), "logs");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            File f = new File(dir, name);
            File legacy = new File(dir, name.substring(0, name.length() - 4) + ".log");
            if (legacy.isFile()) {
                try (InputStream in = new FileInputStream(legacy);
                     OutputStream out = new FileOutputStream(f, true)) {
                    copy(in, out);
                }
                //noinspection ResultOfMethodCallIgnored
                legacy.delete();
            }
            if (f.length() < MAX_FILE_BYTES) {
                try (FileOutputStream out = new FileOutputStream(f, true)) {
                    out.write(bytes);
                    out.flush();
                }
            }
            return f.isFile() ? f : null;
        } catch (Throwable e) {
            return null;
        }
    }

    private static void copy(InputStream in, OutputStream out) throws Exception {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }

    // ---------- MediaStore 同步 ----------

    private static final class MediaEntry {
        final Uri uri;
        final String name;
        final long size;
        final long modifiedMs;
        final boolean pending;

        MediaEntry(Uri uri, String name, long size, long modifiedMs, boolean pending) {
            this.uri = uri;
            this.name = name;
            this.size = size;
            this.modifiedMs = modifiedMs;
            this.pending = pending;
        }
    }

    private static Uri collection() {
        return MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
    }

    private static void syncMediaStore(String name, File internal) throws Exception {
        Context ctx = appCtx;
        if (ctx == null) throw new IllegalStateException("no context");
        ContentResolver resolver = ctx.getContentResolver();
        if (cachedUri != null && name.equals(cachedDateName)) {
            try {
                writeAndVerify(resolver, cachedUri, internal, false);
                return;
            } catch (Throwable stale) {
                // 条目可能被用户删了/缓存失效：当场重新解析一次，不等下一条
                cachedUri = null;
                cachedDateName = null;
            }
        }
        MediaEntry existing = findEntry(resolver, name);
        Uri uri;
        boolean needPublish;
        if (existing != null) {
            uri = existing.uri;
            needPublish = existing.pending;
        } else {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_PATH);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            uri = resolver.insert(collection(), v);
            if (uri == null) throw new IllegalStateException("mediastore insert null");
            needPublish = true;
        }
        writeAndVerify(resolver, uri, internal, needPublish);
        cachedUri = uri;
        cachedDateName = name;
    }

    /** 先整份写满并 close，再发布（清 pending 必须真的更新到行），最后回查。 */
    private static void writeAndVerify(ContentResolver resolver, Uri uri,
                                       File internal, boolean needPublish) throws Exception {
        try (InputStream in = new FileInputStream(internal);
             OutputStream out = resolver.openOutputStream(uri, "wt")) {
            if (out == null) throw new IllegalStateException("openOutputStream null");
            copy(in, out);
            out.flush();
        }
        if (needPublish) {
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (resolver.update(uri, done, null, null) < 1) {
                throw new IllegalStateException("clear IS_PENDING updated 0 rows");
            }
        }
        try (Cursor c = resolver.query(MediaStore.setIncludePending(uri),
                new String[]{MediaStore.MediaColumns.IS_PENDING,
                        MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
            if (c == null || !c.moveToFirst()) {
                throw new IllegalStateException("verify: item not found");
            }
            if (!c.isNull(0) && c.getInt(0) != 0) {
                throw new IllegalStateException("verify: still IS_PENDING");
            }
            // SIZE 在部分 OEM 上 close 后更新滞后，不拿它判定失败
        }
    }

    /** 查自己同名条目（含 pending，否则旧版留下的隐藏条目永远看不见）。 */
    private static MediaEntry findEntry(ContentResolver resolver, String name) {
        List<MediaEntry> found = queryEntries(resolver,
                MediaStore.MediaColumns.DISPLAY_NAME + "=?", new String[]{name});
        MediaEntry keep = null;
        for (MediaEntry e : found) { // 已按 _ID 升序
            if (keep == null) {
                keep = e;
            } else {
                deleteQuietly(resolver, e.uri); // 重名残留只留最早一条
            }
        }
        return keep;
    }

    private static List<MediaEntry> queryEntries(ContentResolver resolver,
                                                 String selection, String[] args) {
        List<MediaEntry> out = new ArrayList<>();
        Uri col = collection();
        try (Cursor c = resolver.query(MediaStore.setIncludePending(col),
                new String[]{MediaStore.MediaColumns._ID,
                        MediaStore.MediaColumns.DISPLAY_NAME,
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        MediaStore.MediaColumns.SIZE,
                        MediaStore.MediaColumns.DATE_MODIFIED,
                        MediaStore.MediaColumns.IS_PENDING},
                selection, args, MediaStore.MediaColumns._ID + " ASC")) {
            if (c == null) return out;
            while (c.moveToNext()) {
                // RELATIVE_PATH 读回来可能带尾斜杠，归一化再比，别写死进 selection
                if (!RELATIVE_PATH.equals(normalizeRelPath(c.getString(2)))) continue;
                out.add(new MediaEntry(ContentUris.withAppendedId(col, c.getLong(0)),
                        c.getString(1),
                        c.isNull(3) ? 0L : c.getLong(3),
                        (c.isNull(4) ? 0L : c.getLong(4)) * 1000L, // 秒
                        !c.isNull(5) && c.getInt(5) != 0));
            }
        }
        return out;
    }

    private static void deleteQuietly(ContentResolver resolver, Uri uri) {
        try {
            resolver.delete(uri, null, null);
        } catch (Throwable ignored) {
        }
    }

    private static String normalizeRelPath(String p) {
        if (p == null) return "";
        String t = p.trim();
        while (t.endsWith("/")) t = t.substring(0, t.length() - 1);
        return t;
    }

    // ---------- 轮转 / 残留清理 ----------

    private static void cleanupLocked(String todayName) {
        try {
            cleanupInternal(todayName);
        } catch (Throwable ignored) {
        }
        try {
            Context ctx = appCtx;
            if (ctx != null) cleanupMediaStore(ctx.getContentResolver(), todayName);
        } catch (Throwable ignored) {
            // 清理失败不影响写入；状态以 syncMediaStore 的成败为准
        }
    }

    private static void cleanupMediaStore(ContentResolver resolver, String todayName) {
        List<MediaEntry> entries = queryEntries(resolver,
                MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ? OR "
                        + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?",
                new String[]{"muse-%", ".pending-%"});
        Map<String, List<MediaEntry>> byCanonical = new HashMap<>();
        for (MediaEntry e : entries) {
            if (!isLogFileName(e.name)) continue;
            boolean todayExact = todayName.equals(e.name);
            // 旧版残留：非今天的 pending（隐藏文件）和空条目直接清掉。
            // 今天的 .txt 绝不动（SIZE 可能滞后为 0，pending 则等下条重试发布）。
            if (!todayExact && (e.pending || e.size <= 0)) {
                deleteQuietly(resolver, e.uri);
                continue;
            }
            byCanonical.computeIfAbsent(canonicalLogName(e.name),
                    k -> new ArrayList<>()).add(e);
        }
        List<LogFileInfo> infos = new ArrayList<>();
        Map<String, MediaEntry> keepers = new HashMap<>();
        for (Map.Entry<String, List<MediaEntry>> en : byCanonical.entrySet()) {
            MediaEntry keep = en.getValue().get(0); // _ID 升序
            for (MediaEntry e : en.getValue()) {
                if (todayName.equals(e.name)) keep = e;
            }
            for (MediaEntry e : en.getValue()) {
                if (e != keep) deleteQuietly(resolver, e.uri); // (1)(2) 等重名残留
            }
            keepers.put(en.getKey(), keep);
            infos.add(new LogFileInfo(en.getKey(), keep.size, keep.modifiedMs));
        }
        for (String name : filesToDelete(infos, todayName, System.currentTimeMillis(),
                MAX_AGE_MS, MAX_TOTAL_BYTES)) {
            MediaEntry e = keepers.get(name);
            if (e != null) deleteQuietly(resolver, e.uri);
        }
    }

    private static void cleanupInternal(String todayName) {
        Context ctx = appCtx;
        if (ctx == null) return;
        File dir = new File(ctx.getFilesDir(), "logs");
        File[] files = dir.listFiles();
        if (files == null) return;
        List<LogFileInfo> infos = new ArrayList<>();
        for (File f : files) {
            if (!f.isFile() || !isLogFileName(f.getName())) continue;
            if (!todayName.equals(f.getName()) && f.length() <= 0) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
                continue;
            }
            infos.add(new LogFileInfo(f.getName(), f.length(), f.lastModified()));
        }
        for (String name : filesToDelete(infos, todayName, System.currentTimeMillis(),
                MAX_AGE_MS, MAX_TOTAL_BYTES)) {
            //noinspection ResultOfMethodCallIgnored
            new File(dir, name).delete();
        }
    }

    // ---------- 纯逻辑（单元测试） ----------

    static final class LogFileInfo {
        final String name;
        final long sizeBytes;
        final long lastModifiedMs;

        LogFileInfo(String name, long sizeBytes, long lastModifiedMs) {
            this.name = name;
            this.sizeBytes = sizeBytes;
            this.lastModifiedMs = lastModifiedMs;
        }
    }

    // 新 .txt、旧 .log、被 MediaProvider 改名的 .log.txt、pending 隐藏名、(n) 重名
    private static final Pattern LOG_NAME = Pattern.compile(
            "(?:\\.pending-\\d+-)?muse-\\d{4}-\\d{2}-\\d{2}(?: \\(\\d+\\))?"
                    + "\\.(?:txt|log(?:\\.txt)?)");

    static boolean isLogFileName(String name) {
        return name != null && LOG_NAME.matcher(name).matches();
    }

    /** 去掉 .pending-<ts>- 前缀和 " (n)"，得到它本该叫的名字。 */
    static String canonicalLogName(String name) {
        if (name == null) return "";
        String s = name.replaceFirst("^\\.pending-\\d+-", "");
        return s.replaceFirst(" \\(\\d+\\)(\\.(?:txt|log(?:\\.txt)?))$", "$1");
    }

    static String fileNameFor(long timeMs, TimeZone tz) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        if (tz != null) fmt.setTimeZone(tz);
        return "muse-" + fmt.format(new Date(timeMs)) + ".txt";
    }

    /** 今天的永不删；先删超龄的，再按最旧优先删到总大小达标；非日志文件不管。 */
    static List<String> filesToDelete(List<LogFileInfo> files, String todayFileName,
                                      long nowMs, long maxAgeMs, long maxTotalBytes) {
        List<String> out = new ArrayList<>();
        if (files == null) return out;
        List<LogFileInfo> keep = new ArrayList<>();
        long total = 0L;
        for (LogFileInfo f : files) {
            if (f == null || !isLogFileName(f.name)) continue;
            boolean today = canonicalLogName(f.name).equals(todayFileName);
            if (!today && f.lastModifiedMs > 0 && nowMs - f.lastModifiedMs > maxAgeMs) {
                out.add(f.name);
            } else {
                keep.add(f);
                total += Math.max(0L, f.sizeBytes);
            }
        }
        keep.sort(Comparator.comparingLong((LogFileInfo f) -> f.lastModifiedMs)
                .thenComparing(f -> f.name));
        for (LogFileInfo f : keep) {
            if (total <= maxTotalBytes) break;
            if (canonicalLogName(f.name).equals(todayFileName)) continue;
            out.add(f.name);
            total -= Math.max(0L, f.sizeBytes);
        }
        return out;
    }

    // ---------- 脱敏 ----------

    private static final String SECRET_KEY =
            "[A-Za-z0-9_-]*(?:password|passwd|pwd|token|cookie|secret|authorization"
                    + "|api[_-]?key|session|sess|uuid|private[_-]?key|public[_-]?key"
                    + "|pbk|sid|credential)[A-Za-z0-9_-]*";
    private static final Pattern PROXY_LINK =
            Pattern.compile("(?i)\\b(vless|vmess|ss|ssr|trojan|hysteria2?|hy2|tuic|anytls)://[^\\s\"'<>]+");
    private static final Pattern USERINFO =
            Pattern.compile("(?i)\\b([a-z][a-z0-9+.-]*)://[^/\\s@\"']+@");
    private static final Pattern BEARER =
            Pattern.compile("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]+");
    private static final Pattern KV_QUOTED = Pattern.compile(
            "(?i)((?:[\"'])?" + SECRET_KEY + "(?:[\"'])?\\s*[:=]\\s*)([\"'])[^\"']*\\2");
    private static final Pattern KV_BARE = Pattern.compile(
            "(?i)((?:[\"'])?" + SECRET_KEY + "(?:[\"'])?\\s*[:=]\\s*)[^\\s,;\"'&}\\]]+");
    private static final Pattern UUID_P = Pattern.compile(
            "(?i)\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b");
    private static final Pattern HEX_P = Pattern.compile("\\b[0-9a-fA-F]{32,}\\b");
    private static final Pattern B64_P = Pattern.compile("[A-Za-z0-9+/=_-]{32,}");

    public static String redact(String s) {
        if (s == null || s.isEmpty()) return "";
        String out = PROXY_LINK.matcher(s).replaceAll("$1://[redacted]");
        out = USERINFO.matcher(out).replaceAll("$1://[redacted]@");
        out = BEARER.matcher(out).replaceAll("Bearer [redacted]");
        out = KV_QUOTED.matcher(out).replaceAll("$1$2[redacted]$2");
        out = KV_BARE.matcher(out).replaceAll("$1[redacted]");
        out = UUID_P.matcher(out).replaceAll("[uuid]");
        out = HEX_P.matcher(out).replaceAll("[hex]");
        Matcher m = B64_P.matcher(out);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String tok = m.group();
            boolean digit = false;
            boolean letter = false;
            for (int i = 0; i < tok.length(); i++) {
                char c = tok.charAt(i);
                if (Character.isDigit(c)) digit = true;
                if (Character.isLetter(c)) letter = true;
            }
            // 纯路径（Download/MuseLauncherPlus/logs/muse-2026-12-14）不是 base64，别误杀
            boolean pathLike = tok.indexOf('/') >= 0 && tok.indexOf('+') < 0
                    && tok.indexOf('=') < 0
                    && tok.matches("[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)+");
            m.appendReplacement(sb, Matcher.quoteReplacement(
                    digit && letter && !pathLike ? "[b64]" : tok));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
