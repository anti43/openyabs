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

import java.awt.Component;
import java.io.File;
import java.net.URI;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import mpv5.globals.LocalSettings;
import mpv5.globals.Messages;
import mpv5.globals.VersionInfo;
import mpv5.handler.UpdateCheck;
import mpv5.logging.Log;
import mpv5.plugin.builtin.UpdateManager;

/**
 * Tells the user about a newer release of YaBS: at start (if switched on and
 * the built-in {@link UpdateManager} plugin is enabled, once per version unless
 * "Later") or when asked in the settings
 */
public final class UpdateNotice {

    /**
     * Local setting: the version the user chose to skip
     */
    public static final String SKIPPED = "updateskipped";
    static final String DEFAULT_SNAP_NAME = "openyabs";
    static final String DEFAULT_FLATPAK_ID = "io.github.anti43.openyabs";

    enum InstallChannel {
        STANDARD,
        SNAP,
        FLATPAK
    }

    private UpdateNotice() {
    }

    static InstallChannel detectChannel() {
        return detectChannel(
                System.getenv("SNAP"),
                System.getenv("FLATPAK_ID"),
                new File("/.flatpak-info").isFile());
    }

    static InstallChannel detectChannel(String snapEnv, String flatpakId, boolean flatpakInfoExists) {
        if (snapEnv != null && !snapEnv.trim().isEmpty()) {
            return InstallChannel.SNAP;
        }
        if ((flatpakId != null && !flatpakId.trim().isEmpty()) || flatpakInfoExists) {
            return InstallChannel.FLATPAK;
        }
        return InstallChannel.STANDARD;
    }

    static String packageIdentifier(InstallChannel channel) {
        return packageIdentifier(
                channel,
                System.getenv("SNAP_INSTANCE_NAME"),
                System.getenv("SNAP_NAME"),
                System.getenv("FLATPAK_ID"));
    }

    static String packageIdentifier(InstallChannel channel, String snapInstanceName, String snapName, String flatpakId) {
        if (channel == InstallChannel.SNAP) {
            if (snapInstanceName != null && !snapInstanceName.trim().isEmpty()) {
                return snapInstanceName.trim();
            }
            if (snapName != null && !snapName.trim().isEmpty()) {
                return snapName.trim();
            }
            return DEFAULT_SNAP_NAME;
        }
        if (channel == InstallChannel.FLATPAK) {
            if (flatpakId != null && !flatpakId.trim().isEmpty()) {
                return flatpakId.trim();
            }
            return DEFAULT_FLATPAK_ID;
        }
        return "";
    }

    static String updateMessage(String availableVersion, String currentVersion, InstallChannel channel, String packageId) {
        switch (channel) {
            case SNAP:
                String snapPkg = (packageId != null && !packageId.trim().isEmpty()) ? packageId.trim() : DEFAULT_SNAP_NAME;
                return String.format(Messages.UPDATE_FOUND_SNAP.toString(), availableVersion, currentVersion, snapPkg);
            case FLATPAK:
                String flatpakPkg = (packageId != null && !packageId.trim().isEmpty()) ? packageId.trim() : DEFAULT_FLATPAK_ID;
                return String.format(Messages.UPDATE_FOUND_FLATPAK.toString(), availableVersion, currentVersion, flatpakPkg);
            default:
                return String.format(Messages.UPDATE_FOUND.toString(), availableVersion, currentVersion);
        }
    }

    static String openButtonLabel(InstallChannel channel) {
        return channel == InstallChannel.STANDARD
                ? Messages.UPDATE_OPEN.toString()
                : Messages.UPDATE_OPEN_NOTES.toString();
    }

    /**
     * In the background a few seconds after the start: asks GitHub and
     * shows a notice if there is a newer release
     */
    public static void checkAtStart() {
        if (!UpdateManager.isActive()) {
            mpv5.logging.Log.Print("Update check: disabled (Updates plugin)");
            return;
        }
        if (!UpdateCheck.isSwitchedOn()) {
            mpv5.logging.Log.Print("Update check: switched off (local settings > Updates)");
            return;
        }
        if (!UpdateCheck.enabledAtStart()) {
            mpv5.logging.Log.Print("Update check: not at start for an own build (" + VersionInfo.number() + ")");
            return;
        }
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(5000);
            } catch (InterruptedException e) {
                return;
            }
            if (!UpdateManager.isActive()) {
                return;
            }
            UpdateCheck.Release r = UpdateCheck.latest();
            if (!UpdateManager.isActive()) {
                return;
            }
            if (r != null && !UpdateCheck.isNewer(r.version, VersionInfo.number())) {
                //up to date: a short note in the status bar
                SwingUtilities.invokeLater(() -> mpv5.YabsViewProxy.instance().addMessage(
                        String.format(Messages.UPDATE_UP_TO_DATE.toString(), VersionInfo.number())));
            }
            if (r != null && UpdateCheck.isNewer(r.version, VersionInfo.number())
                    && r.version.equals(LocalSettings.getProperty(SKIPPED))) {
                mpv5.logging.Log.Print("Update check: " + r.version + " was skipped by the user, no notice");
            }
            if (r != null && UpdateCheck.isNewer(r.version, VersionInfo.number())
                    && !r.version.equals(LocalSettings.getProperty(SKIPPED))) {
                SwingUtilities.invokeLater(() -> show(null, r, false));
            }
        }, "update check");
        t.setDaemon(true);
        t.start();
    }

    /**
     * Asks GitHub now and says what it found
     *
     * @param parent
     */
    public static void checkNow(final Component parent) {
        if (!UpdateManager.isActive()) {
            Popup.notice(parent, Messages.UPDATES_PLUGIN_DISABLED.toString());
            return;
        }
        Thread t = new Thread(() -> {
            UpdateCheck.Release r = UpdateCheck.latest();
            SwingUtilities.invokeLater(() -> {
                if (r == null) {
                    Popup.notice(parent, Messages.UPDATE_CHECK_FAILED.toString());
                } else if (UpdateCheck.isNewer(r.version, VersionInfo.number())) {
                    show(parent, r, true);
                } else {
                    Popup.notice(parent, String.format(Messages.UPDATE_NONE.toString(), VersionInfo.number()));
                }
            });
        }, "update check");
        t.setDaemon(true);
        t.start();
    }

    private static void show(Component parent, UpdateCheck.Release r, boolean asked) {
        InstallChannel channel = detectChannel();
        String text = updateMessage(r.version, VersionInfo.number(), channel, packageIdentifier(channel));
        String open = openButtonLabel(channel);
        String later = Messages.UPDATE_LATER.toString();
        String skip = Messages.UPDATE_SKIP.toString();
        Object[] options = asked ? new Object[]{open, later} : new Object[]{open, skip, later};
        int c = JOptionPane.showOptionDialog(parent, text + "\n\n" + Messages.UPDATE_HOW_TO_OFF,
                Messages.UPDATE_TITLE.toString(), JOptionPane.DEFAULT_OPTION, JOptionPane.INFORMATION_MESSAGE,
                null, options, open);
        if (c == 0) {
            try {
                java.awt.Desktop.getDesktop().browse(new URI(r.url));
            } catch (Exception e) {
                Log.Debug(UpdateNotice.class, e);
                Popup.notice(parent, r.url);
            }
        } else if (!asked && c == 1) {
            LocalSettings.setProperty(SKIPPED, r.version);
            LocalSettings.save();
        }
    }
}
