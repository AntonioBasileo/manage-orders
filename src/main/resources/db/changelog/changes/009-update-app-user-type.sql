--liquibase formatted sql

--changeset antonio-basileo:009-update-app-user-type-v1 dbms:mysql,h2
--comment: Gli utenti salvati come AppUser non possono avere ordini
UPDATE `${schema}`.app_user SET dtype = 'ManageOrdersUser' WHERE dtype = 'AppUser';
--rollback empty
