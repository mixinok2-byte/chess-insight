package com.example.chessinsight

import com.github.bhlangonijr.chesslib.Side
import java.util.Locale

enum class MoveClass(val label: String, val symbol: String, val color: Long) {
    BRILLIANT("Бриллиантовый ход", "!!", 0xFF26C6DA),
    GREAT("Сильный ход (единственный)", "!", 0xFF5C8DFF),
    BEST("Лучший ход", "★", 0xFF66BB6A),
    GOOD("Хороший ход", "✓", 0xFF9CCC65),
    INACCURACY("Неточность", "?!", 0xFFFFCA28),
    MISTAKE("Ошибка", "?", 0xFFFFA726),
    BLUNDER("Зевок", "??", 0xFFEF5350),
    MISS("Упущенная возможность", "⚑", 0xFFAB47BC),
    UNKNOWN("Нет оценки", "–", 0xFF9E9E9E)
}

/** Один полуход партии. */
data class Ply(
    val san: String, val uci: String, val mover: Side,
    val fenBefore: String, val fenAfter: String
)

data class GameRecord(
    val id: String, val source: String, val url: String, val dateMs: Long,
    val white: String, val black: String,
    val whiteRating: Int?, val blackRating: Int?,
    val userSide: Side, val result: String,
    val timeControl: String, val opening: String?,
    val plies: List<Ply>,
    // Готовый серверный анализ Lichess (если есть): оценка ПОСЛЕ каждого полухода,
    // в сантипешках с точки зрения белых; мат = ±(10000 - N)
    val serverEvals: List<Int>? = null,
    val serverBest: List<String?> = emptyList(),     // лучший ход UCI (для неточных ходов)
    val serverBestSan: List<String?> = emptyList()   // лучший ход SAN из вариации
)

data class MoveReview(
    val plyIndex: Int, val moveNumber: Int, val san: String, val uci: String,
    val cls: MoveClass, val lossCp: Int,
    val evalBefore: Int?, val evalAfter: Int?,   // с точки зрения белых
    val bestUci: String?, val bestSan: String?,
    val fenBefore: String, val fenAfter: String, val comment: String
)

data class Review(val game: GameRecord, val moves: List<MoveReview>, val engineUsed: String) {
    private val key = setOf(
        MoveClass.BRILLIANT, MoveClass.GREAT, MoveClass.BLUNDER,
        MoveClass.MISTAKE, MoveClass.MISS, MoveClass.INACCURACY
    )
    val notable get() = moves.filter { it.cls in key }
    fun count(c: MoveClass) = moves.count { it.cls == c }
}

fun fmtEval(e: Int?): String = when {
    e == null -> "—"
    e >= 9000 -> "+мат в ${10000 - e}"
    e <= -9000 -> "−мат в ${10000 + e}"
    else -> String.format(Locale.US, "%+.1f", e / 100.0)
}
