# Задачи

- [x] OpenSpec: proposal/design/tasks и delta для network-policy, android-tunnel, development-workflow
- [x] TDD: тесты JSON, токена, роутера API, валидации политики и Bluetooth-детектора (падают до реализации)
- [x] Реализация чистого ядра: Json, ApiToken, ControlApi (маршруты, лимиты, ошибки)
- [x] Android-адаптер: AndroidControlBackend, запуск/остановка сервера в SshdService, токен в настройках
- [x] Native: второе разрешённое назначение 19192, env CONTROL_TUNNEL_PORT, обновлённая регрессия
- [x] NetworkMonitor: Bluetooth PAN интерфейсы, политика Kind.BLUETOOTH, листенер на адресах PAN
- [x] UI: Bluetooth-транспорт в карточке, редактор Bluetooth, токен API и команда CLI в шторке
- [x] CLI `tools/adbsshctl.py` и тесты контракта/ошибок; шаг CI
- [x] OpenAPI `docs/api/openapi.json`, проверка соответствия CLI
- [x] Версия 2.10.0/22, CHANGELOG, README/USAGE, профиль выпуска
- [x] White: unit-тесты, lint, сборка debug APK; Pixel: сквозные happy-path и corner-case, исправление дефектов
- [ ] PR, CI точного head, merge, main CI; архивирование change после доставки
## Устранённые дефекты E2E (10.12.2026)

- Bluetooth-запись не обновлялась при смене решения политики (сравнивались только имя и адреса).
- Control API слушал IPv6 loopback, а native-сервер подключался к 127.0.0.1; привязка переведена на IPv4.
- authorized_keys разрешал только виртуальный 5555; добавлен второй виртуальный адрес 19192.
- Ответы API показывали устаревшее решение по сети; теперь решение берётся из сохранённой политики.
- Смена ключей через API не применялась до перезапуска; теперь политика перезапускается, CLI повторяет временные обрывы.
- Android 17 маскирует adb_enabled; API отдаёт readable:false/state:null и отказывает в непроверяемом переключении (409), root-режим требует установленного контроллера.
