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
package org.openyabs.pruefung.engine;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Strict I-JSON (RFC 7493) parser and RFC 8785 (JCS) canonical JSON serializer
 * &amp; SHA-256 hasher, matching {@code pruefe_regelpaket_v1.2.py} byte-for-byte.
 */
public final class JcsCanonicalizer {

    /** 2^53 = 9007199254740992 (maximum safe IEEE-754 integer per I-JSON / RFC 8785). */
    public static final long MAX_SAFE_INTEGER = 1L << 53;

    private static final ObjectMapper STRICT_MAPPER = JsonMapper.builder()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .disable(JsonReadFeature.ALLOW_NON_NUMERIC_NUMBERS)
            .disable(JsonReadFeature.ALLOW_JAVA_COMMENTS)
            .disable(JsonReadFeature.ALLOW_SINGLE_QUOTES)
            .disable(JsonReadFeature.ALLOW_TRAILING_COMMA)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private JcsCanonicalizer() {
    }

    /**
     * Parses UTF-8 JSON strictly per I-JSON (RFC 7493): rejects duplicate object
     * keys, NaN/Infinity, trailing tokens, and integers exceeding {@code +-2^53}.
     */
    public static JsonNode parseStrictIJson(String jsonText) {
        if (jsonText == null || jsonText.trim().isEmpty()) {
            throw new IllegalArgumentException("JSON text must not be empty");
        }
        JsonNode root;
        try {
            root = STRICT_MAPPER.readTree(jsonText);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid I-JSON: " + e.getOriginalMessage(), e);
        }
        if (root == null) {
            throw new IllegalArgumentException("Empty JSON document");
        }
        List<String> unsafeInts = findUnsafeIntegers(root);
        if (!unsafeInts.isEmpty()) {
            throw new IllegalArgumentException(
                    "Integer outside IEEE-754 safe range (+/- 2^53) at " + String.join(", ", unsafeInts));
        }
        return root;
    }

    /**
     * Finds JSON pointer paths of any integer values with {@code |val| > 2^53}.
     */
    public static List<String> findUnsafeIntegers(JsonNode node) {
        List<String> out = new ArrayList<String>();
        collectUnsafeIntegers(node, "", out);
        return out;
    }

    private static void collectUnsafeIntegers(JsonNode node, String path, List<String> out) {
        if (node == null || node.isNull() || node.isBoolean()) {
            return;
        }
        if (node.isIntegralNumber()) {
            BigInteger bi = node.bigIntegerValue();
            if (bi.abs().compareTo(BigInteger.valueOf(MAX_SAFE_INTEGER)) > 0) {
                out.add(path.isEmpty() ? "/" : path);
            }
        } else if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> it = node.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                collectUnsafeIntegers(e.getValue(), path + "/" + e.getKey(), out);
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                collectUnsafeIntegers(node.get(i), path + "/" + i, out);
            }
        }
    }

    /**
     * Produces the RFC 8785 (JCS) canonical JSON string after removing top-level
     * {@code "$schema"} (matching {@code kanonischer_text()} in {@code pruefe_regelpaket_v1.2.py}).
     */
    public static String canonicalRulePackageText(JsonNode root) {
        if (root != null && root.isObject() && root.has("$schema")) {
            ObjectNode copy = ((ObjectNode) root).deepCopy();
            copy.remove("$schema");
            return serializeJcs(copy);
        }
        return serializeJcs(root);
    }

    /**
     * Computes lowercase SHA-256 hex digest over {@link #canonicalRulePackageText(JsonNode)}.
     */
    public static String canonicalRulePackageSha256(JsonNode root) {
        return sha256Hex(canonicalRulePackageText(root).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Serializes any {@link JsonNode} strictly according to RFC 8785 (JCS).
     */
    public static String serializeJcs(JsonNode node) {
        StringBuilder sb = new StringBuilder(256);
        writeJcs(node, sb);
        return sb.toString();
    }

    private static void writeJcs(JsonNode node, StringBuilder sb) {
        if (node == null || node.isNull()) {
            sb.append("null");
            return;
        }
        if (node.isBoolean()) {
            sb.append(node.booleanValue() ? "true" : "false");
            return;
        }
        if (node.isNumber()) {
            if (node.isIntegralNumber()) {
                BigInteger bi = node.bigIntegerValue();
                if (bi.abs().compareTo(BigInteger.valueOf(MAX_SAFE_INTEGER)) <= 0) {
                    sb.append(bi.toString());
                    return;
                }
            }
            sb.append(formatJcsNumber(node.doubleValue()));
            return;
        }
        if (node.isTextual()) {
            writeJcsString(node.textValue(), sb);
            return;
        }
        if (node.isArray()) {
            sb.append('[');
            for (int i = 0; i < node.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                writeJcs(node.get(i), sb);
            }
            sb.append(']');
            return;
        }
        if (node.isObject()) {
            List<String> keys = new ArrayList<String>();
            Iterator<String> it = node.fieldNames();
            while (it.hasNext()) {
                keys.add(it.next());
            }
            // Java String.compareTo compares UTF-16 code units, matching RFC 8785 Section 3.2.3
            Collections.sort(keys);
            sb.append('{');
            for (int i = 0; i < keys.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                String k = keys.get(i);
                writeJcsString(k, sb);
                sb.append(':');
                writeJcs(node.get(k), sb);
            }
            sb.append('}');
            return;
        }
        throw new IllegalArgumentException("Unsupported JsonNode type: " + node.getNodeType());
    }

    /**
     * Formats an IEEE-754 double according to ECMAScript Number::toString / RFC 8785 Section 3.2.2.3.
     */
    public static String formatJcsNumber(double val) {
        if (!Double.isFinite(val)) {
            throw new IllegalArgumentException("Non-finite number not allowed in JCS: " + val);
        }
        if (val == 0.0d) {
            return "0";
        }
        String sign = val < 0.0d ? "-" : "";
        double av = Math.abs(val);
        // Java Double.toString produces the exact shortest round-trip IEEE-754 decimal representation
        BigDecimal bd = new BigDecimal(Double.toString(av)).stripTrailingZeros();
        String digits = bd.unscaledValue().abs().toString();
        int k = digits.length();
        int exp = -bd.scale();
        int n = k + exp;

        String formatted;
        if (k <= n && n <= 21) {
            StringBuilder s = new StringBuilder(n);
            s.append(digits);
            for (int i = 0; i < n - k; i++) {
                s.append('0');
            }
            formatted = s.toString();
        } else if (0 < n && n <= 21) {
            formatted = digits.substring(0, n) + "." + digits.substring(n);
        } else if (-6 < n && n <= 0) {
            StringBuilder s = new StringBuilder(2 + (-n) + k);
            s.append("0.");
            for (int i = 0; i < -n; i++) {
                s.append('0');
            }
            s.append(digits);
            formatted = s.toString();
        } else {
            int e = n - 1;
            String eSign = e >= 0 ? "+" : "-";
            if (k == 1) {
                formatted = digits + "e" + eSign + Math.abs(e);
            } else {
                formatted = digits.charAt(0) + "." + digits.substring(1) + "e" + eSign + Math.abs(e);
            }
        }
        return sign + formatted;
    }

    private static void writeJcsString(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\b':
                    sb.append("\\b");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\f':
                    sb.append("\\f");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                default:
                    if (ch < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) ch));
                    } else {
                        sb.append(ch);
                    }
                    break;
            }
        }
        sb.append('"');
    }

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(data);
            StringBuilder hex = new StringBuilder(d.length * 2);
            for (byte b : d) {
                hex.append(Character.forDigit((b >>> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
