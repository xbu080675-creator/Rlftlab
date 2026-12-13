package com.riftlab.app.agent

import android.content.Context
import com.riftlab.app.RiftLabApplication
import com.riftlab.app.data.MatchDetailRepository
import com.riftlab.app.data.MatchDetailKey
import com.riftlab.app.data.MatchSessionStore
import com.riftlab.app.data.MatchTimelineStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

/**
 * Read-only esports data tools. The caller receives provider evidence, not arbitrary shell access.
 * A missing record is deliberately not replaced by a similarly named match or synthetic data.
 * No tool opens an Activity, requests accessibility, changes the selected match or reads credentials.
 */
object RiftEsportsTools {
    private fun tool(name: String, description: String, properties: Map<String, Any?>, required: List<String> = emptyList()): Map<String, Any?> =
        mapOf("name" to name, "description" to description, "inputSchema" to mapOf(
            "type" to "object", "properties" to properties, "required" to required, "additionalProperties" to false))
    private fun string(description: String) = mapOf("type" to "string", "description" to description, "maxLength" to 160)
    private val limit = mapOf("type" to "integer", "minimum" to 1, "maximum" to 50)
    val catalog = listOf(
        tool("esports_schedule", "主动同步并查询职业赛事；查询战队最近比赛时传 team、best_of、completed_only，不要限制 league，避免漏掉国际赛事。按完成时间从新到旧返回；syncing 时重试，不要用空时间线代替赛程。覆盖范围是当前赛程窗口，不保证全部历史。", mapOf("league" to string("联赛名称或 slug，可省略"), "team" to string("战队简称、名称或 ID，例如 BLG"), "best_of" to mapOf("type" to "integer", "enum" to listOf(1,3,5)), "completed_only" to mapOf("type" to "boolean"), "limit" to limit)),
        tool("esports_match_evidence", "主动从现有赛事数据源获取指定比赛赛后数据和 BP，无需打开比赛页面。使用 esports_schedule 返回的 match_id。syncing 时用相同 ID 重试；缺失数据不可推测。", mapOf("match_id" to string("稳定赛事 ID")), listOf("match_id")),
        tool("esports_timelines", "仅列出本机实际捕获并归档的小局时间线；全新安装为空是正常的。查询历史 BP 应使用 esports_match_evidence，而非此工具。", mapOf("limit" to limit)),
        tool("esports_timeline", "读取指定已归档小局的时间线事件。返回来源和证据等级，支持分页；不推测未记录的选手行为。", mapOf("game_id" to string("时间线返回的 game_id"), "offset" to mapOf("type" to "integer", "minimum" to 0, "maximum" to 600), "limit" to limit), listOf("game_id"))
    )
    fun handles(name: String) = catalog.any { it["name"] == name }

    private fun requiredId(args: Map<String, Any?>, key: String): String =
        (args[key] as? String)?.takeIf { it.isNotBlank() && it.length <= 160 } ?: error("invalid " + key)
    private fun integer(args: Map<String, Any?>, key: String, default: Int, range: IntRange): Int {
        if (key !in args) return default
        val n = args[key] as? Number ?: error("invalid " + key)
        val value = n.toDouble()
        require(value.isFinite() && value % 1.0 == 0.0 && value >= range.first && value <= range.last) { "invalid " + key }
        return value.toInt()
    }
    private fun result(status: String) = JSONObject().put("status", status).put("schema_version", 1)
    private fun array(values: Iterable<JSONObject>) = JSONArray().apply { values.forEach { put(it) } }
    private fun strings(values: List<String>) = JSONArray().apply { values.forEach { put(it) } }

