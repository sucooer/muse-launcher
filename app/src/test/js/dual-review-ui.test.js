#!/usr/bin/env node
'use strict';

// node --test app/src/test/js/dual-review-ui.test.js (requires playwright-core and Chrome)
// DUAL_REVIEW_DIR may point at extracted APK assets; MUSE_HOST_SHIM may point at the native JS shim.
const assert = require('node:assert/strict');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const { test, before, after } = require('node:test');
const { chromium } = require('playwright-core');

const assets = process.env.DUAL_REVIEW_DIR || path.resolve(__dirname, '../../main/assets/dual-review');
const url = pathToFileURL(path.resolve(assets, 'index.html')).href;
const accounts = [
  { id: 11, name: 'QA Muse A', logged: true, isCurrent: true },
  { id: 22, name: 'QA Muse B', logged: true }
];
let browser;
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome' });
});
after(async () => { await browser?.close(); });

// Fake the Android boundary, not the session controller or page event handlers.
function nativeBridge({ users, language, darkTheme }) {
  const state = window.qa = {
    users, calls: [], cancelled: [], favorites: [], exports: [], closes: [], peeks: [],
    context: { platform: 'android', language, darkTheme }
  };
  window.__MuseHostNative = {
    getContextJson: () => JSON.stringify(state.context),
    listTextChannelAccountsJson: () => JSON.stringify(state.users),
    warmUpTextChannel: ids => JSON.stringify({ ok: true, count: JSON.parse(ids).length }),
    sendTurnToAccount: (requestId, accountId, prompt, newChat) => {
      state.calls.push({ requestId, accountId, prompt, newChat });
    },
    cancelTextChannelRequest: id => state.cancelled.push(id),
    closePlugin: () => state.closes.push(JSON.parse(sessionStorage.getItem('dual_review_history_v1') || '[]')),
    peekAccountChat: id => state.peeks.push(id),
    releaseTextChannel() {},
    storageGet: key => sessionStorage.getItem(key),
    storageSet: (key, value) => { sessionStorage.setItem(key, value); return true; },
    storageRemove: key => { sessionStorage.removeItem(key); return true; }
  };
  window.MuseReviewActions = {
    favorite: (text, accountId) => state.favorites.push({ text, accountId }),
    exportMarkdown: markdown => state.exports.push(markdown)
  };
}

// Standalone fallback with the same request IDs, cumulative chunks and cancellation as host.js.
function fallbackShim() {
  const native = window.__MuseHostNative;
  const requests = new Map();
  const listeners = new Map();
  window.__MuseHostReceive = raw => {
    const msg = JSON.parse(raw);
    if (msg.event === 'contextChanged') {
      for (const fn of listeners.get(msg.event) || []) fn(msg.context);
      return;
    }
    const pending = requests.get(msg.requestId);
    if (!pending) return;
    if (msg.event === 'fuelDelta') return pending.onChunk?.(msg.text);
    requests.delete(msg.requestId);
    if (msg.event === 'fuelError') pending.reject(Object.assign(new Error(msg.message), { code: msg.code }));
    else if (msg.event === 'fuelDone') pending.resolve({ text: msg.text, accountId: msg.accountId });
  };
  window.MusePluginHost = {
    platform: 'android', bridgeVersion: 1,
    getContext: () => JSON.parse(native.getContextJson()),
    close: native.closePlugin,
    on(event, fn) {
      if (!listeners.has(event)) listeners.set(event, []);
      listeners.get(event).push(fn);
    },
    storage: { get: native.storageGet, set: native.storageSet, remove: native.storageRemove },
    textChannel: {
      isSupported: () => true,
      listAccounts: () => JSON.parse(native.listTextChannelAccountsJson()),
      peek: native.peekAccountChat,
      warmUp: async ids => JSON.parse(native.warmUpTextChannel(JSON.stringify(ids))),
      send(accountId, prompt, opts = {}) {
        const id = 'qa_' + window.qa.calls.length;
        const result = new Promise((resolve, reject) => requests.set(id, { resolve, reject, onChunk: opts.onChunk }));
        result.requestId = id;
        native.sendTurnToAccount(id, accountId, prompt, !!opts.newChat);
        return result;
      },
      cancel(requestId) {
        native.cancelTextChannelRequest(requestId);
        window.__MuseHostReceive(JSON.stringify({ event: 'fuelError', code: 'CANCELLED', requestId }));
      },
      release() {}
    }
  };
  window.dispatchEvent(new CustomEvent('muse-plugin-host-ready', { detail: window.qa.context }));
}

