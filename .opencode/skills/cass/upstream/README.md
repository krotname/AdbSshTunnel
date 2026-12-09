# CASS: сборка чистого upstream

Источник: [coding_agent_session_search](https://github.com/Dicklesworthstone/coding_agent_session_search).
Закреплённая ревизия: `74a4caf6c906fc4b637e536a0bf3c1ebb5a527c9`, версия `0.11.0`.
Её `Cargo.lock` и зависимость frankensearch `bc28e5e24edb1af4bb8e6ce0d83a6b40fa7c3c33`
уже включают исправление Unicode. Старый backport `0.10.0+unicode.1` удалён;
исходники CASS и зависимостей не меняются.

## Сборка на White

На ADLER-LENOVO сборки запрещены. На White используйте отдельный временный
каталог `/work` и Docker volume `/cache`. Образ собирается из `builder.Dockerfile`;
`build.sh` и `linker.py` помещаются в `/work/recipe`. Исходники загружает `fetch`.
Компиляция выполняется UID/GID `65532:65532`, без секретов, с `--cap-drop ALL`,
`--security-opt no-new-privileges`, 2 CPU и 12 GiB памяти. Только `fetch`
получает сеть; для `build` обязательны `--network none`, `--offline`, `--locked`.
Кэш должен быть доступен указанному UID. Образ и volume не монтируют домашний каталог.

```sh
sh /work/recipe/build.sh fetch
sh /work/recipe/build.sh build
```

`linker.py` — настройка GNU cross-toolchain вне исходников продукта:
upstream передаёт Windows-параметр `/STACK:8388608`; обёртка переводит его
в GNU `-Wl,--stack,8388608`. Отдельный alias импортной библиотеки `Kernel32`
сохраняет регистр имени. Перед сборкой проверяется PE с резервом стека 8 MiB.
Анализатор, формат индекса, версия и lockfile остаются upstream.
При штатной MSVC-сборке GNU-обёртка не нужна.

До и после компиляции проверяются точный HEAD и пустой `git status`.
Артефакты в `/work/artifact`: `cass.exe`, точный commit, пустой source-status,
исходный `Cargo.lock`, список PE imports и SHA-256 бинарного файла.

## Проверка перед заменой executable

1. Проверить реальный Windows `--version` и отсутствие дополнительных DLL.
2. На отдельном тестовом архиве перестроить новый lexical-индекс и проверить
   кириллицу, регистр, ё, смешанные слова, префиксы, фразы, Boolean, дефисы и CJK.
3. Заменить найденный executable в его существующем префиксе.
4. При смене схемы выполнить только lexical replay существующей базы:
   `CASS_INDEX_REQUIRE_CANONICAL_REBUILD=1`, `index --force-rebuild`,
   без `--full`, watch, semantic и HNSW. Ограничить workers до 2,
   `CASS_RAW_MIRROR=0`, `CASS_LEXICAL_PUBLISH_BACKUP_RETENTION=0`.
5. Проверить реальные запросы, завершённую публикацию индекса, health,
   сохранность числа conversations/messages и размера канонической базы.

Номер `0.11.0` сам по себе не доказывает наличие исправления: опубликованный
5 ноября 2026 Windows-релиз предшествует исправлению. Проверять source commit.
Историю и raw mirror при этой операции не удалять; semantic-индекс не строить.
