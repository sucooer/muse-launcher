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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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

    /**
     * 代理输入区状态：输入框永远只装手动链接（不再把订阅节点的人话塞进
     * 输入框），订阅引用单独持有，当前来源可切手动/订阅/不使用，切走不丢
     * 另一份。手改输入框 = 想用手动，自动切到手动（订阅选择仍保留）；
     * 从订阅选节点 = 切到订阅（手动链接仍在输入框里）。
     */
    public static final class ProxyField {
        private final Context context;
        private final EditText input;
        private final SubscriptionStore subscriptions;
        private String subscriptionRef = "";
        private String active = ProxySources.UNSET;
        private boolean programmatic;
        private TextView status;
        private TextView manualBtn;
        private TextView subscriptionBtn;
        private TextView noneBtn;

        public ProxyField(Context context, EditText input, SubscriptionStore subscriptions) {
            this.context = context;
            this.input = input;
            this.subscriptions = subscriptions;
            input.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
                @Override public void afterTextChanged(Editable e) {
                    if (programmatic) return;
                    active = ProxySources.MANUAL;
                    refreshDisplay();
                }
            });
        }

        /** 绑定来源状态行与三选一按钮（布局里可缺，缺了只是不显示）。 */
        public void bindSourceControls(TextView status, TextView manualBtn,
                                       TextView subscriptionBtn, TextView noneBtn) {
            this.status = status;
            this.manualBtn = manualBtn;
            this.subscriptionBtn = subscriptionBtn;
            this.noneBtn = noneBtn;
            if (manualBtn != null) manualBtn.setOnClickListener(v -> select(ProxySources.MANUAL));
            if (subscriptionBtn != null) {
                subscriptionBtn.setOnClickListener(v -> select(ProxySources.SUBSCRIPTION));
            }
            if (noneBtn != null) noneBtn.setOnClickListener(v -> select(ProxySources.NONE));
            refreshDisplay();
        }

        private void select(String source) {
            active = source;
            refreshDisplay();
        }

        public void setSources(ProxySources sources) {
            ProxySources v = sources == null ? ProxySources.empty() : sources;
            subscriptionRef = v.subscription;
            active = v.active;
            programmatic = true;
            try {
                input.setText(v.manual);
            } finally {
                programmatic = false;
            }
            refreshDisplay();
        }

        /** 当前三份（手动取输入框现文）；输入框里手打 sub:// 也会归到订阅引用。 */
        public ProxySources sources() {
            String manual = input.getText() == null ? "" : input.getText().toString();
            return ProxySources.of(manual, subscriptionRef, active);
        }

        /** 当前选中的一条（测活/启动用），空 = 这一级不设代理。 */
        public String value() {
            return sources().current();
        }

        /** 已存的订阅引用（选节点弹窗标当前节点用，哪怕现在启用的是手动）。 */
        public String subscriptionRef() {
            return subscriptionRef;
        }

        public void pickSubscription(String ref) {
            subscriptionRef = ref == null ? "" : ref.trim();
            active = ProxySources.SUBSCRIPTION;
            refreshDisplay();
        }

        /** 预填/探测到一条手动链接：填进输入框并启用手动，订阅选择保留。 */
        public void setManual(String link) {
            programmatic = true;
            try {
                input.setText(link == null ? "" : link);
            } finally {
                programmatic = false;
            }
            active = ProxySources.MANUAL;
            refreshDisplay();
        }

        public void refreshDisplay() {
            ProxySources v = sources();
            // 输入框手打了 sub:// 时 sources() 已归类，把状态同步回来免得显示串
            subscriptionRef = v.subscription;
            active = v.active;
            highlight(manualBtn, ProxySources.MANUAL.equals(active));
            highlight(subscriptionBtn, ProxySources.SUBSCRIPTION.equals(active));
            highlight(noneBtn, ProxySources.NONE.equals(active)
                    || ProxySources.UNSET.equals(active));
            if (status == null) return;
            StringBuilder sb = new StringBuilder();
            if (ProxySources.MANUAL.equals(active)) {
                sb.append(context.getString(v.manual.isEmpty()
                        ? R.string.proxy_current_manual_empty : R.string.proxy_current_manual));
                if (!v.subscription.isEmpty()) {
                    sb.append('\n').append(context.getString(
                            R.string.proxy_stored_subscription_fmt, describe(v.subscription)));
                }
            } else if (ProxySources.SUBSCRIPTION.equals(active)) {
                sb.append(v.subscription.isEmpty()
                        ? context.getString(R.string.proxy_current_subscription_empty)
                        : context.getString(R.string.proxy_current_subscription_fmt,
                                describe(v.subscription)));
                if (!v.manual.isEmpty()) {
                    sb.append('\n').append(context.getString(R.string.proxy_stored_manual));
                }
            } else {
                sb.append(context.getString(R.string.proxy_current_none));
                if (!v.manual.isEmpty()) {
                    sb.append('\n').append(context.getString(R.string.proxy_stored_manual));
                }
                if (!v.subscription.isEmpty()) {
                    sb.append('\n').append(context.getString(
                            R.string.proxy_stored_subscription_fmt, describe(v.subscription)));
                }
            }
            status.setText(sb.toString());
            status.setVisibility(View.VISIBLE);
        }

        private void highlight(TextView btn, boolean on) {
            if (btn == null) return;
            btn.setBackgroundResource(on ? R.drawable.bg_editbtn_ok : R.drawable.bg_editbtn);
            btn.setTextColor(on ? ContextCompat.getColor(context, R.color.primary_text)
                    : ContextCompat.getColor(context, R.color.btn_gray_text));
        }

        private String describe(String ref) {
            String human = subscriptions.describeRef(ref);
            if (human == null || human.isEmpty()) human = context.getString(R.string.sub_ref_malformed);
            if (subscriptions.checkRef(ref) != SubscriptionStore.RefStatus.OK) {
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
        // 看已存的订阅引用（不只是当前启用的）：删订阅/节点消失时，
        // 没启用的那份选择同样会失效，也要告诉用户。
        List<String> out = new ArrayList<>();
        if (accounts == null) return out;
        ProxySources global = accounts.getGlobalProxySources();
        SubscriptionRef gr = SubscriptionRef.parse(global.subscription);
        if (gr != null && gr.subscriptionId == subId
                && (nodeNames == null || nodeNames.contains(gr.nodeName))) {
            out.add(c.getString(R.string.sub_usage_global_fmt, gr.nodeName)
                    + inactiveSuffix(c, global));
        }
        List<Account> list = accounts.all();
        if (list != null) {
            for (Account a : list) {
                if (a == null) continue;
                ProxySources v = a.proxySources();
                SubscriptionRef r = SubscriptionRef.parse(v.subscription);
                if (r != null && r.subscriptionId == subId
                        && (nodeNames == null || nodeNames.contains(r.nodeName))) {
                    out.add(c.getString(R.string.sub_usage_account_fmt,
                            a.name == null ? "" : a.name, r.nodeName) + inactiveSuffix(c, v));
                }
            }
        }
        return out;
    }

    private static String inactiveSuffix(Context c, ProxySources v) {
        return ProxySources.SUBSCRIPTION.equals(v.active)
                ? "" : c.getString(R.string.sub_usage_inactive_suffix);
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

    private static int saveErrorText(SubscriptionStore.SaveError e) {
        switch (e) {
            case INVALID_URL:
                return R.string.sub_invalid_url;
            case DUPLICATE_NAME:
                return R.string.sub_duplicate_name;
            case NOT_FOUND:
                return R.string.sub_not_found;
            default:
                return R.string.sub_save_failed;
        }
    }

    private static void showEditDialog(Activity activity, Context c, SubscriptionStore subscriptions,
                                       AccountsStore accounts,
                                       SubscriptionStore.Subscription existing, AlertDialog manageDialog,
                                       Runnable rebuild, Runnable onChanged, Set<Long> inFlight) {
        if (!alive(activity)) return;
        boolean isEdit = existing != null;

        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(c, 18), dp(c, 10), dp(c, 18), dp(c, 12));

        EditText nameInput = input(c, c.getString(isEdit
                ? R.string.sub_name_hint_edit : R.string.sub_name_hint), InputType.TYPE_CLASS_TEXT);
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

        TextView error = text(c, "", 12f, R.color.del_btn_bg);
        error.setVisibility(View.GONE);
        LinearLayout.LayoutParams erlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        erlp.topMargin = dp(c, 8);
        error.setLayoutParams(erlp);
        root.addView(error);

        if (isEdit) {
            // 现名现址都预填；名称清空保存 = 保持原名（数据层定死），不是校验失败
            nameInput.setText(existing.name == null ? "" : existing.name);
            urlInput.setText(existing.url == null ? "" : existing.url);
        }

        // 保存/取消做成弹窗内容里的自有按钮、显示前就绑好监听：不再靠
        // OnShowListener 事后改 AlertDialog 按钮监听，失败原因也紧挨按钮显示，
        // 键盘弹着也看得见，不会「点了没反应」。
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(c, 14);
        row.setLayoutParams(rlp);
        TextView cancelBtn = button(c, c.getString(R.string.btn_cancel), R.color.btn_gray_text);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.rightMargin = dp(c, 8);
        cancelBtn.setLayoutParams(clp);
        cancelBtn.setPadding(dp(c, 8), dp(c, 11), dp(c, 8), dp(c, 11));
        TextView saveBtn = button(c, c.getString(R.string.sub_save), R.color.btn_gray_text);
        saveBtn.setBackgroundResource(R.drawable.bg_blue_btn);
        saveBtn.setTextColor(ContextCompat.getColor(c, R.color.primary_text));
        saveBtn.setTextSize(13f);
        saveBtn.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f));
        saveBtn.setPadding(dp(c, 8), dp(c, 11), dp(c, 8), dp(c, 11));
        row.addView(cancelBtn);
        row.addView(saveBtn);
        root.addView(row);

        ScrollView scroll = new ScrollView(c);
        scroll.addView(root);
        AlertDialog d = new AlertDialog.Builder(activity)
                .setTitle(isEdit ? R.string.sub_edit_title : R.string.sub_add)
                .setView(scroll)
                .create();
        cancelBtn.setOnClickListener(v -> d.dismiss());
        saveBtn.setOnClickListener(v -> {
            String name = nameInput.getText() == null ? "" : nameInput.getText().toString().trim();
            String url = urlInput.getText() == null ? "" : urlInput.getText().toString();
            SubscriptionStore.SaveResult result = isEdit
                    ? subscriptions.updateDetailed(existing.id, name, url)
                    : subscriptions.addDetailed(name, url);
            if (!result.ok()) {
                error.setText(saveErrorText(result.error));
                error.setVisibility(View.VISIBLE);
                return;
            }
            SubscriptionStore.Subscription saved = result.subscription;
            d.dismiss();
            Toast.makeText(activity, c.getString(R.string.sub_saved_fmt,
                    saved.name == null ? "" : saved.name), Toast.LENGTH_SHORT).show();
            if (alive(activity) && manageDialog.isShowing()) rebuild.run();
            if (onChanged != null) onChanged.run();
            // 新建或改了地址才自动更新；只改名/没改不重拉（旧缓存照用）
            if (result.urlChanged && alive(activity) && !inFlight.contains(saved.id)) {
                inFlight.add(saved.id);
                if (manageDialog.isShowing()) rebuild.run();
                startRefresh(activity, c, subscriptions, accounts, saved.id, inFlight, manageDialog, rebuild, onChanged);
            }
        });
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

        // 延迟结果（先加载已持久化的旧结果）
        final Map<String, NodeDelay.Result> delays = new HashMap<>(new NodeDelayStore(c).load(subscriptions, s));

        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(c, 18), dp(c, 10), dp(c, 18), dp(c, 6));

        EditText search = input(c, c.getString(R.string.sub_node_search_hint),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setSingleLine(true);
        search.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        root.addView(search);

        // 计数行：左侧计数，右侧测速/取消按钮
        LinearLayout countRow = new LinearLayout(c);
        countRow.setOrientation(LinearLayout.HORIZONTAL);
        countRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams crlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crlp.topMargin = dp(c, 6);
        countRow.setLayoutParams(crlp);
        root.addView(countRow);

        final TextView count = text(c, "", 11.5f, R.color.text_muted);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        count.setLayoutParams(clp);
        countRow.addView(count);

        final TextView testBtn = button(c, c.getString(R.string.sub_delay_test), R.color.btn_gray_text);
        LinearLayout.LayoutParams tblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tblp.leftMargin = dp(c, 8);
        testBtn.setLayoutParams(tblp);
        countRow.addView(testBtn);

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
                LinearLayout row;
                TextView name;
                TextView delay;
                if (convertView instanceof LinearLayout && ((LinearLayout) convertView).getChildCount() == 2) {
                    row = (LinearLayout) convertView;
                    name = (TextView) row.getChildAt(0);
                    delay = (TextView) row.getChildAt(1);
                } else {
                    row = new LinearLayout(c);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10));
                    name = new TextView(c);
                    name.setLayoutParams(new LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    name.setTextSize(14f);
                    name.setTextColor(ContextCompat.getColor(c, R.color.text_primary));
                    delay = new TextView(c);
                    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    dlp.leftMargin = dp(c, 8);
                    delay.setLayoutParams(dlp);
                    delay.setTextSize(12f);
                    delay.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                    delay.setSingleLine(true);
                    row.addView(name);
                    row.addView(delay);
                    // 子视图不拦截点击，保证 ListView 项可点
                    name.setClickable(false);
                    name.setFocusable(false);
                    delay.setClickable(false);
                    delay.setFocusable(false);
                }
                String node = getItem(position);
                boolean isCurrent = curSubIdF == subId && node != null && node.equals(curNodeF);
                name.setText(isCurrent ? "✓ " + node : (node == null ? "" : node));
                name.setTextColor(ContextCompat.getColor(c, R.color.text_primary));
                NodeDelay.Result r = node == null ? null : delays.get(node);
                delay.setText(delayText(c, r));
                delay.setTextColor(ContextCompat.getColor(c, delayColor(r)));
                return row;
            }
        };
        lv.setAdapter(adapter);

        // 测速状态
        final boolean[] testing = new boolean[]{false};
        final boolean[] cleared = new boolean[]{false};
        final int[] progress = new int[]{0, 0};
        final NodeDelayEngine.Handle[] handleRef = new NodeDelayEngine.Handle[]{null};
        final boolean[] dismissed = new boolean[]{false};

        final Runnable refreshCount = new Runnable() {
            @Override
            public void run() {
                if (testing[0]) {
                    count.setText(c.getString(R.string.sub_delay_testing_fmt, progress[0], progress[1]));
                    return;
                }
                if (shown.isEmpty() && !allNodes.isEmpty()) {
                    count.setText(R.string.sub_node_no_match);
                } else {
                    count.setText(c.getString(R.string.sub_node_count_fmt, shown.size()));
                }
            }
        };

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
                // 测速中不覆盖进度文本
                if (!testing[0]) refreshCount.run();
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

        // 无节点时隐藏测速按钮
        if (allNodes.isEmpty()) {
            testBtn.setVisibility(View.GONE);
        }

        testBtn.setOnClickListener(v -> {
            if (testing[0]) {
                NodeDelayEngine.Handle h = handleRef[0];
                if (h != null) h.cancel();
                return;
            }
            if (allNodes.isEmpty()) return;
            testing[0] = true;
            cleared[0] = false;
            progress[0] = 0;
            progress[1] = allNodes.size();
            testBtn.setText(R.string.btn_cancel);
            refreshCount.run();
            NodeDelayEngine.Handle h = new NodeDelayEngine(c).start(subId, new NodeDelayEngine.Listener() {
                @Override
                public void onResult(String nodeName, NodeDelay.Result result, int done, int total) {
                    if (dismissed[0] || !alive(activity)) return;
                    if (!cleared[0]) {
                        // 首次结果才清空旧数据，启动失败时保留旧数字
                        delays.clear();
                        cleared[0] = true;
                    }
                    if (nodeName != null) delays.put(nodeName, result);
                    progress[0] = done;
                    progress[1] = total;
                    adapter.notifyDataSetChanged();
                    refreshCount.run();
                }

                @Override
                public void onFinished(NodeDelayEngine.Summary summary) {
                    if (dismissed[0] || !alive(activity)) return;
                    testing[0] = false;
                    handleRef[0] = null;
                    testBtn.setText(R.string.sub_delay_test);
                    refreshCount.run();
                    adapter.notifyDataSetChanged();
                    if (summary != null && summary.error != null) {
                        Toast.makeText(activity, summary.error, Toast.LENGTH_LONG).show();
                    }
                }
            });
            handleRef[0] = h;
        });

        lv.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= shown.size()) return;
            String node = shown.get(position);
            String ref = SubscriptionRef.encode(subId, node);
            if (ref != null) {
                // 选择节点前先取消测速（已测结果由引擎持久化）
                NodeDelayEngine.Handle h = handleRef[0];
                if (h != null) h.cancel();
                d.dismiss();
                if (onPicked != null) onPicked.accept(ref);
            }
        });

        d.setOnDismissListener(dialog -> {
            dismissed[0] = true;
            NodeDelayEngine.Handle h = handleRef[0];
            if (h != null) h.cancel();
        });

        if (alive(activity)) d.show();
    }

    private static String delayText(Context c, NodeDelay.Result r) {
        if (r == null) return "";
        switch (r.status) {
            case OK:
                return r.delayMs + " ms";
            case TIMEOUT:
                return c.getString(R.string.sub_delay_timeout);
            case FAILED:
                return c.getString(R.string.sub_delay_failed);
            case UNSUPPORTED:
                return c.getString(R.string.sub_delay_unsupported);
            default:
                return "";
        }
    }

    private static int delayColor(NodeDelay.Result r) {
        NodeDelay.Tier tier = NodeDelay.tierOf(r);
        switch (tier) {
            case GOOD: return R.color.delay_good;
            case FAIR: return R.color.delay_fair;
            case SLOW: return R.color.delay_slow;
            case BAD: return R.color.delay_bad;
            default: return R.color.text_dim;
        }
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
