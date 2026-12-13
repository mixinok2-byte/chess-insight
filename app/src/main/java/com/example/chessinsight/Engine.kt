package com.example.chessinsight

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.net.URLEncoder

/** Оценка позиции: cp с точки зрения БЕЛЫХ, лучший ход UCI, оценка 2-й линии. */
class PosEval(val cpWhite: Int, val bestUci: String?, val secondCpWhite: Int?)

interface Evaluator {
    val name: String
    suspend fun eval(fen: String): PosEval?
    fun close()
}

object EngineProbe {
    fun binary(ctx: Context): File? {
        val f = File(ctx.applicationInfo.nativeLibraryDir, "libstockfish.so")
        return if (f.exists() && f.canExecute()) f else null
    }
}

/** Stockfish по протоколу UCI. Бинарник кладётся в jniLibs как libstockfish.so,
 *  нейросети .nnue — в assets (копируются в filesDir, оттуда движок их читает). */
class Stockfish(ctx: Context, private val depth: Int) : Evaluator {
    override val name = "Stockfish на устройстве (глубина $depth)"
    private val proc: Process
    private val out: BufferedWriter
    private val inp: BufferedReader

    init {
        val bin = EngineProbe.binary(ctx) ?: throw IllegalStateException("Stockfish не найден в APK")
        ctx.assets.list("")?.filter { it.endsWith(".nnue") }?.forEach { name ->
            val f = File(ctx.filesDir, name)
            if (!f.exists() || f.length() == 0L)
                ctx.assets.open(name).use { ins -> f.outputStream().use { ins.copyTo(it) } }
        }
        proc = ProcessBuilder(bin.absolutePath)
            .directory(ctx.filesDir)      // рабочая папка = там, где лежат .nnue
            .redirectErrorStream(true).start()
        out = proc.outputStream.bufferedWriter()
        inp = proc.inputStream.bufferedReader()
        send("uci"); readUntil("uciok", 20000)
        send("setoption name Threads value 1")
        send("setoption name Hash value 32")
        send("isready"); readUntil("readyok", 20000)
    }

    private fun send(cmd: String) { out.write(cmd); out.write("\n"); out.flush() }

    private fun readUntil(token: String, timeoutMs: Long) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val line = inp.readLine() ?: break
            if (line.startsWith(token)) return
        }
        throw RuntimeException("Stockfish не ответил ('$token')")
    }

    override suspend fun eval(fen: String): PosEval? {
        check(proc.isAlive) { "Stockfish остановлен" }
        return withContext(Dispatchers.IO) {
            try {
                send("position fen $fen")
                send("go depth $depth movetime 2500 multipv 2")
                val whiteSign = if (fen.split(" ")[1] == "w") 1 else -1
                var best: Pair<Int, String>? = null
                var second: Int? = null
                val deadline = System.currentTimeMillis() + 15000
                while (System.currentTimeMillis() < deadline) {
                    ensureActive()
                    val line = inp.readLine() ?: break
                    if (line.startsWith("bestmove")) break
                    if (!line.startsWith("info") || !line.contains(" pv ")) continue
                    val t = line.split(Regex("\\s+"))
                    val mi = t.indexOf("multipv")
                    val pvN = if (mi >= 0) t[mi + 1].toIntOrNull() ?: 1 else 1
                    val si = t.indexOf("score")
                    if (si < 0 || si + 2 >= t.size) continue
                    val raw = t[si + 2].toIntOrNull() ?: continue
                    // UCI-оценка — от стороны, чей ход; переводим в «за белых»
                    val score = when (t[si + 1]) {
                        "cp" -> raw
                        "mate" -> if (raw >= 0) 10000 - raw else -(10000 + raw)
                        else -> continue
                    } * whiteSign
                    val pi = t.indexOf("pv")
                    val uci = if (pi >= 0 && pi + 1 < t.size) t[pi + 1] else null
                    if (pvN == 1 && uci != null) best = score to uci
                    if (pvN == 2) second = score
                }
                best?.let { PosEval(it.first, it.second, second) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { null }
        }
    }

    override fun close() {
        try { send("quit") } catch (_: Exception) { }
        proc.destroy()
    }
}

/** Запасной режим: облачные оценки Lichess (cp/mate уже «за белых»).
 *  Медленно (лимиты API) и не все позиции есть в базе. */
class CloudEval : Evaluator {
    override val name = "Lichess Cloud Eval (онлайн)"
    override suspend fun eval(fen: String): PosEval? = withContext(Dispatchers.IO) {
        delay(650)
        val enc = URLEncoder.encode(fen, "UTF-8")
        var body: String? = null
        for (attempt in 0..1) {
            try {
                body = Api.get("https://lichess.org/api/cloud-eval?fen=$enc&multiPv=2")
                break
            } catch (e: Exception) {
                if (attempt == 0) delay(3000) else return@withContext null
            }
        }
        if (body == null) return@withContext null
        try {
            val pvs = JSONObject(body).getJSONArray("pvs")
            fun pv(i: Int): Pair<Int, String?>? {
                if (i >= pvs.length()) return null
                val o = pvs.getJSONObject(i)
                val score = if (o.has("cp")) o.getInt("cp")
                else { val m = o.getInt("mate"); if (m >= 0) 10000 - m else -(10000 + m) }
                return score to o.optString("moves").split(" ").firstOrNull()
            }
            val p1 = pv(0) ?: return@withContext null
            PosEval(p1.first, p1.second, pv(1)?.first)
        } catch (e: Exception) { null }
    }
    override fun close() { }
}
