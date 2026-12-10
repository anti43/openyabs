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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import mpv5.db.objects.User;
import mpv5.mail.SimpleMail;
import mpv5.utils.export.MailAdditionalAttachment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Verifies CC/BCC visibility, modern preview layout elements, optional
 * additional document selection, and per-user preference persistence in
 * {@link MailPreviewDialog} and {@link MailAdditionalAttachment}.
 */
class MailPreviewDialogTest {

    @Test
    void ccAndBccAreShownWhenConfiguredAndHiddenWhenEmpty(@TempDir Path tmp) throws Exception {
        File primary = tmp.resolve("RE-2026-0001.pdf").toFile();
        Files.writeString(primary.toPath(), "pdf");

        SimpleMail withCopies = new SimpleMail();
        withCopies.setRecipientsAddress("customer@example.com");
        withCopies.setCCAddress("team@example.com;accounting@example.com");
        withCopies.setBccAddress("archive@example.com");
        withCopies.setSubject("Invoice RE-2026-0001");
        withCopies.setText("Hello");

        MailPreviewDialog.PreviewContent content = onEdt(() -> MailPreviewDialog.buildContent(
                withCopies, Collections.singletonList(primary), Collections.emptyList(), null, null));

        JPanel ccPanel = findByName(content.root, "mailpreview.cc", JPanel.class);
        JPanel bccPanel = findByName(content.root, "mailpreview.bcc", JPanel.class);
        assertNotNull(ccPanel, "CC panel must be shown when CC is set");
        assertNotNull(bccPanel, "BCC panel must be shown when BCC is set");
        assertEquals(Arrays.asList("team@example.com", "accounting@example.com"), labelTexts(ccPanel));
        assertEquals(Collections.singletonList("archive@example.com"), labelTexts(bccPanel));

        // Without CC/BCC, neither row is shown
        SimpleMail withoutCopies = new SimpleMail();
        withoutCopies.setRecipientsAddress("customer@example.com");
        withoutCopies.setSubject("Invoice");
        withoutCopies.setText("Hello");

        MailPreviewDialog.PreviewContent plain = onEdt(() -> MailPreviewDialog.buildContent(
                withoutCopies, Collections.singletonList(primary), Collections.emptyList(), null, null));
        assertNull(findByName(plain.root, "mailpreview.cc", JPanel.class));
        assertNull(findByName(plain.root, "mailpreview.bcc", JPanel.class));
    }

    @Test
    void additionalDocumentsDefaultUncheckedAndUpdateSelectionAndCount(@TempDir Path tmp) throws Exception {
        File primary = tmp.resolve("RE-2026-0001.pdf").toFile();
        File delivery = tmp.resolve("LS-2026-0001.pdf").toFile();
        File order = tmp.resolve("AU-2026-0001.pdf").toFile();
        Files.writeString(primary.toPath(), "primary");
        Files.writeString(delivery.toPath(), "delivery");
        Files.writeString(order.toPath(), "order");

        MailAdditionalAttachment deliveryExtra = new MailAdditionalAttachment(
                "template_11", "Delivery note", "Delivery note (RE-2026-0001)", "Delivery note",
                false, () -> delivery);
        MailAdditionalAttachment orderExtra = new MailAdditionalAttachment(
                "item_1", "Order", "Order AU-2026-0001", "Order",
                false, () -> order);
        List<MailAdditionalAttachment> extras = Arrays.asList(deliveryExtra, orderExtra);

        SimpleMail mail = new SimpleMail();
        mail.setRecipientsAddress("customer@example.com");
        mail.setSubject("Invoice");
        mail.setText("Body");

        AtomicBoolean confirmed = new AtomicBoolean(false);
        MailPreviewDialog.PreviewContent content = onEdt(() -> MailPreviewDialog.buildContent(
                mail, Collections.singletonList(primary), extras, null, () -> confirmed.set(true)));

        JPanel extrasPanel = findByName(content.root, "mailpreview.extras", JPanel.class);
        assertNotNull(extrasPanel, "Additional documents section should be visible");
        assertEquals(2, content.extraCheckBoxes.size());
        assertFalse(content.extraCheckBoxes.get(0).isSelected());
        assertFalse(content.extraCheckBoxes.get(1).isSelected());

        JLabel countLabel = findByName(content.root, "mailpreview.attachmentCount", JLabel.class);
        assertNotNull(countLabel);
        assertTrue(countLabel.getText().contains("1"), "Initial count should reflect 1 primary file: " + countLabel.getText());

        // Select the delivery note and click Send
        onEdt(() -> {
            content.extraCheckBoxes.get(0).doClick();
            return null;
        });
        assertTrue(countLabel.getText().contains("2"), "Count should update to 2 after selecting extra: " + countLabel.getText());

        onEdt(() -> {
            content.sendButton.doClick();
            return null;
        });
        assertTrue(confirmed.get(), "Send button should confirm valid mail");
        assertTrue(deliveryExtra.isSelected());
        assertFalse(orderExtra.isSelected());

        List<File> resolved = MailAdditionalAttachment.resolveSelected(extras);
        assertEquals(Collections.singletonList(delivery), resolved);
    }

