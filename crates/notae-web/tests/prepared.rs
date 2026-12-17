//! The prepared library: the web's `PlatformLibrary`, answering the scan from the manifest the
//! browser Worker builds after unpacking a ZIP.

use std::sync::Arc;

use notae_app_core::data_files::{DataFiles, SqliteDataFiles};
use notae_app_core::platform::{DocumentContent, PlatformError, PlatformLibrary};
use notae_web::prepared::{LIBRARY_HANDLE, PreparedLibrary};

const SHA_A: &str = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
const SHA_B: &str = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

fn file(path: &str, sha256: Option<&str>) -> serde_json::Value {
    serde_json::json!({
        "path": path,
        "size": 10,
        "crc32": 7,
        "modified_millis": 1_700_000_000_000_i64,
        "sha256": sha256,
    })
}

fn manifest(version: u32, files: &[serde_json::Value]) -> String {
    serde_json::json!({ "version": version, "dir": "gen-1", "files": files }).to_string()
}

fn sample_manifest() -> String {
    manifest(
        1,
        &[
            file("001 - Ave.pdf", Some(SHA_A)),
            file("sub/Kyrie.PDF", Some(SHA_B)),
            file("skany/x.pdf", Some(SHA_A)),
            file(".Trash-1000/files/x.pdf", Some(SHA_A)),
            file("sub/.old/x.pdf", Some(SHA_A)),
            file("sub/._Kyrie.pdf", Some(SHA_A)),
            file("sub/.notae/x.pdf", Some(SHA_A)),
            file("__MACOSX/x.pdf", Some(SHA_A)),
            file("sub/__MACOSX/y.pdf", Some(SHA_A)),
            file(".notae/library.json", None),
            file("broken.pdf", None),
        ],
    )
}

struct Fixture {
    dir: tempfile::TempDir,
    files: Arc<SqliteDataFiles>,
}

impl Fixture {
    fn new() -> Self {
        let dir = tempfile::tempdir().expect("temporary directory");
        let files = Arc::new(Self::open(&dir));
        Self { dir, files }
    }

    fn open(dir: &tempfile::TempDir) -> SqliteDataFiles {
        SqliteDataFiles::open(&dir.path().join("data.sqlite").to_string_lossy())
            .expect("data files")
    }

    fn library(&self) -> PreparedLibrary {
        PreparedLibrary::load(Arc::clone(&self.files) as Arc<dyn DataFiles>)
    }
}

fn handle() -> String {
    LIBRARY_HANDLE.to_owned()
}

#[test]
fn serves_the_manifest_to_the_core() {
    let fixture = Fixture::new();
    let library = fixture.library();
    library
        .set(&sample_manifest(), Some(b"{\"sidecar\":true}"))
        .expect("a valid manifest");

    library.check_root(handle()).expect("the root is there");
    let entries = library.enumerate(handle()).expect("listed");
    let paths: Vec<&str> = entries.iter().map(|entry| entry.path.as_str()).collect();
    assert_eq!(
        paths,
        [
            "001 - Ave.pdf",
            "sub/Kyrie.PDF",
            "sub/__MACOSX/y.pdf",
            "broken.pdf"
        ]
    );
    assert_eq!(entries[1].display_name, "Kyrie.PDF");
    assert_eq!(entries[1].size, 10);
    assert_eq!(entries[1].modified_millis, Some(1_700_000_000_000));

    assert_eq!(
        library.hash(handle(), "sub/Kyrie.PDF".to_owned()),
        Ok(DocumentContent::Sha256 {
            hex: SHA_B.to_owned()
        })
    );
    assert_eq!(
        library.hash(handle(), "broken.pdf".to_owned()),
        Ok(DocumentContent::Unreadable)
    );
    assert_eq!(
        library.hash(handle(), "nope.pdf".to_owned()),
        Ok(DocumentContent::Unreadable)
    );

    assert_eq!(
        library.read_file(handle(), ".notae/library.json".to_owned()),
        Ok(Some(b"{\"sidecar\":true}".to_vec()))
    );
    assert_eq!(library.read_file(handle(), "x".to_owned()), Ok(None));
    assert_eq!(
        library.extract_text_layer(handle(), "001 - Ave.pdf".to_owned()),
        Ok(None)
    );
    assert_eq!(
        library.render_thumbnail(handle(), "001 - Ave.pdf".to_owned(), "out.png".to_owned()),
        Ok(false)
    );
}

#[test]
fn without_a_manifest_the_root_is_lost() {
    let fixture = Fixture::new();
    let library = fixture.library();

    assert_eq!(
        library.check_root(handle()),
        Err(PlatformError::PermissionLost)
    );
    assert_eq!(
        library.check_root("other".to_owned()),
        Err(PlatformError::PermissionLost)
    );

    library.set(&sample_manifest(), None).expect("valid");
    assert_eq!(
        library.check_root("other".to_owned()),
        Err(PlatformError::PermissionLost)
    );

    library.clear().expect("cleared");
    assert_eq!(
        library.check_root(handle()),
        Err(PlatformError::PermissionLost)
    );
    assert_eq!(library.manifest_json(), None);
}

