package db.seed;

import com.marianciuc.nexifly.rfq.domain.Award;
import com.marianciuc.nexifly.rfq.domain.Bid;
import com.marianciuc.nexifly.rfq.domain.Cents;
import com.marianciuc.nexifly.rfq.domain.Counter;
import com.marianciuc.nexifly.rfq.domain.DeliveryEstimator;
import com.marianciuc.nexifly.rfq.domain.Rfq;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Dev-only demo data (profile {@code local}, location {@code classpath:db/seed}): the shared demo tenants, the
 * catalog projection mirrored from the inventory seed (same master-product / offer ids) and six tenders covering
 * every screen state — draft, open board, closed for comparison, negotiation with an open counter-offer, awarded
 * with orders. A Java migration so the JSONB documents are produced by the same domain classes as the service;
 * dates are relative to the migration time.
 */
public class V900__Rfq_demo_seed extends BaseJavaMigration {

    static final UUID BALTYK = id("00000000-0000-0000-0000-000000000010");
    static final UUID AGROPOL = id("00000000-0000-0000-0000-000000000020");
    static final UUID MEGATRADE = id("00000000-0000-0000-0000-000000000030");
    static final ZoneId WARSAW = ZoneId.of("Europe/Warsaw");

    private final JsonMapper mapper = JsonMapper.builder().build();
    private Instant now;
    private Connection c;

    @Override
    public void migrate(Context context) throws Exception {
        c = context.getConnection();
        now = Instant.now().truncatedTo(ChronoUnit.MINUTES);
        companies();
        catalog();
        closedForComparison();
        openOnBoard();
        negotiating();
        awarded();
        draft();
        publicWithBid();
        exec("INSERT INTO rfq_numbers (prefix, last) VALUES ('ZO/2026/11/', 30), ('ZO/2026/10/', 11) "
                + "ON CONFLICT (prefix) DO UPDATE SET last = GREATEST(rfq_numbers.last, EXCLUDED.last)");
    }

    // ------------------------------------------------------------------ directory

    private void companies() throws SQLException {
        exec("""
                INSERT INTO companies (id, name, legal_name, city, nip, buyer, seller, verified, blocked, reliability,
                                       on_time_pct, claims_pct, lead_time_days, quotes_descriptive, categories,
                                       location_id, location_name, location_address, location_city) VALUES
                ('00000000-0000-0000-0000-000000000001', 'Nexlify Platform', 'Nexlify sp. z o.o.', 'Szczecin', '5250000001',
                  FALSE, FALSE, TRUE, FALSE, NULL, NULL, NULL, NULL, FALSE, '[]', NULL, NULL, NULL, NULL),
                ('00000000-0000-0000-0000-000000000010', 'Hurtownia Bałtyk', 'Hurtownia Bałtyk sp. z o.o.', 'Gdynia', '5860000010',
                  TRUE, FALSE, TRUE, FALSE, NULL, NULL, NULL, NULL, FALSE, '[]', 'loc-main', 'Magazyn główny',
                  'ul. Hutnicza 12', '81-061 Gdynia'),
                ('00000000-0000-0000-0000-000000000020', 'Agro-Pol', 'Agro-Pol sp. z o.o.', 'Szczecin', '8510000020',
                  FALSE, TRUE, TRUE, FALSE, 92.0, 96.5, 0.8, 2.1, TRUE, '["Opakowania","Chemia profesjonalna","BHP"]',
                  'loc-main', 'Magazyn Szczecin', 'ul. Gdańska 14', '70-660 Szczecin'),
                ('00000000-0000-0000-0000-000000000030', 'Mega-Trade', 'Mega-Trade S.A.', 'Poznań', '7770000030',
                  TRUE, TRUE, TRUE, FALSE, 88.0, 93.0, 1.4, 2.8, TRUE, '["Opakowania"]',
                  'loc-mt-main', 'Magazyn Poznań', 'ul. Głogowska 210', '60-104 Poznań')
                ON CONFLICT (id) DO NOTHING
                """);
    }

