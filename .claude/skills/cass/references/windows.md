# CASS на Windows

Исходная установка: официальный `cass-windows-amd64.zip` из [v0.10.0](https://github.com/Dicklesworthstone/coding_agent_session_search/releases/tag/v0.10.0). Для кириллицы используется чистый upstream `0.11.0`, source commit `74a4caf6c906fc4b637e536a0bf3c1ebb5a527c9`, по [рецепту сборки](../upstream/README.md). Собственный backport удалён. Проверяй фактическую версию на выбранном узле; наличие рецепта не означает обновление всех компьютеров.

## Расположение

- CLI: `%LOCALAPPDATA%\Programs\cass\v0.10.0\cass.exe`; каталог добавлен в User PATH.
- User `CASS_DATA_DIR`: `%LOCALAPPDATA%\cass`; база `agent_search.db` и поисковый индекс остаются локальными.
- Конфигурация источников: `%APPDATA%\cass\sources.toml`.
- Навык находится в каноническом `CodexSkills\cass` и подключается профилями категорий к Codex, Claude и OpenCode.

Источники: `.codex\sessions`, `.codex\archived_sessions`, `.claude\projects` и `.local\share\opencode`. Современный OpenCode хранит сообщения в `opencode.db`; его результаты имеют виртуальный путь `opencode.db\<session_id>`. Не проверяй такой путь как обычный файл: открывай сообщение через CASS archive view.

## Проверенные особенности

- `--agent`: `codex`, `claude_code`, `opencode`.
- Поиск с `--no-maintenance` работает во время первичной индексации, но видит только уже опубликованную часть индекса. Отсутствие совпадения не доказывает отсутствие исходного чата.
- Лимит 5 секунд при работающем индексаторе оказался недостаточен; повтор с `--timeout 15000` завершился. Проверяй `budget.timed_out`, даже если exit code равен 0.
- В исходной `0.10.0` русские слова отсутствуют в lexical-индексе из-за анализатора. Исправление Unicode-слов и регистра включено в закреплённую upstream-ревизию выше; для перехода нужен новый lexical-индекс. Номер `0.11.0` без source commit не доказывает исправление: старый официальный релиз предшествует патчу. На исходной версии остаётся `scripts/search_archive.py`: поиск подстрок с Unicode casefold и AND между словами, только по проиндексированному архиву, без BM25 и смыслового поиска.
- `selftest --json` печатает `functional=true`, после чего завершает процесс Rust panic `threads should not terminate unexpectedly`, Windows exit `-1073740791`. Такой selftest не считается успешным. Та же ошибка воспроизведена на v0.9.0; работоспособность подтверждается фактическими search/view, а не полем `functional`.
- Семантическая модель и векторный индекс отдельно не установлены. `lexical` не является смысловым поиском.

## Обновление по поручению

Сначала проверь состояние работающего индексатора; повторный процесс не запускай. Для разрешённого обновления используй абсолютный путь CLI, две рабочие нити и пониженный приоритет:

```powershell
$env:RAYON_NUM_THREADS='2'
$env:TOKIO_WORKER_THREADS='2'
& "$env:LOCALAPPDATA\Programs\cass\v0.10.0\cass.exe" index --background --json --progress-interval-ms 30000
```

Сохрани код возврата и итоговые счётчики, затем проверь запрос и archive view для нужных агентов. Не выдавай прогресс `current/total` за итоговый размер истории: `total` увеличивается по мере обнаружения сессий.

Для свежего хоста (`status: not_initialized`, базы и индекса нет) `health` рекомендует однократный `cass index --full`. Рабочая команда первичного построения (проверена 09.11.2026, ADLER-LENOVO, корпус ~34 ГБ, rollout 860 МБ):

```powershell
$env:RAYON_NUM_THREADS='2'
$env:TOKIO_WORKER_THREADS='2'
$env:CASS_CODEX_MAX_SOURCE_BYTES='1073741824'
& "$env:LOCALAPPDATA\Programs\cass\v0.10.0\cass.exe" index --full --background --json --progress-interval-ms 30000
```

`--full` здесь — не `--force-rebuild` вслепую: базы ещё нет, удалять нечего. Лимит `CASS_CODEX_MAX_SOURCE_BYTES` — см. раздел «Большие исходники Codex».

Сразу после свежего `--full` статус может показать `stale` при `pending_sessions: 0`: это записи текущей сессии, появившиеся после сборки. Повторный `--full` по одному `stale` без разбора не запускай.

В PowerShell нет `head` — режь вывод через `Select-Object -First`; `fc` — алиас `Format-Custom`, для сравнения файлов вызывай `fc.exe`.

## Просмотр найденного

`source_path` из хита копируй байт-в-байт в `cass view`: у Claude Code в нём смешанные слеши `.claude/projects/...`. Нормализация к бэкслешам даёт `code=2 indexed-session-required`. Проверено 09.11.2026: точная строка открывает основной чат и `subagents`, нормализованная — нет. Остальные параметры — из того же хита: `line_number` в `--message-index` без пересчёта, `source_id` и `conversation_id` как есть.

## Проверка полноты истории

После первого наполнения или восстановления неполного индекса сопоставь исходные сессии с каноническим архивом CASS. `healthy` проверяет состояние индекса; exit code 0 и итоговые счётчики не доказывают охват всех источников.

- Codex: UUID из имён JSONL в `.codex\sessions` и `.codex\archived_sessions` сопоставь с `external_id` и UUID в `source_path` канонических разговоров. Архивы учитывай отдельно: перемещение старого файла не обязано менять его mtime.
- Claude Code: сопоставь JSONL в `.claude\projects` с `source_path`. Отдельно обозначь область проверки основного чата и `subagents`; число разговоров не заменяет сопоставление файлов.
- OpenCode: сопоставь ID сессий из `opencode.db` с архивом CASS. Отсутствие пустой сессии допустимо; сессия с сообщениями требует проверки.

Для непринятого источника проверь наличие сообщений, а не только размер файла. Метаданные без сообщений и пустые сессии перечисляй как исключения. Читай существующую БД в режиме SQLite `mode=ro` / `query_only`; в Codex MSIX фактический файл может находиться в `LocalCache\Local\cass`, поэтому сначала разреши путь и проверь существование, не создавая новую пустую БД.

На Windows v0.10.0 `index --watch-once <каталог archived_sessions>` завершался успешно без добавления пропущенных архивов. Точный JSONL через `--watch-once <файл>` был добавлен, но большой список отдельных файлов обрабатывается медленно. После любого способа проверь исходные UUID, затем search → archive view → совпадение сообщения с исходником ранее отсутствовавшего чата.

## Зависший подготовительный подсчёт

Если после остановки своего единственного writer подтверждены ошибка `index-stalled` и фаза `watch_startup:count_total_messages`, upstream v0.10.0 предусматривает обход подготовительного выбора lexical-repair. Для одного инкрементального прогона добавь в его процесс:

```powershell
$env:CASS_SKIP_PREFLIGHT_COUNT_TOTAL_MESSAGES='1'
```

Это не отключает watchdog и не является доказательством полноты lexical-индекса. Сохрани исходную ошибку и итог нового прогона; число сообщений проверь отдельно read-only запросом, а доступность — реальными search/view. Не задавай обход постоянно и не пропускай другие фазы по аналогии. Контракт: `watch_startup_preflight::skip_env_name` и ветка incremental-canonical-lexical-repair в [upstream indexer v0.10.0](https://github.com/Dicklesworthstone/coding_agent_session_search/blob/v0.10.0/src/indexer/mod.rs).

Если исходные истории остаются на месте, процессный `CASS_RAW_MIRROR=0` отключает создание новых raw-копий; он не удаляет прежние captures и не заменяет проверку индекса. Существующие captures могут быть единственным источником удалённого чата — сохраняй их.

## Большие исходники Codex

Если итоговый `code=9` сообщает `read_budget_exceeded`, сначала сверяй конкретные JSONL и их размеры. По умолчанию v0.10.0 ограничивает один rollout величиной 100 MiB; для более крупных JSONL предусмотрен процессный `CASS_CODEX_MAX_SOURCE_BYTES` с десятичным числом байтов, максимум 1 GiB:

```powershell
$env:CASS_CODEX_MAX_SOURCE_BYTES='1073741824'
```

После подтверждённого завершения прежнего writer продолжи ту же базу с этим параметром и точными непринятыми файлами. На проверенном Windows CLI параметр позволил принять ранее пропущенные rollout размером 124 и 717 MiB. Он согласует лимит основного чтения и enrichment; не требуется разрезать, урезать или менять исходники. Не задавай параметр в User/Machine scope и не считай успешный разбор отдельного файла подтверждением всего охвата. JSONL больше 1 GiB и legacy `.json` с лимитом 100 MiB этим способом не исправляются.

Контракт: [source_budget.rs v0.10.0](https://github.com/Dicklesworthstone/coding_agent_session_search/blob/v0.10.0/src/connectors/codex/source_budget.rs). При `source_changed` повторяй только после стабилизации конкретного файла; завершённые чтения других источников сохраняются.

Оригинал навыка зафиксирован из [upstream commit 6bb53dbaac912646f262c6c1abf231798fc3baef](https://github.com/Dicklesworthstone/coding_agent_session_search/blob/6bb53dbaac912646f262c6c1abf231798fc3baef/SKILL.md). Его примеры могут отличаться от установленного CLI; сверяй `--help`. Лицензия полностью сохранена в `../LICENSE`.
