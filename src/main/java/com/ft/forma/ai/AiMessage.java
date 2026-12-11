package com.ft.forma.ai;

/** One turn of a conversation, independent of any vendor's wire format. */
public record AiMessage(Role role, String text) {

    public enum Role { USER, ASSISTANT }

    public AiMessage {
        if (role == null) throw new IllegalArgumentException("role");
        text = text == null ? "" : text;
    }

    public static AiMessage user(String text) { return new AiMessage(Role.USER, text); }

    public static AiMessage assistant(String text) { return new AiMessage(Role.ASSISTANT, text); }
}
