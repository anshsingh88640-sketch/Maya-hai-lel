package com.example.engines

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.IndexedColors
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.apache.poi.xwpf.usermodel.XWPFDocument
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * ENGINE 7: Real Office Files, Gmail & Gallery Manager (`DocsAndFilesEngine`).
 * Powered by genuine Apache POI Full (`poi-ooxml` + XMLBeans + Commons Compress) for .docx & .xlsx,
 * and Apache PDFBox Android (`pdfbox-android`) for multi-page .pdf generation & text extraction,
 * with automatic Android-native fallbacks for Unicode/Devanagari glyph shaping.
 */
class DocsAndFilesEngine(private val context: Context) {

    companion object {
        private const val TAG = "DocsAndFilesEngine"

        @Volatile
        private var librariesInitialized = false

        fun ensureOfficeLibrariesInitialized(context: Context) {
            if (librariesInitialized) return
            synchronized(this) {
                if (librariesInitialized) return
                // Wire Aalto-XML StAX provider for Apache POI + XMLBeans on Android
                System.setProperty("javax.xml.stream.XMLInputFactory", "com.fasterxml.aalto.stax.InputFactoryImpl")
                System.setProperty("javax.xml.stream.XMLOutputFactory", "com.fasterxml.aalto.stax.OutputFactoryImpl")
                System.setProperty("javax.xml.stream.XMLEventFactory", "com.fasterxml.aalto.stax.EventFactoryImpl")
                System.setProperty("org.apache.poi.javax.xml.stream.XMLInputFactory", "com.fasterxml.aalto.stax.InputFactoryImpl")
                System.setProperty("org.apache.poi.javax.xml.stream.XMLOutputFactory", "com.fasterxml.aalto.stax.OutputFactoryImpl")
                System.setProperty("org.apache.poi.javax.xml.stream.XMLEventFactory", "com.fasterxml.aalto.stax.EventFactoryImpl")
                runCatching { PDFBoxResourceLoader.init(context.applicationContext) }
                librariesInitialized = true
            }
        }
    }

    init {
        ensureOfficeLibrariesInitialized(context)
    }

