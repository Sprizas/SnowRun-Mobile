"""Feed original presentation timestamps to RocketReplay. Example in README."""
import argparse
import struct
import sys
import av
import cv2

parser = argparse.ArgumentParser()
parser.add_argument("video")
parser.add_argument("--crop", type=int, nargs=4, metavar=("X", "Y", "W", "H"))
parser.add_argument("--interval", type=int, default=360, help="milliseconds, 0 to inspect every frame")
options = parser.parse_args()
cv2.setNumThreads(1)
with av.open(options.video) as source:
    stream = source.streams.video[0]
    stream.codec_context.thread_count = 3
    x, y, w, h = options.crop or (0, 0, stream.codec_context.width, stream.codec_context.height)
    if min(x, y) < 0 or w <= h or h <= 0 or x+w > stream.codec_context.width or y+h > stream.codec_context.height:
        parser.error("Choose a landscape crop inside the recording")
    next_sample = 0
    for frame in source.decode(stream):
        timestamp = round(1000 * frame.pts * frame.time_base)
        if timestamp < next_sample:
            continue
        next_sample = timestamp + options.interval
        image = frame.to_ndarray(format="bgr24")[y:y+h, x:x+w]
        resized = cv2.resize(image, (678, 305), interpolation=cv2.INTER_LINEAR)
        sys.stdout.buffer.write(struct.pack(">qf", timestamp, 0.45*w/h))
        sys.stdout.buffer.write(resized.tobytes())
