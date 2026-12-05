create table batch_event_outbox (
    id bigint generated always as identity primary key,
    topic varchar(120) not null,
    message_key uuid not null,
    payload text not null,
    next_attempt_at timestamp with time zone not null default current_timestamp
);

create index batch_event_outbox_due on batch_event_outbox (next_attempt_at, id);
