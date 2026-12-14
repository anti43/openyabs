package mpv5.ui.dialogs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mpv5.globals.Messages;
import mpv5.ui.dialogs.UpdateNotice.InstallChannel;
import org.junit.jupiter.api.Test;

class UpdateNoticeTest {

    @Test
    void detectsInstallChannelFromEnvironment() {
        assertEquals(InstallChannel.SNAP,
                UpdateNotice.detectChannel("/snap/openyabs/2", null, false));
        assertEquals(InstallChannel.FLATPAK,
                UpdateNotice.detectChannel(null, "io.github.anti43.openyabs", false));
        assertEquals(InstallChannel.FLATPAK,
                UpdateNotice.detectChannel("", "", true));
        assertEquals(InstallChannel.STANDARD,
                UpdateNotice.detectChannel(null, null, false));
        assertEquals(InstallChannel.STANDARD,
                UpdateNotice.detectChannel("   ", "   ", false));
    }

    @Test
    void resolvesPackageIdentifiersWithSensibleFallbacks() {
        assertEquals("openyabs_beta",
                UpdateNotice.packageIdentifier(InstallChannel.SNAP, "openyabs_beta", "openyabs", null));
        assertEquals("openyabs",
                UpdateNotice.packageIdentifier(InstallChannel.SNAP, "", "openyabs", null));
        assertEquals(UpdateNotice.DEFAULT_SNAP_NAME,
                UpdateNotice.packageIdentifier(InstallChannel.SNAP, null, null, null));

        assertEquals("io.github.anti43.openyabs",
                UpdateNotice.packageIdentifier(InstallChannel.FLATPAK, null, null, "io.github.anti43.openyabs"));
        assertEquals(UpdateNotice.DEFAULT_FLATPAK_ID,
                UpdateNotice.packageIdentifier(InstallChannel.FLATPAK, null, null, "  "));

        assertEquals("",
                UpdateNotice.packageIdentifier(InstallChannel.STANDARD, "openyabs", "openyabs", "io.github.anti43.openyabs"));
    }

    @Test
    void formatsChannelSpecificUpdateMessagesAndButtonLabels() {
        String snapMsg = UpdateNotice.updateMessage("2.0.36", "2.0.35", InstallChannel.SNAP, "openyabs");
        assertTrue(snapMsg.contains("2.0.36"));
        assertTrue(snapMsg.contains("2.0.35"));
        assertTrue(snapMsg.contains("sudo snap refresh openyabs"));
        assertEquals(Messages.UPDATE_OPEN_NOTES.toString(), UpdateNotice.openButtonLabel(InstallChannel.SNAP));

        String flatpakMsg = UpdateNotice.updateMessage("2.0.36", "2.0.35", InstallChannel.FLATPAK, "io.github.anti43.openyabs");
        assertTrue(flatpakMsg.contains("2.0.36"));
        assertTrue(flatpakMsg.contains("2.0.35"));
        assertTrue(flatpakMsg.contains("flatpak update io.github.anti43.openyabs"));
        assertEquals(Messages.UPDATE_OPEN_NOTES.toString(), UpdateNotice.openButtonLabel(InstallChannel.FLATPAK));

        String stdMsg = UpdateNotice.updateMessage("2.0.36", "2.0.35", InstallChannel.STANDARD, "");
        assertTrue(stdMsg.contains("2.0.36"));
        assertTrue(stdMsg.contains("2.0.35"));
        assertTrue(stdMsg.contains("GitHub"));
        assertEquals(Messages.UPDATE_OPEN.toString(), UpdateNotice.openButtonLabel(InstallChannel.STANDARD));
    }
}
