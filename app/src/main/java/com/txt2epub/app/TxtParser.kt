package com.txt2epub.app

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** level: 1 = 卷（目录一级），2 = 章 */
data class Chapter(val title: String, val level: Int, val text: String)

object TxtParser {
    private const val NUM = "[0-9０-９零〇一二三四五六七八九十百千万两]+"

    private val volRe = Regex("^第\\s*$NUM\\s*[卷部].{0,40}\$")
    private val chapRe = Regex("^第\\s*$NUM\\s*[章回节節话話篇集].{0,40}\$")
    private val specialRe = Regex(
        "^(序章|序言|楔子|引子|前言|终章|尾声|后记|番外|附录|完结感言|内容简介)(\\s.{0,30}|[:：].{0,30}|篇.{0,20})?\$"
    )
    private val engRe = Regex("^(?i:chapter|part|book)\\s+(\\d+|[IVXLC]+)\\b.{0,40}\$")

    /** 自动识别编码：BOM → 严格 UTF-8 → GB18030 */
    fun decode(b: ByteArray): String {
        if (b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte())
            return String(b, 3, b.size - 3, Charsets.UTF_8)
        if (b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte())
            return String(b, 2, b.size - 2, Charsets.UTF_16LE)
        if (b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte())
            return String(b, 2, b.size - 2, Charsets.UTF_16BE)
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(b)).toString()
        } catch (e: CharacterCodingException) {
            String(b, Charset.forName("GB18030"))
        }
    }

    private fun levelOf(raw: String, custom: Regex?): Int {
        val t = raw.trim()
        if (t.isEmpty()) return 0
        if (custom != null) return if (custom.containsMatchIn(t)) 2 else 0
        if (t.length > 45) return 0
        if ("。！？，；…”\"".indexOf(t.last()) >= 0) return 0
        if (volRe.matches(t)) return 1
        if (chapRe.matches(t) || specialRe.matches(t) || engRe.matches(t)) return 2
        return 0
    }

    fun parse(text: String, custom: Regex?, bookTitle: String): List<Chapter> {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val out = ArrayList<Chapter>()
        var title: String? = null
        var level = 2
        val buf = StringBuilder()

        fun flush() {
            val body = buf.toString().trim()
            val t = title
            if (t != null) out.add(Chapter(t, level, body))
            else if (body.isNotEmpty()) out.add(Chapter("前言", 2, body))
            buf.setLength(0)
        }

        val lvs = IntArray(lines.size) { levelOf(lines[it], custom) }
        // 手抄目录：连续 3 个以上标题行（之间只有空行）视为目录，整段丢弃
        val idxs = lvs.indices.filter { lvs[it] > 0 }
        var s = 0
        while (s < idxs.size) {
            var e = s
            while (e + 1 < idxs.size && (idxs[e] + 1 until idxs[e + 1]).all { lines[it].isBlank() }) e++
            if (e - s + 1 >= 3) {
                for (k in s..e) lvs[idxs[k]] = -1
                var b = idxs[s] - 1
                while (b >= 0 && lines[b].isBlank()) b--
                if (b >= 0 && lines[b].trim() in setOf("目录", "目 录", "目　录", "目次")) lvs[b] = -1
            }
            s = e + 1
        }

        for ((n, line) in lines.withIndex()) {
            val lv = lvs[n]
            if (lv < 0) continue
            if (lv > 0) {
                flush()
                title = line.trim()
                level = lv
            } else {
                buf.append(line).append('\n')
            }
        }
        flush()

        // 去掉没有正文的"章"（常见于文首的手抄目录），保留空的"卷"
        val real = out.filter { it.level == 1 || it.text.isNotEmpty() }
        if (real.none { it.title != "前言" }) {
            val all = text.trim()
            return if (all.isEmpty()) emptyList()
            else listOf(Chapter(bookTitle.ifBlank { "正文" }, 2, all))
        }
        return real
    }
}
