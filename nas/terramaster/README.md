# LiveRadar на NAS TerraMaster

Уведомления в Telegram о прямых эфирах YouTube, Twitch и Kick, бот для управления и веб-страница
со списком каналов. Работает круглосуточно на NAS, компьютер можно выключать.

**Устанавливается одной вставкой настроек — копировать файлы на NAS не нужно:** контейнер сам
скачивает программу LiveRadar с GitHub при каждом запуске (и так же обновляется). Если GitHub
недоступен — запускается последняя скачанная копия.

Подходит для TerraMaster с **TOS 5, TOS 6 и TOS 7** — для моделей, в App Center которых есть
**Docker Engine** / **Docker Manager** / **Container Manager**. Если Docker для вашей модели нет —
используйте [версию без Docker](../STANDALONE.md) или [версию для роутера](../../router/README.md).

---

## 1. Создайте Telegram-бота

1. В Telegram откройте [@BotFather](https://t.me/BotFather) → `/newbot` → придумайте имя и логин бота.
2. Сохраните **токен** вида `123456789:AA...`.
3. Откройте своего бота и нажмите **Start**.

## 2. Установите Docker на NAS

**App Center** (Центр приложений) → найдите и установите:

| TOS | Что установить |
|---|---|
| TOS 7 | **Container Manager** (Docker Engine ставится вместе с ним или отдельным приложением) |
| TOS 6 / TOS 5 | **Docker Engine** и **Docker Manager** |

Если уже пользуетесь **Portainer** — можно ставить через него (см. шаг 4, вариант Б).

## 3. Создайте папку для данных

**File Manager** (Файловый менеджер) → общая папка **`docker`** (если её нет — создайте:
**Панель управления → Общие папки → Создать**, имя `docker`) → создайте в ней папку **`liveradar`**.

Итоговый путь на NAS: **`/Volume1/docker/liveradar`**.
Если общая папка `docker` на другом томе — путь будет `/Volume2/docker/liveradar` и т.д.
(том видно в **Панель управления → Общие папки**).

## 4. Создайте проект LiveRadar

### Вариант А. Через Docker Manager (TOS 6) / Container Manager (TOS 7)

1. Откройте **Docker Manager** (TOS 6) или **Container Manager** (TOS 7) → слева **«Проекты»** (Projects).
2. Нажмите **«Добавить»** / **«Add now»**.
3. Заполните:
   - **Название проекта:** `liveradar`;
   - **Путь проекта:** выберите папку `docker/liveradar` из шага 3;
   - **Файл конфигурации:** **«Создать YAML-файл»** (Create YAML File). В TOS 6, если такого пункта нет:
     сохраните [`docker-compose.yml`](docker-compose.yml) на компьютер, загрузите его через File Manager в
     `docker/liveradar` и выберите **«Локальный TNAS»** (Local TNAS).
4. Вставьте содержимое файла [`docker-compose.yml`](docker-compose.yml) из этой папки.
5. Замените `ВСТАВЬТЕ_ТОКЕН_ОТ_BOTFATHER` на свой токен (кавычки оставьте).
   Если путь из шага 3 отличается — поправьте строку `/Volume1/docker/liveradar/data:/data`.
6. **Проверить YAML** (Validate) → **Применить** (Apply). Проект скачает образ `node:22-alpine` (~50 МБ) и запустится.

### Вариант Б. Через Portainer

**Stacks → Add stack** → имя `liveradar` → **Web editor** → вставьте [`docker-compose.yml`](docker-compose.yml),
впишите токен → **Deploy the stack**.

## 5. Подключите свой чат

1. Напишите боту `/start` — он ответит: «Этот чат не подключён. Ваш chat_id: **123456789**».
2. Впишите число в настройки проекта: `TELEGRAM_CHAT_ID: "123456789"`.
   - Docker/Container Manager: **Проекты → liveradar → Редактировать** (Edit) → сохранить → **Собрать** (Build) / перезапустить;
   - Portainer: **Stacks → liveradar → Editor → Update the stack**.
3. Снова `/start` — бот покажет список команд.

## 6. Добавьте каналы

- В боте: `/add https://www.youtube.com/@ник https://www.twitch.tv/ник https://kick.com/ник`
  (или просто пришлите ссылки, или .txt-файл со ссылками);
- на веб-странице: **`http://IP-NAS:8095`** (именно **http**, не https).

Каналы Kick: если в `/list` у них «Kick: доступ закрыт» — нужен бесплатный ключ, см.
[«Kick: подключение»](../README.md#kick-подключение-ключ-api).

---

## Обновление

Перезапустите контейнер — он скачает последнюю версию LiveRadar:
Docker/Container Manager → **Контейнеры → liveradar → Перезапустить**, или Portainer → **Containers → liveradar → Restart**.

Чтобы **не обновляться автоматически**, замените в настройках `/main/` в строке `LIVERADAR_SOURCE`
на полный номер коммита: на GitHub откройте **Commits**, нажмите значок копирования у нужного коммита
и вставьте его вместо `main`, например `/79caad9…/`.

## Переход со старой установки (yt-live-monitor)

Если LiveRadar уже стоял по старой инструкции (папка `yt-live-monitor` с подпапкой `app`):

1. Остановите и удалите старый проект/стек `yt-live-monitor` (данные на диске останутся).
2. Скопируйте файл `docker/yt-live-monitor/data/state.json` в `docker/liveradar/data/` — так сохранятся
   список каналов и настройки бота (создайте папку `data`, если её нет).
3. Создайте новый проект по шагу 4 с теми же токеном, chat_id и ключом Kick.

## Если что-то не работает

| Проблема | Решение |
|---|---|
| Порт 8095 занят (`port is already allocated`) | поменяйте левое число в `"8095:8090"`, например на `"8097:8090"` |
| В логах контейнера «нет файлов программы и нет доступа к GitHub» | у NAS нет интернета или не работает DNS — проверьте **Панель управления → Сеть** |
| «Docker Engine Not Installed or Not Running» | установите/включите **Docker Engine** в App Center и перезагрузите NAS |
| Страница не открывается, «ERR_SSL_PROTOCOL_ERROR» | откройте адрес с **http://**, а не https:// |
| Бот молчит | проверьте токен; в логах контейнера будет `getUpdates: Unauthorized` при неверном токене |

Логи: Docker/Container Manager → **Контейнеры → liveradar → Журнал / Логи**, или Portainer → **Containers → liveradar → Logs**.

Команды бота, ключ Kick и все настройки описаны в [nas/README.md](../README.md).
