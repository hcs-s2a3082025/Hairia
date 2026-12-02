package jp.hairia.customer.service;

import jp.hairia.common.config.CurrentUser;
import jp.hairia.common.exception.ApiException;
import jp.hairia.system.service.AuditService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class TreatmentHistoryService {
    private static final Set<String> TYPES = Set.of("CUT", "COLOR", "BLEACH", "PERM", "STRAIGHTENING", "TREATMENT", "OTHER");
    private final JdbcTemplate jdbc;
    private final ProfileService profile;
    private final AuditService audit;

    public TreatmentHistoryService(JdbcTemplate jdbc, ProfileService profile, AuditService audit) {
        this.jdbc = jdbc;
        this.profile = profile;
        this.audit = audit;
    }

    public List<Map<String, Object>> list(CurrentUser u, long customerId) {
        authorizeRead(u, customerId);
        return jdbc.queryForList("""
                select history_id as id, treatment_type as type,
                       to_char(treatment_date, 'YYYY-MM-DD') as date, times_performed as count,
                       notes, customer_entered as "customerEntered"
                from customer_treatment_histories where customer_id = ?
                order by treatment_date desc, history_id desc""", customerId);
    }

    @Transactional
    public long create(CurrentUser u, long customerId, Map<String, Object> body) {
        if (u.isSalon() || u.isHairdresser() || u.profileId() != customerId) {
            throw ApiException.forbidden();
        }
        Entry entry = validate(body);
        long id = insert(u, customerId, entry, true);
        audit.log(u.userId(), "髪の施術履歴を登録");
        return id;
    }

    @Transactional
    public void delete(CurrentUser u, long historyId) {
        if (u.isSalon() || u.isHairdresser()) {
            throw ApiException.forbidden();
        }
        int n = jdbc.update("delete from customer_treatment_histories where history_id = ? and customer_id = ? and customer_entered",
                historyId, u.profileId());
        if (n == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "削除できる履歴が見つかりません");
        }
        audit.log(u.userId(), "髪の施術履歴を削除");
    }

    @Transactional
    public void recordCounselingEntries(CurrentUser u, long customerId, Object value) {
        if (!u.isHairdresser()) {
            throw ApiException.forbidden();
        }
        profile.requireLink(u.profileId(), customerId);
        if (value == null) {
            return;
        }
        if (!(value instanceof List<?> rows) || rows.size() > 20) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "施術履歴は20件以内で入力してください");
        }
        for (Object row : rows) {
            if (!(row instanceof Map<?, ?> map)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "施術履歴の形式が正しくありません");
            }
            Entry entry = validate(map);
            insert(u, customerId, entry, false);
        }
    }

    public List<Map<String, Object>> forAnalysis(long customerId) {
        return jdbc.queryForList("""
                select treatment_type as type, to_char(treatment_date, 'YYYY-MM-DD') as date,
                       times_performed as count, notes, customer_entered as "customerEntered"
                from customer_treatment_histories where customer_id = ?
                order by treatment_date desc, history_id desc""", customerId);
    }

    public boolean customerHasHistory(long customerId) {
        Integer count = jdbc.queryForObject("""
                select count(*) from customer_treatment_histories
                where customer_id = ? and customer_entered = true""", Integer.class, customerId);
        return count != null && count > 0;
    }

    private void authorizeRead(CurrentUser u, long customerId) {
        if (u.isSalon()) {
            throw ApiException.forbidden();
        }
        if (u.isHairdresser()) {
            profile.requireLink(u.profileId(), customerId);
        } else if (u.profileId() != customerId) {
            throw ApiException.forbidden();
        }
    }

    private long insert(CurrentUser u, long customerId, Entry entry, boolean customerEntered) {
        return jdbc.queryForObject("""
                insert into customer_treatment_histories
                    (customer_id, treatment_type, treatment_date, times_performed, notes, created_by_user_id, customer_entered)
                values (?, ?, ?, ?, ?, ?, ?) returning history_id""", Long.class,
                customerId, entry.type(), Date.valueOf(entry.date()), entry.count(), entry.notes(), u.userId(), customerEntered);
    }

    private Entry validate(Map<?, ?> body) {
        Object rawType = body.get("type");
        String type = rawType == null ? "" : rawType.toString().trim();
        if (!TYPES.contains(type)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "施術内容を選択してください");
        }
        Object rawDate = body.get("date");
        LocalDate date;
        try {
            date = LocalDate.parse(rawDate == null ? "" : rawDate.toString());
        } catch (DateTimeParseException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "施術日を正しく入力してください");
        }
        if (date.isAfter(LocalDate.now())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "施術日は今日以前の日付を入力してください");
        }
        Object rawCount = body.get("count");
        if (!(rawCount instanceof Number n) || n.doubleValue() != n.intValue() || n.intValue() < 1 || n.intValue() > 100) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "回数は1〜100回で入力してください");
        }
        Object rawNotes = body.get("notes");
        String notes = rawNotes == null ? "" : rawNotes.toString().trim();
        if (notes.length() > 300) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "補足は300文字以内で入力してください");
        }
        return new Entry(type, date, n.intValue(), notes);
    }

    private record Entry(String type, LocalDate date, int count, String notes) {
    }
}
