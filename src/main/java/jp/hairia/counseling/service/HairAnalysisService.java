package jp.hairia.counseling.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jp.hairia.common.config.CurrentUser;
import jp.hairia.common.exception.ApiException;
import jp.hairia.customer.service.ProfileService;
import jp.hairia.customer.service.TreatmentHistoryService;
import jp.hairia.roadmap.service.RoadmapService;
import jp.hairia.system.service.AuditService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static jp.hairia.common.validation.Body.id;
import static jp.hairia.common.validation.Body.imageUri;
import static jp.hairia.common.validation.Body.str;

/**
 * ヘアーカウンセリングのAI。
 * ① 写真 → 観察文（美容師が確認・編集） ② 観察文＋太さ・くせ・ダメージ・施術履歴 → ランクとヘアカラーの分析。
 * AIが使えない場合は、ルールベースの分析に切り替える。写真そのものは保存しない。
 */
@Service
public class HairAnalysisService {
    private static final Logger LOG = LoggerFactory.getLogger(HairAnalysisService.class);
    private final JdbcTemplate jdbc;
    private final ObjectMapper om;
    private final AiClient ai;
    private final ProfileService profile;
    private final TreatmentHistoryService histories;
    private final RoadmapService roadmaps;
    private final AuditService audit;
    private final TransactionTemplate tx;

    public HairAnalysisService(JdbcTemplate jdbc, ObjectMapper om, AiClient ai, ProfileService profile,
                               TreatmentHistoryService histories, RoadmapService roadmaps, AuditService audit,
                               TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.om = om;
        this.ai = ai;
        this.profile = profile;
        this.histories = histories;
        this.roadmaps = roadmaps;
        this.audit = audit;
        this.tx = tx;
    }

    /** ① 写真から観察文を作る。 */
    public Map<String, Object> describePhoto(CurrentUser u, Map<String, Object> b) {
        requireAllowed(u, b);
        String text = ai.describePhoto(imageUri(str(b, "image"), 2_000_000));
        audit.log(u.userId(), "写真からAI分析結果を作成");
        return Map.of("text", text);
    }

    /** ② 髪の状態を分析して保存する。 */
    public Map<String, Object> analyze(CurrentUser u, Map<String, Object> b) {
        long cid = requireAllowed(u, b);
        histories.recordCounselingEntries(u, cid, b.get("histories"));
        List<Map<String, Object>> treatmentHistory = histories.forAnalysis(cid);
        Map<String, Object> input = new LinkedHashMap<>(b);
        input.put("history", treatmentHistory);
        HairInput in = HairAnalysisSupport.parse(input);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Tokyo"));
        Map<String, Object> result;
        String fallback = null;
        if (ai.enabled()) {
            try {
                result = HairAnalysisSupport.merge(ai.analyze(HairAnalysisSupport.prompt(in, today)), in, ai.model(), today);
            } catch (ApiException e) {
                LOG.warn("AI分析に失敗したため、ルールベースで代替します: {}", e.getMessage());
                result = RuleBasedHairAnalyzer.analyze(in, today);
                fallback = e.getMessage();
            }
        } else {
            result = RuleBasedHairAnalyzer.analyze(in, today);
            fallback = "AI機能が未設定のため、ルールベースの分析を表示しています。";
        }
        if (fallback != null) {
            result.put("fallbackReason", fallback);
        }
        result.put("history", treatmentHistory);
        Map<String, Object> saved = result;
        tx.executeWithoutResult(status -> persist(u, cid, in, saved));
        audit.log(u.userId(), "ヘアーカウンセリングの分析を実行");
        return result;
    }

    @SuppressWarnings("unchecked")
    private void persist(CurrentUser u, long cid, HairInput in, Map<String, Object> result) {
        long counseling = jdbc.queryForObject("""
                insert into counselings(customer_id, hairdresser_id, counseling_type, counseling_status, completed_at)
                values(?, ?, 'HAIR', 'COMPLETED', now()) returning counseling_id""", Long.class, cid, u.profileId());
        long condition = jdbc.queryForObject("""
                insert into hair_conditions(counseling_id, hair_thickness, curl_type, damage_level, treatment_history, notes)
                values(?, ?, ?, ?, ?, ?) returning hair_condition_id""", Long.class,
                counseling, in.thickness(), in.curl(), in.damage(), HairAnalysisSupport.historyText(in), in.photoText());
        String rank = (String) result.get("rank");
        jdbc.update("""
                insert into hair_analysis_results(hair_condition_id, estimated_damage_level, estimated_curl_type, analysis_result, model_version)
                values(?, ?, ?, ?::jsonb, ?)""", condition, rank.charAt(0) - 'A' + 1, in.curl(), json(result), String.valueOf(result.get("model")));
        roadmaps.createDraft(cid, u.profileId(), counseling, "髪質の改善", (List<Map<String, String>>) result.get("roadmap"));
    }

    /** 美容師であること・担当のお客様であること・お客様がAI利用に同意していることを確認する。 */
    private long requireAllowed(CurrentUser u, Map<String, Object> b) {
        if (!u.isHairdresser()) {
            throw ApiException.forbidden();
        }
        long cid = id(b, "customerId");
        profile.requireLink(u.profileId(), cid);
        Boolean ok = jdbc.queryForObject("select consent_ai from customers where customer_id = ?", Boolean.class, cid);
        if (!Boolean.TRUE.equals(ok)) {
            throw new ApiException(org.springframework.http.HttpStatus.FORBIDDEN, "お客様がAI分析への写真・データの利用に同意していません");
        }
        return cid;
    }

    private String json(Object o) {
        try {
            return om.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
