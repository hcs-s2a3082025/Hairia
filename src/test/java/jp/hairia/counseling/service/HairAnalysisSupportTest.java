package jp.hairia.counseling.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class HairAnalysisSupportTest {
    @Test
    void parsesColorAnalysisInput() {
        Map<String, Object> input = Map.of(
                "name", "ミルクティー",
                "hex", "#C9AD98",
                "style", "ボブ",
                "goal", "ツヤを出したい",
                "current", "暗めの茶",
                "th", "普通",
                "cu", "直毛",
                "dm", 3,
                "hairRank", "C",
                "hairBleachMax", 1);

        ColorInput parsed = ColorAnalysisSupport.parse(input);

        assertEquals("ミルクティー", parsed.name());
        assertEquals("#c9ad98", parsed.hex());
        assertEquals("暗めの茶", parsed.current());
        assertEquals("C", parsed.hairRank());
        assertEquals(1, parsed.hairBleachMax());
        assertNotNull(parsed.hair());
    }

    @Test
    void parsesTreatmentHistoryTypesFromDatabase() {
        Map<String, Object> input = Map.of(
                "history", List.of(
                        Map.of("type", "BLEACH", "date", "2026-11-20", "count", 25),
                        Map.of("type", "STRAIGHTENING", "date", "2026-10-10", "count", 1),
                        Map.of("type", "CUT", "date", "2026-12-01", "count", 3)));

        List<HairInput.Treatment> history = HairAnalysisSupport.parse(input).history();

        assertEquals(List.of("ブリーチ", "縮毛矯正", "カット"), history.stream().map(HairInput.Treatment::type).toList());
        assertEquals(LocalDate.parse("2026-11-20"), history.get(0).date());
        assertEquals(25, history.get(0).count());
    }
}
