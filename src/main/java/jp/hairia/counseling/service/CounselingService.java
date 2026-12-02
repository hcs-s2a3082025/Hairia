package jp.hairia.counseling.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jp.hairia.common.config.CurrentUser;
import jp.hairia.common.exception.ApiException;
import jp.hairia.customer.service.ProfileService;
import jp.hairia.customer.service.TreatmentHistoryService;
import jp.hairia.roadmap.service.RoadmapService;
import jp.hairia.system.service.AuditService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static jp.hairia.common.validation.Body.id;
import static jp.hairia.common.validation.Body.imageUri;
import static jp.hairia.common.validation.Body.num;
import static jp.hairia.common.validation.Body.str;

/**
 * カウンセリングの保存と分析。現在はルールベース（model_version = rule-v1）で、
 * 将来AIモデルに差し替えられるよう分析ロジックをこのクラスに閉じています。
 * 分析結果は参考情報であり、最終判断は美容師が行います。
 */
@Service
public class CounselingService {
    private static final Map<String, Double> COLOR_LEVEL = Map.of(
            "ナチュラルブラウン", 0.0, "アッシュブラウン", 1.0, "ミルクティーベージュ", 2.5, "ピンクベージュ", 2.0, "アッシュグレー", 3.5);
    private static final Map<String, String> COLOR_SWATCHES = Map.of(
            "ナチュラルブラウン", "#80594E",
            "アッシュブラウン", "#8B8588",
            "ミルクティーベージュ", "#C9AD98",
            "ピンクベージュ", "#BB8BAF",
            "アッシュグレー", "#85858E");
    private final JdbcTemplate jdbc;
    private final ObjectMapper om;
    private final ProfileService profile;
    private final TreatmentHistoryService histories;
    private final RoadmapService roadmaps;
    private final AuditService audit;

    public CounselingService(JdbcTemplate jdbc, ObjectMapper om, ProfileService profile, TreatmentHistoryService histories,
                             RoadmapService roadmaps, AuditService audit) {
        this.jdbc = jdbc;
        this.om = om;
        this.profile = profile;
        this.histories = histories;
        this.roadmaps = roadmaps;
        this.audit = audit;
    }

