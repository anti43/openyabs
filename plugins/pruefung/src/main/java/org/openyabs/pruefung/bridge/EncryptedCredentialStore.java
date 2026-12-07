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

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermission;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Master-password encrypted local store (PBKDF2-HMAC-SHA256 + AES-256-GCM) for
 * Remote-Bridge credentials. Guarantees that bridge admin and transport
 * passwords are NEVER written in plaintext to {@code ExtensionContext.settings()}
 * ({@code .properties}).
 */
public final class EncryptedCredentialStore {

    private static final byte[] MAGIC = {'Y', 'B', 'S', 'C', 'R', 'E', 'D', '1'};
    private static final int SALT_LEN = 16;
    private static final int IV_LEN = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final int PBKDF2_ITERATIONS = 310_000;
    private static final SecureRandom RNG = new SecureRandom();
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static final class BridgeSecrets {

        public String adminPassword = "";
        public String tabletTransportPassword = "";

        public BridgeSecrets() {
        }

        public BridgeSecrets(String adminPassword, String tabletTransportPassword) {
            this.adminPassword = adminPassword == null ? "" : adminPassword;
            this.tabletTransportPassword = tabletTransportPassword == null ? "" : tabletTransportPassword;
        }
    }

    private final File encryptedFile;
    private BridgeSecrets sessionSecrets;

    public EncryptedCredentialStore(File encryptedFile) {
        this.encryptedFile = encryptedFile;
    }

    public boolean hasEncryptedFile() {
        return encryptedFile != null && encryptedFile.isFile();
    }

    /**
     * Keeps credentials only in RAM for the current openYabs session (no disk write).
     */
    public void setSessionOnly(BridgeSecrets secrets) {
        this.sessionSecrets = secrets;
    }

    public BridgeSecrets getUnlockedSecrets() {
        return sessionSecrets;
    }

    public void lock() {
        this.sessionSecrets = null;
    }

    /**
     * Encrypts and persists {@code secrets} using {@code masterPassword}.
     */
    public void saveEncrypted(BridgeSecrets secrets, char[] masterPassword) throws IOException, GeneralSecurityException {
        if (masterPassword == null || masterPassword.length < 8) {
            throw new IllegalArgumentException("Masterpasswort muss mindestens 8 Zeichen lang sein");
        }
        byte[] salt = new byte[SALT_LEN];
        byte[] iv = new byte[IV_LEN];
        RNG.nextBytes(salt);
        RNG.nextBytes(iv);

        SecretKeySpec key = deriveKey(masterPassword, salt);
        Map<String, String> map = new LinkedHashMap<String, String>();
        map.put("adminPassword", secrets.adminPassword == null ? "" : secrets.adminPassword);
        map.put("tabletTransportPassword", secrets.tabletTransportPassword == null ? "" : secrets.tabletTransportPassword);
        byte[] plaintext = MAPPER.writeValueAsBytes(map);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
        cipher.updateAAD(MAGIC);
        byte[] ciphertext = cipher.doFinal(plaintext);
        Arrays.fill(plaintext, (byte) 0);

        ByteBuffer buf = ByteBuffer.allocate(MAGIC.length + SALT_LEN + IV_LEN + ciphertext.length);
        buf.put(MAGIC);
        buf.put(salt);
        buf.put(iv);
        buf.put(ciphertext);

        if (encryptedFile.getParentFile() != null) {
            encryptedFile.getParentFile().mkdirs();
        }
        Files.write(encryptedFile.toPath(), buf.array());
        try {
            Files.setPosixFilePermissions(encryptedFile.toPath(),
                    EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
        } catch (UnsupportedOperationException ignored) {
            // Non-POSIX filesystem (e.g. Windows)
        }
        this.sessionSecrets = secrets;
    }

    /**
     * Decrypts and unlocks the stored credentials into session memory.
     */
    @SuppressWarnings("unchecked")
    public BridgeSecrets unlock(char[] masterPassword) throws IOException, GeneralSecurityException {
        if (!hasEncryptedFile()) {
            throw new IOException("Keine verschlüsselte Zugangsdaten-Datei vorhanden");
        }
        byte[] raw = Files.readAllBytes(encryptedFile.toPath());
        if (raw.length < MAGIC.length + SALT_LEN + IV_LEN + 16) {
            throw new GeneralSecurityException("Ungültiges Zugangsdaten-Format");
        }
        ByteBuffer buf = ByteBuffer.wrap(raw);
        byte[] header = new byte[MAGIC.length];
        buf.get(header);
        if (!Arrays.equals(MAGIC, header)) {
            throw new GeneralSecurityException("Unbekanntes Zugangsdaten-Format");
        }
        byte[] salt = new byte[SALT_LEN];
        byte[] iv = new byte[IV_LEN];
        buf.get(salt);
        buf.get(iv);
        byte[] ciphertext = new byte[buf.remaining()];
        buf.get(ciphertext);

        SecretKeySpec key = deriveKey(masterPassword, salt);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
        cipher.updateAAD(MAGIC);
        byte[] plaintext = cipher.doFinal(ciphertext);
        try {
            Map<String, String> map = MAPPER.readValue(new String(plaintext, StandardCharsets.UTF_8), Map.class);
            BridgeSecrets s = new BridgeSecrets(
                    map.getOrDefault("adminPassword", ""),
                    map.getOrDefault("tabletTransportPassword", ""));
            this.sessionSecrets = s;
            return s;
        } finally {
            Arrays.fill(plaintext, (byte) 0);
        }
    }

    private static SecretKeySpec deriveKey(char[] password, byte[] salt) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, PBKDF2_ITERATIONS, 256);
        try {
            SecretKeyFactory skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            byte[] keyBytes = skf.generateSecret(spec).getEncoded();
            return new SecretKeySpec(keyBytes, "AES");
        } finally {
            spec.clearPassword();
        }
    }
}
