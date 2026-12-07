## ADDED Requirements

### Requirement: Проверяемый настольный клиент CDP
Настольный клиент SHALL использовать явно выбранный ADB target, фиксированный Chrome socket и loopback TCP forwarding. Он SHALL проверять CDP HTTP readback, отказы авторизации и конфликт порта, SHALL NOT перезаписывать чужие mappings и SHALL убирать только созданный им mapping при неудаче. Физические проверки SHALL различать USB/Wi-Fi и root/non-root.

#### Scenario: Конфликт или недоступный Chrome
- **WHEN** выбранный порт занят, ADB target не авторизован либо Chrome socket отсутствует
- **THEN** клиент завершается с понятной ошибкой, не затрагивая чужие forwards и не открывая сетевой listener телефона
