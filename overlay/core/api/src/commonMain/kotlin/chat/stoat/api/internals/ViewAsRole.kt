package chat.stoat.api.internals

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import chat.stoat.core.model.schemas.Channel
import chat.stoat.core.model.schemas.ChannelType
import chat.stoat.core.model.schemas.PermissionDescription
import chat.stoat.core.model.schemas.Server

/**
 * Karma (paridade web): "ver como cargo" — simula as permissões de um
 * conjunto de cargos na UI, como no Stoat web. Só afeta o que a
 * interface mostra/permite neste aparelho; nenhuma requisição muda e o
 * servidor continua enxergando as permissões reais. O estado fica em
 * core/api para o cálculo central ([Roles.permissionFor]) consultar
 * sem depender da camada de UI.
 */
object ViewAsRole {
    /** Servidor sendo simulado, ou null quando desligado. */
    var serverId by mutableStateOf<String?>(null)
        private set

    /** Cargos simulados (vazio = só as permissões padrão/@everyone). */
    var roleIds by mutableStateOf<Set<String>>(emptySet())
        private set

    fun isActiveFor(serverId: String?): Boolean =
        serverId != null && this.serverId == serverId

    fun start(serverId: String, roleIds: Set<String>) {
        this.serverId = serverId
        this.roleIds = roleIds
    }

    fun stop() {
        serverId = null
        roleIds = emptySet()
    }

    private fun Long.apply(override: PermissionDescription?): Long =
        if (override == null) this else (this or override.a) and override.d.inv()

    /** Cargos simulados em ordem de prioridade (menor rank = maior). */
    private fun simulatedRoles(server: Server): List<Pair<String, chat.stoat.core.model.schemas.Role>> =
        server.roles.orEmpty()
            .filterKeys { it in roleIds }
            .toList()
            .sortedByDescending { (_, role) -> role.rank ?: Double.MAX_VALUE }

    /**
     * Permissões de servidor como se o membro tivesse só os cargos
     * simulados. Sem os atalhos de dono/privilegiado: é justamente isso
     * que a simulação precisa enxergar por baixo.
     */
    fun serverPermissions(server: Server): Long {
        var calculated = server.defaultPermissions ?: BitDefaults.Server
        simulatedRoles(server).forEach { (_, role) ->
            calculated = calculated.apply(role.permissions)
        }
        return calculated
    }

    /** Permissões de canal do servidor sob a simulação. */
    fun channelPermissions(channel: Channel, server: Server): Long {
        val roles = simulatedRoles(server)
        var calculated = (server.defaultPermissions ?: BitDefaults.Server)
            .apply(channel.defaultPermissions)
        roles.forEach { (_, role) -> calculated = calculated.apply(role.permissions) }
        roles.forEach { (roleId, _) ->
            calculated = calculated.apply(channel.rolePermissions?.get(roleId))
        }
        return calculated.takeIf { it.hasPermission(PermissionBit.ViewChannel) } ?: 0L
    }

    fun canViewChannel(channel: Channel, server: Server): Boolean =
        (channel.channelType != ChannelType.TextChannel &&
            channel.channelType != ChannelType.VoiceChannel) ||
            channelPermissions(channel, server).hasPermission(PermissionBit.ViewChannel)
}
