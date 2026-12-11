// LiveRadar: пауза и остановка проверок, скрытые эфиры, журнал ошибок, самодиагностика, проверка обновлений.
// Общий файл фона для Chrome (extension/) и Firefox (firefox/): подключается до background.js.
(function (root) {
  'use strict';
  const ext = root.browser || root.chrome;
  const REPO = 'https://github.com/anridro/liveradar';
  const VERSION = ext.runtime.getManifest().version;
  const BROWSER = /Firefox\//.test(root.navigator ? navigator.userAgent : '') ? 'Firefox' : 'Chrome';
  const KEYS = ['pausedUntil', 'stopped', 'dismissed', 'diagLog', 'update', 'lastCheck', 'quiet'];
  const QUIET = { on: false, from: '23:00', to: '08:00' };
  const mins = (s) => { const m = String(s || '').match(/^(\d{1,2}):(\d{2})$/); return m ? Number(m[1]) * 60 + Number(m[2]) : 0; };
  // Режим тишины: каждый день в одно и то же время уведомления не показываются (интервал может переходить через полночь).
  function inQuiet(q, d = new Date()) {
    if (!q || !q.on) return false;
    const a = mins(q.from), b = mins(q.to), n = d.getHours() * 60 + d.getMinutes();
    if (a === b) return false;
    return a < b ? n >= a && n < b : n >= a || n < b;
  }

  async function get() {
    const s = await ext.storage.local.get(KEYS);
    return {
      pausedUntil: s.pausedUntil || 0, stopped: !!s.stopped, dismissed: s.dismissed || {},
      diagLog: s.diagLog || [], update: s.update || {}, lastCheck: s.lastCheck || 0,
      quiet: { ...QUIET, ...(s.quiet || {}) }, quietNow: inQuiet({ ...QUIET, ...(s.quiet || {}) }),
      version: VERSION, browser: BROWSER, repo: REPO,
    };
  }

  // Проверки по расписанию разрешены (ручная проверка кнопкой работает всегда).
  async function autoAllowed() {
    const x = await get();
    return !x.stopped && Date.now() >= x.pausedUntil;
  }

  function stateText(x) {
    if (x.stopped) return 'остановлены';
    if (x.pausedUntil > Date.now()) return 'пауза до ' + new Date(x.pausedUntil).toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' });
    return 'работают';
  }

  // ---------- журнал ошибок: последние 60, повтор подряд увеличивает счётчик ----------
  let chain = Promise.resolve();
  function log(src, msg) {
    msg = String(msg || '').slice(0, 1500);
    if (!msg) return chain;
    chain = chain.then(async () => {
      const { diagLog = [] } = await ext.storage.local.get('diagLog');
      const last = diagLog[diagLog.length - 1];
      if (last && last.s === src && last.m === msg) { last.t = Date.now(); last.n = (last.n || 1) + 1; }
      else diagLog.push({ t: Date.now(), s: src, m: msg });
      await ext.storage.local.set({ diagLog: diagLog.slice(-60) });
    }).catch(() => {});
    return chain;
  }
  if (root.addEventListener) {
    root.addEventListener('error', (e) => log('сбой расширения', (e.message || '') + (e.filename ? ' @ ' + e.filename.split('/').pop() + ':' + e.lineno : '')));
    root.addEventListener('unhandledrejection', (e) => log('сбой расширения', (e.reason && (e.reason.stack || e.reason.message)) || String(e.reason)));
  }

  // ---------- скрытые эфиры: крестик скрывает эфир, пока идёт эта же трансляция ----------
  const hidden = (dismissed, key, r) => !!(r && r.live && dismissed[key] && dismissed[key] === (r.videoId || ''));
  function prune(dismissed, results) {
    const out = {};
    for (const k in dismissed) if (hidden(dismissed, k, results[k])) out[k] = dismissed[k];
    return out;
  }

  // ---------- обновления: версия в manifest.json на GitHub ----------
  function cmp(a, b) {
    const x = String(a).split('.').map(Number), y = String(b).split('.').map(Number);
    for (let i = 0; i < Math.max(x.length, y.length); i++) { const d = (x[i] || 0) - (y[i] || 0); if (d) return d; }
    return 0;
  }
  async function checkUpdate() {
    const dir = BROWSER === 'Firefox' ? 'firefox' : 'extension';
    const r = await fetch(`https://raw.githubusercontent.com/anridro/liveradar/main/${dir}/manifest.json`, { cache: 'no-store', signal: AbortSignal.timeout(15000) });
    if (!r.ok) throw new Error('GitHub: HTTP ' + r.status);
    const latest = (await r.json()).version;
    const update = { checked: Date.now(), latest, newer: cmp(latest, VERSION) > 0 };
    await ext.storage.local.set({ update });
    return update;
  }
  async function maybeUpdate() {
    const x = await get();
    if (Date.now() - (x.update.checked || 0) > 864e5) checkUpdate().catch((e) => log('обновления', e.message));
  }

  // ---------- самодиагностика ----------
  async function probe(url, opts) {
    const t = Date.now();
    try {
      const r = await fetch(url, { ...opts, signal: AbortSignal.timeout(15000) });
      return (r.ok ? 'ok' : 'ОШИБКА: HTTP ' + r.status) + `, ${Date.now() - t} мс`;
    } catch (e) {
      return `ОШИБКА: ${e.name === 'TimeoutError' ? 'таймаут' : e.message} (${Date.now() - t} мс)`;
    }
  }
  async function selfTest(state, hostAccess) {
    const x = await get();
    const L = [];
    L.push(`LiveRadar ${BROWSER} ${VERSION}`, 'Браузер: ' + navigator.userAgent, 'Время: ' + new Date().toLocaleString('ru-RU'), '');
    L.push('— Разрешения');
    try { if (ext.notifications.getPermissionLevel) L.push('Уведомления: ' + (await ext.notifications.getPermissionLevel())); } catch {}
    if (hostAccess) L.push('Доступ к сайтам: ' + ((await hostAccess()) ? 'есть' : 'НЕТ — проверки не работают'));
    L.push('', '— Проверки');
    const by = {}, err = {};
    for (const ch of state.channels) {
      const p = ch.platform || (/^twitch:/.test(ch.key) ? 'twitch' : /^kick:/.test(ch.key) ? 'kick' : 'youtube');
      by[p] = (by[p] || 0) + 1;
      const r = state.lastResults[ch.key];
      if (r && r.error) (err[p] = err[p] || []).push(r.error);
    }
    L.push('Каналов: ' + state.channels.length + ' ' + JSON.stringify(by));
    for (const p in err) L.push(`С ошибкой (${p}): ${err[p].length}, например: ${err[p][0]}`);
    L.push(`Интервал: ${state.pollMinutes} мин; состояние: ${stateText(x)}`);
    L.push('Ключ YouTube API: ' + (state.ytKeySet ? 'задан' : 'не задан'));
    if (state.ytPaceText) L.push(state.ytPaceText);
    L.push('Режим тишины: ' + (x.quiet.on ? `${x.quiet.from}–${x.quiet.to}` + (x.quietNow ? ' (сейчас тишина)' : '') : 'выключен'));
    L.push('Последняя проверка: ' + (x.lastCheck ? new Date(x.lastCheck).toLocaleString('ru-RU') : 'не было'));
    L.push('', '— Доступность площадок');
    L.push('YouTube: ' + await probe('https://www.youtube.com/robots.txt'));
    L.push('Twitch: ' + await probe('https://gql.twitch.tv/gql', { method: 'POST', headers: { 'Client-Id': 'kimne78kx3ncx6brgo4mv6wki5h1ko', 'Content-Type': 'text/plain;charset=UTF-8' }, body: '{"query":"query{user(login:\\"twitch\\"){id}}"}' }));
    L.push('Kick: ' + await probe('https://kick.com/api/v2/channels/kick', { headers: { Accept: 'application/json' }, credentials: 'include' }));
    L.push('GitHub (обновления): ' + await probe('https://raw.githubusercontent.com/anridro/liveradar/main/README.md'));
    const lg = x.diagLog.slice().reverse();
    L.push('', `— Журнал ошибок (${lg.length}, новые сверху)`);
    for (const e of lg.slice(0, 25)) L.push(new Date(e.t).toLocaleString('ru-RU') + ' · ' + e.s + (e.n > 1 ? ` (×${e.n})` : '') + '\n' + e.m);
    return L.join('\n');
  }

  root.LRExtra = { inQuiet, QUIET, REPO, VERSION, BROWSER, get, autoAllowed, stateText, log, hidden, prune, checkUpdate, maybeUpdate, selfTest, cmp };
})(typeof self !== 'undefined' ? self : this);
