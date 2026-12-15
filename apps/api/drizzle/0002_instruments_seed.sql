-- Global instruments (user_id null), conventional specs (PLAN.md §5). Every row is marked
-- needs_broker_check: contract sizes, size steps and index point values differ by broker, so the owner
-- checks them; a user's own row with the same symbol shadows the global one for that user.
--
--   FX            pip 0.0001 (0.01 for JPY quotes), contract 100,000, lots in steps of 0.01
--   XAUUSD        pip 0.1, contract 100 oz        XAGUSD  pip 0.01, contract 5,000 oz
--   Indices       pip (point) 1, contract 1 per point, lots in steps of 0.1, no base currency
--   Crypto (USDT) contract 1 coin; pip 1 / 0.1 / 0.01 for BTC / ETH / SOL
--
-- Ids are fixed UUIDv7 values so every database has the same global rows.
INSERT INTO "journal"."instruments"
  ("id", "user_id", "symbol", "asset_class", "base_ccy", "quote_ccy", "pip_size", "contract_size", "size_step", "price_precision", "needs_broker_check")
VALUES
  ('01a27a85-a04d-71fe-a764-bafae74bd4ed', NULL, 'EURUSD',  'fx',     'EUR', 'USD',  0.0001, 100000, 0.01,  5, true),
  ('01a27a85-a050-7067-9ac7-b3ab9d717179', NULL, 'GBPUSD',  'fx',     'GBP', 'USD',  0.0001, 100000, 0.01,  5, true),
  ('01a27a85-a050-7067-9ac7-b4cf2a1412d6', NULL, 'USDJPY',  'fx',     'USD', 'JPY',  0.01,   100000, 0.01,  3, true),
  ('01a27a85-a050-7067-9ac7-ba803fbcc465', NULL, 'GBPJPY',  'fx',     'GBP', 'JPY',  0.01,   100000, 0.01,  3, true),
  ('01a27a85-a050-7067-9ac7-bdd6a1e67775', NULL, 'XAUUSD',  'metal',  'XAU', 'USD',  0.1,    100,    0.01,  2, true),
  ('01a27a85-a050-7067-9ac7-c030f2fed0cc', NULL, 'NAS100',  'index',  NULL,  'USD',  1,      1,      0.1,   2, true),
  ('01a27a85-a051-7032-a595-f0530653012b', NULL, 'BTCUSDT', 'crypto', 'BTC', 'USDT', 1,      1,      0.001, 2, true),
  ('01a27a85-a051-7032-a595-f542894f3513', NULL, 'ETHUSDT', 'crypto', 'ETH', 'USDT', 0.1,    1,      0.01,  2, true),
  ('01a27a85-a051-7032-a595-f8ab6e4466ac', NULL, 'SOLUSDT', 'crypto', 'SOL', 'USDT', 0.01,   1,      0.1,   2, true),
  ('01a27a85-a051-7032-a595-fe2301ffafad', NULL, 'AUDUSD',  'fx',     'AUD', 'USD',  0.0001, 100000, 0.01,  5, true),
  ('01a27a85-a051-7032-a596-02dbe1dfc3f7', NULL, 'USDCAD',  'fx',     'USD', 'CAD',  0.0001, 100000, 0.01,  5, true),
  ('01a27a85-a051-7032-a596-06140228521d', NULL, 'USDCHF',  'fx',     'USD', 'CHF',  0.0001, 100000, 0.01,  5, true),
  ('01a27a85-a051-7032-a596-0b45c596c47e', NULL, 'NZDUSD',  'fx',     'NZD', 'USD',  0.0001, 100000, 0.01,  5, true),
  ('01a27a85-a051-7032-a596-0ff67c55f5c8', NULL, 'EURJPY',  'fx',     'EUR', 'JPY',  0.01,   100000, 0.01,  3, true),
  ('01a27a85-a051-7032-a596-129886d45d72', NULL, 'EURGBP',  'fx',     'EUR', 'GBP',  0.0001, 100000, 0.01,  5, true),
  ('01a27a85-a051-7032-a596-164a1cc7c722', NULL, 'XAGUSD',  'metal',  'XAG', 'USD',  0.01,   5000,   0.01,  3, true),
  ('01a27a85-a051-7032-a596-1b8bc60c938d', NULL, 'US30',    'index',  NULL,  'USD',  1,      1,      0.1,   2, true),
  ('01a27a85-a051-7032-a596-1d80cb707bfd', NULL, 'SPX500',  'index',  NULL,  'USD',  1,      1,      0.1,   2, true),
  ('01a27a85-a051-7032-a596-235899f11cc9', NULL, 'GER40',   'index',  NULL,  'EUR',  1,      1,      0.1,   2, true)
ON CONFLICT ("symbol") WHERE "user_id" IS NULL DO NOTHING;
