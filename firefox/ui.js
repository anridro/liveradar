// Общий код отображения для popup и страницы настроек.
const $ = (s) => document.querySelector(s);
const ext = globalThis.browser || globalThis.chrome;

// В Firefox sendMessage возвращает промис.
async function send(msg) {
  try {
    return await ext.runtime.sendMessage(msg);
  } catch (e) {
    return { ok: false, error: e?.message || String(e) };
  }
}

const HOST_ORIGINS = ext.runtime.getManifest().host_permissions || [];
async function hasHostAccess() {
  try { return await ext.permissions.contains({ origins: HOST_ORIGINS }); } catch { return true; }
}

const PLATFORM_SHORT = { youtube: 'YT', twitch: 'Twitch', kick: 'Kick' };
function platformOf(ch) {
  if (ch.platform) return ch.platform;
  if (/^twitch:/.test(ch.key)) return 'twitch';
  if (/^kick:/.test(ch.key)) return 'kick';
  return 'youtube';
}

function el(tag, cls, text) {
  const e = document.createElement(tag);
  if (cls) e.className = cls;
  if (text != null) e.textContent = text;
  return e;
}

function formatDuration(ms) {
  if (!(ms >= 0)) return '';
  const total = Math.floor(ms / 1000);
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  const pad = (n) => String(n).padStart(2, '0');
  return h > 0 ? `${h}:${pad(m)}:${pad(s)}` : `${m}:${pad(s)}`;
}

function formatTime(ts) {
  return new Date(ts).toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' });
}

// Обновляет все таймеры «в эфире N» на странице.
function tickTimers() {
  const now = Date.now();
  document.querySelectorAll('[data-started]').forEach((e) => {
    e.textContent = `⏱ в эфире ${formatDuration(now - Number(e.dataset.started))}`;
  });
}
setInterval(tickTimers, 1000);

/**
 * Рисует строку канала.
 * opts.onDelete — если задан, добавляется кнопка удаления.
 */
function renderChannelItem(ch, r, opts = {}) {
  const li = el('li');
  if (r.live) li.classList.add('live');

  const img = el('img', 'avatar');
  img.referrerPolicy = 'no-referrer';
  img.alt = '';
  img.src = r.avatar || 'icon128.png';
  img.onerror = () => { img.onerror = null; img.src = 'icon128.png'; };
  li.appendChild(img);

  const body = el('div', 'body');
  const nick = el('div', 'nick');
  const pf = platformOf(ch);
  nick.appendChild(el('span', `pf pf-${pf}`, PLATFORM_SHORT[pf]));
  nick.appendChild(document.createTextNode(r.handle || r.channelTitle || ch.label));
  nick.title = ch.url.replace(/\/streams$/, '');
  body.appendChild(nick);

  const meta = el('div', 'meta');

  if (r.error) {
    meta.appendChild(el('span', 'err', `ошибка: ${r.error}`));
  } else if (r.live) {
    const a = el('a', null, r.title || '—');
    a.href = r.url || '#';
    a.target = '_blank';
    a.rel = 'noopener';
    meta.appendChild(a);

    const info = el('div', 'liveinfo');
    if (r.viewers) info.appendChild(el('span', 'viewers', `Зрителей: ${r.viewers}`));
    if (r.category) info.appendChild(el('span', 'category', r.category));
    if (r.startedAt) {
      const t = el('span', 'uptime');
      t.dataset.started = r.startedAt;
      t.title = `Начало: ${formatTime(r.startedAt)}`;
      info.appendChild(t);
    }
    if (info.childNodes.length) meta.appendChild(info);
  } else if (r.checkedAt) {
    meta.appendChild(el('span', 'off', 'не в эфире'));
  } else {
    meta.appendChild(el('span', 'off', 'ещё не проверялся'));
  }

  body.appendChild(meta);
  li.appendChild(body);

  if (opts.onHide && r.live) {
    // Крестик на плашке эфира: скрыть до конца этой трансляции, канал остаётся в списке.
    const x = el('button', 'del', '✕');
    x.title = 'Скрыть до конца эфира (канал останется в списке)';
    x.onclick = opts.onHide;
    li.appendChild(x);
  } else if (opts.onDelete) {
    const del = el('button', 'del', '✕');
    del.title = 'Удалить канал из списка';
    del.onclick = opts.onDelete;
    li.appendChild(del);
  }
  return li;
}

// «3 371», «1,2 тыс.», «12K», 4500 → число (для сортировки). Неизвестно → -1.
function viewersNum(v) {
  if (v == null || v === '') return -1;
  if (typeof v === 'number') return v;
  let s = String(v).toLowerCase().replace(/[\s  ]/g, '');
  let mult = 1;
  if (/млрд|b$/.test(s)) mult = 1e9;
  else if (/млн|m$/.test(s)) mult = 1e6;
  else if (/тыс|k$/.test(s)) mult = 1e3;
  s = s.replace(/[^\d.,]/g, '');
  s = mult > 1 ? s.replace(',', '.') : s.replace(/[.,]/g, '');
  const n = parseFloat(s);
  return Number.isFinite(n) ? n * mult : -1;
}

