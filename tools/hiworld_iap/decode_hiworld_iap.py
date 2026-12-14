#!/usr/bin/env python3
"""Decode a Hiworld .iap canbox image to a raw flash image (static, no execution).

Layout (cf. github.com/latonita/hiworld-custom-canbox docs/hiworld-iap-format.md):
136-byte records; record 0 = header (magic, family tag, 4-byte key at +132);
records 1..N = 128 B data + 8 B trailer (u16 seq, u8 percent, u8 last, u32 checksum).
Obfuscation: plain[i] = (c[i] - i - key[i & 3]) & 0xFF, i = offset inside the record.
Run with `python3 -I decode_hiworld_iap.py in.iap out.bin`.
"""
import struct, sys

REC = 136

def decode(data: bytes):
    key = data[132:136]
    out = bytearray()
    seqs = []
    for off in range(REC, len(data) - REC + 1, REC):
        rec = data[off:off + REC]
        seq, pct, last, csum = struct.unpack_from('<HBBI', rec, 128)
        seqs.append(seq)
        out += bytes((rec[i] - i - key[i & 3]) & 0xFF for i in range(128))
        if last:
            break
    return key, seqs, bytes(out)

if __name__ == '__main__':
    raw = open(sys.argv[1], 'rb').read()
    key, seqs, img = decode(raw)
    open(sys.argv[2], 'wb').write(img)
    sp, rst = struct.unpack_from('<II', img, 0)
    print(f'key={key.hex()} records={len(seqs)} first_seq={seqs[0]} last_seq={seqs[-1]} '
          f'size={len(img)} SP=0x{sp:08x} Reset=0x{rst:08x}')
