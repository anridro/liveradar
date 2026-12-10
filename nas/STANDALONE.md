# Сервер LiveRadar без NAS

Серверная версия (уведомления в Telegram, бот, веб-страница) — это одна небольшая программа на
**Node.js** без дополнительных библиотек. Её можно запустить не только на NAS, а на любом устройстве,
где есть Node.js 18 или новее.

## Что выбрать

| Устройство | Работает круглосуточно | Сложность | Подойдёт, если… |
|---|---|---|---|
| [Компьютер с Windows](#компьютер-с-windows) | только пока компьютер включён | ⭐ легко | компьютер и так включён почти всегда |
| [Raspberry Pi / Linux-сервер](#raspberry-pi-и-linux) | да | ⭐⭐ | есть Raspberry Pi, мини-ПК или старый ноутбук |
| [Роутер с Entware / OpenWrt](../router/README.md) | да | ⭐⭐ | роутер Keenetic, ASUS (Merlin) или на OpenWrt — лучше [лёгкая версия для роутера](../router/README.md) |
| [Android-телефон (Termux)](#android-телефон-termux) | да, если телефон на зарядке | ⭐⭐ | есть старый ненужный Android-телефон |
| [Облачный сервер (VPS)](#облачный-сервер-vps) | да | ⭐⭐ | готовы арендовать сервер или взять бесплатный |

Потребности программы: **40–70 МБ** оперативной памяти, около **1 МБ** на диске (плюс сам Node.js),
очень мало интернета.

---

## Общие шаги (для всех вариантов)

1. **Создайте бота** у [@BotFather](https://t.me/BotFather) → `/newbot` → сохраните токен вида
   `123456789:AA...`. Откройте своего бота и нажмите **Start**.
2. **Скачайте файлы:** на странице репозитория **Code → Download ZIP**, распакуйте.
   Нужна только папка **`nas/app`** — скопируйте её на устройство.
3. **Настройки:** в папке `app` скопируйте `config.example.env` в **`config.env`** и впишите
   `TELEGRAM_BOT_TOKEN=ваш_токен`. Остальное можно не трогать.
   (Скрипты `start.bat` и `start.sh` при первом запуске создают `config.env` сами.)
4. **Запустите** (как — см. раздел своего устройства).
5. **Подключите чат:** напишите боту `/start` — он ответит «Ваш chat_id: 123456789».
   Впишите его в `config.env` → `TELEGRAM_CHAT_ID=123456789` → перезапустите сервер.
6. **Добавьте каналы:** боту `/add https://www.youtube.com/@ник https://www.twitch.tv/ник kick:ник`
   или на веб-странице `http://IP-устройства:8095`.

Все настройки `config.env` описаны прямо в файле. Список каналов сохраняется в папке `app/data`.

> ⚠️ В `config.env` лежит токен бота. Не отправляйте этот файл никому и не загружайте в интернет.

---

## Компьютер с Windows

1. Установите **Node.js LTS** с сайта <https://nodejs.org> (кнопка «LTS», установщик `.msi`,
   все пункты по умолчанию).
2. Скопируйте папку `app` в постоянное место, например `C:\LiveRadar`.
3. Запустите **`start.bat`** двойным щелчком. Он создаст `config.env` и откроет его в Блокноте —
   впишите токен бота, сохраните (Ctrl+S), закройте Блокнот и снова запустите `start.bat`.
4. Если Windows спросит про брандмауэр — разрешите доступ в **частных сетях**
   (нужно, чтобы открывать веб-страницу с телефона).
5. Сделайте шаг 5 из общих шагов (chat_id): впишите его в `config.env`, закройте чёрное окно
   и снова запустите `start.bat`.
6. Веб-страница: `http://localhost:8095` (с этого компьютера) или `http://IP-компьютера:8095`.

**Пока программа работает — чёрное окно должно оставаться открытым** (его можно свернуть).
Если сервер упадёт, `start.bat` перезапустит его через 10 секунд.

**Автозапуск при включении компьютера:**
1. Нажмите **Win+R** → введите `shell:startup` → **OK** — откроется папка автозагрузки.
2. Правой кнопкой по `start.bat` → **Создать ярлык** → перенесите ярлык в папку автозагрузки.
3. Правой кнопкой по ярлыку → **Свойства** → **Окно: Свёрнутое в значок** → **OK**.

Учтите: в режиме сна компьютер ничего не проверяет. Если нужны уведомления круглосуточно —
выключите сон (**Параметры → Система → Питание**) или выберите другое устройство.

---

## Raspberry Pi и Linux

Подходит Raspberry Pi 3/4/5, мини-ПК, старый ноутбук с Linux, любой Linux-сервер.

### Вариант 1. Через Docker (если Docker уже стоит)

Используйте [`docker-compose.yml`](docker-compose.yml) из этой папки, заменив пути
`/Volume1/docker/liveradar/...` на свои, например `/home/pi/liveradar/app` и
`/home/pi/liveradar/data`. Запуск: `docker compose up -d`.

### Вариант 2. Без Docker

```sh
# 1. Node.js (проверьте, что версия 18 или новее)
sudo apt update && sudo apt install -y nodejs
node -v

# 2. Файлы: скопируйте папку app, например, в /opt/liveradar
sudo mkdir -p /opt/liveradar && sudo cp -r app/* /opt/liveradar/
sudo chown -R $USER /opt/liveradar

# 3. Настройки
cd /opt/liveradar
cp config.example.env config.env
nano config.env          # впишите токен, Ctrl+O, Enter, Ctrl+X

# 4. Проверочный запуск (Ctrl+C — остановить)
node server.js
```

Если `node -v` показывает версию ниже 18 — поставьте свежую версию по инструкции
<https://github.com/nodesource/distributions>.

**Автозапуск (systemd):** создайте файл `/etc/systemd/system/liveradar.service`:

```ini
[Unit]
Description=LiveRadar (YouTube, Twitch, Kick)
After=network-online.target
Wants=network-online.target

[Service]
WorkingDirectory=/opt/liveradar
ExecStart=/usr/bin/node server.js
Restart=always
RestartSec=10
User=pi

[Install]
WantedBy=multi-user.target
```

(`User=pi` замените на своего пользователя, путь к node проверьте командой `which node`.)

```sh
sudo systemctl daemon-reload
sudo systemctl enable --now liveradar
journalctl -u liveradar -f      # логи
```

---

## Роутер

> 💡 **Для роутера есть отдельная лёгкая версия** — shell-скрипт на `curl` и `jq`, без Node.js,
> работает даже на слабых роутерах и ставится одной командой: [router/README.md](../router/README.md).
> Ниже — запуск полной версии на Node.js (с веб-страницей) для мощных роутеров.

### Подойдёт ли ваш роутер

| Требование | Почему |
|---|---|
| Прошивка с **Entware** или **OpenWrt** | на обычной прошивке свои программы не запустить |
| Процессор **ARM** (лучше 64-битный — aarch64) | для MIPS Node.js обычно нет или он слишком тяжёлый |
| Оперативная память **от 256 МБ** (лучше 512 МБ) | Node.js + сервер занимают 60–100 МБ |
| **USB-флешка** (от 1 ГБ) | Node.js не помещается во встроенную память; к тому же флешку не жалко изнашивать записью |

Проверьте характеристики своей модели: **процессор** (ARM / aarch64, не MIPS), **оперативную память**
и **наличие USB-порта**. Их обычно можно найти на странице модели у производителя, а для OpenWrt — в
таблице устройств на сайте openwrt.org. Среди одной линейки бывают модели и на ARM, и на MIPS,
поэтому смотрите именно свою ревизию.

> Если Node.js на роутер не ставится — значит, роутер слишком слабый для этой программы.
> Используйте компьютер, Raspberry Pi или телефон.

### Keenetic

1. В веб-интерфейсе: **Общие настройки → Изменить набор компонентов** → установите
   **«Поддержка открытых пакетов» (OPKG)** и **«Сервер SSH»**.
2. Установите Entware на USB-флешку по официальной инструкции Keenetic
   (поиск на help.keenetic.com: «Установка системы пакетов Entware»).
3. Подключитесь по SSH к Entware (обычно порт **222**, логин `root`) — программой PuTTY
   или командой `ssh root@192.168.1.1 -p 222`.
4. Установите Node.js и проверьте версию (нужна 18+):
   ```sh
   opkg update
   opkg install node
   node -v
   ```
5. Скопируйте файлы папки `app` в `/opt/liveradar` (программой WinSCP по SFTP, порт 222)
   и создайте настройки:
   ```sh
   cd /opt/liveradar
   cp config.example.env config.env
   vi config.env            # или: opkg install nano && nano config.env
   node server.js           # проверочный запуск, Ctrl+C — остановить
   ```
6. **Автозапуск:** создайте файл `/opt/etc/init.d/S99liveradar`:
   ```sh
   #!/bin/sh
   ENABLED=yes
   PROCS=node
   ARGS="/opt/liveradar/server.js"
   PREARGS=""
   DESC="LiveRadar"
   PATH=/opt/sbin:/opt/bin:/opt/usr/sbin:/opt/usr/bin:/usr/sbin:/usr/bin:/sbin:/bin
   export NODE_OPTIONS="--max-old-space-size=96"

   . /opt/etc/init.d/rc.func
   ```
   и включите его:
   ```sh
   chmod +x /opt/etc/init.d/S99liveradar
   /opt/etc/init.d/S99liveradar start
   ```

Веб-страница: `http://192.168.1.1:8095` (адрес роутера). Если порт занят — поменяйте `PORT` в `config.env`.

### ASUS (Asuswrt-Merlin)

1. Установите прошивку **Asuswrt-Merlin**, вставьте USB-флешку.
2. По SSH запустите `amtm` → установите **Entware**.
3. Дальше — как для Keenetic, начиная с шага 4 (`opkg install node`, папка `/opt/liveradar`,
   скрипт `/opt/etc/init.d/S99liveradar`).

### OpenWrt

1. Подключите USB-флешку и смонтируйте её (например, в `/mnt/usb`) — LuCI → **Система → Точки монтирования**.
2. По SSH установите Node.js:
   ```sh
   opkg update && opkg install node        # OpenWrt 23.x и старше
   # apk update && apk add node            # OpenWrt 24.10+/25.x с менеджером apk
   node -v
   ```
   Если пакета `node` нет для вашего процессора — роутер не подходит.
3. Скопируйте файлы `app` в `/mnt/usb/liveradar`, создайте `config.env` и допишите в него
   `DATA_DIR=/mnt/usb/liveradar/data` (чтобы данные писались на флешку, а не во встроенную память).
4. **Автозапуск:** файл `/etc/init.d/liveradar`:
   ```sh
   #!/bin/sh /etc/rc.common
   START=99
   USE_PROCD=1

   start_service() {
     procd_open_instance
     procd_set_param command /usr/bin/node /mnt/usb/liveradar/server.js
     procd_set_param env NODE_OPTIONS=--max-old-space-size=96
     procd_set_param respawn
     procd_set_param stdout 1
     procd_set_param stderr 1
     procd_close_instance
   }
   ```
   ```sh
   chmod +x /etc/init.d/liveradar
   /etc/init.d/liveradar enable
   /etc/init.d/liveradar start
   logread -f | grep node        # логи
   ```

---

## Android-телефон (Termux)

> Нужны просто уведомления и виджет на **своём** телефоне? Проще поставить готовое
> [приложение LiveRadar для Android](../android/README.md) — Termux и сервер для этого не нужны.

Старый Android-телефон, постоянно стоящий на зарядке, — бесплатный круглосуточный сервер.

1. Установите **Termux** из **F-Droid** (<https://f-droid.org/packages/com.termux/>).
   Версия из Google Play устарела и не подходит.
2. В Termux:
   ```sh
   pkg update && pkg install nodejs
   termux-setup-storage            # разрешите доступ к файлам
   ```
3. Скопируйте папку `app` в память телефона, в папку **Download**, затем:
   ```sh
   cp -r ~/storage/downloads/app ~/liveradar
   cd ~/liveradar
   sh start.sh                     # создаст config.env
   nano config.env                 # впишите токен; Ctrl+O, Enter, Ctrl+X
   termux-wake-lock                # не давать телефону засыпать
   sh start.sh                     # запуск
   ```
4. В настройках Android отключите **оптимизацию батареи** для Termux
   (**Настройки → Приложения → Termux → Батарея → Без ограничений**), иначе система его усыпит.
5. **Автозапуск после перезагрузки:** установите **Termux:Boot** из F-Droid, откройте его один раз,
   затем в Termux:
   ```sh
   mkdir -p ~/.termux/boot
   printf '#!/data/data/com.termux/files/usr/bin/sh\ntermux-wake-lock\ncd ~/liveradar && sh start.sh\n' > ~/.termux/boot/liveradar
   chmod +x ~/.termux/boot/liveradar
   ```

Веб-страница на самом телефоне: `http://localhost:8095`.

---

## Облачный сервер (VPS)

Подойдёт любой самый дешёвый Linux-сервер (1 ядро, 512 МБ–1 ГБ памяти) или бесплатный,
например Oracle Cloud «Always Free». Установка — как в разделе [Raspberry Pi и Linux](#raspberry-pi-и-linux).

Особенности серверов в дата-центрах:
- **Kick** почти наверняка будет закрыт — сразу подключите ключ Kick
  (README.md → «Kick: подключение (ключ API)»);
- **YouTube** с адресов дата-центров чаще показывает проверки «вы не робот» — если у каналов
  YouTube появится ошибка «нет ytInitialData», увеличьте интервал проверки;
- обязательно задайте **`WEB_PASSWORD`**: веб-страница будет доступна из интернета.

---

## Если что-то не работает

| Сообщение | Что делать |
|---|---|
| `Нужен Node.js 18 или новее` | обновите Node.js (`node -v` покажет текущую версию) |
| `Порт 8095 занят другой программой` | поменяйте `PORT` в `config.env`, например на `8097` |
| `TELEGRAM_BOT_TOKEN не задан` | токен не вписан в `config.env` или файл назван иначе (должно быть ровно `config.env`, рядом с `server.js`; в Windows проверьте, что он не называется `config.env.txt`) |
| `getUpdates: Unauthorized` | неверный токен — скопируйте заново из @BotFather |
| `fetch failed` у всех каналов | у устройства нет интернета или не работает DNS |
| Бот отвечает «Этот чат не подключён» | впишите присланный chat_id в `TELEGRAM_CHAT_ID` и перезапустите |

Подробнее о командах бота, ключе Kick и настройках — в [README.md](README.md).
