package com.modern.overlayinfo.newui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Phase 6: pure JSON tree parse/write (no org.json).
 *
 * Why: the only org.json on this toolchain is the android.jar
 * stub, whose constructors throw on the JVM, so export/import
 * JSON could not be round-trip tested. This strict parser is
 * used as a pre-validation pass in Store.previewImport /
 * importJson (duplicate keys and corrupt JSON are rejected
 * before org.json ever sees the file) and is fully unit-tested
 * on the JVM. On-device org.json remains the storage format.
 */
final class JsonTree {
    private JsonTree() {}

    static final int MAX_DEPTH = 32;
    static final int MAX_CHARS = 2_000_000;

    static final class JsonException extends Exception {
        JsonException(String msg) { super(msg); }
    }

    // ---------------- parse ----------------
    private static final class P {
        final String s; int i;
        P(String s) { this.s = s; }
        void ws() {
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') i++;
                else break;
            }
        }
        char peek() throws JsonException {
            ws();
            if (i >= s.length()) throw new JsonException("unexpected end");
            return s.charAt(i);
        }
        void expect(char c) throws JsonException {
            if (peek() != c) throw new JsonException("expected " + c
                    + " at " + i);
            i++;
        }
    }

    /** Parse to Map/List/String/Long/Double/Boolean/null. */
    static Object parse(String text) throws JsonException {
        if (text == null) throw new JsonException("null");
        if (text.length() > MAX_CHARS)
            throw new JsonException("too large");
        P p = new P(text);
        Object v = value(p, 0);
        p.ws();
        if (p.i != text.length())
            throw new JsonException("trailing data at " + p.i);
        return v;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> parseObject(String text)
            throws JsonException {
        Object v = parse(text);
        if (!(v instanceof Map))
            throw new JsonException("root is not an object");
        return (Map<String, Object>) v;
    }

    private static Object value(P p, int depth) throws JsonException {
        if (depth > MAX_DEPTH) throw new JsonException("too deep");
        char c = p.peek();
        switch (c) {
            case '{': return object(p, depth);
            case '[': return array(p, depth);
            case '"': return string(p);
            case 't': literal(p, "true"); return Boolean.TRUE;
            case 'f': literal(p, "false"); return Boolean.FALSE;
            case 'n': literal(p, "null"); return null;
            default: return number(p);
        }
    }

    private static void literal(P p, String lit) throws JsonException {
        if (!p.s.startsWith(lit, p.i))
            throw new JsonException("bad literal at " + p.i);
        p.i += lit.length();
    }

    private static Map<String, Object> object(P p, int depth)
            throws JsonException {
        p.expect('{');
        Map<String, Object> out = new LinkedHashMap<>();
        if (p.peek() == '}') { p.i++; return out; }
        while (true) {
            String key = string(p);
            if (out.containsKey(key))
                throw new JsonException("duplicate key: " + key);
            p.expect(':');
            out.put(key, value(p, depth + 1));
            char c = p.peek();
            if (c == ',') { p.i++; continue; }
            if (c == '}') { p.i++; return out; }
            throw new JsonException("expected , or } at " + p.i);
        }
    }

    private static List<Object> array(P p, int depth)
            throws JsonException {
        p.expect('[');
        List<Object> out = new ArrayList<>();
        if (p.peek() == ']') { p.i++; return out; }
        while (true) {
            out.add(value(p, depth + 1));
            char c = p.peek();
            if (c == ',') { p.i++; continue; }
            if (c == ']') { p.i++; return out; }
            throw new JsonException("expected , or ] at " + p.i);
        }
    }

    private static String string(P p) throws JsonException {
        p.expect('"');
        StringBuilder sb = new StringBuilder();
        while (p.i < p.s.length()) {
            char c = p.s.charAt(p.i++);
            if (c == '"') return sb.toString();
            if (c < 0x20) throw new JsonException("control char");
            if (c != '\\') { sb.append(c); continue; }
            if (p.i >= p.s.length()) break;
            char e = p.s.charAt(p.i++);
            switch (e) {
                case '"': sb.append('"'); break;
                case '\\': sb.append('\\'); break;
                case '/': sb.append('/'); break;
                case 'b': sb.append('\b'); break;
                case 'f': sb.append('\f'); break;
                case 'n': sb.append('\n'); break;
                case 'r': sb.append('\r'); break;
                case 't': sb.append('\t'); break;
                case 'u': {
                    if (p.i + 4 > p.s.length())
                        throw new JsonException("bad \\u escape");
                    int code;
                    try {
                        code = Integer.parseInt(
                                p.s.substring(p.i, p.i + 4), 16);
                    } catch (NumberFormatException ex) {
                        throw new JsonException("bad \\u escape");
                    }
                    p.i += 4;
                    sb.append((char) code);
                    break;
                }
                default: throw new JsonException("bad escape \\" + e);
            }
        }
        throw new JsonException("unterminated string");
    }

    private static Object number(P p) throws JsonException {
        int start = p.i;
        if (p.i < p.s.length() && p.s.charAt(p.i) == '-') p.i++;
        boolean dbl = false;
        while (p.i < p.s.length()) {
            char c = p.s.charAt(p.i);
            if (c >= '0' && c <= '9') { p.i++; continue; }
            if (c == '.' || c == 'e' || c == 'E' || c == '+'
                    || c == '-') { dbl = true; p.i++; continue; }
            break;
        }
        if (start == p.i) throw new JsonException("bad value at " + p.i);
        String num = p.s.substring(start, p.i);
        try {
            return dbl ? (Object) Double.valueOf(num)
                    : (Object) Long.valueOf(num);
        } catch (NumberFormatException e) {
            throw new JsonException("bad number: " + num);
        }
    }

    // ---------------- write ----------------
    static String write(Object v) {
        StringBuilder sb = new StringBuilder();
        write(sb, v, 0);
        return sb.toString();
    }

    private static void write(StringBuilder sb, Object v, int depth) {
        if (depth > MAX_DEPTH) throw new IllegalArgumentException("deep");
        if (v == null) { sb.append("null"); return; }
        if (v instanceof String) { writeString(sb, (String) v); return; }
        if (v instanceof Boolean) { sb.append(v); return; }
        if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d))
                throw new IllegalArgumentException("non-finite number");
            sb.append(v instanceof Double || v instanceof Float
                    ? trimDouble(d) : v.toString());
            return;
        }
        if (v instanceof Map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                if (!first) sb.append(',');
                first = false;
                writeString(sb, String.valueOf(e.getKey()));
                sb.append(':');
                write(sb, e.getValue(), depth + 1);
            }
            sb.append('}');
            return;
        }
        if (v instanceof List) {
            sb.append('[');
            boolean first = true;
            for (Object o : (List<?>) v) {
                if (!first) sb.append(',');
                first = false;
                write(sb, o, depth + 1);
            }
            sb.append(']');
            return;
        }
        throw new IllegalArgumentException("unsupported: "
                + v.getClass().getSimpleName());
    }

    private static String trimDouble(double d) {
        if (d == Math.rint(d) && Math.abs(d) < 1e15)
            return Long.toString(Math.round(d)) + ".0";
        return Double.toString(d);
    }

    private static void writeString(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format(
                            "\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        sb.append('"');
    }
}