async function inject(page) {
  // Android injects the JS host after onPageFinished. Do not inject on about:blank.
  assert.equal(await page.evaluate(() => !!window.MusePluginHost), false);
  if (process.env.MUSE_HOST_SHIM) await page.addScriptTag({ path: path.resolve(process.env.MUSE_HOST_SHIM) });
  else await page.evaluate(fallbackShim);
  await page.waitForFunction(() => document.querySelector('#btnModeCompare')?.textContent.trim()
    && (document.querySelector('#selectA option') || document.querySelector('#capBannerText')?.textContent.trim()));
  assert.equal(await page.locator('#btnLang, #uiTitle, .modal-backdrop:not(.hidden)').count(), 0);
  assert.equal(await page.locator('.modal-backdrop:visible').count(), 0);
}

async function open(t, { users = accounts, width = 960, language = 'zh', darkTheme = false } = {}) {
  const context = await browser.newContext({ viewport: { width, height: 800 }, offline: true });
  const errors = [];
  t.after(async () => {
    await context.close();
    assert.deepEqual(errors, [], 'Uncaught exceptions: ' + errors.join('\n'));
  });
  const page = await context.newPage();
  page.setDefaultTimeout(4000);
  page.on('pageerror', err => errors.push(err.stack || err.message));
  await page.addInitScript(nativeBridge, { users, language, darkTheme });
  await page.goto(url, { waitUntil: 'load' });
  await inject(page);
  return page;
}

async function calls(page, count) {
  await page.waitForFunction(n => window.qa.calls.length >= n, count);
  const entries = await page.evaluate(() => window.qa.calls);
  assert.equal(entries.length, count, 'Unexpected request count');
  return entries;
}

async function emit(page, { requestId, accountId }, event, text = '') {
  const msg = { event, requestId, accountId, text, code: 'TIMEOUT', message: 'QA timeout' };
  await page.evaluate(data => window.__MuseHostReceive(JSON.stringify(data)), msg);
}

async function compare(page, prompt) {
  await page.fill('#promptInput', prompt);
  await page.click('#btnPrimaryRun');
  const pair = (await calls(page, 2)).sort((a, b) => a.accountId - b.accountId);
  assert.deepEqual(pair.map(c => c.accountId), [11, 22]);
  assert.notEqual(pair[0].requestId, pair[1].requestId);
  assert.ok(pair.every(c => c.prompt === prompt && c.newChat));
  return pair;
}

async function fits(page) {
  const size = await page.evaluate(() => ({ viewport: document.documentElement.clientWidth,
    content: Math.max(document.documentElement.scrollWidth, document.body.scrollWidth) }));
  assert.ok(size.content <= size.viewport + 1, 'Horizontal overflow: ' + JSON.stringify(size));
}

for (const users of [[], accounts.slice(0, 1), [accounts[0], { ...accounts[1], logged: false }]]) {
  test('compare unavailable for ' + users.length + ' accounts with ' + users.filter(a => a.logged).length + ' signed in', async t => {
    const page = await open(t, { users });
    await page.fill('#promptInput', 'QA unavailable');
    assert.ok(await page.isVisible('#capBanner'));
    assert.ok(await page.isDisabled('#btnPrimaryRun'));
    await page.click('#btnModeReview');
    assert.ok(await page.isDisabled('#btnPrimaryRun'));
    assert.deepEqual(await calls(page, 0), []);
  });
}

