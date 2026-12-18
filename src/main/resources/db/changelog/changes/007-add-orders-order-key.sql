--liquibase formatted sql

--changeset antonio-basileo:007-add-orders-order-key-v1 dbms:mysql,h2
--comment: Chiave del messaggio Kafka che ha generato l'ordine, per i database esistenti
--preconditions onFail:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT COUNT(*) FROM information_schema.columns WHERE lower(table_schema) = lower('${schema}') AND lower(table_name) = 'orders' AND lower(column_name) = 'order_key'
ALTER TABLE `${schema}`.orders ADD COLUMN order_key VARCHAR(255);
--rollback ALTER TABLE `${schema}`.orders DROP COLUMN order_key;
