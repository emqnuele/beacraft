package com.example.beacraft.utils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * What the game just told her in words: the line above the hotbar ("You can
 * sleep only at night", "You may not rest now; there are monsters nearby") and
 * the system lines in chat.
 *
 * <p>A click on a bed by day used to answer "nothing about it changed", twelve
 * times in a row, while the game was saying why on her screen. A skill that
 * acts now reads what was said since it acted and passes it on.
 */
public final class GameNotices {

    // a few seconds of lines are all a skill ever asks about
    private static final int KEEP = 16;
    private static final int MAX_CHARS = 160;

    private record Notice(long at, String text) {
    }

    private static final Deque<Notice> HEARD = new ArrayDeque<>();

    private GameNotices() {
    }

    /** A line the game showed: called from the chat events, on the client thread. */
    public static synchronized void heard(String text) {
        heard(text, System.currentTimeMillis());
    }

    static synchronized void heard(String text, long at) {
        if (text == null) {
            return;
        }
        String line = String.join(" ", text.strip().split("\\s+"));
        if (line.isEmpty()) {
            return;
        }
        if (line.length() > MAX_CHARS) {
            line = line.substring(0, MAX_CHARS - 1) + "…";
        }
        HEARD.addLast(new Notice(at, line));
        while (HEARD.size() > KEEP) {
            HEARD.removeFirst();
        }
    }

    /** Each different line shown since {@code at} (epoch ms), oldest first, at most {@code max}. */
    public static synchronized List<String> since(long at, int max) {
        List<String> out = new ArrayList<>();
        for (Notice n : HEARD) {
            if (n.at() >= at && !out.contains(n.text())) {
                out.add(n.text());
            }
        }
        return out.size() > max ? out.subList(out.size() - max, out.size()) : out;
    }

    /** ` The game says: "a" "b".`, or nothing when it said nothing. */
    public static String said(List<String> lines) {
        if (lines.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(" The game says:");
        for (String line : lines) {
            sb.append(" \"").append(line).append('"');
        }
        return sb.append('.').toString();
    }

    static synchronized void clear() {
        HEARD.clear();
    }
}
