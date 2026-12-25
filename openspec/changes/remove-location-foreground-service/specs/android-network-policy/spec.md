## ADDED Requirements

### Requirement: Wi-Fi без location foreground service
Android SHALL NOT объявлять разрешение FOREGROUND_SERVICE_LOCATION и SHALL NOT запускать foreground service типа location. Служба туннеля SHALL объявлять и запускать только тип connectedDevice с разрешением FOREGROUND_SERVICE_CONNECTED_DEVICE; разрешение FOREGROUND_SERVICE_SPECIAL_USE и тип specialUse SHALL NOT использоваться. Root-режим SHALL по-прежнему читать SSID ограниченным root-запросом без разрешений геолокации.

#### Scenario: Запуск службы без location FGS
- **WHEN** пользователь запускает службу туннеля из приложения или плитки быстрого доступа
- **THEN** манифест не объявляет FOREGROUND_SERVICE_LOCATION и FOREGROUND_SERVICE_SPECIAL_USE, а у службы только тип connectedDevice
- **AND** приложение не вызывает startForeground с типами location или specialUse

#### Scenario: Автозапуск после перезагрузки отсутствует
- **WHEN** система присылает BOOT_COMPLETED или MY_PACKAGE_REPLACED
- **THEN** foreground service не запускается, а сохранённый признак включённого туннеля сбрасывается
- **AND** для запуска туннеля требуется явное действие пользователя в приложении или плитке

#### Scenario: Root-режим не затронут
- **WHEN** root-режим включён
- **THEN** SSID по-прежнему читается ограниченным root-запросом без разрешений геолокации и без location FGS

### Requirement: Обычное определение SSID без location FGS
В обычном (не root) режиме Android SHALL определять SSID обычными разрешениями местоположения без location foreground service. При видимой активности нужны точное местоположение и включённая геолокация; для фонового чтения SHALL требоваться выданное ACCESS_BACKGROUND_LOCATION. Если SSID скрыт, прежняя политика SHALL закрывать доступ, а интерфейс SHALL показывать причину и действие «Определить».

#### Scenario: Обычный режим при видимом приложении
- **WHEN** root-режим выключен, выдано ACCESS_FINE_LOCATION, геолокация включена и текущий SSID разрешён
- **THEN** SSID определяется без location foreground service и сеть получает прежнее решение политики

#### Scenario: Фон с разрешением на фоновую геолокацию
- **WHEN** root-режим выключен, приложение не имеет видимой активности, но ACCESS_BACKGROUND_LOCATION выдано и SSID совпадает с разрешённым
- **THEN** SSID по-прежнему определяется обычным чтением Android и сеть разрешена

#### Scenario: Фон без разрешения на фоновую геолокацию
- **WHEN** root-режим выключен, окно приложения закрыто и ACCESS_BACKGROUND_LOCATION не выдано, поэтому Android больше не сообщает SSID
- **THEN** идентичность сети неизвестна, доступ по Wi-Fi закрыт прежней политикой
- **AND** интерфейс показывает причину и действие «Определить»; выдача разрешения «Разрешить всегда» восстанавливает определение
