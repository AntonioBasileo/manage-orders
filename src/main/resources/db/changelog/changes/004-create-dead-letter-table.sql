--liquibase formatted sql

--changeset antonio-basileo:004-create-dead-letter-table-v1 dbms:mysql,h2
--comment: Messaggi finiti in dead letter
CREATE TABLE IF NOT EXISTS `${schema}`.manage_orders_dead_letter (
    id                      BIGINT       NOT NULL AUTO_INCREMENT,
    original_key            VARCHAR(255),
    received_topic          VARCHAR(255) NOT NULL,
    dead_letter_message     LONGTEXT,
    original_topic          VARCHAR(255),
    original_partition      INT,
    original_offset         BIGINT,
    exception_class         VARCHAR(255),
    exception_message       LONGTEXT,
    retry_count             INT          NOT NULL,
    last_reprocessing_error VARCHAR(255),
    processed               BIT(1),
    created_at              DATETIME(6)  NOT NULL,
    updated_at              DATETIME(6)  NOT NULL,
    CONSTRAINT pk_manage_orders_dead_letter PRIMARY KEY (id)
);
--rollback DROP TABLE IF EXISTS `${schema}`.manage_orders_dead_letter;
