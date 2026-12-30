package com.seekstars.muselauncher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 成果收藏、归档与跨账号搜索本机存储（纯 Java，原子落盘）。
 *
 * 边界：
 * - 保存用户主动收藏的定稿副本、来源会话 URL、账号名与时间戳；
 * - 原会话失效时仍可完整查看已保存副本；
 * - 打开/查看绝不等于删除；归档与删除均由用户显式触发。
 */
public final class FavoritesStore {

    public static final int SCHEMA_VERSION = 1;
    public static final int MAX_ITEMS = 500;
    private static final String FILE_NAME = "favorites_v1.json";

    public static final class FavoriteItem {
        public final String id;
        public final String title;
        public final String content;
        public final long accountId;
        public final String accountName;
        public final String sourceUrl;
        public final List<String> tags;
        public final boolean archived;
        public final long createdAtMs;
        public final long updatedAtMs;

        public FavoriteItem(String id, String title, String content, long accountId,
                            String accountName, String sourceUrl, List<String> tags,
                            boolean archived, long createdAtMs, long updatedAtMs) {
            this.id = id;
            this.title = title == null ? "" : title;
            this.content = content == null ? "" : content;
            this.accountId = accountId;
            this.accountName = accountName == null ? "" : accountName;
            this.sourceUrl = sourceUrl == null ? "" : sourceUrl;
            this.tags = tags == null ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(tags));
            this.archived = archived;
            this.createdAtMs = createdAtMs;
            this.updatedAtMs = updatedAtMs;
        }
    }

    private final Object gate = new Object();
    private final File rootDir;
    private final File storeFile;
    private final SecureRandom rng = new SecureRandom();

    public FavoritesStore(File rootDir) {
        if (rootDir == null) throw new IllegalArgumentException("rootDir == null");
        this.rootDir = rootDir;
        this.storeFile = new File(rootDir, FILE_NAME);
    }

    public FavoriteItem saveFavorite(String title, String content, long accountId,
                                     String accountName, String sourceUrl,
                                     List<String> tags, long nowMs) throws IOException {
        String cleanContent = content == null ? "" : content.replace("\r\n", "\n").trim();
        String cleanTitle = title == null ? "" : title.trim();
        if (cleanTitle.isEmpty()) {
            cleanTitle = deriveTitle(cleanContent);
        }
        if (cleanTitle.isEmpty() && cleanContent.isEmpty()) {
            throw new IllegalArgumentException("Favorite title and content cannot both be empty");
        }
        long ts = nowMs > 0L ? nowMs : System.currentTimeMillis();
        FavoriteItem item = new FavoriteItem(
                generateId(),
                cleanTitle,
                cleanContent,
                Math.max(0L, accountId),
                accountName == null ? "" : accountName.trim(),
                sourceUrl == null ? "" : sourceUrl.trim(),
                sanitizeTags(tags),
                false,
                ts,
                ts);

        synchronized (gate) {
            List<FavoriteItem> list = loadNoLock();
            list.add(0, item);
            if (list.size() > MAX_ITEMS) {
                list = new ArrayList<>(list.subList(0, MAX_ITEMS));
            }
            saveNoLock(list);
            return item;
        }
    }

    public FavoriteItem getById(String id) {
        if (id == null || id.trim().isEmpty()) return null;
        synchronized (gate) {
            for (FavoriteItem item : loadNoLock()) {
                if (id.equals(item.id)) return item;
            }
            return null;
        }
    }

    public List<FavoriteItem> listAll(boolean includeArchived) {
        synchronized (gate) {
            List<FavoriteItem> all = loadNoLock();
            if (includeArchived) return Collections.unmodifiableList(all);
            List<FavoriteItem> active = new ArrayList<>();
            for (FavoriteItem it : all) {
                if (!it.archived) active.add(it);
            }
            return Collections.unmodifiableList(active);
        }
    }

    public List<FavoriteItem> search(String query, long accountIdFilter, boolean includeArchived) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        synchronized (gate) {
            List<FavoriteItem> out = new ArrayList<>();
            for (FavoriteItem it : loadNoLock()) {
                if (!includeArchived && it.archived) continue;
                if (accountIdFilter > 0L && it.accountId != accountIdFilter) continue;
                if (!q.isEmpty()) {
                    boolean match = it.title.toLowerCase(Locale.ROOT).contains(q)
                            || it.content.toLowerCase(Locale.ROOT).contains(q)
                            || it.accountName.toLowerCase(Locale.ROOT).contains(q)
                            || containsTag(it.tags, q);
                    if (!match) continue;
                }
                out.add(it);
            }
            return Collections.unmodifiableList(out);
        }
    }

    public boolean setArchived(String id, boolean archived, long nowMs) throws IOException {
        if (id == null || id.trim().isEmpty()) return false;
        long ts = nowMs > 0L ? nowMs : System.currentTimeMillis();
        synchronized (gate) {
            List<FavoriteItem> list = loadNoLock();
            boolean changed = false;
            for (int i = 0; i < list.size(); i++) {
                FavoriteItem cur = list.get(i);
                if (id.equals(cur.id)) {
                    list.set(i, new FavoriteItem(
                            cur.id, cur.title, cur.content, cur.accountId, cur.accountName,
                            cur.sourceUrl, cur.tags, archived, cur.createdAtMs, ts));
                    changed = true;
                    break;
                }
            }
            if (changed) saveNoLock(list);
            return changed;
        }
    }

    public boolean deleteFavorite(String id) throws IOException {
        if (id == null || id.trim().isEmpty()) return false;
        synchronized (gate) {
            List<FavoriteItem> list = loadNoLock();
            boolean removed = false;
            for (int i = list.size() - 1; i >= 0; i--) {
                if (id.equals(list.get(i).id)) {
                    list.remove(i);
                    removed = true;
                }
            }
            if (removed) saveNoLock(list);
            return removed;
        }
    }

    public static String exportMarkdown(FavoriteItem item) {
        if (item == null) return "";
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(item.title).append("\n\n");
        if (!item.accountName.isEmpty()) {
            sb.append("- **账号 / Account**: ").append(item.accountName).append("\n");
        }
        sb.append("- **收藏时间 / Saved**: ").append(fmt.format(new Date(item.createdAtMs))).append("\n");
        if (!item.sourceUrl.isEmpty()) {
            sb.append("- **来源会话 / Source**: ").append(item.sourceUrl).append("\n");
        }
        if (!item.tags.isEmpty()) {
            sb.append("- **标签 / Tags**: ").append(joinTags(item.tags)).append("\n");
        }
        sb.append("- **状态 / State**: ").append(item.archived ? "Archived" : "Active").append("\n\n");
        sb.append(item.content).append("\n");
        return sb.toString();
    }

    private static boolean containsTag(List<String> tags, String lowerQuery) {
        for (String t : tags) {
            if (t.toLowerCase(Locale.ROOT).contains(lowerQuery)) return true;
        }
        return false;
    }

    private static String joinTags(List<String> tags) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < tags.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(tags.get(i));
        }
        return sb.toString();
    }

    private static List<String> sanitizeTags(List<String> tags) {
        List<String> out = new ArrayList<>();
        if (tags == null) return out;
        for (String t : tags) {
            if (t == null) continue;
            String s = t.trim();
            if (!s.isEmpty() && !out.contains(s)) out.add(s);
        }
        return out;
    }

    private static String deriveTitle(String content) {
        if (content == null || content.isEmpty()) return "";
        String firstLine = content.split("\n", 2)[0].replaceAll("^#+\\s*", "").trim();
        return firstLine.length() > 60 ? firstLine.substring(0, 60) + "…" : firstLine;
    }

    private String generateId() {
        byte[] b = new byte[4];
        rng.nextBytes(b);
        StringBuilder hex = new StringBuilder();
        for (byte x : b) hex.append(String.format(Locale.US, "%02x", x & 0xff));
        return "fav_" + System.currentTimeMillis() + "_" + hex;
    }

    private List<FavoriteItem> loadNoLock() {
        List<FavoriteItem> out = new ArrayList<>();
        if (!storeFile.isFile()) return out;
        try {
            String raw = readUtf8(storeFile);
            JSONObject root = new JSONObject(raw);
            JSONArray arr = root.optJSONArray("items");
            if (arr == null) return out;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", "").trim();
                if (id.isEmpty()) continue;
                List<String> tags = new ArrayList<>();
                JSONArray ta = o.optJSONArray("tags");
                if (ta != null) {
                    for (int j = 0; j < ta.length(); j++) {
                        String t = ta.optString(j, "").trim();
                        if (!t.isEmpty()) tags.add(t);
                    }
                }
                out.add(new FavoriteItem(
                        id,
                        o.optString("title", ""),
                        o.optString("content", ""),
                        o.optLong("accountId", 0L),
                        o.optString("accountName", ""),
                        o.optString("sourceUrl", ""),
                        tags,
                        o.optBoolean("archived", false),
                        o.optLong("createdAtMs", 0L),
                        o.optLong("updatedAtMs", 0L)));
            }
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
        return out;
    }

    private void saveNoLock(List<FavoriteItem> items) throws IOException {
        if (!rootDir.isDirectory() && !rootDir.mkdirs()) {
            throw new IOException("Cannot create favorites dir: " + rootDir);
        }
        try {
            JSONObject root = new JSONObject();
            root.put("schemaVersion", SCHEMA_VERSION);
            JSONArray arr = new JSONArray();
            for (FavoriteItem it : items) {
                JSONObject o = new JSONObject();
                o.put("id", it.id);
                o.put("title", it.title);
                o.put("content", it.content);
                o.put("accountId", it.accountId);
                o.put("accountName", it.accountName);
                o.put("sourceUrl", it.sourceUrl);
                JSONArray ta = new JSONArray();
                for (String t : it.tags) ta.put(t);
                o.put("tags", ta);
                o.put("archived", it.archived);
                o.put("createdAtMs", it.createdAtMs);
                o.put("updatedAtMs", it.updatedAtMs);
                arr.put(o);
            }
            root.put("items", arr);
            File tmp = new File(rootDir, FILE_NAME + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
                fos.getFD().sync();
            }
            if (!tmp.renameTo(storeFile)) {
                // fallback copy
                try (FileInputStream fis = new FileInputStream(tmp);
                     FileOutputStream fos = new FileOutputStream(storeFile)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = fis.read(buf)) != -1) fos.write(buf, 0, n);
                }
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (IOException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IOException("Failed to serialize favorites", ex);
        }
    }

    private static String readUtf8(File f) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
