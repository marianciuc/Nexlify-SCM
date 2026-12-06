# WS-1 Standalone Warehouse Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A company keeps products, bin locations, units, stock levels, labels, opening balances and mix-up hints in `inventory` without ever creating a marketplace offer; an offer becomes an optional publication of a product and shares its id.

**Architecture:** A new `products` table owns everything that lies in a warehouse; `offers.id` becomes a foreign key to `products.id`, so every existing `offer_id` value is already a product id and buyer paths (which read `offers`) cannot see an unpublished product by construction. Stock tables are re-pointed from `offers` to `products`; zones and locations become entities behind the `BIN_LOCATIONS` feature; document lines accept `productId` and an entered unit; hints only advise. `integration` gets a connection-less opening-stock import that delegates validation and the all-or-nothing apply to `inventory`.

**Tech Stack:** Java 25, Spring Boot 4.1, Flyway, PostgreSQL 16, Kafka outbox (`OutboxWriter`), ShedLock, OpenPDF 2.0.5 (`com.lowagie.text.pdf.Barcode128` / `BarcodeEAN`, already on the classpath), commons-csv 1.11, `java.util.zip` + StAX for XLSX reading; Vite + React + TanStack Router/Query, vitest, Playwright.

**Spec:** `docs/superpowers/specs/2026-12-05-ws1-standalone-warehouse-design.md` (approved 05.12.2026). Depends on `docs/superpowers/specs/2026-12-05-ws0-plans-modules-design.md`. Base: `dev@47ec2b7` (WS-0 merged).

Abbreviations: `INV` = `backend/inventory/src/main/java/com/marianciuc/nexifly/inventory`, `INVT` = the same under `src/test/java`, `MIG` = `backend/inventory/src/main/resources/db/migration`, `INT` = `backend/integration/src/main/java/com/marianciuc/nexifly/integration`, `FE` = `frontend/src`.

## Global Constraints

