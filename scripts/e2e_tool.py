"""Small helpers for scripts/e2e.sh. Reads adb output only; changes nothing.

  covers            stdin: `dumpsys window windows`. Prints QuietPhone's visible covers as "l t r b" lines.
  button r g b      stdin: a PNG screenshot. Prints the centre "x y" of the biggest patch of that colour.
  alerts            stdin: QuietPhone's alerts.xml. Prints the alert log, one alert per line.
"""
import re, struct, sys, zlib, html


def covers(text):
    for block in re.split(r"\n\s*Window #\d+ ", text):
        if "package=com.quietphone.app" in block and "ty=ACCESSIBILITY_OVERLAY" in block and "mViewVisibility=0x0" in block:
            m = re.search(r"\bframe=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", block)
            if m:
                print(*m.groups())


def pixels(data):
    assert data[:8] == b"\x89PNG\r\n\x1a\n"
    pos, idat, w = 8, b"", 0
    while pos < len(data):
        n, kind = struct.unpack(">I4s", data[pos:pos + 8])
        body = data[pos + 8:pos + 8 + n]
        if kind == b"IHDR":
            w, h, depth, ctype = struct.unpack(">IIBB", body[:10])
            bpp = {6: 4, 2: 3}[ctype]
        elif kind == b"IDAT":
            idat += body
        pos += 12 + n
    raw, stride, prev, out = zlib.decompress(idat), w * bpp, bytearray(w * bpp), []
    i = 0
    for _ in range(h):
        f, line = raw[i], bytearray(raw[i + 1:i + 1 + stride]); i += 1 + stride
        for x in range(stride):
            a = line[x - bpp] if x >= bpp else 0
            b = prev[x]; c = prev[x - bpp] if x >= bpp else 0
            if f == 1: line[x] = (line[x] + a) & 255
            elif f == 2: line[x] = (line[x] + b) & 255
            elif f == 3: line[x] = (line[x] + (a + b) // 2) & 255
            elif f == 4:
                p = a + b - c; pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                line[x] = (line[x] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255
        out.append(bytes(line)); prev = line
    return w, bpp, out


def button(r, g, b, data):
    w, bpp, rows = pixels(data)
    hits = []
    for y in range(0, len(rows), 4):
        row = rows[y]
        for x in range(0, w, 4):
            p = row[x * bpp:x * bpp + 3]
            if abs(p[0] - r) < 6 and abs(p[1] - g) < 6 and abs(p[2] - b) < 6:
                hits.append((x, y))
    if len(hits) < 20:
        return
    # The biggest run of matching rows: the button, not a stray pixel.
    ys = sorted({y for _, y in hits}); groups, cur = [], [ys[0]]
    for y in ys[1:]:
        if y - cur[-1] <= 8: cur.append(y)
        else: groups.append(cur); cur = [y]
    groups.append(cur)
    best = max(groups, key=len)
    xs = [x for x, y in hits if best[0] <= y <= best[-1]]
    print((min(xs) + max(xs)) // 2, (best[0] + best[-1]) // 2)


def alerts(text):
    m = re.search(r'<string name="log">(.*?)</string>', text, re.S)
    if m:
        print(html.unescape(m.group(1)))


if __name__ == "__main__":
    cmd = sys.argv[1]
    if cmd == "covers": covers(sys.stdin.read())
    elif cmd == "button": button(*map(int, sys.argv[2:5]), sys.stdin.buffer.read())
    elif cmd == "alerts": alerts(sys.stdin.read())
