package com.riftlab.app.agent

import android.content.Context
import com.riftlab.app.RiftLabApplication
import com.riftlab.app.data.MatchDetailRepository
import com.riftlab.app.data.MatchDetailKey
import com.riftlab.app.data.MatchSessionStore
import com.riftlab.app.data.MatchTimelineStore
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
        tool("esports_schedule", "查询 RiftLab 已同步的职业赛事赛程。返回比赛稳定 ID、时间、队伍和比分；未同步时返回缺失状态。", mapOf("league" to string("联赛名称，可省略"), "limit" to limit)),
        tool("esports_match_evidence", "读取指定比赛已同步的赛后数据和 BP。只能使用赛事赛程返回的 match_id；没有证据时明确返回缺失，不推测。", mapOf("match_id" to string("稳定赛事 ID")), listOf("match_id")),
        tool("esports_timelines", "列出本机已归档的职业比赛时间线及 game_id，用于赛后复盘。", mapOf("limit" to limit)),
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
            "esports_schedule" -> setOf("league", "limit")
            "esports_match_evidence" -> setOf("match_id")
            "esports_timelines" -> setOf("limit")
            else -> setOf("game_id", "offset", "limit")
        }
        require(args.keys.all { it in allowed }) { "unexpected esports arguments" }
        RiftLabApplication.initializeEngine(context)
        return when(name) {
            "esports_schedule" -> {
                val state = MatchSessionStore.scheduleCenter.value
                val league = if ("league" in args) requiredId(args, "league") else null
                val matches = state.matches.filter { league == null || it.league.equals(league, true) }
                val n = integer(args, "limit", 20, 1..50)
                result(if (state.lastRefreshEpochMs <= 0) "not_synced" else if (matches.isEmpty()) "no_matches" else "available")
                    .put("updated_at_ms", state.lastRefreshEpochMs)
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
                val detail = MatchDetailRepository.state.value
                if (detail.key?.stableId != id || detail.loading) {
                    result("not_available").put("match_id", id)
                        .put("reason", "No matching loaded detail; this tool does not change the viewing target.")
                } else {
                    val series = detail.series
                    result(if (series == null && detail.drafts.isEmpty()) "not_available" else "available")
                        .put("match_id", id).put("updated_at_ms", detail.updatedAtEpochMs)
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
