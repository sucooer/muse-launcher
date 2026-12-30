'use strict';

// Requires JDK 17, playwright-core, Chrome and the same org.json jar as testDebugUnitTest.
const assert = require('node:assert/strict');
const { execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { test, before, after } = require('node:test');
const { chromium } = require('playwright-core');

const url = 'https://muse.ai/thread/demo';
const key = 'quickAsk_offline';
const name = 'example.png';
const caption = 'Line one\r\n\'"\\</script>\n下一行';
const bytes = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=', 'base64');
const expires = Date.UTC(2030, 0, 1);
const input = '<input type="file" hidden accept="image/*">';
let browser, scripts;

function buildScripts() {
  const src = path.resolve(__dirname, '../../main/java/com/seekstars/muselauncher');
  const cache = path.join(process.env.GRADLE_USER_HOME || path.join(os.homedir(), '.gradle'),
    'caches/modules-2/files-2.1/org.json/json/20231013');
  const json = process.env.JSON_JAR || fs.readdirSync(cache)
    .map(id => path.join(cache, id, 'json-20231013.jar')).find(p => fs.existsSync(p));
  assert.ok(json, 'Set JSON_JAR or run testDebugUnitTest first');
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'muse-quick-ask-'));
  try {
    execFileSync('javac', ['-encoding', 'UTF-8', '-cp', json, '-d', tmp, path.join(src, 'Account.java'),
      path.join(src, 'QuickAskHelper.java'), path.join(__dirname, 'QuickAskScriptFixture.java')]);
    return JSON.parse(execFileSync('java', ['-cp', [tmp, json].join(path.delimiter),
      'com.seekstars.muselauncher.QuickAskScriptFixture', url, key, caption, name, String(bytes.length), String(expires),
      bytes.subarray(0, 31).toString('base64'), bytes.subarray(31).toString('base64')], { encoding: 'utf8' }));
  } finally {
    fs.rmSync(tmp, { recursive: true, force: true });
  }
}

before(async () => {
  scripts = buildScripts();
  browser = await chromium.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome' });
});
after(async () => browser?.close());

async function open(t, controls = input) {
  const page = await browser.newPage({ offline: true, serviceWorkers: 'block' });
  const problems = [];
  page.on('pageerror', err => problems.push(err.message));
  page.on('console', msg => { if (msg.text().startsWith('unexpected:')) problems.push(msg.text()); });
  t.after(async () => { await page.close(); assert.deepEqual(problems, []); });
  await page.route('**/*', route => route.fulfill({ contentType: 'text/html',
    body: '<main><form><textarea></textarea>' + controls + '<button>Send</button></form></main>' }));
  await page.addInitScript(() => {
    window.events = [];
    for (const kind of ['click', 'submit', 'keydown', 'keypress', 'keyup']) {
      document.addEventListener(kind, e => { e.preventDefault(); console.error('unexpected:' + kind); }, true);
    }
    HTMLFormElement.prototype.submit = () => console.error('unexpected:submit');
    for (const kind of ['change', 'input']) {
      document.addEventListener(kind, e => window.events.push(e.target.tagName + ':' + kind));
    }
  });
  await page.clock.setFixedTime(new Date(expires - 10000));
  await page.goto(url);
  return page;
}

async function stage(page) {
  assert.equal(await page.evaluate(scripts.part0), true);
  assert.equal(await page.evaluate(scripts.part1), true);
  assert.deepEqual(await page.evaluate(() => window.events), []);
}

test('transfers exact bytes once; defers quoted text until the page displays an attachment', async t => {
  const page = await open(t);
  await stage(page);
  assert.equal(await page.evaluate(scripts.fill), 'image_pending');
  const file = await page.evaluate(async () => {
    const file = document.querySelector('input').files[0];
    return { name: file.name, type: file.type, bytes: Array.from(new Uint8Array(await file.arrayBuffer())) };
  });
  assert.deepEqual(file, { name, type: 'image/png', bytes: Array.from(bytes) });
  assert.equal(await page.evaluate(scripts.fill), 'image_pending');
  assert.equal(await page.inputValue('textarea'), '');
  await page.evaluate(() => {
    const input = document.querySelector('input');
    const label = document.createElement('div');
    label.textContent = input.files[0].name;
    input.after(label);
    input.value = '';
  });
  assert.equal(await page.evaluate(scripts.fill), 'ok');
  assert.equal(await page.inputValue('textarea'), caption.replace('\r\n', '\n'));
  assert.deepEqual(await page.evaluate(() => window.events), ['INPUT:input', 'INPUT:change', 'TEXTAREA:input']);
  assert.equal(await page.evaluate(scripts.fill), 'image_failed');
});

