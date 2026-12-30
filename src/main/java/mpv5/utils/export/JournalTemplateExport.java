/*
 *  This file is part of YaBS.
 *
 *      YaBS is free software: you can redistribute it and/or modify
 *      it under the terms of the GNU General Public License as published by
 *      the Free Software Foundation, either version 3 of the License, or
 *      (at your option) any later version.
 *
 *      YaBS is distributed in the hope that it will be useful,
 *      but WITHOUT ANY WARRANTY; without even the implied warranty of
 *      MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *      GNU General Public License for more details.
 *
 *      You should have received a copy of the GNU General Public License
 *      along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package mpv5.utils.export;

import java.io.File;
import java.math.BigDecimal;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.NodataFoundException;
import mpv5.db.objects.Template;
import mpv5.db.objects.User;
import mpv5.globals.Constants;
import mpv5.globals.Messages;
import mpv5.handler.FirstStartSetup;
import mpv5.handler.TemplateHandler;
import mpv5.ui.dialogs.DialogForFile;
import mpv5.ui.dialogs.Popup;
import mpv5.ui.panels.PreviewWaiter;
import mpv5.utils.date.DateConverter;
import mpv5.utils.jobs.Job;
import mpv5.utils.jobs.Waiter;
import mpv5.utils.models.MPTableModel;
import mpv5.utils.numberformat.FormatNumber;

/**
 * Shared helper for exporting list/report views and detail sheets (receipt
 * list, contact list, product/BOM list, warehouse stock &amp; movements, sales
 * statistics, expenses, revenues) using their dedicated ODT templates for PDF
 * preview, printing, PDF save, and ODT save.
 */
public final class JournalTemplateExport {

    private JournalTemplateExport() {
    }

    /**
     * Loads the user's template for {@code templateType}. If an existing
     * installation does not yet have the bundled demo template for that type,
     * imports it automatically and retries.
     */
    public static Template resolveTemplate(int templateType) {
        User user = User.getCurrentUser();
        long userGroup = Long.valueOf(user.__getGroupsids());
        Template tpl = TemplateHandler.ensureLoaded(userGroup, templateType)
                ? TemplateHandler.loadTemplate(userGroup, templateType) : null;
        if (tpl == null && FirstStartSetup.ensureBundledDemoTemplate(user, templateType)) {
            tpl = TemplateHandler.ensureLoaded(userGroup, templateType)
                    ? TemplateHandler.loadTemplate(userGroup, templateType) : null;
        }
        if (tpl == null && templateType != Constants.TYPE_JOURNAL) {
            if (TemplateHandler.ensureLoaded(userGroup, Constants.TYPE_JOURNAL)) {
                tpl = TemplateHandler.loadTemplate(userGroup, Constants.TYPE_JOURNAL);
            }
        }
        if (tpl == null) {
            Popup.notice(Messages.NO_TEMPLATE_LOADED + " (" + user + ")"); //NOI18N
        }
        return tpl;
    }

    public static Template resolveTemplate() {
        return resolveTemplate(Constants.TYPE_JOURNAL);
    }

    /**
     * Populates a dedicated report/detail template with {@code report.*} fields
     * and optional {@code xtable1} rows (pass {@code null} for detail sheets
     * without a table).
     */
    public static void populateReport(Template tpl, String contextTitle,
            Map<String, Object> fields, List<Object[]> rows) {
        TreeMap<String, Object> map = new TreeMap<String, Object>();
        if (fields != null) {
            for (Map.Entry<String, Object> e : fields.entrySet()) {
                map.put(e.getKey(), safe(e.getValue()));
            }
        }
        map.putIfAbsent("report.datenow", DateConverter.getDefDateString(new Date())); //NOI18N
        map.putIfAbsent("report.user", safe(User.getCurrentUser().__getCname())); //NOI18N
        tpl.injectData(map);
        tpl.setContextName(safe(contextTitle));
        if (rows != null) {
            tpl.injectTable(ODTFile2.KEY_TABLE + "1", new MPTableModel(rows.toArray(new Object[0][]))); //NOI18N
        }
    }

    public static String money(BigDecimal v) {
        return FormatNumber.formatLokalCurrency(v == null ? BigDecimal.ZERO : v);
    }

    public static String dec(BigDecimal v) {
        return v == null ? "" : FormatNumber.formatDezimal(v);
    }

    public static void preview(Template tpl) {
        PreviewWaiter pr = new PreviewWaiter();
        Export.createFileWithProgress(() -> tpl, null, pr);
    }

    public static void print(Template tpl, String filePrefix) {
        Export.print(tpl, null, safeFilePrefix(filePrefix) + "-" + DateConverter.getTodayFileDate()); //NOI18N
    }

    public static void exportFile(Template tpl, boolean pdf, String filePrefix) {
        String ext = pdf ? "pdf" : "odt"; //NOI18N
        DialogForFile dialog = new DialogForFile(DialogForFile.FILES_ONLY,
                safeFilePrefix(filePrefix) + "-" + DateConverter.getTodayFileDate() + "." + ext); //NOI18N
        if (!dialog.saveFile()) {
            return;
        }
        File target = dialog.getFile();
        if (!target.getName().toLowerCase().endsWith("." + ext)) { //NOI18N
            target = new File(target.getParentFile(), target.getName() + "." + ext); //NOI18N
        }
        Waiter pr = Export.wait(target);
        if (pdf) {
            Export.createFileWithProgress(() -> tpl, null, pr);
        } else {
            ExportProgress.execute(safe(filePrefix) + " ODT", Messages.EXPORT_STEP_FIELDS,
                    () -> new Job(Export.sourceFile(tpl, null), pr), Messages.EXPORT_STEP_OPEN);
        }
    }

    public static String lookupName(Context ctx, int id) {
        if (id <= 0) {
            return "";
        }
        try {
            return safe(DatabaseObject.getObject(ctx, id).__getCname());
        } catch (NodataFoundException ignored) {
            return "";
        }
    }

    public static String safe(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static String safeFilePrefix(String s) {
        if (s == null || s.trim().isEmpty()) {
            return "export"; //NOI18N
        }
        return s.trim().replaceAll("[^A-Za-z0-9._-]+", "-"); //NOI18N
    }
}
