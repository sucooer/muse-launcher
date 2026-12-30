package com.seekstars.muselauncher;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import androidx.core.app.NotificationCompat;

/** Schedules L3 page pulses and authorized detached accounts on the main looper. */
public final class BackgroundApprovalService extends Service {
    static final int NOTIFICATION_ID = 3001;
    private static final String CHANNEL = "muse_background_approval";
    private static final String STOP = "com.seekstars.muselauncher.STOP_BACKGROUND_APPROVAL";
    private static final String WAKE_TICK = "com.seekstars.muselauncher.WAKE_APPROVAL_TICK";
    private static final long INTERVAL_MS = 5_000L;
    private static final long MIN_ALARM_MS = 15_000L;
    private static final long WAKELOCK_MIN_MS = 10_000L;
    private static final long WAKELOCK_MAX_MS = 45_000L;
    private static final long SLEEP_LOG_THRESHOLD_MS = 20_000L;
    private static final long SLEEP_RESET_THRESHOLD_MS = 90_000L;

    // All ownership transitions (including Activity recreation) run on the main looper.
    private static ApprovalSession live;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Client client;
    private ApprovalSession session;
    private ConnectivityManager.NetworkCallback networkCallback;
    private BroadcastReceiver powerReceiver;
    private PowerManager.WakeLock pollWakeLock;
    private long nextPagePulse;
    private long lastTickElapsed;
    private long lastTickUptime;
    private long nextAlarmAtElapsed;
    private final Runnable tick = this::runSchedule;

    static ApprovalSession sessionFor(AccountsStore store) {
        if (live == null) return new ApprovalSession(store);
        live.store = store;
        return live;
    }

    void wake() {
        handler.removeCallbacks(tick);
        if (session != null) handler.post(tick);
    }

    boolean canPoll(long id) {
        return client == null ? session != null && session.approvals.owns(id)
                : client.activity.canPollDetachedAccount(id);
    }

    boolean deliverTask(long id, TaskBoardStore.ParsedTaskEvent event) {
        if (client == null) return false;
        client.activity.reportTaskEvent(id, event);
        return true;
    }

    private void runSchedule() {
        ApprovalSession state = session;
        if (state == null) return;
        long now = SystemClock.elapsedRealtime();
        long uptime = SystemClock.uptimeMillis();
        if (lastTickElapsed > 0L) {
            long gapElapsed = now - lastTickElapsed;
            long gapUptime = uptime - lastTickUptime;
            long cpuSlept = gapElapsed - gapUptime;
            if (cpuSlept >= SLEEP_LOG_THRESHOLD_MS) {
                MuseL3Log.i("sched-wake-after-sleep gapElapsedMs=" + gapElapsed
                        + " gapUptimeMs=" + gapUptime + " cpuSleptMs=" + cpuSlept);
                if (cpuSlept >= SLEEP_RESET_THRESHOLD_MS) {
                    state.onCpuWakeFromSleep();
                }
            }
        }
        lastTickElapsed = now;
        lastTickUptime = uptime;

        boolean pageWork = client != null && client.activity.reconcileApprovalPages(now >= nextPagePulse);
        if (state != session) return; // The last page may have closed the service.
        if (client == null && state.museProvider != null && !state.offline) {
            state.reconcileHeadlessMuseAccounts();
        }
        boolean nativeWork = state.approvals.hasWork(state::eligible);
        long retryBootstrap = state.museProvider != null
                ? state.museProvider.nextRetryDelayMs(state::isNetworkPoolProtected) : Long.MAX_VALUE;
        boolean activeBootstrap = state.museProvider != null && state.museProvider.hasActiveBootstrap();
        boolean pendingBootstrap = activeBootstrap || retryBootstrap < Long.MAX_VALUE;
        if (client == null && !nativeWork && !pendingBootstrap) {
            state.clear();
            end();
            return;
        }
        long delay = Long.MAX_VALUE;
        if (nativeWork && !state.offline) delay = state.approvals.pulseScheduled(state.tasks::hasRunningTask);
        if (retryBootstrap < Long.MAX_VALUE && !state.offline) delay = Math.min(delay, retryBootstrap);
        if (pageWork) {
            if (now >= nextPagePulse) nextPagePulse = now + INTERVAL_MS;
            delay = Math.min(delay, nextPagePulse - now);
        }
        boolean inBg = client == null || client.background;
        long latestDeadline = state.approvals.latestInFlightDeadline();
        boolean activeIo = latestDeadline > 0L || activeBootstrap;
        if (inBg && activeIo) {
            long rem = latestDeadline > now ? (latestDeadline - now) : 25_000L;
            updatePollWakeLock(Math.max(WAKELOCK_MIN_MS, Math.min(WAKELOCK_MAX_MS, rem + 5_000L)));
        } else if (inBg && delay <= 2_000L) {
            // Keep CPU awake briefly across staggered 250ms multi-account polls.
            updatePollWakeLock(5_000L);
        } else {
            updatePollWakeLock(0L);
        }
        if (state == session && delay != Long.MAX_VALUE) {
            if (!handler.hasCallbacks(tick)) handler.postDelayed(tick, delay);
            if (inBg && !state.offline) {
                scheduleIdleAlarm(Math.max(delay, MIN_ALARM_MS));
            } else {
                cancelIdleAlarm();
            }
        } else {
            cancelIdleAlarm();
        }
    }

