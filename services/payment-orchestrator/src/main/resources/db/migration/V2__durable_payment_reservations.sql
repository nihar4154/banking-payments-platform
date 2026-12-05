alter table payments drop constraint payments_state_check;
alter table payments add constraint payments_state_check
    check (state in ('PENDING_HOLD','FUNDS_HELD','BATCHED','SUBMITTED','POSTED','FAILED'));
alter table payments add column hold_id uuid;
update payments set hold_id = payment_id;
alter table payments add column note text;
create index pending_reservation_due on payments (execution_date, updated_at) where state = 'PENDING_HOLD';
