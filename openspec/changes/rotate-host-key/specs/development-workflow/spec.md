## ADDED Requirements

### Requirement: Проверка ротации host key в постоянном CI
Android CI SHALL запускать unit-тесты атомарной замены host key и собирать native-функцию генерации пары во всех трёх ABI обоих flavor-ов. R8 SHALL сохранять класс и native-метод JNI-генератора в release-сборке.

#### Scenario: Unit-тесты замены host key
- **WHEN** CI запускает testFullReleaseUnitTest и testRustoreReleaseUnitTest
- **THEN** HostKeyStoreTest проверяет успешную замену и отсутствие временных файлов, ошибки генератора и невалидную замену без потери старого ключа

#### Scenario: Release-сборка с JNI-генератором
- **WHEN** R8 собирает Full и RuStore release APK
- **THEN** name.krot.adbsshtunnel.HostKeyGenerator и его native-метод generate() сохраняют имена и присутствуют в обеих сборках
