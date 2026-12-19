package mpv5.ui.panels;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HistoryPanelFileTest {

    @TempDir
    Path tmp;

    @Test
    void fileNamedInTheEntry() throws Exception {
        File pdf = tmp.resolve("Rechnungen 2026").resolve("RE-0042.pdf").toFile();
        pdf.getParentFile().mkdirs();
        Files.write(pdf.toPath(), new byte[]{1});
        assertEquals(pdf, HistoryPanel.fileOf(".pdf-Datei aus Datensatz erstellt: Beratung / Dezember " + pdf.getPath()),
                "path with spaces after a description with a slash");
        assertNull(HistoryPanel.fileOf(".pdf-Datei aus Datensatz erstellt: RE-0043 " + new File(tmp.toFile(), "fehlt.pdf")),
                "file no longer there");
        assertNull(HistoryPanel.fileOf("Rechnung RE-0042 geändert"));
        assertNull(HistoryPanel.fileOf(null));
    }
}
