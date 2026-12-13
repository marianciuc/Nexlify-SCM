-- WS-6 §5.13 "Dostawa własna": a marketplace order carried by the seller's own fleet (OrderSubmitted.deliveryMode =
-- SELLER) is invoiced by the seller without commission - its delivery is not platform revenue and has no platform
-- logistics cost to wait for. Every order projected before was carried by the platform fleet.
ALTER TABLE platform_revenue_facts
    ADD COLUMN delivery_mode VARCHAR(8) NOT NULL DEFAULT 'PLATFORM' CHECK (delivery_mode IN ('PLATFORM', 'SELLER'));