test('streams independent answers; only a non-empty final is saved; previews and exports Markdown', async t => {
  const page = await open(t);
  const [a, b] = await compare(page, 'QA compare prompt');
  await emit(page, b, 'fuelDelta', 'B partial');
  await emit(page, a, 'fuelDelta', 'A partial');
  assert.match(await page.textContent('#bodyA'), /A partial/);
  assert.match(await page.textContent('#bodyB'), /B partial/);
  assert.ok(await page.isDisabled('#btnPickA'));
  assert.ok(await page.isDisabled('#btnUseB'));
  assert.ok(await page.isDisabled('#btnMergeAB'));
  assert.ok(await page.isDisabled('#btnModeReview'));
  assert.ok(await page.isDisabled('#btnHistory'));
  assert.ok(await page.isDisabled('#selectA'));
  assert.ok(await page.isDisabled('#presetRow button'));
  assert.ok(!await page.isEditable('#promptInput'));
  await emit(page, a, 'fuelDone', 'A result');
  await emit(page, b, 'fuelDone', 'B result');
  assert.ok(await page.isEditable('#promptInput'));
  assert.ok(!await page.isVisible('#btnRetryA'));
  assert.ok(!await page.isVisible('#btnStopB'));
  assert.ok(await page.isDisabled('#btnFavorite'));
  const save = async (selector, accountId, expected) => {
    await page.click(selector);
    const text = await page.inputValue('#finalDraftInput');
    for (const part of expected) assert.ok(text.includes(part));
    await page.click('#btnFavorite');
    assert.deepEqual(await page.evaluate(() => window.qa.favorites.at(-1)), { text, accountId });
  };
  await save('#btnUseA', 11, ['A result']);
  await save('#btnUseB', 22, ['B result']);
  await save('#btnMergeAB', 0, ['A result', 'B result']);
  await page.fill('#finalDraftInput', '   ');
  assert.ok(await page.isDisabled('#btnFavorite'));
  await page.fill('#finalDraftInput', 'QA authored final');
  await page.click('#btnFavorite');
  assert.deepEqual(await page.evaluate(() => window.qa.favorites[3]), { text: 'QA authored final', accountId: 0 });
  await page.click('#btnPreviewMd');
  const preview = await page.inputValue('#mdModalText');
  await page.click('#btnCloseMdModal');
  await page.click('#btnDownloadMd');
  const exported = await page.evaluate(() => window.qa.exports);
  assert.equal(exported.length, 1);
  for (const text of ['QA compare prompt', 'A result', 'B result', 'QA authored final']) {
    assert.ok(preview.includes(text) && exported[0].includes(text), 'Missing Markdown section: ' + text);
  }
});

test('stop one side and cancel the rest; ignore stale completions', async t => {
  const page = await open(t);
  const [a, b] = await compare(page, 'Cancel me');
  await page.click('#btnStopA');
  assert.ok(await page.isDisabled('#btnRetryA'));
  assert.deepEqual(await page.evaluate(() => window.qa.cancelled), [a.requestId]);
  await emit(page, b, 'fuelDelta', 'Still running');
  assert.match(await page.textContent('#bodyB'), /Still running/);
  await page.click('#btnCancelAll');
  assert.ok(await page.isEnabled('#btnRetryA'));
  assert.deepEqual(await page.evaluate(() => window.qa.cancelled), [a.requestId, b.requestId]);
  for (const call of [a, b]) await emit(page, call, 'fuelDone', 'Too late');
  assert.doesNotMatch(await page.textContent('#resultsGrid'), /Too late/);
  assert.equal(await page.locator('#btnStopA:visible, #btnStopB:visible, #btnCancelAll:visible').count(), 0);
});

