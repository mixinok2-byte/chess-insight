package com.example.chessinsight

import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.PieceType
import com.github.bhlangonijr.chesslib.Side
import com.github.bhlangonijr.chesslib.move.Move
import com.github.bhlangonijr.chesslib.move.MoveList
import java.util.Locale

object Analyzer {
    private const val BLUNDER_CP = 300
    private const val MISTAKE_CP = 100
    private const val INACC_CP = 50
    private const val CLAMP_CP = 1200   // не «зеваем» в уже выигранных позициях

    private fun clamp(x: Int) = x.coerceIn(-CLAMP_CP, CLAMP_CP)
    private fun sign(s: Side) = if (s == Side.WHITE) 1 else -1
    private fun pv(t: PieceType?) = when (t) {
        PieceType.PAWN -> 100; PieceType.KNIGHT -> 320; PieceType.BISHOP -> 330
        PieceType.ROOK -> 500; PieceType.QUEEN -> 900; else -> 0
    }

    suspend fun analyze(game: GameRecord, ev: Evaluator?, onProgress: (Int, Int) -> Unit): Review {
        val plies = game.plies
        val n = plies.size
        val fens = plies.map { it.fenBefore } + plies.last().fenAfter
        val evals = arrayOfNulls<Int>(n + 1)   // оценка каждой позиции, «за белых»
        val best = arrayOfNulls<String>(n + 1)
        val second = arrayOfNulls<Int>(n + 1)
        val used: String

        if (game.serverEvals != null) {
            used = "серверный анализ Lichess (Stockfish)"
            evals[0] = 20
            for (i in 0 until n) evals[i + 1] = game.serverEvals.getOrNull(i)
        } else {
            used = ev?.name ?: "движок недоступен"
            for (i in 0..n) {
                val r = ev?.eval(fens[i])
                evals[i] = r?.cpWhite; best[i] = r?.bestUci; second[i] = r?.secondCpWhite
                onProgress(i + 1, n + 1)
            }
        }
        // матующий ход всегда хорош, независимо от знака mate в данных
        if (plies.last().san.endsWith("#")) evals[n] = sign(plies.last().mover) * 10000

        val loss = IntArray(n) { -1 }
        for (i in 0 until n) {
            val e0 = evals[i] ?: continue
            val e1 = evals[i + 1] ?: continue
            loss[i] = maxOf(0, sign(plies[i].mover) * (clamp(e0) - clamp(e1)))
        }

        val moves = mutableListOf<MoveReview>()
        for (i in 0 until n) {
            val p = plies[i]
            if (p.mover != game.userSide) continue
            val e0 = evals[i]; val e1 = evals[i + 1]; val l = loss[i]
            val bestUci = best[i] ?: game.serverBest.getOrNull(i)
            val bestSan = bestUci?.let { sanOf(p.fenBefore, it) } ?: game.serverBestSan.getOrNull(i)
            val cls: MoveClass; val comment: String
            if (e0 == null || e1 == null || l < 0) {
                cls = MoveClass.UNKNOWN
                comment = "Нет оценки для этой позиции (движок недоступен или позиции нет в облачной базе)."
            } else {
                val s = sign(p.mover)
                val before = s * e0; val after = s * e1
                val gap = second[i]?.let { maxOf(0, s * (e0 - it)) } ?: 0
                val isBest = best[i] == p.uci
                val oppBlunder = i > 0 && loss[i - 1] >= 250
                val missedWin = (before >= 200 && after < 100) || (before >= 9000 && after < 9000)
                cls = when {
                    l >= BLUNDER_CP -> MoveClass.BLUNDER
                    l >= MISTAKE_CP && (missedWin || oppBlunder) -> MoveClass.MISS
                    l >= MISTAKE_CP -> MoveClass.MISTAKE
                    l >= INACC_CP -> MoveClass.INACCURACY
                    l <= 30 && i >= 8 && before < 9000 && after >= -60 &&
                        isSacrifice(plies, i) -> MoveClass.BRILLIANT
                    isBest && gap >= 120 -> MoveClass.GREAT
                    l <= 20 -> MoveClass.BEST
                    else -> MoveClass.GOOD
                }
                val lossStr = String.format(Locale.US, "%.1f", l / 100.0)
                comment = when (cls) {
                    MoveClass.BRILLIANT -> "Жертва материала, полностью одобренная движком. Красиво!"
                    MoveClass.GREAT -> "Единственный ход, удерживающий позицию: альтернативы заметно хуже."
                    MoveClass.BEST -> "Совпадает с выбором движка."
                    MoveClass.GOOD -> "Разумный ход — оценка почти не изменилась."
                    MoveClass.INACCURACY -> "Неточность: потеряно ≈ $lossStr пешки."
                    MoveClass.MISTAKE -> "Ошибка: потеряно ≈ $lossStr пешки."
                    MoveClass.BLUNDER -> "Зевок: потеряно ≈ $lossStr пешки."
                    MoveClass.MISS -> if (oppBlunder)
                        "Соперник только что зевнул — но вы не воспользовались шансом (потеряно ≈ $lossStr)."
                        else "Решающий перевес (или мат) был в руках — и упущен (потеряно ≈ $lossStr)."
                    MoveClass.UNKNOWN -> ""
                } + if (cls in listOf(MoveClass.INACCURACY, MoveClass.MISTAKE, MoveClass.BLUNDER, MoveClass.MISS)
                        && bestSan != null) " Лучше: $bestSan." else ""
            }
            moves += MoveReview(i, i / 2 + 1, p.san, p.uci, cls, maxOf(0, l),
                e0, e1, bestUci, bestSan, p.fenBefore, p.fenAfter, comment)
        }
        return Review(game, moves, used)
    }

    /** Эвристика жертвы: фигура отдана (не размен), её можно забрать,
     *  и это не компенсируется немедленным отыгрышем равного материала. */
    private fun isSacrifice(plies: List<Ply>, i: Int): Boolean {
        return try {
            val b = Board()
            var captured = 0
            val last = Move(plies[i].uci, plies[i].mover)
            for (k in 0..i) {
                val m = Move(plies[k].uci, plies[k].mover)
                if (k == i) {
                    captured = pv(b.getPiece(m.to).pieceType)
                    if (captured == 0 && b.getPiece(m.from).pieceType == PieceType.PAWN &&
                        m.from.toString()[0] != m.to.toString()[0]) captured = 100 // взятие на проходе
                }
                if (!b.doMove(m)) return false
            }
            val v = pv(b.getPiece(last.to).pieceType)
            if (v < 300 || v - captured < 200) false   // жертвуем минимум фигуру (не пешку и не размен)
            else {
                val caps = b.legalMoves().filter { it.to == last.to }
                caps.isNotEmpty() && caps.any { cap ->
                    val attacker = pv(b.getPiece(cap.from).pieceType)
                    val b2 = b.clone()
                    b2.doMove(cap)
                    val defended = b2.legalMoves().any { it.to == last.to }
                    !defended || attacker < v
                }
            }
        } catch (e: Exception) {
            false
        }
    }

    /** UCI -> SAN в контексте позиции (для подсказки «Лучше: …»). */
    fun sanOf(fen: String, uci: String): String {
        return try {
            val b = Board()
            b.loadFromFen(fen)
            val m = Move(uci, b.sideToMove)
            val ml = MoveList(fen)
            ml.add(m)
            ml.toSanArray()[0]
        } catch (e: Exception) {
            uci
        }
    }
}
