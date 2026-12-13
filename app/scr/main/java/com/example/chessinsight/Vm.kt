package com.example.chessinsight

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    data object Accounts : Screen
    data object Games : Screen
    data object Review : Screen
    data object Position : Screen
}

class Vm(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("chessinsight", 0)
    var lichess by mutableStateOf(prefs.getString("lichess", "") ?: "")
    var chesscom by mutableStateOf(prefs.getString("chesscom", "") ?: "")
    var depth by mutableIntStateOf(prefs.getInt("depth", 14))
    var status by mutableStateOf("")
    var busy by mutableStateOf(false)
    var games by mutableStateOf<List<GameRecord>>(emptyList())
    var screen by mutableStateOf<Screen>(Screen.Accounts)
    var currentGame by mutableStateOf<GameRecord?>(null)
    var review by mutableStateOf<Review?>(null)
    var progress by mutableStateOf(0f)
    var progressText by mutableStateOf("")
    var positionList by mutableStateOf<List<MoveReview>>(emptyList())
    var positionIndex by mutableIntStateOf(0)
    val engineAvailable = EngineProbe.binary(app) != null
    private val reviews = mutableMapOf<String, Review>()
    private var job: Job? = null

    fun saveAccounts() {
        job?.cancel()
        job = viewModelScope.launch {
            busy = true; status = "Проверяю аккаунты…"
            try {
                val li = lichess.trim(); val cc = chesscom.trim()
                val okLi = withContext(Dispatchers.IO) { li.isEmpty() || Api.lichessUser(li) }
                val okCc = withContext(Dispatchers.IO) { cc.isEmpty() || Api.chessComUser(cc) }
                when {
                    !okLi -> status = "Lichess: пользователь «$li» не найден"
                    !okCc -> status = "Chess.com: пользователь «$cc» не найден"
                    else -> {
                        prefs.edit().putString("lichess", li).putString("chesscom", cc)
                            .putInt("depth", depth).apply()
                        status = "Сохранено ✓"
                    }
                }
            } catch (e: Exception) { status = "Ошибка сети: ${e.message}" }
            finally { busy = false }
        }
    }

    fun loadGames() {
        job?.cancel()
        job = viewModelScope.launch {
            busy = true; status = "Загружаю последние партии…"
            try {
                val all = withContext(Dispatchers.IO) {
                    val l = if (lichess.isNotBlank())
                        runCatching { Api.lichessGames(lichess.trim(), 10) }.getOrDefault(emptyList())
                    else emptyList()
                    val c = if (chesscom.isNotBlank())
                        runCatching { Api.chessComGames(chesscom.trim(), 10) }.getOrDefault(emptyList())
                    else emptyList()
                    (l + c).sortedByDescending { it.dateMs }
                }
                games = all
                status = if (all.isEmpty()) "Партии не найдены (проверьте ники и сеть)"
                         else "Загружено партий: ${all.size}"
                if (all.isNotEmpty()) screen = Screen.Games
            } catch (e: Exception) { status = "Ошибка: ${e.message}" }
            finally { busy = false }
        }
    }

    fun openGame(g: GameRecord) {
        currentGame = g
        screen = Screen.Review
        review = reviews[g.id]
        if (review != null) return
        progress = 0f; progressText = "Готовлю анализ…"
        job?.cancel()
        job = viewModelScope.launch {
            var ev: Evaluator? = null
            try {
                if (g.serverEvals == null) {
                    ev = if (engineAvailable) {
                        progressText = "Запускаю Stockfish (первый старт копирует нейросети)…"
                        (withContext(Dispatchers.IO) {
                            runCatching { Stockfish(getApplication(), depth) }.getOrNull()
                        } ?: CloudEval())
                    } else CloudEval()
                    if (ev is CloudEval)
                        progressText = "Онлайн-оценка Lichess — это надолго, наберитесь терпения…"
                }
                val r = Analyzer.analyze(g, ev) { i, total ->
                    progress = i.toFloat() / total
                    progressText = "Анализ: позиция $i из $total"
                }
                reviews[g.id] = r
                review = r
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                status = "Ошибка анализа: ${e.message}"
                screen = Screen.Games
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { ev?.close() }
            }
        }
    }

    fun openPosition(list: List<MoveReview>, index: Int) {
        positionList = list; positionIndex = index; screen = Screen.Position
    }

    fun back() {
        when (screen) {
            Screen.Position -> screen = Screen.Review
            Screen.Review -> { job?.cancel(); screen = Screen.Games }
            Screen.Games -> screen = Screen.Accounts
            Screen.Accounts -> { }
            else -> { }
        }
    }
}
