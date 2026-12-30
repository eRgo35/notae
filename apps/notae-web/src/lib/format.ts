// The core's status values in words, as the Android app builds them (OperationBanner.kt,
// DetailsScreen.kt, WelcomeScreen.kt, LibraryScreen.kt and SetsPane.kt).
import type {
  Failure,
  IndexFailure,
  RowStatus,
  Edited,
  ImportError,
  ScanSummary,
  SectionTitle,
  SetupError,
  StatusMessage,
  SetsSort,
  Subtitle,
  SyncError,
  SyncInfo,
} from './core/types';
import type { LinkStatus } from './protocol';
import { language, t, tp } from './i18n';
import type { PluralKey, StringKey } from './strings.gen';

/** The banner's text. */
export function statusText(m: StatusMessage): string {
  switch (m.type) {
    case 'ScanningLibrary':
      return t('banner_scanning');
    case 'Indexing':
      return tp('banner_indexing', m.total);
    case 'ReadingText':
      return t('banner_reading', m.completed, m.total);
    case 'Finished': {
      const finished = t('banner_finished', summaryText(m.summary));
      const problems = m.summary.package_problems;
      return [
        finished,
        m.summary.sidecar_ignored ? t('scan_sidecar_ignored') : null,
        problems > 0 ? tp('scan_package_problems', problems) : null,
      ]
        .filter((line) => line !== null)
        .join('\n');
    }
    case 'Failed':
      return failureText(m.failure);
  }
}

/** "3 added, 1 number conflict", or "No changes". */
function summaryText(summary: ScanSummary): string {
  const counts: [StringKey, number][] = [
    ['summary_added', summary.added],
    ['summary_updated', summary.updated],
    ['summary_moved', summary.moved],
    ['summary_deleted', summary.deleted],
  ];
  const problems: [PluralKey, number][] = [
    ['summary_conflicts', summary.conflicts],
    ['summary_failures', summary.failures],
  ];
  const parts = [
    ...counts.filter(([, count]) => count !== 0).map(([key, count]) => t(key, count)),
    ...problems.filter(([, count]) => count !== 0).map(([key, count]) => tp(key, count)),
  ];
  return parts.length === 0 ? t('summary_no_changes') : parts.join(', ');
}

/** A failed operation in plain words; the technical detail is left out. */
function failureText(failure: Failure): string {
  switch (failure.type) {
    case 'IndexQuery':
    case 'IndexUpdate':
      return indexFailureText(failure.index);
    case 'InvalidNoteId':
      return t('failure_invalid_note_id');
    case 'EmptyTitle':
      return t('failure_empty_title');
    case 'InvalidSha256Digest':
      return t('failure_invalid_sha256');
    case 'InvalidRelativePath':
      return t('failure_invalid_path');
    case 'MissingProvenance':
      return t('failure_missing_provenance');
    case 'NoteNotFound':
      return t('failure_note_not_found');
    case 'OperationAlreadyInProgress':
      return t('failure_already_running');
    case 'NoOperationInProgress':
      return t('failure_nothing_running');
    case 'RescanNotCancellable':
      return t('failure_not_cancellable');
    case 'WorkerStopped':
      return t('failure_worker_stopped');
    case 'WorkerStart':
      return t('failure_worker_start');
    case 'LibraryUnreadable':
      return t('failure_library_unreadable');
    case 'LibraryPermissionLost':
      return t('failure_permission_lost');
    case 'EnumerationFailed':
      return t('failure_enumeration');
    case 'CancellationStateClosed':
      return t('failure_cancellation_closed');
  }
}

function indexFailureText(failure: IndexFailure): string {
  switch (failure.type) {
    case 'Database':
      return t('index_failure_database');
    case 'DuplicateNoteId':
      return t('index_failure_duplicate_id', failure.id);
    case 'UnsupportedSchemaVersion':
      return t('index_failure_schema_newer');
    case 'IncompleteSchema':
      return t('index_failure_schema_incomplete');
    case 'UnknownNote':
      return t('index_failure_unknown_note');
  }
}

/** What is wrong with a score, or '' when nothing is. */
export function rowStatusText(s: RowStatus): string {
  switch (s) {
    case 'Ready':
    case 'TextPending':
      return '';
    case 'MissingFromLibrary':
      return t('status_missing');
    case 'Unreadable':
      return t('status_unreadable');
    case 'InvalidPdf':
      return t('status_invalid_pdf');
    case 'Discovered':
      return t('status_discovered');
    case 'Indexing':
      return t('status_indexing');
    case 'Stale':
      return t('status_stale');
    case 'IdConflict':
      return t('status_id_conflict');
    case 'ImportMismatch':
      return t('status_import_mismatch');
  }
}

export function setupErrorText(e: SetupError): string {
  switch (e.type) {
    case 'Cancelled':
      return t('setup_error_cancelled');
    case 'NotADirectory':
      return t('setup_error_not_a_directory');
    case 'PermissionLost':
      return t('setup_error_permission_lost');
    case 'PermissionDenied':
      return t('setup_error_permission_denied');
    case 'Other':
      return t('setup_error_other', e.detail);
  }
}