// Эфиры — по убыванию зрителей; без данных о зрителях — в конце, раньше начавшиеся выше.
function sortLive(a, b, results) {
  const ra = results[a.key] || {}, rb = results[b.key] || {};
  const d = viewersNum(rb.viewers) - viewersNum(ra.viewers);
  if (d) return d;
  return (ra.startedAt || Infinity) - (rb.startedAt || Infinity);
}

/**
 * Рисует блок «В эфире» (выделенный, по убыванию зрителей) и список остальных каналов.
 * box — контейнер (div).
 */
function renderList(box, channels, lastResults, opts = {}) {
  box.innerHTML = '';
  if (!channels.length) {
    box.appendChild(el('div', 'muted', opts.emptyText || 'Нет каналов.'));
    return;
  }
  // повторы одного канала показываем один раз (убрать их можно в настройках)
  if (!opts.showDuplicates) {
    const extra = new Set(duplicateGroups(channels, lastResults).flatMap((g) => g.slice(1).map((c) => c.key)));
    if (extra.size) channels = channels.filter((c) => !extra.has(c.key));
  }
  const dis = opts.dismissed || {};
  const isHidden = (c) => { const r = lastResults[c.key]; return !!(r && r.live && dis[c.key] != null && dis[c.key] === (r.videoId || '')); };
  const live = channels.filter((c) => lastResults[c.key]?.live && !isHidden(c)).sort((a, b) => sortLive(a, b, lastResults));
  const rest = channels.filter((c) => !lastResults[c.key]?.live);
  const hiddenN = channels.filter(isHidden).length;
  const item = (ch) => renderChannelItem(ch, lastResults[ch.key] || {}, {
    onDelete: opts.onDelete ? () => opts.onDelete(ch) : null,
    onHide: opts.onHide ? () => opts.onHide(ch, lastResults[ch.key] || {}) : null,
  });

  // Островок эфиров
  const island = el('section', 'island' + (live.length ? '' : ' empty'));
  const head = el('div', 'island-head');
  head.appendChild(el('span', 'island-title', live.length ? '🔴 В эфире' : 'Сейчас никто не в эфире'));
  if (live.length) head.appendChild(el('span', 'island-count', String(live.length)));
  if (live.length > 1) head.appendChild(el('span', 'island-sort', 'по зрителям ↓'));
  island.appendChild(head);
  if (live.length) {
    const ul = el('ul');
    live.forEach((ch) => ul.appendChild(item(ch)));
    island.appendChild(ul);
  }
  box.appendChild(island);
  if (hiddenN && opts.onUnhide) {
    const h = el('a', 'muted hiddenlink', `Скрыто эфиров: ${hiddenN} · показать снова`);
    h.href = '#';
    h.onclick = (e) => { e.preventDefault(); opts.onUnhide(); };
    box.appendChild(h);
  }

  // Остальные каналы
  if (rest.length) {
    if (opts.restTitle !== false) box.appendChild(el('div', 'rest-title', `Остальные каналы · ${rest.length}`));
    const ul = el('ul', 'rest');
    rest.forEach((ch) => ul.appendChild(item(ch)));
    box.appendChild(ul);
  }
  tickTimers();
}

// ---------- повторы: один и тот же канал, добавленный разными ссылками ----------
// Тот же канал YouTube — одинаковый channelId или @ник (без учёта регистра); для Twitch и Kick повторов по ключу не бывает.
function channelTokens(ch, r) {
  if (platformOf(ch) !== 'youtube') return [ch.key.toLowerCase()];
  const t = [];
  if (r && r.channelId) t.push('yt:' + r.channelId);
  const m = ch.key.match(/^channel\/(UC[\w-]{22})$/);
  if (m) t.push('yt:' + m[1]);
  if (r && r.handle) t.push('yth:' + String(r.handle).replace(/^@/, '').toLowerCase());
  if (ch.key.startsWith('@')) { let k = ch.key; try { k = decodeURIComponent(k); } catch {} t.push('yth:' + k.replace(/^@/, '').toLowerCase()); }
  if (r && r.live && r.videoId) t.push('v:' + r.videoId);   // запасной признак: один и тот же идущий эфир
  return t.length ? t : [ch.key.toLowerCase()];
}
/** Группы повторов: записи с общим признаком (channelId, @ник, эфир) — один канал. [[основная, повтор, …], …] */
function duplicateGroups(channels, results) {
  const parent = channels.map((_, i) => i);
  const find = (i) => { while (parent[i] !== i) { parent[i] = parent[parent[i]]; i = parent[i]; } return i; };
  const seen = new Map();
  channels.forEach((ch, i) => {
    for (const t of channelTokens(ch, results[ch.key])) {
      if (!seen.has(t)) { seen.set(t, i); continue; }
      const a = find(i), b = find(seen.get(t));
      if (a !== b) parent[Math.max(a, b)] = Math.min(a, b);
    }
  });
  const groups = new Map();
  channels.forEach((ch, i) => { const r = find(i); if (!groups.has(r)) groups.set(r, []); groups.get(r).push(ch); });
  return [...groups.values()].filter((g) => g.length > 1);
}

