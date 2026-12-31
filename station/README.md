# Скрипты для Станции

## install-tuna.sh

Настраивает HTTPS‑туннель Tuna к панели YaJarvis на порту 8080 и автозапуск через SysV init.

Требования: root на Станции, установленный Tuna CLI и выполненный вход `tuna login` (скрипт может предложить войти). Подробности — в [../docs/TUNA.md](../docs/TUNA.md).

```sh
sh install-tuna.sh
```

Скрипт не скачивает и не распространяет бинарник Tuna. Он создаёт:

- `/data/opt/tuna/start.sh` (права 600, содержит Basic Auth);
- `/etc/init.d/S99ztuna`.

Не публикуйте содержимое `start.sh` и `credentials.json`.
