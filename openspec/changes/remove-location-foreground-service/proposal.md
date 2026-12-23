# Wi-Fi без location foreground service и сетевой туннель connectedDevice

## Why

Google Play отклонил production-выпуск 37 (3.9.1) ADB SSH Tunnel по трём нарушениям политики активных служб. В декларации оставались варианты «Location — Other» и «Special Use — Other», а служба объявляла `specialUse`. По мнению проверки, такая активная служба запускается незаметно, указана в декларации неверно и может быть прервана без значительного влияния на пользователя. Location-тип уже удалён в 3.9.1; `specialUse` для постоянного сетевого туннеля к внешнему компьютеру также не подходит, потому что есть более точный тип `connectedDevice`.

## What Changes

- `SshdService` объявляет и запускает единственный foreground service типа `connectedDevice` с разрешением `FOREGROUND_SERVICE_CONNECTED_DEVICE`.
- Разрешения `FOREGROUND_SERVICE_LOCATION` и `FOREGROUND_SERVICE_SPECIAL_USE`, атрибут special-use и вызовы `startForeground` с типами location/specialUse отсутствуют.
- Служба по-прежнему запускается пользователем из приложения или плитки, показывает постоянное уведомление со статусом и кнопкой остановки, работает при погашенном экране и восстанавливается после перезагрузки, только если туннель оставлен включённым.
- Декларация разрешений активных служб в Play Console обновляется на `Connected device` с вариантом непрерывного сетевого взаимодействия с внешним устройством, новым описанием и видео.
- `tools/check-release-apks.py` по скомпилированному манифесту обоих APK требует `connectedDevice` и запрещает location/specialUse; добавлены unit-тесты проверки.
- Android-версия повышается до 3.12.0 (44), чтобы исправленный пакет имел новый versionCode.

## Impact

Android: манифест, `SshdService`, проверка release APK, документация и OpenSpec. Сетевые правила, SSH-ключи, интерфейс, Linux-версия и данные пользователя не меняются.
