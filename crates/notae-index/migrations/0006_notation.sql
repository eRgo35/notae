-- Native notation files a score has: the SHA-256 each was drawn from, or null when there is none.
CREATE TABLE notation (
    sha256 TEXT PRIMARY KEY,
    chant  TEXT,
    modern TEXT
) STRICT;
