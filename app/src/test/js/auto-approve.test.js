'use strict';

// Run ./gradlew :app:compileDebugJavaWithJavac first. Only the transport and native notification sink are fake.
const assert = require('node:assert/strict');
const { execFileSync } = require('node:child_process');
const path = require('node:path');
const { test, before, after } = require('node:test');
const { chromium } = require('playwright-core');

const classes = path.resolve(__dirname, '../../../build/intermediates/javac/debug/compileDebugJavaWithJavac/classes');
let browser, start, notify, backgroundStart, backgroundPulse, approvalTarget, renewTarget, l3Foreground, handoff, museHandoff, l3Extended;
before(async () => {
  const scripts = execFileSync('jshell', ['--class-path', classes, '-'], {
    input: 'import com.seekstars.muselauncher.*;\n' +
      'System.out.print(AutoApproveHelper.buildStartScript(false));\n' +
      'System.out.print((char)12);\n' +
      'System.out.print(NotificationProbeHelper.buildStartScript());\n' +
      'System.out.print((char)12);\n' +
      'System.out.print(AutoApproveHelper.buildBackgroundScript());\n' +
      'System.out.print((char)12);\n' +
      'System.out.print(AutoApproveHelper.buildBackgroundPulseScript());\n' +
      'System.out.print((char)12);\n' +
      'System.out.print(AutoApproveHelper.buildApprovalTargetScript());\n' +
      'System.out.print((char)12);\n' +
      'System.out.print(AutoApproveHelper.buildReauthorizationTargetScript());\n' +
      'System.out.print((char)12);\n' +
      'System.out.print(AutoApproveHelper.buildSyncScript(3));\n' +
      'System.out.print((char)12);\n' +
      'System.out.print(AutoApproveHelper.buildHandoffScript());\n' +
      'System.out.print((char)12);\n' +
      'System.out.print(AutoApproveHelper.buildMuseHandoffScript());\n' +
      'System.out.print((char)12);\n' +
      'System.out.print(AutoApproveHelper.buildSyncScript(3, true));\n', encoding: 'utf8'
  });
  [start, notify, backgroundStart, backgroundPulse, approvalTarget, renewTarget, l3Foreground, handoff, museHandoff, l3Extended] = scripts.split('\f');
  assert.match(start, /egress.approval.decide/);
  assert.match(notify, /__museNotifyProbe/);
  assert.match(backgroundStart, /__museAutoApprove/);
  assert.match(backgroundPulse, /__museAutoApprove/);
  browser = await chromium.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome' });
});
after(async () => { await browser?.close(); });

function request(id, type = 'site_access', overrides = {}) {
  return { approval_id: id, status: 'pending', approval_type: type, decision_options: ['allow_once'], ...overrides };
}

async function open(t, rows, { hold = '', card = false, origin = 'https://muse.ai', peerOnly = false,
    withNotifications = false, legacy = false, field = 'pending_approvals', background = false, disconnected = false,
    foregroundL3 = false } = {}) {
  const page = await browser.newPage({ offline: true, serviceWorkers: 'block' });
  const errors = [];
  page.on('pageerror', e => errors.push(e.message));
  t.after(async () => { await page.close(); assert.deepEqual(errors, []); });
  const surface = '<section role="dialog" aria-label="Approval request">' +
    '<button>Always allow</button><button>Deny</button></section>';
  await page.route('**/*', r => r.fulfill({ contentType: 'text/html', body: '<main>' + (card ? surface : '') + '</main>' }));
  await page.goto(origin + '/');
  await page.clock.install({ time: new Date('2026-01-01T00:00:00Z') });
  await page.clock.pauseAt(new Date('2026-01-01T00:00:01Z'));
  await page.evaluate(({ rows, hold, legacy, field, background, disconnected }) => {
    const qa = window.qa = { rows, hold, field, calls: [], writes: [], events: [], scans: 0, clicks: 0, pending: [], wakes: [] };
    if (background) {
      Object.defineProperty(document, 'visibilityState', { configurable: true, value: 'hidden' });
      Object.defineProperty(document, 'hidden', { configurable: true, value: true });
      qa.intervals = qa.observers = 0;
      const interval = window.setInterval;
      window.setInterval = (...args) => { qa.intervals++; return interval(...args); };
      window.MutationObserver = class extends MutationObserver {
        constructor(fn) { super(fn); qa.observers++; }
      };
    }
    document.addEventListener('click', () => qa.clicks++);
    const query = document.querySelectorAll.bind(document);
    document.querySelectorAll = selector => {
      if (selector.includes('button') && !selector.startsWith('main,')) qa.scans++;
      return query(selector);
    };
    window.MuseNotify = { onNotifyEvent: json => qa.events.push(JSON.parse(json)) };
    qa.tr = {
      targetKey: 'account-A', gatewayUrl: 'offline', isReady: !disconnected,
      ensureLiveConnection() { qa.wakes.push(Date.now()); },
      sendRequest(method, params, options) {
        qa.calls.push({ method, params, options });
        const read = method === 'egress.approvals';
        if (!read) qa.writes.push(params);
        const result = read ? { [qa.field]: structuredClone(qa.rows), ...qa.envelope } : { ok: true };
        if (qa.hold === (read ? 'read' : 'write')) return new Promise(resolve => qa.pending.push(() => resolve(result)));
        if (qa.hold === 'throw' && read) throw new Error('temporarily offline');
        if (qa.hold === 'unsupported' && read) throw Object.assign(new Error(), { code: -32601 });
        if (qa.hold === 'failed' && !read) return Promise.resolve({ ok: false });
        return Promise.resolve(result);
      }
    };
    if (!legacy) document.querySelector('main').__reactFiber$test = { memoizedProps: { value: qa.tr } };
  }, { rows, hold, legacy, field, background, disconnected });
  if (peerOnly) {
    await page.addScriptTag({ content: start.slice(0, start.lastIndexOf('window.__museAutoApprove.start(')) });
    await page.evaluate(() => window.__museAutoApprove.start(true, true));
  } else await page.addScriptTag({ content: background ? backgroundStart : foregroundL3 ? l3Foreground : start });
  if (withNotifications) await page.addScriptTag({ content: notify });
  return page;
}

