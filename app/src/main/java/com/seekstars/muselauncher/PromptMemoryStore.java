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
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 项目记忆卡与提示词模板本机存储（纯 Java，原子落盘）。
 *
 * 原则：
 * - 记忆卡始终按需勾选带入，未勾选的旧资料绝不自动注入新任务；
 * - 模板中的 {{变量}} 均为必填项，缺少时阻止渲染完成并明确列出缺失变量名；
 * - 支持发送前完整预览，不自动提交。
 */
public final class PromptMemoryStore {

    public static final int SCHEMA_VERSION = 1;
    private static final String FILE_NAME = "prompt_memory_v1.json";
    private static final Pattern VAR_PATTERN = Pattern.compile("\\{\\{\\s*([\\p{L}\\p{N}_\\-\\.]+)\\s*\\}\\}");

    public static final class MemoryCard {
        public final String id;
        public final String title;
        public final String content;
        public final String scopeTag;
        public final long updatedAtMs;

        public MemoryCard(String id, String title, String content, String scopeTag, long updatedAtMs) {
            this.id = id;
            this.title = title == null ? "" : title;
            this.content = content == null ? "" : content;
            this.scopeTag = scopeTag == null ? "" : scopeTag;
            this.updatedAtMs = updatedAtMs;
        }
    }

    public static final class PromptTemplate {
        public final String id;
        public final String title;
        public final String category;
        public final String body;
        public final long updatedAtMs;

        public PromptTemplate(String id, String title, String category, String body, long updatedAtMs) {
            this.id = id;
            this.title = title == null ? "" : title;
            this.category = category == null ? "" : category;
            this.body = body == null ? "" : body;
            this.updatedAtMs = updatedAtMs;
        }
    }

    public static final class RenderResult {
        public final boolean ok;
        public final List<String> missingVariables;
        public final List<String> includedCardIds;
        public final String previewText;

        public RenderResult(boolean ok, List<String> missingVariables,
                            List<String> includedCardIds, String previewText) {
            this.ok = ok;
            this.missingVariables = Collections.unmodifiableList(missingVariables);
            this.includedCardIds = Collections.unmodifiableList(includedCardIds);
            this.previewText = previewText == null ? "" : previewText;
        }
    }

    private static final class Snapshot {
        final List<MemoryCard> cards;
        final List<PromptTemplate> templates;

        Snapshot(List<MemoryCard> cards, List<PromptTemplate> templates) {
            this.cards = cards;
            this.templates = templates;
        }
    }

    private final Object gate = new Object();
    private final File rootDir;
    private final File storeFile;
    private final SecureRandom rng = new SecureRandom();

    public PromptMemoryStore(File rootDir) {
        if (rootDir == null) throw new IllegalArgumentException("rootDir == null");
        this.rootDir = rootDir;
        this.storeFile = new File(rootDir, FILE_NAME);
    }

    public MemoryCard saveMemoryCard(String id, String title, String content, String scopeTag, long nowMs) throws IOException {
        String t = title == null ? "" : title.trim();
        String c = content == null ? "" : content.replace("\r\n", "\n").trim();
        if (t.isEmpty() || c.isEmpty()) {
            throw new IllegalArgumentException("Memory card title and content are required");
        }
        long ts = nowMs > 0L ? nowMs : System.currentTimeMillis();
        String finalId = (id == null || id.trim().isEmpty()) ? generateId("mem") : id.trim();
        MemoryCard card = new MemoryCard(finalId, t, c, scopeTag == null ? "" : scopeTag.trim(), ts);

        synchronized (gate) {
            Snapshot snap = loadNoLock();
            removeCardById(snap.cards, finalId);
            snap.cards.add(0, card);
            saveNoLock(snap);
            return card;
        }
    }

    public boolean deleteMemoryCard(String id) throws IOException {
        if (id == null || id.trim().isEmpty()) return false;
        synchronized (gate) {
            Snapshot snap = loadNoLock();
            boolean removed = removeCardById(snap.cards, id);
            if (removed) saveNoLock(snap);
            return removed;
        }
    }

    public List<MemoryCard> listMemoryCards() {
        synchronized (gate) {
            return Collections.unmodifiableList(loadNoLock().cards);
        }
    }

