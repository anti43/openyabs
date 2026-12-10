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
package mpv5.ui.dialogs;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Image;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.io.File;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSeparator;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import mpv5.globals.Messages;
import mpv5.mail.SimpleMail;
import mpv5.ui.modern.ModernTabbedPaneUI;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;
import mpv5.ui.modern.WrapLayout;
import mpv5.utils.export.MailAdditionalAttachment;
import mpv5.utils.files.FileDirectoryHandler;

/**
 * Shows an e-mail before it is sent: sender, recipient, configured CC/BCC
 * copies, subject, attached files (a click opens them), optional additional or
 * dependent documents, and the message body. Recipient, subject, text, and
 * optional attachments can still be adjusted. Nothing is sent without "Send".
 */
public final class MailPreviewDialog {

    private static final Pattern MAIL = Pattern.compile("^[^@\\s;,]+@[^@\\s;,]+\\.[^@\\s;,]+$");

    private MailPreviewDialog() {
    }

    /**
     * @param mail the prepared mail; recipient, subject and text are taken over
     * from the dialog when the user sends
     * @param files the primary attachments
     * @return true: send, false: canceled
     */
    public static boolean confirm(SimpleMail mail, List<File> files) {
        return confirm(mail, files, Collections.<MailAdditionalAttachment>emptyList());
    }