const writes = page => page.evaluate(() => qa.writes);

// Advance wall time without dispatching any JS timers, as in a throttled WebView.
async function pulse(page, elapsed = 5000) {
  const now = await page.evaluate(() => Date.now());
  await page.clock.setFixedTime(new Date(now + elapsed));
  await page.evaluate(backgroundPulse);
}

const reads = page => page.evaluate(() => qa.calls.filter(call => call.method === 'egress.approvals').length);

async function assertNoPageActivity(page) {
  assert.deepEqual(await page.evaluate(() => [qa.intervals, qa.scans, qa.clicks]), [0, 0, 0]);
  assert.equal(await page.evaluate(() => window.__museAutoApprove?.isObserving() ?? false), false);
}

test('L3 makes an immediate check, then only rate-limited native pulses query new requests once', async t => {
  const page = await open(t, [], { background: true, card: true });
  assert.equal(await reads(page), 1);
  await page.evaluate(row => { qa.rows = [row]; }, request('arrived'));
  await pulse(page, 1999);
  assert.equal(await reads(page), 1);
  assert.deepEqual(await writes(page), []);
  await pulse(page, 1);
  assert.equal(await reads(page), 2);
  await pulse(page, 0);
  await pulse(page);
  assert.equal(await reads(page), 3);
  assert.deepEqual((await writes(page)).map(w => w.approval_id), ['arrived']);
  await assertNoPageActivity(page);
});

for (const background of [false, true]) {
  test('L3 only allows a site once and keeps peer policy, background=' + background, async t => {
    const all = { decision_options: ['allow_always', 'allow_session', 'allow_once'] };
    const page = await open(t, [
      request('site', 'site_access', all),
      request('forever', 'browser_navigation', { decision_options: ['allow_always', 'allow_session'] }),
      request('disabled', 'site_access', { disabled: true }),
      request('input', 'site_access', { server_presentation: { requires_user_input: true } }),
      request('conflict', 'site_access', { ...all, server_presentation: { buttons: [{ kind: 'allow_always' }] } }),
      request('peer', 'peer_transfer', all)
    ], { background, foregroundL3: true, card: true });
    await page.clock.runFor(6000);
    await pulse(page);
    assert.deepEqual((await writes(page)).map(p => [p.approval_id, p.decision]),
      [['site', 'allow_once'], ['peer', 'allow_always']]);
    assert.equal(await page.evaluate(() => qa.clicks), 0);
  });
}

test('L3 foreground cannot use the legacy permanent button even without a transport', async t => {
  const page = await open(t, [], { legacy: true, foregroundL3: true, card: true });
  await page.clock.runFor(12000);
  assert.deepEqual(await page.evaluate(() => [qa.scans, qa.clicks]), [0, 0]);
});

