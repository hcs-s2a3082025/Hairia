package jp.hairia.counseling.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jp.hairia.common.config.CurrentUser;
import jp.hairia.common.exception.ApiException;
import jp.hairia.customer.service.ProfileService;
import jp.hairia.roadmap.service.RoadmapService;
import jp.hairia.system.service.AuditService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static jp.hairia.common.validation.Body.id;

/**
 * カラーカウンセリングのAI: 今の髪質で希望のカラーが実現できるかを分析する。
 * AIが使えない場合・お客様がAI利用に同意していない場合は、外部へ送らずルールベースで分析する。
 */
@Service
public class ColorAnalysisService {
    private static final Logger LOG = LoggerFactory.getLogger(ColorAnalysisService.class);
    private final JdbcTemplate jdbc;
    private final ObjectMapper om;
    private final AiClient ai;
    private final ProfileService profile;
    private final RoadmapService roadmaps;
    private final AuditService audit;
    private final TransactionTemplate tx;

    public ColorAnalysisService(JdbcTemplate jdbc, ObjectMapper om, AiClient ai, ProfileService profile,
                                RoadmapService roadmaps, AuditService audit, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.om = om;
        this.ai = ai;
        this.profile = profile;
        this.roadmaps = roadmaps;
        this.audit = audit;
        this.tx = tx;
    }

    public Map<String, Object> analyze(CurrentUser u, Map<String, Object> b) {
        if (!u.isHairdresser()) {
            throw ApiException.forbidden();
        }
        long cid = id(b, "customerId");
        profile.requireLink(u.profileId(), cid);
        ColorInput in = ColorAnalysisSupport.parse(b);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Tokyo"));
        boolean consented = Boolean.TRUE.equals(jdbc.queryForObject("select consent_ai from customers where customer_id = ?", Boolean.class, cid));

        Map<String, Object> result;
        String fallback = null;
        if (ai.enabled() && consented) {
            try {
                result = ColorAnalysisSupport.merge(ai.analyzeColor(ColorAnalysisSupport.prompt(in, today)), in, ai.model(), today);
            } catch (ApiException e) {
                LOG.warn("AIのカラー分析に失敗したため、ルールベースで代替します: {}", e.getMessage());
                result = RuleBasedColorAnalyzer.analyze(in, today);
                fallback = e.getMessage();
            }
        } else {
            result = RuleBasedColorAnalyzer.analyze(in, today);
            fallback = !consented ? "お客様がAI利用に同意していないため、ルールベースの分析を表示しています。" : "AI機能が未設定のため、ルールベースの分析を表示しています。";
        }
        if (fallback != null) {
            result.put("fallbackReason", fallback);
        }
        Map<String, Object> saved = result;
        tx.executeWithoutResult(status -> persist(u, cid, in, saved));
        audit.log(u.userId(), "カラー分析を実行");
        return result;
    }

    @SuppressWarnings("unchecked")
    private void persist(CurrentUser u, long cid, ColorInput in, Map<String, Object> result) {
        long counseling = jdbc.queryForObject("""
                insert into counselings(customer_id, hairdresser_id, counseling_type, counseling_status, completed_at)
                values(?, ?, 'COLOR', 'COMPLETED', now()) returning counseling_id""", Long.class, cid, u.profileId());
        jdbc.update("""
                insert into hair_conditions(counseling_id, hair_thickness, curl_type, damage_level, treatment_history, notes)
                values(?, ?, ?, ?, ?, ?)""", counseling, in.hair().thickness(), in.hair().curl(), in.hair().damage(),
                HairAnalysisSupport.historyText(in.hair()), "現在の髪色: " + in.current());
        String note = (in.goal().isBlank() ? "" : "目標: " + in.goal()) + (in.style().isBlank() ? "" : "　髪型: " + in.style());
        long desired = jdbc.queryForObject("""
                insert into desired_colors(counseling_id, color_name, color_code, bleaching_preference, notes)
                values(?, ?, ?, ?, ?) returning desired_color_id""", Long.class,
                counseling, in.name(), in.hex(), ((Integer) result.get("bleachTimes")) > 0, note.isBlank() ? null : note);
        String cautions = String.join("\n", (List<String>) result.get("cautions"));
        jdbc.update("""
                insert into color_analysis_results(desired_color_id, feasibility, estimated_sessions, analysis_result, cautions, model_version)
                values(?, ?, ?, ?::jsonb, ?, ?)""", desired, result.get("feasibility"), result.get("sessions"), json(result), cautions, String.valueOf(result.get("model")));
        roadmaps.createDraft(cid, u.profileId(), counseling, in.name(), (List<Map<String, String>>) result.get("roadmap"));
    }

    private String json(Object o) {
        try {
            return om.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
