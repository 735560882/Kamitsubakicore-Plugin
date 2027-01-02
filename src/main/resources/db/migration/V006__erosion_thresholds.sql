CREATE TABLE erosion_thresholds (
    block_id TEXT PRIMARY KEY NOT NULL,
    pending_at INTEGER NOT NULL,
    check_at INTEGER NOT NULL CHECK (check_at >= pending_at),
    phase TEXT NOT NULL CHECK (phase IN ('PENDING', 'DEGRADED', 'READY', 'TRIGGERED', 'CANCELLED'))
);
