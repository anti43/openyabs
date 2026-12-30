/*
 This file is part of YaBS.

 YaBS is free software: you can redistribute it and/or modify
 it under the terms of the GNU General Public License as published by
 the Free Software Foundation, either version 3 of the License, or
 (at your option) any later version.

 YaBS is distributed in the hope that it will be useful,
 but WITHOUT ANY WARRANTY; without even the implied warranty of
 MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 GNU General Public License for more details.

 You should have received a copy of the GNU General Public License
 along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package mpv5.ui.toolbars;

import java.awt.Color;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.QueryHandler;
import mpv5.db.objects.Favourite;
import mpv5.db.objects.User;
import mpv5.globals.Messages;
import mpv5.logging.Log;
import mpv5.ui.dialogs.Popup;
import mpv5.ui.panels.ChangeNotApprovedException;
import mpv5.ui.panels.DataPanel;
import mpv5.ui.panels.ExportablePanel;

/**
 * The actions on the record shown in a view (save, delete, print ...), used
 * by the classic toolbar ({@link DataPanelTB}) and the command bar of the
 * modern views ({@link ModernCommandBar}), so both behave the same.
 */
public final class RecordActions {

    private RecordActions() {
    }

    /**
     * Saves the record of the view
     *
     * @param view
     */
    public static void save(DataPanel view) {
        saveInternal(view);
    }

    /**
     * Saves pending changes of an invoice/item view before exporting it to a
     * PDF or file (PDF, ODT, preview, print, mail, e-invoice, GoBD
     * finalization). Locked or read-only records are not saved.
     *
     * @param view
     * @return true if the record exists and is ready to be exported, false if
     * saving failed or was cancelled
     */
    public static boolean saveBeforeExport(DataPanel view) {
        if (view == null) {
            return false;
        }
        DatabaseObject dato = view.getDataOwner();
        if (dato == null) {
            return false;
        }
        if (view.getLockedDocument() != null || view.isContentLocked() || dato.isReadOnly()) {
            return dato.isExisting();
        }
        if (dato instanceof mpv5.db.objects.Item
                && (!dato.isExisting() || isPendingCopy(view) || view.hasUnsavedChanges())) {
            if (dato.isExisting() && !isPendingCopy(view)
                    && User.getCurrentUser() != null && !User.getCurrentUser().isDefault()
                    && !mpv5.usermanagement.MPSecurityManager.check(dato.getContext(), mpv5.usermanagement.MPSecurityManager.EDIT)) {
                return true;
            }
            return saveInternal(view) && view.getDataOwner() != null && view.getDataOwner().isExisting();
        }
        return dato.isExisting();
    }

    private static boolean saveInternal(DataPanel view) {
        if (view == null) {
            return false;
        }
        if (isPendingCopy(view)) {
            return saveCopy(view);
        }
        try {
            DatabaseObject dato = view.getDataOwner();
            if (dato == null) {
                return false;
            }
            view.actionBeforeSave();
            if (dato.getPanelData(view) && dato.save()) {
                try {
                    view.actionAfterSave();
                    view.setDataOwner(dato, true);
                } catch (Exception e) {
                    Log.Debug(RecordActions.class, e);
                }
                return true;
            } else {
                view.showRequiredFields();
                return false;
            }
        } catch (ChangeNotApprovedException ex) {
            Log.Debug(RecordActions.class, ex.getMessage());
            return false;
        }
    }

    /**
     * Saves the data of the view as a new record
     *
     * @param view
     */
    public static void saveAsNew(DataPanel view) {
        DatabaseObject dato = view.getDataOwner();
        if (dato == null || !mpv5.usermanagement.MPSecurityManager.check(dato.getContext(), mpv5.usermanagement.MPSecurityManager.CREATE_OR_DELETE)) {
            mpv5.YabsViewProxy.instance().addMessage(Messages.SECURITYMANAGER_DENIED.toString(), Color.RED);
            return;
        }
        int oldId = dato.__getIDS();
        boolean oldReadOnly = dato.isReadOnly();
        boolean d = dato.getPanelData(view);
        dato.setIDS(-1);
        dato.ReadOnly(false);
        view.actionBeforeCreate();
        if (d && dato.save()) {
            try {
                view.setContentLocked(false);
                view.actionAfterCreate();
                view.setDataOwner(dato, true);
            } catch (Exception e) {
                Log.Debug(RecordActions.class, e);
            }
        } else {
            dato.setIDS(oldId);
            dato.ReadOnly(oldReadOnly);
            view.showRequiredFields();
        }
    }

