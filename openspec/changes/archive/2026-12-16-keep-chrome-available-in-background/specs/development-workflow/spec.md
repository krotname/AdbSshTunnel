## ADDED Requirements

### Requirement: Состояние фоновой работы Chrome в API

Контракт OpenAPI SHALL описывать поле `chrome_background` в ответе о состоянии туннеля как доступное только для чтения. Поле SHALL отражать состояние привязки Chrome независимо от связи с клиентом CDP.

#### Scenario: Получение состояния привязки
- **WHEN** авторизованный клиент запрашивает `GET /v1/tunnel`
- **THEN** поле содержит одно из значений `off`, `waiting`, `connecting`, `bound`, `unavailable`
- **AND** чтение состояния не меняет настройки и не запускает браузер
