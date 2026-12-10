package mpv5.handler;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import mpv5.db.common.ConnectionTypeHandler;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseConnection;
import mpv5.db.common.DatabaseInstallation;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.QueryHandler;
import mpv5.db.objects.Template;
import mpv5.db.objects.User;
import mpv5.globals.Constants;
import mpv5.globals.LocalSettings;
import mpv5.ui.dialogs.Popup;
import mpv5.utils.export.ExportProgress;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Verifies that when multiple templates match the same user, group and type,
 * {@link TemplateHandler} asks at most once per export scope
 * ({@link TemplateHandler#selectionScope()} / {@link ExportProgress}) and
 * forgets the choice once the export ends.
 */
class TemplateSelectionScopeTest {

    @TempDir
    Path tmp;

    @AfterEach
    void tearDown() {
        TemplateHandler.chooser = null;
        DatabaseConnection.shutdown();
        DatabaseObject.clearCache();
        TemplateHandler.clearCache();
    }

    private List<Template> initDbWithTwoInvoiceTemplates() throws Exception {
        File dir = tmp.toFile();
        mpv5.Main.MPPATH = dir.getPath();
        mpv5.Main.SETTINGS_FILE = new File(dir, "settings.yabs").getPath();
        String location = tmp.resolve("h2").toString();
        LocalSettings.setProperty(LocalSettings.DBPATH, location);
        LocalSettings.setProperty(LocalSettings.DBDRIVER, ConnectionTypeHandler.H2_DRIVER);
        LocalSettings.setProperty(LocalSettings.DBNAME, "yabs_tpl_scope");
        LocalSettings.setProperty(LocalSettings.DBUSER, "");
        LocalSettings.setProperty(LocalSettings.DBPASSWORD, "");
        LocalSettings.setProperty(LocalSettings.CACHE_DIR, new File(dir, "cache").getPath());
        LocalSettings.setProperty(LocalSettings.OFFICE_USE, "false");
        LocalSettings.setProperty(LocalSettings.OFFICE_ALT, "true");
        LocalSettings.save(0);
        DatabaseConnection.shutdown();
        DatabaseObject.clearCache();
        TemplateHandler.clearCache();
        DatabaseConnection conn = new DatabaseConnection();
        assertTrue(conn.connect(ConnectionTypeHandler.H2_DRIVER, "", "", location, "yabs_tpl_scope", "", true));
        assertTrue(conn.runQueries(new DatabaseInstallation().getStructure()));
        assertTrue(conn.runQueries(new DatabaseInstallation().getInitialData()));
        QueryHandler.restart();
        User admin = (User) DatabaseObject.getObject(Context.getUser(), "admin");
        User._setUser(admin);

        File odtA = createDummyOdt(tmp.resolve("src/Rechnung_A.odt"));
        File odtB = createDummyOdt(tmp.resolve("src/Rechnung_B.odt"));
        List<Template> imported = TemplateImportService.importFiles(new File[]{odtA, odtB}, 1);
        assertEquals(2, imported.size());
        return imported;
    }

    private static File createDummyOdt(Path path) throws Exception {
        File f = path.toFile();
        f.getParentFile().mkdirs();
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(f))) {
            zos.putNextEntry(new ZipEntry("mimetype"));
            zos.write("application/vnd.oasis.opendocument.text".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("content.xml"));
            zos.write("<office:document-content/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return f;
    }

    @Test
    void remembersChoiceWithinSingleExportScopeAndAsksAgainOnNextExport() throws Exception {
        initDbWithTwoInvoiceTemplates();
        AtomicInteger prompts = new AtomicInteger();
        TemplateHandler.chooser = candidates -> {
            int call = prompts.getAndIncrement();
            assertEquals(2, candidates.size());
            return candidates.get(call % candidates.size());
        };

        Template firstChoice;
        try (AutoCloseable scope = TemplateHandler.selectionScope()) {
            firstChoice = TemplateHandler.loadTemplate(1, Constants.TYPE_INVOICE);
            assertNotNull(firstChoice);
            Template secondCall = TemplateHandler.loadTemplate(1, Constants.TYPE_INVOICE);
            assertEquals(firstChoice.__getIDS(), secondCall.__getIDS());

            // Nested scope shares the outer selection without re-prompting
            try (AutoCloseable nested = TemplateHandler.selectionScope()) {
                Template nestedCall = TemplateHandler.loadTemplate(1, Constants.TYPE_INVOICE);
                assertEquals(firstChoice.__getIDS(), nestedCall.__getIDS());
            }

            assertEquals(1, prompts.get(), "Must prompt only once inside a single export scope");
            assertEquals(firstChoice.__getIDS(),
                    TemplateHandler.getSelectedInScope(1, Constants.TYPE_INVOICE).__getIDS());
        }

        assertNull(TemplateHandler.getSelectedInScope(1, Constants.TYPE_INVOICE));

        // Next export must prompt again
        try (AutoCloseable nextScope = TemplateHandler.selectionScope()) {
            Template nextChoice = TemplateHandler.loadTemplate(1, Constants.TYPE_INVOICE);
            assertNotNull(nextChoice);
            assertNotEquals(firstChoice.__getIDS(), nextChoice.__getIDS());
            Template nextRepeat = TemplateHandler.loadTemplate(1, Constants.TYPE_INVOICE);
            assertEquals(nextChoice.__getIDS(), nextRepeat.__getIDS());
            assertEquals(2, prompts.get(), "Second export should prompt once more");
        }
    }

    @Test
    void remembersCancellationWithinScopeWithoutRePrompting() throws Exception {
        initDbWithTwoInvoiceTemplates();
        AtomicInteger prompts = new AtomicInteger();
        TemplateHandler.chooser = candidates -> {
            prompts.incrementAndGet();
            return TemplateHandler.CANCELLED_SELECTION;
        };

        try (AutoCloseable scope = TemplateHandler.selectionScope()) {
            assertNull(TemplateHandler.loadTemplate(1, Constants.TYPE_INVOICE));
            assertNull(TemplateHandler.loadTemplate(1, Constants.TYPE_INVOICE));
            assertNull(TemplateHandler.getSelectedInScope(1, Constants.TYPE_INVOICE));
            assertEquals(1, prompts.get(), "Cancelled selection must not re-prompt within the same scope");
        }

        // Subsequent export prompts again
        TemplateHandler.chooser = candidates -> {
            prompts.incrementAndGet();
            return candidates.get(0);
        };
        try (AutoCloseable nextScope = TemplateHandler.selectionScope()) {
            assertNotNull(TemplateHandler.loadTemplate(1, Constants.TYPE_INVOICE));
            assertEquals(2, prompts.get());
        }
    }

    @Test
    void rememberSelectionBridgesPreselectedTemplateAcrossScopes() throws Exception {
        initDbWithTwoInvoiceTemplates();
        AtomicInteger prompts = new AtomicInteger();
        TemplateHandler.chooser = candidates -> {
            prompts.incrementAndGet();
            return candidates.get(0);
        };

        Template chosen;
        try (AutoCloseable step1 = TemplateHandler.selectionScope()) {
            Template loaded = TemplateHandler.loadTemplate(1, Constants.TYPE_INVOICE);
            assertNotNull(loaded);
            chosen = TemplateHandler.getSelectedInScope(1, Constants.TYPE_INVOICE);
            assertNotNull(chosen);
        }

        // Second step (e.g. Preview -> Print or E-Invoice step 2) reuses chosen template without prompting
        try (AutoCloseable step2 = TemplateHandler.selectionScope()) {
            TemplateHandler.rememberSelection(1, Constants.TYPE_INVOICE, chosen);
            Template reused1 = TemplateHandler.loadTemplate(1, Constants.TYPE_INVOICE);
            Template reused2 = TemplateHandler.loadTemplate(1, Constants.TYPE_INVOICE);
            assertEquals(chosen.__getIDS(), reused1.__getIDS());
            assertEquals(chosen.__getIDS(), reused2.__getIDS());
        }
        assertEquals(1, prompts.get(), "Preselected template carried via rememberSelection must not re-prompt");
    }

    @Test
    void exportProgressAutomaticallyScopesTemplateSelection() throws Exception {
        initDbWithTwoInvoiceTemplates();
        AtomicInteger prompts = new AtomicInteger();
        TemplateHandler.chooser = candidates -> {
            prompts.incrementAndGet();
            return candidates.get(1);
        };

        AtomicReference<Template> r1 = new AtomicReference<>();
        AtomicReference<Template> r2 = new AtomicReference<>();
        AtomicReference<Template> r3 = new AtomicReference<>();
        AtomicReference<Throwable> error = new AtomicReference<>();

        ExportProgress.run("Test Export", () -> {
            r1.set(TemplateHandler.loadTemplate(1, Constants.TYPE_INVOICE));
            r2.set(TemplateHandler.loadTemplate(1, Constants.TYPE_INVOICE));
            r3.set(TemplateHandler.loadTemplate(1, Constants.TYPE_INVOICE));
            return r1.get();
        }, (res, failure) -> error.set(failure));

        assertNull(error.get());
        assertNotNull(r1.get());
        assertEquals(r1.get().__getIDS(), r2.get().__getIDS());
        assertEquals(r1.get().__getIDS(), r3.get().__getIDS());
        assertEquals(1, prompts.get(), "ExportProgress must keep a single template choice for the whole export");
    }

    @Test
    void silentPopupAndGetCachedTemplateDoNotPrompt() throws Exception {
        initDbWithTwoInvoiceTemplates();
        AtomicInteger prompts = new AtomicInteger();
        TemplateHandler.chooser = candidates -> {
            prompts.incrementAndGet();
            return candidates.get(0);
        };

        assertTrue(TemplateHandler.ensureLoaded(1L, Constants.TYPE_INVOICE));
        assertNull(TemplateHandler.getCachedTemplate(1, Constants.TYPE_INVOICE));
        assertEquals(0, prompts.get(), "ensureLoaded and getCachedTemplate must not prompt");

        Template silent = Popup.silently(() -> TemplateHandler.loadTemplate(1, Constants.TYPE_INVOICE));
        assertNotNull(silent);
        assertEquals(0, prompts.get(), "Popup.silently must suppress template chooser prompt");
    }
}
