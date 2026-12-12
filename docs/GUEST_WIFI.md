# Guest Wi-Fi · Android 3.3.0

[Русский](#ru)

For one session with your own reachable computer. Requires a working local ADB target, a configured SSH key, the phone's host key already verified on the computer, mobile data and an identified guest Wi-Fi network. Use the allowlist and leave this Wi-Fi off both lists. A disabled or denied transport stays blocked. Grant location and phone access for network identification. In wireless debugging mode, check the Android debugging settings manually.

1. Use a computer whose specific IPv4 interface and TLS port the phone can reach from **both** networks. A laptop isolated behind guest NAT usually cannot do this. No third-party relay is included. Do not expose ADB or SSH on the Internet.
2. Run [guest_wifi.py](../tools/guest_wifi.py) with Python 3.11+ and a dedicated TLS certificate and private key in PEM format. Keep the private key on the computer. Replace the example addresses below. Omit `--host` when the interface address itself is reachable.
3. In another terminal, use your normal SSH key and username. Replace `PHONE_ALIAS` with the exact existing known_hosts name, for example `[phone.example.org]:19191`. Do not accept a new key over this connection.
4. Enable the tunnel. In Access settings → Guest Wi-Fi via mobile data, enter the complete line printed by the helper over a trusted path, check the fingerprint and tap Connect once. This interrupts other SSH connections. After the switch and successful SSH login, use your normal ADB client on `127.0.0.1:15555`.
5. End the session from the same screen or stop SSH. The helper exits. Normal access rules resume. Repeat from step 2 for another session.

```sh
python3 tools/guest_wifi.py --bind 192.0.2.10 --host computer.example.org --cert desktop.pem --key desktop.key
```

```sh
ssh -NT -o StrictHostKeyChecking=yes -o HostKeyAlias=PHONE_ALIAS -o IdentitiesOnly=yes -o ExitOnForwardFailure=yes -o ConnectTimeout=120 -p 19222 -i YOUR_KEY -L 127.0.0.1:15555:127.0.0.1:5555 USER@127.0.0.1
```

The helper listens for one local OpenSSH client first, then accepts two TLS 1.3 connections. Only the initial SSH key exchange travels over mobile data. The same SSH stream continues on Wi-Fi after the pinned computer confirms a one-time binding. SSH authentication and forwarding remain mandatory. No automatic fallback or saved guest permission. This only carries the SSH tunnel. It does not secure unrelated traffic or change the exposure of Android's own debugging services.

<a id="ru"></a>
## Гостевой Wi-Fi на Android

1. Заранее настройте локальный ADB, импортируйте открытый ключ клиента и проверьте ключ телефона на компьютере доверенным способом. В режиме беспроводной отладки проверьте её включение в Android. Для определения сети нужны разрешения на геолокацию и состояние телефона. Включите передачу мобильных данных. Выберите режим «Только разрешённые сети». Гостевой Wi-Fi должен определяться и отсутствовать в обоих списках. Прямой запрет и отключение транспорта сохраняют силу.
2. Выберите компьютер, чей порт TLS доступен телефону через обе сети. Ноутбук за NAT гостевой сети обычно недоступен оператору. Внешнего ретранслятора нет. Не открывайте ADB и SSH в интернет.
3. В первой команде выше укажите IPv4 сетевого интерфейса компьютера, доступное имя и файлы отдельного сертификата TLS и его закрытого ключа в формате PEM. Если адрес доступен напрямую, опустите `--host`. Запустите [помощник](../tools/guest_wifi.py) на Python 3.11 или новее. Закрытый ключ остаётся на компьютере.
4. Запустите вторую команду в другом терминале. Подставьте имя пользователя и свой ключ SSH. Вместо `PHONE_ALIAS` укажите существующее имя телефона из known_hosts, например `[phone.example.org]:19191`. Не принимайте новый ключ через это соединение.
5. Включите туннель и откройте «Настройки доступа» → «Гостевой Wi-Fi через мобильную сеть». Передайте на телефон строку с адресом и отпечатком с экрана помощника доверенным способом. Сверьте отпечаток и нажмите «Подключиться один раз». Другие подключения SSH прервутся.
6. Телефон проверит сертификат компьютера на обоих соединениях TLS 1.3. Начальный обмен ключами SSH пройдёт через оператора. После одноразового подтверждения тот же поток SSH продолжится по Wi-Fi. Дождитесь успешного входа SSH и работайте через локальный порт `127.0.0.1:15555`.
7. Нажмите «Завершить сеанс» или остановите SSH. Помощник закроется, обычные правила доступа восстановятся. Для нового сеанса снова запустите помощник.

При ошибке нет перехода на обычное подключение по Wi-Fi. Разовое разрешение не сохраняется. Режим защищает только трафик самого туннеля и не меняет доступность системных служб отладки Android.