    fun call(context: Context, name: String, args: Map<String, Any?>): String {
        require(handles(name)) { "unknown esports tool" }
        val allowed = when(name) {
            "esports_schedule" -> setOf("league", "team", "best_of", "completed_only", "limit")
            "esports_match_evidence" -> setOf("match_id")
            "esports_timelines" -> setOf("limit")
            else -> setOf("game_id", "offset", "limit")
        }
        require(args.keys.all { it in allowed }) { "unexpected esports arguments" }
        RiftLabApplication.initializeEngine(context)
        return when(name) {
            "esports_schedule" -> {
                val league = if ("league" in args) requiredId(args, "league") else null
                val team = if ("team" in args) requiredId(args, "team") else null
                val bestOf = if ("best_of" in args) integer(args, "best_of", 5, 1..5).also { require(it in listOf(1,3,5)) } else null
                val completedOnly = if ("completed_only" in args) args["completed_only"] as? Boolean ?: error("invalid completed_only") else false
                val n = integer(args, "limit", 20, 1..50)
                val state = runBlocking(Dispatchers.IO) {
                    withTimeoutOrNull(25_000L) {
                        MatchSessionStore.scheduleCenter.first { it.lastRefreshEpochMs > 0 }
                    } ?: MatchSessionStore.scheduleCenter.value
                }
                fun token(value: String) = value.uppercase().filter { it.isLetterOrDigit() }
                val matches = state.matches.filter { match ->
                    (league == null || match.league.equals(league, true) || match.leagueSlug.equals(league, true)) &&
                    (team == null || match.teams.any { t -> listOf(t.id, t.code, t.name, t.slug).any { token(it) == token(team) } }) &&
                    (bestOf == null || match.bestOf == bestOf) &&
                    (!completedOnly || com.riftlab.app.data.MatchSessionStore.schedulePhase(match) == com.riftlab.app.data.ScheduleMatchPhase.COMPLETED)
                }.let { rows ->
                    if (completedOnly || team != null) rows.sortedByDescending { runCatching { Instant.parse(it.startTimeIso) }.getOrDefault(Instant.MIN) } else rows
                }
                val status = when {
                    state.lastRefreshEpochMs <= 0 -> "syncing"
                    state.matches.isEmpty() -> "source_empty"
                    matches.isEmpty() -> "no_matches_in_window"
                    else -> "available"
                }
                result(status)
                    .put("updated_at_ms", state.lastRefreshEpochMs)
                    .put("provider_status", state.statusMessage)
                    .put("retryable", status == "syncing" || status == "source_empty")
                    .put("coverage", "recent schedule window, not exhaustive historical archive")
                    .put("total_matching", matches.size)
                    .put("source", "RiftLab schedule center")
                    .put("matches", array(matches.take(n).map { match ->
                        JSONObject().put("match_id", MatchDetailKey.from(match).stableId)
                            .put("league", match.league).put("stage", match.blockName)
                            .put("start_time", match.startTimeIso).put("state", match.state).put("best_of", match.bestOf)
                            .put("teams", array(match.teams.map { team ->
                                JSONObject().put("id", team.id).put("code", team.code).put("name", team.name)
                                    .put("game_wins", team.gameWins).put("outcome", team.outcome)
                            }))
                    }))
            }
            "esports_match_evidence" -> {
                val id = requiredId(args, "match_id")
                val match = MatchSessionStore.scheduleCenter.value.matches.firstOrNull { MatchDetailKey.from(it).stableId == id }
                val detail = if (match == null) null else runBlocking(Dispatchers.IO) { MatchDetailRepository.queryForAgent(match) }
                if (detail == null) {
                    result(if (match == null) "unknown_match_id" else "syncing").put("match_id", id)
                        .put("retryable", match != null)
                        .put("reason", if (match == null) "Query esports_schedule for a current stable ID." else "Provider retrieval is running; retry the same match_id.")
                } else {
                    val series = detail.series
                    result(if (series == null && detail.drafts.isEmpty()) "not_available" else "available")
                        .put("match_id", id).put("updated_at_ms", detail.updatedAtEpochMs)
                        .put("provider_status", detail.status)
                        .put("draft_coverage", detail.drafts.size)
                        .put("expected_games", detail.series?.games?.size ?: (match?.teams?.sumOf { it.gameWins } ?: 0))
                        .put("series", series?.let {
                            JSONObject().put("team_a", it.teamA).put("team_b", it.teamB)
                                .put("score_a", it.scoreA).put("score_b", it.scoreB).put("finished", it.seriesFinished)
                                .put("source", it.source).put("updated_at_ms", it.updatedAtEpochMs)
                                .put("games", array(it.games.map { game ->
                                    JSONObject().put("game", game.game).put("game_id", game.gameId)
                                        .put("blue", game.blue).put("red", game.red).put("seconds", game.elapsedSeconds)
                                        .put("blue_gold", game.blueGold).put("red_gold", game.redGold)
                                        .put("blue_kills", game.blueKills).put("red_kills", game.redKills)
                                        .put("source", game.source)
                                }))
                        } ?: JSONObject.NULL)
                        .put("drafts", array(detail.drafts.map { draft ->
                            JSONObject().put("game", draft.game).put("source", draft.source)
                                .put("blue_picks", strings(draft.bluePicks)).put("red_picks", strings(draft.redPicks))
                                .put("blue_bans", if (draft.blueBans.isEmpty()) JSONObject.NULL else strings(draft.blueBans))
                                .put("red_bans", if (draft.redBans.isEmpty()) JSONObject.NULL else strings(draft.redBans))
                        }))
                }
            }
            "esports_timelines" -> {
                val timelines = MatchTimelineStore.timelines.value.values.filter { it.completed }.sortedByDescending { it.updatedAtEpochMs }
                result(if (timelines.isEmpty()) "not_available" else "available")
                    .put("total", timelines.size)
                    .put("timelines", array(timelines.take(integer(args, "limit", 20, 1..50)).map {
                        JSONObject().put("game_id", it.gameId).put("game", it.game).put("blue", it.blue).put("red", it.red)
                            .put("seconds", it.durationSeconds).put("event_count", it.events.size).put("updated_at_ms", it.updatedAtEpochMs)
                    }))
            }
            else -> {
                val id = requiredId(args, "game_id")
                val timeline = MatchTimelineStore.timelines.value.values.firstOrNull { it.gameId == id && it.completed }
                if (timeline == null) result("not_available").put("game_id", id)
                else {
                    val offset = integer(args, "offset", 0, 0..600)
                    val page = timeline.events.drop(offset).take(integer(args, "limit", 30, 1..50))
                    result("available").put("game_id", id).put("blue", timeline.blue).put("red", timeline.red)
                        .put("updated_at_ms", timeline.updatedAtEpochMs).put("total", timeline.events.size)
                        .put("offset", offset).put("next_offset", if (offset + page.size < timeline.events.size) offset + page.size else JSONObject.NULL)
                        .put("events", array(page.map {
                            JSONObject().put("seconds", it.seconds).put("type", it.type.name).put("team", it.team)
                                .put("title", it.title.take(160)).put("detail", it.detail.take(400))
                                .put("evidence", it.evidence.name).put("source", it.source)
                        }))
                }
            }
        }.toString()
    }
}