test('changing between L2 and foreground L3 updates permission scope even on a retained page', async t => {
  const page = await open(t, [], { foregroundL3: true });
  const all = { decision_options: ['allow_always', 'allow_once'] };
  await page.evaluate(row => { qa.rows = [row]; }, request('l2', 'site_access', all));
  await page.evaluate(() => window.__museAutoApprove.start(true));
  await page.evaluate(row => { qa.rows = [row]; }, request('l3', 'site_access', all));
  await page.addScriptTag({ content: l3Foreground });
  assert.deepEqual((await writes(page)).map(p => p.decision), ['allow_always', 'allow_once']);
});

test('a retained L3 page stays stopped across late replies, visibility and pulses until explicitly restored', async t => {
  const page = await open(t, [request('first'), request('second')], { foregroundL3: true, hold: 'write' });
  assert.deepEqual(await page.evaluate(handoff), { target: 'account-A', ids: ['first'] });
  await page.evaluate(() => {
    qa.pending.shift()();
    document.dispatchEvent(new Event('visibilitychange'));
    document.body.appendChild(document.createElement('button'));
  });
  await page.clock.runFor(24000);
  await pulse(page);
  assert.equal(await reads(page), 1);
  assert.equal(await page.evaluate(() => window.__museAutoApprove.isRunning()), false);
  assert.deepEqual((await writes(page)).map(p => p.approval_id), ['first']);
  for (const id of ['second', 'third']) {
    await page.evaluate(row => {
      qa.hold = '';
      qa.rows.push(row);
      window.__museAutoApprove.restoreClaims('account-A', [row.approval_id]);
    }, request(id));
    await page.addScriptTag({ content: l3Foreground });
    await page.clock.runFor(3000);
    assert.deepEqual((await writes(page)).map(p => p.approval_id), ['first']);
    const saved = await page.evaluate(handoff);
    assert.deepEqual(saved.ids, id === 'second' ? ['first', 'second'] : ['first', 'second', 'third']);
  }
});

test('switching queue targets keeps each target’s unconfirmed attempts independent', async t => {
  const page = await open(t, [request('same')], { background: true });
  await page.evaluate(() => { qa.tr.targetKey = 'account-B'; });
  await pulse(page);
  await page.evaluate(() => { qa.tr.targetKey = 'account-A'; });
  await pulse(page);
  assert.deepEqual(await page.evaluate(() => qa.calls.filter(c => c.method === 'egress.approval.decide')
    .map(c => c.options.expectedTargetKey)), ['account-A', 'account-B']);
});

test('device binding only reads the live queue target and never takes ownership', async t => {
  const page = await open(t, [], { background: true, hold: 'read' });
  assert.equal(await page.evaluate(approvalTarget), null);
  await page.evaluate(() => qa.pending.shift()());
  assert.equal(await page.evaluate(approvalTarget), 'account-A');
  await page.evaluate(() => { qa.tr.isReady = false; });
  assert.equal(await page.evaluate(approvalTarget), null);
  await page.evaluate(() => { qa.tr.isReady = true; qa.tr.targetKey = 'account-B'; });
  assert.equal(await page.evaluate(approvalTarget), null);
  assert.equal(await reads(page), 1);
  assert.equal(await page.evaluate(() => window.__museAutoApprove.isRunning()), true);
  await assertNoPageActivity(page);
});

test('renewal checks a paused page without reading the queue or resuming decisions', async t => {
  const page = await open(t, [], { background: true });
  assert.equal(await page.evaluate(renewTarget), null);
  assert.deepEqual(await page.evaluate(handoff), { target: 'account-A', ids: [] });
  await page.evaluate(row => { qa.rows = [row]; }, request('after-denial'));
  assert.equal(await page.evaluate(renewTarget), 'account-A');
  assert.equal(await page.evaluate(approvalTarget), null);
  assert.equal(await page.evaluate(handoff), null);
  await page.evaluate(() => { qa.tr.isReady = false; });
  assert.equal(await page.evaluate(renewTarget), null);
  await page.evaluate(() => { qa.tr.isReady = true; qa.tr.targetKey = 'account-B'; });
  assert.equal(await page.evaluate(renewTarget), null);
  await pulse(page);
  assert.equal(await reads(page), 1);
  assert.deepEqual(await writes(page), []);
  assert.equal(await page.evaluate(() => window.__museAutoApprove.isRunning()), false);
  await assertNoPageActivity(page);
});

