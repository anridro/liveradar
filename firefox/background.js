// Версия для Firefox: API браузера через browser.* (промисы).
// platforms.js подключается раньше этого файла (manifest → background.scripts).
const ext = globalThis.browser || globalThis.chrome;
const Platforms = (typeof self !== 'undefined' && self.Platforms) || require('./platforms.js');

// Все сайты, к которым нужен доступ (в Firefox пользователь подтверждает их отдельно).
const HOST_ORIGINS = (ext.runtime.getManifest && ext.runtime.getManifest().host_permissions) || [];
async function hasHostAccess() {
  try { return await ext.permissions.contains({ origins: HOST_ORIGINS }); } catch { return true; }
}

const ALARM_NAME = 'yt-live-check';
const FETCH_TIMEOUT_MS = 20000;
const CHECK_CONCURRENCY = 3;
const DEFAULT_ICON = 'icon128.png';

// ---------- Хранилище ----------
function ytStateText(s) {
  const n = (s.channels || []).filter((c) => Platforms.platformOf(c) === 'youtube').length;
  const api = s.ytApi || {};
  if (s.ytKey && n) {
    if (api.offUntil > Date.now()) {
      return (api.lastError || 'Ключ YouTube API не работает') + ' — до ' + new Date(api.offUntil).toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' })
        + ' проверяю по страницам. ' + Platforms.ytPaceText(s.ytPace, n, s.pollMinutes || 5);
    }
    return 'YouTube через API (свой ключ): раз в ' + Math.max(s.pollMinutes || 5, Platforms.ytApiMinutes(n)) + ' мин, ~' + Platforms.ytApiUnits(n) + ' ед. квоты за проверку';
  }
  return Platforms.ytPaceText(s.ytPace, n, s.pollMinutes || 5);
}

async function getState() {
  const s = await ext.storage.local.get(['channels', 'lastResults', 'pollMinutes', 'ytPace', 'ytKey', 'ytApi']);
  const x = await LRExtra.get();
  return {
    channels: s.channels || [],
    lastResults: s.lastResults || {},
    pollMinutes: s.pollMinutes || 5,
    ytPaceText: ytStateText(s),
    ytKeySet: !!s.ytKey,
    pausedUntil: x.pausedUntil, stopped: x.stopped, dismissed: x.dismissed, update: x.update,
    lastCheck: x.lastCheck, quiet: x.quiet, quietNow: x.quietNow, version: x.version, browser: x.browser, repo: x.repo, logCount: x.diagLog.length,
  };
}

// Последовательная очередь для операций, меняющих список каналов / результаты,
// чтобы параллельные add/remove/import/check не затирали друг друга.
let mutex = Promise.resolve();
function withLock(fn) {
  const run = mutex.then(fn, fn);
  mutex = run.catch(() => {});
  return run;
}

async function rescheduleAlarm(minutes) {
  await ext.alarms.clear(ALARM_NAME);
  await ext.alarms.create(ALARM_NAME, {
    periodInMinutes: Math.max(1, Number(minutes) || 5),
  });
}

async function ensureAlarm() {
  if ((await LRExtra.get()).stopped) return;   // «Стоп»: расписание снято
  const a = await ext.alarms.get(ALARM_NAME);
  if (!a) {
    const { pollMinutes } = await getState();
    await rescheduleAlarm(pollMinutes);
  }
}

function fetchText(url) {
  return fetch(url, {
    credentials: 'include',
    headers: { 'Accept-Language': 'ru-RU,ru;q=0.9,en;q=0.8' },
    signal: AbortSignal.timeout(FETCH_TIMEOUT_MS),
  }).then((res) => {
    if (!res.ok) throw new Error('HTTP ' + res.status);
    return res.text();
  });
}

// ---------- Нормализация ввода ----------
const HANDLE_RE = /^[\p{L}\p{N}_.\-·]{1,100}$/u;
const CHANNEL_ID_RE = /^UC[\w-]{22}$/;

function entryForHandle(handle) {
  const h = '@' + handle.replace(/^@/, '');
  return { key: h, label: h, url: `https://www.youtube.com/${encodeURIComponent(h).replace(/^%40/, '@')}/streams` };
}

function entryForChannelId(id) {
  return {
    key: `channel/${id}`,
    label: `channel/${id}`,
    url: `https://www.youtube.com/channel/${id}/streams`,
  };
}