test('review only selected text, retry B alone and restore the final from persisted history', async t => {
  const page = await open(t, { width: 360 });
  await page.click('#btnModeReview');
  await page.fill('#promptInput', 'QA private brief');
  await page.click('#btnPrimaryRun');
  const [a] = await calls(page, 1);
  assert.equal(a.accountId, 11);
  await emit(page, a, 'fuelDone', 'First paragraph.\n\nSecond paragraph.');
  const blocks = page.locator('#paneA #reviewSelectorCard .block-item input[type=checkbox]');
  await blocks.first().waitFor();
  assert.equal(await page.getByText('First paragraph.', { exact: true }).count(), 1);
  assert.match(await page.textContent('#txtIncludePrompt'), /附带原问题/);
  assert.ok(await page.isDisabled('#btnRetryB'));
  assert.deepEqual(await blocks.evaluateAll(items => items.map(el => el.checked)), [false, false]);
  assert.ok(await page.isDisabled('#btnSendToB'));
  await blocks.first().click();
  await page.locator('#chkIncludePrompt').uncheck();
  await page.fill('#reviewFocusInput', 'QA focus');
  await fits(page);
  await page.click('#btnSendToB');
  const [, b] = await calls(page, 2);
  assert.equal(b.accountId, 22);
  assert.match(b.prompt, /First paragraph/);
  assert.match(b.prompt, /QA focus/);
  assert.doesNotMatch(b.prompt, /Second paragraph|QA private brief/);
  await emit(page, b, 'fuelError');
  await page.click('#tabMobileA');
  await page.click('#btnSelectNone');
  assert.ok(await page.isDisabled('#btnRetryB'));
  assert.ok(await page.isDisabled('#btnSendToB'));
  await blocks.first().click();
  await page.click('#tabMobileB');
  await page.click('#btnRetryB');
  const [, , retry] = await calls(page, 3);
  assert.equal(retry.accountId, b.accountId);
  assert.equal(retry.prompt, b.prompt);
  assert.notEqual(retry.requestId, b.requestId);
  await emit(page, retry, 'fuelDone', 'B reviewed');
  await page.click('#btnPickB');
  assert.ok(await page.isVisible('#paneFinal'));
  assert.equal(await page.getAttribute('#tabMobileFinal', 'aria-pressed'), 'true');
  assert.equal(await page.inputValue('#finalDraftInput'), 'B reviewed');
  await page.waitForFunction(() => JSON.parse(sessionStorage.getItem('dual_review_history_v1') || '[]')
    .some(row => row.finalText === 'B reviewed'));
  await page.reload();
  await inject(page);
  await page.click('#btnHistory');
  await page.locator('.history-main').filter({ hasText: 'QA private brief' }).first().click();
  await page.locator('#historyModal').waitFor({ state: 'hidden' });
  assert.ok(await page.isVisible('#paneA'));
  assert.equal(await page.inputValue('#promptInput'), 'QA private brief');
  assert.match(await page.textContent('#paneA'), /Second paragraph/);
  assert.match(await page.textContent('#bodyB'), /B reviewed/);
  assert.equal(await page.inputValue('#finalDraftInput'), 'B reviewed');
  assert.deepEqual(await calls(page, 0), []);
});

test('history never substitutes a replacement account, even after refresh', async t => {
  const page = await open(t, { width: 360 });
  const [a, b] = await compare(page, 'Restore this record');
  await emit(page, a, 'fuelDone', 'Keep my answer');
  await emit(page, b, 'fuelError');
  await page.click('#tabMobileB');
  await page.reload();
  await inject(page);
  await page.evaluate(() => { window.qa.users[1] = { id: 33, name: 'Replacement', logged: true }; });
  await page.click('#btnHistory');
  await page.click('.history-main');
  assert.equal(await page.inputValue('#selectB'), '0');
  assert.equal(await page.textContent('#headNameB'), accounts[1].name);
  assert.match(await page.innerText('#paneA'), /Keep my answer/);
  assert.ok(await page.isVisible('#errBanner'));
  await page.click('#btnRefreshAccounts');
  assert.equal(await page.inputValue('#selectB'), '0');
  await page.click('#tabMobileB');
  for (const id of ['btnPrimaryRun', 'btnRetryB', 'btnPeekB']) assert.ok(await page.isDisabled('#' + id));
  await page.selectOption('#selectB', '11');
  assert.ok(await page.isDisabled('#btnPrimaryRun'));
  await page.selectOption('#selectB', '33');
  assert.ok(await page.isEnabled('#btnPrimaryRun'));
  assert.ok(!await page.isVisible('#mobileTabs'));
  assert.deepEqual(await calls(page, 0), []);
});

