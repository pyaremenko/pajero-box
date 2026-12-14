#!/usr/bin/env python3
"""End-to-end test of the Pajero Box patch for the Hiworld MT08 canbox (fw/hiworld_mt08_patch).

Runs the stock image and the patched image side by side in emu/hiworld_f103 (unicorn STM32F103 model) and checks:
  1. no command -> the patched box is byte- and timing-identical to stock on both UARTs (amp bus + head unit);
  2. an ordinary 0x1B frame (like the stock Teyes screen sends) -> still identical to stock;
  3. 0x1B A0..A2 -> the cyclic `21 VV FF BB 00 CS` frame changes, volume capped at PATCH_MAX_VOL (35);
  4. 0x1B A3..A9 -> a 4th cyclic slot `23 ab cd ef gh CS` appears, ping / 2E / 21 keep their stock timing;
  5. 0x1B AF 5A -> back to the stock frames and the stock 3-slot cycle;
  6. fuzz: random 0x1B frames -> no CPU fault, every amp frame has a valid checksum, volume never above the cap,
     keep-alive ping never more than ~0.5 s apart, only known frame types on the bus;
  7. E0 (Teyes "enter bootloader") after patch activity -> same reaction as stock (flag 0xAA + reset request).

Usage: python -I tests/e2e_mt08_patch.py [--stock STOCK.iap] [--build]   (exit 77 = skipped: no stock file/unicorn)
"""
import argparse, os, random, subprocess, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(ROOT, 'emu/hiworld_f103'))
sys.path.insert(0, os.path.join(ROOT, 'tools/hiworld_iap'))
PATCH_DIR = os.path.join(ROOT, 'fw/hiworld_mt08_patch')
MAX_VOL = 45   # overridden by --max-vol (30 for the build-cap30 image)
TICK_MS = 2.0

fails = []


def check(cond, msg):
    print(('  ok   ' if cond else '  FAIL ') + msg)
    if not cond:
        fails.append(msg)


def frames(emu, since_ms=0.0, gap_ms=1.5):
    """Amp-bus frames as (t_ms, bytes), split on idle gaps (bytes of one frame are back to back)."""
    out, cur, t0, last = [], [], None, None
    for cyc, b in emu.out['U1']:
        t = cyc / emu_mod.CPU_HZ * 1e3
        if last is not None and t - last > gap_ms and cur:
            out.append((t0, bytes(cur)))
            cur = []
        if not cur:
            t0 = t
        cur.append(b & 0xFF)
        last = t
    if cur:
        out.append((t0, bytes(cur)))
    return [f for f in out if f[0] >= since_ms]


JITTER_US = 20   # hook_base adds ~15 instructions per cyclic frame (~0.2 us at 72 MHz); the emulator counts
                 # instructions in 200-instruction steps, so allow a few steps of difference


def same(a, b, uart):
    x, y = a.out[uart], b.out[uart]
    return [v for _, v in x] == [v for _, v in y] and all(
        abs(c1 - c2) / emu_mod.CPU_HZ * 1e6 <= JITTER_US for (c1, _), (c2, _) in zip(x, y))


def rf_ok(f):
    return len(f) >= 2 and ((0xFF - sum(f[:-1]) - (len(f) - 2)) & 0xFF) == f[-1]


def rf(*b):
    b = list(b)
    return bytes(b + [(0xFF - sum(b) - (len(b) - 1)) & 0xFF])


def now_ms(e):
    return e.cycles / emu_mod.CPU_HZ * 1e3


def new_emu(img):
    e = emu_mod.Emu(img)
    e.amp_frames = []
    return e


def last_of(e, hdr, since):
    fs = [f for t, f in frames(e, since) if f[0] == hdr]
    return fs[-1] if fs else None


def send(e, item, val, wait_ms=500):
    t = now_ms(e)
    e.send_hu(emu_mod.hu_frame(0x1B, [item, val]))
    e.run_ms(wait_ms)
    return t


