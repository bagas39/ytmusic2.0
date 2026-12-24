'use strict';

const assert = require('assert');
const fs = require('fs');
const vm = require('vm');

const payloadPath = process.argv[2];
assert(payloadPath, 'Usage: node scripts/test-webview-js.js <payload.json>');

const payload = JSON.parse(fs.readFileSync(payloadPath, 'utf8'));
const {
  bypassJs,
  optimizerJs,
  optimizerNoReloadJs,
  observerJs,
  audioFxJs,
  offlineErrorHtml
} = payload;

// --- Static Syntax, ES5, & Android 7.0 (Chromium 51) Compatibility Gate ---
[
  ['bypassJs', bypassJs],
  ['optimizerJs', optimizerJs],
  ['optimizerNoReloadJs', optimizerNoReloadJs],
  ['observerJs', observerJs],
  ['audioFxJs', audioFxJs]
].forEach(([name, src]) => {
  assert.strictEqual(typeof src, 'string', name + ' must be a string');
  new vm.Script(src);
  assert(!/\b(?:let|const|async|await)\b/.test(src), name + ' must use ES5 only (no let/const/async/await)');
  assert(!src.includes('=>'), name + ' must not use ES6 arrow functions');
  assert(!src.includes('.isConnected'), name + ' must not rely on Node.isConnected (Chromium 51)');
});

[
  ['bypassJs', bypassJs],
  ['optimizerJs', optimizerJs],
  ['offlineErrorHtml', offlineErrorHtml]
].forEach(([name, src]) => {
  assert(!src.includes('inset:'), name + ' must not use CSS inset shorthand (Chromium 51)');
  assert(!src.includes(':has('), name + ' must not use CSS :has() (Chromium 51)');
  assert(!/\bgap\s*:/.test(src), name + ' must not use flexbox gap property (Chromium 51)');
});

function makeEl(tagName, opts) {
  opts = opts || {};
  const attrs = Object.assign({}, opts.attrs || {});
  const listeners = {};
  const el = {
    tagName: tagName.toUpperCase(),
    id: opts.id || '',
    className: opts.className || '',
    textContent: opts.textContent || '',
    children: [],
    parentNode: null,
    parentElement: null,
    style: Object.assign({}, opts.style || {}),
    hidden: !!opts.hidden,
    disabled: !!opts.disabled,
    opened: opts.opened,
    clickedCount: 0,
    closedCount: 0,
    contentEditable: opts.contentEditable || 'inherit',
    classList: { contains: () => false },
    hasAttribute(k) { return Object.prototype.hasOwnProperty.call(attrs, k); },
    getAttribute(k) { return Object.prototype.hasOwnProperty.call(attrs, k) ? attrs[k] : null; },
    setAttribute(k, v) { attrs[k] = String(v); },
    removeAttribute(k) { delete attrs[k]; },
    appendChild(c) { c.parentNode = el; c.parentElement = el; el.children.push(c); return c; },
    insertBefore(c) { return el.appendChild(c); },
    remove() {},
    click() { el.clickedCount++; },
    close() { el.closedCount++; attrs.opened = 'false'; el.opened = false; },
    addEventListener(type, fn) { (listeners[type] = listeners[type] || []).push(fn); },
    dispatchEvent(evt) { (listeners[evt.type] || []).forEach((fn) => fn(evt)); },
    querySelector(sel) {
      const all = el.querySelectorAll(sel);
      return all.length > 0 ? all[0] : null;
    },
    querySelectorAll(sel) {
      const parts = sel.split(',').map((s) => s.trim()).filter(Boolean);
      const out = [];
      function matchOne(node, s) {
        if (s === '[dialog-type="MEALBAR"]') return node.getAttribute('dialog-type') === 'MEALBAR';
        if (s === '[role="dialog"]') return node.getAttribute('role') === 'dialog';
        if (s === '[role="alertdialog"]') return node.getAttribute('role') === 'alertdialog';
        if (s === '[role="button"]') return node.getAttribute('role') === 'button';
        if (s === '[aria-label]') return node.hasAttribute('aria-label');
        if (s.startsWith('.')) return (' ' + node.className + ' ').indexOf(' ' + s.slice(1) + ' ') >= 0;
        if (s.startsWith('#')) return node.id === s.slice(1);
        return node.tagName.toLowerCase() === s.toLowerCase();
      }
      function walk(node) {
        for (const c of node.children) {
          if (parts.some((p) => matchOne(c, p))) out.push(c);
          walk(c);
        }
      }
      walk(el);
      return out;
    },
    closest(sel) {
      const parts = sel.split(',').map((s) => s.trim()).filter(Boolean);
      let cur = el;
      while (cur) {
        for (const s of parts) {
          if (s.startsWith('#') && cur.id === s.slice(1)) return cur;
          if (s.startsWith('.') && (' ' + cur.className + ' ').indexOf(' ' + s.slice(1) + ' ') >= 0) return cur;
          if (s === '[contenteditable="true"]' && (cur.contentEditable === 'true' || cur.getAttribute('contenteditable') === 'true')) return cur;
          if (s === '[role="button"]' && cur.getAttribute('role') === 'button') return cur;
          if (cur.tagName && cur.tagName.toLowerCase() === s.toLowerCase()) return cur;
        }
        cur = cur.parentNode;
      }
      return null;
    }
  };
  return el;
}