test('manual draft is local; Android Back dismisses a sheet and close flushes the latest final', async t => {
  const page = await open(t, { width: 320, language: 'en', darkTheme: true });
  await page.click('#btnModeReview');
  await page.click('#btnPasteDraft');
  assert.ok(await page.isDisabled('#btnApplyManualDraft'));
  await page.fill('#manualDraftInput', '   ');
  assert.ok(await page.isDisabled('#btnApplyManualDraft'));
  await page.fill('#manualDraftInput', 'Local content');
  await page.click('#btnApplyManualDraft');
  assert.ok(!await page.isVisible('#btnPeekA'));
  assert.match(await page.textContent('#txtIncludePrompt'), /Include original prompt/);
  await page.click('#btnPickA');
  await page.click('#btnFavorite');
  assert.deepEqual(await page.evaluate(() => window.qa.favorites), [{ text: 'Local content', accountId: 0 }]);
  assert.ok(!await page.isVisible('#toast'));
  await page.click('#btnPreviewMd');
  assert.match(await page.inputValue('#mdModalText'), /Pasted draft/);
  assert.equal(await page.evaluate(() => window.museReviewClose(true)), true);
  assert.ok(!await page.isVisible('#mdModal'));
  assert.equal(await page.evaluate(() => window.qa.closes.length), 0);
  await page.evaluate(() => {
    const editor = document.getElementById('finalDraftInput');
    editor.value = 'Last keystroke';
    editor.dispatchEvent(new Event('input'));
    window.museReviewClose(false);
  });
  await page.waitForFunction(() => window.qa.closes.length === 1);
  assert.equal(await page.evaluate(() => window.qa.closes[0][0].finalText), 'Last keystroke');
  assert.deepEqual(await calls(page, 0), []);
});

test('history can delete a single record and requires confirmation to clear the rest', async t => {
  const page = await open(t, { width: 320 });
  for (const title of ['first', 'second']) {
    const n = await page.evaluate(() => window.qa.calls.length);
    await page.fill('#promptInput', title);
    await page.click('#btnPrimaryRun');
    const pair = (await calls(page, n + 2)).slice(n);
    for (const call of pair) await emit(page, call, 'fuelDone', title);
  }
  await page.click('#btnHistory');
  assert.equal(await page.locator('.history-item').count(), 2);
  await page.locator('.history-item').filter({ hasText: 'first' }).locator('.btn-text').click();
  assert.equal(await page.locator('.history-item').count(), 1);
  await page.click('#btnClearHistory');
  assert.equal(await page.locator('.history-item').count(), 1);
  await page.click('#btnClearHistory');
  assert.equal(await page.locator('.history-item').count(), 0);
  assert.equal(await page.evaluate(() => sessionStorage.getItem('dual_review_history_v1')), '[]');
});

test('host language and theme changes preserve draft', async t => {
  const page = await open(t, { language: 'en', darkTheme: true, width: 320 });
  assert.match(await page.textContent('#btnModeCompare'), /compare/i);
  assert.ok(await page.locator('html.dark[lang^=en]').count());
  await fits(page);
  await page.fill('#promptInput', 'Draft');
  await page.evaluate(() => {
    const context = window.qa.context = { ...window.qa.context, language: 'zh', darkTheme: false };
    window.__MuseHostReceive(JSON.stringify({ event: 'contextChanged', context }));
  });
  await page.locator('html:not(.dark)[lang^=zh]').waitFor();
  assert.match(await page.textContent('#btnModeCompare'), /对比/);
  assert.equal(await page.inputValue('#promptInput'), 'Draft');
});

for (const width of [320, 360, 390, 720, 960]) {
  test('responsive results at ' + width + 'px', async t => {
    const users = accounts.map(a => ({ ...a, name: a.name + '超长账号名'.repeat(18) }));
    const page = await open(t, { width, users, language: width === 320 ? 'en' : 'zh', darkTheme: width <= 360 });
    for (const key of ['A', 'B']) {
      assert.equal(await page.textContent('#labelSlot' + key), key);
      const picker = page.locator('#select' + key);
      assert.ok((await picker.boundingBox()).width >= 70);
      assert.match(await picker.getAttribute('title'), /超长账号名/);
    }
    await fits(page);
    const [a, b] = await compare(page, 'QA layout');
    await emit(page, a, 'fuelDone', 'A'.repeat(160));
    await emit(page, b, 'fuelDone', 'B'.repeat(160));
    await fits(page);
    if (width < 720) {
      for (const key of ['A', 'B', 'Final']) {
        await page.click('#tabMobile' + key);
        assert.ok(await page.isVisible('#pane' + key));
        assert.equal(await page.locator('#paneA:visible, #paneB:visible, #paneFinal:visible').count(), 1);
        await fits(page);
      }
    } else {
      assert.ok(!await page.isVisible('#tabMobileA'));
      const left = await page.locator('#paneA').boundingBox();
      const right = await page.locator('#paneB').boundingBox();
      assert.ok(left && right && left.x + left.width <= right.x + 1, 'Expected two visible columns');
    }
  });
}
