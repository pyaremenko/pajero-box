#!/usr/bin/env python3
"""Pack a raw app image (linked at 0x08002000) into a Hiworld .iap, reusing the header record of a stock .iap.

Record = 128 B obfuscated data + u16 seq + u8 percent + u8 last + u32 checksum.
obf[i] = (plain[i] + i + key[i & 3]) & 0xFF (key = header[132:136]);
checksum = sum of the record's first 33 little-endian u32 words (obfuscated data + seq/pct/last), mod 2^32;
percent = seq * 100 // N (integer). Verified: re-packing the decoded stock 3416-H1H2MT083A-250722 image gives a
byte-identical file (`--selftest`). The header record is copied as-is (its contents beyond the magic are not decoded).
Usage: python3 -I make_hiworld_iap.py stock.iap app.bin out.iap   |   --selftest stock.iap
"""
import struct, sys

REC = 136

def pack(header: bytes, img: bytes) -> bytes:
    key = header[132:136]
    img = img + b'\xFF' * (-len(img) % 128)
    n = len(img) // 128
    out = bytearray(header[:REC])
    for k in range(n):
        seq = k + 1
        data = bytes((img[k * 128 + i] + i + key[i & 3]) & 0xFF for i in range(128))
        body = data + struct.pack('<HBB', seq, seq * 100 // n, 1 if seq == n else 0)
        cs = sum(struct.unpack('<33I', body)) & 0xFFFFFFFF
        out += body + struct.pack('<I', cs)
    return bytes(out)

if __name__ == '__main__':
    sys.path.insert(0, __file__.rsplit('/', 1)[0])
    from decode_hiworld_iap import decode
    if sys.argv[1] == '--selftest':
        raw = open(sys.argv[2], 'rb').read()
        _, _, img = decode(raw)
        again = pack(raw[:REC], img)
        print('byte-identical' if again == raw else 'MISMATCH at %d' % next(
            i for i, (a, b) in enumerate(zip(again, raw)) if a != b))
        sys.exit(0 if again == raw else 1)
    stock, app, out = sys.argv[1:4]
    open(out, 'wb').write(pack(open(stock, 'rb').read()[:REC], open(app, 'rb').read()))
