package mpv5.ui.dialogs;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import org.junit.jupiter.api.Test;

/**
 * Verifies that {@link PdfPreview} only uses a locked archived file when it is
 * actually a PDF and never substitutes an archived XML file for printing,
 * saving as {@code .pdf}, or opening in the PDF viewer.
 */
class PdfPreviewSelectionTest {

    @Test
    void recognizesPdfFilesCaseInsensitively() {
        assertTrue(PdfPreview.isPdfFile(new File("RE-2026-0001.pdf")));
        assertTrue(PdfPreview.isPdfFile(new File("RE-2026-0001.PDF")));
        assertFalse(PdfPreview.isPdfFile(new File("RE-2026-0001.xml")));
        assertFalse(PdfPreview.isPdfFile(new File("RE-2026-0001.XML")));
        assertFalse(PdfPreview.isPdfFile(null));
    }

    @Test
    void neverSelectsLockedXmlOverFallbackPdf() {
        File previewPdf = new File("preview.pdf");
        File lockedPdf = new File("archive/RE-2026-0001.pdf");
        File lockedXml = new File("archive/RE-2026-0001.xml");

        assertSame(lockedPdf, PdfPreview.selectLockedPdf(lockedPdf, previewPdf));
        assertSame(previewPdf, PdfPreview.selectLockedPdf(lockedXml, previewPdf));
        assertSame(previewPdf, PdfPreview.selectLockedPdf(null, previewPdf));
    }
}
