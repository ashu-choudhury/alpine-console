package dev.ashu.alpineconsole;

import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Turns a terminal byte stream into plain lines for a line-oriented console.
 *
 * There is no screen here and no cursor addressing. Escape sequences are
 * consumed so they never reach the user as garbage: colours become spans,
 * a carriage return rewinds the current line (what progress output expects),
 * and cursor position reports are answered so programs that ask do not stall.
 */
public final class AnsiText {

    public interface Sink {
        void onLine(CharSequence line);
        void onPartial(CharSequence line);
        void onReply(byte[] bytes);
    }

    private static final int NORMAL = 0;
    private static final int ESC = 1;
    private static final int CSI = 2;
    private static final int OSC = 3;
    private static final int MAX_LINE = 4000;

    private final Sink sink;
    private final CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE);
    private final SpannableStringBuilder line = new SpannableStringBuilder();
    private final StringBuilder params = new StringBuilder();

    private int state = NORMAL;
    private int colour = -1;
    private boolean bold;

    public AnsiText(Sink sink) {
        this.sink = sink;
    }

    public void feed(byte[] data, int len) {
        CharBuffer chars;
        try {
            chars = decoder.decode(ByteBuffer.wrap(data, 0, len));
        } catch (Exception e) {
            return;
        }
        for (int i = 0; i < chars.limit(); i++) {
            handle(chars.get(i));
        }
        sink.onPartial(line);
    }

    private void handle(char c) {
        switch (state) {
            case NORMAL:
                normal(c);
                break;
            case ESC:
                if (c == '[') {
                    params.setLength(0);
                    state = CSI;
                } else if (c == ']') {
                    state = OSC;
                } else {
                    state = NORMAL;
                }
                break;
            case CSI:
                if (c >= 0x40 && c <= 0x7e) {
                    apply(params.toString(), c);
                    state = NORMAL;
                } else if (params.length() < 64) {
                    params.append(c);
                }
                break;
            case OSC:
                if (c == 0x07) state = NORMAL;
                break;
            default:
                state = NORMAL;
        }
    }

    private void normal(char c) {
        if (c == 0x1b) {
            state = ESC;
        } else if (c == '\n') {
            commit();
        } else if (c == '\r') {
            line.clear();
        } else if (c == '\b') {
            if (line.length() > 0) line.delete(line.length() - 1, line.length());
        } else if (c == '\t') {
            for (int i = 0; i < 4; i++) append(' ');
        } else if (c >= 0x20 && c != 0x7f) {
            append(c);
        }
    }

    private void append(char c) {
        int at = line.length();
        line.append(c);
        if (bold) {
            line.setSpan(new StyleSpan(Typeface.BOLD), at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (colour != -1) {
            line.setSpan(new ForegroundColorSpan(colour), at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (line.length() > MAX_LINE) {
            line.delete(0, line.length() - MAX_LINE);
        }
    }

    private void commit() {
        int end = line.length();
        while (end > 0 && line.charAt(end - 1) == ' ') end--;
        CharSequence out = end == line.length() ? line : line.subSequence(0, end);
        sink.onLine(out);
        line.clear();
    }

    private void apply(String raw, char finalByte) {
        if (finalByte == 'm') {
            sgr(raw);
        } else if (finalByte == 'K') {
            line.clear();
        } else if (finalByte == 'n' && raw.equals("6")) {
            sink.onReply("\u001b[1;1R".getBytes(StandardCharsets.UTF_8));
        }
    }

    private void sgr(String raw) {
        String[] parts = raw.isEmpty() ? new String[]{"0"} : raw.split(";");
        for (int i = 0; i < parts.length; i++) {
            int code;
            try {
                code = parts[i].isEmpty() ? 0 : Integer.parseInt(parts[i]);
            } catch (NumberFormatException e) {
                continue;
            }
            if (code == 0) {
                bold = false;
                colour = -1;
            } else if (code == 1) {
                bold = true;
            } else if (code == 22) {
                bold = false;
            } else if (code == 39) {
                colour = -1;
            } else if (code >= 30 && code <= 37) {
                colour = basic(code - 30);
            } else if (code >= 90 && code <= 97) {
                colour = basic(code - 90);
            } else if (code == 38 && i + 2 < parts.length && parts[i + 1].equals("5")) {
                colour = xterm256(parts[i + 2]);
                i += 2;
            } else if (code == 38 && i + 4 < parts.length && parts[i + 1].equals("2")) {
                try {
                    colour = Color.rgb(Integer.parseInt(parts[i + 2]), Integer.parseInt(parts[i + 3]), Integer.parseInt(parts[i + 4]));
                } catch (NumberFormatException ignored) {
                    colour = -1;
                }
                i += 4;
            }
        }
    }

    private static int basic(int index) {
        switch (index) {
            case 0: return 0xff8b8b8b;
            case 1: return 0xffe06c6c;
            case 2: return 0xff7fd07f;
            case 3: return 0xffd7c56a;
            case 4: return 0xff7aa6e8;
            case 5: return 0xffc98fd6;
            case 6: return 0xff6fc7c7;
            default: return 0xffe8e8e8;
        }
    }

    private static int xterm256(String value) {
        try {
            int index = Integer.parseInt(value);
            if (index >= 16 && index <= 231) {
                int n = index - 16;
                return Color.rgb(step(n / 36), step((n % 36) / 6), step(n % 6));
            }
            if (index >= 232 && index <= 255) {
                int grey = 8 + (index - 232) * 10;
                return Color.rgb(grey, grey, grey);
            }
            return basic(index % 8);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static int step(int v) {
        return v == 0 ? 0 : 55 + v * 40;
    }
}