def cycle_stats(e, since):
    fs = frames(e, since)
    by = {}
    for t, f in fs:
        by.setdefault(f[0], []).append(t)
    per = {h: [round(b - a) for a, b in zip(ts, ts[1:])] for h, ts in by.items()}
    return fs, per


PAGE = 0x0801F400


def status_frames(e, since_ms=0.0):
    """Head-unit frames 5A A5 18 7A d0..d23 CS (status v2, PJ5) after since_ms, as (t_ms, data)."""
    out, raw = [], [(c / emu_mod.CPU_HZ * 1e3, b & 0xFF) for c, b in e.out['U2']]
    bs = bytes(b for _, b in raw)
    i = bs.find(b'\x5a\xa5\x18\x7a')
    while i >= 0:
        fr = bs[i:i + 29]
        if len(fr) == 29 and (sum(fr[2:28]) - 1) & 0xFF == fr[28] and raw[i][0] >= since_ms:
            out.append((raw[i][0], fr[4:28]))
        i = bs.find(b'\x5a\xa5\x18\x7a', i + 1)
    return out


def boot_with_flash(img, page):
    e = new_emu(img)
    e.uc.mem_write(PAGE, page)
    return e


def v4_tests(stock_v, patched):
    print('[8] v4 read-back: status frame 0x7A, amp state query 28 00')
    p = new_emu(patched)
    p.run_ms(2500)
    for item, val in ((0xA0, 22), (0xA1, 0x0D), (0xA2, 0x09), (0xA6, 3)):
        send(p, item, val, 60)
    t = now_ms(p); p.run_ms(3000)
    st = status_frames(p, t)
    check(len(st) >= 2 and all(890 <= b - a <= 1100 for (a, _), (b, _) in zip(st, st[1:])),
          'status frame about once a second (%d frames)' % len(st))
    d = st[-1][1] if st else bytes(12)
    check(d[0] == 2 and d[1] & 0x23 == 0x23, 'status v2: amp alive, active (flags 0x%02X)' % d[1])
    check(list(d[12:22]) == [22, 0x0D, 0x09, 0, 0, 0, 3, 0, 0, 0] and d[22] | d[23] << 8 == 0x47,
          'v5: stored settings in the status frame (A0 22 A1 0D A2 09 A6 3, mask 0x0047): %s' % d[12:24].hex(' '))
    check(d[1] & 2 and list(d[2:5]) == [22, 0x0D, 0x09], 'amp state read back: vol 22, fader 0D, balance 09 (%s)' % d[2:6].hex(' '))
    check(d[6] > 5 and d[7] == 0 and d[8] == 0, 'ack counters: ok %d, rejected %d, not-init %d' % (d[6], d[7], d[8]))
    check(d[10] & 3 == 1 and (d[10] >> 2) & 3 == 1 and (d[10] >> 4) & 3 == 1, 'tone / volume / query accepted (0x%02X)' % d[10])
    check(not [f for _, f in frames(p, t) if not rf_ok(f)], 'all amp frames valid')

    print('[8b] amp rejects the tone frame from address 2 -> reported')
    q = new_emu(patched); q.amp_reject = (0x23,)
    q.run_ms(2500); send(q, 0xA6, 2, 60)
    t = now_ms(q); q.run_ms(2500)
    d = status_frames(q, t)[-1][1]
    check(d[10] & 3 == 2 and d[9] == 0x23 and d[7] > 0, 'tone rejected: status tone=2, last rejected 0x23, count %d' % d[7])

    print('[8c] amp bus echo (1-wire bus: the box hears its own bytes)')
    q = new_emu(patched); q.usart[0x40013800].echo = True
    q.run_ms(2500); send(q, 0xA0, 17, 60); send(q, 0xA2, 0x0C, 60)
    t = now_ms(q); q.run_ms(2500)
    d = status_frames(q, t)[-1][1]
    check(d[1] & 3 == 3 and d[2] == 17 and d[4] == 0x0C and d[7] == 0, 'with echo: state + acks still parsed (%s)' % d.hex(' '))

    print('[8d] amp silent -> not alive')
    q = new_emu(patched); q.amp_reply = None
    q.run_ms(2500); send(q, 0xA0, 10, 60)
    t = now_ms(q); q.run_ms(3500)
    d = status_frames(q, t)[-1][1]
    check(d[1] & 1 == 0 and d[1] & 0x20, 'no replies: alive flag clear, status still sent (flags 0x%02X)' % d[1])

    print('[9] v4 settings in flash')
    p.run_ms(2500)                       # 5 s after the last change -> saved
    fl = [x for x in p.flash_log if x[0] == 'prog']
    check(len(fl) == 8 and fl[0][1] == PAGE, 'one 16-byte record written at 0x0801F400 (%d half-words)' % len(fl))
    page = bytes(p.uc.mem_read(PAGE, 1024))
    check(page[:2] == b'PJ' and list(page[2:12]) == [22, 0x0D, 0x09, 0, 0, 0, 3, 0, 0, 0] and page[12] == 0x47,
          'record: PJ, A0 22 A1 0D A2 09 A6 3, mask 0x0047 (%s)' % page[:16].hex(' '))
    t = now_ms(p)
    for v in range(10, 20):
        send(p, 0xA0, v, 300)            # 10 changes 300 ms apart: debounce -> one save
    p.run_ms(6000)
    fl2 = [x for x in p.flash_log if x[0] == 'prog']
    check(len(fl2) == 16, 'debounce: 10 quick changes -> one more record (%d records)' % (len(fl2) // 8))
    page = bytes(p.uc.mem_read(PAGE, 1024))
    for item, val in ((0xA0, 19), (0xA1, 0x0D), (0xA2, 0x09), (0xA6, 3)):
        send(p, item, val, 60)           # the app's periodic full re-send: same values -> no flash write
    p.run_ms(6000)
    check(len([x for x in p.flash_log if x[0] == 'prog']) == 16, 'unchanged values re-sent: no new record')

    print('[9a] boot from flash, no commands: the amp gets the stored settings')
    b = boot_with_flash(patched, page)
    b.run_ms(3000)
    hs = [f for _, f in frames(b)]
    check(rf(0x11, 19, 0x0D, 0x09, 0) in hs, 'startup volume frame from flash: 11 13 0D 09 00')
    check(rf(0x21, 19, 0x0D, 0x09, 0) in hs, 'cyclic volume frame from flash: 21 13 0D 09 00')
    check(rf(0x23, 0x66, 0x60, 0x30, 0x00) in hs and rf(0x13, 0x66, 0x60, 0x30, 0x00) in hs, 'tone from flash (sub 3): 13/23 66 60 30 00')
    check(not b.flash_log, 'no flash access at boot (%s)' % b.flash_log[:3])
    st = status_frames(b)
    check(st and st[-1][1][1] & 4, 'status says: settings loaded from flash')
    check(st and list(st[-1][1][12:15]) == [19, 0x0D, 0x09] and st[-1][1][18] == 3,
          'v5: after a reboot without the app the box reports the stored settings (for the app to take over)')
    check(rf(0x11, 0x23, 0x0B, 0x0B, 0) not in hs, 'no stock volume frame at boot')

    print('[9b] nearly full page -> compacted at boot (not while driving), latest record wins')
    def rec(vals, mask):
        r = bytes([0x50, 0x4A, *vals, mask & 0xFF, mask >> 8])
        cs = ~sum(r) & 0xFFFF
        return r + bytes([cs & 0xFF, cs >> 8])
    full = b''.join(rec([20, i % 23, 9, 0, 0, 0, 0, 0, 0, 0], 0x07) for i in range(50))   # 50 of 64 used
    e = boot_with_flash(patched, full); e.run_ms(2500)
    check(rf(0x21, 20, 49 % 23, 0x09, 0) in [f for _, f in frames(e)], 'the last of 50 records loads')
    er = [x for x in e.flash_log if x[0] == 'erase']
    pg = bytes(e.uc.mem_read(PAGE, 48))
    check(len(er) == 1 and pg[:16] == rec([20, 49 % 23, 9, 0, 0, 0, 0, 0, 0, 0], 0x07) and pg[16:18] == b'\xff\xff',
          'boot: page erased once and the current record rewritten first')
    send(e, 0xA1, 0x10, 5600)
    check(len([x for x in e.flash_log if x[0] == 'erase']) == 1, 'run-time save: no erase')
    check(not [x for x in e.flash_log if x[0].startswith('BAD')], 'no illegal flash write')
    full64 = b''.join(rec([20, i % 23, 9, 0, 0, 0, 0, 0, 0, 0], 0x07) for i in range(64))
    e = boot_with_flash(patched, full64)
    e.run_ms(2500)
    e.flash_log.clear()
    e.uc.mem_write(PAGE, full64)         # page filled behind the box's back: run-time save must erase
    send(e, 0xA1, 0x10, 5600)
    er = [x for x in e.flash_log if x[0] == 'erase']
    check(len(er) == 1 and er[0][1] == PAGE, 'save into a full page at run time: one erase (%d)' % len(er))
    page2 = bytes(e.uc.mem_read(PAGE, 1024))
    check(page2[16:18] == b'\xff\xff', 'after the erase only one record in the page')
    b = boot_with_flash(patched, page2); b.run_ms(3000)
    check(rf(0x21, 20, 0x10, 0x09, 0) in [f for _, f in frames(b)], 'after the erase the newest value loads (fader 0x10)')

    print('[9c] damaged records are skipped')
    pg = bytearray(page)                 # two valid records: vol 22 then vol 19
    pg[16 + 14] ^= 0xFF                  # break the second one's checksum -> first one loads
    b = boot_with_flash(patched, bytes(pg)); b.run_ms(3000)
    check(rf(0x21, 22, 0x0D, 0x09, 0) in [f for _, f in frames(b)], 'bad checksum -> previous record (vol 22)')
    pg = bytearray(page); pg[32:40] = page[16:24]           # torn write: first half of a third record
    b = boot_with_flash(patched, bytes(pg)); b.run_ms(3000)
    check(rf(0x21, 19, 0x0D, 0x09, 0) in [f for _, f in frames(b)], 'half-written record ignored (vol 19)')
    send(b, 0xA0, 5, 5600)
    nxt = [x for x in b.flash_log if x[0] == 'prog']
    check(nxt and nxt[0][1] == PAGE + 48, 'next save goes after the torn record (0x%08X)' % (nxt[0][1] if nxt else 0))
    b = boot_with_flash(patched, b'\x00' * 1024); b.run_ms(2500)
    check(not frames(b) or rf(0x21, 0x23, 0x0B, 0x0B, 0) in [f for _, f in frames(b)], 'garbage page -> stock values')
    send(b, 0xA0, 7, 5600)
    check([x for x in b.flash_log if x[0] == 'erase'], 'garbage page is erased on the first save')

    print('[9d] AF 5A: stored settings forgotten, next boot == stock')
    e = boot_with_flash(patched, page); e.run_ms(2500)
    send(e, 0xAF, 0x5A, 5600)
    pg = bytes(e.uc.mem_read(PAGE, 1024))
    s1, p1 = new_emu(stock_v), boot_with_flash(patched, pg)
    s1.run_ms(2500); p1.run_ms(2500)
    check(same(s1, p1, 'U1') and same(s1, p1, 'U2'), 'after AF 5A + reboot: both UARTs identical to stock')


def main():
    global emu_mod
    ap = argparse.ArgumentParser()
    ap.add_argument('--stock', default=os.path.expanduser('~/Downloads/3416-H1H2MT083A-250722.iap'))
    ap.add_argument('--build', action='store_true', help='run make in fw/hiworld_mt08_patch first')
    ap.add_argument('--seed', type=int, default=1)
    ap.add_argument('--max-vol', type=int, default=45, help='PATCH_MAX_VOL of the image under test')
    ap.add_argument('--build-dir', default='build', help='fw/hiworld_mt08_patch/<dir>/pjb-mt08.iap')
    ap.add_argument('--only-v4', action='store_true', help='run only the v4 sections [8]..[9d]')
    a = ap.parse_args()
    global MAX_VOL
    MAX_VOL = a.max_vol
    try:
        import hwemu as emu_mod
    except ImportError:
        print('skip: unicorn not available'); return 77
    if not os.path.exists(a.stock):
        print('skip: stock image not found: %s' % a.stock); return 77
    if a.build:
        subprocess.check_call(['make', '-s', '-C', PATCH_DIR, 'STOCK=' + a.stock] +
                              (['cap30'] if a.build_dir == 'build-cap30' else []))
    from decode_hiworld_iap import decode
    stock = decode(open(a.stock, 'rb').read())[2]
    patched = decode(open(os.path.join(PATCH_DIR, a.build_dir, 'pjb-mt08.iap'), 'rb').read())[2]
    check(patched[:0x11BE] == stock[:0x11BE], 'patched image: stock bytes untouched before the first hook')

    VER = 0x15F8   # image offset of the 17-char version string (0x080035F8)
    ver = bytes(patched[VER:VER + 17])
    exp_ver = b'H1H2MT083A-PJ5-%02d' % MAX_VOL
    check(stock[VER:VER + 17] == b'H1H2MT083A-250722' and ver == exp_ver, 'version string %s' % ver.decode())
    # reference = stock with only the version string replaced: everything else must stay byte-identical
    stock_v = bytearray(stock); stock_v[VER:VER + 17] = ver; stock_v = bytes(stock_v)

    if a.only_v4:
        v4_tests(stock_v, patched)
        print('\n%s (%d failed)' % ('PASS' if not fails else 'FAIL', len(fails)))
        return 1 if fails else 0

    BOOT = 2500
    print('[1] boot, no commands: patched == stock (except the version string)')
    s, p = new_emu(stock_v), new_emu(patched)
    s.run_ms(BOOT); p.run_ms(BOOT)
    check(same(s, p, 'U1'), 'amp bus identical (bytes; timing within %d us), %d bytes' % (JITTER_US, len(s.out['U1'])))
    check(same(s, p, 'U2'), 'head-unit UART identical, %d bytes' % len(s.out['U2']))
    u2 = bytes(b for _, b in p.out['U2'])
    vf = bytes([0x11, 0xF0]) + exp_ver
    check(b'\x5a\xa5' + vf + bytes([(sum(vf) - 1) & 0xFF]) in u2, 'box reports the version to the head unit: 5A A5 11 F0 "%s" CS' % exp_ver.decode())
    stock_cycle = frames(s, BOOT - 1000)
    check([f for _, f in stock_cycle][-3:] in ([rf(0x2F), rf(0x2E, 0), rf(0x21, 0x23, 0x0B, 0x0B, 0)],
                                               [rf(0x2E, 0), rf(0x21, 0x23, 0x0B, 0x0B, 0), rf(0x2F)],
                                               [rf(0x21, 0x23, 0x0B, 0x0B, 0), rf(0x2F), rf(0x2E, 0)]),
          'stock cyclic frames: 2F / 2E 00 / 21 23 0B 0B 00')

    print('[2] 0x1B with a non-patch item (stock Teyes screen style): still == stock')
    for e in (s, p):
        e.send_hu(emu_mod.hu_frame(0x1B, [0x05, 0x01]))
        e.run_ms(900)
    check(same(s, p, 'U1') and same(s, p, 'U2'), 'both UARTs identical after 1B 05 01')
    del s

    print('[3] volume / fader / balance')
    t = send(p, 0xA0, 20)
    check(last_of(p, 0x21, t) == rf(0x21, 20, 0x0B, 0x0B, 0), 'A0 20 -> 21 14 0B 0B 00')
    fs = [(tt, f) for tt, f in frames(p, t) if f[0] == 0x21]
    first_new = next((tt for tt, f in fs if f[1] == 20), None)
    check(first_new is not None and first_new - t <= 450, 'new volume on the bus within one cycle (%.0f ms)' %
          ((first_new or 0) - t))
    t = send(p, 0xA0, 60)
    check(last_of(p, 0x21, t) == rf(0x21, MAX_VOL, 0x0B, 0x0B, 0), 'A0 60 -> capped at %d' % MAX_VOL)
    t = send(p, 0xA0, 0)
    check(last_of(p, 0x21, t) == rf(0x21, 0, 0x0B, 0x0B, 0), 'A0 0 -> volume 0')
    send(p, 0xA0, 25, 50)
    send(p, 0xA1, 0x16, 50)
    t = send(p, 0xA2, 0x03)
    check(last_of(p, 0x21, t) == rf(0x21, 25, 0x16, 0x03, 0), 'A0 25, A1 16 (front), A2 03 -> 21 19 16 03 00')
    t = send(p, 0xA1, 0xFF)
    check(last_of(p, 0x21, t) == rf(0x21, 25, 0x16, 0x03, 0), 'A1 FF clamped to 0x16')
    tq = [f for _, f in frames(p, BOOT) if f[0] in (0x23, 0x28)]
    check(rf(0x23, 0x66, 0x60, 0x40, 0x00) in tq and rf(0x28, 0) in tq,
          'v4: the first patch command switches the 4th slot on (stock tone 23 66 60 40 00 / query 28 00)')

    print('[4] tone slot')
    t0 = now_ms(p)
    t = send(p, 0xA6, 5, 1000)
    pings = [tt for tt, f in frames(p, t0 - 500) if f[0] == 0x2F]
    check(max(b - a for a, b in zip(pings, pings[1:])) <= 460, 'no keep-alive gap when the tone slot is switched on (%s)' %
          [round(b - a) for a, b in zip(pings, pings[1:])])
    check(last_of(p, 0x23, t) == rf(0x23, 0x66, 0x60, 0x50, 0x00), 'A6 5 -> 23 66 60 50 00 (stock tone, sub 5)')
    for item, val in ((0xA3, 9), (0xA4, 2), (0xA5, 12), (0xA7, 4), (0xA8, 3), (0xA9, 1)):
        send(p, item, val, 60)
    t = now_ms(p); p.run_ms(1000)
    check(last_of(p, 0x23, t) == rf(0x23, 0x92, 0xC0, 0x54, 0x31),
          'A3 9, A4 2, A5 12, A7 4, A8 3, A9 1 -> 23 92 C0 54 31')
    t = send(p, 0xA3, 200, 50); t2 = send(p, 0xA6, 9, 50); send(p, 0xA7, 9, 50); send(p, 0xA8, 9, 50)
    send(p, 0xA9, 9, 1000)
    check(last_of(p, 0x23, t) == rf(0x23, 0xC2, 0xC0, 0x55, 0x42), 'out-of-range tone values clamped (C,5,5,4,2)')
    t = now_ms(p); p.run_ms(2000)
    fs, per = cycle_stats(p, t)
    hdrs = sorted(set(f[0] for _, f in fs))
    check(hdrs == [0x21, 0x23, 0x28, 0x2E, 0x2F], 'cycle = 21 / 23|28 / 2E / 2F only (%s)' % ' '.join('%02X' % h for h in hdrs))
    check(all(440 <= d <= 460 for h in per for d in per[h] if h not in (0x23, 0x28)) and
          all(890 <= d <= 910 for h in (0x23, 0x28) for d in per.get(h, [0])),
          'cycle 450 ms; tone and query alternate in slot 4 (each every 900 ms) (%s)' %
          {('%02X' % h): sorted(set(v)) for h, v in per.items()})
    check(all(rf_ok(f) for _, f in fs), 'all frames have a valid checksum')

    print('[5] restore stock (AF 5A)')
    t = send(p, 0xAF, 0x00, 500)
    check(last_of(p, 0x23, t) is not None and p.uc.mem_read(0x20001141, 1)[0] == 4, 'AF 00 (wrong magic) ignored')
    t = send(p, 0xAF, 0x5A, 500)
    t = now_ms(p); p.run_ms(1300)
    fs, per = cycle_stats(p, t)
    check(sorted(set(f[0] for _, f in fs)) == [0x21, 0x2E, 0x2F], 'tone slot gone, stock 3-slot cycle')
    check(last_of(p, 0x21, t) == rf(0x21, 0x23, 0x0B, 0x0B, 0), 'volume frame back to 21 23 0B 0B 00')
    check(all(395 <= d <= 405 for h in per for d in per[h]), 'stock 400 ms cycle (%s)' %
          {('%02X' % h): sorted(set(v)) for h, v in per.items()})
    ram = bytes(p.uc.mem_read(0x20001158, 250))
    check(ram[210:220] == bytes.fromhex('08 04 34 0d 80 3c 00 00 00 00'.replace(' ', '')),
          'startup entry 21 restored to stock (08 04 34 0D 80 3C)')
    t = send(p, 0xA4, 7, 1000)
    check(last_of(p, 0x23, t) == rf(0x23, 0x67, 0x60, 0x40, 0x00), 'tone after restore starts from stock values')

    print('[5b] scheduler re-init (PB15 edge) replays the user settings, tone slot stays')
    send(p, 0xA0, 12, 50); send(p, 0xA1, 0x10, 50); send(p, 0xA3, 9, 50); send(p, 0xA6, 5, 600)
    p.plain[0x40010C08] = 0xFFFF & ~0x8000      # PB15 low ...
    p.run_ms(200)
    t = now_ms(p)
    p.plain[0x40010C08] = 0xFFFF                 # ... and high again: rising edge -> 0x08003B00 (re-init)
    p.run_ms(3500)
    fs = frames(p, t)
    hs = [f for _, f in fs]
    check(rf(0x11, 0x23, 0x0B, 0x0B, 0) not in hs, 're-init: no stock volume frame 11 23 0B 0B 00')
    check(rf(0x11, 12, 0x10, 0x0B, 0) in hs, 're-init: startup volume frame carries the user values (11 0C 10 0B 00)')
    check(rf(0x13, 0x97, 0x60, 0x50, 0x00) in hs, 're-init: startup tone frame carries the user values (13 97 60 50 00)')
    check(rf(0x30, 0x84, 0x07, 0x00, 0x60) in hs, 're-init really happened (init frame 30 84 07 00 60 seen)')
    fs2, per = cycle_stats(p, t + 2500)
    check(sorted(set(f[0] for _, f in fs2)) == [0x21, 0x23, 0x28, 0x2E, 0x2F], 'after re-init the cycle has the tone/query slot again')
    pings = [tt for tt, f in fs if f[0] == 0x2F]
    check(all(rf_ok(f) for f in hs), 're-init: all checksums valid')
    t = send(p, 0xAF, 0x5A, 900)
    ram = bytes(p.uc.mem_read(0x20001158, 250))
    check(ram[160:170] == bytes.fromhex('080611230b0b00b10000') and ram[170:180] == bytes.fromhex('140611230b0b00b10000')
          and ram[180:190] == bytes.fromhex('14061366604000e20000') and ram[190:200] == bytes.fromhex('14061366604000e20000'),
          'AF 5A also restores the startup copies (entries 16..19)')

    print('[6] fuzz')
    rnd = random.Random(a.seed)
    t = now_ms(p)
    for i in range(250):
        item = rnd.choice([rnd.randrange(256), 0xA0 + rnd.randrange(16), 0xA0, 0xA6])
        p.send_hu(emu_mod.hu_frame(0x1B, [item, rnd.randrange(256)]))
        if rnd.random() < 0.2:   # some garbage / other commands too
            p.send_hu(emu_mod.hu_frame(rnd.choice([0x1B, 0x24, 0x6A, 0x3D]), [rnd.randrange(256) for _ in range(rnd.choice([1, 2, 3]))]))
        p.run_ms(rnd.choice([2, 5, 20, 40]))
    p.run_ms(1000)
    fs = frames(p, t)
    check(all(rf_ok(f) for _, f in fs), 'fuzz: %d amp frames, all checksums valid' % len(fs))
    check(all(f[1] <= MAX_VOL for _, f in fs if f[0] == 0x21), 'fuzz: volume never above %d' % MAX_VOL)
    check(set(f[0] for _, f in fs) <= {0x21, 0x23, 0x28, 0x2E, 0x2F}, 'fuzz: only known frame types')
    check(not [x for x in p.flash_log if x[0] != 'prog' and x[0] != 'erase'], 'fuzz: no illegal flash access')
    check(all(0x0801F400 <= x[1] < 0x0801F800 for x in p.flash_log), 'fuzz: flash writes only in the settings page 0x0801F400')
    pings = [tt for tt, f in fs if f[0] == 0x2F]
    check(len(pings) > 5 and max(b - a for a, b in zip(pings, pings[1:])) <= 460,
          'fuzz: keep-alive ping every <= 460 ms')
    check(all(f[2] <= 0x16 and f[3] <= 0x16 and f[4] == 0 for _, f in fs if f[0] == 0x21), 'fuzz: fader/balance in range')
    check(all((f[1] >> 4) <= 12 and (f[1] & 15) <= 12 and (f[2] >> 4) <= 12 and (f[2] & 15) == 0 and
              (f[3] >> 4) <= 5 and (f[3] & 15) <= 5 and (f[4] >> 4) <= 4 and (f[4] & 15) <= 2
              for _, f in fs if f[0] == 0x23), 'fuzz: tone nibbles in range')

    print('[7] E0 (enter bootloader) after patch activity == stock')
    res = {}
    for name, img, prep in (('stock', stock, False), ('patched', patched, True)):
        e = new_emu(img)
        e.run_ms(BOOT)
        if prep:
            for item, val in ((0xA0, 30), (0xA6, 5), (0xA3, 8)):
                e.send_hu(emu_mod.hu_frame(0x1B, [item, val])); e.run_ms(30)
        e.send_hu(emu_mod.hu_frame(0xE0, [0x00, 0x00]))   # Teyes l0.w: 5A A5 02 E0 00 00 E1
        try:
            e.run_ms(300)
            res[name] = ('no reset', None)
        except RuntimeError as ex:   # stock: 0xAA -> 0x20000FF0 (bootloader flag), then WWDG_CR = 0xBF
            res[name] = (str(ex).split(' at ')[0], e.uc.mem_read(0x20000FF0, 4).hex())
        print('     %s: %s, flag @0x20000FF0 = %s' % (name, res[name][0], res[name][1]))
    check(res['stock'] == res['patched'] == ('WWDG reset', 'aa000000'),
          'same reaction to E0: bootloader flag 0xAA + WWDG reset')

    v4_tests(stock_v, patched)

    print('\n%s (%d failed)' % ('PASS' if not fails else 'FAIL', len(fails)))
    return 1 if fails else 0


if __name__ == '__main__':
    sys.exit(main())
