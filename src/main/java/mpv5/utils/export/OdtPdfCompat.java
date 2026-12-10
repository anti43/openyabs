/*
 *  This file is part of YaBS.
 *
 *      YaBS is free software: you can redistribute it and/or modify
 *      it under the terms of the GNU General Public License as published by
 *      the Free Software Foundation, either version 3 of the License, or
 *      (at your option) any later version.
 *
 *      YaBS is distributed in the hope that it will be useful,
 *      but WITHOUT ANY WARRANTY; without even the implied warranty of
 *      MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *      GNU General Public License for more details.
 *
 *      You should have received a copy of the GNU General Public License
 *      along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package mpv5.utils.export;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Prepares a filled ODT document for the PDF converter (xdocreport / iText 2),
 * which cannot handle everything LibreOffice writes. Only the copy that is
 * converted is changed, never the template.
 * <p>
 * A drawing shape with text (rectangle, ellipse, custom shape, connector ...
 * — even with an empty {@code <text:p/>} as LibreOffice writes by default)
 * inside a paragraph or table cell makes the conversion fail with
 * "Insertion of illegal Element: 12" (a paragraph inside a paragraph), and
 * the result was an empty, unreadable PDF. The converter does not draw text
 * in shapes at all, so the text of such a shape is put inline into the
 * enclosing paragraph (or a new paragraph in a table cell) and empty shapes
 * are dropped: the text is kept in the PDF, the outline of the shape is not.
 */
public final class OdtPdfCompat {

    public static final String DRAW_NS = "urn:oasis:names:tc:opendocument:xmlns:drawing:1.0";
    public static final String TEXT_NS = "urn:oasis:names:tc:opendocument:xmlns:text:1.0";
    public static final String TABLE_NS = "urn:oasis:names:tc:opendocument:xmlns:table:1.0";
    private static final Set<String> SHAPES = new HashSet<String>(Arrays.asList(
            "rect", "ellipse", "circle", "custom-shape", "polygon", "polyline", "path",
            "regular-polygon", "caption", "measure", "connector"));
    private static final Set<String> TEXT = new HashSet<String>(Arrays.asList("p", "h", "list", "section"));
    private static final Set<String> INLINE_PARENTS = new HashSet<String>(Arrays.asList("p", "h", "span", "a"));

    private OdtPdfCompat() {
    }

    /**
     * Flattens drawing shapes that contain text elements (including empty
     * {@code <text:p/>}) when they sit inside a table cell or paragraph, where
     * xdocreport's iText converter would otherwise throw
     * {@code ClassCastException: Insertion of illegal Element: 12}.
     *
     * @param dom content.xml or styles.xml of the document
     * @return the number of shapes flattened or removed
     */
    public static int shapesInTablesToFrames(Document dom) {
        if (dom == null) {
            return 0;
        }
        List<Element> shapes = new ArrayList<Element>();
        NodeList all = dom.getElementsByTagNameNS(DRAW_NS, "*");
        for (int i = 0; i < all.getLength(); i++) {
            Element e = (Element) all.item(i);
            if (SHAPES.contains(e.getLocalName()) && hasText(e) && !inTextBox(e)
                    && (inTableCell(e) || inParagraph(e))) {
                shapes.add(e);
            }
        }
        int changed = 0;
        for (Element shape : shapes) {
            Node parent = shape.getParentNode();
            if (parent == null) {
                continue;
            }
            //the text of the shape, its paragraphs as spans with line breaks between them
            List<Node> inline = new ArrayList<Node>();
            for (Node c = shape.getFirstChild(); c != null; c = c.getNextSibling()) {
                if (c instanceof Element && TEXT_NS.equals(c.getNamespaceURI()) && TEXT.contains(c.getLocalName())) {
                    collect((Element) c, dom, inline);
                }
            }
            if (hasVisibleContent(inline)) {
                Node para = enclosingParagraph(shape);
                if (para != null) {
                    Node anchor = directChildContaining(para, shape);
                    for (Node n : inline) {
                        para.insertBefore(n, anchor);
                    }
                } else {
                    //directly in a table cell (or a frame): a paragraph of its own
                    Element newPara = dom.createElementNS(TEXT_NS, "text:p");
                    parent.insertBefore(newPara, shape);
                    for (Node n : inline) {
                        newPara.appendChild(n);
                    }
                }
            }
            parent.removeChild(shape);
            changed++;
        }
        return changed;
    }

