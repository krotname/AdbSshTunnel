## ADDED Requirements

### Requirement: Закреплённое исправление development зависимости
OpenSpec CLI SHALL оставаться версии 2.0.0, а transitive cross-spawn SHALL быть закреплён на 7.1.1 или более новом проверенном исправленном выпуске без lifecycle scripts. Исправление development tooling SHALL NOT менять Android runtime зависимости, runner, кэш и обязательные gates.

#### Scenario: Подготовка релиза обнаружила advisory cross-spawn
- **WHEN** security alert указывает уязвимую development версию 7.0.6
- **THEN** lockfile использует проверенную исправленную 7.1.1 с integrity и прежний OpenSpec/Android CI проходит без включения npm scripts зависимостей
