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
package org.openyabs.pruefung.pdfa;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import mpv5.globals.CompanyInfo;

/**
 * Structured, layout-ready document model for general-purpose PDF/A-3b
 * generation by openYabs plugins.
 */
public final class PdfADocument {

    public interface Block {
    }

    public static final class HeadingBlock implements Block {

        public final int level;
        public final String text;

        public HeadingBlock(int level, String text) {
            this.level = Math.max(1, Math.min(3, level));
            this.text = text == null ? "" : text;
        }
    }

    public static final class ParagraphBlock implements Block {

        public final String text;
        public final boolean bold;
        public final boolean muted;
        public final String colorHex;
        public final String backgroundHex;

        public ParagraphBlock(String text, boolean bold, boolean muted, String colorHex, String backgroundHex) {
            this.text = text == null ? "" : text;
            this.bold = bold;
            this.muted = muted;
            this.colorHex = colorHex;
            this.backgroundHex = backgroundHex;
        }
    }

    public static final class KeyValueBlock implements Block {

        public final String title;
        public final List<Map.Entry<String, String>> rows;

        public KeyValueBlock(String title, List<Map.Entry<String, String>> rows) {
            this.title = title;
            this.rows = Collections.unmodifiableList(new ArrayList<Map.Entry<String, String>>(rows));
        }
    }

    public static final class TableBlock implements Block {

        public final String title;
        public final List<String> headers;
        public final List<Integer> columnWeights;
        public final List<List<String>> rows;
        public final boolean repeatHeader;