    private void catalog() throws SQLException {
        exec("""
                INSERT INTO catalog_products (id, name, gtin, category, unit, status) VALUES
                ('20000000-0000-0000-0000-000000000001', 'Folia stretch 23 µm, 500 mm, 2,4 kg', '5901234123457', 'Opakowania › Folie', 'szt.', 'ACTIVE'),
                ('20000000-0000-0000-0000-000000000002', 'Taśma pakowa 48 mm × 66 m, brązowa', '5901234567012', 'Opakowania › Taśmy', 'szt.', 'ACTIVE'),
                ('20000000-0000-0000-0000-000000000003', 'Karton klapowy 600×400×400 mm, 5W', '5905513002217', 'Opakowania › Kartony', 'szt.', 'ACTIVE'),
                ('20000000-0000-0000-0000-000000000004', 'Paleta EUR EPAL 1200×800', '5900000120086', 'Opakowania › Palety', 'szt.', 'ACTIVE'),
                ('20000000-0000-0000-0000-000000000005', 'Rękawice nitrylowe M, 100 szt.', '5906660102231', 'BHP › Rękawice', 'szt.', 'ACTIVE'),
                ('20000000-0000-0000-0000-000000000006', 'Środek czyszczący ChemPol Pro 5 l', '5907712000418', 'Chemia profesjonalna › Środki czyszczące', 'szt.', 'PROVISIONAL'),
                ('20000000-0000-0000-0000-000000000007', 'ChemPol Odtłuszczacz przemysłowy Pro 10 l', '5907712000531', 'Chemia profesjonalna › Odtłuszczacze', 'szt.', 'ACTIVE'),
                ('20000000-0000-0000-0000-000000000009', 'Folia bąbelkowa 1 m × 100 m', '5901234999012', 'Opakowania › Folie', 'szt.', 'ACTIVE'),
                ('20000000-0000-0000-0000-000000000010', 'Środek do mycia podłóg ChemPol 5 l', '5907712000470', 'Chemia profesjonalna › Środki czyszczące', 'szt.', 'ACTIVE'),
                ('20000000-0000-0000-0000-000000000011', 'Narożniki kartonowe 50×50 mm', '5901234567206', 'Opakowania › Zabezpieczenia', 'szt.', 'ACTIVE'),
                ('20000000-0000-0000-0000-000000000012', 'Folia stretch 20 µm, 500 mm, 2,2 kg', '5901234123440', 'Opakowania › Folie', 'szt.', 'ACTIVE'),
                ('20000000-0000-0000-0000-000000000014', 'Folia stretch 23 µm, 450 mm, 2,2 kg', '5901234123464', 'Opakowania › Folie', 'szt.', 'ACTIVE'),
                ('20000000-0000-0000-0000-000000000015', 'Rękawice nitrylowe L, 100 szt.', '5906660102248', 'BHP › Rękawice', 'szt.', 'ACTIVE')
                ON CONFLICT (id) DO NOTHING
                """);
        exec("""
                INSERT INTO seller_offers (id, seller_company_id, master_product_id, sku, status, net_price, unit_cost, lead_time_days) VALUES
                ('30000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000020', '20000000-0000-0000-0000-000000000001', 'FS-23-500', 'ACTIVE', 24.90, 14.80, 2),
                ('30000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000030', '20000000-0000-0000-0000-000000000001', 'MT-FS23-500', 'ACTIVE', 17.60, 12.10, 1),
                ('30000000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-000000000030', '20000000-0000-0000-0000-000000000002', 'TP-48-66', 'ACTIVE', 2.90, 1.62, 1),
                ('30000000-0000-0000-0000-000000000004', '00000000-0000-0000-0000-000000000020', '20000000-0000-0000-0000-000000000002', 'TP-48-66', 'ACTIVE', 2.95, 1.98, 2),
                ('30000000-0000-0000-0000-000000000005', '00000000-0000-0000-0000-000000000030', '20000000-0000-0000-0000-000000000003', 'KK-640-5W', 'ACTIVE', 5.40, 3.10, 1),
                ('30000000-0000-0000-0000-000000000006', '00000000-0000-0000-0000-000000000030', '20000000-0000-0000-0000-000000000004', 'PAL-EUR-EPAL', 'ACTIVE', 68.00, 49.00, 2),
                ('30000000-0000-0000-0000-000000000007', '00000000-0000-0000-0000-000000000020', '20000000-0000-0000-0000-000000000005', 'RN-M-100', 'ACTIVE', 23.90, 15.20, 2),
                ('30000000-0000-0000-0000-000000000008', '00000000-0000-0000-0000-000000000020', '20000000-0000-0000-0000-000000000006', 'CP-PRO-5', 'ACTIVE', 38.50, 24.60, 2),
                ('30000000-0000-0000-0000-000000000009', '00000000-0000-0000-0000-000000000020', '20000000-0000-0000-0000-000000000007', 'CP-ODT-10', 'ACTIVE', 71.00, 47.00, 2),
                ('30000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000020', '20000000-0000-0000-0000-000000000010', 'CP-FL-5', 'ACTIVE', 29.90, 28.70, 2),
                ('30000000-0000-0000-0000-000000000011', '00000000-0000-0000-0000-000000000020', '20000000-0000-0000-0000-000000000011', 'NO-50-1000', 'PAUSED', 0.42, 0.31, 3),
                ('30000000-0000-0000-0000-000000000012', '00000000-0000-0000-0000-000000000020', '20000000-0000-0000-0000-000000000012', 'FS-20-500', 'ACTIVE', 21.50, 13.90, 2),
                ('30000000-0000-0000-0000-000000000013', '00000000-0000-0000-0000-000000000030', '20000000-0000-0000-0000-000000000014', 'FS-23-450', 'ACTIVE', 19.90, 12.80, 1)
                ON CONFLICT (id) DO NOTHING
                """);
    }

