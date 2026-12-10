# 🔴 LiveRadar — YouTube · Twitch · Kick

Следит за прямыми эфирами на выбранных каналах **YouTube, Twitch и Kick** и сообщает, когда эфир начался.

> 📥 **Как установить — пошаговая инструкция: [INSTALL.md](INSTALL.md)**
> (Chrome, Edge, Яндекс, Opera · Firefox · Android · сервер на NAS с Telegram)

> 🌐 **Попробовать без установки: [anridro.github.io/liveradar](https://anridro.github.io/liveradar/)**

Проект состоит из нескольких независимых частей — выберите нужную:

| Папка | Что это | Где работает |
|---|---|---|
| [`extension/`](extension/) | Расширение для браузеров на движке Chromium (Google Chrome, Microsoft Edge, Яндекс Браузер, Opera, Opera GX, Vivaldi, Brave и другие) | В браузере на компьютере |
| [`firefox/`](firefox/) | То же расширение для Mozilla Firefox (Firefox, Firefox ESR, Developer Edition, Nightly и браузеры на его основе: Waterfox, LibreWolf, Floorp, Zen) | В Firefox на компьютере |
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
- Без API-ключей: YouTube и Twitch работают сразу. Для Kick на сервере обычно нужен бесплатный ключ — пошаговая инструкция в [`nas/README.md`](nas/README.md#kick-подключение-ключ-api).

Только приложение для Android:
- виджет «В эфире» на рабочий стол и уведомления на телефоне без сервера и компьютера;
- проверка ссылок при добавлении, вкладка «Настройки» (правка и удаление ссылок, темы, свои цвета, размер шрифта);
- версия **BIG** со встроенным обходом блокировок ByeDPI, если YouTube замедляет провайдер.

Только серверная версия:
- уведомления в Telegram с превью и кнопкой «Смотреть», сообщение об окончании эфира;
- управление через бота: `/live`, `/list`, `/add`, `/del`, `/check`, `/interval`, `/export`;
- веб-страница со списком каналов и настройками.

## Установка коротко

Подробно, по шагам и с частыми ошибками — в **[INSTALL.md](INSTALL.md)**.

**Chrome / Edge / Яндекс / Opera:** **Code → Download ZIP** → распаковать → `chrome://extensions` →
**Режим разработчика** → **Загрузить распакованное** → папка `extension`.

**Android:** на странице [выпусков](https://github.com/anridro/liveradar/releases/latest) скачайте на телефон
`LiveRadar-Lite-…apk` или `LiveRadar-BIG-…apk` и установите — подробно в [`android/README.md`](android/README.md).

**Firefox:** `about:debugging#/runtime/this-firefox` → **Загрузить временное дополнение…** →
`firefox/manifest.json` (до перезапуска). Насовсем — с бесплатной подписью Mozilla, см.
[INSTALL.md](INSTALL.md#2-расширение-для-firefox).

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
