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
package mpv5.utils.export;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.DatabaseSearch;
import mpv5.db.common.NodataFoundException;
import mpv5.db.common.QueryCriteria;
import mpv5.db.common.QueryHandler;
import mpv5.db.objects.Item;
import mpv5.db.objects.Template;
import mpv5.db.objects.User;
import mpv5.globals.Constants;
import mpv5.globals.Messages;
import mpv5.handler.TemplateHandler;
import mpv5.logging.Log;
import mpv5.utils.files.FileDirectoryHandler;

/**
 * An optional additional or dependent document that can be attached alongside
 * the primary receipt when sending an e-mail (e.g. delivery note, order
 * confirmation, linked order/offer/invoice/credit note, or files attached to
 * the receipt). Selection defaults to unchecked and is remembered per user by
 * document category ({@link #getPreferenceKey()}).
 */
public class MailAdditionalAttachment {

    public static final String PREF_PREFIX = "org.openyabs.uiproperty";
    public static final String PREF_KEY_PREFIX = "mailattach.";

    private static final Context[] ALL_ITEM_CONTEXTS = {
        Context.getOffer(),
        Context.getOrder(),
        Context.getConfirmation(),
        Context.getDelivery(),
        Context.getInvoice(),
        Context.getPartPayment(),
        Context.getDeposit(),
        Context.getCredit()
    };

    private static final Context[] BILL_CONTEXTS = {
        Context.getInvoice(),
        Context.getPartPayment(),
        Context.getDeposit(),
        Context.getCredit()
    };

    private final String preferenceKey;
    private final String typeLabel;
    private final String label;
    private final String tooltip;
    private final Callable<File> resolver;
    private boolean selected;
    private File resolvedFile;

    public MailAdditionalAttachment(String preferenceKey, String typeLabel, String label, String tooltip,
            boolean selected, Callable<File> resolver) {
        this.preferenceKey = preferenceKey;
        this.typeLabel = typeLabel == null ? "" : typeLabel;
        this.label = label == null ? "" : label;
        this.tooltip = tooltip == null ? "" : tooltip;
        this.selected = selected;
        this.resolver = resolver;
    }

    /**
     * @return category key used to persist the per-user selection preference
     */
    public String getPreferenceKey() {
        return preferenceKey;
    }

    /**
     * @return short document type label (e.g. "Delivery note", "Order", "File attachment")
     */
    public String getTypeLabel() {
        return typeLabel;
    }

    /**
     * @return display label for the checkbox
     */
    public String getLabel() {
        return label;
    }

    /**
     * @return optional tooltip text
     */
    public String getTooltip() {
        return tooltip;
    }

    public boolean isSelected() {
        return selected;
    }

    public void setSelected(boolean selected) {
        this.selected = selected;
    }

    /**
     * Lazily renders or retrieves the attachment file (cached once created).
     *
     * @return the file to attach, or null if it could not be created
     * @throws Exception if rendering or file retrieval fails
     */
    public File resolve() throws Exception {
        if (resolvedFile != null && resolvedFile.isFile()) {
            return resolvedFile;
        }
        if (resolver == null) {
            return null;
        }
        resolvedFile = resolver.call();
        return resolvedFile;
    }

