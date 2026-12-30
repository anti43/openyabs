package mpv5.handler;

import java.awt.Color;
import java.io.File;
import java.util.HashMap;
import java.util.Iterator;
import javax.swing.JComponent;

import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.NodataFoundException;
import mpv5.db.common.QueryHandler;
import mpv5.db.common.ReturnValue;
import mpv5.db.common.SaveString;
import mpv5.db.common.Templateable;
import mpv5.db.objects.*;
import mpv5.globals.LocalSettings;
import mpv5.globals.Messages;
import mpv5.handler.MPEnum;
import mpv5.logging.Log;
import mpv5.ui.panels.DataPanel;
import mpv5.usermanagement.MPSecurityManager;

import static mpv5.globals.Constants.*;

import mpv5.utils.export.ODTFile2;

/**
 * This class provides {@link Template} loading and caching functionality,
 * thread-safe
 */
public class TemplateHandler {

    /**
     * Return true if the Template for the currently logged in user, with the
     * given type, and matching the targets group is loaded
     *
     * @param group
     * @param type
     * @return
     */
    private static final java.util.Set<String> MULTI_TEMPLATE_KEYS = new java.util.HashSet<String>();
    private static final ThreadLocal<java.util.Map<String, Template>> SCOPED_SELECTIONS = new ThreadLocal<java.util.Map<String, Template>>();
    static final Template CANCELLED_SELECTION = new Template();

    private static String cacheKey(long groupsids, int type) {
        long g = groupsids < 0 ? 1L : groupsids;
        return mpv5.db.objects.User.getCurrentUser() + "@" + type + "@" + g;
    }

    /**
     * Opens a per-export selection scope on the current thread: if multiple
     * templates match the same user, group and type, the user's choice (or
     * cancellation) is remembered for all subsequent {@link #loadTemplate}
     * calls within this scope so a single export prompts at most once. Nested
     * calls reuse the active outer scope.
     *
     * @return a handle to close when the export ends
     */
    public static AutoCloseable selectionScope() {
        if (SCOPED_SELECTIONS.get() != null) {
            return () -> {
            };
        }
        SCOPED_SELECTIONS.set(new java.util.HashMap<String, Template>());
        return SCOPED_SELECTIONS::remove;
    }

    /**
     * Remembers a template already chosen by the user for the active
     * {@link #selectionScope()} on this thread.
     *
     * @param groupsids
     * @param typ
     * @param template
     */
    public static void rememberSelection(long groupsids, int typ, Template template) {
        java.util.Map<String, Template> scope = SCOPED_SELECTIONS.get();
        if (scope == null || template == null) {
            return;
        }
        scope.put(cacheKey(groupsids, typ), template);
        long tplGroup = template.__getGroupsids();
        if (tplGroup > 0 && tplGroup != groupsids) {
            scope.put(cacheKey(tplGroup, typ), template);
        }
    }

    /**
     * Remembers a template already chosen for the given target in the active
     * {@link #selectionScope()} on this thread.
     *
     * @param target
     * @param template
     */
    public static void rememberSelection(Templateable target, Template template) {
        if (target != null && template != null) {
            rememberSelection(target.templateGroupIds(), target.templateType(), template);
        }
    }

    /**
     * @param groupsids
     * @param typ
     * @return the template remembered in the current thread's
     * {@link #selectionScope()}, or {@code null} if none was selected or it was
     * cancelled
     */
    public static Template getSelectedInScope(long groupsids, int typ) {
        java.util.Map<String, Template> scope = SCOPED_SELECTIONS.get();
        if (scope == null) {
            return null;
        }
        Template t = scope.get(cacheKey(groupsids, typ));
        return t == CANCELLED_SELECTION ? null : t;
    }

    /**
     * Returns an already-selected (scoped) or uniquely cached template without
     * prompting the user when multiple templates exist.
     *
     * @param groupsids
     * @param typ
     * @return the cached template, or {@code null} if none is uniquely cached
     */
    public static Template getCachedTemplate(long groupsids, int typ) {
        Template scoped = getSelectedInScope(groupsids, typ);
        if (scoped != null) {
            return scoped;
        }
        String key = cacheKey(groupsids, typ);
        synchronized (TemplateHandler.class) {
            if (!MULTI_TEMPLATE_KEYS.contains(key)) {
                return TEMPLATE_CACHE.get(key);
            }
        }
        return null;
    }

