/*
 * To change this template, choose Tools | Templates
 * and open the template in the editor.
 */

 /*
 * LabeledTextField.java
 *
 * Created on 20.11.2008, 19:26:39
 */
package mpv5.ui.beans;

import java.awt.Font;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.util.Arrays;
import java.util.List;
import java.util.Vector;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.swing.ComboBoxEditor;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JComboBox;
import javax.swing.JTable;
import mpv5.Main;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.DatabaseSearch;
import mpv5.db.common.NodataFoundException;
import mpv5.globals.Messages;
import mpv5.handler.MPEnum;
import mpv5.logging.Log;
import mpv5.ui.panels.DataPanel;
import mpv5.utils.models.*;
import mpv5.utils.renderer.ComboBoxRendererForTooltip;

/**
 *
 *
 */
public class MPCombobox extends javax.swing.JPanel {

    private static final long serialVersionUID = 1L;
    public boolean SEARCH_ON_ENTER = false;
    public boolean SEARCH_WHILE_TYPE = false;
    private Context context;
    private int sortmode = 0;
    private JTable table;
    private boolean instantiated;
    /**
     * Enter was pressed on an entry picked in the list
     */
    private boolean enterCommitsSelection;
    private DataPanel receiver;
    private String prevSearch = "";
    private ExecutorService executor = Executors.newSingleThreadExecutor();

    /**
     * If this combobox is within a table cell, set the table here
     *
     * @param table
     */
    public void setTable(JTable table) {
        this.table = table;
    }