    public PromptTemplate saveTemplate(String id, String title, String category, String body, long nowMs) throws IOException {
        String t = title == null ? "" : title.trim();
        String b = body == null ? "" : body.replace("\r\n", "\n").trim();
        if (t.isEmpty() || b.isEmpty()) {
            throw new IllegalArgumentException("Template title and body are required");
        }
        long ts = nowMs > 0L ? nowMs : System.currentTimeMillis();
        String finalId = (id == null || id.trim().isEmpty()) ? generateId("tpl") : id.trim();
        PromptTemplate tpl = new PromptTemplate(finalId, t, category == null ? "" : category.trim(), b, ts);

        synchronized (gate) {
            Snapshot snap = loadNoLock();
            removeTemplateById(snap.templates, finalId);
            snap.templates.add(0, tpl);
            saveNoLock(snap);
            return tpl;
        }
    }

    public boolean deleteTemplate(String id) throws IOException {
        if (id == null || id.trim().isEmpty()) return false;
        synchronized (gate) {
            Snapshot snap = loadNoLock();
            boolean removed = removeTemplateById(snap.templates, id);
            if (removed) saveNoLock(snap);
            return removed;
        }
    }

    public List<PromptTemplate> listTemplates() {
        synchronized (gate) {
            return Collections.unmodifiableList(loadNoLock().templates);
        }
    }

    public static List<String> extractVariables(String templateBody) {
        if (templateBody == null || templateBody.isEmpty()) return Collections.emptyList();
        Set<String> vars = new LinkedHashSet<>();
        Matcher m = VAR_PATTERN.matcher(templateBody);
        while (m.find()) {
            String name = m.group(1);
            if (name != null && !name.isEmpty()) vars.add(name);
        }
        return new ArrayList<>(vars);
    }

    /**
     * 按显式勾选的记忆卡 + 指定模板 + 变量值构造发送前预览。
     * 未勾选的记忆卡绝不会被带入；缺少必填变量时 ok = false 并返回缺失变量清单。
     */
    public RenderResult renderPreview(Collection<String> selectedCardIds,
                                      String templateId,
                                      Map<String, String> variableValues,
                                      String extraNote) {
        synchronized (gate) {
            Snapshot snap = loadNoLock();
            PromptTemplate tpl = null;
            if (templateId != null && !templateId.trim().isEmpty()) {
                for (PromptTemplate item : snap.templates) {
                    if (templateId.equals(item.id)) {
                        tpl = item;
                        break;
                    }
                }
            }

            List<String> includedCardIds = new ArrayList<>();
            List<MemoryCard> chosenCards = new ArrayList<>();
            if (selectedCardIds != null && !selectedCardIds.isEmpty()) {
                Set<String> wanted = new LinkedHashSet<>(selectedCardIds);
                for (MemoryCard card : snap.cards) {
                    if (wanted.contains(card.id)) {
                        chosenCards.add(card);
                        includedCardIds.add(card.id);
                    }
                }
            }

            List<String> missingVars = new ArrayList<>();
            String renderedBody = "";
            if (tpl != null) {
                List<String> vars = extractVariables(tpl.body);
                for (String v : vars) {
                    String val = variableValues != null ? variableValues.get(v) : null;
                    if (val == null || val.trim().isEmpty()) {
                        missingVars.add(v);
                    }
                }
                if (missingVars.isEmpty()) {
                    Matcher m = VAR_PATTERN.matcher(tpl.body);
                    StringBuffer sb = new StringBuffer();
                    while (m.find()) {
                        String key = m.group(1);
                        String replacement = variableValues != null ? variableValues.get(key) : "";
                        if (replacement == null) replacement = "";
                        m.appendReplacement(sb, Matcher.quoteReplacement(replacement.trim()));
                    }
                    m.appendTail(sb);
                    renderedBody = sb.toString().trim();
                }
            }

            if (!missingVars.isEmpty()) {
                return new RenderResult(false, missingVars, includedCardIds, "");
            }

            StringBuilder out = new StringBuilder();
            if (!chosenCards.isEmpty()) {
                out.append("【项目记忆卡】\n");
                for (MemoryCard c : chosenCards) {
                    out.append("- ").append(c.title).append("：\n").append(c.content).append("\n\n");
                }
            }
            if (!renderedBody.isEmpty()) {
                out.append(renderedBody);
            }
            String note = extraNote == null ? "" : extraNote.trim();
            if (!note.isEmpty()) {
                if (out.length() > 0) out.append("\n\n");
                out.append(note);
            }
            String finalPreview = out.toString().trim();
            return new RenderResult(!finalPreview.isEmpty(), Collections.emptyList(), includedCardIds, finalPreview);
        }
    }

