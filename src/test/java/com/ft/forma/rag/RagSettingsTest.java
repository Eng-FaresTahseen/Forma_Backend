package com.ft.forma.rag;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RagSettingsTest {

    @Test
    void defaultsAreDisabledGeminiEmbedding001At768() {
        RagSettings s = RagSettings.fromRaw("false", "gemini-embedding-001", "768");
        assertFalse(s.enabled());
        assertEquals("gemini-embedding-001", s.embeddingModel());
        assertEquals(768, s.embeddingDimensions());
        assertEquals(768, RagSettings.SCHEMA_EMBEDDING_DIMENSIONS);
    }

    @Test
    void missingOrBlankValuesFallBackToSafeDefaults() {
        for (String blank : new String[]{null, "", "   "}) {
            RagSettings s = RagSettings.fromRaw(blank, blank, blank);
            assertFalse(s.enabled());
            assertEquals("gemini-embedding-001", s.embeddingModel());
            assertEquals(768, s.embeddingDimensions());
        }
    }

    @Test
    void onlyTheWordTrueEnablesRag() {
        assertTrue(RagSettings.fromRaw("true", null, null).enabled());
        assertTrue(RagSettings.fromRaw(" TRUE ", null, null).enabled());
        for (String no : new String[]{"false", "yes", "1", "on", "enabled", "tru", ""}) {
            assertFalse(RagSettings.fromRaw(no, null, null).enabled(), no);
        }
    }

    @Test
    void aBadDimensionNeverBreaksStartupWhileDisabled() {
        assertDoesNotThrow(() -> RagSettings.fromRaw("false", "m", "1536"));
        assertEquals(1536, RagSettings.fromRaw("false", "m", "1536").embeddingDimensions());
        assertEquals(768, RagSettings.fromRaw("false", "m", "not-a-number").embeddingDimensions());
    }

    @Test
    void enabledRagRequiresTheDimensionTheDatabaseColumnHas() {
        assertEquals(768, RagSettings.fromRaw("true", "gemini-embedding-001", "768").embeddingDimensions());
        assertThrows(IllegalStateException.class, () -> RagSettings.fromRaw("true", null, "1536"));
        assertThrows(IllegalStateException.class, () -> RagSettings.fromRaw("true", null, "0"));
        assertThrows(IllegalStateException.class, () -> RagSettings.fromRaw("true", null, "abc"));
    }
}