// --- Test YtmWebManager scenarios (1, 2, 3, 4, 16) ---
(function testYtmWebManager() {
  const docListeners = {};
  const intervalFns = [];
  const docRoot = makeEl('html');
  const head = makeEl('head');
  const body = makeEl('body');
  docRoot.appendChild(head);
  docRoot.appendChild(body);

  // Upsell wrapped in tp-yt-paper-dialog with inherited visibility: hidden on inner button
  const upsellDlg = makeEl('tp-yt-paper-dialog', { opened: true, attrs: { opened: 'true' } });
  const upsellRenderer = makeEl('ytmusic-upsell-dialog-renderer', { style: { display: 'none', visibility: 'hidden' } });
  const upsellDismissBtn = makeEl('button', { textContent: 'No, thanks', attrs: { 'aria-label': 'No thanks' }, style: { visibility: 'hidden' } });
  upsellRenderer.appendChild(upsellDismissBtn);
  upsellDlg.appendChild(upsellRenderer);
  body.appendChild(upsellDlg);

  // Legitimate artist modal with Subscribe + Close
  const artistDlg = makeEl('tp-yt-paper-dialog', { opened: true, attrs: { opened: 'true' } });
  const subscribeBtn = makeEl('button', { textContent: 'Subscribe', attrs: { 'aria-label': 'Subscribe' } });
  const artistCloseBtn = makeEl('button', { textContent: 'Close', attrs: { 'aria-label': 'Close' } });
  artistDlg.appendChild(subscribeBtn);
  artistDlg.appendChild(artistCloseBtn);
  body.appendChild(artistDlg);

  // Video + song card play renderer (Song B, not playing state)
  const videoEl = makeEl('video');
  videoEl.paused = false;
  videoEl.duration = 200;
  videoEl.currentTime = 40;
  videoEl.play = () => Promise.resolve();
  videoEl.pause = () => { videoEl.paused = true; };
  body.appendChild(videoEl);

  const songBCardPlay = makeEl('ytmusic-play-button-renderer', { attrs: { state: 'default' } });
  const songBInnerBtn = makeEl('button', { attrs: { 'aria-label': 'Play Song B' } });
  songBCardPlay.appendChild(songBInnerBtn);
  body.appendChild(songBCardPlay);

  const focusedBtn = makeEl('button', { textContent: 'Shuffle' });
  body.appendChild(focusedBtn);

  const ctx = {
    console: { log: () => {} },
    Date,
    Event: function(t) { this.type = t; },
    Response: function() {},
    Headers: function() {},
    setInterval: (fn) => { intervalFns.push(fn); return intervalFns.length; },
    setTimeout: () => 1,
    clearTimeout: () => {},
    clearInterval: () => {},
    navigator: {},
    document: {
      head,
      body,
      documentElement: docRoot,
      getElementById: (id) => docRoot.querySelector('#' + id),
      querySelector: (s) => docRoot.querySelector(s),
      querySelectorAll: (s) => docRoot.querySelectorAll(s),
      createElement: (t) => makeEl(t),
      createElementNS: (_ns, t) => makeEl(t),
      addEventListener: (t, fn) => { (docListeners[t] = docListeners[t] || []).push(fn); },
      dispatchEvent: () => {}
    },
    window: null
  };
  let capturedObserverCb = null;
  ctx.MutationObserver = function(cb) {
    capturedObserverCb = cb;
    return { observe: () => {}, disconnect: () => {} };
  };
  ctx.window = ctx;
  ctx.getComputedStyle = (el) => ({ display: el.style.display || 'block', visibility: el.style.visibility || 'visible' });

  vm.runInNewContext(bypassJs, ctx);

  // Scenario 1 & 2
  assert.strictEqual(upsellDismissBtn.clickedCount, 1, 'Scenario 1: Hidden upsell dismiss button MUST be clicked immediately');
  assert.strictEqual(artistCloseBtn.clickedCount, 0, 'Scenario 2: Subscribe artist dialog MUST NOT be dismissed');

  // Scenario 16: Modern Indonesian upsell yt-dialog-view-model dismissed at 0ms by MutationObserver
  const modernDlg = makeEl('yt-dialog-view-model', { attrs: { role: 'dialog' } });
  modernDlg.textContent = 'Buka aplikasi YouTube Music untuk pengalaman lebih lengkap';
  const modernOpenBtn = makeEl('button', { textContent: 'Buka aplikasi' });
  const modernSkipBtn = makeEl('yt-button-view-model', { textContent: 'Lain kali saja' });
  modernDlg.appendChild(modernOpenBtn);
  modernDlg.appendChild(modernSkipBtn);
  const strayBackdrop = makeEl('tp-yt-iron-overlay-backdrop', { attrs: { opened: '' } });
  body.appendChild(modernDlg);
  body.appendChild(strayBackdrop);
  assert.ok(capturedObserverCb, 'Scenario 16a: MutationObserver must be registered');
  capturedObserverCb();
  assert.strictEqual(modernOpenBtn.clickedCount, 0, 'Scenario 16b: Open App button must NOT be clicked');
  assert.strictEqual(modernSkipBtn.clickedCount, 1, 'Scenario 16c: Modern Indonesian promo dialog must dismiss synchronously at 0ms');
  artistDlg.close();
  body.appendChild(makeEl('ytm-mealbar-promo-renderer', { attrs: { opened: '' } }));
  capturedObserverCb();
  assert.strictEqual(strayBackdrop.style.display, 'none', 'Scenario 16d: backdrop hidden only when no legitimate dialog remains open');

  const miniStyle = docRoot.querySelector('#ytm-miniplayer-fix-style');
  assert(!miniStyle.textContent.includes('not([player-page-open]) #ytm-visualizer-overlay'), 'Visualizer rule must be removed from ytm-miniplayer-fix-style');

  intervalFns[0]();
  assert.strictEqual(upsellDismissBtn.clickedCount, 1, 'Scenario 1b: Hidden upsell dismiss button remains clicked once');
  assert.strictEqual(artistCloseBtn.clickedCount, 0, 'Scenario 2b: Subscribe artist dialog remains untouched');

  // Scenario 3: Song A playing + tap Song B ytmusic-play-button-renderer -> _ytmUserIntentPlaying remains true
  ctx._ytmUserIntentPlaying = true;
  docListeners.click.forEach((fn) => fn({ isTrusted: true, target: songBInnerBtn }));
  assert.strictEqual(ctx._ytmUserIntentPlaying, true, 'Scenario 3: Clicking another song card must keep _ytmUserIntentPlaying=true');

  // Scenario 4: Ctrl+K and Space on focused button -> _ytmUserIntentPlaying remains true
  ctx._ytmUserIntentPlaying = true;
  docListeners.keydown.forEach((fn) => fn({ isTrusted: true, ctrlKey: true, key: 'k', code: 'KeyK', keyCode: 75, target: body }));
  assert.strictEqual(ctx._ytmUserIntentPlaying, true, 'Scenario 4a: Ctrl+K must not flip _ytmUserIntentPlaying');
  docListeners.keydown.forEach((fn) => fn({ isTrusted: true, key: ' ', code: 'Space', keyCode: 32, target: focusedBtn }));
  assert.strictEqual(ctx._ytmUserIntentPlaying, true, 'Scenario 4b: Space on button must not flip _ytmUserIntentPlaying');

  // Scenario 17: Hybrid queue active pauses video, cancels auto-next fallback, debounces ended, and suppresses YTM SPA autoplay
  const endedCalls = [];
  let songStateCalls = 0;
  let fakeNow = 10000;
  const origDateNow = Date.now;
  Date.now = () => fakeNow;
  try {
    const mp = makeEl('div', { id: 'movie_player' });
    mp.getVideoData = () => ({ video_id: 'HYBRIDVID01' });
    body.appendChild(mp);
    const nextBtn = makeEl('button', { className: 'next-button' });
    body.appendChild(nextBtn);
    ctx.AndroidBridge = {
      onOnlineTrackEnded: (vid) => endedCalls.push(vid),
      onSongState: () => { songStateCalls++; }
    };
    ctx._ytmHybridQueueActive = true;
    ctx._ytmUserIntentPlaying = true;
    videoEl.paused = false;
    videoEl.ended = true;
    videoEl.dispatchEvent({ type: 'ended' });
    assert.strictEqual(videoEl.paused, true, 'Scenario 17a: Hybrid queue ended must pause WebView video');
    assert.strictEqual(ctx._ytmHybridSuppressOnline, true, 'Scenario 17a2: Hybrid queue ended must arm _ytmHybridSuppressOnline');
    assert.strictEqual(nextBtn.clickedCount, 0, 'Scenario 17b: Hybrid queue ended must NOT click native .next-button');
    assert.deepStrictEqual(endedCalls, ['HYBRIDVID01'], 'Scenario 17c: Hybrid queue ended must notify AndroidBridge.onOnlineTrackEnded');

    // Duplicate ended within 2000ms for the same videoId must be debounced.
    fakeNow = 10500;
    ctx._ytmUserIntentPlaying = true;
    videoEl.dispatchEvent({ type: 'ended' });
    assert.strictEqual(endedCalls.length, 1, 'Scenario 17d: Duplicate ended within 2000ms must be debounced');

    // Simulate YTM SPA autoplay while offline hybrid track is playing: play/playing/interval must pause and NOT emit onSongState.
    songStateCalls = 0;
    videoEl.ended = false;
    videoEl.paused = false;
    videoEl.dispatchEvent({ type: 'play' });
    assert.strictEqual(videoEl.paused, true, 'Scenario 17f: Suppressed play event must immediately pause WebView video');
    videoEl.paused = false;
    videoEl.dispatchEvent({ type: 'playing' });
    assert.strictEqual(videoEl.paused, true, 'Scenario 17g: Suppressed playing event must immediately pause WebView video');
    videoEl.paused = false;
    intervalFns[0]();
    assert.strictEqual(videoEl.paused, true, 'Scenario 17h: Watchdog interval must pause suppressed WebView video');
    assert.strictEqual(songStateCalls, 0, 'Scenario 17i: Suppressed WebView autoplay must NOT emit onSongState');

    // Releasing _ytmHybridSuppressOnline restores normal online playback.
    ctx._ytmHybridSuppressOnline = false;
    videoEl.paused = false;
    videoEl.dispatchEvent({ type: 'play' });
    assert.strictEqual(videoEl.paused, false, 'Scenario 17j: Unsuppressed play resumes normal online playback');

    // After 2000ms, the same videoId may notify again (e.g. Repeat ONE).
    fakeNow = 12500;
    ctx._ytmUserIntentPlaying = true;
    videoEl.ended = true;
    videoEl.dispatchEvent({ type: 'ended' });
    assert.strictEqual(endedCalls.length, 2, 'Scenario 17e: Ended after >= 2000ms must notify again');
  } finally {
    Date.now = origDateNow;
  }
})();

