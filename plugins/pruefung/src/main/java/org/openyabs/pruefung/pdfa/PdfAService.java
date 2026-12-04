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

import java.io.File;

/**
 * General-purpose PDF/A-3b rendering and validation service exposed to openYabs
 * plugins via {@link mpv5.plugin.api.ExtensionContext#pdfA()}.
 */
public interface PdfAService {

    /**
     * Renders {@code document} to a PDF/A-3b compliant file (embedded TrueType
     * fonts, sRGB ICC output intent, true page breaks with repeating table
     * headers, page numbering, and optional associated embedded files).
     *
     * @param document document definition
     * @param targetFile destination PDF file
     */
    void renderToPdfA3b(PdfADocument document, File targetFile);

    /**
     * Validates {@code pdfFile} against PDF/A-3b using veraPDF.
     *
     * @param pdfFile PDF file to validate
     * @return validation result
     */
    PdfAValidationResult validatePdfA3b(File pdfFile);
}
