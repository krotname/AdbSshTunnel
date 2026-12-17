## ADDED Requirements

### Requirement: Чтение минимального статуса
OpenAPI и adbsshctl SHALL поддерживать GET /v1/vpn/status через прежний проброс с обязательной проверкой ключа сервера и токена. Тесты SHALL проверять запрет остальных методов и назначений без отладки. Проверка покрытия SHALL относить tools/tunnel-vpn.h к Android.

#### Scenario: T17 Проверить Guest, прямые Wi-Fi, mobile, PAN, USB, root и non-root, штатный CLI
- **WHEN** Проверить Guest, прямые Wi-Fi, mobile, PAN, USB, root и non-root, штатный CLI
- **THEN** В обычном режиме действуют исходные правила и контракты, включая отказ при неизвестной сети.
