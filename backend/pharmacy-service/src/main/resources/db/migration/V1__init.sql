create table drug (
    id uuid primary key,
    name text not null unique,
    unit text not null,
    stock int not null check (stock >= 0)
);
create table care_relation (
    appointment_id uuid primary key,
    doctor_id text not null,
    patient_id text not null
);
create table prescription (
    id uuid primary key,
    appointment_id uuid not null references care_relation(appointment_id),
    patient_id text not null,
    doctor_id text not null,
    status text not null,
    created_at timestamptz not null default now()
);
create table prescription_item (
    prescription_id uuid not null references prescription(id),
    drug_id uuid not null references drug(id),
    quantity int not null check (quantity > 0),
    dosage text not null,
    primary key (prescription_id, drug_id)
);
create table outbox (
    seq bigint generated always as identity,
    id uuid primary key,
    type text not null,
    payload text not null,
    sent_at timestamptz
);
create table inbox (event_id uuid primary key);