// --- Test StreamMediaOptimizer scenarios (5, 7) ---
(function testOptimizer() {
  function makeOptContext(withCue) {
    const docRoot = makeEl('html');
    const head = makeEl('head');
    const body = makeEl('body');
    docRoot.appendChild(head);
    docRoot.appendChild(body);
    const mp = makeEl('div', { id: 'movie_player' });
    mp.getVideoData = () => ({ video_id: 'abc12345678' });
    if (withCue) mp.cueVideoById = () => {};
    body.appendChild(mp);
    const v = makeEl('video');
    v.duration = 240;
    v.currentTime = 50;
    v.paused = true;
    v.ended = false;
    body.appendChild(v);

    const ctx = {
      console: { log: () => {} },
      Date,
      isFinite,
      Number,
      Array,
      Math,
      JSON,
      setInterval: () => 1,
      setTimeout: () => 1,
      clearInterval: () => {},
      clearTimeout: () => {},
      Response: function() {},
      Headers: function() {},
      document: {
        head,
        body,
        documentElement: docRoot,
        getElementById: (id) => docRoot.querySelector('#' + id),
        querySelector: (s) => docRoot.querySelector(s),
        querySelectorAll: (s) => docRoot.querySelectorAll(s),
        createElement: (t) => makeEl(t),
        elementFromPoint: () => null
      },
      window: null
    };
    ctx.window = ctx;
    ctx._v = v;
    return ctx;
  }

  const ctxNoCue = makeOptContext(false);
  vm.runInNewContext(optimizerJs, ctxNoCue);
  assert.strictEqual(ctxNoCue._ytmPendingQualityResume, undefined, 'Scenario 5a: Missing cueVideoById must NOT arm _ytmPendingQualityResume');

  const ctxWithCue = makeOptContext(true);
  vm.runInNewContext(optimizerJs, ctxWithCue);
  assert.ok(ctxWithCue._ytmPendingQualityResume && ctxWithCue._ytmPendingQualityResume.vid === 'abc12345678');
  ctxWithCue._v.dispatchEvent({ type: 'loadstart' });
  assert.strictEqual(ctxWithCue._ytmPendingQualityResume.sawReload, true);
  ctxWithCue._v.dispatchEvent({ type: 'seeking' });
  assert.strictEqual(ctxWithCue._ytmPendingQualityResume, null, 'Scenario 5b: Manual seeking after reload must clear _ytmPendingQualityResume');

  const fnBodyStart = optimizerJs.indexOf('function isDrcFormat');
  const fnBodyEnd = optimizerJs.indexOf('function applyQualityToPlayerResponse');
  const filterSnippet = optimizerJs.slice(fnBodyStart, fnBodyEnd) + '\nmodule.exports = { selectAudioFormatsForQuality, getFormatBitrate };';
  const mod = { exports: {} };
  vm.runInNewContext(filterSnippet, { module: mod, Number, isFinite, Array, Math });
  assert.strictEqual(mod.exports.getFormatBitrate({ bitrate: 'bad' }), 0, 'Scenario 7a: malformed bitrate must return 0, not NaN');
  const pickedLow = mod.exports.selectAudioFormatsForQuality([
    { itag: 999, mimeType: 'audio/mp4', bitrate: 0 },
    { itag: 251, mimeType: 'audio/webm; codecs="opus"', bitrate: 135000 }
  ], 'LOW');
  assert.strictEqual(pickedLow[0].itag, 251, 'Scenario 7b: 0-bitrate fallback must not beat valid positive bitrate');
})();

