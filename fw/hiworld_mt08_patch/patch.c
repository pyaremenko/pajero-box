/*
 * Pajero Box patch for the stock Hiworld MT08 canbox firmware H1H2MT083A-250722 (STM32F103, app @0x08002000).
 *
 * What it adds: amp settings from the head unit. Teyes (profile HIWORLD Pajero) sends `cmd(1,{item,val})` as the
 * Hiworld frame `5A A5 02 1B item val CS`. The stock firmware already copies the two bytes to 0x20001529 (and sets
 * a "new" flag nobody reads). We hook that copy and write the value into the amp frame schedule in RAM:
 *   - volume / fader / balance -> the cyclic `21 VV FF BB 00 CS` slot (sent every 400 ms by the stock scheduler);
 *   - tone/sub/field/eq/pos    -> a 4th cyclic slot `23 ab cd ef gh CS`, enabled on the first tone command.
 * v4 adds (README "v4"):
 *   - settings kept in flash (page 0x0801F400, 16-byte records, written 5 s after the last change) and replayed at
 *     boot, so the amp gets the user's settings without the app;
 *   - amp read-back: the patch scans the amp RX ring itself (without consuming it) for the amp's replies
 *     (81 7E ok, 85 7A rejected, 83 7C not initialised, 81 00 6x VV FF BB SS state) and asks for the state with
 *     `28 00`, alternating with the tone frame in the 4th cyclic slot;
 *   - a status frame `5A A5 18 7A …` to the head unit once a second (Pajero Sound reads it through the canbox RX tap);
 *     v5 adds the stored settings to it, so the app can take them from the box (the box is the master copy).
 * Until the first 0x1B frame with an item 0xA0..0xAF arrives (and with no settings stored) the box behaves byte for
 * byte like stock. RAM: 64 bytes at 0x20000E00 in the gap the app never touches (0x20000600..0x20000FEF; the
 * bootloader flag is at 0x20000FF0). All addresses were found by static analysis + the emulator (emu/hiworld_f103)
 * and are re-checked at runtime (guards) so a layout mismatch makes the patch do nothing instead of corrupting RAM.
 * See README.md next to this file.
 */
#include <stdint.h>

#ifndef PATCH_MAX_VOL
#define PATCH_MAX_VOL 45 /* full Rockford range (factory head unit / Teyes XP 2014); test build: 30 */
#endif
#ifndef PATCH_TONE_HDR
#define PATCH_TONE_HDR 0x23 /* address 2 (like the stock cyclic 21 frame), command 3 = tone */
#endif
#ifndef PATCH_TONE_DELAY
#define PATCH_TONE_DELAY 25 /* scheduler ticks (2 ms) before the tone slot, like the stock 2E/21 slots */
#endif

/* ---- stock firmware RAM (H1H2MT083A-250722) */
#define RX1B ((volatile uint8_t *)0x20001529)   /* 0x1B payload {item, val} */
#define TABLE 0x20001158u                       /* 22 startup entries then 3 cyclic, 10 B each: delay, len, frame[8] */
#define ENTRY(i) ((volatile uint8_t *)(TABLE + 10u * (i)))
#define E_TONE ENTRY(21)                        /* last startup entry (2nd copy of 34 0D 80 3C) = our tone slot */
#define E_VOL ENTRY(24)                         /* cyclic slot 2: 19 06 21 VV FF BB 00 CS */
#define E_TONE_STOCK ENTRY(18)                  /* startup 14 06 13 66 60 40 00 E2: initial tone values */
/* Startup copies (sent again by every scheduler re-init: boot and each rising edge of PB15, see README):
 * entries 16/17 = 11 VV FF BB 00 CS (volume, address 1), 18/19 = 13 ab cd ef gh CS (tone, address 1).
 * We keep the user's values in them too, so a re-init replays the user's settings instead of the stock ones. */
#define E_VOL_S1 ENTRY(16)
#define E_VOL_S2 ENTRY(17)
#define E_TONE_S2 ENTRY(19)

