"""Pack PNGs into .ico / .icns (stdlib only).
  pack_icons.py ico  OUT.ico  a.png b.png ...
  pack_icons.py icns OUT.icns type=file.png ...   (e.g. icp4=16.png)
"""
import struct, sys

def png_size(b):
    assert b[:8] == b"\x89PNG\r\n\x1a\n", "not a PNG"
    return struct.unpack(">II", b[16:24])

def ico(out, files):
    imgs = [open(f, "rb").read() for f in files]
    head = struct.pack("<HHH", 0, 1, len(imgs))
    off = 6 + 16 * len(imgs)
    entries = b""
    for b in imgs:
        w, h = png_size(b)
        entries += struct.pack("<BBBBHHII", w % 256, h % 256, 0, 0, 1, 32, len(b), off)
        off += len(b)
    open(out, "wb").write(head + entries + b"".join(imgs))

def icns(out, pairs):
    body = b""
    for p in pairs:
        t, f = p.split("=", 1)
        d = open(f, "rb").read()
        png_size(d)
        body += t.encode("ascii") + struct.pack(">I", len(d) + 8) + d
    open(out, "wb").write(b"icns" + struct.pack(">I", len(body) + 8) + body)

if __name__ == "__main__":
    kind, out, rest = sys.argv[1], sys.argv[2], sys.argv[3:]
    {"ico": ico, "icns": icns}[kind](out, rest)
