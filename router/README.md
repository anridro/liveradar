# LiveRadar для роутера

Лёгкая версия монитора эфиров **YouTube, Twitch и Kick** специально для роутеров.
Это один shell-скрипт: ему не нужен ни Node.js, ни Docker — только `curl` и `jq`.
Работает даже на слабых роутерах (в том числе с процессорами MIPS), занимает **несколько мегабайт** памяти.

| | Версия для роутера | Серверная версия ([`nas/`](../nas/)) |
|---|---|---|
| Что нужно | `sh` + `curl` + `jq` (~1–2 МБ) | Node.js 18+ (50–100 МБ) |
| Память | 2–5 МБ | 40–70 МБ |
| Уведомления в Telegram о начале и конце эфира | ✅ | ✅ |
| Превью, игра, зрители, время начала | ✅ | ✅ |
| Команды бота `/live` `/list` `/add` `/del` `/check` `/interval` `/export`, импорт .txt | ✅ | ✅ |
| Веб-страница со списком каналов | ❌ (только бот) | ✅ |
| Ключ Kick (официальный API) | ✅ | ✅ |

Список каналов совместим: файл из `/export` бота или из «Экспорт» расширения можно прислать боту на роутере.

---

## Подойдёт ли ваш роутер

Нужна прошивка, на которую можно ставить свои программы:

| Роутер | Что установить |
|---|---|
| **Keenetic** (с USB-портом) | компоненты «Поддержка открытых пакетов (OPKG)» + Entware на USB-флешку |
| **ASUS** | прошивка **Asuswrt-Merlin** + Entware (через `amtm`), USB-флешка |
| **Роутеры на OpenWrt** (Xiaomi, TP-Link, GL.iNet, Cudy и др.) | ничего дополнительно — всё ставится из пакетов OpenWrt |
| **Padavan, FreshTomato, DD-WRT** | Entware на USB-флешку |

На стандартной прошивке TP-Link, Tenda, D-Link, провайдерских роутерах и т.п. свои программы
не запустить — нужна альтернативная прошивка (обычно OpenWrt).

Требования: **8 МБ** свободной оперативной памяти и **1–2 МБ** места (для `curl` и `jq`,
если их ещё нет). Роутер должен иметь доступ в интернет и правильное время (обычно синхронизируется само).

---

## Установка

### 1. Создайте Telegram-бота