    /**
     * Turns a low-level ODT/PDF/template exception (such as iText's
     * {@code Insertion of illegal Element: 12}) into a clearer, actionable
     * message for the user while preserving the technical cause.
     *
     * @param failure the exception raised during export
     * @return a user-facing description (never null or empty)
     */
    public static String describeFailure(Throwable failure) {
        if (failure == null) {
            return "";
        }
        Throwable root = failure;
        Throwable illegalElement = null;
        Throwable velocityError = null;
        Throwable corruptError = null;
        Set<Throwable> seen = new HashSet<Throwable>();
        for (Throwable t = failure; t != null && seen.add(t); t = t.getCause()) {
            root = t;
            String msg = t.getMessage();
            if (illegalElement == null && msg != null && msg.contains("Insertion of illegal Element")) {
                illegalElement = t;
            }
            String cls = t.getClass().getName();
            if (velocityError == null && cls.startsWith("org.apache.velocity.")) {
                velocityError = t;
            }
            if (corruptError == null && (t instanceof java.util.zip.ZipException
                    || t instanceof org.xml.sax.SAXParseException)) {
                corruptError = t;
            }
        }
        if (illegalElement != null) {
            String tech = safeMessage(illegalElement);
            String odfElement = odfElementFromStack(failure);
            String elementInfo = odfElement != null ? odfElement : illegalElementCode(tech);
            return String.format(mpv5.globals.Messages.EXPORT_FAILED_ODT_ELEMENT.toString(), elementInfo, tech);
        }
        if (velocityError != null) {
            return String.format(mpv5.globals.Messages.EXPORT_FAILED_TEMPLATE_SYNTAX.toString(), safeMessage(velocityError));
        }
        if (corruptError != null) {
            return String.format(mpv5.globals.Messages.EXPORT_FAILED_TEMPLATE_CORRUPT.toString(), safeMessage(corruptError));
        }
        return safeMessage(root);
    }

    private static String safeMessage(Throwable t) {
        if (t == null) {
            return "";
        }
        String m = t.getMessage();
        return (m != null && !m.trim().isEmpty()) ? m.trim() : t.getClass().getSimpleName();
    }

    private static String illegalElementCode(String message) {
        if (message == null) {
            return "ODT";
        }
        int colon = message.lastIndexOf(':');
        if (colon >= 0) {
            String code = message.substring(colon + 1).trim();
            if (!code.isEmpty()) {
                return "Element " + code;
            }
        }
        return "ODT";
    }

    /**
     * Inspects stack frames of {@code failure} and its causes for ODFDOM
     * element visitors (e.g. {@code DrawRectElement} -&gt; {@code <draw:rect>}),
     * preferring non-paragraph elements such as drawing shapes or tables.
     */
    static String odfElementFromStack(Throwable failure) {
        String fallback = null;
        Set<Throwable> seen = new HashSet<Throwable>();
        for (Throwable t = failure; t != null && seen.add(t); t = t.getCause()) {
            for (StackTraceElement frame : t.getStackTrace()) {
                String tag = toOdfTag(frame.getClassName());
                if (tag != null) {
                    if (!"<text:p>".equals(tag) && !"<text:h>".equals(tag)) {
                        return tag;
                    }
                    if (fallback == null) {
                        fallback = tag;
                    }
                }
            }
        }
        return fallback;
    }

    private static String toOdfTag(String className) {
        final String prefix = "org.odftoolkit.odfdom.dom.element.";
        if (className == null || !className.startsWith(prefix) || !className.endsWith("Element")) {
            return null;
        }
        String rest = className.substring(prefix.length());
        int dot = rest.indexOf('.');
        if (dot <= 0 || dot >= rest.length() - 1) {
            return null;
        }
        String ns = rest.substring(0, dot);
        String simple = rest.substring(dot + 1, rest.length() - "Element".length());
        if (simple.toLowerCase(java.util.Locale.ROOT).startsWith(ns.toLowerCase(java.util.Locale.ROOT))
                && simple.length() > ns.length()) {
            simple = simple.substring(ns.length());
        }
        StringBuilder local = new StringBuilder();
        for (int i = 0; i < simple.length(); i++) {
            char c = simple.charAt(i);
            if (Character.isUpperCase(c)) {
                if (i > 0) {
                    local.append('-');
                }
                local.append(Character.toLowerCase(c));
            } else {
                local.append(c);
            }
        }
        if (local.length() == 0) {
            return null;
        }
        return "<" + ns + ":" + local + ">";
    }

