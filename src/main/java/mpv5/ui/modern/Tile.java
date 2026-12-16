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
package mpv5.ui.modern;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;
import mpv5.ui.modern.ModernTheme;

/**
 * A figure on top of the view (as on the desk of YaBS): title, number and a
 * line of detail; a click filters the list
 */
public final class Tile extends JPanel {

    private static final long serialVersionUID = 1L;
    private final JLabel value = new JLabel("–");
    private final JLabel detail = new JLabel(" ");
    private final Color color;
    private Runnable click;

    /**
     * @param title
     * @param color the bar on the left and the number when not 0; null: accent
     */
    public Tile(String title, Color color) {
        super(new BorderLayout(0, ModernTheme.px(2)));
        this.color = color;
        setBackground(ModernTheme.cardBackground());
        setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, ModernTheme.px(4), 0, 0, color == null ? ModernTheme.accent() : color),
                BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1, 0, 1, 1, ModernTheme.border()),
                        ModernTheme.padding(8, 12))));
        JLabel t = new JLabel(title);
        t.setForeground(ModernTheme.muted());
        t.setFont(ModernTheme.font(-1, Font.BOLD));
        value.setFont(ModernTheme.font(8, Font.BOLD));
        detail.setForeground(ModernTheme.muted());
        detail.setFont(ModernTheme.font(-1, Font.PLAIN));
        add(t, BorderLayout.NORTH);
        add(value, BorderLayout.CENTER);
        add(detail, BorderLayout.SOUTH);
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (click != null) {
                    click.run();
                }
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                if (click != null) {
                    setBackground(ModernTheme.accentSoft());
                }
            }

            @Override
            public void mouseExited(MouseEvent e) {
                setBackground(ModernTheme.cardBackground());
            }
        });
    }

    public Tile onClick(String tip, Runnable r) {
        click = r;
        setToolTipText(tip);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return this;
    }

    /**
     * @param shown the value as text
     * @param highlight in the color of the tile
     */
    public void set(String shown, boolean highlight, String text) {
        value.setText(shown);
        value.setForeground(highlight && color != null ? color : ModernTheme.foreground());
        detail.setText(text == null || text.isEmpty() ? " " : text);
    }

    public void set(int n, String text) {
        value.setText(String.valueOf(n));
        value.setForeground(n != 0 && color != null ? color : ModernTheme.foreground());
        detail.setText(text == null || text.isEmpty() ? " " : text);
    }
}