// --- Test AdSkipObserver scenario (6) ---
(function testAdSkipObserver() {
  const intervalFns = [];
  const audited = [];
  const ctx = {
    Array,
    Object,
    Math,
    JSON,
    parseInt,
    setInterval: (fn) => { intervalFns.push(fn); return intervalFns.length; },
    clearInterval: () => {},
    window: null
  };
  ctx.window = ctx;
  ctx._ytmStrippedPayloads = [
    {
      p: [{ instreamVideoAdRenderer: { playerVars: 'video_id=adVid123456&length_seconds=22' } }],
      a: [{ instreamVideoAdRenderer: { playerVars: 'video_id=adVid123456&length_seconds=22' } }],
      s: []
    },
    {
      p: [{ instreamVideoAdRenderer: { lengthSeconds: '18' } }, { instreamVideoAdRenderer: { lengthSeconds: '25' } }],
      a: [{ instreamVideoAdRenderer: { lengthSeconds: '18' } }],
      s: []
    }
  ];
  ctx.AdShieldBridge = {
    onAdAudited: (count, sec) => audited.push({ count, sec })
  };
  vm.runInNewContext(observerJs, ctx);
  intervalFns[0]();
  assert.deepStrictEqual(audited, [{ count: 3, sec: 65 }], 'Scenario 6: playerVars video_id + mirrored idless ad dedupe');
})();

