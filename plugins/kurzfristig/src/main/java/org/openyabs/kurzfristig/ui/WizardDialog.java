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
import java.awt.Window;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;

/**
 * A simple step-by-step assistant: a list of steps on the left, the current
 * step on the right, Back / Next / Finish. Each step may check its input
 * before the next one is shown ({@link Step#leave}) and refresh itself when
 * it is shown ({@link Step#enter}).
 */
class WizardDialog extends JDialog {

    private static final long serialVersionUID = 1L;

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
    private final JButton back = new JButton("< Zurück");
    private final JButton next = new JButton("Weiter >");
    private final JButton finish = new JButton("Fertigstellen");
    private final JButton cancel = new JButton("Abbrechen");
    private final JPanel stepList = new JPanel();
    private Supplier<String> onFinish = () -> null;
    private int index;
    private boolean finished;

    WizardDialog(Component parent, String caption) {
        super(parent == null ? null : SwingUtilities.getWindowAncestor(parent), caption, ModalityType.APPLICATION_MODAL);
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        stepList.setLayout(new BoxLayout(stepList, BoxLayout.Y_AXIS));
        stepList.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        stepList.setBackground(new Color(243, 244, 246));
        stepList.setPreferredSize(new Dimension(210, 10));

        title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D() + 4f));
        JPanel head = new JPanel(new BorderLayout(0, 4));
        head.setBorder(BorderFactory.createEmptyBorder(12, 12, 4, 12));
        head.add(title, BorderLayout.NORTH);
        head.add(hint, BorderLayout.CENTER);

        message.setForeground(new Color(185, 28, 28));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.add(cancel);
        buttons.add(back);
        buttons.add(next);
        buttons.add(finish);
        JPanel south = new JPanel(new BorderLayout());
        south.setBorder(BorderFactory.createEmptyBorder(0, 12, 6, 6));
        south.add(message, BorderLayout.CENTER);
        south.add(buttons, BorderLayout.EAST);
        south.add(Ui.disclaimer(), BorderLayout.SOUTH);

        JPanel right = new JPanel(new BorderLayout());
        right.add(head, BorderLayout.NORTH);
        right.add(cards, BorderLayout.CENTER);
        right.add(south, BorderLayout.SOUTH);

        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(stepList, BorderLayout.WEST);
        getContentPane().add(right, BorderLayout.CENTER);

        back.addActionListener(e -> show(index - 1, false));
        next.addActionListener(e -> show(index + 1, true));
        cancel.addActionListener(e -> dispose());
        finish.addActionListener(e -> doFinish());
    }

    WizardDialog step(Step s) {
        steps.add(s);
        cards.add(s.content, String.valueOf(steps.size() - 1));
        JLabel l = new JLabel((steps.size()) + ". " + s.title);
        l.setBorder(BorderFactory.createEmptyBorder(6, 0, 6, 0));
        stepLabels.add(l);
        stepList.add(l);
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
        stepList.add(Box.createVerticalGlue());
        setSize(width, height);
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
            JLabel l = stepLabels.get(k);
            l.setFont(l.getFont().deriveFont(k == i ? Font.BOLD : Font.PLAIN));
            l.setForeground(k < i ? new Color(21, 128, 61) : k == i ? Color.BLACK : Color.GRAY);
            l.setText((k < i ? "\u2713 " : (k + 1) + ". ") + steps.get(k).title);
        }
        back.setEnabled(i > 0);
        next.setEnabled(i < steps.size() - 1);
        finish.setEnabled(i == steps.size() - 1);
        getRootPane().setDefaultButton(i == steps.size() - 1 ? finish : next);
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
