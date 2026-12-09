#!/bin/sh
# Live Monitor — запуск на Linux, Raspberry Pi, роутере (Entware/OpenWrt), Android (Termux).
cd "$(dirname "$0")" || exit 1

if ! command -v node >/dev/null 2>&1; then
  echo "Node.js не найден. Установите Node.js 18+ (см. STANDALONE.md)." >&2
  exit 1
fi

if [ ! -f config.env ]; then
  cp config.example.env config.env
  echo "Создан config.env — впишите TELEGRAM_BOT_TOKEN и запустите снова:"
  echo "  nano $(pwd)/config.env"
  exit 0
fi

# Перезапуск при падении. Для автозапуска через systemd/procd/init.d
# запускайте не этот скрипт, а "node server.js" напрямую (см. STANDALONE.md).
while true; do
  node server.js
  echo "Сервер остановился, перезапуск через 10 секунд (Ctrl+C — выход)..."
  sleep 10
done
