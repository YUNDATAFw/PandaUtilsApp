package cn.panda.utils.library.Registry;

import cn.panda.utils.library.Registry.exceptions.ImportFormatException;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * P3-5: 导入导出专用的极简 JSON 读写。
 *
 * <p>不依赖 {@code org.json}（纯 JVM 单元测试里是 stub）或第三方库。只覆盖导出格式需要的子集：
 * object / array / string / number / boolean / null。解析是严格的（拒绝尾随内容、控制字符、
 * 非法转义、超深嵌套），错误统一抛 {@link ImportFormatException}。
 */
final class RegistryJson {

    /** 防止恶意/损坏输入把导入线程的栈打爆。 */
    private static final int MAX_DEPTH = 256;

    private RegistryJson() {
    }

    // ------------------------------------------------------------------ writing

    static void writeString(Writer out, String value) throws IOException {
        out.write('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"':
                    out.write("\\\"");
                    break;
                case '\\':
                    out.write("\\\\");
                    break;
                case '\b':
                    out.write("\\b");
                    break;
                case '\f':
                    out.write("\\f");
                    break;
                case '\n':
                    out.write("\\n");
                    break;
                case '\r':
                    out.write("\\r");
                    break;
                case '\t':
                    out.write("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        out.write("\\u00");
                        out.write(Character.forDigit((c >>> 4) & 0xF, 16));
                        out.write(Character.forDigit(c & 0xF, 16));
                    } else {
                        out.write(c);
                    }
                    break;
            }
        }
        out.write('"');
    }

    // ------------------------------------------------------------------ parsing

    static Object parse(String text) {
        if (text == null) {
            throw new ImportFormatException("Import JSON must not be null");
        }
        Parser parser = new Parser(text);
        Object value = parser.parseValue(0);
        parser.skipWhitespace();
        if (!parser.atEnd()) {
            throw parser.error("unexpected trailing content");
        }
        return value;
    }

    static Object parse(Reader reader) throws IOException {
        if (reader == null) {
            throw new ImportFormatException("Import reader must not be null");
        }
        StringBuilder builder = new StringBuilder(4096);
        char[] buffer = new char[4096];
        int read;
        while ((read = reader.read(buffer)) >= 0) {
            builder.append(buffer, 0, read);
        }
        return parse(builder.toString());
    }

    private static final class Parser {
        private final String text;
        private int pos;

        Parser(String text) {
            this.text = text;
        }

        boolean atEnd() {
            return pos >= text.length();
        }

        void skipWhitespace() {
            while (pos < text.length()) {
                char c = text.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        ImportFormatException error(String message) {
            return new ImportFormatException(message + " at offset " + pos);
        }

        Object parseValue(int depth) {
            if (depth > MAX_DEPTH) {
                throw error("nesting exceeds " + MAX_DEPTH + " levels");
            }
            skipWhitespace();
            if (atEnd()) {
                throw error("unexpected end of input");
            }
            char c = text.charAt(pos);
            switch (c) {
                case '{':
                    return parseObject(depth + 1);
                case '[':
                    return parseArray(depth + 1);
                case '"':
                    return parseString();
                case 't':
                    expectLiteral("true");
                    return Boolean.TRUE;
                case 'f':
                    expectLiteral("false");
                    return Boolean.FALSE;
                case 'n':
                    expectLiteral("null");
                    return null;
                default:
                    if (c == '-' || (c >= '0' && c <= '9')) {
                        return parseNumber();
                    }
                    throw error("unexpected character '" + c + "'");
            }
        }

        private Map<String, Object> parseObject(int depth) {
            expect('{');
            Map<String, Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (peek() == '}') {
                pos++;
                return map;
            }
            while (true) {
                skipWhitespace();
                if (peek() != '"') {
                    throw error("object key must be a string");
                }
                String key = parseString();
                if (map.containsKey(key)) {
                    throw error("duplicate object key '" + key + "'");
                }
                skipWhitespace();
                expect(':');
                Object value = parseValue(depth);
                map.put(key, value);
                skipWhitespace();
                char c = peek();
                if (c == ',') {
                    pos++;
                    continue;
                }
                if (c == '}') {
                    pos++;
                    return map;
                }
                throw error("expected ',' or '}'");
            }
        }

        private List<Object> parseArray(int depth) {
            expect('[');
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (peek() == ']') {
                pos++;
                return list;
            }
            while (true) {
                list.add(parseValue(depth));
                skipWhitespace();
                char c = peek();
                if (c == ',') {
                    pos++;
                    continue;
                }
                if (c == ']') {
                    pos++;
                    return list;
                }
                throw error("expected ',' or ']'");
            }
        }

        private String parseString() {
            expect('"');
            StringBuilder builder = new StringBuilder();
            while (true) {
                if (atEnd()) {
                    throw error("unterminated string");
                }
                char c = text.charAt(pos++);
                if (c == '"') {
                    return builder.toString();
                }
                if (c == '\\') {
                    if (atEnd()) {
                        throw error("unterminated escape sequence");
                    }
                    char escape = text.charAt(pos++);
                    switch (escape) {
                        case '"':
                        case '\\':
                        case '/':
                            builder.append(escape);
                            break;
                        case 'b':
                            builder.append('\b');
                            break;
                        case 'f':
                            builder.append('\f');
                            break;
                        case 'n':
                            builder.append('\n');
                            break;
                        case 'r':
                            builder.append('\r');
                            break;
                        case 't':
                            builder.append('\t');
                            break;
                        case 'u':
                            builder.append(parseUnicodeEscape());
                            break;
                        default:
                            throw error("invalid escape '\\" + escape + "'");
                    }
                } else if (c < 0x20) {
                    throw error("unescaped control character in string");
                } else {
                    builder.append(c);
                }
            }
        }

        private char parseUnicodeEscape() {
            if (pos + 4 > text.length()) {
                throw error("truncated unicode escape");
            }
            int value = 0;
            for (int i = 0; i < 4; i++) {
                int digit = Character.digit(text.charAt(pos + i), 16);
                if (digit < 0) {
                    throw error("invalid unicode escape");
                }
                value = (value << 4) | digit;
            }
            pos += 4;
            return (char) value;
        }

        private Object parseNumber() {
            int start = pos;
            if (peek() == '-') {
                pos++;
            }
            if (atEnd() || !Character.isDigit(text.charAt(pos))) {
                throw error("invalid number");
            }
            if (text.charAt(pos) == '0') {
                pos++;
                if (!atEnd() && Character.isDigit(text.charAt(pos))) {
                    throw error("invalid number: leading zero");
                }
            } else {
                while (!atEnd() && Character.isDigit(text.charAt(pos))) {
                    pos++;
                }
            }
            boolean floating = false;
            if (!atEnd() && text.charAt(pos) == '.') {
                floating = true;
                pos++;
                int fractionStart = pos;
                while (!atEnd() && Character.isDigit(text.charAt(pos))) {
                    pos++;
                }
                if (pos == fractionStart) {
                    throw error("invalid number fraction");
                }
            }
            if (!atEnd() && (text.charAt(pos) == 'e' || text.charAt(pos) == 'E')) {
                floating = true;
                pos++;
                if (!atEnd() && (text.charAt(pos) == '+' || text.charAt(pos) == '-')) {
                    pos++;
                }
                int exponentStart = pos;
                while (!atEnd() && Character.isDigit(text.charAt(pos))) {
                    pos++;
                }
                if (pos == exponentStart) {
                    throw error("invalid number exponent");
                }
            }
            String raw = text.substring(start, pos);
            if (floating) {
                double value = Double.parseDouble(raw);
                if (Double.isNaN(value) || Double.isInfinite(value)) {
                    throw error("number out of range");
                }
                return value;
            }
            try {
                return Long.parseLong(raw);
            } catch (NumberFormatException e) {
                throw error("integer out of 64-bit range");
            }
        }

        private void expectLiteral(String literal) {
            if (!text.startsWith(literal, pos)) {
                throw error("expected '" + literal + "'");
            }
            pos += literal.length();
        }

        private void expect(char c) {
            if (peek() != c) {
                throw error("expected '" + c + "'");
            }
            pos++;
        }

        private char peek() {
            if (atEnd()) {
                throw error("unexpected end of input");
            }
            return text.charAt(pos);
        }
    }
}
