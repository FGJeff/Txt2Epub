package com.txt2epub.app

import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BookData(
    val title: String,
    val author: String,
    val desc: String,
    val cover: ByteArray?,      // 已处理成 JPEG
    val chapters: List<Chapter>,
    val indent: Boolean,
    val lineHeight: Float,
    val centerTitle: Boolean
)

object EpubWriter {
    private const val XML_HEAD = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<!DOCTYPE html>\n"
    private const val HTML_OPEN =
        "<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\" lang=\"zh\" xml:lang=\"zh\">\n"

    private fun clean(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) {
            if (c == '\t' || c == '\n' || c == '\r' || (c >= ' ' && c != '\uFFFE' && c != '\uFFFF')) sb.append(c)
        }
        return sb.toString()
    }

    private fun esc(s: String): String = clean(s)
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun fileOf(i: Int) = String.format(Locale.US, "ch%04d.xhtml", i + 1)

    private class Node(val ch: Chapter, val idx: Int) {
        val kids = ArrayList<Pair<Chapter, Int>>()
    }

    private fun buildTree(chapters: List<Chapter>): List<Node> {
        val top = ArrayList<Node>()
        var cur: Node? = null
        for ((i, c) in chapters.withIndex()) {
            if (c.level == 1) {
                val n = Node(c, i)
                top.add(n)
                cur = n
            } else {
                val n = cur
                if (n != null) n.kids.add(c to i) else top.add(Node(c, i))
            }
        }
        return top
    }

    private fun chapterXhtml(c: Chapter): String {
        val sb = StringBuilder()
        sb.append(XML_HEAD).append(HTML_OPEN)
        sb.append("<head>\n<meta charset=\"utf-8\"/>\n<title>").append(esc(c.title)).append("</title>\n")
        sb.append("<link rel=\"stylesheet\" type=\"text/css\" href=\"../style.css\"/>\n</head>\n<body>\n")
        val h = if (c.level == 1) "h1" else "h2"
        sb.append("<").append(h).append(">").append(esc(c.title)).append("</").append(h).append(">\n")
        for (line in c.text.split('\n')) {
            val t = line.trim()
            if (t.isNotEmpty()) sb.append("<p>").append(esc(t)).append("</p>\n")
        }
        sb.append("</body>\n</html>\n")
        return sb.toString()
    }

    fun write(book: BookData, out: OutputStream) {
        val title = book.title.trim().ifEmpty { "未命名" }
        val chapters = book.chapters
        val hasCover = book.cover != null
        val uid = "urn:uuid:" + UUID.randomUUID()
        val tree = buildTree(chapters)

        ZipOutputStream(out).use { z ->
            // 1. mimetype 必须排第一且不压缩
            val mt = "application/epub+zip".toByteArray(Charsets.US_ASCII)
            val e = ZipEntry("mimetype")
            e.method = ZipEntry.STORED
            e.size = mt.size.toLong()
            e.compressedSize = mt.size.toLong()
            val crc = CRC32()
            crc.update(mt)
            e.crc = crc.value
            z.putNextEntry(e)
            z.write(mt)
            z.closeEntry()

            fun add(name: String, data: ByteArray) {
                z.putNextEntry(ZipEntry(name))
                z.write(data)
                z.closeEntry()
            }
            fun addText(name: String, s: String) = add(name, s.toByteArray(Charsets.UTF_8))

            addText(
                "META-INF/container.xml",
                "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
                    "<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">\n" +
                    "<rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles>\n" +
                    "</container>\n"
            )

            // 样式
            val lh = String.format(Locale.US, "%.2f", book.lineHeight)
            val indentCss = if (book.indent) "text-indent: 2em;" else ""
            val ta = if (book.centerTitle) "center" else "left"
            addText(
                "OEBPS/style.css",
                "body { margin: 0 4%; line-height: $lh; }\n" +
                    "p { margin: 0; $indentCss text-align: justify; }\n" +
                    "h1, h2 { text-align: $ta; font-weight: bold; margin: 1.5em 0 1em 0; line-height: 1.3; }\n" +
                    "h1 { font-size: 1.6em; }\n" +
                    "h2 { font-size: 1.3em; }\n" +
                    ".cover { text-align: center; margin: 0; padding: 0; }\n" +
                    "img.cover { max-width: 100%; max-height: 100%; }\n"
            )

            // 封面
            if (hasCover) {
                add("OEBPS/images/cover.jpg", book.cover!!)
                addText(
                    "OEBPS/cover.xhtml",
                    XML_HEAD + HTML_OPEN +
                        "<head>\n<meta charset=\"utf-8\"/>\n<title>封面</title>\n" +
                        "<link rel=\"stylesheet\" type=\"text/css\" href=\"style.css\"/>\n</head>\n" +
                        "<body>\n<div class=\"cover\"><img class=\"cover\" src=\"images/cover.jpg\" alt=\"封面\"/></div>\n</body>\n</html>\n"
                )
            }

            // 正文
            for ((i, c) in chapters.withIndex()) addText("OEBPS/text/" + fileOf(i), chapterXhtml(c))

            // nav.xhtml（EPUB 3 目录）
            val nav = StringBuilder()
            nav.append(XML_HEAD).append(HTML_OPEN)
            nav.append("<head>\n<meta charset=\"utf-8\"/>\n<title>目录</title>\n</head>\n<body>\n")
            nav.append("<nav epub:type=\"toc\" id=\"toc\">\n<h1>目录</h1>\n<ol>\n")
            for (n in tree) {
                nav.append("<li><a href=\"text/").append(fileOf(n.idx)).append("\">").append(esc(n.ch.title)).append("</a>")
                if (n.kids.isNotEmpty()) {
                    nav.append("\n<ol>\n")
                    for ((c, i) in n.kids) {
                        nav.append("<li><a href=\"text/").append(fileOf(i)).append("\">").append(esc(c.title)).append("</a></li>\n")
                    }
                    nav.append("</ol>\n")
                }
                nav.append("</li>\n")
            }
            nav.append("</ol>\n</nav>\n</body>\n</html>\n")
            addText("OEBPS/nav.xhtml", nav.toString())

            // toc.ncx（EPUB 2 目录，兼容旧阅读器）
            val depth = if (tree.any { it.kids.isNotEmpty() }) 2 else 1
            val ncx = StringBuilder()
            ncx.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
            ncx.append("<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\">\n<head>\n")
            ncx.append("<meta name=\"dtb:uid\" content=\"").append(uid).append("\"/>\n")
            ncx.append("<meta name=\"dtb:depth\" content=\"").append(depth).append("\"/>\n")
            ncx.append("<meta name=\"dtb:totalPageCount\" content=\"0\"/>\n<meta name=\"dtb:maxPageNumber\" content=\"0\"/>\n</head>\n")
            ncx.append("<docTitle><text>").append(esc(title)).append("</text></docTitle>\n<navMap>\n")
            var po = 1
            for (n in tree) {
                val p = po++
                ncx.append("<navPoint id=\"np").append(p).append("\" playOrder=\"").append(p).append("\">")
                ncx.append("<navLabel><text>").append(esc(n.ch.title)).append("</text></navLabel>")
                ncx.append("<content src=\"text/").append(fileOf(n.idx)).append("\"/>\n")
                for ((c, i) in n.kids) {
                    val q = po++
                    ncx.append("<navPoint id=\"np").append(q).append("\" playOrder=\"").append(q).append("\">")
                    ncx.append("<navLabel><text>").append(esc(c.title)).append("</text></navLabel>")
                    ncx.append("<content src=\"text/").append(fileOf(i)).append("\"/></navPoint>\n")
                }
                ncx.append("</navPoint>\n")
            }
            ncx.append("</navMap>\n</ncx>\n")
            addText("OEBPS/toc.ncx", ncx.toString())

            // content.opf
            val df = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            df.timeZone = TimeZone.getTimeZone("UTC")
            val opf = StringBuilder()
            opf.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
            opf.append("<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"bookid\" xml:lang=\"zh\">\n")
            opf.append("<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\n")
            opf.append("<dc:identifier id=\"bookid\">").append(uid).append("</dc:identifier>\n")
            opf.append("<dc:title>").append(esc(title)).append("</dc:title>\n")
            if (book.author.isNotBlank()) opf.append("<dc:creator>").append(esc(book.author.trim())).append("</dc:creator>\n")
            opf.append("<dc:language>zh</dc:language>\n")
            if (book.desc.isNotBlank()) opf.append("<dc:description>").append(esc(book.desc.trim())).append("</dc:description>\n")
            opf.append("<meta property=\"dcterms:modified\">").append(df.format(Date())).append("</meta>\n")
            if (hasCover) opf.append("<meta name=\"cover\" content=\"cover-image\"/>\n")
            opf.append("</metadata>\n<manifest>\n")
            opf.append("<item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>\n")
            opf.append("<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n")
            opf.append("<item id=\"css\" href=\"style.css\" media-type=\"text/css\"/>\n")
            if (hasCover) {
                opf.append("<item id=\"cover-image\" href=\"images/cover.jpg\" media-type=\"image/jpeg\" properties=\"cover-image\"/>\n")
                opf.append("<item id=\"cover\" href=\"cover.xhtml\" media-type=\"application/xhtml+xml\"/>\n")
            }
            for (i in chapters.indices) {
                opf.append("<item id=\"c").append(i + 1).append("\" href=\"text/").append(fileOf(i))
                    .append("\" media-type=\"application/xhtml+xml\"/>\n")
            }
            opf.append("</manifest>\n<spine toc=\"ncx\">\n")
            if (hasCover) opf.append("<itemref idref=\"cover\"/>\n")
            for (i in chapters.indices) opf.append("<itemref idref=\"c").append(i + 1).append("\"/>\n")
            opf.append("</spine>\n</package>\n")
            addText("OEBPS/content.opf", opf.toString())
        }
    }
}
