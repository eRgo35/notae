-- Ranges as `1-2,5-5`.
CREATE TABLE page_sets (
    sha256       TEXT PRIMARY KEY,
    chant_pages  TEXT NOT NULL,
    modern_pages TEXT NOT NULL
) STRICT;

-- At most one row: the layout of the library the index holds, as JSON.
CREATE TABLE library_layout (
    id     INTEGER PRIMARY KEY CHECK (id = 1),
    layout TEXT NOT NULL
) STRICT;