    /**
     * Creates new form LabeledTextField
     */
    public MPCombobox() {
        initComponents();
        jComboBox1.getEditor().getEditorComponent().addKeyListener(new KeyListener() {

            @Override
            public void keyTyped(KeyEvent e) {
            }

            @Override
            public void keyPressed(KeyEvent e) {
                //Enter commits the entry picked in the list before the field changes (see keyReleased)
                enterCommitsSelection = e.getKeyCode() == KeyEvent.VK_ENTER && isSelectionCommitted();
            }

            @Override
            public void keyReleased(KeyEvent e) {
                //what the user typed (the field shows the selected entry later)
                Object typed = jComboBox1.getEditor().getItem();
                typedText = typed == null ? "" : String.valueOf(typed);
                //searched after the key changed the field: searching on key press used the text
                //without the last character, and the result then put that older text back
                int code = e.getKeyCode();
                if (code == KeyEvent.VK_ESCAPE || code == KeyEvent.VK_TAB
                        || code == KeyEvent.VK_SHIFT || code == KeyEvent.VK_CONTROL
                        || code == KeyEvent.VK_ALT || code == KeyEvent.VK_META
                        || code == KeyEvent.VK_UP || code == KeyEvent.VK_DOWN
                        || code == KeyEvent.VK_LEFT || code == KeyEvent.VK_RIGHT
                        || code == KeyEvent.VK_PAGE_UP || code == KeyEvent.VK_PAGE_DOWN
                        || code == KeyEvent.VK_HOME || code == KeyEvent.VK_END) {
                    return;
                }
                if (code == KeyEvent.VK_ENTER && enterCommitsSelection) {
                    //the user picked an entry of the list (e.g. with the arrow keys): Enter selects it,
                    //searching again for its text would replace the selection
                    return;
                }
                if (SEARCH_WHILE_TYPE && getContext() != null) {
                    search();
                } else if (SEARCH_ON_ENTER && (code == KeyEvent.VK_ENTER) && getContext() != null) {
                    search();
                }
                jComboBox1.showPopup();
            }
        });

        jComboBox1.getComponent(0).addMouseListener(new MouseListener() {

            @Override
            public void mouseClicked(MouseEvent e) {
            }

            @Override
            public void mousePressed(MouseEvent e) {
                if (SEARCH_ON_ENTER && !instantiated) {
                    if (table == null) {
                        jComboBox1.setModel(new DefaultComboBoxModel(new String[]{""}));
                    }
                    search();
//                    if (table != null) {
                    jComboBox1.showPopup();
//                    }
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
            }

            @Override
            public void mouseEntered(MouseEvent e) {
            }

            @Override
            public void mouseExited(MouseEvent e) {
            }
        });

        jComboBox1.setRenderer(new ComboBoxRendererForTooltip());
//        jComboBox1.setToolTipText(Messages.SEARCHABLE.toString());
        setModel();
    }

    /**
     * Creates a new ComboBox with
     * {@link MPCombobox#setSearchOnEnterEnabled(boolean)} enabled and the given
     * search {@link Context}
     *
     * @param c
     * @param table
     */
    public MPCombobox(Context c, JTable table) {
        this();
        setSearchEnabled(true);
        setContext(c);
        setTable(table);
        getComboBox().putClientProperty("JComboBox.isTableCellEditor", table != null);
    }

    public JComboBox getComboBox() {
        return jComboBox1;
    }

    /**
     * @return true if the selected item is an entry of the list (a record or
     * the action entry) and the field still shows its text
     */
    private boolean isSelectionCommitted() {
        Object sel = jComboBox1.getSelectedItem();
        if (!(sel instanceof MPComboBoxModelItem)) {
            return false;
        }
        if (sel != actionItem && !((MPComboBoxModelItem) sel).isValid()) {
            return false;
        }
        Object text = jComboBox1.getEditor().getItem();
        return text != null && String.valueOf(text).equals(sel.toString());
    }

    /**
     * Triggers the search functionality
     */
    public void search() {
        search(false);
    }

    /**
     * Triggers the search functionality
     *
     * @param hidePopup
     */
    public synchronized void search(final boolean hidePopup) {
        if (!Main.INSTANTIATED) {
            return;
        }
        if (SEARCH_ON_ENTER || SEARCH_WHILE_TYPE) {
            instantiated = true;
            //a record is selected and its text is shown unchanged: nothing to search. Searching by
            //the shown text (e.g. a company name, or "number date amount" of an order) can find
            //nothing and then replaced the selection by the bare text without id - saving the
            //record afterwards lost the reference
            if (jComboBox1.isEditable() && keepsSelection()) {
                return;
            }
            Runnable runnable = new Runnable() {

                @Override
                public void run() {
                    ComboBoxEditor cbField = jComboBox1.getEditor();
                    Object value = cbField.getItem();
                    if (value == null) {
                        value = "";
                    }

                    Object[][] data = null;
                    if (getComboBox().isEditable()) {
                        if (getContext().equals(Context.getProduct())) {
                            //name and net price, the price in the format of the user (0,50 instead of 0.5)
                            Object[][] raw = searcher().getValuesFor2("ids, cname, externalnetvalue", String.valueOf(value), null, true, true);
                            data = new Object[raw.length][];
                            for (int i = 0; i < raw.length; i++) {
                                data[i] = new Object[]{raw[i][0], productLabel(raw[i][1], raw[i][2])};
                            }
                        } else if (((getContext().equals(Context.getCustomer()) || getContext().equals(Context.getManufacturer()) || getContext().equals(Context.getSupplier())) && mpv5.db.objects.User.getCurrentUser().getProperties().getProperty("org.openyabs.uiproperty", "companiesovernames")) || getContext().isCompany() == true) {
                            data = searcher().getValuesFor("ids, company", "company", value.toString(), true);
                        } else if (getContext().equals(Context.getCustomer()) || getContext().equals(Context.getManufacturer()) || getContext().equals(Context.getSupplier())) {
                            data = searcher().getValuesFor("ids, cname, prename", "cname", value.toString(), true);
                        } else {
                            data = searcher().getValuesFor(getContext().getSearchFields(), "cname", value.toString(), true);
                        }
                    } else {
                        data = searcher().getValuesFor("ids, cname", "cname", "", true);
                    }

                    //the models are changed on the EDT, not while Swing handles the key event
                    final Object typed = value;
                    final Object[][] found = data;
                    javax.swing.SwingUtilities.invokeLater(() -> showResults(typed, found, hidePopup));
                }
            };
            if (getContext() != null) {
                executor.execute(runnable);
            }
        }
    }

    /**
     * @return "name price" with the price formatted for the user
     */
    static String productLabel(Object name, Object price) {
        String n = name == null ? "" : String.valueOf(name);
        if (price == null) {
            return n;
        }
        try {
            java.math.BigDecimal p = price instanceof java.math.BigDecimal ? (java.math.BigDecimal) price
                    : new java.math.BigDecimal(String.valueOf(price).trim());
            return n + " " + mpv5.utils.numberformat.FormatNumber.formatDezimal(p);
        } catch (Exception e) {
            return n + " " + price;
        }
    }

    /**
     * @return true if a record (valid id) is selected and the editor shows its
     * text unchanged
     */
    private boolean keepsSelection() {
        try {
            Object sel = jComboBox1.getSelectedItem();
            Object shown = jComboBox1.getEditor().getItem();
            return sel instanceof MPComboBoxModelItem && ((MPComboBoxModelItem) sel).isValid()
                    && shown != null && String.valueOf(shown).equals(String.valueOf(sel));
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Puts the search results into the list (on the EDT)
     */
    private void showResults(Object typed, Object[][] data, boolean hidePopup) {
        Object now = jComboBox1.getEditor().getItem();
        if (now != null && typed != null && !String.valueOf(now).equals(String.valueOf(typed))) {
            //the user typed on meanwhile: a newer search follows, this result is outdated
            return;
        }
        jComboBox1.setSelectedItem(new MPComboBoxModelItem(-1, typed.toString()));
        if (data.length > 0) {
            jComboBox1.setModel(withAction(MPComboBoxModelItem.toModel(MPComboBoxModelItem.toItems(data, true, true))));

            if (table != null) {
                table.editCellAt(table.getSelectedRow(), 4);
            }
            if (!hidePopup) {
                jComboBox1.showPopup();
            }
        }

        if (data.length == 0 && actionItem != null) {
            //nothing found: the action (e.g. "new customer") is still offered
            jComboBox1.setModel(withAction(new MPComboboxModel(new MPComboBoxModelItem[0])));
            jComboBox1.getEditor().setItem(typed);
            if (!hidePopup) {
                jComboBox1.showPopup();
            }
        }
        if (data.length == 1) {
            jComboBox1.setSelectedIndex(0);
        }
    }

    /**
     *
     * @return The model
     */
    public MPComboboxModel getModel() {
        return (MPComboboxModel) jComboBox1.getModel();
    }

    /**
     *
     * @param values
     */
    public void setModel(MPEnum[] values) {
        jComboBox1.setModel(MPComboBoxModelItem.toModel(values));
    }

    /**
     *
     * @param values
     * @param compareMode
     */
    public void setModel(MPEnum[] values, int compareMode) {
        jComboBox1.setModel(MPComboBoxModelItem.toModel(values, compareMode, new java.util.Vector<Integer>()));
    }

    /**
     * Uses enum.name() as ID, and enum.toString() as value.
     *
     * @param values
     */
    public void setModel(Enum[] values) {
        String[][] val = new String[values.length][2];
        for (int i = 0; i < values.length; i++) {
            Enum enum1 = values[i];
            val[i][0] = enum1.name();
            val[i][1] = enum1.toString();
        }
        setModel(val);
    }

    /**
     * Delegates to setModel(MPComboBoxModelItem.toModel(data)); {id (hidden),
     * value (shown in the list)}
     *
     * @param data
     */
    public void setModel(Object[][] data) {
        jComboBox1.setModel(MPComboBoxModelItem.toModel(data));
    }

    /**
     *
     * @return An {@link MPComboBoxModelItem} or null if nothing is selected
     */
    public MPComboBoxModelItem getSelectedItem() {
        if (jComboBox1.getSelectedItem() instanceof MPComboBoxModelItem) {
            return (MPComboBoxModelItem) jComboBox1.getSelectedItem();
        } else {
            return null;
        }
    }

    /**
     * The textual representation of the seleceted item
     *
     * @return
     */
    public String getSelectedValue() {
        return String.valueOf(jComboBox1.getSelectedItem());
    }

    /**
     * Set the model. Should contain only {@link MPComboBoxModelItem}s
     *
     * @param model
     */
    public void setModel(MPComboboxModel model) {
        jComboBox1.setModel(model);
    }

    /**
     * Convenience Method to set a single {@link DatabaseObject} as the model of
     * the combobox.<br/>
     * Will set the DO as the selected item after adding.
     *
     * @param obj
     */
    public void setModel(DatabaseObject obj) {
        Log.Print(this, "setting to model " + String.valueOf(obj));
        setModel(new Vector<DatabaseObject>(Arrays.asList(new DatabaseObject[]{
            obj
        })));
        setSelectedIndex(0);
    }

    /**
     * Convenience Method to set a {@link List} of {@link DatabaseObject}s as
     * the model of the combobox.
     *
     * @param vector
     */
    public void setModel(List<DatabaseObject> vector) {
        setModel(new MPComboboxModel(MPComboBoxModelItem.toItems(vector)));
    }

    /**
     * Delegates to getComboBox().setSelectedIndex(itemID);
     *
     * @param itemID
     */
    public void setSelectedIndex(int itemID) {
        if (itemID >= 0 && itemID < getComboBox().getItemCount()) {
            getComboBox().setSelectedIndex(itemID);
        }
    }

    /**
     * Sets the item with the given value as selected item
     *
     * @param valueOfItem
     */
    public void setSelectedItem(String valueOfItem) {
        jComboBox1.setSelectedIndex(MPComboBoxModelItem.getItemIDfromValue(valueOfItem, jComboBox1.getModel()));
    }

    /**
     * Sets the item with the given ID as selected item
     *
     * @param ID
     */
    public void setSelectedItem(Object ID) {
        jComboBox1.setSelectedIndex(MPComboBoxModelItem.getItemID(ID, jComboBox1.getModel()));
    }

    /**
     * If set to true, hitting "Enter" on the text field will trigger a search
     * for the entered value and popup the results if any.
     * {@link LabeledCombobox#setContext(Context)} must be called before this
     * can work.
     *
     * @param enabled
     */
    public void setSearchEnabled(boolean enabled) {
        SEARCH_ON_ENTER = enabled;
        jComboBox1.setEditable(enabled);
        if (enabled) {
            jComboBox1.setToolTipText(Messages.SEARCHABLE.toString());
        }
    }

    /**
     * If set to true, typing on the text field will trigger a search for the
     * entered value and popup the results if any.
     * {@link LabeledCombobox#setContext(Context)} must be called before this
     * can work.
     *
     * @param enabled
     */
    /*public void setSearchWhileTypeEnabled(boolean enabled) {
        SEARCH_WHILE_TYPE = enabled;
        SEARCH_ON_ENTER = enabled;
        jComboBox1.setEditable(enabled);
        if (enabled) {
            jComboBox1.setToolTipText(Messages.SEARCHABLE.toString());
        }
    }*/

    /**
     * Set the context for database queries
     *
     * @param c
     */
    public void setContext(Context c) {
        this.context = c;
    }

    /**
     * This method is called from within the constructor to initialize the form.
     * WARNING: Do NOT modify this code. The content of this method is always
     * regenerated by the Form Editor.
     */
    @SuppressWarnings("unchecked")
    // <editor-fold defaultstate="collapsed" desc="Generated Code">//GEN-BEGIN:initComponents
    private void initComponents() {

        jComboBox1 = new javax.swing.JComboBox();

        setOpaque(false);
        setLayout(new java.awt.BorderLayout());

        jComboBox1.setAutoscrolls(true);
        jComboBox1.setMinimumSize(new java.awt.Dimension(33, 18));
        jComboBox1.setPreferredSize(new java.awt.Dimension(100, 20));
        jComboBox1.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent evt) {
                jComboBox1MouseClicked(evt);
            }
        });
        add(jComboBox1, java.awt.BorderLayout.CENTER);
    }// </editor-fold>//GEN-END:initComponents

