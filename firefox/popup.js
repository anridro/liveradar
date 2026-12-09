async function render() {
  const state = await send({ type: 'getState' });
  if (!state || !state.channels) {
    $('#status').textContent = 'Ошибка: ' + (state?.error || 'нет ответа');
    return;
  }
  const { channels, lastResults, pollMinutes } = state;
  renderList($('#list'), channels, lastResults, {
    sortLiveFirst: true,
    emptyText: 'Нет каналов. Откройте настройки.',
  });
  const live = channels.filter((c) => lastResults[c.key]?.live).length;
  $('#status').textContent =
    `В эфире: ${live} из ${channels.length} · проверка каждые ${pollMinutes} мин.`;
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
  if (changes.lastResults || changes.channels) render();
});

render();
