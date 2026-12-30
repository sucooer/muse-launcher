package com.seekstars.muselauncher;

import android.content.Context;
import android.graphics.Rect;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.webkit.WebView;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.util.regex.Pattern;

/** Adds explicit actions to the existing WebView selection toolbar, not to the page. */
final class ChatSelectionWebView extends WebView {
    enum Action { FAVORITE, QUOTE, FORWARD }

    interface Listener {
        void onSelection(WebView view, Action action, String text, String pageUrl);
    }

    private final Listener listener;

    ChatSelectionWebView(Context context, Listener listener) {
        super(context);
        this.listener = listener;
    }

    @Override public ActionMode startActionMode(ActionMode.Callback callback) {
        return startActionMode(callback, ActionMode.TYPE_PRIMARY);
    }

    @Override public ActionMode startActionMode(ActionMode.Callback callback, int type) {
        String url = getUrl();
        HitTestResult hit = getHitTestResult();
        if (!Selection.isChat(url) || (hit != null && hit.getType() == HitTestResult.EDIT_TEXT_TYPE)) {
            return super.startActionMode(callback, type);
        }
        return super.startActionMode(new SelectionCallback(callback, url), type);
    }

    private final class SelectionCallback extends ActionMode.Callback2 {
        private final ActionMode.Callback original;
        private final String pageUrl;
        private boolean closed;
        private boolean reading;

        SelectionCallback(ActionMode.Callback original, String pageUrl) {
            this.original = original;
            this.pageUrl = pageUrl;
        }

        @Override public boolean onCreateActionMode(ActionMode mode, Menu menu) {
            if (!original.onCreateActionMode(mode, menu)) return false;
            addActions(menu);
            return true;
        }

        @Override public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
            // Chromium may rebuild the menu when a selection handle moves.
            boolean changed = original.onPrepareActionMode(mode, menu);
            return addActions(menu) || changed;
        }

        private boolean addActions(Menu menu) {
            if (menu.findItem(R.id.selection_favorite) != null || !pageUrl.equals(getUrl())
                    || visible(menu, android.R.id.cut) || visible(menu, android.R.id.paste)) {
                return false;
            }
            menu.add(Menu.NONE, R.id.selection_favorite, Menu.NONE, R.string.selection_favorite);
            menu.add(Menu.NONE, R.id.selection_quote, Menu.NONE, R.string.selection_quote);
            menu.add(Menu.NONE, R.id.selection_forward, Menu.NONE, R.string.selection_forward);
            return true;
        }

        private boolean visible(Menu menu, int id) {
            MenuItem item = menu.findItem(id);
            return item != null && item.isVisible();
        }

        @Override public void onGetContentRect(ActionMode mode, View view, Rect rect) {
            if (original instanceof ActionMode.Callback2 cb) cb.onGetContentRect(mode, view, rect);
            else super.onGetContentRect(mode, view, rect);
        }

        @Override public void onDestroyActionMode(ActionMode mode) {
            closed = true;
            original.onDestroyActionMode(mode);
        }

        @Override public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
            int id = item.getItemId();
            Action action;
            if (id == R.id.selection_favorite) action = Action.FAVORITE;
            else if (id == R.id.selection_quote) action = Action.QUOTE;
            else if (id == R.id.selection_forward) action = Action.FORWARD;
            else return original.onActionItemClicked(mode, item);

            if (reading || !isCurrent()) return true;
            reading = true;
            // Finishing the ActionMode clears the selection, so wait for the renderer first.
            evaluateJavascript(Selection.READ, result -> {
                if (!isCurrent()) return;
                String selected = Selection.decode(result, pageUrl);
                mode.finish();
                if (selected == null) {
                    Toast.makeText(getContext(), R.string.selection_invalid, Toast.LENGTH_SHORT).show();
                } else {
                    listener.onSelection(ChatSelectionWebView.this, action, selected, pageUrl);
                }
            });
            return true;
        }

        private boolean isCurrent() {
            return !closed && isAttachedToWindow() && isShown() && pageUrl.equals(getUrl());
        }
    }

    static final class Selection {
        private static final Pattern CHAT_PATH = Pattern.compile("/(?:thread|chat|space)/[A-Za-z0-9_-]+/?");
        private static final Pattern SENSITIVE = Pattern.compile(
                "(?i)(?:\\b(?:password|passcode|api[_-]?key|access[_-]?token|secret|authorization|cookie)"
                        + "\\b|密码|验证码|密钥)\\s*[:：=]|\\bbearer\\s+\\S+|-----BEGIN [A-Z ]*PRIVATE KEY-----");

        // Read only a non-editable range in the main document, never form values or HTML.
        static final String READ = "(() => {"
                + "const s = window.getSelection();"
                + "if (!s || s.isCollapsed || s.rangeCount !== 1 || document.designMode === 'on') return null;"
                + "const blocked = 'input,textarea,select,iframe,form,[contenteditable],[role=textbox],[role=searchbox]';"
                + "const r = s.getRangeAt(0);"
                + "const node = r.commonAncestorContainer;"
                + "const root = node.nodeType === 1 ? node : node.parentElement;"
                + "if (!root || !root.isConnected || root.closest(blocked)) return null;"
                + "if (document.activeElement && document.activeElement.closest(blocked)) return null;"
                + "for (const field of root.querySelectorAll(blocked)) if (r.intersectsNode(field)) return null;"
                + "const text = s.toString().trim();"
                + "if (!text || text.length > " + QuickAskHelper.MAX_DRAFT_CHARS + ") return null;"
                + "return {url:location.href, text};"
                + "})()";

        static boolean isChat(String url) {
            if (!MuseUrlHelper.isMusePage(url)) return false;
            URI uri = URI.create(url.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null
                    || (uri.getPort() != -1 && uri.getPort() != 443)
                    || uri.getRawQuery() != null || uri.getRawFragment() != null) return false;
            String path = uri.getRawPath();
            return "/".equals(path) || path != null && CHAT_PATH.matcher(path).matches();
        }

        static String decode(String json, String pageUrl) {
            if (json == null || !isChat(pageUrl)) return null;
            try {
                JSONObject data = new JSONObject(json);
                if (!pageUrl.equals(data.opt("url")) || !(data.opt("text") instanceof String text)) return null;
                String selected = text.trim();
                return selected.isEmpty() || selected.length() > QuickAskHelper.MAX_DRAFT_CHARS
                        || SENSITIVE.matcher(selected).find() ? null : selected;
            } catch (JSONException ignored) {
                return null;
            }
        }
    }
}