// ---------- пауза / стоп, версия, обновления, самодиагностика (popup и настройки) ----------
const LR_API = globalThis.browser || globalThis.chrome;
const LR_REPO = 'https://github.com/anridro/liveradar';

function hhmm(t) { return new Date(t).toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' }); }

function checkStateText(st) {
  const q = st.quietNow && st.quiet ? `🌙 тишина до ${st.quiet.to}` : '';
  if (st.stopped) return '⏹ проверки остановлены' + (q ? ' · ' + q : '');
  if (st.pausedUntil > Date.now()) return `⏸ пауза до ${hhmm(st.pausedUntil)}` + (q ? ' · ' + q : '');
  return q;
}

// Меню длительности паузы рядом с кнопкой.
function pauseMenu(anchor, onPick) {
  document.querySelectorAll('.pausemenu').forEach((m) => m.remove());
  const m = el('div', 'pausemenu');
  for (const [min, t] of [[30, '30 минут'], [60, '1 час'], [180, '3 часа'], [480, '8 часов'], [1440, 'Сутки']]) {
    const b = el('button', null, t);
    b.onclick = () => { m.remove(); onPick(min); };
    m.appendChild(b);
  }
  const r = anchor.getBoundingClientRect();
  m.style.top = (r.bottom + window.scrollY + 4) + 'px';
  m.style.left = Math.max(4, Math.min(r.left + window.scrollX, document.documentElement.clientWidth - 150)) + 'px';
  document.body.appendChild(m);
  setTimeout(() => document.addEventListener('click', function off(e) {
    if (!m.contains(e.target)) { m.remove(); document.removeEventListener('click', off); }
  }), 0);
}

/** Кнопки «Пауза» и «Стоп» (compact — значки для окна расширения). after() — перерисовать. */
function renderControls(box, st, after, compact) {
  box.innerHTML = '';
  const mk = (icon, text, title, fn) => {
    const b = el('button', compact ? 'ctl' : null, `${icon} ${text}`);
    b.title = title;
    b.onclick = fn;
    box.appendChild(b);
  };
  if (st.stopped) {
    mk('▶', compact ? 'Включить' : 'Включить проверки', 'Включить проверки', async () => { await send({ type: 'setStopped', stopped: false }); after(); });
    return;
  }
  if (st.pausedUntil > Date.now()) {
    mk('▶', 'Продолжить', `Пауза до ${hhmm(st.pausedUntil)} — продолжить сейчас`, async () => { await send({ type: 'setPause', minutes: 0 }); after(); });
  } else {
    mk('⏸', 'Пауза', 'Пауза проверок', (e) => {
      e.stopPropagation();
      pauseMenu(e.currentTarget, async (min) => { await send({ type: 'setPause', minutes: min }); after(); });
    });
  }
  mk('⏹', 'Стоп', 'Остановить проверки', async () => {
    if (!confirm('Остановить проверки? LiveRadar перестанет проверять каналы и присылать уведомления, пока вы не включите их снова. Кнопка «Проверить» работает и при остановке.')) return;
    await send({ type: 'setStopped', stopped: true });
    after();
  });
}

/** Строка «версия · обновление · репозиторий». */
function renderAbout(box, st) {
  box.innerHTML = '';
  box.appendChild(document.createTextNode(`LiveRadar ${st.browser || ''} ${st.version || ''}`));
  const up = st.update || {};
  if (up.newer) {
    box.appendChild(document.createTextNode(' · '));
    const a = el('a', 'upd', `доступна ${up.latest}`);
    a.href = LR_REPO + '/blob/main/INSTALL.md';
    a.target = '_blank';
    box.appendChild(a);
  }
  box.appendChild(document.createTextNode(' · '));
  const g = el('a', null, 'GitHub');
  g.href = LR_REPO;
  g.target = '_blank';
  box.appendChild(g);
}

function issueUrl(st, report) {
  let r = report;
  if (r.length > 5500) r = r.slice(0, 5500) + '\n… (полный текст скопирован в буфер обмена — вставьте его ниже)';
  const app = `${st.browser} ${st.version}`;
  return `${LR_REPO}/issues/new?template=bug.yml&title=${encodeURIComponent('Ошибка в ' + app)}&app=${encodeURIComponent(app)}&log=${encodeURIComponent(r)}`;
}
