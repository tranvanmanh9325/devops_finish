-- A confirmed visit opens one empty draft; the doctor's prescription takes it over.
create unique index prescription_one_draft on prescription(appointment_id) where status = 'DRAFT';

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
create function access_log_is_append_only() returns trigger language plpgsql as $$
begin
    raise exception 'access_log is append-only';
end $$;
create trigger access_log_append_only before update or delete or truncate on access_log
    for each statement execute function access_log_is_append_only();
