-- PERF-VRP demonstration pool: the 60 shipments of vrp_demo60_source.sql cloned to the free date 2027-03-04; removed by vrp_pool.py --clean
BEGIN;
CREATE TEMP TABLE d AS SELECT * FROM logistic.shipments WHERE number BETWEEN 'DST/2026/12/9600' AND 'DST/2026/12/9659' AND pool_date='2026-12-14' ORDER BY number;
UPDATE d SET id=('ee000004-0000-0000-0000-'||lpad(right(number,4),12,'0'))::uuid, number='PERF-270304-'||right(number,4),
  order_id=gen_random_uuid(), window_from=window_from+interval '80 days', window_to=window_to+interval '80 days', pool_date='2027-03-04',
  status='READY_FOR_PLANNING', trip_id=NULL, planning_run_id=NULL, allocated_cost=NULL, transfer_price=NULL, solo_cost=NULL,
  pickup_eta=NULL, delivery_eta=NULL, picked_up_at=NULL, delivered_at=NULL, attempts=0, carry_over=0, version=0;
INSERT INTO logistic.shipments SELECT * FROM d ORDER BY number ON CONFLICT (id) DO NOTHING;
COMMIT;
SELECT count(*), count(distinct seller_company_id), sum(weight_kg), min(window_from), max(window_to) FROM logistic.shipments WHERE pool_date='2027-03-04';
