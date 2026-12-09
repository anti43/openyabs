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
package org.openyabs.kurzfristig.ui;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;

/**
 * A step-by-step assistant in the style of the YaBS document wizard: the
 * steps as a bar on top, the current step below, Cancel on the left and
 * Back / Next on the right (Next becomes the finish button on the last step).
 * Each step may check its input before the next one is shown
 * ({@link Step#leave}) and refresh itself when it is shown
 * ({@link Step#enter}).
 */
class WizardDialog extends JDialog {

    private static final long serialVersionUID = 1L;
    private static final Color ERROR = new Color(185, 28, 28);

    /**
     * One step.
     */
    static class Step {

        final String title;
        final String hint;
        final JComponent content;

        Step(String title, String hint, JComponent content) {
            this.title = title;
            this.hint = hint;
            this.content = content;
        }

        /**
         * called when the step is shown
         */
        void enter() {
        }

        /**
         * called before the next step is shown
         *
         * @return null to go on, or a message why not
         */
        String leave() {
            return null;
        }
    }

    private final List<Step> steps = new ArrayList<>();
    private final List<JLabel> stepLabels = new ArrayList<>();
    private final JPanel cards = new JPanel(new CardLayout());
    private final JLabel title = new JLabel();
    private final JLabel hint = new JLabel();
    private final JLabel message = new JLabel(" ");
    private final JButton back = new JButton("\u2190 Zurück");
    private final PrimaryButton next = new PrimaryButton("Weiter \u2192", null);
    private final JButton cancel = new JButton("Abbrechen");
    private final JPanel stepBar = new JPanel(new GridLayout(1, 0, ModernTheme.px(6), 0));
    private String finishText = "Fertigstellen";
    private Supplier<String> onFinish = () -> null;
    private int index;
    private boolean finished;

