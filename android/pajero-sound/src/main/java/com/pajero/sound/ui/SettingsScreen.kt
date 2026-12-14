package com.pajero.sound.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.pajero.sound.R
import com.pajero.sound.data.Ack
import com.pajero.sound.data.BoxType
import com.pajero.sound.data.Hw
import com.pajero.sound.data.HiworldClient

/** Settings: canbox type + Hiworld MT08 options (amp-volume mode, volume cap, restore stock). */
@Composable
fun SettingsScreen() {
    val ctx = LocalContext.current
    val h = HiworldClient
    val hw = h.hiworld
    Row(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Panel(stringResource(R.string.canbox)) {
                Action(stringResource(R.string.box_xp), Modifier.fillMaxWidth(), primary = !hw) { h.setBox(ctx, BoxType.XP_BRIDGE) }
                Spacer(Modifier.height(10.dp))
                Action(stringResource(R.string.box_hw), Modifier.fillMaxWidth(), primary = hw) { h.setBox(ctx, BoxType.HIWORLD) }
                Spacer(Modifier.height(12.dp))
                Note(stringResource(if (hw) R.string.box_hw_note else R.string.box_xp_note))
            }
            if (hw) BoxStatusPanel()
            Spacer(Modifier.weight(1f))
            if (hw) {
                Note(stringResource(R.string.hw_status, h.sentCount, h.teyesVol, h.ampVol))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Action(stringResource(R.string.resend), Modifier.weight(1f)) { h.resendAll() }
                    RestoreStockButton(Modifier.weight(1f))
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Panel(stringResource(R.string.hw_volume) + " · " + stringResource(R.string.box_hw)) {
                Toggle(stringResource(R.string.amp_vol_mode), h.ampVolumeMode, enabled = hw) { h.changeAmpVolumeMode(it) }
                Note(stringResource(R.string.amp_vol_mode_note))
                Spacer(Modifier.height(16.dp))
                if (h.ampVolumeMode || !hw) {
                    StepScale(stringResource(R.string.vol_cap), h.volCap, 20, Hw.VOL_HARD_MAX, enabled = hw && h.ampVolumeMode) { h.changeVolCap(it) }
                    Spacer(Modifier.height(4.dp))
                    Note(stringResource(R.string.vol_cap_warn), warn = h.volCap > Hw.VOL_STOCK)
                } else {
                    StepScale(stringResource(R.string.fixed_level), h.fixedLevel, 10, Hw.VOL_HARD_MAX) { h.changeFixedLevel(it) }
                    Spacer(Modifier.height(4.dp))
                    Note(stringResource(R.string.fixed_level_note), warn = h.fixedLevel > Hw.VOL_STOCK)
                }
                Note(h.fwCap?.let { stringResource(R.string.fw_cap, com.pajero.sound.data.MsClient.canbusVer, it, h.effCap) }
                    ?: stringResource(R.string.fw_cap_unknown), warn = h.fwCap != null && h.volCap > h.fwCap!!)
            }
        }
    }
}

/** Read-back from a PJ4+ box: what the amplifier itself reports and whether the box has the settings saved. */
@Composable
private fun BoxStatusPanel() {
    val h = HiworldClient
    val st = h.boxStatus
    val fresh = h.boxStatusFresh
    Panel(stringResource(R.string.box_status)) {
        Note(when (h.sync) {
            com.pajero.sound.data.SettingsSync.WAITING -> stringResource(R.string.sync_waiting)
            com.pajero.sound.data.SettingsSync.FROM_BOX -> stringResource(R.string.sync_box)
            com.pajero.sound.data.SettingsSync.FROM_APP -> stringResource(R.string.sync_app)
        })
        when {
            st == null -> Note(stringResource(R.string.box_status_none))
            !fresh -> Note(stringResource(R.string.box_status_stale), warn = true)
            else -> {
                Note(if (!st.alive) stringResource(R.string.box_amp_silent)
                     else if (st.stateValid) stringResource(R.string.box_amp_state, st.vol, st.fader - 11, st.balance - 11)
                     else stringResource(R.string.box_amp_alive), warn = !st.alive)
                val tone = when (st.tone) { Ack.OK -> "accepted"; Ack.REJECTED -> "REJECTED"; Ack.NOT_INIT -> "amp not initialised"; Ack.UNKNOWN -> "—" }
                Note(stringResource(R.string.box_acks, st.ok, st.rejected, st.notInit, tone),
                     warn = st.rejected > 0 || st.notInit > 0)
                Note(when {
                    st.flashError -> stringResource(R.string.box_flash_err)
                    st.savePending -> stringResource(R.string.box_flash_pending)
                    else -> stringResource(R.string.box_flash_saved, st.saves)
                } + if (st.loadedFromFlash) " " + stringResource(R.string.box_flash_loaded) else "", warn = st.flashError)
            }
        }
    }
}

/** Restore stock wipes the settings kept in the box too: needs a second tap within 4 s. */
@Composable
private fun RestoreStockButton(modifier: Modifier) {
    var armed by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(armed) { if (armed) { kotlinx.coroutines.delay(4000); armed = false } }
    Action(stringResource(if (armed) R.string.restore_confirm else R.string.restore_stock), modifier, primary = armed) {
        if (armed) { armed = false; HiworldClient.restoreStock() } else armed = true
    }
}
