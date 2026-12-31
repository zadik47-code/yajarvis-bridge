# Changelog

## 1.0.0 — 2026-12-31

Первый публичный релиз Jarvis Bridge.

- Android‑приложение **Jarvis Bridge / Jarvis Widget**:
  - голосовой мост через `/api/say` (push‑to‑talk + текстовый ввод);
  - раздельная озвучка на колонке и в телефоне;
  - системный TTS/STT Android и опциональный Yandex SpeechKit;
  - длинная диктовка до 5 минут (нарезка на фрагменты по тишине);
  - выбор голосов, прослушивание, сохранение выбора;
  - пульт (статус, «Сейчас играет», громкость, музыка);
  - Android‑виджет;
  - кнопка перезагрузки Станции `↻`;
  - локальный режим по Wi‑Fi и режим Tuna (Basic Auth);
  - опциональный ElevenLabs (с ограничениями по региону).
- Публичная документация:
  - подробная установка `docs/INSTALL.md`;
  - настройка Yandex SpeechKit `docs/YANDEX_SPEECHKIT.md`;
  - Tuna и автозапуск `docs/TUNA.md`;
  - troubleshooting `docs/TROUBLESHOOTING.md`;
  - презентация и описание возможностей `docs/PRESENTATION.md`.
- Скрипт `station/install-tuna.sh` для настройки Tuna‑туннеля и автозапуска.
- Исходники приложения очищены от личных данных; Basic Auth для локальной сети необязателен.
- GitHub Actions для сборки APK.
