--liquibase formatted sql

--changeset antonio-basileo:001-create-user-tables-v1 dbms:mysql,h2
--comment: Utenti e relativi ruoli
CREATE TABLE IF NOT EXISTS `${schema}`.app_user (
    username          VARCHAR(255) NOT NULL,
    dtype             VARCHAR(31)  NOT NULL,
    password          VARCHAR(255),
    registration_date DATETIME(6)  NOT NULL,
    CONSTRAINT pk_app_user PRIMARY KEY (username)
);

CREATE TABLE IF NOT EXISTS `${schema}`.user_roles (
    user_id VARCHAR(255) NOT NULL,
    roles   VARCHAR(255),
    CONSTRAINT uk_user_roles UNIQUE (user_id, roles),
    CONSTRAINT fk_user_roles_user FOREIGN KEY (user_id) REFERENCES `${schema}`.app_user (username)
);
--rollback DROP TABLE IF EXISTS `${schema}`.user_roles; DROP TABLE IF EXISTS `${schema}`.app_user;
