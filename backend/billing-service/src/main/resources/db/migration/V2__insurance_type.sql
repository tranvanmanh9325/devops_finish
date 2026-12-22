alter table insurance add column type text not null default 'BHYT' check (type in ('BHYT', 'BHTN'));
-- Which insurance the discount came from; empty when the patient has none.
alter table invoice add column insurance_type text;
update invoice set insurance_type = 'BHYT' where discount_percent > 0;
