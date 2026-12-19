package chat.stoat.api.routes.bots

import chat.stoat.api.StoatAPIError
import chat.stoat.api.StoatHttp
import chat.stoat.api.StoatJson
import chat.stoat.api.api
import chat.stoat.api.routes.account.MFA_TICKET_HEADER_NAME
import chat.stoat.core.model.schemas.User
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Karma: aba de Bots igual à do Stoat web (Configurações → Bots).
// Endpoints conferidos no for-web/SDK: GET /bots/@me, POST /bots/create,
// PATCH /bots/{id}, POST /bots/{id}/invite, DELETE /bots/{id} (ticket MFA).

@Serializable
data class OwnedBot(
    @SerialName("_id") val id: String,
    val owner: String? = null,
    // Token só é exibido/copiado sob ação explícita do usuário na tela;
    // nunca logar este valor.
    val token: String? = null,
    val public: Boolean = false,
    val analytics: Boolean = false,
    val discoverable: Boolean = false,
    @SerialName("interactions_url") val interactionsUrl: String? = null,
    @SerialName("terms_of_service_url") val termsOfServiceUrl: String? = null,
    @SerialName("privacy_policy_url") val privacyPolicyUrl: String? = null,
    @SerialName("default_permissions") val defaultPermissions: Long? = null,
)

@Serializable
data class OwnedBotsResponse(
    val bots: List<OwnedBot> = emptyList(),
    val users: List<User> = emptyList(),
)

@Serializable
private data class CreateBotBody(val name: String)

@Serializable
private data class CreateBotResponse(
    @SerialName("_id") val id: String,
    val owner: String? = null,
    val token: String? = null,
    val public: Boolean = false,
    val analytics: Boolean = false,
    val discoverable: Boolean = false,
    val user: User,
)

@Serializable
private data class EditBotBody(
    val name: String? = null,
    val public: Boolean? = null,
    val remove: List<String>? = null,
)

@Serializable
private data class InviteBotBody(val server: String)

private suspend fun HttpResponse.ensureSuccess(what: String): String {
    val body = bodyAsText()
    if (status.isSuccess()) return body
    runCatching { StoatJson.decodeFromString(StoatAPIError.serializer(), body) }
        .onSuccess { throw Exception(it.type) }
    throw Exception("Failed to $what")
}

suspend fun fetchOwnedBots(): OwnedBotsResponse {
    val body = StoatHttp.get("/bots/@me".api()).ensureSuccess("fetch bots")
    return StoatJson.decodeFromString(OwnedBotsResponse.serializer(), body)
}

suspend fun createBot(name: String): Pair<OwnedBot, User> {
    val body = StoatHttp.post("/bots/create".api()) {
        setBody(CreateBotBody(name))
        contentType(ContentType.Application.Json)
    }.ensureSuccess("create bot")
    val res = StoatJson.decodeFromString(CreateBotResponse.serializer(), body)
    return OwnedBot(
        id = res.id,
        owner = res.owner,
        token = res.token,
        public = res.public,
        analytics = res.analytics,
        discoverable = res.discoverable,
    ) to res.user
}

suspend fun editBot(
    botId: String,
    name: String? = null,
    public: Boolean? = null,
    resetToken: Boolean = false,
): OwnedBot {
    val body = StoatHttp.patch("/bots/$botId".api()) {
        setBody(
            EditBotBody(
                name = name,
                public = public,
                remove = if (resetToken) listOf("Token") else null,
            )
        )
        contentType(ContentType.Application.Json)
    }.ensureSuccess("edit bot")
    return StoatJson.decodeFromString(OwnedBot.serializer(), body)
}

suspend fun inviteBotToServer(botId: String, serverId: String) {
    StoatHttp.post("/bots/$botId/invite".api()) {
        setBody(InviteBotBody(serverId))
        contentType(ContentType.Application.Json)
    }.ensureSuccess("invite bot")
}

suspend fun deleteBot(botId: String, mfaTicketToken: String) {
    StoatHttp.delete("/bots/$botId".api()) {
        header(MFA_TICKET_HEADER_NAME, mfaTicketToken)
    }.ensureSuccess("delete bot")
}

@Serializable
data class DiscoverRequestStatus(
    val type: String? = null,
    val id: String? = null,
    val status: String? = null,
)

suspend fun fetchBotDiscoverStatus(botId: String): DiscoverRequestStatus? {
    val res = StoatHttp.get("/bots/$botId/discover".api())
    if (res.status.value == 404) return null
    val body = res.ensureSuccess("fetch discover status")
    return StoatJson.decodeFromString(DiscoverRequestStatus.serializer(), body)
}

suspend fun requestBotDiscover(botId: String) {
    StoatHttp.put("/bots/$botId/discover".api()).ensureSuccess("request discover")
}

suspend fun cancelBotDiscover(botId: String) {
    StoatHttp.delete("/bots/$botId/discover".api()).ensureSuccess("cancel discover")
}

// Karma (paridade web): Discover de servidor, análogo ao de bot.
suspend fun fetchServerDiscoverStatus(serverId: String): DiscoverRequestStatus? {
    val res = StoatHttp.get("/servers/$serverId/discover".api())
    if (res.status.value == 404) return null
    val body = res.ensureSuccess("fetch server discover status")
    return StoatJson.decodeFromString(DiscoverRequestStatus.serializer(), body)
}

suspend fun requestServerDiscover(serverId: String) {
    StoatHttp.put("/servers/$serverId/discover".api()).ensureSuccess("request server discover")
}

suspend fun cancelServerDiscover(serverId: String) {
    StoatHttp.delete("/servers/$serverId/discover".api()).ensureSuccess("cancel server discover")
}

// Karma (paridade web): renomear sessão.
suspend fun renameSession(sessionId: String, name: String) {
    StoatHttp.patch("/auth/session/$sessionId".api()) {
        contentType(ContentType.Application.Json)
        setBody("""{"name":${StoatJson.encodeToString(kotlinx.serialization.serializer<String>(), name)}}""")
    }.ensureSuccess("rename session")
}

// Karma (paridade web): avatar do bot.
suspend fun editBotAvatar(botId: String, avatarId: String) {
    StoatHttp.patch("/users/$botId".api()) {
        contentType(ContentType.Application.Json)
        setBody("""{"avatar":${StoatJson.encodeToString(kotlinx.serialization.serializer<String>(), avatarId)}}""")
    }.ensureSuccess("edit bot avatar")
}
