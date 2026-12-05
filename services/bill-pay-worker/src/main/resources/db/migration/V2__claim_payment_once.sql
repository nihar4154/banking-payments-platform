create table batched_payments (payment_id uuid primary key);
insert into batched_payments select distinct payment_id from batch_lines;