    private void jComboBox1MouseClicked(java.awt.event.MouseEvent evt) {//GEN-FIRST:event_jComboBox1MouseClicked
        search();
    }//GEN-LAST:event_jComboBox1MouseClicked
    // Variables declaration - do not modify//GEN-BEGIN:variables
    private javax.swing.JComboBox jComboBox1;
    // End of variables declaration//GEN-END:variables

    /**
     * @return the _text
     */
    public MPComboBoxModelItem getValue() {
        return (MPComboBoxModelItem) jComboBox1.getSelectedItem();
    }

    @Deprecated
    public void set_LabelFont(Font font) {
    }

    @Override
    public void setEnabled(boolean enabled) {
        jComboBox1.setEnabled(enabled);
    }

    /**
     * Sets the selected item in the combo box display area to the object in the
     * argument. If anObject is in the list, the display area shows anObject
     * selected. If anObject is not in the list and the combo box is uneditable,
     * it will not change the current selection. For editable combo boxes, the
     * selection will change to anObject. If this constitutes a change in the
     * selected item, ItemListeners added to the combo box will be notified with
     * one or two ItemEvents. If there is a current selected item, an ItemEvent
     * will be fired and the state change will be ItemEvent.DESELECTED. If
     * anObject is in the list and is not currently selected then an ItemEvent
     * will be fired and the state change will be ItemEvent.SELECTED.
     * ActionListeners added to the combo box will be notified with an
     * ActionEvent when this method is called. Parameters: anObject - the list
     * object to select; use null to clear the selection
     *
     * @param text
     */
    public void setValue(String text) {
        jComboBox1.setSelectedItem(text);
        jComboBox1.setPopupVisible(false);
    }

