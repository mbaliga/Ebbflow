"""Makes the four soft notes of the four rooms: a short pluck each, a little higher from left to right."""
import math, struct, sys, wave
RATE = 22050
for i, hz in enumerate((523.25, 659.25, 783.99, 987.77)):
    n = int(RATE * .11); out = bytearray()
    for t in range(n):
        s = t / RATE; rise = min(1, s / .003); fall = math.exp(-s * 38) * min(1, (n - t) / (RATE * .01))
        v = math.sin(2 * math.pi * hz * s) + .35 * math.sin(4 * math.pi * hz * s) * math.exp(-s * 60) + .12 * math.sin(6 * math.pi * hz * s) * math.exp(-s * 90)
        out += struct.pack("<h", int(v / 1.47 * rise * fall * 0.42 * 32767))
    with wave.open(f"{sys.argv[1]}/room{i}.wav", "wb") as w: w.setnchannels(1); w.setsampwidth(2); w.setframerate(RATE); w.writeframes(bytes(out))
