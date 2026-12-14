#!/usr/bin/env python3
"""Minimal STM32F103 emulator for the Hiworld MT08 canbox image (static research only).

Runs a decoded Hiworld app image (see tools/hiworld_iap/decode_hiworld_iap.py) at 0x08002000 under
unicorn with just enough peripherals (RCC, FLASH, GPIO, AFIO/EXTI, TIM1-4, USART1-3, bxCAN, SysTick, NVIC) to
watch what the box sends on the head-unit UART (USART2, 38400 8N1) and on the Rockford amp bus (USART1,
14000 8E1) when we feed it head-unit frames (`5A A5 LEN CMD DATA CS`).

Vendor code runs only inside this emulator. Use `python -I`.
"""
import argparse, ctypes, struct, sys
from unicorn import (Uc, UcError, UC_ARCH_ARM, UC_MODE_THUMB, UC_MODE_MCLASS, UC_PROT_ALL, UC_HOOK_CODE,
                     UC_HOOK_INTR, UC_HOOK_MEM_WRITE)
from unicorn import arm_const as A

FLASH, FLASH_SZ = 0x08000000, 0x20000   # F103CB: settings page at 0x0801F800
SRAM, SRAM_SZ = 0x20000000, 0x5000
APP = 0x08002000
FWD_TABLE = APP + 0x2A          # app's IRQ forwarding table (B.W per vector, see MT08_firmware.md)
STACKHEAP_STUB = 0x08000108     # __user_initial_stackheap lives in the bootloader
CPU_HZ = 72_000_000
STACK_TOP = 0x20000600          # region table: ZI 0x20000000..0x600 = Keil stack (bootloader-shared RAM above it)

def vec_to_entry(v):
    if 2 <= v <= 6:
        return v - 2
    if v in (11, 12, 14, 15):
        return {11: 5, 12: 6, 14: 7, 15: 8}[v]
    return v - 16 + 9

def hu_frame(cmd, data):
    ln = len(data)
    cs = (ln + cmd + sum(data) - 1) & 0xFF
    return bytes([0x5A, 0xA5, ln, cmd, *data, cs])


class Reg:
    """Plain register file for peripherals we do not model."""
    def __init__(self):
        self.r = {}
    def read(self, o): return self.r.get(o, 0)
    def write(self, o, v): self.r[o] = v
    def irq(self): return False


class Rcc(Reg):
    """Starts as the bootloader leaves it (inferred): HSE 16 MHz /2 x9 PLL = 72 MHz, SW = PLL, APB1 /2."""
    def __init__(self):
        super().__init__()
        self.r = {0x00: 0x01010083, 0x04: 0x001F040A}   # PLLXTPRE=1: firmware assumes HSE 16 MHz

    def read(self, o):
        v = self.r.get(o, 0x83 if o == 0 else 0)
        if o == 0x00:   # CR: HSIRDY, HSERDY, PLLRDY follow ON bits
            v |= 2 | ((v >> 16 & 1) << 17) | ((v >> 24 & 1) << 25)
        if o == 0x04:   # CFGR: SWS = SW
            v = (v & ~0xC) | ((v & 3) << 2)
        if o == 0x24:   # CSR: LSIRDY
            v |= (v & 1) << 1
        return v