test('a fresh paused document can check its target without activating a writer', async t => {
  const page = await open(t, [], { background: true });
  await page.evaluate(row => {
    window.__museAutoApprove.stop();
    delete window.__museAutoApprove;
    qa.rows = [row];
    qa.calls.length = 0;
  }, request('must-not-run'));
  assert.equal(await page.evaluate(renewTarget), 'account-A');
  assert.equal(await page.evaluate(handoff), null);
  assert.equal(await page.evaluate(() => window.__museAutoApprove.isRunning()), false);
  assert.equal(await reads(page), 0);
  assert.deepEqual(await writes(page), []);
  await assertNoPageActivity(page);
});

test('handoff cancels page work atomically and exports even an unanswered write', async t => {
  const page = await open(t, [request('uncertain'), request('later')], { background: true, hold: 'write' });
  assert.deepEqual(await page.evaluate(() => window.__museAutoApprove.handoff()),
    { target: 'account-A', ids: ['uncertain'] });
  await page.evaluate(() => qa.pending.shift()());
  await pulse(page);
  assert.equal(await reads(page), 1);
  assert.deepEqual((await writes(page)).map(w => w.approval_id), ['uncertain']);
});

test('first partial queue preserves native claims across a second handoff', async t => {
  const page = await open(t, [], { background: true, hold: 'throw' });
  await page.evaluate(row => {
    window.__museAutoApprove.restoreClaims('account-A', ['held', 'missing']);
    qa.hold = '';
    qa.rows = [row];
    qa.envelope = { partial: true };
  }, request('held'));
  await pulse(page);
  assert.deepEqual(await writes(page), []);
  assert.deepEqual(await page.evaluate(() => window.__museAutoApprove.handoff()),
    { target: 'account-A', ids: ['held', 'missing'] });
});

test('handoff merges page and restored claims once and only for the current target', async t => {
  const page = await open(t, [request('page')], { background: true });
  await page.evaluate(() => {
    window.__museAutoApprove.restoreClaims('account-A', ['page', 'native']);
    qa.rows = [];
    qa.envelope = { has_more: true };
  });
  await pulse(page);
  assert.deepEqual(await page.evaluate(() => window.__museAutoApprove.handoff()),
    { target: 'account-A', ids: ['page', 'native'] });
  await page.evaluate(() => {
    qa.tr.targetKey = 'account-B';
    window.__museAutoApprove.start(true, false, true);
  });
  assert.deepEqual(await page.evaluate(() => window.__museAutoApprove.handoff()),
    { target: 'account-B', ids: [] });
});

test('only a complete queue can retire omitted page writes, including before any native restore', async t => {
  const page = await open(t, [request('old')], { background: true, hold: 'failed' });
  for (const envelope of [{ partial: true }, { truncated: true }, { has_more: true },
    { next_cursor: 'next' }, { next_cursor: 0 }, { complete: false }, { success: false }]) {
    await page.evaluate(envelope => { qa.envelope = envelope; qa.rows = []; }, envelope);
    await pulse(page);
    await page.evaluate(row => { qa.envelope = { complete: true }; qa.rows = [row]; }, request('old'));
    await pulse(page);
    assert.equal((await writes(page)).length, 1, JSON.stringify(envelope));
  }
  await page.evaluate(() => { qa.rows = []; });
  await pulse(page);
  await page.evaluate(row => { qa.rows = [row]; }, request('old'));
  await pulse(page);
  assert.deepEqual((await writes(page)).map(w => w.approval_id), ['old', 'old']);
});

test('malformed L3 snapshots cannot clear outstanding claims or cause repeat submissions', async t => {
  const page = await open(t, [request('held')], { background: true });
  for (const [rows, envelope] of [
    [[null], {}], [[request('wrong', 'site_access', { id: 'held' })], {}],
    [[request('other'), request('other')], {}], [[request('held', 'site_access', { status: 'unknown' })], {}],
    [[], { pending: [request('held')] }], [[], { complete: null }], [[], { partial: 0 }]
  ]) {
    await page.evaluate(({ rows, envelope }) => { qa.rows = rows; qa.envelope = envelope; }, { rows, envelope });
    await pulse(page);
    await page.evaluate(row => { qa.rows = [row]; qa.envelope = {}; }, request('held'));
    await pulse(page);
  }
  assert.deepEqual((await writes(page)).map(w => w.approval_id), ['held']);
});