/* ---- v4 state, flash, read-back */
#define SAVE_TICKS 1250u                        /* main-loop tick = 4 ms: save 5 s after the last change */
#define STAT_LEN 24u                           /* status frame payload (v2) */
#define STAT_TICKS 250u                         /* status frame to the head unit every 1 s */
#define ALIVE_TICKS 500u                        /* amp counts as alive for 2 s after its last reply */
#define PJ_PAGE 0x0801F400u                     /* 1 KB page next to the stock settings page 0x0801F800 */
#define PJ_REC 16u
#define PJ_NREC (1024u / PJ_REC)
#define QUERY_HDR 0x28                          /* address 2, command 8 = query; 28 00 -> amp state */

struct pj {
    uint8_t val[10];                            /* last value of A0..A9 */
    uint16_t mask;                              /* which of A0..A9 were set */
    uint8_t active, loading, dirty, loaded, flash_err, saves, qslot;
    uint8_t rx_idx, rx_n, rx_buf[8];
    uint8_t st_vol, st_fad, st_bal, st_src, st_valid;
    uint8_t ok, err, noinit, last_rej, tone_st, vol_st, query_st;
    uint16_t dirty_t, stat_t, alive_t;
};
#define S ((volatile struct pj *)0x20000E00)
_Static_assert(sizeof(struct pj) <= 64, "patch RAM");

/* stock firmware buffers */
#define AMP_TXBUF ((volatile uint8_t *)0x20001B96)   /* last frame sent to the amp (TX buffer of the amp USART) */
#define AMP_RING ((volatile uint8_t *)0x20001C2F)    /* amp RX ring, 200 B; head at 0x20001CF7 (written by the IRQ) */
#define AMP_HEAD (*(volatile uint8_t *)0x20001CF7)
#define HU_TX ((volatile uint8_t *)0x20001312)       /* head-unit TX buffer; [0x96] len, [0x97] idx, [0x98] busy */
#define HU_TX_START ((void (*)(void))0x08002933)     /* enables the USART2 TXE interrupt (stock 0x08002932) */

#define FL_KEYR (*(volatile uint32_t *)0x40022004)
#define FL_SR (*(volatile uint32_t *)0x4002200C)
#define FL_CR (*(volatile uint32_t *)0x40022010)
#define FL_AR (*(volatile uint32_t *)0x40022014)

static uint8_t rf_cs(volatile uint8_t *f, uint8_t n)  /* n = bytes before CS */
{
    uint8_t s = 0;
    for (uint8_t i = 0; i < n; i++) s += f[i];
    return (uint8_t)(0xFFu - s - (n - 1u));
}

static uint8_t clamp(uint8_t v, uint8_t max) { return v > max ? max : v; }

static int vol_slot_ok(void) { return E_VOL[1] == 6 && E_VOL[2] == 0x21; }

static int tone_slot_ready(void)
{
    volatile uint8_t *t = E_TONE;
    if (t[1] == 6 && t[2] == PATCH_TONE_HDR) return 1;
    if (t[1] == 3 && t[2] == QUERY_HDR) return 1;   /* slot holds the state query right now (v4) */
    /* first use: entry must still be the stock 34 0D 80 3C, and the stock tone frame must be where we expect */
    volatile uint8_t *s = E_TONE_STOCK;
    if (!(t[1] == 4 && t[2] == 0x34 && s[1] == 6 && s[2] == 0x13)) return 0;
    t[0] = PATCH_TONE_DELAY;
    for (int i = 3; i < 7; i++) t[i] = s[i];
    t[2] = PATCH_TONE_HDR;
    t[7] = rf_cs(t + 2, 5);
    t[1] = 6;
    return 1;
}

/* set one data byte of a 6-byte frame entry (if it carries the expected header) and fix its CS */
static void put(volatile uint8_t *e, uint8_t hdr, uint8_t idx, uint8_t v)
{
    if (e[1] != 6 || e[2] != hdr) return;
    __asm volatile ("cpsid i" ::: "memory");   /* the scheduler must not copy a half-updated frame */
    e[3 + idx] = v;
    e[7] = rf_cs(e + 2, 5);
    __asm volatile ("cpsie i" ::: "memory");
}

