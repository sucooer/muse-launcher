package com.seekstars.muselauncher;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 订阅 UI（全局设置与账号配置共用）：订阅管理、从订阅选节点、代理输入框
 * 的订阅引用状态，以及内置核心的开源许可入口。不是 Clash 客户端 ——
 * 没有分组/规则/流量，只有「加订阅、更新、选一个节点」。
 *
 * <p>纪律：订阅 URL 只出现在添加/编辑输入框里，列表不显示 URL 和主机，
 * 本类不打任何日志；更新失败只展示数据层给的脱敏错误，旧缓存保留。
 * 更新是手动直连拉取（后台线程），不走当前代理。
 */
public final class SubscriptionUi {

    private SubscriptionUi() {}

    // ---------- 通用 UI 工具 ----------

    private static int dp(Context c, int v) {
        return Math.round(c.getResources().getDisplayMetrics().density * v);
    }

    private static TextView text(Context c, CharSequence s, float sp, int colorRes) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(ContextCompat.getColor(c, colorRes));
        return t;
    }

    private static TextView button(Context c, CharSequence s, int textColorRes) {
        TextView b = new TextView(c);
        b.setText(s);
        b.setTextSize(12f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setTextColor(ContextCompat.getColor(c, textColorRes));
        b.setBackgroundResource(R.drawable.bg_editbtn);
        b.setPadding(dp(c, 8), dp(c, 8), dp(c, 8), dp(c, 8));
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    private static EditText input(Context c, CharSequence hint, int inputType) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(ContextCompat.getColor(c, R.color.text_muted));
        e.setTextColor(ContextCompat.getColor(c, R.color.text_primary));
        e.setTextSize(14f);
        e.setBackgroundResource(R.drawable.bg_input);
        e.setPadding(dp(c, 10), dp(c, 10), dp(c, 10), dp(c, 10));
        if (inputType != 0) e.setInputType(inputType);
        return e;
    }

    private static LinearLayout card(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundResource(R.drawable.bg_card);
        l.setPadding(dp(c, 12), dp(c, 12), dp(c, 12), dp(c, 12));
        return l;
    }

    private static boolean alive(Activity a) {
        return a != null && !a.isFinishing() && !a.isDestroyed();
    }

    private static Context ctx(Activity a, Context themed) {
        return themed == null ? a : themed;
    }

    // ---------- ProxyField ----------

    public static final class ProxyField {
        private final Context context;
        private final EditText input;
        private final SubscriptionStore subscriptions;
        private String selectedRef;
        private String displayedText;

        public ProxyField(Context context, EditText input, SubscriptionStore subscriptions) {
            this.context = context;
            this.input = input;
            this.subscriptions = subscriptions;
        }

        public void setValue(String proxy) {
            String p = proxy == null ? "" : proxy.trim();
            if (SubscriptionRef.isSubscriptionRef(p)) {
                // 畸形引用也只显示人话（describeRef 给固定文案），绝不露 sub:// 原文
                selectedRef = p;
                displayedText = describe();
                input.setText(displayedText);
                return;
            }
            selectedRef = null;
            displayedText = null;
            input.setText(proxy == null ? "" : proxy);
        }

        public String value() {
            String cur = input.getText() == null ? "" : input.getText().toString();
            if (selectedRef != null && displayedText != null && cur.equals(displayedText)) {
                return selectedRef;
            }
            // 手动编辑后视为普通链接，绝不把人类可读文本当作 ref 返回
            return cur.trim();
        }

        public void refreshDisplay() {
            if (selectedRef == null || displayedText == null) return;
            String cur = input.getText() == null ? "" : input.getText().toString();
            if (!cur.equals(displayedText)) return; // 用户已手动编辑，不覆盖
            String nd = describe();
            displayedText = nd;
            input.setText(nd);
        }

        private String describe() {
            String human = subscriptions.describeRef(selectedRef);
            if (human == null) human = "";
            SubscriptionStore.RefStatus st = subscriptions.checkRef(selectedRef);
            if (st != SubscriptionStore.RefStatus.OK) {
                human = human + context.getString(R.string.sub_ref_unavailable_suffix);
            }
            return human;
        }
    }

    // ---------- refError ----------

    public static String refError(Context context, SubscriptionStore subscriptions, String proxy) {
        if (proxy == null) return null;
        String p = proxy.trim();
        if (!SubscriptionRef.isSubscriptionRef(p)) return null;
        SubscriptionStore.RefStatus st = subscriptions.checkRef(p);
        switch (st) {
            case OK:
                return null;
            case MALFORMED:
                return context.getString(R.string.sub_ref_malformed);
            case SUBSCRIPTION_MISSING:
                return context.getString(R.string.sub_ref_missing);
            case NO_CACHE:
                return context.getString(R.string.sub_ref_no_cache);
            case NODE_MISSING:
                return context.getString(R.string.sub_ref_node_missing);
            default:
                return null;
        }
    }

    // ---------- 使用情况收集 ----------

    private static List<String> collectUsages(Context c, AccountsStore accounts, long subId, Set<String> nodeNames) {
        List<String> out = new ArrayList<>();
        if (accounts == null) return out;
        String global = accounts.getGlobalProxy();
        if (global != null) {
            SubscriptionRef r = SubscriptionRef.parse(global.trim());
            if (r != null && r.subscriptionId == subId && (nodeNames == null || nodeNames.contains(r.nodeName))) {
                out.add(c.getString(R.string.sub_usage_global_fmt, r.nodeName));
            }
        }
        List<Account> list = accounts.all();
        if (list != null) {
            for (Account a : list) {
                if (a == null || a.proxy == null) continue;
                SubscriptionRef r = SubscriptionRef.parse(a.proxy.trim());
                if (r != null && r.subscriptionId == subId && (nodeNames == null || nodeNames.contains(r.nodeName))) {
                    String nm = a.name == null ? "" : a.name;
                    out.add(c.getString(R.string.sub_usage_account_fmt, nm, r.nodeName));
                }
            }
        }
        return out;
    }

    private static String joinUsages(List<String> usages) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < usages.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(usages.get(i));
        }
        return sb.toString();
    }

    // ---------- showManage ----------

    public static void showManage(Activity activity, Context themed, SubscriptionStore subscriptions,
                                  AccountsStore accounts, Runnable onChanged) {
        if (!alive(activity)) return;
        final Context c = ctx(activity, themed);
        final Set<Long> inFlight = new HashSet<>();

        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(c, 18), dp(c, 10), dp(c, 18), dp(c, 6));

        TextView hint = text(c, c.getString(R.string.sub_manage_hint), 11.5f, R.color.text_muted);
        root.addView(hint);

        ScrollView scroll = new ScrollView(c);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 380));
        scroll.setLayoutParams(slp);
        LinearLayout list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        root.addView(scroll);

        AlertDialog.Builder b = new AlertDialog.Builder(activity);
        b.setTitle(R.string.sub_title);
        b.setView(root);
        b.setPositiveButton(R.string.sub_add, null);
        b.setNegativeButton(R.string.gs_done, null);
        final AlertDialog dialog = b.create();

        final Runnable rebuild = new Runnable() {
            @Override
            public void run() {
                list.removeAllViews();
                List<SubscriptionStore.Subscription> subs = subscriptions.all();
                if (subs == null || subs.isEmpty()) {
                    TextView empty = text(c, c.getString(R.string.sub_empty), 13f, R.color.text_muted);
                    empty.setPadding(dp(c, 4), dp(c, 12), dp(c, 4), dp(c, 12));
                    list.addView(empty);
                    return;
                }
                for (SubscriptionStore.Subscription s : subs) {
                    if (s == null) continue;
                    list.addView(buildCard(c, activity, subscriptions, accounts, s, inFlight, dialog, this, onChanged));
                }
            }
        };

        dialog.setOnShowListener(d -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v ->
                    showEditDialog(activity, c, subscriptions, accounts, null, dialog, rebuild, onChanged, inFlight));
            rebuild.run();
        });
        if (alive(activity)) dialog.show();
    }

    private static View buildCard(Context c, Activity activity, SubscriptionStore subscriptions,
                                  AccountsStore accounts, SubscriptionStore.Subscription s,
                                  Set<Long> inFlight, AlertDialog dialog, Runnable rebuild, Runnable onChanged) {
        LinearLayout card = card(c);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = dp(c, 8);
        card.setLayoutParams(clp);

        String name = s.name == null ? "" : s.name;
        TextView nameTv = text(c, name, 14f, R.color.text_primary);
        nameTv.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(nameTv);

        int nodeCount = s.nodeNames == null ? 0 : s.nodeNames.size();
        String updated = s.updatedAt > 0
                ? c.getString(R.string.sub_updated_fmt,
                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(s.updatedAt)))
                : c.getString(R.string.sub_never_updated);
        String meta = c.getString(R.string.sub_nodes_fmt, nodeCount) + " · " + updated;
        card.addView(text(c, meta, 11.5f, R.color.text_muted));

        if (s.lastError != null && !s.lastError.isEmpty()) {
            card.addView(text(c, c.getString(R.string.sub_last_error_fmt, s.lastError), 11.5f, R.color.del_btn_bg));
        }
        if (s.urlDecryptFailed) {
            card.addView(text(c, c.getString(R.string.sub_url_unavailable), 11.5f, R.color.del_btn_bg));
        }

        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(c, 8);
        row.setLayoutParams(rlp);

        final long id = s.id;
        boolean busy = inFlight.contains(id);

        TextView updateBtn = button(c, c.getString(busy ? R.string.sub_updating : R.string.sub_update), R.color.btn_gray_text);
        if (busy) {
            updateBtn.setEnabled(false);
            updateBtn.setAlpha(0.5f);
        }
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        blp.rightMargin = dp(c, 6);
        updateBtn.setLayoutParams(blp);
        updateBtn.setOnClickListener(v -> {
            if (inFlight.contains(id)) return;
            inFlight.add(id);
            rebuild.run();
            startRefresh(activity, c, subscriptions, accounts, id, inFlight, dialog, rebuild, onChanged);
        });
        row.addView(updateBtn);

        TextView editBtn = button(c, c.getString(R.string.sub_edit), R.color.btn_gray_text);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        elp.rightMargin = dp(c, 6);
        editBtn.setLayoutParams(elp);
        editBtn.setOnClickListener(v -> {
            SubscriptionStore.Subscription cur = subscriptions.findById(id);
            if (cur == null) return;
            showEditDialog(activity, c, subscriptions, accounts, cur, dialog, rebuild, onChanged, inFlight);
        });
        row.addView(editBtn);

        TextView delBtn = button(c, c.getString(R.string.btn_delete), R.color.del_btn_bg);
        delBtn.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        delBtn.setOnClickListener(v -> confirmDelete(activity, c, subscriptions, accounts, id, rebuild, onChanged));
        row.addView(delBtn);

        card.addView(row);
        return card;
    }

    private static void startRefresh(Activity activity, Context c, SubscriptionStore subscriptions,
                                     AccountsStore accounts, long id, Set<Long> inFlight,
                                     AlertDialog dialog, Runnable rebuild, Runnable onChanged) {
        Thread t = new Thread(() -> {
            SubscriptionStore.UpdateResult result;
            try {
                result = subscriptions.refresh(id);
                if (result != null && result.ok) {
                    // 引用字符串没变：不真重启的话核心快捷会继续跑旧缓存。
                    // 重启异常不许把已成功的更新报成失败
                    try {
                        ProxyCore.restartIfSubscriptionRefreshed(id);
                    } catch (Throwable ignored) {
                    }
                }
            } catch (Throwable e) {
                result = null;
            }
            final SubscriptionStore.UpdateResult r = result;
            if (activity == null) return;
            activity.runOnUiThread(() -> {
                inFlight.remove(id);
                if (!alive(activity)) return;
                if (dialog.isShowing()) rebuild.run();
                if (onChanged != null) onChanged.run();
                SubscriptionStore.Subscription s = subscriptions.findById(id);
                if (s == null) return; // 已被删除，跳过结果提示
                String name = s.name == null ? "" : s.name;
                if (r == null) {
                    showResult(activity, c, c.getString(R.string.sub_update_failed_fmt, name, ""));
                    return;
                }
                if (r.ok) {
                    Toast.makeText(activity, c.getString(R.string.sub_updated_ok_fmt, name, r.nodeCount), Toast.LENGTH_SHORT).show();
                    if (r.disappeared != null && !r.disappeared.isEmpty()) {
                        showDisappeared(activity, c, accounts, id, name, r.disappeared);
                    }
                } else {
                    String err = r.error == null ? "" : r.error;
                    showResult(activity, c, c.getString(R.string.sub_update_failed_fmt, name, err));
                }
            });
        });
        t.setDaemon(true);
        t.start();
    }

    private static void showResult(Activity activity, Context c, String msg) {
        if (!alive(activity)) return;
        new AlertDialog.Builder(activity)
                .setTitle(R.string.sub_title)
                .setMessage(msg)
                .setPositiveButton(R.string.gs_done, null)
                .show();
    }

    private static void showDisappeared(Activity activity, Context c, AccountsStore accounts,
                                        long subId, String name, List<String> disappeared) {
        if (!alive(activity)) return;
        int max = Math.min(15, disappeared.size());
        StringBuilder sb = new StringBuilder();
        Set<String> gone = new HashSet<>();
        for (int i = 0; i < disappeared.size(); i++) {
            String n = disappeared.get(i);
            if (n == null) continue;
            gone.add(n);
            if (i < max) {
                if (sb.length() > 0) sb.append('\n');
                sb.append("· ").append(n);
            }
        }
        if (disappeared.size() > max) {
            sb.append('\n').append(c.getString(R.string.sub_disappeared_more_fmt, disappeared.size() - max));
        }
        String msg = c.getString(R.string.sub_disappeared_fmt, name, sb.toString());

        List<String> usages = collectUsages(c, accounts, subId, gone);
        if (!usages.isEmpty()) {
            msg = msg + "\n\n" + c.getString(R.string.sub_in_use_warning_fmt, joinUsages(usages));
        }
        new AlertDialog.Builder(activity)
                .setTitle(R.string.sub_disappeared_title)
                .setMessage(msg)
                .setPositiveButton(R.string.gs_done, null)
                .show();
    }

    private static void confirmDelete(Activity activity, Context c, SubscriptionStore subscriptions,
                                      AccountsStore accounts, long id, Runnable rebuild, Runnable onChanged) {
        if (!alive(activity)) return;
        SubscriptionStore.Subscription s = subscriptions.findById(id);
        if (s == null) return;
        String name = s.name == null ? "" : s.name;
        String msg = c.getString(R.string.sub_delete_msg_fmt, name);
        // null = 该订阅任意节点，包括已经消失但仍被引用的
        List<String> usages = collectUsages(c, accounts, id, null);
        if (!usages.isEmpty()) {
            msg = msg + "\n\n" + c.getString(R.string.sub_delete_in_use_fmt, joinUsages(usages));
        }
        new AlertDialog.Builder(activity)
                .setTitle(R.string.sub_delete_title)
                .setMessage(msg)
                .setPositiveButton(R.string.btn_delete, (d, w) -> {
                    subscriptions.remove(id);
                    if (alive(activity)) rebuild.run();
                    if (onChanged != null) onChanged.run();
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    // ---------- 新增/编辑对话框 ----------

    private static void showEditDialog(Activity activity, Context c, SubscriptionStore subscriptions,
                                       AccountsStore accounts,
                                       SubscriptionStore.Subscription existing, AlertDialog manageDialog,
                                       Runnable rebuild, Runnable onChanged, Set<Long> inFlight) {
        if (!alive(activity)) return;
        boolean isEdit = existing != null;

        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(c, 18), dp(c, 10), dp(c, 18), dp(c, 6));

        EditText nameInput = input(c, c.getString(R.string.sub_name_hint), InputType.TYPE_CLASS_TEXT);
        nameInput.setSingleLine(true);
        root.addView(nameInput);

        EditText urlInput = input(c, c.getString(R.string.sub_url_hint),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        urlInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        urlInput.setMaxLines(3);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ulp.topMargin = dp(c, 8);
        urlInput.setLayoutParams(ulp);
        root.addView(urlInput);

        TextView error = text(c, "", 11.5f, R.color.del_btn_bg);
        error.setVisibility(View.GONE);
        LinearLayout.LayoutParams erlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        erlp.topMargin = dp(c, 6);
        error.setLayoutParams(erlp);
        root.addView(error);

        String oldUrl = "";
        if (isEdit) {
            nameInput.setText(existing.name == null ? "" : existing.name);
            oldUrl = existing.url == null ? "" : existing.url;
            urlInput.setText(oldUrl);
        }

        AlertDialog.Builder b = new AlertDialog.Builder(activity);
        b.setTitle(isEdit ? R.string.sub_edit_title : R.string.sub_add);
        b.setView(root);
        b.setPositiveButton(R.string.sub_save, null);
        b.setNegativeButton(R.string.btn_cancel, null);
        AlertDialog d = b.create();

        final String oldUrlFinal = oldUrl;
        d.setOnShowListener(dd -> d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = nameInput.getText() == null ? "" : nameInput.getText().toString().trim();
            String url = urlInput.getText() == null ? "" : urlInput.getText().toString().trim();
            if (!isEdit) {
                if (url.isEmpty()) {
                    error.setText(R.string.sub_invalid_url);
                    error.setVisibility(View.VISIBLE);
                    return;
                }
                SubscriptionStore.Subscription added = subscriptions.add(name, url);
                if (added == null) {
                    error.setText(R.string.sub_invalid_url);
                    error.setVisibility(View.VISIBLE);
                    return;
                }
                d.dismiss();
                if (alive(activity) && manageDialog.isShowing()) rebuild.run();
                if (onChanged != null) onChanged.run();
                if (alive(activity)) {
                    inFlight.add(added.id);
                    if (manageDialog.isShowing()) rebuild.run();
                    startRefresh(activity, c, subscriptions, accounts, added.id, inFlight, manageDialog, rebuild, onChanged);
                }
            } else {
                String urlArg = url.isEmpty() ? null : url;
                boolean ok = subscriptions.update(existing.id, name, urlArg);
                if (!ok) {
                    error.setText(urlArg != null ? R.string.sub_invalid_url : R.string.sub_save_failed);
                    error.setVisibility(View.VISIBLE);
                    return;
                }
                d.dismiss();
                if (alive(activity) && manageDialog.isShowing()) rebuild.run();
                if (onChanged != null) onChanged.run();
                boolean urlChanged = !url.isEmpty() && !url.equals(oldUrlFinal);
                if (urlChanged && alive(activity) && !inFlight.contains(existing.id)) {
                    inFlight.add(existing.id);
                    if (manageDialog.isShowing()) rebuild.run();
                    startRefresh(activity, c, subscriptions, accounts, existing.id, inFlight, manageDialog, rebuild, onChanged);
                }
            }
        }));
        if (alive(activity)) d.show();
    }

    // ---------- showPickNode ----------

    public static void showPickNode(Activity activity, Context themed, SubscriptionStore subscriptions,
                                    AccountsStore accounts, String currentProxy,
                                    java.util.function.Consumer<String> onPicked, Runnable onChanged) {
        if (!alive(activity)) return;
        final Context c = ctx(activity, themed);
        List<SubscriptionStore.Subscription> subs = subscriptions.all();
        if (subs == null || subs.isEmpty()) {
            new AlertDialog.Builder(activity)
                    .setTitle(R.string.sub_pick_title)
                    .setMessage(R.string.sub_pick_empty)
                    .setPositiveButton(R.string.sub_manage, (d, w) ->
                            showManage(activity, themed, subscriptions, accounts, onChanged))
                    .setNegativeButton(R.string.btn_cancel, null)
                    .show();
            return;
        }

        final List<SubscriptionStore.Subscription> list = new ArrayList<>(subs);
        String[] labels = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            SubscriptionStore.Subscription s = list.get(i);
            String nm = s.name == null ? "" : s.name;
            int cnt = s.nodeNames == null ? 0 : s.nodeNames.size();
            labels[i] = nm + " · " + c.getString(R.string.sub_nodes_fmt, cnt);
        }

        new AlertDialog.Builder(activity)
                .setTitle(R.string.sub_pick_title)
                .setItems(labels, (d, which) -> {
                    if (which < 0 || which >= list.size()) return;
                    SubscriptionStore.Subscription s = list.get(which);
                    int cnt = s.nodeNames == null ? 0 : s.nodeNames.size();
                    if (cnt == 0) {
                        Toast.makeText(activity, c.getString(R.string.sub_no_nodes_fmt, s.name == null ? "" : s.name), Toast.LENGTH_SHORT).show();
                        showManage(activity, themed, subscriptions, accounts, onChanged);
                        return;
                    }
                    showNodeList(activity, c, subscriptions, s, currentProxy, onPicked);
                })
                .setPositiveButton(R.string.sub_manage, (d, w) ->
                        showManage(activity, themed, subscriptions, accounts, onChanged))
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private static void showNodeList(Activity activity, Context c, SubscriptionStore subscriptions,
                                     SubscriptionStore.Subscription s, String currentProxy,
                                     java.util.function.Consumer<String> onPicked) {
        if (!alive(activity)) return;
        final long subId = s.id;
        final List<String> allNodes = new ArrayList<>();
        if (s.nodeNames != null) {
            for (String n : s.nodeNames) if (n != null) allNodes.add(n);
        }

        long curSubId = -1;
        String curNode = null;
        if (currentProxy != null) {
            SubscriptionRef r = SubscriptionRef.parse(currentProxy.trim());
            if (r != null) {
                curSubId = r.subscriptionId;
                curNode = r.nodeName;
            }
        }
        final long curSubIdF = curSubId;
        final String curNodeF = curNode;

        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(c, 18), dp(c, 10), dp(c, 18), dp(c, 6));

        EditText search = input(c, c.getString(R.string.sub_node_search_hint),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setSingleLine(true);
        search.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        root.addView(search);

        TextView count = text(c, "", 11.5f, R.color.text_muted);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(c, 6);
        count.setLayoutParams(clp);
        root.addView(count);

        ListView lv = new ListView(c);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 360));
        llp.topMargin = dp(c, 6);
        lv.setLayoutParams(llp);
        root.addView(lv);

        final List<String> shown = new ArrayList<>();
        final ArrayAdapter<String> adapter = new ArrayAdapter<String>(c, android.R.layout.simple_list_item_1, shown) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView tv = (TextView) super.getView(position, convertView, parent);
                String node = getItem(position);
                boolean isCurrent = curSubIdF == subId && node != null && node.equals(curNodeF);
                tv.setText(isCurrent ? "✓ " + node : (node == null ? "" : node));
                tv.setTextColor(ContextCompat.getColor(c, R.color.text_primary));
                tv.setTextSize(14f);
                tv.setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10));
                return tv;
            }
        };
        lv.setAdapter(adapter);

        final Runnable applyFilter = new Runnable() {
            @Override
            public void run() {
                String q = search.getText() == null ? "" : search.getText().toString().trim();
                String ql = q.toLowerCase(Locale.ROOT);
                shown.clear();
                for (String n : allNodes) {
                    if (ql.isEmpty() || n.toLowerCase(Locale.ROOT).contains(ql)) shown.add(n);
                }
                adapter.notifyDataSetChanged();
                if (shown.isEmpty() && !allNodes.isEmpty()) {
                    count.setText(R.string.sub_node_no_match);
                } else {
                    count.setText(c.getString(R.string.sub_node_count_fmt, shown.size()));
                }
            }
        };
        applyFilter.run();

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int cnt, int after) {}
            @Override public void onTextChanged(CharSequence s, int st, int before, int cnt) {}
            @Override public void afterTextChanged(Editable e) { applyFilter.run(); }
        });

        AlertDialog.Builder b = new AlertDialog.Builder(activity);
        b.setTitle(s.name == null ? "" : s.name);
        b.setView(root);
        b.setNegativeButton(R.string.btn_cancel, null);
        AlertDialog d = b.create();

        lv.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= shown.size()) return;
            String node = shown.get(position);
            String ref = SubscriptionRef.encode(subId, node);
            if (ref != null) {
                d.dismiss();
                if (onPicked != null) onPicked.accept(ref);
            }
        });
        if (alive(activity)) d.show();
    }

    // ---------- 开源许可 ----------

    public static void showOpenSourceLicenses(Activity activity, Context themed) {
        if (!alive(activity)) return;
        final Context c = ctx(activity, themed);
        ScrollView scroll = new ScrollView(c);
        TextView tv = text(c, c.getString(R.string.licenses_mihomo)
                + "\n\n" + readBundledLicense(c), 12f, R.color.text_primary);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(c, 18), dp(c, 10), dp(c, 18), dp(c, 10));
        scroll.addView(tv);

        new AlertDialog.Builder(activity)
                .setTitle(R.string.licenses_title)
                .setView(scroll)
                .setPositiveButton(R.string.gs_done, null)
                .setNeutralButton(R.string.licenses_source, (d, w) -> {
                    try {
                        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/MetaCubeX/mihomo/tree/v1.19.35"));
                        activity.startActivity(i);
                    } catch (Throwable ignored) {
                        // 无浏览器可用则忽略
                    }
                })
                .show();
    }

    /** assets 里的 GPL-3.0 全文（与 docs/licenses 同一份）；读不到时给官方链接。 */
    private static String readBundledLicense(Context c) {
        try (InputStream in = c.getAssets().open("licenses/mihomo-GPL-3.0.txt")) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) >= 0) buf.write(chunk, 0, n);
            return new String(buf.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "GNU General Public License v3.0: https://www.gnu.org/licenses/gpl-3.0.html";
        }
    }
}