test('after a partial queue, a complete queue retains only still-pending restored IDs', async t => {
  const page = await open(t, [], { background: true, hold: 'throw' });
  await page.evaluate(() => {
    window.__museAutoApprove.restoreClaims('account-A', ['held', 'gone']);
    qa.hold = '';
    qa.envelope = { truncated: true };
  });
  await pulse(page);
  await page.evaluate(rows => { qa.envelope = { complete: true }; qa.rows = rows; },
    [request('held'), request('new')]);
  await pulse(page);
  assert.deepEqual((await writes(page)).map(w => w.approval_id), ['new']);
  assert.deepEqual(await page.evaluate(() => window.__museAutoApprove.handoff()),
    { target: 'account-A', ids: ['held', 'new'] });
});

test('unconfirmed queue and changed target cannot relinquish page ownership', async t => {
  const page = await open(t, [], { background: true, hold: 'read' });
  assert.equal(await page.evaluate(() => window.__museAutoApprove.handoff()), null);
  await page.evaluate(() => qa.pending.shift()());
  await page.evaluate(() => { qa.tr.targetKey = 'account-B'; });
  assert.equal(await page.evaluate(() => window.__museAutoApprove.handoff()), null);
  assert.equal(await page.evaluate(() => window.__museAutoApprove.isRunning()), true);
});

test('returning page imports matching native claims before its first read and retires only missing IDs', async t => {
  const page = await open(t, [request('held'), request('other')], { background: true, hold: 'read' });
  await page.evaluate(() => {
    window.__museAutoApprove.restoreClaims('account-A', ['held']);
    qa.hold = '';
    qa.pending.shift()();
  });
  await pulse(page);
  assert.deepEqual((await writes(page)).map(w => w.approval_id), ['other']);
  await page.evaluate(() => { qa.rows = []; });
  await pulse(page);
  await page.evaluate(row => { qa.rows = [row]; }, request('held'));
  await pulse(page);
  assert.deepEqual((await writes(page)).map(w => w.approval_id), ['other', 'held']);
});

for (const variant of ['legacy', 'unsupported', 'throw']) {
  test('L3 never falls back to page controls on ' + variant, async t => {
    const page = await open(t, [request('pending')], {
      background: true, card: true, legacy: variant === 'legacy', hold: variant
    });
    await page.clock.runFor(6000);
    await pulse(page);
    await pulse(page);
    assert.deepEqual(await writes(page), []);
    await assertNoPageActivity(page);
  });
}

test('L3 limits wake-ups while offline and resumes after the connection recovers', async t => {
  const page = await open(t, [request('recovered')], { background: true, card: true, disconnected: true });
  await pulse(page);
  await pulse(page);
  await pulse(page, 4999);
  assert.equal(await page.evaluate(() => qa.wakes.length), 1);
  await pulse(page, 1);
  const wakes = await page.evaluate(() => qa.wakes);
  assert.equal(wakes.length, 2);
  assert.equal(wakes[1] - wakes[0], 15000);
  assert.equal(await reads(page), 0);
  assert.deepEqual(await writes(page), []);
  await page.evaluate(() => { qa.tr.isReady = true; });
  await pulse(page);
  assert.deepEqual((await writes(page)).map(w => w.approval_id), ['recovered']);
  await assertNoPageActivity(page);
});

test('a native pulse retires a hung L3 read even when the page timeout cannot run', async t => {
  const page = await open(t, [request('expired')], { background: true, card: true, hold: 'read' });
  await page.evaluate(row => { qa.rows = [row]; }, request('current'));
  await pulse(page);
  assert.equal(await reads(page), 1);
  await pulse(page);
  assert.equal(await reads(page), 2);
  // Resolve the expired read while its replacement is pending: it must not
  // write or clear the new job in its finally block.
  await page.evaluate(() => qa.pending.shift()());
  assert.deepEqual(await writes(page), []);
  await page.evaluate(() => qa.pending.shift()());
  assert.deepEqual((await writes(page)).map(w => w.approval_id), ['current']);
  await assertNoPageActivity(page);
});

