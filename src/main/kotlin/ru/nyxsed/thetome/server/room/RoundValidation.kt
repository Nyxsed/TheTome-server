package ru.nyxsed.thetome.server.room

import ru.nyxsed.thetome.server.protocol.ApiException
import ru.nyxsed.thetome.server.protocol.ErrorCode
import ru.nyxsed.thetome.server.protocol.RoundRequest
import ru.nyxsed.thetome.server.protocol.ScriptRequest
import ru.nyxsed.thetome.server.protocol.ShownRole

/**
 * Checks the shape of a round, not the game rules. Error messages never quote role data,
 * because error responses may end up in somebody's logs.
 */
object RoundValidation {
    private const val MAX_NAME_LENGTH = 64
    private const val MAX_ABILITY_LENGTH = 1000
    private const val MAX_SCRIPT_ROLES = 50
    private const val MAX_URL_LENGTH = 300

    private val ROUND_ID = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
    private val ICON_KEY = Regex("icon_[a-z0-9_]{1,64}")
    private val LOCALES = setOf("ru", "en")
    private val TEAMS = setOf("townsfolk", "outsider", "minion", "demon", "traveller")
    private val ALIGNMENTS = setOf(null, "good", "evil")

    // The web client puts it into a link, so only an https address may pass
    private val WIKI_URL = Regex("""https://[^\s"<>]+""")

    fun check(request: RoundRequest) {
        if (!ROUND_ID.matches(request.roundId)) badRequest("roundId must be a UUID")
        if (request.locale !in LOCALES) badRequest("locale must be one of $LOCALES")
        val ids = request.assignments.map { it.playerId }
        if (ids.size != ids.toSet().size) badRequest("A player is listed twice")
        request.assignments.forEach { checkRole(it.role) }
    }

    fun check(request: ScriptRequest) {
        if (request.locale !in LOCALES) badRequest("locale must be one of $LOCALES")
        if (!request.name.isTextUpTo(MAX_NAME_LENGTH)) badRequest("Invalid script name")
        checkWikiUrl(request.wikiUrl)
        request.translations.forEach { (locale, text) ->
            if (locale !in LOCALES) badRequest("translations: locale must be one of $LOCALES")
            if (!text.name.isTextUpTo(MAX_NAME_LENGTH)) badRequest("Invalid script name")
            checkWikiUrl(text.wikiUrl)
        }
        if (request.roles.size !in 1..MAX_SCRIPT_ROLES) badRequest("A script has 1..$MAX_SCRIPT_ROLES roles")
        request.roles.forEach { checkRole(it) }
    }

    private fun checkRole(role: ShownRole) {
        // The key becomes a file name in the web client, hence the strict pattern
        if (!ICON_KEY.matches(role.key)) invalidRole("key")
        if (!role.name.isTextUpTo(MAX_NAME_LENGTH)) invalidRole("name")
        if (!role.ability.isTextUpTo(MAX_ABILITY_LENGTH)) invalidRole("ability")
        if (role.team !in TEAMS) invalidRole("team")
        if (role.alignment !in ALIGNMENTS) invalidRole("alignment")
        role.translations.forEach { (locale, text) ->
            if (locale !in LOCALES) invalidRole("translations")
            if (!text.name.isTextUpTo(MAX_NAME_LENGTH)) invalidRole("name")
            if (!text.ability.isTextUpTo(MAX_ABILITY_LENGTH)) invalidRole("ability")
        }
    }

    private fun checkWikiUrl(url: String?) {
        if (url != null && (url.length > MAX_URL_LENGTH || !WIKI_URL.matches(url))) {
            badRequest("wikiUrl must be an https address")
        }
    }

    private fun String.isTextUpTo(max: Int) = isNotBlank() && codePointCount(0, length) <= max

    private fun badRequest(message: String): Nothing = throw ApiException(ErrorCode.BAD_REQUEST, message)

    private fun invalidRole(field: String): Nothing =
        throw ApiException(ErrorCode.INVALID_ROLE, "Invalid role $field")
}
