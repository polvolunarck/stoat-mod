package chat.stoat.mod

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import io.github.vinceglb.filekit.PlatformFile

/**
 * Karma (paridade web): imagem da área de transferência para o
 * compositor. O Android entrega a imagem copiada como Uri
 * (galeria, navegador, outro app); bitmap solto sem Uri não tem
 * leitura pública no ClipboardManager, então esse caso não cola.
 */
object ModClipboardImage {
    fun install(context: Context) {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
            ?: return
        Mod.clipboardImageFile = { currentImage(context, clipboard) }
        clipboard.addPrimaryClipChangedListener {
            Mod.clipboardImageVersion++
        }
        // Clipboard já pode ter imagem ao abrir o app.
        Mod.clipboardImageVersion++
    }

    private fun currentImage(
        context: Context,
        clipboard: ClipboardManager,
    ): PlatformFile? {
        val clip = runCatching { clipboard.primaryClip }.getOrNull()
            ?: return null
        if (clip.itemCount == 0) return null
        val item = clip.getItemAt(0)

        item.uri?.let { uri ->
            if (isImageUri(context, uri)) return PlatformFile(uri)
        }

        return null
    }

    private fun isImageUri(context: Context, uri: Uri): Boolean {
        val type = runCatching { context.contentResolver.getType(uri) }
            .getOrNull()
        if (type != null) return type.startsWith("image/")
        // Sem tipo resolvido, aceita content:// — o pipeline de anexo
        // valida o arquivo ao enviar; Uri de texto não costuma vir aqui
        // porque clip de texto puro não traz Uri.
        return uri.scheme == "content" || uri.scheme == "file"
    }
}