static uint8_t nib(uint8_t b, uint8_t hi, uint8_t v)
{
    return hi ? (uint8_t)((b & 0x0F) | (v << 4)) : (uint8_t)((b & 0xF0) | v);
}

/* The 4th cyclic slot is switched on/off by hook_base (hooks.S) from the content of entry 21 alone,
 * so a scheduler re-init (which sets the cyclic count back to 3) cannot drop it. */
static void tone_set(uint8_t byte, uint8_t hi, uint8_t v)
{
    if (!tone_slot_ready()) return;
    /* entry 18 (startup tone frame) always holds the current tone bytes; entry 21 may hold the query right now */
    if (E_TONE_STOCK[1] != 6 || E_TONE_STOCK[2] != 0x13) return;
    uint8_t b = nib(E_TONE_STOCK[3 + byte], hi, v);
    put(E_TONE, PATCH_TONE_HDR, byte, b);
    put(E_TONE_STOCK, 0x13, byte, b);
    put(E_TONE_S2, 0x13, byte, b);
}

static void vol_set(uint8_t idx, uint8_t v)
{
    if (!vol_slot_ok()) return;
    put(E_VOL, 0x21, idx, v);
    put(E_VOL_S1, 0x11, idx, v);
    put(E_VOL_S2, 0x11, idx, v);
}

static void restore_stock(void)
{
    static const uint8_t vol[4] = {0x23, 0x0B, 0x0B, 0x00}, tone[4] = {0x66, 0x60, 0x40, 0x00};
    for (uint8_t i = 0; i < 4; i++) {
        put(E_VOL, 0x21, i, vol[i]);
        put(E_VOL_S1, 0x11, i, vol[i]);
        put(E_VOL_S2, 0x11, i, vol[i]);
        put(E_TONE_STOCK, 0x13, i, tone[i]);
        put(E_TONE_S2, 0x13, i, tone[i]);
    }
    volatile uint8_t *t = E_TONE;  /* hook_base drops the 4th cyclic slot once entry 21 is stock again */
    if ((t[1] == 6 && t[2] == PATCH_TONE_HDR) || (t[1] == 3 && t[2] == QUERY_HDR)) {   /* -> 08 04 34 0D 80 3C */
        S->qslot = 0;
        t[1] = 4; t[0] = 0x08; t[2] = 0x34; t[3] = 0x0D; t[4] = 0x80; t[5] = 0x3C; t[6] = 0; t[7] = 0;
    }
}

/* ---------------------------------------------------------------- flash (v4) */

static void fl_wait(void) { while (FL_SR & 1u) { } }
static void fl_unlock(void) { if (FL_CR & 0x80u) { FL_KEYR = 0x45670123u; FL_KEYR = 0xCDEF89ABu; } }
static void fl_lock(void) { FL_CR |= 0x80u; }

static void fl_erase(void)
{
    fl_wait(); FL_SR = 0x34u;
    FL_CR |= 2u; FL_AR = PJ_PAGE; FL_CR |= 0x40u;
    fl_wait(); FL_CR &= ~2u;
}

static void fl_prog(uint32_t a, uint16_t v)
{
    fl_wait(); FL_SR = 0x34u;
    FL_CR |= 1u; *(volatile uint16_t *)a = v;
    fl_wait(); FL_CR &= ~1u;
}

/* record: 'P' 'J' A0..A9 mask_lo mask_hi cs_lo cs_hi, cs = ~sum(bytes 0..13) */
static uint16_t rec_cs(const volatile uint8_t *r)
{
    uint16_t s = 0;
    for (uint8_t i = 0; i < 14; i++) s += r[i];
    return (uint16_t)~s;
}

