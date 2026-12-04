import asyncio
import base64
import io
import json
import logging
import os

from aiortc import RTCConfiguration, RTCPeerConnection, RTCSessionDescription
from aiortc.sdp import candidate_from_sdp
from websockets.asyncio.client import connect
from websockets.asyncio.server import serve


async def receive(tv):
    if tv.remote_address[0] != os.environ["TV_IP"]:
        await tv.close(1008)
        return
    pc = RTCPeerConnection(RTCConfiguration(iceServers=[]))
    pc.addTransceiver("video", direction="recvonly")
    track = asyncio.get_running_loop().create_future()
    pc.on("track", track.set_result)
    ready = asyncio.Event()
    ready.set()

    async def playback():
        source = await track
        while True:
            frame = await source.recv()
            # Drop stale frames while the television decodes the last JPEG.
            if ready.is_set():
                ready.clear()
                image = io.BytesIO()
                frame.to_image().save(image, "JPEG", quality=78)
                await tv.send(base64.b64encode(image.getvalue()).decode("ascii"))

    async def acknowledgments():
        async for message in tv:
            if message == "next":
                ready.set()

    async def signal():
        async with connect("ws://127.0.0.1:8765", proxy=None) as ws:
            await pc.setLocalDescription(await pc.createOffer())
            await ws.send(json.dumps({"type": "join", "role": "receiver"}))
            await ws.send(json.dumps({"type": "offer", "sdp": pc.localDescription.sdp}))
            await tv.send("READY")
            async for raw in ws:
                msg = json.loads(raw)
                if msg["type"] == "answer":
                    await pc.setRemoteDescription(RTCSessionDescription(msg["sdp"], "answer"))
                elif msg["type"] == "candidate":
                    item = msg["candidate"]
                    candidate = candidate_from_sdp(item["candidate"].removeprefix("candidate:"))
                    candidate.sdpMid = item["sdpMid"]
                    candidate.sdpMLineIndex = item["sdpMLineIndex"]
                    await pc.addIceCandidate(candidate)
                elif msg["type"] == "bye":
                    return

    tasks = [asyncio.create_task(fn()) for fn in (playback, acknowledgments, signal)]
    try:
        done, _ = await asyncio.wait(tasks, return_when=asyncio.FIRST_COMPLETED)
        for task in done:
            task.result()
    finally:
        for task in tasks:
            task.cancel()
        await asyncio.gather(*tasks, return_exceptions=True)
        await pc.close()


async def main():
    async with serve(receive, os.environ["PC_IP"], 8766, compression=None):
        await asyncio.Future()


if __name__ == "__main__":
    logging.basicConfig(level=logging.INFO)
    asyncio.run(main())
