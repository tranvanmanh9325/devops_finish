create table patient_profile (
    patient_id text primary key,
    full_name text not null,
    date_of_birth date,
    phone text,
    history text
);
create table care_relation (
    appointment_id uuid primary key,
    doctor_id text not null,
    patient_id text not null
);
create index care_relation_pair on care_relation(doctor_id, patient_id);
create table medical_record (
    id uuid primary key,
    appointment_id uuid not null references care_relation(appointment_id),
    patient_id text not null,
    doctor_id text not null,
    diagnosis text not null,
    notes text,
    results text,
    created_at timestamptz not null
);
create table vitals (
    appointment_id uuid primary key references care_relation(appointment_id),
    patient_id text not null,
    nurse_id text not null,
    data text not null,
    recorded_at timestamptz not null
);
create table access_log (
    id bigint generated always as identity primary key,
    actor text not null,
    actor_roles text not null,
    patient_id text not null,
    action text not null,
    allowed boolean not null,
    ip text not null,
    at timestamptz not null default now()
);
create table outbox (
    seq bigint generated always as identity,
    id uuid primary key,
    type text not null,
    payload text not null,
    sent_at timestamptz
);
create table inbox (event_id uuid primary key);

-- The service never owns a table, so it cannot grant itself more than this.
grant usage on schema public to emr_app;
grant select, insert, update on patient_profile, care_relation, medical_record, vitals, outbox, inbox to emr_app;
grant select, insert on access_log to emr_app;