    private static final String COPY_OF = "yabs.copyOf";
    /**
     * the copy was opened in its own tab
     */
    private static final String COPY_TAB = "yabs.copyTab";

    /**
     * Turns the shown record into a copy: a new record, not saved yet. Saving
     * creates it, {@link #revert(DataPanel)} shows the original again.
     *
     * @param view
     * @return true if the view shows a copy now
     */
    public static boolean createCopy(DataPanel view) {
        DatabaseObject dato = view.getDataOwner();
        if (dato == null || !dato.isExisting() || !(view instanceof javax.swing.JComponent)) {
            return false;
        }
        //the fields as shown (also not yet saved changes) go into the copy
        if (!dato.getPanelData(view)) {
            view.showRequiredFields();
            return false;
        }
        int original = dato.__getIDS();
        String name = dato.__getCname();
        dato.setIDS(-1);
        //a new record: never locked
        dato.ReadOnly(false);
        view.actionBeforeCreate();
        ((javax.swing.JComponent) view).putClientProperty(COPY_OF, new Object[]{original, name, dato});
        view.setPluginBanner(null);
        view.setPluginBadge(null);
        view.setContentLocked(false);
        view.setLockedDocument(null);
        mpv5.plugin.ExtensionManager.instance().fireView(view);
        return true;
    }

    /**
     * Opens a copy of the (saved) record in a new tab, as new record not
     * saved yet; the record stays open in its own tab
     *
     * @param view
     */
    public static void copyInNewTab(DataPanel view) {
        DatabaseObject dato = view.getDataOwner();
        if (dato == null || !dato.isExisting()) {
            return;
        }
        DataPanel copy = null;
        try {
            //an own instance (getObject may return the cached one, which the open tab uses)
            DatabaseObject fresh = DatabaseObject.getObject(dato.getContext());
            fresh.fetchDataOf(dato.__getIDS());
            copy = mpv5.YabsViewProxy.instance().addTab(fresh, true);
        } catch (Exception e) {
            Log.Debug(RecordActions.class, e);
        }
        if (copy == null || copy == view) {
            //no main window (e.g. a view in its own window): copy in place
            createCopy(view);
            return;
        }
        final DataPanel target = copy;
        javax.swing.SwingUtilities.invokeLater(() -> {
            if (createCopy(target)) {
                //the copy has its own tab: discarding it closes the tab
                ((javax.swing.JComponent) target).putClientProperty(COPY_TAB, Boolean.TRUE);
                tabTitle((java.awt.Component) target, String.format(mpv5.globals.Messages.COPY_TAB.toString(), mpv5.ui.frames.MPView.tabName(dato)));
            }
        });
    }

    private static void tabTitle(java.awt.Component view, String title) {
        java.awt.Component child = view;
        java.awt.Container parent = view.getParent();
        while (parent != null && !(parent instanceof javax.swing.JTabbedPane)) {
            child = parent;
            parent = parent.getParent();
        }
        if (parent != null) {
            javax.swing.JTabbedPane tabs = (javax.swing.JTabbedPane) parent;
            int i = tabs.indexOfComponent(child);
            if (i >= 0) {
                tabs.setTitleAt(i, title);
                tabs.setSelectedIndex(i);
            }
        }
    }

    /**
     * @param view
     * @return true if the view shows a copy which is not saved yet
     */
    public static boolean isPendingCopy(DataPanel view) {
        if (!(view instanceof javax.swing.JComponent)) {
            return false;
        }
        Object o = ((javax.swing.JComponent) view).getClientProperty(COPY_OF);
        if (o != null && (view.getDataOwner() == null || view.getDataOwner().isExisting()
                || view.getDataOwner() != ((Object[]) o)[2])) {
            //saved meanwhile (e.g. by adding a file), or another record is shown
            ((javax.swing.JComponent) view).putClientProperty(COPY_OF, null);
            return false;
        }
        return o != null;
    }

