package com.seekstars.muselauncher;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

/** Drawer tools and explicitly initiated share/selection actions. */
final class ProductivityPanels {
    interface Host {
        Context uiContext();
        boolean isChinese();
        List<Account> allAccounts();
        long currentAccountId();
        String currentAccountName();
        String currentPageUrl();
        Map<Long, Long> cooldownSnapshot();
        void toast(String message);
        void openAccount(long accountId, String optionalUrl);
        void sendQuickAskSideChat(long accountId, String promptText);
        void openAccountAndFillPrompt(long accountId, String promptText, BooleanSupplier active, IntConsumer result);
        default void openAccountAndFillImage(long accountId, String caption, QuickAskImage image,
                                             BooleanSupplier active, IntConsumer result) {
            result.accept(R.string.prod_quick_image_failed);
        }
    }

    private ProductivityPanels() { }

    static void showQuickAskDialog(Host host, QuickAskHelper.QuickAskDraft draft) {
        showComposer(host, draft, -1L, null, null);
    }

    static WorkbenchSheet showSharedQuickAsk(Host host, QuickAskHelper.QuickAskDraft draft,
                                             QuickAskImage.Source image, ExecutorService executor) {
        return showComposer(host, draft, -1L, image, executor);
    }

    static void showForwardDialog(Host host, long sourceId, String text) {
        showComposer(host, QuickAskHelper.fromSharedPayload("", text, false, ""), sourceId, null, null);
    }