    /**
     * @param mail the prepared mail; recipient, subject and text are taken over
     * from the dialog when the user sends
     * @param files the primary attachments
     * @param additionalAttachments optional additional or dependent documents
     * that the user may choose to attach as well
     * @return true: send, false: canceled
     */
    public static boolean confirm(SimpleMail mail, List<File> files,
            List<MailAdditionalAttachment> additionalAttachments) {
        Window owner = null;
        try {
            owner = mpv5.YabsViewProxy.instance().getIdentifierFrame();
        } catch (Exception e) {
            //no main window (tests)
        }
        final JDialog d = new JDialog(owner, Messages.MAIL_PREVIEW_TITLE.toString(), JDialog.ModalityType.APPLICATION_MODAL);
        final boolean[] send = {false};

        PreviewContent content = buildContent(
                mail,
                files == null ? Collections.<File>emptyList() : files,
                additionalAttachments == null ? Collections.<MailAdditionalAttachment>emptyList() : additionalAttachments,
                d::dispose,
                () -> {
                    send[0] = true;
                    d.dispose();
                });

        d.setContentPane(content.root);
        d.getRootPane().setDefaultButton(null);//Enter in the text must not send
        d.getRootPane().registerKeyboardAction(e -> d.dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        d.pack();
        d.setMinimumSize(new Dimension(ModernTheme.px(600), ModernTheme.px(460)));
        if (d.getWidth() < ModernTheme.px(720) || d.getHeight() < ModernTheme.px(560)) {
            d.setSize(
                    Math.max(d.getWidth(), ModernTheme.px(720)),
                    Math.max(d.getHeight(), ModernTheme.px(560)));
        }
        d.setLocationRelativeTo(owner);
        SwingUtilities.invokeLater(content.sendButton::requestFocusInWindow);
        d.setVisible(true);
        return send[0];
    }

    /**
     * Package-private holder for the constructed preview UI, enabling direct
     * inspection and interaction in headless/EDT unit tests without blocking on
     * a modal dialog.
     */
    static final class PreviewContent {

        final JPanel root;
        final JTextField toField;
        final JTextField subjectField;
        final JTextArea bodyArea;
        final PrimaryButton sendButton;
        final JButton cancelButton;
        final List<JCheckBox> extraCheckBoxes;

        PreviewContent(JPanel root, JTextField toField, JTextField subjectField, JTextArea bodyArea,
                PrimaryButton sendButton, JButton cancelButton, List<JCheckBox> extraCheckBoxes) {
            this.root = root;
            this.toField = toField;
            this.subjectField = subjectField;
            this.bodyArea = bodyArea;
            this.sendButton = sendButton;
            this.cancelButton = cancelButton;
            this.extraCheckBoxes = extraCheckBoxes;
        }
    }

    static PreviewContent buildContent(final SimpleMail mail, final List<File> files,
            final List<MailAdditionalAttachment> extras, final Runnable onCancel, final Runnable onConfirmed) {
        final JTextField to = ModernTheme.roomy(new JTextField(nz(mail.getRecipientsAddress())));
        to.setName("mailpreview.to");
        final JTextField subject = ModernTheme.roomy(new JTextField(nz(mail.getSubject())));
        subject.setName("mailpreview.subject");
        subject.setFont(ModernTheme.font(2, Font.BOLD));

        final JTextArea text = new JTextArea(nz(mail.getText()), 13, 60);
        text.setName("mailpreview.body");
        text.setFont(ModernTheme.font(1, Font.PLAIN));
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setBackground(ModernTheme.cardBackground());
        text.setForeground(ModernTheme.foreground());
        text.setBorder(BorderFactory.createEmptyBorder(
                ModernTheme.px(10), ModernTheme.px(12), ModernTheme.px(10), ModernTheme.px(12)));
        text.setCaretPosition(0);

        // Header banner (icon + title + sender subtitle)
        JPanel header = new JPanel(new BorderLayout(ModernTheme.px(10), 0));
        header.setOpaque(false);
        ImageIcon mailIcon = scaledIcon("/images/22/mail_send.png", 22);
        if (mailIcon != null) {
            JLabel iconLabel = new JLabel(mailIcon);
            iconLabel.setVerticalAlignment(JLabel.CENTER);
            header.add(iconLabel, BorderLayout.WEST);
        }
        JPanel titleBox = new JPanel();
        titleBox.setOpaque(false);
        titleBox.setLayout(new BoxLayout(titleBox, BoxLayout.Y_AXIS));
        JLabel title = new JLabel(Messages.MAIL_PREVIEW_TITLE.toString());
        title.setFont(ModernTheme.font(5, Font.BOLD));
        title.setForeground(ModernTheme.foreground());
        titleBox.add(title);
        String senderLine = formatSender(mail);
        if (!senderLine.isEmpty()) {
            JLabel fromLabel = new JLabel(Messages.MAIL_PREVIEW_FROM + ": " + senderLine);
            fromLabel.setName("mailpreview.from");
            fromLabel.setFont(ModernTheme.font(-1, Font.PLAIN));
            fromLabel.setForeground(ModernTheme.muted());
            titleBox.add(Box.createVerticalStrut(ModernTheme.px(2)));
            titleBox.add(fromLabel);
        }
        header.add(titleBox, BorderLayout.CENTER);

        // Envelope card (To, Cc, Bcc, Subject, Attachments, Optional additional documents)
        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        int row = 0;
        row = add(form, row, Messages.MAIL_PREVIEW_TO.toString(), to, true);

        List<String> ccAddresses = effectiveAddresses(mail.getCcAddresses(), mail.getCCAddress());
        if (!ccAddresses.isEmpty()) {
            JPanel ccPanel = recipientChips(ccAddresses, "mailpreview.cc",
                    ModernTheme.accentSoft(),
                    ModernTheme.blend(ModernTheme.accent(), ModernTheme.border(), 0.45f));
            row = add(form, row, "Cc", ccPanel, false);
        }

        List<String> bccAddresses = effectiveAddresses(mail.getBccAddresses(), mail.getBccAddress());
        if (!bccAddresses.isEmpty()) {
            Color bccBg = ModernTheme.isDark()
                    ? new Color(72, 60, 36)
                    : new Color(254, 243, 199);
            Color bccBorder = ModernTheme.isDark()
                    ? new Color(138, 110, 56)
                    : new Color(245, 194, 107);
            JPanel bccPanel = recipientChips(bccAddresses, "mailpreview.bcc", bccBg, bccBorder);
            row = add(form, row, "Bcc", bccPanel, false);
        }

        row = add(form, row, Messages.MAIL_PREVIEW_SUBJECT.toString(), subject, true);

        // Primary attachments: wrapping pills, click opens the file
        JPanel attachments = new JPanel(new WrapLayout(FlowLayout.LEFT, ModernTheme.px(6), ModernTheme.px(4)));
        attachments.setName("mailpreview.attachments");
        attachments.setOpaque(false);
        if (files.isEmpty()) {
            attachments.add(muted(Messages.MAIL_PREVIEW_NO_FILES.toString()));
        } else {
            ImageIcon fileIcon = scaledIcon("/images/16/fileexport.png", 14);
            for (final File f : files) {
                JButton b = attachmentButton(f, fileIcon);
                attachments.add(b);
            }
        }
        row = add(form, row, Messages.MAIL_PREVIEW_FILES.toString(), attachments, false);

        // Live attachment count label for the footer
        final JLabel countLabel = new JLabel();
        countLabel.setName("mailpreview.attachmentCount");
        countLabel.setFont(ModernTheme.font(-1, Font.PLAIN));
        countLabel.setForeground(ModernTheme.muted());

        // Optional additional / dependent documents
        final List<JCheckBox> extraBoxes = new ArrayList<JCheckBox>();
        final Runnable updateCount = () -> {
            int total = files.size();
            for (JCheckBox cb : extraBoxes) {
                if (cb.isSelected()) {
                    total++;
                }
            }
            countLabel.setText(String.format(Messages.MAIL_PREVIEW_ATTACHMENT_COUNT.toString(), total));
        };

        if (!extras.isEmpty()) {
            GridBagConstraints sepC = new GridBagConstraints();
            sepC.gridy = row++;
            sepC.gridx = 0;
            sepC.gridwidth = 2;
            sepC.fill = GridBagConstraints.HORIZONTAL;
            sepC.insets = new Insets(ModernTheme.px(8), 0, ModernTheme.px(6), 0);
            JSeparator sep = new JSeparator();
            sep.setForeground(ModernTheme.border());
            form.add(sep, sepC);

            JPanel extrasPanel = new JPanel();
            extrasPanel.setName("mailpreview.extras");
            extrasPanel.setOpaque(false);
            extrasPanel.setLayout(new BoxLayout(extrasPanel, BoxLayout.Y_AXIS));

            JPanel checksPanel = new JPanel(new WrapLayout(FlowLayout.LEFT, ModernTheme.px(10), ModernTheme.px(3)));
            checksPanel.setOpaque(false);
            checksPanel.setAlignmentX(JComponent.LEFT_ALIGNMENT);

            for (int i = 0; i < extras.size(); i++) {
                final MailAdditionalAttachment extra = extras.get(i);
                JCheckBox cb = new JCheckBox(extra.getLabel(), extra.isSelected());
                cb.setName("mailpreview.extra." + i);
                cb.setOpaque(false);
                cb.setFont(ModernTheme.font(0, Font.PLAIN));
                cb.setForeground(ModernTheme.foreground());
                cb.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                if (!extra.getTooltip().isEmpty()) {
                    cb.setToolTipText(extra.getTooltip());
                }
                cb.addActionListener(e -> updateCount.run());
                extraBoxes.add(cb);
                checksPanel.add(cb);
            }
            extrasPanel.add(checksPanel);

            JLabel hint = new JLabel(Messages.MAIL_PREVIEW_EXTRA_DOCS_HINT.toString());
            hint.setFont(ModernTheme.font(-2, Font.PLAIN));
            hint.setForeground(ModernTheme.muted());
            hint.setBorder(BorderFactory.createEmptyBorder(ModernTheme.px(2), ModernTheme.px(4), 0, 0));
            hint.setAlignmentX(JComponent.LEFT_ALIGNMENT);
            extrasPanel.add(hint);

            row = add(form, row, Messages.MAIL_PREVIEW_EXTRA_DOCS.toString(), extrasPanel, false);
        }
        updateCount.run();

        RoundedCard envelopeCard = new RoundedCard(new BorderLayout());
        envelopeCard.setBorder(ModernTheme.padding(10, 14));
        envelopeCard.add(form, BorderLayout.CENTER);

        // Message body card (HTML preview+source tabs or plain text)
        JComponent body;
        if (SimpleMail.isHtml(text.getText())) {
            body = htmlBody(text);
        } else {
            JScrollPane scroll = new JScrollPane(text);
            scroll.setBorder(BorderFactory.createEmptyBorder());
            scroll.getViewport().setBackground(ModernTheme.cardBackground());
            body = scroll;
        }
        RoundedCard bodyCard = new RoundedCard(new BorderLayout());
        bodyCard.setBorder(ModernTheme.padding(4, 4));
        bodyCard.add(body, BorderLayout.CENTER);

        JPanel center = new JPanel(new BorderLayout(0, ModernTheme.px(10)));
        center.setOpaque(false);
        center.add(envelopeCard, BorderLayout.NORTH);
        center.add(bodyCard, BorderLayout.CENTER);

        // Footer bar (attachment count on left, Cancel + Send on right)
        JButton cancel = ModernTheme.actionButton(new JButton(Messages.MAIL_PREVIEW_CANCEL.toString()), null);
        cancel.setName("mailpreview.cancel");
        cancel.addActionListener(e -> {
            if (onCancel != null) {
                onCancel.run();
            }
        });
        PrimaryButton ok = new PrimaryButton(Messages.MAIL_PREVIEW_SEND.toString(), "/images/22/mail_send.png");
        ok.setName("mailpreview.send");
        ok.addActionListener(e -> {
            String address = to.getText().trim();
            if (!MAIL.matcher(address).matches()) {
                Popup.notice(Messages.NO_MAIL_DEFINED + ": " + address);
                to.requestFocusInWindow();
                return;
            }
            mail.setRecipientsAddress(address);
            mail.setSubject(subject.getText());
            mail.setText(text.getText());
            for (int i = 0; i < extras.size() && i < extraBoxes.size(); i++) {
                extras.get(i).setSelected(extraBoxes.get(i).isSelected());
            }
            MailAdditionalAttachment.savePreferences(extras);
            if (onConfirmed != null) {
                onConfirmed.run();
            }
        });

        JPanel rightButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(8), 0));
        rightButtons.setOpaque(false);
        rightButtons.add(cancel);
        rightButtons.add(ok);

