package com.seekstars.muselauncher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import org.json.JSONException;
import org.json.JSONTokener;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** One user-initiated device flow. No token or device code crosses the WebView boundary. */
final class ApprovalAuthorization {
    final long accountId;
    final WebView page;
    private final Activity activity;
    private final ApprovalGateway gateway;
    private final ApprovalGateway.Device device;
    private final boolean reauthorizing;
    private final BooleanSupplier current;
    private final BooleanSupplier foreground;
    private final Consumer<NativeApprovalClient.Grant> finished;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AlertDialog dialog;
    private final Runnable timeout = () -> finish(null, R.string.approval_auth_expired);
    private String target;
    private boolean opened;
    private boolean checking;
    private boolean closed;
    private NativeApprovalClient.Grant candidate;

    ApprovalAuthorization(Activity activity, ApprovalGateway gateway, long id, String name, WebView page,
                          boolean reauthorizing, BooleanSupplier current, BooleanSupplier foreground,
                          Consumer<NativeApprovalClient.Grant> finished) {
        this.activity = activity;
        this.gateway = gateway;
        this.accountId = id;
        this.page = page;
        this.reauthorizing = reauthorizing;
        this.current = current;
        this.foreground = foreground;
        this.finished = finished;
        device = gateway.start(id);
        dialog = new AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.approval_auth_title, name))
                .setMessage(R.string.approval_auth_preparing)
                .setNegativeButton(R.string.btn_cancel, (d, which) -> cancel())
                .setPositiveButton(R.string.approval_auth_open, null)
                .setOnDismissListener(d -> cancel()).create();
    }

    void show() {
        dialog.show();
        Button open = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        open.setEnabled(false);
        open.setOnClickListener(v -> openBrowser());
        checkTarget();
    }

    private boolean valid() {
        if (!closed && (!dialog.isShowing() || !current.getAsBoolean())) cancel();
        return !closed;
    }

    private void checkTarget() {
        if (!valid() || checking || !foreground.getAsBoolean()) return;
        checking = true;
        handler.postDelayed(timeout, 5_000);
        String probe = reauthorizing ? AutoApproveHelper.buildReauthorizationTargetScript()
                : AutoApproveHelper.buildApprovalTargetScript();
        page.evaluateJavascript(probe, raw -> {
            if (!valid()) return;
            checking = false;
            handler.removeCallbacks(timeout);
            String key = null;
            try {
                if (raw != null && raw.length() <= 8192 && new JSONTokener(raw).nextValue() instanceof String value
                        && !value.trim().isEmpty() && value.length() <= 1024) key = value;
            } catch (JSONException ignored) {}
            if (!foreground.getAsBoolean() || key == null) {
                finish(null, R.string.approval_auth_page);
            } else if (target == null) {
                target = key;
                exchange(false);
            } else if (target.equals(key) && gateway.bind(accountId, key, candidate)) {
                finish(candidate, R.string.approval_auth_enabled);
            } else {
                finish(null, R.string.approval_auth_mismatch);
            }
        });
    }

    private void exchange(boolean polling) {
        if (!valid()) return;
        worker.execute(() -> {
            try {
                if (polling) {
                    NativeApprovalClient.Grant reply = device.poll();
                    handler.post(() -> received(reply));
                } else {
                    device.begin();
                    handler.post(this::showCode);
                }
            } catch (IOException | RuntimeException failure) {
                handler.post(() -> finish(null, R.string.approval_auth_failed));
            }
        });
    }

    private void showCode() {
        if (!valid()) return;
        dialog.setMessage(activity.getString(R.string.approval_auth_code,
                Uri.parse(device.verificationUri()).getAuthority(), device.userCode()));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
        handler.postDelayed(timeout, device.remainingMillis());
    }

    private void openBrowser() {
        if (!valid() || !foreground.getAsBoolean()) return;
        if (device.remainingMillis() == 0) {
            timeout.run();
            return;
        }
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(device.verificationUri()))
                    .addCategory(Intent.CATEGORY_BROWSABLE));
            if (!opened) {
                opened = true;
                received(null);
            }
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            finish(null, R.string.approval_auth_browser);
        }
    }

    private void received(NativeApprovalClient.Grant grant) {
        if (!valid()) return;
        if (grant == null) {
            handler.postDelayed(() -> exchange(true), device.intervalSeconds() * 1000L);
            return;
        }
        candidate = grant;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        dialog.setMessage(activity.getString(R.string.approval_auth_preparing));
        handler.removeCallbacks(timeout);
        handler.postDelayed(timeout, 60_000);
        onResume();
    }

    void onResume() {
        if (valid() && candidate != null) checkTarget();
    }

    void cancel() { finish(null, 0); }

    private void finish(NativeApprovalClient.Grant grant, int message) {
        if (closed) return;
        closed = true;
        if (grant == null) gateway.forget(accountId);
        handler.removeCallbacksAndMessages(null);
        worker.shutdownNow();
        dialog.dismiss();
        finished.accept(grant);
        if (message != 0 && !activity.isFinishing() && !activity.isDestroyed()) {
            Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
        }
    }
}