    /**
     * @param view
     * @return the name of the original of a pending copy, else null
     */
    public static String copyOf(DataPanel view) {
        if (!isPendingCopy(view)) {
            return null;
        }
        return String.valueOf(((Object[]) ((javax.swing.JComponent) view).getClientProperty(COPY_OF))[1]);
    }

    private static boolean saveCopy(DataPanel view) {
        DatabaseObject dato = view.getDataOwner();
        if (dato != null && dato.getPanelData(view) && dato.save()) {
            ((javax.swing.JComponent) view).putClientProperty(COPY_OF, null);
            try {
                view.actionAfterCreate();
                view.setDataOwner(dato, true);
            } catch (Exception e) {
                Log.Debug(RecordActions.class, e);
            }
            return true;
        } else {
            view.showRequiredFields();
            return false;
        }
    }

    /**
     * Discards the changes: shows the saved record again
     *
     * @param view
     */
    public static void revert(DataPanel view) {
        DatabaseObject dato = view.getDataOwner();
        if (isPendingCopy(view)) {
            Object[] o = (Object[]) ((javax.swing.JComponent) view).getClientProperty(COPY_OF);
            ((javax.swing.JComponent) view).putClientProperty(COPY_OF, null);
            if (Boolean.TRUE.equals(((javax.swing.JComponent) view).getClientProperty(COPY_TAB))) {
                //a copy in its own tab: discarding closes the tab (the original is open in its tab)
                ((javax.swing.JComponent) view).putClientProperty(COPY_TAB, null);
                mpv5.YabsViewProxy.instance().removeTab(view);
                return;
            }
            //a copy in place: the original again
            try {
                view.setDataOwner(DatabaseObject.getObject(dato.getContext(), (Integer) o[0]), true);
            } catch (Exception e) {
                Log.Debug(RecordActions.class, e);
            }
            return;
        }
        if (dato.isExisting()) {
            dato.getPanelData(view);
            dato.reset();
            view.setDataOwner(dato, true);
        }
    }

    /**
     * Deletes the record after asking
     *
     * @param view
     */
    public static void delete(DataPanel view) {
        if (isPendingCopy(view) || view.isContentLocked() || view.isStatusLocked()) {
            //nothing saved to delete (also the shortcut), or locked by plugin/status
            return;
        }
        DatabaseObject dato = view.getDataOwner();
        if (dato instanceof mpv5.db.objects.Contact && dato.isExisting()) {
            //a contact with documents which must be kept is blocked instead (GDPR, retention)
            mpv5.ui.dialogs.ContactPrivacyDialog.Result r = mpv5.ui.dialogs.ContactPrivacyDialog.delete(
                    view instanceof java.awt.Component ? (java.awt.Component) view : null, (mpv5.db.objects.Contact) dato);
            if (r == mpv5.ui.dialogs.ContactPrivacyDialog.Result.DELETED) {
                closeOrResetAfterDelete(view, dato);
            } else if (r == mpv5.ui.dialogs.ContactPrivacyDialog.Result.BLOCKED) {
                try {
                    view.setDataOwner(DatabaseObject.getObject(dato.getContext(), dato.__getIDS(), true), true);
                } catch (Exception e) {
                    Log.Debug(RecordActions.class, e);
                }
                view.refresh();
            }
            return;
        }
        //lists what is deleted with the record before asking
        if (dato.isExisting() && mpv5.ui.dialogs.DeleteConfirmDialog.confirm(
                view instanceof java.awt.Component ? (java.awt.Component) view : null, dato)) {
            dato.getPanelData(view);
            if (dato.delete()) {
                closeOrResetAfterDelete(view, dato);
            }
        }
    }

