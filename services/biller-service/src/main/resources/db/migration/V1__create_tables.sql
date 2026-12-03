create table billers (
    created_at timestamp(6) with time zone not null,
    updated_at timestamp(6) with time zone not null,
    id uuid not null,
    category varchar(255) not null,
    customer_id varchar(255) not null,
    name varchar(255) not null,
    reference_number varchar(255) not null,
    status varchar(255) not null,
    primary key (id),
    constraint uk_biller_owner_ref unique (customer_id, reference_number)
);

create index idx_biller_customer on billers (customer_id);
