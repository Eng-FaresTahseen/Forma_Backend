package com.ft.forma.ai;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns "the last few messages the phone sent + the new message" into a conversation every
 * vendor accepts: trimmed to the plan's size, starting with the user, roles alternating.
 * (Same rules the Gemini-only coach used.)
 */
public final class Conversation {

    private Conversation() {}

    public static List<AiMessage> normalize(List<AiMessage> history, String message, int maxTurns) {
        List<AiMessage> out = new ArrayList<>();

        if (history != null && !history.isEmpty()) {
            List<AiMessage> recent = history.size() > maxTurns
                    ? history.subList(history.size() - maxTurns, history.size())
                    : history;
            for (AiMessage t : recent) {
                if (t == null || t.text().isBlank()) continue;
                if (out.isEmpty() && t.role() == AiMessage.Role.ASSISTANT) continue;
                append(out, t.role(), t.text().trim());
            }
        }
        append(out, AiMessage.Role.USER, message == null ? "" : message.trim());
        return out;
    }

    private static void append(List<AiMessage> out, AiMessage.Role role, String text) {
        if (!out.isEmpty() && out.get(out.size() - 1).role() == role) {
            AiMessage last = out.remove(out.size() - 1);
            out.add(new AiMessage(role, last.text() + "\n" + text));
        } else {
            out.add(new AiMessage(role, text));
        }
    }
}
