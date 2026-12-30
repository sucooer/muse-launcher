package com.seekstars.muselauncher;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.List;

/** Shared chrome for the drawer tools. Only the body scrolls when the keyboard opens. */
final class WorkbenchSheet extends Dialog {
    final LinearLayout body;
    private final Context ctx;

    WorkbenchSheet(Context activity, int icon, CharSequence title) {
        super(activity);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        ctx = getContext();
        setContentView(R.layout.workbench_sheet);
        body = findViewById(R.id.workBody);
        TextView heading = findViewById(R.id.workTitle);
        heading.setText(title);
        heading.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
        findViewById(android.R.id.button2).setOnClickListener(v -> cancel());
        setCanceledOnTouchOutside(true);
        Window window = getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            window.setDimAmount(0.38f);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            window.setLayout(Math.min(ctx.getResources().getDisplayMetrics().widthPixels, dp(560)),
                    WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    int dp(int value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    void primary(int label, Runnable onClick) {
        action(android.R.id.button1, label, onClick);
    }

    void secondary(int label, Runnable onClick) {
        action(android.R.id.button3, label, onClick);
    }

    private void action(int id, int label, Runnable onClick) {
        Button button = findViewById(id);
        button.setVisibility(View.VISIBLE);
        button.setText(label);
        button.setOnClickListener(v -> { if (isShowing()) onClick.run(); });
    }

    LinearLayout row(LinearLayout parent) {
        LinearLayout row = new LinearLayout(ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(LinearLayout.HORIZONTAL);
        parent.addView(row, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        return row;
    }

    LinearLayout column(LinearLayout parent) {
        LinearLayout column = new LinearLayout(ctx);
        column.setOrientation(LinearLayout.VERTICAL);
        parent.addView(column, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        return column;
    }

    void expand(View view) {
        view.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
    }

    TextView text(LinearLayout parent, CharSequence content, int sp, int color, boolean bold) {
        TextView view = new TextView(ctx);
        view.setText(content);
        view.setTextSize(sp);
        view.setTextColor(ctx.getColor(color));
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setLineSpacing(dp(3), 1f);
        view.setPadding(0, dp(3), 0, dp(3));
        parent.addView(view);
        return view;
    }

    TextView note(CharSequence content) {
        return text(body, content, 13, R.color.text_muted, false);
    }

    ImageButton icon(LinearLayout parent, int drawable, int label, Runnable action) {
        ImageButton button = new ImageButton(ctx);
        button.setImageResource(drawable);
        button.setColorFilter(ctx.getColor(R.color.work_ask));
        button.setBackgroundResource(R.drawable.bg_rail_btn);
        button.setContentDescription(ctx.getText(label));
        button.setTooltipText(ctx.getText(label));
        button.setOnClickListener(v -> action.run());
        parent.addView(button, dp(48), dp(48));
        return button;
    }

    EditText field(LinearLayout parent, CharSequence hint, int lines, String initial) {
        EditText field = new EditText(ctx);
        field.setSingleLine(lines == 1);
        field.setMinLines(lines);
        field.setGravity(Gravity.START | (lines == 1 ? Gravity.CENTER_VERTICAL : Gravity.TOP));
        field.setHint(hint);
        field.setText(initial);
        field.setTextSize(15);
        field.setTextColor(ctx.getColor(R.color.text_primary));
        field.setHintTextColor(ctx.getColor(R.color.text_muted));
        field.setBackgroundResource(R.drawable.bg_work_field);
        field.setMinHeight(dp(48));
        field.setPadding(dp(12), dp(12), dp(12), dp(12));
        field.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        parent.addView(field, lp);
        return field;
    }

    CheckBox check(LinearLayout parent, CharSequence title) {
        CheckBox box = new CheckBox(ctx);
        box.setText(title);
        box.setTextSize(14);
        box.setMinHeight(dp(48));
        box.setTextColor(ctx.getColor(R.color.text_primary));
        parent.addView(box);
        return box;
    }

    Spinner picker(LinearLayout parent, List<String> labels, int description) {
        Spinner picker = new Spinner(ctx, Spinner.MODE_DROPDOWN);
        picker.setContentDescription(ctx.getText(description));
        picker.setMinimumHeight(dp(48));
        picker.setAdapter(new ArrayAdapter<String>(ctx, android.R.layout.simple_spinner_item, labels) {
            private View label(int position, View recycled, boolean dropdown) {
                TextView label = recycled instanceof TextView ? (TextView) recycled : new TextView(ctx);
                label.setGravity(Gravity.CENTER_VERTICAL);
                label.setMinHeight(dp(48));
                label.setPadding(dp(dropdown ? 14 : 4), dp(6), dp(8), dp(6));
                label.setTextColor(ctx.getColor(R.color.text_primary));
                label.setTextSize(15);
                label.setMaxLines(dropdown ? 3 : 2);
                label.setEllipsize(TextUtils.TruncateAt.END);
                label.setText(getItem(position));
                return label;
            }
            @Override public View getView(int i, View v, ViewGroup parent) { return label(i, v, false); }
            @Override public View getDropDownView(int i, View v, ViewGroup parent) { return label(i, v, true); }
        });
        picker.setPopupBackgroundResource(R.color.card_bg);
        parent.addView(picker, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        return picker;
    }
}
