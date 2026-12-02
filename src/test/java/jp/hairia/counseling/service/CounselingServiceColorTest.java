package jp.hairia.counseling.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CounselingServiceColorTest {
    @Test
    void acceptsHexColorsAndUsesNearestKnownColorLevel() {
        assertTrue(CounselingService.isSupportedColor("#80594e"));
        assertFalse(CounselingService.isSupportedColor("#abc"));
        assertEquals(0.0, CounselingService.colorLevel("#80594E"));
        assertEquals(3.5, CounselingService.colorLevel("#85858E"));
    }
}
