package com.ft.forma.ai.provider;

import com.ft.forma.ai.*;
import com.ft.forma.service.GeminiKeyPool;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Image payload serialisation per adapter, with a scripted HttpTransport. */
class VisionAdaptersTest {

    static final class FakeTransport implements HttpTransport {
        final LinkedList<Result> queue = new LinkedList<>();
        final List<String> bodies = new ArrayList<>();
        FakeTransport reply(int status, String body) { queue.add(new Result(status, body, Map.of())); return this; }
        @Override public Result post(String url, Map<String, String> h, String body, Duration t) throws IOException {
            bodies.add(body);
            return queue.poll();
        }
    }

    private static final byte[] BYTES = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 9, 8, 7};
    private static final String B64 = Base64.getEncoder().encodeToString(BYTES);
    private static final AiRequest REQ = AiRequest.withImages("SYS",
            List.of(AiMessage.user("earlier"), AiMessage.assistant("ok"), AiMessage.user("analyse this")),
            300, "", List.of(new ImageInput(BYTES, "image/jpeg")));

    private static final String OPENAI_OK = "{\"choices\":[{\"message\":{\"content\":\"fine\"},\"finish_reason\":\"stop\"}],\"usage\":{}}";
    private static final String GEMINI_OK = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"fine\"}]}}],\"usageMetadata\":{}}";

    @Test
    void groqSendsImageUrlDataUrlOnTheLastUserMessageOnly() {
        FakeTransport t = new FakeTransport().reply(200, OPENAI_OK);
        new GroqProvider(t, "k", "https://g.test/v1", Duration.ofSeconds(5)).generate(REQ, "vision-model");
        String body = t.bodies.get(0);
        assertTrue(body.contains("\"type\":\"image_url\""));
        assertTrue(body.contains("data:image/jpeg;base64," + B64));
        assertEquals(1, body.split("\"type\":\"image_url\"", -1).length - 1);
        // text part of the image message is kept (image is never sent without the prompt)
        assertTrue(body.contains("\"type\":\"text\",\"text\":\"analyse this\""));
        // earlier turns stay plain strings
        assertTrue(body.contains("\"content\":\"earlier\""));
    }

    @Test
    void openRouterUsesTheSameFormat() {
        FakeTransport t = new FakeTransport().reply(200, OPENAI_OK);
        new OpenRouterProvider(t, "k", "https://o.test/api/v1", Duration.ofSeconds(5), "", "Forma")
                .generate(REQ, "some/vision-model");
        assertTrue(t.bodies.get(0).contains("data:image/jpeg;base64," + B64));
    }

    @Test
    void geminiUsesInlineDataBeforeTheText() {
        FakeTransport t = new FakeTransport().reply(200, GEMINI_OK);
        new GeminiProvider(t, new GeminiKeyPool("key1", 60, 600), "https://gem.test/v1beta/models", Duration.ofSeconds(5))
                .generate(REQ, "gemini-x");
        String body = t.bodies.get(0);
        assertTrue(body.contains("\"inline_data\":{\"mime_type\":\"image/jpeg\",\"data\":\"" + B64 + "\"}"));
        assertTrue(body.indexOf("inline_data") < body.indexOf("analyse this"));
        assertEquals(1, body.split("inline_data", -1).length - 1);
    }

    @Test
    void textOnlyRequestsAreSerialisedExactlyAsBefore() {
        FakeTransport t = new FakeTransport().reply(200, OPENAI_OK);
        AiRequest text = new AiRequest("SYS", List.of(AiMessage.user("hi")), 50, "", AiCapability.TEXT);
        new GroqProvider(t, "k", "https://g.test/v1", Duration.ofSeconds(5)).generate(text, "m");
        assertTrue(t.bodies.get(0).contains("\"content\":\"hi\""));
        assertFalse(t.bodies.get(0).contains("image_url"));
    }
}