    // ------------------------------------------------------------------ tenders

    /** ZO/2026/11/0018 — deadline passed: comparison, counter-offer and a per-line award are possible. */
    private void closedForComparison() throws SQLException {
        Rfq r = rfq("a0000000-0000-0000-0000-000000000018", "ZO/2026/11/0018", "Opakowania na grudzień 2026", BALTYK,
                Rfq.CLOSED, now.minus(Duration.ofHours(2)), now.minus(Duration.ofDays(6)));
        r.setInvitedSellerIds(new ArrayList<>(List.of(AGROPOL.toString(), MEGATRADE.toString())));
        r.setLines(new ArrayList<>(List.of(
                line("0018-1", "Folia stretch 23 µm, 500 mm, 2,4 kg", "20000000-0000-0000-0000-000000000001", "5901234123457", "Opakowania › Folie", 400, "17.50", 2, "17.60"),
                line("0018-2", "Taśma pakowa 48 mm × 66 m, brązowa", "20000000-0000-0000-0000-000000000002", "5901234567012", "Opakowania › Taśmy", 720, "2.60", 2, "2.90"),
                line("0018-3", "Karton klapowy 600×400×400 mm, 5W", "20000000-0000-0000-0000-000000000003", "5905513002217", "Opakowania › Kartony", 600, "4.90", 1, "5.40"),
                descriptive("0018-4", "Narożniki ochronne 50×50 mm", "Narożnik kartonowy 50×50 mm, dł. 1000 mm, min. 3 mm ścianki", "Opakowania › Zabezpieczenia", 3000, "0.45"))));
        r.setReachCount(2);
        r.getQuestions().add(question("q-0018-1", null, "Dostawa na rampę czy pod drzwi?", "Agro-Pol", AGROPOL,
                now.minus(Duration.ofDays(4)), "Rampa nr 2, 7:00–15:00", now.minus(Duration.ofDays(3))));
        r.getQuestions().add(question("q-0018-2", "0018-1", "Czy dopuszczacie folię 20 µm?", "Mega-Trade", MEGATRADE,
                now.minus(Duration.ofDays(2)), null, null));
        insert(r);
        Instant validUntil = r.getDeadline().plus(Duration.ofDays(9));
        Bid agro = bid("b0000000-0000-0000-0000-000000000181", r, AGROPOL, "Szczecin", Bid.SUBMITTED,
                now.minus(Duration.ofDays(3)), validUntil, "Wysyłka paletowa, 3 palety EUR.", List.of(
                        bidLine("0018-1", "Folia stretch 23 µm, 500 mm, 2,4 kg", "30000000-0000-0000-0000-000000000001", "20000000-0000-0000-0000-000000000001", "17.00", 400, 3),
                        bidLine("0018-2", "Taśma pakowa 48 mm × 66 m, brązowa", "30000000-0000-0000-0000-000000000004", "20000000-0000-0000-0000-000000000002", "2.55", 720, 3),
                        skipped("0018-3", "Karton klapowy 600×400×400 mm, 5W"),
                        bidLine("0018-4", "Narożniki kartonowe 50×50 mm", "30000000-0000-0000-0000-000000000011", "20000000-0000-0000-0000-000000000011", "0.42", 3000, 5)));
        saveBid(agro);
        Bid mega = bid("b0000000-0000-0000-0000-000000000182", r, MEGATRADE, "Poznań", Bid.SUBMITTED,
                now.minus(Duration.ofDays(2)), validUntil, "", List.of(
                        bidLine("0018-1", "Folia stretch 23 µm, 500 mm, 2,4 kg", "30000000-0000-0000-0000-000000000002", "20000000-0000-0000-0000-000000000001", "17.60", 400, 1),
                        bidLine("0018-2", "Taśma pakowa 48 mm × 66 m, brązowa", "30000000-0000-0000-0000-000000000003", "20000000-0000-0000-0000-000000000002", "2.70", 720, 1),
                        bidLine("0018-3", "Karton klapowy 600×400×400 mm, 5W", "30000000-0000-0000-0000-000000000005", "20000000-0000-0000-0000-000000000003", "4.80", 600, 2),
                        skipped("0018-4", "Narożniki ochronne 50×50 mm")));
        saveBid(mega);
    }

