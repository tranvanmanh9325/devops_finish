-- A released appointment no longer gives the doctor access. The row stays: records reference it.
alter table care_relation add column active boolean not null default true;