static int rec_ok(const volatile uint8_t *r)
{
    return r[0] == 'P' && r[1] == 'J' && (uint16_t)(r[14] | r[15] << 8) == rec_cs(r);
}

static const volatile uint8_t *rec_last(void)
{
    const volatile uint8_t *last = 0;
    for (uint32_t i = 0; i < PJ_NREC; i++) {
        const volatile uint8_t *r = (const volatile uint8_t *)(PJ_PAGE + i * PJ_REC);
        if (*(const volatile uint16_t *)r == 0xFFFFu) break;   /* records are appended: first empty = end */
        if (rec_ok(r)) last = r;
    }
    return last;
}

static uint32_t free_slots(void)
{
    uint32_t n = 0;
    for (uint32_t i = PJ_NREC; i-- > 0; n++)
        if (*(const volatile uint16_t *)(PJ_PAGE + i * PJ_REC) != 0xFFFFu) break;
    return n;
}

/* erase = the CPU stalls ~20 ms (flash busy, no code fetch, no interrupts): bytes on the UARTs can be lost. So the
 * page is compacted at boot (interrupts are off there anyway) while it still has room; at run time it is erased only
 * if 64 saves happen without a power cycle. */
static void save(int compact)
{
    uint8_t r[PJ_REC];
    r[0] = 'P'; r[1] = 'J';
    for (uint8_t i = 0; i < 10; i++) r[2 + i] = S->val[i];
    r[12] = (uint8_t)S->mask; r[13] = (uint8_t)(S->mask >> 8);
    uint16_t cs = rec_cs(r);
    r[14] = (uint8_t)cs; r[15] = (uint8_t)(cs >> 8);
    uint32_t a = 0;
    for (uint32_t i = 0; i < PJ_NREC; i++) {
        uint32_t p = PJ_PAGE + i * PJ_REC;
        if (*(const volatile uint16_t *)p == 0xFFFFu) { a = p; break; }
    }
    fl_unlock();
    if (!a || compact) { fl_erase(); a = PJ_PAGE; }
    for (uint8_t i = 0; i < PJ_REC; i += 2) fl_prog(a + i, (uint16_t)(r[i] | r[i + 1] << 8));
    fl_lock();
    uint8_t bad = 0;
    for (uint8_t i = 0; i < PJ_REC; i++) bad |= (uint8_t)(*(const volatile uint8_t *)(a + i) ^ r[i]);
    S->flash_err = bad ? 1 : 0;
    S->saves++;
}

/* ---------------------------------------------------------------- amp read-back (v4) */

static void slot_swap(void)
{
    /* entry 21 alternates tone frame / state query: swap right after the scheduler sent it (the amp TX buffer keeps
     * the last frame until the next one), so each of the two goes out every other 450 ms cycle */
    volatile uint8_t *t = E_TONE;
    uint8_t last = AMP_TXBUF[0];
    if (!S->qslot && t[1] == 6 && t[2] == PATCH_TONE_HDR && last == PATCH_TONE_HDR) {
        __asm volatile ("cpsid i" ::: "memory");
        t[2] = QUERY_HDR; t[3] = 0x00; t[4] = (uint8_t)(0xFF - QUERY_HDR - 0 - 1); t[1] = 3;
        __asm volatile ("cpsie i" ::: "memory");
        S->qslot = 1;
    } else if (S->qslot && t[1] == 3 && t[2] == QUERY_HDR && last == QUERY_HDR) {
        volatile uint8_t *s = E_TONE_STOCK;
        if (s[1] != 6 || s[2] != 0x13) return;
        __asm volatile ("cpsid i" ::: "memory");
        for (int i = 3; i < 7; i++) t[i] = s[i];
        t[2] = PATCH_TONE_HDR;
        t[7] = rf_cs(t + 2, 5);
        t[1] = 6;
        __asm volatile ("cpsie i" ::: "memory");
        S->qslot = 0;
    }
}