    /**
     * Closes the tab of a deleted record so deleting an order/invoice/contact
     * does not morph the tab into a blank new Invoice form. Falls back to
     * resetting the panel (preserving Item type) when the panel is not hosted
     * inside a tabbed pane.
     */
    static void closeOrResetAfterDelete(DataPanel view, DatabaseObject dato) {
        if (view instanceof java.awt.Component) {
            java.awt.Container tabsBefore = javax.swing.SwingUtilities.getAncestorOfClass(
                    javax.swing.JTabbedPane.class, (java.awt.Component) view);
            if (tabsBefore != null) {
                mpv5.YabsViewProxy.instance().removeTab(view);
                if (javax.swing.SwingUtilities.getAncestorOfClass(
                        javax.swing.JTabbedPane.class, (java.awt.Component) view) == null) {
                    return;
                }
            }
        }
        view.refresh();
        DatabaseObject blank = DatabaseObject.getObject(dato.getContext());
        if (blank instanceof mpv5.db.objects.Item && dato instanceof mpv5.db.objects.Item) {
            ((mpv5.db.objects.Item) blank).setInttype(((mpv5.db.objects.Item) dato).__getInttype());
        }
        view.setDataOwner(blank, true);
    }

    /**
     * Locks the record for the current user
     *
     * @param view
     * @return true if locked
     */
    public static boolean lock(DataPanel view) {
        DatabaseObject dato = view.getDataOwner();
        if (dato == null) {
            return false;
        }
        if (User.getCurrentUser().isDefault()) {
            Popup.notice(Messages.DEFAULT_USER);
        } else if (dato.isExisting()) {
            if (dato.isLockedByMe() || dato.lock()) {
                Popup.notice(dato.toString() + Messages.LOCKED);
                return true;
            } else if (dato.hasLockConflict()) {
                //another user holds the lock: read-only now
                Popup.notice(String.format(Messages.LOCKED_BY_USER.toString(), dato.getLockHolder().display()));
                fireLockChanged(view);
            } else {
                Popup.notice(Messages.LOCK_FAILED);
            }
        } else {
            Popup.notice(Messages.NOT_SAVED_YET);
        }
        return false;
    }

    /**
     * Releases the lock of the current user on the record
     *
     * @param view
     * @return true if the record is not locked by the current user any more
     */
    public static boolean unlock(DataPanel view) {
        DatabaseObject dato = view.getDataOwner();
        if (dato == null || !dato.isLockedByMe()) {
            return true;
        }
        dato.release();
        Popup.notice(dato.toString() + Messages.UNLOCKED);
        fireLockChanged(view);
        return !dato.isLockedByMe();
    }

    /**
     * Locks the record, or releases the lock if the current user holds it
     *
     * @param view
     * @return true if the record is locked by the current user now
     */
    public static boolean toggleLock(DataPanel view) {
        DatabaseObject dato = view.getDataOwner();
        if (dato != null && dato.isLockedByMe()) {
            unlock(view);
            return false;
        }
        boolean locked = lock(view);
        fireLockChanged(view);
        return locked;
    }

    /**
     * Property of a view, fired when the lock of its record changed
     */
    public static final String PROPERTY_LOCK = "yabs.recordLock";

    private static void fireLockChanged(DataPanel view) {
        if (view instanceof javax.swing.JComponent) {
            ((javax.swing.JComponent) view).putClientProperty(PROPERTY_LOCK, Long.valueOf(System.nanoTime()));
        }
    }

    /**
     * The view is closed (its tab removed): releases the lock of its record,
     * unless another tab shows the same record
     *
     * @param view
     * @param tabs the tabs of the view (may be null)
     */
    public static void releaseOnClose(DataPanel view, javax.swing.JTabbedPane tabs) {
        try {
            DatabaseObject dato = view == null ? null : view.getDataOwner();
            if (dato == null || !dato.isLockedByMe()) {
                return;
            }
            if (tabs != null) {
                for (int i = 0; i < tabs.getTabCount(); i++) {
                    java.awt.Component c = tabs.getComponentAt(i);
                    if (c instanceof javax.swing.JScrollPane) {
                        c = ((javax.swing.JScrollPane) c).getViewport().getView();
                    }
                    if (c != view && c instanceof DataPanel && sameRecord(((DataPanel) c).getDataOwner(), dato)) {
                        DatabaseObject other = ((DataPanel) c).getDataOwner();
                        if (other == dato) {
                            //the same object in another tab: it keeps the lock
                            return;
                        }
                    }
                }
            }
            dato.release();
        } catch (Exception e) {
            Log.Debug(RecordActions.class, e);
        }
    }

