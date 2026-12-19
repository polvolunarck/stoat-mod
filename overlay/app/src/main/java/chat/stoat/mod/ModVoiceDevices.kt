package chat.stoat.mod

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import chat.stoat.core.designsystem.icons.StoatIcons
import chat.stoat.core.designsystem.icons.painter
import chat.stoat.shared.resources.Res
import chat.stoat.shared.resources.mod_camera
import chat.stoat.shared.resources.mod_camera_back
import chat.stoat.shared.resources.mod_camera_external
import chat.stoat.shared.resources.mod_camera_front
import chat.stoat.shared.resources.mod_device_default
import chat.stoat.shared.resources.mod_mic_bluetooth
import chat.stoat.shared.resources.mod_mic_builtin
import chat.stoat.shared.resources.mod_mic_usb
import chat.stoat.shared.resources.mod_mic_wired
import chat.stoat.shared.resources.mod_microphone
import chat.stoat.voice.VoiceCallManager
import io.livekit.android.room.track.LocalVideoTrack
import io.livekit.android.room.track.Track
import org.jetbrains.compose.resources.stringResource

/**
 * Karma (paridade web): seleção persistente de microfone e câmera.
 *
 * Microfone: o LiveKit Android não aceita deviceId de áudio, então a
 * escolha é aplicada no AudioManager do sistema
 * (setCommunicationDevice no Android 12+, SCO Bluetooth antes disso).
 * Isso também move a saída para o mesmo aparelho — é o modelo de
 * comunicação do Android, não uma escolha nossa.
 *
 * Câmera: deviceId do Camera2 via LocalVideoTrackOptions na entrada
 * da chamada e switchCamera(deviceId) durante a chamada.
 */
object ModVoiceDevices {
    fun micDeviceKeys(context: Context): List<String> {
        val audioManager = context.getSystemService(AudioManager::class.java)
            ?: return emptyList()
        return audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .filter { it.isSource }
            .map { micKey(it) }
            .distinct()
    }

    private fun micKey(device: AudioDeviceInfo): String {
        val type = when (device.type) {
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> "builtin"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET -> "bluetooth"
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET -> "usb"
            else -> "other${device.type}"
        }
        return "$type|${device.productName}"
    }

    fun cameraDeviceKeys(context: Context): List<String> {
        val cameraManager = context.getSystemService(CameraManager::class.java)
            ?: return emptyList()
        return runCatching {
            cameraManager.cameraIdList.map { id ->
                val facing = cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING)
                val kind = when (facing) {
                    CameraCharacteristics.LENS_FACING_FRONT -> "front"
                    CameraCharacteristics.LENS_FACING_BACK -> "back"
                    else -> "external"
                }
                "$kind|$id"
            }
        }.getOrDefault(emptyList())
    }

    /** Aplica a escolha de microfone agora (e na entrada da chamada). */
    fun applyMicDevice(context: Context, key: String) {
        val audioManager = context.getSystemService(AudioManager::class.java) ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (key.isEmpty()) {
                    audioManager.clearCommunicationDevice()
                } else {
                    val device = audioManager
                        .getDevices(AudioManager.GET_DEVICES_INPUTS)
                        .firstOrNull { micKey(it) == key }
                    if (device != null) {
                        audioManager.setCommunicationDevice(device)
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                if (key.startsWith("bluetooth|")) {
                    audioManager.startBluetoothSco()
                    audioManager.isBluetoothScoOn = true
                } else {
                    audioManager.isBluetoothScoOn = false
                    audioManager.stopBluetoothSco()
                }
            }
        }
    }

    /** Aplica a escolha de câmera na chamada em andamento, se houver. */
    fun applyCameraDevice(key: String) {
        val cameraId = key.substringAfter('|', "").ifEmpty { return }
        val room = VoiceCallManager.room ?: return
        val track = room.localParticipant
            .getTrackPublication(Track.Source.CAMERA)?.track as? LocalVideoTrack
        track?.switchCamera(deviceId = cameraId)
    }

    /** id de câmera guardado, para os padrões da sala no join. */
    fun selectedCameraId(): String? =
        Mod.cameraDeviceKey.substringAfter('|', "").ifEmpty { null }
}

@Composable
fun modMicDeviceLabel(key: String): String {
    if (key.isEmpty()) return stringResource(Res.string.mod_device_default)
    val type = key.substringBefore('|')
    val name = key.substringAfter('|', "")
    val base = when (type) {
        "builtin" -> stringResource(Res.string.mod_mic_builtin)
        "wired" -> stringResource(Res.string.mod_mic_wired)
        "bluetooth" -> stringResource(Res.string.mod_mic_bluetooth)
        "usb" -> stringResource(Res.string.mod_mic_usb)
        else -> name
    }
    return if (name.isNotBlank() && type != "builtin" && base != name) {
        "$base ($name)"
    } else {
        base
    }
}

@Composable
fun modCameraDeviceLabel(key: String): String {
    if (key.isEmpty()) return stringResource(Res.string.mod_device_default)
    return when (key.substringBefore('|')) {
        "front" -> stringResource(Res.string.mod_camera_front)
        "back" -> stringResource(Res.string.mod_camera_back)
        else -> stringResource(Res.string.mod_camera_external)
    }
}

/** Seletores de microfone/câmera dentro da chamada (paridade web). */
@Composable
fun ModVoiceDevicePickers() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        ModDevicePickerRow(
            title = stringResource(Res.string.mod_microphone),
            icon = StoatIcons.Microphone,
            devices = remember { Mod.micDevices() },
            currentKey = Mod.micDeviceKey,
            label = { modMicDeviceLabel(it) },
            onSelect = { key ->
                Mod.setPref("micDeviceKey", key)
                Mod.onMicDeviceSelected?.invoke(key)
            },
        )
        ModDevicePickerRow(
            title = stringResource(Res.string.mod_camera),
            icon = StoatIcons.CallCamera,
            devices = remember { Mod.cameraDevices() },
            currentKey = Mod.cameraDeviceKey,
            label = { modCameraDeviceLabel(it) },
            onSelect = { key ->
                Mod.setPref("cameraDeviceKey", key)
                Mod.onCameraDeviceSelected?.invoke(key)
            },
        )
    }
}

@Composable
private fun ModDevicePickerRow(
    title: String,
    icon: chat.stoat.core.designsystem.icons.StoatIcon,
    devices: List<String>,
    currentKey: String,
    label: @Composable (String) -> String,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        ListItem(
            colors = ListItemDefaults.colors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer
            ),
            leadingContent = {
                Icon(painter = icon.painter(), contentDescription = null)
            },
            supportingContent = { Text(label(currentKey)) },
            modifier = Modifier
                .clip(MaterialTheme.shapes.extraSmall)
                .clickable { open = true },
        ) {
            Text(title)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            (listOf("") + devices).forEach { key ->
                DropdownMenuItem(
                    text = { Text(label(key)) },
                    trailingIcon = {
                        if (key == currentKey) {
                            Icon(
                                painter = StoatIcons.Selected.painter(),
                                contentDescription = null,
                            )
                        }
                    },
                    onClick = {
                        onSelect(key)
                        open = false
                    },
                )
            }
        }
    }
}
