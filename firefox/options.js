let intervalTouched = false;
let lastState = null, lastReport = '', quietTouched = false;

async function refresh() {
  const state = await send({ type: 'getState' });
  if (!state || !state.channels) return;
  const { channels, lastResults, pollMinutes } = state;

  // Не перетираем значение, которое пользователь сейчас редактирует.
  if (!intervalTouched) $('#interval').value = pollMinutes;
  $('#count').textContent = channels.length ? `(${channels.length})` : '';

  renderDups(channels, lastResults);
  renderList($('#list'), channels, lastResults, {
    emptyText: 'Пока никого не добавили.',
    showDuplicates: true,
    onDelete: async (ch) => {
      const r = lastResults[ch.key] || {};
      const name = r.handle || r.channelTitle || ch.label;
      if (!confirm(`Удалить канал «${name}»?\n${ch.url.replace(/\/streams$/, '')}\n\nLiveRadar перестанет за ним следить.`)) return;
      await send({ type: 'removeChannel', key: ch.key });
      refresh();
    },
  });
  lastState = state;
  $('#ytKeyStatus').textContent = (state.ytKeySet ? 'Ключ сохранён. ' : 'Ключ не задан — YouTube проверяется по страницам в безопасном темпе. ') + (state.ytPaceText || '');
  $('#clearYtKey').hidden = !state.ytKeySet;
  if (!quietTouched && state.quiet) {
    $('#quietOn').checked = !!state.quiet.on; $('#quietFrom').value = state.quiet.from; $('#quietTo').value = state.quiet.to;
    $('#quietStatus').textContent = state.quiet.on ? (state.quietNow ? `🌙 Сейчас время тишины, до ${state.quiet.to}.` : `Тишина каждый день с ${state.quiet.from} до ${state.quiet.to}.`) : '';
  }
  renderControls($('#ctl'), state, refresh, false);
  $('#ctlState').textContent = checkStateText(state) || `Проверки работают · каждые ${pollMinutes} мин.`;
  renderAbout($('#about'), state);
}

function summarize(res) {
  if (!res?.ok) return 'Ошибка: ' + (res?.error || 'нет ответа');
  const lines = [`Добавлено: ${res.added.length}`];
  if (res.duplicates.length) lines.push(`Уже были в списке: ${res.duplicates.length}`);
  if (res.invalid.length) {
    lines.push(`Не распознано: ${res.invalid.length}`);
    for (const i of res.invalid.slice(0, 10)) lines.push(`  • ${i.raw} — ${i.error}`);
    if (res.invalid.length > 10) lines.push(`  … и ещё ${res.invalid.length - 10}`);
  }
  return lines.join('\n');
}

function readFile(file) {
  return new Promise((resolve, reject) => {
    const fr = new FileReader();
    fr.onload = () => resolve(String(fr.result || '').replace(/^﻿/, ''));
    fr.onerror = () => reject(fr.error);
    fr.readAsText(file, 'utf-8');
  });
}

// Принимает .txt (строки) или .json (массив строк / {channels:[{url}]}).
function parseImport(text) {
  const t = text.trim();
  if (t.startsWith('[') || t.startsWith('{')) {
    try {
      const j = JSON.parse(t);
      const arr = Array.isArray(j) ? j : (j.channels || []);
      return { items: arr.map((x) => (typeof x === 'string' ? x : x?.url || x?.key || '')).filter(Boolean) };
    } catch { /* не JSON — разбираем как текст */ }
  }
  return { text };
}

async function withBusy(btn, fn) {
  btn.disabled = true;
  try { await fn(); } finally { btn.disabled = false; }
}

// ---------- Одиночное добавление ----------
$('#add').onclick = () => withBusy($('#add'), async () => {
  const raw = $('#input').value.trim();
  const status = $('#addStatus');
  status.textContent = '';
  if (!raw) return;

  const res = await send({ type: 'addChannel', raw });
  if (res?.ok) {
    $('#input').value = '';
    status.textContent = `Добавлен: ${res.entry.label}`;
    refresh();
  } else {
    status.textContent = 'Ошибка: ' + (res?.error || 'нет ответа');
  }
});

