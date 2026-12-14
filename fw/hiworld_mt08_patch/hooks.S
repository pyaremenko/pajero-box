/* Hooks for H1H2MT083A-250722. Placed at 0x08007580 (end of the stock image), see link.ld / patch.py. */
    .syntax unified
    .cpu cortex-m3
    .thumb
    .section .text.hooks, "ax"

/* Hook A @0x080032C4 replaces `ldrb r1,[r5,#1]; ldr r0,[r5,#4]` (RX table match, right after the payload copy,
 * before `strb r7,[r0,r1]` sets the "new" flag). Context: main loop. Must return r0/r1 as the original code and
 * keep r2-r12 (r2/r3 are dead there, kept anyway). */
    .global hook_rx
    .type hook_rx, %function
hook_rx:
    push    {r0-r5, r12, lr}       /* 8 regs: keeps 8-byte stack alignment */
    ldrb    r1, [r5, #1]           /* len */
    ldr     r0, [r5, #4]           /* buffer */
    ldr     r2, =0x20001529
    cmp     r0, r2
    bne     1f
    cmp     r1, #2
    bne     1f
    ldrb    r0, [r2, #0]           /* item */
    ldrb    r1, [r2, #1]           /* value */
    bl      pjb_apply
1:  pop     {r0-r5, r12, lr}
    ldrb    r1, [r5, #1]           /* the two replaced instructions */
    ldr     r0, [r5, #4]
    bx      lr

/* Hook C @0x080031F8 replaces `bl 0x08004544` (stock amp RX parser) in the main-loop tick (flag 0x200010FD, every
 * 4 ms). Calls the stock function, then pjb_tick. r4/r5 are live in the loop: AAPCS keeps them. (v4) */
    .global hook_tick
    .type hook_tick, %function
hook_tick:
    push    {r4, lr}
    ldr     r0, =0x08004545
    blx     r0
    bl      pjb_tick
    pop     {r4, pc}

/* Hook E @0x080031BE replaces `bl 0x0800443A` (amp USART init, last init call before `cpsie i`): the scheduler
 * tables are initialised by then (0x08003B00 runs before). Calls the stock function, then pjb_boot. (v4) */
    .global hook_boot
    .type hook_boot, %function
hook_boot:
    push    {r4, lr}
    ldr     r0, =0x0800443B
    blx     r0
    bl      pjb_boot
    pop     {r4, pc}

/* Hook B @0x08004794 replaces `add.w r5, r5, #220` (cyclic table base = startup table + 22 entries).
 * In: r4 = scheduler state 0x2000113D ([3] cyclic idx, [4] cyclic count), r5 = table 0x20001158,
 *     r0 = idx*5 (already computed from [3]); r1..r3 are dead here (reloaded before use), flags dead.
 * If startup entry 21 holds our tone frame (len 6, header PATCH_TONE_HDR) or, in v4, the state query that alternates
 * with it in the same slot (len 3, header 0x28), the cyclic list is 4 slots starting at
 * entry 21 (tone, ping, 2E, vol), otherwise the stock 3 slots at entry 22. On a switch the index is moved with the
 * base so the same frame stays next: 3->4 idx+1, 4->3 idx-1 (tone slot at idx 0 -> ping). Count is only 3 or 4. */
#ifndef PATCH_TONE_HDR
#define PATCH_TONE_HDR 0x23
#endif
    .global hook_base
    .type hook_base, %function
hook_base:
    push    {r1-r3, lr}
    ldr     r2, =0x2000122A        /* entry 21 */
    ldrb    r3, [r2, #1]
    cmp     r3, #3
    beq     6f
    cmp     r3, #6
    bne     3f
    ldrb    r3, [r2, #2]
    cmp     r3, #PATCH_TONE_HDR
    bne     3f
    b       7f
6:  ldrb    r3, [r2, #2]           /* len 3: the query 28 00 D6 */
    cmp     r3, #0x28
    bne     3f
7:  ldrb    r3, [r4, #4]           /* tone/query slot present: 4 slots */
    cmp     r3, #4
    beq     2f
    movs    r3, #4
    strb    r3, [r4, #4]
    ldrb    r3, [r4, #3]
    adds    r3, #1
    strb    r3, [r4, #3]
    adds    r0, #5
2:  adds    r5, #210
    pop     {r1-r3, pc}
3:  ldrb    r3, [r4, #4]           /* no tone slot: stock 3 slots */
    cmp     r3, #4
    bne     5f
    movs    r3, #3
    strb    r3, [r4, #4]
    ldrb    r3, [r4, #3]
    cbz     r3, 5f
    subs    r3, #1
    strb    r3, [r4, #3]
    subs    r0, #5
5:  adds    r5, #220
    pop     {r1-r3, pc}
    .ltorg