    private static WorkbenchSheet showComposer(Host host, QuickAskHelper.QuickAskDraft draft, long excludedId,
                                               QuickAskImage.Source source, ExecutorService executor) {
        Context ctx = host.uiContext();
        if ((draft != null && draft.hasSharedImage) != (source != null)) {
            host.toast(ctx.getString(R.string.prod_quick_image_invalid));
            return null;
        }
        List<Account> targets = new ArrayList<>();
        List<String> names = new ArrayList<>();
        int selected = 0;
        for (Account a : host.allAccounts()) {
            if (a == null || a.hibernated || a.id == excludedId || a.id <= 0) continue;
            if (a.id == host.currentAccountId()) selected = targets.size();
            targets.add(a);
            names.add(a.logged ? a.name : ctx.getString(R.string.work_signed_out, a.name));
        }
        boolean forwarding = excludedId > 0;
        if (targets.isEmpty()) {
            host.toast(ctx.getString(forwarding ? R.string.work_no_target : R.string.prod_quick_ask_no_account));
            return null;
        }
        WorkbenchSheet sheet = new WorkbenchSheet(ctx, R.drawable.ic_work_quick_ask,
                ctx.getText(forwarding ? R.string.work_forward : R.string.prod_quick_ask_title));
        LinearLayout row = sheet.row(sheet.body);
        sheet.text(row, ctx.getText(R.string.prod_quick_ask_target), 13, R.color.text_muted, false);
        Spinner picker = sheet.picker(row, names, R.string.prod_quick_ask_target);
        sheet.expand(picker);
        picker.setSelection(selected);
        LinearLayout attachment = source != null ? sheet.row(sheet.body) : null;
        EditText input = sheet.field(sheet.body, ctx.getText(source != null ? R.string.prod_quick_caption
                : R.string.work_ask_placeholder), source != null ? 3 : 4,
                draft == null ? "" : draft.text);
        input.setSelection(input.length());
        if (draft != null && draft.truncated) {
            sheet.note(ctx.getString(R.string.work_truncated, QuickAskHelper.MAX_DRAFT_CHARS));
        }
        if (source == null) {
            sheet.secondary(R.string.prod_quick_ask_open_web, () ->
                    submit(host, sheet, targets, picker, input, false, null));
            sheet.primary(R.string.prod_quick_ask_send, () ->
                    submit(host, sheet, targets, picker, input, true, null));
        } else {
            ImageView preview = new ImageView(sheet.getContext());
            preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
            preview.setPadding(0, 0, sheet.dp(8), 0);
            preview.setVisibility(View.GONE);
            attachment.addView(preview, sheet.dp(88), sheet.dp(80));
            TextView status = sheet.text(attachment, "", 13, R.color.text_muted, false);
            sheet.expand(status);
            Handler main = new Handler(Looper.getMainLooper());
            class Loader {
                CancellationSignal signal;
                Future<?> worker;
                final Runnable timeout = () -> {
                    cancel();
                    failed(R.string.prod_quick_image_timeout);
                };
                void cancel() {
                    main.removeCallbacks(timeout);
                    if (signal == null) return;
                    CancellationSignal pending = signal;
                    signal = null;
                    if (worker != null) worker.cancel(true);
                    // A remote provider can block closing its pipe. Do not wait on the main thread.
                    java.util.concurrent.ForkJoinPool.commonPool().execute(pending::cancel);
                }
                void failed(int error) {
                    if (!sheet.isShowing()) return;
                    status.setText(error);
                    sheet.primary(R.string.prod_quick_image_retry, this::load);
                    sheet.findViewById(android.R.id.button1).setEnabled(true);
                }
                void load() {
                    status.setText(R.string.prod_quick_image_reading);
                    sheet.primary(R.string.prod_quick_image_attach, () -> { });
                    sheet.findViewById(android.R.id.button1).setEnabled(false);
                    CancellationSignal attempt = signal = new CancellationSignal();
                    main.postDelayed(timeout, 10_000L);
                    try {
                        worker = executor.submit(() -> {
                            try {
                                QuickAskImage image = QuickAskImage.read(ctx.getContentResolver(), source, attempt);
                                main.post(() -> {
                                    if (signal != attempt || !sheet.isShowing()) return;
                                    main.removeCallbacks(timeout);
                                    signal = null;
                                    preview.setImageBitmap(image.preview);
                                    preview.setVisibility(View.VISIBLE);
                                    preview.setContentDescription(image.name);
                                    status.setText(ctx.getString(R.string.prod_quick_ask_image_note, image.name));
                                    sheet.primary(R.string.prod_quick_image_attach, () ->
                                            submit(host, sheet, targets, picker, input, false, image));
                                    sheet.findViewById(android.R.id.button1).setEnabled(true);
                                });
                            } catch (IOException | RuntimeException ex) {
                                main.post(() -> {
                                    if (signal != attempt) return;
                                    signal = null;
                                    main.removeCallbacks(timeout);
                                    failed(ex instanceof QuickAskImage.TooLarge ? R.string.prod_quick_image_size
                                            : R.string.prod_quick_image_invalid);
                                });
                            }
                        });
                    } catch (RejectedExecutionException ex) {
                        cancel();
                        failed(R.string.prod_quick_image_timeout);
                    }
                }
            }
            Loader loader = new Loader();
            sheet.setOnDismissListener(dialog -> loader.cancel());
            sheet.setOnShowListener(dialog -> loader.load());
        }
        sheet.show();
        return sheet;
    }

    private static void submit(Host host, WorkbenchSheet sheet, List<Account> accounts, Spinner picker,
                               EditText input, boolean sideChat, QuickAskImage image) {
        int pos = picker.getSelectedItemPosition();
        if (pos < 0 || pos >= accounts.size()) return;
        long target = accounts.get(pos).id;
        if (input.length() > QuickAskHelper.MAX_DRAFT_CHARS) {
            error(input, R.string.work_too_long);
            return;
        }
        QuickAskHelper.ValidationResult check = QuickAskHelper.validateDraft(
                target, host.allAccounts(), input.getText().toString(), image != null);
        if (!check.ok) {
            if ("EMPTY_PROMPT".equals(check.errorCode)) error(input, R.string.prod_quick_ask_empty);
            else if ("SIGNED_OUT".equals(check.errorCode)) error(input, R.string.prod_quick_image_login);
            else host.toast(host.uiContext().getString(R.string.prod_quick_ask_no_account));
            return;
        }
        if (sideChat && image == null) {
            sheet.dismiss();
            host.sendQuickAskSideChat(target, check.cleanText);
            return;
        }
        TextView fill = sheet.findViewById(image != null ? android.R.id.button1 : android.R.id.button3);
        View send = sheet.findViewById(android.R.id.button1);
        fill.setText(R.string.work_filling);
        input.setError(null);
        fill.setEnabled(false);
        send.setEnabled(false);
        input.setEnabled(false);
        picker.setEnabled(false);
        IntConsumer completion = errorRes -> {
            if (!sheet.isShowing()) return;
            if (errorRes == 0) {
                sheet.dismiss();
                host.toast(host.uiContext().getString(image != null ? R.string.prod_quick_image_filled
                        : R.string.prod_quick_ask_filled, accounts.get(pos).name));
                return;
            }
            fill.setText(image != null ? R.string.prod_quick_image_attach : R.string.prod_quick_ask_open_web);
            fill.setEnabled(true);
            send.setEnabled(true);
            input.setEnabled(true);
            picker.setEnabled(true);
            error(input, errorRes);
        };
        if (image == null) host.openAccountAndFillPrompt(target, check.cleanText, sheet::isShowing, completion);
        else host.openAccountAndFillImage(target, check.cleanText, image, sheet::isShowing, completion);
    }