        public TableBlock(String title, List<String> headers, List<Integer> columnWeights,
                List<List<String>> rows, boolean repeatHeader) {
            this.title = title;
            this.headers = Collections.unmodifiableList(new ArrayList<String>(headers));
            this.columnWeights = columnWeights == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<Integer>(columnWeights));
            List<List<String>> copy = new ArrayList<List<String>>(rows.size());
            for (List<String> r : rows) {
                copy.add(Collections.unmodifiableList(new ArrayList<String>(r)));
            }
            this.rows = Collections.unmodifiableList(copy);
            this.repeatHeader = repeatHeader;
        }
    }

    public static final class ImageBlock implements Block {

        public final String caption;
        public final byte[] bytes;
        public final String mimeType;
        public final int maxWidthMm;
        public final int maxHeightMm;

        public ImageBlock(String caption, byte[] bytes, String mimeType, int maxWidthMm, int maxHeightMm) {
            this.caption = caption;
            this.bytes = bytes == null ? new byte[0] : Arrays.copyOf(bytes, bytes.length);
            this.mimeType = mimeType == null ? "image/png" : mimeType;
            this.maxWidthMm = maxWidthMm > 0 ? maxWidthMm : 120;
            this.maxHeightMm = maxHeightMm > 0 ? maxHeightMm : 70;
        }
    }

    public static final class SignatureEntry {

        public final String roleLabel;
        public final String signerName;
        public final String datePlaceLine;
        public final byte[] imageBytes;
        public final String imageMimeType;
        public final String noteWhenMissing;

        public SignatureEntry(String roleLabel, String signerName, String datePlaceLine,
                byte[] imageBytes, String imageMimeType, String noteWhenMissing) {
            this.roleLabel = roleLabel == null ? "" : roleLabel;
            this.signerName = signerName == null ? "" : signerName;
            this.datePlaceLine = datePlaceLine == null ? "" : datePlaceLine;
            this.imageBytes = imageBytes == null ? null : Arrays.copyOf(imageBytes, imageBytes.length);
            this.imageMimeType = imageMimeType == null ? "image/png" : imageMimeType;
            this.noteWhenMissing = noteWhenMissing;
        }
    }

    public static final class SignatureBlock implements Block {

        public final List<SignatureEntry> entries;

        public SignatureBlock(List<SignatureEntry> entries) {
            this.entries = Collections.unmodifiableList(new ArrayList<SignatureEntry>(entries));
        }
    }

    public static final class PageBreakBlock implements Block {
    }

    public static final class EmbeddedFile {

        public final String filename;
        public final String mimeType;
        public final String description;
        public final String afRelationship;
        public final byte[] content;

        public EmbeddedFile(String filename, String mimeType, String description, String afRelationship, byte[] content) {
            if (filename == null || filename.trim().isEmpty()) {
                throw new IllegalArgumentException("Embedded filename must not be blank");
            }
            this.filename = filename.trim();
            this.mimeType = (mimeType == null || mimeType.trim().isEmpty()) ? "application/octet-stream" : mimeType.trim();
            this.description = (description == null || description.trim().isEmpty()) ? this.filename : description.trim();
            this.afRelationship = (afRelationship == null || afRelationship.trim().isEmpty()) ? "Data" : afRelationship.trim();
            this.content = content == null ? new byte[0] : Arrays.copyOf(content, content.length);
        }
    }

    private final String title;
    private final String author;
    private final String subject;
    private final String language;
    private final boolean landscape;
    private final String headerLeft;
    private final String headerRight;
    private final String footerLeft;
    private final String watermarkText;
    private final List<Block> blocks;
    private final List<EmbeddedFile> embeddedFiles;

    private PdfADocument(Builder b) {
        this.title = b.title;
        this.author = b.author;
        this.subject = b.subject;
        this.language = b.language;
        this.landscape = b.landscape;
        this.headerLeft = b.headerLeft;
        this.headerRight = b.headerRight;
        this.footerLeft = b.footerLeft;
        this.watermarkText = b.watermarkText;
        this.blocks = Collections.unmodifiableList(new ArrayList<Block>(b.blocks));
        this.embeddedFiles = Collections.unmodifiableList(new ArrayList<EmbeddedFile>(b.embeddedFiles));
    }

    public String title() {
        return title;
    }

    public String author() {
        return author;
    }

    public String subject() {
        return subject;
    }

    public String language() {
        return language;
    }

    public boolean landscape() {
        return landscape;
    }

    public String headerLeft() {
        return headerLeft;
    }

    public String headerRight() {
        return headerRight;
    }

    public String footerLeft() {
        return footerLeft;
    }

    public String watermarkText() {
        return watermarkText;
    }

    public List<Block> blocks() {
        return blocks;
    }

    public List<EmbeddedFile> embeddedFiles() {
        return embeddedFiles;
    }

    public static Builder builder(String title) {
        return new Builder(title);
    }

    public static final class Builder {

        private final String title;
        private String author = "";
        private String subject = "";
        private String language = "de";
        private boolean landscape = false;
        private String headerLeft = "";
        private String headerRight = "";
        private String footerLeft = "";
        private String watermarkText = null;
        private final List<Block> blocks = new ArrayList<Block>();
        private final List<EmbeddedFile> embeddedFiles = new ArrayList<EmbeddedFile>();

        private Builder(String title) {
            this.title = title == null ? "Dokument" : title;
        }

        public Builder author(String author) {
            this.author = author == null ? "" : author;
            return this;
        }

        public Builder subject(String subject) {
            this.subject = subject == null ? "" : subject;
            return this;
        }

        public Builder language(String language) {
            if (language != null && !language.trim().isEmpty()) {
                this.language = language.trim();
            }
            return this;
        }

        public Builder landscape(boolean landscape) {
            this.landscape = landscape;
            return this;
        }

        public Builder header(String left, String right) {
            this.headerLeft = left == null ? "" : left;
            this.headerRight = right == null ? "" : right;
            return this;
        }

        /**
         * Populates the header letterhead from openYabs {@link CompanyInfo}
         * settings (never a hardcoded company name).
         */
        public Builder withCompanyLetterhead(String documentRefRight) {
            String companyName = safeCompany("name");
            String street = safeCompany("street");
            String zip = safeCompany("zip");
            String city = safeCompany("city");
            String phone = safeCompany("phone");
            String email = safeCompany("email");

            StringBuilder left = new StringBuilder();
            if (!companyName.isEmpty()) {
                left.append(companyName);
            }
            String addr = (street + (street.isEmpty() || (zip.isEmpty() && city.isEmpty()) ? "" : ", ")
                    + (zip + " " + city).trim()).trim();
            if (!addr.isEmpty()) {
                if (left.length() > 0) {
                    left.append(" | ");
                }
                left.append(addr);
            }
            String contact = (phone + (phone.isEmpty() || email.isEmpty() ? "" : " | ") + email).trim();
            if (!contact.isEmpty()) {
                if (left.length() > 0) {
                    left.append(" | ");
                }
                left.append(contact);
            }
            this.headerLeft = left.toString();
            this.headerRight = documentRefRight == null ? "" : documentRefRight;
            if (this.author.isEmpty() && !companyName.isEmpty()) {
                this.author = companyName;
            }
            return this;
        }

        private static String safeCompany(String key) {
            try {
                String v = CompanyInfo.getProperty(key);
                return v == null ? "" : v.trim();
            } catch (Throwable ignored) {
                return "";
            }
        }

        public Builder footerLeft(String footerLeft) {
            this.footerLeft = footerLeft == null ? "" : footerLeft;
            return this;
        }

        public Builder watermark(String watermarkText) {
            this.watermarkText = (watermarkText == null || watermarkText.trim().isEmpty())
                    ? null : watermarkText.trim();
            return this;
        }

        public Builder heading(int level, String text) {
            blocks.add(new HeadingBlock(level, text));
            return this;
        }

        public Builder paragraph(String text) {
            blocks.add(new ParagraphBlock(text, false, false, null, null));
            return this;
        }

        public Builder boldParagraph(String text) {
            blocks.add(new ParagraphBlock(text, true, false, null, null));
            return this;
        }

        public Builder mutedParagraph(String text) {
            blocks.add(new ParagraphBlock(text, false, true, null, null));
            return this;
        }

        public Builder callout(String text, String colorHex, String backgroundHex) {
            blocks.add(new ParagraphBlock(text, true, false, colorHex, backgroundHex));
            return this;
        }

        public Builder keyValues(String title, List<Map.Entry<String, String>> rows) {
            blocks.add(new KeyValueBlock(title, rows));
            return this;
        }

        public Builder keyValues(String title, String... alternatingKeyValues) {
            List<Map.Entry<String, String>> list = new ArrayList<Map.Entry<String, String>>();
            for (int i = 0; i + 1 < alternatingKeyValues.length; i += 2) {
                list.add(new AbstractMap.SimpleImmutableEntry<String, String>(
                        alternatingKeyValues[i] == null ? "" : alternatingKeyValues[i],
                        alternatingKeyValues[i + 1] == null ? "" : alternatingKeyValues[i + 1]));
            }
            blocks.add(new KeyValueBlock(title, list));
            return this;
        }

        public Builder table(String title, List<String> headers, List<Integer> columnWeights,
                List<List<String>> rows, boolean repeatHeader) {
            blocks.add(new TableBlock(title, headers, columnWeights, rows, repeatHeader));
            return this;
        }

        public Builder image(String caption, byte[] bytes, String mimeType, int maxWidthMm, int maxHeightMm) {
            blocks.add(new ImageBlock(caption, bytes, mimeType, maxWidthMm, maxHeightMm));
            return this;
        }

        public Builder signatures(List<SignatureEntry> entries) {
            blocks.add(new SignatureBlock(entries));
            return this;
        }

        public Builder pageBreak() {
            blocks.add(new PageBreakBlock());
            return this;
        }

        public Builder embedFile(String filename, String mimeType, String description, String afRelationship, byte[] content) {
            embeddedFiles.add(new EmbeddedFile(filename, mimeType, description, afRelationship, content));
            return this;
        }

        public PdfADocument build() {
            return new PdfADocument(this);
        }
    }
}
