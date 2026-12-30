'use strict';

// node --test app/src/test/js/dual-review-core.test.js
const { test } = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');
const { setTimeout: delay } = require('node:timers/promises');
const Core = require(process.env.DUAL_REVIEW_DIR
  ? path.join(process.env.DUAL_REVIEW_DIR, 'dual-review-core.js')
  : '../../main/assets/dual-review/dual-review-core.js');

const historyKey = Core.STORAGE_KEYS.HISTORY;
const code = '~~~js\nconst n = 1;\n\nconsole.log(n);\n~~~';
const draft = ['Repeated.', 'Private note.', 'Repeated.', code].join('\n\n');

function gate() {
  let resolve;
  const promise = new Promise(done => { resolve = done; });
  return { promise, resolve };
}

async function until(predicate, message) {
  const deadline = Date.now() + 2000;
  while (!predicate()) {
    if (Date.now() >= deadline) assert.fail(message);
    await delay(10);
  }
}

async function fixture({ warmUp, send, write } = {}) {
  const users = [
    { id: 11, name: 'A', logged: true, isCurrent: true },
    { id: 22, name: 'B', logged: true },
    { id: 33, name: 'Signed out', logged: false }
  ];
  const values = new Map();
  const sent = [], warmed = [], saved = [], errors = [];
  const host = {
    platform: 'android',
    storage: {
      get: key => values.get(key) ?? null,
      async set(key, raw) {
        if (key === historyKey && write && await write(JSON.parse(raw)) === false) return false;
        values.set(key, raw);
        return true;
      }
    },
    textChannel: {
      isSupported: () => true,
      listAccounts: () => users,
      warmUp(ids) {
        warmed.push(ids.slice());
        return warmUp ? warmUp(ids) : Promise.resolve({ ok: true });
      },
      send(accountId, prompt) {
        sent.push({ accountId, prompt });
        const pending = send ? send(accountId) : Promise.resolve({ text: accountId === 11 ? draft : 'Reviewed.' });
        pending.requestId = 'req_' + sent.length;
        return pending;
      }
    }
  };
  async function open() {
    const controller = Core.createSessionController({
      getHost: () => host,
      onStorageError: () => errors.push('write failed'),
      onHistorySaved: record => saved.push(record)
    });
    await controller.init();
    return controller;
  }
  const ctrl = await open();
  ctrl.setField('prompt', 'Original brief');
  const history = () => JSON.parse(values.get(historyKey) || '[]');
  async function restore() {
    const fresh = await open();
    assert.equal(fresh.loadHistoryItem(ctrl.getSnapshot().sessionId), true);
    return fresh.getSnapshot();
  }
  return { ctrl, users, sent, warmed, saved, errors, history, restore, open };
}

for (const operation of ['runCompare', 'runReviewDraft', 'runReviewByB']) {
  test(operation + ': cancelling during warm-up never reaches send', async () => {
    const warm = gate();
    const { ctrl, warmed, sent } = await fixture({ warmUp: () => warm.promise });
    if (operation !== 'runCompare') ctrl.setField('mode', 'review');
    if (operation === 'runReviewByB') {
      ctrl.setManualDraftForReview(draft);
      ctrl.setAllReviewBlocks(true);
    }
    const running = ctrl[operation]();
    await until(() => warmed.length > 0, 'warm-up was never reached');
    ctrl.cancelAll();
    warm.resolve({ ok: true });
    await running;
    assert.deepEqual(sent, []);
    const { sideA, sideB } = ctrl.getSnapshot();
    assert.notEqual(sideA.status, 'running');
    assert.notEqual(sideB.status, 'running');
  });
}

test('duplicate compare clicks during both warm-up and generation are rejected', async () => {
  const warm = gate(), reply = gate();
  const { ctrl, sent, warmed } = await fixture({
    warmUp: () => warm.promise,
    send: () => reply.promise.then(text => ({ text }))
  });
  const first = ctrl.runCompare();
  await until(() => warmed.length > 0, 'expected warm-up');
  const duringWarmUp = ctrl.runCompare();
  warm.resolve({ ok: true });
  await until(() => sent.length >= 2, 'expected both side chats');
  const duringGeneration = ctrl.runCompare();
  reply.resolve('Done');
  const [original, duplicate, late] = await Promise.all([first, duringWarmUp, duringGeneration]);
  assert.equal(original.ok, true);
  assert.equal(duplicate.ok, false);
  assert.equal(late.ok, false);
  assert.equal(warmed.length, 1);
  assert.deepEqual(sent.map(item => item.accountId).sort(), [11, 22]);
});