    /** ZO/2026/11/0021 — open, Agro-Pol invited, target price visible: the seller board and the bid form. */
    private void openOnBoard() throws SQLException {
        Rfq r = rfq("a0000000-0000-0000-0000-000000000021", "ZO/2026/11/0021", "Chemia i BHP — I kwartał 2027", BALTYK,
                Rfq.PUBLISHED, now.plus(Duration.ofDays(3)).plus(Duration.ofHours(2)), now.minus(Duration.ofDays(1)));
        r.setTargetPriceVisible(true);
        r.setInvitedSellerIds(new ArrayList<>(List.of(AGROPOL.toString())));
        r.setLines(new ArrayList<>(List.of(
                line("0021-1", "Środek czyszczący ChemPol Pro 5 l", "20000000-0000-0000-0000-000000000006", "5907712000418", "Chemia profesjonalna › Środki czyszczące", 60, "37.00", 1, "38.50"),
                line("0021-2", "Rękawice nitrylowe M, 100 szt.", "20000000-0000-0000-0000-000000000005", "5906660102231", "BHP › Rękawice", 50, "22.00", 1, "23.90"),
                descriptive("0021-3", "Płyn do naczyń 5 l", "Koncentrat, pH neutralne, kanister 5 l", "Chemia profesjonalna › Środki czyszczące", 30, "18.00"))));
        r.setCategory("Chemia profesjonalna");
        r.setReachCount(1);
        insert(r);
    }