    private static boolean sameRecord(DatabaseObject a, DatabaseObject b) {
        return a != null && b != null && a.isExisting() && b.isExisting()
                && a.getDbIdentity().equals(b.getDbIdentity()) && a.__getIDS().intValue() == b.__getIDS().intValue();
    }

    /**
     * Follows the record shown by a view (for its toolbar): when the view
     * shows another record, the lock of the former record is released and the
     * new one is checked against the lock table (read-only if another user
     * holds the lock; with auto lock it is locked for the current user)
     */
    public static final class LockTracker {

        private DatabaseObject shown;
        private String shownKey;

        /**
         * @param view
         * @return false if the record shown is locked by another user
         */
        public synchronized boolean update(DataPanel view) {
            DatabaseObject owner = view == null ? null : view.getDataOwner();
            String key = keyOf(owner);
            if (owner == shown && java.util.Objects.equals(key, shownKey)) {
                return owner == null || !owner.hasLockConflict();
            }
            DatabaseObject former = shown;
            shown = owner;
            shownKey = key;
            if (former != null && former != owner) {
                //the view does not show the former record any more
                releaseUnlessShown(former, view);
            }
            if (owner != null && key != null) {
                owner.prepareForEditing();
                return !owner.hasLockConflict();
            }
            return true;
        }

        private static void releaseUnlessShown(DatabaseObject former, DataPanel view) {
            if (!former.isLockedByMe()) {
                return;
            }
            javax.swing.JTabbedPane tabs = tabsOf(view);
            if (tabs != null) {
                for (int i = 0; i < tabs.getTabCount(); i++) {
                    java.awt.Component c = tabs.getComponentAt(i);
                    if (c instanceof javax.swing.JScrollPane) {
                        c = ((javax.swing.JScrollPane) c).getViewport().getView();
                    }
                    if (c instanceof DataPanel && ((DataPanel) c).getDataOwner() == former) {
                        return;
                    }
                }
            }
            former.release();
        }

        private static javax.swing.JTabbedPane tabsOf(DataPanel view) {
            if (view instanceof java.awt.Component) {
                return (javax.swing.JTabbedPane) javax.swing.SwingUtilities.getAncestorOfClass(javax.swing.JTabbedPane.class, (java.awt.Component) view);
            }
            return null;
        }

        private static String keyOf(DatabaseObject o) {
            if (o == null || !o.isExisting() || !Context.isLockable(o.getContext())) {
                return null;
            }
            return o.getDbIdentity() + "@" + o.__getIDS();
        }
    }

    /**
     * Prints the record and notes it in the history
     *
     * @param view
     */
    public static void print(DataPanel view) {
        if (printLockedDocument(view)) {
            return;
        }
        if (saveBeforeExport(view)) {
            DatabaseObject dato = view.getDataOwner();
            view.print();
            final String fmessage = Messages.PRINTED + dato.__getCname();
            final String fdbid = dato.getDbIdentity();
            final int fids = dato.__getIDS();
            final int fgids = dato.__getGroupsids();
            new Thread(() -> QueryHandler.instanceOf().clone(Context.getHistory()).insertHistoryItem(
                    fmessage, User.getCurrentUser().__getCname(), fdbid, fids, fgids)).start();
        }
    }

    /**
     * @param view
     */
    public static void mail(DataPanel view) {
        if (saveBeforeExport(view)) {
            view.mail();
        }
    }

    /**
     * @param view
     */
    public static void pdf(DataPanel view) {
        if (openLockedPdf(view)) {
            return;
        }
        if (view instanceof ExportablePanel && (saveBeforeExport(view) || view.getDataOwner() == null)) {
            ((ExportablePanel) view).pdf();
        }
    }

