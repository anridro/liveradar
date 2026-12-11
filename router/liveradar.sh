#!/bin/sh
# LiveRadar — версия для роутера (Entware / OpenWrt).
# Следит за эфирами YouTube, Twitch и Kick и шлёт уведомления в Telegram.
# Нужно: sh (busybox), curl с HTTPS, jq. Памяти — несколько МБ.
#
# Использование:
#   liveradar.sh run            — основной режим (проверки + бот), для автозапуска
#   liveradar.sh check          — проверить все каналы один раз
#   liveradar.sh add ССЫЛКИ…    — добавить каналы
#   liveradar.sh del НОМЕР      — удалить канал по номеру из list
#   liveradar.sh list           — список каналов
#   liveradar.sh import ФАЙЛ    — добавить каналы из .txt
#   liveradar.sh export         — вывести список (можно сохранить: > channels.txt)
#   liveradar.sh test           — отправить тестовое сообщение в Telegram

VERSION="2.0.0"
set -f   # не раскрывать * и ? в ссылках
US=$(printf '\037')   # разделитель полей (табуляция не годится: пустые поля склеиваются)
BOM=$(printf '\357\273\277')
SELF_DIR=$(cd "$(dirname "$0")" && pwd)

# ---------- Настройки ----------
CONFIG_FILE=${CONFIG_FILE:-"$SELF_DIR/config.env"}
# shellcheck disable=SC1090
[ -f "$CONFIG_FILE" ] && . "$CONFIG_FILE"

TELEGRAM_BOT_TOKEN=${TELEGRAM_BOT_TOKEN:-}
TELEGRAM_CHAT_ID=${TELEGRAM_CHAT_ID:-}
POLL_MINUTES=${POLL_MINUTES:-5}
NOTIFY_END=${NOTIFY_END:-true}
KICK_CLIENT_ID=${KICK_CLIENT_ID:-}
KICK_CLIENT_SECRET=${KICK_CLIENT_SECRET:-}
LIVE_BOARD_MIN=${LIVE_BOARD_MIN:-2}      # табло «Сейчас в эфире» при N+ эфирах (0 — выключено)
LIVE_BOARD_PIN=${LIVE_BOARD_PIN:-true}   # закреплять табло в чате
DATA_DIR=${DATA_DIR:-"$SELF_DIR/data"}
TMP_DIR=${TMP_DIR:-/tmp/liveradar}
CURL_TIMEOUT=${CURL_TIMEOUT:-25}

CHANNELS="$DATA_DIR/channels.txt"
STATE="$DATA_DIR/state"
UA='Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Safari/537.36'
TWITCH_CLIENT_ID='kimne78kx3ncx6brgo4mv6wki5h1ko'
TG="https://api.telegram.org/bot$TELEGRAM_BOT_TOKEN"

mkdir -p "$DATA_DIR" "$STATE" "$TMP_DIR" || exit 1
touch "$CHANNELS"
[ -f "$DATA_DIR/poll_minutes" ] && POLL_MINUTES=$(cat "$DATA_DIR/poll_minutes")

LOG_FILE=${LOG_FILE:-}        # если задан — писать лог в файл (не больше ~200 КБ)
log() {
  line="$(date '+%Y-%m-%d %H:%M:%S') $*"
  if [ -n "$LOG_FILE" ]; then
    echo "$line" >> "$LOG_FILE"
    if [ "$(wc -c < "$LOG_FILE" 2>/dev/null || echo 0)" -gt 204800 ]; then
      tail -n 300 "$LOG_FILE" > "$LOG_FILE.tmp" && mv "$LOG_FILE.tmp" "$LOG_FILE"
    fi
  else
    echo "$line"
  fi
}

need() {
  for c in curl jq; do
    command -v "$c" >/dev/null 2>&1 || { echo "Не найден '$c'. Установите: opkg install $c" >&2; exit 1; }
  done
}

# ---------- Вспомогательное ----------
html_esc() { sed 's/&/\&amp;/g; s/</\&lt;/g; s/>/\&gt;/g'; }
html_unesc() { sed 's/&amp;/\&/g; s/&quot;/"/g; s/&#39;/'"'"'/g; s/&lt;/</g; s/&gt;/>/g'; }
one_line() { tr '\t\r\n' '   '; }
hash() { printf '%s' "$1" | cksum | cut -d' ' -f1; }

fmt_dur() { # секунды → H:MM:SS / M:SS
  s=${1:-0}; case "$s" in ''|*[!0-9-]*) s=0 ;; esac; [ "$s" -lt 0 ] && s=0
  h=$((s / 3600)); m=$((s % 3600 / 60)); sec=$((s % 60))
  if [ "$h" -gt 0 ]; then printf '%d:%02d:%02d' "$h" "$m" "$sec"; else printf '%d:%02d' "$m" "$sec"; fi
}

