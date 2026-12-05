alter table payments add column note_recorded boolean not null default false;

-- Earlier versions discarded notes. A distinct reservation or pending intent identifies the new flow.
update payments set note_recorded = true
where note is not null or hold_id <> payment_id or state = 'PENDING_HOLD';
