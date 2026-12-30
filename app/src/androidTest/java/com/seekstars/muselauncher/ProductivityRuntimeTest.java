package com.seekstars.muselauncher;

import static com.seekstars.muselauncher.AndroidTestSupport.await;
import static com.seekstars.muselauncher.AndroidTestSupport.click;
import static com.seekstars.muselauncher.AndroidTestSupport.dialogWith;
import static com.seekstars.muselauncher.AndroidTestSupport.find;
import static com.seekstars.muselauncher.AndroidTestSupport.text;
import static com.seekstars.muselauncher.AndroidTestSupport.widget;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.content.ClipData;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.provider.MediaStore;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;

import java.io.OutputStream;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/** Exercises the real dialogs without a logged-in account, clipboard access or a live chat. */
@RunWith(AndroidJUnit4.class)
public class ProductivityRuntimeTest {
    private final Context context = AndroidTestSupport.targetContext();
    @Rule public final TemporaryFolder files = new TemporaryFolder(context.getCacheDir());
    private ActivityScenario<MainActivity> scenario;
    private final PanelHost host = new PanelHost();

    @Before public void requireEmptyProfile() {
        assumeTrue("Run on a fresh test install, never on an existing profile",
                new AccountsStore(context).all().isEmpty());
    }

    @After public void close() {
        if (scenario != null) scenario.close();
        assertEquals("No navigation, web fill or send expected", 0, host.actions);
    }

    private void showPanel(Runnable open) {
        scenario = ActivityScenario.launch(new Intent(context, MainActivity.class).setAction(Intent.ACTION_MAIN));
        scenario.onActivity(activity -> {
            host.activity = activity;
            open.run();
        });
    }

    @Test public void oneTapExitsFullscreenAndRestoresTheRail() {
        AccountsStore settings = new AccountsStore(context);
        boolean wasFullscreen = settings.isFullscreen();
        try {
            settings.setFullscreen(false);
            try (ActivityScenario<MainActivity> app = ActivityScenario.launch(MainActivity.class)) {
                app.onActivity(activity -> {
                    View rail = activity.findViewById(R.id.rail);
                    View exit = activity.findViewById(R.id.btnExitFullscreen);
                    assertTrue(activity.findViewById(R.id.btnFullscreen).performClick());
                    assertEquals(View.GONE, rail.getVisibility());
                    assertTrue(exit.isShown());
                    assertTrue(new AccountsStore(context).isFullscreen());
                    assertTrue(exit.performClick());
                    assertEquals(View.GONE, exit.getVisibility());
                    assertEquals(View.VISIBLE, rail.getVisibility());
                    assertFalse(new AccountsStore(context).isFullscreen());
                });
            }
        } finally {
            settings.setFullscreen(wasFullscreen);
        }
    }

