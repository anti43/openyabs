package mpv5.ui.dialogs.subcomponents;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Font;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import mpv5.data.PropertyStore;
import mpv5.globals.Messages;
import mpv5.ui.dialogs.ControlApplet;
import mpv5.ui.modern.Applets;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;
import mpv5.ui.modern.ResponsiveGrid;

/**
 * The settings "E-mail" in one place: sending (SMTP, Bcc, Cc of the user),
 * the invoice email archive (of the company) and the e-mail templates.
 * The parts come from the user settings, the company info and the e-mail
 * templates, which save them as before.
 */
public class ControlPanel_Mail extends JPanel implements ControlApplet {

    private static final long serialVersionUID = 1L;
    /**
     * This unique name identifies this control applet
     */
    public final String UNAME = "mail";
    private final ControlPanel_Userproperties user = new ControlPanel_Userproperties();
    private final ControlPanel_Company company = new ControlPanel_Company();
    private ControlPanel_MailTemplates templates;
    private final JPanel page = new JPanel();
    private final JPanel actions;
    private JLabel templatesHeading;

    public ControlPanel_Mail() {
        super(new BorderLayout());
        setOpaque(false);
        page.setLayout(new BoxLayout(page, BoxLayout.Y_AXIS));
        page.setBackground(ModernTheme.background());
        page.setBorder(ModernTheme.padding(12, 14));

        //sending and archive side by side
        ResponsiveGrid grid = new ResponsiveGrid(ModernTheme.px(420), 2);
        grid.setOpaque(false);
        grid.setAlignmentX(LEFT_ALIGNMENT);
        grid.add(user.getMailCard());
        grid.add(company.getMailArchiveCard());
        page.add(grid);

        //the templates below (new, revert, delete); saved with the rest of the page
        templatesHeading = heading(Messages.SETTINGS_MAIL_TEMPLATES.toString());
        page.add(templatesHeading);
        if (mpv5.usermanagement.MPSecurityManager.isAdmin()) {
            templates = new ControlPanel_MailTemplates();
            //its own size is for a page of its own
            templates.setPreferredSize(null);
            JPanel t = new JPanel(new BorderLayout());
            t.setOpaque(false);
            t.setAlignmentX(LEFT_ALIGNMENT);
            t.add(templates, BorderLayout.CENTER);
            t.add(templates.embeddedActions(), BorderLayout.SOUTH);
            page.add(t);
        } else {
            JComponent hint = Applets.hint(Messages.MAIL_TEMPLATES_ADMIN.toString());
            hint.setAlignmentX(LEFT_ALIGNMENT);
            page.add(hint);
        }
        add(page, BorderLayout.CENTER);

        PrimaryButton save = new PrimaryButton(mpv5.i18n.LanguageManager.getBundle().getString("ControlPanel_Userproperties.jButton1.text"), "/images/16/filesave.png");
        save.setName("mailSave");
        save.addActionListener(e -> save());
        actions = Applets.actionBar(new JComponent[]{}, new JComponent[]{save});
    }

    private JLabel heading(String title) {
        JLabel h = new JLabel(title);
        h.setFont(ModernTheme.font(2, Font.BOLD));
        h.setAlignmentX(LEFT_ALIGNMENT);
        h.setBorder(BorderFactory.createEmptyBorder(ModernTheme.px(18), 2, ModernTheme.px(8), 0));
        return h;
    }

    /**
     * Saves sending, archive and the template in the form: the one save of
     * the page
     */
    public void save() {
        if (company.saveMailArchive()) {
            user.saveSettings();
            if (templates != null && !templates.saveTemplate()) {
                return;
            }
            mpv5.YabsViewProxy.instance().addMessage(Messages.SETTINGS_MAIL.toString() + Messages.SAVED);
        }
    }

    /**
     * Focuses the SMTP host
     */
    public void focusSmtpSettings() {
        user.focusSmtpSettings();
    }

    /**
     * Scrolls to the e-mail templates
     */
    public void showTemplates() {
        templatesHeading.scrollRectToVisible(new java.awt.Rectangle(0, 0, templatesHeading.getWidth(),
                Math.max(1, getVisibleRect().height)));
    }

    /**
     * @return the e-mail templates, null for a user who is not an
     * administrator
     */
    public ControlPanel_MailTemplates getTemplates() {
        return templates;
    }

    @Override
    public Component getAndRemoveActionPanel() {
        return actions;
    }

    @Override
    public void setValues(PropertyStore values) {
    }

    @Override
    public String getUname() {
        return UNAME;
    }

    @Override
    public void reset() {
    }
}
