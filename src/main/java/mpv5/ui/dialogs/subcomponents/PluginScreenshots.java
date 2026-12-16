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
package mpv5.ui.dialogs.subcomponents;

import java.awt.BorderLayout;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.net.URL;
import java.net.URLConnection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import mpv5.globals.Messages;
import mpv5.logging.Log;
import mpv5.ui.misc.RichList;
import mpv5.ui.modern.Applets;
import mpv5.ui.modern.ModernTheme;

/**
 * The screenshots of a plugin in the plugin manager: one picture at a time,
 * fitted into the width, with previous/next and a click to see it in full
 * size. Screenshots in the plugin (jar, file) are shown at once; those on the
 * internet only after a click, then they are kept for the session.
 */
final class PluginScreenshots {

    private static final Map<String, BufferedImage> CACHE = new ConcurrentHashMap<String, BufferedImage>();
    private static final Set<String> FAILED = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    /**
     * the plugins whose online screenshots the user asked for
     */
    private static final Set<String> REQUESTED = Collections.synchronizedSet(new HashSet<String>());
    private static final Map<String, Integer> SHOWN = new ConcurrentHashMap<String, Integer>();

    private PluginScreenshots() {
    }

    /**
     * @param key the plugin (to remember the request and the shown picture)
     * @param urls the screenshots
     * @return the view, null if there are no screenshots
     */
    static JComponent view(final String key, final List<URL> urls) {
        if (urls == null || urls.isEmpty()) {
            return null;
        }
        final JPanel box = new JPanel(new BorderLayout());
        box.setOpaque(false);
        box.setName("screenshots");
        boolean online = false;
        for (URL u : urls) {
            online |= isOnline(u);
        }
        if (online && !REQUESTED.contains(key) && !allCached(urls)) {
            JPanel ask = new JPanel();
            ask.setOpaque(false);
            ask.setLayout(new javax.swing.BoxLayout(ask, javax.swing.BoxLayout.Y_AXIS));
            JButton show = new JButton(String.format(Messages.PLUGINS_SHOW_SCREENSHOTS.toString(), urls.size()));
            show.setName("showScreenshots");
            show.setAlignmentX(JComponent.LEFT_ALIGNMENT);
            show.addActionListener(e -> {
                REQUESTED.add(key);
                load(box, key, urls);
            });
            ask.add(show);
            ask.add(javax.swing.Box.createVerticalStrut(ModernTheme.px(4)));
            JComponent where = Applets.plainHint(String.format(Messages.PLUGINS_SCREENSHOTS_ONLINE.toString(), hosts(urls)));
            where.setAlignmentX(JComponent.LEFT_ALIGNMENT);
            ask.add(where);
            box.add(ask, BorderLayout.NORTH);
        } else {
            load(box, key, urls);
        }
        return box;
    }

    private static boolean isOnline(URL u) {
        return "https".equalsIgnoreCase(u.getProtocol());
    }

    private static boolean allCached(List<URL> urls) {
        for (URL u : urls) {
            if (!CACHE.containsKey(u.toString())) {
                return false;
            }
        }
        return true;
    }

    private static String hosts(List<URL> urls) {
        List<String> h = new ArrayList<String>();
        for (URL u : urls) {
            if (isOnline(u) && !h.contains(u.getHost())) {
                h.add(u.getHost());
            }
        }
        return String.join(", ", h);
    }