    public static synchronized boolean isLoaded(Long group, int type) {
        String key;

        if (group != null) {
            key = mpv5.db.objects.User.getCurrentUser() + "@" + type + "@" + group;
        } else {
            key = mpv5.db.objects.User.getCurrentUser() + "@" + type + "@" + 1;
        }

        return TEMPLATE_CACHE.containsKey(key) || MULTI_TEMPLATE_KEYS.contains(key);
    }

    /**
     * Return true if the Template for the currently logged in user, with the
     * given type, and matching the targets group is loaded
     *
     * @param target
     * @return
     */
    public static synchronized boolean isLoaded(Templateable target) {
        String key;
        if (target == null)
            return false;

        key = mpv5.db.objects.User.getCurrentUser() + "@" + target.templateType() + "@" + target.templateGroupIds();

        return TEMPLATE_CACHE.containsKey(key) || MULTI_TEMPLATE_KEYS.contains(key);
    }

    /**
     * Ensures the template for the current user, group and type is available,
     * preloading it if unique without prompting when multiple templates exist.
     *
     * @param group
     * @param type
     * @return true if at least one template is available
     */
    public static boolean ensureLoaded(Long group, int type) {
        return isLoaded(group, type) || preloadTemplate(group == null ? 1L : group, type);
    }

    /**
     * Ensures the template for the given target is available without prompting
     * when multiple templates exist.
     *
     * @param target
     * @return true if at least one template is available
     */
    public static boolean ensureLoaded(Templateable target) {
        return target != null && (isLoaded(target) || preloadTemplate(target.templateGroupIds(), target.templateType()));
    }

    /**
     * Checks template availability for background preloading: loads and caches
     * a single template immediately, or marks the key as multi-template so the
     * user is asked on each actual export/print.
     */
    public static boolean preloadTemplate(long groupsids, int typ) {
        if (!(LocalSettings.getBooleanProperty(LocalSettings.OFFICE_USE)
                || LocalSettings.getBooleanProperty(LocalSettings.OFFICE_ALT))) {
            return false;
        }
        if (groupsids < 0) {
            groupsids = 1;
        }
        String key = mpv5.db.objects.User.getCurrentUser() + "@" + typ + "@" + groupsids;
        synchronized (TemplateHandler.class) {
            if (LocalSettings.isCachingEnabled() && (TEMPLATE_CACHE.containsKey(key) || MULTI_TEMPLATE_KEYS.contains(key))) {
                return true;
            }
        }
        ReturnValue data = TemplateHandler.getDefinedTemplatesFor(groupsids, typ);
        if (!data.hasData()) {
            return false;
        }
        java.util.LinkedHashSet<Integer> ids = new java.util.LinkedHashSet<>();
        for (Object[] row : data.getData()) {
            ids.add(Integer.valueOf(row[0].toString()));
        }
        if (ids.size() > 1) {
            synchronized (TemplateHandler.class) {
                TEMPLATE_CACHE.remove(key);
                MULTI_TEMPLATE_KEYS.add(key);
            }
            return true;
        }
        return loadTemplate(groupsids, typ) != null;
    }

    /**
     * Loads a template including neccesary files, target's group
     *
     * @param target
     * @return
     */
    public static Template loadTemplate(Templateable target) {

        int groupsids;
        if (target != null) {
            groupsids = target.templateGroupIds();
            return loadTemplate(groupsids, target.templateType());
        } else {
            groupsids = 1;
            return loadTemplate(groupsids, 1);
        }
    }

    /**
     * Loads the exact given template (preparing its {@link ODTFile2} export
     * file if not already loaded).
     *
     * @param t the specific template to load
     * @return the loaded template, or {@code null} if {@code t} is null or its
     *         template file cannot be loaded
     */
    public static Template loadTemplate(Template t) {
        if (t == null) {
            return null;
        }
        if (t.getExFile() != null && t.getExFile().exists()) {
            return t;
        }
        try {
            java.io.File file = t.getFile();
            if (file == null || !file.isFile()) {
                Log.Debug(Template.class, "Template file missing for: " + t);
                return null;
            }
            t.defineExFile(new ODTFile2(file.getPath()));
            return t;
        } catch (Exception ex) {
            Log.Debug(TemplateHandler.class, ex);
            return null;
        }
    }

