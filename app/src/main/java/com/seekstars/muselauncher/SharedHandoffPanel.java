package com.seekstars.muselauncher;

import android.content.Context;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.seekstars.muselauncher.SharedSpaceStore.ArtifactItem;
import com.seekstars.muselauncher.SharedSpaceStore.HandoffRecord;
import com.seekstars.muselauncher.SharedSpaceStore.HandoffRecordState;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Local history and review controls. The activity owns conversation navigation and attachment selection. */
final class SharedHandoffPanel {
    interface Actions {
        void open(HandoffRecord record, boolean source);
        void resume(HandoffRecord record);
        void copyAndReturn(HandoffRecord record, String summary, boolean keep);
        boolean busy();
    }

    private interface Mutation {
        String run() throws IOException;
    }

    private final MainActivity activity;
    private final SharedSpaceStore store;
    private final Actions actions;
    private final LinearLayout list;
    private final TextView heading;
    private final TextView clear;

    SharedHandoffPanel(MainActivity activity, SharedSpaceStore store, Actions actions) {
        this.activity = activity;
        this.store = store;
        this.actions = actions;
        list = activity.findViewById(R.id.sharedHandoffList);
        heading = activity.findViewById(R.id.sharedHandoffEmpty);
        clear = activity.findViewById(R.id.btnClearSharedHandoffs);
    }

    public void render(Context context) {
        if (list == null || heading == null || clear == null) return;
        list.removeAllViews();
        heading.setTextColor(ContextCompat.getColor(context, R.color.text_muted));
        clear.setTextColor(ContextCompat.getColor(context, R.color.btn_gray_text));
        clear.setBackground(ContextCompat.getDrawable(context, R.drawable.bg_editbtn));
        clear.setOnClickListener(v -> confirm(context, R.string.shared_handoffs_clear_prompt,
                R.string.shared_handoffs_clear, () -> {
                    store.clearHandoffRecords();
                    return null;
                }));
        try {
            List<HandoffRecord> records = store.listHandoffRecords();
            heading.setText(records.isEmpty() ? R.string.shared_handoffs_empty : R.string.shared_handoffs_retention);
            clear.setVisibility(records.isEmpty() ? View.GONE : View.VISIBLE);
            for (HandoffRecord record : records) addCard(context, record);
        } catch (IOException e) {
            heading.setText(R.string.shared_handoff_history_error);
            clear.setVisibility(View.VISIBLE);
        }
    }

    private void addCard(Context context, HandoffRecord record) {
        LinearLayout card = column(context, 10, 8);
        card.setBackground(ContextCompat.getDrawable(context, R.drawable.bg_card));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(6);
        list.addView(card, params);

        TextView title = label(context, record.workspaceName + " · #" + shortId(record.id), 13, false);
        title.setTypeface(null, Typeface.BOLD);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(title);
        card.addView(label(context, activity.getString(statusText(record.state)), 11, false));
        TextView route = label(context, source(record) + "\n" + target(record), 11, true);
        route.setMaxLines(3);
        route.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(route);
        card.addView(label(context, time(record.updatedAtMs) + " · " + filesCount(record.items.size()), 10, true));
        card.setOnClickListener(v -> showDetail(context, record.id));
        card.setFocusable(true);
    }