    /**
     * @param text a text:p, text:h, text:list ... of the shape
     * @param out the inline nodes: a span per paragraph, line breaks between
     */
    private static void collect(Element text, Document dom, List<Node> out) {
        if ("p".equals(text.getLocalName()) || "h".equals(text.getLocalName())) {
            if (!out.isEmpty()) {
                out.add(dom.createElementNS(TEXT_NS, "text:line-break"));
            }
            Element span = dom.createElementNS(TEXT_NS, "text:span");
            String style = text.getAttributeNS(TEXT_NS, "style-name");
            if (style != null && !style.isEmpty()) {
                span.setAttributeNS(TEXT_NS, "text:style-name", style);
            }
            List<Node> children = new ArrayList<Node>();
            for (Node c = text.getFirstChild(); c != null; c = c.getNextSibling()) {
                children.add(c);
            }
            for (Node c : children) {
                //no further shapes or frames inside the line
                if (!(c instanceof Element && DRAW_NS.equals(c.getNamespaceURI()))) {
                    span.appendChild(c);
                }
            }
            out.add(span);
        } else {
            //list, section: their paragraphs one after the other
            for (Node c = text.getFirstChild(); c != null; c = c.getNextSibling()) {
                if (c instanceof Element) {
                    Element e = (Element) c;
                    if (TEXT_NS.equals(e.getNamespaceURI())) {
                        collect(e, dom, out);
                    }
                }
            }
        }
    }

    private static boolean hasVisibleContent(List<Node> nodes) {
        for (Node n : nodes) {
            if (n instanceof Element) {
                if (n.hasChildNodes()) {
                    return true;
                }
                if ("line-break".equals(n.getLocalName()) || "tab".equals(n.getLocalName()) || "s".equals(n.getLocalName())) {
                    return true;
                }
            } else if (n.getNodeValue() != null && !n.getNodeValue().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasText(Element shape) {
        for (Node c = shape.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c instanceof Element && TEXT_NS.equals(c.getNamespaceURI()) && TEXT.contains(c.getLocalName())) {
                return true;
            }
        }
        return false;
    }

    private static boolean inTextBox(Node n) {
        for (Node p = n.getParentNode(); p != null; p = p.getParentNode()) {
            if (DRAW_NS.equals(p.getNamespaceURI()) && "text-box".equals(p.getLocalName())) {
                return true;
            }
        }
        return false;
    }

    private static Node enclosingParagraph(Node n) {
        for (Node p = n.getParentNode(); p != null; p = p.getParentNode()) {
            if (TEXT_NS.equals(p.getNamespaceURI()) && INLINE_PARENTS.contains(p.getLocalName())) {
                return p;
            }
            if (TABLE_NS.equals(p.getNamespaceURI())
                    && ("table-cell".equals(p.getLocalName()) || "covered-table-cell".equals(p.getLocalName()))) {
                return null;
            }
        }
        return null;
    }

    private static boolean inParagraph(Node n) {
        return enclosingParagraph(n) != null;
    }

    private static Node directChildContaining(Node ancestor, Node descendant) {
        Node cur = descendant;
        while (cur != null && cur.getParentNode() != ancestor) {
            cur = cur.getParentNode();
        }
        return cur;
    }

    private static boolean inTableCell(Node n) {
        for (Node p = n.getParentNode(); p != null; p = p.getParentNode()) {
            if (TABLE_NS.equals(p.getNamespaceURI()) && ("table-cell".equals(p.getLocalName()) || "covered-table-cell".equals(p.getLocalName()))) {
                return true;
            }
        }
        return false;
    }
}
