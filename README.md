# 🔴 LiveRadar — YouTube · Twitch · Kick

<p>
  <a href="https://github.com/anridro/liveradar/releases"><img alt="Скачиваний всего" src="https://img.shields.io/github/downloads/anridro/liveradar/total?label=%D1%81%D0%BA%D0%B0%D1%87%D0%B8%D0%B2%D0%B0%D0%BD%D0%B8%D0%B9&color=2ea043"></a>
  <a href="https://github.com/anridro/liveradar/releases/latest"><img alt="Скачиваний последней версии" src="https://img.shields.io/github/downloads/anridro/liveradar/latest/total?label=%D0%BF%D0%BE%D1%81%D0%BB%D0%B5%D0%B4%D0%BD%D1%8F%D1%8F%20%D0%B2%D0%B5%D1%80%D1%81%D0%B8%D1%8F"></a>
  <img alt="Посещений страницы" src="https://hits.sh/github.com/anridro/liveradar.svg?label=%D0%BF%D0%BE%D1%81%D0%B5%D1%89%D0%B5%D0%BD%D0%B8%D0%B9&color=1f6feb">
</p>

Следит за прямыми эфирами на выбранных каналах **YouTube, Twitch и Kick** и сообщает, когда эфир начался.

> 📥 **Как установить — пошаговая инструкция: [INSTALL.md](INSTALL.md)**
> (Chrome, Edge, Яндекс, Opera · Firefox · Android · сервер на NAS с Telegram)