// --- Test External-Audio / Call-Aware Watchdog Scenarios (8, 9, 10, 11, 13, 14) ---
(function testExternalAudioWatchdog() {
  function runWatchdogHarness(callActive, externalBlocking) {
    let nowMs = 10000;
    let playCalls = 0;
    const intervalFns = [];
    const docRoot = makeEl('html');
    const head = makeEl('head');
    const body = makeEl('body');
    docRoot.appendChild(head);
    docRoot.appendChild(body);
    const v = makeEl('video');
    v.paused = false;
    v.ended = false;
    v.duration = 200;
    v.currentTime = 30;
    v.readyState = 4;
    v.play = () => { playCalls++; v.paused = false; return Promise.resolve(); };
    body.appendChild(v);

    const fakeDate = { now: () => nowMs };
    const ctx = {
      console: { log: () => {} },
      Date: fakeDate,
      Event: function(t) { this.type = t; },
      Response: function() {},
      Headers: function() {},
      setInterval: (fn) => { intervalFns.push(fn); return intervalFns.length; },
      setTimeout: () => 1,
      clearTimeout: () => {},
      clearInterval: () => {},
      navigator: {},
      AndroidBridge: {
        isCallAudioActive: () => callActive,
        isExternalAudioBlocking: () => externalBlocking
      },
      document: {
        head,
        body,
        documentElement: docRoot,
        getElementById: (id) => docRoot.querySelector('#' + id),
        querySelector: (s) => docRoot.querySelector(s),
        querySelectorAll: (s) => docRoot.querySelectorAll(s),
        createElement: (t) => makeEl(t),
        createElementNS: (_ns, t) => makeEl(t),
        addEventListener: () => {},
        dispatchEvent: () => {}
      },
      window: null
    };
    ctx.window = ctx;
    ctx.getComputedStyle = (el) => ({ display: el.style.display || 'block', visibility: el.style.visibility || 'visible' });
    vm.runInNewContext(bypassJs, ctx);
    intervalFns[0]();
    ctx._ytmUserIntentPlaying = true;
    return {
      ctx,
      v,
      tick: (advanceMs) => { nowMs += advanceMs; intervalFns[0](); },
      getPlayCalls: () => playCalls,
      setCall: (b) => { callActive = b; },
      setExt: (b) => { externalBlocking = b; }
    };
  }

  // Scenario 8: Phone call active
  const hCall = runWatchdogHarness(true, true);
  hCall.v.paused = true;
  hCall.v.dispatchEvent({ type: 'pause' });
  assert.strictEqual(hCall.ctx._ytmAudioFocusPaused, true, 'Scenario 8: call active must set _ytmAudioFocusPaused=true');
  assert.strictEqual(hCall.ctx._ytmUserIntentPlaying, false, 'Scenario 8: call active must clear _ytmUserIntentPlaying');
  assert.strictEqual(hCall.getPlayCalls(), 0, 'Scenario 8: call active must not fight with v.play()');

  // Scenario 9: External app audio active
  const hExt = runWatchdogHarness(false, true);
  hExt.v.paused = true;
  hExt.v.dispatchEvent({ type: 'pause' });
  assert.strictEqual(hExt.getPlayCalls(), 0, 'Scenario 9: t=0ms pause must not call v.play() immediately');
  hExt.tick(500);
  assert.strictEqual(hExt.ctx._ytmAudioFocusPaused, false, 'Scenario 9a: <700ms settles before external check');
  hExt.tick(300);
  assert.strictEqual(hExt.ctx._ytmAudioFocusPaused, true, 'Scenario 9b: after 700ms with external audio, must yield');
  assert.strictEqual(hExt.getPlayCalls(), 0, 'Scenario 9b: external audio blocking must cause 0 v.play() calls');

  // Scenario 10 & 11: Screen-off unexpected pause revives after >=700ms
  const hBg = runWatchdogHarness(false, false);
  hBg.v.paused = true;
  hBg.v.dispatchEvent({ type: 'pause' });
  assert.strictEqual(hBg.getPlayCalls(), 0, 'Scenario 10a: <700ms waits before revive');
  hBg.tick(750);
  assert.strictEqual(hBg.getPlayCalls(), 1, 'Scenario 10b: >=700ms background pause without external audio revives playback');

  // Scenario 13: you-there prompt
  const hYouThere = runWatchdogHarness(false, true);
  const ytDlg = makeEl('tp-yt-paper-dialog', { opened: true, attrs: { opened: 'true' } });
  const ytRenderer = makeEl('ytmusic-you-there-renderer');
  const ytBtn = makeEl('button', { textContent: 'Yes' });
  ytRenderer.appendChild(ytBtn);
  ytDlg.appendChild(ytRenderer);
  hYouThere.ctx.document.body.appendChild(ytDlg);
  hYouThere.v.paused = true;
  hYouThere.v.dispatchEvent({ type: 'pause' });
  assert.strictEqual(ytBtn.clickedCount, 1, 'Scenario 13a: you-there button clicked');
  assert.strictEqual(hYouThere.getPlayCalls(), 1, 'Scenario 13b: you-there revives without self-blocking on USAGE_MEDIA');

  hYouThere.setCall(true);
  hYouThere.ctx._ytmLastYouThereTime = 0;
  hYouThere.v.paused = true;
  hYouThere.v.dispatchEvent({ type: 'pause' });
  assert.strictEqual(hYouThere.ctx._ytmAudioFocusPaused, true, 'Scenario 13c: call active still yields on pause');

  // Scenario 14a: Clean WebAudio ctx.suspend()
  const hFxSuspend = runWatchdogHarness(false, true);
  let ctxSuspendCalls = 0;
  hFxSuspend.ctx._ytmAudioCtx = {
    state: 'running',
    suspend: () => {
      ctxSuspendCalls++;
      hFxSuspend.ctx._ytmAudioCtx.state = 'suspended';
      return Promise.resolve();
    }
  };
  hFxSuspend.v.paused = true;
  hFxSuspend.tick(0);
  hFxSuspend.tick(250);
  assert.strictEqual(ctxSuspendCalls, 1, 'Scenario 14a: watchdog suspends running WebAudio context at >= 200ms');
  hFxSuspend.tick(500);
  assert.strictEqual(hFxSuspend.ctx._ytmAudioFocusPaused, true, 'Scenario 14a: after clean suspend, genuine external audio yields at >= 700ms');

  // Scenario 14b: Stuck WebAudio ctx
  const hFxStuck = runWatchdogHarness(false, true);
  hFxStuck.ctx._ytmAudioCtx = {
    state: 'running',
    suspend: () => Promise.resolve()
  };
  hFxStuck.v.paused = true;
  hFxStuck.tick(0);
  hFxStuck.tick(750);
  assert.strictEqual(hFxStuck.getPlayCalls(), 0, 'Scenario 14b: stuck AudioContext waits while pausedMs < 1100ms');
  hFxStuck.tick(400);
  assert.strictEqual(hFxStuck.getPlayCalls(), 1, 'Scenario 14b: stuck AudioContext revives at >= 1100ms without self-blocking on USAGE_MEDIA');

  hFxStuck.setCall(true);
  hFxStuck.v.paused = true;
  hFxStuck.tick(0);
  hFxStuck.tick(1150);
  assert.strictEqual(hFxStuck.ctx._ytmAudioFocusPaused, true, 'Scenario 14b: active call still yields even with stuck AudioContext');

  hBg.ctx._ytmAudioFocusPaused = true;
  hBg.ctx._ytmUserIntentPlaying = false;
  hBg.v.paused = false;
  hBg.v.dispatchEvent({ type: 'playing' });
  assert.strictEqual(hBg.ctx._ytmAudioFocusPaused, false, 'Scenario 11: genuine playing event clears _ytmAudioFocusPaused');
  assert.strictEqual(hBg.ctx._ytmUserIntentPlaying, true, 'Scenario 11: genuine playing event restores _ytmUserIntentPlaying');
})();

