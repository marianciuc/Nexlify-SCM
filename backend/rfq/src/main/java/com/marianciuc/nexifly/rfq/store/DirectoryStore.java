package com.marianciuc.nexifly.rfq.store;

import com.marianciuc.nexifly.rfq.domain.Directory.Company;
import com.marianciuc.nexifly.rfq.domain.Directory.Offer;
import com.marianciuc.nexifly.rfq.domain.Directory.Product;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Read models of companies, master products and seller offers (fed by other services' events). */
@Repository
public class DirectoryStore {

    private final NamedParameterJdbcTemplate jdbc;
    private final JsonMapper mapper;

    public DirectoryStore(NamedParameterJdbcTemplate jdbc, JsonMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    // ------------------------------------------------------------------ companies

    public Optional<Company> company(UUID id) {
        List<Company> rows = jdbc.query("SELECT * FROM companies WHERE id = :id", new MapSqlParameterSource("id", id),
                companyMapper());
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public Company companyOrUnknown(UUID id) {
        return company(id).orElseGet(() -> Company.unknown(id));
    }

    public Map<UUID, Company> companies(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return jdbc.query("SELECT * FROM companies WHERE id IN (:ids)", new MapSqlParameterSource("ids", ids),
                companyMapper()).stream().collect(Collectors.toMap(Company::id, Function.identity()));
    }

    public List<Company> sellers() {
        return jdbc.query("SELECT * FROM companies WHERE seller AND NOT blocked ORDER BY name", companyMapper());
    }

    /** Upsert from user-events; only non-null arguments overwrite the stored values. */
    public void upsertCompany(UUID id, String name, String legalName, String city, String nip, Boolean buyer,
                              Boolean seller, Boolean verified, Boolean blocked) {
        jdbc.update("""
                INSERT INTO companies (id, name, legal_name, city, nip, buyer, seller, verified, blocked, updated_at)
                VALUES (:id, COALESCE(:name, ''), :legal, :city, :nip, COALESCE(:buyer, FALSE), COALESCE(:seller, FALSE),
                        COALESCE(:verified, FALSE), COALESCE(:blocked, FALSE), now())
                ON CONFLICT (id) DO UPDATE SET
                    name = CASE WHEN :name IS NULL OR :name = '' THEN companies.name ELSE :name END,
                    legal_name = COALESCE(:legal, companies.legal_name),
                    city = COALESCE(:city, companies.city),
                    nip = COALESCE(:nip, companies.nip),
                    buyer = COALESCE(:buyer, companies.buyer),
                    seller = COALESCE(:seller, companies.seller),
                    verified = COALESCE(:verified, companies.verified),
                    blocked = COALESCE(:blocked, companies.blocked),
                    updated_at = now()
                """, new MapSqlParameterSource().addValue("id", id).addValue("name", name).addValue("legal", legalName)
                .addValue("city", city).addValue("nip", nip).addValue("buyer", buyer).addValue("seller", seller)
                .addValue("verified", verified).addValue("blocked", blocked));
    }

    public void updateReliability(UUID companyId, BigDecimal score) {
        jdbc.update("""
                INSERT INTO companies (id, name, seller, reliability) VALUES (:id, '', TRUE, :score)
                ON CONFLICT (id) DO UPDATE SET reliability = :score, updated_at = now()
                """, new MapSqlParameterSource().addValue("id", companyId).addValue("score", score));
    }

    private RowMapper<Company> companyMapper() {
        return (rs, i) -> new Company(rs.getObject("id", UUID.class), rs.getString("name"),
                rs.getString("legal_name"), rs.getString("city"), rs.getString("nip"), rs.getBoolean("buyer"),
                rs.getBoolean("seller"), rs.getBoolean("verified"), rs.getBoolean("blocked"),
                dbl(rs, "reliability"), dbl(rs, "on_time_pct"), dbl(rs, "claims_pct"), dbl(rs, "lead_time_days"),
                rs.getBoolean("quotes_descriptive"),
                mapper.readValue(rs.getString("categories"), new TypeReference<List<String>>() {
                }), rs.getString("location_id"), rs.getString("location_name"), rs.getString("location_address"),
                rs.getString("location_city"));
    }

    private static Double dbl(ResultSet rs, String column) throws SQLException {
        BigDecimal value = rs.getBigDecimal(column);
        return value == null ? null : value.doubleValue();
    }

    // ------------------------------------------------------------------ products

    public Map<UUID, Product> products(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return jdbc.query("SELECT * FROM catalog_products WHERE id IN (:ids)", new MapSqlParameterSource("ids", ids),
                (rs, i) -> new Product(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("gtin"),
                        rs.getString("category"), rs.getString("unit"), rs.getString("status")))
                .stream().collect(Collectors.toMap(Product::id, Function.identity()));
    }

    public void upsertProduct(UUID id, String name, String gtin, String category, String unit, String status) {
        jdbc.update("""
                INSERT INTO catalog_products (id, name, gtin, category, unit, status, updated_at)
                VALUES (:id, COALESCE(:name, ''), :gtin, :category, :unit, :status, now())
                ON CONFLICT (id) DO UPDATE SET name = COALESCE(:name, catalog_products.name),
                    gtin = COALESCE(:gtin, catalog_products.gtin), category = COALESCE(:category, catalog_products.category),
                    unit = COALESCE(:unit, catalog_products.unit), status = COALESCE(:status, catalog_products.status),
                    updated_at = now()
                """, new MapSqlParameterSource().addValue("id", id).addValue("name", name).addValue("gtin", gtin)
                .addValue("category", category).addValue("unit", unit).addValue("status", status));
    }

    /** MasterProductMerged: offers of the merged product now point at the surviving one. */
    public void mergeProduct(UUID from, UUID into) {
        MapSqlParameterSource p = new MapSqlParameterSource().addValue("from", from).addValue("into", into);
        jdbc.update("UPDATE seller_offers SET master_product_id = :into WHERE master_product_id = :from", p);
        jdbc.update("UPDATE catalog_products SET status = 'MERGED' WHERE id = :from", p);
    }

    // ------------------------------------------------------------------ offers

    public Map<UUID, Offer> offers(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return jdbc.query("SELECT * FROM seller_offers WHERE id IN (:ids)", new MapSqlParameterSource("ids", ids),
                offerMapper()).stream().collect(Collectors.toMap(Offer::id, Function.identity()));
    }

    public List<Offer> offersOfSeller(UUID sellerCompanyId) {
        return jdbc.query("SELECT * FROM seller_offers WHERE seller_company_id = :s",
                new MapSqlParameterSource("s", sellerCompanyId), offerMapper());
    }

    public List<Offer> offersOfProducts(Collection<UUID> productIds) {
        if (productIds.isEmpty()) {
            return List.of();
        }
        return jdbc.query("SELECT * FROM seller_offers WHERE master_product_id IN (:ids)",
                new MapSqlParameterSource("ids", productIds), offerMapper());
    }

    public List<Offer> allActiveOffers() {
        return jdbc.query("SELECT * FROM seller_offers WHERE status = 'ACTIVE'", offerMapper());
    }

    /** Top-level category labels of the products a seller offers (board scope "my categories"). */
    public List<String> sellerCategories(UUID sellerCompanyId) {
        return jdbc.queryForList("""
                SELECT DISTINCT p.category FROM seller_offers o JOIN catalog_products p ON p.id = o.master_product_id
                 WHERE o.seller_company_id = :s AND o.status = 'ACTIVE' AND p.category IS NOT NULL
                """, new MapSqlParameterSource("s", sellerCompanyId), String.class);
    }

    public void upsertOffer(UUID id, UUID sellerCompanyId, UUID masterProductId, String sku, String status,
                            BigDecimal netPrice, BigDecimal unitCost, Integer leadTimeDays, Integer moq,
                            Integer orderMultiple) {
        jdbc.update("""
                INSERT INTO seller_offers (id, seller_company_id, master_product_id, sku, status, net_price, unit_cost,
                                           lead_time_days, moq, order_multiple, updated_at)
                VALUES (:id, :seller, :product, :sku, COALESCE(:status, 'ACTIVE'), :price, :cost, :lead, :moq, :multiple, now())
                ON CONFLICT (id) DO UPDATE SET seller_company_id = :seller,
                    master_product_id = COALESCE(:product, seller_offers.master_product_id),
                    sku = COALESCE(:sku, seller_offers.sku), status = COALESCE(:status, seller_offers.status),
                    net_price = COALESCE(:price, seller_offers.net_price),
                    unit_cost = COALESCE(:cost, seller_offers.unit_cost),
                    lead_time_days = COALESCE(:lead, seller_offers.lead_time_days),
                    moq = COALESCE(:moq, seller_offers.moq),
                    order_multiple = COALESCE(:multiple, seller_offers.order_multiple), updated_at = now()
                """, new MapSqlParameterSource().addValue("id", id).addValue("seller", sellerCompanyId)
                .addValue("product", masterProductId).addValue("sku", sku).addValue("status", status)
                .addValue("price", netPrice).addValue("cost", unitCost).addValue("lead", leadTimeDays)
                .addValue("moq", moq).addValue("multiple", orderMultiple));
    }

    private static RowMapper<Offer> offerMapper() {
        return (rs, i) -> new Offer(rs.getObject("id", UUID.class), rs.getObject("seller_company_id", UUID.class),
                rs.getObject("master_product_id", UUID.class), rs.getString("sku"), rs.getString("status"),
                rs.getBigDecimal("net_price"), rs.getBigDecimal("unit_cost"),
                (Integer) rs.getObject("lead_time_days"), (Integer) rs.getObject("moq"),
                (Integer) rs.getObject("order_multiple"));
    }
}