    /** ZO/2026/11/0016 — Mega-Trade negotiates with Agro-Pol: the open counter-offer of SCR-220/221. */
    private void negotiating() throws SQLException {
        Rfq r = rfq("a0000000-0000-0000-0000-000000000016", "ZO/2026/11/0016", "Folia i taśmy — magazyn Poznań", MEGATRADE,
                Rfq.NEGOTIATING, now.minus(Duration.ofDays(1)), now.minus(Duration.ofDays(8)));
        r.setLines(new ArrayList<>(List.of(
                line("0016-1", "Folia stretch 23 µm, 500 mm, 2,4 kg", "20000000-0000-0000-0000-000000000001", "5901234123457", "Opakowania › Folie", 250, "17.00", 2, "17.60"),
                line("0016-2", "Taśma pakowa 48 mm × 66 m, brązowa", "20000000-0000-0000-0000-000000000002", "5901234567012", "Opakowania › Taśmy", 480, "2.50", 2, "2.90"))));
        r.setShortlist(new ArrayList<>(List.of(AGROPOL.toString())));
        r.setReachCount(1);
        Bid agro = bid("b0000000-0000-0000-0000-000000000161", r, AGROPOL, "Szczecin", Bid.COUNTERED,
                now.minus(Duration.ofDays(3)), r.getDeadline().plus(Duration.ofDays(10)), "", List.of(
                        bidLine("0016-1", "Folia stretch 23 µm, 500 mm, 2,4 kg", "30000000-0000-0000-0000-000000000001", "20000000-0000-0000-0000-000000000001", "17.40", 250, 2),
                        bidLine("0016-2", "Taśma pakowa 48 mm × 66 m, brązowa", "30000000-0000-0000-0000-000000000004", "20000000-0000-0000-0000-000000000002", "2.62", 480, 2)));
        Counter ctr = new Counter();
        ctr.setId(id("c0000000-0000-0000-0000-000000000016"));
        ctr.setRfqId(r.getId());
        ctr.setBidId(agro.getId());
        ctr.setSellerCompanyId(AGROPOL);
        ctr.setCreatedAt(now.minus(Duration.ofHours(8)));
        ctr.setDueAt(now.plus(Duration.ofHours(40)));
        ctr.setLines(new ArrayList<>(List.of(new Counter.Line("0016-1", "Folia stretch 23 µm, 500 mm, 2,4 kg", "17.40",
                "16.90", BigDecimal.valueOf(250), "14.800"))));
        ctr.setComment("Przy rocznym kontrakcie prosimy o 16,90 zł za folię.");
        ctr.setOtherRevenue(Cents.str(Cents.times(262, BigDecimal.valueOf(480))));
        ctr.setOtherCost(Cents.str(Cents.times(198, BigDecimal.valueOf(480))));
        agro.setCounterId(ctr.getId());
        r.setCounterId(ctr.getId());
        r.setCounterRoundUsed(true);
        insert(r);
        saveBid(agro);
        exec("INSERT INTO counters (id, rfq_id, bid_id, seller_company_id, status, due_at, created_at, doc) VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb)) ON CONFLICT DO NOTHING",
                ctr.getId(), ctr.getRfqId(), ctr.getBidId(), ctr.getSellerCompanyId(), ctr.getStatus(), ts(ctr.getDueAt()),
                ts(ctr.getCreatedAt()), json(ctr));
    }

    /** ZO/2026/10/0011 — awarded per line a month ago: two awards → two orders (seller summaries, win rate). */
    private void awarded() throws SQLException {
        Instant deadline = now.minus(Duration.ofDays(34));
        Rfq r = rfq("a0000000-0000-0000-0000-000000000011", "ZO/2026/10/0011", "Palety i folia — październik", BALTYK,
                Rfq.AWARDED, deadline, deadline.minus(Duration.ofDays(7)));
        r.setPublishedAt(deadline.minus(Duration.ofDays(6)));
        r.setDeliveryBy(deadline.plus(Duration.ofDays(9)));
        r.setMode("PerItem");
        r.setLines(new ArrayList<>(List.of(
                line("0011-1", "Paleta EUR EPAL 1200×800", "20000000-0000-0000-0000-000000000004", "5900000120086", "Opakowania › Palety", 300, "64.00", 1, "68.00"),
                line("0011-2", "Folia stretch 23 µm, 500 mm, 2,4 kg", "20000000-0000-0000-0000-000000000001", "5901234123457", "Opakowania › Folie", 200, "17.80", 2, "17.60"))));
        r.setReachCount(2);
        Bid mega = bid("b0000000-0000-0000-0000-000000000111", r, MEGATRADE, "Poznań", Bid.PARTIALLY_ACCEPTED,
                deadline.minus(Duration.ofDays(3)), deadline.plus(Duration.ofDays(10)), "", List.of(
                        bidLine("0011-1", "Paleta EUR EPAL 1200×800", "30000000-0000-0000-0000-000000000006", "20000000-0000-0000-0000-000000000004", "62.00", 300, 2),
                        bidLine("0011-2", "Folia stretch 23 µm, 500 mm, 2,4 kg", "30000000-0000-0000-0000-000000000002", "20000000-0000-0000-0000-000000000001", "17.90", 200, 1)));
        Bid agro = bid("b0000000-0000-0000-0000-000000000112", r, AGROPOL, "Szczecin", Bid.PARTIALLY_ACCEPTED,
                deadline.minus(Duration.ofDays(2)), deadline.plus(Duration.ofDays(10)), "", List.of(
                        skipped("0011-1", "Paleta EUR EPAL 1200×800"),
                        bidLine("0011-2", "Folia stretch 23 µm, 500 mm, 2,4 kg", "30000000-0000-0000-0000-000000000001", "20000000-0000-0000-0000-000000000001", "17.20", 200, 2)));
        agro.setStatus(Bid.ACCEPTED);
        Award a1 = award("d0000000-0000-0000-0000-000000000111", r, mega, "ZAM/2026/10/0098",
                "e0000000-0000-0000-0000-000000000098", List.of(mega.line("0011-1")), r.line("0011-1"));
        Award a2 = award("d0000000-0000-0000-0000-000000000112", r, agro, "ZAM/2026/10/0099",
                "e0000000-0000-0000-0000-000000000099", List.of(agro.line("0011-2")), r.line("0011-2"));
        mega.setOrderNumber(a1.getOrderNumber());
        agro.setOrderNumber(a2.getOrderNumber());
        Rfq.AwardResult result = new Rfq.AwardResult();
        result.setAt(deadline.plus(Duration.ofHours(20)));
        result.setMode("PerItem");
        result.setAwardIds(new ArrayList<>(List.of(a1.getId().toString(), a2.getId().toString())));
        result.setTotalNet(Cents.str(Cents.of(a1.getGoodsNet()) + Cents.of(a1.getDeliveryNet())
                + Cents.of(a2.getGoodsNet()) + Cents.of(a2.getDeliveryNet())));
        result.setBestWholeNet(Cents.str(Cents.times(6200, BigDecimal.valueOf(300)) + Cents.times(1790, BigDecimal.valueOf(200))
                + Cents.of(mega.getDelivery().total())));
        result.setBestWholeSeller("Mega-Trade");
        result.setTargetNet(Cents.str(Cents.times(6400, BigDecimal.valueOf(300)) + Cents.times(1780, BigDecimal.valueOf(200))));
        r.setAward(result);
        insert(r);
        saveBid(mega);
        saveBid(agro);
        saveAward(a1);
        saveAward(a2);
    }

