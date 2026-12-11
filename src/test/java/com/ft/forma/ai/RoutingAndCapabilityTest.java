package com.ft.forma.ai;

import com.ft.forma.entity.identity.UserPlan;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RoutingAndCapabilityTest {

    @Test
    void parsesProviderAndModelAtTheFirstColon() {
        List<ModelSpec> l = RoutingTable.parse(
                "openrouter:meta-llama/llama-3.3-70b-instruct:free , GROQ:llama-3.1-8b-instant",
                TestSupport.detector(), false);
        assertEquals(2, l.size());
        assertEquals(AiProviderType.OPENROUTER, l.get(0).provider());
        assertEquals("meta-llama/llama-3.3-70b-instruct:free", l.get(0).model());
        assertEquals(AiProviderType.GROQ, l.get(1).provider());
    }

    @Test
    void ignoresTyposAndDuplicates() {
        List<ModelSpec> l = RoutingTable.parse(
                "nope:x, groq, groq:, :m, groq:a, groq:a", TestSupport.detector(), false);
        assertEquals(1, l.size());
        assertEquals("groq:a", l.get(0).id());
    }

    @Test
    void emptyOrNullChainsAreEmpty() {
        assertTrue(RoutingTable.parse(null, TestSupport.detector(), false).isEmpty());
        assertTrue(RoutingTable.parse("  ", TestSupport.detector(), false).isEmpty());
    }

    @Test
    void explicitVisionChainDropsModelsThatCannotSee() {
        RoutingTable t = new RoutingTable("groq:llama-3.1-8b-instant", "groq:llama-3.1-8b-instant",
                "groq:llama-3.1-8b-instant,gemini:gemini-3.5-flash", "", TestSupport.detector());
        List<ModelSpec> v = t.chain(UserPlan.FREE, AiCapability.VISION);
        assertEquals(1, v.size());
        assertEquals("gemini-3.5-flash", v.get(0).model());
    }

    @Test
    void visionIsDerivedFromTheTextChainWhenNotConfigured() {
        RoutingTable t = new RoutingTable("", "gemini:gemini-3.5-flash,groq:llama-3.3-70b-versatile",
                "", "", TestSupport.detector());
        assertTrue(t.chain(UserPlan.FREE, AiCapability.VISION).isEmpty());
        assertEquals(1, t.chain(UserPlan.PREMIUM, AiCapability.VISION).size());
    }

    @Test
    void capabilityDetectionHeuristics() {
        CapabilityDetector d = TestSupport.detector();
        assertTrue(d.supportsVision(AiProviderType.GEMINI, "gemini-3.5-flash"));
        assertFalse(d.supportsVision(AiProviderType.GEMINI, "gemini-embedding-001"));
        assertFalse(d.supportsVision(AiProviderType.GROQ, "llama-3.3-70b-versatile"));
        assertTrue(d.supportsVision(AiProviderType.GROQ, "meta-llama/llama-4-scout-17b-16e-instruct"));
        assertFalse(d.supportsVision(AiProviderType.GROQ, "whisper-large-v3"));
        assertTrue(d.supportsVision(AiProviderType.OPENROUTER, "qwen/qwen2.5-vl-72b-instruct:free"));
        assertFalse(d.supportsVision(AiProviderType.OPENROUTER, "meta-llama/llama-3.3-70b-instruct:free"));
    }

    @Test
    void anExplicitOverrideWins() {
        CapabilityDetector d = new CapabilityDetector(Set.of("groq:my-custom-model"));
        assertTrue(d.supportsVision(AiProviderType.GROQ, "my-custom-model"));
    }

    @Test
    void textModelsAlsoRecordVisionWhenTheyCanSee() {
        List<ModelSpec> l = RoutingTable.parse("gemini:gemini-3.5-flash,groq:llama-3.1-8b-instant",
                TestSupport.detector(), false);
        assertTrue(l.get(0).supports(AiCapability.VISION));
        assertTrue(l.get(0).supports(AiCapability.TEXT));
        assertFalse(l.get(1).supports(AiCapability.VISION));
    }
}