static void ack(uint8_t kind)   /* 1 ok (81 7E), 2 rejected (85 7A), 3 not initialised (83 7C) */
{
    uint8_t hdr = AMP_TXBUF[0];  /* the frame this reply belongs to */
    S->alive_t = 0;
    if (kind == 1) S->ok++;
    else if (kind == 2) { S->err++; S->last_rej = hdr; }
    else S->noinit++;
    if (hdr == PATCH_TONE_HDR) S->tone_st = kind;
    else if (hdr == 0x21) S->vol_st = kind;
    else if (hdr == QUERY_HDR) S->query_st = kind;
}

static void rx_byte(uint8_t b)
{
    volatile uint8_t *f = S->rx_buf;
    uint8_t n = S->rx_n, resync = 0;
    if (n) {
        f[n++] = b;
        if (n == 2) {
            if (f[0] == 0x81 && b == 0x7E) { ack(1); n = 0; }
            else if (f[0] == 0x85 && b == 0x7A) { ack(2); n = 0; }
            else if (f[0] == 0x83 && b == 0x7C) { ack(3); n = 0; }
            else if (!(f[0] == 0x81 && b == 0x00)) { n = 0; resync = 1; }   /* not a reply we know */
        } else if (n == 8) {                                                 /* 81 00 6x VV FF BB SS CS */
            uint8_t s = 0;
            for (uint8_t i = 0; i < 7; i++) s += f[i];
            if ((uint8_t)(0xFF - s - 6) == f[7] && (f[2] & 0xFE) == 0x60) {
                S->st_vol = f[3]; S->st_fad = f[4]; S->st_bal = f[5]; S->st_src = f[6];
                S->st_valid = 1; S->query_st = 1; S->alive_t = 0;
                n = 0;
            } else { n = 0; resync = 1; }
        }
        S->rx_n = n;
        if (!resync) return;
    }
    if (b == 0x81 || b == 0x83 || b == 0x85) { f[0] = b; S->rx_n = 1; }   /* possible start of an amp reply */
}

static void rx_scan(void)
{
    uint8_t head = AMP_HEAD, i = S->rx_idx;
    if (head >= 200) return;
    while (i != head) {
        rx_byte(AMP_RING[i]);
        i = (uint8_t)(i + 1 >= 200 ? 0 : i + 1);
    }
    S->rx_idx = i;
}

static int send_status(void)
{
    volatile uint8_t *t = HU_TX;
    if (t[0x98]) return 0;                       /* stock frame still going out: try again next tick */
    uint8_t d[STAT_LEN];
    d[0] = 2;                                    /* status format version (v1 = PJ4: d0..d11 only) */
    d[1] = (uint8_t)((S->alive_t < ALIVE_TICKS ? 1 : 0) | (S->st_valid ? 2 : 0) | (S->loaded ? 4 : 0) |
                     (S->dirty ? 8 : 0) | (S->flash_err ? 16 : 0) | (S->active ? 32 : 0));
    d[2] = S->st_vol; d[3] = S->st_fad; d[4] = S->st_bal; d[5] = S->st_src;
    d[6] = S->ok; d[7] = S->err; d[8] = S->noinit; d[9] = S->last_rej;
    d[10] = (uint8_t)((S->tone_st & 3) | (S->vol_st & 3) << 2 | (S->query_st & 3) << 4);
    d[11] = S->saves;
    for (uint8_t i = 0; i < 10; i++) d[12 + i] = S->val[i];   /* v2: the settings the box keeps (= flash once saved) */
    d[22] = (uint8_t)S->mask; d[23] = (uint8_t)(S->mask >> 8);
    t[0] = 0x5A; t[1] = 0xA5; t[2] = STAT_LEN; t[3] = 0x7A;
    uint8_t cs = STAT_LEN + 0x7A;
    for (uint8_t i = 0; i < STAT_LEN; i++) { t[4 + i] = d[i]; cs += d[i]; }
    t[4 + STAT_LEN] = (uint8_t)(cs - 1);         /* Hiworld CS = sum(LEN..DATA) - 1 */
    t[0x96] = STAT_LEN + 5; t[0x97] = 0; t[0x98] = 1;
    HU_TX_START();
    return 1;
}