export function titleText(title: SectionTitle): string {
  switch (title.type) {
    case 'All':
      return t('section_all');
    case 'Recent':
      return t('section_recent');
    case 'Favorites':
      return t('section_favorites');
    case 'Sets':
      return t('section_sets');
    case 'Composer':
    case 'Set':
      return title.name;
  }
}

/** "N scores", "N sets · recently edited first", or the open set's date and counts. */
export function subtitleText(s: Subtitle, setsSort: SetsSort = 'Edited'): string {
  switch (s.type) {
    case 'Scores':
      return tp('library_scores', s.count);
    case 'Sets':
      // The order only says something once there are two sets to order, and only the last edited first has words here.
      return tp(
        s.count < 2 || setsSort !== 'Edited' ? 'library_sets' : 'library_sets_subtitle',
        s.count,
      );
    case 'Set':
      return [
        s.date === null ? null : localDate(s.date),
        s.pieces > 0 ? tp('set_pieces', s.pieces) : null,
        s.notes > 0 ? tp('set_notes', s.notes) : null,
      ]
        .filter((part) => part !== null)
        .join(' · ');
  }
}

/** SetsPane.kt `setDetail`: "12 Dec 2026 · 4 pieces · 1 note", or "No date" for an empty set. */
export function setDetail(iso: string | null, pieces: number, notes: number): string {
  return [
    iso === null ? t('set_no_date') : localDate(iso),
    pieces > 0 ? tp('set_pieces', pieces) : null,
    notes > 0 ? tp('set_notes', notes) : null,
  ]
    .filter((part) => part !== null)
    .join(' · ');
}

/** SetsPane.kt `edited`: when a set was last changed. */
export function editedText(edited: Edited): string {
  switch (edited.type) {
    case 'Today':
      return t('set_edited_today');
    case 'Yesterday':
      return t('set_edited_yesterday');
    case 'On':
      return t('set_edited_on', localDate(edited.date));
  }
}

/** Why a sets file was not imported, as Settings says it. */
export function importErrorText(error: ImportError): string {
  switch (error.type) {
    case 'NotNotae':
      return t('import_error_not_notae');
    case 'UnsupportedVersion':
      return t('import_error_version');
    case 'Invalid':
      return t('import_error_invalid');
    case 'Unreadable':
      return error.detail;
  }
}

/** A core `YYYY-MM-DD` date in the medium style of the app's language, or as it is when it is not one. */
export function localDate(iso: string): string {
  const date = new Date(`${iso}T00:00:00Z`);
  if (!/^\d{4}-\d{2}-\d{2}$/.test(iso) || Number.isNaN(date.getTime())) return iso;
  return new Intl.DateTimeFormat(language(), { dateStyle: 'medium', timeZone: 'UTC' }).format(date);
}

/** How long ago [at] was: "just now" under a minute, else "5 minutes ago", "2 hours ago"… */
export function agoText(at: number): string {
  const seconds = (Date.now() - at) / 1000;
  if (seconds < 60) return t('link_just_now');
  const format = new Intl.RelativeTimeFormat(language(), { numeric: 'auto' });
  if (seconds < 3600) return format.format(-Math.floor(seconds / 60), 'minute');
  if (seconds < 86_400) return format.format(-Math.floor(seconds / 3600), 'hour');
  return format.format(-Math.floor(seconds / 86_400), 'day');
}

/** Why sync was refused or its last round failed (SyncCard.kt). */
export function syncErrorText(error: SyncError): string {
  switch (error.type) {
    case 'BadAddress':
      return t('sync_error_address');
    case 'BadCode':
      return t('sync_error_code');
    case 'NoChain':
      return t('sync_error_no_chain');
    case 'Deleted':
      return t('sync_error_deleted');
    case 'Unauthorized':
      return t('sync_error_unauthorized');
    case 'Offline':
      return t('sync_error_offline');
    case 'Server':
      return t('sync_error_server', error.status);
    case 'BadResponse':
      return t('sync_error_bad_response');
    case 'Storage':
      return t('sync_error_storage');
    case 'TooLarge':
      return tp('sync_error_too_large', error.records);
  }
}

/** How sync's last round went: running, its failure, or when it last succeeded (SyncCard.kt syncStatus). */
export function syncStatusText(sync: SyncInfo): string {
  if (sync.running) return t('sync_running');
  if (sync.last_error !== null) return syncErrorText(sync.last_error);
  return sync.last_success_ms === null
    ? t('sync_never')
    : t('sync_last', agoText(sync.last_success_ms));
}

/** How the link's last check went. */
export function linkStatusText(status: LinkStatus): string {
  switch (status.result) {
    case 'checking':
      return t(status.read > 0 ? 'link_downloading_update' : 'link_checking');
    case 'up_to_date':
      return t('link_up_to_date', agoText(status.checkedAt));
    case 'updated':
      return t('link_updated', agoText(status.checkedAt));
    case 'waiting':
      return t('link_waiting');
    case 'offline':
      return t('link_check_offline');
    case 'failed':
      return t('link_check_failed');
  }
}
