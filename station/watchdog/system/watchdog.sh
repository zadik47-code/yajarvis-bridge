#!/bin/sh
# Сторож: перезапускает jarvisd, если Telegram-опрос долго молчит.
D=/data/opt/jarvisd
RUN=/tmp/jarvisd
STORE=$D/plugins-data/tg-sender.json
LOG=$RUN/jarvisd.log
STATE=$RUN/watchdog.last_restart

log() { echo "$(date '+%Y-%m-%d %H:%M:%S') watchdog: $*" >>"$RUN/watchdog.log"; }

mkdir -p "$RUN"
while true; do
  if ! pidof jarvisd >/dev/null 2>&1; then
    # jarvisd остановлен вручную или обновляется — не поднимаем его сами.
    sleep 60
    continue
  fi
  if [ -f "$STORE" ]; then
    now=$(date +%s)
    hb=$(date -r "$STORE" +%s 2>/dev/null)
    [ -z "$hb" ] && hb=0
    age=$((now - hb))
    if [ "$age" -gt 300 ]; then
      last=$(tail -n 400 "$LOG" 2>/dev/null | grep -E 'ошибка getUpdates|связь с Telegram восстановлена|не удалось запланировать опрос Telegram' | tail -n 1)
      case "$last" in
        *"ошибка getUpdates"*|*"не удалось запланировать опрос Telegram"*)
          was=0
          [ -f "$STATE" ] && was=$(cat "$STATE" 2>/dev/null)
          [ -z "$was" ] && was=0
          if [ $((now - was)) -gt 900 ]; then
            echo "$now" > "$STATE"
            log "Telegram молчит ${age}s — перезапуск jarvisd"
            /etc/init.d/S98jarvisd stop >/dev/null 2>&1
            sleep 2
            /etc/init.d/S98jarvisd start >/dev/null 2>&1
            sleep 90
            continue
          fi
          ;;
      esac
    fi
  fi
  sleep 60
done
