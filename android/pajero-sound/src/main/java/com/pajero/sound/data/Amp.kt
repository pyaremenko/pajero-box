package com.pajero.sound.data

/**
 * Amp setters used by the screens and presets; routes to the selected canbox:
 *  - XP bridge: CANBUS cmd(2,{item,value}) via [MsClient.amp] (protocol 354 + PJB items), state read back from 0x17;
 *  - Hiworld MT08 (patched): CANBUS cmd(1,{0xA?,value}) via [HiworldClient], state kept locally.
 * Tone values are raw amp units 0..12 (centre 6) in both cases.
 */
object Amp {
    val hiworld: Boolean get() = HiworldClient.hiworld

    fun fader(v: Int) = if (hiworld) HiworldClient.set(Hw.FADER, v) else MsClient.amp(Items.FAD, v)
    fun balance(v: Int) = if (hiworld) HiworldClient.set(Hw.BALANCE, v) else MsClient.amp(Items.BAL, v)
    fun bass(raw: Int, pjb: Boolean) = if (hiworld) HiworldClient.set(Hw.BASS, raw) else MsClient.amp(Items.BASS, Tone.encode(raw, pjb))
    fun mid(raw: Int, pjb: Boolean) = if (hiworld) HiworldClient.set(Hw.MID, raw) else MsClient.amp(Items.MID, Tone.encode(raw, pjb))
    fun treble(raw: Int, pjb: Boolean) = if (hiworld) HiworldClient.set(Hw.TREBLE, raw) else MsClient.amp(Items.TRE, Tone.encode(raw, pjb))
    fun sub(v: Int) = if (hiworld) HiworldClient.set(Hw.SUB, v) else MsClient.amp(Items.PJB_SUB, v)
    fun field(v: Int) = if (hiworld) HiworldClient.set(Hw.FIELD, v) else MsClient.amp(Items.PJB_FIELD, v)
    fun pos(v: Int) = if (hiworld) HiworldClient.set(Hw.POS, v) else MsClient.amp(Items.PJB_POS, v)
    fun ampEq(v: Int) = if (hiworld) HiworldClient.set(Hw.EQ, v) else MsClient.amp(Items.PJB_AMP_EQ, v)

    /** Current amp state: read back from frame 0x17 (XP) or the locally kept state (Hiworld). */
    fun state(): AmpState = if (hiworld) hiworldView() else AmpState.from(MsClient.canbus, MsClient.ampSlotBase)

    private fun hiworldView(): AmpState {
        val s = HiworldClient.state
        return AmpState(
            valid = true, pjb = true,
            fader = s.fader, balance = s.balance, bass = s.bass, mid = s.mid, treble = s.treble,
            sub = s.sub, field = s.field, pos = s.pos, ampEq = s.eq,
            vol = HiworldClient.ampVol, punch = 0,
            ampState = -1, pon = false, testActive = false,
        )
    }
}