    @Transactional
    public Map<String, Object> analyze(CurrentUser u, Map<String, Object> b) {
        if (!u.isHairdresser()) {
            throw ApiException.forbidden();
        }
        long cid = id(b, "customerId");
        profile.requireLink(u.profileId(), cid);
        String type = str(b, "type");
        if (!"color".equals(type) && !"hair".equals(type)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "分析の種類が正しくありません");
        }
        boolean color = "color".equals(type);
        if (color) {
            Integer hairAnalysisCount = jdbc.queryForObject("""
                    select count(*) from counselings where customer_id = ?
                    and counseling_type = 'HAIR' and counseling_status = 'COMPLETED'""", Integer.class, cid);
            if (hairAnalysisCount == null || hairAnalysisCount == 0) {
                throw new ApiException(HttpStatus.CONFLICT, "先に髪の毛分析を完了してください");
            }
        }
        String photo = color ? null : imageUri(b.get("photo") instanceof String s ? s : null, 1_500_000);
        if (photo != null) {
            profile.requireAiConsent(cid);
        }
        String col = color ? str(b, "col") : "";
        if (color && !isSupportedColor(col)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "希望カラーを選択してください");
        }
        if (color && col.matches("#[0-9a-fA-F]{6}")) {
            col = col.toUpperCase(Locale.ROOT);
        }
        int dmg = (int) Math.max(1, Math.min(5, num(b, "dm", 3)));
        if (!color) {
            histories.recordCounselingEntries(u, cid, b.get("histories"));
        }
        List<Map<String, Object>> treatmentHistory = histories.forAnalysis(cid);
        boolean bleach = hasTreatment(treatmentHistory, "BLEACH");
        boolean perm = hasTreatment(treatmentHistory, "PERM");
        double score = color ? colorLevel(col) + (dmg - 1) * 0.6 + (bleach ? 0.8 : 0) + (perm ? 0.4 : 0) : 0;
        String level = color ? (score < 2.2 ? "A" : score < 3.6 ? "B" : "C") : "";

        long counseling = jdbc.queryForObject("""
                insert into counselings(customer_id, hairdresser_id, counseling_type, counseling_status, completed_at)
                values(?, ?, ?, 'COMPLETED', now()) returning counseling_id""", Long.class, cid, u.profileId(), color ? "COLOR" : "HAIR");
        List<String> history = treatmentHistory.stream()
                .map(this::historyDescription)
                .toList();
        long condition = jdbc.queryForObject("""
                insert into hair_conditions(counseling_id, hair_thickness, curl_type, damage_level, treatment_history, notes, photo_uri)
                values(?, ?, ?, ?, ?, ?, ?) returning hair_condition_id""", Long.class,
                counseling, str(b, "th"), str(b, "cu"), dmg, String.join("\n", history), str(b, "note"), photo);
        if (!color) {
            Map<String, Object> result = Map.of(
                    "type", "hair",
                    "th", str(b, "th"),
                    "cu", str(b, "cu"),
                    "dm", dmg,
                    "note", str(b, "note"),
                    "photoProvided", photo != null,
                    "history", treatmentHistory);
            jdbc.update("""
                    insert into hair_analysis_results(hair_condition_id, estimated_damage_level, estimated_curl_type, analysis_result, model_version)
                    values(?, ?, ?, ?::jsonb, 'rule-v1')""", condition, dmg, str(b, "cu"), json(result));
            audit.log(u.userId(), "髪の状態分析を実行");
            return result;
        }
        jdbc.update("""
                insert into hair_analysis_results(hair_condition_id, estimated_damage_level, estimated_curl_type, analysis_result, model_version)
                values(?, ?, ?, ?::jsonb, 'rule-v1')""", condition, dmg, str(b, "cu"), json(Map.of("score", score)));
        if (color) {
            long desired = jdbc.queryForObject("""
                    insert into desired_colors(counseling_id, color_name, bleaching_preference, notes)
                    values(?, ?, ?, ?) returning desired_color_id""", Long.class, counseling, col, "C".equals(level), str(b, "st"));
            jdbc.update("""
                    insert into color_analysis_results(desired_color_id, feasibility, estimated_sessions, analysis_result, cautions, model_version)
                    values(?, ?, ?, ?::jsonb, ?, 'rule-v1')""", desired, level, "C".equals(level) ? 2 : 1, json(Map.of("score", score)),
                    (bleach || dmg >= 4) ? "ブリーチ履歴またはダメージが強いため、髪への負担に注意" : null);
        }
        roadmaps.createDraft(cid, u.profileId(), counseling, col, steps(col, level));
        audit.log(u.userId(), "AI分析を実行");
        return Map.of("type", "color", "lv", level, "r", score);
    }

    private boolean hasTreatment(List<Map<String, Object>> records, String type) {
        return records.stream().anyMatch(record -> type.equals(record.get("type")));
    }

    static boolean isSupportedColor(String color) {
        return COLOR_LEVEL.containsKey(color) || color != null && color.matches("#[0-9a-fA-F]{6}");
    }

    static double colorLevel(String color) {
        Double knownLevel = COLOR_LEVEL.get(color);
        if (knownLevel != null) {
            return knownLevel;
        }
        int[] target = rgb(color);
        int nearestDistance = Integer.MAX_VALUE;
        double nearestLevel = COLOR_LEVEL.get("ナチュラルブラウン");
        for (Map.Entry<String, String> swatch : COLOR_SWATCHES.entrySet()) {
            int[] candidate = rgb(swatch.getValue());
            int distance = 0;
            for (int i = 0; i < target.length; i++) {
                int difference = target[i] - candidate[i];
                distance += difference * difference;
            }
            if (distance < nearestDistance) {
                nearestDistance = distance;
                nearestLevel = COLOR_LEVEL.get(swatch.getKey());
            }
        }
        return nearestLevel;
    }

    private static int[] rgb(String hex) {
        return new int[] {
                Integer.parseInt(hex.substring(1, 3), 16),
                Integer.parseInt(hex.substring(3, 5), 16),
                Integer.parseInt(hex.substring(5, 7), 16)
        };
    }

    private String historyDescription(Map<String, Object> record) {
        return record.get("type") + "・" + record.get("date") + "・" + record.get("count") + "回"
                + (record.get("notes") == null || record.get("notes").toString().isBlank() ? "" : "・" + record.get("notes"));
    }

    private List<Map<String, String>> steps(String col, String level) {
        boolean c = "C".equals(level);
        List<Map<String, String>> l = new ArrayList<>();
        l.add(step("今回", c ? "1回目：明度アップ（ブリーチ）" : "カラー（" + col + "）", c ? "下地を整える" : "希望の色味に近づく", "髪の状態を見て当日調整"));
        if (c) {
            l.add(step("約4週間後", "2回目：" + col + " へ色味調整", "希望カラーに到達", "間にトリートメントを推奨"));
        }
        l.add(step("約6週間後（12月上旬）", "トリートメント＋根元リタッチ", "手触り・ツヤの維持", "ホームケアを併用"));
        l.add(step("約3か月後", "カット＋カラー", "形と色の再調整", "状態により内容は変更可"));
        return l;
    }

    private Map<String, String> step(String w, String t, String e, String n) {
        return Map.of("w", w, "t", t, "e", e, "n", n);
    }

    private String json(Object o) {
        try {
            return om.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
