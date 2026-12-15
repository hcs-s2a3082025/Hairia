package jp.hairia.counseling.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HairInputTest {

    @Test
    void recordAndNestedTreatmentAccessorsEqualsHashCodeAndToString() {
        LocalDate date = LocalDate.of(2026, 10, 1);
        HairInput.Treatment t1 = new HairInput.Treatment("カラー", date, 2);
        HairInput.Treatment t2 = new HairInput.Treatment("カラー", date, 2);
        HairInput.Treatment t3 = new HairInput.Treatment("ブリーチ", null, 1);

        assertEquals("カラー", t1.type());
        assertEquals(date, t1.date());
        assertEquals(2, t1.count());
        assertEquals(t1, t2);
        assertEquals(t1.hashCode(), t2.hashCode());
        assertNotEquals(t1, t3);
        assertTrue(t1.toString().contains("Treatment"));

        HairInput h1 = new HairInput("観察メモ", "普通", "直毛", 2, List.of(t1));
        HairInput h2 = new HairInput("観察メモ", "普通", "直毛", 2, List.of(t2));
        HairInput h3 = new HairInput("", "細い", "軽いくせ", 4, List.of(t3));

        assertEquals("観察メモ", h1.photoText());
        assertEquals("普通", h1.thickness());
        assertEquals("直毛", h1.curl());
        assertEquals(2, h1.damage());
        assertEquals(List.of(t1), h1.history());

        assertEquals(h1, h2);
        assertEquals(h1.hashCode(), h2.hashCode());
        assertNotEquals(h1, h3);
        assertTrue(h1.toString().contains("HairInput"));
    }
}