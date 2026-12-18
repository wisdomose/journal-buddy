-- Add GBPCAD to global instruments with conventional FX specs.
INSERT INTO "journal"."instruments"
  ("id", "user_id", "symbol", "asset_class", "base_ccy", "quote_ccy", "pip_size", "contract_size", "size_step", "price_precision", "needs_broker_check")
VALUES
  ('01a2882d-43f5-73c7-9de9-f2ac06705949', NULL, 'GBPCAD',  'fx',     'GBP', 'CAD',  0.0001, 100000, 0.01,  5, true)
ON CONFLICT ("symbol") WHERE "user_id" IS NULL DO NOTHING;