for (const transition of ['stop', 'downgrade', 'foreground']) {
  test('late L3 pulses and outstanding replies are inert after ' + transition, async t => {
    const page = await open(t, [request('old')], { background: true, hold: 'read' });
    await page.evaluate(transition => {
      qa.rows = [];
      qa.hold = '';
      if (transition === 'stop') window.__museAutoApprove.stop();
      else if (transition === 'downgrade') window.__museAutoApprove.start(false);
      else {
        delete document.visibilityState;
        delete document.hidden;
        window.__museAutoApprove.start(true);
      }
    }, transition);
    const count = await reads(page);
    await page.evaluate(row => { qa.rows = [row]; qa.pending.shift()(); }, request('new'));
    await pulse(page);
    assert.equal(await reads(page), count);
    assert.deepEqual(await writes(page), []);
    if (transition === 'stop') {
      assert.equal(await page.evaluate(() => window.__museAutoApprove.isRunning()), false);
      await page.evaluate(() => { delete window.__museAutoApprove; });
      await pulse(page);
      assert.equal(await page.evaluate(() => !!window.__museAutoApprove), false);
      await assertNoPageActivity(page);
    } else if (transition === 'downgrade') {
      assert.equal(await page.evaluate(() => window.__museAutoApprove.isBackgroundEnabled()), false);
      await page.clock.runFor(3000);
      assert.equal(await reads(page), 1);
      assert.deepEqual(await writes(page), []);
    } else {
      assert.ok(await page.evaluate(() => qa.intervals > 0));
      await page.clock.runFor(3000);
      assert.deepEqual((await writes(page)).map(w => w.approval_id), ['new']);
    }
  });
}

test('no buttons: approve only advertised actions, bind decisions to the queried target and deduplicate', async t => {
  const page = await open(t, [
    request('site', 'browser_navigation', { decision_options: ['allow_once', 'allow_always'],
      server_presentation: { decision_buttons: [{ kind: 'allow_always', label: { kind: 'allow_always_scoped', scope: 'site' } }] } }),
    request('site'), request(42, 'peer_file', { decision_options: ['allow_session'] }),
    request('once', 'site_access', { decision_options: undefined, server_presentation: { buttons: [{ kind: 'allow_once' }] } })
  ]);
  await page.clock.runFor(12000);
  assert.deepEqual(await writes(page), [
    { approval_id: 'site', decision: 'allow_always', notification_channel: 'ui', always_scope: 'site', allow_always_scope: 'site' },
    { approval_id: 42, decision: 'allow_session', notification_channel: 'ui' },
    { approval_id: 'once', decision: 'allow_once', notification_channel: 'ui' }
  ]);
  const calls = await page.evaluate(() => qa.calls);
  assert.ok(calls.every(c => c.options.expectedTargetKey === 'account-A'));
  assert.equal(calls.filter(c => c.method === 'egress.approval.decide').length, 3);
  assert.equal(await page.evaluate(() => qa.scans), 0);
});

test('no DOM fallback for history, unknown kinds, missing decisions, sensitive requests or an empty queue', async t => {
  const page = await open(t, [
    request('done', 'site_access', { status: 'approved' }), request('maybe', 'site_access', { status: undefined }),
    request('done2', 'peer_file', { decided_at: 1 }), request('missing', 'site_access', { decision_options: undefined }),
    request('deny', 'peer_file', { decision_options: ['deny'] }), request('unknown', 'unrecognized'),
    request('checkout', 'site_access', { browser_checkout_approval: {} }),
    request('conflict', 'site_access', { server_presentation: { actions: [{ kind: 'allow_always' }] } }),
    request('pay', 'peer_transfer', { reason: 'Payment required' }),
    request('blocked', 'browser_navigation', { server_presentation: { buttons: [{ kind: 'allow_once', disabled: true }] } }),
    request('input', 'peer_file', { requires_user_input: true }), request('cred', 'browser_credential_selection')
  ], { field: 'items', card: true });
  await page.clock.runFor(4000);
  await page.evaluate(() => { qa.rows = []; });
  await page.clock.runFor(6000);
  assert.deepEqual(await writes(page), []);
  assert.deepEqual(await page.evaluate(() => [qa.scans, qa.clicks]), [0, 0]);
});

test('a peer-only background policy cannot act on an ordinary site request', async t => {
  const page = await open(t, [request('ordinary'), request('pair', 'peer_connection')], { peerOnly: true, card: true });
  await page.clock.runFor(4000);
  assert.deepEqual((await writes(page)).map(p => p.approval_id), ['pair']);
  assert.equal(await page.evaluate(() => qa.clicks), 0);
});