function normalizeChannelInput(raw) {
  const s = (raw || '').trim();
  if (!s) return null;

  const other = Platforms.parsePlatformInput(s);
  if (other) return other;

  if (CHANNEL_ID_RE.test(s)) return entryForChannelId(s);

  if (/^https?:\/\//i.test(s) || /(^|\.)youtube\.com\//i.test(s)) {
    try {
      const u = new URL(/^https?:\/\//i.test(s) ? s : 'https://' + s);
      if (!/(^|\.)youtube\.com$/i.test(u.hostname)) return null;
      const parts = u.pathname.split('/').filter(Boolean).map((p) => {
        try { return decodeURIComponent(p); } catch { return p; }
      });

      const at = parts.find((p) => p.startsWith('@'));
      if (at && HANDLE_RE.test(at.slice(1))) return entryForHandle(at);

      const ci = parts.indexOf('channel');
      if (ci !== -1 && CHANNEL_ID_RE.test(parts[ci + 1] || '')) {
        return entryForChannelId(parts[ci + 1]);
      }

      if ((parts[0] === 'c' || parts[0] === 'user') && parts[1]) {
        return { resolveUrl: `https://www.youtube.com/${parts[0]}/${encodeURIComponent(parts[1])}` };
      }
      return null;
    } catch {
      return null;
    }
  }

  const nick = s.replace(/^@/, '');
  if (HANDLE_RE.test(nick)) return entryForHandle(nick);
  return null;
}

async function resolveLegacyUrl(url) {
  const html = await fetchText(url);
  const m =
    html.match(/<link rel="canonical" href="https:\/\/www\.youtube\.com\/channel\/(UC[\w-]{22})"/) ||
    html.match(/"externalId":"(UC[\w-]{22})"/) ||
    html.match(/"channelId":"(UC[\w-]{22})"/);
  if (!m) throw new Error('не удалось определить channel id');
  return entryForChannelId(m[1]);
}

// Превращает строку ввода в запись канала (с разрешением /c/ и /user/).
async function toEntry(raw) {
  const norm = normalizeChannelInput(raw);
  if (!norm) throw new Error('не распознан канал');
  if (norm.key) return norm;
  return resolveLegacyUrl(norm.resolveUrl);
}

// Разбор текста: по строке/пробелу/запятой, # — комментарий.
function splitInput(text) {
  // строка из нескольких слов: берём только похожее на ссылку/ник — подписи в файле не станут каналами
  const ref = (t) => /^@|[/.]/.test(t) || /^UC[\w-]{22}$/.test(t) || /^(twitch|tw|kick):./i.test(t);
  return String(text || '')
    .split(/\r?\n/)
    .map((l) => l.replace(/#.*$/, '').trim())
    .flatMap((l) => {
      const parts = l.split(/[\s,;]+/).filter(Boolean);
      return parts.length === 1 ? parts : parts.filter(ref);
    });
}

async function addMany(rawItems) {
  const result = { added: [], duplicates: [], invalid: [] };
  const entries = [];
  for (const raw of rawItems) {
    try {
      entries.push({ raw, entry: await toEntry(raw) });
    } catch (e) {
      result.invalid.push({ raw, error: e.message });
    }
  }

  // Проверка на повторы: тот же канал YouTube мог быть добавлен другой ссылкой (@ник / /channel/UC…).
  // Для новых каналов YouTube узнаём channelId со страницы канала и сравниваем с уже известными.
  const dec = (k) => { try { return decodeURIComponent(k).toLowerCase(); } catch { return k.toLowerCase(); } };
  const { lastResults: known } = await getState();
  const knownIds = new Map();
  for (const [k, r] of Object.entries(known)) {
    if (r && r.channelId) knownIds.set(r.channelId, k);
    if (r && r.handle) knownIds.set('@' + String(r.handle).replace(/^@/, '').toLowerCase(), k);
  }
  for (const it of entries) {
    if ((it.entry.platform || 'youtube') !== 'youtube') continue;
    try {
      const p = parseChannelPage(await fetchText(it.entry.url));
      it.channelId = p.channelId || null;
      it.handle = p.handle ? p.handle.toLowerCase() : null;
    } catch { /* не удалось открыть канал — сравниваем только по ссылке */ }
  }

  await withLock(async () => {
    const { channels } = await getState();
    const keys = new Set(channels.map((c) => dec(c.key)));
    const ids = new Set();
    for (const { raw, entry, channelId, handle } of entries) {
      const k = dec(entry.key);
      if (keys.has(k) || (channelId && (knownIds.has(channelId) || ids.has(channelId))) || (handle && knownIds.has(handle))) {
        result.duplicates.push(raw); continue;
      }
      if (channelId) { ids.add(channelId); knownIds.set(channelId, entry.key); }
      if (handle) knownIds.set(handle, entry.key);
      keys.add(k);
      channels.push({ key: entry.key, label: entry.label, url: entry.url, platform: entry.platform || 'youtube' });
      result.added.push(entry.label);
    }
    await ext.storage.local.set({ channels });
  });

  if (result.added.length) checkAll();
  return result;
}

// ---------- Парсинг страницы ----------
function extractJsonVar(html, marker) {
  const start = html.indexOf(marker);
  if (start === -1) return null;
  const jsonStart = html.indexOf('{', start + marker.length);
  if (jsonStart === -1) return null;
  let depth = 0, inStr = false, esc = false, end = -1;
  for (let i = jsonStart; i < html.length; i++) {
    const ch = html[i];
    if (inStr) {
      if (esc) esc = false;
      else if (ch === '\\') esc = true;
      else if (ch === '"') inStr = false;
    } else {
      if (ch === '"') inStr = true;
      else if (ch === '{') depth++;
      else if (ch === '}') {
        depth--;
        if (depth === 0) { end = i + 1; break; }
      }
    }
  }
  if (end === -1) return null;
  try { return JSON.parse(html.slice(jsonStart, end)); } catch { return null; }
}

function extractInitialData(html) {
  return extractJsonVar(html, 'var ytInitialData =') ||
         extractJsonVar(html, 'window["ytInitialData"] =');
}

// Собирает все объекты с заданным ключом (обход в глубину).
function collectAll(obj, key, out = []) {
  if (!obj || typeof obj !== 'object') return out;
  if (Array.isArray(obj)) {
    for (const v of obj) collectAll(v, key, out);
    return out;
  }
  if (obj[key]) out.push(obj[key]);
  for (const k in obj) collectAll(obj[k], key, out);
  return out;
}

function lockupBadges(lockup) {
  const res = [];
  const ov = lockup?.contentImage?.thumbnailViewModel?.overlays || [];
  for (const o of ov) {
    const badges = o?.thumbnailBottomOverlayViewModel?.badges ||
                   o?.thumbnailOverlayBadgeViewModel?.thumbnailBadges || [];
    for (const b of badges) if (b.thumbnailBadgeViewModel) res.push(b.thumbnailBadgeViewModel);
  }
  return res;
}

function isLiveBadge(b) {
  return b.badgeStyle === 'THUMBNAIL_OVERLAY_BADGE_STYLE_LIVE' ||
         /В ЭФИРЕ|^LIVE$|EN VIVO|DIREKT/i.test(b.text || '');
}

const VIEWERS_HINT = /зрител|смотр|watching|viewers/i;
const NUMBER_RE = /\d[\d\s.,  ]*(?:\s*(?:тыс\.?|млн|млрд|K|M|B))?/i;

function extractViewers(rows) {
  for (const row of rows || []) {
    for (const part of row.metadataParts || []) {
      const t = part?.text?.content || '';
      if (VIEWERS_HINT.test(t)) {
        const m = t.match(NUMBER_RE);
        if (m) return m[0].replace(/[  ]/g, ' ').trim();
      }
    }
  }
  return null;
}

// Аватарка и handle канала из pageHeaderViewModel.
function extractChannelHeader(data) {
  const header = collectAll(data, 'pageHeaderViewModel')[0] || null;
  let avatar = null, handle = null, title = null;

  if (header) {
    const sources = header?.image?.decoratedAvatarViewModel?.avatar?.avatarViewModel?.image?.sources || [];
    const best = sources.slice().sort((a, b) => (b.width || 0) - (a.width || 0))[0];
    if (best?.url) avatar = best.url.startsWith('//') ? 'https:' + best.url : best.url;

    const rows = header?.metadata?.contentMetadataViewModel?.metadataRows || [];
    for (const row of rows) {
      for (const part of row.metadataParts || []) {
        const t = part?.text?.content || '';
        if (t.startsWith('@') && !handle) handle = t;
      }
    }
    title = header?.title?.dynamicTextViewModel?.text?.content || null;
  }
  return { avatar, handle, title };
}

function parseChannelPage(html) {
  const data = extractInitialData(html);
  if (!data) throw new Error('нет ytInitialData');

  const { avatar, handle, title: channelTitle } = extractChannelHeader(data);
  // channelId (UC…) — чтобы находить один и тот же канал, добавленный разными ссылками (@ник и /channel/UC…)
  const channelId = data?.metadata?.channelMetadataRenderer?.externalId
    || (html.match(/"externalId":"(UC[\w-]{22})"/) || [])[1] || null;
  const base = { live: false, avatar, handle, channelTitle, channelId };

  // Новый формат: ищем среди ВСЕХ карточек ту, что в эфире
  // (первой может стоять запланированная трансляция).
  for (const lockup of collectAll(data, 'lockupViewModel')) {
    if (!lockupBadges(lockup).some(isLiveBadge)) continue;
    const meta = lockup?.metadata?.lockupMetadataViewModel;
    return {
      ...base,
      live: true,
      videoId: lockup.contentId || null,
      title: meta?.title?.content || '',
      viewers: extractViewers(meta?.metadata?.contentMetadataViewModel?.metadataRows),
    };
  }

  // Старый формат (videoRenderer) — YouTube иногда отдаёт его.
  for (const v of collectAll(data, 'videoRenderer')) {
    const live =
      (v.thumbnailOverlays || []).some((o) => o.thumbnailOverlayTimeStatusRenderer?.style === 'LIVE') ||
      (v.badges || []).some((b) => b.metadataBadgeRenderer?.style === 'BADGE_STYLE_TYPE_LIVE_NOW');
    if (!live) continue;
    const vc = v.viewCountText?.runs?.map((r) => r.text).join('') || v.viewCountText?.simpleText || '';
    const m = vc.match(NUMBER_RE);
    return {
      ...base,
      live: true,
      videoId: v.videoId || null,
      title: v.title?.runs?.map((r) => r.text).join('') || v.title?.simpleText || '',
      viewers: m ? m[0].trim() : null,
    };
  }

  return base;
}

// Время начала эфира берём со страницы просмотра.
async function fetchStreamStart(videoId) {
  const html = await fetchText(`https://www.youtube.com/watch?v=${videoId}`);
  const m = html.match(/"liveBroadcastDetails":\{[^}]*?"startTimestamp":"([^"]+)"/) ||
            html.match(/"startTimestamp":"([^"]+)"/);
  const t = m ? Date.parse(m[1]) : NaN;
  return Number.isFinite(t) ? t : null;
}

// Аватар для уведомления: удалённые URL в ext.notifications не принимаются,
// поэтому конвертируем в data:URL.
async function iconForNotification(url) {
  if (!url) return DEFAULT_ICON;
  try {
    const res = await fetch(url, { signal: AbortSignal.timeout(10000) });
    if (!res.ok) return DEFAULT_ICON;
    const blob = await res.blob();
    const buf = new Uint8Array(await blob.arrayBuffer());
    let bin = '';
    for (let i = 0; i < buf.length; i += 0x8000) {
      bin += String.fromCharCode.apply(null, buf.subarray(i, i + 0x8000));
    }
    return `data:${blob.type || 'image/jpeg'};base64,${btoa(bin)}`;
  } catch {
    return DEFAULT_ICON;
  }
}

async function notifyLive(ch, r) {
  if ((await LRExtra.get()).quietNow) return;   // режим тишины: эфир виден в окне расширения, но без уведомления
  const iconUrl = await iconForNotification(r.avatar);
  const opts = {
    type: 'basic',
    iconUrl,
    title: `🔴 ${r.handle || r.channelTitle || ch.label} в эфире · ${Platforms.PLATFORM_NAMES[Platforms.platformOf(ch)]}`,
    message: (r.title || 'Прямой эфир') +
      (r.category ? ` · ${r.category}` : '') +
      (r.viewers ? ` — ${r.viewers} зрителей` : ''),
    priority: 2,
  };
  const id = `live|${encodeURIComponent(r.url || '')}|${Date.now()}`;
  try {
    await ext.notifications.create(id, opts);
  } catch {
    // Если не подошла иконка — пробуем со стандартной.
    try { await ext.notifications.create(id, { ...opts, iconUrl: DEFAULT_ICON }); } catch {}
  }
}

// ---------- Проверка ----------
// ---------- YouTube: безопасный темп (см. Platforms.ytPeriod) ----------
// Сначала лёгкая RSS-лента канала, страница канала — только если она нужна (Platforms.ytNeedPage).
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let ytStats = { pages: 0, feeds: 0, blocks: 0, skipped: 0 };
let forceYt = false;   // ручная проверка: YouTube сразу, если он сейчас не ограничивает

async function checkYouTube(ch, prev) {
  const now = Date.now();
  const cid = Platforms.ytChannelId(ch, prev);
  let feedIds = null, feedBad = prev.feedBad || 0;
  if (cid && Platforms.ytFeedUsable(prev, now)) {
    try {
      feedIds = Platforms.parseYtFeed(await fetchText(Platforms.ytFeedUrl(cid)));
      feedBad = 0;
      ytStats.feeds++;
    } catch (e) {
      if (Platforms.isYtBlock(e.message)) throw e;
      feedBad = now;   // у некоторых каналов ленты нет — тогда обходимся страницей
    }
  }
  if (!Platforms.ytNeedPage(prev, feedIds, now)) {
    return { ...prev, feedIds, feedBad, checkedAt: now, viaFeed: true, error: null };
  }
  if (feedIds) await sleep(400 + Math.random() * 600);
  ytStats.pages++;
  const html = await fetchText(ch.url);
  const parsed = parseChannelPage(html);
  return { ...parsed, upcoming: Platforms.ytHasUpcoming(html), pageAt: now, feedIds: feedIds || prev.feedIds || null, feedBad };
}

async function checkChannel(ch, prev, pre) {
  try {
    const platform = Platforms.platformOf(ch);
    let r;
    if (platform === 'youtube' && pre) {
      // результат уже получен через YouTube Data API (свой ключ)
      r = { ...pre, url: pre.videoId ? `https://www.youtube.com/watch?v=${pre.videoId}` : null };
      if (r.live && !r.startedAt && prev.videoId === r.videoId) r.startedAt = prev.startedAt || null;
    } else if (platform === 'youtube') {
      const y = await checkYouTube(ch, prev);
      if (y.viaFeed) return y;   // по ленте ничего нового — статус прежний, страницу не открывали
      r = {
        ...y,
        platform,
        url: y.videoId ? `https://www.youtube.com/watch?v=${y.videoId}` : null,
      };
    } else {
      r = await Platforms.checkPlatform(ch, {
        fetch: (u, o) => fetch(u, o),
        credentials: 'include',
        timeoutMs: FETCH_TIMEOUT_MS,
      });
      if (!r.live) r.url = null;
    }
    r.notifiedVideoId = prev.notifiedVideoId || null;
    r.checkedAt = Date.now();

    if (r.live && r.videoId) {
      if (platform !== 'youtube' || r.startedAt) {
        // У Twitch и Kick время начала приходит сразу.
      } else if (prev.videoId === r.videoId && prev.startedAt) {
        r.startedAt = prev.startedAt;
      } else {
        try { r.startedAt = await fetchStreamStart(r.videoId); } catch { r.startedAt = null; }
      }
      // Уведомляем один раз на каждую трансляцию (ошибки проверки не вызывают повтор).
      if (r.notifiedVideoId !== r.videoId) {
        r.notifiedVideoId = r.videoId;
        await notifyLive(ch, r);
      }
    }
    return r;
  } catch (e) {
    const msg = e?.name === 'TimeoutError' ? 'таймаут' : (e?.message || String(e));
    // YouTube ограничил запросы: оставляем прежний статус, чтобы не было ложных «завершил эфир»
    if (Platforms.isYtBlock(msg) && Platforms.platformOf(ch) === 'youtube') {
      return { ...prev, error: 'YouTube временно ограничил запросы (' + msg + '), статус с прошлой проверки', checkedAt: Date.now(), viaFeed: false };
    }
    return {
      platform: prev.platform || Platforms.platformOf(ch),
      avatar: prev.avatar || null,
      handle: prev.handle || null,
      channelTitle: prev.channelTitle || null,
      notifiedVideoId: prev.notifiedVideoId || null,
      live: false,
      error: msg,
      checkedAt: Date.now(),
    };
  }
}

async function doCheckAll() {
  const { channels, lastResults, pollMinutes } = await getState();
  const store = (globalThis.browser || globalThis.chrome).storage.local;
  const { ytPace, ytKey, ytApi: ytApi0 } = await store.get(['ytPace', 'ytKey', 'ytApi']);
  const fresh = {};
  const allYt = channels.filter((c) => Platforms.platformOf(c) === 'youtube');
  const other = channels.filter((c) => Platforms.platformOf(c) !== 'youtube');
  const start = Date.now();
  const manual = forceYt; forceYt = false;
  const ytNow = allYt.length > 0 && Platforms.ytDue(ytPace, start, manual);
  // новые каналы (ещё ни разу не проверены) — сразу, остальные YouTube — в безопасном темпе
  let yt = ytNow ? allYt : allYt.filter((c) => !lastResults[c.key]?.checkedAt);
  // Свой ключ YouTube API: YouTube — через API, по страницам — только то, что API не смог
  const apiPre = {};
  const ytApi = { ...(ytApi0 || {}) };
  if (ytKey && allYt.length && !(ytApi.offUntil > start)) {
    if (manual || !(ytApi.nextAt > start) || allYt.some((c) => !lastResults[c.key]?.checkedAt)) {
      let res;
      try { res = await Platforms.ytApiCheckAll(allYt, (k) => lastResults[k], ytKey, { fetch: (u, o) => fetch(u, o), timeoutMs: FETCH_TIMEOUT_MS }); }
      catch (e) { res = { results: {}, fatal: 'net', error: e.message }; }
      ytApi.nextAt = start + Math.max(pollMinutes, Platforms.ytApiMinutes(allYt.length)) * 60000 - 45000;
      if (res.fatal) {
        // лимит исчерпан или ключ не работает — пока проверяем по страницам в безопасном темпе
        ytApi.offUntil = start + (res.fatal === 'quota' ? 6 * 3600000 : res.fatal === 'key' ? 3600000 : 10 * 60000);
        ytApi.lastError = res.error;
        LRExtra.log('youtube api', res.error);
      } else {
        ytApi.lastError = '';
        for (const k in res.results) if (!res.results[k].error) apiPre[k] = res.results[k];
        yt = allYt.filter((c) => !apiPre[c.key]);
      }
    } else yt = allYt.filter((c) => !lastResults[c.key]?.checkedAt);
    await store.set({ ytApi });
  }
  const period = Platforms.ytPeriod(ytPace, allYt.length, pollMinutes);
  ytStats = { pages: 0, feeds: 0, blocks: 0, skipped: 0 };
  let i = 0;
  const worker = async () => {
    while (i < other.length) {
      const ch = other[i++];
      fresh[ch.key] = await checkChannel(ch, lastResults[ch.key] || {});
    }
  };
  // YouTube — по одному каналу с паузой; после 3 отказов подряд остальные пропускаем (статус прежний)
  const ytWorker = async () => {
    let row = 0;
    for (let k = 0; k < yt.length; k++) {
      if (row >= 3) { ytStats.skipped += yt.length - k; break; }
      if (k) {
        await sleep(manual ? 800 + Math.random() * 700 : Platforms.ytGap(yt.length, period, 4000));
        (globalThis.browser || globalThis.chrome).runtime.getPlatformInfo().catch(() => {});   // не даём фоновой странице уснуть
      }
      const ch = yt[k];
      const r = await checkChannel(ch, lastResults[ch.key] || {});
      if (Platforms.isYtBlock(r.error)) { row++; ytStats.blocks++; } else if (!r.error) row = 0;
      fresh[ch.key] = r;
    }
  };
  const apiWorker = async () => {
    for (const ch of allYt) if (apiPre[ch.key]) fresh[ch.key] = await checkChannel(ch, lastResults[ch.key] || {}, apiPre[ch.key]);
  };
  await Promise.all([...Array.from({ length: CHECK_CONCURRENCY }, worker), ytWorker(), apiWorker()]);
  if (ytNow && yt.length) {
    const pace = Platforms.ytAfterRound(ytPace, allYt.length, pollMinutes, start, ytStats);
    await store.set({ ytPace: pace });
    if (pace.changed === 'slower') LRExtra.log('проверка youtube', `YouTube ограничил запросы — проверяю YouTube реже: раз в ${pace.period} мин`);
  }

  // Сохраняем только для каналов, которые всё ещё в списке (их могли удалить во время проверки).
  await withLock(async () => {
    const cur = await getState();
    const next = {};
    for (const ch of cur.channels) {
      next[ch.key] = fresh[ch.key] || cur.lastResults[ch.key] || undefined;
      if (!next[ch.key]) delete next[ch.key];
      // в журнал — новые ошибки (без имени канала: журнал уходит в публичный отчёт)
      const f = fresh[ch.key], was = lastResults[ch.key];
      if (f && f.error && (!was || was.error !== f.error)) LRExtra.log('проверка ' + (f.platform || Platforms.platformOf(ch)), f.error);
    }
    const dismissed = LRExtra.prune(cur.dismissed, next);
    await ext.storage.local.set({ lastResults: next, dismissed, lastCheck: Date.now() });
    await updateBadge(cur.channels, next);
  });
}

async function updateBadge(channels, results) {
  const { dismissed } = await LRExtra.get();
  const n = channels.filter((c) => results[c.key]?.live && !LRExtra.hidden(dismissed, c.key, results[c.key])).length;
  await ext.action.setBadgeBackgroundColor({ color: '#CC0000' });
  await ext.action.setBadgeText({ text: n ? (n > 1 ? String(n) : 'LIVE') : '' });
}

// Не даём проверкам идти параллельно; если запрошена ещё одна во время текущей —
// выполним её сразу после.
let checkPromise = null;
let rerun = false;
function checkAll(manual) {
  if (manual) forceYt = true;
  if (checkPromise) { rerun = true; return checkPromise; }
  checkPromise = (async () => {
    try {
      do { rerun = false; await doCheckAll(); } while (rerun);
    } finally {
      checkPromise = null;
    }
  })();
  return checkPromise;
}

// ---------- Жизненный цикл ----------
ext.runtime.onInstalled.addListener(async () => {
  const { pollMinutes, stopped } = await getState();
  if (stopped) return;   // после обновления расширения «Стоп» сохраняется
  await rescheduleAlarm(pollMinutes);
  LRExtra.maybeUpdate();
  // Без доступа к сайтам проверки не работают — сразу открываем настройки с кнопкой «Разрешить».
  if (!(await hasHostAccess())) ext.runtime.openOptionsPage();
  else checkAll();
});

// Разрешение выдали в настройках или в about:addons — сразу проверяем.
if (ext.permissions && ext.permissions.onAdded) {
  ext.permissions.onAdded.addListener(() => checkAll());
}

ext.runtime.onStartup.addListener(async () => {
  await ensureAlarm();
  if (await LRExtra.autoAllowed()) checkAll();
  LRExtra.maybeUpdate();
});

ext.alarms.onAlarm.addListener(async (a) => {
  if (a.name !== ALARM_NAME) return;
  if (await LRExtra.autoAllowed()) checkAll();
  LRExtra.maybeUpdate();
});

ext.notifications.onClicked.addListener((id) => {
  const [, enc] = id.split('|');
  const url = enc ? decodeURIComponent(enc) : '';
  if (/^https:\/\//.test(url)) ext.tabs.create({ url });
  ext.notifications.clear(id);
});

// ---------- Сообщения ----------
const handlers = {
  async addChannel(msg) {
    const r = await addMany([msg.raw]);
    if (r.added.length) return { ok: true, entry: { label: r.added[0] } };
    if (r.duplicates.length) return { ok: false, error: 'Этот канал уже в списке (возможно, под другой ссылкой)' };
    return { ok: false, error: r.invalid[0]?.error || 'Не распознан канал' };
  },

  async addChannels(msg) {
    const items = splitInput(msg.text);
    if (!items.length) return { ok: false, error: 'Нет ссылок' };
    return { ok: true, ...(await addMany(items)) };
  },

  async importChannels(msg) {
    if (msg.replace) {
      await withLock(() => ext.storage.local.set({ channels: [], lastResults: {} }));
    }
    const items = Array.isArray(msg.items) ? msg.items : splitInput(msg.text);
    const r = await addMany(items);
    if (!r.added.length) {
      const { channels, lastResults } = await getState();
      await updateBadge(channels, lastResults);
    }
    return { ok: true, ...r };
  },

  async exportChannels() {
    const { channels } = await getState();
    return { ok: true, urls: channels.map((c) => c.url.replace(/\/streams$/, '')) };
  },

  async removeChannel(msg) {
    await withLock(async () => {
      const { channels, lastResults } = await getState();
      const filtered = channels.filter((c) => c.key !== msg.key);
      delete lastResults[msg.key];
      await ext.storage.local.set({ channels: filtered, lastResults });
      await updateBadge(filtered, lastResults);
    });
    return { ok: true };
  },

  async setPollMinutes(msg) {
    const m = Math.max(1, Math.min(60, Math.round(Number(msg.minutes)) || 5));
    await ext.storage.local.set({ pollMinutes: m });
    await rescheduleAlarm(m);
    return { ok: true, minutes: m };
  },

  getState,

  async hostAccess() {
    return { ok: true, granted: await hasHostAccess() };
  },

  // ---------- пауза / стоп ----------
  async setPause(msg) {
    const m = Math.max(0, Number(msg.minutes) || 0);
    await ext.storage.local.set({ pausedUntil: m ? Date.now() + m * 60000 : 0 });
    return getState();
  },

  async setStopped(msg) {
    await ext.storage.local.set({ stopped: !!msg.stopped, pausedUntil: 0 });
    if (msg.stopped) await ext.alarms.clear(ALARM_NAME);
    else { const { pollMinutes } = await getState(); await rescheduleAlarm(pollMinutes); }
    return getState();
  },

  // ---------- скрыть эфир до его конца ----------
  async dismiss(msg) {
    await withLock(async () => {
      const { dismissed } = await LRExtra.get();
      dismissed[msg.key] = msg.videoId || '';
      await ext.storage.local.set({ dismissed });
      const { channels, lastResults } = await getState();
      await updateBadge(channels, lastResults);
    });
    return { ok: true };
  },

  async setYtKey(msg) {
    await ext.storage.local.set({ ytKey: String(msg.key || '').trim().slice(0, 100), ytApi: {} });
    checkAll(true);
    return getState();
  },

  async setQuiet(msg) {
    const ok = (t) => /^\d{1,2}:\d{2}$/.test(String(t || ''));
    const q = { on: !!msg.on, from: ok(msg.from) ? msg.from : '23:00', to: ok(msg.to) ? msg.to : '08:00' };
    await ext.storage.local.set({ quiet: q });
    return getState();
  },

  // Убрать повторы одного канала: оставить первую запись, остальные удалить.
  async removeDuplicates(msg) {
    let removed = 0;
    await withLock(async () => {
      const { channels, lastResults } = await getState();
      const drop = new Set(msg.keys || []);
      const next = channels.filter((c) => !drop.has(c.key));
      removed = channels.length - next.length;
      for (const k of drop) delete lastResults[k];
      await ext.storage.local.set({ channels: next, lastResults });
      await updateBadge(next, lastResults);
    });
    return { ok: true, removed };
  },

  async undismiss() {
    await ext.storage.local.set({ dismissed: {} });
    const { channels, lastResults } = await getState();
    await updateBadge(channels, lastResults);
    return { ok: true };
  },

  // ---------- диагностика и обновления ----------
  async diag() {
    return { ok: true, report: await LRExtra.selfTest(await getState(), typeof hasHostAccess === 'function' ? hasHostAccess : null) };
  },

  async clearDiag() {
    await ext.storage.local.set({ diagLog: [] });
    return { ok: true };
  },

  async checkUpdate() {
    try { return { ok: true, update: await LRExtra.checkUpdate() }; }
    catch (e) { LRExtra.log('обновления', e.message); return { ok: false, error: e.message }; }
  },

  async checkNow() {
    await checkAll(true);
    return getState();
  },
};

ext.runtime.onMessage.addListener((msg, _sender, sendResponse) => {
  const h = handlers[msg?.type];
  if (!h) { sendResponse({ ok: false, error: 'unknown message' }); return false; }
  Promise.resolve()
    .then(() => h(msg))
    .then(sendResponse, (e) => sendResponse({ ok: false, error: e?.message || String(e) }));
  return true;
});

// Экспорт для тестов в Node
if (typeof module !== 'undefined') {
  module.exports = { normalizeChannelInput, splitInput, parseChannelPage, extractViewers, checkChannel };
}
