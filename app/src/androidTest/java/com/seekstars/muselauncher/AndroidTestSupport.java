package com.seekstars.muselauncher;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.net.Uri;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleCallback;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

final class AndroidTestSupport {
    private AndroidTestSupport() {
    }

    static Context targetContext() {
        return InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    // Exercise the real task transition without launching AndroidX's separate EmptyActivity.
    static void backgroundTask(Activity activity) throws Exception {
        var lifecycle = ActivityLifecycleMonitorRegistry.getInstance();
        CountDownLatch stopped = new CountDownLatch(1);
        ActivityLifecycleCallback observer = (changed, stage) -> {
            if (changed == activity && stage == Stage.STOPPED) stopped.countDown();
        };
        // Register before moving the task so even an immediate onStop is observed.
        try {
            assertTrue("Could not move the task to the background", onMain(() -> {
                lifecycle.addLifecycleCallback(observer);
                return activity.moveTaskToBack(true);
            }));
            boolean delivered = stopped.await(20, TimeUnit.SECONDS);
            Stage actual = onMain(() -> lifecycle.getLifecycleStageOf(activity));
            assertTrue("Expected STOPPED after moving task to background, got " + actual,
                    delivered && actual == Stage.STOPPED);
        } finally {
            onMain(() -> {
                lifecycle.removeLifecycleCallback(observer);
                return null;
            });
        }
    }

    static void resumeTask(Activity activity) throws Exception {
        int id = onMain(activity::getTaskId);
        for (ActivityManager.AppTask task : activity.getSystemService(ActivityManager.class).getAppTasks()) {
            ActivityManager.RecentTaskInfo info = task.getTaskInfo();
            if (info == null || info.id != id) continue;
            task.moveToFront();
            await(() -> ActivityLifecycleMonitorRegistry.getInstance().getLifecycleStageOf(activity) == Stage.RESUMED);
            return;
        }
        throw new AssertionError("The original QA task was removed");
    }

    static void closeScenario(ActivityScenario<?> scenario, Activity activity) throws Exception {
        if (scenario == null) return;
        // Finish directly: closing a stopped scenario can otherwise relaunch the helper and
        // wait for a second onResume that never arrives before the OS freezes the test process.
        try (scenario) {
            if (activity != null) {
                InstrumentationRegistry.getInstrumentation().runOnMainSync(activity::finish);
                await(activity::isDestroyed);
            }
        }
    }

    static Context isolatedContext() throws Exception {
        Context base = targetContext();
        File root = Files.createTempDirectory(base.getCacheDir().toPath(), "avatar-test-").toFile();
        return new ContextWrapper(base) {
            @Override
            public File getFilesDir() {
                return root;
            }
        };
    }

    static <T> T onMain(Callable<T> work) throws Exception {
        AtomicReference<T> value = new AtomicReference<>();
        AtomicReference<Throwable> error = new AtomicReference<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try {
                value.set(work.call());
            } catch (Throwable ex) {
                error.set(ex);
            }
        });
        Throwable ex = error.get();
        if (ex instanceof Exception) throw (Exception) ex;
        if (ex instanceof Error) throw (Error) ex;
        return value.get();
    }

    static Uri source(Context c, String name, byte[] bytes) throws Exception {
        File f = new File(c.getFilesDir(), name);
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(bytes);
        }
        return Uri.fromFile(f);
    }

    static byte[] image(Bitmap.CompressFormat format, int width, int height) {
        Bitmap bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        cv.drawColor(Color.RED);
        android.graphics.Paint p = new android.graphics.Paint();
        p.setColor(Color.BLUE);
        int side = Math.min(width, height);
        cv.drawRect(new Rect((width - side) / 2, (height - side) / 2,
                (width + side) / 2, (height + side) / 2), p);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bmp.compress(format, 100, bytes);
        bmp.recycle();
        return bytes.toByteArray();
    }

    static void layout(View v, int width, int height) {
        v.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, width, height);
    }

    static void click(View root, int id) {
        View button = root.findViewById(id);
        assertNotNull(button);
        assertTrue(button.isShown() && button.performClick());
    }

    static View dialogWith(String marker) throws Exception {
        View[] found = new View[1];
        await(() -> {
            for (View root : WindowInspector.getGlobalWindowViews()) {
                if (root.isShown() && root.findViewById(android.R.id.button2) != null
                        && text(root, marker) != null) {
                    found[0] = root;
                    return true;
                }
            }
            return false;
        });
        return found[0];
    }

    static void await(Callable<Boolean> ready) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 5_000;
        do {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            if (onMain(ready)) return;
            SystemClock.sleep(30);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("Timed out waiting for UI state");
    }

    static TextView text(View root, String marker) {
        return find(root, TextView.class, v -> v.getText().toString().contains(marker));
    }

    static <T extends View> T widget(View root, Class<T> type) {
        T view = find(root, type, v -> true);
        assertNotNull(type.getSimpleName(), view);
        return view;
    }

    static <T extends View> T find(View view, Class<T> type, Predicate<T> match) {
        if (type.isInstance(view) && match.test(type.cast(view))) return type.cast(view);
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                T hit = find(group.getChildAt(i), type, match);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    static Object invoke(Object object, String name, Class<?>[] types, Object... args)
            throws Exception {
        Class<?> owner = object instanceof MainActivity ? MainActivity.class : object.getClass();
        Method m = owner.getDeclaredMethod(name, types);
        m.setAccessible(true);
        return m.invoke(object, args);
    }
}
