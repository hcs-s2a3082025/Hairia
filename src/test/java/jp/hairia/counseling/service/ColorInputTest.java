package jp.hairia.counseling.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ColorInputTest {

    @Test
    void recordAccessorsEqualsHashCodeAndToString() {
        HairInput hair = null;
        ColorInput a = new ColorInput(
                "ミルクティーベージュ",
                "#c8a988",
                "ミディアム",
                "ツヤ感",
                "黒髪",
                hair,
                "B",
                2
        );
        ColorInput b = new ColorInput(
                "ミルクティーベージュ",
                "#c8a988",
                "ミディアム",
                "ツヤ感",
                "黒髪",
                hair,
                "B",
                2
        );
        ColorInput c = new ColorInput(
                "アッシュ",
                null,
                "",
                "",
                "不明",
                hair,
                null,
                null
        );

        assertEquals("ミルクティーベージュ", a.name());
        assertEquals("#c8a988", a.hex());
        assertEquals("ミディアム", a.style());
        assertEquals("ツヤ感", a.goal());
        assertEquals("黒髪", a.current());
        assertEquals(hair, a.hair());
        assertEquals("B", a.hairRank());
        assertEquals(2, a.hairBleachMax());

        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertNotEquals(a, c);
        assertTrue(a.toString().contains("ColorInput"));
    }
}