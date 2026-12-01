package jp.hairia.product.service;

import jp.hairia.common.config.CurrentUser;
import jp.hairia.common.exception.ApiException;
import jp.hairia.system.service.AuditService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

import static jp.hairia.common.validation.Body.str;

/** カラー剤などの施術用製品マスタ。 */
@Service
public class ProductService {
    private static final List<String> TYPES = List.of("COLOR", "OXIDIZER", "BLEACH", "TREATMENT", "OTHER");
    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public ProductService(JdbcTemplate jdbc, AuditService audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    public List<Map<String, Object>> list() {
        return jdbc.queryForList("select product_id as id, product_name as name, coalesce(manufacturer, '') as maker, product_type as type from treatment_products order by product_type, product_name");
    }

    public Map<String, Object> add(CurrentUser u, Map<String, Object> b) {
        if (!u.isHairdresser()) {
            throw ApiException.forbidden();
        }
        String name = str(b, "name");
        String type = TYPES.contains(str(b, "type")) ? str(b, "type") : "OTHER";
        if (name.isEmpty() || name.length() > 150) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "製品名を150文字以内で入力してください");
        }
        Long id = jdbc.queryForObject("insert into treatment_products(product_name, manufacturer, product_type) values(?, ?, ?) returning product_id",
                Long.class, name, str(b, "maker").isEmpty() ? null : str(b, "maker"), type);
        audit.log(u.userId(), "カラー剤を追加: " + name);
        return Map.of("id", id);
    }
}