> 🌐 **Попробовать без установки: [anridro.github.io/liveradar](https://anridro.github.io/liveradar/)**

## Скачать

**Расширение для браузера** — прямые ссылки, файл начнёт скачиваться сразу:

* ⬇ **[LiveRadar-chrome-2.0.0.zip](https://github.com/anridro/liveradar/releases/download/android-v2.0.0/LiveRadar-chrome-2.0.0.zip)** — для Chrome, Edge, Яндекс Браузера, Opera, Vivaldi, Brave и других на движке Chromium;
* ⬇ **[LiveRadar-firefox-2.0.0.zip](https://github.com/anridro/liveradar/releases/download/android-v2.0.0/LiveRadar-firefox-2.0.0.zip)** — для Firefox.

**Android** (приложение, а не расширение): [LiveRadar-Lite-2.0.0.apk](https://github.com/anridro/liveradar/releases/download/android-v2.0.0/LiveRadar-Lite-2.0.0.apk) · [LiveRadar-BIG-2.0.0.apk](https://github.com/anridro/liveradar/releases/download/android-v2.0.0/LiveRadar-BIG-2.0.0.apk)

Прошлые версии и все файлы разом — на [странице выпусков](https://github.com/anridro/liveradar/releases). Ссылки выше привязаны к версии 2.0.0: вышла новая — берите архив с номером новой версии со страницы выпусков.

Проект состоит из нескольких независимых частей — выберите нужную:

| Папка | Что это | Где работает |
|---|---|---|
| [`extension/`](extension/) | Расширение для браузеров на движке Chromium (Google Chrome, Microsoft Edge, Яндекс Браузер, Opera, Opera GX, Vivaldi, Brave и другие) | В браузере на компьютере · [⬇ zip](https://github.com/anridro/liveradar/releases/download/android-v2.0.0/LiveRadar-chrome-2.0.0.zip) |
| [`firefox/`](firefox/) | То же расширение для Mozilla Firefox (Firefox, Firefox ESR, Developer Edition, Nightly и браузеры на его основе: Waterfox, LibreWolf, Floorp, Zen) | В Firefox на компьютере · [⬇ zip](https://github.com/anridro/liveradar/releases/download/android-v2.0.0/LiveRadar-firefox-2.0.0.zip) |
| [`nas/`](nas/) | Сервер в Docker + Telegram-бот + веб-страница | На NAS, компьютере с Windows, Raspberry Pi или Android-телефоне — уведомления на телефон ([без NAS](nas/STANDALONE.md)) |
| [`android/`](android/) | Приложение для Android с виджетом «В эфире» и уведомлениями: **Lite** и **BIG** (со встроенным обходом блокировок ByeDPI) — [скачать APK](https://github.com/anridro/liveradar/releases/latest) | На телефоне, без NAS и компьютера |
| [`router/`](router/) | Лёгкая версия для роутера: shell-скрипт + Telegram-бот | На роутере с Entware или OpenWrt (Keenetic, ASUS Merlin, OpenWrt) |
| [`docs/`](docs/) | Веб-страница [anridro.github.io/liveradar](https://anridro.github.io/liveradar/): попробовать без установки. Twitch и Kick проверяются сразу, YouTube — со своим бесплатным ключом YouTube Data API (инструкция на странице). Список хранится только в вашем браузере, проверка идёт, пока вкладка открыта | В любом браузере, в том числе на телефоне |

## Возможности

- YouTube: `@ник`, ссылки `/@ник`, `/channel/UC…`, `/c/…`, `/user/…`.
- Twitch: `twitch.tv/ник` или `twitch:ник`.
- Kick: `kick.com/ник` или `kick:ник`.
- Уведомление о начале эфира: площадка, название, категория/игра, число зрителей, время начала.
- Таймер «в эфире 1:23:45» у каждого идущего эфира.
- Пакетное добавление списка ссылок и загрузка из `.txt`.
- Экспорт и импорт списка каналов (`.txt` / `.json`); файлы совместимы между расширением и сервером.
- Настраиваемый интервал проверки: в расширении 1–60 минут, в приложении для Android — от 5 минут до 3 часов.
- Безопасный темп для YouTube: чтобы YouTube не ограничил ваш IP-адрес, каналы YouTube проверяются не чаще, чем позволяет их число (до 20 каналов — раз в 5 мин, до 40 — раз в 10, до 80 — раз в 15, больше — раз в 20), по одному с паузой. Сначала читается лёгкая RSS-лента канала, а страница канала открывается, только если появилось новое видео, есть запланированный эфир или канал в эфире. Если YouTube всё же отвечает отказом (403/429), проверки YouTube автоматически идут реже (до ×8) и возвращаются к обычному темпу, когда он снова отвечает. Twitch и Kick проверяются с вашим интервалом.
- Свой ключ YouTube Data API (необязательно) — в расширении, Android-приложении и на NAS: тогда YouTube проверяется через официальный API, а не по страницам, и ваш IP-адрес не ограничивается. Ключ бесплатный (Google Cloud Console → включить «YouTube Data API v3» → «Создать ключ API»), 10 000 единиц в сутки; интервал YouTube подбирается сам, чтобы уложиться в лимит (около 50 каналов — раз в 9 мин). Если лимит исчерпан или ключ не работает, программа временно проверяет YouTube по страницам. Ключ хранится только у вас и в программу не встроен.
- Кнопки **«Пауза»** (на 30 минут — сутки) и **«Стоп»** вверху: проверки по расписанию и уведомления останавливаются; ручная проверка работает всегда.
- Темы оформления: «Радар», «Ночь», Twitch, Kick, «Океан», «Закат», «Графит», «Терминал», Linux, «Старая бумага», «Стекло», «Аэро», iOS, «Макинтош»; свои цвета, шрифт, эффект стекла/Аэро/iOS с регулировкой прозрачности (в расширении — и размытия).
- Проверка на повторы: тот же канал, добавленный разными ссылками (`@ник` и `/channel/UC…`), не добавится второй раз; найденные повторы показываются один раз и убираются кнопкой «Убрать повторы» в настройках.
- **Режим тишины** в настройках: каждый день в одно и то же время (например, 23:00–08:00) уведомления не приходят, проверки и список эфиров работают.
- ✕ на плашке эфира скрывает этот эфир до его конца, канал остаётся в списке. Удалить канал можно только в настройках, с подтверждением.
- Номер версии, проверка обновлений (раз в сутки сама) и ссылка на репозиторий. С версии 2.0.0 у всех частей LiveRadar (расширения, Android, NAS, роутер) общий номер версии: одинаковый номер — одинаковый набор возможностей.
- **Самодиагностика**: журнал ошибок и отчёт (версия, разрешения, сеть, доступность YouTube/Twitch/Kick). Кнопка «Отправить на GitHub» открывает уже заполненную [форму отчёта об ошибке](https://github.com/anridro/liveradar/issues/new?template=bug.yml); имён каналов в отчёте нет.
- Без API-ключей: YouTube и Twitch работают сразу. Для Kick на сервере обычно нужен бесплатный ключ — пошаговая инструкция в [`nas/README.md`](nas/README.md#kick-подключение-ключ-api).

Только приложение для Android:
- виджет «В эфире» на рабочий стол и уведомления на телефоне без сервера и компьютера;
- проверка ссылок при добавлении, вкладка «Настройки» (правка и удаление ссылок, темы, свои цвета, размер шрифта);
- версия **BIG** со встроенным обходом блокировок ByeDPI, если YouTube замедляет провайдер.

Только серверная версия:
- уведомления в Telegram с превью и кнопкой «Смотреть», сообщение об окончании эфира;
- управление через бота: `/live`, `/list`, `/add`, `/del`, `/check`, `/interval`, `/export`;
- веб-страница со списком каналов и настройками.

## Ошибки и пожелания

Пишите в [Issues](https://github.com/anridro/liveradar/issues). Проще всего из самой программы: «Самодиагностика» → «Отправить на GitHub» (в приложении для Android — меню ⋮ или «Настройки» → «О приложении»; в расширении — «Настройки» внизу; на NAS — веб-страница или команда `/diag` в Telegram).

## Установка коротко

Подробно, по шагам и с частыми ошибками — в **[INSTALL.md](INSTALL.md)**.

**Chrome / Edge / Яндекс / Opera:** скачайте ⬇ **[LiveRadar-chrome-2.0.0.zip](https://github.com/anridro/liveradar/releases/download/android-v2.0.0/LiveRadar-chrome-2.0.0.zip)** (прямая ссылка на файл) →
распаковать в постоянную папку → `chrome://extensions` → **Режим разработчика** → **Загрузить распакованное** → эта папка.

**Android:** скачайте на телефон [LiveRadar-Lite-2.0.0.apk](https://github.com/anridro/liveradar/releases/download/android-v2.0.0/LiveRadar-Lite-2.0.0.apk) или [LiveRadar-BIG-2.0.0.apk](https://github.com/anridro/liveradar/releases/download/android-v2.0.0/LiveRadar-BIG-2.0.0.apk) и установите — подробно в [`android/README.md`](android/README.md).

**Firefox:** скачайте ⬇ **[LiveRadar-firefox-2.0.0.zip](https://github.com/anridro/liveradar/releases/download/android-v2.0.0/LiveRadar-firefox-2.0.0.zip)** (прямая ссылка на файл) →
`about:debugging#/runtime/this-firefox` → **Загрузить временное дополнение…** → выберите zip (до перезапуска).
Насовсем — с бесплатной подписью Mozilla, см. [INSTALL.md](INSTALL.md#2-расширение-для-firefox).

## Сервер на NAS (Docker + Telegram)

Готовые инструкции: **[TerraMaster](nas/terramaster/README.md)** · **[Synology](nas/synology/README.md)** —
установка одной вставкой настроек, программа сама скачивается и обновляется с GitHub.
Универсальный ручной способ — в [`nas/README.md`](nas/README.md). Коротко:

1. Создайте бота у [@BotFather](https://t.me/BotFather) и получите токен.
2. Скопируйте папку `nas/app` на NAS.
3. Запустите [`nas/docker-compose.yml`](nas/docker-compose.yml) (например, стеком в Portainer), указав токен.
4. Напишите боту `/start`: он пришлёт ваш `chat_id`. Впишите его в `TELEGRAM_CHAT_ID`.

Веб-страница откроется по адресу `http://IP-NAS:8095`.

## Как это работает

- **YouTube:** страница `youtube.com/@канал/streams`, из встроенного JSON (`ytInitialData`) ищется видео
  с меткой «В эфире»; время начала — со страницы видео. Код: `parseChannelPage` в `extension/background.js`
  и `nas/app/server.js`.
- **Twitch:** тот же запрос GraphQL, что делает сайт twitch.tv (без ключей); запасной вариант — страница канала.
- **Kick:** внутренний API `kick.com/api/v2/channels/<ник>` либо официальный API `api.kick.com` с ключом.

Код Twitch и Kick — в общем файле `platforms.js` (одинаковые копии в `extension/` и `nas/app/`).
Сайты периодически меняют разметку; если эфиры перестали определяться, правится соответствующий разбор.
