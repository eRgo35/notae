//! Platform work the core asks Kotlin to do, through [`CoreListener::on_effect`].
//!
//! [`CoreListener::on_effect`]: super::CoreListener::on_effect

/// One piece of platform work.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, uniffi::Enum)]
#[serde(tag = "type")]
pub enum Effect {
    /// Launch the folder picker; report the folder with
    /// [`NotaeCore::library_root_picked`](super::NotaeCore::library_root_picked). A cancelled
    /// picker reports nothing.
    PickLibraryRoot {
        /// The open or saved folder's handle (the SAF tree URI), to start the picker there
        /// (`EXTRA_INITIAL_URI`); `None` before a folder was ever chosen.
        initial_uri: Option<String>,
    },
    /// Open a PDF in the external viewer; report the outcome with
    /// [`NotaeCore::pdf_opened`](super::NotaeCore::pdf_opened).
    OpenPdf {
        /// The library root's handle (the SAF tree URI) the PDF is under.
        uri: String,
        /// The PDF's path below the root; Kotlin resolves the document from the two.
        relative_path: String,
        /// The score's content key.
        note_key: String,
        /// The set item, when the score was opened inside a set.
        item_id: Option<String>,
    },
    /// Launch the speech recognizer; the phrase comes back as
    /// [`Action::SearchChanged`](super::Action::SearchChanged).
    StartVoiceSearch,
    /// Open a web page in the browser, which fetches it: Notae itself has no network access.
    /// Nothing is reported back.
    OpenUrl {
        /// The page's address.
        url: String,
    },
    /// Offer the save-file picker for an export; report the outcome with
    /// [`NotaeCore::file_written`](super::NotaeCore::file_written).
    WriteExport {
        /// The file name to suggest.
        suggested_name: String,
        /// The file's contents.
        json: String,
    },
    /// Offer the open-file picker for an import; report the text with
    /// [`NotaeCore::import_file_read`](super::NotaeCore::import_file_read).
    PickImportFile,
    /// Send a set through the share sheet: the file `file_name` with `json`, and `text` as the plain list.
    ShareSet {
        /// The file name, ending in `.notae-set`.
        file_name: String,
        /// The set file's contents.
        json: String,
        /// The set as a plain-text list.
        text: String,
    },
    /// Send the scores' PDFs through the share sheet. Nothing is reported back.
    ShareScores {
        /// The library root's handle (the SAF tree URI) the PDFs are under, as in
        /// [`Effect::OpenPdf`].
        uri: String,
        /// Each PDF's path below the root.
        relative_paths: Vec<String>,
    },
    /// Synced data changed here while sync is on: start a
    /// [`SyncTrigger::LocalChange`](crate::sync::SyncTrigger::LocalChange) round after the
    /// debounce, unless a round runs.
    SyncSoon,
    /// The first round on a chain succeeded: keep the seed (Android Keystore, web IndexedDB) and
    /// hand it to [`NotaeCore::sync_resume`](super::NotaeCore::sync_resume) at the next start.
    StoreSyncSecret {
        /// The server address.
        server: String,
        /// The 32-byte seed, as 64 lowercase hex digits.
        seed_hex: String,
    },
    /// Sync was turned off, deleted, or found deleted on the server, or the kept seed does not
    /// open: delete the kept seed.
    ForgetSyncSecret,
    /// A pulled settings record changed the app's language: apply it (the core already has it).
    ApplyLanguage {
        /// `""` (follow the system), `en` or `pl`.
        tag: String,
    },
}
