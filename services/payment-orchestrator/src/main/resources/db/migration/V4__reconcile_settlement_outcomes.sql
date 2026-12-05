alter table payments drop constraint payments_state_check;
alter table payments add constraint payments_state_check
    check (state in ('PENDING_HOLD','FUNDS_HELD','BATCHED','SUBMITTED','POSTED','FAILED','RECONCILE'));

update payments p set state = 'RECONCILE', updated_at = current_timestamp,
    reason = 'The ledger could not confirm a capturable reservation. Settlement reconciliation is required.'
where p.state = 'FUNDS_HELD' and exists (
    select 1 from outbox o where o.key = p.payment_id and o.state = 'RECONCILE'
);

create table deferred_payment_status (
    id bigint generated always as identity primary key,
    event_id uuid not null unique,
    payment_id uuid not null,
    batch_id uuid not null,
    payload text not null,
    next_attempt_at timestamp with time zone not null default current_timestamp
);

create index deferred_payment_status_payment on deferred_payment_status (payment_id, batch_id, id);
