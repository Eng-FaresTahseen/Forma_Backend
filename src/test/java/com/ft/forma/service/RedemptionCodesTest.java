package com.ft.forma.service;

import com.ft.forma.dto.RedemptionCodeDtos.CodeView;
import com.ft.forma.dto.RedemptionCodeDtos.CreatedCodeView;
import com.ft.forma.dto.RedemptionCodeDtos.RedeemResponse;
import com.ft.forma.entity.subscription.RedemptionCode;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Pure helper rules: generation, normalisation, hashing, and "the hash / raw code never leaves through a view". */
class RedemptionCodesTest {

    private final SecureRandom random = new SecureRandom();

    @Test
    void generatedCodesAre16AlphabetCharactersAndFormatAsFiveGroups() {
        for (int i = 0; i < 200; i++) {
            String c = RedemptionCodes.generate(random);
            assertEquals(16, c.length());
            for (char ch : c.toCharArray()) assertTrue(RedemptionCodes.ALPHABET.indexOf(ch) >= 0, "unexpected char " + ch);
            assertTrue(RedemptionCodes.format(c).matches("FORMA(-[0-9A-HJKMNP-TV-Z]{4}){4}"));
        }
    }

    @Test
    void generatedCodesDoNotRepeat() {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 2000; i++) assertTrue(seen.add(RedemptionCodes.generate(random)));
    }

    @Test
    void normaliseAcceptsEveryDocumentedWayOfTypingTheSameCode() {
        String canonical = "ABCD2345EFGH6789";
        String formatted = RedemptionCodes.format(canonical);
        assertEquals(canonical, RedemptionCodes.normalize(formatted));
        assertEquals(canonical, RedemptionCodes.normalize(formatted.toLowerCase(Locale.ROOT)));
        assertEquals(canonical, RedemptionCodes.normalize("  " + formatted + "\n"));
        assertEquals(canonical, RedemptionCodes.normalize(canonical));
        assertEquals(canonical, RedemptionCodes.normalize("ABCD 2345 EFGH 6789"));
        assertEquals(canonical, RedemptionCodes.normalize("forma abcd-2345-efgh-6789"));
    }

    @Test
    void lookAlikesAreMappedTheCrockfordWay() {
        assertEquals("0000111111111111", RedemptionCodes.normalize("OOOO-IIII-LLLL-1111"));
    }

    @Test
    void malformedInputIsNull() {
        assertNull(RedemptionCodes.normalize(null));
        assertNull(RedemptionCodes.normalize(""));
        assertNull(RedemptionCodes.normalize("   "));
        assertNull(RedemptionCodes.normalize("FORMA-ABCD-2345"));                       // too short
        assertNull(RedemptionCodes.normalize("FORMA-ABCD-2345-EFGH-6789-AAAA"));         // too long
        assertNull(RedemptionCodes.normalize("ABCD-2345-EFGH-678U"));                    // U is not in the alphabet
        assertNull(RedemptionCodes.normalize("ABCD-2345-EFGH-678!"));
        assertNull(RedemptionCodes.normalize("ABCD_2345_EFGH_6789"));                    // underscore is not a separator
        assertNull(RedemptionCodes.normalize("x".repeat(500)));
    }

    @Test
    void hashIs64LowerCaseHexAndStableAndDifferentPerCode() {
        String a = RedemptionCodes.hash("ABCD2345EFGH6789");
        assertEquals(64, a.length());
        assertTrue(a.matches("[0-9a-f]{64}"));
        assertEquals(a, RedemptionCodes.hash("ABCD2345EFGH6789"));
        assertNotEquals(a, RedemptionCodes.hash("ABCD2345EFGH6788"));
        assertFalse(a.contains("ABCD"));
    }

    @Test
    void noViewExposesTheHashAndOnlyTheCreateResponseCarriesTheRawCode() throws Exception {
        for (Class<?> view : new Class<?>[]{CodeView.class, RedeemResponse.class}) {
            for (RecordComponent rc : view.getRecordComponents()) {
                String n = rc.getName().toLowerCase(Locale.ROOT);
                assertFalse(n.contains("hash"), view.getSimpleName() + " exposes " + n);
                assertNotEquals("code", n, view.getSimpleName() + " exposes the raw code");
            }
        }
        boolean createHasCode = false;
        for (RecordComponent rc : CreatedCodeView.class.getRecordComponents()) {
            if (rc.getName().equals("code")) createHasCode = true;
            assertFalse(rc.getName().toLowerCase(Locale.ROOT).contains("hash"));
        }
        assertTrue(createHasCode);
        // The entity has no accessor for the hash at all.
        for (Method m : RedemptionCode.class.getDeclaredMethods()) {
            assertFalse(m.getName().toLowerCase(Locale.ROOT).contains("hash"), "entity accessor " + m.getName());
        }
    }
}