to_epoch() { # ISO 8601 / "YYYY-MM-DD HH:MM:SS" (UTC) → секунды
  [ -z "$1" ] && return
  t=$(printf '%s' "$1" | sed 's/T/ /; s/\.[0-9]*//; s/Z$//; s/[+-][0-9][0-9]:\{0,1\}[0-9][0-9]$//')
  off=$(printf '%s' "$1" | sed -n 's/.*\([+-]\)\([0-9][0-9]\):\{0,1\}\([0-9][0-9]\)$/\1\2\3/p')
  e=$(date -u -d "$t" +%s 2>/dev/null) || return
  if [ -n "$off" ]; then
    sign=$(printf '%s' "$off" | cut -c1); hh=$(printf '%s' "$off" | cut -c2-3); mm=$(printf '%s' "$off" | cut -c4-5)
    d=$(( (${hh#0} * 3600) + (${mm#0} * 60) ))
    if [ "$sign" = "+" ]; then e=$((e - d)); else e=$((e + d)); fi
  fi
  echo "$e"
}

hm() { date -d "@$1" '+%H:%M' 2>/dev/null; }

uri_enc() { jq -rn --arg s "$1" '$s|@uri'; }

# ---------- Разбор ссылок ----------
# Выводит "платформа ссылка" или ничего, если не распознано.
normalize() {
  s=$(printf '%s' "$1" | sed 's/^[[:space:]]*//; s/[[:space:]]*$//')
  [ -z "$s" ] && return 1
  case "$s" in
    twitch:*|tw:*|Twitch:*|TW:*)
      n=$(printf '%s' "$s" | sed 's/^[^:]*://; s/^@//' | tr 'A-Z' 'a-z')
      printf '%s' "$n" | grep -Eq '^[a-z0-9_]{2,25}$' && { echo "twitch https://www.twitch.tv/$n"; return 0; } ;;
    kick:*|Kick:*)
      n=$(printf '%s' "$s" | sed 's/^[^:]*://; s/^@//' | tr 'A-Z' 'a-z')
      printf '%s' "$n" | grep -Eq '^[a-z0-9_-]{2,40}$' && { echo "kick https://kick.com/$n"; return 0; } ;;
    *twitch.tv/*)
      n=$(printf '%s' "$s" | sed 's#.*twitch\.tv/##; s#[/?\#].*##' | tr 'A-Z' 'a-z')
      case "$n" in directory|videos|settings|search|p|downloads|jobs|subscriptions|inventory|wallet|drops|'') return 1 ;; esac
      printf '%s' "$n" | grep -Eq '^[a-z0-9_]{2,25}$' && { echo "twitch https://www.twitch.tv/$n"; return 0; } ;;
    *kick.com/*)
      n=$(printf '%s' "$s" | sed 's#.*kick\.com/##; s#[/?\#].*##' | tr 'A-Z' 'a-z')
      case "$n" in categories|category|browse|following|search|settings|dashboard|video|videos|clips|'') return 1 ;; esac
      printf '%s' "$n" | grep -Eq '^[a-z0-9_-]{2,40}$' && { echo "kick https://kick.com/$n"; return 0; } ;;
    *youtube.com/*)
      p=$(printf '%s' "$s" | sed 's#.*youtube\.com##; s#[?\#].*##')
      case "$p" in
        /@*)        n=$(printf '%s' "$p" | sed 's#^/@##; s#/.*##'); echo "youtube https://www.youtube.com/@$n"; return 0 ;;
        /channel/UC*) n=$(printf '%s' "$p" | sed 's#^/channel/##; s#/.*##'); echo "youtube https://www.youtube.com/channel/$n"; return 0 ;;
        /c/*|/user/*) n=$(printf '%s' "$p" | cut -d/ -f2-3); echo "youtube https://www.youtube.com/$n"; return 0 ;;
      esac ;;
    UC??????????????????????)
      echo "youtube https://www.youtube.com/channel/$s"; return 0 ;;
    *://*|*/*) return 1 ;;
    *)
      n=${s#@}
      printf '%s' "$n" | grep -q '[[:space:]]' && return 1
      echo "youtube https://www.youtube.com/@$n"; return 0 ;;
  esac
  return 1
}

# Добавляет каналы из аргументов/строк. Печатает итог.
add_channels() {
  added=0; dup=0; bad=0; badlist=""
  for item in "$@"; do
    r=$(normalize "$item") || { bad=$((bad + 1)); badlist="$badlist $item"; continue; }
    url=${r#* }
    if grep -qixF "$url" "$CHANNELS"; then dup=$((dup + 1)); else echo "$url" >> "$CHANNELS"; added=$((added + 1)); fi
  done
  echo "Добавлено: $added"
  [ "$dup" -gt 0 ] && echo "Уже были: $dup"
  [ "$bad" -gt 0 ] && echo "Не распознано: $bad —$badlist"
  return 0
}

split_items() { # текст → по одному элементу в строке (пробелы, запятые, переводы строк; # — комментарий)
  sed 's/[[:space:]]#.*$//; s/^#.*$//' | tr ',;\t\r' '    ' | tr ' ' '\n' | sed '/^$/d'
}

platform_of() {
  case "$1" in
    *twitch.tv/*) echo twitch ;;
    *kick.com/*) echo kick ;;
    *) echo youtube ;;
  esac
}
pf_label() { case "$1" in twitch) echo Twitch ;; kick) echo Kick ;; *) echo YouTube ;; esac; }
pf_icon() { case "$1" in twitch) echo '🟪' ;; kick) echo '🟩' ;; *) echo '🟥' ;; esac; }

# ---------- Проверка площадок ----------
# Каждая функция печатает одну строку с полями через TAB:
#   live  video_id  started_epoch  title  viewers  category  name  thumbnail  watch_url
# live: 1 — в эфире, 0 — нет. Код возврата ≠ 0 — ошибка (текст в $TMP_DIR/err).

check_youtube() {
  url=$1; f="$TMP_DIR/yt.html"
  code=$(curl -sL --max-time "$CURL_TIMEOUT" -A "$UA" -H 'Accept-Language: ru-RU,ru;q=0.9,en;q=0.8' \
    -b 'SOCS=CAI; CONSENT=YES+1' -o "$f" -w '%{http_code}' "$url/live") || { echo "сеть: curl $?" > "$TMP_DIR/err"; return 1; }
  [ "$code" = 200 ] || { echo "HTTP $code" > "$TMP_DIR/err"; return 1; }
  name=$(grep -o '"ownerChannelName":"[^"]*"' "$f" | head -1 | cut -d'"' -f4)
  [ -z "$name" ] && name=$(grep -o '<meta property="og:title" content="[^"]*"' "$f" | head -1 | sed 's/.*content="//; s/"$//' | html_unesc)
  if grep -q '"isLiveNow":true' "$f"; then
    vid=$(grep -o '<link rel="canonical" href="https://www.youtube.com/watch?v=[^"]*"' "$f" | head -1 | sed 's/.*v=//; s/"$//')
    title=$(grep -o '<meta name="title" content="[^"]*"' "$f" | head -1 | sed 's/.*content="//; s/"$//' | html_unesc)
    st=$(to_epoch "$(grep -o '"startTimestamp":"[^"]*"' "$f" | head -1 | cut -d'"' -f4)")
    viewers=$(grep -o '"originalViewCount":"[0-9]*"' "$f" | head -1 | cut -d'"' -f4)
    printf '1\t%s\t%s\t%s\t%s\t\t%s\thttps://i.ytimg.com/vi/%s/hqdefault_live.jpg\thttps://www.youtube.com/watch?v=%s\n' \
      "$vid" "$st" "$(printf '%s' "$title" | one_line)" "$viewers" "$(printf '%s' "$name" | one_line)" "$vid" "$vid"
  else
    grep -Eq 'ytInitialData|ytInitialPlayerResponse' "$f" || { echo "страница YouTube не распознана (проверка «не робот»?)" > "$TMP_DIR/err"; return 1; }
    printf '0\t\t\t\t\t\t%s\t\t\n' "$(printf '%s' "$name" | one_line)"
  fi
}

check_twitch() {
  login=${1##*/}; f="$TMP_DIR/tw.json"
  q="query { user(login: \"$login\") { login displayName broadcastSettings { title } stream { id createdAt viewersCount game { displayName } } } }"
  body=$(jq -nc --arg q "$q" '{query:$q}')
  curl -s --max-time "$CURL_TIMEOUT" -H "Client-Id: $TWITCH_CLIENT_ID" -H 'Content-Type: text/plain;charset=UTF-8' \
    --data "$body" -o "$f" https://gql.twitch.tv/gql || { echo "сеть: curl $?" > "$TMP_DIR/err"; return 1; }
  jq -e '.data.user' "$f" >/dev/null 2>&1 || {
    if jq -e '.data' "$f" >/dev/null 2>&1; then echo "Twitch: канал не найден" > "$TMP_DIR/err"
    else echo "Twitch: $(jq -r '.errors[0].message // .message // "нет ответа"' "$f" 2>/dev/null)" > "$TMP_DIR/err"; fi
    return 1; }
  if jq -e '.data.user.stream' "$f" >/dev/null 2>&1; then
    st=$(to_epoch "$(jq -r '.data.user.stream.createdAt' "$f")")
    jq -r --arg st "$st" --arg l "$login" '.data.user as $u | [1, "tw-"+($u.stream.id|tostring), $st,
      ($u.broadcastSettings.title // ""), ($u.stream.viewersCount|tostring), ($u.stream.game.displayName // ""),
      $u.displayName, "https://static-cdn.jtvnw.net/previews-ttv/live_user_\($l)-1280x720.jpg",
      "https://www.twitch.tv/\($l)"] | map(tostring|gsub("[\t\n\r]";" ")) | @tsv' "$f"
  else
    jq -r '[0,"","","","","",.data.user.displayName,"",""] | map(tostring) | @tsv' "$f"
  fi
}

kick_token() {
  tf="$DATA_DIR/kick_token"
  if [ -f "$tf" ]; then
    exp=$(cut -f1 "$tf"); [ "$(date +%s)" -lt "$((exp - 60))" ] && { cut -f2 "$tf"; return 0; }
  fi
  r=$(curl -s --max-time "$CURL_TIMEOUT" -X POST https://id.kick.com/oauth/token \
    --data-urlencode grant_type=client_credentials --data-urlencode "client_id=$KICK_CLIENT_ID" \
    --data-urlencode "client_secret=$KICK_CLIENT_SECRET") || return 1
  tok=$(printf '%s' "$r" | jq -r '.access_token // empty' 2>/dev/null)
  [ -z "$tok" ] && { echo "Kick: не удалось получить токен ($(printf '%s' "$r" | jq -r '.error // empty' 2>/dev/null))" > "$TMP_DIR/err"; return 1; }
  ttl=$(printf '%s' "$r" | jq -r '.expires_in // 3600')
  printf '%s\t%s\n' "$(( $(date +%s) + ttl ))" "$tok" > "$tf"; chmod 600 "$tf"
  echo "$tok"
}

check_kick() {
  slug=${1##*/}; f="$TMP_DIR/kick.json"
  if [ -n "$KICK_CLIENT_ID" ] && [ -n "$KICK_CLIENT_SECRET" ]; then
    tok=$(kick_token) || return 1
    code=$(curl -s --max-time "$CURL_TIMEOUT" -H "Authorization: Bearer $tok" -H 'Accept: application/json' \
      -o "$f" -w '%{http_code}' "https://api.kick.com/public/v1/channels?slug=$slug") || { echo "сеть: curl $?" > "$TMP_DIR/err"; return 1; }
    [ "$code" = 200 ] || { echo "Kick API: HTTP $code" > "$TMP_DIR/err"; rm -f "$DATA_DIR/kick_token"; return 1; }
    jq -e '.data[0]' "$f" >/dev/null 2>&1 || { echo "Kick: канал не найден" > "$TMP_DIR/err"; return 1; }
    if jq -e '.data[0].stream.is_live == true' "$f" >/dev/null 2>&1; then
      st=$(to_epoch "$(jq -r '.data[0].stream.start_time' "$f")")
      jq -r --arg st "$st" --arg s "$slug" '.data[0] as $c | [1, "kick-\($c.broadcaster_user_id)-\($st)", $st,
        ($c.stream_title // ""), ($c.stream.viewer_count|tostring), ($c.category.name // ""), $c.slug,
        ($c.stream.thumbnail // ""), "https://kick.com/\($s)"] | map(tostring|gsub("[\t\n\r]";" ")) | @tsv' "$f"
    else
      jq -r '[0,"","","","","",.data[0].slug,"",""] | map(tostring) | @tsv' "$f"
    fi
    return 0
  fi
  code=$(curl -s --max-time "$CURL_TIMEOUT" -A "$UA" -H 'Accept: application/json' \
    -o "$f" -w '%{http_code}' "https://kick.com/api/v2/channels/$slug") || { echo "сеть: curl $?" > "$TMP_DIR/err"; return 1; }
  [ "$code" = 404 ] && { echo "Kick: канал не найден" > "$TMP_DIR/err"; return 1; }
  if [ "$code" != 200 ] || ! jq -e . "$f" >/dev/null 2>&1; then
    echo "Kick: доступ закрыт (HTTP $code) — задайте KICK_CLIENT_ID и KICK_CLIENT_SECRET" > "$TMP_DIR/err"; return 1
  fi
  if jq -e '.livestream and (.livestream.is_live != false)' "$f" >/dev/null 2>&1; then
    st=$(to_epoch "$(jq -r '.livestream.start_time // .livestream.created_at // empty' "$f")")
    jq -r --arg st "$st" --arg s "$slug" '. as $c | $c.livestream as $l | [1, "kick-\($l.id)", $st,
      ($l.session_title // ""), ($l.viewer_count|tostring), ($l.categories[0].name // ""), ($c.user.username // $c.slug),
      ($l.thumbnail.url // $l.thumbnail.src // ""), "https://kick.com/\($s)"] | map(tostring|gsub("[\t\n\r]";" ")) | @tsv' "$f"
  else
    jq -r '[0,"","","","","",(.user.username // .slug),"",""] | map(tostring) | @tsv' "$f"
  fi
}

# ---------- Telegram ----------
tg_ready() { [ -n "$TELEGRAM_BOT_TOKEN" ] && [ -n "$TELEGRAM_CHAT_ID" ]; }

tg_send() { # chat_id text [url_button]
  if [ -n "$3" ]; then
    kb=$(jq -nc --arg u "$3" '{inline_keyboard:[[{text:"▶️ Смотреть",url:$u}]]}')
    curl -s --max-time 20 "$TG/sendMessage" --data-urlencode "chat_id=$1" --data-urlencode "text=$2" \
      --data-urlencode parse_mode=HTML --data-urlencode disable_web_page_preview=true --data-urlencode "reply_markup=$kb" >/dev/null
  else
    curl -s --max-time 20 "$TG/sendMessage" --data-urlencode "chat_id=$1" --data-urlencode "text=$2" \
      --data-urlencode parse_mode=HTML --data-urlencode disable_web_page_preview=true >/dev/null
  fi
}

tg_send_long() { # chat_id text — делит длинный текст на части
  printf '%s\n' "$2" | awk -v max=3500 '
    { if (length(buf) + length($0) + 1 > max && buf != "") { print buf; print "-----SPLIT-----"; buf = "" }
      buf = (buf == "" ? $0 : buf "\n" $0) }
    END { if (buf != "") print buf }' > "$TMP_DIR/long.txt"
  part=""
  while IFS= read -r line; do
    if [ "$line" = "-----SPLIT-----" ]; then tg_send "$1" "$part"; part=""
    else part=${part:+$part
}$line; fi
  done < "$TMP_DIR/long.txt"
  [ -n "$part" ] && tg_send "$1" "$part"
}

tg_broadcast() { # text [url] [photo]
  for chat in $(echo "$TELEGRAM_CHAT_ID" | tr ',' ' '); do
    if [ -n "$3" ]; then
      kb=$(jq -nc --arg u "$2" '{inline_keyboard:[[{text:"▶️ Смотреть",url:$u}]]}')
      ok=$(curl -s --max-time 20 "$TG/sendPhoto" --data-urlencode "chat_id=$chat" --data-urlencode "caption=$1" \
        --data-urlencode parse_mode=HTML --data-urlencode "photo=$3?t=$(date +%s)" --data-urlencode "reply_markup=$kb" | jq -r '.ok' 2>/dev/null)
      [ "$ok" = true ] && continue
    fi
    tg_send "$chat" "$1" "$2"
  done
}

# ---------- Проверка всех каналов ----------
check_one() { # url → обновляет состояние, шлёт уведомления; печатает строку для отчёта
  url=$1; pf=$(platform_of "$url"); h=$(hash "$url")
  case "$pf" in
    twitch) res=$(check_twitch "$url") ;;
    kick)   res=$(check_kick "$url") ;;
    *)      res=$(check_youtube "$url") ;;
  esac
  rc=$?
  if [ $rc -ne 0 ] || [ -z "$res" ]; then
    printf '%s\n' "$(cat "$TMP_DIR/err" 2>/dev/null)" > "$STATE/$h.err"
    return 0   # при ошибке прежний статус эфира сохраняется
  fi
  rm -f "$STATE/$h.err"
  res=$(printf '%s' "$res" | head -1 | tr '\t' "$US")
  IFS="$US" read -r live vid st title viewers cat name thumb watch <<EOF
$res
EOF
  [ -n "$name" ] && printf '%s\n' "$name" > "$STATE/$h.name"
  if [ "$live" = 1 ]; then
    printf '%s\n' "$res" > "$STATE/$h.live"
    notified=$(cat "$STATE/$h.notified" 2>/dev/null)
    if [ -n "$vid" ] && [ "$vid" != "$notified" ]; then
      printf '%s\n' "$vid" > "$STATE/$h.notified"
      log "LIVE: $name — $title"
      if tg_ready; then
        msg="🔴 <b>$(printf '%s' "${name:-$url}" | html_esc)</b> в эфире · $(pf_label "$pf")

$(printf '%s' "${title:-Прямой эфир}" | html_esc)"
        extra=""
        [ -n "$cat" ] && extra="$extra
🎮 $(printf '%s' "$cat" | html_esc)"
        if [ -n "$st" ]; then
          extra="$extra
⏱ начало в $(hm "$st") ($(fmt_dur $(( $(date +%s) - st ))) назад)"
        fi
        [ -n "$viewers" ] && extra="$extra
👁 $viewers зрителей"
        [ -n "$extra" ] && msg="$msg
$extra"
        tg_broadcast "$msg" "$watch" "$thumb"
      fi
    fi
  else
    if [ -f "$STATE/$h.live" ]; then
      prev_st=$(cut -d "$US" -f3 "$STATE/$h.live")
      rm -f "$STATE/$h.live"
      log "END: $name"
      if tg_ready && [ "$NOTIFY_END" = true ]; then
        dur=""; [ -n "$prev_st" ] && dur=" — длился $(fmt_dur $(( $(date +%s) - prev_st )))"
        for chat in $(echo "$TELEGRAM_CHAT_ID" | tr ',' ' '); do
          tg_send "$chat" "⚫ <b>$(printf '%s' "${name:-$url}" | html_esc)</b> ($(pf_label "$pf")) завершил эфир$dur"
        done
      fi
    fi
  fi
}

check_all() {
  while IFS= read -r url; do
    [ -n "$url" ] && check_one "$url"
  done < "$CHANNELS"
  date +%s > "$DATA_DIR/last_check"
  update_boards
}

# ---------- Отчёты ----------
list_text() { # $1 = live — только эфиры. Эфиры — по убыванию зрителей.
  now=$(date +%s); i=0; : > "$TMP_DIR/rows_live"; : > "$TMP_DIR/rows_rest"
  while IFS= read -r url; do
    [ -z "$url" ] && continue
    i=$((i + 1)); h=$(hash "$url"); pf=$(platform_of "$url")
    name=$(cat "$STATE/$h.name" 2>/dev/null); [ -z "$name" ] && name=${url##*/}
    if [ "$1" = live ]; then num=""; else num="$i. "; fi
    if [ -f "$STATE/$h.live" ]; then
      IFS="$US" read -r live vid st title viewers cat n thumb watch < "$STATE/$h.live"
      st_txt="🔴 <a href=\"$watch\">$(printf '%s' "${title:-эфир}" | html_esc)</a>"
      [ -n "$viewers" ] && st_txt="$st_txt · 👁 $viewers"
      [ -n "$st" ] && st_txt="$st_txt · ⏱ $(fmt_dur $((now - st)))"
      [ -n "$cat" ] && st_txt="$st_txt · 🎮 $(printf '%s' "$cat" | html_esc)"
      key=$(printf '%s' "$viewers" | tr -cd '0-9'); [ -z "$key" ] && key=-1
      printf '%s%s%s%s <b>%s</b>\036   %s\n' "$key" "$US" "$num" "$(pf_icon "$pf")" "$(printf '%s' "$name" | html_esc)" "$st_txt" >> "$TMP_DIR/rows_live"
      continue
    fi
    [ "$1" = live ] && continue
    if [ -f "$STATE/$h.err" ]; then st_txt="⚠️ $(html_esc < "$STATE/$h.err")"
    elif [ -f "$STATE/$h.name" ]; then st_txt="⚪ не в эфире"
    else st_txt="… ещё не проверялся"; fi
    printf '%s%s <b>%s</b>\n   %s\n' "$num" "$(pf_icon "$pf")" "$(printf '%s' "$name" | html_esc)" "$st_txt" >> "$TMP_DIR/rows_rest"
  done < "$CHANNELS"
  nlive=$(grep -c . "$TMP_DIR/rows_live")
  if [ ! -s "$CHANNELS" ]; then echo "Список каналов пуст. Добавьте: /add ссылка"; return; fi
  if [ "$1" = live ] && [ "$nlive" -eq 0 ]; then echo "Сейчас никто не в эфире."; return; fi
  if [ "$nlive" -gt 0 ]; then
    [ "$1" != board ] && printf '🔴 <b>В эфире: %s</b>%s\n' "$nlive" "$([ "$1" = live ] && echo ' (по зрителям)')"
    sort -t "$US" -k1,1nr "$TMP_DIR/rows_live" | cut -d "$US" -f2- | tr '\036' '\n'
  fi
  if [ "$1" != live ] && [ "$1" != board ] && [ -s "$TMP_DIR/rows_rest" ]; then
    [ "$nlive" -gt 0 ] && echo
    printf '<b>Остальные: %s</b>\n' "$(grep -c '^[0-9]*\.\{0,1\} \{0,1\}[^ ]' "$TMP_DIR/rows_rest" | head -1)"
    cat "$TMP_DIR/rows_rest"
  fi
}

live_count() {
  c=0
  while IFS= read -r url; do
    [ -n "$url" ] && [ -f "$STATE/$(hash "$url").live" ] && c=$((c + 1))
  done < "$CHANNELS"
  echo "$c"
}

# ---------- Табло «Сейчас в эфире» ----------
board_text() {
  printf '📡 <b>Сейчас в эфире: %s</b>\n<i>обновлено в %s · каждые %s мин.</i>\n\n' "$1" "$(date +%H:%M)" "$POLL_MINUTES"
  i_save=$i; list_text board | sed 's/^[0-9]*\. //' | head -c 3700; i=$i_save
}

board_remove() { # chat message_id
  [ "$LIVE_BOARD_PIN" = true ] && curl -s --max-time 20 "$TG/unpinChatMessage" --data-urlencode "chat_id=$1" --data-urlencode "message_id=$2" >/dev/null
  ok=$(curl -s --max-time 20 "$TG/deleteMessage" --data-urlencode "chat_id=$1" --data-urlencode "message_id=$2" | jq -r '.ok' 2>/dev/null)
  if [ "$ok" != true ]; then
    curl -s --max-time 20 "$TG/editMessageText" --data-urlencode "chat_id=$1" --data-urlencode "message_id=$2" \
      --data-urlencode parse_mode=HTML --data-urlencode "text=📡 <b>Табло эфиров</b>
<i>сейчас в эфире меньше $LIVE_BOARD_MIN каналов</i>" >/dev/null
  fi
}

update_boards() { # [force]
  tg_ready || return 0
  [ "${LIVE_BOARD_MIN:-0}" -gt 0 ] 2>/dev/null || return 0
  n=$(live_count)
  for chat in $(echo "$TELEGRAM_CHAT_ID" | tr ',' ' '); do
    bf="$DATA_DIR/board_$chat"; mid=$(cat "$bf" 2>/dev/null)
    if [ "$n" -ge "$LIVE_BOARD_MIN" ]; then
      text=$(board_text "$n")
      if [ -n "$mid" ] && [ "$1" != force ]; then
        r=$(curl -s --max-time 20 "$TG/editMessageText" --data-urlencode "chat_id=$chat" --data-urlencode "message_id=$mid" \
          --data-urlencode "text=$text" --data-urlencode parse_mode=HTML --data-urlencode disable_web_page_preview=true)
        [ "$(printf '%s' "$r" | jq -r '.ok' 2>/dev/null)" = true ] && continue
        printf '%s' "$r" | grep -qi 'not modified' && continue
      fi
      [ -n "$mid" ] && board_remove "$chat" "$mid"
      r=$(curl -s --max-time 20 "$TG/sendMessage" --data-urlencode "chat_id=$chat" --data-urlencode "text=$text" \
        --data-urlencode parse_mode=HTML --data-urlencode disable_web_page_preview=true --data-urlencode disable_notification=true)
      new=$(printf '%s' "$r" | jq -r '.result.message_id // empty' 2>/dev/null)
      if [ -n "$new" ]; then
        echo "$new" > "$bf"
        [ "$LIVE_BOARD_PIN" = true ] && curl -s --max-time 20 "$TG/pinChatMessage" --data-urlencode "chat_id=$chat" \
          --data-urlencode "message_id=$new" --data-urlencode disable_notification=true >/dev/null
      else log "Табло: $(printf '%s' "$r" | jq -r '.description // "нет ответа"' 2>/dev/null)"; fi
    elif [ -n "$mid" ]; then
      board_remove "$chat" "$mid"; rm -f "$bf"
    fi
  done
}

del_channel() { # номер или ссылка
  if printf '%s' "$1" | grep -Eq '^[0-9]+$'; then
    url=$(sed -n "${1}p" "$CHANNELS")
  else
    r=$(normalize "$1") && url=${r#* }
  fi
  [ -z "$url" ] && { echo "Не нашёл канал. Номер смотрите в /list"; return 1; }
  grep -qixF "$url" "$CHANNELS" || { echo "Не нашёл канал. Номер смотрите в /list"; return 1; }
  h=$(hash "$url"); name=$(cat "$STATE/$h.name" 2>/dev/null)
  grep -vixF "$url" "$CHANNELS" > "$CHANNELS.tmp"; mv "$CHANNELS.tmp" "$CHANNELS"
  rm -f "$STATE/$h".*
  echo "Удалён: ${name:-$url}"
}

HELP='<b>LiveRadar (роутер)</b> — YouTube 🟥 · Twitch 🟪 · Kick 🟩
/live — кто сейчас в эфире
/list — все каналы (с номерами)
/add ссылки… — добавить (можно списком)
   YouTube: @ник или ссылка; Twitch: twitch.tv/ник; Kick: kick.com/ник
/del N — удалить канал по номеру из /list
/check — проверить сейчас
/interval N — интервал проверки, мин
/export — список каналов файлом
/board — перевыложить табло «Сейчас в эфире» внизу чата
Пришлите .txt-файл — каналы из него будут добавлены.'

# ---------- Команды бота ----------
handle_message() { # chat_id text file_id
  chat=$1; text=$2; file_id=$3
  case ",$(echo "$TELEGRAM_CHAT_ID" | tr -d ' ')," in
    *",$chat,"*) ;;
    *) curl -s --max-time 20 "$TG/sendMessage" --data-urlencode "chat_id=$chat" \
         --data-urlencode "text=Этот чат не подключён. Ваш chat_id: $chat
Впишите его в TELEGRAM_CHAT_ID (config.env) и перезапустите." >/dev/null
       return ;;
  esac

  if [ -n "$file_id" ]; then
    fp=$(curl -s --max-time 20 "$TG/getFile" --data-urlencode "file_id=$file_id" | jq -r '.result.file_path // empty')
    [ -z "$fp" ] && { tg_send "$chat" "Не удалось получить файл"; return; }
    curl -s --max-time 30 -o "$TMP_DIR/import.txt" "https://api.telegram.org/file/bot$TELEGRAM_BOT_TOKEN/$fp"
    # shellcheck disable=SC2046
    res=$(add_channels $(sed "s/^$BOM//" "$TMP_DIR/import.txt" | split_items))
    tg_send "$chat" "Импорт из файла:
$(printf '%s' "$res" | html_esc)"
    return
  fi

  cmd=$(printf '%s' "$text" | awk '{print tolower($1)}' | sed 's/@.*//')
  arg=$(printf '%s' "$text" | sed 's/^[^[:space:]]*[[:space:]]*//')
  case "$cmd" in
    /start|/help) tg_send "$chat" "$HELP" ;;
    /live) tg_send_long "$chat" "$(list_text live)" ;;
    /list) tg_send_long "$chat" "$(list_text)" ;;
    /add)
      [ -z "$arg" ] && { tg_send "$chat" "Пример: /add @nick https://www.twitch.tv/nick kick:nick"; return; }
      # shellcheck disable=SC2046
      res=$(add_channels $(printf '%s\n' "$arg" | split_items))
      tg_send "$chat" "$(printf '%s' "$res" | html_esc)"
      check_all ;;
    /del|/remove) tg_send "$chat" "$(del_channel "$(echo "$arg" | awk '{print $1}')" | html_esc)" ;;
    /check) tg_send "$chat" "Проверяю…"; check_all; tg_send_long "$chat" "$(list_text live)" ;;
    /board)
      n=$(live_count)
      if [ "${LIVE_BOARD_MIN:-0}" -le 0 ]; then tg_send "$chat" "Табло выключено (LIVE_BOARD_MIN=0)."
      elif [ "$n" -lt "$LIVE_BOARD_MIN" ]; then tg_send "$chat" "Табло появляется, когда в эфире от $LIVE_BOARD_MIN каналов. Сейчас: $n."
      else update_boards force; fi ;;
    /interval)
      n=$(echo "$arg" | awk '{print $1}')
      if printf '%s' "$n" | grep -Eq '^[0-9]+$' && [ "$n" -ge 1 ] && [ "$n" -le 60 ]; then
        POLL_MINUTES=$n; echo "$n" > "$DATA_DIR/poll_minutes"; NEXT_CHECK=$(( $(date +%s) + n * 60 ))
        tg_send "$chat" "Интервал: $n мин."
      else tg_send "$chat" "Интервал: $POLL_MINUTES мин. Изменить: /interval 3 (от 1 до 60)"; fi ;;
    /export)
      { echo "# LiveRadar — $(grep -c . "$CHANNELS") каналов, $(date +%Y-%m-%d)"; cat "$CHANNELS"; } > "$TMP_DIR/channels.txt"
      curl -s --max-time 30 "$TG/sendDocument" -F "chat_id=$chat" \
        -F "document=@$TMP_DIR/channels.txt;filename=liveradar-channels-$(date +%Y-%m-%d).txt" >/dev/null ;;
    *)
      # Просто прислали ссылки — добавляем, если все распознаются
      items=$(printf '%s\n' "$text" | split_items); ok=1
      for it in $items; do
        case "$it" in @*|*/*|*:*|UC??????????????????????) normalize "$it" >/dev/null || ok=0 ;; *) ok=0 ;; esac
      done
      if [ -n "$items" ] && [ $ok = 1 ]; then
        # shellcheck disable=SC2086
        res=$(add_channels $items); tg_send "$chat" "$(printf '%s' "$res" | html_esc)"; check_all
      else tg_send "$chat" "$HELP"; fi ;;
  esac
}

poll_telegram() { # долгий опрос — заодно служит паузой между проверками
  off=$(cat "$DATA_DIR/tg_offset" 2>/dev/null || echo 0)
  wait=$(( NEXT_CHECK - $(date +%s) )); [ $wait -gt 50 ] && wait=50; [ $wait -lt 1 ] && wait=1
  r=$(curl -s --max-time $((wait + 15)) "$TG/getUpdates" --data-urlencode "offset=$off" \
    --data-urlencode "timeout=$wait" --data-urlencode 'allowed_updates=["message"]') || { sleep 5; return; }
  printf '%s' "$r" | jq -e '.ok' >/dev/null 2>&1 || { log "Telegram: $(printf '%s' "$r" | jq -r '.description // "нет ответа"' 2>/dev/null)"; sleep 10; return; }
  printf '%s' "$r" | jq -r '.result[] | [ (.update_id|tostring), (.message.chat.id // "" | tostring),
      ((.message.text // "") | gsub("[\t\r\n]";" ")), (.message.document.file_id // "") ] | @tsv' \
    | tr '\t' "$US" > "$TMP_DIR/updates.tsv"
  while IFS="$US" read -r uid chat text fid; do
    echo $((uid + 1)) > "$DATA_DIR/tg_offset"
    [ -n "$chat" ] && handle_message "$chat" "$text" "$fid"
  done < "$TMP_DIR/updates.tsv"
}

run() {
  need
  log "LiveRadar для роутера $VERSION. Каналов: $(grep -c . "$CHANNELS"), интервал: $POLL_MINUTES мин."
  if [ -z "$TELEGRAM_BOT_TOKEN" ]; then log "TELEGRAM_BOT_TOKEN не задан — уведомления отключены"
  elif [ -z "$TELEGRAM_CHAT_ID" ]; then log "TELEGRAM_CHAT_ID не задан — напишите боту /start, он пришлёт ваш chat_id"; fi
  if [ -n "$TELEGRAM_BOT_TOKEN" ]; then
    curl -s --max-time 20 "$TG/deleteWebhook" >/dev/null
    curl -s --max-time 20 "$TG/setMyCommands" --data-urlencode 'commands=[{"command":"live","description":"Кто сейчас в эфире"},{"command":"list","description":"Все каналы"},{"command":"add","description":"Добавить каналы"},{"command":"del","description":"Удалить канал"},{"command":"check","description":"Проверить сейчас"},{"command":"interval","description":"Интервал проверки"},{"command":"export","description":"Выгрузить список"},{"command":"board","description":"Табло «Сейчас в эфире»"},{"command":"help","description":"Справка"}]' >/dev/null
  fi
  NEXT_CHECK=0
  while true; do
    if [ "$(date +%s)" -ge "$NEXT_CHECK" ]; then
      check_all
      NEXT_CHECK=$(( $(date +%s) + POLL_MINUTES * 60 ))
    fi
    if [ -n "$TELEGRAM_BOT_TOKEN" ]; then poll_telegram
    else sleep $(( NEXT_CHECK - $(date +%s) > 0 ? NEXT_CHECK - $(date +%s) : 1 )); fi
  done
}

# ---------- Точка входа ----------
cmd=${1:-run}; [ $# -gt 0 ] && shift
case "$cmd" in
  run) run ;;
  check) need; check_all; list_text | sed 's/<[^>]*>//g' | html_unesc ;;
  add) need; add_channels "$@" ;;
  del) del_channel "$1" ;;
  list) list_text | sed 's/<[^>]*>//g' | html_unesc ;;
  import)
    [ -f "$1" ] || { echo "Файл не найден: $1"; exit 1; }
    # shellcheck disable=SC2046
    add_channels $(sed "s/^$BOM//" "$1" | split_items) ;;
  export) cat "$CHANNELS" ;;
  test)
    need; tg_ready || { echo "Задайте TELEGRAM_BOT_TOKEN и TELEGRAM_CHAT_ID в $CONFIG_FILE"; exit 1; }
    for chat in $(echo "$TELEGRAM_CHAT_ID" | tr ',' ' '); do tg_send "$chat" "✅ LiveRadar (роутер): связь с ботом работает"; done
    echo "Отправлено." ;;
  version|-v|--version) echo "$VERSION" ;;
  *) sed -n '2,16p' "$0" | sed 's/^# \{0,1\}//' ;;
esac
