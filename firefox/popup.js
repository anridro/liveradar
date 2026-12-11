async function render() {
  const state = await send({ type: 'getState' });
  if (!state || !state.channels) {
    $('#status').textContent = 'Ошибка: ' + (state?.error || 'нет ответа');
    return;
  }
  const { channels, lastResults, pollMinutes } = state;
  renderList($('#list'), channels, lastResults, {
    emptyText: 'Нет каналов. Откройте настройки.',
    dismissed: state.dismissed,
    onHide: async (ch, r) => { await send({ type: 'dismiss', key: ch.key, videoId: r.videoId || '' }); render(); },
    onUnhide: async () => { await send({ type: 'undismiss' }); render(); },
  });
  renderControls($('#ctl'), state, render, true);
  renderAbout($('#about'), state);
  const live = channels.filter((c) => lastResults[c.key]?.live).length;
  const cs = checkStateText(state);
  $('#status').textContent = (cs ? cs + ' · ' : '') +
    `В эфире: ${live} из ${channels.length} · проверка каждые ${pollMinutes} мин.${state.ytPaceText && !state.ytPaceText.startsWith('YouTube: раз в ' + pollMinutes + ' мин') ? ' ' + state.ytPaceText + '.' : ''} ✕ на эфире скрывает его до конца трансляции; удалить канал — в настройках.`;
  if (!(await hasHostAccess())) {
    $('#status').textContent = '⚠️ Нет доступа к сайтам — откройте «Настройки» и нажмите «Разрешить доступ».';
  }
}

$('#check').onclick = async () => {
  const btn = $('#check');
  btn.disabled = true;
  $('#status').textContent = 'Проверяю…';
  await send({ type: 'checkNow' });
  btn.disabled = false;
  render();
};

$('#openOptions').onclick = () => ext.runtime.openOptionsPage();

// Обновляем, если фоновая проверка завершилась, пока popup открыт.
ext.storage.onChanged.addListener((changes) => {
  if (changes.lastResults || changes.channels || changes.pausedUntil || changes.stopped || changes.dismissed || changes.update) render();
});

render();
