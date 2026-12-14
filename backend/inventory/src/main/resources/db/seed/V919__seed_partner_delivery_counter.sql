-- Dev-only demo data (profile local). V918 inserted the sales order ZS/2026/12/0001 of Mega-Trade directly, without
-- moving the ZS counter, so the first real sales order of the month collided with it (uq_sales_orders_number, HTTP 500
-- on confirm). The counter now covers the seeded number; it only ever moves forward.
INSERT INTO document_counters (company_id, prefix, period, last_value)
SELECT '00000000-0000-0000-0000-000000000030', 'ZS', '2026/12', 1
WHERE EXISTS (SELECT 1 FROM sales_orders WHERE id = '91800000-0000-0000-0000-000000000030')
ON CONFLICT (company_id, prefix, period) DO UPDATE SET last_value = GREATEST(document_counters.last_value, 1);
