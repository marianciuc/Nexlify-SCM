import { test } from '@playwright/test';

import { realBackendOnly } from './real-backend-helpers';

/**
 * E2E-07 "Proof of Delivery photos" (flow 40 §5 checkpoint 7, flow 42, BL-25) — BLOCKED by a missing backend
 * capability in logistic, kept as `fixme` so the gap stays visible in the suite.
 *
 * Wanted: on a fresh trip created by the test (never TR-0427), the driver uploads a PoD photo for a delivery stop
 * (JPEG/PNG, size limit → 413/422 on an oversized or non-image file), logistic stores it, and the buyer and the
 * seller of the delivered order download the same bytes (content type + length), while a foreign company gets 404.
 *
 * Today (dev, 27.11.2026): the driver event `DELIVERED` (`POST /api/v1/logistics/driver/trips/{number}/events`)
 * stores only `{podId, signerName, photos: <count>, signedAt}` on the stop (DriverService.deliver); no service accepts
 * multipart (`MultipartFile` occurs nowhere in backend/), there is no blob store and no download endpoint — the POD
 * transport document (DocumentService) carries no photos. E2E-01 already asserts the existing part
 * (receiver name + photo count → DELIVERED).
 */
realBackendOnly();

test.fixme('E2E-07: driver uploads a PoD photo, buyer and seller download it (needs PoD file storage in logistic)', async () => {
  // Contract to implement in logistic first, e.g.:
  //   POST /api/v1/logistics/driver/trips/{number}/stops/{stopId}/pod/photos   multipart file → 201 {id, contentType, size}
  //   GET  /api/v1/logistics/pod/photos/{id}                                    → bytes (buyer / seller of the order, carrier)
});