    @Test public void textShareCanBeEditedAndCancelledWithoutStartingASideChat() throws Exception {
        Intent share = new Intent(context, MainActivity.class).setAction(Intent.ACTION_SEND)
                .setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "P1 subject")
                .putExtra(Intent.EXTRA_TEXT, "P1 draft");
        assertEditableAndCancellable(share, "P1 subject\n\nP1 draft", null, false);
    }

    @Test public void imageShareShowsFileNameAndEditableCaptionWithoutSending() throws Exception {
        exerciseImageShare("P1 caption", false);
    }

    @Test public void imageOnlySharePreviewsWithoutInventingACaption() throws Exception {
        exerciseImageShare("", false);
    }

    @Test public void unreadableImageKeepsEditedCaptionAcrossRetryWithoutTextFallback() throws Exception {
        exerciseImageShare("P1 caption", true);
    }

    @Test public void imageShareRejectsPrivateFilesAndAmbiguousSources() {
        Intent share = new Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_TEXT, "caption");
        assertThrows(IllegalArgumentException.class, () -> QuickAskImage.source(share));
        for (String path : Arrays.asList("file:///private.png", "content://" + BuildConfig.APPLICATION_ID + ".fileprovider/x",
                "content://10@media/image/1")) {
            share.putExtra(Intent.EXTRA_STREAM, Uri.parse(path));
            assertThrows(IllegalArgumentException.class, () -> QuickAskImage.source(share));
        }
        Uri first = Uri.parse("content://media/image/1");
        Uri second = Uri.parse("content://media/image/2");
        share.putExtra(Intent.EXTRA_STREAM, first);
        ClipData clip = ClipData.newRawUri("clip", second);
        share.setClipData(clip);
        assertThrows(IllegalArgumentException.class, () -> QuickAskImage.source(share));
        share.removeExtra(Intent.EXTRA_STREAM);
        assertEquals(second, QuickAskImage.source(share).uri);
        clip.addItem(new ClipData.Item(first));
        assertThrows(IllegalArgumentException.class, () -> QuickAskImage.source(share));
    }

    private void writeSharedImage(Uri uri, boolean corrupt) throws Exception {
        try (OutputStream stream = context.getContentResolver().openOutputStream(uri, "wt")) {
            assertNotNull(stream);
            stream.write(corrupt ? new byte[]{1, 2, 3} : AndroidTestSupport.image(Bitmap.CompressFormat.PNG, 8, 8));
        }
    }

    private Uri pendingImage(String name) {
        // Use a real external content URI, never publish to the gallery or grant access to app-private files.
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        values.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = context.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        assertNotNull(uri);
        return uri;
    }

    private void exerciseImageShare(String caption, boolean retry) throws Exception {
        String name = "p1-share-" + System.nanoTime() + ".png";
        Uri uri = pendingImage(name);
        try {
            writeSharedImage(uri, retry);
            Intent share = new Intent(context, MainActivity.class).setAction(Intent.ACTION_SEND)
                    .setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (!caption.isEmpty()) share.putExtra(Intent.EXTRA_TEXT, caption);
            share.setClipData(ClipData.newUri(context.getContentResolver(), "P1 image", uri));
            assertEditableAndCancellable(share, caption, name, retry);
        } finally {
            context.getContentResolver().delete(uri, null, null);
        }
    }

    private void assertEditableAndCancellable(Intent share, String expectedText, String imageName, boolean retry) throws Exception {
        AccountsStore accounts = new AccountsStore(context);
        boolean autoLoad = accounts.isAutoLoadOnStartup();
        Account account = accounts.addDefault();
        try {
            accounts.setAutoLoadOnStartup(false);
            try (ActivityScenario<MainActivity> launch = ActivityScenario.launch(share)) {
                View dialog = dialogWith(imageName != null && !retry ? imageName : expectedText);
                if (retry) {
                    await(() -> text(dialog, dialog.getContext().getString(R.string.prod_quick_image_retry)) != null);
                    AndroidTestSupport.onMain(() -> {
                        assertFalse(dialog.findViewById(android.R.id.button3).isShown());
                        assertNotNull(text(dialog, dialog.getContext().getString(R.string.prod_quick_image_invalid)));
                        EditText draft = widget(dialog, EditText.class);
                        assertEquals(expectedText, draft.getText().toString());
                        draft.setText("Edited before retry");
                        return null;
                    });
                    writeSharedImage(share.getClipData().getItemAt(0).getUri(), false);
                    AndroidTestSupport.onMain(() -> { click(dialog, android.R.id.button1); return null; });
                    await(() -> text(dialog, imageName) != null);
                }
                AndroidTestSupport.onMain(() -> {
                    assertTrue(widget(dialog, Spinner.class).getSelectedItem().toString().startsWith(account.name));
                    EditText draft = widget(dialog, EditText.class);
                    assertEquals(retry ? "Edited before retry" : expectedText, draft.getText().toString());
                    if (imageName != null) {
                        TextView note = text(dialog, imageName);
                        assertNotNull("Image note should show the shared file name", note);
                        assertTrue(note.isShown());
                        assertEquals(note.getContext().getString(R.string.prod_quick_ask_image_note, imageName),
                                note.getText().toString());
                        assertNotNull(find(dialog, ImageView.class, v -> v.isShown() && v.getDrawable() != null
                                && imageName.equals(v.getContentDescription())));
                        assertFalse(dialog.findViewById(android.R.id.button3).isShown());
                        assertTrue(text(dialog, note.getContext().getString(R.string.prod_quick_image_attach)).isEnabled());
                        click(dialog, android.R.id.button1);
                        assertEquals(note.getContext().getString(R.string.prod_quick_image_login), draft.getError().toString());
                    }
                    draft.setText("P1 edited");
                    assertEquals("P1 edited", draft.getText().toString());
                    click(dialog, android.R.id.button2);
                    return null;
                });
                await(() -> !dialog.isAttachedToWindow());
                // The quick-ask path allocates a sequence number before enqueueing, even on error.
                Field sequence = MainActivity.class.getDeclaredField("textChannelSeq");
                sequence.setAccessible(true);
                launch.onActivity(activity -> {
                    try {
                        assertEquals(1L, ((AtomicLong) sequence.get(activity)).get());
                        assertEquals(0, ((ViewGroup) activity.findViewById(R.id.webContainer)).getChildCount());
                    } catch (IllegalAccessException e) {
                        throw new AssertionError(e);
                    }
                });
            }
        } finally {
            AccountsStore cleanup = new AccountsStore(context);
            cleanup.remove(account.id);
            cleanup.setAutoLoadOnStartup(autoLoad);
        }
    }

    @Test public void forwardExcludesSourceAndSleepingAccountsAndRevalidatesBeforeSending() throws Exception {
        showPanel(() -> ProductivityPanels.showForwardDialog(host, host.soon.id, "Selected passage"));
        View dialog = dialogWith("Selected passage");
        AndroidTestSupport.onMain(() -> {
            Spinner picker = widget(dialog, Spinner.class);
            assertEquals(1, picker.getCount());
            assertTrue(picker.getSelectedItem().toString().startsWith(host.unknown.name));
            EditText input = widget(dialog, EditText.class);
            input.setText("");
            click(dialog, android.R.id.button1);
            assertNotNull(input.getError());
            input.setText("Edited");
            host.unknown.hibernated = true;
            click(dialog, android.R.id.button1);
            assertTrue(dialog.isAttachedToWindow());
            assertEquals("Edited", input.getText().toString());
            click(dialog, android.R.id.button2);
            return null;
        });
        await(() -> !dialog.isAttachedToWindow());
    }

    @Test public void selectionIsEditableAndSavedOnlyAfterConfirmation() throws Exception {
        FavoritesStore favorites = new FavoritesStore(files.getRoot());
        showPanel(() -> ProductivityPanels.showSelectedFavorite(host, favorites, "Selected text"));
        View editor = dialogWith("Selected text");
        AndroidTestSupport.onMain(() -> {
            assertTrue(favorites.listAll(true).isEmpty());
            ((EditText) text(editor, "Selected text")).setText("My revision");
            click(editor, android.R.id.button1);
            return null;
        });
        await(() -> !editor.isAttachedToWindow());
        List<FavoritesStore.FavoriteItem> saved = new FavoritesStore(files.getRoot()).listAll(true);
        assertEquals(1, saved.size());
        assertEquals(host.soon.id, saved.get(0).accountId);
        assertEquals("My revision", saved.get(0).content);
    }

    @Test public void quickAskReplyClosesWithoutSavingOrSavesOneOfflineCopy() throws Exception {
        FavoritesStore favorites = new FavoritesStore(files.getRoot());
        String name = "P1 reviewer";
        String prompt = "Review this draft";
        String reply = "Offline reply: ready for review.";
        Runnable show = () -> host.activity.showQuickAskReply(42L, name, prompt, reply, favorites);
        showPanel(show);
        View first = dialogWith(reply);
        AndroidTestSupport.onMain(() -> {
            assertNotNull(text(first, host.activity.getString(R.string.prod_quick_ask_done_title, name)));
            assertTrue(text(first, reply).isShown());
            click(first, android.R.id.button2);
            return null;
        });
        await(() -> !first.isAttachedToWindow());
        assertTrue(favorites.search("", 0L, true).isEmpty());

        scenario.onActivity(activity -> show.run());
        View second = dialogWith(reply);
        AndroidTestSupport.onMain(() -> {
            click(second, android.R.id.button1);
            return null;
        });
        await(() -> !second.isAttachedToWindow());
        List<FavoritesStore.FavoriteItem> saved = new FavoritesStore(files.getRoot()).search("", 0L, true);
        assertEquals(1, saved.size());
        FavoritesStore.FavoriteItem item = saved.get(0);
        assertEquals(prompt, item.title);
        assertEquals(reply, item.content);
        assertEquals(42L, item.accountId);
        assertEquals(name, item.accountName);
        assertEquals(Collections.singletonList("quick-ask"), item.tags);
    }

    @Test public void favoritesSearchAcrossAccountsAndArchiveWithoutDeletingCopy() throws Exception {
        FavoritesStore store = new FavoritesStore(files.getRoot());
        long now = System.currentTimeMillis();
        store.saveFavorite("Other title", "Other note", 1, "P1-soon", "", Collections.emptyList(), now);
        FavoritesStore.FavoriteItem saved = store.saveFavorite("Offline title", "Offline copy", 2,
                "P1-unknown", "", Collections.singletonList("winter"), now);
        showPanel(() -> ProductivityPanels.showFavoritesDialog(host, store));
        View list = dialogWith("Offline title");
        AndroidTestSupport.onMain(() -> {
            assertNotNull(text(list, "Other title"));
            widget(list, EditText.class).setText("WINTER");
            assertTrue(text(list, "Other title") == null);
            assertTrue(((View) text(list, "Offline title").getParent()).performClick());
            return null;
        });
        View detail = dialogWith(host.activity.getString(R.string.prod_fav_export_md));
        assertFalse(store.getById(saved.id).archived);
        AndroidTestSupport.onMain(() -> {
            assertNotNull(text(detail, "Offline copy"));
            click(detail, android.R.id.button3);
            return null;
        });
        await(() -> !detail.isAttachedToWindow() && text(list, "Offline title") == null);
        AndroidTestSupport.onMain(() -> {
            widget(list, CheckBox.class).performClick();
            assertNotNull(text(list, "Offline title"));
            click(list, android.R.id.button2);
            return null;
        });
        FavoritesStore.FavoriteItem reopened = new FavoritesStore(files.getRoot()).getById(saved.id);
        assertTrue(reopened.archived);
        assertEquals("Offline copy", reopened.content);
    }

    @Test public void templatePreviewIncludesOnlyCheckedMemoryAndFilledVariables() throws Exception {
        PromptMemoryStore store = new PromptMemoryStore(files.getRoot());
        long now = System.currentTimeMillis();
        store.saveMemoryCard(null, "Current card", "Approved context", "", now);
        store.saveMemoryCard(null, "Old card", "Excluded context", "", now);
        store.saveTemplate(null, "Test template", "", "Write about {{topic}}", now);
        showPanel(() -> ProductivityPanels.showPromptMemoryDialog(host, store));
        View dialog = dialogWith("Current card");
        AndroidTestSupport.onMain(() -> {
            assertFalse(((CheckBox) text(dialog, "Old card")).isChecked());
            text(dialog, "Current card").performClick();
            widget(dialog, Spinner.class).setSelection(1);
            return null;
        });
        await(() -> variable(dialog) != null);
        AndroidTestSupport.onMain(() -> {
            click(dialog, android.R.id.button1);
            assertNotNull(variable(dialog).getError());
            assertTrue(((CheckBox) text(dialog, "Current card")).isChecked());
            variable(dialog).setText("winter");
            click(dialog, android.R.id.button1);
            return null;
        });
        View preview = dialogWith("Write about winter");
        AndroidTestSupport.onMain(() -> {
            String draft = widget(preview, EditText.class).getText().toString();
            assertTrue(draft.contains("Approved context"));
            assertFalse(draft.contains("Excluded context"));
            assertFalse(draft.contains("{{topic}}"));
            click(preview, android.R.id.button2);
            return null;
        });
        await(() -> !preview.isAttachedToWindow());
    }

    private static EditText variable(View root) {
        return find(root, EditText.class, v -> String.valueOf(v.getHint()).endsWith("topic"));
    }

    private static final class PanelHost implements ProductivityPanels.Host {
        MainActivity activity;
        int actions;
        final Account sleeping = new Account(3, "P1-asleep");
        final Account soon = new Account(1, "P1-soon");
        final Account unknown = new Account(2, "P1-unknown");
        PanelHost() {
            sleeping.hibernated = true;
            soon.weeklyResetAtMs = System.currentTimeMillis() + 3_600_000L;
        }
        @Override public Context uiContext() { return activity; }
        @Override public boolean isChinese() { return false; }
        @Override public List<Account> allAccounts() { return Arrays.asList(soon, unknown, sleeping); }
        @Override public long currentAccountId() { return soon.id; }
        @Override public String currentAccountName() { return soon.name; }
        @Override public String currentPageUrl() { return ""; }
        @Override public Map<Long, Long> cooldownSnapshot() { return Collections.emptyMap(); }
        @Override public void toast(String message) { }
        @Override public void openAccount(long id, String url) { actions++; }
        @Override public void sendQuickAskSideChat(long id, String prompt) { actions++; }
        java.util.function.IntConsumer fillResult;
        java.util.function.BooleanSupplier imageActive;
        QuickAskImage attachment;
        String caption;
        @Override public void openAccountAndFillImage(long id, String prompt, QuickAskImage image,
                java.util.function.BooleanSupplier active, java.util.function.IntConsumer result) {
            assertEquals(soon.id, id);
            attachment = image;
            caption = prompt;
            imageActive = active;
            fillResult = result;
        }
        @Override public void openAccountAndFillPrompt(long id, String prompt,
                java.util.function.BooleanSupplier active, java.util.function.IntConsumer result) {
            fillResult = result;
        }
    }

    @Test public void imageFillFailureKeepsSnapshotAndCancelInvalidatesLateResult() throws Exception {
        String name = "p1-fill-" + System.nanoTime() + ".png";
        Uri uri = pendingImage(name);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            writeSharedImage(uri, false);
            Intent share = new Intent(Intent.ACTION_SEND).setType("image/*").putExtra(Intent.EXTRA_STREAM, uri);
            host.soon.logged = true;
            showPanel(() -> ProductivityPanels.showSharedQuickAsk(host,
                    QuickAskHelper.fromSharedPayload("", "", true, ""), QuickAskImage.source(share), worker));
            View dialog = dialogWith(name);
            writeSharedImage(uri, true);
            AndroidTestSupport.onMain(() -> {
                EditText draft = widget(dialog, EditText.class);
                click(dialog, android.R.id.button1);
                QuickAskImage snapshot = host.attachment;
                assertNotNull(snapshot);
                assertEquals(name, snapshot.name);
                assertEquals("image/png", snapshot.mime);
                assertEquals("", host.caption);
                assertFalse(draft.isEnabled());
                assertTrue(host.imageActive.getAsBoolean());
                host.fillResult.accept(R.string.prod_quick_image_failed);
                assertTrue(draft.isEnabled());
                assertNotNull(draft.getError());
                draft.setText("Review before sending");
                click(dialog, android.R.id.button1);
                assertTrue(snapshot == host.attachment);
                assertEquals("Review before sending", host.caption);
                click(dialog, android.R.id.button2);
                assertFalse(host.imageActive.getAsBoolean());
                host.fillResult.accept(0);
                return null;
            });
            await(() -> !dialog.isAttachedToWindow());
        } finally {
            worker.shutdownNow();
            context.getContentResolver().delete(uri, null, null);
        }
    }

    @Test public void failedWebFillKeepsDraftAndSuccessClosesSheet() throws Exception {
        showPanel(() -> ProductivityPanels.showQuickAskDialog(host,
                QuickAskHelper.fromSharedPayload("", "Keep this draft", false, "")));
        View dialog = dialogWith("Keep this draft");
        AndroidTestSupport.onMain(() -> {
            EditText field = widget(dialog, EditText.class);
            click(dialog, android.R.id.button3);
            assertFalse(dialog.findViewById(android.R.id.button1).isEnabled());
            host.fillResult.accept(R.string.work_fill_occupied);
            assertTrue(field.isEnabled());
            assertNotNull(field.getError());
            assertEquals("Keep this draft", field.getText().toString());
            click(dialog, android.R.id.button3);
            host.fillResult.accept(0);
            return null;
        });
        await(() -> !dialog.isAttachedToWindow());
    }
}
