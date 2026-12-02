package jp.hairia.chart.service;

import jp.hairia.notification.service.NotificationService;
import org.springframework.beans.factory.annotation.Autowired;
import jp.hairia.common.config.CurrentUser;
import jp.hairia.common.exception.ApiException;
import jp.hairia.customer.service.ProfileService;
import jp.hairia.system.service.AuditService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static jp.hairia.common.validation.Body.id;
import static jp.hairia.common.validation.Body.num;
import static jp.hairia.common.validation.Body.str;

/** カルテ。状態: 下書き→施術予定→施術実施中→確定→共有済み（画面の st = 0〜4）。 */
@Service
public class ChartService {
    @Autowired
    private NotificationService notify;

    private static final String[] STATUS = {"DRAFT", "PLANNED", "IN_PROGRESS", "CONFIRMED", "SHARED"};
    private static final String[] LABEL = {"下書き", "施術予定", "施術実施中", "確定", "共有済み"};
    private static final String SELECT = """
            select c.chart_id as id, c.customer_id as c, c.hairdresser_id as s,
                   to_char(t.treatment_date, 'YYYY/MM/DD') as d, c.chart_title as menu,
                   coalesce(t.treatment_content, '') as plan, coalesce(t.actual_result, '') as act,
                   coalesce(t.product_note, '') as dr,
                   case c.chart_status when 'DRAFT' then 0 when 'PLANNED' then 1 when 'IN_PROGRESS' then 2 when 'CONFIRMED' then 3 else 4 end as st,
                   %s as memo, customer.display_name as "customerName", stylist.display_name as "stylistName"
            from charts c join treatment_histories t on t.chart_id = c.chart_id
            join customers customer on customer.customer_id = c.customer_id
            join hairdressers stylist on stylist.hairdresser_id = c.hairdresser_id """;
    private final JdbcTemplate jdbc;
    private final ProfileService profile;
    private final AuditService audit;

    public ChartService(JdbcTemplate jdbc, ProfileService profile, AuditService audit) {
        this.jdbc = jdbc;
        this.profile = profile;
        this.audit = audit;
    }

    /** お客様には共有済みのカルテのみ返し、美容師メモは返さない。 */
    private List<Map<String, Object>> rawList(CurrentUser u) {
        if (u.isSalon()) {
            return jdbc.queryForList(SELECT.formatted("coalesce(c.internal_memo, '')")
                    + " where stylist.salon_id = ? order by c.chart_id", u.profileId());
        }
        return u.isHairdresser()
                ? jdbc.queryForList(SELECT.formatted("coalesce(c.internal_memo, '')") + " where c.hairdresser_id = ? order by c.chart_id", u.profileId())
                : jdbc.queryForList(SELECT.formatted("''::text") + " where c.customer_id = ? and c.chart_status = 'SHARED' order by c.chart_id", u.profileId());
    }

    @Transactional
    public Map<String, Object> create(CurrentUser u, Map<String, Object> b) {
        if (!u.isHairdresser()) {
            throw ApiException.forbidden();
        }
        long cid = id(b, "customerId");
        profile.requireLink(u.profileId(), cid);
        String menu = str(b, "menu").isEmpty() ? "カラー" : str(b, "menu");
        Long chart = jdbc.queryForObject("insert into charts(customer_id, hairdresser_id, chart_title, chart_status) values(?, ?, ?, 'DRAFT') returning chart_id",
                Long.class, cid, u.profileId(), menu);
        jdbc.update("insert into treatment_histories(chart_id, treatment_type, treatment_date, treatment_content, created_by) values(?, ?, current_date, ?, ?)",
                chart, menu, str(b, "plan"), u.profileId());
        audit.log(u.userId(), "カルテ作成（下書き）");
        return Map.of("id", chart);
    }

    @Transactional
    public void update(CurrentUser u, long id, Map<String, Object> b) {
        Map<String, Object> c = own(id, u);
        int i = index(c);
        String plan = (String) c.get("plan"), act = (String) c.get("act"), dr = (String) c.get("dr");
        String np = b.containsKey("plan") ? str(b, "plan") : plan;
        String na = b.containsKey("act") ? str(b, "act") : act;
        String nd = b.containsKey("dr") ? str(b, "dr") : dr;
        if (i >= 3) {
            if (!np.equals(plan) || !na.equals(act) || !nd.equals(dr)) {
                throw new ApiException(HttpStatus.CONFLICT, "確定後の施術内容は修正できません");
            }
        } else if (i >= 2) {
            np = plan;          // 施術開始後は予定を変更できない
        } else {
            na = act;           // 施術前は実績を入力できない
            nd = dr;
        }
        jdbc.update("update treatment_histories set treatment_content = ?, actual_result = ?, product_note = ? where chart_id = ?", np, na, nd, id);
        if (b.containsKey("memo")) {
            jdbc.update("update charts set internal_memo = ? where chart_id = ?", str(b, "memo"), id);
        }
    }

