//! The wasm-bindgen surface: [`WebCore`] wraps [`WebApp`] method for method, with `String`
//! errors turned into `JsError`s. It runs in a dedicated Worker, after [`install_storage`].

use sqlite_wasm_rs::WasmOsCallback;
use sqlite_wasm_vfs::sahpool::{self, OpfsSAHPoolCfg};
use wasm_bindgen::prelude::*;

use crate::app::WebApp;

/// The data files' and the index's names in the OPFS pool.
const DATA_PATH: &str = "data.sqlite";
const INDEX_PATH: &str = "index.sqlite";

/// Runs when the module loads: panics reach the console.
#[wasm_bindgen(start)]
fn start() {
    console_error_panic_hook::set_once();
}

/// Installs the OPFS pool as SQLite's default VFS; must finish before [`WebCore::new`].
///
/// # Errors
/// When the Worker cannot use OPFS sync access handles.
#[wasm_bindgen]
pub async fn install_storage() -> Result<(), JsError> {
    sahpool::install::<WasmOsCallback>(&OpfsSAHPoolCfg::default(), true)
        .await
        .map(drop)
        .map_err(|error| JsError::new(&error.to_string()))
}

fn js_error(error: String) -> JsError {
    JsError::new(&error)
}

/// [`WebApp`] for JavaScript.
#[wasm_bindgen]
pub struct WebCore(WebApp);

#[wasm_bindgen]
impl WebCore {
    /// [`WebApp::open`] on the pool's `data.sqlite` and `index.sqlite`.
    ///
    /// # Errors
    /// When the data files cannot be opened.
    #[wasm_bindgen(constructor)]
    pub fn new() -> Result<WebCore, JsError> {
        WebApp::open(DATA_PATH, INDEX_PATH)
            .map(Self)
            .map_err(js_error)
    }

    /// [`WebApp::dispatch`].
    ///
    /// # Errors
    /// When the JSON is not an action.
    pub fn dispatch(&self, action_json: &str) -> Result<(), JsError> {
        self.0.dispatch(action_json).map_err(js_error)
    }

    /// [`WebApp::back`].
    pub fn back(&self) -> bool {
        self.0.back()
    }

    /// [`WebApp::pump`].
    pub fn pump(&self) -> bool {
        self.0.pump()
    }

    /// [`WebApp::take_outbox`].
    pub fn take_outbox(&self) -> String {
        self.0.take_outbox()
    }

    /// [`WebApp::snapshot_json`].
    pub fn snapshot_json(&self) -> String {
        self.0.snapshot_json()
    }

    /// [`WebApp::set_library`].
    ///
    /// # Errors
    /// Why the manifest was refused or could not be saved.
    pub fn set_library(
        &self,
        manifest_json: &str,
        sidecar: Option<Vec<u8>>,
    ) -> Result<(), JsError> {
        self.0
            .set_library(manifest_json, sidecar.as_deref())
            .map_err(js_error)
    }

    /// [`WebApp::library_manifest`].
    pub fn library_manifest(&self) -> Option<String> {
        self.0.library_manifest()
    }

    /// [`WebApp::clear_library`].
    ///
    /// # Errors
    /// When its data files cannot be removed.
    pub fn clear_library(&self) -> Result<(), JsError> {
        self.0.clear_library().map_err(js_error)
    }

    /// [`WebApp::library_root_picked`].
    pub fn library_root_picked(&self, display_name: String) {
        self.0.library_root_picked(display_name);
    }

    /// [`WebApp::pdf_opened`].
    ///
    /// # Errors
    /// When the JSON is not a `PdfOpenError`.
    pub fn pdf_opened(&self, error_json: Option<String>) -> Result<(), JsError> {
        self.0.pdf_opened(error_json.as_deref()).map_err(js_error)
    }

    /// [`WebApp::file_written`].
    pub fn file_written(&self, error: Option<String>) {
        self.0.file_written(error);
    }

