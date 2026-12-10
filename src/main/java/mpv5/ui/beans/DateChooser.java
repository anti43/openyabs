package mpv5.ui.beans;


import java.text.ParseException;
import java.util.Date;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.swing.JSpinner;
import javax.swing.JSpinner.DateEditor;
import mpv5.ui.dialogs.MiniCalendarDialog;
import mpv5.utils.date.DateConverter;

/**
 *
 *  
 */
public class DateChooser extends javax.swing.JPanel {

    private static final long serialVersionUID = 1L;
    private MiniCalendarDialog d;
    private boolean asAPopup = false;

    /** Creates new form LabeledTextField */
    public DateChooser() {
        initComponents();
        keyboard();
    }

    /**
     *
     * @return
     */
    public JSpinner getSpinner() {
        return jSpinner1;
    }

    /**
     *
     */
    public DateChooser(boolean asAPopup) {
        initComponents();
        keyboard();
        this.asAPopup = asAPopup;
    }

    /**
     * Date typed by keyboard, Alt+Down/F4 opens the calendar, the calendar
     * button is skipped by Tab
     */
    private void keyboard() {
        DateInput.install(jSpinner1);
        //the field takes the size of its font (columns of the editor): the fixed size of the
        //form left less room for the date when zoomed in, as the arrows grow with the font
        jSpinner1.setPreferredSize(null);
        jButton1.setFocusable(false);
        javax.swing.JComponent f = ((DateEditor) jSpinner1.getEditor()).getTextField();
        javax.swing.Action open = new javax.swing.AbstractAction() {
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                try {
                    jSpinner1.commitEdit();
                } catch (ParseException ex) {
                }
                dialog();
                java.awt.Point p = jSpinner1.getLocationOnScreen();
                d.setLocation(p.x, p.y + jSpinner1.getHeight());
                d.open(DateConverter.getDate(jSpinner1.getValue()));
            }
        };
        f.getActionMap().put("yabs.calendar", open);
        f.getInputMap().put(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_DOWN, java.awt.event.InputEvent.ALT_DOWN_MASK), "yabs.calendar");
        f.getInputMap().put(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_F4, 0), "yabs.calendar");
        //Enter takes the typed date and runs the main action of the panel (e.g. Load, OK).
        //Not enabled without a main action and unchanged text: the key goes on as before
        final javax.swing.JFormattedTextField tf = (javax.swing.JFormattedTextField) f;
        final javax.swing.Action accept = tf.getActionMap().get(javax.swing.JTextField.notifyAction);
        tf.getActionMap().put("yabs.enter", new javax.swing.AbstractAction() {
            private static final long serialVersionUID = 1L;

            /**
             * @return text typed since the last commit (the action Swing has for Enter
             * is enabled only then)
             */
            private boolean edited() {
                return accept != null && accept.isEnabled();
            }

            @Override
            public boolean isEnabled() {
                return edited() || primaryButton() != null;
            }

            @Override
            public void actionPerformed(java.awt.event.ActionEvent e) {
                if (edited()) {
                    try {
                        tf.commitEdit();
                    } catch (ParseException ex) {
                        //invalid text: no action with a wrong date
                        tf.getToolkit().beep();
                        return;
                    }
                }
                javax.swing.AbstractButton b = primaryButton();
                if (b != null) {
                    b.doClick();
                }
            }
        });
        tf.getInputMap().put(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ENTER, 0), "yabs.enter");
    }

    /**
     * The main action for Enter in the field: the default button of the
     * dialog, else the one main (blue) button nearest to the field within its
     * view. None in record views (no unexpected save or import), in tables
     * and where the nearest main buttons are several.
     *
     * @return the button or null
     */
    javax.swing.AbstractButton primaryButton() {
        if (!isShowing() || !isEnabled()) {
            return null;
        }
        javax.swing.JRootPane root = javax.swing.SwingUtilities.getRootPane(this);
        if (root != null && root.getDefaultButton() != null
                && root.getDefaultButton().isShowing() && root.getDefaultButton().isEnabled()) {
            return root.getDefaultButton();
        }
        java.awt.Container c = getParent();
        while (c != null && !(c instanceof java.awt.Window) && !(c instanceof javax.swing.JRootPane)) {
            if (c instanceof javax.swing.JTable
                    || (c instanceof mpv5.ui.panels.DataPanel && ((mpv5.ui.panels.DataPanel) c).getDataOwner() != null)) {
                return null;
            }
            java.util.List<mpv5.ui.modern.PrimaryButton> found = new java.util.ArrayList<>();
            collectPrimary(c, found);
            if (found.size() == 1) {
                return found.get(0);
            } else if (found.size() > 1) {
                return null;
            }
            if (c.getParent() instanceof javax.swing.JTabbedPane) {
                //the view in a tab: not the buttons of the main window
                return null;
            }
            c = c.getParent();
        }
        return null;
    }

    private static void collectPrimary(java.awt.Container c, java.util.List<mpv5.ui.modern.PrimaryButton> out) {
        for (java.awt.Component x : c.getComponents()) {
            if (x instanceof mpv5.ui.modern.PrimaryButton) {
                mpv5.ui.modern.PrimaryButton b = (mpv5.ui.modern.PrimaryButton) x;
                //not red ones (e.g. Delete) and not toggles with an own color
                if (b.isShowing() && b.isEnabled() && b.getColor() == null) {
                    out.add(b);
                }
            } else if (x instanceof java.awt.Container && x.isVisible()) {
                collectPrimary((java.awt.Container) x, out);
            }
        }
    }

    /**
     * Determines if the field has some text
     * @return
     */
    public boolean hasDate() {
        return (DateConverter.getDate(jSpinner1.getValue()) != null);
    }

    public void setDate(Date date) {
        try {
            jSpinner1.setValue(date);
        } catch (Exception e) {
        }
        if (d == null) {
            //the calendar is created when it is opened (it was built for every date set: slow views)
            pendingDate = date;
            hasPendingDate = true;
        } else {
            d.setDate(date);
        }
    }

    private Date pendingDate;
    private boolean hasPendingDate;

    /**
     * @return the calendar, created on first use with the date last set
     */
    private MiniCalendarDialog dialog() {
        if (d == null) {
            d = new MiniCalendarDialog(jSpinner1, asAPopup);
            if (hasPendingDate) {
                //only the calendar: the field shows this date (or what was typed since)
                d.preset(pendingDate);
                pendingDate = null;
                hasPendingDate = false;
            }
        }
        return d;
    }

    public Date getDate() {
        if (hasDate()) {
            try {
                jSpinner1.commitEdit();
                return DateConverter.getDate(jSpinner1.getValue());
            } catch (ParseException ex) {
                Logger.getLogger(DateChooser.class.getName()).log(Level.SEVERE, null, ex);
            }
        }
        return new Date();
    }

    /** This method is called from within the constructor to
     * initialize the form.
     * WARNING: Do NOT modify this code. The content of this method is
     * always regenerated by the Form Editor.
     */
    @SuppressWarnings("unchecked")
    // <editor-fold defaultstate="collapsed" desc="Generated Code">//GEN-BEGIN:initComponents
    private void initComponents() {

        jSpinner1 = new javax.swing.JSpinner();
        jButton1 = new javax.swing.JButton();

        setMinimumSize(new java.awt.Dimension(41, 23));
        setName("Form"); // NOI18N
        setOpaque(false);
        setPreferredSize(new java.awt.Dimension(118, 30));
        setLayout(new javax.swing.BoxLayout(this, javax.swing.BoxLayout.LINE_AXIS));

        jSpinner1.setFont(jSpinner1.getFont());
        jSpinner1.setModel(new javax.swing.SpinnerDateModel());
        jSpinner1.setEditor(new javax.swing.JSpinner.DateEditor(jSpinner1, ""));
        jSpinner1.setMinimumSize(new java.awt.Dimension(23, 18));
        jSpinner1.setName("jSpinner1"); // NOI18N
        jSpinner1.setPreferredSize(new java.awt.Dimension(100, 20));
        add(jSpinner1);

        jButton1.setIcon(new javax.swing.ImageIcon(getClass().getResource("/images/16/cal.png"))); // NOI18N
        java.util.ResourceBundle bundle = mpv5.i18n.LanguageManager.getBundle(); // NOI18N
        jButton1.setToolTipText(bundle.getString("DateChooser.jButton1.toolTipText")); // NOI18N
        jButton1.setBorder(null);
        jButton1.setContentAreaFilled(false);
        jButton1.setMaximumSize(new java.awt.Dimension(30, 333));
        jButton1.setName("jButton1"); // NOI18N
        jButton1.setPreferredSize(new java.awt.Dimension(30, 30));
        jButton1.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent evt) {
                jButton1MouseClicked(evt);
            }
        });
        jButton1.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                jButton1ActionPerformed(evt);
            }
        });
        add(jButton1);
    }// </editor-fold>//GEN-END:initComponents

    private void jButton1ActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_jButton1ActionPerformed
        dialog();

        d.setVisible(true);
    }//GEN-LAST:event_jButton1ActionPerformed

    private void jButton1MouseClicked(java.awt.event.MouseEvent evt) {//GEN-FIRST:event_jButton1MouseClicked
        dialog();
        d.setLocation(evt.getLocationOnScreen());
        d.setVisible(true);
    }//GEN-LAST:event_jButton1MouseClicked
    // Variables declaration - do not modify//GEN-BEGIN:variables
    private javax.swing.JButton jButton1;
    private javax.swing.JSpinner jSpinner1;
    // End of variables declaration//GEN-END:variables
}