    private void showDetail(Context context, String id) {
        HandoffRecord record = latest(context, id);
        if (record == null) return;
        LinearLayout body = column(context, 24, 8);
        addSection(body, activity.getString(statusText(record.state)), time(record.updatedAtMs));
        addSection(body, source(record), record.sourceChatUrl);
        addSection(body, target(record), record.targetChatUrl);
        List<String> files = new ArrayList<>();
        for (ArtifactItem item : record.items) files.add(fileLabel(item));
        addSection(body, filesCount(files.size()), TextUtils.join("\n", files));
        if (!record.parentId.isEmpty()) {
            addSection(body, activity.getString(R.string.shared_handoffs_parent, shortId(record.parentId)), "");
        }
        if (!record.returnSummary.isEmpty()) {
            addSection(body, activity.getString(R.string.shared_handoffs_saved_summary), record.returnSummary);
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle(record.workspaceName + " · #" + shortId(record.id))
                .setView(scroll(context, body))
                .setNegativeButton(R.string.btn_cancel, null)
                .setNeutralButton(R.string.shared_handoffs_more, (d, w) -> showActions(context, id));
        if (record.canResume()) {
            builder.setPositiveButton(R.string.shared_handoffs_resume, (d, w) -> {
                HandoffRecord current = latest(context, id);
                if (current != null && current.canResume() && canChange()) actions.resume(current);
            });
        } else if (canReturn(record)) {
            builder.setPositiveButton(R.string.shared_handoffs_return, (d, w) -> editReturn(context, id));
        } else if (record.canInspectTarget()) {
            builder.setPositiveButton(R.string.shared_handoffs_open_target, (d, w) -> actions.open(record, false));
        }
        builder.show();
    }

    private void showActions(Context context, String id) {
        HandoffRecord record = latest(context, id);
        if (record == null) return;
        List<String> titles = new ArrayList<>();
        List<Runnable> commands = new ArrayList<>();
        if (record.canInspectTarget()) {
            addAction(titles, commands, R.string.shared_handoffs_open_target, () -> actions.open(record, false));
        }
        if (hasSource(record)) {
            addAction(titles, commands, R.string.shared_handoffs_open_source, () -> actions.open(record, true));
        }
        if (record.canVerify()) {
            addAction(titles, commands, R.string.shared_handoffs_verify, () ->
                    confirm(context, R.string.shared_handoffs_verify_prompt, R.string.shared_handoffs_verify, () -> {
                        if (!store.updateHandoffRecordState(id, HandoffRecordState.VERIFIED_BY_USER,
                                System.currentTimeMillis())) throw new IOException("Cannot verify handoff");
                        return id;
                    }));
        }
        if (record.canReportMissing()) {
            addAction(titles, commands, R.string.shared_handoffs_missing, () -> selectMissing(context, id));
        }
        if (!record.parentId.isEmpty() && store.getHandoffRecord(record.parentId) != null) {
            addAction(titles, commands, R.string.shared_handoffs_open_parent, () -> showDetail(context, record.parentId));
        }
        addAction(titles, commands, R.string.btn_delete, () ->
                confirm(context, R.string.shared_handoffs_delete_prompt, R.string.btn_delete, () -> {
                    store.deleteHandoffRecord(id);
                    return null;
                }));
        new AlertDialog.Builder(activity)
                .setTitle(R.string.shared_handoffs_more)
                .setItems(titles.toArray(new String[0]), (d, which) -> commands.get(which).run())
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }

    private void addAction(List<String> titles, List<Runnable> commands, int name, Runnable command) {
        titles.add(activity.getString(name));
        commands.add(command);
    }

    private void selectMissing(Context context, String id) {
        if (!canChange()) return;
        HandoffRecord record = latest(context, id);
        if (record == null || !record.canReportMissing()) return;
        String[] labels = new String[record.items.size()];
        boolean[] checked = new boolean[labels.length];
        for (int i = 0; i < labels.length; i++) labels[i] = fileLabel(record.items.get(i));
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.shared_handoffs_missing_prompt)
                .setMultiChoiceItems(labels, checked, (d, which, selected) -> {
                    checked[which] = selected;
                    boolean any = false;
                    for (boolean value : checked) any |= value;
                    ((AlertDialog) d).getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(any);
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.shared_handoffs_create_supplement, (d, w) -> {
                    List<String> missing = new ArrayList<>();
                    for (int i = 0; i < checked.length; i++) if (checked[i]) missing.add(record.items.get(i).id);
                    if (!missing.isEmpty()) mutate(context, () -> {
                        long now = System.currentTimeMillis();
                        if (!store.updateHandoffRecordState(id, HandoffRecordState.MISSING_REPORTED, now)) {
                            throw new IOException("Cannot report missing files");
                        }
                        return store.createSupplementDraft(id, missing, now).id;
                    });
                }).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
    }

    private void editReturn(Context context, String id) {
        if (!canChange()) return;
        HandoffRecord record = latest(context, id);
        if (record == null || !canReturn(record)) return;
        LinearLayout body = column(context, 20, 6);
        body.addView(label(context, source(record), 12, false));
        EditText summary = new EditText(activity);
        summary.setHint(R.string.shared_handoffs_return_hint);
        summary.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        summary.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        summary.setSaveEnabled(false);
        summary.setGravity(Gravity.TOP | Gravity.START);
        summary.setMinLines(3);
        summary.setMaxLines(6);
        summary.setFilters(new InputFilter[]{new InputFilter.LengthFilter(SharedSpaceStore.MAX_RETURN_SUMMARY_CHARS)});
        summary.setText(record.returnSummary);
        body.addView(summary, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        CheckBox keep = new CheckBox(activity);
        keep.setText(R.string.shared_handoffs_keep_summary);
        body.addView(keep, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.shared_handoffs_return)
                .setView(scroll(context, body))
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.shared_handoffs_copy_and_return, (d, w) -> {
                    if (!canChange()) return;
                    String text = summary.getText().toString().trim();
                    HandoffRecord current = latest(context, id);
                    if (!text.isEmpty() && current != null && canReturn(current)) {
                        actions.copyAndReturn(current, text, keep.isChecked());
                    }
                }).show();
        View submit = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        submit.setEnabled(!summary.getText().toString().trim().isEmpty());
        summary.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable text) {
                submit.setEnabled(!text.toString().trim().isEmpty());
            }
        });
    }

    private void confirm(Context context, int message, int button, Mutation change) {
        if (!canChange()) return;
        new AlertDialog.Builder(activity)
                .setMessage(message)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(button, (d, w) -> mutate(context, change))
                .show();
    }

    private void mutate(Context context, Mutation change) {
        if (!canChange()) return;
        try {
            String detailId = change.run();
            render(context);
            if (detailId != null) showDetail(context, detailId);
        } catch (IOException e) {
            fail(context);
        }
    }

    private boolean canChange() {
        if (!actions.busy()) return true;
        Toast.makeText(activity, R.string.shared_feed_busy, Toast.LENGTH_SHORT).show();
        return false;
    }

    private HandoffRecord latest(Context context, String id) {
        HandoffRecord record = store.getHandoffRecord(id);
        if (record == null) fail(context);
        return record;
    }

    private void fail(Context context) {
        render(context);
        Toast.makeText(activity, R.string.shared_handoff_history_error, Toast.LENGTH_SHORT).show();
    }

    private static boolean hasSource(HandoffRecord record) {
        return record.sourceAccountId > 0 && !record.sourceChatUrl.isEmpty();
    }

    private static boolean canReturn(HandoffRecord record) {
        return hasSource(record) && (record.state == HandoffRecordState.VERIFIED_BY_USER
                || record.state == HandoffRecordState.RETURN_DRAFT_READY);
    }

    private String source(HandoffRecord record) {
        String task = record.sourceTaskTitle.isEmpty() ? record.sourceChatUrl : record.sourceTaskTitle;
        return hasSource(record) ? activity.getString(R.string.shared_handoffs_source_fmt, record.sourceAccountId, task)
                : activity.getString(R.string.shared_feed_unlinked);
    }

    private String target(HandoffRecord record) {
        String title = record.targetTitle.isEmpty() ? record.targetChatUrl : record.targetTitle;
        return activity.getString(R.string.shared_handoffs_target_fmt, record.targetAccountName, record.targetAccountId, title);
    }

    private String filesCount(int count) {
        return activity.getResources().getQuantityString(R.plurals.shared_handoffs_files, count, count);
    }

    private String fileLabel(ArtifactItem item) {
        return item.fileName + " · " + SharedSpaceStore.formatByteSize(item.sizeBytes) + " · #" + shortId(item.id);
    }

    private static String shortId(String id) {
        return id.substring(Math.max(0, id.length() - 8));
    }

    private String time(long updatedAtMs) {
        return DateUtils.formatDateTime(activity, updatedAtMs,
                DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_YEAR | DateUtils.FORMAT_SHOW_TIME);
    }

    private static int statusText(HandoffRecordState state) {
        return switch (state) {
            case DRAFT -> R.string.shared_handoffs_state_draft;
            case WAITING_FOR_PICKER -> R.string.shared_handoffs_state_waiting;
            case PREPARING -> R.string.shared_handoffs_state_preparing;
            case HANDING_TO_PICKER -> R.string.shared_handoffs_state_picker_uncertain;
            case PICKER_RETURNED -> R.string.shared_handoffs_state_picker_returned;
            case TARGET_OPENED -> R.string.shared_handoffs_state_target_opened;
            case MISSING_REPORTED -> R.string.shared_handoffs_state_missing;
            case VERIFIED_BY_USER -> R.string.shared_handoffs_state_verified;
            case SUPPLEMENT_DRAFT -> R.string.shared_handoffs_state_supplement;
            case SUPERSEDED -> R.string.shared_handoffs_state_superseded;
            case RETURN_DRAFT_READY -> R.string.shared_handoffs_state_return;
        };
    }

    private void addSection(LinearLayout parent, String title, String value) {
        Context context = parent.getContext();
        TextView label = label(context, title, 13, false);
        label.setTypeface(null, Typeface.BOLD);
        if (parent.getChildCount() > 0) label.setPadding(0, dp(10), 0, 0);
        parent.addView(label);
        if (!value.isEmpty()) parent.addView(label(context, value, 12, true));
    }

    private static ScrollView scroll(Context context, LinearLayout body) {
        ScrollView scroll = new ScrollView(context);
        scroll.addView(body);
        return scroll;
    }

    private LinearLayout column(Context context, int x, int y) {
        LinearLayout view = new LinearLayout(context);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setPadding(dp(x), dp(y), dp(x), dp(y));
        return view;
    }

    private static TextView label(Context context, String value, int size, boolean muted) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(ContextCompat.getColor(context, muted ? R.color.text_muted : R.color.text_primary));
        return text;
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
