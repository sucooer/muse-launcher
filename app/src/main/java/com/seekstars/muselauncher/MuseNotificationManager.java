package com.seekstars.muselauncher;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * 原生 Android 系统通知管理器（适配 Android 13+ POST_NOTIFICATIONS 与多账号标识直达）：
 * - 应用启动即注册 3 个通知渠道（新消息/定时任务、任务完成、待审批确认），解锁系统通知设置开关；
 * - 每条通知明确标注所属账号名，点击直接切换至对应账号与会话 URL。
 */
public final class MuseNotificationManager {

    public static final String CHANNEL_MESSAGES = "muse_messages";
    public static final String CHANNEL_TASKS = "muse_tasks";
    public static final String CHANNEL_APPROVALS = "muse_approvals";

    public static final String EXTRA_NOTIFY_ACCOUNT_ID = "com.seekstars.muselauncher.EXTRA_NOTIFY_ACCOUNT_ID";
    public static final String EXTRA_NOTIFY_CHAT_URL = "com.seekstars.muselauncher.EXTRA_NOTIFY_CHAT_URL";
    public static final String EXTRA_NOTIFY_TOKEN = "com.seekstars.muselauncher.EXTRA_NOTIFY_TOKEN";

    private static final String GROUP_KEY_ACCOUNTS = "com.seekstars.muselauncher.NOTIFY_ACCOUNTS";

    private MuseNotificationManager() {
    }

    public static void ensureChannels(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        NotificationChannel msgCh = new NotificationChannel(
                CHANNEL_MESSAGES,
                ctx.getString(R.string.notify_ch_messages_name),
                NotificationManager.IMPORTANCE_HIGH);
        msgCh.setDescription(ctx.getString(R.string.notify_ch_messages_desc));
        nm.createNotificationChannel(msgCh);

        NotificationChannel taskCh = new NotificationChannel(
                CHANNEL_TASKS,
                ctx.getString(R.string.notify_ch_tasks_name),
                NotificationManager.IMPORTANCE_DEFAULT);
        taskCh.setDescription(ctx.getString(R.string.notify_ch_tasks_desc));
        nm.createNotificationChannel(taskCh);

        NotificationChannel approvalCh = new NotificationChannel(
                CHANNEL_APPROVALS,
                ctx.getString(R.string.notify_ch_approvals_name),
                NotificationManager.IMPORTANCE_HIGH);
        approvalCh.setDescription(ctx.getString(R.string.notify_ch_approvals_desc));
        nm.createNotificationChannel(approvalCh);
    }