class Flash(Reg):
    """STM32F1 flash interface (0x40022000): unlock sequence, page erase (PER+STRT), half-word programming (PG).
    CPU writes into the flash array are checked by Emu.flash_hook (PG set, unlocked, half-word, erased target)."""
    def __init__(self, emu):
        super().__init__()
        self.emu, self.cr, self.ar, self.sr, self.keys = emu, 0x80, 0, 0, 0
    def read(self, o):
        return {0x0C: self.sr, 0x10: self.cr, 0x14: self.ar}.get(o, self.r.get(o, 0))
    def write(self, o, v):
        if o == 0x04:                                    # KEYR
            if self.keys == 0 and v == 0x45670123: self.keys = 1
            elif self.keys == 1 and v == 0xCDEF89AB: self.cr &= ~0x80; self.keys = 0
            else: self.keys = 0; self.emu.flash_log.append(('bad key', v))
        elif o == 0x0C: self.sr &= ~(v & 0x34)           # write 1 to clear EOP / WRPRTERR / PGERR
        elif o == 0x14: self.ar = v
        elif o == 0x10:
            if self.cr & 0x80 and not (v & 0x80) and v != self.cr:
                self.emu.flash_log.append(('CR write while locked', v)); return
            if v & 0x40 and v & 0x02:                    # STRT with PER: erase the page at AR
                page = (self.ar - FLASH) & ~0x3FF
                self.emu.uc.mem_write(FLASH + page, b'\xFF' * 0x400)
                self.emu.flash_log.append(('erase', FLASH + page))
                self.sr |= 0x20
                v &= ~0x40
            self.cr = v
        else:
            self.r[o] = v


class Usart:
    def __init__(self, emu, name, irqn):
        self.emu, self.name, self.irqn = emu, name, irqn
        self.cr1 = self.cr2 = self.cr3 = self.brr = 0
        self.rx = []
        self.echo = False
    def read(self, o):
        if o == 0x00:
            return 0xC0 | (0x20 if self.rx else 0)
        if o == 0x04:
            return self.rx.pop(0) if self.rx else 0
        return {0x08: self.brr, 0x0C: self.cr1, 0x10: self.cr2, 0x14: self.cr3}.get(o, 0)
    def write(self, o, v):
        if o == 0x04:
            self.emu.tx(self.name, v & 0x1FF)
            if self.echo:
                self.rx.append(v & 0xFF)
        elif o == 0x08: self.brr = v
        elif o == 0x0C: self.cr1 = v
        elif o == 0x10: self.cr2 = v
        elif o == 0x14: self.cr3 = v
    def irq(self):
        if not self.cr1 & (1 << 13):
            return False
        return bool((self.cr1 & 0x20 and self.rx) or self.cr1 & 0x80 or self.cr1 & 0x40)


class Tim(Reg):
    def __init__(self, emu, irqn):
        super().__init__()
        self.emu, self.irqn, self.next = emu, irqn, None
    def period(self):
        return (self.r.get(0x28, 0) + 1) * (self.r.get(0x2C, 0xFFFF) + 1)
    def write(self, o, v):
        if o == 0x10:   # SR: rc_w0
            v = self.r.get(0x10, 0) & v
        self.r[o] = v
        if o in (0x00, 0x28, 0x2C) and self.r.get(0, 0) & 1:
            self.next = self.emu.cycles + self.period()
    def tick(self):
        if self.r.get(0, 0) & 1 and self.next is not None and self.emu.cycles >= self.next:
            self.r[0x10] = self.r.get(0x10, 0) | 1
            self.next += self.period()
    def irq(self):
        return bool(self.r.get(0x0C, 0) & self.r.get(0x10, 0) & 0x1F)


class Can(Reg):
    def read(self, o):
        if o == 0x04:   # MSR: INAK/SLAK follow MCR
            m = self.r.get(0, 2)
            return (m & 1) | (m & 2)
        if o == 0x08:   # TSR: all mailboxes empty
            return 0x1C000000
        return self.r.get(o, 0)


