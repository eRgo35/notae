//! Pure domain model for Notae.
//!
//! The serde representations of these types are stable, and they depend on no
//! storage or platform crate.

mod bars;
mod date;
mod filename;
mod identity;
mod metadata;
mod ordering;
mod package;
mod sidecar;
mod status;
mod text;

pub use bars::{BarMap, BarSpan};
pub use date::civil_from_days;
pub use filename::{
    FilenameError, ParsedFilename, is_note_filename, parse_filename, parse_note_filename,
};
pub use identity::{EpochTimestamp, NoteId, PdfFingerprint, RelativePdfPath, Sha256Digest};
pub use metadata::{
    DomainError, FieldProvenance, IndexedNote, MetadataField, MetadataOrigin, NoteMetadata,
};
pub use ordering::{DuplicateId, compare_library_order, validate_unique_ids};
pub use package::{
    Layout, MAX_SET_PAGES, MAX_VERSION_RANGES, MAX_VERSIONS, PackageError, PageRanges, PageSets,
    Section, Version, page_total, parse_page_ranges, parse_versions, validate_page_ranges,
    validate_versions, versions_from_json, versions_to_json,
};
pub use sidecar::{
    NOTATION_WIDTHS, Notation, NotationKind, SIDECAR_DIR, SIDECAR_FILE, SIDECAR_NOTATION,
    SIDECAR_THUMBNAILS, SIDECAR_VERSION, SidecarEntry, SidecarFile, bars_file, is_notation_file,
    notation_file,
};
pub use status::IndexStatus;
pub use text::normalize_whitespace;
