alter table account_hold add column payment_managed boolean not null default false;
alter table account_hold add column protected_for_settlement boolean not null default false;

update account_hold set payment_managed = true where reason = 'BILLPAY';
