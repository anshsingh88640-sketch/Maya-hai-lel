package com.example.dev

/**
 * Clean-room pure-Kotlin VT100/ANSI terminal screen buffer & escape-sequence parser.
 *
 * Designed as a license-clean, zero-NDK alternative to native `libtermux.so` PTY rendering
 * so Maya's integrated terminal handles ANSI SGR colors, cursor clears (`ESC[2J`, `ESC[K`),
 * carriage returns (`\r`), backspaces, and bounded scrollback reliably on Android 15.
 */
data class TerminalStyledCell(
    val char: Char,
    val fgColorCode: Int = -1,
    val bgColorCode: Int = -1,
    val bold: Boolean = false
)

class AnsiTerminalBuffer(
    val columns: Int = 100,
    val maxScrollbackLines: Int = 500
) {
    private val lines = ArrayDeque<StringBuilder>()
    private var cursorLine: Int = 0
    private var cursorCol: Int = 0
    private var fgColorCode: Int = -1
    private var bgColorCode: Int = -1
    private var bold: Boolean = false
    private val escBuffer = StringBuilder()
    private var inEscape: Boolean = false
    private var inCsi: Boolean = false

    val currentFgColor: Int get() = fgColorCode
    val currentBgColor: Int get() = bgColorCode
    val isBold: Boolean get() = bold

    init {
        lines.add(StringBuilder())
    }

    @Synchronized
    fun write(text: String) {
        for (ch in text) {
            when {
                inEscape -> handleEscapeChar(ch)
                ch == '\u001b' -> {
                    inEscape = true
                    inCsi = false
                    escBuffer.setLength(0)
                }
                ch == '\r' -> cursorCol = 0
                ch == '\n' -> newline()
                ch == '\b' -> if (cursorCol > 0) cursorCol--
                ch == '\t' -> {
                    val spaces = 4 - (cursorCol % 4)
                    repeat(spaces) { putChar(' ') }
                }
                ch.code >= 32 -> putChar(ch)
            }
        }
    }

    @Synchronized
    fun writeLine(text: String) {
        write(text)
        write("\n")
    }

    @Synchronized
    fun clear() {
        lines.clear()
        lines.add(StringBuilder())
        cursorLine = 0
        cursorCol = 0
        fgColorCode = -1
        bgColorCode = -1
        bold = false
        escBuffer.setLength(0)
        inEscape = false
        inCsi = false
    }

    @Synchronized
    fun getPlainLines(): List<String> = lines.map { it.toString() }

    @Synchronized
    fun getPlainText(): String = lines.joinToString("\n") { it.toString() }.trimEnd('\n')

    @Synchronized
    fun lineCount(): Int = lines.size

    @Synchronized
    fun getCursorPosition(): Pair<Int, Int> = cursorLine to cursorCol

    private fun handleEscapeChar(ch: Char) {
        if (!inCsi) {
            if (ch == '[') {
                inCsi = true
                return
            }
            // Non-CSI escape: finish cleanly
            inEscape = false
            return
        }
        if (ch in '@'..'~') {
            applyCsi(escBuffer.toString(), ch)
            escBuffer.setLength(0)
            inEscape = false
            inCsi = false
        } else if (escBuffer.length < 32) {
            escBuffer.append(ch)
        } else {
            escBuffer.setLength(0)
            inEscape = false
            inCsi = false
        }
    }

    private fun applyCsi(params: String, finalChar: Char) {
        val parts = if (params.isBlank()) listOf(0) else params.split(';').map { it.toIntOrNull() ?: 0 }
        when (finalChar) {
            'm' -> applySgr(parts)
            'J' -> {
                if (parts.firstOrNull() == 2 || parts.firstOrNull() == 3) {
                    clear()
                }
            }
            'H', 'f' -> {
                val row = ((parts.getOrNull(0) ?: 1) - 1).coerceAtLeast(0)
                val col = ((parts.getOrNull(1) ?: 1) - 1).coerceIn(0, columns - 1)
                while (lines.size <= row) lines.add(StringBuilder())
                cursorLine = row
                cursorCol = col
            }
            'K' -> {
                val line = lines.elementAtOrNull(cursorLine) ?: return
                if (cursorCol < line.length) line.setLength(cursorCol)
            }
            'C' -> cursorCol = (cursorCol + (parts.firstOrNull()?.coerceAtLeast(1) ?: 1)).coerceAtMost(columns - 1)
            'D' -> cursorCol = (cursorCol - (parts.firstOrNull()?.coerceAtLeast(1) ?: 1)).coerceAtLeast(0)
        }
    }

    private fun applySgr(codes: List<Int>) {
        if (codes.isEmpty()) {
            resetStyle()
            return
        }
        for (code in codes) {
            when (code) {
                0 -> resetStyle()
                1 -> bold = true
                22 -> bold = false
                in 30..37, in 90..97 -> fgColorCode = code
                39 -> fgColorCode = -1
                in 40..47, in 100..107 -> bgColorCode = code
                49 -> bgColorCode = -1
            }
        }
    }

    private fun resetStyle() {
        fgColorCode = -1
        bgColorCode = -1
        bold = false
    }

    private fun putChar(ch: Char) {
        if (cursorCol >= columns) newline()
        while (lines.size <= cursorLine) lines.add(StringBuilder())
        val line = lines.elementAt(cursorLine)
        while (line.length < cursorCol) line.append(' ')
        if (cursorCol < line.length) {
            line.setCharAt(cursorCol, ch)
        } else {
            line.append(ch)
        }
        cursorCol++
    }

    private fun newline() {
        cursorCol = 0
        cursorLine++
        if (cursorLine >= lines.size) {
            lines.add(StringBuilder())
            while (lines.size > maxScrollbackLines) {
                lines.removeFirst()
                cursorLine = (cursorLine - 1).coerceAtLeast(0)
            }
        }
    }

    companion object {
        private val ANSI_REGEX = Regex("\u001B\\[[0-?]*[ -/]*[@-~]")

        fun stripAnsi(input: String): String = ANSI_REGEX.replace(input, "")
    }
}
