'use strict';

// Run ./gradlew :app:compileDebugJavaWithJavac first.
const assert = require('node:assert/strict');
const { execFileSync } = require('node:child_process');
const path = require('node:path');
const vm = require('node:vm');
const { test, before, after } = require('node:test');
const { chromium } = require('playwright-core');

const classes = path.resolve(__dirname, '../../../build/intermediates/javac/debug/compileDebugJavaWithJavac/classes');
let browser, compatScript;

before(async () => {
  compatScript = execFileSync('jshell', ['--class-path', classes, '-'], {
    input: 'var f = Class.forName("com.seekstars.muselauncher.CloudBrowserCompat").getDeclaredField("SCRIPT");\n'
      + 'f.setAccessible(true);\n'
      + 'System.out.print(f.get(null));\n',
    encoding: 'utf8'
  });
  assert.match(compatScript, /isConfigSupported/);
  assert.match(compatScript, /__museH264CompatWrapped/);
  browser = await chromium.launch({ executablePath: process.env.CHROME_BIN || '/usr/bin/google-chrome' });
});

after(async () => { await browser?.close(); });

async function openOrigin(t, url, bodyHtml = '<main></main>') {
  const ctx = await browser.newContext();
  t.after(() => ctx.close());
  const page = await ctx.newPage();
  await page.route('**/*', route => {
    const reqUrl = route.request().url();
    if (reqUrl === url || reqUrl.startsWith(url)) {
      return route.fulfill({
        status: 200,
        contentType: 'text/html; charset=utf-8',
        body: `<!doctype html><html><head><script>
          window.__vd = { checkCalls: 0, ctorCalls: 0, flushCalls: 0 };
          window.VideoDecoder = function VideoDecoder() {
            window.__vd.ctorCalls++;
            this.configure = function () {};
            this.decode = function () {};
            this.flush = function () { window.__vd.flushCalls++; return new Promise(function () {}); };
            this.close = function () {};
          };
          window.VideoDecoder.isConfigSupported = function (config) {
            if (this !== window.VideoDecoder) return Promise.reject(new TypeError('lost receiver'));
            if (!config || typeof config !== 'object' || typeof config.codec !== 'string') {
              return Promise.reject(new TypeError('invalid config'));
            }
            window.__vd.checkCalls++;
            return Promise.resolve({ supported: true, config: Object.assign({}, config) });
          };
        </script></head><body>${bodyHtml}</body></html>`
      });
    }
    return route.abort();
  });
  await page.goto(url);
  await page.addScriptTag({ content: compatScript });
  return page;
}

test('blocks all avc1/avc3 H.264 configs on apex and subdomains while preserving VP9, AV1 and invalid config errors', async t => {
  for (const url of ['https://muse.ai/', 'https://www.muse.ai/', 'https://cloud.vm.muse.ai/']) {
    const page = await openOrigin(t, url);
    const res = await page.evaluate(async () => {
      const probes = [
        { codec: 'avc1.42401f', codedWidth: 1920, codedHeight: 1080, optimizeForLatency: true },
        { codec: 'avc1.640028', codedWidth: 1280, codedHeight: 720, hardwareAcceleration: 'prefer-hardware' },
        { codec: 'avc3.42E01E', codedWidth: 640, codedHeight: 480 },
        { codec: '  AVC1.42001E  ' },
        { codec: 'vp09.00.10.08', codedWidth: 1920, codedHeight: 1080 },
        { codec: 'av01.0.04M.08', codedWidth: 1920, codedHeight: 1080 }
      ];
      const out = [];
      for (const p of probes) {
        const r = await VideoDecoder.isConfigSupported(p);
        out.push({ supported: r.supported, sameRef: r.config === p, codec: r.config && r.config.codec });
      }
      let badRejected = false;
      try {
        await VideoDecoder.isConfigSupported(null);
      } catch (e) {
        badRejected = e instanceof TypeError;
      }
      return { out, badRejected, vd: window.__vd };
    });
    assert.deepEqual(res.out.map(x => x.supported), [false, false, false, false, true, true], url);
    assert.deepEqual(res.out.slice(0, 4).map(x => x.sameRef), [false, false, false, false], url);
    assert.equal(res.badRejected, true, url);
    assert.equal(res.vd.checkCalls, 2, url);
  }
});

