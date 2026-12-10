# Задачи

- [x] 1.1 OpenSpec: proposal, design, tasks и delta `linux-tunnel` и `development-workflow`.
- [x] 1.2 Исправить `Gateway.tick()`: пересчитывать `connections` после закрытия сеансов; тест падает до исправления.
- [x] 1.3 Добавить `linux/tests/test_recovery.py`: ADB-фикстура, настоящий шлюз, реальный `ssh -N -L`, управляемый разрыв и повтор.
- [x] 1.4 Добавить `RetryTest` в `tools/test-adbsshctl.py`: повтор только транспортного обрыва, закрытие каждого проброса, код 0.
- [x] 1.5 Обновить раздел разработки `linux/README.md`.
- [x] 1.6 Локально на Linux-хосте: полный `unittest discover -s linux/tests` (46 тестов) и десятикратный прогон recovery-теста; CLI-тесты 16/16.
- [x] 1.7 PR #62, CI точного head b0049b9, самостоятельный diff и squash-merge 0b39820.
- [x] 1.8 После merge проверить main CI, архивировать change CLI с применением delta и закоммитить архив; проверить чистый status.
