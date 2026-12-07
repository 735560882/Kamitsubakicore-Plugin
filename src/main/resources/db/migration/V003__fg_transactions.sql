CREATE TABLE IF NOT EXISTS fg_transactions (
    id INTEGER PRIMARY KEY,
    sender_uuid TEXT NOT NULL,
    receiver_uuid TEXT NOT NULL,
    amount INTEGER NOT NULL,
    tax INTEGER NOT NULL,
    created_at INTEGER NOT NULL
);