for (const change of ['restart', 'target', 'hidden', 'replacement']) {
  test('discard outstanding queue on ' + change, async t => {
    const page = await open(t, [request('late')], { hold: 'read', card: true });
    await page.evaluate(change => {
      if (change === 'restart') {
        window.__museAutoApprove.stop();
        qa.rows = [];
        window.__museAutoApprove.start(false);
      } else if (change === 'target') qa.tr.targetKey = 'account-B';
      else if (change === 'replacement') document.querySelector('main').__reactFiber$test.memoizedProps.value = { ...qa.tr };
      else {
        Object.defineProperty(document, 'visibilityState', { value: 'hidden' });
        document.dispatchEvent(new Event('visibilitychange'));
      }
      qa.pending.shift()();
    }, change);
    await page.clock.runFor(500);
    assert.deepEqual(await writes(page), []);
    assert.equal(await page.evaluate(() => qa.clicks), 0);
  });
}

test('read failure and timeout recover on the next query without click fallback or a late write', async t => {
  const page = await open(t, [request('old')], { hold: 'throw', card: true });
  await page.evaluate(() => { qa.hold = 'read'; });
  await page.clock.runFor(2200);
  await page.evaluate(() => { qa.hold = ''; qa.rows = [ { ...qa.rows[0], approval_id: 'new' } ]; });
  await page.clock.runFor(12000);
  await page.evaluate(() => qa.pending.shift()());
  assert.deepEqual((await writes(page)).map(w => w.approval_id), ['new']);
  assert.equal(await page.evaluate(() => qa.clicks), 0);
});

test('a write timeout never changes the decision, duplicates it or clicks the page', async t => {
  const page = await open(t, [request('waiting', 'peer_media', { decision_options: ['allow_always', 'allow_once'] })],
    { hold: 'write', card: true });
  await page.clock.runFor(24000);
  assert.ok(await page.evaluate(() => qa.calls.filter(c => c.method === 'egress.approvals').length > 1));
  await page.evaluate(() => qa.pending.shift()());
  assert.deepEqual((await writes(page)).map(w => w.decision), ['allow_always']);
  assert.deepEqual(await page.evaluate(() => [qa.clicks, window.__museAutoApprove.stats().rpcApprovals]), [0, 0]);
});

test('stopping while deciding cancels the rest of the batch', async t => {
  const page = await open(t, [request('first'), request('second')], { hold: 'write' });
  await page.evaluate(() => { window.__museAutoApprove.stop(); qa.pending.shift()(); });
  await page.clock.runFor(6000);
  assert.deepEqual((await writes(page)).map(w => w.approval_id), ['first']);
});

test('manual requests notify immediately and failed writes notify if still pending next poll', async t => {
  const page = await open(t, [], { withNotifications: true, hold: 'failed' });
  await page.evaluate(rows => { qa.rows = rows; }, [request('manual', 'unrecognized', { title: 'Manual' }),
    request('auto', 'peer_file', { title: 'Needs help' })]);
  await page.clock.runFor(12500);
  assert.deepEqual(await page.evaluate(() => qa.events.map(e => e.title)), ['Manual']);
  await page.clock.runFor(24500);
  assert.deepEqual(await page.evaluate(() => qa.events.map(e => e.title)), ['Manual', 'Needs help']);
  assert.equal((await writes(page)).length, 1);
});

test('a legacy page can scan controls, but stops as soon as a transport appears', async t => {
  const page = await open(t, [], { legacy: true, card: true });
  await page.clock.runFor(2400);
  assert.deepEqual(await page.evaluate(() => [qa.scans, qa.clicks]), [0, 0]);
  await page.clock.runFor(1600);
  assert.ok(await page.evaluate(() => qa.scans > 0));
  await page.evaluate(() => { document.querySelector('main').__reactFiber$test = { memoizedProps: { value: qa.tr } }; });
  await page.clock.runFor(8000);
  assert.ok(await page.evaluate(() => qa.calls.length > 0));
  assert.equal(await page.evaluate(() => qa.clicks), 0);
});

test('a slow transport and a later disconnect cannot trigger page approvals', async t => {
  const page = await open(t, [request('late')], { legacy: true, card: true, hold: 'throw' });
  await page.clock.runFor(2100);
  await page.evaluate(() => { document.querySelector('main').__reactFiber$test = { memoizedProps: { value: qa.tr } }; });
  await page.clock.runFor(2100);
  await page.evaluate(() => { delete document.querySelector('main').__reactFiber$test; });
  await page.clock.runFor(7000);
  assert.deepEqual(await page.evaluate(() => [qa.scans, qa.clicks, qa.calls.length]), [0, 0, 1]);
});

test('only an explicit unsupported method restores button compatibility on a connected legacy page', async t => {
  const page = await open(t, [request('legacy')], { card: true, hold: 'unsupported' });
  await page.clock.runFor(4000);
  assert.ok(await page.evaluate(() => qa.scans > 0));
  assert.deepEqual(await writes(page), []);
});

