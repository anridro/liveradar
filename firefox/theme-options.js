// Раздел «Оформление» на странице настроек.
(() => {
  const q = (s) => document.querySelector(s);
  const fields = ['panel', 'accent', 'island', 'button'];
  let current = { ...DEFAULT_THEME };
  let saveTimer = null;

  function fill(t) {
    for (const f of fields) q('#c-' + f).value = t[f];
    q('#c-radius').value = t.radius;
    q('#radiusVal').textContent = t.radius ? `${t.radius} px` : 'прямые углы';
    q('#c-panelRadius').value = t.panelRadius;
    q('#panelRadiusVal').textContent = t.panelRadius ? `${t.panelRadius} px` : 'прямые углы';
    q('#c-font').value = t.font || '';
    q('#c-text').value = t.text || (getComputedStyle(document.documentElement).getPropertyValue('--fg').trim() || '#1d1f24');
    q('#textVal').textContent = t.text ? t.text : 'подбирается сам';
    q('#c-effect').value = t.effect || '';
    q('#c-opacity').value = t.opacity; q('#opacityVal').textContent = t.effect ? `${t.opacity}%` : 'включите эффект';
    q('#c-blur').value = t.blur; q('#blurVal').textContent = t.effect ? (t.blur ? `${t.blur} px` : 'нет') : 'включите эффект';
    q('#c-opacity').disabled = q('#c-blur').disabled = !t.effect;
  }
  for (const [v, name] of Object.entries(THEME_FONTS)) { const o = document.createElement('option'); o.value = v; o.textContent = name; q('#c-font').appendChild(o); }
  q('#c-font').addEventListener('change', (e) => set({ ...current, font: e.target.value }));
  q('#c-text').addEventListener('input', (e) => set({ ...current, text: e.target.value }));
  for (const [v, name] of Object.entries(THEME_EFFECTS)) { const o = document.createElement('option'); o.value = v; o.textContent = name; q('#c-effect').appendChild(o); }
  q('#c-effect').addEventListener('change', (e) => {
    const effect = e.target.value;
    // при включении эффекта — заметные значения по умолчанию
    set({ ...current, effect, opacity: effect && !current.opacity ? 35 : current.opacity, blur: effect && !current.blur ? 14 : current.blur });
  });
  q('#c-opacity').addEventListener('input', (e) => set({ ...current, opacity: Number(e.target.value) }));
  q('#c-blur').addEventListener('input', (e) => set({ ...current, blur: Number(e.target.value) }));

  function sameTheme(a, b) {
    return fields.every((f) => a[f] === b[f]) && a.radius === b.radius && a.panelRadius === b.panelRadius && (a.font || '') === (b.font || '') && (a.effect || '') === (b.effect || '');
  }

  function markPreset() {
    document.querySelectorAll('.preset').forEach((b) => {
      b.classList.toggle('primary', sameTheme(normalizeTheme(THEME_PRESETS[b.dataset.name]), current));
    });
  }

  function set(t, immediate) {
    current = normalizeTheme(t);
    applyTheme(current);
    fill(current);
    markPreset();
    clearTimeout(saveTimer);
    saveTimer = setTimeout(async () => {
      await saveTheme(current);
      q('#themeStatus').textContent = 'Сохранено';
      setTimeout(() => { q('#themeStatus').textContent = ''; }, 1500);
    }, immediate ? 0 : 250);
  }

  // Кнопки готовых тем с образцами цветов
  const box = q('#presets');
  for (const [name, t] of Object.entries(THEME_PRESETS)) {
    const b = document.createElement('button');
    b.className = 'preset';
    b.dataset.name = name;
    const sw = document.createElement('span');
    sw.className = 'sw';
    for (const f of fields) {
      const i = document.createElement('i');
      i.style.background = t[f];
      sw.appendChild(i);
    }
    b.append(sw, document.createTextNode(name));
    b.onclick = () => set(t, true);
    box.appendChild(b);
  }

  for (const f of fields) {
    q('#c-' + f).addEventListener('input', (e) => set({ ...current, [f]: e.target.value, text: f === 'panel' ? '' : current.text }));
  }
  q('#c-radius').addEventListener('input', (e) => set({ ...current, radius: Number(e.target.value) }));
  q('#c-panelRadius').addEventListener('input', (e) => set({ ...current, panelRadius: Number(e.target.value) }));
  q('#themeReset').onclick = () => set(DEFAULT_THEME, true);

  loadTheme().then((t) => { current = t; fill(t); markPreset(); });
})();
