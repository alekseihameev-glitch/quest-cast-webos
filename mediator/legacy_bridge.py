import asyncio
import json
import logging
import os
import tempfile
import uuid
from fractions import Fraction
from pathlib import Path

import av
from aiohttp import web
from aiortc import RTCConfiguration, RTCPeerConnection, RTCSessionDescription
from aiortc.sdp import candidate_from_sdp
from websockets.asyncio.client import connect

PC_IP = os.environ["PC_IP"]
TV_IP = os.environ["TV_IP"]
sessions = {}


async def encode(tracks, directory, tv, session):
    playlist = directory / "live.m3u8"
    options = {"hls_time": "1", "hls_list_size": "6",
               "hls_flags": "delete_segments+temp_file", "max_interleave_delta": "250000"}
    with av.open(str(playlist), "w", format="hls", options=options) as mux:
        video = mux.add_stream("libx264", rate=30)
        video.width, video.height = 1280, 720
        video.pix_fmt = "yuv420p"
        video.codec_context.time_base = Fraction(1, 90000)
        video.options = {"preset": "ultrafast", "tune": "zerolatency",
                         "profile": "baseline", "crf": "23", "maxrate": "3500k",
                         "bufsize": "3500k", "sc_threshold": "0", "g": "300"}
        if "audio" in tracks:
            audio = mux.add_stream("aac", rate=48000)
            audio.layout = "stereo"
            audio.bit_rate = 128000
        first = {}
        last_second = -1
        announced = False
        origin = asyncio.get_running_loop().time()
        pending = {asyncio.create_task(track.recv()): kind for kind, track in tracks.items()}
        try:
            while True:
                done, _ = await asyncio.wait(pending, return_when=asyncio.FIRST_COMPLETED)
                for task in done:
                    kind = pending.pop(task)
                    frame = task.result()
                    pending[asyncio.create_task(tracks[kind].recv())] = kind
                    now = asyncio.get_running_loop().time() - origin
                    stamp = float(frame.pts * frame.time_base)
                    elapsed = stamp - first.setdefault(kind, stamp - now)
                    if kind == "video":
                        frame = frame.reformat(width=1280, height=720, format="yuv420p")
                        frame.time_base = Fraction(1, 90000)
                        frame.pts = round(elapsed * 90000)
                        second = int(elapsed)
                        frame.pict_type = 1 if second != last_second else 0
                        last_second = second
                        packets = video.encode(frame)
                    else:
                        frame.pts = round(elapsed * frame.sample_rate)
                        frame.time_base = Fraction(1, frame.sample_rate)
                        packets = audio.encode(frame)
                    for packet in packets:
                        mux.mux(packet)
                if not announced and playlist.exists() and playlist.read_text().count("#EXTINF") >= 3:
                    await tv.send_str(f"http://{PC_IP}:8766/{session}/live.m3u8")
                    announced = True
        finally:
            for task in pending:
                task.cancel()
            await asyncio.gather(*pending, return_exceptions=True)


async def receive(request):
    tv = web.WebSocketResponse(heartbeat=20)
    await tv.prepare(request)
    pc = RTCPeerConnection(RTCConfiguration(iceServers=[]))
    for kind in ("video", "audio"):
        pc.addTransceiver(kind, direction="recvonly")
    tracks = {}
    pc.on("track", lambda track: tracks.update({track.kind: track}))
    answered = asyncio.Event()

    async def signal():
        async with connect("ws://127.0.0.1:8765", proxy=None) as ws:
            await pc.setLocalDescription(await pc.createOffer())
            await ws.send(json.dumps({"type": "join", "role": "receiver"}))
            await ws.send(json.dumps({"type": "offer", "sdp": pc.localDescription.sdp}))
            await tv.send_str("READY")
            async for raw in ws:
                msg = json.loads(raw)
                if msg["type"] == "answer":
                    await pc.setRemoteDescription(RTCSessionDescription(msg["sdp"], "answer"))
                    answered.set()
                elif msg["type"] == "candidate":
                    item = msg["candidate"]
                    candidate = candidate_from_sdp(item["candidate"].removeprefix("candidate:"))
                    candidate.sdpMid = item["sdpMid"]
                    candidate.sdpMLineIndex = item["sdpMLineIndex"]
                    await pc.addIceCandidate(candidate)
                elif msg["type"] == "bye":
                    return

    async def playback():
        await answered.wait()
        session = uuid.uuid4().hex
        with tempfile.TemporaryDirectory() as folder:
            sessions[session] = Path(folder)
            try:
                await encode(tracks, Path(folder), tv, session)
            finally:
                del sessions[session]

    async def watch():
        async for _ in tv:
            pass

    tasks = [asyncio.create_task(fn()) for fn in (playback, watch, signal)]
    try:
        done, _ = await asyncio.wait(tasks, return_when=asyncio.FIRST_COMPLETED)
        for task in done:
            task.result()
    finally:
        for task in tasks:
            task.cancel()
        await asyncio.gather(*tasks, return_exceptions=True)
        await pc.close()
        await tv.close()
    return tv


async def segment(request):
    folder = sessions.get(request.match_info["session"])
    name = request.match_info["name"]
    if not folder or not (folder / name).is_file():
        raise web.HTTPNotFound()
    mime = "application/vnd.apple.mpegurl" if name.endswith(".m3u8") else "video/mp2t"
    return web.Response(body=(folder / name).read_bytes(), content_type=mime,
                        headers={"Cache-Control": "no-store", "Access-Control-Allow-Origin": "*"})


@web.middleware
async def restrict(request, handler):
    if request.remote != TV_IP:
        raise web.HTTPForbidden()
    return await handler(request)


if __name__ == "__main__":
    logging.basicConfig(level=logging.INFO)
    app = web.Application(middlewares=[restrict])
    app.router.add_get("/", receive)
    app.router.add_get(r"/{session}/{name:live(?:\.m3u8|[0-9]+\.ts)}", segment)
    web.run_app(app, host=PC_IP, port=8766, access_log=None)
