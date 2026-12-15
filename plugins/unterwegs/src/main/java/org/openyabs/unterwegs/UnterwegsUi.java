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
package org.openyabs.unterwegs;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.image.BufferedImage;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.table.DefaultTableModel;
import mpv5.logging.Log;
import mpv5.plugin.api.ExtensionContext;
import mpv5.plugin.api.PluginSettings;
import org.openyabs.unterwegs.UnterwegsStore.Token;

/**
 * Setup of YaBS unterwegs: address and port, start and stop, the accesses of
 * the users (with their QR code), and reloading the shipped pages.
 */
final class UnterwegsUi extends JPanel {

    private static final long serialVersionUID = 1L;
    private final ExtensionContext yabs;
    private final UnterwegsPlugin plugin;
    private final JTextField url = new JTextField(28);
    private final JTextField host = new JTextField(10);
    private final JTextField port = new JTextField(5);
    private final JCheckBox autostart = new JCheckBox();
    private final JButton startStop = new JButton();
    private final JLabel status = new JLabel();
    private final DefaultTableModel tokens;
    private final List<Token> shown = new ArrayList<Token>();
    private final JTable table;

    UnterwegsUi(ExtensionContext yabs, UnterwegsPlugin plugin) {
        super(new BorderLayout(4, 4));
        this.yabs = yabs;
        this.plugin = plugin;
        PluginSettings s = yabs.settings();
        url.setText(s.get(UnterwegsPlugin.URL, "https://"));
        host.setText(s.get(UnterwegsPlugin.HOST, "127.0.0.1"));
        port.setText(s.get(UnterwegsPlugin.PORT, "8090"));
        autostart.setText(yabs.tr("f.autostart"));
        autostart.setSelected(s.getBoolean(UnterwegsPlugin.AUTOSTART, false));

        JPanel server = new JPanel(new GridLayout(0, 1));
        server.setBorder(BorderFactory.createTitledBorder(yabs.tr("t.server")));
        JPanel line1 = new JPanel(new FlowLayout(FlowLayout.LEFT));
        line1.add(new JLabel(yabs.tr("f.url")));
        line1.add(url);
        server.add(line1);
        JPanel line2 = new JPanel(new FlowLayout(FlowLayout.LEFT));
        line2.add(new JLabel(yabs.tr("f.host")));
        line2.add(host);
        line2.add(new JLabel(yabs.tr("f.port")));
        line2.add(port);
        line2.add(autostart);
        JButton save = new JButton(yabs.tr("btn.save"));
        save.addActionListener(e -> save());
        startStop.addActionListener(e -> startStop());
        line2.add(save);
        line2.add(startStop);
        line2.add(status);
        server.add(line2);
        server.add(new JLabel(yabs.tr("hint.proxy")));

        tokens = new DefaultTableModel(new String[]{yabs.tr("c.user"), yabs.tr("c.label"), yabs.tr("c.created"),
            yabs.tr("c.revoked")}, 0) {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        table = new JTable(tokens);
        JPanel access = new JPanel(new BorderLayout());
        access.setBorder(BorderFactory.createTitledBorder(yabs.tr("t.access")));
        access.add(new JScrollPane(table), BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JButton add = new JButton(yabs.tr("btn.addAccess"));
        add.addActionListener(e -> addAccess());
        JButton revoke = new JButton(yabs.tr("btn.revoke"));
        revoke.addActionListener(e -> revoke());
        JButton pages = new JButton(yabs.tr("btn.reloadPages"));
        pages.addActionListener(e -> reloadPages());
        buttons.add(add);
        buttons.add(revoke);
        buttons.add(pages);
        access.add(buttons, BorderLayout.SOUTH);

        add(server, BorderLayout.NORTH);
        add(access, BorderLayout.CENTER);
        refresh();
    }

    private void refresh() {
        boolean on = plugin.running();
        startStop.setText(yabs.tr(on ? "btn.stop" : "btn.start"));
        status.setText(yabs.tr(on ? "status.on" : "status.off", host.getText().trim(), port.getText().trim()));
        tokens.setRowCount(0);
        shown.clear();
        try {
            for (Token t : UnterwegsStore.tokens(UnterwegsStore.connection())) {
                shown.add(t);
                tokens.addRow(new Object[]{t.userName, t.label, t.created, t.revoked ? yabs.tr("yes") : ""});
            }
        } catch (Exception e) {
            Log.Debug(this, e);
        }
    }

    private void save() {
        PluginSettings s = yabs.settings();
        try {
            Integer.parseInt(port.getText().trim());
        } catch (NumberFormatException e) {
            yabs.popup(yabs.tr("err.port"));
            return;
        }
        s.set(UnterwegsPlugin.URL, url.getText().trim());
        s.set(UnterwegsPlugin.HOST, host.getText().trim());
        s.set(UnterwegsPlugin.PORT, port.getText().trim());
        s.setBoolean(UnterwegsPlugin.AUTOSTART, autostart.isSelected());
        yabs.notify(yabs.tr("saved"));
    }

    private void startStop() {
        try {
            if (plugin.running()) {
                plugin.stopServer();
            } else {
                save();
                plugin.startServer();
            }
        } catch (Exception e) {
            Log.Debug(this, e);
            yabs.error(yabs.tr("err.start", e.getMessage()));
        }
        refresh();
    }

    private void addAccess() {
        String base = url.getText().trim().replaceAll("/+$", "");
        if (!base.matches("https?://.+")) {
            yabs.popup(yabs.tr("err.url"));
            return;
        }
        try {
            Connection conn = UnterwegsStore.connection();
            JComboBox<Object[]> users = new JComboBox<Object[]>();
            try (Statement st = conn.createStatement();
                    ResultSet rs = st.executeQuery("SELECT ids, cname FROM users ORDER BY cname")) {
                while (rs.next()) {
                    users.addItem(new Object[]{rs.getInt(1), rs.getString(2)});
                }
            }
            users.setRenderer((list, value, index, sel, focus) -> new JLabel(value == null ? "" : String.valueOf(value[1])));
            JTextField label = new JTextField(16);
            JPanel p = new JPanel(new GridLayout(0, 1));
            p.add(new JLabel(yabs.tr("c.user")));
            p.add(users);
            p.add(new JLabel(yabs.tr("c.label")));
            p.add(label);
            if (JOptionPane.showConfirmDialog(this, p, yabs.tr("btn.addAccess"), JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION
                    || users.getSelectedItem() == null) {
                return;
            }
            Object[] u = (Object[]) users.getSelectedItem();
            String token = UnterwegsStore.createToken(conn, (Integer) u[0], label.getText().trim());
            String link = base + "/p/index#t=" + token;
            JTextField linkField = new JTextField(link);
            linkField.setEditable(false);
            JPanel show = new JPanel(new BorderLayout(4, 4));
            show.add(new JLabel(new ImageIcon(qr(link))), BorderLayout.CENTER);
            show.add(linkField, BorderLayout.SOUTH);
            show.add(new JLabel(yabs.tr("hint.once", u[1])), BorderLayout.NORTH);
            JOptionPane.showMessageDialog(this, show, yabs.tr("btn.addAccess"), JOptionPane.PLAIN_MESSAGE);
            refresh();
        } catch (Exception e) {
            Log.Debug(this, e);
            yabs.error(e.getMessage());
        }
    }

    private void revoke() {
        int row = table.getSelectedRow();
        if (row < 0 || row >= shown.size()) {
            return;
        }
        try {
            UnterwegsStore.revoke(UnterwegsStore.connection(), shown.get(row).id);
            refresh();
        } catch (Exception e) {
            yabs.error(e.getMessage());
        }
    }

    private void reloadPages() {
        if (JOptionPane.showConfirmDialog(this, yabs.tr("ask.reloadPages"), yabs.tr("btn.reloadPages"),
                JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
            return;
        }
        try {
            int n = UnterwegsStore.install(UnterwegsStore.connection(), true);
            yabs.notify(yabs.tr("pagesReloaded", n));
        } catch (Exception e) {
            Log.Debug(this, e);
            yabs.error(e.getMessage());
        }
    }

    static BufferedImage qr(String text) throws Exception {
        Map<EncodeHintType, Object> hints = new EnumMap<EncodeHintType, Object>(EncodeHintType.class);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        hints.put(EncodeHintType.MARGIN, 2);
        BitMatrix m = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints);
        int scale = 6;
        BufferedImage img = new BufferedImage(m.getWidth() * scale, m.getHeight() * scale, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < img.getWidth(); x++) {
            for (int y = 0; y < img.getHeight(); y++) {
                img.setRGB(x, y, m.get(x / scale, y / scale) ? Color.BLACK.getRGB() : Color.WHITE.getRGB());
            }
        }
        return img;
    }
}