test('never starts outside a Muse page', async t => {
  const page = await open(t, [request('ordinary')], { origin: 'https://other.invalid', card: true });
  await page.clock.runFor(6000);
  assert.deepEqual(await page.evaluate(() => [qa.calls, qa.clicks]), [[], 0]);
  assert.equal(await page.evaluate(museHandoff), null);
});

test('buildMuseHandoffScript stops an idle L3 page without transport even after restoreClaims', async t => {
  const page = await open(t, [], { legacy: true, foregroundL3: true });
  await page.evaluate(() => window.__museAutoApprove.restoreClaims('account-A', ['prior-native-id']));
  assert.equal(await page.evaluate(() => window.__museAutoApprove.isRunning()), true);
  assert.equal(await page.evaluate(handoff), null);
  assert.deepEqual(await page.evaluate(museHandoff), { idleStopped: true });
  assert.equal(await page.evaluate(() => window.__museAutoApprove.isRunning()), false);
});

test('buildMuseHandoffScript refuses idle takeover while an RPC job is in flight and uses strict handoff once ready', async t => {
  const page = await open(t, [request('in-flight')], { foregroundL3: true, hold: 'read' });
  assert.equal(await page.evaluate(museHandoff), null);
  assert.equal(await page.evaluate(() => window.__museAutoApprove.isRunning()), true);
  await page.evaluate(() => { qa.hold = ''; qa.pending.shift()(); });
  await page.clock.runFor(50);
  assert.deepEqual(await page.evaluate(museHandoff), { target: 'account-A', ids: ['in-flight'] });
  assert.equal(await page.evaluate(() => window.__museAutoApprove.isRunning()), false);
});

test('extended auto-approve approves non-interactive media/shell/credential with allow_once while blocking payments and input', async t => {
  const rows = [
    { approval_id: 'media-1', status: 'pending', outgoing_media_approval: true,
      payload: { type: 'outgoing_media', media_payload: { destination: 'bilibili.com' } },
      decision_options: ['allow_always', 'allow_once', 'deny'] },
    { approval_id: 'cmd-1', status: 'pending',
      payload: { type: 'command', command_payload: { command: 'ffmpeg -i a.mp4 b.mp4' } },
      decision_options: ['allow_once', 'deny'] },
    { approval_id: 'cred-1', status: 'pending', requires_vault_preapproval: true,
      payload: { type: 'vault_preapproval' }, title: 'Use saved credential for Bilibili',
      decision_options: ['allow_once', 'deny'] },
    { approval_id: 'pay-1', status: 'pending', browser_checkout_approval: true,
      payload: { type: 'checkout' }, decision_options: ['allow_once', 'deny'] },
    { approval_id: 'rm-1', status: 'pending',
      payload: { type: 'command', command_payload: { command: 'rm -rf /workspace' } },
      decision_options: ['allow_once', 'deny'] },
    { approval_id: 'input-1', status: 'pending', requires_user_input: true,
      payload: { type: 'credential_selection' }, decision_options: ['allow_once', 'deny'] }
  ];
  // Strict mode ignores all 6.
  const strictPage = await open(t, rows, { foregroundL3: true });
  await strictPage.clock.runFor(4000);
  assert.deepEqual(await writes(strictPage), []);

  // Extended mode approves media-1, cmd-1, cred-1 using allow_once ONLY, and blocks pay-1, rm-1, input-1.
  const extPage = await open(t, rows, { foregroundL3: true });
  await extPage.addScriptTag({ content: l3Extended });
  await extPage.clock.runFor(4000);
  const w = await writes(extPage);
  assert.deepEqual(w.map(p => [p.approval_id, p.decision]), [
    ['media-1', 'allow_once'],
    ['cmd-1', 'allow_once'],
    ['cred-1', 'allow_once']
  ]);

  // Even in L2 (non-L3), a site_access carrying vault_preapproval must stay allow_once (never allow_always).
  const l2Page = await open(t, [{
    approval_id: 'site-vault-1', status: 'pending', approval_type: 'site_access',
    requires_vault_preapproval: true,
    decision_options: ['allow_always', 'allow_once', 'deny']
  }]);
  await l2Page.evaluate(() => window.__museAutoApprove.start(true, false, false, false, true));
  await l2Page.clock.runFor(4000);
  assert.deepEqual((await writes(l2Page)).map(p => [p.approval_id, p.decision]), [
    ['site-vault-1', 'allow_once']
  ]);
});
