INSERT IGNORE INTO coupons (code, description, discount_type, discount_value, max_discount_amount, min_order_amount, valid_from, valid_to, per_user_limit, total_usage_limit, stackable, active) VALUES
('WELCOME10', '10% off for new users (max 100)',        'PERCENT', 10, 100,  500,  '2026-01-01 00:00:00', '2027-12-31 23:59:59', 1, NULL, FALSE, TRUE),
('FLAT200',   'Flat 200 off on orders above 1500',      'FLAT',    200, NULL, 1500, '2026-01-01 00:00:00', '2027-12-31 23:59:59', 3, NULL, TRUE,  TRUE),
('LOYAL100',  'Flat 100 loyalty reward (stackable)',    'FLAT',    100, NULL, 0,    '2026-01-01 00:00:00', '2027-12-31 23:59:59', 2, NULL, TRUE,  TRUE),
('EXTRA5',    'Extra 5% off (stackable)',               'PERCENT', 5,   NULL, 0,    '2026-01-01 00:00:00', '2027-12-31 23:59:59', 5, NULL, TRUE,  TRUE),
('BIGSALE30', '30% off up to 500 on orders above 2000', 'PERCENT', 30, 500,  2000,  '2026-01-01 00:00:00', '2027-12-31 23:59:59', 1, 100,  FALSE, TRUE),
('SUMMER25',  'Expired summer sale',                    'PERCENT', 25, NULL, 0,    '2025-04-01 00:00:00', '2025-06-30 23:59:59', 1, NULL, TRUE,  TRUE);

INSERT IGNORE INTO coupon_incompatibilities (coupon_id, incompatible_coupon_id)
SELECT a.id, b.id FROM coupons a, coupons b WHERE a.code = 'FLAT200' AND b.code = 'EXTRA5';