    /**
     * @param group
     * @param typ
     * @return
     */
    public static Template loadTemplate(int group, int typ) {
        return loadTemplate(Long.valueOf(group), typ);
    }

    /**
     * Loads a template including necessary files. If multiple templates are
     * assigned for this user, group and type, the user is prompted once per
     * export ({@link #selectionScope()}) to choose which one to use.
     *
     * @param groupsids
     * @param typ
     * @return
     */
    public static Template loadTemplate(long groupsids, int typ) {
        if (!(LocalSettings.getBooleanProperty(LocalSettings.OFFICE_USE)
                || LocalSettings.getBooleanProperty(LocalSettings.OFFICE_ALT))) {
            return null;
        }
        Integer type = typ;
        if (groupsids < 0) {
            groupsids = 1;
        }
        String key = cacheKey(groupsids, type);
        java.util.Map<String, Template> scope = SCOPED_SELECTIONS.get();
        if (scope != null && scope.containsKey(key)) {
            Template remembered = scope.get(key);
            return remembered == CANCELLED_SELECTION ? null : remembered;
        }
        final boolean caching = LocalSettings.isCachingEnabled();
        synchronized (TemplateHandler.class) {
            if (caching && !MULTI_TEMPLATE_KEYS.contains(key) && TEMPLATE_CACHE.containsKey(key)) {
                return TEMPLATE_CACHE.get(key);
            }
        }
        ReturnValue data = TemplateHandler.getDefinedTemplatesFor(groupsids, type);
        if (!data.hasData()) {
            try {
                if (!(TEMPLATE_MISSING_NOTIFICATIONS.containsKey(type.toString()) && TEMPLATE_MISSING_NOTIFICATIONS.get(type.toString()).equals(Group.getObject(Context.getGroup(), (int) groupsids)))) {
                    mpv5.YabsViewProxy.instance().addMessage(Messages.OO_NO_TEMPLATE + ": " + TemplateHandler.getName(type) + " [" + mpv5.db.objects.User.getCurrentUser() + "] [" + Group.getObject(Context.getGroup(), (int) groupsids) + "]", Color.YELLOW);
                    Log.Debug(Template.class, "No template found for type: " + type + " for user: " + mpv5.db.objects.User.getCurrentUser() + " in GROUP " + Group.getObject(Context.getGroup(), (int) groupsids));
                    TEMPLATE_MISSING_NOTIFICATIONS.put(type.toString(), (Group) Group.getObject(Context.getGroup(), (int) groupsids));
                }
            } catch (NodataFoundException nodataFoundException) {
                Log.Debug(Template.class, nodataFoundException.getMessage());
            }
            return null;
        }
        //several templates of the type assigned to the user (for the group): ask once per export scope
        java.util.LinkedHashSet<Integer> ids = new java.util.LinkedHashSet<>();
        for (Object[] row : data.getData()) {
            ids.add(Integer.valueOf(row[0].toString()));
        }
        boolean multiple = ids.size() > 1;
        int id = multiple ? choose(new java.util.ArrayList<>(ids), type) : ids.iterator().next();
        if (id <= 0) {
            if (scope != null) {
                scope.put(key, CANCELLED_SELECTION);
            }
            return null;
        }

        synchronized (TemplateHandler.class) {
            if (!multiple && caching && TEMPLATE_CACHE.containsKey(key)) {
                Template cached = TEMPLATE_CACHE.get(key);
                if (scope != null) {
                    scope.put(key, cached);
                }
                return cached;
            }
            Template preloadedTemplate;
            try {
                preloadedTemplate = (Template) DatabaseObject.getObject(Context.getTemplate(), id);
                Log.Debug(TemplateHandler.class, preloadedTemplate.getFile());
                preloadedTemplate.defineExFile(new ODTFile2(preloadedTemplate.getFile().getPath()));
                Log.Debug(Template.class, "Loaded template: " + preloadedTemplate);
                mpv5.YabsViewProxy.instance().addMessage(preloadedTemplate + Messages.LOADED.toString(), Color.GREEN);
                if (multiple) {
                    TEMPLATE_CACHE.remove(key);
                    MULTI_TEMPLATE_KEYS.add(key);
                } else {
                    MULTI_TEMPLATE_KEYS.remove(key);
                    TEMPLATE_CACHE.put(key, preloadedTemplate);
                }
            } catch (Exception ex) {
                Log.Debug(ex);
                Log.Debug(Template.class, "Possibly invalid template: " + id);
                String name = "#" + id;
                try {
                    name = DatabaseObject.getObject(Context.getTemplate(), id).__getCname();
                } catch (Exception ignored) {
                }
                mpv5.YabsViewProxy.instance().addMessage(String.format(Messages.TEMPLATE_BROKEN.toString(), name, ex.getMessage()), Color.RED);
                return null;
            }
            if (scope != null) {
                scope.put(key, preloadedTemplate);
            }
            return preloadedTemplate;
        }
    }

