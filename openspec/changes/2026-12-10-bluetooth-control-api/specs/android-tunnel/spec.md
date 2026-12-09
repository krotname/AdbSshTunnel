# Delta: Android tunnel — второе назначение и control API

## MODIFIED Requirements

#### Scenario: Masked USB setting is reported, not guessed
- **WHEN** Android hides a writable setting from app reads (as Android 16+ does for `adb_enabled`)
- **THEN** the USB resource returns `readable: false` and `state: null`
- **AND** a toggle request answers 409 instead of claiming an unverified change

#### Scenario: Root mode needs the in-app controller
- **WHEN** a client selects root ADB before the root controller was installed in the app
- **THEN** the request is refused with 409 and `configured: false`
- **AND** the running tunnel mode does not change

### Requirement: Ограниченное назначение
Android SHALL принимать локальный TCP forwarding только к двум виртуальным адресам: `127.0.0.1:5555` для локального adbd и `127.0.0.1:19192` для control API приложения. Назначение 5555 SHALL перенаправляться на проверенный локальный endpoint adbd, назначение 19192 — на фактический loopback-порт control API. Порт SSH по умолчанию SHALL быть `19191`. Любой другой host/port, shell, exec, PTY, SFTP и reverse forwarding SHALL отклоняться.

#### Scenario: Изменился порт беспроводной отладки
- **WHEN** Android заменяет обнаруженный порт беспроводной отладки
- **THEN** прежний доступ отзывается, а та же команда SSH forwarding может использовать новый проверенный локальный endpoint

#### Scenario: Клиент запросил другое назначение или сервис
- **WHEN** клиент запрашивает третий host/port, shell, exec, PTY, SFTP или reverse forwarding
- **THEN** SSH-сервер отклоняет запрос

#### Scenario: Клиент запросил control API
- **WHEN** клиент открывает локальный проброс на `127.0.0.1:19192`
- **THEN** проброс ведёт на loopback control API приложения, а не на adbd и не на внешний listener

## ADDED Requirements

### Requirement: Control API и CLI по контракту
Android SHALL предоставлять control API на loopback-порту с JSON/HTTP, bearer-токеном и стабильными кодами ошибок. Контракт SHALL храниться первым в `docs/api/openapi.json` и покрывать состояние туннеля, сетевые правила и Bluetooth-транспорт, ключи, USB-отладку, Bluetooth-адаптер и сопряжение, режим ADB, диагностику, язык и параметры подключения. API SHALL NOT слушать не-loopback адрес и SHALL приниматься только с токеном; тело запроса, заголовки и время чтения SHALL быть ограничены. Настольный CLI `tools/adbsshctl.py` SHALL использовать только этот контракт и временный SSH-проброс, закрывая свой проброс при любом исходе.

#### Scenario: Запрос без токена или с неверным токеном
- **WHEN** клиент вызывает любой метод API без заголовка Authorization или с неверным токеном
- **THEN** API отвечает `401 unauthorized`, не изменяя состояние приложения

#### Scenario: Ошибочный запрос
- **WHEN** клиент присылает неизвестный путь, неподдерживаемый метод, некорректный JSON или слишком большое тело
- **THEN** API отвечает стабильным кодом (`404`, `405`, `400`, `413`) и не изменяет состояние

#### Scenario: Управление туннелем через API
- **WHEN** клиент выключает туннель методом API
- **THEN** SSH-листенер закрывается вместе с API, а состояние и ключи сохраняются для следующего включения

#### Scenario: Требуется передний план
- **WHEN** API-команде нужно системное подтверждение (сопряжение Bluetooth, установка root-контроллера, включение адаптера)
- **THEN** API возвращает понятную ошибку с инструкцией, а не имитацию успеха

#### Scenario: CLI завершает работу
- **WHEN** CLI завершается успешно, с ошибкой или по таймауту
- **THEN** его временный SSH-проброс и только его соединения закрываются, чужие mappings не затрагиваются

### Requirement: Отладочные порты тестовой сборки
Debug-сборка Android SHALL использовать отдельные SSH- и control API порты (`19193`, `19194`), чтобы тестовая сборка могла стоять на Pixel рядом с рабочей и не конфликтовать листенерами. Release-сборка SHALL сохранять `19191`/`19192`. Разрешение forwarding на 19192 SHALL сохраняться для обеих сборок, а фактический порт API SHALL приходить из окружения сервера.

#### Scenario: Рядом стоят рабочая и тестовая сборки
- **WHEN** на телефоне установлены release и debug сборки одновременно
- **THEN** обе запускаются, слушают разные порты и не мешают ключам и туннелю друг друга