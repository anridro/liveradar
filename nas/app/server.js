'use strict';
// LiveRadar — серверная версия (NAS, компьютер, Raspberry Pi, роутер, Android/Termux).
// Без внешних зависимостей: только Node.js 18+ (встроенные fetch, http, fs).

const http = require('node:http');
const fs = require('node:fs');
const fsp = require('node:fs/promises');
const path = require('node:path');

if (typeof fetch !== 'function' || typeof AbortSignal?.timeout !== 'function') {
  console.error(`Нужен Node.js 18 или новее (сейчас ${process.version}). Обновите Node.js.`);
  process.exit(1);
}

const Platforms = require('./platforms.js');
const APP_VERSION = '2.0.0';
// Файлы программы, которые скачивает автообновление (новая версия может дополнить список).
const UPDATE_FILES = ['server.js', 'platforms.js', 'index.html'];
const UPDATE_SOURCE = (process.env.LIVERADAR_SOURCE || 'https://raw.githubusercontent.com/anridro/liveradar/main/nas/app').replace(/\/$/, '');
const REPO = 'https://github.com/anridro/liveradar';

// ---------- Файл настроек config.env (для запуска без Docker) ----------
// Строки вида КЛЮЧ=значение; # — комментарий. Переменные окружения (Docker/Portainer)
// важнее файла: файл задаёт только то, что не задано в окружении.
function loadConfigFile(file) {
  let text;
  try { text = fs.readFileSync(file, 'utf8'); } catch { return false; }
  for (const raw of text.replace(/^﻿/, '').split(/\r?\n/)) {
    const line = raw.trim();
    if (!line || line.startsWith('#')) continue;
    const m = line.match(/^([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$/);
    if (!m) continue;
    let val = m[2].trim();
    if (/^(["']).*\1$/.test(val)) val = val.slice(1, -1);
    else val = val.replace(/\s+#.*$/, '');
    if (process.env[m[1]] === undefined || process.env[m[1]] === '') process.env[m[1]] = val;
  }
  return true;
}
const CONFIG_FILE = process.env.CONFIG_FILE || path.join(__dirname, 'config.env');
const configLoaded = loadConfigFile(CONFIG_FILE);

// Папка данных: в Docker — /data, без Docker — папка data рядом с server.js.
function defaultDataDir() {
  try { fs.accessSync('/data', fs.constants.W_OK); return '/data'; } catch { return path.join(__dirname, 'data'); }
}

// ---------- Настройки ----------
const ENV = {
  token: (process.env.TELEGRAM_BOT_TOKEN || '').trim(),
  chatIds: (process.env.TELEGRAM_CHAT_ID || '').split(/[,\s]+/).filter(Boolean),
  port: Number(process.env.PORT) || 8090,
  dataDir: process.env.DATA_DIR || defaultDataDir(),
  webPassword: process.env.WEB_PASSWORD || '',
  tz: process.env.TZ || 'Asia/Tashkent',
  notifyEnd: !/^(0|false|no)$/i.test(process.env.NOTIFY_END || 'true'),
  defaultPoll: Number(process.env.POLL_MINUTES) || 5,
  kickClientId: (process.env.KICK_CLIENT_ID || '').trim(),
  kickClientSecret: (process.env.KICK_CLIENT_SECRET || '').trim(),
  // Свой ключ YouTube Data API (необязательно): YouTube проверяется через API, а не по страницам.
  ytApiKey: (process.env.YOUTUBE_API_KEY || '').trim(),
  // Табло «Сейчас в эфире»: одно сообщение, которое бот обновляет после каждой проверки.
  boardMin: process.env.LIVE_BOARD_MIN === undefined || process.env.LIVE_BOARD_MIN === '' ? 2 : Math.max(0, Number(process.env.LIVE_BOARD_MIN) || 0),
  boardPin: !/^(0|false|no)$/i.test(process.env.LIVE_BOARD_PIN || 'true'),
  // Автообновление: новая версия с GitHub ставится сама (иначе — по /update или кнопке на веб-странице).
  autoUpdate: /^(1|true|yes|on|да)$/i.test(process.env.AUTO_UPDATE || ''),
};

const STATE_FILE = path.join(ENV.dataDir, 'state.json');
const FETCH_TIMEOUT_MS = 20000;
const CHECK_CONCURRENCY = 3;
const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Safari/537.36';

const log = (...a) => console.log(new Date().toISOString(), ...a);

// ---------- Хранилище (JSON-файл) ----------
let state = { channels: [], results: {}, pollMinutes: ENV.defaultPoll, tgOffset: 0,
  pausedUntil: 0, stopped: false, dismissed: {}, diagLog: [], update: {}, quiet: { on: false, from: '23:00', to: '08:00' } };

// ---------- Режим тишины: каждый день в одно и то же время без уведомлений (по часовому поясу TZ) ----------
const hmToMin = (t) => { const m = String(t || '').match(/^(\d{1,2}):(\d{2})$/); return m ? Number(m[1]) * 60 + Number(m[2]) : -1; };
function inQuiet() {
  const q = state.quiet || {};
  if (!q.on) return false;
  const a = hmToMin(q.from), b = hmToMin(q.to);
  if (a < 0 || b < 0 || a === b) return false;
  const [h, m] = new Intl.DateTimeFormat('en-GB', { timeZone: ENV.tz, hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(new Date()).split(':').map(Number);
  const n = h * 60 + m;
  return a < b ? n >= a && n < b : n >= a || n < b;
}
function setQuiet(on, from, to) {
  const ok = (t) => hmToMin(t) >= 0 && hmToMin(t) < 1440;
  state.quiet = { on: !!on, from: ok(from) ? from.padStart(5, '0') : '23:00', to: ok(to) ? to.padStart(5, '0') : '08:00' };
  saveState();
  return state.quiet;
}

// ---------- Журнал ошибок (последние 60; повтор подряд увеличивает счётчик) ----------
function diag(src, msg) {
  msg = String(msg || '').slice(0, 1500);
  if (!msg) return;
  state.diagLog = state.diagLog || [];
  const last = state.diagLog[state.diagLog.length - 1];
  if (last && last.s === src && last.m === msg) { last.t = Date.now(); last.n = (last.n || 1) + 1; }
  else state.diagLog.push({ t: Date.now(), s: src, m: msg });
  state.diagLog = state.diagLog.slice(-60);
}
const autoChecks = () => !state.stopped && Date.now() >= (state.pausedUntil || 0);
function checkStateText() {
  if (state.stopped) return 'остановлены';
  if (state.pausedUntil > Date.now()) return 'пауза до ' + formatTime(state.pausedUntil);
  return 'работают';
}
// Скрыть эфир с плашки веб-страницы до конца этой трансляции.
const isHidden = (key, r) => !!(r && r.live && state.dismissed && state.dismissed[key] != null && state.dismissed[key] === (r.videoId || ''));
function pruneDismissed() {
  const out = {};
  for (const k in state.dismissed || {}) if (isHidden(k, state.results[k])) out[k] = state.dismissed[k];
  state.dismissed = out;
}

function loadState() {
  try {
    const s = JSON.parse(fs.readFileSync(STATE_FILE, 'utf8'));
    state = { ...state, ...s };
  } catch (e) {
    if (e.code !== 'ENOENT') log('Не удалось прочитать state.json:', e.message);
  }
}

let saveChain = Promise.resolve();
function saveState() {
  saveChain = saveChain.then(async () => {
    await fsp.mkdir(ENV.dataDir, { recursive: true });
    const tmp = STATE_FILE + '.tmp';
    await fsp.writeFile(tmp, JSON.stringify(state, null, 2));
    await fsp.rename(tmp, STATE_FILE);
  }).catch((e) => log('Ошибка записи state.json:', e.message));
  return saveChain;
}

// ---------- HTTP к YouTube ----------
async function fetchText(url) {
  const res = await fetch(url, {
    headers: {
      'User-Agent': UA,
      'Accept-Language': 'ru-RU,ru;q=0.9,en;q=0.8',
      // Обходит страницу согласия с cookies (актуально для ЕС).
      Cookie: 'SOCS=CAI; CONSENT=YES+1',
    },
    signal: AbortSignal.timeout(FETCH_TIMEOUT_MS),
  });
  if (!res.ok) throw new Error('HTTP ' + res.status);
  return res.text();
}

// ---------- Нормализация ввода ----------
const HANDLE_RE = /^[\p{L}\p{N}_.\-·]{1,100}$/u;
const CHANNEL_ID_RE = /^UC[\w-]{22}$/;

function entryForHandle(handle) {
  const h = '@' + handle.replace(/^@/, '');
  return { key: h, label: h, url: `https://www.youtube.com/${encodeURIComponent(h).replace(/^%40/, '@')}` };
}
function entryForChannelId(id) {
  return { key: `channel/${id}`, label: `channel/${id}`, url: `https://www.youtube.com/channel/${id}` };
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
      if (ci !== -1 && CHANNEL_ID_RE.test(parts[ci + 1] || '')) return entryForChannelId(parts[ci + 1]);
      if ((parts[0] === 'c' || parts[0] === 'user') && parts[1]) {
        return { resolveUrl: `https://www.youtube.com/${parts[0]}/${encodeURIComponent(parts[1])}` };
      }
      return null;
    } catch {
      return null;
    }
  }
  const nick = s.replace(/^@/, '');
  return HANDLE_RE.test(nick) ? entryForHandle(nick) : null;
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

async function toEntry(raw) {
  const norm = normalizeChannelInput(raw);
  if (!norm) throw new Error('не распознан канал');
  return norm.key ? norm : resolveLegacyUrl(norm.resolveUrl);
}

function splitInput(text) {
  // строка из нескольких слов: берём только похожее на ссылку/ник — подписи в файле не станут каналами
  const ref = (t) => /^@|[/.]/.test(t) || /^UC[\w-]{22}$/.test(t) || /^(twitch|tw|kick):./i.test(t);
  return String(text || '')
    .split(/\r?\n/)
    .map((l) => l.replace(/(^|\s)#.*$/, '').trim())
    .flatMap((l) => {
      const parts = l.split(/[\s,;]+/).filter(Boolean);
      return parts.length === 1 ? parts : parts.filter(ref);
    });
}

// ---------- Повторы: один канал, добавленный разными ссылками ----------
const decKey = (k) => { try { return decodeURIComponent(k).toLowerCase(); } catch { return String(k).toLowerCase(); } };
function chTokens(ch, r) {
  if (Platforms.platformOf(ch) !== 'youtube') return [ch.key.toLowerCase()];
  const t = [];
  if (r && r.channelId) t.push('yt:' + r.channelId);
  const m = ch.key.match(/^channel\/(UC[\w-]{22})$/);
  if (m) t.push('yt:' + m[1]);
  if (r && r.handle) t.push('yth:' + String(r.handle).replace(/^@/, '').toLowerCase());
  if (ch.key.startsWith('@')) t.push('yth:' + decKey(ch.key).replace(/^@/, ''));
  if (r && r.live && r.videoId) t.push('v:' + r.videoId);
  return t.length ? t : [ch.key.toLowerCase()];
}
/** Группы повторов (в каждой первая запись — основная). */
function duplicateGroups() {
  const parent = state.channels.map((_, i) => i);
  const find = (i) => { while (parent[i] !== i) { parent[i] = parent[parent[i]]; i = parent[i]; } return i; };
  const seen = new Map();
  state.channels.forEach((ch, i) => {
    for (const t of chTokens(ch, state.results[ch.key])) {
      if (!seen.has(t)) { seen.set(t, i); continue; }
      const a = find(i), b = find(seen.get(t));
      if (a !== b) parent[Math.max(a, b)] = Math.min(a, b);
    }
  });
  const by = new Map();
  state.channels.forEach((ch, i) => { const r = find(i); if (!by.has(r)) by.set(r, []); by.get(r).push(ch); });
  return [...by.values()].filter((g) => g.length > 1);
}
const duplicateExtras = () => new Set(duplicateGroups().flatMap((g) => g.slice(1).map((c) => c.key)));

async function addMany(rawItems) {
  const result = { added: [], duplicates: [], invalid: [] };
  const keys = new Set(state.channels.map((c) => decKey(c.key)));
  const known = new Set(state.channels.flatMap((c) => chTokens(c, state.results[c.key])));
  for (const raw of rawItems) {
    let entry;
    try { entry = await toEntry(raw); } catch (e) { result.invalid.push({ raw, error: e.message }); continue; }
    const k = decKey(entry.key);
    if (keys.has(k)) { result.duplicates.push(raw); continue; }
    // тот же канал под другой ссылкой: узнаём channelId и @ник со страницы канала
    if ((entry.platform || 'youtube') === 'youtube') {
      try {
        const pr = parseChannelPage(await fetchText(entry.url));
        const tk = chTokens({ key: entry.key, platform: 'youtube' }, pr);
        if (tk.some((t) => known.has(t))) { result.duplicates.push(raw); continue; }
        tk.forEach((t) => known.add(t));
      } catch { /* канал не открылся — сравниваем только по ссылке */ }
    }
    keys.add(k);
    state.channels.push({ key: entry.key, label: entry.label, url: entry.url, platform: entry.platform || 'youtube' });
    result.added.push(entry.label);
  }
  await saveState();
  if (result.added.length) checkAll();
  return result;
}

async function removeChannel(key) {
  const before = state.channels.length;
  state.channels = state.channels.filter((c) => c.key !== key);
  delete state.results[key];
  await saveState();
  return state.channels.length !== before;
}

// ---------- Парсинг страниц YouTube ----------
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
    } else if (ch === '"') inStr = true;
    else if (ch === '{') depth++;
    else if (ch === '}' && --depth === 0) { end = i + 1; break; }
  }
  if (end === -1) return null;
  try { return JSON.parse(html.slice(jsonStart, end)); } catch { return null; }
}

function collectAll(obj, key, out = []) {
  if (!obj || typeof obj !== 'object') return out;
  if (Array.isArray(obj)) { for (const v of obj) collectAll(v, key, out); return out; }
  if (obj[key]) out.push(obj[key]);
  for (const k in obj) collectAll(obj[k], key, out);
  return out;
}

function lockupBadges(lockup) {
  const res = [];
  for (const o of lockup?.contentImage?.thumbnailViewModel?.overlays || []) {
    const badges = o?.thumbnailBottomOverlayViewModel?.badges || o?.thumbnailOverlayBadgeViewModel?.thumbnailBadges || [];
    for (const b of badges) if (b.thumbnailBadgeViewModel) res.push(b.thumbnailBadgeViewModel);
  }
  return res;
}
const isLiveBadge = (b) =>
  b.badgeStyle === 'THUMBNAIL_OVERLAY_BADGE_STYLE_LIVE' || /В ЭФИРЕ|^LIVE$/i.test(b.text || '');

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

function extractChannelHeader(data) {
  const header = collectAll(data, 'pageHeaderViewModel')[0];
  let avatar = null, handle = null, title = null;
  if (header) {
    const sources = header?.image?.decoratedAvatarViewModel?.avatar?.avatarViewModel?.image?.sources || [];
    const best = sources.slice().sort((a, b) => (b.width || 0) - (a.width || 0))[0];
    if (best?.url) avatar = best.url.startsWith('//') ? 'https:' + best.url : best.url;
    for (const row of header?.metadata?.contentMetadataViewModel?.metadataRows || []) {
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
  const data = extractJsonVar(html, 'var ytInitialData =') || extractJsonVar(html, 'window["ytInitialData"] =');
  if (!data) throw new Error('нет ytInitialData (страница согласия или капча?)');
  const { avatar, handle, title: channelTitle } = extractChannelHeader(data);
  // channelId (UC…) — чтобы находить один канал, добавленный разными ссылками (@ник и /channel/UC…)
  const channelId = data?.metadata?.channelMetadataRenderer?.externalId || (html.match(/"externalId":"(UC[\w-]{22})"/) || [])[1] || null;
  const base = { live: false, avatar, handle, channelTitle, channelId };

  for (const lockup of collectAll(data, 'lockupViewModel')) {
    if (!lockupBadges(lockup).some(isLiveBadge)) continue;
    const meta = lockup?.metadata?.lockupMetadataViewModel;
    return {
      ...base, live: true,
      videoId: lockup.contentId || null,
      title: meta?.title?.content || '',
      viewers: extractViewers(meta?.metadata?.contentMetadataViewModel?.metadataRows),
    };
  }
  for (const v of collectAll(data, 'videoRenderer')) {
    const live =
      (v.thumbnailOverlays || []).some((o) => o.thumbnailOverlayTimeStatusRenderer?.style === 'LIVE') ||
      (v.badges || []).some((b) => b.metadataBadgeRenderer?.style === 'BADGE_STYLE_TYPE_LIVE_NOW');
    if (!live) continue;
    const vc = v.viewCountText?.runs?.map((r) => r.text).join('') || v.viewCountText?.simpleText || '';
    const m = vc.match(NUMBER_RE);
    return {
      ...base, live: true,
      videoId: v.videoId || null,
      title: v.title?.runs?.map((r) => r.text).join('') || v.title?.simpleText || '',
      viewers: m ? m[0].trim() : null,
    };
  }
  return base;
}

async function fetchStreamStart(videoId) {
  const html = await fetchText(`https://www.youtube.com/watch?v=${videoId}`);
  const m = html.match(/"liveBroadcastDetails":\{[^}]*?"startTimestamp":"([^"]+)"/) || html.match(/"startTimestamp":"([^"]+)"/);
  const t = m ? Date.parse(m[1]) : NaN;
  return Number.isFinite(t) ? t : null;
}

// ---------- Форматирование ----------
function formatDuration(ms) {
  if (!(ms >= 0)) return '';
  const total = Math.floor(ms / 1000);
  const h = Math.floor(total / 3600), m = Math.floor((total % 3600) / 60), s = total % 60;
  const p = (n) => String(n).padStart(2, '0');
  return h ? `${h}:${p(m)}:${p(s)}` : `${m}:${p(s)}`;
}
const timeFmt = new Intl.DateTimeFormat('ru-RU', { timeZone: ENV.tz, hour: '2-digit', minute: '2-digit' });
const formatTime = (ts) => timeFmt.format(new Date(ts));
const esc = (s) => String(s ?? '').replace(/[&<>]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;' }[c]));
const nameOf = (ch, r = {}) => r.handle || r.channelTitle || ch.label;
const pfName = (ch) => Platforms.PLATFORM_NAMES[Platforms.platformOf(ch)];
const PF_ICON = { youtube: '🟥', twitch: '🟪', kick: '🟩' };
const pfIcon = (ch) => PF_ICON[Platforms.platformOf(ch)];

// ---------- Telegram ----------
const TG = ENV.token ? `https://api.telegram.org/bot${ENV.token}` : null;

async function tg(method, body, timeoutMs = 20000) {
  if (!TG) throw new Error('TELEGRAM_BOT_TOKEN не задан');
  const isForm = body instanceof FormData;
  const res = await fetch(`${TG}/${method}`, {
    method: 'POST',
    headers: isForm ? undefined : { 'Content-Type': 'application/json' },
    body: isForm ? body : JSON.stringify(body || {}),
    signal: AbortSignal.timeout(timeoutMs),
  });
  const j = await res.json().catch(() => ({ ok: false, description: 'HTTP ' + res.status }));
  if (!j.ok) throw new Error(j.description || 'Telegram error');
  return j.result;
}

async function broadcast(fn) {
  for (const chatId of ENV.chatIds) {
    try { await fn(chatId); } catch (e) { log(`Telegram → ${chatId}:`, e.message); }
  }
}

function liveCaption(ch, r) {
  const lines = [`🔴 <b>${esc(nameOf(ch, r))}</b> в эфире · ${pfName(ch)}`, '', esc(r.title || 'Прямой эфир')];
  const extra = [];
  if (r.category) extra.push(`🎮 ${esc(r.category)}`);
  if (r.startedAt) extra.push(`⏱ начало в ${formatTime(r.startedAt)} (${formatDuration(Date.now() - r.startedAt)} назад)`);
  if (r.viewers) extra.push(`👁 ${esc(r.viewers)} зрителей`);
  if (extra.length) lines.push('', ...extra);
  return lines.join('\n');
}

async function notifyLive(ch, r) {
  if (inQuiet()) return;   // режим тишины: эфир виден на веб-странице и в табло, но без сообщения
  const caption = liveCaption(ch, r);
  const reply_markup = r.url ? { inline_keyboard: [[{ text: '▶️ Смотреть', url: r.url }]] } : undefined;
  await broadcast(async (chat_id) => {
    try {
      await tg('sendPhoto', {
        chat_id, caption, parse_mode: 'HTML', reply_markup,
        photo: r.thumbnail
          ? r.thumbnail + (r.thumbnail.includes('?') ? '&' : '?') + `t=${Date.now()}`
          : `https://i.ytimg.com/vi/${r.videoId}/hqdefault_live.jpg?t=${Date.now()}`,
      });
    } catch {
      await tg('sendMessage', { chat_id, text: caption, parse_mode: 'HTML', reply_markup });
    }
  });
}

async function notifyEnd(ch, prev) {
  if (inQuiet()) return;
  const dur = prev.startedAt ? ` — длился ${formatDuration(Date.now() - prev.startedAt)}` : '';
  const text = `⚫ <b>${esc(nameOf(ch, prev))}</b> (${pfName(ch)}) завершил эфир${dur}`;
  await broadcast((chat_id) => tg('sendMessage', { chat_id, text, parse_mode: 'HTML', disable_notification: true }));
}

// ---------- Kick: токен официального API ----------
let kickToken = null;
async function getKickToken() {
  if (kickToken && kickToken.expiresAt > Date.now() + 60000) return kickToken.value;
  const res = await fetch('https://id.kick.com/oauth/token', {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({
      grant_type: 'client_credentials',
      client_id: ENV.kickClientId,
      client_secret: ENV.kickClientSecret,
    }),
    signal: AbortSignal.timeout(FETCH_TIMEOUT_MS),
  });
  const j = await res.json().catch(() => ({}));
  if (!res.ok || !j.access_token) {
    throw new Error('Kick: не удалось получить токен (' + (j.error_description || j.error || 'HTTP ' + res.status) + ')');
  }
  kickToken = { value: j.access_token, expiresAt: Date.now() + (Number(j.expires_in) || 3600) * 1000 };
  return kickToken.value;
}

// ---------- Проверка ----------
// YouTube: сначала лёгкая RSS-лента, страница канала — только если она нужна (см. Platforms.ytNeedPage).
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
  const html = await fetchText(ch.url + '/streams');
  const parsed = parseChannelPage(html);
  return { ...parsed, upcoming: Platforms.ytHasUpcoming(html), pageAt: now, feedIds: feedIds || prev.feedIds || null, feedBad };
}

async function checkChannel(ch, prev, pre) {
  try {
    const platform = Platforms.platformOf(ch);
    let r;
    if (platform === 'youtube' && pre) {
      // результат уже получен через YouTube Data API
      r = { ...pre, url: pre.videoId ? `https://www.youtube.com/watch?v=${pre.videoId}` : null };
      if (r.live && !r.startedAt && prev.videoId === r.videoId) r.startedAt = prev.startedAt || null;
    } else if (platform === 'youtube') {
      const y = await checkYouTube(ch, prev);
      if (y.viaFeed) return y;   // по ленте ничего нового — статус прежний, страницу не открывали
      r = { ...y, platform, url: y.videoId ? `https://www.youtube.com/watch?v=${y.videoId}` : null };
    } else {
      r = await Platforms.checkPlatform(ch, {
        fetch,
        timeoutMs: FETCH_TIMEOUT_MS,
        getKickToken: ENV.kickClientId && ENV.kickClientSecret ? getKickToken : null,
        prevAvatar: prev.avatar,
        prevHandle: prev.handle,
      });
      if (!r.live) r.url = null;
    }
    r.notifiedVideoId = prev.notifiedVideoId || null;
    r.checkedAt = Date.now();
    if (r.live && r.videoId) {
      if (platform !== 'youtube' || r.startedAt) { /* время начала уже есть */ }
      else if (prev.videoId === r.videoId && prev.startedAt) r.startedAt = prev.startedAt;
      else { try { r.startedAt = await fetchStreamStart(r.videoId); } catch { r.startedAt = null; } }
      if (r.notifiedVideoId !== r.videoId) {
        r.notifiedVideoId = r.videoId;
        log(`LIVE: ${nameOf(ch, r)} — ${r.title}`);
        await notifyLive(ch, r);
      }
    } else if (prev.live && ENV.notifyEnd) {
      log(`END: ${nameOf(ch, prev)}`);
      await notifyEnd(ch, prev);
    }
    return r;
  } catch (e) {
    let msg = e?.name === 'TimeoutError' ? 'таймаут'
      : (e?.message || String(e)) + (e?.cause?.code ? ` (${e.cause.code})` : '');
    if (/^Kick: доступ закрыт/.test(msg) && !ENV.kickClientId) {
      msg += ' — задайте KICK_CLIENT_ID и KICK_CLIENT_SECRET (см. README)';
    }
    // При ошибке сохраняем прежний статус эфира, чтобы не было ложных «завершил эфир».
    return { ...prev, error: msg, checkedAt: Date.now() };
  }
}

// YouTube ограничивает частые запросы с одного адреса (HTTP 403/429 или страница проверки вместо канала).
// Поэтому YouTube проверяется в безопасном темпе (Platforms.ytPeriod): не чаще, чем позволяет число каналов,
// по одному каналу с паузой, а после отказов — реже, пока YouTube снова не начнёт отвечать.
// После 3 отказов подряд остальные каналы YouTube в этом круге пропускаются: у них остаётся прежний статус.
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let ytStats = { pages: 0, feeds: 0, blocks: 0, skipped: 0 };
let forceYt = false;   // ручная проверка: YouTube проверяем сразу, если он сейчас не ограничивает

function ytPaceText() {
  const n = state.channels.filter((c) => Platforms.platformOf(c) === 'youtube').length;
  if (!n) return '';
  const p = state.ytPace || {};
  const per = Platforms.ytPeriod(p, n, state.pollMinutes);
  let t = `YouTube: раз в ${per} мин`;
  if (p.level > 0) t += ` (замедлено ×${2 ** p.level}: YouTube ограничивал запросы)`;
  else if (per > state.pollMinutes) t += ` (безопасный темп для ${n} каналов)`;
  if (p.nextAt > Date.now()) t += `, следующая в ${formatTime(p.nextAt)}`;
  return t;
}

// Ключ YouTube Data API: из переменной YOUTUBE_API_KEY или заданный на веб-странице.
const ytApiKey = () => ENV.ytApiKey || state.ytKey || '';
function ytApiText() {
  if (!ytApiKey()) return '';
  const n = state.channels.filter((c) => Platforms.platformOf(c) === 'youtube').length;
  const a = state.ytApi || {};
  let t = `YouTube через API (свой ключ): раз в ${Math.max(state.pollMinutes, Platforms.ytApiMinutes(n))} мин, ~${Platforms.ytApiUnits(n)} ед. квоты за проверку`;
  if (a.offUntil > Date.now()) t += `; ${a.lastError || 'ошибка ключа'} — до ${formatTime(a.offUntil)} проверяю по страницам`;
  return t;
}

async function doCheckAll() {
  const extras = duplicateExtras();   // повторы одного канала не проверяем: лишние запросы и двойные уведомления
  const channels = state.channels.filter((c) => !extras.has(c.key));
  const allYt = channels.filter((c) => Platforms.platformOf(c) === 'youtube');
  const other = channels.filter((c) => Platforms.platformOf(c) !== 'youtube');
  const start = Date.now();
  const manual = forceYt; forceYt = false;
  const ytNow = allYt.length > 0 && Platforms.ytDue(state.ytPace, start, manual);
  // новые каналы (ещё ни разу не проверены) проверяем сразу, остальные — в безопасном темпе
  let yt = ytNow ? allYt : allYt.filter((c) => !state.results[c.key]?.checkedAt);
  // Свой ключ YouTube API: YouTube — через API (по страницам — только то, что API не смог)
  const apiPre = {};
  state.ytApi = state.ytApi || {};
  if (ytApiKey() && allYt.length && !(state.ytApi.offUntil > start)) {
    const apiDue = manual || !(state.ytApi.nextAt > start) || allYt.some((c) => !state.results[c.key]?.checkedAt);
    if (apiDue) {
      let res;
      try { res = await Platforms.ytApiCheckAll(allYt, (k) => state.results[k], ytApiKey(), { fetch, timeoutMs: FETCH_TIMEOUT_MS }); }
      catch (e) { res = { results: {}, fatal: 'net', error: e.message }; }
      state.ytApi.nextAt = start + Math.max(state.pollMinutes, Platforms.ytApiMinutes(allYt.length)) * 60000 - 45000;
      if (res.fatal) {
        // лимит исчерпан или ключ не работает: пока проверяем по страницам в безопасном темпе
        state.ytApi.offUntil = start + (res.fatal === 'quota' ? 6 * 3600000 : res.fatal === 'key' ? 3600000 : 10 * 60000);
        state.ytApi.lastError = res.error;
        diag('youtube api', res.error);
        log(res.error);
      } else {
        state.ytApi.lastError = '';
        for (const k in res.results) if (!res.results[k].error) apiPre[k] = res.results[k];
        yt = allYt.filter((c) => !apiPre[c.key]);   // API не смог (канал не найден и т. п.) — по странице
      }
    } else yt = allYt.filter((c) => !state.results[c.key]?.checkedAt);
  }
  const apiList = allYt.filter((c) => apiPre[c.key]);
  const period = Platforms.ytPeriod(state.ytPace, allYt.length, state.pollMinutes);
  ytStats = { pages: 0, feeds: 0, blocks: 0, skipped: 0 };
  let ytRow = 0;
  const runList = (list, n, isYt) => {
    let i = 0;
    const worker = async () => {
      while (i < list.length) {
        const ch = list[i++];
        const was = state.results[ch.key] || {};
        if (isYt && ytRow >= 3) { ytStats.skipped++; continue; }
        // ручная проверка — короткие паузы, по расписанию — растягиваем на половину интервала
        if (isYt && i > 1) await sleep(manual ? 1200 + Math.random() * 800 : Platforms.ytGap(list.length, period, 20000));
        const r = await checkChannel(ch, was);
        if (isYt) {
          if (Platforms.isYtBlock(r.error)) {
            ytRow++; ytStats.blocks++;
            r.error = 'YouTube временно ограничил запросы с этого адреса (' + r.error.replace(/ \(страница согласия или капча\?\)/, '') + '), статус с прошлой проверки';
          } else if (!r.error) ytRow = 0;
        }
        // Канал могли удалить во время проверки.
        if (state.channels.some((c) => c.key === ch.key)) state.results[ch.key] = r;
        // в журнал — новые ошибки (без имени канала: журнал уходит в публичный отчёт)
        if (r.error && r.error !== was.error) diag('проверка ' + Platforms.platformOf(ch), r.error);
      }
    };
    return Promise.all(Array.from({ length: Math.min(n, list.length) }, worker));
  };
  const runApi = async () => {
    for (const ch of apiList) {
      const was = state.results[ch.key] || {};
      const r = await checkChannel(ch, was, apiPre[ch.key]);
      if (state.channels.some((c) => c.key === ch.key)) state.results[ch.key] = r;
    }
  };
  await Promise.all([runList(other, CHECK_CONCURRENCY, false), runList(yt, 1, true), runApi()]);
  if (ytNow && yt.length) {
    const before = (state.ytPace && state.ytPace.level) || 0;
    state.ytPace = Platforms.ytAfterRound(state.ytPace, allYt.length, state.pollMinutes, start, ytStats);
    if (ytStats.skipped) log(`YouTube ограничил запросы: пропущено ${ytStats.skipped} каналов`);
    if (state.ytPace.level > before) {
      diag('проверка youtube', `YouTube ограничил запросы — проверяю YouTube реже: раз в ${state.ytPace.period} мин`);
      log(`YouTube: замедляю проверки до раза в ${state.ytPace.period} мин`);
    } else if (state.ytPace.level < before) log(`YouTube снова отвечает: проверка раз в ${state.ytPace.period} мин`);
  }
  state.lastCheckAt = Date.now();
  pruneDismissed();
  await updateBoards();
  await saveState();
}

// ---------- Табло «Сейчас в эфире» ----------
function boardText() {
  const now = Date.now();
  const lines = listText(true).split('\n\n').slice(1).join('\n\n').split('\n');
  const n = state.channels.filter((c) => state.results[c.key]?.live).length;
  const head = `📡 <b>Сейчас в эфире: ${n}</b>\n<i>обновлено в ${formatTime(now)} · каждые ${state.pollMinutes} мин.</i>\n\n`;
  let body = lines.join('\n');
  // Сообщение Telegram — до 4096 символов: лишние эфиры сворачиваем.
  while ((head + body).length > 3900 && lines.length > 2) {
    lines.splice(-2, 2);
    const shown = lines.filter((l) => !l.startsWith('   ')).length;
    body = lines.join('\n') + `\n… и ещё ${n - shown}`;
  }
  return head + body;
}

async function removeBoard(chat_id, b) {
  if (ENV.boardPin) await tg('unpinChatMessage', { chat_id, message_id: b.messageId }).catch(() => {});
  try { await tg('deleteMessage', { chat_id, message_id: b.messageId }); }
  catch {
    await tg('editMessageText', {
      chat_id, message_id: b.messageId, parse_mode: 'HTML',
      text: `📡 <b>Табло эфиров</b>\n<i>сейчас в эфире меньше ${ENV.boardMin} каналов</i>`,
    }).catch(() => {});
  }
}

async function postBoard(chat_id, text) {
  const m = await tg('sendMessage', { chat_id, text, parse_mode: 'HTML', disable_web_page_preview: true, disable_notification: true });
  state.boards[chat_id] = { messageId: m.message_id, createdAt: Date.now() };
  if (ENV.boardPin) await tg('pinChatMessage', { chat_id, message_id: m.message_id, disable_notification: true }).catch(() => {});
}

async function updateBoards(force = false) {
  if (!TG || !ENV.boardMin || !ENV.chatIds.length) return;
  state.boards = state.boards || {};
  const n = state.channels.filter((c) => state.results[c.key]?.live).length;
  for (const chat_id of ENV.chatIds) {
    const b = state.boards[chat_id];
    try {
      if (n >= ENV.boardMin) {
        const text = boardText();
        if (b?.messageId && !force) {
          try {
            await tg('editMessageText', { chat_id, message_id: b.messageId, text, parse_mode: 'HTML', disable_web_page_preview: true });
            continue;
          } catch (e) {
            if (/not modified/i.test(e.message)) continue;
            // сообщение удалили вручную или его нельзя изменить — пришлём новое
          }
        }
        if (b?.messageId) await removeBoard(chat_id, b);
        await postBoard(chat_id, text);
      } else if (b?.messageId) {
        await removeBoard(chat_id, b);
        delete state.boards[chat_id];
      }
    } catch (e) {
      log('Табло эфиров:', e.message); diag('табло Telegram', e.message);
    }
  }
}

let checkPromise = null, rerun = false;
function checkAll(manual) {
  if (manual) forceYt = true;
  if (checkPromise) { rerun = true; return checkPromise; }
  checkPromise = (async () => {
    try { do { rerun = false; await doCheckAll(); } while (rerun); }
    catch (e) { log('Ошибка проверки:', e); diag('проверка', e.stack || e.message); }
    finally { checkPromise = null; }
  })();
  return checkPromise;
}

let pollTimer = null;
function schedule() {
  clearTimeout(pollTimer);
  pollTimer = setTimeout(async () => {
    if (autoChecks()) await checkAll();   // на паузе и после «Стоп» проверки по расписанию пропускаются
    maybeUpdate();
    schedule();
  }, state.pollMinutes * 60000);
  state.nextCheckAt = Date.now() + state.pollMinutes * 60000;
}

function setPollMinutes(m) {
  state.pollMinutes = Math.max(1, Math.min(60, Math.round(Number(m)) || 5));
  saveState();
  schedule();
  return state.pollMinutes;
}

// ---------- Проверка обновлений: версия в server.js на GitHub ----------
function cmpVer(a, b) {
  const x = String(a).split('.').map(Number), y = String(b).split('.').map(Number);
  for (let i = 0; i < Math.max(x.length, y.length); i++) { const d = (x[i] || 0) - (y[i] || 0); if (d) return d; }
  return 0;
}
async function fetchSource(file) {
  const res = await fetch(`${UPDATE_SOURCE}/${file}?t=${Date.now()}`, { signal: AbortSignal.timeout(30000), headers: { 'Cache-Control': 'no-cache' } });
  if (!res.ok) throw new Error(`GitHub: ${file} — HTTP ${res.status}`);
  const t = await res.text();
  if (!t.trim()) throw new Error(`GitHub: ${file} пустой`);
  return t;
}
async function checkUpdate() {
  const src = await fetchSource('server.js');
  const m = src.match(/const APP_VERSION = '([^']+)'/);
  if (!m) throw new Error('не удалось узнать версию на GitHub');
  state.update = { checked: Date.now(), latest: m[1], newer: cmpVer(m[1], APP_VERSION) > 0 };
  saveState();
  return state.update;
}

// ---------- Автообновление ----------
// Скачивает новую версию во временную папку, проверяет синтаксис, сохраняет текущие файлы в .backup,
// заменяет файлы и перезапускается (Docker с restart: unless-stopped, start.sh и start.bat поднимают программу снова).
// Если новая версия трижды подряд не продержалась 2 минуты после запуска — возвращается прежняя.
const APP_DIR = __dirname;
const BACKUP_DIR = path.join(APP_DIR, '.backup');
let installing = false;
async function installUpdate(reason) {
  if (installing) return { ok: false, error: 'обновление уже устанавливается' };
  installing = true;
  try {
    try { fs.accessSync(APP_DIR, fs.constants.W_OK); }
    catch { throw new Error('папка программы только для чтения: в docker-compose уберите «:ro» в строке с папкой app'); }
    const srv = await fetchSource('server.js');
    const ver = (srv.match(/const APP_VERSION = '([^']+)'/) || [])[1];
    if (!ver) throw new Error('не удалось узнать версию на GitHub');
    if (cmpVer(ver, APP_VERSION) <= 0) { installing = false; return { ok: true, upToDate: true, version: APP_VERSION }; }
    const listM = srv.match(/const UPDATE_FILES = (\[[^\]]*\])/);
    let files = UPDATE_FILES;
    try { if (listM) files = JSON.parse(listM[1].replace(/'/g, '"')); } catch { /* старый список */ }
    if (!files.includes('server.js')) files = ['server.js', ...files];
    const tmp = path.join(APP_DIR, '.update');
    fs.rmSync(tmp, { recursive: true, force: true });
    fs.mkdirSync(tmp, { recursive: true });
    for (const f of files) {
      if (!/^[\w.-]+$/.test(f)) throw new Error('недопустимое имя файла в списке: ' + f);
      fs.writeFileSync(path.join(tmp, f), f === 'server.js' ? srv : await fetchSource(f));
    }
    for (const f of files.filter((x) => x.endsWith('.js'))) {
      const r = require('node:child_process').spawnSync(process.execPath, ['--check', path.join(tmp, f)], { encoding: 'utf8' });
      if (r.status !== 0) throw new Error(`новая версия не прошла проверку (${f}): ${(r.stderr || '').split('\n').slice(0, 3).join(' ')}`);
    }
    fs.rmSync(BACKUP_DIR, { recursive: true, force: true });
    fs.mkdirSync(BACKUP_DIR, { recursive: true });
    for (const f of files) if (fs.existsSync(path.join(APP_DIR, f))) fs.copyFileSync(path.join(APP_DIR, f), path.join(BACKUP_DIR, f));
    fs.writeFileSync(path.join(BACKUP_DIR, 'version.txt'), APP_VERSION);
    for (const f of files) fs.renameSync(path.join(tmp, f), path.join(APP_DIR, f));
    fs.rmSync(tmp, { recursive: true, force: true });
    state.updating = { from: APP_VERSION, to: ver, at: Date.now(), tries: 0, reason };
    diag('автообновление', `${APP_VERSION} → ${ver} (${reason}), перезапуск`);
    log(`Автообновление: ${APP_VERSION} → ${ver}, перезапуск`);
    await saveState();
    setTimeout(() => process.exit(0), 1500);
    return { ok: true, version: ver, restarting: true };
  } catch (e) {
    installing = false;
    diag('автообновление', e.message);
    log('Автообновление:', e.message);
    return { ok: false, error: e.message };
  }
}

// После перезапуска: сообщить об успехе или вернуть прежнюю версию, если новая падает при запуске.
function afterUpdateBoot() {
  const rb = state.rolledBack;
  if (rb && !rb.told) {
    rb.told = true; saveState();
    setTimeout(() => broadcast((chat_id) => tg('sendMessage', { chat_id, text: `⚠️ Версия LiveRadar ${rb.from} не запустилась, возвращена ${rb.to}. Подробности: /diag` })), 5000);
  }
  const u = state.updating;
  if (!u) return;
  if (u.to !== APP_VERSION) { delete state.updating; saveState(); return; }
  u.tries = (u.tries || 0) + 1;
  saveState();
  if (u.tries > 3 && fs.existsSync(path.join(BACKUP_DIR, 'server.js'))) {
    for (const f of fs.readdirSync(BACKUP_DIR)) if (f !== 'version.txt') fs.copyFileSync(path.join(BACKUP_DIR, f), path.join(APP_DIR, f));
    state.updating = null;
    state.rolledBack = { from: u.to, to: u.from, at: Date.now() };
    diag('автообновление', `версия ${u.to} не запускается — возвращена ${u.from}`);
    log(`Автообновление: версия ${u.to} не запускается, возвращаю ${u.from}`);
    saveState().then(() => process.exit(0));
    return;
  }
  setTimeout(() => {
    delete state.updating;
    saveState();
    broadcast((chat_id) => tg('sendMessage', { chat_id, text: `✅ LiveRadar обновлён: ${u.from} → ${u.to}`, disable_notification: true }));
  }, 120000);
}

function maybeUpdate() {
  const period = ENV.autoUpdate ? 6 * 3600e3 : 864e5;
  if (Date.now() - ((state.update || {}).checked || 0) <= period) return;
  checkUpdate().then(async (u) => {
    if (!u.newer) return;
    if (ENV.autoUpdate && (state.rolledBack || {}).from !== u.latest) {   // версию, которая не запустилась, сами не ставим
      if (checkPromise) await checkPromise.catch(() => {});
      await installUpdate('автоматически');
    } else if (state.updateOffered !== u.latest) {
      state.updateOffered = u.latest; saveState();
      broadcast((chat_id) => tg('sendMessage', { chat_id, text: `🆕 Доступна версия LiveRadar ${u.latest} (у вас ${APP_VERSION}). Установить: /update`, disable_notification: true }));
    }
  }).catch((e) => diag('обновления', e.message));
}

// ---------- Самодиагностика ----------
async function probe(url, opts) {
  const t = Date.now();
  try {
    const r = await fetch(url, { headers: { 'User-Agent': UA }, ...opts, signal: AbortSignal.timeout(15000) });
    return (r.ok ? 'ok' : 'ОШИБКА: HTTP ' + r.status) + `, ${Date.now() - t} мс`;
  } catch (e) {
    return `ОШИБКА: ${e.name === 'TimeoutError' ? 'таймаут' : e.message}${e.cause?.code ? ' (' + e.cause.code + ')' : ''} (${Date.now() - t} мс)`;
  }
}
async function selfTest() {
  const L = [];
  L.push(`LiveRadar NAS ${APP_VERSION}`, `Node.js ${process.version}, ${process.platform}/${process.arch}, работает ${Math.round(process.uptime() / 60)} мин.`,
    'Время: ' + new Date().toLocaleString('ru-RU', { timeZone: ENV.tz }) + ' (' + ENV.tz + ')', '');
  L.push('— Настройки');
  L.push('Telegram: ' + (TG ? `токен задан, чатов: ${ENV.chatIds.length}` : 'токен не задан'));
  L.push('Kick API-ключ: ' + (ENV.kickClientId ? 'задан' : 'не задан'));
  let writable = 'да';
  try { fs.accessSync(ENV.dataDir, fs.constants.W_OK); } catch { writable = 'НЕТ'; }
  let appW = 'да';
  try { fs.accessSync(APP_DIR, fs.constants.W_OK); } catch { appW = 'НЕТ (автообновление не сможет заменить файлы)'; }
  L.push(`Папка данных: ${ENV.dataDir} (запись: ${writable})`, `Папка программы: ${APP_DIR} (запись: ${appW})`,
    'Автообновление: ' + (ENV.autoUpdate ? 'включено' : 'выключено (AUTO_UPDATE)'),
    'Пароль на веб-страницу: ' + (ENV.webPassword ? 'задан' : 'нет'), '');
  L.push('— Проверки');
  const by = {}, err = {};
  for (const ch of state.channels) {
    const p = Platforms.platformOf(ch);
    by[p] = (by[p] || 0) + 1;
    const r = state.results[ch.key];
    if (r && r.error) (err[p] = err[p] || []).push(r.error);
  }
  L.push('Каналов: ' + state.channels.length + ' ' + JSON.stringify(by));
  for (const p in err) L.push(`С ошибкой (${p}): ${err[p].length}, например: ${err[p][0]}`);
  L.push(`Интервал: ${state.pollMinutes} мин; состояние: ${checkStateText()}`);
  L.push(ytApiKey() ? ytApiText() : 'Ключ YouTube API: не задан (YouTube проверяется по страницам)');
  if (ytPaceText()) {
    const last = state.ytPace?.last;
    L.push(ytPaceText() + (last ? `; последний круг: страниц ${last.pages}, лент ${last.feeds}, отказов ${last.blocks}, пропущено ${last.skipped}` : ''));
  }
  L.push('Режим тишины: ' + (state.quiet?.on ? `${state.quiet.from}–${state.quiet.to}` + (inQuiet() ? ' (сейчас тишина)' : '') : 'выключен'));
  L.push('Последняя проверка: ' + (state.lastCheckAt ? new Date(state.lastCheckAt).toLocaleString('ru-RU', { timeZone: ENV.tz }) : 'не было'), '');
  L.push('— Доступность');
  L.push('YouTube: ' + await probe('https://www.youtube.com/robots.txt'));
  L.push('Twitch: ' + await probe('https://gql.twitch.tv/gql', { method: 'POST', headers: { 'Client-Id': 'kimne78kx3ncx6brgo4mv6wki5h1ko', 'Content-Type': 'text/plain;charset=UTF-8', 'User-Agent': UA }, body: '{"query":"query{user(login:\\"twitch\\"){id}}"}' }));
  if (ENV.kickClientId && ENV.kickClientSecret) {
    // проверки Kick идут через официальный API по ключу — его и проверяем (kick.com напрямую с NAS обычно отвечает 403)
    let tok = null;
    try { tok = await getKickToken(); } catch (e) { L.push('Kick (ключ API): ОШИБКА: ' + e.message); }
    if (tok) L.push('Kick (ключ API): ' + await probe('https://api.kick.com/public/v1/channels?slug=kick', { headers: { Authorization: 'Bearer ' + tok, Accept: 'application/json' } }));
  } else {
    L.push('Kick: ' + await probe('https://kick.com/api/v2/channels/kick', { headers: { Accept: 'application/json', 'User-Agent': UA } }));
  }
  if (TG) L.push('Telegram API: ' + await probe(`${TG}/getMe`));
  L.push('GitHub (обновления): ' + await probe('https://raw.githubusercontent.com/anridro/liveradar/main/README.md'));
  const lg = (state.diagLog || []).slice().reverse();
  L.push('', `— Журнал ошибок (${lg.length}, новые сверху)`);
  for (const e of lg.slice(0, 25)) L.push(new Date(e.t).toLocaleString('ru-RU', { timeZone: ENV.tz }) + ' · ' + e.s + (e.n > 1 ? ` (×${e.n})` : '') + '\n' + e.m);
  return L.join('\n');
}

const exportText = () =>
  `# LiveRadar — ${state.channels.length} каналов, ${new Date().toISOString().slice(0, 10)}\n` +
  state.channels.map((c) => c.url).join('\n') + '\n';

function parseImport(text) {
  const t = String(text || '').replace(/^﻿/, '').trim();
  if (t.startsWith('[') || t.startsWith('{')) {
    try {
      const j = JSON.parse(t);
      const arr = Array.isArray(j) ? j : (j.channels || []);
      return arr.map((x) => (typeof x === 'string' ? x : x?.url || x?.key || '')).filter(Boolean);
    } catch { /* не JSON */ }
  }
  return splitInput(t);
}

function summarize(r) {
  const lines = [`Добавлено: ${r.added.length}`];
  if (r.duplicates.length) lines.push(`Уже были: ${r.duplicates.length}`);
  if (r.invalid.length) {
    lines.push(`Не распознано: ${r.invalid.length}`);
    for (const i of r.invalid.slice(0, 10)) lines.push(`• ${i.raw} — ${i.error}`);
  }
  return lines.join('\n');
}

// ---------- Команды бота ----------
const HELP = [
  '<b>LiveRadar</b> — YouTube 🟥 · Twitch 🟪 · Kick 🟩',
  '/live — кто сейчас в эфире',
  '/list — все каналы (с номерами)',
  '/add ссылки… — добавить (можно списком, по строке)',
  '   YouTube: @ник или ссылка; Twitch: twitch.tv/ник; Kick: kick.com/ник',
  '/del N или @ник — удалить канал',
  '/check — проверить сейчас',
  '/interval N — интервал проверки, мин',
  '/export — выгрузить список в .txt',
  '/board — перевыложить табло «Сейчас в эфире» внизу чата',
  '/pause N — пауза проверок на N минут (без числа — на час), /resume — продолжить',
  '/stop — остановить проверки до /resume',
  '/quiet 23:00-08:00 — режим тишины каждый день (без уведомлений), /quiet off — выключить',
  '/diag — самодиагностика и журнал ошибок, /version — версия и обновления',
  '/update — установить новую версию с GitHub и перезапуститься',
  'Пришлите .txt-файл — каналы из него будут добавлены.',
].join('\n');

function viewersNum(v) {
  if (v == null || v === '') return -1;
  let s = String(v).toLowerCase().replace(/[\s  ]/g, '');
  let mult = 1;
  if (/млрд|b$/.test(s)) mult = 1e9; else if (/млн|m$/.test(s)) mult = 1e6; else if (/тыс|k$/.test(s)) mult = 1e3;
  s = s.replace(/[^\d.,]/g, '');
  s = mult > 1 ? s.replace(',', '.') : s.replace(/[.,]/g, '');
  const n = parseFloat(s);
  return Number.isFinite(n) ? n * mult : -1;
}

// /live — только эфиры по убыванию зрителей; /list — сначала эфиры (по зрителям), потом остальные.
// Номера в /list — порядковые номера в списке каналов (по ним работает /del).
function listText(onlyLive) {
  const now = Date.now();
  if (!state.channels.length) return 'Список каналов пуст. Добавьте: /add @nick';
  const extras = duplicateExtras();
  const all = state.channels.map((ch, idx) => ({ ch, idx, r: state.results[ch.key] || {} })).filter((x) => !extras.has(x.ch.key));
  const live = all.filter((x) => x.r.live).sort((a, b) =>
    (viewersNum(b.r.viewers) - viewersNum(a.r.viewers)) || ((a.r.startedAt || Infinity) - (b.r.startedAt || Infinity)));
  const rest = all.filter((x) => !x.r.live);
  const row = ({ ch, idx, r }, numbered) => {
    let st;
    if (r.live) {
      st = `🔴 <a href="${esc(r.url)}">${esc(r.title || 'эфир')}</a>`;
      if (r.viewers) st += ` · 👁 ${esc(r.viewers)}`;
      if (r.startedAt) st += ` · ⏱ ${formatDuration(now - r.startedAt)}`;
      if (r.category) st += ` · 🎮 ${esc(r.category)}`;
    } else if (r.error) st = `⚠️ ${esc(r.error)}`;
    else st = r.checkedAt ? '⚪ не в эфире' : '… ещё не проверялся';
    return `${numbered ? `${idx + 1}. ` : ''}${pfIcon(ch)} <b>${esc(nameOf(ch, r))}</b>\n   ${st}`;
  };
  if (onlyLive) {
    if (!live.length) return 'Сейчас никто не в эфире.';
    return `🔴 <b>В эфире: ${live.length}</b> (по зрителям)\n\n` + live.map((x) => row(x, false)).join('\n');
  }
  const parts = [];
  if (live.length) parts.push(`🔴 <b>В эфире: ${live.length}</b>\n` + live.map((x) => row(x, true)).join('\n'));
  if (rest.length) parts.push(`<b>Остальные: ${rest.length}</b>\n` + rest.map((x) => row(x, true)).join('\n'));
  return parts.join('\n\n');
}

async function reply(chat_id, text, extra = {}) {
  // Telegram ограничивает сообщение 4096 символами — режем по строкам.
  const chunks = [];
  let cur = '';
  for (const line of text.split('\n')) {
    if ((cur + '\n' + line).length > 3900) { chunks.push(cur); cur = line; }
    else cur = cur ? cur + '\n' + line : line;
  }
  if (cur) chunks.push(cur);
  for (const c of chunks) {
    await tg('sendMessage', { chat_id, text: c, parse_mode: 'HTML', disable_web_page_preview: true, ...extra });
  }
}

async function handleUpdate(u) {
  const msg = u.message;
  if (!msg) return;
  const chatId = String(msg.chat.id);

  if (!ENV.chatIds.includes(chatId)) {
    await tg('sendMessage', {
      chat_id: chatId,
      text: `Этот чат не подключён. Ваш chat_id: ${chatId}\nДобавьте его в TELEGRAM_CHAT_ID и перезапустите контейнер.`,
    });
    return;
  }

  if (msg.document) {
    const f = await tg('getFile', { file_id: msg.document.file_id });
    const res = await fetch(`https://api.telegram.org/file/bot${ENV.token}/${f.file_path}`, { signal: AbortSignal.timeout(30000) });
    const items = parseImport(await res.text());
    await reply(chatId, 'Импорт из файла:\n' + esc(summarize(await addMany(items))));
    return;
  }

  const text = (msg.text || '').trim();
  const [cmdRaw, ...rest] = text.split(/\s+/);
  const cmd = cmdRaw.toLowerCase().replace(/@\w+$/, '');
  const arg = text.slice(cmdRaw.length).trim();

  switch (cmd) {
    case '/start': case '/help':
      return reply(chatId, HELP);
    case '/live':
      return reply(chatId, listText(true));
    case '/list':
      return reply(chatId, listText(false));
    case '/add': {
      if (!arg) return reply(chatId, 'Пример: /add @nick https://www.youtube.com/@other');
      return reply(chatId, esc(summarize(await addMany(splitInput(arg)))));
    }
    case '/del': case '/remove': {
      const a = rest[0] || '';
      let ch = /^\d+$/.test(a) ? state.channels[Number(a) - 1] : null;
      if (!ch && a) {
        const norm = normalizeChannelInput(a);
        const key = norm?.key?.toLowerCase();
        ch = state.channels.find((c) => c.key.toLowerCase() === key ||
          (state.results[c.key]?.handle || '').toLowerCase() === a.toLowerCase());
      }
      if (!ch) return reply(chatId, 'Не нашёл канал. Номер смотрите в /list');
      await removeChannel(ch.key);
      return reply(chatId, `Удалён: ${esc(nameOf(ch, state.results[ch.key]))}`);
    }
    case '/board': {
      // Перевыложить табло внизу чата (удобно, если его «унесло» другими сообщениями)
      const n = state.channels.filter((c) => state.results[c.key]?.live).length;
      if (!ENV.boardMin) return reply(chatId, 'Табло выключено (LIVE_BOARD_MIN=0).');
      if (n < ENV.boardMin) return reply(chatId, `Табло появляется, когда в эфире от ${ENV.boardMin} каналов. Сейчас: ${n}.`);
      await updateBoards(true);
      await saveState();
      return;
    }
    case '/pause': {
      const m = Math.max(1, Math.min(10080, Number(rest[0]) || 60));
      state.pausedUntil = Date.now() + m * 60000; saveState();
      return reply(chatId, `⏸ Пауза проверок до ${formatTime(state.pausedUntil)}. Продолжить: /resume`);
    }
    case '/resume': case '/start_checks':
      state.pausedUntil = 0; state.stopped = false; saveState();
      return reply(chatId, '▶ Проверки снова работают.');
    case '/quiet': {
      if (!arg) {
        const q = state.quiet || {};
        return reply(chatId, q.on ? `🌙 Режим тишины: ${q.from}–${q.to}${inQuiet() ? ' (сейчас тишина)' : ''}. Выключить: /quiet off` : 'Режим тишины выключен. Включить: /quiet 23:00-08:00');
      }
      if (/^(off|выкл|0|нет)$/i.test(arg)) { setQuiet(false, state.quiet?.from, state.quiet?.to); return reply(chatId, 'Режим тишины выключен.'); }
      const m = arg.match(/(\d{1,2}:\d{2})\s*[-–—]\s*(\d{1,2}:\d{2})/);
      if (!m) return reply(chatId, 'Пример: /quiet 23:00-08:00');
      const q = setQuiet(true, m[1], m[2]);
      return reply(chatId, `🌙 Режим тишины каждый день с ${q.from} до ${q.to}: уведомлений не будет, табло обновляется.`);
    }
    case '/stop':
      state.stopped = true; saveState();
      return reply(chatId, '⏹ Проверки остановлены. Включить: /resume');
    case '/version': {
      let u = state.update || {};
      try { u = await checkUpdate(); } catch (e) { diag('обновления', e.message); }
      return reply(chatId, `LiveRadar NAS ${APP_VERSION}` + (u.newer ? `\nДоступна версия ${u.latest}: ${REPO}/tree/main/nas` : u.latest ? '\nЭто последняя версия.' : '') + `\n${REPO}`);
    }
    case '/update': {
      await reply(chatId, 'Проверяю обновления…');
      const r = await installUpdate('команда /update');
      if (!r.ok) return reply(chatId, 'Не удалось обновить: ' + esc(r.error));
      if (r.upToDate) return reply(chatId, `Установлена последняя версия ${APP_VERSION}.`);
      return reply(chatId, `⬇️ Устанавливаю ${r.version} и перезапускаюсь. Через пару минут пришлю подтверждение.`);
    }
    case '/diag': {
      await reply(chatId, 'Провожу самодиагностику…');
      const rep = await selfTest();
      const fd = new FormData();
      fd.append('chat_id', chatId);
      fd.append('caption', 'Отчёт самодиагностики. Отправить разработчику: ' + REPO + '/issues/new?template=bug.yml');
      fd.append('document', new Blob([rep], { type: 'text/plain' }), `liveradar-diag-${new Date().toISOString().slice(0, 10)}.txt`);
      return tg('sendDocument', fd, 30000);
    }
    case '/check':
      await reply(chatId, 'Проверяю…');
      await checkAll(true);
      return reply(chatId, listText(true));
    case '/interval': {
      if (!rest[0]) return reply(chatId, `Интервал: ${state.pollMinutes} мин. Изменить: /interval 3`);
      return reply(chatId, `Интервал: ${setPollMinutes(rest[0])} мин.`);
    }
    case '/export': {
      const fd = new FormData();
      fd.append('chat_id', chatId);
      fd.append('document', new Blob([exportText()], { type: 'text/plain' }),
        `liveradar-channels-${new Date().toISOString().slice(0, 10)}.txt`);
      return tg('sendDocument', fd, 30000);
    }
    default: {
      // Просто прислали ссылки без команды — добавляем.
      const items = splitInput(text);
      if (items.length && items.every((i) => normalizeChannelInput(i))) {
        return reply(chatId, esc(summarize(await addMany(items))));
      }
      return reply(chatId, HELP);
    }
  }
}

async function pollTelegram() {
  if (!TG) return;
  try {
    await tg('setMyCommands', {
      commands: [
        { command: 'live', description: 'Кто сейчас в эфире' },
        { command: 'list', description: 'Все каналы' },
        { command: 'add', description: 'Добавить каналы' },
        { command: 'del', description: 'Удалить канал' },
        { command: 'check', description: 'Проверить сейчас' },
        { command: 'interval', description: 'Интервал проверки' },
        { command: 'export', description: 'Выгрузить список' },
        { command: 'board', description: 'Табло «Сейчас в эфире»' },
        { command: 'help', description: 'Справка' },
      ],
    });
    await tg('deleteWebhook', {});
  } catch (e) { log('Telegram init:', e.message); }

  for (;;) {
    try {
      const updates = await tg('getUpdates', { offset: state.tgOffset || 0, timeout: 50, allowed_updates: ['message'] }, 65000);
      for (const u of updates) {
        state.tgOffset = u.update_id + 1;
        try { await handleUpdate(u); } catch (e) { log('Команда бота:', e.message); diag('Telegram-команда', e.message); }
      }
      if (updates.length) saveState();
    } catch (e) {
      log('getUpdates:', e.message);
      await new Promise((r) => setTimeout(r, 10000));
    }
  }
}

// ---------- Веб-интерфейс и API ----------
const INDEX_HTML = path.join(__dirname, 'index.html');

function readBody(req, limit = 2 * 1024 * 1024) {
  return new Promise((resolve, reject) => {
    let size = 0; const chunks = [];
    req.on('data', (c) => { size += c.length; if (size > limit) { reject(new Error('слишком большой запрос')); req.destroy(); } else chunks.push(c); });
    req.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')));
    req.on('error', reject);
  });
}

function sendJson(res, code, obj) {
  res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store' });
  res.end(JSON.stringify(obj));
}

function authorized(req) {
  if (!ENV.webPassword) return true;
  const h = req.headers.authorization || '';
  if (!h.startsWith('Basic ')) return false;
  const [, pass] = Buffer.from(h.slice(6), 'base64').toString().split(/:(.*)/s);
  return pass === ENV.webPassword;
}

const publicState = () => ({
  channels: state.channels,
  results: state.results,
  pollMinutes: state.pollMinutes,
  ytPace: ytApiKey() && !(state.ytApi?.offUntil > Date.now()) ? ytApiText() : ytPaceText(),
  ytKey: ytApiKey() ? (ENV.ytApiKey ? 'env' : 'set') : '',
  pausedUntil: state.pausedUntil || 0, stopped: !!state.stopped, dismissed: state.dismissed || {},
  duplicates: duplicateGroups().map((g) => g.map((c) => c.key)),
  update: state.update || {}, autoUpdate: ENV.autoUpdate, quiet: state.quiet || {}, quietNow: inQuiet(), version: APP_VERSION, repo: REPO, logCount: (state.diagLog || []).length,
  lastCheckAt: state.lastCheckAt || null,
  nextCheckAt: state.nextCheckAt || null,
  telegram: { configured: !!TG, chats: ENV.chatIds.length },
  now: Date.now(),
});

const server = http.createServer(async (req, res) => {
  try {
    if (req.url === '/health') return sendJson(res, 200, { ok: true });
    if (!authorized(req)) {
      res.writeHead(401, { 'WWW-Authenticate': 'Basic realm="LiveRadar", charset="UTF-8"' });
      return res.end('Нужен пароль');
    }
    const url = new URL(req.url, 'http://x');
    const p = url.pathname;
    const body = async () => { const t = await readBody(req); return t ? JSON.parse(t) : {}; };

    if (req.method === 'GET' && (p === '/' || p === '/index.html')) {
      res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
      return fs.createReadStream(INDEX_HTML).pipe(res);
    }
    if (req.method === 'GET' && p === '/api/state') return sendJson(res, 200, publicState());

    if (req.method === 'POST' && p === '/api/channels') {
      const b = await body();
      return sendJson(res, 200, { ok: true, ...(await addMany(splitInput(b.text))) });
    }
    if (req.method === 'DELETE' && p.startsWith('/api/channels/')) {
      const ok = await removeChannel(decodeURIComponent(p.slice('/api/channels/'.length)));
      return sendJson(res, 200, { ok });
    }
    if (req.method === 'POST' && p === '/api/import') {
      const b = await body();
      if (b.replace) { state.channels = []; state.results = {}; }
      return sendJson(res, 200, { ok: true, ...(await addMany(parseImport(b.text))) });
    }
    if (req.method === 'GET' && p === '/api/export') {
      res.writeHead(200, {
        'Content-Type': 'text/plain; charset=utf-8',
        'Content-Disposition': `attachment; filename="liveradar-channels-${new Date().toISOString().slice(0, 10)}.txt"`,
      });
      return res.end(exportText());
    }
    if (req.method === 'POST' && p === '/api/interval') {
      const b = await body();
      return sendJson(res, 200, { ok: true, minutes: setPollMinutes(b.minutes) });
    }
    if (req.method === 'POST' && p === '/api/check') {
      await checkAll(true);
      return sendJson(res, 200, { ok: true });
    }
    if (req.method === 'POST' && p === '/api/pause') {
      const b = await body();
      const m = Math.max(0, Number(b.minutes) || 0);
      state.pausedUntil = m ? Date.now() + m * 60000 : 0; saveState();
      return sendJson(res, 200, publicState());
    }
    if (req.method === 'POST' && p === '/api/dedupe') {
      const extras = duplicateExtras();
      state.channels = state.channels.filter((c) => !extras.has(c.key));
      for (const k of extras) delete state.results[k];
      saveState();
      return sendJson(res, 200, { ...publicState(), removed: extras.size });
    }
    if (req.method === 'POST' && p === '/api/ytkey') {
      const b = await body();
      state.ytKey = String(b.key || '').trim().slice(0, 100);
      state.ytApi = {};   // новый ключ — пробуем сразу
      await saveState();
      checkAll(true);
      return sendJson(res, 200, publicState());
    }
    if (req.method === 'POST' && p === '/api/quiet') {
      const b = await body();
      setQuiet(b.on, b.from, b.to);
      return sendJson(res, 200, publicState());
    }
    if (req.method === 'POST' && p === '/api/stop') {
      const b = await body();
      state.stopped = !!b.stopped; state.pausedUntil = 0; saveState();
      return sendJson(res, 200, publicState());
    }
    if (req.method === 'POST' && p === '/api/dismiss') {
      const b = await body();
      state.dismissed = state.dismissed || {};
      if (b.key) state.dismissed[b.key] = b.videoId || ''; else state.dismissed = {};
      saveState();
      return sendJson(res, 200, publicState());
    }
    if (req.method === 'GET' && p === '/api/diag') return sendJson(res, 200, { ok: true, report: await selfTest() });
    if (req.method === 'POST' && p === '/api/diag/clear') { state.diagLog = []; saveState(); return sendJson(res, 200, { ok: true }); }
    if (req.method === 'POST' && p === '/api/update-install') return sendJson(res, 200, await installUpdate('веб-страница'));
    if (req.method === 'POST' && p === '/api/update-check') {
      try { return sendJson(res, 200, { ok: true, update: await checkUpdate() }); }
      catch (e) { diag('обновления', e.message); return sendJson(res, 200, { ok: false, error: e.message }); }
    }
    if (req.method === 'POST' && p === '/api/test-telegram') {
      if (!TG || !ENV.chatIds.length) return sendJson(res, 200, { ok: false, error: 'Не заданы TELEGRAM_BOT_TOKEN / TELEGRAM_CHAT_ID' });
      const errors = [];
      for (const chat_id of ENV.chatIds) {
        try { await tg('sendMessage', { chat_id, text: '✅ LiveRadar: связь с ботом работает' }); }
        catch (e) { errors.push(`${chat_id}: ${e.message}`); }
      }
      return sendJson(res, 200, errors.length ? { ok: false, error: errors.join('; ') } : { ok: true });
    }
    if (req.method === 'GET' && p === '/health') return sendJson(res, 200, { ok: true });

    sendJson(res, 404, { ok: false, error: 'not found' });
  } catch (e) {
    sendJson(res, 500, { ok: false, error: e.message });
  }
});

// ---------- Запуск ----------
if (require.main === module) {
  loadState();
  if (configLoaded) log('Настройки из файла:', CONFIG_FILE);
  log('Папка данных:', ENV.dataDir);
  server.on('error', (e) => {
    if (e.code === 'EADDRINUSE') log(`Порт ${ENV.port} занят другой программой — укажите другой PORT в настройках`);
    else log('Ошибка веб-сервера:', e.message);
    process.exit(1);
  });
  server.listen(ENV.port, () => log(`Веб-интерфейс: http://<IP этого устройства>:${ENV.port}`));
  if (!TG) log('TELEGRAM_BOT_TOKEN не задан — уведомления отключены');
  else if (!ENV.chatIds.length) log('TELEGRAM_CHAT_ID не задан — напишите боту /start, он пришлёт ваш chat_id');
  process.on('uncaughtException', (e) => { log('Сбой:', e); diag('сбой сервера', e.stack || e.message); saveState(); });
  process.on('unhandledRejection', (e) => { log('Сбой:', e); diag('сбой сервера', (e && (e.stack || e.message)) || String(e)); });
  log('LiveRadar NAS', APP_VERSION, ENV.autoUpdate ? '(автообновление включено)' : '');
  afterUpdateBoot();
  pollTelegram();
  (autoChecks() ? checkAll() : Promise.resolve()).finally(schedule);
  maybeUpdate();
  const stop = async () => { await saveState(); process.exit(0); };
  process.on('SIGTERM', stop);
  process.on('SIGINT', stop);
}

module.exports = { doCheckAll, updateBoards, handleUpdate, checkChannel, ENV, normalizeChannelInput, splitInput, parseChannelPage, parseImport, formatDuration, listText, state };