    private PendingIntent wakeAlarmIntent() {
        Intent intent = new Intent(WAKE_TICK).setPackage(getPackageName());
        return PendingIntent.getBroadcast(this, NOTIFICATION_ID + 1, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void scheduleIdleAlarm(long delayMs) {
        try {
            AlarmManager am = getSystemService(AlarmManager.class);
            if (am == null) return;
            long triggerAt = SystemClock.elapsedRealtime() + Math.max(MIN_ALARM_MS, delayMs);
            if (nextAlarmAtElapsed > 0L && Math.abs(triggerAt - nextAlarmAtElapsed) < 5_000L) return;
            nextAlarmAtElapsed = triggerAt;
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, wakeAlarmIntent());
        } catch (RuntimeException ignored) { }
    }

    private void cancelIdleAlarm() {
        nextAlarmAtElapsed = 0L;
        try {
            AlarmManager am = getSystemService(AlarmManager.class);
            if (am != null) am.cancel(wakeAlarmIntent());
        } catch (RuntimeException ignored) { }
    }

    private void updatePollWakeLock(long holdMs) {
        try {
            if (holdMs > 0L) {
                if (pollWakeLock == null) {
                    PowerManager pm = getSystemService(PowerManager.class);
                    if (pm != null) {
                        pollWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                                "MuseLauncher:ApprovalPoll");
                        pollWakeLock.setReferenceCounted(false);
                    }
                }
                if (pollWakeLock != null) {
                    pollWakeLock.acquire(Math.min(WAKELOCK_MAX_MS, holdMs));
                }
            } else if (pollWakeLock != null && pollWakeLock.isHeld()) {
                pollWakeLock.release();
            }
        } catch (RuntimeException ignored) { }
    }

