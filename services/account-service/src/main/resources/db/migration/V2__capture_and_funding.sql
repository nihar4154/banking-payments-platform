alter table account_hold drop constraint account_hold_status_check;
alter table account_hold add constraint account_hold_status_check
    check (status in ('ACTIVE','RELEASED','CANCELED','EXPIRED','CAPTURED'));

alter table account_transaction add column funding_reference varchar(100) unique;
