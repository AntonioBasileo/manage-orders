--liquibase formatted sql

--changeset antonio-basileo:002-create-product-table-v1 dbms:mysql,h2
--comment: Catalogo prodotti; discount è la disponibilità a magazzino
CREATE TABLE IF NOT EXISTS `${schema}`.product (
    code        VARCHAR(255)  NOT NULL,
    description LONGTEXT,
    discount    BIGINT,
    price       DECIMAL(10, 2),
    vat         INT,
    CONSTRAINT pk_product PRIMARY KEY (code)
);
--rollback DROP TABLE IF EXISTS `${schema}`.product;
