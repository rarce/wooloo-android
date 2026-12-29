"""Draws a test image as Claude Code does (kitty graphics, Unicode placeholders) for each Enter. herdr-core only."""
import base64, struct, zlib
W, H, C, R = 1200, 600, 24, 6
row = lambda y: b"\0" + b"".join(bytes((x * 255 // W, y * 255 // H, 200 * ((x // 50 + y // 50) % 2))) for x in range(W))
chunk = lambda t, d: struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d))
png = (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", W, H, 8, 2, 0, 0, 0))
       + chunk(b"IDAT", zlib.compress(b"".join(map(row, range(H))))) + chunk(b"IEND", b""))
data = base64.b64encode(png).decode()
parts = [data[i:i + 4096] for i in range(0, len(data), 4096)]
marks = [chr(c) for c in (0x305, 0x30D, 0x30E, 0x310, 0x312, 0x33D)]


def draw():
    for i, p in enumerate(parts):
        keys = f"a=T,U=1,q=2,f=100,i=42,c={C},r={R}," if i == 0 else ""
        print(f"\x1b_G{keys}m={int(i < len(parts) - 1)};{p}\x1b\\", end="")
    print("╭" + "─" * C + "╮")
    for m in marks:
        print("│\x1b[38;5;42m" + "\U0010EEEE" + m + marks[0] + "\U0010EEEE" * (C - 1) + "\x1b[0m│")
    print("╰" + "─" * C + "╯")


print("Enter draws an image")
while True:
    input()
    draw()