    private static final Object ASK_LOCK = new Object();
    /**
     * Answers the question in tests: gets the candidates, returns the chosen one (or null for the default)
     */
    static java.util.function.Function<java.util.List<Template>, Template> chooser;

    /**
     * Several templates of the type are assigned: ask the user every time which
     * one to use. In headless/silent mode returns the last one. If the user
     * cancels the interactive dialog, returns {@code -1}.
     *
     * @param ids the assigned templates
     * @param type
     * @return the id of the chosen template, or {@code -1} if cancelled
     */
    private static int choose(java.util.List<Integer> ids, int type) {
        int fallback = ids.get(ids.size() - 1);
        boolean edt = javax.swing.SwingUtilities.isEventDispatchThread();
        Object lock = edt ? new Object() : ASK_LOCK;
        synchronized (lock) {
            final java.util.List<Template> candidates = new java.util.ArrayList<Template>();
            for (Integer i : ids) {
                try {
                    candidates.add((Template) DatabaseObject.getObject(Context.getTemplate(), i));
                } catch (NodataFoundException ex) {
                    Log.Debug(TemplateHandler.class, ex.getMessage());
                }
            }
            if (candidates.size() < 2) {
                return candidates.isEmpty() ? fallback : candidates.get(0).__getIDS();
            }
            final Template[] answer = new Template[1];
            final boolean[] askedInteractive = {false};
            final boolean silentBlock = mpv5.ui.dialogs.Popup.isSilentlyRunning();
            final boolean mayAsk = !mpv5.ui.dialogs.Popup.isSilent();
            //which type is asked for, and how to get rid of the question (one template of the type)
            final String typeName = getName(type);
            final String question = "<html><body style='width:" + mpv5.ui.modern.ModernTheme.px(380) + "px'>"
                    + String.format(Messages.TEMPLATE_CHOOSE.toString(), escape(typeName))
                    + "<br><br><span style='color:#" + hex(mpv5.ui.modern.ModernTheme.muted()) + "'>"
                    + String.format(Messages.TEMPLATE_CHOOSE_HINT.toString(), escape(typeName))
                    + "</span></body></html>";
            final String title = String.format(Messages.TEMPLATE_CHOOSE_TITLE.toString(), typeName);
            Runnable ask = new Runnable() {
                @Override
                public void run() {
                    if (chooser != null && !silentBlock) {
                        answer[0] = chooser.apply(candidates);
                    } else if (mayAsk && !java.awt.GraphicsEnvironment.isHeadless()) {
                        askedInteractive[0] = true;
                        Object o = javax.swing.JOptionPane.showInputDialog(mpv5.ui.dialogs.Popup.identifier, question,
                                title, javax.swing.JOptionPane.QUESTION_MESSAGE, null,
                                candidates.toArray(), candidates.get(candidates.size() - 1));
                        answer[0] = (Template) o;
                    }
                }
            };
            try {
                mpv5.utils.export.ExportProgress.onEdtAndWait(() -> {
                    ask.run();
                    return null;
                });
            } catch (Exception e) {
                Log.Debug(TemplateHandler.class, e);
            }
            if (answer[0] == CANCELLED_SELECTION) {
                return -1;
            }
            if (answer[0] != null) {
                return answer[0].__getIDS();
            }
            return askedInteractive[0] ? -1 : fallback;
        }
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String hex(java.awt.Color c) {
        return String.format("%02x%02x%02x", c.getRed(), c.getGreen(), c.getBlue());
    }

    private static ReturnValue getDefinedTemplatesFor(long groupsids, Integer type) {
        ReturnValue data = QueryHandler.getConnection().freeQuery(
                "SELECT templatesids FROM templatestousers  LEFT OUTER JOIN templates AS templates0 ON "
                        + "templates0.ids = templatestousers.templatesids WHERE templatestousers.usersids="
                        + mpv5.db.objects.User.getCurrentUser().__getIDS()
                        + " AND "
                        + "templates0.mimetype='" + type
                        + "' AND templatestousers.IDS>0 "
                        + "AND templates0.groupsids = " + groupsids, MPSecurityManager.VIEW, null);
        if (!data.hasData()) {
            data = QueryHandler.getConnection().freeQuery(
                    "SELECT templatesids FROM templatestousers  LEFT OUTER JOIN templates AS templates0 ON "
                            + "templates0.ids = templatestousers.templatesids WHERE templatestousers.usersids="
                            + mpv5.db.objects.User.getCurrentUser().__getIDS()
                            + " AND "
                            + "templates0.mimetype='" + type
                            + "' AND templatestousers.IDS>0 "
                            + "AND templates0.groupsids = 1", MPSecurityManager.VIEW, null);
        }
        Log.Debug(TemplateHandler.class, "gefundene Daten: " + data.hasData());
        return data;
    }

    /**
     * An enum over the available template types and their String representation
     *
     * @return
     */
    public static MPEnum[] getTypes() {
        MPEnum[] types = new MPEnum[27];
        types[0] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_INVOICE;
            }

            @Override
            public String getName() {
                return Messages.TYPE_INVOICE.toString();
            }
        };

