// Сигнальный сервер для Quest Cast Receiver (webOS TV).
// Посредник между приёмником (на ТВ) и отправителем (Quest 3s с сideload-приложением
// или тестовый ПК-отправитель). Пересылает только SDP/ICE-сообщения; видеопоток
// идёт напрямую устройство→устройство в одной Wi-Fi.
//
// Запуск:
//   cd mediator
//   npm init -y
//   npm install ws
//   node server.js
//
// Порт: 8765

'use strict';

const WebSocket = require('ws');

const PORT = process.env.PORT || 8765;
const wss = new WebSocket.Server({ port: PORT });

let receiver = null;
let sender = null;

// Последний offer от приёмника, чтобы отправитель, подключившийся позже,
// тоже получил его при присоединении.
let pendingOffer = null;

// Куда пересылать сообщение: если она пришла от receiver, к sender; иначе — к receiver.
function relay(origin, data) {
  const target = origin.role === 'receiver' ? sender : receiver;
  if (target && target.readyState === WebSocket.OPEN) {
    target.send(JSON.stringify(data));
  }
}

wss.on('connection', function (ws) {
  ws.role = null;

  ws.on('message', function (raw) {
    var msg;
    try {
      msg = JSON.parse(raw);
    } catch (e) {
      return;
    }

    if (msg.role) {
      ws.role = msg.role;
      if (msg.role === 'receiver') {
        receiver = ws;
        pendingOffer = null;
      }
      if (msg.role === 'sender') sender = ws;
      console.log('[connect]', msg.role, 'joined');

      // Если присоединился отправитель, а приёмник уже прислал offer — пересылаем его.
      if (msg.role === 'sender' && pendingOffer) {
        try {
          ws.send(JSON.stringify(pendingOffer));
        } catch (e) {}
      }
    }

    if (ws !== receiver && ws !== sender) return;
    relay(ws, msg);

    // Запоминаем последний offer от приёмника для pozdnje подключившихся отправителей.
    if (msg.type === 'offer' && ws.role === 'receiver') {
      pendingOffer = msg;
    }
  });

  ws.on('close', function () {
    console.log('[disconnect]', ws.role || '?');
    if (ws === receiver) {
      pendingOffer = null;
      receiver = null;
    } else if (ws === sender) {
      sender = null;
      // Отправитель ушёл — закрываем сеанс приёмника.
      if (receiver && receiver.readyState === WebSocket.OPEN) {
        receiver.send(JSON.stringify({ type: 'bye' }));
      }
    }
  });

  ws.on('error', function (err) {
    console.error('[error]', err.message);
  });
});

console.log('Signaling server listening on ws://0.0.0.0:' + PORT);