    private fun resolveOutputDirectory(): File {
        val publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val mayaDir = File(publicDownloads, "MayaAI")
        if (mayaDir.exists() || mayaDir.mkdirs()) {
            if (mayaDir.canWrite()) return mayaDir
        }
        val appDownloads = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "MayaAI")
        appDownloads.mkdirs()
        return appDownloads
    }

    private fun mirrorToMediaStoreDownloads(file: File, mimeType: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/MayaAI")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return
            context.contentResolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
        }
    }

    fun getShareUriForFile(file: File): Uri {
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
    }

    private fun sanitizeFileName(base: String, ext: String): String {
        val clean = base.trim()
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .trim('_')
            .ifEmpty { "Maya_Document_${System.currentTimeMillis() % 10000}" }
        return if (clean.endsWith(".$ext", ignoreCase = true)) clean else "$clean.$ext"
    }

    // ==================== 1. REAL .DOCX GENERATOR (APACHE POI XWPFDocument) ====================

    fun createDocxFile(fileName: String, title: String, content: String): File {
        val safeName = sanitizeFileName(fileName, "docx")
        val outFile = File(resolveOutputDirectory(), safeName)

        val poiSuccess = runCatching {
            XWPFDocument().use { document ->
                // Styled Title paragraph
                val titlePara = document.createParagraph()
                titlePara.spacingAfter = 200
                val titleRun = titlePara.createRun()
                titleRun.setText(title)
                titleRun.isBold = true
                titleRun.fontSize = 16
                titleRun.color = "1A237E"

                content.lines().forEach { rawLine ->
                    val line = rawLine.trimEnd()
                    when {
                        line.isBlank() -> {
                            document.createParagraph()
                        }
                        line.startsWith("# ") -> {
                            val p = document.createParagraph()
                            p.spacingBefore = 180
                            p.spacingAfter = 100
                            val r = p.createRun()
                            r.setText(line.removePrefix("# ").trim())
                            r.isBold = true
                            r.fontSize = 14
                            r.color = "1A237E"
                        }
                        line.startsWith("## ") -> {
                            val p = document.createParagraph()
                            p.spacingBefore = 140
                            p.spacingAfter = 80
                            val r = p.createRun()
                            r.setText(line.removePrefix("## ").trim())
                            r.isBold = true
                            r.fontSize = 12
                            r.color = "4527A0"
                        }
                        line.startsWith("- ") || line.startsWith("* ") -> {
                            val p = document.createParagraph()
                            p.spacingAfter = 80
                            val r = p.createRun()
                            r.setText("• " + line.drop(2).trim())
                            r.fontSize = 11
                        }
                        else -> {
                            val p = document.createParagraph()
                            p.spacingAfter = 90
                            val parts = line.split("**")
                            parts.forEachIndexed { idx, segment ->
                                if (segment.isNotEmpty()) {
                                    val r = p.createRun()
                                    r.setText(segment)
                                    r.isBold = idx % 2 == 1
                                    r.fontSize = 11
                                }
                            }
                        }
                    }
                }

                FileOutputStream(outFile).use { fos ->
                    document.write(fos)
                }
            }
            true
        }.onFailure { err ->
            Log.w(TAG, "Apache POI XWPF fallback triggered: ${err.message}")
        }.getOrDefault(false)

        if (!poiSuccess) {
            writeFallbackDocxZip(outFile, title, content)
        }

        mirrorToMediaStoreDownloads(
            outFile,
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        )
        return outFile
    }

    // ==================== 2. REAL .XLSX GENERATOR (APACHE POI XSSFWorkbook) ====================

    fun createXlsxFile(
        fileName: String,
        sheetName: String,
        headers: List<String>,
        rows: List<List<String>>
    ): File {
        val safeName = sanitizeFileName(fileName, "xlsx")
        val outFile = File(resolveOutputDirectory(), safeName)
        val cleanSheet = sheetName.replace(Regex("[\\\\/*?:\\[\\]]"), "").take(28).ifBlank { "Sheet1" }

        val poiSuccess = runCatching {
            XSSFWorkbook().use { workbook ->
                val sheet = workbook.createSheet(cleanSheet)

                val headerFont = workbook.createFont().apply {
                    bold = true
                    color = IndexedColors.WHITE.index
                    fontHeightInPoints = 11
                }
                val headerStyle = workbook.createCellStyle().apply {
                    setFont(headerFont)
                    fillForegroundColor = IndexedColors.DARK_BLUE.index
                    fillPattern = FillPatternType.SOLID_FOREGROUND
                }

                val headerRow = sheet.createRow(0)
                headers.forEachIndexed { idx, title ->
                    val cell = headerRow.createCell(idx)
                    cell.setCellValue(title)
                    cell.cellStyle = headerStyle
                }

                rows.forEachIndexed { rIdx, rowValues ->
                    val row = sheet.createRow(rIdx + 1)
                    rowValues.forEachIndexed { cIdx, cellVal ->
                        val cell = row.createCell(cIdx)
                        val numeric = cellVal.trim().toDoubleOrNull()
                        if (numeric != null) {
                            cell.setCellValue(numeric)
                        } else {
                            cell.setCellValue(cellVal)
                        }
                    }
                }

                val colCount = maxOf(headers.size, rows.maxOfOrNull { it.size } ?: 1)
                for (c in 0 until colCount) {
                    val headerLen = headers.getOrNull(c)?.length ?: 8
                    val maxRowLen = rows.maxOfOrNull { it.getOrNull(c)?.length ?: 0 } ?: 0
                    val widthChars = (maxOf(headerLen, maxRowLen) + 4).coerceIn(10, 46)
                    sheet.setColumnWidth(c, widthChars * 256)
                }

                FileOutputStream(outFile).use { fos ->
                    workbook.write(fos)
                }
            }
            true
        }.onFailure { err ->
            Log.w(TAG, "Apache POI XSSF fallback triggered: ${err.message}")
        }.getOrDefault(false)

        if (!poiSuccess) {
            writeFallbackXlsxZip(outFile, cleanSheet, headers, rows)
        }

        mirrorToMediaStoreDownloads(
            outFile,
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        )
        return outFile
    }

    // ==================== 3. REAL MULTI-PAGE .PDF GENERATOR & EXTRACTOR (APACHE PDFBOX) ====================

    fun createPdfFile(fileName: String, title: String, content: String): File {
        val safeName = sanitizeFileName(fileName, "pdf")
        val outFile = File(resolveOutputDirectory(), safeName)

        // Use Apache PDFBox for crisp WinAnsi/English/Hinglish PDFs; fall back to Android Canvas PdfDocument for Devanagari
        val hasNonLatin = (title + content).any { it.code > 0x00FF }
        val pdfBoxSuccess = if (!hasNonLatin) {
            runCatching {
                writePdfWithPdfBox(outFile, title, content)
                true
            }.onFailure { err ->
                Log.w(TAG, "PDFBox fallback triggered: ${err.message}")
            }.getOrDefault(false)
        } else {
            false
        }

        if (!pdfBoxSuccess) {
            writePdfWithAndroidCanvas(outFile, title, content)
        }

        mirrorToMediaStoreDownloads(outFile, "application/pdf")
        return outFile
    }

    /**
     * Extracts plain text from an existing PDF file using Apache PDFBox Android (`PDFTextStripper`).
     */
    fun extractPdfText(pdfFile: File): String {
        if (!pdfFile.exists()) return "PDF file not found: ${pdfFile.absolutePath}"
        return runCatching {
            PDDocument.load(pdfFile).use { doc ->
                val stripper = PDFTextStripper()
                stripper.getText(doc).trim()
            }
        }.getOrElse { err ->
            "Could not extract text from PDF: ${err.message}"
        }
    }

    private fun writePdfWithPdfBox(outFile: File, title: String, content: String) {
        PDDocument().use { document ->
            val margin = 48f
            val pageSize = PDRectangle.A4
            val maxWidth = pageSize.width - margin * 2
            var pageNum = 1

            var page = PDPage(pageSize)
            document.addPage(page)
            var stream = PDPageContentStream(document, page)
            var y = pageSize.height - margin

            fun sanitizeWinAnsi(raw: String): String = raw.map { ch ->
                when (ch.code) {
                    in 32..126 -> ch
                    0x2018, 0x2019 -> '\''
                    0x201C, 0x201D -> '"'
                    0x2013, 0x2014 -> '-'
                    0x2022 -> '-'
                    else -> ' '
                }
            }.joinToString("")

            fun drawLine(text: String, font: PDType1Font, size: Float, x: Float, yPos: Float) {
                stream.beginText()
                stream.setFont(font, size)
                stream.newLineAtOffset(x, yPos)
                stream.showText(sanitizeWinAnsi(text))
                stream.endText()
            }

            fun finishAndStartNewPage() {
                drawLine("Maya AI Report - Page $pageNum", PDType1Font.HELVETICA, 9f, margin, 26f)
                stream.close()
                pageNum++
                page = PDPage(pageSize)
                document.addPage(page)
                stream = PDPageContentStream(document, page)
                y = pageSize.height - margin
            }

            // Title & separator bar
            drawLine(title, PDType1Font.HELVETICA_BOLD, 18f, margin, y)
            y -= 12f
            stream.setStrokingColor(0f, 0.72f, 0.83f)
            stream.setLineWidth(1.8f)
            stream.moveTo(margin, y)
            stream.lineTo(pageSize.width - margin, y)
            stream.stroke()
            y -= 24f

            content.lines().forEach { raw ->
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) {
                    y -= 10f
                    return@forEach
                }
                val isHeading = trimmed.startsWith("#")
                val font = if (isHeading) PDType1Font.HELVETICA_BOLD else PDType1Font.HELVETICA
                val fontSize = if (isHeading) 13.5f else 11f
                val step = if (isHeading) 19f else 15.5f
                val cleanText = sanitizeWinAnsi(trimmed.trimStart('#').trim())
                if (isHeading) y -= 5f

                val words = cleanText.split(" ")
                val wrapped = mutableListOf<String>()
                var current = StringBuilder()
                for (w in words) {
                    val candidate = if (current.isEmpty()) w else "$current $w"
                    val widthPt = runCatching { font.getStringWidth(candidate) / 1000f * fontSize }
                        .getOrDefault(candidate.length * fontSize * 0.55f)
                    if (widthPt <= maxWidth) {
                        current = StringBuilder(candidate)
                    } else {
                        if (current.isNotEmpty()) wrapped.add(current.toString())
                        current = StringBuilder(w)
                    }
                }
                if (current.isNotEmpty()) wrapped.add(current.toString())

                for (line in wrapped) {
                    if (y - step < margin + 22f) {
                        finishAndStartNewPage()
                    }
                    drawLine(line, font, fontSize, margin, y)
                    y -= step
                }
            }

            drawLine("Maya AI Report - Page $pageNum", PDType1Font.HELVETICA, 9f, margin, 26f)
            stream.close()
            document.save(outFile)
        }
    }

    private fun writePdfWithAndroidCanvas(outFile: File, title: String, content: String) {
        val pageWidth = 595
        val pageHeight = 842
        val margin = 46f
        val maxLineWidth = pageWidth - margin * 2

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#12152E")
            textSize = 20f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val headingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4527A0")
            textSize = 14f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1A1A1A")
            textSize = 11.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00B8D4")
            strokeWidth = 2f
        }
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.GRAY
            textSize = 9.5f
        }

        val doc = PdfDocument()
        var pageNum = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
        var canvas = page.canvas
        var y = margin + 16f

        canvas.drawText(title, margin, y, titlePaint)
        y += 10f
        canvas.drawLine(margin, y, pageWidth - margin, y, linePaint)
        y += 24f

        fun ensureSpace(neededHeight: Float) {
            if (y + neededHeight > pageHeight - margin - 20f) {
                canvas.drawText("Maya AI Report • Page $pageNum", margin, pageHeight - 24f, footerPaint)
                doc.finishPage(page)
                pageNum++
                page = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
                canvas = page.canvas
                y = margin + 14f
            }
        }

        content.lines().forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) {
                y += 10f
                return@forEach
            }
            val isHeading = trimmed.startsWith("#")
            val paint = if (isHeading) headingPaint else bodyPaint
            val cleanText = trimmed.trimStart('#').trim()
            val wrapped = wrapTextToWidth(cleanText, paint, maxLineWidth)
            val lineStep = if (isHeading) 20f else 16.5f
            if (isHeading) y += 6f
            wrapped.forEach { wLine ->
                ensureSpace(lineStep)
                canvas.drawText(wLine, margin, y, paint)
                y += lineStep
            }
        }

        canvas.drawText("Maya AI Report • Page $pageNum", margin, pageHeight - 24f, footerPaint)
        doc.finishPage(page)
        FileOutputStream(outFile).use { doc.writeTo(it) }
        doc.close()
    }

    // ==================== 4. REAL .TXT & .MD GENERATOR ====================

    fun createTextFile(fileName: String, content: String, isMarkdown: Boolean = false): File {
        val ext = if (isMarkdown) "md" else "txt"
        val safeName = sanitizeFileName(fileName, ext)
        val outFile = File(resolveOutputDirectory(), safeName)
        outFile.writeText(content, Charsets.UTF_8)
        mirrorToMediaStoreDownloads(outFile, if (isMarkdown) "text/markdown" else "text/plain")
        return outFile
    }

    // ==================== 5. GMAIL COMPOSER ====================

    fun composeGmail(
        recipientEmail: String,
        subject: String,
        body: String,
        attachmentFile: File? = null
    ): String {
        val intent = if (attachmentFile != null && attachmentFile.exists()) {
            Intent(Intent.ACTION_SEND).apply {
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_EMAIL, arrayOf(recipientEmail))
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, body)
                putExtra(Intent.EXTRA_STREAM, getShareUriForFile(attachmentFile))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
                putExtra(Intent.EXTRA_EMAIL, arrayOf(recipientEmail))
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, body)
            }
        }.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.packageManager.getPackageInfo("com.google.android.gm", 0) }.isSuccess) {
                `package` = "com.google.android.gm"
            }
        }

        return runCatching {
            context.startActivity(intent)
            "Opened Gmail draft to $recipientEmail (Subject: \"$subject\")."
        }.getOrElse { "Could not open Gmail composer: ${it.message}" }
    }

    /**
     * Sends text directly to the user's Mobile Notes app (Google Keep / Samsung Notes / system Notes)
     * via standard Android `ACTION_SEND` (`text/plain`).
     */
    fun sendToMobileNotesApp(title: String, body: String): String {
        val noteTitle = title.trim().ifEmpty { "Maya AI Note" }
        val noteBody = body.trim().ifEmpty { noteTitle }
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, noteTitle)
            putExtra(Intent.EXTRA_TEXT, "$noteTitle\n\n$noteBody")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // Prefer Google Keep if installed so it opens directly without extra taps
            if (runCatching { context.packageManager.getPackageInfo("com.google.android.keep", 0) }.isSuccess) {
                `package` = "com.google.android.keep"
            }
        }
        return runCatching {
            val launchIntent = if (sendIntent.`package` != null) {
                sendIntent
            } else {
                Intent.createChooser(sendIntent, "Save Note").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(launchIntent)
            "Mobile Notes app mein note bhej diya: \"$noteTitle\"!"
        }.getOrElse { "Could not open Notes app: ${it.message}" }
    }

    // ==================== 6. MEDIASTORE GALLERY & SCREENSHOT CLEANER ====================

    fun getLatestGalleryPhotoUri(): Uri? {
        val projection = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED)
        return runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Images.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID))
                    ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                } else null
            }
        }.getOrNull()
    }

    fun deleteLatestScreenshots(count: Int): String {
        val targetCount = count.coerceIn(1, 50)
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME
        )
        val selection = "${MediaStore.Images.Media.BUCKET_DISPLAY_NAME} LIKE ? OR ${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?"
        val selectionArgs = arrayOf("%Screenshot%", "%Screenshot%")

        val urisToDelete = mutableListOf<Uri>()
        runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.Images.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                while (cursor.moveToNext() && urisToDelete.size < targetCount) {
                    val id = cursor.getLong(idIdx)
                    urisToDelete.add(ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id))
                }
            }
        }

        if (urisToDelete.isEmpty()) {
            return "No screenshots found to delete (or Photos permission needed)."
        }

        var deleted = 0
        for (uri in urisToDelete) {
            val rows = runCatching { context.contentResolver.delete(uri, null, null) }.getOrDefault(0)
            if (rows > 0) deleted++
        }
        return if (deleted > 0) {
            "Deleted $deleted recent junk screenshot(s) from your gallery!"
        } else {
            "Found ${urisToDelete.size} screenshots — Android 15 requires confirmation to remove screenshots created by SystemUI."
        }
    }

    // ==================== RESILIENT PURE-OOXML FALLBACKS ====================

    private fun writeFallbackDocxZip(outFile: File, title: String, content: String) {
        val paragraphsXml = buildString {
            append("""<w:p><w:r><w:rPr><w:b/><w:sz w:val="32"/></w:rPr><w:t xml:space="preserve">${escapeXml(title)}</w:t></w:r></w:p>""")
            content.lines().forEach { line ->
                append("""<w:p><w:r><w:rPr><w:sz w:val="22"/></w:rPr><w:t xml:space="preserve">${escapeXml(line)}</w:t></w:r></w:p>""")
            }
        }
        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>"""
        val rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>"""
        val docXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>$paragraphsXml</w:body></w:document>"""
        ZipOutputStream(FileOutputStream(outFile)).use { zos ->
            putZipEntry(zos, "[Content_Types].xml", contentTypes)
            putZipEntry(zos, "_rels/.rels", rels)
            putZipEntry(zos, "word/document.xml", docXml)
        }
    }

    private fun writeFallbackXlsxZip(outFile: File, sheetName: String, headers: List<String>, rows: List<List<String>>) {
        val sheetData = buildString {
            append("<sheetData><row r=\"1\">")
            headers.forEachIndexed { idx, h ->
                append("""<c r="${colIndexToLetter(idx)}1" t="inlineStr"><is><t>${escapeXml(h)}</t></is></c>""")
            }
            append("</row>")
            rows.forEachIndexed { rIdx, r ->
                val rn = rIdx + 2
                append("<row r=\"$rn\">")
                r.forEachIndexed { cIdx, v ->
                    append("""<c r="${colIndexToLetter(cIdx)}$rn" t="inlineStr"><is><t>${escapeXml(v)}</t></is></c>""")
                }
                append("</row>")
            }
            append("</sheetData>")
        }
        val ct = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>"""
        val rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>"""
        val wb = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="${escapeXml(sheetName)}" sheetId="1" r:id="rId1"/></sheets></workbook>"""
        val wbRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>"""
        val ws = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">$sheetData</worksheet>"""
        ZipOutputStream(FileOutputStream(outFile)).use { zos ->
            putZipEntry(zos, "[Content_Types].xml", ct)
            putZipEntry(zos, "_rels/.rels", rels)
            putZipEntry(zos, "xl/workbook.xml", wb)
            putZipEntry(zos, "xl/_rels/workbook.xml.rels", wbRels)
            putZipEntry(zos, "xl/worksheets/sheet1.xml", ws)
        }
    }

    private fun putZipEntry(zos: ZipOutputStream, name: String, xml: String) {
        zos.putNextEntry(ZipEntry(name))
        zos.write(xml.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    private fun escapeXml(input: String): String = input
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun colIndexToLetter(index: Int): String {
        var n = index
        val sb = StringBuilder()
        while (n >= 0) {
            sb.insert(0, ('A'.code + (n % 26)).toChar())
            n = (n / 26) - 1
        }
        return sb.toString()
    }

    private fun wrapTextToWidth(text: String, paint: Paint, maxWidth: Float): List<String> {
        if (text.isEmpty()) return listOf("")
        val words = text.split(" ")
        val lines = mutableListOf<String>()
        var current = StringBuilder()
        for (w in words) {
            val candidate = if (current.isEmpty()) w else "$current $w"
            if (paint.measureText(candidate) <= maxWidth) {
                current = StringBuilder(candidate)
            } else {
                if (current.isNotEmpty()) lines.add(current.toString())
                current = StringBuilder(w)
            }
        }
        if (current.isNotEmpty()) lines.add(current.toString())
        return lines
    }
}