class Emu:
    def __init__(self, img, verbose=False):
        self.verbose = verbose
        self.cycles = 0
        self.out = {'U1': [], 'U2': [], 'U3': []}
        self.active, self.nvic_en, self.pend = [], 0, set()
        self.fault = None
        uc = Uc(UC_ARCH_ARM, UC_MODE_THUMB | UC_MODE_MCLASS)
        try:
            from unicorn import UC_CPU_ARM_CORTEX_M3
            uc.ctl_set_cpu_model(UC_CPU_ARM_CORTEX_M3)
        except Exception:
            pass
        self.uc = uc
        uc.mem_map(FLASH, FLASH_SZ, UC_PROT_ALL)
        uc.mem_write(FLASH, b'\xFF' * FLASH_SZ)
        uc.mem_write(APP, img)
        uc.mem_write(STACKHEAP_STUB, b'\x70\x47')   # bx lr (regs set in hook)
        uc.mem_map(SRAM, SRAM_SZ, UC_PROT_ALL)
        self.usart = {0x40013800: Usart(self, 'U1', 37), 0x40004400: Usart(self, 'U2', 38),
                      0x40004800: Usart(self, 'U3', 39)}
        self.tims = {0x40012C00: Tim(self, 25), 0x40000000: Tim(self, 28), 0x40000400: Tim(self, 29),
                     0x40000800: Tim(self, 30)}
        self.flash = Flash(self)
        self.flash_log = []
        self.per = {0x40021000: Rcc(), 0x40006400: Can(), 0x40022000: self.flash}
        self.per.update(self.usart)
        self.per.update(self.tims)
        self.plain = {}
        uc.mmio_map(0x40000000, 0x30000, self.mr, None, self.mw, None)
        self.scs = {}
        uc.mmio_map(0xE000E000, 0x1000, self.sr, None, self.sw, None)
        uc.hook_add(UC_HOOK_CODE, self.stub_hook, begin=STACKHEAP_STUB, end=STACKHEAP_STUB)
        uc.hook_add(UC_HOOK_INTR, self.intr_hook)
        uc.hook_add(UC_HOOK_MEM_WRITE, self.flash_hook, begin=FLASH, end=FLASH + FLASH_SZ - 1)
        uc.reg_write(A.UC_ARM_REG_SP, STACK_TOP)
        uc.reg_write(A.UC_ARM_REG_PC, (APP + 0x400) | 1)   # __main (scatter-load, then main)
        self.srcs = list(self.usart.values()) + list(self.tims.values())

    # ---- peripherals
    def find(self, addr):
        base = addr & ~0x3FF
        return base, self.per.get(base)
    def mr(self, uc, off, size, ud):
        a = 0x40000000 + off
        base, p = self.find(a)
        if p is None:
            v = self.plain.get(a & ~3, 0xFFFF if (a & 0x3FF) == 8 and 0x40010800 <= base <= 0x40011C00 else 0)
        else:
            v = p.read(a - base & ~3)
        return (v >> 8 * (a & 3)) & ((1 << 8 * size) - 1)
    wlog = None   # set to a list to record every peripheral write (cycles, addr, value)

    def mw(self, uc, off, size, val, ud):
        a = 0x40000000 + off
        if self.wlog is not None:
            self.wlog.append((self.cycles, a, val))
        if a == 0x40002C00 and val & 0x80 and not val & 0x40:   # WWDG_CR: WDGA=1 with T6=0 -> immediate reset
            self.fault = 'WWDG reset'
        base, p = self.find(a)
        if p is None:
            self.plain[a & ~3] = val
        else:
            p.write(a - base & ~3, val)
    def sr(self, uc, off, size, ud):
        a = 0xE000E000 + off
        if a == 0xE000E010:   # SysTick CTRL: COUNTFLAG always set (delays finish fast)
            return self.scs.get(a, 0) | 0x10000
        if a == 0xE000E018:
            return (-self.cycles) & 0xFFFFFF
        if 0xE000E100 <= a < 0xE000E120:
            return (self.nvic_en >> 8 * (a - 0xE000E100)) & 0xFFFFFFFF
        return self.scs.get(a, 0)
    def sw(self, uc, off, size, val, ud):
        a = 0xE000E000 + off
        if 0xE000E100 <= a < 0xE000E120:
            self.nvic_en |= val << 8 * (a - 0xE000E100)
        elif 0xE000E180 <= a < 0xE000E1A0:
            self.nvic_en &= ~(val << 8 * (a - 0xE000E180))
        elif a == 0xE000ED0C and (val >> 16) == 0x05FA and val & 4:
            self.fault = 'system reset requested'
        else:
            self.scs[a] = val

    def tx(self, name, b):
        self.out[name].append((self.cycles, b))
        if self.verbose:
            print('%10.3f ms %s TX %03X' % (self.cycles / CPU_HZ * 1e3, name, b))

    def flash_hook(self, uc, access, addr, size, val, ud):
        """CPU write into the flash array: legal only as a half-word with PG set, unlocked, onto erased cells."""
        old = int.from_bytes(uc.mem_read(addr & ~1, 2), 'little')
        ok = self.flash.cr & 1 and not self.flash.cr & 0x80 and size == 2 and not addr & 1 and old == 0xFFFF
        self.flash_log.append(('prog' if ok else 'BAD prog', addr, val & 0xFFFF))
        if not ok:
            self.fault = 'illegal flash write 0x%08X = 0x%X (CR=0x%X, old 0x%04X)' % (addr, val, self.flash.cr, old)
            uc.emu_stop()

    # ---- CPU glue
    def stub_hook(self, uc, addr, size, ud):
        uc.reg_write(A.UC_ARM_REG_R0, 0x20004000)   # heap base
        uc.reg_write(A.UC_ARM_REG_R1, STACK_TOP)       # stack base: the app's 0x600 ZI stack region (region table)
        uc.reg_write(A.UC_ARM_REG_R2, 0x20004000)   # heap limit
        uc.reg_write(A.UC_ARM_REG_R3, SRAM)         # stack limit
    def intr_hook(self, uc, intno, ud):
        pc = uc.reg_read(A.UC_ARM_REG_PC)
        if intno == 8 and (pc & 0xFFFFFF00) == 0xFFFFFF00:
            self.exc_return()
            return
        self.fault = 'cpu exception %d at 0x%08X' % (intno, pc)
        uc.emu_stop()
    def enter(self, n):
        uc = self.uc
        for _ in range(8):
            x = uc.reg_read(A.UC_ARM_REG_XPSR)
            if not ((x >> 25) & 3 or (x >> 10) & 0x3F):
                break
            self.step(1)
        regs = [uc.reg_read(r) for r in (A.UC_ARM_REG_R0, A.UC_ARM_REG_R1, A.UC_ARM_REG_R2, A.UC_ARM_REG_R3,
                                         A.UC_ARM_REG_R12, A.UC_ARM_REG_LR, A.UC_ARM_REG_PC, A.UC_ARM_REG_XPSR)]
        sp = uc.reg_read(A.UC_ARM_REG_SP)
        xpsr = regs[7] & ~0x1FF
        if sp & 4:
            sp -= 4
            xpsr |= 1 << 9
        sp -= 32
        regs[7] = xpsr | (1 << 24)
        regs[6] &= ~1
        uc.mem_write(sp, b''.join(r.to_bytes(4, 'little') for r in regs))
        uc.reg_write(A.UC_ARM_REG_SP, sp)
        uc.reg_write(A.UC_ARM_REG_LR, 0xFFFFFFF9)
        uc.reg_write(A.UC_ARM_REG_PC, (FWD_TABLE + 4 * vec_to_entry(n)) | 1)
        self.active.append(n)
    def exc_return(self):
        uc = self.uc
        sp = uc.reg_read(A.UC_ARM_REG_SP)
        w = struct.unpack('<8I', uc.mem_read(sp, 32))
        for r, v in zip((A.UC_ARM_REG_R0, A.UC_ARM_REG_R1, A.UC_ARM_REG_R2, A.UC_ARM_REG_R3, A.UC_ARM_REG_R12,
                         A.UC_ARM_REG_LR), w[:6]):
            uc.reg_write(r, v)
        uc.reg_write(A.UC_ARM_REG_SP, sp + 32 + (4 if w[7] & (1 << 9) else 0))
        uc.reg_write(A.UC_ARM_REG_XPSR, w[7] & ~(1 << 9))
        self.active.pop()
        uc.reg_write(A.UC_ARM_REG_PC, w[6] | 1)
    def step(self, n):
        pc = self.uc.reg_read(A.UC_ARM_REG_PC)
        try:
            self.uc.emu_start(pc | 1, 0xFFFFFFFE, 0, n)
        except UcError as e:
            self.fault = '%s at PC=0x%08X' % (e, self.uc.reg_read(A.UC_ARM_REG_PC))
        self.cycles += n
    def pending(self):
        if self.active or self.uc.reg_read(A.UC_ARM_REG_PRIMASK) & 1:
            return None
        for p in sorted(self.srcs, key=lambda p: p.irqn):
            if p.irq() and self.nvic_en >> p.irqn & 1:
                return 16 + p.irqn
        return None
    def run_ms(self, ms, chunk=200):
        end = self.cycles + int(ms * CPU_HZ / 1000)
        while self.cycles < end and not self.fault:
            for t in self.tims.values():
                t.tick()
            n = self.pending()
            if n is not None:
                self.enter(n)
            self.step(chunk)
            self.amp_service()
        if self.fault:
            raise RuntimeError(self.fault)

    def amp_service(self, idle_ms=0.5):
        """Fake Rockford amp: after a frame with a valid checksum (CS = 0xFF - sum - n_data) reply `81 7E`;
        to the state query x8 00 reply `81 00 61 VV FF BB SS CS` (values from the last x1 / x4 frames); frames whose
        header is in amp_reject get `85 7A`."""
        out = self.out['U1']
        if not out or getattr(self, 'amp_seen', 0) >= len(out):
            return
        if (self.cycles - out[-1][0]) / CPU_HZ * 1e3 < idle_ms:
            return
        fr = [b & 0xFF for _, b in out[getattr(self, 'amp_seen', 0):]]
        self.amp_seen = len(out)
        if len(fr) >= 2 and ((0xFF - sum(fr[:-1]) - (len(fr) - 2)) & 0xFF) == fr[-1]:
            if fr[0] & 0x0F == 1 and len(fr) == 6: self.amp_vol = fr[1:4]
            if fr[0] & 0x0F == 4 and len(fr) >= 3: self.amp_src = fr[1]
            if self.amp_reply and (self.amp_addrs is None or fr[0] >> 4 in self.amp_addrs):
                if fr[0] in self.amp_reject:
                    rep = bytes([0x85, 0x7A])
                elif fr[0] & 0x0F == 8 and len(fr) == 3 and fr[1] == 0 and self.amp_state:
                    d = [0x81, 0x00, 0x61, *self.amp_vol, self.amp_src]
                    rep = bytes(d + [(0xFF - sum(d) - (len(d) - 1)) & 0xFF])
                else:
                    rep = self.amp_reply
                self.usart[0x40013800].rx.extend(rep)
            self.amp_frames.append(fr)

    amp_reply = bytes([0x81, 0x7E])
    amp_addrs = None
    amp_reject = ()
    amp_state = True
    amp_vol = [0x23, 0x0B, 0x0B]
    amp_src = 0
    amp_frames = []

    def send_hu(self, frame):
        self.usart[0x40004400].rx.extend(frame)


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('image')
    ap.add_argument('--ms', type=float, default=500)
    ap.add_argument('-v', '--verbose', action='store_true')
    a = ap.parse_args()
    e = Emu(open(a.image, 'rb').read(), a.verbose)
    e.run_ms(a.ms)
    for k, v in e.out.items():
        print(k, len(v), ' '.join('%02X' % b for _, b in v[:64]))

if __name__ == '__main__':
    main()