1. В Telegram откройте [@BotFather](https://t.me/BotFather) → `/newbot` → придумайте имя → получите **токен**
   вида `123456789:AA...`.
2. Откройте своего бота и нажмите **Start**.

### 2. Подготовьте роутер

<details>
<summary><b>Keenetic</b></summary>

1. Веб-интерфейс роутера → **Общие настройки** → **Изменить набор компонентов** → отметьте
   **«Поддержка открытых пакетов»** и **«Сервер SSH»** → установите обновление.
2. Отформатируйте USB-флешку в EXT4 (или используйте готовую), подключите к роутеру.
3. Установите Entware по официальной инструкции Keenetic: на help.keenetic.com найдите
   «Установка системы пакетов репозитория Entware на USB-накопитель».
4. Подключитесь к Entware по SSH: `ssh root@192.168.1.1 -p 222` (Windows: программа PuTTY,
   адрес роутера, порт **222**). Пароль по умолчанию — `keenetic` (смените командой `passwd`).

</details>

<details>
<summary><b>ASUS (Asuswrt-Merlin)</b></summary>

1. Установите прошивку Asuswrt-Merlin для своей модели, включите SSH:
   **Администрирование → Система → Enable SSH**.
2. Вставьте USB-флешку, подключитесь по SSH (`ssh admin@192.168.1.1`), запустите `amtm` →
   установите **Entware**.

</details>

<details>
<summary><b>OpenWrt</b></summary>

1. Подключитесь по SSH: `ssh root@192.168.1.1` (Windows: PuTTY).
2. Больше ничего готовить не нужно — установщик сам поставит `curl`, `jq` и сертификаты.

</details>

### 3. Запустите установщик

Подключитесь к роутеру по SSH и выполните одну команду:

```sh
curl -fsSL https://raw.githubusercontent.com/anridro/liveradar/main/router/install.sh | sh
```

Если на роутере ещё нет `curl`, сначала установите его: `opkg update && opkg install curl`
(на новых OpenWrt: `apk update && apk add curl`).

Установщик:
- поставит недостающие `curl` и `jq`;
- скопирует скрипт в `/opt/liveradar` (Entware) или `/root/liveradar` (OpenWrt);
- спросит **токен бота** — вставьте его (в PuTTY — правой кнопкой мыши) и нажмите Enter;
- настроит **автозапуск** при включении роутера и сразу запустит монитор.

<details>
<summary>Установка без доступа роутера к GitHub (файлы вручную)</summary>

1. Скачайте папку `router` из репозитория (Code → Download ZIP).
2. Скопируйте файлы `liveradar.sh`, `install.sh`, `config.example.env` на роутер, например
   в `/opt/tmp/lm` — программой **WinSCP** (протокол SCP/SFTP, порт как у SSH).
3. На роутере: `sh /opt/tmp/lm/install.sh`

</details>

### 4. Подключите свой чат

1. Напишите боту `/start` — он ответит: «Этот чат не подключён. Ваш chat_id: **123456789**».
2. Впишите номер в настройки:
   ```sh
   vi /opt/liveradar/config.env        # OpenWrt: /root/liveradar/config.env
   ```
   Строка: `TELEGRAM_CHAT_ID=123456789`. (В `vi`: `i` — режим правки, затем `Esc`, `:wq`, Enter — сохранить.
   Если привычнее — установите `nano`: `opkg install nano`.)
3. Перезапустите:
   ```sh
   /opt/etc/init.d/S99liveradar restart   # Entware
   /etc/init.d/liveradar restart          # OpenWrt
   ```
4. Напишите боту `/start` ещё раз — придёт список команд.

### 5. Добавьте каналы

Боту:
```
/add https://www.youtube.com/@ник https://www.twitch.tv/ник https://kick.com/ник
```
Можно просто прислать ссылки без команды или **.txt-файл** со ссылками (например, экспорт из расширения).

Форматы: YouTube — `@ник`, `youtube.com/@ник`, `/channel/UC…`, `/c/…`, `/user/…`;
Twitch — `twitch.tv/ник` или `twitch:ник`; Kick — `kick.com/ник` или `kick:ник`.

---

## Команды бота

| Команда | Что делает |
|---|---|
| `/live` | кто сейчас в эфире: таймер, зрители, игра |
| `/list` | все каналы с номерами и статусом |
| `/add ссылки…` | добавить каналы |
| `/del 3` | удалить канал по номеру из `/list` |
| `/check` | проверить прямо сейчас |
| `/interval 3` | интервал проверки, минут (1–60) |
| `/export` | список каналов файлом .txt |
| `/board` | перевыложить табло «Сейчас в эфире» внизу чата |
| .txt-файл | добавить каналы из файла |

### Табло «Сейчас в эфире»

Когда в эфире 2 канала и больше, бот присылает и закрепляет сообщение «📡 Сейчас в эфире» и обновляет
его после каждой проверки: эфиры по убыванию зрителей, таймеры, игры, ссылки. Когда эфиров меньше двух —
табло исчезает. Настройки в `config.env`: `LIVE_BOARD_MIN` (по умолчанию 2, `0` — выключить)
и `LIVE_BOARD_PIN` (`true` / `false`).

## Управление на роутере (по SSH)

```sh
# Entware (Keenetic, ASUS Merlin и др.)
/opt/etc/init.d/S99liveradar start|stop|restart|status
tail -f /tmp/liveradar.log                  # лог

# OpenWrt
/etc/init.d/liveradar start|stop|restart
logread -f | grep liveradar                 # лог

# Команды скрипта (путь: /opt/liveradar или /root/liveradar)
sh /opt/liveradar/liveradar.sh list            # список каналов
sh /opt/liveradar/liveradar.sh check           # проверить сейчас и показать результат
sh /opt/liveradar/liveradar.sh add @ник kick:ник
sh /opt/liveradar/liveradar.sh del 3
sh /opt/liveradar/liveradar.sh import /opt/tmp/channels.txt
sh /opt/liveradar/liveradar.sh test            # тестовое сообщение в Telegram
```

## Kick

Kick защищён Cloudflare. С роутера запросы через `curl` часто проходят без ключа — сначала просто
добавьте канал и посмотрите `/list`. Если у канала Kick ошибка «доступ закрыт», подключите бесплатный
ключ официального API по инструкции в [nas/README.md → «Kick: подключение»](../nas/README.md#kick-подключение-ключ-api)
и впишите `KICK_CLIENT_ID` и `KICK_CLIENT_SECRET` в `config.env`, затем перезапустите.

## Обновление

```sh
UPDATE=1 sh -c "$(curl -fsSL https://raw.githubusercontent.com/anridro/liveradar/main/router/install.sh)"
```

Настройки (`config.env`) и список каналов (`data/`) при обновлении сохраняются.

## Удаление

```sh
# Entware
/opt/etc/init.d/S99liveradar stop && rm -f /opt/etc/init.d/S99liveradar && rm -rf /opt/liveradar
# OpenWrt
/etc/init.d/liveradar stop; /etc/init.d/liveradar disable; rm -f /etc/init.d/liveradar; rm -rf /root/liveradar
```

## Если что-то не работает

| Проблема | Что делать |
|---|---|
| `Не найден 'jq'` / `'curl'` | `opkg update && opkg install curl jq` (OpenWrt 24+: `apk add curl jq`) |
| `нет HTTPS-доступа к api.telegram.org` | установите сертификаты: `opkg install ca-certificates` (Entware) или `ca-bundle` (OpenWrt); проверьте интернет и время на роутере (`date`) |
| Бот не отвечает | проверьте токен в `config.env`, статус (`… status`) и лог |
| «Этот чат не подключён» | впишите присланный chat_id в `TELEGRAM_CHAT_ID` и перезапустите |
| Время эфира или «начало в …» неверное | на роутере неправильный часовой пояс — настройте его в веб-интерфейсе роутера |
| У канала YouTube «страница YouTube не распознана» | YouTube показал проверку «не робот»; обычно проходит само, иначе увеличьте `/interval` |
| На OpenWrt мало места | укажите `DATA_DIR` на USB-флешке; сам скрипт занимает ~25 КБ |

## Как это работает

- **YouTube** — открывается страница `youtube.com/@канал/live`: если канал в эфире, YouTube отдаёт
  страницу трансляции с отметкой `"isLiveNow":true`, из неё берутся название, время начала и зрители.
- **Twitch** — запрос GraphQL, как на сайте twitch.tv (без ключей).
- **Kick** — `kick.com/api/v2/channels/<ник>` или официальный API с ключом.
- Уведомление приходит один раз на каждую трансляцию; ошибка сети не вызывает ложных
  «эфир завершён».
- Список каналов — `data/channels.txt` (по одной ссылке в строке), состояние — `data/state/`.