    private void watchPowerEvents() {
        if (powerReceiver != null) return;
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            filter.addAction(WAKE_TICK);
            powerReceiver = new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    if (session == null) return;
                    String action = intent != null ? intent.getAction() : "";
                    if (WAKE_TICK.equals(action)) {
                        nextAlarmAtElapsed = 0L;
                        updatePollWakeLock(WAKELOCK_MIN_MS);
                        wake();
                        return;
                    }
                    PowerManager pm = getSystemService(PowerManager.class);
                    boolean idle = pm != null && pm.isDeviceIdleMode();
                    MuseL3Log.i("power-event action=" + action + " deviceIdle=" + idle);
                    if (!idle) wake();
                }
            };
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(powerReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(powerReceiver, filter);
            }
        } catch (RuntimeException ignored) {
            powerReceiver = null;
        }
    }

    private void stopWatchingPowerEvents() {
        if (powerReceiver == null) return;
        try { unregisterReceiver(powerReceiver); } catch (RuntimeException ignored) { }
        powerReceiver = null;
    }

    // Bind locally before promotion so a delayed start can never outlive the requesting Activity.
    static final class Client implements ServiceConnection {
        private final MainActivity activity;
        private final ApprovalSession session;
        private BackgroundApprovalService service;
        private boolean bound;
        private boolean background;

        Client(MainActivity activity, ApprovalSession session) {
            this.activity = activity;
            this.session = session;
        }

        void start() {
            if (bound) return;
            try {
                bound = activity.bindService(new Intent(activity, BackgroundApprovalService.class),
                        this, Context.BIND_AUTO_CREATE);
            } catch (RuntimeException e) {
                Log.w("MuseApproval", "Cannot bind approval service", e);
            }
            if (!bound) activity.onApprovalServiceUnavailable();
        }

        boolean running() {
            return service != null && service.client == this;
        }

        void wake() {
            if (running()) service.wake();
        }

        // The first foreground notification may have been posted before Android 13+ granted permission.
        void refreshNotification() {
            if (!running()) return;
            try {
                service.getSystemService(NotificationManager.class)
                        .notify(NOTIFICATION_ID, service.buildNotification(activity));
            } catch (SecurityException denied) {
                Log.w("MuseApproval", "Cannot refresh approval notification", denied);
            }
        }

        void setBackground(boolean value) {
            if (background == value) return;
            background = value;
            if (running()) {
                service.nextPagePulse = SystemClock.elapsedRealtime() + INTERVAL_MS;
                service.wake();
            }
        }

        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            if (!bound) return;
            if (activity.isFinishing() || activity.isDestroyed()) {
                close();
                return;
            }
            service = ((LocalBinder) binder).service();
            try {
                service.begin(this);
                activity.onApprovalServiceReady();
            } catch (RuntimeException e) {
                Log.w("MuseApproval", "Foreground approval unavailable", e);
                close();
                activity.onApprovalServiceUnavailable();
            }
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            if (!bound) return;
            close();
            activity.onApprovalServiceUnavailable();
        }

        void close() { disconnect(false); }

        void disconnect(boolean keepOwners) {
            if (running()) {
                boolean keepService = keepOwners && (session.approvals.hasWork(session::eligible)
                        || (session.museProvider != null && session.museProvider.hasPendingBootstrap()));
                if (keepService) {
                    service.client = null;
                    service.watchNetwork();
                    service.wake();
                } else service.end();
            }
            service = null;
            if (bound) {
                bound = false;
                activity.unbindService(this);
            }
        }
    }

    private final class LocalBinder extends Binder {
        BackgroundApprovalService service() { return BackgroundApprovalService.this; }
    }

    @Override public IBinder onBind(Intent intent) { return new LocalBinder(); }

    private void begin(Client next) {
        if (session != null && session != next.session) throw new IllegalStateException("Stale L3 binding");
        if (next.session.store.getAutoApproveLevel() != AutoApproveHelper.LEVEL_FULL_BACKGROUND) {
            next.close();
            return;
        }
        if (client != null && client != next) client.disconnect(true);
        client = next;
        stopWatchingNetwork();
        if (session == next.session) {
            wake();
            return;
        }
        Context context = next.activity;
        NotificationChannel channel = new NotificationChannel(CHANNEL,
                context.getString(R.string.approval_service_channel), NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        Notification notification = buildNotification(context);
        context.startForegroundService(new Intent(context, BackgroundApprovalService.class));
        startForeground(NOTIFICATION_ID, notification);
        session = live = next.session;
        session.host = this;
        session.approvals.setWakeup(this::wake);
        watchPowerEvents();
        wake();
    }

    // Bound Activities already monitor the default network for proxy and page recovery.
    private void watchNetwork() {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        if (cm == null || networkCallback != null) return;
        try {
            Network initial = cm.getActiveNetwork();
            if ((initial == null) != session.offline) session.networkChanged(initial == null);
            networkCallback = new ConnectivityManager.NetworkCallback() {
                private Network active = initial;
                @Override public void onAvailable(Network network) {
                    if (this != networkCallback || network.equals(active)) return;
                    active = network;
                    session.networkChanged(false);
                }
                @Override public void onLost(Network network) {
                    if (this != networkCallback || !network.equals(active)) return;
                    active = null;
                    session.networkChanged(true);
                }
            };
            cm.registerDefaultNetworkCallback(networkCallback, handler);
        } catch (RuntimeException unavailable) {
            networkCallback = null;
            Log.w("MuseApproval", "Network monitoring unavailable", unavailable);
        }
    }

    private void stopWatchingNetwork() {
        if (networkCallback == null) return;
        try {
            getSystemService(ConnectivityManager.class).unregisterNetworkCallback(networkCallback);
        } catch (RuntimeException ignored) { }
        networkCallback = null;
    }

    private Notification buildNotification(Context context) {
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open = PendingIntent.getActivity(this, NOTIFICATION_ID,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP), flags);
        PendingIntent stop = PendingIntent.getService(this, NOTIFICATION_ID,
                new Intent(this, BackgroundApprovalService.class).setAction(STOP), flags);
        return new NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notify_muse)
                .setContentTitle(context.getString(R.string.approval_service_title))
                .setContentText(context.getString(R.string.approval_service_body))
                .setContentIntent(open)
                .setOngoing(true).setSilent(true).setShowWhen(false)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(0, context.getString(R.string.approval_service_stop), stop)
                .build();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction()) && session != null) {
            if (client != null) client.activity.disableFromApprovalNotification();
            else if (session.store.getAutoApproveLevel() == AutoApproveHelper.LEVEL_FULL_BACKGROUND) {
                session.store.setAutoApproveLevel(AutoApproveHelper.LEVEL_OFF);
            }
            if (session != null) {
                session.clear();
                end();
            }
        } else if (intent != null && WAKE_TICK.equals(intent.getAction()) && session != null) {
            updatePollWakeLock(WAKELOCK_MIN_MS);
            wake();
        }
        // A queued notification action can arrive after the Activity has unbound.
        if (session == null) stopSelfResult(startId);
        return START_NOT_STICKY;
    }

    private void detach() {
        handler.removeCallbacks(tick);
        cancelIdleAlarm();
        updatePollWakeLock(0L);
        stopWatchingPowerEvents();
        stopWatchingNetwork();
        lastTickElapsed = 0L;
        lastTickUptime = 0L;
        if (session != null) {
            session.approvals.setWakeup(null);
            session.approvals.pause();
            session.host = null;
            if (live == session) live = null;
            session = null;
        }
        client = null;
    }

    private void end() {
        detach();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onDestroy() {
        if (session != null) session.clear();
        detach();
        super.onDestroy();
    }
}
