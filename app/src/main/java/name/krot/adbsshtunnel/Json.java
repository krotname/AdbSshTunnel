package name.krot.adbsshtunnel;

import java.util.*;

/** Minimal dependency-free JSON for the control API: bounded depth and strict types. */
public final class Json {
    private static final int MAX_DEPTH = 32;

    private Json() { }

    public static String write(Object value) {
        StringBuilder out = new StringBuilder();
        writeValue(out, value, 0);
        return out.toString();
    }

    private static void writeValue(StringBuilder out, Object value, int depth) {
        if (depth > MAX_DEPTH) throw new IllegalArgumentException("JSON nesting is too deep");
        if (value == null) { out.append("null"); return; }
        if (value instanceof String) { writeString(out, (String) value); return; }
        if (value instanceof Boolean) { out.append(value); return; }
        if (value instanceof Number) { writeNumber(out, (Number) value); return; }
        if (value instanceof Map) {
            out.append('{');
            boolean first = true;
            for (Object entryObject : ((Map<?, ?>) value).entrySet()) {
                Map.Entry<?, ?> entry = (Map.Entry<?, ?>) entryObject;
                if (!(entry.getKey() instanceof String))
                    throw new IllegalArgumentException("JSON object keys must be strings");
                if (!first) out.append(',');
                first = false;
                writeString(out, (String) entry.getKey());
                out.append(':');
                writeValue(out, entry.getValue(), depth + 1);
            }
            out.append('}');
            return;
        }
        if (value instanceof List) {
            out.append('[');
            boolean first = true;
            for (Object item : (List<?>) value) {
                if (!first) out.append(',');
                first = false;
                writeValue(out, item, depth + 1);
            }
            out.append(']');
            return;
        }
        throw new IllegalArgumentException("Unsupported JSON value: " + value.getClass().getName());
    }

    private static void writeNumber(StringBuilder out, Number number) {
        if (number instanceof Double || number instanceof Float) {
            double value = number.doubleValue();
            if (!Double.isFinite(value)) throw new IllegalArgumentException("JSON cannot hold NaN or infinity");
            out.append(value);
            return;
        }
        out.append(number.longValue());
    }

    private static void writeString(StringBuilder out, String value) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                case '\b': out.append("\\b"); break;
                case '\f': out.append("\\f"); break;
                default:
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
            }
        }
        out.append('"');
    }

    public static Object parse(String text) {
        if (text == null) throw new IllegalArgumentException("JSON text is required");
        Parser parser = new Parser(text);
        Object value = parser.value(0);
        parser.skipWhitespace();
        if (!parser.atEnd()) throw parser.error("Unexpected trailing content");
        return value;
    }

    private static final class Parser {
        private final String text;
        private int index;
        Parser(String text) { this.text = text; }
        boolean atEnd() { return index >= text.length(); }
        IllegalArgumentException error(String message) {
            return new IllegalArgumentException(message + " at offset " + index);
        }
        void skipWhitespace() {
            while (index < text.length()) {
                char c = text.charAt(index);
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') index++;
                else break;
            }
        }
        char peek() {
            skipWhitespace();
            if (atEnd()) throw error("Unexpected end of JSON");
            return text.charAt(index);
        }
        void expect(char expected) {
            if (peek() != expected) throw error("Expected '" + expected + "'");
            index++;
        }
        Object value(int depth) {
            if (depth > MAX_DEPTH) throw error("JSON nesting is too deep");
            char c = peek();
            switch (c) {
                case '{': return object(depth + 1);
                case '[': return array(depth + 1);
                case '"': return string();
                case 't': literal("true"); return Boolean.TRUE;
                case 'f': literal("false"); return Boolean.FALSE;
                case 'n': literal("null"); return null;
                default:
                    if (c == '-' || (c >= '0' && c <= '9')) return number();
                    throw error("Unexpected character '" + c + "'");
            }
        }
        void literal(String value) {
            if (!text.startsWith(value, index)) throw error("Expected " + value);
            index += value.length();
        }
        Map<String,Object> object(int depth) {
            expect('{');
            Map<String,Object> map = new LinkedHashMap<>();
            if (peek() == '}') { index++; return map; }
            while (true) {
                if (peek() != '"') throw error("Object key must be a string");
                String key = string();
                expect(':');
                map.put(key, value(depth));
                char next = peek();
                if (next == ',') { index++; continue; }
                if (next == '}') { index++; return map; }
                throw error("Expected ',' or '}'");
            }
        }
        List<Object> array(int depth) {
            expect('[');
            List<Object> list = new ArrayList<>();
            if (peek() == ']') { index++; return list; }
            while (true) {
                list.add(value(depth));
                char next = peek();
                if (next == ',') { index++; continue; }
                if (next == ']') { index++; return list; }
                throw error("Expected ',' or ']'");
            }
        }
        String string() {
            expect('"');
            StringBuilder out = new StringBuilder();
            while (true) {
                if (atEnd()) throw error("Unterminated string");
                char c = text.charAt(index++);
                if (c == '"') return out.toString();
                if (c == '\\') {
                    if (atEnd()) throw error("Unterminated escape");
                    char escape = text.charAt(index++);
                    switch (escape) {
                        case '"': out.append('"'); break;
                        case '\\': out.append('\\'); break;
                        case '/': out.append('/'); break;
                        case 'b': out.append('\b'); break;
                        case 'f': out.append('\f'); break;
                        case 'n': out.append('\n'); break;
                        case 'r': out.append('\r'); break;
                        case 't': out.append('\t'); break;
                        case 'u':
                            if (index + 4 > text.length()) throw error("Short unicode escape");
                            String hex = text.substring(index, index + 4);
                            try { out.append((char) Integer.parseInt(hex, 16)); }
                            catch (NumberFormatException e) { throw error("Invalid unicode escape"); }
                            index += 4;
                            break;
                        default: throw error("Invalid escape");
                    }
                    continue;
                }
                if (c < 0x20) throw error("Control character in string");
                out.append(c);
            }
        }
        Object number() {
            int start = index;
            if (peek() == '-') index++;
            if (atEnd()) throw error("Incomplete number");
            if (text.charAt(index) == '0') index++;
            else {
                if (!isDigit(text.charAt(index))) throw error("Invalid number");
                while (!atEnd() && isDigit(text.charAt(index))) index++;
            }
            boolean decimal = false;
            if (!atEnd() && text.charAt(index) == '.') {
                decimal = true; index++;
                if (atEnd() || !isDigit(text.charAt(index))) throw error("Invalid fraction");
                while (!atEnd() && isDigit(text.charAt(index))) index++;
            }
            if (!atEnd() && (text.charAt(index) == 'e' || text.charAt(index) == 'E')) {
                decimal = true; index++;
                if (!atEnd() && (text.charAt(index) == '+' || text.charAt(index) == '-')) index++;
                if (atEnd() || !isDigit(text.charAt(index))) throw error("Invalid exponent");
                while (!atEnd() && isDigit(text.charAt(index))) index++;
            }
            String token = text.substring(start, index);
            if (!decimal) {
                try { return Long.parseLong(token); }
                catch (NumberFormatException ignored) { /* fall through to double */ }
            }
            try { return Double.parseDouble(token); }
            catch (NumberFormatException e) { throw error("Invalid number"); }
        }
        private boolean isDigit(char c) { return c >= '0' && c <= '9'; }
    }
}
