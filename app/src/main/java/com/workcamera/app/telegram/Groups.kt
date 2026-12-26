package com.workcamera.app.telegram

import com.workcamera.app.settings.SecretStore
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap

data class Group(
    val id: Long,
    val title: String,

    /** У группы есть публичный адрес: её может найти и прочитать кто угодно. */
    val open: Boolean,
    val members: Int,

    /** Группу создал сам пользователь. */
    val mine: Boolean,
)

/** Группы аккаунта: список, создание закрытой группы, проверка выбранной. */
class Groups(private val td: TdClient, private val secrets: SecretStore) {

    private val chats = ConcurrentHashMap<Long, JsonObject>()
    private val titles = ConcurrentHashMap<Long, String>()
    private val supergroups = ConcurrentHashMap<Long, JsonObject>()
    private val basicGroups = ConcurrentHashMap<Long, JsonObject>()

    init {
        td.on("updateNewChat") { update -> update.obj("chat")?.let { chats[it.long("id")] = it } }
        td.on("updateChatTitle") { titles[it.long("chat_id")] = it.string("title") }
        td.on("updateSupergroup") { update -> update.obj("supergroup")?.let { supergroups[it.long("id")] = it } }
        td.on("updateBasicGroup") { update -> update.obj("basic_group")?.let { basicGroups[it.long("id")] = it } }
    }

    /** Группы, куда пользователь может отправлять. Свои — первыми. */
    suspend fun list(): List<Group> {
        loadChats()
        return chats.values.filter(::canPost).mapNotNull(::describe)
            .sortedWith(compareByDescending(Group::mine).thenBy { it.title.lowercase() })
    }

    /** Создаёт группу без публичного адреса, в которой есть только сам пользователь. */
    suspend fun create(title: String): Group {
        val chat = td.call("createNewSupergroupChat") { put("title", title) }
        val group = Group(chat.long("id"), chat.string("title"), open = false, members = 1, mine = true)
        choose(group)
        return group
    }

    suspend fun choose(group: Group) {
        secrets.update { it.copy(chatId = group.id, chatTitle = group.title) }
    }

    /** Свежие сведения о выбранной группе. Null — её больше нет или пользователь из неё вышел. */
    suspend fun chosen(): Group? {
        val id = resolve() ?: return null
        val chat = find(id) ?: return null
        val type = chat.obj("type") ?: return null
        if (type.type == "chatTypeSupergroup") {
            val key = type.long("supergroup_id")
            supergroups[key] = td.call("getSupergroup") { put("supergroup_id", key) }
        }
        return describe(chat)?.takeIf { canPost(chat) }
    }

    /**
     * Номер чата, готового принять снимки. Обычная группа может превратиться в «супергруппу» —
     * тогда у неё меняется номер, и мы следуем за ней.
     */
    suspend fun resolve(): Long? {
        val id = secrets.current().chatId ?: return null
        val chat = find(id) ?: run {
            loadChats()
            find(id)
        } ?: return null
        val type = chat.obj("type")
        if (type?.type != "chatTypeBasicGroup") return id
        val group = td.call("getBasicGroup") { put("basic_group_id", type.long("basic_group_id")) }
        val successor = group.long("upgraded_to_supergroup_id")
        if (successor == 0L) return id
        val moved = td.call("createSupergroupChat") { put("supergroup_id", successor) }.long("id")
        secrets.update { it.copy(chatId = moved) }
        return moved
    }

    private suspend fun find(id: Long): JsonObject? = try {
        td.call("getChat") { put("chat_id", id) }.also { chats[id] = it }
    } catch (_: TdError) {
        null
    }

    private suspend fun loadChats() {
        try {
            repeat(MAX_PAGES) { td.call("loadChats") { put("limit", 100) } }
        } catch (_: TdError) {
            // Так TDLib сообщает, что чаты кончились.
        }
    }

    private fun describe(chat: JsonObject): Group? {
        val info = info(chat) ?: return null
        val id = chat.long("id")
        return Group(
            id = id,
            title = titles[id] ?: chat.string("title"),
            open = (info.obj("usernames")?.get("active_usernames") as? JsonArray).orEmpty().isNotEmpty() ||
                info.bool("has_location"),
            members = info.long("member_count").toInt(),
            mine = info.obj("status")?.type == "chatMemberStatusCreator",
        )
    }

    private fun canPost(chat: JsonObject): Boolean {
        val info = info(chat) ?: return false
        val status = info.obj("status") ?: return false
        if (info.type == "basicGroup" && !info.bool("is_active")) return false
        return when (status.type) {
            "chatMemberStatusCreator" -> true
            "chatMemberStatusAdministrator" ->
                !info.bool("is_channel") || status.obj("rights")?.bool("can_post_messages") == true
            "chatMemberStatusMember" ->
                !info.bool("is_channel") && chat.obj("permissions")?.bool("can_send_photos") == true
            else -> false
        }
    }

    private fun info(chat: JsonObject): JsonObject? {
        val type = chat.obj("type") ?: return null
        return when (type.type) {
            "chatTypeSupergroup" -> supergroups[type.long("supergroup_id")]
            "chatTypeBasicGroup" -> basicGroups[type.long("basic_group_id")]
            else -> null
        }
    }

    private companion object {
        const val MAX_PAGES = 10
    }
}