    @Test
    void preferenceDefaultsFalseAndPersistsPerUser() {
        User prev = User.getCurrentUser();
        try {
            User user = new User() {
                private static final long serialVersionUID = 1L;

                @Override
                public void setPropertyAndSave(String key, String value) {
                    setProperty(key, value);
                }
            };
            User._setUser(user);

            String deliveryKey = "template_11";
            String orderKey = "item_1";

            assertFalse(MailAdditionalAttachment.isPreferred(deliveryKey), "Default preference must be false");
            assertFalse(MailAdditionalAttachment.isPreferred(orderKey), "Default preference must be false");

            MailAdditionalAttachment delivery = new MailAdditionalAttachment(
                    deliveryKey, "Delivery note", "Delivery note", "", true, () -> null);
            MailAdditionalAttachment order = new MailAdditionalAttachment(
                    orderKey, "Order", "Order", "", false, () -> null);
            MailAdditionalAttachment.savePreferences(Arrays.asList(delivery, order));

            assertTrue(MailAdditionalAttachment.isPreferred(deliveryKey), "Selected category must be remembered as true");
            assertFalse(MailAdditionalAttachment.isPreferred(orderKey), "Unselected category must stay false");

            // Unchecking later updates preference back to false
            delivery.setSelected(false);
            MailAdditionalAttachment.savePreferences(Collections.singletonList(delivery));
            assertFalse(MailAdditionalAttachment.isPreferred(deliveryKey), "Unchecked category must be updated to false");
        } finally {
            User._setUser(prev);
        }
    }

    private static <T> T onEdt(Callable<T> task) throws Exception {
        if (SwingUtilities.isEventDispatchThread()) {
            return task.call();
        }
        final Object[] result = new Object[1];
        final Exception[] error = new Exception[1];
        SwingUtilities.invokeAndWait(() -> {
            try {
                result[0] = task.call();
            } catch (Exception e) {
                error[0] = e;
            }
        });
        if (error[0] != null) {
            throw error[0];
        }
        @SuppressWarnings("unchecked")
        T value = (T) result[0];
        return value;
    }

    private static <T extends Component> T findByName(Container root, String name, Class<T> type) {
        if (name.equals(root.getName()) && type.isInstance(root)) {
            return type.cast(root);
        }
        for (Component c : root.getComponents()) {
            if (name.equals(c.getName()) && type.isInstance(c)) {
                return type.cast(c);
            }
            if (c instanceof Container) {
                T found = findByName((Container) c, name, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static List<String> labelTexts(Container container) {
        List<String> texts = new ArrayList<String>();
        for (Component c : container.getComponents()) {
            if (c instanceof JLabel) {
                texts.add(((JLabel) c).getText());
            }
        }
        return texts;
    }
}
