package dev.t1m3.qplayer.app.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.t1m3.qplayer.app.bridge.HifiOutput
import dev.t1m3.qplayer.app.bridge.PlayerBridge
import dev.t1m3.qplayer.app.bridge.SettingsState
import dev.t1m3.qplayer.app.components.collectDerived
import dev.t1m3.qplayer.app.design.Ui
import dev.t1m3.qplayer.app.dialogs.MiuixDialog
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Slider

@Composable
internal fun HifiSettings(bridge: PlayerBridge, settings: SettingsState) {
    val output by bridge.playback.state.collectDerived { it.hifi }
    val volume by bridge.playback.state.collectDerived { it.volume }
    LaunchedEffect(bridge) { bridge.playback.refreshHifiOutput() }
    if (!output.supported) return

    CaptionedCard(bridge.text("settings.hifiChain.title")) {
        HifiChainRows(bridge, output, settings)
        SettingRowFrame(
            title = bridge.text("settings.hifiChain.refresh"),
            icon = "refresh",
            separator = true,
            onClick = bridge.playback::refreshHifiOutput,
        )
    }
    if (output.volumeKind.isNotEmpty() && output.enabled) {
        CaptionedCard(bridge.text("settings.volume.title")) {
            SettingRowFrame(
                title = bridge.text(if (output.volumeKind == "hardware")
                    "settings.hifiVolumeMode.hardware" else "settings.hifiVolumeMode.software"),
                value = "${(volume * 100).roundToInt()}%",
                icon = "volume_up",
                clickable = false,
            )
            Slider(
                value = volume * 100,
                onValueChange = { bridge.settings.setAppVolume(it.roundToInt()) },
                valueRange = 0f..100f,
                steps = 99,
                modifier = Modifier.fillMaxWidth().padding(horizontal = Ui.space4),
            )
        }
    }
    MiuixDialog(
        show = output.devicePickerOpen,
        onDismissRequest = bridge.playback::closeHifiDevicePicker,
        title = bridge.text("settings.hifiOutputDevice.title"),
        showAcceptButton = false,
        rejectText = bridge.text("common.close"),
        neutralText = bridge.text("settings.hifiDevice.refresh"),
        showNeutralButton = true,
        onNeutral = bridge.playback::refreshHifiOutput,
    ) {
        Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
            output.devices.forEach { device ->
                SettingRowFrame(
                    title = device.name,
                    indicator = if (device.id == settings.string("hifiOutputDevice")) "check" else "",
                    onClick = { bridge.playback.selectHifiDevice(device.id) },
                )
            }
        }
    }
}

@Composable
internal fun HifiChainRows(bridge: PlayerBridge, output: HifiOutput, settings: SettingsState) {
    fun text(key: String) = bridge.text("settings.hifiChain.$key")
    fun mode(id: Int) = bridge.text(if (id == 1) "settings.hifi.mode.exclusive" else "settings.hifi.mode.system")
    fun route(value: String) = value.ifBlank { "—" }

    val rows = buildList {
        add(text("mode.title") to mode(output.requestedMode))
        add(text("effective.title") to mode(output.effectiveMode))
        val exclusive = output.exclusiveState.takeIf { it in listOf("full", "partial") } ?: "none"
        add(text("exclusive.title") to text("exclusive.$exclusive"))
        add(text("source.title") to if (output.sourcePending) bridge.text("lyric.chain.sourceFormat.reading") else route(output.sourceFormat))
        add(text("output.title") to route(output.deviceName))
        if (output.uacVersion.isNotBlank()) add(text("uac.title") to output.uacVersion)
        add(text("format.title") to route(output.outputFormat))
        add(text("capability.usb.title") to text(if (output.usbPresent) "capability.usb.present" else "capability.usb.absent"))
        if (output.effectiveMode == 1 && output.exclusiveState == "full" &&
            settings.bool("hifiTubeTone") && settings.int("hifiTubeAmount") > 0
        ) {
            add(text("tone.title") to text("tone.tube"))
        }
        if (output.resampled) add(text("status.title") to text("status.resampled"))
        add(text("capability.title") to text(when {
            output.bitPerfectActive -> "capability.active"
            output.bitPerfectSupported -> "capability.available"
            else -> "capability.unsupported"
        }))
    }
    rows.forEachIndexed { index, (title, value) ->
        SettingRowFrame(title = title, value = value, separator = index > 0, clickable = false)
    }
    val note = output.fallbackReason.ifBlank { output.reason }
    if (note.isNotBlank()) {
        SettingRowFrame(title = text("reason.title"), summary = note, separator = true, clickable = false)
    }
}

@Composable
fun HifiVolumeHud(bridge: PlayerBridge, modifier: Modifier = Modifier, onAdjust: () -> Unit) {
    val volume by bridge.playback.state.collectDerived { it.volume }
    Column(modifier.padding(horizontal = Ui.space4).widthIn(max = 360.dp).fillMaxWidth()) {
        SettingCard {
            SettingRowFrame(
                title = bridge.text("settings.volume.title"),
                value = (volume * 100).roundToInt().toString() + "%",
                icon = "volume_up",
                clickable = false,
            )
            Slider(
                value = volume * 100,
                onValueChange = {
                    bridge.settings.setAppVolume(it.roundToInt())
                    onAdjust()
                },
                valueRange = 0f..100f,
                steps = 99,
                modifier = Modifier.fillMaxWidth().padding(horizontal = Ui.space4),
            )
        }
    }
}
