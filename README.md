# Quest Cast for webOS

Experimental screen sharing from Meta Quest 3S to a webOS TV on a local network. The Android sender captures the screen with MediaProjection. A PC pairs the devices. TVs with WebRTC receive video directly. Older TVs can display JPEG frames relayed by the PC.

**Video only. Severe stuttering and freezes have been reported.** On webOS 2.2 a moving test pattern from a PC reached about 7 fps. End-to-end headset playback on that TV is still unverified. Performance measurements and bug reports are welcome.

## Что работает

На Quest 3S и Konka Q55 удалось получить изображение 1280 × 720. В одном замере ТВ декодировал 30 кадров/с, но при использовании изображение сильно зависает. Причина пока неизвестна. На webOS 2.2 проверена только тестовая картинка через ПК, около 7 кадров/с. Звука нет в обоих режимах.

Для запуска нужны отдельное приложение на шлеме, приёмник на ТВ и включённый ПК в той же сети. Сервер обслуживает одну пару устройств. Используйте доверенную домашнюю сеть. У сервера нет авторизации, сигнальные сообщения и JPEG передаются без шифрования. Ограничьте входящие соединения адресами своих устройств.

## Запуск

В примерах замените `192.168.1.10` на локальный IPv4 компьютера. Команды выполняются из корня проекта. Интерфейс приложений на русском языке.

### 1. Сервер на ПК

Установите Node.js и выполните команды. Оставьте сервер запущенным. Разрешите входящий TCP 8765 от шлема и, для прямой передачи, от телевизора.

```sh
npm ci --prefix mediator
node mediator/server.js
```

### 2. Приложение для Quest

Нужны JDK 17, Gradle 8.2.1, Android SDK 34 с Build Tools 34.0.0 и ADB. Задайте ANDROID_HOME. Включите режим разработчика на Quest и подтвердите отладку по USB.

```sh
gradle -p quest-sender assembleDebug
adb install -r quest-sender/app/build/outputs/apk/debug/app-debug.apk
```

### 3. Телевизор с WebRTC

Установите webOS CLI, включите Developer Mode и Key Server на ТВ. Добавьте телевизор под именем `tv` через `ares-setup-device` и выполните сопряжение. [Инструкция LG](https://webostv.developer.lge.com/develop/getting-started/developer-mode-app)

```sh
ares-novacom -d tv --getkey
ares-package receiver
ares-install -d tv com.konka.q55.receiver_1.0.0_all.ipk
ares-launch -d tv com.konka.q55.receiver
```

На ТВ укажите `ws://192.168.1.10:8765` и нажмите **Начать приём**. При следующем запуске используется сохранённый адрес. В Quest откройте **Quest Cast Sender**, укажите тот же адрес, нажмите **Начать трансляцию экрана** и подтвердите показ. Для остановки используйте кнопку в приложении шлема.

### Вариант для webOS 2.2

В `legacy/index.html` замените пример адреса ПК своим. Соберите `ares-package legacy` и установите пакет командами выше. Оба варианта имеют одинаковый ID и заменяют друг друга на одном телевизоре.

Оставьте сервер Node.js запущенным. В отдельном окне PowerShell настройте Python 3.12 и укажите реальные адреса ПК и ТВ. Разрешите TCP 8766 от телевизора.

```powershell
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r mediator/requirements.txt
$env:PC_IP = '192.168.1.10'
$env:TV_IP = '192.168.1.20'
.\.venv\Scripts\python.exe mediator/legacy_bridge.py
```

Приёмник подключается автоматически. Дождитесь подсказки на ТВ и запустите показ экрана в Quest Cast Sender. На шлеме используется порт 8765.

## Что предстоит доработать

- Измерить задержку, потери и время декодирования в обоих режимах. Проверить частоту кадров в движении и восстановление после обрыва.
- Добавить захват доступного звука приложений на Quest, передачу и синхронное воспроизведение на ТВ.

В сообщении об ошибке укажите модель и версию системы ТВ и шлема, способ подключения и шаги для воспроизведения. Удалите из журналов сетевые адреса и коды сопряжения.