    /**
     * @param preferenceKey category key (e.g. {@code "template_11"} or {@code "item_1"})
     * @return true if the current user previously chose to include this
     * document category; false by default
     */
    public static boolean isPreferred(String preferenceKey) {
        if (preferenceKey == null || preferenceKey.isEmpty()) {
            return false;
        }
        try {
            User u = User.getCurrentUser();
            if (u == null || u.getProperties() == null) {
                return false;
            }
            return u.getProperties().getProperty(PREF_PREFIX, PREF_KEY_PREFIX + preferenceKey);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Persists the user's selection preference for the given document category.
     *
     * @param preferenceKey category key
     * @param selected whether this category should be pre-selected next time
     */
    public static void savePreference(String preferenceKey, boolean selected) {
        if (preferenceKey == null || preferenceKey.isEmpty()) {
            return;
        }
        try {
            User u = User.getCurrentUser();
            if (u != null) {
                u.setPropertyAndSave(PREF_PREFIX + "$" + PREF_KEY_PREFIX + preferenceKey, String.valueOf(selected));
            }
        } catch (RuntimeException e) {
            Log.Debug(MailAdditionalAttachment.class, e);
        }
    }

    /**
     * Saves the per-user preference for every category present in {@code extras}.
     * A category is saved as true if at least one attachment with that key is
     * selected, false otherwise.
     *
     * @param extras the optional attachments shown in the dialog
     */
    public static void savePreferences(List<MailAdditionalAttachment> extras) {
        if (extras == null || extras.isEmpty()) {
            return;
        }
        Map<String, Boolean> byKey = new LinkedHashMap<String, Boolean>();
        for (MailAdditionalAttachment extra : extras) {
            String key = extra.getPreferenceKey();
            if (key == null || key.isEmpty()) {
                continue;
            }
            boolean current = Boolean.TRUE.equals(byKey.get(key));
            byKey.put(key, current || extra.isSelected());
        }
        for (Map.Entry<String, Boolean> entry : byKey.entrySet()) {
            savePreference(entry.getKey(), entry.getValue());
        }
    }

    /**
     * Resolves all selected optional attachments to files.
     *
     * @param extras the optional attachments
     * @return resolved files for the selected entries (never null)
     * @throws Exception if rendering or retrieving a selected file fails
     */
    public static List<File> resolveSelected(List<MailAdditionalAttachment> extras) throws Exception {
        List<File> files = new ArrayList<File>();
        if (extras == null) {
            return files;
        }
        for (MailAdditionalAttachment extra : extras) {
            if (extra.isSelected()) {
                File f = extra.resolve();
                if (f != null && f.isFile()) {
                    files.add(f);
                }
            }
        }
        return files;
    }

    /**
     * Discovers optional additional and dependent documents for the given
     * database object (receipt):
     * <ol>
     * <li>Template-based documents for the same receipt (delivery note, order
     * confirmation) if a matching template is loaded</li>
     * <li>Linked/dependent receipts (referenced order, sibling or child
     * documents via {@code reforderids}, {@code refinvoiceids}, or
     * {@code finalinvoiceids}) that have a loaded template</li>
     * <li>Files attached directly to the receipt ({@code filestoitems})</li>
     * </ol>
     *
     * @param dataOwner the receipt being mailed
     * @return list of optional attachments (never null)
     */
    public static List<MailAdditionalAttachment> discover(DatabaseObject dataOwner) {
        List<MailAdditionalAttachment> result = new ArrayList<MailAdditionalAttachment>();
        if (!(dataOwner instanceof Item) || !dataOwner.isExisting()) {
            return result;
        }
        final Item item = (Item) dataOwner;
        final long group = item.templateGroupIds();

        // 1. Additional template views of this receipt (Delivery note, Order confirmation)
        addTemplateVariant(result, item, group, Constants.TYPE_DELIVERY_NOTE);
        addTemplateVariant(result, item, group, Constants.TYPE_ORDER_CONFIRMATION);

        // 2. Dependent / linked receipts in the database
        Map<Integer, Item> linked = findLinkedItems(item);
        for (final Item dep : linked.values()) {
            final long depGroup = dep.templateGroupIds();
            final int depType = dep.__getInttype();
            if (!TemplateHandler.isLoaded(Long.valueOf(depGroup), depType)) {
                continue;
            }
            String key = "item_" + depType;
            String typeName = Item.getTypeString(depType);
            String display = formatItemLabel(typeName, dep);
            String tip = dep.__getDescription() != null && !dep.__getDescription().trim().isEmpty()
                    ? display + " \u2013 " + dep.__getDescription().trim()
                    : display;
            result.add(new MailAdditionalAttachment(
                    key,
                    typeName,
                    display,
                    tip,
                    isPreferred(key),
                    () -> renderPdf(dep, TemplateHandler.loadTemplate(depGroup, depType))));
        }

        // 3. Files attached directly to this receipt
        addAttachedFiles(result, item);

        return result;
    }

    private static void addTemplateVariant(List<MailAdditionalAttachment> result, final Item item,
            final long group, final int templateType) {
        if (item.__getInttype() == templateType) {
            return;
        }
        if (!TemplateHandler.isLoaded(Long.valueOf(group), templateType)) {
            return;
        }
        String key = "template_" + templateType;
        String typeName = TemplateHandler.getName(templateType);
        String num = item.__getCnumber() == null ? "" : item.__getCnumber().trim();
        String display = num.isEmpty() ? typeName : typeName + " (" + num + ")";
        result.add(new MailAdditionalAttachment(
                key,
                typeName,
                display,
                display,
                isPreferred(key),
                () -> renderPdf(item, TemplateHandler.loadTemplate(group, templateType))));
    }

    private static Map<Integer, Item> findLinkedItems(Item item) {
        Map<Integer, Item> linked = new LinkedHashMap<Integer, Item>();
        int selfId = item.__getIDS();

        // Referenced order and sibling documents of the same order
        Integer refOrderId = item.__getRefOrderIDS();
        if (refOrderId != null && refOrderId > 0) {
            addIfPresent(linked, selfId, Context.getOrder(), refOrderId);
            addByCriteria(linked, selfId, ALL_ITEM_CONTEXTS, "reforderids", refOrderId);
        }

        // Dependent documents referencing this item as their order
        addByCriteria(linked, selfId, ALL_ITEM_CONTEXTS, "reforderids", selfId);

        // Referenced invoice (e.g. on a credit note) and dependent credit notes referencing this item
        Integer refInvoiceId = item.__getRefinvoiceids();
        if (refInvoiceId != null && refInvoiceId > 0) {
            for (Context ctx : BILL_CONTEXTS) {
                if (addIfPresent(linked, selfId, ctx, refInvoiceId)) {
                    break;
                }
            }
        }
        addByCriteria(linked, selfId, ALL_ITEM_CONTEXTS, "refinvoiceids", selfId);

        // Final invoice (e.g. on a deposit / part payment) and deposits deducted in this final invoice
        Integer finalInvoiceId = item.__getFinalinvoiceids();
        if (finalInvoiceId != null && finalInvoiceId > 0) {
            for (Context ctx : BILL_CONTEXTS) {
                if (addIfPresent(linked, selfId, ctx, finalInvoiceId)) {
                    break;
                }
            }
        }
        addByCriteria(linked, selfId, ALL_ITEM_CONTEXTS, "finalinvoiceids", selfId);

        return linked;
    }

    private static boolean addIfPresent(Map<Integer, Item> linked, int selfId, Context ctx, int id) {
        if (id <= 0 || id == selfId || linked.containsKey(id)) {
            return linked.containsKey(id);
        }
        try {
            DatabaseObject obj = DatabaseObject.getObject(ctx, id, false);
            if (obj instanceof Item && obj.isExisting()) {
                linked.put(id, (Item) obj);
                return true;
            }
        } catch (NodataFoundException e) {
            // not in this context
        } catch (Exception e) {
            Log.Debug(MailAdditionalAttachment.class, e);
        }
        return false;
    }

    private static void addByCriteria(Map<Integer, Item> linked, int selfId, Context[] contexts,
            String column, int value) {
        for (Context ctx : contexts) {
            try {
                ArrayList<Item> found = DatabaseObject.getObjects(ctx, new QueryCriteria(column, value));
                for (Item dep : found) {
                    if (dep != null && dep.isExisting() && dep.__getIDS() != selfId
                            && !linked.containsKey(dep.__getIDS())) {
                        linked.put(dep.__getIDS(), dep);
                    }
                }
            } catch (NodataFoundException e) {
                // none in this context
            } catch (Exception e) {
                Log.Debug(MailAdditionalAttachment.class, e);
            }
        }
    }

    private static void addAttachedFiles(List<MailAdditionalAttachment> result, Item item) {
        try {
            Context c = Context.getFilesToItems();
            c.addReference(Context.getFiles().getDbIdentity(), "cname", "filename");
            Object[][] data = new DatabaseSearch(c).getValuesFor(Context.DETAILS_FILES_TO_ITEMS, "itemsids", item.__getIDS());
            if (data == null || data.length == 0) {
                return;
            }
            String key = "attached_file";
            String typeName = Messages.MAIL_PREVIEW_ATTACHED_FILE.toString();
            boolean pref = isPreferred(key);
            for (Object[] row : data) {
                if (row == null || row.length < 3 || row[1] == null) {
                    continue;
                }
                final String storedKey = String.valueOf(row[1]).trim();
                final String originalName = row[2] == null ? storedKey : String.valueOf(row[2]).trim();
                if (storedKey.isEmpty()) {
                    continue;
                }
                String desc = row.length > 4 && row[4] != null ? String.valueOf(row[4]).trim() : "";
                String display = originalName.isEmpty() ? storedKey : originalName;
                String tip = desc.isEmpty() ? display : display + " \u2013 " + desc;
                result.add(new MailAdditionalAttachment(
                        key,
                        typeName,
                        display,
                        tip,
                        pref,
                        () -> {
                            File target = new File(FileDirectoryHandler.getTempDir() + File.separator + display);
                            return QueryHandler.instanceOf().clone(Context.getFiles()).retrieveFile(storedKey, target);
                        }));
            }
        } catch (Exception e) {
            Log.Debug(MailAdditionalAttachment.class, e);
        }
    }

    private static String formatItemLabel(String typeName, Item dep) {
        String num = dep.__getCnumber() == null ? "" : dep.__getCnumber().trim();
        if (num.isEmpty()) {
            num = dep.__getCname() == null ? "" : dep.__getCname().trim();
        }
        return num.isEmpty() ? typeName : typeName + " " + num;
    }

    private static File renderPdf(Item item, Template template) throws Exception {
        if (template == null) {
            return null;
        }
        Map<String, Object> fields = item.getFormFields();
        String baseName = Export.documentName(template, item);
        File target = FileDirectoryHandler.getTempFile(baseName, "pdf");
        Export ex = new Export(template);
        ex.putAll(fields);
        ex.setTemplate(template.getExFile());
        ex.setTargetFile(target);
        Exception failed = ex.waitFor();
        if (failed != null) {
            throw failed;
        }
        return ex.getTargetFile();
    }
}
