#!/usr/bin/env python3
"""Apply the Pajero Box patch to the stock Hiworld MT08 image and pack a flashable .iap.

  python3 -I patch.py STOCK.iap patch.bin OUT.iap [--bin OUT_IMAGE.bin]

- decodes STOCK.iap (must be 3416-H1H2MT083A-250722, sha256 checked),
- checks that every byte we replace is the expected stock instruction,
- appends patch.bin at 0x08007580 (end of the stock image), writes the two BL hooks,
- packs with the stock header record (tools/hiworld_iap/make_hiworld_iap.py) and verifies the result by
  decoding it again.
"""
import hashlib, struct, sys, os
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, '../../tools/hiworld_iap'))
from decode_hiworld_iap import decode          # noqa: E402
from make_hiworld_iap import pack, REC          # noqa: E402

STOCK_SHA256 = '2a483f5f'                       # prefix of the stock file sha256
APP = 0x08002000
PATCH_AT = 0x08007580
HOOKS = {   # address: (stock bytes, symbol)
    0x080032C4: (bytes.fromhex('69786868'), 'hook_rx'),     # ldrb r1,[r5,#1]; ldr r0,[r5,#4]
    0x08004794: (bytes.fromhex('05f1dc05'), 'hook_base'),   # add.w r5,r5,#220
    0x080031F8: (bytes.fromhex('01f0a4f9'), 'hook_tick'),   # bl 0x08004544 (main-loop tick, v4)
    0x080031BE: (bytes.fromhex('01f03cf9'), 'hook_boot'),   # bl 0x0800443A (end of init, v4)
}
PATCH_END = 0x0801F400           # v4 settings page (patch code must stay below it)
VERSION_AT = 0x080035F8          # 17-char version string, sent at boot as 5A A5 11 F0 <str> CS (fixed length 0x11)
STOCK_VERSION = b'H1H2MT083A-250722'

STOCK_CHECK = {  # extra context that must match (literal pools the patch relies on)
    0x080047D0: bytes.fromhex('3d110020'),   # scheduler state 0x2000113D
    0x080047D4: bytes.fromhex('58110020'),   # amp frame table 0x20001158
    0x080074A4: bytes.fromhex('1b0200002915002029150020'),  # RX table entry: cmd 1B len 2 buf 0x20001529
    0x08004724: bytes.fromhex('2a48162181700321'),           # scheduler init: n_startup 22, n_cyclic 3
    # v4
    0x08002CF8: bytes.fromhex('961b0020'),   # amp USART context 0x20001B96 (TX buf +0, RX ring +0x99, head +0x161)
    0x08002A00: bytes.fromhex('70b5bc4e40f22551'),           # amp USART IRQ: RX byte -> ring (head +0x161, 200 B)
    0x080035EC: bytes.fromhex('a8130020'),   # head-unit USART context 0x200013A8 - 0x96 = TX buffer 0x20001312
    0x08002932: bytes.fromhex('012240f22771'),               # start head-unit TX (TXE interrupt on)
    0x08003574: bytes.fromhex('f8b52a49'),                   # stock head-unit sender: waits for TX not busy (+0x98)
    0x08004544: bytes.fromhex('00b5fff78cff'),               # amp RX parser wrapper (called by hook_tick)
    0x0800443A: bytes.fromhex('10b5fff7fcff'),               # amp USART init (called by hook_boot)
    0x08002E50: bytes.fromhex('00f80108'),   # stock settings page 0x0801F800 (ours is the page below it)
}

def bl(src, dst):
    off = dst - (src + 4)
    assert -(1 << 24) <= off < (1 << 24) and off % 2 == 0
    s = (off >> 24) & 1
    i1, i2 = (off >> 23) & 1, (off >> 22) & 1
    j1, j2 = (~i1 ^ s) & 1, (~i2 ^ s) & 1
    imm10, imm11 = (off >> 12) & 0x3FF, (off >> 1) & 0x7FF
    return struct.pack('<HH', 0xF000 | (s << 10) | imm10, 0xD000 | (j1 << 13) | (j2 << 11) | imm11)

def syms(elf_map):
    out = {}
    for line in open(elf_map):
        p = line.split()
        if len(p) == 3 and p[2] in ('hook_rx', 'hook_base', 'hook_tick', 'hook_boot', 'pjb_apply'):
            out[p[2]] = int(p[0], 16)
    return out

def build(stock_iap, patch_bin, sym_file, version=None):
    raw = open(stock_iap, 'rb').read()
    if not hashlib.sha256(raw).hexdigest().startswith(STOCK_SHA256):
        sys.exit('not the stock 3416-H1H2MT083A-250722.iap')
    _, _, img = decode(raw)
    img = bytearray(img)
    def at(a, n): return bytes(img[a - APP:a - APP + n])
    for a, (want, _) in HOOKS.items():
        assert at(a, 4) == want, 'hook site 0x%08X: %s' % (a, at(a, 4).hex())
    for a, want in STOCK_CHECK.items():
        assert at(a, len(want)) == want, 'stock check 0x%08X: %s' % (a, at(a, len(want)).hex())
    end = len(img)
    assert APP + end <= PATCH_AT, 'stock image overlaps the patch area'
    assert all(b == 0 for b in img[0x557A:end]), 'stock tail not empty'
    p = open(patch_bin, 'rb').read()
    s = syms(sym_file)
    img += b'\x00' * (PATCH_AT - APP - len(img))
    img += p
    assert APP + len(img) <= PATCH_END, 'patch reaches the settings page'
    # the stock image must not reference our settings page (only its own 0x0801F800)
    assert struct.pack('<I', PATCH_END) not in bytes(img[:end]), 'stock code uses 0x0801F400'
    for a, (_, name) in HOOKS.items():
        img[a - APP:a - APP + 4] = bl(a, s[name])
    assert at(VERSION_AT, 17) == STOCK_VERSION, 'version string not found'
    if version:
        v = version.encode('ascii')
        # keep the model prefix and the length: Teyes/Hiworld tools may identify the box by it
        assert len(v) == 17 and v[:11] == STOCK_VERSION[:11] and all(0x20 < c < 0x7F for c in v), version
        img[VERSION_AT - APP:VERSION_AT - APP + 17] = v
    return raw, bytes(img)

if __name__ == '__main__':
    stock, pbin, out = sys.argv[1:4]
    ver = sys.argv[sys.argv.index('--version') + 1] if '--version' in sys.argv else None
    raw, img = build(stock, pbin, pbin.replace('.bin', '.sym'), ver)
    iap = pack(raw[:REC], img)
    _, _, back = decode(iap)
    assert back[:len(img)] == img and all(b == 0xFF for b in back[len(img):]), 'repack mismatch'
    open(out, 'wb').write(iap)
    if '--bin' in sys.argv:
        open(sys.argv[sys.argv.index('--bin') + 1], 'wb').write(img)
    print('version string: %s' % img[VERSION_AT - APP:VERSION_AT - APP + 17].decode())
    print('%s: image %d B (stock 21888 + patch %d B), %d records, sha256 %s' % (
        out, len(img), len(img) - 0x5580, len(iap) // REC, hashlib.sha256(iap).hexdigest()[:16]))