    private static void load(final JPanel box, final String key, final List<URL> urls) {
        if (allCached(urls)) {
            show(box, key, urls);
            return;
        }
        box.removeAll();
        JLabel loading = new JLabel(Messages.PLUGINS_SCREENSHOTS_LOADING.toString());
        loading.setForeground(ModernTheme.muted());
        box.add(loading, BorderLayout.NORTH);
        box.revalidate();
        box.repaint();
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() {
                for (URL u : urls) {
                    if (!CACHE.containsKey(u.toString())) {
                        BufferedImage img = read(u);
                        if (img != null) {
                            CACHE.put(u.toString(), img);
                        } else {
                            FAILED.add(u.toString());
                        }
                    }
                }
                return null;
            }

            @Override
            protected void done() {
                show(box, key, urls);
            }
        }.execute();
    }

    static BufferedImage read(URL u) {
        try {
            URLConnection c = u.openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            try (InputStream in = c.getInputStream()) {
                return ImageIO.read(in);
            }
        } catch (Exception e) {
            Log.Debug(PluginScreenshots.class, e);
            return null;
        }
    }

    private static void show(final JPanel box, final String key, final List<URL> urls) {
        final List<BufferedImage> images = new ArrayList<BufferedImage>();
        for (URL u : urls) {
            BufferedImage i = CACHE.get(u.toString());
            if (i != null) {
                images.add(i);
            }
        }
        box.removeAll();
        if (images.isEmpty()) {
            JLabel err = new JLabel(Messages.PLUGINS_SCREENSHOT_FAILED.toString());
            err.setForeground(RichList.RED);
            box.add(err, BorderLayout.NORTH);
        } else {
            final Picture picture = new Picture();
            final JLabel count = new JLabel();
            count.setForeground(ModernTheme.muted());
            count.setFont(ModernTheme.font(-1, Font.PLAIN));
            final JButton prev = new JButton("‹");
            final JButton next = new JButton("›");
            prev.setName("previousScreenshot");
            next.setName("nextScreenshot");
            final Runnable update = () -> {
                int n = Math.floorMod(SHOWN.getOrDefault(key, 0), images.size());
                picture.setImage(images.get(n));
                count.setText((n + 1) + " / " + images.size());
            };
            prev.addActionListener(e -> {
                SHOWN.put(key, SHOWN.getOrDefault(key, 0) - 1);
                update.run();
            });
            next.addActionListener(e -> {
                SHOWN.put(key, SHOWN.getOrDefault(key, 0) + 1);
                update.run();
            });
            update.run();
            box.add(picture, BorderLayout.CENTER);
            if (images.size() > 1) {
                JPanel nav = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, ModernTheme.px(6), ModernTheme.px(4)));
                nav.setOpaque(false);
                nav.add(prev);
                nav.add(count);
                nav.add(next);
                box.add(nav, BorderLayout.SOUTH);
            }
        }
        box.setMaximumSize(new Dimension(Integer.MAX_VALUE, box.getPreferredSize().height));
        box.revalidate();
        box.repaint();
    }

    /**
     * A screenshot fitted into the width; a click shows it in full size
     */
    static final class Picture extends JComponent {

        private static final long serialVersionUID = 1L;
        private BufferedImage image;

        Picture() {
            setName("screenshot");
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setToolTipText(Messages.PLUGINS_SCREENSHOT_ZOOM.toString());
            setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (image != null) {
                        enlarge(Picture.this, image);
                    }
                }
            });
        }

        void setImage(BufferedImage image) {
            this.image = image;
            revalidate();
            repaint();
        }

        @Override
        public Dimension getPreferredSize() {
            int h = ModernTheme.px(300);
            if (image != null) {
                int w = getWidth() > 0 ? getWidth() : ModernTheme.px(520);
                h = Math.min(h, (int) Math.round(image.getHeight() * Math.min(1.0, (double) w / image.getWidth())));
            }
            return new Dimension(ModernTheme.px(200), h + 2);
        }

        @Override
        protected void paintComponent(Graphics g) {
            if (image == null) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            int w = getWidth() - 2;
            int h = getHeight() - 2;
            double s = Math.min(1.0, Math.min((double) w / image.getWidth(), (double) h / image.getHeight()));
            int iw = (int) Math.round(image.getWidth() * s);
            int ih = (int) Math.round(image.getHeight() * s);
            g2.drawImage(image, 1, 1, iw, ih, null);
            g2.dispose();
            //the border around the picture, not the whole width
            g.setColor(ModernTheme.border());
            g.drawRect(0, 0, iw + 1, ih + 1);
        }

        @Override
        protected void paintBorder(Graphics g) {
            //drawn around the picture in paintComponent
        }
    }

    private static void enlarge(JComponent parent, BufferedImage image) {
        Window w = SwingUtilities.getWindowAncestor(parent);
        JDialog d = new JDialog(w, Messages.PLUGINS_SCREENSHOTS.toString(), java.awt.Dialog.ModalityType.MODELESS);
        JLabel l = new JLabel(new ImageIcon((Image) image));
        JScrollPane sp = new JScrollPane(l);
        sp.getVerticalScrollBar().setUnitIncrement(ModernTheme.px(16));
        sp.getHorizontalScrollBar().setUnitIncrement(ModernTheme.px(16));
        d.getContentPane().add(sp);
        Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
        d.setSize(Math.min(image.getWidth() + 40, (int) (screen.width * 0.9)),
                Math.min(image.getHeight() + 60, (int) (screen.height * 0.9)));
        d.setLocationRelativeTo(w);
        d.getRootPane().registerKeyboardAction(e -> d.dispose(),
                javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        d.setVisible(true);
    }
}
