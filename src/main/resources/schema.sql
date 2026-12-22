CREATE TABLE IF NOT EXISTS coupons (
  id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
  code                VARCHAR(50)  NOT NULL UNIQUE,
  description         VARCHAR(255),
  discount_type       ENUM('PERCENT','FLAT') NOT NULL,
  discount_value      DECIMAL(12,2) NOT NULL,
  max_discount_amount DECIMAL(12,2) NULL,
  min_order_amount    DECIMAL(12,2) NOT NULL DEFAULT 0,
  valid_from          DATETIME NOT NULL,
  valid_to            DATETIME NOT NULL,
  per_user_limit      INT NOT NULL DEFAULT 1,
  total_usage_limit   INT NULL,
  stackable           BOOLEAN NOT NULL DEFAULT FALSE,
  active              BOOLEAN NOT NULL DEFAULT TRUE,
  created_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS coupon_incompatibilities (
  coupon_id              BIGINT NOT NULL,
  incompatible_coupon_id BIGINT NOT NULL,
  PRIMARY KEY (coupon_id, incompatible_coupon_id),
  CONSTRAINT fk_inc_a FOREIGN KEY (coupon_id) REFERENCES coupons(id) ON DELETE CASCADE,
  CONSTRAINT fk_inc_b FOREIGN KEY (incompatible_coupon_id) REFERENCES coupons(id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS redemptions (
  id              BIGINT AUTO_INCREMENT PRIMARY KEY,
  coupon_id       BIGINT NOT NULL,
  user_id         VARCHAR(64) NOT NULL,
  order_id        VARCHAR(64) NOT NULL,
  discount_amount DECIMAL(12,2) NOT NULL,
  cart_subtotal   DECIMAL(12,2) NOT NULL,
  redeemed_at     DATETIME NOT NULL,
  UNIQUE KEY uq_order_coupon (order_id, coupon_id),
  KEY idx_user_coupon (user_id, coupon_id),
  CONSTRAINT fk_red_coupon FOREIGN KEY (coupon_id) REFERENCES coupons(id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS decision_audit (
  id              BIGINT AUTO_INCREMENT PRIMARY KEY,
  order_id        VARCHAR(64)   NOT NULL,
  user_id         VARCHAR(64)   NOT NULL,
  eval_mode       VARCHAR(20)   NOT NULL,
  requested_codes VARCHAR(500)  NOT NULL,
  subtotal        DECIMAL(12,2) NOT NULL,
  total_discount  DECIMAL(12,2) NOT NULL,
  final_amount    DECIMAL(12,2) NOT NULL,
  any_applied     BOOLEAN       NOT NULL,
  decisions_json  TEXT          NOT NULL,
  created_at      DATETIME(3)   NOT NULL,
  KEY idx_audit_order (order_id),
  KEY idx_audit_user (user_id)
) ENGINE=InnoDB;
