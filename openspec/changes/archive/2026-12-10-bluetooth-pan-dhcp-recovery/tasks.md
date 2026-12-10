## Implementation
- [x] Реализовать ограниченное восстановление stale Bluetooth tethering.
- [x] Проверить отмену, выключенную политику и отсутствие изменений других транспортов.
- [x] Прогнать OpenSpec, unit tests, lint и сборку в штатном CI.
- [x] Проверить DHCP, повторные подключения и нагрузку на Pixel и OnePlus.
- [x] Выпустить проверенный подписанный Android релиз и обновить Fold.

Проверено 10.12.2026: main efb6f9331c16802364730260901019d6b6dba7a3,
CI 48602614752; Android v3.1.1 опубликован и проверен по публичным байтам.
Pixel 6 Pro и OnePlus 6T: три DHCP ACK после полных переподключений,
native-off сохранён, PAN и Wi-Fi — по 40/40 запросов под нагрузкой.
Fold7 обновлён тем же APK без сброса настроек и ключей.
Метод, результаты и ограничения: [PAN-DHCP.md](https://github.com/krotname/AdbSshTunnel/releases/download/v3.1.1/PAN-DHCP.md).
