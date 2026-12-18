--liquibase formatted sql

--changeset antonio-basileo:008-add-orders-order-key-constraint-v1 dbms:mysql,h2
--comment: Unicità della chiave: un messaggio non genera due ordini
--preconditions onFail:MARK_RAN
--precondition-sql-check expectedResult:0 SELECT COUNT(*) FROM information_schema.table_constraints WHERE lower(table_schema) = lower('${schema}') AND lower(table_name) = 'orders' AND lower(constraint_name) = 'uk_orders_order_key'
ALTER TABLE `${schema}`.orders ADD CONSTRAINT uk_orders_order_key UNIQUE (order_key);
--rollback ALTER TABLE `${schema}`.orders DROP INDEX uk_orders_order_key;
