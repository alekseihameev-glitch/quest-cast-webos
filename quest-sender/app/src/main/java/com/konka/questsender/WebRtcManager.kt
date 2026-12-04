package com.konka.questsender

import android.content.Context
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.webrtc.*

class WebRtcManager(
    private val context: Context,
    private val wsUrl: String,
    private val listener: Listener
) {

    interface Listener {
        fun onState(text: String)
        fun onMessageToSend(json: JSONObject)
        fun onError(msg: String)
    }

    private val TAG = "WebRtcManager"
    private val factory: PeerConnectionFactory
    private var pc: PeerConnection? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var ws: WebSocket? = null
    private var eglBase: EglBase? = null

    init {
        val initOpts = PeerConnectionFactory.InitializationOptions.builder(context)
            .setEnableInternalTracer(false)
            .createInitializationOptions()
        PeerConnectionFactory.initialize(initOpts)

        eglBase = EglBase.create()
        factory = PeerConnectionFactory.builder()
            .setOptions(PeerConnectionFactory.Options())
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase!!.eglBaseContext, true, false))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase!!.eglBaseContext))
            .createPeerConnectionFactory()
    }

    private var textureHelper: SurfaceTextureHelper? = null

    fun start(capturer: VideoCapturer) {


        val sth = SurfaceTextureHelper.create("CaptureThread", eglBase!!.eglBaseContext)
        textureHelper = sth
        videoSource = factory.createVideoSource(true)
        capturer.initialize(sth, context, videoSource!!.capturerObserver)
        capturer.startCapture(1280, 720, 30)
        videoTrack = factory.createVideoTrack("100", videoSource!!)

        val config = PeerConnection.RTCConfiguration(emptyList())
        pc = factory.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onSignalingChange(p0: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(p0: PeerConnection.IceConnectionState?) {
                listener.onState("ICE: $p0")
                if (p0 == PeerConnection.IceConnectionState.CONNECTED) {
                    listener.onState("Соединение с ТВ установлено — видеопоток идёт")
                }
            }
            override fun onIceGatheringChange(p0: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidate(candidate: IceCandidate?) {
                candidate?.let {
                    val json = JSONObject()
                    json.put("type", "candidate")
                    val c = JSONObject()
                    c.put("sdpMid", it.sdpMid ?: "")
                    c.put("sdpMLineIndex", it.sdpMLineIndex)
                    c.put("candidate", it.sdp)
                    json.put("candidate", c)
                    listener.onMessageToSend(json)
                }
            }
            override fun onIceCandidatesRemoved(p0: Array<IceCandidate>?) {}
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onRemoveStream(stream: MediaStream?) {}
            override fun onAddStream(p0: MediaStream?) {}
            override fun onDataChannel(p0: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
        })

        pc!!.addTrack(videoTrack!!, listOf("stream0"))
        connectSignaling()
        listener.onState("Готов. Ожидание вызова от приёмника (webOS ТВ)…")
    }

    private fun connectSignaling() {
        val client = OkHttpClient()
        val request = Request.Builder().url(wsUrl).build()

        ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                listener.onState("Сигнальная связь установлена")
                val json = JSONObject()
                json.put("type", "join")
                json.put("role", "sender")
                json.put("device", "Quest 3")
                webSocket.send(json.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val msg = JSONObject(text)
                    when (msg.getString("type")) {
                        "offer" -> handleOffer(msg.optJSONObject("sdp")?.getString("sdp") ?: msg.getString("sdp"))
                        "answer" -> listener.onState("Answer получен (приёмник уже должен иметь локальный SDP)")
                        "candidate" -> handleCandidate(msg.getJSONObject("candidate"))
                        "bye" -> {
                            listener.onState("Приёмник завершил сеанс")
                            context.stopService(android.content.Intent(context, CaptureService::class.java))
                        }
                        "error" -> listener.onError(msg.optString("message", "ошибка сигнализации"))
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Некорректное сигнальное сообщение", e)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                listener.onError("Ошибка WebSocket: ${t.message}")
            }
        })
    }

    private fun handleOffer(sdp: String) {
        listener.onState("Получен offer от приёмника")
        pc?.setRemoteDescription(
            object : SdpObserver {
                override fun onCreateSuccess(p0: SessionDescription?) {}
                override fun onSetSuccess() {
                    pc?.createAnswer(object : SdpObserver {
                        override fun onCreateSuccess(d: SessionDescription?) {
                            pc?.setLocalDescription(object : SdpObserver {
                                override fun onCreateSuccess(p0: SessionDescription?) {}
                                override fun onSetSuccess() {
                                    val json = JSONObject()
                                    json.put("type", "answer")
                                    json.put("sdp", d!!.description)
                                    listener.onMessageToSend(json)
                                    listener.onState("Answer отправлен приёмнику")
                                }
                                override fun onCreateFailure(e: String?) {
                                    listener.onError("setLocalDescription(answer): $e")
                                }
                                override fun onSetFailure(e: String?) {
                                    listener.onError("setLocalDescription(answer) set: $e")
                                }
                            }, d)
                        }
                        override fun onSetSuccess() {}
                        override fun onCreateFailure(e: String?) {
                            listener.onError("createAnswer: $e")
                        }
                        override fun onSetFailure(e: String?) {
                            listener.onError("createAnswer set: $e")
                        }
                    },
                    MediaConstraints())
                }
                override fun onCreateFailure(e: String?) {
                    listener.onError("setRemoteDescription(offer): $e")
                }
                override fun onSetFailure(e: String?) {
                    listener.onError("setRemoteDescription(offer) set: $e")
                }
            }, SessionDescription(SessionDescription.Type.OFFER, sdp))
    }

    private fun handleCandidate(c: JSONObject) {
        val cand = IceCandidate(
            c.optString("sdpMid"),
            c.optInt("sdpMLineIndex", 0),
            c.optString("candidate")
        )
        pc?.addIceCandidate(cand)
    }

    fun sendJson(json: JSONObject) {
        ws?.send(json.toString())
    }

    fun close() {
        pc?.dispose()
        pc = null
        videoTrack?.dispose()
        videoTrack = null
        videoSource?.dispose()
        videoSource = null
        textureHelper?.dispose()
        factory.dispose()
        eglBase?.release()
        ws?.close(1000, null)
        ws = null
        listener.onState("Сессия завершена")
    }
}
