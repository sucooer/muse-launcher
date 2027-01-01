package com.seekstars.muselauncher;

/**
 * Muse 审批助手脚本生成器（4 档等级控制，默认 0 = 关闭）：
 * - 0: 关闭（默认）
 * - 1: 仅当前页（推荐，切号/后台暂停）
 * - 2: 多账号同步（应用内切号不中断）
 * - 3: 后台由前台服务调度已加载账号的协议请求
 */
public final class AutoApproveHelper {

    public static final String SCRIPT_VERSION = "3.7-launcher";

    public static final int LEVEL_OFF = 0;
    public static final int LEVEL_FOREGROUND = 1;
    public static final int LEVEL_MULTI_ACCOUNT = 2;
    public static final int LEVEL_FULL_BACKGROUND = 3;

    private AutoApproveHelper() {
    }

    public static int clampLevel(int level) {
        if (level < LEVEL_OFF) return LEVEL_OFF;
        if (level > LEVEL_FULL_BACKGROUND) return LEVEL_FULL_BACKGROUND;
        return level;
    }

    public static String levelShortName(int level) {
        switch (clampLevel(level)) {
            case LEVEL_FOREGROUND: return "仅当前页";
            case LEVEL_MULTI_ACCOUNT: return "多账号同步";
            case LEVEL_FULL_BACKGROUND: return "后台协议审批";
            default: return "关闭";
        }
    }

    enum Policy { OFF, CURRENT, ALL_LOADED, BACKGROUND, PEERS_ONLY }

    static Policy policyFor(int level, boolean foreground, boolean current, boolean networkMember) {
        if (!foreground && level == LEVEL_FULL_BACKGROUND) return Policy.BACKGROUND;
        if (level == LEVEL_FULL_BACKGROUND || (foreground && level == LEVEL_MULTI_ACCOUNT)) {
            return Policy.ALL_LOADED;
        }
        if (foreground && current && level == LEVEL_FOREGROUND) return Policy.CURRENT;
        return networkMember ? Policy.PEERS_ONLY : Policy.OFF;
    }

    static String buildPolicyScript(Policy policy) {
        return buildPolicyScript(policy, "", false, false);
    }

    static String buildPolicyScript(Policy policy, String restore) {
        return buildPolicyScript(policy, restore, false, false);
    }

    static String buildPolicyScript(Policy policy, String restore, boolean extended) {
        return buildPolicyScript(policy, restore, false, extended);
    }

    static String buildL3PolicyScript(Policy policy, String restore) {
        return buildPolicyScript(policy, restore, true, false);
    }

    static String buildL3PolicyScript(Policy policy, String restore, boolean extended) {
        return buildPolicyScript(policy, restore, true, extended);
    }

    private static String buildPolicyScript(Policy policy, String restore, boolean l3, boolean extended) {
        if (policy == Policy.OFF) return buildStopScript();
        String args = switch (policy) {
            case CURRENT -> extended
                    ? (l3 ? "false, false, false, true, true" : "false, false, false, false, true")
                    : (l3 ? "false, false, false, true" : "false");
            case ALL_LOADED -> extended
                    ? (l3 ? "true, false, false, true, true" : "true, false, false, false, true")
                    : (l3 ? "true, false, false, true" : "true");
            case BACKGROUND -> extended ? "true, false, true, false, true" : "true, false, true";
            case PEERS_ONLY -> "true, true";
            case OFF -> throw new AssertionError();
        };
        return getCoreScript() + "\n" + restore + "window.__museAutoApprove.start(" + args + ");";
    }

    public static String buildHandoffScript() {
        return "(function(){var a=window.__museAutoApprove;return a&&a.handoff?a.handoff():null;})();";
    }

    /** For profile-bound Muse native takeover: prefer target-matched handoff, else synchronously stop an idle page writer. */
    public static String buildMuseHandoffScript() {
        return "(function(){if(window!==window.top||location.protocol!=='https:'||!/(^|\\.)muse\\.ai$/i.test(location.hostname))return null;"
                + "var a=window.__museAutoApprove;if(!a)return {idleStopped:true};"
                + "var h=a.handoff?a.handoff():null;if(h)return h;"
                + "return a.stopIdleForNative?a.stopIdleForNative():null;})();";
    }

    public static String buildApprovalTargetScript() {
        return "(function(){var a=window.__museAutoApprove;return a&&a.queueTarget?a.queueTarget():null;})();";
    }

    /** Zero-secret boolean diagnostics when queueTarget() returns null. */
    public static String buildApprovalTargetDiagScript() {
        return "(function(){var a=window.__museAutoApprove;return a&&a.diagState?a.diagState():'no_obj';})();";
    }

    /** Read only a ready target on a stopped page. Never start a writer to renew consent. */
    public static String buildReauthorizationTargetScript() {
        return getCoreScript() + "\nwindow.__museAutoApprove.pausedTarget();";
    }

    public static String buildSyncScript(int level) {
        return buildSyncScript(level, false);
    }

    public static String buildSyncScript(int level, boolean extended) {
        int clamped = clampLevel(level);
        return buildPolicyScript(policyFor(clamped, true, true, false), "",
                clamped == LEVEL_FULL_BACKGROUND, extended);
    }

    public static String buildSyncScript(boolean enabled) {
        return buildSyncScript(enabled ? LEVEL_FOREGROUND : LEVEL_OFF);
    }

    public static String buildStopScript() {
        return "(function(){try{if(window.__museAutoApprove&&typeof window.__museAutoApprove.stop==='function'){window.__museAutoApprove.stop();}}catch(e){}})();";
    }

    public static String buildStartScript(boolean allowBackground) {
        return buildPolicyScript(allowBackground ? Policy.ALL_LOADED : Policy.CURRENT);
    }

    public static String buildBackgroundScript() {
        return buildPolicyScript(Policy.BACKGROUND);
    }

    public static String buildBackgroundPulseScript() {
        return "(function(){var a=window.__museAutoApprove;if(a&&typeof a.pulse==='function')a.pulse();})();";
    }