    private String typedText = "";

    /**
     * @return the text last typed into the field (not a selected entry)
     */
    public String getTypedText() {
        return typedText;
    }

    private MPComboBoxModelItem actionItem;
    private Runnable action;
    private Object lastRealSelection;
    private boolean actionPending;

    /**
     * @return true if the current event moves through the list (arrow keys
     * etc.) instead of choosing an entry
     */
    private static boolean isKeyNavigation() {
        java.awt.AWTEvent ev = java.awt.EventQueue.getCurrentEvent();
        if (!(ev instanceof KeyEvent)) {
            return false;
        }
        switch (((KeyEvent) ev).getKeyCode()) {
            case KeyEvent.VK_UP:
            case KeyEvent.VK_DOWN:
            case KeyEvent.VK_KP_UP:
            case KeyEvent.VK_KP_DOWN:
            case KeyEvent.VK_PAGE_UP:
            case KeyEvent.VK_PAGE_DOWN:
            case KeyEvent.VK_HOME:
            case KeyEvent.VK_END:
                return true;
            default:
                return false;
        }
    }

    /**
     * An entry at the end of every list (also without results) which runs an
     * action instead of selecting a record, e.g. "+ New customer ..."; the
     * previous selection stays
     *
     * @param label
     * @param action run on the EDT
     */
    public void setActionEntry(String label, Runnable action) {
        this.actionItem = new MPComboBoxModelItem(Integer.valueOf(-2), label);
        this.action = action;
        jComboBox1.addActionListener(e -> {
            Object sel = jComboBox1.getSelectedItem();
            if (sel == actionItem) {
                if (isKeyNavigation() || actionPending) {
                    //only moved onto the entry, or already triggered by this Enter
                    return;
                }
                actionPending = true;
                final Object restore = lastRealSelection;
                javax.swing.SwingUtilities.invokeLater(() -> {
                    try {
                        jComboBox1.hidePopup();
                        jComboBox1.setSelectedItem(restore);
                        this.action.run();
                    } finally {
                        actionPending = false;
                    }
                });
            } else if (sel instanceof MPComboBoxModelItem) {
                lastRealSelection = sel;
            }
        });
        jComboBox1.setModel(withAction(getModel()));
    }