#[test]
fn the_manifest_survives_a_reload() {
    let fixture = Fixture::new();
    let library = fixture.library();
    library
        .set(&sample_manifest(), Some(b"sidecar"))
        .expect("valid");
    let saved = library.manifest_json();
    assert!(saved.is_some());

    let reopened = Arc::new(Fixture::open(&fixture.dir));
    let reloaded = PreparedLibrary::load(reopened as Arc<dyn DataFiles>);

    assert_eq!(reloaded.manifest_json(), saved);
    assert_eq!(
        reloaded.read_file(handle(), ".notae/library.json".to_owned()),
        Ok(Some(b"sidecar".to_vec()))
    );
}

#[test]
fn a_manifest_without_a_sidecar_removes_the_old_one() {
    let fixture = Fixture::new();
    let library = fixture.library();
    library
        .set(&sample_manifest(), Some(b"old"))
        .expect("valid");

    library.set(&sample_manifest(), None).expect("valid");

    assert_eq!(
        library.read_file(handle(), ".notae/library.json".to_owned()),
        Ok(None)
    );
}

#[test]
fn invalid_manifests_are_refused_and_keep_the_old_one() {
    let fixture = Fixture::new();
    let library = fixture.library();
    library.set(&sample_manifest(), None).expect("valid");
    let saved = library.manifest_json();

    for bad in [
        manifest(2, &[file("a.pdf", Some(SHA_A))]),
        manifest(1, &[file("../a.pdf", Some(SHA_A))]),
        manifest(1, &[file("/a.pdf", Some(SHA_A))]),
        manifest(1, &[file("a.pdf", Some("XYZ"))]),
        manifest(1, &[file("a.pdf", Some(&SHA_A.to_uppercase()))]),
        "{".to_owned(),
    ] {
        assert!(library.set(&bad, None).is_err(), "accepted {bad}");
        assert_eq!(library.manifest_json(), saved, "after {bad}");
    }
    assert_eq!(fixture.library().manifest_json(), saved);
}

/// Data files whose reads all fail, as OPFS can while another tab holds the pool.
#[derive(Debug)]
struct Unreadable(SqliteDataFiles);

impl DataFiles for Unreadable {
    fn read(&self, _name: &str) -> std::io::Result<Option<Vec<u8>>> {
        Err(std::io::Error::other("the disk said no"))
    }
    fn write(&self, name: &str, bytes: &[u8]) -> std::io::Result<()> {
        self.0.write(name, bytes)
    }
    fn exists(&self, name: &str) -> std::io::Result<bool> {
        self.0.exists(name)
    }
    fn remove(&self, name: &str) -> std::io::Result<()> {
        self.0.remove(name)
    }
    fn remove_all(&self, prefix: &str) -> std::io::Result<()> {
        self.0.remove_all(prefix)
    }
    fn list(&self, prefix: &str) -> std::io::Result<Vec<String>> {
        self.0.list(prefix)
    }
    fn locator(&self, name: &str) -> String {
        self.0.locator(name)
    }
    fn path(&self, name: &str) -> Option<std::path::PathBuf> {
        self.0.path(name)
    }
}

/// The detail of an `Unavailable` root, failing on anything else.
fn unavailable(result: Result<(), PlatformError>) -> String {
    match result {
        Err(PlatformError::Unavailable { detail }) => detail,
        other => panic!("expected an unavailable root, got {other:?}"),
    }
}

#[test]
fn an_unparsable_manifest_is_unreadable_not_missing() {
    let fixture = Fixture::new();
    for garbage in [&b"{ not json"[..], manifest(2, &[]).as_bytes()] {
        fixture
            .files
            .write("web/library-manifest.json", garbage)
            .expect("written");
        let library = fixture.library();

        let detail = unavailable(library.check_root(handle()));
        assert!(detail.contains("library"), "{detail}");
        assert_eq!(library.manifest_json(), None);
        assert!(library.enumerate(handle()).is_err());
        // The record is kept: nothing is deleted because it could not be read.
        assert!(
            fixture
                .files
                .exists("web/library-manifest.json")
                .expect("exists")
        );

        // Importing again replaces it.
        library.set(&sample_manifest(), None).expect("valid");
        library.check_root(handle()).expect("the root is back");
    }
}

#[test]
fn a_manifest_that_cannot_be_read_is_unreadable_not_missing() {
    let fixture = Fixture::new();
    let files = Arc::new(Unreadable(Fixture::open(&fixture.dir)));
    let library = PreparedLibrary::load(files as Arc<dyn DataFiles>);

    let detail = unavailable(library.check_root(handle()));
    assert!(detail.contains("the disk said no"), "{detail}");
    assert_eq!(library.manifest_json(), None);
}

#[test]
fn a_missing_manifest_is_no_library() {
    let library = Fixture::new().library();
    assert_eq!(
        library.check_root(handle()),
        Err(PlatformError::PermissionLost)
    );
}