// --- Test Android 7 Chromium 51 visualizer contains() fast-path (Scenario 12) ---
(function testVisualizerContainsChromium51() {
  const layout = makeEl('ytmusic-app-layout', { attrs: { 'player-page-open': '' } });
  const playerPage = makeEl('ytmusic-player-page', { attrs: { 'player-page-open': '' } });
  const playerHost = makeEl('div', { id: 'playerHost' });
  const songVideo = makeEl('div', { id: 'song-video' });
  const existing = makeEl('div', { id: 'ytm-visualizer-overlay', className: 'is-paused' });
  const metaText = makeEl('div', { id: 'ytm-viz-meta-text', textContent: 'old' });
  const vid = makeEl('video');
  vid.currentSrc = 'https://example.com/audio.webm';
  vid.readyState = 4;
  vid.paused = false;
  vid.ended = false;
  songVideo.getBoundingClientRect = () => ({ width: 320, height: 240, top: 100, bottom: 340 });
  playerHost.getBoundingClientRect = () => ({ width: 320, height: 240, top: 100, bottom: 340, left: 0 });
  existing.appendChild(metaText);
  playerHost.appendChild(songVideo);
  playerHost.appendChild(existing);
  playerPage.appendChild(playerHost);
  playerPage.appendChild(vid);
  const docRoot = makeEl('html');
  const head = makeEl('head');
  const body = makeEl('body');
  docRoot.appendChild(head);
  docRoot.appendChild(body);
  body.appendChild(layout);
  body.appendChild(playerPage);

  function addContains(node) {
    node.contains = (target) => {
      let cur = target;
      while (cur) {
        if (cur === node) return true;
        cur = cur.parentNode;
      }
      return false;
    };
    node.children.forEach(addContains);
  }
  addContains(docRoot);
  assert.strictEqual(existing.parentElement.isConnected, undefined, 'Scenario 12: ensure Node.isConnected is undefined');

  const ctx = {
    console: { log: () => {} },
    Date,
    isFinite,
    Number,
    Array,
    Math,
    JSON,
    setInterval: () => 1,
    setTimeout: () => 1,
    clearInterval: () => {},
    clearTimeout: () => {},
    Response: function() {},
    Headers: function() {},
    innerHeight: 800,
    document: {
      head,
      body,
      documentElement: docRoot,
      getElementById: (id) => docRoot.querySelector('#' + id),
      querySelector: (s) => docRoot.querySelector(s),
      querySelectorAll: (s) => docRoot.querySelectorAll(s),
      createElement: (t) => makeEl(t),
      elementFromPoint: () => existing
    },
    window: null
  };
  ctx.window = ctx;
  ctx.getComputedStyle = () => ({ display: 'block', visibility: 'visible', opacity: '1' });

  vm.runInNewContext(optimizerNoReloadJs, ctx);
  assert.strictEqual(existing.className, 'is-playing', 'Scenario 12: fast-path must update is-playing via document.body.contains without Node.isConnected');
})();

