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
package org.openyabs.pruefung.bridge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.EnumMap;
import java.util.Map;
import javax.imageio.ImageIO;

/**
 * Compact, versioned QR-code onboarding payload ({@code YABSPRUEF1:<base64url>})
 * and ZXing QR image renderer (using openYabs' bundled {@code core-3.3.0.jar}).
 */
public final class QrSetupPayload {

    public static final String PREFIX = "YABSPRUEF1:";
    public static final int FORMAT_VERSION = 1;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public final int v;
    public final String bridgeType; // "postgres" | "mysql"
    public final String host;
    public final int port;
    public final String database;
    public final String authMode; // "mode1" | "mode2"
    public final String loginUser;
    public final String transportPassword;
    public final String deviceId;
    public final String setupToken;
    public final Instant setupExpiresAt;
    public final String caPinSha256;

    public QrSetupPayload(String bridgeType, String host, int port, String database, String authMode,
            String loginUser, String transportPassword, String deviceId, String setupToken,
            Instant setupExpiresAt, String caPinSha256) {
        this.v = FORMAT_VERSION;
        this.bridgeType = bridgeType;
        this.host = host;
        this.port = port;
        this.database = database;
        this.authMode = authMode;
        this.loginUser = loginUser;
        this.transportPassword = transportPassword == null ? "" : transportPassword;
        this.deviceId = deviceId;
        this.setupToken = setupToken;
        this.setupExpiresAt = setupExpiresAt;
        this.caPinSha256 = caPinSha256 == null ? "" : caPinSha256;
    }

    public String encode() {
        ObjectNode n = MAPPER.createObjectNode();
        n.put("v", v);
        n.put("bt", bridgeType);
        n.put("h", host);
        n.put("p", port);
        n.put("db", database);
        n.put("m", authMode);
        n.put("u", loginUser);
        n.put("pw", transportPassword);
        n.put("did", deviceId);
        n.put("st", setupToken);
        n.put("exp", setupExpiresAt.toString());
        n.put("ca", caPinSha256);
        try {
            byte[] json = MAPPER.writeValueAsBytes(n);
            return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(json);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to encode QR setup payload", e);
        }
    }

    public static QrSetupPayload decode(String encoded) {
        if (encoded == null || !encoded.startsWith(PREFIX)) {
            throw new IllegalArgumentException("Ungültiges QR-Format (erwartet Präfix " + PREFIX + ")");
        }
        try {
            byte[] json = Base64.getUrlDecoder().decode(encoded.substring(PREFIX.length()).trim());
            JsonNode n = MAPPER.readTree(new String(json, StandardCharsets.UTF_8));
            int ver = n.path("v").asInt(-1);
            if (ver != FORMAT_VERSION) {
                throw new IllegalArgumentException("Nicht unterstützte QR-Version: " + ver);
            }
            return new QrSetupPayload(
                    n.path("bt").asText(),
                    n.path("h").asText(),
                    n.path("p").asInt(),
                    n.path("db").asText(),
                    n.path("m").asText(),
                    n.path("u").asText(),
                    n.path("pw").asText(""),
                    n.path("did").asText(),
                    n.path("st").asText(),
                    Instant.parse(n.path("exp").asText()),
                    n.path("ca").asText(""));
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("QR-Payload konnte nicht dekodiert werden: " + e.getMessage(), e);
        }
    }

    public boolean isExpired(Instant now) {
        return setupExpiresAt.isBefore(now == null ? Instant.now() : now);
    }

    public BufferedImage renderQrImage(int sizePx) throws WriterException {
        int size = Math.max(180, sizePx);
        Map<EncodeHintType, Object> hints = new EnumMap<EncodeHintType, Object>(EncodeHintType.class);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
        hints.put(EncodeHintType.MARGIN, 2);

        BitMatrix matrix = new QRCodeWriter().encode(encode(), BarcodeFormat.QR_CODE, size, size, hints);
        BufferedImage img = new BufferedImage(matrix.getWidth(), matrix.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.setColor(Color.BLACK);
        for (int y = 0; y < matrix.getHeight(); y++) {
            for (int x = 0; x < matrix.getWidth(); x++) {
                if (matrix.get(x, y)) {
                    img.setRGB(x, y, Color.BLACK.getRGB());
                }
            }
        }
        g.dispose();
        return img;
    }

    public byte[] renderQrPng(int sizePx) throws WriterException, IOException {
        BufferedImage img = renderQrImage(sizePx);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }
}
