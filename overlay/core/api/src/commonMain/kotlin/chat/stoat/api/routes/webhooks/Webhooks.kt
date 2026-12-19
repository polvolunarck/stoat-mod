package chat.stoat.api.routes.webhooks

import chat.stoat.api.StoatAPIError
import chat.stoat.api.StoatHttp
import chat.stoat.api.StoatJson
import chat.stoat.api.api
import chat.stoat.core.model.schemas.AutumnResource
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Karma: webhooks do canal, como no Stoat web (Configurações do canal).
// Token só entra na URL copiada sob ação explícita; nunca logar.

@Serializable
data class ChannelWebhook(
    val id: String,
    val name: String,
    val avatar: AutumnResource? = null,
    @SerialName("channel_id") val channelId: String? = null,
    val token: String? = null,
)

@Serializable
private data class WebhookNameBody(val name: String)

private suspend fun HttpResponse.ensureSuccess(what: String): String {
    val body = bodyAsText()
    if (status.isSuccess()) return body
    runCatching { StoatJson.decodeFromString(StoatAPIError.serializer(), body) }
        .onSuccess { throw Exception(it.type) }
    throw Exception("Failed to $what")
}

suspend fun fetchChannelWebhooks(channelId: String): List<ChannelWebhook> {
    val body = StoatHttp.get("/channels/$channelId/webhooks".api())
        .ensureSuccess("fetch webhooks")
    return StoatJson.decodeFromString(body)
}

suspend fun createChannelWebhook(channelId: String, name: String): ChannelWebhook {
    val body = StoatHttp.post("/channels/$channelId/webhooks".api()) {
        setBody(WebhookNameBody(name))
        contentType(ContentType.Application.Json)
    }.ensureSuccess("create webhook")
    return StoatJson.decodeFromString(ChannelWebhook.serializer(), body)
}

suspend fun renameChannelWebhook(webhook: ChannelWebhook, name: String): ChannelWebhook {
    val body = StoatHttp.patch("/webhooks/${webhook.id}/${webhook.token}".api()) {
        setBody(WebhookNameBody(name))
        contentType(ContentType.Application.Json)
    }.ensureSuccess("edit webhook")
    return StoatJson.decodeFromString(ChannelWebhook.serializer(), body)
}

suspend fun deleteChannelWebhook(webhook: ChannelWebhook) {
    StoatHttp.delete("/webhooks/${webhook.id}/${webhook.token}".api())
        .ensureSuccess("delete webhook")
}

// Karma (paridade web): avatar do webhook.
@Serializable
private data class WebhookAvatarBody(val avatar: String)

suspend fun editChannelWebhookAvatar(webhook: ChannelWebhook, avatarId: String): ChannelWebhook {
    val body = StoatHttp.patch("/webhooks/${webhook.id}/${webhook.token}".api()) {
        setBody(WebhookAvatarBody(avatarId))
        contentType(ContentType.Application.Json)
    }.ensureSuccess("edit webhook avatar")
    return StoatJson.decodeFromString(ChannelWebhook.serializer(), body)
}
