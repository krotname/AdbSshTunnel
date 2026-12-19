# Wi-Fi-идентичность без location foreground service

## Why

Google Play отклонил объявленный тип foreground service `location` для use case «Location — Other»: задачу можно отложить или прервать без заметного влияния на пользователя, а политика требует убрать такой foreground service. При этом определение SSID для сетевых правил должно сохраниться.

## What Changes

- Из `AndroidManifest.xml` удалены разрешение `FOREGROUND_SERVICE_LOCATION` и тип `location` у службы туннеля.
- `SshdService` запускается только с типом `specialUse` и больше не вызывает `startForeground` с типом `location`.
- В обычном режиме SSID по-прежнему читается через разрешения Android: точное местоположение при видимом приложении и, для фоновой работы, выданное `ACCESS_BACKGROUND_LOCATION`. Root-режим не меняется.
- Если Android скрывает SSID, прежняя сетевая политика закрывает доступ, а интерфейс предлагает «Определить».

## Impact

Android: манифест, `SshdService`, `NetworkMonitor`, инструкции и OpenSpec. Сетевые правила, ключи, Linux-версия и интерфейс управления не меняются.