        JPanel footer = new JPanel(new BorderLayout(ModernTheme.px(12), 0));
        footer.setOpaque(false);
        footer.add(countLabel, BorderLayout.WEST);
        footer.add(rightButtons, BorderLayout.EAST);

        JPanel root = new JPanel(new BorderLayout(0, ModernTheme.px(12)));
        root.setBackground(ModernTheme.background());
        root.setBorder(BorderFactory.createEmptyBorder(
                ModernTheme.px(14), ModernTheme.px(16), ModernTheme.px(14), ModernTheme.px(16)));
        root.add(header, BorderLayout.NORTH);
        root.add(center, BorderLayout.CENTER);
        root.add(footer, BorderLayout.SOUTH);

        return new PreviewContent(root, to, subject, text, ok, cancel, extraBoxes);
    }

    /**
     * Collects effective recipient addresses from both the parsed list and the
     * raw semicolon/comma-separated string.
     */
    static List<String> effectiveAddresses(List<String> parsed, String raw) {
        List<String> result = new ArrayList<String>();
        if (parsed != null) {
            for (String a : parsed) {
                if (a != null && !a.trim().isEmpty() && !result.contains(a.trim())) {
                    result.add(a.trim());
                }
            }
        }
        if (result.isEmpty() && raw != null && !raw.trim().isEmpty()) {
            for (String a : raw.split("[;,]")) {
                String t = a.trim();
                if (!t.isEmpty() && !result.contains(t)) {
                    result.add(t);
                }
            }
        }
        return result;
    }

    /**
     * The rendered HTML mail and, in a second tab, its source
     *
     * @param source the text of the mail (edited there)
     * @return the tabs
     */
    static JTabbedPane htmlBody(JTextArea source) {
        JEditorPane view = new JEditorPane();
        view.setName("mailpreview.html");
        view.setEditable(false);
        view.setContentType("text/html");
        view.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, Boolean.TRUE);
        view.setFont(ModernTheme.font(1, Font.PLAIN));
        view.setBackground(ModernTheme.cardBackground());
        view.setBorder(BorderFactory.createEmptyBorder(
                ModernTheme.px(10), ModernTheme.px(12), ModernTheme.px(10), ModernTheme.px(12)));
        view.addHyperlinkListener(e -> {
            if (e.getEventType() == javax.swing.event.HyperlinkEvent.EventType.ACTIVATED && e.getURL() != null) {
                try {
                    java.awt.Desktop.getDesktop().browse(e.getURL().toURI());
                } catch (Exception ex) {
                    mpv5.logging.Log.Debug(MailPreviewDialog.class, ex);
                }
            }
        });
        render(view, source.getText());
        source.setFont(new Font(Font.MONOSPACED, Font.PLAIN, ModernTheme.font(0, Font.PLAIN).getSize()));

        JScrollPane previewScroll = new JScrollPane(view);
        previewScroll.setBorder(BorderFactory.createEmptyBorder());
        previewScroll.getViewport().setBackground(ModernTheme.cardBackground());
        JScrollPane sourceScroll = new JScrollPane(source);
        sourceScroll.setBorder(BorderFactory.createEmptyBorder());
        sourceScroll.getViewport().setBackground(ModernTheme.cardBackground());

        JTabbedPane tabs = new JTabbedPane();
        tabs.setUI(new ModernTabbedPaneUI(javax.swing.SwingConstants.TRAILING));
        tabs.addTab(Messages.MAIL_PREVIEW_RENDERED.toString(), previewScroll);
        tabs.addTab(Messages.MAIL_PREVIEW_SOURCE.toString(), sourceScroll);
        //changes in the source show in the preview
        tabs.addChangeListener(e -> {
            if (tabs.getSelectedIndex() == 0) {
                render(view, source.getText());
            }
        });
        return tabs;
    }

    private static void render(JEditorPane view, String html) {
        try {
            view.setText(html);
        } catch (Exception e) {
            //broken HTML: show it as text rather than nothing
            mpv5.logging.Log.Debug(MailPreviewDialog.class, e);
            view.setContentType("text/plain");
            view.setText(html);
        }
        view.setCaretPosition(0);
    }

    private static JPanel recipientChips(List<String> addresses, String name, Color bg, Color border) {
        JPanel panel = new JPanel(new WrapLayout(FlowLayout.LEFT, ModernTheme.px(6), ModernTheme.px(3)));
        panel.setName(name);
        panel.setOpaque(false);
        String tip = Messages.MAIL_PREVIEW_COPY_SETTINGS.toString();
        for (String addr : addresses) {
            JLabel chip = new PillLabel(addr, bg, border);
            chip.setToolTipText(tip);
            panel.add(chip);
        }
        return panel;
    }

    private static JButton attachmentButton(final File f, ImageIcon icon) {
        JButton b = new JButton(f.getName() + "  (" + size(f) + ")");
        if (icon != null) {
            b.setIcon(icon);
            b.setIconTextGap(ModernTheme.px(6));
        }
        b.setFont(ModernTheme.font(-1, Font.PLAIN));
        b.setForeground(ModernTheme.foreground());
        b.setBackground(ModernTheme.background());
        b.setFocusPainted(false);
        b.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(ModernTheme.border(), 1, true),
                BorderFactory.createEmptyBorder(ModernTheme.px(4), ModernTheme.px(9), ModernTheme.px(4), ModernTheme.px(9))));
        b.setToolTipText(f.getPath());
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.addActionListener(e -> FileDirectoryHandler.open(f));
        return b;
    }

    private static String formatSender(SimpleMail mail) {
        String addr = nz(mail.getSenderAddress()).trim();
        String name = nz(mail.getSenderName()).trim();
        if (addr.isEmpty()) {
            return name;
        }
        if (name.isEmpty() || name.equalsIgnoreCase(addr)) {
            return addr;
        }
        return name + " <" + addr + ">";
    }

    private static ImageIcon scaledIcon(String path, int size) {
        URL url = MailPreviewDialog.class.getResource(path);
        if (url == null) {
            return null;
        }
        int px = ModernTheme.px(size);
        Image img = new ImageIcon(url).getImage().getScaledInstance(px, px, Image.SCALE_SMOOTH);
        return new ImageIcon(img);
    }

    private static int add(JPanel form, int row, String label, JComponent field, boolean centerLabel) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = row;
        c.gridx = 0;
        c.anchor = centerLabel ? GridBagConstraints.WEST : GridBagConstraints.NORTHWEST;
        c.insets = new Insets(
                centerLabel ? ModernTheme.px(4) : ModernTheme.px(7),
                0,
                ModernTheme.px(4),
                ModernTheme.px(14));
        JLabel l = new JLabel(label);
        l.setFont(ModernTheme.font(0, Font.BOLD));
        l.setForeground(ModernTheme.muted());
        form.add(l, c);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(ModernTheme.px(4), 0, ModernTheme.px(4), 0);
        form.add(field, c);
        return row + 1;
    }

    private static JLabel muted(String s) {
        JLabel l = new JLabel(s);
        l.setFont(ModernTheme.font(0, Font.PLAIN));
        l.setForeground(ModernTheme.muted());
        return l;
    }

    private static String size(File f) {
        long b = f.length();
        return b >= 1024 * 1024 ? String.format("%.1f MB", b / 1048576d) : Math.max(1, Math.round(b / 1024d)) + " KB";
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /**
     * Rounded surface container matching the modern YaBS card style.
     */
    private static final class RoundedCard extends JPanel {

        private static final long serialVersionUID = 1L;

        RoundedCard(java.awt.LayoutManager layout) {
            super(layout);
            setOpaque(false);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int r = ModernTheme.px(10);
            g2.setColor(ModernTheme.cardBackground());
            g2.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, r, r);
            g2.setColor(ModernTheme.border());
            g2.setStroke(new BasicStroke(1f));
            g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, r, r);
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /**
     * Rounded pill label used to display CC and BCC recipient addresses clearly.
     */
    private static final class PillLabel extends JLabel {

        private static final long serialVersionUID = 1L;
        private final Color bg;
        private final Color borderColor;

        PillLabel(String text, Color bg, Color borderColor) {
            super(text);
            this.bg = bg;
            this.borderColor = borderColor;
            setFont(ModernTheme.font(-1, Font.PLAIN));
            setForeground(ModernTheme.foreground());
            setBorder(BorderFactory.createEmptyBorder(
                    ModernTheme.px(3), ModernTheme.px(9), ModernTheme.px(3), ModernTheme.px(9)));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int r = getHeight();
            g2.setColor(bg);
            g2.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, r, r);
            g2.setColor(borderColor);
            g2.setStroke(new BasicStroke(1f));
            g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, r, r);
            g2.dispose();
            super.paintComponent(g);
        }
    }
}
