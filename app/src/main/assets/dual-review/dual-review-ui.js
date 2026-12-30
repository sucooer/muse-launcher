(() => {
  'use strict';
  const Core = window.DualReviewCore;
  if (!Core) return;

  const strings = {
    zh: {
      compare: '同题对比', review: '单轮复核', history: n => '历史 ' + n, historyTitle: '本地历史',
      a: '账号 A', b: '账号 B', draftA: '起草 A', reviewB: '复核 B', swap: '交换账号',
      newChat: '每次新开旁聊', refresh: '刷新账号', selectAccount: '选择账号', signedOut: '未登录',
      promptCompare: '输入一个问题，由两个账号分别回答', promptReview: '输入起草任务，或粘贴已有初稿',
      runCompare: '同时发送', runDraft: '开始起草', pasteDraft: '粘贴初稿', stop: '停止',
      all: '全选', none: '全不选', custom: '编辑引用', blocks: '按段选择', focus: '复核重点',
      include: '附带原问题', sendB: n => '交给 B 复核 · ' + n + ' 字', idle: '等待中', running: '生成中',
      done: '已完成', error: '失败', cancelled: '已取消', retry: '重试', peek: '查看旁聊', copy: '复制',
      choose: '选为定稿', empty: '还没有回答', final: '最终稿', useA: '采用 A', useB: '采用 B',
      merge: '合并编辑', favorite: '收藏定稿', copyMd: '复制 Markdown', export: '保存 Markdown',
      preview: '预览 Markdown', clear: '清空历史', remove: '删除', noAccounts: '没有可用账号',
      noHost: '宿主连接不可用，请返回后重试。', need2: '需要两个不同且已登录的账号。',
      copyFail: '复制失败', copied: '已复制', exportUnavailable: '文件保存不可用',
      favoriteUnavailable: '收藏不可用', storageError: '本地历史保存失败，请检查存储空间', noHistory: '暂无历史记录',
      dialogDraft: '粘贴初稿', applyDraft: '载入为初稿', manual: '手动初稿', selectBlocks: '选择复核段落', confirmClear: '确认清空',
      sourceA: '来自 A', sourceB: '来自 B', sourceCustom: '自编定稿', stopAll: '全部停止',
      modalMarkdown: 'Markdown 预览', closeHistory: '关闭历史', closePreview: '关闭预览', closeDraft: '关闭初稿',
      tabs: '结果页面', capability: '双号工具', copyFinal: '复制定稿', exportMarkdown: '保存 Markdown',
      previewMarkdown: '预览 Markdown'
    },
    en: {
      compare: 'Compare', review: 'Single review', history: n => 'History ' + n, historyTitle: 'Local history',
      a: 'Account A', b: 'Account B', draftA: 'Draft A', reviewB: 'Review B', swap: 'Swap accounts',
      newChat: 'New side-chat per run', refresh: 'Refresh accounts', selectAccount: 'Select account', signedOut: 'Signed out',
      promptCompare: 'Ask both accounts the same question', promptReview: 'Enter a drafting task or paste an existing draft',
      runCompare: 'Send to both', runDraft: 'Start draft', pasteDraft: 'Paste draft', stop: 'Stop',
      all: 'Select all', none: 'Clear selection', custom: 'Edit excerpt', blocks: 'Select blocks', focus: 'Review focus',
      include: 'Include original prompt', sendB: n => 'Send selected text to B · ' + n, idle: 'Idle', running: 'Working',
      done: 'Done', error: 'Failed', cancelled: 'Cancelled', retry: 'Retry', peek: 'Open side-chat', copy: 'Copy',
      choose: 'Use as final', empty: 'No answer yet', final: 'Final draft', useA: 'Use A', useB: 'Use B',
      merge: 'Combine and edit', favorite: 'Save final', copyMd: 'Copy Markdown', export: 'Save Markdown',
      preview: 'Preview Markdown', clear: 'Clear history', remove: 'Delete', noAccounts: 'No available accounts',
      noHost: 'Host connection unavailable. Return and retry.', need2: 'Two distinct signed-in accounts are required.',
      copyFail: 'Copy failed', copied: 'Copied', exportUnavailable: 'File saving is unavailable',
      favoriteUnavailable: 'Favorites unavailable', storageError: 'Could not save local history. Check available storage.',
      noHistory: 'No history yet', dialogDraft: 'Paste draft', applyDraft: 'Load as draft', manual: 'Pasted draft',
      selectBlocks: 'Select text for review', stopAll: 'Stop all', confirmClear: 'Confirm',
      sourceA: 'From A', sourceB: 'From B', sourceCustom: 'Custom final', modalMarkdown: 'Markdown preview',
      closeHistory: 'Close history', closePreview: 'Close preview', closeDraft: 'Close draft', tabs: 'Result panes',
      capability: 'Dual-account tool', copyFinal: 'Copy final', exportMarkdown: 'Save Markdown', previewMarkdown: 'Preview Markdown'
    }
  };
  const $ = id => document.getElementById(id);
  const setText = (id, value) => { const node = $(id); if (node) node.textContent = value; };
  const setHidden = (target, hidden) => {
    const node = typeof target === 'string' ? $(target) : target;
    if (node) node.classList.toggle('hidden', !!hidden);
  };
  let language = /^en/i.test(navigator.language || '') ? 'en' : 'zh';
  let controller = null;
  let host = null;
  let mobilePane = 'A';
  let initialized = false;
  let modalInvoker = null;
  let renderedAccounts = null;
  let confirmClear = false;
  let toastTimer = 0;
  const T = () => strings[language];

  function toast(message) {
    const node = $('toast');
    node.textContent = message;
    node.classList.remove('hidden');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => node.classList.add('hidden'), 2300);
  }
  async function copy(value) {
    if (!value) return false;
    try {
      if (navigator.clipboard && navigator.clipboard.writeText) {
        await navigator.clipboard.writeText(value);
        return true;
      }
    } catch (_) {}
    try {
      const input = document.createElement('textarea');
      input.value = value;
      input.style.position = 'fixed';
      input.style.opacity = '0';
      document.body.appendChild(input);
      input.select();
      const success = document.execCommand('copy');
      input.remove();
      return success;
    } catch (_) { return false; }
  }
  function setButton(id, label) {
    const node = $(id);
    if (!node) return;
    let target = node.querySelector('[data-button-label]');
    if (!target) {
      target = document.createElement('span');
      target.dataset.buttonLabel = '';
      node.appendChild(target);
    }
    target.textContent = label;
  }
  function showModal(id) {
    modalInvoker = document.activeElement;
    $('appRoot').inert = true;
    const modal = $(id);
    modal.classList.remove('hidden');
    const first = modal.querySelector('textarea:not([readonly])') || modal.querySelector('.icon');
    if (first) first.focus();
  }
  function hideModal(id) {
    $(id).classList.add('hidden');
    $('appRoot').inert = false;
    if (modalInvoker && modalInvoker.focus) modalInvoker.focus();
  }
  document.querySelectorAll('.modal-backdrop').forEach(modal => {
    modal.addEventListener('click', event => {
      if (event.target === modal) hideModal(modal.id);
    });
  });
  function dismissModal() {
    const modal = document.querySelector('.modal-backdrop:not(.hidden)');
    if (!modal) return false;
    hideModal(modal.id);
    return true;
  }
  document.addEventListener('keydown', event => {
    if (event.key === 'Escape') dismissModal();
  });

  function renderAccounts(snapshot, locked, t) {
    const accounts = snapshot.capability.accounts;
    // Keep an open picker stable across unrelated changes and streaming updates.
    const changed = !renderedAccounts || renderedAccounts.lang !== language ||
      renderedAccounts.list.length !== accounts.length || accounts.some((item, i) => {
        const prev = renderedAccounts.list[i];
        return item.id !== prev.id || item.name !== prev.name || item.logged !== prev.logged;
      });
    for (const key of ['A', 'B']) {
      const node = $('select' + key);
      if (changed) {
        node.replaceChildren(new Option(accounts.length ? t.selectAccount : t.noAccounts, '0'));
        for (const account of accounts) {
          const label = account.name + (account.logged ? '' : ' (' + t.signedOut + ')');
          const option = new Option(label, String(account.id));
          option.disabled = !account.logged;
          node.add(option);
        }
      }
      const id = Number(snapshot['account' + key + 'Id']);
      const value = accounts.some(a => a.id === id) ? String(id) : '0';
      if (node.value !== value) node.value = value;
      node.title = node.selectedOptions[0].textContent;
      node.disabled = locked || !accounts.length;
    }
    renderedAccounts = { lang: language, list: accounts };
  }
  function addButton(parent, label, action, className) {
    const node = document.createElement('button');
    node.type = 'button';
    node.className = className || '';
    node.textContent = label;
    node.addEventListener('click', action);
    parent.appendChild(node);
    return node;
  }
  function renderPresets(locked) {
    const row = $('presetRow');
    if (row.lang === language) {
      for (const chip of row.children) chip.disabled = locked;
      return;
    }
    row.lang = language;
    row.replaceChildren();
    Core.PRESETS.forEach(preset => {
      addButton(row, language === 'en' ? preset.labelEn : preset.labelZh, () => {
        mobilePane = 'A';
        controller.setField('mode', preset.mode);
        const prompt = language === 'en' ? preset.promptEn : preset.promptZh;
        if (prompt) controller.setField('prompt', prompt);
        controller.setField('reviewFocus', language === 'en' ? preset.reviewFocusEn : preset.reviewFocusZh);
        $('promptInput').focus();
      }, 'chip').disabled = locked;
    });
  }
  function isLogged(snapshot, id) {
    const account = snapshot.capability.accounts.find(item => item.id === Number(id));
    return !!(account && account.logged);
  }
  function complete(side) {
    return side.status === 'done' && !!side.text.trim();
  }
  function excerptFor(snapshot) {
    return Core.composeSelectedExcerpt(snapshot.reviewBlocks, snapshot.useCustomExcerpt, snapshot.customExcerpt);
  }
  function renderBlocks(blocks, locked) {
    const root = $('reviewBlockList');
    const current = Array.from(root.querySelectorAll('.block-item'));
    const same = current.length === blocks.length && current.every((item, index) =>
      item.dataset.blockId === blocks[index].id && item.querySelector('span').textContent === blocks[index].text);
    if (!same) {
      root.replaceChildren();
      blocks.forEach(block => {
        const item = document.createElement('label');
        item.className = 'block-item';
        item.dataset.blockId = block.id;
        const checkbox = document.createElement('input');
        checkbox.type = 'checkbox';
        checkbox.setAttribute('aria-label', block.text.slice(0, 80));
        checkbox.addEventListener('change', () => controller.toggleReviewBlock(block.id, checkbox.checked));
        const text = document.createElement('span');
        text.textContent = block.text;
        item.append(checkbox, text);
        root.appendChild(item);
      });
    }
    Array.from(root.querySelectorAll('.block-item')).forEach((item, index) => {
      const selected = !!blocks[index].selected;
      const box = item.querySelector('input');
      box.checked = selected;
      box.disabled = locked;
      item.classList.toggle('selected', selected);
    });
  }
  function renderSide(key, side, snapshot, t, canRun, showReview) {
    const accountId = key === 'A' ? snapshot.accountAId : snapshot.accountBId;
    const account = snapshot.capability.accounts.find(item => item.id === Number(accountId));
    const manual = key === 'A' && snapshot.manualDraft;
    const name = manual ? t.manual : side.accountName || (account && account.name) || (key === 'A' ? t.a : t.b);
    setText('headName' + key, name);
    $('headName' + key).title = name;
    const status = $('status' + key);
    status.textContent = t[side.status] || side.status;
    status.className = 'status-pill ' + side.status;
    setText('meta' + key, side.text ? side.text.length + (language === 'en' ? ' chars' : ' 字') : '');
    const body = $('body' + key);
    const selecting = key === 'A' && showReview;
    setHidden(body, selecting);
    const output = body.querySelector('.output-text');
    const text = selecting ? '' : side.text;
    if (output.textContent !== text) output.textContent = text;
    body.querySelector('.error-box').textContent = side.error || '';
    body.querySelector('.empty-state').textContent = side.text || side.error ? '' :
      side.status === 'running' ? t.running : t.empty;
    setHidden('btnStop' + key, side.status !== 'running');
    $('btnStop' + key).disabled = side.status !== 'running';
    setButton('btnStop' + key, t.stop);
    setButton('btnRetry' + key, t.retry);
    setButton('btnPeek' + key, t.peek);
    setButton('btnPick' + key, t.choose);
    const retryable = side.status === 'error' || side.status === 'cancelled';
    const retryValid = snapshot.mode === 'review' && key === 'B'
      ? showReview && !!excerptFor(snapshot).trim() : !!snapshot.prompt.trim();
    setHidden('btnRetry' + key, !retryable);
    $('btnRetry' + key).disabled = !retryable || !canRun || !retryValid;
    const peek = $('btnPeek' + key);
    peek.title = t.peek;
    peek.setAttribute('aria-label', t.peek);
    setHidden(peek, manual || side.status === 'idle');
    peek.disabled = !snapshot.capability.supported || !isLogged(snapshot, accountId) || !host.textChannel?.peek;
    const copyButton = $('btnCopy' + key);
    copyButton.title = t.copy;
    copyButton.setAttribute('aria-label', t.copy);
    copyButton.disabled = !side.text;
    $('btnPick' + key).disabled = !complete(side);
  }
  function applyPane() {
    ['A', 'B', 'FINAL'].forEach(key => {
      const node = $(key === 'FINAL' ? 'paneFinal' : 'pane' + key);
      node.classList.toggle('mobile-pane-hidden', mobilePane !== key);
      const tab = $('tabMobile' + (key === 'FINAL' ? 'Final' : key));
      tab.classList.toggle('active', mobilePane === key);
      tab.setAttribute('aria-pressed', String(mobilePane === key));
    });
  }
  function render(snapshot) {
    const t = T();
    document.documentElement.lang = language === 'en' ? 'en' : 'zh-CN';
    const review = snapshot.mode === 'review';
    const running = snapshot.sideA.status === 'running' || snapshot.sideB.status === 'running';
    const pair = Core.validateAccountPair(snapshot.accountAId, snapshot.accountBId, snapshot.capability.accounts);
    const canRun = snapshot.capability.supported && pair.ok && !running;
    document.title = language === 'en' ? 'Dual Compare & Review' : '双号对比与复核';
    setText('btnModeCompare', t.compare);
    setText('btnModeReview', t.review);
    $('btnModeCompare').classList.toggle('active', snapshot.mode === 'compare');
    $('btnModeReview').classList.toggle('active', snapshot.mode === 'review');
    $('btnModeCompare').setAttribute('aria-pressed', String(snapshot.mode === 'compare'));
    $('btnModeReview').setAttribute('aria-pressed', String(snapshot.mode === 'review'));
    $('modeGroup').setAttribute('aria-label', t.capability);
    setButton('btnHistory', t.history(snapshot.history.length));
    $('selectA').setAttribute('aria-label', review ? t.draftA : t.a);
    $('selectB').setAttribute('aria-label', review ? t.reviewB : t.b);
    setText('txtNewChat', t.newChat);
    setText('txtIncludePrompt', t.include);
    setButton('btnRefreshAccounts', t.refresh);
    $('chkNewChat').checked = snapshot.newChat;
    renderAccounts(snapshot, running, t);
    for (const id of ['btnModeCompare', 'btnModeReview', 'btnHistory', 'btnPasteDraft', 'chkNewChat']) {
      $(id).disabled = running;
    }
    $('btnSwap').disabled = !canRun;
    $('btnSwap').title = t.swap;
    $('btnSwap').setAttribute('aria-label', t.swap);

    $('promptInput').readOnly = running;
    $('promptInput').placeholder = review ? t.promptReview : t.promptCompare;
    if (document.activeElement !== $('promptInput')) $('promptInput').value = snapshot.prompt;
    setButton('btnPrimaryRun', review ? t.runDraft : t.runCompare);
    setHidden('btnPrimaryRun', running);
    setHidden('btnPasteDraft', !review || running);
    setButton('btnPasteDraft', t.pasteDraft);
    setHidden('btnCancelAll', !running);
    $('btnCancelAll').disabled = !running;
    setButton('btnCancelAll', snapshot.sideA.status === 'running' && snapshot.sideB.status === 'running' ? t.stopAll : t.stop);
    $('btnPrimaryRun').disabled = !canRun || !snapshot.prompt.trim();
    renderPresets(running);

    let capText = '';
    if (!snapshot.capability.supported) capText = t.noHost;
    else if (!snapshot.capability.readyForDual) capText = t.need2;
    else if (!pair.ok) capText = Core.formatHostError(pair, language).message;
    if (snapshot.bannerError) capText = '';
    setText('capBannerText', capText);
    setHidden('capBanner', !capText);
    setText('errBannerText', snapshot.bannerError ? snapshot.bannerError.message : '');
    setHidden('errBanner', !snapshot.bannerError);

    const hasSession = !!snapshot.sessionId;
    setHidden('resultsGrid', !hasSession);
    setHidden('paneFinal', !hasSession);
    setHidden('mobileTabs', !hasSession);
    if (document.activeElement !== $('finalDraftInput')) $('finalDraftInput').value = snapshot.finalText;
    setText('tagFinal', t.final);
    setText('btnUseA', t.useA);
    setText('btnUseB', t.useB);
    setText('btnMergeAB', t.merge);
    setText('btnCopyMd', t.copyMd);
    $('btnUseA').disabled = !complete(snapshot.sideA);
    $('btnUseB').disabled = !complete(snapshot.sideB);
    $('btnMergeAB').disabled = !complete(snapshot.sideA) || !complete(snapshot.sideB);
    $('btnCopyFinalOnly').disabled = !snapshot.finalText.trim();
    $('btnFavorite').disabled = !snapshot.finalText.trim();
    $('btnFavorite').title = t.favorite;
    $('btnFavorite').setAttribute('aria-label', t.favorite);
    $('btnCopyFinalOnly').title = t.copy;
    $('btnCopyFinalOnly').setAttribute('aria-label', t.copyFinal);
    $('btnDownloadMd').title = t.export;
    $('btnDownloadMd').setAttribute('aria-label', t.exportMarkdown);
    $('btnPreviewMd').title = t.preview;
    $('btnPreviewMd').setAttribute('aria-label', t.previewMarkdown);
    $('finalDraftInput').placeholder = t.final;
    setText('finalSourceLabel', snapshot.finalSource === 'A' ? (snapshot.manualDraft ? t.manual : t.sourceA) :
      snapshot.finalSource === 'B' ? t.sourceB : snapshot.finalSource ? t.sourceCustom : '');

    const showReview = review && complete(snapshot.sideA);
    setHidden('reviewSelectorCard', !showReview);
    if (showReview) {
      setText('uiSelectTitle', t.selectBlocks);
      for (const id of ['btnSelectAll', 'btnSelectNone', 'btnToggleCustomExcerpt', 'chkIncludePrompt',
        'customExcerptInput', 'reviewFocusInput']) $(id).disabled = running;
      setButton('btnSelectAll', t.all);
      setButton('btnSelectNone', t.none);
      setButton('btnToggleCustomExcerpt', snapshot.useCustomExcerpt ? t.blocks : t.custom);
      $('chkIncludePrompt').checked = snapshot.includeOriginalPrompt;
      $('reviewFocusInput').placeholder = t.focus;
      $('reviewFocusInput').setAttribute('aria-label', t.focus);
      if (document.activeElement !== $('reviewFocusInput')) $('reviewFocusInput').value = snapshot.reviewFocus;
      setHidden('reviewBlockList', snapshot.useCustomExcerpt);
      setHidden('customExcerptInput', !snapshot.useCustomExcerpt);
      setHidden('btnSelectAll', snapshot.useCustomExcerpt);
      setHidden('btnSelectNone', snapshot.useCustomExcerpt);
      if (document.activeElement !== $('customExcerptInput')) $('customExcerptInput').value = snapshot.customExcerpt;
      if (!snapshot.useCustomExcerpt) renderBlocks(snapshot.reviewBlocks, running);
      const excerpt = excerptFor(snapshot);
      setButton('btnSendToB', t.sendB(excerpt.length));
      $('btnSendToB').disabled = !excerpt.trim() || !canRun;
    }

    renderSide('A', snapshot.sideA, snapshot, t, canRun, showReview);
    renderSide('B', snapshot.sideB, snapshot, t, canRun, showReview);
    setText('txtTabA', review ? t.draftA : t.a);
    setText('txtTabB', review ? t.reviewB : t.b);
    setText('txtTabFinal', t.final);
    $('dotMobileA').className = 'dot ' + snapshot.sideA.status;
    $('dotMobileB').className = 'dot ' + snapshot.sideB.status;
    $('dotMobileFinal').className = snapshot.finalText ? 'dot done' : 'dot';
    $('mobileTabs').setAttribute('aria-label', t.tabs);
    applyPane();

    setText('uiHistoryTitle', t.historyTitle);
    setButton('btnClearHistory', confirmClear ? t.confirmClear : t.clear);
    $('btnCloseHistory').setAttribute('aria-label', t.closeHistory);
    setText('uiMdModalTitle', t.modalMarkdown);
    setButton('btnMdModalCopy', t.copyMd);
    $('btnCloseMdModal').setAttribute('aria-label', t.closePreview);
    setText('uiDraftModalTitle', t.dialogDraft);
    $('manualDraftInput').placeholder = t.dialogDraft;
    setButton('btnApplyManualDraft', t.applyDraft);
    $('btnCloseDraftModal').setAttribute('aria-label', t.closeDraft);
  }
  function renderHistory() {
    const list = $('historyList');
    const snapshot = controller.getSnapshot();
    const t = T();
    list.replaceChildren();
    confirmClear = false;
    setButton('btnClearHistory', t.clear);
    $('btnClearHistory').disabled = !snapshot.history.length;
    if (!snapshot.history.length) {
      const empty = document.createElement('p');
      empty.className = 'empty-state';
      empty.textContent = t.noHistory;
      list.appendChild(empty);
      return;
    }
    snapshot.history.forEach(record => {
      const row = document.createElement('div');
      row.className = 'history-item';
      const title = (record.prompt || record.sideAText || t.historyTitle).replace(/\s+/g, ' ').slice(0, 100);
      const main = addButton(row, title, () => {
        mobilePane = 'A';
        if (controller.loadHistoryItem(record.id)) {
          hideModal('historyModal');
          window.scrollTo(0, 0);
        }
      }, 'history-main');
      main.classList.add('history-prompt');
      const meta = document.createElement('small');
      meta.className = 'history-meta';
      meta.textContent = (record.mode === 'review' ? t.review : t.compare) + ' · ' +
        (record.manualDraft ? t.manual : record.accountAName || t.a) + ' ↔ ' + (record.accountBName || t.b) + ' · ' +
        new Date(record.updatedAt || record.createdAt || Date.now()).toLocaleString();
      main.appendChild(meta);
      addButton(row, t.remove, async () => {
        await controller.deleteHistoryItem(record.id);
        renderHistory();
      }, 'btn-text');
      list.appendChild(row);
    });
  }
  function applyContext(context) {
    const nextLanguage = /^en(?:-|$)/i.test(context && context.language || '') ? 'en' : 'zh';
    const changed = nextLanguage !== language;
    language = nextLanguage;
    document.documentElement.classList.toggle('dark', !!(context && context.darkTheme));
    if (controller) {
      if (changed) controller.setField('lang', language);
      controller.refreshCapability();
    }
  }
  function ready() {
    if (initialized || !window.MusePluginHost) return;
    initialized = true;
    host = window.MusePluginHost;
    applyContext(host.getContext());
    controller = Core.createSessionController({
      lang: language,
      getHost: () => window.MusePluginHost || null,
      hostForStorage: host,
      onChange: render,
      onStorageError: () => toast(T().storageError)
    });
    host.on('contextChanged', applyContext);
    controller.init().then(() => { $('appRoot').inert = false; }).catch(() => toast(T().storageError));
  }

  $('btnModeCompare').addEventListener('click', () => { mobilePane = 'A'; controller.setField('mode', 'compare'); });
  $('btnModeReview').addEventListener('click', () => { mobilePane = 'A'; controller.setField('mode', 'review'); });
  $('selectA').addEventListener('change', event => controller.setField('accountAId', Number(event.target.value)));
  $('selectB').addEventListener('change', event => controller.setField('accountBId', Number(event.target.value)));
  $('btnSwap').addEventListener('click', () => controller.swapAccounts());
  $('chkNewChat').addEventListener('change', event => controller.setField('newChat', event.target.checked));
  $('btnRefreshAccounts').addEventListener('click', () => {
    const result = controller.refreshCapability();
    toast((language === 'en' ? 'Accounts: ' : '账号：') + result.accounts.length);
  });
  $('promptInput').addEventListener('input', event => controller.setField('prompt', event.target.value));
  $('btnPrimaryRun').addEventListener('click', () => {
    mobilePane = 'A';
    if (controller.getSnapshot().mode === 'review') void controller.runReviewDraft();
    else void controller.runCompare();
  });
  $('btnCancelAll').addEventListener('click', () => controller.cancelAll());
  $('btnStopA').addEventListener('click', () => controller.cancelSide('A'));
  $('btnStopB').addEventListener('click', () => controller.cancelSide('B'));
  $('btnRetryA').addEventListener('click', () => { mobilePane = 'A'; void controller.retrySide('A'); });
  $('btnRetryB').addEventListener('click', () => { mobilePane = 'B'; void controller.retrySide('B'); });
  ['A', 'B'].forEach(key => {
    $('btnPeek' + key).addEventListener('click', () => {
      const snapshot = controller.getSnapshot();
      const id = key === 'A' ? snapshot.accountAId : snapshot.accountBId;
      if (host && host.textChannel && host.textChannel.peek) host.textChannel.peek(id);
    });
    $('btnCopy' + key).addEventListener('click', async () => {
      const success = await copy(controller.getSnapshot()['side' + key].text);
      toast(success ? T().copied : T().copyFail);
    });
    $('btnPick' + key).addEventListener('click', () => {
      mobilePane = 'FINAL';
      controller.chooseFinal(key);
      $('paneFinal').scrollIntoView({ block: 'nearest' });
    });
  });
  $('btnUseA').addEventListener('click', () => controller.chooseFinal('A'));
  $('btnUseB').addEventListener('click', () => controller.chooseFinal('B'));
  $('btnMergeAB').addEventListener('click', () => {
    const snapshot = controller.getSnapshot();
    const value = [snapshot.sideA.text && '### A\n\n' + snapshot.sideA.text,
      snapshot.sideB.text && '### B\n\n' + snapshot.sideB.text].filter(Boolean).join('\n\n---\n\n');
    mobilePane = 'FINAL';
    controller.chooseFinal('custom', value);
  });
  $('finalDraftInput').addEventListener('input', event => controller.chooseFinal('custom', event.target.value));
  $('btnFavorite').addEventListener('click', () => {
    const snapshot = controller.getSnapshot();
    const text = snapshot.finalText.trim();
    if (!text || !window.MuseReviewActions?.favorite) {
      toast(T().favoriteUnavailable);
      return;
    }
    const accountId = snapshot.finalSource === 'A' ? snapshot.sideA.accountId :
      snapshot.finalSource === 'B' ? snapshot.sideB.accountId : 0;
    window.MuseReviewActions.favorite(text, accountId);
  });
  $('btnCopyMd').addEventListener('click', async () => {
    toast(await copy(controller.exportCurrentMarkdown()) ? T().copied : T().copyFail);
  });
  $('btnCopyFinalOnly').addEventListener('click', async () => {
    toast(await copy(controller.getSnapshot().finalText) ? T().copied : T().copyFail);
  });
  $('btnDownloadMd').addEventListener('click', () => {
    if (!window.MuseReviewActions || !window.MuseReviewActions.exportMarkdown) {
      toast(T().exportUnavailable);
      return;
    }
    window.MuseReviewActions.exportMarkdown(controller.exportCurrentMarkdown());
  });
  $('btnPreviewMd').addEventListener('click', () => {
    $('mdModalText').value = controller.exportCurrentMarkdown();
    showModal('mdModal');
  });
  $('btnMdModalCopy').addEventListener('click', async () => {
    toast(await copy($('mdModalText').value) ? T().copied : T().copyFail);
  });
  $('btnHistory').addEventListener('click', async () => {
    await controller.flushHistory();
    renderHistory();
    showModal('historyModal');
  });
  $('btnCloseHistory').addEventListener('click', () => hideModal('historyModal'));
  $('btnClearHistory').addEventListener('click', async () => {
    if (!confirmClear) {
      confirmClear = true;
      setButton('btnClearHistory', T().confirmClear);
      return;
    }
    $('btnClearHistory').disabled = true;
    await controller.clearHistory();
    renderHistory();
  });
  $('btnCloseMdModal').addEventListener('click', () => hideModal('mdModal'));
  $('btnSelectAll').addEventListener('click', () => controller.setAllReviewBlocks(true));
  $('btnSelectNone').addEventListener('click', () => controller.setAllReviewBlocks(false));
  $('btnToggleCustomExcerpt').addEventListener('click', () => {
    controller.setField('useCustomExcerpt', !controller.getSnapshot().useCustomExcerpt);
  });
  $('customExcerptInput').addEventListener('input', event => controller.setField('customExcerpt', event.target.value));
  $('reviewFocusInput').addEventListener('input', event => controller.setField('reviewFocus', event.target.value));
  $('chkIncludePrompt').addEventListener('change', event => controller.setField('includeOriginalPrompt', event.target.checked));
  $('btnSendToB').addEventListener('click', () => {
    mobilePane = 'B';
    void controller.runReviewByB();
    $('paneB').scrollIntoView({ block: 'nearest' });
  });
  $('btnPasteDraft').addEventListener('click', () => {
    $('manualDraftInput').value = controller.getSnapshot().sideA.text || '';
    $('btnApplyManualDraft').disabled = !$('manualDraftInput').value.trim();
    showModal('draftModal');
  });
  $('manualDraftInput').addEventListener('input', event => {
    $('btnApplyManualDraft').disabled = !event.target.value.trim();
  });
  $('btnCloseDraftModal').addEventListener('click', () => hideModal('draftModal'));
  $('btnApplyManualDraft').addEventListener('click', () => {
    mobilePane = 'A';
    if (controller.setManualDraftForReview($('manualDraftInput').value)) hideModal('draftModal');
  });
  $('tabMobileA').addEventListener('click', () => { mobilePane = 'A'; applyPane(); });
  $('tabMobileB').addEventListener('click', () => { mobilePane = 'B'; applyPane(); });
  $('tabMobileFinal').addEventListener('click', () => { mobilePane = 'FINAL'; applyPane(); });
  // Android destroys the WebView on close, before pagehide can finish pending storage writes.
  window.museReviewClose = fromBack => {
    if (fromBack && dismissModal()) return true;
    if (!controller || !host.close) return false;
    $('appRoot').inert = true;
    controller.release();
    controller.flushHistory().finally(() => host.close());
    return true;
  };
  window.addEventListener('pagehide', () => { if (controller) controller.release(); });
  window.addEventListener('beforeunload', () => { if (controller) controller.release(); });
  window.addEventListener('muse-plugin-host-ready', ready);
  ready();
})();
