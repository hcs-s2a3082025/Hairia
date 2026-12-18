package jp.hairia.counseling.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class HairAnalysisSupportTest {

    // --- parse & treatmentName ---

    @Test
    void parse_validValuesAndAllTreatmentMappingsAndLimits() {
        List<Map<String, Object>> items = List.of(
                Map.of("type", "CUT", "date", "2026-01-10", "count", 2),
                Map.of("type", "COLOR", "date", "2026-02-11", "count", 0), // 1 にクランプ
                Map.of("type", "BLEACH", "date", "2026-03-12", "count", 150), // 100 にクランプ
                Map.of("type", "PERM", "date", "", "count", 3),
                Map.of("type", "STRAIGHTENING", "date", "invalid-date", "count", "not-num"),
                Map.of("type", "TREATMENT", "date", "2026-05-01", "count", 1),
                Map.of("type", "OTHER", "date", "2026-06-01", "count", 1),
                Map.of("type", "縮毛矯正", "date", "2026-07-01", "count", 1), // TREATMENTS に含まれるデフォルト
                Map.of("type", "UNKNOWN_CODE", "date", "2026-08-01", "count", 1) // 「その他」へフォールバック
        );

        Map<String, Object> b = new HashMap<>();
        b.put("photoText", "写".repeat(2100));
        b.put("th", "太い");
        b.put("cu", "強いくせ");
        b.put("dm", 4);
        b.put("history", items);

        HairInput in = HairAnalysisSupport.parse(b);

        assertEquals(2000, in.photoText().length());
        assertEquals("太い", in.thickness());
        assertEquals("強いくせ", in.curl());
        assertEquals(4, in.damage());
        assertEquals(9, in.history().size());

        assertEquals("カット", in.history().get(0).type());
        assertEquals(LocalDate.of(2026, 1, 10), in.history().get(0).date());
        assertEquals(2, in.history().get(0).count());

        assertEquals("カラー", in.history().get(1).type());
        assertEquals(1, in.history().get(1).count());

        assertEquals("ブリーチ", in.history().get(2).type());
        assertEquals(100, in.history().get(2).count());

        assertEquals("パーマ", in.history().get(3).type());
        assertNull(in.history().get(3).date());

        assertEquals("縮毛矯正", in.history().get(4).type());
        assertNull(in.history().get(4).date());
        assertEquals(1, in.history().get(4).count());

        assertEquals("トリートメント", in.history().get(5).type());
        assertEquals("その他", in.history().get(6).type());
        assertEquals("縮毛矯正", in.history().get(7).type());
        assertEquals("その他", in.history().get(8).type());
    }

    @Test
    void parse_fallbackDefaultsAndMax20HistoryEntries() {
        List<Object> twentyFive = IntStream.range(0, 25)
                .mapToObj(i -> i == 0 ? "not-a-map" : Map.<String, Object>of("type", "CUT", "count", 1))
                .toList();

        Map<String, Object> b = new HashMap<>();
        b.put("photoText", "");
        b.put("th", "未定義の太さ");
        b.put("cu", "未定義のくせ");
        b.put("dm", 3);
        b.put("history", twentyFive);

        HairInput in = HairAnalysisSupport.parse(b);
        assertEquals("普通", in.thickness());
        assertEquals("直毛", in.curl());
        assertEquals(20, in.history().size());
    }

    // --- prompt & historyText ---

    @Test
    void promptAndHistoryText_emptyAndPopulatedHistory() {
        LocalDate today = LocalDate.of(2026, 12, 15);

        HairInput emptyIn = HairAnalysisSupport.parse(Map.of("photoText", "   ", "th", "普通", "cu", "直毛", "dm", 2));
        assertEquals("（履歴なし）", HairAnalysisSupport.historyText(emptyIn));
        String pEmpty = HairAnalysisSupport.prompt(emptyIn, today);
        assertTrue(pEmpty.contains("【写真の分析結果（美容師が確認・編集済み）】\n（未入力）"));
        assertTrue(pEmpty.contains("（履歴なし）"));

        HairInput populated = HairAnalysisSupport.parse(Map.of(
                "photoText", "毛先やや乾燥",
                "th", "細い",
                "cu", "軽いくせ",
                "dm", 3,
                "history", List.of(
                        Map.of("type", "COLOR", "date", "2026-10-01", "count", 1),
                        Map.of("type", "PERM", "count", 2)
                )
        ));
        String hText = HairAnalysisSupport.historyText(populated);
        assertTrue(hText.contains("- カラー\u30002026-10-01\u30001回"));
        assertTrue(hText.contains("- パーマ\u3000日付不明\u30002回"));

        String pPopulated = HairAnalysisSupport.prompt(populated, today);
        assertTrue(pPopulated.contains("毛先やや乾燥"));
        assertTrue(pPopulated.contains("【髪の太さ】細い"));
    }

    // --- merge ---

    @Test
    void merge_fullValidAiPayload_clampsValuesAndTruncatesLists() {
        LocalDate today = LocalDate.of(2026, 12, 15);
        HairInput in = HairAnalysisSupport.parse(Map.of("photoText", "観察", "th", "普通", "cu", "直毛", "dm", 2));

        List<Map<String, Object>> manyColors = IntStream.range(0, 10)
                .mapToObj(i -> {
                    Map<String, Object> c = new HashMap<>();
                    c.put("name", "カラー" + i + "_" + "あ".repeat(50));
                    c.put("level", i % 2 == 0 ? "easy" : "conditional");
                    c.put("needsBleach", i % 2 == 1);
                    c.put("reason", "理由" + i);
                    return c;
                })
                .toList();

        List<? extends Map<String, ?>> manyRoadmap = IntStream.range(0, 8)
                .mapToObj(i -> Map.of(
                        "w", "第" + i + "週",
                        "t", "工程" + i,
                        "e", "変化" + i,
                        "n", "注意" + i
                ))
                .toList();

        Map<String, Object> ai = new HashMap<>();
        ai.put("rank", "A");
        ai.put("score", 150); // 100 にクランプ
        ai.put("summary", "要" + "約".repeat(2600));
        ai.put("explanation", "説" + "明".repeat(2600));
        ai.put("bleach", Map.of("maxTimes", 10, "intervalWeeks", 20, "note", "ブリーチ注記"));
        ai.put("colors", manyColors);
        ai.put("care", List.of("ケア1", "", "ケア2", "ケア3", "ケア4", "ケア5", "ケア6", "ケア7", "ケア8", "ケア9"));
        ai.put("cautions", List.of("注意1"));
        ai.put("uncertainty", List.of("不確実1"));
        ai.put("roadmap", manyRoadmap);

        Map<String, Object> out = HairAnalysisSupport.merge(ai, in, "claude-sonnet-5-5", today);

        assertEquals("A", out.get("rank"));
        assertEquals(RuleBasedHairAnalyzer.LABEL[0], out.get("rankLabel"));
        assertEquals(100, out.get("score"));
        assertEquals(2500, ((String) out.get("summary")).length());
        assertEquals(2500, ((String) out.get("explanation")).length());
        assertEquals("ai", out.get("source"));
        assertEquals("claude-sonnet-5-5", out.get("model"));

        @SuppressWarnings("unchecked")
        Map<String, Object> bleach = (Map<String, Object>) out.get("bleach");
        assertEquals(4, bleach.get("maxTimes"));
        assertEquals(12, bleach.get("intervalWeeks"));
        assertEquals("ブリーチ注記", bleach.get("note"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> mergedColors = (List<Map<String, Object>>) out.get("colors");
        assertEquals(8, mergedColors.size());
        assertEquals(40, mergedColors.get(0).get("name").toString().length());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> mergedRoadmap = (List<Map<String, Object>>) out.get("roadmap");
        assertEquals(6, mergedRoadmap.size());
        @SuppressWarnings("unchecked")
        List<String> mergedCare = (List<String>) out.get("care");
        assertEquals(8, mergedCare.size());
    }

    @Test
    void merge_invalidOrEmptyAiFields_keepsRuleBasedFallbackAndMinimums() {
        LocalDate today = LocalDate.of(2026, 12, 15);
        HairInput in = HairAnalysisSupport.parse(Map.of("photoText", "", "th", "普通", "cu", "直毛", "dm", 3));
        Map<String, Object> baseline = RuleBasedHairAnalyzer.analyze(in, today);

        Map<String, Object> bleachInvalid = new HashMap<>();
        bleachInvalid.put("maxTimes", -3);
        bleachInvalid.put("intervalWeeks", -1);
        bleachInvalid.put("note", "   ");

        Map<String, Object> ai = new HashMap<>();
        ai.put("rank", "INVALID");
        ai.put("score", -20);
        ai.put("summary", "  ");
        ai.put("bleach", bleachInvalid);
        ai.put("colors", List.of(
                "not-a-map",
                Map.of("name", "", "level", "easy"),
                Map.of("name", "色名", "level", "invalid-level")
        ));
        ai.put("roadmap", List.of(
                "not-a-map",
                Map.of("w", "空", "t", "", "e", "", "n", ""),
                Map.of("w", "1週目", "t", "1件だけだと採用されない", "e", "", "n", "")
        ));

        Map<String, Object> out = HairAnalysisSupport.merge(ai, in, "claude-test", today);

        assertEquals(baseline.get("rank"), out.get("rank"));
        assertEquals(baseline.get("rankLabel"), out.get("rankLabel"));
        assertEquals(0, out.get("score"));
        assertEquals(baseline.get("summary"), out.get("summary"));

        @SuppressWarnings("unchecked")
        Map<String, Object> bleach = (Map<String, Object>) out.get("bleach");
        assertEquals(0, bleach.get("maxTimes"));
        assertEquals(0, bleach.get("intervalWeeks"));

        assertEquals(baseline.get("colors"), out.get("colors"));
        assertEquals(baseline.get("roadmap"), out.get("roadmap"));
    }

    @Test
    void merge_nonNumericOptionalValuesAndNonListRoadmapKeepFallbacks() {
        LocalDate today = LocalDate.of(2026, 12, 15);
        HairInput in = HairAnalysisSupport.parse(Map.of("photoText", "", "th", "普通", "cu", "直毛", "dm", 3));
        Map<String, Object> baseline = RuleBasedHairAnalyzer.analyze(in, today);
        Map<String, Object> ai = new HashMap<>();
        ai.put("rank", 123);
        ai.put("bleach", Map.of("maxTimes", "unknown", "intervalWeeks", "unknown"));
        ai.put("roadmap", "not-a-list");

        Map<String, Object> out = HairAnalysisSupport.merge(ai, in, "claude-test", today);

        assertEquals(baseline.get("rank"), out.get("rank"));
        assertEquals(baseline.get("bleach"), out.get("bleach"));
        assertEquals(baseline.get("roadmap"), out.get("roadmap"));
    }
}