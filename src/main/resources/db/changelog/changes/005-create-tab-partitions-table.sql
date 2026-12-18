--liquibase formatted sql

--changeset antonio-basileo:005-create-tab-partitions-table-v1 dbms:mysql,h2
--comment: Tabella dell'entità TabPartitions
CREATE TABLE IF NOT EXISTS `${schema}`.tab_partitions (
    partition_key VARCHAR(255) NOT NULL,
    table_name    VARCHAR(255),
    creation_date BIGINT       NOT NULL,
    CONSTRAINT pk_tab_partitions PRIMARY KEY (partition_key)
);
--rollback DROP TABLE IF EXISTS `${schema}`.tab_partitions;
