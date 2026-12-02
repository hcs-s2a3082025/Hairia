package jp.hairia.reservation.service;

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

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static jp.hairia.common.validation.Body.id;
import static jp.hairia.common.validation.Body.str;

@Service
public class ReservationService {
    private static final Set<String> MENUS = Set.of("カット", "カラー", "パーマ", "縮毛矯正", "トリートメント", "相談のみ");
    @Autowired
    private NotificationService notify;

    private final JdbcTemplate jdbc;
    private final ProfileService profile;
    private final AuditService audit;

    public ReservationService(JdbcTemplate jdbc, ProfileService profile, AuditService audit) {
        this.jdbc = jdbc;
        this.profile = profile;
        this.audit = audit;
    }

    public List<Map<String, Object>> list(CurrentUser u) {
        return jdbc.queryForList("""
                select r.reservation_id as id, r.customer_id as c, r.hairdresser_id as s,
                       customer.display_name as "customerName", stylist.display_name as "stylistName",
                       to_char(r.reserved_at, 'YYYY/MM/DD HH24:MI') as d,
                       case r.reservation_status when 'CANCELLED' then 'キャンセル' else '予約確定' end as st,
                       coalesce(r.menu_description, '') as menu
                from reservations r
                join customers customer on customer.customer_id = r.customer_id
                join hairdressers stylist on stylist.hairdresser_id = r.hairdresser_id
                where %s = ? order by r.reserved_at""".formatted(u.isSalon() ? "r.salon_id" : u.isHairdresser() ? "r.hairdresser_id" : "r.customer_id"),
                u.profileId());
    }

    @Transactional
    public void create(CurrentUser u, Map<String, Object> b) {
        if (u.isHairdresser() || u.isSalon()) {
            throw ApiException.forbidden();
        }
        long hid = id(b, "stylistId");
        String slot = str(b, "slot");
        LocalDateTime reservedAt;
        try {
            reservedAt = LocalDateTime.parse(slot);
        } catch (DateTimeParseException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "予約日時の形式が正しくありません");
        }
        if (!reservedAt.isAfter(LocalDateTime.now()) || reservedAt.getSecond() != 0 || reservedAt.getNano() != 0
                || reservedAt.getMinute() % 10 != 0 || reservedAt.getHour() < 9
                || reservedAt.getHour() > 18 || (reservedAt.getHour() == 18 && reservedAt.getMinute() != 0)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "予約日時は本日以降の10分単位（9:00〜18:00）で指定してください");
        }
        String menu = str(b, "menu");
        if (!MENUS.contains(menu)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "予約内容を選択してください");
        }
        String note = str(b, "note");
        if (note.length() > 300) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "予約の要望は300文字以内で入力してください");
        }
        String description = note.isEmpty() ? menu : menu + "：" + note;
        profile.requireLink(hid, u.profileId());
        int n = jdbc.update("""
                insert into reservations(customer_id, hairdresser_id, salon_id, reserved_at, reservation_status, menu_description)
                select ?, h.hairdresser_id, h.salon_id, ?::timestamp, 'CONFIRMED', ?
                from hairdressers h where h.hairdresser_id = ? and h.salon_id is not null""",
                u.profileId(), slot, description, hid);
        if (n == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "予約できる店舗が設定されていません");
        }
        audit.log(u.userId(), "予約");
        notify.toPartner(u, hid, "RESERVATION", "新しい予約が入りました", slot.replace("T", " ") + "・" + description);
    }

    @Transactional
    public void cancel(CurrentUser u, long id) {
        int n = jdbc.update("update reservations set reservation_status = 'CANCELLED' where reservation_id = ? and "
                + (u.isSalon() ? "salon_id" : u.isHairdresser() ? "hairdresser_id" : "customer_id") + " = ?", id, u.profileId());
        if (n == 0) {
            throw ApiException.forbidden();
        }
        audit.log(u.userId(), "予約キャンセル");
    }
}
