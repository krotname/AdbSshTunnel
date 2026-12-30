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
- **THEN** CI сохраняет unit-test и lint наборы Full, RuStore и Huawei, native/Linux регрессии, три release APK, RuStore AAB, проверку байтового совпадения общих native payloads и отсутствие root-компонентов Huawei без изменения runner, лимитов или кэша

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

### Requirement: API-first контракт и CLI проверяются в CI
CI SHALL проверять `docs/api/openapi.json` как машиночитаемый контракт: файл SHALL быть валидным JSON с обязательными полями OpenAPI, путями и схемой bearer-аутентификации. CI SHALL запускать Python-тесты CLI, проверяющие соответствие подкоманд путям контракта, авторизацию, коды ошибок и форматы ответов на локальном fake-сервере без телефона. Ошибка проверки SHALL останавливать job `android` до сборки.

#### Scenario: Подкоманда CLI выпала из контракта
- **WHEN** путь OpenAPI не имеет соответствующей подкоманды CLI или CLI вызывает путь, которого нет в контракте
- **THEN** CI завершается ошибкой до Android-сборки

#### Scenario: Контракт повреждён
- **WHEN** `docs/api/openapi.json` не разбирается как JSON или не содержит обязательных элементов
- **THEN** CI завершается ошибкой до Android-сборки

### Requirement: Повтор только транспортного обрыва CLI

`tools/adbsshctl.py` SHALL повторять только транспортные обрывы
(`TransportError`) в пределах заданного числа попыток и задержки. Ошибку API
SHALL возвращать сразу, без повтора. Каждая попытка SHALL закрывать
собственный SSH-проброс, а успешный ответ SHALL печататься один раз.

#### Scenario: Туннель перезапускается

- **WHEN** первая попытка CLI завершается транспортным обрывом, а вторая
  получает успешный ответ API
- **THEN** CLI закрывает первый проброс, ждёт заданную задержку, открывает
  второй, печатает данные и завершается с кодом 0

#### Scenario: Стабильная ошибка API

- **WHEN** API возвращает стабильную ошибку
- **THEN** CLI не повторяет запрос и возвращает код 2

### Requirement: Закреплённый dev SSH backend
Android CI SHALL получать Sshd4a по точному SHA
`bb2d4ad2757ade43c4d11d18fa30c4e8aa415b82`. Подготовка SHALL исключать
неиспользуемые rsync compression libraries и сохранять общий native target
общих библиотек всех дистрибутивов. Runner, общий кэш, пределы и параллелизм SHALL сохраняться.

#### Scenario: Подготовка нового dev
- **WHEN** CI подготавливает закреплённый backend
- **THEN** собирается ограниченный Dropbear без SFTP, rsync и их submodules

### Requirement: Подготовленный Android SDK на ARC
Android CI SHALL использовать приватный корень SDK задания, подготовленный
из общего неизменяемого образа ARC. Обычное задание SHALL NOT загружать
Android SDK через setup-android или заменять ANDROID_HOME общим writable-кэшем.
Существующие runner, пределы, параллелизм и обязательные проверки сохраняются.

#### Scenario: Обычная Android-сборка
- **WHEN** Android CI работает на штатном ARC runner
- **THEN** обе переменные SDK указывают на подготовленный корень задания,
  setup-android пропущен, а отсутствие подготовленного SDK завершает шаг ошибкой

### Requirement: Проверка помощника OpenSSH
Помощник SHALL обслуживать один сеанс с явной привязкой и проверкой одноразового значения. Тесты SHALL проверять границу NEWKEYS без потери следующих за ней данных и отказ неверной привязки.

#### Scenario: Ложное продолжение
- **WHEN** значение на втором соединении не совпало с выданным на первом
- **THEN** помощник не пропускает данные в SSH

### Requirement: Проверка фонового соединения Android
Проверка OpenSpec SHALL относить заголовок tools/tunnel-forward.h к Android. Нативный тест SHALL проверять сигналы нескольких клиентов, ограничение частоты, тишину в простое и после аварийного выхода, возобновление передачи и исключение служебных каналов.

#### Scenario: Неизвестный результат команды
- **WHEN** помощник для фонового скрипта не получил признак завершения команды через локальный SSH-проброс
- **THEN** помощник сообщает о неопределённом результате, не повторяет команду и допускает отдельную проверку только с тем же устройством

#### Scenario: Завершение команды на Windows
- **WHEN** ADB передал завершающую строку с меткой текущего задания и кодом возврата в формате LF или CRLF
- **THEN** помощник SHALL вернуть код команды и сохранить предшествующий вывод побайтно
- **AND** оборванная метка или метка до конца потока не подтверждает завершение

#### Scenario: Изменён только код учёта подключений
- **WHEN** меняется только tools/tunnel-forward.h
- **THEN** проверка требует актуализации спецификации Android или соответствующего активного изменения

### Requirement: Состояние фоновой работы Chrome в API

Контракт OpenAPI SHALL описывать поле `chrome_background` в ответе о состоянии туннеля как доступное только для чтения. Поле SHALL отражать состояние привязки Chrome независимо от связи с клиентом CDP.

#### Scenario: Получение состояния привязки
- **WHEN** авторизованный клиент запрашивает `GET /v1/tunnel`
- **THEN** поле содержит одно из значений `off`, `waiting`, `connecting`, `bound`, `unavailable`
- **AND** чтение состояния не меняет настройки и не запускает браузер