    public static boolean hasPostPermission(Context ctx) {
        if (ctx == null) return false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true;
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean areSystemNotificationsEnabled(Context ctx) {
        if (ctx == null || !hasPostPermission(ctx)) return false;
        try {
            return NotificationManagerCompat.from(ctx).areNotificationsEnabled();
        } catch (Exception ignored) {
            return true;
        }
    }

    public static boolean isNotificationIntent(Intent intent, String expectedToken) {
        if (intent == null || expectedToken == null || expectedToken.isEmpty()) return false;
        long accId = intent.getLongExtra(EXTRA_NOTIFY_ACCOUNT_ID, -1L);
        if (accId <= 0L) return false;
        String token = intent.getStringExtra(EXTRA_NOTIFY_TOKEN);
        return expectedToken.equals(token);
    }

    public static int notificationId(long accountId, String channelId) {
        int slot = CHANNEL_APPROVALS.equals(channelId) ? 2 : (CHANNEL_TASKS.equals(channelId) ? 1 : 0);
        int base = (int) ((accountId & 0x1FFFFFFFL) * 3L);
        return 10000 + base + slot;
    }

    public static boolean postAccountNotification(Context ctx,
                                                  long accountId,
                                                  String channelId,
                                                  String title,
                                                  String body,
                                                  String chatUrl,
                                                  String intentToken) {
        if (ctx == null || accountId <= 0L || !areSystemNotificationsEnabled(ctx)) {
            return false;
        }
        ensureChannels(ctx);
        String resolvedChannel = (channelId == null || channelId.isEmpty()) ? CHANNEL_MESSAGES : channelId;
        Intent tapIntent = new Intent(ctx, MainActivity.class);
        tapIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        tapIntent.putExtra(EXTRA_NOTIFY_ACCOUNT_ID, accountId);
        if (chatUrl != null && !chatUrl.trim().isEmpty() && MuseUrlHelper.isMusePage(chatUrl)) {
            tapIntent.putExtra(EXTRA_NOTIFY_CHAT_URL, chatUrl.trim());
        }
        if (intentToken != null && !intentToken.isEmpty()) {
            tapIntent.putExtra(EXTRA_NOTIFY_TOKEN, intentToken);
        }
        int id = notificationId(accountId, resolvedChannel);
        // Extras do not participate in PendingIntent identity. A later chat must not retarget an earlier tap.
        String tag = null;
        if (!CHANNEL_MESSAGES.equals(resolvedChannel) && tapIntent.hasExtra(EXTRA_NOTIFY_CHAT_URL)) {
            String key = TaskBoardStore.buildKey(accountId, chatUrl) + ":" + resolvedChannel;
            tag = "task:" + UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
            tapIntent.setIdentifier(tag);
        }
        PendingIntent pi = PendingIntent.getActivity(
                ctx,
                id,
                tapIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        int priority = CHANNEL_TASKS.equals(resolvedChannel)
                ? NotificationCompat.PRIORITY_DEFAULT
                : NotificationCompat.PRIORITY_HIGH;

        NotificationCompat.Builder builder = new NotificationCompat.Builder(ctx, resolvedChannel)
                .setSmallIcon(R.drawable.ic_notify_muse)
                .setContentTitle(title == null ? "" : title)
                .setContentText(body == null ? "" : body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body == null ? "" : body))
                .setPriority(priority)
                .setCategory(CHANNEL_APPROVALS.equals(resolvedChannel)
                        ? NotificationCompat.CATEGORY_ALARM
                        : NotificationCompat.CATEGORY_MESSAGE)
                .setAutoCancel(true)
                .setGroup(GROUP_KEY_ACCOUNTS)
                .setContentIntent(pi);

        try {
            NotificationManagerCompat.from(ctx).notify(tag, id, builder.build());
            return true;
        } catch (SecurityException ignored) {
            return false;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static void cancelForAccount(Context ctx, long accountId) {
        if (ctx == null || accountId <= 0L) return;
        try {
            NotificationManagerCompat nm = NotificationManagerCompat.from(ctx);
            nm.cancel(notificationId(accountId, CHANNEL_MESSAGES));
            // Only clear legacy untagged slots. The system cancels each tapped chat independently.
            nm.cancel(notificationId(accountId, CHANNEL_TASKS));
            nm.cancel(notificationId(accountId, CHANNEL_APPROVALS));
        } catch (Exception ignored) {
        }
    }

    public static void cancelTaskNotifications(Context ctx, long accountId) {
        NotificationManager manager = ctx.getSystemService(NotificationManager.class);
        if (manager == null) return;
        for (android.service.notification.StatusBarNotification item : manager.getActiveNotifications()) {
            String tag = item.getTag();
            if (tag == null || !tag.startsWith("task:")) continue;
            if (accountId <= 0 || item.getId() == notificationId(accountId, CHANNEL_TASKS)
                    || item.getId() == notificationId(accountId, CHANNEL_APPROVALS)) {
                manager.cancel(tag, item.getId());
            }
        }
    }

    public static void openAppNotificationSettings(Context ctx) {
        if (ctx == null) return;
        try {
            Intent intent = new Intent();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                intent.setAction(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                intent.putExtra(Settings.EXTRA_APP_PACKAGE, ctx.getPackageName());
            } else {
                intent.setAction(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                intent.setData(android.net.Uri.parse("package:" + ctx.getPackageName()));
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
        } catch (Exception ignored) {
        }
    }
}
