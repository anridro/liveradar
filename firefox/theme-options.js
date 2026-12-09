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
  }

  function sameTheme(a, b) {
    return fields.every((f) => a[f] === b[f]) && a.radius === b.radius && a.panelRadius === b.panelRadius;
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
    q('#c-' + f).addEventListener('input', (e) => set({ ...current, [f]: e.target.value }));
  }
  q('#c-radius').addEventListener('input', (e) => set({ ...current, radius: Number(e.target.value) }));
  q('#c-panelRadius').addEventListener('input', (e) => set({ ...current, panelRadius: Number(e.target.value) }));
  q('#themeReset').onclick = () => set(DEFAULT_THEME, true);

  loadTheme().then((t) => { current = t; fill(t); markPreset(); });
})();
