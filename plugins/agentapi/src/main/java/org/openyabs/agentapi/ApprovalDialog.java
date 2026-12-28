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
package org.openyabs.agentapi;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GraphicsEnvironment;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import mpv5.logging.Log;
import mpv5.plugin.api.ExtensionContext;

/**
 * Asks the user whether an agent may do something. No answer in time, a closed
 * window or no display mean no.
 */
final class ApprovalDialog implements AgentTools.Approver {

    static final int SECONDS = 120;
    private final ExtensionContext yabs;

    ApprovalDialog(ExtensionContext yabs) {
        this.yabs = yabs;
    }

    @Override
    public String tr(String key, Object... args) {
        return yabs.tr(key, args);
    }

    @Override
    public boolean approve(String summary) {
        if (GraphicsEnvironment.isHeadless() || SwingUtilities.isEventDispatchThread()) {
            return false;
        }
        CompletableFuture<Boolean> answer = new CompletableFuture<Boolean>();
        JDialog[] shown = new JDialog[1];
        SwingUtilities.invokeLater(() -> {
            if (!answer.isDone()) {
                try {
                    shown[0] = show(summary, answer);
                } catch (RuntimeException e) {
                    Log.Debug(ApprovalDialog.class, e);
                    answer.complete(false);
                }
            }
        });
        try {
            answer.completeOnTimeout(false, SECONDS, TimeUnit.SECONDS);
            return answer.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            answer.complete(false);
            return false;
        } catch (java.util.concurrent.ExecutionException e) {
            return false;
        } finally {
            SwingUtilities.invokeLater(() -> {
                if (shown[0] != null) {
                    shown[0].dispose();
                }
            });
        }
    }

    private JDialog show(String summary, CompletableFuture<Boolean> answer) {
        JDialog d = new JDialog(mpv5.ui.dialogs.Popup.owner(), yabs.tr("approve.title"), java.awt.Dialog.ModalityType.MODELESS);
        d.setAlwaysOnTop(true);
        d.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        //plain text: names in the data can not format or fake the dialog
        JTextArea text = new JTextArea(summary);
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setCaretPosition(0);
        JScrollPane scroll = new JScrollPane(text);
        scroll.setPreferredSize(new Dimension(560, 260));
        JButton no = new JButton(yabs.tr("approve.no"));
        no.addActionListener(e -> answer.complete(false));
        JButton yes = new JButton(yabs.tr("approve.yes"));
        yes.addActionListener(e -> answer.complete(true));
        d.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosed(java.awt.event.WindowEvent e) {
                answer.complete(false);
            }
        });
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.add(no);
        buttons.add(yes);
        JPanel p = new JPanel(new BorderLayout(8, 8));
        p.setBorder(BorderFactory.createEmptyBorder(12, 12, 8, 12));
        p.add(new JLabel(yabs.tr("approve.question", SECONDS)), BorderLayout.NORTH);
        p.add(scroll, BorderLayout.CENTER);
        p.add(buttons, BorderLayout.SOUTH);
        d.setContentPane(p);
        //Enter typed for another window must not agree
        d.getRootPane().setDefaultButton(no);
        d.pack();
        d.setLocationRelativeTo(d.getOwner());
        d.setVisible(true);
        no.requestFocusInWindow();
        return d;
    }
}