### Requirement: CI сохраняет R8 mapping
Android CI SHALL сохранять `app/build/outputs/mapping/*/mapping.txt` каждого release-дистрибутива (Full, RuStore, Huawei) в краткосрочном artifact вместе с неподписанными APK и AAB. Это SHALL связывать файл deobfuscation с точным run и SHA.

#### Scenario: Выдача mapping
- **WHEN** успешный Android job публикует artifact `unsigned-release-${{ github.sha }}`
- **THEN** artifact содержит mapping.txt для Full, RuStore и Huawei
- **AND** mapping доступен для проверки и загрузки файла deobfuscation в Google Play

### Requirement: Root-free границы Huawei и IPv6 проверяются в CI
Обязательный Android CI SHALL проверять сборку, lint и unit-тесты Huawei, отсутствие root-компонентов, permission, строк, ресурсов, классов и ассетов в release APK, privacy gate и IPv6-контракт. Проверка SHALL также сравнивать общие native-библиотеки Huawei с Full.

#### Scenario: В Huawei попал root-компонент или строка
- **WHEN** сборка Huawei содержит root-permission, root-ассет, root-класс в mapping, root-ресурс/DEX-литерал или не удаляет root-компонент manifest
- **THEN** обязательный Android job завершается ошибкой до публикации artifact

#### Scenario: Privacy gate обходится
- **WHEN** экран политики Huawei не показывается до главного экрана, не имеет явного принятия/отказа, обходится сменой конфигурации или ссылка отсутствует в настройках
- **THEN** статический тест `test-huawei-distribution.py` завершается ошибкой

#### Scenario: Проверка IPv4/IPv6
- **WHEN** CI компилирует и запускает native VPN-тест и Android JVM-тесты
- **THEN** проверяются IPv4-регрессия, IPv6-подтверждение, отклонение неверного адреса/scope/порта и экранирование listener-аргумента

#### Scenario: Состав проверок Huawei
- **WHEN** обязательный Android job запускает проверки дистрибутивов
- **THEN** он запускает `testHuaweiReleaseUnitTest`, `lintHuaweiRelease`, `assembleHuaweiRelease`, `test-huawei-distribution.py`, `test-release-apks.py` и `tools/test-tunnel-vpn.c`
- **AND** source set Huawei включает `generated/tunnel-jni/common` для обеих native-библиотек и не включает `generated/root-controller-assets/common`
- **AND** release-проверка отклоняет `WRITE_SECURE_SETTINGS`, компоненты `RootSetupReceiver`/`RootMaintenanceJob`, root-ассеты, root-строки в resource table/DEX, root-классы в R8 mapping и отличие общих native-библиотек от Full
- **AND** статические тесты проверяют privacy gate до запуска UI, ссылку в настройках, переопределение root-чувствительных строк во всех локалях и отсутствие root-исходников в main/Huawei

### Requirement: Согласованная поставка Android 3.14.0
Выпуск SHALL сохранять три отдельных подписанных APK, один идентификатор приложения, прежний сертификат и ограничение возможностей варианта Huawei.

#### Scenario: Замена выпуска 3.13.0
- **WHEN** готовится Android 3.14.0
- **THEN** versionCode 50 больше 49 и один исходный коммит используется для full, rustore и huawei; подпись выполняется вне CI
- **AND** результаты физических испытаний энергопотребления не подменяются моделированием, подключённым питанием или временем CPU

### Requirement: Проверенный unsigned Huawei artifact и внешняя подпись
Обязательный CI SHALL собирать и проверять unsigned Huawei APK в Red ARC и загружать его в artifact `unsigned-release-<sha>` вместе с R8 mapping. CI SHALL NOT получать PKCS12, пароли, signing secrets и SHALL NOT подписывать APK или создавать GitHub Release. Подпись постоянным PKCS12 из Vaultwarden SHALL выполняться отдельно после merge и зелёного main CI.

#### Scenario: CI подготовил Huawei кандидат
- **WHEN** основной Android job на `main` успешно завершился
- **THEN** artifact `unsigned-release-<sha>` содержит `app/build/outputs/apk/huawei/release/app-huawei-release-unsigned.apk` и `mapping.txt`
- **AND** APK проверен на package/version, `WRITE_SECURE_SETTINGS`, root-компоненты/ассеты/строки/классы и наличие общих native-библиотек

#### Scenario: Внешняя подпись и публикация
- **WHEN** lead подписывает проверенный unsigned APK постоянным PKCS12 из Vaultwarden вне CI и публикует GitHub Release
- **THEN** подписанный файл проверяется по SHA-256 сертификата `dc2e82bcffeb5bed6cdc2f0a6db12368a9437bd307deb79b7730f58dd523fee0`, package `name.krot.adbsshtunnel`, версии 3.13.0/49 и получает имя `ADB-SSH-Tunnel-3.13.0-huawei.apk`
- **AND** release явно указывает, что включён только подписанный Huawei-вариант; full/RuStore не подменяются неподписанными файлами

#### Scenario: Секреты и PR
- **WHEN** проверяется репозиторий и создаётся pull request
- **THEN** в репозитории нет signing secrets или отдельного подписного workflow, обязательный CI проверяет неподписанные сборки и статические границы, а CI не создаёт теги, GitHub Release или загрузку в AppGallery