    /** Draft of the wizard (SCR-115). */
    private void draft() throws SQLException {
        Rfq r = rfq("a0000000-0000-0000-0000-000000000027", "ZO/2026/11/0027", "Rękawice nitrylowe — kontrakt roczny", BALTYK,
                Rfq.DRAFT, now.plus(Duration.ofDays(7)), now.minus(Duration.ofHours(5)));
        r.setPublishedAt(null);
        r.setScope("PUBLIC");
        r.setLines(new ArrayList<>(List.of(
                line("0027-1", "Rękawice nitrylowe L, 100 szt.", "20000000-0000-0000-0000-000000000015", "5906660102248", "BHP › Rękawice", 1200, "17.90", 0, null))));
        r.setCategory("BHP");
        insert(r);
    }

    /** ZO/2026/11/0024 — Mega-Trade's public tender with Agro-Pol's submitted bid (prices hidden until the deadline). */
    private void publicWithBid() throws SQLException {
        Rfq r = rfq("a0000000-0000-0000-0000-000000000024", "ZO/2026/11/0024", "Środki czystości — magazyn Poznań", MEGATRADE,
                Rfq.PUBLISHED, now.plus(Duration.ofDays(5)).plus(Duration.ofHours(3)), now.minus(Duration.ofDays(2)));
        r.setScope("PUBLIC");
        r.setLines(new ArrayList<>(List.of(
                line("0024-1", "Środek czyszczący ChemPol Pro 5 l", "20000000-0000-0000-0000-000000000006", "5907712000418", "Chemia profesjonalna › Środki czyszczące", 60, "37.50", 1, "38.50"),
                line("0024-2", "Środek do mycia podłóg ChemPol 5 l", "20000000-0000-0000-0000-000000000010", "5907712000470", "Chemia profesjonalna › Środki czyszczące", 40, "29.00", 1, "29.90"))));
        r.setCategory("Chemia profesjonalna");
        r.setReachCount(1);
        insert(r);
        saveBid(bid("b0000000-0000-0000-0000-000000000241", r, AGROPOL, "Szczecin", Bid.SUBMITTED,
                now.minus(Duration.ofDays(1)), r.getDeadline().plus(Duration.ofDays(8)), "", List.of(
                        bidLine("0024-1", "Środek czyszczący ChemPol Pro 5 l", "30000000-0000-0000-0000-000000000008", "20000000-0000-0000-0000-000000000006", "38.00", 60, 2),
                        bidLine("0024-2", "Środek do mycia podłóg ChemPol 5 l", "30000000-0000-0000-0000-000000000010", "20000000-0000-0000-0000-000000000010", "30.50", 40, 2))));
    }

