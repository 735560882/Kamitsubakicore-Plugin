CREATE TABLE IF NOT EXISTS event_log (
    id INTEGER PRIMARY KEY,
    block_id TEXT NOT NULL,
    type TEXT NOT NULL,
    result TEXT NOT NULL,
    created_at INTEGER NOT NULL
);