    /**
     * The record as PDF in the preview window
     *
     * @param view
     */
    public static void preview(DataPanel view) {
        if (openLockedDocument(view, true)) {
            return;
        }
        if (view instanceof ExportablePanel && (saveBeforeExport(view) || view.getDataOwner() == null)) {
            ((ExportablePanel) view).preview();
        }
    }

    /**
     * Shows a single record as PDF in the preview window (used from list views
     * such as Journal and Vorgangssuche): respects locked/archived GoBD
     * documents and otherwise renders the record with its assigned/selected
     * template.
     *
     * @param owner the record to preview
     */
    public static void preview(DatabaseObject owner) {
        if (owner == null) {
            return;
        }
        mpv5.plugin.ExtensionManager.LockedDocument locked = null;
        try {
            locked = mpv5.plugin.ExtensionManager.instance().lockedDocument(owner);
        } catch (Throwable t) {
            Log.Debug(RecordActions.class, t);
        }
        if (locked != null && locked.file != null) {
            openLockedDocument(owner, locked.file, locked.provider, true);
            return;
        }
        if (owner instanceof mpv5.db.common.Templateable
                && mpv5.handler.TemplateHandler.ensureLoaded((mpv5.db.common.Templateable) owner)) {
            mpv5.ui.panels.PreviewWaiter pr = new mpv5.ui.panels.PreviewWaiter();
            pr.setDataOwner(owner);
            mpv5.utils.export.Export.createFileWithProgress(
                    () -> mpv5.handler.TemplateHandler.loadTemplate((mpv5.db.common.Templateable) owner), owner, pr);
        } else {
            Popup.notice(Messages.NO_TEMPLATE_LOADED + " (" + User.getCurrentUser() + ")");
        }
    }

    /**
     * @param view
     */
    public static void odt(DataPanel view) {
        if (openLockedDocument(view)) {
            return;
        }
        if (view instanceof ExportablePanel && (saveBeforeExport(view) || view.getDataOwner() == null)) {
            ((ExportablePanel) view).odt();
        }
    }

    /**
     * Adds the record to the temporary list (clipboard of YaBS)
     *
     * @param view
     */
    public static void copyToClipboard(DataPanel view) {
        DatabaseObject dato = view.getDataOwner();
        if (dato.isExisting()) {
            mpv5.YabsViewProxy.instance().addToClipBoard(dato);
        }
    }

    /**
     * Pastes the records of the temporary list into the view
     *
     * @param view
     */
    public static void paste(DataPanel view) {
        DatabaseObject[] items = mpv5.YabsViewProxy.instance().getClipboardItems();
        if (items != null && items.length > 0) {
            view.paste(items);
        }
    }

    /**
     * Saves the record and adds it to the favourites
     *
     * @param view
     */
    public static void addFavourite(DataPanel view) {
        DatabaseObject dato = view.getDataOwner();
        if (User.getCurrentUser().isDefault()) {
            Popup.notice(Messages.DEFAULT_USER);
        } else if (dato != null && dato.isExisting()) {
            new Favourite(dato).save();
            mpv5.YabsViewProxy.instance().reloadFavorites();
            mpv5.YabsViewProxy.instance().addMessage(Messages.ADDED_TO_FAVOURITES + dato.__getCname(), Color.GREEN);
            view.setDataOwner(dato, true);
        }
    }

    /**
     * Removes the record from the favourites
     *
     * @param view
     */
    public static void removeFavourite(DataPanel view) {
        DatabaseObject dato = view.getDataOwner();
        if (!User.getCurrentUser().isDefault() && dato != null && dato.isExisting()) {
            Favourite.removeFavourite(dato);
            mpv5.YabsViewProxy.instance().reloadFavorites();
            view.setDataOwner(dato, true);
        }
    }

