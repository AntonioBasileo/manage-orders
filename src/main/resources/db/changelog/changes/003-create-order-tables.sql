--liquibase formatted sql

--changeset antonio-basileo:003-create-order-tables-v1 dbms:mysql,h2
--comment: Ordini e prodotti ordinati
CREATE TABLE IF NOT EXISTS `${schema}`.orders (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    creation_date DATETIME(6)  NOT NULL,
    order_key     VARCHAR(255),
    status        VARCHAR(255),
    total_amount  DECIMAL(38, 2),
    vat           INT,
    user_id       VARCHAR(255),
    CONSTRAINT pk_orders PRIMARY KEY (id),
    CONSTRAINT uk_orders_order_key UNIQUE (order_key),
    CONSTRAINT fk_orders_user FOREIGN KEY (user_id) REFERENCES `${schema}`.app_user (username)
);

CREATE TABLE IF NOT EXISTS `${schema}`.order_product (
    order_id   BIGINT       NOT NULL,
    product_id VARCHAR(255) NOT NULL,
    CONSTRAINT pk_order_product PRIMARY KEY (order_id, product_id),
    CONSTRAINT fk_order_product_order FOREIGN KEY (order_id) REFERENCES `${schema}`.orders (id),
    CONSTRAINT fk_order_product_product FOREIGN KEY (product_id) REFERENCES `${schema}`.product (code)
);
--rollback DROP TABLE IF EXISTS `${schema}`.order_product; DROP TABLE IF EXISTS `${schema}`.orders;