    static void showReply(Host host, long accountId, String name, String prompt, String reply,
                          FavoritesStore favorites) {
        Context ctx = host.uiContext();
        WorkbenchSheet sheet = new WorkbenchSheet(ctx, R.drawable.ic_work_quick_ask,
                ctx.getString(R.string.prod_quick_ask_done_title, name));
        sheet.text(sheet.body, reply, 16, R.color.text_primary, false).setTextIsSelectable(true);
        sheet.primary(R.string.prod_quick_ask_save_fav, () -> {
            try {
                favorites.saveFavorite(prompt.length() > 48 ? prompt.substring(0, 48) + "…" : prompt,
                        reply, accountId, name, "", Collections.singletonList("quick-ask"), System.currentTimeMillis());
                sheet.dismiss();
                host.toast(ctx.getString(R.string.prod_fav_saved));
            } catch (IOException | IllegalArgumentException ex) {
                host.toast(ex.getMessage());
            }
        });
        sheet.show();
    }

    static void showFavoritesDialog(Host host, FavoritesStore store) {
        Context ctx = host.uiContext();
        WorkbenchSheet sheet = new WorkbenchSheet(ctx, R.drawable.ic_work_favorites,
                ctx.getText(R.string.prod_fav_title));
        EditText search = sheet.field(sheet.body, ctx.getText(R.string.prod_fav_search_hint), 1, "");
        CheckBox archived = sheet.check(sheet.body, ctx.getText(R.string.prod_fav_show_archived));
        LinearLayout results = sheet.column(sheet.body);
        class Results implements Runnable {
            @Override public void run() {
                results.removeAllViews();
                String query = search.getText().toString();
                List<FavoritesStore.FavoriteItem> items = store.search(query, 0L, archived.isChecked());
                if (items.isEmpty()) {
                    TextView empty = sheet.text(results, ctx.getText(query.trim().isEmpty()
                            ? R.string.prod_fav_empty : R.string.work_favorite_empty_search), 14, R.color.text_muted, false);
                    empty.setGravity(android.view.Gravity.CENTER);
                    empty.setPadding(0, sheet.dp(28), 0, sheet.dp(28));
                }
                for (FavoritesStore.FavoriteItem item : items) {
                    if (results.getChildCount() > 0) {
                        View divider = new View(ctx);
                        divider.setBackgroundResource(R.color.work_separator);
                        results.addView(divider, LinearLayout.LayoutParams.MATCH_PARENT, sheet.dp(1));
                    }
                    LinearLayout row = sheet.column(results);
                    row.setBackgroundResource(R.drawable.bg_rail_btn);
                    row.setPadding(sheet.dp(4), sheet.dp(8), sheet.dp(4), sheet.dp(8));
                    TextView title = sheet.text(row, item.title, 15, R.color.text_primary, true);
                    title.setMaxLines(2);
                    title.setEllipsize(TextUtils.TruncateAt.END);
                    List<String> metadata = new ArrayList<>();
                    if (item.archived) metadata.add(ctx.getString(R.string.work_archived));
                    if (!item.accountName.isEmpty()) metadata.add(item.accountName);
                    metadata.add(android.text.format.DateFormat.getMediumDateFormat(ctx)
                            .format(new java.util.Date(item.createdAtMs)));
                    metadata.addAll(item.tags);
                    TextView meta = sheet.text(row, TextUtils.join(" · ", metadata), 12, R.color.text_muted, false);
                    meta.setMaxLines(1);
                    meta.setEllipsize(TextUtils.TruncateAt.END);
                    if (!item.content.equals(item.title)) {
                        TextView preview = sheet.text(row, item.content, 14, R.color.text_muted, false);
                        preview.setMaxLines(2);
                        preview.setEllipsize(TextUtils.TruncateAt.END);
                    }
                    row.setFocusable(true);
                    row.setOnClickListener(v -> showFavoriteDetail(host, store, item, sheet, this));
                }
            }
        }
        Runnable render = new Results();
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { render.run(); }
        });
        archived.setOnCheckedChangeListener((v, on) -> render.run());
        sheet.primary(R.string.prod_fav_add_btn, () -> editFavorite(host, store, "", render));
        render.run();
        sheet.show();
    }

    static void showSelectedFavorite(Host host, FavoritesStore store, String selection) {
        editFavorite(host, store, selection, null);
    }

    private static void editFavorite(Host host, FavoritesStore store, String initial, Runnable onSaved) {
        String page = host.currentPageUrl();
        String source = ChatSelectionWebView.Selection.isChat(page) ? page : "";
        editFavorite(host, store, initial, onSaved, host.currentAccountId(), host.currentAccountName(), source);
    }

    static void editFavorite(Host host, FavoritesStore store, String initial, Runnable onSaved,
                             long sourceId, String name, String source) {
        Context ctx = host.uiContext();
        WorkbenchSheet sheet = new WorkbenchSheet(ctx, R.drawable.ic_work_favorites,
                ctx.getText(R.string.prod_fav_add_btn));
        if (!name.isEmpty()) sheet.note(ctx.getString(R.string.work_from, name));
        EditText title = sheet.field(sheet.body, ctx.getText(R.string.prod_fav_title_hint), 1, "");
        EditText body = sheet.field(sheet.body, ctx.getText(R.string.prod_fav_content_hint), 4, initial);
        EditText tags = sheet.field(sheet.body, ctx.getText(R.string.prod_fav_tags_hint), 1, "");
        sheet.primary(R.string.btn_save, () -> {
            if (body.getText().toString().trim().isEmpty()) {
                error(body, R.string.work_no_body);
                return;
            }
            try {
                List<String> labels = new ArrayList<>();
                for (String tag : tags.getText().toString().split("[,，\\s]+")) {
                    if (!tag.trim().isEmpty()) labels.add(tag.trim());
                }
                store.saveFavorite(title.getText().toString(), body.getText().toString(), sourceId,
                        name, source, labels, System.currentTimeMillis());
                sheet.dismiss();
                host.toast(ctx.getString(R.string.prod_fav_saved));
                if (onSaved != null) onSaved.run();
            } catch (IOException | IllegalArgumentException ex) {
                host.toast(ex.getMessage());
            }
        });
        sheet.show();
    }

    private static void showFavoriteDetail(Host host, FavoritesStore store, FavoritesStore.FavoriteItem item,
                                           WorkbenchSheet parent, Runnable refresh) {
        Context ctx = host.uiContext();
        WorkbenchSheet sheet = new WorkbenchSheet(ctx, R.drawable.ic_work_favorites, item.title);
        LinearLayout meta = sheet.row(sheet.body);
        sheet.expand(sheet.text(meta, item.accountName, 13, R.color.text_muted, false));
        if (item.accountId > 0 && MuseUrlHelper.isMusePage(item.sourceUrl)) {
            sheet.icon(meta, R.drawable.ic_open_external, R.string.prod_fav_open_source, () -> {
                sheet.dismiss();
                parent.dismiss();
                host.openAccount(item.accountId, item.sourceUrl);
            });
        }
        sheet.icon(meta, R.drawable.ic_trash, R.string.btn_delete, () -> confirmDelete(ctx, item.title, () -> {
            try {
                store.deleteFavorite(item.id);
                sheet.dismiss();
                refresh.run();
                host.toast(ctx.getString(R.string.prod_fav_deleted));
            } catch (IOException e) {
                host.toast(e.getMessage());
            }
        }));
        if (!item.tags.isEmpty()) sheet.note(TextUtils.join(" · ", item.tags));
        sheet.text(sheet.body, item.content, 16, R.color.text_primary, false).setTextIsSelectable(true);
        sheet.primary(R.string.prod_fav_export_md, () -> {
            ClipboardManager cm = ctx.getSystemService(ClipboardManager.class);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText(item.title, FavoritesStore.exportMarkdown(item)));
                host.toast(ctx.getString(R.string.prod_copied_md));
            }
        });
        sheet.secondary(item.archived ? R.string.prod_fav_unarchive : R.string.prod_fav_archive, () -> {
            try {
                store.setArchived(item.id, !item.archived, System.currentTimeMillis());
                sheet.dismiss();
                refresh.run();
            } catch (IOException e) {
                host.toast(e.getMessage());
            }
        });
        sheet.show();
    }

    static void showPromptMemoryDialog(Host host, PromptMemoryStore store) {
        new TemplatePanel(host, store).show();
    }

    private static final class TemplatePanel {
        final Host host;
        final PromptMemoryStore store;
        final Context ctx;
        final WorkbenchSheet sheet;
        final Map<String, CheckBox> cards = new LinkedHashMap<>();
        final Map<String, EditText> variables = new LinkedHashMap<>();
        final EditText extra;
        final LinearLayout selectors;
        PromptMemoryStore.PromptTemplate current;

        TemplatePanel(Host host, PromptMemoryStore store) {
            this.host = host;
            this.store = store;
            ctx = host.uiContext();
            sheet = new WorkbenchSheet(ctx, R.drawable.ic_work_templates, ctx.getText(R.string.prod_pm_title));
            selectors = sheet.column(sheet.body);
            extra = sheet.field(sheet.body, ctx.getText(R.string.prod_pm_extra_hint), 2, "");
            sheet.primary(R.string.prod_pm_preview_send, this::preview);
        }

        void show() {
            rebuild(null);
            sheet.show();
        }

        private LinearLayout section(int label, int addLabel, Runnable add) {
            LinearLayout row = sheet.row(selectors);
            sheet.expand(sheet.text(row, ctx.getText(label), 14, R.color.text_primary, true));
            sheet.icon(row, R.drawable.ic_plus, addLabel, add);
            return row;
        }

        void rebuild(String selectedId) {
            List<String> checked = checkedCards();
            Map<String, String> previous = values();
            String previousId = current != null ? current.id : null;
            selectors.removeAllViews();
            cards.clear();
            variables.clear();
            section(R.string.work_template, R.string.prod_pm_new_tpl, () -> edit(true, null, "", "", ""));
            List<PromptMemoryStore.PromptTemplate> templates = store.listTemplates();
            List<String> labels = new ArrayList<>();
            labels.add(ctx.getString(R.string.work_no_template));
            int selected = 0;
            for (PromptMemoryStore.PromptTemplate t : templates) {
                labels.add(t.title + (t.category.isEmpty() ? "" : " · " + t.category));
                if (t.id.equals(selectedId)) selected = labels.size() - 1;
            }
            LinearLayout line = sheet.row(selectors);
            Spinner picker = sheet.picker(line, labels, R.string.work_template);
            sheet.expand(picker);
            View pencil = sheet.icon(line, R.drawable.ic_pencil, R.string.work_edit_template, () -> {
                if (current != null) edit(true, current.id, current.title, current.category, current.body);
            });
            LinearLayout fields = sheet.column(selectors);
            picker.setSelection(selected);
            current = null;
            pencil.setVisibility(View.GONE);
            picker.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                    if (picker.getParent() != line || line.getParent() != selectors) return;
                    fields.removeAllViews();
                    variables.clear();
                    current = pos > 0 ? templates.get(pos - 1) : null;
                    pencil.setVisibility(current == null ? View.GONE : View.VISIBLE);
                    if (current == null) return;
                    for (String key : PromptMemoryStore.extractVariables(current.body)) {
                        String value = current.id.equals(previousId) ? previous.get(key) : "";
                        variables.put(key, sheet.field(fields, ctx.getString(R.string.work_required, key), 1, value));
                    }
                }
                @Override public void onNothingSelected(AdapterView<?> parent) { }
            });
            section(R.string.work_memory, R.string.prod_pm_new_card, () -> edit(false, null, "", "", ""));
            for (PromptMemoryStore.MemoryCard c : store.listMemoryCards()) {
                LinearLayout row = sheet.row(selectors);
                CheckBox check = sheet.check(row, c.title + (c.scopeTag.isEmpty() ? "" : " · " + c.scopeTag));
                sheet.expand(check);
                check.setChecked(checked.contains(c.id));
                cards.put(c.id, check);
                sheet.icon(row, R.drawable.ic_pencil, R.string.work_edit_card,
                        () -> edit(false, c.id, c.title, c.scopeTag, c.content));
            }
            if (cards.isEmpty()) {
                sheet.text(selectors, ctx.getText(R.string.prod_pm_no_cards), 14, R.color.text_muted, false);
            }
        }

        List<String> checkedCards() {
            List<String> checked = new ArrayList<>();
            cards.forEach((id, box) -> { if (box.isChecked()) checked.add(id); });
            return checked;
        }

        Map<String, String> values() {
            Map<String, String> values = new HashMap<>();
            variables.forEach((key, field) -> values.put(key, field.getText().toString()));
            return values;
        }

        void preview() {
            PromptMemoryStore.RenderResult result = store.renderPreview(checkedCards(),
                    current == null ? null : current.id, values(), extra.getText().toString());
            if (!result.ok) {
                if (result.missingVariables.isEmpty()) {
                    error(extra, R.string.prod_quick_ask_empty);
                } else {
                    EditText first = variables.get(result.missingVariables.get(0));
                    String message = ctx.getString(R.string.prod_pm_missing_vars, joinStrings(result.missingVariables));
                    if (first != null) {
                        first.requestFocus();
                        first.setError(message);
                    } else host.toast(message);
                }
                return;
            }
            if (result.previewText.length() > QuickAskHelper.MAX_DRAFT_CHARS) {
                host.toast(ctx.getString(R.string.work_too_long));
                return;
            }
            if (showComposer(host, QuickAskHelper.fromSharedPayload("", result.previewText, false, ""), -1L,
                    null, null) != null) {
                sheet.dismiss();
            }
        }

        void edit(boolean template, String id, String name, String tag, String text) {
            int title = template ? (id == null ? R.string.prod_pm_new_tpl : R.string.work_edit_template)
                    : (id == null ? R.string.prod_pm_new_card : R.string.work_edit_card);
            WorkbenchSheet editor = new WorkbenchSheet(ctx, R.drawable.ic_work_templates, ctx.getText(title));
            EditText titleField = editor.field(editor.body, ctx.getText(R.string.work_favorite_title), 1, name);
            EditText tagField = editor.field(editor.body, ctx.getText(template
                    ? R.string.prod_pm_tpl_cat_hint : R.string.prod_pm_card_tag_hint), 1, tag);
            EditText body = editor.field(editor.body, ctx.getText(template
                    ? R.string.prod_pm_tpl_body_hint : R.string.prod_pm_card_body_hint), 5, text);
            String keep = current == null ? null : current.id;
            if (id != null) editor.secondary(R.string.btn_delete, () -> confirmDelete(ctx, name, () -> {
                try {
                    if (template) store.deleteTemplate(id);
                    else store.deleteMemoryCard(id);
                    editor.dismiss();
                    rebuild(template ? null : keep);
                } catch (IOException ex) {
                    host.toast(ex.getMessage());
                }
            }));
            editor.primary(R.string.btn_save, () -> {
                String titleText = titleField.getText().toString().trim();
                String tagText = tagField.getText().toString().trim();
                String content = body.getText().toString().trim();
                if (titleText.isEmpty()) { error(titleField, R.string.work_no_title); return; }
                if (content.isEmpty()) { error(body, R.string.work_no_body); return; }
                try {
                    long now = System.currentTimeMillis();
                    String selection = keep;
                    if (template) selection = store.saveTemplate(id, titleText, tagText, content, now).id;
                    else store.saveMemoryCard(id, titleText, content, tagText, now);
                    editor.dismiss();
                    rebuild(selection);
                    host.toast(ctx.getString(R.string.prod_pm_saved));
                } catch (IOException | IllegalArgumentException ex) {
                    host.toast(ex.getMessage());
                }
            });
            editor.show();
        }
    }

    private static void error(EditText field, int message) {
        field.requestFocus();
        field.setError(field.getContext().getText(message));
    }

    private static void confirmDelete(Context ctx, String title, Runnable remove) {
        new AlertDialog.Builder(ctx).setMessage(ctx.getString(R.string.work_delete_confirm, title))
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.btn_delete, (d, w) -> remove.run()).show();
    }

    // ---------- 5. 离线项目迁移导入预览 ----------

    interface ArchiveImportCallback {
        void onConfirm(SharedSpaceStore.ConflictPolicy policy, String targetName);
    }

    static void showArchiveImportPreviewDialog(Host host,
                                               SharedSpaceStore.ArchiveImportPreview preview,
                                               ArchiveImportCallback callback) {
        Context ctx = host.uiContext();
        boolean zh = host.isChinese();
        StringBuilder msg = new StringBuilder();
        msg.append(zh ? "项目名称：" : "Workspace: ").append(preview.workspaceName).append("\n");
        msg.append(zh ? "文件数量：" : "Files: ").append(preview.itemCount)
                .append(" (").append(formatBytes(preview.totalBytes)).append(")\n");
        if (!preview.sourceAccountNames.isEmpty()) {
            msg.append(zh ? "源设备账号：" : "Source accounts: ")
                    .append(joinStrings(preview.sourceAccountNames)).append("\n");
            msg.append(zh
                    ? "说明：导入后将绑定你下一步选择的本机账号，不按源设备 ID 覆盖，也不导入登录态。\n"
                    : "Note: Will bind to the local accounts you select next; no credentials/cookies are imported.\n");
        }
        if (!preview.ignoredSensitiveEntries.isEmpty()) {
            msg.append(zh ? "已自动忽略敏感条目：" : "Ignored sensitive entries: ")
                    .append(joinStrings(preview.ignoredSensitiveEntries)).append("\n");
        }
        if (preview.hasConflict()) {
            msg.append("\n").append(zh
                    ? "⚠ 检测到同名或重复来源项目，绝不静默覆盖。建议新建为：「" + preview.suggestedNewName + "」或直接跳过。"
                    : "⚠ Name/source conflict detected (never overwrites). Create as \"" + preview.suggestedNewName + "\" or skip.");
        }

        new AlertDialog.Builder(ctx)
                .setTitle(R.string.prod_import_preview_title)
                .setMessage(msg.toString().trim())
                .setNegativeButton(R.string.prod_import_skip, (d, w) -> {
                    if (callback != null) callback.onConfirm(SharedSpaceStore.ConflictPolicy.SKIP, "");
                })
                .setPositiveButton(preview.hasConflict() ? R.string.prod_import_create_new : R.string.prod_import_continue,
                        (d, w) -> {
                            if (callback != null) {
                                String targetName = preview.hasConflict()
                                        ? preview.suggestedNewName : preview.workspaceName;
                                callback.onConfirm(SharedSpaceStore.ConflictPolicy.CREATE_NEW, targetName);
                            }
                        })
                .show();
    }

    // ---------- Helpers ----------

    private static String joinStrings(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    private static String formatBytes(long b) {
        if (b < 1024L) return b + " B";
        if (b < 1024L * 1024L) return String.format(Locale.US, "%.1f KB", b / 1024.0);
        return String.format(Locale.US, "%.1f MB", b / (1024.0 * 1024.0));
    }
}