    WizardDialog(Component parent, String caption) {
        super(parent == null ? null : SwingUtilities.getWindowAncestor(parent), caption, ModalityType.APPLICATION_MODAL);
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        stepBar.setOpaque(false);

        title.setFont(ModernTheme.font(5, Font.BOLD));
        hint.setForeground(ModernTheme.muted());
        JPanel head = new JPanel(new BorderLayout(0, ModernTheme.px(3)));
        head.setOpaque(false);
        head.setBorder(BorderFactory.createEmptyBorder(ModernTheme.px(12), ModernTheme.px(2), ModernTheme.px(8), 0));
        head.add(title, BorderLayout.NORTH);
        head.add(hint, BorderLayout.CENTER);

        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        top.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, ModernTheme.border()),
                BorderFactory.createEmptyBorder(0, 0, ModernTheme.px(4), 0)));
        top.add(stepBar, BorderLayout.NORTH);
        top.add(head, BorderLayout.CENTER);

        cards.setOpaque(false);
        cards.setBorder(BorderFactory.createEmptyBorder(ModernTheme.px(10), 0, ModernTheme.px(10), 0));

        message.setForeground(ERROR);
        message.setFont(ModernTheme.font(0, Font.BOLD));
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        left.setOpaque(false);
        left.add(cancel);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(8), 0));
        right.setOpaque(false);
        right.add(back);
        right.add(next);
        JPanel footer = new JPanel(new BorderLayout(ModernTheme.px(12), 0));
        footer.setOpaque(false);
        footer.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, ModernTheme.border()),
                BorderFactory.createEmptyBorder(ModernTheme.px(10), 0, 0, 0)));
        footer.add(left, BorderLayout.WEST);
        footer.add(message, BorderLayout.CENTER);
        footer.add(right, BorderLayout.EAST);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(ModernTheme.background());
        root.setBorder(ModernTheme.padding(12, 16));
        root.add(top, BorderLayout.NORTH);
        root.add(cards, BorderLayout.CENTER);
        root.add(footer, BorderLayout.SOUTH);
        setContentPane(root);

        back.addActionListener(e -> show(index - 1, false));
        next.addActionListener(e -> {
            if (index == steps.size() - 1) {
                doFinish();
            } else {
                show(index + 1, true);
            }
        });
        cancel.addActionListener(e -> dispose());
        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
    }

    WizardDialog step(Step s) {
        steps.add(s);
        s.content.setOpaque(false);
        cards.add(s.content, String.valueOf(steps.size() - 1));
        JLabel l = new JLabel(s.title, SwingConstants.CENTER);
        l.setOpaque(true);
        stepLabels.add(l);
        stepBar.add(l);
        return this;
    }

    /**
     * @param text caption of the button on the last step (default
     * "Fertigstellen")
     */
    WizardDialog finishText(String text) {
        this.finishText = text;
        return this;
    }

    /**
     * @param action runs on finish; returns null on success or an error
     * message (the dialog stays open)
     */
    WizardDialog onFinish(Supplier<String> action) {
        this.onFinish = action;
        return this;
    }

    /**
     * Shows the dialog (modal).
     *
     * @return true if finished
     */
    boolean open(int width, int height) {
        setMinimumSize(new Dimension(ModernTheme.px(760), ModernTheme.px(520)));
        setSize(Math.max(ModernTheme.px(width), ModernTheme.px(860)), ModernTheme.px(height));
        setLocationRelativeTo(getOwner());
        show(0, false);
        setVisible(true);
        return finished;
    }

    private void show(int i, boolean forward) {
        if (i < 0 || i >= steps.size()) {
            return;
        }
        if (forward) {
            String why;
            try {
                why = steps.get(index).leave();
            } catch (RuntimeException ex) {
                why = ex.getMessage();
            }
            if (why != null) {
                message.setText("<html>" + Ui.escape(why) + "</html>");
                return;
            }
        }
        message.setText(" ");
        index = i;
        Step s = steps.get(i);
        try {
            s.enter();
        } catch (RuntimeException ex) {
            message.setText("<html>" + Ui.escape(ex.getMessage()) + "</html>");
        }
        title.setText(s.title);
        hint.setText("<html>" + Ui.escape(s.hint) + "</html>");
        ((CardLayout) cards.getLayout()).show(cards, String.valueOf(i));
        for (int k = 0; k < stepLabels.size(); k++) {
            paintStep(stepLabels.get(k), k, i);
        }
        back.setEnabled(i > 0);
        boolean last = i == steps.size() - 1;
        next.setText(last ? finishText : "Weiter \u2192");
        getRootPane().setDefaultButton(next);
    }

    private void paintStep(JLabel l, int k, int current) {
        String t = steps.get(k).title;
        if (k == current) {
            l.setBackground(ModernTheme.accent());
            l.setForeground(Color.WHITE);
            l.setFont(ModernTheme.font(0, Font.BOLD));
            l.setText((k + 1) + "  " + t);
            l.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(ModernTheme.accent(), 1), ModernTheme.padding(6, 8)));
        } else if (k < current) {
            l.setBackground(ModernTheme.accentSoft());
            l.setForeground(ModernTheme.foreground());
            l.setFont(ModernTheme.font(0, Font.BOLD));
            l.setText("\u2713  " + t);
            l.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(ModernTheme.border(), 1), ModernTheme.padding(6, 8)));
        } else {
            l.setBackground(ModernTheme.cardBackground());
            l.setForeground(ModernTheme.muted());
            l.setFont(ModernTheme.font(0, Font.PLAIN));
            l.setText((k + 1) + "  " + t);
            l.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(ModernTheme.border(), 1), ModernTheme.padding(6, 8)));
        }
    }

    private void doFinish() {
        String why;
        try {
            why = steps.get(index).leave();
            if (why == null) {
                why = onFinish.get();
            }
        } catch (RuntimeException ex) {
            why = ex.getMessage() == null ? ex.toString() : ex.getMessage();
        }
        if (why != null) {
            message.setText("<html>" + Ui.escape(why) + "</html>");
            return;
        }
        finished = true;
        dispose();
    }

    static Window window(Component c) {
        return c == null ? null : SwingUtilities.getWindowAncestor(c);
    }
}