test('same, signed-out, removed and missing accounts cannot start a comparison', async () => {
  const { ctrl, sent, warmed } = await fixture();
  for (const [a, b, expected] of [
    [11, 11, 'SAME_ACCOUNT'], [33, 22, 'ACCOUNT_A_NOT_LOGGED_IN'],
    [11, 33, 'ACCOUNT_B_NOT_LOGGED_IN'], [11, 99, 'UNKNOWN_ACCOUNT'],
    [0, 22, 'MISSING_ACCOUNT'], [11, 0, 'MISSING_ACCOUNT']
  ]) {
    ctrl.setField('accountAId', a);
    ctrl.setField('accountBId', b);
    const result = await ctrl.runCompare();
    assert.equal(result.ok, false);
    assert.equal(result.code, expected);
  }
  assert.deepEqual(warmed, []);
  assert.deepEqual(sent, []);
});

test('opening history rechecks account availability and never redirects a retry to a replacement', async () => {
  const { ctrl, users, sent, warmed } = await fixture({
    send: id => id === 11 ? Promise.resolve({ text: draft }) : Promise.reject({ code: 'TIMEOUT' })
  });
  await ctrl.runReviewDraft();
  ctrl.toggleReviewBlock('blk_1', true);
  await ctrl.runReviewByB();
  await ctrl.flushHistory();
  const id = ctrl.getSnapshot().sessionId;
  ctrl.setField('prompt', 'Another question');
  users.splice(1, 1, { id: 44, name: 'B', logged: true });
  assert.ok(ctrl.loadHistoryItem(id));
  const restored = ctrl.getSnapshot();
  assert.equal(restored.sideA.text, draft);
  assert.equal(restored.sideB.status, 'error');
  assert.equal(restored.accountBId, 22);
  assert.equal(restored.bannerError?.code, 'UNKNOWN_ACCOUNT');
  assert.deepEqual(restored.capability.loggedAccounts.map(a => a.id), [11, 44]);
  assert.equal((await ctrl.retrySide('B')).code, 'UNKNOWN_ACCOUNT');
  users.push({ id: 22, name: 'B', logged: false });
  ctrl.refreshCapability();
  assert.equal(ctrl.getSnapshot().bannerError?.code, 'ACCOUNT_B_NOT_LOGGED_IN');
  assert.equal((await ctrl.retrySide('B')).code, 'ACCOUNT_B_NOT_LOGGED_IN');
  assert.deepEqual(warmed, [[11], [22]]);
  assert.deepEqual(sent.map(s => s.accountId), [11, 22]);
  users.at(-1).logged = true;
  ctrl.refreshCapability();
  assert.equal(ctrl.getSnapshot().bannerError, null);
  await ctrl.retrySide('B');
  assert.deepEqual(sent.map(s => s.accountId), [11, 22, 22]);
  assert.equal(sent[2].prompt, sent[1].prompt);
});

test('refresh and restart preserve the chosen pair, including a missing or explicitly cleared account', async () => {
  const { ctrl, users, open } = await fixture();
  ctrl.setField('accountBId', 22);
  users.splice(1, 1, { id: 44, name: 'B', logged: true });
  const reopened = await open();
  reopened.refreshCapability();
  assert.equal(reopened.getSnapshot().accountBId, 22);
  assert.equal(reopened.getSnapshot().bannerError?.code, 'UNKNOWN_ACCOUNT');
  reopened.setField('accountBId', 0);
  reopened.refreshCapability();
  assert.equal(reopened.getSnapshot().accountBId, 0);
});

test('both accounts remain checked through warm-up, even when only one will receive the draft', async () => {
  const warm = gate();
  const { ctrl, users, sent } = await fixture({ warmUp: () => warm.promise });
  const pending = ctrl.runReviewDraft();
  users[1].logged = false;
  warm.resolve({ ok: true });
  assert.equal((await pending).code, 'ACCOUNT_B_NOT_LOGGED_IN');
  assert.deepEqual(sent, []);
});

