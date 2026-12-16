-- Each demo drop has exactly one pair. A new simulation uses a new drop.
CREATE TABLE drops (
    id UUID PRIMARY KEY,
    sku VARCHAR(40) NOT NULL,
    available INTEGER NOT NULL CHECK (available IN (0, 1)),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE reservations (
    drop_id UUID PRIMARY KEY REFERENCES drops(id),
    buyer_id UUID NOT NULL,
    reserved_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);
