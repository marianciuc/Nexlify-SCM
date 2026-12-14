-- Numbers the product screen explains, stored with the result so they always add up to the stored reorder point:
-- {d, dlt, safetyStock, leadTimeWeeks, sigmaLWeeks, sigmaE, sigmaESource, observations[]}; null when there is no plan.
ALTER TABLE forecast_results ADD COLUMN calc JSONB;