test('deselecting a block during warm-up withdraws the review before B receives it', async () => {
  const warm = gate();
  const { ctrl, sent } = await fixture({ warmUp: () => warm.promise });
  ctrl.setManualDraftForReview(draft);
  ctrl.toggleReviewBlock('blk_2', true);
  const pending = ctrl.runReviewByB();
  ctrl.setAllReviewBlocks(false);
  warm.resolve({ ok: true });
  assert.equal((await pending).ok, false);
  assert.deepEqual(sent, []);
  assert.equal(ctrl.getSnapshot().sideB.status, 'cancelled');
  assert.equal((await ctrl.retrySide('B')).code, 'EMPTY_EXCERPT');
});

test('reopening a failed review cannot restore a deselected paragraph or attribute a manual draft to A', async () => {
  const { ctrl, sent, restore } = await fixture({ send: () => Promise.reject({ code: 'TIMEOUT' }) });
  ctrl.setManualDraftForReview(draft);
  ctrl.toggleReviewBlock('blk_2', true);
  await ctrl.runReviewByB();
  await ctrl.flushHistory();
  ctrl.setAllReviewBlocks(false);
  assert.ok(ctrl.loadHistoryItem(ctrl.getSnapshot().sessionId));
  assert.equal((await ctrl.retrySide('B')).code, 'EMPTY_EXCERPT');
  assert.equal(sent.length, 1);
  await ctrl.flushHistory();
  const restored = await restore();
  assert.equal(restored.sideA.accountId, 0);
  assert.equal(restored.accountAId, 11);
  assert.ok(restored.reviewBlocks.every(b => !b.selected));
});

test('clearing history while the second account is still responding does not resurrect the record', async () => {
  const reply = gate();
  const { ctrl, history } = await fixture({ send: id => id === 11 ? Promise.resolve(draft) : reply.promise });
  const pending = ctrl.runCompare();
  await until(() => history().length === 1, 'missing first result');
  await ctrl.clearHistory();
  reply.resolve('Late response');
  await pending;
  await ctrl.flushHistory();
  assert.deepEqual(history(), []);
  assert.equal(ctrl.getSnapshot().sideB.text, 'Late response');
  ctrl.setManualDraftForReview('Different draft');
  await ctrl.flushHistory();
  assert.equal(history().length, 1);
  assert.equal(history()[0].sideAText, 'Different draft');
});

test('quickly switching between records respects uncommitted selections and deletion of one record', async () => {
  const save = gate();
  let hold = false;
  const { ctrl, history } = await fixture({ write: () => hold ? save.promise : true });
  ctrl.setManualDraftForReview('First draft');
  const first = ctrl.getSnapshot().sessionId;
  ctrl.setManualDraftForReview('Second draft');
  const second = ctrl.getSnapshot().sessionId;
  ctrl.setAllReviewBlocks(true);
  await ctrl.flushHistory();
  hold = true;
  ctrl.setAllReviewBlocks(false);
  assert.ok(ctrl.loadHistoryItem(first));
  assert.ok(ctrl.loadHistoryItem(second));
  assert.equal(ctrl.getSnapshot().reviewBlocks[0].selected, false);
  assert.equal((await ctrl.runReviewByB()).code, 'EMPTY_EXCERPT');
  ctrl.chooseFinal('custom', 'Uncommitted');
  const deletion = ctrl.deleteHistoryItem(second);
  save.resolve(true);
  await deletion;
  ctrl.setField('prompt', 'New question');
  await ctrl.flushHistory();
  assert.deepEqual(history().map(row => row.id), [first]);
  assert.equal(history()[0].finalText, '');
});

test('A completes with no selected text; B receives only explicitly selected blocks', async () => {
  const { ctrl, sent } = await fixture();
  ctrl.setField('mode', 'review');
  ctrl.setField('includeOriginalPrompt', false);
  assert.ok((await ctrl.runReviewDraft()).ok);
  const blocks = ctrl.getSnapshot().reviewBlocks;
  assert.deepEqual(blocks.map(b => b.selected), [false, false, false, false]);
  assert.equal((await ctrl.runReviewByB()).code, 'EMPTY_EXCERPT');
  assert.deepEqual(sent.map(item => item.accountId), [11]);
  ctrl.toggleReviewBlock(blocks[3].id, true);
  assert.ok((await ctrl.runReviewByB()).ok);
  assert.deepEqual(sent.map(item => item.accountId), [11, 22]);
  assert.ok(sent[1].prompt.includes(code));
  assert.doesNotMatch(sent[1].prompt, /Repeated|Private note|Original brief/);
});

