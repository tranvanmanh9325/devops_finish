create table insurance (
    patient_id text primary key,
    card_number text not null,
    percent int not null check (percent between 0 and 100)
);
create table invoice (
    appointment_id uuid primary key,
    patient_id text not null,
    doctor_id text not null,
    fee bigint not null,
    discount_percent int not null,
    amount bigint not null,
    status text not null,
    created_at timestamptz not null default now()
);
create table outbox (
    seq bigint generated always as identity,
    id uuid primary key,
    type text not null,
    payload text not null,
    sent_at timestamptz
);
create table inbox (event_id uuid primary key);
