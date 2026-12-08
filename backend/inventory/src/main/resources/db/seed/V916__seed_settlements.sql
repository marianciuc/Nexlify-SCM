-- Dev-only (WS-4 spec §6.4, §10): the demo sales order carries the advance of the demo ZAL FZ/2026/12/0001, which the
-- billing seed pairs with its payment. Orders created before V29 start at 0 (no backfill from billing's schema).
UPDATE sales_orders SET advance_gross = 1000.00 WHERE id = '91400000-0000-0000-0000-000000000030' AND advance_gross = 0;
