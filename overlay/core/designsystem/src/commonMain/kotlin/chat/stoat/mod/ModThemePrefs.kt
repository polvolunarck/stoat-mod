package chat.stoat.mod

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Karma (paridade web): accent/contraste, no módulo do tema. */
object ModThemePrefs {
    var accentColor by mutableStateOf("default")
    var contrast by mutableStateOf("normal")
}
