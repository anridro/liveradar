// Поддержка Twitch и Kick. Общий файл для расширения (importScripts)
// и серверной версии (require). Одинаковая копия лежит в extension/ и nas/app/.
(function (root) {
  'use strict';

  const TWITCH_CLIENT_ID = 'kimne78kx3ncx6brgo4mv6wki5h1ko'; // публичный Client-ID сайта twitch.tv
  const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Safari/537.36';

  const PLATFORM_NAMES = { youtube: 'YouTube', twitch: 'Twitch', kick: 'Kick' };

  const TWITCH_LOGIN_RE = /^[a-z0-9_]{2,25}$/i;
  const KICK_SLUG_RE = /^[a-z0-9_-]{2,40}$/i;
  // Служебные разделы сайтов, которые не являются каналами.
  const TWITCH_RESERVED = new Set(['directory', 'videos', 'settings', 'search', 'p', 'downloads', 'jobs',
    'subscriptions', 'inventory', 'wallet', 'drops', 'friends', 'messages', 'turbo', 'prime', 'store', 'login', 'signup']);
  const KICK_RESERVED = new Set(['categories', 'category', 'browse', 'following', 'search', 'settings',
    'dashboard', 'video', 'videos', 'clips', 'login', 'signup', 'terms-of-service', 'privacy-policy']);

  function twitchEntry(login) {
    const l = login.toLowerCase();
    return { platform: 'twitch', key: `twitch:${l}`, label: `twitch/${l}`, url: `https://www.twitch.tv/${l}` };
  }
  function kickEntry(slug) {
    const s = slug.toLowerCase();
    return { platform: 'kick', key: `kick:${s}`, label: `kick/${s}`, url: `https://kick.com/${s}` };
  }

  // Распознаёт ссылку/запись Twitch или Kick. Для остального возвращает null.
  function parsePlatformInput(raw) {
    const s = String(raw || '').trim();
    if (!s) return null;

    const pref = s.match(/^(twitch|tw|kick)\s*[:/]\s*@?([^\s/]+)$/i);
    if (pref) {
      const name = pref[2];
      if (/^(twitch|tw)$/i.test(pref[1])) return TWITCH_LOGIN_RE.test(name) ? twitchEntry(name) : null;
      return KICK_SLUG_RE.test(name) ? kickEntry(name) : null;
    }

    if (!/(^|\.)(twitch\.tv|kick\.com)(\/|$)/i.test(s.replace(/^https?:\/\//i, ''))) return null;
    let u;
    try { u = new URL(/^https?:\/\//i.test(s) ? s : 'https://' + s); } catch { return null; }
    const host = u.hostname.toLowerCase();
    const first = (u.pathname.split('/').filter(Boolean)[0] || '').replace(/^@/, '');

    if (host === 'twitch.tv' || host.endsWith('.twitch.tv')) {
      if (!first || TWITCH_RESERVED.has(first.toLowerCase()) || !TWITCH_LOGIN_RE.test(first)) return null;
      return twitchEntry(first);
    }
    if (host === 'kick.com' || host.endsWith('.kick.com')) {
      if (!first || KICK_RESERVED.has(first.toLowerCase()) || !KICK_SLUG_RE.test(first)) return null;
      return kickEntry(first);
    }
    return null;
  }

  function platformOf(ch) {
    if (ch.platform) return ch.platform;
    if (/^twitch:/.test(ch.key)) return 'twitch';
    if (/^kick:/.test(ch.key)) return 'kick';
    return 'youtube';
  }

  // ---------- Twitch ----------
  function twitchQuery(login) {
    return `query { user(login: ${JSON.stringify(login)}) { login displayName profileImageURL(width: 150) ` +
      `broadcastSettings { title } stream { id createdAt viewersCount game { displayName } } } }`;
  }

  function parseTwitchGql(json, login) {
    const body = Array.isArray(json) ? json[0] : json;
    if (!body || !body.data) {
      const msg = body?.errors?.[0]?.message || body?.message || 'нет данных';
      throw new Error('Twitch: ' + msg);
    }
    const u = body.data.user;
    if (!u) throw new Error('Twitch: канал не найден');
    const st = u.stream;
    const t = st?.createdAt ? Date.parse(st.createdAt) : NaN;
    const name = u.displayName || u.login || login;
    return {
      platform: 'twitch',
      live: !!st,
      avatar: u.profileImageURL || null,
      handle: name,
      channelTitle: name,
      title: u.broadcastSettings?.title || '',
      viewers: st && st.viewersCount != null ? Number(st.viewersCount).toLocaleString('ru-RU') : null,
      startedAt: Number.isFinite(t) ? t : null,
      videoId: st ? `tw-${st.id}` : null,
      category: st?.game?.displayName || null,
      url: `https://www.twitch.tv/${(u.login || login).toLowerCase()}`,
      thumbnail: st ? `https://static-cdn.jtvnw.net/previews-ttv/live_user_${(u.login || login).toLowerCase()}-1280x720.jpg` : null,
    };
  }

  // Запасной способ: страница канала содержит JSON-LD с isLiveBroadcast.
  function parseTwitchPage(html, login) {
    const live = /"isLiveBroadcast"\s*:\s*true/.test(html);
    const start = html.match(/"startDate"\s*:\s*"([^"]+)"/);
    const title = html.match(/<meta property="og:description" content="([^"]*)"/);
    const t = start ? Date.parse(start[1]) : NaN;
    return {
      platform: 'twitch',
      live,
      avatar: (html.match(/<meta property="og:image" content="([^"]+)"/) || [])[1] || null,
      handle: login,
      channelTitle: login,
      title: live && title ? title[1] : '',
      viewers: null,
      startedAt: live && Number.isFinite(t) ? t : null,
      videoId: live ? `tw-${login}-${start ? start[1] : 'live'}` : null,
      category: null,
      url: `https://www.twitch.tv/${login}`,
      thumbnail: live ? `https://static-cdn.jtvnw.net/previews-ttv/live_user_${login}-1280x720.jpg` : null,
    };
  }

  async function checkTwitch(login, opts) {
    const { fetch: f, timeoutMs = 20000 } = opts;
    let gqlError;
    try {
      const res = await f('https://gql.twitch.tv/gql', {
        method: 'POST',
        headers: { 'Client-Id': TWITCH_CLIENT_ID, 'Content-Type': 'text/plain;charset=UTF-8' },
        body: JSON.stringify({ query: twitchQuery(login) }),
        signal: AbortSignal.timeout(timeoutMs),
      });
      if (!res.ok) throw new Error('Twitch: HTTP ' + res.status);
      return parseTwitchGql(await res.json(), login);
    } catch (e) {
      if (/канал не найден/.test(e.message)) throw e;
      gqlError = e;
    }
    // GQL не ответил — пробуем страницу канала.
    try {
      const res = await f(`https://www.twitch.tv/${login}`, {
        headers: { 'User-Agent': UA, 'Accept-Language': 'ru-RU,ru;q=0.9,en;q=0.8' },
        signal: AbortSignal.timeout(timeoutMs),
      });
      if (!res.ok) throw new Error('HTTP ' + res.status);
      return parseTwitchPage(await res.text(), login);
    } catch {
      throw gqlError;
    }
  }

  // ---------- Kick ----------
  // Kick отдаёт время то как ISO, то как "2026-12-09 15:00:00" (UTC).
  function parseKickTime(s) {
    if (!s) return null;
    let v = String(s).trim();
    if (!/[zZ]|[+-]\d\d:?\d\d$/.test(v)) v = v.replace(' ', 'T') + 'Z';
    const t = Date.parse(v);
    return Number.isFinite(t) ? t : null;
  }

  // Ответ внутреннего API kick.com/api/v2/channels/<slug>
  function parseKickV2(j, slug) {
    if (!j || typeof j !== 'object' || (!j.slug && !j.user)) throw new Error('Kick: неожиданный ответ');
    const ls = j.livestream && j.livestream.is_live !== false ? j.livestream : null;
    const name = j.user?.username || j.slug || slug;
    return {
      platform: 'kick',
      live: !!ls,
      avatar: j.user?.profile_pic || null,
      handle: name,
      channelTitle: name,
      title: ls?.session_title || '',
      viewers: ls && ls.viewer_count != null ? Number(ls.viewer_count).toLocaleString('ru-RU') : null,
      startedAt: ls ? parseKickTime(ls.start_time || ls.created_at) : null,
      videoId: ls ? `kick-${ls.id ?? ls.start_time}` : null,
      category: ls?.categories?.[0]?.name || null,
      url: `https://kick.com/${(j.slug || slug).toLowerCase()}`,
      thumbnail: ls?.thumbnail?.url || ls?.thumbnail?.src || null,
    };
  }

  // Ответ официального API api.kick.com/public/v1/channels?slug=<slug>
  function parseKickOfficial(j, slug) {
    const c = j?.data?.[0];
    if (!c) throw new Error('Kick: канал не найден');
    const st = c.stream && c.stream.is_live ? c.stream : null;
    return {
      platform: 'kick',
      live: !!st,
      broadcasterId: c.broadcaster_user_id || null,
      handle: c.slug || slug,
      channelTitle: c.slug || slug,
      title: st ? (c.stream_title || '') : '',
      viewers: st && st.viewer_count != null ? Number(st.viewer_count).toLocaleString('ru-RU') : null,
      startedAt: st ? parseKickTime(st.start_time) : null,
      // Идентификатор эфира: канал + минута начала (устойчиво к разной точности времени).
      videoId: st ? `kick-${c.broadcaster_user_id}-${Math.floor((parseKickTime(st.start_time) || 0) / 60000)}` : null,
      category: st ? (c.category?.name || null) : null,
      url: `https://kick.com/${(c.slug || slug).toLowerCase()}`,
      thumbnail: st?.thumbnail || null,
    };
  }

  /**
   * opts.fetch     — функция fetch
   * opts.credentials — для расширения 'include' (куки браузера помогают пройти Cloudflare)
   * opts.getKickToken — (необязательно) async () => токен официального API
   */
  async function checkKick(slug, opts) {
    const { fetch: f, timeoutMs = 20000, credentials, getKickToken, prevAvatar, prevHandle } = opts;

    if (getKickToken) {
      const token = await getKickToken();
      if (token) {
        const auth = { Authorization: `Bearer ${token}`, Accept: 'application/json' };
        const res = await f(`https://api.kick.com/public/v1/channels?slug=${encodeURIComponent(slug)}`, {
          headers: auth, signal: AbortSignal.timeout(timeoutMs),
        });
        if (!res.ok) throw new Error('Kick API: HTTP ' + res.status);
        const r = parseKickOfficial(await res.json(), slug);
        r.avatar = prevAvatar || null;
        if (prevHandle) { r.handle = prevHandle; r.channelTitle = prevHandle; }
        if (!r.avatar && r.broadcasterId) {
          try {
            const ur = await f(`https://api.kick.com/public/v1/users?id=${r.broadcasterId}`, {
              headers: auth, signal: AbortSignal.timeout(timeoutMs),
            });
            if (ur.ok) {
              const u = (await ur.json())?.data?.[0];
              if (u?.profile_picture) r.avatar = u.profile_picture;
              if (u?.name) { r.handle = u.name; r.channelTitle = u.name; }
            }
          } catch { /* аватар не обязателен */ }
        }
        delete r.broadcasterId;
        return r;
      }
    }

    const res = await f(`https://kick.com/api/v2/channels/${encodeURIComponent(slug)}`, {
      headers: { Accept: 'application/json', 'User-Agent': UA },
      credentials,
      signal: AbortSignal.timeout(timeoutMs),
    });
    if (res.status === 404) throw new Error('Kick: канал не найден');
    if (res.status === 403 || res.status === 429) {
      throw new Error(`Kick: доступ закрыт (HTTP ${res.status})`);
    }
    if (!res.ok) throw new Error('Kick: HTTP ' + res.status);
    const text = await res.text();
    let j;
    try { j = JSON.parse(text); } catch { throw new Error('Kick: доступ закрыт (проверка Cloudflare)'); }
    return parseKickV2(j, slug);
  }

  async function checkPlatform(ch, opts) {
    const p = platformOf(ch);
    const name = ch.key.split(':')[1];
    if (p === 'twitch') return checkTwitch(name, opts);
    if (p === 'kick') return checkKick(name, opts);
    throw new Error('неизвестная платформа');
  }


  // ---------- YouTube: безопасный темп запросов ----------
  // YouTube ограничивает адрес, с которого идут сотни запросов в час (HTTP 403/429, капча).
  // Поэтому: 1) интервал YouTube не меньше безопасного для числа каналов; 2) после отказов
  // интервал удваивается (до ×8) и плавно возвращается; 3) запросы растянуты по времени;
  // 4) сначала читается лёгкая RSS-лента канала, а тяжёлая страница — только когда нужно.
  const YT_MAX_LEVEL = 3;
  const YT_FULL_EVERY_MS = 30 * 60000;   // страницу канала всё равно открываем не реже раза в 30 мин
  const YT_FEED_RETRY_MS = 6 * 3600000;  // лента не открылась — 6 ч обходимся без неё

  function ytSafeMinutes(n) { return n <= 20 ? 5 : n <= 40 ? 10 : n <= 80 ? 15 : 20; }

  function ytPeriod(pace, n, userMinutes) {
    const level = Math.max(0, Math.min(YT_MAX_LEVEL, (pace && pace.level) || 0));
    return Math.max(Number(userMinutes) || 5, ytSafeMinutes(n)) * Math.pow(2, level);
  }

  // Пора ли проверять YouTube в этот раз. Ручная проверка — сразу, если YouTube сейчас не ограничивает.
  function ytDue(pace, now, manual) {
    const p = pace || {};
    if (!p.nextAt || now >= p.nextAt) return true;
    return !!manual && !(p.level > 0);
  }

  // Итог круга: stats = { pages, feeds, blocks, skipped }.
  function ytAfterRound(pace, n, userMinutes, now, stats) {
    const p = pace || {};
    let level = p.level || 0;
    const blocked = stats.skipped > 0 || (stats.blocks >= 2 && stats.blocks * 5 >= Math.max(1, stats.pages + stats.feeds));
    if (blocked) level = Math.min(YT_MAX_LEVEL, level + 1);
    else if (level > 0 && !stats.blocks && stats.pages + stats.feeds > 0) level--;
    const next = { level, lastBlockAt: blocked ? now : (p.lastBlockAt || 0), last: { ...stats, at: now } };
    next.period = ytPeriod(next, n, userMinutes);
    next.nextAt = now + next.period * 60000 - 45000;   // небольшой запас, чтобы не пропустить «свой» запуск
    next.changed = level !== (p.level || 0) ? (level > (p.level || 0) ? 'slower' : 'faster') : '';
    return next;
  }

  // Пауза перед запросом к YouTube: проверка растягивается примерно на половину интервала.
  function ytGap(n, periodMin, maxMs) {
    const ms = (periodMin * 60000 * 0.5) / Math.max(1, n);
    const base = Math.max(1200, Math.min(maxMs || 20000, ms));
    return Math.round(base * (0.7 + Math.random() * 0.6));
  }

  function ytChannelId(ch, prev) {
    if (prev && prev.channelId) return prev.channelId;
    const m = String((ch && (ch.key || ch.url)) || '').match(/UC[\w-]{22}/);
    return m ? m[0] : null;
  }

  function ytFeedUrl(channelId) { return 'https://www.youtube.com/feeds/videos.xml?channel_id=' + channelId; }

  function parseYtFeed(xml) {
    const ids = [];
    const re = /<yt:videoId>([\w-]{11})<\/yt:videoId>/g;
    let m;
    while ((m = re.exec(String(xml || ''))) && ids.length < 15) ids.push(m[1]);
    return ids;
  }

  function ytFeedUsable(prev, now) { return !(prev && prev.feedBad && now - prev.feedBad < YT_FEED_RETRY_MS); }

  // Нужно ли открывать страницу канала или хватит ленты: страница нужна, если канал был в эфире,
  // у него есть запланированная трансляция, в ленте появилось новое видео или страница давно не открывалась.
  function ytNeedPage(prev, feedIds, now) {
    if (!prev || !prev.checkedAt || prev.live || prev.upcoming || prev.error) return true;
    if (!prev.pageAt || now - prev.pageAt >= YT_FULL_EVERY_MS) return true;
    if (!feedIds || !feedIds.length) return true;
    const old = prev.feedIds || [];
    return feedIds.slice(0, 5).some((id) => !old.includes(id));
  }

  // Есть ли на странице трансляций запланированный эфир (тогда ленте не доверяем — проверяем страницу).
  function ytHasUpcoming(html) { return /"upcomingEventData"|_UPCOMING"|"UPCOMING"/.test(String(html || '')); }

  // Короткое описание темпа для окна и отчёта: «YouTube: раз в 15 мин (безопасный темп для 49 каналов)».
  function ytPaceText(pace, n, userMinutes) {
    if (!n) return '';
    const p = pace || {};
    const per = ytPeriod(p, n, userMinutes);
    let t = 'YouTube: раз в ' + per + ' мин';
    if (p.level > 0) t += ' (замедлено ×' + Math.pow(2, p.level) + ': YouTube ограничивал запросы)';
    else if (per > (Number(userMinutes) || 5)) t += ' (безопасный темп для ' + n + ' каналов)';
    return t;
  }

  const isYtBlock = (msg) => /HTTP (403|429)|ytInitialData|капч/i.test(String(msg || ''));


  // ---------- YouTube Data API: свой ключ пользователя (необязательно) ----------
  // С ключом YouTube проверяется через официальный API, а не по страницам: IP-адрес не страдает.
  // Расход квоты за круг: 1 ед. на канал (последние 5 роликов) + 1 ед. на каждые 50 роликов.
  // Бесплатно — 10 000 ед. в сутки; интервал подбирается так, чтобы уложиться в ~9 000.
  const YT_API = 'https://www.googleapis.com/youtube/v3/';
  const YT_API_PER_CH = 5;

  function ytApiUnits(n) { return n + Math.ceil((n * YT_API_PER_CH) / 50); }
  function ytApiMinutes(n) { return n ? Math.max(5, Math.ceil(1440 / (9000 / ytApiUnits(n)))) : 5; }

  async function ytApiGet(path, params, key, fetchFn, timeoutMs) {
    const q = new URLSearchParams({ ...params, key });
    let r;
    try { r = await fetchFn(YT_API + path + '?' + q, { signal: AbortSignal.timeout(timeoutMs || 20000) }); }
    catch (e) { throw new Error('YouTube API: нет связи'); }
    const j = await r.json().catch(() => ({}));
    if (!r.ok) {
      const reason = (j.error && j.error.errors && j.error.errors[0] && j.error.errors[0].reason) || '';
      const msg = (j.error && j.error.message) || '';
      let e;
      if (/quotaExceeded|dailyLimitExceeded/.test(reason)) { e = new Error('YouTube API: дневной лимит ключа исчерпан'); e.fatal = 'quota'; }
      else if (/keyInvalid|API key not valid|keyExpired/i.test(reason + msg)) { e = new Error('YouTube API: ключ недействителен'); e.fatal = 'key'; }
      else if (r.status === 403) { e = new Error('YouTube API: доступ запрещён (включите YouTube Data API v3 для ключа)'); e.fatal = 'key'; }
      else if (r.status === 404) { e = new Error('YouTube: у канала нет роликов'); e.nf = true; }
      else e = new Error('YouTube API: ошибка ' + r.status);
      throw e;
    }
    return j;
  }

  // Проверка списка каналов YouTube по ключу. prevOf(key) — прошлый результат канала.
  // Возвращает { results: { key: результат }, fatal: '' | 'quota' | 'key', error }.
  // При fatal остальные каналы не проверены — их можно проверить по страницам.
  async function ytApiCheckAll(list, prevOf, key, opts) {
    const fetchFn = (opts && opts.fetch) || fetch, t = opts && opts.timeoutMs;
    const results = {}, info = {}, vids = {};
    const get = (path, params) => ytApiGet(path, params, key, fetchFn, t);
    try {
      for (let i = 0; i < list.length; i += 6) {
        await Promise.all(list.slice(i, i + 6).map(async (ch) => {
          const prev = prevOf(ch.key) || {};
          try {
            let cid = ytChannelId(ch, prev), avatar = prev.avatar || null, title = prev.channelTitle || null, handle = prev.handle || null;
            if (!cid || !title) {
              const p = { part: 'snippet' };
              if (cid) p.id = cid;
              else if (ch.key.charAt(0) === '@') p.forHandle = ch.key;
              else if (/^user\//.test(ch.key)) p.forUsername = ch.key.slice(5);
              else throw new Error('YouTube API: не удалось определить канал — он будет проверен по странице');
              const j = await get('channels', p);
              const c = j.items && j.items[0];
              if (!c) throw new Error('YouTube: канал не найден');
              cid = c.id;
              title = (c.snippet && c.snippet.title) || title;
              avatar = avatar || (c.snippet && c.snippet.thumbnails && c.snippet.thumbnails.default && c.snippet.thumbnails.default.url) || null;
              handle = handle || (c.snippet && c.snippet.customUrl) || null;
            }
            info[ch.key] = { cid, avatar, title, handle };
            const j = await get('playlistItems', { part: 'contentDetails', playlistId: 'UU' + cid.slice(2), maxResults: YT_API_PER_CH });
            vids[ch.key] = (j.items || []).map((x) => x.contentDetails && x.contentDetails.videoId).filter(Boolean);
          } catch (e) {
            if (e.fatal) throw e;
            if (e.nf) { info[ch.key] = info[ch.key] || {}; vids[ch.key] = []; }
            else results[ch.key] = { error: e.message };
          }
        }));
      }
      const all = [...new Set(Object.values(vids).flat())], byId = {};
      for (let i = 0; i < all.length; i += 50) {
        const j = await get('videos', { part: 'snippet,liveStreamingDetails', id: all.slice(i, i + 50).join(',') });
        for (const v of j.items || []) byId[v.id] = v;
      }
      for (const ch of list) {
        if (results[ch.key] || !info[ch.key]) continue;
        const c = info[ch.key];
        const vs = (vids[ch.key] || []).map((id) => byId[id]).filter(Boolean);
        const live = vs.find((v) => v.snippet && v.snippet.liveBroadcastContent === 'live');
        const upcoming = vs.some((v) => v.snippet && v.snippet.liveBroadcastContent === 'upcoming');
        const base = { platform: 'youtube', live: false, avatar: c.avatar || null, handle: c.handle || null, channelTitle: c.title || null,
          channelId: c.cid || null, upcoming, viaApi: true };
        if (live) {
          const d = live.liveStreamingDetails || {};
          results[ch.key] = { ...base, live: true, videoId: live.id, title: live.snippet.title || '',
            viewers: d.concurrentViewers != null ? Number(d.concurrentViewers).toLocaleString('ru-RU') : null,
            startedAt: d.actualStartTime ? Date.parse(d.actualStartTime) : null,
            thumbnail: (live.snippet.thumbnails && live.snippet.thumbnails.medium && live.snippet.thumbnails.medium.url) || null };
        } else results[ch.key] = base;
      }
      return { results, fatal: '', error: '' };
    } catch (e) {
      if (!e.fatal) throw e;
      return { results, fatal: e.fatal, error: e.message };
    }
  }

  const api = {
    PLATFORM_NAMES, parsePlatformInput, platformOf, checkPlatform, checkTwitch, checkKick,
    parseTwitchGql, parseTwitchPage, parseKickV2, parseKickOfficial, parseKickTime,
    ytSafeMinutes, ytPeriod, ytDue, ytAfterRound, ytGap, ytChannelId, ytFeedUrl, parseYtFeed, ytFeedUsable,
    ytNeedPage, ytHasUpcoming, isYtBlock, ytPaceText,
    ytApiUnits, ytApiMinutes, ytApiCheckAll,
  };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  else root.Platforms = api;
})(typeof self !== 'undefined' ? self : this);
