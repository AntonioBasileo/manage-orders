--liquibase formatted sql

--changeset antonio-basileo:006-insert-products-v1 dbms:mysql,h2
--comment: Catalogo iniziale; saltato dove era già stato inserito dal precedente changelog XML
--preconditions onFail:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT COUNT(*) FROM `${schema}`.DATABASECHANGELOG WHERE id = 'insert-products-v1'
--precondition-sql-check expectedResult:0 SELECT COUNT(*) FROM `${schema}`.product WHERE code IN ('P001', 'P002', 'P003', 'P004')
INSERT INTO `${schema}`.product (code, description, price, vat, discount) VALUES
    ('P001', 'Descrizione prodotto 1', 69, 22, 1000),
    ('P002', 'Descrizione prodotto 2', 119, 22, 1000),
    ('P003', 'Descrizione prodotto 3', 725, 22, 1000),
    ('P004', 'Descrizione prodotto 4', 220, 22, 1000);
--rollback DELETE FROM `${schema}`.product WHERE code IN ('P001', 'P002', 'P003', 'P004');
