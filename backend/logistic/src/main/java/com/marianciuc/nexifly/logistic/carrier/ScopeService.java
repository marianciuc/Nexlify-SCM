package com.marianciuc.nexifly.logistic.carrier;

import java.math.RoundingMode;

import com.marianciuc.nexifly.logistic.config.LogisticsProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Builds the {@link ScopeView} of an already resolved {@link CarrierScope}. Two plain queries on the carrier's own
 * rows instead of entity repositories: slice {@code carrier} must not depend on {@code domain} ({@code domain ->
 * common -> carrier}), and the carrier id in both comes from the scope.
 */
@Service
public class ScopeService {

    private final JdbcTemplate jdbc;
    private final LogisticsProperties props;

    public ScopeService(JdbcTemplate jdbc, LogisticsProperties props) {
        this.jdbc = jdbc;
        this.props = props;
    }

    @Transactional(readOnly = true)
    public ScopeView view(CarrierScope scope) {
        String name = jdbc.query("""
                SELECT company_name FROM pickup_points WHERE owner_company_id = ? ORDER BY code LIMIT 1""",
                (rs, n) -> rs.getString(1), scope.carrierId()).stream().findFirst().orElse(null);
        Long active = jdbc.queryForObject("""
                SELECT count(*) FROM vehicles WHERE carrier_company_id = ? AND status <> 'RETIRED'""",
                Long.class, scope.carrierId());
        String price = props.partner().pricePerVehicle().setScale(2, RoundingMode.HALF_UP).toPlainString();
        return new ScopeView(scope.kind().name(), scope.carrierId().toString(), name,
                new ScopeView.ModuleView(true), active == null ? 0 : active, price);
    }
}
