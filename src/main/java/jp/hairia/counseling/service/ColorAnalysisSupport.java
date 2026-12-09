package jp.hairia.counseling.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static jp.hairia.common.validation.Body.num;
import static jp.hairia.common.validation.Body.str;

/** カラー分析の入力の検証・AIへの質問文の組み立て・AI結果の検証と補完（Spring非依存）。 */
public final class ColorAnalysisSupport {
    private static final Pattern HEX = Pattern.compile("^#[0-9a-fA-F]{6}$");
    private static final List<String> IMPACT = List.of("low", "medium", "high");

    private ColorAnalysisSupport() {
    }

    public static ColorInput parse(Map<String, Object> b) {
        HairInput hair = HairAnalysisSupport.parse(b);
        String name = str(b, "name").replaceAll("[\\p{Cntrl}\"'`<>{}]", " ").trim();
        name = name.length() > 40 ? name.substring(0, 40) : name;
        String hex = HEX.matcher(str(b, "hex")).matches() ? str(b, "hex").toLowerCase() : null;
        String cur = str(b, "current");
        String hairRank = str(b, "hairRank");
        Integer bleachMax = b.get("hairBleachMax") instanceof Number n ? Math.max(0, Math.min(4, n.intValue())) : null;
        return new ColorInput(name.isEmpty() ? "希望のカラー" : name, hex, cut(str(b, "style"), 100), cut(str(b, "goal"), 100),
                RuleBasedColorAnalyzer.CURRENT.contains(cur) ? cur : "不明",
                hair, hairRank.matches("[A-E]") ? hairRank : null, hairRank.matches("[A-E]") ? bleachMax : null);
    }

    /** 分析をAIに依頼する文章。お客様の氏名など個人を特定する情報は含めない。 */
    public static String prompt(ColorInput in, LocalDate today) {
        StringBuilder sb = new StringBuilder();
        sb.append("今日の日付: ").append(today).append("\n\n【希望のカラー】").append(in.name());
        if (in.hex() != null) {
            sb.append("（おおよそ").append(in.hex()).append("）");
        }
        sb.append('\n');
        if (!in.style().isBlank()) {
            sb.append("【希望の髪型】").append(in.style()).append('\n');
        }
        if (!in.goal().isBlank()) {
            sb.append("【目標とする髪の状態】").append(in.goal()).append('\n');
        }
        sb.append("\n【現在の髪色】").append(in.current())
                .append("\n【髪の太さ】").append(in.hair().thickness()).append("\n【くせ】").append(in.hair().curl())
                .append("\n【ダメージ（美容師の確認・1〜5）】").append(in.hair().damage());
        if (in.hairRank() != null) {
            sb.append("\n【髪質の分析結果】ランク").append(in.hairRank()).append("（A=健康〜E=強いダメージ）、ブリーチは").append(in.hairBleachMax() == null ? "不明" : in.hairBleachMax() + "回まで").append("が目安");
        }
        sb.append("\n\n【施術履歴】\n").append(HairAnalysisSupport.historyText(in.hair()))
                .append("\n\nこの髪で、希望のカラーが実現できるかを分析して報告してください。");
        return sb.toString();
    }

    /** AIの結果を検証し、欠けた・不正な項目はルールベースの結果で補う。実現可能性の表示名はサーバー側で固定する。 */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> merge(Map<String, Object> ai, ColorInput in, String model, LocalDate today) {
        Map<String, Object> out = new LinkedHashMap<>(RuleBasedColorAnalyzer.analyze(in, today));
        if (ai.get("feasibility") instanceof String f && f.matches("[A-C]")) {
            out.put("feasibility", f);
            out.put("feasibilityLabel", RuleBasedColorAnalyzer.LABEL[f.charAt(0) - 'A']);
        }
        for (String k : List.of("summary", "explanation", "expectedTone", "maintenance")) {
            String v = txt(ai.get(k));
            if (!v.isEmpty()) {
                out.put(k, cut(v, 2000));
            }
        }
        if (ai.get("bleachTimes") instanceof Number n) {
            out.put("bleachTimes", Math.max(0, Math.min(4, n.intValue())));
        }
        if (ai.get("sessions") instanceof Number n) {
            out.put("sessions", Math.max(1, Math.min(6, n.intValue())));
        }
        if (ai.get("totalWeeks") instanceof Number n) {
            out.put("totalWeeks", Math.max(0, Math.min(52, n.intValue())));
        }
        String hex = txt(ai.get("expectedHex"));
        if (HEX.matcher(hex).matches()) {
            out.put("expectedHex", hex.toLowerCase());
        }
        if (ai.get("damageImpact") instanceof Map<?, ?> d && IMPACT.contains(txt(d.get("level")))) {
            Map<String, Object> m = new LinkedHashMap<>((Map<String, Object>) out.get("damageImpact"));
            m.put("level", txt(d.get("level")));
            if (!txt(d.get("note")).isEmpty()) {
                m.put("note", cut(txt(d.get("note")), 500));
            }
            out.put("damageImpact", m);
        }
        if (ai.get("process") instanceof List<?> l) {
            List<Map<String, Object>> steps = new ArrayList<>();
            for (Object o : l) {
                if (o instanceof Map<?, ?> s && !txt(s.get("title")).isEmpty()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("title", cut(txt(s.get("title")), 80));
                    m.put("detail", cut(txt(s.get("detail")), 300));
                    m.put("afterWeeks", s.get("afterWeeks") instanceof Number n ? Math.max(0, Math.min(26, n.intValue())) : 0);
                    steps.add(m);
                    if (steps.size() >= 8) {
                        break;
                    }
                }
            }
            if (!steps.isEmpty()) {
                out.put("process", steps);
            }
        }
        if (ai.get("alternatives") instanceof List<?> l) {
            List<Map<String, Object>> alts = new ArrayList<>();
            for (Object o : l) {
                if (o instanceof Map<?, ?> a && !txt(a.get("name")).isEmpty() && HEX.matcher(txt(a.get("hex"))).matches()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("name", cut(txt(a.get("name")), 40));
                    m.put("hex", txt(a.get("hex")).toLowerCase());
                    m.put("reason", cut(txt(a.get("reason")), 300));
                    alts.add(m);
                    if (alts.size() >= 4) {
                        break;
                    }
                }
            }
            if (!alts.isEmpty()) {
                out.put("alternatives", alts);
            }
        }
        for (String k : List.of("cautions", "care", "uncertainty")) {
            List<String> items = strings(ai.get(k));
            if (!items.isEmpty()) {
                out.put(k, items);
            }
        }
        if (ai.get("roadmap") instanceof List<?> l) {
            List<Map<String, String>> steps = new ArrayList<>();
            for (Object o : l) {
                if (o instanceof Map<?, ?> s && !txt(s.get("t")).isEmpty()) {
                    steps.add(Map.of("w", cut(txt(s.get("w")), 60), "t", cut(txt(s.get("t")), 90), "e", cut(txt(s.get("e")), 200), "n", cut(txt(s.get("n")), 200)));
                    if (steps.size() >= 6) {
                        break;
                    }
                }
            }
            if (steps.size() >= 2) {
                out.put("roadmap", steps);
            }
        }
        out.put("source", "ai");
        out.put("model", model);
        return out;
    }

    private static List<String> strings(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof List<?> l) {
            for (Object x : l) {
                String s = txt(x);
                if (!s.isEmpty()) {
                    out.add(cut(s, 300));
                }
                if (out.size() >= 8) {
                    break;
                }
            }
        }
        return out;
    }

    private static String txt(Object o) {
        return o == null ? "" : o.toString().trim();
    }

    private static String cut(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }
}
