package com.ft.forma.rag;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** Resolves the real application.properties placeholders against an environment with no OS variables. */
class RagConfigurationTest {

    private static MockEnvironment env(String... keyValues) throws IOException {
        MockEnvironment env = new MockEnvironment();
        for (int i = 0; i < keyValues.length; i += 2) {
            env.setProperty(keyValues[i], keyValues[i + 1]);
        }
        env.getPropertySources().addLast(
                new ResourcePropertySource(new FileSystemResource("src/main/resources/application.properties")));
        return env;
    }

    private static RagSettings settings(MockEnvironment e) {
        return RagSettings.fromRaw(e.getProperty("rag.enabled"), e.getProperty("rag.embedding-model"),
                e.getProperty("rag.embedding-dimensions"));
    }

    @Test
    void shippedDefaultsKeepRagDisabled() throws IOException {
        RagSettings s = settings(env());
        assertFalse(s.enabled());
        assertEquals("gemini-embedding-001", s.embeddingModel());
        assertEquals(768, s.embeddingDimensions());
    }

    @Test
    void environmentVariablesOverrideTheDefaults() throws IOException {
        RagSettings s = settings(env("RAG_ENABLED", "true", "RAG_EMBEDDING_MODEL", "other-model"));
        assertTrue(s.enabled());
        assertEquals("other-model", s.embeddingModel());
    }

    @Test
    void existingGeminiConfigurationIsUntouched() throws IOException {
        MockEnvironment e = env();
        assertEquals("gemini-3.5-flash-lite", e.getProperty("coach.model"));
        assertEquals("", e.getProperty("coach.api-keys"));
        assertNull(e.getProperty("rag.api-key"), "RAG must reuse GEMINI_API, not add a key");
    }

    @Test
    void envExampleDocumentsTheSafeDefaults() throws IOException {
        String example = Files.readString(Path.of(".env.example"));
        assertTrue(example.contains("RAG_ENABLED=false"));
        assertTrue(example.contains("RAG_EMBEDDING_MODEL=gemini-embedding-001"));
        assertTrue(example.contains("RAG_EMBEDDING_DIMENSIONS=768"));
    }
}