    /// [`WebApp::import_file_read`].
    pub fn import_file_read(&self, text: String) {
        self.0.import_file_read(text);
    }

    /// [`WebApp::import_file_failed`].
    pub fn import_file_failed(&self, detail: String) {
        self.0.import_file_failed(detail);
    }

    /// [`WebApp::backfill_needed_json`].
    pub fn backfill_needed_json(&self) -> String {
        self.0.backfill_needed_json()
    }

    /// [`WebApp::store_page_texts`].
    ///
    /// # Errors
    /// When the JSON is not an array of `[note_key, text]` pairs.
    pub fn store_page_texts(&self, texts_json: &str) -> Result<usize, JsError> {
        self.0.store_page_texts(texts_json).map_err(js_error)
    }

    /// [`WebApp::store_thumbnail`].
    ///
    /// # Errors
    /// When `note_key` is not a content key or the bytes cannot be written.
    pub fn store_thumbnail(&self, note_key: &str, png: &[u8]) -> Result<(), JsError> {
        self.0.store_thumbnail(note_key, png).map_err(js_error)
    }

    /// [`WebApp::read_data`].
    pub fn read_data(&self, name: &str) -> Option<Vec<u8>> {
        self.0.read_data(name)
    }

    /// [`WebApp::write_data`].
    ///
    /// # Errors
    /// When the name is not the host's or the bytes cannot be written.
    pub fn write_data(&self, name: &str, bytes: &[u8]) -> Result<(), JsError> {
        self.0.write_data(name, bytes).map_err(js_error)
    }

    /// [`WebApp::sync_create`].
    pub fn sync_create(&self, server: String) -> Option<String> {
        self.0.sync_create(server)
    }

    /// [`WebApp::sync_join`].
    pub fn sync_join(&self, server: String, words: String) -> Option<String> {
        self.0.sync_join(server, words)
    }

    /// [`WebApp::sync_resume`].
    pub fn sync_resume(&self, server: String, seed_hex: String) {
        self.0.sync_resume(server, seed_hex);
    }

    /// [`WebApp::sync_start_round`].
    pub fn sync_start_round(&self, trigger: &str) -> bool {
        self.0.sync_start_round(trigger)
    }

    /// [`WebApp::sync_next_request_json`].
    pub fn sync_next_request_json(&self) -> Option<String> {
        self.0.sync_next_request_json()
    }

    /// [`WebApp::sync_handle_response`].
    pub fn sync_handle_response(&self, status: u16, body: String) {
        self.0.sync_handle_response(status, body);
    }

    /// [`WebApp::sync_transport_failed`].
    pub fn sync_transport_failed(&self, detail: String) {
        self.0.sync_transport_failed(detail);
    }

    /// [`WebApp::sync_words`].
    pub fn sync_words(&self) -> Option<String> {
        self.0.sync_words()
    }

    /// [`WebApp::sync_qr_json`].
    pub fn sync_qr_json(&self) -> Option<String> {
        self.0.sync_qr_json()
    }

    /// [`WebApp::sync_decode_qr_json`].
    pub fn sync_decode_qr_json(&self, gray: &[u8], width: u32, height: u32) -> Option<String> {
        self.0.sync_decode_qr_json(gray, width, height)
    }

    /// [`WebApp::sync_set_kinds_json`].
    ///
    /// # Errors
    /// When the JSON is not a `SyncKinds`.
    pub fn sync_set_kinds_json(&self, kinds_json: &str) -> Result<(), JsError> {
        self.0.sync_set_kinds_json(kinds_json).map_err(js_error)
    }

    /// [`WebApp::sync_leave`].
    pub fn sync_leave(&self) {
        self.0.sync_leave();
    }

    /// [`WebApp::sync_delete_chain`].
    pub fn sync_delete_chain(&self) -> bool {
        self.0.sync_delete_chain()
    }
}