test('image-only drafts tolerate the framework resetting the input after consuming the file', async t => {
  const page = await open(t);
  await page.evaluate(() => document.querySelector('input').onchange = e => {
    e.target.value = '';
    const remove = document.createElement('button');
    remove.setAttribute('aria-label', 'Remove image');
    e.target.after(remove);
  });
  await stage(page);
  assert.equal(await page.evaluate(scripts.imageOnly), 'image_pending');
  assert.equal(await page.evaluate(scripts.imageOnly), 'ok');
  assert.equal(await page.inputValue('textarea'), '');
  assert.deepEqual(await page.evaluate(() => window.events), ['INPUT:input', 'INPUT:change']);
});

test('rejecting or ignoring the image cannot produce a caption-only draft', async t => {
  const page = await open(t);
  await page.evaluate(() => document.querySelector('input').onchange = e => { e.target.value = ''; });
  await stage(page);
  assert.equal(await page.evaluate(scripts.fill), 'image_pending');
  assert.equal(await page.evaluate(scripts.fill), 'image_pending');
  await page.clock.setFixedTime(new Date(expires));
  assert.equal(await page.evaluate(scripts.fill), 'image_failed');
  assert.equal(await page.inputValue('textarea'), '');
  assert.deepEqual(await page.evaluate(() => window.events), ['INPUT:input', 'INPUT:change']);
});

test('upload errors quoting the file name are not accepted as attachment evidence', async t => {
  const page = await open(t);
  await stage(page);
  assert.equal(await page.evaluate(scripts.fill), 'image_pending');
  await page.evaluate(name => {
    const error = document.createElement('div');
    error.textContent = 'Upload failed: ' + name;
    document.querySelector('input').after(error);
  }, name);
  assert.equal(await page.evaluate(scripts.fill), 'image_pending');
  await page.evaluate(() => document.querySelector('div').setAttribute('role', 'alert'));
  assert.equal(await page.evaluate(scripts.fill), 'image_failed');
  assert.equal(await page.inputValue('textarea'), '');
});

test('out-of-order, duplicate, incomplete and expired transfers cannot change controls', async t => {
  const page = await open(t);
  assert.equal(await page.evaluate(scripts.part1), false);
  assert.equal(await page.evaluate(scripts.part0), true);
  assert.equal(await page.evaluate(scripts.part0), false);
  assert.equal(await page.evaluate(scripts.fill), 'image_failed');
  await page.clock.setFixedTime(new Date(expires));
  assert.equal(await page.evaluate(scripts.part1), false);
  assert.deepEqual(await page.evaluate(() => window.events), []);
});

test('a same-URL reload drops partial bytes and a chat switch aborts the fill', async t => {
  const page = await open(t);
  assert.equal(await page.evaluate(scripts.part0), true);
  await page.reload();
  assert.equal(await page.evaluate(scripts.part1), false);
  await stage(page);
  await page.evaluate(() => history.replaceState(null, '', '/thread/other'));
  assert.equal(await page.evaluate(scripts.fill), 'page_changed');
  assert.deepEqual(await page.evaluate(() => window.events), []);
});

test('a restored draft or attachment is never replaced', async t => {
  const page = await open(t);
  await stage(page);
  await page.evaluate(() => document.querySelector('textarea').onfocus = e => { e.target.value = 'original'; });
  assert.equal(await page.evaluate(scripts.fill), 'occupied');
  assert.equal(await page.inputValue('textarea'), 'original');
  await page.evaluate(() => {
    document.querySelector('textarea').value = '';
    const existing = document.createElement('button');
    existing.setAttribute('aria-label', 'Remove image');
    document.querySelector('form').append(existing);
  });
  assert.equal(await page.evaluate(scripts.fill), 'occupied');
  assert.deepEqual(await page.evaluate(() => window.events), []);
});

test('changing editor while the attachment is pending prevents further edits', async t => {
  const page = await open(t);
  await stage(page);
  assert.equal(await page.evaluate(scripts.fill), 'image_pending');
  await page.evaluate(name => {
    document.querySelector('textarea').replaceWith(document.createElement('textarea'));
    document.querySelector('input').after(name);
  }, name);
  assert.equal(await page.evaluate(scripts.fill), 'image_failed');
  assert.equal(await page.inputValue('textarea'), '');
});

for (const [label, controls] of [['missing', ''], ['ambiguous', input + input],
  ['incompatible', '<input type="file" accept="video/*,"><input type="file" name="avatar">']]) {
  test(label + ' attachment input never falls back to text', async t => {
    const page = await open(t, controls);
    await stage(page);
    assert.equal(await page.evaluate(scripts.fill), 'no_image_input');
    assert.equal(await page.inputValue('textarea'), '');
    assert.deepEqual(await page.evaluate(() => window.events), []);
  });
}

test('text-only fill remains idempotent without a file input', async t => {
  const page = await open(t, '');
  assert.equal(await page.evaluate(scripts.text), 'ok');
  assert.equal(await page.evaluate(scripts.text), 'ok');
  assert.equal(await page.inputValue('textarea'), caption.replace('\r\n', '\n'));
  assert.deepEqual(await page.evaluate(() => window.events), ['TEXTAREA:input']);
});