    /**
     * @param model
     * @return the model with the action entry at the end (if there is one)
     */
    private javax.swing.ComboBoxModel withAction(javax.swing.ComboBoxModel model) {
        if (actionItem == null || !(model instanceof javax.swing.MutableComboBoxModel)) {
            return model;
        }
        for (int i = 0; i < model.getSize(); i++) {
            if (model.getElementAt(i) == actionItem) {
                return model;
            }
        }
        //insert, not add: addElement selects the first element of an empty model
        ((javax.swing.MutableComboBoxModel) model).insertElementAt(actionItem, model.getSize());
        return model;
    }

    /**
     * Sets an empty model
     */
    public void setModel() {
        setModel(new Vector<DatabaseObject>());
    }

    /**
     * Trigger a search on the combo box
     */
    public void triggerSearch() {
        search(true);
    }

    public void setReceiver(final DataPanel panel) {
        this.receiver = panel;
        jComboBox1.addActionListener(new ActionListener() {

            @Override
            public void actionPerformed(ActionEvent e) {
                try {
                    if (getSelectedItem() != null) {
                        panel.setDataOwner(DatabaseObject.getObject(getContext(), Integer.valueOf(getSelectedItem().getId())), true);
                    }
                } catch (NodataFoundException ex) {
                    Log.Debug(this, ex.getMessage());
                }
            }
        });
    }

    /**
     *
     * @return The id obj of the selected entry or NULL if nothing is selected
     */
    public Object getSelectedItemId() {
        MPComboBoxModelItem x = getSelectedItem();
        if (x == null) {
            return null;
        }
        return x.getIdObject();
    }

    private String restrictColumn;
    private java.util.function.Supplier<java.util.Collection<Integer>> restrictIds;

    /**
     * Limits the search to rows whose column holds one of the ids (e.g. the
     * products of a product group)
     *
     * @param column the column, e.g. productgroupsids
     * @param ids the allowed ids at the time of the search, null or empty: no
     * limit
     */
    public void setSearchRestriction(String column, java.util.function.Supplier<java.util.Collection<Integer>> ids) {
        this.restrictColumn = column;
        this.restrictIds = ids;
    }

    /**
     * Clears cached search results so the next popup click or search queries
     * again (e.g. after a search restriction changed).
     */
    public void resetSearch() {
        instantiated = false;
        setModel();
    }

    /**
     * @return the search of the context, with the restriction if set
     */
    private DatabaseSearch searcher() {
        DatabaseSearch s = new DatabaseSearch(getContext(), 20);
        if (restrictColumn != null && restrictIds != null) {
            s.restrictTo(restrictColumn, restrictIds.get());
        }
        return s;
    }

    /**
     * @return the context
     */
    public Context getContext() {
        return context;
    }
}
