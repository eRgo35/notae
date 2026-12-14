-- A score's named versions, as the JSON of library.json's `versions`.
CREATE TABLE versions (sha256 TEXT PRIMARY KEY, versions TEXT NOT NULL) STRICT;
