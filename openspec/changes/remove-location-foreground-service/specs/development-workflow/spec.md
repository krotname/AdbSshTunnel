## ADDED Requirements

### Requirement: Релизная проверка требует connectedDevice и запрещает location и specialUse
Проверка tools/check-release-apks.py SHALL отклонять release APK, чей манифест объявляет разрешение FOREGROUND_SERVICE_LOCATION или FOREGROUND_SERVICE_SPECIAL_USE либо не объявляет разрешения FOREGROUND_SERVICE и FOREGROUND_SERVICE_CONNECTED_DEVICE. По скомпилированному AndroidManifest.xml проверка SHALL требовать у SshdService единственный тип connectedDevice (0x10). Проверка SHALL применяться к обоим вариантам, full и rustore, после unit-тестов, lint и сборки.

#### Scenario: Запрещённое разрешение попало в APK
- **WHEN** aapt dump badging показывает android.permission.FOREGROUND_SERVICE_LOCATION или android.permission.FOREGROUND_SERVICE_SPECIAL_USE у любого варианта
- **THEN** проверка завершается ошибкой с именем варианта

#### Scenario: Неверный тип службы
- **WHEN** aapt dump xmltree показывает у com.hardbacknutter.sshd.SshdService тип foreground service, отличный от connectedDevice
- **THEN** проверка завершается ошибкой с именем варианта

#### Scenario: Корректные connectedDevice APK
- **WHEN** оба release APK объявляют FOREGROUND_SERVICE_CONNECTED_DEVICE без location и specialUse, а SshdService имеет только тип connectedDevice
- **THEN** проверка продолжает прежние проверки версии, ABI, native payload и подписи