// --- Test AudioFxManager ctx.suspend() lifecycle (Scenario 15) ---
(function testAudioFxSuspend() {
  let nextTimerId = 1;
  const timers = new Map();
  let suspendCount = 0;
  let resumeCount = 0;
  const fakeCtx = {
    state: 'running',
    currentTime: 0,
    createMediaElementSource: () => ({ connect: (n) => n }),
    createBiquadFilter: () => ({ type: '', frequency: { value: 0, setTargetAtTime: () => {} }, Q: { value: 0 }, gain: { value: 0, setTargetAtTime: () => {} }, connect: (n) => n }),
    createDynamicsCompressor: () => ({ threshold: { setTargetAtTime: () => {} }, knee: { setTargetAtTime: () => {} }, ratio: { setTargetAtTime: () => {} }, attack: { setTargetAtTime: () => {} }, release: { setTargetAtTime: () => {} }, connect: (n) => n }),
    createGain: () => ({ gain: { value: 1, setTargetAtTime: () => {} }, connect: (n) => n }),
    destination: {},
    suspend: () => { suspendCount++; fakeCtx.state = 'suspended'; return Promise.resolve(); },
    resume: () => { resumeCount++; fakeCtx.state = 'running'; return Promise.resolve(); }
  };
  const v = makeEl('video');
  v.currentSrc = 'blob:https://music.youtube.com/123';
  v.paused = false;
  v.ended = false;
  const docRoot = makeEl('html');
  const body = makeEl('body');
  docRoot.appendChild(body);
  body.appendChild(v);

  const ctx = {
    AudioContext: function() { return fakeCtx; },
    Date,
    Math,
    setTimeout: (fn) => { const id = nextTimerId++; timers.set(id, fn); return id; },
    clearTimeout: (id) => { timers.delete(id); },
    setInterval: () => 1,
    document: { querySelector: (s) => (s === 'video' ? v : null) },
    window: null
  };
  ctx.window = ctx;
  vm.runInNewContext(audioFxJs, ctx);
  assert.strictEqual(suspendCount, 0, 'Scenario 15a: active playback must not suspend AudioContext');
  v.paused = true;
  v.dispatchEvent({ type: 'pause' });
  Array.from(timers.values()).forEach((fn) => fn());
  assert.strictEqual(suspendCount, 1, 'Scenario 15b: pause suspends WebAudio AudioContext after settle delay');
  v.paused = false;
  v.dispatchEvent({ type: 'playing' });
  assert.strictEqual(resumeCount, 1, 'Scenario 15c: playing resumes WebAudio AudioContext');
})();

console.log('ALL_WEBVIEW_JS_SCENARIOS_PASSED');