- Branch `feat/ws1-standalone-warehouse` from `dev`. Edit and commit only on the Mac; never commit or push from the build host; no push at all unless the owner asks.
- Heavy work only on the build host: `scripts/remote.sh check <svc...>`, `scripts/remote.sh e2e <spec>`, `scripts/remote.sh ci frontend`. On the Mac only a single test class of one service.
- Secrets only from env. No new runtime dependency in any backend module (XLSX is read with the JDK; barcodes with OpenPDF).
- ArchUnit freeze stores (`src/test/resources/archunit_store`) must not grow; never refreeze; a run that empties a store file → restore it from git HEAD. Frozen rules that bite here: no package cycles between top-level packages of a service, controllers do not use repositories, no field injection.
- JaCoCo ≥ 75 % lines and branches for each new package; add `'com.marianciuc.nexifly.inventory.product*'`, `'...inventory.location*'`, `'...inventory.label*'`, `'...inventory.mixup*'`, `'...integration.opening*'` to `coverageIncludes` of the owning `build.gradle` in the task that creates the package.
- Error codes: one HTTP status per code. New codes exactly: `PRODUCT_NOT_FOUND` 404, `PRODUCT_SKU_EXISTS` 409, `PRODUCT_GTIN_EXISTS` 409, `PRODUCT_HAS_STOCK` 409, `PRODUCT_AMBIGUOUS` 409, `LOCATION_NOT_FOUND` 404, `LOCATION_CODE_EXISTS` 409, `LOCATION_HAS_STOCK` 409, `UNIT_CONVERSION_INVALID` 422. Add each to `docs/contracts/error-codes.md` in the task that introduces it; gate: `python3 docs/contracts/scripts/extract_error_codes.py --check`.
- The physical column `offer_id` and the field `offerId` in existing events and existing APIs are **not renamed**. New APIs and new code say `productId`.
- Applied Flyway files are immutable, including the local seeds `db/seed/V900…V911` (the stand's database has them applied; a changed checksum stops the service).
- Tenant isolation through `TenantContext`; another company's object → 404.
- Buyer paths (`BuyerCatalogService`, `SourcingService`, `MatchingEngine`, `BestOffersService`, `/catalog/offers?ids=`, `OfferUpserted`) are not modified.
- UI copy in Polish (pl is the reference locale; en and ru keys must exist: `corepack pnpm validate:locale`). Never `pnpm -s`. Existing URLs do not change.
- Hints never post anything by themselves.
- Stock, batches, movements and valuation stay integer quantities in the base unit.
- Commit messages end with `Co-Authored-By: Claude Fable 5.2 <noreply@anthropic.com>`.

## Rulings made by this plan (spec items marked **[план]**)

1. **Duplicated offer columns stay on `offers` as a mirror.** `products` is the owner of `sku`, base unit, `weight_kg`, `batch_policy`, `min_shelf_days`, `unit_cost`, dimensions. The only writer of the mirror is `ProductService` (one private method `mirrorToOffer`, plain SQL `UPDATE offers … WHERE id = :productId`) and `StockLedger.refreshOfferCosts`, which now updates `products.unit_cost` and `offers.unit_cost` in one method. Stock paths read products; market paths keep reading offers. Dropping the columns is the post-WS-2 cleanup.
2. **Seeds are not edited.** `V13` installs `BEFORE INSERT` trigger `trg_offers_ensure_product` on `offers` that inserts the matching `products` row when it is missing (`ON CONFLICT (id) DO NOTHING`). It keeps the invariant "no offer without a product" for seeds that run after `V13` on a fresh database and for any legacy insert. Application code still creates the product explicitly (Task 2); the trigger is the safety net, not the write path.
3. **XLSX is read with `java.util.zip` + StAX** (first sheet, shared and inline strings, numbers as text), with DTD and external entities disabled and caps: 5 MiB compressed, 50 MiB inflated, 5 000 data rows.
4. **Opening-stock import** is two synchronous endpoints in `integration` (`/api/v1/imports/opening-stock/validate`, `/apply`) that forward the caller's JWT to `inventory`; `inventory` validates and applies in one transaction. Only `apply` leaves an `import_jobs` row (kind `OPENING_STOCK`, `connection_id` NULL).
5. **Name similarity reuses `moderation.Similarity.trigram` / `normalizeName`.** Defaults (`inventory.mixup.*`): weights group-or-brand 0.25, name 0.35, GTIN manufacturer prefix (first 7 digits) 0.15, adjacent location 0.10, unit cost within 20 % 0.15; pair threshold 0.50; quantity ratio ≥ 0.50; idle days N = 14; "soon" window for the receipt rule = 3 days.
6. **`Batch.getLocation()` keeps returning the code** through a read-only `@Formula` over `location_id`; writers set `locationId`. This keeps every existing reader and DTO unchanged.
7. **Receipt into an unknown location code:** blank → the warehouse's default location; existing → it; unknown → created (zone by the prefix before the first dash) when the company has `BIN_LOCATIONS`, otherwise the default location. Explicit placement (`move`) is strict (`LOCATION_NOT_FOUND`). After a downgrade from Pro existing locations and batch placements stay; management endpoints answer `FEATURE_NOT_IN_PLAN`.
8. **Entered unit on a document line:** blank, the base unit's code or label → quantity is base; a code or label of one of the product's additional units → converted; a unit known to the `units` dictionary but not configured for the product → `UNIT_CONVERSION_INVALID`; any other free text (legacy callers send the offer's old unit text) → treated as base.
9. **Package dependency directions** (to keep `noPackageCycles` green): `product` depends only on `common`, `plan`, `config` (it touches `offers` and `batches` through `JdbcTemplate`, not through `catalog`/`stock` classes); publication lives in `moderation`; `location` depends on `common`, `plan`; `stock`, `documents`, `saga`, `transfer`, `imports`, `moderation` may depend on `product` and `location`; `label` and `mixup` depend on others, nothing depends on them — `documents` talks to `mixup` through a port interface declared in `documents`.
10. **Spec §5.1 "company projection for a company without SELL":** verified — document PDFs read no company requisites and `warehouses.owner_company_id` has no FK to `seller_profiles`; nothing to extend. Task 3's IT proves the path end to end.
11. **Event consumers** (`analytics`, `notification`, `rfq`, `logistic`, `orders`): verified by reading — none looks the offer up; none throws on an unknown `offerId`. Task 4 pins this with one test per service; no consumer code changes are expected.

## Review Focus

1. A legacy offer-creation path (seller wizard, ERP import) uses a SKU that already exists as an unpublished product of the same company → the offer must take that product's id (publication), not fail on `uq_products_company_sku` and not create a second product. Pinned in Task 2.
2. A location code, SKU or batch number with characters Code 128 cannot encode (`PRZYJĘCIA`, `Ł`) → the label still renders: the barcode carries the ASCII fold, the caption the real text. Pinned in Task 8.
3. An XLSX/CSV file with a blank trailing row, a quantity like `12,0` or `1 200`, a GTIN that Excel turned into `5.90123E+12`, or the same SKU on two rows with different names → validation reports the row and column; nothing is written. Pinned in Task 9.
4. Two users post documents for the same product while a third archives it → archive answers `PRODUCT_HAS_STOCK` or succeeds with zero stock, never leaves an archived product with stock. Pinned in Task 1.
5. A stocktake line added by hand for a product/location pair that already has a batch on the sheet → rejected as duplicate of the existing line instead of creating a second batch with the same `(warehouse, product, batch_no)`. Pinned in Task 10.

---

### Task 1: Products schema, migration and CRUD

**Files:**
- Create: `MIG/V13__products.sql`
- Create: `INV/product/Product.java`, `ProductRepository.java`, `ProductService.java`, `ProductController.java`, `ProductDtos.java`, `Gtin.java`
- Modify: `INV/common/Roles.java` (add constants), `INV/documents/StockLedger.java:191-201` (`refreshOfferCosts`), `backend/inventory/build.gradle` (`coverageIncludes`)
- Test: `INVT/product/ProductMigrationTest.java`, `INVT/product/ProductApiIT.java`, `INVT/product/GtinTest.java`
- Docs: `docs/contracts/error-codes.md`

**Interfaces:**
- Produces (used by every later task):
  - Table `products(id uuid PK, company_id uuid NOT NULL, sku varchar(64) NOT NULL, name varchar(255) NOT NULL, gtin varchar(14) NULL, group_name varchar(128) NOT NULL DEFAULT '', brand varchar(128) NOT NULL DEFAULT '', category_id varchar(64) NULL REFERENCES categories, base_unit varchar(16) NOT NULL DEFAULT 'szt' REFERENCES units(code), vat_rate varchar(4) NOT NULL DEFAULT '23' CHECK (vat_rate IN ('23','8','5','0','ZW')), batch_policy varchar(8) NOT NULL DEFAULT 'FEFO', min_shelf_days int NOT NULL DEFAULT 7, unit_cost numeric(15,4) NOT NULL DEFAULT 0, weight_kg numeric(12,3) NOT NULL DEFAULT 0, gross_weight_kg numeric(12,3) NOT NULL DEFAULT 0, dimensions_mm varchar(64) NOT NULL DEFAULT '', status varchar(16) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','ARCHIVED')), created_at, updated_at timestamptz, version bigint)`, `UNIQUE uq_products_company_sku (company_id, sku)`, index `(company_id, gtin)`.
  - Table `units(code varchar(16) PK, label varchar(16) NOT NULL)` seeded with `szt`→`szt.`, `kg`, `g`, `l`, `ml`, `m`, `m2`→`m²`, `opak`→`opak.`, `karton`, `paleta`, `kpl`→`kpl.`.
  - `ProductService`: `Product create(ProductInput in)`, `Product update(UUID id, ProductInput in)`, `void archive(UUID id)`, `Product require(UUID companyId, UUID id)` (404 `PRODUCT_NOT_FOUND` for a foreign id), `Page<Product> search(UUID companyId, String q, String status, Pageable p)` (q matches name, sku, gtin, case-insensitive substring), `Product ensureForOffer(UUID companyId, UUID id, String sku, String name, String gtin, String unitText)`.
  - `ProductDtos.ProductInput(String sku, String name, String gtin, String groupName, String brand, String categoryId, String baseUnit, String vatRate, String batchPolicy, Integer minShelfDays, BigDecimal weightKg, BigDecimal grossWeightKg, String dimensionsMm)`; `ProductView` = the same plus `id`, `status`, `unitCost`, `published` (an `offers` row with this id exists and is not `ARCHIVED`), `offerStatus`, `baseUnitLabel`.
  - `Gtin.isValid(String)` — lengths 8, 12, 13, 14 with a correct check digit.
  - `Roles.PRODUCT_WRITE = "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR')"`, `Roles.PRODUCT_READ = "hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR','WAREHOUSE_OPERATOR')"`.
  - REST under `/api/v1/inventory/products`: `GET ?q=&status=&page=&size=`, `GET /{id}`, `POST`, `PUT /{id}`, `POST /{id}/archive`.
  - Event `ProductUpserted` v1 on `inventory-events`, aggregateType `Product`, aggregateId = product id, tenant = company; payload `{productId, companyId, sku, name, gtin, baseUnit, vatRate, groupName, brand, status, published}`; emitted on create, update, archive.

- [ ] **Step 1: Write `ProductMigrationTest` (plain JUnit + Testcontainers `postgres:16-alpine`, no Spring context)**

Phase A: Flyway with locations `db/migration`, `db/commons` (from platform-commons on the classpath), schema `inventory`, `target("12")`. Phase B: execute `db/seed/V900…V911` in version order with `ScriptUtils` on the same connection settings. Snapshot S1 = rows of `SELECT warehouse_id, offer_id, sum(on_hand) q, sum(on_hand*unit_cost) v FROM batches GROUP BY 1,2` plus `SELECT offer_id, count(*) FROM batch_movements GROUP BY 1` (use the real movement table/column names). Phase C: Flyway again without target (same history table) → applies `V13+`. Assertions:

```java
assertThat(snapshot()).isEqualTo(s1);                       // stock, value, movement counts unchanged
assertThat(count("products")).isEqualTo(count("offers"));
assertThat(scalar("SELECT count(*) FROM offers o JOIN products p ON p.id=o.id WHERE p.company_id<>o.seller_company_id OR p.sku<>o.sku")).isZero();
assertThat(scalar("SELECT count(*) FROM products WHERE base_unit NOT IN (SELECT code FROM units)")).isZero();
assertThat(fkTarget("batches","offer_id")).isEqualTo("products");
assertThat(fkTarget("price_list_items","offer_id")).isEqualTo("offers");   // market prices stay on offers
// trigger: an offer inserted after V13 gets its product
insertMasterAndOffer(newOfferId); assertThat(exists("products", newOfferId)).isTrue();
```

- [ ] **Step 2: Run it** — `cd backend/inventory && ./gradlew test --tests '*ProductMigrationTest'` → FAIL (no `V13`).

- [ ] **Step 3: Write `V13__products.sql`**

Order inside the file: (1) `units` + rows; (2) `products`; (3) backfill `INSERT INTO products … SELECT o.id, o.seller_company_id, o.sku, m.name, m.gtin, '', m.brand, m.category_id, <unit code>, '23', o.batch_policy, o.min_shelf_days, o.unit_cost, o.weight_kg, o.gross_weight_kg, o.dimensions_mm, CASE WHEN o.status='ARCHIVED' AND NOT EXISTS (batch with on_hand>0) THEN 'ARCHIVED' ELSE 'ACTIVE' END … FROM offers o JOIN master_products m …`; unit code = lower(trim(trailing '.' from o.unit)) when it is a `units.code`, else `'szt'`, and every fallback row is written to a new table `migration_notes(migration, entity_id, note)`; (4) `ALTER TABLE offers ADD CONSTRAINT fk_offers_product FOREIGN KEY (id) REFERENCES products(id)`; (5) drop and re-create against `products(id)` the auto-named FKs `<table>_offer_id_fkey` of `stock_levels`, `batches`, `stock_document_lines`, `stock_transfers`, `rebalance_proposals`, `fulfilment_lines` — look the constraint name up in `pg_constraint` inside a `DO` block instead of trusting the default name; leave `offer_price_history`, `price_list_items`, `price_contract_lines`, `offer_margin_overrides`, `product_proposals` on `offers`; (6) function + trigger `trg_offers_ensure_product BEFORE INSERT ON offers` (ruling 2), taking name/gtin/brand/category from `master_products` by `NEW.master_product_id`.

- [ ] **Step 4: Run `ProductMigrationTest`** → PASS.

- [ ] **Step 5: Write `GtinTest` and `ProductApiIT` (extends `IntegrationTestBase`)**

```java
// GtinTest
assertThat(Gtin.isValid("5901234123457")).isTrue();
assertThat(Gtin.isValid("5901234123458")).isFalse();
assertThat(Gtin.isValid("96385074")).isTrue();          // GTIN-8
assertThat(Gtin.isValid("59012341234")).isFalse();      // 11 digits
// ProductApiIT — a company with no offers, no seller profile, roles COMPANY_ADMIN+WAREHOUSE_SUPERVISOR
createsWithoutGtinAndCategory()        // POST {sku:"A-1",name:"Taśma"} → 201, baseUnit "szt", vatRate "23", published false; outbox has ProductUpserted
rejectsDuplicateSku()                  // 409 PRODUCT_SKU_EXISTS
rejectsBadGtin()                       // 422 VALIDATION_FAILED on gtin
rejectsGtinOfAnotherActiveProduct()    // 409 PRODUCT_GTIN_EXISTS; allowed again after the other one is archived
searchFindsByNameSkuGtin()
foreignProductIs404()                  // PRODUCT_NOT_FOUND
archiveWithStockIs409()                // seed product with on_hand>0 → PRODUCT_HAS_STOCK
archiveRacesWithReceipt()              // Review Focus 4: two threads, archive vs. a batch insert under the lock → never ARCHIVED with on_hand>0
operatorCanReadNotWrite()              // WAREHOUSE_OPERATOR: GET 200, POST 403
updateMirrorsOfferColumns()            // seed product with an offer: PUT weightKg → offers.weight_kg equals it
```

- [ ] **Step 6: Run** → FAIL (no classes).

- [ ] **Step 7: Implement the `product` package and `Roles` constants**

`archive` takes `SELECT … FROM products WHERE id=? FOR UPDATE`, then checks `sum(on_hand)` over `batches` by `JdbcTemplate`; receipts in Task 3 lock the same product row `FOR SHARE` before creating a batch. `mirrorToOffer` writes `sku, unit (= base unit label), weight_kg, gross_weight_kg, dimensions_mm, batch_policy, min_shelf_days`. `ensureForOffer` returns the existing product by id, otherwise inserts one (`base_unit` from the unit text by the same rule as the migration).

- [ ] **Step 8: Change `StockLedger.refreshOfferCosts`** so the weighted average is written to `products.unit_cost` first and the same value to `offers.unit_cost` when the offer row exists. Keep the method name and callers.

- [ ] **Step 9: Run** `./gradlew test --tests '*product*'` → PASS. Add the five product codes to `docs/contracts/error-codes.md`; `python3 docs/contracts/scripts/extract_error_codes.py --check` → OK.

- [ ] **Step 10: Stand data rehearsal (spec §8), before any `remote.sh up` of this branch.** On the host, copy schema `inventory` of the stand database into a scratch database (`pg_dump -n inventory … | psql nexlify_ws1_check` inside the `nexlify-postgres` container), run the S1 snapshot query, apply this branch's migrations to the copy (Flyway of the inventory service pointed at the copy, local profile), run S1 again; the two result sets must be equal and `count(products) = count(offers)`. Put both outputs in the task report. Tasks 5, 6, 7, 10 and 11 repeat this rehearsal for their own migration. From the first `remote.sh up inventory` on, the stand's schema is ahead of `dev`: do not start `dev`'s inventory against it.

- [ ] **Step 11: Host check and commit** — `scripts/remote.sh check inventory` → 0 failed, ArchUnit stores unchanged (`git status backend/inventory/src/test/resources/archunit_store` clean).

```bash
git add backend/inventory docs/contracts/error-codes.md
git commit -m "feat(inventory): company products with a shared offer id, migration V13"
```

---

### Task 2: Offer creation creates or adopts the product; publication

**Files:**
- Modify: `INV/moderation/ProposalSubmitService.java:105-380` (`submitProposal`, `submitOffer`, `newOffer`, `fillOffer`)
- Create: `INV/moderation/ProductPublishService.java`, `INV/moderation/ProductPublishController.java`
- Test: `INVT/moderation/OfferCreatesProductIT.java`, `INVT/moderation/ProductPublishIT.java`, `INVT/catalog/PrivateProductInvisibleIT.java`

**Interfaces:**
- Consumes: `ProductService.ensureForOffer`, `ProductService.require`, `Roles`, `EntitlementsProjection.requireMarket(UUID)`.
- Produces: `POST /api/v1/inventory/products/{id}/publish` body `{netPrice, moq, multiple, leadTimeDays}` → `SellerDtos.SubmitNewProductResult`; role `hasAnyRole('SALES_MANAGER','COMPANY_ADMIN')`, capability SELL, module `MARKET` (`MODULE_NOT_ENABLED` 402).

- [ ] **Step 1: Write the tests**

```java
// OfferCreatesProductIT
submitProposalCreatesProductWithSameId()         // products row id == offer id, name/gtin from the draft
submitOfferOnExistingMasterCreatesProduct()
legacyPathAdoptsUnpublishedProductWithSameSku()  // Review Focus 1: product "FOL-1" exists, no offer → POST /api/v1/seller/offers sku "FOL-1" → offer.id == product.id, one products row
legacyPathKeepsOfferSkuExists()                  // SKU belongs to a product that already has a live offer → 409 OFFER_SKU_EXISTS as before
erpImportUpsertCreatesProduct()                  // PUT /api/v1/catalog/offers/by-external/{id}
// ProductPublishIT
publishRequiresGtinAndCategory()                 // 422 VALIDATION_FAILED naming the missing field
publishRequiresMarket()                          // 402 MODULE_NOT_ENABLED
publishCreatesOfferWithProductId()               // offers.id == product.id; ProductUpserted.published=true
republishAfterArchiveReusesOfferRow()            // moderation rejected → offer ARCHIVED → publish again → same row, no second insert
archivedOfferKeepsStock()                        // moderation archives the offer → product on_hand unchanged, product ACTIVE
// PrivateProductInvisibleIT — product without offer, with stock
notInBuyerCatalog(); notInOffersByIds();         // GET /catalog/offers?ids=<productId> → empty
notInSourcing(); notInBestOffers(); notInMatchingCandidates();
noOfferUpsertedInOutbox();
```

- [ ] **Step 2: Run** → FAIL.

- [ ] **Step 3: Implement.** In `ProposalSubmitService`: before `newOffer`, look the product up by `(company, sku)`; no offer row with that id → use the product's id as the offer id; otherwise the existing reuse/`OFFER_SKU_EXISTS` logic. After the master product is known call `ProductService.ensureForOffer(...)` before saving the offer. `fillOffer` stops being a second writer of mirrored columns: it sets them from the product (the draft's values go to the product through `ProductService.update` when the product was just created). `ProductPublishService.publish(UUID productId, PublishInput in)` builds a `SellerDtos.NewProductDraft` from the product and calls the existing `submitProposal` / `submitOffer` (existing master by GTIN → `submitOffer`).

- [ ] **Step 4: Run the three classes** → PASS. `scripts/remote.sh check inventory` → 0 failed. `scripts/remote.sh up inventory` then `scripts/remote.sh e2e e2e/real-backend-e2e08-product-creation.spec.ts e2e/real-backend-e2e03-import-webhook.spec.ts` → passed.

- [ ] **Step 5: Commit** `feat(inventory): offers are publications of products; publish action`.

---

### Task 3: Document lines resolve company products

**Files:**
- Create: `INV/documents/ProductMovementsController.java` (the movements endpoint lives in `documents`, not in `product` — ruling 9)
- Modify: `INV/documents/DocumentDtos.java:88-99` (`StockDocLineInput` + `productId`), `INV/documents/StockRefs.java` (source of `ProductInfo`, `match`), `INV/documents/StockDocumentService.java:203,299-301,877-924`, `INV/documents/StocktakeService.java:386-387`, `INV/saga/ReservationService.java:127` (policy from product)
- Test: `INVT/documents/ProductLinesIT.java`, `INVT/documents/StockRefsMatchTest.java`

**Interfaces:**
- Consumes: `ProductRepository`, `ProductService.require`.
- Produces: `StockDocLineInput(String id, String productId, String productName, String shortName, String gtin, String unit, String batchNo, String expiresAt, Integer quantity, String price, Double weightKgPerUnit)` — `productId` is new and optional; `StockRefs.ProductInfo(UUID productId, String sku, String name, String gtin, String baseUnit, String baseUnitLabel, BigDecimal weightKg)`; `StockRefs.companyProducts(UUID companyId)` (ACTIVE products); `GET /api/v1/inventory/products/{id}/movements?from=&to=&warehouseId=&page=&size=` (`Roles.PRODUCT_READ`) → rows `{at, kind, documentNumber, documentType, warehouseCode, batchNo, quantity, orderNumber}` from the batch movement journal, newest first ("where did it go"; the counterparty arrives in WS-2); `StockRefs.match(candidates, gtin, productName, shortName)` — order GTIN → SKU (equals `shortName` or `productName`, case-insensitive) → exact normalised name; more than one hit at the deciding step → `PRODUCT_AMBIGUOUS` 409; none → `PRODUCT_NOT_FOUND` 404 on posting (drafts stay lenient as today).

- [ ] **Step 1: Write the tests**

```java
// ProductLinesIT — warehouse-only company: no SELL, no KYB, no seller_profiles row, plan START
receivesPzByProductIdWithoutOffer()      // product without GTIN → POST documents type PZ, line {productId, quantity 10, price "4.50"} → POSTED, batch on_hand 10, products.unit_cost 4.5000
issuesWzAndRunsStocktake()               // WZ 4 → on_hand 6; stocktake counted 5 → INW −1; PDF endpoint 200
matchesBySkuWhenNoProductId()
unknownProductIs404NotCreated()          // PRODUCT_NOT_FOUND, products count unchanged
twoProductsSameGtinIs409()               // seed duplicates → PRODUCT_AMBIGUOUS
foreignProductIdIs404()
marketplaceReceiptStillMatchesByName()   // seed seller: existing PZ payload without productId posts as before
reservationUsesProductBatchPolicy()      // product FIFO → Allocator.Demand policy FIFO
movementsListReceiptIssueAndStocktake()  // PZ +10, WZ −4, INW −1 in reverse time order with document numbers; foreign product → 404
```

- [ ] **Step 2: Run** → FAIL. **Step 3: Implement** — `StockRefs` reads `products` (name and GTIN now come from the product, not the master product); `sellerProducts` → `companyProducts`; receipts take the product row `FOR SHARE` (Task 1 Step 7). **Step 4: Run** → PASS.

- [ ] **Step 5:** `scripts/remote.sh check inventory` → 0 failed; `scripts/remote.sh up inventory` and `scripts/remote.sh e2e e2e/real-backend-e2e09-warehouse-cycle.spec.ts e2e/real-backend-e2e01-golden-path.spec.ts` → passed.

- [ ] **Step 6: Commit** `feat(inventory): stock document lines resolve company products`.

---

### Task 4: Stock events for products without an offer; contracts

**Files:**
- Test (create or extend beside the existing classes): `backend/analytics/src/test/java/com/marianciuc/nexifly/analytics/projection/ProjectionIntegrationTest.java`, `.../analytics/profit/ProfitMartIntegrationTest.java`, `backend/notification/src/test/java/com/marianciuc/nexifly/notification/kafka/DomainEventsConsumerTest.java`, `backend/rfq/src/test/java/com/marianciuc/nexifly/rfq/messaging/RfqEventListenerUnknownOfferTest.java` (new), `backend/logistic/src/test/java/com/marianciuc/nexifly/logistic/messaging/InventoryEventsListenerTest.java`, `backend/orders/src/test/java/com/marianciuc/nexifly/orders/saga/OrderSagaOrchestratorTest.java`
- Modify: `docs/contracts/events/inventory-events.md`, event schemas under `docs/contracts/events/schemas/` if `ProductUpserted` needs one (follow the neighbours)

- [ ] **Step 1: Add one test per consumer**, each feeding `StockReceived`, `StockConsumed` (no `orderId`), `StockLevelLow`, `CostAdjusted` (no order shares), `StockAdjusted` and `ProductUpserted` with a random `offerId`/`productId` and company id, asserting the handler returns normally: analytics — a `stock_facts` row exists and no `order_facts` stub is created; notification — `StockLevelLow` yields a notification for `sellerCompanyId`, `ProductUpserted` yields none; rfq, logistic, orders — ignored, no repository interaction.

- [ ] **Step 2: Run on the host** `scripts/remote.sh check analytics notification rfq logistic orders` → 0 failed. A failing test here is a real defect: fix the consumer so the event is skipped, never sent to the DLT.

- [ ] **Step 3: Contracts.** In `inventory-events.md`: state that `offerId` means "product id; equals the offer id when the product is published"; add `ProductUpserted` (Task 1 payload) under §4. `bash docs/contracts/scripts/check_contracts.sh` → `contracts: OK`.

- [ ] **Step 4: Commit** `test(consumers): stock events of unpublished products never reach the DLT; contract notes`.

---

### Task 5: Zones and locations

**Files:**
- Create: `MIG/V14__locations.sql`, `INV/location/WarehouseZone.java`, `WarehouseLocation.java`, `ZoneRepository.java`, `LocationRepository.java`, `LocationService.java`, `LocationController.java`, `LocationDtos.java`
- Modify: `INV/stock/Batch.java:44` (`locationId` + `@Formula` code), `INV/stock/Warehouse.java:32` and `INV/stock/WarehouseService.java:115,156` (drop `zones` column mapping; create the default zone/location with a new warehouse; response field `zones` = zone codes joined with `, `; the request field is ignored), `INV/documents/StockLedger.java:36,96` (`receive` resolves the location), `INV/documents/StocktakeService.java:147-168` (zone scope), `INV/documents/InitialStockAdapter.java`, `backend/inventory/build.gradle`
- Test: `INVT/location/LocationMigrationTest.java`, `INVT/location/LocationApiIT.java`, `INVT/documents/StocktakeZoneIT.java`

**Interfaces:**
- Consumes: `EntitlementsProjection.forCompany(UUID).requireFeature(PlanFeature.BIN_LOCATIONS)` / `.has(...)`.
- Produces:
  - `warehouse_zones(id uuid PK, warehouse_id uuid NOT NULL REFERENCES warehouses, code varchar(32) NOT NULL, name varchar(128) NOT NULL, kind varchar(16) NOT NULL CHECK (kind IN ('STORAGE','RECEIVING','SHIPPING','QUARANTINE')), UNIQUE (warehouse_id, code))`; `warehouse_locations(id uuid PK, warehouse_id uuid NOT NULL REFERENCES warehouses, zone_id uuid NOT NULL REFERENCES warehouse_zones, code varchar(64) NOT NULL, active boolean NOT NULL DEFAULT true, is_default boolean NOT NULL DEFAULT false, UNIQUE (warehouse_id, code))` + partial unique index one default per warehouse; `batches.location_id uuid NOT NULL REFERENCES warehouse_locations`; `batches.location` and `warehouses.zones` dropped.
  - `LocationService`: `WarehouseLocation defaultOf(UUID warehouseId)`, `WarehouseLocation resolveForReceipt(UUID companyId, UUID warehouseId, String code)` (ruling 7), `WarehouseLocation require(UUID companyId, UUID warehouseId, UUID locationId)`, `void move(UUID companyId, UUID batchId, UUID locationId)` (writes a `batch_movements` row of a new kind `RELOCATE` with quantity 0 — extend the kind check constraint in `V14` if there is one), zone/location create, update, deactivate.
  - REST: `GET|POST /api/v1/inventory/warehouses/{id}/zones`, `PUT /zones/{zoneId}`, `GET|POST /api/v1/inventory/warehouses/{id}/locations`, `PUT /locations/{locationId}` (`{code, zoneId, active}`), `POST /api/v1/inventory/batches/{batchId}/move` `{locationId}`. Reads: `Roles.PRODUCT_READ`; writes: `Roles.PRODUCT_WRITE` + feature `BIN_LOCATIONS` (402 `FEATURE_NOT_IN_PLAN`). New codes created by the API must match `[A-Z0-9][A-Z0-9-]{0,31}` (migrated codes are kept as they are).
  - Stocktake start accepts `zoneId` as a zone UUID; the legacy form `{WH}-{prefix}` still resolves (zone with `code = prefix`).

- [ ] **Step 1: `LocationMigrationTest`** (same harness as `ProductMigrationTest`, target `13` → seeds → migrate): per batch the old `location` text equals the new location's `code` (blank text → the default location `PRZYJĘCIA` in a `RECEIVING` zone `PRZYJĘCIA`); zone of `A-01-02` has code `A`; every warehouse has exactly one default location; each entry of the old `warehouses.zones` CSV exists as a zone; S1 stock snapshot unchanged.

- [ ] **Step 2: `LocationApiIT` and `StocktakeZoneIT`**

```java
proPlanCreatesZoneAndLocation();          // 201; duplicate code → 409 LOCATION_CODE_EXISTS
startPlanGets402OnWrite();                // FEATURE_NOT_IN_PLAN; GET still 200 with the default location
receiptOnStartPlanGoesToDefault();        // line location "B-07" on START → batch.location "PRZYJĘCIA"
receiptOnProCreatesUnknownLocation();     // "B-07" → location B-07 in zone B
moveBatchWritesRelocateMovement();        // batch DTO location == target code
moveToForeignOrInactiveLocationIs404();   // LOCATION_NOT_FOUND
deactivateWithStockIs409();               // LOCATION_HAS_STOCK
newWarehouseHasDefaultLocation();
batchDtoStillReturnsLocationString();     // existing GET batches payload unchanged
stocktakeByZoneUuidAndByLegacyId();       // same lines for zone UUID and "SZC1-A"
stocktakeZoneOfAnotherWarehouseIs422();   // STOCKTAKE_INVALID
downgradedCompanyKeepsPlacements();       // entitlements → START: batches keep location, POST locations → 402
```

- [ ] **Step 3: Run** → FAIL. **Step 4: Implement** migration and code. **Step 5: Run** → PASS; `scripts/remote.sh check inventory` → 0 failed.

- [ ] **Step 6:** `scripts/remote.sh up inventory`; `scripts/remote.sh e2e e2e/real-backend-e2e09-warehouse-cycle.spec.ts e2e/real-backend-e2e11-warehouse-only.spec.ts` → passed. Add the three location codes to `error-codes.md`; check passes.

- [ ] **Step 7: Commit** `feat(inventory): warehouse zones and locations as entities (BIN_LOCATIONS)`.

---

### Task 6: Units of measure on products and document lines

**Files:**
- Create: `MIG/V15__product_units.sql`, `INV/product/ProductUnit.java`, `ProductUnitRepository.java`, `INV/product/UnitService.java`, `INV/product/UnitController.java`
- Modify: `INV/documents/StockDocumentLine.java` (`enteredQuantity`, `enteredUnit`), `INV/documents/StockDocumentService.java:877-912` (`inputLines`), `INV/documents/DocumentPdfService.java` / `StockDocumentPdfRenderer.java` (print entered quantity + unit), `INV/documents/StockRefs.java` (GTIN of an additional unit also matches)
- Test: `INVT/product/UnitApiIT.java`, `INVT/documents/EnteredUnitIT.java`, `INVT/product/UnitConversionTest.java`

**Interfaces:**
- Produces: `product_units(product_id uuid REFERENCES products, unit_code varchar(16) REFERENCES units, factor int NOT NULL CHECK (factor >= 2), gtin varchar(14) NULL, PRIMARY KEY (product_id, unit_code))`; `stock_document_lines.entered_quantity int NULL`, `entered_unit varchar(16) NULL`; `GET /api/v1/inventory/units` (dictionary), `GET|PUT /api/v1/inventory/products/{id}/units` (PUT replaces the list `[{unitCode, factor, gtin}]`); `UnitService.toBase(Product p, String unitText, int quantity, BigDecimal price)` → `record Converted(int baseQuantity, BigDecimal basePrice, Integer enteredQuantity, String enteredUnit)` per ruling 8; `basePrice = price / factor` scale 4 HALF_UP.

- [ ] **Step 1: Tests**

```java
// UnitConversionTest (product base szt, units karton×12)
toBase("karton", 3, "24.00") → baseQuantity 36, basePrice 2.0000, entered 3 "karton";
toBase("", 5, "2") / toBase("szt", …) / toBase("szt.", …) → base 5, entered null;
toBase("paleta", 1, …) → UNIT_CONVERSION_INVALID;                 // known unit, not configured
toBase("rolka", 5, …) → base 5, entered null;                     // legacy free text
toBase("karton", 200_000_000, …) → UNIT_CONVERSION_INVALID;       // int overflow of base quantity
// UnitApiIT
putUnitsReplacesList(); baseUnitAsAdditionalIs422(); factorOneIs422(); unknownUnitCodeIs422(); unitGtinMustBeValid();
// EnteredUnitIT
pzInCartonsStoresBaseAndEntered();     // quantity 36, entered 3 karton; batch on_hand 36; value == 72.00
pdfShowsEnteredQuantity();             // text of the PDF contains "3 karton"
lineMatchedByUnitGtinDefaultsToThatUnit();   // GTIN of the carton, unit blank → converted with factor 12
```

- [ ] **Step 2–4:** run (FAIL) → implement → run (PASS). Add `UNIT_CONVERSION_INVALID` to `error-codes.md`.
- [ ] **Step 5:** `scripts/remote.sh check inventory` → 0 failed. **Commit** `feat(inventory): units dictionary, product units and entered units on document lines`.

---

### Task 7: Min / max / reorder quantity and the low-stock check at one point

**Files:**
- Create: `MIG/V16__stock_level_bounds.sql` (`stock_levels.max_level int NULL`, `reorder_qty int NULL`, `CHECK (max_level IS NULL OR max_level >= reorder_point)`, `CHECK (reorder_qty IS NULL OR reorder_qty > 0)`), `INV/stock/StockLevelSetting.java`, `INV/stock/StockLevelService.java:114-145`, its controller
- Create: `INV/stock/LowStockMonitor.java`
- Modify: `INV/saga/ReservationService.java:181,348,412-430` (delegate, delete private `checkLow`), `INV/documents/StockDocumentService.java` (after `postIssue`), `INV/documents/StocktakeService.java` (after a negative INW), `INV/transfer/TransferService.java` (after dispatch)
- Test: `INVT/stock/LowStockMonitorIT.java`, `INVT/stock/StockLevelApiIT.java`

**Interfaces:**
- Produces: `LowStockMonitor.check(UUID companyId, Set<Map.Entry<UUID,UUID>> productWarehousePairs)` (`@Transactional(MANDATORY)`); `PUT /api/v1/inventory/stock-levels/{id}` body `{min, max, reorderQty}` (`Roles.PRODUCT_WRITE`); the existing `PUT …/reorder-point` keeps working; `StockLevelLow` payload gains optional `maxLevel`, `reorderQty` (version stays 1, additive); stock-level list rows gain `max`, `reorderQty`. A `stock_levels` row for `(product, warehouse)` is ensured at the first receipt (reuse the existing creation point if there is one, otherwise create it in `StockLedger.receive`).

- [ ] **Step 1: Tests**

```java
wzPostingBelowMinEmitsStockLevelLowOnce();   // min 10, on hand 12, WZ 5 → one event with maxLevel/reorderQty; second WZ → no second event
rwPostingBelowMinEmits(); stocktakeShortageBelowMinEmits();
receiptAboveMinResetsFlag();                 // then another drop emits again
sagaReserveStillEmits();                     // existing behaviour through the new monitor
productWithoutOfferEmitsWithSku();           // payload sku from products, sellerCompanyId = company
minAboveMaxIs422(); reorderQtyZeroIs422(); foreignLevelIs404();   // STOCK_LEVEL_NOT_FOUND
```

- [ ] **Step 2–4:** FAIL → implement → PASS. Update `inventory-events.md` (`StockLevelLow` fields). `scripts/remote.sh check inventory notification` → 0 failed.
- [ ] **Step 5: Commit** `feat(inventory): max level and reorder quantity; StockLevelLow on every issue path`.

---

### Task 8: Barcode labels

**Files:**
- Create: `INV/label/LabelPdfRenderer.java`, `LabelService.java`, `LabelController.java`, `LabelDtos.java`, `BarcodeText.java`
- Modify: `backend/inventory/build.gradle` (`coverageIncludes`)
- Test: `INVT/label/LabelPdfRendererTest.java`, `INVT/label/BarcodeTextTest.java`, `INVT/label/LabelApiIT.java`

**Interfaces:**
- Produces: `POST /api/v1/inventory/labels/products` `{format, items:[{productId, copies}], documentId, per}`; `/labels/locations` `{format, items:[{locationId, copies}]}`; `/labels/batches` `{format, items:[{batchId, copies}]}` → `application/pdf`. `format` ∈ `A4_3X7` (A4, 3 columns × 7 rows, 70 × 42.3 mm cells) | `SINGLE_60X40` (one 60 × 40 mm page per label). With `documentId` (a PZ of the company) the product items come from its lines: `per` = `LINE` (one label per line) or `UNIT` (one per base unit). Role `Roles.PRODUCT_READ`. At most 2 000 labels per request → 422 `VALIDATION_FAILED`.
- `BarcodeText.code128(String)` — NFD-normalise, strip combining marks, `Ł→L`, `ł→l`, drop anything outside ASCII 32–126; `BarcodeText.ean13(String gtin)` — 13 digits as is, 12 digits → leading `0`, otherwise empty (caller falls back to Code 128 of the GTIN, or of the SKU when there is no GTIN).

- [ ] **Step 1: Tests**

```java
// BarcodeTextTest
code128("PRZYJĘCIA") == "PRZYJECIA"; code128("ŁA-01") == "LA-01"; code128("A-01-02") == "A-01-02";   // Review Focus 2
ean13("5901234123457") present; ean13("012345678905") == "0012345678905"; ean13("96385074") empty;
// LabelPdfRendererTest (parse the result with OpenPDF PdfReader / PdfTextExtractor)
a4SheetOf22LabelsHasTwoPages(); singleFormatHasOnePagePerLabelSized60x40();
productLabelShowsNameSkuUnit(); locationLabelShowsRealCodeWarehouseZone(); batchLabelShowsExpiry();
longNameIsTruncatedNotOverflowing();     // 200-char name → still one label per cell, page count unchanged
// LabelApiIT
productWithoutGtinUsesSku(); byDocumentPerUnitCountsQuantities(); over2000Is422(); foreignIdsAre404(); operatorMayPrint();
```

- [ ] **Step 2–4:** FAIL → implement (Helvetica CP1250 as in `StockDocumentPdfRenderer`) → PASS. `scripts/remote.sh check inventory` → 0 failed.
- [ ] **Step 5: Commit** `feat(inventory): product, location and batch barcode labels`.

---

### Task 9: Opening-stock import

**Files:**
- Create (inventory): `INV/imports/OpeningStockService.java`, `OpeningStockController.java`, `OpeningStockDtos.java`
- Create (integration): `INT/opening/OpeningStockController.java`, `OpeningStockService.java`, `OpeningStockDtos.java`, `XlsxReader.java`, `OpeningStockTemplate.java`; `backend/integration/src/main/resources/db/migration/V7__opening_stock_import.sql`
- Modify: `INT/domain/HttpDomainGateway.java` (one method on `userClient`), `INT/importing/ImportDtos.java` + `ImportService.list` (jobs without a connection are listed), `backend/integration/build.gradle` (`coverageIncludes`), `docs/contracts/openapi/integration.json` (re-freeze in Task 13)
- Test: `INVT/imports/OpeningStockIT.java`; `backend/integration/src/test/java/com/marianciuc/nexifly/integration/opening/XlsxReaderTest.java`, `OpeningStockServiceTest.java`, `OpeningStockControllerWebTest.java`

**Interfaces:**
- inventory: `POST /api/v1/inventory/opening-stock?dryRun=true|false` (`Roles.PRODUCT_WRITE`), body `{rows:[{rowNo, sku, name, gtin, unit, vat, group, warehouse, location, quantity, unitCost, batchNo, expiry}]}` (all strings) → `{valid, productsToCreate, productsExisting, stockLines, documentNumbers:[…], issues:[{rowNo, column, code, message}]}`. One transaction; any issue on apply → rollback and the same report with `valid=false` (HTTP 422). Apply creates missing products, then one posted **PW** per warehouse with note `Bilans otwarcia`, counted once per document by `PlanUsage.countUserDocument`.
- integration: `POST /api/v1/imports/opening-stock/validate` and `/apply`, body `{fileName, content, contentBase64, encoding, idempotencyKey}`; `@PreAuthorize("hasAnyRole('COMPANY_ADMIN','WAREHOUSE_SUPERVISOR')")`; no connection, no `API` feature check. `GET /api/v1/imports/opening-stock/template?format=csv|xlsx`. `.xlsx` by file name → `XlsxReader`, otherwise `ImportParser`. `V7`: `import_jobs.connection_id` nullable, `ck_import_jobs_kind` re-created with `OPENING_STOCK`.
- Columns: `sku`*, `name`*, `gtin`, `unit`, `vat`, `group`, `warehouse`*, `location`, `quantity`, `unit_cost`, `batch_no`, `expiry` (header match is case-insensitive, trimmed). Row without quantity → product only.

- [ ] **Step 1: Tests**

```java
// XlsxReaderTest (build fixtures in the test with ZipOutputStream)
readsSharedAndInlineStrings(); numericCellComesAsPlainText();   // 5901234123457 stored as number → "5901234123457", not 5.90123E+12 (Review Focus 3)
skipsFullyBlankRows(); rejectsDoctypeAndExternalEntity(); rejectsMoreThan5000Rows(); rejectsInflatedOver50MiB(); notAZipIsFileRejected();
// OpeningStockIT (inventory)
dryRunWritesNothing();                 // counts of products, batches, documents, outbox unchanged
applyCreatesProductsAndOnePwPerWarehouse();   // note "Bilans otwarcia", plan usage +1 per document
existingSkuIsReusedNotDuplicated(); rowWithoutQuantityCreatesOnlyProduct();
quantityFormats();                     // "12,0" and "1 200" accepted as 12 and 1200; "1,5" and "-3" → issue on column quantity
sameSkuTwoNamesIsIssue(); unknownWarehouseIsIssue(); badGtinIsIssue(); badExpiryIsIssue(); unknownUnitIsIssue();
applyWithOneBadRowRollsBackEverything();      // 422, nothing written
documentLimitOnStartPlan();            // 50 documents already this month → 402 PLAN_LIMIT_EXCEEDED, nothing written
operatorIs403(); locationOnStartPlanFallsToDefault();
// OpeningStockServiceTest / ControllerWebTest (integration, MockRestServiceServer + @WebMvcTest)
forwardsUserJwtNotSystemToken(); csvWindows1250Decoded(); applyStoresJobWithoutConnection(); sameIdempotencyKeyReturnsStoredJob();
inventory422IsReturnedAsReport(); salesManagerIs403(); templateHasAllTwelveColumns();
```

- [ ] **Step 2–4:** FAIL → implement → PASS.
- [ ] **Step 5:** `scripts/remote.sh check inventory integration` → 0 failed. **Commit** `feat(integration,inventory): opening stock import from CSV and XLSX without a connection`.

---

### Task 10: Stocktake extra lines, similarity, hints from a stocktake, compensated INW

**Files:**
- Create: `MIG/V17__mixup.sql`, `INV/mixup/MixupHint.java`, `MixupHintRepository.java`, `ProductSimilarity.java`, `MixupProperties.java`, `StocktakeMixupService.java`, `MixupController.java`, `MixupDtos.java`; `INV/documents/StocktakeCompensations.java` (port interface)
- Modify: `INV/documents/StocktakeService.java:205-430` (add line, post with compensation), `INV/documents/StocktakeLine.java` (`productId`, `locationId`, `added`), `INV/documents/StockDocumentLine.java` (`reason`, `linkedLineId`), stocktake controller, `backend/inventory/src/main/resources/application.yaml` (`inventory.mixup.*`), `backend/inventory/build.gradle`
- Test: `INVT/mixup/ProductSimilarityTest.java`, `INVT/mixup/StocktakeMixupIT.java`, `INVT/documents/StocktakeAddLineIT.java`

**Interfaces:**
- Produces: table `mixup_hints(id uuid PK, company_id, warehouse_id, source varchar(24) CHECK IN ('STOCKTAKE','ISSUE_REFUSED','REPEATED_PAIR','MIRRORED_USAGE','RECEIPT_ERROR'), stocktake_id uuid NULL, shortage_product_id, surplus_product_id, shortage_qty int, surplus_qty int, score numeric(4,2), value_diff numeric(15,2), status varchar(12) CHECK IN ('NEW','ACCEPTED','DISMISSED'), decided_by varchar(255) NULL, decided_at timestamptz NULL, created_at)`, unique `(stocktake_id, shortage_product_id, surplus_product_id)` where `stocktake_id IS NOT NULL`; `stock_document_lines.reason varchar(32) NULL`, `linked_line_id uuid NULL`; `stocktake_lines.product_id uuid`, `location_id uuid NULL`, `added boolean NOT NULL DEFAULT false` (backfill `product_id` from the line's batch).
- `ProductSimilarity.score(ProductFacts a, ProductFacts b)` → `double` in `[0,1]` with the weights of ruling 5; `ProductFacts(UUID id, String name, String groupName, String brand, String gtin, String locationCode, BigDecimal unitCost)`. Adjacent location = same zone and the same code up to the last dash segment.
- REST: `POST /api/v1/inventory/stocktakes/{id}/lines` `{productId, locationId, counted}` (`Roles.STOCK_DOC_WRITE`; status `COUNTING` only); `GET /api/v1/inventory/stocktakes/{id}/mixup-hints` (builds missing pairs, returns all); `GET /api/v1/inventory/mixup-hints?status=&warehouseId=`; `POST /api/v1/inventory/mixup-hints/{id}/accept`, `/dismiss` (`Roles.PRODUCT_READ` to read, `Roles.STOCK_DOC_APPROVE` or `COMPANY_ADMIN` to decide).
- Port `StocktakeCompensations.acceptedFor(UUID stocktakeId)` → `List<Compensation(UUID shortageProductId, UUID surplusProductId)>`, implemented in `mixup`.

- [ ] **Step 1: Tests**

```java
// ProductSimilarityTest
sameGroupSimilarNameNeighbourBinScoresAboveThreshold();   // "Taśma pakowa 48mm brąz" vs "Taśma pakowa 48mm przezr." ≥ 0.50
unrelatedProductsScoreBelow();                            // "Folia stretch" vs "Rękawice nitrylowe" < 0.50
missingFieldsDoNotThrowAndScoreZeroForThatFeature();
// StocktakeAddLineIT
addsLineForProductNotOnSheetAndPostingCreatesBatch();     // INW line +3, new batch on_hand 3 in the given location, unit cost = product unit cost
duplicateOfExistingSheetLineIsRejected();                 // Review Focus 5 → STOCKTAKE_INVALID with its existing HTTP status, no second batch
addAfterCountingClosedIsRejected();                       // same code and status `saveCounts` already uses for a closed stocktake
foreignProductIs404(); locationOfAnotherWarehouseIs404();
// StocktakeMixupIT
pairFoundForShortageXSurplusY();        // X −4, Y +5 similar → one NEW hint qty 4/5, value_diff = 4×(costY−costX)
noPairWhenQuantitiesIncomparable();     // −1 vs +40 → ratio < 0.5
dismissedPairIsNotOfferedAgainInSameStocktake();
acceptedPairPostsCompensatedLines();    // INW: X −4 and Y +4 reason STOCKTAKE_MIXUP with linked_line_id both ways; Y +1 as ordinary surplus
hintsNeverPostAnything();               // GET hints + accept → on_hand unchanged until the stocktake is posted
foreignHintIs404(); operatorCannotDecide();
```

- [ ] **Step 2–4:** FAIL → implement → PASS. `scripts/remote.sh check inventory` → 0 failed (watch `noPackageCycles`: `documents` must reference only the port).
- [ ] **Step 5: Commit** `feat(inventory): stocktake extra lines, mix-up hints and compensated INW`.

---

### Task 11: Movement anomalies (nightly job)

**Files:**
- Create: `MIG/V18__mixup_signals.sql`, `INV/mixup/IssueRefusalLog.java`, `MixupPairMemory.java`, `MovementAnomalyRules.java`, `MovementAnomalyJob.java`; port `INV/documents/IssueRefusals.java`
- Modify: `INV/documents/StockDocumentService.java` (`postIssue`: on insufficient stock call the port in a `REQUIRES_NEW` transaction, then rethrow), `application.yaml` (`inventory.mixup.cron: 0 15 3 * * *`)
- Test: `INVT/mixup/MovementAnomalyRulesIT.java`, extend `INVT/.../ScheduledJobsLockTest.java` expectations if it enumerates jobs

**Interfaces:**
- Consumes: `ProductSimilarity`, `MixupHintRepository`, `LowStockMonitor` is not involved.
- Produces: tables `issue_refusals(id, company_id, warehouse_id, product_id, document_type, requested int, available int, at timestamptz)`, `mixup_pair_memory(company_id, warehouse_id, product_a, product_b, kind varchar(24) CHECK IN ('MANUAL_COMPENSATION','RECEIPT_CORRECTION'), seen_at, PRIMARY KEY (company_id, warehouse_id, product_a, product_b, kind))` (`product_a < product_b`); `MovementAnomalyRules.run(UUID companyId, LocalDate today)` → number of hints created; job `@SchedulerLock(name = "inventory-mixup-anomalies", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")`, zone `Europe/Warsaw`. A remembered pair adds 0.15 to the score (capped at 1.0). An open (`NEW`) hint for the same pair and source is not duplicated. The hint's action is on the client: "create a stocktake for these two products" (Task 12).

- [ ] **Step 1: Tests** — one per rule plus the negatives:

```java
issueRefusedWithIdleSimilarProduct();     // WZ of X refused; similar Y on hand, no issue for 14 days → hint ISSUE_REFUSED; Y moved yesterday → none
refusalIsRecordedEvenThoughPostingRolledBack();
repeatedPairInTwoConsecutiveStocktakes(); // → REPEATED_PAIR; with a clean stocktake in between → none
mirroredUsageBreak();                     // X usage doubles, Y halves from one date, sum within 15 % → MIRRORED_USAGE
manualCompensationIsRememberedNotHinted();// RW X 6 + PW Y 6 same day → no hint, memory row; later rule scores +0.15
receiptErrorWithCorrectionIsRemembered(); // PZ X, PZK −, PZ Y within 3 days same supplier → memory row only
receiptWithoutCorrectionAndRefusalsOfY(); // → RECEIPT_ERROR hint
rulesOnlyPairSimilarProductsInOneWarehouse(); openHintNotDuplicatedOnSecondRun(); nothingIsPosted();
```

- [ ] **Step 2–4:** FAIL → implement → PASS. `scripts/remote.sh check inventory` → 0 failed.
- [ ] **Step 5: Commit** `feat(inventory): nightly movement-anomaly rules for mix-up hints`.

---

### Task 12: Frontend — products, document line dialog, locations, levels

**Files:**
- Create: `FE/api/warehouse/products.ts`, `FE/api/warehouse/locations.ts` (hooks + inline fixtures, pattern of `FE/api/warehouse/warehouses.ts`); `FE/features/warehouse/products/ProductsScreen.tsx`, `ProductCardScreen.tsx`, `ProductDialog.tsx`, `ProductUnitsSection.tsx`, `PublishProductDialog.tsx`, `ProductPicker.tsx`; `FE/features/warehouse/locations/LocationsPanel.tsx`, `LocationDialog.tsx`, `MoveBatchDialog.tsx`; `FE/routes/supplier/inventory.products.tsx`, `inventory.products.index.tsx`, `inventory.products.$productId.tsx`; `FE/features/warehouse/stock/StockLevelDialog.tsx` (replaces `SetReorderPointDialog.tsx`)
- Modify: `FE/api/warehouse/documents.ts:142-218,390-409` (delete `OFFER_OPTIONS`, `offerFor`; line payload carries `productId`), `FE/features/warehouse/documents/DocumentLineDialog.tsx`, `FE/api/warehouse/stocktakes.ts:112-283` (delete `STOCKTAKE_ZONES`), `FE/features/warehouse/stocktake/NewStocktakeDialog.tsx`, `stocktake-model.ts`, `FE/features/warehouse/warehouses/WarehousesScreen.tsx`, `WarehouseDialog.tsx` (remove the zones text field), `FE/features/warehouse/stock/StockScreen.tsx`, `FE/api/warehouse/queries.ts:52-66`, `FE/workspaces/warehouse/menu.ts`, `FE/lib/access/screens.ts`, `FE/lib/access/can.ts`, `FE/api/query-keys.ts`, `FE/api/company/queries.ts` (add `useHasFeature`), `FE/locales/{pl,en,ru}/warehouse.json`
- Test: `FE/features/warehouse/products/ProductsScreen.test.tsx`, `ProductPicker.test.tsx`, `FE/features/warehouse/documents/DocumentLineDialog.test.tsx`, `FE/features/warehouse/locations/LocationsPanel.test.tsx`, `FE/features/warehouse/stock/StockLevelDialog.test.tsx`

**Interfaces:**
- Consumes: Tasks 1, 2, 5, 6, 7 REST.
- Produces: hooks `useProductsQuery({q,status,page})`, `useProductQuery(id)`, `useSaveProductMutation()`, `useArchiveProductMutation()`, `useProductUnitsQuery(id)`, `useSaveProductUnitsMutation()`, `usePublishProductMutation()`, `useUnitsQuery()`, `useZonesQuery(warehouseId)`, `useLocationsQuery(warehouseId)`, `useSaveZoneMutation()`, `useSaveLocationMutation()`, `useMoveBatchMutation()`, `useSaveStockLevelMutation()`; `useHasFeature(code: PlanFeatureCode): boolean` (true while the subscription is loading, like `useMarketEnabled`); component `<ProductPicker value onChange allowCreate />` (debounced search 250 ms, option "＋ Nowy towar" opens `ProductDialog` in place and selects the created product).
- Routes `/supplier/inventory/products`, `/supplier/inventory/products/$productId`; screen ids `SCR-320`, `SCR-321` in `screens.ts` with roles `WOP`, `WSV`, `OWN`; menu item `warehouse.nav.products` "Towary" placed after "Stany".

- [ ] **Step 1: Write the component tests** (vitest + Testing Library, fixtures mode):

```ts
// ProductsScreen
it('lists products and filters by search text');
it('opens the create dialog and shows the new product without a GTIN');
it('shows "Wystaw na rynku" only when MARKET is enabled and the product is unpublished');
it('maps PRODUCT_SKU_EXISTS to the sku field error');
// ProductPicker / DocumentLineDialog
it('searches by API instead of a fixed list and sends productId in the line');
it('creates a product from the dialog and keeps the entered quantity');
it('offers the base unit and the product\'s additional units; shows the base equivalent "3 karton = 36 szt."');
// LocationsPanel
it('without BIN_LOCATIONS shows the single default location and a link to /company/subscription, no add buttons');
it('with BIN_LOCATIONS adds a zone and a location; LOCATION_CODE_EXISTS lands on the code field');
// StockLevelDialog
it('rejects max below min before submitting'); it('saves min, max and reorder quantity');
// NewStocktakeDialog
it('lists the real zones of the chosen warehouse');
```

- [ ] **Step 2: Run** `corepack pnpm test -- products locations DocumentLineDialog StockLevelDialog` → FAIL. **Step 3: Implement.** Product card sections: data, units, levels per warehouse, movements (reuse the batch-trace table component where it fits), label button (wired in Task 13), publication state. Plan errors keep using the global `PlanUpgradeDialog` — do not add local 402 banners (`isPlanRestriction`). **Step 4: Run** → PASS.

- [ ] **Step 5:** `corepack pnpm validate:locale` → OK; `scripts/remote.sh ci frontend` → all jobs passed.
- [ ] **Step 6: Look at it.** `scripts/remote.sh up inventory`; with the tunnel open `localhost:3000`, sign in as the e2e11-style warehouse-only user and as `seller` from the seeds; walk products list → card → PZ with a new product from the dialog → locations on the warehouse screen; capture screenshots (Playwright script in the scratchpad) and read them; fix what looks wrong; save final ones as `docs/superpowers/w2-screens/ws1-products.png`, `ws1-product-card.png`, `ws1-line-dialog.png`, `ws1-locations.png`.
- [ ] **Step 7: Commit** `feat(frontend): products, product picker in document lines, locations, stock levels`.

---

### Task 13: Frontend — import, labels, mix-up hints, first-run steps; E2E; contracts; vault

**Files:**
- Create: `FE/api/warehouse/opening-stock.ts`, `labels.ts`, `mixups.ts`; `FE/features/warehouse/import/OpeningStockScreen.tsx`; `FE/features/warehouse/mixups/MixupsScreen.tsx`, `StocktakeMixupPanel.tsx`; `FE/features/warehouse/labels/PrintLabelsDialog.tsx`; `FE/features/warehouse/stock/FirstRunSteps.tsx`; `FE/features/warehouse/stocktake/AddStocktakeLineDialog.tsx`; routes `FE/routes/supplier/inventory.import.tsx`, `inventory.mixups.tsx`; `frontend/e2e/real-backend-e2e12-standalone-warehouse.spec.ts`
- Modify: `FE/components/forms/FileUpload.tsx` (accept `.csv`, `.xlsx`), `FE/features/warehouse/stocktake/StocktakeSheetScreen.tsx`, `PostStocktakeDialog.tsx`, `FE/features/warehouse/stock/StockScreen.tsx`, `FE/features/warehouse/documents/DocumentDetailScreen.tsx` (print labels for a PZ), `FE/features/warehouse/batches/*` (batch label, move batch), `FE/workspaces/warehouse/menu.ts`, `FE/lib/access/screens.ts`, `can.ts`, locales; `docs/contracts/openapi/inventory.json`, `integration.json`, `docs/contracts/frontend-api-map.md`; `frontend/e2e/real-backend-helpers.ts` only if a helper is missing
- Test: `OpeningStockScreen.test.tsx`, `MixupsScreen.test.tsx`, `StocktakeMixupPanel.test.tsx`, `FirstRunSteps.test.tsx`, `PrintLabelsDialog.test.tsx`

**Interfaces:**
- Consumes: Tasks 8–11 REST; `ProductPicker`, `useHasFeature` from Task 12.
- Produces: routes `/supplier/inventory/import` (`SCR-322`, roles `WSV`, `OWN`), `/supplier/inventory/mixups` (`SCR-323`, roles `WOP`, `WSV`, `OWN`); menu items "Import stanów" and "Przesorty" (with the count of `NEW` hints as a badge).

- [ ] **Step 1: Component tests**

```ts
it('validates the file first, shows issues by row and column, keeps "Zastosuj" disabled while there are issues');   // OpeningStockScreen
it('sends .xlsx as contentBase64 and .csv as text'); it('downloads the template');
it('lists NEW hints with both products, quantities and score; "Utwórz inwentaryzację" opens the stocktake dialog with both products');   // MixupsScreen
it('accept and dismiss update the row; a hint from a stocktake shows the value difference');   // StocktakeMixupPanel
it('shows three steps and ticks each one from real data: warehouse exists, a product exists, a batch exists');   // FirstRunSteps
it('hides the steps once all three are done');
it('requests the PDF with the chosen format and copies and opens it');   // PrintLabelsDialog
```

- [ ] **Step 2–4:** FAIL → implement → PASS; `corepack pnpm validate:locale`; `scripts/remote.sh ci frontend` → all jobs passed.

- [ ] **Step 5: E2E `real-backend-e2e12-standalone-warehouse.spec.ts`** ("new firm: product → PZ → WZ → stocktake with a mix-up"), one attempt, `gotoSettled` for navigations, registration helpers copied from e2e11 (`randomNip`, `inviteToken`):
  1. register a company with the "Magazyn" choice, set the password, sign in → lands on stock with the three first-run steps;
  2. create a warehouse; create products `Taśma pakowa 48 mm brązowa` and `Taśma pakowa 48 mm przezroczysta` without GTIN (second one from the PZ line dialog);
  3. post a PZ 20 + 20; post an RW 6 of the brown one; 
  4. start a stocktake, count brown 18 (+4) and transparent 16 (−4); the panel shows one hint; accept it; post → INW has two linked `STOCKTAKE_MIXUP` lines; stock 18 / 16;
  5. API assertions through `api(...)`: `GET /api/v1/catalog/offers?ids=<both ids>` is empty; no `OfferUpserted` for them; `dltGrowth` is zero;
  6. screenshots `ws1-e2e12-*.png` into `docs/superpowers/w2-screens/`.

  Run: `scripts/remote.sh up` then `scripts/remote.sh e2e e2e/real-backend-e2e12-standalone-warehouse.spec.ts` → passed.

- [ ] **Step 6: Whole-stream verification on the host**
  - `scripts/remote.sh check inventory integration analytics orders rfq notification logistic` → 0 failed in each.
  - `scripts/remote.sh e2e` (all real-backend specs) → all passed (`real-backend-golden-path` may be re-run alone if it loses the shared cart race with e2e01; record that if it happens).
  - Coverage of `inventory/product`, `location`, `label`, `mixup`, `integration/opening` ≥ 75 % lines and branches (`./gradlew jacocoTestReport` on the host, then `python3 /tmp/cov.py`).
  - `python3 docs/contracts/scripts/extract_error_codes.py --check`; `bash docs/contracts/scripts/check_contracts.sh`; `bash docs/contracts/scripts/freeze_openapi.sh` to refresh `inventory.json` and `integration.json`, review the diff (only additions plus the documented `zones` change), then `freeze_openapi.sh --check` → all ok.
  - `git status backend/*/src/test/resources/archunit_store` → clean.
  - The stand data rehearsals of Tasks 1, 5, 6, 7, 10, 11 are in their reports; drop the scratch database `nexlify_ws1_check`.

- [ ] **Step 7: Vault** (`/Users/vladimirmarianciuc/Documents/Obsidian/DYPLOMA`, follow its own CLAUDE.md): BL rows in note 26, packages in 61, ADR-036 "Towar firmy; oferta jako publikacja towaru ze wspólnym identyfikatorem" and ADR-037 "Strefy i lokalizacje, jednostki miary" in 28, inventory notes 33 and 34, DDL in 07, glossary 27. Every number comes from this task's command output.

- [ ] **Step 8: Commit** `feat(frontend): opening stock import, labels, mix-up hints, first-run steps; e2e12; contracts`.
