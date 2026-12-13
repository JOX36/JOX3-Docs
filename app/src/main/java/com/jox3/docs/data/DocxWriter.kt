package com.jox3.docs.data

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Crea un documento de Word (.docx) editable a partir de texto.
 * Une los renglones en párrafos y separa las páginas con saltos de página.
 */
object DocxWriter {

    /** pages: texto de cada página (renglones separados por \n). */
    fun write(pages: List<String>, title: String, out: File) {
        val body = StringBuilder()
        if (title.isNotBlank()) body.append(paragraph(title, heading = true))
        pages.forEachIndexed { i, page ->
            if (i > 0) body.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
            for (para in paragraphs(page)) body.append(paragraph(para, heading = false))
        }
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            fun put(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            put(
                "[Content_Types].xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Default Extension="xml" ContentType="application/xml"/>
<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
<Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
</Types>""",
            )
            put(
                "_rels/.rels",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>""",
            )
            put(
                "word/_rels/document.xml.rels",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>""",
            )
            put(
                "word/styles.xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:cs="Calibri"/><w:sz w:val="22"/><w:lang w:val="es-CO"/></w:rPr></w:rPrDefault>
<w:pPrDefault><w:pPr><w:spacing w:after="120" w:line="264" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults>
<w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/></w:style>
<w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:basedOn w:val="Normal"/><w:pPr><w:spacing w:before="240" w:after="120"/><w:outlineLvl w:val="0"/></w:pPr><w:rPr><w:b/><w:sz w:val="32"/><w:color w:val="1F3864"/></w:rPr></w:style>
</w:styles>""",
            )
            put(
                "word/document.xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>$body<w:sectPr><w:pgSz w:w="12240" w:h="15840"/><w:pgMar w:top="1417" w:right="1417" w:bottom="1417" w:left="1417" w:header="708" w:footer="708" w:gutter="0"/></w:sectPr></w:body></w:document>""",
            )
        }
    }

    private fun paragraph(text: String, heading: Boolean): String {
        val style = if (heading) "<w:pPr><w:pStyle w:val=\"Heading1\"/></w:pPr>" else ""
        return "<w:p>$style<w:r><w:t xml:space=\"preserve\">${xml(text)}</w:t></w:r></w:p>"
    }

    private fun xml(s: String) = buildString {
        for (c in s) {
            when {
                c == '&' -> append("&amp;")
                c == '<' -> append("&lt;")
                c == '>' -> append("&gt;")
                c == '"' -> append("&quot;")
                c.code < 0x20 && c != '\t' -> append(' ')
                else -> append(c)
            }
        }
    }

    /** Junta renglones cortados en párrafos (heurística sencilla). */
    fun paragraphs(page: String): List<String> {
        val lines = page.replace("\r", "").split('\n').map { it.trimEnd() }
        val maxLen = lines.maxOfOrNull { it.trim().length } ?: 0
        val out = ArrayList<String>()
        val cur = StringBuilder()
        fun flush() {
            if (cur.isNotBlank()) out.add(cur.toString().trim())
            cur.setLength(0)
        }
        for ((i, raw) in lines.withIndex()) {
            val line = raw.trim()
            if (line.isEmpty()) { flush(); continue }
            val startsList = Regex("^([-•·*]|\\d+[.)]|[a-zA-Z][.)])\\s").containsMatchIn(line)
            if (startsList) flush()
            if (cur.isNotEmpty()) {
                if (cur.endsWith("-")) cur.setLength(cur.length - 1) else cur.append(' ')
            }
            cur.append(line)
            val shortLine = line.length < maxLen * 0.6
            val endsSentence = line.endsWith('.') || line.endsWith(':') || line.endsWith('?') || line.endsWith('!')
            val next = lines.getOrNull(i + 1)?.trim().orEmpty()
            if ((shortLine && endsSentence) || (shortLine && next.firstOrNull()?.isUpperCase() == true)) flush()
        }
        flush()
        return out
    }
}
