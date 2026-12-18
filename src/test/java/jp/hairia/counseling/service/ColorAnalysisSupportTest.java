package jp.hairia.counseling.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class ColorAnalysisSupportTest {

    /**
     * HairAnalysisSupport.parse(b) に合わせたベースマップ。
     * 実際の HairAnalysisSupport のキー名と異なる場合は適宜調整してください。
     */
    private Map<String, Object> baseBody() {
        Map<String, Object> hair = new HashMap<>();
        hair.put("thickness", "MEDIUM");
        hair.put("curl", "STRAIGHT");
        hair.put("damage", 2);
        hair.put("bleachCount", 0);
        hair.put("permed", false);
        hair.put("straightened", false);

        Map<String, Object> b = new HashMap<>();
        b.put("name", "アッシュブラウン");
        b.put("hex", "#A1B2C3");
        b.put("style", "ミディアム");
        b.put("goal", "ツヤ感");
        b.put("current", RuleBasedColorAnalyzer.CURRENT.stream().findFirst().orElse("不明"));
        b.put("hair", hair);
        return b;
    }

    private ColorInput sampleColorInput(String hex, String style, String goal, String hairRank, Integer bleachMax) {
        HairInput hair = HairAnalysisSupport.parse(baseBody());
        return new ColorInput("カラー名", hex, style, goal, "黒髪", hair, hairRank, bleachMax);
    }

    // --- parse ---

    @Test
    void parse_validAndSanitizesControlCharsAndLengthAndRank() {
        Map<String, Object> b = baseBody();
        b.put("name", "  " + "あ".repeat(50) + "<script>\n\t\"'`{}  ");
        b.put("hex", "#ABCDEF");
        b.put("style", "ス".repeat(120));
        b.put("goal", "目".repeat(120));
        b.put("hairRank", "B");
        b.put("hairBleachMax", 10); // 4 にクランプされる想定

        ColorInput in = ColorAnalysisSupport.parse(b);

        assertEquals(40, in.name().length());
        assertFalse(in.name().contains("<"));
        assertFalse(in.name().contains(">"));
        assertEquals("#abcdef", in.hex());
        assertEquals(100, in.style().length());
        assertEquals(100, in.goal().length());
        assertEquals("B", in.hairRank());
        assertEquals(4, in.hairBleachMax());
    }

    @Test
    void parse_emptyNameAndInvalidHexCurrentAndRankFallback() {
        Map<String, Object> b = baseBody();
        b.put("name", "   \"<>`{}  ");
        b.put("hex", "not-a-hex");
        b.put("current", "存在しない区分");
        b.put("hairRank", "Z");
        b.put("hairBleachMax", "not-number");

        ColorInput in = ColorAnalysisSupport.parse(b);

        assertEquals("希望のカラー", in.name());
        assertNull(in.hex());
        assertEquals("不明", in.current());
        assertNull(in.hairRank());
        assertNull(in.hairBleachMax());
    }

    @Test
    void parse_validRankWithNegativeBleachMaxClampsToZero() {
        Map<String, Object> b = baseBody();
        b.put("hairRank", "D");
        b.put("hairBleachMax", -3);

        ColorInput in = ColorAnalysisSupport.parse(b);
        assertEquals("D", in.hairRank());
        assertEquals(0, in.hairBleachMax());
    }

    // --- prompt ---

    @Test
    void prompt_allOptionalBranchesPresentAndAbsent() {
        LocalDate today = LocalDate.of(2026, 12, 15);

        // 任意項目あり（hex, style, goal, hairRank 有り・bleachMax あり）
        ColorInput full = sampleColorInput("#112233", "レイヤー", "まとまり", "C", 2);
        String p1 = ColorAnalysisSupport.prompt(full, today);
        assertTrue(p1.contains("今日の日付: 2026-12-15"));
        assertTrue(p1.contains("（おおよそ#112233）"));
        assertTrue(p1.contains("【希望の髪型】レイヤー"));
        assertTrue(p1.contains("【目標とする髪の状態】まとまり"));
        assertTrue(p1.contains("ランクC（A=健康〜E=強いダメージ）、ブリーチは2回までが目安"));

        // hairRank あり・bleachMax null
        ColorInput rankNullBleach = sampleColorInput(null, "", "", "A", null);
        String p2 = ColorAnalysisSupport.prompt(rankNullBleach, today);
        assertFalse(p2.contains("（おおよそ"));
        assertFalse(p2.contains("【希望の髪型】"));
        assertFalse(p2.contains("【目標とする髪の状態】"));
        assertTrue(p2.contains("ブリーチは不明が目安"));

        // hairRank null
        ColorInput minimal = sampleColorInput(null, "   ", "   ", null, 1);
        String p3 = ColorAnalysisSupport.prompt(minimal, today);
        assertFalse(p3.contains("【髪質の分析結果】"));
    }

    // --- merge ---

    @Test
    void merge_fullValidAiPayload_clampsValuesAndTruncatesLists() {
        LocalDate today = LocalDate.of(2026, 12, 15);
        ColorInput in = sampleColorInput("#AABBCC", "ボブ", "ツヤ", "B", 2);

        List<Map<String, Object>> manyProcess = IntStream.range(0, 10)
                .mapToObj(i -> {
                    Map<String, Object> step = new HashMap<>();
                    step.put("title", "工程" + i + "_" + "あ".repeat(90));
                    step.put("detail", i == 1 ? null : "詳細" + i);
                    step.put("afterWeeks", i == 2 ? "non-number" : i * 5);
                    return step;
                })
                .toList();

        List<Map<String, Object>> manyAlts = IntStream.range(0, 6)
                .mapToObj(i -> Map.<String, Object>of(
                        "name", "代替色" + i + "_" + "い".repeat(50),
                        "hex", "#123456",
                        "reason", "理由" + i
                ))
                .toList();

        List<? extends Map<String, ?>> manyRoadmap = IntStream.range(0, 8)
                .mapToObj(i -> Map.of(
                        "w", "第" + i + "週",
                        "t", "施策" + i,
                        "e", "効果" + i,
                        "n", "注意" + i
                ))
                .toList();

        Map<String, Object> ai = new HashMap<>();
        ai.put("feasibility", "A");
        ai.put("summary", "要約" + "あ".repeat(2050));
        ai.put("explanation", "説明");
        ai.put("expectedTone", "柔らかめ");
        ai.put("maintenance", "カラーシャンプー併用");
        ai.put("bleachTimes", 99); // 4 にクランプ
        ai.put("sessions", 99); // 6 にクランプ
        ai.put("totalWeeks", 999); // 52 にクランプ
        ai.put("expectedHex", "#FF00AA");
        ai.put("damageImpact", Map.of("level", "high", "note", "ダメージ注記"));
        ai.put("process", manyProcess);
        ai.put("alternatives", manyAlts);
        ai.put("cautions", List.of("注意1", "", "注意2", "注意3", "注意4", "注意5", "注意6", "注意7", "注意8", "注意9"));
        ai.put("care", List.of("ケア1"));
        ai.put("uncertainty", List.of("不確実1"));
        ai.put("roadmap", manyRoadmap);

        Map<String, Object> out = ColorAnalysisSupport.merge(ai, in, "claude-test", today);

        assertEquals("A", out.get("feasibility"));
        assertEquals(RuleBasedColorAnalyzer.LABEL[0], out.get("feasibilityLabel"));
        assertEquals(2000, ((String) out.get("summary")).length());
        assertEquals(4, out.get("bleachTimes"));
        assertEquals(6, out.get("sessions"));
        assertEquals(52, out.get("totalWeeks"));
        assertEquals("#ff00aa", out.get("expectedHex"));
        assertEquals("ai", out.get("source"));
        assertEquals("claude-test", out.get("model"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> mergedProcess = (List<Map<String, Object>>) out.get("process");
        assertEquals(8, mergedProcess.size());
        assertEquals(0, mergedProcess.get(2).get("afterWeeks"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> mergedAlts = (List<Map<String, Object>>) out.get("alternatives");
        assertEquals(4, mergedAlts.size());
        assertEquals(40, mergedAlts.get(0).get("name").toString().length());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> mergedRoadmap = (List<Map<String, Object>>) out.get("roadmap");
        assertEquals(6, mergedRoadmap.size());
        @SuppressWarnings("unchecked")
        List<String> mergedCautions = (List<String>) out.get("cautions");
        assertEquals(8, mergedCautions.size());
    }

    @Test
    void merge_invalidOrEmptyAiFields_keepsRuleBasedFallbackAndMinimums() {
        LocalDate today = LocalDate.of(2026, 12, 15);
        ColorInput in = sampleColorInput(null, "", "", null, null);
        Map<String, Object> baseline = RuleBasedColorAnalyzer.analyze(in, today);

        Map<String, Object> ai = new HashMap<>();
        ai.put("feasibility", "INVALID");
        ai.put("summary", "   ");
        ai.put("bleachTimes", -5); // 0 にクランプ
        ai.put("sessions", -1); // 1 にクランプ
        ai.put("totalWeeks", -10); // 0 にクランプ
        ai.put("expectedHex", "invalid-hex");
        ai.put("damageImpact", Map.of("level", "invalid-level", "note", ""));
        ai.put("process", List.of("not-a-map", Map.of("title", "")));
        ai.put("alternatives", List.of("not-a-map", Map.of("name", "", "hex", "#112233"), Map.of("name", "色", "hex", "bad")));
        ai.put("cautions", "not-a-list");
        ai.put("roadmap", "not-a-list");

        Map<String, Object> out = ColorAnalysisSupport.merge(ai, in, "claude-test", today);

        assertEquals(baseline.get("feasibility"), out.get("feasibility"));
        assertEquals(baseline.get("summary"), out.get("summary"));
        assertEquals(0, out.get("bleachTimes"));
        assertEquals(1, out.get("sessions"));
        assertEquals(0, out.get("totalWeeks"));
        assertEquals(baseline.get("expectedHex"), out.get("expectedHex"));
        assertEquals(baseline.get("damageImpact"), out.get("damageImpact"));
        assertEquals(baseline.get("process"), out.get("process"));
        assertEquals(baseline.get("alternatives"), out.get("alternatives"));
        assertEquals(baseline.get("roadmap"), out.get("roadmap"));
    }

    @Test
    void merge_damageImpactWithBlankNoteAndRoadmapWithTwoValidItems() {
        LocalDate today = LocalDate.of(2026, 12, 15);
        ColorInput in = sampleColorInput(null, "", "", null, null);

        Map<String, Object> damageMap = new HashMap<>();
        damageMap.put("level", "low");
        damageMap.put("note", "");

        Map<String, Object> ai = new HashMap<>();
        ai.put("damageImpact", damageMap);
        ai.put("roadmap", List.of(
                "not-a-map",
                Map.of("w", "空", "t", "", "e", "", "n", ""),
                Map.of("w", "1週目", "t", "ステップ1", "e", "効果1", "n", "注意1"),
                Map.of("w", "2週目", "t", "ステップ2", "e", "効果2", "n", "注意2")
        ));

        Map<String, Object> out = ColorAnalysisSupport.merge(ai, in, "claude-test", today);

        @SuppressWarnings("unchecked")
        Map<String, Object> mergedImpact = (Map<String, Object>) out.get("damageImpact");
        assertEquals("low", mergedImpact.get("level"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> mergedRoadmap = (List<Map<String, Object>>) out.get("roadmap");
        assertEquals(2, mergedRoadmap.size());
    }
}