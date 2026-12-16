# Chrome CDP

[English](#english) · [Русский](#русский)

## English

The **Chrome CDP** button on the Android home screen opens the setup sheet,
launches installed stable Google Chrome and shares the selected instructions.
It does not claim that a computer is connected. The computer runs SDK ADB;
CDP travels through its forwarding channel, not a new TCP listener on the phone.
No root is needed. The SSH server still accepts only virtual ADB 127.0.0.1:5555.

### Prerequisites

- Android SDK Platform-Tools on a trusted computer; Chrome open on the phone
  with at least one regular tab. Stable package: `com.android.chrome`.
- For background use, start the tunnel service and enable **Chrome CDP → Keep
  Chrome active**. The default is off. Android can freeze an inactive browser
  when this option is off. The switch applies to both USB and SSH debugging.
  The tunnel binds Chrome Custom Tabs and requests warmup without opening a page.
  This can increase memory and battery use. Turning it off or stopping the
  service releases the binding. The choice is restored when the service starts.
- The status describes that binding only (`GET /v1/tunnel`, `chrome_background`).
  Check CDP separately from the authorized computer. After reboot, allow Android
  to unlock and restore ADB. Without root you may need to reactivate Wireless
  Debugging. Open Chrome once after reboot to initialize DevTools.
- In Root ADB mode you can also enable **Open after reboot**. After Android
  unlocks and the ADB protection check succeeds, the app can open Chrome briefly
  from the home screen and return there. This can briefly show the last tab.
  It skips a locked phone or another foreground app. It never opens a URL.
  No separate Magisk script is needed for Chrome.
- USB: USB debugging enabled, cable attached, exact serial from `adb devices -l`,
  Android RSA authorization accepted. The SSH tunnel is not required.
- SSH/Wi-Fi: existing [SSH connection](USAGE.md), allowed network and SSH key,
  pinned server key, then authorized ADB in root or Wireless Debugging mode.
  Keep SSH running in its terminal. Use `127.0.0.1:15555` as the ADB target.
  Non-root Wireless Debugging needs Android 11+; Android 10 retains its documented
  USB-activation limitation. Root changes ADB setup, not the CDP protocol.

### Desktop helper (Windows/Linux)

Python 3.11+, existing SDK ADB and Windows netstat or Linux ss/netstat are required.
Download [chrome-cdp.py](../tools/chrome-cdp.py), then run on the computer:

~~~sh
# USB: replace USB_SERIAL with this phone, never an arbitrary first device.
python chrome-cdp.py --serial USB_SERIAL

# SSH/Wi-Fi: after SSH and adb connect 127.0.0.1:15555 are ready.
python chrome-cdp.py --serial 127.0.0.1:15555
~~~

Use `--adb PATH` for an existing SDK not on PATH, `--port 19222` for another free
local port, or `--check` for discovery validation followed by immediate cleanup.
The helper checks the explicit device, refuses occupied ports/forwards, verifies
that the actual listener is loopback-only, waits briefly for Chrome, checks
`/json/version` and `/json/list`, and prints only a summary, not tab URLs.
Keep it running while using CDP. Ctrl+C removes only the forward it created;
a mapping changed by another process is preserved. A forced process kill may
leave its mapping: check ownership and remove that exact port manually.

### Raw SDK ADB commands

~~~sh
# Select exactly one: USB_SERIAL or the ADB-over-SSH endpoint.
adb -s USB_SERIAL forward --no-rebind tcp:9222 localabstract:chrome_devtools_remote
curl http://127.0.0.1:9222/json/version
curl http://127.0.0.1:9222/json/list
# After use, only if this is your forward:
adb -s USB_SERIAL forward --remove tcp:9222
~~~

On desktop Chrome open `chrome://inspect/#devices`, enable **Discover network
targets** and add `127.0.0.1:9222`. A CDP library can use the returned
`webSocketDebuggerUrl` for its exact target. Never automate a different tab by
position or close pre-existing user tabs.

### Errors and security

- Missing/closed Chrome: open stable Chrome with a regular tab, then retry.
- Unauthorized/offline ADB: fix Android RSA/pairing first. Do not disable auth.
- Port in use: choose another free port everywhere. Do not overwrite another
  mapping. No `forward --remove-all`, global disconnect or ADB server restart.
- CDP has no separate password and controls browser data. Use an ADB server
  **without `-a`**; keep both its server and CDP forward loopback-only. The helper
  rejects a wildcard CDP listener. Do not expose them to LAN, VPN or Internet.
- No `ssh -L 9222:127.0.0.1:9222`: that destination remains forbidden.
  CDP must go through authenticated ADB. No root socket bypass is installed.

## Русский

Кнопка **Chrome CDP** на главном экране открывает инструкцию для USB или
SSH/Wi-Fi, запускает установленный стабильный Chrome и позволяет поделиться
выбранной инструкцией. Это не индикатор живого соединения с компьютером.
CDP идёт через штатный SDK ADB; новый сетевой порт на телефоне не открывается.
Root для CDP не нужен, авторизация Android ADB остаётся обязательной.

1. Откройте обычную вкладку Chrome. На компьютере нужны Android SDK Platform-Tools.
   Чтобы работать после сворачивания браузера, запустите туннель и включите
   **Chrome CDP → Chrome в фоне**. По умолчанию опция выключена. Без неё Android
   может заморозить браузер. Настройка действует для USB и SSH. Туннель подключает
   службу Custom Tabs и запрашивает прогрев Chrome без открытия страницы. Это может
   увеличить расход памяти и заряда. При выключении опции или остановке туннеля
   связь со службой прекращается. При старте туннель восстанавливает выбор.
   Статус в приложении и поле `chrome_background` в `GET /v1/tunnel` показывают
   только связь со службой. Проверьте CDP с авторизованного компьютера.
   После перезагрузки дождитесь разблокировки и восстановления ADB. Без root
   может потребоваться снова включить беспроводную отладку. Для запуска DevTools
   один раз откройте Chrome. В режиме Root ADB доступна отдельная опция
   **Запускать после перезагрузки**. После разблокировки и проверки защиты ADB
   Chrome кратко откроется поверх рабочего стола, затем вернётся рабочий стол.
   Последняя вкладка может ненадолго появиться на экране. При блокировке или
   открытом другом приложении этот шаг пропускается. Новый адрес не открывается.
   Отдельный скрипт Magisk для Chrome не нужен.
2. Для USB включите отладку, подключите кабель, подтвердите RSA-ключ и выберите
   точный серийный номер из `adb devices -l`. SSH для USB не требуется.
3. Для Wi-Fi сначала подключите [существующий SSH-туннель](USAGE.md) с проверенным
   ключом сервера, затем ADB: `adb connect 127.0.0.1:15555`.
   Действуют выбранный root/беспроводной режим и RSA/pairing Android.
4. Скачайте [chrome-cdp.py](../tools/chrome-cdp.py). На Windows/Linux с Python 3.11+
   запустите `python chrome-cdp.py --serial USB_SERIAL` либо
   `python chrome-cdp.py --serial 127.0.0.1:15555`.
   Не заменяйте USB_SERIAL чужим устройством. Параметр `--adb` задаёт путь к
   установленному SDK; `--port` — другой свободный порт; `--check` проверяет
   обнаружение CDP и сразу убирает созданный forward.
5. На компьютере откройте `chrome://inspect/#devices`, включите Discover network
   targets и добавьте `127.0.0.1:9222` (или выбранный порт). Для CDP-клиента
   используйте webSocketDebuggerUrl нужной вкладки из JSON discovery.
6. Завершите клиент через Ctrl+C. Он удаляет только свой неизменённый forward.
   При принудительном завершении процесса проверьте mapping и удалите только
   свой порт командой из раздела Raw SDK ADB commands.

Клиент не заменяет занятые порты, проверяет фактический loopback listener,
обрабатывает задержку старта Chrome и не выводит адреса вкладок.
Для проверки listener нужны штатный netstat Windows либо ss/netstat Linux.
Не используйте `adb -a`, `forward --remove-all`, общий disconnect или
перезапуск ADB-сервера. CDP управляет данными браузера без отдельного пароля:
не открывайте его в LAN, VPN или Интернет. Прямой SSH-forward на 9222
не разрешён; SSH принимает только виртуальный ADB 127.0.0.1:5555.