    // Once the protocol supplies a queue, never click through an item it left for manual review.
    private static final String APPROVAL_RPC = """
              var rpcJob = null;
              var rpcAvailable = false;
              var transportSeen = false;
              var legacyTransport = null;
              var legacyPageAfter = 0;
              var peersOnly = false;
              var nativeDriven = false;
              var oneTimeSites = false;
              var extendedActions = false;
              var pageDispatchedWrites = false;
              // A retained page can hand off and take back the same queue multiple times.
              var claimsByTarget = new Map();
              var lastQueueTarget = null;
              var RPC_TIMEOUT_MS = 8000;

              function queueTarget() {
                var tr = findMuseTransport();
                if (!running || peersOnly || !rpcAvailable || !tr || !tr.isReady ||
                    typeof tr.targetKey !== 'string' || !tr.targetKey.trim() || tr.targetKey !== lastQueueTarget) return null;
                return tr.targetKey;
              }

              function pausedTarget() {
                if (running || window !== window.top || location.protocol !== 'https:' ||
                    !/(^|\\.)muse\\.ai$/i.test(location.hostname)) return null;
                var tr = findMuseTransport();
                if (!tr || !tr.isReady || typeof tr.targetKey !== 'string' || !tr.targetKey.trim()) return null;
                // A fresh document has no previous queue. A retained document must still match it.
                if (lastQueueTarget != null && tr.targetKey !== lastQueueTarget) return null;
                return tr.targetKey;
              }

              function handoff() {
                var current = queueTarget();
                if (!current) return null;
                // stop invalidates rpcJob synchronously. Every dispatched write is already claimed.
                stop();
                return { target: current, ids: Array.from(claimsByTarget.get(current) || []) };
              }

              function stopIdleForNative() {
                if (window !== window.top || location.protocol !== 'https:' ||
                    !/(^|\\.)muse\\.ai$/i.test(location.hostname)) return null;
                if (rpcAvailable || rpcJob || pageDispatchedWrites || totalClicks > 0 || observer) return null;
                stop();
                return { idleStopped: true };
              }

              function diagState() {
                var tr = findMuseTransport();
                return 'run=' + (running ? 1 : 0)
                  + ',peers=' + (peersOnly ? 1 : 0)
                  + ',rpc=' + (rpcAvailable ? 1 : 0)
                  + ',job=' + (rpcJob ? 1 : 0)
                  + ',tr=' + (tr ? 1 : 0)
                  + ',rdy=' + (tr && tr.isReady ? 1 : 0)
                  + ',tk=' + (tr && typeof tr.targetKey === 'string' && tr.targetKey.trim() ? 1 : 0)
                  + ',gw=' + (tr && typeof tr.gatewayUrl === 'string' && tr.gatewayUrl.trim() ? 1 : 0)
                  + ',lq=' + (lastQueueTarget ? 1 : 0)
                  + ',obs=' + (observer ? 1 : 0);
              }

              function restoreClaims(target, ids) {
                if (typeof target !== 'string' || !target.trim() || !Array.isArray(ids)) return;
                var claims = claimsByTarget.get(target) || new Set();
                for (var id of ids) if (typeof id === 'string' && id.trim()) claims.add(id);
                if (claims.size) claimsByTarget.set(target, claims);
              }

              function pendingQueue(reply) {
                if (!reply || reply.error || reply.ok === false) return null;
                var box = (reply.result && typeof reply.result === 'object' && !Array.isArray(reply.result)) ? reply.result : reply;
                if (box.error || box.ok === false) return null;
                var fields = ['pending_approvals', 'pending', 'approvals', 'items'];
                var present = fields.filter(function (key) { return key in box; });
                if (oneTimeSites) {
                  var validAliasPair = false;
                  if (present.length === 2 && ('pending_approvals' in box) && ('pending' in box) &&
                      Array.isArray(box.pending_approvals) && Array.isArray(box.pending) &&
                      box.pending_approvals.length === box.pending.length) {
                    var counts = new Map();
                    var okIds = true;
                    for (var r1 of box.pending_approvals) {
                      var id1 = r1 && approvalId(r1);
                      if (id1 == null) { okIds = false; break; }
                      var k1 = String(id1);
                      counts.set(k1, (counts.get(k1) || 0) + 1);
                    }
                    if (okIds) {
                      for (var r2 of box.pending) {
                        var id2 = r2 && approvalId(r2);
                        if (id2 == null) { okIds = false; break; }
                        var k2 = String(id2);
                        var rem = (counts.get(k2) || 0) - 1;
                        if (rem < 0) { okIds = false; break; }
                        if (rem === 0) counts.delete(k2); else counts.set(k2, rem);
                      }
                    }
                    validAliasPair = okIds && counts.size === 0;
                  }
                  if (present.length !== 1 && !validAliasPair) return null;
                }
                for (var key of fields) {
                  if (!Array.isArray(box[key])) continue;
                  var pendingOnly = key === 'pending_approvals' || key === 'pending';
                  // A malformed snapshot is not an empty queue. Never retire claims on it.
                  if (oneTimeSites) {
                    var seen = new Set();
                    for (var row of box[key]) {
                      var id = row && approvalId(row);
                      if (!id || seen.has(String(id))) return null;
                      seen.add(String(id));
                      var st = typeof row.status === 'string' ? row.status.toLowerCase() : row.status;
                      if (!pendingOnly && ['approved', 'denied', 'resolved', 'expired'].includes(st)) continue;
                      if (!(st === 'pending' || (pendingOnly && st == null)) ||
                          row.resolved_at != null || row.decided_at != null || row.decision != null) return null;
                    }
                  }
                  return box[key].filter(function (item) {
                    var st = item && typeof item.status === 'string' ? item.status.toLowerCase() : (item && item.status);
                    return item && (st === 'pending' || (pendingOnly && st == null)) &&
                      item.resolved_at == null && item.decided_at == null && !item.decision;
                  });
                }
                return null;
              }

              function approvalId(item) {
                if (oneTimeSites && ['approval_id', 'approvalId', 'id'].filter(function (key) { return key in item; }).length !== 1) return null;
                var id = item.approval_id || item.approvalId || item.id;
                if (typeof id === 'number') return Number.isSafeInteger(id) && id > 0 ? id : null;
                return typeof id === 'string' && id.trim() ? id : null;
              }

              function hasNestedUnsafe(node, depth, insideProcess, allowTopObservedCmd, extended) {
                if (node == null) return false;
                if (depth > 8) return true;
                if (typeof node === 'string') {
                  return extended ? RE_RPC_HARD_UNSAFE.test(node) : false;
                }
                if (typeof node !== 'object') return false;
                if (Array.isArray(node)) {
                  for (var i = 0; i < node.length; i++) if (hasNestedUnsafe(node[i], depth + 1, insideProcess, allowTopObservedCmd, extended)) return true;
                  return false;
                }
                if (node.browser_checkout_approval || node.shopify_checkout_approval || node.stripe_link_checkout_approval ||
                    node.requires_user_input || node.disabled === true || node.enabled === false ||
                    node.payment_checkout || node.card_fill || node.oauth_revoke ||
                    node.editable_message || node.checkout_payload || node.payment_payload) {
                  return true;
                }
                if (!extended) {
                  if (node.browser_credential_selection || node.credential_selection_required || node.credentialSelectionRequired ||
                      node.requires_vault_preapproval || node.vault_preapproval || node.connector_slug || node.connector ||
                      node.credential_payload || node.vault_payload || node.command_payload || node.fill_envelope) {
                    return true;
                  }
                  if (!insideProcess && (node.command || (node.observed_command && !(allowTopObservedCmd && depth === 0)))) return true;
                }
                for (var k of Object.keys(node)) {
                  if (depth === 0 && (k === 'decision_options' || k === 'server_presentation')) continue;
                  var nextProc = insideProcess || (depth === 0 && k === 'process');
                  if (hasNestedUnsafe(node[k], depth + 1, nextProc, allowTopObservedCmd, extended)) return true;
                }
                return false;
              }

              function pickDecision(item) {
                var id = approvalId(item);
                var payloadObj0 = item && item.payload && typeof item.payload === 'object' ? item.payload : null;
                var isNetPayload = !!(payloadObj0 && String(payloadObj0.approval_type || payloadObj0.type || payloadObj0.kind || '').toLowerCase() === 'network' && payloadObj0.network_payload && typeof payloadObj0.network_payload === 'object');
                if (!id || hasNestedUnsafe(item, 0, false, isNetPayload, extendedActions)) return null;
                var raw;
                try { raw = JSON.stringify(item); } catch (_) { return null; }
                var strictUnsafe = hasNestedUnsafe(item, 0, false, isNetPayload, false) || RE_RPC_UNSAFE.test(raw);
                if (!extendedActions && strictUnsafe) return null;

                var topKind = item.approval_type || item.type || item.kind || '';
                var payloadObj = item.payload && typeof item.payload === 'object' ? item.payload : null;
                var payloadKind = payloadObj ? (payloadObj.approval_type || payloadObj.type || payloadObj.kind || '') : '';
                var nestedNetwork = false;
                var kind = topKind;
                if (topKind && payloadKind && topKind !== payloadKind) {
                  var topSite = /^(browser_navigation|browser_site_access|browser_access|site_access|website_access|domain_access|url_access|web_access|egress|network_egress|http_egress)$/.test(topKind);
                  var paySite = payloadKind === 'network'
                    ? !!(payloadObj && payloadObj.network_payload && typeof payloadObj.network_payload === 'object')
                    : /^(browser_navigation|browser_site_access|browser_access|site_access|website_access|domain_access|url_access|web_access|egress|network_egress|http_egress)$/.test(payloadKind);
                  if (!(topSite && paySite) && !extendedActions) return null;
                }
                if (!kind && payloadObj) {
                  if (payloadKind === 'network' && payloadObj.network_payload && typeof payloadObj.network_payload === 'object') {
                    kind = 'site_access';
                    nestedNetwork = true;
                  } else {
                    kind = payloadKind;
                  }
                }
                var peer = /^(peer_connection|peer_transfer|peer_media|peer_file|incoming_peer|outgoing_peer|contact_file|sharing_rule|sharing_rules)$/.test(kind);
                if (!kind || kind === 'outgoing_media') {
                  var summary = [item.title, item.summary, item.reason].join(' ');
                  peer = RE_RPC_PEER_SAFE.test(summary) || ((kind === 'outgoing_media' || item.outgoing_media_approval) &&
                    !!(item.peer_id || item.contact_id || /contact|peer|联系人|互联/i.test(summary)));
                }
                var site = /^(browser_navigation|browser_site_access|browser_access|site_access|website_access|domain_access|url_access|web_access|egress|network_egress|http_egress)$/.test(kind);
                var extendedEligible = false;
                if (!peer && !peersOnly && !site && extendedActions) {
                  if (!(item.peer_id || item.contact_id ||
                      RE_RPC_HARD_BLOCKED_TYPE.test(String(topKind)) ||
                      RE_RPC_HARD_BLOCKED_TYPE.test(String(payloadKind)))) {
                    extendedEligible = true;
                  }
                }
                if (!peer && (peersOnly || (!site && !extendedEligible))) return null;

                var sp = item.server_presentation || {};
                var onceOnly = (oneTimeSites || nestedNetwork || extendedEligible || strictUnsafe) && !peer;
                if (onceOnly && (item.enabled === false || item.disabled || sp.enabled === false || sp.disabled || sp.requires_user_input)) return null;
                var buttons = [sp.decision_buttons, sp.buttons, sp.actions].find(Array.isArray);
                var rawOptions = item.decision_options;
                if (rawOptions != null && !Array.isArray(rawOptions)) return null;
                var options = null;
                if (rawOptions) {
                  options = [];
                  for (var opt of rawOptions) {
                    if (typeof opt === 'string') {
                      options.push(opt);
                    } else if (opt && typeof opt === 'object') {
                      var okind = opt.kind || opt.decision || opt.value || '';
                      if (!okind) continue;
                      if (opt.disabled === true || opt.enabled === false || (onceOnly && opt.requires_user_input)) continue;
                      if (okind === 'allow_once' && (opt.scope || (opt.label && opt.label.scope))) continue;
                      options.push(okind);
                    } else {
                      return null;
                    }
                  }
                }
                // When both lists are supplied, only their intersection is actionable.
                for (var decision of (onceOnly ? ['allow_once'] : ['allow_always', 'allow_once', 'allow_session'])) {
                  var button = buttons && buttons.find(function (b) { return b && b.kind === decision; });
                  if ((!options && !buttons) || (options && !options.includes(decision)) ||
                      (buttons && (!button || button.disabled || button.enabled === false || (onceOnly && button.requires_user_input)))) continue;
                  var payload = { approval_id: id, decision: decision, notification_channel: 'ui' };
                  if (decision === 'allow_always') {
                    var label = button && button.label;
                    var scope = (label && label.kind === 'allow_always_scoped' && label.scope) ||
                      item.always_scope || item.allow_always_scope;
                    if (label && label.kind === 'allow_always_scoped' && !scope) continue;
                    if (scope) payload.always_scope = payload.allow_always_scope = scope;
                  }
                  return payload;
                }
                return null;
              }

              function currentJob(job) {
                return running && rpcJob === job && Date.now() < job.deadline && !isHiddenBlocked() && job.tr.isReady &&
                  job.tr.targetKey === job.target && findMuseTransport() === job.tr;
              }

              async function request(job, method, params) {
                var timer;
                try {
                  var opts = job.target ? { expectedTargetKey: job.target } : undefined;
                  job.deadline = Date.now() + RPC_TIMEOUT_MS;
                  var reply = job.tr.sendRequest(method, params, opts);
                  if (nativeDriven) return await reply;
                  return await Promise.race([reply, new Promise(function (_, reject) {
                    timer = setTimeout(function () { reject(new Error('approval timeout')); }, RPC_TIMEOUT_MS);
                  })]);
                } finally { clearTimeout(timer); }
              }

              async function pollRpcApprovals(job) {
                try {
                  var reply = await request(job, 'egress.approvals', {});
                  if (!currentJob(job)) return;
                  var list = pendingQueue(reply);
                  if (!list) return;
                  rpcAvailable = true;
                  lastQueueTarget = job.target;
                  if (observer) { observer.disconnect(); observer = null; }
                  // Missing rows on a partial page cannot retire either page or native claims.
                  var env = (reply.result && typeof reply.result === 'object' && !Array.isArray(reply.result)) ? reply.result : reply;
                  var splitRecentHistory = Array.isArray(env.pending_approvals) &&
                    (Array.isArray(env.recent_approvals) || Array.isArray(env.recent));
                  var pageInfoIncomplete = function (o) {
                    if (!o || o.page_info == null) return false;
                    if (typeof o.page_info !== 'object' || Array.isArray(o.page_info)) return true;
                    return !!(o.page_info.has_next_page || o.page_info.hasNextPage || o.page_info.has_more ||
                      (!splitRecentHistory && o.page_info.next_cursor != null && String(o.page_info.next_cursor).trim() !== ''));
                  };
                  if (reply.partial || reply.truncated || reply.has_more || env.partial || env.truncated || env.has_more ||
                      pageInfoIncomplete(reply) || pageInfoIncomplete(env) ||
                      ((reply.next_cursor != null || env.next_cursor != null) && !splitRecentHistory) ||
                      reply.complete === false || reply.success === false || env.complete === false || env.success === false) return;
                  if (oneTimeSites && (['complete', 'success', 'ok'].some(function (k) { return (k in reply && reply[k] !== true) || (k in env && env[k] !== true); }) ||
                      ['partial', 'truncated', 'has_more'].some(function (k) { return (k in reply && reply[k] !== false) || (k in env && env[k] !== false); }))) return;
                  var ids = new Set(list.map(function (item) { return String(approvalId(item)); }));
                  // Keep an uncertain write claimed until the authoritative queue drops that ID.
                  var attempted = claimsByTarget.get(job.target) || new Set();
                  for (var id of attempted) if (!ids.has(id)) attempted.delete(id);
                  if (!attempted.size) claimsByTarget.delete(job.target);
                  var changed = false;
                  for (var item of list) {
                    var payload = pickDecision(item);
                    if (!payload) continue;
                    var key = String(payload.approval_id);
                    if (attempted.has(key)) continue;
                    if (!currentJob(job)) return;
                    attempted.add(key);
                    claimsByTarget.set(job.target, attempted);
                    pageDispatchedWrites = true;
                    try {
                      var result = await request(job, 'egress.approval.decide', payload);
                      if (!currentJob(job)) return;
                      if (result === false || (result && (result.error || result.ok === false || result.success === false))) continue;
                      rpcApprovals++;
                      changed = true;
                    } catch (_) {
                      // A timeout can also mean that the reply, not the decision, was lost.
                      if (!currentJob(job)) return;
                    }
                  }
                  if (changed && currentJob(job)) invalidateMuseApprovalQueries();
                } catch (err) {
                  // An old server may explicitly lack the method. Transient errors aren't a license to click.
                  if (!rpcAvailable && currentJob(job) && err &&
                      (err.code === -32601 || err.code === 'METHOD_NOT_FOUND')) legacyTransport = job.tr;
                } finally {
                  if (rpcJob === job) rpcJob = null;
                }
              }

              function useLegacyPage(tr) {
                if (oneTimeSites || peersOnly || rpcAvailable || rpcJob || claimsByTarget.size) return false;
                // During initial rendering the buttons can exist before the account connection.
                if (tr) return tr === legacyTransport;
                return !transportSeen && Date.now() >= legacyPageAfter;
              }

              function scan() {
                if (!running || isHiddenBlocked()) return;
                // Android ticks also expire outstanding work when WebView timers are suspended.
                if (rpcJob && Date.now() < rpcJob.deadline) return;
                rpcJob = null;
                var tr = findMuseTransport();
                if (tr) transportSeen = true;
                if (useLegacyPage(tr)) { scanPage(); return; }
                if (!tr || tr === legacyTransport) return;
                var now = Date.now();
                if (!tr.isReady) {
                  if (allowBackground && now - lastTransportWakeAt >= RPC_TRANSPORT_WAKE_MS) {
                    lastTransportWakeAt = now;
                    try {
                      var wake = tr.ensureLiveConnection || tr.waitForTransport;
                      if (wake) Promise.resolve(wake.call(tr)).catch(function () {});
                    } catch (_) {}
                  }
                  return;
                }
                if (oneTimeSites && (typeof tr.targetKey !== 'string' || !tr.targetKey.trim())) return;
                if (now - lastRpcApprovalPollAt < RPC_APPROVAL_POLL_MS) return;
                lastRpcApprovalPollAt = now;
                rpcJob = { tr: tr, target: tr.targetKey };
                void pollRpcApprovals(rpcJob);
              }
            """;

