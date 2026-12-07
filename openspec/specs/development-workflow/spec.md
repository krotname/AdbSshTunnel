# Разработка и обязательный OpenSpec

## Purpose
Закрепить русские контракты Android и Linux в обязательном воспроизводимом CI с сохранением runner, кэша, границ безопасности и различия сборки и публикации.

## Requirements

### Requirement: Строгая проверка до сборок
Каждое поддерживаемое событие CI SHALL запускать закреплённый OpenSpec CLI для всех основных specs и активных changes в строгом неинтерактивном режиме до компиляции, продуктовых тестов и упаковки. Ошибка SHALL останавливать существующий job `android`.

#### Scenario: Требование без корректного сценария
- **WHEN** основной spec или активная delta не проходит строгую валидацию
- **THEN** CI завершается ошибкой до компиляции или упаковки обоих продуктов

#### Scenario: Удалён основной контракт
- **WHEN** любая из пяти обязательных спецификаций отсутствует или пуста
- **THEN** gate отклоняет репозиторий, даже если CLI больше нечего валидировать

### Requirement: Соответствующая спецификация в том же изменении
PR и push SHALL сравниваться с точным base SHA события. Android, Linux и инструменты доставки, включая CMake и OpenSpec config, SHALL иметь добавленную или изменённую спецификацию своей группы. Общий key-security MAY покрывать обе платформы. Удалённые и архивные delta не дают покрытия; активная delta SHALL иметь proposal, design и tasks.

#### Scenario: Native Android хранится в tools
- **WHEN** меняются Android tunnel headers, подготовка native patch или их регрессионные инструменты в `tools/`
- **THEN** требуется Android-контракт; workflow-spec не даёт покрытия

#### Scenario: Изменена чужая платформенная спецификация
- **WHEN** меняется Android-реализация, но только Linux- или workflow-spec
- **THEN** CI отклоняет непокрытое изменение Android

#### Scenario: Только обычная документация
- **WHEN** изменены обычные документы или изображения без реализации и поведенческих инструкций
- **THEN** все specs валидируются без посторонней правки контракта

#### Scenario: Base не разрешается
- **WHEN** push или PR не может разрешить переданный base
- **THEN** gate завершается ошибкой, не пропуская покрытие молча

#### Scenario: Перенос между платформами
- **WHEN** неизменённый файл переносится между Android и Linux
- **THEN** удалённый и добавленный пути требуют покрытия своих платформ

### Requirement: Существующие runner и тесты обязательны
CI SHALL сохранять owner-source restriction, отдельный Red ARC pool репозитория, кэш, concurrency, timeout и существующие native/Linux/Android тесты. Main SHALL требовать `android` и `OpenSpec required` без человеческого approval. Последний SHALL всегда проверять результат Android job на изолированном GitHub-hosted runner без checkout и доступа к Red cache, принимая только `success`.

#### Scenario: Тест упал после успешного OpenSpec
- **WHEN** native, Linux или Android-проверки завершились ошибкой
- **THEN** обязательный статус неуспешен и merge блокируется

#### Scenario: Устранена повторная native-компиляция
- **WHEN** общая CMake-конфигурация переиспользуется между Full и RuStore
- **THEN** CI сохраняет оба unit-test и lint набора, native/Linux регрессии, три release-артефакта и проверку байтового совпадения native payloads без изменения runner, лимитов или кэша

#### Scenario: Owner-source restriction пропустил Android job
- **WHEN** fork или неподдерживаемый actor привёл к skipped Android
- **THEN** итоговый обязательный статус неуспешен, сохраняя owner-only границу Red

### Requirement: Русский язык и точность доказательств
Требования, сценарии и документы изменений SHALL писаться по-русски, сохраняя синтаксис OpenSpec. Контракт и отчёт SHALL различать структурную валидацию, регрессии, испытания устройства, подписанный пакет, установку и публикацию. Проверка Android SHALL NOT считаться проверкой Linux и наоборот.

#### Scenario: CI создал неподписанный пакет
- **WHEN** CI проверил specs и собрал артефакты без установки
- **THEN** фиксируется результат сборки без утверждения об установке или публикации

### Requirement: Проверяемый настольный клиент CDP
Настольный клиент SHALL использовать явно выбранный ADB target, фиксированный Chrome socket и loopback TCP forwarding. Он SHALL проверять CDP HTTP readback, отказы авторизации и конфликт порта, SHALL NOT перезаписывать чужие mappings и SHALL убирать только созданный им mapping при неудаче. Физические проверки SHALL различать USB/Wi-Fi и root/non-root.

#### Scenario: Конфликт или недоступный Chrome
- **WHEN** выбранный порт занят, ADB target не авторизован либо Chrome socket отсутствует
- **THEN** клиент завершается с понятной ошибкой, не затрагивая чужие forwards и не открывая сетевой listener телефона

### Requirement: Закреплённое исправление development зависимости
OpenSpec CLI SHALL оставаться версии 2.0.0, а transitive cross-spawn SHALL быть закреплён на 7.1.1 или более новом проверенном исправленном выпуске без lifecycle scripts. Исправление development tooling SHALL NOT менять Android runtime зависимости, runner, кэш и обязательные gates.

#### Scenario: Подготовка релиза обнаружила advisory cross-spawn
- **WHEN** security alert указывает уязвимую development версию 7.0.6
- **THEN** lockfile использует проверенную исправленную 7.1.1 с integrity и прежний OpenSpec/Android CI проходит без включения npm scripts зависимостей
