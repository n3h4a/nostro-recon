package com.n3h4a.recon.parse;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A small XML reader that builds an element tree. It handles what bank statement files need (namespaces,
 * entities, CDATA, comments, processing instructions) and nothing more: no DTDs or external entities, which
 * also means no XXE attacks from an untrusted statement file. Hand-written so the core compiles to JavaScript.
 */
public final class Xml {

    /** An element; names are local names with any namespace prefix removed. */
    public static final class Element {
        public final String name;
        public final Map<String, String> attributes = new HashMap<>();
        public final List<Element> children = new ArrayList<>();
        public final int line;
        final StringBuilder text = new StringBuilder();

        Element(String name, int line) {
            this.name = name;
            this.line = line;
        }

        public String text() {
            return text.toString().trim();
        }

        public Element child(String n) {
            for (Element c : children) {
                if (c.name.equals(n)) {
                    return c;
                }
            }
            return null;
        }

        public List<Element> all(String n) {
            List<Element> out = new ArrayList<>();
            for (Element c : children) {
                if (c.name.equals(n)) {
                    out.add(c);
                }
            }
            return out;
        }

        /** Follows a path of child names, e.g. {@code path("Tp", "CdOrPrtry", "Cd")}; null if any step is missing. */
        public Element path(String... names) {
            Element e = this;
            for (String n : names) {
                e = e.child(n);
                if (e == null) {
                    return null;
                }
            }
            return e;
        }

        /** Text at a path, or "" when the path does not exist. */
        public String text(String... names) {
            Element e = path(names);
            return e == null ? "" : e.text();
        }
    }

    private final String s;
    private int pos;
    private int line = 1;

    private Xml(String s) {
        this.s = s;
    }

    public static Element parse(String xml) {
        Xml x = new Xml(xml == null ? "" : xml);
        return x.document();
    }

    private Element document() {
        if (s.startsWith("\uFEFF")) {
            pos = 1;
        }
        skipMisc();
        if (pos >= s.length() || s.charAt(pos) != '<') {
            throw new ParseException("Not an XML document", line);
        }
        Element root = element();
        skipMisc();
        return root;
    }

    private void skipMisc() {
        while (pos < s.length()) {
            char c = s.charAt(pos);
            if (Character.isWhitespace(c)) {
                advance();
            } else if (s.startsWith("<?", pos)) {
                skipPast("?>");
            } else if (s.startsWith("<!--", pos)) {
                skipPast("-->");
            } else if (s.startsWith("<!DOCTYPE", pos) || s.startsWith("<!doctype", pos)) {
                throw new ParseException("DOCTYPE declarations are not accepted in statement files", line);
            } else {
                return;
            }
        }
    }

    private void skipPast(String end) {
        int at = s.indexOf(end, pos);
        if (at < 0) {
            throw new ParseException("Unterminated " + s.substring(pos, Math.min(pos + 4, s.length())), line);
        }
        while (pos < at + end.length()) {
            advance();
        }
    }

    private void advance() {
        if (s.charAt(pos) == '\n') {
            line++;
        }
        pos++;
    }

    private Element element() {
        int startLine = line;
        advance(); // <
        String name = name();
        Element el = new Element(localName(name), startLine);
        while (true) {
            skipSpaces();
            if (pos >= s.length()) {
                throw new ParseException("Unterminated tag <" + name, startLine);
            }
            char c = s.charAt(pos);
            if (c == '/') {
                advance();
                expect('>');
                return el;
            }
            if (c == '>') {
                advance();
                break;
            }
            String attr = name();
            skipSpaces();
            expect('=');
            skipSpaces();
            char q = s.charAt(pos);
            if (q != '"' && q != '\'') {
                throw new ParseException("Attribute " + attr + " must be quoted", line);
            }
            advance();
            int start = pos;
            while (pos < s.length() && s.charAt(pos) != q) {
                advance();
            }
            el.attributes.put(localName(attr), unescape(s.substring(start, pos)));
            advance();
        }
        // content
        while (true) {
            if (pos >= s.length()) {
                throw new ParseException("Missing </" + name + ">", startLine);
            }
            if (s.startsWith("</", pos)) {
                pos += 2;
                String close = name();
                if (!close.equals(name)) {
                    throw new ParseException("Expected </" + name + "> but found </" + close + ">", line);
                }
                skipSpaces();
                expect('>');
                return el;
            }
            if (s.startsWith("<!--", pos)) {
                skipPast("-->");
            } else if (s.startsWith("<![CDATA[", pos)) {
                int end = s.indexOf("]]>", pos);
                if (end < 0) {
                    throw new ParseException("Unterminated CDATA", line);
                }
                el.text.append(s, pos + 9, end);
                while (pos < end + 3) {
                    advance();
                }
            } else if (s.startsWith("<?", pos)) {
                skipPast("?>");
            } else if (s.charAt(pos) == '<') {
                el.children.add(element());
            } else {
                int start = pos;
                while (pos < s.length() && s.charAt(pos) != '<') {
                    advance();
                }
                el.text.append(unescape(s.substring(start, pos)));
            }
        }
    }

    private String name() {
        int start = pos;
        while (pos < s.length()) {
            char c = s.charAt(pos);
            if (Character.isWhitespace(c) || c == '>' || c == '/' || c == '=') {
                break;
            }
            pos++;
        }
        if (start == pos) {
            throw new ParseException("Expected a name", line);
        }
        return s.substring(start, pos);
    }

    private void skipSpaces() {
        while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) {
            advance();
        }
    }

    private void expect(char c) {
        if (pos >= s.length() || s.charAt(pos) != c) {
            throw new ParseException("Expected '" + c + "'", line);
        }
        advance();
    }

    private static String localName(String qualified) {
        int colon = qualified.indexOf(':');
        return colon < 0 ? qualified : qualified.substring(colon + 1);
    }

    static String unescape(String t) {
        if (t.indexOf('&') < 0) {
            return t;
        }
        StringBuilder b = new StringBuilder();
        int i = 0;
        while (i < t.length()) {
            char c = t.charAt(i);
            int semi = c == '&' ? t.indexOf(';', i) : -1;
            if (semi > i) {
                String ent = t.substring(i + 1, semi);
                String rep = switch (ent) {
                    case "amp" -> "&";
                    case "lt" -> "<";
                    case "gt" -> ">";
                    case "quot" -> "\"";
                    case "apos" -> "'";
                    default -> {
                        if (ent.startsWith("#x") || ent.startsWith("#X")) {
                            yield String.valueOf((char) Integer.parseInt(ent.substring(2), 16));
                        } else if (ent.startsWith("#")) {
                            yield String.valueOf((char) Integer.parseInt(ent.substring(1)));
                        }
                        yield null;
                    }
                };
                if (rep != null) {
                    b.append(rep);
                    i = semi + 1;
                    continue;
                }
            }
            b.append(c);
            i++;
        }
        return b.toString();
    }
}
