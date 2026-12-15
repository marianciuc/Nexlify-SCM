#!/usr/bin/env python3
"""PERF-VRP pools (vault note 16 §6, NFR-009): synthetic READY_FOR_PLANNING shipments of the demo carrier.

The public API cannot create shipments (they come from ShipmentReady), so PERF-VRP needs a seeded pool. This prints
SQL for three far-future pool dates with 25 / 50 / 100 shipments (fixed seed → identical pools on every stand):
pickups in the four demo depot cities (SZC1, WAW1, POZ1, GDA1), drop-offs inland within ~60 km, window 08:00–17:00,
200–1500 kg. Ids start with ee0000, numbers with PERF-, so the clean-up touches nothing else.

  python3 perf/seed/vrp_pool.py --snap http://localhost:8989 | docker exec -i nexlify-postgres psql -U postgres -d nexlify_logistic

With --snap every point is moved onto the road graph (GraphHopper /nearest) and a pair is redrawn until car and
truck can route pickup → drop-off; without it the raw random points are used (some miss the graph → the run falls
back to haversine, MatrixSource FALLBACK).
  DATES=2027-03-01,2027-03-02,2027-03-03 RUNS=3 perf/.bin/k6 run perf/vrp.js                     # measure
  python3 perf/seed/vrp_pool.py --clean | docker exec -i nexlify-postgres psql -U postgres -d nexlify_logistic
"""
import json
import math
import random
import sys
import urllib.request
import uuid

DEPOTS = {'SZC1': (53.4129, 14.5869), 'WAW1': (52.3069, 21.0333), 'POZ1': (52.3842, 16.8754), 'GDA1': (54.3712, 18.6731)}
# drop-off boxes (lat from, lat to, lng from, lng to) inland of each depot: Szczecin lies at the German border and
# Gdańsk on the coast, so a symmetric box would put points in Germany or the Baltic, outside the GraphHopper graph
DROP = {'SZC1': (53.05, 53.75, 14.65, 15.60), 'WAW1': (51.95, 52.65, 20.45, 21.60),
        'POZ1': (52.00, 52.75, 16.35, 17.45), 'GDA1': (53.85, 54.40, 17.95, 18.75)}
PICK = {'SZC1': (53.38, 53.46, 14.55, 14.70), 'WAW1': (52.20, 52.32, 20.90, 21.10),
        'POZ1': (52.36, 52.44, 16.85, 17.00), 'GDA1': (54.30, 54.38, 18.55, 18.65)}
POOLS = [('2027-03-01', 25, '01'), ('2027-03-02', 50, '02'), ('2027-03-03', 100, '03')]
CARRIER = '00000000-0000-0000-0000-000000000001'
SELLER = '00000000-0000-0000-0000-000000000020'
BUYER = '00000000-0000-0000-0000-000000000010'


def clean():
    # rejected runs keep their shipment links; unlink, then drop the synthetic rows and the runs of those dates
    return """BEGIN;
UPDATE logistic.shipments SET planning_run_id = NULL WHERE id::text LIKE 'ee0000%';
DELETE FROM logistic.shipments WHERE id::text LIKE 'ee0000%' AND number LIKE 'PERF-%';
COMMIT;"""


def _get(url):
    with urllib.request.urlopen(url, timeout=15) as r:
        return json.loads(r.read())


def snapped_pair(gh, pb, db):
    """Pickup / drop-off on the road graph, routable by car and truck (redrawn otherwise)."""
    while True:
        pts = [(random.uniform(b[0], b[1]), random.uniform(b[2], b[3])) for b in (pb, db)]
        if not gh:
            return pts
        try:
            pts = [tuple(reversed(_get(f'{gh}/nearest?point={lat},{lng}')['coordinates'])) for lat, lng in pts]
            for profile in ('car', 'truck'):
                _get(f'{gh}/route?point={pts[0][0]},{pts[0][1]}&point={pts[1][0]},{pts[1][1]}'
                     f'&profile={profile}&calc_points=false')
            return pts
        except OSError:
            continue


def seed(gh=None):
    random.seed(2026)
    out = ['BEGIN;']
    for date, n, tag in POOLS:
        for i in range(n):
            code = random.choice(list(DEPOTS))
            (pla, plo), (dla, dlo) = snapped_pair(gh, PICK[code], DROP[code])
            w = random.randint(200, 1500)
            hu = math.ceil(w / 600)
            sid = f'ee0000{tag}-0000-0000-0000-{i:012d}'
            oid = str(uuid.UUID(int=random.getrandbits(128)))
            out.append(
                'INSERT INTO logistic.shipments (id, number, kind, order_id, order_number, seller_company_id, '
                'buyer_company_id, carrier_company_id, sender_name, receiver_name, pickup_address, pickup_lat, '
                'pickup_lng, dropoff_address, dropoff_city, dropoff_lat, dropoff_lng, window_from, window_to, '
                'pool_date, weight_kg, volume_m3, floor_units, ldm, hu_count, max_hu_length_mm, max_hu_height_mm, '
                f"status, risk) VALUES ('{sid}', 'PERF-{date[2:4]}{date[5:7]}{date[8:]}-{i:03d}', 'ORDER', '{oid}', "
                f"'PERF-VRP', '{SELLER}', '{BUYER}', '{CARRIER}', 'PERF sender {code}', 'PERF receiver {i}', "
                f"'PERF pickup', {pla:.5f}, {plo:.5f}, 'PERF drop-off', 'PERF', {dla:.5f}, {dlo:.5f}, "
                f"('{date}'::date + time '08:00') AT TIME ZONE 'Europe/Warsaw', "
                f"('{date}'::date + time '17:00') AT TIME ZONE 'Europe/Warsaw', '{date}', {w}, {w / 350:.2f}, "
                f"{round(w / 60)}, {0.4 * hu:.1f}, {hu}, 1200, 1400, 'READY_FOR_PLANNING', 'LOW') "
                'ON CONFLICT (id) DO NOTHING;')
    out.append('COMMIT;')
    return '\n'.join(out)


if __name__ == '__main__':
    snap = sys.argv[sys.argv.index('--snap') + 1].rstrip('/') if '--snap' in sys.argv else None
    print(clean() if '--clean' in sys.argv else seed(snap))
