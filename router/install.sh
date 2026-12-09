#!/bin/sh
# Установщик Live Monitor для роутера (Entware: Keenetic, ASUS Merlin, Padavan… / OpenWrt).
# Запуск на роутере по SSH:
#   curl -fsSL https://raw.githubusercontent.com/anridro/youtube-live-monitor/main/router/install.sh | sh
# или, если файлы уже скопированы на роутер:  sh install.sh

set -e
REPO_RAW="https://raw.githubusercontent.com/anridro/youtube-live-monitor/main/router"
SRC_DIR=$(cd "$(dirname "$0")" 2>/dev/null && pwd || echo .)

say() { printf '\n\033[1m%s\033[0m\n' "$*"; }
die() { printf '\n\033[31mОшибка: %s\033[0m\n' "$*" >&2; exit 1; }

# ---------- Определяем систему ----------
if [ -x /opt/bin/opkg ] && [ -d /opt/etc/init.d ]; then
  SYSTEM=entware; PKG="/opt/bin/opkg"; DIR=${DIR:-/opt/live-monitor}
elif [ -f /etc/openwrt_release ]; then
  SYSTEM=openwrt
  if command -v apk >/dev/null 2>&1; then PKG=apk; else PKG=opkg; fi
  DIR=${DIR:-/root/live-monitor}
else
  die "не найден Entware (/opt) или OpenWrt. Сначала установите Entware — см. router/README.md"
fi
say "Система: $SYSTEM, папка установки: $DIR"

# ---------- Пакеты ----------
need_pkgs=""
command -v curl >/dev/null 2>&1 || need_pkgs="$need_pkgs curl"
command -v jq   >/dev/null 2>&1 || need_pkgs="$need_pkgs jq"
if [ "$SYSTEM" = openwrt ] && ! curl -sI https://api.telegram.org >/dev/null 2>&1; then
  need_pkgs="$need_pkgs ca-bundle"
fi
if [ -n "$need_pkgs" ]; then
  say "Устанавливаю:$need_pkgs"
  if [ "$PKG" = apk ]; then apk update && apk add $need_pkgs
  else $PKG update && $PKG install $need_pkgs; fi
fi
command -v curl >/dev/null 2>&1 || die "curl не установился"
command -v jq   >/dev/null 2>&1 || die "jq не установился"
curl -sI --max-time 15 https://api.telegram.org >/dev/null 2>&1 || die "нет HTTPS-доступа к api.telegram.org (проверьте интернет/сертификаты: установите пакет ca-certificates или ca-bundle)"

# ---------- Файлы ----------
mkdir -p "$DIR"
if [ -f "$SRC_DIR/live-monitor.sh" ] && [ "$SRC_DIR" != "$DIR" ]; then
  cp "$SRC_DIR/live-monitor.sh" "$DIR/"
  [ -f "$SRC_DIR/config.example.env" ] && cp "$SRC_DIR/config.example.env" "$DIR/"
elif [ ! -f "$DIR/live-monitor.sh" ] || [ "$UPDATE" = 1 ]; then
  say "Скачиваю скрипт с GitHub"
  curl -fsSL "$REPO_RAW/live-monitor.sh" -o "$DIR/live-monitor.sh" || die "не удалось скачать live-monitor.sh"
  curl -fsSL "$REPO_RAW/config.example.env" -o "$DIR/config.example.env" || true
fi
chmod +x "$DIR/live-monitor.sh"

if [ ! -f "$DIR/config.env" ]; then
  if [ -f "$DIR/config.example.env" ]; then cp "$DIR/config.example.env" "$DIR/config.env"; else : > "$DIR/config.env"; fi
  chmod 600 "$DIR/config.env"
  printf 'Введите токен бота от @BotFather (можно оставить пустым и вписать позже): '
  { read -r token < /dev/tty; } 2>/dev/null || token=""
  if [ -n "$token" ]; then
    sed -i "s|^TELEGRAM_BOT_TOKEN=.*|TELEGRAM_BOT_TOKEN=$token|" "$DIR/config.env"
    grep -q '^TELEGRAM_BOT_TOKEN=' "$DIR/config.env" || echo "TELEGRAM_BOT_TOKEN=$token" >> "$DIR/config.env"
  fi
fi

# ---------- Автозапуск ----------
if [ "$SYSTEM" = entware ]; then
  INIT=/opt/etc/init.d/S99livemonitor
  cat > "$INIT" <<EOF
#!/bin/sh
# Live Monitor — автозапуск (Entware)
PATH=/opt/sbin:/opt/bin:/opt/usr/sbin:/opt/usr/bin:/usr/sbin:/usr/bin:/sbin:/bin

PIDFILE=/tmp/live-monitor.pid
running() { [ -f "\$PIDFILE" ] && kill -0 "\$(cat "\$PIDFILE")" 2>/dev/null; }

case "\$1" in
  start)
    if running; then echo "Уже запущен"; exit 0; fi
    LOG_FILE=/tmp/live-monitor.log sh "$DIR/live-monitor.sh" run >> /tmp/live-monitor.err 2>&1 &
    echo \$! > "\$PIDFILE"
    echo "Live Monitor запущен (лог: /tmp/live-monitor.log)" ;;
  stop)
    if running; then kill "\$(cat "\$PIDFILE")"; rm -f "\$PIDFILE"; echo "Остановлен"; else echo "Не был запущен"; fi ;;
  restart)
    "\$0" stop; sleep 1; "\$0" start ;;
  status|check)
    running && echo "Работает" || echo "Не запущен" ;;
  *) echo "Использование: \$0 {start|stop|restart|status}" ;;
esac
EOF
  chmod +x "$INIT"
  "$INIT" restart >/dev/null 2>&1 || "$INIT" start
else
  INIT=/etc/init.d/livemonitor
  cat > "$INIT" <<EOF
#!/bin/sh /etc/rc.common
# Live Monitor — автозапуск (OpenWrt, procd)
START=99
USE_PROCD=1

start_service() {
  procd_open_instance
  procd_set_param command /bin/sh $DIR/live-monitor.sh run
  procd_set_param respawn 3600 10 0
  procd_set_param stdout 1
  procd_set_param stderr 1
  procd_close_instance
}
EOF
  chmod +x "$INIT"
  "$INIT" enable
  "$INIT" restart
fi

say "Готово!"
cat <<EOF
Папка:      $DIR
Настройки:  $DIR/config.env   (редактировать: vi $DIR/config.env)
Управление: $INIT start | stop | restart

Дальше:
1. Напишите своему боту /start — он пришлёт ваш chat_id.
2. Впишите его в config.env: TELEGRAM_CHAT_ID=123456789
3. Перезапустите: $INIT restart
4. Добавьте каналы боту: /add https://www.youtube.com/@ник https://www.twitch.tv/ник kick:ник
EOF
[ "$SYSTEM" = entware ] && echo "Лог: tail -f /tmp/live-monitor.log" || echo "Лог: logread -f | grep live-monitor"
