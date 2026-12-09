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

  if (opts.onDelete) {
    const del = el('button', 'del', '✕');
    del.title = 'Удалить';
    del.onclick = opts.onDelete;
    li.appendChild(del);
  }
  return li;
}

function renderList(list, channels, lastResults, opts = {}) {
  list.innerHTML = '';
  if (!channels.length) {
    list.appendChild(el('li', 'muted', opts.emptyText || 'Нет каналов.'));
    return;
  }
  const items = opts.sortLiveFirst
    ? [...channels].sort((a, b) =>
        (lastResults[b.key]?.live ? 1 : 0) - (lastResults[a.key]?.live ? 1 : 0))
    : channels;
  for (const ch of items) {
    const r = lastResults[ch.key] || {};
    list.appendChild(renderChannelItem(ch, r, {
      onDelete: opts.onDelete ? () => opts.onDelete(ch) : null,
    }));
  }
  tickTimers();
}