    // ------------------------------------------------------------------ builders

    private Rfq rfq(String id, String number, String title, UUID buyer, String status, Instant deadline, Instant createdAt) {
        Rfq r = new Rfq();
        r.setId(id(id));
        r.setNumber(number);
        r.setTitle(title);
        r.setBuyerCompanyId(buyer);
        r.setStatus(status);
        r.setDeadline(deadline);
        r.setCreatedAt(createdAt);
        r.setUpdatedAt(now);
        r.setPublishedAt(Rfq.DRAFT.equals(status) ? null : createdAt.plus(Duration.ofHours(1)));
        r.setDeliveryLocationId(buyer.equals(MEGATRADE) ? "loc-mt-main" : "loc-main");
        r.setDeliveryBy(deadline.plus(Duration.ofDays(7)).atZone(WARSAW).toLocalDate().atStartOfDay(WARSAW).toInstant());
        r.setCategory("Opakowania");
        return r;
    }

    private static Rfq.RfqLine line(String id, String name, String productId, String gtin, String category, int qty,
                                    String target, int offers, String best) {
        Rfq.RfqLine l = new Rfq.RfqLine();
        l.setId(id);
        l.setName(name);
        l.setSource("CATALOG");
        l.setMasterProductId(productId);
        l.setGtin(gtin);
        l.setCategory(category);
        l.setQuantity(BigDecimal.valueOf(qty));
        l.setTargetPrice(target);
        l.setMarket(new Rfq.Market(offers, best));
        return l;
    }

    private static Rfq.RfqLine descriptive(String id, String name, String spec, String category, int qty, String target) {
        Rfq.RfqLine l = new Rfq.RfqLine();
        l.setId(id);
        l.setName(name);
        l.setSource("DESCRIPTIVE");
        l.setSpecification(spec);
        l.setCategory(category);
        l.setQuantity(BigDecimal.valueOf(qty));
        l.setTargetPrice(target);
        return l;
    }

    private static Rfq.Question question(String id, String lineId, String text, String author, UUID authorId,
                                         Instant askedAt, String answer, Instant answeredAt) {
        Rfq.Question q = new Rfq.Question();
        q.setId(id);
        q.setLineId(lineId);
        q.setText(text);
        q.setAuthor(author);
        q.setAuthorCompanyId(authorId);
        q.setAskedAt(askedAt);
        q.setAnswer(answer);
        q.setAnsweredAt(answeredAt);
        return q;
    }

    private Bid bid(String id, Rfq rfq, UUID seller, String sellerCity, String status, Instant submittedAt,
                    Instant validUntil, String notes, List<Bid.Line> lines) {
        Bid b = new Bid();
        b.setId(id(id));
        b.setRfqId(rfq.getId());
        b.setSellerCompanyId(seller);
        b.setStatus(status);
        b.setRevision(1);
        b.setLines(new ArrayList<>(lines));
        b.setValidUntil(validUntil);
        b.setWarehouseId(seller.equals(AGROPOL) ? "10000000-0000-0000-0000-000000000001" : "10000000-0000-0000-0000-000000000004");
        b.setNotes(notes);
        b.setSubmittedAt(submittedAt);
        b.setCreatedAt(submittedAt);
        b.setUpdatedAt(submittedAt);
        String buyerCity = rfq.getBuyerCompanyId().equals(MEGATRADE) ? "Poznań" : "Gdynia";
        b.setDelivery(DeliveryEstimator.quote(sellerCity, buyerCity, lines.stream().filter(Bid.Line::offered)
                .map(l -> new DeliveryEstimator.LineValue(l.getRfqLineId(), Cents.times(Cents.of(l.getUnitPrice()), l.getQuantity())))
                .toList()));
        return b;
    }

    private static Bid.Line bidLine(String rfqLineId, String name, String offerId, String productId, String price,
                                    int qty, int lead) {
        Bid.Line l = new Bid.Line();
        l.setRfqLineId(rfqLineId);
        l.setName(name);
        l.setOfferId(offerId);
        l.setProductId(productId);
        l.setProductName(name);
        l.setUnitPrice(price);
        l.setQuantity(BigDecimal.valueOf(qty));
        l.setLeadTimeDays(lead);
        return l;
    }

