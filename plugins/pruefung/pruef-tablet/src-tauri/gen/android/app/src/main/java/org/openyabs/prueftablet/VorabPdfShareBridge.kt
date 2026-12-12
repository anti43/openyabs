package org.openyabs.prueftablet

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream

/**
 * Generates an immediate shareable preliminary hazard notice PDF ("Vorab-Gefahrenmeldung")
 * on the tablet for the operator (Spec §4.3). The archived PDF/A-3b original is always
 * produced locally by openYabs.
 */
class VorabPdfShareBridge(private val context: Context) {

    companion object {
        const val VORAB_BANNER =
            "Vorab-Gefahrenmeldung – archiviertes Original folgt als PDF/A aus dem Prüfberichtssystem"
    }

    data class VorabHazardInput(
        val objektBezeichnung: String,
        val standort: String,
        val mangelTitel: String,
        val beschreibung: String,
        val sofortmassnahme: String,
        val prueferName: String,
        val betreiberInfoStatus: String,
        val zeitpunkt: String,
        val inhaltsPruefwert: String
    )

    fun renderVorabPdf(input: VorabHazardInput, targetFile: File): File {
        val doc = PdfDocument()
        // DIN A4 at 72 dpi (595 x 842 pt)
        val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create()
        val page = doc.startPage(pageInfo)
        val canvas = page.canvas

        val bannerPaint = Paint().apply {
            color = Color.rgb(185, 28, 28)
            textSize = 11f
            isFakeBoldText = true
        }
        val titlePaint = Paint().apply {
            color = Color.rgb(153, 27, 27)
            textSize = 18f
            isFakeBoldText = true
        }
        val bodyPaint = Paint().apply {
            color = Color.BLACK
            textSize = 11f
        }

        var y = 42f
        canvas.drawText(VORAB_BANNER, 40f, y, bannerPaint)
        y += 30f
        canvas.drawText("GEFAHRENHINWEIS – AKUTE GEFAHR", 40f, y, titlePaint)
        y += 28f

        val lines = listOf(
            "Objekt: ${input.objektBezeichnung}",
            "Standort: ${input.standort}",
            "Zeitpunkt: ${input.zeitpunkt}",
            "Prüfer: ${input.prueferName}",
            "",
            "Festgestellter Mangel: ${input.mangelTitel}",
            "Beschreibung: ${input.beschreibung}",
            "Empfohlene Sofortmaßnahme: ${input.sofortmassnahme}",
            "",
            "Kenntnisnahme Betreiber: ${input.betreiberInfoStatus}",
            "Inhalts-Prüfwert (SHA-256): ${input.inhaltsPruefwert}"
        )
        for (line in lines) {
            canvas.drawText(line, 40f, y, bodyPaint)
            y += 20f
        }

        doc.finishPage(page)
        FileOutputStream(targetFile).use { doc.writeTo(it) }
        doc.close()
        return targetFile
    }

    fun sharePdf(pdfFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            pdfFile
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, VORAB_BANNER)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Vorab-Gefahrenmeldung teilen"))
    }
}
