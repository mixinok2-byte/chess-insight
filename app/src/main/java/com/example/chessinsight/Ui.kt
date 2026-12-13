package com.example.chessinsight

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawText
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.github.bhlangonijr.chesslib.Side
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot

@Composable
fun App(vm: Vm) {
    BackHandler(enabled = vm.screen != Screen.Accounts) { vm.back() }
    MaterialTheme(colorScheme = darkColorScheme()) {
        Surface(modifier = Modifier.fillMaxSize()) {
            when (vm.screen) {
                Screen.Accounts -> AccountsScreen(vm)
                Screen.Games -> GamesScreen(vm)
                Screen.Review -> ReviewScreen(vm)
                Screen.Position -> PositionScreen(vm)
                else -> { }
            }
        }
    }
}

@Composable
fun AccountsScreen(vm: Vm) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Chess Insight ♞", style = MaterialTheme.typography.headlineMedium)
        Text(
            "Привяжите аккаунты по нику — пароли не нужны, партии берутся из открытых API. " +
                "Приложение разберёт последние игры и покажет бриллиантовые и сильные ходы, " +
                "зевки, ошибки и упущенные возможности.",
            style = MaterialTheme.typography.bodyMedium
        )
        OutlinedTextField(vm.lichess, { vm.lichess = it },
            label = { Text("Ник на Lichess") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(vm.chesscom, { vm.chesscom = it },
            label = { Text("Ник на Chess.com") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Text("Глубина анализа Stockfish:", style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(12, 14, 16).forEach { d ->
                FilterChip(selected = vm.depth == d, onClick = { vm.depth = d }, label = { Text("$d") })
            }
        }
        Text(
            if (vm.engineAvailable) "Движок: Stockfish на устройстве ✓"
            else "Движок не найден в APK — будет онлайн-оценка Lichess (медленнее, не все позиции).",
            color = if (vm.engineAvailable) Color(0xFF81C784) else Color(0xFFFFB74D),
            style = MaterialTheme.typography.bodySmall
        )
        Button(onClick = { vm.saveAccounts() }, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) {
            Text("Проверить и сохранить")
        }
        Button(
            onClick = { vm.loadGames() },
            enabled = !vm.busy && (vm.lichess.isNotBlank() || vm.chesscom.isNotBlank()),
            modifier = Modifier.fillMaxWidth()
        ) { Text("Загрузить последние партии") }
        if (vm.busy) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
        if (vm.status.isNotBlank()) Text(vm.status, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun GamesScreen(vm: Vm) {
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { vm.back() }) { Text("←") }
            Text("Последние партии", style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.loadGames() }, enabled = !vm.busy) { Text("Обновить") }
        }
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(vm.games.size) { i ->
                val g = vm.games[i]
                Card(Modifier.fillMaxWidth().clickable { vm.openGame(g) }) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            "${g.white}${g.whiteRating?.let { " ($it)" } ?: ""} — " +
                                "${g.black}${g.blackRating?.let { " ($it)" } ?: ""}",
                            style = MaterialTheme.typography.titleMedium
                        )
                        val won = (g.result == "1-0" && g.userSide == Side.WHITE) ||
                            (g.result == "0-1" && g.userSide == Side.BLACK)
                        val lost = (g.result == "0-1" && g.userSide == Side.WHITE) ||
                            (g.result == "1-0" && g.userSide == Side.BLACK)
                        Text(
                            "${g.result} • ${g.timeControl} • " +
                                SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(g.dateMs)),
                            color = when { won -> Color(0xFF81C784); lost -> Color(0xFFE57373); else -> Color.Gray },
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(g.source + (g.opening?.let { " • $it" } ?: ""),
                            style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                        if (g.serverEvals != null) Text("есть серверный анализ ⚡",
                            style = MaterialTheme.typography.bodySmall, color = Color(0xFF4FC3F7))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReviewScreen(vm: Vm) {
    val g = vm.currentGame ?: return
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { vm.back() }) { Text("←") }
            Text("${g.white} — ${g.black}", style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f))
        }
        Text("${g.result} • ${g.timeControl} • ${g.source}",
            style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        val r = vm.review
        if (r == null) {
            Spacer(Modifier.height(16.dp))
            Text(vm.progressText)
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(progress = { vm.progress }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Text("Остановить — кнопка «Назад».", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        } else {
            Text("Анализ: ${r.engineUsed}", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(MoveClass.BRILLIANT, MoveClass.GREAT, MoveClass.BEST, MoveClass.INACCURACY,
                    MoveClass.MISTAKE, MoveClass.BLUNDER, MoveClass.MISS).forEach { c ->
                    val cnt = r.count(c)
                    Surface(shape = CircleShape, color = Color(c.color).copy(alpha = if (cnt > 0) 0.9f else 0.25f)) {
                        Text("${c.symbol} $cnt", Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }
            }
            var onlyNotable by remember { mutableStateOf(true) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilterChip(onlyNotable, { onlyNotable = true }, label = { Text("Ключевые") })
                Spacer(Modifier.width(8.dp))
                FilterChip(!onlyNotable, { onlyNotable = false }, label = { Text("Все ходы") })
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(g.url)))
                }) { Text("В браузер") }
            }
            val list = if (onlyNotable) r.notable else r.moves
            if (list.isEmpty()) Text("Ключевых моментов не найдено — отличная игра!",
                Modifier.padding(8.dp))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(list.size) { idx ->
                    val m = list[idx]
                    Card(Modifier.fillMaxWidth().clickable { vm.openPosition(list, idx) }) {
                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(34.dp).background(Color(m.cls.color), CircleShape),
                                contentAlignment = Alignment.Center) {
                                Text(m.cls.symbol, color = Color.Black, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.width(10.dp))
                            Column {
                                val dots = if (g.userSide == Side.BLACK) "..." else "."
                                Text("${m.moveNumber}$dots ${m.san} — ${m.cls.label}",
                                    style = MaterialTheme.typography.titleSmall)
                                Text("оценка ${fmtEval(m.evalBefore)} → ${fmtEval(m.evalAfter)}" +
                                    (m.bestSan?.let { " • лучше: $it" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PositionScreen(vm: Vm) {
    val list = vm.positionList
    if (list.isEmpty()) return
    val idx = vm.positionIndex.coerceIn(0, list.size - 1)
    val m = list[idx]
    val g = vm.review?.game ?: vm.currentGame ?: return
    var showAfter by remember(idx) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { vm.back() }) { Text("←") }
            Text("Ход ${m.moveNumber}. ${m.san}", style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f))
            Surface(shape = CircleShape, color = Color(m.cls.color)) {
                Text(m.cls.symbol, Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    color = Color.Black, fontWeight = FontWeight.Bold)
            }
        }
        Text(m.cls.label, color = Color(m.cls.color), style = MaterialTheme.typography.titleMedium)
        Board(
            fen = if (showAfter) m.fenAfter else m.fenBefore,
            flip = g.userSide == Side.BLACK,
            playedUci = if (showAfter) null else m.uci,
            bestUci = if (showAfter) null else m.bestUci,
            modifier = Modifier.fillMaxWidth()
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilterChip(showAfter, { showAfter = !showAfter },
                label = { Text(if (showAfter) "Позиция после хода" else "Позиция до хода") })
            Spacer(Modifier.weight(1f))
            Text("вы играли ${if (g.userSide == Side.WHITE) "белыми" else "чёрными"}",
                style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        }
        Text("Оценка (за белых): ${fmtEval(m.evalBefore)} → ${fmtEval(m.evalAfter)}",
            style = MaterialTheme.typography.titleMedium)
        Text(m.comment, style = MaterialTheme.typography.bodyMedium)
        if (m.bestSan != null && m.bestUci != m.uci)
            Text("Лучший ход: ${m.bestSan}", color = Color(0xFF81C784),
                style = MaterialTheme.typography.titleMedium)
        Text("Стрелки: зелёная — лучший ход движка; красная — ваш ход (если отличается); " +
            "синяя — ваш ход, когда лучший ход неизвестен.",
            style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { vm.positionIndex = idx - 1 }, enabled = idx > 0,
                modifier = Modifier.weight(1f)) { Text("← Пред.") }
            Text("${idx + 1}/${list.size}")
            Button(onClick = { vm.positionIndex = idx + 1 }, enabled = idx < list.size - 1,
                modifier = Modifier.weight(1f)) { Text("След. →") }
        }
    }
}

/** Доска на Canvas: фигуры — шахматные глифы, стрелки ходов поверх. */
@Composable
fun Board(fen: String, flip: Boolean, playedUci: String?, bestUci: String?, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val light = Color(0xFFF0D9B5); val dark = Color(0xFFB58863)
    Canvas(modifier.aspectRatio(1f)) {
        val cell = size.width / 8f
        fun center(sq: String): Offset {
            val f = sq[0] - 'a'; val r = sq[1] - '1'
            val x = if (flip) 7 - f else f
            val y = if (flip) r else 7 - r
            return Offset((x + 0.5f) * cell, (y + 0.5f) * cell)
        }
        for (y in 0..7) for (x in 0..7)
            drawRect(if ((x + y) % 2 == 0) light else dark,
                Offset(x * cell, y * cell), Size(cell, cell))
        val glyphs = mapOf('p' to "♟", 'n' to "♞", 'b' to "♝", 'r' to "♜", 'q' to "♛", 'k' to "♚")
        val rows = fen.substringBefore(' ').split("/")
        val fs = (cell * 0.78f).toSp()
        for (ry in 0..7) {
            var fx = 0
            for (ch in rows[ry]) {
                if (ch.isDigit()) { fx += ch - '0'; continue }
                val x = if (flip) 7 - fx else fx
                val y = if (flip) 7 - ry else ry
                val isWhite = ch.isUpperCase()
                val glyph = glyphs[ch.lowercaseChar()] ?: "?"
                val c = Offset((x + 0.5f) * cell, (y + 0.5f) * cell)
                val noPad = PlatformTextStyle(includeFontPadding = false)
                val outline = measurer.measure(glyph, TextStyle(
                    fontSize = fs, platformStyle = noPad,
                    color = if (isWhite) Color(0xFF333333) else Color(0xFFDDDDDD),
                    drawStyle = Stroke(width = cell * 0.06f)
                ))
                val fill = measurer.measure(glyph, TextStyle(
                    fontSize = fs, platformStyle = noPad, fontWeight = FontWeight.Bold,
                    color = if (isWhite) Color(0xFFFAFAFA) else Color(0xFF1B1B1B)
                ))
                val tl = c - Offset(fill.size.width / 2f, fill.size.height / 2f)
                drawText(outline, topLeft = tl)
                drawText(fill, topLeft = tl)
                fx++
            }
        }
        fun arrow(uci: String?, color: Color) {
            if (uci == null || uci.length < 4) return
            val from = center(uci.substring(0, 2)); val to = center(uci.substring(2, 4))
            val d = to - from; val len = hypot(d.x, d.y)
            if (len < 1f) return
            val u = d / len; val perp = Offset(-u.y, u.x)
            val head = cell * 0.34f
            val tip = to - u * (cell * 0.08f)
            val base = tip - u * head
            drawLine(color, from + u * (cell * 0.30f), base,
                strokeWidth = cell * 0.14f, cap = StrokeCap.Round)
            val path = Path().apply {
                moveTo(tip.x, tip.y)
                lineTo(base.x + perp.x * head * 0.55f, base.y + perp.y * head * 0.55f)
                lineTo(base.x - perp.x * head * 0.55f, base.y - perp.y * head * 0.55f)
                close()
            }
            drawPath(path, color)
        }
        when {
            bestUci == null -> arrow(playedUci, Color(0xE664B5F6))
            bestUci == playedUci -> arrow(playedUci, Color(0xE666BB6A))
            else -> { arrow(playedUci, Color(0xE6EF5350)); arrow(bestUci, Color(0xE666BB6A)) }
        }
    }
}