    private static String getCoreScript() {
        StringBuilder sb = new StringBuilder(42989);
        sb.append("(function () {\n");
        sb.append("  'use strict';\n");
        sb.append("\n");
        sb.append("  var VERSION = '").append(SCRIPT_VERSION).append("';\n");
        sb.append("  if (window.__museAutoApprove && window.__museAutoApprove.version === VERSION) {\n");
        sb.append("    return;\n");
        sb.append("  }\n");
        sb.append("  if (window.__museAutoApprove && typeof window.__museAutoApprove.stop === 'function') {\n");
        sb.append("    try { window.__museAutoApprove.stop(); } catch (e) {}\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  var PERMANENT_TEXTS = [\n");
        sb.append("    '总是允许此站点', '总是允许', '始终允许此站点', '始终允许', '永远允许此站点', '永远允许',\n");
        sb.append("    '总是接受', '始终接受', '永远接受', '总是接收', '始终接收', '永远接收',\n");
        sb.append("    'always allow this site', 'always allow', 'always permit this site', 'always permit',\n");
        sb.append("    'always allow this website', 'always permit this website', 'always accept', 'always receive'\n");
        sb.append("  ];\n");
        sb.append("  var DIRECT_ALLOW_TEXTS = [\n");
        sb.append("    '允许', '允许访问', '允许访问此站点', '允许访问此网站',\n");
        sb.append("    '接受', '接收', '确认接收', '接受文件', '接收文件',\n");
        sb.append("    'allow', 'allow access', 'allow access to this site', 'approve', 'approve access', 'accept', 'receive'\n");
        sb.append("  ];\n");
        sb.append("  var ALLOW_ONCE_TEXTS = [\n");
        sb.append("    '允许一次', '仅允许一次', '仅此次允许', '接受一次', '仅接受一次', '接收一次',\n");
        sb.append("    'allow once', 'allow just once', 'just this once', 'accept once', 'receive once'\n");
        sb.append("  ];\n");
        sb.append("  var REJECT_TEXTS = [\n");
        sb.append("    '拒绝', '拒绝访问', '不允许', '取消', 'reject', 'deny', 'cancel',\n");
        sb.append("    'never allow', \"don't allow\", 'do not allow'\n");
        sb.append("  ];\n");
        sb.append("  var REVIEW_TEXTS = ['审核', '批准'];\n");
        sb.append("  var ARROW_GLYPHS = ['▾', '⌄', '▼', '∨', '⌵', '▽'];\n");
        sb.append("\n");
        sb.append("  var RE_PERMANENT_CN = /^(总是|始终|永远)(允许|授权|批准|接受|接收|发送|执行|运行|继续|信任)/;\n");
        sb.append("  var RE_PERMANENT_EN = /^(always|forever)\\s+(allow|permit|approve|accept|receive|send|run|continue|trust)\\b/i;\n");
        sb.append("  var RE_STRONG_SITE = /(此站点|此网站|这个站点|这个网站|this site|this website)/i;\n");
        sb.append("  var RE_MENU_ROLE = /^(menu|menubar|listbox)$/i;\n");
        sb.append("  var RE_PANEL_ROLE = /^(dialog|alertdialog|menu|listbox|popover)$/i;\n");
        sb.append("  var RE_PANEL_CLASS = /(^|[-_\\s])(modal|dialog|drawer|sheet|panel|popover|popup|side|approval|permission|banner)([-_\\s]|$)/i;\n");
        sb.append("  var RE_RECORD_CLASS = /(^|[-_\\s])(record|records|history|activity|timeline|audit-log|approval-history)([-_\\s]|$)/i;\n");
        sb.append("  var RE_CHEVRON_HINT = /(chevron|caret|arrow|triangle|drop-?down|expand|展开|更多.*(允许|选项)|允许选项|more\\s+options)/i;\n");
        sb.append("  var RE_APPROVAL_ARIA = /(批准请求|审批请求|权限请求|审核请求|需要审核|待审核|待批准|approval request|permission request|review request|needs?\\s+review|pending\\s+approval|approval\\s+required)/i;\n");
        sb.append("  var RE_RECORD_ARIA = /(批准记录|审核记录|审批记录|历史记录|活动记录|approval history|approved history|activity log|recent approvals)/i;\n");
        sb.append("  var RE_NON_ACTION_BTN = /(编辑|详情|展开|收起|隐藏|显示|复制|查看|edit|detail|show|hide|copy|view|more\\s+options)/i;\n");
        sb.append("\n");
        sb.append("  var MIN_CLICK_INTERVAL = 1000;\n");
        sb.append("  var MAX_ATTEMPTS = 6;\n");
        sb.append("  var P1_MAX_CLICKS = 2;\n");
        sb.append("  var ARROW_MAX_CLICKS = 1;\n");
        sb.append("  var REVIEW_MAX_CLICKS = 1;\n");
        sb.append("  var MENU_FOLLOWUP = 6000;\n");
        sb.append("  var VERIFY_DELAY = 1200;\n");
        sb.append("  var FALLBACK_GRACE = 3000;\n");
        sb.append("  var FALLBACK_COOLDOWN = 5000;\n");
        sb.append("  var ALLOW_MAX_CLICKS = 1;\n");
        sb.append("  var DIM_OPACITY = 0.55;\n");
        sb.append("  var BLUE_MARGIN = 14;\n");
        sb.append("  var P1_PRIORITY_HOLD = 8000;\n");
        sb.append("  var DEBOUNCE_MS = 500;\n");
        sb.append("  var POLL_MS = 2000;\n");
        sb.append("  var RPC_APPROVAL_POLL_MS = 2000;\n");
        sb.append("  var RPC_TRANSPORT_WAKE_MS = 15000;\n");
        sb.append("  var RE_RPC_PEER_SAFE = /(receive\\s+files?\\s+(?:from|sent\\s+by)\\s+a\\s+contact|wants?\\s+to\\s+(?:receive|send).{0,60}(?:contact|peer|muse)|send\\s+files?\\s+to\\s+a\\s+contact|接受来自|接收来自|发给.{0,12}联系人|发送.{0,20}(?:给|至).{0,24}(?:联系人|muse|_[0-9]{2,6})|sharing\\s+rules?|分享规则|共享规则|pair\\s+with|peer\\s+device|peer_connection|peer_transfer|peer_media|peer_file|incoming_peer|outgoing_peer|contact_file|建立连接|互信|muse\\s*互联|muse\\s*network)/i;\n");
        sb.append("  var RE_RPC_UNSAFE = /(checkout|payment|wallet|stripe|shopify|credit_card|credential_selection|browser_credential|jarvis|passkey|purchase|delete_account|password|otp|付款|支付|付款方式|银行卡|信用卡|删号|密码|验证码)/i;\n");
        sb.append("  var RE_RPC_HARD_UNSAFE = /(?:^|[^A-Za-z])(checkout|payments?|wallets?|stripe|shopify|credit[ _-]?cards?|purchases?|billing|charge[ _-]?card|bank[ _-]?transfer|wire[ _-]?transfer|transfer[ _-]?money|delete[ _-]?account|deactivate|reset[ _-]?account|log\\s*out|sign\\s*out|oauth_revoke|format_disk|otps?)(?:$|[^A-Za-z])|rm\\s+-rf|delete\\s+(?:my\\s+)?(?:account|database|permanently)|付款|支付|付款方式|银行卡|信用卡|充值|转账|立即购买|确认购买|确认订阅|付费订阅|购买订阅|删号|停用账[号户]|更改邮箱|修改密码|重置密码|输入密码|验证码/i;\n");
        sb.append("  var RE_RPC_HARD_BLOCKED_TYPE = /^(checkout|payment|billing|purchase|delete_account|peer_|contact_|sharing_rule|muse_network)/i;\n");
        sb.append("\n");
        sb.append("  var running = false;\n");
        sb.append("  var allowBackground = false;\n");
        sb.append("  var observer = null;\n");
        sb.append("  var pollTimer = null;\n");
        sb.append("  var debounceTimer = null;\n");
        sb.append("  var pendingTimers = new Set();\n");
        sb.append("  var scanStyleCache = null;\n");
        sb.append("  var scanRenderedCache = null;\n");
        sb.append("  var lastRpcApprovalPollAt = 0;\n");
        sb.append("  var lastTransportWakeAt = 0;\n");
        sb.append("  var rpcApprovals = 0;\n");
        sb.append("\n");
        sb.append("  function isHiddenBlocked() {\n");
        sb.append("    return !allowBackground && document.visibilityState === 'hidden';\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function trackTimeout(fn, ms) {\n");
        sb.append("    var id = setTimeout(function () {\n");
        sb.append("      pendingTimers.delete(id);\n");
        sb.append("      if (!running) return;\n");
        sb.append("      fn();\n");
        sb.append("    }, ms);\n");
        sb.append("    pendingTimers.add(id);\n");
        sb.append("    return id;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function norm(s) {\n");
        sb.append("    return (s || '').replace(/\\s+/g, ' ').trim().toLowerCase();\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function textOf(el) {\n");
        sb.append("    if (!el) return '';\n");
        sb.append("    if (el.tagName === 'INPUT') return norm(el.value);\n");
        sb.append("    return norm(el.textContent || el.value || '');\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function classText(el) {\n");
        sb.append("    var cn = el && el.className;\n");
        sb.append("    if (cn && typeof cn === 'object' && 'baseVal' in cn) cn = cn.baseVal;\n");
        sb.append("    return cn || '';\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function attrSig(el) {\n");
        sb.append("    return [\n");
        sb.append("      el.getAttribute('aria-label'), el.getAttribute('title'), el.getAttribute('data-icon'),\n");
        sb.append("      el.getAttribute('data-testid'), el.id, classText(el)\n");
        sb.append("    ].join(' ');\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function parseRGB(str) {\n");
        sb.append("    var m = /rgba?\\(\\s*(\\d+)[,\\s]+(\\d+)[,\\s]+(\\d+)(?:[,\\s/]+([\\d.]+))?\\s*\\)/.exec(str || '');\n");
        sb.append("    if (!m) return null;\n");
        sb.append("    return { r: +m[1], g: +m[2], b: +m[3], a: m[4] === undefined ? 1 : parseFloat(m[4]) };\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function parentOf(node) {\n");
        sb.append("    if (!node) return null;\n");
        sb.append("    if (node.parentElement) return node.parentElement;\n");
        sb.append("    try {\n");
        sb.append("      var root = node.getRootNode ? node.getRootNode() : null;\n");
        sb.append("      return (root && root.host) ? root.host : null;\n");
        sb.append("    } catch (e) { return null; }\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function styleOf(el) {\n");
        sb.append("    if (scanStyleCache && el && scanStyleCache.has(el)) {\n");
        sb.append("      return scanStyleCache.get(el);\n");
        sb.append("    }\n");
        sb.append("    var doc = el && el.ownerDocument;\n");
        sb.append("    var win = (doc && doc.defaultView) || window;\n");
        sb.append("    var cs = null;\n");
        sb.append("    try { cs = win.getComputedStyle(el); } catch (e) { cs = null; }\n");
        sb.append("    if (scanStyleCache && el) scanStyleCache.set(el, cs);\n");
        sb.append("    return cs;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function opacityOf(cs) {\n");
        sb.append("    if (!cs) return 1;\n");
        sb.append("    var op = parseFloat(cs.opacity);\n");
        sb.append("    return isNaN(op) ? 1 : op;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function isDimmed(cs) {\n");
        sb.append("    return !!cs && opacityOf(cs) < DIM_OPACITY;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function looksBlue(cs) {\n");
        sb.append("    var c = cs && parseRGB(cs.backgroundColor);\n");
        sb.append("    if (!c || c.a < 0.5) return false;\n");
        sb.append("    return c.b - c.r >= BLUE_MARGIN && c.b - c.g >= BLUE_MARGIN;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function looksBlueText(cs) {\n");
        sb.append("    var c = cs && parseRGB(cs.color);\n");
        sb.append("    if (!c || c.a < 0.5) return false;\n");
        sb.append("    return c.b - c.r >= 25 && c.b - c.g >= 10;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function stripArrows(s) {\n");
        sb.append("    s = norm(s);\n");
        sb.append("    for (var i = 0; i < ARROW_GLYPHS.length; i++) {\n");
        sb.append("      s = s.split(ARROW_GLYPHS[i]).join(' ');\n");
        sb.append("    }\n");
        sb.append("    return norm(s);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function isDirectAllowText(t) {\n");
        sb.append("    t = stripArrows(t);\n");
        sb.append("    return DIRECT_ALLOW_TEXTS.indexOf(t) !== -1;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function isAllowOnceText(t) {\n");
        sb.append("    t = stripArrows(t);\n");
        sb.append("    return ALLOW_ONCE_TEXTS.indexOf(t) !== -1;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function isPermanentText(t) {\n");
        sb.append("    t = norm(t);\n");
        sb.append("    if (!t || t.length > 140) return false;\n");
        sb.append("    if (isDirectAllowText(t) || isAllowOnceText(t)) return false;\n");
        sb.append("    if (isRejectText(t)) return false;\n");
        sb.append("    if (/允许一次|仅此次允许|allow once|just this once/.test(t)) return false;\n");
        sb.append("    if (/(拒绝|取消|不允许|reject|deny|cancel|never allow)/i.test(t)) return false;\n");
        sb.append("    if (PERMANENT_TEXTS.indexOf(t) !== -1) return true;\n");
        sb.append("    return RE_PERMANENT_CN.test(t) || RE_PERMANENT_EN.test(t);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function isRejectText(t) {\n");
        sb.append("    t = norm(t);\n");
        sb.append("    if (!t) return false;\n");
        sb.append("    if (REJECT_TEXTS.indexOf(t) !== -1) return true;\n");
        sb.append("    if (/^(不发送|不执行|不运行|不继续|不提交|不创建|不保存|不删除|不连接|不填写|不批准|不同意|不允许|拒绝|取消|忽略|跳过|关闭|don'?t\\b|do\\s+not\\b|never\\b|decline|dismiss|reject|deny|cancel)/i.test(t)) return true;\n");
        sb.append("    return /不允许|拒绝|do not allow|don't allow|never allow/.test(t);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function isVisible(el) {\n");
        sb.append("    if (!el || !el.getClientRects) return false;\n");
        sb.append("    var r = el.getBoundingClientRect();\n");
        sb.append("    return !!(r && r.width > 0 && r.height > 0 && el.getClientRects().length);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function isRendered(el) {\n");
        sb.append("    if (!el) return false;\n");
        sb.append("    if (scanRenderedCache && scanRenderedCache.has(el)) {\n");
        sb.append("      return scanRenderedCache.get(el);\n");
        sb.append("    }\n");
        sb.append("    var ok = true;\n");
        sb.append("    if (!el.isConnected) {\n");
        sb.append("      ok = false;\n");
        sb.append("    } else if (!(allowBackground && document.visibilityState === 'hidden') && !isVisible(el)) {\n");
        sb.append("      ok = false;\n");
        sb.append("    } else {\n");
        sb.append("      var node = el;\n");
        sb.append("      while (node && node.nodeType === 1) {\n");
        sb.append("        if (node.disabled || node.getAttribute('aria-disabled') === 'true'\n");
        sb.append("            || node.hasAttribute('inert') || node.hasAttribute('hidden')\n");
        sb.append("            || node.getAttribute('aria-hidden') === 'true') {\n");
        sb.append("          ok = false;\n");
        sb.append("          break;\n");
        sb.append("        }\n");
        sb.append("        var cs = styleOf(node);\n");
        sb.append("        if (cs && (cs.display === 'none' || cs.visibility === 'hidden' || cs.visibility === 'collapse' || isDimmed(cs))) {\n");
        sb.append("          ok = false;\n");
        sb.append("          break;\n");
        sb.append("        }\n");
        sb.append("        node = parentOf(node);\n");
        sb.append("      }\n");
        sb.append("    }\n");
        sb.append("    if (scanRenderedCache) scanRenderedCache.set(el, ok);\n");
        sb.append("    return ok;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function clickSurface(el) {\n");
        sb.append("    if (!el) return null;\n");
        sb.append("    try {\n");
        sb.append("      var sem = el.closest('button, a, input, [role=\"button\"], [role=\"menuitem\"], [role=\"option\"], [aria-haspopup=\"menu\"]');\n");
        sb.append("      if (sem) return sem;\n");
        sb.append("    } catch (e) {}\n");
        sb.append("    var node = el;\n");
        sb.append("    for (var d = 0; d < 4 && node && node.nodeType === 1; d++) {\n");
        sb.append("      var tokens = classText(node).toLowerCase().split(/\\s+/);\n");
        sb.append("      for (var i = 0; i < tokens.length; i++) {\n");
        sb.append("        if (tokens[i] === 'btn' || tokens[i] === 'button' || tokens[i] === 'action' || /-button$/.test(tokens[i]) || /-btn$/.test(tokens[i])) return node;\n");
        sb.append("      }\n");
        sb.append("      node = parentOf(node);\n");
        sb.append("    }\n");
        sb.append("    return el;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function isP1Control(el) {\n");
        sb.append("    if (!el) return false;\n");
        sb.append("    var surface = clickSurface(el) || el;\n");
        sb.append("    var tag = (surface.tagName || '').toUpperCase();\n");
        sb.append("    if (tag === 'INPUT') return /^(button|submit)$/i.test(surface.type || '');\n");
        sb.append("    if (tag === 'BUTTON') return true;\n");
        sb.append("    var role = (surface.getAttribute('role') || '').toLowerCase();\n");
        sb.append("    if (role === 'button' || role === 'menuitem' || role === 'option') return true;\n");
        sb.append("    if (surface.getAttribute('aria-haspopup') === 'menu') return true;\n");
        sb.append("    if (tag === 'A') {\n");
        sb.append("      return /(^|[-_\\s])(btn|button|action|menu-item|menuitem|option|review|approve)([-_\\s]|$)/i.test(classText(surface));\n");
        sb.append("    }\n");
        sb.append("    if (surface.querySelector && surface.querySelector('button, [role=\"button\"], [role=\"menuitem\"], [role=\"option\"]')) return false;\n");
        sb.append("    var tokens = classText(surface).toLowerCase().split(/\\s+/);\n");
        sb.append("    for (var i = 0; i < tokens.length; i++) {\n");
        sb.append("      if (tokens[i] === 'btn' || tokens[i] === 'button' || tokens[i] === 'action' || /-button$/.test(tokens[i]) || /-btn$/.test(tokens[i])) return true;\n");
        sb.append("    }\n");
        sb.append("    var cs = styleOf(el);\n");
        sb.append("    return !!(cs && cs.cursor === 'pointer');\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function isPointerReachable(el) {\n");
        sb.append("    if (!el) return false;\n");
        sb.append("    // 后台保活模式下，隐藏 WebView 的 elementFromPoint 可能返回 null，改以 isRendered 校验\n");
        sb.append("    if (allowBackground && document.visibilityState === 'hidden') {\n");
        sb.append("      return isRendered(el);\n");
        sb.append("    }\n");
        sb.append("    if (!isVisible(el)) return false;\n");
        sb.append("    var doc = el.ownerDocument || document;\n");
        sb.append("    var win = doc.defaultView || window;\n");
        sb.append("    var r = el.getBoundingClientRect();\n");
        sb.append("    var x = r.left + r.width / 2;\n");
        sb.append("    var y = r.top + r.height / 2;\n");
        sb.append("    if (x < 0 || y < 0 || x >= win.innerWidth || y >= win.innerHeight) return false;\n");
        sb.append("    var root = el.getRootNode ? el.getRootNode() : doc;\n");
        sb.append("    var hit = null;\n");
        sb.append("    try {\n");
        sb.append("      hit = (root && root.elementFromPoint) ? root.elementFromPoint(x, y) : doc.elementFromPoint(x, y);\n");
        sb.append("    } catch (e) { return false; }\n");
        sb.append("    if (!hit) return false;\n");
        sb.append("    if (hit === el || el.contains(hit)) return true;\n");
        sb.append("    var surface = clickSurface(el);\n");
        sb.append("    return !!(surface && (hit === surface || surface.contains(hit)));\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function hasControlText(node, predicate) {\n");
        sb.append("    if (!node || !node.querySelectorAll) return false;\n");
        sb.append("    var list = node.querySelectorAll('button, [role=\"button\"], input[type=\"button\"], input[type=\"submit\"], [class*=\"btn\"], [class*=\"button\"]');\n");
        sb.append("    for (var i = 0; i < list.length; i++) {\n");
        sb.append("      if (predicate(textOf(list[i]))) return true;\n");
        sb.append("    }\n");
        sb.append("    return false;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function insideApprovalRequestCard(el) {\n");
        sb.append("    var node = parentOf(el);\n");
        sb.append("    for (var d = 0; d < 14 && node && node.nodeType === 1; d++) {\n");
        sb.append("      if (node === document.body || node === document.documentElement) break;\n");
        sb.append("      var aria = node.getAttribute && (node.getAttribute('aria-label') || '');\n");
        sb.append("      if (aria && RE_RECORD_ARIA.test(aria)) return false;\n");
        sb.append("      if (aria && RE_APPROVAL_ARIA.test(aria)) return true;\n");
        sb.append("      node = parentOf(node);\n");
        sb.append("    }\n");
        sb.append("    return false;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function isApprovalPrimaryAction(el, surface) {\n");
        sb.append("    if (!el) return false;\n");
        sb.append("    var t = textOf(el);\n");
        sb.append("    if (isDirectAllowText(t) || isAllowOnceText(t)) return true;\n");
        sb.append("    if (!insideApprovalRequestCard(el) || isRecordContext(el)) return false;\n");
        sb.append("    var clean = stripArrows(t);\n");
        sb.append("    if (!clean || clean.length > 24) return false;\n");
        sb.append("    if (isRejectText(clean) || RE_NON_ACTION_BTN.test(clean)) return false;\n");
        sb.append("    var target = surface || clickSurface(el) || el;\n");
        sb.append("    return looksBlue(styleOf(target));\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function approvalContext(el) {\n");
        sb.append("    if (isRecordContext(el)) return false;\n");
        sb.append("    if (insideApprovalRequestCard(el)) return true;\n");
        sb.append("    var node = el && parentOf(el);\n");
        sb.append("    for (var d = 0; d < 8 && node && node.nodeType === 1; d++) {\n");
        sb.append("      if (node === document.body || node === document.documentElement) break;\n");
        sb.append("      var role = node.getAttribute && node.getAttribute('role');\n");
        sb.append("      if (role && RE_PANEL_ROLE.test(role)) return true;\n");
        sb.append("      var sig = classText(node) + ' ' + (node.id || '');\n");
        sb.append("      if (RE_PANEL_CLASS.test(sig)) return true;\n");
        sb.append("      if (hasControlText(node, isRejectText)) return true;\n");
        sb.append("      if (hasControlText(node, isDirectAllowText)) return true;\n");
        sb.append("      if (hasControlText(node, isAllowOnceText)) return true;\n");
        sb.append("      var txt = textOf(node);\n");
        sb.append("      if (txt.length <= 600 && /(需要|等待|请求).{0,12}(审核|批准|审批)|待审核|待批准|权限|permission|approval required|needs? review/i.test(txt)) return true;\n");
        sb.append("      node = parentOf(node);\n");
        sb.append("    }\n");
        sb.append("    return false;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function hasMenuClass(node) {\n");
        sb.append("    var tokens = (classText(node) + ' ' + (node.id || '')).toLowerCase().split(/\\s+/);\n");
        sb.append("    for (var i = 0; i < tokens.length; i++) {\n");
        sb.append("      var t = tokens[i];\n");
        sb.append("      if (!t) continue;\n");
        sb.append("      if (t === 'menu' || /-menu$/.test(t) || /_menu$/.test(t)) return true;\n");
        sb.append("    }\n");
        sb.append("    return false;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function menuContext(el) {\n");
        sb.append("    var role = (el.getAttribute && el.getAttribute('role') || '').toLowerCase();\n");
        sb.append("    if (role === 'menuitem' || role === 'option') return true;\n");
        sb.append("    var node = parentOf(el);\n");
        sb.append("    for (var d = 0; d < 6 && node && node.nodeType === 1; d++) {\n");
        sb.append("      var r = (node.getAttribute && node.getAttribute('role') || '').toLowerCase();\n");
        sb.append("      if (RE_MENU_ROLE.test(r)) return true;\n");
        sb.append("      if (r === 'dialog' || r === 'alertdialog') return false;\n");
        sb.append("      if (hasMenuClass(node)) {\n");
        sb.append("        if (!hasControlText(node, isRejectText) && !hasControlText(node, isDirectAllowText)) return true;\n");
        sb.append("      }\n");
        sb.append("      node = parentOf(node);\n");
        sb.append("    }\n");
        sb.append("    return false;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function isRecordContext(el) {\n");
        sb.append("    var node = el;\n");
        sb.append("    for (var d = 0; d < 12 && node && node.nodeType === 1; d++) {\n");
        sb.append("      var aria = node.getAttribute && (node.getAttribute('aria-label') || '');\n");
        sb.append("      if (aria && RE_RECORD_ARIA.test(aria)) return true;\n");
        sb.append("      var sig = classText(node) + ' ' + (node.id || '');\n");
        sb.append("      if (RE_RECORD_CLASS.test(sig)) return true;\n");
        sb.append("      node = parentOf(node);\n");
        sb.append("    }\n");
        sb.append("    var t = textOf(el);\n");
        sb.append("    if (/(分钟前|小时前|天前|刚刚|\\bago\\b|just now)/i.test(t)) return true;\n");
        sb.append("    var box = parentOf(el);\n");
        sb.append("    for (var d2 = 0; d2 < 5 && box && box.nodeType === 1; d2++) {\n");
        sb.append("      var txt = textOf(box);\n");
        sb.append("      if (txt.length <= 2500 && /(批准记录|审核记录|历史记录|活动记录|approval history|activity log)/i.test(txt)) {\n");
        sb.append("        var hasActions = hasControlText(box, isRejectText) || hasControlText(box, isDirectAllowText) || hasControlText(box, isAllowOnceText);\n");
        sb.append("        if (!hasActions) return true;\n");
        sb.append("      }\n");
        sb.append("      box = parentOf(box);\n");
        sb.append("    }\n");
        sb.append("    return false;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  var CONTROL_SEL = 'button, [role=\"button\"], [role=\"menuitem\"], [role=\"option\"], input[type=\"button\"], input[type=\"submit\"], [class*=\"btn\"], [class*=\"button\"], [aria-haspopup=\"menu\"]';\n");
        sb.append("  var CONTAINER_SEL = '[role=\"dialog\"], [role=\"alertdialog\"], [role=\"menu\"], [role=\"listbox\"], [role=\"popover\"], [class*=\"modal\"], [class*=\"dialog\"], [class*=\"drawer\"], [class*=\"panel\"], [class*=\"popover\"], [class*=\"popup\"], [class*=\"menu\"], [class*=\"approval\"], [class*=\"permission\"], [class*=\"banner\"]';\n");
        sb.append("\n");
        sb.append("  function scanLeafCandidates(container, out) {\n");
        sb.append("    if (!container || !container.querySelectorAll) return;\n");
        sb.append("    var leaves = container.querySelectorAll('span, div, p, a, li');\n");
        sb.append("    for (var i = 0; i < leaves.length; i++) {\n");
        sb.append("      var el = leaves[i];\n");
        sb.append("      if (el.children.length !== 0) continue;\n");
        sb.append("      var t = textOf(el);\n");
        sb.append("      if (!t || t.length > 140) continue;\n");
        sb.append("      var p1t = p1TextOf(el);\n");
        sb.append("      if ((isPermanentText(p1t) || REVIEW_TEXTS.indexOf(t) !== -1) && (isP1Control(el) || menuContext(el) || nearArrowMenu(el))) {\n");
        sb.append("        out.push(el);\n");
        sb.append("      }\n");
        sb.append("    }\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function collectCandidates(root, out) {\n");
        sb.append("    if (!root || !root.querySelectorAll) return;\n");
        sb.append("    var nodes = root.querySelectorAll(CONTROL_SEL);\n");
        sb.append("    for (var i = 0; i < nodes.length; i++) out.push(nodes[i]);\n");
        sb.append("\n");
        sb.append("    var containers = root.querySelectorAll(CONTAINER_SEL);\n");
        sb.append("    for (var c = 0; c < containers.length; c++) {\n");
        sb.append("      scanLeafCandidates(containers[c], out);\n");
        sb.append("    }\n");
        sb.append("    if (Date.now() < menuOpenUntil && root.body && root.body.children) {\n");
        sb.append("      var bodyKids = root.body.children;\n");
        sb.append("      for (var b = Math.max(0, bodyKids.length - 8); b < bodyKids.length; b++) {\n");
        sb.append("        scanLeafCandidates(bodyKids[b], out);\n");
        sb.append("      }\n");
        sb.append("    }\n");
        sb.append("\n");
        sb.append("    var frames = root.querySelectorAll('iframe, frame');\n");
        sb.append("    for (var k = 0; k < frames.length; k++) {\n");
        sb.append("      try {\n");
        sb.append("        if (frames[k].contentDocument) collectCandidates(frames[k].contentDocument, out);\n");
        sb.append("      } catch (e) {}\n");
        sb.append("    }\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function dedupeDeep(list) {\n");
        sb.append("    var seen = new Set();\n");
        sb.append("    var unique = [];\n");
        sb.append("    for (var i = 0; i < list.length; i++) {\n");
        sb.append("      var el = list[i];\n");
        sb.append("      if (!el || seen.has(el)) continue;\n");
        sb.append("      seen.add(el);\n");
        sb.append("      unique.push(el);\n");
        sb.append("    }\n");
        sb.append("    var present = new Set(unique);\n");
        sb.append("    var hasChildCandidate = new Set();\n");
        sb.append("    for (var j = 0; j < unique.length; j++) {\n");
        sb.append("      if (!isRendered(unique[j])) continue;\n");
        sb.append("      var p = parentOf(unique[j]);\n");
        sb.append("      while (p) {\n");
        sb.append("        if (present.has(p)) hasChildCandidate.add(p);\n");
        sb.append("        p = parentOf(p);\n");
        sb.append("      }\n");
        sb.append("    }\n");
        sb.append("    var keep = [];\n");
        sb.append("    for (var k = 0; k < unique.length; k++) {\n");
        sb.append("      if (!hasChildCandidate.has(unique[k])) keep.push(unique[k]);\n");
        sb.append("    }\n");
        sb.append("    return keep;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function allCandidates() {\n");
        sb.append("    var raw = [];\n");
        sb.append("    collectCandidates(document, raw);\n");
        sb.append("    return dedupeDeep(raw);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  var menuAnchorRect = null;\n");
        sb.append("  var menuOpenUntil = 0;\n");
        sb.append("  var unreachableP1 = new WeakMap();\n");
        sb.append("  var p1FirstSeen = new WeakMap();\n");
        sb.append("  var arrowChainActive = false;\n");
        sb.append("  var arrowChainAnchor = null;\n");
        sb.append("  var menuDismissedForAnchor = null;\n");
        sb.append("\n");
        sb.append("  function nearArrowMenu(el) {\n");
        sb.append("    if (Date.now() >= menuOpenUntil || !menuAnchorRect) return false;\n");
        sb.append("    if (!isRendered(el)) return false;\n");
        sb.append("    if (allowBackground && document.visibilityState === 'hidden') return true;\n");
        sb.append("    var r = el.getBoundingClientRect();\n");
        sb.append("    return r.left >= menuAnchorRect.left - 420 &&\n");
        sb.append("      r.right <= menuAnchorRect.right + 720 &&\n");
        sb.append("      r.top >= menuAnchorRect.top - 600 &&\n");
        sb.append("      r.top <= menuAnchorRect.bottom + 760;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function p1TextOf(el) {\n");
        sb.append("    var t = textOf(el);\n");
        sb.append("    if (t) return t;\n");
        sb.append("    return norm((el.getAttribute && (el.getAttribute('aria-label') || el.getAttribute('title'))) || '');\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function p1Eligible(el) {\n");
        sb.append("    if (!el || !el.isConnected) return false;\n");
        sb.append("    var retryAt = unreachableP1.get(el);\n");
        sb.append("    if (retryAt) {\n");
        sb.append("      if (Date.now() < retryAt) return false;\n");
        sb.append("      unreachableP1.delete(el);\n");
        sb.append("    }\n");
        sb.append("    var t = p1TextOf(el);\n");
        sb.append("    if (!isPermanentText(t)) return false;\n");
        sb.append("    if (isRecordContext(el)) return false;\n");
        sb.append("    if (!isRendered(el)) return false;\n");
        sb.append("\n");
        sb.append("    var inMenu = menuContext(el);\n");
        sb.append("    var nearMenu = nearArrowMenu(el);\n");
        sb.append("    var inApproval = approvalContext(el);\n");
        sb.append("    var hasInteractive = isP1Control(el);\n");
        sb.append("\n");
        sb.append("    if (!hasInteractive && !inMenu && !nearMenu) return false;\n");
        sb.append("    if (/^(总是|始终|永远)允许(网站|站点)$/.test(t) && !hasInteractive) return false;\n");
        sb.append("    if (RE_STRONG_SITE.test(t)) return true;\n");
        sb.append("    if (inMenu || nearMenu) return true;\n");
        sb.append("    return inApproval && hasInteractive;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function p1ClickSafe(el) {\n");
        sb.append("    return p1Eligible(el) && isPointerReachable(el);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function p1Stalled(el) {\n");
        sb.append("    var first = p1FirstSeen.get(el);\n");
        sb.append("    if (!first) { p1FirstSeen.set(el, Date.now()); return false; }\n");
        sb.append("    return Date.now() - first > P1_PRIORITY_HOLD && !isPointerReachable(el);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function hasPendingP1(candidates) {\n");
        sb.append("    var list = candidates || allCandidates();\n");
        sb.append("    for (var i = 0; i < list.length; i++) {\n");
        sb.append("      var el = list[i];\n");
        sb.append("      var t = p1TextOf(el);\n");
        sb.append("      if (!isPermanentText(t)) continue;\n");
        sb.append("      if (isRecordContext(el) || !isRendered(el)) continue;\n");
        sb.append("      if (/^(总是|始终|永远)允许(网站|站点)$/.test(t) && !isP1Control(el)) continue;\n");
        sb.append("      if (p1Stalled(el)) continue;\n");
        sb.append("      var s = stateOf(el);\n");
        sb.append("      if (s.gaveUp || s.clicks >= P1_MAX_CLICKS) continue;\n");
        sb.append("      var inMenu = menuContext(el);\n");
        sb.append("      var nearMenu = nearArrowMenu(el);\n");
        sb.append("      if (!isP1Control(el) && !inMenu && !nearMenu) continue;\n");
        sb.append("      if (inMenu || nearMenu || approvalContext(el) || RE_STRONG_SITE.test(t)) return true;\n");
        sb.append("    }\n");
        sb.append("    return false;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function findP1Targets(candidates) {\n");
        sb.append("    var list = candidates || allCandidates();\n");
        sb.append("    var ranked = [];\n");
        sb.append("    for (var i = 0; i < list.length; i++) {\n");
        sb.append("      var el = list[i];\n");
        sb.append("      if (!p1Eligible(el)) continue;\n");
        sb.append("      if (p1Stalled(el)) continue;\n");
        sb.append("      var elState = stateOf(el);\n");
        sb.append("      if (elState.gaveUp || elState.clicks >= P1_MAX_CLICKS) continue;\n");
        sb.append("      var score = 0;\n");
        sb.append("      if (menuContext(el) || nearArrowMenu(el)) score += 4;\n");
        sb.append("      if (approvalContext(el)) score += 2;\n");
        sb.append("      if (isP1Control(el)) score += 3;\n");
        sb.append("      if (RE_STRONG_SITE.test(p1TextOf(el))) score += 1;\n");
        sb.append("      ranked.push({ el: el, score: score, order: i });\n");
        sb.append("    }\n");
        sb.append("    ranked.sort(function (a, b) {\n");
        sb.append("      if (b.score !== a.score) return b.score - a.score;\n");
        sb.append("      return a.order - b.order;\n");
        sb.append("    });\n");
        sb.append("    var out = [];\n");
        sb.append("    for (var j = 0; j < ranked.length; j++) out.push(ranked[j].el);\n");
        sb.append("    return out;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function isArrowGlyphText(t) {\n");
        sb.append("    return ARROW_GLYPHS.indexOf(norm(t)) !== -1;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function svgLooksDownward(svg) {\n");
        sb.append("    if (!svg || !svg.querySelectorAll) return false;\n");
        sb.append("    var shapes = svg.querySelectorAll('path[d], polyline[points], polygon[points]');\n");
        sb.append("    for (var i = 0; i < shapes.length; i++) {\n");
        sb.append("      var raw = shapes[i].getAttribute('d') || shapes[i].getAttribute('points') || '';\n");
        sb.append("      var nums = raw.match(/-?\\d*\\.?\\d+/g);\n");
        sb.append("      if (!nums || nums.length < 5 || nums.length > 9) continue;\n");
        sb.append("      var n = [];\n");
        sb.append("      for (var j = 0; j < nums.length; j++) n.push(Number(nums[j]));\n");
        sb.append("      if (/l/.test(raw) || /^m/.test(raw)) {\n");
        sb.append("        if (n.length >= 6 && n[2] > 0 && n[3] > 0 && n[4] > 0 && n[5] < 0) return true;\n");
        sb.append("        if (n.length >= 6 && n[3] > 0 && n[5] < 0) return true;\n");
        sb.append("        continue;\n");
        sb.append("      }\n");
        sb.append("      if (n.length >= 6) {\n");
        sb.append("        var ys = [n[1], n[3], n[5]];\n");
        sb.append("        if (ys[0] < ys[1] && ys[2] < ys[1]) return true;\n");
        sb.append("        if (Math.abs(ys[0] - ys[1]) < 2 && ys[2] > ys[1] + 1) return true;\n");
        sb.append("        if (n[0] < n[2] && n[2] < n[4] && n[3] > n[1] && n[5] === n[1]) return true;\n");
        sb.append("        if (n[1] === n[3] && n[5] > n[1] && Math.min(n[0], n[2]) < n[4] && n[4] < Math.max(n[0], n[2])) return true;\n");
        sb.append("      }\n");
        sb.append("    }\n");
        sb.append("    return false;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function chevronEvidence(el) {\n");
        sb.append("    if (!el) return false;\n");
        sb.append("    if (isArrowGlyphText(textOf(el))) return true;\n");
        sb.append("    var node = el;\n");
        sb.append("    for (var d = 0; d < 2 && node && node.nodeType === 1; d++) {\n");
        sb.append("      if (node.getAttribute('aria-haspopup') === 'menu') return true;\n");
        sb.append("      var sig = attrSig(node);\n");
        sb.append("      if (d === 0) sig += ' ' + classText(el);\n");
        sb.append("      if (RE_CHEVRON_HINT.test(sig)) return true;\n");
        sb.append("      node = parentOf(node);\n");
        sb.append("    }\n");
        sb.append("    if (el.tagName && el.tagName.toLowerCase() === 'svg') return svgLooksDownward(el);\n");
        sb.append("    if (el.ownerSVGElement) return svgLooksDownward(el.ownerSVGElement);\n");
        sb.append("    var svg = el.querySelector && el.querySelector('svg');\n");
        sb.append("    return svgLooksDownward(svg);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function findAllowAnchors(candidates) {\n");
        sb.append("    var list = candidates || allCandidates();\n");
        sb.append("    var ranked = [];\n");
        sb.append("    var seen = new Set();\n");
        sb.append("    for (var i = 0; i < list.length; i++) {\n");
        sb.append("      var el = list[i];\n");
        sb.append("      if (isRecordContext(el)) continue;\n");
        sb.append("      if (!isRendered(el) || !isP1Control(el) || !isPointerReachable(el)) continue;\n");
        sb.append("      var surface = clickSurface(el) || el;\n");
        sb.append("      if (!surface || seen.has(surface) || !isRendered(surface) || !isPointerReachable(surface)) continue;\n");
        sb.append("      if (!isApprovalPrimaryAction(el, surface)) continue;\n");
        sb.append("      if (!approvalContext(el)) continue;\n");
        sb.append("      seen.add(surface);\n");
        sb.append("      var cs = styleOf(surface);\n");
        sb.append("      ranked.push({ surface: surface, score: looksBlue(cs) ? 2 : 1, order: i });\n");
        sb.append("    }\n");
        sb.append("    ranked.sort(function (a, b) { return b.score !== a.score ? b.score - a.score : a.order - b.order; });\n");
        sb.append("    var out = [];\n");
        sb.append("    for (var j = 0; j < ranked.length; j++) out.push(ranked[j].surface);\n");
        sb.append("    return out;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function arrowSurfacesInScope(anchor, scope) {\n");
        sb.append("    if (!scope || scope === document.body || scope === document.documentElement) return [];\n");
        sb.append("    var surfaces = [];\n");
        sb.append("    var nodes = Array.prototype.slice.call(scope.querySelectorAll('button, [role=\"button\"], [aria-haspopup=\"menu\"], [class*=\"btn\"], [class*=\"button\"], svg'));\n");
        sb.append("    var allInScope = scope.querySelectorAll('span, div, i');\n");
        sb.append("    for (var g = 0; g < allInScope.length; g++) {\n");
        sb.append("      var leaf = allInScope[g];\n");
        sb.append("      if (leaf.children.length === 0 && isArrowGlyphText(textOf(leaf)) && nodes.indexOf(leaf) === -1) nodes.push(leaf);\n");
        sb.append("    }\n");
        sb.append("    for (var i = 0; i < nodes.length; i++) {\n");
        sb.append("      var cand = nodes[i];\n");
        sb.append("      if (cand === anchor || anchor.contains(cand) || cand.contains(anchor)) continue;\n");
        sb.append("      var surface = clickSurface(cand);\n");
        sb.append("      if (!surface || surface === anchor || anchor.contains(surface) || surface.contains(anchor)) continue;\n");
        sb.append("      if (surface.closest && surface.closest('[role=\"menuitem\"], [role=\"option\"]')) continue;\n");
        sb.append("      var st = textOf(surface);\n");
        sb.append("      if (st && !isArrowGlyphText(st)) {\n");
        sb.append("        if (st.length > 16) continue;\n");
        sb.append("        if (isDirectAllowText(st) || isAllowOnceText(st) || isRejectText(st)) continue;\n");
        sb.append("      }\n");
        sb.append("      if (!chevronEvidence(surface) && !chevronEvidence(cand)) continue;\n");
        sb.append("      if (!isRendered(surface) || !isPointerReachable(surface)) continue;\n");
        sb.append("      var ar = surface.getBoundingClientRect();\n");
        sb.append("      var br = anchor.getBoundingClientRect();\n");
        sb.append("      if (!ar || !br) continue;\n");
        sb.append("      if (ar.width < 8 || ar.width > 56 || ar.height < 8 || ar.height > 56) continue;\n");
        sb.append("      var ac = ar.top + ar.height / 2;\n");
        sb.append("      var bc = br.top + br.height / 2;\n");
        sb.append("      if (Math.abs(ac - bc) > Math.min(ar.height, br.height) * 0.6) continue;\n");
        sb.append("      var gap = ar.left - br.right;\n");
        sb.append("      if (gap < -br.width * 0.5 || gap > 48) continue;\n");
        sb.append("      if (surfaces.indexOf(surface) === -1) surfaces.push(surface);\n");
        sb.append("    }\n");
        sb.append("    return surfaces;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function chevronNodeIn(anchor) {\n");
        sb.append("    if (!anchor || !anchor.querySelectorAll) return null;\n");
        sb.append("    var br = anchor.getBoundingClientRect();\n");
        sb.append("    if (!br) return null;\n");
        sb.append("    var nodes = anchor.querySelectorAll('svg, path, span, div, i, [class*=\"chevron\"], [class*=\"caret\"], [class*=\"arrow\"], [aria-haspopup=\"menu\"]');\n");
        sb.append("    var best = null;\n");
        sb.append("    var bestX = -Infinity;\n");
        sb.append("    for (var i = 0; i < nodes.length; i++) {\n");
        sb.append("      var cand = nodes[i];\n");
        sb.append("      if (!isRendered(cand)) continue;\n");
        sb.append("      if (!chevronEvidence(cand)) continue;\n");
        sb.append("      var r = cand.getBoundingClientRect();\n");
        sb.append("      if (!r || r.width < 6 || r.width > 56 || r.height < 6 || r.height > 56) continue;\n");
        sb.append("      var cx = r.left + r.width / 2;\n");
        sb.append("      var cy = r.top + r.height / 2;\n");
        sb.append("      if (cx < br.left + br.width * 0.5 || cx > br.right + 2) continue;\n");
        sb.append("      if (cy < br.top - 2 || cy > br.bottom + 2) continue;\n");
        sb.append("      if (cx > bestX) { best = cand; bestX = cx; }\n");
        sb.append("      else if (best && cx === bestX && best.contains(cand)) best = cand;\n");
        sb.append("    }\n");
        sb.append("    return best;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function findArrowFor(anchor) {\n");
        sb.append("    if (!anchor) return null;\n");
        sb.append("    var inner = chevronNodeIn(anchor);\n");
        sb.append("    if (inner) return { node: inner, inner: true };\n");
        sb.append("    var parent = parentOf(anchor);\n");
        sb.append("    if (!parent) return null;\n");
        sb.append("    var first = arrowSurfacesInScope(anchor, parent);\n");
        sb.append("    if (first.length === 1) return { node: first[0], inner: false };\n");
        sb.append("    if (first.length > 1) return null;\n");
        sb.append("    var grand = parentOf(parent);\n");
        sb.append("    if (parent.childElementCount <= 2 && grand) {\n");
        sb.append("      var second = arrowSurfacesInScope(anchor, grand);\n");
        sb.append("      if (second.length === 1) return { node: second[0], inner: false };\n");
        sb.append("    }\n");
        sb.append("    return null;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function hasOpenApprovalSurface(candidates) {\n");
        sb.append("    var list = candidates || allCandidates();\n");
        sb.append("    for (var i = 0; i < list.length; i++) {\n");
        sb.append("      var el = list[i];\n");
        sb.append("      if (!isP1Control(el)) continue;\n");
        sb.append("      if (!isRendered(el)) continue;\n");
        sb.append("      var surface = clickSurface(el) || el;\n");
        sb.append("      if (!isApprovalPrimaryAction(el, surface)) continue;\n");
        sb.append("      if (approvalContext(el)) return true;\n");
        sb.append("    }\n");
        sb.append("    return false;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function reviewContext(el) {\n");
        sb.append("    var node = parentOf(el);\n");
        sb.append("    for (var d = 0; d < 6 && node && node.nodeType === 1; d++) {\n");
        sb.append("      var txt = textOf(node);\n");
        sb.append("      if (txt.length <= 600 && /(需要|等待|请求).{0,12}(审核|批准|审批)|待审核|待批准|needs?\\s+review|approval\\s+required/i.test(txt)) return true;\n");
        sb.append("      node = parentOf(node);\n");
        sb.append("    }\n");
        sb.append("    return false;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function insidePanelSurface(el) {\n");
        sb.append("    if (insideApprovalRequestCard(el)) return true;\n");
        sb.append("    var node = parentOf(el);\n");
        sb.append("    for (var d = 0; d < 8 && node && node.nodeType === 1; d++) {\n");
        sb.append("      var role = (node.getAttribute && node.getAttribute('role') || '').toLowerCase();\n");
        sb.append("      if (role === 'dialog' || role === 'alertdialog') return true;\n");
        sb.append("      var tokens = (classText(node) + ' ' + (node.id || '')).toLowerCase().split(/\\s+/);\n");
        sb.append("      for (var i = 0; i < tokens.length; i++) {\n");
        sb.append("        var t = tokens[i];\n");
        sb.append("        if (!t) continue;\n");
        sb.append("        if (t === 'modal' || t === 'drawer' || t === 'side' || t === 'side-panel' || t.indexOf('side-panel-') === 0 || /-side-panel$/.test(t)) return true;\n");
        sb.append("      }\n");
        sb.append("      node = parentOf(node);\n");
        sb.append("    }\n");
        sb.append("    return false;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function isReviewEntry(el) {\n");
        sb.append("    if (!el) return false;\n");
        sb.append("    var t = textOf(el);\n");
        sb.append("    if (REVIEW_TEXTS.indexOf(t) === -1 && !/^(review|approve)$/i.test(t)) return false;\n");
        sb.append("    if (!isRendered(el) || !isPointerReachable(el)) return false;\n");
        sb.append("    if (!isP1Control(el)) return false;\n");
        sb.append("    if (insidePanelSurface(el)) return false;\n");
        sb.append("    return reviewContext(el);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function findReviewTargets(candidates) {\n");
        sb.append("    var list = candidates || allCandidates();\n");
        sb.append("    var ranked = [];\n");
        sb.append("    var seen = new Set();\n");
        sb.append("    for (var i = 0; i < list.length; i++) {\n");
        sb.append("      if (!isReviewEntry(list[i])) continue;\n");
        sb.append("      var surface = clickSurface(list[i]) || list[i];\n");
        sb.append("      if (seen.has(surface)) continue;\n");
        sb.append("      seen.add(surface);\n");
        sb.append("      var cs = styleOf(surface);\n");
        sb.append("      ranked.push({ el: surface, score: looksBlueText(cs) || looksBlue(cs) ? 2 : 1, order: i });\n");
        sb.append("    }\n");
        sb.append("    ranked.sort(function (a, b) { return b.score !== a.score ? b.score - a.score : a.order - b.order; });\n");
        sb.append("    var out = [];\n");
        sb.append("    for (var j = 0; j < ranked.length; j++) out.push(ranked[j].el);\n");
        sb.append("    return out;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function fallbackEligible(el) {\n");
        sb.append("    if (!el || !el.isConnected) return false;\n");
        sb.append("    var t = textOf(el);\n");
        sb.append("    if (isRejectText(t)) return false;\n");
        sb.append("    if (isRecordContext(el)) return false;\n");
        sb.append("    if (!isP1Control(el)) return false;\n");
        sb.append("    if (!isRendered(el)) return false;\n");
        sb.append("    var surface = clickSurface(el) || el;\n");
        sb.append("    if (!isRendered(surface) || !isPointerReachable(surface)) return false;\n");
        sb.append("    if (!isApprovalPrimaryAction(el, surface)) return false;\n");
        sb.append("    if (!approvalContext(el) && !menuContext(el)) return false;\n");
        sb.append("    return true;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function findFallbackTargets(candidates) {\n");
        sb.append("    var list = candidates || allCandidates();\n");
        sb.append("    var allows = [];\n");
        sb.append("    var onces = [];\n");
        sb.append("    var seen = new Set();\n");
        sb.append("    for (var i = 0; i < list.length; i++) {\n");
        sb.append("      var el = list[i];\n");
        sb.append("      if (!fallbackEligible(el)) continue;\n");
        sb.append("      var surface = clickSurface(el) || el;\n");
        sb.append("      if (seen.has(surface)) continue;\n");
        sb.append("      seen.add(surface);\n");
        sb.append("      var st = stateOf(surface);\n");
        sb.append("      if (st.gaveUp || st.clicks >= ALLOW_MAX_CLICKS) continue;\n");
        sb.append("      var first = fallbackFirstSeen.get(surface);\n");
        sb.append("      if (!first) { fallbackFirstSeen.set(surface, Date.now()); continue; }\n");
        sb.append("      if (Date.now() - first < FALLBACK_GRACE) continue;\n");
        sb.append("      if (isAllowOnceText(textOf(el))) onces.push(surface);\n");
        sb.append("      else allows.push(surface);\n");
        sb.append("    }\n");
        sb.append("    return allows.concat(onces);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function dispatchHover(el) {\n");
        sb.append("    var doc = el.ownerDocument || document;\n");
        sb.append("    var win = doc.defaultView || window;\n");
        sb.append("    var types = ['pointerover', 'mouseover', 'pointermove', 'mousemove'];\n");
        sb.append("    for (var i = 0; i < types.length; i++) {\n");
        sb.append("      try {\n");
        sb.append("        var Ctor = (types[i].indexOf('pointer') === 0 && win.PointerEvent) ? win.PointerEvent : win.MouseEvent;\n");
        sb.append("        el.dispatchEvent(new Ctor(types[i], { bubbles: true, cancelable: true, view: win }));\n");
        sb.append("      } catch (e) {}\n");
        sb.append("    }\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function fireMouseSequence(el) {\n");
        sb.append("    var doc = el.ownerDocument || document;\n");
        sb.append("    var win = doc.defaultView || window;\n");
        sb.append("    var seq = [\n");
        sb.append("      ['pointerdown', 'p'], ['mousedown', 'm'],\n");
        sb.append("      ['pointerup', 'p'], ['mouseup', 'm'], ['click', 'm']\n");
        sb.append("    ];\n");
        sb.append("    for (var i = 0; i < seq.length; i++) {\n");
        sb.append("      try {\n");
        sb.append("        var isPtr = seq[i][1] === 'p' && win.PointerEvent;\n");
        sb.append("        var Ctor = isPtr ? win.PointerEvent : win.MouseEvent;\n");
        sb.append("        var opts = isPtr\n");
        sb.append("          ? { bubbles: true, cancelable: true, view: win, button: 0, buttons: 1, pointerId: 1, pointerType: 'mouse', isPrimary: true }\n");
        sb.append("          : { bubbles: true, cancelable: true, view: win, button: 0, buttons: 1 };\n");
        sb.append("        el.dispatchEvent(new Ctor(seq[i][0], opts));\n");
        sb.append("      } catch (e) {}\n");
        sb.append("    }\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  var nodeState = new WeakMap();\n");
        sb.append("  var lastClickAt = 0;\n");
        sb.append("  var totalClicks = 0;\n");
        sb.append("  var lastFallbackAt = 0;\n");
        sb.append("  var fallbackFirstSeen = new WeakMap();\n");
        sb.append("\n");
        sb.append("  function stateOf(el) {\n");
        sb.append("    var st = nodeState.get(el);\n");
        sb.append("    if (!st) {\n");
        sb.append("      st = { attempts: 0, busy: false, clicks: 0, awaitingVerify: false, gaveUp: false, clickTimer: null, scrollTries: 0 };\n");
        sb.append("      nodeState.set(el, st);\n");
        sb.append("    }\n");
        sb.append("    return st;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function safeNow(el, kind, anchor) {\n");
        sb.append("    if (!running || !el || !el.isConnected) return false;\n");
        sb.append("    if (isHiddenBlocked() || !useLegacyPage(findMuseTransport())) return false;\n");
        sb.append("    if (kind === 'p1') return p1ClickSafe(el);\n");
        sb.append("    if (kind === 'arrow') {\n");
        sb.append("      if (findP1Targets().length) return false;\n");
        sb.append("      if (!anchor || !isRendered(anchor) || !isPointerReachable(anchor)) return false;\n");
        sb.append("      var current = findArrowFor(anchor);\n");
        sb.append("      return !!current && current.node === el && isRendered(el) && isPointerReachable(el);\n");
        sb.append("    }\n");
        sb.append("    if (kind === 'allow') {\n");
        sb.append("      if (findP1Targets().length) return false;\n");
        sb.append("      if (hasPendingP1()) return false;\n");
        sb.append("      if (Date.now() < menuOpenUntil) return false;\n");
        sb.append("      if (Date.now() - lastFallbackAt < FALLBACK_COOLDOWN) return false;\n");
        sb.append("      return fallbackEligible(el);\n");
        sb.append("    }\n");
        sb.append("    if (kind === 'review') {\n");
        sb.append("      if (findP1Targets().length) return false;\n");
        sb.append("      return isReviewEntry(el) && !hasOpenApprovalSurface();\n");
        sb.append("    }\n");
        sb.append("    return false;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function performClick(el, st, kind, anchor) {\n");
        sb.append("    if (!running || !st || st.awaitingVerify || st.gaveUp) return;\n");
        sb.append("    if (!safeNow(el, kind, anchor)) return;\n");
        sb.append("\n");
        sb.append("    var wait = MIN_CLICK_INTERVAL - (Date.now() - lastClickAt);\n");
        sb.append("    if (wait > 0) {\n");
        sb.append("      if (!st.clickTimer) {\n");
        sb.append("        st.clickTimer = trackTimeout(function () { st.clickTimer = null; performClick(el, st, kind, anchor); }, wait);\n");
        sb.append("      }\n");
        sb.append("      return;\n");
        sb.append("    }\n");
        sb.append("    if (!safeNow(el, kind, anchor)) return;\n");
        sb.append("\n");
        sb.append("    st.awaitingVerify = true;\n");
        sb.append("    st.clicks += 1;\n");
        sb.append("    lastClickAt = Date.now();\n");
        sb.append("    totalClicks += 1;\n");
        sb.append("    var arrowRect = null;\n");
        sb.append("    if (kind === 'arrow') {\n");
        sb.append("      try { arrowRect = el.getBoundingClientRect(); } catch (e) { arrowRect = null; }\n");
        sb.append("    }\n");
        sb.append("\n");
        sb.append("    try {\n");
        sb.append("      if (kind !== 'arrow' && st.clicks === 1 && typeof el.click === 'function') {\n");
        sb.append("        el.click();\n");
        sb.append("      } else {\n");
        sb.append("        fireMouseSequence(el);\n");
        sb.append("      }\n");
        sb.append("      if (kind === 'p1') {\n");
        sb.append("        p1FirstSeen.delete(el);\n");
        sb.append("        arrowChainActive = false;\n");
        sb.append("        arrowChainAnchor = null;\n");
        sb.append("        menuDismissedForAnchor = null;\n");
        sb.append("      } else if (kind === 'arrow') {\n");
        sb.append("        menuAnchorRect = arrowRect || el.getBoundingClientRect();\n");
        sb.append("        menuOpenUntil = Date.now() + MENU_FOLLOWUP;\n");
        sb.append("        arrowChainActive = true;\n");
        sb.append("        arrowChainAnchor = anchor;\n");
        sb.append("        menuDismissedForAnchor = null;\n");
        sb.append("      } else if (kind === 'allow') {\n");
        sb.append("        lastFallbackAt = Date.now();\n");
        sb.append("      }\n");
        sb.append("    } catch (e) {}\n");
        sb.append("\n");
        sb.append("    trackTimeout(function () {\n");
        sb.append("      st.awaitingVerify = false;\n");
        sb.append("      if (st.gaveUp) return;\n");
        sb.append("      if (kind === 'p1' && st.clicks < P1_MAX_CLICKS && p1ClickSafe(el)) attemptP1(el);\n");
        sb.append("      if (kind === 'review' && st.clicks < REVIEW_MAX_CLICKS && isReviewEntry(el)) attemptReview(el);\n");
        sb.append("    }, VERIFY_DELAY);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function attemptP1(el) {\n");
        sb.append("    var st = stateOf(el);\n");
        sb.append("    if (!running || st.busy || st.awaitingVerify || st.gaveUp) return;\n");
        sb.append("    if (st.attempts >= MAX_ATTEMPTS || st.clicks >= P1_MAX_CLICKS) { st.gaveUp = true; return; }\n");
        sb.append("    if (!p1Eligible(el)) return;\n");
        sb.append("    if (!isPointerReachable(el)) {\n");
        sb.append("      if ((menuContext(el) || insidePanelSurface(el)) && st.scrollTries < 2) {\n");
        sb.append("        st.scrollTries += 1;\n");
        sb.append("        st.busy = true;\n");
        sb.append("        try { el.scrollIntoView({ block: 'nearest', inline: 'nearest' }); } catch (e) {}\n");
        sb.append("        trackTimeout(function () { st.busy = false; attemptP1(el); }, 350);\n");
        sb.append("      } else {\n");
        sb.append("        unreachableP1.set(el, Date.now() + 5000);\n");
        sb.append("      }\n");
        sb.append("      return;\n");
        sb.append("    }\n");
        sb.append("    st.busy = true;\n");
        sb.append("    st.attempts += 1;\n");
        sb.append("    try { el.focus({ preventScroll: true }); } catch (e) {}\n");
        sb.append("    dispatchHover(el);\n");
        sb.append("    trackTimeout(function () {\n");
        sb.append("      st.busy = false;\n");
        sb.append("      if (!p1ClickSafe(el)) return;\n");
        sb.append("      performClick(el, st, 'p1', null);\n");
        sb.append("    }, 90);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function attemptArrow(el, anchor) {\n");
        sb.append("    var st = stateOf(el);\n");
        sb.append("    if (!running || st.busy || st.awaitingVerify || st.gaveUp) return;\n");
        sb.append("    if (st.attempts >= MAX_ATTEMPTS || st.clicks >= ARROW_MAX_CLICKS) { st.gaveUp = true; return; }\n");
        sb.append("    if (!safeNow(el, 'arrow', anchor)) return;\n");
        sb.append("    st.busy = true;\n");
        sb.append("    st.attempts += 1;\n");
        sb.append("    trackTimeout(function () {\n");
        sb.append("      st.busy = false;\n");
        sb.append("      if (!safeNow(el, 'arrow', anchor)) return;\n");
        sb.append("      performClick(el, st, 'arrow', anchor);\n");
        sb.append("    }, 80);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function attemptReview(el) {\n");
        sb.append("    var st = stateOf(el);\n");
        sb.append("    if (!running || st.busy || st.awaitingVerify || st.gaveUp) return;\n");
        sb.append("    if (st.attempts >= MAX_ATTEMPTS || st.clicks >= REVIEW_MAX_CLICKS) { st.gaveUp = true; return; }\n");
        sb.append("    if (!isReviewEntry(el) || hasOpenApprovalSurface()) return;\n");
        sb.append("    st.busy = true;\n");
        sb.append("    st.attempts += 1;\n");
        sb.append("    trackTimeout(function () {\n");
        sb.append("      st.busy = false;\n");
        sb.append("      if (!isReviewEntry(el) || hasOpenApprovalSurface()) return;\n");
        sb.append("      performClick(el, st, 'review', null);\n");
        sb.append("    }, 80);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function attemptFallback(el) {\n");
        sb.append("    var st = stateOf(el);\n");
        sb.append("    if (!running || st.busy || st.awaitingVerify || st.gaveUp) return;\n");
        sb.append("    if (st.attempts >= MAX_ATTEMPTS || st.clicks >= ALLOW_MAX_CLICKS) { st.gaveUp = true; return; }\n");
        sb.append("    if (!safeNow(el, 'allow', null)) return;\n");
        sb.append("    st.busy = true;\n");
        sb.append("    st.attempts += 1;\n");
        sb.append("    try { el.focus({ preventScroll: true }); } catch (e) {}\n");
        sb.append("    dispatchHover(el);\n");
        sb.append("    trackTimeout(function () {\n");
        sb.append("      st.busy = false;\n");
        sb.append("      if (!safeNow(el, 'allow', null)) return;\n");
        sb.append("      performClick(el, st, 'allow', null);\n");
        sb.append("    }, 90);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function hasOpenMenuSurface() {\n");
        sb.append("    if (!document || !document.querySelectorAll) return false;\n");
        sb.append("    var menus = document.querySelectorAll('[role=\"menu\"], [role=\"listbox\"]');\n");
        sb.append("    for (var i = 0; i < menus.length; i++) {\n");
        sb.append("      if (isRendered(menus[i])) return true;\n");
        sb.append("    }\n");
        sb.append("    return false;\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function dismissOpenMenus() {\n");
        sb.append("    var win = (document && document.defaultView) || window;\n");
        sb.append("    var Ctor = win && win.KeyboardEvent;\n");
        sb.append("    if (typeof Ctor !== 'function') return;\n");
        sb.append("    var opts = { key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true, cancelable: true };\n");
        sb.append("    try {\n");
        sb.append("      var menus = document.querySelectorAll ? document.querySelectorAll('[role=\"menu\"], [role=\"listbox\"]') : [];\n");
        sb.append("      for (var i = 0; i < menus.length; i++) {\n");
        sb.append("        if (isRendered(menus[i])) menus[i].dispatchEvent(new Ctor('keydown', opts));\n");
        sb.append("      }\n");
        sb.append("      if (document.dispatchEvent) document.dispatchEvent(new Ctor('keydown', opts));\n");
        sb.append("    } catch (e) {}\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function isMuseTransportObj(v) {\n");
        sb.append("    return !!(v && typeof v === 'object' && typeof v.sendRequest === 'function' && (typeof v.isReady === 'boolean' || typeof v.ensureLiveConnection === 'function' || typeof v.waitForTransport === 'function') && v.gatewayUrl);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function findMuseTransport() {\n");
        sb.append("    try {\n");
        sb.append("      function getFiber(el) {\n");
        sb.append("        if (!el) return null;\n");
        sb.append("        var ks = Object.keys(el);\n");
        sb.append("        for (var i = 0; i < ks.length; i++) {\n");
        sb.append("          if (ks[i].indexOf('__reactFiber$') === 0 || ks[i].indexOf('__reactContainer$') === 0) return el[ks[i]];\n");
        sb.append("        }\n");
        sb.append("        return null;\n");
        sb.append("      }\n");
        sb.append("      var best = null;\n");
        sb.append("      function checkObj(v) {\n");
        sb.append("        if (!isMuseTransportObj(v)) return null;\n");
        sb.append("        if (v.isReady) return v;\n");
        sb.append("        if (!best) best = v;\n");
        sb.append("        return null;\n");
        sb.append("      }\n");
        sb.append("      function inspectFiber(cur) {\n");
        sb.append("        if (!cur) return null;\n");
        sb.append("        var p = cur.memoizedProps, r;\n");
        sb.append("        if (p) { r = checkObj(p.value) || checkObj(p); if (r) return r; }\n");
        sb.append("        if (cur.type && typeof cur.type === 'object') { r = checkObj(cur.type._currentValue); if (r) return r; }\n");
        sb.append("        var ms = cur.memoizedState, mhop = 0;\n");
        sb.append("        while (ms && mhop < 24) {\n");
        sb.append("          var v = ms.memoizedState;\n");
        sb.append("          if (v) { r = checkObj(v) || (v.current ? checkObj(v.current) : null); if (r) return r; }\n");
        sb.append("          ms = ms.next; mhop++;\n");
        sb.append("        }\n");
        sb.append("        return null;\n");
        sb.append("      }\n");
        sb.append("      var anchors = document.querySelectorAll('main,[role=\"main\"],textarea,[contenteditable=\"true\"],button,nav,a');\n");
        sb.append("      var roots = [];\n");
        sb.append("      for (var ai = 0; ai < anchors.length && ai < 8; ai++) {\n");
        sb.append("        var f = getFiber(anchors[ai]), hop = 0;\n");
        sb.append("        while (f && hop < 180) {\n");
        sb.append("          var hit = inspectFiber(f);\n");
        sb.append("          if (hit) return hit;\n");
        sb.append("          if (!f.return && roots.indexOf(f) < 0) roots.push(f);\n");
        sb.append("          f = f.return; hop++;\n");
        sb.append("        }\n");
        sb.append("      }\n");
        sb.append("      var q = roots.slice(), head = 0, seen = 0;\n");
        sb.append("      while (head < q.length && seen < 8000) {\n");
        sb.append("        var cur = q[head++]; seen++;\n");
        sb.append("        if (!cur) continue;\n");
        sb.append("        var hit2 = inspectFiber(cur);\n");
        sb.append("        if (hit2) return hit2;\n");
        sb.append("        if (cur.child) q.push(cur.child);\n");
        sb.append("        if (cur.sibling) q.push(cur.sibling);\n");
        sb.append("      }\n");
        sb.append("      return best;\n");
        sb.append("    } catch (e) { return null; }\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function invalidateMuseApprovalQueries() {\n");
        sb.append("    try {\n");
        sb.append("      function getFiber(el) {\n");
        sb.append("        if (!el) return null;\n");
        sb.append("        var ks = Object.keys(el);\n");
        sb.append("        for (var i = 0; i < ks.length; i++) {\n");
        sb.append("          if (ks[i].indexOf('__reactFiber$') === 0 || ks[i].indexOf('__reactContainer$') === 0) return el[ks[i]];\n");
        sb.append("        }\n");
        sb.append("        return null;\n");
        sb.append("      }\n");
        sb.append("      function isQC(v) { return !!(v && typeof v === 'object' && typeof v.invalidateQueries === 'function' && typeof v.getQueryCache === 'function'); }\n");
        sb.append("      var anchors = document.querySelectorAll('main,[role=\"main\"],button,nav,div');\n");
        sb.append("      for (var ai = 0; ai < anchors.length && ai < 8; ai++) {\n");
        sb.append("        var f = getFiber(anchors[ai]), hop = 0;\n");
        sb.append("        while (f && hop < 180) {\n");
        sb.append("          var p = f.memoizedProps;\n");
        sb.append("          var qc = (p && isQC(p.client)) ? p.client : ((p && isQC(p.value)) ? p.value : ((f.type && typeof f.type === 'object' && isQC(f.type._currentValue)) ? f.type._currentValue : null));\n");
        sb.append("          if (qc) { Promise.resolve(qc.invalidateQueries()).catch(function () {}); return; }\n");
        sb.append("          f = f.return; hop++;\n");
        sb.append("        }\n");
        sb.append("      }\n");
        sb.append("    } catch (e) {}\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append(APPROVAL_RPC);
        sb.append("  function scanPage() {\n");
        sb.append("    scanStyleCache = new Map();\n");
        sb.append("    scanRenderedCache = new Map();\n");
        sb.append("    try {\n");
        sb.append("      var candidates = allCandidates();\n");
        sb.append("      var p1 = findP1Targets(candidates);\n");
        sb.append("      if (p1.length) { attemptP1(p1[0]); return; }\n");
        sb.append("      if (hasPendingP1(candidates)) return;\n");
        sb.append("      if (Date.now() < menuOpenUntil) return;\n");
        sb.append("      if (arrowChainActive && arrowChainAnchor && menuDismissedForAnchor !== arrowChainAnchor && hasOpenMenuSurface()) {\n");
        sb.append("        menuDismissedForAnchor = arrowChainAnchor;\n");
        sb.append("        dismissOpenMenus();\n");
        sb.append("        return;\n");
        sb.append("      }\n");
        sb.append("\n");
        sb.append("      var anchors = findAllowAnchors(candidates);\n");
        sb.append("      if (arrowChainActive && arrowChainAnchor && anchors.indexOf(arrowChainAnchor) === -1) {\n");
        sb.append("        arrowChainActive = false;\n");
        sb.append("        arrowChainAnchor = null;\n");
        sb.append("      }\n");
        sb.append("      for (var i = 0; i < anchors.length; i++) {\n");
        sb.append("        if (menuContext(anchors[i])) continue;\n");
        sb.append("        if (arrowChainActive && anchors[i] === arrowChainAnchor) continue;\n");
        sb.append("        var found = findArrowFor(anchors[i]);\n");
        sb.append("        if (found) {\n");
        sb.append("          var ast = stateOf(found.node);\n");
        sb.append("          if (ast.gaveUp || ast.clicks >= ARROW_MAX_CLICKS) continue;\n");
        sb.append("          attemptArrow(found.node, anchors[i]);\n");
        sb.append("          return;\n");
        sb.append("        }\n");
        sb.append("      }\n");
        sb.append("\n");
        sb.append("      if (Date.now() - lastFallbackAt >= FALLBACK_COOLDOWN) {\n");
        sb.append("        var fbs = findFallbackTargets(candidates);\n");
        sb.append("        if (fbs.length) { attemptFallback(fbs[0]); return; }\n");
        sb.append("      }\n");
        sb.append("\n");
        sb.append("      if (!hasOpenApprovalSurface(candidates)) {\n");
        sb.append("        var reviews = findReviewTargets(candidates);\n");
        sb.append("        if (reviews.length) attemptReview(reviews[0]);\n");
        sb.append("      }\n");
        sb.append("    } finally {\n");
        sb.append("      scanStyleCache = null;\n");
        sb.append("      scanRenderedCache = null;\n");
        sb.append("    }\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function scanSoon() {\n");
        sb.append("    if (!running || debounceTimer || isHiddenBlocked()) return;\n");
        sb.append("    debounceTimer = setTimeout(function () {\n");
        sb.append("      debounceTimer = null;\n");
        sb.append("      if (running) scan();\n");
        sb.append("    }, DEBOUNCE_MS);\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function onMutations(records) {\n");
        sb.append("    if (!running || peersOnly || rpcAvailable || rpcJob || debounceTimer || isHiddenBlocked() || !records) return;\n");
        sb.append("    for (var i = 0; i < records.length; i++) {\n");
        sb.append("      var r = records[i];\n");
        sb.append("      if (!r) continue;\n");
        sb.append("      if (r.type === 'attributes') {\n");
        sb.append("        scanSoon();\n");
        sb.append("        return;\n");
        sb.append("      }\n");
        sb.append("      if (r.type === 'childList' && r.addedNodes && r.addedNodes.length) {\n");
        sb.append("        for (var j = 0; j < r.addedNodes.length; j++) {\n");
        sb.append("          if (r.addedNodes[j] && r.addedNodes[j].nodeType === 1) {\n");
        sb.append("            scanSoon();\n");
        sb.append("            return;\n");
        sb.append("          }\n");
        sb.append("        }\n");
        sb.append("      }\n");
        sb.append("    }\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function visibilityChanged() {\n");
        sb.append("    if (isHiddenBlocked()) rpcJob = null; else scan();\n");
        sb.append("  }\n");
        sb.append("  function start(bg, onlyPeers, driven, once, ext) {\n");
        sb.append("    if (window !== window.top || location.protocol !== 'https:' || !/(^|\\.)muse\\.ai$/i.test(location.hostname)) return;\n");
        sb.append("    var nextOneTime = !!driven || !!once;\n");
        sb.append("    var nextExt = !!ext && !onlyPeers;\n");
        sb.append("    if (running && allowBackground === !!bg && peersOnly === !!onlyPeers && nativeDriven === !!driven && oneTimeSites === nextOneTime && extendedActions === nextExt) return;\n");
        sb.append("    if (running) stop();\n");
        sb.append("    allowBackground = !!bg;\n");
        sb.append("    peersOnly = !!onlyPeers;\n");
        sb.append("    nativeDriven = !!driven;\n");
        sb.append("    oneTimeSites = nextOneTime;\n");
        sb.append("    extendedActions = nextExt;\n");
        sb.append("    running = true;\n");
        sb.append("    if (nativeDriven) { scan(); return; }\n");
        sb.append("    legacyPageAfter = Date.now() + FALLBACK_GRACE;\n");
        sb.append("    document.addEventListener('visibilitychange', visibilityChanged);\n");
        sb.append("    pollTimer = setInterval(scan, POLL_MS);\n");
        sb.append("    if (oneTimeSites) { scan(); return; }\n");
        sb.append("    try {\n");
        sb.append("      observer = new MutationObserver(onMutations);\n");
        sb.append("      observer.observe(document.documentElement, {\n");
        sb.append("        childList: true,\n");
        sb.append("        subtree: true,\n");
        sb.append("        attributes: true,\n");
        sb.append("        attributeFilter: ['disabled', 'aria-disabled', 'aria-hidden', 'hidden', 'inert']\n");
        sb.append("      });\n");
        sb.append("    } catch (e) {}\n");
        sb.append("    scan();\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  function stop() {\n");
        sb.append("    if (!running) return;\n");
        sb.append("    running = false;\n");
        sb.append("    nativeDriven = false;\n");
        sb.append("    allowBackground = false;\n");
        sb.append("    extendedActions = false;\n");
        sb.append("    arrowChainActive = false;\n");
        sb.append("    arrowChainAnchor = null;\n");
        sb.append("    menuDismissedForAnchor = null;\n");
        sb.append("    menuOpenUntil = 0;\n");
        sb.append("    rpcJob = null;\n");
        sb.append("    legacyTransport = null;\n");
        sb.append("    document.removeEventListener('visibilitychange', visibilityChanged);\n");
        sb.append("    lastRpcApprovalPollAt = 0;\n");
        sb.append("    lastTransportWakeAt = 0;\n");
        sb.append("    nodeState = new WeakMap();\n");
        sb.append("    if (observer) { try { observer.disconnect(); } catch (e) {} observer = null; }\n");
        sb.append("    if (pollTimer) { clearInterval(pollTimer); pollTimer = null; }\n");
        sb.append("    if (debounceTimer) { clearTimeout(debounceTimer); debounceTimer = null; }\n");
        sb.append("    pendingTimers.forEach(function (id) { clearTimeout(id); });\n");
        sb.append("    pendingTimers.clear();\n");
        sb.append("  }\n");
        sb.append("\n");
        sb.append("  window.__museAutoApprove = {\n");
        sb.append("    version: VERSION,\n");
        sb.append("    start: start,\n");
        sb.append("    stop: stop,\n");
        sb.append("    queueTarget: queueTarget,\n");
        sb.append("    pausedTarget: pausedTarget,\n");
        sb.append("    handoff: handoff,\n");
        sb.append("    stopIdleForNative: stopIdleForNative,\n");
        sb.append("    diagState: diagState,\n");
        sb.append("    restoreClaims: restoreClaims,\n");
        sb.append("    pulse: function () { if (running && nativeDriven) scan(); },\n");
        sb.append("    isObserving: function () { return !!observer; },\n");
        sb.append("    isRunning: function () { return running; },\n");
        sb.append("    mayHandle: function (item) { return running && !isHiddenBlocked() && !!pickDecision(item); },\n");
        sb.append("    isBackgroundEnabled: function () { return allowBackground; },\n");
        sb.append("    stats: function () { return { totalClicks: totalClicks, rpcApprovals: rpcApprovals, running: running, allowBackground: allowBackground, nativeDriven: nativeDriven, version: VERSION }; }\n");
        sb.append("  };\n");
        sb.append("})();\n");
        return sb.toString();
    }
}
