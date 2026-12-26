-- Holds ciphertext from now on; ProfileBackfill encrypts the rows written before.
alter table patient_profile alter column date_of_birth type text using date_of_birth::text;
