package com.eonmux.cadetcoder.harness;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Writes a plain value as the one text the harness hashes and compares.
 *
 * <p>Object keys are sorted and there is no insignificant whitespace, so the same value produces the
 * same bytes every time. Whole numbers below 10<sup>15</sup> in magnitude are written without a
 * fraction, so a {@code double} the model language computed and the integer literal it equals hash
 * the same. A larger whole {@code double} keeps Java's exponent form, so it does not hash the same
 * as the integer literal it equals.</p>
 *
 * <p>Each text is written by a writer of its own, so this is safe to use from any thread.</p>
 */
final class CanonicalJson {

    private final StringBuilder out = new StringBuilder();

    private CanonicalJson() {
    }

    /**
     * The canonical JSON text of a value.
     *
     * @param value any plain value
     * @return its canonical text
     */
    static String of(Object value) {
        CanonicalJson writer = new CanonicalJson();
        writer.write(value);
        return writer.out.toString();
    }

    private void write(Object value) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof Boolean || value instanceof Integer || value instanceof Long) {
            out.append(value);
        } else if (value instanceof Number number) {
            writeNumber(number.doubleValue());
        } else if (value instanceof String text) {
            writeString(text);
        } else if (value instanceof Map<?, ?> map) {
            writeObject(map);
        } else if (value instanceof List<?> list) {
            writeArray(list);
        } else {
            // Nothing else is a value. Writing its toString() would let a foreign object into the
            // ledger under a shape nothing can read back, so it is named instead of serialised.
            writeString(value.getClass().getSimpleName() + ":" + value);
        }
    }

    private void writeNumber(double d) {
        if (Double.isNaN(d) || Double.isInfinite(d)) {
            // JSON has no way to say either; a model that produced one has a bug, and the bug must
            // be visible in the record rather than crash the writer.
            writeString(Double.toString(d));
            return;
        }
        if (d == Math.rint(d) && Math.abs(d) < 1e15) {
            out.append((long) d);
            return;
        }
        out.append(d);
    }

    private void writeObject(Map<?, ?> map) {
        Map<String, Object> sorted = new TreeMap<>();
        map.forEach((key, value) -> sorted.put((String) key, value));
        out.append('{');
        boolean first = true;
        for (Map.Entry<String, Object> entry : sorted.entrySet()) {
            if (!first) {
                out.append(',');
            }
            first = false;
            writeString(entry.getKey());
            out.append(':');
            write(entry.getValue());
        }
        out.append('}');
    }

    private void writeArray(List<?> list) {
        out.append('[');
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            write(list.get(i));
        }
        out.append(']');
    }

    private void writeString(String s) {
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"'  -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default   -> appendPlain(c);
            }
        }
        out.append('"');
    }

    private void appendPlain(char c) {
        if (c < 0x20) {
            out.append(String.format("\\u%04x", (int) c));
        } else {
            out.append(c);
        }
    }
}