    private static Bid.Line skipped(String rfqLineId, String name) {
        Bid.Line l = new Bid.Line();
        l.setRfqLineId(rfqLineId);
        l.setName(name);
        l.setSkipped(true);
        return l;
    }

    private Award award(String id, Rfq r, Bid bid, String orderNumber, String orderId, List<Bid.Line> lines,
                        Rfq.RfqLine rfqLine) {
        Award a = new Award();
        a.setId(id(id));
        a.setRfqId(r.getId());
        a.setBidId(bid.getId());
        a.setSellerCompanyId(bid.getSellerCompanyId());
        a.setBuyerCompanyId(r.getBuyerCompanyId());
        a.setStatus(Award.ORDER_CREATED);
        a.setOrderId(id(orderId));
        a.setOrderNumber(orderNumber);
        a.setOrderStatus("COMPLETED");
        a.setCreatedAt(r.getDeadline().plus(Duration.ofHours(20)));
        var day = r.getDeliveryBy().atZone(WARSAW);
        a.setWindowStart(day.with(LocalTime.of(8, 0)).toInstant());
        a.setWindowEnd(day.with(LocalTime.of(12, 0)).toInstant());
        long goods = 0;
        for (Bid.Line l : lines) {
            long value = Cents.times(Cents.of(l.getUnitPrice()), l.getQuantity());
            goods += value;
            a.getLines().add(new Award.Line(l.getRfqLineId(), l.getOfferId(), l.getProductId(), null, l.getName(),
                    rfqLine.getGtin(), rfqLine.getUnit(), l.getQuantity(), l.getUnitPrice(), Cents.str(value),
                    rfqLine.getTargetPrice()));
        }
        a.setGoodsNet(Cents.str(goods));
        a.setDeliveryNet(bid.getDelivery().total());
        a.getHistory().add(new Award.History("SUBMITTED", a.getCreatedAt(), "Hurtownia Bałtyk"));
        a.getHistory().add(new Award.History("PAID", a.getCreatedAt().plus(Duration.ofDays(1)), "przelew"));
        a.getHistory().add(new Award.History("DELIVERED", a.getWindowStart().plus(Duration.ofHours(2)), "PoD"));
        a.getHistory().add(new Award.History("COMPLETED", a.getWindowStart().plus(Duration.ofDays(3)), ""));
        return a;
    }

    // ------------------------------------------------------------------ jdbc

    private void insert(Rfq r) throws SQLException {
        exec("INSERT INTO rfqs (id, number, buyer_company_id, status, scope, category, deadline, created_at, updated_at, doc) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb)) ON CONFLICT DO NOTHING",
                r.getId(), r.getNumber(), r.getBuyerCompanyId(), r.getStatus(), r.getScope(), r.getCategory(),
                ts(r.getDeadline()), ts(r.getCreatedAt()), ts(r.getUpdatedAt()), json(r));
    }

    private void saveBid(Bid b) throws SQLException {
        exec("INSERT INTO bids (id, rfq_id, seller_company_id, status, revision, submitted_at, updated_at, doc) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb)) ON CONFLICT DO NOTHING",
                b.getId(), b.getRfqId(), b.getSellerCompanyId(), b.getStatus(), b.getRevision(), ts(b.getSubmittedAt()),
                ts(b.getUpdatedAt()), json(b));
        exec("INSERT INTO bid_revisions (bid_id, revision, created_at, doc) VALUES (?, ?, ?, CAST(? AS jsonb)) ON CONFLICT DO NOTHING",
                b.getId(), b.getRevision(), ts(b.getUpdatedAt()), json(b));
    }

    private void saveAward(Award a) throws SQLException {
        exec("INSERT INTO awards (id, rfq_id, bid_id, seller_company_id, status, order_id, created_at, doc) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb)) ON CONFLICT DO NOTHING",
                a.getId(), a.getRfqId(), a.getBidId(), a.getSellerCompanyId(), a.getStatus(), a.getOrderId(),
                ts(a.getCreatedAt()), json(a));
    }

    private void exec(String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                ps.setObject(i + 1, args[i]);
            }
            ps.executeUpdate();
        }
    }

    private String json(Object value) {
        return mapper.writeValueAsString(value);
    }

    private static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }

    private static UUID id(String s) {
        return UUID.fromString(s);
    }
}