        types[1] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_OFFER;
            }

            @Override
            public String getName() {
                return Messages.TYPE_OFFER.toString();
            }
        };

        types[2] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_ORDER;
            }

            @Override
            public String getName() {
                return Messages.TYPE_ORDER.toString();
            }
        };

        types[3] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_CONTACT;
            }

            @Override
            public String getName() {
                return Messages.TYPE_CONTACT.toString();
            }
        };

        types[4] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_DELIVERY_NOTE;
            }

            @Override
            public String getName() {
                return Messages.TYPE_DELIVERY.toString();
            }
        };

        types[5] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_ORDER_CONFIRMATION;
            }

            @Override
            public String getName() {
                return Messages.TYPE_CONFIRMATION.toString();
            }
        };

        types[6] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_PRODUCT;
            }

            @Override
            public String getName() {
                return Messages.TYPE_PRODUCT.toString();
            }
        };

        types[7] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_SERVICE;
            }

            @Override
            public String getName() {
                return Messages.TYPE_SERVICE.toString();
            }
        };

        types[8] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_REMINDER;
            }

            @Override
            public String getName() {
                return Messages.TYPE_REMINDER.toString();
            }
        };

        types[9] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_JOURNAL;
            }

            @Override
            public String getName() {
                return Messages.TYPE_JOURNAL.toString();
            }
        };

        types[10] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_PRODUCT_ORDER;
            }

            @Override
            public String getName() {
                return Messages.TYPE_PRODUCT_ORDER.toString();
            }
        };

        types[11] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_CONTRACT;
            }

            @Override
            public String getName() {
                return Messages.TYPE_CONTRACT.toString();
            }
        };

        types[12] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_CONVERSATION;
            }

            @Override
            public String getName() {
                return Messages.TYPE_CONVERSATION.toString();
            }
        };

        types[13] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_MASSPRINT;
            }

            @Override
            public String getName() {
                return Messages.TYPE_MASSPRINT.toString();
            }
        };

        types[14] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_ACTIVITY;
            }

            @Override
            public String getName() {
                return Messages.TYPE_ACTIVITY.toString();
            }
        };

        types[15] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_CREDIT;
            }

            @Override
            public String getName() {
                return Messages.TYPE_CREDIT.toString();
            }
        };

        types[16] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_PART_PAYMENT;
            }

            @Override
            public String getName() {
                return Messages.TYPE_PART_PAYMENT.toString();
            }
        };

        types[17] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_DEPOSIT;
            }

            @Override
            public String getName() {
                return Messages.TYPE_DEPOSIT.toString();
            }
        };

        types[18] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_EXPENSE;
            }

            @Override
            public String getName() {
                return Messages.TYPE_EXPENSE.toString();
            }
        };

        types[19] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_REVENUE;
            }

            @Override
            public String getName() {
                return Messages.TYPE_REVENUE.toString();
            }
        };

        types[20] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_RECEIPT_LIST;
            }

            @Override
            public String getName() {
                return Messages.TYPE_RECEIPT_LIST.toString();
            }
        };

        types[21] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_CONTACT_LIST;
            }

            @Override
            public String getName() {
                return Messages.TYPE_CONTACT_LIST.toString();
            }
        };

        types[22] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_PRODUCT_LIST_REPORT;
            }

            @Override
            public String getName() {
                return Messages.TYPE_PRODUCT_LIST_REPORT.toString();
            }
        };

        types[23] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_WAREHOUSE_STOCK;
            }

            @Override
            public String getName() {
                return Messages.TYPE_WAREHOUSE_STOCK.toString();
            }
        };

        types[24] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_WAREHOUSE_MOVES;
            }

            @Override
            public String getName() {
                return Messages.TYPE_WAREHOUSE_MOVES.toString();
            }
        };

        types[25] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_SALES_STATS;
            }

            @Override
            public String getName() {
                return Messages.TYPE_SALES_STATS.toString();
            }
        };

        types[26] = new MPEnum() {
            @Override
            public Integer getId() {
                return TYPE_HISTORY;
            }

            @Override
            public String getName() {
                return Messages.TYPE_HISTORY.toString();
            }
        };
        return types;
    }
    /**
     * The cache of the templates
     */
    public static HashMap<String, Template> TEMPLATE_CACHE = new HashMap<String, Template>();
    public static HashMap<String, Group> TEMPLATE_MISSING_NOTIFICATIONS = new HashMap<String, Group>();

    /**
     * Load a template (if not already done) and enable the given button after loading.
     *
     * @param button
     * @param dataOwner
     */
    public static void loadTemplateFor(final JComponent button, final Templateable dataOwner) {
        if (dataOwner != null) {
            preloadTemplate(dataOwner.templateGroupIds(), dataOwner.templateType());
        }
    }

    /**
     * Load a template for a specific GROUP rather than the dataOwners group (if not
     * already done) and enable the given button after loading.
     *
     * @param button
     * @param typ
     * @param groupsids
     */
    public static void loadTemplateFor(final JComponent button, final long groupsids, final int typ) {
        button.setEnabled(false);
        Runnable runnable = new Runnable() {
            @Override
            public void run() {
                preloadTemplate(groupsids, typ);
                final boolean ready = isLoaded(groupsids, typ);
                javax.swing.SwingUtilities.invokeLater(() -> button.setEnabled(ready));
            }
        };
        new Thread(runnable).start();
    }

    /**
     * Gets the String representation of the given template type
     *
     * @param type
     * @return
     */
    public static String getName(int type) {
        MPEnum[] e = getTypes();
        for (MPEnum mPEnum : e) {
            if (mPEnum.getId() == type) {
                return mPEnum.getName();
            }
        }
        return "<undefined> [" + type + "]";
    }

    /**
     * Load a template (if not already done) and enable the given button after loading.
     *
     * @param jComponent
     * @param dataOwner
     */
    public static void loadTemplateFor(final JComponent[] jComponent, final Templateable dataOwner) {
        for (JComponent jComponent1 : jComponent) {
            jComponent1.setEnabled(false);
        }
        Runnable runnable = new Runnable() {
            @Override
            public void run() {
                if (dataOwner != null) {
                    preloadTemplate(dataOwner.templateGroupIds(), dataOwner.templateType());
                }
                final boolean ready = isLoaded(dataOwner);
                javax.swing.SwingUtilities.invokeLater(() -> {
                    for (JComponent jComponent1 : jComponent) {
                        jComponent1.setEnabled(ready);
                    }
                });
            }
        };
        new Thread(runnable).start();
    }

    /**
     * Load a template (if not already done) and enable the given button after loading.
     *
     * @param jComponent
     * @param typ
     * @param groupsids
     */
    public static void loadTemplateFor(final JComponent[] jComponent, final long groupsids, final int typ) {
        for (JComponent jComponent1 : jComponent) {
            jComponent1.setEnabled(false);
        }
        Runnable runnable = new Runnable() {
            @Override
            public void run() {
                preloadTemplate(groupsids, typ);
                final boolean ready = isLoaded(groupsids, typ);
                javax.swing.SwingUtilities.invokeLater(() -> {
                    for (JComponent jComponent1 : jComponent) {
                        jComponent1.setEnabled(ready);
                    }
                });
            }
        };
        new Thread(runnable).start();
    }

    /**
     * Imports a template file
     *
     * @param file
     * @return
     */
    public static boolean importTemplate(File file) {
        Template t = new Template();

        return QueryHandler.instanceOf().clone(Context.getFiles(), (DataPanel) null).insertFile(file, t, new SaveString(file.getName(), true));

//                User object = mpv5.db.objects.User.getCurrentUser();
//
//                QueryCriteria d = new QueryCriteria();
//                d.add("cname", dataOwner.__getIDS() + "@" + object.__getIDS() + "@" + mpv5.db.objects.User.getCurrentUser().__getGroupsids());
//                QueryHandler.instanceOf().clone(Context.getTemplatesToUsers()).delete(d);
//
//                QueryData c = new QueryData();
//                c.add("usersids", object.__getIDS());
//                c.add("templatesids", dataOwner.__getIDS());
//                c.add("groupsids", mpv5.db.objects.User.getCurrentUser().__getGroupsids());
//                c.add("cname", dataOwner.__getIDS() + "@" + object.__getIDS() + "@" + mpv5.db.objects.User.getCurrentUser().__getGroupsids());
//                QueryHandler.instanceOf().clone(Context.getTemplatesToUsers()).insert(c, null);
    }

    /**
     * Exports all template Objects for give template-Type
     *
     * @param groupsids
     * @param typ
     * @return template[] - the template assoziated to the give templatetype
     */
    public static Template[] getTemplatesForType(long groupsids, int typ) {
        java.util.LinkedHashMap<Integer, Template> found = new java.util.LinkedHashMap<Integer, Template>();
        ReturnValue data = TemplateHandler.getDefinedTemplatesFor(groupsids, typ);
        if (data != null && data.hasData()) {
            Iterator<Object[]> it = data.getDataIterator();
            while (it.hasNext()) {
                Object[] ret = it.next();
                try {
                    int id = Integer.valueOf(ret[0].toString());
                    if (!found.containsKey(id)) {
                        found.put(id, (Template) DatabaseObject.getObject(Context.getTemplate(), id));
                    }
                } catch (NumberFormatException | NodataFoundException ex) {
                    Log.Debug(Template.class, ex);
                }
            }
        }
        // Also include any templates of this type not explicitly assigned to the user's group
        // so e.g. the demo serial-letter template (TYPE_MASSPRINT) is always selectable.
        try {
            mpv5.db.common.QueryCriteria2 qc = new mpv5.db.common.QueryCriteria2();
            qc.and(new mpv5.db.common.QueryParameter(Context.getTemplate(), "mimetype", String.valueOf(typ), mpv5.db.common.QueryParameter.EQUALS));
            java.util.ArrayList<DatabaseObject> all = DatabaseObject.getObjects(Context.getTemplate(), qc);
            for (DatabaseObject obj : all) {
                if (obj instanceof Template && !found.containsKey(obj.__getIDS())) {
                    found.put(obj.__getIDS(), (Template) obj);
                }
            }
        } catch (Exception ex) {
            Log.Debug(Template.class, ex);
        }
        return found.values().toArray(new Template[0]);
    }

    /**
     * Clear the template cache
     */
    public static void clearCache() {
        synchronized (TemplateHandler.class) {
            TEMPLATE_CACHE.clear();
            MULTI_TEMPLATE_KEYS.clear();
            TEMPLATE_MISSING_NOTIFICATIONS.clear();
        }
        java.util.Map<String, Template> scope = SCOPED_SELECTIONS.get();
        if (scope != null) {
            scope.clear();
        }
    }

    public static boolean importTemplateAndAssign(File file, FutureCallback<Template> f) {
        Template t = new Template();
        return QueryHandler.instanceOf().clone(Context.getFiles(), (DataPanel) null).insertFile(file, t, new SaveString(file.getName(), true), f);
    }

}
