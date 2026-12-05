alter table outbox add column next_attempt_at timestamp with time zone;
create index outbox_due on outbox (next_attempt_at, id) where state in ('PENDING','FAILED');

create table payment_batch_status (batch_id uuid primary key, submitted boolean not null);
insert into payment_batch_status
select distinct batch_id, true from payments where batch_id is not null and state = 'SUBMITTED'
on conflict do nothing;
insert into payment_batch_status
select cast(event_id as uuid), true from processed_events
where handler = 'submitted' and event_id ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
on conflict do nothing;
