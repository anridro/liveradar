// Оформление LiveRadar: цвета панели, островка эфиров и кнопок.
// Подключается первым в popup.html и options.html.
(() => {
  const api = globalThis.browser || globalThis.chrome;

  const DEFAULT_THEME = {
    panel: '#ffffff',   // фон панели
    accent: '#e0182d',  // островок эфиров: шапка и рамка
    island: '#fff4f5',  // островок эфиров: фон
    button: '#e0182d',  // кнопки
    radius: 12,         // скругление кнопок, px
    panelRadius: 16,    // скругление панели, px
    font: '',           // шрифт: '' — системный, 'mono' — моноширинный, 'serif' — с засечками, 'ubuntu' — как в Ubuntu
    text: '',           // цвет текста ('' — подобрать по фону)
    effect: '',         // эффект: '' — нет, 'glass' — стекло, 'aero' — Аэро (как Windows 7), 'ios' — как в iOS
    opacity: 0,         // прозрачность панелей, % (0–70)
    blur: 0,            // размытие за панелями, px (0–30)
  };
  const EFFECTS = { '': 'Нет', glass: 'Стекло', aero: 'Аэро', ios: 'iOS' };
  const FONTS = {
    mono: 'ui-monospace, "Cascadia Mono", "JetBrains Mono", Consolas, "DejaVu Sans Mono", "Liberation Mono", monospace',
    serif: 'Georgia, "Times New Roman", "PT Serif", "DejaVu Serif", serif',
    // на Windows нет ни Ubuntu, ни SF — подставляем непохожие друг на друга замены, а не общий system-ui
    ubuntu: 'Ubuntu, "Ubuntu Sans", Cantarell, "Trebuchet MS", "DejaVu Sans", "Noto Sans", sans-serif',
    apple: '-apple-system, BlinkMacSystemFont, "SF Pro Text", "SF Pro Display", "Helvetica Neue", Helvetica, Arial, sans-serif',
    mac: 'ChicagoFLF, Chicago, Charcoal, "Geneva", "Lucida Grande", "Tahoma", "Verdana", sans-serif',
    segoe: '"Segoe UI", "Segoe UI Variable", Tahoma, system-ui, sans-serif',
  };

  const THEME_PRESETS = {
    'Радар':     { ...DEFAULT_THEME },
    'Ночь':      { panel: '#16181d', accent: '#ff3b5c', island: '#2a1d24', button: '#ff3b5c', radius: 12, panelRadius: 16 },
    'Twitch':    { panel: '#f7f5fc', accent: '#9146ff', island: '#efe6ff', button: '#9146ff', radius: 12, panelRadius: 16 },
    'Kick':      { panel: '#0f1310', accent: '#53fc18', island: '#17261a', button: '#53fc18', radius: 12, panelRadius: 16 },
    'Океан':     { panel: '#f2f8fc', accent: '#0a84c6', island: '#e1f1fb', button: '#0a84c6', radius: 18, panelRadius: 20 },
    'Закат':     { panel: '#fffaf3', accent: '#ff6a1a', island: '#fff0e2', button: '#e8457c', radius: 18, panelRadius: 20 },
    'Графит':    { panel: '#24272e', accent: '#ffb020', island: '#33302a', button: '#4c8dff', radius: 8, panelRadius: 10 },
    'Терминал':  { panel: '#0b0f0b', accent: '#33ff66', island: '#0f1d12', button: '#33ff66', radius: 0, panelRadius: 0, font: 'mono', text: '#b6ffc6' },
    'Linux':     { panel: '#2c001e', accent: '#e95420', island: '#3e0b2c', button: '#e95420', radius: 6, panelRadius: 8, font: 'ubuntu', text: '#f4eef1' },
    'Стекло':    { panel: '#1b2233', accent: '#7c5cff', island: '#2a2f4a', button: '#22c3ee', radius: 14, panelRadius: 20, effect: 'glass', opacity: 45, blur: 18, text: '#f2f4ff' },
    'Аэро':      { panel: '#dcebf7', accent: '#2a7fd4', island: '#e9f3fb', button: '#3c8fde', radius: 6, panelRadius: 8, font: 'segoe', effect: 'aero', opacity: 35, blur: 12 },
    'iOS':       { panel: '#f2f2f7', accent: '#ff3b30', island: '#ffffff', button: '#007aff', radius: 12, panelRadius: 22, font: 'apple', effect: 'ios', opacity: 25, blur: 24 },
    'Макинтош':  { panel: '#e4e4e4', accent: '#3c3cbe', island: '#ffffff', button: '#4a4a4a', radius: 4, panelRadius: 0, font: 'mac', text: '#000000' },
    'Старая бумага': { panel: '#f3e8cf', accent: '#8b4a1c', island: '#e8d7b0', button: '#7a4a1e', radius: 4, panelRadius: 6, font: 'serif', text: '#3b2a18' },
  };

  const KEY = 'theme';
  const CACHE = 'liveradar-theme';

  function hexToRgb(h) {
    const m = /^#?([0-9a-f]{6})$/i.exec(String(h || ''));
    if (!m) return null;
    const n = parseInt(m[1], 16);
    return [(n >> 16) & 255, (n >> 8) & 255, n & 255];
  }
  function lum(h) {
    const c = hexToRgb(h) || [255, 255, 255];
    const f = (v) => { v /= 255; return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; };
    return 0.2126 * f(c[0]) + 0.7152 * f(c[1]) + 0.0722 * f(c[2]);
  }
  function contrast(a, b) {
    const x = lum(a), y = lum(b);
    return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
  }
  const isDark = (h) => lum(h) < 0.2;
  const onColor = (h) => (contrast(h, '#ffffff') >= contrast(h, '#111111') ? '#ffffff' : '#111111');
  function mix(a, b, t) {
    const x = hexToRgb(a) || [255, 255, 255], y = hexToRgb(b) || [0, 0, 0];
    return '#' + x.map((v, i) => Math.round(v + (y[i] - v) * t).toString(16).padStart(2, '0')).join('');
  }

  function normalize(t) {
    const r = { ...DEFAULT_THEME };
    if (t && typeof t === 'object') {
      for (const k of ['panel', 'accent', 'island', 'button']) if (hexToRgb(t[k])) r[k] = t[k].toLowerCase();
      const rad = Number(t.radius);
      if (Number.isFinite(rad)) r.radius = Math.min(24, Math.max(0, Math.round(rad)));
      const pr = Number(t.panelRadius);
      if (Number.isFinite(pr)) r.panelRadius = Math.min(28, Math.max(0, Math.round(pr)));
      if (FONTS[t.font]) r.font = t.font;
      if (t.effect in EFFECTS) r.effect = t.effect;
      const op = Number(t.opacity);
      if (Number.isFinite(op)) r.opacity = Math.min(70, Math.max(0, Math.round(op)));
      const bl = Number(t.blur);
      if (Number.isFinite(bl)) r.blur = Math.min(30, Math.max(0, Math.round(bl)));
      if (hexToRgb(t.text)) r.text = t.text.toLowerCase();
    }
    return r;
  }

  function applyTheme(t) {
    t = normalize(t);
    const dark = isDark(t.panel);
    const fg = t.text || (dark ? '#e9eaee' : '#1d1f24');
    const islandDark = isDark(t.island);
    const islandFg = islandDark ? '#eceef2' : '#1d1f24';
    const v = {
      '--bg': t.panel,
      '--fg': fg,
      '--muted': dark ? '#9aa0ab' : '#6b7280',
      '--line': dark ? mix(t.panel, '#ffffff', 0.12) : mix(t.panel, '#000000', 0.09),
      '--card': dark ? mix(t.panel, '#ffffff', 0.06) : mix(t.panel, '#000000', 0.035),
      '--input': dark ? mix(t.panel, '#ffffff', 0.08) : '#ffffff',
      '--link': dark ? '#7fb4ff' : '#0b62c4',
      '--accent': t.accent,
      '--accent-fg': onColor(t.accent),
      '--accent-soft': mix(t.accent, t.panel, 0.55),
      '--island': t.island,
      '--island-fg': islandFg,
      '--island-muted': islandDark ? '#a7acb6' : '#5f6570',
      '--island-line': mix(t.island, t.accent, 0.22),
      '--island-link': contrast(t.accent, t.island) >= 3 ? t.accent : islandFg,
      '--btn': t.button,
      '--btn-fg': onColor(t.button),
      '--btn-2': mix(t.button, t.accent, 0.5),
      '--btn-outline': contrast(t.button, t.panel) >= 2.5 ? t.button : fg,
      '--btn-ghost': mix(t.button, t.panel, 0.88),
      '--radius': t.radius + 'px',
      '--panel-radius': t.panelRadius + 'px',
      '--frame': dark ? mix(t.panel, '#000000', 0.45) : mix(t.panel, t.accent, 0.16),
      '--err': dark ? '#ff8080' : '#b00020',
      '--font': FONTS[t.font] || 'system-ui, -apple-system, "Segoe UI", sans-serif',
      '--fx-opacity': (t.effect ? t.opacity : 0) + '%',
      '--fx-blur': (t.effect ? t.blur : 0) + 'px',
    };
    const root = document.documentElement;
    for (const [k, val] of Object.entries(v)) root.style.setProperty(k, val);
    root.style.colorScheme = dark ? 'dark' : 'light';
    root.dataset.font = t.font || '';
    root.dataset.effect = t.effect || '';
    return t;
  }

  async function loadTheme() {
    try {
      const got = globalThis.browser
        ? await api.storage.local.get(KEY)
        : await new Promise((res) => api.storage.local.get(KEY, res));
      return normalize(got && got[KEY]);
    } catch { return normalize(null); }
  }

  async function saveTheme(t) {
    t = normalize(t);
    try { localStorage.setItem(CACHE, JSON.stringify(t)); } catch {}
    if (globalThis.browser) await api.storage.local.set({ [KEY]: t });
    else await new Promise((res) => api.storage.local.set({ [KEY]: t }, res));
    return t;
  }

  // Сразу — из кэша (без «мигания»), затем — из хранилища расширения.
  let cached = null;
  try { cached = JSON.parse(localStorage.getItem(CACHE) || 'null'); } catch {}
  applyTheme(cached);
  loadTheme().then((t) => {
    applyTheme(t);
    try { localStorage.setItem(CACHE, JSON.stringify(t)); } catch {}
  });
  try {
    api.storage.onChanged.addListener((ch, area) => {
      if (area === 'local' && ch[KEY]) applyTheme(ch[KEY].newValue);
    });
  } catch {}

  const FONT_NAMES = { '': 'Системный', mono: 'Моноширинный (терминал)', serif: 'С засечками (книга)', ubuntu: 'Ubuntu (Linux)', apple: 'Как в iOS', segoe: 'Как в Windows', mac: 'Как в старом Макинтоше' };
  Object.assign(globalThis, { THEME_FONTS: FONT_NAMES, THEME_EFFECTS: EFFECTS, DEFAULT_THEME, THEME_PRESETS, applyTheme, loadTheme, saveTheme, normalizeTheme: normalize });
})();