$('#input').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') $('#add').click();
});

// ---------- Пакетное добавление ----------
$('#addBatch').onclick = () => withBusy($('#addBatch'), async () => {
  const text = $('#batch').value;
  if (!text.trim()) return;
  $('#batchStatus').textContent = 'Добавляю…';
  const res = await send({ type: 'addChannels', text });
  $('#batchStatus').textContent = summarize(res);
  if (res?.ok && !res.invalid.length) $('#batch').value = '';
  refresh();
});

$('#loadTxt').onclick = () => $('#txtFile').click();
$('#txtFile').onchange = async (e) => {
  const file = e.target.files[0];
  e.target.value = '';
  if (!file) return;
  const text = await readFile(file);
  const ta = $('#batch');
  ta.value = (ta.value.trim() ? ta.value.trim() + '\n' : '') + text.trim();
  $('#batchStatus').textContent = `Загружен файл «${file.name}». Проверьте список и нажмите «Добавить все».`;
};

// ---------- Экспорт ----------
$('#export').onclick = async () => {
  const res = await send({ type: 'exportChannels' });
  if (!res?.ok) { $('#ioStatus').textContent = 'Ошибка экспорта'; return; }
  if (!res.urls.length) { $('#ioStatus').textContent = 'Список пуст — нечего экспортировать.'; return; }

  const date = new Date().toISOString().slice(0, 10);
  const body = `# LiveRadar — ${res.urls.length} каналов, ${date}\n` + res.urls.join('\n') + '\n';
  const url = URL.createObjectURL(new Blob([body], { type: 'text/plain;charset=utf-8' }));
  const a = document.createElement('a');
  a.href = url;
  a.download = `liveradar-channels-${date}.txt`;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 5000);
  $('#ioStatus').textContent = `Экспортировано каналов: ${res.urls.length}`;
};

// ---------- Импорт ----------
$('#import').onclick = () => $('#importFile').click();
$('#importFile').onchange = async (e) => {
  const file = e.target.files[0];
  e.target.value = '';
  if (!file) return;
  const replace = $('#importReplace').checked;
  if (replace && !confirm('Текущий список каналов будет заменён содержимым файла. Продолжить?')) return;

  $('#ioStatus').textContent = 'Импортирую…';
  const payload = parseImport(await readFile(file));
  const res = await send({ type: 'importChannels', replace, ...payload });
  $('#ioStatus').textContent = `Файл «${file.name}»\n` + summarize(res);
  refresh();
};

// ---------- Интервал ----------
$('#interval').addEventListener('input', () => { intervalTouched = true; });

$('#saveInterval').onclick = async () => {
  const m = Number($('#interval').value);
  const res = await send({ type: 'setPollMinutes', minutes: m });
  intervalTouched = false;
  $('#interval').value = res.minutes;
  $('#intervalStatus').textContent = `Интервал: ${res.minutes} мин.`;
};

$('#checkNow').onclick = () => withBusy($('#checkNow'), async () => {
  $('#intervalStatus').textContent = 'Проверяю…';
  await send({ type: 'checkNow' });
  $('#intervalStatus').textContent = 'Готово';
  refresh();
});

ext.storage.onChanged.addListener((changes) => {
  if (changes.lastResults || changes.channels || changes.pausedUntil || changes.stopped || changes.update) refresh();
});

// ---------- Доступ к сайтам (Firefox) ----------
async function checkPerms() {
  $('#perm').hidden = await hasHostAccess();
}
$('#grantPerm').onclick = async () => {
  let ok = false;
  try { ok = await ext.permissions.request({ origins: HOST_ORIGINS }); } catch (e) {
    $('#permStatus').textContent = 'Ошибка: ' + (e?.message || e);
  }
  await checkPerms();
  if (ok) {
    $('#permStatus').textContent = 'Доступ разрешён, проверяю каналы…';
    await send({ type: 'checkNow' });
    $('#permStatus').textContent = '';
    refresh();
  }
};
if (ext.permissions.onAdded) ext.permissions.onAdded.addListener(checkPerms);
if (ext.permissions.onRemoved) ext.permissions.onRemoved.addListener(checkPerms);
checkPerms();

