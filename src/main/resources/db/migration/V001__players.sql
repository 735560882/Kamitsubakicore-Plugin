CREATE TABLE IF NOT EXISTS players (
    uuid TEXT PRIMARY KEY NOT NULL,
    covenant TEXT NOT NULL DEFAULT 'unset',
    existence INTEGER NOT NULL CHECK (existence BETWEEN 0 AND 100),
    fg_balance INTEGER NOT NULL DEFAULT 0,
    last_login INTEGER
);
