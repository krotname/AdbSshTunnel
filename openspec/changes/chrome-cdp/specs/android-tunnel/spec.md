## ADDED Requirements

### Requirement: Chrome CDP через штатный ADB
Android SHALL предоставлять отдельную кнопку Chrome CDP на главном экране, оформленную в существующем стиле, и локализованную инструкцию для USB и SSH/Wi-Fi. CDP SHALL использовать SDK ADB forwarding к фиксированному localabstract:chrome_devtools_remote после Android RSA/pairing. Root SHALL NOT требоваться для CDP. SSH SHALL сохранять единственное разрешённое назначение 127.0.0.1:5555; прямой сетевой CDP listener на телефоне SHALL NOT создаваться.

#### Scenario: Пользователь выбирает Chrome CDP
- **WHEN** пользователь открывает кнопку Chrome CDP и выбирает USB либо SSH/Wi-Fi
- **THEN** показываются соответствующие команды с точным ADB target, loopback endpoint компьютера, запретом перезаписи forward и удалением только выбранного mapping
- **AND** доступны открытие установленного Chrome и отправка инструкции без приватных ключей

#### Scenario: Режимы и доступность интерфейса
- **WHEN** используются root или беспроводной режим, RU/EN, узкое или широкое окно и крупный шрифт
- **THEN** CDP и прежние функции остаются доступны, а отсутствие Chrome или авторизации объясняется без изменения защиты устройства
