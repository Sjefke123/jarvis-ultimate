package nl.jarvis.app.logic

import kotlin.random.Random

/**
 * Noughts and crosses that really learns. For every position it has seen it keeps a weight per move; moves start equal,
 * so at first it plays at random. After each game the moves it made get more weight when it won and less when it lost.
 * The board is nine characters: "X" (the learner), "O" and "."
 */
class Tic(val memory: HashMap<String, IntArray> = HashMap(), var games: Int = 0) {
    private val path = ArrayList<Pair<String, Int>>()
    fun move(board: String, r: Random): Int {
        val w = memory.getOrPut(board) { IntArray(9) { if (board[it] == '.') 4 else 0 } }
        val total = w.sum(); var pick = if (total > 0) r.nextInt(total) else 0
        var i = 0; while (i < 8 && (pick >= w[i] || w[i] == 0)) { pick -= w[i]; i++ }
        if (board[i] != '.') i = board.indexOf('.')
        path.add(board to i); return i
    }
    /** @param result 1 the learner won, -1 it lost, 0 a draw */
    fun learn(result: Int) {
        games++
        for ((b, m) in path) { val w = memory[b] ?: continue; w[m] = (w[m] + when (result) { 1 -> 6; 0 -> 2; else -> -3 }).coerceIn(0, 200); if (w.sum() == 0) for (i in 0 until 9) if (b[i] == '.') w[i] = 1 }
        path.clear()
    }
    fun forget() { path.clear() }
    companion object {
        private val LINES = listOf(intArrayOf(0, 1, 2), intArrayOf(3, 4, 5), intArrayOf(6, 7, 8), intArrayOf(0, 3, 6), intArrayOf(1, 4, 7), intArrayOf(2, 5, 8), intArrayOf(0, 4, 8), intArrayOf(2, 4, 6))
        const val EMPTY = "........."
        fun put(b: String, i: Int, c: Char) = b.substring(0, i) + c + b.substring(i + 1)
        /** 'X' or 'O' when someone has three in a row, '=' when the board is full, otherwise null. */
        fun winner(b: String): Char? { for (l in LINES) if (b[l[0]] != '.' && b[l[0]] == b[l[1]] && b[l[1]] == b[l[2]]) return b[l[0]]; return if ('.' !in b) '=' else null }
        /** A practice opponent: finishes its own row, sometimes blocks, otherwise anything. */
        fun practice(b: String, r: Random): Int {
            val free = b.indices.filter { b[it] == '.' }
            free.firstOrNull { winner(put(b, it, 'O')) == 'O' }?.let { return it }
            if (r.nextInt(3) == 0) free.firstOrNull { winner(put(b, it, 'X')) == 'X' }?.let { return it }
            return free.random(r)
        }
    }
    /** One whole game against the practice opponent. */
    fun train(r: Random, opponentStarts: Boolean): Int {
        var b = EMPTY; var turn = if (opponentStarts) 'O' else 'X'
        while (winner(b) == null) { b = put(b, if (turn == 'X') move(b, r) else practice(b, r), turn); turn = if (turn == 'X') 'O' else 'X' }
        val res = when (winner(b)) { 'X' -> 1; 'O' -> -1; else -> 0 }; learn(res); return res
    }
}
