-- Inventory & Catalog schema.

CREATE TABLE categories (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    code        VARCHAR(50)  NOT NULL,  -- stable identifier used by other services and policies, e.g. "electronics"
    name        VARCHAR(100) NOT NULL,
    description VARCHAR(500),
    created_at  TIMESTAMP(6) NOT NULL,
    updated_at  TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_categories PRIMARY KEY (id),
    CONSTRAINT uk_categories_code UNIQUE (code)
);

CREATE TABLE products (
    id          BIGINT        NOT NULL AUTO_INCREMENT,
    sku         VARCHAR(40)   NOT NULL,
    name        VARCHAR(150)  NOT NULL,
    description VARCHAR(2000),
    category_id BIGINT        NOT NULL,
    price       DECIMAL(12,2) NOT NULL,
    currency    CHAR(3)       NOT NULL,   -- ISO 4217, e.g. USD
    active      BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMP(6)  NOT NULL,
    updated_at  TIMESTAMP(6)  NOT NULL,
    version     BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT pk_products PRIMARY KEY (id),
    CONSTRAINT uk_products_sku UNIQUE (sku),
    CONSTRAINT fk_products_category FOREIGN KEY (category_id) REFERENCES categories (id),
    CONSTRAINT ck_products_price CHECK (price > 0)
);
CREATE INDEX ix_products_category ON products (category_id, active);

-- "Key" specifications are the ones alternatives must match (e.g. RAM, screen size); others are informational.
CREATE TABLE product_specifications (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    product_id BIGINT       NOT NULL,
    spec_key   VARCHAR(60)  NOT NULL,
    spec_value VARCHAR(200) NOT NULL,
    key_spec   BOOLEAN      NOT NULL DEFAULT FALSE,
    CONSTRAINT pk_product_specifications PRIMARY KEY (id),
    CONSTRAINT uk_product_spec_key UNIQUE (product_id, spec_key),
    CONSTRAINT fk_product_specs_product FOREIGN KEY (product_id) REFERENCES products (id) ON DELETE CASCADE
);

-- One stock row per product. available = on_hand - reserved.
CREATE TABLE inventory (
    product_id            BIGINT       NOT NULL,
    on_hand               INT          NOT NULL,
    reserved              INT          NOT NULL DEFAULT 0,
    expected_restock_date DATE,
    updated_at            TIMESTAMP(6) NOT NULL,
    version               BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT pk_inventory PRIMARY KEY (product_id),
    CONSTRAINT fk_inventory_product FOREIGN KEY (product_id) REFERENCES products (id),
    -- The database itself guarantees we never reserve more than we have.
    CONSTRAINT ck_inventory_quantities CHECK (on_hand >= 0 AND reserved >= 0 AND reserved <= on_hand)
);

-- Stock held for a reference (an order, or later a replacement proposal).
-- ACTIVE: held, not yet taken.  CONFIRMED: taken (on_hand reduced).  RELEASED / EXPIRED: given back.
CREATE TABLE stock_reservations (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    reservation_ref VARCHAR(64)  NOT NULL,  -- e.g. the order number; makes reserve calls idempotent
    reference_type  VARCHAR(30)  NOT NULL,  -- ORDER, REPLACEMENT_PROPOSAL
    customer_id     BIGINT       NOT NULL,
    product_id      BIGINT       NOT NULL,
    sku             VARCHAR(40)  NOT NULL,
    quantity        INT          NOT NULL,
    status          VARCHAR(20)  NOT NULL,
    expires_at      TIMESTAMP(6) NOT NULL,
    created_at      TIMESTAMP(6) NOT NULL,
    updated_at      TIMESTAMP(6) NOT NULL,
    version         BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT pk_stock_reservations PRIMARY KEY (id),
    CONSTRAINT uk_reservation_ref_sku UNIQUE (reservation_ref, sku),
    CONSTRAINT fk_reservations_product FOREIGN KEY (product_id) REFERENCES products (id),
    CONSTRAINT ck_reservations_quantity CHECK (quantity > 0)
);
CREATE INDEX ix_reservations_status_expiry ON stock_reservations (status, expires_at);
CREATE INDEX ix_reservations_sku_status ON stock_reservations (sku, status);