    @Transactional
    public void advance(CurrentUser u, long id) {
        Map<String, Object> c = own(id, u);
        int i = index(c);
        if (i >= 3) {
            throw new ApiException(HttpStatus.CONFLICT, "共有は共有確認から行ってください");
        }
        if (i == 2 && ((String) c.get("act")).isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "施術実績を入力してください");
        }
        jdbc.update("update charts set chart_status = ? where chart_id = ?", STATUS[i + 1], id);
        audit.log(u.userId(), "カルテ→" + LABEL[i + 1]);
    }

    @Transactional
    public void share(CurrentUser u, long id) {
        Map<String, Object> c = own(id, u);
        if (index(c) != 3) {
            throw new ApiException(HttpStatus.CONFLICT, "確定後に共有できます");
        }
        long cid = ((Number) c.get("customer_id")).longValue();
        profile.requireConsent(cid);
        jdbc.update("update charts set chart_status = 'SHARED' where chart_id = ?", id);
        jdbc.update("insert into chart_shares(chart_id, shared_by, shared_with, consent_status, shared_at) select ?, ?, c.user_id, 'GRANTED', now() from customers c where c.customer_id = ?",
                id, u.userId(), cid);
        audit.log(u.userId(), "カルテを共有");
        if (u.isSalon()) {
            Long customerUserId = jdbc.queryForObject("select user_id from customers where customer_id = ?", Long.class, cid);
            notify.toUser(customerUserId, "CHART_SHARED", "カルテが共有されました", "");
        } else {
            notify.toPartner(u, cid, "CHART_SHARED", "カルテが共有されました", "");
        }
    }

    private Map<String, Object> own(long id, CurrentUser u) {
        if (!u.isHairdresser() && !u.isSalon()) {
            throw ApiException.forbidden();
        }
        String scope = u.isSalon()
                ? "exists (select 1 from hairdressers h where h.hairdresser_id = c.hairdresser_id and h.salon_id = ?)"
                : "c.hairdresser_id = ?";
        var l = jdbc.queryForList("""
                select c.chart_id, c.customer_id, c.chart_status, coalesce(t.treatment_content, '') as plan,
                       coalesce(t.actual_result, '') as act, coalesce(t.product_note, '') as dr
                from charts c join treatment_histories t on t.chart_id = c.chart_id
                where c.chart_id = ? and """ + scope, id, u.profileId());
        if (l.isEmpty()) {
            throw ApiException.forbidden();
        }
        return l.get(0);
    }

    private int index(Map<String, Object> c) {
        return Arrays.asList(STATUS).indexOf(c.get("chart_status"));
    }

    /** カルテ一覧。各カルテに使用したカラー剤情報（mix）を付ける。 */
    public List<Map<String, Object>> list(CurrentUser u) {
        List<Map<String, Object>> rows = rawList(u);
        if (rows.isEmpty()) {
            return rows;
        }
        String in = String.join(",", Collections.nCopies(rows.size(), "?"));
        Object[] ids = rows.stream().map(r -> r.get("id")).toArray();
        Map<Object, List<Map<String, Object>>> byChart = new HashMap<>();
        for (Map<String, Object> m : jdbc.queryForList("""
                select t.chart_id as chart, m.mixture_id as id, m.product_id as pid, p.product_name as name, p.product_type as type,
                       coalesce(m.amount, 0) as amount, coalesce(m.amount_unit, 'g') as unit, m.mixing_ratio as ratio
                from product_mixtures m
                join treatment_histories t on t.treatment_history_id = m.treatment_history_id
                join treatment_products p on p.product_id = m.product_id
                where t.chart_id in (""" + in + ") order by m.mixture_id", ids)) {
            byChart.computeIfAbsent(m.get("chart"), k -> new ArrayList<>()).add(m);
        }
        rows.forEach(r -> r.put("mix", byChart.getOrDefault(r.get("id"), List.of())));
        return rows;
    }

    /** 使用したカラー剤の保存。確定前のカルテのみ変更できる。 */
    @Transactional
    public void saveMixtures(CurrentUser u, long chartId, List<Map<String, Object>> items) {
        Map<String, Object> c = own(chartId, u);
        if (index(c) >= 3) {
            throw new ApiException(HttpStatus.CONFLICT, "確定後はカラー剤情報を修正できません");
        }
        if (items.size() > 12) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "カラー剤は12件まで登録できます");
        }
        Long history = jdbc.queryForObject("select treatment_history_id from treatment_histories where chart_id = ?", Long.class, chartId);
        jdbc.update("delete from product_mixtures where treatment_history_id = ?", history);
        for (Map<String, Object> m : items) {
            String unit = str(m, "unit");
            Double ratio = m.get("ratio") instanceof Number n ? Math.max(0, n.doubleValue()) : null;
            jdbc.update("insert into product_mixtures(treatment_history_id, product_id, amount, amount_unit, mixing_ratio, notes) values(?, ?, ?, ?, ?, ?)",
                    history, id(m, "pid"), Math.max(0, num(m, "amount", 0)), List.of("g", "ml", "%").contains(unit) ? unit : "g", ratio, str(m, "notes"));
        }
        audit.log(u.userId(), "カラー剤情報を更新");
    }
}