    static boolean isPdfFile(java.io.File f) {
        return f != null && f.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".pdf");
    }

    private static java.io.File renderVisualDraftPdf(mpv5.db.common.Templateable owner, mpv5.db.objects.Template template) throws Exception {
        mpv5.utils.export.ExportProgress.step(Messages.EXPORT_STEP_FIELDS);
        mpv5.utils.export.Export export = (mpv5.utils.export.Export) mpv5.utils.export.Export.createFile(null, template, (DatabaseObject) owner);
        //visual printout / preview of an XML-locked invoice: never fires Activity.file or touches the archive
        export.setDraft(true);
        Exception failure = export.waitFor();
        if (failure != null) {
            throw failure;
        }
        java.io.File pdf = export.getTargetFile();
        if (pdf == null || !pdf.isFile() || pdf.length() == 0) {
            throw new java.io.IOException(Messages.ZUGFERD_PDF_FAILED + ": " + template);
        }
        return pdf;
    }

    /**
     * Prints a locked record: prints the archived PDF directly; if the archived
     * file is not a PDF (e.g. an XRechnung XML), renders a visual draft PDF
     * from the template and prints that instead of printing or opening raw XML.
     *
     * @param view
     * @return true if the record is locked (handled), false to print as usual
     */
    public static boolean printLockedDocument(DataPanel view) {
        java.io.File f = view == null ? null : view.getLockedDocument();
        if (f == null) {
            return false;
        }
        DatabaseObject owner = view.getDataOwner();
        if (!f.isFile()) {
            mpv5.plugin.ExtensionManager.LockedDocument locked = view.lockedDocumentOfPlugins();
            mpv5.utils.export.LockedDocumentCopy.offer(owner, f, locked == null ? null : locked.provider);
            return true;
        }
        String title = owner != null ? owner.__getCname() : f.getName();
        if (isPdfFile(f)) {
            mpv5.db.objects.Template cachedTemplate = owner instanceof mpv5.db.common.Templateable
                    ? mpv5.handler.TemplateHandler.getCachedTemplate((long) ((mpv5.db.common.Templateable) owner).templateGroupIds(),
                            ((mpv5.db.common.Templateable) owner).templateType())
                    : null;
            final String printer = cachedTemplate != null ? cachedTemplate.__getPrinter() : null;
            mpv5.YabsViewProxy.instance().addMessage(Messages.LOCKED_DOCUMENT_OPENED + " " + f.getPath());
            mpv5.utils.export.ExportProgress.run(Messages.EXPORT_PRINT + " " + title, () -> {
                mpv5.utils.export.ExportProgress.step(Messages.EXPORT_STEP_PRINT);
                mpv5.utils.print.PrintJob2.print(f, printer);
                return f;
            }, (printed, failure) -> {
                if (failure != null) {
                    Log.Debug(RecordActions.class, failure);
                    Popup.error(failure);
                }
            });
            return true;
        }
        //archived file is XML (never printable): print a visual PDF from the template instead
        if (owner instanceof mpv5.db.common.Templateable
                && mpv5.handler.TemplateHandler.ensureLoaded(Long.valueOf(((mpv5.db.common.Templateable) owner).templateGroupIds()),
                        ((mpv5.db.common.Templateable) owner).templateType())) {
            final mpv5.db.common.Templateable tplOwner = (mpv5.db.common.Templateable) owner;
            mpv5.YabsViewProxy.instance().addMessage(Messages.LOCKED_DOCUMENT_OPENED + " " + f.getPath());
            mpv5.utils.export.ExportProgress.run(Messages.EXPORT_PRINT + " " + title, () -> {
                mpv5.db.objects.Template resolvedTemplate = mpv5.handler.TemplateHandler.loadTemplate(
                        (long) tplOwner.templateGroupIds(), tplOwner.templateType());
                if (resolvedTemplate == null) {
                    return null;
                }
                java.io.File visualPdf = renderVisualDraftPdf(tplOwner, resolvedTemplate);
                mpv5.utils.export.ExportProgress.step(Messages.EXPORT_STEP_PRINT);
                mpv5.utils.print.PrintJob2.print(visualPdf, resolvedTemplate.__getPrinter());
                return visualPdf;
            }, (printed, failure) -> {
                if (failure != null) {
                    Log.Debug(RecordActions.class, failure);
                    Popup.error(failure);
                }
            });
            return true;
        }
        Popup.warn(Messages.PRINT_NOT_POSSIBLE + " (" + f.getName() + ")");
        return true;
    }

    /**
     * Opens the PDF for a locked record: if the archived file is a PDF, opens
     * it in the system viewer; if the archived file is XML, renders a visual
     * draft PDF in the preview window instead of opening raw XML.
     *
     * @param view
     * @return true if the record is locked (handled), false to export as usual
     */
    public static boolean openLockedPdf(DataPanel view) {
        java.io.File f = view == null ? null : view.getLockedDocument();
        if (f == null) {
            return false;
        }
        if (!f.isFile() || isPdfFile(f)) {
            return openLockedDocument(view, false);
        }
        return openLockedDocument(view, true);
    }

    /**
     * A locked record with an archived document (e.g. a finalized invoice with
     * its e-invoice): no new file is created, the archived one is opened.
     *
     * @param view
     * @return true if the view is locked with an archived document (opened, or
     * reported missing), false to create the file as usual
     */
    public static boolean openLockedDocument(DataPanel view) {
        return openLockedDocument(view, false);
    }

    /**
     * As {@link #openLockedDocument(DataPanel)}; for the preview the archived
     * PDF is shown in the preview window of YaBS. If the archived file is XML,
     * a visual draft PDF is rendered for the preview instead of opening raw
     * XML.
     *
     * @param view
     * @param inline true: a PDF in the preview window instead of the system
     * viewer
     * @return true if the record is locked (the archived file was shown)
     */
    public static boolean openLockedDocument(DataPanel view, boolean inline) {
        java.io.File f = view == null ? null : view.getLockedDocument();
        if (f == null) {
            return false;
        }
        mpv5.plugin.ExtensionManager.LockedDocument locked = view.lockedDocumentOfPlugins();
        return openLockedDocument(view.getDataOwner(), f, locked == null ? null : locked.provider, inline);
    }

    private static boolean openLockedDocument(DatabaseObject owner, java.io.File f,
            mpv5.plugin.api.LockedDocumentProvider provider, boolean inline) {
        if (f == null) {
            return false;
        }
        if (inline && f.isFile() && isPdfFile(f)) {
            mpv5.YabsViewProxy.instance().addMessage(Messages.LOCKED_DOCUMENT_OPENED + " " + f.getPath());
            mpv5.ui.dialogs.PdfPreview.show(f, owner);
        } else if (inline && f.isFile()) {
            if (owner instanceof mpv5.db.common.Templateable
                    && mpv5.handler.TemplateHandler.ensureLoaded(Long.valueOf(((mpv5.db.common.Templateable) owner).templateGroupIds()),
                            ((mpv5.db.common.Templateable) owner).templateType())) {
                final mpv5.db.common.Templateable tplOwner = (mpv5.db.common.Templateable) owner;
                final mpv5.db.objects.Template template = mpv5.handler.TemplateHandler.loadTemplate(
                        (long) tplOwner.templateGroupIds(), tplOwner.templateType());
                if (template != null) {
                    mpv5.YabsViewProxy.instance().addMessage(Messages.LOCKED_DOCUMENT_OPENED + " " + f.getPath());
                    mpv5.utils.export.ExportProgress.run(Messages.ACTION_PREVIEW + " " + owner.__getCname(),
                            () -> renderVisualDraftPdf(tplOwner, template),
                            (visualPdf, failure) -> {
                                if (visualPdf != null) {
                                    mpv5.ui.dialogs.PdfPreview.show(visualPdf, owner);
                                } else if (failure != null) {
                                    Log.Debug(RecordActions.class, failure);
                                    Popup.error(failure);
                                }
                            });
                    return true;
                }
            }
            Popup.notice(Messages.NO_TEMPLATE_LOADED + " (" + User.getCurrentUser() + ")");
        } else if (f.isFile()) {
            mpv5.YabsViewProxy.instance().addMessage(Messages.LOCKED_DOCUMENT_OPENED + " " + f.getPath());
            mpv5.utils.files.FileDirectoryHandler.open(f);
        } else {
            //the original is gone: never a new original, at most a duplicate stamped as a copy
            mpv5.utils.export.LockedDocumentCopy.offer(owner, f, provider);
        }
        return true;
    }
}
