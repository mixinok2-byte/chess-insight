package com.example.chessinsight

import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.Side
import com.github.bhlangonijr.chesslib.move.MoveList
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object Api {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    private const val UA = "ChessInsight/1.0 (personal game review app)"

    /** GET; null при 404, исключение при прочих ошибках. */
    fun get(url: String, accept: String = "application/json"): String? {
        val req = Request.Builder().url(url)
            .header("User-Agent", UA).header("Accept", accept).build()
        http.newCall(req).execute().use { r ->
            if (r.code == 404) return null
            if (!r.isSuccessful) throw RuntimeException("HTTP ${r.code}")
            return r.body?.string()
        }
    }

    fun lichessUser(name: String): Boolean = get("https://lichess.org/api/user/$name") != null
    fun chessComUser(name: String): Boolean =
        get("https://api.chess.com/pub/player/${name.lowercase()}") != null

    // ---------------- Lichess ----------------
    fun lichessGames(user: String, max: Int): List<GameRecord> {
        val body = get(
            "https://lichess.org/api/games/user/$user?max=$max&moves=true&evals=true" +
                "&opening=true&perfType=bullet,blitz,rapid,classical",
            accept = "application/x-ndjson"
        ) ?: return emptyList()
        val out = mutableListOf<GameRecord>()
        for (line in body.lineSequence()) {
            if (line.isBlank()) continue
            try {
                val g = JSONObject(line)
                if (g.optString("variant") != "standard") continue
                if (g.optString("status") == "aborted") continue
                val plies = replay(g.optString("moves")) ?: continue
                if (plies.size < 4) continue
                val players = g.getJSONObject("players")
                val w = players.getJSONObject("white"); val b = players.getJSONObject("black")
                val wName = playerName(w); val bName = playerName(b)
                val side = if (wName.equals(user, true)) Side.WHITE else Side.BLACK
                val result = when (g.optString("winner")) {
                    "white" -> "1-0"; "black" -> "0-1"; else -> "½–½"
                }
                val clock = g.optJSONObject("clock")
                val tc = if (clock != null)
                    "${clock.optInt("initial") / 60}+${clock.optInt("increment")}"
                else g.optString("speed")

                var evals: MutableList<Int>? = null
                var best: MutableList<String?>? = null
                var bestSan: MutableList<String?>? = null
                val an = g.optJSONArray("analysis")
                if (an != null && an.length() >= plies.size) {
                    evals = ArrayList(); best = ArrayList(); bestSan = ArrayList()
                    for (k in 0 until plies.size) {
                        val o = an.getJSONObject(k)
                        evals.add(
                            if (o.has("eval")) o.getInt("eval")
                            else { val m = o.getInt("mate"); if (m >= 0) 10000 - m else -(10000 + m) }
                        )
                        best.add(o.optString("best").takeIf { it.isNotBlank() })
                        bestSan.add(firstSanToken(o.optString("variation")))
                    }
                }
                val id = g.getString("id")
                out += GameRecord(
                    id = "li-$id", source = "lichess", url = "https://lichess.org/$id",
                    dateMs = g.optLong("lastMoveAt", g.optLong("createdAt")),
                    white = wName, black = bName,
                    whiteRating = w.optInt("rating").takeIf { it > 0 },
                    blackRating = b.optInt("rating").takeIf { it > 0 },
                    userSide = side, result = result, timeControl = tc,
                    opening = g.optJSONObject("opening")?.optString("name"),
                    plies = plies, serverEvals = evals,
                    serverBest = best ?: emptyList(), serverBestSan = bestSan ?: emptyList()
                )
            } catch (_: Exception) { /* пропускаем битую партию */ }
        }
        return out
    }

    private fun playerName(o: JSONObject): String =
        o.optJSONObject("user")?.optString("name")?.takeIf { it.isNotBlank() }
            ?: if (o.has("aiLevel")) "Stockfish AI" else "Аноним"

    private fun firstSanToken(variation: String): String? =
        variation.split(Regex("\\s+")).firstOrNull { t ->
            t.isNotBlank() && !t.matches(Regex("\\d+\\.*")) &&
                t !in setOf("1-0", "0-1", "1/2-1/2", "*")
        }

    // ---------------- Chess.com ----------------
    fun chessComGames(user: String, max: Int): List<GameRecord> {
        val arch = get("https://api.chess.com/pub/player/${user.lowercase()}/games/archives")
            ?: return emptyList()
        val urls = JSONObject(arch).getJSONArray("archives")
        if (urls.length() == 0) return emptyList()
        val out = mutableListOf<GameRecord>()
        // запросы строго последовательные — требование chess.com PubAPI
        for (i in urls.length() - 1 downTo maxOf(0, urls.length() - 2)) {
            val month = get(urls.getString(i)) ?: continue
            val games = JSONObject(month).getJSONArray("games")
            for (j in games.length() - 1 downTo 0) {
                if (out.size >= max) break
                try {
                    val g = games.getJSONObject(j)
                    if (g.optString("rules") != "chess") continue
                    val tcClass = g.optString("time_class")
                    if (tcClass !in setOf("bullet", "blitz", "rapid")) continue
                    val pgn = g.optString("pgn")
                    if (!pgn.contains("1.")) continue
                    val plies = replay(pgnToSan(pgn)) ?: continue
                    if (plies.size < 4) continue
                    val w = g.getJSONObject("white"); val b = g.getJSONObject("black")
                    val wName = w.getString("username"); val bName = b.getString("username")
                    val side = if (wName.equals(user, true)) Side.WHITE else Side.BLACK
                    val result = when {
                        w.optString("result") == "win" -> "1-0"
                        b.optString("result") == "win" -> "0-1"
                        else -> "½–½"
                    }
                    val eco = Regex("""\[ECO "([^"]+)"]""").find(pgn)?.groupValues?.get(1)
                    out += GameRecord(
                        id = "cc-" + g.optString("url"), source = "chess.com",
                        url = g.optString("url"), dateMs = g.optLong("end_time") * 1000,
                        white = wName, black = bName,
                        whiteRating = w.optInt("rating").takeIf { it > 0 },
                        blackRating = b.optInt("rating").takeIf { it > 0 },
                        userSide = side, result = result,
                        timeControl = g.optString("time_control"),
                        opening = eco, plies = plies
                    )
                } catch (_: Exception) { }
            }
            if (out.size >= max) break
        }
        return out
    }

    /** PGN -> чистый SAN-текст (без заголовков, комментариев, номеров, результатов). */
    fun pgnToSan(pgn: String): String = pgn
        .replace(Regex("(?m)^\\s*\\[[^\\]]*\\]\\s*$"), " ")
        .replace(Regex("\\{[^}]*\\}"), " ")
        .replace(Regex("\\$\\d+"), " ")
        .replace(Regex("\\d+\\.{1,3}"), " ")
        .replace(Regex("(1-0|0-1|1/2-1/2|\\*)"), " ")
        .replace(Regex("\\s+"), " ").trim()

    /** Проигрываем SAN-текст на доске, получаем FEN до/после каждого полухода. */
    fun replay(sanText: String): List<Ply>? {
        if (sanText.isBlank()) return null
        return try {
            val ml = MoveList()
            ml.loadFromSan(sanText)
            if (ml.isEmpty()) return null
            val sans = ml.toSanArray()
            val board = Board()
            val plies = mutableListOf<Ply>()
            for ((i, m) in ml.withIndex()) {
                val before = board.fen
                val mover = board.sideToMove
                if (!board.doMove(m)) return null
                plies += Ply(sans[i], m.toString(), mover, before, board.fen)
            }
            plies
        } catch (e: Exception) { null }
    }
}