    private static boolean removeCardById(List<MemoryCard> list, String id) {
        boolean removed = false;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (id.equals(list.get(i).id)) {
                list.remove(i);
                removed = true;
            }
        }
        return removed;
    }

    private static boolean removeTemplateById(List<PromptTemplate> list, String id) {
        boolean removed = false;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (id.equals(list.get(i).id)) {
                list.remove(i);
                removed = true;
            }
        }
        return removed;
    }

    private String generateId(String prefix) {
        byte[] b = new byte[4];
        rng.nextBytes(b);
        StringBuilder hex = new StringBuilder();
        for (byte x : b) hex.append(String.format(Locale.US, "%02x", x & 0xff));
        return prefix + "_" + System.currentTimeMillis() + "_" + hex;
    }

    private Snapshot loadNoLock() {
        List<MemoryCard> cards = new ArrayList<>();
        List<PromptTemplate> templates = new ArrayList<>();
        if (!storeFile.isFile()) return new Snapshot(cards, templates);
        try {
            JSONObject root = new JSONObject(readUtf8(storeFile));
            JSONArray ca = root.optJSONArray("cards");
            if (ca != null) {
                for (int i = 0; i < ca.length(); i++) {
                    JSONObject o = ca.optJSONObject(i);
                    if (o == null) continue;
                    String id = o.optString("id", "").trim();
                    if (id.isEmpty()) continue;
                    cards.add(new MemoryCard(
                            id,
                            o.optString("title", ""),
                            o.optString("content", ""),
                            o.optString("scopeTag", ""),
                            o.optLong("updatedAtMs", 0L)));
                }
            }
            JSONArray ta = root.optJSONArray("templates");
            if (ta != null) {
                for (int i = 0; i < ta.length(); i++) {
                    JSONObject o = ta.optJSONObject(i);
                    if (o == null) continue;
                    String id = o.optString("id", "").trim();
                    if (id.isEmpty()) continue;
                    templates.add(new PromptTemplate(
                            id,
                            o.optString("title", ""),
                            o.optString("category", ""),
                            o.optString("body", ""),
                            o.optLong("updatedAtMs", 0L)));
                }
            }
        } catch (Exception ignored) {
            return new Snapshot(new ArrayList<>(), new ArrayList<>());
        }
        return new Snapshot(cards, templates);
    }

    private void saveNoLock(Snapshot snap) throws IOException {
        if (!rootDir.isDirectory() && !rootDir.mkdirs()) {
            throw new IOException("Cannot create prompt memory dir: " + rootDir);
        }
        try {
            JSONObject root = new JSONObject();
            root.put("schemaVersion", SCHEMA_VERSION);
            JSONArray ca = new JSONArray();
            for (MemoryCard c : snap.cards) {
                JSONObject o = new JSONObject();
                o.put("id", c.id);
                o.put("title", c.title);
                o.put("content", c.content);
                o.put("scopeTag", c.scopeTag);
                o.put("updatedAtMs", c.updatedAtMs);
                ca.put(o);
            }
            root.put("cards", ca);
            JSONArray ta = new JSONArray();
            for (PromptTemplate t : snap.templates) {
                JSONObject o = new JSONObject();
                o.put("id", t.id);
                o.put("title", t.title);
                o.put("category", t.category);
                o.put("body", t.body);
                o.put("updatedAtMs", t.updatedAtMs);
                ta.put(o);
            }
            root.put("templates", ta);

            File tmp = new File(rootDir, FILE_NAME + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
                fos.getFD().sync();
            }
            if (!tmp.renameTo(storeFile)) {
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
            throw new IOException("Failed to serialize prompt memory store", ex);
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
