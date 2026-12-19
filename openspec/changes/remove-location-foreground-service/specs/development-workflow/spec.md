## ADDED Requirements

### Requirement: Релизная проверка запрещает location FGS
Проверка tools/check-release-apks.py SHALL отклонять release APK, чей манифест объявляет разрешение FOREGROUND_SERVICE_LOCATION. Проверка SHALL применяться к обоим вариантам, full и rustore, после unit-тестов, lint и сборки.

#### Scenario: Запрещённое разрешение попало в APK
- **WHEN** aapt dump badging показывает android.permission.FOREGROUND_SERVICE_LOCATION у любого варианта
- **THEN** проверка завершается ошибкой с именем варианта

#### Scenario: Сборка без location FGS
- **WHEN** оба release APK не объявляют FOREGROUND_SERVICE_LOCATION
- **THEN** проверка продолжает прежние проверки версии, ABI, native payload и подписи
