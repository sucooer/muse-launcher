package com.seekstars.muselauncher;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** A strict subset of AutoApproveHelper for an already authorized, target-bound account. */
final class NativeApprovalPolicy {
    private static final String ONCE = "allow_once";
    static final String EXTENDED_TYPE = "extended_action";
    private static final Pattern NON_BLANK = Pattern.compile("[^\\s\\p{Z}\\uFEFF]");
    private static final Pattern MANUAL = Pattern.compile(
            "(?<![A-Za-z])(checkout|payments?|wallets?|stripe|shopify|credit[ _-]?cards?|credentials?|"
                    + "jarvis|passkeys?|purchases?|delete[ _-]?account|passwords?|otps?|peers?|contacts?|"
                    + "outgoing_media|sharing[ _-]?rules?|pair with|muse network)(?![A-Za-z])|"
                    + "付款|支付|银行卡|信用卡|删号|密码|验证码|互联|互信|联系人|共享规则|分享规则",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HARD_MANUAL = Pattern.compile(
            "(?<![A-Za-z])(checkout|payments?|wallets?|stripe|shopify|credit[ _-]?cards?|"
                    + "purchases?|billing|charge[ _-]?card|bank[ _-]?transfer|wire[ _-]?transfer|transfer[ _-]?money|"
                    + "delete[ _-]?account|deactivate|reset[ _-]?account|oauth_revoke|format_disk|"
                    + "otps?|peers?|contacts?|sharing[ _-]?rules?|pair with|muse network)(?![A-Za-z])|"
                    + "rm\\s+-rf|delete\\s+(?:my\\s+)?(?:account|database|permanently)|"
                    + "付款|支付|付款方式|银行卡|信用卡|充值|转账|立即购买|确认购买|确认订阅|付费订阅|购买订阅|"
                    + "删号|停用账[号户]|更改邮箱|修改密码|重置密码|输入密码|验证码|互联|互信|联系人|共享规则|分享规则",
            Pattern.CASE_INSENSITIVE);

    static boolean containsManualKeyword(String decodedText) {
        return decodedText != null && !decodedText.isEmpty() && MANUAL.matcher(decodedText).find();
    }

    static boolean containsHardManualKeyword(String decodedText) {
        return decodedText != null && !decodedText.isEmpty() && HARD_MANUAL.matcher(decodedText).find();
    }

    private NativeApprovalPolicy() {}

    /** Null is NOT an empty queue. An incomplete snapshot cannot retire outstanding writes. */
    static Map<String, JSONObject> pending(JSONObject reply) {
        if (reply == null) return null;
        JSONArray rows = null;
        boolean pendingOnly = false;
        for (Iterator<String> keys = reply.keys(); keys.hasNext();) {
            String key = keys.next();
            switch (key) {
                case "pending_approvals", "pending", "approvals", "items" -> {
                    if (rows != null || reply.optJSONArray(key) == null) return null;
                    rows = reply.optJSONArray(key);
                    pendingOnly = key.equals("pending_approvals") || key.equals("pending");
                }
                case "ok", "success", "complete" -> {
                    if (!Boolean.TRUE.equals(reply.opt(key))) return null;
                }
                case "partial", "truncated", "has_more" -> {
                    if (!Boolean.FALSE.equals(reply.opt(key))) return null;
                }
                case "error", "next_cursor" -> {
                    if (!reply.isNull(key)) return null;
                }
                default -> { return null; } // Unknown envelopes may be paginated or deltas.
            }
        }
        if (rows == null) return null;
        Map<String, JSONObject> pending = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject item = rows.optJSONObject(i);
            if (item == null) return null;
            Object id = approvalId(item);
            if (id == null || !seen.add(id.toString())) return null;
            Object status = item.opt("status");
            if (!pendingOnly && ("approved".equals(status) || "denied".equals(status)
                    || "resolved".equals(status) || "expired".equals(status))) continue;
            if ((!pendingOnly && item.isNull("status")) || !unresolved(item)) return null;
            // Include manual-only IDs too: changing presentation never releases a claim.
            pending.put(id.toString(), item);
        }
        return pending;
    }

    private static boolean unresolved(JSONObject item) {
        return (item.isNull("status") || "pending".equals(item.opt("status")))
                && item.isNull("decision") && item.isNull("decided_at") && item.isNull("resolved_at");
    }

    private static Object approvalId(JSONObject item) {
        Object id = uniqueField(item, "approval_id", "approvalId", "id");
        if (id instanceof String s && NON_BLANK.matcher(s).find()) return s;
        if (id instanceof Integer || id instanceof Long) {
            long n = ((Number) id).longValue();
            if (n > 0 && n <= 9_007_199_254_740_991L) return id; // JS Number.isSafeInteger
        }
        return null;
    }

