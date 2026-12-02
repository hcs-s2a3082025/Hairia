package jp.hairia.counseling.service;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static jp.hairia.common.validation.Body.num;
import static jp.hairia.common.validation.Body.str;

/** ヘアーカウンセリングの入力の検証・AIへの質問文の組み立て・AI結果の検証と補完（Spring非依存）。 */
public final class HairAnalysisSupport {
    public static final List<String> THICKNESS = List.of("細い", "普通", "太い");
    public static final List<String> CURL = List.of("直毛", "軽いくせ", "強いくせ");
    public static final List<String> TREATMENTS = List.of("カット", "カラー", "ブリーチ", "パーマ", "縮毛矯正", "トリートメント", "その他");
    private static final List<String> LEVELS = List.of("easy", "conditional", "hard");

    private HairAnalysisSupport() {
    }

    public static HairInput parse(Map<String, Object> b) {
        String th = str(b, "th");
        String cu = str(b, "cu");
        int dm = (int) Math.max(1, Math.min(5, Math.round(num(b, "dm", 3))));
        List<HairInput.Treatment> history = new ArrayList<>();
        if (b.get("history") instanceof List<?> list) {
            for (Object o : list) {
                if (history.size() >= 20) {
                    break;
                }
                if (o instanceof Map<?, ?> m) {
                    String type = String.valueOf(m.get("type"));
                    LocalDate date = null;
                    try {
                        Object d = m.get("date");
                        date = d == null || d.toString().isBlank() ? null : LocalDate.parse(d.toString().trim());
                    } catch (DateTimeParseException e) {
                        // 日付不明として扱う
                    }
                    int count = m.get("count") instanceof Number n ? (int) Math.max(1, Math.min(100, n.intValue())) : 1;
                    history.add(new HairInput.Treatment(treatmentName(type), date, count));
                }
            }
        }
        return new HairInput(cut(str(b, "photoText"), 2000), THICKNESS.contains(th) ? th : "普通", CURL.contains(cu) ? cu : "直毛", dm, history);
    }

    /** 髪の状態の分析をAIに依頼する文章。お客様の氏名など個人を特定する情報は含めない。 */
    public static String prompt(HairInput in, LocalDate today) {
        StringBuilder sb = new StringBuilder();
        sb.append("今日の日付: ").append(today).append("\n\n");
        sb.append("【写真の分析結果（美容師が確認・編集済み）】\n").append(in.photoText().isBlank() ? "（未入力）" : in.photoText()).append("\n\n");
        sb.append("【髪の太さ】").append(in.thickness()).append("\n【くせ】").append(in.curl())
                .append("\n【ダメージ（美容師の確認・1〜5）】").append(in.damage()).append("\n\n【施術履歴】\n");
        sb.append(historyText(in)).append("\n\nこの情報から、髪の状態のランク付けと、ヘアカラー（ブリーチの可能回数・実現可能な髪色）の分析を報告してください。");
        return sb.toString();
    }

    public static String historyText(HairInput in) {
        if (in.history().isEmpty()) {
            return "（履歴なし）";
        }
        StringBuilder sb = new StringBuilder();
        for (HairInput.Treatment t : in.history()) {
            sb.append("- ").append(t.type()).append("　").append(t.date() == null ? "日付不明" : t.date()).append("　").append(t.count()).append("回\n");
        }
        return sb.toString().trim();
    }

    /** AIの結果を検証し、欠けた・不正な項目はルールベースの結果で補う。ランクの表示名はサーバー側で固定する。 */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> merge(Map<String, Object> ai, HairInput in, String model, LocalDate today) {
        Map<String, Object> out = new LinkedHashMap<>(RuleBasedHairAnalyzer.analyze(in, today));
        if (ai.get("rank") instanceof String r && r.matches("[A-E]")) {
            out.put("rank", r);
            out.put("rankLabel", RuleBasedHairAnalyzer.LABEL[r.charAt(0) - 'A']);
        }
        if (ai.get("score") instanceof Number n) {
            out.put("score", Math.max(0, Math.min(100, n.intValue())));
        }
        for (String k : List.of("summary", "explanation")) {
            String v = txt(ai.get(k));
            if (!v.isEmpty()) {
                out.put(k, cut(v, 2500));
            }
        }
        if (ai.get("bleach") instanceof Map<?, ?> b) {
            Map<String, Object> bl = new LinkedHashMap<>((Map<String, Object>) out.get("bleach"));
            if (b.get("maxTimes") instanceof Number n) {
                bl.put("maxTimes", Math.max(0, Math.min(4, n.intValue())));
            }
            if (b.get("intervalWeeks") instanceof Number n) {
                bl.put("intervalWeeks", Math.max(0, Math.min(12, n.intValue())));
            }
            String note = txt(b.get("note"));
            if (!note.isEmpty()) {
                bl.put("note", cut(note, 500));
            }
            out.put("bleach", bl);
        }
        if (ai.get("colors") instanceof List<?> l) {
            List<Map<String, Object>> colors = new ArrayList<>();
            for (Object o : l) {
                if (o instanceof Map<?, ?> c) {
                    String name = txt(c.get("name"));
                    String level = txt(c.get("level"));
                    if (name.isEmpty() || !LEVELS.contains(level)) {
                        continue;
                    }
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("name", cut(name, 40));
                    m.put("level", level);
                    m.put("needsBleach", Boolean.TRUE.equals(c.get("needsBleach")));
                    m.put("reason", cut(txt(c.get("reason")), 300));
                    colors.add(m);
                    if (colors.size() >= 8) {
                        break;
                    }
                }
            }
            if (!colors.isEmpty()) {
                out.put("colors", colors);
            }
        }
        for (String k : List.of("care", "cautions", "uncertainty")) {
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

    private static String treatmentName(String type) {
        return switch (type) {
            case "CUT" -> "カット";
            case "COLOR" -> "カラー";
            case "BLEACH" -> "ブリーチ";
            case "PERM" -> "パーマ";
            case "STRAIGHTENING" -> "縮毛矯正";
            case "TREATMENT" -> "トリートメント";
            case "OTHER" -> "その他";
            default -> TREATMENTS.contains(type) ? type : "その他";
        };
    }

    private static String cut(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }
}
