package chat.stoat.services

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import chat.stoat.c2dm.PushRelay

/**
 * stoat-mod: religa o serviço de notificações após reiniciar o celular
 * (BOOT_COMPLETED / QUICKBOOT_POWERON têm isenção para iniciar foreground
 * service) e após atualizar o APK (MY_PACKAGE_REPLACED; se o Android
 * recusar o início em background, o serviço volta na próxima abertura
 * do app). Force-stop nas configurações continua impedindo tudo até
 * reabrir o app — limite do Android, sem contorno.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON", // constante não é pública no SDK
            Intent.ACTION_MY_PACKAGE_REPLACED,
            // stoat-mod (relay): com relay confirmado, quem acorda é o
            // FCM; não religa o serviço permanente no boot.
            -> if (PushRelay.shouldUseKeepAlive(context)) {
                RealtimeKeepAliveService.start(context)
            }
        }
    }
}