refresh();

// ---------- обновления и самодиагностика ----------
$('#checkUpdate').onclick = () => withBusy($('#checkUpdate'), async () => {
  $('#updStatus').textContent = 'Проверяю…';
  const r = await send({ type: 'checkUpdate' });
  if (!r?.ok) { $('#updStatus').textContent = 'Не удалось проверить: ' + (r?.error || 'нет ответа'); return; }
  $('#updStatus').textContent = r.update.newer
    ? `Доступна версия ${r.update.latest} (у вас ${lastState?.version}). Как обновить — в инструкции: github.com/anridro/liveradar/blob/main/INSTALL.md`
    : `Установлена последняя версия ${lastState?.version}.`;
  refresh();
});

$('#runDiag').onclick = () => withBusy($('#runDiag'), async () => {
  $('#diagBox').hidden = false;
  $('#report').textContent = 'Провожу самодиагностику…';
  const r = await send({ type: 'diag' });
  lastReport = r?.ok ? r.report : 'Ошибка: ' + (r?.error || 'нет ответа');
  $('#report').textContent = lastReport;
});

$('#copyReport').onclick = async () => {
  try { await navigator.clipboard.writeText(lastReport); $('#updStatus').textContent = 'Отчёт скопирован.'; }
  catch { $('#updStatus').textContent = 'Не удалось скопировать: выделите текст отчёта вручную.'; }
};

$('#sendReport').onclick = async () => {
  if (!lastReport) return;
  try { await navigator.clipboard.writeText(lastReport); } catch {}
  window.open(issueUrl(lastState || {}, lastReport), '_blank');
};

$('#clearDiag').onclick = async () => {
  await send({ type: 'clearDiag' });
  $('#updStatus').textContent = 'Журнал ошибок очищен.';
  $('#runDiag').click();
};

// ---------- ключ YouTube API ----------
$('#saveYtKey').onclick = async () => {
  const key = $('#ytKey').value.trim();
  if (!key) return;
  await send({ type: 'setYtKey', key });
  $('#ytKey').value = '';
  refresh();
};
$('#clearYtKey').onclick = async () => {
  if (!confirm('Убрать ключ YouTube API? YouTube снова будет проверяться по страницам.')) return;
  await send({ type: 'setYtKey', key: '' });
  refresh();
};

// ---------- режим тишины ----------
['#quietOn', '#quietFrom', '#quietTo'].forEach((id) => $(id).addEventListener('input', () => { quietTouched = true; }));
$('#saveQuiet').onclick = async () => {
  await send({ type: 'setQuiet', on: $('#quietOn').checked, from: $('#quietFrom').value, to: $('#quietTo').value });
  quietTouched = false;
  refresh();
};

// ---------- повторы каналов ----------
function renderDups(channels, results) {
  const box = $('#dups');
  const groups = duplicateGroups(channels, results);
  box.hidden = !groups.length;
  if (!groups.length) return;
  box.innerHTML = '';
  const extra = groups.reduce((n, g) => n + g.length - 1, 0);
  box.appendChild(el('b', null, `Найдены повторы: ${groups.length} канал(ов) добавлены несколько раз (лишних записей: ${extra}).`));
  const ul = el('ul');
  for (const g of groups) {
    const r = results[g[0].key] || {};
    const li = el('li', null, `${r.handle || r.channelTitle || g[0].label}: ` + g.map((c) => c.url.replace(/^https:\/\/(www\.)?/, '').replace(/\/streams$/, '')).join('  ·  '));
    li.style.display = 'block';
    ul.appendChild(li);
  }
  box.appendChild(ul);
  const b = el('button', 'primary', 'Убрать повторы');
  b.onclick = async () => {
    if (!confirm(`Удалить лишние записи (${extra})? В каждой группе останется первая ссылка, канал продолжит отслеживаться.`)) return;
    const keys = groups.flatMap((g) => g.slice(1).map((c) => c.key));
    const res = await send({ type: 'removeDuplicates', keys });
    $('#ioStatus').textContent = `Удалено повторов: ${res?.removed ?? 0}`;
    refresh();
  };
  box.appendChild(b);
}