test('does not touch unrelated origins, deceptive hostnames, http, or non-443 ports', async t => {
  for (const url of [
    'https://other.invalid/',
    'https://evil-muse.ai/',
    'https://evilmuse.ai/',
    'https://muse.ai.example.com/',
    'https://muse.ai:8443/',
    'https://sub.muse.ai:8443/'
  ]) {
    const page = await openOrigin(t, url);
    const res = await page.evaluate(async () => {
      const r = await VideoDecoder.isConfigSupported({
        codec: 'avc1.42401f', codedWidth: 1920, codedHeight: 1080, optimizeForLatency: true
      });
      return { supported: r.supported, checkCalls: window.__vd.checkCalls };
    });
    assert.deepEqual(res, { supported: true, checkCalls: 1 }, url);
  }
  for (const httpOrigin of ['http://muse.ai', 'http://www.muse.ai', 'https://.muse.ai']) {
    let calls = 0;
    const vd = {
      isConfigSupported(config) {
        calls++;
        return Promise.resolve({ supported: true, config });
      }
    };
    const sandbox = { self: { origin: httpOrigin }, location: { origin: httpOrigin }, VideoDecoder: vd };
    vm.runInNewContext(compatScript, sandbox);
    const r = await vd.isConfigSupported({ codec: 'avc1.42401f' });
    assert.deepEqual({ supported: r.supported, calls }, { supported: true, calls: 1 }, httpOrigin);
  }
});

test('works inside nested Muse iframe and srcdoc iframe inheriting Muse origin', async t => {
  const page = await openOrigin(t, 'https://www.muse.ai/', '<iframe id="f"></iframe>');
  const frameResult = await page.evaluate(async script => {
    const iframe = document.getElementById('f');
    iframe.srcdoc = '<!doctype html><script>'
      + 'window.__vd = { checkCalls: 0 };'
      + 'window.VideoDecoder = { isConfigSupported: function (c) { window.__vd.checkCalls++; return Promise.resolve({ supported: true, config: c }); } };'
      + '</script>';
    await new Promise(resolve => { iframe.onload = resolve; });
    const s = iframe.contentDocument.createElement('script');
    s.textContent = script;
    iframe.contentDocument.head.appendChild(s);
    const a = await iframe.contentWindow.VideoDecoder.isConfigSupported({ codec: 'avc1.42401f' });
    const b = await iframe.contentWindow.VideoDecoder.isConfigSupported({ codec: 'vp09.00.10.08' });
    return { a: a.supported, b: b.supported, calls: iframe.contentWindow.__vd.checkCalls };
  }, compatScript);
  assert.deepEqual(frameResult, { a: false, b: true, calls: 1 });
});

test('noVNC H.264 probe simulation never constructs VideoDecoder or calls flush()', async t => {
  const page = await openOrigin(t, 'https://muse.ai/');
  const result = await page.evaluate(async () => {
    async function checkWebCodecsH264DecodeSupport() {
      if (typeof VideoDecoder === 'undefined') return false;
      const cfg = { codec: 'avc1.42401f', codedWidth: 1920, codedHeight: 1080, optimizeForLatency: true };
      const support = await VideoDecoder.isConfigSupported(cfg);
      if (!support || !support.supported) return false;
      const dec = new VideoDecoder({ output: function () {}, error: function () {} });
      dec.configure(cfg);
      dec.decode({});
      await dec.flush();
      return true;
    }
    const supported = await checkWebCodecsH264DecodeSupport();
    return { supported, vd: window.__vd };
  });
  assert.equal(result.supported, false);
  assert.equal(result.vd.ctorCalls, 0);
  assert.equal(result.vd.flushCalls, 0);
});

test('is idempotent on repeat injection and safely skips non-writable VideoDecoder.isConfigSupported', async t => {
  const page = await openOrigin(t, 'https://muse.ai/');
  await page.addScriptTag({ content: compatScript });
  const r1 = await page.evaluate(async () => {
    const a = await VideoDecoder.isConfigSupported({ codec: 'avc1.42401f' });
    const b = await VideoDecoder.isConfigSupported({ codec: 'vp09.00.10.08' });
    return { a: a.supported, b: b.supported, checkCalls: window.__vd.checkCalls };
  });
  assert.deepEqual(r1, { a: false, b: true, checkCalls: 1 });

  const page2 = await openOrigin(t, 'https://muse.ai/');
  const frozenOk = await page2.evaluate(async script => {
    const fn = function (c) { return Promise.resolve({ supported: true, config: c }); };
    window.VideoDecoder = {};
    Object.defineProperty(window.VideoDecoder, 'isConfigSupported', {
      value: fn, writable: false, configurable: false, enumerable: true
    });
    eval(script);
    const r = await window.VideoDecoder.isConfigSupported({ codec: 'avc1.42401f' });
    return { unchanged: window.VideoDecoder.isConfigSupported === fn, supported: r.supported };
  }, compatScript);
  assert.deepEqual(frozenOk, { unchanged: true, supported: true });
});
