(function (root, factory) {
  if (typeof module === 'object' && module.exports) {
    module.exports = factory();
  } else {
    root.DualReviewCore = factory();
  }
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  'use strict';

  const MIN_HOST_VERSIONS = Object.freeze({
    android: '1.8.0-rc.1',
    windows: '1.5.0-rc.1',
    ios: '1.4.0-rc.1'
  });

  const STORAGE_KEYS = Object.freeze({
    HISTORY: 'dual_review_history_v1',
    PREFS: 'dual_review_prefs_v1'
  });

  const MAX_HISTORY = 30;

  const PRESETS = Object.freeze([
    {
      id: 'free',
      labelZh: '自由提问',
      labelEn: 'Freeform',
      mode: 'compare',
      promptZh: '',
      promptEn: '',
      reviewFocusZh: '请检查事实与逻辑漏洞、指出遗漏点，并给出可直接采用的修改建议。',
      reviewFocusEn: 'Check for factual/logical flaws and omissions, and suggest concrete improvements.'
    },
    {
      id: 'proposal',
      labelZh: '方案对比',
      labelEn: 'Plans',
      mode: 'compare',
      promptZh: '请针对以下目标给出可执行方案，分点列出核心思路、关键风险和优先级建议：\n',
      promptEn: 'Propose an actionable plan for the following goal, covering key approach, risks, and priorities:\n',
      reviewFocusZh: '请从可行性、遗漏边界条件和成本风险三个维度逐条评审，并给出一份精简改进版。',
      reviewFocusEn: 'Review feasibility, edge cases, and cost/risk tradeoffs, then offer a tightened revision.'
    },
    {
      id: 'copywrite',
      labelZh: '文案审校',
      labelEn: 'Copywriting',
      mode: 'review',
      promptZh: '请帮我起草一段清晰、克制、重点突出的中文说明文案，主题如下：\n',
      promptEn: 'Draft clear, concise copy with strong structure for the following topic:\n',
      reviewFocusZh: '请逐段检查表达是否啰嗦、有歧义或夸大，指出具体修改点，并在最后给出一版更精炼的润色稿。',
      reviewFocusEn: 'Check for wordiness, ambiguity, or overclaiming; list concrete edits and provide a tighter rewrite.'
    },
    {
      id: 'tech',
      labelZh: '技术选型',
      labelEn: 'Tech',
      mode: 'review',
      promptZh: '请给出以下技术问题的实现方案，包含模块拆分、数据结构和主要边界情况：\n',
      promptEn: 'Design an implementation for the following technical problem including modules, data structures, and edge cases:\n',
      reviewFocusZh: '请以资深代码评审者视角，重点挑出并发/状态/边界缺陷、过度设计点，以及最小可行修复建议。',
      reviewFocusEn: 'Review as a senior engineer: flag state/concurrency/edge-case bugs, over-engineering, and minimal fixes.'
    }
  ]);

  function normalizeAccounts(rawList) {
    if (!Array.isArray(rawList)) return [];
    const seen = new Set();
    const out = [];
    for (const item of rawList) {
      if (!item) continue;
      const id = Number(item.id);
      if (!Number.isSafeInteger(id) || id <= 0 || seen.has(id)) continue;
      seen.add(id);
      out.push({
        id,
        name: String(item.name || ('Account ' + id)).trim() || ('Account ' + id),
        avatar: String(item.avatar || 'm'),
        logged: !!item.logged,
        isCurrent: !!item.isCurrent,
        isDefaultFuel: !!item.isDefaultFuel
      });
    }
    return out;
  }

  function checkHostCapability(host) {
    if (!host || typeof host !== 'object') {
      return {
        supported: false,
        reason: 'NO_HOST',
        platform: 'web',
        minVersions: MIN_HOST_VERSIONS,
        accounts: [],
        loggedAccounts: [],
        readyForDual: false
      };
    }

    let ctx = {};
    try {
      if (typeof host.getContext === 'function') {
        ctx = host.getContext() || {};
      }
    } catch (_) {
      ctx = {};
    }

    const platform = String(ctx.platform || host.platform || 'multi');
    const tc = host.textChannel;
    const supported = !!(
      tc &&
      typeof tc.isSupported === 'function' &&
      tc.isSupported() &&
      typeof tc.listAccounts === 'function' &&
      typeof tc.send === 'function'
    );

    if (!supported) {
      return {
        supported: false,
        reason: 'HOST_TOO_OLD',
        platform,
        minVersions: MIN_HOST_VERSIONS,
        accounts: [],
        loggedAccounts: [],
        readyForDual: false
      };
    }

    let accounts = [];
    try {
      accounts = normalizeAccounts(tc.listAccounts());
    } catch (_) {
      accounts = [];
    }
    const loggedAccounts = accounts.filter((a) => a.logged);

    let reason = 'OK';
    let readyForDual = true;
    if (accounts.length < 2) {
      reason = 'NEED_TWO_ACCOUNTS';
      readyForDual = false;
    } else if (loggedAccounts.length < 2) {
      reason = 'NEED_TWO_LOGGED_ACCOUNTS';
      readyForDual = false;
    }

    return {
      supported: true,
      reason,
      platform,
      minVersions: MIN_HOST_VERSIONS,
      accounts,
      loggedAccounts,
      readyForDual
    };
  }

  function selectDefaultAccounts(accounts, savedAId, savedBId) {
    const list = normalizeAccounts(accounts);
    if (list.length === 0) return { accountAId: 0, accountBId: 0 };

    const byId = new Map(list.map((a) => [a.id, a]));
    const aSaved = Number(savedAId) || 0;
    const bSaved = Number(savedBId) || 0;

    if (aSaved > 0 && bSaved > 0 && aSaved !== bSaved && byId.has(aSaved) && byId.has(bSaved)) {
      return { accountAId: aSaved, accountBId: bSaved };
    }

    const ordered = list.slice().sort((x, y) => {
      if (x.logged !== y.logged) return x.logged ? -1 : 1;
      if (x.isCurrent !== y.isCurrent) return x.isCurrent ? -1 : 1;
      return x.id - y.id;
    });

    const first = (aSaved > 0 && byId.has(aSaved)) ? byId.get(aSaved) : ordered[0];
    const secondCandidate = (bSaved > 0 && bSaved !== first.id && byId.has(bSaved))
      ? byId.get(bSaved)
      : ordered.find((a) => a.id !== first.id);

    return {
      accountAId: first ? first.id : 0,
      accountBId: secondCandidate ? secondCandidate.id : 0
    };
  }

  function validateAccountPair(accountAId, accountBId, accounts, options) {
    const opts = options || {};
    const list = normalizeAccounts(accounts);
    const byId = new Map(list.map((a) => [a.id, a]));
    const aId = Number(accountAId) || 0;
    const bId = Number(accountBId) || 0;

    if (opts.onlySide === 'A') {
      if (!(aId > 0)) return { ok: false, code: 'MISSING_ACCOUNT_A' };
      const accA = byId.get(aId);
      if (!accA) return { ok: false, code: 'UNKNOWN_ACCOUNT_A' };
      if (!opts.allowUnlogged && !accA.logged) {
        return { ok: false, code: 'ACCOUNT_A_NOT_LOGGED_IN', accountId: aId, accountName: accA.name };
      }
      return { ok: true, accountA: accA, accountB: byId.get(bId) || null };
    }

    if (opts.onlySide === 'B') {
      if (!(bId > 0)) return { ok: false, code: 'MISSING_ACCOUNT_B' };
      const accB = byId.get(bId);
      if (!accB) return { ok: false, code: 'UNKNOWN_ACCOUNT_B' };
      if (aId > 0 && aId === bId) return { ok: false, code: 'SAME_ACCOUNT' };
      if (!opts.allowUnlogged && !accB.logged) {
        return { ok: false, code: 'ACCOUNT_B_NOT_LOGGED_IN', accountId: bId, accountName: accB.name };
      }
      return { ok: true, accountA: byId.get(aId) || null, accountB: accB };
    }

    if (!(aId > 0) || !(bId > 0)) return { ok: false, code: 'MISSING_ACCOUNT' };
    if (aId === bId) return { ok: false, code: 'SAME_ACCOUNT' };
    const accA = byId.get(aId);
    const accB = byId.get(bId);
    if (!accA || !accB) return { ok: false, code: 'UNKNOWN_ACCOUNT' };
    if (!opts.allowUnlogged) {
      if (!accA.logged) return { ok: false, code: 'ACCOUNT_A_NOT_LOGGED_IN', accountId: aId, accountName: accA.name };
      if (!accB.logged) return { ok: false, code: 'ACCOUNT_B_NOT_LOGGED_IN', accountId: bId, accountName: accB.name };
    }
    return { ok: true, accountA: accA, accountB: accB };
  }

  /**
   * Split Account A's draft into selectable paragraph/section blocks without splitting inside fenced code blocks.
   */
  function splitDraftBlocks(text, selected = true) {
    const clean = String(text || '').replace(/\r\n/g, '\n').trim();
    if (!clean) return [];

    const lines = clean.split('\n');
    const chunks = [];
    let buf = [];
    let inFence = false;
    let fenceChar = '';

    function flush() {
      const joined = buf.join('\n').trim();
      if (joined) chunks.push(joined);
      buf = [];
    }

    for (let i = 0; i < lines.length; i++) {
      const line = lines[i];
      const trimmed = line.trim();
      const fenceMatch = trimmed.match(/^(`{3,}|~{3,})/);
      if (fenceMatch) {
        if (!inFence) {
          inFence = true;
          fenceChar = fenceMatch[1][0];
        } else if (trimmed[0] === fenceChar) {
          inFence = false;
          fenceChar = '';
        }
        buf.push(line);
        continue;
      }

      if (!inFence && trimmed === '') {
        flush();
        continue;
      }

      if (!inFence && /^#{1,4}\s+/.test(trimmed) && buf.length > 0) {
        flush();
      }
      buf.push(line);
    }
    flush();

    return chunks.map((chunk, idx) => ({
      id: 'blk_' + (idx + 1),
      text: chunk,
      selected
    }));
  }

  function composeSelectedExcerpt(blocks, useCustomExcerpt, customExcerpt) {
    if (useCustomExcerpt) {
      return String(customExcerpt || '').trim();
    }
    if (!Array.isArray(blocks) || blocks.length === 0) return '';
    return blocks
      .filter((b) => b && b.selected && String(b.text || '').trim())
      .map((b) => String(b.text).trim())
      .join('\n\n')
      .trim();
  }

  function buildReviewPrompt(params) {
    const lang = params && params.lang === 'en' ? 'en' : 'zh';
    const originalPrompt = String((params && params.originalPrompt) || '').trim();
    const includeOriginalPrompt = params && params.includeOriginalPrompt !== false;
    const excerpt = String((params && params.excerpt) || '').trim();
    const focus = String((params && params.reviewFocus) || '').trim();

    if (lang === 'en') {
      const parts = [
        'Please perform a single-round independent review of the draft content selected by the user below. Do not ask multi-turn follow-up questions; give clear, actionable conclusions directly.'
      ];
      if (includeOriginalPrompt && originalPrompt) {
        parts.push('【Original Task】\n' + originalPrompt);
      }
      parts.push('【Draft Excerpt Selected for Review】\n' + excerpt);
      parts.push(
        '【Review Focus】\n' +
        (focus || 'Point out factual/logical issues, omissions, unclear wording, and provide concrete revision suggestions.')
      );
      parts.push('Please structure your response into: 1) Key Issues & Risks, 2) Specific Edits, 3) Suggested Revised Version (if applicable).');
      return parts.join('\n\n');
    }

    const parts = [
      '请对以下由用户勾选提交的草稿内容做一轮独立复核。无需反问或多轮追问，请直接给出清晰、可执行的结论。'
    ];
    if (includeOriginalPrompt && originalPrompt) {
      parts.push('【原始任务】\n' + originalPrompt);
    }
    parts.push('【待复核的草稿片段】\n' + excerpt);
    parts.push(
      '【复核重点】\n' +
      (focus || '请检查事实与逻辑漏洞、遗漏点、措辞不清之处，并给出具体修改建议。')
    );
    parts.push('请按以下结构输出：1）主要问题与遗漏；2）具体修改建议；3）可直接采用的改进版（如适用）。');
    return parts.join('\n\n');
  }

  function extractResultText(res) {
    if (typeof res === 'string') return res;
    if (res && typeof res.text === 'string') return res.text;
    return '';
  }

  function formatHostError(err, lang) {
    const isEn = lang === 'en';
    const code = String((err && err.code) || '').toUpperCase();
    const rawMsg = String((err && err.message) || err || '');

    const map = {
      CANCELLED: {
        zh: '已手动取消本次请求',
        en: 'Request cancelled by user',
        canPeek: false
      },
      NOT_LOGGED_IN: {
        zh: '该账号尚未登录 Muse，请先查看该账号页面完成登录',
        en: 'This account is not signed in to Muse. Peek its page to sign in first.',
        canPeek: true
      },
      COMPOSER_NOT_FOUND: {
        zh: '未找到该账号旁聊输入框，可点“查看旁聊”确认页面状态后重试',
        en: 'Could not find the side-chat input box. Peek the side-chat page and retry.',
        canPeek: true
      },
      NOT_IN_SIDE_CHAT: {
        zh: '未进入独立旁聊页（/thread/...），为保护主会话已拦截发送',
        en: 'Refused to send outside side-chat (/thread/...) to protect the main chat.',
        canPeek: true
      },
      TIMEOUT: {
        zh: '等待回复超时，可保留另一侧结果并单独重试当前账号',
        en: 'Response timed out. The other side is preserved; you can retry this side alone.',
        canPeek: true
      },
      HOST_TOO_OLD: {
        zh: '当前宿主版本不支持多账号独立旁聊通道，请升级至 Android ≥ 1.8.0-rc.1 / Windows ≥ 1.5.0-rc.1 / iOS ≥ 1.4.0-rc.1',
        en: 'Host version does not support multi-account side-chat. Upgrade to Android ≥ 1.8.0-rc.1 / Windows ≥ 1.5.0-rc.1 / iOS ≥ 1.4.0-rc.1.',
        canPeek: false
      },
      NO_HOST: {
        zh: '无法连接旁聊，请返回后重试。',
        en: 'Side-chat unavailable. Go back and try again.',
        canPeek: false
      },
      SAME_ACCOUNT: {
        zh: '账号 A 与账号 B 不能是同一个账号，请选择两个不同的账号',
        en: 'Account A and Account B must be two different accounts.',
        canPeek: false
      },
      MISSING_ACCOUNT: {
        zh: '请先选择两个不同的 Muse 账号',
        en: 'Please select two different Muse accounts first.',
        canPeek: false
      },
      MISSING_ACCOUNT_A: {
        zh: '请先选择账号 A',
        en: 'Please select Account A first.',
        canPeek: false
      },
      MISSING_ACCOUNT_B: {
        zh: '请先选择账号 B',
        en: 'Please select Account B first.',
        canPeek: false
      },
      ACCOUNT_A_NOT_LOGGED_IN: {
        zh: '账号 A 尚未登录，请先查看该账号登录页或更换账号',
        en: 'Account A is not signed in. Peek its page to sign in or pick another account.',
        canPeek: true
      },
      ACCOUNT_B_NOT_LOGGED_IN: {
        zh: '账号 B 尚未登录，请先查看该账号登录页或更换账号',
        en: 'Account B is not signed in. Peek its page to sign in or pick another account.',
        canPeek: true
      },
      UNKNOWN_ACCOUNT: {
        zh: '原账号已不可用，请重新选择账号。',
        en: 'The original account is unavailable. Select a different account.',
        canPeek: false
      },
      EMPTY_PROMPT: {
        zh: '请先输入要对比或起草的问题内容',
        en: 'Please enter a prompt first.',
        canPeek: false
      },
      EMPTY_EXCERPT: {
        zh: '请至少勾选一段要交给账号 B 复核的内容',
        en: 'Select at least one block (or enter custom text) to send to Account B.',
        canPeek: false
      }
    };

    if (map[code]) {
      return {
        code,
        message: isEn ? map[code].en : map[code].zh,
        canPeek: map[code].canPeek
      };
    }

    return {
      code: code || 'FUEL_ERROR',
      message: rawMsg || (isEn ? 'Request failed' : '请求失败，请稍后单独重试'),
      canPeek: true
    };
  }

  function createEmptySide() {
    return {
      status: 'idle',
      text: '',
      error: '',
      errorCode: '',
      canPeekError: false,
      requestId: '',
      startedAt: 0,
      durationMs: 0,
      accountId: 0,
      accountName: ''
    };
  }

  function exportSessionMarkdown(session, lang) {
    const isEn = lang === 'en';
    const mode = session.mode === 'review' ? 'review' : 'compare';
    const ts = session.updatedAt || session.createdAt || Date.now();
    const dateStr = new Date(ts).toISOString().replace('T', ' ').slice(0, 19);
    const nameA = session.accountAName || (isEn ? 'Account A' : '账号 A');
    const nameB = session.accountBName || (isEn ? 'Account B' : '账号 B');

    const lines = [];
    if (isEn) {
      lines.push(mode === 'review' ? '# Dual-Account Single-Round Review' : '# Dual-Account Side-by-Side Comparison');
      lines.push('');
      lines.push(`- **Mode**: ${mode === 'review' ? 'Single-Round Review (A Draft → B Review)' : 'Side-by-Side Compare (A vs B)'}`);
      lines.push(`- **Time**: ${dateStr}`);
      lines.push(`- **Account A**: ${nameA}`);
      lines.push(`- **Account B**: ${nameB}`);
      lines.push('');
      lines.push('## Prompt');
      lines.push('');
      lines.push(session.prompt || '_Empty_');
      lines.push('');
      lines.push(`## Account A (${nameA})${mode === 'review' ? ' — Draft' : ''}`);
      lines.push('');
      lines.push(session.sideAText || '_No response_');
      if (mode === 'review') {
        lines.push('');
        lines.push('## Selected Content Sent to Account B');
        lines.push('');
        if (session.reviewFocus) {
          lines.push(`> **Review Focus**: ${session.reviewFocus}`);
          lines.push('');
        }
        lines.push(session.lastSentToB || '_Not sent yet_');
      }
      lines.push('');
      lines.push(`## Account B (${nameB})${mode === 'review' ? ' — Single-Round Review' : ''}`);
      lines.push('');
      lines.push(session.sideBText || '_No response_');
      if (session.finalText && String(session.finalText).trim()) {
        lines.push('');
        const srcLabel = session.finalSource === 'A' ? nameA : session.finalSource === 'B' ? nameB : 'Edited Final';
        lines.push(`## Final Draft (${srcLabel})`);
        lines.push('');
        lines.push(String(session.finalText).trim());
      }
    } else {
      lines.push(mode === 'review' ? '# 双号单轮复核记录' : '# 双号同题对比记录');
      lines.push('');
      lines.push(`- **模式**：${mode === 'review' ? '单轮复核（A 起草 → 用户勾选 → B 复核）' : '同题并行对比（A / B 独立作答）'}`);
      lines.push(`- **时间**：${dateStr}`);
      lines.push(`- **账号 A**：${nameA}`);
      lines.push(`- **账号 B**：${nameB}`);
      lines.push('');
      lines.push('## 提问内容');
      lines.push('');
      lines.push(session.prompt || '（空）');
      lines.push('');
      lines.push(`## 账号 A（${nameA}）${mode === 'review' ? ' · 初稿' : ''}`);
      lines.push('');
      lines.push(session.sideAText || '（暂无输出）');
      if (mode === 'review') {
        lines.push('');
        lines.push('## 用户勾选交给账号 B 的内容');
        lines.push('');
        if (session.reviewFocus) {
          lines.push(`> **复核重点**：${session.reviewFocus}`);
          lines.push('');
        }
        lines.push(session.lastSentToB || '（尚未提交给 B）');
      }
      lines.push('');
      lines.push(`## 账号 B（${nameB}）${mode === 'review' ? ' · 单轮复核' : ''}`);
      lines.push('');
      lines.push(session.sideBText || '（暂无输出）');
      if (session.finalText && String(session.finalText).trim()) {
        lines.push('');
        const srcLabel = session.finalSource === 'A' ? nameA : session.finalSource === 'B' ? nameB : '手动合并定稿';
        lines.push(`## 选定最终稿（${srcLabel}）`);
        lines.push('');
        lines.push(String(session.finalText).trim());
      }
    }

    return lines.join('\n') + '\n';
  }

  function buildExportFilename(session) {
    const mode = session && session.mode === 'review' ? 'dual-review' : 'dual-compare';
    const d = new Date((session && (session.updatedAt || session.createdAt)) || Date.now());
    const pad = (n) => String(n).padStart(2, '0');
    const stamp =
      d.getFullYear() +
      pad(d.getMonth() + 1) +
      pad(d.getDate()) +
      '-' +
      pad(d.getHours()) +
      pad(d.getMinutes());
    return `${mode}-${stamp}.md`;
  }

  function createStorageAdapter(host, fallbackStorage) {
    const fb = fallbackStorage || (!host && typeof localStorage !== 'undefined' ? localStorage : null);
    return {
      async getJson(key, defaultValue) {
        try {
          let raw = null;
          if (host && host.storage && typeof host.storage.get === 'function') {
            raw = await Promise.resolve(host.storage.get(key));
          } else if (fb && typeof fb.getItem === 'function') {
            raw = fb.getItem('dr_' + key);
          }
          if (!raw) return defaultValue;
          return JSON.parse(raw);
        } catch (_) {
          return defaultValue;
        }
      },
      async setJson(key, value) {
        try {
          const raw = JSON.stringify(value);
          if (host && host.storage && typeof host.storage.set === 'function') {
            return (await Promise.resolve(host.storage.set(key, raw))) !== false;
          } else if (fb && typeof fb.setItem === 'function') {
            fb.setItem('dr_' + key, raw);
          } else return false;
          return true;
        } catch (_) {
          return false;
        }
      }
    };
  }

  function upsertHistory(list, record, maxItems) {
    const cap = maxItems || MAX_HISTORY;
    const base = Array.isArray(list) ? list.filter((x) => x && x.id && x.id !== record.id) : [];
    const next = [record, ...base];
    return next.slice(0, cap);
  }

  function createSessionController(deps) {
    const getHost = deps.getHost;
    const onChange = typeof deps.onChange === 'function' ? deps.onChange : function () {};
    const onHistorySaved = typeof deps.onHistorySaved === 'function' ? deps.onHistorySaved : function () {};
    const onStorageError = typeof deps.onStorageError === 'function' ? deps.onStorageError : function () {};
    let storageFailed = false;
    const nowFn = typeof deps.now === 'function' ? deps.now : () => Date.now();
    const storage = createStorageAdapter(deps.hostForStorage || getHost(), deps.fallbackStorage);

    let tokenSeq = 1;
    let released = false;
    let historyQueue = Promise.resolve();
    let pendingSave = null;
    let detachedSessionId = '';
    const pendingRecords = new Map();

    const state = {
      lang: deps.lang === 'en' ? 'en' : 'zh',
      sessionId: '',
      manualDraft: false,
      mode: 'compare',
      prompt: '',
      reviewFocus: deps.lang === 'en' ? PRESETS[0].reviewFocusEn : PRESETS[0].reviewFocusZh,
      includeOriginalPrompt: true,
      newChat: true,
      accountAId: 0,
      accountBId: 0,
      capability: checkHostCapability(getHost()),
      sideA: createEmptySide(),
      sideB: createEmptySide(),
      reviewBlocks: [],
      useCustomExcerpt: false,
      customExcerpt: '',
      lastSentToB: '',
      finalSource: '',
      finalText: '',
      history: [],
      bannerError: null
    };

    function emit() {
      onChange(getSnapshot());
    }

    function getSnapshot() {
      return {
        ...state,
        capability: {
          ...state.capability,
          accounts: state.capability.accounts.slice(),
          loggedAccounts: state.capability.loggedAccounts.slice()
        },
        sideA: { ...state.sideA },
        sideB: { ...state.sideB },
        reviewBlocks: state.reviewBlocks.map((b) => ({ ...b })),
        history: state.history.slice()
      };
    }

    function findAccountName(id) {
      const acc = state.capability.accounts.find((a) => a.id === Number(id));
      return acc ? acc.name : (id > 0 ? ('Account ' + id) : '');
    }

    function refreshCapability(savedAId, savedBId) {
      state.capability = checkHostCapability(getHost());
      // Defaults belong to a fresh page only. Never replace a saved, removed or
      // explicitly cleared account just because another login is available.
      if (!state.sessionId && (savedAId != null || savedBId != null)) {
        state.accountAId = Number(savedAId) || 0;
        state.accountBId = Number(savedBId) || 0;
      }
      const code = state.capability.supported && (state.sessionId || (state.accountAId && state.accountBId)) &&
        validateAccountPair(state.accountAId, state.accountBId, state.capability.accounts).code;
      state.bannerError = code ? formatHostError({ code }, state.lang) : null;
      emit();
      return state.capability;
    }

    async function init() {
      const prefs = await storage.getJson(STORAGE_KEYS.PREFS, null);
      if (prefs && typeof prefs === 'object') {
        if (!deps.lang && (prefs.lang === 'zh' || prefs.lang === 'en')) state.lang = prefs.lang;
        if (prefs.mode === 'compare' || prefs.mode === 'review') state.mode = prefs.mode;
        if (typeof prefs.newChat === 'boolean') state.newChat = prefs.newChat;
        if (typeof prefs.includeOriginalPrompt === 'boolean') {
          state.includeOriginalPrompt = prefs.includeOriginalPrompt;
        }
      }
      state.reviewFocus = state.lang === 'en' ? PRESETS[0].reviewFocusEn : PRESETS[0].reviewFocusZh;
      const hist = await storage.getJson(STORAGE_KEYS.HISTORY, []);
      state.history = Array.isArray(hist) ? hist.filter(h => h && typeof h.id === 'string' && typeof h.prompt === 'string' && typeof h.sideAText === 'string' && typeof h.sideBText === 'string').slice(0, MAX_HISTORY) : [];
      const pair = prefs && (prefs.accountAId != null || prefs.accountBId != null)
        ? prefs : selectDefaultAccounts(state.capability.loggedAccounts);
      refreshCapability(pair.accountAId, pair.accountBId);
      return getSnapshot();
    }

    async function persistPrefs() {
      await storage.setJson(STORAGE_KEYS.PREFS, {
        lang: state.lang,
        mode: state.mode,
        newChat: state.newChat,
        includeOriginalPrompt: state.includeOriginalPrompt,
        accountAId: state.accountAId,
        accountBId: state.accountBId
      });
    }

    // The bridge stores the entire list. Always derive the next list from the last
    // successful write, even when the two replies arrive in the same tick.
    function updateHistory(transform, record) {
      historyQueue = historyQueue.then(async () => {
        const next = transform(state.history);
        if (!await storage.setJson(STORAGE_KEYS.HISTORY, next)) {
          if (!storageFailed) onStorageError();
          storageFailed = true;
          emit();
          return false;
        }
        storageFailed = false;
        state.history = next;
        if (record) onHistorySaved(record);
        emit();
        return true;
      });
      return historyQueue;
    }

    function cancelPendingSave() {
      if (pendingSave !== null) clearTimeout(pendingSave);
      pendingSave = null;
    }

    function flushHistory() {
      if (pendingSave !== null) saveCurrentToHistory();
      return historyQueue;
    }

    function scheduleHistorySave() {
      if (!state.sessionId || state.sessionId === detachedSessionId) return;
      cancelPendingSave();
      const id = state.sessionId;
      pendingSave = setTimeout(() => {
        pendingSave = null;
        if (state.sessionId === id) saveCurrentToHistory();
      }, 150);
    }

    function saveCurrentToHistory() {
      cancelPendingSave();
      if (!state.sessionId || state.sessionId === detachedSessionId) return;
      const record = {
        id: state.sessionId,
        mode: state.mode,
        manualDraft: state.manualDraft,
        createdAt: nowFn(),
        updatedAt: nowFn(),
        prompt: state.prompt,
        reviewFocus: state.reviewFocus,
        includeOriginalPrompt: state.includeOriginalPrompt,
        accountAId: state.accountAId,
        accountBId: state.accountBId,
        accountAName: state.sideA.accountName || findAccountName(state.accountAId),
        accountBName: state.sideB.accountName || findAccountName(state.accountBId),
        sideAText: state.sideA.text,
        sideAStatus: state.sideA.status,
        sideBText: state.sideB.text,
        sideBStatus: state.sideB.status,
        reviewSelection: state.reviewBlocks.map(block => block.selected),
        reviewExcerpt: composeSelectedExcerpt(state.reviewBlocks, state.useCustomExcerpt, state.customExcerpt),
        useCustomExcerpt: state.useCustomExcerpt,
        customReviewExcerpt: state.customExcerpt,
        lastSentToB: state.lastSentToB,
        finalSource: state.finalSource,
        finalText: state.finalText
      };
      // Switching away and back can happen before the bridge acknowledges a
      // save. That must not restore an older, more permissive block selection.
      pendingRecords.set(record.id, record);
      return updateHistory(list => {
        const previous = list.find(item => item.id === record.id);
        if (previous) record.createdAt = previous.createdAt;
        return upsertHistory(list, record, MAX_HISTORY);
      }, record).finally(() => {
        if (pendingRecords.get(record.id) === record) pendingRecords.delete(record.id);
      });
    }

    async function removeHistory(matches) {
      // The result may still be streaming. Keep it visible but don't let a
      // late completion or an edit recreate a record the user just deleted.
      const current = state.sessionId;
      const removingCurrent = current && matches(current);
      if (removingCurrent) {
        cancelPendingSave();
        detachedSessionId = current;
      }
      const ok = await updateHistory(list => list.filter(item => !matches(item.id)));
      if (!ok && removingCurrent && detachedSessionId === current) detachedSessionId = '';
      return ok;
    }

    function deleteHistoryItem(id) {
      return removeHistory(itemId => itemId === id);
    }

    function clearHistory() {
      return removeHistory(() => true);
    }

    function loadHistoryItem(id) {
      flushHistory();
      const rec = pendingRecords.get(id) || state.history.find((h) => h.id === id);
      if (!rec || id === detachedSessionId) return false;
      if (state.sessionId === id) {
        refreshCapability();
        return true;
      }
      cancelAll();
      state.manualDraft = !!rec.manualDraft;
      state.sessionId = rec.id;
      state.accountAId = Number(rec.accountAId) || 0;
      state.accountBId = Number(rec.accountBId) || 0;
      state.includeOriginalPrompt = rec.includeOriginalPrompt === true;
      state.mode = rec.mode === 'review' ? 'review' : 'compare';
      state.prompt = rec.prompt || '';
      state.reviewFocus = typeof rec.reviewFocus === 'string' ? rec.reviewFocus : (state.lang === 'en' ? PRESETS[0].reviewFocusEn : PRESETS[0].reviewFocusZh);
      state.sideA = {
        ...createEmptySide(),
        status: restoredStatus(rec.sideAStatus, rec.sideAText),
        text: rec.sideAText || '',
        accountId: state.manualDraft ? 0 : state.accountAId,
        accountName: rec.accountAName || ''
      };
      state.sideB = {
        ...createEmptySide(),
        status: restoredStatus(rec.sideBStatus, rec.sideBText),
        text: rec.sideBText || '',
        accountId: state.accountBId,
        accountName: rec.accountBName || ''
      };
      state.reviewBlocks = state.mode === 'review' ? splitDraftBlocks(state.sideA.text, false) : [];
      if (Array.isArray(rec.reviewSelection)) {
        state.reviewBlocks.forEach((block, i) => { block.selected = rec.reviewSelection[i] === true; });
      } else {
        // Legacy records stored the excerpt only. Consume matches once, in order,
        // and never split fenced code at a blank line.
        const saved = splitDraftBlocks(rec.reviewExcerpt ?? rec.lastSentToB ?? '');
        let index = 0;
        for (const block of state.reviewBlocks) {
          if (saved[index]?.text === block.text) {
            block.selected = true;
            index++;
          }
        }
      }
      state.useCustomExcerpt = rec.useCustomExcerpt ?? !!rec.customReviewExcerpt;
      state.customExcerpt = rec.customReviewExcerpt || '';
      state.lastSentToB = rec.lastSentToB || '';
      state.finalSource = rec.finalSource || '';
      state.finalText = rec.finalText || '';
      refreshCapability();
      return true;
    }

    function restoredStatus(status, text) {
      if (status === 'running') return 'cancelled';
      return status || (text ? 'done' : 'idle');
    }

    function resetResults() {
      flushHistory();
      cancelAll();
      state.manualDraft = false;
      state.sessionId = '';
      state.sideA = createEmptySide();
      state.sideB = createEmptySide();
      state.reviewBlocks = [];
      state.useCustomExcerpt = false;
      state.customExcerpt = '';
      state.lastSentToB = '';
      state.finalSource = '';
      state.finalText = '';
      state.bannerError = null;
    }

    function setField(field, value) {
      if (field === 'mode' && (value === 'compare' || value === 'review')) {
        if (state.mode !== value) resetResults();
        state.mode = value;
        state.bannerError = null;
        void persistPrefs();
      } else if (field === 'lang' && (value === 'zh' || value === 'en')) {
        if (state.reviewFocus === PRESETS[0].reviewFocusEn || state.reviewFocus === PRESETS[0].reviewFocusZh) {
          state.reviewFocus = value === 'en' ? PRESETS[0].reviewFocusEn : PRESETS[0].reviewFocusZh;
        }
        state.lang = value;
        void persistPrefs();
      } else if (field === 'prompt') {
        if (state.prompt !== String(value || '') && state.sessionId) resetResults();
        state.bannerError = null;
        state.prompt = String(value || '');
      } else if (field === 'reviewFocus') {
        state.reviewFocus = String(value || '');
      } else if (field === 'newChat') {
        state.newChat = !!value;
        void persistPrefs();
      } else if (field === 'includeOriginalPrompt') {
        state.includeOriginalPrompt = !!value;
        void persistPrefs();
      } else if (field === 'accountAId') {
        if (state.accountAId !== (Number(value) || 0)) resetResults();
        state.accountAId = Number(value) || 0;
        state.bannerError = null;
        void persistPrefs();
      } else if (field === 'accountBId') {
        if (state.accountBId !== (Number(value) || 0)) resetResults();
        state.accountBId = Number(value) || 0;
        state.bannerError = null;
        void persistPrefs();
      } else if (field === 'useCustomExcerpt') {
        state.useCustomExcerpt = !!value;
        if (state.useCustomExcerpt && !state.customExcerpt) {
          state.customExcerpt = composeSelectedExcerpt(state.reviewBlocks, false, '');
        }
      } else if (field === 'customExcerpt') {
        state.customExcerpt = String(value || '');
      }
      if (['reviewFocus', 'includeOriginalPrompt', 'useCustomExcerpt', 'customExcerpt'].includes(field)) {
        state.bannerError = null;
        scheduleHistorySave();
      }
      emit();
    }

    function swapAccounts() {
      resetResults();
      [state.accountAId, state.accountBId] = [state.accountBId, state.accountAId];
      state.bannerError = null;
      void persistPrefs();
      emit();
    }

    function toggleReviewBlock(blockId, selected) {
      state.reviewBlocks = state.reviewBlocks.map((b) =>
        b.id === blockId ? { ...b, selected: typeof selected === 'boolean' ? selected : !b.selected } : b
      );
      state.bannerError = null;
      scheduleHistorySave();
      emit();
    }

    function setAllReviewBlocks(selected) {
      state.reviewBlocks = state.reviewBlocks.map((b) => ({ ...b, selected: !!selected }));
      state.bannerError = null;
      scheduleHistorySave();
      emit();
    }

    function setManualDraftForReview(text) {
      const draft = String(text || '');
      if (!draft.trim() || busy()) return false;
      startSession('review');
      state.manualDraft = true;
      state.sideA.status = 'done';
      state.sideA.text = draft;
      state.reviewBlocks = splitDraftBlocks(draft, false);
      emit();
      saveCurrentToHistory();
      return true;
    }

    function chooseFinal(source, customText) {
      if (source === 'A') {
        state.finalSource = 'A';
        state.finalText = state.sideA.text || '';
      } else if (source === 'B') {
        state.finalSource = 'B';
        state.finalText = state.sideB.text || '';
      } else {
        state.finalSource = 'custom';
        state.finalText = String(customText != null ? customText : state.finalText || '');
      }
      emit();
      if (source === 'custom') scheduleHistorySave();
      else saveCurrentToHistory();
    }

    function busy() {
      return state.sideA.status === 'running' || state.sideB.status === 'running';
    }

    function cancelSide(side) {
      const slot = state['side' + side];
      if (!slot || slot.status !== 'running') return;
      const requestId = slot.requestId;
      slot.requestId = '';
      slot.status = 'cancelled';
      slot.durationMs = Math.max(0, nowFn() - slot.startedAt);
      slot.error = formatHostError({ code: 'CANCELLED' }, state.lang).message;
      slot.errorCode = 'CANCELLED';
      try {
        if (requestId) getHost()?.textChannel?.cancel?.(requestId);
      } catch (_) {}
      saveCurrentToHistory();
      emit();
    }

    function cancelAll() {
      cancelSide('A');
      cancelSide('B');
    }

    function startSession(mode) {
      resetResults();
      state.mode = mode;
      state.sessionId = 'sess_' + nowFn() + '_' + tokenSeq++;
    }

    function checkPair() {
      const cap = state.capability = checkHostCapability(getHost());
      if (!cap.supported) return cap.reason;
      return validateAccountPair(state.accountAId, state.accountBId, cap.accounts).code;
    }

    function blocked(code) {
      state.bannerError = formatHostError({ code }, state.lang);
      emit();
      return { ok: false, code };
    }

    // Each attempt owns a fresh slot from before warm-up until its last event.
    // A cancelled or replaced slot must never send, accept a chunk or commit a result.
    function prepare(side) {
      const accountId = state['account' + side + 'Id'];
      const slot = { ...createEmptySide(), status: 'running', accountId,
        accountName: findAccountName(accountId), startedAt: nowFn() };
      state['side' + side] = slot;
      return { side, slot, current: () => state['side' + side] === slot && slot.status === 'running' };
    }

    async function send({ side, slot, current }, prompt, newChat, failure, excerpt) {
      if (!current()) return { ok: false, stale: true };
      let result;
      try {
        if (failure) throw failure;
        const pending = getHost().textChannel.send(slot.accountId, prompt, {
          newChat,
          onChunk(text) {
            if (!current()) return;
            slot.text = String(text || '');
            emit();
          }
        });
        if (excerpt) state.lastSentToB = excerpt;
        slot.requestId = String(pending.requestId || '');
        const reply = await pending;
        if (!current()) return { ok: false, stale: true };
        slot.text = extractResultText(reply) || slot.text;
        slot.status = 'done';
        if (side === 'A' && state.mode === 'review') {
          state.reviewBlocks = splitDraftBlocks(slot.text, false);
        }
        result = { ok: true, text: slot.text };
      } catch (err) {
        if (!current()) return { ok: false, stale: true };
        const info = formatHostError(err, state.lang);
        slot.status = info.code === 'CANCELLED' ? 'cancelled' : 'error';
        slot.error = info.message;
        slot.errorCode = info.code;
        slot.canPeekError = info.canPeek;
        result = { ok: false, code: info.code, error: info.message };
      }
      slot.requestId = '';
      slot.durationMs = Math.max(0, nowFn() - slot.startedAt);
      emit();
      saveCurrentToHistory();
      return result;
    }

    async function run(sides, prompt, newMode, excerpt) {
      if (released || busy()) return { ok: false, code: released ? 'RELEASED' : 'BUSY' };
      if (!prompt) return blocked('EMPTY_PROMPT');
      const invalid = checkPair();
      if (invalid) return blocked(invalid);
      if (newMode) startSession(newMode);
      state.bannerError = null;
      const jobs = sides.map(prepare);
      const newChat = state.newChat;
      emit();
      let failure;
      try {
        const warm = await getHost().textChannel.warmUp?.(jobs.map(job => job.slot.accountId));
        if (warm?.ok === false) failure = { code: 'NO_HOST' };
      } catch (err) {
        failure = err || { code: 'NO_HOST' };
      }
      if (!jobs.some(job => job.current())) return { ok: false, code: 'CANCELLED' };
      if (excerpt && prompt !== reviewRequest().prompt) {
        cancelSide('B');
        return { ok: false, code: 'CANCELLED' };
      }
      const changed = checkPair();
      if (changed) failure = { code: changed };
      const [a, b] = await Promise.all(jobs.map(job => send(job, prompt, newChat, failure, excerpt)));
      return jobs.length === 1 ? a : { ok: a.ok || b.ok, sideA: a, sideB: b };
    }

    function runCompare() {
      return run(['A', 'B'], state.prompt.trim(), 'compare');
    }

    function runReviewDraft() {
      return run(['A'], state.prompt.trim(), 'review');
    }

    function reviewRequest() {
      const excerpt = composeSelectedExcerpt(state.reviewBlocks, state.useCustomExcerpt, state.customExcerpt);
      const prompt = buildReviewPrompt({ lang: state.lang, originalPrompt: state.prompt,
        includeOriginalPrompt: state.includeOriginalPrompt, excerpt, reviewFocus: state.reviewFocus });
      return { excerpt, prompt };
    }

    async function runReviewByB() {
      const { excerpt, prompt } = reviewRequest();
      if (state.mode !== 'review' || state.sideA.status !== 'done' || !excerpt) return blocked('EMPTY_EXCERPT');
      return run(['B'], prompt, null, excerpt);
    }

    async function retrySide(side) {
      const slot = state['side' + side];
      if (!state.sessionId || !slot || !['error', 'cancelled'].includes(slot.status)) {
        return { ok: false, code: 'NO_RETRY' };
      }
      if (state.mode === 'review') return side === 'B' ? runReviewByB() : runReviewDraft();
      return run([side], state.prompt.trim());
    }

    function exportCurrentMarkdown() {
      return exportSessionMarkdown(
        {
          mode: state.mode,
          createdAt: nowFn(),
          updatedAt: nowFn(),
          prompt: state.prompt,
          reviewFocus: state.reviewFocus,
          accountAName: state.manualDraft ? (state.lang === 'en' ? 'Pasted draft' : '手动初稿') :
            state.sideA.accountName || findAccountName(state.accountAId),
          accountBName: state.sideB.accountName || findAccountName(state.accountBId),
          sideAText: state.sideA.text,
          sideBText: state.sideB.text,
          lastSentToB: state.lastSentToB,
          finalSource: state.finalSource,
          finalText: state.finalText
        },
        state.lang
      );
    }

    function release() {
      if (released) return;
      released = true;
      flushHistory();
      cancelAll();
      const host = getHost();
      try {
        if (host && host.textChannel && typeof host.textChannel.release === 'function') {
          host.textChannel.release();
        }
      } catch (_) {}
    }

    return {
      init,
      getSnapshot,
      refreshCapability,
      setField,
      swapAccounts,
      toggleReviewBlock,
      setAllReviewBlocks,
      setManualDraftForReview,
      chooseFinal,
      runCompare,
      runReviewDraft,
      runReviewByB,
      retrySide,
      cancelSide,
      cancelAll,
      exportCurrentMarkdown,
      flushHistory,
      loadHistoryItem,
      deleteHistoryItem,
      clearHistory,
      release
    };
  }

  return {
    MIN_HOST_VERSIONS,
    STORAGE_KEYS,
    MAX_HISTORY,
    PRESETS,
    normalizeAccounts,
    checkHostCapability,
    selectDefaultAccounts,
    validateAccountPair,
    splitDraftBlocks,
    composeSelectedExcerpt,
    buildReviewPrompt,
    formatHostError,
    exportSessionMarkdown,
    buildExportFilename,
    upsertHistory,
    createSessionController
  };
});
