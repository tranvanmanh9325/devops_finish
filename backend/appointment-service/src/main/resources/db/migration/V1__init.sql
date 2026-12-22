create table doctor (
    id text primary key,
    name text not null,
    specialty text not null,
    fee bigint not null default 200000 check (fee >= 0)
);
create table slot (
    id uuid primary key,
    doctor_id text not null references doctor(id),
    start_at timestamptz not null,
    end_at timestamptz not null check (end_at > start_at),
    unique (doctor_id, start_at)
);
create table appointment (
    id uuid primary key,
    slot_id uuid not null references slot(id),
    patient_id text not null,
    patient_name text not null,
    status text not null,
    created_at timestamptz not null default now(),
    expires_at timestamptz not null
);
-- The last line of defence against double booking, whatever Redis says.
create unique index appointment_one_per_slot on appointment(slot_id)
    where status in ('PENDING_PAYMENT', 'CONFIRMED', 'COMPLETED');
create table notification (
    id bigint generated always as identity primary key,
    user_id text not null,
    message text not null,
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
