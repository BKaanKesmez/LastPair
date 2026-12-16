-- The V1 check and primary key have database-generated names. Replacing
-- their columns lets both H2 and PostgreSQL remove the old constraints.
ALTER TABLE drops ADD COLUMN initial_stock INTEGER DEFAULT 1 NOT NULL;
ALTER TABLE drops RENAME COLUMN available TO old_available;
ALTER TABLE drops ADD COLUMN available INTEGER;
UPDATE drops SET available = old_available;
ALTER TABLE drops ALTER COLUMN available SET NOT NULL;
ALTER TABLE drops ADD CONSTRAINT valid_initial_stock CHECK (initial_stock BETWEEN 1 AND 100);
ALTER TABLE drops ADD CONSTRAINT valid_available CHECK (available BETWEEN 0 AND initial_stock);
ALTER TABLE drops DROP COLUMN old_available;

ALTER TABLE reservations RENAME COLUMN drop_id TO old_drop_id;
ALTER TABLE reservations ADD COLUMN drop_id UUID REFERENCES drops(id);
ALTER TABLE reservations ADD COLUMN id UUID;
UPDATE reservations SET drop_id = old_drop_id, id = gen_random_uuid();
ALTER TABLE reservations ALTER COLUMN drop_id SET NOT NULL;
ALTER TABLE reservations ALTER COLUMN id SET NOT NULL;
ALTER TABLE reservations ADD CONSTRAINT one_pair_per_buyer UNIQUE (drop_id, buyer_id);
ALTER TABLE reservations DROP COLUMN old_drop_id;
ALTER TABLE reservations ADD PRIMARY KEY (id);