/* ---------------------------------------------------------------- entry points */

static void remember(uint8_t item, uint8_t v)
{
    if (item < 0xA0 || item > 0xA9) return;
    uint16_t bit = (uint16_t)(1u << (item - 0xA0));
    if (!S->active) { S->active = 1; tone_slot_ready(); }   /* 4th slot on: carries the state query too */
    if ((S->mask & bit) && S->val[item - 0xA0] == v) return;   /* the app re-sends everything every 15 s: no write */
    S->val[item - 0xA0] = v;
    S->mask |= bit;
    if (!S->loading) { S->dirty = 1; S->dirty_t = 0; }
}

void pjb_apply(uint8_t item, uint8_t v)
{
    switch (item) {
    case 0xA0: v = clamp(v, PATCH_MAX_VOL); remember(item, v); vol_set(0, v); break;
    case 0xA1: v = clamp(v, 0x16); remember(item, v); vol_set(1, v); break;    /* fader 0 rear .. 0x0B .. 0x16 front */
    case 0xA2: v = clamp(v, 0x16); remember(item, v); vol_set(2, v); break;    /* balance 0 right .. 0x16 left */
    case 0xA3: v = clamp(v, 12); remember(item, v); tone_set(0, 1, v); break;  /* bass */
    case 0xA4: v = clamp(v, 12); remember(item, v); tone_set(0, 0, v); break;  /* treble */
    case 0xA5: v = clamp(v, 12); remember(item, v); tone_set(1, 1, v); break;  /* mid (low nibble stays 0) */
    case 0xA6: v = clamp(v, 5); remember(item, v); tone_set(2, 1, v); break;   /* subwoofer */
    case 0xA7: v = clamp(v, 5); remember(item, v); tone_set(2, 0, v); break;   /* sound field */
    case 0xA8: v = clamp(v, 4); remember(item, v); tone_set(3, 1, v); break;   /* amp EQ curve */
    case 0xA9: v = clamp(v, 2); remember(item, v); tone_set(3, 0, v); break;   /* PLII listening position */
    case 0xAF:
        if (v != 0x5A) break;
        restore_stock();
        S->mask = 0; S->active = 0;              /* forget the stored settings too: next boot = stock */
        S->dirty = 1; S->dirty_t = 0;
        break;
    default: break;                                         /* anything else: ignored, like stock */
    }
}

/* boot, interrupts still off, scheduler tables initialised (hook_boot after 0x0800443A) */
void pjb_boot(void)
{
    volatile uint8_t *m = (volatile uint8_t *)S;
    for (unsigned i = 0; i < sizeof(struct pj); i++) m[i] = 0;
    S->rx_idx = AMP_HEAD < 200 ? AMP_HEAD : 0;
    const volatile uint8_t *r = rec_last();
    if (!r) return;
    uint16_t mask = (uint16_t)(r[12] | r[13] << 8);
    S->loaded = mask ? 1 : 0;
    S->loading = 1;
    for (uint8_t i = 0; i < 10; i++)
        if (mask & (1u << i)) pjb_apply((uint8_t)(0xA0 + i), r[2 + i]);
    S->loading = 0;
    if (!mask) S->active = 0;                   /* record left by AF 5A: stay stock */
    else if (free_slots() < 16) { save(1); S->saves = 0; }   /* compact now, not during a drive */
}

/* main-loop tick, every 4 ms (hook_tick, after the stock amp RX parser 0x08004544) */
void pjb_tick(void)
{
    rx_scan();
    if (S->alive_t < 0xFFFFu) S->alive_t++;
    if (S->dirty && ++S->dirty_t >= SAVE_TICKS) { S->dirty = 0; save(0); }
    if (!S->active) return;
    slot_swap();
    if (++S->stat_t >= STAT_TICKS) S->stat_t = send_status() ? 0 : STAT_TICKS;
}
