/* Quest Cast Receiver — webOS TV приложение (Konka q55)
 *
 * Принимает WebRTC-видеопоток от устройства-отправителя (Quest 3s через
 * сideload-отправитель, либо тестовый ПК-отправитель). Сигнализация
 * (обмен SDP/ICE-кандидатами) проходит через посредник — mediator/server.js
 * на ПК в той же Wi-Fi.
 *
 * Автоподключение: при запуске ТВ сам соединяется с посредником и инициирует
 * вызов (отправляет offer). Кнопка служит для переподключения/остановки.
 *
 * Корректно открывается и в обычном браузере на ПК для отладки.
 */

(function () {
  'use strict';

  const CONFIG = {
    appId: 'com.konka.q55.receiver',
    iceServers: [{ urls: 'stun:stun.l.google.com:19302' }],
    defaultWsUrl: 'ws://192.168.1.10:8765'
  };

  const $ = (id) => document.getElementById(id);
  const video = $('receiverVideo');
  const statusEl = $('status');
  const infoEl = $('info');
  const btnStart = $('btnStart');
  const btnStop = $('btnStop');
  const wsUrlInput = $('wsUrl');
  const tvIpEl = $('tvIp');
  const serverUrlEl = $('serverUrl');

  let pc = null;
  let ws = null;
  let started = false;

  /* ---------- UI ---------- */

  let menuTimer;
  function updateMenu() {
    $('ui').style.visibility = statusEl.classList.contains('connected') && video.readyState >= 2
      ? 'hidden' : 'visible';
  }

  video.addEventListener('playing', function () {
    setStatus('Идёт трансляция', 'connected');
  });
  document.addEventListener('keydown', function (event) {
    if (event.keyCode === 13 && video.srcObject && video.paused) {
      event.preventDefault();
      video.play().catch(function (err) { log(err.message); });
    }
  });
  document.addEventListener('keydown', function () {
    $('ui').style.visibility = 'visible';
    clearTimeout(menuTimer);
    menuTimer = setTimeout(updateMenu, 8000);
  });

  function setStatus(text, cls) {
    statusEl.textContent = text;
    statusEl.className = 'status ' + (cls || 'idle');
    updateMenu();
    console.log('[Receiver]', text);
  }

  function log(text) {
    if (infoEl) infoEl.textContent = text;
    console.log('[Receiver]', text);
  }

  function setControls(receiving) {
    btnStart.disabled = receiving;
    btnStop.disabled = !receiving;
    btnStart.textContent = receiving ? 'Остановить' : 'Начать приём';
  }


  /* ---------- webOS (luna) сервисы ---------- */

  function webOSService(uri, params, onSuccess, onFailure) {
    try {
      if (window.webOS && window.webOS.service) {
        window.webOS.service.request(uri, {
          params: params || {},
          onSuccess: onSuccess || function () {},
          onFailure: onFailure || function (err) {
            log('luna error ' + uri + ': ' + JSON.stringify(err || {}));
          }
        });
        return true;
      }
    } catch (e) {
      log('webOS service unavailable: ' + e.message);
    }
    return false;
  }

  function closeApp() {
    webOSService('luna://com.webos.applicationManager', {
      id: CONFIG.appId
    });
  }

  /* webOS remote: BACK / EXIT кнопка пульта */
  document.addEventListener('keydown', function (e) {
    if (e.key === 'Backspace' || e.key === 'Escape' || e.keyCode === 27 || e.keyCode === 461) {
      e.preventDefault();
      stop();
      closeApp();
    }
  });

  /* ---------- WebRTC ---------- */

  function createPeerConnection() {
    pc = new RTCPeerConnection({ iceServers: CONFIG.iceServers });

    pc.addTransceiver('audio', { direction: 'recvonly' });
    const transceiver = pc.addTransceiver('video', { direction: 'recvonly' });
    if (transceiver.setCodecPreferences && RTCRtpReceiver.getCapabilities) {
      const codecs = RTCRtpReceiver.getCapabilities('video').codecs;
      const preferred = codecs.filter(c => c.mimeType.toLowerCase() === 'video/h264');
      if (preferred.length) {
        transceiver.setCodecPreferences(preferred.concat(codecs.filter(c => !preferred.includes(c))));
      }
    }

    pc.onicecandidate = function (e) {
      if (e.candidate && ws && ws.readyState === WebSocket.OPEN) {
        ws.send(JSON.stringify({ type: 'candidate', candidate: e.candidate }));
      }
    };

    pc.oniceconnectionstatechange = function () {
      log('ICE: ' + (pc ? pc.iceConnectionState : '—'));
    };

    pc.onconnectionstatechange = function () {
      if (!pc) return;
      log('Connection: ' + pc.connectionState);
      if (pc.connectionState === 'connected' && !video.paused) {
        setStatus('Идёт трансляция', 'connected');
      } else if (pc.connectionState === 'failed' || pc.connectionState === 'disconnected') {
        setStatus('Соединение потеряно', 'error');
      }
    };

    const stream = new MediaStream();
    pc.ontrack = function (e) {
      stream.addTrack(e.track);
      if (video.srcObject !== stream) video.srcObject = stream;
      video.muted = false;
      video.play().catch(function () {
        setStatus('Нажмите OK для воспроизведения со звуком', 'idle');
      });
    };

    return pc;
  }

  function sendSignaling(msg) {
    if (ws && ws.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify(msg));
    }
  }

  /* ---------- Сигнализация (WebSocket) ---------- */

  function connectSignaling(url, onOpen) {
    if (ws) {
      try { ws.close(); } catch (e) {}
      ws = null;
    }

    ws = new WebSocket(url);

    ws.onopen = function () {
      log('Сигнальная связь установлена');
      setStatus('Готов. Ждём отправителя...', 'idle');
      ws.send(JSON.stringify({
        type: 'join',
        role: 'receiver',
        device: 'Konka q55 webOS',
        app: CONFIG.appId
      }));
      if (typeof onOpen === 'function') onOpen();
    };

    ws.onmessage = function (e) {
      var msg;
      try {
        msg = JSON.parse(e.data);
      } catch (err) {
        return;
      }

      switch (msg.type) {
        case 'offer':
          handleOffer(msg);
          break;
        case 'answer':
          handleAnswer(msg);
          break;
        case 'candidate':
          handleCandidate(msg);
          break;
        case 'bye':
          log('Отправитель завершил сеанс');
          stop();
          break;
        case 'error':
          setStatus('Ошибка сигнализации: ' + (msg.message || ''), 'error');
          break;
        default:
          // игнорируем служебные сообщения посредника
          break;
      }
    };

    ws.onerror = function () {
      setStatus('Ошибка сигнального сервера', 'error');
    };

    ws.onclose = function () {
      log('Сигнальная связь разорвана');
      ws = null;
      if (started) {
        setStatus('Сервер сигнализации недоступен', 'error');
        setControls(false);
        started = false;
      }
    };
  }

  async function initiateOffer() {
    if (!pc) createPeerConnection();
    try {
      // receiver инициирует вызов: шлёт offer, ждёт answer от отправителя.
      const offer = await pc.createOffer({ offerToReceiveVideo: true });
      await pc.setLocalDescription(offer);
      sendSignaling({ type: 'offer', sdp: pc.localDescription });

      setStatus('Вызов отправлен. Ожидание ответа...', 'calling');
      started = true;
      setControls(true);
    } catch (err) {
      log('initiateOffer error: ' + err);
      setStatus('Ошибка отправки offer', 'error');
    }
  }

  async function handleOffer(msg) {
    if (!pc) createPeerConnection();
    try {
      await pc.setRemoteDescription({ type: 'offer', sdp: msg.sdp });
      const answer = await pc.createAnswer();
      await pc.setLocalDescription(answer);
      sendSignaling({ type: 'answer', sdp: pc.localDescription });
      setStatus('Соединение устанавливается...', 'calling');
    } catch (err) {
      log('handleOffer error: ' + err);
      setStatus('Ошибка приёма вызова', 'error');
    }
  }

  async function handleAnswer(msg) {
    if (!pc) return;
    try {
      await pc.setRemoteDescription({ type: 'answer', sdp: msg.sdp });
      log('Answer получен');
    } catch (err) {
      log('handleAnswer error: ' + err);
      setStatus('Ошибка установки соединения', 'error');
    }
  }

  async function handleCandidate(msg) {
    if (!pc || !msg.candidate) return;
    try {
      await pc.addIceCandidate(msg.candidate);
    } catch (err) {
      log('addIceCandidate error: ' + err);
    }
  }

  function stop() {
    started = false;
    if (pc) {
      try { pc.close(); } catch (e) {}
      pc = null;
    }
    video.srcObject = null;
    if (ws) {
      try { ws.close(); } catch (e) {}
      ws = null;
    }
    setControls(false);
    setStatus('Остановлено. Нажмите «Начать приём».', 'idle');
  }

  /* ---------- инициализация ---------- */

  function startReceiver() {
    if (started) {
      stop();
      return;
    }
    var url = wsUrlInput.value.trim() || CONFIG.defaultWsUrl;
    localStorage.setItem('questReceiverWsUrl', url);
    connectSignaling(url, initiateOffer);
  }

  btnStart.addEventListener('click', startReceiver);
  btnStop.addEventListener('click', stop);

  // Восстановить последнее использованное соединение
  var saved = localStorage.getItem('questReceiverWsUrl');
  if (saved) wsUrlInput.value = saved;
  wsUrlInput.value = wsUrlInput.value.trim() || CONFIG.defaultWsUrl;

  setStatus('Укажите адрес сервера и нажмите «Начать приём».', 'idle');

  // Автоподключение при запуске: ТВ сам инициирует вызов (отправляет offer).
  if (saved) setTimeout(startReceiver, 600);

  // Попытка показать IP ТВ (webOS). Если сервис недоступен — оставим «—».
  webOSService('luna://com.webos.service.networkstatus', {}, function (res) {
    if (res && res.gatewayip) {
      tvIpEl.textContent = res.gatewayip || '—';
    }
  });

})();