test('history restores selected positions, not matching text or blank-line fragments', async () => {
  const { ctrl, history, restore, sent } = await fixture();
  ctrl.setManualDraftForReview(draft);
  const blocks = ctrl.getSnapshot().reviewBlocks;
  assert.deepEqual(blocks.map(b => b.text), ['Repeated.', 'Private note.', 'Repeated.', code]);
  assert.ok(blocks.every(b => !b.selected));
  ctrl.toggleReviewBlock(blocks[2].id, true);
  ctrl.toggleReviewBlock(blocks[3].id, true);
  await until(() => history()[0]?.reviewExcerpt === 'Repeated.\n\n' + code, 'selection was not persisted');
  const restored = await restore();
  assert.deepEqual(restored.reviewBlocks.map(b => b.selected), [false, false, true, true]);
  assert.equal(restored.reviewBlocks[3].text, code);
  assert.deepEqual(sent, []);
});

test('custom review excerpt survives reload before sending', async () => {
  const { ctrl, history, restore, sent } = await fixture();
  ctrl.setManualDraftForReview(draft);
  ctrl.setField('useCustomExcerpt', true);
  const edited = 'Revised excerpt.\n\n' + code;
  ctrl.setField('customExcerpt', edited);
  await until(() => history()[0]?.customReviewExcerpt === edited, 'edited excerpt was not persisted');
  const restored = await restore();
  assert.equal(restored.useCustomExcerpt, true);
  assert.equal(restored.customExcerpt, edited);
  assert.deepEqual(sent, []);
});

test('swapping accounts clears previous replies, excerpts and final attribution', async () => {
  const { ctrl } = await fixture();
  ctrl.setField('mode', 'review');
  await ctrl.runReviewDraft();
  ctrl.setAllReviewBlocks(true);
  assert.ok((await ctrl.runReviewByB()).ok);
  ctrl.chooseFinal('B');
  assert.equal(ctrl.getSnapshot().finalText, 'Reviewed.');
  ctrl.swapAccounts();
  const s = ctrl.getSnapshot();
  assert.deepEqual([s.accountAId, s.accountBId], [22, 11]);
  assert.equal(s.sessionId, '');
  assert.deepEqual([s.sideA.text, s.sideB.text, s.lastSentToB, s.finalText, s.finalSource], ['', '', '', '', '']);
  assert.deepEqual(s.reviewBlocks, []);
});

test('failed history writes notify the host without reporting a saved record', async () => {
  const { ctrl, history, saved, errors } = await fixture({ write: () => false });
  ctrl.setManualDraftForReview(draft);
  await until(() => errors.length > 0, 'missing storage error');
  assert.deepEqual(saved, []);
  assert.deepEqual(history(), []);
  assert.deepEqual(ctrl.getSnapshot().history, []);
  assert.equal(ctrl.getSnapshot().sideA.text, draft);
});

test('a slow older save cannot replace the last edited final in storage or memory', async () => {
  const old = gate();
  let writingOld = false;
  const { ctrl, history, restore } = await fixture({
    async write(records) {
      if (records[0]?.finalText === 'Older final') {
        writingOld = true;
        await old.promise;
      }
      return true;
    }
  });
  ctrl.setManualDraftForReview(draft);
  ctrl.chooseFinal('custom', 'Older final');
  await until(() => writingOld, 'older save did not start');
  ctrl.chooseFinal('custom', 'Latest final');
  // Allow debounced edits to enqueue while the first write is held open.
  await delay(500);
  old.resolve();
  await delay(0);
  await until(() => history()[0]?.finalText === 'Latest final'
    && ctrl.getSnapshot().history[0]?.finalText === 'Latest final', 'late save replaced the latest final');
  assert.equal(history().length, 1);
  assert.equal((await restore()).finalText, 'Latest final');
});
