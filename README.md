# Quest Cast for webOS

Experimental screen sharing from Meta Quest 3S to a webOS TV on a local network. The Android sender captures the screen with MediaProjection. A PC pairs the devices. WebRTC TVs receive video and Opus audio directly. Older TVs receive H.264 and AAC via an HLS relay on the PC.

**Experimental 1.1.** Playback capture requires Android 10 or newer, recording permission and an app that allows capture. The headset microphone is disabled. PC test streams reached both TVs. Headset audio and sustained performance still need verification.

## Что проверено

В тесте с ПК Konka Q55 принимал H.264 и Opus. После начальных пропусков частота достигла 30 кадров/с. На webOS 2.2 плеер воспроизводил поток HLS с буфером около трёх секунд. В сегментах проверены 30 кадров/с и ненулевой аудиосигнал AAC. Зависания в играх и звук со шлема требуют отдельной проверки.

На Quest разрешите запись звука и показ экрана. Приложение захватывает только разрешённый звук игр и медиа. При отказе в разрешении доступно видео. Если ТВ блокирует запуск воспроизведения, нажмите OK на пульте.

Для запуска нужны отдельное приложение на шлеме, приёмник на ТВ и включённый ПК в той же сети. Сервер обслуживает одну пару устройств. Используйте доверенную домашнюю сеть. У сервера нет авторизации, сигнальные сообщения и HLS передаются без шифрования. Ограничьте входящие соединения адресами своих устройств.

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
ares-install -d tv com.konka.q55.receiver_1.1.0_all.ipk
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
- Проверить синхронизацию звука и видео в разных играх.

В сообщении об ошибке укажите модель и версию системы ТВ и шлема, способ подключения и шаги для воспроизведения. Удалите из журналов сетевые адреса и коды сопряжения.
