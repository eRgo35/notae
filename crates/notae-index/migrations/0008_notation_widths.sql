-- The line widths in millimetres a score's drawings were made at, comma-separated and narrowest
-- first; empty for a drawing of one width, from before widths.
ALTER TABLE notation ADD COLUMN widths TEXT NOT NULL DEFAULT '';