    private static Object uniqueField(JSONObject item, String... aliases) {
        Object value = null;
        for (String key : aliases) {
            if (!item.has(key)) continue;
            if (value != null) return null;
            value = item.opt(key);
        }
        return value;
    }

    static boolean isOneTimePayload(JSONObject params) {
        return params.length() == 3 && params.has("approval_id") && approvalId(params) != null
                && ONCE.equals(params.opt("decision")) && "ui".equals(params.opt("notification_channel"));
    }

    /** Never upgrade a one-off request to a session or persistent grant. */
    static JSONObject decision(JSONObject item) {
        return decision(item, false);
    }

    /**
     * Evaluates whether a normalized approval item can receive a one-time {@code allow_once} decision.
     * When {@code extended} is true, non-financial / non-destructive binary approvals (such as external
     * media uploads, shell commands, or credential pre-approvals that do not require user input) are
     * also eligible as {@link #EXTENDED_TYPE}, while still strictly limited to {@code allow_once}.
     */
    static JSONObject decision(JSONObject item, boolean extended) {
        if (item == null || !unresolved(item) || !enabled(item)) return null;
        Object id = approvalId(item);
        Object type = uniqueField(item, "approval_type", "type", "kind");
        if (id == null || !(type instanceof String kind)) return null;
        switch (kind) {
            case "browser_navigation", "browser_site_access", "browser_access", "site_access",
                    "website_access", "domain_access", "url_access", "web_access" -> {}
            case EXTENDED_TYPE -> {
                if (!extended) return null;
            }
            default -> { return null; }
        }
        // A new field can represent a second action or mandatory input. Leave it to the page.
        for (Iterator<String> keys = item.keys(); keys.hasNext();) {
            String key = keys.next();
            switch (key) {
                case "id", "approvalId", "approval_id", "approval_type", "type", "kind", "status",
                        "decision", "decided_at", "resolved_at", "enabled", "disabled", "requires_user_input",
                        "decision_options", "server_presentation" -> {}
                case "title", "summary", "reason", "url", "domain", "origin", "hostname" -> {
                    if (!(item.opt(key) instanceof String)) return null;
                }
                default -> { return null; }
            }
        }
        if (item.has("decision_options") && !offersOnce(item.optJSONArray("decision_options"), false)) return null;
        if (item.has("server_presentation")) {
            JSONObject presentation = item.optJSONObject("server_presentation");
            if (presentation == null || !enabled(presentation)
                    || !knownFields(presentation, "decision_buttons", "buttons", "actions")) return null;
            Object buttons = uniqueField(presentation, "decision_buttons", "buttons", "actions");
            if (!(buttons instanceof JSONArray list) || !offersOnce(list, true)) return null;
        } else if (!item.has("decision_options")) return null;
        for (Iterator<String> keys = item.keys(); keys.hasNext();) {
            String key = keys.next();
            Object val = item.opt(key);
            if (val instanceof String s) {
                if (extended ? containsHardManualKeyword(s) : containsManualKeyword(s)) return null;
            }
        }
        String raw = item.toString();
        if (raw == null) return null;
        try {
            return new JSONObject().put("approval_id", id).put("decision", ONCE).put("notification_channel", "ui");
        } catch (JSONException invalidPayload) {
            return null;
        }
    }

    private static boolean enabled(JSONObject obj) {
        return (!obj.has("disabled") || Boolean.FALSE.equals(obj.opt("disabled")))
                && (!obj.has("enabled") || Boolean.TRUE.equals(obj.opt("enabled")))
                && (!obj.has("requires_user_input") || Boolean.FALSE.equals(obj.opt("requires_user_input")));
    }

    private static boolean knownFields(JSONObject obj, String... allowed) {
        for (Iterator<String> keys = obj.keys(); keys.hasNext();) {
            String key = keys.next();
            if (key.equals("enabled") || key.equals("disabled") || key.equals("requires_user_input")) continue;
            boolean known = false;
            for (String valid : allowed) if (key.equals(valid)) known = true;
            if (!known) return false;
        }
        return true;
    }

    private static boolean offersOnce(JSONArray choices, boolean buttons) {
        if (choices == null) return false;
        boolean found = false;
        for (int i = 0; i < choices.length(); i++) {
            JSONObject button = choices.optJSONObject(i);
            if (buttons && button == null) return false;
            Object kind = buttons ? button.opt("kind") : choices.opt(i);
            if (!ONCE.equals(kind)) {
                if (!"deny".equals(kind) && !"allow_session".equals(kind) && !"allow_always".equals(kind)) return false;
                continue;
            }
            if (found) return false;
            if (buttons) {
                if (!enabled(button) || !knownFields(button, "kind", "label")) return false;
                if (button.has("label")) {
                    JSONObject label = button.optJSONObject("label");
                    if (label == null || label.length() != 1 || !ONCE.equals(label.opt("kind"))) return false;
                }
            }
            found = true;
        }
        return found;
    }
}
