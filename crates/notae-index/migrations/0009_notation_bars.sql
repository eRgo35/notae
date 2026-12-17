-- Whether the modern drawing has a bar map beside each of its PDFs: 1 or 0.
ALTER TABLE notation ADD COLUMN bars INTEGER NOT NULL DEFAULT 0;
