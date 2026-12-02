package jp.hairia.salon.service;

import jp.hairia.common.config.CurrentUser;
import jp.hairia.common.exception.ApiException;
import jp.hairia.system.service.AuditService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static jp.hairia.common.validation.Body.str;

/** 店舗アカウントの機能。美容師アカウントの発行と所属管理を行う。 */
@Service
public class SalonService {
    private final JdbcTemplate jdbc;
    private final BCryptPasswordEncoder enc;
    private final AuditService audit;

    public SalonService(JdbcTemplate jdbc, BCryptPasswordEncoder enc, AuditService audit) {
        this.jdbc = jdbc;
        this.enc = enc;
        this.audit = audit;
    }

    /** 美容師が所属店舗を選ぶための一覧。 */
    public List<Map<String, Object>> salons() {
        return jdbc.queryForList("select salon_id as id, salon_name as n, coalesce(address, '') as addr, coalesce(avatar_uri, '') as av from salons order by salon_name");
    }

    public List<Map<String, Object>> stylists(CurrentUser u) {
        requireSalon(u);
        return jdbc.queryForList("""
                select h.hairdresser_id as id, h.display_name as n, us.email as email, coalesce(h.avatar_uri, '') as av
                from hairdressers h join users us on us.user_id = h.user_id
                where h.salon_id = ? and us.account_status = 'ACTIVE' order by h.hairdresser_id""", u.profileId());
    }

    public List<Map<String, Object>> customers(CurrentUser u) {
        requireSalon(u);
        return jdbc.queryForList("""
                select c.customer_id as id, c.display_name as n, coalesce(c.gender, '') as g,
                       coalesce(c.avatar_uri, '') as av,
                       string_agg(distinct h.display_name, ', ' order by h.display_name) as "stylistNames"
                from customers c
                join users customer_user on customer_user.user_id = c.user_id and customer_user.account_status = 'ACTIVE'
                join customer_links link on link.customer_id = c.customer_id and link.link_status = 'ACTIVE'
                join hairdressers h on h.hairdresser_id = link.hairdresser_id and h.salon_id = ?
                group by c.customer_id, c.display_name, c.gender, c.avatar_uri
                order by c.display_name, c.customer_id""", u.profileId());
    }

    @Transactional
    public void addStylist(CurrentUser u, Map<String, Object> b) {
        requireSalon(u);
        String name = str(b, "name");
        String email = str(b, "email").toLowerCase();
        String pw = str(b, "password");
        if (name.isEmpty() || !email.contains("@") || pw.length() < 8) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "表示名・メールアドレス・8文字以上のパスワードを入力してください");
        }
        Integer n = jdbc.queryForObject("select count(*) from users where email = ?", Integer.class, email);
        if (n != null && n > 0) {
            throw new ApiException(HttpStatus.CONFLICT, "このメールアドレスは既に登録されています");
        }
        Long uid = jdbc.queryForObject("insert into users(email, password_hash, user_type, account_status) values(?, ?, 'HAIRDRESSER', 'ACTIVE') returning user_id",
                Long.class, email, enc.encode(pw));
        jdbc.update("insert into hairdressers(user_id, salon_id, display_name) values(?, ?, ?)", uid, u.profileId(), name);
        audit.log(u.userId(), "美容師アカウントを追加: " + name);
    }

    @Transactional
    public void removeStylist(CurrentUser u, long hairdresserId) {
        requireSalon(u);
        int n = jdbc.update("update hairdressers set salon_id = null where hairdresser_id = ? and salon_id = ?", hairdresserId, u.profileId());
        if (n == 0) {
            throw new ApiException(HttpStatus.NOT_FOUND, "所属している美容師が見つかりません");
        }
        audit.log(u.userId(), "美容師を所属から外した");
    }

    private void requireSalon(CurrentUser u) {
        if (!u.isSalon()) {
            throw ApiException.forbidden();
        }
    }
}
